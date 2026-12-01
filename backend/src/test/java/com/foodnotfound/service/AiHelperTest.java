package com.foodnotfound.service;
import org.junit.jupiter.api.Test;
import com.foodnotfound.util.JsonText;
import com.foodnotfound.util.TimeUtil;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;

/**
 * M4-9 acceptance criteria (spec §4, §5 "AI gate"):
 * valid extraction passes; malformed JSON rejected; invalid fields rejected;
 * missing key → manual fallback; AI never writes state (interpretation only).
 * The ask() network path is verified live with a real key, not here.
 */
class AiHelperTest {
 private static final String FUTURE = TimeUtil.now().plusDays(2).withHour(19).withMinute(0).withNano(0).toString();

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
  assertFalse(AiHelper.departureValid(TimeUtil.now().minusHours(1).toString())); // past
  assertFalse(AiHelper.departureValid(TimeUtil.now().plusDays(15).toString()));  // >14d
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
   @Override public String ask(String system, String prompt) { return raw; }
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
  assertNull(badDest.destinationArea()); // runaway text dropped, the valid time is still offered
  assertEquals(FUTURE, badDest.departureDateTime());
  AiHelper.Interpretation badTime = helperReturning(
   "{\"destinationArea\":\"SS2\",\"departureDateTime\":\"tomorrow 7pm\"}")
   .interpretCarpool("ss2");
  assertNull(badTime.departureDateTime()); assertEquals("SS2", badTime.destinationArea());
  AiHelper.Interpretation badSize = helperReturning(
   "{\"destinationArea\":\"SS2\",\"departureDateTime\":\""+FUTURE+"\",\"preferredGroupSize\":12}")
   .interpretCarpool("ss2");
  assertNull(badSize.preferredGroupSize());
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

 // --- #97 request/response JSON is written and read by our own JsonText (no Jackson) ---
 @Test void requestBodyIsValidJsonWithEscapedPrompts() {
  String body = AiHelper.requestBody("glm-x", "Be \"brief\"\nplease", "pergi SS2 malam ni 吃饭 😀");
  JsonText.Value v = JsonText.parse(body);
  assertEquals("glm-x", v.get("model").text());
  assertEquals(0.2, v.get("temperature").asDouble(0), 1e-9);
  assertEquals(2, v.get("messages").size());
  assertEquals("system", v.path("messages[0].role").text());
  assertEquals("Be \"brief\"\nplease", v.path("messages[0].content").text());
  assertEquals("pergi SS2 malam ni 吃饭 😀", v.path("messages[1].content").text());
  JsonText.Value noSystem = JsonText.parse(AiHelper.requestBody("m", null, null));
  assertEquals(1, noSystem.get("messages").size());
  assertEquals("user", noSystem.path("messages[0].role").text());
  assertEquals("", noSystem.path("messages[0].content").text());
 }

 @Test void contentIsReadFromOpenAiShape() {
  String ok = "{\"id\":\"c1\",\"object\":\"chat.completion\",\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\","
   + "\"content\":\"{\\\"destinationArea\\\":\\\"SS2\\\"}\"},\"finish_reason\":\"stop\"}],\"usage\":{\"total_tokens\":9}}";
  assertEquals("{\"destinationArea\":\"SS2\"}", AiHelper.contentOf(ok));
  assertThrows(AIServiceException.class, () -> AiHelper.contentOf("{\"choices\":[]}"));
  assertThrows(AIServiceException.class, () -> AiHelper.contentOf("{\"choices\":[{\"message\":{\"content\":\"  \"}}]}"));
  assertThrows(AIServiceException.class, () -> AiHelper.contentOf("<html>502 Bad Gateway</html>"));
 }

