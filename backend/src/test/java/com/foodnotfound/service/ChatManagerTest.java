package com.foodnotfound.service;
import com.foodnotfound.model.GroupMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.time.LocalDateTime;
import static org.junit.jupiter.api.Assertions.*;

/** M4-4 acceptance criteria (spec §2.4). */
class ChatManagerTest {
 @TempDir Path tempDir;
 private String inDays(long d, int h) { return LocalDateTime.now().plusDays(d).withHour(h).withMinute(0).withNano(0).toString(); }

 private Object[] managers() {
  CarpoolManager cm = new CarpoolManager(30, tempDir.toString());
  ChatManager chat = new ChatManager(tempDir.toString(), cm);
  cm.load(); chat.load();
  return new Object[]{cm, chat};
 }
 private CarpoolManager carpool(Object[] m) { return (CarpoolManager) m[0]; }
 private ChatManager chat(Object[] m) { return (ChatManager) m[1]; }

 private com.foodnotfound.model.CarpoolRequest req(String userId, String dest, String when, int size) {
  com.foodnotfound.model.CarpoolRequest r = new com.foodnotfound.model.CarpoolRequest();
  r.setUserId(userId); r.setDestinationArea(dest); r.setDepartureDateTime(when); r.setPreferredGroupSize(size);
  return r;
 }

 @Test void memberCanSendAndRetrieveChronologically() {
  Object[] m = managers();
  carpool(m).create(req("u1","SS2",inDays(2,19),4));
  chat(m).send("GR-1","u1","hello");
  chat(m).send("GR-1","u1","who's driving?");
  GroupMessage[] msgs = chat(m).getMessages("GR-1");
  assertEquals(2, msgs.length);
  assertEquals("hello", msgs[0].getText());
  assertEquals("who's driving?", msgs[1].getText());
 }
 @Test void nonMemberRejected() {
  Object[] m = managers();
  carpool(m).create(req("u1","SS2",inDays(2,19),4));
  assertThrows(ConflictException.class, ()->chat(m).send("GR-1","u9","hi"));
 }
 @Test void closedGroupRejected() {
  Object[] m = managers();
  carpool(m).create(req("u1","SS2",inDays(2,19),4));
  carpool(m).leave("GR-1","u1");
  assertThrows(ConflictException.class, ()->chat(m).send("GR-1","u1","anyone there?"));
 }
 @Test void blankAndTooLongMessagesRejected() {
  Object[] m = managers();
  carpool(m).create(req("u1","SS2",inDays(2,19),4));
  assertThrows(IllegalArgumentException.class, ()->chat(m).send("GR-1","u1",""));
  assertThrows(IllegalArgumentException.class, ()->chat(m).send("GR-1","u1","x".repeat(501)));
 }
 @Test void persistenceRoundTripAfterReload() {
  Object[] m = managers();
  carpool(m).create(req("u1","SS2",inDays(2,19),4));
  chat(m).send("GR-1","u1","persist me");
  CarpoolManager cm2 = new CarpoolManager(30, tempDir.toString());
  ChatManager chat2 = new ChatManager(tempDir.toString(), cm2);
  cm2.load(); chat2.load();
  GroupMessage[] msgs = chat2.getMessages("GR-1");
  assertEquals(1, msgs.length);
  assertEquals("persist me", msgs[0].getText());
 }
 @Test void unknownGroupRejected() {
  Object[] m = managers();
  assertThrows(NotFoundException.class, ()->chat(m).getMessages("GR-99"));
 }
}
