package com.foodnotfound.service;

import com.foodnotfound.api.GtfsRealtimeFeed;
import com.foodnotfound.util.TimeUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Live buses joined to the timetable, with the real Prasarana GTFS zips (read-only) and a bus placed on a real
 * T815 trip (the MRT Phileo Damansara - Universiti Malaya feeder), so delay, progress and arrivals are checked
 * against numbers worked out by hand.
 */
class LiveBusTest {
 static TransitNetwork net;
 static final LocalDate DAY = LocalDate.of(2026, 12, 8); // a Tuesday the feeder timetable covers
 @TempDir Path dir;

 @BeforeAll static void load() { net = new TransitNetwork("../data/gtfs"); }
 @AfterEach void resetClock() { TimeUtil.resetClock(); }

 private static boolean hasTimetable() { return net.ensureLoaded(); }

 @Test void csvAndClockHelpers() {
  assertArrayEquals(new String[]{"a", "b,c", "d \"e\""}, TransitNetwork.splitCsv("a,\"b,c\",\"d \"\"e\"\"\""));
  assertEquals(7 * 3600 + 5 * 60, TransitNetwork.clock("7:05:00"));
  assertEquals(25 * 3600 + 10 * 60, TransitNetwork.clock("25:10:00"), "GTFS times can pass midnight");
  assertEquals(-1, TransitNetwork.clock("soon"));
  assertEquals("01:10", TransitNetwork.hhmm(25 * 3600 + 10 * 60));
  assertEquals("KL1102 Masjid Ar-Rahman UM", TransitNetwork.title("KL1102 MASJID AR-RAHMAN UM"), "stop codes and UM stay in capitals");
  assertEquals("Stesen BRT Setia Jaya", TransitNetwork.title("STESEN BRT SETIA JAYA"));
  assertEquals("Mid Valley", TransitNetwork.title("Mid Valley"), "mixed case is kept");
 }

 @Test void liveRunsNumberedDifferentlyStillFindTheirStops() {
  if (!hasTimetable()) return;
  int t = net.findTripSameShape("weekday_T7890_T789002_99");
  assertTrue(t >= 0, "a run the published file doesn't list uses a trip of the same line and shape");
  assertTrue(net.tripId(t).contains("_T7890_T789002_"));
  assertEquals(-1, net.findTripSameShape("nothing_like_this_1"));
 }

 @Test void theUmFeederLineAndItsStopsAreFound() {
  if (!hasTimetable()) return;
  int r = net.routeByName("T815");
  assertTrue(r >= 0, "T815 serves UM");
  assertEquals("T815", net.route(r).name());
  int s = net.findStop("feeder:12000773");
  assertTrue(s >= 0);
  assertTrue(net.stop(s).name().toLowerCase().contains("perniagaan"));
  boolean servesIt = false;
  for (int x : net.routesAtStop(s)) if (x == r) servesIt = true;
  assertTrue(servesIt, "T815 stops at the business faculty");

  double[][] near = net.stopsNear(3.1205, 101.6544, 800, 10);
  assertTrue(near.length > 0, "stops near UM");
  for (int i = 1; i < near.length; i++) assertTrue(near[i - 1][1] <= near[i][1], "nearest first");
  for (double[] n : near) assertTrue(n[1] <= 800);
 }

 @Test void timetableArrivalsAreInOrderAndInTheWindow() {
  if (!hasTimetable()) return;
  int s = net.findStop("feeder:12000773");
  TransitNetwork.Scheduled[] a = net.arrivals(s, DAY, 7 * 3600, 10 * 3600, 20);
  assertTrue(a.length > 0, "the feeder runs on a weekday morning");
  for (int i = 0; i < a.length; i++) {
   assertTrue(a[i].seconds() >= 7 * 3600 && a[i].seconds() <= 10 * 3600);
   if (i > 0) assertTrue(a[i - 1].seconds() <= a[i].seconds());
  }
  int r = net.routeByName("T815");
  assertTrue(net.headwayMinutes(r, 0, DAY, 8 * 3600) > 0, "a weekday morning headway");
 }

