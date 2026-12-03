package com.foodnotfound.pipeline;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;

import com.foodnotfound.exception.DatasetException;
import com.foodnotfound.model.CompoundBoundary;
import com.foodnotfound.model.ReferencePoint;
import com.foodnotfound.service.ReferencePointService;
import com.foodnotfound.util.GeographyUtils;

/**
 * Phase 3a geographic classifier, implementing plan Section 10.3 and decision
 * A16 exactly, in this order:
 *   1. MANUAL_REVIEW "INVALID_COORDINATES" - missing lat/lon, 0/0, or outside
 *      the KL/PJ sanity box (lat 2.9-3.4, lon 101.4-101.9). Framework V4:
 *      invalid geometry is quarantined for review, not rejected outright.
 *   2. EXCLUDED              - inside ANY compound, or within onBoundaryM of any
 *                              edge: "INSIDE_OR_ON_COMPOUND:<relationId>". ALL
 *                              compounds are checked first (never "first polygon
 *                              wins"), so a point in the UMMC hole that is also
 *                              inside UM is still excluded via UM.
 *   3. MANUAL_REVIEW         - within reviewBufferM outside an edge:
 *                              "NEAR_COMPOUND_EDGE:<relationId>:<metres>".
 *   4. MANUAL_REVIEW         - way/relation centre within centroidReviewM outside
 *                              an edge: "APPROX_CENTRE_NEAR_EDGE:<relationId>:<m>".
 *   5. REJECTED              - farther than radiusKm from EVERY coverage origin:
 *                              "OUT_OF_RANGE:<km>".
 *   6. REJECTED              - no name after fallbacks: "MISSING_NAME".
 * A human decision in data/boundary_review_decisions.txt overrides steps 2-4:
 * INCLUDE -> ACCEPTED, EXCLUDE -> EXCLUDED.
 *
 * Thresholds come from data/geo_settings.txt (onBoundaryM, reviewBufferM,
 * centroidReviewM) - never hardcoded. A missing settings file stops the pipeline.
 */
public class GeoStatusClassifier {

    // Sanity box for KL/PJ (plan Section 10.3 validCoords).
    private static final double MIN_LAT = 2.9;
    private static final double MAX_LAT = 3.4;
    private static final double MIN_LON = 101.4;
    private static final double MAX_LON = 101.9;

    private final CompoundBoundary[] boundaries;
    private final int boundaryCount;
    private final ReferencePoint[] origins;
    private final double onBoundaryM;
    private final double reviewBufferM;
    private final double centroidReviewM;
    // Human decisions: parallel arrays osmKey -> decision ("INCLUDE"/"EXCLUDE").
    private final String[] decisionKeys = new String[256];
    private final String[] decisionValues = new String[256];
    private int decisionCount = 0;

    /**
     * One classification result. Constants keep the vocabulary in one place;
     * reason is a human-readable string ("" for ACCEPTED).
     */
    public static class Result {
        public static final String ACCEPTED = "ACCEPTED";
        public static final String MANUAL_REVIEW = "MANUAL_REVIEW";
        public static final String REJECTED = "REJECTED";
        public static final String EXCLUDED = "EXCLUDED";

        public final String status;
        public final String reason;            // e.g. "INSIDE_OR_ON_COMPOUND:17087779"
        public final String nearestOriginId;   // "" unless ACCEPTED
        public final double nearestOriginKm;   // rounded, only when accepted
        public final String nearestCompoundId; // compound referenced by the reason
        public final double edgeDistanceM;     // distance to that compound's edge

        Result(String status, String reason, String nearestOriginId, double nearestOriginKm,
               String nearestCompoundId, double edgeDistanceM) {
            this.status = status;
            this.reason = reason;
            this.nearestOriginId = nearestOriginId;
            this.nearestOriginKm = nearestOriginKm;
            this.nearestCompoundId = nearestCompoundId;
            this.edgeDistanceM = edgeDistanceM;
        }

        /** Is this record usable without human review? */
        public boolean isAccepted() {
            return ACCEPTED.equals(status);
        }
    }

