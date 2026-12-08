package com.foodnotfound.service;

import com.foodnotfound.api.WeatherService;
import com.foodnotfound.util.TimeUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Locale;

/**
 * The transit questions the app can answer from official data, in ONE place, used by three callers:
 * the Live bus screen (LiveBusController), the MCP server for AI clients (McpController) and the assistant.
 * So every answer about a station, line, arrival, live bus, fare or the weather is the same everywhere.
 *
 * Sources: Prasarana GTFS Static + Realtime via data.gov.my (CC BY 4.0), MyRapid fares saved by Member 3's
 * FareBook (read-only), MET Malaysia weather, students' reports. Nothing is invented: unknown = said so.
 */
@Service
public class TransitTools {
 public record StopInfo(String key, String name, String code, String mode, double lat, double lon, String[] routes, Boolean stepFree) {}
 public record Nearby(StopInfo stop, int metres, int walkMinutes) {}
 public record RouteInfo(String key, String name, String longName, String mode, String color) {}
 public record Direction(int direction, String towards, StopInfo[] stops, double[] pathLat, double[] pathLon, String firstBus, String lastBus,
                         int headwayMin, String[] departures, boolean approximate, int liveBuses) {}
 public record RouteDetail(RouteInfo route, String day, Direction[] directions, LiveBusService.LiveBus[] buses,
                           LiveBusService.Disruption[] disruptions, BusReports.Crowd crowd, double rating, int ratings,
                           BusReports.View[] reports, String note) {}
 public record StopArrivals(StopInfo stop, LiveBusService.Arrival[] arrivals, BusReports.View[] reports, String note) {}
 public record FareAnswer(String from, String to, String cash, String cashless, String concession, String checkedOn, String source, String note) {}

 private final TransitNetwork net;
 private final LiveBusService live;
 private final BusReports reports;
 private WeatherService weather;
 private FareBook fares;

 public TransitTools(TransitNetwork net, LiveBusService live, BusReports reports) { this.net = net; this.live = live; this.reports = reports; }
 @Autowired(required = false) public void setWeather(WeatherService w) { this.weather = w; }
 @Autowired(required = false) public void setFares(FareBook f) { this.fares = f; }

 public boolean ready() { return net.ensureLoaded(); }

 StopInfo info(int s) {
  TransitNetwork.Stop st = net.stop(s);
  int[] rs = net.routesAtStop(s);
  String[] names = new String[rs.length];
  for (int i = 0; i < rs.length; i++) names[i] = net.route(rs[i]).name();
  Arrays.sort(names);
  return new StopInfo(st.key(), st.name(), st.code(), "rail".equals(st.feed()) ? "RAIL" : "BUS", st.lat(), st.lon(), names, st.stepFree());
 }
 RouteInfo info(TransitNetwork.Route r) { return new RouteInfo(r.key(), r.name(), r.longName(), r.mode(), r.color()); }

 /** Stops and stations whose name or code matches q (rail stations first). */
 public StopInfo[] searchStops(String q, int limit) {
  int[] found = net.searchStops(q, clamp(limit, 1, 25));
  StopInfo[] out = new StopInfo[found.length];
  for (int i = 0; i < found.length; i++) out[i] = info(found[i]);
  return out;
 }

 /** Lines whose number or name matches q ("T789", "300", "Kelana Jaya"). */
 public RouteInfo[] searchRoutes(String q, int limit) {
  int[] found = net.searchRoutes(q, clamp(limit, 1, 25));
  RouteInfo[] out = new RouteInfo[found.length];
  for (int i = 0; i < found.length; i++) out[i] = info(net.route(found[i]));
  return out;
 }

 /** Stops within radius metres of a point, nearest first, with a walking estimate (straight line × 1.3 at 4.5 km/h). */
 public Nearby[] nearby(double lat, double lon, int radiusM, int limit) {
  double[][] found = net.stopsNear(lat, lon, clamp(radiusM, 50, 3000), clamp(limit, 1, 30));
  Nearby[] out = new Nearby[found.length];
  for (int i = 0; i < found.length; i++) {
   int m = (int) Math.round(found[i][1]);
   out[i] = new Nearby(info((int) found[i][0]), m, Math.max(1, (int) Math.round(m * 1.3 / 75.0)));
  }
  return out;
 }

