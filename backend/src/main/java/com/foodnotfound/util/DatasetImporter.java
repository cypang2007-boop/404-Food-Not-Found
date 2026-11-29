package com.foodnotfound.util;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.io.PrintWriter;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

import com.foodnotfound.api.OpenStreetMapService;
import com.foodnotfound.exception.APIServiceException;
import com.foodnotfound.model.ReferencePoint;
import com.foodnotfound.pipeline.OverpassQueryBuilder;
import com.foodnotfound.service.ReferencePointService;

/**
 * Phase 2 offline pipeline runner (plan Sections 9 and 21.2): talks to the real
 * Overpass API for the union of the coverage origins' circles and saves the raw
 * reply untouched under data/raw/. No cleaning yet — that is Phase 3a.
 *
 * Modes:
 *   --fetch-only         count query, then data query; save raw + query + meta
 *   --coverage-check     MAIN_GATE-only vs all-origins counts (G06/G07 delta)
 *   --compare-exclusion  counts with/without the Overpass area subtraction
 *
 * Run from the repo root (Phase 1 convention: data/ is relative to the root):
 *   java -cp backend/target/classes com.foodnotfound.util.DatasetImporter --fetch-only
 */
public class DatasetImporter {

    private static final String DEFAULT_REFERENCE_POINTS = "data/reference_points.txt";
    private static final String RAW_DIR = "data/raw";

    private static final DateTimeFormatter TS_FORMAT =
            DateTimeFormatter.ofPattern("yyyyMMdd_HHmm");

    /**
     * Entry point. Args: one of the three mode flags.
     * Precondition: args holds exactly one known mode flag.
     * Postcondition: files under data/raw/ are written on success; on an API
     * failure a clear fallback message is printed and the JVM exits 1 without
     * a stack trace.
     */
    public static void main(String[] args) {
        String mode = args.length > 0 ? args[0] : "";
        try {
            if ("--fetch-only".equals(mode)) {
                runFetchOnly();
            } else if ("--coverage-check".equals(mode)) {
                runCoverageCheck();
            } else if ("--compare-exclusion".equals(mode)) {
                runCompareExclusion();
            } else {
                System.out.println("Usage: DatasetImporter <--fetch-only|--coverage-check|--compare-exclusion>");
                System.exit(1);
            }
        } catch (APIServiceException e) {
            // Catch meaningfully (master rule 4): keep the last good file and
            // tell the developer about the manual fallback (plan Section 9.4).
            System.out.println();
            System.out.println("OVERPASS UNAVAILABLE: " + e.getMessage());
            System.out.println("Manual fallback: open https://overpass-turbo.eu, paste the query from");
            System.out.println("data/raw/overpass_<timestamp>_query.txt, run it, then use");
            System.out.println("Export -> raw data and save the file as data/raw/overpass_<timestamp>.txt");
            System.out.println("(plan Section 9.4). No numbers were invented.");
            System.exit(1);
        }
    }

    /**
     * Shared start: load the reference points from the Phase 1 file.
     * Precondition: data/reference_points.txt exists and is well-formed.
     * Postcondition: returns a loaded service (pointCount from the file).
     */
    private static ReferencePointService loadService() {
        ReferencePointService service = new ReferencePointService();
        service.load(DEFAULT_REFERENCE_POINTS);
        return service;
    }

    /**
     * --fetch-only: run the count query, then the data query, and save the raw
     * reply, the query text and a meta file under data/raw/.
     * Precondition: reference points load; Overpass reachable.
     * Postcondition: data/raw/overpass_<ts>.txt (untouched tab-separated reply),
     * ..._query.txt and ..._meta.txt exist; a row report is printed.
     * @throws APIServiceException when Overpass fails after retries.
     */
    private static void runFetchOnly() {
        ReferencePointService service = loadService();
        ReferencePoint[] origins = service.getCoverageOrigins();
        System.out.println("coverage origins: " + origins.length);
        OpenStreetMapService osm = new OpenStreetMapService();

        // 1) count query (small JSON reply) for the record + report.
        String countReply = osm.postQuery(OverpassQueryBuilder.buildCountQuery(origins, origins.length));
        String ts = newTimestamp();
        String base = RAW_DIR + "/overpass_" + ts;
        // Meta lines are key=value, one per line (plan Section 20 style).
        StringBuilder metaText = new StringBuilder();
        for (String metaLine : countMetaLines(countReply)) {
            metaText.append(metaLine).append('\n');
        }
        writeTextFile(base + "_meta.txt", metaText.toString());

        // 2) data query: save the query text and the raw tab-separated reply.
        String query = OverpassQueryBuilder.buildDataQuery(origins, origins.length, false);
        writeTextFile(base + "_query.txt", query);
        String dataReply = osm.postQuery(query);
        writeTextFile(base + ".txt", dataReply);

        printRowReport(base + ".txt");
        System.out.println("wrote: " + base + ".txt, " + base + "_query.txt, " + base + "_meta.txt");
    }

