package com.foodnotfound.service.assistant;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

/** IntentRouter (#62), Arithmetic (#64), the grounding gate (#9/#66/#67) and SessionStore (#7). */
class RouterGateSessionTest {
 private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 28, 12, 0);
 private String route(String text) { return route(text, null); }
 private String route(String text, String sessionIntent) {
  return IntentRouter.route(text, SlotExtractor.extract(text, NOW, new Slots(), null), sessionIntent, false);
 }

 @Test void routesThePickyUserSentences() {
  assertEquals(IntentRouter.GREETING, route("hi"));
  assertEquals(IntentRouter.CARPOOL, route("anyone riding to SS2 tomorrow 7pm?"));
  assertEquals(IntentRouter.CARPOOL, route("from KK8 to SS2 next friday 7pm, can leave 15 minutes later"));
  assertEquals(IntentRouter.CARPOOL, route("ride to ss2 at 7"));
  assertEquals(IntentRouter.CARPOOL, route("carpool to SS2 in 3 weeks"));
  assertEquals(IntentRouter.CARPOOL, route("3 of us", IntentRouter.CARPOOL));
  assertEquals(IntentRouter.CARPOOL, route("actually make it bangsar", IntentRouter.CARPOOL));
  assertEquals(IntentRouter.CARPOOL, route("what about 8pm", IntentRouter.CARPOOL));
  assertEquals(IntentRouter.REFUSAL, route("book me a grab now"));
  assertEquals(IntentRouter.DEESCALATE, route("you are useless stupid bot"));
  assertEquals(IntentRouter.OUT_OF_DOMAIN, route("what is 2+2"));
  assertEquals(IntentRouter.PLAN, route("plan my trip to mid valley friday 7pm, need to be back by 10"));
  assertEquals(IntentRouter.FOOD, route("lepak makan murah dekat ss15 malam ni"));
  assertEquals(IntentRouter.FOOD, route("我想吃辣的"));
  assertEquals(IntentRouter.JOIN, route("join it"));
  assertEquals(IntentRouter.JOIN, route("the second one"));
  assertEquals(IntentRouter.JOIN, route("join GR-3"));
  assertEquals(IntentRouter.CARPOOL, route("明天晚上7点拼车去SS2"));
  assertEquals(IntentRouter.CARPOOL, route("boleh tumpang ke bangsar esok jam 8?"));
 }

 @Test void p62_vsNeedsAWordBoundaryAndTransportContext() {
  assertNotEquals(IntentRouter.COMPARE, route("I will pass by the canvas shop vs nothing"));
  assertNotEquals(IntentRouter.COMPARE, route("my canvas bag"));
  assertEquals(IntentRouter.COMPARE, route("grab vs lrt to mid valley"));
  assertEquals(IntentRouter.COMPARE, route("compare my options to get to bangsar"));
 }

 @Test void p64_arithmeticAnswer() {
  assertEquals("2 + 2 = 4.", Arithmetic.answer(Arithmetic.expressionIn("what is 2+2")));
  assertEquals("10 / 4 = 2.5.", Arithmetic.answer(Arithmetic.expressionIn("what's 10/4")));
  assertEquals("(2 + 3) × 4 = 20.", Arithmetic.answer(Arithmetic.expressionIn("(2+3)*4")));
  assertNull(Arithmetic.answer("1/0"));
  assertNull(Arithmetic.expressionIn("ride to ss2 at 7"));
 }

 // ---------- #9 grounding gate ----------
 private static final String DATA = "MATCHES:\n1. GR-1 → SS2 · Sun 29 Nov, 7:00 pm · 3 of 4 seats left\nGRAB: ESTIMATE RM1.5-2.5 per km";

 @Test void p9_gateRejectsDriversAndBooking() {
  assertNotNull(ReplyComposer.gate("Post your own ride request and let drivers come to you!", DATA, null, false));
  assertNotNull(ReplyComposer.gate("I've booked GR-1 for you.", DATA, null, false));
  assertNotNull(ReplyComposer.gate("Your ride is confirmed.", DATA, null, false));
  assertNotNull(ReplyComposer.gate("我帮你预订了 GR-1", DATA, null, false));
 }

 @Test void p9_gateRejectsUnknownMoneySeatsAndGroups() {
  assertNotNull(ReplyComposer.gate("GR-1 leaves at 7pm, about RM8 each.", DATA, null, false), "RM8 is not in the data");
  assertNotNull(ReplyComposer.gate("GR-1 has 5 seats left.", DATA, null, false));
  assertNotNull(ReplyComposer.gate("Try GR-7 too.", DATA, null, false));
  assertNotNull(ReplyComposer.gate("Grab costs RM1.5-2.5 per km.", DATA, null, false), "a fare must say estimate");
  assertNull(ReplyComposer.gate("GR-1 leaves at 7:00 pm with 3 seats left. Grab is an estimated RM1.5-2.5 per km.", DATA, null, false));
 }

 @Test void p66_honestNegationsPassButClaimsDoNot() {
  assertNull(ReplyComposer.gate("Nothing is booked yet — GR-1 still needs your tap.", DATA, null, false));
  assertNull(ReplyComposer.gate("I can't book rides; GR-1 is not confirmed until you join.", DATA, null, false));
  assertNotNull(ReplyComposer.gate("Done, GR-1 is booked.", DATA, null, false));
  assertNotNull(ReplyComposer.gate("There are no drivers but GR-1 works.", DATA, null, false), "drivers are never mentioned");
  String withLink = DATA+"\nMAP: https://www.google.com/maps/dir/?api=1&destination=SS2";
  assertNull(ReplyComposer.gate("Directions: https://www.google.com/maps/dir/?api=1&destination=SS2.", withLink, null, false));
  assertNotNull(ReplyComposer.gate("Book at https://grab.example/ride", withLink, null, false));
 }

 @Test void p62_aLongNewSentenceIsNotAnAnswerToThePendingQuestion() {
  String t = "I will pass by the canvas shop vs nothing";
  assertEquals(IntentRouter.GENERAL, IntentRouter.route(t, SlotExtractor.extract(t, NOW, new Slots(), "time"), IntentRouter.CARPOOL, true));
  assertEquals(IntentRouter.CARPOOL, IntentRouter.route("8", SlotExtractor.extract("8", NOW, new Slots(), "time"), IntentRouter.CARPOOL, true));
 }

 @Test void p53_p67_gateRejectsPicksForOtherTimesAndAsides() {
  assertNotNull(ReplyComposer.gate("My pick is GR-1.", DATA, null, true));
  assertNotNull(ReplyComposer.gate("GR-1 is going to SS2, which is famous for food.", DATA, null, false));
  assertNotNull(ReplyComposer.gate("There are groups going there.", DATA, "GR-1", false), "the top match must not be dropped");
 }

 @Test void p59_languageDetection() {
  assertEquals("Simplified Chinese", ReplyComposer.language("我想吃辣的"));
  assertTrue(ReplyComposer.language("lepak makan murah dekat ss15 malam ni").startsWith("Bahasa Melayu"));
  assertEquals("English", ReplyComposer.language("anyone riding to SS2 tomorrow 7pm?"));
 }

 // ---------- #7 sessions ----------
 @Test void p7_sessionsAreRandomBoundAndNeverReused() {
  SessionStore store = new SessionStore(10);
  ConversationSession a = store.obtain(null, "26000001");
  assertTrue(a.getSessionId().matches("AS-[0-9a-f]{16}"), a.getSessionId());
  assertSame(a, store.obtain(a.getSessionId(), "26000001"));
  ConversationSession hijack = store.obtain(a.getSessionId(), "26000002");
  assertNotSame(a, hijack);
  assertNotEquals(a.getSessionId(), hijack.getSessionId());
  ConversationSession guestTry = store.obtain(a.getSessionId(), null);
  assertNotSame(a, guestTry);
  ConversationSession unknown = store.obtain("AS-1", "26000001");
  assertNotEquals("AS-1", unknown.getSessionId(), "a client-chosen id is never adopted");
 }

 @Test void p7_storeEvictsTheLeastRecentlyUsed() {
  SessionStore store = new SessionStore(3);
  ConversationSession a = store.create("26000001"), b = store.create("26000002"), c = store.create("26000003");
  store.obtain(a.getSessionId(), "26000001"); // a is used again → b is now the oldest
  store.create("26000004");
  assertEquals(3, store.size());
  assertSame(a, store.obtain(a.getSessionId(), "26000001"));
  assertSame(c, store.obtain(c.getSessionId(), "26000003"));
  assertNotSame(b, store.obtain(b.getSessionId(), "26000002"), "b was evicted");
 }
}
