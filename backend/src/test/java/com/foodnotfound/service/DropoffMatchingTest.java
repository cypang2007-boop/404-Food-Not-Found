package com.foodnotfound.service;

import com.foodnotfound.model.CarpoolRequest;
import com.foodnotfound.model.MatchResult;
import com.foodnotfound.util.TimeUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static com.foodnotfound.service.DropoffDirectory.Tier.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Cluster / zone ride matching on the real restaurant dataset (300 m road-screened clusters, draft zones).
 * Fixtures, all around Taman Tun Dr Ismail:
 *   R00930 + R02214  same 300 m cluster (C300R-271)
 *   R00352           same zone, another cluster (~0.5 km)
 *   R00921           Bukit Kiara, next zone (~0.3 km between cluster centres)
 *   R00362           SS2 (~3 km away)
 */
class DropoffMatchingTest {
 static final String A="26000001", B="26000002", C="26000003", D="26000004", E="26000005";
 static DropoffDirectory dropoffs;
 @TempDir Path tempDir;

 @BeforeAll static void loadDataset() { dropoffs = new DropoffDirectory(new RestaurantManager().getAll()); }
 @AfterEach void resetClock() { TimeUtil.resetClock(); }

 // ---------- the directory on its own ----------
 @Test void resolvesARestaurantToItsClusterAndZone() {
  DropoffDirectory.Place p = dropoffs.forRestaurant("R00930");
  assertNotNull(p);
  assertEquals("C300R-271", p.clusterId());
  assertEquals("Taman Tun Dr Ismail", p.zoneName());
  assertNull(dropoffs.forRestaurant("NOPE"));
  assertNull(dropoffs.forRestaurant(null));
 }

 @Test void tiersFollowWalkThenZoneThenDistance() {
  var tart = dropoffs.forRestaurant("R00930");
  assertEquals(SAME_DROPOFF, dropoffs.compare(tart, dropoffs.forRestaurant("R02214")));
  assertEquals(SAME_ZONE, dropoffs.compare(tart, dropoffs.forRestaurant("R00352")));
  assertEquals(NEARBY_ZONE, dropoffs.compare(tart, dropoffs.forRestaurant("R00921")));
  assertEquals(NONE, dropoffs.compare(tart, dropoffs.forRestaurant("R00362")));
  assertEquals(NONE, dropoffs.compare(tart, null));
 }

 @Test void aTypedZoneNameIsAZoneLevelPlace() {
  var zone = dropoffs.resolve(null, "taman tun dr ismail");
  assertNotNull(zone);
  assertNull(zone.clusterId());                         // no drop-off point from a typed name
  assertEquals(SAME_ZONE, dropoffs.compare(zone, dropoffs.forRestaurant("R00930")));
  assertNull(dropoffs.resolve(null, "Mid Valley"));     // not a dataset zone: the caller falls back to AreaDirectory
 }

 @Test void roadDistanceFromKlGateIsAnEstimateAboveStraightLine() {
  var p = dropoffs.forRestaurant("R00362");
  double road = dropoffs.roadKmFromGate(p);
  assertTrue(road > 3 && road < 15, "SS2 should be a few km by road, was " + road);
 }

 // ---------- through CarpoolManager ----------
 private CarpoolManager manager() {
  CarpoolManager m = new CarpoolManager(30, tempDir.toString());
  m.setDropoffs(dropoffs);
  m.load();
  return m;
 }

 private static CarpoolRequest ride(String user, String restaurantId, String area, String when) {
  CarpoolRequest r = new CarpoolRequest();
  r.setUserId(user); r.setRestaurantId(restaurantId); r.setDestinationArea(area);
  r.setDepartureDateTime(when); r.setPreferredGroupSize(4);
  return r;
 }

