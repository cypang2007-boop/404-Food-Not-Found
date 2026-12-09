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
 * Busy provider (HTTP 429 / 503, e.g. ilmu.ai's free per-minute limit): wait once (at most 2 s, honouring
 * Retry-After) and try again; if it is still busy, skip the AI for 30 s so students get the Java reply at once
 * instead of waiting for a call that will fail.
 */
@Service
public class AIHelper {
 private final String baseUrl, apiKey, model;
 private final boolean enabled;
 private final int timeoutMillis;
 /** data/ai_log.txt (MASTER_RULES 16); null = no log (tests, console). */
 private final java.nio.file.Path logFile;

 /** Tests / console: default 20 s timeout. An empty key means "AI disabled". */
 public AIHelper(String baseUrl, String model, String apiKey) { this(baseUrl, model, apiKey, 20); }

 /** Tests / console: no ai_log.txt. */
 public AIHelper(String baseUrl, String model, String apiKey, int timeoutSeconds) { this(baseUrl, model, apiKey, timeoutSeconds, null, ""); }

 @Autowired
 public AIHelper(@Value("${ai.base.url:https://api.ilmu.ai/v1/chat/completions}") String baseUrl,
                 @Value("${ai.model:ilmu-glm-5.3-flash}") String model,
                 @Value("${ai.api.key:}") String apiKey,
                 @Value("${ai.timeout.seconds:20}") int timeoutSeconds,
                 @Value("${carpool.data.dir:../data}") String dataDir,
                 @Value("${ai.config.file:config.txt}") String configFile) {
  this.logFile = dataDir==null ? null : java.nio.file.Path.of(dataDir, "ai_log.txt");
  this.baseUrl = baseUrl;
  this.model = model;
  // config.txt next to where the backend runs (backend/), or the project folder above it; "" turns it off (tests)
  String fromFile = configFile == null || configFile.isBlank() ? null
   : keyFromConfigTxt(java.nio.file.Path.of(configFile), java.nio.file.Path.of("..").resolve(configFile));
  this.apiKey = fromFile != null ? fromFile : apiKey == null ? "" : apiKey.trim(); // config.txt first (course rule)
  this.enabled = !this.apiKey.isEmpty() && !"replace_me".equals(this.apiKey);
  this.timeoutMillis = Math.max(1, Math.min(timeoutSeconds, 60)) * 1000;
 }

 /**
  * Reads the AI key from config.txt (course rule: the key lives in config.txt, never in the code or on GitHub).
  * Format: one "name=value" per line, "#" starts a comment; the key line is ai.api.key=... (AI_API_KEY= also works).
  * The first file that exists is used. Precondition: none. Postcondition: the key, or null when no file has one
  * (then the Spring setting ai.api.key is used, and with neither the AI is off and every caller uses its fallback).
  */
 static String keyFromConfigTxt(java.nio.file.Path... files) {
  for (java.nio.file.Path f : files) {
   if (!java.nio.file.Files.isRegularFile(f)) continue;
   try {
    for (String line : com.foodnotfound.util.FileStore.readLines(f)) { // a plain array of the file's lines
     String t = line.strip();
     if (t.isEmpty() || t.startsWith("#")) continue;
     int eq = t.indexOf('=');
     if (eq < 0) continue;
     String name = t.substring(0, eq).strip(), value = t.substring(eq + 1).strip();
     if ((name.equals("ai.api.key") || name.equals("AI_API_KEY")) && !value.isEmpty() && !value.equals("replace_me")) return value;
    }
   } catch (RuntimeException e) {
    // unreadable: try the next file (the key is never printed)
   }
   return null; // the file exists but has no key
  }
  return null;
 }

 public boolean isEnabled() { return enabled; }

 /** The model for photo questions (the chat model reads text only). Empty = the provider's own: ILMU or Zhipu. */
 @Value("${ai.vision.model:}")
 private String visionModel = "";

 /** The vision model to use with this provider: ai.vision.model if set, else ILMU's or Zhipu's free one. */
 public static String visionModelFor(String baseUrl, String configured) {
  if (configured != null && !configured.isBlank()) return configured.trim();
  return baseUrl != null && baseUrl.contains("bigmodel.cn") ? "glm-4v-flash" : "ilmu-vision-v1.3";
 }

 /** Longest wait before the one retry, and how long the AI is skipped after a second busy answer. */
 static final int BUSY_RETRY_MAX_MS = 2000, QUIET_MS = 30000;
 private volatile long quietUntil = 0;

 /** A busy answer (429 / 503) that is worth one retry; waitMillis comes from Retry-After (default 1 s). */
 private static final class BusyException extends AIServiceException {
  private static final long serialVersionUID = 1L;
  final long waitMillis;
  BusyException(int status, long waitMillis) { super("AI service returned HTTP "+status+" (busy)"); this.waitMillis = waitMillis; }
 }

 /** Retry-After in seconds → milliseconds; missing or not a number → 1 s. */
 static long retryAfterMillis(String header) {
  if(header==null) return 1000;
  try { return Math.max(0, Long.parseLong(header.trim()))*1000; } catch(NumberFormatException e) { return 1000; }
 }

