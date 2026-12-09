package com.foodnotfound.service.assistant;

import com.foodnotfound.model.Restaurant;
import com.foodnotfound.model.Review;
import com.foodnotfound.service.PreferenceManager;
import com.foodnotfound.service.Recommender;
import com.foodnotfound.service.RestaurantManager;
import com.foodnotfound.service.ReviewManager;
import com.foodnotfound.util.TimeUtil;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Food help. The Recommender (Java) ranks; the AI may only re-word the ranked list.
 * #63 cuisines/dietary come from CuisineDirectory; halal/vegetarian/no-pork status is NOT in the data,
 *     so the reply says so honestly.
 * #77 when Member 2's restaurant list is empty, say so, keep what was understood, offer carpool/trip
 *     help and a fill_search button — and never loop asking "what cuisine?".
 * Module 5: the student's taste notes go to the Recommender (every effect names the note), the honest
 *     "can't check that from our data" lines are added, and the AI composer gets the notes as clearly
 *     labelled context. Only a button ever saves a note (TasteMemory).
 */
public class FoodSpecialist {
 private final RestaurantManager restaurants;
 private final ReviewManager reviews;
 private final PreferenceManager preferences;
 private final Recommender recommender;
 private final TasteMemory memory;

 public FoodSpecialist(RestaurantManager restaurants, ReviewManager reviews, PreferenceManager preferences, Recommender recommender, TasteMemory memory) {
  this.restaurants = restaurants; this.reviews = reviews; this.preferences = preferences; this.recommender = recommender; this.memory = memory;
 }

