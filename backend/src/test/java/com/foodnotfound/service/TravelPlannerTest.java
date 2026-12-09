package com.foodnotfound.service;

import com.foodnotfound.model.FareEstimate;
import com.foodnotfound.model.Restaurant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The Plan page's three ways there (estimates) and the transport gate on AI text.
 * Uses the real restaurant list and the GTFS zips in data/gtfs (as the running app does).
 */
class TravelPlannerTest {
 static RestaurantManager restaurants;
 static TravelPlanner planner, noGtfs;
 static final LocalDateTime WEEKDAY_6PM = LocalDateTime.of(2026, 12, 7, 18, 0);  // Monday rush hour
 static final LocalDateTime SUNDAY_2PM = LocalDateTime.of(2026, 12, 6, 14, 0);

 @BeforeAll static void setUp() {
  restaurants = new RestaurantManager();
  DropoffDirectory dropoffs = new DropoffDirectory(restaurants.getAll());
  GtfsService gtfs = new GtfsService();
  gtfs.load();
  TransportationManager transport = new TransportationManager(gtfs);
  planner = new TravelPlanner(transport, gtfs, dropoffs, FareEstimate.Rates.DEFAULT);
  noGtfs = new TravelPlanner(new TransportationManager(), null, dropoffs, FareEstimate.Rates.DEFAULT);
 }

 @Test void aKajangLineRestaurantGetsADirectUmBusThenTrainThenWalk() {
  Restaurant r = restaurants.find("R00930"); // TTDI, Kajang Line country
  TravelPlanner.TravelOptions o = planner.plan(r, "Taman Tun Dr Ismail", r.getName(), SUNDAY_2PM);
  assertNotNull(o.to());
  assertEquals("C300R-271", o.clusterId());
  assertNotNull(o.dropoff(), "the 300 m drop-off point is on the map");
  TravelPlanner.Transit t = o.transit();
  assertNotNull(t.stationName());
  assertEquals("Kajang Line", t.lineName());
  assertEquals("#047940", t.lineColor());
  assertEquals(3, t.legs().length, "UM bus → train → walk, no change");
  assertEquals("to MRT Phileo Damansara", t.legs()[0].detail());
  assertEquals("walk", t.legs()[2].kind());
  assertTrue(t.walkMeters() >= 50 && t.walkMeters() % 50 == 0);
  assertTrue(t.minutesLow() > 0 && t.minutesLow() <= t.minutesHigh());
 }

 @Test void aStationOnAUmLineBeatsAMonorailStationThatNeedsAChange() {
  Restaurant r = restaurants.find("R01230"); // Brickfields: KL Sentral has a Monorail and a Kelana Jaya platform
  TravelPlanner.Transit t = planner.plan(r, "Brickfields", r.getName(), SUNDAY_2PM).transit();
  assertEquals("Bangsar", t.stationName(), "Bangsar (Kelana Jaya, ~560 m) beats the Monorail; sponsor name dropped");
  assertEquals("Kelana Jaya Line", t.lineName());
  for(TravelPlanner.Leg l : t.legs()) assertNotEquals("change", l.kind(), "no change of trains needed");
 }

 @Test void aLineUmBusesDontReachNeedsAChange() {
  for(TravelPlanner.Leg l : new TravelPlanner(new TransportationManager(), null, null, FareEstimate.Rates.DEFAULT)
   .plan(null, "SS2", "SS2", SUNDAY_2PM).transit().legs()) assertNotEquals("rail", l.kind(), "no GTFS → no named train");
  assertNull(TravelPlanner.lineFor("AG")[3], "the Ampang Line needs a change from the Kelana Jaya Line");
  assertEquals("MRT Phileo Damansara", TravelPlanner.lineFor("MRT")[3]);
 }

 @Test void stationNamesKeepTheirCapitals() {
  assertEquals("KL Sentral", TravelPlanner.titleCase("KL SENTRAL"));
  assertEquals("SS15", TravelPlanner.titleCase("SS15"));
  assertEquals("Taman Bahagia", TravelPlanner.titleCase("TAMAN BAHAGIA"));
 }

