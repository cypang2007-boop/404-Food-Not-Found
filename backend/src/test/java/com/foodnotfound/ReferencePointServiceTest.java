package com.foodnotfound;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.foodnotfound.exception.DatasetException;
import com.foodnotfound.model.ReferencePoint;
import com.foodnotfound.service.ReferencePointService;
import com.foodnotfound.util.GeographyUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Phase 1 tests for ReferencePointService (plan Sections 10.3-10.4). */
class ReferencePointServiceTest {

    private static final String HEADER =
            "#schema=reference_points.v1|checkedAt=2026-11-29|source=test\n"
            + "originId|name|lat|lon|type|role|radiusKm|enabled|source|coordMethod|status|checkedAt|accessNote\n";

    private static String row(String id, String name, double lat, double lon,
                              String role, boolean enabled) {
        return id + "|" + name + "|" + lat + "|" + lon + "|MAIN_GATE|" + role
                + "|5|" + enabled + "|test|NODE|OSM_SUPPORTED|2026-11-29|\n";
    }

    private static Path write(@TempDir Path dir, String content) throws IOException {
        Path p = dir.resolve("points_test.txt");
        try (BufferedWriter w = Files.newBufferedWriter(p, StandardCharsets.UTF_8)) {
            w.write(content);
        }
        return p;
    }

    @Test
    void loadsThreePoints_noHardcodedCount(@TempDir Path dir) throws IOException {
        Path p = write(dir, HEADER
                + row("T01", "One", 3.10, 101.60, "BOUNDARY_AND_ORIGIN", true)
                + row("T02", "Two", 3.12, 101.62, "BOUNDARY_AND_ORIGIN", true)
                + row("T03", "Three", 3.14, 101.64, "BOUNDARY_AND_ORIGIN", true));
        ReferencePointService s = new ReferencePointService();
        s.load(p.toString());
        assertEquals(3, s.getPointCount(), "count comes from the file, not a constant");
        assertEquals(3, s.getCoverageOrigins().length);
    }

    @Test
    void disabledPointIgnored(@TempDir Path dir) throws IOException {
        Path p = write(dir, HEADER
                + row("T01", "On", 3.10, 101.60, "BOUNDARY_AND_ORIGIN", true)
                + row("T02", "Off", 3.12, 101.62, "BOUNDARY_AND_ORIGIN", false));
        ReferencePointService s = new ReferencePointService();
        s.load(p.toString());
        assertEquals(2, s.getPointCount(), "disabled row is still loaded");
        assertEquals(1, s.getCoverageOrigins().length, "disabled point is not a coverage origin");
    }

    @Test
    void originOnlyUsedByNearestButNotCoverage(@TempDir Path dir) throws IOException {
        Path p = write(dir, HEADER
                + row("T01", "Cov", 3.10, 101.60, "BOUNDARY_AND_ORIGIN", true)
                + row("T02", "OriginOnly", 3.11, 101.61, "ORIGIN_ONLY", true));
        ReferencePointService s = new ReferencePointService();
        s.load(p.toString());
        assertEquals(1, s.getCoverageOrigins().length, "ORIGIN_ONLY is not a coverage origin");
        // Query next to the ORIGIN_ONLY point: nearestOrigin must still find it.
        ReferencePointService.NearestOriginResult r =
                s.nearestOrigin(3.11, 101.61, 0);
        assertEquals("T02", r.suggestedOriginId);
    }

    @Test
    void nearestOriginOnOwnCoordinatesReturnsThatPoint(@TempDir Path dir) throws IOException {
        Path p = write(dir, HEADER
                + row("T01", "A", 3.1188943, 101.6389443, "BOUNDARY_AND_ORIGIN", true)
                + row("T02", "B", 3.1202122, 101.6462188, "BOUNDARY_AND_ORIGIN", true));
        ReferencePointService s = new ReferencePointService();
        s.load(p.toString());
        ReferencePointService.NearestOriginResult r1 = s.nearestOrigin(3.1188943, 101.6389443, 0);
        assertEquals("T01", r1.suggestedOriginId);
        assertEquals(0.0, r1.distanceKm, 1e-9);
        ReferencePointService.NearestOriginResult r2 = s.nearestOrigin(3.1202122, 101.6462188, 0);
        assertEquals("T02", r2.suggestedOriginId);
    }

    @Test
    void fiveKmNorthOfG06InRange_fivePointOneKmBeyondNot(@TempDir Path dir) throws IOException {
        // Real G06 coordinates (reference_points.txt), 5 km radius rule.
        double g06Lat = 3.1188943, g06Lon = 101.6389443;
        Path p = write(dir, HEADER
                + row("G06", "KK13 entrance", g06Lat, g06Lon, "BOUNDARY_AND_ORIGIN", true));
        ReferencePointService s = new ReferencePointService();
        s.load(p.toString());
        // A point 4.999 km due north (1 degree lat = 111.19 km per the spec).
        double insideLat = g06Lat + 4.999 / 111.19;
        ReferencePointService.NearestOriginResult rIn = s.nearestOrigin(insideLat, g06Lon, 0);
        // farFromCampus (D8) means "more than 3 km from every origin": true here
        // even though the point is still inside the 5 km union.
        assertTrue(rIn.farFromCampus, "4.999 km is beyond the 3 km far-from-campus threshold");
        assertTrue(rIn.distanceKm <= 5.0 + 1e-9, "still within the 5 km union");
        // The outermost origin in this direction is G06 itself; a point 5.001 km
        // north of it is beyond every origin.
        double outsideLat = g06Lat + 5.001 / 111.19;
        ReferencePointService.NearestOriginResult rOut = s.nearestOrigin(outsideLat, g06Lon, 0);
        // Raw haversine (the result's distanceKm is rounded to 0.1 km, so 5.001
        // would display as 5.0): check the raw geometry, plus the reported value.
        double raw = GeographyUtils.haversineKm(outsideLat, g06Lon, g06Lat, g06Lon);
        assertTrue(raw > 5.0, "5.001 km exceeds the 5 km union (raw " + raw + ")");
        assertTrue(rOut.distanceKm >= 5.0);
    }

