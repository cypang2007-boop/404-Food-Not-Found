package com.foodnotfound.service;
import com.foodnotfound.model.CarpoolGroup;
import com.foodnotfound.model.CarpoolRequest;
import com.foodnotfound.model.MatchResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import static com.foodnotfound.service.CarpoolManagerTest.*;
import static org.junit.jupiter.api.Assertions.*;

/** Matching v2 + Java-written explanations (#3 #4 #21 #22 #24 #25 #29 #53). */
class MatchExplanationTest {
 @TempDir Path tempDir;
 static final String Q = "26009999";
 private CarpoolManager manager() { CarpoolManager m = new CarpoolManager(30, tempDir.toString()); m.load(); return m; }

 @Test void sameAreaExactTime() {
  CarpoolManager m = manager();
  String base = inDays(2,19);
  m.create(request(A,"SS2",base,4));
  MatchResult[] r = m.findExplainedMatches("SS2", base, Q);
  assertEquals(1, r.length);
  assertEquals("SAME_AREA", r[0].getMatchType());
  assertEquals("Same area: SS2", r[0].getWhyMatched());
  assertEquals("leaves at your exact time", r[0].getTimeExplanation());
  assertEquals(0, r[0].getMinutesFromQuery());
  assertEquals(3, r[0].getSeatsLeft());
 }
 @Test void signedMinutesAndWording() {
  CarpoolManager m = manager();
  String base = inDays(2,19);
  m.create(request(A,"SS2",base,4));
  MatchResult r = m.findExplainedMatches("ss 2", plus(base,15), Q)[0];
  assertEquals(-15, r.getMinutesFromQuery());
  assertEquals("leaves 15 min before your time", r.getTimeExplanation());
  assertEquals("leaves 10 min after your time", m.findExplainedMatches("SS2", plus(base,-10), Q)[0].getTimeExplanation());
 }
 @Test void singleLetterNeverMatchesEverything() { // #3
  CarpoolManager m = manager();
  m.create(request(A,"SS2",inDays(2,19),4));
  m.create(request(B,"Bangsar",inDays(2,19),4));
  assertThrows(IllegalArgumentException.class, ()->m.findExplainedMatches("S", inDays(2,19), Q));
  assertEquals(0, m.findExplainedMatches("SS", inDays(2,19), Q).length);
 }
 @Test void bangsarSouthIsNearbyNotSame() { // #4 #29
  CarpoolManager m = manager();
  m.create(request(A,"Bangsar",inDays(2,19),4));
  m.create(request(B,"Bangsar South",inDays(2,19),4));
  MatchResult[] r = m.findExplainedMatches("Bangsar South", inDays(2,19), Q);
  assertEquals(2, r.length);
  assertEquals("GR-2", r[0].getGroupId());
  assertEquals("SAME_AREA", r[0].getMatchType());
  assertEquals("NEARBY_AREA", r[1].getMatchType());
  assertEquals("Nearby area: Bangsar (next to Bangsar South) — not the same destination", r[1].getWhyMatched());
  assertEquals(1, m.findMatches("Bangsar South", inDays(2,19), Q).length); // plain list = same area only
 }
 @Test void midValleySpellingsAndTrailingSpaces() { // #21 #22
  CarpoolManager m = manager();
  m.create(request(A,"Mid Valley",inDays(2,19),4));
  assertEquals(1, m.findMatches("MidValley", inDays(2,19), Q).length);
  assertEquals(1, m.findMatches("mid valley megamall ", inDays(2,19), Q).length);
  assertEquals(1, m.findMatches(" MID  VALLEY", inDays(2,19), Q).length);
 }
 @Test void oneSidedFlexibility() { // #24
  CarpoolManager m = manager();
  String base = inDays(2,19);
  m.create(request(A,"SS2",plus(base,-20),4)); // leaves 20 min earlier than my time
  m.create(request(B,"SS2",plus(base,20),4));  // leaves 20 min later
  assertEquals(1, m.findExplainedMatches("SS2", base, 0, 30, null, Q).length);
  assertEquals("GR-2", m.findExplainedMatches("SS2", base, 0, 30, null, Q)[0].getGroupId());
  assertEquals(2, m.findExplainedMatches("SS2", base, 30, 30, null, Q).length);
  assertThrows(IllegalArgumentException.class, ()->m.findExplainedMatches("SS2", base, 200, 30, null, Q));
 }
 @Test void timeWindowEdges() {
  CarpoolManager m = manager();
  String base = inDays(2,19);
  m.create(request(A,"SS2",base,4));
  assertEquals(1, m.findMatches("SS2", plus(base,30), Q).length);
  assertEquals(1, m.findMatches("SS2", plus(base,-30), Q).length);
  assertEquals(0, m.findMatches("SS2", plus(base,31), Q).length);
  assertEquals(0, m.findMatches("SS2", plus(base,-31), Q).length);
 }
 @Test void pickupRankingAndReturnNote() { // #25 #26
  CarpoolManager m = manager();
  String base = inDays(2,19);
  CarpoolRequest a = request(A,"SS2",base,4); a.setPickupPoint("Main Gate"); m.create(a);
  CarpoolRequest b = request(B,"SS2",base,4); b.setPickupPoint("KK8"); b.setReturnBy("22:00"); m.create(b);
  MatchResult[] r = m.findExplainedMatches("SS2", base, null, null, "kk8", Q);
  assertEquals("GR-2", r[0].getGroupId());
  assertEquals(Boolean.TRUE, r[0].getPickupMatch());
  assertEquals(Boolean.FALSE, r[1].getPickupMatch());
  assertEquals("This group plans to head back by 22:00", r[0].getReturnNote());
  assertNull(m.findExplainedMatches("SS2", base, Q)[0].getPickupMatch()); // no query pickup → null
 }
 @Test void excludesOwnFullAndSortsByCloseness() {
  CarpoolManager m = manager();
  String base = inDays(2,19);
  m.create(request(A,"SS2",base,2));
  m.join("GR-1",B); // full
  m.create(request(C,"SS2",plus(base,20),4));
  m.create(request(D,"SS2",plus(base,-10),4));
  MatchResult[] r = m.findExplainedMatches("SS2", base, Q);
  assertEquals(2, r.length);
  assertEquals("GR-3", r[0].getGroupId());
  assertEquals(0, m.findExplainedMatches("SS2", plus(base,20), C).length - 1); // C sees only D's group
 }
 @Test void widerMatchesAreLabelled() { // #53
  CarpoolManager m = manager();
  String base = inDays(2,19);
  m.create(request(A,"SS2",plus(base,90),4));
  assertEquals(0, m.findExplainedMatches("SS2", base, Q).length);
  MatchResult[] w = m.findWiderMatches("SS2", base, 120, Q);
  assertEquals(1, w.length);
  assertTrue(w[0].getWhyMatched().contains("outside your ±30 min window"));
  assertEquals("leaves 1 h 30 min after your time — outside your ±30 min window", w[0].getTimeExplanation());
  CarpoolGroup[] none = m.findMatches("SS2", base, Q);
  assertEquals(0, none.length);
 }
}
