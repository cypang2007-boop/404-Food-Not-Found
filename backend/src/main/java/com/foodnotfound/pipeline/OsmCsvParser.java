package com.foodnotfound.pipeline;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;

import com.foodnotfound.exception.DatasetException;

/**
 * Phase 3a parser: reads the raw Overpass CSV (tab-separated, "@" header names)
 * into OsmCandidate[] + count. NO Collections (master rule 2).
 *
 * Quoting rules (verified against the real file): a value containing special
 * characters is wrapped in double quotes; a quoted value may contain TABS and
 * NEWLINES (PIDEZZA's website spans 3 physical lines); "" inside quotes is one
 * literal quote. So parsing is character-based on the whole file content, not
 * line-based — physical line count is NOT the record count.
 */
public class OsmCsvParser {

    private OsmCandidate[] candidates = new OsmCandidate[64];
    private int count = 0;
    private int malformedCount = 0;

    /**
     * Parse the raw file into candidates.
     * Precondition: path points to an Overpass [out:csv] file whose first line
     * is the @-header; columns may appear in any order (found by name).
     * Postcondition: getCount() records parsed; getMalformedCount() counts rows
     * that could not be parsed (skipped, never crash).
     * @throws DatasetException when the file is missing/unreadable or has no header.
     */
    public OsmCandidate[] parse(String path) {
        String content = readFile(path);
        // Split into records/fields in one character pass, honouring quotes.
        String[][] records = splitRecords(content);
        if (records.length == 0) {
            throw new DatasetException("No header row in " + path);
        }
        // Map header names to column indexes (find by NAME, never position).
        String[] header = records[0];
        int colType = headerIndex(header, "@type");
        int colId = headerIndex(header, "@id");
        int colLat = headerIndex(header, "@lat");
        int colLon = headerIndex(header, "@lon");
        int colName = headerIndex(header, "name");
        int colNameEn = headerIndex(header, "name:en");
        int colNameMs = headerIndex(header, "name:ms");
        int colAltName = headerIndex(header, "alt_name");
        int colBrand = headerIndex(header, "brand");
        int colAmenity = headerIndex(header, "amenity");
        int colShop = headerIndex(header, "shop");
        int colCuisine = headerIndex(header, "cuisine");
        int colDietHalal = headerIndex(header, "diet:halal");
        int colDietVeg = headerIndex(header, "diet:vegetarian");
        int colHousenumber = headerIndex(header, "addr:housenumber");
        int colStreet = headerIndex(header, "addr:street");
        int colSuburb = headerIndex(header, "addr:suburb");
        int colCity = headerIndex(header, "addr:city");
        int colPostcode = headerIndex(header, "addr:postcode");
        int colOpening = headerIndex(header, "opening_hours");
        int colWebsite = headerIndex(header, "website");
        int colContactWebsite = headerIndex(header, "contact:website");
        int colCheckDate = headerIndex(header, "check_date");
        if (colType < 0 || colId < 0 || colLat < 0 || colLon < 0) {
            throw new DatasetException("Header lacks @type/@id/@lat/@lon in " + path);
        }

        for (int r = 1; r < records.length; r++) {
            String[] f = records[r];
            try {
                addCandidate(buildCandidate(f,
                        colType, colId, colLat, colLon, colName, colNameEn, colNameMs,
                        colAltName, colBrand, colAmenity, colShop, colCuisine,
                        colDietHalal, colDietVeg, colHousenumber, colStreet, colSuburb,
                        colCity, colPostcode, colOpening, colWebsite, colContactWebsite,
                        colCheckDate));
            } catch (Exception e) {
                // One bad row must not kill the import: count it and continue.
                malformedCount++;
            }
        }
        // Return exactly count entries (no trailing nulls).
        OsmCandidate[] result = new OsmCandidate[count];
        System.arraycopy(candidates, 0, result, 0, count);
        return result;
    }

    public int getCount() { return count; }
    public int getMalformedCount() { return malformedCount; }

