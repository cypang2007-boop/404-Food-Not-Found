package com.foodnotfound.util;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** #3 #4 #21 #22 #29 area equality is by canonical key, never by substring. */
class AreaDirectoryTest {
 @Test void keyAndCanonical() {
  assertEquals("midvalley", AreaDirectory.key("Mid Valley"));
  assertEquals("Mid Valley", AreaDirectory.canonicalName("midvalley"));
  assertEquals("Mid Valley", AreaDirectory.canonicalName("MVM"));
  assertEquals("SS2", AreaDirectory.canonicalName("ss-2"));
  assertEquals("SS4", AreaDirectory.canonicalName("ss 4")); // unlisted SS pattern
  assertEquals("Section 14", AreaDirectory.canonicalName("seksyen 14"));
  assertEquals("SS2", AreaDirectory.canonicalName("Petaling SS2"));
  assertEquals("Jalan Ipoh", AreaDirectory.canonicalName("  jalan   ipoh "));
 }
 @Test void sameAreaHasNoSubstringMatching() {
  assertFalse(AreaDirectory.sameArea("S", "SS2"));
  assertFalse(AreaDirectory.sameArea("S", "Bangsar"));
  assertFalse(AreaDirectory.sameArea("Bangsar", "Bangsar South"));
  assertTrue(AreaDirectory.sameArea("Mid Valley", "MidValley"));
  assertTrue(AreaDirectory.sameArea("SS2 ", "ss2"));
  assertFalse(AreaDirectory.sameArea("", ""));
 }
 @Test void mallRidesKeepTheirExactDestination() {
  assertEquals("Bangsar", AreaDirectory.canonicalName("Bangsar Village"));
  assertEquals("Bangsar Village (Mall)", AreaDirectory.canonicalName("Bangsar Village (mall)"));
  assertTrue(AreaDirectory.sameArea("Bangsar Village (Mall)", "bangsar village (mall)"));
  assertFalse(AreaDirectory.sameArea("Bangsar Village (Mall)", "Bangsar Village II (Mall)"));
  assertFalse(AreaDirectory.sameArea("Bangsar Village (Mall)", "Bangsar"));
 }
 @Test void neighbours() {
  assertTrue(AreaDirectory.areNeighbours("Bangsar", "Bangsar South"));
  assertTrue(AreaDirectory.areNeighbours("ss3", "SS2"));
  assertFalse(AreaDirectory.areNeighbours("SS2", "SS2"));
  assertFalse(AreaDirectory.areNeighbours("SS2", "KLCC"));
  assertTrue(AreaDirectory.neighboursOf("SS2").length>=3);
 }
 @Test void longestAliasWinsInText() {
  assertEquals("Bangsar South", AreaDirectory.findInText("dinner at bangsar south tonight"));
  assertEquals("Bangsar", AreaDirectory.findInText("dinner at bangsar tonight"));
  assertEquals("Mid Valley", AreaDirectory.findInText("going to mid valley megamall at 7"));
  assertEquals("KL Sentral", AreaDirectory.findInText("meet at KL Sentral"));
  assertEquals("SS15", AreaDirectory.findInText("ride to SS 15 please"));
  assertEquals("Section 17", AreaDirectory.findInText("anyone to section 17?"));
  assertNull(AreaDirectory.findInText("I'm hungry"));
  assertNull(AreaDirectory.findInText("class is over")); // no "ss" inside words
 }
 @Test void pickups() {
  assertEquals("KK8", AreaDirectory.canonicalPickup("kk 8"));
  assertEquals("KK8", AreaDirectory.canonicalPickup("Kolej Kediaman 8"));
  assertEquals("Main Gate", AreaDirectory.canonicalPickup("um main gate"));
  assertTrue(AreaDirectory.isKnownPickup("KK13"));
  assertFalse(AreaDirectory.isKnownPickup("KK14"));
  assertEquals("KK8", AreaDirectory.findPickupInText("pick me up at kk8 at 7"));
  assertNull(AreaDirectory.findPickupInText("riding to SS2"));
  assertTrue(AreaDirectory.isSafeText("Nando's (SS2) & co."));
  assertFalse(AreaDirectory.isSafeText("<script>"));
 }
}
