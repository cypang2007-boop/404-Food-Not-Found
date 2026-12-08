package com.foodnotfound.controller;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.foodnotfound.exception.InvalidPreferenceException;
import com.foodnotfound.exception.RestaurantNotFoundException;
import com.foodnotfound.model.EnrichmentSummary;
import com.foodnotfound.model.CatalogRestaurant;
import com.foodnotfound.model.RestaurantMatch;
import com.foodnotfound.model.SearchCriteria;
import com.foodnotfound.model.SearchResult;
import com.foodnotfound.service.ClusterLookup;
import com.foodnotfound.io.RestaurantFileManager;
import com.foodnotfound.model.DatasetInfo;
import com.foodnotfound.model.CatalogErrorResponse;
import com.foodnotfound.model.NearestGateRequest;
import com.foodnotfound.model.NearestGateResponse;
import com.foodnotfound.model.ReferenceLists;

import jakarta.annotation.PostConstruct;

/**
 * Member 2 REST endpoints (plan Section 19, Phase 4 subset). Every response
 * uses array-shaped DTOs (master rule 2: no Collections in the contract);
 * errors use the { errorCode, field, message } shape with 400 / 404 / 503.
 *
 * The dataset is loaded once at startup; a load failure leaves the endpoints
 * answering 503 DATASET_UNAVAILABLE (never a crash loop). Coordinates are
 * never logged.
 */
@RestController
public class CatalogController {

    private final com.foodnotfound.service.CatalogManager manager;
    private final com.foodnotfound.service.EnrichmentService enrichmentService;

    @Value("${app.data-dir:../data}")
    private String dataDir;

    public CatalogController(com.foodnotfound.service.CatalogManager m,
                                com.foodnotfound.service.EnrichmentService e) {
        this.manager = m;
        this.enrichmentService = e;
    }

    /** Load the dataset once at startup (Phase 4 §5), then enrichment. */
    @PostConstruct
    void startup() {
        manager.setDataDir(dataDir);
        manager.load();
        enrichmentService.load();
        manager.setEnrichmentService(enrichmentService);
    }

    // ---- search and detail ----

    /**
     * V1 search. Every supplied filter must MATCH exactly (NAME_INFERRED
     * never satisfies an exact filter); results are stable-sorted and paged.
     */
    @PostMapping("/api/catalog/restaurants/search")
    public SearchResult search(@RequestBody SearchCriteria criteria) {
        return manager.search(criteria);
    }

    /**
     * One outlet by its permanent id with its enrichment block (plan §8);
     * a miss answers 404 JSON.
     */
    @GetMapping("/api/catalog/restaurants/{id}")
    public RestaurantDetailResponse getById(@PathVariable String id) {
        CatalogRestaurant restaurant = manager.getById(id);
        EnrichmentSummary enrichment = enrichmentService.enrichmentFor(id);
        return new RestaurantDetailResponse(restaurant, enrichment, manager.detailDisplay(restaurant, enrichment),
                manager.getClusters());
    }

    /** Detail response with the stored row, joined enrichment and display fields. */
    public static class RestaurantDetailResponse {
        private final CatalogRestaurant restaurant;
        private final EnrichmentSummary enrichment;
        private final RestaurantMatch display;
        private final ClusterLookup clusters;

        RestaurantDetailResponse(CatalogRestaurant restaurant,
                                 EnrichmentSummary enrichment, RestaurantMatch display, ClusterLookup clusters) {
            this.restaurant = restaurant;
            this.enrichment = enrichment;
            this.display = display;
            this.clusters = clusters;
        }

        @com.fasterxml.jackson.annotation.JsonUnwrapped
        public CatalogRestaurant getRestaurant() { return restaurant; }
        public EnrichmentSummary getEnrichment() { return enrichment; }
        public String getZoneName() { return display.getZoneName(); }
        public String getPriceLabel() { return display.getPriceLabel(); }
        public boolean isPriceIsReference() { return display.isPriceIsReference(); }
        public String getClusterId() { return clusters.getClusterId(restaurant.getRestaurantId()); }
        public String getClusterStatus() { return clusters.getClusterStatus(restaurant.getRestaurantId()); }
        public String getClusterDatasetVersion() { return clusters.datasetVersion(); }
        public EnrichmentSummary.ContactBlock[] getContacts() { return enrichment.getContacts(); }
        public String getStorefrontPhoto() {
            EnrichmentSummary.StorefrontBlock photo = enrichment.getStorefront();
            return photo == null ? null : photo.url;
        }
    }

    /** The price-band table so the frontend never hard-codes boundaries. */
    @GetMapping("/api/price-bands")
    public ResponseEntity<Object> priceBands() {
        String[][] table = com.foodnotfound.service.PriceBandClassifier.bandTable();
        String[] ids = new String[table.length];
        String[] labels = new String[table.length];
        String[] intervals = new String[table.length];
        for (int i = 0; i < table.length; i++) {
            ids[i] = table[i][0];
            labels[i] = table[i][1];
            intervals[i] = table[i][2];
        }
        return ResponseEntity.ok(
                new com.foodnotfound.model.ReferenceLists(ids, labels, intervals, new String[0]));
    }

