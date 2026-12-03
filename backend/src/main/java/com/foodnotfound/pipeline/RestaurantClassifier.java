package com.foodnotfound.pipeline;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;

import com.foodnotfound.exception.DatasetException;
import com.foodnotfound.util.TextNormalizer;
import com.foodnotfound.util.TxtCodec;

/**
 * Phase 3c evidence-aware classifier (plan Section 14.3, rules 1-12, A17).
 * Produces, for one outlet: categoryIds + per-value evidence, cuisines +
 * evidence, dishTypes, mealTypes, nameHints, factual tags, price band IDs -
 * all as plain arrays (master rule 2).
 *
 * Evidence constants (strongest first, plan A17 g):
 *   VERIFIED           - independent source with date (none in Phase 3c: no
 *                        menus.txt rows yet; a human correction file would set it)
 *   OSM_TAG_SUPPORTED  - a decoded OSM tag mapped through cuisine_mapping.txt
 *   NAME_INFERRED      - controlled whole-word name keyword ("likely, not verified")
 *   UNKNOWN            - no evidence for that dimension (a valid state)
 *
 * Golden rules: name keywords only FILL dimensions without stronger evidence,
 * never override a tag, and never infer halal/price/taste/allergens.
 */
public class RestaurantClassifier {

    // Evidence levels (ordered strongest -> weakest for primaryCategoryId).
    public static final String EVIDENCE_VERIFIED = "VERIFIED";
    public static final String EVIDENCE_OSM_TAG_SUPPORTED = "OSM_TAG_SUPPORTED";
    public static final String EVIDENCE_NAME_INFERRED = "NAME_INFERRED";
    public static final String EVIDENCE_UNKNOWN = "UNKNOWN";

    // Factual tags (plan 14.3 #9): only ever from OSM tags, never from names.
    public static final String TAG_HALAL_OSM = "HALAL_TAGGED_OSM";
    public static final String TAG_VEGETARIAN_OSM = "VEGETARIAN_OPTIONS_OSM";

    // Establishment types (plan Section 8).
    public static final String EST_RESTAURANT = "RESTAURANT";
    public static final String EST_QUICK_SERVICE = "QUICK_SERVICE";
    public static final String EST_CAFE = "CAFE";
    public static final String EST_FOOD_COURT = "FOOD_COURT";
    public static final String EST_ICE_CREAM = "ICE_CREAM";
    public static final String EST_BAKERY = "BAKERY";
    public static final String EST_OTHER = "OTHER";

    // Price bands (plan Section 15.1). Unknown price -> PX, never invented.
    public static final String PRICE_BAND_UNKNOWN = "PX";

    /**
     * One classification result. Arrays are exact-length; evidence arrays are
     * aligned index-by-index with their value arrays.
     */
    public static class Classification {
        public final String[] categoryIds;        // e.g. {"C02","C03","S_BAKERY"}
        public final String[] categoryEvidence;   // aligned with categoryIds
        public final String[] cuisines;           // display labels, e.g. "Japanese"
        public final String[] cuisineEvidence;    // aligned with cuisines
        public final String[] dishTypes;          // e.g. "SUSHI", "BURGER"
        public final String[] mealTypes;          // MAIN, LIGHT, DESSERT, DRINK
        public final String[] nameHints;          // "ruleId:keyword" strings
        public final String[] factualTags;        // HALAL_TAGGED_OSM etc.
        public final String establishmentType;
        public final String primaryCategoryId;    // "" when no category
        public final String primaryCategoryEvidence;
        public final String[] priceBandIds;       // ["PX"] until menus.txt rows exist

