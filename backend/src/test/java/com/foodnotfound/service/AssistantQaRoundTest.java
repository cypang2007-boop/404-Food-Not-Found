package com.foodnotfound.service;

import com.foodnotfound.model.CarpoolRequest;
import com.foodnotfound.service.assistant.TurnResult;
import com.foodnotfound.util.TimeUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.*;

/**
 * QA round 1 (browser audit, 29 Nov): assistant turns that went wrong with real data.
 * "Now" = Sun 29 Nov 2026, 08:30 Malaysia time. No real AI (disabled helper).
 */
class AssistantQaRoundTest {
 @TempDir Path dir;
 static final ZoneId KL = ZoneId.of("Asia/Kuala_Lumpur");
 static final String ME = "26001111", OTHER = "26002222", THIRD = "26003333";

 private CarpoolManager cp;
 private PreferenceManager prefs;
 private AssistantOrchestrator o;

 @BeforeEach void setUp() {
  TimeUtil.useClock(Clock.fixed(LocalDateTime.of(2026, 11, 29, 8, 30).atZone(KL).toInstant(), KL));
  cp = new CarpoolManager(30, dir.toString()); cp.load();
  prefs = new PreferenceManager(dir.toString()); prefs.load();
  o = new AssistantOrchestrator(new AIHelper("http://x", "m", ""), cp, new RestaurantManager(new com.foodnotfound.model.Restaurant[0]), new ReviewManager(), prefs, new Recommender());
 }
 @AfterEach void reset() { TimeUtil.resetClock(); }

 private String seed(String user, String dest, String when, int size) {
  CarpoolRequest r = new CarpoolRequest();
  r.setUserId(user); r.setDestinationArea(dest); r.setDepartureDateTime(when); r.setPreferredGroupSize(size);
  return cp.createGroup(r, true).getGroupId();
 }
 private static TurnResult.Action action(TurnResult r, String type) { for(TurnResult.Action a:r.actions) if(a.type.equals(type)) return a; return null; }
 private static String slot(TurnResult r, String key) { for(String[] kv:r.slots) if(kv[0].equals(key)) return kv[1]; return null; }

 @Test void malayAvoidStatementOffersRememberInsteadOfASeafoodSearch() {
  TurnResult r = o.chat(ME, null, "tak makan seafood");
  assertEquals("general", r.intent, r.reply);
  assertNull(action(r, "fill_search"), "an avoid statement is not a search for Seafood");
  TurnResult.Action save = action(r, "save_pref");
  assertNotNull(save, r.reply);
  assertEquals("tak makan seafood", save.value);
  assertTrue(r.reply.contains("🚫 elak makanan laut"), "BM reply, BM tag label: "+r.reply);
  assertNull(slot(r, "cuisine"), "Seafood must not stick as the cuisine for later turns");
  assertEquals(0, prefs.notes(ME).length, "implicit statements are never saved without the tap");
 }

 @Test void englishAndChineseAvoidStatementsToo() {
  assertNotNull(action(o.chat(ME, null, "don't eat pork"), "save_pref"));
  assertNotNull(action(o.chat(ME, null, "我不吃辣"), "save_pref"));
 }

 @Test void aNegatedCuisineInARequestIsNotTheSearchCuisine() {
  TurnResult r = o.chat(ME, null, "recommend dinner, no seafood please");
  assertEquals("food", r.intent);
  TurnResult.Action fill = action(r, "fill_search");
  assertNotNull(fill);
  assertFalse(fill.value.startsWith("Seafood"), fill.value);
 }

 @Test void chineseGoToAPlaceTonightListsRidesNotFood() {
  String g = seed(OTHER, "SS2", "2026-11-29T20:00", 4);
  TurnResult first = o.chat(ME, null, "tak makan seafood");
  TurnResult r = o.chat(ME, first.sessionId, "我想今晚去ss2");
  assertEquals("carpool", r.intent, r.reply);
  // a Chinese question gets a Chinese board card (the card language matches the student's message)
  assertTrue(r.reply.contains("SS2 · 今晚 8:00 pm") && !r.reply.contains(g), r.reply);
  assertEquals(g, action(r, "join_group").value, "the ID only travels in the button value");
  assertNull(action(r, "fill_search"), r.reply);
 }

 @Test void anyRidesTomorrowListsTheBoardEvenAfterAnEarlierPlace() {
  String tomorrow = seed(OTHER, "Bangsar", "2026-11-30T19:00", 4);
  seed(THIRD, "SS2", "2026-11-29T20:00", 4);
  TurnResult a = o.chat(ME, null, "carpool to SS2 tonight 8pm");
  TurnResult r = o.chat(ME, a.sessionId, "Any rides tomorrow?");
  assertTrue(r.reply.startsWith("Rides tomorrow (1 group)"), r.reply);
  assertTrue(r.reply.contains("Bangsar · Tomorrow 7:00 pm"), r.reply);
  assertEquals(tomorrow, r.actions[0].value);
 }

