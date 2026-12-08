package com.foodnotfound.service;

import com.foodnotfound.model.FareEstimate;
import com.foodnotfound.model.Restaurant;
import com.foodnotfound.model.TransportJourney;
import com.foodnotfound.util.AreaDirectory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The three ways to get to a meal, side by side, for the Plan page: carpool, public transport, drive.
 *
 * Everything here is an ESTIMATE built from data we hold, except drive times from TomTom when a key is set:
 *   - where: the restaurant's coordinates (Member 2) or the zone centre; its 300 m drop-off cluster (DropoffDirectory)
 *   - public transport: the rail station nearest the restaurant (GTFS, Prasarana via data.gov.my, CC BY 4.0)
 *     plus Member 3's route guidance and fare range; live times and tracking are handed to Moovit / UM Touch
 *   - trains: the Rapid KL timetable (RailTimetable: how often, minutes on board, first and last train)
 *   - drive: OSRM roads; with a TomTom key, its traffic time on those roads (live now, typical for later);
 *     otherwise the OSRM time widened for rush hour, or straight line × road factor at a city speed
 *   - cycling: the OSRM bike route and its time (no traffic)
 *   - Grab: the same fare rates as the ride cards (rides.grab.*)
 * facts() is the only transport text the AI may use (see TransportGate).
 * Plain arrays and records only (course rule: no Collections for app data).
 */
@Service
public class TravelPlanner {
 /** Walk to a station counts as reasonable up to this straight-line distance. */
 static final double STATION_WALK_KM = 1.2;
 /** Walking takes longer than the straight line; streets add about a quarter. */
 static final double WALK_FACTOR = 1.25;
 static final double WALK_KMH = 4.5;
 /** City driving speeds (km/h): rush hour, otherwise. Estimates only. */
 static final double PEAK_KMH_SLOW = 16, PEAK_KMH_FAST = 24, CALM_KMH_SLOW = 24, CALM_KMH_FAST = 34;
 /** Door-to-door public transport speed incl. waiting (km/h), used only when Member 3 gives no total. */
 static final double TRANSIT_KMH_SLOW = 11, TRANSIT_KMH_FAST = 17;

 /**
  * Rail lines by GTFS stops.txt route_id: display name, official colour (routes.txt), and the station a UM bus
  * reaches on that line (null = change trains from the Kelana Jaya Line at an interchange) and its stops.txt name.
  */
 static final String[][] LINES = {
  {"KJ", "Kelana Jaya Line", "#D50032", "LRT Universiti", "UNIVERSITI"},
  {"MRT", "Kajang Line", "#047940", "MRT Phileo Damansara", "PHILEO DAMANSARA"},
  {"PYL", "Putrajaya Line", "#FFCD00", null},
  {"AG", "Ampang Line", "#E57200", null},
  {"PH", "Sri Petaling Line", "#76232F", null},
  {"MR", "KL Monorail", "#84BD00", null},
  {"BRT", "Sunway BRT", "#115740", null},
  {"SA", "Shah Alam Line", "#FF00FF", null}
 };

 public record Point(String name, double lat, double lon) {}
 /** One coloured chip on the route strip: kind is walk, bus, rail or change. */
 public record Leg(String kind, String label, String detail, String color) {}
 /** A piece of the route drawn on the map: kind bus / rail / walk / drive, in its colour, as parallel arrays. */
 public record Path(String kind, String color, double[] lats, double[] lons) {}
 public record Transit(Leg[] legs, String stationName, String lineName, String lineColor, Double stationLat, Double stationLon,
                       Integer walkMeters, int minutesLow, int minutesHigh, String fare, String[] steps, String source, Path[] paths,
                       Train train) {}
 /**
  * The timetable for the train leg (not live): line, which way, how often around the departure time, minutes and
  * stops on board (null after a change of trains), the first and last train at that station, and the last train back.
  */
 public record Train(String line, String towards, String fromStation, String toStation, String dayType, boolean running,
                     int everyMin, Integer rideMin, Integer stops, String firstTrain, String lastTrain, String lastBack) {}
 /**
  * One way to drive there: the main roads, distance, a time range and its line. With TomTom, minutesLow = minutesHigh
  * = its time with traffic and delayMinutes is the part caused by traffic; otherwise both stay null (estimate).
  */
 public record DriveRoute(String via, double km, int minutesLow, int minutesHigh, double[] lats, double[] lons,
                          Integer trafficMinutes, Integer delayMinutes) {}
 /** traffic: "live" (TomTom, leaving now), "typical" (TomTom's prediction for later) or null (estimate). */
 public record Drive(double roadKm, int minutesLow, int minutesHigh, boolean rushHour, DriveRoute[] routes, boolean roadData,
                     String traffic) {}
 public record Grab(String alone, String shared) {}
 /** The cycling route: distance, minutes without stops, its line. */
 public record Cycle(double km, int minutes, double[] lats, double[] lons) {}
 /** routes: bus and train options from the Rapid KL timetables (JourneyPlanner), best first; may be null. */
 public record TravelOptions(Point from, Point to, Point dropoff, String clusterId, Transit transit, Drive drive, Grab grab,
                             Cycle cycle, JourneyPlanner.Result routes, String[] facts) {}

 private final TransportationManager transport;
 private final GtfsService gtfs;          // optional: no station without it
 private final DropoffDirectory dropoffs; // optional: no cluster without it
 private final FareEstimate.Rates rates;
 private com.foodnotfound.api.RoadRouteService roads; // optional: real roads and paths; estimates without it

