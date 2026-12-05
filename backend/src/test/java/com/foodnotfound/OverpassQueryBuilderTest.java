package com.foodnotfound;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.foodnotfound.model.ReferencePoint;
import com.foodnotfound.pipeline.OverpassQueryBuilder;
import com.foodnotfound.service.ReferencePointService;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Phase 2 tests for OverpassQueryBuilder (plan Section 9.2). No network: the
 * builder only produces query text.
 */
class OverpassQueryBuilderTest {

    private static ReferencePoint point(String id, double lat, double lon, String role,
                                        String type, boolean enabled, double radiusKm) {
        return new ReferencePoint(id, "Test " + id, lat, lon, type, role, radiusKm, enabled,
                "test", "NODE", "OSM_SUPPORTED", "2026-11-29", "");
    }

    /** Count occurrences of a substring (simple loop, no streams). */
    private static int countOccurrences(String haystack, String needle) {
        int count = 0;
        int pos = 0;
        while (true) {
            int idx = haystack.indexOf(needle, pos);
            if (idx < 0) {
                return count;
            }
            count++;
            pos = idx + needle.length();
        }
    }

    @Test
    void dataQueryHasThreeSelectorsPerCoverageOrigin() {
        ReferencePoint[] origins = {
                point("T01", 3.10, 101.60, "BOUNDARY_AND_ORIGIN", "MAIN_GATE", true, 5),
                point("T02", 3.12, 101.62, "BOUNDARY_AND_ORIGIN", "MAIN_GATE", true, 5)
        };
        String q = OverpassQueryBuilder.buildDataQuery(origins, 2, false);
        // 3 selectors per origin, each anchored by (around:...) with that origin's coords.
        assertEquals(6, countOccurrences(q, "(around:5000,3.1,101.6)") // T01 selectors
                + countOccurrences(q, "(around:5000,3.12,101.62)"), "3 selectors x 2 origins");
        assertEquals(2, countOccurrences(q, "nwr[\"amenity\"~\"^(restaurant|fast_food|cafe|food_court|ice_cream)$\"]"),
                "one amenity selector per origin");
        assertEquals(2, countOccurrences(q, "nwr[\"shop\"~\"^(bakery|pastry|ice_cream)$\"]"),
                "one shop selector per origin");
        assertEquals(2, countOccurrences(q, "nwr[\"cuisine\"~\"(^|;)bubble_tea(;|$)\"]"),
                "one cuisine selector per origin");
        assertTrue(q.endsWith("out center;"), "data query ends with out center;");
        assertTrue(q.contains("[out:csv("), "CSV output declaration");
        assertTrue(q.contains("[timeout:180]"), "timeout 180");
    }

    @Test
    void radiusComesFromOriginRadiusKmNotHardcoded() {
        // 5 km -> 5000 m; 3.25 km -> 3250 m proves radiusKm*1000 is used.
        ReferencePoint[] origins = {
                point("T01", 3.10, 101.60, "BOUNDARY_AND_ORIGIN", "MAIN_GATE", true, 5),
                point("T02", 3.20, 101.70, "BOUNDARY_AND_ORIGIN", "COLLEGE_ENTRANCE", true, 3.25)
        };
        String q = OverpassQueryBuilder.buildDataQuery(origins, 2, false);
        assertEquals(3, countOccurrences(q, "(around:5000,3.1,101.6)"), "5 km origin");
        assertEquals(3, countOccurrences(q, "(around:3250,3.2,101.7)"), "3.25 km origin");
    }

    @Test
    void threeOriginFileGivesThreeBlocks() throws IOException {
        // A reference-points file with 3 coverage origins (no hardcoded 7).
        Path p = tempPointsFile(3);
        ReferencePointService s = new ReferencePointService();
        s.load(p.toString());
        ReferencePoint[] origins = s.getCoverageOrigins();
        assertEquals(3, origins.length);
        String q = OverpassQueryBuilder.buildDataQuery(origins, origins.length, false);
        assertEquals(9, countOccurrences(q, "(around:"), "3 selectors x 3 origins");
    }

