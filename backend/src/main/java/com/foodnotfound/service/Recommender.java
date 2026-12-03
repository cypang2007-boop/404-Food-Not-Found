package com.foodnotfound.service;
import com.foodnotfound.model.Restaurant;
import com.foodnotfound.model.Review;
import com.foodnotfound.util.CuisineDirectory;
import com.foodnotfound.util.TasteTagger;
import org.springframework.stereotype.Service;

/**
 * Deterministic, explainable restaurant recommender — spec v2 §5 + blueprint alignment:
 * - Internal star ratings and external ratings are SEPARATE criteria, each labelled
 *   by source, never blended (blueprint §3.5).
 * - Review Intelligence aspects (module 3) feed budget/waiting-time signals —
 *   first-party written feedback only, never external review text (framework §3.3).
 * - Missing data never satisfies a criterion; it becomes a labelled miss.
 * - Every point is attributed in reasons[]; the AI composer can only narrate these.
 * - Module 5 taste notes: likes boost, avoids penalise, each effect names the note it came from
 *   ("matches your note “I love spicy food”"). A note can never satisfy a criterion the data can't check
 *   (spiciness, halal status, opening hours) — tasteCaveats() says so honestly instead. What the student
 *   typed in THIS search always wins: a note's budget/rating only applies when the search has none.
 */
@Service
public class Recommender {

 public static class Scored {
  public final Restaurant restaurant;
  public final int score;
  public final String[] reasons;
  public final String[] misses;
  /** v3 "Used your notes": labels of the taste-note tags that changed this restaurant's score (never guessed). */
  public final String[] usedNotes;
  public Scored(Restaurant r, int score, String[] reasons, String[] misses) { this(r, score, reasons, misses, new String[0]); }
  public Scored(Restaurant r, int score, String[] reasons, String[] misses, String[] usedNotes) {
   this.restaurant=r; this.score=score; this.reasons=reasons; this.misses=misses; this.usedNotes=usedNotes;
  }
 }

 /** Intent slots + saved preferences + review-derived signals. All nullable. */
 public static class Intent {
  public final String cuisine; public final Double maxBudget; public final Double minRating;
  public final String prefCuisine; public final Double prefMaxBudget;
  public final boolean wantsQuick; // "quick meal" → waiting-time penalty
  public final PreferenceManager.Summary taste; // the student's taste notes (null = guest / none)
  public Intent(String cuisine, Double maxBudget, Double minRating,
                String prefCuisine, Double prefMaxBudget, boolean wantsQuick) {
   this(cuisine, maxBudget, minRating, prefCuisine, prefMaxBudget, wantsQuick, null);
  }
  /** Search slots + the student's taste notes (newest note wins per topic). */
  public Intent(String cuisine, Double maxBudget, Double minRating, boolean wantsQuick, PreferenceManager.Summary taste) {
   this(cuisine, maxBudget, minRating, null, null, wantsQuick, taste);
  }
  private Intent(String cuisine, Double maxBudget, Double minRating, String prefCuisine, Double prefMaxBudget,
                 boolean wantsQuick, PreferenceManager.Summary taste) {
   this.cuisine=cuisine; this.maxBudget=maxBudget; this.minRating=minRating;
   this.prefCuisine=prefCuisine; this.prefMaxBudget=prefMaxBudget; this.wantsQuick=wantsQuick;
   this.taste = taste==null || taste.isEmpty() ? null : taste;
  }
 }

 /** Per-restaurant review intelligence input (module 3 output, first-party only). */
 public static class ReviewSignals {
  public final double internalAvgStars;   // 0 when no reviews
  public final int internalReviewCount;
  public final boolean reviewsSayCheap;   // price/value aspect positive
  public final boolean reviewsSayExpensive; // price/value aspect negative
  public final boolean reviewsSaySlow;    // waiting-time aspect negative
  public ReviewSignals(double avg, int count, boolean cheap, boolean expensive, boolean slow) {
   this.internalAvgStars=avg; this.internalReviewCount=count;
   this.reviewsSayCheap=cheap; this.reviewsSayExpensive=expensive; this.reviewsSaySlow=slow;
  }
  public static ReviewSignals none() { return new ReviewSignals(0,0,false,false,false); }
 }

