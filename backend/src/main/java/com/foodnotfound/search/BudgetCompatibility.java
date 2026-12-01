package com.foodnotfound.search;

import com.foodnotfound.exception.InvalidBudgetInputException;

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
        if (budgetSen <= 0) {
            throw new InvalidBudgetInputException("Budget must be positive");
        }
        // No recorded price: UNKNOWN. This check must come before the positivity
        // check below because BudgetEvaluator.ensureAvailable probes with NO_PRICE.
        if (minSen == NO_PRICE || maxSen == NO_PRICE) {
            return RangeStatus.UNKNOWN;
        }
        if (minSen <= 0 || maxSen <= 0) {
            throw new InvalidBudgetInputException("Recorded prices must be positive or NO_PRICE");
        }
        if (minSen > maxSen) {
            throw new InvalidBudgetInputException("Invalid price range");
        }
        if (maxSen <= budgetSen) {
            return RangeStatus.FULL_RANGE;
        }
        if (minSen <= budgetSen) {
            return RangeStatus.SOME_AFFORDABLE;
        }
        return RangeStatus.OVER_BUDGET;
    }

    /**
     * Classifies affordable / total using long cross multiplication.
     * Precondition: 0 <= affordable <= total and 1 <= strongPct <= fullPct <= 100.
     * Postcondition: UNKNOWN for zero total, NO_RECORDED_MATCH for zero affordable,
     * then FULL, STRONG or LIMITED at the supplied thresholds. Invalid counts
     * or thresholds throw InvalidBudgetInputException.
     */
    public static BudgetTier tierFor(int affordable, int total, int fullPct, int strongPct) {
        // Validate everything first, so affordable = 1 with total = 0 is rejected.
        if (affordable < 0 || total < 0 || affordable > total
                || fullPct < 1 || fullPct > 100
                || strongPct < 1 || strongPct > 100
                || strongPct > fullPct) {
            throw new InvalidBudgetInputException("Invalid affordability counts or thresholds");
        }
        if (total == 0) {
            return BudgetTier.UNKNOWN;
        }
        if (affordable == 0) {
            return BudgetTier.NO_RECORDED_MATCH;
        }
        long scaledAffordable = affordable * 100L;
        if (scaledAffordable >= (long) total * fullPct) {
            return BudgetTier.FULL_MATCH;
        }
        if (scaledAffordable >= (long) total * strongPct) {
            return BudgetTier.STRONG_MATCH;
        }
        return BudgetTier.LIMITED_MATCH;
    }
}