    /** Browse by zone and/or category with paging (simple AND filter). */
    @GetMapping("/api/catalog/restaurants")
    public SearchResult browse(@RequestParam(required = false) String zoneId,
                               @RequestParam(required = false) String categoryId,
                               @RequestParam(defaultValue = "1") int page,
                               @RequestParam(defaultValue = "20") int pageSize) {
        SearchCriteria criteria = new SearchCriteria();
        criteria.setOriginMode("ALL_ORIGINS");
        criteria.setZoneId(zoneId);
        if (categoryId != null && !categoryId.isEmpty()) {
            criteria.setCategoryIds(new String[] {categoryId});
        }
        criteria.setSortBy("NAME");
        criteria.setPage(Math.max(page, 1));
        criteria.setPageSize(Math.min(Math.max(pageSize, 1), 50));
        return manager.search(criteria);
    }

    // ---- dataset info and reference data ----

    /** Dataset status: schema, counts, evidence coverage, attribution. */
    @GetMapping("/api/dataset/info")
    public ResponseEntity<Object> datasetInfo() {
        if (!manager.isDatasetAvailable()) {
            return unavailable();
        }
        RestaurantFileManager.LoadStats stats = manager.getLoadStats();
        DatasetInfo info = new DatasetInfo();
        info.setSchema("restaurants.v2");
        info.setRowCount(manager.getRestaurantCount());
        ClusterLookup clusters = manager.getClusters();
        info.setClusterCount(clusters.clusterCount());
        info.setClusterAssignedCount(clusters.assignedCount());
        info.setClusterDatasetVersion(clusters.datasetVersion());
        info.setSkippedCount(stats.skippedRows);
        String[] reasons = new String[stats.skipReasonCount];
        System.arraycopy(stats.skipReasons, 0, reasons, 0, stats.skipReasonCount);
        info.setSkipReasons(reasons);
        info.setUngradedEvidenceRows(stats.ungradedEvidenceRows);
        info.setUngradedCategoryRows(stats.ungradedCategoryRows);
        info.setUngradedCuisineRows(stats.ungradedCuisineRows);
        info.setUngradedDishRows(stats.ungradedDishRows);
        info.setUngradedMealRows(stats.ungradedMealRows);
        info.setEvidenceMisalignedRows(stats.evidenceMisalignedRows);
        info.setDishEvidenceRows(stats.rowsWithDishEvidence);
        info.setMealEvidenceRows(stats.rowsWithMealEvidence);
        // Enrichment coverage (all 0 today: the files are header-only).
        com.foodnotfound.io.EnrichmentFileManager.EnrichmentStats es =
                enrichmentService.getStats();
        info.setEnrichmentLoadReport(es);
        info.setEnrichmentPriceItems(es.priceItemsLoaded);
        info.setEnrichmentPriceProfiles(es.priceProfilesLoaded);
        info.setEnrichmentHalalRows(es.halalRowsLoaded);
        info.setEnrichmentMenuAssets(es.menuAssetsLoaded);
        info.setEnrichmentStorefrontPhotos(es.storefrontPhotosLoaded);
        info.setEnrichmentContacts(es.contactsLoaded);
        info.setEnrichmentSocialRows(es.socialRowsLoaded);
        info.setEnrichmentDeliveryRows(es.deliveryRowsLoaded);
        info.setEnrichmentMenuRanges(es.menuRangesLoaded);
        info.setEnrichmentOrphans(es.totalOrphans);
        info.setEnrichmentPriceConflicts(es.priceConflicts);
        info.setAttribution("Restaurant data © OpenStreetMap contributors, ODbL");
        info.setGeometryStatus("OSM_SUPPORTED");
        return ResponseEntity.ok(info);
    }

