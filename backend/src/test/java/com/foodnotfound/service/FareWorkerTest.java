package com.foodnotfound.service;

import com.foodnotfound.api.MyRapidFares;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Official fares: the saved fare file, MyRapid's answers and pricing whole routes. Never uses the network:
 * MyRapid is replaced by a stand-in that counts the questions it is asked.
 */
class FareWorkerTest {
 static JourneyPlanner planner;

 @BeforeAll static void load() { planner = new JourneyPlanner(); planner.load(); }

 /** Stands in for MyRapid: fixed answers, and counts the calls. */
 static class FakeMyRapid extends MyRapidFares {
  int railCalls, busCalls;
  int[] railAnswer = {200, 180, 100}, busAnswer = {100, 100, 50};
  String lastRailFrom, lastRailTo;
  FakeMyRapid() { super(true); }
  @Override public int[] rail(String from, String to, int timeoutMs) { railCalls++; lastRailFrom = from; lastRailTo = to; return railAnswer; }
  @Override public int[] bus(String routeId, String line, String fromStop, String toStop, double fLat, double fLon, double tLat, double tLon,
                             LocalDateTime when, int timeoutMs) { busCalls++; return busAnswer; }
 }

 static long soon() { return System.currentTimeMillis() + 3000; }

 @Test void ringgitBecomesSenWithoutRoundingErrors() {
  assertEquals(180, FareBook.sen("1.80"));
  assertEquals(200, FareBook.sen("2"));
  assertEquals(250, FareBook.sen("2.5"));
  assertEquals(-1, FareBook.sen(""));
  assertEquals(-1, FareBook.sen("free"));
  assertEquals(-1, FareBook.sen("-1.00"));
  assertEquals("RM 1.80", FareBook.rm(180));
  assertEquals("RM 0.50", FareBook.rm(50));
  assertNull(FareBook.rm(-1));
 }

 @Test void myRapidsRailAnswerIsRead() {
  // the answer for KJ19 Universiti → KJ15 KL Sentral on 4 Dec 2026
  assertArrayEquals(new int[]{200, 180, 100},
   MyRapidFares.parseRail("{\"fares\":{\"adult\":\"2.00\",\"cash\":\"2.00\",\"cashless\":\"1.80\",\"consession\":\"1.00\",\"fare\":\"2.00\"}}"));
  assertNull(MyRapidFares.parseRail("{\"fares\":{}}"), "no fare for that pair");
  assertNull(MyRapidFares.parseRail("<html>error</html>"));
  assertNull(MyRapidFares.parseRail(null));
 }

 /** The shape of MyRapid's journey planner answer of 4 Dec 2026 (one route, one bus ride, trimmed). */
 static final String BUS_ANSWER = "{\"routes\":[{\"legs\":["
  + "{\"type\":\"walk\",\"distance\":280},"
  + "{\"type\":\"transit\",\"alt_fare_price\":{\"adult\":\"1.00\",\"cash\":\"1.00\",\"cashless\":\"1.00\",\"consession\":\"0.50\"},"
  + "\"route_details\":{\"route_id\":\"U7508\",\"route_short_name\":\"750\"},"
  + "\"steps\":[{\"stop_id\":\"1001897\",\"stop_name\":\"KL1102 MASJID AR-RAHMAN UM\",\"geometry\":{\"coordinates\":[101.6626,3.1191]}},"
  + "{\"stop_id\":\"1004178\",\"geometry\":{\"coordinates\":[101.6640,3.1180]}},"
  + "{\"stop_id\":\"1003609\",\"stop_name\":\"END\",\"geometry\":{\"coordinates\":[101.6900,3.1400]}}]}]}]}";

 @Test void aBusFareCountsOnlyForTheSameLineBetweenTheSameStops() {
  assertArrayEquals(new int[]{100, 100, 50},
   MyRapidFares.parseBus(BUS_ANSWER, "U7508", "750", "1001897", "1003609", 3.1191, 101.6626, 3.14, 101.69), "same ids");
  assertNull(MyRapidFares.parseBus(BUS_ANSWER, "U7510", "751", "1001897", "1003609", 3.1191, 101.6626, 3.14, 101.69), "another line");
  assertNull(MyRapidFares.parseBus(BUS_ANSWER, "U7508", "750", "1001897", "1004178", 3.1191, 101.6626, 3.1180, 101.6640),
   "getting off earlier is another fare");
  assertArrayEquals(new int[]{100, 100, 50},
   MyRapidFares.parseBus(BUS_ANSWER, "F:other", "750", "x", "y", 3.1191, 101.6626, 3.1400, 101.6900),
   "different ids, same line name and the same stops (within 60 m)");
  assertNull(MyRapidFares.parseBus(BUS_ANSWER, "F:other", "750", "x", "y", 3.1250, 101.6626, 3.1400, 101.6900), "a stop 650 m away is not ours");
 }

