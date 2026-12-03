package com.foodnotfound.model;

/**
 * One row of data/restaurants.txt (schema restaurants.v2, 37 columns). The
 * column order in the file IS the contract; this class holds every column so
 * a read-write round trip is lossless (Phase 4 hard rule 1).
 *
 * Multi-valued columns are String[] (exact length). Evidence arrays must stay
 * aligned with their value arrays: value i has evidence i; a shorter evidence
 * array means the missing entries are UNKNOWN (never VERIFIED).
 *
 * Unknown states are preserved, never "improved": zoneId stays "Z99",
 * priceBandIds stays ["PX"], empty dish/meal evidence stays empty.
 */
public class CatalogRestaurant {

    // ---- single-valued columns (TxtCodec-escaped in the file) ----
    private String restaurantId;
    private String osmType;
    private long osmId;
    private String name;
    private String altNames;            // stored raw single field (may hold a list)
    private String establishmentType;
    private String brand;
    private double lat;
    private double lon;
    private String coordBasis;
    private String address;
    private String zoneId;              // "Z99" = unknown zone, kept as stored
    private String primaryCategoryId;   // "" when no primary
    private String rawCuisine;
    private boolean priceKnown;         // false today for every outlet
    private double minPriceRM;          // ignored when !priceKnown
    private double maxPriceRM;          // ignored when !priceKnown
    private String priceBasis;          // MEAL / ITEM / DRINK when known
    private String priceSource;
    private String priceCheckedAt;
    private String openingHoursRaw;     // raw tag; V1 never interprets it
    private String website;
    private String status;              // ACTIVE / MISSING_IN_SOURCE / RETIRED
    private String verificationStatus;  // AUTO / NEEDS_REVIEW / VERIFIED
    private String collectedAt;
    private String sourceUpdatedAt;

    // ---- multi-valued columns (';'-separated in the file, arrays here) ----
    private String[] categoryIds = new String[0];
    private String[] cuisines = new String[0];
    private String[] mealTypes = new String[0];
    private String[] dishTypes = new String[0];
    private String[] factualTags = new String[0];
    private String[] priceBandIds = new String[0];   // ["PX"] when unknown
    private String[] nameHints = new String[0];

    // Evidence arrays, aligned index-by-index with their value arrays.
    // Empty/short = UNKNOWN for those entries (never VERIFIED, never a match).
    private String[] categoryEvidence = new String[0];
    private String[] cuisineEvidence = new String[0];
    private String[] dishTypeEvidence = new String[0];
    private String[] mealTypeEvidence = new String[0];

    /**
     * Card labels derived ONCE at load from the stored fields via the approved
     * R2 CardLabelBuilder rule (not a stored column; rebuilt per request would
     * waste work and risk divergence).
     */
    private String[] cardLabels = new String[0];

    /** Required by frameworks and tests; all fields default to empty/unknown. */
    public CatalogRestaurant() {
    }

    /**
     * Full constructor used by the loader (every column, in file order).
     * Precondition: arrays non-null (empty allowed); evidence arrays no longer
     * than their value arrays (shorter = UNKNOWN for the tail).
     * Postcondition: this row holds exactly the loaded values.
     */
    public CatalogRestaurant(String restaurantId, String osmType, long osmId, String name,
                      String altNames, String establishmentType, String brand,
                      double lat, double lon, String coordBasis, String address,
                      String zoneId, String[] categoryIds, String primaryCategoryId,
                      String[] cuisines, String rawCuisine, String[] mealTypes,
                      String[] dishTypes, String[] factualTags, boolean priceKnown,
                      double minPriceRM, double maxPriceRM, String priceBasis,
                      String[] priceBandIds, String priceSource, String priceCheckedAt,
                      String openingHoursRaw, String website, String status,
                      String verificationStatus, String collectedAt, String sourceUpdatedAt,
                      String[] categoryEvidence, String[] cuisineEvidence,
                      String[] dishTypeEvidence, String[] mealTypeEvidence, String[] nameHints) {
        this.restaurantId = restaurantId;
        this.osmType = osmType;
        this.osmId = osmId;
        this.name = name;
        this.altNames = altNames;
        this.establishmentType = establishmentType;
        this.brand = brand;
        this.lat = lat;
        this.lon = lon;
        this.coordBasis = coordBasis;
        this.address = address;
        this.zoneId = zoneId;
        this.categoryIds = categoryIds;
        this.primaryCategoryId = primaryCategoryId;
        this.cuisines = cuisines;
        this.rawCuisine = rawCuisine;
        this.mealTypes = mealTypes;
        this.dishTypes = dishTypes;
        this.factualTags = factualTags;
        this.priceKnown = priceKnown;
        this.minPriceRM = minPriceRM;
        this.maxPriceRM = maxPriceRM;
        this.priceBasis = priceBasis;
        this.priceBandIds = priceBandIds;
        this.priceSource = priceSource;
        this.priceCheckedAt = priceCheckedAt;
        this.openingHoursRaw = openingHoursRaw;
        this.website = website;
        this.status = status;
        this.verificationStatus = verificationStatus;
        this.collectedAt = collectedAt;
        this.sourceUpdatedAt = sourceUpdatedAt;
        this.categoryEvidence = categoryEvidence;
        this.cuisineEvidence = cuisineEvidence;
        this.dishTypeEvidence = dishTypeEvidence;
        this.mealTypeEvidence = mealTypeEvidence;
        this.nameHints = nameHints;
    }

