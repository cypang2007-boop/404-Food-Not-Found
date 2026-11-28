package com.foodnotfound.controller;

import com.foodnotfound.model.ErrorResponse;
import com.foodnotfound.service.InterpretationService;
import com.foodnotfound.service.PreferenceManager;
import com.foodnotfound.service.ReviewManager;
import com.foodnotfound.service.CarpoolManager;
import com.foodnotfound.model.CarpoolGroup;
import com.foodnotfound.model.Review;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * AI endpoints for all modules (framework doc §4: one central service).
 * AI only proposes/analyses; the managers stay authoritative. Every endpoint
 * degrades to a manual-fallback response rather than an error when the AI
 * is unavailable — the manual UI path always works.
 */
@RestController @RequestMapping("/api/ai")
public class AiController {
 private final InterpretationService ai;
 private final PreferenceManager preferences;
 private final ReviewManager reviewManager;
 private final CarpoolManager carpoolManager;

 public AiController(InterpretationService ai, PreferenceManager preferences,
                     ReviewManager reviewManager, CarpoolManager carpoolManager) {
  this.ai = ai; this.preferences = preferences;
  this.reviewManager = reviewManager; this.carpoolManager = carpoolManager;
 }

 // === Module 1: Food Discovery (P0) — framework doc §3.1 ===
 record FoodSearchRequest(String text, String userId) {}
 @PostMapping("/interpret-search")
 public InterpretationService.FoodDiscoveryResult interpretSearch(@RequestBody FoodSearchRequest body) {
  if(body==null || body.text()==null || body.text().isBlank())
   throw new IllegalArgumentException("Text is required");
  InterpretationService.FoodDiscoveryResult r = ai.interpretFoodSearch(body.text());
  // optional preference-memory assist (module 5): fill gaps from user-approved defaults
  if(!r.ok() && body.userId()!=null && !body.userId().isBlank() && r.manualFallback() && r.message()!=null
     && r.message().startsWith("AI needs a bit more information")) {
   String cuisine = preferences.get(body.userId(), "cuisine");
   String budget = preferences.get(body.userId(), "maxBudget");
   if(cuisine!=null || budget!=null) {
    Double b = budget!=null ? Double.valueOf(budget) : null;
    return new InterpretationService.FoodDiscoveryResult(true,
     new InterpretationService.FoodSearchIntent(cuisine, b, null, null, null,null,null),
     null, false, "Filled from your saved preferences — check and adjust before searching.");
   }
  }
  return r;
 }

 // === Module 3: Review Intelligence (P1) — framework doc §3.3 ===
 @GetMapping("/restaurant/{restaurantId}/review-summary")
 public InterpretationService.ReviewSummaryResult reviewSummary(@PathVariable String restaurantId) {
  Review[] reviews = reviewManager.getByRestaurant(restaurantId);
  // only first-party WRITTEN comments count (doc: star-only is not written feedback)
  List<String[]> written = new ArrayList<>();
  for(Review rv:reviews) if(rv.getComment()!=null && !rv.getComment().isBlank()) {
   String user = rv.getUserId()==null ? "anonymous" : rv.getUserId();
   written.add(new String[]{user, rv.getComment()});
  }
  String[][] arr = written.toArray(new String[0][]);
  // Review manager has no restaurant name lookup (Member 2's domain); use the id as label
  return ai.summariseReviews("restaurant "+restaurantId, arr);
 }

