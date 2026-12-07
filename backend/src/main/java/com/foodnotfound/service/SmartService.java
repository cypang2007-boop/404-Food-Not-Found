package com.foodnotfound.service;

import com.foodnotfound.model.CarpoolGroup;
import com.foodnotfound.model.GroupMessage;
import com.foodnotfound.model.MatchResult;
import com.foodnotfound.model.Restaurant;
import com.foodnotfound.model.Review;
import com.foodnotfound.util.AreaDirectory;
import com.foodnotfound.util.GeographyUtils;
import com.foodnotfound.util.TimeUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;

/**
 * The app noticing what a student does and offering the next step ("food OS"). Java decides everything here
 * from real records: the student's tastes (PreferenceManager), their own activity (ActivityLog), rides
 * (CarpoolManager, RideHistory) and in-app reviews. No AI, no invented popularity.
 * Rules: at most one nudge per screen; every suggestion carries its reasons ("why"); "Not now" hides a nudge
 * for a day, "Don't suggest this" for good; nothing personal while "Use my history to personalise" is off.
 * #96 plain arrays + counters.
 */
@Service
public class SmartService {
 /** "You may also like": places within this distance of the one being looked at. */
 static final double NEAR_KM = 1.5;
 /** Group picks: places within this distance of the ride's restaurant. */
 static final double GROUP_NEAR_KM = 0.4;
 /** Rides leaving within this many minutes count as "going soon". */
 static final int SOON_MINUTES = 360;
 /** A planned or taken trip asks "How was it?" between these many hours after it. */
 static final int REVIEW_AFTER_HOURS = 3, REVIEW_UNTIL_HOURS = 7*24;
 /** "Not now" hides a nudge this long. */
 static final int SNOOZE_HOURS = 24;

 public record Pick(Restaurant restaurant, String[] reasons, String[] misses) {}
 public record ForYou(String title, Pick[] picks, String[] usualSearches) {}
 public record Suits(String[] good, String[] bad) {}
 /** type: plan, rides, start_ride, join, add_taste, review, search, open_group. Fields not used by a type are null. */
 public record Action(String label, String type, String restaurantId, String area, String groupId, String text) {}
 public record Nudge(String key, String text, String why, Action[] actions) {}
 public record InboxItem(String key, String kind, String text, String time, Action action) {}
 public record PlanHint(String area, String returnNote, String plannedFor) {}

 private final ActivityLog log;
 private final PreferenceManager preferences;
 private final ProfileStore profiles;
 private final RestaurantManager restaurants;
 private final ReviewManager reviews;
 private final CarpoolManager carpools;
 private final RideHistory history;
 private ChatManager chats;
 private RideWatches watches;

 public SmartService(ActivityLog log, PreferenceManager preferences, ProfileStore profiles, RestaurantManager restaurants,
                     ReviewManager reviews, CarpoolManager carpools, RideHistory history) {
  this.log = log; this.preferences = preferences; this.profiles = profiles; this.restaurants = restaurants;
  this.reviews = reviews; this.carpools = carpools; this.history = history;
 }
 @Autowired(required=false) public void setChats(ChatManager c) { this.chats = c; }
 @Autowired(required=false) public void setWatches(RideWatches w) { this.watches = w; }
 private ModerationDesk desk;
 @Autowired(required=false) public void setDesk(ModerationDesk d) { this.desk = d; }

 /** Personalising is on unless the student switched it off in Settings (guests: off). */
 public boolean personalises(String studentId) {
  return studentId!=null && (profiles==null || profiles.personalises(studentId));
 }

