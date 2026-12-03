package com.foodnotfound.io;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.io.PrintWriter;

import com.foodnotfound.exception.DatasetException;
import com.foodnotfound.model.CatalogRestaurant;
import com.foodnotfound.util.TxtCodec;

/**
 * Reader/writer for data/restaurants.txt (schema restaurants.v2, 37 columns).
 * Delimiters follow the Stage 2 writer exactly: single-valued fields are
 * TxtCodec-escaped then '|' separated; multi-valued columns are ';' separated
 * with each value as-is (values never contain a raw ';' or '|').
 *
 * Safety: header checks (schema line + column header), a 37-field check per
 * row, a .bak fallback when the main file is missing/unreadable, and a
 * skipped-rows counter with reasons. A row is never silently mangled.
 */
public class RestaurantFileManager {

    /** The exact column header of restaurants.v2 (order is the contract). */
    public static final String[] COLUMNS = {
        "restaurantId", "osmType", "osmId", "name", "altNames", "establishmentType",
        "brand", "lat", "lon", "coordBasis", "address", "zoneId", "categoryIds",
        "primaryCategoryId", "cuisines", "rawCuisine", "mealTypes", "dishTypes",
        "factualTags", "priceKnown", "minPriceRM", "maxPriceRM", "priceBasis",
        "priceBandIds", "priceSource", "priceCheckedAt", "openingHoursRaw", "website",
        "status", "verificationStatus", "collectedAt", "sourceUpdatedAt",
        "categoryEvidence", "cuisineEvidence", "dishTypeEvidence", "mealTypeEvidence",
        "nameHints"
    };

    public static final int COLUMN_COUNT = 37;

    /** Load statistics (visible to /api/dataset/info). */
    public static class LoadStats {
        public int rowsLoaded;
        public int skippedRows;
        public String[] skipReasons = new String[32];
        public int skipReasonCount;
        /**
         * Rows where a value column is non-empty and its evidence column is
         * entirely EMPTY: expected until R3 grades those dimensions. Not
         * corruption. Counted once per affected column, so the row total can
         * exceed rowsLoaded.
         */
        public int ungradedEvidenceRows;
        public int ungradedCategoryRows;
        public int ungradedCuisineRows;
        public int ungradedDishRows;
        public int ungradedMealRows;
        /**
         * Rows where a NON-EMPTY evidence column's length differs from its
         * value column: real corruption. Expected 0.
         */
        public int evidenceMisalignedRows;
        public String schemaLine = "";
        public int rowsWithDishEvidence;
        public int rowsWithMealEvidence;

        public void addSkipReason(String reason) {
            if (skipReasonCount < skipReasons.length) {
                skipReasons[skipReasonCount++] = reason;
            }
        }
    }

    /**
     * Load restaurants.txt from the given directory (file: dir/restaurants.txt).
     * Falls back to the .bak copy when the main file is missing or unreadable.
     * Precondition: dir points at the data directory (may be a test fixture).
     * Postcondition: on success returns the loaded rows and stats; a file that
     * fails the schema/header checks throws (we never guess a layout).
     * @throws DatasetException when neither file exists or both are unusable.
     */
    public CatalogRestaurant[] load(String dir, LoadStats stats) {
        File main = new File(dir, "restaurants.txt");
        File bak = new File(dir, "restaurants.txt.bak");
        if (main.exists() && main.canRead()) {
            try {
                return readFile(main, stats);
            } catch (DatasetException e) {
                // Header/schema failure on the main file: try the .bak before
                // giving up (Phase 4 rule 8: read-side .bak fallback).
                if (bak.exists() && bak.canRead()) {
                    return readFile(bak, stats);
                }
                throw e;
            }
        }
        if (bak.exists() && bak.canRead()) {
            return readFile(bak, stats);
        }
        throw new DatasetException("restaurants.txt not found in " + dir);
    }

