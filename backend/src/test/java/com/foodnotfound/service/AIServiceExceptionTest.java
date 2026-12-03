package com.foodnotfound.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Students never see the AI provider's response body, status code or key details. */
class AIServiceExceptionTest {
 @Test void quotaErrorsBecomeAPlainSentenceWithoutTheProviderBody() {
  String body = "AI service returned HTTP 429 {\"error\":{\"code\":\"rate_limit_exceeded\",\"message\":\"Monthly token allocation exhausted\"}}";
  String reason = AIServiceException.studentReason(new AIServiceException(body));
  assertEquals("AI is busy or out of quota right now", reason);
  assertFalse(reason.contains("429"));
  assertFalse(reason.contains("token"));
 }

 @Test void otherFailuresMapToShortReasons() {
  assertEquals("AI took too long to answer", AIServiceException.studentReason(new AIServiceException("AI did not answer within 20 s")));
  assertEquals("AI isn't set up on this server", AIServiceException.studentReason(new AIServiceException("AI is not configured (missing ai.api.key)")));
  assertEquals("AI is unavailable right now", AIServiceException.studentReason(new AIServiceException("AI service returned HTTP 500 secret stack trace")));
  assertEquals("AI is unavailable right now", AIServiceException.studentReason(new IllegalStateException((String) null)));
  assertEquals("AI is unavailable right now", AIServiceException.studentReason(null));
 }
}
