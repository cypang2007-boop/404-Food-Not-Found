package com.foodnotfound.service;
import com.foodnotfound.util.JsonText;
import com.foodnotfound.util.TimeUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;

/**
 * The ONE AI client of the app (framework doc §4 "a single central AIHelper").
 * #97 plain java.net.HttpURLConnection (taught in class) instead of java.net.http.HttpClient.
 * #97 JSON is built and read with our own util.JsonText (no Jackson in our code): a real recursive-descent
 * parser, so quotes, escapes, unicode and nesting in the provider's reply are handled properly.
 * #65 every call has a hard timeout (ai.timeout.seconds, default 20 s) and throws
 * AIServiceException on any failure, so callers fall back to the Java answer.
 * The API key is never logged or put in an exception message.
 */
@Service
public class AiHelper {
 private final String baseUrl, apiKey, model;
 private final boolean enabled;
 private final int timeoutMillis;

 /** Tests / console: default 20 s timeout. An empty key means "AI disabled". */
 public AiHelper(String baseUrl, String model, String apiKey) { this(baseUrl, model, apiKey, 20); }

 @Autowired
 public AiHelper(@Value("${ai.base.url:https://api.ilmu.ai/v1/chat/completions}") String baseUrl,
                 @Value("${ai.model:ilmu-glm-5.3-flash}") String model,
                 @Value("${ai.api.key:}") String apiKey,
                 @Value("${ai.timeout.seconds:20}") int timeoutSeconds) {
  this.baseUrl = baseUrl;
  this.model = model;
  this.apiKey = apiKey == null ? "" : apiKey.trim();
  this.enabled = !this.apiKey.isEmpty() && !"replace_me".equals(this.apiKey);
  this.timeoutMillis = Math.max(1, Math.min(timeoutSeconds, 60)) * 1000;
 }

 public boolean isEnabled() { return enabled; }

 /** One chat-completion call with only a user message. */
 public String ask(String prompt) { return ask(null, prompt); }

 /**
  * One chat-completion call. Returns the assistant text; throws AIServiceException when AI is
  * disabled, times out, answers with an HTTP/provider error or with no content.
  */
 public String ask(String systemPrompt, String userPrompt) {
  if(!enabled) throw new AIServiceException("AI is not configured (missing ai.api.key)");
  HttpURLConnection con = null;
  try {
   byte[] payload = requestBody(model, systemPrompt, userPrompt).getBytes(StandardCharsets.UTF_8);

   con = (HttpURLConnection) URI.create(baseUrl).toURL().openConnection();
   con.setRequestMethod("POST");
   con.setConnectTimeout(Math.min(timeoutMillis, 10000));
   con.setReadTimeout(timeoutMillis);
   con.setDoOutput(true);
   con.setRequestProperty("Content-Type", "application/json; charset=utf-8");
   con.setRequestProperty("Authorization", "Bearer "+apiKey);
   try(OutputStream out = con.getOutputStream()) { out.write(payload); }

   int status = con.getResponseCode();
   String text = readAll(status/100==2 ? con.getInputStream() : con.getErrorStream());
   if(status/100 != 2) throw new AIServiceException("AI service returned HTTP "+status+" "+shorten(text));
   return contentOf(text);
  } catch(SocketTimeoutException e) {
   throw new AIServiceException("AI did not answer within "+(timeoutMillis/1000)+" s");
  } catch(IOException | IllegalArgumentException e) {
   throw new AIServiceException("AI request failed: "+e.getClass().getSimpleName());
  } finally {
   if(con!=null) con.disconnect();
  }
 }

 // ================= #78 carpool interpretation (AI proposes, Java validates elsewhere) =================
 /**
  * Raw AI proposal for /api/ai/interpret-carpool. Never null: ok=false + manualFallback=true when AI
  * is unavailable or its JSON is unusable. This class only checks SHAPES; CarpoolInterpreter runs the
  * real CarpoolManager validation and merges with the rule-based reading.
  */
 public Interpretation interpretCarpool(String text) {
  if(!enabled) return Interpretation.manual("AI is not configured. Please fill the carpool form manually.");
  if(text==null || text.isBlank()) return Interpretation.manual("Nothing to interpret.");
  String raw;
  try { raw = ask(SYSTEM_PROMPT, "Current Malaysia date and time: "+TimeUtil.minutes(TimeUtil.now())
    +" ("+TimeUtil.now().getDayOfWeek()+").\nStudent request: "+text); }
  catch(AIServiceException e) { return Interpretation.manual(AIServiceException.studentReason(e)+". Please fill the form manually."); }
  JsonText.Value node = JsonText.parseObjectLenient(stripCodeFence(raw)); // tolerates prose around the JSON
  if(node==null || !node.isObject()) return Interpretation.manual("AI returned malformed JSON. Please fill the form manually.");
  String destination = textOf(node, "destinationArea");
  String departure = textOf(node, "departureDateTime");
  Integer size = intOf(node, "preferredGroupSize");
  String pickup = textOf(node, "pickupPoint");
  String returnBy = textOf(node, "returnBy");
  Integer before = intOf(node, "flexBeforeMinutes"), after = intOf(node, "flexAfterMinutes");
  // shape gate: obviously broken values are dropped (Java re-validates everything later)
  if(destination != null && !destinationValid(destination)) destination = null;
  if(departure != null && !departureValid(departure)) departure = null;
  if(size != null && (size<2 || size>8)) size = null;
  if(returnBy != null && !returnBy.matches("\\d{1,2}:\\d{2}")) returnBy = null;
  if(before != null && (before<0 || before>120)) before = null;
  if(after != null && (after<0 || after>120)) after = null;
  if(destination==null && departure==null)
   return Interpretation.manual("AI could not extract the destination and time. Please fill the form manually.");
  return new Interpretation(true, destination, departure, size, pickup, returnBy, before, after, false,
   "Please confirm the details before creating your request.");
 }

