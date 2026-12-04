package com.foodnotfound.service;

import com.foodnotfound.model.CarpoolGroup;
import com.foodnotfound.model.CarpoolRequest;
import com.foodnotfound.model.FareEstimate;
import com.foodnotfound.model.GroupView;
import com.foodnotfound.util.CapturingMailer;
import com.foodnotfound.util.TimeUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Rides plan (4 Dec): plain fare words (#1), the exact meeting spot (#3), "Tell me when someone goes" alerts (#7)
 * and the siswamail-verified mark (#9). "Now" = Friday 4 Dec 2026, 5pm Malaysia time.
 */
class RidesPlanTest {
 @TempDir Path dir;
 static final ZoneId KL = ZoneId.of("Asia/Kuala_Lumpur");
 static final String ME = "26001111", OTHER = "26002222";
 private CarpoolManager cp;

 @BeforeEach void setUp() {
  TimeUtil.useClock(Clock.fixed(LocalDateTime.of(2026, 12, 4, 17, 0).atZone(KL).toInstant(), KL));
  cp = new CarpoolManager(30, dir.toString()); cp.load();
 }
 @AfterEach void reset() { TimeUtil.resetClock(); }

 private CarpoolGroup start(String user, String area, String when, String note) {
  CarpoolRequest r = new CarpoolRequest();
  r.setUserId(user); r.setDestinationArea(area); r.setDepartureDateTime(when); r.setPreferredGroupSize(4);
  r.setPickupPoint("KK8"); r.setMeetNote(note);
  return cp.createGroup(r, true);
 }

 @Test void fareWordsArePlain() {
  FareEstimate f = FareEstimate.ofKm(8, 4, 1, FareEstimate.Rates.DEFAULT);
  assertTrue(f.nowLabel().endsWith(" if you go alone (estimate)"), f.nowLabel());
  FareEstimate two = FareEstimate.ofKm(8, 4, 2, FareEstimate.Rates.DEFAULT);
  assertTrue(two.nowLabel().contains(" each with the 2 going now"), two.nowLabel());
 }

 @Test void theMeetingSpotIsSavedEditedAndChecked() {
  CarpoolGroup g = start(ME, "SS2", "2026-12-05T12:30", "  Guardhouse   by the gate ");
  assertEquals("Guardhouse by the gate", g.getMeetNote());
  cp.edit(g.getGroupId(), ME, null, null, null, null, "Bus stop");
  CarpoolManager again = new CarpoolManager(30, dir.toString()); again.load();
  assertEquals("Bus stop", again.getGroup(g.getGroupId()).getMeetNote(), "read back from the file");
  cp.edit(g.getGroupId(), ME, null, null, null, null, "");
  assertNull(cp.getGroup(g.getGroupId()).getMeetNote(), "\"\" clears it");
  assertThrows(IllegalArgumentException.class, () -> CarpoolManager.cleanMeetNote("call 012 345 6789"), "no phone numbers");
  assertThrows(IllegalArgumentException.class, () -> CarpoolManager.cleanMeetNote("x".repeat(61)));
  assertThrows(IllegalArgumentException.class, () -> CarpoolManager.cleanMeetNote("<b>gate</b>"));
  assertThrows(ForbiddenException.class, () -> cp.edit(g.getGroupId(), OTHER, null, null, null, null, "Gate"), "creator only");
 }

 @Test void anAlertFindsTheRideSomeoneStarts() {
  RideWatches w = new RideWatches(dir.toString());
  w.add(ME, "ss 2", "2026-12-05", "11:30", "13:30");
  assertEquals(0, w.hits(ME, cp).length, "nothing yet");
  start(OTHER, "SS2", "2026-12-05T19:00", null);              // outside the window
  assertEquals(0, w.hits(ME, cp).length);
  CarpoolGroup lunch = start(OTHER, "SS2", "2026-12-05T12:45", null);
  RideWatches.Hit[] hits = w.hits(ME, cp);
  assertEquals(1, hits.length);
  assertEquals(lunch.getGroupId(), hits[0].group().getGroupId());
  cp.join(lunch.getGroupId(), ME);
  assertEquals(0, w.hits(ME, cp).length, "joined → the alert is done");
  assertEquals(0, w.forStudent(ME).length, "and removed");
 }

 @Test void alertsAreLimitedCheckedAndExpire() {
  RideWatches w = new RideWatches(dir.toString());
  w.add(ME, "SS2", "2026-12-05", null, null);
  w.add(ME, "SS2", "2026-12-05", null, null); // the same one: kept once
  w.add(ME, "Bangsar", "2026-12-06", null, null);
  w.add(ME, "Mid Valley", "2026-12-07", "19:00", "21:00");
  assertEquals(3, w.forStudent(ME).length);
  assertThrows(IllegalArgumentException.class, () -> w.add(ME, "SS15", "2026-12-08", null, null), "3 at most");
  assertThrows(IllegalArgumentException.class, () -> w.add(OTHER, "SS2", "2026-12-03", null, null), "not in the past");
  assertThrows(IllegalArgumentException.class, () -> w.add(OTHER, "SS2", "2026-12-30", null, null), "14 days ahead at most");
  assertThrows(IllegalArgumentException.class, () -> w.add(OTHER, "SS2", "2026-12-05", "7pm", null));
  assertTrue(w.remove(ME, "Bangsar", "2026-12-06", null, null));
  assertEquals(2, new RideWatches(dir.toString()).forStudent(ME).length, "saved to ride_watches.txt");
  TimeUtil.useClock(Clock.fixed(LocalDateTime.of(2026, 12, 6, 9, 0).atZone(KL).toInstant(), KL));
  assertEquals(1, w.forStudent(ME).length, "yesterday's alert is gone");
  w.deleteForUser(ME);
  assertEquals(0, new RideWatches(dir.toString()).forStudent(ME).length);
 }

 @Test void theRidesCardShowsTheAlertFirst() {
  RideWatches w = new RideWatches(dir.toString());
  PreferenceManager prefs = new PreferenceManager(dir.toString()); prefs.load();
  AssistantOrchestrator o = new AssistantOrchestrator(new AiHelper("http://x", "m", ""), cp,
   new RestaurantManager(new com.foodnotfound.model.Restaurant[0]), new ReviewManager(), prefs, new Recommender());
  o.setWatches(w);
  w.add(ME, "SS2", "2026-12-05", null, null);
  CarpoolGroup g = start(OTHER, "SS2", "2026-12-05T12:30", null);
  AssistantOrchestrator.Nudge n = o.nudge(ME);
  assertEquals("alert", n.kind());
  assertEquals(g.getGroupId(), n.groupId());
  assertTrue(n.text().startsWith("Your ride alert: someone started a ride to SS2, Tomorrow 12:30"), n.text());
  assertTrue(n.text().endsWith("3 seats left."), n.text());
 }

 @Test void onlyStudentsWhoReadTheirSiswamailAreMarked() throws Exception {
  CapturingMailer mail = new CapturingMailer();
  AuthManager auth = new AuthManager(dir.toString(), mail);
  auth.load();
  auth.requestCode(ME, AuthManager.PURPOSE_REGISTER);
  auth.register(ME, mail.lastCodeFor(ME+"@siswa.um.edu.my"), "482913");
  assertTrue(auth.isEmailVerified(ME));
  assertFalse(auth.isEmailVerified(OTHER), "unknown student");
  AuthManager again = new AuthManager(dir.toString(), mail); again.load();
  assertTrue(again.isEmailVerified(ME), "read back from user_pins.txt");
  // an old 5-field line (made before this mark existed) is not marked
  Files.writeString(dir.resolve("user_pins.txt"), Files.readString(dir.resolve("user_pins.txt"))
   + OTHER+"|aa|bb|2026-12-01T10:00|Old Friend\n");
  again.load();
  assertFalse(again.isEmailVerified(OTHER));
  // the group view lists the marked members only
  cp.setAuth(again);
  CarpoolGroup g = start(ME, "SS2", "2026-12-05T12:30", null);
  cp.join(g.getGroupId(), OTHER);
  GroupView v = cp.view(cp.getGroup(g.getGroupId()), 0, null);
  assertArrayEquals(new String[]{ME}, v.verifiedMemberIds());
 }
}