 @Test void sameDropOffRanksFirstThenSameZoneThenNearbyAndFarIsLeftOut() {
  CarpoolManager m = manager();
  String at = CarpoolManagerTest.inDays(2, 19);
  m.createGroup(ride(B, "R00921", "Bukit Kiara", at), true);                         // nearby zone, exact time
  m.createGroup(ride(C, "R00352", "Taman Tun Dr Ismail", at), true);                 // same zone, exact time
  m.createGroup(ride(D, "R02214", "Taman Tun Dr Ismail", CarpoolManagerTest.plus(at, 20)), true); // same cluster, 20 min later
  m.createGroup(ride(E, "R00362", "SS 2", at), true);                                // far away

  MatchResult[] matches = m.findExplainedMatches("Taman Tun Dr Ismail", at, null, null, null, A, "R00930");
  assertEquals(3, matches.length);
  assertEquals("SAME_DROPOFF", matches[0].getMatchType());   // tier beats the 20 min time gap
  assertTrue(matches[0].getWhyMatched().contains("300 m"), matches[0].getWhyMatched());
  assertEquals("SAME_AREA", matches[1].getMatchType());
  assertTrue(matches[1].getWhyMatched().contains("Same zone"), matches[1].getWhyMatched());
  assertEquals("NEARBY_AREA", matches[2].getMatchType());
  assertTrue(matches[2].getWhyMatched().contains("Bukit Kiara"), matches[2].getWhyMatched());
 }

 @Test void groupsWithoutARestaurantStillMatchByAreaName() {
  CarpoolManager m = manager();
  String at = CarpoolManagerTest.inDays(2, 19);
  m.createGroup(ride(B, null, "Taman Tun Dr Ismail", at), true);
  MatchResult[] matches = m.findExplainedMatches("Taman Tun Dr Ismail", at, null, null, null, A, "R00930");
  assertEquals(1, matches.length);
  assertEquals("SAME_AREA", matches[0].getMatchType());
 }

 @Test void creatingNextToAnExistingDropOffAsksToJoinFirst() {
  CarpoolManager m = manager();
  String at = CarpoolManagerTest.inDays(2, 19);
  m.createGroup(ride(B, "R02214", "Taman Tun Dr Ismail", at), true);
  ConflictException e = assertThrows(ConflictException.class, () -> m.createGroup(ride(A, "R00930", "Taman Tun Dr Ismail", at), false));
  assertEquals("MATCHES_EXIST", e.getCode());
 }

 /** Ride cards name the restaurant ("Super Kitchen Chilli Pan Mee SS2"), not only the area. */
 @Test void cardsCarryTheRestaurantName() {
  assertEquals("Super Kitchen Chilli Pan Mee SS2", dropoffs.nameOf("R00362"));
  assertNull(dropoffs.nameOf("NOPE"));
  assertNull(dropoffs.nameOf(null));
  CarpoolManager m = manager();
  String at = CarpoolManagerTest.inDays(2, 19);
  var toRestaurant = m.createGroup(ride(B, "R00362", "SS 2", at), true);
  var toArea = m.createGroup(ride(C, null, "Bangsar", at), true);
  assertEquals("Super Kitchen Chilli Pan Mee SS2", m.view(toRestaurant, 0, null).restaurantName());
  assertNull(m.view(toArea, 0, null).restaurantName());
  var cards = m.board(null, null, null, null, null).sections()[0].groups();
  int named = 0;
  for(var c : cards) if("Super Kitchen Chilli Pan Mee SS2".equals(c.restaurantName())) named++;
  assertEquals(1, named);
  MatchResult[] matches = m.findExplainedMatches("SS 2", at, null, null, null, A, "R00362");
  assertEquals("Super Kitchen Chilli Pan Mee SS2", matches[0].getRestaurantName());
 }

 @Test void restaurantIdIsValidatedAndSurvivesARestart() {
  CarpoolManager m = manager();
  String at = CarpoolManagerTest.inDays(2, 19);
  assertThrows(IllegalArgumentException.class, () -> m.createGroup(ride(A, "NOT-A-PLACE", "SS2", at), true));
  var g = m.createGroup(ride(A, "R00930", "Taman Tun Dr Ismail", at), true);
  assertEquals("R00930", g.getRestaurantId());

  CarpoolManager reloaded = manager();
  assertEquals("R00930", reloaded.getGroup(g.getGroupId()).getRestaurantId());
 }

 @Test void fareUsesTheClusterDistanceWhenKnown() {
  CarpoolManager m = manager();
  var g = m.createGroup(ride(A, "R00362", "SS 2", CarpoolManagerTest.inDays(2, 19)), true);
  var fare = m.fareEstimate(g);
  assertNotNull(fare);
  assertEquals(Math.round(dropoffs.roadKmFromGate(dropoffs.forRestaurant("R00362")) * 10) / 10.0, fare.km(), 0.05);
  assertTrue(fare.label().contains("estimate"));
 }
}