 @Test void drivingIsSlowerInRushHourAndGrabSharesAreCheaper() {
  Restaurant r = restaurants.find("R01230");
  TravelPlanner.TravelOptions rush = planner.plan(r, "Brickfields", r.getName(), WEEKDAY_6PM);
  TravelPlanner.TravelOptions calm = planner.plan(r, "Brickfields", r.getName(), SUNDAY_2PM);
  assertTrue(rush.drive().rushHour());
  assertFalse(calm.drive().rushHour());
  assertTrue(rush.drive().minutesHigh() > calm.drive().minutesHigh());
  assertEquals(rush.drive().roadKm(), calm.drive().roadKm());
  assertTrue(rush.grab().alone().contains("if you ride alone (estimate)"));
  assertTrue(rush.grab().shared().contains("each if 4 share (estimate)"));
 }

 @Test void withoutGtfsThereIsNoStationButStillAnEstimate() {
  Restaurant r = restaurants.find("R01230");
  TravelPlanner.TravelOptions o = noGtfs.plan(r, "Brickfields", r.getName(), SUNDAY_2PM);
  assertNull(o.transit().stationName());
  assertTrue(o.transit().minutesHigh() > 0, "Member 3's curated total for Brickfields");
  assertNotNull(o.drive());
 }

 @Test void anAreaWithoutARestaurantUsesTheZoneOrNothing() {
  TravelPlanner.TravelOptions o = planner.plan(null, "SS2", "SS2", SUNDAY_2PM);
  assertNull(o.clusterId());
  assertNotNull(o.drive(), "SS2's distance from UM is known");
 }

 /** A plan with no restaurant still gets a point on the map: "SS3" as typed finds the draft zone "SS 3". */
 @Test void anAreaWithoutARestaurantStillGetsAPoint() {
  DropoffDirectory d = new DropoffDirectory(restaurants.getAll());
  assertNotNull(d.forAreaName("SS3"));
  assertEquals("SS 3", d.forAreaName("ss 3").zoneName());
  assertNull(d.forZoneName("SS3"), "carpool matching keeps the exact name");
  assertNull(d.forAreaName("Nowhere Town"));
  TravelPlanner p = new TravelPlanner(new TransportationManager(), null, d, FareEstimate.Rates.DEFAULT);
  TravelPlanner.TravelOptions o = p.plan(null, "SS3", "SS3", SUNDAY_2PM);
  assertNotNull(o.to());
  assertTrue(o.to().name().startsWith("SS 3"), o.to().name());
  assertNull(o.dropoff(), "an area has no drop-off point; a restaurant does");
 }

 @Test void factsAndSummaryOnlyStateWhatWasComputed() {
  Restaurant r = restaurants.find("R00930");
  TravelPlanner.TravelOptions o = planner.plan(r, "Taman Tun Dr Ismail", r.getName(), SUNDAY_2PM);
  String facts = String.join("\n", o.facts());
  assertTrue(facts.contains(o.transit().stationName()));
  assertTrue(facts.contains("estimate"));
  String summary = TravelPlanner.summary(o, null);
  assertTrue(summary.startsWith("Nobody is riding there"), summary);
  assertFalse(summary.contains("(estimate)"), "said once at the end, not after every number: " + summary);
  assertTrue(summary.endsWith("Times and fares are estimates; check Moovit or Waze for live times."), summary);
  assertTrue(summary.contains(o.transit().lineName()));
  assertNull(TransportGate.check(summary, facts), "the Java summary passes the same gate the AI must pass");
 }

 // ---------- TransportGate ----------
 static final String FACTS = "Public transport (suggested route, not live): UM bus to LRT Universiti, then Kelana Jaya Line to Taman Bahagia, "
  + "then walk about 450 m (6 min walk). Public transport time: about 25–35 min door to door (estimate). "
  + "Driving: about 9.8 km, 18–30 min (estimate). Intended departure: Today 7:30 pm. RapidKL T789 serves LRT Universiti.";

