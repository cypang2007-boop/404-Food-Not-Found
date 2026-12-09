package com.foodnotfound.api;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** A silent routing server must not make every plan wait: after one failure the app uses estimates for a while. */
class RoadRouteServiceTest {
 /** Stand-in server: counts calls and answers with a fixed reply (null = no answer). */
 static class FakeServer extends RoadRouteService {
  int calls = 0; String reply = null;
  FakeServer() { super(true); }
  @Override String get(String url) { calls++; return reply; }
 }

 static final String ONE_ROUTE = "{\"code\":\"Ok\",\"routes\":[{\"distance\":6900,\"duration\":900,\"legs\":[{\"summary\":\"Jalan Klang Lama\"}],"
  + "\"geometry\":{\"type\":\"LineString\",\"coordinates\":[[101.6528,3.1187],[101.6526,3.0720]]}}]}";

 @Test void afterNoAnswerItStopsAskingAndPlansUseEstimates() {
  FakeServer s = new FakeServer();
  assertEquals(0, s.drive(3.1187, 101.6528, 3.0720, 101.6526).length);
  assertTrue(s.isPaused(), "one failure pauses the server for a while");
  assertEquals(0, s.drive(3.1187, 101.6528, 3.0800, 101.6600).length);
  assertEquals(2, s.calls, "one retry, then the paused car router is not asked again, so nothing waits on a timeout");
  s.reply = ONE_ROUTE;
  assertNotNull(s.bike(3.1187, 101.6528, 3.0720, 101.6526), "a car failure doesn't stop the bike router");
 }

 @Test void aSecondTryRescuesOneMissedAnswer() {
  FakeServer s = new FakeServer() {
   @Override String get(String url) { calls++; return calls == 1 ? null : ONE_ROUTE; }
  };
  assertEquals(1, s.drive(3.1187, 101.6528, 3.0720, 101.6526).length, "the road route, not a straight line");
  assertFalse(s.isPaused());
 }

 @Test void answersAreKeptAndAnAnswerWithoutARouteDoesNotPause() {
  FakeServer s = new FakeServer();
  s.reply = ONE_ROUTE;
  assertEquals(1, s.drive(3.1187, 101.6528, 3.0720, 101.6526).length);
  s.drive(3.1187, 101.6528, 3.0720, 101.6526);
  assertEquals(1, s.calls, "the same route is answered from memory");
  s.reply = "{\"code\":\"NoRoute\",\"routes\":[]}";
  assertNull(s.walk(3.1, 101.6, 3.2, 101.7));
  assertFalse(s.isPaused(), "the server answered, it just had no route");
 }
}
