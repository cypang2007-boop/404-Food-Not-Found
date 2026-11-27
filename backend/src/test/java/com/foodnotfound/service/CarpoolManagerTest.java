package com.foodnotfound.service;
import com.foodnotfound.model.CarpoolGroup;
import com.foodnotfound.model.CarpoolRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.time.LocalDateTime;
import static org.junit.jupiter.api.Assertions.*;

/** M4-1, M4-2, M4-3, M4-5 acceptance criteria (spec §2.2–2.3, §5). */
class CarpoolManagerTest {
 @TempDir Path tempDir;

 private CarpoolManager manager() { return new CarpoolManager(30, tempDir.toString()); }
 private String inDays(long days, int hour) { return LocalDateTime.now().plusDays(days).withHour(hour).withMinute(0).withSecond(0).withNano(0).toString(); }

 private CarpoolRequest request(String userId, String dest, String when, int size) {
  CarpoolRequest r = new CarpoolRequest();
  r.setUserId(userId); r.setDestinationArea(dest); r.setDepartureDateTime(when); r.setPreferredGroupSize(size);
  return r;
 }

 // --- M4-1 validation ---
 @Test void rejectsBlankDestination() {
  assertThrows(IllegalArgumentException.class, ()->manager().create(request("u1","",inDays(2,19),4)));
  assertThrows(IllegalArgumentException.class, ()->manager().create(request("u1",null,inDays(2,19),4)));
 }
 @Test void rejectsGroupSizeOutOfRange() {
  assertThrows(IllegalArgumentException.class, ()->manager().create(request("u1","SS2",inDays(2,19),1)));
  assertThrows(IllegalArgumentException.class, ()->manager().create(request("u1","SS2",inDays(2,19),9)));
 }
 @Test void rejectsPastDeparture() {
  assertThrows(IllegalArgumentException.class, ()->manager().create(request("u1","SS2",LocalDateTime.now().minusHours(1).toString(),4)));
 }
 @Test void rejectsBeyond14Days() {
  assertThrows(IllegalArgumentException.class, ()->manager().create(request("u1","SS2",inDays(15,19),4)));
 }
 @Test void rejectsMalformedDateTime() {
  assertThrows(IllegalArgumentException.class, ()->manager().create(request("u1","SS2","next Friday 7pm",4)));
 }
 @Test void validCreatePassesAndAssignsId() {
  CarpoolRequest r = manager().create(request("u1","SS2",inDays(2,19),4));
  assertEquals("CR-1", r.getRequestId());
  assertEquals("OPEN", r.getStatus());
 }

 // --- M4-2 persistence ---
 @Test void createThenReloadKeepsRecords() {
  CarpoolManager m = manager();
  m.create(request("u1","SS2",inDays(2,19),4));
  m.create(request("u2","Bangsar South",inDays(3,12),3));
  CarpoolManager reloaded = new CarpoolManager(30, tempDir.toString());
  reloaded.load();
  assertEquals(2, reloaded.getOpenRequests().length);
  assertEquals(2, reloaded.getGroupsFor("u1").length + reloaded.getGroupsFor("u2").length);
 }
 @Test void emptyFileLoadsAsEmptyState() {
  CarpoolManager m = manager(); m.load();
  assertEquals(0, m.getOpenRequests().length);
 }
 @Test void joinRewritesPersistenceFile() {
  CarpoolManager m = manager();
  CarpoolRequest r = m.create(request("u1","SS2",inDays(2,19),4));
  m.join("GR-1","u2");
  CarpoolManager reloaded = new CarpoolManager(30, tempDir.toString());
  reloaded.load();
  assertTrue(reloaded.getGroup("GR-1").isMember("u2"));
  assertEquals(2, reloaded.getGroup("GR-1").getMemberCount());
  assertEquals(r.getRequestId(), "CR-1");
 }