 // ================= For you =================
 /**
  * Precondition: studentId may be null (guest).
  * Postcondition: up to limit picks the student hasn't saved, each with at least one reason; empty when there is
  * nothing to go on (no tastes, no activity), so the row is simply not shown.
  */
 public ForYou forYou(String studentId, int limit) {
  String title = mealTitle(TimeUtil.now());
  if(!personalises(studentId)) return new ForYou(title, new Pick[0], new String[0]);
  PreferenceManager.Summary taste = preferences.summary(studentId);
  ActivityLog.Event[] ev = log.forStudent(studentId);
  TasteMatcher.Habits habits = habits(ev);
  String[] usual = usualSearches(ev);
  if(taste.isEmpty() && habits.cuisines().length==0) return new ForYou(title, new Pick[0], usual);
  Restaurant[] all = restaurants.getAll();
  TasteMatcher.Match[] found = new TasteMatcher.Match[all.length]; int n = 0;
  for(Restaurant r : all) {
   if(r==null || r.getId()==null || isFavourite(taste, r.getId())) continue;
   TasteMatcher.Match m = TasteMatcher.match(r, taste, habits, signals(r.getId()));
   if(m.excluded() || m.score()<=0 || m.good().length==0) continue;
   found[n++] = m;
  }
  sortBest(found, n);
  // at most 2 of one cuisine, so the row is a choice, not six of the same
  Pick[] out = new Pick[Math.min(limit, n)]; int k = 0;
  String[] seen = new String[n]; int[] seenCount = new int[n]; int s = 0;
  for(int i=0;i<n && k<out.length;i++) {
   String c = found[i].restaurant().getCuisine()==null ? "" : found[i].restaurant().getCuisine().toLowerCase();
   int at = -1;
   for(int j=0;j<s;j++) if(seen[j].equals(c)) at = j;
   if(at<0) { seen[s] = c; seenCount[s] = 0; at = s++; }
   if(!c.isEmpty() && seenCount[at]>=2) continue;
   seenCount[at]++;
   out[k++] = new Pick(found[i].restaurant(), found[i].good(), found[i].bad());
  }
  return new ForYou(title, trim(out, k), usual);
 }

 /** "For your lunch" at lunch time, and so on: the same picks, named for the moment. */
 static String mealTitle(LocalDateTime now) {
  int m = now.getHour()*60+now.getMinute();
  if(m>=6*60 && m<10*60+30) return "For your breakfast";
  if(m>=11*60 && m<14*60+30) return "For your lunch";
  if(m>=17*60+30 && m<21*60+30) return "For your dinner";
  if(m>=21*60+30 || m<2*60) return "For supper";
  return "For you";
 }

 // ================= Details: why this suits you, you may also like =================
 /** The student's own reasons for and against one restaurant; empty for guests or with personalising off. */
 public Suits suits(String studentId, String restaurantId) {
  Restaurant r = restaurants.getById(restaurantId);
  if(r==null || !personalises(studentId)) return new Suits(new String[0], new String[0]);
  TasteMatcher.Match m = TasteMatcher.match(r, preferences.summary(studentId), habits(log.forStudent(studentId)), signals(r.getId()));
  return new Suits(m.excluded() ? new String[0] : m.good(), m.bad());
 }

 /**
  * Places near this one that are like it: same cuisine, a similar price, a short walk away; ruled-out places
  * (the student's avoids and diet) never appear. Works for guests too (without the taste part).
  */
 public Pick[] alsoLike(String studentId, String restaurantId, int limit) {
  Restaurant base = restaurants.getById(restaurantId);
  if(base==null || !hasPoint(base)) return new Pick[0];
  boolean mine = personalises(studentId);
  PreferenceManager.Summary taste = mine ? preferences.summary(studentId) : null;
  TasteMatcher.Habits habits = mine ? habits(log.forStudent(studentId)) : null;
  double basePrice = Recommender.price(base);
  Restaurant[] all = restaurants.getAll();
  TasteMatcher.Match[] found = new TasteMatcher.Match[all.length]; int n = 0;
  for(Restaurant r : all) {
   if(r==null || r.getId()==null || r.getId().equals(base.getId()) || !hasPoint(r)) continue;
   double km = GeographyUtils.haversineKm(base.getLatitude(), base.getLongitude(), r.getLatitude(), r.getLongitude());
   if(km>NEAR_KM) continue;
   String[] chips = new String[4]; int c = 0; int score = 0;
   boolean sameCuisine = base.getCuisine()!=null && !base.getCuisine().isBlank() && Recommender.cuisineMatches(r, base.getCuisine());
   if(sameCuisine) { score += 3; chips[c++] = "Also "+r.getCuisine(); }
   double p = Recommender.price(r);
   if(basePrice>0 && p>0 && Math.abs(p-basePrice)<=5) { score += 2; chips[c++] = "Similar price"; }
   if(score==0) continue; // near but not alike: not "like this one"
   TasteMatcher.Match m = taste==null ? null : TasteMatcher.match(r, taste, habits, null);
   if(m!=null && m.excluded()) continue;
   if(m!=null && m.good().length>0) { score += 1; chips[c++] = m.good()[0]; }
   chips[c++] = km<1 ? Math.round(km*1000/50)*50+" m away" : Math.round(km*10)/10.0+" km away";
   score += km<0.5 ? 2 : km<1 ? 1 : 0;
   found[n++] = new TasteMatcher.Match(r, score, copy(chips, c), new String[0]);
  }
  sortBest(found, n);
  Pick[] out = new Pick[Math.min(limit, n)];
  for(int i=0;i<out.length;i++) out[i] = new Pick(found[i].restaurant(), found[i].good(), new String[0]);
  return out;
 }

