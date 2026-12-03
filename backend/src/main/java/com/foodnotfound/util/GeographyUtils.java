package com.foodnotfound.util;

/**
 * Geography helpers for Member 2 (plan Sections 10.1 and 10.2).
 * All static methods; no state. Coordinates are always (lat, lon) in degrees.
 */
public final class GeographyUtils {

    /** Mean Earth radius in km (plan 10.1 uses this constant). */
    private static final double EARTH_RADIUS_KM = 6371.0088;

    // Local equirectangular metres-per-degree constants used for short-distance
    // edge projection (plan 10.2): good enough near Kuala Lumpur.
    private static final double METRES_PER_DEGREE_LAT = 110574.0;
    private static final double METRES_PER_DEGREE_LON = 111320.0;

    private GeographyUtils() {
        // static-only class: never instantiated
    }

    /**
     * Great-circle distance between two points in kilometres (Haversine).
     * Precondition: lat1/lat2 in [-90, 90] and lon1/lon2 in [-180, 180].
     * Postcondition: returns a value >= 0; 0 means the two points are identical.
     */
    public static double haversineKm(double lat1, double lon1, double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 2 * EARTH_RADIUS_KM * Math.asin(Math.sqrt(a));
    }

    /**
     * Even-odd ray-casting point-in-ring test (plan 10.2).
     * ringLat/ringLon are parallel arrays of the ring's vertices in order.
     * Points exactly on an edge may go either way — callers that must exclude
     * boundary points combine this with distanceToRingKm.
     * Precondition: ringPointCount <= ringLat.length and <= ringLon.length, and
     * ringLat[0..ringPointCount-1]/ringLon[0..ringPointCount-1] form a ring
     * (first and last vertex ideally equal; the method tolerates an open ring).
     * Postcondition: returns true when the point lies strictly inside the ring.
     */
    public static boolean insideRing(double lat, double lon, double[] ringLat, double[] ringLon, int ringPointCount) {
        boolean inside = false;
        // Cast a ray eastwards from the point; toggle 'inside' once per edge whose
        // latitude span brackets the point's latitude (classic even-odd ray cast).
        for (int i = 0, j = ringPointCount - 1; i < ringPointCount; j = i++) {
            double latI = ringLat[i];
            double lonI = ringLon[i];
            double latJ = ringLat[j];
            double lonJ = ringLon[j];
            boolean crosses = (latI > lat) != (latJ > lat);
            if (crosses) {
                // Longitude where this edge crosses the point's latitude line.
                double intersectLon = lonI + (lat - latI) * (lonJ - lonI) / (latJ - latI);
                if (lon < intersectLon) {
                    inside = !inside;
                }
            }
        }
        return inside;
    }

    /**
     * Distance in km from a point to the nearest EDGE of a ring (not its centre),
     * projecting each edge onto a local equirectangular plane (plan 10.2).
     * Precondition: ringPointCount <= ringLat.length and <= ringLon.length and
     * ringPointCount >= 2 (an edge needs two vertices).
     * Postcondition: returns a value >= 0; 0 means the point lies exactly on a
     * ring edge or vertex. Accuracy is about 1 m near Kuala Lumpur.
     */
    public static double distanceToRingKm(double lat, double lon, double[] ringLat, double[] ringLon, int ringPointCount) {
        // Local plane: metres east/north relative to the point itself.
        double px = 0.0;
        double py = 0.0;
        double minMetres = Double.MAX_VALUE;
        for (int i = 0, j = ringPointCount - 1; i < ringPointCount; j = i++) {
            double ax = (ringLon[j] - lon) * METRES_PER_DEGREE_LON * Math.cos(Math.toRadians(lat));
            double ay = (ringLat[j] - lat) * METRES_PER_DEGREE_LAT;
            double bx = (ringLon[i] - lon) * METRES_PER_DEGREE_LON * Math.cos(Math.toRadians(lat));
            double by = (ringLat[i] - lat) * METRES_PER_DEGREE_LAT;
            double dx = bx - ax;
            double dy = by - ay;
            double segLenSq = dx * dx + dy * dy;
            double t = 0.0;
            if (segLenSq > 0) {
                t = ((px - ax) * dx + (py - ay) * dy) / segLenSq;
                if (t < 0) t = 0;
                if (t > 1) t = 1;
            }
            double cx = ax + t * dx;
            double cy = ay + t * dy;
            double distSq = (px - cx) * (px - cx) + (py - cy) * (py - cy);
            if (distSq < minMetres) {
                minMetres = distSq;
            }
        }
        return Math.sqrt(minMetres) / 1000.0;
    }
}
