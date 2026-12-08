package com.foodnotfound.service;

import com.foodnotfound.model.CarpoolGroup;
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
 * Bugs found in the 29 Nov browser end-to-end test (real backend + real frontend), pinned here so they stay fixed.
 * AI disabled (empty key); "now" frozen at Sat 28 Nov 2026, 12:00 Malaysia time.
 */
class E2eRegressionTest {
 @TempDir Path tempDir;
 static final ZoneId KL = ZoneId.of("Asia/Kuala_Lumpur");
 static final String ME = "26000002", OTHER = "26000009";
 private CarpoolManager cp;

 @BeforeEach void freeze() { TimeUtil.useClock(Clock.fixed(LocalDateTime.of(2026, 11, 28, 12, 0).atZone(KL).toInstant(), KL)); }
 @AfterEach void unfreeze() { TimeUtil.resetClock(); }

 private AssistantOrchestrator orchestrator() {
  cp = new CarpoolManager(30, tempDir.toString()); cp.load();
  PreferenceManager prefs = new PreferenceManager(tempDir.toString()); prefs.load();
  return new AssistantOrchestrator(new AIHelper("http://x", "m", ""), cp, new RestaurantManager(new com.foodnotfound.model.Restaurant[0]), new ReviewManager(), prefs, new Recommender());
 }
 private void seed(String userId, String dest, String when) {
  CarpoolRequest r = new CarpoolRequest();
  r.setUserId(userId); r.setDestinationArea(dest); r.setDepartureDateTime(when); r.setPreferredGroupSize(4);
  CarpoolGroup g = cp.createGroup(r, true);
  assertNotNull(g);
 }
 private static String slot(TurnResult r, String key) { for(String[] kv:r.slots) if(kv[0].equals(key)) return kv[1]; return null; }

 @Test void malayPartOfDayWithBareHourIsReadAsAfternoon() { // "esok petang 5" lost the hour
  AssistantOrchestrator o = orchestrator();
  TurnResult r = o.chat(ME, null, "nak tumpang pergi bangsar esok petang 5");
  assertEquals("Bangsar", slot(r, "destination"));
  assertEquals("17:00", slot(r, "time"), r.reply);
  TurnResult r2 = o.chat(ME, null, "nak pergi ss2 esok 8 malam");
  assertEquals("20:00", slot(r2, "time"), r2.reply);
 }

 @Test void whatTimeIsItIsAnsweredAndTheTripQuestionStaysOpen() { // was an endless "What time do you want to leave?" loop
  AssistantOrchestrator o = orchestrator();
  TurnResult r1 = o.chat(ME, null, "carpool to SS2 tomorrow");
  assertTrue(r1.reply.toLowerCase().contains("what time"), r1.reply);
  TurnResult r2 = o.chat(ME, r1.sessionId, "what time is it");
  assertEquals("clock", r2.intent);
  assertTrue(r2.reply.contains("Malaysia time"), r2.reply);
  assertTrue(r2.reply.contains("Sat 28 Nov"), r2.reply);
  TurnResult r3 = o.chat(ME, r1.sessionId, "8pm");
  assertEquals("carpool", r3.intent, r3.reply);
  assertEquals("20:00", slot(r3, "time"));
  assertEquals("SS2", slot(r3, "destination"));
 }

 @Test void theSecondOneWhenOnlyOneWasListedSaysSo() {
  AssistantOrchestrator o = orchestrator();
  seed(OTHER, "Mid Valley", "2026-11-28T21:30");
  TurnResult r1 = o.chat(ME, null, "anyone going midvalley tonight 9pm?");
  assertTrue(r1.reply.contains("Mid Valley · Tonight 9:30 pm") && !r1.reply.contains("GR-1"), r1.reply);
  TurnResult r2 = o.chat(ME, r1.sessionId, "ok whatever, the second one");
  assertEquals("join", r2.intent);
  assertTrue(r2.reply.contains("I only listed 1 ride"), r2.reply);
 }

 @Test void aCorrectionIsLabelledChangedNotAssumed() {
  AssistantOrchestrator o = orchestrator();
  TurnResult r1 = o.chat(ME, null, "anyone riding to SS2 tomorrow 7pm?");
  TurnResult r2 = o.chat(ME, r1.sessionId, "actually make it bangsar");
  assertTrue(r2.reply.contains("(Changed: destination: SS2 → Bangsar)"), r2.reply);
  assertFalse(r2.reply.contains("Assumed: changed"), r2.reply);
 }
}
