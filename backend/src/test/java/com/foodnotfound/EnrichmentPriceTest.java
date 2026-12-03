package com.foodnotfound;

import org.junit.jupiter.api.Test;

import com.foodnotfound.model.MenuItem;
import com.foodnotfound.model.PriceProfile;
import com.foodnotfound.service.PriceBandClassifier;
import com.foodnotfound.service.PriceCalculator;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Enrichment foundation tests: price bands (sen) and the payable-price
 * formula (each charge on the LISTED price, half-up, never on each other).
 */
class EnrichmentPriceTest {

    // ---- bandFor (sen boundaries) ----

    @Test
    void bandBoundaries() {
        assertEquals("P1", PriceBandClassifier.bandFor(1000));
        assertEquals("P2", PriceBandClassifier.bandFor(1001));
        assertEquals("P2", PriceBandClassifier.bandFor(1500));
        assertEquals("P3", PriceBandClassifier.bandFor(1501));
        assertEquals("P3", PriceBandClassifier.bandFor(3000));
        assertEquals("P4", PriceBandClassifier.bandFor(3001));
        assertEquals("P4", PriceBandClassifier.bandFor(5000));
        assertEquals("P5", PriceBandClassifier.bandFor(5001));
        assertEquals("P3", PriceBandClassifier.bandFor(1550));
        assertEquals("P4", PriceBandClassifier.bandFor(3090));
        assertEquals("P5", PriceBandClassifier.bandFor(5050));
    }

    // ---- bandsForRange ----

    @Test
    void range800To2200CoversP1P2P3() {
        assertArrayEquals(new String[] {"P1", "P2", "P3"},
                PriceBandClassifier.bandsForRange(800, 2200));
    }

    @Test
    void singleBandRange() {
        assertArrayEquals(new String[] {"P1"}, PriceBandClassifier.bandsForRange(100, 900));
        assertArrayEquals(new String[] {"P5"}, PriceBandClassifier.bandsForRange(6000, 9000));
    }

    // ---- eligibility: drinks, promos, sharing never set bands ----

    private static MenuItem item(String dishId, String mealType, String portionClass,
                                 int priceSen, boolean promo, String servesPeople) {
        return new MenuItem("I-" + dishId + "-" + priceSen, "R00001", dishId, dishId, "",
                mealType, "Regular", portionClass, "LABELLED_ON_MENU", servesPeople,
                priceSen, promo, "", "OUTLET", "", "IN_PERSON_MENU", "", "", "2026-12-01", "T");
    }

    @Test
    void drinkOnlyYieldsPX() {
        MenuItem[] drinks = {item("D1", "DRINK", "STANDARD_SINGLE", 600, false, "")};
        assertArrayEquals(new String[] {"PX"}, PriceBandClassifier.rangeFromItems(drinks, 1));
    }

    @Test
    void promoOnlyYieldsPX() {
        MenuItem[] promos = {item("D1", "MAIN", "STANDARD_SINGLE", 800, true, "")};
        assertArrayEquals(new String[] {"PX"}, PriceBandClassifier.rangeFromItems(promos, 1));
    }

    @Test
    void sharedDishNotDivided() {
        // SHARED 4000 sen serving 4 people: not divided, not counted.
        MenuItem[] shared = {item("D1", "MAIN", "SHARING", 4000, false, "4")};
        assertArrayEquals(new String[] {"PX"}, PriceBandClassifier.rangeFromItems(shared, 1));
    }

    @Test
    void snackSharingAndStandardOnlyStandardCounts() {
        // S 500 SNACK_SIZE + R 900 STANDARD + L 2000 SHARING -> only 900 -> P1.
        MenuItem[] variants = {
                item("D1", "MAIN", "SNACK_SIZE", 500, false, ""),
                item("D1", "MAIN", "STANDARD_SINGLE", 900, false, ""),
                item("D1", "MAIN", "SHARING", 2000, false, "2")};
        assertArrayEquals(new String[] {"P1"}, PriceBandClassifier.rangeFromItems(variants, 3));
    }

    @Test
    void cheapestStandardVariantPerDishSetsTheBand() {
        // Two dishes: D1 standard 800, D1 standard 1200 (same dish: 800 wins);
        // D2 standard 1600. Range = 800-1600 -> P1, P2, P3.
        MenuItem[] variants = {
                item("D1", "MAIN", "STANDARD_SINGLE", 800, false, ""),
                item("D1", "MAIN", "STANDARD_SINGLE", 1200, false, ""),
                item("D2", "MAIN", "STANDARD_SINGLE", 1600, false, "")};
        assertArrayEquals(new String[] {"P1", "P2", "P3"},
                PriceBandClassifier.rangeFromItems(variants, 3));
    }

