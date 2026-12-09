package com.foodnotfound.service;

import com.foodnotfound.controller.ExternalReviewsController;
import com.foodnotfound.util.TimeUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockHttpServletRequest;

import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.*;

/** Layer 2 protection for the Google free amounts: switch, daily limits, per-visitor speed, saved Place IDs. */
class GoogleProtectionTest {
 @TempDir Path dir;
 static final ZoneId KL = ZoneId.of("Asia/Kuala_Lumpur");

 @BeforeEach void setUp() { at(2026, 12, 4, 17); }
 @AfterEach void reset() { TimeUtil.resetClock(); }
 private static void at(int y, int m, int d, int h) {
  TimeUtil.useClock(Clock.fixed(LocalDateTime.of(y, m, d, h, 0).atZone(KL).toInstant(), KL));
 }
 private GoogleGuard guard(boolean on, int cards, int searches, int perMinute) {
  return new GoogleGuard(on, cards, searches, perMinute, dir.toString());
 }

 // ---------- GoogleGuard ----------
 @Test void theSwitchTurnsEverythingOff() {
  GoogleGuard g = guard(false, 250, 200, 30);
  assertEquals(GoogleGuard.Verdict.OFF, g.tryCard("1.2.3.4"));
  assertEquals(GoogleGuard.Verdict.OFF, g.trySearch());
  assertEquals(0, g.cardsToday());
 }

 @Test void zeroMeansNoDailyLimitOfOursButStillCounts() {
  GoogleGuard g = guard(true, 0, 0, 1000);
  for (int i = 0; i < 400; i++) assertEquals(GoogleGuard.Verdict.OK, g.tryCard("v" + (i % 50)));
  for (int i = 0; i < 300; i++) assertEquals(GoogleGuard.Verdict.OK, g.trySearch());
  assertEquals(400, g.cardsToday());
  assertEquals(300, g.searchesToday());
 }

 @Test void theDailyLimitsStopAndResetTheNextDay() {
  GoogleGuard g = guard(true, 3, 2, 100);
  for (int i = 0; i < 3; i++) assertEquals(GoogleGuard.Verdict.OK, g.tryCard("v" + i));
  assertEquals(GoogleGuard.Verdict.DAILY_LIMIT, g.tryCard("v9"));
  assertEquals(GoogleGuard.Verdict.OK, g.trySearch());
  assertEquals(GoogleGuard.Verdict.OK, g.trySearch());
  assertEquals(GoogleGuard.Verdict.DAILY_LIMIT, g.trySearch());
  assertEquals(3, guard(true, 3, 2, 100).cardsToday(), "a restart keeps today's count (google_usage.txt)");
  at(2026, 12, 5, 0);
  assertEquals(GoogleGuard.Verdict.OK, g.tryCard("v1"), "a new Malaysian day starts at zero");
  assertEquals(1, g.cardsToday());
 }

 @Test void oneVisitorCannotUseItAllInAMinute() {
  GoogleGuard g = guard(true, 250, 200, 2);
  assertEquals(GoogleGuard.Verdict.OK, g.tryCard("1.1.1.1"));
  assertEquals(GoogleGuard.Verdict.OK, g.tryCard("1.1.1.1"));
  assertEquals(GoogleGuard.Verdict.TOO_FAST, g.tryCard("1.1.1.1"));
  assertEquals(GoogleGuard.Verdict.OK, g.tryCard("2.2.2.2"), "someone else still can");
  assertEquals(3, g.cardsToday(), "a refused card isn't counted");
 }

 // ---------- PlaceIdLinks ----------
 @Test void placeIdsAreSavedAndNoMatchIsTriedAgainAfterAWeek() {
  PlaceIdLinks l = new PlaceIdLinks(dir.toString());
  assertNull(l.get("R1"));
  l.put("R1", "ChIJabcdefghij");
  l.put("R2", "");
  PlaceIdLinks again = new PlaceIdLinks(dir.toString());
  assertEquals("ChIJabcdefghij", again.get("R1").placeId(), "read back from google_place_links.txt");
  assertNull(again.get("R2").placeId(), "no match is remembered");
  assertFalse(again.get("R2").stale(TimeUtil.now().toLocalDate()));
  assertTrue(again.get("R2").stale(TimeUtil.now().toLocalDate().plusDays(8)), "and tried again after a week");
  assertFalse(again.get("R1").stale(TimeUtil.now().toLocalDate().plusDays(200)), "a match lasts a year");
  again.put("R2", "ChIJzyxwvutsrq");
  assertEquals("ChIJzyxwvutsrq", new PlaceIdLinks(dir.toString()).get("R2").placeId());
  assertEquals(2, new PlaceIdLinks(dir.toString()).size());
 }

