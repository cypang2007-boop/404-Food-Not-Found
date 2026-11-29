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
import com.foodnotfound.exception.DatasetException;
import com.foodnotfound.model.ReferencePoint;
import com.foodnotfound.pipeline.Deduplicator;
import com.foodnotfound.pipeline.GeoStatusClassifier;
import com.foodnotfound.pipeline.OsmCandidate;
import com.foodnotfound.pipeline.OsmCsvParser;
import com.foodnotfound.pipeline.OverpassQueryBuilder;
import com.foodnotfound.pipeline.QualityReport;
import com.foodnotfound.pipeline.RestaurantIdRegistry;
import com.foodnotfound.service.ReferencePointService;
import com.foodnotfound.util.TxtCodec;

/**
 * Offline pipeline runner (plan Sections 9, 20 and 21). Phase 2 modes talk to the
 * real Overpass API; the Phase 3a mode turns a saved raw file into the accepted /
 * manual-review / rejected lists plus a quality report. No IDs, no dedup, no
 * categories yet (Phases 3b/3c) — identity here is the OSM key.
 *
 * Modes:
 *   --fetch-only         count query, then data query; save raw + query + meta
 *   --coverage-check     MAIN_GATE-only vs all-origins counts (G06/G07 delta)
 *   --compare-exclusion  counts with/without the Overpass area subtraction
 *   --from-raw <file>    parse -> geo-classify -> write the Phase 3a output files
 *
 * Run from the repo root (Phase 1 convention: data/ is relative to the root):
 *   java -cp backend/target/classes com.foodnotfound.util.DatasetImporter --fetch-only
 */
public class DatasetImporter {

    private static final String DEFAULT_REFERENCE_POINTS = "data/reference_points.txt";
    private static final String RAW_DIR = "data/raw";
    private static final String CAMPUS_BOUNDARY = "data/campus_boundary.txt";
    private static final String GEO_SETTINGS = "data/geo_settings.txt";
    private static final String BOUNDARY_DECISIONS = "data/boundary_review_decisions.txt";
    // Phase 3b paths.
    private static final String CANDIDATES_ACCEPTED = "data/candidates_accepted.txt";
    private static final String CANDIDATES_IDENTIFIED = "data/candidates_identified.txt";
    private static final String ID_REGISTRY = "data/restaurant_id_registry.txt";
    private static final String DUPLICATE_QUEUE = "data/duplicate_review_queue.txt";
    private static final String DUPLICATE_DECISIONS = "data/duplicate_decisions.txt";
    private static final String DEDUP_SETTINGS = "data/dedup_settings.txt";

    private static final DateTimeFormatter TS_FORMAT =
            DateTimeFormatter.ofPattern("yyyyMMdd_HHmm");

