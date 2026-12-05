package com.foodnotfound;

import org.junit.jupiter.api.Test;

import com.foodnotfound.pipeline.OsmCandidate;
import com.foodnotfound.util.RestaurantSorter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Phase 3b tests for the hand-written stable merge sort. */
class RestaurantSorterTest {

    /** Candidate whose osmKey is built from the given key string. */
    private static OsmCandidate tagged(String key, double lat, String name, int tag) {
        String type = key.substring(0, key.indexOf(':'));
        long id = Long.parseLong(key.substring(key.indexOf(':') + 1));
        OsmCandidate c = new OsmCandidate(type, id, lat, 101.6,
                OsmCandidate.COORD_BASIS_NODE, name, "", "", "restaurant", "", "", "", "",
                "", "", "", "");
        return c;
    }

    @Test
    void emptyArraySortsToEmpty() {
        OsmCandidate[] items = new OsmCandidate[0];
        RestaurantSorter.mergeSort(items, 0, RestaurantSorter.SORT_LATITUDE);
        assertEquals(0, items.length);
    }

    @Test
    void singleElementStays() {
        OsmCandidate[] items = {tagged("node:1", 3.1, "Solo", 1)};
        RestaurantSorter.mergeSort(items, 1, RestaurantSorter.SORT_LATITUDE);
        assertEquals("node:1", items[0].osmKey());
    }

    @Test
    void sortByLatitudeAscends() {
        OsmCandidate[] items = {
                tagged("node:3", 3.30, "C", 3),
                tagged("node:1", 3.10, "A", 1),
                tagged("node:2", 3.20, "B", 2)
        };
        RestaurantSorter.mergeSort(items, 3, RestaurantSorter.SORT_LATITUDE);
        assertEquals("node:1", items[0].osmKey());
        assertEquals("node:2", items[1].osmKey());
        assertEquals("node:3", items[2].osmKey());
    }

    @Test
    void sortByOsmKeyAndName() {
        OsmCandidate[] byKey = {
                tagged("node:99", 3.1, "A", 9),
                tagged("node:10", 3.1, "B", 10),
                tagged("node:2", 3.1, "C", 2)
        };
        RestaurantSorter.mergeSort(byKey, 3, RestaurantSorter.SORT_OSM_KEY);
        // String order: "node:10" < "node:2" < "node:99" (lexicographic).
        assertEquals("node:10", byKey[0].osmKey());
        assertEquals("node:2", byKey[1].osmKey());
        assertEquals("node:99", byKey[2].osmKey());

        OsmCandidate[] byName = {
                tagged("node:1", 3.1, "zeta", 1),
                tagged("node:2", 3.1, "Alpha", 2),
                tagged("node:3", 3.1, "mid", 3)
        };
        RestaurantSorter.mergeSort(byName, 3, RestaurantSorter.SORT_NAME);
        assertEquals("Alpha", byName[0].getName());
        assertEquals("mid", byName[1].getName());
        assertEquals("zeta", byName[2].getName());
    }

    @Test
    void mergeSortIsStable() {
        // 8 entries with EQUAL latitudes but distinct insertion order (tag 0..7).
        // A stable sort must keep exactly this order.
        OsmCandidate[] items = new OsmCandidate[8];
        for (int i = 0; i < 8; i++) {
            items[i] = tagged("node:" + (100 + i), 3.10, "same", 100 + i);
        }
        RestaurantSorter.mergeSort(items, 8, RestaurantSorter.SORT_LATITUDE);
        for (int i = 0; i < 8; i++) {
            assertEquals("node:" + (100 + i), items[i].osmKey(),
                    "equal keys keep original order (stability) at " + i);
        }
    }

    @Test
    void stabilityWithMixedEqualAndDistinct() {
        // 3.10 (first), 3.00, 3.10 (second), 3.20: the two 3.10 rows must stay
        // in insertion order across the recursion.
        OsmCandidate[] items = {
                tagged("node:1", 3.10, "first-ten", 1),
                tagged("node:2", 3.00, "zero", 2),
                tagged("node:3", 3.10, "second-ten", 3),
                tagged("node:4", 3.20, "twenty", 4)
        };
        RestaurantSorter.mergeSort(items, 4, RestaurantSorter.SORT_LATITUDE);
        assertEquals("node:2", items[0].osmKey());
        assertEquals("node:1", items[1].osmKey(), "first 3.10 before the second (stable)");
        assertEquals("node:3", items[2].osmKey());
        assertEquals("node:4", items[3].osmKey());
    }

    @Test
    void sortsLargeShuffledArrayCorrectly() {
        // Deterministic pseudo-shuffle (no Collections): stride pattern.
        int n = 257; // odd size exercises uneven splits
        OsmCandidate[] items = new OsmCandidate[n];
        for (int i = 0; i < n; i++) {
            double lat = ((i * 37) % n) / 100.0; // pseudo-random permutation
            items[i] = tagged("node:" + i, lat, "n" + i, i);
        }
        RestaurantSorter.mergeSort(items, n, RestaurantSorter.SORT_LATITUDE);
        for (int i = 1; i < n; i++) {
            assertTrue(items[i - 1].getLat() <= items[i].getLat(), "ascending at " + i);
        }
    }
}
