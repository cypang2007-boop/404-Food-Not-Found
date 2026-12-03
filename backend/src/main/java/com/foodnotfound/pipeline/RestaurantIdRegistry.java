package com.foodnotfound.pipeline;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.io.PrintWriter;

import com.foodnotfound.exception.DatasetException;
import com.foodnotfound.util.GeographyUtils;
import com.foodnotfound.util.TextNormalizer;

/**
 * Permanent restaurant IDs (plan Section 12): every outlet gets "R00001"-style
 * IDs that NEVER change across rebuilds. Member 3's reviews point at these IDs,
 * so a wrong ID means reviews on the wrong restaurant. Array position is never
 * the ID; IDs are looked up by binary search over the osmKey-sorted registry.
 *
 * Registry file format (data/restaurant_id_registry.txt):
 *   #schema=registry.v1
 *   osmKey|restaurantId|status|firstSeen|lastSeen|aliasOf
 * status: ACTIVE / MISSING_IN_SOURCE (kept forever, hidden) / RETIRED (human only).
 *
 * Re-identification ("same outlet re-mapped under a new osmKey") needs the name
 * and coordinates of the PREVIOUS build's outlets. The registry file does not
 * store them, so the previous data/candidates_identified.txt is loaded as a
 * side table (osmKey -> normalized name + lat/lon) when present.
 */
public class RestaurantIdRegistry {

    // Counters for this build (for the quality report).
    private int newIds = 0;
    private int reusedIds = 0;
    private int reidentifiedIds = 0;
    private int missingInSource = 0;

    // Parallel registry rows, kept SORTED by osmKey (binary-searchable).
    private String[] osmKeys = new String[64];
    private String[] restaurantIds = new String[64];
    private String[] statuses = new String[64];
    private String[] firstSeen = new String[64];
    private String[] lastSeen = new String[64];
    private String[] aliasOf = new String[64];
    private int rowCount = 0;

    // Side table from the previous candidates_identified.txt: for every registry
    // osmKey that had coordinates last build. Parallel arrays keyed by row index.
    private final String[] prevNameByRow = new String[4096];
    private final double[] prevLatByRow = new double[4096];
    private final double[] prevLonByRow = new double[4096];
    private final boolean[] prevHasCoords = new boolean[4096];

    /** Next never-used ID number: highest existing + 1 (an ID number is never reused). */
    private int nextIdNumber = 1;

    private final String registryPath;
    private final String today;

    /** Re-identification proximity threshold (plan Section 12: 30 m). */
    private static final double REIDENTIFY_RADIUS_M = 30.0;

    /**
     * Load the registry (empty when the file is missing - the first build).
     * Precondition: path follows the registry format or does not exist yet;
     * prevCandidatesPath may be null (no previous build).
     * Postcondition: rows loaded and sorted by osmKey; nextIdNumber is one past
     * the highest existing number; previous names/coords indexed by row.
     */
    public RestaurantIdRegistry(String registryPath, String today, String prevCandidatesPath) {
        this.registryPath = registryPath;
        this.today = today;
        File file = new File(registryPath);
        if (file.exists() && file.canRead()) {
            loadRegistry(file);
            sortRowsByKey();
        }
        for (int i = 0; i < rowCount; i++) {
            int num = idNumber(restaurantIds[i]);
            if (num >= nextIdNumber) {
                nextIdNumber = num + 1;
            }
        }
        if (prevCandidatesPath != null) {
            loadPreviousCandidates(prevCandidatesPath);
        }
    }

