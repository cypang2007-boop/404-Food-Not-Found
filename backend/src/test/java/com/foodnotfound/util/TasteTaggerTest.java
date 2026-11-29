package com.foodnotfound.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Module 5 taste notes: real sentences (EN / BM / 中文), negation, budgets, nonsense kept as-is. */
class TasteTaggerTest {
 private static String keys(String text) {
  StringBuilder b = new StringBuilder();
  for(TasteTagger.Tag t:TasteTagger.tag(text)) b.append(b.length()==0 ? "" : " ").append(t.key());
  return b.toString();
 }
 private static TasteTagger.Tag first(String text) { TasteTagger.Tag[] t = TasteTagger.tag(text); return t.length==0 ? null : t[0]; }

 @Test void likeVersusNegation() {
  assertEquals("like:flavour:spicy", keys("I love spicy food"));
  assertEquals("like:flavour:spicy", keys("Spicy"), "a single word is a like");
  assertEquals("avoid:spicy", keys("no spicy food please"));
  assertEquals("avoid:spicy", keys("tak boleh makan pedas"));
  assertEquals("avoid:spicy", keys("我不吃辣"));
  assertEquals("avoid:spicy", keys("I can't take spicy food"));
  assertEquals("like:flavour:spicy", keys("I don't mind spicy food"), "harmless phrases are not negation");
  assertEquals("avoid:cuisine:Japanese", keys("I don't like Japanese food"), "a negation containing 'like' is still negation");
  assertEquals("avoid:cuisine:Japanese", keys("我不喜欢日本菜"));
 }

 @Test void clausesAreReadSeparately() {
  assertEquals("like:flavour:spicy avoid:seafood", keys("I love spicy food but no seafood"));
  assertEquals("avoid:seafood like:flavour:spicy", keys("I hate seafood and love spicy"), "the latest cue decides");
  assertEquals("like:cuisine:Japanese avoid:cuisine:Korean", keys("Japanese yes, Korean tak nak"), "a negation after the word counts");
  assertEquals("avoid:beef", keys("I eat everything except beef"));
 }

 @Test void multilingualCuisinesAndDishes() {
  assertEquals("like:cuisine:Japanese", keys("我喜欢日本菜"));
  assertEquals("like:cuisine:Japanese", keys("sushi every day"));
  assertEquals("like:cuisine:Malay", keys("nasi lemak is life"), "the dish alias beats 'lemak' (creamy)");
  assertEquals("vibe:late-night like:cuisine:Mamak vibe:group-friendly", keys("Late-night mamak with friends"));
  assertEquals("like:cuisine:Thai", keys("Thai food"));
 }

 @Test void avoidsAndDiets() {
  assertEquals("avoid:seafood", keys("Tak makan seafood"));
  assertEquals("avoid:seafood", keys("saya tak makan seafood"));
  assertEquals("avoid:beef", keys("我不吃牛肉"));
  assertEquals("avoid:beef", keys("tak makan daging"), "daging = beef in Malaysian menu usage");
  assertEquals("avoid:nuts", keys("allergic to peanuts"));
  assertEquals("diet:no-pork", keys("No pork"));
  assertEquals("diet:halal", keys("halal only"));
  assertEquals("diet:halal", keys("Muslim-friendly places please"));
  assertEquals("diet:vegetarian", keys("I'm vegetarian"));
  assertEquals("diet:vegetarian", keys("吃素"));
  assertEquals("diet:vegetarian", keys("sayur je"));
  assertEquals("", keys("I'm not vegetarian"), "a negated diet gives no tag");
  assertEquals("🚫 avoids seafood", first("no seafood").label);
  assertEquals("✅ halal only", first("halal only").label);
  assertEquals("🍣 likes Japanese", first("sushi").label);
 }

 @Test void budgetAndRatingWithStatedAssumption() {
  assertEquals("budget:max:15", keys("Usually under RM15"));
  assertEquals("budget:max:20", keys("below 20 ringgit"));
  TasteTagger.Tag cheap = first("cheap");
  assertEquals("budget:max:15", cheap.key());
  assertEquals("💰 up to RM15 (from 'cheap')", cheap.label, "the assumption is said in the label");
  assertEquals("budget:max:15", keys("murah"));
  assertEquals("rating:min:4", keys("at least 4 stars"));
  assertEquals("", keys("from KK8"), "#57 KK8 is not a budget");
 }

 @Test void vibes() {
  assertEquals("vibe:quick-service", keys("I hate waiting"));
  assertEquals("vibe:quick-service", keys("remember I hate waiting"));
  assertEquals("vibe:quiet", keys("I don't like crowded places"));
  assertEquals("vibe:study-friendly", keys("somewhere with wifi to study"));
 }

 @Test void nonsenseIsKeptWithoutTags() {
  assertEquals(0, TasteTagger.tag("asdfgh").length);
  assertEquals(0, TasteTagger.tag("").length);
  assertEquals(0, TasteTagger.tag(null).length);
  assertEquals("", keys("thailand trip"), "whole words only — 'thai' is not inside 'thailand'");
 }

 @Test void whitelistForAiAndStorage() {
  assertNotNull(TasteTagger.fromKey("like:flavour:spicy", null, "ai", false));
  assertEquals("ai", TasteTagger.fromKey("avoid:seafood", null, "ai", false).source);
  assertEquals("like", TasteTagger.fromKey("like:cuisine:japanese", null, "ai", false).kind);
  assertNull(TasteTagger.fromKey("like:flavour:umami-bombs", null, "ai", false));
  assertNull(TasteTagger.fromKey("diet:keto", null, "ai", false));
  assertNull(TasteTagger.fromKey("budget:max:9999", null, "ai", false));
  assertNull(TasteTagger.fromKey("fav:restaurant:R12", null, "ai", false), "an AI can never add a favourite");
  assertNotNull(TasteTagger.fromKey("fav:restaurant:R12", null, "rule", true));
  assertNull(TasteTagger.fromKey("drop table", null, "ai", false));
 }

 @Test void conflictsAndPersonalStatements() {
  TasteTagger.Tag like = first("I love spicy food"), avoid = first("I can't take spicy food");
  assertTrue(TasteTagger.conflicts(like, avoid));
  assertFalse(TasteTagger.conflicts(like, first("Spicy")));
  assertTrue(TasteTagger.conflicts(first("under RM10"), first("under RM20")));
  assertEquals("spice", TasteTagger.topicName(like.topic()));
  assertTrue(TasteTagger.isPersonal("I'm vegetarian"));
  assertTrue(TasteTagger.isPersonal("saya tak makan seafood"));
  assertTrue(TasteTagger.isPersonal("我不吃辣"));
  assertFalse(TasteTagger.isPersonal("japanese food please"), "a one-off search is not a taste to remember");
  assertFalse(TasteTagger.isPersonal("I'm hungry, anything spicy?"), "a mood or a question is not a taste");
  assertFalse(TasteTagger.isPersonal("I'm going to SS2"));
 }
}
