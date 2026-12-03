package com.foodnotfound.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NearbyPresenceStoreTest {
 @Test void gpsSharesOnlyDistanceBandAndExpires() {
  long[] now = {1000};
  NearbyPresenceStore store = new NearbyPresenceStore(() -> now[0]);
  store.shareGps("26000001", 3.107, 101.672);
  store.shareGps("26000002", 3.107, 101.677);
  store.shareGps("26000003", 3.107, 101.700);

  NearbyPresenceStore.Match[] matches = store.matchesFor("26000001");
  assertEquals(1, matches.length);
  assertEquals("26000002", matches[0].studentId());
  assertEquals("About 1 km away", matches[0].proximity());

  now[0] += 10 * 60 * 1000L + 1;
  assertEquals(0, store.matchesFor("26000001").length);
 }

 @Test void rapidPositionChangesAreIgnoredSoNobodyCanSweepForAnotherStudent() {
  long[] now = {1000};
  NearbyPresenceStore store = new NearbyPresenceStore(() -> now[0]);
  store.shareGps("26000002", 3.107, 101.672);          // the target
  store.shareGps("26000001", 3.150, 101.750);          // the prober starts far away
  assertEquals(0, store.matchesFor("26000001").length);

  now[0] += 5_000;                                     // jumps next to the target 5 s later: ignored
  store.shareGps("26000001", 3.107, 101.672);
  assertEquals(0, store.matchesFor("26000001").length);

  now[0] += 60_000;                                    // a minute later a real move counts
  store.shareGps("26000001", 3.107, 101.672);
  assertEquals(1, store.matchesFor("26000001").length);
 }

 @Test void matchingUsesCoarseCellsNotExactDistance() {
  NearbyPresenceStore store = new NearbyPresenceStore(() -> 1000);
  // 300 m apart but either side of a cell edge still match (neighbouring cells)
  store.shareGps("26000001", 3.10999, 101.672);
  store.shareGps("26000002", 3.11270, 101.672);
  // about 2.2 km away: never a match
  store.shareGps("26000003", 3.12999, 101.672);
  NearbyPresenceStore.Match[] matches = store.matchesFor("26000001");
  assertEquals(1, matches.length);
  assertEquals("26000002", matches[0].studentId());
 }

 @Test void manualSharingMatchesOnlyTheSameCoarseAreaAndCanBeCleared() {
  NearbyPresenceStore store = new NearbyPresenceStore(() -> 1000);
  store.shareArea("26000001", "LIBRARY");
  store.shareArea("26000002", "LIBRARY");
  store.shareArea("26000003", "MAIN_CAMPUS");

  NearbyPresenceStore.Match[] matches = store.matchesFor("26000001");
  assertEquals(1, matches.length);
  assertEquals("26000002", matches[0].studentId());
  assertEquals("Same campus area", matches[0].proximity());

  store.clear("26000002");
  assertEquals(0, store.matchesFor("26000001").length);
 }
}
