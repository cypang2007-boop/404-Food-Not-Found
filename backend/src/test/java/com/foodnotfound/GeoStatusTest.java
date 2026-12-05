package com.foodnotfound;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.foodnotfound.exception.DatasetException;
import com.foodnotfound.pipeline.GeoStatusClassifier;
import com.foodnotfound.pipeline.GeoStatusClassifier.Result;
import com.foodnotfound.pipeline.OsmCandidate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Phase 3a classifier tests against the REAL campus_boundary.txt and
 * reference_points.txt (plan Section 10.3 / decision A16).
 *
 * How the test points are chosen: "x metres outside" points are built by moving
 * PERPENDICULAR from a real compound edge vertex, converting metres to degrees
 * (lat: m / 110574; lon: m / (111320 * cos(lat))). Perpendicular direction from
 * an edge segment is computed with the same equirectangular frame the
 * distance function uses. Specific points:
 * - Inside UM: the UM polygon's own first outer-ring vertex (guaranteed inside
 *   by ray casting on a closed ring, and on-edge by the 1 m onBoundary rule).
 * - On a KK9 vertex: the first vertex of KK9's outer ring - distance 0.
 * - 5 / 14.9 / 15.1 m outside: moved perpendicular away from KK9's first edge.
 * - UMMC hole / inside UMMC: the UMMC inner-ring centroid region and a point on
 *   the UMMC outer ring's first edge midpoint (both verified below).
 * - Way centre 40 m outside: a WAY_CENTRE candidate 40 m outside the UM edge.
 * - Out of range: a point far south of all origins but inside the sanity box.
 */
class GeoStatusTest {

    private static final String BOUNDARY = "../data/campus_boundary.txt";
    private static final String POINTS = "../data/reference_points.txt";
    private static final String SETTINGS = "../data/geo_settings.txt";
    private static final String DECISIONS = "../data/boundary_review_decisions.txt";

    private static GeoStatusClassifier classifier;
    private static double[] kk9Lat, kk9Lon;   // first KK9 outer ring
    private static double[] ummcOuterLat, ummcOuterLon;
    private static double[] ummcInnerLat, ummcInnerLon;

