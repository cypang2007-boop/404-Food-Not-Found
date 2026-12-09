package com.foodnotfound.api;

import com.foodnotfound.util.ProtoReader;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.Arrays;

/**
 * Live Rapid KL bus positions from the official GTFS Realtime feed (Prasarana via data.gov.my, CC BY 4.0, no key):
 *   https://api.data.gov.my/gtfs-realtime/vehicle-position/prasarana?category=rapid-bus-kl
 *   https://api.data.gov.my/gtfs-realtime/vehicle-position/prasarana?category=rapid-bus-mrtfeeder
 * Rail has no live feed yet. The feed is binary (Protocol Buffers), read with util.ProtoReader.
 *
 * What the feed gives per bus (checked 8 Dec 2026): trip, route, trip start time and date, latitude, longitude,
 * bearing, speed (m/s), GPS time and vehicle id / number plate. No crowd level and no "next stop".
 *
 * Fair use: the whole app asks each feed at most once every CACHE_MS, whatever the number of students.
 * Nothing about students is ever sent. "livebus.online=false" (tests) turns every download off.
 */
@Service
public class GtfsRealtimeFeed {
 public static final String[] CATEGORIES = {"rapid-bus-kl", "rapid-bus-mrtfeeder"};
 private static final String BASE = "https://api.data.gov.my/gtfs-realtime/vehicle-position/prasarana/?category=";
 static final long CACHE_MS = 25_000;
 private static final int TIMEOUT_MS = 8000, MAX_BYTES = 5_000_000, MAX_VEHICLES = 3000;

 /** One bus, as the feed reports it. timestamp = GPS time in epoch seconds. speed in m/s (0 when not sent). */
 public record Vehicle(String category, String tripId, String routeId, String startTime, String startDate,
                       double lat, double lon, double bearing, double speed, long timestamp, String vehicleId, String plate) {}

 /** A snapshot: the buses, when it was downloaded (epoch ms), and whether that download worked. */
 public record Snapshot(Vehicle[] vehicles, long fetchedAt, boolean ok, String problem) {}

 private final boolean online;
 private Snapshot last = new Snapshot(new Vehicle[0], 0, false, "Not downloaded yet");
 private Snapshot testSnapshot;

 public GtfsRealtimeFeed(@Value("${livebus.online:true}") boolean online) { this.online = online; }

 /** Tests: use these buses instead of the internet. */
 public synchronized void useForTests(Vehicle[] vehicles, long fetchedAtMs) {
  testSnapshot = new Snapshot(vehicles == null ? new Vehicle[0] : vehicles, fetchedAtMs, true, null);
 }

 /**
  * The latest buses of both feeds.
  * Postcondition: never null. A failed download keeps the previous buses (ok=false, problem says why), so the
  * page can show "live data unavailable" instead of an empty map pretending no bus is running.
  */
 public synchronized Snapshot snapshot() {
  if (testSnapshot != null) return testSnapshot;
  long now = System.currentTimeMillis();
  if (!online) return new Snapshot(new Vehicle[0], now, false, "Live bus data is switched off");
  if (now - last.fetchedAt() < CACHE_MS && last.fetchedAt() > 0) return last;
  Vehicle[] all = new Vehicle[MAX_VEHICLES];
  int n = 0;
  String problem = null;
  for (String c : CATEGORIES) {
   byte[] body = download(BASE + c);
   if (body == null) { problem = "Couldn't reach the live feed (" + c + ")"; continue; }
   try { n = decode(body, c, all, n); }
   catch (com.foodnotfound.util.BrokenFeedException e) { problem = "The live feed sent damaged data (" + c + ")"; }
  }
  if (n == 0 && problem != null) { // keep the old buses, marked as old
   last = new Snapshot(last.vehicles(), last.fetchedAt() == 0 ? now : last.fetchedAt(), false, problem);
   return last;
  }
  last = new Snapshot(Arrays.copyOf(all, n), now, problem == null, problem);
  return last;
 }

