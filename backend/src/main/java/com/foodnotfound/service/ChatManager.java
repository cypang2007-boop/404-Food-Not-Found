package com.foodnotfound.service;
import com.foodnotfound.model.CarpoolGroup;
import com.foodnotfound.model.GroupMessage;
import com.foodnotfound.util.ChatRules;
import com.foodnotfound.util.FileStore;
import com.foodnotfound.util.TimeUtil;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import jakarta.annotation.PostConstruct;
import java.nio.file.Path;
import java.time.LocalDateTime;

/**
 * Temporary group chat (spec v2 §4). Members only (#14), local rules only (#16/#40),
 * personal-info confirm (#15), spam limit (#39), flags stored + logged (#20), reports (#17),
 * purge on close (#41). Arrays + counters, TXT persistence with escaping (#43).
 * #6/#48 every public method locks the CarpoolManager monitor: carpool and chat share ONE lock,
 * so the lock order can never invert (CarpoolManager calls back into chat for SYSTEM messages).
 */
@Service
public class ChatManager implements CarpoolManager.Events {
 private static final int MAX_MESSAGES = 2000;
 private static final int MAX_TEXT = 500;
 private static final int RATE_COUNT = 5, RATE_SECONDS = 10, REPEAT_SECONDS = 30; // #39

 private GroupMessage[] messages = new GroupMessage[MAX_MESSAGES];
 private int messageCount = 0;
 private int nextMessageId = 1, nextReportId = 1;
 private boolean loaded = false;

 private final Path messagesFile, moderationLog, reportsFile, countersFile, contextFile;
 private ModerationDesk desk;
 @org.springframework.beans.factory.annotation.Autowired(required=false)
 public void setDesk(ModerationDesk d) { this.desk = d; }

 /** One chat report as admins see it; message = the reported message's text when one was picked. */
 public record ChatReport(String reportId, String groupId, String reporterId, String reportedId, String messageId,
                          String reason, String at, String message) {}
 /** One message around a reported one (saved at report time: chats are deleted when the ride closes). */
 public record ContextLine(String messageId, String senderId, String text, String sentAt) {}
 private final CarpoolManager carpoolManager;
 private final Object lock;

 /** Uses the chat, moderation-log, report and counter files in the data folder; shares CarpoolManager's lock. */
 public ChatManager(@Value("${carpool.data.dir:../data}") String dataDir, CarpoolManager carpoolManager) {
  this.messagesFile = Path.of(dataDir, "group_messages.txt");
  this.moderationLog = Path.of(dataDir, "moderation_log.txt");
  this.reportsFile = Path.of(dataDir, "reports.txt");
  this.countersFile = Path.of(dataDir, "chat_counters.txt");
  this.contextFile = Path.of(dataDir, "report_context.txt");
  this.carpoolManager = carpoolManager;
  this.lock = carpoolManager;
  carpoolManager.setEvents(this);
 }

 @PostConstruct
 /** Reloads every message, report and counter from the text files (broken lines are skipped). */
 public void load() {
  synchronized(lock) {
   loaded = false; messageCount = 0;
   String[] lines = FileStore.readLines(messagesFile);
   for(String line:lines) {
    GroupMessage m = parse(line);
    if(m==null) continue;
    nextMessageId = Math.max(nextMessageId, idNumber(m.getMessageId())+1);
    // #41 messages of closed / compacted groups are not kept
    if(carpoolManager.isChatOpen(m.getGroupId()) && messageCount<messages.length) messages[messageCount++]=m;
   }
   nextReportId = Math.max(nextReportId, FileStore.readLines(reportsFile).length+1);
   String[] c = FileStore.readLines(countersFile);
   if(c.length>0) {
    String[] f = c[0].split("\\|");
    try { nextMessageId = Math.max(nextMessageId, Integer.parseInt(f[0].trim()));
          nextReportId = Math.max(nextReportId, Integer.parseInt(f[1].trim())); } catch(RuntimeException ignored) {}
   }
   loaded = true;
   if(messageCount!=lines.length) saveMessages();
  }
 }

 // ================= send =================
 /** Sends a message, asking first if it looks like personal info (see the four-argument send). */
 public GroupMessage send(String groupId, String senderId, String text) { return send(groupId, senderId, text, false); }