 public Draft handle(TurnContext ctx) {
  Slots s = ctx.slots();
  String cuisine = s.get("cuisine"), dietary = s.get("dietary"), area = s.get("destination");
  boolean spicy = s.has("spicy");
  Integer budget = s.getInt("maxBudget");
  // AI plan B: the student's own places (saved, ridden to) give reasons; "somewhere new" skips them
  StudentContext me = ctx.me!=null && ctx.me.personalise ? ctx.me : null;
  boolean wantNew = me!=null && PersonalSpecialist.wantsNew(ctx.text);
  if(ctx.x.cuisine!=null) ctx.session.addSignal("cuisine", ctx.x.cuisine);
  PreferenceManager.Summary taste = ctx.signedIn() ? preferences.summary(ctx.userId()) : null;
  if(taste!=null && taste.isEmpty()) taste = null;
  String understood = understood(cuisine, budget, spicy, dietary, area, s.get("date"));
  String honesty = honesty(dietary, spicy);
  String notesForAi = TasteMemory.notesForAi(taste);
  String remembered = TasteMemory.shortSummary(taste, 4);
  Restaurant[] all = restaurants.getAll();
  Draft d;
  if(all.length==0) {
   // #77 user-first wording: lead with what the student asked; the data limit is a footnote, never the headline
   String text = (understood.isEmpty() ? "" : "Got it — "+understood+". ")
    + "One honest limit: our restaurant list is still being loaded by the team, so I can't name a specific place yet."
    + (honesty.isEmpty() ? "" : honesty)
    + (remembered.isEmpty() ? "" : " Your taste notes are kept ("+remembered+").")
    + " Meanwhile: I can find ride-buddies"+(area!=null ? " to "+area : "")+" or plan the trip — e.g. \"carpool to "+(area!=null ? area : "SS2")+" tonight 8pm\".";
   String facts = "RESTAURANT LIST: not loaded yet (0 restaurants) — no restaurant can be named or recommended\n"
    + "UNDERSTOOD: "+(understood.isEmpty() ? "nothing specific yet" : understood)+"\n"
    + (honesty.isEmpty() ? "" : "DATA LIMITS:"+honesty+"\n")
    + "CAN STILL HELP WITH: finding carpool ride-buddy groups"+(area!=null ? " to "+area : "")+", planning the trip with a Google Maps link\n"
    + notesForAi;
   d = Draft.text(text).compose(facts, "Lead with what the student asked for, then ONE short honest line that the restaurant list is still loading (do not dwell on it), "
    + "and offer carpool or trip help. Do not name any restaurant or dish.");
   d.maxWords = 80;
   d.suggestions = new String[]{"Carpool to "+(area!=null ? area : "SS2")+" tonight 8pm",
    ctx.signedIn() ? "What do you remember about me?" : "Plan my trip to Mid Valley Friday 7pm"};
  } else {
   if(cuisine==null && budget==null && area==null && !spicy && dietary==null && taste==null && !wantNew && !ctx.session.askedFoodQuestion) {
    ctx.session.askedFoodQuestion = true; // asked once per session, then we just rank (#77 no loops)
    ctx.session.pendingSlot = "cuisine"; // Suggestions offers "Japanese" / "Malay" / "Under RM15" chips
    return Draft.text("What are you in the mood for — a cuisine (Malay, Chinese, Indian, Japanese…) or a budget (e.g. under RM15)?");
   }
   // the area and the budget the student asked for are hard limits: only places in that area, never one whose
   // known price is above the budget (an unknown price stays, ranked lower and marked "menu price unknown")
   Restaurant[] pool = all;
   String areaNote = "";
   if(area!=null) {
    Restaurant[] near = inArea(all, area);
    if(near.length>0) pool = near;
    else areaNote = " None of our places is marked as in "+area+", so these are from all areas.";
   }
   if(budget!=null) pool = withinBudget(pool, budget);
   if(pool.length==0) {
    String text = "I couldn't find a place "+(understood.isEmpty() ? "for that" : "for "+understood)+" in our list."
     + " Try a higher budget"+(area!=null ? " or a nearby area" : "")+".";
    d = Draft.text(text).compose("RESULT: no restaurant in our list matches\nUNDERSTOOD: "+understood+"\n"+notesForAi,
     "Say kindly that nothing in our list matches what they asked, and suggest one change (a higher budget or another area). Name no restaurant.");
    d.maxWords = 50;
    d.suggestions = new String[]{"Under RM25", "Somewhere near SS2"};
    return d;
   }
   Recommender.Scored[] ranked = recommender.rank(pool, new Recommender.Intent(cuisine,
     budget!=null ? Double.valueOf(budget) : null, null, false, taste), signalsFor(pool));
   if(wantNew) ranked = skipKnown(ranked, me);
   String caveats = caveats(recommender.tasteCaveats(taste, all), honesty);
   int n = Math.min(5, ranked.length);
   StringBuilder list = new StringBuilder();
   String[] used = new String[24]; int uc = 0;
   for(int i=0;i<n;i++) {
    Recommender.Scored sc = ranked[i];
    for(String u:sc.usedNotes) { // v3 "Used your notes": only notes that changed a listed pick's score
     boolean seen = false;
     for(int k=0;k<uc;k++) if(used[k].equals(u)) seen = true;
     if(!seen && uc<used.length) used[uc++] = u;
    }
    list.append(i+1).append(". ").append(sc.restaurant.getName());
    String mine = personalReason(sc.restaurant.getId(), me);
    if(sc.reasons.length>0) list.append(" — ").append(String.join("; ", sc.reasons)).append(mine==null ? "" : "; "+mine);
    else if(mine!=null) list.append(" — ").append(mine);
    if(sc.misses.length>0) list.append(" (note: ").append(String.join("; ", sc.misses)).append(")");
    list.append('\n');
   }
   String head = wantNew ? "Somewhere new for you (not in your Saved or ride history)" : "Top picks from our list";
   String text = head+(understood.isEmpty() ? "" : " for "+understood)+":\n"+list+honesty+caveats+areaNote;
   d = Draft.text(text.trim()).compose("RANKED RESTAURANTS (Java-scored, best first):\n"+list+"UNDERSTOOD: "+understood+"\n"
    + (honesty.isEmpty() && caveats.isEmpty() ? "" : "DATA LIMITS:"+honesty+caveats+"\n") + (areaNote.isEmpty() ? "" : "NOTE:"+areaNote+"\n")
    + notesForAi,
    "Present the top pick and one or two alternatives using only the given reasons and notes. You may mention which of the student's "
    + "taste notes a pick matches, exactly as the reasons say.");
   d.maxWords = 100;
   d.usedNotes = new String[uc];
   for(int k=0;k<uc;k++) d.usedNotes[k] = used[k];
   d.suggestions = foodChips(ctx, cuisine, spicy, area);
  }
  d.action(new TurnResult.Action("fill_search", "Use these filters in Discover", (cuisine!=null ? cuisine : "")+"|"+(budget!=null ? budget : "")));
  if(area!=null) d.action(new TurnResult.Action("fill_carpool", "Find ride-buddies to "+area, area+"|"+departureOrEmpty(ctx)+"|||"));
  memory.offer(ctx, d);                         // "I'm vegetarian" → a "Remember this" button
  memory.offerCuisine(ctx, d, cuisine, taste);  // the same cuisine twice → ask once
  return d;
 }

 /** "SS 2", "ss2" and "SS2" are the same place. */
 private static String squash(String s) { return s==null ? "" : s.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]", ""); }

 /** The places whose zone or address names the area (plain array, counted first). */
 static Restaurant[] inArea(Restaurant[] all, String area) {
  String a = squash(area);
  if(a.length()<2) return all;
  int n = 0;
  for(Restaurant r : all) if(squash(r.getZoneName()).contains(a) || squash(r.getAddress()).contains(a)) n++;
  Restaurant[] out = new Restaurant[n];
  int k = 0;
  for(Restaurant r : all) if(squash(r.getZoneName()).contains(a) || squash(r.getAddress()).contains(a)) out[k++] = r;
  return out;
 }