 /**
  * Reads one FeedMessage into out[] from index n.
  * Precondition: body is a GTFS Realtime FeedMessage. Postcondition: the new count; buses without a position
  * or a trip are skipped. FeedMessage: 1 header, 2 entity. FeedEntity: 1 id, 4 vehicle. VehiclePosition: 1 trip,
  * 2 position, 5 timestamp, 8 vehicle. TripDescriptor: 1 trip_id, 2 start_time, 3 start_date, 5 route_id.
  * Position: 1 latitude, 2 longitude, 3 bearing, 5 speed. VehicleDescriptor: 1 id, 3 license_plate.
  */
 public static int decode(byte[] body, String category, Vehicle[] out, int n) {
  if (body == null) return n;
  ProtoReader feed = new ProtoReader(body);
  try {
   while (feed.next()) {
    if (feed.field() != 2 || feed.wire() != 2) continue;
    ProtoReader entity = feed.asMessage();
    while (entity.next()) {
     if (entity.field() != 4 || entity.wire() != 2 || n >= out.length) continue;
     Vehicle v = vehicle(entity.asMessage(), category);
     if (v != null) out[n++] = v;
    }
   }
  } catch (com.foodnotfound.util.BrokenFeedException broken) {
   // a cut-off or damaged download: keep the buses read before the damage
  }
  return n;
 }

 private static Vehicle vehicle(ProtoReader vp, String category) {
  String trip = null, route = null, start = null, date = null, id = null, plate = null;
  double lat = Double.NaN, lon = Double.NaN, bearing = -1, speed = 0;
  long ts = 0;
  while (vp.next()) {
   switch (vp.field()) {
    case 1 -> { if (vp.wire() == 2) { ProtoReader t = vp.asMessage();
     while (t.next()) { if (t.wire() != 2) continue;
      switch (t.field()) { case 1 -> trip = t.asText(); case 2 -> start = t.asText(); case 3 -> date = t.asText(); case 5 -> route = t.asText(); default -> { } } } } }
    case 2 -> { if (vp.wire() == 2) { ProtoReader p = vp.asMessage();
     while (p.next()) { if (p.wire() != 5 && p.wire() != 1) continue;
      switch (p.field()) { case 1 -> lat = p.asDouble(); case 2 -> lon = p.asDouble(); case 3 -> bearing = p.asDouble(); case 5 -> speed = p.asDouble(); default -> { } } } } }
    case 5 -> { if (vp.wire() == 0) ts = vp.asLong(); }
    case 8 -> { if (vp.wire() == 2) { ProtoReader d = vp.asMessage();
     while (d.next()) { if (d.wire() != 2) continue;
      if (d.field() == 1) id = d.asText(); else if (d.field() == 3) plate = d.asText(); } } }
    default -> { }
   }
  }
  if (trip == null || Double.isNaN(lat) || Double.isNaN(lon) || Math.abs(lat) < 0.5) return null; // 0,0 = no GPS fix
  return new Vehicle(category, trip, route, start, date, lat, lon, bearing, Double.isNaN(speed) ? 0 : speed, ts,
   id == null ? plate : id, plate);
 }

 /** GET with short timeouts and a size cap; null on any problem. */
 static byte[] download(String url) {
  HttpURLConnection c = null;
  try {
   c = (HttpURLConnection) URI.create(url).toURL().openConnection();
   c.setConnectTimeout(TIMEOUT_MS); c.setReadTimeout(TIMEOUT_MS);
   c.setInstanceFollowRedirects(true);
   c.setRequestProperty("User-Agent", "404FoodNotFound-UM-student-project/1.0");
   if (c.getResponseCode() != 200) return null;
   try (InputStream in = c.getInputStream()) {
    byte[] b = in.readNBytes(MAX_BYTES + 1);
    return b.length > MAX_BYTES ? null : b;
   }
  } catch (IOException | RuntimeException e) {
   return null;
  } finally { if (c != null) c.disconnect(); }
 }
}
