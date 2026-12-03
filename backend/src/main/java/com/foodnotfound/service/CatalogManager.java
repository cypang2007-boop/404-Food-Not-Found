package com.foodnotfound.service;

import java.io.File;
import java.math.BigDecimal;
import java.nio.file.Path;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.foodnotfound.exception.InvalidPreferenceException;
import com.foodnotfound.exception.RestaurantNotFoundException;
import com.foodnotfound.io.RestaurantFileManager;
import com.foodnotfound.io.ClusterFileManager;
import com.foodnotfound.model.DestinationZone;
import com.foodnotfound.model.EnrichmentSummary;
import com.foodnotfound.model.CatalogRestaurant;
import com.foodnotfound.model.RestaurantMatch;
import com.foodnotfound.model.SearchCriteria;
import com.foodnotfound.model.SearchResult;
import com.foodnotfound.pipeline.ZoneAssigner;
import com.foodnotfound.util.GeographyUtils;
import com.foodnotfound.util.TxtCodec;

/**
 * Holds the loaded restaurant dataset and answers V1 searches.
 *
 * Storage: a growable plain CatalogRestaurant[] + restaurantCount (starts at 2,500
 * and doubles), with a sorted-id index (an int[] of array positions ordered by
 * restaurantId) for binary-search getById. No Collections (master rule 2).
 *
 * Load failures leave the service in a "dataset unavailable" state: searches
 * then answer 503 instead of crashing (Phase 4 §5).
 */
@Service
public class CatalogManager {

    // Evidence levels that satisfy an exact filter (Phase 4 rule 5):
    // NAME_INFERRED never satisfies an exact cuisine/category filter.
    private static final String EVIDENCE_VERIFIED = "VERIFIED";
    private static final String EVIDENCE_TAG = "OSM_TAG_SUPPORTED";

    private CatalogRestaurant[] restaurants = new CatalogRestaurant[2500];
    private int restaurantCount = 0;

    /** index[i] = position in restaurants[] of the i-th id in sorted order. */
    private int[] idIndex = new int[2500];

    /** Distances per origin, aligned with the coverage origins array. */
    private double[][] distanceByOriginKm = new double[0][0];
    private String[] originIds = new String[0];
    private String[] zoneIds = new String[0];
    private String[] zoneNames = new String[0];
    private ClusterLookup clusters = ClusterLookup.empty();

    /** Membership in the loaded cluster snapshot, independently of zone assignment. */
    public ClusterLookup getClusters() { return clusters; }


    private final RestaurantFileManager fileManager = new RestaurantFileManager();
    private RestaurantFileManager.LoadStats loadStats = new RestaurantFileManager.LoadStats();
    private boolean datasetAvailable = false;
    private EnrichmentService enrichmentService;
    private com.foodnotfound.search.RatingProvider ratingProvider =
            new com.foodnotfound.search.NoRatingProvider();
    private com.foodnotfound.search.BudgetEvaluator.Decisions budgetDecisions =
            new com.foodnotfound.search.BudgetEvaluator.OwnerDecisions();
    @Value("${app.budget.item-level-enabled:true}")
    private boolean itemLevelEnabled = true;
    @Value("${app.budget.partial-min-items:5}")
    private int partialMinItems = 5;
    @Value("${app.budget.full-match-percent:100}")
    private int fullMatchPercent = 100;
    @Value("${app.budget.strong-match-percent:50}")
    private int strongMatchPercent = 50;

    /** Attach the evidence loaded by the controller after the base dataset. */
    public void setEnrichmentService(EnrichmentService service) { this.enrichmentService = service; }

    /** Member 3 can provide ratings through the agreed abstract boundary. */
    public void setRatingProvider(com.foodnotfound.search.RatingProvider provider) {
        this.ratingProvider = provider == null ? new com.foodnotfound.search.NoRatingProvider() : provider;
    }