 /** Everything about one line today. Precondition: a route key or name. Postcondition: null when unknown. */
 public RouteDetail route(String keyOrName, String viewer) {
  int r = net.routeByName(keyOrName);
  if (r < 0) return null;
  TransitNetwork.Route route = net.route(r);
  LocalDateTime now = TimeUtil.now();
  LocalDate today = now.toLocalDate();
  int nowSec = now.getHour() * 3600 + now.getMinute() * 60;
  int[] typical = net.typicalTrips(r, today);
  LiveBusService.LiveBus[] buses = "RAIL".equals(route.mode()) ? new LiveBusService.LiveBus[0] : live.buses(r, -1);
  Direction[] dirs = new Direction[2];
  int n = 0;
  for (int d = 0; d < 2; d++) {
   int t = typical[d];
   if (t < 0) continue;
   int[] stops = net.tripStops(t);
   StopInfo[] si = new StopInfo[stops.length];
   for (int i = 0; i < stops.length; i++) { TransitNetwork.Stop s = net.stop(stops[i]); si[i] = new StopInfo(s.key(), s.name(), s.code(), "rail".equals(s.feed()) ? "RAIL" : "BUS", s.lat(), s.lon(), new String[0], s.stepFree()); }
   double[][] path = net.tripPath(t);
   int[] deps = net.departures(r, d, today);
   String[] times = new String[deps.length];
   for (int i = 0; i < deps.length; i++) times[i] = TransitNetwork.hhmm(deps[i]);
   boolean approx = false;
   for (int tt : net.routeTrips(r, today)) if (net.isFrequencyTrip(tt)) { approx = true; break; }
   int liveHere = 0;
   for (LiveBusService.LiveBus b : buses) if (b.direction() == d && !"NO_GPS".equals(b.status())) liveHere++;
   dirs[n++] = new Direction(d, net.tripTowards(t), si, path[0], path[1], deps.length == 0 ? null : times[0], deps.length == 0 ? null : times[deps.length - 1],
    net.headwayMinutes(r, d, today, nowSec), times, approx, liveHere);
  }
  double[] rating = reports.rating(route.key());
  String note = "RAIL".equals(route.mode())
   ? "Trains: timetable gaps only. Rapid KL has no live train positions yet."
   : (net.routeTrips(r, today).length == 0 ? "This line has no timetabled trips today (" + TransitNetwork.dayLabel(today) + ")." : null);
  return new RouteDetail(info(route), TransitNetwork.dayLabel(today), Arrays.copyOf(dirs, n), buses, live.disruptions(r),
   reports.crowd(route.key()), rating[0], (int) rating[1], reports.recent(route.key(), null, 6, 10, viewer), note);
 }

 /** The next buses or trains at a stop, live first where we have them. Postcondition: null when the stop is unknown. */
 public StopArrivals arrivals(String stopKey, int limit, String viewer) {
  int s = net.findStop(stopKey);
  if (s < 0) return null;
  StopInfo si = info(s);
  String note = "RAIL".equals(si.mode()) ? "Train times come from the timetable (about every few minutes); Rapid KL has no live train feed yet." : null;
  return new StopArrivals(si, live.arrivals(s, clamp(limit, 1, 30)), reports.recent(null, stopKey, 24, 10, viewer), note);
 }

 /** Live view of one bus step of a planned route: the next buses going from → to, those buses on the map, problems. */
 public record StepLive(StopInfo from, StopInfo to, LiveBusService.Arrival[] arrivals, LiveBusService.LiveBus[] buses,
                        LiveBusService.Disruption[] disruptions, BusReports.Crowd crowd, BusReports.View[] reports, boolean feedOk,
                        StopInfo[] stops) {}

 /**
  * The next buses of one line from one stop to another (Plan's "Public transport" step).
  * Precondition: keys as "feed:id". Postcondition: null when the line or a stop is unknown.
  */
 public StepLive step(String routeKey, String fromKey, String toKey, String viewer) {
  int r = net.findRoute(routeKey), a = net.findStop(fromKey), b = net.findStop(toKey);
  if (r < 0 || a < 0 || b < 0) return null;
  boolean rail = "rail".equals(net.route(r).feed());
  LiveBusService.Arrival[] arr = live.arrivals(a, r, b, 4);
  LiveBusService.LiveBus[] buses = rail ? new LiveBusService.LiveBus[0] : live.busesGoing(r, a, b); // trains have no live feed
  String key = net.route(r).key();
  return new StepLive(info(a), info(b), arr, buses, rail ? new LiveBusService.Disruption[0] : live.disruptions(r), reports.crowd(key),
   reports.recent(key, null, 6, 5, viewer), live.refresh().ok(), stopsBetween(r, a, b));
 }