    /**
     * Assign IDs to this build's survivors - ORDER-INDEPENDENT (the survivors
     * are sorted by osmKey first, so input order cannot change any ID).
     * Precondition: survivors are the deduped candidates of THIS build.
     * Postcondition: returns IDs parallel to the input order; registry rows not
     * seen are MISSING_IN_SOURCE; merged losers become alias rows.
     */
    public String[] assignIds(Deduplicator.DedupedCandidate[] survivors) {
        // Sort a copy by osmKey: assignment order is the key order, never the
        // caller's array order (IDs must not depend on array position).
        Deduplicator.DedupedCandidate[] sorted = new Deduplicator.DedupedCandidate[survivors.length];
        System.arraycopy(survivors, 0, sorted, 0, survivors.length);
        sortByKey(sorted);

        // First demote every previously-ACTIVE row to MISSING_IN_SOURCE (rows
        // found this build are re-activated below). Doing this BEFORE the loop
        // means re-identification (running inside the loop) can see the rows
        // that went missing - and a same-day rebuild still detects removals.
        // Alias rows (aliasOf set) are exempt: their winner absorbs them, so
        // they will never appear as survivors again by design.
        for (int i = 0; i < rowCount; i++) {
            if ("ACTIVE".equals(statuses[i]) && aliasOf[i].isEmpty()) {
                statuses[i] = "MISSING_IN_SOURCE";
            }
        }

        String[] idsForSorted = new String[sorted.length];
        for (int i = 0; i < sorted.length; i++) {
            Deduplicator.DedupedCandidate dc = sorted[i];
            String key = dc.candidate.osmKey();
            int found = binarySearch(key);
            if (found >= 0) {
                // Known element: reuse the ID, refresh lastSeen, re-activate.
                idsForSorted[i] = restaurantIds[found];
                statuses[found] = "ACTIVE";
                lastSeen[found] = today;
                reusedIds++;
            } else {
                // Re-identification: same normalized name within 30 m of a
                // registry row that is now MISSING_IN_SOURCE.
                int re = findReidentification(dc.candidate);
                if (re >= 0) {
                    idsForSorted[i] = restaurantIds[re];
                    statuses[re] = "ACTIVE";
                    lastSeen[re] = today;
                    reidentifiedIds++;
                    reusedIds++;
                    // The new osmKey becomes an alias row pointing at the old ID.
                    addAliasRow(key, idsForSorted[i]);
                } else {
                    // Brand new outlet: next never-used ID.
                    String id = formatId(nextIdNumber);
                    nextIdNumber++;
                    appendRow(key, id, "ACTIVE", today, today, "");
                    idsForSorted[i] = id;
                    newIds++;
                }
            }
            // Aliases gained this build point at this survivor's ID.
            for (int a = 0; a < dc.aliasCount; a++) {
                addAliasRow(dc.aliases[a], idsForSorted[i]);
            }
        }

        // Rows still MISSING_IN_SOURCE after the loop were not seen this build
        // (kept forever, hidden from search; RETIRED stays human-only).
        missingInSource = 0;
        for (int i = 0; i < rowCount; i++) {
            if ("MISSING_IN_SOURCE".equals(statuses[i])) {
                missingInSource++;
            }
        }

        // Map IDs back to the ORIGINAL input order.
        String[] result = new String[survivors.length];
        for (int i = 0; i < survivors.length; i++) {
            for (int s = 0; s < sorted.length; s++) {
                if (sorted[s].candidate.osmKey().equals(survivors[i].candidate.osmKey())) {
                    result[i] = idsForSorted[s];
                    break;
                }
            }
        }
        return result;
    }

    /**
     * Write the registry file (sorted by osmKey), preserving .bak.
     * Precondition: assignIds ran.
     * Postcondition: registryPath holds every row incl. new aliases.
     * @throws DatasetException when writing fails.
     */
    public void save() {
        sortRowsByKey();
        File out = new File(registryPath);
        File bak = new File(registryPath + ".bak");
        if (out.exists()) {
            bak.delete();
            out.renameTo(bak);
        }
        try (PrintWriter w = new PrintWriter(out, "UTF-8")) {
            w.println("#schema=registry.v1|source=Member 2 Phase 3b");
            w.println("osmKey|restaurantId|status|firstSeen|lastSeen|aliasOf");
            for (int i = 0; i < rowCount; i++) {
                w.println(osmKeys[i] + "|" + restaurantIds[i] + "|" + statuses[i]
                        + "|" + firstSeen[i] + "|" + lastSeen[i] + "|" + aliasOf[i]);
            }
            if (w.checkError()) {
                throw new IOException("PrintWriter reported an error");
            }
        } catch (IOException e) {
            throw new DatasetException("Cannot write " + registryPath, e);
        }
    }

    /**
     * Binary search by osmKey over the sorted registry rows.
     * Precondition: rows are sorted by osmKey.
     * Postcondition: index of the row, or -1 when absent.
     */
    private int binarySearch(String key) {
        int low = 0;
        int high = rowCount - 1;
        while (low <= high) {
            int mid = low + (high - low) / 2;
            int cmp = osmKeys[mid].compareTo(key);
            if (cmp == 0) {
                return mid;
            }
            if (cmp < 0) {
                low = mid + 1;
            } else {
                high = mid - 1;
            }
        }
        return -1;
    }

