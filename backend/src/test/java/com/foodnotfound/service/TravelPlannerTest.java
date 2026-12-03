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

 @Test void factsAndSummaryOnlyStateWhatWasComputed() {
  Restaurant r = restaurants.find("R00930");
  TravelPlanner.TravelOptions o = planner.plan(r, "Taman Tun Dr Ismail", r.getName(), SUNDAY_2PM);
  String facts = String.join("\n", o.facts());
  assertTrue(facts.contains(o.transit().stationName()));
  assertTrue(facts.contains("estimate"));
  String summary = TravelPlanner.summary(o, null);
  assertTrue(summary.startsWith("No ride goes there"));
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
  InterpretationService ai = new InterpretationService(new AiHelper("http://localhost/x", "m", "test-key")) {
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
  InterpretationService ai = new InterpretationService(new AiHelper("http://localhost/x", "m", "test-key")) {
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

 private static GtfsService gtfsLoaded() { GtfsService g = new GtfsService(); g.load(); return g; }
}