    /**
     * --coverage-check: count with MAIN_GATE origins only, then with all
     * coverage origins; append the delta to the newest meta file.
     * Precondition: reference points load; Overpass reachable.
     * Postcondition: the G06/G07 incremental coverage is printed and appended
     * to data/raw/overpass_<ts>_meta.txt.
     * @throws APIServiceException when Overpass fails after retries.
     */
    private static void runCoverageCheck() {
        ReferencePointService service = loadService();
        ReferencePoint[] all = service.getCoverageOrigins();

        // Split: only MAIN_GATE points vs everything (V3 incremental check).
        ReferencePoint[] gatesOnly = new ReferencePoint[all.length];
        int gateCount = 0;
        for (int i = 0; i < all.length; i++) {
            if ("MAIN_GATE".equals(all[i].getType())) {
                gatesOnly[gateCount++] = all[i];
            }
        }
        ReferencePoint[] gates = new ReferencePoint[gateCount];
        System.arraycopy(gatesOnly, 0, gates, 0, gateCount);

        System.out.println("MAIN_GATE origins: " + gateCount + ", all coverage origins: " + all.length);
        OpenStreetMapService osm = new OpenStreetMapService();

        String gatesJson = osm.postQuery(OverpassQueryBuilder.buildCountQuery(gates, gates.length));
        String allJson = osm.postQuery(OverpassQueryBuilder.buildCountQuery(all, all.length));

        long totalGatesValue = CountJsonParser.extractTotal(gatesJson);
        long totalAllValue = CountJsonParser.extractTotal(allJson);
        long extra = totalAllValue - totalGatesValue;

        String report = "coverage_gates_total=" + totalGatesValue
                + "\ncoverage_all_total=" + totalAllValue
                + "\ncoverage_extra_from_G06_G07=" + extra + "\n";
        System.out.println("MAIN_GATE only: " + totalGatesValue + " elements");
        System.out.println("all origins:    " + totalAllValue + " elements");
        System.out.println("extra from G06/G07 (college entrances): " + extra + " elements");

        String ts = newTimestamp();
        String metaPath = RAW_DIR + "/overpass_" + ts + "_meta.txt";
        appendTextFile(metaPath, report);
        System.out.println("appended to: " + metaPath);
    }

    /**
     * --compare-exclusion: count with and without the optional Overpass area
     * subtraction. Information only — Java polygon checks remain authoritative.
     * Precondition: reference points load; Overpass reachable.
     * Postcondition: the difference is printed (no file written).
     * @throws APIServiceException when Overpass fails after retries.
     */
    private static void runCompareExclusion() {
        ReferencePointService service = loadService();
        ReferencePoint[] origins = service.getCoverageOrigins();
        OpenStreetMapService osm = new OpenStreetMapService();

        // The count query never excludes by itself, so compare DATA-query forms:
        // build both, convert to count-style by swapping the output statement,
        // then run both and report the delta (information only, plan Section 9.2).
        String withoutQuery = OverpassQueryBuilder.buildDataQuery(origins, origins.length, false);
        String withQuery = OverpassQueryBuilder.buildDataQuery(origins, origins.length, true);
        String withoutCount = toCountQuery(withoutQuery);
        String withCount = toCountQuery(withQuery);

        long totalWithout = CountJsonParser.extractTotal(osm.postQuery(withoutCount));
        long totalWith = CountJsonParser.extractTotal(osm.postQuery(withCount));
        long dropped = totalWithout - totalWith;

        System.out.println("elements WITHOUT area subtraction: " + totalWithout);
        System.out.println("elements WITH area subtraction:    " + totalWith);
        System.out.println("the optional area subtraction would drop: " + dropped + " elements");
        System.out.println("(information only: the subtraction is OFF by default; Java polygon");
        System.out.println(" validation in Phase 3 is the final authority)");
    }

    /**
     * Turn a data query into a count query for comparison purposes: swap the CSV
     * output declaration for JSON and the "out center;" tail for "out count;".
     * Precondition: query is a data query built by OverpassQueryBuilder.
     * Postcondition: returns a valid query whose reply is a count JSON.
     */
    private static String toCountQuery(String dataQuery) {
        // Replace the [out:csv(...)] declaration (first ']' on the first line).
        int declEnd = dataQuery.indexOf(']');
        String rest = dataQuery.substring(declEnd + 1);
        // Replace the trailing "out center;" with "out count;".
        int outIdx = rest.lastIndexOf("out center;");
        String body = outIdx >= 0 ? rest.substring(0, outIdx) : rest;
        return "[out:json]" + body + "out count;";
    }