 private com.foodnotfound.api.TrafficService traffic; // optional: TomTom traffic times when a key is set
 private volatile RailTimetable timetable;            // optional: how often trains run, minutes on board
 private volatile JourneyPlanner journeys;            // optional: step-by-step bus and train options
 private volatile boolean reloading;                  // a newer timetable is being read in the background
 private FareWorker fares;                            // optional: official Rapid KL fares (MyRapid), saved and refreshed

 @Autowired(required = false)
 public void setRoads(com.foodnotfound.api.RoadRouteService r) { roads = r; }
 @Autowired(required = false)
 public void setTraffic(com.foodnotfound.api.TrafficService t) { traffic = t; }
 @Autowired(required = false)
 public void setTimetable(RailTimetable t) { timetable = t; }
 @Autowired(required = false)
 public void setJourneys(JourneyPlanner j) { journeys = j; }
 @Autowired(required = false)
 public void setFares(FareWorker f) { fares = f; }

 /**
  * Adds MyRapid fares to every option: per ride, and a total only when every ride has one.
  * Postcondition: options without a known fare keep fares with unknownRides > 0; waits for MyRapid at most FareWorker.PLAN_BUDGET_MS.
  */
 JourneyPlanner.Result withFares(JourneyPlanner.Result r, LocalDateTime when) {
  if(r == null || fares == null || r.options().length == 0) return r;
  long deadline = System.currentTimeMillis() + FareWorker.PLAN_BUDGET_MS;
  JourneyPlanner.Option[] out = new JourneyPlanner.Option[r.options().length];
  for(int i = 0; i < out.length; i++) {
   JourneyPlanner.Option o = r.options()[i];
   out[i] = o.withFares(fares.price(o.legs(), when, deadline));
  }
  return new JourneyPlanner.Result(out, r.note(), r.expiredFeeds());
 }

 /**
  * When the timetable files were replaced (Member 3's admin "refresh data" download, or by hand), reads them
  * into a new planner in the background and swaps it in when it is ready; until then plans use the old one.
  * A new copy that fails to load is thrown away. Postcondition: returns at once.
  */
 void reloadIfFeedsChanged() {
  JourneyPlanner jp = journeys;
  RailTimetable tt = timetable;
  boolean jpOld = jp != null && jp.feedsChanged(), ttOld = tt != null && tt.fileChanged();
  if(reloading || (!jpOld && !ttOld)) return;
  reloading = true;
  Thread t = new Thread(() -> {
   try {
    if(jpOld) { JourneyPlanner fresh = new JourneyPlanner(); fresh.load(); if(fresh.isLoaded()) journeys = fresh; }
    if(ttOld) { RailTimetable fresh = new RailTimetable(); fresh.load(); if(fresh.isLoaded()) timetable = fresh; }
   } finally { reloading = false; }
  }, "timetable-reload");
  t.setDaemon(true);
  t.start();
 }

 @Autowired
 public TravelPlanner(TransportationManager transport, GtfsService gtfs,
                      DropoffDirectory dropoffs, CarpoolManager carpools) {
  this(transport, gtfs, dropoffs, carpools.getFareRates());
 }

 /** For tests: any of gtfs / dropoffs may be null. */
 public TravelPlanner(TransportationManager transport, GtfsService gtfs, DropoffDirectory dropoffs, FareEstimate.Rates rates) {
  this.transport = transport; this.gtfs = gtfs; this.dropoffs = dropoffs;
  this.rates = rates == null ? FareEstimate.Rates.DEFAULT : rates;
 }

 /**
  * Builds the options for one trip.
  * Precondition: area is a cleaned destination area; departure is a validated future time.
  * Postcondition: never null; unknown parts stay null (no coordinates → no map points, no station).
  */
 public TravelOptions plan(Restaurant restaurant, String area, String placeName, LocalDateTime departure) {
  Point target = restaurant != null && !(restaurant.getLatitude() == 0 && restaurant.getLongitude() == 0)
   ? new Point(placeName, restaurant.getLatitude(), restaurant.getLongitude()) : null;
  return plan(target, restaurant == null ? null : restaurant.getId(), area, placeName, departure, true);
 }

 /** Build the standard travel options to the mall itself. */
 public TravelOptions planMall(MallDirectory.Mall mall, String area, LocalDateTime departure) {
  Point target = new Point(mall.name(), mall.latitude(), mall.longitude());
  return plan(target, null, area, mall.name(), departure, false);
 }

 private TravelOptions plan(Point to, String restaurantId, String area, String placeName,
                            LocalDateTime departure, boolean useDropoff) {
  Point from = new Point("UM KL Gate", DropoffDirectory.GATE_LAT, DropoffDirectory.GATE_LON);
  Point dropoff = null;
  String clusterId = null;
  if(useDropoff && dropoffs != null) {
   DropoffDirectory.Place p = dropoffs.resolve(restaurantId, area);
   if(p == null) p = dropoffs.forAreaName(area); // "SS2" typed, zone "SS 2": still a point, so real routes
   if(p != null) {
    if(p.clusterId() != null) { clusterId = p.clusterId(); dropoff = new Point("Drop-off", p.latitude(), p.longitude()); }
    if(to == null) to = new Point(p.zoneName() + " (area centre)", p.latitude(), p.longitude());
   }
  }

  Double roadKm = to != null ? round1(DropoffDirectory.haversineKm(from.lat(), from.lon(), to.lat(), to.lon()) * DropoffDirectory.ROAD_FACTOR)
   : AreaDirectory.kmFromUM(area);
  com.foodnotfound.api.RoadRouteService.Route[] real = roads == null || to == null ? new com.foodnotfound.api.RoadRouteService.Route[0]
   : roads.drive(from.lat(), from.lon(), to.lat(), to.lon());
  Drive drive;
  if(real.length > 0) { drive = withTraffic(drive(real, departure), departure); roadKm = drive.roadKm(); }
  else drive = roadKm == null ? null : drive(roadKm, departure);
  Grab grab = null;
  if(roadKm != null) {
   FareEstimate alone = FareEstimate.ofKm(roadKm, 1, 1, rates), four = FareEstimate.ofKm(roadKm, 4, 1, rates);
   grab = new Grab(alone.label(), four.label());
  }
  Transit transit = transit(area, placeName, from, to, roadKm, departure);
  Cycle cycle = null;
  if(roads != null && to != null) {
   var bike = roads.bike(from.lat(), from.lon(), to.lat(), to.lon());
   if(bike != null) cycle = new Cycle(bike.distanceKm(), bike.minutes(), bike.lats(), bike.lons());
  }
  JourneyPlanner.Result routes = null;
  reloadIfFeedsChanged();
  JourneyPlanner jp = journeys;
  if(jp != null && jp.isLoaded() && to != null && departure != null)
   routes = withWalkAlone(withFares(withFootpaths(jp.plan(from.lat(), from.lon(), from.name(), to.lat(), to.lon(), placeName, departure)), departure),
    from, to, placeName, departure);
  String[] facts = facts(placeName, area, clusterId, transit, drive, grab, cycle, departure);
  return new TravelOptions(from, to, dropoff, clusterId, transit, drive, grab, cycle, routes, withRouteFacts(facts, routes));
 }

