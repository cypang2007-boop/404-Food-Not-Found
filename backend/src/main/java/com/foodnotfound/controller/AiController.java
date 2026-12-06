package com.foodnotfound.controller;

import com.foodnotfound.model.MatchResult;
import com.foodnotfound.model.Restaurant;
import com.foodnotfound.model.Review;
import com.foodnotfound.service.*;
import com.foodnotfound.service.assistant.CarpoolInterpreter;
import com.foodnotfound.service.assistant.PlanSpecialist;
import com.foodnotfound.service.assistant.WhenParser;
import com.foodnotfound.util.AreaDirectory;
import com.foodnotfound.util.ChatRules;
import com.foodnotfound.util.TimeUtil;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;

/**
 * AI endpoints (framework doc §4: one central AI client). AI only proposes/analyses; the managers stay
 * authoritative. Errors use the global ApiExceptionHandler shape {"error","code"} (#49) — no local handlers.
 * #96 plain arrays only.
 */
@RestController @RequestMapping("/api/ai")
public class AiController {
 private final InterpretationService ai;
 private final PreferenceManager preferences;
 private final ReviewManager reviewManager;
 private final RestaurantManager restaurantManager;
 private final CarpoolManager carpoolManager;
 private final AuthManager auth;
 private final CarpoolInterpreter interpreter;
 private final TravelPlanner travelPlanner;
 private final MallDirectory malls;

 public AiController(InterpretationService ai, PreferenceManager preferences, ReviewManager reviewManager,
                     RestaurantManager restaurantManager, CarpoolManager carpoolManager, AuthManager auth,
                     CarpoolInterpreter interpreter, TravelPlanner travelPlanner, MallDirectory malls) {
  this.ai = ai; this.preferences = preferences; this.reviewManager = reviewManager;
  this.restaurantManager = restaurantManager; this.carpoolManager = carpoolManager; this.auth = auth;
  this.interpreter = interpreter;
  this.travelPlanner = travelPlanner; this.malls = malls;
 }

 // === #78 carpool interpretation: prefill only, never creates anything ===
 record TextRequest(String text, String userId) {}
 @PostMapping("/interpret-carpool")
 public CarpoolInterpreter.Result interpretCarpool(@RequestBody TextRequest body) {
  return interpreter.interpret(body==null ? null : body.text());
 }

 // === Module 1: Food Discovery — framework doc §3.1 ===
 @PostMapping("/interpret-search")
 public InterpretationService.FoodDiscoveryResult interpretSearch(@RequestBody TextRequest body,
                                                                  @RequestHeader(value="Authorization", required=false) String authorization) {
  if(body==null || body.text()==null || body.text().isBlank()) throw new IllegalArgumentException("Text is required");
  String user = auth.optionalUser(authorization); // #13 saved preferences only for the signed-in student
  InterpretationService.FoodDiscoveryResult r = ai.interpretFoodSearch(body.text());
  if(!r.ok() && user!=null && r.manualFallback()) {
   String cuisine = preferences.get(user, "cuisine");
   String budget = preferences.get(user, "maxBudget");
   if(cuisine!=null || budget!=null) {
    Double b = budget!=null ? Double.valueOf(budget) : null;
    return new InterpretationService.FoodDiscoveryResult(true,
     new InterpretationService.FoodSearchIntent(cuisine, b, null, null, null, null, null),
     null, false, "Filled from your taste notes (My tastes) — check and adjust before searching.");
   }
  }
  return r;
 }

 // === Module 3: Review Intelligence — framework doc §3.3 ===
 @GetMapping("/restaurant/{restaurantId}/review-summary")
 public InterpretationService.ReviewSummaryResult reviewSummary(@PathVariable String restaurantId) {
  Review[] reviews = reviewManager.getByRestaurant(restaurantId);
  int n = 0; // only first-party WRITTEN comments count (star-only is not written feedback)
  for(Review rv:reviews) if(rv.getComment()!=null && !rv.getComment().isBlank()) n++;
  String[][] written = new String[n][];
  int i = 0;
  for(Review rv:reviews) if(rv.getComment()!=null && !rv.getComment().isBlank())
   written[i++] = new String[]{rv.getUserId()==null ? "anonymous" : rv.getUserId(), rv.getComment()};
  Restaurant r = findRestaurant(restaurantId); // #76 label with the name (Member 2's list, read-only)
  return ai.summariseReviews(r!=null && r.getName()!=null ? r.getName() : "restaurant "+restaurantId, written);
 }

