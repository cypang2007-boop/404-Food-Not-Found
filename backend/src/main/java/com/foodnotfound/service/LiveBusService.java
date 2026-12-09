package com.foodnotfound.service;

import com.foodnotfound.api.GtfsRealtimeFeed;
import com.foodnotfound.api.GtfsRealtimeFeed.Vehicle;
import com.foodnotfound.util.FileStore;
import com.foodnotfound.util.TimeUtil;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;

/**
 * Live Rapid KL buses joined to the timetable: where each bus is along its trip, how late it is, how fresh its
 * GPS is, and when it reaches a stop. Rule-based and explainable (a FOP student can trace every number):
 *
 *  - Position on the trip: the stop-to-stop segment nearest the bus (point-to-segment distance in metres).
 *    Farther than OFF_ROUTE_M from every segment = "off its usual route" (a diversion, or a GPS error).
 *  - Delay: the GPS time minus the timetable time for that point of the trip.
 *  - GPS status: LIVE (updated within LIVE_SEC), STALE (within STALE_SEC: "last seen 6 min ago"), NO_GPS (older).
 *  - Stuck: a LIVE bus that has not moved STUCK_M in STUCK_SEC away from the ends of its trip.
 *  - ETA: the timetable's minutes from the bus to the stop, scaled by how fast this route really ran at this
 *    hour on earlier days (TravelHistory, saved in data/bus_travel_history.txt). No history yet = the timetable.
 *
 * The live feed has no crowd level; crowding comes only from students' reports (BusReports).
 * No student data is involved: only bus positions from the public feed.
 */
@Service
public class LiveBusService {
 static final int LIVE_SEC = 150, STALE_SEC = 600, STUCK_SEC = 600;
 static final double OFF_ROUTE_M = 500, STUCK_M = 40, AT_STOP_M = 40;
 private static final int MAX_TRACKED = 4000;

 public record LiveBus(String vehicleId, String plate, String routeKey, String routeName, String color, String towards, int direction,
                       double lat, double lon, double bearing, int speedKmh, long ageSec, String status, String statusText,
                       Integer delayMin, String nextStopKey, String nextStopName, int stopsDone, int stopsTotal,
                       boolean atStop, boolean offRoute, boolean stuck, String tripId) {}
 public record Arrival(String routeKey, String routeName, String color, String towards, String at, int minutes, boolean live,
                       String vehicleId, Integer stopsAway, String status, Integer delayMin, boolean approximate, boolean predicted) {}
 public record Disruption(String routeKey, String routeName, String kind, String text) {}
 public record FeedStatus(boolean ok, long updatedSecAgo, int buses, String problem, String source) {}
 /** One stop of a bus's trip, for "stop-by-stop" progress. state: PASSED, NEXT, AHEAD. eta = "18:05" for stops ahead. */
 public record TripStop(String key, String name, double lat, double lon, String state, String eta, Integer minutes) {}

 private final GtfsRealtimeFeed feed;
 private final TransitNetwork net;
 private final TravelHistory history;
 private final boolean online;
 private volatile long lastUse;
 private Thread poller;

 // what was seen of each bus last time (for stuck detection and learning real travel times)
 private final String[] obsVehicle = new String[MAX_TRACKED], obsTrip = new String[MAX_TRACKED];
 private final double[] obsLat = new double[MAX_TRACKED], obsLon = new double[MAX_TRACKED], obsPos = new double[MAX_TRACKED];
 private final long[] obsTs = new long[MAX_TRACKED], obsStillSince = new long[MAX_TRACKED];
 private int obsCount;
 private long processedFetch = -1;

 // the joined view of the latest snapshot
 private LiveBus[] current = new LiveBus[0];
 private int[] currentTrip = new int[0];
 private double[] currentSchedPos = new double[0];
 private long[] currentTs = new long[0];

 public LiveBusService(GtfsRealtimeFeed feed, TransitNetwork net, TravelHistory history, @Value("${livebus.online:true}") boolean online) {
  this.feed = feed; this.net = net; this.history = history; this.online = online;
 }

