package com.foodnotfound;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.foodnotfound.pipeline.Deduplicator;
import com.foodnotfound.pipeline.OsmCandidate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Phase 3b tests for the Deduplicator (plan Section 11), small fixtures. */
class DeduplicatorTest {

    private Path settings(@TempDir Path dir) throws IOException {
        return write(dir, "autoMergeM=25\ncandidateM=30\nsimilarity=0.8\n");
    }

    private Path write(Path dir, String content) throws IOException {
        Path p = dir.resolve("settings.txt");
        try (BufferedWriter w = Files.newBufferedWriter(p, StandardCharsets.UTF_8)) {
            w.write(content);
        }
        return p;
    }

    private static OsmCandidate node(String key, double lat, double lon, String name, String amenity, String brand) {
        long id = Long.parseLong(key.substring(key.indexOf(':') + 1));
        String type = key.substring(0, key.indexOf(':'));
        return new OsmCandidate(type, id, lat, lon, OsmCandidate.COORD_BASIS_NODE,
                name, "", brand, amenity, "", "", "", "", "", "", "", "");
    }

    private static OsmCandidate way(String key, double lat, double lon, String name, String brand) {
        long id = Long.parseLong(key.substring(key.indexOf(':') + 1));
        return new OsmCandidate("way", id, lat, lon, OsmCandidate.COORD_BASIS_WAY_CENTRE,
                name, "", brand, "restaurant", "", "", "", "", "", "", "", "");
    }

    private Deduplicator.DedupedCandidate[] run(Deduplicator d, OsmCandidate[] in) {
        Deduplicator.DuplicatePair[] pairs = new Deduplicator.DuplicatePair[in.length];
        int[] pairCount = {0};
        return d.dedup(in, in.length, pairs, pairCount);
    }

    @Test
    void sameOsmKeyTwiceKeepsOne(@TempDir Path dir) throws IOException {
        Deduplicator d = new Deduplicator(settings(dir).toString(), null);
        OsmCandidate[] in = {
                node("node:100", 3.10, 101.60, "Ali", "restaurant", ""),
                node("node:100", 3.10, 101.60, "Ali", "restaurant", "")
        };
        Deduplicator.DedupedCandidate[] out = run(d, in);
        assertEquals(1, out.length, "Stage A drops the exact osmKey duplicate");
        assertEquals(1, d.getExactOsmDuplicates());
    }

    @Test
    void restoranAliNodeAndAliRestaurantWayMergeAuto(@TempDir Path dir) throws IOException {
        // "Restoran Ali" (node) and "Ali Restaurant" (way) 10 m apart: normalized
        // names equal, distance <= 25 m -> AUTO_MERGE, NODE coordinates kept.
        Deduplicator d = new Deduplicator(settings(dir).toString(), null);
        OsmCandidate aliNode = node("node:200", 3.1000, 101.6000, "Restoran Ali", "restaurant", "");
        OsmCandidate aliWay = way("way:300", 3.1000, 101.6001, "Ali Restaurant", "");
        OsmCandidate[] in = {aliNode, aliWay};
        Deduplicator.DedupedCandidate[] out = run(d, in);
        assertEquals(1, out.length, "the two spellings are one outlet");
        assertEquals(1, d.getAutoMerged());
        // The node's coordinates win (10 m apart, node = exact survey point).
        assertEquals(OsmCandidate.COORD_BASIS_NODE, out[0].candidate.getCoordBasis());
        // The way's key is recorded as an alias.
        assertEquals("way:300", out[0].aliasesJoined());
    }

    @Test
    void similarNames28mAreFlaggedBothKept(@TempDir Path dir) throws IOException {
        // 28 m apart: beyond autoMergeM(25) but within candidateM(30), with
        // similar (but not equal) names -> DUPLICATE_CANDIDATE, both kept.
        Deduplicator d = new Deduplicator(settings(dir).toString(), null);
        // 28 m east: 0.00025 deg lon at lat 3.1 (~27.9 m).
        OsmCandidate[] in = {
                node("node:400", 3.1000, 101.6000, "Restoran Nasi Kandar", "restaurant", ""),
                node("node:401", 3.1000, 101.60025, "Restoran Nasi Kandar 2", "restaurant", "")
        };
        Deduplicator.DuplicatePair[] pairs = new Deduplicator.DuplicatePair[2];
        int[] pairCount = {0};
        Deduplicator.DedupedCandidate[] out = d.dedup(in, in.length, pairs, pairCount);
        assertEquals(2, out.length, "both stay searchable pending human review");
        assertEquals(1, pairCount[0], "one pair flagged");
        assertEquals(1, d.getDuplicateCandidatesFlagged());
        assertTrue(pairs[0].nameA.contains("Nasi Kandar"));
    }