    /**
     * Re-identification (plan Section 12 #2): a registry row that went missing,
     * with the same normalized name within 30 m of the new element.
     * Precondition: candidate not found by key; the previous build's
     * candidates_identified.txt was loaded (else rows have no coords and no
     * row can match).
     * Postcondition: returns the registry row to reuse, or -1.
     */
    private int findReidentification(OsmCandidate c) {
        String norm = TextNormalizer.normalize(c.getName());
        if (norm.isEmpty()) {
            return -1;
        }
        for (int i = 0; i < rowCount; i++) {
            if (!"MISSING_IN_SOURCE".equals(statuses[i])) {
                continue; // only missing rows can be re-identified
            }
            if (!prevHasCoords[i]) {
                continue; // no previous position to compare with
            }
            if (!norm.equals(prevNameByRow[i])) {
                continue; // name must match exactly after normalisation
            }
            double metres = GeographyUtils.haversineKm(c.getLat(), c.getLon(),
                    prevLatByRow[i], prevLonByRow[i]) * 1000.0;
            if (metres <= REIDENTIFY_RADIUS_M) {
                return i;
            }
        }
        return -1;
    }

    // ---------- row management ----------

    /**
     * Append a new row, inserting at the sorted position.
     * Precondition: key is not present (checked by the caller).
     * Postcondition: rowCount increases; rows stay sorted by osmKey.
     */
    private void appendRow(String key, String id, String status, String first, String last, String alias) {
        if (rowCount == osmKeys.length) {
            grow();
        }
        int pos = 0;
        while (pos < rowCount && osmKeys[pos].compareTo(key) < 0) {
            pos++;
        }
        // Shift right (explicit loop, WIX1002 arrays topic).
        for (int i = rowCount; i > pos; i--) {
            osmKeys[i] = osmKeys[i - 1];
            restaurantIds[i] = restaurantIds[i - 1];
            statuses[i] = statuses[i - 1];
            firstSeen[i] = firstSeen[i - 1];
            lastSeen[i] = lastSeen[i - 1];
            aliasOf[i] = aliasOf[i - 1];
        }
        osmKeys[pos] = key;
        restaurantIds[pos] = id;
        statuses[pos] = status;
        firstSeen[pos] = first;
        lastSeen[pos] = last;
        aliasOf[pos] = alias;
        rowCount++;
    }

    /**
     * Add (or update) an alias row: the loser's osmKey points at the winner's ID.
     * Precondition: winnerId exists in the registry.
     * Postcondition: the key maps to winnerId with aliasOf set and ACTIVE (the
     * winner was seen this build, so its alias is live too).
     */
    private void addAliasRow(String key, String winnerId) {
        int found = binarySearch(key);
        if (found >= 0) {
            restaurantIds[found] = winnerId;
            aliasOf[found] = winnerId;
            lastSeen[found] = today;
            statuses[found] = "ACTIVE";
            return;
        }
        appendRow(key, winnerId, "ACTIVE", today, today, winnerId);
    }

    /** Grow all parallel arrays by doubling (System.arraycopy, rule 2). */
    private void grow() {
        int newLen = osmKeys.length * 2;
        osmKeys = growString(osmKeys, newLen);
        restaurantIds = growString(restaurantIds, newLen);
        statuses = growString(statuses, newLen);
        firstSeen = growString(firstSeen, newLen);
        lastSeen = growString(lastSeen, newLen);
        aliasOf = growString(aliasOf, newLen);
    }

    private static String[] growString(String[] old, int newLen) {
        String[] bigger = new String[newLen];
        System.arraycopy(old, 0, bigger, 0, old.length);
        return bigger;
    }