 /** The stops a ride passes, from where you get on to where you get off (from a trip of the line that runs that way). */
 StopInfo[] stopsBetween(int route, int from, int to) {
  int[] trips = net.routeTrips(route, TimeUtil.now().toLocalDate());
  if (trips.length == 0) trips = net.routeTrips(route, null);
  for (int t : trips) {
   int[] stops = net.tripStops(t);
   int i = -1;
   for (int k = 0; k < stops.length; k++) {
    if (i < 0 && stops[k] == from) i = k;
    else if (i >= 0 && stops[k] == to) {
     StopInfo[] out = new StopInfo[k - i + 1];
     for (int j = i; j <= k; j++) out[j - i] = info(stops[j]);
     return out;
    }
   }
  }
  return new StopInfo[]{info(from), info(to)};
 }

 /**
  * The saved MyRapid train fare between two stations (Member 3's FareBook; read-only).
  * Stations may be given by code ("KJ19") or by name ("Universiti"). Postcondition: never null; note says why when unknown.
  */
 public FareAnswer fare(String from, String to) {
  String a = railCode(from), b = railCode(to);
  if (a == null || b == null) return new FareAnswer(from, to, null, null, null, null, null, "I couldn't find " + (a == null ? from : to) + " as a Rapid KL train station.");
  FareBook.Fare f = fares == null ? null : fares.rail(a, b);
  if (f == null) f = fares == null ? null : fares.rail(b, a);
  String names = stationName(a) + " → " + stationName(b);
  if (f == null) return new FareAnswer(stationName(a), stationName(b), null, null, null, null, null,
   "No saved fare for " + names + " yet. Check MyRapid's fare calculator (myrapid.com.my).");
  return new FareAnswer(stationName(a), stationName(b), FareBook.rm(f.cashSen()), FareBook.rm(f.cashlessSen()), FareBook.rm(f.concessionSen()), f.checkedOn(), f.source(),
   "Fares from MyRapid, checked " + f.checkedOn() + ". Concession = students with a MyRapid concession card.");
 }
 private String railCode(String q) {
  if (q == null || q.isBlank()) return null;
  String t = q.trim();
  if (net.findStop("rail:" + t.toUpperCase(Locale.ROOT)) >= 0) return t.toUpperCase(Locale.ROOT);
  int[] found = net.searchStops(t, 5);
  for (int i : found) { TransitNetwork.Stop s = net.stop(i); if ("rail".equals(s.feed())) return s.id(); }
  return null;
 }
 private String stationName(String code) { int s = net.findStop("rail:" + code); return s < 0 ? code : net.stop(s).name() + " (" + code + ")"; }

 public WeatherService.Weather weather() { return weather == null ? null : weather.today(); }

 public LiveBusService.FeedStatus feedStatus() { return live.refresh(); }