        public Classification(String[] categoryIds, String[] categoryEvidence,
                       String[] cuisines, String[] cuisineEvidence,
                       String[] dishTypes, String[] mealTypes, String[] nameHints,
                       String[] factualTags, String establishmentType,
                       String primaryCategoryId, String primaryCategoryEvidence,
                       String[] priceBandIds) {
            this.categoryIds = categoryIds;
            this.categoryEvidence = categoryEvidence;
            this.cuisines = cuisines;
            this.cuisineEvidence = cuisineEvidence;
            this.dishTypes = dishTypes;
            this.mealTypes = mealTypes;
            this.nameHints = nameHints;
            this.factualTags = factualTags;
            this.establishmentType = establishmentType;
            this.primaryCategoryId = primaryCategoryId;
            this.primaryCategoryEvidence = primaryCategoryEvidence;
            this.priceBandIds = priceBandIds;
        }
    }

    // Controlled mappings loaded from the v2 files (parallel arrays).
    private final String[] mapRawTag = new String[128];
    private final String[] mapLabel = new String[128];
    private final String[][] mapCategoryIds = new String[128][];
    private final String[][] mapMealTypes = new String[128][];
    private final String[][] mapDishTypes = new String[128][];
    private final String[] mapRuleId = new String[128];
    private final boolean[] mapSpecific = new boolean[128]; // v3: SPECIFIC vs GENERIC
    private int mapCount = 0;

    // Name keyword rules (parallel arrays).
    private final String[] kwRuleId = new String[64];
    private final String[] kwKeyword = new String[64];
    private final String[] kwLabel = new String[64];
    private final String[][] kwCategoryIds = new String[64][];
    private final String[][] kwMealTypes = new String[64][];
    private final String[][] kwDishTypes = new String[64][];
    private final boolean[] kwApply = new boolean[64]; // true=APPLY, false=REPORT_ONLY
    private int kwCount = 0;

    // Track which ruleIds actually applied (per classify call, reset each time)
    // and which conflicts were seen (for the report).
    private final String[] appliedRuleIds = new String[64];
    private int appliedCount = 0;
    // Keyword conflicts: "ruleId vs ruleId on restaurantId" strings.
    private final String[] keywordConflicts = new String[128];
    private int keywordConflictCount = 0;

    // Unmapped-tag counters for the report (bounded, plain arrays).
    private final String[] unmappedTags = new String[64];
    private final int[] unmappedCounts = new int[64];
    private int unmappedCount = 0;

    /**
     * Load both controlled mappings.
     * Precondition: cuisinePath and keywordPath follow the v2/v1 formats
     * (first line #schema=, then header, then rows).
     * Postcondition: the mapping arrays are filled; missing files stop the
     * pipeline (classification without the controlled mapping would be guessing).
     * @throws DatasetException when either file is missing or unreadable.
     */
    public RestaurantClassifier(String cuisinePath, String keywordPath) {
        loadCuisineMapping(cuisinePath);
        loadKeywordMapping(keywordPath);
    }

