package com.foodnotfound.controller;

import com.foodnotfound.service.ActivityLog;
import com.foodnotfound.service.AuthManager;
import com.foodnotfound.service.RestaurantManager;
import com.foodnotfound.service.SmartService;
import com.foodnotfound.util.TimeUtil;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * The app's memory of the signed-in student and what it offers from it ("food OS"):
 * activity, For you, Why this suits you, You may also like, the one nudge for a screen, the inbox, group picks
 * and the usual-return hint. Every answer comes from Java rules on real records; nothing here calls the AI.
 * With "Use my history to personalise" off, nothing is recorded and the personal parts come back empty.
 */
@RestController
@RequestMapping("/api/me")
public class MeController {
 /** What the browser may record. Dismiss, snooze and done go through /nudge/dismiss and /nudge/done. */
 private static final String[] CLIENT_KINDS = {ActivityLog.VIEW, ActivityLog.SAVE, ActivityLog.SEARCH};

 public record ActivityBody(String kind, String restaurantId, String area, String detail) {}
 public record PlanBody(String area, String restaurantId, String departureDateTime, String returnNote) {}
 public record NudgeBody(String key, Boolean forever) {}
 public record Recorded(boolean recorded) {}
 public record NudgeView(SmartService.Nudge nudge) {}
 public record HintView(SmartService.PlanHint hint) {}

 private final ActivityLog log;
 private final SmartService smart;
 private final AuthManager auth;
 private final RestaurantManager restaurants;

 public MeController(ActivityLog log, SmartService smart, AuthManager auth, RestaurantManager restaurants) {
  this.log = log; this.smart = smart; this.auth = auth; this.restaurants = restaurants;
 }

 /**
  * POST /api/me/activity: a restaurant opened or saved, or a search.
  * Postcondition: recorded=false (and nothing stored) for guests or with personalising off.
  */
 @PostMapping("/activity")
 public Recorded record(@RequestHeader(value="Authorization", required=false) String authorization, @RequestBody ActivityBody body) {
  String me = auth.optionalUser(authorization);
  if(body==null || !clientKind(body.kind())) throw new IllegalArgumentException("kind must be view, save or search");
  if(me==null || !smart.personalises(me)) return new Recorded(false);
  String rid = body.restaurantId()==null || body.restaurantId().isBlank() ? null : body.restaurantId().strip();
  if(rid!=null && restaurants.getById(rid)==null) throw new IllegalArgumentException("Unknown restaurant");
  if(!ActivityLog.SEARCH.equals(body.kind()) && rid==null) throw new IllegalArgumentException("restaurantId is required");
  if(ActivityLog.SEARCH.equals(body.kind()) && (body.detail()==null || body.detail().isBlank())) return new Recorded(false);
  log.record(me, body.kind(), rid, body.area(), ActivityLog.SEARCH.equals(body.kind()) ? body.detail() : null);
  return new Recorded(true);
 }

 /** POST /api/me/plan: a trip was planned (area, time, optional restaurant and return note). */
 @PostMapping("/plan")
 public Recorded plan(@RequestHeader(value="Authorization", required=false) String authorization, @RequestBody PlanBody body) {
  String me = auth.optionalUser(authorization);
  if(body==null || body.area()==null || body.area().isBlank()) throw new IllegalArgumentException("area is required");
  if(TimeUtil.parseOrNull(body.departureDateTime())==null) throw new IllegalArgumentException("departureDateTime must look like 2026-12-06T19:00");
  if(me==null || !smart.personalises(me)) return new Recorded(false);
  String rid = body.restaurantId()==null || body.restaurantId().isBlank() || restaurants.getById(body.restaurantId().strip())==null
   ? null : body.restaurantId().strip();
  log.record(me, ActivityLog.PLAN, rid, body.area(), SmartService.planDetail(body.departureDateTime().substring(0, 16), body.returnNote()));
  return new Recorded(true);
 }

