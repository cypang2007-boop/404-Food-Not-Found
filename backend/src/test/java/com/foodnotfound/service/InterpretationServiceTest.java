package com.foodnotfound.service;
import org.junit.jupiter.api.Test;
import java.time.LocalDateTime;
import static org.junit.jupiter.api.Assertions.*;

/** M1/M3/M4/M6 AI-gate tests (stubbed ask) + M5 rule-based extraction tests. */
class InterpretationServiceTest {
 private static final String FUTURE = LocalDateTime.now().plusDays(2).withHour(19).withMinute(0).withNano(0).toString();

 private InterpretationService serviceReturning(String raw) {
  return new InterpretationService(new AIHelper("http://localhost/x", "m", "test-key")) {
   @Override public String ask(String prompt) { return raw; }
  };
 }
 private InterpretationService disabled() { return new InterpretationService(new AIHelper("http://localhost/x", "m", "")); }

 // === Module 1: Food Discovery ===
 @Test void foodSearchValidExtraction() {
  InterpretationService.FoodDiscoveryResult r = serviceReturning(
   "{\"cuisine\":\"Japanese\",\"maxBudget\":25,\"minRating\":4.0,\"timeOfDay\":\"dinner\",\"clarificationQuestion\":null}")
   .interpretFoodSearch("japanese dinner under rm25");
  assertTrue(r.ok());
  assertEquals("Japanese", r.intent().cuisine());
  assertEquals(25.0, r.intent().maxBudget());
  assertEquals("dinner", r.intent().timeOfDay());
 }
 @Test void foodSearchAsksClarificationWhenEssentialMissing() {
  InterpretationService.FoodDiscoveryResult r = serviceReturning(
   "{\"cuisine\":\"spicy\",\"maxBudget\":null,\"clarificationQuestion\":\"What is your maximum budget: RM15, RM20, or flexible?\"}")
   .interpretFoodSearch("something spicy but not too expensive");
  assertFalse(r.ok());
  assertEquals("What is your maximum budget: RM15, RM20, or flexible?", r.clarificationQuestion());
 }
 @Test void foodSearchRejectsOutOfRangeBudget() {
  InterpretationService.FoodDiscoveryResult r = serviceReturning(
   "{\"cuisine\":\"x\",\"maxBudget\":9999}")
   .interpretFoodSearch("cheap food");
  assertFalse(r.ok()); assertTrue(r.manualFallback());
 }
 @Test void foodSearchDisabledFallsBack() {
  InterpretationService.FoodDiscoveryResult r = disabled().interpretFoodSearch("japanese food");
  assertFalse(r.ok()); assertTrue(r.manualFallback());
 }

 // === Module 3: Review Intelligence ===
 @Test void reviewSummaryCountsOnlyWrittenComments() {
  InterpretationService.ReviewSummaryResult r = serviceReturning(
   "{\"aspects\":[{\"aspect\":\"taste\",\"finding\":\"Tasted amazing\",\"sentiment\":\"positive\"},{\"aspect\":\"waiting time\",\"finding\":\"Long waiting time\",\"sentiment\":\"negative\"}]}")
   .summariseReviews("Rest A", new String[][]{{"u1","Tasted amazing"},{"u2","Long waiting time, quite expensive"}});
  assertTrue(r.ok());
  assertEquals(2, r.writtenReviewsAnalysed()); // Java counts, not AI
  assertEquals(2, r.aspects().length);
  assertEquals("negative", r.aspects()[1].sentiment()); // negatives must survive
 }
 @Test void reviewSummaryNoWrittenReviewsIsHonest() {
  InterpretationService.ReviewSummaryResult r = serviceReturning("unused")
   .summariseReviews("Rest A", new String[0][]);
  assertTrue(r.ok());
  assertEquals(0, r.writtenReviewsAnalysed());
  assertTrue(r.message().contains("not counted"));
 }
 @Test void reviewSummaryRejectsRunawayText() {
  InterpretationService.ReviewSummaryResult r = serviceReturning(
   "{\"aspects\":[{\"aspect\":\""+ "x".repeat(80) +"\",\"finding\":\"ok\",\"sentiment\":\"positive\"}]}")
   .summariseReviews("Rest A", new String[][]{{"u1","good"}});
  assertFalse(r.ok()); assertTrue(r.manualFallback());
 }
 @Test void reviewSummaryMalformedFallsBack() {
  InterpretationService.ReviewSummaryResult r = serviceReturning("no json")
   .summariseReviews("Rest A", new String[][]{{"u1","ok"}});
  assertFalse(r.ok()); assertTrue(r.manualFallback());
 }