 @Test void theFareFileIsSavedAndReadBack(@TempDir Path dir) throws Exception {
  Path file = dir.resolve("transport_fares.txt");
  FareBook book = new FareBook(file);
  LocalDateTime now = LocalDateTime.now(java.time.ZoneId.of("Asia/Kuala_Lumpur")).withNano(0);
  assertTrue(book.put(new FareBook.Entry(FareBook.RAIL, "Kelana Jaya Line", "", "KJ19", "KJ15", "Universiti", "KL Sentral | redONE",
   3.114, 101.662, 3.134, 101.686, 200, 180, 100, now, MyRapidFares.SOURCE_RAIL)));
  assertTrue(book.put(new FareBook.Entry(FareBook.BUS, "750", "U7508", "1001897", "1003609", "Masjid Ar-rahman UM", "Pasar Seni",
   3.1191, 101.6626, 3.14, 101.69, 100, 100, 50, now, MyRapidFares.SOURCE_BUS)));
  assertTrue(book.put(new FareBook.Entry(FareBook.BUS, "640", "U6400", "1", "2", "a", "b", 0, 0, 0, 0, 100, 100, 50,
   now.minusDays(FareBook.MAX_AGE_DAYS + 1), MyRapidFares.SOURCE_BUS)));
  Files.writeString(file, Files.readString(file, StandardCharsets.UTF_8) + "BUS|broken line\n", StandardCharsets.UTF_8);

  FareBook again = new FareBook(file);
  again.load();
  assertEquals(3, again.size());
  assertEquals(1, again.skippedLines(), "a broken line is skipped, not fatal");
  FareBook.Fare rail = again.rail("KJ19", "KJ15");
  assertEquals(180, rail.cashlessSen());
  assertEquals(now.toLocalDate().toString(), rail.checkedOn());
  assertNull(again.rail("KJ15", "KJ19"), "the other direction is its own fare");
  assertEquals(50, again.bus("U7508", "1001897", "1003609").concessionSen());
  assertNull(again.bus("U6400", "1", "2"), "not confirmed for over 60 days: not shown");
  assertTrue(Files.readString(file).contains("KL Sentral / redONE"), "a | inside a name cannot break the file");
  assertFalse(Files.exists(dir.resolve("transport_fares.txt.tmp")));
 }

 @Test void aRealRouteIsPricedOnceThenFromTheSavedFile(@TempDir Path dir) {
  JourneyPlanner.Option o = trainThenBus();
  FakeMyRapid myrapid = new FakeMyRapid();
  FareWorker w = new FareWorker(new FareBook(dir.resolve("f.txt")), myrapid, false);
  FareBook.Fares f = w.price(o.legs(), LocalDateTime.now(), soon());
  assertEquals(0, f.unknownRides(), JourneyPlannerTest.describe(o));
  int rides = 0;
  for(JourneyPlanner.Leg l : o.legs()) if(!l.mode().equals("WALK")) rides++;
  assertEquals(rides, myrapid.railCalls + myrapid.busCalls, "one question per ride");
  assertEquals(200 + 100, f.total().cashSen());
  assertEquals(180 + 100, f.total().cashlessSen());
  assertEquals(100 + 50, f.total().concessionSen());

  w.price(o.legs(), LocalDateTime.now(), soon());
  assertEquals(rides, myrapid.railCalls + myrapid.busCalls, "the second plan uses the saved fares");
 }

