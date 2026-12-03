package com.foodnotfound;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.foodnotfound.pipeline.Deduplicator.DedupedCandidate;
import com.foodnotfound.pipeline.OsmCandidate;
import com.foodnotfound.pipeline.RestaurantIdRegistry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Phase 3b tests for the permanent-ID registry (plan Section 12). These are
 * the most important tests of the phase: a wrong ID = Member 3's reviews on the
 * wrong restaurant.
 */
class RestaurantIdRegistryTest {

    private static final String TODAY = "2026-11-30";

    /** Wrap one candidate as a deduped survivor with no aliases. */
    private static DedupedCandidate survivor(OsmCandidate c) {
        return new DedupedCandidate(c, new String[0], 0);
    }

    private static OsmCandidate outlet(String key, double lat, double lon, String name) {
        String type = key.substring(0, key.indexOf(':'));
        long id = Long.parseLong(key.substring(key.indexOf(':') + 1));
        return new OsmCandidate(type, id, lat, lon, OsmCandidate.COORD_BASIS_NODE,
                name, "", "", "restaurant", "", "", "", "", "", "", "", "");
    }

    /** Assign IDs through a fresh registry in a temp dir; save + return ids. */
    private static String[] buildOnce(Path dir, OsmCandidate[] outlets) {
        RestaurantIdRegistry registry = new RestaurantIdRegistry(
                dir.resolve("registry.txt").toString(), TODAY, null);
        DedupedCandidate[] survivors = new DedupedCandidate[outlets.length];
        for (int i = 0; i < outlets.length; i++) {
            survivors[i] = survivor(outlets[i]);
        }
        String[] ids = registry.assignIds(survivors);
        registry.save();
        return ids;
    }

    /** Read the saved registry file as lines (skip schema/header). */
    private static String[] registryLines(Path dir) throws IOException {
        return Files.readAllLines(dir.resolve("registry.txt"), StandardCharsets.UTF_8)
                .toArray(new String[0]);
    }

    @Test
    void buildTwiceGivesIdenticalIds(@TempDir Path dir) throws IOException {
        OsmCandidate[] outlets = {
                outlet("node:10", 3.10, 101.60, "Ali"),
                outlet("node:20", 3.11, 101.61, "Bobby"),
                outlet("node:30", 3.12, 101.62, "Chong")
        };
        String[] first = buildOnce(dir, outlets);
        String[] second = buildOnce(dir, outlets);
        assertTrue(Arrays.equals(first, second), "IDs never change across rebuilds");
        // The second build reuses every ID (nothing new, nothing missing).
        String[] lines = registryLines(dir);
        assertEquals(3, dataRows(lines));
        // Every ID is R-style with 5 digits.
        for (String id : first) {
            assertTrue(id.matches("R\\d{5}"), "ID format: " + id);
        }
    }

    @Test
    void removedOutletBecomesMissingOthersUnchanged(@TempDir Path dir) throws IOException {
        OsmCandidate[] three = {
                outlet("node:10", 3.10, 101.60, "Ali"),
                outlet("node:20", 3.11, 101.61, "Bobby"),
                outlet("node:30", 3.12, 101.62, "Chong")
        };
        String[] idsThree = buildOnce(dir, three);
        // Rebuild without Bobby (node:20).
        OsmCandidate[] two = {three[0], three[2]};
        String[] idsTwo = buildOnce(dir, two);
        assertEquals(idsThree[0], idsTwo[0], "Ali keeps his ID");
        assertEquals(idsThree[2], idsTwo[1], "Chong keeps his ID");
        // Bobby's row is now MISSING_IN_SOURCE and still in the file.
        String bob = null;
        for (String line : registryLines(dir)) {
            if (line.startsWith("node:20|")) {
                bob = line;
            }
        }
        assertTrue(bob != null && bob.contains("MISSING_IN_SOURCE"),
                "Bobby's row kept forever, hidden: " + bob);
    }

    @Test
    void newOutletGetsNextIdOldUnchanged(@TempDir Path dir) throws IOException {
        OsmCandidate[] two = {
                outlet("node:10", 3.10, 101.60, "Ali"),
                outlet("node:20", 3.11, 101.61, "Bobby")
        };
        String[] idsTwo = buildOnce(dir, two);
        // Add Doris: her ID is the NEXT number, not a reused one.
        OsmCandidate[] three = {two[0], two[1], outlet("node:40", 3.13, 101.63, "Doris")};
        String[] idsThree = buildOnce(dir, three);
        assertEquals(idsTwo[0], idsThree[0]);
        assertEquals(idsTwo[1], idsThree[1]);
        int next = idNumber(idsThree[2]);
        // Strictly greater than both existing numbers (no reuse).
        assertTrue(next > idNumber(idsThree[0]) && next > idNumber(idsThree[1]));
        // Sequential from the highest: next == max + 1 (numbers 1,2 -> 3).
        int maxExisting = Math.max(idNumber(idsThree[0]), idNumber(idsThree[1]));
        assertEquals(maxExisting + 1, next, "nextId = highest existing + 1");
    }

