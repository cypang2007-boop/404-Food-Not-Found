package com.foodnotfound.service;
import com.foodnotfound.model.CarpoolRequest;
import com.foodnotfound.model.MatchResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.time.LocalDateTime;
import static org.junit.jupiter.api.Assertions.*;

/** Match explanations (blueprint: frontend must explain the destination/time match). */
class MatchExplanationTest {
 @TempDir Path tempDir;
 private String inDays(long d, int h, int m) { return LocalDateTime.now().plusDays(d).withHour(h).withMinute(m).withSecond(0).withNano(0).toString(); }

 private CarpoolManager manager() { return new CarpoolManager(30, tempDir.toString()); }
 private CarpoolRequest req(String userId, String dest, String when, int size) {
  CarpoolRequest r = new CarpoolRequest();
  r.setUserId(userId); r.setDestinationArea(dest); r.setDepartureDateTime(when); r.setPreferredGroupSize(size);
  return r;
 }

 @Test void explainedMatchCarriesReasonAndTimeDelta() {
  CarpoolManager m = manager();
  String base = inDays(2,19,0);
  m.create(req("u1","SS2",base,4));
  MatchResult[] results = m.findExplainedMatches("SS2", base, "u2");
  assertEquals(1, results.length);
  assertEquals("Same destination area as yours", results[0].getWhyMatched());
  assertEquals(0, results[0].getMinutesFromQuery());
  assertEquals(3, results[0].getSeatsLeft());
  assertEquals("GR-1", results[0].getGroupId());
 }
 @Test void explainedMatchReportsTimeDifference() {
  CarpoolManager m = manager();
  String base = inDays(2,19,0);
  m.create(req("u1","SS2 Petaling",base,4));
  MatchResult[] results = m.findExplainedMatches("ss2", LocalDateTime.parse(base).plusMinutes(15).toString(), "u2");
  assertEquals(1, results.length);
  assertEquals(15, results[0].getMinutesFromQuery());
  assertTrue(results[0].getWhyMatched().contains("overlaps"));
 }
 @Test void plainFindMatchesStillWorksForConsole() {
  CarpoolManager m = manager();
  String base = inDays(2,19,0);
  m.create(req("u1","SS2",base,4));
  assertEquals(1, m.findMatches("SS2", base, "u2").length);
 }
}
