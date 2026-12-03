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
  assertEquals("Within 1 km", matches[0].proximity());

  now[0] += 10 * 60 * 1000L + 1;
  assertEquals(0, store.matchesFor("26000001").length);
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
