package com.foodnotfound.service;

import com.foodnotfound.model.Restaurant;
import com.foodnotfound.util.TasteTagger;

/**
 * Scores one restaurant against a student's tastes and what they did in the app, and says why in short chips
 * ("Japanese · you like it", "RM12 · in your budget"). Used by "For you", "Why this suits you",
 * "You may also like" and group picks.
 * Honest by rule: only facts the dataset has count. An unknown price, cuisine or halal status is never a match;
 * a place a student's note rules out (an avoided cuisine, "not halal" for halal-only) is excluded, never shown.
 */
public final class TasteMatcher {
 private TasteMatcher() {}

 /** Below this score a restaurant is ruled out (an avoid or a diet conflict). */
 public static final int EXCLUDED = -100;

 /** The outcome for one restaurant: score (higher = better), good = reasons it fits, bad = honest misses. */
 public record Match(Restaurant restaurant, int score, String[] good, String[] bad) {
  public boolean excluded() { return score<=EXCLUDED; }
 }

 /**
  * What the student's own activity says (built by SmartService from ActivityLog): cuisines they keep opening
  * or saving, with counts. Both arrays have the same length.
  */
 public record Habits(String[] cuisines, int[] counts) {
  public static Habits none() { return new Habits(new String[0], new int[0]); }
  int countFor(Restaurant r) {
   for(int i=0;i<cuisines.length;i++) if(Recommender.cuisineMatches(r, cuisines[i])) return counts[i];
   return 0;
  }
 }

 /**
  * Precondition: r is not null; taste and habits may be null (guest, nothing saved).
  * Postcondition: at most 3 good and 2 bad chips; score EXCLUDED or lower when a note rules the place out.
  */
 public static Match match(Restaurant r, PreferenceManager.Summary taste, Habits habits, Recommender.ReviewSignals reviews) {
  String[] good = new String[3]; int g = 0;
  String[] bad = new String[2]; int b = 0;
  int score = 0;
  String listing = (r.getName()==null ? "" : r.getName())+" "+(r.getCuisine()==null ? "" : r.getCuisine());
  double price = Recommender.price(r);
  if(taste!=null) {
   for(PreferenceManager.Item it : taste.avoids) {
    String v = it.value();
    boolean hit = v.startsWith("cuisine:") ? Recommender.cuisineMatches(r, v.substring(8))
     : v.equals("seafood") ? Recommender.cuisineMatches(r, "Seafood")
     : TasteTagger.isFlavour(v) ? TasteTagger.mentionsFlavour(listing, v) : TasteTagger.mentionsThing(listing, v);
    if(hit) return new Match(r, EXCLUDED, new String[0], new String[]{"You avoid "+TasteTagger.display(v.startsWith("cuisine:") ? v.substring(8) : v)});
   }
   for(PreferenceManager.Item it : taste.diet) {
    String v = it.value();
    if(v.equals("halal")) {
     if("NOT_HALAL".equals(r.getHalal()) || !"HALAL".equals(r.getHalal())) // unknown is not halal-certain: left out
      return new Match(r, EXCLUDED, new String[0], new String[]{"Not tagged halal"});
     score += 2; g = add(good, g, "Halal (tagged)");
    }
    if(v.equals("no-pork") && TasteTagger.mentionsThing(listing, "pork")) return new Match(r, EXCLUDED, new String[0], new String[]{"Pork on the listing"});
    if(v.equals("no-beef") && TasteTagger.mentionsThing(listing, "beef")) return new Match(r, EXCLUDED, new String[0], new String[]{"Beef on the listing"});
    if((v.equals("vegetarian") || v.equals("vegan")) && Recommender.cuisineMatches(r, "Vegetarian")) { score += 3; g = add(good, g, "Vegetarian"); }
   }
   for(PreferenceManager.Item it : taste.likes) {
    String v = it.value();
    if(v.startsWith("cuisine:") && Recommender.cuisineMatches(r, v.substring(8))) { score += 3; g = add(good, g, r.getCuisine()+" · you like it"); }
    else if(v.startsWith("flavour:") && TasteTagger.mentionsFlavour(listing, v.substring(8))) { score += 2; g = add(good, g, cap(TasteTagger.display(v.substring(8)))+" · your taste"); }
   }
   if(taste.budget!=null && price>0) {
    int max = taste.maxBudget();
    if(price<=max) { score += 2; g = add(good, g, "RM"+whole(price)+" · in your budget"); }
    else { score -= 2; b = add(bad, b, "RM"+whole(price)+" · over your RM"+max); }
   }
   for(PreferenceManager.Item it : taste.favourites)
    if(r.getId()!=null && it.value().equals("restaurant:"+r.getId())) { score += 1; g = add(good, g, "You saved it"); }
  }
  if(habits!=null) {
   int n = habits.countFor(r);
   if(n>=2) { score += Math.min(n, 4); g = add(good, g, r.getCuisine()+" · you often look"); }
  }
  if(reviews!=null && reviews.internalReviewCount>=2 && reviews.internalAvgStars>=4) {
   score += 1; g = add(good, g, "Students rate it "+oneDecimal(reviews.internalAvgStars)+"★");
  }
  return new Match(r, score, copy(good, g), copy(bad, b));
 }

 private static int add(String[] arr, int n, String text) {
  for(int i=0;i<n;i++) if(arr[i].equals(text)) return n;
  if(n<arr.length) arr[n++] = text;
  return n;
 }
 private static String[] copy(String[] a, int n) { String[] o = new String[n]; for(int i=0;i<n;i++) o[i] = a[i]; return o; }
 private static String cap(String s) { return s==null || s.isEmpty() ? "" : Character.toUpperCase(s.charAt(0))+s.substring(1); }
 private static String whole(double d) { return d==Math.floor(d) ? String.valueOf((long)d) : String.valueOf(Math.round(d*10)/10.0); }
 private static String oneDecimal(double d) { return String.valueOf(Math.round(d*10)/10.0); }
}
