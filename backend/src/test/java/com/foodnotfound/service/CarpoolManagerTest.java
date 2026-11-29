package com.foodnotfound.service;
import com.foodnotfound.model.CarpoolGroup;
import com.foodnotfound.model.CarpoolRequest;
import com.foodnotfound.util.TimeUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

/** Validation, persistence, lifecycle, creator role, concurrency (spec v2 §3). */
class CarpoolManagerTest {
 @TempDir Path tempDir;
 static final String A="26000001", B="26000002", C="26000003", D="26000004";

 @AfterEach void resetClock() { TimeUtil.resetClock(); }

 private CarpoolManager manager() { CarpoolManager m = new CarpoolManager(30, tempDir.toString()); m.load(); return m; }
 static String inDays(long days, int hour) { return TimeUtil.minutes(TimeUtil.now().plusDays(days).withHour(hour).withMinute(0)); }
 static String plus(String base, long minutes) { return TimeUtil.minutes(LocalDateTime.parse(base).plusMinutes(minutes)); }

 static CarpoolRequest request(String userId, String dest, String when, int size) {
  CarpoolRequest r = new CarpoolRequest();
  r.setUserId(userId); r.setDestinationArea(dest); r.setDepartureDateTime(when); r.setPreferredGroupSize(size);
  return r;
 }

 // --- validation ---
 @Test void rejectsBlankOrShortDestination() {
  assertThrows(IllegalArgumentException.class, ()->manager().create(request(A,"",inDays(2,19),4)));
  assertThrows(IllegalArgumentException.class, ()->manager().create(request(A,null,inDays(2,19),4)));
  assertThrows(IllegalArgumentException.class, ()->manager().create(request(A,"S",inDays(2,19),4)));
 }
 @Test void rejectsHtmlAndPipesInDestination() { // #19
  assertThrows(IllegalArgumentException.class, ()->manager().create(request(A,"<b>SS2</b>",inDays(2,19),4)));
  assertThrows(IllegalArgumentException.class, ()->manager().create(request(A,"SS2|x",inDays(2,19),4)));
 }
 @Test void rejectsGroupSizeOutOfRange() {
  assertThrows(IllegalArgumentException.class, ()->manager().create(request(A,"SS2",inDays(2,19),1)));
  assertThrows(IllegalArgumentException.class, ()->manager().create(request(A,"SS2",inDays(2,19),9)));
 }
 @Test void rejectsPastAndTooSoonDeparture() { // #30 15-minute lead
  assertThrows(IllegalArgumentException.class, ()->manager().create(request(A,"SS2",TimeUtil.minutes(TimeUtil.now().minusHours(1)),4)));
  assertThrows(IllegalArgumentException.class, ()->manager().create(request(A,"SS2",TimeUtil.minutes(TimeUtil.now().plusMinutes(5)),4)));
  assertNotNull(manager().create(request(A,"SS2",TimeUtil.minutes(TimeUtil.now().plusMinutes(20)),4)));
 }
 @Test void rejectsBeyond14Days() {
  assertThrows(IllegalArgumentException.class, ()->manager().create(request(A,"SS2",inDays(15,19),4)));
 }
 @Test void rejectsMalformedAndZonedDateTime() {
  assertThrows(IllegalArgumentException.class, ()->manager().create(request(A,"SS2","next Friday 7pm",4)));
  IllegalArgumentException z = assertThrows(IllegalArgumentException.class, ()->manager().create(request(A,"SS2",inDays(2,19)+"Z",4)));
  assertTrue(z.getMessage().contains("Malaysia local time"));
  assertThrows(IllegalArgumentException.class, ()->manager().create(request(A,"SS2",inDays(2,19)+"+08:00",4)));
 }
 @Test void rejectsNonStudentIds() { // #11
  assertThrows(IllegalArgumentException.class, ()->manager().create(request("u1","SS2",inDays(2,19),4)));
  assertThrows(IllegalArgumentException.class, ()->manager().create(request("2600000","SS2",inDays(2,19),4)));
 }
 @Test void normalisesTimeAreaPickupAndReturn() { // #21 #22 #25 #26 #45
  CarpoolRequest r = request(A,"  mid   valley ",inDays(2,19)+":45",4);
  r.setPickupPoint("kk 8"); r.setReturnBy("9:30");
  manager().create(r);
  assertEquals("Mid Valley", r.getDestinationArea());
  assertEquals(inDays(2,19), r.getDepartureDateTime()); // seconds dropped
  assertEquals("KK8", r.getPickupPoint());
  assertEquals("09:30", r.getReturnBy());
  CarpoolRequest bad = request(B,"SS2",inDays(2,19),4); bad.setReturnBy("25:00");
  assertThrows(IllegalArgumentException.class, ()->manager().create(bad));
 }
 @Test void validCreateAssignsIdsAndCreator() {
  CarpoolManager m = manager();
  CarpoolRequest r = m.create(request(A,"SS2",inDays(2,19),4));
  assertEquals("CR-1", r.getRequestId());
  CarpoolGroup g = m.getGroup("GR-1");
  assertEquals(A, g.getCreatorId());
  assertTrue(g.isMember(A));
  assertEquals("OPEN", g.getStatus());
 }

