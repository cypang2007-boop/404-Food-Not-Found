package com.foodnotfound.service;

import jakarta.annotation.PostConstruct;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * The Rapid KL rail timetable, from the same GTFS feed as GtfsService (Prasarana via data.gov.my, CC BY 4.0):
 * calendar.txt (which days), trips.txt, frequencies.txt (a train every N seconds between two times) and
 * stop_times.txt (minutes between stations). The feed gives headways, not exact departures, so this answers
 * "a train about every 4 min, 6 min on board, last train about 11:46 pm" — never a live time.
 *
 * Plain arrays and counters (course rule). Missing or unreadable feed: isLoaded() is false and ride() returns null.
 */
@Service
public class RailTimetable {
 private static final int MAX_SERVICES = 30, MAX_TRIPS = 200, MAX_WINDOWS = 800, MAX_STOP_TIMES = 4000;
 private static final int DAY = 24 * 3600;

 /** One train ride between two stations on the timetable for a day and time. */
 public record Ride(String headsign, String dayType, boolean running, int everyMin, Integer rideMin, Integer stops,
                    String firstTrain, String lastTrain) {}

 private final String[] serviceIds = new String[MAX_SERVICES];
 private final boolean[][] serviceDays = new boolean[MAX_SERVICES][7]; // Monday = 0
 private final LocalDate[] serviceEnd = new LocalDate[MAX_SERVICES];
 private int serviceCount;

 private final String[] tripIds = new String[MAX_TRIPS], tripService = new String[MAX_TRIPS], tripHeadsign = new String[MAX_TRIPS];
 private int tripCount;

 private final int[] winTrip = new int[MAX_WINDOWS], winStart = new int[MAX_WINDOWS], winEnd = new int[MAX_WINDOWS], winHeadway = new int[MAX_WINDOWS];
 private int winCount;

 private final int[] stTrip = new int[MAX_STOP_TIMES], stArrive = new int[MAX_STOP_TIMES], stDepart = new int[MAX_STOP_TIMES], stSeq = new int[MAX_STOP_TIMES];
 private final String[] stStop = new String[MAX_STOP_TIMES];
 private int stCount;
 private boolean loaded;
 private Path loadedZip;
 private long loadedStamp;

 @PostConstruct
 public void load() {
  Path zip = Paths.get("..", "data", "gtfs", "rail.zip").normalize();
  try { load(zip); }
  catch(IOException | RuntimeException e) { loaded = false; System.err.println("Rail timetable not loaded: " + e.getMessage()); }
 }

 /** Reads the feed. Precondition: zip is a GTFS zip. Postcondition: isLoaded() tells whether timetables are usable. */
 public synchronized void load(Path zipPath) throws IOException {
  serviceCount = tripCount = winCount = stCount = 0;
  loaded = false;
  loadedZip = zipPath;
  loadedStamp = stamp(zipPath);
  try(ZipFile zip = new ZipFile(zipPath.toFile())) {
   for(String[] f : rows(zip, "calendar.txt", 10)) {
    if(serviceCount >= MAX_SERVICES) break;
    serviceIds[serviceCount] = f[0].trim();
    for(int d = 0; d < 7; d++) serviceDays[serviceCount][d] = "1".equals(f[1 + d].trim());
    serviceEnd[serviceCount] = date(f[9]);
    serviceCount++;
   }
   for(String[] f : rows(zip, "trips.txt", 4)) {
    if(tripCount >= MAX_TRIPS) break;
    tripService[tripCount] = f[1].trim(); tripIds[tripCount] = f[2].trim(); tripHeadsign[tripCount] = f[3].trim();
    tripCount++;
   }
   for(String[] f : rows(zip, "frequencies.txt", 4)) {
    int t = trip(f[0]);
    if(t < 0 || winCount >= MAX_WINDOWS) continue;
    winTrip[winCount] = t; winStart[winCount] = seconds(f[1]); winEnd[winCount] = seconds(f[2]);
    winHeadway[winCount] = Integer.parseInt(f[3].trim());
    winCount++;
   }
   // stop_times.txt here: route_id,direction_id,trip_id,arrival_time,departure_time,stop_id,stop_sequence
   for(String[] f : rows(zip, "stop_times.txt", 7)) {
    int t = trip(f[2]);
    if(t < 0 || stCount >= MAX_STOP_TIMES) continue;
    stTrip[stCount] = t; stArrive[stCount] = seconds(f[3]); stDepart[stCount] = seconds(f[4]);
    stStop[stCount] = f[5].trim(); stSeq[stCount] = Integer.parseInt(f[6].trim());
    stCount++;
   }
  }
  loaded = winCount > 0 && stCount > 0;
 }

 public boolean isLoaded() { return loaded; }

 /** True when rail.zip was replaced since loading. Postcondition: never throws. The caller builds a new timetable. */
 public boolean fileChanged() { return loadedZip != null && stamp(loadedZip) != loadedStamp; }

 private static long stamp(Path p) {
  try { return java.nio.file.Files.exists(p) ? java.nio.file.Files.getLastModifiedTime(p).toMillis() * 31 + java.nio.file.Files.size(p) : 0; }
  catch(IOException e) { return -1; }
 }

