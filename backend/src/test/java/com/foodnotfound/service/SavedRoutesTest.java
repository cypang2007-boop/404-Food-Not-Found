package com.foodnotfound.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** saved_routes.txt: kept per student, reloaded from the file, checked input, a limit, and forgotten on account deletion. */
class SavedRoutesTest {
 @TempDir Path dir;

 private static String[] lines(String... l) { return l; }

 @Test void routesAreSavedReloadedAndRemoved() throws Exception {
  SavedRoutes s = new SavedRoutes(dir.toString());
  SavedRoutes.Route a = s.add("26000001", "R0001", "Poh Kong | SS2\nline two", "SS2", "Universiti Malaya", lines("Kelana Jaya Line", "T790"), 49, 290);
  assertEquals("Poh Kong | SS2 line two", a.placeName()); // one line of text; the "|" is escaped in the file
  assertEquals(a.id(), s.add("26000001", "R0001", "poh kong | ss2 line two", "SS2", "UM", lines("Kelana Jaya Line", "T790"), 50, 290).id());
  s.add("26000001", "", "Bangsar", "Bangsar", "UM", lines("T815"), 30, -1);
  s.add("26000002", "", "Bangsar", "Bangsar", "UM", lines("T815"), 30, -1);

  SavedRoutes again = new SavedRoutes(dir.toString()); // a restart reads the file back
  SavedRoutes.Route[] mine = again.forStudent("26000001");
  assertEquals(2, mine.length);
  assertEquals("Bangsar", mine[0].placeName()); // newest first
  assertArrayEquals(new String[]{"Kelana Jaya Line", "T790"}, mine[1].lines());
  assertEquals(290, mine[1].fareSen());
  assertEquals(-1, mine[0].fareSen());

  assertFalse(again.remove("26000002", mine[1].id())); // someone else's
  assertTrue(again.remove("26000001", mine[1].id()));
  assertEquals(1, new SavedRoutes(dir.toString()).forStudent("26000001").length);

  again.forget("26000001");
  assertEquals(0, again.forStudent("26000001").length);
  assertEquals(1, again.forStudent("26000002").length);
 }

 @Test void badInputIsRefusedWithAPlainMessage() {
  SavedRoutes s = new SavedRoutes(dir.toString());
  assertThrows(TransitException.class, () -> s.add("26000001", "", " ", "SS2", "UM", lines("T790"), 20, 100));
  assertThrows(TransitException.class, () -> s.add("26000001", "", "SS2", "SS2", "UM", lines(), 20, 100));
  assertThrows(TransitException.class, () -> s.add("26000001", "", "SS2", "SS2", "UM", lines("T790"), 0, 100));
  assertThrows(TransitException.class, () -> s.add("26000001", "", "SS2", "SS2", "UM", lines("T790"), 20, -5));
  assertThrows(TransitException.class, () -> s.add("26000001", "R1|x", "SS2", "SS2", "UM", lines("T790"), 20, 100));
  assertThrows(TransitException.class, () -> s.add("26000001", "", "SS2", "SS2", "UM", lines("T790", " "), 20, 100));
 }

 @Test void aStudentKeepsAtMostThirtyAndBrokenLinesAreSkipped() throws Exception {
  SavedRoutes s = new SavedRoutes(dir.toString());
  for (int i = 0; i < SavedRoutes.PER_STUDENT; i++) s.add("26000001", "", "Place " + i, "SS2", "UM", lines("T790"), 20, 100);
  TransitException e = assertThrows(TransitException.class, () -> s.add("26000001", "", "One more", "SS2", "UM", lines("T790"), 20, 100));
  assertTrue(e.getMessage().contains("30"));
  Files.writeString(dir.resolve("saved_routes.txt"), "broken line\nA|b|c|d|e|f|g|h|notanumber|1\n", java.nio.file.StandardOpenOption.APPEND);
  assertEquals(SavedRoutes.PER_STUDENT, new SavedRoutes(dir.toString()).forStudent("26000001").length);
 }
}
