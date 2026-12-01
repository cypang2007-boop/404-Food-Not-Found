package com.foodnotfound.service;
import com.foodnotfound.model.Restaurant;
import com.foodnotfound.model.Review;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

/** Recommender acceptance: dual rating sources separate+labelled, aspect signals, missing data never passes. */
class RecommenderTest {
 private final Recommender rec = new Recommender();
 @TempDir Path tempDir;

 /** The summary of these taste notes for one student (newest last). */
 private PreferenceManager.Summary notes(String... texts) {
  PreferenceManager m = new PreferenceManager(tempDir.toString()); m.load();
  for(String t:texts) m.add("u1", t);
  return m.summary("u1");
 }

 private Restaurant rest(String id, String name, String cuisine, double price, double extRating, String source) {
  Restaurant r = new Restaurant();
  r.setId(id); r.setName(name); r.setCuisine(cuisine);
  r.setPriceLevel(price); r.setExternalRating(extRating); r.setExternalRatingSource(source);
  return r;
 }
 private Review review(int stars, String comment) {
  Review rv = new Review();
  rv.setStarRating(stars); rv.setUserId("u1"); rv.setRestaurantId("r1"); rv.setComment(comment);
  return rv;
 }
 private String reasons(Recommender.Scored s){ return String.join(";", s.reasons); }
 private String misses(Recommender.Scored s){ return String.join(";", s.misses); }

 @Test void cuisineMatchScoresAndMisses() {
  Restaurant[] rs = { rest("a","A","Japanese",20,4.5,"Google"), rest("b","B","Western",20,4.5,"Google") };
  Recommender.Scored[] out = rec.rank(rs, new Recommender.Intent("Japanese",null,null,null,null,false), null);
  assertTrue(out[0].score > out[1].score);
  assertTrue(reasons(out[0]).contains("matches your cuisine"));
  assertTrue(misses(out[1]).contains("you asked for Japanese"));
 }
 @Test void budgetFitAndMenuUnknown() {
  Restaurant[] rs = { rest("a","A","X",18,0,null), rest("b","B","X",30,0,null), rest("c","C","X",0,0,null) };
  Recommender.Scored[] out = rec.rank(rs, new Recommender.Intent(null,25.0,null,null,null,false), null);
  assertEquals(2, out[0].score); // budget fit only
  assertTrue(reasons(out[0]).contains("fits your budget"));
  assertTrue(misses(out[1]).contains("above your RM25"));
  assertTrue(misses(out[2]).contains("price unknown")); // missing data never passes
 }
 @Test void dualRatingsStaySeparateAndLabelled() {
  Restaurant[] rs = { rest("a","A","X",10,4.4,"Google") };
  Recommender.ReviewSignals signals = new Recommender.ReviewSignals(4.2, 11, false, false, false);
  Recommender.Scored[] out = rec.rank(rs, new Recommender.Intent(null,null,4.0,null,null,false), new Recommender.ReviewSignals[]{signals});
  String reasons = reasons(out[0]);
  assertTrue(reasons.contains("Google rating"));      // external labelled by source
  assertTrue(reasons.contains("in-app reviewers"));   // internal labelled separately
  assertFalse(reasons.contains("combined"));           // never blended
 }
 @Test void internalRatingBelowFloorIsAMiss() {
  Restaurant[] rs = { rest("a","A","X",10,4.8,"Google") };
  Recommender.ReviewSignals signals = new Recommender.ReviewSignals(3.1, 5, false, false, false);
  Recommender.Scored[] out = rec.rank(rs, new Recommender.Intent(null,null,4.0,null,null,false), new Recommender.ReviewSignals[]{signals});
  assertTrue(reasons(out[0]).contains("Google rating"));
  assertTrue(misses(out[0]).contains("in-app average is 3.1"));
 }
 @Test void reviewAspectSignalsFeedBudget() {
  Restaurant[] rs = { rest("a","CheapReviewed","X",0,0,null), rest("b","ExpensiveReviewed","X",0,0,null) };
  Recommender.ReviewSignals[] signals = {
   new Recommender.ReviewSignals(4,3,true,false,false),
   new Recommender.ReviewSignals(4,3,false,true,false)
  };
  Recommender.Scored[] out = rec.rank(rs, new Recommender.Intent(null,20.0,null,null,null,false), signals);
  assertTrue(reasons(out[0]).contains("reviewers say prices are reasonable"));
  assertTrue(misses(out[1]).contains("reviewers mention it's expensive"));
 }
 @Test void quickMealPenalisesSlowReviews() {
  Restaurant[] rs = { rest("a","A","X",10,0,null) };
  Recommender.ReviewSignals slow = new Recommender.ReviewSignals(4,3,false,false,true);
  Recommender.Scored[] out = rec.rank(rs, new Recommender.Intent(null,null,null,null,null,true), new Recommender.ReviewSignals[]{slow});
  assertEquals(-1, out[0].score);
  assertTrue(misses(out[0]).contains("long waiting times"));
 }
 @Test void preferenceBoostAlwaysAttributed() {
  Restaurant[] rs = { rest("a","A","Japanese",20,0,null) };
  Recommender.Scored[] out = rec.rank(rs, new Recommender.Intent(null,null,null,"Japanese",25.0,false), null);
  assertTrue(reasons(out[0]).contains("saved preference"));
 }
 @Test void signalsFromReviewsCountsAndJudges() {
  Review[] rs = {
   review(5,"Tasted amazing, generous portions"),
   review(3,"Quite expensive and long wait")
  };
  Recommender.ReviewSignals s = rec.signalsFromReviews(rs);
  assertEquals(2, s.internalReviewCount);
  assertEquals(4.0, s.internalAvgStars, 0.01);
  assertTrue(s.reviewsSayExpensive);
  assertTrue(s.reviewsSaySlow);
  assertFalse(s.reviewsSayCheap);
 }
 @Test void signalsNoReviewsIsNeutral() {
  Recommender.ReviewSignals s = rec.signalsFromReviews(new Review[0]);
  assertEquals(0, s.internalReviewCount);
  assertFalse(s.reviewsSayCheap);
 }
 @Test void emptyIntentLeavesOrderUnchanged() {
  Restaurant[] rs = { rest("a","A","X",0,0,null) };
  Recommender.Scored[] out = rec.rank(rs, new Recommender.Intent(null,null,null,null,null,false), null);
  assertEquals(0, out[0].score);
 }
 @Test void sortDescending() {
  Restaurant[] rs = {
   rest("a","Low","Western",40,3.0,"Google"),
   rest("b","High","Japanese",15,4.6,"Google")
  };
  Recommender.Scored[] out = rec.rank(rs, new Recommender.Intent("Japanese",20.0,4.0,null,null,false), null);
  assertEquals("High", out[0].restaurant.getName());
 }

