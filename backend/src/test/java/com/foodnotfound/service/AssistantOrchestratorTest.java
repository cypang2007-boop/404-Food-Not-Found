package com.foodnotfound.service;

import com.foodnotfound.model.CarpoolGroup;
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
 * Whole conversations with the picky-user sentences (28 Nov). Never calls the real AI: the AIHelper is
 * either disabled (empty key) or a stub. "Now" is frozen at Sat 28 Nov 2026, 12:00 Malaysia time.
 */
class AssistantOrchestratorTest {
 @TempDir Path tempDir;
 static final ZoneId KL = ZoneId.of("Asia/Kuala_Lumpur");
 static final String ME = "26000002", OTHER = "26000009";

 @BeforeEach void freeze() { TimeUtil.useClock(Clock.fixed(LocalDateTime.of(2026, 11, 28, 12, 0).atZone(KL).toInstant(), KL)); }
 @AfterEach void unfreeze() { TimeUtil.resetClock(); }

 /** AI stub: returns a fixed text and records how often it was called and the last prompt. */
 static class StubAi extends AIHelper {
  String answer; int calls; String lastSystem, lastPrompt;
  StubAi(String answer) { super("http://localhost/x", "m", "test-key"); this.answer = answer; }
  @Override public String ask(String system, String prompt) { calls++; lastSystem = system; lastPrompt = prompt; return answer; }
 }

 private CarpoolManager cp;
 private PreferenceManager prefs;
 private RestaurantManager restaurants;

 private AssistantOrchestrator orchestrator(AIHelper ai) {
  cp = new CarpoolManager(30, tempDir.toString()); cp.load();
  prefs = new PreferenceManager(tempDir.toString()); prefs.load();
  restaurants = new RestaurantManager(new com.foodnotfound.model.Restaurant[0]);
  return new AssistantOrchestrator(ai==null ? new AIHelper("http://x", "m", "") : ai, cp, restaurants, new ReviewManager(), prefs, new Recommender());
 }
 private String seed(String userId, String dest, String when, int size) {
  CarpoolRequest r = new CarpoolRequest();
  r.setUserId(userId); r.setDestinationArea(dest); r.setDepartureDateTime(when); r.setPreferredGroupSize(size);
  CarpoolGroup g = cp.createGroup(r, true);
  return g.getGroupId();
 }
 private static String slot(TurnResult r, String key) { for(String[] kv:r.slots) if(kv[0].equals(key)) return kv[1]; return null; }
 private static TurnResult.Action action(TurnResult r, String type) { for(TurnResult.Action a:r.actions) if(a.type.equals(type)) return a; return null; }
 private static int count(TurnResult r, String type) { int n=0; for(TurnResult.Action a:r.actions) if(a.type.equals(type)) n++; return n; }

 // ================= the carpool conversation =================
 @Test void carpoolConversationFillsSlotsAndReturnsVerifiedGroups() {
  AssistantOrchestrator o = orchestrator(null);
  String seven = seed("26000001", "SS2", "2026-11-29T19:00", 4);
  String eight = seed("26000004", "SS2", "2026-11-29T20:00", 4);
  String bangsar = seed("26000003", "Bangsar", "2026-11-29T19:00", 4);

  TurnResult hi = o.chat(ME, null, "hi");
  assertEquals("greeting", hi.intent);
  assertFalse(hi.reply.contains("LRT") || hi.reply.toLowerCase().contains("compare transport"), "#68 no over-promise: "+hi.reply);

  TurnResult r1 = o.chat(ME, hi.sessionId, "anyone riding to SS2 tomorrow 7pm?");
  assertEquals("carpool", r1.intent);
  assertEquals("SS2", slot(r1, "destination"));
  assertNull(slot(r1, "pickup"), "#8 'riding' is not a pickup");
  assertFalse(r1.reply.contains("Riding"));
  TurnResult.Action join = action(r1, "join_group");
  assertEquals(seven, join.value);
  assertEquals("Join the ride to SS2, Tomorrow 7:00 pm? You'll be in its group chat and the others will see your student ID.", join.confirm); // QA round 1: relative day like the board; polish: no ID
  assertTrue(r1.reply.contains("Other times the same day") && r1.reply.contains("2. SS2 · Tomorrow 8:00 pm"), "#53 8pm group listed apart: "+r1.reply);
  assertEquals(eight, r1.actions[1].value, "the 8pm group's ID is only in its button");

  TurnResult r2 = o.chat(ME, r1.sessionId, "3 of us");
  assertEquals("carpool", r2.intent);
  assertEquals("3", slot(r2, "groupSize"));
  assertTrue(r2.reply.contains("room for all 3 of you"), r2.reply);

  TurnResult r3 = o.chat(ME, r2.sessionId, "actually make it bangsar");
  assertEquals("Bangsar", slot(r3, "destination"), "#52 the correction overwrites the slot");
  assertEquals(bangsar, action(r3, "join_group").value);
  assertTrue(r3.reply.contains("SS2 → Bangsar"), "the change is stated: "+r3.reply);
 }