    /** Insertion sort of rows by osmKey (registry is small; explicit loops). */
    private void sortRowsByKey() {
        for (int i = 1; i < rowCount; i++) {
            String key = osmKeys[i];
            String id = restaurantIds[i];
            String st = statuses[i];
            String fs = firstSeen[i];
            String ls = lastSeen[i];
            String al = aliasOf[i];
            int j = i - 1;
            while (j >= 0 && osmKeys[j].compareTo(key) > 0) {
                osmKeys[j + 1] = osmKeys[j];
                restaurantIds[j + 1] = restaurantIds[j];
                statuses[j + 1] = statuses[j];
                firstSeen[j + 1] = firstSeen[j];
                lastSeen[j + 1] = lastSeen[j];
                aliasOf[j + 1] = aliasOf[j];
                j--;
            }
            osmKeys[j + 1] = key;
            restaurantIds[j + 1] = id;
            statuses[j + 1] = st;
            firstSeen[j + 1] = fs;
            lastSeen[j + 1] = ls;
            aliasOf[j + 1] = al;
        }
    }

    /** Sort survivors by osmKey (insertion sort; stable, small arrays). */
    private static void sortByKey(Deduplicator.DedupedCandidate[] items) {
        for (int i = 1; i < items.length; i++) {
            Deduplicator.DedupedCandidate cur = items[i];
            int j = i - 1;
            while (j >= 0 && items[j].candidate.osmKey().compareTo(cur.candidate.osmKey()) > 0) {
                items[j + 1] = items[j];
                j--;
            }
            items[j + 1] = cur;
        }
    }

    /** "R00042" -> 42; -1 for malformed. */
    private static int idNumber(String id) {
        if (id == null || id.length() < 2 || id.charAt(0) != 'R') {
            return -1;
        }
        try {
            return Integer.parseInt(id.substring(1));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** 42 -> "R00042" (5 digits; plan decision D9). */
    private static String formatId(int number) {
        return String.format("R%05d", number);
    }

    /** Load registry rows (skipping schema/header/corrupt lines). */
    private void loadRegistry(File file) {
        try (BufferedReader r = new BufferedReader(new FileReader(file, java.nio.charset.StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#") || line.startsWith("osmKey")) {
                    continue;
                }
                String[] f = line.split("\\|", -1);
                if (f.length < 6) {
                    continue; // corrupt row: skip, never crash
                }
                if (rowCount == osmKeys.length) {
                    grow();
                }
                osmKeys[rowCount] = f[0].trim();
                restaurantIds[rowCount] = f[1].trim();
                statuses[rowCount] = f[2].trim();
                firstSeen[rowCount] = f[3].trim();
                lastSeen[rowCount] = f[4].trim();
                aliasOf[rowCount] = f[5].trim();
                rowCount++;
            }
        } catch (IOException e) {
            throw new DatasetException("Cannot read " + registryPath, e);
        }
    }

    /**
     * Load the previous build's candidates_identified.txt as a side table so
     * re-identification can compare names and coordinates. Format:
     * restaurantId|osmKey|name|lat|lon|... (Phase 3b layout: restaurantId first,
     * osmKey second, name third, lat/lon fourth/fifth).
     * Precondition: file may be missing (first build) or follow the layout.
     * Postcondition: prevNameByRow/prevLatByRow/prevLonByRow/prevHasCoords are
     * filled for matching registry rows.
     */
    private void loadPreviousCandidates(String path) {
        File file = new File(path);
        if (!file.exists() || !file.canRead()) {
            return;
        }
        try (BufferedReader r = new BufferedReader(new FileReader(file, java.nio.charset.StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#") || line.startsWith("restaurantId")) {
                    continue;
                }
                String[] f = line.split("\\|", -1);
                if (f.length < 5) {
                    continue;
                }
                String key = f[1];
                int row = binarySearch(key);
                if (row < 0) {
                    continue;
                }
                prevNameByRow[row] = TextNormalizer.normalize(f[2]);
                try {
                    prevLatByRow[row] = Double.parseDouble(f[3]);
                    prevLonByRow[row] = Double.parseDouble(f[4]);
                    prevHasCoords[row] = true;
                } catch (NumberFormatException e) {
                    prevHasCoords[row] = false;
                }
            }
        } catch (IOException e) {
            // Previous candidates unreadable: re-identification disabled for this
            // build (new IDs assigned); reported via zero reidentifiedIds.
        }
    }

    // Counters for the quality report.
    public int getNewIds() { return newIds; }
    public int getReusedIds() { return reusedIds; }
    public int getReidentifiedIds() { return reidentifiedIds; }
    public int getMissingInSource() { return missingInSource; }
    public int getRowCount() { return rowCount; }
}
