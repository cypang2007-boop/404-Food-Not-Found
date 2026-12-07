package com.foodnotfound.service;

import com.foodnotfound.model.CarpoolGroup;
import com.foodnotfound.model.CarpoolRequest;
import com.foodnotfound.model.Restaurant;
import com.foodnotfound.model.Review;
import com.foodnotfound.util.TimeUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** "Food OS": the app notices what a student does and offers the next step, from real records only. */
class SmartServiceTest {
 @TempDir java.nio.file.Path dir;
 static final ZoneId KL = ZoneId.of("Asia/Kuala_Lumpur");
 static final String ME = "26000002", FRIEND = "26000003";
 ActivityLog log; PreferenceManager prefs; ProfileStore profiles; ReviewManager reviews; CarpoolManager carpools; SmartService smart;

 static Restaurant place(String id, String name, String cuisine, double price, double lat, double lon, String halal) {
  Restaurant r = new Restaurant();
  r.setId(id); r.setName(name); r.setCuisine(cuisine); r.setPriceLevel(price); r.setLatitude(lat); r.setLongitude(lon); r.setHalal(halal);
  return r;
 }

 @BeforeEach void setUp() {
  setClock(LocalDateTime.of(2026, 12, 6, 12, 7));
  String d = dir.toString();
  Restaurant[] all = {
   place("R1", "Sakura Sushi", "Japanese", 15, 3.1100, 101.6500, null),
   place("R2", "Tokyo Ramen", "Japanese", 18, 3.1127, 101.6500, null),      // ~300 m from R1
   place("R3", "Mamak Corner", "Malaysian", 8, 3.1105, 101.6505, "HALAL"),
   place("R4", "Far Away Sushi", "Japanese", 16, 3.2000, 101.7500, null),  // >10 km away
   place("R5", "Seoul Grill", "Korean", 25, 3.1110, 101.6510, null),
   place("R6", "Halal Bento", "Japanese", 14, 3.1102, 101.6502, "HALAL"),
  };
  log = new ActivityLog(d);
  prefs = new PreferenceManager(d); prefs.load();
  profiles = new ProfileStore(d);
  reviews = new ReviewManager(d);
  carpools = new CarpoolManager(30, d); carpools.load();
  smart = new SmartService(log, prefs, profiles, new RestaurantManager(all), reviews, carpools, new RideHistory(d));
 }
 @AfterEach void reset() { TimeUtil.resetClock(); }
 static void setClock(LocalDateTime t) { TimeUtil.useClock(Clock.fixed(t.atZone(KL).toInstant(), KL)); }

 // ---------- the activity log ----------
 @Test void theLogKeepsAtMost200EventsAndClearsOnRequest() {
  for(int i=0;i<205;i++) log.record(ME, ActivityLog.SEARCH, null, null, "ramen "+i);
  log.record(FRIEND, ActivityLog.VIEW, "R1", null, null);
  assertEquals(ActivityLog.PER_STUDENT, log.forStudent(ME).length);
  assertEquals("ramen 204", log.forStudent(ME)[199].detail(), "the oldest ones go first");
  log.load(); // survives a restart
  assertEquals(200, log.forStudent(ME).length);
  assertEquals(200, log.deleteForUser(ME));
  assertEquals(0, log.forStudent(ME).length);
  assertEquals(1, log.forStudent(FRIEND).length, "another student's activity is untouched");
 }

 @Test void eventsOlderThan30DaysAreForgotten() {
  log.record(ME, ActivityLog.VIEW, "R1", null, null);
  setClock(LocalDateTime.of(2027, 1, 10, 12, 0));
  log.record(ME, ActivityLog.VIEW, "R2", null, null);
  assertEquals(1, log.forStudent(ME).length);
  assertEquals("R2", log.forStudent(ME)[0].restaurantId());
 }

 // ---------- For you ----------
 @Test void forYouIsEmptyWithNothingToGoOn() {
  assertEquals(0, smart.forYou(null, 6).picks().length, "guests");
  assertEquals(0, smart.forYou(ME, 6).picks().length, "no tastes, no activity: the row is not shown");
 }

 @Test void forYouFollowsTastesWithReasonsAndLeavesOutSavedAndAvoided() {
  prefs.add(ME, "I like Japanese food");
  prefs.add(ME, "No Korean food");
  prefs.addFavourite(ME, "R1", "Sakura Sushi");
  SmartService.ForYou f = smart.forYou(ME, 6);
  assertEquals("For your lunch", f.title(), "12:07 is lunch time");
  assertTrue(f.picks().length>0);
  for(SmartService.Pick p : f.picks()) {
   assertNotEquals("R1", p.restaurant().getId(), "already saved: it's in Saved, not a new idea");
   assertNotEquals("R5", p.restaurant().getId(), "Korean is avoided");
   assertTrue(p.reasons().length>0, "every pick says why");
  }
  assertTrue(java.util.Arrays.asList(f.picks()[0].reasons()).contains("Japanese · you like it"));
  int japanese = 0;
  for(SmartService.Pick p : f.picks()) if("Japanese".equals(p.restaurant().getCuisine())) japanese++;
  assertTrue(japanese<=2, "at most two of one cuisine");
 }

