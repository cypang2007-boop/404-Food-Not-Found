package com.foodnotfound.api;

import com.foodnotfound.util.FileStore;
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
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;

/**
 * What a driver or rider should know about the road ahead, like Waze's warnings:
 * <ul>
 *  <li>speed cameras and speed bumps from OpenStreetMap (Overpass API; these rarely change, kept 12 hours),</li>
 *  <li>accidents, jams, road works, closed roads and lanes, floods and broken-down vehicles from TomTom's live
 *      traffic incidents (the same key as drive times, "traffic.tomtom.key"; kept 2 minutes).</li>
 * </ul>
 * Cameras and bumps rarely change, and the public Overpass server is often busy, so they come from
 * data/road_features.txt (downloaded once for the Klang Valley core; refresh with this class's main method).
 * Only an area outside that file is asked from Overpass live.
 * Only a route's area is asked for (widened to a ~1 km grid by the caller), never a student's position.
 * Without a TomTom key the incidents are simply missing; any failure gives fewer alerts, never an error.
 * Plain arrays and counters (course rule).
 */
@Service
public class RoadAlerts {
 /** kind: CAMERA, BUMP, ACCIDENT, JAM, ROADWORK, CLOSED, LANE_CLOSED, FLOOD, BROKEN_DOWN, HAZARD. delayMin: TomTom's delay. */
 public record Alert(String kind, double lat, double lon, String text, int delayMin, String source) {}

 static final String OVERPASS = "https://overpass-api.de/api/interpreter";
 static final String TOMTOM = "https://api.tomtom.com/traffic/services/5/incidentDetails";
 static final String OSM_CREDIT = "© OpenStreetMap contributors", TOMTOM_CREDIT = "Traffic: TomTom";
 private static final int MAX = 400, CACHE = 16;
 private static final long OSM_FOR_MS = 12 * 3_600_000L, TRAFFIC_FOR_MS = 120_000L, RETRY_AFTER_MS = 120_000L;

 private final String key;
 private final boolean online;
 // two small caches (area key → alerts, and until when), oldest replaced
 private final String[] osmKey = new String[CACHE], tomKey = new String[CACHE];
 private final Alert[][] osmVal = new Alert[CACHE][], tomVal = new Alert[CACHE][];
 private final long[] osmUntil = new long[CACHE], tomUntil = new long[CACHE];
 private int osmNext, tomNext;

 // cameras and bumps from data/road_features.txt: parallel arrays + counter, and the area the file covers
 static final int MAX_FEATURES = 20000;
 private final String[] fKind = new String[MAX_FEATURES], fText = new String[MAX_FEATURES];
 private final double[] fLat = new double[MAX_FEATURES], fLon = new double[MAX_FEATURES];
 private int fCount;
 private double coverS, coverW, coverN, coverE; // 0 = the file is missing: Overpass live only

 public RoadAlerts(@Value("${traffic.tomtom.key:}") String key, @Value("${routes.online:true}") boolean online) {
  this(key, online, null);
 }

 @org.springframework.beans.factory.annotation.Autowired
 public RoadAlerts(@Value("${traffic.tomtom.key:}") String key, @Value("${routes.online:true}") boolean online,
                   @Value("${carpool.data.dir:../data}") String dataDir) {
  this.key = key == null ? "" : key.trim();
  this.online = online;
  if (dataDir != null) loadFeatures(Path.of(dataDir, "road_features.txt"));
 }

