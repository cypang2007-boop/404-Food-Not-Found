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
}