    @Test
    void sameBrand400mApartStaySeparate(@TempDir Path dir) throws IOException {
        Deduplicator d = new Deduplicator(settings(dir).toString(), null);
        // 400 m apart, same brand, same name -> branches, never merged.
        OsmCandidate[] in = {
                node("node:500", 3.1000, 101.6000, "Kopi Kenangan", "cafe", "Kopi Kenangan"),
                node("node:501", 3.1036, 101.6000, "Kopi Kenangan", "cafe", "Kopi Kenangan")
        };
        Deduplicator.DedupedCandidate[] out = run(d, in);
        assertEquals(2, out.length, "same brand, far apart: two branches");
        assertEquals(0, d.getAutoMerged());
    }

    @Test
    void foodCourtAndStallNeverMerged(@TempDir Path dir) throws IOException {
        Deduplicator d = new Deduplicator(settings(dir).toString(), null);
        // A stall 5 m inside a food court with the same name: never merged.
        OsmCandidate[] in = {
                node("node:600", 3.1000, 101.6000, "Medan Selera", "food_court", ""),
                node("node:601", 3.10005, 101.6000, "Medan Selera", "fast_food", "")
        };
        Deduplicator.DedupedCandidate[] out = run(d, in);
        assertEquals(2, out.length, "food court and stall are separate records");
        assertEquals(0, d.getAutoMerged());
    }

    @Test
    void mergeDecisionAppliedOnRebuild(@TempDir Path dir) throws IOException {
        // A human MERGE decision for a flagged pair joins them on rebuild.
        Path decisions = dir.resolve("decisions.txt");
        try (BufferedWriter w = Files.newBufferedWriter(decisions, StandardCharsets.UTF_8)) {
            w.write("osmKeyA|osmKeyB|decision|evidence|checkedAt|checkedBy\n");
            w.write("node:400|node:401|MERGE|same outlet checked on map|2026-11-30|TEST\n");
        }
        Deduplicator d = new Deduplicator(settings(dir).toString(), decisions.toString());
        OsmCandidate[] in = {
                node("node:400", 3.1000, 101.6000, "Restoran Nasi Kandar", "restaurant", ""),
                node("node:401", 3.1000, 101.60025, "Restoran Nasi Kandar 2", "restaurant", "")
        };
        Deduplicator.DedupedCandidate[] out = run(d, in);
        assertEquals(1, out.length, "MERGE decision joins the flagged pair");
        assertEquals(1, d.getAutoMerged());
        assertEquals("node:401", out[0].aliasesJoined());
    }

    @Test
    void keepBothDecisionLeavesBoth(@TempDir Path dir) throws IOException {
        Path decisions = dir.resolve("decisions.txt");
        try (BufferedWriter w = Files.newBufferedWriter(decisions, StandardCharsets.UTF_8)) {
            w.write("osmKeyA|osmKeyB|decision|evidence|checkedAt|checkedBy\n");
            w.write("node:400|node:401|KEEP_BOTH|different outlets|2026-11-30|TEST\n");
        }
        Deduplicator d = new Deduplicator(settings(dir).toString(), decisions.toString());
        OsmCandidate[] in = {
                node("node:400", 3.1000, 101.6000, "Restoran Nasi Kandar", "restaurant", ""),
                node("node:401", 3.1000, 101.60025, "Restoran Nasi Kandar 2", "restaurant", "")
        };
        Deduplicator.DedupedCandidate[] out = run(d, in);
        assertEquals(2, out.length, "KEEP_BOTH leaves both records");
    }

    @Test
    void distinctNamesNearEachOtherAreLeftAlone(@TempDir Path dir) throws IOException {
        Deduplicator d = new Deduplicator(settings(dir).toString(), null);
        OsmCandidate[] in = {
                node("node:700", 3.1000, 101.6000, "Nasi Lemak Wan", "restaurant", ""),
                node("node:701", 3.10005, 101.6000, "Char Kuey Teow Ah Hock", "restaurant", "")
        };
        Deduplicator.DedupedCandidate[] out = run(d, in);
        assertEquals(2, out.length, "different shops next door to each other");
        assertEquals(0, d.getAutoMerged());
        assertEquals(0, d.getDuplicateCandidatesFlagged());
    }

    @Test
    void missingSettingsFileThrows(@TempDir Path dir) {
        try {
            new Deduplicator(dir.resolve("nope.txt").toString(), null);
            org.junit.jupiter.api.Assertions.fail("DatasetException expected");
        } catch (com.foodnotfound.exception.DatasetException expected) {
            // expected: thresholds must come from the file, never defaults
        }
    }
}
