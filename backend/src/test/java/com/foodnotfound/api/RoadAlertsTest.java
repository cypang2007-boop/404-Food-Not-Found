package com.foodnotfound.api;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Road warnings: OpenStreetMap cameras and bumps, TomTom incidents, and broken answers. */
class RoadAlertsTest {

 @Test void camerasAndBumpsFromOpenStreetMap() {
  String json = "{\"elements\":["
   + "{\"type\":\"node\",\"lat\":3.11,\"lon\":101.65,\"tags\":{\"highway\":\"speed_camera\",\"maxspeed\":\"60\"}},"
   + "{\"type\":\"node\",\"lat\":3.12,\"lon\":101.66,\"tags\":{\"traffic_calming\":\"hump\"}},"
   + "{\"type\":\"node\",\"lat\":3.13,\"lon\":101.67,\"tags\":{\"traffic_calming\":\"island\"}},"
   + "{\"type\":\"node\",\"tags\":{\"traffic_calming\":\"bump\"}}]}";
  RoadAlerts.Alert[] a = RoadAlerts.parseOverpass(json);
  assertEquals(2, a.length, "an island is not something to slow for; a node with no position is skipped");
  assertEquals("CAMERA", a[0].kind());
  assertEquals("Speed camera · 60 km/h", a[0].text());
  assertEquals("BUMP", a[1].kind());
  assertEquals("Speed hump", a[1].text());
  assertNull(RoadAlerts.parseOverpass("not json"), "a broken answer is not kept");
  assertTrue(RoadAlerts.overpassQuery(3.1, 101.6, 3.2, 101.7).contains("speed_camera"));
 }

 @Test void incidentsFromTomTom() {
  String json = "{\"incidents\":["
   + "{\"type\":\"Feature\",\"geometry\":{\"type\":\"LineString\",\"coordinates\":[[101.62,3.11],[101.63,3.12]]},"
   + "\"properties\":{\"iconCategory\":6,\"magnitudeOfDelay\":2,\"events\":[{\"description\":\"Stationary traffic\"}],\"delay\":372}},"
   + "{\"type\":\"Feature\",\"geometry\":{\"type\":\"Point\",\"coordinates\":[101.64,3.13]},"
   + "\"properties\":{\"iconCategory\":1,\"events\":[]}},"
   + "{\"type\":\"Feature\",\"geometry\":{\"type\":\"Point\",\"coordinates\":[101.65,3.14]},"
   + "\"properties\":{\"iconCategory\":2}}]}";
  RoadAlerts.Alert[] a = RoadAlerts.parseTomTom(json);
  assertEquals(2, a.length, "fog is not warned about");
  assertEquals("JAM", a[0].kind());
  assertEquals(3.11, a[0].lat(), 1e-9, "a jam is placed where it starts");
  assertEquals(6, a[0].delayMin(), "372 s is about 6 min");
  assertEquals("Stationary traffic", a[0].text());
  assertEquals("ACCIDENT", a[1].kind());
  assertEquals("Accident", a[1].text(), "no description: a plain word");
  assertEquals("FLOOD", RoadAlerts.kindOf(11));
  assertNull(RoadAlerts.parseTomTom("{}"));
 }

 @Test void offlineGivesNoAlertsNotAnError() {
  assertEquals(0, new RoadAlerts("", false).in(3.1, 101.6, 3.2, 101.7).length);
 }
 @Test void camerasAndBumpsComeFromTheSavedFileEvenOffline(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
  java.nio.file.Path f = dir.resolve("road_features.txt");
  java.nio.file.Files.writeString(f, "# comment\n#area|3.00|101.50|3.25|101.80\n"
   + "CAMERA|3.110000|101.620000|Speed camera · 60 km/h\nBUMP|3.120000|101.630000|Speed bump\nBUMP|broken\nOTHER|3.1|101.6|x\n");
  RoadAlerts r = new RoadAlerts("", false, dir.toString());
  RoadAlerts.Alert[] in = r.in(3.10, 101.60, 3.13, 101.64);
  assertEquals(2, in.length, "broken and unknown lines are skipped");
  assertEquals("CAMERA", in[0].kind());
  assertEquals("Speed camera · 60 km/h", in[0].text());
  assertEquals(1, r.in(3.115, 101.625, 3.13, 101.64).length, "only what is inside the area");
  assertEquals(0, r.in(2.50, 101.60, 2.60, 101.70).length, "outside the file's area, and offline: nothing (no error)");
 }
}