 @Test void p53_whatAbout8pmOnlyCalls8pmGroupsMatches() {
  AssistantOrchestrator o = orchestrator(null);
  seed("26000001", "SS2", "2026-11-29T19:00", 4);
  String eight = seed("26000004", "SS2", "2026-11-29T20:00", 4);
  TurnResult r1 = o.chat(ME, null, "anyone riding to SS2 tomorrow 7pm?");
  TurnResult r2 = o.chat(ME, r1.sessionId, "what about 8pm");
  assertEquals("20:00", slot(r2, "time"));
  assertEquals(eight, action(r2, "join_group").value, "the 8pm group is the first (best) one");
  // polish: rides are described by place + time, never by internal ID
  assertTrue(r2.reply.contains("1. SS2 · Tomorrow 8:00 pm") && r2.reply.contains("Best fit: the first one"), r2.reply);
  int other = r2.reply.indexOf("Other times the same day");
  assertTrue(other>0 && r2.reply.indexOf("Tomorrow 7:00 pm")>other, "7pm only under other times: "+r2.reply);
  assertFalse(r2.reply.matches("(?s).*\\bGR-\\d.*"), r2.reply);
 }

 @Test void p61_joinItGivesAConfirmButtonAndNeverJoins() {
  AssistantOrchestrator o = orchestrator(null);
  String seven = seed("26000001", "SS2", "2026-11-29T19:00", 4);
  String eight = seed("26000004", "SS2", "2026-11-29T20:00", 4);
  TurnResult r1 = o.chat(ME, null, "anyone riding to SS2 tomorrow 7pm?");
  TurnResult j = o.chat(ME, r1.sessionId, "join it");
  assertEquals("join", j.intent);
  TurnResult.Action a = action(j, "join_group");
  assertEquals(seven, a.value);
  assertNotNull(a.confirm);
  assertFalse(cp.getGroup(seven).isMember(ME), "chat never joins server-side");
  assertEquals(eight, action(o.chat(ME, r1.sessionId, "the second one"), "join_group").value);
  assertEquals(seven, action(o.chat(ME, r1.sessionId, "join "+seven), "join_group").value);
 }

 @Test void p61_guestsAreAskedToSignIn() {
  AssistantOrchestrator o = orchestrator(null);
  seed("26000001", "SS2", "2026-11-29T19:00", 4);
  TurnResult r1 = o.chat(null, null, "anyone riding to SS2 tomorrow 7pm?");
  assertEquals(0, count(r1, "join_group"), "no join buttons for guests");
  assertTrue(r1.reply.contains("Sign in"));
  TurnResult j = o.chat(null, r1.sessionId, "join it");
  assertTrue(j.reply.startsWith("Sign in first"), j.reply);
  assertNull(action(j, "join_group"));
 }

 @Test void p8_p57_fromKk8SentenceKeepsPickupFlexAndNoBudget() {
  AssistantOrchestrator o = orchestrator(null);
  TurnResult r = o.chat(ME, null, "from KK8 to SS2 next friday 7pm, can leave 15 minutes later");
  assertEquals("KK8", slot(r, "pickup"));
  assertEquals("15", slot(r, "flexAfter"));
  assertNull(slot(r, "maxBudget"));
  assertEquals("2026-12-04", slot(r, "date"));
  assertEquals("SS2|2026-12-04T19:00||KK8|", action(r, "fill_carpool").value);
 }

