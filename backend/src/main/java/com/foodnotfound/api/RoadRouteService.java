package com.foodnotfound.api;

import com.foodnotfound.util.JsonText;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Real road and footpath routes for the Plan map, from the free FOSSGIS OSRM server on OpenStreetMap data
 * (routing.openstreetmap.de, no key; fair use, credit "Routing: FOSSGIS / OSRM, map data © OpenStreetMap").
 *
 * Only two campus/restaurant coordinates are sent, never a student's location. Every answer is cached
 * (plain arrays, oldest replaced first), and any failure returns null so the caller falls back to estimates.
 * Times come without traffic; TravelPlanner widens them for rush hour.
 */
@Service
public class RoadRouteService {
 public static final String CREDIT = "Routes: FOSSGIS / OSRM, © OpenStreetMap contributors";
 private static final String BASE = "https://routing.openstreetmap.de/";
 private static final String USER_AGENT = "404FoodNotFound-UM-student-project/1.0";
 static final int TIMEOUT_MS = 7000;
 private static final int MAX_POINTS = 400;   // enough for a smooth line on a phone
 private static final int CACHE_SIZE = 64;

 /** One route: distance, time without traffic, the main roads, and the line as parallel arrays. */
 public record Route(double distanceKm, int minutes, String via, double[] lats, double[] lons) {}

 private final String[] cacheKeys = new String[CACHE_SIZE];
 private final Route[][] cacheValues = new Route[CACHE_SIZE][];
 private int cacheNext = 0;
 private boolean enabled = true;

 public RoadRouteService() {}

 /** routes.online=false (set for the test run in pom.xml) keeps every call offline: estimates only. */
 @org.springframework.beans.factory.annotation.Autowired
 public RoadRouteService(@Value("${routes.online:true}") boolean online) { enabled = online; }

 /** Tests switch the network off so they never depend on an outside server. */
 public void setEnabled(boolean on) { enabled = on; }

 /** Driving routes, best first (up to 3 alternatives). Empty array when unavailable. */
 public Route[] drive(double fromLat, double fromLon, double toLat, double toLon) {
  return routes("routed-car/route/v1/driving", fromLat, fromLon, toLat, toLon, true);
 }

 /** The walking route, or null. */
 public Route walk(double fromLat, double fromLon, double toLat, double toLon) {
  Route[] r = routes("routed-foot/route/v1/foot", fromLat, fromLon, toLat, toLon, false);
  return r.length == 0 ? null : r[0];
 }

 /** The cycling route (bike paths and quiet roads where OSM knows them), or null. */
 public Route bike(double fromLat, double fromLon, double toLat, double toLon) {
  Route[] r = routes("routed-bike/route/v1/bike", fromLat, fromLon, toLat, toLon, false);
  return r.length == 0 ? null : r[0];
 }

 /**
  * After the server misses twice in a row (one retry), that mode (car, foot or bike) uses estimates for this long
  * instead of making every plan wait on it. The other modes keep asking: one slow car answer no longer turns
  * every map into a straight line.
  */
 static final long PAUSE_AFTER_FAILURE_MS = 60 * 1000;
 private static final String[] PROFILES = {"routed-car", "routed-foot", "routed-bike"};
 private final long[] pausedUntil = new long[PROFILES.length];

 private static int profileIndex(String profile) {
  for(int i = 0; i < PROFILES.length; i++) if(profile.startsWith(PROFILES[i])) return i;
  return 0;
 }
 /** True while any mode is being left alone after a failure. */
 public synchronized boolean isPaused() {
  long now = System.currentTimeMillis();
  for(long until : pausedUntil) if(now < until) return true;
  return false;
 }

 /** The network call; tests replace it. Null on any problem (offline, slow, refused). */
 String get(String url) { return fetch(url); }