 public Scored[] rank(Restaurant[] restaurants, Intent intent, ReviewSignals[] signals) {
  // #96 plain arrays + counters (no List): reasons/misses per restaurant, then an insertion sort
  Scored[] scored = new Scored[restaurants.length];
  for(int i=0;i<restaurants.length;i++) {
   Restaurant r = restaurants[i];
   ReviewSignals s = (signals!=null && i<signals.length && signals[i]!=null) ? signals[i] : ReviewSignals.none();
   String[] reasons = new String[24]; int rc = 0;
   String[] misses = new String[24]; int mc = 0;
   int score = 0;
   String[] used = new String[24]; int uc = 0;

   // cuisine (primary intent)
   if(intent.cuisine!=null) {
    if(cuisineMatches(r, intent.cuisine)) { score+=3; reasons[rc++] = r.getCuisine()+" matches your cuisine"; }
    else if(r.getCuisine()!=null && !r.getCuisine().isBlank()) misses[mc++] = "cuisine is "+r.getCuisine()+", you asked for "+intent.cuisine;
   }
   // budget: menu price first, then review-observed price/value (separate, attributed)
   if(intent.maxBudget!=null) {
    if(price(r)>0) {
     if(price(r)<=intent.maxBudget) { score+=2; reasons[rc++] = "RM"+trim(price(r))+" fits your budget"; }
     else misses[mc++] = "RM"+trim(price(r))+" is above your RM"+trim(intent.maxBudget)+" budget";
    } else misses[mc++] = "menu price unknown";
    if(s.reviewsSayCheap && !s.reviewsSayExpensive) { score+=1; reasons[rc++] = "in-app reviewers say prices are reasonable"; }
    if(s.reviewsSayExpensive) misses[mc++] = "in-app reviewers mention it's expensive";
   }
   // external rating floor — labelled by source, never blended with internal
   String source = r.getExternalRatingSource()!=null ? r.getExternalRatingSource() : "external";
   if(intent.minRating!=null) {
    if(r.getExternalRating()>0) {
     if(r.getExternalRating()>=intent.minRating) { score+=2; reasons[rc++] = source+" rating "+trim(r.getExternalRating())+"★ meets your minimum"; }
     else misses[mc++] = source+" rating "+trim(r.getExternalRating())+"★ is below your "+trim(intent.minRating)+"★ minimum";
    } else misses[mc++] = "external rating unknown";
    // internal (in-app) rating is a separate criterion with its own label
    if(s.internalReviewCount>0) {
     if(s.internalAvgStars>=intent.minRating) { score+=2; reasons[rc++] = "in-app reviewers average "+trim(s.internalAvgStars)+"★ ("+reviewsText(s)+")"; }
     else misses[mc++] = "in-app average is "+trim(s.internalAvgStars)+"★ ("+reviewsText(s)+")";
    }
   } else if(s.internalReviewCount>0) {
    reasons[rc++] = "in-app reviewers average "+trim(s.internalAvgStars)+"★ ("+reviewsText(s)+")";
   }
   // waiting time (only when the user cares)
   if(intent.wantsQuick && s.reviewsSaySlow) { score-=1; misses[mc++] = "in-app reviewers report long waiting times"; }
   // preference boosts — always attributed, never silent
   if(intent.prefCuisine!=null && cuisineMatches(r, intent.prefCuisine)) { score+=1; reasons[rc++] = "matches your saved preference for "+intent.prefCuisine; }
   if(intent.prefMaxBudget!=null && price(r)>0 && price(r)<=intent.prefMaxBudget) { score+=1; reasons[rc++] = "within your usual budget (saved preference)"; }
   // module 5 taste notes — every effect names the student's own note
   if(intent.taste!=null) {
    int[] sc = {score, rc, mc, 0};
    taste(r, s, intent, reasons, misses, sc, used);
    score = sc[0]; rc = sc[1]; mc = sc[2]; uc = sc[3];
   }

   scored[i] = new Scored(r, score, copy(reasons, rc), copy(misses, mc), copy(used, uc));
  }
  // stable insertion sort, highest score first
  for(int i=1;i<scored.length;i++) {
   Scored key = scored[i]; int j = i-1;
   while(j>=0 && scored[j].score<key.score) { scored[j+1] = scored[j]; j--; }
   scored[j+1] = key;
  }
  return scored;
 }

