package com.foodnotfound.service;

import jakarta.annotation.PostConstruct;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Bus and train journeys from the official Rapid KL timetables (Prasarana GTFS via data.gov.my, CC BY 4.0):
 * rail.zip (LRT, MRT, Monorail, BRT), bus.zip (Rapid KL buses) and feeder.zip (MRT feeder buses).
 *
 * The search is round-based (the RAPTOR method): round 1 finds the best trips with one vehicle, round 2 with one
 * change, round 3 with two changes. Walking: up to MAX_ACCESS_M at each end, up to MAX_TRANSFER_M between vehicles.
 * Different options come from searching again with the lines of an earlier option left out.
 *
 * Times: most Rapid KL lines publish "a bus every N minutes" (frequencies.txt), so a wait is 0 to N minutes; the
 * "typical" time counts half of each gap, and every option carries its best and worst case. Feeder buses publish
 * exact departures, so their waits are exact. Nothing is live here; LiveBusService adds live positions.
 *
 * Plain arrays only (course rule): ids are found by binary search in sorted copies, never in a Map.
 */
@Service
public class JourneyPlanner {
 /** Walking limits (straight line, metres) and the walking model. */
 static final int MAX_ACCESS_M = 800, MAX_TRANSFER_M = 300;
 static final double WALK_FACTOR = 1.25, WALK_M_PER_MIN = 75; // 4.5 km/h
 /** Time to change vehicles at the same stop, seconds. */
 static final int CHANGE_SECONDS = 120;
 static final int ROUNDS = 3, MAX_OPTIONS = 8, MAX_SEARCHES = 12;
 /** A vehicle more than this far in the future is not offered (no service then). */
 static final int MAX_WAIT_SECONDS = 75 * 60;
 /** Options much slower than the best are dropped (typical minutes). */
 static final int MAX_SLOWER_MIN = 45;
 private static final int INF = Integer.MAX_VALUE / 4, DAY = 86400;

 // ---------- result records ----------
 /**
  * One step. mode: WALK, BUS or RAIL. For WALK only names, metres and minutes are set. everyMin: how often it runs
  * around then (null for exact timetables); departs: the exact clock time when the timetable has one.
  * routeId, fromStopId, toStopId: the ids in the timetable files (e.g. U7508, 1001897, KJ19), null for walks;
  * fares are matched on them, never on names.
  */
 public record Leg(String mode, String line, String lineName, String color, String towards,
                   String fromName, double fromLat, double fromLon, String toName, double toLat, double toLon,
                   int stops, int rideMin, Integer everyMin, String departs, int waitMinLow, int waitMinHigh,
                   int walkMeters, String firstService, String lastService, String[] alsoLines,
                   double[] lats, double[] lons, String feed, String routeId, String fromStopId, String toStopId) {}
 /** One way there: steps and minutes (best case, typical, worst case), changes, walking, arrival clock. */
 public record Option(Leg[] legs, int minutesLow, int minutesTypical, int minutesHigh, int changes, int walkMeters,
                      String arriveAround, String signature, int arriveSeconds, FareBook.Fares fares) {
  /** The same option with its fares (TravelPlanner adds them after the search). */
  public Option withFares(FareBook.Fares f) {
   return new Option(legs, minutesLow, minutesTypical, minutesHigh, changes, walkMeters, arriveAround, signature, arriveSeconds, f);
  }
 }
 /** The answer: options, best first; note explains an empty or partial answer. */
 public record Result(Option[] options, String note, String[] expiredFeeds) {}

 // ---------- stops ----------
 private int stopCount;
 private String[] stopKey = new String[0], stopName = new String[0];
 private double[] stopLat = new double[0], stopLon = new double[0];
 private String[] stopSortedKey; private int[] stopSortedIdx;
 // transfers within MAX_TRANSFER_M (CSR)
 private int[] xferStart, xferTo, xferMeters;
 // stop -> (trip, position) (CSR)
 private int[] stIdxStart, stIdxTrip, stIdxPos;

 // ---------- routes ----------
 private int routeCount;
 private String[] routeKey = new String[0], routeLine = new String[0], routeLong = new String[0], routeColor = new String[0];
 private boolean[] routeRail = new boolean[0];
 private String[] routeSortedKey; private int[] routeSortedIdx;

 // ---------- services (calendar.txt + calendar_dates.txt) ----------
 private int serviceCount;
 private String[] serviceKey = new String[0];
 private boolean[][] serviceDays = new boolean[0][];
 private int[] serviceStart = new int[0], serviceEnd = new int[0]; // yyyymmdd
 private int exceptionCount;
 private int[] excService = new int[0], excDate = new int[0], excType = new int[0];
 private String[] serviceSortedKey; private int[] serviceSortedIdx;

 // ---------- trips and stop times ----------
 private int tripCount;
 private String[] tripKey = new String[0], tripHeadsign = new String[0];
 private int[] tripRoute = new int[0], tripService = new int[0], tripShape = new int[0], tripDir = new int[0];
 private int[] tripFirst = new int[0], tripLen = new int[0];
 private String[] tripSortedKey; private int[] tripSortedIdx;
 private int stCount;
 private int[] stTrip = new int[0], stStop = new int[0], stArr = new int[0], stDep = new int[0], stSeq = new int[0];
 // frequency windows per trip (CSR after load)
 private int winCount;
 private int[] winTrip = new int[0], winStart = new int[0], winEnd = new int[0], winHeadway = new int[0];
 private int[] tripWinStart, tripWinLen;

 // ---------- shapes ----------
 private int shapeCount, shapePointCount;
 private String[] shapeKey = new String[0];
 private int[] shapeFirst = new int[0], shapeLen = new int[0];
 private double[] shapeLat = new double[0], shapeLon = new double[0];
 private String[] shapeSortedKey; private int[] shapeSortedIdx;

 private String[] feedNames = new String[0];
 private int[] feedEnd = new int[0]; // last yyyymmdd any service of the feed runs
 private boolean loaded;
 private Path loadedDir;
 private final long[] loadedStamp = new long[FEED_FILES.length];
 private static final String[][] FEED_FILES = {{"R", "rail.zip"}, {"B", "bus.zip"}, {"F", "feeder.zip"}};

 // ======================================================================================
 // Loading
 // ======================================================================================

 @PostConstruct
 public void load() {
  Path dir = Paths.get("..", "data", "gtfs").normalize();
  try { load(dir); }
  catch(IOException | RuntimeException e) { loaded = false; System.err.println("Journey planner not loaded: " + e.getMessage()); }
 }