 /** Polls the feed every 30 s, but only while someone used the live bus screen in the last 15 minutes. */
 @PostConstruct
 void start() {
  if (!online) return;
  poller = new Thread(() -> {
   while (!Thread.currentThread().isInterrupted()) {
    try { Thread.sleep(30_000); } catch (InterruptedException e) { return; }
    if (System.currentTimeMillis() - lastUse < 15 * 60_000) { try { refresh(); } catch (RuntimeException ignored) { } }
    history.saveIfDue();
   }
  }, "live-bus-poller");
  poller.setDaemon(true);
  poller.start();
 }
 @PreDestroy
 void stop() { if (poller != null) poller.interrupt(); history.saveIfDue(); }

 private static long nowEpoch() { return TimeUtil.now().atZone(TimeUtil.ZONE).toEpochSecond(); }

 /** Joins the newest snapshot (once per download). */
 public synchronized FeedStatus refresh() {
  lastUse = System.currentTimeMillis();
  GtfsRealtimeFeed.Snapshot s = feed.snapshot();
  if (s.fetchedAt() != processedFetch) { processedFetch = s.fetchedAt(); join(s.vehicles()); }
  long ago = Math.max(0, (System.currentTimeMillis() - s.fetchedAt()) / 1000);
  return new FeedStatus(s.ok(), ago, current.length, s.problem(), "Prasarana GTFS Realtime via data.gov.my (CC BY 4.0)");
 }

 private void join(Vehicle[] vehicles) {
  long now = nowEpoch();
  LiveBus[] out = new LiveBus[vehicles.length];
  int[] trips = new int[vehicles.length];
  double[] pos = new double[vehicles.length];
  long[] tss = new long[vehicles.length];
  int n = 0;
  for (Vehicle v : vehicles) {
   int t = net.findTrip(v.tripId());
   if (t < 0) t = net.findTripSameShape(v.tripId());
   long age = v.timestamp() > 0 ? Math.max(0, now - v.timestamp()) : Long.MAX_VALUE / 4;
   String status = age <= LIVE_SEC ? "LIVE" : age <= STALE_SEC ? "STALE" : "NO_GPS";
   String vid = v.vehicleId() == null ? v.plate() : v.vehicleId();
   if (t < 0) { // a trip the timetable doesn't know: still a bus on the map, without progress
    int r = net.routeByName(v.routeId());
    TransitNetwork.Route route = r >= 0 ? net.route(r) : null;
    out[n] = new LiveBus(vid, v.plate(), route == null ? null : route.key(), route == null ? v.routeId() : route.name(), route == null ? null : route.color(),
     "", 0, v.lat(), v.lon(), v.bearing(), (int) Math.round(v.speed() * 3.6), Math.min(age, 99_999), status, statusText(status, age, false, false, null),
     null, null, null, 0, 0, false, false, false, v.tripId());
    trips[n] = -1; pos[n] = 0; tss[n] = v.timestamp(); n++;
    continue;
   }
   int[] stops = net.tripStops(t);
   int[] offs = net.tripOffsets(t);
   Progress p = progress(v.lat(), v.lon(), stops, offs);
   int start = startSeconds(v, t);
   Integer delay = null;
   LocalDate day = startDate(v);
   if (start >= 0 && day != null && v.timestamp() > 0 && !p.offRoute) {
    long scheduled = day.atStartOfDay(TimeUtil.ZONE).toEpochSecond() + start + Math.round(p.schedPos);
    long d = v.timestamp() - scheduled;
    if (Math.abs(d) < 3 * 3600) delay = (int) Math.round(d / 60.0);
   }
   boolean stuck = observe(vid, v.tripId(), v.lat(), v.lon(), p.schedPos, v.timestamp(), status, p.index, stops.length, net.tripRoute(t));
   TransitNetwork.Route route = net.route(net.tripRoute(t));
   int next = Math.min(p.index + 1, stops.length - 1);
   TransitNetwork.Stop ns = stops.length == 0 ? null : net.stop(stops[next]);
   out[n] = new LiveBus(vid, v.plate(), route.key(), route.name(), route.color(), net.tripTowards(t), net.tripDirection(t),
    v.lat(), v.lon(), v.bearing(), (int) Math.round(v.speed() * 3.6), Math.min(age, 99_999), stuck ? "STUCK" : status,
    statusText(stuck ? "STUCK" : status, age, p.offRoute, p.atStop, delay), delay, ns == null ? null : ns.key(), ns == null ? null : ns.name(),
    Math.min(p.index + 1, stops.length), stops.length, p.atStop, p.offRoute, stuck, v.tripId());
   trips[n] = t; pos[n] = p.schedPos; tss[n] = v.timestamp(); n++;
  }
  current = Arrays.copyOf(out, n); currentTrip = Arrays.copyOf(trips, n); currentSchedPos = Arrays.copyOf(pos, n); currentTs = Arrays.copyOf(tss, n);
 }