    /**
     * Classify one outlet (plan 14.3 rules 1-12, in order).
     * Precondition: candidate from the identified file (fields unescaped by the
     * caller except cuisineRaw, which THIS method unescapes and splits).
     * Postcondition: returns a full Classification; a record is never thrown
     * away - everything unmapped simply stays UNKNOWN.
     */
    public Classification classify(OsmCandidate c) {
        // Working arrays (outlets map to at most a handful of values each;
        // capacity is generous and trimmed to exact length at the end).
        String[] categoryIds = new String[16];
        String[] categoryEvidence = new String[16];
        // Parallel to categoryIds: the mapping row index (-2 = amenity/shop rule,
        // -1 = name keyword, >=0 = cuisine_mapping row) so the primary-category
        // rule can prefer SPECIFIC over GENERIC (R2 spec 2.4).
        int[] categorySource = new int[16];
        int categoryCount = 0;
        String[] cuisines = new String[16];
        String[] cuisineEvidence = new String[16];
        int cuisineCount = 0;
        String[] dishTypes = new String[16];
        int dishCount = 0;
        String[] mealTypes = new String[16];
        int mealCount = 0;
        String[] hints = new String[16];
        int hintCount = 0;
        boolean[] hasDrinkEvidence = {false}; // DRINK for cafes needs coffee/tea tags

        // Rule 2 first (establishmentType), so later rules can see it.
        String amenity = c.getAmenity();
        String shop = c.getShop();
        String establishmentType;
        if ("fast_food".equals(amenity)) {
            establishmentType = EST_QUICK_SERVICE;
            // fast_food -> +C03 (rule 2). A burger TAG alone never gives C03.
            categoryIds[categoryCount] = "C03";
            categoryEvidence[categoryCount] = EVIDENCE_OSM_TAG_SUPPORTED;
            categorySource[categoryCount] = -2; // amenity rule: SPECIFIC in effect
            categoryCount++;
        } else if ("cafe".equals(amenity)) {
            establishmentType = EST_CAFE;
        } else if ("food_court".equals(amenity)) {
            establishmentType = EST_FOOD_COURT;
        } else if ("ice_cream".equals(amenity) || "ice_cream".equals(shop)) {
            establishmentType = EST_ICE_CREAM;
        } else if ("bakery".equals(shop) || "pastry".equals(shop)) {
            establishmentType = EST_BAKERY;
        } else if ("restaurant".equals(amenity) || "fast_food".equals(amenity)) {
            establishmentType = EST_RESTAURANT;
        } else {
            // Some outlets have only shop=cuisine-ish tags: OTHER.
            establishmentType = EST_OTHER;
        }

        // ---- Rule 1: decode TxtCodec FIRST, then split cuisine on ';'. ----
        String decoded = TxtCodec.unescape(c.getCuisineRaw());
        String[] rawTags = decoded.isEmpty() ? new String[0] : decoded.split(";");
        for (int t = 0; t < rawTags.length; t++) {
            String tag = rawTags[t].trim().toLowerCase();
            if (tag.isEmpty()) {
                continue;
            }
            int m = findMapping(tag);
            if (m < 0) {
                countUnmapped(tag);
                continue; // unmapped tag: kept in rawCuisine, counted, never guessed
            }
            // Cuisine label (rows without a label, e.g. dish-only rows like
            // "noodle" or "pasta", contribute no cuisine value).
            if (!mapLabel[m].isEmpty() && !hasValue(cuisines, cuisineCount, mapLabel[m])) {
                cuisines[cuisineCount] = mapLabel[m];
                cuisineEvidence[cuisineCount] = EVIDENCE_OSM_TAG_SUPPORTED;
                cuisineCount++;
            }
            // Categories from the mapping row (C02-only for burger: M26 has C02,
            // C03 comes only from amenity=fast_food above).
            for (int k = 0; k < mapCategoryIds[m].length; k++) {
                String catId = mapCategoryIds[m][k];
                if (!catId.isEmpty() && !hasValue(categoryIds, categoryCount, catId)) {
                    categoryIds[categoryCount] = catId;
                    categoryEvidence[categoryCount] = EVIDENCE_OSM_TAG_SUPPORTED;
                    categorySource[categoryCount] = m; // mapping row m's specificity
                    categoryCount++;
                }
            }
            for (int k = 0; k < mapMealTypes[m].length; k++) {
                String meal = mapMealTypes[m][k];
                if (!meal.isEmpty() && !hasValue(mealTypes, mealCount, meal)) {
                    mealTypes[mealCount++] = meal;
                }
            }
            for (int k = 0; k < mapDishTypes[m].length; k++) {
                String dish = mapDishTypes[m][k];
                if (!dish.isEmpty() && !hasValue(dishTypes, dishCount, dish)) {
                    dishTypes[dishCount++] = dish;
                }
            }
            // Rule 3 detail: a cafe gets DRINK only with coffee/tea evidence.
            if ("coffee".equals(mapLabel[m]) || "Bubble tea".equals(mapLabel[m])) {
                hasDrinkEvidence[0] = true;
            }
        }

        // Rule 6: generic chinese/indian -> C01 (browsing convention, label
        // unchanged). The mapping rows M05/M06 already carry C01, so nothing
        // extra to do here; a MORE SPECIFIC tag (sichuan M70 / north_indian M71
        // -> C05) also came through rule 1 above. When both present, both C01
        // and C05 appear; the primary-category priority (rule 10) picks C05
        // first (C05 before C01 in the priority list? No: priority is
        // C01, C05, C02... so C01 wins as primary). Conflicts are recorded by
        // the dry-run report, not silently resolved here.

        // Rule 3: amenity=cafe -> +C06 AND +S_CAFE; no meal assumptions.
        if ("cafe".equals(amenity)) {
            if (!hasValue(categoryIds, categoryCount, "C06")) {
                categoryIds[categoryCount] = "C06";
                categoryEvidence[categoryCount] = EVIDENCE_OSM_TAG_SUPPORTED;
                categorySource[categoryCount] = -2;
                categoryCount++;
            }
            if (!hasValue(categoryIds, categoryCount, "S_CAFE")) {
                categoryIds[categoryCount] = "S_CAFE";
                categoryEvidence[categoryCount] = EVIDENCE_OSM_TAG_SUPPORTED;
                categorySource[categoryCount] = -2;
                categoryCount++;
            }
        }
        // Rule 4: ice_cream amenity/shop -> +C06 (C04 only via mapping M54).
        if ("ice_cream".equals(amenity) || "ice_cream".equals(shop)) {
            if (!hasValue(categoryIds, categoryCount, "C06")) {
                categoryIds[categoryCount] = "C06";
                categoryEvidence[categoryCount] = EVIDENCE_OSM_TAG_SUPPORTED;
                categorySource[categoryCount] = -2;
                categoryCount++;
            }
        }
        // Rule 5: bakery/pastry shop -> +S_BAKERY (C04 only with dessert/cake
        // evidence from the mapping); food_court amenity -> +S_FOODCOURT.
        if (("bakery".equals(shop) || "pastry".equals(shop))
                && !hasValue(categoryIds, categoryCount, "S_BAKERY")) {
            categoryIds[categoryCount] = "S_BAKERY";
            categoryEvidence[categoryCount] = EVIDENCE_OSM_TAG_SUPPORTED;
            categorySource[categoryCount] = -2;
            categoryCount++;
        }
        if ("food_court".equals(amenity) && !hasValue(categoryIds, categoryCount, "S_FOODCOURT")) {
            categoryIds[categoryCount] = "S_FOODCOURT";
            categoryEvidence[categoryCount] = EVIDENCE_OSM_TAG_SUPPORTED;
            categorySource[categoryCount] = -2;
            categoryCount++;
        }
        // Rule 3 detail: cafe mealTypes gets DRINK only with coffee/tea evidence.
        if ("cafe".equals(amenity) && hasDrinkEvidence[0]
                && !hasValue(mealTypes, mealCount, "DRINK")) {
            mealTypes[mealCount++] = "DRINK";
        }

        // Rule 9: factual tags only from OSM tags (never from names).
        String[] factualTags = new String[2];
        int tagCount = 0;
        if ("yes".equals(c.getDietHalal())) {
            factualTags[tagCount++] = TAG_HALAL_OSM;
        }
        String veg = c.getDietVegetarian();
        if ("yes".equals(veg) || "only".equals(veg)) {
            factualTags[tagCount++] = TAG_VEGETARIAN_OSM;
        }

        // Rule 7 (R2 spec 2.2/2.3): name keywords - whole word/phrase match on
        // the CLASSIFICATION normalizer (keeps cafe/bakery/kopitiam words).
        // Context rules: skip when the dimension already has a TAG-supported
        // value; skip when two APPLY keywords match the same dimension with
        // different results (recorded as a conflict, never silently chosen).
        String normName = TextNormalizer.normalizeForClassification(c.getName());
        // Pass 1: find all matching APPLY rules and their target dimensions.
        int[] matched = new int[kwCount];
        int matchedCount = 0;
        for (int k = 0; k < kwCount; k++) {
            if (kwApply[k] && !normName.isEmpty() && containsWholeWord(normName, kwKeyword[k])) {
                matched[matchedCount++] = k;
            }
        }
        // Conflict detection: two APPLY keywords matching the same dimension
        // (both with cuisine labels, or both label-less format rules) with
        // DIFFERENT results - flagged, never silently chosen.
        for (int a = 0; a < matchedCount; a++) {
            for (int b = a + 1; b < matchedCount; b++) {
                int ka = matched[a];
                int kb = matched[b];
                boolean bothCuisine = !kwLabel[ka].isEmpty() && !kwLabel[kb].isEmpty();
                boolean bothFormat = kwLabel[ka].isEmpty() && kwLabel[kb].isEmpty();
                if ((bothCuisine || bothFormat) && !kwLabel[ka].equals(kwLabel[kb])
                        && keywordConflictCount < keywordConflicts.length) {
                    keywordConflicts[keywordConflictCount++] =
                            kwRuleId[ka] + " vs " + kwRuleId[kb] + " on " + c.osmKey();
                }
            }
        }
        // Pass 2: apply (a rule with a conflicting partner in the same dimension
        // is skipped entirely - flagged, not chosen).
        for (int mi = 0; mi < matchedCount; mi++) {
            int k = matched[mi];
            if (hasConflictingPartner(k, matched, matchedCount)) {
                continue;
            }
            // R2 2.2 bakery rule: S_BAKERY only, and never when the outlet is
            // already shop=bakery|pastry or has stronger establishment evidence.
            if ("bakery".equals(kwKeyword[k]) && EST_BAKERY.equals(establishmentType)) {
                continue;
            }
            // R2 2.2 context rule: when the outlet has a tag-supported cuisine
            // and this keyword would claim one, the tag owns the dimension and
            // the whole rule is skipped (its dish too) - e.g. "tomyam" name +
            // cuisine=malaysian stays Malaysian with no name hint at all.
            if (cuisineCount > 0 && !kwLabel[k].isEmpty()) {
                continue;
            }
            boolean appliedSomething = false;
            // Fill cuisine only when NO tag-supported cuisine exists.
            if (cuisineCount == 0 && !kwLabel[k].isEmpty()
                    && !hasValue(cuisines, cuisineCount, kwLabel[k])) {
                cuisines[cuisineCount] = kwLabel[k];
                cuisineEvidence[cuisineCount] = EVIDENCE_NAME_INFERRED;
                cuisineCount++;
                appliedSomething = true;
            }
            for (int x = 0; x < kwCategoryIds[k].length; x++) {
                String catId = kwCategoryIds[k][x];
                if (catId.isEmpty() || hasValue(categoryIds, categoryCount, catId)) {
                    continue;
                }
                // Kopitiam: C01 only, and never on an existing cafe/bakery outlet
                // (stronger establishment evidence wins).
                if ("kopitiam".equals(kwKeyword[k])
                        && (EST_CAFE.equals(establishmentType) || EST_BAKERY.equals(establishmentType))) {
                    continue;
                }
                categoryIds[categoryCount] = catId;
                categoryEvidence[categoryCount] = EVIDENCE_NAME_INFERRED;
                categorySource[categoryCount] = -1; // name keyword: SPECIFIC-like
                categoryCount++;
                appliedSomething = true;
            }
            for (int x = 0; x < kwMealTypes[k].length; x++) {
                String meal = kwMealTypes[k][x];
                if (!meal.isEmpty() && !hasValue(mealTypes, mealCount, meal)) {
                    mealTypes[mealCount++] = meal;
                    appliedSomething = true;
                }
            }
            for (int x = 0; x < kwDishTypes[k].length; x++) {
                String dish = kwDishTypes[k][x];
                if (!dish.isEmpty() && !hasValue(dishTypes, dishCount, dish)) {
                    dishTypes[dishCount++] = dish;
                    appliedSomething = true;
                }
            }
            // Record the hint ONLY when the rule actually filled something:
            // a skipped rule (e.g. a tag already owns the dimension) is not
            // a name-inferred value on this outlet.
            if (appliedSomething) {
                if (hintCount < hints.length) {
                    hints[hintCount++] = kwRuleId[k] + ":" + kwKeyword[k];
                }
                if (appliedCount < appliedRuleIds.length) {
                    appliedRuleIds[appliedCount++] = kwRuleId[k];
                }
            }
        }

        // Rule 10 (R2 spec 2.4): primaryCategoryId = (1) strongest evidence
        // level, (2) SPECIFIC beats GENERIC within that level, (3) then the
        // priority C01, C05, C02, C03, C04, C06, then secondary. All applicable
        // categories stay in categoryIds (membership is never narrowed).
        String primaryId = "";
        String primaryEvidence = "";
        int bestLevel = 0; // 3=VERIFIED, 2=OSM_TAG_SUPPORTED, 1=NAME_INFERRED
        int bestSpecificity = 0; // 2=SPECIFIC, 1=GENERIC, 0=unknown-source
        int bestPriority = Integer.MAX_VALUE;
        for (int i = 0; i < categoryCount; i++) {
            int level = evidenceLevel(categoryEvidence[i]);
            if (level == 0) {
                continue; // UNKNOWN cannot be a primary
            }
            int spec = sourceSpecificity(categorySource[i]);
            int priority = categoryPriority(categoryIds[i]);
            boolean better = level > bestLevel
                    || (level == bestLevel && spec > bestSpecificity)
                    || (level == bestLevel && spec == bestSpecificity && priority < bestPriority);
            if (better) {
                bestLevel = level;
                bestSpecificity = spec;
                bestPriority = priority;
                primaryId = categoryIds[i];
                primaryEvidence = categoryEvidence[i];
            }
        }

        // Price: with no menus.txt rows every outlet is PX / priceKnown=false.
        String[] priceBandIds = {PRICE_BAND_UNKNOWN};

        // Trim every array to exact length (no trailing nulls).
        return new Classification(
                trim(categoryIds, categoryCount), trim(categoryEvidence, categoryCount),
                trim(cuisines, cuisineCount), trim(cuisineEvidence, cuisineCount),
                trim(dishTypes, dishCount), trim(mealTypes, mealCount),
                trim(hints, hintCount), trim(factualTags, tagCount),
                establishmentType, primaryId, primaryEvidence, priceBandIds);
    }