 /** Likes, avoids, diet, budget, rating, quick service and favourites from the notes. sc = {score, reasonCount, missCount}. */
 private static void taste(Restaurant r, ReviewSignals s, Intent intent, String[] reasons, String[] misses, int[] sc, String[] used) {
  PreferenceManager.Summary t = intent.taste;
  String listing = listing(r);
  for(PreferenceManager.Item it:t.likes) {
   String v = it.value();
   if(v.startsWith("cuisine:")) {
    String c = v.substring(8);
    boolean asked = intent.cuisine!=null && CuisineDirectory.sameCuisine(intent.cuisine, c); // already scored as the search
    if(cuisineMatches(r, c) && !asked) { sc[0]+=1; add(reasons, sc, 1, r.getCuisine()+" — matches your note "+q(it)); use(used, sc, it); }
   } else if(v.startsWith("flavour:")) {
    String f = v.substring(8);
    if(TasteTagger.mentionsFlavour(listing, f)) { sc[0]+=1; add(reasons, sc, 1, "its listing says "+TasteTagger.display(f)+" — matches your note "+q(it)); use(used, sc, it); }
   }
  }
  for(PreferenceManager.Item it:t.avoids) {
   String v = it.value();
   if(v.startsWith("cuisine:")) {
    if(cuisineMatches(r, v.substring(8))) { sc[0]-=3; add(misses, sc, 2, "it's "+r.getCuisine()+" — you noted "+q(it)); use(used, sc, it); }
   } else if(v.equals("seafood") && cuisineMatches(r, "Seafood")) {
    sc[0]-=3; add(misses, sc, 2, "it's a seafood place — you noted "+q(it)); use(used, sc, it);
   } else if(TasteTagger.isFlavour(v) ? TasteTagger.mentionsFlavour(listing, v) : TasteTagger.mentionsThing(listing, v)) {
    sc[0]-=2; add(misses, sc, 2, "its listing mentions "+TasteTagger.display(v)+" — you noted "+q(it)); use(used, sc, it);
   }
  }
  for(PreferenceManager.Item it:t.diet) {
   String v = it.value();
   if((v.equals("vegetarian") || v.equals("vegan")) && cuisineMatches(r, "Vegetarian")) { sc[0]+=1; add(reasons, sc, 1, "vegetarian place — fits your note "+q(it)); use(used, sc, it); }
   if(v.equals("no-pork") && TasteTagger.mentionsThing(listing, "pork")) { sc[0]-=3; add(misses, sc, 2, "its listing mentions pork — you noted "+q(it)); use(used, sc, it); }
   if(v.equals("no-beef") && TasteTagger.mentionsThing(listing, "beef")) { sc[0]-=3; add(misses, sc, 2, "its listing mentions beef — you noted "+q(it)); use(used, sc, it); }
  }
  if(t.budget!=null && intent.maxBudget==null && intent.prefMaxBudget==null) { // the search's own budget wins
   int b = t.maxBudget();
   if(price(r)>0 && price(r)<=b) { sc[0]+=1; add(reasons, sc, 1, "RM"+trim(price(r))+" is within the RM"+b+" in your note "+q(t.budget)); use(used, sc, t.budget); }
   else if(price(r)>b) { add(misses, sc, 2, "RM"+trim(price(r))+" is above the RM"+b+" in your note "+q(t.budget)); use(used, sc, t.budget); }
  }
  if(t.rating!=null && intent.minRating==null && r.getExternalRating()>0) {
   double m = t.minRating();
   String source = r.getExternalRatingSource()!=null ? r.getExternalRatingSource() : "external";
   if(r.getExternalRating()>=m) { sc[0]+=1; add(reasons, sc, 1, source+" rating "+trim(r.getExternalRating())+"★ meets the minimum in your note "+q(t.rating)); use(used, sc, t.rating); }
   else { add(misses, sc, 2, source+" rating "+trim(r.getExternalRating())+"★ is below your note "+q(t.rating)); use(used, sc, t.rating); }
  }
  for(PreferenceManager.Item it:t.vibes)
   if(it.value().equals("quick-service") && s.reviewsSaySlow && !intent.wantsQuick) { sc[0]-=1; add(misses, sc, 2, "in-app reviewers report long waits — you noted "+q(it)); use(used, sc, it); }
  for(PreferenceManager.Item it:t.favourites)
   if(r.getId()!=null && it.value().equals("restaurant:"+r.getId())) { sc[0]+=2; add(reasons, sc, 1, "one of your saved favourites"); use(used, sc, it); }
 }