 /** GET /api/me/activity: everything the app remembers about you (Settings → See my activity). */
 @GetMapping("/activity")
 public ActivityLog.Event[] activity(@RequestHeader(value="Authorization", required=false) String authorization) {
  return log.forStudent(auth.requireUser(authorization));
 }

 /** DELETE /api/me/activity: "Clear my activity". Tastes and saved places stay (they're in My tastes). */
 @DeleteMapping("/activity")
 public Map<String, Integer> clear(@RequestHeader(value="Authorization", required=false) String authorization) {
  return Map.of("removed", log.deleteForUser(auth.requireUser(authorization)));
 }

 @GetMapping("/for-you")
 public SmartService.ForYou forYou(@RequestHeader(value="Authorization", required=false) String authorization) {
  return smart.forYou(auth.optionalUser(authorization), 6);
 }

 @GetMapping("/suits/{restaurantId}")
 public SmartService.Suits suits(@RequestHeader(value="Authorization", required=false) String authorization, @PathVariable String restaurantId) {
  return smart.suits(auth.optionalUser(authorization), restaurantId);
 }

 /** Guests get it too (without the taste part). */
 @GetMapping("/also-like/{restaurantId}")
 public SmartService.Pick[] alsoLike(@RequestHeader(value="Authorization", required=false) String authorization, @PathVariable String restaurantId) {
  return smart.alsoLike(auth.optionalUser(authorization), restaurantId, 4);
 }

 /** GET /api/me/nudge?context=details:R00930 → {"nudge":null} most of the time. */
 @GetMapping("/nudge")
 public NudgeView nudge(@RequestHeader(value="Authorization", required=false) String authorization, @RequestParam(required=false) String context) {
  String me = auth.optionalUser(authorization);
  return new NudgeView(me==null ? null : smart.nudge(me, context));
 }

 /** "Not now" (forever=false: hidden for a day) or "Don't suggest this" (forever=true). */
 @PostMapping("/nudge/dismiss")
 public Recorded dismiss(@RequestHeader(value="Authorization", required=false) String authorization, @RequestBody NudgeBody body) {
  String me = auth.requireUser(authorization);
  String key = nudgeKey(body);
  log.record(me, Boolean.TRUE.equals(body.forever()) ? ActivityLog.DISMISS : ActivityLog.SNOOZE, null, null, key);
  return new Recorded(true);
 }

 /** The nudge was acted on (joined, added, rated): never shown again. */
 @PostMapping("/nudge/done")
 public Recorded done(@RequestHeader(value="Authorization", required=false) String authorization, @RequestBody NudgeBody body) {
  log.record(auth.requireUser(authorization), ActivityLog.DONE, null, null, nudgeKey(body));
  return new Recorded(true);
 }

 @GetMapping("/inbox")
 public SmartService.InboxItem[] inbox(@RequestHeader(value="Authorization", required=false) String authorization) {
  return smart.inbox(auth.requireUser(authorization));
 }

 @GetMapping("/group-picks/{groupId}")
 public SmartService.Pick[] groupPicks(@RequestHeader(value="Authorization", required=false) String authorization, @PathVariable String groupId) {
  return smart.groupPicks(auth.requireUser(authorization), groupId, 3);
 }

 @GetMapping("/plan-hint")
 public HintView planHint(@RequestHeader(value="Authorization", required=false) String authorization, @RequestParam(required=false) String area) {
  String me = auth.optionalUser(authorization);
  return new HintView(me==null ? null : smart.planHint(me, area));
 }

 private static boolean clientKind(String kind) {
  for(String k : CLIENT_KINDS) if(k.equals(kind)) return true;
  return false;
 }
 private static String nudgeKey(NudgeBody body) {
  if(body==null || body.key()==null || body.key().isBlank() || body.key().length()>100) throw new IllegalArgumentException("key is required");
  return body.key().strip();
 }
}
