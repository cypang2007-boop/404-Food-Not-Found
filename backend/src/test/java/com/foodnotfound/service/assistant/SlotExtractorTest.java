package com.foodnotfound.service.assistant;

import com.foodnotfound.util.TimeUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.*;

/** The picky-user sentences from 28 Nov, word for word. "Now" is frozen at Sat 28 Nov 2026, 12:00 Malaysia time. */
class SlotExtractorTest {
 static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 28, 12, 0);

 @BeforeEach void freeze() { TimeUtil.useClock(Clock.fixed(NOW.atZone(ZoneId.of("Asia/Kuala_Lumpur")).toInstant(), ZoneId.of("Asia/Kuala_Lumpur"))); }
 @AfterEach void unfreeze() { TimeUtil.resetClock(); }

 private SlotExtractor.Extraction x(String text) { return SlotExtractor.extract(text, NOW, new Slots(), null); }

 @Test void p8_ridingIsNeverAPickup() {
  SlotExtractor.Extraction e = x("anyone riding to SS2 tomorrow 7pm?");
  assertNull(e.pickup);
  assertEquals("SS2", e.destination);
  assertEquals(LocalDate.of(2026, 11, 29), e.when.date);
  assertEquals(19, e.when.hour);
  assertNull(e.when.timeNote, "7pm is explicit, nothing to assume");
 }

 @Test void p8_p57_fromKk8ToSs2WithFlexAndNoBudget() {
  SlotExtractor.Extraction e = x("from KK8 to SS2 next friday 7pm, can leave 15 minutes later");
  assertEquals("KK8", e.pickup);
  assertEquals("SS2", e.destination);
  assertEquals(15, e.flexAfter);
  assertNull(e.flexBefore);
  assertNull(e.maxBudget, "KK8 must never become RM8");
  assertEquals(LocalDate.of(2026, 12, 4), e.when.date);
  assertEquals(19, e.when.hour);
  assertNotNull(e.when.dateNote, "'next friday' reading is stated");
 }

 @Test void p8_explicitPickupPhrases() {
  assertEquals("Main Gate", x("pick up at main gate, going to bangsar 8pm").pickup);
  assertEquals("SS15", x("from SS15 to SS2 at 8pm").pickup);
  assertEquals("SS2", x("from SS15 to SS2 at 8pm").destination);
  assertNull(x("anyone going to SS2 from 7pm").pickup);
  assertNull(x("heading to bangsar tonight").pickup);
 }

 @Test void p54_multiWordAreas() {
  assertEquals("Mid Valley", x("plan my trip to mid valley friday 7pm").destination);
  assertEquals("Bangsar South", x("ride to bangsar south at 8").destination);
  SlotExtractor.Extraction free = x("carpool to sunway pyramid tomorrow 8pm");
  assertEquals("Sunway Pyramid", free.destination);
  assertTrue(free.destinationFree);
 }

 @Test void p55_backBy10AfterA7pmDepartureIs22() {
  SlotExtractor.Extraction e = x("plan my trip to mid valley friday 7pm, need to be back by 10");
  assertEquals("22:00", e.when.returnBy);
  assertEquals(19, e.when.hour, "the return time never becomes the departure");
  assertTrue(e.when.returnNote.contains("10:00 pm"));
 }

 @Test void p55_backBy10UsesTheSessionDeparture() {
  Slots known = new Slots(); known.put("time", "19:00");
  SlotExtractor.Extraction e = SlotExtractor.extract("back by 10", NOW, known, null);
  assertEquals("22:00", e.when.returnBy);
  Slots morning = new Slots(); morning.put("time", "08:00");
  assertEquals("10:00", SlotExtractor.extract("back by 10", NOW, morning, null).when.returnBy);
  assertEquals("10:00", x("back by 10am").when.returnBy);
 }

 @Test void p56_at7IsEveningWithAStatedAssumption() {
  SlotExtractor.Extraction e = x("ride to ss2 at 7");
  assertEquals("SS2", e.destination);
  assertEquals(19, e.when.hour);
  assertEquals("7:00 pm — say 7am if you meant morning", e.when.timeNote);
  assertEquals(7, x("breakfast at 7 pagi ke SS2").when.hour, "morning words keep am");
  assertEquals(7, x("ss2 at 7am").when.hour);
  assertEquals(19, x("ss2 at 19:00").when.hour);
  assertEquals(19, x("ss2 1900hrs").when.hour);
 }

 @Test void p57_budgetOnlyWithBudgetWords() {
  assertNull(x("KK8 to SS2 tonight").maxBudget);
  assertNull(x("section 14 at 8pm").maxBudget);
  assertEquals(20, x("japanese under rm20").maxBudget);
  assertEquals(25, x("budget 25 please").maxBudget);
  assertEquals(15, x("something below 15 ringgit").maxBudget);
  assertNull(x("can leave within 15 minutes").maxBudget, "minutes are not money");
 }

 @Test void p58_malayFoodSentence() {
  SlotExtractor.Extraction e = x("lepak makan murah dekat ss15 malam ni");
  assertEquals("SS15", e.destination);
  assertEquals(SlotExtractor.CHEAP_BUDGET, e.maxBudget);
  assertEquals(LocalDate.of(2026, 11, 28), e.when.date);
  assertEquals("evening", e.when.partOfDay);
  assertTrue(String.join(" ", e.notes()).contains("murah"), "the cheap → RM15 guess is stated");
  assertTrue(x("nak makan pedas esok").spicy);
  assertEquals(LocalDate.of(2026, 11, 29), x("nak makan pedas esok").when.date);
 }

 @Test void p59_chineseSentences() {
  SlotExtractor.Extraction e = x("我想吃辣的");
  assertTrue(e.spicy);
  SlotExtractor.Extraction t = x("明天晚上7点拼车去SS2");
  assertEquals("SS2", t.destination);
  assertEquals(LocalDate.of(2026, 11, 29), t.when.date);
  assertEquals(19, t.when.hour);
  assertEquals(SlotExtractor.CHEAP_BUDGET, x("便宜的日本菜").maxBudget);
  assertEquals("Japanese", x("便宜的日本菜").cuisine);
 }

 @Test void p60_threeWeeksIsTooFar() {
  SlotExtractor.Extraction e = x("carpool to SS2 in 3 weeks");
  assertTrue(e.when.tooFar);
  assertNull(e.when.date);
  assertTrue(x("carpool to SS2 next month").when.tooFar);
  assertTrue(x("ride to ss2 on 30 dec").when.tooFar);
  assertFalse(x("ride to ss2 in 3 days").when.tooFar);
  assertEquals(LocalDate.of(2026, 12, 1), x("ride to ss2 in 3 days 8pm").when.date);
 }

 @Test void p52_correctionsTarget() {
  assertEquals("Bangsar", x("actually make it bangsar").destination);
  assertEquals("Bangsar", x("change to bangsar").destination);
  assertEquals("SS2", x("not bangsar, SS2").destination);
  assertEquals("Mid Valley", x("mid valley instead").destination);
  SlotExtractor.Extraction k = x("change to korean");
  assertNull(k.destination, "a cuisine is not a destination");
  assertEquals("Korean", k.cuisine);
  assertEquals(20, x("what about 8pm").when.hour);
  assertNull(x("what about 8pm").destination);
 }

 @Test void p63_cuisinesAndDietary() {
  assertEquals("Mamak", x("mamak tonight?").cuisine);
  assertEquals("Malay", x("nasi lemak near ss2").cuisine);
  assertEquals("Indian", x("banana leaf lunch").cuisine);
  assertEquals("Chinese", x("dim sum tomorrow").cuisine);
  assertEquals("Middle Eastern", x("arab food").cuisine);
  assertEquals("Halal", x("halal japanese food").dietary);
  assertEquals("No pork", x("no pork please").dietary);
 }

 @Test void groupSizes() {
  assertEquals(3, x("3 of us").groupSize);
  assertEquals(4, x("me and 3 friends to SS2").groupSize);
  assertEquals(3, x("kami bertiga").groupSize);
  assertNull(x("20 of us").groupSize);
 }

 @Test void bareNumberAnswersTheTimeQuestion() {
  SlotExtractor.Extraction e = SlotExtractor.extract("8", NOW, new Slots(), "time");
  assertEquals(20, e.when.hour);
  assertEquals("Sunway", SlotExtractor.extract("sunway", NOW, new Slots(), "destination").destination);
 }
}
