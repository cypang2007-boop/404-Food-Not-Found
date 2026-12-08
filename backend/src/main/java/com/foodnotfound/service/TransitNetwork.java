package com.foodnotfound.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * The Rapid KL timetable (GTFS Static from Prasarana via data.gov.my, CC BY 4.0): bus (rapid-bus-kl), MRT feeder
 * bus (rapid-bus-mrtfeeder) and rail (rapid-rail-kl), read from data/gtfs/{bus,feeder,rail}.zip.
 * READ-ONLY: Member 3 owns those files and GtfsService; this class only reads the same zips, for the live bus
 * screen, timetables, arrivals and the MCP tools. It never downloads or changes them.
 *
 * Everything is kept in plain arrays with counters (course rule), loaded once on first use (about 270,000
 * stop times). Lookups by id use arrays sorted by id and binary search instead of a HashMap.
 * Times are seconds after midnight; GTFS allows times past 24:00 for trips that run after midnight.
 */
@Service
public class TransitNetwork {
 public static final String[] FEEDS = {"bus", "feeder", "rail"};
 /** One stop or station. key = "bus:1005840" (feed + ":" + GTFS id), unique across the three feeds. */
 public record Stop(String key, String id, String name, String code, double lat, double lon, String feed, Boolean stepFree) {}
 /** One line. name = what riders see ("T789", "300", "Kelana Jaya Line"). */
 public record Route(String key, String id, String name, String longName, String color, String feed, String mode) {}

 private final Path dir;
 private boolean loaded, loadFailed;
 private String problem;

 // stops
 private String[] stopKey = new String[1024], stopId = new String[1024], stopName = new String[1024], stopCode = new String[1024], stopFeed = new String[1024];
 private double[] stopLat = new double[1024], stopLon = new double[1024];
 private Boolean[] stopStepFree = new Boolean[1024];
 private int stopCount;
 private int[] stopByKey = new int[0];

 // routes
 private String[] routeKey = new String[256], routeId = new String[256], routeName = new String[256], routeLong = new String[256], routeColor = new String[256], routeFeed = new String[256];
 private int routeCount;
 private int[] routeByKey = new int[0];

 // trips
 private String[] tripId = new String[4096], tripService = new String[4096], tripHeadsign = new String[4096], tripShape = new String[4096];
 private int[] tripRoute = new int[4096], tripDir = new int[4096], tripFirstRow = new int[4096], tripRows = new int[4096];
 private int tripCount;
 private int[] tripById = new int[0], tripsByRoute = new int[0], routeFirstTrip = new int[0], routeTrips = new int[0];

 // stop times (sorted by trip, then sequence)
 private int[] stTrip = new int[65536], stStop = new int[65536], stSeq = new int[65536], stArr = new int[65536];
 private int stCount;
 private int[] rowsByStop = new int[0], stopFirstRow = new int[0], stopRowCount = new int[0];

 // frequencies: trip runs every headway seconds between start and end
 private int[] fqTrip = new int[1024], fqStart = new int[1024], fqEnd = new int[1024], fqHeadway = new int[1024];
 private int fqCount;
 private int[] tripFirstFq = new int[0], tripFqCount = new int[0];

 // calendar
 private String[] calService = new String[64];
 private boolean[][] calDays = new boolean[64][];
 private int[] calStart = new int[64], calEnd = new int[64];
 private int calCount;
 private String[] cdService = new String[64];
 private int[] cdDate = new int[64], cdType = new int[64];
 private int cdCount;

 // shapes (sorted by key, then sequence)
 private String[] shKey = new String[65536];
 private double[] shLat = new double[65536], shLon = new double[65536];
 private int[] shSeq = new int[65536];
 private int shCount;

 public TransitNetwork(@Value("${transit.gtfs.dir:../data/gtfs}") String gtfsDir) { this.dir = Paths.get(gtfsDir).normalize(); }

 // ======================================================= loading
 /** Loads the three zips once. Postcondition: true when at least one feed loaded; problem() says what failed. */
 public synchronized boolean ensureLoaded() {
  if (loaded) return true;
  if (loadFailed) return false;
  int ok = 0;
  StringBuilder why = new StringBuilder();
  for (String feed : FEEDS) {
   Path zip = dir.resolve(feed + ".zip");
   if (!Files.isRegularFile(zip)) { why.append(feed).append(": no file. "); continue; }
   try (ZipFile z = new ZipFile(zip.toFile())) { loadFeed(z, feed); ok++; }
   catch (IOException | RuntimeException e) { why.append(feed).append(": ").append(e.getMessage()).append(". "); }
  }
  if (ok == 0) { loadFailed = true; problem = why.length() == 0 ? "No timetable files" : why.toString().trim(); return false; }
  buildIndexes();
  problem = why.length() == 0 ? null : why.toString().trim();
  loaded = true;
  System.out.println("Transit timetable loaded: " + stopCount + " stops, " + routeCount + " routes, " + tripCount + " trips, " + stCount + " stop times");
  return true;
 }
 public synchronized String problem() { return problem; }

