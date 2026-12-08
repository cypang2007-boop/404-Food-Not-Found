package com.foodnotfound.service;

import com.foodnotfound.model.Restaurant;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * Attaches the OpenStreetMap diet:halal tag to each restaurant, matched by OSM type and id.
 * yes / only -> HALAL, no -> NOT_HALAL, anything else or untagged -> null (unknown).
 * This is a community tag, not a JAKIM certificate; the UI says so.
 * Data: restaurant-data/halal_osm.txt (osmType|osmId|dietHalal), plain arrays per the course rules.
 */
final class HalalTags {
    private static final int MAX = 5000;

    private HalalTags() {}

    static Restaurant[] apply(Restaurant[] restaurants) {
        String[] keys = new String[MAX];
        String[] values = new String[MAX];
        int count = load(keys, values);
        for (Restaurant r : restaurants) {
            var d = r.getDatasetDetails();
            if (d == null || d.osmType() == null || d.osmId() == null) continue;
            String key = d.osmType() + "|" + d.osmId();
            for (int i = 0; i < count; i++) {
                if (keys[i].equals(key)) {
                    r.setHalal(values[i]);
                    r.setHalalBasis("OSM_TAG");
                    break;
                }
            }
        }
        return restaurants;
    }

    private static int load(String[] keys, String[] values) {
        var stream = HalalTags.class.getResourceAsStream("/restaurant-data/halal_osm.txt");
        if (stream == null) return 0; // no tag file: every restaurant stays "unknown"
        int n = 0;
        try (var reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            boolean header = true;
            while ((line = reader.readLine()) != null && n < MAX) {
                if (line.isBlank() || line.startsWith("#")) continue;
                if (header) { header = false; continue; }
                String[] f = line.split("\\|", -1);
                if (f.length < 3) continue;
                String status = switch (f[2].trim().toLowerCase()) {
                    case "yes", "only" -> "HALAL";
                    case "no" -> "NOT_HALAL";
                    default -> null;
                };
                if (status == null) continue;
                keys[n] = f[0].trim() + "|" + f[1].trim();
                values[n] = status;
                n++;
            }
        } catch (IOException e) {
            return n; // keep whatever was read; the rest stay unknown
        }
        return n;
    }
}