    /** Count an unmapped raw cuisine tag (bounded, for the report). */
    private void countUnmapped(String tag) {
        for (int i = 0; i < unmappedCount; i++) {
            if (unmappedTags[i].equals(tag)) {
                unmappedCounts[i]++;
                return;
            }
        }
        if (unmappedCount < unmappedTags.length) {
            unmappedTags[unmappedCount] = tag;
            unmappedCounts[unmappedCount] = 1;
            unmappedCount++;
        }
    }

    /** The unmapped tags seen so far (for the dry-run report). */
    public String[] getUnmappedTags() {
        return trim(unmappedTags, unmappedCount);
    }

    public int getUnmappedCount(int index) {
        return unmappedCounts[index];
    }

    /** Keyword conflicts seen so far ("ruleA vs ruleB on osmKey"), for the report. */
    public String[] getKeywordConflicts() {
        return trim(keywordConflicts, keywordConflictCount);
    }

    /** Mapping rows rejected for a wrong field count (R2 fix, for the report). */
    public int getMalformedCuisineRows() { return malformedCuisineRows; }
    public int getMalformedKeywordRows() { return malformedKeywordRows; }

    /** Mapping ruleId -> specificity lookup for the report (R2 2.1). */
    public boolean isMappingSpecific(int index) {
        return mapSpecific[index];
    }

