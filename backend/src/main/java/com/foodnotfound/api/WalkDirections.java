package com.foodnotfound.api;

import com.foodnotfound.util.JsonText;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;

/**
 * Turn-by-turn walking directions to a bus stop, from the free FOSSGIS OSRM foot router on OpenStreetMap data
 * (routing.openstreetmap.de/routed-foot, no key; fair use; credit "Routing: FOSSGIS / OSRM, © OpenStreetMap").
 *
 * The start point is sent only when the student chose it (a campus gate, or their location after they allowed
 * it), rounded to about 10 m, never logged or saved. Answers are cached in memory (plain arrays).
 */
@Service
public class WalkDirections {
 private static final String BASE = "https://routing.openstreetmap.de/routed-foot/route/v1/foot/";
 /** The same free router for a bicycle and for a car or motorbike (the live trip's turn-by-turn). */
 private static final String BASE_BIKE = "https://routing.openstreetmap.de/routed-bike/route/v1/bike/";
 private static final String BASE_CAR = "https://routing.openstreetmap.de/routed-car/route/v1/driving/";
 /** Travel modes: on foot, by bicycle, by car (also motorbike). */
 public static final String FOOT = "foot", BIKE = "bike", CAR = "car";
 private static final int CACHE = 64;

 /**
  * One instruction: the sentence, the metres it covers, where it starts (lat, lon) and which way to go
  * (turn = "left", "right", "slight left", "straight", "uturn", "depart", "arrive", "roundabout"…) for the arrow.
  */
 public record Step(String text, int metres, String turn, double lat, double lon) {}
 public record Walk(int metres, int minutes, Step[] steps, double[] lats, double[] lons, String source) {}

 private final boolean online;
 private final String[] cacheKey = new String[CACHE];
 private final Walk[] cacheWalk = new Walk[CACHE];
 private int cacheNext;

 public WalkDirections(@Value("${routes.online:true}") boolean online) { this.online = online; }

 /** Postcondition: null when the router can't be reached; the page then shows the straight-line distance. */
 public synchronized Walk walk(double fromLat, double fromLon, double toLat, double toLon) { return route(fromLat, fromLon, toLat, toLon, FOOT); }

 /**
  * Turn-by-turn directions on foot, by bicycle or by car. Precondition: mode is FOOT, BIKE or CAR (anything else
  * is treated as FOOT). Postcondition: null when the router can't be reached.
  */
 public synchronized Walk route(double fromLat, double fromLon, double toLat, double toLon, String mode) {
  if (!online) return null;
  String m = CAR.equals(mode) || BIKE.equals(mode) ? mode : FOOT;
  String key = m + String.format(Locale.ROOT, "%.4f,%.4f;%.5f,%.5f", fromLat, fromLon, toLat, toLon);
  for (int i = 0; i < CACHE; i++) if (key.equals(cacheKey[i])) return cacheWalk[i];
  String base = CAR.equals(m) ? BASE_CAR : BIKE.equals(m) ? BASE_BIKE : BASE;
  String url = base + String.format(Locale.ROOT, "%.4f,%.4f;%.5f,%.5f", fromLon, fromLat, toLon, toLat)
   + "?steps=true&overview=full&geometries=geojson";
  Walk w = parse(fetch(url), m);
  if (w != null) { cacheKey[cacheNext] = key; cacheWalk[cacheNext] = w; cacheNext = (cacheNext + 1) % CACHE; }
  return w;
 }

 /** Reads OSRM's answer. Precondition: json may be null or malformed. Postcondition: null unless code is "Ok". */
 static Walk parse(String json) { return parse(json, FOOT); }