 // --- #23 duplicates, time conflicts, MATCHES_EXIST ---
 @Test void duplicateGroupRejectedWithGroupId() {
  CarpoolManager m = manager();
  m.create(request(A,"SS2",inDays(2,19),4));
  CarpoolException e = assertThrows(ConflictException.class, ()->m.create(request(A,"ss 2",plus(inDays(2,19),10),4)));
  assertEquals("DUPLICATE_GROUP", e.getCode());
  assertEquals("GR-1", e.getGroupId());
 }
 @Test void timeConflictOnCreateAndJoin() {
  CarpoolManager m = manager();
  m.create(request(A,"SS2",inDays(2,19),4));
  CarpoolException e = assertThrows(ConflictException.class, ()->m.create(request(A,"Bangsar",plus(inDays(2,19),45),4)));
  assertEquals("TIME_CONFLICT", e.getCode());
  m.create(request(B,"Bangsar",plus(inDays(2,19),45),4)); // GR-2
  CarpoolException j = assertThrows(ConflictException.class, ()->m.join("GR-2", A));
  assertEquals("TIME_CONFLICT", j.getCode());
  assertNotNull(m.create(request(A,"Bangsar",plus(inDays(2,19),90),4))); // > 60 min apart is fine
 }
 @Test void matchesExistUnlessForced() { // #81
  CarpoolManager m = manager();
  m.create(request(A,"SS2",inDays(2,19),4));
  CarpoolException e = assertThrows(ConflictException.class, ()->m.createGroup(request(B,"SS2",plus(inDays(2,19),10),4), false));
  assertEquals("MATCHES_EXIST", e.getCode());
  assertEquals(1, e.getMatches().length);
  assertTrue(e.getMessage().startsWith("1 group already goes to SS2"));
  assertEquals("GR-2", m.createGroup(request(B,"SS2",plus(inDays(2,19),10),4), true).getGroupId());
 }

 // --- persistence ---
 @Test void createThenReloadKeepsRecordsAndIds() {
  CarpoolManager m = manager();
  m.create(request(A,"SS2",inDays(2,19),4));
  m.create(request(B,"Bangsar South",inDays(3,12),3));
  CarpoolManager reloaded = manager();
  assertEquals(2, reloaded.getOpenRequests().length);
  assertEquals(1, reloaded.getGroupsFor(B).length);
  assertEquals("CR-3", reloaded.create(request(C,"Damansara Uptown",inDays(1,18),3)).getRequestId());
  assertEquals("Damansara Uptown", reloaded.getGroup("GR-3").getDestinationArea());
 }
 @Test void legacyV1LinesStillLoad() throws Exception {
  String when = inDays(2,19);
  Files.writeString(tempDir.resolve("carpool_requests.txt"), "CR-4|26000001|SS2|"+when+"|4|OPEN\n");
  Files.writeString(tempDir.resolve("carpool_groups.txt"), "GR-4|CR-4|SS2|"+when+"|4|1|26000001|OPEN\n");
  CarpoolManager m = manager();
  CarpoolGroup g = m.getGroup("gr-4");
  assertEquals(A, g.getCreatorId());
  assertEquals("GR-5", m.createGroup(request(B,"Bangsar",when,4), true).getGroupId());
 }
 @Test void joinRewritesPersistenceFile() {
  CarpoolManager m = manager();
  m.create(request(A,"SS2",inDays(2,19),4));
  m.join("GR-1",B);
  CarpoolGroup g = manager().getGroup("GR-1");
  assertTrue(g.isMember(B));
  assertEquals(2, g.getMemberCount());
 }
 @Test void idsNeverReusedAfterCompaction() { // #11 + #46
  CarpoolManager m = manager();
  m.create(request(A,"SS2",inDays(1,19),4));
  m.leave("GR-1", A);
  TimeUtil.shiftMinutes(3*24*60); // 3 days later the closed group is compacted away
  CarpoolManager later = manager();
  assertNull(later.getGroup("GR-1"));
  assertEquals("GR-2", later.createGroup(request(B,"SS2",TimeUtil.minutes(TimeUtil.now().plusDays(1)),4), true).getGroupId());
 }