 /** A bus placed halfway between the 3rd and 4th stop, 5 minutes after the timetable says it should be there. */
 @Test void aLiveBusGetsItsDelayNextStopAndArrivals() {
  if (!hasTimetable()) return;
  int r = net.routeByName("T815");
  int trip = -1;
  for (int t : net.routeTrips(r, DAY)) if (net.tripStops(t).length >= 6 && !net.isFrequencyTrip(t) && net.tripStart(t) > 8 * 3600) { trip = t; break; }
  assertTrue(trip >= 0, "a T815 trip with a fixed timetable");
  int[] stops = net.tripStops(trip), offs = net.tripOffsets(trip);
  TransitNetwork.Stop a = net.stop(stops[2]), b = net.stop(stops[3]);
  double lat = (a.lat() + b.lat()) / 2, lon = (a.lon() + b.lon()) / 2;
  int start = net.tripStart(trip);
  long dayStart = DAY.atStartOfDay(TimeUtil.ZONE).toEpochSecond();
  long scheduledHere = dayStart + start + Math.round((offs[2] + offs[3]) / 2.0);
  long gps = scheduledHere + 5 * 60;
  TimeUtil.useClock(Clock.fixed(java.time.Instant.ofEpochSecond(gps + 30), TimeUtil.ZONE));

  GtfsRealtimeFeed feed = new GtfsRealtimeFeed(false);
  feed.useForTests(new GtfsRealtimeFeed.Vehicle[]{
   new GtfsRealtimeFeed.Vehicle("rapid-bus-mrtfeeder", net.tripId(trip), "T815", TransitNetwork.hhmm(start) + ":00", "20261208",
    lat, lon, 90, 8, gps, "V1", "WXY 1234"),
   new GtfsRealtimeFeed.Vehicle("rapid-bus-mrtfeeder", "NOT-A-TRIP", "T815", null, null, 3.12, 101.65, 0, 0, gps - 3600, "V2", "ABC 9")
  }, 1000);
  LiveBusService live = new LiveBusService(feed, net, new LiveBusService.TravelHistory(dir.toString()), false);

  LiveBusService.LiveBus bus = live.bus("V1");
  assertNotNull(bus);
  assertEquals("LIVE", bus.status());
  assertEquals(5, bus.delayMin());
  assertEquals(3, bus.stopsDone());
  assertEquals(b.key(), bus.nextStopKey());
  assertFalse(bus.offRoute());
  assertTrue(bus.statusText().contains("5 min late"));

  LiveBusService.LiveBus lost = live.bus("V2");
  assertEquals("NO_GPS", lost.status(), "an hour-old position is not shown as live");
  assertEquals(net.route(r).key(), lost.routeKey(), "a trip the timetable doesn't know still finds its line");

  LiveBusService.TripStop[] tripStops = live.tripOf("V1");
  assertEquals(stops.length, tripStops.length);
  assertEquals("PASSED", tripStops[2].state());
  assertEquals("NEXT", tripStops[3].state());
  assertEquals("AHEAD", tripStops[5].state());

  LiveBusService.Arrival[] at5 = live.arrivals(stops[5], 10);
  LiveBusService.Arrival mine = null;
  for (LiveBusService.Arrival x : at5) if ("V1".equals(x.vehicleId())) mine = x;
  assertNotNull(mine, "the live bus shows at a stop it still reaches");
  assertTrue(mine.live());
  assertEquals(3, mine.stopsAway());
  long expect = gps + (offs[5] - Math.round((offs[2] + offs[3]) / 2.0));
  assertEquals(Math.round((expect - (gps + 30)) / 60.0), mine.minutes(), "ETA = GPS time + timetable time still to go");
  for (int i = 1; i < at5.length; i++) assertTrue(at5[i - 1].minutes() <= at5[i].minutes(), "soonest first");

  LiveBusService.Arrival[] at0 = live.arrivals(stops[0], 10);
  for (LiveBusService.Arrival x : at0) assertNotEquals("V1", x.vehicleId(), "a stop the bus has passed doesn't show it");
 }

