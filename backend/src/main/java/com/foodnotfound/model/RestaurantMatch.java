package com.foodnotfound.model;

/**
 * One item of a V1 search result (plan Section 19): a restaurant summary plus
 * the match metadata. Uncertainty is shown, never hidden: zoneId may be "Z99",
 * priceKnown may be false, priceBandIds may be ["PX"] - all exactly as stored.
 */
public class RestaurantMatch {

    private String restaurantId;
    private String name;
    private String zoneId;              // may be Z99 (unknown zone)
    private String zoneName;            // display name, "" for Z99
    private double distanceKm;          // to the search origin
    private String distanceBasis;       // origin id the distance was measured from
    private String[] categoryIds = new String[0];
    private String[] cuisines = new String[0];
    private boolean priceKnown;
    private Double minPriceRM;          // null when !priceKnown
    private Double maxPriceRM;          // null when !priceKnown
    private Double listedMinRM;
    private Double listedMaxRM;
    private Double payableMinRM;
    private Double payableMaxRM;
    private String chargeCertainty = PriceProfile.CERTAINTY_UNKNOWN;
    private String payableLabel;
    private boolean finalBillMayBeHigher = true;
    private String chargeNote = "Service charge and tax not confirmed";
    private String[] priceBandIds = new String[0];
    private String description;         // factual one-line description
    private String[] factualTags = new String[0];
    private String[] cardLabels = new String[0];
    private String label = "EXACT";     // V1: always EXACT (no partial matches)
    private String[] nameHints = new String[0];
    private String attribution = "© OpenStreetMap contributors";
    private String[] relaxedCriteria = new String[0];
    private String[] failedCriteria = new String[0];
    private String[] unknownFields = new String[0];
    private String halalStatus = "UNKNOWN";
    private String halalEvidenceStatus = "UNKNOWN";
    private String priceLabel = "Price unknown";
    private boolean priceIsReference;
    private String budgetMatch = "UNKNOWN";
    private String rangeStatus = "UNKNOWN";
    private String budgetEvidence = "NONE";
    private int affordableCount;
    private int eligibleCount;
    private int excludedCount;
    private String[] excludedReasons = new String[0];
    private String budgetCertainty = "CHARGES_NOT_CONFIRMED";
    private Double affordabilityPercent;
    private String budgetExplanation = "";
    private Double rating;
    private String ratingSource = "";

    /** Copy constructor (WIX1002 topic): independent copy of a match item. */
    public RestaurantMatch(RestaurantMatch other) {
        this.restaurantId = other.restaurantId;
        this.name = other.name;
        this.zoneId = other.zoneId;
        this.clusterId = other.clusterId;
        this.lat = other.lat;
        this.lon = other.lon;
        this.coordBasis = other.coordBasis;
        this.address = other.address;
        this.zoneName = other.zoneName;
        this.distanceKm = other.distanceKm;
        this.distanceBasis = other.distanceBasis;
        this.categoryIds = copy(other.categoryIds);
        this.cuisines = copy(other.cuisines);
        this.priceKnown = other.priceKnown;
        this.minPriceRM = other.minPriceRM;
        this.maxPriceRM = other.maxPriceRM;
        this.listedMinRM = other.listedMinRM;
        this.listedMaxRM = other.listedMaxRM;
        this.payableMinRM = other.payableMinRM;
        this.payableMaxRM = other.payableMaxRM;
        this.chargeCertainty = other.chargeCertainty;
        this.payableLabel = other.payableLabel;
        this.finalBillMayBeHigher = other.finalBillMayBeHigher;
        this.chargeNote = other.chargeNote;
        this.priceBandIds = copy(other.priceBandIds);
        this.description = other.description;
        this.factualTags = copy(other.factualTags);
        this.cardLabels = copy(other.cardLabels);
        this.label = other.label;
        this.nameHints = copy(other.nameHints);
        this.attribution = other.attribution;
        this.relaxedCriteria = copy(other.relaxedCriteria);
        this.failedCriteria = copy(other.failedCriteria);
        this.unknownFields = copy(other.unknownFields);
        this.halalStatus = other.halalStatus;
        this.halalEvidenceStatus = other.halalEvidenceStatus;
        this.priceLabel = other.priceLabel;
        this.priceIsReference = other.priceIsReference;
        this.budgetMatch = other.budgetMatch;
        this.rangeStatus = other.rangeStatus;
        this.budgetEvidence = other.budgetEvidence;
        this.affordableCount = other.affordableCount;
        this.eligibleCount = other.eligibleCount;
        this.excludedCount = other.excludedCount;
        this.excludedReasons = copy(other.excludedReasons);
        this.budgetCertainty = other.budgetCertainty;
        this.affordabilityPercent = other.affordabilityPercent;
        this.budgetExplanation = other.budgetExplanation;
        this.rating = other.rating;
        this.ratingSource = other.ratingSource;
    }