 /** Driving estimate from distance only. Rush hour = weekdays 7–10 am and 5–8 pm. */
 static Drive drive(double roadKm, LocalDateTime when) {
  boolean rush = isRushHour(when);
  double slow = rush ? PEAK_KMH_SLOW : CALM_KMH_SLOW, fast = rush ? PEAK_KMH_FAST : CALM_KMH_FAST;
  int lo = (int)Math.ceil(roadKm / fast * 60) + 2;   // + finding parking
  int hi = (int)Math.ceil(roadKm / slow * 60) + 5;
  return new Drive(roadKm, lo, Math.max(hi, lo), rush, new DriveRoute[0], false, null);
 }

 /** OSRM gives a time without traffic: low = that + parking, high = × 1.5 (× 2 in rush hour) + parking. */
 static final double TRAFFIC_CALM = 1.5, TRAFFIC_RUSH = 2.0;
 static Drive drive(com.foodnotfound.api.RoadRouteService.Route[] real, LocalDateTime when) {
  boolean rush = isRushHour(when);
  DriveRoute[] out = new DriveRoute[real.length];
  for(int i = 0; i < real.length; i++) {
   var r = real[i];
   int lo = r.minutes() + 2, hi = (int)Math.round(r.minutes() * (rush ? TRAFFIC_RUSH : TRAFFIC_CALM)) + 3;
   out[i] = new DriveRoute(r.via(), r.distanceKm(), lo, Math.max(hi, lo), r.lats(), r.lons(), null, null);
  }
  return new Drive(out[0].km(), out[0].minutesLow(), out[0].minutesHigh(), rush, out, true, null);
 }

 /** TomTom must time the same roads: its length may differ from ours by at most this share (else it is ignored). */
 static final double SAME_ROUTE_TOLERANCE = 0.15;

 /**
  * Asks TomTom for each route's time with traffic and keeps the answers that match the route's length; routes
  * are then ordered fastest first. Precondition: d has real routes. Postcondition: unchanged without TomTom.
  */
 Drive withTraffic(Drive d, LocalDateTime when) {
  if(traffic == null || !traffic.isConfigured()) return d;
  LocalDateTime now = com.foodnotfound.util.TimeUtil.now();
  DriveRoute[] out = new DriveRoute[d.routes().length];
  String kind = null;
  for(int i = 0; i < out.length; i++) {
   DriveRoute r = d.routes()[i];
   var t = traffic.along(r.lats(), r.lons(), when, now);
   if(t != null && Math.abs(t.km() - r.km()) <= Math.max(0.3, r.km() * SAME_ROUTE_TOLERANCE)) {
    out[i] = new DriveRoute(r.via(), r.km(), t.minutes(), t.minutes(), r.lats(), r.lons(), t.minutes(), t.delayMinutes());
    if(kind == null) kind = t.live() ? "live" : "typical";
   } else out[i] = r;
  }
  sortByTime(out);
  if(out[0].trafficMinutes() == null) kind = null; // the headline is an estimate, so say so
  return new Drive(out[0].km(), out[0].minutesLow(), out[0].minutesHigh(), d.rushHour(), out, true, kind);
 }

 /** Insertion sort, fastest first (low end of the range; ties keep their order). */
 static void sortByTime(DriveRoute[] a) {
  for(int i = 1; i < a.length; i++) {
   DriveRoute x = a[i];
   int j = i - 1;
   while(j >= 0 && a[j].minutesLow() > x.minutesLow()) { a[j + 1] = a[j]; j--; }
   a[j + 1] = x;
  }
 }

 static boolean isRushHour(LocalDateTime t) {
  if(t == null) return false;
  DayOfWeek d = t.getDayOfWeek();
  if(d == DayOfWeek.SATURDAY || d == DayOfWeek.SUNDAY) return false;
  int h = t.getHour();
  return (h >= 7 && h < 10) || (h >= 17 && h < 20);
 }

 private static final Pattern TOTAL = Pattern.compile("Estimated total: (\\d{1,3})[–-](\\d{1,3}) min");
 private static final Pattern FARE = Pattern.compile("ESTIMATE (RM\\d+(?:\\.\\d{2})?[–-]RM\\d+(?:\\.\\d{2})?)");