    /** Mapping ruleId by index (for the report's added-rows list). */
    public String getMappingRuleId(int index) {
        return mapRuleId[index];
    }

    // ---------- small array helpers (no Collections) ----------

    private static boolean hasValue(String[] arr, int count, String value) {
        for (int i = 0; i < count; i++) {
            if (arr[i].equals(value)) {
                return true;
            }
        }
        return false;
    }

    /** Insert-once helper: returns the array (capacity is fixed at 16 here). */
    private static String[] addUnique(String[] arr, int count, String value) {
        arr[count] = value;
        return arr;
    }

    private static String[] trim(String[] arr, int count) {
        String[] out = new String[count];
        System.arraycopy(arr, 0, out, 0, count);
        return out;
    }

    /** Evidence level as an int for comparisons (0 = UNKNOWN). */
    private static int evidenceLevel(String evidence) {
        if (EVIDENCE_VERIFIED.equals(evidence)) {
            return 3;
        }
        if (EVIDENCE_OSM_TAG_SUPPORTED.equals(evidence)) {
            return 2;
        }
        if (EVIDENCE_NAME_INFERRED.equals(evidence)) {
            return 1;
        }
        return 0;
    }

    /**
     * Specificity of a category's source (R2 spec 2.4): 2 = SPECIFIC mapping
     * value or amenity/shop rule or name keyword; 1 = GENERIC mapping value.
     * Precondition: source is a categorySource entry (-2, -1 or mapping index).
     * Postcondition: returns 2 or 1.
     */
    private int sourceSpecificity(int source) {
        if (source < 0) {
            return 2; // amenity/shop rule or name keyword: specific by nature
        }
        return mapSpecific[source] ? 2 : 1;
    }

