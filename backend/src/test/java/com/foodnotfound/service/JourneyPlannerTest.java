package com.foodnotfound.service;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Bus and train journeys on the real Rapid KL timetables in data/gtfs (rail.zip, bus.zip, feeder.zip).
 * Golden trips: each expected line was read from the timetable files, not invented.
 */
class JourneyPlannerTest {
 static JourneyPlanner planner;
 static final double KL_GATE_LAT = 3.118731, KL_GATE_LON = 101.662779;
 static final LocalDateTime MON_0715 = LocalDateTime.of(2026, 12, 7, 7, 15);

 @BeforeAll static void load() {
  planner = new JourneyPlanner();
  planner.load();
  assertTrue(planner.isLoaded());
 }

 static String describe(JourneyPlanner.Option o) {
  StringBuilder sb = new StringBuilder(o.minutesLow() + "-" + o.minutesTypical() + "-" + o.minutesHigh() + " min, " + o.changes() + " chg, walk " + o.walkMeters() + " m: ");
  for(JourneyPlanner.Leg l : o.legs()) {
   if(l.mode().equals("WALK")) sb.append("[walk ").append(l.walkMeters()).append(" m to ").append(l.toName()).append("] ");
   else sb.append("[").append(l.line()).append(" ").append(l.fromName()).append(" -> ").append(l.toName()).append(", ")
    .append(l.stops()).append(" stops, ").append(l.rideMin()).append(" min, every ").append(l.everyMin())
    .append(", wait ").append(l.waitMinLow()).append("-").append(l.waitMinHigh())
    .append(l.alsoLines().length > 0 ? ", or " + String.join("/", l.alsoLines()) : "").append("] ");
  }
  return sb.toString();
 }

 @Test void umToFattyChongFindsTheRealBusAndTrainRoutes() {
  long t0 = System.currentTimeMillis();
  JourneyPlanner.Result r = planner.plan(KL_GATE_LAT, KL_GATE_LON, "UM KL Gate", 3.0720428, 101.6526397, "Restoran Fatty Chong", MON_0715);
  long ms = System.currentTimeMillis() - t0;
  for(JourneyPlanner.Option o : r.options()) System.out.println(describe(o));
  System.out.println("search took " + ms + " ms");
  assertTrue(r.options().length >= 2, "several ways there");
  boolean t640 = false;
  for(JourneyPlanner.Option o : r.options()) for(JourneyPlanner.Leg l : o.legs()) if("T640".equals(l.line()) || "640".equals(l.line())) t640 = true;
  assertTrue(t640, "the last stretch is bus T640 or 640 (they stop next to the restaurant)");
  assertTrue(ms < 3000, "fast enough for a page: " + ms + " ms");
 }

 static JourneyPlanner.Result fromGate(double lat, double lon, LocalDateTime when) {
  return planner.plan(KL_GATE_LAT, KL_GATE_LON, "UM KL Gate", lat, lon, "there", when);
 }

 static boolean uses(JourneyPlanner.Result r, String... lines) {
  for(JourneyPlanner.Option o : r.options()) for(JourneyPlanner.Leg l : o.legs())
   for(String line : lines) if(line.equals(l.line())) return true;
  return false;
 }

 @Test void brickfieldsIsReachedByTheKelanaJayaLineOrTheBusesFromCampus() {
  RestaurantManager rm = new RestaurantManager();
  var r = rm.find("R01230"); // Sri Kortumalai Pillayar
  JourneyPlanner.Result res = fromGate(r.getLatitude(), r.getLongitude(), MON_0715);
  for(JourneyPlanner.Option o : res.options()) System.out.println("Brickfields: " + describe(o));
  assertTrue(res.options().length > 0);
  assertTrue(uses(res, "Kelana Jaya Line", "750", "751", "772", "780"));
 }

 @Test void theT789LoopIsRiddenForwards() {
  // T789 is a one-way loop: Perpustakaan UM is stop 6, The Vertical stop 10 (40 m from Nexus Bangsar South)
  JourneyPlanner.Result res = planner.plan(3.1211198, 101.6535802, "Perpustakaan UM", 3.1098943, 101.6660899, "Nexus Bangsar South",
   LocalDateTime.of(2026, 12, 7, 10, 0));
  JourneyPlanner.Option best = res.options()[0];
  JourneyPlanner.Leg t789 = best.legs()[0];
  assertEquals("T789", t789.line(), describe(best));
  assertEquals("Perpustakaan UM", t789.fromName());
  assertEquals("The Vertical", t789.toName());
  assertEquals(4, t789.stops(), "forwards: stops 6 to 10, never backwards");
  assertEquals(7, t789.rideMin(), "05:49:34 to 05:56:33 in stop_times.txt");
  assertEquals(15, t789.everyMin(), "every 15 min (frequencies.txt)");
  assertTrue(t789.lats().length > 5, "drawn along the real road shape");
  int last = t789.lats().length - 1;
  assertTrue(JourneyPlanner.metres(t789.lats()[0], t789.lons()[0], t789.fromLat(), t789.fromLon()) < 150, "the line starts at the library stop");
  assertTrue(JourneyPlanner.metres(t789.lats()[last], t789.lons()[last], t789.toLat(), t789.toLon()) < 150, "and ends at The Vertical");
  for(JourneyPlanner.Option o : res.options()) {
   String prev = null;
   int walksInARow = 0;
   for(JourneyPlanner.Leg l : o.legs()) {
    if(l.mode().equals("WALK")) { walksInARow++; assertTrue(walksInARow < 2, "walks are merged: " + describe(o)); continue; }
    walksInARow = 0;
    assertNotEquals(prev, l.line(), "never off and back on the same line: " + describe(o));
    prev = l.line();
   }
  }
 }

