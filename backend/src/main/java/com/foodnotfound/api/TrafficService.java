package com.foodnotfound.api;

import com.foodnotfound.util.JsonText;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * Drive times with traffic, from the TomTom Routing API (free tier, no credit card; key "traffic.tomtom.key" in
 * the git-ignored config.properties). Without a key, or on any failure, every call returns null and the Plan page
 * keeps its estimates.
 *
 * We send TomTom the road route we already have (from OSRM) as "supporting points", so it times the same roads.
 * Leaving within 15 minutes → live traffic ("departAt=now"); later → TomTom's prediction for that time
 * (typical traffic). Only campus and restaurant points are sent, never a student's location. The key is never
 * logged or returned.
 */
@Service
public class TrafficService {
 public static final String CREDIT = "Traffic: TomTom";
 private static final String BASE = "https://api.tomtom.com/routing/1/calculateRoute/";
 static final int TIMEOUT_MS = 4000;
 private static final int MAX_SUPPORTING_POINTS = 120;
 private static final int CACHE_SIZE = 32;
 private static final Duration LIVE_FOR = Duration.ofMinutes(5), TYPICAL_FOR = Duration.ofHours(6);
 /** Leaving within this many minutes counts as "now": live traffic. */
 static final int LIVE_WINDOW_MIN = 15;
 private static final DateTimeFormatter ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss", Locale.ROOT);

 /** TomTom's answer for one route: total minutes with traffic, the part caused by traffic, its length, live or typical. */
 public record Traffic(int minutes, int delayMinutes, double km, boolean live) {}

 private final String key;
 private final boolean online;
 private final String[] cacheKeys = new String[CACHE_SIZE];
 private final Traffic[] cacheValues = new Traffic[CACHE_SIZE];
 private final LocalDateTime[] cacheUntil = new LocalDateTime[CACHE_SIZE];
 private int cacheNext = 0;

 @org.springframework.beans.factory.annotation.Autowired
 public TrafficService(@Value("${traffic.tomtom.key:}") String key, @Value("${routes.online:true}") boolean online) {
  this.key = key == null ? "" : key.trim();
  this.online = online;
  System.out.println("Traffic: " + (online && !this.key.isEmpty() && !"replace_me".equals(this.key) ? "TomTom key loaded (live traffic on)" : "no TomTom key (drive times stay estimates)"));
 }

 public boolean isConfigured() { return online && !key.isEmpty() && !"replace_me".equals(key); }

 /**
  * Time along one route with traffic.
  * Precondition: lats/lons are the same length (≥ 2), start to end; now is the server's current time.
  * Postcondition: null when not configured, offline, or TomTom fails; never throws.
  */
 public synchronized Traffic along(double[] lats, double[] lons, LocalDateTime departure, LocalDateTime now) {
  if(!isConfigured() || lats == null || lons == null || lats.length < 2 || lats.length != lons.length || now == null) return null;
  boolean live = departure == null || !departure.isAfter(now.plusMinutes(LIVE_WINDOW_MIN));
  String when = live ? "now" : departure.withSecond(0).withNano(0).format(ISO) + "+08:00";
  int last = lats.length - 1;
  String cacheKey = String.format(Locale.ROOT, "%.5f,%.5f>%.5f,%.5f#%d@%s", lats[0], lons[0], lats[last], lons[last], lats.length,
   live ? "now" : when.substring(0, 15)); // typical traffic: one answer per 10 minutes of departure time
  for(int i = 0; i < CACHE_SIZE; i++)
   if(cacheKey.equals(cacheKeys[i]) && cacheUntil[i] != null && now.isBefore(cacheUntil[i])) return cacheValues[i];

  String url = BASE + pt(lats[0], lons[0]) + ":" + pt(lats[last], lons[last]) + "/json?key=" + enc(key)
   + "&traffic=true&travelMode=car&routeType=fastest&departAt=" + enc(when);
  Traffic t = parse(post(url, supportingPoints(lats, lons)), live);
  if(t == null) return null;
  cacheKeys[cacheNext] = cacheKey; cacheValues[cacheNext] = t; cacheUntil[cacheNext] = now.plus(live ? LIVE_FOR : TYPICAL_FOR);
  cacheNext = (cacheNext + 1) % CACHE_SIZE;
  return t;
 }

 /** {"supportingPoints":[{"latitude":..,"longitude":..},...]}: at most MAX_SUPPORTING_POINTS, always both ends. */
 static String supportingPoints(double[] lats, double[] lons) {
  int n = lats.length, step = Math.max(1, (int)Math.ceil(n / (double) MAX_SUPPORTING_POINTS));
  StringBuilder sb = new StringBuilder("{\"supportingPoints\":[");
  boolean first = true;
  for(int i = 0; i < n; i += step) {
   if(!first) sb.append(',');
   sb.append(String.format(Locale.ROOT, "{\"latitude\":%.6f,\"longitude\":%.6f}", lats[i], lons[i]));
   first = false;
  }
  if((n - 1) % step != 0) sb.append(String.format(Locale.ROOT, ",{\"latitude\":%.6f,\"longitude\":%.6f}", lats[n - 1], lons[n - 1]));
  return sb.append("]}").toString();
 }

 /**
  * Reads routes[0].summary. Precondition: json may be null or an error page.
  * Postcondition: null unless travelTimeInSeconds and lengthInMeters are positive.
  */
 static Traffic parse(String json, boolean live) {
  JsonText.Value root = json == null ? null : JsonText.parseOrNull(json);
  if(root == null) return null;
  JsonText.Value s = root.get("routes").at(0).get("summary");
  double secs = s.get("travelTimeInSeconds").asDouble(-1), metres = s.get("lengthInMeters").asDouble(-1);
  if(secs <= 0 || metres <= 0) return null;
  double delay = Math.max(0, s.get("trafficDelayInSeconds").asDouble(0));
  return new Traffic((int)Math.max(1, Math.round(secs / 60.0)), (int)Math.round(delay / 60.0),
   Math.round(metres / 100.0) / 10.0, live);
 }

 /** For tests in other packages. */
 public static Traffic parseForTest(String json, boolean live) { return parse(json, live); }

 /** POST JSON with a short timeout; null on any problem. Errors never include the URL (it holds the key). */
 private static String post(String url, String body) {
  HttpURLConnection c = null;
  try {
   c = (HttpURLConnection) URI.create(url).toURL().openConnection();
   c.setConnectTimeout(TIMEOUT_MS); c.setReadTimeout(TIMEOUT_MS);
   c.setRequestMethod("POST");
   c.setDoOutput(true);
   c.setRequestProperty("Content-Type", "application/json");
   try(OutputStream out = c.getOutputStream()) { out.write(body.getBytes(StandardCharsets.UTF_8)); }
   int code = c.getResponseCode();
   if(code != 200) { System.err.println("TomTom traffic: HTTP " + code + " (estimates kept)"); return null; }
   try(InputStream in = c.getInputStream()) { return new String(in.readAllBytes(), StandardCharsets.UTF_8); }
  } catch(IOException | RuntimeException e) {
   System.err.println("TomTom traffic unavailable: " + e.getClass().getSimpleName() + " (estimates kept)");
   return null;
  } finally { if(c != null) c.disconnect(); }
 }

 private static String pt(double lat, double lon) { return String.format(Locale.ROOT, "%.6f,%.6f", lat, lon); }
 private static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }
}