 /** Loads rail.zip, bus.zip and feeder.zip from dir (missing feeds are skipped). Postcondition: isLoaded(). */
 public synchronized void load(Path dir) throws IOException {
  feedNames = new String[0]; feedEnd = new int[0];
  loadedDir = dir;
  for(int i = 0; i < FEED_FILES.length; i++) {
   String[] f = FEED_FILES[i];
   Path p = dir.resolve(f[1]);
   loadedStamp[i] = stamp(p);
   if(!Files.exists(p)) continue;
   try(ZipFile zip = new ZipFile(p.toFile())) { loadFeed(zip, f[0]); }
  }
  finish();
  loaded = tripCount > 0 && stopCount > 0;
  System.out.println("Journey planner: " + stopCount + " stops, " + routeCount + " lines, " + tripCount + " trips, "
   + stCount + " stop times, " + shapeCount + " shapes");
 }

 public boolean isLoaded() { return loaded; }

 /**
  * True when a timetable file was replaced, added or removed since loading (e.g. by the admin "refresh data"
  * download). Postcondition: never throws; false before the first load. The caller builds a new planner.
  */
 public boolean feedsChanged() {
  if(loadedDir == null) return false;
  for(int i = 0; i < FEED_FILES.length; i++) if(stamp(loadedDir.resolve(FEED_FILES[i][1])) != loadedStamp[i]) return true;
  return false;
 }

 /** "B:U7508" → "U7508": the id as written in the timetable file. */
 static String rawId(String key) { int c = key == null ? -1 : key.indexOf(':'); return c < 0 ? key : key.substring(c + 1); }

 /** Last-modified time and size of a file in one number (0 when it is missing). */
 private static long stamp(Path p) {
  try { return Files.exists(p) ? Files.getLastModifiedTime(p).toMillis() * 31 + Files.size(p) : 0; }
  catch(IOException e) { return -1; }
 }

 private void loadFeed(ZipFile zip, String feed) throws IOException {
  int feedIndex = feedNames.length;
  feedNames = Arrays.copyOf(feedNames, feedIndex + 1); feedNames[feedIndex] = feed;
  feedEnd = Arrays.copyOf(feedEnd, feedIndex + 1);
  Csv stops = csv(zip, "stops.txt");
  for(String[] r : stops.rows) {
   double lat = num(stops.get(r, "stop_lat")), lon = num(stops.get(r, "stop_lon"));
   if(lat == 0 && lon == 0) continue;
   addStop(feed + ":" + stops.get(r, "stop_id"), cleanStopName(stops.get(r, "stop_name"), feed.equals("R")), lat, lon);
  }
  sortStops();
  Csv routes = csv(zip, "routes.txt");
  for(String[] r : routes.rows) {
   String shortName = routes.get(r, "route_short_name"), longName = routes.get(r, "route_long_name");
   boolean rail = feed.equals("R");
   String line = rail ? longName : (shortName == null || shortName.isBlank() ? longName : shortName);
   String color = routes.get(r, "route_color");
   addRoute(feed + ":" + routes.get(r, "route_id"), line, rail ? null : longName,
    color == null || color.isBlank() ? (rail ? "#3F5D78" : "#256A3E") : "#" + color.toUpperCase(Locale.ROOT), rail);
  }
  sortRoutes();
  if(zip.getEntry("calendar.txt") != null) {
   Csv cal = csv(zip, "calendar.txt");
   String[] days = {"monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday"};
   for(String[] r : cal.rows) {
    boolean[] on = new boolean[7];
    for(int d = 0; d < 7; d++) on[d] = "1".equals(cal.get(r, days[d]));
    int end = (int) num(cal.get(r, "end_date"));
    addService(feed + ":" + cal.get(r, "service_id"), on, (int) num(cal.get(r, "start_date")), end);
    feedEnd[feedIndex] = Math.max(feedEnd[feedIndex], end);
   }
  }
  sortServices();
  if(zip.getEntry("calendar_dates.txt") != null) {
   Csv ex = csv(zip, "calendar_dates.txt");
   for(String[] r : ex.rows) {
    int s = find(serviceSortedKey, serviceSortedIdx, feed + ":" + ex.get(r, "service_id"));
    int date = (int) num(ex.get(r, "date"));
    if(s < 0) { // a service that exists only on listed dates
     addService(feed + ":" + ex.get(r, "service_id"), new boolean[7], date, date);
     sortServices();
     s = find(serviceSortedKey, serviceSortedIdx, feed + ":" + ex.get(r, "service_id"));
    }
    addException(s, date, (int) num(ex.get(r, "exception_type")));
    feedEnd[feedIndex] = Math.max(feedEnd[feedIndex], date);
   }
  }
  if(zip.getEntry("shapes.txt") != null) {
   Csv sh = csv(zip, "shapes.txt");
   String current = null;
   for(String[] r : sh.rows) {
    String key = feed + ":" + sh.get(r, "shape_id");
    if(!key.equals(current)) { addShape(key); current = key; }
    addShapePoint(num(sh.get(r, "shape_pt_lat")), num(sh.get(r, "shape_pt_lon")));
   }
   sortShapes();
  }
  Csv trips = csv(zip, "trips.txt");
  for(String[] r : trips.rows) {
   int route = find(routeSortedKey, routeSortedIdx, feed + ":" + trips.get(r, "route_id"));
   int service = find(serviceSortedKey, serviceSortedIdx, feed + ":" + trips.get(r, "service_id"));
   if(route < 0 || service < 0) continue;
   String shape = trips.get(r, "shape_id");
   int shapeIdx = shape == null || shape.isBlank() ? -1 : find(shapeSortedKey, shapeSortedIdx, feed + ":" + shape);
   String dir = trips.get(r, "direction_id");
   addTrip(feed + ":" + trips.get(r, "trip_id"), route, service, shapeIdx, dir == null || dir.isBlank() ? 0 : (int) num(dir),
    trips.get(r, "trip_headsign"));
  }
  sortTrips();
  Csv st = csv(zip, "stop_times.txt");
  int lastTrip = -1;
  for(String[] r : st.rows) {
   int trip = find(tripSortedKey, tripSortedIdx, feed + ":" + st.get(r, "trip_id"));
   int stop = find(stopSortedKey, stopSortedIdx, feed + ":" + st.get(r, "stop_id"));
   if(trip < 0 || stop < 0) continue;
   if(trip != lastTrip && tripLen[trip] > 0) throw new IOException("stop_times.txt is not grouped by trip in feed " + feed);
   if(trip != lastTrip) { tripFirst[trip] = stCount; lastTrip = trip; }
   addStopTime(trip, stop, seconds(st.get(r, "arrival_time")), seconds(st.get(r, "departure_time")), (int) num(st.get(r, "stop_sequence")));
   tripLen[trip]++;
  }
  if(zip.getEntry("frequencies.txt") != null) {
   Csv fr = csv(zip, "frequencies.txt");
   for(String[] r : fr.rows) {
    int trip = find(tripSortedKey, tripSortedIdx, feed + ":" + fr.get(r, "trip_id"));
    if(trip < 0) continue;
    addWindow(trip, seconds(fr.get(r, "start_time")), seconds(fr.get(r, "end_time")), (int) num(fr.get(r, "headway_secs")));
   }
  }
 }