 /** Public transport: the station nearest the restaurant, how a UM bus reaches its line, a time and fare range. */
 Transit transit(String area, String placeName, Point from, Point to, Double roadKm, LocalDateTime when) {
  TransportJourney j;
  try { j = transport.directions(null, area, null, null); } // Member 3's curated steps for known areas
  catch(RuntimeException e) { j = null; }
  String[] steps = j == null || j.getSteps() == null ? new String[0] : j.getSteps();
  String all = String.join(" ", steps) + " " + (j == null || j.getSummary() == null ? "" : j.getSummary());

  int lo = -1, hi = -1;
  Matcher m = TOTAL.matcher(all);
  if(m.find()) { lo = Integer.parseInt(m.group(1)); hi = Integer.parseInt(m.group(2)); }
  else if(roadKm != null) {
   lo = (int)Math.round(roadKm / TRANSIT_KMH_FAST * 60) + 8;
   hi = (int)Math.round(roadKm / TRANSIT_KMH_SLOW * 60) + 15;
  }
  Matcher f = FARE.matcher(all);
  String fare = f.find() ? f.group(1) : null;

  GtfsService.Stop st = gtfs == null || !gtfs.isLoaded() || to == null ? null : bestStation(to);
  if(st == null) {
   if(lo < 0) return steps.length == 0 ? null : new Transit(new Leg[0], null, null, null, null, null, null, 0, 0, fare, steps, "Member 3 route guidance", new Path[0], null);
   // no station within a walk: no step strip (never invent "UM bus, then walk"); the bus routes come from JourneyPlanner
   return new Transit(new Leg[0], null, null, null, null, null, null, lo, Math.max(hi, lo), fare, steps, "Member 3 route guidance", new Path[0], null);
  }
  String[] line = lineFor(st.line);
  String station = titleCase(st.name.split(" - ")[0]); // "BANGSAR - BANK RAKYAT": drop the sponsor
  int walkM = roundTo50(st.distanceKm * 1000 * WALK_FACTOR);
  int walkMin = (int)Math.max(1, Math.round(walkM / 1000.0 / WALK_KMH * 60));
  // the map: bus on the roads to the UM station, the real track, then the footpath (each only when known)
  Path[] paths = new Path[3]; int pc = 0;
  com.foodnotfound.api.RoadRouteService.Route foot = roads == null ? null : roads.walk(st.lat, st.lon, to.lat(), to.lon());
  if(foot != null) {
   walkM = roundTo50(foot.distanceKm() * 1000);
   walkMin = foot.minutes();
  }
  GtfsService.Stop access = line[3] == null ? null : gtfs.railStopNamed(line[0], line[4]);
  if(access != null && roads != null && from != null) {
   var bus = roads.drive(from.lat(), from.lon(), access.lat, access.lon);
   if(bus.length > 0) paths[pc++] = new Path("bus", "#256A3E", bus[0].lats(), bus[0].lons());
  }
  if(access != null) {
   double[][] track = gtfs.railShapeBetween(line[0], access.lat, access.lon, st.lat, st.lon);
   if(track != null) paths[pc++] = new Path("rail", line[2], track[0], track[1]);
  }
  if(foot != null) paths[pc++] = new Path("walk", null, foot.lats(), foot.lons());
  Path[] kept = new Path[pc];
  for(int i = 0; i < pc; i++) kept[i] = paths[i];
  Leg[] legs;
  if(line[3] != null) legs = new Leg[]{
   new Leg("bus", "UM bus", "to " + line[3], null),
   new Leg("rail", line[1], "to " + station, line[2]),
   new Leg("walk", walkM + " m", walkMin + " min walk", null)};
  else legs = new Leg[]{
   new Leg("bus", "UM bus", "to LRT Universiti", null),
   new Leg("rail", "Kelana Jaya Line", "to an interchange", "#D50032"),
   new Leg("change", "Change", "trains", null),
   new Leg("rail", line[1], "to " + station, line[2]),
   new Leg("walk", walkM + " m", walkMin + " min walk", null)};
  if(lo < 0) { lo = 20 + walkMin; hi = 40 + walkMin; }
  Train train = train(line, access, st, station, when);
  return new Transit(legs, station, line[1], line[2], st.lat, st.lon, walkM, lo, Math.max(hi, lo), fare, steps,
   "GTFS: Prasarana via data.gov.my (CC BY 4.0)", kept, train);
 }

 /**
  * The timetable for the train leg. Direct line: from the UM station to the restaurant's station, and the last
  * train back. After a change of trains we only know the Kelana Jaya Line from LRT Universiti (how often, first,
  * last). Postcondition: null without a timetable, or when the stations are not on one timetabled trip.
  */
 Train train(String[] line, GtfsService.Stop access, GtfsService.Stop st, String station, LocalDateTime when) {
  RailTimetable timetable = this.timetable; // one copy for the whole answer, even if a newer one is swapped in
  if(timetable == null || !timetable.isLoaded() || when == null) return null;
  if(access != null) {
   RailTimetable.Ride go = timetable.ride(access.id, st.id, when);
   if(go == null) return null;
   RailTimetable.Ride back = timetable.ride(st.id, access.id, when);
   return new Train(line[1], towards(go.headsign()), line[3], station, go.dayType(), go.running(), go.everyMin(),
    go.rideMin(), go.stops(), go.firstTrain(), go.lastTrain(), back == null ? null : back.lastTrain());
  }
  GtfsService.Stop universiti = gtfs.railStopNamed("KJ", "UNIVERSITI");
  if(universiti == null) return null;
  RailTimetable.Ride kj = timetable.ride(universiti.id, null, when);
  return kj == null ? null : new Train("Kelana Jaya Line", null, "LRT Universiti", null, kj.dayType(), kj.running(),
   kj.everyMin(), null, null, kj.firstTrain(), kj.lastTrain(), null);
 }