 // === Module 4: Outing Planning (P1) — framework doc §3.4 ===
 record OutingPlanRequest(String restaurantId, String restaurantName, String destinationArea,
                          String departureDateTime, String userId, String returnNote) {}
 @PostMapping("/outing-plan")
 public Object outingPlan(@RequestBody OutingPlanRequest body) {
  if(body==null || body.departureDateTime()==null || body.departureDateTime().isBlank())
   throw new IllegalArgumentException("departureDateTime is required");
  try { // validation only: reject unparseable or non-ISO dates before matching
   LocalDateTime.parse(body.departureDateTime(), DateTimeFormatter.ISO_LOCAL_DATE_TIME);
  } catch(java.time.format.DateTimeParseException e) {
   throw new IllegalArgumentException("departureDateTime must be ISO-8601, e.g. 2026-12-02T19:00");
  }
  // Java-verified carpool options for this destination/time
  String dest = body.destinationArea()!=null ? body.destinationArea()
   : (body.restaurantName()!=null ? body.restaurantName() : "");
  CarpoolGroup[] options = dest.isBlank()
   ? new CarpoolGroup[0]
   : carpoolManager.findMatches(dest, body.departureDateTime(), body.userId());
  List<String[]> verified = new ArrayList<>();
  for(CarpoolGroup g:options)
   verified.add(new String[]{g.getDestinationArea()+" ("+g.getMemberCount()+"/"+g.getCapacity()+" members)",
    "departs "+g.getDepartureDateTime()+", status "+g.getStatus()});
  String transportUrl = "https://www.google.com/maps/dir/?api=1&origin="
   + java.net.URLEncoder.encode("University of Malaya", java.nio.charset.StandardCharsets.UTF_8)
   + "&destination=" + java.net.URLEncoder.encode(dest.isEmpty()?"destination":dest, java.nio.charset.StandardCharsets.UTF_8)
   + "&travelmode=transit";
  InterpretationService.OutingPlanResult narrated = ai.narrateOutingPlan(
   body.restaurantName()!=null?body.restaurantName():("restaurant "+body.restaurantId()),
   dest, body.departureDateTime(), verified.toArray(new String[0][]), transportUrl, body.returnNote());
  // always return the verifiable data alongside the narrative (grounding)
  record PlanData(InterpretationService.OutingPlanResult aiResult, CarpoolGroup[] carpoolOptions,
                  String transportUrl, String departureDateTime) {}
  return new PlanData(narrated, options, transportUrl, body.departureDateTime());
 }

 // === Module 5: Personal Preference Memory (P2) — framework doc §3.5 ===
 record PreferenceSaveRequest(String userId, String key, String value) {}
 @GetMapping("/preferences")
 public String[][] getPreferences(@RequestParam String userId) {
  if(userId==null || userId.isBlank()) throw new IllegalArgumentException("userId is required");
  return preferences.getPreferences(userId);
 }
 @PostMapping("/preferences")
 public String[][] savePreference(@RequestBody PreferenceSaveRequest body) {
  if(body==null) throw new IllegalArgumentException("Body is required");
  preferences.save(body.userId(), body.key(), body.value());
  return preferences.getPreferences(body.userId());
 }
 @DeleteMapping("/preferences")
 public String[][] removePreference(@RequestParam String userId, @RequestParam String key) {
  preferences.remove(userId, key);
  return preferences.getPreferences(userId);
 }
 /** Rule-based extraction: suggests preferences from the user's own words; user approves before saving. */
 @PostMapping("/preferences/suggest")
 public InterpretationService.PreferenceExtraction suggestPreferences(@RequestBody FoodSearchRequest body) {
  if(body==null || body.text()==null || body.text().isBlank())
   throw new IllegalArgumentException("Text is required");
  List<String[]> found = ai.extractPreferenceRuleBased(body.text());
  String cuisine=null; Double budget=null;
  for(String[] f:found) {
   if("cuisine".equals(f[0])) cuisine=f[1];
   if("maxBudget".equals(f[0])) budget=Double.valueOf(f[1]);
  }
  return new InterpretationService.PreferenceExtraction(cuisine!=null||budget!=null, cuisine, budget, null);
 }

 // === Module 6: Content Moderation (P2) — framework doc §3.6 ===
 record ModerationRequest(String contentType, String text) {}
 @PostMapping("/moderate")
 public InterpretationService.ModerationResult moderate(@RequestBody ModerationRequest body) {
  if(body==null || body.text()==null || body.text().isBlank())
   throw new IllegalArgumentException("Text is required");
  String type = body.contentType()==null ? "message" : body.contentType();
  if(!type.equals("review") && !type.equals("message"))
   throw new IllegalArgumentException("contentType must be review or message");
  return ai.checkContent(type, body.text());
 }

 @ExceptionHandler({IllegalArgumentException.class, IllegalStateException.class})
 public ResponseEntity<ErrorResponse> badRequest(RuntimeException e) {
  return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(new ErrorResponse(e.getMessage()));
 }
}
