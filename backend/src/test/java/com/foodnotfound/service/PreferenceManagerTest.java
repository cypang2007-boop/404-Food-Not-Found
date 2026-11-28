package com.foodnotfound.service;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

/** M5: user-approved preference memory (TXT persistence, key whitelist). */
class PreferenceManagerTest {
 @TempDir Path tempDir;
 private PreferenceManager manager() { return new PreferenceManager(tempDir.toString()); }

 @Test void saveGetAndPersistRoundTrip() {
  PreferenceManager m = manager();
  m.save("u1","cuisine","Japanese");
  m.save("u1","maxBudget","25");
  m.save("u2","cuisine","Thai");
  PreferenceManager reloaded = new PreferenceManager(tempDir.toString());
  reloaded.load();
  assertEquals("Japanese", reloaded.get("u1","cuisine"));
  assertEquals("25", reloaded.get("u1","maxBudget"));
  assertEquals("Thai", reloaded.get("u2","cuisine"));
  assertEquals(2, reloaded.getPreferences("u1").length);
 }
 @Test void upsertReplacesExistingValue() {
  PreferenceManager m = manager();
  m.save("u1","cuisine","Japanese");
  m.save("u1","cuisine","Korean");
  assertEquals("Korean", m.get("u1","cuisine"));
  assertEquals(1, m.getPreferences("u1").length);
 }
 @Test void removeDeletesAndPersists() {
  PreferenceManager m = manager();
  m.save("u1","cuisine","Japanese");
  m.remove("u1","cuisine");
  assertNull(m.get("u1","cuisine"));
  PreferenceManager reloaded = new PreferenceManager(tempDir.toString());
  reloaded.load();
  assertNull(reloaded.get("u1","cuisine"));
 }
 @Test void keyWhitelistEnforced() {
  PreferenceManager m = manager();
  assertThrows(IllegalArgumentException.class, ()->m.save("u1","secret","x"));
  assertThrows(IllegalArgumentException.class, ()->m.save("u1","","x"));
 }
 @Test void valueValidationEnforced() {
  PreferenceManager m = manager();
  assertThrows(IllegalArgumentException.class, ()->m.save("u1","minRating","9"));
  assertThrows(IllegalArgumentException.class, ()->m.save("u1","maxBudget","not-a-number"));
  assertThrows(IllegalArgumentException.class, ()->m.save("","cuisine","x"));
  assertThrows(IllegalArgumentException.class, ()->m.save("u1","cuisine",""));
 }
 @Test void removeUnknownKeyRejected() {
  assertThrows(IllegalArgumentException.class, ()->manager().remove("u1","cuisine"));
 }
 @Test void usersAreIsolated() {
  PreferenceManager m = manager();
  m.save("u1","cuisine","Japanese");
  assertNull(m.get("u2","cuisine"));
  assertEquals(0, m.getPreferences("u2").length);
 }
}
