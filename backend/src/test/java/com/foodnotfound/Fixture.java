package com.foodnotfound;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Path;

import com.foodnotfound.io.RestaurantFileManager;

/**
 * Shared fixture builder for Phase 4 tests: writes valid (or deliberately
 * broken) restaurants.v2 files plus a reference_points.txt into a temp dir.
 * All data is fictional.
 */
final class Fixture {

    private Fixture() {
    }

    /** The exact header the Stage 2 writer emits. */
    static final String HEADER = String.join("|", RestaurantFileManager.COLUMNS);

    static final String SCHEMA = "#schema=restaurants.v2|source=test fixture";

    /** One valid row with all 37 fields (multi-valued + escaped characters). */
    static final String ROW_TEMPLATE =
            // 1-6: restaurantId, osmType, osmId, name, altNames, establishmentType
            "R00001|node|1001|Test Kitchen|Alt Name|RESTAURANT"
            // 7-12: brand, lat, lon, coordBasis, address, zoneId
            + "|Test Brand|3.1000000|101.6000000|NODE|1 Test Street|Z99"
            // 13-19: categoryIds, primaryCategoryId, cuisines, rawCuisine,
            //         mealTypes, dishTypes, factualTags
            + "|C05;S_CAFE|C05|Japanese|japanese|MAIN|SUSHI|"
            // 20-26: priceKnown, min, max, basis, bandIds, source, checkedAt
            + "|false||||PX||"
            // 27-32: hours, website, status, verification, collected, sourceUpd
            + "|Mo-Su 10:00-22:00|https://example.com|ACTIVE|AUTO|2026-11-30|"
            // 33-37: categoryEvidence, cuisineEvidence, dishEv, mealEv, hints
            + "|OSM_TAG_SUPPORTED|OSM_TAG_SUPPORTED|||";

    /**
     * Write a restaurants file with the given rows.
     * Precondition: dir exists; rows are complete 37-field lines.
     * Postcondition: dir/restaurants.txt holds schema+header+rows.
     */
    static Path restaurantsFile(Path dir, String... rows) throws IOException {
        return write(dir.resolve("restaurants.txt"), SCHEMA, HEADER, rows);
    }

    /**
     * Write a restaurants file with a custom schema line / header.
     * Precondition: dir exists.
     * Postcondition: the file holds the given lines.
     */
    static Path write(Path file, String schemaLine, String header, String... rows)
            throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append(schemaLine).append('\n');
        if (header != null) {
            sb.append(header).append('\n');
        }
        for (int i = 0; i < rows.length; i++) {
            sb.append(rows[i]).append('\n');
        }
        try (PrintWriter w = new PrintWriter(file.toFile(), "UTF-8")) {
            w.print(sb.toString());
        }
        return file;
    }

    /** A row builder so tests can tweak single fields (37 fields exactly). */
    static String row(String id, double lat, double lon, String cuisines,
                      String cuisineEvidence, String categoryIds, String categoryEvidence,
                      String zoneId, String status, String verificationStatus) {
        String primary = categoryIds.isEmpty() ? "" : categoryIds.split(";")[0];
        return id + "|node|1001|Test " + id + "||RESTAURANT||" + lat + "|" + lon
                + "|NODE||" + zoneId + "|" + categoryIds + "|" + primary
                + "|" + cuisines + "|raw|MAIN|||"          // 18 dish, 19 factual empty
                + "false||||"                                // 20 priceKnown, 21-23 price cols
                + "PX||"                                     // 24 bandIds, 25 source
                + "|24/7|https://test.example|"              // 26 checkedAt, 27 hours, 28 website
                + status + "|" + verificationStatus + "|2026-11-30|" // 29-31
                + "|"                                        // 32 sourceUpdatedAt
                + categoryEvidence + "|" + cuisineEvidence  // 33, 34
                + "|||";                                     // 35-37 dishEv, mealEv, hints
    }

    /** Minimal reference_points.txt (2 coverage origins, 5 km each). */
    static Path referencePoints(Path dir) throws IOException {
        String content =
                "#schema=reference_points.v1\n"
                + "originId|name|lat|lon|type|role|radiusKm|enabled|source|coordMethod|status|checkedAt|accessNote\n"
                + "T01|Test Gate One|3.1000000|101.6000000|MAIN_GATE|BOUNDARY_AND_ORIGIN|5|true|test|NODE|OSM_SUPPORTED|2026-11-30|\n"
                + "T02|Test Gate Two|3.2000000|101.7000000|MAIN_GATE|BOUNDARY_AND_ORIGIN|5|true|test|NODE|OSM_SUPPORTED|2026-11-30|\n";
        Path p = dir.resolve("reference_points.txt");
        try (PrintWriter w = new PrintWriter(p.toFile(), "UTF-8")) {
            w.print(content);
        }
        return p;
    }

    /** Write a restaurants.txt.bak file with the given rows. */
    static Path bakFile(Path dir, String... rows) throws IOException {
        return write(dir.resolve("restaurants.txt.bak"), SCHEMA, HEADER, rows);
    }
}
