package com.foodnotfound.service;

import com.foodnotfound.util.FileStore;
import com.foodnotfound.util.TimeUtil;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import jakarta.annotation.PostConstruct;
import java.nio.file.Path;
import java.time.LocalDateTime;

/**
 * Conversation history (spec v3 §3): every assistant conversation — wherever it started
 * (home, rides, plan, tastes, assistant) — is a titled thread the student can return to.
 * "New chat" creates a new thread and destroys nothing. Store: conversations.txt
 * {sessionId|userId|title|origin|createdAt|lastAt} + messages.txt
 * {messageId|sessionId|role|text|at}. Plain arrays + counters per assignment rules.
 */
@Service
public class ConversationStore {
 private static final int MAX_CONVERSATIONS = 1000, MAX_MESSAGES = 8000;
 private final String[] sessionIds = new String[MAX_CONVERSATIONS];
 private final String[] userIds = new String[MAX_CONVERSATIONS];
 private final String[] titles = new String[MAX_CONVERSATIONS];
 private final String[] origins = new String[MAX_CONVERSATIONS];
 private final LocalDateTime[] createdAt = new LocalDateTime[MAX_CONVERSATIONS];
 private final LocalDateTime[] lastAt = new LocalDateTime[MAX_CONVERSATIONS];
 private int convCount = 0;
 private long seq = 0;

 private final String[] msgIds = new String[MAX_MESSAGES];
 private final String[] msgSessions = new String[MAX_MESSAGES];
 private final String[] msgRoles = new String[MAX_MESSAGES];
 private final String[] msgTexts = new String[MAX_MESSAGES];
 private final LocalDateTime[] msgAt = new LocalDateTime[MAX_MESSAGES];
 private int msgCount = 0;

 private final Path conversationsFile, messagesFile;

 public ConversationStore(@Value("${carpool.data.dir:../data}") String dataDir) {
  this.conversationsFile = Path.of(dataDir, "conversations.txt");
  this.messagesFile = Path.of(dataDir, "conversation_messages.txt");
 }

 @PostConstruct
 public synchronized void load() {
  convCount = 0; msgCount = 0; seq = 0;
  for(String line : FileStore.readLines(conversationsFile)) {
   String[] f = FileStore.splitFields(line);
   if(f.length<6 || convCount>=MAX_CONVERSATIONS) continue;
   LocalDateTime created = TimeUtil.parseOrNull(f[4]), last = TimeUtil.parseOrNull(f[5]);
   if(created==null || last==null) continue;
   sessionIds[convCount]=f[0]; userIds[convCount]=f[1]; titles[convCount]=unescape(f[2]);
   origins[convCount]=f[3]; createdAt[convCount]=created; lastAt[convCount]=last;
   long n = idNum(f[0]); if(n>seq) seq=n;
   convCount++;
  }
  for(String line : FileStore.readLines(messagesFile)) {
   String[] f = FileStore.splitFields(line);
   if(f.length<5 || msgCount>=MAX_MESSAGES) continue;
   LocalDateTime at = TimeUtil.parseOrNull(f[4]);
   if(at==null) continue;
   msgIds[msgCount]=f[0]; msgSessions[msgCount]=f[1]; msgRoles[msgCount]=f[2];
   msgTexts[msgCount]=unescape(f[3]); msgAt[msgCount]=at;
   long n = idNum(f[0]); if(n>seq) seq=n;
   msgCount++;
  }
 }

 /** Create (or touch) a conversation for a chat turn. Title = first user message, trimmed. */
 public synchronized void recordTurn(String sessionId, String userId, String origin, String role, String text) {
  if(sessionId==null || sessionId.isBlank() || userId==null || text==null) return;
  LocalDateTime now = TimeUtil.now();
  int c = findConv(sessionId);
  if(c<0) {
   if(convCount>=MAX_CONVERSATIONS) return;
   c = convCount++;
   sessionIds[c]=sessionId; userIds[c]=userId; origins[c]=origin==null?"assistant":origin;
   titles[c] = "user".equals(role) ? titleFrom(text) : "New conversation";
   createdAt[c]=now;
  }
  lastAt[c]=now;
  persistConversations();
  if("user".equals(role) && (titles[c]==null || titles[c].isBlank() || titles[c].equals("New conversation")))
   titles[c]=titleFrom(text);
  if(msgCount<MAX_MESSAGES) {
   msgIds[msgCount]="CM-"+(++seq); msgSessions[msgCount]=sessionId; msgRoles[msgCount]=role;
   msgTexts[msgCount]=text.length()>2000?text.substring(0,2000):text; msgAt[msgCount]=now;
   msgCount++;
   appendMessage(msgCount-1);
  }
 }

 /** The student's conversations, newest first. */
 public synchronized ConversationSummary[] listFor(String userId) {
  ConversationSummary[] out = new ConversationSummary[convCount];
  int n = 0;
  for(int i=0;i<convCount;i++) {
   if(!userIds[i].equals(userId)) continue;
   ConversationSummary c = new ConversationSummary(sessionIds[i], titles[i], origins[i],
    TimeUtil.stamp(createdAt[i]), TimeUtil.stamp(lastAt[i]));
   // insertion sort, newest first (a newer one moves up past older ones; equal times keep their order)
   int k = n++;
   while(k>0 && out[k-1].lastAt().compareTo(c.lastAt())<0) { out[k] = out[k-1]; k--; }
   out[k] = c;
  }
  return java.util.Arrays.copyOf(out, n);
 }