 @Test void p52_aFreshTripDoesNotInheritTheOldPickupOrReturnTime() {
  AssistantOrchestrator o = orchestrator(null);
  TurnResult r1 = o.chat(ME, null, "from KK8 to SS2 next friday 7pm, back by 10, 3 of us");
  assertEquals("KK8", slot(r1, "pickup"));
  TurnResult r2 = o.chat(ME, r1.sessionId, "ride to bangsar tomorrow 8pm");
  assertNull(slot(r2, "pickup"));
  assertNull(slot(r2, "returnBy"));
  assertNull(slot(r2, "groupSize"));
  TurnResult r3 = o.chat(ME, r2.sessionId, "3 of us");
  TurnResult r4 = o.chat(ME, r3.sessionId, "actually make it SS2");
  assertEquals("3", slot(r4, "groupSize"), "a correction keeps the rest");
  assertEquals("2026-11-29", slot(r4, "date"));
 }

 @Test void p56_at7IsSevenPmAndSaysSo() {
  AssistantOrchestrator o = orchestrator(null);
  TurnResult r = o.chat(ME, null, "ride to ss2 at 7");
  assertEquals("19:00", slot(r, "time"));
  assertTrue(r.reply.contains("7:00 pm — say 7am if you meant morning"), r.reply);
  assertTrue(r.reply.contains("today"), "the day reading is stated too: "+r.reply);
 }

 @Test void p60_threeWeeksExplainsTheLimit() {
  AssistantOrchestrator o = orchestrator(null);
  TurnResult r = o.chat(ME, null, "carpool to SS2 in 3 weeks");
  assertTrue(r.reply.contains("14 days"), r.reply);
  assertNull(slot(r, "date"));
 }

 @Test void p55_planWithReturnTimeAndEstimates() {
  AssistantOrchestrator o = orchestrator(null);
  TurnResult r = o.chat(ME, null, "plan my trip to mid valley friday 7pm, need to be back by 10");
  assertEquals("plan_trip", r.intent);
  assertEquals("Mid Valley", slot(r, "destination"), "#54 not 'Mid'");
  assertEquals("22:00", slot(r, "returnBy"));
  assertTrue(r.reply.contains("back by 10:00 pm"), r.reply);
  assertTrue(r.reply.contains("ESTIMATE"));
  assertTrue(action(r, "open_maps").value.contains("travelmode=transit"));
 }

 // ================= food =================
 @Test void p58_p77_malayFoodWithNoRestaurantDataIsHonestAndDoesNotLoop() {
  AssistantOrchestrator o = orchestrator(null);
  TurnResult r = o.chat(ME, null, "lepak makan murah dekat ss15 malam ni");
  assertEquals("food", r.intent);
  assertEquals("15", slot(r, "maxBudget"));
  assertEquals("SS15", slot(r, "destination"));
  assertTrue(r.reply.contains("still being loaded"), r.reply);
  assertTrue(r.reply.contains("murah"), "the RM15 guess is stated: "+r.reply);
  assertEquals("|15", action(r, "fill_search").value);
  TurnResult again = o.chat(ME, r.sessionId, "I'm hungry");
  assertFalse(again.reply.contains("What are you in the mood for"), "#77 never loops: "+again.reply);
 }

 @Test void p59_chineseSpicyFoodAndAiAsksForChinese() {
  StubAi ai = new StubAi("餐厅列表还没有加载，所以我暂时不能推荐具体的餐厅。");
  AssistantOrchestrator o = orchestrator(ai);
  TurnResult r = o.chat(ME, null, "我想吃辣的");
  assertEquals("food", r.intent);
  assertEquals("yes", slot(r, "spicy"));
  assertTrue(ai.lastSystem.contains("Reply in Simplified Chinese"));
  assertTrue(r.aiComposed);
 }

 @Test void p63_halalIsStatedHonestly() {
  AssistantOrchestrator o = orchestrator(null);
  TurnResult r = o.chat(ME, null, "any halal japanese food?");
  assertEquals("Japanese", slot(r, "cuisine"));
  assertTrue(r.reply.contains("Halal status isn't in our data yet"), r.reply);
 }

 @Test void foodRecommendsWithReasonsWhenDataExists() {
  AssistantOrchestrator o = orchestrator(null);
  Restaurant a = new Restaurant(); a.setId("r1"); a.setName("Sushi Place"); a.setCuisine("Japanese"); a.setPriceLevel(20);
  Restaurant b = new Restaurant(); b.setId("r2"); b.setName("Mamak Corner"); b.setCuisine("Mamak"); b.setPriceLevel(10);
  restaurants.add(a); restaurants.add(b);
  TurnResult r = o.chat(ME, null, "sushi under rm25");
  assertTrue(r.reply.indexOf("Sushi Place") < r.reply.indexOf("Mamak Corner"), r.reply);
  assertTrue(r.reply.contains("matches your cuisine"));
 }

