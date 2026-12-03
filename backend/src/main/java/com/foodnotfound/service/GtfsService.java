package com.foodnotfound.service;

import org.springframework.stereotype.Service;
import jakarta.annotation.PostConstruct;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Loads the Prasarana GTFS static feeds (Rapid KL rail + bus) downloaded from
 * data.gov.my (CC BY 4.0 — storage permitted with attribution; attribution shown
 * in every journey response). Plain arrays + counters per assignment rules.
 *
 * Data source: https://data.gov.my/data-catalogue/gtfs_static
 * Feed files live in data/gtfs/{rail,bus}.zip at the project root.
 */
@Service
public class GtfsService {
 private static final double UM_LAT = 3.1205, UM_LON = 101.6575;

 // Rail stops: stop_id,stop_name,stop_lat,stop_lon,category,route_id,...
 private String[] railStopIds = new String[500];
 private String[] railStopNames = new String[500];
 private double[] railStopLat = new double[500];
 private double[] railStopLon = new double[500];
 private String[] railStopRoute = new String[500];
 private int railStopCount = 0;

 // Bus stops: stop_id,stop_name,stop_desc,stop_lat,stop_lon
 private String[] busStopIds = new String[8000];
 private String[] busStopNames = new String[8000];
 private double[] busStopLat = new double[8000];
 private double[] busStopLon = new double[8000];
 private int busStopCount = 0;

 // Rail routes: route_id,route_short_name,route_long_name,route_desc(contains stations),route_type
 private String[] railRouteIds = new String[50];
 private String[] railRouteNames = new String[50];
 private String[] railRouteDesc = new String[50];
 private int railRouteCount = 0;

 // Bus routes: route_id,route_short_name(the number),route_long_name,route_type
 private String[] busRouteIds = new String[4000];
 private String[] busRouteNumbers = new String[4000];
 private String[] busRouteLongNames = new String[4000];
 private int busRouteCount = 0;

 // Rail line shapes (shapes.txt, direction 0 only: "shp_KJ_0"): one route_id per point, in sequence order
 private String[] shapeRoute = new String[6000];
 private double[] shapeLat = new double[6000];
 private double[] shapeLon = new double[6000];
 private int shapePointCount = 0;

 private boolean loaded = false;

 @PostConstruct
 public void load() {
  try {
   loadRail();
   loadBus();
   loaded = true;
   System.out.println("GTFS loaded: " + railStopCount + " rail stops, " + busStopCount + " bus stops, "
    + railRouteCount + " rail routes, " + busRouteCount + " bus routes");
  } catch (Exception e) {
   System.err.println("GTFS load failed (transport falls back to general guidance): " + e.getMessage());
  }
 }

 /** Hot-reloads the feeds from the (possibly refreshed) local zips. Used by the refresh endpoint. */
 public synchronized String reload() {
  int oldRail = railStopCount, oldBus = busStopCount;
  try {
   railStopCount = 0; busStopCount = 0; railRouteCount = 0; busRouteCount = 0;
   loadRail();
   loadBus();
   loaded = true;
   return "GTFS reloaded: rail stops " + oldRail + "->" + railStopCount
    + ", bus stops " + oldBus + "->" + busStopCount;
  } catch (Exception e) {
   // Restore previous in-memory state best-effort by reloading from the untouched zips again.
   try { railStopCount = 0; busStopCount = 0; railRouteCount = 0; busRouteCount = 0; loadRail(); loadBus(); loaded = true; } catch (Exception ignore) { loaded = false; }
   return "GTFS reload failed, state restored where possible: " + e.getMessage();
  }
 }

 public boolean isLoaded() { return loaded; }

 // Feed zips live in data/gtfs/ at the project root (backend runs from backend/, hence "..").
 private Path zipPath(String feed) {
  return Paths.get("..", "data", "gtfs", feed + ".zip").normalize();
 }