 /** "From Putra Heights to Gombak" → "Gombak". */
 static String towards(String headsign) {
  if(headsign == null) return null;
  int i = headsign.lastIndexOf(" to ");
  return i < 0 ? headsign : headsign.substring(i + 4).trim();
 }

 /**
  * The station to aim for: the nearest one, unless a station on a line a UM bus reaches (no change of trains)
  * is at most DIRECT_BONUS_KM farther. KL Sentral is on both the Monorail and the Kelana Jaya Line.
  */
 GtfsService.Stop bestStation(Point to) {
  GtfsService.Stop nearest = gtfs.nearestRailStop(to.lat(), to.lon(), STATION_WALK_KM);
  if(nearest == null || lineFor(nearest.line)[3] != null) return nearest;
  GtfsService.Stop direct = null;
  for(String[] l : LINES) {
   if(l[3] == null) continue;
   GtfsService.Stop s = gtfs.nearestRailStopOnLine(to.lat(), to.lon(), STATION_WALK_KM, l[0]);
   if(s != null && (direct == null || s.distanceKm < direct.distanceKm)) direct = s;
  }
  return direct != null && direct.distanceKm <= nearest.distanceKm + DIRECT_BONUS_KM ? direct : nearest;
 }
 /** How much farther a no-change station may be than the nearest one. */
 static final double DIRECT_BONUS_KM = 0.4;

 /** The LINES row for a GTFS route_id; unknown ids get a neutral row. */
 static String[] lineFor(String routeId) {
  for(String[] l : LINES) if(l[0].equalsIgnoreCase(routeId == null ? "" : routeId.trim())) return l;
  return new String[]{routeId, "Rail", "#6B6B6B", null, null};
 }

 /**
  * The verified transport facts, one per line. The AI may only use these (TransportGate rejects anything else);
  * the Java summary is built from the same facts.
  */
 static String[] facts(String place, String area, String clusterId, Transit t, Drive d, Grab g, Cycle c, LocalDateTime when) {
  String[] out = new String[12]; int n = 0;
  if(clusterId != null) out[n++] = "Carpool drop-off: rides to any place within about a 300 m walk of " + place + " share one drop-off.";
  if(t != null && t.stationName() != null) {
   StringBuilder sb = new StringBuilder("Public transport (suggested route, not live): ");
   for(int i = 0; i < t.legs().length; i++) {
    Leg l = t.legs()[i];
    if(i > 0) sb.append(", then ");
    sb.append(l.kind().equals("walk") ? "walk about " + l.label() + " (" + l.detail() + ")" : l.label() + " " + l.detail());
   }
   sb.append(". Station nearest ").append(place).append(": ").append(t.stationName()).append(" (").append(t.lineName()).append(").");
   out[n++] = sb.toString();
  }
  if(t != null && t.minutesHigh() > 0) out[n++] = "Public transport time: about " + t.minutesLow() + "–" + t.minutesHigh()
   + " min door to door (estimate, not a live time)." + (t.fare() == null ? "" : " Fare ESTIMATE " + t.fare() + ".");
  if(t != null && t.train() != null) out[n++] = trainFact(t.train());
  if(t != null && t.train() != null && t.train().lastBack() != null)
   out[n++] = "Last train back from " + t.train().toStation() + " towards " + t.train().fromStation() + ": about "
    + t.train().lastBack() + " (" + t.train().dayType() + " timetable).";
  String via = d != null && d.routes().length > 0 && d.routes()[0].via() != null ? ", via " + d.routes()[0].via() : "";
  if(d != null && d.traffic() != null) out[n++] = "Driving: about " + fmt(d.roadKm()) + " km, about " + d.minutesLow() + " min "
   + ("live".equals(d.traffic()) ? "with traffic right now" : "with the traffic TomTom predicts for then")
   + (d.routes()[0].delayMinutes() != null && d.routes()[0].delayMinutes() > 0 ? ", " + d.routes()[0].delayMinutes() + " min of it traffic delay" : "")
   + " (TomTom)" + via + ", plus parking.";
  else if(d != null) out[n++] = "Driving: about " + fmt(d.roadKm()) + " km, " + d.minutesLow() + "–" + d.minutesHigh() + " min"
   + (d.rushHour() ? " in rush hour" : "") + " (estimate, no live traffic)" + via + ".";
  if(c != null) out[n++] = "Cycling: about " + fmt(c.km()) + " km, about " + c.minutes() + " min (estimate, no stops). Motorbike: the driving roads.";
  if(g != null) out[n++] = "Grab: " + g.alone() + "; " + g.shared() + ".";
  out[n++] = "Live times and tracking: UM Touch for the UM bus, Moovit for the whole trip; Lugo and Google Maps also work. Driving: Waze, then Google Maps.";
  out[n++] = "The student's order of preference for sharing: rides in this app, then SAPU or the Drive2U Telegram group, then Grab alone.";
  String[] kept = new String[n];
  for(int i = 0; i < n; i++) kept[i] = out[i];
  return kept;
 }

 /** Spend at most this long asking for real footpaths (the page must not wait on a slow server). */
 static final long FOOTPATH_BUDGET_MS = 2500;

