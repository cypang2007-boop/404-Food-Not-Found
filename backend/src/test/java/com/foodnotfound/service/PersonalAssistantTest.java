package com.foodnotfound.service;

import com.foodnotfound.model.CarpoolGroup;
import com.foodnotfound.model.CarpoolRequest;
import com.foodnotfound.service.assistant.StudentContext;
import com.foodnotfound.service.assistant.TurnResult;
import com.foodnotfound.util.TimeUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * AI plan B/C "it knows me": ride history, habits, "the usual", the personal greeting, the Rides nudge and the
 * Settings switch. "Now" = Friday 4 Dec 2026, 5pm Malaysia time. No real AI.
 */
class PersonalAssistantTest {
 @TempDir Path dir;
 static final ZoneId KL = ZoneId.of("Asia/Kuala_Lumpur");
 static final String ME = "26001111", OTHER = "26002222";

 private CarpoolManager cp;
 private RideHistory history;
 private ProfileStore profiles;
 private AssistantOrchestrator o;

 @BeforeEach void setUp() {
  TimeUtil.useClock(Clock.fixed(LocalDateTime.of(2026, 12, 4, 17, 0).atZone(KL).toInstant(), KL));
  cp = new CarpoolManager(30, dir.toString()); cp.load();
  history = new RideHistory(dir.toString());
  cp.setHistory(history);
  profiles = new ProfileStore(dir.toString()); profiles.load();
  PreferenceManager prefs = new PreferenceManager(dir.toString()); prefs.load();
  o = new AssistantOrchestrator(new AiHelper("http://x", "m", ""), cp, new RestaurantManager(new com.foodnotfound.model.Restaurant[0]),
   new ReviewManager(), prefs, new Recommender(), profiles, null, history);
 }
 @AfterEach void reset() { TimeUtil.resetClock(); }

 private static CarpoolGroup ride(String id, String area, String when, String... members) {
  CarpoolGroup g = new CarpoolGroup();
  g.setGroupId(id); g.setDestinationArea(area); g.setDepartureDateTime(when);
  g.setMemberUserIds(members); g.setMemberCount(members.length); g.setPickupPoint("KK8");
  return g;
 }

 /** Two Friday-evening rides to SS2 and one Tuesday lunch at Bangsar. */
 private void habit() {
  history.record(ride("GR-1", "SS2", "2026-11-20T19:00", ME, OTHER), "Restoran Mariah");
  history.record(ride("GR-2", "Bangsar", "2026-11-24T12:30", ME), null);
  history.record(ride("GR-3", "SS2", "2026-11-27T19:00", ME, OTHER), null);
 }

 @Test void historyIsKeptOncePerRiderNewestFirstAndSurvivesARestart() throws Exception {
  habit();
  history.record(ride("GR-3", "SS2", "2026-11-27T19:00", ME, OTHER), null); // the same ride again: ignored
  RideHistory.Entry[] mine = history.forStudent(ME);
  assertEquals(3, mine.length);
  assertEquals("GR-3", mine[0].groupId());
  assertEquals(2, history.forStudent(OTHER).length);
  RideHistory again = new RideHistory(dir.toString());
  assertEquals(3, again.forStudent(ME).length, "read back from ride_history.txt");
  assertEquals("Restoran Mariah", again.forStudent(ME)[2].restaurantName());
  again.deleteForUser(ME);
  assertEquals(0, new RideHistory(dir.toString()).forStudent(ME).length, "account deletion removes it from the file");
  assertEquals(2, new RideHistory(dir.toString()).forStudent(OTHER).length);
  assertFalse(Files.readString(dir.resolve("ride_history.txt")).contains(ME));
 }

 @Test void aDepartingRideIsRecordedForItsRiders() {
  CarpoolRequest r = new CarpoolRequest();
  r.setUserId(ME); r.setDestinationArea("SS2"); r.setDepartureDateTime("2026-12-04T17:30"); r.setPreferredGroupSize(3);
  String id = cp.createGroup(r, true).getGroupId();
  assertEquals(0, history.forStudent(ME).length, "not before it leaves");
  TimeUtil.useClock(Clock.fixed(LocalDateTime.of(2026, 12, 4, 17, 45).atZone(KL).toInstant(), KL));
  cp.getGroupsFor(ME); // refresh: the ride has departed
  assertEquals(1, history.forStudent(ME).length);
  assertEquals(id, history.forStudent(ME)[0].groupId());
 }

 @Test void habitsComeFromRepeatedRides() {
  habit();
  StudentContext me = StudentContext.build(ME, null, profiles, null, history);
  assertEquals("SS2", me.usualArea);
  assertEquals(2, me.usualAreaCount);
  assertEquals(DayOfWeek.FRIDAY, me.usualDay);
  assertEquals(19, me.usualHour);
  assertEquals("SS2, usually Friday around 7pm", me.habit());
  String facts = String.join("\n", me.facts());
  assertTrue(facts.contains("You've gone to SS2 2 times, usually on Fridays around 7pm (from your ride history)"), facts);
  history.record(ride("GR-7", "Bangsar", "2026-11-23T19:00", "26003333"), null);
  history.record(ride("GR-8", "Bangsar", "2026-11-25T12:00", "26003333"), null);
  StudentContext third = StudentContext.build("26003333", null, profiles, null, history);
  assertEquals("Bangsar", third.usualArea);
  assertNull(third.usualDay, "two rides on different days: no usual day");
 }