    /** Dependency boundary for exercising the search pipeline with synthetic evidence. */
    public void setBudgetDecisions(com.foodnotfound.search.BudgetEvaluator.Decisions decisions) {
        this.budgetDecisions = decisions;
    }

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
            CatalogRestaurant[] loaded = fileManager.load(dataDir, stats);
            // Rebuild the storage, rejecting duplicate ids (counted, kept out).
            restaurants = new CatalogRestaurant[Math.max(2500, loaded.length * 2)];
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
                    CatalogRestaurant[] bigger = new CatalogRestaurant[restaurants.length * 2];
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
            loadZoneNames();
            clusters = new ClusterFileManager().load(Path.of(dataDir, "cluster_assignments.txt"), seenIds, seen);
            datasetAvailable = true;
        } catch (Exception e) {
            datasetAvailable = false;
            loadStats = new RestaurantFileManager.LoadStats();
            loadStats.addSkipReason("load failed: " + e.getMessage());
        }
    }

    /**
     * Cache the display names parsed by the existing zone loader.
     * Precondition: dataDir points to the configured dataset directory.
     * Postcondition: the parallel arrays hold the current zone IDs and names.
     */
    private void loadZoneNames() {
        DestinationZone[] zones = new ZoneAssigner(new File(dataDir, "destination_zones.txt").getPath()).getZones();
        zoneIds = new String[zones.length];
        zoneNames = new String[zones.length];
        for (int i = 0; i < zones.length; i++) {
            zoneIds[i] = zones[i].getZoneId();
            zoneNames[i] = TxtCodec.unescape(zones[i].getName());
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
    public CatalogRestaurant getById(String restaurantId) {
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
    public CatalogRestaurant getByIdAt(int i) {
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
        if (criteria == null) {
            throw new InvalidPreferenceException("INVALID_PREFERENCE", "criteria", "Search criteria are required");
        }
        if (criteria.getMaxBudgetRM() != null) {
            double amount = criteria.getMaxBudgetRM();
            if (!Double.isFinite(amount) || amount <= 0 || amount > Integer.MAX_VALUE / 100.0) {
                throw new InvalidPreferenceException("INVALID_BUDGET", "maxBudgetRM", "Enter a positive budget in RM");
            }
            var evaluator = new com.foodnotfound.search.BudgetEvaluator(budgetDecisions,
                    fullMatchPercent, strongMatchPercent, partialMinItems, itemLevelEnabled);
            new com.foodnotfound.search.BudgetFilter((int) Math.round(amount * 100),
                    criteria.isStrictBudget(), criteria.getBudgetIntent(), evaluator).evaluate(null, null);
        }
        if (criteria.getBudgetIntent() == null || !("MAIN_MEAL".equals(criteria.getBudgetIntent())
                || "LIGHT_MEAL".equals(criteria.getBudgetIntent()) || "SNACK".equals(criteria.getBudgetIntent())
                || "DESSERT".equals(criteria.getBudgetIntent()) || "DRINK".equals(criteria.getBudgetIntent()))) {
            throw new InvalidPreferenceException("FILTER_NOT_AVAILABLE", "budgetIntent",
                    "This budget intent is not available");
        }
        if (criteria.getHalalFilter() == null || !("ALL".equals(criteria.getHalalFilter())
                || "CERTIFIED_ONLY".equals(criteria.getHalalFilter())
                || "INCLUDE_INDICATED".equals(criteria.getHalalFilter())
                || "NON_HALAL_ONLY".equals(criteria.getHalalFilter()))) {
            throw new InvalidPreferenceException("INVALID_PREFERENCE", "halalFilter", "Unknown halal option");
        }
        if (criteria.getMinRating() != null && (!Double.isFinite(criteria.getMinRating())
                || criteria.getMinRating() < 1 || criteria.getMinRating() > 5)) {
            throw new InvalidPreferenceException("INVALID_PREFERENCE", "minRating", "Rating must be between 1 and 5");
        }
        if (criteria.getPriceBands() != null) {
            for (String band : criteria.getPriceBands()) {
                if (!("P1".equals(band) || "P2".equals(band) || "P3".equals(band)
                        || "P4".equals(band) || "P5".equals(band))) {
                    throw new InvalidPreferenceException("INVALID_PREFERENCE", "priceBands", "Unknown price band");
                }
            }
        }
        if (criteria.getRadiusKm() != null && (!Double.isFinite(criteria.getRadiusKm())
                || criteria.getRadiusKm() <= 0)) {
            throw new InvalidPreferenceException("INVALID_PREFERENCE", "radiusKm", "Radius must be positive");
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
                || !("DISTANCE".equals(criteria.getSortBy()) || "NAME".equals(criteria.getSortBy())
                || "PRICE".equals(criteria.getSortBy()) || "RATING".equals(criteria.getSortBy())
                || "BEST_BUDGET_MATCH".equals(criteria.getSortBy()))) {
            throw new InvalidPreferenceException("INVALID_PREFERENCE", "sortBy",
                    "Unknown sort mode");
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
        RestaurantMatch[] alternatives = new RestaurantMatch[restaurantCount];
        RestaurantMatch[] unconfirmed = new RestaurantMatch[restaurantCount];
        int unconfirmedCount = 0;
        int alternativeCount = 0;
        int matchCount = 0;
        // Filters: every supplied one must MATCH (rules 4-5).
        String[] wantCuisines = criteria.getCuisines() == null ? new String[0] : criteria.getCuisines();
        String[] wantCategories = criteria.getCategoryIds() == null ? new String[0] : criteria.getCategoryIds();
        String wantZone = criteria.getZoneId();
        com.foodnotfound.search.RestaurantFilter[] filters = new com.foodnotfound.search.RestaurantFilter[7];
        int filterCount = 0;
        if (wantCuisines.length > 0) filters[filterCount++] = new com.foodnotfound.search.CuisineFilter(wantCuisines);
        if (wantCategories.length > 0) filters[filterCount++] = new com.foodnotfound.search.CategoryFilter(wantCategories);
        if (wantZone != null && !wantZone.isEmpty())
            filters[filterCount++] = new com.foodnotfound.search.ZoneFilter(wantZone);
        if (criteria.getPriceBands() != null && criteria.getPriceBands().length > 0)
            filters[filterCount++] = new com.foodnotfound.search.PriceBandFilter(criteria.getPriceBands());
        if (criteria.getMaxBudgetRM() != null) {
            var evaluator = new com.foodnotfound.search.BudgetEvaluator(
                    budgetDecisions, fullMatchPercent,
                    strongMatchPercent, partialMinItems, itemLevelEnabled);
            filters[filterCount++] = new com.foodnotfound.search.BudgetFilter(
                    (int) Math.round(criteria.getMaxBudgetRM() * 100), criteria.isStrictBudget(),
                    criteria.getBudgetIntent(), evaluator);
        }
        if (!"ALL".equals(criteria.getHalalFilter()))
            filters[filterCount++] = new com.foodnotfound.search.HalalFilter(criteria.getHalalFilter());
        if (criteria.getMinRating() != null)
            filters[filterCount++] = new com.foodnotfound.search.RatingFilter(criteria.getMinRating());
        com.foodnotfound.search.SearchContext context =
                new com.foodnotfound.search.SearchContext(enrichmentService, ratingProvider);

        for (int i = 0; i < restaurantCount; i++) {
            CatalogRestaurant r = restaurants[i];
            if (!r.isSearchable()) {
                continue;
            }
            // Zone filter: a real zone must not match Z99 outlets (Z99 is
            // unknown, never a match - rule 4).
            // Cuisine filter: value must be present with tag/verified evidence.
            // Category filter: same evidence rule.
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
            RestaurantMatch candidate = toMatch(r, distance, basis);
            String[] failed = new String[filterCount];
            String[] unknown = new String[filterCount];
            int fails = 0, unknowns = 0;
            boolean hardFailure = false;
            for (int f = 0; f < filterCount; f++) {
                com.foodnotfound.search.MatchStatus status = filters[f].evaluate(r, context);
                if (status == com.foodnotfound.search.MatchStatus.MATCH) continue;
                if (filters[f].isHard(context)) {
                    hardFailure = true;
                    break;
                }
                if (status == com.foodnotfound.search.MatchStatus.FAIL) failed[fails++] = filters[f].getName();
                else unknown[unknowns++] = filters[f].getName();
            }
            if (hardFailure) continue;
            if (context.getLastRating() != null && context.getLastRating().available) {
                candidate.setRating(context.getLastRating().value);
                candidate.setRatingSource(context.getLastRating().source);
            }
            if ("RATING".equals(criteria.getSortBy()) && criteria.getMinRating() == null
                    && context.reserveRatingLookup()) {
                var rating = ratingProvider.getRating(r.getRestaurantId(), "INTERNAL");
                if (rating.available) {
                    candidate.setRating(rating.value);
                    candidate.setRatingSource(rating.source);
                }
            }
            context.setLastRating(null);
            if (enrichmentService != null) {
                com.foodnotfound.model.EnrichmentSummary detail =
                        enrichmentService.enrichmentFor(r.getRestaurantId());
                com.foodnotfound.model.EnrichmentSummary.PriceBlock price = detail.getPrice();
                candidate.setListedMinRM(price.minRM);
                candidate.setListedMaxRM(price.maxRM);
                candidate.setPayableMinRM(price.payableMinRM);
                candidate.setPayableMaxRM(price.payableMaxRM);
                candidate.setChargeCertainty(price.chargeCertainty);
                candidate.setPayableLabel(price.payableLabel);
                candidate.setFinalBillMayBeHigher(price.finalBillMayBeHigher);
                candidate.setChargeNote(price.chargeNote);
                boolean priceConflict = enrichmentService.getStats().hasPriceConflict(r.getRestaurantId());
                if (priceConflict) {
                    candidate.setPriceKnown(false);
                    candidate.setPriceBandIds(new String[] {"PX"});
                }
                candidate.setHalalStatus(detail.getHalal().status);
                candidate.setHalalEvidenceStatus(detail.getHalal().evidenceStatus);
                String[] evidenceBands = price.bands;
                if (evidenceBands.length > 0
                        && !(evidenceBands.length == 1 && "PX".equals(evidenceBands[0])))
                    candidate.setPriceBandIds(evidenceBands);
                if (price.minRM != null) {
                    candidate.setPriceKnown(true);
                    candidate.setMinPriceRM(price.minRM);
                    candidate.setMaxPriceRM(price.maxRM);
                }
                applyEnrichmentPriceDisplay(candidate, price, priceConflict);
            }
            com.foodnotfound.search.BudgetResult budget = context.getLastBudget();
            context.setLastBudget(null);
            if (budget != null) {
                candidate.setBudgetMatch(budget.budgetMatch);
                candidate.setRangeStatus(budget.rangeStatus.name());
                candidate.setBudgetEvidence(budget.budgetEvidence);
                candidate.setAffordableCount(budget.affordableCount);
                candidate.setEligibleCount(budget.eligibleCount);
                candidate.setExcludedCount(budget.excludedCount);
                candidate.setExcludedReasons(budget.excludedReasons);
                candidate.setAffordabilityPercent(budget.affordabilityPercent);
                candidate.setBudgetCertainty(budget.budgetCertainty);
                candidate.setBudgetExplanation(budget.budgetExplanation);
                if (criteria.isRequireConfirmedCharges()
                        && "CHARGES_NOT_CONFIRMED".equals(budget.budgetCertainty)) continue;
                if ("CHARGES_NOT_CONFIRMED".equals(budget.budgetCertainty)
                        && budget.affordableCount > 0 && fails == 0 && unknowns == 0) {
                    candidate.setLabel("ALTERNATIVE");
                    if (criteria.isStrictBudget()) {
                        unconfirmed[unconfirmedCount++] = candidate;
                        continue;
                    }
                }
            }
            if (fails == 0 && unknowns == 0) {
                matches[matchCount++] = candidate;
            } else {
                candidate.setLabel("ALTERNATIVE");
                candidate.setFailedCriteria(java.util.Arrays.copyOf(failed, fails));
                candidate.setUnknownFields(java.util.Arrays.copyOf(unknown, unknowns));
                alternatives[alternativeCount++] = candidate;
            }
        }

        // ---- stable merge sort (DISTANCE asc or NAME asc; ties: name
        // case-insensitive then restaurantId - equal keys keep load order) ----
        RestaurantMatch[] trimmed = new RestaurantMatch[matchCount];
        System.arraycopy(matches, 0, trimmed, 0, matchCount);
        String effectiveSort = "BEST_BUDGET_MATCH".equals(criteria.getSortBy())
                && criteria.getMaxBudgetRM() == null ? "DISTANCE" : criteria.getSortBy();
        mergeSortMatches(trimmed, 0, matchCount - 1, effectiveSort);

        RestaurantMatch[] close = new RestaurantMatch[restaurantCount];
        int closeCount = 0;
        if (criteria.isAllowSoftRelaxation() && matchCount < 3) {
            for (String step : com.foodnotfound.search.RelaxationPolicy.RELAX_ORDER) {
                for (int i = 0; i < alternativeCount && matchCount + closeCount < 3; i++) {
                    RestaurantMatch option = alternatives[i];
                    if (option == null || option.getFailedCriteria().length + option.getUnknownFields().length != 1)
                        continue;
                    boolean ratingStep = "RATING".equals(step) && criteria.getMinRating() != null
                            && option.getRating() != null && option.getRating() >= criteria.getMinRating() - 0.5;
                    boolean zoneStep = "ZONE".equals(step) && wantZone != null && !wantZone.isEmpty();
                    boolean budgetStep = false;
                    String field = option.getFailedCriteria().length == 1
                            ? option.getFailedCriteria()[0] : option.getUnknownFields()[0];
                    if ("BUDGET".equals(step) && "maxBudgetRM".equals(field) && !criteria.isStrictBudget()) {
                        for (int f = 0; f < filterCount; f++) {
                            if (filters[f] instanceof com.foodnotfound.search.BudgetFilter) {
                                com.foodnotfound.search.RestaurantFilter relaxed = filters[f].relaxedCopy();
                                budgetStep = relaxed != null && relaxed.evaluate(getById(option.getRestaurantId()), context)
                                        == com.foodnotfound.search.MatchStatus.MATCH;
                                context.setLastBudget(null);
                                break;
                            }
                        }
                    }
                    if ((ratingStep && "minRating".equals(field)) || (zoneStep && "zoneId".equals(field))
                            || budgetStep) {
                        option.setLabel("CLOSE_MATCH");
                        option.setRelaxedCriteria(new String[] {ratingStep ? "rating threshold reduced by 0.5"
                                : budgetStep ? "budget RM" + criteria.getMaxBudgetRM() + " → RM"
                                        + (criteria.getMaxBudgetRM() + 5) : "destination zone broadened"});
                        close[closeCount++] = option;
                        alternatives[i] = null;
                    }
                }
                if (matchCount + closeCount >= 3) break;
            }
        }
        RestaurantMatch[] remaining = new RestaurantMatch[alternativeCount];
        int remainingCount = 0;
        for (int i = 0; i < alternativeCount; i++) {
            if (alternatives[i] != null) remaining[remainingCount++] = alternatives[i];
        }
        mergeSortMatches(close, 0, closeCount - 1, "DISTANCE");
        mergeSortMatches(remaining, 0, remainingCount - 1, "ALTERNATIVE");

        // ---- paging ----
        int pageSize = criteria.getPageSize();
        int pageCount = matchCount == 0 ? 0 : (matchCount + pageSize - 1) / pageSize;
        int page = criteria.getPage();
        int start = (page - 1) * pageSize;
        int n = Math.max(0, Math.min(matchCount - start, pageSize));
        RestaurantMatch[] pageItems = new RestaurantMatch[n];
        System.arraycopy(trimmed, Math.min(start, matchCount), pageItems, 0, n);

        SearchResult result = new SearchResult();
        result.setOriginalCriteria(criteria);
        result.setExactCount(matchCount);
        if ("BEST_BUDGET_MATCH".equals(criteria.getSortBy()) && criteria.getMaxBudgetRM() == null)
            result.setMessage("Budget sorting needs a budget and the owner's budget methods; showing distance order");
        result.setRatingCoverageComplete(context.isRatingCoverageComplete());
        result.setUnconfirmedAlternatives(java.util.Arrays.copyOf(unconfirmed, unconfirmedCount));
        result.setCloseCount(closeCount);
        result.setCloseMatches(java.util.Arrays.copyOf(close, closeCount));
        result.setAlternativeCount(remainingCount);
        if (remainingCount > 0) {
            int count = Math.min(remainingCount, 20);
            RestaurantMatch[] suggestions = new RestaurantMatch[count];
            System.arraycopy(remaining, 0, suggestions, 0, count);
            result.setAlternatives(suggestions);
        }
        result.setResults(pageItems);
        result.setPage(page);
        result.setPageSize(pageSize);
        result.setPageCount(pageCount);
        if (matchCount == 0) {
            result.setMessage(wantZone != null && !wantZone.isEmpty()
                    ? emptyMessage(wantCuisines.length + wantCategories.length, wantZone)
                    : closeCount + remainingCount > 0 ? "No exact match; showing closest options"
                    : emptyMessage(wantCuisines.length + wantCategories.length, wantZone));
        }
        return result;
    }

    /** True when one wanted value is present with tag or verified evidence. */
    private static boolean matchesWithEvidence(String[] values, String[] evidence, String[] wanted) {
        for (int w = 0; w < wanted.length; w++) {
            for (int i = 0; i < values.length; i++) {
                if (values[i].equalsIgnoreCase(wanted[w])) {
                    String ev = CatalogRestaurant.evidenceAt(values, evidence, i);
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

    /**
     * Build a result from the stored outlet. Enrichment can replace the price in the search result.
     * Precondition: the outlet and zone display names have been loaded.
     * Postcondition: the result has a display zone and a labelled price when available.
     */
    private RestaurantMatch toMatch(CatalogRestaurant r, double distance, String basis) {
        RestaurantMatch m = new RestaurantMatch();
        m.setRestaurantId(r.getRestaurantId());
        m.setName(r.getName());
        m.setZoneId(r.getZoneId());
        m.setClusterId(clusters.getClusterId(r.getRestaurantId()));
        m.setLat(r.getLat());
        m.setLon(r.getLon());
        m.setCoordBasis(r.getCoordBasis());
        m.setAddress(r.getAddress());
        String zoneName = findZoneName(r.getZoneId());
        m.setZoneName(zoneName == null ? r.getZoneId() : zoneName);
        m.setDistanceKm(Math.round(distance * 100.0) / 100.0);
        m.setDistanceBasis(basis);
        m.setCategoryIds(r.getCategoryIds());
        m.setCuisines(r.getCuisines());
        m.setPriceKnown(r.isPriceKnown());
        m.setMinPriceRM(r.isPriceKnown() ? r.getMinPriceRM() : null);
        m.setMaxPriceRM(r.isPriceKnown() ? r.getMaxPriceRM() : null);
        m.setPriceBandIds(r.getPriceBandIds());
        applyStoredPriceDisplay(m, r);
        m.setFactualTags(r.getFactualTags());
        m.setNameHints(r.getNameHints());
        m.setDescription(buildDescription(r));
        // Labels derived once at load (R2 rule); requests just copy them.
        m.setCardLabels(r.getCardLabels());
        return m;
    }

    /**
     * Derive only the display fields for an already loaded outlet.
     * Precondition: enrichment is the summary joined for this outlet.
     * Postcondition: the original restaurant and enrichment fields are unchanged.
     */
    public RestaurantMatch detailDisplay(CatalogRestaurant r, EnrichmentSummary enrichment) {
        RestaurantMatch display = new RestaurantMatch();
        String zoneName = findZoneName(r.getZoneId());
        display.setZoneName(zoneName == null ? "" : zoneName);
        applyStoredPriceDisplay(display, r);
        boolean conflict = enrichmentService != null
                && enrichmentService.getStats().hasPriceConflict(r.getRestaurantId());
        applyEnrichmentPriceDisplay(display, enrichment.getPrice(), conflict);
        return display;
    }

    /** Look up a loaded zone name, returning null for an unrecognized ID. */
    private String findZoneName(String zoneId) {
        if (DestinationZone.FALLBACK_ZONE_ID.equals(zoneId)) return "";
        for (int i = 0; i < zoneIds.length; i++) {
            if (zoneIds[i].equals(zoneId)) return zoneNames[i];
        }
        return null;
    }

    /** Start with the stored price label before applying any joined evidence. */
    private void applyStoredPriceDisplay(RestaurantMatch m, CatalogRestaurant r) {
        if (r.isPriceKnown()) {
            if (enrichmentService != null && enrichmentService.itemsFor(r.getRestaurantId()).length > 0) {
                m.setPriceLabel("RM " + r.getMinPriceRM() + "–" + r.getMaxPriceRM());
            } else {
                m.setPriceLabel(referencePriceLabel(r));
                m.setPriceIsReference(true);
            }
        }
    }

    /** Use the joined price label when enrichment supplies a range or a conflict. */
    private static void applyEnrichmentPriceDisplay(RestaurantMatch display,
                                                    EnrichmentSummary.PriceBlock price, boolean conflict) {
        if (price.minRM != null) {
            display.setPriceLabel("RM " + price.minRM + "–" + price.maxRM);
            display.setPriceIsReference(false);
        } else if (conflict) {
            display.setPriceLabel("Price evidence needs review");
            display.setPriceIsReference(false);
        }
    }

    /**
     * Format an unverified range without rounding the stored endpoints.
     * Precondition: the outlet has a known stored price.
     * Postcondition: the label marks the amount as approximate and explains its basis.
     */
    private static String referencePriceLabel(CatalogRestaurant r) {
        String max = formatReferenceAmount(r.getMaxPriceRM());
        String basis = r.getPriceBasis() == null ? "" : r.getPriceBasis();
        if ("REF_DIRECTORY_BRACKET".equals(basis) && r.getMinPriceRM() <= 2) {
            return "≈ under RM" + max + " per person (directory estimate)";
        }
        String qualifier = switch (basis) {
            case "REF_SPEND_PER_PERSON" -> "per person (reported spend, not verified)";
            case "REF_DIRECTORY_BRACKET" -> "per person (directory estimate)";
            case "REF_DELIVERY_MENU" -> "(delivery prices, not dine-in)";
            case "REF_DINE_IN_MENU_SAMPLE" -> "(sampled menu items, not verified)";
            case "REF_BRAND_MENU" -> "(chain reference)";
            case "REF_DRINK_DESSERT_BAKERY" -> "(drinks/desserts/bakery items)";
            default -> "(unverified estimate)";
        };
        return "≈ RM" + formatReferenceAmount(r.getMinPriceRM()) + "–" + max + " " + qualifier;
    }

    /** Render a reference amount with digits after the decimal only when needed. */
    private static String formatReferenceAmount(double amount) {
        return Double.isFinite(amount) ? BigDecimal.valueOf(amount).stripTrailingZeros().toPlainString()
                : Double.toString(amount);
    }

    /** Factual one-line description from stored values only. */
    private static String buildDescription(CatalogRestaurant r) {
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
     * stored on the in-memory CatalogRestaurant object (labelsAtLoad).
     */
    private static String[] cardLabelsFromRow(CatalogRestaurant r) {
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
    private static String primaryEvidenceOf(CatalogRestaurant r) {
        for (int i = 0; i < r.getCategoryIds().length; i++) {
            if (r.getCategoryIds()[i].equals(r.getPrimaryCategoryId())) {
                return CatalogRestaurant.evidenceAt(r.getCategoryIds(), r.getCategoryEvidence(), i);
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
        if ("ALTERNATIVE".equals(sortBy)) {
            int failed = Integer.compare(a.getFailedCriteria().length, b.getFailedCriteria().length);
            if (failed != 0) return failed;
            int unknown = Integer.compare(a.getUnknownFields().length, b.getUnknownFields().length);
            if (unknown != 0) return unknown;
            int distance = Double.compare(a.getDistanceKm(), b.getDistanceKm());
            if (distance != 0) return distance;
        }
        if ("DISTANCE".equals(sortBy)) {
            int cmp = Double.compare(a.getDistanceKm(), b.getDistanceKm());
            if (cmp != 0) {
                return cmp;
            }
        }
        if ("PRICE".equals(sortBy)) {
            int known = Boolean.compare(b.isPriceKnown(), a.isPriceKnown());
            if (known != 0) return known;
            if (a.isPriceKnown()) {
                int price = Double.compare(a.getMinPriceRM(), b.getMinPriceRM());
                if (price != 0) return price;
            }
        }
        if ("RATING".equals(sortBy)) {
            if (a.getRating() == null && b.getRating() != null) return 1;
            if (a.getRating() != null && b.getRating() == null) return -1;
            if (a.getRating() != null) {
                int rating = Double.compare(b.getRating(), a.getRating());
                if (rating != 0) return rating;
            }
        }
        if ("BEST_BUDGET_MATCH".equals(sortBy)) {
            int tier = Integer.compare(budgetPriority(b.getBudgetMatch()), budgetPriority(a.getBudgetMatch()));
            if (tier != 0) return tier;
            double aRatio = a.getAffordabilityPercent() == null ? -1 : a.getAffordabilityPercent();
            double bRatio = b.getAffordabilityPercent() == null ? -1 : b.getAffordabilityPercent();
            int ratio = Double.compare(bRatio, aRatio);
            if (ratio != 0) return ratio;
            int count = Integer.compare(b.getAffordableCount(), a.getAffordableCount());
            if (count != 0) return count;
            int evidence = Integer.compare(evidencePriority(b.getBudgetEvidence()),
                    evidencePriority(a.getBudgetEvidence()));
            if (evidence != 0) return evidence;
            int certainty = Boolean.compare("CONFIRMED".equals(b.getBudgetCertainty()),
                    "CONFIRMED".equals(a.getBudgetCertainty()));
            if (certainty != 0) return certainty;
            int distance = Double.compare(a.getDistanceKm(), b.getDistanceKm());
            if (distance != 0) return distance;
        }
        int cmp = a.getName().toLowerCase().compareTo(b.getName().toLowerCase());
        if (cmp != 0) {
            return cmp;
        }
        return a.getRestaurantId().compareTo(b.getRestaurantId());
    }

    private static int budgetPriority(String outcome) {
        return switch (outcome) {
            case "FULL_MATCH" -> 5;
            case "STRONG_MATCH" -> 4;
            case "LIMITED_MATCH" -> 3;
            case "AFFORDABLE_OPTION_FOUND" -> 2;
            case "UNKNOWN" -> 1;
            default -> 0;
        };
    }

    private static int evidencePriority(String evidence) {
        return switch (evidence) {
            case "COMPLETE_MENU" -> 3;
            case "PARTIAL_MENU" -> 2;
            case "RANGE_ONLY" -> 1;
            default -> 0;
        };
    }
}
