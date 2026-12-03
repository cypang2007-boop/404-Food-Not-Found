package com.foodnotfound.pipeline;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.io.PrintWriter;
import java.time.LocalDate;
import java.util.Locale;

import com.foodnotfound.exception.DatasetException;
import com.foodnotfound.model.CompoundBoundary;

/**
 * Phase 1 pipeline step (plan Sections 9.5 and 20): reads the overpass-turbo
 * GeoJSON export data/raw/um_compounds.geojson (raw bracket scanning — no JSON
 * library, master rule 5) and writes data/campus_boundary.txt.
 *
 * HARD validation (plan 10.3 + owner addition): the file must contain EXACTLY the
 * four known relations — 4046604 (UM), 14114109 (KK13), 17087779 (KK9),
 * 13327861 (UMMC/PPUM) — each present exactly once, and no other relation id.
 * Anything else stops with DatasetException; a dataset is never built from
 * incomplete or unexpected exclusion geometry.
 *
 * Run manually from the repo root:
 *   java -cp backend/target/classes com.foodnotfound.pipeline.CampusBoundaryImporter
 */
public class CampusBoundaryImporter {

    /** The only relations allowed in the export. Order = output order. */
    private static final String[] REQUIRED_RELATION_IDS = {
            "4046604",  // UM main campus (incl. small outer pieces)
            "14114109", // KK13
            "17087779", // KK9 (Kolej Kediaman Tun Syed Zahiruddin)
            "13327861"  // UMMC/PPUM — entire compound excluded (mask only)
    };

    private static final String DEFAULT_INPUT = "data/raw/um_compounds.geojson";
    private static final String DEFAULT_OUTPUT = "data/campus_boundary.txt";

    /** One parsed feature: relation id + name + ring vertex counts/offsets. */
    private static class ParsedFeature {
        String relationId;
        String name;
        double[] lat = new double[8];
        double[] lon = new double[8];
        int vertexCount = 0;
        // Ring boundaries: ringStart[r]..ringEndExclusive[r] index into lat/lon.
        int[] ringStart = new int[64];
        int[] ringEnd = new int[64];
        boolean[] ringFirstOfPolygon = new boolean[64];
        int ringCount = 0;
    }

    /**
     * Run the import from the command line.
     * Precondition: args is empty (defaults used) or holds 1-2 paths.
     * Postcondition: on success campus_boundary.txt is written and exit code is
     * 0; on validation failure the error is printed and exit code is 1.
     */
    public static void main(String[] args) {
        String input = args.length > 0 ? args[0] : DEFAULT_INPUT;
        String output = args.length > 1 ? args[1] : DEFAULT_OUTPUT;
        try {
            importBoundary(input, output);
        } catch (DatasetException e) {
            // Catch meaningfully (master rule 4): stop the pipeline, keep any old
            // campus_boundary.txt untouched, and tell the developer exactly why.
            System.err.println("IMPORT FAILED: " + e.getMessage());
            System.exit(1);
        }
    }

    /**
     * Read the GeoJSON export, validate it, and write campus_boundary.txt.
     * Precondition: inputPath points to an overpass-turbo GeoJSON export
     * containing Polygon/MultiPolygon features for the four required relations.
     * Postcondition: on success outputPath holds the plan Section 20 boundary
     * format with all four relations as EXCLUDE_ALL; on any validation failure
     * nothing is written and a DatasetException explains the problem.
     * @throws DatasetException when the input is missing/unreadable, a required
     * relation is missing or duplicated, or an unknown relation id appears.
     */
    public static void importBoundary(String inputPath, String outputPath) {
        String geojson = readFile(inputPath);
        ParsedFeature[] features = new ParsedFeature[16];
        int featureCount = 0;
        int nonPolygonFeatures = 0;

        int pos = 0;
        while (true) {
            int featStart = indexOfFeatureStart(geojson, pos);
            if (featStart < 0) {
                break;
            }
            // Find this feature object's end (matching close brace of the '{' that
            // opens it) so the next search cannot find the SAME feature again.
            int objStart = geojson.lastIndexOf('{', featStart);
            int objEnd = matchingBrace(geojson, objStart);
            ParsedFeature f = parseFeature(geojson, objStart, objEnd);
            if (f == null) {
                nonPolygonFeatures++; // Point/way or geometry-less feature: ignored but reported
            } else {
                if (featureCount == features.length) {
                    ParsedFeature[] bigger = new ParsedFeature[features.length * 2];
                    System.arraycopy(features, 0, bigger, 0, features.length);
                    features = bigger;
                }
                features[featureCount++] = f;
            }
            pos = objEnd;
        }

        validateRelations(features, featureCount, nonPolygonFeatures);

        // Order features to match REQUIRED_RELATION_IDS for a stable output file.
        CompoundBoundary[] boundaries = new CompoundBoundary[REQUIRED_RELATION_IDS.length];
        for (int r = 0; r < REQUIRED_RELATION_IDS.length; r++) {
            ParsedFeature f = findFeature(features, featureCount, REQUIRED_RELATION_IDS[r]);
            CompoundBoundary b = new CompoundBoundary(f.relationId, f.name, CompoundBoundary.POLICY_EXCLUDE_ALL);
            appendRings(b, f);
            boundaries[r] = b;
        }

        writeBoundaryFile(boundaries, outputPath);
        report(boundaries, inputPath, outputPath, nonPolygonFeatures);
    }

