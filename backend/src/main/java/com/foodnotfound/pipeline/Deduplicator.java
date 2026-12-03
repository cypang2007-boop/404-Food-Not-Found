package com.foodnotfound.pipeline;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;

import com.foodnotfound.exception.DatasetException;
import com.foodnotfound.util.GeographyUtils;
import com.foodnotfound.util.RestaurantSorter;
import com.foodnotfound.util.TextNormalizer;

/**
 * Phase 3b deduplication (plan Section 11), arrays only (master rule 2):
 *
 * Stage A - exact OSM duplicates: sort by osmKey, drop adjacent equal keys
 * (protects against split/merged raw files; expected 0 here).
 *
 * Stage B - different elements, same physical outlet (sweep line):
 * sort by latitude, then for each i scan j while lat[j]-lat[i] <= 0.00030
 * (about 33 m); for pairs within candidateM (haversine):
 *   AUTO_MERGE        normalized names equal AND distance <= autoMergeM AND
 *                     neither is a food_court. Keep the record with more filled
 *                     fields; prefer a NODE's coordinates; the loser's osmKey
 *                     becomes an alias of the winner.
 *   DUPLICATE_CANDIDATE similarity >= threshold OR one normalized name
 *                     contains the other (and distance <= candidateM): keep
 *                     BOTH, flag the pair for human review.
 *   Same brand (> 25 m apart) -> separate branches, never merged.
 *   A food_court and stalls inside/near it -> never merged.
 *
 * Human decisions (data/duplicate_decisions.txt) are applied on rebuild:
 * MERGE joins a flagged pair, KEEP_BOTH leaves both.
 * Thresholds come from data/dedup_settings.txt - never hardcoded.
 */
public class Deduplicator {

    /** One surviving outlet after dedup: candidate + alias osmKeys. */
    public static class DedupedCandidate {
        public final OsmCandidate candidate;
        /** osmKeys merged into this record (never includes the winner's own). */
        public final String[] aliases;
        public final int aliasCount;

        public DedupedCandidate(OsmCandidate candidate, String[] aliases, int aliasCount) {
            this.candidate = candidate;
            this.aliases = aliases;
            this.aliasCount = aliasCount;
        }

