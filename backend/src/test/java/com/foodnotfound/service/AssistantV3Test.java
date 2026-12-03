package com.foodnotfound.service;

import com.foodnotfound.model.CarpoolRequest;
import com.foodnotfound.model.Restaurant;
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
 * Product Direction v3 — assistant: explicit "remember" saves with Undo, usedNotes, suggestion chips that
 * route correctly. No real AI (disabled helper). "Now" = Sat 28 Nov 2026, 12:00 Malaysia time.
 */
class AssistantV3Test {
 @TempDir Path dir;
 static final ZoneId KL = ZoneId.of("Asia/Kuala_Lumpur");
 static final String ME = "26000002";

 private CarpoolManager cp;
 private PreferenceManager prefs;
 private RestaurantManager restaurants;
 private AssistantOrchestrator o;

 @BeforeEach void setUp() {
  TimeUtil.useClock(Clock.fixed(LocalDateTime.of(2026, 11, 28, 12, 0).atZone(KL).toInstant(), KL));
  cp = new CarpoolManager(30, dir.toString()); cp.load();
  prefs = new PreferenceManager(dir.toString()); prefs.load();
  restaurants = new RestaurantManager(new com.foodnotfound.model.Restaurant[0]);
  o = new AssistantOrchestrator(new AiHelper("http://x", "m", ""), cp, restaurants, new ReviewManager(), prefs, new Recommender());
 }
 @AfterEach void reset() { TimeUtil.resetClock(); }

 private String seed(String user, String dest, String when, int size) {
  CarpoolRequest r = new CarpoolRequest();
  r.setUserId(user); r.setDestinationArea(dest); r.setDepartureDateTime(when); r.setPreferredGroupSize(size);
  return cp.createGroup(r, true).getGroupId();
 }
 private void food() {
  Restaurant a = new Restaurant(); a.setId("r1"); a.setName("Sushi Place"); a.setCuisine("Japanese"); a.setPriceLevel(20);
  Restaurant b = new Restaurant(); b.setId("r2"); b.setName("Mamak Corner"); b.setCuisine("Mamak"); b.setPriceLevel(10);
  restaurants.add(a); restaurants.add(b);
 }
 private static TurnResult.Action action(TurnResult r, String type) { for(TurnResult.Action a:r.actions) if(a.type.equals(type)) return a; return null; }
 private static String slot(TurnResult r, String key) { for(String[] kv:r.slots) if(kv[0].equals(key)) return kv[1]; return null; }
 private static boolean has(String[] a, String v) { for(String x:a) if(x.equals(v)) return true; return false; }
 private static void chips(TurnResult r) {
  assertTrue(r.suggestions.length>=2 && r.suggestions.length<=4, "2–4 chips: "+String.join(" | ", r.suggestions)+" for "+r.reply);
 }

 // ================= explicit remember =================
 @Test void rememberAnywhereSavesImmediatelyWithUndo() {
  TurnResult r = o.chat(ME, null, "I love japanese, spicy, remember");
  assertEquals("prefs", r.intent);
  assertEquals("Saved: “I love japanese, spicy” → 🍣 likes Japanese · 🌶 likes spicy", r.reply);
  PreferenceManager.Note[] notes = prefs.notes(ME);
  assertEquals(1, notes.length);
  assertEquals("I love japanese, spicy", notes[0].text);
  TurnResult.Action undo = action(r, "undo_pref");
  assertEquals("Undo", undo.label);
  assertEquals(notes[0].id, undo.value);
  assertNull(undo.confirm, "trivial and reversible: Undo, no confirm");
  assertNull(action(r, "save_pref"));
  assertArrayEquals(new String[]{"What do you remember about me?", "Recommend something for me"}, r.suggestions);
  prefs.remove(ME, undo.value); // what the UI's Undo does (DELETE /api/ai/preferences/{id})
  assertEquals(0, prefs.notes(ME).length);
  TurnResult twice = o.chat(ME, r.sessionId, "remember I love japanese, spicy");
  assertTrue(twice.reply.startsWith("Saved:"), twice.reply);
  TurnResult dup = o.chat(ME, r.sessionId, "I love japanese, spicy, remember");
  assertTrue(dup.reply.contains("already have"), dup.reply);
  assertNull(action(dup, "undo_pref"), "a duplicate saves nothing, so nothing to undo");
  assertEquals(1, prefs.notes(ME).length);
 }