 private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }

 // ======================================================= plain-text answers (MCP and the assistant)
 public String text(StopInfo[] stops) {
  if (stops.length == 0) return "No Rapid KL stop or station matches that name.";
  StringBuilder b = new StringBuilder();
  for (StopInfo s : stops) b.append("- ").append(s.name()).append(" [").append(s.key()).append("] ").append(s.mode())
   .append(s.routes().length > 0 ? " · lines " + String.join(", ", s.routes()) : "").append(Boolean.TRUE.equals(s.stepFree()) ? " · step-free (OKU)" : "").append("\n");
  return b.toString().trim();
 }
 public String text(RouteInfo[] routes) {
  if (routes.length == 0) return "No Rapid KL line matches that.";
  StringBuilder b = new StringBuilder();
  for (RouteInfo r : routes) b.append("- ").append(r.name()).append(" [").append(r.key()).append("] ").append(r.mode()).append(r.longName().isBlank() ? "" : " · " + r.longName()).append("\n");
  return b.toString().trim();
 }
 public String text(Nearby[] near) {
  if (near.length == 0) return "No Rapid KL stop within that distance.";
  StringBuilder b = new StringBuilder();
  for (Nearby n : near) b.append("- ").append(n.stop().name()).append(" [").append(n.stop().key()).append("] ").append(n.metres()).append(" m, about ")
   .append(n.walkMinutes()).append(" min walk").append(n.stop().routes().length > 0 ? " · lines " + String.join(", ", n.stop().routes()) : "").append("\n");
  return b.toString().trim();
 }
 public String text(RouteDetail d) {
  if (d == null) return "I don't know that line. Try the number as printed on the bus, e.g. T789.";
  StringBuilder b = new StringBuilder(d.route().name()).append(d.route().longName().isBlank() ? "" : " (" + d.route().longName() + ")").append(", ").append(d.day()).append(":\n");
  for (Direction x : d.directions()) {
   b.append("- Towards ").append(x.towards()).append(": ").append(x.stops().length).append(" stops");
   if (x.firstBus() != null) b.append(", first ").append(x.firstBus()).append(", last ").append(x.lastBus());
   if (x.headwayMin() > 0) b.append(", about every ").append(x.headwayMin()).append(" min now");
   if (!"RAIL".equals(d.route().mode())) b.append(", ").append(x.liveBuses()).append(" live bus").append(x.liveBuses() == 1 ? "" : "es");
   b.append("\n");
  }
  for (LiveBusService.Disruption x : d.disruptions()) b.append("! ").append(x.text()).append("\n");
  if (d.crowd() != null && d.crowd().level() != null) b.append("Crowding (students' reports, last 45 min): ").append(d.crowd().level().toLowerCase(Locale.ROOT)).append("\n");
  if (d.note() != null) b.append(d.note()).append("\n");
  return b.toString().trim();
 }
 public String text(StopArrivals a) {
  if (a == null) return "I don't know that stop. Search for it by name first.";
  StringBuilder b = new StringBuilder("Next at ").append(a.stop().name()).append(":\n");
  if (a.arrivals().length == 0) b.append("- Nothing in the next 3 hours.\n");
  for (LiveBusService.Arrival x : a.arrivals()) {
   b.append("- ").append(x.routeName()).append(" to ").append(x.towards()).append(": ").append(x.minutes() == 0 ? "due now" : "in " + x.minutes() + " min").append(" (").append(x.at()).append(")");
   b.append(x.live() ? " · live" + (x.stopsAway() != null ? ", " + x.stopsAway() + (x.stopsAway() == 1 ? " stop away" : " stops away") : "") : x.approximate() ? " · timetable, approximate" : " · timetable").append("\n");
  }
  if (a.note() != null) b.append(a.note()).append("\n");
  return b.toString().trim();
 }
 public String text(LiveBusService.LiveBus[] buses) {
  if (buses.length == 0) return "No live bus on that line right now (or its GPS is off).";
  StringBuilder b = new StringBuilder();
  for (LiveBusService.LiveBus x : buses) b.append("- ").append(x.routeName()).append(" ").append(x.vehicleId()).append(x.towards().isBlank() ? "" : " to " + x.towards())
   .append(": ").append(x.statusText()).append(x.nextStopName() == null ? "" : ", next stop " + x.nextStopName()).append("\n");
  return b.toString().trim();
 }
 public String text(FareAnswer f) {
  if (f.cash() == null && f.cashless() == null) return f.note();
  return f.from() + " → " + f.to() + ": " + (f.cashless() != null ? "cashless " + f.cashless() : "") + (f.cash() != null ? ", cash " + f.cash() : "")
   + (f.concession() != null ? ", concession " + f.concession() : "") + ". " + f.note();
 }
 public String text(WeatherService.Weather w) {
  if (w == null) return "No weather forecast right now (MET Malaysia couldn't be reached).";
  return "Kuala Lumpur, " + w.period() + ": " + w.now() + ". Today: " + w.summary() + (w.minC() != null ? ", " + w.minC() + "–" + w.maxC() + "°C" : "") + "."
   + (w.warnings().length > 0 ? " Warnings: " + String.join("; ", w.warnings()) + "." : "") + (w.advice() != null ? " " + w.advice() : "") + " (" + w.source() + ")";
 }
}