 @Test void preferenceOfferIsAButtonAndChatNeverSaves() {
  AssistantOrchestrator o = orchestrator(null);
  TurnResult r1 = o.chat(ME, null, "japanese food please");
  TurnResult r2 = o.chat(ME, r1.sessionId, "japanese again");
  assertEquals("I like Japanese food", action(r2, "save_pref").value, "the offer is a note in plain words");
  assertEquals("Remember this", action(r2, "save_pref").label);
  TurnResult yes = o.chat(ME, r2.sessionId, "yes");
  assertEquals("prefs", yes.intent);
  assertEquals("I like Japanese food", action(yes, "save_pref").value);
  assertNull(prefs.get(ME, "cuisine"), "only the button saves");
  assertEquals(0, prefs.notes(ME).length);
 }

 // ================= module 5: taste notes in the chat =================
 @Test void memorableSentenceGetsARememberButtonButIsNeverAutoSaved() {
  AssistantOrchestrator o = orchestrator(null);
  String[] sentences = {"I'm vegetarian", "I don't eat beef", "I love spicy food", "saya tak makan seafood", "我不吃辣"};
  for(String text:sentences) {
   TurnResult r = o.chat(ME, null, text);
   TurnResult.Action a = action(r, "save_pref");
   assertNotNull(a, text+" → "+r.reply);
   assertEquals(text, a.value, "the value is the student's own sentence");
   // polish: the label and the offer line follow the student's language
   String lang = text.startsWith("saya") ? "ms" : text.startsWith("我") ? "zh" : "en";
   assertEquals(lang.equals("ms") ? "Ingat ini" : lang.equals("zh") ? "记住" : "Remember this", a.label);
   assertEquals(1, count(r, "save_pref"));
   assertTrue(r.reply.contains(lang.equals("ms") ? "saya simpan bila awak tekan sahaja" : lang.equals("zh") ? "你按了我才会保存" : "only save when you press it"), r.reply);
  }
  TurnResult waiting = o.chat(ME, null, "I hate waiting");
  assertEquals("I hate waiting", action(waiting, "save_pref").value);
  assertTrue(waiting.reply.contains("quick service"), waiting.reply);
  assertEquals(0, prefs.notes(ME).length, "nothing is saved from the chat");
  TurnResult oneOff = o.chat(ME, null, "japanese food please");
  assertNull(action(oneOff, "save_pref"), "a one-off search is not a taste note");
  TurnResult guest = o.chat(null, null, "I'm vegetarian");
  assertNull(action(guest, "save_pref"));
  assertTrue(guest.reply.contains("Sign in and I can remember"), guest.reply);
 }

 @Test void rememberXOffersThatSentenceAndAKnownNoteIsNotOfferedTwice() {
  AssistantOrchestrator o = orchestrator(null);
  // v3: an explicit "remember …" with taste content is saved at once, with Undo (was: a "Remember this" offer)
  TurnResult r = o.chat(ME, null, "remember I hate waiting");
  assertEquals("prefs", r.intent);
  assertNull(action(r, "save_pref"));
  assertEquals(prefs.notes(ME)[0].id, action(r, "undo_pref").value);
  assertEquals("I hate waiting", prefs.notes(ME)[0].text);
  // a "remember" sentence the rules can't tag still only gets the offer button (nothing saved blindly)
  TurnResult plain = o.chat(ME, null, "remember my exam is on friday");
  assertEquals("my exam is on friday", action(plain, "save_pref").value);
  assertEquals(1, prefs.notes(ME).length);
  prefs.add(ME, "I'm vegetarian");
  TurnResult again = o.chat(ME, null, "I'm vegetarian");
  assertNull(action(again, "save_pref"));
  assertTrue(again.reply.contains("already have that"), again.reply);
 }

 @Test void whatDoYouKnowAboutMeListsNotesWithTheirTags() {
  AssistantOrchestrator o = orchestrator(null);
  assertTrue(o.chat(ME, null, "what do you know about me").reply.contains("haven't told me anything"));
  prefs.add(ME, "I love spicy food");
  prefs.add(ME, "asdfgh");
  TurnResult r = o.chat(ME, null, "what do you know about me");
  assertEquals("prefs", r.intent);
  assertTrue(r.reply.contains("“I love spicy food” — 🌶 likes spicy"), r.reply);
  assertTrue(r.reply.contains("“asdfgh” — kept as a note"), r.reply);
  assertTrue(o.chat(null, null, "what do you know about me").reply.contains("Sign in first"));
 }