 @Test void tonightInTheMorningMeansFromFivePm() {
  seed(OTHER, "KL Sentral", "2026-11-29T13:00", 4);
  String evening = seed(THIRD, "SS2", "2026-11-29T20:00", 4);
  TurnResult r = o.chat(ME, null, "Who's going out tonight?");
  assertTrue(r.reply.startsWith("Rides tonight (1 group)"), r.reply);
  assertTrue(r.reply.contains("SS2 · Tonight 8:00 pm"), r.reply);
  assertEquals(evening, r.actions[0].value);
  assertFalse(r.reply.contains("KL Sentral"), "a 1 pm ride is not tonight: "+r.reply);
  TurnResult today = o.chat(ME, null, "who's going out today?");
  assertTrue(today.reply.startsWith("Rides today (2 groups)"), today.reply);
 }

 @Test void tonightWithOnlyDaytimeRidesSaysToday() {
  seed(OTHER, "KL Sentral", "2026-11-29T13:00", 4);
  TurnResult r = o.chat(ME, null, "Who's going out tonight?");
  assertTrue(r.reply.startsWith("Rides today (1 group)"), r.reply);
 }

 @Test void joinButtonsSayWhereAndWhenLikeTheBoard() {
  String g = seed(OTHER, "KL Sentral", "2026-11-29T13:00", 4);
  String t = seed(THIRD, "Bangsar", "2026-11-30T19:00", 4);
  TurnResult r = o.chat(ME, null, "who's going out today?");
  TurnResult.Action join = action(r, "join_group");
  assertEquals("Join KL Sentral · 1:00 pm", join.label);
  assertEquals(g, join.value);
  assertEquals("Join the ride to KL Sentral, Today 1:00 pm? You'll be in its group chat and the others will see your student ID.", join.confirm);
  TurnResult first = o.chat(ME, r.sessionId, "join the first one");
  assertTrue(first.reply.contains("Today 1:00 pm"), "same date words as the list: "+first.reply);
  assertEquals("Join KL Sentral · 1:00 pm", action(first, "join_group").label);
  TurnResult tm = o.chat(ME, null, "any rides tomorrow?");
  assertEquals("Join Bangsar · Tomorrow 7:00 pm", action(tm, "join_group").label);
  assertEquals(t, action(tm, "join_group").value);
 }

 @Test void forgetOneTopicOffersToKeepTheRestOfTheNote() {
  o.chat(ME, null, "I love japanese, spicy, remember");
  assertEquals(1, prefs.notes(ME).length);
  TurnResult r = o.chat(ME, null, "forget spicy");
  assertEquals(0, prefs.notes(ME).length);
  TurnResult.Action keep = action(r, "save_pref");
  assertNotNull(keep, r.reply);
  assertEquals("I like Japanese food", keep.value);
  assertEquals("Keep: I like Japanese food", keep.label);
  assertTrue(r.reply.contains("also said"), r.reply);
 }

 @Test void forgetASingleTopicNoteOffersNothingExtra() {
  o.chat(ME, null, "remember I love spicy food");
  TurnResult r = o.chat(ME, null, "forget spicy");
  assertNull(action(r, "save_pref"), r.reply);
 }
 @Test void timeConflictMessageUsesTheTwelveHourClockLikeTheUi() {
  seed(ME, "Mid Valley", "2026-11-29T19:30", 3);
  ConflictException e = assertThrows(ConflictException.class, () -> seed(ME, "Bukit Bintang", "2026-11-29T20:00", 4));
  assertEquals("TIME_CONFLICT", e.getCode());
  assertTrue(e.getMessage().contains("Sun 29 Nov, 7:30 pm"), e.getMessage());
  assertFalse(e.getMessage().contains("19:30"), e.getMessage());
 }
 @Test void malayAndChineseWhoIsGoingListTheBoard() {
  String tomorrow = seed(OTHER, "Bangsar", "2026-11-30T19:00", 4);
  String tonight = seed(THIRD, "SS2", "2026-11-29T20:00", 4);
  TurnResult bm = o.chat(ME, null, "esok ada siapa nak pergi?");
  assertEquals("carpool", bm.intent, bm.reply);
  assertTrue(bm.reply.startsWith("Perjalanan esok (1 kumpulan)"), bm.reply);
  assertTrue(bm.reply.contains("Bangsar · Esok 7:00 pm"), bm.reply);
  assertEquals(tomorrow, bm.actions[0].value);
  TurnResult zh = o.chat(ME, null, "今晚有谁去?");
  assertEquals("carpool", zh.intent, zh.reply);
  assertTrue(zh.reply.startsWith("今晚的行程（1 个）"), zh.reply);
  assertTrue(zh.reply.contains("SS2 · 今晚 8:00 pm"), zh.reply);
  assertEquals(tonight, zh.actions[0].value);
 }
 @Test void theSafetyLineFollowsTheStudentsLanguage() {
  seed(OTHER, "Bangsar", "2026-11-30T19:00", 4);
  assertTrue(o.chat(ME, null, "esok ada siapa nak pergi?").reply.contains("tekan butang Join dan sahkan"));
  assertTrue(o.chat(ME, null, "明天有谁去?").reply.contains("点 Join 按钮并确认"));
  assertTrue(o.chat(ME, null, "any rides tomorrow?").reply.contains("tap a Join button and confirm"));
  assertTrue(o.chat(null, null, "esok ada siapa nak pergi?").reply.contains("Log masuk"), "guests get the sign-in line in Malay too");
 }
}
