package com.foodnotfound.search;

/** Evidence and outcome for one outlet under an individual budget request. */
public class BudgetResult {
    public String budgetMatch = "UNKNOWN";
    public RangeStatus rangeStatus = RangeStatus.UNKNOWN;
    public String budgetEvidence = "NONE";
    public int affordableCount;
    public int eligibleCount;
    public int excludedCount;
    public String[] excludedReasons = new String[0];
    public Double affordabilityPercent;
    public String budgetCertainty = "CHARGES_NOT_CONFIRMED";
    public String budgetExplanation = "Price evidence unavailable";
}
