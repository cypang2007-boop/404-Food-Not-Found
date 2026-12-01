package com.foodnotfound.model;

/**
 * One row of data/price_profile.txt (plan §14.3 rev 3.1): per-outlet structured
 * price completeness and charge modes. Rates are recorded evidence, never
 * assumed (no default 6% / 10%).
 *
 * ChargeMode: INCLUDED / EXCLUDED / ABSENT_VERIFIED / UNKNOWN.
 * EXCLUDED requires its percentage > 0; the other modes leave it empty.
 */
public class PriceProfile {

    public static final String MODE_INCLUDED = "INCLUDED";
    public static final String MODE_EXCLUDED = "EXCLUDED";
    public static final String MODE_ABSENT_VERIFIED = "ABSENT_VERIFIED";
    public static final String MODE_UNKNOWN = "UNKNOWN";
    public static final String CERTAINTY_FULLY_KNOWN = "FULLY_KNOWN";
    public static final String CERTAINTY_PARTIAL = "PARTIAL";
    public static final String CERTAINTY_UNKNOWN = "UNKNOWN";

    public static final String COMPLETENESS_COMPLETE = "COMPLETE_MENU";
    public static final String COMPLETENESS_PARTIAL = "PARTIAL_MENU";
    public static final String COMPLETENESS_RANGE_ONLY = "RANGE_ONLY";

    private String restaurantId;
    private String priceCompleteness;
    private String serviceChargeMode;
    private int serviceChargePct;   // 0 unless EXCLUDED (never assumed)
    private String taxMode;
    private int taxPct;
    private String sourceRef;
    private String checkedAt;
    private String checkedBy;
    private String note;

    public PriceProfile() {
    }

    /**
     * Precondition: modes are valid constants; percentages > 0 only on EXCLUDED.
     * Postcondition: holds one profile row exactly as loaded.
     */
    public PriceProfile(String restaurantId, String priceCompleteness,
                        String serviceChargeMode, int serviceChargePct, String taxMode,
                        int taxPct, String sourceRef, String checkedAt, String checkedBy,
                        String note) {
        this.restaurantId = restaurantId;
        this.priceCompleteness = priceCompleteness;
        this.serviceChargeMode = serviceChargeMode;
        this.serviceChargePct = serviceChargePct;
        this.taxMode = taxMode;
        this.taxPct = taxPct;
        this.sourceRef = sourceRef;
        this.checkedAt = checkedAt;
        this.checkedBy = checkedBy;
        this.note = note;
    }

    /**
     * True when both charge modes are known (INCLUDED, EXCLUDED with a
     * percentage, or ABSENT_VERIFIED) - the D-19 CONFIRMED condition.
     */
    public boolean chargesConfirmed() {
        return CERTAINTY_FULLY_KNOWN.equals(getChargeCertainty());
    }

    /**
     * Charge knowledge only: FULLY_KNOWN never verifies the payable formula or bill.
     * Precondition: profile holds recorded charge modes and percentages.
     * Postcondition: returns the single shared three-state charge certainty.
     */
    public String getChargeCertainty() {
        int known = (modeKnown(serviceChargeMode, serviceChargePct) ? 1 : 0)
                + (modeKnown(taxMode, taxPct) ? 1 : 0);
        return known == 2 ? CERTAINTY_FULLY_KNOWN : known == 1 ? CERTAINTY_PARTIAL : CERTAINTY_UNKNOWN;
    }

    private static boolean modeKnown(String mode, int pct) {
        return MODE_INCLUDED.equals(mode)
                || MODE_ABSENT_VERIFIED.equals(mode)
                || (MODE_EXCLUDED.equals(mode) && pct > 0);
    }

    public String getRestaurantId() { return restaurantId; }
    public void setRestaurantId(String v) { this.restaurantId = v; }
    public String getPriceCompleteness() { return priceCompleteness; }
    public void setPriceCompleteness(String v) { this.priceCompleteness = v; }
    public String getServiceChargeMode() { return serviceChargeMode; }
    public void setServiceChargeMode(String v) { this.serviceChargeMode = v; }
    public int getServiceChargePct() { return serviceChargePct; }
    public void setServiceChargePct(int v) { this.serviceChargePct = v; }
    public String getTaxMode() { return taxMode; }
    public void setTaxMode(String v) { this.taxMode = v; }
    public int getTaxPct() { return taxPct; }
    public void setTaxPct(int v) { this.taxPct = v; }
    public String getSourceRef() { return sourceRef; }
    public void setSourceRef(String v) { this.sourceRef = v; }
    public String getCheckedAt() { return checkedAt; }
    public void setCheckedAt(String v) { this.checkedAt = v; }
    public String getCheckedBy() { return checkedBy; }
    public void setCheckedBy(String v) { this.checkedBy = v; }
    public String getNote() { return note; }
    public void setNote(String v) { this.note = v; }

    @Override
    public String toString() {
        return restaurantId + " " + priceCompleteness + " svc=" + serviceChargeMode
                + " tax=" + taxMode;
    }
}
