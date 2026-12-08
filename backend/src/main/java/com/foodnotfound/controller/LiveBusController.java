package com.foodnotfound.controller;

import com.foodnotfound.api.WalkDirections;
import com.foodnotfound.api.WeatherService;
import com.foodnotfound.model.ReferencePoint;
import com.foodnotfound.service.AuthManager;
import com.foodnotfound.service.BusReports;
import com.foodnotfound.service.LiveBusService;
import com.foodnotfound.service.ReferencePointService;
import com.foodnotfound.service.TransitNetwork;
import com.foodnotfound.service.TransitTools;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Paths;

/**
 * The Live bus screen: nearby stops, arrivals, lines with their map and timetable, live buses, a bus's trip
 * stop by stop, walking directions to a stop, weather and students' bus reports.
 * Read endpoints are open to guests; reporting and voting need sign-in.
 * Privacy: a location sent here (only after the student allowed it, rounded to ~10 m by the page) is used for
 * that one answer and never logged or saved.
 */
@RestController
@RequestMapping("/api/bus")
public class LiveBusController {
 private final TransitTools tools;
 private final LiveBusService live;
 private final TransitNetwork net;
 private final BusReports reports;
 private final AuthManager auth;
 private WalkDirections walks;
 private final String dataDir;
 private Place[] startPoints;

 public LiveBusController(TransitTools tools, LiveBusService live, TransitNetwork net, BusReports reports, AuthManager auth,
                          @Value("${app.data-dir:../data}") String dataDir) {
  this.tools = tools; this.live = live; this.net = net; this.reports = reports; this.auth = auth; this.dataDir = dataDir;
 }
 @Autowired(required = false) public void setWalks(WalkDirections w) { this.walks = w; }

 public record Place(String id, String name, double lat, double lon) {}
 public record Overview(LiveBusService.FeedStatus feed, WeatherService.Weather weather, Place[] startPoints, boolean timetable, String timetableProblem) {}
 public record ReportBody(String type, String routeKey, String routeName, String stopKey, String stopName, String vehicleId, String value, String note) {}
 public record VoteBody(Integer vote) {}

 private String viewer(String authorization) { return auth.optionalUser(authorization); }
 private static void checkPoint(double lat, double lon) {
  if (!(lat > 1 && lat < 7.5 && lon > 99 && lon < 120)) throw new com.foodnotfound.service.TransitException("That point is not in Malaysia");
 }

 /** Feed status, weather and the campus start points (UM gates and colleges) for "near". */
 @GetMapping("/overview")
 public Overview overview() {
  boolean ok = tools.ready();
  return new Overview(tools.feedStatus(), tools.weather(), startPoints(), ok, net.problem());
 }

 /** Member 2's seven UM gates and colleges (reference_points.txt, read-only), loaded once. Empty if unreadable. */
 private synchronized Place[] startPoints() {
  if (startPoints != null) return startPoints;
  Place[] out = new Place[0];
  try {
   ReferencePointService s = new ReferencePointService();
   s.load(Paths.get(dataDir, "reference_points.txt").toString());
   ReferencePoint[] ps = s.getPoints();
   out = new Place[ps.length];
   for (int i = 0; i < ps.length; i++) out[i] = new Place(ps[i].getOriginId(), ps[i].getName(), ps[i].getLat(), ps[i].getLon());
  } catch (RuntimeException e) {
   out = new Place[0]; // the bus screen still works with "use my location" and search
  }
  startPoints = out;
  return out;
 }

 @GetMapping("/stops/near")
 public TransitTools.Nearby[] near(@RequestParam double lat, @RequestParam double lon,
                                   @RequestParam(defaultValue = "800") int radius, @RequestParam(defaultValue = "12") int limit) {
  checkPoint(lat, lon);
  return tools.nearby(lat, lon, radius, limit);
 }

 @GetMapping("/stops/search")
 public TransitTools.StopInfo[] searchStops(@RequestParam String q, @RequestParam(defaultValue = "10") int limit) { return tools.searchStops(q, limit); }

