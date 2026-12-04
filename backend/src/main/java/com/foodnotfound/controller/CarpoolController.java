package com.foodnotfound.controller;
import com.foodnotfound.model.*;
import com.foodnotfound.service.*;
import com.foodnotfound.util.JsonText;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

/**
 * Carpool HTTP API (contract §4). #1/#2 the acting user always comes from the Bearer token;
 * a different userId in the body/param → 403 NOT_YOU. Errors are shaped by ApiExceptionHandler (#49).
 * #12 public endpoints return MatchResult/GroupSummary (no member IDs); GET /all was removed.
 */
@RestController @RequestMapping("/api/carpools")
public class CarpoolController {
 private final CarpoolManager carpoolManager;
 private final ChatManager chatManager;
 private final AuthManager auth;
 private final RideWatches watches;
 public CarpoolController(CarpoolManager cm, ChatManager chat, AuthManager auth, RideWatches watches) {
  carpoolManager=cm; chatManager=chat; this.auth=auth; this.watches=watches;
 }

 public record MembersView(String groupId, String creatorId, String[] members) {}
 public record ReportResult(boolean ok, String reportId) {}

 // ---------- public (token optional) ----------
 @GetMapping
 public GroupSummary[] openGroups() {
  CarpoolGroup[] open = carpoolManager.getOpenGroups();
  GroupSummary[] out = new GroupSummary[open.length];
  for(int i=0;i<open.length;i++) out[i]=GroupSummary.of(open[i], carpoolManager.fareEstimate(open[i]), null, null, carpoolManager.restaurantName(open[i]));
  return out;
 }

 /**
  * v3 rides board (public). A valid token only flags my groups mine:true (they are not hidden); without one
  * mine is null. Bad day/from/to/area → 400.
  */
 @GetMapping("/board")
 public RidesBoard board(@RequestHeader(value="Authorization", required=false) String authHeader,
                         @RequestParam(required=false) String area, @RequestParam(required=false) String day,
                         @RequestParam(required=false) String from, @RequestParam(required=false) String to,
                         @RequestParam(required=false) String restaurantId, @RequestParam(required=false) String pickup) {
  return carpoolManager.board(area, day, from, to, auth.optionalUser(authHeader), restaurantId, pickup);
 }

 @GetMapping("/matches")
 public MatchResult[] matches(@RequestHeader(value="Authorization", required=false) String authHeader,
                              @RequestParam String destinationArea, @RequestParam String departureDateTime,
                              @RequestParam(required=false) Integer flexBeforeMinutes,
                              @RequestParam(required=false) Integer flexAfterMinutes,
                              @RequestParam(required=false) String pickupPoint,
                              @RequestParam(required=false) String restaurantId,
                              @RequestParam(required=false) String userId) {
  String me = auth.optionalUser(authHeader); // only used to hide my own groups
  if(me!=null) AuthManager.requireSameUser(me, userId);
  return carpoolManager.findExplainedMatches(destinationArea, departureDateTime, flexBeforeMinutes, flexAfterMinutes,
   pickupPoint, me, restaurantId);
 }

 // ---------- protected ----------
 @PostMapping @ResponseStatus(HttpStatus.CREATED)
 public GroupView create(@RequestHeader(value="Authorization", required=false) String authHeader, @RequestBody CarpoolRequest body) {
  String me = auth.requireUser(authHeader);
  AuthManager.requireSameUser(me, body.getUserId());
  body.setUserId(me);
  requireMeetingPoint(body.getPickupPoint());
  return view(carpoolManager.createGroup(body, Boolean.TRUE.equals(body.getForce())));
 }

 /**
  * A new ride must say where the Grab picks everyone up, e.g. KK8 (one meeting point per ride; riders from
  * other colleges come to it or agree a new one in chat). Older rides without one still load and show "not set".
  * Precondition: none. Postcondition: returns normally only when the text is not blank.
  */
 private static void requireMeetingPoint(String pickupPoint) {
  if(pickupPoint==null || pickupPoint.isBlank())
   throw new IllegalArgumentException("Pick a meeting point, e.g. KK8 or Main Gate: it's where the Grab picks everyone up");
 }