    /**
     * Entry point. Args: one of the mode flags (--from-raw takes a file path).
     * Precondition: args holds a known mode flag.
     * Postcondition: files under data/ are written on success; on an API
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
            } else if ("--from-raw".equals(mode)) {
                if (args.length < 2) {
                    System.out.println("Usage: DatasetImporter --from-raw <rawfile>");
                    System.exit(1);
                }
                runFromRaw(args[1]);
            } else if ("--dedup-and-id".equals(mode)) {
                runDedupAndId();
            } else {
                System.out.println("Usage: DatasetImporter <--fetch-only|--coverage-check"
                        + "|--compare-exclusion|--from-raw <file>|--dedup-and-id>");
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

    // ---------- Phase 3a: --from-raw ----------

    /**
     * Parse a saved raw Overpass file, geo-classify every record, and write the
     * Phase 3a output files atomically (.tmp then rename, plan Section 12 style):
     * candidates_accepted.txt, manual_review_queue.txt, rejected_restaurants.txt,
     * data_quality_report.txt, dataset_metadata.txt.
     * Precondition: rawFile is a Phase 2 saved CSV; data/campus_boundary.txt,
     * data/reference_points.txt, data/geo_settings.txt exist (decisions file
     * optional); run from the repo root.
     * Postcondition: the five files exist and the accounting check
     * raw = accepted + review + rejected/excluded is printed as PASS/FAIL.
     * @throws DatasetException when an input file is missing/corrupt.
     */
    private static void runFromRaw(String rawFile) {
        System.out.println("parsing " + rawFile);
        OsmCsvParser parser = new OsmCsvParser();
        OsmCandidate[] candidates = parser.parse(rawFile);
        System.out.println("records parsed: " + parser.getCount()
                + " (malformed skipped: " + parser.getMalformedCount() + ")");

        GeoStatusClassifier classifier = new GeoStatusClassifier(
                CAMPUS_BOUNDARY, DEFAULT_REFERENCE_POINTS, GEO_SETTINGS, BOUNDARY_DECISIONS);
        QualityReport report = new QualityReport();

        // Classify into three parallel lists (arrays + counters, no Collections).
        int n = candidates.length;
        OsmCandidate[] accepted = new OsmCandidate[n];
        GeoStatusClassifier.Result[] acceptedResults = new GeoStatusClassifier.Result[n];
        int acceptedCount = 0;
        OsmCandidate[] review = new OsmCandidate[n];
        GeoStatusClassifier.Result[] reviewResults = new GeoStatusClassifier.Result[n];
        int reviewCount = 0;
        OsmCandidate[] rejected = new OsmCandidate[n];
        GeoStatusClassifier.Result[] rejectedResults = new GeoStatusClassifier.Result[n];
        int rejectedCount = 0;

        for (int i = 0; i < n; i++) {
            OsmCandidate c = candidates[i];
            GeoStatusClassifier.Result r = classifier.classify(c);
            report.countRaw(c.getOsmType());
            if (!c.getCuisineRaw().isEmpty()) {
                report.countHasCuisineTag();
            }
            switch (r.status) {
                case GeoStatusClassifier.Result.ACCEPTED:
                    accepted[acceptedCount] = c;
                    acceptedResults[acceptedCount++] = r;
                    report.countAccepted();
                    report.countAcceptedPerOrigin(r.nearestOriginId);
                    // Edge bands are for points OUTSIDE all compounds.
                    report.countEdgeBand(r.edgeDistanceM);
                    break;
                case GeoStatusClassifier.Result.MANUAL_REVIEW:
                    review[reviewCount] = c;
                    reviewResults[reviewCount++] = r;
                    report.countManualReview();
                    if ("INVALID_COORDINATES".equals(r.reason)) {
                        // V4: invalid geometry is quarantined in the review queue;
                        // still counted separately in the quality report.
                        report.countInvalidCoordinates();
                    }
                    report.countEdgeBand(r.edgeDistanceM);
                    break;
                case GeoStatusClassifier.Result.EXCLUDED:
                    rejected[rejectedCount] = c;
                    rejectedResults[rejectedCount++] = r;
                    // Reason format INSIDE_OR_ON_COMPOUND:<relationId>.
                    String relId = r.reason.substring(r.reason.indexOf(':') + 1);
                    report.countExcludedByCompound(relId);
                    break;
                default: // REJECTED
                    rejected[rejectedCount] = c;
                    rejectedResults[rejectedCount++] = r;
                    if ("MISSING_NAME".equals(r.reason)) {
                        report.countMissingName();
                    } else { // OUT_OF_RANGE (INVALID_COORDINATES goes to review, V4)
                        report.countOutOfRange();
                    }
                    break;
            }
        }

        writeAccepted(accepted, acceptedResults, acceptedCount);
        writeReviewQueue(review, reviewResults, reviewCount);
        writeRejected(rejected, rejectedResults, rejectedCount);
        report.write("data/data_quality_report.txt");
        writeMetadata(rawFile);

        System.out.println("=== Phase 3a result ===");
        System.out.println("raw records: " + report.getRawRecords());
        System.out.println("accepted: " + acceptedCount);
        System.out.println("manual review: " + reviewCount);
        System.out.println("rejected/excluded: " + rejectedCount);
        boolean pass = report.accountedTotal() == report.getRawRecords();
        System.out.println("accounting check: " + (pass ? "PASS" : "FAIL")
                + " (" + report.accountedTotal() + " accounted vs " + report.getRawRecords() + " raw)");

        // Ten nearest manual-review records for the student to look at.
        printNearestReview(review, reviewResults, reviewCount);
    }

    /**
     * Write candidates_accepted.txt (TxtCodec escaping on every field).
     * Precondition: arrays hold acceptedCount valid entries.
     * Postcondition: the file exists with a #schema line, a header line and one
     * row per accepted candidate.
     */
    // ---------- Phase 3b: --dedup-and-id ----------

