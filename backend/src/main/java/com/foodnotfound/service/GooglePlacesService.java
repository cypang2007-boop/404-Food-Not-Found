package com.foodnotfound.service;
import org.springframework.stereotype.Service;
import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Google Places integration (team decision: Google is the only external review source).
 * Text Search finds the Place ID for a restaurant name near its coordinates,
 * Place Details (new Places API) then returns rating + up to five live reviews.
 * Reviews are served through ExternalReviewsController and NEVER persisted to any data file.
 * If the API key is missing or any call fails, results are simply empty so the
 * internal review module always works independently.
 */
@Service
public class GooglePlacesService {
 private static final String PLACES_BASE = "https://places.googleapis.com/v1/places";
 private static final String FIELD_MASK = "places.id,places.displayName,places.rating,places.userRatingCount,"
  + "id,displayName,rating,userRatingCount,reviews";

 private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
 private String apiKey = "";
 private boolean configured = false;
 /** The same key from backend/src/main/resources/config.properties, next to the other keys (Spring imports that file). */
 @org.springframework.beans.factory.annotation.Value("${GOOGLE_PLACES_API_KEY:}")
 private String springKey;
 // App-side daily quota caps (defence against runaway loops / leaked keys).
 private static final int PLACES_DAILY_LIMIT = 200;
 private int dailyCount = 0;
 private String dailyDate = "";

 @PostConstruct
 public void loadKey() {
  // Read the key from config.properties (git-ignored): the repo root or backend/ first, then the one in
  // src/main/resources with the other keys; fall back to env var; empty or replace_me = disabled.
  for (Path p : new Path[]{Paths.get("..", "config.properties").normalize(), Paths.get("config.properties")}) {
   try {
    if (Files.exists(p)) {
     for (String line : Files.readAllLines(p, StandardCharsets.UTF_8)) {
      if (line.startsWith("GOOGLE_PLACES_API_KEY=")) {
       String v = line.substring("GOOGLE_PLACES_API_KEY=".length()).trim();
       if (!v.isBlank() && !"replace_me".equals(v)) { apiKey = v; configured = true; }
      }
     }
    }
   } catch (IOException e) { System.err.println("Config read failed: " + e.getMessage()); }
  }
  if (!configured && springKey != null) {
   String v = springKey.trim();
   if (!v.isBlank() && !"replace_me".equals(v)) { apiKey = v; configured = true; }
  }
  if (!configured) {
   String env = System.getenv("GOOGLE_PLACES_API_KEY");
   if (env != null && !env.isBlank()) { apiKey = env.trim(); configured = true; }
  }
  System.out.println("Google Places service: " + (configured ? "key loaded (reviews enabled)" : "no key configured (external reviews disabled, internal reviews unaffected)"));
 }

 public boolean isConfigured() { return configured; }

 /** True once per calendar day; resets the counter when the date rolls over. */
 private synchronized boolean quotaAvailable() {
  String today = java.time.LocalDate.now().toString();
  if (!today.equals(dailyDate)) { dailyDate = today; dailyCount = 0; }
  if (dailyCount >= PLACES_DAILY_LIMIT) {
   System.err.println("Google Places daily limit (" + PLACES_DAILY_LIMIT + ") reached; external reviews disabled until tomorrow.");
   return false;
  }
  return true;
 }

 private synchronized void countCall() {
  String today = java.time.LocalDate.now().toString();
  if (!today.equals(dailyDate)) { dailyDate = today; dailyCount = 0; }
  dailyCount++;
 }

 // Team decision (UI Kit route): the backend only resolves the Google Place ID;
 // the frontend renders rating+reviews itself via <gmp-place-details> (Places UI Kit).
 // Text Search here requests only places.id, so it is billed as Text Search Essentials (IDs Only),
 // not the Pro tier that displayName would trigger.
 /** The Place ID; "" when Google answered but had no match; null when not configured or the call failed. */
 public String findPlaceIdOnly(String restaurantName, double lat, double lon) {
  if (!configured || restaurantName == null || restaurantName.isBlank()) return null;
  if (!quotaAvailable()) return null;
  try {
   return findPlaceId(restaurantName, lat, lon);
  } catch (Exception e) {
   System.err.println("Google Places lookup failed: " + e.getMessage());
   return null;
  }
 }

