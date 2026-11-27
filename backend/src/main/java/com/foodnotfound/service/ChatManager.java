package com.foodnotfound.service;
import com.foodnotfound.model.CarpoolGroup;
import com.foodnotfound.model.GroupMessage;
import com.foodnotfound.util.FileStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import jakarta.annotation.PostConstruct;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

@Service
public class ChatManager {
 private static final DateTimeFormatter TS = DateTimeFormatter.ISO_LOCAL_DATE_TIME;
 private static final int MAX_MESSAGES = 2000;
 private static final int MAX_TEXT = 500;

 private final GroupMessage[] messages = new GroupMessage[MAX_MESSAGES];
 private int messageCount = 0;
 private int nextMessageId = 1;

 private final Path messagesFile;
 private final CarpoolManager carpoolManager;

 public ChatManager(@Value("${carpool.data.dir:../data}") String dataDir, CarpoolManager carpoolManager) {
  this.messagesFile = Path.of(dataDir, "group_messages.txt");
  this.carpoolManager = carpoolManager;
 }

 @PostConstruct
 public void load() {
  String[] lines = FileStore.readLines(messagesFile);
  for(String line:lines) {
   GroupMessage m = parse(line);
   if(m!=null) {
    if(nextMessageId<=idNumber(m.getMessageId())) nextMessageId=idNumber(m.getMessageId())+1;
    messages[messageCount++]=m;
   }
  }
 }

 /** Spec §2.4: only members of an OPEN group can post; ≤500 chars; server timestamp. */
 public GroupMessage send(String groupId, String senderId, String text) {
  if(senderId==null || senderId.isBlank()) throw new IllegalArgumentException("userId is required");
  if(text==null || text.isBlank()) throw new IllegalArgumentException("Message text is required");
  if(text.length()>MAX_TEXT) throw new IllegalArgumentException("Message exceeds "+MAX_TEXT+" characters");
  CarpoolGroup g = carpoolManager.getGroup(groupId);
  if(g==null) throw new NotFoundException("Group not found: "+groupId);
  if(!"OPEN".equals(g.getStatus())) throw new ConflictException("Group is closed");
  if(!g.isMember(senderId)) throw new ConflictException("Only group members can send messages");
  if(messageCount>=messages.length) throw new IllegalStateException("Message storage full");
  GroupMessage m = new GroupMessage();
  m.setMessageId("GM-"+nextMessageId++);
  m.setGroupId(groupId); m.setSenderId(senderId); m.setText(text.trim());
  m.setSentAt(LocalDateTime.now().format(TS));
  messages[messageCount++]=m;
  FileStore.appendLine(messagesFile, toLine(m));
  return m;
 }

 public GroupMessage[] getMessages(String groupId) {
  CarpoolGroup g = carpoolManager.getGroup(groupId);
  if(g==null) throw new NotFoundException("Group not found: "+groupId);
  GroupMessage[] temp = new GroupMessage[messageCount]; int n=0;
  for(int i=0;i<messageCount;i++)
   if(groupId.equals(messages[i].getGroupId())) temp[n++]=messages[i];
  GroupMessage[] out = new GroupMessage[n];
  for(int i=0;i<n;i++) out[i]=temp[i];
  return out; // already chronological: append order = insertion order
 }

 String toLine(GroupMessage m) {
  return String.join("|", esc(m.getMessageId()), esc(m.getGroupId()), esc(m.getSenderId()),
   esc(m.getText()), esc(m.getSentAt()));
 }

 GroupMessage parse(String line) {
  String[] f = line.split("\\|", -1);
  if(f.length<5) return null;
  GroupMessage m = new GroupMessage();
  m.setMessageId(f[0].trim()); m.setGroupId(f[1].trim()); m.setSenderId(f[2].trim());
  m.setText(f[3].trim()); m.setSentAt(f[4].trim());
  return m;
 }

 private int idNumber(String id) { // GM-7: strip 3-char prefix, keep the digits
  if(id==null || id.length()<=3) return 0;
  try { return Integer.parseInt(id.substring(3)); } catch(NumberFormatException e) { return 0; }
 }

 private static String esc(String s) { return s==null ? "" : s.replace("|", "/").replace("\n", " ").replace("\r", " "); }
}
