package com.foodnotfound.pipeline;

import com.foodnotfound.model.ReferencePoint;

/**
 * Builds the Overpass query for the 5 km union around every coverage origin
 * (plan Section 9.2). The union body is shared between the data query
 * ([out:csv], "out center;") and the count query ([out:json], "out count;").
 *
 * Why CSV: Overpass can return tab-separated text, so Java needs no JSON
 * library for the data rows (risk R6). Only the small count reply is JSON and
 * is parsed with indexOf/substring in DatasetImporter.
 */
public class OverpassQueryBuilder {

    /** The three selectors per origin, exactly as plan Section 9.2. */
    private static final String AMENITY_PATTERN = "^(restaurant|fast_food|cafe|food_court|ice_cream)$";
    private static final String SHOP_PATTERN = "^(bakery|pastry|ice_cream)$";
    private static final String CUISINE_PATTERN = "(^|;)bubble_tea(;|$)";

    /**
     * Area ids for the optional collection-time exclusion (plan Section 9.2):
     * Overpass area id = 3600000000 + relation id. Default OFF because Overpass
     * counts a way/relation that merely TOUCHES an area as inside — Java's
     * polygon check (Phase 3) is always the final authority.
     */
    private static final String[] EXCLUDE_AREA_IDS = {
            "3604046604",  // UM
            "3614114109",  // KK13
            "3617087779",  // KK9
            "3613327861"   // UMMC/PPUM
    };

    /**
     * Data query: CSV output, one union, 3 selectors per coverage origin,
     * optional compound exclusion.
     * Precondition: origins[0..count-1] are coverage origins (enabled,
     * BOUNDARY_AND_ORIGIN) with valid lat/lon and radiusKm > 0; count matches
     * the array's meaningful length (never a hardcoded 7).
     * Postcondition: returns a complete Overpass QL query ending in
     * "out center;" that selects dining outlets in the union of the origins'
     * radius circles.
     */
    public static String buildDataQuery(ReferencePoint[] origins, int count, boolean excludeCompounds) {
        StringBuilder q = new StringBuilder();
        q.append("[out:csv(::type,::id,::lat,::lon,name,\"name:en\",\"name:ms\",\"name:zh\",alt_name,brand,\n")
          .append("         amenity,shop,cuisine,\"diet:halal\",\"diet:vegetarian\",\n")
          .append("         \"addr:housenumber\",\"addr:street\",\"addr:suburb\",\"addr:city\",\"addr:postcode\",\n")
          .append("         opening_hours,website,\"contact:website\",check_date;true;\"\\t\")][timeout:180];\n")
          .append("(\n")
          .append(unionBody(origins, count))
          .append(");\n");
        if (excludeCompounds) {
            // Plan Section 9.2 optional subtraction: replace the plain output with
            // the candidate set minus everything inside the four compounds.
            q.setLength(q.length() - 3); // drop the trailing ");\n"
            q.append(")->.cand;\n")
              .append("(\n");
            for (int i = 0; i < EXCLUDE_AREA_IDS.length; i++) {
                q.append("  nwr.cand(area:").append(EXCLUDE_AREA_IDS[i]).append(");\n");
            }
            q.append(")->.inside;\n")
              .append("(.cand; - .inside;);\n");
        }
        q.append("out center;");
        return q.toString();
    }

    /**
     * Count query: same union, JSON output, "out count;".
     * Precondition: as buildDataQuery (coverage origins, count meaningful).
     * Postcondition: returns a query ending in "out count;" whose reply is a
     * small JSON document with total/way/node/relation counts.
     */
    public static String buildCountQuery(ReferencePoint[] origins, int count) {
        return "[out:json][timeout:180];\n"
                + "(\n"
                + unionBody(origins, count)
                + ");\n"
                + "out count;";
    }

    /**
     * The shared union body: per origin the 3 selectors, radius taken from each
     * origin's radiusKm converted km -> metres (never a hardcoded 5000).
     * Precondition: origins[0..count-1] valid coverage origins.
     * Postcondition: each origin contributes exactly 3 selector lines.
     */
    private static String unionBody(ReferencePoint[] origins, int count) {
        StringBuilder body = new StringBuilder();
        for (int i = 0; i < count; i++) {
            ReferencePoint o = origins[i];
            int radiusM = (int) Math.round(o.getRadiusKm() * 1000);
            body.append("  nwr[\"amenity\"~\"").append(AMENITY_PATTERN)
                .append("\"](around:").append(radiusM).append(',').append(o.getLat())
                .append(',').append(o.getLon()).append(");\n");
            body.append("  nwr[\"shop\"~\"").append(SHOP_PATTERN)
                .append("\"](around:").append(radiusM).append(',').append(o.getLat())
                .append(',').append(o.getLon()).append(");\n");
            body.append("  nwr[\"cuisine\"~\"").append(CUISINE_PATTERN)
                .append("\"](around:").append(radiusM).append(',').append(o.getLat())
                .append(',').append(o.getLon()).append(");\n");
        }
        return body.toString();
    }
}