        /** Alias list formatted for the TXT files: ";-separated osmKeys. */
        public String aliasesJoined() {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < aliasCount; i++) {
                if (i > 0) {
                    sb.append(';');
                }
                sb.append(aliases[i]);
            }
            return sb.toString();
        }
    }

    /** One flagged pair for the review queue / decisions file. */
    public static class DuplicatePair {
        public final String keyA;
        public final String keyB;
        public final String nameA;
        public final String nameB;
        public final double metres;

        DuplicatePair(String keyA, String keyB, String nameA, String nameB, double metres) {
            this.keyA = keyA;
            this.keyB = keyB;
            this.nameA = nameA;
            this.nameB = nameB;
            this.metres = metres;
        }
    }

    // Counters for the quality report.
    private int exactOsmDuplicates = 0;
    private int autoMerged = 0;
    private int duplicateCandidatesFlagged = 0;
    private int branchPairsKept = 0;

    // Settings from data/dedup_settings.txt.
    private final double autoMergeM;
    private final double candidateM;
    private final double similarityThreshold;

    // Sweep-line latitude window in degrees (about 33 m at KL's latitude).
    private static final double LAT_WINDOW_DEG = 0.00030;

    // Human decisions: parallel arrays (osmKeyA, osmKeyB, merge?).
    private final String[] decisionA = new String[128];
    private final String[] decisionB = new String[128];
    private final boolean[] decisionMerge = new boolean[128];
    private int decisionCount = 0;

    public Deduplicator(String settingsPath, String decisionsPath) {
        this.autoMergeM = readSetting(settingsPath, "autoMergeM");
        this.candidateM = readSetting(settingsPath, "candidateM");
        this.similarityThreshold = readSetting(settingsPath, "similarity");
        // Decisions file may be absent (null) or not yet written: no overrides.
        if (decisionsPath != null) {
            loadDecisions(decisionsPath);
        }
    }

    /**
     * Run both stages. Returns the survivors plus counters accessible via
     * getters; flagged pairs land in getPairs().
     * Precondition: candidates[0..count-1] from Phase 3a (accepted set).
     * Postcondition: survivors + pairs are consistent; autoMerged is the number
     * of dropped records; each dropped record's key is an alias of its winner.
     */
    public DedupedCandidate[] dedup(OsmCandidate[] candidates, int count,
                                    DuplicatePair[] pairsOut, int[] pairsCountOut) {
        // ---- Stage A: exact osmKey duplicates ----
        OsmCandidate[] sorted = copyOf(candidates, count);
        RestaurantSorter.mergeSort(sorted, count, RestaurantSorter.SORT_OSM_KEY);
        OsmCandidate[] stageAOut = new OsmCandidate[count];
        int stageACount = 0;
        for (int i = 0; i < count; i++) {
            if (i > 0 && sorted[i].osmKey().equals(sorted[i - 1].osmKey())) {
                exactOsmDuplicates++;
                continue; // same OSM element twice: keep one
            }
            stageAOut[stageACount++] = sorted[i];
        }

        // ---- Stage B: sweep line by latitude ----
        OsmCandidate[] byLat = copyOf(stageAOut, stageACount);
        RestaurantSorter.mergeSort(byLat, stageACount, RestaurantSorter.SORT_LATITUDE);

        // Merged-away flags: loser[i] = true means byLat[i] disappeared into a winner.
        boolean[] removed = new boolean[stageACount];
        // Alias tracking: winner index -> collected alias keys.
        String[][] aliasesOf = new String[stageACount][];
        int[] aliasCounts = new int[stageACount];
        // Pair flags so the same pair is not reported twice (i<j and j<i).
        boolean[][] paired = new boolean[stageACount][stageACount];

        for (int i = 0; i < stageACount; i++) {
            if (removed[i]) {
                continue;
            }
            int j = i + 1;
            while (j < stageACount && byLat[j].getLat() - byLat[i].getLat() <= LAT_WINDOW_DEG) {
                if (!removed[j] && !removed[i] && !paired[i][j]) {
                    paired[i][j] = true;
                    handlePair(byLat, i, j, removed, aliasesOf, aliasCounts, pairsOut, pairsCountOut);
                }
                j++;
            }
        }

        // Collect survivors with their aliases.
        DedupedCandidate[] survivors = new DedupedCandidate[stageACount];
        int survivorCount = 0;
        for (int i = 0; i < stageACount; i++) {
            if (!removed[i]) {
                String[] al = aliasesOf[i] == null ? new String[0] : aliasesOf[i];
                survivors[survivorCount++] = new DedupedCandidate(byLat[i], al, aliasCounts[i]);
            }
        }
        DedupedCandidate[] result = new DedupedCandidate[survivorCount];
        System.arraycopy(survivors, 0, result, 0, survivorCount);
        // Restore latitude order = sorted by lat; the caller re-sorts by osmKey
        // or keeps as-is (identification is order-independent either way).
        return result;
    }

    /**
     * Decide the fate of one nearby pair (i < j by latitude order).
     * Precondition: both alive, distance computed by haversine.
     * Postcondition: either j is merged into i, or the pair is flagged, or
     * nothing happens (separate branches / food court rule).
     */
    private void handlePair(OsmCandidate[] list, int i, int j, boolean[] removed,
                            String[][] aliasesOf, int[] aliasCounts,
                            DuplicatePair[] pairsOut, int[] pairsCountOut) {
        OsmCandidate a = list[i];
        OsmCandidate b = list[j];
        double metres = GeographyUtils.haversineKm(a.getLat(), a.getLon(), b.getLat(), b.getLon()) * 1000.0;

        // Food-court rule: never merge a food_court with anything (plan 11.2 #4).
        if (isFoodCourt(a) || isFoodCourt(b)) {
            return;
        }
        // Distance gate for candidate inspection.
        if (metres > candidateM) {
            return;
        }
        // Same-brand rule: two branches of one brand are separate outlets.
        String brandA = a.getBrand().trim();
        String brandB = b.getBrand().trim();
        if (!brandA.isEmpty() && brandA.equalsIgnoreCase(brandB) && metres > autoMergeM) {
            branchPairsKept++;
            return;
        }

        // Human decision first: MERGE/KEEP_BOTH overrides everything below.
        Boolean decision = findDecision(a.osmKey(), b.osmKey());
        if (decision != null) {
            if (decision) {
                mergeInto(list, i, j, removed, aliasesOf, aliasCounts);
                autoMerged++;
            }
            // KEEP_BOTH: do nothing (both remain searchable).
            return;
        }

        String normA = TextNormalizer.normalize(a.getName());
        String normB = TextNormalizer.normalize(b.getName());

        // AUTO_MERGE: identical normalised names, within autoMergeM, no brand
        // conflict, neither is a food_court.
        if (normA.equals(normB) && !normA.isEmpty() && metres <= autoMergeM) {
            mergeInto(list, i, j, removed, aliasesOf, aliasCounts);
            autoMerged++;
            return;
        }

        // DUPLICATE_CANDIDATE: high similarity or containment, within candidateM.
        boolean similar = TextNormalizer.similarity(normA, normB) >= similarityThreshold;
        boolean contains = !normA.isEmpty() && !normB.isEmpty()
                && (normA.contains(normB) || normB.contains(normA));
        if ((similar || contains) && metres <= candidateM) {
            addPair(new DuplicatePair(a.osmKey(), b.osmKey(), a.getName(), b.getName(), metres),
                    pairsOut, pairsCountOut);
            duplicateCandidatesFlagged++;
        }
        // Otherwise: two genuinely different outlets near each other - fine.
    }

    /**
     * Merge j into i: keep the record with more filled fields (ties: prefer the
     * NODE's coordinates), record j's key as i's alias.
     * Precondition: i and j both alive.
     * Postcondition: removed[j] = true; j's key appears in i's alias list.
     */
    private void mergeInto(OsmCandidate[] list, int i, int j, boolean[] removed,
                           String[][] aliasesOf, int[] aliasCounts) {
        OsmCandidate winner;
        OsmCandidate loser;
        if (filledFieldCount(list[i]) >= filledFieldCount(list[j])) {
            winner = list[i];
            loser = list[j];
        } else {
            winner = list[j];
            loser = list[i];
        }
        // Prefer a NODE's coordinates even when the way has more fields: a node
        // is an exact survey point, a way centre is an approximation.
        if (!OsmCandidate.COORD_BASIS_NODE.equals(winner.getCoordBasis())
                && OsmCandidate.COORD_BASIS_NODE.equals(loser.getCoordBasis())) {
            OsmCandidate tmp = winner;
            winner = loser;
            loser = tmp;
        }
        int winnerIdx = winner == list[i] ? i : j;
        // Keep the winner at its slot; if the winner was j, move it into i's
        // slot so the array stays consistent.
        if (winnerIdx == j) {
            list[i] = list[j];
        }
        removed[j] = true;
        // Record the alias (loser's key -> winner).
        if (aliasesOf[i] == null) {
            aliasesOf[i] = new String[4];
        }
        if (aliasCounts[i] == aliasesOf[i].length) {
            String[] bigger = new String[aliasesOf[i].length * 2];
            System.arraycopy(aliasesOf[i], 0, bigger, 0, aliasesOf[i].length);
            aliasesOf[i] = bigger;
        }
        aliasesOf[i][aliasCounts[i]++] = loser.osmKey();
    }

    /** Count filled (non-empty) fields, used to pick the richer record. */
    private static int filledFieldCount(OsmCandidate c) {
        int n = 0;
        if (!c.getName().isEmpty()) n++;
        if (!c.getAltNames().isEmpty()) n++;
        if (!c.getBrand().isEmpty()) n++;
        if (!c.getAmenity().isEmpty()) n++;
        if (!c.getShop().isEmpty()) n++;
        if (!c.getCuisineRaw().isEmpty()) n++;
        if (!c.getDietHalal().isEmpty()) n++;
        if (!c.getDietVegetarian().isEmpty()) n++;
        if (!c.getAddress().isEmpty()) n++;
        if (!c.getOpeningHoursRaw().isEmpty()) n++;
        if (!c.getWebsite().isEmpty()) n++;
        if (!c.getCheckDate().isEmpty()) n++;
        return n;
    }

    /** amenity=food_court (the whole court; stalls inside stay separate). */
    private static boolean isFoodCourt(OsmCandidate c) {
        return "food_court".equals(c.getAmenity());
    }

    /** Add a pair to the output array, growing it if needed. */
    private void addPair(DuplicatePair pair, DuplicatePair[] pairsOut, int[] pairsCountOut) {
        int n = pairsCountOut[0];
        if (n < pairsOut.length) {
            pairsOut[n] = pair;
            pairsCountOut[0] = n + 1;
        }
        // The caller sizes the array to the record count; overflow is ignored
        // only when the caller deliberately passed a small view.
    }

    /** MERGE decision -> true, KEEP_BOTH -> false, none -> null. */
    private Boolean findDecision(String keyA, String keyB) {
        for (int d = 0; d < decisionCount; d++) {
            if ((decisionA[d].equals(keyA) && decisionB[d].equals(keyB))
                    || (decisionA[d].equals(keyB) && decisionB[d].equals(keyA))) {
                return decisionMerge[d];
            }
        }
        return null;
    }

    /**
     * Load human duplicate decisions
     * (osmKeyA|osmKeyB|MERGE or KEEP_BOTH|evidence|checkedAt|checkedBy).
     * Precondition: file may be missing (no decisions yet).
     * Postcondition: decision arrays hold every valid row.
     */
    private void loadDecisions(String path) {
        File file = new File(path);
        if (!file.exists() || !file.canRead()) {
            return;
        }
        try (BufferedReader r = new BufferedReader(new FileReader(file, java.nio.charset.StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#") || line.startsWith("osmKeyA")) {
                    continue; // comment or header
                }
                String[] f = line.split("\\|", -1);
                if (f.length >= 3 && decisionCount < decisionA.length) {
                    decisionA[decisionCount] = f[0].trim();
                    decisionB[decisionCount] = f[1].trim();
                    decisionMerge[decisionCount] = "MERGE".equals(f[2].trim());
                    decisionCount++;
                }
            }
        } catch (IOException e) {
            // Unreadable decisions file: proceed without overrides.
        }
    }

    /**
     * Read one numeric setting from a key=value file.
     * Precondition: settingsPath exists with the key present and numeric.
     * Postcondition: returns the value.
     * @throws DatasetException when the file or key is missing.
     */
    private static double readSetting(String settingsPath, String key) {
        File file = new File(settingsPath);
        if (!file.exists() || !file.canRead()) {
            throw new DatasetException("Dedup settings file missing: " + settingsPath);
        }
        try (BufferedReader r = new BufferedReader(new FileReader(file, java.nio.charset.StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.startsWith("#") || !line.contains("=")) {
                    continue;
                }
                String[] f = line.split("=", 2);
                if (key.equals(f[0].trim())) {
                    return Double.parseDouble(f[1].trim());
                }
            }
        } catch (IOException e) {
            throw new DatasetException("Cannot read " + settingsPath, e);
        }
        throw new DatasetException("Setting " + key + " missing from " + settingsPath);
    }

    /** Copy the first count entries into an exact-size array. */
    private static OsmCandidate[] copyOf(OsmCandidate[] src, int count) {
        OsmCandidate[] out = new OsmCandidate[count];
        System.arraycopy(src, 0, out, 0, count);
        return out;
    }

    public int getExactOsmDuplicates() { return exactOsmDuplicates; }
    public int getAutoMerged() { return autoMerged; }
    public int getDuplicateCandidatesFlagged() { return duplicateCandidatesFlagged; }
    public int getBranchPairsKept() { return branchPairsKept; }
}