 static String statusText(String status, long age, boolean offRoute, boolean atStop, Integer delay) {
  String base = switch (status) {
   case "LIVE" -> "Live";
   case "STALE" -> "Last seen " + Math.max(1, age / 60) + " min ago";
   case "STUCK" -> "Not moving for 10+ min: may be stuck or out of service";
   default -> "GPS unavailable";
  };
  if (offRoute) return base + " · off its usual route (diversion?)";
  if (delay != null && ("LIVE".equals(status) || "STALE".equals(status))) {
   if (delay >= 3) base += " · " + delay + " min late";
   else if (delay <= -3) base += " · " + (-delay) + " min early";
   else base += " · on time";
  }
  return base;
 }

 /** Where a point is along a trip: index of the segment start, fraction, timetable seconds since the trip's start. */
 record Progress(int index, double fraction, double schedPos, double distanceM, boolean offRoute, boolean atStop) {}

 /**
  * Precondition: stops and offsets have the same length. Postcondition: the nearest segment (ties: the first).
  * Distances use a flat local projection, fine for a few kilometres.
  */
 Progress progress(double lat, double lon, int[] stops, int[] offs) {
  if (stops.length == 0) return new Progress(0, 0, 0, Double.MAX_VALUE, true, false);
  if (stops.length == 1) { TransitNetwork.Stop s = net.stop(stops[0]); double d = TransitNetwork.distanceM(lat, lon, s.lat(), s.lon()); return new Progress(0, 0, 0, d, d > OFF_ROUTE_M, d < AT_STOP_M); }
  int best = 0; double bestD = Double.MAX_VALUE, bestF = 0;
  double kx = 111_320 * Math.cos(Math.toRadians(lat)), ky = 110_540;
  for (int i = 0; i + 1 < stops.length; i++) {
   TransitNetwork.Stop a = net.stop(stops[i]), b = net.stop(stops[i + 1]);
   double ax = (a.lon() - lon) * kx, ay = (a.lat() - lat) * ky, bx = (b.lon() - lon) * kx, by = (b.lat() - lat) * ky;
   double dx = bx - ax, dy = by - ay, len2 = dx * dx + dy * dy;
   double f = len2 == 0 ? 0 : Math.max(0, Math.min(1, -(ax * dx + ay * dy) / len2));
   double px = ax + f * dx, py = ay + f * dy, d = Math.sqrt(px * px + py * py);
   if (d < bestD - 1e-6) { bestD = d; best = i; bestF = f; }
  }
  double sched = offs[best] + bestF * (offs[best + 1] - offs[best]);
  TransitNetwork.Stop nextStop = net.stop(stops[best + 1]);
  boolean atNext = TransitNetwork.distanceM(lat, lon, nextStop.lat(), nextStop.lon()) < AT_STOP_M;
  return new Progress(best, bestF, sched, bestD, bestD > OFF_ROUTE_M, atNext);
 }

