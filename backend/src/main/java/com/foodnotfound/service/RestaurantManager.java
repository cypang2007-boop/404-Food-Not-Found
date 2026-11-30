package com.foodnotfound.service;

import java.io.File;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.foodnotfound.exception.InvalidPreferenceException;
import com.foodnotfound.exception.RestaurantNotFoundException;
import com.foodnotfound.io.RestaurantFileManager;
import com.foodnotfound.model.Restaurant;
import com.foodnotfound.model.RestaurantMatch;
import com.foodnotfound.model.SearchCriteria;
import com.foodnotfound.model.SearchResult;
import com.foodnotfound.util.GeographyUtils;

/**
 * Holds the loaded restaurant dataset and answers V1 searches.
 *
 * Storage: a growable plain Restaurant[] + restaurantCount (starts at 2,500
 * and doubles), with a sorted-id index (an int[] of array positions ordered by
 * restaurantId) for binary-search getById. No Collections (master rule 2).
 *
 * Load failures leave the service in a "dataset unavailable" state: searches
 * then answer 503 instead of crashing (Phase 4 §5).
 */
@Service
public class RestaurantManager {

    // Evidence levels that satisfy an exact filter (Phase 4 rule 5):
    // NAME_INFERRED never satisfies an exact cuisine/category filter.
    private static final String EVIDENCE_VERIFIED = "VERIFIED";
    private static final String EVIDENCE_TAG = "OSM_TAG_SUPPORTED";

    private Restaurant[] restaurants = new Restaurant[2500];
    private int restaurantCount = 0;

    /** index[i] = position in restaurants[] of the i-th id in sorted order. */
    private int[] idIndex = new int[2500];

    /** Distances per origin, aligned with the coverage origins array. */
    private double[][] distanceByOriginKm = new double[0][0];
    private String[] originIds = new String[0];

    private final RestaurantFileManager fileManager = new RestaurantFileManager();
    private RestaurantFileManager.LoadStats loadStats = new RestaurantFileManager.LoadStats();
    private boolean datasetAvailable = false;

    /**
     * Where the restaurant data lives. Defaults to ../data (repo root layout:
     * the app runs from backend/) so a missing property still works.
     */
    @Value("${app.data-dir:../data}")
    private String dataDir;

    /**
     * Override the data directory (used by the controller after the @Value
     * injection and by tests passing a fixture folder).
     * Precondition: dir points at a data directory (main file or .bak inside).
     * Postcondition: load() will read from this directory.
     */
    public void setDataDir(String dir) {
        this.dataDir = dir;
    }

    /** The configured data directory (for tests and diagnostics). */
    public String getDataDir() {
        return dataDir;
    }

    /**
     * Load restaurants.txt and reference_points.txt, build the ID index and
     * per-origin distances. Called once at startup; a failure marks the
     * dataset unavailable (never a crash loop).
     * Precondition: dataDir points at the data directory (or a test fixture).
     * Postcondition: on success restaurantCount rows are searchable; on
     * failure isDatasetAvailable() returns false.
     */
    public void load() {
        try {
            RestaurantFileManager.LoadStats stats = new RestaurantFileManager.LoadStats();
            Restaurant[] loaded = fileManager.load(dataDir, stats);
            // Rebuild the storage, rejecting duplicate ids (counted, kept out).
            restaurants = new Restaurant[Math.max(2500, loaded.length * 2)];
            restaurantCount = 0;
            String[] seenIds = new String[loaded.length];
            int seen = 0;
            for (int i = 0; i < loaded.length; i++) {
                String id = loaded[i].getRestaurantId();
                boolean duplicate = false;
                for (int s = 0; s < seen; s++) {
                    if (seenIds[s].equals(id)) {
                        duplicate = true;
                        break;
                    }
                }
                if (duplicate) {
                    stats.skippedRows++;
                    stats.addSkipReason("duplicate restaurantId " + id);
                    continue;
                }
                seenIds[seen++] = id;
                if (restaurantCount == restaurants.length) {
                    Restaurant[] bigger = new Restaurant[restaurants.length * 2];
                    System.arraycopy(restaurants, 0, bigger, 0, restaurants.length);
                    restaurants = bigger;
                }
                // Derive the card labels ONCE at load, via the approved R2
                // CardLabelBuilder rule (Phase 4 Fix 1: no second label rule).
                loaded[i].setCardLabels(cardLabelsFromRow(loaded[i]));
                restaurants[restaurantCount++] = loaded[i];
            }
            this.loadStats = stats;
            buildIdIndex();
            computeDistances();
            datasetAvailable = true;
        } catch (Exception e) {
            datasetAvailable = false;
            loadStats = new RestaurantFileManager.LoadStats();
            loadStats.addSkipReason("load failed: " + e.getMessage());
        }
    }