 // Returns null when not configured / not found; never throws for business-flow failures.
 public ExternalRating fetchRatingAndReviews(String restaurantName, double lat, double lon) {
  if (!configured || restaurantName == null || restaurantName.isBlank()) return null;
  if (!quotaAvailable()) return null;
  try {
   String placeId = findPlaceId(restaurantName, lat, lon);
   if (placeId == null || placeId.isEmpty()) return null;
   return fetchDetails(placeId);
  } catch (Exception e) {
   System.err.println("Google Places lookup failed (serving empty external section): " + e.getMessage());
   return null;
  }
 }

 /** About 300 m in degrees of latitude (1 degree is about 111 km). */
 static final double MATCH_BOX_DEG = 0.0027;

 /**
  * Text Search body that only accepts places inside a small box around our restaurant.
  * locationBias was only a preference, so a same-name branch far away (e.g. in Puchong) could be returned;
  * locationRestriction makes "nothing nearby" a no-match instead of a wrong shop.
  * Postcondition: the box is MATCH_BOX_DEG on each side of (lat, lon).
  */
 static String searchBody(String name, double lat, double lon) {
  return "{\"textQuery\":" + json(name) + ",\"locationRestriction\":{\"rectangle\":{"
   + "\"low\":{\"latitude\":" + (lat - MATCH_BOX_DEG) + ",\"longitude\":" + (lon - MATCH_BOX_DEG) + "},"
   + "\"high\":{\"latitude\":" + (lat + MATCH_BOX_DEG) + ",\"longitude\":" + (lon + MATCH_BOX_DEG) + "}}}}";
 }

 private String findPlaceId(String name, double lat, double lon) throws IOException, InterruptedException {
  String body = searchBody(name, lat, lon);
  HttpRequest req = HttpRequest.newBuilder(URI.create(PLACES_BASE + ":searchText"))
   .header("Content-Type", "application/json")
   .header("X-Goog-Api-Key", apiKey)
   .header("X-Goog-FieldMask", "places.id")
   .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
   .timeout(Duration.ofSeconds(10))
   .build();
  HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
  if (res.statusCode() != 200) { System.err.println("Text Search HTTP " + res.statusCode()); return null; }
  countCall();
  // Minimal manual parse (no JSON library in scaffold): extract first "id":"..." occurrence; none = no match ("").
  String id = extractJsonString(res.body(), "id");
  return id == null ? "" : id;
 }

 private ExternalRating fetchDetails(String placeId) throws IOException, InterruptedException {
  HttpRequest req = HttpRequest.newBuilder(URI.create(PLACES_BASE + "/" + placeId))
   .header("X-Goog-Api-Key", apiKey)
   .header("X-Goog-FieldMask", FIELD_MASK.replace("places.id,places.displayName,places.rating,places.userRatingCount,", ""))
   .GET()
   .timeout(Duration.ofSeconds(10))
   .build();
  HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
  if (res.statusCode() != 200) { System.err.println("Place Details HTTP " + res.statusCode() + ": " + res.body()); return null; }
  String json = res.body();
  ExternalRating r = new ExternalRating();
  r.placeId = placeId;
  r.name = extractJsonString(json, "displayName"); // fallback text
  String textRaw = extractJsonString(json, "text");
  if (textRaw != null) r.name = textRaw;
  r.rating = extractJsonNumber(json, "rating");
  r.count = (int) extractJsonNumber(json, "userRatingCount");
  r.reviews = extractReviews(json);
  return r;
 }

