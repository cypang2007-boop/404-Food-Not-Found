package com.foodnotfound.controller;

import com.foodnotfound.model.CarpoolGroup;
import com.foodnotfound.model.Feedback;
import com.foodnotfound.model.Restaurant;
import com.foodnotfound.service.*;
import org.springframework.web.bind.annotation.*;


/**
 * The admin screen's API (admins only, from the one admin list in AdminAccess).
 * <ul>
 *  <li>Place reports ("Report a problem" on a restaurant): handled, not a problem, or hide the place from search.</li>
 *  <li>People reports (from ride chats): dismiss, warn, mute in ride chats, or suspend the account.</li>
 *  <li>Active mutes and suspensions (lift early), hidden places (show again), and the action log.</li>
 * </ul>
 * Privacy: admins see the reported message and the two messages before and after it, never a whole chat.
 * The reporter is told only that their report was reviewed; the reported person never learns who reported them.
 */
@RestController @RequestMapping("/api/admin")
public class AdminDeskController {
 private final AdminAccess admins;
 private final AuthManager auth;
 private final ModerationDesk desk;
 private final ChatManager chats;
 private final CarpoolManager carpools;
 private final FeedbackManager feedback;
 private final RestaurantManager restaurants;
 private BusReports busReports;
 @org.springframework.beans.factory.annotation.Autowired(required = false)
 public void setBusReports(BusReports b) { this.busReports = b; }

 public AdminDeskController(AdminAccess admins, AuthManager auth, ModerationDesk desk, ChatManager chats,
                            CarpoolManager carpools, FeedbackManager feedback, RestaurantManager restaurants) {
  this.admins = admins; this.auth = auth; this.desk = desk; this.chats = chats;
  this.carpools = carpools; this.feedback = feedback; this.restaurants = restaurants;
 }

 public record Person(String studentId, String name, boolean admin, int pastSanctions, String mutedUntil, String suspendedUntil) {}
 public record Line(String messageId, String senderId, String name, String text, String sentAt, boolean reported) {}
 public record PeopleReport(String reportId, String at, String ride, Person reporter, Person reported, String reason,
                            String message, Line[] context, String decision, String decidedBy, String decidedAt) {}
 public record PlaceReport(String feedbackId, String at, String restaurantId, String restaurantName, String area,
                           String reason, Person reporter, boolean hidden) {}
 public record HiddenPlace(String restaurantId, String name, String area) {}
 public record ActiveSanction(Person person, String type, String until, String by, String reportId) {}
 public record Summary(int placeReports, int peopleReports, int active, int busReports) {}
 public record Action(String action, Integer days, String note) {}

 /** Is the signed-in student an admin? (guests: false). The app shows the Admin button only then. */
 public record AdminFlag(boolean admin) {}
 public record Lifted(boolean lifted) {}
 public record Shown(boolean shown) {}
 public record Result(String result) {}
 public record LiftBody(String type) {}
 @GetMapping("/me")
 public AdminFlag me(@RequestHeader(value = "Authorization", required = false) String authorization) {
  return new AdminFlag(admins.isAdmin(auth.optionalUser(authorization)));
 }

 /** Counts for the Admin button's badge. */
 @GetMapping("/summary")
 public Summary summary(@RequestHeader(value = "Authorization", required = false) String authorization) {
  admins.requireAdmin(authorization);
  int people = 0;
  for (ChatManager.ChatReport r : chats.listReports()) if (desk.decisionOf(r.reportId()) == null) people++;
  return new Summary(feedback.getInbox(adminOf(authorization)).length, people, desk.active().length, busReports == null ? 0 : busReports.openCount());
 }

 // ================= people reports =================
 /** Undecided reports first (newest first), then the last 30 decided ones. */
 @GetMapping("/people-reports")
 public PeopleReport[] peopleReports(@RequestHeader(value = "Authorization", required = false) String authorization) {
  admins.requireAdmin(authorization);
  ChatManager.ChatReport[] all = chats.listReports();
  PeopleReport[] out = new PeopleReport[all.length]; int n = 0, decided = 0;
  for (ChatManager.ChatReport r : all) if (desk.decisionOf(r.reportId()) == null) out[n++] = view(r);
  for (ChatManager.ChatReport r : all) if (desk.decisionOf(r.reportId()) != null && decided++ < 30) out[n++] = view(r);
  return java.util.Arrays.copyOf(out, n);
 }

