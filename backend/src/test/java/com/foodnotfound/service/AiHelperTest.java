package com.foodnotfound.service;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.time.LocalDateTime;
import static org.junit.jupiter.api.Assertions.*;

/**
 * M4-9 acceptance criteria (spec §4, §5 "AI gate"):
 * valid extraction passes; malformed JSON rejected; invalid fields rejected;
 * missing key → manual fallback; AI never writes state (interpretation only).
 * The ask() network path is verified live with a real key, not here.
 */
class AiHelperTest {
 private static final String FUTURE = LocalDateTime.now().plusDays(2).withHour(19).withMinute(0).withNano(0).toString();

 private AiHelper disabledHelper() { return new AiHelper("http://localhost/x", "m", ""); }

 // --- gate helpers ---
 @Test void destinationGate() {
  assertTrue(AiHelper.destinationValid("SS2"));
  assertFalse(AiHelper.destinationValid("  "));
  assertFalse(AiHelper.destinationValid("x".repeat(81)));
 }
 @Test void departureGate() {
  assertTrue(AiHelper.departureValid(FUTURE));
  assertFalse(AiHelper.departureValid("next Friday 7pm"));                       // not ISO
  assertFalse(AiHelper.departureValid(LocalDateTime.now().minusHours(1).toString())); // past
  assertFalse(AiHelper.departureValid(LocalDateTime.now().plusDays(15).toString()));  // >14d
 }

 // --- disabled / missing key → manual fallback ---
 @Test void missingKeyReturnsManualFallback() {
  AiHelper.Interpretation r = disabledHelper().interpretCarpool("Next Friday 7pm to SS2");
  assertFalse(r.ok());
  assertTrue(r.manualFallback());
  assertNotNull(r.message());
  assertEquals("AI is not configured. Please fill the carpool form manually.", r.message());
 }
 @Test void blankTextHandled() {
  AiHelper.Interpretation r = disabledHelper().interpretCarpool("  ");
  assertTrue(r.manualFallback());
 }

 // --- JSON parsing + gate logic via a stubbed ask() ---
 private AiHelper helperReturning(String raw) {
  return new AiHelper("http://localhost/x", "m", "test-key") {
   @Override public String ask(String prompt) { return raw; }
  };
 }

 @Test void validExtractionPassesGate() {
  AiHelper.Interpretation r = helperReturning(
   "{\"destinationArea\":\"SS2\",\"departureDateTime\":\""+FUTURE+"\",\"preferredGroupSize\":4}")
   .interpretCarpool("next friday 7pm SS2");
  assertTrue(r.ok());
  assertFalse(r.manualFallback());
  assertEquals("SS2", r.destinationArea());
  assertEquals(FUTURE, r.departureDateTime());
  assertEquals(4, r.preferredGroupSize());
 }

 @Test void codeFencedJsonIsUnwrapped() {
  AiHelper.Interpretation r = helperReturning(
   "```json\n{\"destinationArea\":\"Bangsar\",\"departureDateTime\":\""+FUTURE+"\"}\n```")
   .interpretCarpool("bangsar next tuesday");
  assertTrue(r.ok());
  assertEquals("Bangsar", r.destinationArea());
  assertNull(r.preferredGroupSize()); // absent → null, not invented
 }

 @Test void malformedJsonRejectedToFallback() {
  AiHelper.Interpretation r = helperReturning("I think you should go to SS2 on Friday!")
   .interpretCarpool("next friday 7pm SS2");
  assertFalse(r.ok());
  assertTrue(r.manualFallback());
 }

 @Test void invalidFieldsRejected() {
  AiHelper.Interpretation badDest = helperReturning(
   "{\"destinationArea\":\""+ "x".repeat(100) + "\",\"departureDateTime\":\""+FUTURE+"\"}")
   .interpretCarpool("somewhere");
  assertFalse(badDest.ok()); assertTrue(badDest.manualFallback());
  AiHelper.Interpretation badTime = helperReturning(
   "{\"destinationArea\":\"SS2\",\"departureDateTime\":\"tomorrow 7pm\"}")
   .interpretCarpool("ss2");
  assertFalse(badTime.ok()); assertTrue(badTime.manualFallback());
  AiHelper.Interpretation badSize = helperReturning(
   "{\"destinationArea\":\"SS2\",\"departureDateTime\":\""+FUTURE+"\",\"preferredGroupSize\":12}")
   .interpretCarpool("ss2");
  assertFalse(badSize.ok()); assertTrue(badSize.manualFallback());
 }

 @Test void nullFieldsStayNullAndPartialPrefillAllowed() {
  AiHelper.Interpretation r = helperReturning(
   "{\"destinationArea\":\"SS2\",\"departureDateTime\":null,\"preferredGroupSize\":null}")
   .interpretCarpool("ss2 sometime");
  assertTrue(r.ok()); // destination alone is a usable partial prefill
  assertNull(r.departureDateTime());
  assertNull(r.preferredGroupSize());
 }

 @Test void nothingExtractedFallsBack() {
  AiHelper.Interpretation r = helperReturning(
   "{\"destinationArea\":null,\"departureDateTime\":null,\"preferredGroupSize\":null}")
   .interpretCarpool("hello");
  assertFalse(r.ok());
  assertTrue(r.manualFallback());
 }

 // --- controller contract shape (serialization sanity) ---
 @Test void interpretationSerializesAllFields() throws Exception {
  AiHelper.Interpretation r = new AiHelper.Interpretation(true,"SS2",FUTURE,3,false,"confirm please");
  String s = new ObjectMapper().writeValueAsString(r);
  assertTrue(s.contains("\"destinationArea\":\"SS2\""));
  assertTrue(s.contains("\"manualFallback\":false"));
 }
}