 @Test void theSearchOnlyAcceptsPlacesNearOurRestaurant() throws Exception {
  String body = GooglePlacesService.searchBody("Nasi Kandar \"JMT\"", 3.07, 101.65);
  com.fasterxml.jackson.databind.JsonNode j = new com.fasterxml.jackson.databind.ObjectMapper().readTree(body);
  assertEquals("Nasi Kandar \"JMT\"", j.get("textQuery").asText());
  assertNull(j.get("locationBias"), "a bias let a far branch (Puchong) through");
  com.fasterxml.jackson.databind.JsonNode box = j.get("locationRestriction").get("rectangle");
  assertEquals(3.07 - 0.0027, box.get("low").get("latitude").asDouble(), 1e-9);
  assertEquals(101.65 + 0.0027, box.get("high").get("longitude").asDouble(), 1e-9);
 }

 // ---------- the endpoint every Google card asks first ----------
 /** Google stand-in: counts searches, answers from a fixed reply. */
 static class FakePlaces extends GooglePlacesService {
  int searches = 0; String reply = "ChIJfakePlace01"; boolean configured = true;
  @Override public boolean isConfigured() { return configured; }
  @Override public String findPlaceIdOnly(String name, double lat, double lon) { searches++; return reply; }
 }
 static class FakeData extends AdminRestaurantService {
  @Override public RestaurantLocation findLocation(String id) {
   return id.startsWith("R") ? new RestaurantLocation("Test Place " + id, 3.1, 101.6) : null;
  }
 }
 private static MockHttpServletRequest from(String ip) { MockHttpServletRequest r = new MockHttpServletRequest(); r.setRemoteAddr(ip); return r; }

 @Test void eachRestaurantIsSearchedOnceAndEveryCardIsCounted() {
  FakePlaces places = new FakePlaces();
  GoogleGuard g = guard(true, 250, 200, 30);
  ExternalReviewsController c = new ExternalReviewsController(places, new FakeData(), g, new PlaceIdLinks(dir.toString()));
  ExternalReviewsController.ExternalReviews first = c.externalReviews("R1", from("1.1.1.1"));
  assertEquals(true, first.available());
  assertEquals("ChIJfakePlace01", first.placeId());
  for (int i = 0; i < 4; i++) c.externalReviews("R1", from("1.1.1.1"));
  assertEquals(1, places.searches, "searched once, then the saved ID is used");
  assertEquals(5, g.cardsToday(), "but every card shown is counted");
  // after a restart the saved ID is still used
  new ExternalReviewsController(places, new FakeData(), g, new PlaceIdLinks(dir.toString())).externalReviews("R1", from("1.1.1.1"));
  assertEquals(1, places.searches);
 }

 @Test void limitsSwitchAndMissingKeyAllFallBackWithAReason() {
  FakePlaces places = new FakePlaces();
  PlaceIdLinks links = new PlaceIdLinks(dir.toString());
  assertEquals("OFF", new ExternalReviewsController(places, new FakeData(), guard(false, 250, 200, 30), links)
   .externalReviews("R1", from("1.1.1.1")).reasonCode());
  places.configured = false;
  assertEquals("NO_KEY", new ExternalReviewsController(places, new FakeData(), guard(true, 250, 200, 30), links)
   .externalReviews("R1", from("1.1.1.1")).reasonCode());
  places.configured = true;
  ExternalReviewsController c = new ExternalReviewsController(places, new FakeData(), guard(true, 1, 200, 30), links);
  assertEquals(true, c.externalReviews("R1", from("1.1.1.1")).available());
  assertEquals("DAILY_LIMIT", c.externalReviews("R1", from("2.2.2.2")).reasonCode());
  assertEquals("NOT_FOUND", c.externalReviews("X9", from("1.1.1.1")).reasonCode());
 }

 @Test void noMatchIsRememberedButAnErrorIsNot() {
  FakePlaces places = new FakePlaces();
  GoogleGuard g = guard(true, 250, 200, 30);
  ExternalReviewsController c = new ExternalReviewsController(places, new FakeData(), g, new PlaceIdLinks(dir.toString()));
  places.reply = null; // Google failed
  assertEquals("ERROR", c.externalReviews("R5", from("1.1.1.1")).reasonCode());
  places.reply = "";   // Google answered: no such place
  assertEquals("NO_MATCH", c.externalReviews("R5", from("1.1.1.1")).reasonCode());
  assertEquals("NO_MATCH", c.externalReviews("R5", from("1.1.1.1")).reasonCode());
  assertEquals(2, places.searches, "the error was retried once; the no-match wasn't searched again");
  assertEquals(0, g.cardsToday(), "no card, nothing counted");
 }
}