 /**
  * Precondition: action is dismiss, warn, mute or suspend; days 1–90 for mute/suspend (default 7).
  * Postcondition: the decision is recorded and logged; the reporter and (except dismiss) the reported student get a note.
  */
 @PostMapping("/people-reports/{reportId}")
 public PeopleReport decidePeople(@PathVariable String reportId, @RequestBody Action body,
                                  @RequestHeader(value = "Authorization", required = false) String authorization) {
  String admin = adminOf(authorization);
  ChatManager.ChatReport r = findReport(reportId);
  String action = body == null || body.action() == null ? "" : body.action().trim().toLowerCase(java.util.Locale.ROOT);
  int days = body == null || body.days() == null ? 7 : body.days();
  String who = r.reportedId();
  boolean aboutPerson = who != null && !who.isBlank();
  switch (action) {
   case "dismiss" -> { }
   case "warn", "mute", "suspend" -> {
    if (!aboutPerson) throw new IllegalArgumentException("This report doesn't name a person, so only Dismiss is possible");
    if (who.equals(admin)) throw new IllegalArgumentException("You can't act on a report about yourself; ask another admin");
    if (admins.isAdmin(who) && !"warn".equals(action)) throw new IllegalArgumentException("Admins can't mute or suspend another admin; talk to the team");
   }
   default -> throw new IllegalArgumentException("Action must be dismiss, warn, mute or suspend");
  }
  if (desk.decisionOf(r.reportId()) != null) throw new ConflictException("ALREADY_DECIDED", "Another admin already dealt with this report");
  if (!"dismiss".equals(action) && !"warn".equals(action) && (days < 1 || days > 90)) throw new IllegalArgumentException("Days must be 1–90");
  desk.decide(admin, r.reportId(), action, body == null ? null : body.note());
  switch (action) {
   case "warn" -> desk.notify(who, "A team admin reviewed a report about your messages in a ride chat. Please keep ride chats friendly "
    + "and respectful. More reports can lead to a mute or a suspension.");
   case "mute" -> {
    ModerationDesk.Sanction s = desk.sanction(admin, who, ModerationDesk.MUTE, days, r.reportId());
    desk.notify(who, "You can't send messages in ride chats until " + label(s.until()) + ". A team admin muted you after reviewing "
     + "a report about your messages. You can still join and leave rides.");
   }
   case "suspend" -> {
    ModerationDesk.Sanction s = desk.sanction(admin, who, ModerationDesk.SUSPEND, days, r.reportId());
    desk.notify(who, "Your account was suspended until " + label(s.until()) + " after the team admins reviewed a report about your "
     + "messages in a ride chat. Please keep ride chats friendly and respectful.");
   }
   default -> { }
  }
  desk.notify(r.reporterId(), "Thanks for your report (" + r.reportId() + "). A team admin has reviewed it.");
  return view(r);
 }

 // ================= mutes and suspensions =================
 @GetMapping("/sanctions")
 public ActiveSanction[] sanctions(@RequestHeader(value = "Authorization", required = false) String authorization) {
  admins.requireAdmin(authorization);
  ModerationDesk.Sanction[] all = desk.active();
  ActiveSanction[] out = new ActiveSanction[all.length];
  for (int i = 0; i < all.length; i++) {
   ModerationDesk.Sanction s = all[i];
   out[i] = new ActiveSanction(person(s.studentId()), s.type(), s.until(), s.by(), s.reportId());
  }
  return out;
 }