    /**
     * Append one candidate, growing the array with System.arraycopy when full.
     * Precondition: c is not null.
     * Postcondition: count has increased by one.
     */
    private void addCandidate(OsmCandidate c) {
        if (count == candidates.length) {
            OsmCandidate[] bigger = new OsmCandidate[candidates.length * 2];
            System.arraycopy(candidates, 0, bigger, 0, candidates.length);
            candidates = bigger;
        }
        candidates[count++] = c;
    }

    /**
     * Build one candidate from a parsed field row.
     * Precondition: f holds the record's fields; index arrays map field names.
     * Postcondition: returns a candidate with "" for absent columns.
     * @throws NumberFormatException/ArrayIndexOutOfBounds (caught by the loop)
     * when id/lat/lon are not parseable numbers.
     */
    private OsmCandidate buildCandidate(String[] f, int colType, int colId, int colLat,
            int colLon, int colName, int colNameEn, int colNameMs, int colAltName,
            int colBrand, int colAmenity, int colShop, int colCuisine, int colDietHalal,
            int colDietVeg, int colHousenumber, int colStreet, int colSuburb, int colCity,
            int colPostcode, int colOpening, int colWebsite, int colContactWebsite,
            int colCheckDate) {
        String type = field(f, colType).trim();
        long id = Long.parseLong(field(f, colId).trim());
        // lat/lon: empty is legal (way without centre); 0/0 is the sentinel.
        String latText = field(f, colLat).trim();
        String lonText = field(f, colLon).trim();
        double lat = latText.isEmpty() ? 0.0 : Double.parseDouble(latText);
        double lon = lonText.isEmpty() ? 0.0 : Double.parseDouble(lonText);
        // Coord basis from the OSM element type (plan Section 8: out centre is
        // the bounding-box centre for ways and relations, exact for nodes).
        String coordBasis;
        if ("node".equals(type)) {
            coordBasis = OsmCandidate.COORD_BASIS_NODE;
        } else if ("way".equals(type)) {
            coordBasis = OsmCandidate.COORD_BASIS_WAY_CENTRE;
        } else {
            coordBasis = OsmCandidate.COORD_BASIS_RELATION_CENTRE;
        }
        // Name with fallbacks: name, then name:en, then name:ms (plan Section 8).
        String name = field(f, colName);
        if (name.isEmpty()) {
            name = field(f, colNameEn);
        }
        if (name.isEmpty()) {
            name = field(f, colNameMs);
        }
        // Address: join the present parts with ", " (plan Section 8).
        String address = joinAddress(field(f, colHousenumber), field(f, colStreet),
                field(f, colSuburb), field(f, colCity), field(f, colPostcode));
        // Website: website, else contact:website.
        String website = field(f, colWebsite);
        if (website.isEmpty()) {
            website = field(f, colContactWebsite);
        }
        return new OsmCandidate(type, id, lat, lon, coordBasis, name,
                field(f, colAltName), field(f, colBrand), field(f, colAmenity),
                field(f, colShop), field(f, colCuisine), field(f, colDietHalal),
                field(f, colDietVeg), address, field(f, colOpening), website,
                field(f, colCheckDate));
    }

    /** Field value at index, "" when the column is absent or the row is short. */
    private static String field(String[] f, int idx) {
        if (idx < 0 || idx >= f.length) {
            return "";
        }
        String v = f[idx];
        return v == null ? "" : v;
    }

    /** Header column index by name, -1 when absent. */
    private static int headerIndex(String[] header, String name) {
        for (int i = 0; i < header.length; i++) {
            if (name.equals(header[i])) {
                return i;
            }
        }
        return -1;
    }