 /** Sorts each trip's stop times by sequence, then builds the stop index, windows per trip, and walking transfers. */
 private void finish() {
  for(int t = 0; t < tripCount; t++) { // insertion sort by stop_sequence inside the trip (files are nearly sorted)
   int a = tripFirst[t], n = tripLen[t];
   for(int i = a + 1; i < a + n; i++) {
    int j = i;
    while(j > a && stSeq[j - 1] > stSeq[j]) { swapStopTime(j - 1, j); j--; }
   }
  }
  // stop -> (trip, pos)
  stIdxStart = new int[stopCount + 1];
  for(int i = 0; i < stCount; i++) stIdxStart[stStop[i] + 1]++;
  for(int s = 0; s < stopCount; s++) stIdxStart[s + 1] += stIdxStart[s];
  stIdxTrip = new int[stCount]; stIdxPos = new int[stCount];
  int[] fill = Arrays.copyOf(stIdxStart, stopCount);
  for(int t = 0; t < tripCount; t++)
   for(int p = 0; p < tripLen[t]; p++) {
    int s = stStop[tripFirst[t] + p];
    stIdxTrip[fill[s]] = t; stIdxPos[fill[s]] = p; fill[s]++;
   }
  // windows per trip
  tripWinStart = new int[tripCount]; tripWinLen = new int[tripCount];
  Arrays.fill(tripWinStart, -1);
  Integer[] order = new Integer[winCount];
  for(int i = 0; i < winCount; i++) order[i] = i;
  Arrays.sort(order, (x, y) -> winTrip[x] != winTrip[y] ? Integer.compare(winTrip[x], winTrip[y]) : Integer.compare(winStart[x], winStart[y]));
  int[] wt = new int[winCount], ws = new int[winCount], we = new int[winCount], wh = new int[winCount];
  for(int i = 0; i < winCount; i++) { int o = order[i]; wt[i] = winTrip[o]; ws[i] = winStart[o]; we[i] = winEnd[o]; wh[i] = winHeadway[o]; }
  winTrip = wt; winStart = ws; winEnd = we; winHeadway = wh;
  for(int i = 0; i < winCount; i++) { if(tripWinStart[wt[i]] < 0) tripWinStart[wt[i]] = i; tripWinLen[wt[i]]++; }
  buildTransfers();
 }

 /** Walking links between stops within MAX_TRANSFER_M, found with a grid of ~330 m cells. */
 private void buildTransfers() {
  final double cell = 0.003;
  int[] cellOf = new int[stopCount];
  double minLat = Double.MAX_VALUE, minLon = Double.MAX_VALUE, maxLon = -Double.MAX_VALUE;
  for(int s = 0; s < stopCount; s++) { minLat = Math.min(minLat, stopLat[s]); minLon = Math.min(minLon, stopLon[s]); maxLon = Math.max(maxLon, stopLon[s]); }
  int cols = (int)((maxLon - minLon) / cell) + 3;
  for(int s = 0; s < stopCount; s++) cellOf[s] = (int)((stopLat[s] - minLat) / cell + 1) * cols + (int)((stopLon[s] - minLon) / cell + 1);
  Integer[] byCell = new Integer[stopCount];
  for(int s = 0; s < stopCount; s++) byCell[s] = s;
  Arrays.sort(byCell, (a, b) -> Integer.compare(cellOf[a], cellOf[b]));
  int[] sortedCells = new int[stopCount];
  for(int i = 0; i < stopCount; i++) sortedCells[i] = cellOf[byCell[i]];
  int[] counts = new int[stopCount + 1];
  int[] to = new int[stopCount * 8], metres = new int[stopCount * 8];
  int n = 0;
  for(int s = 0; s < stopCount; s++) {
   counts[s] = n;
   for(int dr = -1; dr <= 1; dr++)
    for(int dc = -1; dc <= 1; dc++) {
     int c = cellOf[s] + dr * cols + dc;
     int i = lowerBound(sortedCells, c);
     for(; i < stopCount && sortedCells[i] == c; i++) {
      int o = byCell[i];
      if(o == s) continue;
      int m = (int) Math.round(metres(stopLat[s], stopLon[s], stopLat[o], stopLon[o]));
      if(m > MAX_TRANSFER_M) continue;
      if(n == to.length) { to = Arrays.copyOf(to, n * 2); metres = Arrays.copyOf(metres, n * 2); }
      to[n] = o; metres[n] = m; n++;
     }
    }
  }
  counts[stopCount] = n;
  xferStart = counts; xferTo = Arrays.copyOf(to, n); xferMeters = Arrays.copyOf(metres, n);
 }

 // ======================================================================================
 // Search
 // ======================================================================================

 /**
  * Bus and train options from one point to another, leaving around a time.
  * Precondition: coordinates are in WGS84; when is local time (Asia/Kuala_Lumpur).
  * Postcondition: never null; options sorted by typical minutes, then changes, then walking; at most MAX_OPTIONS.
  */
 public Result plan(double fromLat, double fromLon, String fromName, double toLat, double toLon, String toName, LocalDateTime when) {
  if(!loaded || when == null) return new Result(new Option[0], "The bus and train timetables are not loaded.", new String[0]);
  LocalDate date = when.toLocalDate();
  int today = ymd(date), yesterday = ymd(date.minusDays(1));
  String[] expired = expiredFeeds(today);
  boolean[] runsToday = new boolean[tripCount], runsYesterday = new boolean[tripCount];
  for(int t = 0; t < tripCount; t++) {
   runsToday[t] = serviceRuns(tripService[t], date, today);
   runsYesterday[t] = serviceRuns(tripService[t], date.minusDays(1), yesterday);
  }
  int depart = when.toLocalTime().toSecondOfDay();
  Option[] found = new Option[MAX_OPTIONS * 2];
  int nFound = 0;
  // searches: no ban, then leave out each line of each option found (a simple way to get different routes)
  boolean[][] bans = new boolean[MAX_SEARCHES][];
  bans[0] = new boolean[routeCount];
  int queued = 1;
  for(int q = 0; q < queued && q < MAX_SEARCHES && nFound < found.length; q++) {
   Option[] got = search(fromLat, fromLon, fromName, toLat, toLon, toName, depart, runsToday, runsYesterday, bans[q]);
   for(Option o : got) {
    if(o == null || contains(found, nFound, o.signature())) continue;
    found[nFound++] = o;
    if(nFound == found.length) break;
    for(Leg l : o.legs()) {
     if(l.mode().equals("WALK") || queued >= MAX_SEARCHES) continue;
     boolean[] ban = Arrays.copyOf(bans[q], routeCount);
     for(int r = 0; r < routeCount; r++) if(routeLine[r].equals(l.line())) ban[r] = true;
     bans[queued++] = ban;
    }
   }
  }
  Option[] kept = Arrays.copyOf(found, nFound);
  Arrays.sort(kept, (a, b) -> a.minutesTypical() != b.minutesTypical() ? Integer.compare(a.minutesTypical(), b.minutesTypical())
   : a.changes() != b.changes() ? Integer.compare(a.changes(), b.changes()) : Integer.compare(a.walkMeters(), b.walkMeters()));
  int n = 0;
  String[] stopsSeen = new String[kept.length];
  for(Option o : kept) {
   String ss = rideStops(o);
   if(contains(stopsSeen, n, ss)) continue; // same stops on other lines: already listed as "or 751, 780"
   if(n < MAX_OPTIONS && o.minutesTypical() <= kept[0].minutesTypical() + MAX_SLOWER_MIN) { stopsSeen[n] = ss; kept[n++] = o; }
  }
  kept = Arrays.copyOf(kept, n);
  int hour = when.getHour();
  String note = n > 0 ? null : expired.length > 0 ? "The timetable for that date has expired, so no bus or train route can be shown."
   : hour >= 23 || hour < 6 ? "Buses and trains have mostly stopped for the night (they start again around 6 am). Pick a later time, or try Drive, Bike or Carpool."
   : "No bus or train goes there with a short walk (up to 800 m) at each end and at most two changes. Try Drive, Bike or Carpool.";
  return new Result(kept, note, expired);
 }

