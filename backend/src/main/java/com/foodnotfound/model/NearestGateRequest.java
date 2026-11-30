package com.foodnotfound.model;

/**
 * POST /api/origin/nearest-gate request body: { lat, lon, accuracyM }.
 * Coordinates are transient (never logged or stored - privacy rule).
 */
public class NearestGateRequest {

    private double lat;
    private double lon;
    private double accuracyM;

    public NearestGateRequest() {
    }

    public double getLat() { return lat; }
    public void setLat(double v) { this.lat = v; }
    public double getLon() { return lon; }
    public void setLon(double v) { this.lon = v; }
    public double getAccuracyM() { return accuracyM; }
    public void setAccuracyM(double v) { this.accuracyM = v; }
}