 // --- join / leave / closure ---
 @Test void joinCodes() {
  CarpoolManager m = manager();
  m.create(request(A,"SS2",inDays(2,19),2));
  CarpoolException already = assertThrows(ConflictException.class, ()->m.join("GR-1",A));
  assertEquals("ALREADY_MEMBER", already.getCode());
  assertEquals("GR-1", already.getGroupId()); // frontend can jump to the group
  CarpoolGroup g = m.join("gr-1",B); // #11 case-insensitive id
  assertEquals("FULL", g.getStatus()); // #28
  assertEquals("GROUP_FULL", assertThrows(ConflictException.class, ()->m.join("GR-1",C)).getCode());
  assertThrows(NotFoundException.class, ()->m.join("GR-99",C));
 }
 @Test void fullGroupReopensWhenSomeoneLeaves() {
  CarpoolManager m = manager();
  m.create(request(A,"SS2",inDays(2,19),2));
  m.join("GR-1",B);
  assertEquals("OPEN", m.leave("GR-1",B).getStatus());
 }
 @Test void leaveLastMemberClosesEveryoneLeft() {
  CarpoolManager m = manager();
  m.create(request(A,"SS2",inDays(2,19),4));
  CarpoolGroup g = m.leave("GR-1",A);
  assertEquals("CLOSED", g.getStatus());
  assertEquals("EVERYONE_LEFT", g.getClosedReason());
  assertNotNull(g.getClosedAt());
  assertEquals("CLOSED", m.getAllRequests()[0].getStatus());
  assertEquals("GROUP_CLOSED", assertThrows(ConflictException.class, ()->m.join("GR-1",B)).getCode());
 }
 @Test void leaveRequiresMembership() {
  CarpoolManager m = manager();
  m.create(request(A,"SS2",inDays(2,19),4));
  assertEquals("NOT_MEMBER", assertThrows(ForbiddenException.class, ()->m.leave("GR-1",D)).getCode());
 }

 // --- #5 DEPARTED / CLOSED transitions with a shifted clock, #42 recent groups, #46 compaction ---
 @Test void departedThenTripFinishedThenCompacted() {
  CarpoolManager m = manager();
  String dep = TimeUtil.minutes(TimeUtil.now().plusHours(1));
  m.create(request(A,"SS2",dep,4));
  m.join("GR-1",B);
  TimeUtil.shiftMinutes(61);
  CarpoolGroup g = m.getGroup("GR-1");
  assertEquals("DEPARTED", g.getStatus());
  assertTrue(m.isChatOpen("GR-1"));
  assertEquals("DEPARTED", assertThrows(ConflictException.class, ()->m.join("GR-1",C)).getCode());
  assertEquals(0, m.findMatches("SS2", dep, C).length);
  TimeUtil.shiftMinutes(60+3*60+1); // departure + 3 h
  g = m.getGroup("GR-1");
  assertEquals("CLOSED", g.getStatus());
  assertEquals("TRIP_FINISHED", g.getClosedReason());
  assertEquals(1, m.getGroupsFor(B).length); // still visible to members for 24 h
  TimeUtil.shiftMinutes(60+3*60+24*60+5);
  assertEquals(0, m.getGroupsFor(B).length);
  assertNull(m.getGroup("GR-1"));
  assertEquals(0, m.getAllRequests().length);
 }

 // --- #31 #32 creator role ---
 @Test void creatorEditsAndOthersCannot() {
  CarpoolManager m = manager();
  m.create(request(A,"SS2",inDays(2,19),4));
  m.join("GR-1",B); m.join("GR-1",C);
  assertEquals("NOT_CREATOR", assertThrows(ForbiddenException.class, ()->m.edit("GR-1",B,null,5,null,null)).getCode());
  assertThrows(IllegalArgumentException.class, ()->m.edit("GR-1",A,null,2,null,null)); // below 3 members
  CarpoolGroup g = m.edit("GR-1",A,plus(inDays(2,19),30),5,"Main gate","22:00");
  assertEquals(5, g.getCapacity());
  assertEquals("Main Gate", g.getPickupPoint());
  assertEquals("22:00", g.getReturnBy());
  assertEquals(plus(inDays(2,19),30), g.getDepartureDateTime());
  assertNull(m.edit("GR-1",A,null,null,"",null).getPickupPoint()); // "" clears
 }
 @Test void creatorRemovesMemberAndHandsOverOnLeave() {
  CarpoolManager m = manager();
  m.create(request(A,"SS2",inDays(2,19),4));
  m.join("GR-1",B); m.join("GR-1",C);
  assertEquals("NOT_CREATOR", assertThrows(ForbiddenException.class, ()->m.removeMember("GR-1",B,C)).getCode());
  assertFalse(m.removeMember("GR-1",A,C).isMember(C));
  CarpoolGroup g = m.leave("GR-1",A);
  assertEquals(B, g.getCreatorId());
 }

 // --- #6 last-seat race ---
 @Test void twentyThreadsRaceForOneSeat() throws Exception {
  CarpoolManager m = manager();
  m.create(request(A,"SS2",inDays(2,19),2));
  AtomicInteger ok = new AtomicInteger(), full = new AtomicInteger();
  CountDownLatch start = new CountDownLatch(1);
  Thread[] t = new Thread[20];
  for(int i=0;i<20;i++) {
   String user = String.valueOf(26100000+i);
   t[i] = new Thread(()->{
    try { start.await(); m.join("GR-1", user); ok.incrementAndGet(); }
    catch(ConflictException e) { full.incrementAndGet(); }
    catch(InterruptedException ignored) {}
   });
   t[i].start();
  }
  start.countDown();
  for(Thread x:t) x.join();
  assertEquals(1, ok.get());
  assertEquals(19, full.get());
  assertEquals(2, manager().getGroup("GR-1").getMemberCount());
 }
}