    /**
     * Read and parse one file.
     * Precondition: file exists and is readable.
     * Postcondition: rows loaded; bad rows skipped and counted with reasons.
     * @throws DatasetException on a wrong schema line or column header.
     */
    private CatalogRestaurant[] readFile(File file, LoadStats stats) throws DatasetException {
        CatalogRestaurant[] items = new CatalogRestaurant[1024];
        int count = 0;
        try (BufferedReader r = new BufferedReader(new FileReader(file, java.nio.charset.StandardCharsets.UTF_8))) {
            String schemaLine = r.readLine();
            if (schemaLine == null || !schemaLine.startsWith("#schema=restaurants.v2")) {
                throw new DatasetException("Wrong schema line in " + file + ": "
                        + (schemaLine == null ? "(empty)" : schemaLine));
            }
            stats.schemaLine = schemaLine;
            String headerLine = r.readLine();
            String[] header = headerLine == null || headerLine.isEmpty()
                    ? new String[0] : headerLine.split("\\|", -1);
            if (header.length != COLUMN_COUNT) {
                throw new DatasetException("Wrong column count in header of " + file
                        + ": " + header.length + " (expected " + COLUMN_COUNT + ")");
            }
            for (int i = 0; i < COLUMN_COUNT; i++) {
                if (!COLUMNS[i].equals(header[i])) {
                    throw new DatasetException("Column " + (i + 1) + " of " + file
                            + " is \"" + header[i] + "\", expected \"" + COLUMNS[i] + "\"");
                }
            }
            String line;
            int lineNo = 2;
            while ((line = r.readLine()) != null) {
                lineNo++;
                if (line.trim().isEmpty()) {
                    continue;
                }
                CatalogRestaurant parsed = parseRow(line, lineNo, stats);
                if (parsed == null) {
                    continue; // skipped and counted inside parseRow
                }
                if (count == items.length) {
                    CatalogRestaurant[] bigger = new CatalogRestaurant[items.length * 2];
                    System.arraycopy(items, 0, bigger, 0, items.length);
                    items = bigger;
                }
                items[count++] = parsed;
            }
        } catch (IOException e) {
            throw new DatasetException("Cannot read " + file, e);
        }
        stats.rowsLoaded = count;
        CatalogRestaurant[] result = new CatalogRestaurant[count];
        System.arraycopy(items, 0, result, 0, count);
        return result;
    }