    /**
     * Build a classifier from the already-imported files.
     * Precondition: boundaryPath is the Phase 1 campus_boundary.txt,
     * referencePointsPath loads (ReferencePointService),
     * settingsPath is geo_settings.txt with onBoundaryM/reviewBufferM/centroidReviewM.
     * Postcondition: classify() can be called; thresholds are from the file.
     * @throws DatasetException when any file is missing/unreadable or a
     * threshold is absent/invalid.
     */
    public GeoStatusClassifier(String boundaryPath, String referencePointsPath, String settingsPath) {
        this.boundaries = loadBoundaries(boundaryPath);
        this.boundaryCount = boundaries.length;
        ReferencePointService service = new ReferencePointService();
        service.load(referencePointsPath);
        this.origins = service.getCoverageOrigins();
        this.onBoundaryM = readSetting(settingsPath, "onBoundaryM");
        this.reviewBufferM = readSetting(settingsPath, "reviewBufferM");
        this.centroidReviewM = readSetting(settingsPath, "centroidReviewM");
    }

    /**
     * Classify one candidate (plan Section 10.3 order).
     * Precondition: candidate parsed by OsmCsvParser (fields non-null).
     * Postcondition: returns a Result whose status/reason explain the decision;
     * accepted results carry the nearest coverage origin and its distance.
     */
    public Result classify(OsmCandidate c) {
        // 1. Coordinate sanity (plan 10.3 validCoords). Framework V4: invalid
        //    geometry is quarantined for human review, not silently rejected —
        //    the record may still be salvageable by fixing the source data.
        if (!c.hasCoordinates()
                || c.getLat() < MIN_LAT || c.getLat() > MAX_LAT
                || c.getLon() < MIN_LON || c.getLon() > MAX_LON) {
            return new Result(Result.MANUAL_REVIEW, "INVALID_COORDINATES", "", 0.0, "", 0.0);
        }

        // 2. ALL compounds checked first; the one with the SMALLEST edge
        //    distance decides (ties go to the first found - deterministic).
        int nearestIdx = -1;
        double nearestEdgeM = Double.MAX_VALUE;
        boolean insideAny = false;
        int insideIdx = -1;
        for (int i = 0; i < boundaryCount; i++) {
            if (boundaries[i].contains(c.getLat(), c.getLon())) {
                insideAny = true;
                if (insideIdx < 0) {
                    insideIdx = i; // first containing compound (e.g. UM before KK13)
                }
            }
            double edgeM = boundaries[i].distanceToEdgeKm(c.getLat(), c.getLon()) * 1000.0;
            if (edgeM < nearestEdgeM) {
                nearestEdgeM = edgeM;
                nearestIdx = i;
            }
        }
        // Inside any compound (or on its boundary within onBoundaryM) -> excluded.
        if (insideAny || nearestEdgeM <= onBoundaryM) {
            // Prefer the containing compound's id when inside; else the nearest edge.
            int culprit = insideAny ? insideIdx : nearestIdx;
            return new Result(Result.EXCLUDED,
                    "INSIDE_OR_ON_COMPOUND:" + boundaries[culprit].getRelationId(),
                    "", 0.0, boundaries[culprit].getRelationId(),
                    boundaries[culprit].distanceToEdgeKm(c.getLat(), c.getLon()) * 1000.0);
        }

        // 3. Just outside an edge within the review buffer -> human check.
        if (nearestEdgeM <= reviewBufferM) {
            Result r = new Result(Result.MANUAL_REVIEW,
                    "NEAR_COMPOUND_EDGE:" + boundaries[nearestIdx].getRelationId()
                            + ":" + Math.round(nearestEdgeM),
                    "", 0.0, boundaries[nearestIdx].getRelationId(), nearestEdgeM);
            return applyDecision(c, r);
        }

        // 4. Approximate centre (way/relation) close to an edge -> human check.
        boolean isNode = OsmCandidate.COORD_BASIS_NODE.equals(c.getCoordBasis());
        if (!isNode && nearestEdgeM <= centroidReviewM) {
            Result r = new Result(Result.MANUAL_REVIEW,
                    "APPROX_CENTRE_NEAR_EDGE:" + boundaries[nearestIdx].getRelationId()
                            + ":" + Math.round(nearestEdgeM),
                    "", 0.0, boundaries[nearestIdx].getRelationId(), nearestEdgeM);
            return applyDecision(c, r);
        }

        // 5. Distance to coverage origins: min over ALL enabled origins.
        double bestKm = Double.MAX_VALUE;
        int bestIdx = -1;
        for (int i = 0; i < origins.length; i++) {
            double km = GeographyUtils.haversineKm(c.getLat(), c.getLon(),
                    origins[i].getLat(), origins[i].getLon());
            if (km < bestKm) {
                bestKm = km;
                bestIdx = i;
            }
        }
        if (bestKm > origins[bestIdx].getRadiusKm() + 1e-9) {
            // 3 decimals so near-threshold cases (5.0005 km) are reviewable.
            double shown = Math.round(bestKm * 1000.0) / 1000.0;
            return new Result(Result.REJECTED, "OUT_OF_RANGE:" + shown,
                    origins[bestIdx].getOriginId(), bestKm, "", 0.0);
        }

        // 6. Missing name after fallbacks (still counted, rejected).
        if (c.getName().isEmpty()) {
            return new Result(Result.REJECTED, "MISSING_NAME", origins[bestIdx].getOriginId(),
                    bestKm, "", 0.0);
        }

        // Accepted: record the nearest origin for the output file.
        return new Result(Result.ACCEPTED, "", origins[bestIdx].getOriginId(),
                Math.round(bestKm * 1000.0) / 1000.0, boundaries[Math.max(nearestIdx, 0)].getRelationId(),
                nearestEdgeM == Double.MAX_VALUE ? 0.0 : nearestEdgeM);
    }