 /** Where each ride gets on and off: two options with the same stops differ only in the line taken. */
 static String rideStops(Option o) {
  StringBuilder sb = new StringBuilder();
  for(Leg l : o.legs()) if(!l.mode().equals("WALK")) sb.append(l.fromName()).append('>').append(l.toName()).append('|');
  return sb.toString();
 }

 /** One RAPTOR run. Returns the best option for each number of vehicles (1, 2, 3), skipping banned lines. */
 private Option[] search(double fromLat, double fromLon, String fromName, double toLat, double toLon, String toName,
                         int depart, boolean[] runsToday, boolean[] runsYesterday, boolean[] banned) {
  int[][] arr = new int[ROUNDS + 1][stopCount];
  for(int[] a : arr) Arrays.fill(a, INF);
  int[] best = new int[stopCount];
  Arrays.fill(best, INF);
  // parents: kind 1 = walked from the start, 2 = rode trip, 3 = walked from another stop
  int[][] pKind = new int[ROUNDS + 1][stopCount], pTrip = new int[ROUNDS + 1][stopCount], pFrom = new int[ROUNDS + 1][stopCount];
  int[][] pBoard = new int[ROUNDS + 1][stopCount], pWaitHi = new int[ROUNDS + 1][stopCount], pShift = new int[ROUNDS + 1][stopCount];
  int[][] pWalk = new int[ROUNDS + 1][stopCount];
  boolean[] marked = new boolean[stopCount];
  for(int s = 0; s < stopCount; s++) {
   double m = metres(fromLat, fromLon, stopLat[s], stopLon[s]);
   if(m > MAX_ACCESS_M) continue;
   int walk = walkSeconds(m);
   arr[0][s] = depart + walk; best[s] = arr[0][s];
   pKind[0][s] = 1; pWalk[0][s] = (int) Math.round(m * WALK_FACTOR);
   marked[s] = true;
  }
  for(int k = 1; k <= ROUNDS; k++) {
   boolean[] next = new boolean[stopCount];
   for(int s = 0; s < stopCount; s++) {
    if(!marked[s]) continue;
    int ready = arr[k - 1][s] + (k > 1 && pKind[k - 1][s] == 2 ? CHANGE_SECONDS : 0);
    for(int i = stIdxStart[s]; i < stIdxStart[s + 1]; i++) {
     int t = stIdxTrip[i], pos = stIdxPos[i];
     if(banned[tripRoute[t]] || pos >= tripLen[t] - 1) continue;
     for(int shift = 0; shift >= -DAY; shift -= DAY) {
      if(shift == 0 ? !runsToday[t] : !runsYesterday[t]) continue;
      long board = boardTime(t, pos, ready - shift); // in the trip's own day
      if(board < 0 || board - (ready - shift) > MAX_WAIT_SECONDS) continue;
      int waitHi = headwayAt(t, pos, ready - shift);
      int b = (int) board + shift;
      int dep = stDep[tripFirst[t] + pos];
      for(int j = pos + 1; j < tripLen[t]; j++) {
       int u = stStop[tripFirst[t] + j];
       int a = b + (stArr[tripFirst[t] + j] - dep);
       if(a < arr[k][u] && a < best[u]) {
        arr[k][u] = a; best[u] = a; next[u] = true;
        pKind[k][u] = 2; pTrip[k][u] = t; pFrom[k][u] = s; pBoard[k][u] = b; pWaitHi[k][u] = waitHi; pShift[k][u] = shift;
       }
      }
     }
    }
   }
   // walking between stops after riding
   boolean[] walked = new boolean[stopCount];
   for(int u = 0; u < stopCount; u++) {
    if(!next[u] || pKind[k][u] != 2) continue;
    for(int x = xferStart[u]; x < xferStart[u + 1]; x++) {
     int v = xferTo[x];
     int a = arr[k][u] + walkSeconds(xferMeters[x]);
     if(a < arr[k][v] && a < best[v]) {
      arr[k][v] = a; best[v] = a; walked[v] = true;
      pKind[k][v] = 3; pFrom[k][v] = u; pWalk[k][v] = (int) Math.round(xferMeters[x] * WALK_FACTOR);
     }
    }
   }
   for(int v = 0; v < stopCount; v++) if(walked[v]) next[v] = true;
   marked = next;
  }
  // the best arrival at the restaurant for each number of vehicles
  Option[] out = new Option[ROUNDS];
  for(int k = 1; k <= ROUNDS; k++) {
   int bestStop = -1, bestTotal = INF, bestWalk = 0;
   for(int s = 0; s < stopCount; s++) {
    if(arr[k][s] >= INF || pKind[k][s] == 0) continue;
    double m = metres(stopLat[s], stopLon[s], toLat, toLon);
    if(m > MAX_ACCESS_M) continue;
    int total = arr[k][s] + walkSeconds(m);
    if(total < bestTotal) { bestTotal = total; bestStop = s; bestWalk = (int) Math.round(m * WALK_FACTOR); }
   }
   if(bestStop >= 0) out[k - 1] = build(k, bestStop, bestTotal, bestWalk, depart, fromLat, fromLon, fromName, toLat, toLon, toName,
    arr, pKind, pTrip, pFrom, pBoard, pWaitHi, pShift, pWalk);
  }
  return out;
 }