 @Test void gatePassesFactsRepeatedFaithfully() {
  assertNull(TransportGate.check("Take the UM bus to LRT Universiti, ride the Kelana Jaya Line to Taman Bahagia, "
   + "then walk about 450 m. Allow about 25–35 min. Leave at 7:30 pm.", FACTS));
  assertNull(TransportGate.check("The train is the cheapest way; check Moovit for live times.", FACTS));
  assertNull(TransportGate.check("Hop on T789 to the LRT.", FACTS));
 }

 @Test void gateRejectsInventedBusesLinesStationsAndNumbers() {
  assertNotNull(TransportGate.check("Take bus T815 to the station.", FACTS));
  assertNotNull(TransportGate.check("Take bus 780 from the gate.", FACTS));
  assertNotNull(TransportGate.check("Change to the Ampang Line at Masjid Jamek.", FACTS));
  assertNotNull(TransportGate.check("Get off at LRT Bangsar.", FACTS));
  assertNotNull(TransportGate.check("It takes about 15 min.", FACTS));
  assertNotNull(TransportGate.check("It is only 4 km away.", FACTS));
  assertNotNull(TransportGate.check("Walk 200 m to the exit.", FACTS));
  assertNotNull(TransportGate.check("The next train is at 7:42 pm.", FACTS));
 }

 // ---------- the AI planner with the facts ----------
 @Test void anAiAnswerWithAnInventedBusIsRetriedThenDiscarded() {
  int[] calls = {0};
  InterpretationService ai = new InterpretationService(new AIHelper("http://localhost/x", "m", "test-key")) {
   @Override public String ask(String prompt) { calls[0]++; return "{\"narrative\":\"Take bus T999 to Taman Bahagia.\",\"unresolved\":[]}"; }
  };
  InterpretationService.OutingPlanResult r = ai.narrateOutingPlan("Rest A", "SS2", "Today 7:30 pm from Universiti Malaya",
   null, "https://maps", null, new String[]{FACTS});
  assertFalse(r.ok());
  assertTrue(r.manualFallback());
  assertEquals(2, calls[0], "one retry, then the Java summary takes over");
 }

 @Test void aRetryThatFixesTheAnswerIsAccepted() {
  int[] calls = {0};
  InterpretationService ai = new InterpretationService(new AIHelper("http://localhost/x", "m", "test-key")) {
   @Override public String ask(String prompt) {
    calls[0]++;
    if(calls[0] == 1) return "{\"narrative\":\"Take bus T999.\",\"unresolved\":[]}";
    assertTrue(prompt.contains("previous answer was rejected (bus not in data: T999)"));
    return "{\"narrative\":\"Take the UM bus to LRT Universiti, then the Kelana Jaya Line to Taman Bahagia; about 25–35 min (estimate).\",\"unresolved\":[]}";
   }
  };
  InterpretationService.OutingPlanResult r = ai.narrateOutingPlan("Rest A", "SS2", "Today 7:30 pm from Universiti Malaya",
   null, "https://maps", null, new String[]{FACTS});
  assertTrue(r.ok(), r.message());
  assertEquals(2, calls[0]);
 }

 // ---------- real roads (a stand-in for the OSRM server: tests never use the network) ----------
 static class FakeRoads extends com.foodnotfound.api.RoadRouteService {
  @Override public Route[] drive(double aLat, double aLon, double bLat, double bLon) {
   return new Route[]{
    new Route(4.3, 6, "Lebuhraya Persekutuan, Jalan Syed Putra", new double[]{aLat, bLat}, new double[]{aLon, bLon}),
    new Route(5.1, 8, "Jalan Bangsar", new double[]{aLat, bLat}, new double[]{aLon, bLon})};
  }
  @Override public Route walk(double aLat, double aLon, double bLat, double bLon) {
   return new Route(0.82, 11, null, new double[]{aLat, bLat}, new double[]{aLon, bLon});
  }
  @Override public Route bike(double aLat, double aLon, double bLat, double bLon) {
   return new Route(4.6, 17, null, new double[]{aLat, bLat}, new double[]{aLon, bLon});
  }
 }

