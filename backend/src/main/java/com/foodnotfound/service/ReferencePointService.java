package com.foodnotfound.service;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;

import com.foodnotfound.exception.DatasetException;
import com.foodnotfound.model.ReferencePoint;
import com.foodnotfound.util.GeographyUtils;

/**
 * Loads data/reference_points.txt into a ReferencePoint[] + pointCount (never a
 * Collection, master rule 2). Answers "which origin is nearest?" at request time
 * (plan Section 10.4). The count is NEVER hardcoded — every loop runs to pointCount.
 *
 * File reading uses File.exists()/File.canRead() checks plus BufferedReader
 * (WIX1002 PrintWriter + BufferedReader + File checks topic, master rule 13).
 *
 * Privacy: user lat/lon are used only to compute distances and are never logged
 * or written anywhere (plan 10.4).
 */
public class ReferencePointService {

    /**
     * Result of a nearest-origin query (plan 10.4 / decisions D7, D8).
     * Arrays (not Collections) so it can travel to controllers unchanged.
     */
    public static class NearestOriginResult {
        public final String suggestedOriginId;
        public final String suggestedName;
        public final double distanceKm;
        public final boolean uncertain;
        public final boolean farFromCampus;
        /** All enabled points sorted by distance (originId + km), nearest first. */
        public final String[] alternativeIds;
        public final double[] alternativeDistanceKm;

        NearestOriginResult(String suggestedOriginId, String suggestedName, double distanceKm,
                            boolean uncertain, boolean farFromCampus,
                            String[] alternativeIds, double[] alternativeDistanceKm) {
            this.suggestedOriginId = suggestedOriginId;
            this.suggestedName = suggestedName;
            this.distanceKm = distanceKm;
            this.uncertain = uncertain;
            this.farFromCampus = farFromCampus;
            this.alternativeIds = alternativeIds;
            this.alternativeDistanceKm = alternativeDistanceKm;
        }
    }

    public static final double MAX_COVERAGE_RADIUS_KM = 5.0;

    // Overloaded method-calls (WIX1002 overloading topic): load(String) with the
    // default path plus load(String, String) for tests.

    private ReferencePoint[] points = new ReferencePoint[16];
    private int pointCount = 0;
    private boolean loaded = false;
    // Lines skipped as corrupt by the most recent load() call (header excluded).
    private int skippedLines = 0;

    /**
     * Append one point, growing the array with System.arraycopy when full.
     * Precondition: p is not null.
     * Postcondition: pointCount has increased by one; points[pointCount-1] == p.
     */
    private void addPoint(ReferencePoint p) {
        if (pointCount == points.length) {
            ReferencePoint[] bigger = new ReferencePoint[points.length * 2];
            System.arraycopy(points, 0, bigger, 0, points.length);
            points = bigger;
        }
        points[pointCount++] = p;
    }

    /**
     * Load the given reference-points file. The '#schema' line, the column header
     * row ("originId|...") and blank lines are skipped silently; bad data lines
     * are counted and skipped (DatasetException per line is caught, per plan
     * Section 20); a file with no usable rows stops the loader.
     * Precondition: filePath points to the reference_points.txt format (13
     * pipe-separated columns, # lines are comments, first data-format line is the
     * column header).
     * Postcondition: on success, pointCount equals the number of parsed rows,
     * getSkippedLines() reports corrupt rows (0 for a clean file), and loaded is
     * true; on failure a DatasetException is thrown.
     * @throws DatasetException when the file is missing, unreadable, or contains
     * no usable rows at all.
     */
    public void load(String filePath) {
        // File checks before reading (WIX1002 File topic, master rule 13).
        File file = new File(filePath);
        if (!file.exists()) {
            throw new DatasetException("Reference points file missing: " + filePath);
        }
        if (!file.canRead()) {
            throw new DatasetException("Reference points file not readable: " + filePath);
        }
        int skipped = 0;
        boolean sawHeader = false;
        // try-with-resources closes the reader even when a bad line throws.
        try (BufferedReader reader = new BufferedReader(new FileReader(file, java.nio.charset.StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) {
                    continue; // schema/comment line
                }
                // The column header row ("originId|name|lat|...") is part of the
                // file format, not a bad data row: skip it once, uncounted.
                if (!sawHeader && line.startsWith("originId|")) {
                    sawHeader = true;
                    continue;
                }
                try {
                    addPoint(parseLine(line));
                } catch (Exception e) {
                    // One corrupt row must not kill the whole file (plan 6.3):
                    // skip the line, keep a count, report it.
                    skipped++;
                }
            }
        } catch (IOException e) {
            throw new DatasetException("Cannot read reference points file: " + filePath, e);
        }
        if (pointCount == 0) {
            throw new DatasetException("No usable rows in " + filePath + " (skipped " + skipped + " bad lines)");
        }
        skippedLines = skipped;
        if (skipped > 0) {
            System.out.println("[ReferencePointService] skipped " + skipped + " bad line(s) in " + filePath);
        }
        loaded = true;
    }

    /**
     * How many lines the last load() skipped as corrupt (header row not counted).
     * Precondition: load() has run at least once.
     * Postcondition: returns 0 for a well-formed reference_points.txt.
     */
    public int getSkippedLines() {
        return skippedLines;
    }

