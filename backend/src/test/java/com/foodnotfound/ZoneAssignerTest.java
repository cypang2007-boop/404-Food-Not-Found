package com.foodnotfound;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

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
    void realZonesFileLoads(@TempDir Path unused) {
        // Integration: the real data/destination_zones.txt (placeholder only).
        Path real = Path.of("..", "data", "destination_zones.txt");
        if (!Files.exists(real)) {
            real = Path.of("data", "destination_zones.txt");
        }
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.exists(real), "zones file present");
        ZoneAssigner za = new ZoneAssigner(real.toString());
        assertEquals("Z99", za.assign(3.1188943, 101.6389443), "no polygons defined yet");
        assertTrue(za.getZones().length >= 1, "the Z99 placeholder row is loaded");
    }
}
