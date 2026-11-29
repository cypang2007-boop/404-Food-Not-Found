package com.foodnotfound;

import org.junit.jupiter.api.Test;

import com.foodnotfound.util.GeographyUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Phase 1 tests for GeographyUtils (plan Sections 10.1, 10.2). */
class GeographyUtilsTest {

    @Test
    void haversineOneDegreeLatitudeIsAbout111Km() {
        // 1 degree of latitude ≈ 111.19 km (spec tolerance ±0.05).
        double d = GeographyUtils.haversineKm(3.0, 101.0, 4.0, 101.0);
        assertEquals(111.19, d, 0.05);
    }

    @Test
    void haversineSamePointIsZero() {
        assertEquals(0.0, GeographyUtils.haversineKm(3.11, 101.66, 3.11, 101.66), 1e-9);
    }

    @Test
    void squarePolygonCentreInsideFarPointOutsideNearEdgePointNear() {
        // A square around lat 3.0: 0.01 deg lat ≈ 1.1 km, edges 101.0 / 101.02.
        double[] lat = {3.00, 3.01, 3.01, 3.00};
        double[] lon = {101.00, 101.00, 101.02, 101.02};
        int n = 4;

        assertTrue(GeographyUtils.insideRing(3.005, 101.01, lat, lon, n), "centre should be inside");

        assertFalse(GeographyUtils.insideRing(3.05, 101.05, lat, lon, n), "far point should be outside");

        // Point 10 m north of the top edge (top edge lat ≈ 3.0100; 10 m ≈ 0.0000905 deg).
        double nearEdgeLat = 3.01 + 10.0 / 110574.0;
        assertFalse(GeographyUtils.insideRing(nearEdgeLat, 101.01, lat, lon, n),
                "point just outside the top edge");
        double distKm = GeographyUtils.distanceToRingKm(nearEdgeLat, 101.01, lat, lon, n);
        assertTrue(distKm <= 0.015, "distance ~10 m should be <= 15 m buffer, got " + distKm + " km");
        assertTrue(distKm >= 0.005, "should be roughly 10 m, got " + distKm + " km");
    }

    @Test
    void polygonWithInnerRingHoleIsNotInside() {
        // Outer square 3.00–3.02 lat; inner hole square in the middle.
        double[] outerLat = {3.00, 3.02, 3.02, 3.00};
        double[] outerLon = {101.00, 101.00, 101.02, 101.02};
        double[] holeLat = {3.005, 3.015, 3.015, 3.005};
        double[] holeLon = {101.005, 101.005, 101.015, 101.015};

        assertTrue(GeographyUtils.insideRing(3.01, 101.01, outerLat, outerLon, 4),
                "hole centre is inside the outer ring");
        assertTrue(GeographyUtils.insideRing(3.01, 101.01, holeLat, holeLon, 4),
                "hole centre is inside the hole ring too");
        assertFalse(GeographyUtils.insideRing(3.001, 101.001, holeLat, holeLon, 4),
                "point in solid area is NOT inside the hole");
    }

    @Test
    void distanceToRingForPointOnVertexIsZero() {
        double[] lat = {3.00, 3.01, 3.01, 3.00};
        double[] lon = {101.00, 101.00, 101.02, 101.02};
        assertEquals(0.0, GeographyUtils.distanceToRingKm(3.00, 101.00, lat, lon, 4), 1e-6);
    }
}
