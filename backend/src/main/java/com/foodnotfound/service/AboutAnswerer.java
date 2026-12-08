package com.foodnotfound.service;

import com.foodnotfound.model.CarpoolGroup;
import com.foodnotfound.model.FareEstimate;
import com.foodnotfound.service.assistant.TurnResult;
import com.foodnotfound.util.TimeUtil;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The assistant's "+ About…" choices, answered from our records:
 * <ul>
 *  <li>one of my rides: when it leaves, who's going, the fare, seats, where to meet (members only);</li>
 *  <li>my tastes: what I like and avoid, and what to eat now (the For-you picks);</li>
 *  <li>my plan: the question goes to the trip planner with the plan's from, to and time added.</li>
 * </ul>
 * Nothing is invented: what a ride or a taste list doesn't say is said plainly.
 */
@Service
public class AboutAnswerer {
 private static final Pattern WHEN = word("when|time|leave|leaves|leaving|depart|departure|late|early");
 private static final Pattern WHO = word("who|members|people|going|riders|names");
 private static final Pattern FARE = word("fare|cost|price|how much|pay|rm|split|share");
 private static final Pattern SEATS = word("seat|seats|space|room|full|join");
 private static final Pattern MEET = word("meet|meeting|pickup|pick up|pick-up|where");
 private static final Pattern EAT = word("eat|hungry|suggest|recommend|what should|pick|dinner|lunch|breakfast|supper|craving");
 private static final Pattern LIKES = word("like|likes|tastes|avoid|prefer|diet|allergic|budget|usually");

 private static Pattern word(String alternatives) {
  return Pattern.compile("(?<![\\p{L}\\d])(" + alternatives.replace(" ", "\\s+") + ")(?![\\p{L}\\d])", Pattern.CASE_INSENSITIVE);
 }

 private final CarpoolManager carpools;
 private final AuthManager auth;
 private final PreferenceManager preferences;
 private final SmartService smart;

 public AboutAnswerer(CarpoolManager carpools, AuthManager auth, PreferenceManager preferences, SmartService smart) {
  this.carpools = carpools; this.auth = auth; this.preferences = preferences; this.smart = smart;
 }

 // ================= one of my rides =================
 /**
  * Precondition: groupId is the ride picked in "+ About…".
  * Postcondition: an answer about that ride for its members; a plain refusal for guests and non-members.
  */
 public TurnResult ride(String text, String groupId, String me) {
  if (me == null) return reply("Sign in to ask about your rides.", new String[0]);
  CarpoolGroup g = carpools.getGroup(groupId);
  if (g == null) return reply("I can't find that ride any more. It may have closed.", new String[0]);
  if (!g.isMember(me)) return reply("You're not in that ride, so I can't show its details.", new String[0]);
  String low = " " + (text == null ? "" : text.toLowerCase(Locale.ROOT)) + " ";
  StringBuilder b = new StringBuilder();
  boolean any = false;
  if (WHEN.matcher(low).find()) { line(b, when(g)); any = true; }
  if (WHO.matcher(low).find()) { line(b, who(g, me)); any = true; }
  if (FARE.matcher(low).find()) { line(b, fare(g)); any = true; }
  if (SEATS.matcher(low).find()) { line(b, seats(g)); any = true; }
  if (MEET.matcher(low).find()) { line(b, meet(g)); any = true; }
  if (!any) { // "tell me about it": the whole ride
   b.append("**Ride to ").append(g.getDestinationArea()).append("**\n");
   line(b, when(g)); line(b, meet(g)); line(b, who(g, me)); line(b, seats(g)); line(b, fare(g));
  }
  return reply(b.toString().trim(), new String[]{"When do we leave?", "Who's going?", "How much is the fare?", "Where do we meet?"});
 }

 private static String when(CarpoolGroup g) {
  LocalDateTime d = TimeUtil.parseOrNull(g.getDepartureDateTime());
  if (d == null) return "The ride has no departure time.";
  return "Leaves " + TimeUtil.departureLabel(d).toLowerCase(Locale.ROOT) + " (" + TimeUtil.leavesIn(d) + ")."
   + (g.getReturnBy() != null && !g.getReturnBy().isBlank() ? " Back by " + g.getReturnBy() + "." : "");
 }

 private String who(CarpoolGroup g, String me) {
  String[] ids = g.getMemberUserIds() == null ? new String[0] : g.getMemberUserIds();
  StringBuilder names = new StringBuilder();
  for (String id : ids) {
   if (id == null) continue;
   String n = id.equals(me) ? "you" : auth.displayNameOf(id);
   if (n == null || n.isBlank()) n = "a rider";
   names.append(names.length() == 0 ? "" : ", ").append(n);
  }
  return g.getMemberCount() + (g.getMemberCount() == 1 ? " person is" : " people are") + " going: " + names + ".";
 }

