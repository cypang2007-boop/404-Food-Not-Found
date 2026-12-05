package com.foodnotfound;

import org.junit.jupiter.api.Test;

import com.foodnotfound.model.CompoundBoundary;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Phase 1 tests for CompoundBoundary containment and edge distance. */
class CompoundBoundaryTest {

    /** Square 3.00-3.02 lat, 101.00-101.02 lon (~2.2 km per side). */
    private CompoundBoundary square() {
        CompoundBoundary b = new CompoundBoundary("99999999", "Test Square", CompoundBoundary.POLICY_EXCLUDE_ALL);
        b.addPolygon();
        b.addRing(new double[]{3.00, 3.02, 3.02, 3.00},
                  new double[]{101.00, 101.00, 101.02, 101.02}, 4, false);
        return b;
    }

    @Test
    void centreInsideIsExcluded() {
        CompoundBoundary b = square();
        assertTrue(b.contains(3.01, 101.01));
    }

    @Test
    void farPointOutsideIsNotExcluded() {
        CompoundBoundary b = square();
        assertFalse(b.contains(3.05, 101.05));
    }

    @Test
    void pointOnEdgeVertexHasZeroDistance() {
        CompoundBoundary b = square();
        // contains() is now pure geometry (inside rings only) — edge rules live
        // in GeoStatusClassifier with the geo_settings.txt thresholds. A point
        // exactly on a vertex is ON the edge: distance 0.
        assertEquals(0.0, b.distanceToEdgeKm(3.00, 101.00), 1e-9);
    }

    @Test
    void point30mOutsideIsNotExcluded() {
        CompoundBoundary b = square();
        // 30 m north of the top edge (30 m is about 0.0002713 deg of latitude).
        double lat = 3.02 + 30.0 / 110574.0;
        assertFalse(b.contains(lat, 101.01), "30 m outside must NOT be excluded");
    }

    @Test
    void point10mOutsideIsNotInsideGeometry() {
        CompoundBoundary b = square();
        double lat = 3.02 + 10.0 / 110574.0; // 10 m outside the top edge
        // Pure geometry: not inside; the near-edge review decision belongs to
        // the classifier (GeoStatusTest covers it with real thresholds).
        assertFalse(b.contains(lat, 101.01));
        assertTrue(b.distanceToEdgeKm(lat, 101.01) > 0.005, "distance ~10 m");
        assertTrue(b.distanceToEdgeKm(lat, 101.01) < 0.015, "distance ~10 m (under 15 m)");
    }

    @Test
    void polygonWithInnerRingHoleIsNotExcluded() {
        CompoundBoundary b = new CompoundBoundary("99999998", "Square with hole", CompoundBoundary.POLICY_EXCLUDE_ALL);
        b.addPolygon();
        b.addRing(new double[]{3.00, 3.02, 3.02, 3.00},
                  new double[]{101.00, 101.00, 101.02, 101.02}, 4, false);
        b.addRing(new double[]{3.005, 3.015, 3.015, 3.005},
                  new double[]{101.005, 101.005, 101.015, 101.015}, 4, true);
        // Point inside the hole: not part of the compound even though inside the
        // outer ring.
        assertFalse(b.contains(3.01, 101.01), "point in the hole is NOT inside");
        // Point in the solid area between outer ring and hole: excluded.
        assertTrue(b.contains(3.001, 101.001));
        assertEquals(2, b.getRingsInPolygon(0));
        assertTrue(b.isInnerRing(0, 1));
    }

    @Test
    void multiPolygonAnyPieceContains() {
        CompoundBoundary b = new CompoundBoundary("99999997", "Two pieces", CompoundBoundary.POLICY_EXCLUDE_ALL);
        b.addPolygon();
        b.addRing(new double[]{3.00, 3.01, 3.01, 3.00},
                  new double[]{101.00, 101.00, 101.01, 101.01}, 4, false);
        b.addPolygon();
        b.addRing(new double[]{3.10, 3.11, 3.11, 3.10},
                  new double[]{101.10, 101.10, 101.11, 101.11}, 4, false);
        assertTrue(b.contains(3.105, 101.105), "inside second piece");
        assertTrue(b.contains(3.005, 101.005), "inside first piece");
        assertFalse(b.contains(3.05, 101.05), "between pieces");
    }
}
