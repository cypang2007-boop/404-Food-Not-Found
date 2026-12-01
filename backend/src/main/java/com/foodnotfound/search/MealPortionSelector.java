package com.foodnotfound.search;

import com.foodnotfound.exception.InvalidBudgetInputException;
import com.foodnotfound.model.MenuItem;

/** Owner exercise that chooses a suitable individual variant of one dish. */
public final class MealPortionSelector {
    private MealPortionSelector() { }

    /**
     * Selects the cheapest eligible individual variant, with the first row
     * winning a price tie. Intent and meal type are filtered upstream.
     * Precondition: variants is non-null; 0 <= count <= variants.length.
     * Postcondition: returns an index or -1 when no suitable portion exists.
     * A suitable variant is STANDARD_SINGLE, has recorded serving evidence,
     * positive price, is not a promotion, and serves one or unspecified people.
     * Invalid arguments throw InvalidBudgetInputException.
     */
    public static int selectSuitablePortion(MenuItem[] variants, int count) {
        if (variants == null || count < 0 || count > variants.length) {
            throw new InvalidBudgetInputException("Invalid portion array");
        }
        int bestIndex = -1;
        int bestPrice = 0; // only meaningful once bestIndex >= 0
        for (int i = 0; i < count; i++) {
            MenuItem item = variants[i];
            if (item == null) {
                throw new InvalidBudgetInputException("Variant " + i + " is missing");
            }
            String evidence = item.getPortionEvidence();
            // Whitelist of recorded serving evidence; NONE, blank and unknown text are not evidence.
            boolean supportedEvidence = MenuItem.EVIDENCE_LABELLED.equals(evidence)
                    || MenuItem.EVIDENCE_STAFF.equals(evidence)
                    || MenuItem.EVIDENCE_PHOTO.equals(evidence)
                    || MenuItem.EVIDENCE_CONVENTIONAL.equals(evidence);
            String serves = item.getServesPeople();
            boolean singleServing = serves == null || serves.isEmpty() || "1".equals(serves.trim());
            boolean eligible = MenuItem.PORTION_STANDARD.equals(item.getPortionClass())
                    && supportedEvidence
                    && item.getPriceSen() > 0
                    && !item.isPromo()
                    && singleServing;
            if (eligible && (bestIndex == -1 || item.getPriceSen() < bestPrice)) {
                bestIndex = i;
                bestPrice = item.getPriceSen();
            }
        }
        return bestIndex;
    }
}