 private void loadFeed(ZipFile z, String feed) throws IOException {
  int tripBase = tripCount, routeBase = routeCount, stopBase = stopCount;
  // stops
  for (String[] r : rows(z, "stops.txt")) {
   String id = r[0];
   if (id == null || id.isBlank()) continue;
   ensureStops();
   stopKey[stopCount] = feed + ":" + id; stopId[stopCount] = id; stopFeed[stopCount] = feed;
   stopName[stopCount] = title(r[1]); stopCode[stopCount] = r[2];
   stopLat[stopCount] = num(r[3]); stopLon[stopCount] = num(r[4]);
   stopStepFree[stopCount] = r[5] == null || r[5].isBlank() ? null : Boolean.valueOf("true".equalsIgnoreCase(r[5]) || "1".equals(r[5]));
   stopCount++;
  }
  // routes
  for (String[] r : rows(z, "routes.txt")) {
   if (r[0] == null || r[0].isBlank()) continue;
   ensureRoutes();
   routeKey[routeCount] = feed + ":" + r[0]; routeId[routeCount] = r[0]; routeFeed[routeCount] = feed;
   String shortName = r[1] == null ? "" : r[1].trim(), longName = r[2] == null ? "" : r[2].trim();
   routeName[routeCount] = "rail".equals(feed) && !longName.isEmpty() ? longName : !shortName.isEmpty() ? shortName : longName;
   routeLong[routeCount] = "rail".equals(feed) ? (r[3] == null ? "" : r[3]) : (longName.equals(routeName[routeCount]) ? "" : longName);
   routeColor[routeCount] = r[4] == null || r[4].isBlank() ? null : r[4].trim();
   routeCount++;
  }
  int[] localRoutes = sortedIndex(routeKey, routeBase, routeCount);
  int[] localStops = sortedIndex(stopKey, stopBase, stopCount);
  // trips
  for (String[] r : rows(z, "trips.txt")) {
   int route = find(routeKey, localRoutes, feed + ":" + r[0]);
   if (route < 0 && "rail".equals(feed)) route = railRouteFromTrip(r[2], routeBase); // rail trips say "AG", routes "AG"
   if (route < 0 || r[2] == null) continue;
   ensureTrips();
   tripId[tripCount] = r[2]; tripRoute[tripCount] = route; tripService[tripCount] = feed + ":" + r[1];
   tripHeadsign[tripCount] = title(r[3]); tripDir[tripCount] = (int) num(r[4]); tripShape[tripCount] = r[5] == null || r[5].isBlank() ? null : feed + ":" + r[5];
   tripCount++;
  }
  int[] localTrips = sortedIndex(tripId, tripBase, tripCount);
  // stop times
  int stBase = stCount;
  for (String[] r : rows(z, "stop_times.txt")) {
   int trip = find(tripId, localTrips, r[0]);
   int stop = find(stopKey, localStops, feed + ":" + r[2]);
   int arr = clock(r[1]);
   if (trip < 0 || stop < 0 || arr < 0) continue;
   ensureStopTimes();
   stTrip[stCount] = trip; stStop[stCount] = stop; stSeq[stCount] = (int) num(r[3]); stArr[stCount] = arr;
   stCount++;
  }
  sortStopTimes(stBase, stCount);
  // frequencies
  if (z.getEntry("frequencies.txt") != null) for (String[] r : rows(z, "frequencies.txt")) {
   int trip = find(tripId, localTrips, r[0]);
   int s = clock(r[1]), e = clock(r[2]), h = (int) num(r[3]);
   if (trip < 0 || s < 0 || e <= s || h <= 0) continue;
   if (fqCount == fqTrip.length) { fqTrip = Arrays.copyOf(fqTrip, fqCount * 2); fqStart = Arrays.copyOf(fqStart, fqCount * 2); fqEnd = Arrays.copyOf(fqEnd, fqCount * 2); fqHeadway = Arrays.copyOf(fqHeadway, fqCount * 2); }
   fqTrip[fqCount] = trip; fqStart[fqCount] = s; fqEnd[fqCount] = e; fqHeadway[fqCount] = h; fqCount++;
  }
  // calendar
  for (String[] r : rows(z, "calendar.txt")) {
   if (calCount == calService.length) { calService = Arrays.copyOf(calService, calCount * 2); calDays = Arrays.copyOf(calDays, calCount * 2); calStart = Arrays.copyOf(calStart, calCount * 2); calEnd = Arrays.copyOf(calEnd, calCount * 2); }
   boolean[] d = new boolean[7];
   for (int i = 0; i < 7; i++) d[i] = "1".equals(r[1 + i]);
   calService[calCount] = feed + ":" + r[0]; calDays[calCount] = d; calStart[calCount] = (int) num(r[8]); calEnd[calCount] = (int) num(r[9]); calCount++;
  }
  if (z.getEntry("calendar_dates.txt") != null) for (String[] r : rows(z, "calendar_dates.txt")) {
   if (cdCount == cdService.length) { cdService = Arrays.copyOf(cdService, cdCount * 2); cdDate = Arrays.copyOf(cdDate, cdCount * 2); cdType = Arrays.copyOf(cdType, cdCount * 2); }
   cdService[cdCount] = feed + ":" + r[0]; cdDate[cdCount] = (int) num(r[1]); cdType[cdCount] = (int) num(r[2]); cdCount++;
  }
  // shapes
  if (z.getEntry("shapes.txt") != null) for (String[] r : rows(z, "shapes.txt")) {
   if (r[0] == null) continue;
   if (shCount == shKey.length) { shKey = Arrays.copyOf(shKey, shCount * 2); shLat = Arrays.copyOf(shLat, shCount * 2); shLon = Arrays.copyOf(shLon, shCount * 2); shSeq = Arrays.copyOf(shSeq, shCount * 2); }
   shKey[shCount] = feed + ":" + r[0]; shLat[shCount] = num(r[1]); shLon[shCount] = num(r[2]); shSeq[shCount] = (int) num(r[3]); shCount++;
  }
 }

