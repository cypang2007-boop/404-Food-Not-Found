package com.foodnotfound;

import org.junit.jupiter.api.Test;

import com.foodnotfound.util.TextNormalizer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Phase 3b tests for TextNormalizer (plan Section 11.2). */
class TextNormalizerTest {

    @Test
    void restoranAliAndAliRestaurantNormalizeEqual() {
        String a = TextNormalizer.normalize("Restoran Ali");
        String b = TextNormalizer.normalize("Ali Restaurant");
        assertEquals("ali", a);
        assertEquals("ali", b, "\"Restoran Ali\" and \"Ali Restaurant\" are one shop");
    }

    @Test
    void kedaiMakanAndCafeAndSdnBhdStripped() {
        assertEquals("makan", TextNormalizer.normalize("Kedai Makan Makan"));
        assertEquals("kopi", TextNormalizer.normalize("Kafe Kopi"));
        assertEquals("kopi", TextNormalizer.normalize("Cafe Kopi"));
        assertEquals("kopi", TextNormalizer.normalize("Café Kopi"));
        assertEquals("ali", TextNormalizer.normalize("Ali Sdn Bhd"));
        assertEquals("warung", TextNormalizer.normalize("Warung Enterprise"));
    }

    @Test
    void punctuationRemovedAndSpacesCollapsed() {
        // Punctuation becomes spaces; runs of spaces collapse; trim.
        assertEquals("mamak ali s corner", TextNormalizer.normalize("  Mamak-Ali's   Corner!!  "));
        assertEquals("nasi kandar pj", TextNormalizer.normalize("Nasi.Kandar,   PJ?"));
        assertEquals("a b c", TextNormalizer.normalize("a—b\tc"));
    }

    @Test
    void nullAndEmptyNormalizeToEmpty() {
        assertEquals("", TextNormalizer.normalize(null));
        assertEquals("", TextNormalizer.normalize("   "));
        assertEquals("", TextNormalizer.normalize("!!!"));
    }

    @Test
    void fillerWordOnlyInParenthesesStillStripped() {
        // The word "restaurant" alone normalizes away completely.
        assertEquals("", TextNormalizer.normalize("Restaurant"));
        assertEquals("", TextNormalizer.normalize("Restoran"));
    }

    @Test
    void levenshteinKnownValues() {
        assertEquals(0, TextNormalizer.levenshtein("ali", "ali"));
        assertEquals(3, TextNormalizer.levenshtein("ali", ""));
        assertEquals(3, TextNormalizer.levenshtein("", "ali"));
        assertEquals(3, TextNormalizer.levenshtein("kitten", "sitting"));
        // flaw -> lawn: two substitutions (f->l, w->n).
        assertEquals(2, TextNormalizer.levenshtein("flaw", "lawn"));
        // gumbo -> gambol: insert 'a' and 'l'.
        assertEquals(2, TextNormalizer.levenshtein("gumbo", "gambol"));
    }

    @Test
    void similarityBounds() {
        assertEquals(1.0, TextNormalizer.similarity("ali", "ali"), 1e-9);
        assertEquals(0.0, TextNormalizer.similarity("", "ali"), 1e-9);
        assertEquals(1.0, TextNormalizer.similarity("", ""), 1e-9);
        // kitten vs sitting: 3 edits / 7 chars -> 4/7.
        assertEquals(4.0 / 7.0, TextNormalizer.similarity("kitten", "sitting"), 1e-9);
    }

    @Test
    void similarNamesAboveThreshold() {
        // Two spellings of one shop: similarity >= 0.8.
        double sim = TextNormalizer.similarity("restoran nasi kandar", "restoran nasi kandaar");
        assertTrue(sim >= 0.8, "similarity " + sim);
    }
}