 private String fare(CarpoolGroup g) {
  if (g.getFareCents() != null && g.getFareCents() > 0) {
   int n = Math.max(1, g.getMemberCount());
   return "Fare: RM " + money(g.getFareCents() / 100.0) + " in total (entered in the ride), about RM "
    + money(Math.ceil(g.getFareCents() / (double) n) / 100.0) + " each for " + n + (n == 1 ? " person." : " people.");
  }
  FareEstimate f = carpools.fareEstimate(g);
  if (f == null) return "I don't have a fare estimate for " + g.getDestinationArea() + ".";
  return "Fare: " + f.nowLabel() + ". If the ride fills up: " + f.label() + ".";
 }

 private static String seats(CarpoolGroup g) {
  int left = g.getSeatsLeft();
  return left <= 0 ? "The ride is full (" + g.getCapacity() + " seats)." : left + (left == 1 ? " seat" : " seats") + " left of " + g.getCapacity() + ".";
 }

 private static String meet(CarpoolGroup g) {
  String p = g.getPickupPoint();
  String note = g.getMeetNote();
  if (p == null || p.isBlank()) return "No meeting point is set yet.";
  return "Meet at " + p + (note != null && !note.isBlank() ? " (" + note.trim() + ")" : "") + ".";
 }

 // ================= my tastes =================
 /** Postcondition: what the student likes and avoids, and/or 3 picks for now, from their notes and activity. */
 public TurnResult tastes(String text, String me) {
  if (me == null) return reply("Sign in and add a few notes in **My tastes** first, then I can use them.", new String[0]);
  String low = " " + (text == null ? "" : text.toLowerCase(Locale.ROOT)) + " ";
  boolean eat = EAT.matcher(low).find(), likes = LIKES.matcher(low).find();
  if (!eat && !likes) { eat = true; likes = true; }
  StringBuilder b = new StringBuilder();
  if (likes) line(b, summary(me));
  if (eat) line(b, picks(me));
  return reply(b.toString().trim(), new String[]{"What should I eat now?", "What do I usually like?", "Something new I might like"});
 }

 private String summary(String me) {
  PreferenceManager.Summary s = preferences.summary(me);
  if (s.isEmpty()) return "You haven't added any tastes yet. Add a note in **My tastes** like \"I love spicy food\" or \"no beef\".";
  StringBuilder b = new StringBuilder("From your notes:");
  list(b, "You like", s.likes);
  list(b, "You avoid", s.avoids);
  list(b, "Diet", s.diet);
  if (s.budget != null) b.append("\n- Budget: ").append(s.budget.label());
  if (s.rating != null) b.append("\n- Rating: ").append(s.rating.label());
  return b.toString();
 }

 private String picks(String me) {
  SmartService.ForYou f = smart.forYou(me, 3);
  if (f.picks().length == 0) return "I don't have picks for you yet. Add tastes in **My tastes**, or open a few places, and I'll learn.";
  StringBuilder b = new StringBuilder(f.title() + ":");
  for (int i = 0; i < f.picks().length; i++) {
   SmartService.Pick p = f.picks()[i];
   b.append("\n").append(i + 1).append(". **").append(p.restaurant().getName()).append("** (").append(String.join(", ", p.reasons())).append(")");
  }
  return b.toString();
 }

 // ================= my plan =================
 /** The question with the plan added, for the trip planner: "is there a later bus? (my plan: from KK12 to SS2, …)". */
 public static String withPlan(String text, String from, String to, String when) {
  if (text == null || to == null || to.isBlank()) return text;
  StringBuilder b = new StringBuilder(text.trim());
  b.append(" (my plan: ");
  if (from != null && !from.isBlank()) b.append("from ").append(from.trim()).append(" ");
  b.append("to ").append(to.trim());
  if (when != null && !when.isBlank()) b.append(", leaving ").append(when.trim().replace('T', ' '));
  return b.append(")").toString();
 }

 private static void list(StringBuilder b, String label, PreferenceManager.Item[] items) {
  if (items == null || items.length == 0) return;
  b.append("\n- ").append(label).append(": ");
  for (int i = 0; i < items.length; i++) b.append(i == 0 ? "" : ", ").append(items[i].label());
 }
 private static void line(StringBuilder b, String s) { if (s != null && !s.isBlank()) b.append(s).append("\n"); }
 private static String money(double d) { return d == Math.floor(d) ? String.valueOf((long) d) : String.format(Locale.ROOT, "%.2f", d); }
 private static TurnResult reply(String text, String[] suggestions) {
  TurnResult t = new TurnResult();
  t.reply = text; t.intent = "about"; t.suggestions = suggestions;
  return t;
 }
}
