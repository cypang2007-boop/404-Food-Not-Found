package com.foodnotfound.search;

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
        // TODO(owner)
        throw new UnsupportedOperationException("TODO(owner)");
    }
}