    @Test
    void originOnlyAndDisabledPointsAreExcluded() throws IOException {
        Path p = tempPointsFileWithMixedRoles();
        ReferencePointService s = new ReferencePointService();
        s.load(p.toString());
        ReferencePoint[] origins = s.getCoverageOrigins();
        // The file has 5 rows: 2 usable coverage origins, 1 ORIGIN_ONLY, 1 disabled, 1 MAIN_GATE disabled.
        assertEquals(2, origins.length, "only enabled BOUNDARY_AND_ORIGIN points count");
        String q = OverpassQueryBuilder.buildDataQuery(origins, origins.length, false);
        assertFalse(q.contains("3.99"), "ORIGIN_ONLY origin coordinates absent");
        assertFalse(q.contains("4.99"), "disabled origin coordinates absent");
    }

    @Test
    void excludeCompoundsFalseHasNoAreaText() {
        ReferencePoint[] origins = {point("T01", 3.10, 101.60, "BOUNDARY_AND_ORIGIN", "MAIN_GATE", true, 5)};
        String q = OverpassQueryBuilder.buildDataQuery(origins, 1, false);
        assertFalse(q.contains("area:"), "default OFF: no area subtraction");
        assertFalse(q.contains(".cand"), "no candidate-set rewriting");
    }

    @Test
    void excludeCompoundsTrueHasAllFourAreaIds() {
        ReferencePoint[] origins = {point("T01", 3.10, 101.60, "BOUNDARY_AND_ORIGIN", "MAIN_GATE", true, 5)};
        String q = OverpassQueryBuilder.buildDataQuery(origins, 1, true);
        assertTrue(q.contains("nwr.cand(area:3604046604);"), "UM area");
        assertTrue(q.contains("nwr.cand(area:3614114109);"), "KK13 area");
        assertTrue(q.contains("nwr.cand(area:3617087779);"), "KK9 area");
        assertTrue(q.contains("nwr.cand(area:3613327861);"), "UMMC area");
        assertTrue(q.contains("(.cand; - .inside;);"), "subtraction statement");
        assertTrue(q.endsWith("out center;"));
    }

    @Test
    void countQueryEndsWithOutCount() {
        ReferencePoint[] origins = {point("T01", 3.10, 101.60, "BOUNDARY_AND_ORIGIN", "MAIN_GATE", true, 5)};
        String q = OverpassQueryBuilder.buildCountQuery(origins, 1);
        assertTrue(q.endsWith("out count;"), "count query ends with out count;");
        assertTrue(q.contains("[out:json]"), "count query uses JSON output");
        assertFalse(q.contains("[out:csv"), "count query is not CSV");
    }

    // ---------- fixture helpers ----------

    private static final String HEADER =
            "#schema=reference_points.v1|checkedAt=2026-11-29|source=test\n"
            + "originId|name|lat|lon|type|role|radiusKm|enabled|source|coordMethod|status|checkedAt|accessNote\n";

    private static String row(String id, double lat, double lon, String type, String role, boolean enabled) {
        return id + "|Test " + id + "|" + lat + "|" + lon + "|" + type + "|" + role
                + "|5|" + enabled + "|test|NODE|OSM_SUPPORTED|2026-11-29|\n";
    }

    private Path tempPointsFile(int coverageCount) throws IOException {
        StringBuilder sb = new StringBuilder(HEADER);
        for (int i = 1; i <= coverageCount; i++) {
            sb.append(row("T0" + i, 3.10 + i * 0.01, 101.60 + i * 0.01, "MAIN_GATE",
                    "BOUNDARY_AND_ORIGIN", true));
        }
        return write(sb.toString());
    }

    private Path tempPointsFileWithMixedRoles() throws IOException {
        return write(HEADER
                + row("T01", 3.10, 101.60, "MAIN_GATE", "BOUNDARY_AND_ORIGIN", true)
                + row("T02", 3.20, 101.70, "COLLEGE_ENTRANCE", "BOUNDARY_AND_ORIGIN", true)
                + row("T03", 3.99, 101.99, "MAIN_GATE", "ORIGIN_ONLY", true)
                + row("T04", 4.99, 101.49, "MAIN_GATE", "BOUNDARY_AND_ORIGIN", false));
    }

    private Path write(String content) throws IOException {
        Path p = Files.createTempFile("phase2_points", ".txt");
        try (BufferedWriter w = Files.newBufferedWriter(p, StandardCharsets.UTF_8)) {
            w.write(content);
        }
        return p;
    }
}