 @Test void halalOnlyNeverShowsAPlaceWithoutAHalalTag() {
  prefs.add(ME, "halal only");
  prefs.add(ME, "I like Japanese food");
  for(SmartService.Pick p : smart.forYou(ME, 6).picks())
   assertEquals("HALAL", p.restaurant().getHalal(), p.restaurant().getName()+" has no halal tag: unknown is not halal");
 }

 @Test void personalisingOffMeansNothingPersonal() {
  prefs.add(ME, "I like Japanese food");
  profiles.save(ME, Map.of("personalise", "no"));
  assertEquals(0, smart.forYou(ME, 6).picks().length);
  assertNull(smart.nudge(ME, "food"));
  assertEquals(0, smart.suits(ME, "R2").good().length);
 }

 // ---------- Details ----------
 @Test void suitsYouNamesTheStudentsOwnReasons() {
  prefs.add(ME, "I like Japanese food");
  prefs.add(ME, "Usually under RM10");
  SmartService.Suits s = smart.suits(ME, "R2");
  assertArrayEquals(new String[]{"Japanese · you like it"}, s.good());
  assertArrayEquals(new String[]{"RM18 · over your RM10"}, s.bad());
 }

 @Test void alsoLikeIsNearbyAndAlikeAndSkipsWhatYouAvoid() {
  SmartService.Pick[] guest = smart.alsoLike(null, "R1", 4);
  assertEquals("R6", guest[0].restaurant().getId(), "same cuisine, similar price, closest");
  for(SmartService.Pick p : guest) assertNotEquals("R4", p.restaurant().getId(), "too far to be 'nearby'");
  assertTrue(java.util.Arrays.asList(guest[0].reasons()).contains("Also Japanese"));
  prefs.add(ME, "I don't eat ramen"); // a thing, matched on the listing ("Tokyo Ramen")
  for(SmartService.Pick p : smart.alsoLike(ME, "R1", 4)) assertNotEquals("R2", p.restaurant().getId());
 }

 // ---------- nudges ----------
 @Test void openingAPlaceTwiceOffersTheNextStepOnceDismissedItStays() {
  log.record(ME, ActivityLog.VIEW, "R1", null, null);
  assertNull(smart.nudge(ME, "details:R1"), "once is just a look");
  log.record(ME, ActivityLog.VIEW, "R1", null, null);
  SmartService.Nudge n = smart.nudge(ME, "details:R1");
  assertNotNull(n);
  assertEquals("interest:R1", n.key());
  assertTrue(n.text().contains("Sakura Sushi"));
  assertTrue(n.why().contains("2 times"), "why am I seeing this");
  assertEquals("plan", n.actions()[0].type());
  log.record(ME, ActivityLog.SNOOZE, null, null, n.key());
  assertNull(smart.nudge(ME, "details:R1"), "not now = not for a day");
  setClock(LocalDateTime.of(2026, 12, 7, 13, 0));
  assertNotNull(smart.nudge(ME, "details:R1"), "back the next day");
  log.record(ME, ActivityLog.DISMISS, null, null, n.key());
  assertNull(smart.nudge(ME, "details:R1"), "don't suggest this = never again");
 }

 @Test void planningATripOffersTheRideGoingThereOrToStartOne() {
  SmartService.Nudge start = smart.nudge(ME, "plan:SS2|2026-12-06T19:00");
  assertNotNull(start);
  assertEquals("start_ride", start.actions()[0].type());
  CarpoolRequest q = new CarpoolRequest();
  q.setUserId(FRIEND); q.setDestinationArea("SS2"); q.setDepartureDateTime("2026-12-06T19:10"); q.setPreferredGroupSize(4);
  CarpoolGroup g = carpools.createGroup(q, true);
  SmartService.Nudge join = smart.nudge(ME, "plan:SS2|2026-12-06T19:00");
  assertEquals("join", join.actions()[0].type());
  assertEquals(g.getGroupId(), join.actions()[0].groupId());
  assertTrue(join.text().startsWith("Want to carpool?"));
  carpools.join(g.getGroupId(), ME);
  assertNull(smart.nudge(ME, "plan:SS2|2026-12-06T19:00"), "already in a ride there: nothing to offer");
 }

 @Test void aTasteIsOnlySuggestedNeverSaved() {
  log.record(ME, ActivityLog.SAVE, "R1", null, null);
  log.record(ME, ActivityLog.SAVE, "R2", null, null);
  log.record(ME, ActivityLog.VIEW, "R6", null, null);
  SmartService.Nudge n = smart.nudge(ME, "food");
  assertNotNull(n);
  assertEquals("taste:japanese", n.key());
  assertEquals("add_taste", n.actions()[0].type());
  assertEquals(0, prefs.noteCount(ME), "nothing is added until the student taps Add");
  prefs.add(ME, n.actions()[0].text());
  assertNull(smart.nudge(ME, "food"), "already in My tastes");
 }

