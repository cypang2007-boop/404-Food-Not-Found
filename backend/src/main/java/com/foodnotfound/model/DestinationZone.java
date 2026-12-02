package com.foodnotfound.model;

/**
 * One destination zone from data/destination_zones.txt (plan Section 13): a
 * simple polygon with any number of points in a single ring, with a stable ID shared with
 * Member 4's carpool feature. Z99 = Other / Unclassified Area is NOT a carpool
 * destination and is never assigned by proximity snapping.
 *
 * Polygon stored as parallel double[] arrays + counters (master rule 2).
 */
public class DestinationZone {

    /** Fallback zone: no polygon contains the outlet (never snap to nearest). */
    public static final String FALLBACK_ZONE_ID = "Z99";

    private final String zoneId;      // e.g. "Z_SS2"
    private final String name;        // e.g. "SS2"
    private final int precedence;     // lower wins on overlap
    private final boolean verified;
    private final String source;
    private final double[] polyLat;
    private final double[] polyLon;
    private final int pointCount;

    /**
     * Precondition: polyLat/polyLon are parallel arrays of pointCount vertices
     * forming a closed ring (or pointCount == 0 for the Z99 placeholder).
     * Postcondition: this zone holds the polygon and metadata.
     */
    public DestinationZone(String zoneId, String name, int precedence, boolean verified,
                           String source, double[] polyLat, double[] polyLon, int pointCount) {
        this.zoneId = zoneId;
        this.name = name == null ? "" : name;
        this.precedence = precedence;
        this.verified = verified;
        this.source = source == null ? "" : source;
        this.polyLat = polyLat;
        this.polyLon = polyLon;
        this.pointCount = pointCount;
    }

    public String getZoneId() { return zoneId; }
    public String getName() { return name; }
    public int getPrecedence() { return precedence; }
    public boolean isVerified() { return verified; }
    public String getSource() { return source; }
    public double[] getPolyLat() { return polyLat; }
    public double[] getPolyLon() { return polyLon; }
    public int getPointCount() { return pointCount; }

    /** True when the zone has a usable polygon (the Z99 placeholder has none). */
    public boolean hasPolygon() {
        return pointCount >= 3;
    }

    /** Human-readable one-line summary (WIX1002 toString topic). */
    @Override
    public String toString() {
        return zoneId + " " + name + " (precedence=" + precedence + ", points=" + pointCount
                + ", verified=" + verified + ")";
    }

    /** Identity is the stable zoneId alone. */
    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof DestinationZone)) {
            return false;
        }
        return zoneId.equals(((DestinationZone) obj).zoneId);
    }

    @Override
    public int hashCode() {
        return zoneId.hashCode();
    }
}