 @Test void providerErrorShapesAreDetected() {
  assertEquals("Invalid API key", AiHelper.providerError(JsonText.parse("{\"error\":{\"message\":\"Invalid API key\",\"type\":\"auth\"}}")));
  assertEquals("quota exceeded", AiHelper.providerError(JsonText.parse("{\"error\":\"quota exceeded\"}")));
  assertEquals("token expired", AiHelper.providerError(JsonText.parse("{\"code\":401,\"msg\":\"token expired\"}")));
  assertEquals("HTTP 500", AiHelper.providerError(JsonText.parse("{\"code\":500}")));
  assertEquals("busy", AiHelper.providerError(JsonText.parse("{\"success\":false,\"msg\":\"busy\"}")));
  assertEquals("unknown error", AiHelper.providerError(JsonText.parse("{\"success\":false}")));
  assertNull(AiHelper.providerError(JsonText.parse("{\"code\":200,\"choices\":[]}")));
  assertNull(AiHelper.providerError(JsonText.parse("{\"error\":null,\"choices\":[]}")));
  AIServiceException e = assertThrows(AIServiceException.class, () -> AiHelper.contentOf("{\"error\":{\"message\":\"Invalid API key\"}}"));
  assertTrue(e.getMessage().contains("Invalid API key"));
 }

 @Test void stringNumbersAndFloatsInAiJson() {
  JsonText.Value v = JsonText.parse("{\"a\":\"4\",\"b\":4.5,\"c\":\"null\",\"d\":null,\"e\":\"  SS2 \"}");
  assertEquals(4, AiHelper.intOf(v, "a"));
  assertNull(AiHelper.intOf(v, "b"));       // 4.5 is not a group size
  assertNull(AiHelper.textOf(v, "c"));      // the word "null" counts as nothing
  assertNull(AiHelper.textOf(v, "d"));
  assertNull(AiHelper.textOf(v, "missing"));
  assertEquals("SS2", AiHelper.textOf(v, "e"));
 }

 /** The whole ask() path over real HTTP against a one-shot local server (no real AI). */
 @Test void askReadsAnswerFromLocalFakeProvider() throws Exception {
  try(ServerSocket server = new ServerSocket(0)) {
   String[] seen = new String[1];
   Thread t = new Thread(() -> {
    try(Socket s = server.accept()) {
     InputStream in = s.getInputStream();
     StringBuilder req = new StringBuilder();
     int contentLength = -1, bodyStart = -1;
     while(true) {
      int b = in.read(); if(b<0) break;
      req.append((char) b);
      if(bodyStart<0 && req.toString().endsWith("\r\n\r\n")) {
       bodyStart = req.length();
       for(String line:req.toString().split("\r\n")) if(line.toLowerCase().startsWith("content-length:")) contentLength = Integer.parseInt(line.substring(15).trim());
      }
      if(bodyStart>=0 && req.length()-bodyStart>=contentLength) break;
     }
     seen[0] = req.toString();
     byte[] body = "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"Selamat \\u00e9 \\ud83d\\ude00\"}}]}".getBytes(StandardCharsets.UTF_8);
     OutputStream out = s.getOutputStream();
     out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: "+body.length+"\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
     out.write(body); out.flush();
    } catch(Exception ignored) {}
   });
   t.setDaemon(true); t.start();
   AiHelper h = new AiHelper("http://localhost:"+server.getLocalPort()+"/v1/chat", "m1", "test-key", 5);
   assertEquals("Selamat é 😀", h.ask("sys", "hello"));
   t.join(2000);
   assertTrue(seen[0].startsWith("POST /v1/chat"));
   assertTrue(seen[0].contains("\"model\":\"m1\""));
  }
 }

 // --- #65/#97 HttpURLConnection with a hard timeout: a silent server → AIServiceException, fast ---
 @Test void silentProviderTimesOutWithAIServiceException() throws Exception {
  try(ServerSocket server = new ServerSocket(0)) {
   Thread t = new Thread(() -> { try(Socket s = server.accept()) { Thread.sleep(5000); } catch(Exception ignored) {} });
   t.setDaemon(true); t.start();
   AiHelper slow = new AiHelper("http://localhost:"+server.getLocalPort()+"/v1/chat", "m", "test-key", 1);
   long start = System.currentTimeMillis();
   AIServiceException e = assertThrows(AIServiceException.class, () -> slow.ask("hi"));
   assertTrue(System.currentTimeMillis()-start < 4000, "timeout must be honoured");
   assertFalse(e.getMessage().contains("test-key"), "the key is never in an error message");
  }
 }
 @Test void disabledAskThrowsAIServiceException() {
  assertThrows(AIServiceException.class, () -> disabledHelper().ask("hi"));
 }
}