 /** A stand-in for TomTom: answers[i] is its reply for the i-th route asked (null = no answer). */
 static class FakeTraffic extends com.foodnotfound.api.TrafficService {
  final Traffic[] answers;
  int calls = 0;
  FakeTraffic(Traffic... answers) { super("", false); this.answers = answers; }
  @Override public boolean isConfigured() { return true; }
  @Override public Traffic along(double[] lats, double[] lons, LocalDateTime departure, LocalDateTime now) {
   return calls < answers.length ? answers[calls++] : null;
  }
 }

 private TravelPlanner withFakes() {
  TravelPlanner p = new TravelPlanner(new TransportationManager(), gtfsLoaded(), new DropoffDirectory(restaurants.getAll()), FareEstimate.Rates.DEFAULT);
  p.setRoads(new FakeRoads());
  return p;
 }

 @Test void trafficReordersTheRoutesAndTheFactsSayWhereTheTimeCameFrom() {
  TravelPlanner p = withFakes();
  // the 4.3 km highway is jammed (19 min, 9 of them traffic); the 5.1 km road is clear (14 min)
  p.setTraffic(new FakeTraffic(new com.foodnotfound.api.TrafficService.Traffic(19, 9, 4.3, true),
   new com.foodnotfound.api.TrafficService.Traffic(14, 1, 5.0, true)));
  Restaurant r = restaurants.find("R01230");
  TravelPlanner.TravelOptions o = p.plan(r, "Brickfields", r.getName(), WEEKDAY_6PM);
  TravelPlanner.Drive d = o.drive();
  assertEquals("live", d.traffic());
  assertEquals("Jalan Bangsar", d.routes()[0].via(), "the clear road is now the fastest");
  assertEquals(14, d.minutesLow());
  assertEquals(14, d.minutesHigh(), "a TomTom time is one number, not a range");
  assertEquals(9, d.routes()[1].delayMinutes());
  String facts = String.join("\n", o.facts());
  assertTrue(facts.contains("about 14 min with traffic right now"), facts);
  assertTrue(facts.contains("(TomTom)"));
  assertNull(TransportGate.check(TravelPlanner.summary(o, null), facts), "the summary only says what the facts say");
 }

 @Test void aTrafficAnswerForDifferentRoadsIsIgnored() {
  TravelPlanner p = withFakes();
  p.setTraffic(new FakeTraffic(new com.foodnotfound.api.TrafficService.Traffic(30, 12, 9.9, false), null));
  Restaurant r = restaurants.find("R01230");
  TravelPlanner.Drive d = p.plan(r, "Brickfields", r.getName(), WEEKDAY_6PM).drive();
  assertNull(d.traffic(), "9.9 km is not our 4.3 km route, and the 2nd route got no answer: estimates stay");
  assertEquals(8, d.minutesLow());
  assertNull(d.routes()[0].trafficMinutes());
 }

 @Test void noTomTomKeyMeansNoTrafficCalls() {
  var off = new com.foodnotfound.api.TrafficService("", true);
  assertFalse(off.isConfigured());
  assertNull(off.along(new double[]{3.1, 3.2}, new double[]{101.6, 101.7}, WEEKDAY_6PM, WEEKDAY_6PM));
  assertFalse(new com.foodnotfound.api.TrafficService("abc", false).isConfigured(), "routes.online=false keeps tests offline");
 }

 @Test void tomTomAnswersAreReadAndBadOnesIgnored() {
  String ok = "{\"formatVersion\":\"0.0.12\",\"routes\":[{\"summary\":{\"lengthInMeters\":4321,\"travelTimeInSeconds\":1130,"
   + "\"trafficDelayInSeconds\":540,\"departureTime\":\"2026-12-07T18:00:00+08:00\"}}]}";
  var t = com.foodnotfound.api.TrafficService.parseForTest(ok, true);
  assertEquals(19, t.minutes());
  assertEquals(9, t.delayMinutes());
  assertEquals(4.3, t.km());
  assertTrue(t.live());
  assertNull(com.foodnotfound.api.TrafficService.parseForTest("{\"error\":{\"description\":\"Invalid key\"}}", true));
  assertNull(com.foodnotfound.api.TrafficService.parseForTest("<html>", false));
  assertNull(com.foodnotfound.api.TrafficService.parseForTest(null, false));
 }