 /**
  * Sends a message to a ride's group chat. Precondition: the sender is a member and not muted; text 1–500 chars.
  * Postcondition: the message is saved; throws PersonalInfoException for a phone/IC/email unless allowed,
  * and ConflictException when sending too fast (5 in 10 s) or repeating the same text.
  */
 public GroupMessage send(String groupId, String senderId, String text, boolean allowPersonalInfo) {
  synchronized(lock) {
   String user = CarpoolManager.requireStudentId(senderId);
   LocalDateTime muted = desk==null ? null : desk.activeUntil(user, ModerationDesk.MUTE);
   if(muted!=null) throw new ForbiddenException("MUTED", "You can't send messages in ride chats until "+ModerationDesk.untilLabel(muted)
    +". A team admin muted you after a report. You can still join and leave rides.");
   String clean = cleanText(text);
   CarpoolGroup g = requireOpenMemberGroup(groupId, user);
   if(!allowPersonalInfo) { // #15 ask before sharing a phone / IC / email / account number
    String kind = ChatRules.personalInfoKind(clean);
    if(kind!=null) throw new PersonalInfoException("This message looks like it contains "+kind+". Send it anyway?");
   }
   checkRate(g.getGroupId(), user, clean);
   if(messageCount>=messages.length) throw new ConflictException("STORAGE_FULL", "Chat storage is full right now — please try again later");
   GroupMessage m = newMessage(g.getGroupId(), user, clean, "USER");
   String[] reasons = ChatRules.flagReasons(clean); // #20 flag-only, still delivered
   if(reasons.length>0) {
    m.setFlagged(true); m.setFlagReasons(reasons);
    FileStore.appendLine(moderationLog, FileStore.joinFields(m.getMessageId(), m.getGroupId(), m.getSenderId(),
     String.join(",", reasons), m.getSentAt(), clean.length()>200 ? clean.substring(0,200) : clean));
   }
   store(m);
   return m;
  }
 }

 /** #36 incremental fetch: messages newer than `after` (e.g. GM-12); all when absent. Members only. */
 /** A group's messages for a member, oldest first; with after = "GM-12", only the newer ones. */
 public GroupMessage[] getMessages(String groupId, String userId, String after) {
  synchronized(lock) {
   String user = CarpoolManager.requireStudentId(userId);
   CarpoolGroup g = requireOpenMemberGroup(groupId, user);
   int afterN = 0;
   if(after!=null && !after.isBlank()) {
    if(!after.trim().matches("(?i)^GM-\\d{1,9}$")) throw new IllegalArgumentException("after must be a message ID like GM-12");
    afterN = idNumber(after.trim());
   }
   GroupMessage[] temp = new GroupMessage[messageCount]; int n=0;
   for(int i=0;i<messageCount;i++)
    if(g.getGroupId().equals(messages[i].getGroupId()) && idNumber(messages[i].getMessageId())>afterN) temp[n++]=messages[i];
   return copy(temp, n); // chronological: append order
  }
 }

 /** How many messages a group has. */
 public int countFor(String groupId) {
  synchronized(lock) {
   int n=0;
   for(int i=0;i<messageCount;i++) if(messages[i].getGroupId().equalsIgnoreCase(groupId)) n++;
   return n;
  }
 }

 /** The newest message ID of a group, or null when there is none. */
 public String lastMessageIdFor(String groupId) {
  synchronized(lock) {
   for(int i=messageCount-1;i>=0;i--) if(messages[i].getGroupId().equalsIgnoreCase(groupId)) return messages[i].getMessageId();
   return null;
  }
 }

 // ================= #17 reports =================
 /** Reports a member's message to the admins. Postcondition: the report and its chat context are saved; returns its ID. */
 public String report(String groupId, String reporterId, String reportedUserId, String messageId, String reason) {
  synchronized(lock) {
   String user = CarpoolManager.requireStudentId(reporterId);
   CarpoolGroup g = carpoolManager.getGroup(groupId);
   if(g==null) throw new NotFoundException("Group not found: "+(groupId==null?"":groupId.trim()));
   if(!g.isMember(user)) throw new ForbiddenException("NOT_MEMBER", "Only members of this ride can report in it");
   String why = reason==null ? "" : reason.trim().replaceAll("\\s+", " ");
   if(why.length()<3 || why.length()>300) throw new IllegalArgumentException("Reason must be 3–300 characters");
   String reported = reportedUserId==null || reportedUserId.isBlank() ? null : CarpoolManager.requireStudentId(reportedUserId);
   String msgText = null;
   if(messageId!=null && !messageId.isBlank()) {
    GroupMessage m = findMessage(g.getGroupId(), messageId.trim());
    if(m==null) throw new NotFoundException("Message "+messageId.trim()+" not found in this group");
    msgText = m.getText();
    if(reported==null && !"SYSTEM".equals(m.getSenderId())) reported = m.getSenderId();
   }
   GroupMessage[] around = msgText==null ? new GroupMessage[0] : around(g.getGroupId(), messageId.trim(), 2);
   if(user.equals(reported)) throw new IllegalArgumentException("You can't report yourself");
   String reportId = "RP-"+nextReportId++;
   // snapshot of the message text: chat is purged on close (#41), the report must still be reviewable
   FileStore.appendLine(reportsFile, FileStore.joinFields(reportId, g.getGroupId(), user, reported,
    messageId==null?null:messageId.trim().toUpperCase(), why, TimeUtil.stamp(), msgText));
   // privacy: admins see only the reported message and the two before and after it, never the whole chat
   for(GroupMessage m : around)
    FileStore.appendLine(contextFile, FileStore.joinFields(reportId, m.getMessageId(), m.getSenderId(), m.getText(), m.getSentAt()));
   saveCounters();
   return reportId;
  }
 }