 /**
  * Replaces the straight-line first and last walks of each option with the real footpath (metres, minutes, line),
  * within FOOTPATH_BUDGET_MS. Precondition: r from JourneyPlanner. Postcondition: same options, walks refined where known.
  */
 JourneyPlanner.Result withFootpaths(JourneyPlanner.Result r) {
  if(r == null || roads == null || r.options().length == 0) return r;
  long until = System.currentTimeMillis() + FOOTPATH_BUDGET_MS;
  JourneyPlanner.Option[] out = new JourneyPlanner.Option[r.options().length];
  int n = 0;
  for(JourneyPlanner.Option o : r.options()) {
   JourneyPlanner.Leg[] legs = o.legs().clone();
   int deltaMin = 0;
   boolean tooFar = false;
   for(int j = 0; j < legs.length; j++) {
    JourneyPlanner.Leg l = legs[j];
    if(!l.mode().equals("WALK") || (j != 0 && j != legs.length - 1) || System.currentTimeMillis() > until) continue;
    var foot = roads.walk(l.fromLat(), l.fromLon(), l.toLat(), l.toLon());
    if(foot == null) continue;
    int metres = (int) Math.round(foot.distanceKm() * 1000);
    double straight = JourneyPlanner.metres(l.fromLat(), l.fromLon(), l.toLat(), l.toLon());
    if(metres > MAX_REAL_WALK_M || metres > Math.max(400, straight * MAX_DETOUR)) { tooFar = true; break; } // e.g. round a highway
    deltaMin += foot.minutes() - (int) Math.round(l.walkMeters() / JourneyPlanner.WALK_M_PER_MIN);
    legs[j] = new JourneyPlanner.Leg("WALK", null, null, null, null, l.fromName(), l.fromLat(), l.fromLon(), l.toName(), l.toLat(), l.toLon(),
     0, foot.minutes(), null, null, 0, 0, JourneyPlanner.roundTo10(metres), null, null, new String[0], foot.lats(), foot.lons(), null, null, null, null);
   }
   if(tooFar) continue; // the real walk is not what we promised: drop the option rather than show it
   int walk = 0; // the total is the sum of the steps as shown
   for(JourneyPlanner.Leg l : legs) if(l.mode().equals("WALK")) walk += l.walkMeters();
   int arrive = o.arriveSeconds() + deltaMin * 60;
   out[n++] = new JourneyPlanner.Option(legs, Math.max(1, o.minutesLow() + deltaMin), o.minutesTypical() + deltaMin,
    o.minutesHigh() + deltaMin, o.changes(), walk, RailTimetable.clock(arrive), o.signature(), arrive, o.fares());
  }
  JourneyPlanner.Option[] kept = java.util.Arrays.copyOf(out, n);
  java.util.Arrays.sort(kept, (a, b) -> Integer.compare(a.minutesTypical(), b.minutesTypical()));
  return new JourneyPlanner.Result(kept, n > 0 ? r.note() : "The walks to and from the stops are longer than they look on a map, "
   + "so no bus or train route is shown. Moovit can plan one.", r.expiredFeeds());
 }
 /** Walking all the way is offered when the real footpath is at most this long (about 30 min). */
 static final int WALK_ALONE_MAX_M = 2500;
 /** With no bus or train at all (e.g. late at night), walking is offered for places up to this far (8 km, about 1 hr 45 min). */
 static final int WALK_FALLBACK_MAX_M = 8000;
 /** A bus or train route next to "walk there" must save this many minutes, or half the walking (taking at most twice as long), to be shown. */
 static final int FASTER_THAN_WALKING_MIN = 5;

 /**
  * When the place is a walk away, adds "Walk there" as an option and drops bus and train routes that are not
  * clearly better: one that is barely faster and still walks almost as far (e.g. walk west to a station, ride
  * one stop east, walk back) only zigzags on the map.
  * When no bus or train fits at all, the walk is offered for places up to WALK_FALLBACK_MAX_M (so the answer is a
  * real footpath, never just "no route").
  * Precondition: r from the planner (may be null). Postcondition: options sorted by typical minutes, the walk
  * first on a tie; r unchanged when there is no footpath or it is too long.
  */
 JourneyPlanner.Result withWalkAlone(JourneyPlanner.Result r, Point from, Point to, String placeName, LocalDateTime departure) {
  if(r == null || roads == null || from == null || to == null || departure == null) return r;
  int limit = r.options().length == 0 ? WALK_FALLBACK_MAX_M : WALK_ALONE_MAX_M;
  if(JourneyPlanner.metres(from.lat(), from.lon(), to.lat(), to.lon()) > limit) return r; // the path is never shorter
  var foot = roads.walk(from.lat(), from.lon(), to.lat(), to.lon());
  if(foot == null) return r;
  int metres = JourneyPlanner.roundTo10((int) Math.round(foot.distanceKm() * 1000));
  if(metres > limit) return r;
  int mins = Math.max(1, foot.minutes());
  JourneyPlanner.Leg walk = new JourneyPlanner.Leg("WALK", null, null, null, null, from.name(), from.lat(), from.lon(), placeName, to.lat(), to.lon(),
   0, mins, null, null, 0, 0, metres, null, null, new String[0], foot.lats(), foot.lons(), null, null, null, null);
  int arrive = departure.getHour() * 3600 + departure.getMinute() * 60 + mins * 60;
  JourneyPlanner.Option walkOnly = new JourneyPlanner.Option(new JourneyPlanner.Leg[]{walk}, mins, mins, mins, 0, metres,
   RailTimetable.clock(arrive), "walk", arrive, null);
  JourneyPlanner.Option[] out = new JourneyPlanner.Option[r.options().length + 1];
  int n = 0;
  out[n++] = walkOnly;
  for(JourneyPlanner.Option o : r.options())
   if(o.minutesTypical() <= mins - FASTER_THAN_WALKING_MIN || (o.walkMeters() * 2 <= metres && o.minutesTypical() <= mins * 2)) out[n++] = o;
  JourneyPlanner.Option[] kept = java.util.Arrays.copyOf(out, n);
  java.util.Arrays.sort(kept, (a, b) -> Integer.compare(a.minutesTypical(), b.minutesTypical())); // stable: the walk wins a tie
  return new JourneyPlanner.Result(kept, r.note(), r.expiredFeeds());
 }