 private static int startSeconds(Vehicle v, int t) { return v.startTime() != null ? TransitNetwork.clock(v.startTime()) : -1; }
 private LocalDate startDate(Vehicle v) {
  if (v.startDate() != null && v.startDate().length() == 8) {
   try { return LocalDate.parse(v.startDate(), DateTimeFormatter.BASIC_ISO_DATE); } catch (RuntimeException ignored) { }
  }
  return TimeUtil.now().toLocalDate();
 }

 /** Remembers this sighting; learns real travel time; says whether the bus looks stuck. */
 private boolean observe(String vid, String trip, double lat, double lon, double pos, long ts, String status, int index, int stops, int route) {
  if (vid == null) return false;
  int i = 0;
  while (i < obsCount && !obsVehicle[i].equals(vid)) i++;
  if (i == obsCount) {
   if (obsCount == MAX_TRACKED) return false;
   obsVehicle[i] = vid; obsTrip[i] = trip; obsLat[i] = lat; obsLon[i] = lon; obsPos[i] = pos; obsTs[i] = ts; obsStillSince[i] = ts; obsCount++;
   return false;
  }
  boolean sameTrip = trip.equals(obsTrip[i]);
  if (sameTrip && ts > obsTs[i]) {
   long took = ts - obsTs[i];
   double planned = pos - obsPos[i];
   if (took >= 60 && took <= 900 && planned >= 30) history.add(net.route(route).key(), TimeUtil.now(), took / planned);
  }
  double moved = TransitNetwork.distanceM(lat, lon, obsLat[i], obsLon[i]);
  if (!sameTrip || moved >= STUCK_M) { obsStillSince[i] = ts; obsLat[i] = lat; obsLon[i] = lon; }
  obsTrip[i] = trip; obsPos[i] = pos; obsTs[i] = ts;
  boolean middle = index > 0 && index < stops - 2;
  return "LIVE".equals(status) && middle && ts - obsStillSince[i] >= STUCK_SEC;
 }

 // ======================================================= queries
 /** Buses on a route (route = -1: all), optionally one direction (-1: both). */
 public synchronized LiveBus[] buses(int route, int direction) {
  refresh();
  String key = route >= 0 ? net.route(route).key() : null;
  LiveBus[] out = new LiveBus[current.length];
  int n = 0;
  for (LiveBus b : current) {
   if (key != null && !key.equals(b.routeKey())) continue;
   if (direction >= 0 && b.direction() != direction) continue;
   out[n++] = b;
  }
  return Arrays.copyOf(out, n);
 }

 /**
  * Every live bus of a line whose trip goes from one stop on to another (the same direction as a planned step),
  * wherever it is now, so the map can show the line's buses moving. Precondition: valid indexes.
  */
 public synchronized LiveBus[] busesGoing(int route, int fromStop, int toStop) {
  refresh();
  String key = net.route(route).key();
  LiveBus[] out = new LiveBus[current.length];
  int n = 0;
  for (int i = 0; i < current.length; i++) {
   int t = currentTrip[i];
   if (t < 0 || !key.equals(current[i].routeKey()) || "NO_GPS".equals(current[i].status())) continue;
   int[] stops = net.tripStops(t);
   for (int k = 0; k < stops.length; k++) if (stops[k] == fromStop) { if (reachesAfter(stops, k, toStop)) out[n++] = current[i]; break; }
  }
  return Arrays.copyOf(out, n);
 }

 /**
  * Every live bus with a GPS position inside a map area, like Moovit's map of moving buses.
  * Precondition: south < north, west < east. Postcondition: at most limit buses, never null.
  */
 public synchronized LiveBus[] busesIn(double south, double west, double north, double east, int limit) {
  refresh();
  LiveBus[] out = new LiveBus[Math.max(0, Math.min(limit, current.length))];
  int n = 0;
  for (LiveBus b : current) {
   if (n == out.length) break;
   if ("NO_GPS".equals(b.status())) continue;
   if (b.lat() >= south && b.lat() <= north && b.lon() >= west && b.lon() <= east) out[n++] = b;
  }
  return Arrays.copyOf(out, n);
 }

