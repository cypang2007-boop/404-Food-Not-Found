package com.foodnotfound.util;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

/** #43 escaping round-trip, legacy lines, #47 atomic rewrite leaves no temp file. */
class FileStoreTest {
 @TempDir Path tempDir;

 @Test void escapeRoundTrip() {
  String[] values = {"a|b", "back\\slash", "two\nlines", "cr\r", "\\p literally", "", "plain"};
  String line = FileStore.joinFields(values);
  assertFalse(line.contains("\n"));
  assertEquals(values.length, line.split("\\|", -1).length);
  assertArrayEquals(values, FileStore.splitFields(line));
 }
 @Test void legacyLineWithoutEscapesStillParses() {
  assertArrayEquals(new String[]{"GM-1","GR-1","u1","hello C:\\temp","2026-11-27T10:00"},
   FileStore.splitFields("GM-1|GR-1|u1|hello C:\\temp|2026-11-27T10:00"));
 }
 @Test void atomicWriteReplacesFile() throws Exception {
  Path f = tempDir.resolve("x.txt");
  FileStore.writeLines(f, new String[]{"one","two"});
  FileStore.writeLines(f, new String[]{"three"});
  assertArrayEquals(new String[]{"three"}, FileStore.readLines(f));
  assertFalse(Files.exists(tempDir.resolve("x.txt.tmp")));
 }
}