 // ================= nudges: at most one per screen =================
 /**
  * context: "details:R00930", "plan:SS2|2026-12-06T19:00", "food", "rides" or anything else.
  * Postcondition: null when there is nothing worth saying (most of the time), or when personalising is off.
  */
 public Nudge nudge(String studentId, String context) {
  if(!personalises(studentId)) return null;
  String ctx = context==null ? "" : context.trim();
  ActivityLog.Event[] ev = log.forStudent(studentId);
  if(ctx.startsWith("plan:")) return planNudge(studentId, ctx.substring(5), ev);
  Nudge review = reviewNudge(studentId, ev);
  if(review!=null) return review;
  if(ctx.startsWith("details:")) {
   Nudge interest = interestNudge(studentId, ctx.substring(8).trim(), ev);
   if(interest!=null) return interest;
  }
  if(ctx.equals("food") || ctx.startsWith("details:")) {
   Nudge t = tasteNudge(studentId, ev);
   if(t!=null) return t;
  }
  if(ctx.equals("food")) return usualNudge(ev);
  return null;
 }

 /** Opened the same place twice this week: offer the next step, with the rides going there soon. */
 private Nudge interestNudge(String me, String rid, ActivityLog.Event[] ev) {
  Restaurant r = restaurants.getById(rid);
  if(r==null) return null;
  String key = "interest:"+r.getId();
  if(hidden(ev, key)) return null;
  LocalDateTime weekAgo = TimeUtil.now().minusDays(7);
  int views = 0;
  for(ActivityLog.Event e : ev)
   if(ActivityLog.VIEW.equals(e.kind()) && r.getId().equals(e.restaurantId()) && e.when()!=null && e.when().isAfter(weekAgo)) views++;
  if(views<2) return null;
  for(ActivityLog.Event e : ev) // already planned this trip this week: done
   if(ActivityLog.PLAN.equals(e.kind()) && r.getId().equals(e.restaurantId()) && e.when()!=null && e.when().isAfter(weekAgo)) return null;
  String area = areaOf(r);
  for(CarpoolGroup g : carpools.getGroupsFor(me)) // already in a ride there: done
   if(g.isActive() && (r.getId().equals(g.getRestaurantId()) || (area!=null && AreaDirectory.sameArea(g.getDestinationArea(), area)))) return null;
  int rides = area==null ? 0 : ridesSoon(area, me, r.getId()).length;
  String text = "You've looked at "+r.getName()+" "+(views==2 ? "twice" : views+" times")+" this week. Want to go?"
   + (rides>0 ? " "+rides+(rides==1 ? " ride goes" : " rides go")+" to "+area+" in the next 6 hours." : "");
  String why = "You opened "+r.getName()+"'s details "+views+" times in the last 7 days.";
  Action plan = new Action("Plan a trip", "plan", r.getId(), area, null, null);
  Action second = rides>0 ? new Action("See rides", "rides", r.getId(), area, null, null)
   : area!=null ? new Action("Start a ride", "start_ride", r.getId(), area, null, null) : null;
  return new Nudge(key, text, why, second==null ? new Action[]{plan} : new Action[]{plan, second});
 }