    /**
     * True when rule k has a conflicting partner among the matched rules: the
     * same dimension (both carry a cuisine label, or both are label-less
     * format rules) with a DIFFERENT result.
     * Precondition: matched[0..matchedCount-1] are APPLY rule indexes that hit.
     * Postcondition: returns true only for conflicting pairs.
     */
    private boolean hasConflictingPartner(int k, int[] matched, int matchedCount) {
        String labelK = kwLabel[k];
        for (int i = 0; i < matchedCount; i++) {
            int other = matched[i];
            if (other == k) {
                continue;
            }
            boolean bothCuisine = !labelK.isEmpty() && !kwLabel[other].isEmpty();
            boolean bothFormat = labelK.isEmpty() && kwLabel[other].isEmpty();
            if ((bothCuisine || bothFormat) && !labelK.equals(kwLabel[other])) {
                return true;
            }
        }
        return false;
    }

    /** Primary-category priority (plan 14.3 #10): C01, C05, C02, C03, C04, C06, then secondary. */
    private static int categoryPriority(String categoryId) {
        switch (categoryId) {
            case "C01": return 1;
            case "C05": return 2;
            case "C02": return 3;
            case "C03": return 4;
            case "C04": return 5;
            case "C06": return 6;
            default: return 10; // secondary categories
        }
    }

