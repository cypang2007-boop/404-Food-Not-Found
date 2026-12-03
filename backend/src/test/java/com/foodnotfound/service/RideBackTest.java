package com.foodnotfound.service;

import com.foodnotfound.model.*;
import com.foodnotfound.util.TimeUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Ride back together: a team-only return leg. Members say "riding back" or "own way"; the ride-back fare is split
 * among the riders only; the chat stays open until an hour after the ride back; the board never lists it.
 * "Now" is frozen at Sun 29 Nov 2026, 16:00 Malaysia time.
 */
class RideBackTest {
 @TempDir Path dir;
 static final ZoneId KL = ZoneId.of("Asia/Kuala_Lumpur");
 static final String A = "26000001", B = "26000002", C = "26000003", D = "26000004";

 private CarpoolManager cp;
 private final String[] system = new String[50];
 private int systemCount = 0;

 @BeforeEach void setUp() {
  at(16, 0);
  cp = new CarpoolManager(30, dir.toString()); cp.load();
  cp.setEvents(new CarpoolManager.Events() {
   public void systemMessage(String groupId, String text) { system[systemCount++] = text; }
   public void groupClosed(String groupId) {}
  });
 }
 @AfterEach void reset() { TimeUtil.resetClock(); }

 private static void at(int h, int m) { at(29, h, m); }
 private static void at(int day, int h, int m) {
  TimeUtil.useClock(Clock.fixed(LocalDateTime.of(2026, 11, day, h, m).atZone(KL).toInstant(), KL));
 }
 private String group(String user, String when, String returnBy) {
  CarpoolRequest r = new CarpoolRequest();
  r.setUserId(user); r.setDestinationArea("SS2"); r.setDepartureDateTime(when); r.setPreferredGroupSize(4);
  r.setReturnBy(returnBy);
  return cp.createGroup(r, true).getGroupId();
 }
 private String lastSystem() { return systemCount==0 ? null : system[systemCount-1]; }

 @Test void creatorRidesBackByDefaultAndOthersChoose() {
  String id = group(A, "2026-11-29T19:00", "21:30");
  cp.join(id, B); cp.join(id, C);
  CarpoolGroup g = cp.getGroup(id);
  assertArrayEquals(new String[]{A}, g.getBackRiders(), "whoever plans the ride back rides it");
  cp.setRideBack(id, B, true);
  cp.setRideBack(id, C, false);
  assertArrayEquals(new String[]{A, B}, g.getBackRiders());
  assertArrayEquals(new String[]{C}, g.getOwnWay());
  assertTrue(lastSystem().contains("own way"), lastSystem());
  cp.setRideBack(id, C, true); // changing your mind moves you across
  assertArrayEquals(new String[]{A, B, C}, g.getBackRiders());
  assertEquals(0, g.getOwnWay().length);
 }

 @Test void noReturnTimeMeansNoRideBack() {
  String id = group(A, "2026-11-29T19:00", null);
  CarpoolGroup g = cp.getGroup(id);
  assertEquals(0, g.getBackRiders().length);
  ConflictException e = assertThrows(ConflictException.class, () -> cp.setRideBack(id, A, true));
  assertEquals("NO_RIDE_BACK", e.getCode());
 }

 @Test void outsidersCannotPlanSomeoneElsesRideBack() {
  String id = group(A, "2026-11-29T19:00", "21:30");
  assertThrows(ForbiddenException.class, () -> cp.setRideBack(id, D, true));
  assertThrows(ForbiddenException.class, () -> cp.setBackFare(id, D, 1200));
 }

 @Test void backFareIsSplitOnlyAmongRiders() {
  String id = group(A, "2026-11-29T19:00", "21:30");
  cp.join(id, B); cp.join(id, C);
  cp.setRideBack(id, B, true); cp.setRideBack(id, C, false);
  cp.setBackFare(id, B, 1500);
  GroupView v = cp.view(cp.getGroup(id), 0, null);
  assertEquals(15.0, v.backFareTotal());
  assertEquals(7.5, v.backFarePerPerson(), "RM 15 ÷ 2 riding back, not ÷ 3 members");
  assertTrue(lastSystem().contains("÷ 2 riding back"), lastSystem());
  assertEquals("2026-11-29T21:30", v.returnAt());
 }