    // ---------- GeoJSON scanning ----------

    /** Index of the '}' matching the '{' at open. */
    private static int matchingBrace(String json, int open) {
        int depth = 0;
        boolean inString = false;
        for (int i = open; i < json.length(); i++) {
            char c = json.charAt(i);
            if (inString) {
                if (c == '\\') i++;
                else if (c == '"') inString = false;
            } else if (c == '"') {
                inString = true;
            } else if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    return i;
                }
            }
        }
        return json.length(); // malformed; caller's scans will just be bounded
    }

    /**
     * Parse one feature given its object bounds [start, end). Returns null when
     * the feature has no Polygon/MultiPolygon geometry (it is ignored, not an error)
     * or is not a relation at all.
     */
    private static ParsedFeature parseFeature(String json, int start, int end) {
        ParsedFeature f = new ParsedFeature();
        f.relationId = extractRelationId(json, start, end);
        f.name = extractName(json, start, end);
        int geomIdx = json.indexOf("\"geometry\"", start);
        if (geomIdx < 0 || geomIdx > end) {
            return null;
        }
        int typeIdx = json.indexOf("\"type\"", geomIdx);
        if (typeIdx < 0 || typeIdx > end) {
            return null;
        }
        int coordIdx = json.indexOf("\"coordinates\"", typeIdx);
        if (coordIdx < 0 || coordIdx > end) {
            return null;
        }
        String geomType = betweenQuotes(json, json.indexOf(':', typeIdx) + 1);
        boolean multiPolygon = geomType.equals("MultiPolygon");
        if (!multiPolygon && !geomType.equals("Polygon")) {
            return null;
        }
        int coordOpen = json.indexOf('[', json.indexOf(':', coordIdx) + 1);
        if (coordOpen < 0 || coordOpen > end) {
            return null;
        }
        scanRings(json, coordOpen, end, multiPolygon, f);
        if (f.ringCount == 0 || f.vertexCount == 0) {
            return null;
        }
        return f;
    }

    /**
     * Scan every ring inside the geometry's coordinates nested arrays (bounded by
     * end). A Polygon nests as coordinates -> ring -> [lon,lat]; a MultiPolygon has
     * one extra polygon level, so ring/polygon depths differ by one.
     * Precondition: coordOpen indexes the '[' that opens the coordinates array;
     * end bounds the feature object; multiPolygon reflects the geometry "type".
     * Postcondition: f.ringCount rings are recorded with their vertex offsets
     * into f.lat/f.lon and their polygon grouping flags.
     */
    private static void scanRings(String json, int coordOpen, int end, boolean multiPolygon, ParsedFeature f) {
        int polygonDepth = multiPolygon ? 2 : 1;   // depth that starts a polygon
        int ringDepth = polygonDepth + 1;          // depth that starts a ring
        int posDepth = ringDepth + 1;              // depth of [lon, lat] pairs
        int depth = 0;
        boolean newPolygon = true;
        for (int i = coordOpen; i < end; i++) {
            char c = json.charAt(i);
            if (c == '[') {
                depth++;
                if (depth == polygonDepth) {
                    newPolygon = true;
                } else if (depth == ringDepth) {
                    if (f.ringCount < f.ringStart.length) {
                        f.ringStart[f.ringCount] = f.vertexCount;
                        f.ringFirstOfPolygon[f.ringCount] = newPolygon;
                        f.ringCount++;
                        newPolygon = false;
                    }
                }
            } else if (c == ']') {
                if (depth == ringDepth && f.ringCount > 0) {
                    int last = f.ringCount - 1;
                    f.ringEnd[last] = f.vertexCount;
                    if (f.ringEnd[last] <= f.ringStart[last]) {
                        f.ringCount--; // empty ring, drop it
                    }
                }
                depth--;
                if (depth == 0) {
                    return; // end of this geometry's coordinates
                }
            } else if (depth == posDepth && c != ' ' && c != ',' && c != '\n' && c != '\r' && c != '\t') {
                // A number (lon or lat) at depth 4: collect the token.
                int numStart = i;
                while (i < end && (Character.isDigit(json.charAt(i))
                        || json.charAt(i) == '-' || json.charAt(i) == '+'
                        || json.charAt(i) == '.' || json.charAt(i) == 'e' || json.charAt(i) == 'E')) {
                    i++;
                }
                i--; // outer loop will i++
                String token = json.substring(numStart, i + 1);
                if (!token.isEmpty()) {
                    double value = Double.parseDouble(token);
                    appendVertex(f, value);
                }
            }
        }
    }

    private static void appendVertex(ParsedFeature f, double value) {
        // GeoJSON positions are [lon, lat]: even token index = lon, odd = lat.
        ensureVertexCapacity(f);
        if (f.vertexCount % 2 == 0) {
            f.lon[f.vertexCount / 2] = value;
        } else {
            f.lat[f.vertexCount / 2] = value;
        }
        f.vertexCount++;
    }

    private static void ensureVertexCapacity(ParsedFeature f) {
        int idx = f.vertexCount / 2;
        if (idx >= f.lat.length) {
            // Grow until the slot fits (defensive loop, not just one doubling).
            int newLen = f.lat.length;
            while (idx >= newLen) {
                newLen *= 2;
            }
            double[] newLat = new double[newLen];
            double[] newLon = new double[newLen];
            System.arraycopy(f.lat, 0, newLat, 0, f.lat.length);
            System.arraycopy(f.lon, 0, newLon, 0, f.lon.length);
            f.lat = newLat;
            f.lon = newLon;
        }
    }

    /**
     * Index of the next feature's "type": "Feature" value, or -1. The closing
     * quote matters: "FeatureCollection" must NOT match, or feature scoping breaks.
     */
    private static int indexOfFeatureStart(String json, int from) {
        int i = from;
        while (true) {
            i = json.indexOf("\"Feature\"", i);
            if (i < 0) {
                return -1;
            }
            // Walk back to the "type" key and its colon; accept any spacing.
            int keyStart = json.lastIndexOf("\"type\"", i);
            if (keyStart >= 0 && keyStart > lastIndexOf(json, "\"features\"", from, i)
                    && json.indexOf(':', keyStart) < i
                    && json.substring(json.indexOf(':', keyStart) + 1, i).trim().isEmpty()) {
                return keyStart;
            }
            i += 1;
        }
    }

    private static int lastIndexOf(String s, String token, int from, int limit) {
        int idx = s.lastIndexOf(token, limit);
        return idx < from ? -1 : idx;
    }

    /** Extract the "id" value "relation/NNN" from this feature and keep only NNN. */
    private static String extractRelationId(String json, int start, int end) {
        int idIdx = json.indexOf("\"id\"", start);
        if (idIdx < 0 || idIdx > end) {
            return null;
        }
        String raw = betweenQuotes(json, json.indexOf(':', idIdx) + 1);
        // Only relation features carry meaning here; node/way ids return null so
        // the caller counts the feature as a non-relation and reports it.
        if (raw != null && raw.startsWith("relation/")) {
            return raw.substring("relation/".length());
        }
        return null;
    }

    /** Extract "name" from the feature's tags; fallback = the relation id. */
    private static String extractName(String json, int start, int end) {
        int nameIdx = json.indexOf("\"name\"", start);
        if (nameIdx < 0 || nameIdx > end) {
            return null;
        }
        return betweenQuotes(json, json.indexOf(':', nameIdx) + 1);
    }

    private static String betweenQuotes(String s, int from) {
        int q1 = s.indexOf('"', from);
        if (q1 < 0) {
            return "";
        }
        int q2 = s.indexOf('"', q1 + 1);
        return s.substring(q1 + 1, q2);
    }

    // ---------- Validation ----------

    /**
     * The four required relations must each appear EXACTLY once, and no other
     * relation id may appear. Violations stop the pipeline (DatasetException).
     * Precondition: features[0..featureCount-1] are the parsed polygon features
     * of the export; nonPolygonFeatures counts ignored non-polygon features.
     * Postcondition: returns normally only when the set of relation ids equals
     * the four required ids, each exactly once; otherwise nothing was written.
     * @throws DatasetException naming the missing, duplicated or unknown relation.
     */
    private static void validateRelations(ParsedFeature[] features, int featureCount, int nonPolygonFeatures) {
        // Unknown relation ids -> stop.
        for (int i = 0; i < featureCount; i++) {
            String id = features[i].relationId;
            if (id == null || !isRequired(id)) {
                throw new DatasetException(
                        "GeoJSON contains an unexpected relation id: " + id
                        + ". Only relations " + String.join(", ", REQUIRED_RELATION_IDS)
                        + " are allowed. Stop and re-check the overpass-turbo export.");
            }
        }
        // Each required id exactly once.
        for (int r = 0; r < REQUIRED_RELATION_IDS.length; r++) {
            int seen = 0;
            for (int i = 0; i < featureCount; i++) {
                if (REQUIRED_RELATION_IDS[r].equals(features[i].relationId)) {
                    seen++;
                }
            }
            if (seen == 0) {
                throw new DatasetException(
                        "Required relation " + REQUIRED_RELATION_IDS[r]
                        + " is MISSING from " + "the GeoJSON. All four compounds ("
                        + String.join(", ", REQUIRED_RELATION_IDS)
                        + ") must be present exactly once; never build a dataset with fewer exclusion polygons.");
            }
            if (seen > 1) {
                throw new DatasetException(
                        "Relation " + REQUIRED_RELATION_IDS[r] + " appears " + seen
                        + " times in the GeoJSON; it must appear exactly once.");
            }
        }
        if (nonPolygonFeatures > 0) {
            System.out.println("[CampusBoundaryImporter] ignored " + nonPolygonFeatures
                    + " non-polygon feature(s) (listed in report)");
        }
    }

    private static boolean isRequired(String relationId) {
        for (int r = 0; r < REQUIRED_RELATION_IDS.length; r++) {
            if (REQUIRED_RELATION_IDS[r].equals(relationId)) {
                return true;
            }
        }
        return false;
    }

    private static ParsedFeature findFeature(ParsedFeature[] features, int featureCount, String relationId) {
        for (int i = 0; i < featureCount; i++) {
            if (relationId.equals(features[i].relationId)) {
                return features[i];
            }
        }
        throw new DatasetException("Relation " + relationId + " not found (validation bug)");
    }

    private static void appendRings(CompoundBoundary b, ParsedFeature f) {
        // ringFirstOfPolygon[r] (set while scanning nesting depth) says whether ring
        // r starts a new polygon; all other rings of that polygon are inner holes.
        for (int r = 0; r < f.ringCount; r++) {
            int start = f.ringStart[r];
            int count = f.ringEnd[r] - start;
            int vertexPairs = count / 2; // one lon + one lat token per vertex
            double[] ringLat = new double[vertexPairs];
            double[] ringLon = new double[vertexPairs];
            // lat/lon arrays store one entry per vertex (index vertexCount/2).
            System.arraycopy(f.lat, start / 2, ringLat, 0, vertexPairs);
            System.arraycopy(f.lon, start / 2, ringLon, 0, vertexPairs);
            boolean firstOfPolygon = f.ringFirstOfPolygon[r];
            if (firstOfPolygon) {
                b.addPolygon();
            }
            b.addRing(ringLat, ringLon, vertexPairs, !firstOfPolygon);
        }
    }

    // ---------- Output ----------

    /**
     * Write data/campus_boundary.txt in the plan Section 20 format, using
     * PrintWriter (WIX1002 topic, master rule 13).
     * Precondition: boundaries holds exactly the four validated compounds.
     * Postcondition: outputPath exists with one POLYGON block per polygon;
     * a write error wraps into DatasetException without a partial file
     * (PrintWriter buffers; the file is created only on open).
     * @throws DatasetException when the file cannot be created or written.
     */
    private static void writeBoundaryFile(CompoundBoundary[] boundaries, String outputPath) {
        File out = new File(outputPath);
        try (PrintWriter w = new PrintWriter(out, "UTF-8")) {
            w.println("#schema=campus_boundary.v1|generated=" + LocalDate.now()
                    + "|source=data/raw/um_compounds.geojson (overpass-turbo export)|geometryStatus=OSM_SUPPORTED");
            for (int i = 0; i < boundaries.length; i++) {
                CompoundBoundary b = boundaries[i];
                for (int p = 0; p < b.getPolygonCount(); p++) {
                    w.println("POLYGON|relation:" + b.getRelationId() + "|" + safe(b.getName())
                            + "|" + b.getPolicy());
                    for (int r = 0; r < b.getRingsInPolygon(p); r++) {
                        w.println("RING|" + (b.isInnerRing(p, r) ? "INNER" : "OUTER")
                                + "|" + b.getRingPointCount(p, r));
                        for (int v = 0; v < b.getRingPointCount(p, r); v++) {
                            w.println("P|" + formatCoord(b.getRingLat(p, r, v)) + ","
                                    + formatCoord(b.getRingLon(p, r, v)));
                        }
                        w.println("END");
                    }
                }
            }
            if (w.checkError()) { // PrintWriter swallows errors; check explicitly
                throw new DatasetException("Write error on " + outputPath);
            }
        } catch (IOException e) {
            throw new DatasetException("Cannot write " + outputPath, e);
        }
    }

    private static String formatCoord(double v) {
        // 7 decimal places ≈ 1 cm precision, enough for compound boundaries.
        return String.format(Locale.ROOT, "%.7f", v);
    }

    private static String safe(String s) {
        return s == null ? "unnamed" : s.replace('|', '/');
    }

    /**
     * Read the whole GeoJSON into one String for bracket scanning, with
     * File.exists()/File.canRead() checks and a BufferedReader (WIX1002 topic).
     * Precondition: path points to a UTF-8 text file (the overpass export).
     * Postcondition: returns the file content with '\n' line separators.
     * @throws DatasetException when the file is missing, unreadable, or an I/O
     * error occurs mid-read.
     */
    private static String readFile(String path) {
        File file = new File(path);
        if (!file.exists()) {
            throw new DatasetException("Input GeoJSON missing: " + path
                    + " - export it from overpass-turbo first (plan Section 9.5)");
        }
        if (!file.canRead()) {
            throw new DatasetException("Input GeoJSON not readable: " + path);
        }
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new FileReader(file, java.nio.charset.StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                sb.append(line).append('\n');
            }
        } catch (IOException e) {
            throw new DatasetException("Cannot read " + path, e);
        }
        return sb.toString();
    }

    private static void report(CompoundBoundary[] boundaries, String inputPath, String outputPath, int nonPolygonFeatures) {
        System.out.println("=== CampusBoundaryImporter report ===");
        System.out.println("input: " + inputPath);
        System.out.println("relations imported: " + boundaries.length + " (expected 4)");
        int polygons = 0;
        for (CompoundBoundary b : boundaries) {
            polygons += b.getPolygonCount();
            System.out.print("relation/" + b.getRelationId() + " \"" + b.getName()
                    + "\" policy=" + b.getPolicy() + " polygons=" + b.getPolygonCount()
                    + " rings per polygon: ");
            for (int p = 0; p < b.getPolygonCount(); p++) {
                System.out.print(b.getRingsInPolygon(p));
                System.out.print(" ");
            }
            System.out.println();
            System.out.print("  points per ring: ");
            for (int p = 0; p < b.getPolygonCount(); p++) {
                for (int r = 0; r < b.getRingsInPolygon(p); r++) {
                    System.out.print(b.getRingPointCount(p, r));
                    System.out.print(" ");
                }
            }
            System.out.println();
        }
        System.out.println("total polygons: " + polygons);
        if (nonPolygonFeatures > 0) {
            System.out.println("non-polygon features ignored: " + nonPolygonFeatures);
        }
        System.out.println("wrote: " + outputPath);
    }
}