 /** The reported message with up to `span` messages before and after it (same group, chronological). */
 private GroupMessage[] around(String groupId, String messageId, int span) {
  GroupMessage[] mine = new GroupMessage[messageCount]; int n = 0, at = -1;
  for(int i=0;i<messageCount;i++) if(messages[i].getGroupId().equals(groupId)) {
   if(messages[i].getMessageId().equalsIgnoreCase(messageId)) at = n;
   mine[n++] = messages[i];
  }
  if(at<0) return new GroupMessage[0];
  int from = Math.max(0, at-span), to = Math.min(n-1, at+span);
  GroupMessage[] out = new GroupMessage[to-from+1];
  for(int i=from;i<=to;i++) out[i-from] = mine[i];
  return out;
 }

 /** Every chat report, newest first (admins only: the controller checks). */
 /** Every chat report, for the admin desk. */
 public ChatReport[] listReports() {
  synchronized(lock) {
   String[] lines = FileStore.readLines(reportsFile);
   ChatReport[] out = new ChatReport[lines.length]; int n = 0;
   for(int i=lines.length-1;i>=0;i--) {
    String[] f = FileStore.splitFields(lines[i]);
    if(f.length<7) continue;
    out[n++] = new ChatReport(f[0], f[1], f[2], f[3], f[4], f[5], f[6], f.length>7 ? f[7] : "");
   }
   return copyReports(out, n);
  }
 }

 /** The messages saved around a report (empty when the report named no message). */
 /** The messages around a reported one, so an admin can judge it. */
 public ContextLine[] contextOf(String reportId) {
  synchronized(lock) {
   String[] lines = FileStore.readLines(contextFile);
   ContextLine[] out = new ContextLine[lines.length]; int n = 0;
   for(String line : lines) {
    String[] f = FileStore.splitFields(line);
    if(f.length>=5 && f[0].equals(reportId)) out[n++] = new ContextLine(f[1], f[2], f[3], f[4]);
   }
   ContextLine[] exact = new ContextLine[n];
   for(int i=0;i<n;i++) exact[i] = out[i];
   return exact;
  }
 }

 private static ChatReport[] copyReports(ChatReport[] a, int n) {
  ChatReport[] out = new ChatReport[n];
  for(int i=0;i<n;i++) out[i] = a[i];
  return out;
 }

 // ================= CarpoolManager.Events =================
 /** #33 SYSTEM message for join/leave/remove/edit/creator hand-over. */
 @Override public void systemMessage(String groupId, String text) {
  synchronized(lock) {
   if(messageCount>=messages.length) return;
   store(newMessage(groupId, "SYSTEM", text, "SYSTEM"));
  }
 }

 /** #41 retention: a CLOSED group's chat is deleted from memory and file. */
 @Override public void groupClosed(String groupId) {
  synchronized(lock) {
   int n=0;
   for(int i=0;i<messageCount;i++) if(!messages[i].getGroupId().equalsIgnoreCase(groupId)) messages[n++]=messages[i];
   boolean changed = n!=messageCount;
   for(int i=n;i<messageCount;i++) messages[i]=null;
   messageCount=n;
   if(changed && loaded) saveMessages();
  }
 }

 // ================= helpers =================
 private CarpoolGroup requireOpenMemberGroup(String groupId, String user) {
  CarpoolGroup g = carpoolManager.getGroup(groupId);
  if(g==null) throw new NotFoundException("Group not found: "+(groupId==null?"":groupId.trim()));
  if(!g.isActive()) throw new ConflictException("GROUP_CLOSED", "This group is closed — its chat has been cleared");
  if(!g.isMember(user)) throw new ForbiddenException("NOT_MEMBER", "Only group members can read or send messages");
  return g;
 }