 /** One bus by vehicle id, or null. */
 public synchronized LiveBus bus(String vehicleId) {
  refresh();
  for (LiveBus b : current) if (b.vehicleId() != null && b.vehicleId().equals(vehicleId)) return b;
  return null;
 }

 /** The bus's trip, stop by stop, with predicted times for the stops still ahead. */
 public synchronized TripStop[] tripOf(String vehicleId) {
  refresh();
  for (int i = 0; i < current.length; i++) {
   if (!current[i].vehicleId().equals(vehicleId) || currentTrip[i] < 0) continue;
   int t = currentTrip[i];
   int[] stops = net.tripStops(t), offs = net.tripOffsets(t);
   int nextIdx = current[i].stopsDone() - 1 + 1; // index of the next stop
   double factor = history.factor(current[i].routeKey(), TimeUtil.now());
   TripStop[] out = new TripStop[stops.length];
   for (int k = 0; k < stops.length; k++) {
    TransitNetwork.Stop s = net.stop(stops[k]);
    if (k < nextIdx) { out[k] = new TripStop(s.key(), s.name(), s.lat(), s.lon(), "PASSED", null, null); continue; }
    long at = eta(currentTs[i], offs[k] - currentSchedPos[i], factor);
    int min = (int) Math.max(0, Math.round((at - nowEpoch()) / 60.0));
    out[k] = new TripStop(s.key(), s.name(), s.lat(), s.lon(), k == nextIdx ? "NEXT" : "AHEAD", clockOf(at), min);
   }
   return out;
  }
  return new TripStop[0];
 }

 /** True if the trip's stop list has toStop somewhere after position k. */
 private static boolean reachesAfter(int[] stops, int k, int toStop) {
  for (int j = k + 1; j < stops.length; j++) if (stops[j] == toStop) return true;
  return false;
 }

 private static long eta(long ts, double schedRemaining, double factor) { return ts + Math.round(Math.max(0, schedRemaining) * factor); }
 private static String clockOf(long epoch) {
  LocalDateTime t = LocalDateTime.ofEpochSecond(epoch, 0, TimeUtil.ZONE.getRules().getOffset(java.time.Instant.ofEpochSecond(epoch)));
  return String.format("%02d:%02d", t.getHour(), t.getMinute());
 }

 /**
  * The next buses at a stop: live ones (a bus on a trip that still reaches this stop) and the timetable's.
  * A scheduled time close to a live bus of the same line and direction is dropped (it is that bus).
  * Postcondition: earliest first, at most limit.
  */
 public synchronized Arrival[] arrivals(int stop, int limit) { return arrivals(stop, -1, -1, limit); }