 @GetMapping("/groups")
 public GroupView[] myGroups(@RequestHeader(value="Authorization", required=false) String authHeader,
                             @RequestParam(required=false) String userId) {
  String me = auth.requireUser(authHeader);
  AuthManager.requireSameUser(me, userId);
  CarpoolGroup[] mine = carpoolManager.getGroupsFor(me);
  GroupView[] out = new GroupView[mine.length];
  for(int i=0;i<mine.length;i++) out[i]=view(mine[i]);
  return out;
 }

 @GetMapping("/groups/{id}")
 public GroupView group(@RequestHeader(value="Authorization", required=false) String authHeader, @PathVariable String id) {
  String me = auth.requireUser(authHeader);
  return view(carpoolManager.getGroupFor(id, me));
 }

 // ---------- rides plan #7: "Tell me when someone goes" (signed in; your own alerts only) ----------
 public record WatchView(String area, String day, String from, String to) {}
 public record WatchBody(String area, String day, String from, String to) {}

 @GetMapping("/watches")
 public WatchView[] myWatches(@RequestHeader(value="Authorization", required=false) String authHeader) {
  RideWatches.Watch[] mine = watches.forStudent(auth.requireUser(authHeader));
  WatchView[] out = new WatchView[mine.length];
  for(int i=0;i<mine.length;i++) out[i] = new WatchView(mine[i].area(), mine[i].day(), mine[i].from(), mine[i].to());
  return out;
 }

 @PostMapping("/watches")
 public WatchView addWatch(@RequestHeader(value="Authorization", required=false) String authHeader, @RequestBody WatchBody body) {
  String me = auth.requireUser(authHeader);
  if(body==null) throw new IllegalArgumentException("area and day are required");
  RideWatches.Watch w = watches.add(me, body.area(), body.day(), body.from(), body.to());
  return new WatchView(w.area(), w.day(), w.from(), w.to());
 }

 @DeleteMapping("/watches")
 public ReportResult removeWatch(@RequestHeader(value="Authorization", required=false) String authHeader,
                                 @RequestParam String area, @RequestParam String day,
                                 @RequestParam(required=false) String from, @RequestParam(required=false) String to) {
  return new ReportResult(watches.remove(auth.requireUser(authHeader), area, day, from, to), null);
 }

 @GetMapping("/{id}/members")
 public MembersView members(@RequestHeader(value="Authorization", required=false) String authHeader, @PathVariable String id) {
  String me = auth.requireUser(authHeader);
  GroupView v = view(carpoolManager.getGroupFor(id, me));
  return new MembersView(v.groupId(), v.creatorId(), v.memberUserIds());
 }

 @PostMapping("/{id}/join")
 public GroupView join(@RequestHeader(value="Authorization", required=false) String authHeader, @PathVariable String id,
                       @RequestBody(required=false) MembershipRequest body) {
  String me = actor(authHeader, body==null?null:body.getUserId());
  return view(carpoolManager.join(id, me));
 }

 @PostMapping("/{id}/leave")
 public GroupView leave(@RequestHeader(value="Authorization", required=false) String authHeader, @PathVariable String id,
                        @RequestBody(required=false) MembershipRequest body) {
  String me = actor(authHeader, body==null?null:body.getUserId());
  return view(carpoolManager.leave(id, me));
 }

 @PatchMapping("/{id}")
 public GroupView edit(@RequestHeader(value="Authorization", required=false) String authHeader, @PathVariable String id,
                       @RequestBody GroupEditBody body) {
  String me = actor(authHeader, body.getUserId());
  if(body.getPickupPoint()!=null) requireMeetingPoint(body.getPickupPoint()); // change it, but never remove it
  return view(carpoolManager.edit(id, me, body.getDepartureDateTime(), body.getPreferredGroupSize(),
   body.getPickupPoint(), body.getReturnBy(), body.getMeetNote()));
 }

 @PostMapping("/{id}/remove")
 public GroupView remove(@RequestHeader(value="Authorization", required=false) String authHeader, @PathVariable String id,
                         @RequestBody MembershipRequest body) {
  String me = actor(authHeader, body.getUserId());
  return view(carpoolManager.removeMember(id, me, body.getMemberId()));
 }

