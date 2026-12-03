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
import com.foodnotfound.pipeline.CardLabelBuilder;
import com.foodnotfound.pipeline.Deduplicator;
import com.foodnotfound.pipeline.GeoStatusClassifier;
import com.foodnotfound.pipeline.OsmCandidate;
import com.foodnotfound.pipeline.OsmCsvParser;
import com.foodnotfound.pipeline.OverpassQueryBuilder;
import com.foodnotfound.pipeline.QualityReport;
import com.foodnotfound.pipeline.RestaurantClassifier;
import com.foodnotfound.pipeline.RestaurantIdRegistry;
import com.foodnotfound.pipeline.ZoneAssigner;
import com.foodnotfound.service.ReferencePointService;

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
    // Phase 3c paths (dry run only - never writes production files).
    private static final String FOOD_CATEGORIES = "data/food_categories.txt";
    private static final String CUISINE_MAPPING = "data/cuisine_mapping.txt";
    private static final String NAME_KEYWORDS = "data/name_keyword_mapping.txt";
    private static final String DESTINATION_ZONES = "data/destination_zones.txt";
    private static final String MENUS = "data/menus.txt";
    private static final String DRYRUN_DIR = "data/dryrun";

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
            } else if ("--classify-dry-run".equals(mode)) {
                runClassifyDryRun();
            } else if ("--classify-and-export".equals(mode)) {
                runClassifyAndExport();
            } else {
                System.out.println("Usage: DatasetImporter <--fetch-only|--coverage-check"
                        + "|--compare-exclusion|--from-raw <file>|--dedup-and-id"
                        + "|--classify-dry-run>");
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
    // ---------- Phase 3c Stage 2: --classify-and-export ----------

    /** restaurants.txt v2 layout: plan Section 20 base + v2 evidence columns. */
    private static final String RESTAURANTS_TXT = "data/restaurants.txt";

    /**
     * Stage 2 production export (owner approval "APPROVE 3c PRODUCTION"):
     * classify every identified outlet with the ALREADY-REVIEWED R2 rules and
     * write data/restaurants.txt (schema restaurants.v2, plan Section 20
     * columns + the v2 evidence columns). Zone = Z99 for every outlet (no
     * zones approved yet); price = PX / priceKnown=false (menus.txt is empty).
     * The write is atomic (.tmp then rename) with a .bak of the previous file,
     * and a [classification] section is APPENDED to data_quality_report.txt.
     * Precondition: candidates_identified.txt and the three mapping files
     * exist; run from the repo root.
     * Postcondition: restaurants.txt holds exactly one row per identified
     * outlet; no protected file is modified; the quality report is only
     * appended to.
     * @throws DatasetException when an input is missing/unreadable.
     */
    private static void runClassifyAndExport() {
        RestaurantClassifier classifier = new RestaurantClassifier(CUISINE_MAPPING, NAME_KEYWORDS);
        ZoneAssigner zones = new ZoneAssigner(DESTINATION_ZONES);

        // Reuse the dry-run reader logic: ids, candidates, names in file order.
        IdentifiedData data = readIdentified();
        String[] ids = data.ids;
        OsmCandidate[] candidates = data.candidates;
        String[] names = data.names;
        int rowCount = data.count;
        System.out.println("identified outlets: " + rowCount
                + " (skipped corrupt: " + data.skipped + ")");

        // Classify and build the rows (counters for the report section).
        StringBuilder rows = new StringBuilder();
        int withPrimary = 0, withNone = 0;
        int[] catUniqueOutlets = new int[11]; // C01..C06, S_CAFE, S_BAKERY, S_FOODCOURT, S_LIGHT, S_OTHER
        String[] catIdsOrder = {"C01", "C02", "C03", "C04", "C05", "C06",
                "S_CAFE", "S_BAKERY", "S_FOODCOURT", "S_LIGHT", "S_OTHER"};
        int[] labelCounts = new int[6];
        int duplicateIds = 0;
        String[] seenIds = new String[rowCount];

        for (int i = 0; i < rowCount; i++) {
            OsmCandidate c = candidates[i];
            RestaurantClassifier.Classification cl = classifier.classify(c);
            String zoneId = zones.assign(c.getLat(), c.getLon()); // Z99 for all today
            String[] cardLabels = CardLabelBuilder.build(cl);

            // Duplicate-restaurant check (acceptance #4).
            for (int s = 0; s < i; s++) {
                if (ids[i].equals(seenIds[s])) {
                    duplicateIds++;
                }
            }
            seenIds[i] = ids[i];

            if (!cl.primaryCategoryId.isEmpty()) withPrimary++; else withNone++;
            for (int k = 0; k < catIdsOrder.length; k++) {
                if (contains(cl.categoryIds, catIdsOrder[k])) {
                    catUniqueOutlets[k]++;
                }
            }
            labelCounts[cardLabels.length]++;

            // One row per outlet: plan Section 20 columns in order, then the
            // v2 evidence columns. Every text field escaped with TxtCodec.
            String osmKey = c.osmKey();
            String osmType = osmKey.substring(0, osmKey.indexOf(':'));
            String osmId = osmKey.substring(osmKey.indexOf(':') + 1);
            rows.append(ids[i]).append('|')
                .append(TxtCodec.escape(osmType)).append('|')
                .append(TxtCodec.escape(osmId)).append('|')
                .append(TxtCodec.escape(names[i])).append('|')
                // altNames: empty (Phase 3a kept only alt_name raw; not carried).
                .append('|')
                .append(cl.establishmentType).append('|')
                .append(TxtCodec.escape(c.getBrand())).append('|')
                .append(c.getLat()).append('|')
                .append(c.getLon()).append('|')
                .append(c.getCoordBasis()).append('|')
                .append(TxtCodec.escape(c.getAddress())).append('|')
                .append(zoneId).append('|')
                .append(join(cl.categoryIds, ";")).append('|')
                .append(TxtCodec.escape(cl.primaryCategoryId)).append('|')
                .append(join(cl.cuisines, ";")).append('|')
                .append(TxtCodec.escape(c.getCuisineRaw())).append('|')
                .append(join(cl.mealTypes, ";")).append('|')
                .append(join(cl.dishTypes, ";")).append('|')
                .append(join(cl.factualTags, ";")).append('|')
                .append("false").append('|')                    // 20 priceKnown
                .append('|')                                    // 21 minPriceRM
                .append('|')                                    // 22 maxPriceRM
                .append('|')                                    // 23 priceBasis
                .append(join(cl.priceBandIds, ";")).append('|') // 24 priceBandIds (PX)
                .append('|')                                    // 25 priceSource
                .append('|')                                    // 26 priceCheckedAt
                .append(TxtCodec.escape(c.getOpeningHoursRaw())).append('|') // 27
                .append(TxtCodec.escape(c.getWebsite())).append('|')         // 28
                .append("ACTIVE").append('|')                   // 29 status
                .append("AUTO").append('|')                     // 30 verificationStatus
                .append("2026-11-30").append('|')               // 31 collectedAt
                .append('|')                                    // 32 sourceUpdatedAt
                // v2 evidence columns (aligned arrays, ';'-separated) 33-37.
                .append(join(cl.categoryEvidence, ";")).append('|') // 33
                .append(join(cl.cuisineEvidence, ";")).append('|')  // 34
                // dishTypeEvidence (35) / mealTypeEvidence (36): the R2 rules
                // did not grade these dimensions separately; empty = UNKNOWN.
                .append('|')                                    // 35
                .append('|')                                    // 36
                .append(join(cl.nameHints, ";"))                // 37 nameHints
                .append('\n');
        }

        // Atomic write with .bak of any previous production file.
        writeProductionFile(RESTAURANTS_TXT,
                "#schema=restaurants.v2|source=Member 2 Phase 3c Stage 2|generated=2026-11-30"
                + "|geometryStatus=OSM_SUPPORTED|attribution=© OpenStreetMap contributors, ODbL\n"
                + "restaurantId|osmType|osmId|name|altNames|establishmentType|brand|lat|lon"
                + "|coordBasis|address|zoneId|categoryIds|primaryCategoryId|cuisines|rawCuisine"
                + "|mealTypes|dishTypes|factualTags|priceKnown|minPriceRM|maxPriceRM|priceBasis"
                + "|priceBandIds|priceSource|priceCheckedAt|openingHoursRaw|website|status"
                + "|verificationStatus|collectedAt|sourceUpdatedAt|categoryEvidence"
                + "|cuisineEvidence|dishTypeEvidence|mealTypeEvidence|nameHints\n"
                + rows.toString());

        // Append the [classification] section to the quality report (the only
        // change allowed to that file, append-only, .bak kept first).
        appendClassificationReport(rowCount, withPrimary, withNone, catIdsOrder, catUniqueOutlets,
                labelCounts, duplicateIds, data.skipped);

        System.out.println("=== Phase 3c Stage 2 export complete ===");
        System.out.println("rows written: " + rowCount);
        System.out.println("with primary: " + withPrimary + ", none: " + withNone);
        System.out.println("duplicate restaurantIds: " + duplicateIds);
        System.out.println("zone=Z99 for all outlets (no zones approved); price=PX, priceKnown=false (menus.txt empty)");
        System.out.println("wrote: " + RESTAURANTS_TXT + " (+ [classification] section appended to data_quality_report.txt)");
    }

    /** Identified-file rows shared by the dry run and the export. */
    private static class IdentifiedData {
        String[] ids;
        OsmCandidate[] candidates;
        String[] names;
        int count;
        int skipped;
    }

    /**
     * Read candidates_identified.txt once (the exact dry-run parsing: TxtCodec
     * unescaping, OsmCandidate construction, corrupt rows skipped + counted).
     * Precondition: the Phase 3b output exists.
     * Postcondition: arrays aligned by row; count = data rows read.
     * @throws DatasetException when the file is missing/unreadable.
     */
    private static IdentifiedData readIdentified() {
        File file = new File(CANDIDATES_IDENTIFIED);
        if (!file.exists() || !file.canRead()) {
            throw new DatasetException("Run --dedup-and-id first: " + CANDIDATES_IDENTIFIED + " is missing");
        }
        String[] ids = new String[64];
        OsmCandidate[] candidates = new OsmCandidate[64];
        String[] names = new String[64];
        int rowCount = 0;
        int skippedRows = 0;
        try (BufferedReader r = new BufferedReader(new FileReader(file, java.nio.charset.StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#") || line.startsWith("restaurantId")) {
                    continue;
                }
                String[] f = line.split("\\|", -1);
                if (f.length < 16) {
                    skippedRows++;
                    continue;
                }
                try {
                    String key = TxtCodec.unescape(f[1]);
                    int colon = key.indexOf(':');
                    OsmCandidate c = new OsmCandidate(key.substring(0, colon),
                            Long.parseLong(key.substring(colon + 1)),
                            Double.parseDouble(f[3]), Double.parseDouble(f[4]),
                            f[5], TxtCodec.unescape(f[2]), "",
                            TxtCodec.unescape(f[9]), TxtCodec.unescape(f[6]),
                            TxtCodec.unescape(f[7]), TxtCodec.unescape(f[8]),
                            TxtCodec.unescape(f[13]), TxtCodec.unescape(f[14]),
                            TxtCodec.unescape(f[10]), TxtCodec.unescape(f[11]),
                            TxtCodec.unescape(f[12]), "");
                    if (rowCount == ids.length) {
                        ids = growStrings(ids);
                        candidates = growCandidates(candidates);
                        names = growStrings(names);
                    }
                    ids[rowCount] = f[0];
                    candidates[rowCount] = c;
                    names[rowCount] = TxtCodec.unescape(f[2]);
                    rowCount++;
                } catch (Exception e) {
                    skippedRows++; // bad numeric field etc: skip, never crash
                }
            }
        } catch (IOException e) {
            throw new DatasetException("Cannot read " + CANDIDATES_IDENTIFIED, e);
        }
        IdentifiedData data = new IdentifiedData();
        data.ids = new String[rowCount];
        data.candidates = new OsmCandidate[rowCount];
        data.names = new String[rowCount];
        System.arraycopy(ids, 0, data.ids, 0, rowCount);
        System.arraycopy(candidates, 0, data.candidates, 0, rowCount);
        System.arraycopy(names, 0, data.names, 0, rowCount);
        data.count = rowCount;
        data.skipped = skippedRows;
        return data;
    }

    /**
     * Atomic production write: .tmp first, then rename; the previous file is
     * kept as .bak (Framework V4: preserve the last good dataset).
     * Precondition: the parent directory exists.
     * Postcondition: path holds content; a write failure never destroys the
     * previous file.
     * @throws DatasetException when writing or renaming fails.
     */
    private static void writeProductionFile(String path, String content) {
        File out = new File(path);
        File bak = new File(path + ".bak");
        if (out.exists()) {
            bak.delete();
            if (!out.renameTo(bak)) {
                // Windows can refuse rename-to-existing: copy then delete.
                copyFile(out, bak);
                out.delete();
                if (!bak.exists()) {
                    throw new DatasetException("Cannot back up " + out + " to " + bak);
                }
            }
        }
        File tmp = new File(path + ".tmp");
        try (PrintWriter w = new PrintWriter(tmp, "UTF-8")) {
            w.print(content);
            if (w.checkError()) {
                throw new IOException("PrintWriter reported an error");
            }
        } catch (IOException e) {
            tmp.delete();
            // Restore the previous version if the rename already happened.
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
     * Append the [classification] section to data_quality_report.txt
     * (append-only; .bak of the previous report kept first).
     * Precondition: the export ran; counters are final.
     * Postcondition: the report gained one [classification] section.
     * @throws DatasetException when the report cannot be read/backed up/appended.
     */
    private static void appendClassificationReport(int rowCount, int withPrimary, int withNone,
                                                   String[] catIdsOrder, int[] catUniqueOutlets,
                                                   int[] labelCounts, int duplicateIds, int skipped) {
        // Keep the previous report as .bak before appending. renameTo is the
        // clean path; when Windows refuses it, a byte copy gives the same
        // snapshot and we append to the still-present original.
        File out = new File("data/data_quality_report.txt");
        File bak = new File("data/data_quality_report.txt.bak");
        if (out.exists()) {
            bak.delete();
            if (out.renameTo(bak)) {
                // Renamed away: recreate the file so the append writes a fresh
                // copy containing the old content plus the new section.
                copyFile(bak, out);
            } else {
                copyFile(out, bak);
                if (!bak.exists()) {
                    throw new DatasetException("Cannot back up the quality report");
                }
                // out still exists: appending to it is safe (.bak is the snapshot).
            }
        }
        StringBuilder section = new StringBuilder();
        section.append("\n[classification]\n");
        section.append("classified_rows=").append(rowCount).append('\n');
        section.append("skipped_corrupt_rows=").append(skipped).append('\n');
        section.append("with_at_least_one_primary=").append(withPrimary).append('\n');
        section.append("with_no_primary_category=").append(withNone).append('\n');
        for (int k = 0; k < catIdsOrder.length; k++) {
            section.append("unique_outlets_").append(catIdsOrder[k]).append('=')
                   .append(catUniqueOutlets[k]).append('\n');
        }
        for (int n = 0; n <= 5; n++) {
            section.append("card_labels_").append(n).append('=').append(labelCounts[n]).append('\n');
        }
        section.append("duplicate_restaurantids=").append(duplicateIds).append('\n');
        section.append("zones=Z99 (no zone polygons approved yet)\n");
        section.append("prices=PX (priceKnown=false; menus.txt has no verified rows)\n");
        try (PrintWriter w = new PrintWriter(new java.io.FileWriter(out, true))) {
            w.print(section.toString());
            if (w.checkError()) {
                throw new IOException("PrintWriter reported an error");
            }
        } catch (IOException e) {
            throw new DatasetException("Cannot append to data_quality_report.txt", e);
        }
    }

    /**
     * Test-visible wrapper: append an arbitrary section to any report file
     * with the same .bak-then-append semantics as the production append.
     * Precondition: the target file exists (tests create it in a temp dir).
     * Postcondition: content appended; .bak snapshot kept; old content intact.
     */
    static void appendClassificationReportForTest(File out, String section) {
        File bak = new File(out.getPath() + ".bak");
        if (out.exists()) {
            bak.delete();
            if (out.renameTo(bak)) {
                copyFile(bak, out);
            } else {
                copyFile(out, bak);
            }
        }
        try (PrintWriter w = new PrintWriter(new java.io.FileWriter(out, true))) {
            w.print(section);
            if (w.checkError()) {
                throw new IOException("PrintWriter reported an error");
            }
        } catch (IOException e) {
            throw new DatasetException("Cannot append to " + out, e);
        }
    }

    // ---------- Phase 3c: --classify-dry-run (DRY RUN ONLY) ----------

    /**
     * Classify every identified outlet into data/dryrun/ only (plan A17 j: no
     * production classification, registry or config change until the owner
     * writes "APPROVE 3c PRODUCTION"). Reads candidates_identified.txt, applies
     * plan Section 14.3 rules 1-12, and writes:
     *   data/dryrun/phase3c_dryrun_classified.txt
     *   data/dryrun/phase3c_dryrun_report.txt
     * Precondition: Phase 3b ran (candidates_identified.txt exists); the four
     * mapping files exist; run from the repo root.
     * Postcondition: both dry-run files exist; NO production file is modified.
     * @throws DatasetException when an input file is missing or unreadable.
     */
    private static void runClassifyDryRun() {
        RestaurantClassifier classifier = new RestaurantClassifier(CUISINE_MAPPING, NAME_KEYWORDS);
        ZoneAssigner zones = new ZoneAssigner(DESTINATION_ZONES);
        int menusRows = countDataRows(MENUS);

        // Read the identified file (id, name, lat/lon, amenity, shop, cuisineRaw,
        // diet tags) - the Phase 3b layout with restaurantId first.
        File file = new File(CANDIDATES_IDENTIFIED);
        if (!file.exists() || !file.canRead()) {
            throw new DatasetException("Run --dedup-and-id first: " + CANDIDATES_IDENTIFIED + " is missing");
        }
        String[] ids = new String[64];
        OsmCandidate[] candidates = new OsmCandidate[64];
        String[] names = new String[64];
        int rowCount = 0;
        int skippedRows = 0;
        try (BufferedReader r = new BufferedReader(new FileReader(file, java.nio.charset.StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#") || line.startsWith("restaurantId")) {
                    continue;
                }
                String[] f = line.split("\\|", -1);
                // Layout: restaurantId|osmKey|name|lat|lon|coordBasis|amenity|shop|cuisineRaw|
                //         brand|address|openingHoursRaw|website|dietHalal|dietVegetarian|aliases|...
                if (f.length < 16) {
                    skippedRows++;
                    continue;
                }
                try {
                    String key = TxtCodec.unescape(f[1]);
                    int colon = key.indexOf(':');
                    OsmCandidate c = new OsmCandidate(key.substring(0, colon),
                            Long.parseLong(key.substring(colon + 1)),
                            Double.parseDouble(f[3]), Double.parseDouble(f[4]),
                            f[5], TxtCodec.unescape(f[2]), "",
                            TxtCodec.unescape(f[9]), TxtCodec.unescape(f[6]),
                            TxtCodec.unescape(f[7]), TxtCodec.unescape(f[8]),
                            TxtCodec.unescape(f[13]), TxtCodec.unescape(f[14]),
                            TxtCodec.unescape(f[10]), TxtCodec.unescape(f[11]),
                            TxtCodec.unescape(f[12]), "");
                    if (rowCount == ids.length) {
                        ids = growStrings(ids);
                        candidates = growCandidates(candidates);
                        names = growStrings(names);
                    }
                    ids[rowCount] = f[0];
                    candidates[rowCount] = c;
                    names[rowCount] = TxtCodec.unescape(f[2]);
                    rowCount++;
                } catch (Exception e) {
                    skippedRows++; // bad numeric field etc: skip, never crash
                }
            }
        } catch (IOException e) {
            throw new DatasetException("Cannot read " + CANDIDATES_IDENTIFIED, e);
        }

        // Classify every outlet and collect the report counters (R2 spec 2.8:
        // every count is labelled VALUES vs UNIQUE OUTLETS with the denominator).
        new File(DRYRUN_DIR).mkdirs();
        StringBuilder classifiedRows = new StringBuilder();
        String[] catIdsOrder = {"C01", "C02", "C03", "C04", "C05", "C06",
                "S_CAFE", "S_BAKERY", "S_FOODCOURT", "S_LIGHT", "S_OTHER"};
        int[] catUniqueOutlets = new int[catIdsOrder.length]; // UNIQUE OUTLETS
        int[] catValues = new int[catIdsOrder.length];        // category VALUES
        int withPrimary = 0, withNone = 0;
        // Primary category per unique outlet (for shares).
        int[] primaryCounts = new int[catIdsOrder.length];
        int evCatVerified = 0, evCatTag = 0, evCatName = 0; // VALUES
        int evCatUnknownOutlets = 0;                        // UNIQUE OUTLETS
        int evCuiTag = 0, evCuiName = 0, noCuisineTag = 0;  // VALUES / OUTLETS
        int evDishValues = 0, evDishNoOutlets = 0;
        int evMealValues = 0, evMealNoOutlets = 0;
        int noEvidenceAtAll = 0, nameOnlyCategory = 0;
        int cafeAll = 0, cafeInC06 = 0;
        int burgerAloneC02 = 0, burgerPlusFastFood = 0;
        int genericChineseC01 = 0, genericIndianC01 = 0;
        int iceCreamC06C04 = 0, bakeryPastryOnlyS_Bakery = 0, c04Total = 0;
        int[] labelCounts = new int[6]; // 0..5 labels per card (UNIQUE OUTLETS)
        // Zero-label reason analysis (run 1 comparison): counts by cause.
        int zeroNoEvidence = 0, zeroOnlyMeal = 0, zeroFormatOnly = 0;
        // Name inference per APPLY ruleId (examples capped at 10 each).
        String[] appliedRuleIdsSeen = new String[32];
        int[] appliedRuleCounts = new int[32];
        String[][] appliedRuleExamples = new String[32][10];
        int[] appliedRuleExampleCounts = new int[32];
        int appliedRuleSeen = 0;
        // REPORT_ONLY keyword counts (R2 2.3: cafe/kafe now visible).
        String[] reportOnlyKw = {"nasi kandar", "tomyam", "tom yam", "cafe", "kafe",
                "bakery", "bake", "kopitiam", "restoran", "chicken", "nasi", "mee", "wok", "thai"};
        int[] reportOnlyHits = new int[reportOnlyKw.length];
        // amenity=restaurant outlets containing cafe/kafe in the name (2.3).
        int restaurantNameContainsCafe = 0;
        // Uncategorised outlet names (top 40 for keyword spotting).
        String[] uncategorisedNames = new String[rowCount > 0 ? rowCount : 1];
        int uncategorisedCount = 0;
        // Changed rows vs run 1 (compare against run1's classified file).
        String[] run1Ids = null;
        String[] run1Categories = null;
        int run1Rows = 0;
        File run1File = new File(DRYRUN_DIR + "/run1/phase3c_dryrun_classified.txt");
        if (run1File.exists() && run1File.canRead()) {
            String[][] run1 = readIdAndColumns(run1File.toString(), 3); // id + categoryIds
            run1Ids = run1[0];
            run1Categories = run1[1];
            run1Rows = run1Ids.length;
        }
        int changedRows = 0;
        String[] estOrder = {RestaurantClassifier.EST_RESTAURANT, RestaurantClassifier.EST_QUICK_SERVICE,
                RestaurantClassifier.EST_CAFE, RestaurantClassifier.EST_FOOD_COURT,
                RestaurantClassifier.EST_ICE_CREAM, RestaurantClassifier.EST_BAKERY,
                RestaurantClassifier.EST_OTHER};
        int[] estCounts = new int[estOrder.length];
        // Zero-label cause counts by establishment (for the reason analysis).
        int[] zeroByEst = new int[estOrder.length];
        int[] zeroByNoCuisine = new int[1];
        int[] zeroByNoDish = new int[1];
        int[] zeroByNoMeal = new int[1];
        // Zone-name aid: outlets whose name or address contains an area token.
        String[] areaTokens = {"SS2", "Section 17", "Section 14", "Bangsar South", "Bangsar",
                "Taman Paramount", "Mid Valley", "Damansara", "Kota Damansara", "Seksyen"};
        int[] areaCounts = new int[areaTokens.length];

        for (int i = 0; i < rowCount; i++) {
            OsmCandidate c = candidates[i];
            RestaurantClassifier.Classification cl = classifier.classify(c);
            String zoneId = zones.assign(c.getLat(), c.getLon());
            String[] cardLabels = CardLabelBuilder.build(cl);

            classifiedRows.append(ids[i]).append('|')
                    .append(TxtCodec.escape(names[i])).append('|')
                    .append(cl.establishmentType).append('|')
                    .append(join(cl.categoryIds, ";")).append('|')
                    .append(join(cl.categoryEvidence, ";")).append('|')
                    .append(join(cl.cuisines, ";")).append('|')
                    .append(join(cl.cuisineEvidence, ";")).append('|')
                    .append(join(cl.dishTypes, ";")).append('|')
                    .append(join(cl.mealTypes, ";")).append('|')
                    .append(join(cl.nameHints, ";")).append('|')
                    .append(zoneId).append('|')
                    .append(join(cl.priceBandIds, ";")).append('|')
                    .append(join(cardLabels, ";")).append('|')
                    .append(join(cl.factualTags, ";"))
                    .append('\n');

            for (int k = 0; k < catIdsOrder.length; k++) {
                if (contains(cl.categoryIds, catIdsOrder[k])) {
                    catUniqueOutlets[k]++;
                }
            }
            // Count VALUES: every category entry is one value.
            evCatTag += countEvidence(cl.categoryEvidence, RestaurantClassifier.EVIDENCE_OSM_TAG_SUPPORTED);
            evCatName += countEvidence(cl.categoryEvidence, RestaurantClassifier.EVIDENCE_NAME_INFERRED);
            evCatVerified += countEvidence(cl.categoryEvidence, RestaurantClassifier.EVIDENCE_VERIFIED);
            for (int k = 0; k < cl.categoryIds.length; k++) {
                for (int j = 0; j < catIdsOrder.length; j++) {
                    if (cl.categoryIds[k].equals(catIdsOrder[j])) {
                        catValues[j]++;
                    }
                }
                if (cl.categoryIds[k].equals(cl.primaryCategoryId)) {
                    for (int j = 0; j < catIdsOrder.length; j++) {
                        if (catIdsOrder[j].equals(cl.primaryCategoryId)) {
                            primaryCounts[j]++;
                        }
                    }
                }
            }
            boolean hasPrimary = !cl.primaryCategoryId.isEmpty();
            boolean firstIsNameInferred = cl.categoryIds.length > 0
                    && RestaurantClassifier.EVIDENCE_NAME_INFERRED.equals(cl.categoryEvidence[0]);
            if (firstIsNameInferred) nameOnlyCategory++;
            if (hasPrimary) withPrimary++; else withNone++;
            if (cl.categoryIds.length == 0) evCatUnknownOutlets++;
            if (cl.cuisines.length == 0) noCuisineTag++;
            evCuiTag += countEvidence(cl.cuisineEvidence, RestaurantClassifier.EVIDENCE_OSM_TAG_SUPPORTED);
            evCuiName += countEvidence(cl.cuisineEvidence, RestaurantClassifier.EVIDENCE_NAME_INFERRED);
            if (cl.cuisines.length == 0 && cl.categoryIds.length == 0 && cl.dishTypes.length == 0
                    && cl.mealTypes.length == 0) {
                noEvidenceAtAll++;
            }
            evDishValues += cl.dishTypes.length;
            if (cl.dishTypes.length == 0) evDishNoOutlets++;
            evMealValues += cl.mealTypes.length;
            if (cl.mealTypes.length == 0) evMealNoOutlets++;

            boolean isCafe = "cafe".equals(c.getAmenity());
            if (isCafe) {
                cafeAll++;
                if (contains(cl.categoryIds, "C06")) cafeInC06++;
            }
            String decodedCuisine = TxtCodec.unescape(c.getCuisineRaw()).toLowerCase();
            if (decodedCuisine.contains("burger") && "fast_food".equals(c.getAmenity())
                    && contains(cl.categoryIds, "C02") && contains(cl.categoryIds, "C03")) {
                burgerPlusFastFood++;
            } else if (decodedCuisine.contains("burger") && !decodedCuisine.contains(";")
                    && contains(cl.categoryIds, "C02") && !contains(cl.categoryIds, "C03")) {
                burgerAloneC02++;
            }
            if (decodedCuisine.equals("chinese") && contains(cl.categoryIds, "C01")) genericChineseC01++;
            if (decodedCuisine.equals("indian") && contains(cl.categoryIds, "C01")) genericIndianC01++;
            if (decodedCuisine.contains("ice_cream") && contains(cl.categoryIds, "C06")
                    && contains(cl.categoryIds, "C04")) iceCreamC06C04++;
            if (("bakery".equals(c.getShop()) || "pastry".equals(c.getShop()))
                    && cl.categoryIds.length == 1 && contains(cl.categoryIds, "S_BAKERY")) {
                bakeryPastryOnlyS_Bakery++;
            }
            if (contains(cl.categoryIds, "C04")) c04Total++;
            labelCounts[cardLabels.length]++;

            // Zero-label reason analysis (compare with run 1's zero cards).
            if (cardLabels.length == 0) {
                if (cl.cuisines.length == 0) zeroByNoCuisine[0]++;
                if (cl.dishTypes.length == 0) zeroByNoDish[0]++;
                if (cl.mealTypes.length == 0) zeroByNoMeal[0]++;
                if (cl.cuisines.length == 0 && cl.dishTypes.length == 0 && cl.mealTypes.length == 0) {
                    zeroNoEvidence++;
                } else if (cl.cuisines.length == 0 && cl.dishTypes.length == 0 && cl.mealTypes.length > 0) {
                    zeroOnlyMeal++;
                } else {
                    zeroFormatOnly++;
                }
                for (int e = 0; e < estOrder.length; e++) {
                    if (estOrder[e].equals(cl.establishmentType)) zeroByEst[e]++;
                }
            }

            // Name inference per APPLY ruleId with up to 10 example names.
            for (int h = 0; h < cl.nameHints.length; h++) {
                String hint = cl.nameHints[h];
                String ruleId = hint.substring(0, hint.indexOf(':'));
                int found = -1;
                for (int a = 0; a < appliedRuleSeen; a++) {
                    if (appliedRuleIdsSeen[a].equals(ruleId)) {
                        found = a;
                        break;
                    }
                }
                if (found < 0 && appliedRuleSeen < appliedRuleIdsSeen.length) {
                    found = appliedRuleSeen++;
                    appliedRuleIdsSeen[found] = ruleId;
                }
                if (found >= 0) {
                    appliedRuleCounts[found]++;
                    if (appliedRuleExampleCounts[found] < 10) {
                        appliedRuleExamples[found][appliedRuleExampleCounts[found]++] = names[i];
                    }
                }
            }

            for (int e = 0; e < estOrder.length; e++) {
                if (estOrder[e].equals(cl.establishmentType)) estCounts[e]++;
            }
            // REPORT_ONLY keyword matches on the classification normalizer
            // (cafe/kafe/restoran survive there, unlike in dedup normalization).
            String normName = TextNormalizer.normalizeForClassification(names[i]);
            for (int k = 0; k < reportOnlyKw.length; k++) {
                if (!normName.isEmpty() && (" " + normName + " ").contains(" " + reportOnlyKw[k] + " ")) {
                    reportOnlyHits[k]++;
                }
            }
            // R2 2.3: amenity=restaurant outlets with cafe/kafe in the name
            // (they stay REPORT_ONLY: NOT assigned C06 from the name).
            if (RestaurantClassifier.EST_RESTAURANT.equals(cl.establishmentType)
                    && (normName.contains("cafe") || normName.contains("kafe"))) {
                restaurantNameContainsCafe++;
            }
            // Uncategorised outlets: collect names (top 40 later).
            if (cl.categoryIds.length == 0 && uncategorisedCount < uncategorisedNames.length) {
                uncategorisedNames[uncategorisedCount++] = names[i];
            }
            // Area tokens in name or address (zone-candidate aid).
            String nameAddr = (names[i] + " " + c.getAddress()).toLowerCase();
            for (int t = 0; t < areaTokens.length; t++) {
                if (nameAddr.contains(areaTokens[t].toLowerCase())) {
                    areaCounts[t]++;
                }
            }
            // Changed vs run 1 (categoryIds column differs).
            if (run1Ids != null) {
                String run1Cat = null;
                for (int r1 = 0; r1 < run1Rows; r1++) {
                    if (run1Ids[r1].equals(ids[i])) {
                        run1Cat = run1Categories[r1];
                        break;
                    }
                }
                String newCat = join(cl.categoryIds, ";");
                if (run1Cat == null || !run1Cat.equals(newCat)) {
                    changedRows++;
                }
            }
        }

        // ---- write the classified rows file ----
        writeDryRunFile(DRYRUN_DIR + "/phase3c_dryrun_classified.txt",
                "#schema=phase3c_dryrun_classified.v1|source=Member 2 Phase 3c dry run\n"
                + "restaurantId|name|establishmentType|categoryIds|categoryEvidence|cuisines|"
                + "cuisineEvidence|dishTypes|mealTypes|nameHints|zoneId|priceBandIds|cardLabels|flags\n"
                + classifiedRows.toString());

        // ---- build the report (R2 spec 2.6/2.8) ----
        StringBuilder rep = new StringBuilder();
        rep.append("#schema=phase3c_dryrun_report.v2|source=Member 2 Phase 3c R2 dry run\n");
        rep.append("denominator=identified outlets (").append(rowCount).append(")\n");
        rep.append("note=Every count below is labelled VALUES (an outlet in 3 categories adds 3) or UNIQUE OUTLETS (counted once); the denominator is always ")
           .append(rowCount).append(" identified outlets.\n");
        rep.append("menus_rows=").append(menusRows).append("\n");
        rep.append("\n[1] Reconciliation\n");
        rep.append("rows_read=").append(rowCount).append(" (UNIQUE OUTLETS)\n");
        rep.append("rows_skipped_corrupt=").append(skippedRows).append("\n");
        rep.append("mapping_rows_rejected_wrong_field_count: cuisine_mapping=")
           .append(classifier.getMalformedCuisineRows())
           .append(", name_keyword_mapping=").append(classifier.getMalformedKeywordRows())
           .append(" (must be 0; non-zero means a mapping row's columns shifted)\n");
        rep.append("rows_classified_written=").append(classifiedLinesOf(classifiedRows)).append("\n");
        rep.append("restaurant_id_set_check=").append(skippedRows == 0 ? "PASS" : "FAIL (skipped rows)").append("\n");
        rep.append("rows_changed_vs_run1=").append(changedRows).append(" (categoryIds differ from run1)\n");

        rep.append("\n[2] Category membership - UNIQUE OUTLETS (run1 -> run2)\n");
        int[] run1Cats = {457, 172, 223, 69, 136, 496, 448, 75, 77, 0, 0};
        for (int k = 0; k < catIdsOrder.length; k++) {
            rep.append(catIdsOrder[k]).append("=").append(run1Cats[k]).append(" -> ")
               .append(catUniqueOutlets[k]).append('\n');
        }
        rep.append("with_at_least_one_primary=1341 -> ").append(withPrimary).append('\n');
        rep.append("with_no_primary_category=907 -> ").append(withNone).append(" (still in All Food)\n");
        rep.append("category_VALUES_total=2153 -> ").append(evCatTag + evCatName).append('\n');
        for (int k = 0; k < catIdsOrder.length; k++) {
            rep.append("values_").append(catIdsOrder[k]).append('=').append(catValues[k]).append('\n');
        }

        rep.append("\n[2b] Primary category - UNIQUE OUTLETS and share of ")
           .append(rowCount).append('\n');
        for (int k = 0; k < catIdsOrder.length; k++) {
            double share = rowCount == 0 ? 0 : primaryCounts[k] * 100.0 / rowCount;
            rep.append("primary_").append(catIdsOrder[k]).append('=').append(primaryCounts[k])
               .append(String.format(java.util.Locale.ROOT, " (%.1f%%)", share)).append('\n');
        }
        rep.append("primary_none=").append(withNone).append('\n');

        rep.append("\n[3] Evidence levels (VALUES unless noted)\n");
        rep.append("category_VERIFIED=").append(evCatVerified).append('\n');
        rep.append("category_OSM_TAG_SUPPORTED=2110 -> ").append(evCatTag).append('\n');
        rep.append("category_NAME_INFERRED=43 -> ").append(evCatName).append('\n');
        rep.append("category_UNKNOWN=769 -> ").append(evCatUnknownOutlets).append(" (UNIQUE OUTLETS with no category)\n");
        rep.append("cuisine_OSM_TAG_SUPPORTED=1147 -> ").append(evCuiTag).append('\n');
        rep.append("cuisine_NAME_INFERRED=74 -> ").append(evCuiName).append('\n');
        rep.append("cuisine_UNKNOWN=1179 -> ").append(noCuisineTag).append(" (UNIQUE OUTLETS with no cuisine)\n");
        rep.append("dish_values=251 -> ").append(evDishValues).append(" (outlets with none: ")
           .append(evDishNoOutlets).append(")\n");
        rep.append("meal_values=1144 -> ").append(evMealValues).append(" (outlets with none: ")
           .append(evMealNoOutlets).append(")\n");

        rep.append("\n[4] Conflicts (keyword vs keyword, same dimension, different result)\n");
        String[] conflicts = classifier.getKeywordConflicts();
        rep.append("keyword_conflicts=").append(conflicts.length).append('\n');
        for (int i = 0; i < conflicts.length && i < 20; i++) {
            rep.append("  ").append(conflicts[i]).append('\n');
        }

        rep.append("\n[5] Specific checks (UNIQUE OUTLETS; denominator ").append(rowCount).append(")\n");
        rep.append("amenity_cafe_total=").append(cafeAll).append('\n');
        rep.append("amenity_cafe_in_C06=").append(cafeInC06).append(" (expect every cafe)\n");
        rep.append("burger_alone_C02_only=1 -> ").append(burgerAloneC02).append('\n');
        rep.append("burger_plus_fastfood_C02_C03=47 -> ").append(burgerPlusFastFood).append('\n');
        rep.append("generic_chinese_in_C01=165 -> ").append(genericChineseC01).append('\n');
        rep.append("generic_indian_in_C01=111 -> ").append(genericIndianC01).append('\n');
        rep.append("ice_cream_C06_and_C04=35 -> ").append(iceCreamC06C04).append('\n');
        rep.append("bakery_pastry_only_S_BAKERY=65 -> ").append(bakeryPastryOnlyS_Bakery).append('\n');
        rep.append("C04_total=69 -> ").append(c04Total).append('\n');

        rep.append("\n[6] Name inference per APPLY ruleId (UNIQUE OUTLETS; examples max 10)\n");
        rep.append("outlets_with_name_only_category=27 -> ").append(nameOnlyCategory).append('\n');
        for (int a = 0; a < appliedRuleSeen; a++) {
            rep.append("  ").append(appliedRuleIdsSeen[a]).append('=').append(appliedRuleCounts[a]);
            for (int x = 0; x < appliedRuleExampleCounts[a] && x < 3; x++) {
                rep.append(" | e.g. ").append(appliedRuleExamples[a][x]);
            }
            rep.append('\n');
        }
        rep.append("REPORT_ONLY keyword match counts (now visible with the classification normalizer):\n");
        for (int k = 0; k < reportOnlyKw.length; k++) {
            rep.append("  ").append(reportOnlyKw[k]).append('=').append(reportOnlyHits[k]).append('\n');
        }
        rep.append("amenity_restaurant_name_contains_cafe_or_kafe=").append(restaurantNameContainsCafe)
           .append(" (REPORT_ONLY: NOT assigned C06 from the name)\n");

        rep.append("\n[9] establishmentType and card labels (UNIQUE OUTLETS)\n");
        for (int e = 0; e < estOrder.length; e++) {
            rep.append(estOrder[e]).append('=').append(estCounts[e]).append('\n');
        }
        rep.append("card_labels_0=742 -> ").append(labelCounts[0]).append('\n');
        int[] run1Labels = {742, 437, 585, 398, 25, 61};
        for (int n = 1; n <= 5; n++) {
            rep.append("card_labels_").append(n).append('=').append(run1Labels[n]).append(" -> ")
               .append(labelCounts[n]).append('\n');
        }
        rep.append("zero_label_causes (analysis of run-1 zero cards that remain zero):\n");
        rep.append("  no cuisine/dish/meal evidence at all=").append(zeroNoEvidence).append('\n');
        rep.append("  only a meal value, no displayable cuisine/dish=")
           .append(zeroOnlyMeal).append('\n');
        rep.append("  other (format only / mixed)=").append(zeroFormatOnly).append('\n');
        rep.append("  zero cards with no cuisine value: ").append(zeroByNoCuisine[0])
           .append("; no dish: ").append(zeroByNoDish[0]).append("; no meal: ")
           .append(zeroByNoMeal[0]).append('\n');
        for (int e = 0; e < estOrder.length; e++) {
            if (zeroByEst[e] > 0) {
                rep.append("  zero_label_by_est_").append(estOrder[e]).append('=')
                   .append(zeroByEst[e]).append('\n');
            }
        }
        rep.append("note=The Restaurant fallback label (CardLabelBuilder.RESTAURANT_FALLBACK_LABEL) gives every plain amenity=restaurant outlet one honest label instead of an empty card.\n");

        rep.append("\n[8] Unknown cuisine and no-category outlets (UNIQUE OUTLETS)\n");
        rep.append("outlets_no_cuisine_tag=1179 -> ").append(noCuisineTag).append('\n');
        rep.append("outlets_no_evidence_at_all=742 -> ").append(noEvidenceAtAll).append('\n');
        String[] unmapped = classifier.getUnmappedTags();
        rep.append("top_unmapped_tags (run2; ").append(unmapped.length).append(" distinct, top 30):\n");
        for (int u = 0; u < unmapped.length && u < 30; u++) {
            rep.append("  ").append(unmapped[u]).append('=').append(classifier.getUnmappedCount(u)).append('\n');
        }
        rep.append("top 40 names of outlets still uncategorised (keyword spotting aid):\n");
        for (int n = 0; n < uncategorisedCount && n < 40; n++) {
            rep.append("  ").append(uncategorisedNames[n]).append('\n');
        }

        rep.append("\n[8b] Mapping rows added in R2 (ruleId -> tag; run-1 unmapped counts)\n");
        String[] addedRows = {
                "M28 pasta (12)", "M29 sushi (11)", "M29 ramen (3)", "M51 tea (15)",
                "M44 barbecue (16)", "M45 hotpot (6)", "M45 steamboat (2)", "M46 bak_kut_teh (1)",
                "M25 steak (2)", "M32 noodles (5)", "M62 donut (5)", "M53 juice (3)",
                "M17 german (4)", "M18 portuguese (4)", "M19 tex-mex (5)", "M73 hong_kong (1)",
                "M73 hong_kong_style (1)", "M47 padang (1)", "M47 minang (1)", "M48 mixed_rice (1)",
                "M49 bread (1)", "M72 filipino (1)", "M40 indonesian now label-only (7)",
                "M42 asian now label-only (41)"
        };
        for (int i = 0; i < addedRows.length; i++) {
            rep.append("  ").append(addedRows[i]).append('\n');
        }
        rep.append("  still unmapped by decision: breakfast (9), local (7), indonesia_street_food (1), fries (1), delivery (1)\n");

        rep.append("\n[10] Destination zones (aid, NOT zone definitions)\n");
        rep.append("zones_defined=").append(zones.getZones().length).append('\n');
        rep.append("outlets_in_Z99=").append(rowCount).append(" (all: no zone polygons defined yet)\n");
        rep.append("zone-candidate grid aid (top 15 cells, 0.005 deg ~ 550 m; ties broken by lat then lon):\n");
        appendGridAid(rep, names, candidates, rowCount);
        rep.append("area tokens in name or address (UNIQUE OUTLETS):\n");
        for (int t = 0; t < areaTokens.length; t++) {
            rep.append("  ").append(areaTokens[t]).append('=').append(areaCounts[t]).append('\n');
        }
        rep.append("note=These are aids for the owner to trace zone boundaries on a map; no zone is defined or assigned from them.\n");

        rep.append("\n[11] Price coverage\n");
        rep.append("price_known=0 (menus.txt has no verified rows)\n");
        rep.append("price_PX=").append(rowCount).append(" (expected: all PX; no price inferred from names, brands or priceLevel)\n");
        writeDryRunFile(DRYRUN_DIR + "/phase3c_dryrun_report.txt", rep.toString());

        System.out.println("=== Phase 3c R2 dry run complete ===");
        System.out.println("outlets classified: " + rowCount + " (skipped: " + skippedRows + ")");
        System.out.println("with primary category: " + withPrimary + ", none: " + withNone);
        System.out.println("rows changed vs run1: " + changedRows);
        System.out.println("card labels 0: 742 -> " + labelCounts[0]);
        System.out.println("cafes in C06: " + cafeInC06 + "/" + cafeAll);
        System.out.println("wrote: " + DRYRUN_DIR + "/phase3c_dryrun_classified.txt, "
                + DRYRUN_DIR + "/phase3c_dryrun_report.txt");
        System.out.println("(dry run only - no production file was modified)");
    }

    /** Count evidence values of one level in an evidence array (VALUES). */
    private static int countEvidence(String[] evidence, String level) {
        int n = 0;
        for (int i = 0; i < evidence.length; i++) {
            if (level.equals(evidence[i])) {
                n++;
            }
        }
        return n;
    }

    /**
     * Read restaurantId + one column (by index) from a dry-run classified file,
     * for the run1 comparison. Arrays + counters, no Collections.
     * Precondition: file follows the phase3c_dryrun_classified layout.
     * Postcondition: returns {ids[], values[]}.
     */
    private static String[][] readIdAndColumns(String path, int columnIndex) {
        File file = new File(path);
        int rows = 0;
        try (BufferedReader r = new BufferedReader(new FileReader(file, java.nio.charset.StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (!line.isEmpty() && !line.startsWith("#") && !line.startsWith("restaurantId")) {
                    rows++;
                }
            }
        } catch (IOException e) {
            return new String[][] {new String[0], new String[0]};
        }
        String[] ids = new String[rows];
        String[] values = new String[rows];
        int idx = 0;
        try (BufferedReader r = new BufferedReader(new FileReader(file, java.nio.charset.StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#") || line.startsWith("restaurantId")) {
                    continue;
                }
                String[] f = line.split("\\|", -1);
                if (f.length > columnIndex) {
                    ids[idx] = f[0];
                    values[idx] = f[columnIndex];
                    idx++;
                }
            }
        } catch (IOException e) {
            return new String[][] {new String[0], new String[0]};
        }
        return new String[][] {ids, values};
    }

    /**
     * Append the zone-candidate grid aid: top 15 cells of 0.005 degrees (~550 m)
     * by outlet count, with centroid lat/lon, count and 3 sample names. Ties
     * are broken by lat then lon (deterministic).
     * Precondition: names/candidates arrays aligned; rowCount entries.
     * Postcondition: at most 15 lines appended to the report.
     */
    private static void appendGridAid(StringBuilder rep, String[] names,
                                      OsmCandidate[] candidates, int rowCount) {
        final double CELL = 0.005;
        int maxCells = rowCount > 0 ? rowCount : 1;
        String[] cellKeys = new String[maxCells];
        int[] cellCounts = new int[maxCells];
        double[] cellLat = new double[maxCells];
        double[] cellLon = new double[maxCells];
        String[][] cellSamples = new String[maxCells][];
        int[] cellSampleCounts = new int[maxCells];
        int cellCount = 0;
        for (int i = 0; i < rowCount; i++) {
            int latIdx = (int) Math.floor(candidates[i].getLat() / CELL);
            int lonIdx = (int) Math.floor(candidates[i].getLon() / CELL);
            String key = latIdx + "," + lonIdx;
            int found = -1;
            for (int c2 = 0; c2 < cellCount; c2++) {
                if (cellKeys[c2].equals(key)) {
                    found = c2;
                    break;
                }
            }
            if (found < 0) {
                found = cellCount++;
                cellKeys[found] = key;
                cellLat[found] = (latIdx + 0.5) * CELL; // cell centroid
                cellLon[found] = (lonIdx + 0.5) * CELL;
                cellSamples[found] = new String[3];
            }
            cellCounts[found]++;
            if (cellSampleCounts[found] < 3) {
                cellSamples[found][cellSampleCounts[found]++] = names[i];
            }
        }
        // Selection sort: count desc, ties by lat asc then lon asc.
        for (int i = 0; i < cellCount - 1; i++) {
            int best = i;
            for (int j = i + 1; j < cellCount; j++) {
                if (cellCounts[j] > cellCounts[best]
                        || (cellCounts[j] == cellCounts[best]
                            && (cellLat[j] < cellLat[best]
                                || (cellLat[j] == cellLat[best] && cellLon[j] < cellLon[best])))) {
                    best = j;
                }
            }
            if (best != i) {
                String tk = cellKeys[i]; cellKeys[i] = cellKeys[best]; cellKeys[best] = tk;
                int tc = cellCounts[i]; cellCounts[i] = cellCounts[best]; cellCounts[best] = tc;
                double tl = cellLat[i]; cellLat[i] = cellLat[best]; cellLat[best] = tl;
                double tn = cellLon[i]; cellLon[i] = cellLon[best]; cellLon[best] = tn;
                String[] ts = cellSamples[i]; cellSamples[i] = cellSamples[best]; cellSamples[best] = ts;
                int tsc = cellSampleCounts[i]; cellSampleCounts[i] = cellSampleCounts[best]; cellSampleCounts[best] = tsc;
            }
        }
        int shown = Math.min(cellCount, 15);
        for (int i = 0; i < shown; i++) {
            rep.append("  cell ").append(String.format(java.util.Locale.ROOT, "%.3f,%.3f", cellLat[i], cellLon[i]))
               .append(" count=").append(cellCounts[i]).append(" e.g. ");
            for (int s = 0; s < cellSampleCounts[i]; s++) {
                if (s > 0) {
                    rep.append("; ");
                }
                rep.append(cellSamples[i][s]);
            }
            rep.append('\n');
        }
    }

    /** Join a String[] with a separator (explicit loop, no String.join). */
    private static String join(String[] arr, String sep) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < arr.length; i++) {
            if (i > 0) {
                sb.append(sep);
            }
            sb.append(arr[i]);
        }
        return sb.toString();
    }

    private static boolean contains(String[] arr, String value) {
        for (int i = 0; i < arr.length; i++) {
            if (arr[i].equals(value)) {
                return true;
            }
        }
        return false;
    }

    private static int classifiedLinesOf(StringBuilder rows) {
        int n = 0;
        for (int i = 0; i < rows.length(); i++) {
            if (rows.charAt(i) == '\n') {
                n++;
            }
        }
        return n;
    }

    /** Count data rows in a file (skipping # and header lines). */
    private static int countDataRows(String path) {
        File file = new File(path);
        if (!file.exists() || !file.canRead()) {
            return 0;
        }
        int n = 0;
        try (BufferedReader r = new BufferedReader(new FileReader(file, java.nio.charset.StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (!line.isEmpty() && !line.startsWith("#")) {
                    n++;
                }
            }
        } catch (IOException e) {
            return 0;
        }
        return n;
    }

    /**
     * Write one dry-run file (plain overwrite: dry-run files are regenerated
     * every run and never read by production code).
     * Precondition: data/dryrun/ exists.
     * Postcondition: path holds content.
     */
    private static void writeDryRunFile(String path, String content) {
        File out = new File(path);
        try (PrintWriter w = new PrintWriter(out, "UTF-8")) {
            w.print(content);
            if (w.checkError()) {
                throw new IOException("PrintWriter reported an error");
            }
        } catch (IOException e) {
            throw new DatasetException("Cannot write " + path, e);
        }
    }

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
        try (BufferedReader r = new BufferedReader(new FileReader(file, java.nio.charset.StandardCharsets.UTF_8))) {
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
        try (BufferedReader r = new BufferedReader(new FileReader(file, java.nio.charset.StandardCharsets.UTF_8))) {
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