 /** Drops places whose known price (the same price the Recommender scores) is above the budget; unknown prices stay. */
 static Restaurant[] withinBudget(Restaurant[] all, int budget) {
  int n = 0;
  for(Restaurant r : all) if(knownPrice(r)<=0 || knownPrice(r)<=budget) n++;
  Restaurant[] out = new Restaurant[n];
  int k = 0;
  for(Restaurant r : all) if(knownPrice(r)<=0 || knownPrice(r)<=budget) out[k++] = r;
  return out;
 }
 private static double knownPrice(Restaurant r) {
  if(r.getPriceLevel()>0) return r.getPriceLevel();
  Double max = r.getMaxPriceRM();
  return max!=null && max>0 ? max : 0;
 }

 /** "you saved it" / "you rode there on Fri 27 Nov" for one of the student's own places, else null. */
 static String personalReason(String restaurantId, StudentContext me) {
  if(me==null) return null;
  if(me.saved(restaurantId)) return "you saved it";
  com.foodnotfound.service.RideHistory.Entry e = me.lastRideTo(restaurantId);
  if(e==null || e.when()==null) return null;
  return "you rode there on "+e.when().getDayOfWeek().getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.ENGLISH)
   +" "+e.when().getDayOfMonth()+" "+e.when().getMonth().getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.ENGLISH);
 }

 /** "somewhere new": the same ranking without places the student saved or rode to (order kept). */
 static Recommender.Scored[] skipKnown(Recommender.Scored[] ranked, StudentContext me) {
  int n = 0;
  for(Recommender.Scored sc : ranked) if(!me.saved(sc.restaurant.getId()) && me.lastRideTo(sc.restaurant.getId())==null) n++;
  Recommender.Scored[] out = new Recommender.Scored[n];
  int k = 0;
  for(Recommender.Scored sc : ranked) if(!me.saved(sc.restaurant.getId()) && me.lastRideTo(sc.restaurant.getId())==null) out[k++] = sc;
  return out;
 }

 /** Follow-ups after a ranked list; "Remember I like …" only for a signed-in student who hasn't saved it yet. */
 private String[] foodChips(TurnContext ctx, String cuisine, boolean spicy, String area) {
  String[] out = new String[3]; int n = 0;
  out[n++] = "Cheaper options";
  out[n++] = "Somewhere near "+(area!=null ? area : "SS2");
  if(ctx.signedIn() && (cuisine!=null || spicy)) {
   String note = "I like "+(spicy ? "spicy " : "")+(cuisine!=null ? cuisine+" food" : "food");
   if(!preferences.hasNote(ctx.userId(), note)) out[n++] = "Remember "+note;
  }
  String[] exact = new String[n];
  for(int i=0;i<n;i++) exact[i] = out[i];
  return exact;
 }

 /** The data-limit lines for the notes, minus anything the dietary/spicy honesty line already said. */
 private static String caveats(String[] lines, String honesty) {
  StringBuilder b = new StringBuilder();
  for(String l:lines) {
   if(honesty.contains("Halal") && l.startsWith("Halal")) continue;
   if(honesty.contains("spicy") && l.contains("spiciness")) continue;
   b.append(' ').append(l);
  }
  return b.toString();
 }

 private static String understood(String cuisine, Integer budget, boolean spicy, String dietary, String area, String date) {
  StringBuilder b = new StringBuilder();
  if(cuisine!=null) add(b, cuisine);
  if(spicy) add(b, "spicy");
  if(dietary!=null && !dietary.equalsIgnoreCase(cuisine)) add(b, dietary); // "vegetarian" is both a cuisine and a diet — say it once
  if(budget!=null) add(b, "under RM"+budget+" per person");
  if(area!=null) add(b, "near "+area);
  if(date!=null) {
   LocalDate d = LocalDate.parse(date);
   add(b, d.equals(TimeUtil.now().toLocalDate()) ? "today" : WhenParser.dayLabel(d));
  }
  return b.toString();
 }

 private static String honesty(String dietary, boolean spicy) {
  String out = "";
  if(dietary!=null) out += " "+dietary+" status isn't in our data yet — please check with the restaurant before you go.";
  if(spicy) out += " How spicy a place is isn't in our data, so I can't rank by it.";
  return out;
 }

 private static void add(StringBuilder b, String s) { if(b.length()>0) b.append(", "); b.append(s); }

 private static String departureOrEmpty(TurnContext ctx) {
  LocalDateTime dep = ctx.slots().get("time")==null ? null : ctx.departure();
  if(dep==null || dep.isBefore(ctx.now.plusMinutes(ctx.minLeadMinutes))) return ""; // never prefill a past time
  return TimeUtil.minutes(dep);
 }

 private Recommender.ReviewSignals[] signalsFor(Restaurant[] all) {
  Recommender.ReviewSignals[] out = new Recommender.ReviewSignals[all.length];
  for(int i=0;i<all.length;i++) {
   String id = all[i].getId()!=null ? all[i].getId() : all[i].getName();
   Review[] rs = id==null ? new Review[0] : reviews.getByRestaurant(id);
   out[i] = recommender.signalsFromReviews(rs);
  }
  return out;
 }
}