    /** Build the sorted id index (insertion sort by restaurantId). */
    private void buildIdIndex() {
        idIndex = new int[restaurantCount];
        for (int i = 0; i < restaurantCount; i++) {
            idIndex[i] = i;
        }
        // Insertion sort by id (stable, explicit loops; ids are unique).
        for (int i = 1; i < restaurantCount; i++) {
            int pos = idIndex[i];
            String id = restaurants[pos].getRestaurantId();
            int j = i - 1;
            while (j >= 0 && restaurants[idIndex[j]].getRestaurantId().compareTo(id) > 0) {
                idIndex[j + 1] = idIndex[j];
                j--;
            }
            idIndex[j + 1] = pos;
        }
    }

    /** Compute distanceByOriginKm for every outlet and coverage origin. */
    private void computeDistances() {
        ReferencePointService service = new ReferencePointService();
        try {
            service.load(dataDir + File.separator + "reference_points.txt");
        } catch (Exception e) {
            originIds = new String[0];
            distanceByOriginKm = new double[restaurantCount][0];
            return;
        }
        com.foodnotfound.model.ReferencePoint[] origins = service.getCoverageOrigins();
        originIds = new String[origins.length];
        for (int o = 0; o < origins.length; o++) {
            originIds[o] = origins[o].getOriginId();
        }
        distanceByOriginKm = new double[restaurantCount][origins.length];
        for (int i = 0; i < restaurantCount; i++) {
            for (int o = 0; o < origins.length; o++) {
                distanceByOriginKm[i][o] = GeographyUtils.haversineKm(
                        restaurants[i].getLat(), restaurants[i].getLon(),
                        origins[o].getLat(), origins[o].getLon());
            }
        }
    }

    /**
     * Look up one outlet by its permanent id (binary search over the index).
     * Precondition: the dataset is loaded.
     * Postcondition: returns the outlet, or throws RestaurantNotFoundException.
     */
    public Restaurant getById(String restaurantId) {
        int low = 0;
        int high = restaurantCount - 1;
        while (low <= high) {
            int mid = low + (high - low) / 2;
            int cmp = restaurants[idIndex[mid]].getRestaurantId().compareTo(restaurantId);
            if (cmp == 0) {
                return restaurants[idIndex[mid]];
            }
            if (cmp < 0) {
                low = mid + 1;
            } else {
                high = mid - 1;
            }
        }
        throw new RestaurantNotFoundException(restaurantId);
    }

    public int getRestaurantCount() {
        return restaurantCount;
    }

    /**
     * The outlet at storage position i (load order; for diagnostics/tests).
     * Precondition: 0 <= i < getRestaurantCount().
     * Postcondition: returns the stored row.
     */
    public Restaurant getByIdAt(int i) {
        return restaurants[i];
    }

    public boolean isDatasetAvailable() {
        return datasetAvailable;
    }

    public RestaurantFileManager.LoadStats getLoadStats() {
        return loadStats;
    }

    /** Coverage origin ids (never a hardcoded count). */
    public String[] getOriginIds() {
        return originIds;
    }

    /** Origins with names for the /api/origins endpoint. */
    public com.foodnotfound.model.ReferencePoint[] getOrigins() {
        ReferencePointService service = new ReferencePointService();
        try {
            service.load(dataDir + File.separator + "reference_points.txt");
            return service.getCoverageOrigins();
        } catch (Exception e) {
            return new com.foodnotfound.model.ReferencePoint[0];
        }
    }

    /** Nearest-origin suggestion (delegates to ReferencePointService). */
    public ReferencePointService.NearestOriginResult nearestOrigin(double lat, double lon,
                                                                   double accuracyM) {
        ReferencePointService service = new ReferencePointService();
        service.load(dataDir + File.separator + "reference_points.txt");
        return service.nearestOrigin(lat, lon, accuracyM);
    }