 /** Reads OSRM's answer for one mode (the minutes: on foot 75 m a minute, a bicycle 250, a car OSRM's own time). */
 static Walk parse(String json, String mode) {
  JsonText.Value root = json == null ? null : JsonText.parseOrNull(json);
  if (root == null || !"Ok".equals(root.get("code").text(""))) return null;
  JsonText.Value route = root.get("routes").at(0);
  if (route.isAbsent()) return null;
  int metres = (int) Math.round(route.get("distance").asDouble(0));
  int minutes = CAR.equals(mode) ? Math.max(1, (int) Math.round(route.get("duration").asDouble(0) / 60.0))
   : Math.max(1, (int) Math.round(metres / (BIKE.equals(mode) ? 250.0 : 75.0))); // 4.5 km/h on foot (OSRM's foot time is optimistic), 15 km/h by bicycle
  JsonText.Value steps = route.get("legs").at(0).get("steps");
  Step[] out = new Step[Math.max(0, steps.size())];
  int n = 0;
  for (int i = 0; i < steps.size(); i++) {
   JsonText.Value s = steps.at(i);
   String text = sentence(s.path("maneuver.type").text(""), s.path("maneuver.modifier").text(""), s.get("name").text(""));
   if (text != null && !FOOT.equals(mode)) text = text.replace("Start walking", "Start"); // a bicycle or car "starts", not "walks"
   int m = (int) Math.round(s.get("distance").asDouble(0));
   String type = s.path("maneuver.type").text(""), mod = s.path("maneuver.modifier").text("");
   String turn = "depart".equals(type) || "arrive".equals(type) || "roundabout".equals(type) || "rotary".equals(type) ? type : mod.isEmpty() ? "straight" : mod;
   JsonText.Value at = s.path("maneuver.location");
   if (text != null) out[n++] = new Step(text, m, turn, at.at(1).asDouble(0), at.at(0).asDouble(0));
  }
  JsonText.Value coords = route.path("geometry.coordinates");
  int k = coords.size(), stepPts = Math.max(1, k / 300);
  double[] la = new double[k / stepPts + 2], lo = new double[k / stepPts + 2];
  int p = 0;
  for (int i = 0; i < k; i += stepPts) { lo[p] = coords.at(i).at(0).asDouble(0); la[p] = coords.at(i).at(1).asDouble(0); p++; }
  if (k > 0 && (k - 1) % stepPts != 0) { lo[p] = coords.at(k - 1).at(0).asDouble(0); la[p] = coords.at(k - 1).at(1).asDouble(0); p++; }
  return new Walk(metres, minutes, Arrays.copyOf(out, n), Arrays.copyOf(la, p), Arrays.copyOf(lo, p), "Routing: FOSSGIS / OSRM, map data © OpenStreetMap contributors");
 }

 /** One instruction in plain English: "Turn left onto Jalan Universiti". */
 static String sentence(String type, String modifier, String name) {
  String road = name == null || name.isBlank() ? "" : name;
  String dir = switch (modifier) {
   case "left" -> "left"; case "right" -> "right"; case "slight left" -> "slightly left"; case "slight right" -> "slightly right";
   case "sharp left" -> "sharp left"; case "sharp right" -> "sharp right"; case "uturn" -> "back"; case "straight" -> "straight on";
   default -> "";
  };
  return switch (type) {
   case "depart" -> "Start walking" + (road.isEmpty() ? "" : " along " + road);
   case "arrive" -> "Arrive at the stop";
   case "turn", "end of road", "fork" -> (dir.isEmpty() ? "Continue" : "Turn " + dir) + (road.isEmpty() ? "" : " onto " + road);
   case "continue", "new name" -> "Continue" + (dir.isEmpty() || "straight on".equals(dir) ? "" : " " + dir) + (road.isEmpty() ? "" : " on " + road);
   case "roundabout", "rotary" -> "At the roundabout, go " + (dir.isEmpty() ? "on" : dir) + (road.isEmpty() ? "" : " onto " + road);
   default -> road.isEmpty() ? null : "Continue on " + road;
  };
 }

 private static String fetch(String url) {
  HttpURLConnection c = null;
  try {
   c = (HttpURLConnection) URI.create(url).toURL().openConnection();
   c.setConnectTimeout(6000); c.setReadTimeout(8000);
   c.setRequestProperty("User-Agent", "404FoodNotFound-UM-student-project/1.0");
   if (c.getResponseCode() != 200) return null;
   try (InputStream in = c.getInputStream()) { return new String(in.readNBytes(2_000_000), StandardCharsets.UTF_8); }
  } catch (IOException | RuntimeException e) {
   return null;
  } finally { if (c != null) c.disconnect(); }
 }
}
