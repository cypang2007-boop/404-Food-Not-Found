package com.foodnotfound.util;

/**
 * Parses the small Overpass count reply (JSON) with indexOf/substring only -
 * no JSON library (master rule 15). The count reply is tiny (one element),
 * so simple scanning is safe and easy for a first-year reader.
 *
 * Real reply shape (verified 29 Nov 2026 against overpass-api.de): a single
 * element of "type": "count" whose tags hold the numbers as strings, e.g.
 * {"type":"count","id":0,"tags":{"nodes":"2216","ways":"181","relations":"6","total":"2403"}}
 */
public final class CountJsonParser {

    private CountJsonParser() {
        // static-only class: never instantiated
    }

    /**
     * Extract a quoted string value for a key, e.g. "timestamp_osm_base".
     * Precondition: json contains "\"key\":\"value\"" for the given key, or not.
     * Postcondition: returns the value; "" when the key is absent.
     */
    public static String extractString(String json, String key) {
        int keyIdx = json.indexOf("\"" + key + "\"");
        if (keyIdx < 0) {
            return "";
        }
        int colon = json.indexOf(':', keyIdx);
        if (colon < 0) {
            return "";
        }
        int q1 = json.indexOf('"', colon + 1);
        if (q1 < 0) {
            return "";
        }
        int q2 = json.indexOf('"', q1 + 1);
        if (q2 < 0) {
            return "";
        }
        return json.substring(q1 + 1, q2);
    }

    /**
     * Extract a numeric value for a key, whether Overpass wrote it as a string
     * ("total": "2403") or a bare number ("total": 2403).
     * Precondition: json contains "\"key\": <number-or-quoted-number>", or not.
     * Postcondition: returns the parsed long; 0 when the key is absent or not
     * a number (never throws - a malformed count is not worth crashing on).
     */
    public static long extractLongValue(String json, String key) {
        int keyIdx = json.indexOf("\"" + key + "\"");
        if (keyIdx < 0) {
            return 0;
        }
        int colon = json.indexOf(':', keyIdx);
        if (colon < 0) {
            return 0;
        }
        int pos = colon + 1;
        // Skip whitespace between the colon and the value.
        while (pos < json.length() && Character.isWhitespace(json.charAt(pos))) {
            pos++;
        }
        if (pos >= json.length()) {
            return 0;
        }
        String num;
        if (json.charAt(pos) == '"') {
            // Quoted number: read until the closing quote.
            int q2 = json.indexOf('"', pos + 1);
            if (q2 < 0) {
                return 0;
            }
            num = json.substring(pos + 1, q2).trim();
        } else {
            // Bare number: read until the next separator (, } or ]).
            int end = pos;
            while (end < json.length() && ",}]".indexOf(json.charAt(end)) < 0) {
                end++;
            }
            num = json.substring(pos, end).trim();
        }
        try {
            return Long.parseLong(num);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /**
     * The reply's total element count. Overpass puts it in the count element's
     * "total" tag.
     * Precondition: json is an Overpass count reply (out count;).
     * Postcondition: returns the total; 0 when absent.
     */
    public static long extractTotal(String json) {
        return extractLongValue(json, "total");
    }

    /**
     * Count of elements of one type (node/way/relation). Overpass pluralises
     * the keys in the count element's tags: nodes/ways/relations.
     * Precondition: json is an Overpass count reply; type is one of
     * "node"/"way"/"relation" (singular).
     * Postcondition: returns that type's count; 0 when absent.
     */
    public static long extractTypeCount(String json, String type) {
        String pluralKey;
        if ("node".equals(type)) {
            pluralKey = "nodes";
        } else if ("way".equals(type)) {
            pluralKey = "ways";
        } else if ("relation".equals(type)) {
            pluralKey = "relations";
        } else {
            return 0;
        }
        return extractLongValue(json, pluralKey);
    }
}