    /**
     * V1 search: validate -> active/review filters -> distance -> every
     * supplied filter must MATCH (NAME_INFERRED never satisfies an exact
     * filter; Z99/PX are unknown, never a match) -> stable merge sort ->
     * one page.
     * Precondition: criteria is a V1 SearchCriteria; the dataset is loaded.
     * Postcondition: returns a page of EXACT matches; empty results carry a
     * message that separates "no outlet matched" from "no outlet has the
     * evidence this filter needs".
     * @throws InvalidPreferenceException on invalid input (400).
     */
    public SearchResult search(SearchCriteria criteria) {
        if (!datasetAvailable) {
            throw new InvalidPreferenceException("DATASET_UNAVAILABLE", "",
                    "Restaurant dataset is not loaded");
        }
        // ---- validation ----
        boolean selected = "SELECTED".equals(criteria.getOriginMode());
        if (!selected && !"ALL_ORIGINS".equals(criteria.getOriginMode())) {
            throw new InvalidPreferenceException("INVALID_PREFERENCE", "originMode",
                    "originMode must be SELECTED or ALL_ORIGINS");
        }
        // Phase 4 rule 3: dish/meal filtering is not available yet.
        if (criteria.getDishTypes() != null && criteria.getDishTypes().length > 0) {
            throw new InvalidPreferenceException("FILTER_NOT_AVAILABLE", "dishTypes",
                    "Dish-type evidence is not collected yet; dish filtering is unavailable");
        }
        if (criteria.getMealTypes() != null && criteria.getMealTypes().length > 0) {
            throw new InvalidPreferenceException("FILTER_NOT_AVAILABLE", "mealTypes",
                    "Meal-type evidence is not collected yet; meal filtering is unavailable");
        }
        if (criteria.getZoneId() != null && "Z99".equals(criteria.getZoneId())) {
            throw new InvalidPreferenceException("INVALID_PREFERENCE", "zoneId",
                    "Z99 means an unknown zone; it cannot be searched for");
        }
        if (criteria.getPageSize() <= 0 || criteria.getPageSize() > 50) {
            throw new InvalidPreferenceException("INVALID_PREFERENCE", "pageSize",
                    "pageSize must be between 1 and 50");
        }
        if (criteria.getPage() <= 0) {
            throw new InvalidPreferenceException("INVALID_PREFERENCE", "page",
                    "page must be at least 1");
        }
        if (criteria.getSortBy() == null
                || !("DISTANCE".equals(criteria.getSortBy()) || "NAME".equals(criteria.getSortBy()))) {
            throw new InvalidPreferenceException("INVALID_PREFERENCE", "sortBy",
                    "sortBy must be DISTANCE or NAME");
        }

        // Resolve the search origin and its radius.
        ReferencePointService service = new ReferencePointService();
        service.load(dataDir + File.separator + "reference_points.txt");
        com.foodnotfound.model.ReferencePoint[] origins = service.getCoverageOrigins();
        int selectedOrigin = -1;
        double configuredRadius = 0;
        if (selected) {
            for (int o = 0; o < origins.length; o++) {
                if (origins[o].getOriginId().equals(criteria.getOriginId())) {
                    selectedOrigin = o;
                    configuredRadius = origins[o].getRadiusKm();
                    break;
                }
            }
            if (selectedOrigin < 0) {
                throw new InvalidPreferenceException("INVALID_PREFERENCE", "originId",
                        "Unknown originId: " + criteria.getOriginId());
            }
            // A request radius may be smaller but never larger than the
            // origin's configured radius (Phase 4 rule 7).
            if (criteria.getRadiusKm() != null && criteria.getRadiusKm() > configuredRadius + 1e-9) {
                throw new InvalidPreferenceException("INVALID_PREFERENCE", "radiusKm",
                        "radiusKm " + criteria.getRadiusKm() + " exceeds origin "
                                + criteria.getOriginId() + " radius " + configuredRadius);
            }
        }
        double radius = criteria.getRadiusKm() == null ? configuredRadius : criteria.getRadiusKm();

        // ---- collect matching outlets ----
        RestaurantMatch[] matches = new RestaurantMatch[restaurantCount];
        int matchCount = 0;
        // Filters: every supplied one must MATCH (rules 4-5).
        String[] wantCuisines = criteria.getCuisines() == null ? new String[0] : criteria.getCuisines();
        String[] wantCategories = criteria.getCategoryIds() == null ? new String[0] : criteria.getCategoryIds();
        String wantZone = criteria.getZoneId();

        for (int i = 0; i < restaurantCount; i++) {
            Restaurant r = restaurants[i];
            if (!r.isSearchable()) {
                continue;
            }
            // Zone filter: a real zone must not match Z99 outlets (Z99 is
            // unknown, never a match - rule 4).
            if (wantZone != null && !wantZone.isEmpty() && !wantZone.equals(r.getZoneId())) {
                continue;
            }
            // Cuisine filter: value must be present with tag/verified evidence.
            if (wantCuisines.length > 0 && !matchesWithEvidence(
                    r.getCuisines(), r.getCuisineEvidence(), wantCuisines)) {
                continue;
            }
            // Category filter: same evidence rule.
            if (wantCategories.length > 0 && !matchesWithEvidence(
                    r.getCategoryIds(), r.getCategoryEvidence(), wantCategories)) {
                continue;
            }
            // Distance check.
            double distance;
            String basis;
            if (selected) {
                distance = distanceByOriginKm[i][selectedOrigin];
                basis = criteria.getOriginId();
                if (distance > radius + 1e-9) {
                    continue;
                }
            } else {
                // ALL_ORIGINS: the nearest origin and its distance.
                int nearest = 0;
                double best = Double.MAX_VALUE;
                for (int o = 0; o < originIds.length; o++) {
                    if (distanceByOriginKm[i][o] < best) {
                        best = distanceByOriginKm[i][o];
                        nearest = o;
                    }
                }
                distance = best;
                basis = originIds.length > 0 ? originIds[nearest] : "";
                double originRadius = origins[nearest].getRadiusKm();
                double limit = radius <= 0 ? originRadius : Math.min(radius, originRadius);
                if (distance > limit + 1e-9) {
                    continue;
                }
            }
            matches[matchCount++] = toMatch(r, distance, basis);
        }

        // ---- stable merge sort (DISTANCE asc or NAME asc; ties: name
        // case-insensitive then restaurantId - equal keys keep load order) ----
        RestaurantMatch[] trimmed = new RestaurantMatch[matchCount];
        System.arraycopy(matches, 0, trimmed, 0, matchCount);
        mergeSortMatches(trimmed, 0, matchCount - 1, criteria.getSortBy());

        // ---- paging ----
        int pageSize = criteria.getPageSize();
        int pageCount = matchCount == 0 ? 0 : (matchCount + pageSize - 1) / pageSize;
        int page = criteria.getPage();
        int start = (page - 1) * pageSize;
        int n = Math.max(0, Math.min(matchCount - start, pageSize));
        RestaurantMatch[] pageItems = new RestaurantMatch[n];
        System.arraycopy(trimmed, Math.min(start, matchCount), pageItems, 0, n);

        SearchResult result = new SearchResult();
        result.setExactCount(matchCount);
        result.setResults(pageItems);
        result.setPage(page);
        result.setPageSize(pageSize);
        result.setPageCount(pageCount);
        if (matchCount == 0) {
            result.setMessage(emptyMessage(wantCuisines.length + wantCategories.length, wantZone));
        }
        return result;
    }