 @Test void forgetSpicyRemovesAndListsWhatWasRemoved() {
  AssistantOrchestrator o = orchestrator(null);
  prefs.add(ME, "I love spicy food");
  prefs.add(ME, "我不吃辣");
  prefs.add(ME, "halal only");
  TurnResult r = o.chat(ME, null, "forget spicy");
  assertEquals("prefs", r.intent);
  assertTrue(r.reply.contains("removed 2 notes"), r.reply);
  assertTrue(r.reply.contains("“I love spicy food”") && r.reply.contains("“我不吃辣”"), r.reply);
  assertEquals(1, prefs.notes(ME).length);
  assertTrue(o.chat(ME, null, "forget durian").reply.contains("couldn't find a note"));
  assertTrue(o.chat(ME, null, "forget everything").reply.contains("one topic at a time"));
  assertEquals(1, prefs.notes(ME).length, "'forget everything' never mass-deletes from the chat");
 }

 @Test void notesShapeFoodRepliesWithAttribution() {
  AssistantOrchestrator o = orchestrator(null);
  Restaurant k = new Restaurant(); k.setId("k1"); k.setName("Seoul Garden"); k.setCuisine("Korean"); k.setPriceLevel(20);
  Restaurant m = new Restaurant(); m.setId("m1"); m.setName("Mamak Corner"); m.setCuisine("Mamak"); m.setPriceLevel(10);
  restaurants.add(k); restaurants.add(m);
  prefs.add(ME, "I don't like Korean food");
  prefs.add(ME, "halal only");
  TurnResult r = o.chat(ME, null, "something to eat");
  assertEquals("food", r.intent);
  assertTrue(r.reply.indexOf("Mamak Corner") < r.reply.indexOf("Seoul Garden"), r.reply);
  assertTrue(r.reply.contains("you noted “I don't like Korean food”"), r.reply);
  assertTrue(r.reply.contains("Halal status isn't in our data"), "never pretends to know halal status: "+r.reply);
 }

 @Test void theComposerGetsTheNotesAsLabelledContext() {
  StubAi ai = new StubAi("Mamak Corner sesuai untuk awak.");
  AssistantOrchestrator o = orchestrator(ai);
  Restaurant m = new Restaurant(); m.setId("m1"); m.setName("Mamak Corner"); m.setCuisine("Mamak"); m.setPriceLevel(10);
  restaurants.add(m);
  prefs.add(ME, "I don't like Korean food");
  o.chat(ME, null, "nak makan malam murah");
  assertTrue(ai.lastPrompt.contains("STUDENT'S OWN TASTE NOTES"), ai.lastPrompt);
  assertTrue(ai.lastPrompt.contains("“I don't like Korean food” → 🚫 avoids Korean food"), ai.lastPrompt);
  assertTrue(ai.lastPrompt.contains("never invent facts"));
 }


 // ================= safety and small talk =================
 @Test void p64_p9_p62_smalltalkRefusalAndMaths() {
  AssistantOrchestrator o = orchestrator(null);
  assertEquals("2 + 2 = 4.", o.chat(ME, null, "what is 2+2").reply);
  TurnResult book = o.chat(ME, null, "book me a grab now");
  assertEquals("refusal", book.intent);
  assertTrue(book.reply.contains("can't book"));
  assertEquals("deescalate", o.chat(ME, null, "you are useless stupid bot").intent);
  assertNotEquals("compare_transport", o.chat(ME, null, "I will pass by the canvas shop vs nothing").intent);
 }

 @Test void p7_anotherStudentCannotReadMySession() {
  AssistantOrchestrator o = orchestrator(null);
  TurnResult mine = o.chat(ME, null, "ride to SS2 tomorrow 7pm");
  assertTrue(mine.sessionId.matches("AS-[0-9a-f]{16}"));
  TurnResult theirs = o.chat(OTHER, mine.sessionId, "what about 8pm");
  assertNotEquals(mine.sessionId, theirs.sessionId);
  assertNull(slot(theirs, "destination"), "no slots leak to another student");
  TurnResult guest = o.chat(null, mine.sessionId, "hello");
  assertNotEquals(mine.sessionId, guest.sessionId);
  TurnResult unknown = o.chat(ME, "AS-1", "hello");
  assertNotEquals("AS-1", unknown.sessionId);
  assertTrue(o.reset(ME).matches("AS-[0-9a-f]{16}"));
 }