    /** The browsing categories from food_categories.txt. */
    @GetMapping("/api/food-categories")
    public ResponseEntity<Object> foodCategories() {
        File file = new File(dataDir, "food_categories.txt");
        if (!file.exists() || !file.canRead()) {
            return unavailable();
        }
        String[][] rows = new String[32][];
        int n = 0;
        try (BufferedReader r = new BufferedReader(new FileReader(file, java.nio.charset.StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null && n < rows.length) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#") || line.startsWith("categoryId")) {
                    continue;
                }
                String[] f = line.split("\\|", -1);
                if (f.length >= 4) {
                    rows[n++] = f;
                }
            }
        } catch (IOException e) {
            return unavailable();
        }
        String[] ids = new String[n];
        String[] fullLabels = new String[n];
        String[] shortLabels = new String[n];
        String[] types = new String[n];
        for (int i = 0; i < n; i++) {
            ids[i] = rows[i][0];
            fullLabels[i] = rows[i][1];
            shortLabels[i] = rows[i][2];
            types[i] = rows[i][3];
        }
        // Array shape: ids, then the three label lists in a fixed order.
        return ResponseEntity.ok(new ReferenceLists(ids, fullLabels, shortLabels, types));
    }

    /**
     * Destination zones from destination_zones.txt. Z99 (unknown) is never
     * offered as a carpool choice; carpoolAreaName is null unless present.
     */
    @GetMapping("/api/destination-zones")
    public ResponseEntity<Object> destinationZones() {
        File file = new File(dataDir, "destination_zones.txt");
        String[][] found = new String[32][];
        int n = 0;
        if (file.exists() && file.canRead()) {
            try (BufferedReader r = new BufferedReader(new FileReader(file, java.nio.charset.StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    line = line.trim();
                    if (line.startsWith("ZONE|")) {
                        String[] f = line.split("\\|", -1);
                        if (f.length >= 3) {
                            if (n == found.length) {
                                String[][] larger = new String[found.length * 2][];
                                System.arraycopy(found, 0, larger, 0, n);
                                found = larger;
                            }
                            found[n++] = f;
                        }
                    }
                }
            } catch (IOException e) {
                return unavailable();
            }
        }
        // Keep every zone except Z99 (unknown zones are not carpool choices).
        int kept = 0;
        for (int i = 0; i < n; i++) {
            if (!"Z99".equals(found[i][1])) {
                kept++;
            }
        }
        String[] zoneIds = new String[kept];
        String[] names = new String[kept];
        String[] carpoolNames = new String[kept];
        int k = 0;
        for (int i = 0; i < n; i++) {
            if ("Z99".equals(found[i][1])) {
                continue;
            }
            zoneIds[k] = found[i][1];
            names[k] = found[i][2];
            carpoolNames[k] = zoneCarpoolName(found[i]);
            k++;
        }
        return ResponseEntity.ok(new ReferenceLists(zoneIds, names, carpoolNames, new String[0]));
    }

    /** carpoolAreaName=... in the ZONE header, else null. */
    private static String zoneCarpoolName(String[] fields) {
        for (int i = 3; i < fields.length; i++) {
            if (fields[i].startsWith("carpoolAreaName=")) {
                String v = fields[i].substring("carpoolAreaName=".length()).trim();
                return v.isEmpty() ? null : v;
            }
        }
        return null;
    }

    /** Enabled origins (id, name, type, accessNote) as parallel arrays. */
    @GetMapping("/api/origins")
    public ResponseEntity<Object> origins() {
        com.foodnotfound.model.ReferencePoint[] origins = manager.getOrigins();
        String[] ids = new String[origins.length];
        String[] names = new String[origins.length];
        String[] types = new String[origins.length];
        String[] accessNotes = new String[origins.length];
        for (int i = 0; i < origins.length; i++) {
            ids[i] = origins[i].getOriginId();
            names[i] = origins[i].getName();
            types[i] = origins[i].getType();
            accessNotes[i] = origins[i].getAccessNote();
        }
        return ResponseEntity.ok(new ReferenceLists(ids, names, types, accessNotes));
    }

    /** Nearest-origin suggestion from transient consented coordinates. */
    @PostMapping("/api/origin/nearest-gate")
    public ResponseEntity<Object> nearestGate(@RequestBody NearestGateRequest body) {
        if (body == null) {
            return bad("INVALID_PREFERENCE", "lat/lon", "lat and lon are required");
        }
        if (body.getLat() < -90 || body.getLat() > 90
                || body.getLon() < -180 || body.getLon() > 180) {
            return bad("INVALID_PREFERENCE", "lat/lon",
                    "lat must be in [-90,90] and lon in [-180,180]");
        }
        com.foodnotfound.service.ReferencePointService.NearestOriginResult r =
                manager.nearestOrigin(body.getLat(), body.getLon(), body.getAccuracyM());
        NearestGateResponse out = new NearestGateResponse();
        out.setSuggestedOriginId(r.suggestedOriginId);
        out.setSuggestedName(r.suggestedName);
        out.setDistanceKm(r.distanceKm);
        out.setUncertain(r.uncertain);
        out.setFarFromCampus(r.farFromCampus);
        out.setAlternativeIds(r.alternativeIds);
        out.setAlternativeDistanceKm(r.alternativeDistanceKm);
        return ResponseEntity.ok(out);
    }

    // ---- error handling (plan Section 19 shapes) ----

    /** 400 with errorCode/field/message for invalid search input. */
    @ExceptionHandler(InvalidPreferenceException.class)
    public ResponseEntity<Object> invalidPreference(InvalidPreferenceException e) {
        return bad(e.getErrorCode(), e.getField(), e.getMessage());
    }

    /** 404 with errorCode/message for an unknown restaurantId. */
    @ExceptionHandler(RestaurantNotFoundException.class)
    public ResponseEntity<Object> notFound(RestaurantNotFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new CatalogErrorResponse("RESTAURANT_NOT_FOUND", "restaurantId", e.getMessage()));
    }

    private static ResponseEntity<Object> bad(String code, String field, String message) {
        return ResponseEntity.badRequest().body(new CatalogErrorResponse(code, field, message));
    }

    private static ResponseEntity<Object> unavailable() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(new CatalogErrorResponse("DATASET_UNAVAILABLE", "", "Restaurant dataset is not loaded"));
    }
}