 /** Rebuilds the steps from the parent arrays (last step first, then reversed). */
 private Option build(int k, int lastStop, int total, int lastWalkM, int depart, double fromLat, double fromLon, String fromName,
                      double toLat, double toLon, String toName, int[][] arr, int[][] pKind, int[][] pTrip, int[][] pFrom,
                      int[][] pBoard, int[][] pWaitHi, int[][] pShift, int[][] pWalk) {
  Leg[] rev = new Leg[ROUNDS * 2 + 3];
  int n = 0, walkTotal = lastWalkM, waitSlack = 0, vehicles = 0;
  rev[n++] = walkLeg(stopName[lastStop], stopLat[lastStop], stopLon[lastStop], toName, toLat, toLon, lastWalkM);
  int s = lastStop, round = k;
  StringBuilder sig = new StringBuilder();
  while(round >= 0) {
   int kind = pKind[round][s];
   if(kind == 1) {
    rev[n++] = walkLeg(fromName, fromLat, fromLon, stopName[s], stopLat[s], stopLon[s], pWalk[round][s]);
    walkTotal += pWalk[round][s];
    break;
   }
   if(kind == 3) {
    int from = pFrom[round][s];
    rev[n++] = walkLeg(stopName[from], stopLat[from], stopLon[from], stopName[s], stopLat[s], stopLon[s], pWalk[round][s]);
    walkTotal += pWalk[round][s];
    s = from;
    continue; // same round: the ride that reached `from`
   }
   if(kind != 2) return null;
   int t = pTrip[round][s], from = pFrom[round][s];
   Leg ride = rideLeg(t, from, s, pBoard[round][s], arr[round - 1][from] + (round > 1 && pKind[round - 1][from] == 2 ? CHANGE_SECONDS : 0),
    pWaitHi[round][s], pShift[round][s]);
   if(ride == null) return null;
   rev[n++] = ride;
   vehicles++;
   waitSlack += pWaitHi[round][s];
   sig.insert(0, routeLine[tripRoute[t]] + ">");
   s = from; round--;
  }
  Leg[] legs = new Leg[n];
  for(int i = 0; i < n; i++) legs[i] = rev[n - 1 - i];
  legs = mergeWalks(dropTinyWalks(legs));
  for(int i = 0, prevRide = -1; i < legs.length; i++) { // getting off and back on the same line is never a real option
   if(legs[i].mode().equals("WALK")) continue;
   if(prevRide >= 0 && legs[prevRide].line().equals(legs[i].line())) return null;
   prevRide = i;
  }
  walkTotal = 0; // the total is the sum of the walks as shown (each rounded to 10 m)
  for(Leg l : legs) if(l.mode().equals("WALK")) walkTotal += l.walkMeters();
  int typical = (int) Math.round((total - depart) / 60.0);
  int lo = Math.max(1, (int) Math.round((total - depart - waitSlack / 2.0) / 60.0));
  int hi = (int) Math.round((total - depart + waitSlack / 2.0) / 60.0);
  return new Option(legs, lo, typical, Math.max(hi, typical), Math.max(0, vehicles - 1), walkTotal,
   RailTimetable.clock(total), sig.toString(), total, null);
 }

 private Leg walkLeg(String from, double fLat, double fLon, String to, double tLat, double tLon, int metres) {
  return new Leg("WALK", null, null, null, null, from, fLat, fLon, to, tLat, tLon, 0, 0, null, null, 0, 0,
   roundTo10(metres), null, null, new String[0], new double[]{fLat, tLat}, new double[]{fLon, tLon}, null, null, null, null);
 }

 /** A ride on trip t from stop a to stop b (indices into stops), boarding at clock b (seconds, may exceed a day). */
 private Leg rideLeg(int t, int fromStop, int toStop, int board, int ready, int waitHi, int shift) {
  int ia = -1, ib = -1;
  for(int p = 0; p < tripLen[t]; p++) {
   int s = stStop[tripFirst[t] + p];
   if(ia < 0 && s == fromStop) ia = p;
   else if(ia >= 0 && s == toStop) { ib = p; break; }
  }
  if(ia < 0 || ib < 0) return null;
  int route = tripRoute[t];
  int ride = stArr[tripFirst[t] + ib] - stDep[tripFirst[t] + ia];
  boolean exact = tripWinLen[t] == 0;
  Integer every;
  String departs = null;
  int waitLo, waitHiMin;
  if(exact) {
   departs = RailTimetable.clock(board);
   int gap = nextGap(t, ia, board - shift);
   every = gap > 0 ? (int) Math.round(gap / 60.0) : null;
   waitLo = waitHiMin = (int) Math.max(0, Math.round((board - ready) / 60.0));
  } else {
   int gapThen = headwayAt(t, ia, board - shift); // how often it runs once it starts
   every = waitHi > 0 ? (Integer)(int) Math.round(waitHi / 60.0) : gapThen > 0 ? (Integer)(int) Math.round(gapThen / 60.0) : null;
   if(waitHi > 0) { waitLo = 0; waitHiMin = every; } // 0 to one full gap
   else { waitLo = waitHiMin = (int) Math.max(0, Math.round((board - ready) / 60.0)); departs = RailTimetable.clock(board); } // the first one
  }
  int[] span = serviceSpan(t, ia);
  double[][] geo = path(t, ia, ib);
  String[] also = alsoLines(fromStop, toStop, route, ride);
  return new Leg(routeRail[route] ? "RAIL" : "BUS", routeLine[route], routeLong[route], routeColor[route],
   towards(tripHeadsign[t]), stopName[fromStop], stopLat[fromStop], stopLon[fromStop], stopName[toStop], stopLat[toStop], stopLon[toStop],
   ib - ia, (int) Math.max(1, Math.round(ride / 60.0)), every, departs, waitLo, waitHiMin, 0,
   span == null ? null : RailTimetable.clock(span[0]), span == null ? null : RailTimetable.clock(span[1]),
   also, geo[0], geo[1], feedOf(routeKey[route]), rawId(routeKey[route]), rawId(stopKey[fromStop]), rawId(stopKey[toStop]));
 }

 /** Earliest boarding at position pos of trip t at or after time `ready` (seconds in the trip's day); -1 if none. */
 long boardTime(int t, int pos, int ready) {
  int offset = stDep[tripFirst[t] + pos] - stDep[tripFirst[t]];
  if(tripWinLen[t] == 0) { // an exact trip
   int dep = stDep[tripFirst[t] + pos];
   return dep >= ready ? dep : -1;
  }
  long bestBoard = -1;
  for(int w = tripWinStart[t]; w < tripWinStart[t] + tripWinLen[t]; w++) {
   int lo = winStart[w] + offset, hi = winEnd[w] + offset;
   long b;
   if(ready < lo) b = lo;                                // before service starts: the first vehicle
   else if(ready < hi) b = ready + winHeadway[w] / 2;    // typical wait: half the gap
   else continue;
   if(bestBoard < 0 || b < bestBoard) bestBoard = b;
  }
  return bestBoard;
 }

