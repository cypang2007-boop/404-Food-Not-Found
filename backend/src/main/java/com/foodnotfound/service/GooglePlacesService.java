package com.foodnotfound.service;
import org.springframework.stereotype.Service;
import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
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

 @PostConstruct
 public void loadKey() {
  // Read the key from config.properties (git-ignored); fall back to env var; empty = disabled.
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
  if (!configured) {
   String env = System.getenv("GOOGLE_PLACES_API_KEY");
   if (env != null && !env.isBlank()) { apiKey = env.trim(); configured = true; }
  }
  System.out.println("Google Places service: " + (configured ? "key loaded (reviews enabled)" : "no key configured (external reviews disabled, internal reviews unaffected)"));
 }

 public boolean isConfigured() { return configured; }

 // Returns null when not configured / not found; never throws for business-flow failures.
 public ExternalRating fetchRatingAndReviews(String restaurantName, double lat, double lon) {
  if (!configured || restaurantName == null || restaurantName.isBlank()) return null;
  try {
   String placeId = findPlaceId(restaurantName, lat, lon);
   if (placeId == null) return null;
   return fetchDetails(placeId);
  } catch (Exception e) {
   System.err.println("Google Places lookup failed (serving empty external section): " + e.getMessage());
   return null;
  }
 }

 private String findPlaceId(String name, double lat, double lon) throws IOException, InterruptedException {
  String body = "{\"textQuery\":" + json(name) + ",\"locationBias\":{\"circle\":{\"center\":{\"latitude\":" + lat + ",\"longitude\":" + lon + "},\"radius\":200}}}";
  HttpRequest req = HttpRequest.newBuilder(URI.create(PLACES_BASE + ":searchText"))
   .header("Content-Type", "application/json")
   .header("X-Goog-Api-Key", apiKey)
   .header("X-Goog-FieldMask", "places.id,places.displayName")
   .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
   .timeout(Duration.ofSeconds(10))
   .build();
  HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
  if (res.statusCode() != 200) { System.err.println("Text Search HTTP " + res.statusCode() + ": " + res.body()); return null; }
  // Minimal manual parse (no JSON library in scaffold): extract first "id":"..." occurrence.
  return extractJsonString(res.body(), "id");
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
   int author = slice.indexOf("\"displayName\":\"", pos);
   if (author < 0) break;
   String authorName = slice.substring(author + 15, Math.min(slice.length(), slice.indexOf('"', author + 15) > 0 ? slice.indexOf('"', author + 15) : slice.length()));
   int textKey = slice.indexOf("\"text\":{\"text\":\"", pos);
   String reviewText = textKey >= 0 ? unescape(slice.substring(textKey + 16, slice.indexOf('"', textKey + 16) > 0 ? slice.indexOf('"', textKey + 16) : slice.length())) : "";
   int timeKey = slice.indexOf("\"relativePublishTimeDescription\":\"", pos);
   String relTime = timeKey >= 0 ? slice.substring(timeKey + 34, slice.indexOf('"', timeKey + 34)) : "";
   ExternalRating.ExternalReview r = new ExternalRating.ExternalReview();
   r.author = authorName; r.text = reviewText; r.relativeTime = relTime;
   out.add(r);
   pos = Math.max(author, Math.max(textKey, timeKey)) + 40;
  }
  return out;
 }

 private String extractJsonString(String json, String key) {
  int i = json.indexOf("\"" + key + "\":\"");
  if (i < 0) return null;
  int start = i + key.length() + 4;
  int end = json.indexOf('"', start);
  return end > start ? unescape(json.substring(start, end)) : null;
 }

 private double extractJsonNumber(String json, String key) {
  int i = json.indexOf("\"" + key + "\":");
  if (i < 0) return 0;
  int start = i + key.length() + 3;
  int end = start;
  while (end < json.length() && (Character.isDigit(json.charAt(end)) || json.charAt(end) == '.' || json.charAt(end) == '-')) end++;
  try { return Double.parseDouble(json.substring(start, end)); } catch (NumberFormatException e) { return 0; }
 }

 private String unescape(String s) { return s == null ? null : s.replace("\\\"", "\"").replace("\\\\", "\\"); }

 private String json(String s) { return "\"" + s.replace("\"", "\\\"") + "\""; }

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