 /**
  * Honest one-liners for notes our data can't check (spiciness, halal status, ingredients, atmosphere),
  * each naming the note. Empty when there is nothing to say.
  */
 public String[] tasteCaveats(PreferenceManager.Summary t, Restaurant[] all) {
  if(t==null || t.isEmpty()) return new String[0];
  String[] out = new String[6]; int n = 0;
  for(PreferenceManager.Item it:t.likes) {
   if(!it.value().startsWith("flavour:") || n>=out.length) continue;
   String f = it.value().substring(8);
   if(anyListingSays(all, f)) continue;
   out[n++] = f.equals("spicy") ? "I can't check spiciness from our data, so your note "+q(it)+" isn't used to rank."
    : "Whether a place serves "+TasteTagger.display(f)+" isn't in our data, so your note "+q(it)+" isn't used to rank.";
  }
  for(PreferenceManager.Item it:t.diet) {
   if(n>=out.length) break;
   String v = it.value();
   if(v.equals("halal")) out[n++] = "Halal status isn't in our data — please check with the restaurant (your note "+q(it)+").";
   else if(v.equals("no-pork") || v.equals("no-beef")) out[n++] = "Ingredients aren't in our data, so please check for "+(v.equals("no-pork") ? "pork" : "beef")+" yourself (your note "+q(it)+").";
   else out[n++] = "Only restaurants listed as Vegetarian are known to fit your note "+q(it)+" — please check the others.";
  }
  StringBuilder things = new StringBuilder();
  for(PreferenceManager.Item it:t.avoids) if(!it.value().startsWith("cuisine:")) things.append(things.length()==0 ? "" : ", ").append(TasteTagger.display(it.value()));
  if(things.length()>0 && n<out.length) out[n++] = "I can only flag "+things+" when a restaurant's name or cuisine says so — check the menu too.";
  StringBuilder vibes = new StringBuilder();
  for(PreferenceManager.Item it:t.vibes) if(!it.value().equals("quick-service")) vibes.append(vibes.length()==0 ? "" : ", ").append(it.value());
  if(vibes.length()>0 && n<out.length) out[n++] = "Opening hours and atmosphere ("+vibes+") aren't in our data yet, so I can't rank by them.";
  return copy(out, n);
 }

 private static boolean anyListingSays(Restaurant[] all, String flavour) {
  if(all==null) return false;
  for(Restaurant r:all) if(TasteTagger.mentionsFlavour(listing(r), flavour)) return true;
  return false;
 }

 private static String listing(Restaurant r) {
  return (r.getName()==null ? "" : r.getName())+" "+(r.getCuisine()==null ? "" : r.getCuisine());
 }

 /** “the student's note”, shortened for long notes. */
 private static String q(PreferenceManager.Item it) {
  String t = it.noteText.replace('\n', ' ');
  return "“"+(t.length()>60 ? t.substring(0, 57)+"…" : t)+"”";
 }

 /** v3 remembers which note tag had an effect (sc[3] = count); each label once. */
 private static void use(String[] used, int[] sc, PreferenceManager.Item it) {
  if(it==null) return;
  for(int i=0;i<sc[3];i++) if(used[i].equals(it.label())) return;
  if(sc[3]<used.length) used[sc[3]++] = it.label();
 }

 /** which = 1 → sc[1] (reasons), 2 → sc[2] (misses); quietly ignores anything beyond the array. */
 private static void add(String[] arr, int[] sc, int which, String text) { if(sc[which]<arr.length) arr[sc[which]++] = text; }

 private static String reviewsText(ReviewSignals s) { return s.internalReviewCount+" review"+(s.internalReviewCount==1?"":"s"); }

 private static String[] copy(String[] a, int n) { String[] o = new String[n]; for(int i=0;i<n;i++) o[i] = a[i]; return o; }

 /** Derives review signals from first-party written reviews: Java counts, Java judges. */
 public ReviewSignals signalsFromReviews(Review[] reviews) {
  if(reviews==null || reviews.length==0) return ReviewSignals.none();
  double sum=0; int count=0, cheap=0, expensive=0, slow=0;
  for(Review rv:reviews) {
   sum += rv.getStarRating(); count++;
   String c = rv.getComment()==null ? "" : rv.getComment().toLowerCase();
   if(c.contains("cheap")||c.contains("affordable")||c.contains("worth the price")||c.contains("reasonable")) cheap++;
   if(c.contains("expensive")||c.contains("pricey")||c.contains("overpriced")) expensive++;
   if(c.contains("long wait")||c.contains("slow")||c.contains("waiting time")) slow++;
  }
  return new ReviewSignals(count==0?0:sum/count, count, cheap>0 && cheap>=expensive, expensive>0 && expensive>cheap, slow>0);
 }

 /** #63 "Sushi" matches "Japanese" via CuisineDirectory; unknown names fall back to a case-insensitive contains. */
 static boolean cuisineMatches(Restaurant r, String want) {
  if(r.getCuisine()==null || r.getCuisine().isBlank() || want==null) return false;
  return com.foodnotfound.util.CuisineDirectory.sameCuisine(r.getCuisine(), want);
 }

 /** Typical price: the hand-set price level, else the top of the dataset's price range (0 = unknown). */
 static double price(Restaurant r) {
  if(r.getPriceLevel()>0) return r.getPriceLevel();
  Double max = r.getMaxPriceRM();
  return max!=null && max>0 ? max : 0;
 }

 private static String trim(double d) {
  return d==Math.floor(d) ? String.valueOf((long)d) : String.valueOf(Math.round(d*10)/10.0);
 }
}
