package com.foodnotfound.service;

import com.foodnotfound.model.MenuItem;

/**
 * Price-band classification (plan §3 / D-2, on the LISTED price in integer sen
 * of eligible MAIN dishes; bands never see charges).
 *
 * Bands: P1 0-1000 · P2 1001-1500 · P3 1501-3000 · P4 3001-5000 · P5 >5000 ·
 * PX unknown. Drinks, snacks, desserts, promos and sharing dishes never set
 * bands (eligibility per MenuItem.isEligibleForBands, plan §14.4).
 */
public final class PriceBandClassifier {

    public static final String BAND_P1 = "P1";
    public static final String BAND_P2 = "P2";
    public static final String BAND_P3 = "P3";
    public static final String BAND_P4 = "P4";
    public static final String BAND_P5 = "P5";
    public static final String BAND_PX = "PX";

    private PriceBandClassifier() {
        // static-only class: never instantiated
    }

    /**
     * The band of one listed price in sen.
     * Precondition: sen > 0 (unknown prices are PX before this is called).
     * Postcondition: P1..P5 per the D-2 boundaries.
     */
    public static String bandFor(int sen) {
        if (sen <= 0) return BAND_PX;
        if (sen <= 1000) {
            return BAND_P1;
        }
        if (sen <= 1500) {
            return BAND_P2;
        }
        if (sen <= 3000) {
            return BAND_P3;
        }
        if (sen <= 5000) {
            return BAND_P4;
        }
        return BAND_P5;
    }

    /**
     * Every band the closed range [minSen, maxSen] overlaps, in P1..P5 order.
     * Precondition: 0 < minSen <= maxSen.
     * Postcondition: at least one band id.
     */
    public static String[] bandsForRange(int minSen, int maxSen) {
        if (minSen <= 0 || maxSen < minSen) return new String[] {BAND_PX};
        String[] out = new String[5];
        int n = 0;
        for (int sen = minSen; sen <= maxSen; ) {
            String band = bandFor(sen);
            boolean seen = false;
            for (int i = 0; i < n; i++) {
                if (out[i].equals(band)) {
                    seen = true;
                    break;
                }
            }
            if (!seen) {
                out[n++] = band;
            }
            // Jump to the start of the next band boundary.
            if (BAND_P1.equals(band)) {
                sen = 1001;
            } else if (BAND_P2.equals(band)) {
                sen = 1501;
            } else if (BAND_P3.equals(band)) {
                sen = 3001;
            } else if (BAND_P4.equals(band)) {
                sen = 5001;
            } else {
                break; // P5: the range cannot go higher
            }
            if (sen > maxSen) {
                break;
            }
        }
        String[] result = new String[n];
        System.arraycopy(out, 0, result, 0, n);
        return result;
    }

    /**
     * Band range from item rows: every band overlapped by the listed prices of
     * the outlet's eligible MAIN items (cheapest STANDARD_SINGLE variant per
     * dishId - the temporary band-only helper Phase 5's MealPortionSelector
     * will replace). Item rows win over menus.txt ranges (D-17).
     * Precondition: items non-null; count matches.
     * Postcondition: PX when no eligible item; else bandsForRange(min, max).
     */
    public static String[] rangeFromItems(MenuItem[] items, int count) {
        int[] range = listedRange(items, count);
        return bandsForRange(range[0], range[1]);
    }

    /** Return minimum and maximum listed prices for the temporary band calculation. */
    static int[] listedRange(MenuItem[] items, int count) {
        // Group by dishId: keep the cheapest eligible variant per dish.
        String[] dishIds = new String[count];
        int[] cheapest = new int[count];
        int dishes = 0;
        for (int i = 0; i < count; i++) {
            MenuItem it = items[i];
            if (!it.isEligibleForBands()) {
                continue;
            }
            int found = -1;
            for (int d = 0; d < dishes; d++) {
                if (dishIds[d].equals(it.getDishId())) {
                    found = d;
                    break;
                }
            }
            if (found < 0) {
                dishIds[dishes] = it.getDishId();
                cheapest[dishes] = it.getPriceSen();
                dishes++;
            } else if (it.getPriceSen() < cheapest[found]) {
                cheapest[found] = it.getPriceSen();
            }
        }
        if (dishes == 0) {
            return new int[] {0, 0};
        }
        int min = PriceCalculator.minSen(cheapest, dishes);
        int max = PriceCalculator.maxSen(cheapest, dishes);
        return new int[] {min, max};
    }

    /**
     * The band table for GET /api/price-bands (IDs, labels, intervals) so the
     * frontend never hard-codes boundaries.
     */
    public static String[][] bandTable() {
        return new String[][] {
            {BAND_P1, "Up to RM10", "0-1000"},
            {BAND_P2, "RM10.01-RM15", "1001-1500"},
            {BAND_P3, "RM15.01-RM30", "1501-3000"},
            {BAND_P4, "RM30.01-RM50", "3001-5000"},
            {BAND_P5, "Above RM50", "5001-"},
            {BAND_PX, "Price unknown", "unknown"}
        };
    }
}