 /**
  * Reads road_features.txt. Format (UTF-8, FileStore "|" fields): a line "#area|south|west|north|east", then one
  * feature per line: kind | lat | lon | text. Lines starting with "#" are comments. Broken lines are skipped.
  * Postcondition: the features and the area they cover are kept; a missing file means none.
  */
 void loadFeatures(Path file) {
  for (String line : FileStore.readLines(file)) {
   String[] f = FileStore.splitFields(line);
   try {
    if (f.length == 5 && "#area".equals(f[0])) {
     coverS = Double.parseDouble(f[1]); coverW = Double.parseDouble(f[2]); coverN = Double.parseDouble(f[3]); coverE = Double.parseDouble(f[4]);
     continue;
    }
    if (line.startsWith("#") || f.length < 4 || fCount == MAX_FEATURES) continue;
    if (!"CAMERA".equals(f[0]) && !"BUMP".equals(f[0])) continue;
    fLat[fCount] = Double.parseDouble(f[1]); fLon[fCount] = Double.parseDouble(f[2]);
    fKind[fCount] = f[0]; fText[fCount] = f[3];
    fCount++;
   } catch (NumberFormatException e) { /* a broken line: skipped */ }
  }
 }

 /** The cameras and bumps of the file inside an area, or null when the file doesn't cover that area. */
 private Alert[] fromFile(double s, double w, double n, double e) {
  if (coverN == 0 || s < coverS || w < coverW || n > coverN || e > coverE) return null;
  Alert[] out = new Alert[MAX];
  int k = 0;
  for (int i = 0; i < fCount && k < MAX; i++)
   if (fLat[i] >= s && fLat[i] <= n && fLon[i] >= w && fLon[i] <= e) out[k++] = new Alert(fKind[i], fLat[i], fLon[i], fText[i], 0, OSM_CREDIT);
  return Arrays.copyOf(out, k);
 }

 /**
  * Developer refresh (not run by the app): turns a saved Overpass answer into road_features.txt.
  * Usage: java ... com.foodnotfound.api.RoadAlerts overpass.json south west north east data/road_features.txt
  * The Overpass query is overpassQuery(south, west, north, east) with a longer timeout.
  */
 public static void main(String[] args) throws IOException {
  if (args.length != 6) { System.out.println("Usage: RoadAlerts <overpass.json> <south> <west> <north> <east> <out.txt>"); return; }
  Alert[] a = parseOverpass(java.nio.file.Files.readString(Path.of(args[0]), StandardCharsets.UTF_8), Integer.MAX_VALUE);
  if (a == null) { System.out.println("Not an Overpass JSON answer"); return; }
  String[] lines = new String[a.length + 3];
  lines[0] = "# road_features.txt: speed cameras and traffic calming (bumps, humps, raised crossings) for the live trip's warnings";
  lines[1] = "# from OpenStreetMap via Overpass, " + java.time.LocalDate.now() + ". Map data (c) OpenStreetMap contributors, ODbL. Format: kind|lat|lon|text";
  lines[2] = FileStore.joinFields("#area", args[1], args[2], args[3], args[4]);
  for (int i = 0; i < a.length; i++)
   lines[i + 3] = FileStore.joinFields(a[i].kind(), String.format(Locale.ROOT, "%.6f", a[i].lat()), String.format(Locale.ROOT, "%.6f", a[i].lon()), a[i].text());
  FileStore.writeLines(Path.of(args[5]), lines);
  System.out.println("Wrote " + a.length + " road features to " + args[5]);
 }

 private boolean hasTomTom() { return online && !key.isEmpty() && !"replace_me".equals(key); }