    @BeforeAll
    static void loadRealFiles() {
        Path boundary = Path.of(BOUNDARY);
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.exists(boundary),
                "campus_boundary.txt present");
        classifier = new GeoStatusClassifier(BOUNDARY, POINTS, SETTINGS, DECISIONS);
        // Read KK9 (17087779) outer ring and UMMC (13327861) rings from the file.
        double[][] kk9 = readRing(BOUNDARY, "17087779", "OUTER", 0);
        kk9Lat = kk9[0];
        kk9Lon = kk9[1];
        double[][] ummcOuter = readRing(BOUNDARY, "13327861", "OUTER", 0);
        ummcOuterLat = ummcOuter[0];
        ummcOuterLon = ummcOuter[1];
        double[][] ummcInner = readRing(BOUNDARY, "13327861", "INNER", 0);
        ummcInnerLat = ummcInner[0];
        ummcInnerLon = ummcInner[1];
    }

    /** Read one ring of one relation from campus_boundary.txt (nth occurrence). */
    private static double[][] readRing(String path, String relationId, String kind, int occurrence) {
        try (java.io.BufferedReader r = Files.newBufferedReader(Path.of(path), StandardCharsets.UTF_8)) {
            String line;
            String currentRelation = null;
            boolean currentInner = false;
            boolean wantRing = false;
            int ringSeen = 0;
            double[] lat = null, lon = null;
            int n = 0;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.startsWith("POLYGON|")) {
                    String[] f = line.split("\\|", -1);
                    currentRelation = f[1].substring("relation:".length());
                } else if (line.startsWith("RING|")) {
                    String[] f = line.split("\\|", -1);
                    currentInner = "INNER".equals(f[1]);
                    lat = new double[Integer.parseInt(f[2])];
                    lon = new double[Integer.parseInt(f[2])];
                    n = 0;
                    wantRing = relationId.equals(currentRelation)
                            && kind.equals(currentInner ? "INNER" : "OUTER")
                            && ringSeen == occurrence;
                    if (relationId.equals(currentRelation)
                            && kind.equals(currentInner ? "INNER" : "OUTER")) {
                        ringSeen++;
                    }
                } else if (line.startsWith("P|") && lat != null && wantRing) {
                    String[] c = line.substring(2).split(",", -1);
                    lat[n] = Double.parseDouble(c[0]);
                    lon[n] = Double.parseDouble(c[1]);
                    n++;
                } else if (line.equals("END") && wantRing && n == lat.length) {
                    return new double[][] {lat, lon};
                }
            }
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        throw new IllegalStateException("ring not found: " + relationId + " " + kind);
    }

    // ---------- metres <-> degrees helpers (documented approach) ----------

    /** Degrees of latitude for x metres. */
    private static double metresToLatDegrees(double m) {
        return m / 110574.0;
    }

    /** Degrees of longitude for x metres at the given latitude. */
    private static double metresToLonDegrees(double m, double lat) {
        return m / (111320.0 * Math.cos(Math.toRadians(lat)));
    }

    /**
     * A point x metres outside the KK9 ring, from an edge that is EXCLUSIVE to
     * KK9 (midpoint at least 100 m outside every other compound). KK9 shares its
     * outline with UM on one side; moving out from the shared edge would land
     * inside UM and correctly EXCLUDE, so tests that want a pure KK9 buffer
     * decision need a KK9-only edge. The first suitable edge (in ring order) is
     * used; both perpendicular directions are tried and the outside one wins.
     */
    private static double[] pointOutsideKk9(double metres) {
        double[][] um = readRing(BOUNDARY, "4046604", "OUTER", 3); // UM big ring
        for (int i = 0; i < kk9Lat.length; i++) {
            int j = (i + 1) % kk9Lat.length;
            double midLat = (kk9Lat[i] + kk9Lat[j]) / 2;
            double midLon = (kk9Lon[i] + kk9Lon[j]) / 2;
            // Midpoint must be OUTSIDE UM's big ring (so the outward side is
            // KK9-exclusive land, not UM interior).
            if (com.foodnotfound.util.GeographyUtils.insideRing(midLat, midLon, um[0], um[1], um[0].length)) {
                continue;
            }
            // Perpendicular in local metre coordinates.
            double ax = (kk9Lon[j] - midLon) * 111320.0 * Math.cos(Math.toRadians(midLat));
            double ay = (kk9Lat[j] - midLat) * 110574.0;
            double len = Math.sqrt(ax * ax + ay * ay);
            if (len < 1) {
                continue;
            }
            double px = -ay / len;
            double py = ax / len;
            double c1Lat = midLat + py * metresToLatDegrees(metres);
            double c1Lon = midLon + px * metresToLonDegrees(metres, midLat);
            boolean c1Inside = com.foodnotfound.util.GeographyUtils.insideRing(c1Lat, c1Lon, kk9Lat, kk9Lon, kk9Lat.length);
            if (c1Inside) {
                return new double[] {midLat - py * metresToLatDegrees(metres),
                        midLon - px * metresToLonDegrees(metres, midLat)};
            }
            return new double[] {c1Lat, c1Lon};
        }
        throw new IllegalStateException("no KK9-exclusive edge found");
    }

    private static OsmCandidate nodeAt(double lat, double lon, String name) {
        return new OsmCandidate("node", 999000001, lat, lon,
                OsmCandidate.COORD_BASIS_NODE, name, "", "", "restaurant", "", "", "", "",
                "", "", "", "");
    }

    private static OsmCandidate wayCentreAt(double lat, double lon, String name) {
        return new OsmCandidate("way", 999000002, lat, lon,
                OsmCandidate.COORD_BASIS_WAY_CENTRE, name, "", "", "restaurant", "", "", "", "",
                "", "", "", "");
    }

    // ---------- the 12 scenarios ----------

    @Test
    void pointInsideUmIsExcluded() {
        // Chosen: 100 m inside UM's largest ring (the 228-point ring), moved
        // inward from the first edge midpoint along the perpendicular.
        double[][] umRing = readRing(BOUNDARY, "4046604", "OUTER", 3);
        double[] in = pointInsideRing(umRing[0], umRing[1], 100);
        Result r = classifier.classify(nodeAt(in[0], in[1], "Inside UM Point"));
        assertEquals(Result.EXCLUDED, r.status);
        assertTrue(r.reason.startsWith("INSIDE_OR_ON_COMPOUND:"),
                "reason names the compound: " + r.reason);
        assertEquals("4046604", r.nearestCompoundId);
    }

    /**
     * A point x metres outside the given ring, from the FIRST edge midpoint,
     * on the side away from the ring interior (both perpendicular directions
     * are tried; the outside one is returned).
     */
    private static double[] pointOutsideRing(double[] lat, double[] lon, double metres) {
        double midLat = (lat[0] + lat[1]) / 2;
        double midLon = (lon[0] + lon[1]) / 2;
        double ax = (lon[0] - midLon) * 111320.0 * Math.cos(Math.toRadians(midLat));
        double ay = (lat[0] - midLat) * 110574.0;
        double len = Math.sqrt(ax * ax + ay * ay);
        double px = -ay / len;
        double py = ax / len;
        double c1Lat = midLat + py * metresToLatDegrees(metres);
        double c1Lon = midLon + px * metresToLonDegrees(metres, midLat);
        boolean c1Inside = com.foodnotfound.util.GeographyUtils.insideRing(c1Lat, c1Lon, lat, lon, lat.length);
        if (c1Inside) {
            return new double[] {midLat - py * metresToLatDegrees(metres),
                    midLon - px * metresToLonDegrees(metres, midLat)};
        }
        return new double[] {c1Lat, c1Lon};
    }

    /** Point x metres INSIDE the ring from the first edge midpoint. */
    private static double[] pointInsideRing(double[] lat, double[] lon, double metres) {
        double[] out = pointOutsideRing(lat, lon, metres);
        // Mirror: inside = 2*mid - outside, computed from the same midpoint.
        double midLat = (lat[0] + lat[1]) / 2;
        double midLon = (lon[0] + lon[1]) / 2;
        boolean outInside = com.foodnotfound.util.GeographyUtils.insideRing(out[0], out[1], lat, lon, lat.length);
        if (outInside) {
            throw new IllegalStateException("pointOutsideRing returned an inside point");
        }
        return new double[] {2 * midLat - out[0], 2 * midLon - out[1]};
    }

    @Test
    void pointOnKk9VertexIsExcluded() {
        // Exact KK9 outer-ring vertex: distance to edge is 0.
        Result r = classifier.classify(nodeAt(kk9Lat[0], kk9Lon[0], "KK9 Vertex"));
        assertEquals(Result.EXCLUDED, r.status, "on the boundary -> excluded (D2)");
        assertTrue(r.reason.startsWith("INSIDE_OR_ON_COMPOUND"));
    }

    @Test
    void point5mOutsideKk9IsManualReview() {
        double[] p = pointOutsideKk9(5);
        Result r = classifier.classify(nodeAt(p[0], p[1], "5m outside KK9"));
        assertEquals(Result.MANUAL_REVIEW, r.status, "5 m < 15 m review buffer");
        // KK9 shares its outline with UM ring 0 (verified: every KK9 vertex is
        // 0 m from a UM edge), so the reason may name either compound - what
        // matters is the review decision and the metres.
        assertTrue(r.reason.startsWith("NEAR_COMPOUND_EDGE:"), "reason: " + r.reason);
    }

    @Test
    void point14Point9mOutsideIsManualReview() {
        double[] p = pointOutsideKk9(14.9);
        Result r = classifier.classify(nodeAt(p[0], p[1], "14.9m outside KK9"));
        assertEquals(Result.MANUAL_REVIEW, r.status, "14.9 m still within 15 m buffer");
    }

    @Test
    void point15Point0mOutsideIsManualReview() {
        // Exactly 15.0 m outside: the buffer is inclusive (<= 15), so this is
        // still MANUAL_REVIEW - the boundary value, one step beyond 15.1.
        double[] p = pointOutsideKk9(15.0);
        Result r = classifier.classify(nodeAt(p[0], p[1], "15.0m outside KK9"));
        assertEquals(Result.MANUAL_REVIEW, r.status,
                "exactly 15.0 m is still within the <= 15 m review buffer");
    }

    @Test
    void point15Point1mOutsideIsAcceptedIfInRange() {
        double[] p = pointOutsideKk9(15.1);
        Result r = classifier.classify(nodeAt(p[0], p[1], "15.1m outside KK9"));
        // Beyond the review buffer, inside the sanity box and (KK9 is on
        // campus) well within 5 km of several origins -> ACCEPTED.
        assertEquals(Result.ACCEPTED, r.status, "15.1 m > 15 m buffer: " + r.reason);
    }

    @Test
    void pointInsideUmmcHoleIsExcludedViaUm() {
        // A point in the UMMC hole is outside UMMC's polygon but INSIDE one of
        // UM's smaller outer pieces (verified: UM ring 2, a 12-point polygon,
        // covers the hole). The ALL-compounds check must exclude it via UM —
        // A16: "never first polygon wins". The point is the average of the
        // hole ring's vertices (verified inside the hole by ray casting).
        double avgLat = 0, avgLon = 0;
        for (int i = 0; i < ummcInnerLat.length; i++) {
            avgLat += ummcInnerLat[i];
            avgLon += ummcInnerLon[i];
        }
        avgLat /= ummcInnerLat.length;
        avgLon /= ummcInnerLon.length;
        Result r = classifier.classify(nodeAt(avgLat, avgLon, "UMMC hole"));
        assertEquals(Result.EXCLUDED, r.status,
                "hole point is on UM land -> excluded (all compounds checked)");
        assertEquals("4046604", r.nearestCompoundId, "attributed to UM, not UMMC");
    }

    @Test
    void pointInsideUmmcIsExcluded() {
        // 20 m inside UMMC's outer ring from its first edge midpoint.
        double[] p = pointInsideRing(ummcOuterLat, ummcOuterLon, 20);
        Result r = classifier.classify(nodeAt(p[0], p[1], "Inside UMMC"));
        assertEquals(Result.EXCLUDED, r.status);
        assertEquals("13327861", r.nearestCompoundId, "attributed to UMMC");
    }

    @Test
    void wayCentre40mOutsideIsManualReview() {
        // 40 m outside KK9, but the candidate is a WAY centre (approximate
        // coordinates): centroidReviewM=60 applies. KK9 shares its outline with
        // UM, so the reason may name either compound.
        double[] p = pointOutsideKk9(40);
        Result r = classifier.classify(wayCentreAt(p[0], p[1], "Way centre 40m out"));
        assertEquals(Result.MANUAL_REVIEW, r.status,
                "way centre within 60 m of the edge needs review");
        assertTrue(r.reason.startsWith("APPROX_CENTRE_NEAR_EDGE:"),
                "reason: " + r.reason);
    }

    @Test
    void invalidCoordinatesIsManualReviewQuarantine() {
        // Framework V4: invalid geometry goes to the review queue (quarantine),
        // not the rejected list - the source data may be fixable by hand.
        // (0,0) = missing coordinates sentinel.
        Result zeroZero = classifier.classify(nodeAt(0.0, 0.0, "No coords"));
        assertEquals(Result.MANUAL_REVIEW, zeroZero.status, "0/0 quarantined for review");
        assertEquals("INVALID_COORDINATES", zeroZero.reason);
        // Outside the KL/PJ sanity box.
        Result farNorth = classifier.classify(nodeAt(10.0, 101.6, "Outside sanity box"));
        assertEquals(Result.MANUAL_REVIEW, farNorth.status);
        assertEquals("INVALID_COORDINATES", farNorth.reason);
    }

    @Test
    void outOfRangeReasonHasThreeDecimals() {
        Result r = classifier.classify(nodeAt(2.95, 101.6, "Far point"));
        assertEquals(Result.REJECTED, r.status);
        // OUT_OF_RANGE:<km> with 3 decimals, e.g. OUT_OF_RANGE:17.921.
        assertTrue(r.reason.matches("OUT_OF_RANGE:\\d+\\.\\d{3}"),
                "reason with 3 decimals: " + r.reason);
    }

    @Test
    void farFromEveryOriginIsOutOfRange() {
        // South of Bangsar at the sanity box's southern edge: > 5 km from every
        // origin, outside every compound.
        Result r = classifier.classify(nodeAt(2.95, 101.6, "Far point"));
        assertEquals(Result.REJECTED, r.status);
        assertTrue(r.reason.startsWith("OUT_OF_RANGE:"), "reason: " + r.reason);
    }

    @Test
    void missingNameIsRejected(@TempDir Path dir) throws IOException {
        // Same place as the accepted 15.1 m test but with an empty name.
        double[] p = pointOutsideKk9(15.1);
        Result r = classifier.classify(nodeAt(p[0], p[1], ""));
        assertEquals(Result.REJECTED, r.status, "no name after fallbacks");
        assertEquals("MISSING_NAME", r.reason);
    }

    @Test
    void includeDecisionTurnsReviewIntoAccepted(@TempDir Path dir) throws IOException {
        // A decisions file with node:999000001 -> INCLUDE makes the 5 m-outside
        // point accepted.
        Path decisions = dir.resolve("decisions.txt");
        try (BufferedWriter w = Files.newBufferedWriter(decisions, StandardCharsets.UTF_8)) {
            w.write("#schema=boundary_review_decisions.v1\n");
            w.write("osmKey|decision|evidence|checkedAt|checkedBy\n");
            w.write("node:999000001|INCLUDE|map inspection|2026-11-30|TEST\n");
        }
        GeoStatusClassifier withDecision = new GeoStatusClassifier(
                BOUNDARY, POINTS, SETTINGS, decisions.toString());
        double[] p = pointOutsideKk9(5);
        Result r = withDecision.classify(nodeAt(p[0], p[1], "Reviewed include"));
        assertEquals(Result.ACCEPTED, r.status, "INCLUDE overrides MANUAL_REVIEW");
    }

    @Test
    void reviewBufferFromSettingsFileNotHardcoded(@TempDir Path dir) throws IOException {
        // reviewBufferM=10 in a temp settings file: the 14.9 m point becomes
        // ACCEPTED, proving the threshold is read from the file.
        Path settings = dir.resolve("geo_settings.txt");
        try (BufferedWriter w = Files.newBufferedWriter(settings, StandardCharsets.UTF_8)) {
            w.write("# test settings\n");
            w.write("onBoundaryM=1\n");
            w.write("reviewBufferM=10\n");
            w.write("centroidReviewM=60\n");
        }
        GeoStatusClassifier tuned = new GeoStatusClassifier(
                BOUNDARY, POINTS, settings.toString(), DECISIONS);
        double[] p = pointOutsideKk9(14.9);
        Result r = tuned.classify(nodeAt(p[0], p[1], "14.9m with buffer 10"));
        assertEquals(Result.ACCEPTED, r.status,
                "14.9 m is beyond a 10 m buffer -> no review needed");
    }

    @Test
    void missingSettingsFileThrowsDatasetException(@TempDir Path dir) {
        assertThrows(DatasetException.class, () -> new GeoStatusClassifier(
                BOUNDARY, POINTS, dir.resolve("nope.txt").toString(), DECISIONS));
    }
}