 @Test void cyclingRouteComesWithTheDistanceAndTime() {
  Restaurant r = restaurants.find("R01230");
  TravelPlanner.TravelOptions o = withFakes().plan(r, "Brickfields", r.getName(), SUNDAY_2PM);
  assertEquals(4.6, o.cycle().km());
  assertEquals(17, o.cycle().minutes());
  assertTrue(String.join(" ", o.facts()).contains("Cycling: about 4.6 km, about 17 min"));
  assertNull(planner.plan(r, "Brickfields", r.getName(), SUNDAY_2PM).cycle(), "no road server, no cycling route");
 }

 // ---------- the Rapid KL timetable (data/gtfs/rail.zip) ----------
 private static RailTimetable timetable() {
  RailTimetable t = new RailTimetable();
  t.load();
  assertTrue(t.isLoaded(), "rail.zip has frequencies.txt and stop_times.txt");
  return t;
 }

 @Test void theTimetableKnowsHowOftenTrainsRunAndHowLongTheRideIs() {
  RailTimetable t = timetable();
  // LRT Universiti (KJ19) to Bangsar (KJ16), Monday
  // windows start at the end of the line (Putra Heights); Universiti is about 45 min down the line
  RailTimetable.Ride rush = t.ride("KJ19", "KJ16", LocalDateTime.of(2026, 12, 7, 8, 30));
  assertTrue(rush.running());
  assertEquals(4, rush.everyMin(), "every 240 s from 7 to 9 am at the end of the line");
  assertEquals(7, t.ride("KJ19", "KJ16", LocalDateTime.of(2026, 12, 7, 7, 30)).everyMin(), "that train left before 7 am");
  assertEquals(3, rush.stops());
  assertTrue(rush.rideMin() >= 3 && rush.rideMin() <= 10, "a few minutes on board: " + rush.rideMin());
  assertTrue(rush.headsign().endsWith("Gombak"));
  assertEquals("weekday", rush.dayType());
  assertEquals(7, t.ride("KJ19", "KJ16", LocalDateTime.of(2026, 12, 7, 11, 0)).everyMin(), "every 420 s off-peak");
  RailTimetable.Ride back = t.ride("KJ16", "KJ19", LocalDateTime.of(2026, 12, 7, 7, 30));
  assertTrue(back.headsign().endsWith("Putra Heights"), "the other way");
  assertEquals("Sunday", t.ride("KJ19", "KJ16", SUNDAY_2PM).dayType());
 }

 @Test void noTrainInTheNightAndNothingFromAnExpiredTimetable() {
  RailTimetable t = timetable();
  RailTimetable.Ride night = t.ride("KJ19", "KJ16", LocalDateTime.of(2026, 12, 7, 2, 30));
  assertFalse(night.running());
  assertTrue(night.firstTrain().endsWith("am") && night.firstTrain().startsWith("6:"), night.firstTrain());
  assertTrue(night.lastTrain().endsWith("pm") || night.lastTrain().startsWith("12:"), night.lastTrain());
  assertNull(t.ride("KJ19", "KJ16", LocalDateTime.of(2027, 1, 5, 9, 0)), "calendar.txt ends 31 Dec 2026: say nothing");
  assertNull(t.ride("KJ19", "NOPE", LocalDateTime.of(2026, 12, 7, 9, 0)));
  assertEquals("11:46 pm", RailTimetable.clock(23 * 3600 + 46 * 60));
  assertEquals("12:10 am", RailTimetable.clock(24 * 3600 + 10 * 60));
 }