    /**
     * Read candidates_accepted.txt -> Deduplicator -> RestaurantIdRegistry ->
     * write candidates_identified.txt, restaurant_id_registry.txt and
     * duplicate_review_queue.txt, and append the Phase 3b counters to the
     * quality report. All writes atomic with .bak preservation.
     * Precondition: Phase 3a ran (candidates_accepted.txt exists); the dedup
     * settings file exists; run from the repo root.
     * Postcondition: the three files exist; identified_total = accepted -
     * auto_merged is printed as PASS/FAIL.
     * @throws DatasetException when an input file is missing/corrupt.
     */
    private static void runDedupAndId() {
        OsmCandidate[] candidates = readCandidatesAccepted();
        int acceptedCount = candidates.length;
        System.out.println("candidates loaded: " + acceptedCount);

        Deduplicator dedup = new Deduplicator(DEDUP_SETTINGS, DUPLICATE_DECISIONS);
        Deduplicator.DuplicatePair[] pairs = new Deduplicator.DuplicatePair[acceptedCount];
        int[] pairCount = {0};
        Deduplicator.DedupedCandidate[] survivors = dedup.dedup(candidates, acceptedCount, pairs, pairCount);
        System.out.println("auto-merged: " + dedup.getAutoMerged()
                + ", duplicate candidates flagged: " + dedup.getDuplicateCandidatesFlagged()
                + ", exact osm duplicates: " + dedup.getExactOsmDuplicates());

        // Permanent IDs: the registry remembers the previous build; the previous
        // candidates file provides names/coords for re-identification.
        String today = LocalDateTime.now().toLocalDate().toString();
        RestaurantIdRegistry registry = new RestaurantIdRegistry(ID_REGISTRY, today, CANDIDATES_IDENTIFIED);
        String[] ids = registry.assignIds(survivors);
        registry.save();
        System.out.println("new ids: " + registry.getNewIds()
                + ", reused: " + registry.getReusedIds()
                + ", reidentified: " + registry.getReidentifiedIds()
                + ", missing in source: " + registry.getMissingInSource());

        writeIdentified(survivors, ids);
        writeDuplicateQueue(pairs, pairCount[0]);
        appendQualityReport(dedup, registry, survivors.length, acceptedCount);

        System.out.println("=== Phase 3b result ===");
        System.out.println("accepted (input): " + acceptedCount);
        System.out.println("auto-merged: " + dedup.getAutoMerged());
        System.out.println("identified_total: " + survivors.length);
        boolean pass = survivors.length == acceptedCount - dedup.getAutoMerged();
        System.out.println("sum check: " + (pass ? "PASS" : "FAIL")
                + " (identified " + survivors.length + " vs accepted - merged "
                + (acceptedCount - dedup.getAutoMerged()) + ")");

        // First 15 flagged pairs for the report.
        int shown = Math.min(pairCount[0], 15);
        System.out.println("first " + shown + " duplicate-candidate pairs:");
        for (int i = 0; i < shown; i++) {
            Deduplicator.DuplicatePair p = pairs[i];
            System.out.println((i + 1) + ". \"" + p.nameA + "\" <-> \"" + p.nameB + "\" - "
                    + Math.round(p.metres) + " m (" + p.keyA + " / " + p.keyB + ")");
        }
    }

    /**
     * Read candidates_accepted.txt back into OsmCandidate form (BufferedReader +
     * TxtCodec; the raw Overpass file is NOT re-parsed). The three Phase 3a
     * trailing columns (nearestOriginId, nearestOriginKm, minCompoundEdgeM) are
     * carried in the class-level extraXxx arrays, aligned by index with the
     * returned candidates (they are passthrough values, not dedup inputs).
     * Precondition: the Phase 3a output exists.
     * Postcondition: returns one candidate per data row; extraCount == length.
     * @throws DatasetException when the file is missing or unreadable.
     */
    private static String[] extraOriginId = new String[0];
    private static String[] extraOriginKm = new String[0];
    private static String[] extraEdgeM = new String[0];
    private static String[] extraKeys = new String[0];

