package com.foodnotfound.service;

import com.foodnotfound.model.Restaurant;
import com.foodnotfound.util.AreaDirectory;
import com.foodnotfound.util.CuisineDirectory;
import org.springframework.stereotype.Service;

/**
 * Off-campus restaurant directory and filtering within 10 km of Universiti Malaya.
 * Assignment requirement: plain array + separate counter.
 */
@Service
public class RestaurantManager {
 public static final double UM_LAT = 3.1209;
 public static final double UM_LON = 101.6538;
 public static final double MAX_RADIUS_KM = 10.0;
 private static final double CAMPUS_EXCLUSION_KM = 0.35;

 private final Restaurant[] restaurants = new Restaurant[500];
 private int restaurantCount = 0;

 public record SearchResult(Restaurant[] exactMatches, Restaurant[] alternativeMatches, int total, boolean relaxed, String message) {}

 public synchronized Restaurant[] getAll() {
  Restaurant[] result = new Restaurant[restaurantCount];
  for(int i=0;i<restaurantCount;i++) result[i] = restaurants[i];
  return result;
 }

 public synchronized Restaurant getById(String id) {
  if(id==null || id.isBlank()) return null;
  String needle = id.trim();
  for(int i=0;i<restaurantCount;i++) {
   if(needle.equals(restaurants[i].getId())) return restaurants[i];
  }
  return null;
 }

 public synchronized void add(Restaurant r) {
  if(r==null) throw new IllegalArgumentException("Restaurant is required");
  if(r.getId()!=null) {
   for(int i=0;i<restaurantCount;i++) {
    if(r.getId().equals(restaurants[i].getId())) { restaurants[i] = r; return; }
   }
  }
  if(restaurantCount>=restaurants.length) throw new IllegalStateException("Restaurant storage full");
  restaurants[restaurantCount++] = r;
 }

 public synchronized Restaurant[] filter(String cuisine, Double minBudget, Double maxBudget,
                                         Double minimumRating, Double radiusKm, String query, String area) {
  double maxKm = effectiveRadius(radiusKm);
  Restaurant[] matches = new Restaurant[restaurantCount];
  int n = 0;
  for(int i=0;i<restaurantCount;i++) {
   Restaurant r = restaurants[i];
   if(!eligibleOffCampus(r, maxKm)) continue;
   if(!matchesFilters(r, cuisine, minBudget, maxBudget, minimumRating, query, area)) continue;
   matches[n++] = r;
  }
  return sortedCopy(matches, n);
 }

 public synchronized SearchResult search(String cuisine, Double minBudget, Double maxBudget,
                                         Double minimumRating, Double radiusKm, String query, String area) {
  Restaurant[] exact = filter(cuisine, minBudget, maxBudget, minimumRating, radiusKm, query, area);
  if(exact.length > 0) {
   return new SearchResult(exact, new Restaurant[0], exact.length, false,
    "Found " + exact.length + " exact match" + (exact.length == 1 ? "" : "es") + " within " + trimKm(effectiveRadius(radiusKm)) + " km of UM.");
  }
  // Progressive relaxation: drop rating floor, widen budget, drop budget for same cuisine, then broaden cuisine
  Restaurant[] relaxed = new Restaurant[0];
  String note = null;
  if(minimumRating != null) {
   relaxed = filter(cuisine, minBudget, maxBudget, null, radiusKm, query, area);
   if(relaxed.length > 0) note = "No exact matches met the minimum rating; showing alternatives without the rating filter.";
  }
  if(relaxed.length == 0 && maxBudget != null) {
   relaxed = filter(cuisine, minBudget, maxBudget * 1.5, null, radiusKm, query, area);
   if(relaxed.length > 0) note = "No exact matches within RM" + trimKm(maxBudget) + "; showing alternatives up to RM" + trimKm(maxBudget * 1.5) + ".";
  }
  if(relaxed.length == 0 && cuisine != null && !cuisine.isBlank() && (maxBudget != null || minBudget != null || minimumRating != null)) {
   relaxed = filter(cuisine, null, null, null, radiusKm, query, area);
   if(relaxed.length > 0) note = "No " + cuisine.trim() + " spots matched all budget/rating filters; showing all " + cuisine.trim() + " spots nearby.";
  }
  if(relaxed.length == 0 && cuisine != null && !cuisine.isBlank()) {
   relaxed = filter(null, minBudget, maxBudget, null, radiusKm, query, area);
   if(relaxed.length > 0) note = "No exact matches for " + cuisine.trim() + "; showing other cuisines within your budget.";
  }
  if(relaxed.length == 0) {
   return new SearchResult(new Restaurant[0], new Restaurant[0], 0, false,
    "No off-campus restaurants matched those filters within 10 km of UM.");
  }
  return new SearchResult(new Restaurant[0], relaxed, relaxed.length, true, note);
 }