 @Test void thePlanCarriesTheTimetableIntoTheFactsAndSummary() {
  TravelPlanner p = withFakes();
  p.setTimetable(timetable());
  Restaurant r = restaurants.find("R01230");
  TravelPlanner.TravelOptions o = p.plan(r, "Brickfields", r.getName(), WEEKDAY_6PM);
  TravelPlanner.Train tr = o.transit().train();
  assertNotNull(tr);
  assertEquals("Kelana Jaya Line", tr.line());
  assertEquals("Gombak", tr.towards());
  assertEquals(4, tr.everyMin(), "every 240 s from 5 to 7 pm");
  assertNotNull(tr.lastBack());
  String facts = String.join("\n", o.facts());
  assertTrue(facts.contains("a train about every 4 min"), facts);
  assertTrue(facts.contains("Last train back from"), facts);
  String summary = TravelPlanner.summary(o, null);
  assertTrue(summary.contains("trains every 4 min then"), summary);
  assertNull(TransportGate.check(summary, facts));
  assertNotNull(TransportGate.check("Trains come every 25 min.", facts), "an invented frequency is caught");
 }

 @Test void realRoadsGiveRoutesWithTrafficRangesAndTheRealWalk() {
  TravelPlanner p = new TravelPlanner(new TransportationManager(), gtfsLoaded(), new DropoffDirectory(restaurants.getAll()), FareEstimate.Rates.DEFAULT);
  p.setRoads(new FakeRoads());
  Restaurant r = restaurants.find("R01230");
  TravelPlanner.TravelOptions rush = p.plan(r, "Brickfields", r.getName(), WEEKDAY_6PM);
  assertTrue(rush.drive().roadData());
  assertEquals(2, rush.drive().routes().length);
  assertEquals(4.3, rush.drive().roadKm());
  assertEquals(8, rush.drive().minutesLow(), "6 min without traffic + parking");
  assertEquals(15, rush.drive().minutesHigh(), "× 2 in rush hour + 3");
  assertEquals(12, p.plan(r, "Brickfields", r.getName(), SUNDAY_2PM).drive().minutesHigh(), "× 1.5 otherwise + 3");
  TravelPlanner.Transit t = rush.transit();
  assertEquals(800, t.walkMeters(), "the footpath's length, rounded to 50 m");
  assertEquals("bus", t.paths()[0].kind());
  assertEquals("rail", t.paths()[1].kind());
  assertEquals("#D50032", t.paths()[1].color());
  assertTrue(t.paths()[1].lats().length > 2, "the real Kelana Jaya track, not a straight line");
  assertEquals("walk", t.paths()[2].kind());
  assertTrue(String.join(" ", rush.facts()).contains("via Lebuhraya Persekutuan"));
 }

 @Test void theTrackRunsFromStationToStation() {
  GtfsService g = gtfsLoaded();
  GtfsService.Stop uni = g.railStopNamed("KJ", "UNIVERSITI"), bangsar = g.railStopNamed("KJ", "BANGSAR");
  double[][] track = g.railShapeBetween("KJ", uni.lat, uni.lon, bangsar.lat, bangsar.lon);
  assertNotNull(track);
  int last = track[0].length - 1;
  assertTrue(GtfsService.distanceKm(uni.lat, uni.lon, track[0][0], track[1][0]) < 0.3, "starts at Universiti");
  assertTrue(GtfsService.distanceKm(bangsar.lat, bangsar.lon, track[0][last], track[1][last]) < 0.3, "ends at Bangsar");
  assertNull(g.railShapeBetween("NOPE", uni.lat, uni.lon, bangsar.lat, bangsar.lon));
 }

 @Test void osrmAnswersAreReadAndBadOnesIgnored() {
  String ok = "{\"code\":\"Ok\",\"routes\":[{\"legs\":[{\"summary\":\"Jalan Bangsar\"}],\"distance\":4324.3,\"duration\":339,"
   + "\"geometry\":{\"coordinates\":[[101.66,3.11],[101.67,3.12],[101.68,3.13]]}}]}";
  var routes = com.foodnotfound.api.RoadRouteService.parseForTest(ok);
  assertEquals(1, routes.length);
  assertEquals(4.3, routes[0].distanceKm());
  assertEquals(6, routes[0].minutes());
  assertEquals("Jalan Bangsar", routes[0].via());
  assertEquals(3.13, routes[0].lats()[2]);
  assertNull(com.foodnotfound.api.RoadRouteService.parseForTest("{\"code\":\"NoRoute\"}"));
  assertNull(com.foodnotfound.api.RoadRouteService.parseForTest("not json"));
  assertNull(com.foodnotfound.api.RoadRouteService.parseForTest(null));
 }