 /** A plan is forming: offer the ride going that way, or to start one. Skipped when already in a ride there. */
 private Nudge planNudge(String me, String spec, ActivityLog.Event[] ev) {
  int bar = spec.indexOf('|');
  if(bar<=0) return null;
  String area = narrowArea(AreaDirectory.canonicalName(spec.substring(0, bar).trim()));
  String iso = spec.substring(bar+1).trim();
  LocalDateTime when = TimeUtil.parseOrNull(iso);
  if(area==null || when==null || when.isBefore(TimeUtil.now())) return null;
  for(CarpoolGroup g : carpools.getGroupsFor(me)) {
   LocalDateTime d = TimeUtil.parseOrNull(g.getDepartureDateTime());
   if(g.isActive() && AreaDirectory.sameArea(g.getDestinationArea(), area) && d!=null && Math.abs(Duration.between(d, when).toMinutes())<=90) return null;
  }
  MatchResult[] rides;
  try { rides = carpools.findExplainedMatches(area, TimeUtil.minutes(when), me); }
  catch(IllegalArgumentException e) { return null; }
  String label = TimeUtil.departureLabel(when);
  if(rides.length>0) {
   MatchResult m = rides[0];
   String key = "plan-join:"+m.getGroupId();
   if(hidden(ev, key)) return null;
   int seats = Math.max(m.getCapacity()-m.getMemberCount(), 0);
   String dep = TimeUtil.departureLabel(TimeUtil.parseOrNull(m.getDepartureDateTime()));
   return new Nudge(key, "Want to carpool? A ride to "+m.getDestinationArea()+" leaves "+lower(dep)+" ("+seats+(seats==1 ? " seat" : " seats")+" left).",
    "You're planning a trip to "+area+", "+lower(label)+", and this ride goes there at about the same time.",
    new Action[]{new Action("Join this ride", "join", null, area, m.getGroupId(), null)});
  }
  String key = "plan-start:"+area.toLowerCase()+"|"+TimeUtil.minutes(when).substring(0, 10);
  if(hidden(ev, key)) return null;
  return new Nudge(key, "No ride to "+area+" around then yet. Start one, and others going that way can join you.",
   "You're planning a trip to "+area+", "+lower(label)+", and no ride on the board goes there at that time.",
   new Action[]{new Action("Start a ride", "start_ride", null, area, null, TimeUtil.minutes(when))});
 }

 /** Saved or kept opening one cuisine (or flavour): offer to add it to My tastes. Never saved without a tap. */
 private Nudge tasteNudge(String me, ActivityLog.Event[] ev) {
  PreferenceManager.Summary taste = preferences.summary(me);
  String[] names = new String[ev.length]; int[] score = new int[ev.length]; int n = 0;
  for(ActivityLog.Event e : ev) {
   if(e.restaurantId()==null || !(ActivityLog.SAVE.equals(e.kind()) || ActivityLog.VIEW.equals(e.kind()))) continue;
   Restaurant r = restaurants.getById(e.restaurantId());
   if(r==null || r.getCuisine()==null || r.getCuisine().isBlank()) continue;
   String c = r.getCuisine().trim();
   int at = -1;
   for(int i=0;i<n;i++) if(names[i].equalsIgnoreCase(c)) at = i;
   if(at<0) { names[n] = c; score[n] = 0; at = n++; }
   score[at] += ActivityLog.SAVE.equals(e.kind()) ? 2 : 1;
  }
  for(int i=0;i<n;i++) {
   if(score[i]<5 || likesCuisine(taste, names[i]) || avoidsCuisine(taste, names[i])) continue;
   String key = "taste:"+names[i].toLowerCase();
   if(hidden(ev, key)) continue;
   return new Nudge(key, "You keep coming back to "+names[i]+" places. Add “likes "+names[i]+"” to My tastes?",
    "From the restaurants you saved and opened in the last 30 days. It's only added if you tap Add.",
    new Action[]{new Action("Add to My tastes", "add_taste", null, null, null, "I like "+names[i]+" food")});
  }
  return null;
 }

 /** The craving searched again and again: one tap to search it. */
 private Nudge usualNudge(ActivityLog.Event[] ev) {
  String[] usual = usualSearches(ev);
  if(usual.length==0) return null;
  String key = "usual:"+usual[0].toLowerCase();
  if(hidden(ev, key)) return null;
  LocalDateTime recent = TimeUtil.now().minusHours(3);
  for(ActivityLog.Event e : ev) // just searched it: done
   if(ActivityLog.SEARCH.equals(e.kind()) && e.detail()!=null && usual[0].equalsIgnoreCase(e.detail().trim()) && e.when()!=null && e.when().isAfter(recent)) return null;
  String meal = mealTitle(TimeUtil.now());
  if(meal.equals("For you")) return null; // only around meal times
  String word = meal.replace("For your ", "").replace("For ", "");
  return new Nudge(key, Character.toUpperCase(word.charAt(0))+word.substring(1)+" time. Your usual: “"+usual[0]+"”?",
   "You searched “"+usual[0]+"” "+countSearches(ev, usual[0])+" times in the last 30 days.",
   new Action[]{new Action("Search it", "search", null, null, null, usual[0])});
 }