 @Test void afterATripItAsksHowItWasOnceUntilReviewed() {
  log.record(ME, ActivityLog.PLAN, "R3", "SS2", SmartService.planDetail("2026-12-06T08:00", null));
  SmartService.Nudge n = smart.nudge(ME, "food");
  assertNotNull(n);
  assertEquals("review:R3", n.key());
  assertTrue(n.text().startsWith("How was Mamak Corner?"));
  assertEquals(1, smart.inbox(ME).length, "also in the inbox");
  Review rv = new Review(); rv.setUserId(ME); rv.setRestaurantId("R3"); rv.setStarRating(4); rv.setComment("Good");
  reviews.add(rv);
  assertNull(smart.nudge(ME, "food"), "reviewed: never asked again");
 }

 @Test void aSearchUsedOftenBecomesTheUsualAtMealTimes() {
  setClock(LocalDateTime.of(2026, 12, 5, 19, 0)); // searched yesterday
  log.record(ME, ActivityLog.SEARCH, null, null, "Nasi lemak");
  log.record(ME, ActivityLog.SEARCH, null, null, "nasi lemak");
  log.record(ME, ActivityLog.SEARCH, null, null, "ramen");
  setClock(LocalDateTime.of(2026, 12, 6, 12, 7));
  assertArrayEquals(new String[]{"nasi lemak"}, smart.forYou(ME, 6).usualSearches());
  SmartService.Nudge n = smart.nudge(ME, "food");
  assertEquals("search", n.actions()[0].type());
  assertTrue(n.text().startsWith("Lunch time."));
  log.record(ME, ActivityLog.SEARCH, null, null, "nasi lemak");
  assertNull(smart.nudge(ME, "food"), "just searched it: done");
  setClock(LocalDateTime.of(2026, 12, 6, 16, 0));
  assertNull(smart.nudge(ME, "food"), "not a meal time");
 }

 @Test void wantToGoStopsOncePlannedOrInARideThere() {
  log.record(ME, ActivityLog.VIEW, "R1", null, null);
  log.record(ME, ActivityLog.VIEW, "R1", null, null);
  assertNotNull(smart.nudge(ME, "details:R1"));
  log.record(ME, ActivityLog.PLAN, "R1", null, SmartService.planDetail("2026-12-06T19:00", null));
  assertNull(smart.nudge(ME, "details:R1"), "planned the trip: done");
 }

 // ---------- inbox, group picks, plan hint ----------
 @Test void theInboxShowsARideLeavingSoon() {
  CarpoolRequest q = new CarpoolRequest();
  q.setUserId(ME); q.setDestinationArea("SS2"); q.setDepartureDateTime("2026-12-06T13:00"); q.setPreferredGroupSize(3);
  carpools.createGroup(q, true);
  SmartService.InboxItem[] in = smart.inbox(ME);
  assertEquals(1, in.length);
  assertEquals("soon", in[0].kind());
  assertTrue(in[0].text().startsWith("Your ride to SS2 leaves in 53 min"), in[0].text());
 }

 @Test void groupPicksRespectEveryonesAvoidsAndNeverSayWhose() {
  CarpoolRequest q = new CarpoolRequest();
  q.setUserId(ME); q.setDestinationArea("SS2"); q.setDepartureDateTime("2026-12-06T19:00"); q.setPreferredGroupSize(3);
  q.setRestaurantId("R1");
  CarpoolGroup g = carpools.createGroup(q, true);
  g.setRestaurantId("R1");
  carpools.join(g.getGroupId(), FRIEND);
  prefs.add(ME, "I like Japanese food");
  prefs.add(FRIEND, "I don't eat ramen");
  SmartService.Pick[] picks = smart.groupPicks(ME, g.getGroupId(), 3);
  assertTrue(picks.length>0);
  for(SmartService.Pick p : picks) {
   assertNotEquals("R2", p.restaurant().getId(), "a friend avoids it");
   for(String c : p.reasons()) assertFalse(c.contains("you like it"), "counts only, never whose taste");
  }
  assertThrows(IllegalArgumentException.class, () -> smart.groupPicks("26000009", g.getGroupId(), 3), "members only");
 }

 @Test void theLastReturnNoteToAnAreaIsOffered() {
  log.record(ME, ActivityLog.PLAN, null, "SS2", SmartService.planDetail("2026-12-01T19:00", "Bus 750 back"));
  SmartService.PlanHint h = smart.planHint(ME, "ss2");
  assertEquals("Bus 750 back", h.returnNote());
  assertEquals("2026-12-01T19:00", h.plannedFor());
  assertNull(smart.planHint(ME, "Bangsar"));
 }

 @Test void cityWideNamesAreNotRideAreas() {
  assertNull(SmartService.narrowArea("Kuala Lumpur"));
  assertEquals("SS2", SmartService.narrowArea("SS2"));
 }
}
