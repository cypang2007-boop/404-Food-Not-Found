package com.foodnotfound.api;

import com.foodnotfound.util.ProtoReader;
import org.junit.jupiter.api.Test;

import java.io.InputStream;

import static org.junit.jupiter.api.Assertions.*;

/** The hand-written GTFS Realtime reader on a real download, weather wording, and walking directions. */
class LiveFeedsTest {

 @Test void aRealFeederDownloadIsDecoded() throws Exception {
  byte[] body;
  try (InputStream in = getClass().getResourceAsStream("/gtfsr/feeder-2026-12-08.pb")) { body = in.readAllBytes(); }
  GtfsRealtimeFeed.Vehicle[] out = new GtfsRealtimeFeed.Vehicle[500];
  int n = GtfsRealtimeFeed.decode(body, "rapid-bus-mrtfeeder", out, 0);
  assertTrue(n > 10, "the 8 Dec sample had dozens of feeder buses, got " + n);
  for (int i = 0; i < n; i++) {
   GtfsRealtimeFeed.Vehicle v = out[i];
   assertTrue(v.lat() > 2.5 && v.lat() < 3.6 && v.lon() > 101.2 && v.lon() < 102, "in the Klang Valley: " + v);
   assertNotNull(v.tripId());
   assertTrue(v.timestamp() > 1_700_000_000L, "GPS time in epoch seconds");
   assertEquals("rapid-bus-mrtfeeder", v.category());
  }
 }

 @Test void brokenDataNeverCrashesTheDecoder() {
  GtfsRealtimeFeed.Vehicle[] out = new GtfsRealtimeFeed.Vehicle[10];
  assertEquals(0, GtfsRealtimeFeed.decode(new byte[0], "x", out, 0));
  assertEquals(0, GtfsRealtimeFeed.decode(new byte[]{(byte) 0x0a, (byte) 0xff, 0x01}, "x", out, 0), "a length past the end");
  assertEquals(0, GtfsRealtimeFeed.decode(null, "x", out, 0));
 }

 @Test void protoReaderReadsVarintsAndText() {
  // field 1 varint 150; field 2 text "hi"
  ProtoReader r = new ProtoReader(new byte[]{0x08, (byte) 0x96, 0x01, 0x12, 0x02, 'h', 'i'});
  assertTrue(r.next()); assertEquals(1, r.field()); assertEquals(150, r.asLong());
  assertTrue(r.next()); assertEquals(2, r.field()); assertEquals("hi", r.asText());
  assertFalse(r.next());
 }

 @Test void weatherIsTranslatedAndRainIsNoticed() {
  assertEquals("Thunderstorms in some places", WeatherService.english("Ribut petir di beberapa tempat"));
  assertEquals("No rain", WeatherService.english("Tiada hujan"));
  assertEquals("Angin kencang luar biasa", WeatherService.english("Angin kencang luar biasa"), "unknown phrases are kept, not guessed");
  assertTrue(WeatherService.isWet("Ribut petir di beberapa tempat"));
  assertTrue(WeatherService.isWet("Hujan di satu dua tempat"));
  assertFalse(WeatherService.isWet("Tiada hujan"), "\"no rain\" is not wet");
  assertFalse(WeatherService.isWet("Cerah"));
 }

 @Test void walkingStepsReadLikeDirections() {
  assertEquals("Turn left onto Jalan Universiti", WalkDirections.sentence("turn", "left", "Jalan Universiti"));
  assertEquals("Start walking along Lingkungan Budi", WalkDirections.sentence("depart", "", "Lingkungan Budi"));
  assertEquals("Arrive at the stop", WalkDirections.sentence("arrive", "", ""));
  assertEquals("At the roundabout, go slightly right", WalkDirections.sentence("roundabout", "slight right", ""));
  assertNull(WalkDirections.sentence("notification", "", ""), "steps with nothing to say are skipped");

  String json = "{\"code\":\"Ok\",\"routes\":[{\"distance\":412.4,\"legs\":[{\"steps\":["
   + "{\"distance\":200,\"name\":\"Jalan Universiti\",\"maneuver\":{\"type\":\"depart\"}},"
   + "{\"distance\":212,\"name\":\"\",\"maneuver\":{\"type\":\"turn\",\"modifier\":\"right\",\"location\":[101.651,3.121]}},"
   + "{\"distance\":0,\"name\":\"\",\"maneuver\":{\"type\":\"arrive\"}}]}],"
   + "\"geometry\":{\"coordinates\":[[101.65,3.12],[101.651,3.121],[101.652,3.122]]}}]}";
  WalkDirections.Walk w = WalkDirections.parse(json);
  assertNotNull(w);
  assertEquals(412, w.metres());
  assertEquals(5, w.minutes(), "412 m at 75 m a minute");
  assertEquals(3, w.steps().length);
  assertEquals("Turn right", w.steps()[1].text());
  assertEquals("right", w.steps()[1].turn()); // for the arrow in the trip's turn card
  assertEquals(3.121, w.steps()[1].lat(), 1e-9);
  assertEquals("depart", w.steps()[0].turn());
  assertEquals(3, w.lats().length);
  assertEquals(3.122, w.lats()[2], 1e-9);
  // by car: OSRM's own time; by bicycle: 15 km/h; and the first step "starts" instead of "walks"
  String car = json.replace("\"distance\":412.4,", "\"distance\":412.4,\"duration\":120,");
  assertEquals(2, WalkDirections.parse(car, WalkDirections.CAR).minutes());
  assertEquals(2, WalkDirections.parse(json, WalkDirections.BIKE).minutes(), "412 m at 250 m a minute");
  assertEquals("Start along Jalan Universiti", WalkDirections.parse(json, WalkDirections.CAR).steps()[0].text());
  assertNull(WalkDirections.parse("{\"code\":\"NoRoute\"}"));
  assertNull(WalkDirections.parse("not json"));
 }
}