 /** After a trip: "How was it?" once (planned or ridden to a restaurant, 3 h to 7 days ago, not reviewed yet). */
 private Nudge reviewNudge(String me, ActivityLog.Event[] ev) {
  InboxItem[] due = reviewsDue(me, ev);
  if(due.length==0) return null;
  InboxItem it = due[0];
  return new Nudge(it.key(), it.text()+" One tap to rate it helps other students.",
   "You planned or took a trip there, and you haven't reviewed it yet.", new Action[]{it.action()});
 }

 /** Trips (rides taken, trips planned) to a restaurant 3 h to 7 days ago that the student hasn't reviewed. */
 InboxItem[] reviewsDue(String me, ActivityLog.Event[] ev) {
  LocalDateTime now = TimeUtil.now();
  String[] rids = new String[64]; String[] times = new String[64]; int n = 0;
  for(RideHistory.Entry e : history.forStudent(me))
   if(e.restaurantId()!=null && n<rids.length) { rids[n] = e.restaurantId(); times[n] = e.departure(); n++; }
  for(ActivityLog.Event e : ev)
   if(ActivityLog.PLAN.equals(e.kind()) && e.restaurantId()!=null && n<rids.length) { rids[n] = e.restaurantId(); times[n] = plannedFor(e); n++; }
  InboxItem[] out = new InboxItem[n]; int k = 0;
  for(int i=n-1;i>=0;i--) { // newest first
   LocalDateTime t = TimeUtil.parseOrNull(times[i]);
   if(t==null) continue;
   long h = Duration.between(t, now).toHours();
   if(h<REVIEW_AFTER_HOURS || h>REVIEW_UNTIL_HOURS) continue;
   String key = "review:"+rids[i];
   boolean dup = false;
   for(int j=0;j<k;j++) if(out[j].key().equals(key)) dup = true;
   if(dup || hidden(ev, key) || reviewedBy(me, rids[i])) continue;
   Restaurant r = restaurants.getById(rids[i]);
   if(r==null) continue;
   out[k++] = new InboxItem(key, "review", "How was "+r.getName()+"?", times[i], new Action("Rate it", "review", r.getId(), null, null, null));
  }
  return trim(out, k);
 }

 // ================= inbox =================
 /** Rides leaving soon, people joining your rides, ride alerts and "How was it?", newest first. */
 public InboxItem[] inbox(String me) {
  if(me==null) return new InboxItem[0];
  InboxItem[] out = new InboxItem[40]; int n = 0;
  LocalDateTime now = TimeUtil.now();
  if(desk!=null) for(ModerationDesk.Notice x : desk.noticesFor(me)) // notes from the team admins
   if(n<out.length) out[n++] = new InboxItem("notice:"+x.id(), "notice", x.text(), x.at(), null);
  for(CarpoolGroup g : carpools.getGroupsFor(me)) {
   if(!g.isActive()) continue;
   LocalDateTime d = TimeUtil.parseOrNull(g.getDepartureDateTime());
   Action open = new Action("Open ride", "open_group", g.getRestaurantId(), g.getDestinationArea(), g.getGroupId(), null);
   if(d!=null && d.isAfter(now) && Duration.between(now, d).toMinutes()<=180 && n<out.length)
    out[n++] = new InboxItem("soon:"+g.getGroupId(), "soon", "Your ride to "+g.getDestinationArea()+" leaves "+TimeUtil.leavesIn(d)
     +" ("+TimeUtil.departureLabel(d).toLowerCase()+").", TimeUtil.minutes(now), open);
   if(chats==null) continue;
   GroupMessage[] msgs;
   try { msgs = chats.getMessages(g.getGroupId(), me, null); } catch(RuntimeException e) { continue; }
   for(GroupMessage m : msgs) {
    String t = m.getText()==null ? "" : m.getText();
    int at = t.indexOf(" joined the group");
    if(!"SYSTEM".equals(m.getType()) || at<0 || t.startsWith(me+" ") || n>=out.length) continue;
    LocalDateTime sent = TimeUtil.parseOrNull(m.getSentAt());
    if(sent!=null && Duration.between(sent, now).toHours()>48) continue;
    out[n++] = new InboxItem("join:"+m.getMessageId(), "join", "Someone joined your ride to "+g.getDestinationArea()+" "+t.substring(at+17).trim()+".",
     m.getSentAt(), open);
   }
  }
  if(watches!=null) {
   for(RideWatches.Hit h : watches.hits(me, carpools)) {
    if(n>=out.length) break;
    CarpoolGroup g = h.group();
    out[n++] = new InboxItem("alert:"+g.getGroupId(), "alert", "Your ride alert: a ride to "+g.getDestinationArea()+" leaves "
     +TimeUtil.departureLabel(TimeUtil.parseOrNull(g.getDepartureDateTime())).toLowerCase()+".", TimeUtil.minutes(now),
     new Action("See ride", "rides", g.getRestaurantId(), g.getDestinationArea(), g.getGroupId(), null));
   }
  }
  if(personalises(me))
   for(InboxItem it : reviewsDue(me, log.forStudent(me))) if(n<out.length) out[n++] = it;
  // newest first (insertion sort on the time text, which sorts as ISO)
  for(int i=1;i<n;i++) {
   InboxItem key = out[i]; int j = i-1;
   while(j>=0 && nz(out[j].time()).compareTo(nz(key.time()))<0) { out[j+1] = out[j]; j--; }
   out[j+1] = key;
  }
  return trim(out, n);
 }

