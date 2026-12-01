package com.foodnotfound.model;

/**
 * V1 search request (plan Section 19, Phase 4 subset). Only the fields the
 * V1 pipeline supports; budget/rating/relaxation arrive in Phase 5.
 *
 * dishTypes / mealTypes may be carried but Phase 4 rejects them with
 * FILTER_NOT_AVAILABLE (the evidence is not collected yet).
 */
public class SearchCriteria {

    /** SELECTED (one origin) or ALL_ORIGINS (nearest origin of all). */
    private String originMode = "ALL_ORIGINS";
    private String originId;
    private Double radiusKm;
    private String zoneId;
    private String[] categoryIds = new String[0];
    private String[] cuisines = new String[0];
    private String[] dishTypes = new String[0];
    private String[] mealTypes = new String[0];
    private String sortBy = "DISTANCE";   // DISTANCE or NAME
    private int page = 1;
    private int pageSize = 20;
    private String budgetIntent = "MAIN_MEAL";
    private String[] priceBands = new String[0];
    private Double maxBudgetRM;
    private String priceBasis = "MEAL";
    private boolean strictBudget;
    private String halalFilter = "ALL";
    private Double minRating;
    private boolean allowSoftRelaxation;
    private boolean requireConfirmedCharges;

    public SearchCriteria() {
    }

    /** Searchable copy of another criteria (copy constructor, W topic). */
    public SearchCriteria(SearchCriteria other) {
        this.originMode = other.originMode;
        this.originId = other.originId;
        this.radiusKm = other.radiusKm;
        this.zoneId = other.zoneId;
        this.categoryIds = copy(other.categoryIds);
        this.cuisines = copy(other.cuisines);
        this.dishTypes = copy(other.dishTypes);
        this.mealTypes = copy(other.mealTypes);
        this.sortBy = other.sortBy;
        this.page = other.page;
        this.pageSize = other.pageSize;
        this.budgetIntent = other.budgetIntent;
        this.priceBands = copy(other.priceBands);
        this.maxBudgetRM = other.maxBudgetRM;
        this.priceBasis = other.priceBasis;
        this.strictBudget = other.strictBudget;
        this.halalFilter = other.halalFilter;
        this.minRating = other.minRating;
        this.allowSoftRelaxation = other.allowSoftRelaxation;
        this.requireConfirmedCharges = other.requireConfirmedCharges;
    }

    private static String[] copy(String[] src) {
        if (src == null) {
            return new String[0];
        }
        String[] out = new String[src.length];
        System.arraycopy(src, 0, out, 0, src.length);
        return out;
    }

    public String getOriginMode() { return originMode; }
    public void setOriginMode(String v) { this.originMode = v; }
    public String getOriginId() { return originId; }
    public void setOriginId(String v) { this.originId = v; }
    public Double getRadiusKm() { return radiusKm; }
    public void setRadiusKm(Double v) { this.radiusKm = v; }
    public String getZoneId() { return zoneId; }
    public void setZoneId(String v) { this.zoneId = v; }
    public String[] getCategoryIds() { return categoryIds; }
    public void setCategoryIds(String[] v) { this.categoryIds = v == null ? new String[0] : v; }
    public String[] getCuisines() { return cuisines; }
    public void setCuisines(String[] v) { this.cuisines = v == null ? new String[0] : v; }
    public String[] getDishTypes() { return dishTypes; }
    public void setDishTypes(String[] v) { this.dishTypes = v == null ? new String[0] : v; }
    public String[] getMealTypes() { return mealTypes; }
    public void setMealTypes(String[] v) { this.mealTypes = v == null ? new String[0] : v; }
    public String getSortBy() { return sortBy; }
    public void setSortBy(String v) { this.sortBy = v; }
    public int getPage() { return page; }
    public void setPage(int v) { this.page = v; }
    public int getPageSize() { return pageSize; }
    public void setPageSize(int v) { this.pageSize = v; }
    public String getBudgetIntent() { return budgetIntent; }
    public void setBudgetIntent(String v) { this.budgetIntent = v; }
    public String[] getPriceBands() { return priceBands; }
    public void setPriceBands(String[] v) { this.priceBands = copy(v); }
    public Double getMaxBudgetRM() { return maxBudgetRM; }
    public void setMaxBudgetRM(Double v) { this.maxBudgetRM = v; }
    public String getPriceBasis() { return priceBasis; }
    public void setPriceBasis(String v) { this.priceBasis = v; }
    public boolean isStrictBudget() { return strictBudget; }
    public void setStrictBudget(boolean v) { this.strictBudget = v; }
    public String getHalalFilter() { return halalFilter; }
    public void setHalalFilter(String v) { this.halalFilter = v; }
    public Double getMinRating() { return minRating; }
    public void setMinRating(Double v) { this.minRating = v; }
    public boolean isAllowSoftRelaxation() { return allowSoftRelaxation; }
    public void setAllowSoftRelaxation(boolean v) { this.allowSoftRelaxation = v; }
    public boolean isRequireConfirmedCharges() { return requireConfirmedCharges; }
    public void setRequireConfirmedCharges(boolean v) { this.requireConfirmedCharges = v; }
}