 /**
  * The next buses of one line at a stop that also go on to toStop (one step of a planned route), so a bus
  * of the same line going the other way is never counted. route / toStop -1 = any.
  * Precondition: stop is a valid stop index. Postcondition: earliest first, at most limit.
  */
 public synchronized Arrival[] arrivals(int stop, int route, int toStop, int limit) {
  refresh();
  String routeOnly = route >= 0 ? net.route(route).key() : null;
  long now = nowEpoch();
  LocalDateTime clock = TimeUtil.now();
  Arrival[] out = new Arrival[64];
  int n = 0;
  String stopKey = net.stop(stop).key();
  for (int i = 0; i < current.length && n < out.length; i++) {
   int t = currentTrip[i];
   if (t < 0 || "NO_GPS".equals(current[i].status()) || current[i].offRoute()) continue;
   if (routeOnly != null && !routeOnly.equals(current[i].routeKey())) continue;
   int[] stops = net.tripStops(t), offs = net.tripOffsets(t);
   int next = current[i].stopsDone(); // index of the next stop
   for (int k = Math.max(0, next - (current[i].atStop() ? 1 : 0)); k < stops.length - 1; k++) {
    if (!net.stop(stops[k]).key().equals(stopKey)) continue;
    if (toStop >= 0 && !reachesAfter(stops, k, toStop)) break;
    double factor = history.factor(current[i].routeKey(), clock);
    long at = eta(currentTs[i], offs[k] - currentSchedPos[i], factor);
    int min = (int) Math.max(0, Math.round((at - now) / 60.0));
    if (at < now - 120) break; // a stale bus that should already have passed
    out[n++] = new Arrival(current[i].routeKey(), current[i].routeName(), current[i].color(), current[i].towards(), clockOf(at), min, true,
     current[i].vehicleId(), k - next + 1, current[i].status(), current[i].delayMin(), false, factor != 1.0);
    break;
   }
  }
  int liveCount = n;
  int nowSec = clock.getHour() * 3600 + clock.getMinute() * 60 + clock.getSecond();
  for (TransitNetwork.Scheduled s : net.arrivals(stop, clock.toLocalDate(), nowSec, nowSec + 3 * 3600, route >= 0 ? 400 : 40)) {
   if (n == out.length) break;
   if (route >= 0 && net.tripRoute(s.trip()) != route) continue;
   if (toStop >= 0 && !reachesAfter(net.tripStops(s.trip()), s.index(), toStop)) continue;
   TransitNetwork.Route r = net.route(net.tripRoute(s.trip()));
   String towards = net.tripTowards(s.trip());
   boolean covered = false;
   for (int j = 0; j < liveCount; j++) {
    int liveSec = nowSec + out[j].minutes() * 60;
    if (out[j].routeKey().equals(r.key()) && out[j].towards().equals(towards) && Math.abs(liveSec - s.seconds()) < 15 * 60) { covered = true; break; }
   }
   if (covered) continue;
   int min = Math.max(0, Math.round((s.seconds() - nowSec) / 60f));
   out[n++] = new Arrival(r.key(), r.name(), r.color(), towards, TransitNetwork.hhmm(s.seconds()), min, false, null, null, "SCHEDULED", null, s.approximate(), false);
  }
  Arrival[] all = Arrays.copyOf(out, n);
  Arrays.sort(all, (a, b) -> a.minutes() != b.minutes() ? Integer.compare(a.minutes(), b.minutes()) : Boolean.compare(b.live(), a.live()));
  return Arrays.copyOf(all, Math.min(limit, n));
 }

 /**
  * Problems on a route now, found from the live data: no live bus while the timetable says buses run, buses
  * stuck, off their route, or much later than usual. Rail has no live feed, so nothing is detected for rail.
  */
 public synchronized Disruption[] disruptions(int route) {
  refresh();
  TransitNetwork.Route r = net.route(route);
  if ("RAIL".equals(r.mode())) return new Disruption[0];
  Disruption[] out = new Disruption[8];
  int n = 0;
  int live = 0, stuck = 0, off = 0, late = 0;
  for (LiveBus b : current) {
   if (!r.key().equals(b.routeKey())) continue;
   if ("LIVE".equals(b.status()) || "STALE".equals(b.status())) live++;
   if (b.stuck()) stuck++;
   if (b.offRoute()) off++;
   if (b.delayMin() != null && b.delayMin() >= 15) late++;
  }
  LocalDateTime clock = TimeUtil.now();
  int nowSec = clock.getHour() * 3600 + clock.getMinute() * 60;
  boolean running = false;
  for (int d = 0; d < 2 && !running; d++) {
   int[] deps = net.departures(route, d, clock.toLocalDate());
   if (deps.length > 0 && nowSec >= deps[0] + 600 && nowSec <= deps[deps.length - 1]) running = true;
  }
  if (feed.snapshot().ok() && running && live == 0)
   out[n++] = new Disruption(r.key(), r.name(), "NO_LIVE_BUS", "No live bus seen on " + r.name() + " right now, though the timetable says it runs. Its GPS may be off, or there is a gap in service.");
  if (stuck > 0) out[n++] = new Disruption(r.key(), r.name(), "STUCK", stuck + (stuck == 1 ? " bus has" : " buses have") + " not moved for over 10 minutes.");
  if (off > 0) out[n++] = new Disruption(r.key(), r.name(), "OFF_ROUTE", off + (off == 1 ? " bus is" : " buses are") + " off the usual route (a diversion, or a GPS error).");
  if (late > 0) out[n++] = new Disruption(r.key(), r.name(), "LATE", late + (late == 1 ? " bus is" : " buses are") + " running 15+ minutes late.");
  return Arrays.copyOf(out, n);
 }