 // ================= group picks =================
 /**
  * Places near a ride's restaurant that fit every member who shares their tastes (personalising on).
  * Only counts are shown ("fits all 3 of you"), never whose note said what.
  * Precondition: me is a member of the group (else IllegalArgumentException).
  */
 public Pick[] groupPicks(String me, String groupId, int limit) {
  CarpoolGroup g = carpools.getGroup(groupId);
  if(g==null || !g.isMember(me)) throw new IllegalArgumentException("Only riders in this group can see its picks");
  Restaurant anchor = g.getRestaurantId()==null ? null : restaurants.getById(g.getRestaurantId());
  String[] members = g.getMemberUserIds()==null ? new String[0] : g.getMemberUserIds();
  PreferenceManager.Summary[] tastes = new PreferenceManager.Summary[members.length]; int sharing = 0;
  for(String m : members) if(m!=null && personalises(m)) tastes[sharing++] = preferences.summary(m);
  Restaurant[] all = restaurants.getAll();
  TasteMatcher.Match[] found = new TasteMatcher.Match[all.length]; int n = 0;
  for(Restaurant r : all) {
   if(r==null || r.getId()==null) continue;
   double km = -1;
   if(anchor!=null && hasPoint(anchor)) {
    if(!hasPoint(r)) continue;
    km = GeographyUtils.haversineKm(anchor.getLatitude(), anchor.getLongitude(), r.getLatitude(), r.getLongitude());
    if(km>GROUP_NEAR_KM) continue;
   } else if(!AreaDirectory.sameArea(areaOf(r), g.getDestinationArea())) continue;
   int score = 0, fits = 0; boolean out = false;
   for(int i=0;i<sharing;i++) {
    TasteMatcher.Match m = TasteMatcher.match(r, tastes[i], null, null);
    if(m.excluded()) { out = true; break; }
    if(m.good().length>0) fits++;
    score += m.score();
   }
   if(out) continue;
   String[] chips = new String[3]; int c = 0;
   if(sharing>0 && fits>0) chips[c++] = fits==sharing ? (sharing==1 ? "Fits your tastes" : "Fits all "+sharing+" of you") : "Fits "+fits+" of "+sharing+" of you";
   if(r.getCuisine()!=null && !r.getCuisine().isBlank()) chips[c++] = r.getCuisine();
   if(km>=0) chips[c++] = Math.round(km*1000/50)*50+" m from the drop-off";
   Recommender.ReviewSignals s = signals(r.getId());
   if(s.internalReviewCount>=2 && s.internalAvgStars>=4) score += 1;
   found[n++] = new TasteMatcher.Match(r, score*10+fits, copy(chips, c), new String[0]);
  }
  sortBest(found, n);
  Pick[] out = new Pick[Math.min(limit, n)];
  for(int i=0;i<out.length;i++) out[i] = new Pick(found[i].restaurant(), found[i].good(), new String[0]);
  return out;
 }

 // ================= plan hint =================
 /** "Last time to SS2 you planned to get back: bus 750": the return note of the latest plan to that area. */
 public PlanHint planHint(String me, String area) {
  if(!personalises(me) || area==null || area.isBlank()) return null;
  ActivityLog.Event[] ev = log.forStudent(me);
  for(int i=ev.length-1;i>=0;i--) {
   ActivityLog.Event e = ev[i];
   if(!ActivityLog.PLAN.equals(e.kind()) || e.area()==null || !AreaDirectory.sameArea(e.area(), area)) continue;
   String note = returnNote(e);
   if(note!=null) return new PlanHint(e.area(), note, plannedFor(e));
  }
  return null;
 }