 private void loadRail() throws IOException {
  try (ZipFile zip = new ZipFile(zipPath("rail").toFile())) {
   readCsv(zip, "stops.txt", fields -> {
    if (railStopCount >= railStopIds.length) return;
    railStopIds[railStopCount] = fields[0];
    railStopNames[railStopCount] = fields[1];
    railStopLat[railStopCount] = parse(fields[2]);
    railStopLon[railStopCount] = parse(fields[3]);
    railStopRoute[railStopCount] = fields.length > 5 ? fields[5] : "";
    railStopCount++;
   }, 4);
   readCsv(zip, "routes.txt", fields -> {
    if (railRouteCount >= railRouteIds.length) return;
    railRouteIds[railRouteCount] = fields[0];
    railRouteNames[railRouteCount] = fields[2];
    railRouteDesc[railRouteCount] = fields.length > 4 ? fields[4] : "";
    railRouteCount++;
   }, 4);
   shapePointCount = 0;
   if (zip.getEntry("shapes.txt") != null) readCsv(zip, "shapes.txt", fields -> {
    // shape_id,shape_pt_lon,shape_pt_lat,shape_pt_sequence — the file lists each shape's points in order
    if (shapePointCount >= shapeRoute.length || !fields[0].startsWith("shp_") || !fields[0].endsWith("_0")) return;
    shapeRoute[shapePointCount] = fields[0].substring(4, fields[0].length() - 2);
    shapeLon[shapePointCount] = parse(fields[1]);
    shapeLat[shapePointCount] = parse(fields[2]);
    shapePointCount++;
   }, 4);
  }
 }

 private void loadBus() throws IOException {
  try (ZipFile zip = new ZipFile(zipPath("bus").toFile())) {
   readCsv(zip, "stops.txt", fields -> {
    if (busStopCount >= busStopIds.length) return;
    busStopIds[busStopCount] = fields[0];
    busStopNames[busStopCount] = fields[1];
    busStopLat[busStopCount] = parse(fields[3]);
    busStopLon[busStopCount] = parse(fields[4]);
    busStopCount++;
   }, 4);
   readCsv(zip, "routes.txt", fields -> {
    if (busRouteCount >= busRouteIds.length) return;
    busRouteIds[busRouteCount] = fields[0];
    busRouteNumbers[busRouteCount] = fields[2];
    busRouteLongNames[busRouteCount] = fields[3];
    busRouteCount++;
   }, 3);
  }
 }

 interface RowHandler { void handle(String[] fields); }

