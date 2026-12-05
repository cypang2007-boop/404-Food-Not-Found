package com.foodnotfound.model;

/**
 * POST /api/origin/nearest-gate response (plan Section 10.4): the suggested
 * origin, its distance, uncertainty flags and all origins sorted by distance
 * (parallel arrays).
 */
public class NearestGateResponse {

    private String suggestedOriginId;
    private String suggestedName;
    private double distanceKm;
    private boolean uncertain;
    private boolean farFromCampus;
    private String[] alternativeIds = new String[0];
    private double[] alternativeDistanceKm = new double[0];

    public NearestGateResponse() {
    }

    public String getSuggestedOriginId() { return suggestedOriginId; }
    public void setSuggestedOriginId(String v) { this.suggestedOriginId = v; }
    public String getSuggestedName() { return suggestedName; }
    public void setSuggestedName(String v) { this.suggestedName = v; }
    public double getDistanceKm() { return distanceKm; }
    public void setDistanceKm(double v) { this.distanceKm = v; }
    public boolean isUncertain() { return uncertain; }
    public void setUncertain(boolean v) { this.uncertain = v; }
    public boolean isFarFromCampus() { return farFromCampus; }
    public void setFarFromCampus(boolean v) { this.farFromCampus = v; }
    public String[] getAlternativeIds() { return alternativeIds; }
    public void setAlternativeIds(String[] v) { this.alternativeIds = v == null ? new String[0] : v; }
    public double[] getAlternativeDistanceKm() { return alternativeDistanceKm; }
    public void setAlternativeDistanceKm(double[] v) { this.alternativeDistanceKm = v == null ? new double[0] : v; }
}