 @PostMapping("/{id}/report")
 public ReportResult report(@RequestHeader(value="Authorization", required=false) String authHeader, @PathVariable String id,
                            @RequestBody ReportBody body) {
  String me = actor(authHeader, body.getUserId());
  return new ReportResult(true, chatManager.report(id, me, body.getReportedUserId(), body.getMessageId(), body.getReason()));
 }

 /**
  * v3 fare split: {"total": 18.40} records the real Grab fare (members only), {"total": null} clears it.
  * The body is read with our own JsonText (#97) so a missing "total" (400) differs from an explicit null (clear).
  */
 @PostMapping("/{id}/fare")
 public GroupView fare(@RequestHeader(value="Authorization", required=false) String authHeader, @PathVariable String id,
                       @RequestBody(required=false) String body) {
  String me = auth.requireUser(authHeader);
  String usage = "Send {\"total\": 18.40}, or {\"total\": null} to clear the fare";
  JsonText.Value v = body==null ? null : JsonText.parseOrNull(body);
  if(v==null || !v.isObject()) throw new IllegalArgumentException(usage);
  AuthManager.requireSameUser(me, v.get("userId").isString() ? v.get("userId").text() : null);
  JsonText.Value total = v.get("total");
  Integer cents;
  if(total.isMissing()) throw new IllegalArgumentException(usage);
  else if(total.isNull()) cents = null;
  else if(total.isNumber() || total.isString()) cents = CarpoolManager.parseFareCents(total.text());
  else throw new IllegalArgumentException("Fare must be a number like 18.40");
  return view(carpoolManager.setFare(id, me, cents));
 }

 /** Ride back together: {"riding": true} = riding back with the group, false = making my own way. Members only. */
 @PostMapping("/{id}/ride-back")
 public GroupView rideBack(@RequestHeader(value="Authorization", required=false) String authHeader, @PathVariable String id,
                           @RequestBody(required=false) String body) {
  String me = auth.requireUser(authHeader);
  JsonText.Value v = body==null ? null : JsonText.parseOrNull(body);
  if(v==null || !v.isObject() || !v.get("riding").isBool())
   throw new IllegalArgumentException("Send {\"riding\": true} or {\"riding\": false}");
  return view(carpoolManager.setRideBack(id, me, v.get("riding").asBool(false)));
 }

 /** The ride-back fare: {"total": 18.40}, or {"total": null} to clear. Split among the members riding back. */
 @PostMapping("/{id}/back-fare")
 public GroupView backFare(@RequestHeader(value="Authorization", required=false) String authHeader, @PathVariable String id,
                           @RequestBody(required=false) String body) {
  String me = auth.requireUser(authHeader);
  String usage = "Send {\"total\": 18.40}, or {\"total\": null} to clear the fare";
  JsonText.Value v = body==null ? null : JsonText.parseOrNull(body);
  if(v==null || !v.isObject()) throw new IllegalArgumentException(usage);
  JsonText.Value total = v.get("total");
  Integer cents;
  if(total.isMissing()) throw new IllegalArgumentException(usage);
  else if(total.isNull()) cents = null;
  else if(total.isNumber() || total.isString()) cents = CarpoolManager.parseFareCents(total.text());
  else throw new IllegalArgumentException("Fare must be a number like 18.40");
  return view(carpoolManager.setBackFare(id, me, cents));
 }

 @GetMapping("/{id}/messages")
 public GroupMessage[] messages(@RequestHeader(value="Authorization", required=false) String authHeader, @PathVariable String id,
                                @RequestParam(required=false) String after, @RequestParam(required=false) String userId) {
  String me = actor(authHeader, userId);
  return chatManager.getMessages(id, me, after);
 }

 @PostMapping("/{id}/messages")
 public GroupMessage send(@RequestHeader(value="Authorization", required=false) String authHeader, @PathVariable String id,
                          @RequestBody MessageBody body) {
  String me = actor(authHeader, body.getUserId());
  return chatManager.send(id, me, body.getText(), Boolean.TRUE.equals(body.getAllowPersonalInfo()));
 }

 private String actor(String authHeader, String claimedUserId) {
  String me = auth.requireUser(authHeader);
  AuthManager.requireSameUser(me, claimedUserId);
  return me;
 }

 private GroupView view(CarpoolGroup g) {
  return carpoolManager.view(g, chatManager.countFor(g.getGroupId()), chatManager.lastMessageIdFor(g.getGroupId()));
 }
}