 private static String cleanText(String text) {
  if(text==null) throw new IllegalArgumentException("Message text is required");
  String t = text.replace("\r\n", "\n").replaceAll("[\\p{Cntrl}&&[^\\n\\t]]", "").trim();
  if(t.isEmpty()) throw new IllegalArgumentException("Message text is required");
  if(t.length()>MAX_TEXT) throw new IllegalArgumentException("Message exceeds "+MAX_TEXT+" characters");
  return t;
 }

 /** #39 > 5 messages per 10 s, or the same text again within 30 s → 429. */
 private void checkRate(String groupId, String user, String text) {
  LocalDateTime now = TimeUtil.now();
  int recent = 0;
  for(int i=0;i<messageCount;i++) {
   GroupMessage m = messages[i];
   if(!groupId.equals(m.getGroupId()) || !user.equals(m.getSenderId())) continue;
   LocalDateTime t = TimeUtil.parseOrNull(m.getSentAt());
   if(t==null) continue;
   if(!t.isBefore(now.minusSeconds(REPEAT_SECONDS)) && m.getText().equalsIgnoreCase(text))
    throw new RateLimitedException("RATE_LIMITED", "You just sent that — wait a few seconds before repeating it");
   if(!t.isBefore(now.minusSeconds(RATE_SECONDS))) recent++;
  }
  if(recent>=RATE_COUNT) throw new RateLimitedException("RATE_LIMITED", "You're sending messages too fast — wait a few seconds");
 }

 private GroupMessage newMessage(String groupId, String sender, String text, String type) {
  GroupMessage m = new GroupMessage();
  m.setMessageId("GM-"+nextMessageId++);
  m.setGroupId(groupId); m.setSenderId(sender); m.setText(text); m.setType(type);
  m.setSentAt(TimeUtil.stamp()); // #35 seconds precision
  return m;
 }

 private void store(GroupMessage m) {
  messages[messageCount++]=m;
  FileStore.appendLine(messagesFile, toLine(m));
  saveCounters();
 }

 private GroupMessage findMessage(String groupId, String messageId) {
  for(int i=0;i<messageCount;i++)
   if(messages[i].getGroupId().equals(groupId) && messages[i].getMessageId().equalsIgnoreCase(messageId)) return messages[i];
  return null;
 }

 private void saveMessages() {
  String[] lines = new String[messageCount];
  for(int i=0;i<messageCount;i++) lines[i]=toLine(messages[i]);
  FileStore.writeLines(messagesFile, lines);
 }

 private void saveCounters() { FileStore.writeLines(countersFile, new String[]{nextMessageId+"|"+nextReportId}); }

 // messageId|groupId|senderId|text|sentAt|type|flagged|reasons   (first 5 = legacy v1)
 String toLine(GroupMessage m) {
  return FileStore.joinFields(m.getMessageId(), m.getGroupId(), m.getSenderId(), m.getText(), m.getSentAt(),
   m.getType(), String.valueOf(m.isFlagged()), String.join(",", m.getFlagReasons()));
 }

 GroupMessage parse(String line) {
  String[] f = FileStore.splitFields(line);
  if(f.length<5) return null;
  GroupMessage m = new GroupMessage();
  m.setMessageId(f[0].trim()); m.setGroupId(f[1].trim()); m.setSenderId(f[2].trim());
  m.setText(f[3]);
  LocalDateTime t = TimeUtil.parseOrNull(f[4]);
  m.setSentAt(t==null ? f[4].trim() : TimeUtil.stamp(t)); // #35 legacy nanos → seconds
  m.setType(f.length>5 && "SYSTEM".equals(f[5].trim()) ? "SYSTEM" : "USER");
  m.setFlagged(f.length>6 && "true".equals(f[6].trim()));
  m.setFlagReasons(f.length>7 && !f[7].isBlank() ? f[7].trim().split(",") : new String[0]);
  return m;
 }

 private static int idNumber(String id) {
  if(id==null) return 0;
  int dash = id.indexOf('-');
  try { return Integer.parseInt(id.substring(dash+1).trim()); } catch(RuntimeException e) { return 0; }
 }

 private static GroupMessage[] copy(GroupMessage[] a, int n) { GroupMessage[] o=new GroupMessage[n]; for(int i=0;i<n;i++) o[i]=a[i]; return o; }
}