    /** Copy constructor (WIX1002 topic): a deep, independent copy of the row. */
    public CatalogRestaurant(CatalogRestaurant other) {
        this(other.restaurantId, other.osmType, other.osmId, other.name, other.altNames,
                other.establishmentType, other.brand, other.lat, other.lon,
                other.coordBasis, other.address, other.zoneId,
                copyArray(other.categoryIds), other.primaryCategoryId,
                copyArray(other.cuisines), other.rawCuisine, copyArray(other.mealTypes),
                copyArray(other.dishTypes), copyArray(other.factualTags), other.priceKnown,
                other.minPriceRM, other.maxPriceRM, other.priceBasis,
                copyArray(other.priceBandIds), other.priceSource, other.priceCheckedAt,
                other.openingHoursRaw, other.website, other.status,
                other.verificationStatus, other.collectedAt, other.sourceUpdatedAt,
                copyArray(other.categoryEvidence), copyArray(other.cuisineEvidence),
                copyArray(other.dishTypeEvidence), copyArray(other.mealTypeEvidence),
                copyArray(other.nameHints));
    }

    private static String[] copyArray(String[] src) {
        if (src == null) {
            return new String[0];
        }
        String[] out = new String[src.length];
        System.arraycopy(src, 0, out, 0, src.length);
        return out;
    }

