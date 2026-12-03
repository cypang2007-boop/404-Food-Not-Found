package com.foodnotfound.pipeline;

import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;

import com.foodnotfound.exception.DatasetException;

/**
 * Phase 3a quality-report counters and writer (plan Section 20 metrics).
 * Plain int counters + parallel String[] keys for per-relation/per-origin
 * breakdowns - no Collections (master rule 2). Counts only; never a precise
 * user location (there is none in the offline pipeline anyway).
 */
public class QualityReport {

    private int rawRecords;
    private int nodes;
    private int ways;
    private int relations;
    private int malformed;
    private int missingName;
    private int invalidCoordinates;
    private int manualReview;
    private int outOfRange;
    private int accepted;
    private int hasCuisineTag;

    // Per-compound exclusion counts (parallel arrays).
    private final String[] excludedByCompoundIds = new String[8];
    private final int[] excludedByCompoundCounts = new int[8];
    private int excludedByCompoundCount = 0;

    // Edge-distance bands for points OUTSIDE all compounds (0-5, 5-10, 10-15,
    // 15-30, 30-60 m; anything farther counts as ">60").
    private final int[] edgeBands = new int[6];

    // Accepted per nearest origin (parallel arrays).
    private final String[] originIds = new String[16];
    private final int[] originCounts = new int[16];
    private int originEntryCount = 0;

    /** Count one raw record and its OSM type. */
    public void countRaw(String osmType) {
        rawRecords++;
        if ("node".equals(osmType)) {
            nodes++;
        } else if ("way".equals(osmType)) {
            ways++;
        } else if ("relation".equals(osmType)) {
            relations++;
        }
    }

    public void countMalformed() { malformed++; }
    public void countMissingName() { missingName++; }
    public void countInvalidCoordinates() { invalidCoordinates++; }
    public void countManualReview() { manualReview++; }
    public void countOutOfRange() { outOfRange++; }
    public void countAccepted() { accepted++; }
    public void countHasCuisineTag() { hasCuisineTag++; }

    /**
     * Count one exclusion attributed to a compound (by relation id).
     * Precondition: relationId is one of the four compounds.
     * Postcondition: that compound's count increases (first-seen creates it).
     */
    public void countExcludedByCompound(String relationId) {
        for (int i = 0; i < excludedByCompoundCount; i++) {
            if (excludedByCompoundIds[i].equals(relationId)) {
                excludedByCompoundCounts[i]++;
                return;
            }
        }
        if (excludedByCompoundCount < excludedByCompoundIds.length) {
            excludedByCompoundIds[excludedByCompoundCount] = relationId;
            excludedByCompoundCounts[excludedByCompoundCount] = 1;
            excludedByCompoundCount++;
        }
    }

    /**
     * Count one outside point into an edge-distance band.
     * Precondition: metres >= 0 (distance outside the nearest compound edge).
     * Postcondition: exactly one band counter increases.
     */
    public void countEdgeBand(double metres) {
        if (metres <= 5) {
            edgeBands[0]++;
        } else if (metres <= 10) {
            edgeBands[1]++;
        } else if (metres <= 15) {
            edgeBands[2]++;
        } else if (metres <= 30) {
            edgeBands[3]++;
        } else if (metres <= 60) {
            edgeBands[4]++;
        } else {
            edgeBands[5]++;
        }
    }

    /**
     * Count one accepted record against its nearest origin.
     * Precondition: originId is a coverage origin id (G01..).
     * Postcondition: that origin's accepted count increases.
     */
    public void countAcceptedPerOrigin(String originId) {
        for (int i = 0; i < originEntryCount; i++) {
            if (originIds[i].equals(originId)) {
                originCounts[i]++;
                return;
            }
        }
        if (originEntryCount < originIds.length) {
            originIds[originEntryCount] = originId;
            originCounts[originEntryCount] = 1;
            originEntryCount++;
        }
    }

    /** raw = accepted + manual_review + rejected/excluded (accounting check). */
    public int accountedTotal() {
        return accepted + manualReview + missingName + invalidCoordinates + outOfRange
                + totalExcluded();
    }

    private int totalExcluded() {
        int total = 0;
        for (int i = 0; i < excludedByCompoundCount; i++) {
            total += excludedByCompoundCounts[i];
        }
        return total;
    }

    public int getRawRecords() { return rawRecords; }
    public int getAccepted() { return accepted; }
    public int getManualReview() { return manualReview; }

    /**
     * Write the key=value report with PrintWriter, preserving the previous
     * version as <file>.bak (Framework V4: keep the last good dataset).
     * Precondition: counters are final (called once after the run).
     * Postcondition: path holds one key=value line per metric and the previous
     * version (if any) is at path.bak.
     * @throws DatasetException when the file cannot be written.
     */
    public void write(String path) {
        File out = new File(path);
        File bak = new File(path + ".bak");
        if (out.exists()) {
            bak.delete();
            out.renameTo(bak); // best effort; copy fallback not needed for a report
        }
        try (PrintWriter w = new PrintWriter(out, "UTF-8")) {
            w.println("#schema=data_quality_report.v1");
            w.println("raw_records=" + rawRecords);
            w.println("nodes=" + nodes);
            w.println("ways=" + ways);
            w.println("relations=" + relations);
            w.println("malformed=" + malformed);
            w.println("missing_name=" + missingName);
            w.println("invalid_coordinates=" + invalidCoordinates);
            w.println("manual_review=" + manualReview);
            w.println("out_of_range=" + outOfRange);
            w.println("accepted=" + accepted);
            w.println("has_cuisine_tag=" + hasCuisineTag);
            for (int i = 0; i < excludedByCompoundCount; i++) {
                w.println("excluded_by_compound_" + excludedByCompoundIds[i]
                        + "=" + excludedByCompoundCounts[i]);
            }
            w.println("edge_band_0_5m=" + edgeBands[0]);
            w.println("edge_band_5_10m=" + edgeBands[1]);
            w.println("edge_band_10_15m=" + edgeBands[2]);
            w.println("edge_band_15_30m=" + edgeBands[3]);
            w.println("edge_band_30_60m=" + edgeBands[4]);
            w.println("edge_band_over_60m=" + edgeBands[5]);
            for (int i = 0; i < originEntryCount; i++) {
                w.println("accepted_per_origin_" + originIds[i] + "=" + originCounts[i]);
            }
            w.println("accounting_total=" + accountedTotal());
            w.println("accounting_check=" + (accountedTotal() == rawRecords ? "PASS" : "FAIL"));
            if (w.checkError()) {
                throw new IOException("PrintWriter reported an error");
            }
        } catch (IOException e) {
            throw new DatasetException("Cannot write " + path, e);
        }
    }
}
