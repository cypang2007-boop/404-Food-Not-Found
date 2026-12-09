package com.foodnotfound.service.assistant;

import com.foodnotfound.service.AIHelper;
import com.foodnotfound.service.CarpoolManager;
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

/** #78 interpret-carpool: AI proposals are gap-fillers, rules win, Java validates every field. */
class CarpoolInterpreterTest {
 @TempDir Path dir;
 static final ZoneId KL = ZoneId.of("Asia/Kuala_Lumpur");
 @BeforeEach void freeze() { TimeUtil.useClock(Clock.fixed(LocalDateTime.of(2026, 11, 28, 12, 0).atZone(KL).toInstant(), KL)); }
 @AfterEach void unfreeze() { TimeUtil.resetClock(); }

 private CarpoolInterpreter with(String aiJson) {
  AIHelper ai = aiJson==null ? new AIHelper("http://x", "m", "") : new AIHelper("http://x", "m", "k") {
   @Override public String ask(String system, String prompt) { return aiJson; }
  };
  return new CarpoolInterpreter(ai, new CarpoolManager(30, dir.toString()));
 }

 @Test void rulesOnlyReadEverything() {
  CarpoolInterpreter.Result r = with(null).interpret("ride to ss2 at 7, back by 10, 3 of us");
  assertTrue(r.ok());
  assertEquals("SS2", r.destinationArea());
  assertEquals("2026-11-28T19:00", r.departureDateTime());
  assertEquals("22:00", r.returnBy());
  assertEquals(3, r.preferredGroupSize());
  assertNull(r.pickupPoint());
  assertTrue(String.join(" | ", r.assumptions()).contains("say 7am if you meant morning"), String.join(" | ", r.assumptions()));
  assertEquals("rules", r.source());
 }

 @Test void rulesWinOverTheAiAndAiInventionsAreDropped() {
  // the AI reads "at 7" as 07:00, invents Bangsar and a "Riding" pickup — Java keeps its own readings
  CarpoolInterpreter.Result r = with("{\"destinationArea\":\"Bangsar\",\"departureDateTime\":\"2026-11-29T07:00\",\"pickupPoint\":\"Riding\",\"preferredGroupSize\":4}")
   .interpret("anyone riding to SS2 at 7");
  assertEquals("SS2", r.destinationArea());
  assertEquals("2026-11-28T19:00", r.departureDateTime());
  assertNull(r.pickupPoint());
  assertEquals(4, r.preferredGroupSize(), "a gap the rules left is filled by the AI");
  assertEquals("ai+rules", r.source());
 }

 @Test void aiDestinationMustBeInTheText() {
  CarpoolInterpreter.Result r = with("{\"destinationArea\":\"Sunway Pyramid\",\"departureDateTime\":\"2026-11-29T19:00\"}").interpret("somewhere fun tomorrow 7pm");
  assertNull(r.destinationArea());
  assertEquals("2026-11-29T19:00", r.departureDateTime());
 }

 @Test void tooFarAndPastAreExplained() {
  CarpoolInterpreter.Result far = with(null).interpret("carpool to SS2 in 3 weeks");
  assertNull(far.departureDateTime());
  assertTrue(String.join(" ", far.assumptions()).contains("14 days"));
  CarpoolInterpreter.Result none = with(null).interpret("hello there");
  assertFalse(none.ok());
  assertTrue(none.manualFallback());
  assertThrows(IllegalArgumentException.class, () -> with(null).interpret(" "));
 }
}
