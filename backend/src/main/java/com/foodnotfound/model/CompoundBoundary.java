package com.foodnotfound.model;

import com.foodnotfound.util.GeographyUtils;

/**
 * One OSM compound boundary (a relation whose geometry is one or more polygons,
 * each with an outer ring and optional inner rings/holes).
 *
 * Rings are stored as parallel double[] arrays + counters (no collections, rule 2).
 * Policy is kept as a String so other policies (e.g. REVIEW_INSIDE) need no code
 * change later — currently all four compounds are EXCLUDE_ALL.
 */
public class CompoundBoundary {

    public static final String POLICY_EXCLUDE_ALL = "EXCLUDE_ALL";
    public static final String POLICY_REVIEW_INSIDE = "REVIEW_INSIDE";

    private final String relationId;   // e.g. "4046604" (without "relation/" prefix)
    private final String name;
    private final String policy;

    // A relation can be a MultiPolygon with many outer pieces (UM has several),
    // so capacity is generous; exceeded capacity stops with a clear error instead
    // of silently dropping geometry.
    private static final int MAX_POLYGONS = 64;
    private static final int MAX_RINGS_PER_POLYGON = 16;

    private final double[][][] ringLat = new double[MAX_POLYGONS][MAX_RINGS_PER_POLYGON][];
    private final double[][][] ringLon = new double[MAX_POLYGONS][MAX_RINGS_PER_POLYGON][];
    private final int[][] ringCount = new int[MAX_POLYGONS][MAX_RINGS_PER_POLYGON];
    private final boolean[][] ringIsInner = new boolean[MAX_POLYGONS][MAX_RINGS_PER_POLYGON];
    private int polygonCount = 0;

    public CompoundBoundary(String relationId, String name, String policy) {
        this.relationId = relationId;
        this.name = name;
        this.policy = policy;
    }

    public String getRelationId() { return relationId; }
    public String getName() { return name; }
    public String getPolicy() { return policy; }
    public int getPolygonCount() { return polygonCount; }

    /**
     * Add one closed ring to the newest polygon. First ring of a polygon = outer.
     * Precondition: addPolygon() was called at least once (there is a polygon to
     * attach to); lat/lon are parallel arrays with pointCount entries each.
     * Postcondition: the ring is stored; the polygon's ring count has increased.
     * @throws IllegalStateException when there is no polygon yet or ring capacity is exceeded.
     */
    public void addRing(double[] lat, double[] lon, int pointCount, boolean inner) {
        if (polygonCount == 0) {
            throw new IllegalStateException("addPolygon() must be called before addRing()");
        }
        int p = polygonCount - 1;
        int r = 0;
        while (r < MAX_RINGS_PER_POLYGON && ringLat[p][r] != null) {
            r++;
        }
        if (r >= MAX_RINGS_PER_POLYGON) {
            throw new IllegalStateException("Too many rings in polygon " + p + " of relation " + relationId);
        }
        ringLat[p][r] = lat;
        ringLon[p][r] = lon;
        ringCount[p][r] = pointCount;
        ringIsInner[p][r] = inner;
    }

    /**
     * Start a new polygon; the following addRing calls belong to it.
     * Precondition: polygon capacity is not exhausted.
     * Postcondition: getPolygonCount() returns one more than before.
     * @throws IllegalStateException when this relation already holds MAX_POLYGONS polygons.
     */
    public void addPolygon() {
        if (polygonCount >= MAX_POLYGONS) {
            throw new IllegalStateException("Too many polygons in relation " + relationId);
        }
        polygonCount++;
    }

    public int getRingPointCount(int polygon, int ring) {
        return ringCount[polygon][ring];
    }

    /**
     * True when the point lies inside any polygon: inside the polygon's OUTER ring
     * and not inside any of its INNER rings (holes). Exact-on-edge points are also
     * reported inside via the 15 m edge buffer so "inside or on" matches plan D2/10.3.
     * Precondition: at least one polygon with an outer ring has been added.
     * Postcondition: returns true exactly when the point must be EXCLUDED from the
     * dataset because of this compound (inside, on an edge, or within 15 m of one).
     */
    public boolean contains(double lat, double lon) {
        for (int p = 0; p < polygonCount; p++) {
            boolean outerFound = false;
            boolean insideOuter = false;
            boolean inHole = false;
            boolean nearEdge = false;
            for (int r = 0; r < MAX_RINGS_PER_POLYGON; r++) {
                if (ringLat[p][r] == null) {
                    continue;
                }
                if (!ringIsInner[p][r]) {
                    outerFound = true;
                    insideOuter = GeographyUtils.insideRing(lat, lon, ringLat[p][r], ringLon[p][r], ringCount[p][r]);
                    // "inside or on": points within 15 m of the outer edge count as on
                    // the compound (plan decision D2).
                    nearEdge = ringDistanceKm(p, r, lat, lon) <= 0.015;
                } else if (GeographyUtils.insideRing(lat, lon, ringLat[p][r], ringLon[p][r], ringCount[p][r])) {
                    inHole = true;
                }
            }
            if (outerFound && (insideOuter || nearEdge) && !inHole) {
                return true;
            }
        }
        return false;
    }

    private double ringDistanceKm(int polygon, int ring, double lat, double lon) {
        return GeographyUtils.distanceToRingKm(lat, lon, ringLat[polygon][ring], ringLon[polygon][ring], ringCount[polygon][ring]);
    }

    /**
     * Distance in km to the nearest ring edge of ANY ring of this relation.
     * Precondition: at least one ring has been added.
     * Postcondition: returns a value >= 0; 0 means the point lies on an edge
     * or vertex of this compound.
     */
    public double distanceToEdgeKm(double lat, double lon) {
        double min = Double.MAX_VALUE;
        for (int p = 0; p < polygonCount; p++) {
            for (int r = 0; r < MAX_RINGS_PER_POLYGON; r++) {
                if (ringLat[p][r] == null) {
                    continue;
                }
                double d = GeographyUtils.distanceToRingKm(lat, lon, ringLat[p][r], ringLon[p][r], ringCount[p][r]);
                if (d < min) {
                    min = d;
                }
            }
        }
        return min;
    }

    /** Number of rings in a given polygon (index within this relation). */
    public int getRingsInPolygon(int polygon) {
        int n = 0;
        for (int r = 0; r < MAX_RINGS_PER_POLYGON; r++) {
            if (ringLat[polygon][r] != null) {
                n++;
            }
        }
        return n;
    }

    public boolean isInnerRing(int polygon, int ring) {
        return ringIsInner[polygon][ring];
    }

    /** Vertex access for the boundary-file writer (importer only; not for logic). */
    public double getRingLat(int polygon, int ring, int vertex) {
        return ringLat[polygon][ring][vertex];
    }

    public double getRingLon(int polygon, int ring, int vertex) {
        return ringLon[polygon][ring][vertex];
    }
}
