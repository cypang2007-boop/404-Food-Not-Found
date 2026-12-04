package com.foodnotfound.api;

import com.foodnotfound.service.FareBook;
import com.foodnotfound.util.JsonText;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * Official Rapid KL fares from MyRapid's own website tools (jp-web.myrapid.com.my, the "Rail Fare Calculator" and
 * journey planner on myrapid.com.my, powered by PULSE). These are the feeds behind MyRapid's public pages, not a
 * published API: no key, no stated terms, and they may change without notice. So every answer is checked, saved
 * with its date by FareWorker, and asked for rarely (one request every few seconds at most).
 *
 * Only station and bus stop positions are sent, never a student's location. "fares.online=false" (tests) turns
 * every call off.
 */
@Service
public class MyRapidFares {
 public static final String SOURCE_RAIL = "MyRapid fare calculator", SOURCE_BUS = "MyRapid journey planner";
 private static final String BASE = "https://jp-web.myrapid.com.my/endpoint/geoservice/";
 private static final String USER_AGENT = "404FoodNotFound/1.0 (Universiti Malaya student project; occasional fare lookups)";
 /** A bus stop in MyRapid's answer counts as ours only within this distance (when the stop ids differ). */
 static final double SAME_STOP_M = 60;
 private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:00", Locale.ROOT);

 private final boolean online;

 @org.springframework.beans.factory.annotation.Autowired
 public MyRapidFares(@Value("${fares.online:true}") boolean online) { this.online = online; }

 public boolean isOnline() { return online; }

 /**
  * The rail (LRT, MRT, Monorail, BRT) fare between two stations: {cash, cashless, concession} in sen.
  * Precondition: station ids as in rail.zip (e.g. KJ19). Postcondition: null when offline, on any failure, or when
  * MyRapid has no fare for the pair; never throws.
  */
 public int[] rail(String fromStation, String toStation, int timeoutMs) {
  if(!online || fromStation == null || toStation == null) return null;
  return parseRail(get(BASE + "fares?agency=rapidkl&from=" + enc(fromStation) + "&to=" + enc(toStation), timeoutMs));
 }

 /**
  * The fare of one bus ride, read from MyRapid's own plan between the two stops: {cash, cashless, concession}.
  * Precondition: routeId/stop ids from the timetable files, the stops' positions, a departure time.
  * Postcondition: null unless MyRapid's plan rides the same line from the same stop to the same stop; never throws.
  */
 public int[] bus(String routeId, String line, String fromStop, String toStop, double fLat, double fLon, double tLat, double tLon,
                  LocalDateTime when, int timeoutMs) {
  if(!online || routeId == null || when == null) return null;
  String url = BASE + "journeyPlanner?agency=rapidkl" + String.format(Locale.ROOT, "&flat=%.6f&flng=%.6f&tlat=%.6f&tlng=%.6f", fLat, fLon, tLat, tLon)
   + "&departure_datetime=" + enc(when.format(WHEN));
  return parseBus(get(url, timeoutMs), routeId, line, fromStop, toStop, fLat, fLon, tLat, tLon);
 }

 /** {"fares":{"cash":"2.00","cashless":"1.80","consession":"1.00",...}} → {200, 180, 100}; null without a cash or cashless fare. */
 public static int[] parseRail(String json) {
  JsonText.Value root = json == null ? null : JsonText.parseOrNull(json);
  if(root == null) return null;
  return amounts(root.get("fares"));
 }

 /** Finds the ride on the same line between the same stops in MyRapid's routes and returns its fare. */
 public static int[] parseBus(String json, String routeId, String line, String fromStop, String toStop,
                              double fLat, double fLon, double tLat, double tLon) {
  JsonText.Value root = json == null ? null : JsonText.parseOrNull(json);
  if(root == null) return null;
  JsonText.Value routes = root.get("routes");
  for(int r = 0; r < routes.size(); r++) {
   JsonText.Value legs = routes.at(r).get("legs");
   for(int i = 0; i < legs.size(); i++) {
    JsonText.Value leg = legs.at(i);
    if(!"transit".equals(leg.get("type").text(""))) continue;
    JsonText.Value d = leg.get("route_details");
    boolean sameLine = routeId.equals(d.get("route_id").text("")) || (line != null && line.equalsIgnoreCase(d.get("route_short_name").text("")));
    if(!sameLine) continue;
    JsonText.Value steps = leg.get("steps");
    if(steps.size() < 2) continue;
    if(!sameStop(steps.at(0), fromStop, fLat, fLon) || !sameStop(steps.at(steps.size() - 1), toStop, tLat, tLon)) continue;
    int[] fare = amounts(leg.get("alt_fare_price"));
    if(fare != null) return fare;
   }
  }
  return null;
 }

 private static boolean sameStop(JsonText.Value step, String id, double lat, double lon) {
  if(id != null && id.equals(step.get("stop_id").text(""))) return true;
  JsonText.Value c = step.get("geometry").get("coordinates"); // [lon, lat]
  if(c.size() < 2) return false;
  return metres(c.at(1).asDouble(0), c.at(0).asDouble(0), lat, lon) <= SAME_STOP_M;
 }

 /** {cash, cashless, concession} in sen from {"cash":"1.00","cashless":"1.00","consession":"0.50"} (MyRapid's spelling). */
 private static int[] amounts(JsonText.Value f) {
  if(f == null || f.size() == 0) return null;
  int cash = FareBook.sen(f.get("cash").text(null)), cashless = FareBook.sen(f.get("cashless").text(null));
  int concession = FareBook.sen(f.get("consession").text(null));
  if(concession < 0) concession = FareBook.sen(f.get("concession").text(null));
  if(cash < 0 && cashless < 0) return null;
  return new int[]{cash, cashless, concession};
 }

 private static double metres(double aLat, double aLon, double bLat, double bLon) {
  double r = 6371000, dLat = Math.toRadians(bLat - aLat), dLon = Math.toRadians(bLon - aLon);
  double h = Math.sin(dLat / 2) * Math.sin(dLat / 2) + Math.cos(Math.toRadians(aLat)) * Math.cos(Math.toRadians(bLat)) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
  return 2 * r * Math.asin(Math.sqrt(h));
 }

 /** GET with a short timeout; null on any problem. */
 private static String get(String url, int timeoutMs) {
  HttpURLConnection c = null;
  try {
   c = (HttpURLConnection) URI.create(url).toURL().openConnection();
   int t = Math.max(500, timeoutMs);
   c.setConnectTimeout(t); c.setReadTimeout(t);
   c.setRequestProperty("User-Agent", USER_AGENT);
   c.setRequestProperty("Accept", "application/json");
   if(c.getResponseCode() != 200) { System.err.println("MyRapid fares: HTTP " + c.getResponseCode()); return null; }
   try(InputStream in = c.getInputStream()) { return new String(in.readAllBytes(), StandardCharsets.UTF_8); }
  } catch(IOException | RuntimeException e) {
   System.err.println("MyRapid fares unavailable: " + e.getClass().getSimpleName());
   return null;
  } finally { if(c != null) c.disconnect(); }
 }

 private static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }
}