 @Test void theUsualBecomesARideSearch() {
  habit();
  TurnResult r = o.chat(ME, null, "the usual");
  assertEquals("carpool", r.intent, r.reply);
  assertTrue(r.reply.startsWith("Your usual: SS2, usually Friday around 7pm."), r.reply);
  TurnResult last = o.chat(ME, null, "same as last time");
  assertTrue(last.reply.startsWith("Same as last time: SS2, Friday around 7pm."), last.reply);
 }

 @Test void theUsualIsHonestWhenThereIsNone() {
  assertTrue(o.chat(ME, null, "the usual").reply.contains("haven't taken a ride"));
  history.record(ride("GR-9", "SS2", "2026-11-20T19:00", ME), null);
  assertTrue(o.chat(ME, null, "the usual").reply.contains("haven't been anywhere twice"));
  assertTrue(o.chat(null, null, "the usual").reply.contains("Sign in"));
 }

 @Test void theGreetingKnowsTheStudent() {
  habit();
  profiles.save(ME, Map.of("residence", "KK8"));
  CarpoolRequest r = new CarpoolRequest();
  r.setUserId(OTHER); r.setDestinationArea("SS2"); r.setDepartureDateTime("2026-12-04T19:30"); r.setPreferredGroupSize(4);
  cp.createGroup(r, true);
  TurnResult hi = o.chat(ME, null, "hi");
  assertTrue(hi.reply.startsWith("Evening! Friday again: you often go to SS2 around 7pm, and 1 ride is going there later today."), hi.reply);
  assertTrue(hi.reply.contains("Hungry for dinner near KK8?"), hi.reply);
  assertEquals("The usual", hi.suggestions[0]);
  assertTrue(o.nudge(ME).text().contains("1 ride is going to SS2 later today"), o.nudge(ME).text());
  assertEquals("SS2", o.nudge(ME).area());
  assertNull(o.nudge("26003333").text(), "no habit → no card");
  // a guest gets the plain greeting
  assertTrue(o.chat(null, null, "hi").reply.startsWith("Hi! I'm the 404 Food Not Found assistant"));
 }

 @Test void spellingOfTheAreaDoesNotSplitTheHabit() {
  history.record(ride("GR-1", "SS 2", "2026-11-20T19:00", ME), null);   // zone name from the Food data
  history.record(ride("GR-3", "SS2", "2026-11-27T19:00", ME), null);    // typed area
  StudentContext me = StudentContext.build(ME, null, profiles, null, history);
  assertEquals("SS2", me.usualArea);
  assertEquals(2, me.usualAreaCount);
  CarpoolRequest r = new CarpoolRequest();
  r.setUserId(OTHER); r.setDestinationArea("SS2"); r.setDepartureDateTime("2026-12-04T19:30"); r.setPreferredGroupSize(4);
  cp.createGroup(r, true);
  assertTrue(o.nudge(ME).text().contains("1 ride is going to SS2 later today"), o.nudge(ME).text());
 }

 @Test void theUsualSaysSoWhenTheStudentIsAlreadyGoing() {
  habit();
  CarpoolRequest r = new CarpoolRequest();
  r.setUserId(ME); r.setDestinationArea("SS2"); r.setDepartureDateTime("2026-12-04T19:30"); r.setPreferredGroupSize(4);
  cp.createGroup(r, true);
  TurnResult usual = o.chat(ME, null, "the usual");
  assertTrue(usual.reply.contains("You're already in the 7:30 pm ride to SS2 tonight"), usual.reply);
  assertNull(o.nudge(ME).text(), "already going: no card");
  assertTrue(o.chat(ME, null, "hi").reply.contains("and you're in the 7:30 pm ride to SS2 tonight."), "the greeting says so too");
 }

 @Test void whatDoYouKnowListsTheFactsWithSources() {
  habit();
  profiles.save(ME, Map.of("residence", "KK8"));
  String reply = o.chat(ME, null, "what do you know about me?").reply;
  assertTrue(reply.contains("You live at KK8 (from Settings)"), reply);
  assertTrue(reply.contains("You've gone to SS2 2 times"), reply);
  assertTrue(reply.contains("Use my history to personalise"), reply);
 }

 @Test void switchingPersonalisingOffStopsUsingHistory() {
  habit();
  profiles.save(ME, Map.of("personalise", "no"));
  assertTrue(o.chat(ME, null, "the usual").reply.contains("Personalising is off"));
  assertNull(o.nudge(ME).text());
  assertFalse(o.chat(ME, null, "hi").reply.contains("SS2"), "the greeting no longer mentions the habit");
  assertThrows(IllegalArgumentException.class, () -> profiles.save(ME, Map.of("personalise", "maybe")));
 }
}
