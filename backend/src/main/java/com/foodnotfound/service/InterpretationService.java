package com.foodnotfound.service;

import org.springframework.stereotype.Service;

import com.foodnotfound.util.CuisineDirectory;
import com.foodnotfound.util.JsonText;
import com.foodnotfound.util.TimeUtil;

/**
 * Food search, review summary, outing narration and moderation prompts (framework doc §3).
 * All AI traffic goes through the ONE AiHelper client (#97 HttpURLConnection, 20 s timeout); every
 * consumer applies its own Java validation gate to the parsed result. #96 plain arrays only.
 * #97 the AI's JSON answers are read with our own util.JsonText parser (no Jackson in our code).
 * AI only reads/analyses/proposes; Java managers stay authoritative for all state changes and decisions.
 */
@Service
public class InterpretationService {
 private final AiHelper helper;

 public InterpretationService(AiHelper helper) { this.helper = helper; }

 public boolean isEnabled() { return helper!=null && helper.isEnabled(); }

 /** One AI call (tests override this). Throws AIServiceException on failure. */
 public String ask(String prompt) {
  if(!isEnabled()) throw new AIServiceException("AI is not configured (missing ai.api.key)");
  return helper.ask(null, prompt);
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
  if(!isEnabled()) return foodFallback("AI is not configured. Use the manual filters below.");
  if(text==null || text.isBlank()) return foodFallback("Nothing to interpret.");
  String raw;
  try {
   raw = ask("Current date: "+TimeUtil.now().toLocalDate()+".\nStudent food wish: "+text+"\n\n"+FOOD_PROMPT);
  } catch(RuntimeException e) { return foodFallback(AIServiceException.studentReason(e)+". Use the manual filters."); }
  JsonText.Value node = parseJson(stripCodeFence(raw));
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
 /** #76 restaurantLabel = the restaurant's name when Member 2's list has it, else "restaurant <id>". */
 public record ReviewSummaryResult(boolean ok, ReviewAspect[] aspects, int writtenReviewsAnalysed,
                                   boolean manualFallback, String message, String restaurantLabel) {}
 private static ReviewSummaryResult review(String label, boolean ok, ReviewAspect[] aspects, int count, boolean manual, String message) {
  return new ReviewSummaryResult(ok, aspects, count, manual, message, label);
 }

 public ReviewSummaryResult summariseReviews(String restaurantName, String[][] writtenComments) {
  if(writtenComments==null || writtenComments.length==0) return review(restaurantName, true, new ReviewAspect[0], 0, false,
   "No written reviews yet — star-only ratings are not counted as written feedback.");
  int count = writtenComments.length;
  if(!isEnabled()) return review(restaurantName, false, null, count, true,
   "AI is not configured. Show the individual reviews instead.");
  StringBuilder sb = new StringBuilder();
  for(int i=0;i<count;i++) sb.append("- ").append(writtenComments[i][1].replace("\n"," ")).append("\n");
  String raw;
  try {
   raw = ask("Restaurant: "+restaurantName+"\nFirst-party written reviews (count "+count+"):\n"+sb+"\n"+REVIEW_PROMPT);
  } catch(RuntimeException e) { return review(restaurantName, false, null, count, true, AIServiceException.studentReason(e)+". Show the individual reviews."); }
  JsonText.Value node = parseJson(stripCodeFence(raw));
  if(node==null) return review(restaurantName, false, null, count, true, "AI returned malformed JSON. Show the individual reviews.");
  JsonText.Value arr = node.get("aspects");
  if(!arr.isArray() || arr.size()==0) return review(restaurantName, false, null, count, true, "AI returned no aspects. Show the individual reviews.");
  int n = Math.min(arr.size(), 20);
  ReviewAspect[] parsed = new ReviewAspect[n]; int pc = 0;
  for(int i=0;i<n;i++) {
   JsonText.Value a = arr.at(i);
   String aspect = textOf(a,"aspect"), finding = textOf(a,"finding"), sentiment = textOf(a,"sentiment");
   if(aspect==null || finding==null) continue;
   if(aspect.length()>50 || finding.length()>300) continue; // gate: no runaway text
   parsed[pc++] = new ReviewAspect(aspect, finding, sentiment);
  }
  if(pc==0) return review(restaurantName, false, null, count, true, "AI summary failed validation. Show the individual reviews.");
  ReviewAspect[] out = new ReviewAspect[pc];
  for(int i=0;i<pc;i++) out[i] = parsed[i];
  return review(restaurantName, true, out, count, false,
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
  if(!isEnabled()) return new ModerationResult(true, false, new String[0], true, "Moderation AI not configured; content accepted unmoderated.");
  if(text==null || text.isBlank()) return new ModerationResult(true, false, new String[0], false, "Nothing to check.");
  String raw;
  try {
   raw = ask("Content type: "+contentType+"\nContent:\n\"\"\"\n"+text.substring(0, Math.min(text.length(),1000))+"\n\"\"\"\n\n"+MODERATION_PROMPT);
  } catch(RuntimeException e) { return new ModerationResult(true, false, new String[0], true, "Moderation AI unavailable; content accepted."); }
  JsonText.Value node = parseJson(stripCodeFence(raw));
  if(node==null) return new ModerationResult(true, false, new String[0], true, "Moderation AI malformed; content accepted.");
  boolean flagged = node.get("flagged").asBool(false);
  JsonText.Value arr = node.get("reasons");
  String[] reasons = new String[5]; int rc = 0;
  if(arr.isArray()) {
   for(int i=0;i<Math.min(arr.size(),5);i++) {
    String r = arr.at(i).text(null);
    // gate: only the fixed category set is allowed to appear in reasons
    if(r!=null && !r.isBlank() && r.length()<=200 && containsAny(r, MODERATION_CATEGORIES)) reasons[rc++] = r.trim();
   }
  }
  String[] kept = new String[rc];
  for(int i=0;i<rc;i++) kept[i] = reasons[i];
  return new ModerationResult(true, flagged, kept, false,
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
  return narrateOutingPlan(restaurantName, restaurantAddress, departure, carpoolOptions, transportUrl, returnNote, null);
 }

 /**
  * Same, with the verified travel facts (TravelPlanner.facts). The AI may only repeat those facts:
  * ReplyComposer.gate checks links, RM amounts and groups, TransportGate checks buses, lines, stations,
  * minutes, distances and clock times. A malformed or rejected answer gets ONE retry that names the problem;
  * after that the caller shows the Java-written summary instead (never an empty plan).
  * Precondition: departure is a validated label. Postcondition: ok=true only for text that passed both gates.
  */
 public OutingPlanResult narrateOutingPlan(String restaurantName, String restaurantAddress, String departure,
                                           String[][] carpoolOptions, String transportUrl, String returnNote, String[] travelFacts) {
  if(!isEnabled()) return new OutingPlanResult(false, null, null, true, "AI is not configured. See the structured plan sections below.");
  StringBuilder sb = new StringBuilder();
  sb.append("Destination: ").append(restaurantName).append(" (").append(restaurantAddress).append(")\n");
  sb.append("Intended departure: ").append(departure).append("\n");
  sb.append("Verified compatible carpool groups (Java-validated):\n");
  if(carpoolOptions==null || carpoolOptions.length==0) sb.append("- none currently open\n");
  else for(String[] o:carpoolOptions) sb.append("- ").append(o[0]).append(" — ").append(o[1]).append("\n");
  if(travelFacts!=null && travelFacts.length>0) {
   sb.append("Verified travel facts (estimates, Java-computed):\n");
   for(String f:travelFacts) sb.append("- ").append(f).append("\n");
  }
  sb.append("Public transport link: ").append(transportUrl).append("\n");
  if(returnNote!=null) sb.append("Return requirement: ").append(returnNote).append("\n");
  String data = sb.toString();
  String problem = null, narrative = null;
  JsonText.Value node = null;
  for(int attempt=0; attempt<2; attempt++) {
   String prompt = data+"\n"+PLANNER_PROMPT
    + (problem==null ? "" : "\nYour previous answer was rejected ("+problem+"). Use ONLY the verified facts above, word for word for names and numbers.");
   String raw;
   try { raw = ask(prompt); }
   catch(RuntimeException e) { return new OutingPlanResult(false, null, null, true, AIServiceException.studentReason(e)+". The checked details below are complete."); }
   node = parseJson(stripCodeFence(raw));
   if(node==null) { problem = "the answer was not the JSON object asked for"; continue; }
   narrative = waysOf(node); // one row per way, built by Java (the AI often ignores "own line")
   if(narrative==null) narrative = textOf(node,"narrative");
   if(narrative==null || narrative.isBlank() || narrative.length()>1500) { problem = "the narrative was empty or longer than 1500 characters"; continue; }
   // #9 the same grounding gate as the chat (drivers/booking, RM amounts, groups), then the transport gate
   problem = com.foodnotfound.service.assistant.ReplyComposer.gate(narrative, data, null, false);
   if(problem==null) problem = TransportGate.check(narrative, data);
   if(problem==null) break;
   org.slf4j.LoggerFactory.getLogger(InterpretationService.class).info("Outing narrative rejected ({}), attempt {}", problem, attempt+1);
  }
  if(problem!=null) {
   if(problem.startsWith("the answer was not")) return new OutingPlanResult(false, null, null, true, "AI returned malformed JSON. See the structured sections.");
   if(problem.startsWith("the narrative")) return new OutingPlanResult(false, null, null, true, "AI narrative failed validation. See the structured sections.");
   return new OutingPlanResult(false, null, null, true, "The AI text mentioned something that isn't in the verified data, so it was discarded. See the structured sections.");
  }
  JsonText.Value unresolved = node.get("unresolved");
  String[] items = new String[8]; int ic = 0;
  if(unresolved.isArray())
   for(int i=0;i<Math.min(unresolved.size(),8);i++) {
    String u = unresolved.at(i).text(null);
    if(u!=null && !u.isBlank() && u.length()<=300) items[ic++] = u.trim();
   }
  String[] kept = new String[ic];
  for(int i=0;i<ic;i++) kept[i] = items[i];
  return new OutingPlanResult(true, narrative, kept, false, "AI presented your plan from verified data.");
 }

 // === Module 5: Personal Preference Memory (P2) — framework doc §3.5 ===
 /**
  * Rule-based, no model training (doc: "simple rule-based preference weights").
  * This module is pure Java; it extracts preferences from the user's own food
  * searches with keyword rules, stores ONLY user-approved entries, and keeps
  * them in preferences.txt. AI interpretation is optional and never required.
  */
 public record PreferenceExtraction(boolean ok, String cuisine, Double maxBudget, Double minRating) {}
 public String[][] extractPreferenceRuleBased(String text) {
  if(text==null) return new String[0][];
  String[][] found = new String[3][]; int n = 0;
  String cuisine = CuisineDirectory.findCuisineInText(text); // #63 known cuisines only
  if(cuisine!=null) found[n++] = new String[]{"cuisine", cuisine};
  String lower = text.toLowerCase();
  java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?<![a-z0-9])rm\\s?(\\d{1,3})(?![\\d])").matcher(lower);
  if(m.find()) found[n++] = new String[]{"maxBudget", m.group(1)};
  java.util.regex.Matcher r = java.util.regex.Pattern.compile("(\\d(\\.\\d)?)\\s?(star|stars)").matcher(lower);
  if(r.find()) found[n++] = new String[]{"minRating", r.group(1)};
  String[][] out = new String[n][];
  for(int i=0;i<n;i++) out[i] = found[i];
  return out;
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
  Present this dining-trip plan for a university student in short, plain sentences.
  Write each way of getting there in its own field, at most 2 short sentences (about 30 words) each.
  You are presenting VERIFIED data provided to you; you must not invent restaurants, times,
  routes, or availability, and you must never claim a ride, a route, or a return trip is
  confirmed — joining a carpool group always requires the student's own confirmation.
  Transport rules (answers that break them are discarded):
  - Name a bus number, train line, station, minutes, kilometres or a clock time ONLY if it appears
    in the verified facts, written the same way. Otherwise say "the UM bus" or "the train".
  - Times and fares are estimates: say "about" and never present them as live or exact.
  - Recommend in the student's order: a ride in this app first (same drop-off is best), then public
    transport (UM bus, then Moovit for live times), then driving (Waze). Mention SAPU, Drive2U or Grab
    only as backups for sharing.
  - Do not invent transfers, platforms, exits or walking directions.
  Answer with ONLY a JSON object:
  {"ride": string, "transit": string, "drive": string, "unresolved": [string]}
  - ride: a ride in this app (an open group, or that none is open yet; SAPU/Drive2U/Grab backups here).
  - transit: the best bus or train way, with its time and fare.
  - drive: driving, cycling or a solo Grab. Use "" for a way with no verified facts.
  - unresolved: at most 3 items still for the student to do, each under 12 words, speaking to
    "you" (e.g. "Join or start a ride", "Last train back is about 11:55 pm"). Empty array if none.""";

 private FoodDiscoveryResult foodFallback(String message) {
  return new FoodDiscoveryResult(false, null, null, true, message);
 }

 private static boolean containsAny(String text, String[] categories) {
  String lower = text.toLowerCase();
  for(String c:categories) if(lower.contains(c)) return true;
  return false;
 }

 /** #97 our own parser; null when the AI's text isn't valid JSON (→ manual fallback). */
 private static JsonText.Value parseJson(String s) { return JsonText.parseObjectLenient(s); } // tolerates prose around the JSON

 /** "ride" / "transit" / "drive" fields → "Ride: …\nBy bus or train: …\nDriving: …" (null when none given). */
 private static String waysOf(JsonText.Value node) {
  String[][] ways = {{"ride", "Ride: "}, {"transit", "By bus or train: "}, {"drive", "Driving: "}};
  StringBuilder b = new StringBuilder();
  for(String[] w : ways) {
   String t = textOf(node, w[0]);
   if(t!=null) b.append(b.length()==0 ? "" : "\n").append(w[1]).append(t.replace('\n', ' '));
  }
  return b.length()==0 ? null : b.toString();
 }

 private static String textOf(JsonText.Value node, String field) {
  JsonText.Value v = node.get(field);
  if(v.isAbsent() || v.text().isBlank()) return null;
  return v.text().trim();
 }

 private static Double numOf(JsonText.Value node, String field) {
  JsonText.Value v = node.get(field);
  if(v.isAbsent()) return null;
  try { double d = Double.parseDouble(v.text().trim()); return Double.isFinite(d) ? d : null; } catch(NumberFormatException e) { return null; }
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