    // ---- getters / setters (all 37 columns; encapsulation W topic) ----
    public String getRestaurantId() { return restaurantId; }
    public void setRestaurantId(String v) { this.restaurantId = v; }
    public String getOsmType() { return osmType; }
    public void setOsmType(String v) { this.osmType = v; }
    public long getOsmId() { return osmId; }
    public void setOsmId(long v) { this.osmId = v; }
    public String getName() { return name; }
    public void setName(String v) { this.name = v; }
    public String getAltNames() { return altNames; }
    public void setAltNames(String v) { this.altNames = v; }
    public String getEstablishmentType() { return establishmentType; }
    public void setEstablishmentType(String v) { this.establishmentType = v; }
    public String getBrand() { return brand; }
    public void setBrand(String v) { this.brand = v; }
    public double getLat() { return lat; }
    public void setLat(double v) { this.lat = v; }
    public double getLon() { return lon; }
    public void setLon(double v) { this.lon = v; }
    public String getCoordBasis() { return coordBasis; }
    public void setCoordBasis(String v) { this.coordBasis = v; }
    public String getAddress() { return address; }
    public void setAddress(String v) { this.address = v; }
    public String getZoneId() { return zoneId; }
    public void setZoneId(String v) { this.zoneId = v; }
    public String[] getCategoryIds() { return categoryIds; }
    public void setCategoryIds(String[] v) { this.categoryIds = v == null ? new String[0] : v; }
    public String getPrimaryCategoryId() { return primaryCategoryId; }
    public void setPrimaryCategoryId(String v) { this.primaryCategoryId = v; }
    public String[] getCuisines() { return cuisines; }
    public void setCuisines(String[] v) { this.cuisines = v == null ? new String[0] : v; }
    public String getRawCuisine() { return rawCuisine; }
    public void setRawCuisine(String v) { this.rawCuisine = v; }
    public String[] getMealTypes() { return mealTypes; }
    public void setMealTypes(String[] v) { this.mealTypes = v == null ? new String[0] : v; }
    public String[] getDishTypes() { return dishTypes; }
    public void setDishTypes(String[] v) { this.dishTypes = v == null ? new String[0] : v; }
    public String[] getFactualTags() { return factualTags; }
    public void setFactualTags(String[] v) { this.factualTags = v == null ? new String[0] : v; }
    public boolean isPriceKnown() { return priceKnown; }
    public void setPriceKnown(boolean v) { this.priceKnown = v; }
    public double getMinPriceRM() { return minPriceRM; }
    public void setMinPriceRM(double v) { this.minPriceRM = v; }
    public double getMaxPriceRM() { return maxPriceRM; }
    public void setMaxPriceRM(double v) { this.maxPriceRM = v; }
    public String getPriceBasis() { return priceBasis; }
    public void setPriceBasis(String v) { this.priceBasis = v; }
    public String[] getPriceBandIds() { return priceBandIds; }
    public void setPriceBandIds(String[] v) { this.priceBandIds = v == null ? new String[0] : v; }
    public String getPriceSource() { return priceSource; }
    public void setPriceSource(String v) { this.priceSource = v; }
    public String getPriceCheckedAt() { return priceCheckedAt; }
    public void setPriceCheckedAt(String v) { this.priceCheckedAt = v; }
    public String getOpeningHoursRaw() { return openingHoursRaw; }
    public void setOpeningHoursRaw(String v) { this.openingHoursRaw = v; }
    public String getWebsite() { return website; }
    public void setWebsite(String v) { this.website = v; }
    public String getStatus() { return status; }
    public void setStatus(String v) { this.status = v; }
    public String getVerificationStatus() { return verificationStatus; }
    public void setVerificationStatus(String v) { this.verificationStatus = v; }
    public String getCollectedAt() { return collectedAt; }
    public void setCollectedAt(String v) { this.collectedAt = v; }
    public String getSourceUpdatedAt() { return sourceUpdatedAt; }
    public void setSourceUpdatedAt(String v) { this.sourceUpdatedAt = v; }
    public String[] getCategoryEvidence() { return categoryEvidence; }
    public void setCategoryEvidence(String[] v) { this.categoryEvidence = v == null ? new String[0] : v; }
    public String[] getCuisineEvidence() { return cuisineEvidence; }
    public void setCuisineEvidence(String[] v) { this.cuisineEvidence = v == null ? new String[0] : v; }
    public String[] getDishTypeEvidence() { return dishTypeEvidence; }
    public void setDishTypeEvidence(String[] v) { this.dishTypeEvidence = v == null ? new String[0] : v; }
    public String[] getMealTypeEvidence() { return mealTypeEvidence; }
    public void setMealTypeEvidence(String[] v) { this.mealTypeEvidence = v == null ? new String[0] : v; }
    public String[] getNameHints() { return nameHints; }
    public void setNameHints(String[] v) { this.nameHints = v == null ? new String[0] : v; }
    /** Card labels derived at load via the approved R2 rule (not stored). */
    public String[] getCardLabels() { return cardLabels; }
    public void setCardLabels(String[] v) { this.cardLabels = v == null ? new String[0] : v; }

    /**
     * Evidence for value i of an aligned value/evidence pair; missing or
     * shorter-array entries are UNKNOWN (Phase 4 hard rule 2).
     * Precondition: values non-null; evidence may be shorter.
     * Postcondition: returns the evidence string or "UNKNOWN".
     */
    public static String evidenceAt(String[] values, String[] evidence, int i) {
        if (evidence == null || i >= evidence.length || evidence[i] == null
                || evidence[i].isEmpty()) {
            return "UNKNOWN";
        }
        return evidence[i];
    }

    /** True when this outlet is searchable (ACTIVE and not under review). */
    public boolean isSearchable() {
        return "ACTIVE".equals(status) && !"NEEDS_REVIEW".equals(verificationStatus);
    }

    /** Human-readable one-line summary (WIX1002 toString topic). */
    @Override
    public String toString() {
        return restaurantId + " " + name + " (" + lat + "," + lon + ") " + zoneId
                + " " + (cuisines.length > 0 ? cuisines[0] : "no cuisine");
    }

    /** Identity is the permanent restaurantId alone. */
    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof CatalogRestaurant)) {
            return false;
        }
        return restaurantId != null && restaurantId.equals(((CatalogRestaurant) obj).restaurantId);
    }

    @Override
    public int hashCode() {
        return restaurantId == null ? 0 : restaurantId.hashCode();
    }
}