 @Test void commandWordsAreStrippedInEveryLanguage() {
  String[][] cases = {
   {"remember that I'm vegetarian", "I'm vegetarian"},
   {"Please remember: no seafood", "no seafood"},
   {"save this: I love spicy food", "I love spicy food"},
   {"note that I don't eat beef", "I don't eat beef"},
   {"ingat saya suka pedas", "saya suka pedas"},
   {"saya tak makan daging, simpan", "saya tak makan daging"},
   {"记住我不吃辣", "我不吃辣"},
  };
  for(String[] c:cases) {
   TurnResult r = o.chat(ME, null, c[0]);
   String saved = c[0].matches(".*(ingat|simpan).*") ? "Disimpan: “" : c[0].contains("记住") ? "已保存：“" : "Saved: “"; // polish: localised
   assertTrue(r.reply.startsWith(saved+c[1]+"”"), c[0]+" → "+r.reply);
   assertEquals(c[1], prefs.notes(ME)[0].text, c[0]);
  }
  assertEquals(cases.length, prefs.notes(ME).length);
 }

 @Test void questionsListAndGuestsAreAskedToSignIn() {
  prefs.add(ME, "I love spicy food");
  TurnResult list = o.chat(ME, null, "what do you remember about me");
  assertTrue(list.reply.startsWith("Here's what you've told me (1 note)"), list.reply);
  assertNull(action(list, "undo_pref"));
  TurnResult know = o.chat(ME, null, "what do you know about me?");
  assertTrue(know.reply.startsWith("Here's what you've told me"), know.reply);
  TurnResult ask = o.chat(ME, null, "do you remember that I love spicy food?");
  assertTrue(ask.reply.startsWith("Here's what you've told me"), "question form lists: "+ask.reply);
  assertEquals(1, prefs.notes(ME).length, "questions never save");
  TurnResult guest = o.chat(null, null, "I love japanese, spicy, remember");
  assertTrue(guest.reply.contains("Sign in first"), guest.reply);
  assertEquals(1, prefs.notes(ME).length);
  chips(guest);
  TurnResult implicit = o.chat(ME, null, "I'm vegetarian");
  assertEquals("I'm vegetarian", action(implicit, "save_pref").value, "implicit statements still offer Remember this");
  assertEquals(1, prefs.notes(ME).length);
 }

 @Test void rememberIlikeThisPointsAtTheLastFoodSearch() {
  food();
  TurnResult f = o.chat(ME, null, "spicy japanese food please");
  assertTrue(has(f.suggestions, "Remember I like spicy Japanese food"), String.join(" | ", f.suggestions));
  TurnResult r = o.chat(ME, f.sessionId, "Remember I like this");
  assertTrue(r.reply.startsWith("Saved: “I like spicy Japanese food”"), r.reply);
 }

 // ================= used notes =================
 @Test void usedNotesOnlyWhenANoteChangedTheRanking() {
  food();
  assertEquals(0, o.chat(ME, null, "something to eat under RM30").usedNotes.length, "no notes → none used");
  prefs.add(ME, "I love spicy food"); // our listings never say spicy → can't influence the ranking
  TurnResult spicyOnly = o.chat(ME, null, "something to eat under RM30");
  assertEquals(0, spicyOnly.usedNotes.length, String.join(",", spicyOnly.usedNotes));
  prefs.add(ME, "I love japanese food");
  TurnResult used = o.chat(ME, null, "something to eat under RM30");
  assertArrayEquals(new String[]{"🍣 likes Japanese"}, used.usedNotes, used.reply);
  assertTrue(used.reply.contains("matches your note “I love japanese food”"), used.reply);
  TurnResult mem = o.chat(ME, null, "what do you know about me");
  assertTrue(mem.reply.contains("🍣 likes Japanese") && mem.reply.contains("🌶 likes spicy"), mem.reply);
  assertEquals(0, mem.usedNotes.length, "polish: the memory list IS the notes — no redundant 'Used your notes' line");
  assertEquals(0, o.chat(ME, null, "hi").usedNotes.length);
  assertEquals(0, o.chat(null, null, "something to eat under RM30").usedNotes.length, "guests have no notes");
 }