 /**
  * Every alert in an area. Precondition: south &lt; north, west &lt; east, a small area (the caller checks).
  * Postcondition: at most 400 alerts, cameras and bumps first; never null; never throws.
  */
 public synchronized Alert[] in(double south, double west, double north, double east) {
  String area = String.format(Locale.ROOT, "%.2f,%.2f,%.2f,%.2f", south, west, north, east);
  long now = System.currentTimeMillis();
  Alert[] osm = fromFile(south, west, north, east);   // the saved file first: instant, works offline
  if (osm == null && online) osm = cached(osmKey, osmVal, osmUntil, area, now);
  if (osm == null && online) {
   // the public Overpass server is often slow: up to 30 s (the page doesn't wait), and a failure is remembered for
   // 2 minutes so we never ask it again and again
   osm = parseOverpass(call(OVERPASS, "data=" + URLEncoder.encode(overpassQuery(south, west, north, east), StandardCharsets.UTF_8), 30000));
   osmKey[osmNext] = area; osmVal[osmNext] = osm == null ? new Alert[0] : osm;
   osmUntil[osmNext] = now + (osm == null ? RETRY_AFTER_MS : OSM_FOR_MS); osmNext = (osmNext + 1) % CACHE;
  }
  Alert[] tom = null;
  if (hasTomTom()) {
   tom = cached(tomKey, tomVal, tomUntil, area, now);
   if (tom == null) {
    tom = parseTomTom(call(tomtomUrl(south, west, north, east), null, 12000));
    tomKey[tomNext] = area; tomVal[tomNext] = tom == null ? new Alert[0] : tom;
    tomUntil[tomNext] = now + (tom == null ? RETRY_AFTER_MS : TRAFFIC_FOR_MS); tomNext = (tomNext + 1) % CACHE;
   }
  }
  Alert[] a = osm == null ? new Alert[0] : osm, b = tom == null ? new Alert[0] : tom;
  Alert[] out = new Alert[Math.min(MAX, a.length + b.length)];
  int n = 0;
  for (int i = 0; i < a.length && n < out.length; i++) out[n++] = a[i];
  for (int i = 0; i < b.length && n < out.length; i++) out[n++] = b[i];
  return Arrays.copyOf(out, n);
 }

 private static Alert[] cached(String[] keys, Alert[][] vals, long[] until, String area, long now) {
  for (int i = 0; i < keys.length; i++) if (area.equals(keys[i]) && now < until[i]) return vals[i];
  return null;
 }

 // ------------------------------------------------------------------ OpenStreetMap: cameras and bumps
 static String overpassQuery(double s, double w, double n, double e) {
  String box = String.format(Locale.ROOT, "(%.5f,%.5f,%.5f,%.5f)", s, w, n, e);
  return "[out:json][timeout:10];(node[\"highway\"=\"speed_camera\"]" + box + ";node[\"traffic_calming\"]" + box + ";);out body 300;";
 }

 /** Overpass JSON → cameras and bumps. Postcondition: null when the answer is not usable (so it is not kept). */
 static Alert[] parseOverpass(String json) { return parseOverpass(json, MAX); }

 static Alert[] parseOverpass(String json, int limit) {
  JsonText.Value root = json == null ? null : JsonText.parseOrNull(json);
  if (root == null || !root.get("elements").isArray()) return null;
  JsonText.Value els = root.get("elements");
  Alert[] out = new Alert[Math.min(limit, els.size())];
  int n = 0;
  for (int i = 0; i < els.size() && n < out.length; i++) {
   JsonText.Value el = els.at(i), tags = el.get("tags");
   double lat = el.get("lat").asDouble(Double.NaN), lon = el.get("lon").asDouble(Double.NaN);
   if (Double.isNaN(lat) || Double.isNaN(lon)) continue;
   if ("speed_camera".equals(tags.get("highway").text(""))) {
    String max = tags.get("maxspeed").text("");
    out[n++] = new Alert("CAMERA", lat, lon, "Speed camera" + (max.matches("\\d{2,3}") ? " · " + max + " km/h" : ""), 0, OSM_CREDIT);
    continue;
   }
   String calm = tags.get("traffic_calming").text("");
   if (calm.isEmpty() || "no".equals(calm) || "island".equals(calm) || "choker".equals(calm)) continue; // nothing to slow down for
   String text = switch (calm) {
    case "hump" -> "Speed hump";
    case "table", "crossing" -> "Raised crossing";
    case "rumble_strip" -> "Rumble strip";
    case "cushion" -> "Speed cushion";
    case "chicane" -> "Chicane";
    default -> "Speed bump";
   };
   out[n++] = new Alert("BUMP", lat, lon, text, 0, OSM_CREDIT);
  }
  return Arrays.copyOf(out, n);
 }