 @Test void busAndTrainOptionsReachTheFactsAndTheSummaryWithoutInventedSteps() {
  TravelPlanner p = new TravelPlanner(new TransportationManager(new GtfsService()), gtfsLoaded(), new DropoffDirectory(restaurants.getAll()), FareEstimate.Rates.DEFAULT);
  JourneyPlanner j = new JourneyPlanner();
  j.load();
  p.setJourneys(j);
  Restaurant r = restaurants.find("R01262"); // Restoran Fatty Chong: no train station within a walk
  TravelPlanner.TravelOptions o = p.plan(r, "PJS 1", r.getName(), LocalDateTime.of(2026, 12, 7, 7, 15));
  assertEquals(0, o.transit().legs().length, "no invented 'UM bus, then walk' strip");
  assertTrue(o.routes().options().length >= 2);
  String facts = String.join("\n", o.facts());
  assertTrue(facts.contains("Bus and train option 1 (Rapid KL timetable, not live)"), facts);
  String summary = TravelPlanner.summary(o, null);
  assertTrue(summary.contains("By bus or train:"), summary);
  assertNull(TransportGate.check(summary, facts), "the summary only says what the facts say: " + summary);
  assertNotNull(TransportGate.check("Take bus 999 to the restaurant.", facts), "an invented bus is caught");
 }

 @Test void anOptionWhoseRealWalkIsFarLongerThanTheMapLineIsDropped() {
  // Seen on 4 Dec: OUG Parklane to Fatty Chong is 600 m in a straight line but 4.1 km on foot (round a highway)
  TravelPlanner p = new TravelPlanner(new TransportationManager(new GtfsService()), gtfsLoaded(), new DropoffDirectory(restaurants.getAll()), FareEstimate.Rates.DEFAULT);
  JourneyPlanner j = new JourneyPlanner();
  j.load();
  Restaurant r = restaurants.find("R01262");
  JourneyPlanner.Result raw = j.plan(3.118731, 101.662779, "UM KL Gate", r.getLatitude(), r.getLongitude(), r.getName(), LocalDateTime.of(2026, 12, 7, 7, 15));
  assertTrue(raw.options().length > 0);

  p.setRoads(new FakeRoads() { // every footpath is 4.1 km
   @Override public Route walk(double aLat, double aLon, double bLat, double bLon) { return new Route(4.1, 55, null, new double[]{aLat, bLat}, new double[]{aLon, bLon}); }
  });
  JourneyPlanner.Result tooFar = p.withFootpaths(raw);
  assertEquals(0, tooFar.options().length, "never shown with a walk we did not promise");
  assertTrue(tooFar.note().contains("Moovit"), tooFar.note());

  p.setRoads(new FakeRoads() { // footpaths 1.3 times the straight line: kept, and the total is the sum of the steps as shown
   @Override public Route walk(double aLat, double aLon, double bLat, double bLon) {
    double km = JourneyPlanner.metres(aLat, aLon, bLat, bLon) * 1.3 / 1000;
    return new Route(km, (int) Math.max(1, Math.round(km * 1000 / 75)), null, new double[]{aLat, bLat}, new double[]{aLon, bLon});
   }
  });
  JourneyPlanner.Result real = p.withFootpaths(raw);
  assertEquals(raw.options().length, real.options().length, "ordinary walks drop nothing");
  for(JourneyPlanner.Option o : real.options()) {
   int walk = 0;
   for(JourneyPlanner.Leg l : o.legs()) if(l.mode().equals("WALK")) walk += l.walkMeters();
   assertEquals(walk, o.walkMeters());
   assertTrue(o.minutesLow() <= o.minutesTypical() && o.minutesTypical() <= o.minutesHigh());
  }
 }