 /** The gap between vehicles (seconds) at that time for a frequency trip; 0 for exact trips or outside service. */
 int headwayAt(int t, int pos, int ready) {
  if(tripWinLen[t] == 0) return 0;
  int offset = stDep[tripFirst[t] + pos] - stDep[tripFirst[t]];
  int bestH = 0; long bestB = Long.MAX_VALUE;
  for(int w = tripWinStart[t]; w < tripWinStart[t] + tripWinLen[t]; w++) {
   int lo = winStart[w] + offset, hi = winEnd[w] + offset;
   if(ready >= hi) continue;
   long b = ready < lo ? lo : ready + winHeadway[w] / 2; // same choice as boardTime
   if(b < bestB) { bestB = b; bestH = ready < lo ? 0 : winHeadway[w]; } // before service: the wait is known
  }
  return bestH;
 }

 /** For an exact trip: seconds until the next departure of the same line and direction from the same stop. */
 private int nextGap(int t, int pos, int dep) {
  int stop = stStop[tripFirst[t] + pos], best = Integer.MAX_VALUE;
  for(int i = stIdxStart[stop]; i < stIdxStart[stop + 1]; i++) {
   int o = stIdxTrip[i];
   if(o == t || tripRoute[o] != tripRoute[t] || tripDir[o] != tripDir[t] || tripService[o] != tripService[t]) continue;
   int d = stDep[tripFirst[o] + stIdxPos[i]] - dep;
   if(d > 0 && d < best) best = d;
  }
  return best == Integer.MAX_VALUE ? 0 : best;
 }

 /** First and last departure of this line and direction at this stop on the trip's service day. */
 private int[] serviceSpan(int t, int pos) {
  int stop = stStop[tripFirst[t] + pos], first = Integer.MAX_VALUE, last = -1;
  for(int i = stIdxStart[stop]; i < stIdxStart[stop + 1]; i++) {
   int o = stIdxTrip[i];
   if(tripRoute[o] != tripRoute[t] || tripDir[o] != tripDir[t] || tripService[o] != tripService[t]) continue;
   int p = stIdxPos[i];
   if(p >= tripLen[o] - 1) continue;
   int off = stDep[tripFirst[o] + p] - stDep[tripFirst[o]];
   if(tripWinLen[o] == 0) { first = Math.min(first, stDep[tripFirst[o] + p]); last = Math.max(last, stDep[tripFirst[o] + p]); }
   else for(int w = tripWinStart[o]; w < tripWinStart[o] + tripWinLen[o]; w++) {
    first = Math.min(first, winStart[w] + off); last = Math.max(last, winEnd[w] + off);
   }
  }
  return last < 0 ? null : new int[]{first, last};
 }

 /** Other lines that also go from a to b directly, in a similar time (shown as "or 751, 772"). */
 private String[] alsoLines(int a, int b, int route, int rideSecs) {
  String[] out = new String[6];
  int n = 0;
  for(int i = stIdxStart[a]; i < stIdxStart[a + 1] && n < out.length; i++) {
   int t = stIdxTrip[i], r = tripRoute[t];
   if(r == route || routeLine[r].equals(routeLine[route]) || contains(out, n, routeLine[r])) continue;
   int pa = stIdxPos[i];
   for(int p = pa + 1; p < tripLen[t]; p++)
    if(stStop[tripFirst[t] + p] == b) {
     int ride = stArr[tripFirst[t] + p] - stDep[tripFirst[t] + pa];
     if(ride <= rideSecs + 600) out[n++] = routeLine[r];
     break;
    }
  }
  return Arrays.copyOf(out, n);
 }

 /** The line on the map: the trip's shape between the two stops, else the stops themselves in order. */
 private double[][] path(int t, int ia, int ib) {
  int shape = tripShape[t];
  if(shape >= 0 && shapeLen[shape] >= 2) {
   int first = shapeFirst[shape], len = shapeLen[shape], cursor = first, from = -1, to = -1;
   for(int p = 0; p <= ib; p++) { // walk the stops forward along the shape, so loops are cut the right way
    int s = stStop[tripFirst[t] + p];
    int bestI = cursor; double bestD = Double.MAX_VALUE;
    for(int i = cursor; i < first + len; i++) {
     double d = sq(stopLat[s] - shapeLat[i]) + sq(stopLon[s] - shapeLon[i]);
     if(d < bestD) { bestD = d; bestI = i; }
     // once the line has passed within ~70 m of the stop and moved ~600 m away, stop: a loop comes back
     // past the same stop later, and that later pass belongs to a later stop
     if(bestD < 4e-7 && d > 3e-5) break;
    }
    // stay near the stop's own stretch: the next search starts here
    cursor = bestI;
    if(p == ia) from = bestI;
    if(p == ib) to = bestI;
   }
   if(from >= 0 && to > from) {
    int n = to - from + 1, step = Math.max(1, n / 300);
    int count = (n - 1) / step + 1 + ((n - 1) % step == 0 ? 0 : 1);
    double[] la = new double[count], lo = new double[count];
    int k = 0;
    for(int i = from; i <= to; i += step) { la[k] = shapeLat[i]; lo[k] = shapeLon[i]; k++; }
    if(k < count) { la[k] = shapeLat[to]; lo[k] = shapeLon[to]; }
    return new double[][]{la, lo};
   }
  }
  int n = ib - ia + 1;
  double[] la = new double[n], lo = new double[n];
  for(int p = ia; p <= ib; p++) { int s = stStop[tripFirst[t] + p]; la[p - ia] = stopLat[s]; lo[p - ia] = stopLon[s]; }
  return new double[][]{la, lo};
 }

 /** Two walks in a row (to a stop, then on to the restaurant) become one walk. */
 private static Leg[] mergeWalks(Leg[] legs) {
  Leg[] out = new Leg[legs.length];
  int n = 0;
  for(Leg l : legs) {
   if(n > 0 && l.mode().equals("WALK") && out[n - 1].mode().equals("WALK")) {
    Leg a = out[n - 1];
    out[n - 1] = new Leg("WALK", null, null, null, null, a.fromName(), a.fromLat(), a.fromLon(), l.toName(), l.toLat(), l.toLon(),
     0, 0, null, null, 0, 0, a.walkMeters() + l.walkMeters(), null, null, new String[0],
     new double[]{a.fromLat(), l.toLat()}, new double[]{a.fromLon(), l.toLon()}, null, null, null, null);
   } else out[n++] = l;
  }
  return Arrays.copyOf(out, n);
 }

 /** Walks under 20 m (getting off and on at the same pole) are not worth a step. */
 private static Leg[] dropTinyWalks(Leg[] legs) {
  int n = 0;
  Leg[] out = new Leg[legs.length];
  for(Leg l : legs) if(!(l.mode().equals("WALK") && l.walkMeters() < 20)) out[n++] = l;
  return Arrays.copyOf(out, n);
 }

 // ---------- calendar ----------
 private boolean serviceRuns(int s, LocalDate date, int ymd) {
  boolean on = serviceDays[s][date.getDayOfWeek().getValue() - 1] && ymd >= serviceStart[s] && ymd <= serviceEnd[s];
  for(int e = 0; e < exceptionCount; e++)
   if(excService[e] == s && excDate[e] == ymd) on = excType[e] == 1;
  return on;
 }