 // ================= suggestions =================
 @Test void greetingChipsEachRouteSensibly() {
  seed("26000001", "SS2", "2026-11-28T20:00", 4);
  TurnResult hi = o.chat(ME, null, "hi");
  assertArrayEquals(new String[]{"Who's going out tonight?", "Something spicy under RM15", "Plan Friday 7pm dinner at Mid Valley"}, hi.suggestions);
  TurnResult who = o.chat(ME, null, hi.suggestions[0]);
  assertEquals("carpool", who.intent);
  assertTrue(who.reply.startsWith("Rides tonight (1 group)"), who.reply);
  assertNotNull(action(who, "join_group"));
  assertEquals("Join the first one", who.suggestions[0]);
  TurnResult joined = o.chat(ME, who.sessionId, "Join the first one");
  assertEquals("join", joined.intent);
  assertNotNull(action(joined, "join_group").confirm, "joining still needs a confirm");
  TurnResult spicy = o.chat(ME, null, hi.suggestions[1]);
  assertEquals("food", spicy.intent);
  assertEquals("15", slot(spicy, "maxBudget"));
  TurnResult plan = o.chat(ME, null, hi.suggestions[2]);
  assertEquals("plan_trip", plan.intent);
  assertEquals("Mid Valley", slot(plan, "destination"));
  assertEquals("19:00", slot(plan, "time"));
  chips(hi); chips(who); chips(spicy); chips(plan); chips(joined);
 }

 @Test void carpoolListChipsJoinShowLaterAndStartOwnRide() {
  String seven = seed("26000001", "SS2", "2026-11-29T19:00", 4);
  String eight = seed("26000004", "SS2", "2026-11-29T20:00", 4);
  TurnResult r = o.chat(ME, null, "anyone riding to SS2 tomorrow 7pm?");
  assertArrayEquals(new String[]{"Join the first one", "Show 8pm instead", "Start my own ride"}, r.suggestions);
  TurnResult join = o.chat(ME, r.sessionId, "Join the first one");
  assertEquals("join", join.intent);
  assertEquals(seven, action(join, "join_group").value);
  TurnResult later = o.chat(ME, r.sessionId, "Show 8pm instead");
  assertEquals("carpool", later.intent);
  assertEquals("20:00", slot(later, "time"));
  assertEquals(eight, action(later, "join_group").value);
  TurnResult own = o.chat(ME, r.sessionId, "Start my own ride");
  assertEquals("carpool", own.intent);
  assertTrue(own.reply.startsWith("Your own ride: SS2 · Sun 29 Nov, 8:00 pm"), own.reply);
  assertTrue(own.reply.contains("(estimate)") && own.reply.contains("nothing is created"), own.reply);
  assertEquals("SS2|2026-11-29T20:00|||", action(own, "fill_carpool").value);
  assertEquals(2, cp.getOpenGroups().length, "nothing created from chat");
  TurnResult guest = o.chat(null, null, "anyone riding to SS2 tomorrow 7pm?");
  assertFalse(has(guest.suggestions, "Join the first one"), "guests can't join → no join chip");
  chips(r); chips(join); chips(later); chips(own); chips(guest);
 }