 @GetMapping("/stops/{key}/arrivals")
 public TransitTools.StopArrivals arrivals(@PathVariable String key, @RequestParam(defaultValue = "12") int limit,
                                           @RequestHeader(value = "Authorization", required = false) String authorization) {
  TransitTools.StopArrivals a = tools.arrivals(key, limit, viewer(authorization));
  if (a == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown stop");
  return a;
 }

 @GetMapping("/routes/search")
 public TransitTools.RouteInfo[] searchRoutes(@RequestParam String q, @RequestParam(defaultValue = "12") int limit) { return tools.searchRoutes(q, limit); }

 @GetMapping("/routes/{key}")
 public TransitTools.RouteDetail route(@PathVariable String key, @RequestHeader(value = "Authorization", required = false) String authorization) {
  TransitTools.RouteDetail d = tools.route(key, viewer(authorization));
  if (d == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown line");
  return d;
 }

 /** One bus step of a planned route: the next buses of that line from one stop that go on to the other. */
 @GetMapping("/step")
 public TransitTools.StepLive step(@RequestParam String route, @RequestParam String from, @RequestParam String to,
                                   @RequestHeader(value = "Authorization", required = false) String authorization) {
  TransitTools.StepLive s = tools.step(route, from, to, viewer(authorization));
  if (s == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown line or stop");
  return s;
 }

 /** Live buses on a line (or every bus with no line). */
 @GetMapping("/live")
 public LiveBusService.LiveBus[] buses(@RequestParam(required = false) String route) {
  int r = route == null || route.isBlank() ? -1 : net.routeByName(route);
  if (route != null && !route.isBlank() && r < 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown line");
  return live.buses(r, -1);
 }

 /**
  * Every live bus in a map area (the trip and Plan maps show them all, like Moovit). The area is widened to a
  * 0.01° grid (~1 km) so it never tells where exactly someone is; it is used for this answer only, never saved.
  * Precondition: an area in Malaysia, at most 0.3° on a side. Postcondition: up to 200 buses.
  */
 @GetMapping("/live/area")
 public LiveBusService.LiveBus[] busesInArea(@RequestParam double south, @RequestParam double west,
                                             @RequestParam double north, @RequestParam double east) {
  double s = Math.floor(south * 100) / 100, w = Math.floor(west * 100) / 100, n = Math.ceil(north * 100) / 100, e = Math.ceil(east * 100) / 100;
  checkPoint(s, w); checkPoint(n, e);
  if (n <= s || e <= w || n - s > 0.3 || e - w > 0.3) throw new com.foodnotfound.service.TransitException("Zoom in to see live buses");
  return live.busesIn(s, w, n, e, 200);
 }

 /** One bus and its trip, stop by stop (for live journey mode and shared journeys). */
 public record BusTrip(LiveBusService.LiveBus bus, LiveBusService.TripStop[] stops) {}
 @GetMapping("/vehicles/{vehicleId}")
 public BusTrip vehicle(@PathVariable String vehicleId) {
  LiveBusService.LiveBus b = live.bus(vehicleId);
  if (b == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "That bus isn't sending its position right now");
  return new BusTrip(b, live.tripOf(vehicleId));
 }

 /**
  * Directions, turn by turn, on foot, by bicycle or by car (mode=foot|bike|car, default foot), from a point to a
  * stop (stop=) or to a point (toLat=, toLon=).
  * The live trip asks for a planned walk's own start and end (a stop, a gate or the restaurant), never the
  * student's position. Precondition: points in Malaysia; a stop or an end point. Postcondition: the walk, or 404/503.
  */
 @GetMapping("/walk")
 public WalkDirections.Walk walk(@RequestParam double fromLat, @RequestParam double fromLon, @RequestParam(required = false) String stop,
                                 @RequestParam(required = false) Double toLat, @RequestParam(required = false) Double toLon,
                                 @RequestParam(defaultValue = "foot") String mode) {
  if (!mode.equals(WalkDirections.FOOT) && !mode.equals(WalkDirections.BIKE) && !mode.equals(WalkDirections.CAR))
   throw new com.foodnotfound.service.TransitException("mode must be foot, bike or car");
  checkPoint(fromLat, fromLon);
  double endLat, endLon;
  if (stop != null && !stop.isBlank()) {
   int s = net.findStop(stop);
   if (s < 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown stop");
   endLat = net.stop(s).lat(); endLon = net.stop(s).lon();
  } else if (toLat != null && toLon != null) {
   checkPoint(toLat, toLon);
   endLat = toLat; endLon = toLon;
  } else throw new com.foodnotfound.service.TransitException("Say where the walk ends: a stop or a point");
  double lat = Math.round(fromLat * 10000) / 10000.0, lon = Math.round(fromLon * 10000) / 10000.0; // ~10 m
  WalkDirections.Walk w = walks == null ? null : walks.route(lat, lon, endLat, endLon, mode);
  if (w == null) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Walking directions are unavailable right now");
  return w;
 }

 // ---------- students' reports ----------
 @PostMapping("/reports")
 @ResponseStatus(HttpStatus.CREATED)
 public BusReports.View report(@RequestBody ReportBody b, @RequestHeader(value = "Authorization", required = false) String authorization) {
  String me = auth.requireUser(authorization);
  if (b == null) throw new com.foodnotfound.service.TransitException("Nothing to report");
  // keys and names come from our timetable, never from the page
  String routeKey = "", routeName = "", stopKey = "", stopName = "";
  if (b.routeKey() != null && !b.routeKey().isBlank()) {
   int r = net.routeByName(b.routeKey());
   if (r < 0) throw new com.foodnotfound.service.TransitException("Unknown line");
   routeKey = net.route(r).key(); routeName = net.route(r).name();
  }
  if (b.stopKey() != null && !b.stopKey().isBlank()) {
   int s = net.findStop(b.stopKey());
   if (s < 0) throw new com.foodnotfound.service.TransitException("Unknown stop");
   stopKey = net.stop(s).key(); stopName = net.stop(s).name();
  }
  return reports.add(me, b.type(), routeKey, routeName, stopKey, stopName, b.vehicleId(), b.value(), b.note());
 }

 @PostMapping("/reports/{id}/vote")
 public BusReports.View vote(@PathVariable String id, @RequestBody VoteBody b, @RequestHeader(value = "Authorization", required = false) String authorization) {
  return reports.vote(auth.requireUser(authorization), id, b == null || b.vote() == null ? 0 : b.vote());
 }
}