 /**
  * The train from one station towards another at a given time.
  * Precondition: stop ids from stops.txt (e.g. "KJ19"); toStopId may be null (then any direction, no ride time).
  * Postcondition: null when the feed is missing or out of date for that day, or no trip serves both stations
  * in that order; otherwise running=false means no train at that time (before the first or after the last).
  */
 public Ride ride(String fromStopId, String toStopId, LocalDateTime when) {
  if(!loaded || fromStopId == null || when == null) return null;
  Ride today = rideOn(fromStopId, toStopId, when.toLocalDate(), when.toLocalTime().toSecondOfDay());
  if(today != null && !today.running() && when.getHour() < 3) { // just after midnight: the night before's last trains
   Ride late = rideOn(fromStopId, toStopId, when.toLocalDate().minusDays(1), when.toLocalTime().toSecondOfDay() + DAY);
   if(late != null && late.running()) return late;
  }
  return today;
 }

 private Ride rideOn(String fromStop, String toStop, LocalDate date, int t) {
  for(int trip = 0; trip < tripCount; trip++) {
   int s = service(tripService[trip]);
   if(s < 0 || !serviceDays[s][date.getDayOfWeek().getValue() - 1]) continue;
   if(serviceEnd[s] != null && date.isAfter(serviceEnd[s])) continue; // the timetable has expired: say nothing
   int a = stopTime(trip, fromStop);
   if(a < 0) continue;
   int b = toStop == null ? -1 : stopTime(trip, toStop);
   if(toStop != null && (b < 0 || stSeq[b] <= stSeq[a])) continue; // this trip runs the other way
   int offset = stDepart[a] - firstDeparture(trip);
   int every = 0, first = Integer.MAX_VALUE, last = -1;
   for(int w = 0; w < winCount; w++) {
    if(winTrip[w] != trip) continue;
    int from = winStart[w] + offset, to = winEnd[w] + offset;
    first = Math.min(first, from); last = Math.max(last, to);
    if(t >= from && t < to) every = (int)Math.round(winHeadway[w] / 60.0);
   }
   if(last < 0) continue;
   Integer rideMin = b < 0 ? null : (int)Math.max(1, Math.round((stArrive[b] - stDepart[a]) / 60.0));
   Integer stops = b < 0 ? null : stSeq[b] - stSeq[a];
   return new Ride(tripHeadsign[trip], dayType(date.getDayOfWeek()), every > 0, every, rideMin, stops, clock(first), clock(last));
  }
  return null;
 }

 private int firstDeparture(int trip) {
  int best = Integer.MAX_VALUE;
  for(int i = 0; i < stCount; i++) if(stTrip[i] == trip) best = Math.min(best, stDepart[i]);
  return best == Integer.MAX_VALUE ? 0 : best;
 }

 private int stopTime(int trip, String stop) {
  for(int i = 0; i < stCount; i++) if(stTrip[i] == trip && stStop[i].equalsIgnoreCase(stop)) return i;
  return -1;
 }

 private int trip(String id) {
  String want = id.trim();
  for(int i = 0; i < tripCount; i++) if(tripIds[i].equals(want)) return i;
  return -1;
 }

 private int service(String id) {
  for(int i = 0; i < serviceCount; i++) if(serviceIds[i].equals(id)) return i;
  return -1;
 }

 static String dayType(DayOfWeek d) {
  return switch(d) { case SATURDAY -> "Saturday"; case SUNDAY -> "Sunday"; default -> "weekday"; };
 }

 /** "6:00:00" or "24:10:00" → seconds after midnight of the service day. */
 static int seconds(String hms) {
  String[] p = hms.trim().split(":");
  return Integer.parseInt(p[0]) * 3600 + Integer.parseInt(p[1]) * 60 + (p.length > 2 ? Integer.parseInt(p[2]) : 0);
 }

 /** Seconds after midnight → "6:15 am", "11:46 pm" (past midnight wraps). */
 static String clock(int secs) {
  LocalTime t = LocalTime.ofSecondOfDay(((secs % DAY) + DAY) % DAY);
  int h = t.getHour() % 12 == 0 ? 12 : t.getHour() % 12;
  return h + ":" + String.format(Locale.ROOT, "%02d", t.getMinute()) + (t.getHour() < 12 ? " am" : " pm");
 }

 private static LocalDate date(String yyyymmdd) {
  String s = yyyymmdd.trim();
  if(s.length() != 8) return null;
  return LocalDate.of(Integer.parseInt(s.substring(0, 4)), Integer.parseInt(s.substring(4, 6)), Integer.parseInt(s.substring(6, 8)));
 }

 /** All data rows of one CSV in the zip (header skipped, BOM removed, short rows dropped). */
 private static String[][] rows(ZipFile zip, String name, int minFields) throws IOException {
  ZipEntry e = zip.getEntry(name);
  if(e == null) throw new IOException("Missing " + name);
  String[][] out = new String[64][];
  int n = 0;
  try(InputStream in = zip.getInputStream(e);
      BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
   r.readLine();
   String line;
   while((line = r.readLine()) != null) {
    if(line.isBlank()) continue;
    String[] f = line.split(",", -1);
    if(f.length < minFields) continue;
    if(n == out.length) { String[][] bigger = new String[n * 2][]; System.arraycopy(out, 0, bigger, 0, n); out = bigger; }
    out[n++] = f;
   }
  }
  String[][] kept = new String[n][];
  System.arraycopy(out, 0, kept, 0, n);
  return kept;
 }
}