    @Test
    void standardWithServesPeople2Excluded() {
        MenuItem[] rows = {item("D1", "MAIN", "STANDARD_SINGLE", 900, false, "2")};
        assertArrayEquals(new String[] {"PX"}, PriceBandClassifier.rangeFromItems(rows, 1));
    }

    @Test
    void portionEvidenceNoneExcluded() {
        MenuItem none = new MenuItem("I1", "R00001", "D1", "D1", "", "MAIN", "Regular",
                "STANDARD_SINGLE", "NONE", "", 900, false, "", "OUTLET", "",
                "IN_PERSON_MENU", "", "", "2026-12-01", "T");
        MenuItem[] rows = {none};
        assertArrayEquals(new String[] {"PX"}, PriceBandClassifier.rangeFromItems(rows, 1));
    }

    // ---- payableSen (each charge on the LISTED price) ----

    @Test
    void payableBothExcludedOnListedPrice() {
        // 1000 + svc 10% + tax 6%, each on 1000: 1000+100+60 = 1160 (not 1166).
        assertEquals(1160, PriceCalculator.payableSen(1000,
                PriceProfile.MODE_EXCLUDED, 10, PriceProfile.MODE_EXCLUDED, 6));
    }

    @Test
    void payableServiceIncludedTaxExcluded() {
        // service INCLUDED (no double charge), tax 6% EXCLUDED: 1000 + 60 = 1060.
        assertEquals(1060, PriceCalculator.payableSen(1000,
                PriceProfile.MODE_INCLUDED, 0, PriceProfile.MODE_EXCLUDED, 6));
    }

    @Test
    void payableTaxUnknownAddsNothing() {
        // 1000 + svc 10% + tax UNKNOWN: 1100, charges not confirmed (caller flags).
        assertEquals(1100, PriceCalculator.payableSen(1000,
                PriceProfile.MODE_EXCLUDED, 10, PriceProfile.MODE_UNKNOWN, 0));
    }

    @Test
    void payableHalfUpRounding() {
        // 1005 + 10% service = 100.5 -> 101 (half-up): 1106.
        assertEquals(1106, PriceCalculator.payableSen(1005,
                PriceProfile.MODE_EXCLUDED, 10, PriceProfile.MODE_ABSENT_VERIFIED, 0));
    }

    @Test
    void payableBothIncludedOrAbsentIsListed() {
        assertEquals(1000, PriceCalculator.payableSen(1000,
                PriceProfile.MODE_INCLUDED, 0, PriceProfile.MODE_INCLUDED, 0));
        assertEquals(1000, PriceCalculator.payableSen(1000,
                PriceProfile.MODE_ABSENT_VERIFIED, 0, PriceProfile.MODE_ABSENT_VERIFIED, 0));
    }

    @Test
    void payable1400Plus10Percent() {
        assertEquals(1540, PriceCalculator.payableSen(1400,
                PriceProfile.MODE_EXCLUDED, 10, PriceProfile.MODE_ABSENT_VERIFIED, 0));
    }

    @Test
    void chargesConfirmedHelper() {
        PriceProfile confirmed = new PriceProfile("R1", "COMPLETE_MENU",
                PriceProfile.MODE_EXCLUDED, 10, PriceProfile.MODE_ABSENT_VERIFIED, 0,
                "", "", "", "");
        PriceProfile unknown = new PriceProfile("R2", "COMPLETE_MENU",
                PriceProfile.MODE_EXCLUDED, 10, PriceProfile.MODE_UNKNOWN, 0,
                "", "", "", "");
        assertTrue(confirmed.chargesConfirmed());
        assertFalse(unknown.chargesConfirmed());
    }

    @Test
    void chargeCertaintyCoversEveryRecordedModePair() {
        String[] modes = {"INCLUDED", "EXCLUDED", "ABSENT_VERIFIED", "UNKNOWN"};
        for (String service : modes) {
            for (String tax : modes) {
                PriceProfile profile = new PriceProfile("R1", "RANGE_ONLY", service,
                        "EXCLUDED".equals(service) ? 10 : 0, tax, "EXCLUDED".equals(tax) ? 6 : 0,
                        "", "", "", "");
                int known = ("UNKNOWN".equals(service) ? 0 : 1) + ("UNKNOWN".equals(tax) ? 0 : 1);
                assertEquals(known == 2 ? "FULLY_KNOWN" : known == 1 ? "PARTIAL" : "UNKNOWN",
                        profile.getChargeCertainty(), service + "/" + tax);
                assertEquals(known == 2, profile.chargesConfirmed());
            }
        }
    }
}