    /** Whole-word/phrase match of keyword in a NORMALIZED name. */
    private static boolean containsWholeWord(String normName, String keyword) {
        String padded = " " + normName + " ";
        String needle = " " + TextNormalizer.normalize(keyword) + " ";
        return padded.contains(needle);
    }

    /** Find the mapping row for a raw tag (-1 when unmapped). */
    private int findMapping(String tag) {
        for (int i = 0; i < mapCount; i++) {
            if (mapRawTag[i].equals(tag)) {
                return i;
            }
        }
        return -1;
    }

    // ---------- file loading (BufferedReader + File checks, rule 13) ----------

    // Rows rejected because their field count differs from the header (R2 fix:
    // a shifted column silently poisons dishTypes/cuisines - reject and count).
    private int malformedCuisineRows = 0;
    private int malformedKeywordRows = 0;

    /**
     * Load cuisine_mapping.txt (schema v3: 7 columns incl. specificity).
     * Precondition: file exists with #schema and header lines.
     * Postcondition: mapping arrays filled; rows whose field count differs
     * from the header are rejected and counted (getMalformedCuisineRows()).
     * @throws DatasetException when the file is missing/unreadable.
     */
    private void loadCuisineMapping(String path) {
        File file = new File(path);
        if (!file.exists() || !file.canRead()) {
            throw new DatasetException("Cuisine mapping missing: " + path);
        }
        try (BufferedReader r = new BufferedReader(new FileReader(file, java.nio.charset.StandardCharsets.UTF_8))) {
            String line;
            int expectedFields = 7; // v3 header: rawTag|label|categories|meals|dishes|ruleId|specificity
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#") || line.startsWith("rawTag")) {
                    continue;
                }
                String[] f = line.split("\\|", -1);
                if (f.length != expectedFields) {
                    malformedCuisineRows++; // wrong field count: reject, never guess
                    continue;
                }
                if (mapCount >= mapRawTag.length) {
                    continue; // capacity guard
                }
                mapRawTag[mapCount] = f[0].trim();
                mapLabel[mapCount] = f[1].trim();
                mapCategoryIds[mapCount] = splitList(f[2]);
                mapMealTypes[mapCount] = splitList(f[3]);
                mapDishTypes[mapCount] = splitList(f[4]);
                mapRuleId[mapCount] = f[5].trim();
                // v3 column 7: SPECIFIC (default) or GENERIC.
                mapSpecific[mapCount] = !"GENERIC".equals(f[6].trim());
                mapCount++;
            }
        } catch (IOException e) {
            throw new DatasetException("Cannot read " + path, e);
        }
    }

    /**
     * Load name_keyword_mapping.txt (8 columns, action APPLY/REPORT_ONLY).
     * Precondition: file exists with #schema and header lines.
     * Postcondition: keyword arrays filled; rows whose field count differs
     * from the header are rejected and counted (getMalformedKeywordRows()).
     * @throws DatasetException when the file is missing/unreadable.
     */
    private void loadKeywordMapping(String path) {
        File file = new File(path);
        if (!file.exists() || !file.canRead()) {
            throw new DatasetException("Name keyword mapping missing: " + path);
        }
        try (BufferedReader r = new BufferedReader(new FileReader(file, java.nio.charset.StandardCharsets.UTF_8))) {
            String line;
            int expectedFields = 8; // ruleId|keyword|dimension|label|categories|meals|dishes|action
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#") || line.startsWith("ruleId")) {
                    continue;
                }
                String[] f = line.split("\\|", -1);
                if (f.length != expectedFields) {
                    malformedKeywordRows++; // wrong field count: reject, never guess
                    continue;
                }
                if (kwCount >= kwRuleId.length) {
                    continue; // capacity guard
                }
                kwRuleId[kwCount] = f[0].trim();
                kwKeyword[kwCount] = f[1].trim();
                kwLabel[kwCount] = f[3].trim();
                kwCategoryIds[kwCount] = splitList(f[4]);
                kwMealTypes[kwCount] = splitList(f[5]);
                kwDishTypes[kwCount] = splitList(f[6]);
                kwApply[kwCount] = "APPLY".equals(f[7].trim());
                kwCount++;
            }
        } catch (IOException e) {
            throw new DatasetException("Cannot read " + path, e);
        }
    }

    /** Split a ';'-separated list field into a trimmed array ("" -> empty). */
    private static String[] splitList(String field) {
        if (field == null || field.trim().isEmpty()) {
            return new String[0];
        }
        String[] parts = field.trim().split(";");
        int n = 0;
        for (int i = 0; i < parts.length; i++) {
            parts[i] = parts[i].trim();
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
}