 public synchronized MessageView[] messagesOf(String sessionId, String userId) {
  int c = findConv(sessionId);
  if(c<0 || !userIds[c].equals(userId)) return new MessageView[0]; // not yours → empty (no leak)
  MessageView[] out = new MessageView[msgCount];
  int n = 0;
  for(int i=0;i<msgCount;i++) {
   if(!msgSessions[i].equals(sessionId)) continue;
   out[n++] = new MessageView(msgRoles[i], msgTexts[i], TimeUtil.stamp(msgAt[i]));
  }
  return java.util.Arrays.copyOf(out, n);
 }

 /** Delete private assistant threads and their messages while leaving shared ride chats untouched. */
 public synchronized void deleteForUser(String userId) {
  String[] removedSessions = new String[convCount];
  int removedCount = 0, kept = 0;
  for(int i=0;i<convCount;i++) {
   if(userIds[i].equals(userId)) {
    removedSessions[removedCount++] = sessionIds[i];
    continue;
   }
   sessionIds[kept]=sessionIds[i]; userIds[kept]=userIds[i]; titles[kept]=titles[i];
   origins[kept]=origins[i]; createdAt[kept]=createdAt[i]; lastAt[kept]=lastAt[i];
   kept++;
  }
  if(removedCount==0) return;
  for(int i=kept;i<convCount;i++) {
   sessionIds[i]=null; userIds[i]=null; titles[i]=null; origins[i]=null;
   createdAt[i]=null; lastAt[i]=null;
  }
  convCount=kept;
  int keptMessages=0;
  for(int i=0;i<msgCount;i++) {
   boolean remove = false;
   for(int j=0;j<removedCount;j++) {
    if(msgSessions[i].equals(removedSessions[j])) { remove=true; break; }
   }
   if(remove) continue;
   msgIds[keptMessages]=msgIds[i]; msgSessions[keptMessages]=msgSessions[i];
   msgRoles[keptMessages]=msgRoles[i]; msgTexts[keptMessages]=msgTexts[i]; msgAt[keptMessages]=msgAt[i];
   keptMessages++;
  }
  for(int i=keptMessages;i<msgCount;i++) {
   msgIds[i]=null; msgSessions[i]=null; msgRoles[i]=null; msgTexts[i]=null; msgAt[i]=null;
  }
  msgCount=keptMessages;
  persistConversations();
  persistMessages();
 }

 /** Rename a conversation (owner only). */
 public synchronized void rename(String sessionId, String userId, String title) {
  int c = findConv(sessionId);
  if(c<0 || !userIds[c].equals(userId)) throw new IllegalArgumentException("No such conversation");
  if(title==null || title.isBlank()) throw new IllegalArgumentException("Title is required");
  titles[c] = escape(title.trim()).length()>60 ? escape(title.trim()).substring(0,60) : escape(title.trim());
  persistConversations();
 }

 private int findConv(String sessionId) {
  for(int i=0;i<convCount;i++) if(sessionIds[i].equals(sessionId)) return i;
  return -1;
 }
 private static String titleFrom(String text) {
  String t = text.replaceAll("[\\n\\r]"," ").trim();
  return t.length()>50 ? t.substring(0,50)+"…" : t;
 }
 private void persistConversations() {
  String[] lines = new String[convCount];
  for(int i=0;i<convCount;i++)
   lines[i]=FileStore.joinFields(sessionIds[i], userIds[i], escape(titles[i]==null?"":titles[i]), origins[i],
    TimeUtil.stamp(createdAt[i]), TimeUtil.stamp(lastAt[i]));
  FileStore.writeLines(conversationsFile, lines);
 }
 private void appendMessage(int i) {
  FileStore.appendLine(messagesFile, FileStore.joinFields(
   msgIds[i], msgSessions[i], msgRoles[i], escape(msgTexts[i]), TimeUtil.stamp(msgAt[i])));
 }
 private void persistMessages() {
  String[] lines = new String[msgCount];
  for(int i=0;i<msgCount;i++) lines[i]=FileStore.joinFields(
   msgIds[i], msgSessions[i], msgRoles[i], escape(msgTexts[i]), TimeUtil.stamp(msgAt[i]));
  FileStore.writeLines(messagesFile, lines);
 }
 private static String escape(String s) { return s==null?"":s.replace("|","/").replace("\n"," ").replace("\r"," "); }
 private static String unescape(String s) { return s==null?"":s; }
 private static long idNum(String id) {
  if(id==null || id.length()<=3) return 0;
  try { return Long.parseLong(id.substring(3)); } catch(NumberFormatException e) { return 0; }
 }

 public record ConversationSummary(String sessionId, String title, String origin, String createdAt, String lastAt) {}
 public record MessageView(String role, String text, String at) {}
}