    /** True when one wanted value is present with tag or verified evidence. */
    private static boolean matchesWithEvidence(String[] values, String[] evidence, String[] wanted) {
        for (int w = 0; w < wanted.length; w++) {
            for (int i = 0; i < values.length; i++) {
                if (values[i].equalsIgnoreCase(wanted[w])) {
                    String ev = Restaurant.evidenceAt(values, evidence, i);
                    if (EVIDENCE_TAG.equals(ev) || EVIDENCE_VERIFIED.equals(ev)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** Message distinguishing "nothing matched" from "no evidence". */
    private static String emptyMessage(int filterCount, String zone) {
        if (zone != null && !zone.isEmpty()) {
            return "No outlet matched; no outlet is classified into this zone yet "
                    + "(all outlets currently have an unknown zone).";
        }
        return "No outlet matched your criteria.";
    }

    /** Build one result item from a stored row (labels come from the data). */
    private static RestaurantMatch toMatch(Restaurant r, double distance, String basis) {
        RestaurantMatch m = new RestaurantMatch();
        m.setRestaurantId(r.getRestaurantId());
        m.setName(r.getName());
        m.setZoneId(r.getZoneId());
        m.setZoneName("Z99".equals(r.getZoneId()) ? "" : r.getZoneId());
        m.setDistanceKm(Math.round(distance * 100.0) / 100.0);
        m.setDistanceBasis(basis);
        m.setCategoryIds(r.getCategoryIds());
        m.setCuisines(r.getCuisines());
        m.setPriceKnown(r.isPriceKnown());
        m.setMinPriceRM(r.isPriceKnown() ? r.getMinPriceRM() : null);
        m.setMaxPriceRM(r.isPriceKnown() ? r.getMaxPriceRM() : null);
        m.setPriceBandIds(r.getPriceBandIds());
        m.setFactualTags(r.getFactualTags());
        m.setNameHints(r.getNameHints());
        m.setDescription(buildDescription(r));
        // Labels derived once at load (R2 rule); requests just copy them.
        m.setCardLabels(r.getCardLabels());
        return m;
    }

    /** Factual one-line description from stored values only. */
    private static String buildDescription(Restaurant r) {
        StringBuilder sb = new StringBuilder();
        if (r.getCuisines().length > 0) {
            for (int i = 0; i < r.getCuisines().length && i < 3; i++) {
                if (i > 0) {
                    sb.append(" · ");
                }
                sb.append(r.getCuisines()[i]);
            }
        } else {
            sb.append("Food outlet listed on OpenStreetMap");
        }
        return sb.toString();
    }

    /**
     * Card labels for the stored row, using the APPROVED R2 rule (Phase 4
     * Fix 1): rebuild a Classification from the stored fields and delegate to
     * CardLabelBuilder - the same code the Phase 3c dry run used, so the
     * "Likely - not verified" wording, format labels, factual tags and the
     * "Restaurant" fallback all behave identically. Derived once at load,
     * stored on the in-memory Restaurant object (labelsAtLoad).
     */
    private static String[] cardLabelsFromRow(Restaurant r) {
        com.foodnotfound.pipeline.RestaurantClassifier.Classification cl =
                new com.foodnotfound.pipeline.RestaurantClassifier.Classification(
                        r.getCategoryIds(), r.getCategoryEvidence(),
                        r.getCuisines(), r.getCuisineEvidence(),
                        r.getDishTypes(), r.getMealTypes(),
                        r.getNameHints(), r.getFactualTags(),
                        r.getEstablishmentType(), r.getPrimaryCategoryId(),
                        primaryEvidenceOf(r), r.getPriceBandIds());
        return com.foodnotfound.pipeline.CardLabelBuilder.build(cl);
    }

    /**
     * Evidence of the primary category: the evidence entry aligned with the
     * primary's position in categoryIds (UNKNOWN when not found - the loader
     * keeps the arrays aligned, so this normally finds it).
     */
    private static String primaryEvidenceOf(Restaurant r) {
        for (int i = 0; i < r.getCategoryIds().length; i++) {
            if (r.getCategoryIds()[i].equals(r.getPrimaryCategoryId())) {
                return Restaurant.evidenceAt(r.getCategoryIds(), r.getCategoryEvidence(), i);
            }
        }
        return "UNKNOWN";
    }

    /** Hand-written stable merge sort for the result page (DISTANCE or NAME). */
    private void mergeSortMatches(RestaurantMatch[] items, int low, int high, String sortBy) {
        if (low >= high) {
            return;
        }
        int mid = low + (high - low) / 2;
        mergeSortMatches(items, low, mid, sortBy);
        mergeSortMatches(items, mid + 1, high, sortBy);
        // Merge with a manual buffer (no Collections).
        RestaurantMatch[] buffer = new RestaurantMatch[high - low + 1];
        int left = low;
        int right = mid + 1;
        int out = 0;
        while (left <= mid && right <= high) {
            if (compareMatches(items[left], items[right], sortBy) <= 0) {
                buffer[out++] = items[left++];   // left first on ties -> stable
            } else {
                buffer[out++] = items[right++];
            }
        }
        while (left <= mid) {
            buffer[out++] = items[left++];
        }
        while (right <= high) {
            buffer[out++] = items[right++];
        }
        System.arraycopy(buffer, 0, items, low, buffer.length);
    }

    /** Compare two matches: mode key, then name (ci), then restaurantId. */
    private static int compareMatches(RestaurantMatch a, RestaurantMatch b, String sortBy) {
        if ("DISTANCE".equals(sortBy)) {
            int cmp = Double.compare(a.getDistanceKm(), b.getDistanceKm());
            if (cmp != 0) {
                return cmp;
            }
        }
        int cmp = a.getName().toLowerCase().compareTo(b.getName().toLowerCase());
        if (cmp != 0) {
            return cmp;
        }
        return a.getRestaurantId().compareTo(b.getRestaurantId());
    }
}
