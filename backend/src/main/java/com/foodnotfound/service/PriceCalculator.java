package com.foodnotfound.service;

/**
 * Pure integer price arithmetic (plan §14.3, decision D-19). Service charge and
 * service tax are EACH calculated on the LISTED price, never on each other;
 * each component rounds half-up to the sen (long arithmetic); no 5-sen cash
 * rounding (that applies to a final bill, not a dish).
 *
 * No budget logic and no portion selection here (both are Phase 5).
 */
public final class PriceCalculator {
    /** D-19's basis is pending pilot receipt verification (U-15). Flip only when U-15 closes. */
    public static final boolean PAYABLE_FORMULA_VERIFIED = false;

    /** Recorded treatment of one charge on the menu. */
    public enum ChargeMode { INCLUDED, EXCLUDED, ABSENT_VERIFIED, UNKNOWN }

    private PriceCalculator() {
        // static-only class: never instantiated
    }

    /**
     * Payable price in sen from the listed price and the outlet's charge modes.
     * svc = (listedSen × svcPct + 50) / 100 only when svcMode=EXCLUDED;
     * tax = (listedSen × taxPct + 50) / 100 only when taxMode=EXCLUDED.
     * INCLUDED and ABSENT_VERIFIED add 0; UNKNOWN adds 0 and the caller must
     * treat the result as CHARGES_NOT_CONFIRMED (chargesConfirmed checks that).
     * Precondition: listedSen > 0; percentages >= 0; modes are valid constants.
     * Postcondition: returns listedSen + svc + tax, integer sen.
     */
    public static int payableSen(int listedSen, String svcMode, int svcPct,
                                 String taxMode, int taxPct) {
        return payableSen(listedSen, ChargeMode.valueOf(svcMode), svcPct, ChargeMode.valueOf(taxMode), taxPct);
    }

    /**
     * Precondition: positive listed price and validated charge percentages.
     * Postcondition: both components are rounded independently on the listed amount.
     */
    public static int payableSen(int listedSen, ChargeMode svcMode, int svcPct,
                                 ChargeMode taxMode, int taxPct) {
        long svc = 0;
        long tax = 0;
        if (svcMode == ChargeMode.EXCLUDED) {
            // Half-up: add 50 before dividing (long arithmetic, no float).
            svc = ((long) listedSen * svcPct + 50) / 100;
        }
        if (taxMode == ChargeMode.EXCLUDED) {
            tax = ((long) listedSen * taxPct + 50) / 100;
        }
        return Math.toIntExact(listedSen + svc + tax);
    }

    /**
     * Minimum of an int array of payable prices (eligible items only).
     * Precondition: count > 0 and the first count entries are valid sen > 0.
     * Postcondition: returns the smallest value.
     */
    public static int minSen(int[] prices, int count) {
        int min = Integer.MAX_VALUE;
        for (int i = 0; i < count; i++) {
            if (prices[i] < min) {
                min = prices[i];
            }
        }
        return min;
    }

    /**
     * Maximum of an int array of payable prices.
     * Precondition: count > 0 and the first count entries are valid.
     * Postcondition: returns the largest value.
     */
    public static int maxSen(int[] prices, int count) {
        int max = Integer.MIN_VALUE;
        for (int i = 0; i < count; i++) {
            if (prices[i] > max) {
                max = prices[i];
            }
        }
        return max;
    }
}
