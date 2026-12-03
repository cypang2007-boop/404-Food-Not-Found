package com.foodnotfound.pipeline;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;

import com.foodnotfound.exception.DatasetException;
import com.foodnotfound.model.DestinationZone;
import com.foodnotfound.util.GeographyUtils;

/**
 * Phase 3c zone assigner (plan Section 13): assigns an outlet to a destination
 * zone by point-in-polygon (ray casting via GeographyUtils). Rules:
 * - Inside polygon(s) -> the LOWEST precedence number wins.
 * - Equal precedence + overlap -> first defined zone (documented in the report;
 *   a human should resolve genuine overlaps by editing precedences).
 * - No polygon contains the point -> Z99 (Other / Unclassified Area).
 * - NEVER snap a point to the nearest zone.
 * With an empty zones file every outlet is Z99 - reported honestly.
 */
public class ZoneAssigner {

    private final DestinationZone[] zones;
    private final int zoneCount;

    /**
     * Load zones from the plan Section 13 file.
     * Precondition: path follows the zones.v1 format (ZONE header, P|lat,lon
     * lines, END) or does not exist (no zones defined yet).
     * Postcondition: every zone's polygon is loaded; zoneCount reflects the file.
     * @throws DatasetException when the file exists but is unreadable.
     */
    public ZoneAssigner(String zonesPath) {
        this.zones = loadZones(zonesPath);
        this.zoneCount = zones.length;
    }

    /**
     * Assign one outlet to a zone.
     * Precondition: lat/lon are valid degrees (Phase 3a already validated).
     * Postcondition: returns a zone id - a defined zone's id when the point is
     * inside its polygon (lowest precedence on overlap), else Z99. Never snaps.
     */
    public String assign(double lat, double lon) {
        int bestIdx = -1;
        int bestPrecedence = Integer.MAX_VALUE;
        for (int i = 0; i < zoneCount; i++) {
            DestinationZone z = zones[i];
            if (!z.hasPolygon()) {
                continue; // the Z99 placeholder has no polygon
            }
            if (!GeographyUtils.insideRing(lat, lon, z.getPolyLat(), z.getPolyLon(), z.getPointCount())) {
                continue;
            }
            // Lower precedence number wins; ties keep the first (documented).
            if (z.getPrecedence() < bestPrecedence) {
                bestPrecedence = z.getPrecedence();
                bestIdx = i;
            }
        }
        if (bestIdx < 0) {
            return DestinationZone.FALLBACK_ZONE_ID;
        }
        return zones[bestIdx].getZoneId();
    }

    /** Defined zones (for the report). */
    public DestinationZone[] getZones() {
        DestinationZone[] copy = new DestinationZone[zoneCount];
        System.arraycopy(zones, 0, copy, 0, zoneCount);
        return copy;
    }

    /**
     * Parse the plan Section 13 zones file: ZONE|id|name|precedence=..|verified=..|
     * source=..|checkedAt=.. then P|lat,lon lines then END.
     * Precondition: the file may be missing (empty zone set) or well-formed.
     * Postcondition: returns the parsed zones (Z99 placeholder included).
     * @throws DatasetException when the file exists but cannot be read.
     */
    private static DestinationZone[] loadZones(String path) {
        File file = new File(path);
        if (!file.exists() || !file.canRead()) {
            return new DestinationZone[0];
        }
        DestinationZone[] found = new DestinationZone[16];
        int foundCount = 0;
        double[] lat = new double[32];
        double[] lon = new double[32];
        int n = 0;
        String zoneId = null, name = "", source = "";
        int precedence = 99;
        boolean verified = false;
        try (BufferedReader r = new BufferedReader(new FileReader(file, java.nio.charset.StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.startsWith("ZONE|")) {
                    // Flush any unterminated previous zone (defensive).
                    if (zoneId != null && foundCount < found.length) {
                        found[foundCount++] = buildZone(zoneId, name, precedence, verified, source, lat, lon, n);
                    }
                    String[] f = line.split("\\|", -1);
                    zoneId = f[1];
                    name = f.length > 2 ? f[2] : "";
                    precedence = intValue(f, "precedence", 99);
                    verified = boolValue(f, "verified", false);
                    source = strValue(f, "source", "");
                    n = 0;
                } else if (line.startsWith("P|") && zoneId != null) {
                    String[] c = line.substring(2).split(",", -1);
                    if (n == lat.length) {
                        double[] biggerLat = new double[lat.length * 2];
                        double[] biggerLon = new double[lon.length * 2];
                        System.arraycopy(lat, 0, biggerLat, 0, lat.length);
                        System.arraycopy(lon, 0, biggerLon, 0, lon.length);
                        lat = biggerLat;
                        lon = biggerLon;
                    }
                    lat[n] = Double.parseDouble(c[0]);
                    lon[n] = Double.parseDouble(c[1]);
                    n++;
                } else if (line.equals("END") && zoneId != null) {
                    if (foundCount == found.length) {
                        DestinationZone[] bigger = new DestinationZone[found.length * 2];
                        System.arraycopy(found, 0, bigger, 0, found.length);
                        found = bigger;
                    }
                    found[foundCount++] = buildZone(zoneId, name, precedence, verified, source, lat, lon, n);
                    zoneId = null;
                    n = 0;
                }
            }
        } catch (IOException e) {
            throw new DatasetException("Cannot read " + path, e);
        }
        DestinationZone[] result = new DestinationZone[foundCount];
        System.arraycopy(found, 0, result, 0, foundCount);
        return result;
    }

    private static DestinationZone buildZone(String id, String name, int precedence, boolean verified,
                                             String source, double[] lat, double[] lon, int n) {
        double[] exactLat = new double[n];
        double[] exactLon = new double[n];
        System.arraycopy(lat, 0, exactLat, 0, n);
        System.arraycopy(lon, 0, exactLon, 0, n);
        return new DestinationZone(id, name, precedence, verified, source, exactLat, exactLon, n);
    }

    // Small key=value parsers for the ZONE header fields (explicit loops).

    private static int intValue(String[] fields, String key, int fallback) {
        for (int i = 0; i < fields.length; i++) {
            if (fields[i].startsWith(key + "=")) {
                try {
                    return Integer.parseInt(fields[i].substring(key.length() + 1).trim());
                } catch (NumberFormatException e) {
                    return fallback;
                }
            }
        }
        return fallback;
    }

    private static boolean boolValue(String[] fields, String key, boolean fallback) {
        for (int i = 0; i < fields.length; i++) {
            if (fields[i].startsWith(key + "=")) {
                return "true".equals(fields[i].substring(key.length() + 1).trim());
            }
        }
        return fallback;
    }

    private static String strValue(String[] fields, String key, String fallback) {
        for (int i = 0; i < fields.length; i++) {
            if (fields[i].startsWith(key + "=")) {
                return fields[i].substring(key.length() + 1).trim();
            }
        }
        return fallback;
    }
}