 /** A real walk longer than this, or this many times the straight line, drops the option. */
 static final int MAX_REAL_WALK_M = 1600;
 static final double MAX_DETOUR = 2.5;

 /** Adds the best three bus and train options to the facts the AI may use (timetable, not live). */
 static String[] withRouteFacts(String[] facts, JourneyPlanner.Result r) {
  if(r == null || r.options().length == 0) return facts;
  int n = Math.min(3, r.options().length);
  String[] out = new String[facts.length + n];
  System.arraycopy(facts, 0, out, 0, facts.length);
  for(int i = 0; i < n; i++) out[facts.length + i] = routeFact(i + 1, r.options()[i]);
  return out;
 }

 /** "Bus and train option 1 (Rapid KL timetable, not live): walk 220 m to …; bus 780 (or 750, 751) … About 14 min (12–17)." */
 static String routeFact(int number, JourneyPlanner.Option o) {
  if(o.legs().length == 1 && o.legs()[0].mode().equals("WALK"))
   return "Option " + number + ": walk all the way, about " + o.walkMeters() + " m, about " + o.minutesTypical() + " min on the footpath (free).";
  StringBuilder sb = new StringBuilder("Bus and train option " + number + " (Rapid KL timetable, not live): ");
  for(int i = 0; i < o.legs().length; i++) {
   JourneyPlanner.Leg l = o.legs()[i];
   if(i > 0) sb.append("; then ");
   if(l.mode().equals("WALK")) { sb.append("walk about ").append(l.walkMeters()).append(" m to ").append(l.toName()); continue; }
   sb.append(l.mode().equals("RAIL") ? "" : "bus ").append(l.line());
   if(l.alsoLines().length > 0) sb.append(" (or ").append(String.join(", ", l.alsoLines())).append(")");
   sb.append(" from ").append(l.fromName()).append(" to ").append(l.toName()).append(", ").append(l.stops())
    .append(l.stops() == 1 ? " stop" : " stops").append(", about ").append(l.rideMin()).append(" min on board");
   if(l.everyMin() != null) sb.append(", every ").append(l.everyMin()).append(" min");
  }
  sb.append(". About ").append(o.minutesTypical()).append(" min in total (").append(o.minutesLow()).append("–").append(o.minutesHigh())
   .append(" depending on waits), ").append(o.changes()).append(o.changes() == 1 ? " change" : " changes").append('.');
  String fare = fareWords(o.fares());
  if(fare != null) sb.append(' ').append(fare);
  return sb.toString();
 }

 /** "Fare for the whole trip (official MyRapid fare, checked 2026-12-04): RM 1.80 with Touch 'n Go, …" or null when not every ride has a fare. */
 static String fareWords(FareBook.Fares f) {
  if(f == null || f.total() == null) return null;
  FareBook.Fare t = f.total();
  String[] parts = {
   t.cashlessSen() >= 0 ? FareBook.rm(t.cashlessSen()) + " with a Touch 'n Go card" : null,
   t.cashSen() >= 0 ? FareBook.rm(t.cashSen()) + " in cash" : null,
   t.concessionSen() >= 0 ? FareBook.rm(t.concessionSen()) + " with a MyRapid concession card" : null};
  StringBuilder sb = new StringBuilder("Fare for the whole trip (official MyRapid fare, checked " + t.checkedOn() + "): ");
  boolean first = true;
  for(String p : parts) if(p != null) { sb.append(first ? "" : ", ").append(p); first = false; }
  return sb.append('.').toString();
 }

 /** One line for the AI: how often trains run then, minutes on board, first and last train (timetable, not live). */
 static String trainFact(Train tr) {
  StringBuilder sb = new StringBuilder("Train timetable (" + tr.dayType() + ", Rapid KL, not live): ").append(tr.line());
  if(tr.towards() != null) sb.append(" towards ").append(tr.towards());
  if(tr.running()) sb.append(", a train about every ").append(tr.everyMin()).append(" min at that time");
  else sb.append(", NO train at that time");
  sb.append("; at ").append(tr.fromStation()).append(" the first train is about ").append(tr.firstTrain())
   .append(" and the last about ").append(tr.lastTrain());
  if(tr.rideMin() != null) sb.append("; about ").append(tr.rideMin()).append(" min and ").append(tr.stops())
   .append(tr.stops() == 1 ? " stop" : " stops").append(" to ").append(tr.toStation());
  return sb.append('.').toString();
 }