 @Test void noBusOrTrainInTheMiddleOfTheNight() {
  JourneyPlanner.Result res = fromGate(3.0720428, 101.6526397, LocalDateTime.of(2026, 12, 7, 2, 30));
  assertEquals(0, res.options().length, "nothing runs at 2:30 am, so nothing is offered");
  assertNotNull(res.note());
 }

 @Test void anExpiredTimetableSaysSoInsteadOfShowingOldTimes() {
  JourneyPlanner.Result res = fromGate(3.0720428, 101.6526397, LocalDateTime.of(2027, 6, 1, 9, 0));
  assertEquals(0, res.options().length);
  assertEquals(3, res.expiredFeeds().length, "rail ends 31 Dec 2026, feeders 15 Jan 2027, buses 31 Mar 2027");
  assertTrue(res.note().contains("expired"));
 }

 @Test void everyOptionAddsUp() {
  JourneyPlanner.Result res = fromGate(3.0720428, 101.6526397, MON_0715);
  for(JourneyPlanner.Option o : res.options()) {
   assertTrue(o.minutesLow() <= o.minutesTypical() && o.minutesTypical() <= o.minutesHigh(), describe(o));
   int rides = 0, walk = 0;
   for(JourneyPlanner.Leg l : o.legs()) {
    if(l.mode().equals("WALK")) { walk += l.walkMeters(); continue; }
    rides++;
    assertTrue(l.stops() >= 1 && l.rideMin() >= 1, describe(o));
    assertTrue(l.waitMinLow() <= l.waitMinHigh());
    assertNotNull(l.firstService()); assertNotNull(l.lastService());
   }
   assertEquals(o.changes(), rides - 1);
   assertEquals(walk, o.walkMeters(), "walking adds up: " + walk + " vs " + o.walkMeters());
  }
 }

 @Test void aReplacedTimetableFileIsNoticed(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
  // Member 3's admin refresh replaces rail.zip and bus.zip; the planner must notice and be rebuilt (tested on a copy)
  java.nio.file.Path src = java.nio.file.Paths.get("..", "data", "gtfs", "rail.zip").normalize();
  java.nio.file.Path copy = dir.resolve("rail.zip");
  java.nio.file.Files.copy(src, copy);
  JourneyPlanner p = new JourneyPlanner();
  p.load(dir);
  RailTimetable t = new RailTimetable();
  t.load(copy);
  assertFalse(p.feedsChanged());
  assertFalse(t.fileChanged());
  java.nio.file.Files.setLastModifiedTime(copy, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() + 60_000));
  assertTrue(p.feedsChanged(), "a newer rail.zip");
  assertTrue(t.fileChanged());
  java.nio.file.Files.copy(src, dir.resolve("feeder.zip"));
  JourneyPlanner q = new JourneyPlanner();
  q.load(dir);
  java.nio.file.Files.delete(dir.resolve("feeder.zip"));
  assertTrue(q.feedsChanged(), "a removed feed counts too");
 }

 @Test void stopNamesLoseTheirCodesButNotTheirPlaceNames() {
  assertEquals("LRT Universiti (Timur)", JourneyPlanner.cleanStopName("KL1440 LRT UNIVERSITI (TIMUR)", false));
  assertEquals("Dewan Tunku Canselor UM", JourneyPlanner.cleanStopName("(M) KL1107 DEWAN TUNKU CANSELOR UM", false));
  assertEquals("PJ Walk", JourneyPlanner.cleanStopName("PJ84 PJ WALK", false));
  assertEquals("Flat PKNS Kerinchi/KL Gateway", JourneyPlanner.cleanStopName("KL1397 FLAT PKNS KERINCHI/KL GATEWAY", false));
  assertEquals("IPD Pantai", JourneyPlanner.cleanStopName("IPD PANTAI", false));
  assertEquals("SS15 Courtyard", JourneyPlanner.cleanStopName("SS15 COURTYARD", false));
  assertEquals("Bangsar", JourneyPlanner.cleanStopName("BANGSAR - BANK RAKYAT", true));
  assertArrayEquals(new String[]{"a", "b, c", "d\"e"}, JourneyPlanner.split("a,\"b, c\",\"d\"\"e\""));
 }
}