 /** Feeds whose timetable has ended before this date (so their lines are missing). */
 String[] expiredFeeds(int ymd) {
  String[] out = new String[feedNames.length];
  int n = 0;
  for(int f = 0; f < feedNames.length; f++)
   if(feedEnd[f] > 0 && ymd > feedEnd[f]) out[n++] = feedLabel(feedNames[f]);
  return Arrays.copyOf(out, n);
 }

 static String feedLabel(String feed) {
  return switch(feed) { case "R" -> "Rapid KL trains"; case "B" -> "Rapid KL buses"; default -> "MRT feeder buses"; };
 }
 private static String feedOf(String key) { return feedLabel(key.substring(0, 1)); }

 // ======================================================================================
 // Small helpers (names, numbers, arrays)
 // ======================================================================================

 /** "KL1440 LRT UNIVERSITI (TIMUR)" → "LRT Universiti (Timur)"; rail "BANGSAR - BANK RAKYAT" → "Bangsar". */
 static String cleanStopName(String raw, boolean rail) {
  if(raw == null) return "";
  String s = raw.trim().replaceFirst("^\\(M\\)\\s*", "").replaceFirst("^(KL|AJ|PJ|PPJ|SL|SA|KJ|SJ|BD|LG|KS|SP)\\d{1,5}\\s+", ""); // Rapid KL stop codes, never "SS15"
  if(rail) s = s.split(" - ")[0];
  String[] parts = s.split("/");
  StringBuilder joined = new StringBuilder();
  for(int i = 0; i < parts.length; i++) joined.append(i > 0 ? "/" : "").append(TravelPlanner.titleCase(parts[i]));
  String t = joined.toString();
  StringBuilder sb = new StringBuilder(t);
  for(int i = 1; i < sb.length(); i++) if(sb.charAt(i - 1) == '(') sb.setCharAt(i, Character.toUpperCase(sb.charAt(i)));
  return sb.toString();
 }

 /** "HAB SEKSYEN 2" → "Hab Seksyen 2"; "From Putra Heights to Gombak" → "Gombak". */
 static String towards(String headsign) {
  if(headsign == null || headsign.isBlank()) return null;
  int i = headsign.lastIndexOf(" to ");
  return TravelPlanner.titleCase(i < 0 ? headsign.trim() : headsign.substring(i + 4).trim());
 }

 static int walkSeconds(double straightMetres) { return (int) Math.round(straightMetres * WALK_FACTOR / WALK_M_PER_MIN * 60); }
 static int roundTo10(int m) { return Math.max(10, (m + 5) / 10 * 10); }
 private static double sq(double v) { return v * v; }
 private static int ymd(LocalDate d) { return d.getYear() * 10000 + d.getMonthValue() * 100 + d.getDayOfMonth(); }

 static double metres(double aLat, double aLon, double bLat, double bLon) {
  double dLat = Math.toRadians(bLat - aLat), dLon = Math.toRadians(bLon - aLon);
  double h = Math.sin(dLat / 2) * Math.sin(dLat / 2)
   + Math.cos(Math.toRadians(aLat)) * Math.cos(Math.toRadians(bLat)) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
  return 6371000.0 * 2 * Math.atan2(Math.sqrt(h), Math.sqrt(1 - h));
 }

 static int seconds(String hms) {
  if(hms == null || hms.isBlank()) return 0;
  String[] p = hms.trim().split(":");
  return Integer.parseInt(p[0]) * 3600 + Integer.parseInt(p[1]) * 60 + (p.length > 2 ? Integer.parseInt(p[2]) : 0);
 }

 private static double num(String v) {
  try { return v == null || v.isBlank() ? 0 : Double.parseDouble(v.trim()); } catch(NumberFormatException e) { return 0; }
 }

 private static boolean contains(Option[] a, int n, String sig) { for(int i = 0; i < n; i++) if(a[i].signature().equals(sig)) return true; return false; }
 private static boolean contains(String[] a, int n, String v) { for(int i = 0; i < n; i++) if(a[i].equals(v)) return true; return false; }

 private static int lowerBound(int[] a, int v) {
  int lo = 0, hi = a.length;
  while(lo < hi) { int m = (lo + hi) >>> 1; if(a[m] < v) lo = m + 1; else hi = m; }
  return lo;
 }

 /** Index of key via a sorted copy (binary search); -1 if absent. */
 private static int find(String[] sortedKeys, int[] sortedIdx, String key) {
  if(sortedKeys == null) return -1;
  int i = Arrays.binarySearch(sortedKeys, key);
  return i < 0 ? -1 : sortedIdx[i];
 }

 private static String[] sortedKeys(String[] keys, int n, int[][] idxOut) {
  Integer[] order = new Integer[n];
  for(int i = 0; i < n; i++) order[i] = i;
  Arrays.sort(order, (a, b) -> keys[a].compareTo(keys[b]));
  String[] sorted = new String[n];
  int[] idx = new int[n];
  for(int i = 0; i < n; i++) { sorted[i] = keys[order[i]]; idx[i] = order[i]; }
  idxOut[0] = idx;
  return sorted;
 }

 private void addStop(String key, String name, double lat, double lon) {
  if(stopCount == stopKey.length) {
   int c = Math.max(1024, stopCount * 2);
   stopKey = Arrays.copyOf(stopKey, c); stopName = Arrays.copyOf(stopName, c); stopLat = Arrays.copyOf(stopLat, c); stopLon = Arrays.copyOf(stopLon, c);
  }
  stopKey[stopCount] = key; stopName[stopCount] = name; stopLat[stopCount] = lat; stopLon[stopCount] = lon; stopCount++;
 }
 private void sortStops() { int[][] o = new int[1][]; stopSortedKey = sortedKeys(stopKey, stopCount, o); stopSortedIdx = o[0]; }

 private void addRoute(String key, String line, String longName, String color, boolean rail) {
  if(routeCount == routeKey.length) {
   int c = Math.max(64, routeCount * 2);
   routeKey = Arrays.copyOf(routeKey, c); routeLine = Arrays.copyOf(routeLine, c); routeLong = Arrays.copyOf(routeLong, c);
   routeColor = Arrays.copyOf(routeColor, c); routeRail = Arrays.copyOf(routeRail, c);
  }
  routeKey[routeCount] = key; routeLine[routeCount] = line == null ? "?" : line.trim(); routeLong[routeCount] = longName;
  routeColor[routeCount] = color; routeRail[routeCount] = rail; routeCount++;
 }
 private void sortRoutes() { int[][] o = new int[1][]; routeSortedKey = sortedKeys(routeKey, routeCount, o); routeSortedIdx = o[0]; }