 /**
  * MASTER_RULES 16: every AI answer is appended to data/ai_log.txt, one line each:
  *   2026-12-04T19:05:12 | ok | Here are two spicy places near KK8 ...
  *   2026-12-04T19:06:40 | failed | AI service returned HTTP 429 (busy)
  * Only the answer (or the failure reason) is written: never the prompt, the key, a location or a student ID
  * (any 8-digit number is masked to 2600****). A line break is written as the two characters \n, and "|" as "/". A log failure never
  * breaks the reply.
  */
 private synchronized void log(String status, String text) {
  if(logFile==null) return;
  String line = TimeUtil.now().withNano(0)+" | "+status+" | "+logText(text)+System.lineSeparator();
  try {
   java.nio.file.Files.createDirectories(logFile.getParent());
   java.nio.file.Files.writeString(logFile, line, StandardCharsets.UTF_8,
    java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
  } catch(IOException ignored) { /* the student still gets the reply */ }
 }

 /** One safe log line: no line breaks or "|", student IDs masked, at most 2000 characters. */
 static String logText(String text) {
  if(text==null) return "";
  String t = text.replace("\r", "").replace("\n", "\\n").replace("|", "/").replaceAll("(?<!\\d)(\\d{4})\\d{4}(?!\\d)", "$1****");
  return t.length()>2000 ? t.substring(0, 2000)+"..." : t;
 }

 /** One chat-completion call with only a user message. */
 public String ask(String prompt) { return ask(null, prompt); }

 /**
  * One chat-completion call. Returns the assistant text; throws AIServiceException when AI is
  * disabled, times out, answers with an HTTP/provider error or with no content.
  */
 public String ask(String systemPrompt, String userPrompt) {
  if(!enabled) throw new AIServiceException("AI is not configured (missing ai.api.key)");
  if(System.currentTimeMillis() < quietUntil) throw new AIServiceException("AI service returned HTTP 429 (busy, resting)");
  try {
   String answer = askWithRetry(requestBody(model, systemPrompt, userPrompt));
   log("ok", answer);
   return answer;
  } catch(AIServiceException e) {
   log("failed", e.getMessage());
   throw e;
  }
 }

 /**
  * One photo question to the vision model. jpegBase64 is the photo, already shrunk and re-encoded by the browser
  * (which also drops its location data); it is sent once and never stored or logged. Same errors as ask().
  */
 public String askAboutPhoto(String systemPrompt, String userText, String jpegBase64) {
  if(!enabled) throw new AIServiceException("AI is not configured (missing ai.api.key)");
  if(System.currentTimeMillis() < quietUntil) throw new AIServiceException("AI service returned HTTP 429 (busy, resting)");
  try {
   String answer = askWithRetry(photoRequestBody(visionModelFor(baseUrl, visionModel), systemPrompt, userText, jpegBase64, baseUrl.contains("bigmodel.cn")));
   log("ok photo", answer);
   return answer;
  } catch(AIServiceException e) {
   log("failed photo", e.getMessage());
   throw e;
  }
 }

 /**
  * The vision request: the user message is a list of a text part and an image part. Zhipu takes the bare base64;
  * OpenAI-style services take a data: URL.
  */
 public static String photoRequestBody(String model, String systemPrompt, String userText, String jpegBase64, boolean bareBase64) {
  JsonText.Arr messages = new JsonText.Arr();
  if(systemPrompt!=null) messages.add(new JsonText.Obj().put("role","system").put("content", systemPrompt));
  JsonText.Arr parts = new JsonText.Arr();
  parts.add(new JsonText.Obj().put("type","text").put("text", userText==null ? "" : userText));
  parts.add(new JsonText.Obj().put("type","image_url").put("image_url",
   new JsonText.Obj().put("url", bareBase64 ? jpegBase64 : "data:image/jpeg;base64,"+jpegBase64)));
  messages.add(new JsonText.Obj().put("role","user").put("content", parts));
  return new JsonText.Obj().put("model", model).put("temperature", 0.2).put("messages", messages).toString();
 }

 /** One call, and one more after a busy answer (see the class comment). */
 private String askWithRetry(String payloadJson) {
  try { return sendOnce(payloadJson); }
  catch(BusyException first) {
   try { Thread.sleep(Math.min(first.waitMillis, BUSY_RETRY_MAX_MS)); }
   catch(InterruptedException e) { Thread.currentThread().interrupt(); throw first; }
   try { return sendOnce(payloadJson); }
   catch(BusyException again) { quietUntil = System.currentTimeMillis()+QUIET_MS; throw again; }
  }
 }

 /** One HTTP round trip. Precondition: enabled. Postcondition: the reply text, or BusyException / AIServiceException. */
 private String sendOnce(String payloadJson) {
  HttpURLConnection con = null;
  try {
   byte[] payload = payloadJson.getBytes(StandardCharsets.UTF_8);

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
   if(status==429 || status==503) throw new BusyException(status, retryAfterMillis(con.getHeaderField("Retry-After")));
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