 // === Module 4: Outing Planning — framework doc §3.4 ===
 record OutingPlanRequest(String restaurantId, String restaurantName, String destinationArea,
                          String departureDateTime, String origin, String returnNote, String userId,
                          Integer flexMinutes, String mallId) {}
 /** travel and summary are additive: the three ways there (estimates) and a Java-written summary that is always present. */
 record PlanData(InterpretationService.OutingPlanResult aiResult, MatchResult[] carpoolOptions, String transportUrl,
                 String departureDateTime, String departureLabel, String destinationArea, String origin,
                 TravelPlanner.TravelOptions travel, String summary) {}

 @PostMapping("/outing-plan")
 public PlanData outingPlan(@RequestBody OutingPlanRequest body,
                            @RequestHeader(value="Authorization", required=false) String authorization) {
  if(body==null) throw new IllegalArgumentException("Request body is required");
  String user = auth.optionalUser(authorization);
  if(user!=null) AuthManager.requireSameUser(user, body.userId());
  MallDirectory.Mall mall = body.mallId() == null || body.mallId().isBlank() ? null : malls.find(body.mallId());
  if(mall == null && body.mallId() != null && !body.mallId().isBlank())
   throw new IllegalArgumentException("Choose a mall from the Food view");
  Restaurant restaurant = mall == null ? findRestaurant(body.restaurantId()) : null;
  String name = body.restaurantName()!=null && !body.restaurantName().isBlank() ? body.restaurantName().trim()
   : restaurant!=null ? restaurant.getName() : null;
  // #69 destination required; #70 the area comes from the destination text, then the restaurant's name/address
  String typed = body.destinationArea()==null ? "" : body.destinationArea().trim();
  if(mall==null && typed.isEmpty() && name==null) throw new IllegalArgumentException("Destination is required — type the area, e.g. SS2 or Bangsar");
  String area = mall != null ? CarpoolManager.cleanArea(mall.name() + " (Mall)") : outingArea(typed, name, restaurant);
  // #10 not in the past, ≥ 15 min ahead, ≤ 14 days (same rule as carpools)
  LocalDateTime dep = carpoolManager.validateDeparture(body.departureDateTime());
  String iso = TimeUtil.minutes(dep);
  // #71 origin parameter (default Universiti Malaya)
  String origin = body.origin()==null || body.origin().isBlank() ? PlanSpecialist.DEFAULT_ORIGIN : AreaDirectory.tidy(body.origin());
  if(origin.length()>80 || !AreaDirectory.isSafeText(origin)) throw new IllegalArgumentException("Origin can only use letters, numbers, spaces and - ' . , & / ( ) (max 80)");
  String returnNote = body.returnNote()==null || body.returnNote().isBlank() ? null : body.returnNote().trim();
  if(returnNote!=null && returnNote.length()>200) throw new IllegalArgumentException("Return note is too long (max 200 characters)");

  // flexMinutes: "leaving 7 pm, give or take 1 h" widens the ride search both ways (0–120, default 30)
  MatchResult[] options = carpoolManager.findExplainedMatches(area, iso, body.flexMinutes(), body.flexMinutes(), null, user,
   restaurant!=null ? restaurant.getId() : null); // ranks rides to the same 300 m drop-off first
  String[][] verified = new String[options.length][];
  for(int i=0;i<options.length;i++) {
   MatchResult m = options[i];
   verified[i] = new String[]{m.getGroupId()+" to "+m.getDestinationArea()+" ("+m.getMemberCount()+"/"+m.getCapacity()+" members, "+m.getSeatsLeft()+" seats left)",
    "departs "+WhenParser.label(CarpoolManager.parseDeparture(m.getDepartureDateTime()))+", "+m.getTimeExplanation()+", "+m.getWhyMatched()};
  }
  String transportUrl = mall == null ? PlanSpecialist.mapsLink(origin, area)
   : PlanSpecialist.mapsLink(origin, mall.latitude(), mall.longitude());
  String label = WhenParser.label(dep);
  String place = mall != null ? mall.name() : name != null ? name : area;
  String address = mall != null ? mall.address()
   : restaurant != null && restaurant.getAddress() != null ? restaurant.getAddress() : area + " (area)";
  TravelPlanner.TravelOptions travel = mall != null ? travelPlanner.planMall(mall, area, dep)
   : travelPlanner.plan(restaurant, area, place, dep);
  InterpretationService.OutingPlanResult narrated = ai.narrateOutingPlan(place, address, label+" from "+origin, verified, transportUrl,
   returnNote, travel.facts());
  return new PlanData(narrated, options, transportUrl, iso, label, area, origin, travel, TravelPlanner.summary(travel, options));
 }