 // ================= module 5 taste notes =================
 @Test void avoidedCuisineIsPenalisedAndAttributedToTheNote() {
  Restaurant[] rs = { rest("a","Seoul Garden","Korean",20,4.5,"Google"), rest("b","Nasi Kandar Pelita","Mamak",12,4.0,"Google") };
  Recommender.Scored[] out = rec.rank(rs, new Recommender.Intent(null,null,null,false, notes("I don't like Korean food")), null);
  assertEquals("Nasi Kandar Pelita", out[0].restaurant.getName());
  assertTrue(out[1].score<0);
  assertTrue(misses(out[1]).contains("you noted “I don't like Korean food”"), misses(out[1]));
 }
 @Test void avoidedThingFlaggedOnlyWhenTheListingSaysSo() {
  Restaurant[] rs = { rest("a","Seafood Corner","Seafood",20,0,null), rest("b","Ikan Bakar Pak Ali","Malay",15,0,null), rest("c","Ayam Gepuk","Malay",10,0,null) };
  Recommender.Scored[] out = rec.rank(rs, new Recommender.Intent(null,null,null,false, notes("saya tak makan seafood")), null);
  assertEquals("Ayam Gepuk", out[0].restaurant.getName());
  assertTrue(misses(out[1]).contains("you noted “saya tak makan seafood”") && misses(out[2]).contains("you noted"), misses(out[1])+" | "+misses(out[2]));
  String[] caveats = rec.tasteCaveats(notes("saya tak makan seafood"), rs);
  assertTrue(String.join(" ", caveats).contains("check the menu"), "ingredients aren't in the data — said honestly");
 }
 @Test void likedCuisineBoostedWithTheNoteAndSearchStillWins() {
  Restaurant[] rs = { rest("a","Sushi Mentai","Japanese",25,0,null), rest("b","Burger Lab","Burger",25,0,null) };
  Recommender.Scored[] out = rec.rank(rs, new Recommender.Intent(null,null,null,false, notes("我喜欢日本菜")), null);
  assertEquals("Sushi Mentai", out[0].restaurant.getName());
  assertTrue(reasons(out[0]).contains("matches your note “我喜欢日本菜”"), reasons(out[0]));
  Recommender.Scored[] burger = rec.rank(rs, new Recommender.Intent("Burger",null,null,false, notes("我喜欢日本菜")), null);
  assertEquals("Burger Lab", burger[0].restaurant.getName(), "what the student searched for beats a note");
 }
 @Test void flavourOnlyFromDataOtherwiseAnHonestCaveat() {
  Restaurant[] rs = { rest("a","Plain Cafe","Cafe",10,0,null), rest("b","Spicy Wok","Chinese",10,0,null) };
  PreferenceManager.Summary spicy = notes("I love spicy food");
  Recommender.Scored[] out = rec.rank(rs, new Recommender.Intent(null,null,null,false, spicy), null);
  assertEquals("Spicy Wok", out[0].restaurant.getName());
  assertTrue(reasons(out[0]).contains("its listing says spicy"));
  assertEquals(0, out[1].reasons.length, "no pretending the cafe is spicy");
  Restaurant[] plain = { rest("a","Plain Cafe","Cafe",10,0,null) };
  assertTrue(String.join(" ", rec.tasteCaveats(spicy, plain)).contains("can't check spiciness from our data"));
  assertTrue(String.join(" ", rec.tasteCaveats(notes("halal only"), plain)).contains("Halal status isn't in our data"));
 }
 @Test void noteBudgetOnlyWhenTheSearchHasNone() {
  Restaurant[] rs = { rest("a","Cheap Eats","Malay",9,0,null), rest("b","Fancy","Western",40,0,null) };
  Recommender.Scored[] out = rec.rank(rs, new Recommender.Intent(null,null,null,false, notes("cheap")), null);
  assertTrue(reasons(out[0]).contains("within the RM15 in your note “cheap”"), reasons(out[0]));
  assertTrue(misses(out[1]).contains("above the RM15"));
  Recommender.Scored[] typed = rec.rank(rs, new Recommender.Intent(null,50.0,null,false, notes("cheap")), null);
  assertFalse(reasons(typed[0]).contains("your note"), "a typed budget is never silently overridden");
 }
}