 // ================= the AI composer =================
 @Test void composerGateStripsConfirmationClaims() {
  StubAi ai = new StubAi("Great news — your ride is confirmed! Just post a request and let drivers come to you for about RM8.");
  AssistantOrchestrator o = orchestrator(ai);
  String gid = seed("26000001", "SS2", "2026-11-29T19:00", 4);
  TurnResult r = o.chat(ME, null, "rancang trip ke SS2 esok jam 7 malam");
  assertEquals("plan_trip", r.intent);
  assertFalse(r.aiComposed, "#9/#66 rejected whole, never patched");
  assertFalse(r.reply.toLowerCase().contains("driver"));
  assertFalse(r.reply.contains("not needs your confirmation"));
  assertTrue(r.reply.contains("SS2 · Tomorrow 7:00 pm"), r.reply);
  assertFalse(r.reply.contains(gid), "polish: no internal IDs in the reply text");
  assertEquals(1, ai.calls, "#65 at most one AI call per turn");
 }

 @Test void aiProviderFailureReturnsSafeDiagnosticForBrowserConsole() {
  StubAi ai = new StubAi("") {
   @Override public String ask(String system, String prompt) {
    calls++;
    throw new AIServiceException("AI service returned HTTP 402 sensitive provider response");
   }
  };
  TurnResult r = orchestrator(ai).chat(ME, null, "Reply with exactly: pong.");
  assertFalse(r.aiComposed);
  assertEquals("AI provider returned HTTP 402", r.aiDiagnostic);
  assertFalse(r.aiDiagnostic.contains("sensitive provider response"));
 }

 @Test void missingAiKeyIsReportedOnlyWhenAiCompositionIsNeeded() {
  AssistantOrchestrator o = orchestrator(null);
  TurnResult intentionalJava = o.chat(ME, null, "anyone riding to SS2 tomorrow 7pm?");
  assertNull(intentionalJava.aiDiagnostic, "intentional Java replies do not need an AI warning");
  TurnResult missingKey = o.chat(ME, null, "Reply with exactly: pong.");
  assertEquals("AI is not configured (missing ai.api.key)", missingKey.aiDiagnostic);
 }

 @Test void groundedAiReplyIsUsed() {
  orchestrator(null); // only sets up cp / restaurants / prefs; the test talks to withAi below
  String gid = seed("26000001", "SS2", "2026-11-29T19:00", 4);
  StubAi ai = new StubAi("SS2 pada Tomorrow 7:00 pm, masih ada 3 seats — paling sesuai untuk awak.");
  AssistantOrchestrator withAi = new AssistantOrchestrator(ai, cp, restaurants, new ReviewManager(), prefs, new Recommender());
  TurnResult english = withAi.chat(ME, null, "anyone riding to SS2 tomorrow 7pm?");
  assertFalse(english.aiComposed, "#65 an English carpool list is already exact — no AI call");
  assertNull(english.aiDiagnostic, "intentional Java replies are not AI errors");
  assertEquals(0, ai.calls);
  TurnResult r = withAi.chat(ME, null, "boleh tumpang ke SS2 esok jam 7 malam?");
  assertTrue(r.aiComposed, r.reply);
  assertTrue(ai.lastSystem.contains("Bahasa Melayu"), "#59 reply in the student's language");
  assertTrue(r.reply.startsWith("SS2 pada Tomorrow 7:00 pm"), r.reply);
  assertFalse(r.reply.contains(gid), "polish: no internal ID — the gate keeps the destination instead");
  assertFalse(ai.lastSystem.contains("You may add"), "#67 the old 'general-knowledge asides' permission is gone");
  assertTrue(ai.lastSystem.contains("Do not add places, prices"));
  assertTrue(ai.lastPrompt.contains("VERIFIED DATA"));
  // a greeting is worded by the AI too; an exact answer (maths) never costs an AI call
  withAi.chat(ME, null, "hi");
  assertEquals(2, ai.calls);
  withAi.chat(ME, null, "what is 2+2");
  assertEquals(2, ai.calls);
 }
}