 @Test void leavingTheGroupDropsYouFromTheRideBack() {
  String id = group(A, "2026-11-29T19:00", "21:30");
  cp.join(id, B); cp.setRideBack(id, B, true);
  cp.leave(id, B);
  assertArrayEquals(new String[]{A}, cp.getGroup(id).getBackRiders());
 }

 @Test void removingTheReturnTimeCancelsTheRideBack() {
  String id = group(A, "2026-11-29T19:00", "21:30");
  cp.setBackFare(id, A, 1200);
  cp.edit(id, A, null, null, null, "");
  CarpoolGroup g = cp.getGroup(id);
  assertFalse(g.hasRideBack());
  assertEquals(0, g.getBackRiders().length);
  assertNull(g.getBackFareCents());
 }

 @Test void returnPastMidnightIsTheNextDay() {
  String id = group(A, "2026-11-29T23:00", "01:00");
  assertEquals("2026-11-30T01:00", GroupView.returnAt(cp.getGroup(id)));
 }

 @Test void chatStaysOpenUntilAnHourAfterTheRideBack() {
  String id = group(A, "2026-11-29T18:00", "22:30");
  at(21, 30); // 3 h after departure: without a ride back the chat would close now
  assertTrue(cp.getGroup(id).isActive(), "still open: the team rides back at 22:30");
  at(23, 31);
  cp.getOpenGroups(); // any read refreshes the clock-driven status
  assertEquals("CLOSED", cp.getGroup(id).getStatus());
 }

 @Test void rideBackSurvivesARestart() {
  String id = group(A, "2026-11-29T19:00", "21:30");
  cp.join(id, B); cp.join(id, C);
  cp.setRideBack(id, B, true); cp.setRideBack(id, C, false); cp.setBackFare(id, A, 1840);
  CarpoolManager again = new CarpoolManager(30, dir.toString()); again.load();
  CarpoolGroup g = again.getGroup(id);
  assertArrayEquals(new String[]{A, B}, g.getBackRiders());
  assertArrayEquals(new String[]{C}, g.getOwnWay());
  assertEquals(1840, g.getBackFareCents());
 }

 @Test void boardFiltersBySpecificDateAndTimeWindow() {
  group(A, "2026-11-29T19:00", null);
  group(B, "2026-12-02T12:30", null);
  group(C, "2026-12-02T20:00", null);
  assertEquals(2, cp.board(null, "2026-12-02", null, null, null).total(), "both rides on Wed 2 Dec");
  assertEquals(1, cp.board(null, "2026-12-02", "11:00", "15:00", null).total(), "lunch on Wed 2 Dec");
  assertEquals(0, cp.board(null, null, "21:00", "03:00", null).total(), "late night (past midnight) has none");
  assertEquals(1, cp.board(null, null, "19:30", "20:30", null).total(), "around 8 pm ± 30 min finds the 20:00 ride");
  assertThrows(IllegalArgumentException.class, () -> cp.board(null, "2026-13-40", null, null, null));
 }

 @Test void boardFiltersByPickupAndKeepsRidesWithoutOne() {
  CarpoolRequest a = new CarpoolRequest();
  a.setUserId(A); a.setDestinationArea("SS2"); a.setDepartureDateTime("2026-11-29T19:00"); a.setPreferredGroupSize(4); a.setPickupPoint("KK12");
  CarpoolRequest b = new CarpoolRequest();
  b.setUserId(B); b.setDestinationArea("SS2"); b.setDepartureDateTime("2026-11-29T20:00"); b.setPreferredGroupSize(4); b.setPickupPoint("KK8");
  CarpoolRequest c = new CarpoolRequest();
  c.setUserId(C); c.setDestinationArea("SS2"); c.setDepartureDateTime("2026-11-29T21:00"); c.setPreferredGroupSize(4);
  cp.createGroup(a, true); cp.createGroup(b, true); cp.createGroup(c, true);
  RidesBoard board = cp.board(null, null, null, null, null, null, "kk12");
  assertEquals(2, board.total(), "KK12 plus the ride with no pickup point yet; KK8 is left out");
  for(RidesBoard.Section s:board.sections()) for(GroupSummary g:s.groups())
   assertNotEquals("KK8", g.pickupPoint());
 }
}