 /** The columns each file is read with, by header name (feeds order them differently). */
 private static String[] columnsFor(String file) {
  return switch (file) {
   case "stops.txt" -> new String[]{"stop_id", "stop_name", "stop_code", "stop_lat", "stop_lon", "isOKU"};
   case "routes.txt" -> new String[]{"route_id", "route_short_name", "route_long_name", "route_desc", "route_color"};
   case "trips.txt" -> new String[]{"route_id", "service_id", "trip_id", "trip_headsign", "direction_id", "shape_id"};
   case "stop_times.txt" -> new String[]{"trip_id", "arrival_time", "stop_id", "stop_sequence"};
   case "frequencies.txt" -> new String[]{"trip_id", "start_time", "end_time", "headway_secs"};
   case "calendar.txt" -> new String[]{"service_id", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday", "start_date", "end_date"};
   case "calendar_dates.txt" -> new String[]{"service_id", "date", "exception_type"};
   case "shapes.txt" -> new String[]{"shape_id", "shape_pt_lat", "shape_pt_lon", "shape_pt_sequence"};
   default -> new String[0];
  };
 }

 /** Reads one CSV file of the zip into rows holding only the wanted columns (missing column = null). */
 private static String[][] rows(ZipFile z, String file) throws IOException {
  ZipEntry e = z.getEntry(file);
  if (e == null) return new String[0][];
  String[] want = columnsFor(file);
  String[][] out = new String[1024][];
  int n = 0;
  try (BufferedReader in = new BufferedReader(new InputStreamReader(z.getInputStream(e), StandardCharsets.UTF_8), 1 << 16)) {
   String header = in.readLine();
   if (header == null) return new String[0][];
   String[] head = splitCsv(header.replace("﻿", ""));
   int[] at = new int[want.length];
   for (int i = 0; i < want.length; i++) { at[i] = -1; for (int j = 0; j < head.length; j++) if (head[j].trim().equals(want[i])) at[i] = j; }
   String line;
   while ((line = in.readLine()) != null) {
    if (line.isBlank()) continue;
    String[] f = splitCsv(line);
    String[] row = new String[want.length];
    for (int i = 0; i < want.length; i++) row[i] = at[i] >= 0 && at[i] < f.length ? f[at[i]].trim() : null;
    if (n == out.length) out = Arrays.copyOf(out, n * 2);
    out[n++] = row;
   }
  }
  return Arrays.copyOf(out, n);
 }

 /** Splits one CSV line; a quoted field may hold commas and "" for a quote. */
 static String[] splitCsv(String line) {
  String[] out = new String[16];
  int n = 0;
  StringBuilder cur = new StringBuilder();
  boolean quoted = false;
  for (int i = 0; i < line.length(); i++) {
   char c = line.charAt(i);
   if (quoted) {
    if (c == '"' && i + 1 < line.length() && line.charAt(i + 1) == '"') { cur.append('"'); i++; }
    else if (c == '"') quoted = false;
    else cur.append(c);
   } else if (c == '"') quoted = true;
   else if (c == ',') { if (n == out.length) out = Arrays.copyOf(out, n * 2); out[n++] = cur.toString(); cur.setLength(0); }
   else cur.append(c);
  }
  if (n == out.length) out = Arrays.copyOf(out, n + 1);
  out[n++] = cur.toString();
  return Arrays.copyOf(out, n);
 }

 /** "6:00:00" or "25:10:00" → seconds after midnight; -1 when not a time. */
 static int clock(String s) {
  if (s == null) return -1;
  String[] p = s.trim().split(":");
  if (p.length != 3) return -1;
  try { return Integer.parseInt(p[0]) * 3600 + Integer.parseInt(p[1]) * 60 + Integer.parseInt(p[2]); }
  catch (NumberFormatException e) { return -1; }
 }
 private static double num(String s) {
  if (s == null || s.isBlank()) return 0;
  try { return Double.parseDouble(s.trim()); } catch (NumberFormatException e) { return 0; }
 }
 private static final String[] ACRONYMS = {"MRT", "LRT", "BRT", "KTM", "KL", "KLCC", "KLIA", "UM", "UIA", "PJ", "SS", "USJ", "PPUM", "UKM", "OKU", "LDP", "NPE", "TTDI", "PPR", "SMK", "SK"};
 /** "STESEN BRT SETIA JAYA" → "Stesen BRT Setia Jaya", "KL1102 MASJID UM" → "KL1102 Masjid UM"; mixed-case names are kept. */
 static String title(String s) {
  if (s == null) return "";
  String t = s.trim();
  if (!t.equals(t.toUpperCase(Locale.ROOT))) return t;
  StringBuilder b = new StringBuilder(t.length());
  for (String word : t.split(" ")) {
   if (b.length() > 0) b.append(' ');
   if (word.isEmpty()) continue;
   String core = word.replaceAll("[^A-Za-z0-9]", "");
   boolean keep = core.matches(".*[0-9].*");       // stop codes like KL1102, PJ248
   for (String a : ACRONYMS) if (a.equals(core)) keep = true;
   if (keep) { b.append(word); continue; }
   boolean start = true;
   for (char c : word.toLowerCase(Locale.ROOT).toCharArray()) {
    b.append(start ? Character.toUpperCase(c) : c);
    start = !Character.isLetterOrDigit(c) && c != '\'';
   }
  }
  return b.toString();
 }

 /**
  * A live trip id the timetable doesn't list (Prasarana numbers its runs differently from the published file,
  * e.g. "weekday_T7890_T789002_2" when only "..._0" is published): a trip of the same line and shape, which
  * stops at the same stops. Postcondition: -1 when no such trip.
  */
 public synchronized int findTripSameShape(String id) {
  if (id == null || !ensureLoaded()) return -1;
  int cut = id.lastIndexOf('_');
  if (cut <= 0) return -1;
  String prefix = id.substring(0, cut + 1);
  int first = prefix.indexOf('_');
  String anyDay = first >= 0 ? prefix.substring(first) : prefix; // "_T7890_T789002_" (weekday or weekend)
  int other = -1;
  for (int t = 0; t < tripCount; t++) {
   if (tripId[t].startsWith(prefix)) return t;
   if (other < 0 && tripId[t].contains(anyDay)) other = t;
  }
  return other;
 }
 private int railRouteFromTrip(String trip, int routeBase) {
  if (trip == null) return -1;
  for (int i = routeBase; i < routeCount; i++) if (trip.startsWith(routeId[i]) || (routeName[i] != null && trip.startsWith(routeId[i]))) return i;
  return -1;
 }

 private void ensureStops() { if (stopCount == stopKey.length) { int n = stopCount * 2; stopKey = Arrays.copyOf(stopKey, n); stopId = Arrays.copyOf(stopId, n); stopName = Arrays.copyOf(stopName, n); stopCode = Arrays.copyOf(stopCode, n); stopFeed = Arrays.copyOf(stopFeed, n); stopLat = Arrays.copyOf(stopLat, n); stopLon = Arrays.copyOf(stopLon, n); stopStepFree = Arrays.copyOf(stopStepFree, n); } }
 private void ensureRoutes() { if (routeCount == routeKey.length) { int n = routeCount * 2; routeKey = Arrays.copyOf(routeKey, n); routeId = Arrays.copyOf(routeId, n); routeName = Arrays.copyOf(routeName, n); routeLong = Arrays.copyOf(routeLong, n); routeColor = Arrays.copyOf(routeColor, n); routeFeed = Arrays.copyOf(routeFeed, n); } }
 private void ensureTrips() { if (tripCount == tripId.length) { int n = tripCount * 2; tripId = Arrays.copyOf(tripId, n); tripService = Arrays.copyOf(tripService, n); tripHeadsign = Arrays.copyOf(tripHeadsign, n); tripShape = Arrays.copyOf(tripShape, n); tripRoute = Arrays.copyOf(tripRoute, n); tripDir = Arrays.copyOf(tripDir, n); tripFirstRow = Arrays.copyOf(tripFirstRow, n); tripRows = Arrays.copyOf(tripRows, n); } }
 private void ensureStopTimes() { if (stCount == stTrip.length) { int n = stCount * 2; stTrip = Arrays.copyOf(stTrip, n); stStop = Arrays.copyOf(stStop, n); stSeq = Arrays.copyOf(stSeq, n); stArr = Arrays.copyOf(stArr, n); } }

 /** Orders the rows from..to by (trip, sequence), in place. */
 private void sortStopTimes(int from, int to) {
  Integer[] ord = new Integer[to - from];
  for (int i = 0; i < ord.length; i++) ord[i] = from + i;
  Arrays.sort(ord, (a, b) -> stTrip[a] != stTrip[b] ? Integer.compare(stTrip[a], stTrip[b]) : Integer.compare(stSeq[a], stSeq[b]));
  int[] t = new int[ord.length], s = new int[ord.length], q = new int[ord.length], r = new int[ord.length];
  for (int i = 0; i < ord.length; i++) { t[i] = stTrip[ord[i]]; s[i] = stStop[ord[i]]; q[i] = stSeq[ord[i]]; r[i] = stArr[ord[i]]; }
  System.arraycopy(t, 0, stTrip, from, t.length); System.arraycopy(s, 0, stStop, from, s.length);
  System.arraycopy(q, 0, stSeq, from, q.length); System.arraycopy(r, 0, stArr, from, r.length);
 }

 private void buildIndexes() {
  stopByKey = sortedIndex(stopKey, 0, stopCount);
  routeByKey = sortedIndex(routeKey, 0, routeCount);
  tripById = sortedIndex(tripId, 0, tripCount);
  // each trip's rows (rows are grouped by trip because each feed was sorted by trip, and trips of a feed are consecutive)
  Arrays.fill(tripRows, 0, tripCount, 0);
  for (int i = 0; i < stCount; i++) { int t = stTrip[i]; if (tripRows[t] == 0) tripFirstRow[t] = i; tripRows[t]++; }
  // rows by stop
  Integer[] ord = new Integer[stCount];
  for (int i = 0; i < stCount; i++) ord[i] = i;
  Arrays.sort(ord, (a, b) -> Integer.compare(stStop[a], stStop[b]));
  rowsByStop = new int[stCount]; stopFirstRow = new int[stopCount]; stopRowCount = new int[stopCount];
  for (int i = 0; i < stCount; i++) { rowsByStop[i] = ord[i]; int s = stStop[ord[i]]; if (stopRowCount[s] == 0) stopFirstRow[s] = i; stopRowCount[s]++; }
  // trips by route
  Integer[] tr = new Integer[tripCount];
  for (int i = 0; i < tripCount; i++) tr[i] = i;
  Arrays.sort(tr, (a, b) -> Integer.compare(tripRoute[a], tripRoute[b]));
  tripsByRoute = new int[tripCount]; routeFirstTrip = new int[routeCount]; routeTrips = new int[routeCount];
  for (int i = 0; i < tripCount; i++) { tripsByRoute[i] = tr[i]; int r = tripRoute[tr[i]]; if (routeTrips[r] == 0) routeFirstTrip[r] = i; routeTrips[r]++; }
  // frequencies by trip
  Integer[] fq = new Integer[fqCount];
  for (int i = 0; i < fqCount; i++) fq[i] = i;
  Arrays.sort(fq, (a, b) -> fqTrip[a] != fqTrip[b] ? Integer.compare(fqTrip[a], fqTrip[b]) : Integer.compare(fqStart[a], fqStart[b]));
  int[] a1 = new int[fqCount], a2 = new int[fqCount], a3 = new int[fqCount], a4 = new int[fqCount];
  for (int i = 0; i < fqCount; i++) { a1[i] = fqTrip[fq[i]]; a2[i] = fqStart[fq[i]]; a3[i] = fqEnd[fq[i]]; a4[i] = fqHeadway[fq[i]]; }
  fqTrip = a1; fqStart = a2; fqEnd = a3; fqHeadway = a4;
  tripFirstFq = new int[tripCount]; tripFqCount = new int[tripCount];
  for (int i = 0; i < fqCount; i++) { int t = fqTrip[i]; if (tripFqCount[t] == 0) tripFirstFq[t] = i; tripFqCount[t]++; }
  // shapes by key then sequence
  Integer[] sh = new Integer[shCount];
  for (int i = 0; i < shCount; i++) sh[i] = i;
  Arrays.sort(sh, (a, b) -> { int c = shKey[a].compareTo(shKey[b]); return c != 0 ? c : Integer.compare(shSeq[a], shSeq[b]); });
  String[] k = new String[shCount]; double[] la = new double[shCount], lo = new double[shCount]; int[] sq = new int[shCount];
  for (int i = 0; i < shCount; i++) { k[i] = shKey[sh[i]]; la[i] = shLat[sh[i]]; lo[i] = shLon[sh[i]]; sq[i] = shSeq[sh[i]]; }
  shKey = k; shLat = la; shLon = lo; shSeq = sq;
 }

 /** Indices from..to of keys, ordered by key (for binary search). */
 private static int[] sortedIndex(String[] keys, int from, int to) {
  Integer[] ord = new Integer[to - from];
  for (int i = 0; i < ord.length; i++) ord[i] = from + i;
  Arrays.sort(ord, (a, b) -> keys[a].compareTo(keys[b]));
  int[] out = new int[ord.length];
  for (int i = 0; i < ord.length; i++) out[i] = ord[i];
  return out;
 }
 /** Binary search; -1 when absent. */
 private static int find(String[] keys, int[] order, String key) {
  if (key == null) return -1;
  int lo = 0, hi = order.length - 1;
  while (lo <= hi) {
   int mid = (lo + hi) >>> 1;
   int c = keys[order[mid]].compareTo(key);
   if (c == 0) return order[mid];
   if (c < 0) lo = mid + 1; else hi = mid - 1;
  }
  return -1;
 }

 // ======================================================= basic lookups
 public synchronized int stopCount() { return ensureLoaded() ? stopCount : 0; }
 public synchronized int findStop(String key) { return ensureLoaded() ? find(stopKey, stopByKey, key) : -1; }
 public synchronized int findRoute(String key) { return ensureLoaded() ? find(routeKey, routeByKey, key) : -1; }
 public synchronized int findTrip(String id) { return ensureLoaded() ? find(tripId, tripById, id) : -1; }
 public synchronized Stop stop(int i) { return new Stop(stopKey[i], stopId[i], stopName[i], stopCode[i], stopLat[i], stopLon[i], stopFeed[i], stopStepFree[i]); }
 public synchronized Route route(int i) {
  return new Route(routeKey[i], routeId[i], routeName[i], routeLong[i], routeColor[i], routeFeed[i], "rail".equals(routeFeed[i]) ? "RAIL" : "BUS");
 }
 public synchronized int tripRoute(int t) { return tripRoute[t]; }
 public synchronized int tripDirection(int t) { return tripDir[t]; }
 public synchronized String tripId(int t) { return tripId[t]; }
 /** Where the trip goes: its headsign, else its last stop's name. */
 public synchronized String tripTowards(int t) {
  if (tripHeadsign[t] != null && !tripHeadsign[t].isBlank()) return tripHeadsign[t];
  return tripRows[t] == 0 ? "" : stopName[stStop[tripFirstRow[t] + tripRows[t] - 1]];
 }
 /** The trip's stops in order (stop indices). */
 public synchronized int[] tripStops(int t) {
  int[] out = new int[tripRows[t]];
  for (int i = 0; i < out.length; i++) out[i] = stStop[tripFirstRow[t] + i];
  return out;
 }
 /** Scheduled seconds after the trip's own first stop, per stop (same order as tripStops). */
 public synchronized int[] tripOffsets(int t) {
  int[] out = new int[tripRows[t]];
  int base = tripRows[t] == 0 ? 0 : stArr[tripFirstRow[t]];
  for (int i = 0; i < out.length; i++) out[i] = stArr[tripFirstRow[t] + i] - base;
  return out;
 }
 /** The trip's first scheduled time (seconds after midnight); for frequency trips this is only the template. */
 public synchronized int tripStart(int t) { return tripRows[t] == 0 ? -1 : stArr[tripFirstRow[t]]; }
 public synchronized boolean isFrequencyTrip(int t) { return tripFqCount.length > t && tripFqCount[t] > 0; }

 // ======================================================= calendar
 /** Does this trip's service run on that date (calendar + calendar_dates exceptions)? */
 public synchronized boolean runsOn(int trip, LocalDate date) { return serviceRuns(tripService[trip], date); }
 private boolean serviceRuns(String service, LocalDate date) {
  int ymd = date.getYear() * 10000 + date.getMonthValue() * 100 + date.getDayOfMonth();
  for (int i = 0; i < cdCount; i++) if (cdService[i].equals(service) && cdDate[i] == ymd) return cdType[i] == 1;
  for (int i = 0; i < calCount; i++) {
   if (!calService[i].equals(service)) continue;
   int dow = date.getDayOfWeek().getValue() - 1; // Monday = 0
   return calDays[i][dow] && ymd >= calStart[i] && ymd <= calEnd[i];
  }
  return false;
 }

 // ======================================================= search
 private static double metres(double lat1, double lon1, double lat2, double lon2) {
  double x = Math.toRadians(lon2 - lon1) * Math.cos(Math.toRadians((lat1 + lat2) / 2)), y = Math.toRadians(lat2 - lat1);
  return Math.sqrt(x * x + y * y) * 6_371_000;
 }
 public static double distanceM(double lat1, double lon1, double lat2, double lon2) { return metres(lat1, lon1, lat2, lon2); }

 /** Stops within maxM metres, nearest first. Postcondition: at most limit results; each result = {stopIndex, metres}. */
 public synchronized double[][] stopsNear(double lat, double lon, double maxM, int limit) {
  if (!ensureLoaded()) return new double[0][];
  double[][] found = new double[stopCount][];
  int n = 0;
  for (int i = 0; i < stopCount; i++) {
   double d = metres(lat, lon, stopLat[i], stopLon[i]);
   if (d <= maxM && stopRowCount[i] > 0) found[n++] = new double[]{i, d};
  }
  double[][] out = Arrays.copyOf(found, n);
  Arrays.sort(out, (a, b) -> Double.compare(a[1], b[1]));
  return Arrays.copyOf(out, Math.min(limit, n));
 }

 /** Stops whose name or code contains the words of q (any order), rail stations first. */
 public synchronized int[] searchStops(String q, int limit) {
  if (!ensureLoaded() || q == null || q.isBlank()) return new int[0];
  String[] words = q.toLowerCase(Locale.ROOT).trim().split("\\s+");
  int[] out = new int[limit];
  int n = 0;
  for (int pass = 0; pass < 2 && n < limit; pass++)
   for (int i = 0; i < stopCount && n < limit; i++) {
    if (("rail".equals(stopFeed[i])) != (pass == 0) || stopRowCount[i] == 0) continue;
    String hay = (stopName[i] + " " + (stopCode[i] == null ? "" : stopCode[i]) + " " + stopId[i]).toLowerCase(Locale.ROOT);
    boolean all = true;
    for (String w : words) if (!hay.contains(w)) { all = false; break; }
    if (all) out[n++] = i;
   }
  return Arrays.copyOf(out, n);
 }

 /** Routes whose name, number or description contains q; exact name matches first. */
 public synchronized int[] searchRoutes(String q, int limit) {
  if (!ensureLoaded() || q == null || q.isBlank()) return new int[0];
  String w = q.toLowerCase(Locale.ROOT).trim();
  int[] out = new int[limit];
  int n = 0;
  for (int pass = 0; pass < 2 && n < limit; pass++)
   for (int i = 0; i < routeCount && n < limit; i++) {
    if (routeTrips.length <= i || routeTrips[i] == 0) continue;
    boolean exact = routeName[i].equalsIgnoreCase(w) || routeId[i].equalsIgnoreCase(w);
    String hay = (routeName[i] + " " + routeId[i] + " " + routeLong[i]).toLowerCase(Locale.ROOT);
    if (pass == 0 ? exact : (!exact && hay.contains(w))) out[n++] = i;
   }
  return Arrays.copyOf(out, n);
 }

 /** The route a rider means by "T789" or "bus:U2220": by key, else by exact name. -1 when unknown. */
 public synchronized int routeByName(String nameOrKey) {
  if (!ensureLoaded() || nameOrKey == null) return -1;
  int k = find(routeKey, routeByKey, nameOrKey.trim());
  if (k >= 0) return k;
  for (int i = 0; i < routeCount; i++) if (routeName[i].equalsIgnoreCase(nameOrKey.trim()) || routeId[i].equalsIgnoreCase(nameOrKey.trim())) return i;
  return -1;
 }

 /** Routes that stop at a stop (each once). */
 public synchronized int[] routesAtStop(int stop) {
  if (!ensureLoaded()) return new int[0];
  int[] out = new int[16];
  int n = 0;
  for (int i = 0; i < stopRowCount[stop]; i++) {
   int r = tripRoute[stTrip[rowsByStop[stopFirstRow[stop] + i]]];
   boolean seen = false;
   for (int j = 0; j < n; j++) if (out[j] == r) { seen = true; break; }
   if (seen) continue;
   if (n == out.length) out = Arrays.copyOf(out, n * 2);
   out[n++] = r;
  }
  return Arrays.copyOf(out, n);
 }

 // ======================================================= route shape and directions
 /** The trips of a route that run on that date (all of them when none run that day). */
 public synchronized int[] routeTrips(int route, LocalDate date) {
  if (!ensureLoaded() || route < 0 || route >= routeTrips.length) return new int[0];
  int[] out = new int[routeTrips[route]];
  int n = 0;
  for (int i = 0; i < routeTrips[route]; i++) { int t = tripsByRoute[routeFirstTrip[route] + i]; if (date == null || runsOn(t, date)) out[n++] = t; }
  return Arrays.copyOf(out, n);
 }

 /** A typical trip for each direction (the one with the most stops), or -1. index 0 = direction 0, 1 = direction 1. */
 public synchronized int[] typicalTrips(int route, LocalDate date) {
  int[] trips = routeTrips(route, date);
  if (trips.length == 0) trips = routeTrips(route, null);
  int[] best = {-1, -1};
  for (int t : trips) {
   int d = tripDir[t] == 1 ? 1 : 0;
   if (best[d] < 0 || tripRows[t] > tripRows[best[d]]) best[d] = t;
  }
  return best;
 }

 /** The trip's drawn path: shape points when the feed has them, else the stops joined up. [lat[], lon[]] */
 public synchronized double[][] tripPath(int t) {
  String key = tripShape[t];
  if (key != null) {
   int lo = 0, hi = shCount - 1, first = -1;
   while (lo <= hi) { int mid = (lo + hi) >>> 1; int c = shKey[mid].compareTo(key); if (c < 0) lo = mid + 1; else { if (c == 0) first = mid; hi = mid - 1; } }
   if (first >= 0) {
    int last = first;
    while (last + 1 < shCount && shKey[last + 1].equals(key)) last++;
    int n = last - first + 1, step = Math.max(1, n / 400); // at most ~400 points to the browser
    double[] la = new double[n / step + 2], lo2 = new double[n / step + 2];
    int k = 0;
    for (int i = first; i <= last; i += step) { la[k] = shLat[i]; lo2[k] = shLon[i]; k++; }
    if ((last - first) % step != 0) { la[k] = shLat[last]; lo2[k] = shLon[last]; k++; } // always end at the last point
    return new double[][]{Arrays.copyOf(la, k), Arrays.copyOf(lo2, k)};
   }
  }
  int[] s = tripStops(t);
  double[] la = new double[s.length], lo2 = new double[s.length];
  for (int i = 0; i < s.length; i++) { la[i] = stopLat[s[i]]; lo2[i] = stopLon[s[i]]; }
  return new double[][]{la, lo2};
 }

 // ======================================================= timetables
 /**
  * Departures from the first stop of a route in one direction on a date, earliest first (seconds after midnight).
  * Frequency trips are expanded ("every 15 min from 6:00 to 23:00" → 6:00, 6:15, …); those times are
  * approximate, because the operator only promises the gap, not the exact minute.
  */
 public synchronized int[] departures(int route, int direction, LocalDate date) {
  int[] trips = routeTrips(route, date);
  int[] out = new int[256];
  int n = 0;
  for (int t : trips) {
   if ((tripDir[t] == 1 ? 1 : 0) != direction) continue;
   if (isFrequencyTrip(t)) {
    for (int f = tripFirstFq[t]; f < tripFirstFq[t] + tripFqCount[t]; f++)
     for (int s = fqStart[f]; s < fqEnd[f]; s += fqHeadway[f]) { if (n == out.length) out = Arrays.copyOf(out, n * 2); out[n++] = s; }
   } else if (tripRows[t] > 0) { if (n == out.length) out = Arrays.copyOf(out, n * 2); out[n++] = stArr[tripFirstRow[t]]; }
  }
  int[] r = Arrays.copyOf(out, n);
  Arrays.sort(r);
  return r;
 }

 /** The gap between buses (minutes) around a time: from frequencies when the feed has them, else from departures. 0 = unknown. */
 public synchronized int headwayMinutes(int route, int direction, LocalDate date, int aroundSec) {
  for (int t : routeTrips(route, date)) {
   if ((tripDir[t] == 1 ? 1 : 0) != direction || !isFrequencyTrip(t)) continue;
   for (int f = tripFirstFq[t]; f < tripFirstFq[t] + tripFqCount[t]; f++)
    if (aroundSec >= fqStart[f] && aroundSec < fqEnd[f]) return Math.round(fqHeadway[f] / 60f);
  }
  int[] d = departures(route, direction, date);
  int gaps = 0, sum = 0;
  for (int i = 1; i < d.length; i++) if (Math.abs(d[i] - aroundSec) <= 5400) { sum += d[i] - d[i - 1]; gaps++; }
  return gaps == 0 ? 0 : Math.round(sum / (gaps * 60f));
 }

 /** One scheduled arrival at a stop: when (seconds after midnight of `date`), which trip, and the row's position in the trip. */
 public record Scheduled(int seconds, int trip, int index, boolean approximate, boolean lastStop) {}

 /**
  * Scheduled arrivals at a stop between fromSec and toSec on a date, earliest first (yesterday's after-midnight
  * trips included). Postcondition: at most limit; trips that end at this stop are left out (nobody boards there).
  */
 public synchronized Scheduled[] arrivals(int stop, LocalDate date, int fromSec, int toSec, int limit) {
  if (!ensureLoaded() || stop < 0) return new Scheduled[0];
  Scheduled[] out = new Scheduled[64];
  int n = 0;
  LocalDate yesterday = date.minusDays(1);
  for (int i = 0; i < stopRowCount[stop]; i++) {
   int row = rowsByStop[stopFirstRow[stop] + i], t = stTrip[row];
   int index = row - tripFirstRow[t];
   boolean last = index == tripRows[t] - 1;
   if (last) continue;
   for (int day = 0; day < 2; day++) {
    LocalDate d = day == 0 ? date : yesterday;
    int shift = day == 0 ? 0 : -86400;
    if (!runsOn(t, d)) continue;
    if (isFrequencyTrip(t)) {
     int offset = stArr[row] - stArr[tripFirstRow[t]];
     for (int f = tripFirstFq[t]; f < tripFirstFq[t] + tripFqCount[t]; f++) {
      int firstDep = Math.max(fqStart[f], fromSec - offset - shift);
      int k = (int) Math.ceil((firstDep - fqStart[f]) / (double) fqHeadway[f]);
      for (int s = fqStart[f] + Math.max(0, k) * fqHeadway[f]; s < fqEnd[f]; s += fqHeadway[f]) {
       int at = s + offset + shift;
       if (at > toSec) break;
       if (at >= fromSec) { if (n == out.length) out = Arrays.copyOf(out, n * 2); out[n++] = new Scheduled(at, t, index, true, false); }
      }
     }
    } else {
     int at = stArr[row] + shift;
     if (at >= fromSec && at <= toSec) { if (n == out.length) out = Arrays.copyOf(out, n * 2); out[n++] = new Scheduled(at, t, index, false, false); }
    }
   }
  }
  Scheduled[] r = Arrays.copyOf(out, n);
  Arrays.sort(r, (a, b) -> Integer.compare(a.seconds(), b.seconds()));
  return Arrays.copyOf(r, Math.min(limit, n));
 }

 /** Which day types a date is, for labels ("Weekday", "Saturday", …). */
 public static String dayLabel(LocalDate d) {
  DayOfWeek w = d.getDayOfWeek();
  return w == DayOfWeek.SATURDAY ? "Saturday" : w == DayOfWeek.SUNDAY ? "Sunday" : "Weekday";
 }

 /** "18:05" from seconds after midnight (times past midnight wrap round). */
 public static String hhmm(int sec) {
  int s = ((sec % 86400) + 86400) % 86400;
  return String.format(Locale.ROOT, "%02d:%02d", s / 3600, (s % 3600) / 60);
 }
}