    @Test
    void remappedOutletKeepsOldIdAndGainsAlias(@TempDir Path dir) throws IOException {
        // Build 1: Ali as node:10.
        OsmCandidate[] build1 = {outlet("node:10", 3.1000, 101.6000, "Ali Mamak")};
        String[] ids1 = buildOnce(dir, build1);
        // Build 2: the same outlet re-mapped as way:99, same name, 10 m away.
        // The previous candidates file provides the name/coords to re-identify.
        OsmCandidate remapped = new OsmCandidate("way", 99, 3.10005, 101.60005,
                OsmCandidate.COORD_BASIS_WAY_CENTRE, "Ali Mamak", "", "", "restaurant",
                "", "", "", "", "", "", "", "");
        writePrevCandidates(dir, ids1[0], "node:10", "Ali Mamak", 3.1000, 101.6000);
        RestaurantIdRegistry registry = new RestaurantIdRegistry(
                dir.resolve("registry.txt").toString(), TODAY,
                dir.resolve("prev.txt").toString());
        String[] ids2 = registry.assignIds(new DedupedCandidate[]{survivor(remapped)});
        registry.save();
        assertEquals(ids1[0], ids2[0], "re-mapped outlet keeps its old ID");
        // The new key is an alias row pointing at the same ID.
        boolean foundAlias = false;
        for (String line : registryLines(dir)) {
            if (line.startsWith("way:99|") && line.contains(ids1[0]) && line.contains("R")) {
                // aliasOf column (6th) must be the winner ID.
                String[] f = line.split("\\|", -1);
                if (f.length >= 6 && ids1[0].equals(f[5])) {
                    foundAlias = true;
                }
            }
        }
        assertTrue(foundAlias, "new osmKey is recorded as an alias of the old ID");
    }

    @Test
    void shuffledInputGivesIdenticalIds(@TempDir Path dir) {
        OsmCandidate[] ordered = {
                outlet("node:10", 3.10, 101.60, "Ali"),
                outlet("node:20", 3.11, 101.61, "Bobby"),
                outlet("node:30", 3.12, 101.62, "Chong"),
                outlet("node:40", 3.13, 101.63, "Doris"),
                outlet("node:50", 3.14, 101.64, "Ee")
        };
        String[] orderedIds = buildOnce(dir, ordered);
        // Reverse the input: every outlet must get the same ID.
        OsmCandidate[] reversed = new OsmCandidate[ordered.length];
        for (int i = 0; i < ordered.length; i++) {
            reversed[i] = ordered[ordered.length - 1 - i];
        }
        String[] reversedIds = buildOnce(dir, reversed);
        // Map key -> id for comparison (array order differs by design).
        for (int i = 0; i < ordered.length; i++) {
            String key = ordered[i].osmKey();
            String idOrdered = null;
            String idReversed = null;
            for (int j = 0; j < ordered.length; j++) {
                if (ordered[i].osmKey().equals(reversed[j].osmKey())) {
                    idReversed = reversedIds[j];
                }
            }
            idOrdered = orderedIds[i];
            assertEquals(idOrdered, idReversed,
                    "IDs do not depend on array position: " + key);
        }
    }

    @Test
    void missingIdNumberIsNeverReused(@TempDir Path dir) throws IOException {
        // Build three outlets -> R00001..R00003. Remove R00002's outlet, rebuild:
        // a NEW outlet must get R00004, never the vacated R00002.
        OsmCandidate[] three = {
                outlet("node:10", 3.10, 101.60, "Ali"),
                outlet("node:20", 3.11, 101.61, "Bobby"),
                outlet("node:30", 3.12, 101.62, "Chong")
        };
        String[] idsThree = buildOnce(dir, three);
        // Bobby's ID number, to check it is not reused.
        int bobNumber = idNumber(idsThree[1]);
        // Rebuild: Bobby gone, new outlet Doris arrives.
        OsmCandidate[] next = {three[0], three[2], outlet("node:40", 3.13, 101.63, "Doris")};
        String[] idsNext = buildOnce(dir, next);
        String dorisId = idsNext[2];
        assertNotEquals(bobNumber, idNumber(dorisId),
                "a vacated ID number is never reused for a different outlet");
        assertEquals(4, idNumber(dorisId), "Doris gets highest+1 (R00004)");
    }

    // ---------- helpers ----------

    private static int dataRows(String[] lines) {
        int n = 0;
        for (String line : lines) {
            if (!line.startsWith("#") && !line.startsWith("osmKey") && !line.isEmpty()) {
                n++;
            }
        }
        return n;
    }

    private static int idNumber(String id) {
        return Integer.parseInt(id.substring(1));
    }

    /** Write a minimal previous candidates_identified.txt for re-identification. */
    private static void writePrevCandidates(Path dir, String id, String key, String name,
                                            double lat, double lon) throws IOException {
        try (BufferedWriter w = Files.newBufferedWriter(dir.resolve("prev.txt"), StandardCharsets.UTF_8)) {
            w.write("#schema=candidates_identified.v1\n");
            w.write("restaurantId|osmKey|name|lat|lon|...\n");
            w.write(id + "|" + key + "|" + name + "|" + lat + "|" + lon + "|NODE|\n");
        }
    }
}