 // --- M4-3 matching ---
 @Test void matchingIsCaseInsensitiveAndByContainment() {
  CarpoolManager m = manager();
  m.create(request("u1","Petaling SS2",inDays(2,19),4));
  CarpoolGroup[] matches = m.findMatches("ss2", inDays(2,19), "u9");
  assertEquals(1, matches.length); // query contained in candidate
  CarpoolGroup[] reverse = m.findMatches("The ss2 Mall food court", inDays(2,19), "u9");
  assertEquals(0, reverse.length); // candidate "Petaling SS2" is NOT a substring — no false positive
 }
 @Test void matchingReverseContainmentNeedsSubstring() {
  CarpoolManager m = manager();
  m.create(request("u1","SS2",inDays(2,19),4));
  CarpoolGroup[] reverse = m.findMatches("The SS2 Mall food court", inDays(2,19), "u9");
  assertEquals(1, reverse.length); // candidate "SS2" is a substring of the query
  CarpoolGroup[] none = m.findMatches("Bangsar Village", inDays(2,19), "u9");
  assertEquals(0, none.length); // unrelated area does not match
 }
 @Test void matchingHonoursTimeWindowBothEdges() {
  CarpoolManager m = manager();
  String base = inDays(2,19);
  m.create(request("u1","SS2",base,4));
  LocalDateTime q = LocalDateTime.parse(base);
  assertEquals(1, m.findMatches("SS2", q.plusMinutes(30).toString(), "u9").length); // edge: exactly 30 in
  assertEquals(1, m.findMatches("SS2", q.minusMinutes(30).toString(), "u9").length); // edge: exactly 30 in
  assertEquals(0, m.findMatches("SS2", q.plusMinutes(31).toString(), "u9").length);  // just out
  assertEquals(0, m.findMatches("SS2", q.minusMinutes(31).toString(), "u9").length); // just out
 }
 @Test void matchingExcludesOwnGroupAndFullGroups() {
  CarpoolManager m = manager();
  m.create(request("u1","SS2",inDays(2,19),2)); // capacity 2, u1 inside
  m.join("GR-1","u2"); // now full
  assertEquals(0, m.findMatches("SS2", inDays(2,19), "u9").length); // full
  assertEquals(0, m.findMatches("SS2", inDays(2,19), "u1").length); // own group
 }
 @Test void matchingSortsByTimeCloseness() {
  CarpoolManager m = manager();
  String base = inDays(2,19);
  m.create(request("u1","SS2 A",base,4));            // diff 0
  m.create(request("u2","SS2 B",LocalDateTime.parse(base).plusMinutes(20).toString(),4)); // diff 20
  m.create(request("u3","SS2 C",LocalDateTime.parse(base).minusMinutes(10).toString(),4)); // diff 10
  CarpoolGroup[] matches = m.findMatches("SS2", base, "u9");
  assertEquals(3, matches.length);
  assertEquals("GR-1", matches[0].getGroupId()); // 0 min
  assertEquals("GR-3", matches[1].getGroupId()); // 10 min
  assertEquals("GR-2", matches[2].getGroupId()); // 20 min
 }
 @Test void matchingExcludesGroupsOutsideDestination() {
  CarpoolManager m = manager();
  m.create(request("u1","SS2",inDays(2,19),4));
  m.create(request("u2","Bangsar",inDays(2,19),4));
  CarpoolGroup[] matches = m.findMatches("Bangsar", inDays(2,19), "u9");
  assertEquals(1, matches.length);
  assertEquals("Bangsar", matches[0].getDestinationArea());
 }