 @Test void aMissingFareShowsNoTotalAndIsNotAskedAgainAtOnce(@TempDir Path dir) {
  JourneyPlanner.Option o = trainThenBus();
  FakeMyRapid myrapid = new FakeMyRapid();
  myrapid.busAnswer = null;
  FareWorker w = new FareWorker(new FareBook(dir.resolve("f.txt")), myrapid, false);
  FareBook.Fares f = w.price(o.legs(), LocalDateTime.now(), soon());
  assertNull(f.total(), "no total unless every ride has a fare");
  assertEquals(1, f.unknownRides());
  int calls = myrapid.busCalls;
  w.price(o.legs(), LocalDateTime.now(), soon());
  assertEquals(calls, myrapid.busCalls, "MyRapid had no answer: not asked again for a day");

  FakeMyRapid slow = new FakeMyRapid();
  FareWorker late = new FareWorker(new FareBook(dir.resolve("g.txt")), slow, false);
  FareBook.Fares none = late.price(o.legs(), LocalDateTime.now(), System.currentTimeMillis()); // no time left
  assertEquals(0, slow.railCalls + slow.busCalls);
  assertTrue(none.unknownRides() > 0);
  assertTrue(late.queued() > 0, "queued for the background worker");
 }

 @Test void backToBackTrainsAreOneTicket(@TempDir Path dir) {
  JourneyPlanner.Leg a = rail("KJ19", "KJ15"), walk = walk(), b = rail("MR1", "MR6");
  FakeMyRapid myrapid = new FakeMyRapid();
  FareWorker w = new FareWorker(new FareBook(dir.resolve("f.txt")), myrapid, false);
  FareBook.Fares f = w.price(new JourneyPlanner.Leg[]{walk, a, walk, b, walk}, LocalDateTime.now(), soon());
  assertEquals(1, myrapid.railCalls, "Universiti → Bukit Bintang is one integrated fare");
  assertEquals("KJ19", myrapid.lastRailFrom);
  assertEquals("MR6", myrapid.lastRailTo);
  assertNotNull(f.perLeg()[1]);
  assertNull(f.perLeg()[3]);
  assertTrue(f.sameTicketAsPrevious()[3]);
  assertEquals(200, f.total().cashSen());
 }

 @Test void theFareReachesTheAiFactsOnlyWhenComplete() {
  FareBook.Fare one = new FareBook.Fare(200, 180, 100, "2026-12-04", "MyRapid");
  String words = TravelPlanner.fareWords(new FareBook.Fares(new FareBook.Fare[]{one}, new boolean[1], one, 0));
  assertTrue(words.contains("RM 1.80 with a Touch 'n Go card") && words.contains("RM 2.00 in cash") && words.contains("checked 2026-12-04"), words);
  assertNull(TravelPlanner.fareWords(new FareBook.Fares(new FareBook.Fare[1], new boolean[1], null, 1)));
 }

 /** The real Fatty Chong option: Kelana Jaya Line, then bus T640 (from the timetable). */
 static JourneyPlanner.Option trainThenBus() {
  JourneyPlanner.Result r = planner.plan(3.118731, 101.662779, "UM KL Gate", 3.0720428, 101.6526397, "Restoran Fatty Chong",
   LocalDateTime.of(2026, 12, 7, 7, 15));
  for(JourneyPlanner.Option o : r.options()) {
   boolean train = false, bus = false;
   for(JourneyPlanner.Leg l : o.legs()) { if(l.mode().equals("RAIL")) train = true; if(l.mode().equals("BUS")) bus = true; }
   if(train && bus) {
    for(JourneyPlanner.Leg l : o.legs()) if(!l.mode().equals("WALK")) { assertNotNull(l.fromStopId()); assertNotNull(l.toStopId()); assertNotNull(l.routeId()); }
    return o;
   }
  }
  fail("no train + bus option");
  return null;
 }

 static JourneyPlanner.Leg rail(String from, String to) {
  return new JourneyPlanner.Leg("RAIL", "Line", null, null, null, from, 3.1, 101.6, to, 3.2, 101.7, 3, 6, 4, null, 0, 4, 0, "6:00 am", "11:45 pm",
   new String[0], new double[]{3.1, 3.2}, new double[]{101.6, 101.7}, "R", "KJ", from, to);
 }

 static JourneyPlanner.Leg walk() {
  return new JourneyPlanner.Leg("WALK", null, null, null, null, "a", 3.1, 101.6, "b", 3.1, 101.6, 0, 0, null, null, 0, 0, 100, null, null,
   new String[0], new double[]{3.1, 3.1}, new double[]{101.6, 101.6}, null, null, null, null);
 }
}