 private synchronized Route[] routes(String profile, double aLat, double aLon, double bLat, double bLon, boolean alternatives) {
  String key = profile + "|" + fmt(aLat) + "," + fmt(aLon) + "|" + fmt(bLat) + "," + fmt(bLon);
  for(int i = 0; i < CACHE_SIZE; i++) if(key.equals(cacheKeys[i])) return cacheValues[i];
  int mode = profileIndex(profile);
  if(!enabled || System.currentTimeMillis() < pausedUntil[mode]) return new Route[0];
  String url = BASE + profile + "/" + fmt(aLon) + "," + fmt(aLat) + ";" + fmt(bLon) + "," + fmt(bLat)
   + "?overview=full&geometries=geojson&steps=true" + (alternatives ? "&alternatives=3" : "");
  String body = get(url);
  if(body == null) body = get(url); // a busy free server often answers the second time
  if(body == null) { // still no answer: later requests would wait their full timeout too, so stop asking for a while
   pausedUntil[mode] = System.currentTimeMillis() + PAUSE_AFTER_FAILURE_MS;
   System.out.println("Road routing: no answer for " + PROFILES[mode] + "; using estimates for " + PAUSE_AFTER_FAILURE_MS / 1000 + " s");
   return new Route[0];
  }
  Route[] found = parse(body);
  if(found == null) return new Route[0]; // answered but no route: not cached, the next plan may try again
  cacheKeys[cacheNext] = key; cacheValues[cacheNext] = found;
  cacheNext = (cacheNext + 1) % CACHE_SIZE;
  return found;
 }

 /** GET with a short timeout; null on any problem (offline, slow, refused). */
 static String fetch(String url) {
  HttpURLConnection c = null;
  try {
   c = (HttpURLConnection) URI.create(url).toURL().openConnection();
   c.setConnectTimeout(TIMEOUT_MS); c.setReadTimeout(TIMEOUT_MS);
   c.setRequestProperty("User-Agent", USER_AGENT);
   if(c.getResponseCode() != 200) return null;
   try(InputStream in = c.getInputStream()) { return new String(in.readAllBytes(), StandardCharsets.UTF_8); }
  } catch(IOException | RuntimeException e) {
   return null;
  } finally { if(c != null) c.disconnect(); }
 }

 /**
  * Reads OSRM's answer. Precondition: json may be null or malformed. Postcondition: null unless code is "Ok";
  * each route keeps at most MAX_POINTS points (every n-th point, always the last).
  */
 static Route[] parse(String json) {
  JsonText.Value root = json == null ? null : JsonText.parseOrNull(json);
  if(root == null || !"Ok".equals(root.get("code").text(null))) return null;
  JsonText.Value routes = root.get("routes");
  Route[] out = new Route[Math.min(routes.size(), 3)];
  int n = 0;
  for(int i = 0; i < out.length; i++) {
   JsonText.Value r = routes.at(i);
   JsonText.Value pts = r.get("geometry").get("coordinates");
   int total = pts.size();
   if(total < 2) continue;
   int step = Math.max(1, (int)Math.ceil(total / (double) MAX_POINTS));
   int count = (total - 1) / step + 1 + ((total - 1) % step == 0 ? 0 : 1);
   double[] lats = new double[count], lons = new double[count];
   int k = 0;
   for(int p = 0; p < total; p += step) { lons[k] = pts.at(p).at(0).asDouble(0); lats[k] = pts.at(p).at(1).asDouble(0); k++; }
   if(k < count) { lons[k] = pts.at(total - 1).at(0).asDouble(0); lats[k] = pts.at(total - 1).at(1).asDouble(0); }
   double km = Math.round(r.get("distance").asDouble(0) / 100.0) / 10.0;
   int min = (int) Math.max(1, Math.round(r.get("duration").asDouble(0) / 60.0));
   String via = r.get("legs").at(0).get("summary").text("");
   out[n++] = new Route(km, min, via == null || via.isBlank() ? null : via.trim(), lats, lons);
  }
  if(n == 0) return null;
  Route[] kept = new Route[n];
  for(int i = 0; i < n; i++) kept[i] = out[i];
  return kept;
 }

 /** For tests in other packages. */
 public static Route[] parseForTest(String json) { return parse(json); }

 private static String fmt(double v) { return String.format(Locale.ROOT, "%.6f", v); }
}