 /** A plan event's detail is "yyyy-MM-ddTHH:mm" then, optionally, a space and the return note. */
 public static String planDetail(String departureIso, String returnNote) {
  String note = ActivityLog.clean(returnNote, 100);
  return departureIso+(note==null ? "" : " "+note);
 }
 static String plannedFor(ActivityLog.Event e) {
  String d = e.detail();
  return d!=null && d.length()>=16 && TimeUtil.parseOrNull(d.substring(0, 16))!=null ? d.substring(0, 16) : null;
 }
 static String returnNote(ActivityLog.Event e) {
  String d = e.detail();
  if(plannedFor(e)==null) return null;
  String note = d.substring(16).trim();
  return note.isEmpty() ? null : note;
 }

 // ================= helpers =================
 /** "Kuala Lumpur" or "Petaling Jaya" alone is too broad to match rides by (an address that says only the city). */
 public static String narrowArea(String area) {
  return area==null || area.equalsIgnoreCase("Kuala Lumpur") || area.equalsIgnoreCase("Petaling Jaya") ? null : area;
 }
 /** The ride area a restaurant is in, from its name or address; null when the dataset can't name one. */
 public static String areaOf(Restaurant r) {
  String a = narrowArea(AreaDirectory.findInText(r.getName()));
  if(a==null) a = narrowArea(AreaDirectory.findInText(r.getAddress()));
  return a;
 }

 /** How many rides go to this restaurant's area in the next SOON_MINUTES (0 when its area is unknown). */
 public int ridesSoonCount(String me, Restaurant r) {
  String area = areaOf(r);
  return area==null ? 0 : ridesSoon(area, me, r.getId()).length;
 }

 /** Rides going to the area in the next SOON_MINUTES, excluding the student's own. */
 private MatchResult[] ridesSoon(String area, String me, String rid) {
  try { return carpools.findExplainedMatches(area, TimeUtil.minutes(TimeUtil.now()), 0, SOON_MINUTES, null, me, rid); }
  catch(IllegalArgumentException e) { return new MatchResult[0]; }
 }

 /** Dismissed for good, answered, or snoozed in the last SNOOZE_HOURS. */
 static boolean hidden(ActivityLog.Event[] ev, String key) {
  LocalDateTime since = TimeUtil.now().minusHours(SNOOZE_HOURS);
  for(ActivityLog.Event e : ev) {
   if(!key.equals(e.detail())) continue;
   if(ActivityLog.DISMISS.equals(e.kind()) || ActivityLog.DONE.equals(e.kind())) return true;
   if(ActivityLog.SNOOZE.equals(e.kind()) && e.when()!=null && e.when().isAfter(since)) return true;
  }
  return false;
 }

 /** Cuisines the student opened or saved, with counts (a save counts twice). */
 TasteMatcher.Habits habits(ActivityLog.Event[] ev) {
  String[] names = new String[ev.length]; int[] counts = new int[ev.length]; int n = 0;
  for(ActivityLog.Event e : ev) {
   if(e.restaurantId()==null || !(ActivityLog.VIEW.equals(e.kind()) || ActivityLog.SAVE.equals(e.kind()))) continue;
   Restaurant r = restaurants.getById(e.restaurantId());
   if(r==null || r.getCuisine()==null || r.getCuisine().isBlank()) continue;
   int at = -1;
   for(int i=0;i<n;i++) if(names[i].equalsIgnoreCase(r.getCuisine())) at = i;
   if(at<0) { names[n] = r.getCuisine(); counts[n] = 0; at = n++; }
   counts[at] += ActivityLog.SAVE.equals(e.kind()) ? 2 : 1;
  }
  String[] cs = new String[n]; int[] ks = new int[n];
  for(int i=0;i<n;i++) { cs[i] = names[i]; ks[i] = counts[i]; }
  return new TasteMatcher.Habits(cs, ks);
 }