 @Test void noGroupsChipsTryLaterNearbyAndStartOwn() {
  String mv = seed("26000001", "Mid Valley", "2026-11-29T21:00", 4);
  TurnResult r = o.chat(ME, null, "carpool to Bangsar tomorrow 7pm");
  assertTrue(r.reply.contains("No open group to Bangsar"), r.reply);
  assertArrayEquals(new String[]{"Try 30 min later", "Nearby areas?", "Start my own ride"}, r.suggestions);
  TurnResult later = o.chat(ME, r.sessionId, "Try 30 min later");
  assertEquals("carpool", later.intent);
  assertEquals("19:30", slot(later, "time"));
  assertTrue(later.reply.contains("(Changed: time: 7:00 pm → 7:30 pm)"), later.reply);
  TurnResult near = o.chat(ME, r.sessionId, "Nearby areas?");
  assertEquals("carpool", near.intent);
  assertTrue(near.reply.startsWith("Groups to areas next to Bangsar"), near.reply);
  assertEquals(mv, action(near, "join_group").value);
  assertEquals("Join the first one", near.suggestions[0]);
  TurnResult joinNear = o.chat(ME, near.sessionId, "Join the first one");
  assertEquals(mv, action(joinNear, "join_group").value, "'the first one' = the first nearby group listed");
  chips(r); chips(later); chips(near);
 }

 @Test void foodAndMemoryChipsRouteSensibly() {
  food();
  TurnResult f = o.chat(ME, null, "japanese food please");
  assertArrayEquals(new String[]{"Cheaper options", "Somewhere near SS2", "Remember I like Japanese food"}, f.suggestions);
  TurnResult cheaper = o.chat(ME, f.sessionId, "Cheaper options");
  assertEquals("food", cheaper.intent);
  assertEquals("15", slot(cheaper, "maxBudget"));
  TurnResult cheaper2 = o.chat(ME, f.sessionId, "Cheaper options");
  assertEquals("10", slot(cheaper2, "maxBudget"));
  TurnResult near = o.chat(ME, f.sessionId, "Somewhere near SS2");
  assertEquals("food", near.intent);
  assertEquals("SS2", slot(near, "destination"));
  TurnResult saved = o.chat(ME, f.sessionId, "Remember I like Japanese food");
  assertTrue(saved.reply.startsWith("Saved: “I like Japanese food” → 🍣 likes Japanese"), saved.reply);
  TurnResult after = o.chat(ME, f.sessionId, "japanese food please");
  assertFalse(has(after.suggestions, "Remember I like Japanese food"), "already saved → no chip");
  TurnResult list = o.chat(ME, f.sessionId, saved.suggestions[0]);
  assertEquals("prefs", list.intent);
  assertTrue(list.reply.startsWith("Here's what you've told me"), list.reply);
  assertArrayEquals(new String[]{"Recommend something for me", "Forget Japanese"}, list.suggestions);
  TurnResult rec = o.chat(ME, f.sessionId, saved.suggestions[1]);
  assertEquals("food", rec.intent);
  assertTrue(rec.reply.startsWith("Top picks"), rec.reply);
  TurnResult forget = o.chat(ME, f.sessionId, "Forget Japanese");
  assertTrue(forget.reply.startsWith("Done — I removed 1 note"), forget.reply);
  chips(f); chips(cheaper); chips(near); chips(saved); chips(list); chips(rec); chips(forget);
 }

 @Test void pendingQuestionChipsAnswerTheQuestion() {
  TurnResult r = o.chat(ME, null, "I need a ride");
  assertArrayEquals(new String[]{"SS2", "Mid Valley", "Bangsar"}, r.suggestions);
  TurnResult dest = o.chat(ME, r.sessionId, "SS2");
  assertEquals("carpool", dest.intent);
  assertArrayEquals(new String[]{"7pm", "8pm", "Tomorrow 7pm"}, dest.suggestions);
  TurnResult time = o.chat(ME, r.sessionId, "7pm");
  assertEquals("carpool", time.intent);
  assertTrue(time.reply.startsWith("Looking for: SS2"), time.reply);
  food();
  TurnResult ask = o.chat(ME, null, "I'm hungry");
  assertArrayEquals(new String[]{"Japanese", "Malay", "Under RM15"}, ask.suggestions);
  TurnResult jp = o.chat(ME, ask.sessionId, "Japanese");
  assertEquals("food", jp.intent);
  assertEquals("Japanese", slot(jp, "cuisine"));
 }
}