    /**
     * Parse one data row into a ReferencePoint.
     * Precondition: line is non-empty, not a comment, and fields are separated
     * by '|'; lat/lon/radiusKm columns are parseable numbers.
     * Postcondition: returns a fully populated ReferencePoint.
     * @throws DatasetException when the row does not have 13 columns.
     * @throws NumberFormatException when a numeric column cannot be parsed (the
     * caller catches it and counts the row as skipped).
     */
    private ReferencePoint parseLine(String line) {
        String[] f = line.split("\\|", -1);
        if (f.length < 13) {
            throw new DatasetException("Bad reference_points row (expected 13 columns): " + line);
        }
        return new ReferencePoint(
                f[0], f[1],
                Double.parseDouble(f[2]), Double.parseDouble(f[3]),
                f[4], f[5],
                Double.parseDouble(f[6]),
                Boolean.parseBoolean(f[7].trim()),
                f[8], f[9], f[10], f[11], f[12]);
    }

    /**
     * Lazy load of the default file (backend run from the repo root).
     * Postcondition: loaded is true when this returns.
     */
    private void ensureLoaded() {
        if (!loaded) {
            load("data/reference_points.txt");
        }
    }

    /**
     * A copy of every loaded point (copy constructor keeps callers from mutating
     * the service's internal array by reference).
     * Precondition: load() has succeeded (or the default file is readable).
     * Postcondition: returned array length == getPointCount(); changing the
     * returned array's elements does not affect this service.
     */
    public ReferencePoint[] getPoints() {
        ensureLoaded();
        ReferencePoint[] copy = new ReferencePoint[pointCount];
        for (int i = 0; i < pointCount; i++) {
            copy[i] = new ReferencePoint(points[i]);
        }
        return copy;
    }

    /**
     * Number of rows loaded (never a hardcoded constant — rule 10).
     * Precondition: the file has been loaded.
     * Postcondition: returns the count of parsed rows.
     */
    public int getPointCount() {
        ensureLoaded();
        return pointCount;
    }

    /**
     * Coverage origins = enabled AND BOUNDARY_AND_ORIGIN (plan rule 10).
     * Precondition: the file has been loaded.
     * Postcondition: returned array length equals the number of coverage origins
     * (may differ from pointCount); order matches the file order.
     */
    public ReferencePoint[] getCoverageOrigins() {
        ensureLoaded();
        ReferencePoint[] tmp = new ReferencePoint[pointCount];
        int n = 0;
        for (int i = 0; i < pointCount; i++) {
            if (points[i].isCoverageOrigin()) {
                tmp[n++] = points[i];
            }
        }
        ReferencePoint[] origins = new ReferencePoint[n];
        System.arraycopy(tmp, 0, origins, 0, n);
        return origins;
    }

    /**
     * Nearest enabled point over ALL enabled points (plan 10.4), with uncertainty
     * flags. accuracyM = browser geolocation accuracy in metres (use 0 if unknown).
     * Precondition: at least one enabled point exists; lat in [-90, 90]; lon in
     * [-180, 180]; accuracyM >= 0.
     * Postcondition: returns a result whose suggested origin is the enabled point
     * with the smallest Haversine distance; alternatives are sorted by distance.
     * Never logs lat/lon (plan 10.4 privacy rule).
     * @throws IllegalArgumentException when the coordinates are out of range.
     */
    public NearestOriginResult nearestOrigin(double lat, double lon, double accuracyM) {
        ensureLoaded();
        if (lat < -90 || lat > 90 || lon < -180 || lon > 180) {
            throw new IllegalArgumentException("Coordinates out of range");
        }
        // Build parallel arrays of (point, distance) for enabled points only.
        ReferencePoint[] cands = new ReferencePoint[pointCount];
        double[] cDist = new double[pointCount];
        int k = 0;
        for (int i = 0; i < pointCount; i++) {
            if (points[i].isEnabled()) {
                cands[k] = points[i];
                cDist[k] = GeographyUtils.haversineKm(lat, lon, points[i].getLat(), points[i].getLon());
                k++;
            }
        }
        // Selection sort by distance (tiny n; hand-written, no Collections).
        for (int i = 0; i < k - 1; i++) {
            int best = i;
            for (int j = i + 1; j < k; j++) {
                if (cDist[j] < cDist[best]) {
                    best = j;
                }
            }
            ReferencePoint tp = cands[i]; cands[i] = cands[best]; cands[best] = tp;
            double td = cDist[i]; cDist[i] = cDist[best]; cDist[best] = td;
        }
        double bestKm = cDist[0];
        // D7: uncertain when the device accuracy is poor or the top two origins
        // are within 150 m of each other (a near-tie).
        boolean uncertain = accuracyM > 150
                || (k > 1 && (cDist[1] - cDist[0]) * 1000.0 < 150);
        // D8: more than 3 km from every origin -> suggest All Origins / manual.
        boolean farFromCampus = bestKm > 3.0;
        String[] altIds = new String[k];
        double[] altKm = new double[k];
        for (int i = 0; i < k; i++) {
            altIds[i] = cands[i].getOriginId();
            altKm[i] = round1(cDist[i]);
        }
        return new NearestOriginResult(cands[0].getOriginId(), cands[0].getName(),
                round1(bestKm), uncertain, farFromCampus, altIds, altKm);
    }

    /** Round to one decimal place for display (never used in comparisons). */
    private static double round1(double km) {
        return Math.round(km * 10.0) / 10.0;
    }
}