    private static String[] copy(String[] src) {
        if (src == null) {
            return new String[0];
        }
        String[] out = new String[src.length];
        System.arraycopy(src, 0, out, 0, src.length);
        return out;
    }

    public RestaurantMatch() {
    }

    public String getRestaurantId() { return restaurantId; }
    public void setRestaurantId(String v) { this.restaurantId = v; }
    public String getName() { return name; }
    public void setName(String v) { this.name = v; }
    public String getZoneId() { return zoneId; }
    public void setZoneId(String v) { this.zoneId = v; }
    public String getZoneName() { return zoneName; }
    public void setZoneName(String v) { this.zoneName = v; }
    public double getDistanceKm() { return distanceKm; }
    public void setDistanceKm(double v) { this.distanceKm = v; }
    public String getDistanceBasis() { return distanceBasis; }
    public void setDistanceBasis(String v) { this.distanceBasis = v; }
    public String[] getCategoryIds() { return categoryIds; }
    public void setCategoryIds(String[] v) { this.categoryIds = v == null ? new String[0] : v; }
    public String[] getCuisines() { return cuisines; }
    public void setCuisines(String[] v) { this.cuisines = v == null ? new String[0] : v; }
    public boolean isPriceKnown() { return priceKnown; }
    public void setPriceKnown(boolean v) { this.priceKnown = v; }
    public Double getMinPriceRM() { return minPriceRM; }
    public void setMinPriceRM(Double v) { this.minPriceRM = v; }
    public Double getMaxPriceRM() { return maxPriceRM; }
    public void setMaxPriceRM(Double v) { this.maxPriceRM = v; }
    public Double getListedMinRM() { return listedMinRM; }
    public void setListedMinRM(Double v) { this.listedMinRM = v; }
    public Double getListedMaxRM() { return listedMaxRM; }
    public void setListedMaxRM(Double v) { this.listedMaxRM = v; }
    public Double getPayableMinRM() { return payableMinRM; }
    public void setPayableMinRM(Double v) { this.payableMinRM = v; }
    public Double getPayableMaxRM() { return payableMaxRM; }
    public void setPayableMaxRM(Double v) { this.payableMaxRM = v; }
    public String getChargeCertainty() { return chargeCertainty; }
    public void setChargeCertainty(String v) { this.chargeCertainty = v; }
    public String getPayableLabel() { return payableLabel; }
    public void setPayableLabel(String v) { this.payableLabel = v; }
    public boolean isFinalBillMayBeHigher() { return finalBillMayBeHigher; }
    public void setFinalBillMayBeHigher(boolean v) { this.finalBillMayBeHigher = v; }
    public String getChargeNote() { return chargeNote; }
    public void setChargeNote(String v) { this.chargeNote = v; }
    public String[] getPriceBandIds() { return priceBandIds; }
    public void setPriceBandIds(String[] v) { this.priceBandIds = v == null ? new String[0] : v; }
    public String getDescription() { return description; }
    public void setDescription(String v) { this.description = v; }
    public String[] getFactualTags() { return factualTags; }
    public void setFactualTags(String[] v) { this.factualTags = v == null ? new String[0] : v; }
    public String[] getCardLabels() { return cardLabels; }
    public void setCardLabels(String[] v) { this.cardLabels = v == null ? new String[0] : v; }
    public String getLabel() { return label; }
    public void setLabel(String v) { this.label = v; }
    public String[] getNameHints() { return nameHints; }
    public void setNameHints(String[] v) { this.nameHints = v == null ? new String[0] : v; }
    public String getAttribution() { return attribution; }
    public void setAttribution(String v) { this.attribution = v; }
    public String[] getRelaxedCriteria() { return relaxedCriteria; }
    public void setRelaxedCriteria(String[] v) { this.relaxedCriteria = copy(v); }
    public String[] getFailedCriteria() { return failedCriteria; }
    public void setFailedCriteria(String[] v) { this.failedCriteria = copy(v); }
    public String[] getUnknownFields() { return unknownFields; }
    public void setUnknownFields(String[] v) { this.unknownFields = copy(v); }
    public String getHalalStatus() { return halalStatus; }
    public void setHalalStatus(String v) { this.halalStatus = v; }
    public String getHalalEvidenceStatus() { return halalEvidenceStatus; }
    public void setHalalEvidenceStatus(String v) { this.halalEvidenceStatus = v; }
    public String getPriceLabel() { return priceLabel; }
    public void setPriceLabel(String v) { this.priceLabel = v; }
    public boolean isPriceIsReference() { return priceIsReference; }
    public void setPriceIsReference(boolean v) { this.priceIsReference = v; }
    public String getBudgetMatch() { return budgetMatch; }
    public void setBudgetMatch(String v) { this.budgetMatch = v; }
    public String getRangeStatus() { return rangeStatus; }
    public void setRangeStatus(String v) { this.rangeStatus = v; }
    public String getBudgetEvidence() { return budgetEvidence; }
    public void setBudgetEvidence(String v) { this.budgetEvidence = v; }
    public int getAffordableCount() { return affordableCount; }
    public void setAffordableCount(int v) { this.affordableCount = v; }
    public int getEligibleCount() { return eligibleCount; }
    public void setEligibleCount(int v) { this.eligibleCount = v; }
    public int getExcludedCount() { return excludedCount; }
    public void setExcludedCount(int v) { this.excludedCount = v; }
    public String[] getExcludedReasons() { return excludedReasons; }
    public void setExcludedReasons(String[] v) { this.excludedReasons = copy(v); }
    public String getBudgetCertainty() { return budgetCertainty; }
    public void setBudgetCertainty(String v) { this.budgetCertainty = v; }
    public Double getAffordabilityPercent() { return affordabilityPercent; }
    public void setAffordabilityPercent(Double v) { this.affordabilityPercent = v; }
    public String getBudgetExplanation() { return budgetExplanation; }
    public void setBudgetExplanation(String v) { this.budgetExplanation = v; }
    public Double getRating() { return rating; }
    public void setRating(Double v) { this.rating = v; }
    public String getRatingSource() { return ratingSource; }
    public void setRatingSource(String v) { this.ratingSource = v; }

    private String clusterId = "";
    public String getClusterId() { return clusterId; }
    public void setClusterId(String value) { clusterId = value; }
    private double lat;
    public double getLat() { return lat; }
    public void setLat(double value) { lat = value; }
    private double lon;
    public double getLon() { return lon; }
    public void setLon(double value) { lon = value; }
    private String coordBasis = "";
    public String getCoordBasis() { return coordBasis; }
    public void setCoordBasis(String value) { coordBasis = value; }
    private String address = "";
    public String getAddress() { return address; }
    public void setAddress(String value) { address = value; }
}