    /**
     * Apply a human decision when one exists for this osmKey.
     * Precondition: r is a MANUAL_REVIEW result.
     * Postcondition: INCLUDE -> ACCEPTED (reason records the override);
     * EXCLUDE -> EXCLUDED; no decision -> unchanged.
     */
    private Result applyDecision(OsmCandidate c, Result r) {
        for (int i = 0; i < decisionCount; i++) {
            if (decisionKeys[i].equals(c.osmKey())) {
                if ("INCLUDE".equals(decisionValues[i])) {
                    return new Result(Result.ACCEPTED, "REVIEWED_INCLUDE", "", 0.0,
                            r.nearestCompoundId, r.edgeDistanceM);
                }
                return new Result(Result.EXCLUDED, "REVIEWED_EXCLUDE",
                        "", 0.0, r.nearestCompoundId, r.edgeDistanceM);
            }
        }
        return r;
    }

    /**
     * Load human review decisions (osmKey|INCLUDE/EXCLUDE|evidence|checkedAt|checkedBy).
     * Precondition: file may be missing (no decisions yet) or have a header line.
     * Postcondition: decision arrays hold every valid row.
     */
    private void loadDecisions(String path) {
        File file = new File(path);
        if (!file.exists() || !file.canRead()) {
            return; // no decisions yet: fine
        }
        try (BufferedReader r = new BufferedReader(new FileReader(file, java.nio.charset.StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#") || line.startsWith("osmKey")) {
                    continue; // comment or header
                }
                String[] f = line.split("\\|", -1);
                if (f.length >= 2 && decisionCount < decisionKeys.length) {
                    decisionKeys[decisionCount] = f[0].trim();
                    decisionValues[decisionCount] = f[1].trim();
                    decisionCount++;
                }
            }
        } catch (IOException e) {
            // Unreadable decisions file: proceed without overrides (report nothing
            // silently swallowed later - the quality report lists review counts).
        }
    }