 /** Body {"type":"MUTE"|"SUSPEND"}: ends it now and tells the student. */
 @PostMapping("/sanctions/{studentId}/lift")
 public Lifted lift(@PathVariable String studentId, @RequestBody LiftBody body,
                                  @RequestHeader(value = "Authorization", required = false) String authorization) {
  String admin = adminOf(authorization);
  String type = body == null || body.type() == null ? "" : body.type().trim().toUpperCase(java.util.Locale.ROOT);
  if (!ModerationDesk.MUTE.equals(type) && !ModerationDesk.SUSPEND.equals(type)) throw new IllegalArgumentException("Type must be MUTE or SUSPEND");
  boolean done = desk.lift(admin, studentId.trim(), type);
  if (!done) throw new NotFoundException("No active " + type.toLowerCase() + " for " + studentId.trim());
  desk.notify(studentId.trim(), ModerationDesk.MUTE.equals(type) ? "A team admin lifted your chat mute. You can send messages in ride chats again."
   : "A team admin lifted your account suspension.");
  return new Lifted(true);
 }

 // ================= place reports =================
 @GetMapping("/place-reports")
 public PlaceReport[] placeReports(@RequestHeader(value = "Authorization", required = false) String authorization) {
  Feedback[] pending = feedback.getInbox(adminOf(authorization));
  PlaceReport[] out = new PlaceReport[pending.length];
  for (int i = 0; i < pending.length; i++) {
   Feedback f = pending[pending.length - 1 - i]; // newest first
   Restaurant r = restaurants.getById(f.getRestaurantId());
   out[i] = new PlaceReport(f.getFeedbackId(), f.getCreatedAt(), f.getRestaurantId(), r == null ? f.getRestaurantId() : r.getName(),
    r == null ? null : SmartService.areaOf(r), f.getReason(), person(f.getUserId()), desk.isHidden(f.getRestaurantId()));
  }
  return out;
 }

 /** action: handled (info fixed / noted), not_a_problem, or hide (hidden from search at once). The reporter gets a note. */
 @PostMapping("/place-reports/{feedbackId}")
 public Result decidePlace(@PathVariable String feedbackId, @RequestBody Action body,
                                        @RequestHeader(value = "Authorization", required = false) String authorization) {
  String admin = adminOf(authorization);
  Feedback f = feedback.find(feedbackId);
  if (f == null) throw new NotFoundException("Report not found: " + feedbackId);
  String action = body == null || body.action() == null ? "" : body.action().trim().toLowerCase(java.util.Locale.ROOT);
  Restaurant r = restaurants.getById(f.getRestaurantId());
  String name = r == null ? "this place" : r.getName();
  String note;
  switch (action) {
   case "handled" -> { feedback.resolve(feedbackId, admin, true);
    note = "Thanks for your report about " + name + ". A team admin checked it and updated what we show."; }
   case "not_a_problem" -> { feedback.resolve(feedbackId, admin, false);
    note = "Thanks for your report about " + name + ". A team admin checked it and the information looks right, so nothing changed."; }
   case "hide" -> { feedback.resolve(feedbackId, admin, true);
    desk.hide(admin, f.getRestaurantId(), "report " + feedbackId + ": " + f.getReason());
    note = "Thanks for your report about " + name + ". It's now hidden from search."; }
   default -> throw new IllegalArgumentException("Action must be handled, not_a_problem or hide");
  }
  desk.log(admin, "place report " + action, feedbackId, name);
  desk.notify(f.getUserId(), note);
  return new Result(action);
 }

 @GetMapping("/hidden-places")
 public HiddenPlace[] hiddenPlaces(@RequestHeader(value = "Authorization", required = false) String authorization) {
  admins.requireAdmin(authorization);
  String[] ids = desk.hiddenPlaces();
  HiddenPlace[] out = new HiddenPlace[ids.length];
  for (int i = 0; i < ids.length; i++) {
   Restaurant r = restaurants.getById(ids[i]);
   out[i] = new HiddenPlace(ids[i], r == null ? ids[i] : r.getName(), r == null ? null : SmartService.areaOf(r));
  }
  return out;
 }

 @PostMapping("/hidden-places/{restaurantId}/show")
 public Shown showPlace(@PathVariable String restaurantId,
                                       @RequestHeader(value = "Authorization", required = false) String authorization) {
  if (!desk.show(adminOf(authorization), restaurantId.trim())) throw new NotFoundException("That place isn't hidden");
  return new Shown(true);
 }

