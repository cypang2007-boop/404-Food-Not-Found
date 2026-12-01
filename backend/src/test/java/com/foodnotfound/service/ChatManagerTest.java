package com.foodnotfound.service;
import com.foodnotfound.model.GroupMessage;
import com.foodnotfound.util.TimeUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import static com.foodnotfound.service.CarpoolManagerTest.*;
import static org.junit.jupiter.api.Assertions.*;

/** Chat rules (spec v2 §4): members only, PERSONAL_INFO, rate limit, moderation, escaping, purge, reports. */
class ChatManagerTest {
 @TempDir Path tempDir;
 CarpoolManager cm; ChatManager chat;

 @AfterEach void resetClock() { TimeUtil.resetClock(); }

 private void managers() {
  cm = new CarpoolManager(30, tempDir.toString());
  chat = new ChatManager(tempDir.toString(), cm);
  cm.load(); chat.load();
 }
 private GroupMessage[] userMessages(GroupMessage[] all) {
  int n=0; for(GroupMessage m:all) if("USER".equals(m.getType())) n++;
  GroupMessage[] out = new GroupMessage[n]; int i=0;
  for(GroupMessage m:all) if("USER".equals(m.getType())) out[i++]=m;
  return out;
 }

 @Test void memberCanSendAndRetrieveChronologically() {
  managers();
  cm.create(request(A,"SS2",inDays(2,19),4));
  chat.send("GR-1",A,"hello");
  GroupMessage m2 = chat.send("gr-1",A,"who's driving?");
  GroupMessage[] msgs = chat.getMessages("GR-1",A,null);
  assertEquals(2, msgs.length);
  assertEquals("hello", msgs[0].getText());
  assertEquals("GR-1", m2.getGroupId());
  assertTrue(m2.getSentAt().matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}")); // #35 seconds only
 }
 @Test void incrementalFetchWithAfter() { // #36
  managers();
  cm.create(request(A,"SS2",inDays(2,19),4));
  GroupMessage first = chat.send("GR-1",A,"one");
  chat.send("GR-1",A,"two");
  GroupMessage[] newer = chat.getMessages("GR-1",A,first.getMessageId());
  assertEquals(1, newer.length);
  assertEquals("two", newer[0].getText());
  assertThrows(IllegalArgumentException.class, ()->chat.getMessages("GR-1",A,"abc"));
 }
 @Test void nonMemberCannotReadOrWrite() { // #14
  managers();
  cm.create(request(A,"SS2",inDays(2,19),4));
  assertEquals("NOT_MEMBER", assertThrows(ForbiddenException.class, ()->chat.send("GR-1",D,"hi")).getCode());
  assertEquals("NOT_MEMBER", assertThrows(ForbiddenException.class, ()->chat.getMessages("GR-1",D,null)).getCode());
 }
 @Test void closedGroupRejectedAndPurged() { // #41
  managers();
  cm.create(request(A,"SS2",inDays(2,19),4));
  chat.send("GR-1",A,"bye");
  cm.leave("GR-1",A);
  assertEquals("GROUP_CLOSED", assertThrows(ConflictException.class, ()->chat.send("GR-1",A,"anyone there?")).getCode());
  assertEquals(0, chat.countFor("GR-1"));
  managers(); // nothing comes back after reload either
  assertEquals(0, chat.countFor("GR-1"));
 }
 @Test void departedGroupKeepsChatOpenThenPurges() { // #5
  managers();
  cm.create(request(A,"SS2",TimeUtil.minutes(TimeUtil.now().plusHours(1)),4));
  TimeUtil.shiftMinutes(90);
  assertNotNull(chat.send("GR-1",A,"I'm at the gate"));
  TimeUtil.shiftMinutes(60+3*60+1);
  assertEquals("GROUP_CLOSED", assertThrows(ConflictException.class, ()->chat.getMessages("GR-1",A,null)).getCode());
  assertEquals(0, chat.countFor("GR-1"));
 }
 @Test void blankAndTooLongMessagesRejected() {
  managers();
  cm.create(request(A,"SS2",inDays(2,19),4));
  assertThrows(IllegalArgumentException.class, ()->chat.send("GR-1",A,"   "));
  assertThrows(IllegalArgumentException.class, ()->chat.send("GR-1",A,"x".repeat(501)));
 }
 @Test void personalInfoNeedsConfirmation() { // #15
  managers();
  cm.create(request(A,"SS2",inDays(2,19),4));
  String[] risky = {"call me 012-3456789", "+60123456789 whatsapp", "my IC 010203-14-5678", "mail me a@b.com", "acc 1234567890123"};
  for(String t:risky) assertEquals("PERSONAL_INFO", assertThrows(PersonalInfoException.class, ()->chat.send("GR-1",A,t)).getCode(), t);
  assertTrue(assertThrows(PersonalInfoException.class, ()->chat.send("GR-1",A,"012-3456789")).getMessage().contains("phone number"));
  assertNotNull(chat.send("GR-1",A,"call me 012-3456789",true));
  assertNotNull(chat.send("GR-1",A,"meet at KK8 at 7pm, RM5 each"));
 }
 @Test void rateLimitAndRepeats() { // #39
  managers();
  cm.create(request(A,"SS2",inDays(2,19),4));
  TimeUtil.useClock(Clock.fixed(TimeUtil.now().atZone(TimeUtil.ZONE).toInstant(), TimeUtil.ZONE));
  chat.send("GR-1",A,"same");
  assertEquals("RATE_LIMITED", assertThrows(RateLimitedException.class, ()->chat.send("GR-1",A,"SAME")).getCode());
  for(int i=1;i<5;i++) chat.send("GR-1",A,"msg "+i);
  assertEquals("RATE_LIMITED", assertThrows(RateLimitedException.class, ()->chat.send("GR-1",A,"msg 6")).getCode());
  TimeUtil.useClock(Clock.offset(Clock.fixed(TimeUtil.now().atZone(TimeUtil.ZONE).toInstant(), TimeUtil.ZONE), Duration.ofSeconds(11)));
  assertNotNull(chat.send("GR-1",A,"msg 6"));
 }
 @Test void multilingualModerationFlagsButDelivers() { // #20 #75
  managers();
  cm.create(request(A,"SS2",inDays(2,19),4));
  GroupMessage m1 = chat.send("GR-1",A,"you are so bodoh");
  assertTrue(m1.isFlagged());
  assertArrayEquals(new String[]{"harassment"}, m1.getFlagReasons());
  assertTrue(chat.send("GR-1",A,"你是傻逼").isFlagged());
  GroupMessage scam = chat.send("GR-1",A,"send me your bank details first");
  assertEquals("scam", scam.getFlagReasons()[0]);
  assertFalse(chat.send("GR-1",A,"see you at the main gate").isFlagged());
  assertTrue(Files.exists(tempDir.resolve("moderation_log.txt")));
 }
 @Test void pipesAndNewlinesSurviveReload() { // #43
  managers();
  cm.create(request(A,"SS2",inDays(2,19),4));
  String tricky = "a|b\\c\nline two | GM-99|x";
  chat.send("GR-1",A,tricky);
  managers();
  GroupMessage[] msgs = userMessages(chat.getMessages("GR-1",A,null));
  assertEquals(1, msgs.length);
  assertEquals(tricky, msgs[0].getText());
 }
 @Test void systemMessagesForMembershipChanges() { // #33
  managers();
  cm.create(request(A,"SS2",inDays(2,19),4));
  cm.join("GR-1",B);
  cm.edit("GR-1",A,null,5,null,null);
  cm.removeMember("GR-1",A,B);
  GroupMessage[] msgs = chat.getMessages("GR-1",A,null);
  assertEquals(3, msgs.length);
  for(GroupMessage m:msgs) { assertEquals("SYSTEM", m.getType()); assertEquals("SYSTEM", m.getSenderId()); }
  assertEquals(B+" was removed by the creator", msgs[2].getText());
  assertEquals(msgs[2].getMessageId(), chat.lastMessageIdFor("GR-1"));
 }
 @Test void reportsAreStored() { // #17
  managers();
  cm.create(request(A,"SS2",inDays(2,19),4));
  cm.join("GR-1",B);
  GroupMessage m = chat.send("GR-1",B,"rude thing");
  String id = chat.report("GR-1",A,null,m.getMessageId(),"spam and rude");
  assertEquals("RP-1", id);
  assertThrows(IllegalArgumentException.class, ()->chat.report("GR-1",A,null,null,"x"));
  assertThrows(ForbiddenException.class, ()->chat.report("GR-1",D,null,null,"spam spam"));
  assertTrue(Files.exists(tempDir.resolve("reports.txt")));
 }
 @Test void unknownGroupRejected() {
  managers();
  assertThrows(NotFoundException.class, ()->chat.getMessages("GR-99",A,null));
 }
}
