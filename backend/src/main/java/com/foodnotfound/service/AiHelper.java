package com.foodnotfound.service;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * Spec §4 AI helper: natural-language carpool interpretation via an OpenAI-compatible
 * chat completions endpoint (Zhipu/GLM by default). The AI only proposes structured
 * fields; Java validates them (validation gate below) and the user confirms before
 * any request is created. Malformed or unavailable AI output degrades to manual
 * form entry — never an error page.
 */
@Service
public class AiHelper {
 private final String baseUrl, apiKey, model;
 private final boolean enabled;
 // generous connect timeout: slow student networks/VPN routes must not kill the call at 10s
 private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(30)).build();
 private final ObjectMapper json = new ObjectMapper();

 public AiHelper(@Value("${ai.base.url:https://open.bigmodel.cn/api/paas/v4/chat/completions}") String baseUrl,
                 @Value("${ai.model:glm-4-flash}") String model,
                 @Value("${ai.api.key:}") String apiKey) {
  this.baseUrl = baseUrl;
  this.model = model;
  this.apiKey = apiKey == null ? "" : apiKey.trim();
  this.enabled = !this.apiKey.isEmpty() && !"replace_me".equals(this.apiKey);
 }

 public boolean isEnabled() { return enabled; }

 /** Raw call used by AIHelper.ask contract in the blueprint; returns assistant text. */
 public String ask(String prompt) {
  if(!enabled) throw new IllegalStateException("AI is not configured (missing AI_API_KEY)");
  String body;
  try {
   body = json.writeValueAsString(java.util.Map.of(
    "model", model,
    "messages", new Object[]{
     java.util.Map.of("role","system","content",SYSTEM_PROMPT),
     java.util.Map.of("role","user","content",prompt)
    },
    "temperature", 0.1
   ));
  } catch(IOException e) { throw new IllegalStateException("Could not serialise AI request", e); }
  HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl))
   .timeout(Duration.ofSeconds(60))
   .header("Content-Type","application/json")
   .header("Authorization","Bearer "+apiKey)
   .POST(HttpRequest.BodyPublishers.ofString(body))
   .build();
  try {
   HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
   if(response.statusCode()/100 != 2) {
    // Surface the provider's own error (e.g. 401 invalid key) instead of a confusing parse failure
    String detail = response.body();
    if(detail != null && detail.length()>200) detail = detail.substring(0,200);
    throw new IllegalStateException("AI service returned HTTP "+response.statusCode()+" "+detail);
   }
   JsonNode root = json.readTree(response.body());
   // Providers may return HTTP 200 with an error body (e.g. Zhipu v5: {"code":401,"msg":...})
   String providerError = providerError(root);
   if(providerError != null) throw new IllegalStateException("AI service rejected the request: "+providerError);
   JsonNode content = root.path("choices").path(0).path("message").path("content");
   if(content.isMissingNode() || content.asText().isBlank())
    throw new IllegalStateException("AI response had no message content");
   return content.asText();
  } catch(InterruptedException e) {
   Thread.currentThread().interrupt();
   throw new IllegalStateException("AI request was interrupted", e);
  } catch(IOException | IllegalArgumentException e) {
   throw new IllegalStateException("AI request failed: "+e.getMessage(), e);
  }
 }

 /**
  * Interpretation result. never null; ok=false + manualFallback=true whenever the AI
  * is unavailable, returns malformed JSON, or fails the Java validation gate.
  * Fields are individually optional so the frontend can prefill what it got and ask
  * for the rest manually.
  */
 public Interpretation interpretCarpool(String text) {
  if(!enabled) return Interpretation.manual("AI is not configured. Please fill the carpool form manually.");
  if(text==null || text.isBlank()) return Interpretation.manual("Nothing to interpret.");
  String raw;
  try { raw = ask("Current date: "+java.time.LocalDate.now()+".\nStudent request: "+text); }
  catch(RuntimeException e) { return Interpretation.manual("AI unavailable ("+e.getMessage()+"). Please fill the form manually."); }
  String cleaned = stripCodeFence(raw);
  JsonNode node;
  try { node = json.readTree(cleaned); }
  catch(IOException e) { return Interpretation.manual("AI returned malformed JSON. Please fill the form manually."); }
  String destination = textOf(node, "destinationArea");
  String departure = textOf(node, "departureDateTime");
  Integer size = sizeOf(node, "preferredGroupSize");
  // Validation gate (spec §4): Java scores every AI proposal before it is trusted.
  if(destination != null && !destinationValid(destination)) return Interpretation.manual("AI destination failed validation. Please enter it manually.");
  if(departure != null && !departureValid(departure)) return Interpretation.manual("AI departure time failed validation (must be ISO-8601, within 14 days). Please enter it manually.");
  if(size != null && (size<2 || size>8)) return Interpretation.manual("AI group size failed validation (2–8). Please enter it manually.");
  if(destination==null && departure==null) return Interpretation.manual("AI could not extract the destination and time. Please fill the form manually.");
  return new Interpretation(true, destination, departure, size, false, "Please confirm the details before creating your request.");
 }

 // --- validation gate (Java decides, mirrors CarpoolManager rules) ---
 static boolean destinationValid(String d) { return !d.isBlank() && d.length()<=80; }
 static boolean departureValid(String s) {
  try {
   java.time.LocalDateTime t = java.time.LocalDateTime.parse(s);
   java.time.LocalDateTime now = java.time.LocalDateTime.now();
   return !t.isBefore(now) && !t.isAfter(now.plusDays(14));
  } catch(Exception e) { return false; }
 }

 private static String textOf(JsonNode node, String field) {
  JsonNode v = node.get(field);
  if(v==null || v.isNull() || v.asText().isBlank()) return null;
  return v.asText().trim();
 }

 private static Integer sizeOf(JsonNode node, String field) {
  JsonNode v = node.get(field);
  if(v==null || v.isNull()) return null;
  if(v.isNumber()) return v.asInt();
  try { return Integer.parseInt(v.asText().trim()); } catch(NumberFormatException e) { return null; }
 }

 /** Detects error bodies across OpenAI-compatible variants: {"error":{...}}, {"code":401,"msg":...}, {"success":false}. */
 private static String providerError(JsonNode root) {
  JsonNode err = root.get("error");
  if(err != null && !err.isNull()) {
   if(err.isObject()) return err.path("message").asText(err.asText());
   return err.asText();
  }
  JsonNode code = root.get("code");
  if(code != null && code.isNumber() && code.asInt() != 200) {
   JsonNode msg = root.path("msg");
   return msg.isMissingNode() ? ("HTTP "+code.asInt()) : msg.asText();
  }
  JsonNode success = root.get("success");
  if(success != null && success.isBoolean() && !success.asBoolean()) {
   JsonNode msg = root.path("msg");
   return msg.isMissingNode() ? "unknown error" : msg.asText();
  }
  return null;
 }

 private static String stripCodeFence(String s) {
  String t = s.trim();
  if(t.startsWith("```")) {
   int first = t.indexOf('\n');
   int last = t.lastIndexOf("```");
   if(first>=0 && last>first) return t.substring(first+1, last).trim();
  }
  return t;
 }

 private static final String SYSTEM_PROMPT = """
  You interpret university students' carpool requests. Extract structured fields and
  answer with ONLY a JSON object, no prose, no markdown, using exactly these keys:
  {"destinationArea": string, "departureDateTime": string, "preferredGroupSize": number}
  Rules:
  - destinationArea: the area or neighbourhood name (e.g. "SS2", "Bangsar South"). If absent, null.
  - departureDateTime: convert relative expressions ("next Friday 7pm") to an absolute
    ISO-8601 local datetime "YYYY-MM-DDTHH:MM" using the current date provided in the
    user message. If not determinable, null.
  - preferredGroupSize: a number between 2 and 8; if not stated, null.
  - Never invent values. Return null for anything you cannot determine.""";

 public record Interpretation(boolean ok, String destinationArea, String departureDateTime,
                              Integer preferredGroupSize, boolean manualFallback, String message) {
  static Interpretation manual(String message) { return new Interpretation(false,null,null,null,true,message); }
 }
}