    @Test
    void uncertainWhenAccuracyHighOrNearTie(@TempDir Path dir) throws IOException {
        Path p = write(dir, HEADER
                + row("T01", "A", 3.100000, 101.600000, "BOUNDARY_AND_ORIGIN", true)
                + row("T02", "B", 3.100500, 101.600000, "BOUNDARY_AND_ORIGIN", true));
        ReferencePointService s = new ReferencePointService();
        s.load(p.toString());
        // accuracy > 150 m -> uncertain
        assertTrue(s.nearestOrigin(3.1000, 101.6000, 200).uncertain);
        // T01 and T02 are ~55 m apart: from a point near T01 the top-2 gap is tiny.
        assertTrue(s.nearestOrigin(3.10005, 101.6000, 0).uncertain, "near-tie is uncertain");
    }

    @Test
    void emptyFileThrowsDatasetException(@TempDir Path dir) throws IOException {
        Path p = write(dir, HEADER);
        ReferencePointService s = new ReferencePointService();
        assertThrows(DatasetException.class, () -> s.load(p.toString()));
    }

    @Test
    void badLineSkippedGoodLinesKept(@TempDir Path dir) throws IOException {
        Path p = write(dir, HEADER
                + "GARBAGE LINE WITHOUT ENOUGH COLUMNS\n"
                + row("T01", "A", 3.10, 101.60, "BOUNDARY_AND_ORIGIN", true));
        ReferencePointService s = new ReferencePointService();
        s.load(p.toString());
        assertEquals(1, s.getPointCount());
        // Only the garbage line counts: 1 skipped (header is not counted).
        assertEquals(1, s.getSkippedLines());
    }

    @Test
    void headerRowSkippedWithoutCounting(@TempDir Path dir) throws IOException {
        // A clean file (header + rows only) must report 0 skipped lines.
        Path p = write(dir, HEADER
                + row("T01", "A", 3.10, 101.60, "BOUNDARY_AND_ORIGIN", true)
                + row("T02", "B", 3.12, 101.62, "BOUNDARY_AND_ORIGIN", true));
        ReferencePointService s = new ReferencePointService();
        s.load(p.toString());
        assertEquals(2, s.getPointCount(), "both data rows loaded");
        assertEquals(0, s.getSkippedLines(), "header row is skipped, not counted as bad");
    }

    @Test
    void realReferencePointsFileHasSevenPoints() {
        // Integration check against the real file at the repo root (tests run in backend/).
        Path real = Path.of("..", "data", "reference_points.txt");
        if (!Files.exists(real)) {
            real = Path.of("data", "reference_points.txt");
        }
        ReferencePointService s = new ReferencePointService();
        s.load(real.toString());
        assertEquals(7, s.getPointCount());
        assertEquals(7, s.getCoverageOrigins().length);
        assertEquals(0, s.getSkippedLines(), "real file must load with zero skipped lines");
        for (ReferencePoint rp : s.getCoverageOrigins()) {
            assertTrue(rp.getRadiusKm() == 5.0);
        }
    }

    @Test
    void copyConstructorToStringEquals() {
        ReferencePoint g06 = new ReferencePoint("G06", "KK13 entrance", 3.1188943, 101.6389443,
                "COLLEGE_ENTRANCE", "BOUNDARY_AND_ORIGIN", 5, true,
                "osm node/7241062109", "NODE", "OSM_SUPPORTED", "2026-11-29",
                "private; outbound one-way candidate");
        // Copy constructor: equal values, distinct object.
        ReferencePoint copy = new ReferencePoint(g06);
        assertTrue(copy.equals(g06), "copy equals original");
        assertTrue(copy != g06, "copy is a distinct object");
        assertTrue(g06.equals(g06), "equals is reflexive");
        assertFalse(g06.equals(null), "equals(null) is false");
        assertFalse(g06.equals("G06"), "equals against another type is false");
        // Identity is originId + coordinates, not the display name.
        ReferencePoint renamed = new ReferencePoint("G06", "Renamed", 3.1188943, 101.6389443,
                "COLLEGE_ENTRANCE", "BOUNDARY_AND_ORIGIN", 5, true,
                "osm node/7241062109", "NODE", "OSM_SUPPORTED", "2026-11-29", "");
        assertTrue(g06.equals(renamed), "same id + coords are equal despite different names");
        ReferencePoint other = new ReferencePoint("G07", "KK9 entrance", 3.1202122, 101.6462188,
                "COLLEGE_ENTRANCE", "BOUNDARY_AND_ORIGIN", 5, true,
                "osm node/10157359277", "NODE", "OSM_SUPPORTED", "2026-11-29", "");
        assertFalse(g06.equals(other), "different origins are not equal");
        // toString mentions the id and name (human-readable summary).
        assertTrue(g06.toString().contains("G06"));
        assertTrue(g06.toString().contains("KK13 entrance"));
    }
}