 private static JourneyPlanner.Leg leg(String mode, int walkM) {
  return new JourneyPlanner.Leg(mode, mode.equals("WALK") ? null : "X1", null, null, null, "A", 3.11, 101.66, "B", 3.111, 101.661,
   1, 5, null, null, 0, 0, walkM, null, null, new String[0], new double[]{3.11, 3.111}, new double[]{101.66, 101.661}, null, null, null, null);
 }
 private static JourneyPlanner.Option option(int minutes, int walkM, String sig) {
  return new JourneyPlanner.Option(new JourneyPlanner.Leg[]{leg("WALK", walkM), leg("RAIL", 0)}, minutes - 2, minutes, minutes + 4, 0, walkM, "7:00 pm", sig, 0, null);
 }

 @Test void aPlaceAWalkAwayGetsAWalkOptionAndRoutesThatOnlyZigzagAreDropped() {
  // Seen on 8 Dec: UM KL Gate to The Sphere: walk west to LRT Universiti, ride one stop east, walk 700 m back (21 min, 1.3 km on foot),
  // while walking straight there is 1.5 km and 20 min
  TravelPlanner p = withFakes();
  p.setRoads(new FakeRoads() {
   @Override public Route walk(double aLat, double aLon, double bLat, double bLon) { return new Route(1.493, 20, null, new double[]{aLat, bLat}, new double[]{aLon, bLon}); }
  });
  JourneyPlanner.Result raw = new JourneyPlanner.Result(new JourneyPlanner.Option[]{
   option(21, 1300, "zigzag"),   // barely faster and walks almost as far: dropped
   option(10, 300, "quick"),     // clearly faster: kept
   option(24, 500, "less-walk"), // slower, but saves most of the walking (rain, heat): kept
   option(47, 750, "slow")       // saves walking but takes more than twice as long: dropped
  }, null, new String[0]);
  TravelPlanner.Point um = new TravelPlanner.Point("UM KL Gate", 3.118731, 101.662779), sphere = new TravelPlanner.Point("The Sphere", 3.1105092, 101.6675603);
  JourneyPlanner.Result r = p.withWalkAlone(raw, um, sphere, "The Sphere", WEEKDAY_6PM);
  assertEquals(3, r.options().length);
  assertEquals("quick", r.options()[0].signature());
  assertEquals("walk", r.options()[1].signature());
  assertEquals(1, r.options()[1].legs().length);
  assertEquals(1490, r.options()[1].walkMeters());
  assertEquals("The Sphere", r.options()[1].legs()[0].toName());
  assertEquals("less-walk", r.options()[2].signature());
  assertTrue(TravelPlanner.routeFact(2, r.options()[1]).contains("walk all the way"));

  TravelPlanner.Point far = new TravelPlanner.Point("SS2", 3.1179, 101.6230); // about 4.4 km: with buses, walking isn't offered
  assertSame(raw, p.withWalkAlone(raw, um, far, "SS2", WEEKDAY_6PM));

  // no bus or train at all (e.g. late at night): walking is offered up to about 8 km, so the answer is a real path
  TravelPlanner nightWalk = withFakes();
  nightWalk.setRoads(new FakeRoads() {
   @Override public Route walk(double aLat, double aLon, double bLat, double bLon) { return new Route(4.9, 65, null, new double[]{aLat, bLat}, new double[]{aLon, bLon}); }
  });
  JourneyPlanner.Result none = new JourneyPlanner.Result(new JourneyPlanner.Option[0], "Buses and trains have mostly stopped for the night.", new String[0]);
  JourneyPlanner.Result walkOnly = nightWalk.withWalkAlone(none, um, far, "SS2", WEEKDAY_6PM);
  assertEquals(1, walkOnly.options().length, "the walk is the answer");
  assertEquals("walk", walkOnly.options()[0].signature());
  assertEquals(4900, walkOnly.options()[0].walkMeters());
  assertEquals(none.note(), walkOnly.note(), "and the reason there's no bus stays");
  TravelPlanner.Point tooFar = new TravelPlanner.Point("Klang", 3.0449, 101.4456); // about 25 km: not a walk
  assertSame(none, nightWalk.withWalkAlone(none, um, tooFar, "Klang", WEEKDAY_6PM));
 }

 private static GtfsService gtfsLoaded() { GtfsService g = new GtfsService(); g.load(); return g; }
}