 @Test void travelHistoryLearnsAndIsSaved() throws Exception {
  TimeUtil.useClock(Clock.fixed(LocalDateTime.of(2026, 12, 8, 8, 10).atZone(TimeUtil.ZONE).toInstant(), TimeUtil.ZONE));
  LiveBusService.TravelHistory h = new LiveBusService.TravelHistory(dir.toString());
  LocalDateTime when = TimeUtil.now();
  assertEquals(1.0, h.factor("feeder:30000016", when), 1e-9, "no history: trust the timetable");
  for (int i = 0; i < 12; i++) h.add("feeder:30000016", when, 1.3);
  assertEquals(1.3, h.factor("feeder:30000016", when), 0.05);
  h.saveIfDue();
  LiveBusService.TravelHistory again = new LiveBusService.TravelHistory(dir.toString());
  assertTrue(Files.exists(dir.resolve("bus_travel_history.txt")));
  assertEquals(12, again.samples("feeder:30000016", when));
 }

 @Test void studentsReportsHaveLimitsVotesCrowdAndForget() {
  TimeUtil.useClock(Clock.fixed(LocalDateTime.of(2026, 12, 8, 8, 0).atZone(TimeUtil.ZONE).toInstant(), TimeUtil.ZONE));
  BusReports r = new BusReports(dir.toString());
  assertThrows(TransitException.class, () -> r.add("26070001", "CROWD", "feeder:30000016", "T815", null, null, null, "", null), "a crowd report needs a level");
  assertThrows(TransitException.class, () -> r.add("26070001", "RATING", "feeder:30000016", "T815", null, null, null, "9", null));
  assertThrows(TransitException.class, () -> r.add("26070001", "SAFETY", null, null, null, null, null, null, "x"), "say which line or stop");
  assertThrows(TransitException.class, () -> r.add("26070001", "SAFETY", "feeder:30000016", "T815", null, null, null, null, "x".repeat(201)));
  assertThrows(TransitException.class, () -> r.add(null, "SAFETY", "feeder:30000016", "T815", null, null, null, null, "x"));

  BusReports.View full = r.add("26070001", "CROWD", "feeder:30000016", "T815", null, null, "V1", "full", "Standing only");
  r.add("26070002", "CROWD", "feeder:30000016", "T815", null, null, "V1", "MODERATE", null);
  assertEquals("FULL", full.value());
  assertThrows(TransitException.class, () -> r.vote("26070001", full.id(), 1), "not on your own report");
  BusReports.View voted = r.vote("26070003", full.id(), 1);
  assertEquals(1, voted.confirms());
  assertEquals("FULL", r.crowd("feeder:30000016").level(), "a confirmed report counts more");

  TimeUtil.useClock(Clock.fixed(LocalDateTime.of(2026, 12, 8, 9, 0).atZone(TimeUtil.ZONE).toInstant(), TimeUtil.ZONE));
  assertNull(r.crowd("feeder:30000016").level(), "crowding older than 45 minutes is not shown");

  for (int i = 0; i < 9; i++) r.add("26070001", "CLEANLINESS", "feeder:30000016", "T815", null, null, null, null, "ok");
  assertThrows(TransitException.class, () -> r.add("26070001", "CLEANLINESS", "feeder:30000016", "T815", null, null, null, null, "ok"), "10 a day");

  BusReports reloaded = new BusReports(dir.toString());
  assertEquals(11, reloaded.openCount());
  assertTrue(reloaded.setStatus(full.id(), "HIDDEN"));
  assertEquals(10, reloaded.openCount());
  reloaded.forget("26070001");
  assertEquals(1, reloaded.forAdmin(50).length, "the deleted student's reports are gone");
 }
}
