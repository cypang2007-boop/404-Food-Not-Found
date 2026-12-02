package com.foodnotfound;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.foodnotfound.model.DestinationZone;
import com.foodnotfound.pipeline.ZoneAssigner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Phase 3c tests for ZoneAssigner (plan Section 13). */
class ZoneAssignerTest {

    private static Path writeZones(Path dir, String content) throws IOException {
        Path p = dir.resolve("zones.txt");
        try (BufferedWriter w = Files.newBufferedWriter(p, StandardCharsets.UTF_8)) {
            w.write(content);
        }
        return p;
    }

    @Test
    void noZonesFileEverythingIsZ99(@TempDir Path dir) throws IOException {
        ZoneAssigner za = new ZoneAssigner(dir.resolve("missing.txt").toString());
        assertEquals("Z99", za.assign(3.10, 101.60));
        assertEquals(0, za.getZones().length);
    }

    @Test
    void placeholderOnlyZonesAreZ99(@TempDir Path dir) throws IOException {
        // The real data/destination_zones.txt today: only the Z99 placeholder
        // (plan Section 13 format: ZONE header line, then a separate END line).
        Path zones = writeZones(dir,
                "#schema=zones.v1\n"
                + "ZONE|Z99|Other / Unclassified Area|precedence=99|verified=false|source=placeholder|checkedAt=\n"
                + "END\n");
        ZoneAssigner za = new ZoneAssigner(zones.toString());
        assertEquals("Z99", za.assign(3.10, 101.60), "no polygon -> Z99");
        assertEquals(1, za.getZones().length);
    }

    @Test
    void pointInsideZoneIsAssigned(@TempDir Path dir) throws IOException {
        // Square around lat 3.10-3.12, lon 101.60-101.62.
        Path zones = writeZones(dir,
                "#schema=zones.v1\n"
                + "ZONE|Z_SS2|SS2|precedence=10|verified=false|source=test|checkedAt=\n"
                + "P|3.10,101.60\nP|3.10,101.62\nP|3.12,101.62\nP|3.12,101.60\n"
                + "END\n");
        ZoneAssigner za = new ZoneAssigner(zones.toString());
        assertEquals("Z_SS2", za.assign(3.11, 101.61), "inside the polygon");
        assertEquals("Z99", za.assign(3.20, 101.70), "outside -> Z99, never snapped");
    }

    @Test
    void lowerPrecedenceWinsOnOverlap(@TempDir Path dir) throws IOException {
        // Two overlapping squares: Z_A (precedence 10) and Z_B (precedence 5).
        Path zones = writeZones(dir,
                "#schema=zones.v1\n"
                + "ZONE|Z_A|Area A|precedence=10|verified=false|source=test|checkedAt=\n"
                + "P|3.10,101.60\nP|3.10,101.62\nP|3.12,101.62\nP|3.12,101.60\n"
                + "END\n"
                + "ZONE|Z_B|Area B|precedence=5|verified=false|source=test|checkedAt=\n"
                + "P|3.10,101.60\nP|3.10,101.62\nP|3.12,101.62\nP|3.12,101.60\n"
                + "END\n");
        ZoneAssigner za = new ZoneAssigner(zones.toString());
        assertEquals("Z_B", za.assign(3.11, 101.61), "precedence 5 beats 10");
    }

    @Test
    void neverSnapsToNearestZone(@TempDir Path dir) throws IOException {
        // A zone far from the point: the point stays Z99, not the nearest zone.
        Path zones = writeZones(dir,
                "#schema=zones.v1\n"
                + "ZONE|Z_SS2|SS2|precedence=10|verified=false|source=test|checkedAt=\n"
                + "P|3.10,101.60\nP|3.10,101.62\nP|3.12,101.62\nP|3.12,101.60\n"
                + "END\n");
        ZoneAssigner za = new ZoneAssigner(zones.toString());
        // 200 m north of the square: clearly nearest zone is Z_SS2 but the point
        // is NOT inside it -> Z99 (never snap).
        assertEquals("Z99", za.assign(3.1218, 101.61));
    }

    @Test
    void realZonesFileLoads() throws IOException {
        Path real = Path.of("..", "data", "destination_zones.txt");
        if (!Files.exists(real)) {
            real = Path.of("data", "destination_zones.txt");
        }
        assertTrue(Files.isRegularFile(real), "zones file present");
        ZoneAssigner za = new ZoneAssigner(real.toString());
        assertEquals("Z99", za.assign(0.0, 0.0), "far outside the study area falls back to Z99");

        int expectedZones = 0;
        int expectedVertices = 0;
        try (BufferedReader reader = Files.newBufferedReader(real)) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("ZONE|")) {
                    expectedZones++;
                } else if (line.startsWith("P|")) {
                    expectedVertices++;
                }
            }
        }
        DestinationZone[] zones = za.getZones();
        assertTrue(zones.length >= 1, "at least one zone is loaded");
        assertEquals(expectedZones, zones.length, "all zone headers are loaded");

        int loadedVertices = 0;
        DestinationZone firstInPrecedence = null;
        for (DestinationZone zone : zones) {
            loadedVertices += zone.getPointCount();
            // Choose the polygon that wins even if the test point is in an overlap.
            if (zone.hasPolygon() && (firstInPrecedence == null
                    || zone.getPrecedence() < firstInPrecedence.getPrecedence())) {
                firstInPrecedence = zone;
            }
        }
        assertEquals(expectedVertices, loadedVertices, "all polygon vertices are loaded");
        if (firstInPrecedence != null) {
            double[] point = interiorPoint(firstInPrecedence);
            assertEquals(firstInPrecedence.getZoneId(), za.assign(point[0], point[1]),
                    "point inside a polygon from the file resolves to that zone");
        } else {
            assertEquals(0, expectedVertices, "the placeholder dataset has no polygon to test");
            assertEquals("Z99", zones[0].getZoneId(), "the fallback row is loaded");
        }
    }

    /**
     * Precondition: the zone has a nondegenerate polygon.
     * Postcondition: returns a point between the first two crossings of a horizontal line.
     */
    private static double[] interiorPoint(DestinationZone zone) {
        double[] lat = zone.getPolyLat();
        double[] lon = zone.getPolyLon();
        int count = zone.getPointCount();
        double lowest = lat[0];
        for (int i = 1; i < count; i++) {
            lowest = Math.min(lowest, lat[i]);
        }
        double next = Double.POSITIVE_INFINITY;
        for (int i = 0; i < count; i++) {
            if (lat[i] > lowest) {
                next = Math.min(next, lat[i]);
            }
        }
        double probeLat = (lowest + next) / 2;
        // Between vertex latitudes, the first pair of crossings bounds an interior segment.
        double left = Double.POSITIVE_INFINITY;
        double right = Double.POSITIVE_INFINITY;
        for (int i = 0, j = count - 1; i < count; j = i++) {
            if ((lat[i] > probeLat) != (lat[j] > probeLat)) {
                double crossing = lon[i] + (probeLat - lat[i]) * (lon[j] - lon[i]) / (lat[j] - lat[i]);
                if (crossing < left) {
                    right = left;
                    left = crossing;
                } else {
                    right = Math.min(right, crossing);
                }
            }
        }
        assertTrue(left < right && Double.isFinite(right), "polygon has an interior segment");
        return new double[] {probeLat, (left + right) / 2};
    }
}