    /** Join non-empty address parts with ", ". */
    private static String joinAddress(String... parts) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            String p = parts[i] == null ? "" : parts[i].trim();
            if (p.isEmpty()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(p);
        }
        return sb.toString();
    }

    /**
     * Character-level record/field splitter honouring double quotes:
     * - fields separated by TAB
     * - records separated by newline (LF; CR is ignored to support CRLF)
     * - a quoted field may contain tabs and newlines; "" is a literal quote
     * Precondition: content is the whole file text (header + rows).
     * Postcondition: returns one String[] per record, each holding its fields
     * with the outer quotes removed and "" unescaped; an unterminated quote
     * swallows to end-of-file (that record is likely malformed downstream).
     */
    private static String[][] splitRecords(String content) {
        // First pass: count records to size the array (no Collections).
        int recordCount = 0;
        boolean inQuotes = false;
        for (int i = 0; i < content.length(); i++) {
            char c = content.charAt(i);
            if (c == '"') {
                // Toggle on a single quote; a doubled "" toggles twice (no-op).
                inQuotes = !inQuotes;
            } else if (c == '\n' && !inQuotes) {
                recordCount++;
            }
        }
        if (content.length() > 0 && !content.endsWith("\n")) {
            recordCount++; // last record without trailing newline
        }
        // Skip a trailing empty line: file ending with "\n" already counted above
        // only real records (each \n closes one record). An empty final line
        // ("...x\n") yields no extra record because the \n ends record x.
        String[][] records = new String[Math.max(recordCount, 1)][];
        int recIdx = 0;
        String[] current = new String[32];
        int fieldIdx = 0;
        StringBuilder value = new StringBuilder();
        inQuotes = false;
        boolean sawAny = false; // any character in the current record
        for (int i = 0; i < content.length(); i++) {
            char c = content.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < content.length() && content.charAt(i + 1) == '"') {
                        value.append('"'); // "" = one literal quote
                        i++;                // consume the second quote
                    } else {
                        inQuotes = false;  // closing quote
                    }
                } else {
                    value.append(c);       // tabs/newlines are data inside quotes
                }
            } else {
                if (c == '"') {
                    inQuotes = true;
                    sawAny = true;
                } else if (c == '\t') {
                    current = appendField(current, fieldIdx++, value.toString());
                    value.setLength(0);
                    sawAny = true;
                } else if (c == '\n') {
                    current = appendField(current, fieldIdx++, value.toString());
                    value.setLength(0);
                    // Store the record with exactly fieldIdx fields.
                    if (sawAny || fieldIdx > 1) {
                        String[] rec = new String[fieldIdx];
                        System.arraycopy(current, 0, rec, 0, fieldIdx);
                        if (recIdx < records.length) {
                            records[recIdx++] = rec;
                        }
                    }
                    current = new String[32];
                    fieldIdx = 0;
                    sawAny = false;
                } else if (c != '\r') {
                    value.append(c);
                    sawAny = true;
                }
            }
        }
        // Final record without trailing newline.
        if (value.length() > 0 || fieldIdx > 0 || sawAny) {
            current = appendField(current, fieldIdx++, value.toString());
            String[] rec = new String[fieldIdx];
            System.arraycopy(current, 0, rec, 0, fieldIdx);
            if (recIdx < records.length) {
                records[recIdx++] = rec;
            }
        }
        // Trim to the real number of records.
        String[][] result = new String[recIdx][];
        System.arraycopy(records, 0, result, 0, recIdx);
        return result;
    }

    /** Append one field value, growing the row array when full. */
    private static String[] appendField(String[] row, int idx, String value) {
        if (idx >= row.length) {
            String[] bigger = new String[row.length * 2];
            System.arraycopy(row, 0, bigger, 0, row.length);
            row = bigger;
        }
        row[idx] = value;
        return row;
    }

    /**
     * Read the whole file (File checks + BufferedReader, master rule 13).
     * Precondition: path exists and is a readable UTF-8 text file.
     * Postcondition: returns the full content.
     * @throws DatasetException when missing/unreadable.
     */
    private static String readFile(String path) {
        File file = new File(path);
        if (!file.exists()) {
            throw new DatasetException("Raw file missing: " + path);
        }
        if (!file.canRead()) {
            throw new DatasetException("Raw file not readable: " + path);
        }
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new FileReader(file, java.nio.charset.StandardCharsets.UTF_8))) {
            // Character-level read so nothing depends on line boundaries.
            char[] buffer = new char[8192];
            int n;
            while ((n = r.read(buffer)) != -1) {
                sb.append(buffer, 0, n);
            }
        } catch (IOException e) {
            throw new DatasetException("Cannot read " + path, e);
        }
        return sb.toString();
    }
}