 // Extracts the "reviews":[{"authorAttribution":{"displayName":"..."},"text":{"text":"..."},"relativePublishTimeDescription":"..."}...] block.
 private List<ExternalRating.ExternalReview> extractReviews(String json) {
  List<ExternalRating.ExternalReview> out = new ArrayList<>();
  int i = json.indexOf("\"reviews\":");
  if (i < 0) return out;
  String slice = json.substring(i);
  int pos = 0;
  while (out.size() < 5) {
   int author = findKey(slice, pos, "displayName", null);
   if (author < 0) break;
   String authorName = "";
   int aStart = slice.indexOf('"', author + 4);
   int aEnd = aStart >= 0 ? slice.indexOf('"', aStart + 1) : -1;
   if (aStart >= 0 && aEnd > aStart) authorName = slice.substring(aStart + 1, aEnd);
   int textKey = findKey(slice, pos, "text", "{");
   String reviewText = "";
   if (textKey >= 0) {
    int tStart = slice.indexOf('"', textKey + 4); // opening quote of the text value
    int tEnd = tStart >= 0 ? slice.indexOf('"', tStart + 1) : -1;
    if (tStart >= 0 && tEnd > tStart) reviewText = unescape(slice.substring(tStart + 1, tEnd));
   }
   int timeKey = findKey(slice, pos, "relativePublishTimeDescription", null);
   String relTime = "";
   if (timeKey >= 0) {
    int rStart = slice.indexOf('"', timeKey + 4);
    int rEnd = rStart >= 0 ? slice.indexOf('"', rStart + 1) : -1;
    if (rStart >= 0 && rEnd > rStart) relTime = slice.substring(rStart + 1, rEnd);
   }
   ExternalRating.ExternalReview r = new ExternalRating.ExternalReview();
   r.author = authorName; r.text = reviewText; r.relativeTime = relTime;
   out.add(r);
   pos = Math.max(author, Math.max(textKey, timeKey)) + 40;
  }
  return out;
 }

 // Finds the index of "key" (tolerating whitespace after the colon) at or after pos; when nested is "{", requires the value to start with '{'.
 private int findKey(String json, int pos, String key, String nested) {
  int i = pos;
  while (true) {
   i = json.indexOf("\"" + key + "\"", i);
   if (i < 0) return -1;
   int colon = json.indexOf(':', i + key.length() + 2);
   int next = colon >= 0 ? colon + 1 : -1;
   while (next >= 0 && next < json.length() && json.charAt(next) == ' ') next++;
   if (colon < 0) return -1;
   if (nested == null || (next < json.length() && json.charAt(next) == '{')) return i;
   i = i + key.length() + 2;
  }
 }

 private String extractJsonString(String json, String key) {
  int i = json.indexOf("\"" + key + "\"");
  if (i < 0) return null;
  int colon = json.indexOf(':', i + key.length() + 2);
  if (colon < 0) return null;
  int q = json.indexOf('"', colon);
  if (q < 0 || json.charAt(q - 1) == '{' || json.charAt(q - 1) == ',') { /* ok */ }
  if (q < 0) return null;
  int start = q + 1;
  int end = json.indexOf('"', start);
  // handle escaped quotes inside value
  while (end > 0 && json.charAt(end - 1) == '\\') end = json.indexOf('"', end + 1);
  return end > start ? unescape(json.substring(start, end)) : null;
 }

 private double extractJsonNumber(String json, String key) {
  int i = json.indexOf("\"" + key + "\"");
  if (i < 0) return 0;
  int colon = json.indexOf(':', i + key.length() + 2);
  if (colon < 0) return 0;
  int start = colon + 1;
  while (start < json.length() && json.charAt(start) == ' ') start++;
  int end = start;
  while (end < json.length() && (Character.isDigit(json.charAt(end)) || json.charAt(end) == '.' || json.charAt(end) == '-')) end++;
  try { return Double.parseDouble(json.substring(start, end)); } catch (NumberFormatException e) { return 0; }
 }

 private String unescape(String s) { return s == null ? null : s.replace("\\\"", "\"").replace("\\\\", "\\"); }

 private static String json(String s) { return "\"" + s.replace("\"", "\\\"") + "\""; }

 // Simple holder for the external rating payload (plain fields, matches TEAM_API_CONTRACT.md).
 public static class ExternalRating {
  public String placeId;
  public String name;
  public double rating;
  public int count;
  public List<ExternalReview> reviews = new ArrayList<>();
  public static class ExternalReview {
   public String author;
   public String text;
   public String relativeTime;
  }
 }
}