 public static double distanceFromUmKm(Restaurant r) {
  if(r == null || !hasCoords(r)) return -1;
  return haversineKm(UM_LAT, UM_LON, r.getLatitude(), r.getLongitude());
 }

 public static boolean isCampusOutlet(Restaurant r) {
  if(r == null) return false;
  if(hasCoords(r) && distanceFromUmKm(r) < CAMPUS_EXCLUSION_KM) return true;
  String addr = r.getAddress() == null ? "" : r.getAddress().toLowerCase();
  String name = r.getName() == null ? "" : r.getName().toLowerCase();
  return addr.contains("universiti malaya") || addr.contains("university of malaya") || addr.contains("um campus")
   || name.contains("um campus") || name.contains("kafeteria") && addr.contains("um");
 }

 private static boolean eligibleOffCampus(Restaurant r, double maxKm) {
  if(r == null || isCampusOutlet(r)) return false;
  if(!hasCoords(r)) return true;
  return distanceFromUmKm(r) <= maxKm;
 }

 private static boolean matchesFilters(Restaurant r, String cuisine, Double minBudget, Double maxBudget,
                                       Double minimumRating, String query, String area) {
  if(cuisine != null && !cuisine.isBlank()) {
   String c = cuisine.trim();
   boolean ok = CuisineDirectory.sameCuisine(r.getCuisine(), c)
    || containsIgnoreCase(r.getCuisine(), c)
    || containsIgnoreCase(r.getName(), c);
   if(!ok) return false;
  }
  if(minBudget != null && minBudget > 0) {
   if(r.getPriceLevel() <= 0 || r.getPriceLevel() < minBudget) return false;
  }
  if(maxBudget != null && maxBudget > 0) {
   if(r.getPriceLevel() <= 0 || r.getPriceLevel() > maxBudget) return false;
  }
  if(minimumRating != null && minimumRating > 0) {
   if(r.getExternalRating() < minimumRating) return false;
  }
  if(area != null && !area.isBlank()) {
   String wantedArea = AreaDirectory.canonicalName(area.trim());
   String found = AreaDirectory.findInText((r.getAddress() == null ? "" : r.getAddress()) + " " + (r.getName() == null ? "" : r.getName()));
   boolean areaOk = (found != null && found.equalsIgnoreCase(wantedArea))
    || containsIgnoreCase(r.getAddress(), area.trim())
    || containsIgnoreCase(r.getName(), area.trim());
   if(!areaOk) return false;
  }
  if(query != null && !query.isBlank()) {
   String q = query.trim();
   boolean qOk = containsIgnoreCase(r.getName(), q)
    || containsIgnoreCase(r.getCuisine(), q)
    || containsIgnoreCase(r.getAddress(), q)
    || CuisineDirectory.sameCuisine(r.getCuisine(), q);
   if(!qOk) return false;
  }
  return true;
 }

 private static Restaurant[] sortedCopy(Restaurant[] list, int count) {
  Restaurant[] out = new Restaurant[count];
  for(int i=0;i<count;i++) out[i] = list[i];
  for(int i=1;i<count;i++) {
   Restaurant key = out[i];
   int j = i - 1;
   while(j >= 0 && compareOrder(key, out[j]) < 0) {
    out[j + 1] = out[j];
    j--;
   }
   out[j + 1] = key;
  }
  return out;
 }

 private static int compareOrder(Restaurant a, Restaurant b) {
  int ratingCmp = Double.compare(b.getExternalRating(), a.getExternalRating());
  if(ratingCmp != 0) return ratingCmp;
  double da = hasCoords(a) ? distanceFromUmKm(a) : 999.0;
  double db = hasCoords(b) ? distanceFromUmKm(b) : 999.0;
  return Double.compare(da, db);
 }

 private static double effectiveRadius(Double radiusKm) {
  if(radiusKm == null || radiusKm <= 0) return MAX_RADIUS_KM;
  return Math.min(MAX_RADIUS_KM, Math.max(0.5, radiusKm));
 }

 private static boolean hasCoords(Restaurant r) {
  return r.getLatitude() != 0.0 || r.getLongitude() != 0.0;
 }

 private static boolean containsIgnoreCase(String text, String needle) {
  return text != null && needle != null && text.toLowerCase().contains(needle.toLowerCase());
 }

 private static double haversineKm(double lat1, double lon1, double lat2, double lon2) {
  double dLat = Math.toRadians(lat2 - lat1);
  double dLon = Math.toRadians(lon2 - lon1);
  double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
   + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
   * Math.sin(dLon / 2) * Math.sin(dLon / 2);
  return 6371.0 * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
 }

 private static String trimKm(double v) {
  return v == Math.rint(v) ? String.valueOf((long) v) : String.format("%.1f", v);
 }
}