 // ------------------------------------------------------------------ TomTom: live incidents
 String tomtomUrl(double s, double w, double n, double e) {
  String fields = "{incidents{type,geometry{type,coordinates},properties{iconCategory,magnitudeOfDelay,events{description},delay}}}";
  return TOMTOM + "?key=" + URLEncoder.encode(key, StandardCharsets.UTF_8)
   + "&bbox=" + String.format(Locale.ROOT, "%.4f,%.4f,%.4f,%.4f", w, s, e, n)
   + "&fields=" + URLEncoder.encode(fields, StandardCharsets.UTF_8) + "&language=en-GB&timeValidityFilter=present";
 }

 /** TomTom's icon category → our kind (null = not worth warning about, e.g. fog or wind in KL). */
 static String kindOf(int category) {
  return switch (category) {
   case 1 -> "ACCIDENT";
   case 3, 4 -> "HAZARD";        // dangerous conditions, rain
   case 6 -> "JAM";
   case 7 -> "LANE_CLOSED";
   case 8 -> "CLOSED";
   case 9 -> "ROADWORK";
   case 11 -> "FLOOD";
   case 14 -> "BROKEN_DOWN";
   default -> null;
  };
 }

 /** TomTom incident JSON → alerts at where each incident starts. Postcondition: null when not usable. */
 static Alert[] parseTomTom(String json) {
  JsonText.Value root = json == null ? null : JsonText.parseOrNull(json);
  if (root == null || !root.get("incidents").isArray()) return null;
  JsonText.Value list = root.get("incidents");
  Alert[] out = new Alert[Math.min(MAX, list.size())];
  int n = 0;
  for (int i = 0; i < list.size() && n < out.length; i++) {
   JsonText.Value inc = list.at(i), p = inc.get("properties"), g = inc.get("geometry");
   String kind = kindOf(p.get("iconCategory").asInt(0));
   if (kind == null) continue;
   JsonText.Value c = g.get("coordinates");
   JsonText.Value first = "Point".equals(g.get("type").text("")) ? c : c.at(0); // [lon, lat]
   double lon = first.at(0).asDouble(Double.NaN), lat = first.at(1).asDouble(Double.NaN);
   if (Double.isNaN(lat) || Double.isNaN(lon)) continue;
   String text = p.get("events").at(0).get("description").text("");
   if (text.isBlank()) text = switch (kind) {
    case "ACCIDENT" -> "Accident";
    case "JAM" -> "Traffic jam";
    case "ROADWORK" -> "Road works";
    case "CLOSED" -> "Road closed";
    case "LANE_CLOSED" -> "Lane closed";
    case "FLOOD" -> "Flooding";
    case "BROKEN_DOWN" -> "Broken-down vehicle";
    default -> "Hazard";
   };
   int delayMin = (int) Math.round(p.get("delay").asDouble(0) / 60.0);
   out[n++] = new Alert(kind, lat, lon, text, Math.max(0, delayMin), TOMTOM_CREDIT);
  }
  return Arrays.copyOf(out, n);
 }

 // ------------------------------------------------------------------ HTTP (short timeouts: a trip can't wait)
 /** GET (form null) or POST a form. Postcondition: the body, or null on any failure; never throws. */
 private static String call(String url, String form, int readTimeoutMs) {
  HttpURLConnection c = null;
  try {
   c = (HttpURLConnection) URI.create(url).toURL().openConnection();
   c.setConnectTimeout(5000); c.setReadTimeout(readTimeoutMs);
   c.setRequestProperty("User-Agent", "404FoodNotFound-UM-student-project/1.0");
   c.setRequestProperty("Accept", "application/json"); // Java's default Accept header is refused by some servers
   if (form != null) {
    c.setRequestMethod("POST");
    c.setDoOutput(true);
    c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
    try (OutputStream o = c.getOutputStream()) { o.write(form.getBytes(StandardCharsets.UTF_8)); }
   }
   if (c.getResponseCode() != 200) return null;
   try (InputStream in = c.getInputStream()) { return new String(in.readNBytes(3_000_000), StandardCharsets.UTF_8); }
  } catch (IOException | RuntimeException e) {
   return null; // the key is in the URL: never logged
  } finally { if (c != null) c.disconnect(); }
 }
}
