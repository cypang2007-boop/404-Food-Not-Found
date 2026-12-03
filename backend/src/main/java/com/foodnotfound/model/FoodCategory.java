package com.foodnotfound.model;

/**
 * One row of data/food_categories.txt (plan Section 14.1, schema v2): a
 * browsing category. IDs are PERMANENT (the frontend keys on them); labels may
 * change between schema versions.
 *
 * The six primary categories are non-exclusive browsing views, not backend
 * classes: one outlet may sit in several (stored as String[] elsewhere).
 */
public class FoodCategory {

    /** Category type: PRIMARY (C01..C06) or SECONDARY (S_*, ALL). */
    public static final String TYPE_PRIMARY = "PRIMARY";
    public static final String TYPE_SECONDARY = "SECONDARY";

    private final String categoryId;  // e.g. "C01" or "S_CAFE" or "ALL"
    private final String fullLabel;   // e.g. "Malaysian & Local Favourites"
    private final String shortLabel;  // e.g. "Malaysian" (UI chip)
    private final String type;        // PRIMARY or SECONDARY

    /**
     * Precondition: categoryId non-empty; labels non-null; type is one of
     * TYPE_PRIMARY / TYPE_SECONDARY.
     * Postcondition: this category holds exactly the given values.
     */
    public FoodCategory(String categoryId, String fullLabel, String shortLabel, String type) {
        this.categoryId = categoryId;
        this.fullLabel = fullLabel == null ? "" : fullLabel;
        this.shortLabel = shortLabel == null ? "" : shortLabel;
        this.type = type == null ? TYPE_SECONDARY : type;
    }

    public String getCategoryId() { return categoryId; }
    public String getFullLabel() { return fullLabel; }
    public String getShortLabel() { return shortLabel; }
    public String getType() { return type; }
    public boolean isPrimary() { return TYPE_PRIMARY.equals(type); }

    /** Human-readable one-line summary (WIX1002 toString topic). */
    @Override
    public String toString() {
        return categoryId + " " + shortLabel + " (" + fullLabel + ", " + type + ")";
    }

    /** Identity is the permanent categoryId alone. */
    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof FoodCategory)) {
            return false;
        }
        return categoryId.equals(((FoodCategory) obj).categoryId);
    }

    @Override
    public int hashCode() {
        return categoryId.hashCode();
    }
}