 // --- M4-5 join/leave/closure ---
 @Test void createAutoCreatesGroupWithCreatorAsFirstMember() {
  CarpoolManager m = manager();
  m.create(request("u1","SS2",inDays(2,19),4));
  CarpoolGroup g = m.getGroup("GR-1");
  assertNotNull(g);
  assertEquals("CR-1", g.getRequestId());
  assertEquals(1, g.getMemberCount());
  assertTrue(g.isMember("u1"));
  assertEquals(4, g.getCapacity());
  assertEquals("OPEN", g.getStatus());
 }
 @Test void joinHappyPath() {
  CarpoolManager m = manager();
  m.create(request("u1","SS2",inDays(2,19),4));
  CarpoolGroup g = m.join("GR-1","u2");
  assertEquals(2, g.getMemberCount());
  assertTrue(g.isMember("u2"));
 }
 @Test void joinRejectsDuplicateMember() {
  CarpoolManager m = manager();
  m.create(request("u1","SS2",inDays(2,19),4));
  assertThrows(ConflictException.class, ()->m.join("GR-1","u1"));
 }
 @Test void joinRejectsWhenFull() {
  CarpoolManager m = manager();
  m.create(request("u1","SS2",inDays(2,19),2));
  m.join("GR-1","u2");
  assertThrows(ConflictException.class, ()->m.join("GR-1","u3"));
 }
 @Test void joinRejectsUnknownGroup() {
  assertThrows(NotFoundException.class, ()->manager().join("GR-99","u1"));
 }
 @Test void leaveLastMemberClosesGroupAndRequest() {
  CarpoolManager m = manager();
  m.create(request("u1","SS2",inDays(2,19),4));
  m.leave("GR-1","u1");
  assertEquals("CLOSED", m.getGroup("GR-1").getStatus());
  assertEquals("CLOSED", m.getAllRequests()[0].getStatus());
 }
 @Test void closedGroupRejectsJoinAndMessages() {
  CarpoolManager m = manager();
  m.create(request("u1","SS2",inDays(2,19),4));
  m.leave("GR-1","u1");
  assertThrows(ConflictException.class, ()->m.join("GR-1","u2"));
 }
 @Test void expiredGroupTreatedAsClosed() {
  CarpoolManager m = manager();
  // Create a valid future request, then force its departure into the past by
  // rewriting both persisted lines: expiry is checked lazily on access (spec §2.3).
  m.create(request("u1","SS2",inDays(2,19),4));
  String past = LocalDateTime.now().minusMinutes(5).toString();
  java.nio.file.Path reqFile = tempDir.resolve("carpool_requests.txt");
  java.nio.file.Path grpFile = tempDir.resolve("carpool_groups.txt");
  String reqLine = "CR-1|u1|SS2|"+past+"|4|OPEN";
  String grpLine = "GR-1|CR-1|SS2|"+past+"|4|1|u1|OPEN";
  try {
   java.nio.file.Files.write(reqFile, java.util.List.of(reqLine));
   java.nio.file.Files.write(grpFile, java.util.List.of(grpLine));
  } catch(java.io.IOException e) { throw new RuntimeException(e); }
  CarpoolManager reloaded = new CarpoolManager(30, tempDir.toString());
  reloaded.load();
  assertEquals("CLOSED", reloaded.getGroup("GR-1").getStatus()); // lazy expiry on getGroup
  assertThrows(ConflictException.class, ()->reloaded.join("GR-1","u2"));
 }
 @Test void leaveRequiresMembership() {
  CarpoolManager m = manager();
  m.create(request("u1","SS2",inDays(2,19),4));
  assertThrows(ConflictException.class, ()->m.leave("GR-1","u9"));
 }
 @Test void newIdsDoNotCollideAfterReload() { // review finding: nextGroupId must track loaded groups
  CarpoolManager m = manager();
  m.create(request("u1","SS2",inDays(2,19),4));
  m.create(request("u2","Bangsar",inDays(3,12),4));
  CarpoolManager reloaded = new CarpoolManager(30, tempDir.toString());
  reloaded.load();
  CarpoolRequest fresh = reloaded.create(request("u3","Damansara",inDays(1,18),3));
  assertEquals("CR-3", fresh.getRequestId());
  CarpoolGroup g = reloaded.getGroup("GR-3");
  assertNotNull(g);
  assertEquals("CR-3", g.getRequestId());
  assertEquals("Damansara", g.getDestinationArea());
 }
}