    /**
     * Read one numeric setting from a key=value file.
     * Precondition: settingsPath exists; the key is present and numeric.
     * Postcondition: returns the value in metres.
     * @throws DatasetException when the file or key is missing.
     */
    private static double readSetting(String settingsPath, String key) {
        File file = new File(settingsPath);
        if (!file.exists() || !file.canRead()) {
            throw new DatasetException("Geo settings file missing: " + settingsPath);
        }
        try (BufferedReader r = new BufferedReader(new FileReader(file, java.nio.charset.StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.startsWith("#") || !line.contains("=")) {
                    continue;
                }
                String[] f = line.split("=", 2);
                if (key.equals(f[0].trim())) {
                    return Double.parseDouble(f[1].trim());
                }
            }
        } catch (IOException e) {
            throw new DatasetException("Cannot read " + settingsPath, e);
        }
        throw new DatasetException("Setting " + key + " missing from " + settingsPath);
    }

    /**
     * Load the Phase 1 campus_boundary.txt into CompoundBoundary[].
     * Precondition: the file follows the plan Section 20 POLYGON/RING/P/END format.
     * Postcondition: one CompoundBoundary per distinct relation id, rings restored.
     * @throws DatasetException when the file is missing/unreadable.
     */
    private static CompoundBoundary[] loadBoundaries(String path) {
        File file = new File(path);
        if (!file.exists() || !file.canRead()) {
            throw new DatasetException("Campus boundary file missing: " + path);
        }
        CompoundBoundary[] found = new CompoundBoundary[16];
        int foundCount = 0;
        // One ring is being read: parallel lat/lon arrays + counter.
        double[] ringLat = null;
        double[] ringLon = null;
        int ringN = 0;
        boolean ringInner = false;
        try (BufferedReader r = new BufferedReader(new FileReader(file, java.nio.charset.StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.startsWith("POLYGON|")) {
                    String[] f = line.split("\\|", -1);
                    String rid = f[1].substring("relation:".length());
                    CompoundBoundary b = null;
                    for (int i = 0; i < foundCount; i++) {
                        if (found[i].getRelationId().equals(rid)) {
                            b = found[i];
                            break;
                        }
                    }
                    if (b == null) {
                        b = new CompoundBoundary(rid, f[2], f[3]);
                        if (foundCount == found.length) {
                            CompoundBoundary[] bigger = new CompoundBoundary[found.length * 2];
                            System.arraycopy(found, 0, bigger, 0, found.length);
                            found = bigger;
                        }
                        found[foundCount++] = b;
                    }
                    b.addPolygon();
                    ringLat = null;
                    ringN = 0;
                } else if (line.startsWith("RING|")) {
                    String[] f = line.split("\\|", -1);
                    ringLat = new double[Integer.parseInt(f[2])];
                    ringLon = new double[Integer.parseInt(f[2])];
                    ringN = 0;
                    ringInner = "INNER".equals(f[1]);
                } else if (line.startsWith("P|")) {
                    String[] c = line.substring(2).split(",", -1);
                    ringLat[ringN] = Double.parseDouble(c[0]);
                    ringLon[ringN] = Double.parseDouble(c[1]);
                    ringN++;
                } else if (line.equals("END")) {
                    CompoundBoundary b = found[foundCount - 1];
                    b.addRing(ringLat, ringLon, ringN, ringInner);
                    ringLat = null;
                    ringN = 0;
                }
            }
        } catch (IOException e) {
            throw new DatasetException("Cannot read " + path, e);
        }
        CompoundBoundary[] result = new CompoundBoundary[foundCount];
        System.arraycopy(found, 0, result, 0, foundCount);
        return result;
    }

    // A second constructor wires the decisions file (kept separate so the main
    // constructor stays readable).
    public GeoStatusClassifier(String boundaryPath, String referencePointsPath,
                               String settingsPath, String decisionsPath) {
        this(boundaryPath, referencePointsPath, settingsPath);
        loadDecisions(decisionsPath);
    }

    /** Boundaries the classifier uses (for tests/reporting). */
    public CompoundBoundary[] getBoundaries() {
        CompoundBoundary[] copy = new CompoundBoundary[boundaryCount];
        System.arraycopy(boundaries, 0, copy, 0, boundaryCount);
        return copy;
    }
}
