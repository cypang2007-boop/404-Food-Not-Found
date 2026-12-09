package com.foodnotfound.service;

import com.foodnotfound.model.Restaurant;
import com.foodnotfound.model.Review;
import com.foodnotfound.service.assistant.TurnResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** "Ask the assistant" from Details: questions about that restaurant are answered from our records, honestly. */
class FocusAnswererTest {
 @TempDir java.nio.file.Path dir;
 FocusAnswerer focus; ReviewManager reviews; Restaurant togather, mystery;

 @BeforeEach void setUp() {
  String d = dir.toString();
  togather = SmartServiceTest.place("R1", "Togather", "Western", 18, 3.1100, 101.6500, "HALAL");
  togather.setAddress("12 Jalan SS2/24, Petaling Jaya");
  mystery = SmartServiceTest.place("R2", "Kedai Mystery", null, 0, 3.1105, 101.6505, null);
  RestaurantManager restaurants = new RestaurantManager(new Restaurant[]{togather, mystery});
  reviews = new ReviewManager(d);
  CarpoolManager carpools = new CarpoolManager(30, d); carpools.load();
  PreferenceManager prefs = new PreferenceManager(d); prefs.load();
  SmartService smart = new SmartService(new ActivityLog(d), prefs, new ProfileStore(d), restaurants, reviews, carpools, new RideHistory(d));
  focus = new FocusAnswerer(reviews, smart);
 }

 @Test void priceHalalAndReviewsComeFromOurRecords() {
  assertTrue(focus.answer("how much is it?", togather, null).reply.contains("RM 18"));
  assertTrue(focus.answer("is it halal?", togather, null).reply.contains("community tag, not a certificate"));
  assertTrue(focus.answer("what do students say?", togather, null).reply.startsWith("No student reviews"));
  Review rv = new Review(); rv.setUserId("26000002"); rv.setRestaurantId("R1"); rv.setStarRating(4); rv.setComment("Good");
  reviews.add(rv);
  assertTrue(focus.answer("is it good?", togather, null).reply.contains("Students rate it 4.0★ (1 review"));
 }

 @Test void whatWeDontKnowIsSaidPlainlyNeverGuessed() {
  String r = focus.answer("tell me about it", mystery, null).reply;
  assertTrue(r.contains("We don't have Kedai Mystery's prices yet"));
  assertTrue(r.contains("no information in our data"), "halal is never guessed");
  assertTrue(focus.answer("what's on the menu", mystery, null).reply.contains("menu isn't in our data"));
 }

 @Test void halalWordingFollowsTheEvidence() {
  Restaurant r = new Restaurant();
  r.setHalal("HALAL"); r.setHalalBasis("CERTIFIED");
  assertTrue(FocusAnswerer.halal(r, "X").contains("certified"));
  r.setHalalBasis("INDICATED");
  assertTrue(FocusAnswerer.halal(r, "X").contains("no certificate number"));
  r.setHalalBasis("OSM_TAG");
  assertTrue(FocusAnswerer.halal(r, "X").contains("community tag, not a certificate"));
  r.setHalal("NOT_HALAL"); r.setHalalBasis("NON_HALAL");
  assertTrue(FocusAnswerer.halal(r, "X").startsWith("Halal: not halal"));
 }

 @Test void otherQuestionsGoToTheNormalAssistant() {
  assertNull(focus.answer("are u ai", togather, null));
  assertNull(focus.answer("how do I get there?", togather, null), "the trip planner answers travel");
  assertNull(focus.answer("cheap food in Bangsar", togather, null), "about another area");
 }

 @Test void answersOfferFollowUps() {
  TurnResult t = focus.answer("where is it", togather, null);
  assertTrue(t.reply.contains("12 Jalan SS2/24"));
  assertTrue(t.suggestions.length > 0);
 }
}