 private String outingArea(String typed, String name, Restaurant restaurant) {
  String area = AreaDirectory.findInText(typed);
  if(area==null && name!=null) area = AreaDirectory.findInText(name);
  if(area==null && restaurant!=null) area = AreaDirectory.findInText(restaurant.getAddress());
  if(area!=null) return area;
  if(typed.isEmpty()) throw new IllegalArgumentException("Couldn't tell the area from \""+name+"\" — type the destination area, e.g. SS2");
  return CarpoolManager.cleanArea(typed);
 }

 // === Module 5: Personal Preference Memory — taste notes live in PreferenceController (/api/ai/preferences) ===
 /** Rule-based extraction: suggests preferences from the user's own words; user approves before saving. */
 @PostMapping("/preferences/suggest")
 public InterpretationService.PreferenceExtraction suggestPreferences(@RequestBody TextRequest body) {
  if(body==null || body.text()==null || body.text().isBlank()) throw new IllegalArgumentException("Text is required");
  String cuisine = null; Double budget = null, rating = null;
  for(String[] f:ai.extractPreferenceRuleBased(body.text())) {
   if("cuisine".equals(f[0])) cuisine = f[1];
   if("maxBudget".equals(f[0])) budget = Double.valueOf(f[1]);
   if("minRating".equals(f[0])) rating = Double.valueOf(f[1]);
  }
  return new InterpretationService.PreferenceExtraction(cuisine!=null || budget!=null || rating!=null, cuisine, budget, rating);
 }

 // === Module 6: Moderation — #75 multilingual rules first, AI only as an optional second opinion ===
 record ModerationRequest(String contentType, String text) {}
 public record ModerationOutcome(boolean ok, boolean flagged, String[] reasons, boolean aiUsed, boolean manualFallback, String message) {}
 @PostMapping("/moderate")
 public ModerationOutcome moderate(@RequestBody ModerationRequest body) {
  if(body==null || body.text()==null || body.text().isBlank()) throw new IllegalArgumentException("Text is required");
  if(body.text().length()>2000) throw new IllegalArgumentException("Text is too long (max 2000 characters)");
  String type = body.contentType()==null ? "review" : body.contentType();
  if(!type.equals("review") && !type.equals("message")) throw new IllegalArgumentException("contentType must be review or message");
  String[] rules = ChatRules.flagReasons(body.text()); // EN / BM / 中文 insults and scams, no network
  String personal = ChatRules.personalInfoKind(body.text());
  int n = rules.length + (personal!=null ? 1 : 0);
  if(n>0) {
   String[] reasons = new String[n];
   for(int i=0;i<rules.length;i++) reasons[i] = rules[i];
   if(personal!=null) reasons[n-1] = "personal-info-exposure ("+personal+")";
   return new ModerationOutcome(true, true, reasons, false, false, "Flagged for human review by the built-in rules — no action has been taken.");
  }
  if(!ai.isEnabled()) return new ModerationOutcome(true, false, new String[0], false, false, "No concerns found by the built-in rules (AI second opinion not configured).");
  InterpretationService.ModerationResult second = ai.checkContent(type, body.text());
  if(second.manualFallback()) return new ModerationOutcome(true, false, new String[0], false, true, "No concerns found by the built-in rules (the AI second opinion was unavailable).");
  return new ModerationOutcome(true, second.flagged(), second.reasons(), true, false,
   second.flagged() ? "The built-in rules found nothing, but an AI second opinion flagged it for human review — no action has been taken."
                    : "No concerns found by the built-in rules or the AI second opinion.");
 }

 // ---------- helpers ----------
 private Restaurant findRestaurant(String id) {
  if(id==null || id.isBlank()) return null;
  for(Restaurant r:restaurantManager.getAll()) if(id.equals(r.getId())) return r;
  return null;
 }
}