 // ================= bus reports (Live bus screen) =================
 /** Newest first: open and hidden, with who reported (admins only). */
 @GetMapping("/bus-reports")
 public BusReports.AdminView[] busReports(@RequestHeader(value = "Authorization", required = false) String authorization) {
  admins.requireAdmin(authorization);
  return busReports == null ? new BusReports.AdminView[0] : busReports.forAdmin(80);
 }

 /** The answer to a bus report action: {"done": true}. A record, not a Map (no Collections for app data). */
 public record Done(boolean done) {}

 /** action: hide (students stop seeing it) or show (back again). */
 @PostMapping("/bus-reports/{reportId}")
 public Done actOnBusReport(@PathVariable String reportId, @RequestBody Action body,
                                            @RequestHeader(value = "Authorization", required = false) String authorization) {
  String admin = adminOf(authorization);
  String action = body == null || body.action() == null ? "" : body.action().trim().toLowerCase(java.util.Locale.ROOT);
  if (!"hide".equals(action) && !"show".equals(action)) throw new IllegalArgumentException("Action must be hide or show");
  if (busReports == null || !busReports.setStatus(reportId.trim(), "hide".equals(action) ? "HIDDEN" : "OPEN")) throw new NotFoundException("No such bus report");
  desk.log(admin, "hide".equals(action) ? "HIDE_BUS_REPORT" : "SHOW_BUS_REPORT", reportId.trim(), "");
  return new Done(true);
 }

 // ================= action log =================
 @GetMapping("/log")
 public ModerationDesk.LogEntry[] log(@RequestHeader(value = "Authorization", required = false) String authorization) {
  admins.requireAdmin(authorization);
  return desk.recentLog(80);
 }

 // ================= helpers =================
 private String adminOf(String authorization) { return admins.requireAdmin(authorization); }

 private ChatManager.ChatReport findReport(String reportId) {
  String id = reportId == null ? "" : reportId.trim();
  for (ChatManager.ChatReport r : chats.listReports()) if (r.reportId().equalsIgnoreCase(id)) return r;
  throw new NotFoundException("Report not found: " + id);
 }

 private PeopleReport view(ChatManager.ChatReport r) {
  CarpoolGroup g = carpools.getGroup(r.groupId());
  String ride = g == null ? "Ride " + r.groupId() + " (closed)" : "Ride to " + g.getDestinationArea() + " (" + r.groupId() + ")";
  ChatManager.ContextLine[] ctx = chats.contextOf(r.reportId());
  Line[] lines = new Line[ctx.length];
  for (int i = 0; i < ctx.length; i++) {
   ChatManager.ContextLine c = ctx[i];
   boolean system = "SYSTEM".equals(c.senderId());
   lines[i] = new Line(c.messageId(), c.senderId(), system ? "Ride update" : nameOf(c.senderId()), c.text(), c.sentAt(),
    c.messageId().equalsIgnoreCase(r.messageId()));
  }
  ModerationDesk.Decision d = desk.decisionOf(r.reportId());
  Person reported = r.reportedId() == null || r.reportedId().isBlank() ? null : person(r.reportedId());
  return new PeopleReport(r.reportId(), r.at(), ride, person(r.reporterId()), reported, r.reason(), r.message(), lines,
   d == null ? null : d.action(), d == null ? null : d.by(), d == null ? null : d.at());
 }

 private Person person(String id) {
  if (id == null || !id.matches("\\d{8}")) return new Person(id, id == null ? "" : id, false, 0, null, null);
  java.time.LocalDateTime m = desk.activeUntil(id, ModerationDesk.MUTE), s = desk.activeUntil(id, ModerationDesk.SUSPEND);
  return new Person(id, nameOf(id), admins.isAdmin(id), desk.pastSanctions(id),
   m == null ? null : com.foodnotfound.util.TimeUtil.stamp(m), s == null ? null : com.foodnotfound.util.TimeUtil.stamp(s));
 }

 private String nameOf(String id) {
  String n = id == null ? "" : auth.displayNameOf(id);
  return n == null || n.isBlank() ? id : n;
 }

 private static String label(String stamp) {
  java.time.LocalDateTime t = com.foodnotfound.util.TimeUtil.parseOrNull(stamp);
  return t == null ? stamp : ModerationDesk.untilLabel(t);
 }
}