 /** Search words used at least twice in the last 30 days, most used first (at most 3). */
 static String[] usualSearches(ActivityLog.Event[] ev) {
  String[] words = new String[ev.length]; int[] counts = new int[ev.length]; int n = 0;
  for(ActivityLog.Event e : ev) {
   if(!ActivityLog.SEARCH.equals(e.kind()) || e.detail()==null) continue;
   String w = e.detail().trim().toLowerCase();
   if(w.length()<2) continue;
   int at = -1;
   for(int i=0;i<n;i++) if(words[i].equals(w)) at = i;
   if(at<0) { words[n] = w; counts[n] = 0; at = n++; }
   counts[at]++;
  }
  for(int i=1;i<n;i++) { // most used first
   String w = words[i]; int c = counts[i]; int j = i-1;
   while(j>=0 && counts[j]<c) { words[j+1] = words[j]; counts[j+1] = counts[j]; j--; }
   words[j+1] = w; counts[j+1] = c;
  }
  int k = 0;
  while(k<n && k<3 && counts[k]>=2) k++;
  String[] out = new String[k];
  for(int i=0;i<k;i++) out[i] = words[i];
  return out;
 }
 private static int countSearches(ActivityLog.Event[] ev, String word) {
  int n = 0;
  for(ActivityLog.Event e : ev) if(ActivityLog.SEARCH.equals(e.kind()) && e.detail()!=null && e.detail().trim().equalsIgnoreCase(word)) n++;
  return n;
 }

 private Recommender.ReviewSignals signals(String rid) {
  Review[] rs = reviews==null ? new Review[0] : reviews.getByRestaurant(rid);
  if(rs==null || rs.length==0) return Recommender.ReviewSignals.none();
  double sum = 0;
  for(Review rv : rs) sum += rv.getStarRating();
  return new Recommender.ReviewSignals(sum/rs.length, rs.length, false, false, false);
 }
 private boolean reviewedBy(String me, String rid) {
  Review[] rs = reviews==null ? new Review[0] : reviews.getByRestaurant(rid);
  if(rs!=null) for(Review rv : rs) if(me.equals(rv.getUserId())) return true;
  return false;
 }
 private static boolean isFavourite(PreferenceManager.Summary t, String rid) {
  for(PreferenceManager.Item it : t.favourites) if(it.value().equals("restaurant:"+rid)) return true;
  return false;
 }
 private static boolean likesCuisine(PreferenceManager.Summary t, String c) {
  for(PreferenceManager.Item it : t.likes)
   if(it.value().startsWith("cuisine:") && com.foodnotfound.util.CuisineDirectory.sameCuisine(it.value().substring(8), c)) return true;
  return false;
 }
 private static boolean avoidsCuisine(PreferenceManager.Summary t, String c) {
  for(PreferenceManager.Item it : t.avoids)
   if(it.value().startsWith("cuisine:") && com.foodnotfound.util.CuisineDirectory.sameCuisine(it.value().substring(8), c)) return true;
  return false;
 }
 private static boolean hasPoint(Restaurant r) { return r.getLatitude()!=0 || r.getLongitude()!=0; }

 /** Highest score first; ties by distance from UM (known first), then name, then id: the same order every time. */
 private static void sortBest(TasteMatcher.Match[] a, int n) {
  for(int i=1;i<n;i++) {
   TasteMatcher.Match key = a[i]; int j = i-1;
   while(j>=0 && before(key, a[j])) { a[j+1] = a[j]; j--; }
   a[j+1] = key;
  }
 }
 private static boolean before(TasteMatcher.Match x, TasteMatcher.Match y) {
  if(x.score()!=y.score()) return x.score()>y.score();
  Double dx = x.restaurant().getDistanceKm(), dy = y.restaurant().getDistanceKm();
  if(dx!=null && dy!=null && !dx.equals(dy)) return dx<dy;
  if(dx!=null && dy==null) return true;
  if(dx==null && dy!=null) return false;
  int c = nz(x.restaurant().getName()).compareToIgnoreCase(nz(y.restaurant().getName()));
  if(c!=0) return c<0;
  return nz(x.restaurant().getId()).compareTo(nz(y.restaurant().getId()))<0;
 }
 private static String lower(String s) { return s==null ? "" : Character.toLowerCase(s.charAt(0))+s.substring(1); }
 private static String nz(String s) { return s==null ? "" : s; }
 private static String[] copy(String[] a, int n) { String[] o = new String[n]; for(int i=0;i<n;i++) o[i] = a[i]; return o; }
 private static Pick[] trim(Pick[] a, int n) { Pick[] o = new Pick[n]; for(int i=0;i<n;i++) o[i] = a[i]; return o; }
 private static InboxItem[] trim(InboxItem[] a, int n) { InboxItem[] o = new InboxItem[n]; for(int i=0;i<n;i++) o[i] = a[i]; return o; }
}
