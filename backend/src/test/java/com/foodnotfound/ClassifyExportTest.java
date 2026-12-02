package com.foodnotfound;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.io.PrintWriter;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * Phase 3c Stage 2 tests: the production export writes restaurants.txt with
 * the reviewed R2 classification, atomically, and appends-only to the quality
 * report. Tests use temp dirs; the real production files are never touched.
 */
class ClassifyExportTest {

    // ---------- atomic write ----------

    @Test
    void atomicWriteKeepsPreviousAsBak(@TempDir Path dir) throws Exception {
        Path out = dir.resolve("prod.txt");
        // A previous version exists.
        try (PrintWriter w = new PrintWriter(out.toFile(), "UTF-8")) {
            w.print("old content");
        }
        writeViaReflection(out.toString(), "new content");
        assertEquals("new content", new String(Files.readAllBytes(out), StandardCharsets.UTF_8).trim());
        Path bak = dir.resolve("prod.txt.bak");
        assertTrue(Files.exists(bak), "the previous version is kept as .bak");
        assertEquals("old content", new String(Files.readAllBytes(bak), StandardCharsets.UTF_8).trim());
        assertFalse(Files.exists(dir.resolve("prod.txt.tmp")), "no .tmp left behind");
    }

    @Test
    void atomicWriteFreshFileHasNoBak(@TempDir Path dir) throws Exception {
        Path out = dir.resolve("fresh.txt");
        writeViaReflection(out.toString(), "first version");
        assertEquals("first version", new String(Files.readAllBytes(out), StandardCharsets.UTF_8).trim());
        assertFalse(Files.exists(dir.resolve("fresh.txt.bak")));
    }

    /** Invoke the private writeProductionFile via a tiny reflection shim. */
    private static void writeViaReflection(String path, String content) throws Exception {
        java.lang.reflect.Method m = com.foodnotfound.util.DatasetImporter.class
                .getDeclaredMethod("writeProductionFile", String.class, String.class);
        m.setAccessible(true);
        m.invoke(null, path, content);
    }

    // ---------- append-only report ----------

    @Test
    void appendReportKeepsOldContentAndAddsSection(@TempDir Path dir) throws Exception {
        // Copy the helper into a temp location via reflection on the private
        // method (same shim approach).
        Path report = dir.resolve("report.txt");
        try (PrintWriter w = new PrintWriter(report.toFile(), "UTF-8")) {
            w.print("existing report line\n");
        }
        java.lang.reflect.Method m = com.foodnotfound.util.DatasetImporter.class
                .getDeclaredMethod("appendClassificationReportForTest", java.io.File.class,
                        String.class);
        m.setAccessible(true);
        m.invoke(null, report.toFile(), "[classification]\nkey=value\n");
        String after = new String(Files.readAllBytes(report), StandardCharsets.UTF_8);
        assertTrue(after.startsWith("existing report line"), "old content preserved");
        assertTrue(after.contains("[classification]"), "new section appended");
        assertTrue(after.endsWith("[classification]\nkey=value\n"), "append-only");
        assertTrue(Files.exists(dir.resolve("report.txt.bak")), "pre-append snapshot kept");
    }

    // ---------- restaurants.txt row format (real file, read-only) ----------

    @Test
    void restaurantsTxtWellFormed() throws IOException {
        Path real = Path.of("..", "data", "restaurants.txt");
        if (!Files.exists(real)) {
            real = Path.of("data", "restaurants.txt");
        }
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.exists(real), "restaurants.txt exported");
        try (BufferedReader r = new BufferedReader(new FileReader(real.toFile()))) {
            String schemaLine = r.readLine(); // #schema=... (contains pipes!)
            assertTrue(schemaLine != null && schemaLine.startsWith("#schema=restaurants.v2"));
            String header = r.readLine();     // the real column header
            String line = r.readLine();       // first data row
            assertTrue(header != null && header.startsWith("restaurantId"));
            assertTrue(line != null, "at least one data row");
            int headerCols = header.split("\\|", -1).length;
            String[] f = line.split("\\|", -1);
            assertEquals(headerCols, f.length, "row matches the header column count");
            assertFalse(f[0].isEmpty(), "restaurantId never empty");
            assertFalse(f[3].isEmpty(), "name never empty");
            assertTrue("Z99".equals(f[11]) || f[11].matches("^Z\\d{2,3}$"),
                    "zoneId is Z99 or a two- or three-digit zone ID");
            assertTrue("true".equals(f[19]) || "false".equals(f[19]),
                    "priceKnown is a literal boolean");
            if ("true".equals(f[19])) {
                assertTrue(new BigDecimal(f[20]).compareTo(new BigDecimal(f[21])) <= 0,
                        "minimum price does not exceed maximum price");
                assertFalse(f[22].isBlank(), "known price has a basis");
                assertFalse(f[24].isBlank(), "known price has a source");
            } else {
                assertTrue(f[20].isEmpty() && f[21].isEmpty() && f[22].isEmpty()
                        && f[24].isEmpty() && f[25].isEmpty(),
                        "unknown price has empty bounds, basis, source and check date");
            }
            assertEquals("PX", f[23], "priceBandIds=PX");
            assertEquals("ACTIVE", f[28], "status ACTIVE");
        }
    }

    @Test
    void restaurantsTxtColumnCountMatchesHeader() throws IOException {
        Path real = Path.of("..", "data", "restaurants.txt");
        if (!Files.exists(real)) {
            real = Path.of("data", "restaurants.txt");
        }
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.exists(real), "restaurants.txt exported");
        try (BufferedReader r = new BufferedReader(new FileReader(real.toFile()))) {
            r.readLine(); // #schema line (contains pipes - not the header)
            String header = r.readLine();
            int headerCols = header.split("\\|", -1).length;
            assertEquals(37, headerCols, "plan Section 20 base (32) + 4 v2 evidence + nameHints");
            String line;
            int rows = 0;
            while ((line = r.readLine()) != null) {
                if (line.trim().isEmpty()) {
                    continue;
                }
                assertEquals(headerCols, line.split("\\|", -1).length,
                        "every row matches the header column count");
                rows++;
            }
            assertEquals(2248, rows, "2,248 outlets exported");
        }
    }
}