 // --- shape gate helpers ---
 static boolean destinationValid(String d) { return !d.isBlank() && d.length()<=80; }
 static boolean departureValid(String s) {
  try {
   java.time.LocalDateTime t = java.time.LocalDateTime.parse(s);
   java.time.LocalDateTime now = TimeUtil.now();
   return !t.isBefore(now) && !t.isAfter(now.plusDays(14));
  } catch(Exception e) { return false; }
 }

 /** A field as trimmed text; null when absent, JSON null, blank or the word "null". */
 static String textOf(JsonText.Value node, String field) {
  JsonText.Value v = node.get(field);
  if(v.isAbsent() || v.text().isBlank() || "null".equalsIgnoreCase(v.text().trim())) return null;
  return v.text().trim();
 }

 /** A whole-number field (4 or "4"); null when absent or not a whole number (4.5 → null). */
 static Integer intOf(JsonText.Value node, String field) {
  JsonText.Value v = node.get(field);
  if(v.isAbsent()) return null;
  try { return Integer.parseInt(v.text().trim()); } catch(NumberFormatException e) { return null; }
 }

 /** #97 the chat-completions request body, written by hand with JsonText (system message only when given). */
 static String requestBody(String model, String systemPrompt, String userPrompt) {
  JsonText.Arr messages = new JsonText.Arr();
  if(systemPrompt!=null) messages.add(new JsonText.Obj().put("role","system").put("content", systemPrompt));
  messages.add(new JsonText.Obj().put("role","user").put("content", userPrompt==null ? "" : userPrompt));
  return new JsonText.Obj().put("model", model).put("temperature", 0.2).put("messages", messages).toString();
 }

 /** The assistant text from a 200 response: choices[0].message.content. Provider errors / no content → AIServiceException. */
 static String contentOf(String responseText) {
  JsonText.Value root;
  try { root = JsonText.parse(responseText); }
  catch(IllegalArgumentException e) { throw new AIServiceException("AI service answered with something that isn't JSON"); }
  String providerError = providerError(root);
  if(providerError != null) throw new AIServiceException("AI service rejected the request: "+shorten(providerError));
  JsonText.Value content = root.path("choices[0].message.content");
  if(content.isAbsent() || content.text().isBlank()) throw new AIServiceException("AI response had no message content");
  return content.text();
 }

 /** Detects error bodies across OpenAI-compatible variants: {"error":{...}}, {"code":401,"msg":...}, {"success":false}. */
 static String providerError(JsonText.Value root) {
  JsonText.Value err = root.get("error");
  if(!err.isAbsent()) return err.isObject() ? err.get("message").text(err.text()) : err.text();
  JsonText.Value code = root.get("code");
  if(code.isNumber() && code.asInt(0) != 200) {
   JsonText.Value msg = root.get("msg");
   return msg.isMissing() ? ("HTTP "+code.text()) : msg.text();
  }
  JsonText.Value success = root.get("success");
  if(success.isBool() && !success.asBool(true)) {
   JsonText.Value msg = root.get("msg");
   return msg.isMissing() ? "unknown error" : msg.text();
  }
  return null;
 }

 public static String stripCodeFence(String s) {
  if(s==null) return "";
  String t = s.trim();
  if(t.startsWith("```")) {
   int first = t.indexOf('\n');
   int last = t.lastIndexOf("```");
   if(first>=0 && last>first) return t.substring(first+1, last).trim();
  }
  return t;
 }

 private static String readAll(InputStream in) throws IOException {
  if(in==null) return "";
  try(InputStream s = in) { return new String(s.readAllBytes(), StandardCharsets.UTF_8); }
 }

 private static String shorten(String s) {
  if(s==null) return "";
  return s.length()>200 ? s.substring(0,200) : s;
 }

 private static final String SYSTEM_PROMPT = """
  You interpret university students' carpool requests. Extract structured fields and
  answer with ONLY a JSON object, no prose, no markdown, using exactly these keys:
  {"destinationArea": string|null, "departureDateTime": string|null, "preferredGroupSize": number|null,
   "pickupPoint": string|null, "returnBy": "HH:MM"|null, "flexBeforeMinutes": number|null, "flexAfterMinutes": number|null}
  Rules:
  - destinationArea: the place they are going to (e.g. "SS2", "Mid Valley"), never the pickup.
  - departureDateTime: absolute local "YYYY-MM-DDTHH:MM" using the current date given. An hour from 1 to 11
    without am/pm in an evening/dining context means pm.
  - preferredGroupSize: total people including the student, 2–8 ("3 of us" = 3, "me and 2 friends" = 3).
  - pickupPoint: ONLY a place named after "from", "pickup at" or "pick up at" (e.g. "KK8", "Main Gate"). Never a verb.
  - returnBy: 24-hour time they want to be back; the first such time after departure ("back by 10" after 7pm = "22:00").
  - flexBeforeMinutes/flexAfterMinutes: how many minutes earlier/later they can leave, only if stated.
  - Never invent values. Use null for anything not stated.""";

 public record Interpretation(boolean ok, String destinationArea, String departureDateTime, Integer preferredGroupSize,
                              String pickupPoint, String returnBy, Integer flexBeforeMinutes, Integer flexAfterMinutes,
                              boolean manualFallback, String message) {
  static Interpretation manual(String message) { return new Interpretation(false,null,null,null,null,null,null,null,true,message); }
 }
}
