package com.foodnotfound.service;

import com.foodnotfound.model.*;
import com.foodnotfound.util.AreaDirectory;
import com.foodnotfound.util.TimeUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Product Direction v3 — rides: per-area cost estimate, real fare split, rides board.
 * "Now" is frozen at Sun 29 Nov 2026, 16:00 Malaysia time (moved forward where a test needs a past group).
 */
class RidesV3Test {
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
   public void systemMessage(String groupId, String text) { system[systemCount++] = groupId+": "+text; }
   public void groupClosed(String groupId) {}
  });
 }
 @AfterEach void reset() { TimeUtil.resetClock(); }

 private static void at(int h, int m) { TimeUtil.useClock(Clock.fixed(LocalDateTime.of(2026, 11, 29, h, m).atZone(KL).toInstant(), KL)); }
 private String group(String user, String area, String when, int size) {
  CarpoolRequest r = new CarpoolRequest();
  r.setUserId(user); r.setDestinationArea(area); r.setDepartureDateTime(when); r.setPreferredGroupSize(size);
  return cp.createGroup(r, true).getGroupId();
 }
 private String lastSystem() { return systemCount==0 ? null : system[systemCount-1]; }

 // ================= 1. cost estimate =================
 @Test void kmFromUmIsKnownForEveryCanonicalAreaAndNullOtherwise() {
  for(String a:AreaDirectory.allAreaNames()) assertNotNull(AreaDirectory.kmFromUM(a), "every canonical area has a km estimate: "+a);
  assertEquals(6.0, AreaDirectory.kmFromUM("SS2"));
  assertEquals(5.0, AreaDirectory.kmFromUM("mid valley megamall"), "aliases resolve");
  assertEquals(10.0, AreaDirectory.kmFromUM("Bukit Bintang"));
  assertNull(AreaDirectory.kmFromUM("Ipoh"));
  assertNull(AreaDirectory.kmFromUM(null));
 }

 @Test void fareEstimateMathsAndLabels() {
  FareEstimate.Rates r = FareEstimate.Rates.DEFAULT; // base 5, RM1.0–1.6 per km
  FareEstimate ss2 = FareEstimate.of("SS2", 4, 1, r);     // 6 km: 11.0 → 11, 14.6 → 15
  assertEquals(11, ss2.totalMin()); assertEquals(15, ss2.totalMax());
  assertEquals(3.0, ss2.perPersonMin()); assertEquals(4.0, ss2.perPersonMax()); // 2.75 → 3, 3.75 → 4 (up to RM0.50)
  assertEquals(4, ss2.sharedBy());
  assertEquals("≈ RM 3–4 each if 4 share (estimate)", ss2.label());
  assertEquals(1, ss2.nowSharedBy());
  assertEquals("≈ RM 11–15 if it left now with just 1 rider (estimate)", ss2.nowLabel());
  FareEstimate bangsar = FareEstimate.of("Bangsar", 3, 3, r); // 4 km: 9, 11.4 → 11; ÷3 = 3, 3.67 → 4
  assertEquals("≈ RM 3–4 each if 3 share (estimate)", bangsar.label());
  assertEquals(bangsar.label().replace("if 3 share", "if it left now with 3"), bangsar.nowLabel());
  FareEstimate sentral = FareEstimate.of("KL Sentral", 2, 2, r); // 11/2 = 5.5, 15/2 = 7.5
  assertEquals("≈ RM 5.50–7.50 each if 2 share (estimate)", sentral.label());
  assertEquals("≈ RM 9–12 if you ride alone (estimate)", FareEstimate.of("Bangsar South", 1, 1, new FareEstimate.Rates(6, 1.0, 2.0)).label());
  assertNull(FareEstimate.of("Ipoh", 4, 1, r), "unknown distance → no estimate, never a guess");
  assertTrue(ss2.label().contains("estimate"), "always labelled an estimate");
 }

 @Test void matchesSummariesAndViewsCarryTheEstimate() {
  String g = group(A, "SS2", "2026-11-30T19:00", 4);
  MatchResult m = cp.findExplainedMatches("SS2", "2026-11-30T19:00", B)[0];
  assertEquals("≈ RM 3–4 each if 4 share (estimate)", m.getFareEstimate().label());
  assertEquals("Tomorrow 7:00 pm", m.getDepartureLabel());
  assertTrue(m.toJson().toString().contains("\"fareEstimate\":{"), "MATCHES_EXIST JSON body has it too");
  GroupView v = cp.view(cp.getGroup(g), 0, null);
  assertEquals(4, v.fareEstimate().sharedBy());
  assertEquals("Tomorrow 7:00 pm", v.departureLabel());
  assertEquals("in 1 day", v.leavesIn());
  assertNull(v.fareTotal()); assertNull(v.farePerPerson());
  String unknown = group(B, "Ipoh Old Town", "2026-11-30T21:00", 3);
  assertNull(cp.view(cp.getGroup(unknown), 0, null).fareEstimate());
 }

 @Test void departureLabelsAndCountdown() {
  assertEquals("Tonight 7:30 pm", TimeUtil.departureLabel(LocalDateTime.of(2026, 11, 29, 19, 30)));
  assertEquals("Today 4:30 pm", TimeUtil.departureLabel(LocalDateTime.of(2026, 11, 29, 16, 30)));
  assertEquals("Tomorrow 7:00 pm", TimeUtil.departureLabel(LocalDateTime.of(2026, 11, 30, 19, 0)));
  assertEquals("Fri 4 Dec, 7:00 pm", TimeUtil.departureLabel(LocalDateTime.of(2026, 12, 4, 19, 0)));
  assertEquals("Tomorrow 12:15 am", TimeUtil.departureLabel(LocalDateTime.of(2026, 11, 30, 0, 15)));
  assertEquals("in 2 h 10 min", TimeUtil.leavesIn(LocalDateTime.of(2026, 11, 29, 18, 10)));
  assertEquals("in 25 min", TimeUtil.leavesIn(LocalDateTime.of(2026, 11, 29, 16, 25)));
  assertEquals("in 3 h", TimeUtil.leavesIn(LocalDateTime.of(2026, 11, 29, 19, 0)));
  assertEquals("departed", TimeUtil.leavesIn(LocalDateTime.of(2026, 11, 29, 15, 0)));
 }

 // ================= 2. fare split =================
 @Test void fareSetByAMemberPostsSystemMessageAndFollowsMembership() {
  String g = group(A, "SS2", "2026-11-29T19:00", 4);
  cp.join(g, B); cp.join(g, C);
  CarpoolGroup grp = cp.setFare(g, A, 1840);
  assertEquals(g+": 26000001 set the Grab fare: RM 18.40 ÷ 3 = RM 6.15 each", lastSystem());
  GroupView v = cp.view(grp, 0, null);
  assertEquals(18.4, v.fareTotal());
  assertEquals(6.15, v.farePerPerson());
  cp.join(g, D);                                                // 4 now: 4.60
  assertEquals(4.6, cp.view(cp.getGroup(g), 0, null).farePerPerson());
  cp.leave(g, C); cp.leave(g, D);                               // 2 now: 9.20
  assertEquals(9.2, cp.view(cp.getGroup(g), 0, null).farePerPerson());
  int before = systemCount;
  cp.setFare(g, B, 1840);
  assertEquals(before, systemCount, "the same fare again posts nothing");
  cp.setFare(g, B, null);
  assertEquals(g+": 26000002 cleared the Grab fare", lastSystem());
  assertNull(cp.view(cp.getGroup(g), 0, null).fareTotal());
 }

 @Test void fareIsMembersOnlyValidatedAndClosedGroupsRefuse() {
  String g = group(A, "SS2", "2026-11-29T19:00", 4);
  ForbiddenException f = assertThrows(ForbiddenException.class, () -> cp.setFare(g, B, 1000));
  assertEquals("NOT_MEMBER", f.getCode());
  assertThrows(IllegalArgumentException.class, () -> cp.setFare(g, A, 49));
  assertThrows(IllegalArgumentException.class, () -> cp.setFare(g, A, 50001));
  cp.setFare(g, A, 50); cp.setFare(g, A, 50000); // both limits are allowed
  assertEquals(1840, CarpoolManager.parseFareCents("18.40"));
  assertEquals(1840, CarpoolManager.parseFareCents("18.4"));
  assertEquals(1800, CarpoolManager.parseFareCents("18"));
  assertEquals(1840, CarpoolManager.parseFareCents("18.400"), "trailing zeros are still 2 decimals");
  for(String bad:new String[]{"18.405", "0.49", "500.01", "-3", "abc", ""})
   assertThrows(IllegalArgumentException.class, () -> CarpoolManager.parseFareCents(bad), bad);
  assertEquals(615, GroupView.perPersonCents(1840, 3));
  assertEquals(335, GroupView.perPersonCents(1000, 3), "333.3 → 335: shares always cover the fare");
  assertEquals(600, GroupView.perPersonCents(1800, 3));
  cp.leave(g, A); // last one out → CLOSED
  ConflictException c = assertThrows(ConflictException.class, () -> cp.setFare(g, A, 1000));
  assertEquals("GROUP_CLOSED", c.getCode());
 }

 @Test void farePersistsAtTheEndOfTheLineAndLegacyLinesStillLoad() throws Exception {
  String g = group(A, "Mid Valley", "2026-11-30T19:00", 3);
  cp.setFare(g, A, 1840);
  String line = Files.readAllLines(dir.resolve("carpool_groups.txt")).get(0);
  // fare is field 14 (index 13); the optional restaurantId (empty here) follows it
  assertEquals("18.40", line.split("[|]", -1)[13], line);
  CarpoolManager again = new CarpoolManager(30, dir.toString()); again.load();
  assertEquals(1840, again.getGroup(g).getFareCents());
  // a v2 line (13 fields, no fare) and a v1 line (8 fields) load with no fare
  Files.writeString(dir.resolve("carpool_groups.txt"),
   "GR-7|CR-7|SS2|2026-11-30T20:00|4|1|26000005|OPEN|26000005||||\nGR-8|CR-8|SS3|2026-11-30T20:00|4|1|26000006|OPEN\n");
  CarpoolManager legacy = new CarpoolManager(30, dir.toString()); legacy.load();
  assertNull(legacy.getGroup("GR-7").getFareCents());
  assertNull(legacy.getGroup("GR-8").getFareCents());
  assertEquals(1, legacy.getGroup("GR-8").getMemberCount());
 }

 // ================= 3. rides board =================
 @Test void boardSectionsSortingFullIncludedPastExcluded() {
  String past = group(A, "Bangsar", "2026-11-29T16:30", 4);
  String tonightSs2 = group(A, "SS2", "2026-11-29T19:00", 4);
  String tonightBangsar = group(B, "Bangsar", "2026-11-29T18:00", 4);
  String tomorrowSs3 = group(C, "SS3", "2026-11-30T19:00", 4);
  String full = group(D, "SS2", "2026-11-30T20:00", 2); cp.join(full, "26000007");
  String laterMv = group(B, "Mid Valley", "2026-12-02T19:00", 4);
  String nextKlcc = group(C, "KLCC", "2026-12-08T19:00", 4);
  at(16, 40); // the 16:30 group has left
  RidesBoard b = cp.board(null, null, null, null, null);
  assertEquals(6, b.total());
  assertEquals(4, b.sections().length);
  assertEquals("tonight", b.sections()[0].key()); assertEquals("Tonight", b.sections()[0].title());
  assertEquals("tomorrow", b.sections()[1].key()); assertEquals("Tomorrow · Mon 30 Nov", b.sections()[1].title());
  assertEquals("later", b.sections()[2].key()); assertEquals("Later this week", b.sections()[2].title());
  assertEquals("next", b.sections()[3].key()); assertEquals("Next week", b.sections()[3].title());
  GroupSummary[] tonight = b.sections()[0].groups();
  assertEquals(tonightBangsar, tonight[0].groupId(), "sorted by departure");
  assertEquals(tonightSs2, tonight[1].groupId());
  assertEquals("Tonight 7:00 pm", tonight[1].departureLabel());
  assertEquals("in 2 h 20 min", tonight[1].leavesIn());
  assertEquals("≈ RM 3–4 each if 4 share (estimate)", tonight[1].fareEstimate().label());
  GroupSummary fullCard = b.sections()[1].groups()[1];
  assertEquals(full, fullCard.groupId());
  assertEquals("FULL", fullCard.status()); assertEquals(0, fullCard.seatsLeft());
  assertEquals(tomorrowSs3, b.sections()[1].groups()[0].groupId());
  assertEquals(laterMv, b.sections()[2].groups()[0].groupId());
  assertEquals(nextKlcc, b.sections()[3].groups()[0].groupId());
  for(RidesBoard.Section s:b.sections()) for(GroupSummary g:s.groups()) {
   assertNotEquals(past, g.groupId(), "departed groups are not on the board");
   assertNull(g.mine(), "signed out → mine is null");
   assertNull(g.nearby(), "no area filter → nearby is null");
  }
 }

 @Test void boardDayAreaTimeAndMineFilters() {
  String ss2 = group(A, "SS2", "2026-11-29T19:00", 4);
  String bangsar = group(B, "Bangsar", "2026-11-29T18:00", 4);
  String ss3 = group(C, "SS3", "2026-11-30T19:00", 4);
  String ss2Late = group(D, "SS2", "2026-11-30T22:30", 4);
  String week = group(B, "SS2", "2026-12-08T19:00", 4);
  assertEquals(2, cp.board(null, "today", null, null, null).total());
  assertEquals(2, cp.board(null, "tomorrow", null, null, null).total());
  assertEquals(4, cp.board(null, "week", null, null, null).total(), "week = the next 7 days");
  RidesBoard area = cp.board("ss 2", null, null, null, null);
  assertEquals(4, area.total(), "SS2 + its neighbour SS3, not Bangsar");
  for(RidesBoard.Section s:area.sections()) for(GroupSummary g:s.groups()) {
   assertNotEquals(bangsar, g.groupId());
   assertEquals(g.groupId().equals(ss3), Boolean.TRUE.equals(g.nearby()), "neighbours flagged nearby");
   assertNotNull(g.nearby());
  }
  RidesBoard window = cp.board(null, null, "18:30", "19:30", null);
  assertEquals(3, window.total(), "19:00 groups only");
  RidesBoard wrap = cp.board(null, null, "22:00", "02:00", null);
  assertEquals(ss2Late, wrap.sections()[0].groups()[0].groupId());
  assertEquals(1, wrap.total());
  RidesBoard mine = cp.board(null, null, null, null, A);
  int flagged = 0;
  for(RidesBoard.Section s:mine.sections()) for(GroupSummary g:s.groups()) {
   assertNotNull(g.mine());
   if(g.mine()) { flagged++; assertEquals(ss2, g.groupId()); }
  }
  assertEquals(1, flagged, "my group is flagged, not hidden");
  assertEquals(5, mine.total());
  assertNotNull(week);
  assertThrows(IllegalArgumentException.class, () -> cp.board(null, "yesterday", null, null, null));
  assertThrows(IllegalArgumentException.class, () -> cp.board(null, null, "7pm", null, null));
  assertThrows(IllegalArgumentException.class, () -> cp.board("<b>", null, null, null, null));
 }

 @Test void boardTodayTitleAndPopularAreasAndEmptySections() {
  RidesBoard empty = cp.board(null, null, null, null, null);
  assertEquals(0, empty.total());
  assertEquals(0, empty.sections().length, "sections with no groups are omitted");
  assertArrayEquals(new String[]{"SS2", "Mid Valley", "Bangsar", "KL Sentral", "Bukit Bintang", "SS15"}, empty.popularAreas());
  group(A, "Bangsar", "2026-11-29T16:50", 4);
  group(B, "Bangsar", "2026-11-30T19:00", 4);
  group(C, "TTDI", "2026-11-30T20:00", 4);
  group(D, "TTDI", "2026-11-30T21:00", 4);
  group("26000005", "TTDI", "2026-12-01T21:00", 4);
  RidesBoard b = cp.board(null, null, null, null, null);
  assertEquals("Today", b.sections()[0].title(), "a 4:50 pm ride is not 'tonight'");
  String[] pop = b.popularAreas();
  assertEquals("TTDI", pop[0]); assertEquals("Bangsar", pop[1]);
  assertEquals("SS2", pop[2], "then the default list, without repeating Bangsar");
  int bangsar = 0; for(String p:pop) if(p.equals("Bangsar")) bangsar++;
  assertEquals(1, bangsar);
  assertTrue(pop.length<=8);
 }
}
