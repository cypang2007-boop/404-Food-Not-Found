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
import java.time.LocalDate;

/**
 * The single central AI service for all interpretation/analysis modules
 * (framework doc §4: "A single central AIHelper can serve the application").
 * Every request passes through ask(prompt) per course rule §4.1; every
 * consumer applies its own Java validation gate to the parsed result.
 * AI only reads/analyses/proposes; Java managers stay authoritative for
 * all state changes and decisions.
 */
@Service
public class InterpretationService {
 private final String baseUrl, apiKey, model;
 private final boolean enabled;
 // generous timeouts: slow student networks must not kill AI calls
 private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(30)).build();
 private final ObjectMapper json = new ObjectMapper();

 public InterpretationService(@Value("${ai.base.url:https://api.ilmu.ai/v1/chat/completions}") String baseUrl,
                              @Value("${ai.model:ilmu-glm-5.3-flash}") String model,
                              @Value("${ai.api.key:}") String apiKey) {
  this.baseUrl = baseUrl;
  this.model = model;
  this.apiKey = apiKey == null ? "" : apiKey.trim();
  this.enabled = !this.apiKey.isEmpty() && !"replace_me".equals(this.apiKey);
 }

 public boolean isEnabled() { return enabled; }

 /** Raw call used by AIHelper.ask contract in the blueprint; returns assistant text. */
 public String ask(String prompt) {
  if(!enabled) throw new IllegalStateException("AI is not configured (missing ai.api.key)");
  String body;
  try {
   body = json.writeValueAsString(java.util.Map.of(
    "model", model,
    "messages", new Object[]{ java.util.Map.of("role","user","content",prompt) },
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
    String detail = response.body();
    if(detail != null && detail.length()>200) detail = detail.substring(0,200);
    throw new IllegalStateException("AI service returned HTTP "+response.statusCode()+" "+detail);
   }
   JsonNode root = json.readTree(response.body());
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

 // === shared result shapes ===
 /** Generic interpretation outcome: fields + which are missing + optional clarification question. */
 public record Interpreted(boolean ok, String[][] fields, String clarificationQuestion, boolean manualFallback, String message) {}

 // === Module 1: Food Discovery (P0) — framework doc §3.1 ===
 /**
  * Interprets a food wish. One clarification question max, only when essential info
  * is missing (doc: "Ask one or two short clarification questions only when essential
  * information is missing"). Output feeds Member 2's Java filtering.
  */
 public record FoodSearchIntent(String cuisine, Double maxBudget, Double minRating, String timeOfDay,
                                String clarifyCuisine, String clarifyBudget, String clarifyTime) {}
 public record FoodDiscoveryResult(boolean ok, FoodSearchIntent intent, String clarificationQuestion,
                                   boolean manualFallback, String message) {}

 public FoodDiscoveryResult interpretFoodSearch(String text) {
  if(!enabled) return foodFallback("AI is not configured. Use the manual filters below.");
  if(text==null || text.isBlank()) return foodFallback("Nothing to interpret.");
  String raw;
  try {
   raw = ask("Current date: "+LocalDate.now()+".\nStudent food wish: "+text+"\n\n"+FOOD_PROMPT);
  } catch(RuntimeException e) { return foodFallback("AI unavailable ("+e.getMessage()+"). Use the manual filters."); }
  JsonNode node = parseJson(stripCodeFence(raw));
  if(node==null) return foodFallback("AI returned malformed JSON. Use the manual filters.");
  String cuisine = textOf(node,"cuisine");
  Double budget = numOf(node,"maxBudget");
  Double rating = numOf(node,"minRating");
  String time = textOf(node,"timeOfDay");
  // Java validation gate: numeric fields must be in sane ranges
  if(budget!=null && (budget<0 || budget>500)) return foodFallback("AI budget out of range. Enter it manually.");
  if(rating!=null && (rating<0 || rating>5)) return foodFallback("AI rating out of range. Enter it manually.");
  boolean nothing = cuisine==null && budget==null && rating==null && time==null;
  if(nothing) {
   String q = textOf(node,"clarificationQuestion");
   if(q!=null && !q.isBlank()) return new FoodDiscoveryResult(false, null, q, false, "AI needs a bit more information:");
   return foodFallback("AI could not understand the request. Use the manual filters.");
  }
  // doc §3.1: clarification only when ESSENTIAL info (cuisine or budget) is missing
  boolean essentialMissing = cuisine==null || budget==null;
  String question = textOf(node,"clarificationQuestion");
  if(essentialMissing && question!=null && !question.isBlank()) {
   return new FoodDiscoveryResult(false, null, question, false, "AI needs a bit more information:");
  }
  return new FoodDiscoveryResult(true, new FoodSearchIntent(cuisine,budget,rating,time,null,null,null), question, false,
   question!=null ? "AI understood your request — you can also answer the follow-up question below." : "AI filled the filters — check them and search.");
 }

 // === Module 3: Review Intelligence (P1) — framework doc §3.3 ===
 /**
  * Aspect-based sentiment summary over FIRST-PARTY written comments only
  * (star-only ratings are not written feedback — doc data restriction).
  * Java counts the reviews and provides the text; AI never adds facts.
  */
 public record ReviewAspect(String aspect, String finding, String sentiment) {}
 public record ReviewSummaryResult(boolean ok, ReviewAspect[] aspects, int writtenReviewsAnalysed,
                                   boolean manualFallback, String message) {}

 public ReviewSummaryResult summariseReviews(String restaurantName, String[][] writtenComments) {
  int count = writtenComments==null ? 0 : writtenComments.length;
  if(count==0) return new ReviewSummaryResult(true, new ReviewAspect[0], 0, false,
   "No written reviews yet — star-only ratings are not counted as written feedback.");
  if(!enabled) return new ReviewSummaryResult(false, null, count, true,
   "AI is not configured. Show the individual reviews instead.");
  StringBuilder sb = new StringBuilder();
  for(int i=0;i<count;i++) sb.append("- ").append(writtenComments[i][1].replace("\n"," ")).append("\n");
  String raw;
  try {
   raw = ask("Restaurant: "+restaurantName+"\nFirst-party written reviews (count "+count+"):\n"+sb+"\n"+REVIEW_PROMPT);
  } catch(RuntimeException e) { return new ReviewSummaryResult(false, null, count, true, "AI unavailable ("+e.getMessage()+"). Show the individual reviews."); }
  JsonNode node = parseJson(stripCodeFence(raw));
  if(node==null) return new ReviewSummaryResult(false, null, count, true, "AI returned malformed JSON. Show the individual reviews.");
  JsonNode arr = node.get("aspects");
  if(arr==null || !arr.isArray() || arr.isEmpty()) return new ReviewSummaryResult(false, null, count, true, "AI returned no aspects. Show the individual reviews.");
  int n = Math.min(arr.size(), 20);
  java.util.List<ReviewAspect> parsed = new java.util.ArrayList<>();
  for(int i=0;i<n;i++) {
   JsonNode a = arr.get(i);
   String aspect = textOf(a,"aspect"), finding = textOf(a,"finding"), sentiment = textOf(a,"sentiment");
   if(aspect==null || finding==null) continue;
   if(aspect.length()>50 || finding.length()>300) continue; // gate: no runaway text
   parsed.add(new ReviewAspect(aspect, finding, sentiment));
  }
  if(parsed.isEmpty()) return new ReviewSummaryResult(false, null, count, true, "AI summary failed validation. Show the individual reviews.");
  ReviewAspect[] out = parsed.toArray(new ReviewAspect[0]);
  return new ReviewSummaryResult(true, out, count, false,
   "Summary of "+count+" written review"+(count==1?"":"s")+". External ratings are shown separately.");
 }

 // === Module 6: Content Moderation (P2) — framework doc §3.6 ===
 /**
  * Flag-only moderation: AI flags suspicious content for human review; it never
  * decides, never deletes, never blocks. Java applies the basic controls
  * independently of AI (doc implementation rule).
  */
 public record ModerationResult(boolean ok, boolean flagged, String[] reasons, boolean manualFallback, String message) {}

 public ModerationResult checkContent(String contentType, String text) {
  if(!enabled) return new ModerationResult(true, false, new String[0], true, "Moderation AI not configured; content accepted unmoderated.");
  if(text==null || text.isBlank()) return new ModerationResult(true, false, new String[0], false, "Nothing to check.");
  String raw;
  try {
   raw = ask("Content type: "+contentType+"\nContent:\n\"\"\"\n"+text.substring(0, Math.min(text.length(),1000))+"\n\"\"\"\n\n"+MODERATION_PROMPT);
  } catch(RuntimeException e) { return new ModerationResult(true, false, new String[0], true, "Moderation AI unavailable; content accepted."); }
  JsonNode node = parseJson(stripCodeFence(raw));
  if(node==null) return new ModerationResult(true, false, new String[0], true, "Moderation AI malformed; content accepted.");
  boolean flagged = node.path("flagged").asBoolean(false);
  JsonNode arr = node.get("reasons");
  java.util.List<String> reasons = new java.util.ArrayList<>();
  if(arr!=null && arr.isArray()) {
   for(int i=0;i<Math.min(arr.size(),5);i++) {
    String r = arr.get(i).asText(null);
    if(r!=null && !r.isBlank() && r.length()<=200) reasons.add(r.trim());
   }
  }
  // gate: only the fixed category set is allowed to appear in reasons
  reasons.removeIf(r -> !containsAny(r, MODERATION_CATEGORIES));
  return new ModerationResult(true, flagged, reasons.toArray(new String[0]), false,
   flagged ? "Flagged for human review — no action has been taken." : "No concerns detected.");
 }

 // === Module 4: Outing Planning (P1) — framework doc §3.4 ===
 /**
  * The planner assembles REAL Java-verified data (restaurant, carpool groups,
  * transport link) and asks the AI only to present it understandably.
  * It must never claim a ride, route or return trip is confirmed.
  */
 public record OutingPlanResult(boolean ok, String narrative, String[] unresolvedItems, boolean manualFallback, String message) {}

 public OutingPlanResult narrateOutingPlan(String restaurantName, String restaurantAddress,
                                           String departure, String[][] carpoolOptions, String transportUrl, String returnNote) {
  if(!enabled) return new OutingPlanResult(false, null, null, true, "AI is not configured. See the structured plan sections below.");
  StringBuilder sb = new StringBuilder();
  sb.append("Restaurant: ").append(restaurantName).append(" (").append(restaurantAddress).append(")\n");
  sb.append("Intended departure: ").append(departure).append("\n");
  sb.append("Verified compatible carpool groups (Java-validated):\n");
  if(carpoolOptions==null || carpoolOptions.length==0) sb.append("- none currently open\n");
  else for(String[] o:carpoolOptions) sb.append("- ").append(o[0]).append(" — ").append(o[1]).append("\n");
  sb.append("Public transport link: ").append(transportUrl).append("\n");
  if(returnNote!=null) sb.append("Return requirement: ").append(returnNote).append("\n");
  String raw;
  try {
   raw = ask(sb+"\n"+PLANNER_PROMPT);
  } catch(RuntimeException e) { return new OutingPlanResult(false, null, null, true, "AI unavailable ("+e.getMessage()+"). See the structured sections."); }
  JsonNode node = parseJson(stripCodeFence(raw));
  if(node==null) return new OutingPlanResult(false, null, null, true, "AI returned malformed JSON. See the structured sections.");
  String narrative = textOf(node,"narrative");
  if(narrative==null || narrative.isBlank() || narrative.length()>1500) return new OutingPlanResult(false, null, null, true, "AI narrative failed validation. See the structured sections.");
  JsonNode unresolved = node.get("unresolved");
  java.util.List<String> items = new java.util.ArrayList<>();
  if(unresolved!=null && unresolved.isArray())
   for(int i=0;i<Math.min(unresolved.size(),8);i++) {
    String u = unresolved.get(i).asText(null);
    if(u!=null && !u.isBlank() && u.length()<=300) items.add(u.trim());
   }
  return new OutingPlanResult(true, narrative, items.toArray(new String[0]), false, "AI presented your plan from verified data.");
 }

 // === Module 5: Personal Preference Memory (P2) — framework doc §3.5 ===
 /**
  * Rule-based, no model training (doc: "simple rule-based preference weights").
  * This module is pure Java; it extracts preferences from the user's own food
  * searches with keyword rules, stores ONLY user-approved entries, and keeps
  * them in preferences.txt. AI interpretation is optional and never required.
  */
 public record PreferenceExtraction(boolean ok, String cuisine, Double maxBudget, Double minRating) {}
 public java.util.List<String[]> extractPreferenceRuleBased(String text) {
  java.util.List<String[]> found = new java.util.ArrayList<>();
  if(text==null) return found;
  String lower = text.toLowerCase();
  String[] cuisines = {"malaysian","chinese","indian","japanese","korean","thai","italian","western","vietnamese","arab","turkish","indonesian","mamak","nasi kandar","burger","seafood","vegetarian"};
  for(String c:cuisines) if(lower.contains(c)) { found.add(new String[]{"cuisine", c}); break; }
  java.util.regex.Matcher m = java.util.regex.Pattern.compile("rm\\s?(\\d{1,3})").matcher(lower);
  if(m.find()) found.add(new String[]{"maxBudget", m.group(1)});
  java.util.regex.Matcher r = java.util.regex.Pattern.compile("(\\d(\\.\\d)?)\\s?(star|stars)").matcher(lower);
  if(r.find()) found.add(new String[]{"minRating", r.group(1)});
  return found;
 }

 // === shared helpers ===
 private static String FOOD_PROMPT = """
  You interpret a student's food wish for a restaurant search. Answer with ONLY a JSON object:
  {"cuisine": string|null, "maxBudget": number|null, "minRating": number|null, "timeOfDay": "lunch"|"dinner"|"supper"|null, "clarificationQuestion": string|null}
  - cuisine: the cuisine/category requested (e.g. "Japanese", "spicy Malay food"). null if absent.
  - maxBudget: maximum price per person in RM (number only). null if absent.
  - minRating: minimum rating 0–5 (number only). null if absent.
  - timeOfDay: when they want to eat, null otherwise.
  - clarificationQuestion: AT MOST one short question to ask ONLY if cuisine OR budget is missing
    (e.g. "What is your maximum budget: RM15, RM20, or flexible?"). null when cuisine and budget are both present.
  - Never invent values; null for anything you cannot determine.""";

 private static String REVIEW_PROMPT = """
  Summarise these first-party written restaurant reviews with aspect-based sentiment.
  Answer with ONLY a JSON object: {"aspects": [{"aspect": string, "finding": string, "sentiment": "positive"|"negative"|"mixed"}]}
  - aspect: one of taste, portion, price/value, waiting time, service, ambience.
  - finding: a short recurring observation that honestly reflects the reviews. Include
    negatives when they exist — do not show only positive findings.
  - sentiment: overall direction for that aspect.
  - 2–5 aspects maximum. Never mention reviews that are not in the provided text.""";

 private static String MODERATION_PROMPT = """
  You are a content moderation assistant that only FLAGS content for human review.
  You never decide, delete, or block anything. Answer with ONLY a JSON object:
  {"flagged": boolean, "reasons": [string]}
  - flagged: true only if the content is clearly spam, harassment, abuse, or otherwise
    inappropriate for a student food-and-carpool community.
  - reasons: short category labels only, chosen from: spam, harassment, hate-speech,
    abuse, personal-info-exposure, off-topic, otherwise-inappropriate. Empty if not flagged.
  - When unsure, do NOT flag (false positives are worse than false negatives here).""";

 private static final String[] MODERATION_CATEGORIES =
  {"spam","harassment","hate-speech","abuse","personal-info-exposure","off-topic","otherwise-inappropriate"};

 private static String PLANNER_PROMPT = """
  Present this dining-trip plan understandably in 3–6 sentences for a university student.
  You are presenting VERIFIED data provided to you; you must not invent restaurants, times,
  routes, or availability, and you must never claim a ride, a route, or a return trip is
  confirmed — joining a carpool group always requires the student's own confirmation.
  Answer with ONLY a JSON object:
  {"narrative": string, "unresolved": [string]}
  - narrative: the readable plan.
  - unresolved: short items still needing the student's attention (e.g. pickup point,
    return confirmation, group join decision). Empty array if none.""";

 private FoodDiscoveryResult foodFallback(String message) {
  return new FoodDiscoveryResult(false, null, null, true, message);
 }

 private static boolean containsAny(String text, String[] categories) {
  String lower = text.toLowerCase();
  for(String c:categories) if(lower.contains(c)) return true;
  return false;
 }

 private JsonNode parseJson(String s) {
  try { return json.readTree(s); } catch(IOException e) { return null; }
 }

 private static String textOf(JsonNode node, String field) {
  JsonNode v = node.get(field);
  if(v==null || v.isNull() || v.asText().isBlank()) return null;
  return v.asText().trim();
 }

 private static Double numOf(JsonNode node, String field) {
  JsonNode v = node.get(field);
  if(v==null || v.isNull()) return null;
  if(v.isNumber()) return v.asDouble();
  try { return Double.parseDouble(v.asText().trim()); } catch(NumberFormatException e) { return null; }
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
}