 /** Tests: forget what was seen. */
 synchronized void resetForTests() { obsCount = 0; processedFetch = -1; current = new LiveBus[0]; }

 // ======================================================= learned travel times
 /**
  * How long buses really take compared with the timetable, per route, day type and hour
  * (factor 1.2 = 20% slower than planned). Learned from live sightings; saved in data/bus_travel_history.txt
  * (routeKey|dayType|hour|count|sum). Plain arrays, at most MAX rows. Used for predicted ETAs.
  */
 @Service
 public static class TravelHistory {
  private static final int MAX = 20000, MIN_SAMPLES = 5;
  private final Path file;
  private final String[] key = new String[MAX];
  private final int[] count = new int[MAX];
  private final double[] sum = new double[MAX];
  private int size;
  private long dirtySince, savedAt;

  public TravelHistory(@Value("${carpool.data.dir:../data}") String dataDir) {
   file = Paths.get(dataDir).resolve("bus_travel_history.txt");
   for (String line : FileStore.readLines(file)) {
    String[] f = FileStore.splitFields(line);
    if (f.length < 5 || size == MAX) continue;
    try { key[size] = f[0] + "|" + f[1] + "|" + f[2]; count[size] = Integer.parseInt(f[3]); sum[size] = Double.parseDouble(f[4]); size++; }
    catch (NumberFormatException ignored) { }
   }
  }

  private static String bucket(String route, LocalDateTime t) {
   String day = t.getDayOfWeek().getValue() >= 6 ? "WEEKEND" : "WEEKDAY";
   return route + "|" + day + "|" + t.getHour();
  }

  /** Adds one sighting (ratio = real time / timetable time), ignoring absurd values. Old data fades: at most 200 samples count. */
  public synchronized void add(String route, LocalDateTime when, double ratio) {
   if (route == null || !(ratio >= 0.3 && ratio <= 4)) return;
   String k = bucket(route, when);
   int i = indexOf(k);
   if (i < 0) { if (size == MAX) return; i = size++; key[i] = k; count[i] = 0; sum[i] = 0; }
   if (count[i] >= 200) { sum[i] = sum[i] * 199 / count[i]; count[i] = 199; }
   count[i]++; sum[i] += ratio;
   if (dirtySince == 0) dirtySince = System.currentTimeMillis();
  }

  /** The learned factor for this route and hour, else 1.0 (= trust the timetable). Kept between 0.6 and 2.5. */
  public synchronized double factor(String route, LocalDateTime when) {
   int i = indexOf(bucket(route, when));
   if (i < 0 || count[i] < MIN_SAMPLES) return 1.0;
   return Math.max(0.6, Math.min(2.5, sum[i] / count[i]));
  }
  public synchronized int samples(String route, LocalDateTime when) { int i = indexOf(bucket(route, when)); return i < 0 ? 0 : count[i]; }

  private int indexOf(String k) { for (int i = 0; i < size; i++) if (key[i].equals(k)) return i; return -1; }

  /** Writes the file at most every 10 minutes, and only after a change. */
  public synchronized void saveIfDue() {
   if (dirtySince == 0 || System.currentTimeMillis() - savedAt < 10 * 60_000) return;
   String[] lines = new String[size];
   for (int i = 0; i < size; i++) {
    String[] k = key[i].split("\\|");
    lines[i] = FileStore.joinFields(k[0], k[1], k[2], String.valueOf(count[i]), String.valueOf(sum[i]));
   }
   FileStore.writeLines(file, lines);
   savedAt = System.currentTimeMillis(); dirtySince = 0;
  }
 }
}
