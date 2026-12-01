package com.foodnotfound.search;

/** Owner exercises for range and item ratio classification. */
public final class BudgetCompatibility {
    public static final int NO_PRICE = -1;
    private BudgetCompatibility() { }

    /**
     * Classifies a recorded closed price range against a positive budget.
     * Precondition: budgetSen > 0; prices are positive or NO_PRICE; min <= max.
     * Postcondition: FULL_RANGE when max is affordable, SOME_AFFORDABLE when only
     * min is affordable, OVER_BUDGET when neither is, UNKNOWN without evidence.
     * Invalid input throws InvalidBudgetInputException.
     */
    public static RangeStatus classifyRange(int minSen, int maxSen, int budgetSen) {
        // TODO(owner)
        throw new UnsupportedOperationException("TODO(owner)");
    }

    /**
     * Classifies affordable / total using long cross multiplication.
     * Precondition: 0 <= affordable <= total and 1 <= strongPct <= fullPct <= 100.
     * Postcondition: UNKNOWN for zero total, NO_RECORDED_MATCH for zero affordable,
     * then FULL, STRONG or LIMITED at the supplied thresholds. Invalid counts
     * or thresholds throw InvalidBudgetInputException.
     */
    public static BudgetTier tierFor(int affordable, int total, int fullPct, int strongPct) {
        // TODO(owner)
        throw new UnsupportedOperationException("TODO(owner)");
    }
}