    /**
     * Parse one data row into a CatalogRestaurant.
     * Precondition: line is a non-empty row of a verified restaurants.v2 file.
     * Postcondition: returns the parsed row, or null when the row was skipped
     * (wrong field count, bad numbers, duplicate id check left to the caller);
     * every skip is counted with a reason.
     */
    private CatalogRestaurant parseRow(String line, int lineNo, LoadStats stats) {
        String[] f = line.split("\\|", -1);
        if (f.length != COLUMN_COUNT) {
            stats.skippedRows++;
            stats.addSkipReason("line " + lineNo + ": " + f.length + " fields (expected 37)");
            return null;
        }
        try {
            String restaurantId = TxtCodec.unescape(f[0]);
            if (restaurantId.isEmpty()) {
                stats.skippedRows++;
                stats.addSkipReason("line " + lineNo + ": empty restaurantId");
                return null;
            }
            long osmId = Long.parseLong(f[2].trim());
            double lat = f[7].isEmpty() ? 0.0 : Double.parseDouble(f[7]);
            double lon = f[8].isEmpty() ? 0.0 : Double.parseDouble(f[8]);
            double minPrice = f[20].isEmpty() ? 0.0 : Double.parseDouble(f[20]);
            double maxPrice = f[21].isEmpty() ? 0.0 : Double.parseDouble(f[21]);
            boolean priceKnown = "true".equals(f[19].trim());

            // Multi-valued columns: split on ';' exactly as the writer joined.
            String[] categoryIds = splitList(f[12]);
            String[] cuisines = splitList(f[14]);
            String[] mealTypes = splitList(f[16]);
            String[] dishTypes = splitList(f[17]);
            String[] factualTags = splitList(f[18]);
            String[] priceBandIds = splitList(f[23]);
            String[] categoryEvidence = splitList(f[32]);
            String[] cuisineEvidence = splitList(f[33]);
            String[] dishTypeEvidence = splitList(f[34]);
            String[] mealTypeEvidence = splitList(f[35]);
            String[] nameHints = splitList(f[36]);

            // Two distinct cases, counted separately (Phase 4 Fix 1):
            // 1. UNGRADED (expected until R3): a value column is non-empty but
            //    its evidence column is entirely empty -> pad with UNKNOWN.
            // 2. MISALIGNED (real corruption): a non-empty evidence column
            //    whose length differs from its value column -> pad with UNKNOWN.
            // Both still load; every missing entry is UNKNOWN (no behaviour
            // change - only the counting differs).
            if (hasNonEmpty(categoryIds) && !hasNonEmpty(categoryEvidence)) {
                stats.ungradedEvidenceRows++;
                stats.ungradedCategoryRows++;
            }
            if (hasNonEmpty(cuisines) && !hasNonEmpty(cuisineEvidence)) {
                stats.ungradedEvidenceRows++;
                stats.ungradedCuisineRows++;
            }
            if (hasNonEmpty(dishTypes) && !hasNonEmpty(dishTypeEvidence)) {
                stats.ungradedEvidenceRows++;
                stats.ungradedDishRows++;
            }
            if (hasNonEmpty(mealTypes) && !hasNonEmpty(mealTypeEvidence)) {
                stats.ungradedEvidenceRows++;
                stats.ungradedMealRows++;
            }
            boolean misaligned = (hasNonEmpty(categoryEvidence)
                    && categoryEvidence.length != categoryIds.length)
                    || (hasNonEmpty(cuisineEvidence)
                    && cuisineEvidence.length != cuisines.length)
                    || (hasNonEmpty(dishTypeEvidence)
                    && dishTypeEvidence.length != dishTypes.length)
                    || (hasNonEmpty(mealTypeEvidence)
                    && mealTypeEvidence.length != mealTypes.length);
            if (misaligned) {
                stats.evidenceMisalignedRows++;
            }
            // Pad any short evidence array with "" (= UNKNOWN) to keep the
            // value/evidence alignment invariant on the in-memory object.
            categoryEvidence = padTo(categoryEvidence, categoryIds.length);
            cuisineEvidence = padTo(cuisineEvidence, cuisines.length);
            dishTypeEvidence = padTo(dishTypeEvidence, dishTypes.length);
            mealTypeEvidence = padTo(mealTypeEvidence, mealTypes.length);
            // Evidence coverage counts REAL evidence values only: a padded ""
            // is UNKNOWN, not collected evidence.
            if (hasNonEmpty(dishTypeEvidence)) {
                stats.rowsWithDishEvidence++;
            }
            if (hasNonEmpty(mealTypeEvidence)) {
                stats.rowsWithMealEvidence++;
            }

            return new CatalogRestaurant(
                    restaurantId, TxtCodec.unescape(f[1]), osmId, TxtCodec.unescape(f[3]),
                    TxtCodec.unescape(f[4]), TxtCodec.unescape(f[5]), TxtCodec.unescape(f[6]),
                    lat, lon, TxtCodec.unescape(f[9]), TxtCodec.unescape(f[10]),
                    TxtCodec.unescape(f[11]), categoryIds, TxtCodec.unescape(f[13]),
                    cuisines, TxtCodec.unescape(f[15]), mealTypes, dishTypes, factualTags,
                    priceKnown, minPrice, maxPrice, TxtCodec.unescape(f[22]),
                    priceBandIds, TxtCodec.unescape(f[24]), TxtCodec.unescape(f[25]),
                    TxtCodec.unescape(f[26]), TxtCodec.unescape(f[27]),
                    TxtCodec.unescape(f[28]), TxtCodec.unescape(f[29]),
                    TxtCodec.unescape(f[30]), TxtCodec.unescape(f[31]),
                    categoryEvidence, cuisineEvidence, dishTypeEvidence, mealTypeEvidence,
                    nameHints);
        } catch (NumberFormatException e) {
            stats.skippedRows++;
            stats.addSkipReason("line " + lineNo + ": bad numeric field ("
                    + e.getMessage() + ")");
            return null;
        }
    }

    /**
     * Write rows to dir/restaurants.txt using the same layout as the Stage 2
     * writer (used by the round-trip preservation test; production data files
     * are NOT written in Phase 4 - this is test/verification only).
     * Precondition: rows non-null; each row has all fields set.
     * Postcondition: the file holds the rows in restaurants.v2 layout.
     */
    public void write(String dir, CatalogRestaurant[] rows, int count) {
        File out = new File(dir, "restaurants.txt");
        try (PrintWriter w = new PrintWriter(out, "UTF-8")) {
            w.println("#schema=restaurants.v2|source=round-trip write");
            w.println(String.join("|", COLUMNS));
            for (int i = 0; i < count; i++) {
                w.println(toRow(rows[i]));
            }
            if (w.checkError()) {
                throw new IOException("PrintWriter reported an error");
            }
        } catch (IOException e) {
            throw new DatasetException("Cannot write " + out, e);
        }
    }