 /**
  * The plan in plain words, written by Java from the same facts, so the Plan page always has a summary
  * (the AI may be off, out of quota, or have its text discarded by the gates).
  * Order follows the student's preference: a ride in this app first, then public transport, then driving.
  * Written like a friend would say it: no "(estimate)" after every number, one closing line says what is an estimate.
  * One line per way (ride, bus or train, driving), then the estimate line, separated by line breaks (the Plan card shows a row each).
  * Precondition: o is from plan(). Postcondition: 1–5 lines; claims only what o and rides contain.
  */
 public static String summary(TravelOptions o, com.foodnotfound.model.MatchResult[] rides) {
  StringBuilder sb = new StringBuilder();
  int n = rides == null ? 0 : rides.length;
  if(n > 0) {
   com.foodnotfound.model.MatchResult best = rides[0];
   boolean same = "SAME_DROPOFF".equals(best.getMatchType());
   sb.append(n == 1 ? "1 ride is already going" : n + " rides are already going").append(" there around then");
   sb.append(same ? ", one to the same drop-off (about a 300 m walk)" : "");
   if(best.getFareEstimate() != null) sb.append(". Sharing it costs ").append(plain(best.getFareEstimate().label()));
   sb.append(". Join if it suits you.\n");
  } else {
   sb.append("Nobody is riding there around then yet. Start a ride and others can join");
   if(o.grab() != null) sb.append(": ").append(plain(o.grab().shared()));
   sb.append(".\n");
  }
  Transit t = o.transit();
  JourneyPlanner.Option best = o.routes() == null || o.routes().options().length == 0 ? null : o.routes().options()[0];
  boolean walkFirst = best != null && best.legs().length == 1 && best.legs()[0].mode().equals("WALK");
  if(walkFirst) { // close enough to walk: say so, then the best bus or train if one is clearly better in some way
   sb.append("On foot: about ").append(best.walkMeters()).append(" m, about ").append(best.minutesTypical()).append(" min, free");
   int transitWays = o.routes().options().length - 1;
   sb.append(transitWays == 0 ? ". No bus or train is quicker than walking.\n"
    : ". " + (transitWays == 1 ? "1 bus or train way is" : transitWays + " bus or train ways are") + " below.\n");
  } else if(best != null) {
   sb.append("By bus or train: ").append(routeWords(best)).append(", about ").append(best.minutesTypical()).append(" min (")
    .append(best.minutesLow()).append("–").append(best.minutesHigh()).append(" with waiting)");
   if(best.fares() != null && best.fares().total() != null && best.fares().total().cashlessSen() >= 0)
    sb.append(", ").append(FareBook.rm(best.fares().total().cashlessSen())).append(" with Touch 'n Go");
   int others = o.routes().options().length - 1;
   if(others > 0) sb.append(". ").append(others == 1 ? "There's 1 other way" : "There are " + others + " other ways").append(" below");
   sb.append(".\n");
  } else if(t != null && t.stationName() != null)
   sb.append("By bus or train: UM bus, then the ").append(t.lineName()).append(" to ").append(t.stationName())
    .append(" and a ").append(t.walkMeters()).append(" m walk, about ").append(t.minutesLow()).append("–").append(t.minutesHigh())
    .append(" min").append(trainWords(t.train())).append(".\n");
  else if(t != null && t.minutesHigh() > 0)
   sb.append("By bus or train: about ").append(t.minutesLow()).append("–").append(t.minutesHigh()).append(" min.\n");
  if(o.drive() != null && o.drive().traffic() != null)
   sb.append("Driving: about ").append(o.drive().minutesLow()).append(" min ")
    .append("live".equals(o.drive().traffic()) ? "with traffic right now" : "with the usual traffic then")
    .append(", ").append(fmt(o.drive().roadKm())).append(" km, plus parking.\n");
  else if(o.drive() != null)
   sb.append("Driving: about ").append(o.drive().minutesLow()).append("–").append(o.drive().minutesHigh()).append(" min for ")
    .append(fmt(o.drive().roadKm())).append(" km").append(o.drive().rushHour() ? " in rush hour" : "").append(", plus parking.\n");
  if(sb.length() > 0) sb.append("Times and fares are estimates; check Moovit or Waze for live times.");
  return sb.toString().trim();
 }

 /** "≈ RM 3–4 each if 4 share (estimate)" → "about RM 3–4 each if 4 share" (the closing line says it's an estimate). */
 static String plain(String label) {
  if(label == null) return "";
  String t = label.replace(" (estimate)", "").trim();
  return t.startsWith("≈") ? "about " + t.substring(1).trim() : t;
 }

 /** "bus 780, then Kelana Jaya Line" (the vehicles only). */
 static String routeWords(JourneyPlanner.Option o) {
  StringBuilder sb = new StringBuilder();
  for(JourneyPlanner.Leg l : o.legs()) {
   if(l.mode().equals("WALK")) continue;
   if(sb.length() > 0) sb.append(", then ");
   sb.append(l.mode().equals("RAIL") ? "the " : "bus ").append(l.line());
  }
  return sb.toString();
 }

 /** ", trains every 4 min then, last train back about 11:40 pm" or a warning when no train runs. */
 static String trainWords(Train tr) {
  if(tr == null) return "";
  if(!tr.running()) return ". No " + tr.line() + " train at that time (first about " + tr.firstTrain() + ", last about " + tr.lastTrain() + ")";
  return ", trains every " + tr.everyMin() + " min then" + (tr.lastBack() != null ? ", last train back about " + tr.lastBack() : "");
 }

 /** "TAMAN BAHAGIA" → "Taman Bahagia". */
 static String titleCase(String s) {
  if(s == null) return null;
  String[] words = s.trim().toLowerCase(Locale.ROOT).split("\\s+");
  StringBuilder sb = new StringBuilder();
  for(String w : words) {
   if(w.isEmpty()) continue;
   if(sb.length() > 0) sb.append(' ');
   if(isAcronym(w) || w.matches(".*\\d.*")) sb.append(w.toUpperCase(Locale.ROOT)); // KL Sentral, SS15, USJ 7
   else sb.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
  }
  return sb.toString();
 }

 /** Station-name words that stay in capitals. */
 private static final String[] ACRONYMS = {"kl", "klcc", "ttdi", "usj", "ioi", "pj", "um", "ktm", "mrt", "lrt", "brt", "hkl", "pwtc", "upm", "ukm", "trx",
  "ipd", "tnb", "pkns", "ppr", "oug", "uitm", "sk", "smk", "pkt", "jkr", "kpj", "aeon", "tbs"};
 static boolean isAcronym(String w) {
  for(String a : ACRONYMS) if(a.equals(w)) return true;
  return false;
 }

 static int roundTo50(double metres) { return (int)(Math.max(50, Math.round(metres / 50.0) * 50)); }
 static double round1(double v) { return Math.round(v * 10) / 10.0; }
 static String fmt(double v) { return v == Math.floor(v) ? String.valueOf((long)v) : String.format(Locale.ROOT, "%.1f", v); }
}