 // Streams one CSV file inside the zip; skips the header; tolerates ragged rows.
 private void readCsv(ZipFile zip, String entryName, RowHandler handler, int minFields) throws IOException {
  ZipEntry entry = zip.getEntry(entryName);
  if (entry == null) throw new IOException("Missing " + entryName + " in GTFS zip");
  try (InputStream in = zip.getInputStream(entry);
       BufferedReader reader = new BufferedReader(new InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8))) {
   String line = reader.readLine(); // header
   while ((line = reader.readLine()) != null) {
    if (line.isBlank()) continue;
    String[] f = line.split(",", -1);
    if (f.length < minFields) continue;
    handler.handle(f);
   }
  }
 }

 private double parse(String v) {
  try { return Double.parseDouble(v.trim()); } catch (Exception e) { return 0; }
 }

 // Haversine-lite distance in km (good enough for nearest-stop ranking).
 static double distanceKm(double lat1, double lon1, double lat2, double lon2) {
  double dLat = Math.toRadians(lat2 - lat1), dLon = Math.toRadians(lon2 - lon1);
  double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
   + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
  return 6371.0 * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
 }

 public static class Stop {
  public final String id, name, line;
  public final double lat, lon, distanceKm;
  public Stop(String id, String name, double lat, double lon, String line, double d) {
   this.id = id; this.name = name; this.lat = lat; this.lon = lon; this.line = line; this.distanceKm = d;
  }
 }

 /** Nearest rail stop within maxKm, or null. */
 public Stop nearestRailStop(double lat, double lon, double maxKm) {
  int best = -1; double bestD = maxKm;
  for (int i = 0; i < railStopCount; i++) {
   double d = distanceKm(lat, lon, railStopLat[i], railStopLon[i]);
   if (d < bestD) { bestD = d; best = i; }
  }
  if (best < 0) return null;
  return new Stop(railStopIds[best], railStopNames[best], railStopLat[best], railStopLon[best], railStopRoute[best], bestD);
 }

 /** Nearest rail stop on one line (stops.txt route_id, e.g. "KJ") within maxKm, or null. Added for the Plan page. */
 public Stop nearestRailStopOnLine(double lat, double lon, double maxKm, String routeId) {
  int best = -1; double bestD = maxKm;
  for (int i = 0; i < railStopCount; i++) {
   if (routeId == null || !routeId.equalsIgnoreCase(railStopRoute[i])) continue;
   double d = distanceKm(lat, lon, railStopLat[i], railStopLon[i]);
   if (d < bestD) { bestD = d; best = i; }
  }
  if (best < 0) return null;
  return new Stop(railStopIds[best], railStopNames[best], railStopLat[best], railStopLon[best], railStopRoute[best], bestD);
 }

 /** The rail stop on a line whose name contains the text (any case), e.g. ("KJ", "UNIVERSITI"); null if none. */
 public Stop railStopNamed(String routeId, String nameContains) {
  if (routeId == null || nameContains == null) return null;
  String want = nameContains.toUpperCase(java.util.Locale.ROOT);
  for (int i = 0; i < railStopCount; i++)
   if (routeId.equalsIgnoreCase(railStopRoute[i]) && railStopNames[i].toUpperCase(java.util.Locale.ROOT).contains(want))
    return new Stop(railStopIds[i], railStopNames[i], railStopLat[i], railStopLon[i], railStopRoute[i], 0);
  return null;
 }

 /**
  * The real track between two points on one line, for the Plan map: the line's shape cut at the shape points
  * nearest each station. Precondition: both points are stations on routeId. Postcondition: {lats, lons} with at
  * least 2 points, or null when the line has no shape.
  */
 public double[][] railShapeBetween(String routeId, double aLat, double aLon, double bLat, double bLon) {
  int first = -1, last = -1, ia = -1, ib = -1;
  double da = Double.MAX_VALUE, db = Double.MAX_VALUE;
  for (int i = 0; i < shapePointCount; i++) {
   if (!shapeRoute[i].equalsIgnoreCase(routeId)) continue;
   if (first < 0) first = i;
   last = i;
   double d1 = distanceKm(aLat, aLon, shapeLat[i], shapeLon[i]), d2 = distanceKm(bLat, bLon, shapeLat[i], shapeLon[i]);
   if (d1 < da) { da = d1; ia = i; }
   if (d2 < db) { db = d2; ib = i; }
  }
  if (first < 0 || ia < 0 || ib < 0 || ia == ib) return null;
  int from = Math.min(ia, ib), to = Math.max(ia, ib), n = to - from + 1;
  double[] lats = new double[n], lons = new double[n];
  for (int k = 0; k < n; k++) { // always from a to b
   int i = ia <= ib ? from + k : to - k;
   lats[k] = shapeLat[i]; lons[k] = shapeLon[i];
  }
  return new double[][]{lats, lons};
 }

 /** Nearest bus stop within maxKm, or null. */
 public Stop nearestBusStop(double lat, double lon, double maxKm) {
  int best = -1; double bestD = maxKm;
  for (int i = 0; i < busStopCount; i++) {
   double d = distanceKm(lat, lon, busStopLat[i], busStopLon[i]);
   if (d < bestD) { bestD = d; best = i; }
  }
  if (best < 0) return null;
  return new Stop(busStopIds[best], busStopNames[best], busStopLat[best], busStopLon[best], "", bestD);
 }

 /** Human route name for a rail route_id (e.g. KJ -> "Kelana Jaya Line"), or the raw id. */
 public String railRouteName(String routeId) {
  for (int i = 0; i < railRouteCount; i++) if (railRouteIds[i].equals(routeId)) return railRouteNames[i];
  return routeId;
 }

 /** Bus route number for a route_id (e.g. B1000 -> "SUNWAY LINE"), or null. */
 public String busRouteNumber(String routeId) {
  for (int i = 0; i < busRouteCount; i++) if (busRouteIds[i].equals(routeId)) return busRouteNumbers[i];
  return null;
 }

 /** True if the destination is reachable by rail within walkKm of a station (cheap reachability check). */
 public boolean railReachable(double lat, double lon, double walkKm) {
  return nearestRailStop(lat, lon, walkKm) != null;
 }

 /** Diagnostic: stations near UM (used by /api/transport/status). */
 public int[] coverageSummary() {
  int nearRail = 0, nearBus = 0;
  for (int i = 0; i < railStopCount; i++) if (distanceKm(UM_LAT, UM_LON, railStopLat[i], railStopLon[i]) < 2) nearRail++;
  for (int i = 0; i < busStopCount; i++) if (distanceKm(UM_LAT, UM_LON, busStopLat[i], busStopLon[i]) < 2) nearBus++;
  return new int[]{railStopCount, busStopCount, nearRail, nearBus};
 }
}