    /**
     * Parse the small count reply into key=value meta lines: the osm_base
     * timestamp plus total/node/way/relation counts (parsing itself lives in
     * CountJsonParser, kept separate so tests can exercise it without network).
     * Precondition: reply is an Overpass [out:json] count body, e.g.
     * {"elements":[...],"timestamp_osm_base":"..."} where each element carries
     * "type":"node"/"way"/"relation" and "count":N.
     * Postcondition: returns lines like timestamp_osm_base=2026-11-29T...,
     * total=123, node=..., way=..., relation=... .
     */
    public static String[] countMetaLines(String countReply) {
        String osmBase = CountJsonParser.extractString(countReply, "timestamp_osm_base");
        return new String[] {
                "timestamp_osm_base=" + osmBase,
                "total=" + CountJsonParser.extractTotal(countReply),
                "node=" + CountJsonParser.extractTypeCount(countReply, "node"),
                "way=" + CountJsonParser.extractTypeCount(countReply, "way"),
                "relation=" + CountJsonParser.extractTypeCount(countReply, "relation")
        };
    }

    // ---------- file helpers ----------

    /**
     * Timestamp string for file names, e.g. 20261129_2103.
     * Postcondition: unique per minute; two runs in the same minute share a name.
     */
    private static String newTimestamp() {
        return LocalDateTime.now().format(TS_FORMAT);
    }

    /**
     * Write text to a .tmp file first, then rename (plan refresh-safety style),
     * using PrintWriter (master rule 13).
     * Precondition: path's parent directory exists (data/raw/); content non-null.
     * Postcondition: path holds content; a failed write never leaves a partial
     * final file (only a .tmp that can be ignored).
     */
    private static void writeTextFile(String path, String content) {
        File tmp = new File(path + ".tmp");
        File out = new File(path);
        try (PrintWriter w = new PrintWriter(tmp, "UTF-8")) {
            w.print(content);
            if (w.checkError()) {
                throw new IOException("PrintWriter reported an error");
            }
        } catch (IOException e) {
            throw new APIServiceException("Cannot write " + tmp, e);
        }
        if (!tmp.renameTo(out)) {
            // Windows can refuse the rename if the target exists; delete first.
            out.delete();
            if (!tmp.renameTo(out)) {
                throw new APIServiceException("Cannot rename " + tmp + " to " + out);
            }
        }
    }

    /**
     * Append lines to a text file (PrintWriter in append mode).
     * Precondition: the parent directory exists.
     * Postcondition: the file contains its previous content plus the lines.
     */
    private static void appendTextFile(String path, String content) {
        File out = new File(path);
        try (PrintWriter w = new PrintWriter(new java.io.FileWriter(out, true))) {
            w.print(content);
            if (w.checkError()) {
                throw new IOException("PrintWriter reported an error");
            }
        } catch (IOException e) {
            throw new APIServiceException("Cannot append to " + path, e);
        }
    }

    /**
     * Print the row report for a saved raw CSV reply: header columns, data rows,
     * rows per ::type, rows with empty ::lat/::lon (ways must have centres) and
     * rows with an empty name.
     * Precondition: path points to the saved tab-separated Overpass CSV.
     * Postcondition: a short count report is printed to stdout.
     */
    private static void printRowReport(String path) {
        File file = new File(path);
        if (!file.exists() || !file.canRead()) {
            System.out.println("row report skipped: " + path + " not readable");
            return;
        }
        int dataRows = 0;
        int nodes = 0, ways = 0, relations = 0;
        int missingCoords = 0;
        int missingName = 0;
        String header = "";
        try (BufferedReader r = new BufferedReader(new FileReader(file))) {
            String line = r.readLine(); // header
            if (line != null) {
                header = line;
            }
            while ((line = r.readLine()) != null) {
                if (line.trim().isEmpty()) {
                    continue;
                }
                dataRows++;
                String[] f = line.split("\t", -1);
                // CSV column order (OverpassQueryBuilder): ::type ::id ::lat ::lon name ...
                String type = f.length > 0 ? f[0] : "";
                String lat = f.length > 2 ? f[2] : "";
                String lon = f.length > 3 ? f[3] : "";
                String name = f.length > 4 ? f[4] : "";
                if ("node".equals(type)) {
                    nodes++;
                } else if ("way".equals(type)) {
                    ways++;
                } else if ("relation".equals(type)) {
                    relations++;
                }
                if (lat.trim().isEmpty() || lon.trim().isEmpty()) {
                    missingCoords++;
                }
                if (name.trim().isEmpty()) {
                    missingName++;
                }
            }
        } catch (IOException e) {
            System.out.println("row report failed: " + e.getMessage());
            return;
        }
        System.out.println("=== raw data report ===");
        System.out.println("header: " + header);
        System.out.println("data rows: " + dataRows);
        System.out.println("  node: " + nodes + ", way: " + ways + ", relation: " + relations);
        System.out.println("rows with empty lat/lon: " + missingCoords
                + (missingCoords > 0 ? "  (check: ways must have centre coordinates)" : ""));
        System.out.println("rows with empty name: " + missingName);
    }
}