    private static OsmCandidate[] readCandidatesAccepted() {
        File file = new File(CANDIDATES_ACCEPTED);
        if (!file.exists() || !file.canRead()) {
            throw new DatasetException("Run --from-raw first: " + CANDIDATES_ACCEPTED + " is missing");
        }
        OsmCandidate[] items = new OsmCandidate[64];
        String[] keys = new String[64];
        String[] originIds = new String[64];
        String[] originKms = new String[64];
        String[] edgeMs = new String[64];
        int count = 0;
        try (BufferedReader r = new BufferedReader(new FileReader(file))) {
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#") || line.startsWith("osmKey")) {
                    continue;
                }
                String[] f = line.split("\\|", -1);
                // Layout: osmKey|name|lat|lon|coordBasis|amenity|shop|cuisineRaw|brand|
                //         address|openingHoursRaw|website|dietHalal|dietVegetarian|
                //         nearestOriginId|nearestOriginKm|minCompoundEdgeM
                if (f.length < 17) {
                    continue; // corrupt row: skip
                }
                String key = TxtCodec.unescape(f[0]);
                int colon = key.indexOf(':');
                String type = key.substring(0, colon);
                long id = Long.parseLong(key.substring(colon + 1));
                OsmCandidate c = new OsmCandidate(type, id,
                        Double.parseDouble(f[2]), Double.parseDouble(f[3]),
                        f[4], TxtCodec.unescape(f[1]), "", TxtCodec.unescape(f[8]),
                        TxtCodec.unescape(f[5]), TxtCodec.unescape(f[6]),
                        TxtCodec.unescape(f[7]), TxtCodec.unescape(f[12]),
                        TxtCodec.unescape(f[13]), TxtCodec.unescape(f[9]),
                        TxtCodec.unescape(f[10]), TxtCodec.unescape(f[11]), "");
                if (count == items.length) {
                    items = growCandidates(items);
                    keys = growStrings(keys);
                    originIds = growStrings(originIds);
                    originKms = growStrings(originKms);
                    edgeMs = growStrings(edgeMs);
                }
                items[count] = c;
                keys[count] = key;
                originIds[count] = f[14];
                originKms[count] = f[15];
                edgeMs[count] = f[16];
                count++;
            }
        } catch (IOException e) {
            throw new DatasetException("Cannot read " + CANDIDATES_ACCEPTED, e);
        }
        OsmCandidate[] result = new OsmCandidate[count];
        System.arraycopy(items, 0, result, 0, count);
        extraKeys = new String[count];
        extraOriginId = new String[count];
        extraOriginKm = new String[count];
        extraEdgeM = new String[count];
        System.arraycopy(keys, 0, extraKeys, 0, count);
        System.arraycopy(originIds, 0, extraOriginId, 0, count);
        System.arraycopy(originKms, 0, extraOriginKm, 0, count);
        System.arraycopy(edgeMs, 0, extraEdgeM, 0, count);
        return result;
    }

    private static OsmCandidate[] growCandidates(OsmCandidate[] old) {
        OsmCandidate[] bigger = new OsmCandidate[old.length * 2];
        System.arraycopy(old, 0, bigger, 0, old.length);
        return bigger;
    }

    private static String[] growStrings(String[] old) {
        String[] bigger = new String[old.length * 2];
        System.arraycopy(old, 0, bigger, 0, old.length);
        return bigger;
    }

    /**
     * The Phase 3a trailing columns for a survivor's osmKey (passthrough):
     * {nearestOriginId, nearestOriginKm, minCompoundEdgeM}; empty strings when
     * the key is absent (e.g. a merged winner whose extras were read under its
     * own key, so this almost never misses).
     */
    private static String[] extraFor(String osmKey) {
        for (int i = 0; i < extraKeys.length; i++) {
            if (extraKeys[i].equals(osmKey)) {
                return new String[] {extraOriginId[i], extraOriginKm[i], extraEdgeM[i]};
            }
        }
        return new String[] {"", "", ""};
    }

    /**
     * Write candidates_identified.txt: candidates_accepted columns with
     * restaurantId first and aliases appended.
     * Precondition: survivors/ids arrays aligned.
     * Postcondition: the file exists (atomic write, .bak kept).
     */
    private static void writeIdentified(Deduplicator.DedupedCandidate[] survivors, String[] ids) {
        writeAtomically(CANDIDATES_IDENTIFIED, new TextWriter() {
            @Override public void write(PrintWriter w) {
                w.println("#schema=candidates_identified.v1|source=Member 2 Phase 3b");
                w.println("restaurantId|osmKey|name|lat|lon|coordBasis|amenity|shop|cuisineRaw|brand"
                        + "|address|openingHoursRaw|website|dietHalal|dietVegetarian|aliases"
                        + "|nearestOriginId|nearestOriginKm|minCompoundEdgeM");
                for (int i = 0; i < survivors.length; i++) {
                    OsmCandidate c = survivors[i].candidate;
                    String[] extra = extraFor(c.osmKey());
                    w.println(ids[i]
                            + "|" + TxtCodec.escape(c.osmKey())
                            + "|" + TxtCodec.escape(c.getName())
                            + "|" + c.getLat() + "|" + c.getLon()
                            + "|" + c.getCoordBasis()
                            + "|" + TxtCodec.escape(c.getAmenity())
                            + "|" + TxtCodec.escape(c.getShop())
                            + "|" + TxtCodec.escape(c.getCuisineRaw())
                            + "|" + TxtCodec.escape(c.getBrand())
                            + "|" + TxtCodec.escape(c.getAddress())
                            + "|" + TxtCodec.escape(c.getOpeningHoursRaw())
                            + "|" + TxtCodec.escape(c.getWebsite())
                            + "|" + TxtCodec.escape(c.getDietHalal())
                            + "|" + TxtCodec.escape(c.getDietVegetarian())
                            + "|" + survivors[i].aliasesJoined()
                            + "|" + extra[0] + "|" + extra[1] + "|" + extra[2]);
                }
            }
        });
    }

    /**
     * Write duplicate_review_queue.txt: one row per flagged pair.
     * Precondition: pairs[0..count-1] valid.
     * Postcondition: the file exists (atomic write, .bak kept).
     */
    private static void writeDuplicateQueue(Deduplicator.DuplicatePair[] pairs, int count) {
        final int n = count;
        final Deduplicator.DuplicatePair[] p = pairs;
        writeAtomically(DUPLICATE_QUEUE, new TextWriter() {
            @Override public void write(PrintWriter w) {
                w.println("#schema=duplicate_review_queue.v1|source=Member 2 Phase 3b");
                w.println("osmKeyA|osmKeyB|nameA|nameB|metres");
                for (int i = 0; i < n; i++) {
                    w.println(TxtCodec.escape(p[i].keyA)
                            + "|" + TxtCodec.escape(p[i].keyB)
                            + "|" + TxtCodec.escape(p[i].nameA)
                            + "|" + TxtCodec.escape(p[i].nameB)
                            + "|" + Math.round(p[i].metres));
                }
            }
        });
    }

    /**
     * Append the Phase 3b counters to data_quality_report.txt.
     * Precondition: the Phase 3a report exists.
     * Postcondition: the counters are appended as key=value lines.
     */
    private static void appendQualityReport(Deduplicator dedup, RestaurantIdRegistry registry,
                                            int identifiedTotal, int acceptedCount) {
        File out = new File("data/data_quality_report.txt");
        try (PrintWriter w = new PrintWriter(new java.io.FileWriter(out, true))) {
            w.println("exact_osm_duplicates=" + dedup.getExactOsmDuplicates());
            w.println("auto_merged=" + dedup.getAutoMerged());
            w.println("duplicate_candidates_flagged=" + dedup.getDuplicateCandidatesFlagged());
            w.println("distinct_brands_with_branches=" + dedup.getBranchPairsKept());
            w.println("new_ids=" + registry.getNewIds());
            w.println("reused_ids=" + registry.getReusedIds());
            w.println("reidentified_ids=" + registry.getReidentifiedIds());
            w.println("missing_in_source=" + registry.getMissingInSource());
            w.println("identified_total=" + identifiedTotal);
            if (w.checkError()) {
                throw new IOException("PrintWriter reported an error");
            }
        } catch (IOException e) {
            throw new DatasetException("Cannot append to data/data_quality_report.txt", e);
        }
    }

    private static void writeAccepted(OsmCandidate[] c, GeoStatusClassifier.Result[] r, int count) {
        writeAtomically("data/candidates_accepted.txt", new TextWriter() {
            @Override public void write(PrintWriter w) {
                w.println("#schema=candidates_accepted.v1|source=Member 2 Phase 3a");
                w.println("osmKey|name|lat|lon|coordBasis|amenity|shop|cuisineRaw|brand|address"
                        + "|openingHoursRaw|website|dietHalal|dietVegetarian|nearestOriginId"
                        + "|nearestOriginKm|minCompoundEdgeM");
                for (int i = 0; i < count; i++) {
                    OsmCandidate cand = c[i];
                    w.println(TxtCodec.escape(cand.osmKey())
                            + "|" + TxtCodec.escape(cand.getName())
                            + "|" + cand.getLat() + "|" + cand.getLon()
                            + "|" + cand.getCoordBasis()
                            + "|" + TxtCodec.escape(cand.getAmenity())
                            + "|" + TxtCodec.escape(cand.getShop())
                            + "|" + TxtCodec.escape(cand.getCuisineRaw())
                            + "|" + TxtCodec.escape(cand.getBrand())
                            + "|" + TxtCodec.escape(cand.getAddress())
                            + "|" + TxtCodec.escape(cand.getOpeningHoursRaw())
                            + "|" + TxtCodec.escape(cand.getWebsite())
                            + "|" + TxtCodec.escape(cand.getDietHalal())
                            + "|" + TxtCodec.escape(cand.getDietVegetarian())
                            + "|" + r[i].nearestOriginId
                            + "|" + r[i].nearestOriginKm
                            + "|" + Math.round(r[i].edgeDistanceM));
                }
            }
        });
    }

    /**
     * Write manual_review_queue.txt.
     * Precondition: arrays hold reviewCount valid entries.
     * Postcondition: the file exists with schema + header + one row per record.
     */
    private static void writeReviewQueue(OsmCandidate[] c, GeoStatusClassifier.Result[] r, int count) {
        writeAtomically("data/manual_review_queue.txt", new TextWriter() {
            @Override public void write(PrintWriter w) {
                w.println("#schema=manual_review_queue.v1|source=Member 2 Phase 3a");
                w.println("osmKey|name|lat|lon|reason|nearestCompound|edgeDistanceM");
                for (int i = 0; i < count; i++) {
                    w.println(TxtCodec.escape(c[i].osmKey())
                            + "|" + TxtCodec.escape(c[i].getName())
                            + "|" + c[i].getLat() + "|" + c[i].getLon()
                            + "|" + TxtCodec.escape(r[i].reason)
                            + "|" + r[i].nearestCompoundId
                            + "|" + Math.round(r[i].edgeDistanceM));
                }
            }
        });
    }

    /**
     * Write rejected_restaurants.txt.
     * Precondition: arrays hold rejectedCount valid entries.
     * Postcondition: the file exists with schema + header + one row per record.
     */
    private static void writeRejected(OsmCandidate[] c, GeoStatusClassifier.Result[] r, int count) {
        writeAtomically("data/rejected_restaurants.txt", new TextWriter() {
            @Override public void write(PrintWriter w) {
                w.println("#schema=rejected_restaurants.v1|source=Member 2 Phase 3a");
                w.println("osmType|osmId|name|reason");
                for (int i = 0; i < count; i++) {
                    w.println(TxtCodec.escape(c[i].getOsmType())
                            + "|" + c[i].getOsmId()
                            + "|" + TxtCodec.escape(c[i].getName())
                            + "|" + TxtCodec.escape(r[i].reason));
                }
            }
        });
    }

    /**
     * Write dataset_metadata.txt (key=value lines, plan Section 20).
     * Precondition: rawFile was processed; its sibling _meta.txt (if any) holds
     * the osm_base timestamp.
     * Postcondition: the metadata file exists.
     */
    private static void writeMetadata(String rawFile) {
        // osm_base comes from the Phase 2 meta file next to the raw file.
        String osmBase = "";
        String metaFile = rawFile.replaceAll("\\.txt$", "_meta.txt");
        File f = new File(metaFile);
        if (f.exists() && f.canRead()) {
            try (BufferedReader r = new BufferedReader(new FileReader(f))) {
                String line;
                while ((line = r.readLine()) != null) {
                    if (line.startsWith("timestamp_osm_base=")) {
                        osmBase = line.substring("timestamp_osm_base=".length()).trim();
                    }
                }
            } catch (IOException e) {
                // Metadata is best-effort: empty osmBase rather than a crash.
            }
        }
        final String osmBaseValue = osmBase;
        writeAtomically("data/dataset_metadata.txt", new TextWriter() {
            @Override public void write(PrintWriter w) {
                w.println("#schema=dataset_metadata.v1");
                w.println("generatedAt=" + LocalDateTime.now().format(TS_FORMAT));
                w.println("rawFile=" + rawFile);
                w.println("osmBase=" + osmBaseValue);
                w.println("geometryStatus=OSM_SUPPORTED");
                w.println("compounds=4046604,14114109,17087779,13327861");
                w.println("settingsFile=data/geo_settings.txt");
                w.println("thresholds=onBoundaryM=1,reviewBufferM=15,centroidReviewM=60");
                w.println("attribution=\u00a9 OpenStreetMap contributors, ODbL");
            }
        });
    }

    /**
     * Print the 10 manual-review records nearest to a compound edge.
     * Precondition: arrays hold reviewCount entries.
     * Postcondition: at most 10 lines with name, reason and metres.
     */
    private static void printNearestReview(OsmCandidate[] c, GeoStatusClassifier.Result[] r, int count) {
        // Selection sort by edge distance (small n; hand-written, no Collections).
        int m = Math.min(count, 10);
        int[] idx = new int[count];
        for (int i = 0; i < count; i++) {
            idx[i] = i;
        }
        for (int i = 0; i < count - 1; i++) {
            int best = i;
            for (int j = i + 1; j < count; j++) {
                if (r[idx[j]].edgeDistanceM < r[idx[best]].edgeDistanceM) {
                    best = j;
                }
            }
            int t = idx[i]; idx[i] = idx[best]; idx[best] = t;
        }
        System.out.println("=== 10 nearest manual-review records ===");
        for (int i = 0; i < m; i++) {
            OsmCandidate cand = c[idx[i]];
            System.out.println((i + 1) + ". " + (cand.getName().isEmpty() ? "(no name)" : cand.getName())
                    + " " + cand.osmKey() + " - " + r[idx[i]].reason
                    + " - " + Math.round(r[idx[i]].edgeDistanceM) + " m");
        }
    }

    /** Tiny callback so writeAtomically can wrap different writers. */
    private interface TextWriter {
        void write(PrintWriter w);
    }

    /**
     * Write a file via .tmp + rename so a crash never leaves a partial output,
     * preserving the previous version as <file>.bak first (Framework V4: keep
     * the last good dataset; a bad run can be rolled back by hand).
     * Precondition: path's parent directory exists.
     * Postcondition: path holds the writer's content, the previous version (if
     * any) is at path.bak; on failure the previous file is untouched and a
     * DatasetException explains the problem.
     * @throws DatasetException when writing or renaming fails.
     */
    private static void writeAtomically(String path, TextWriter writer) {
        File tmp = new File(path + ".tmp");
        File out = new File(path);
        // Keep the last good version before replacing (copy, not rename, so a
        // failed write never destroys the current file).
        File bak = new File(path + ".bak");
        if (out.exists()) {
            bak.delete();
            if (!out.renameTo(bak)) {
                // Windows can refuse rename-to-existing; try copy-then-delete.
                copyFile(out, bak);
                if (!bak.exists()) {
                    throw new DatasetException("Cannot back up " + out + " to " + bak);
                }
            }
        }
        try (PrintWriter w = new PrintWriter(tmp, "UTF-8")) {
            writer.write(w);
            if (w.checkError()) {
                throw new IOException("PrintWriter reported an error");
            }
        } catch (IOException e) {
            // Restore the previous version: the .tmp is garbage, but the .bak
            // holds the last good dataset.
            tmp.delete();
            if (bak.exists() && !out.exists()) {
                bak.renameTo(out);
            }
            throw new DatasetException("Cannot write " + tmp, e);
        }
        if (!tmp.renameTo(out)) {
            out.delete();
            if (!tmp.renameTo(out)) {
                throw new DatasetException("Cannot rename " + tmp + " to " + out);
            }
        }
    }

    /**
     * Byte-wise file copy with BufferedReader/PrintWriter-style streams.
     * Precondition: source exists and is readable; dest is writable.
     * Postcondition: dest holds source's content.
     */
    private static void copyFile(File source, File dest) {
        try (java.io.FileInputStream in = new java.io.FileInputStream(source);
             java.io.FileOutputStream outF = new java.io.FileOutputStream(dest)) {
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) != -1) {
                outF.write(buffer, 0, n);
            }
        } catch (IOException e) {
            throw new DatasetException("Cannot copy " + source + " to " + dest, e);
        }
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