    /** One row exactly as the Stage 2 writer emitted it. */
    private String toRow(CatalogRestaurant r) {
        StringBuilder sb = new StringBuilder(256);
        sb.append(TxtCodec.escape(r.getRestaurantId())).append('|')
          .append(TxtCodec.escape(r.getOsmType())).append('|')
          .append(r.getOsmId()).append('|')
          .append(TxtCodec.escape(r.getName())).append('|')
          .append(TxtCodec.escape(r.getAltNames())).append('|')
          .append(TxtCodec.escape(r.getEstablishmentType())).append('|')
          .append(TxtCodec.escape(r.getBrand())).append('|')
          .append(r.getLat()).append('|')
          .append(r.getLon()).append('|')
          .append(TxtCodec.escape(r.getCoordBasis())).append('|')
          .append(TxtCodec.escape(r.getAddress())).append('|')
          .append(TxtCodec.escape(r.getZoneId())).append('|')
          .append(join(r.getCategoryIds())).append('|')
          .append(TxtCodec.escape(r.getPrimaryCategoryId())).append('|')
          .append(join(r.getCuisines())).append('|')
          .append(TxtCodec.escape(r.getRawCuisine())).append('|')
          .append(join(r.getMealTypes())).append('|')
          .append(join(r.getDishTypes())).append('|')
          .append(join(r.getFactualTags())).append('|')
          .append(r.isPriceKnown()).append('|')
          .append(priceNum(r.getMinPriceRM())).append('|')
          .append(priceNum(r.getMaxPriceRM())).append('|')
          .append(TxtCodec.escape(r.getPriceBasis())).append('|')
          .append(join(r.getPriceBandIds())).append('|')
          .append(TxtCodec.escape(r.getPriceSource())).append('|')
          .append(TxtCodec.escape(r.getPriceCheckedAt())).append('|')
          .append(TxtCodec.escape(r.getOpeningHoursRaw())).append('|')
          .append(TxtCodec.escape(r.getWebsite())).append('|')
          .append(TxtCodec.escape(r.getStatus())).append('|')
          .append(TxtCodec.escape(r.getVerificationStatus())).append('|')
          .append(TxtCodec.escape(r.getCollectedAt())).append('|')
          .append(TxtCodec.escape(r.getSourceUpdatedAt())).append('|')
          .append(join(r.getCategoryEvidence())).append('|')
          .append(join(r.getCuisineEvidence())).append('|')
          .append(join(r.getDishTypeEvidence())).append('|')
          .append(join(r.getMealTypeEvidence())).append('|')
          .append(join(r.getNameHints()));
        return sb.toString();
    }

    private static String priceNum(double v) {
        return v == 0.0 ? "" : String.valueOf(v);
    }

    private static String join(String[] arr) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < arr.length; i++) {
            if (i > 0) {
                sb.append(';');
            }
            sb.append(arr[i]);
        }
        return sb.toString();
    }

    /** Split a ';'-separated column (empty -> empty array). */
    private static String[] splitList(String field) {
        if (field == null || field.isEmpty()) {
            return new String[0];
        }
        String[] parts = field.split(";", -1);
        int n = 0;
        for (int i = 0; i < parts.length; i++) {
            if (!parts[i].isEmpty()) {
                n++;
            }
        }
        String[] out = new String[n];
        int idx = 0;
        for (int i = 0; i < parts.length; i++) {
            if (!parts[i].isEmpty()) {
                out[idx++] = parts[i];
            }
        }
        return out;
    }

    /** Pad a short evidence array with "" (UNKNOWN) to the value length. */
    private static String[] padTo(String[] evidence, int valueLength) {
        if (evidence.length >= valueLength) {
            return evidence;
        }
        String[] out = new String[valueLength];
        System.arraycopy(evidence, 0, out, 0, evidence.length);
        for (int i = evidence.length; i < valueLength; i++) {
            out[i] = "";
        }
        return out;
    }

    /** True when the array has at least one non-empty value (real evidence). */
    private static boolean hasNonEmpty(String[] arr) {
        for (int i = 0; i < arr.length; i++) {
            if (arr[i] != null && !arr[i].isEmpty()) {
                return true;
            }
        }
        return false;
    }
}