 // === Module 4: Outing Planning ===
 @Test void outingPlanNarratesVerifiedData() {
  InterpretationService.OutingPlanResult r = serviceReturning(
   "{\"narrative\":\"Plan: head to SS2 for dinner...\",\"unresolved\":[\"confirm pickup point\"]}")
   .narrateOutingPlan("Rest A","SS2",FUTURE,new String[][]{{"SS2 (2/4)","departs "+FUTURE}},
    "https://maps","back by 9pm");
  assertTrue(r.ok());
  assertEquals(1, r.unresolvedItems().length);
  assertTrue(r.narrative().contains("SS2"));
 }
 @Test void outingPlanPutsEachWayOnItsOwnRow() {
  InterpretationService.OutingPlanResult r = serviceReturning(
   "{\"ride\":\"No ride to SS2 is open yet.\",\"transit\":\"Take the UM bus, then the train.\",\"drive\":\"\",\"unresolved\":[\"Join or start a ride\"]}")
   .narrateOutingPlan("Rest A","SS2",FUTURE,null,"https://maps",null);
  assertTrue(r.ok(), r.message());
  assertEquals("Ride: No ride to SS2 is open yet.\nBy bus or train: Take the UM bus, then the train.", r.narrative(),
   "Java builds the rows; an empty way is left out");
 }
 @Test void outingPlanRejectsTooLongNarrative() {
  InterpretationService.OutingPlanResult r = serviceReturning(
   "{\"narrative\":\""+ "x".repeat(2000) +"\",\"unresolved\":[]}")
   .narrateOutingPlan("A","SS2",FUTURE,null,"u","");
  assertFalse(r.ok()); assertTrue(r.manualFallback());
 }
 @Test void p9_outingPlanNarrativeWithDriversOrInventedFaresIsDiscarded() {
  InterpretationService.OutingPlanResult drivers = serviceReturning(
   "{\"narrative\":\"Post a request and let drivers come to you.\",\"unresolved\":[]}")
   .narrateOutingPlan("Rest A","SS2",FUTURE,null,"https://maps",null);
  assertFalse(drivers.ok()); assertTrue(drivers.manualFallback());
  InterpretationService.OutingPlanResult fare = serviceReturning(
   "{\"narrative\":\"A Grab there costs about RM12.\",\"unresolved\":[]}")
   .narrateOutingPlan("Rest A","SS2",FUTURE,null,"https://maps",null);
  assertFalse(fare.ok());
 }
 @Test void outingPlanDisabledFallsBack() {
  InterpretationService.OutingPlanResult r = disabled().narrateOutingPlan("A","SS2",FUTURE,null,"u",null);
  assertFalse(r.ok()); assertTrue(r.manualFallback());
 }

 // === Module 6: Content Moderation ===
 @Test void moderationFlagsWithCategoryReasons() {
  InterpretationService.ModerationResult r = serviceReturning(
   "{\"flagged\":true,\"reasons\":[\"spam\"]}")
   .checkContent("message","BUY CHEAP ESSAYS NOW www.spam.example");
  assertTrue(r.ok()); assertTrue(r.flagged());
  assertEquals(1, r.reasons().length);
 }
 @Test void moderationStripsUnknownCategoryReasons() {
  InterpretationService.ModerationResult r = serviceReturning(
   "{\"flagged\":true,\"reasons\":[\"made-up-category\",\"abuse\"]}")
   .checkContent("review","rude text");
  assertTrue(r.flagged());
  assertEquals(1, r.reasons().length); // only whitelisted labels survive
  assertEquals("abuse", r.reasons()[0]);
 }
 @Test void moderationUnsureDefaultsToNotFlagged() {
  InterpretationService.ModerationResult r = serviceReturning(
   "{\"flagged\":false,\"reasons\":[]}")
   .checkContent("message","normal makan plan");
  assertFalse(r.flagged());
 }
 @Test void moderationDisabledAccepts() {
  InterpretationService.ModerationResult r = disabled().checkContent("message","anything");
  assertTrue(r.ok()); assertFalse(r.flagged()); assertTrue(r.manualFallback());
 }

 // === Module 5: rule-based preference extraction ===
 @Test void preferenceExtractionFindsCuisineBudgetRating() {
  String[][] found = disabled().extractPreferenceRuleBased("japanese food under rm25 at least 4 star");
  assertEquals(3, found.length);
  assertEquals("Japanese", found[0][1]); // #63 canonical cuisine
  assertEquals(0, disabled().extractPreferenceRuleBased("asdfgh under rm25").length - 1, "unknown cuisine is not suggested");
 }
 @Test void preferenceExtractionEmptyOnNothing() {
  assertEquals(0, disabled().extractPreferenceRuleBased("i dont know what to eat").length);
  assertEquals(0, disabled().extractPreferenceRuleBased("from KK8 please").length, "#57 KK8 is not RM8");
 }
}