 private void addService(String key, boolean[] days, int start, int end) {
  if(serviceCount == serviceKey.length) {
   int c = Math.max(16, serviceCount * 2);
   serviceKey = Arrays.copyOf(serviceKey, c); serviceDays = Arrays.copyOf(serviceDays, c);
   serviceStart = Arrays.copyOf(serviceStart, c); serviceEnd = Arrays.copyOf(serviceEnd, c);
  }
  serviceKey[serviceCount] = key; serviceDays[serviceCount] = days; serviceStart[serviceCount] = start; serviceEnd[serviceCount] = end;
  serviceCount++;
 }
 private void sortServices() { int[][] o = new int[1][]; serviceSortedKey = sortedKeys(serviceKey, serviceCount, o); serviceSortedIdx = o[0]; }

 private void addException(int service, int date, int type) {
  if(exceptionCount == excService.length) {
   int c = Math.max(16, exceptionCount * 2);
   excService = Arrays.copyOf(excService, c); excDate = Arrays.copyOf(excDate, c); excType = Arrays.copyOf(excType, c);
  }
  excService[exceptionCount] = service; excDate[exceptionCount] = date; excType[exceptionCount] = type; exceptionCount++;
 }

 private void addShape(String key) {
  if(shapeCount == shapeKey.length) {
   int c = Math.max(64, shapeCount * 2);
   shapeKey = Arrays.copyOf(shapeKey, c); shapeFirst = Arrays.copyOf(shapeFirst, c); shapeLen = Arrays.copyOf(shapeLen, c);
  }
  shapeKey[shapeCount] = key; shapeFirst[shapeCount] = shapePointCount; shapeLen[shapeCount] = 0; shapeCount++;
 }
 private void addShapePoint(double lat, double lon) {
  if(shapePointCount == shapeLat.length) {
   int c = Math.max(4096, shapePointCount * 2);
   shapeLat = Arrays.copyOf(shapeLat, c); shapeLon = Arrays.copyOf(shapeLon, c);
  }
  shapeLat[shapePointCount] = lat; shapeLon[shapePointCount] = lon; shapePointCount++; shapeLen[shapeCount - 1]++;
 }
 private void sortShapes() { int[][] o = new int[1][]; shapeSortedKey = sortedKeys(shapeKey, shapeCount, o); shapeSortedIdx = o[0]; }

 private void addTrip(String key, int route, int service, int shape, int dir, String headsign) {
  if(tripCount == tripKey.length) {
   int c = Math.max(1024, tripCount * 2);
   tripKey = Arrays.copyOf(tripKey, c); tripHeadsign = Arrays.copyOf(tripHeadsign, c); tripRoute = Arrays.copyOf(tripRoute, c);
   tripService = Arrays.copyOf(tripService, c); tripShape = Arrays.copyOf(tripShape, c); tripDir = Arrays.copyOf(tripDir, c);
   tripFirst = Arrays.copyOf(tripFirst, c); tripLen = Arrays.copyOf(tripLen, c);
  }
  tripKey[tripCount] = key; tripHeadsign[tripCount] = headsign; tripRoute[tripCount] = route; tripService[tripCount] = service;
  tripShape[tripCount] = shape; tripDir[tripCount] = dir; tripFirst[tripCount] = 0; tripLen[tripCount] = 0; tripCount++;
 }
 private void sortTrips() { int[][] o = new int[1][]; tripSortedKey = sortedKeys(tripKey, tripCount, o); tripSortedIdx = o[0]; }

 private void addStopTime(int trip, int stop, int arr, int dep, int seq) {
  if(stCount == stTrip.length) {
   int c = Math.max(65536, stCount * 2);
   stTrip = Arrays.copyOf(stTrip, c); stStop = Arrays.copyOf(stStop, c); stArr = Arrays.copyOf(stArr, c);
   stDep = Arrays.copyOf(stDep, c); stSeq = Arrays.copyOf(stSeq, c);
  }
  stTrip[stCount] = trip; stStop[stCount] = stop; stArr[stCount] = arr; stDep[stCount] = dep; stSeq[stCount] = seq; stCount++;
 }
 private void swapStopTime(int a, int b) {
  int x;
  x = stStop[a]; stStop[a] = stStop[b]; stStop[b] = x;
  x = stArr[a]; stArr[a] = stArr[b]; stArr[b] = x;
  x = stDep[a]; stDep[a] = stDep[b]; stDep[b] = x;
  x = stSeq[a]; stSeq[a] = stSeq[b]; stSeq[b] = x;
 }

 private void addWindow(int trip, int start, int end, int headway) {
  if(headway <= 0 || end <= start) return;
  if(winCount == winTrip.length) {
   int c = Math.max(1024, winCount * 2);
   winTrip = Arrays.copyOf(winTrip, c); winStart = Arrays.copyOf(winStart, c); winEnd = Arrays.copyOf(winEnd, c); winHeadway = Arrays.copyOf(winHeadway, c);
  }
  winTrip[winCount] = trip; winStart[winCount] = start; winEnd[winCount] = end; winHeadway[winCount] = headway; winCount++;
 }

 /** A CSV file from the zip: header names and rows (quotes handled; BOM removed). */
 private static final class Csv {
  String[] header; String[][] rows;
  String get(String[] row, String column) {
   for(int i = 0; i < header.length; i++) if(header[i].equals(column)) return i < row.length ? row[i].trim() : null;
   return null;
  }
 }

 private static Csv csv(ZipFile zip, String name) throws IOException {
  ZipEntry e = zip.getEntry(name);
  if(e == null) throw new IOException("Missing " + name);
  Csv c = new Csv();
  String[][] rows = new String[1024][];
  int n = 0;
  try(InputStream in = zip.getInputStream(e);
      BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
   String first = r.readLine();
   if(first == null) throw new IOException("Empty " + name);
   if(first.startsWith("﻿")) first = first.substring(1);
   c.header = split(first);
   for(int i = 0; i < c.header.length; i++) c.header[i] = c.header[i].trim();
   String line;
   while((line = r.readLine()) != null) {
    if(line.isBlank()) continue;
    if(n == rows.length) rows = Arrays.copyOf(rows, n * 2);
    rows[n++] = split(line);
   }
  }
  c.rows = Arrays.copyOf(rows, n);
  return c;
 }

 /** Splits one CSV line; a quoted field may contain commas and doubled quotes. */
 static String[] split(String line) {
  String[] out = new String[8];
  int n = 0;
  StringBuilder cur = new StringBuilder();
  boolean quoted = false;
  for(int i = 0; i < line.length(); i++) {
   char ch = line.charAt(i);
   if(quoted) {
    if(ch == '"' && i + 1 < line.length() && line.charAt(i + 1) == '"') { cur.append('"'); i++; }
    else if(ch == '"') quoted = false;
    else cur.append(ch);
   } else if(ch == '"') quoted = true;
   else if(ch == ',') { if(n == out.length) out = Arrays.copyOf(out, n * 2); out[n++] = cur.toString(); cur.setLength(0); }
   else cur.append(ch);
  }
  if(n == out.length) out = Arrays.copyOf(out, n + 1);
  out[n++] = cur.toString();
  return Arrays.copyOf(out, n);
 }
}
