package com.foodnotfound;

import java.io.IOException;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.foodnotfound.exception.InvalidPreferenceException;
import com.foodnotfound.exception.RestaurantNotFoundException;
import com.foodnotfound.model.Restaurant;
import com.foodnotfound.model.RestaurantMatch;
import com.foodnotfound.model.SearchCriteria;
import com.foodnotfound.model.SearchResult;
import com.foodnotfound.service.RestaurantManager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Phase 4 tests for the manager: load, index and the V1 search rules. */
class RestaurantManagerTest {

    @TempDir
    Path dir;

    private RestaurantManager manager;

    @BeforeEach
    void setup() throws IOException {
        Fixture.referencePoints(dir);
        manager = new RestaurantManager();
        manager.setDataDir(dir.toString());
    }

    // ---- load and index ----

    @Test
    void loadCountAndAvailability() throws IOException {
        Fixture.restaurantsFile(dir, Fixture.ROW_TEMPLATE,
                Fixture.row("R00002", 3.1000, 101.6000, "Thai", "OSM_TAG_SUPPORTED",
                        "C05", "OSM_TAG_SUPPORTED", "Z99", "ACTIVE", "AUTO"));
        manager.load();
        assertTrue(manager.isDatasetAvailable());
        assertEquals(2, manager.getRestaurantCount());
        assertEquals(0, manager.getLoadStats().skippedRows);
    }

    @Test
    void getByIdHitAndMiss() throws IOException {
        Fixture.restaurantsFile(dir, Fixture.ROW_TEMPLATE);
        manager.load();
        Restaurant r = manager.getById("R00001");
        assertEquals("Test Kitchen", r.getName());
        assertThrows(RestaurantNotFoundException.class, () -> manager.getById("R99999"));
    }

    @Test
    void duplicateIdRejectedAndCounted() throws IOException {
        Fixture.restaurantsFile(dir, Fixture.ROW_TEMPLATE, Fixture.ROW_TEMPLATE);
        manager.load();
        assertEquals(1, manager.getRestaurantCount(), "the duplicate is kept out");
        assertEquals(1, manager.getLoadStats().skippedRows);
        assertTrue(manager.getLoadStats().skipReasons[0].contains("duplicate"));
    }

    @Test
    void growthBeyondInitialCapacityKeepsAllRows() throws IOException {
        // More rows than one growth step: 60 fictional outlets.
        String[] rows = new String[60];
        for (int i = 0; i < rows.length; i++) {
            rows[i] = Fixture.row(String.format("R%05d", i + 1), 3.1000, 101.6000,
                    "Malaysian", "OSM_TAG_SUPPORTED", "C01", "OSM_TAG_SUPPORTED",
                    "Z99", "ACTIVE", "AUTO");
        }
        Fixture.restaurantsFile(dir, rows);
        manager.load();
        assertEquals(60, manager.getRestaurantCount());
        // First and last IDs are findable through the sorted index.
        assertEquals(String.format("R%05d", 1), manager.getById("R00001").getRestaurantId());
        assertEquals(String.format("R%05d", 60), manager.getById("R00060").getRestaurantId());
    }

    @Test
    void loadFailureLeavesDatasetUnavailable(@TempDir Path emptyDir) throws IOException {
        manager.setDataDir(emptyDir.toString());
        manager.load();
        assertEquals(false, manager.isDatasetAvailable());
        // And a search on the unavailable dataset throws DATASET_UNAVAILABLE.
        SearchCriteria criteria = new SearchCriteria();
        InvalidPreferenceException e = assertThrows(InvalidPreferenceException.class,
                () -> manager.search(criteria));
        assertEquals("DATASET_UNAVAILABLE", e.getErrorCode());
    }

    // ---- search rules ----

    private void loadTwoOutlets() throws IOException {
        // One tag-supported Japanese outlet near T01, one name-inferred only,
        // plus a far outlet for the distance check.
        Fixture.restaurantsFile(dir,
                Fixture.row("R00001", 3.1005, 101.6005, "Japanese", "OSM_TAG_SUPPORTED",
                        "C05", "OSM_TAG_SUPPORTED", "Z99", "ACTIVE", "AUTO"),
                // NAME_INFERRED cuisine: never satisfies an exact filter.
                Fixture.row("R00002", 3.1010, 101.6010, "Sushi Place", "NAME_INFERRED",
                        "C05", "NAME_INFERRED", "Z99", "ACTIVE", "AUTO"),
                // Outside every origin's 5 km circle.
                Fixture.row("R00003", 3.5000, 102.0000, "Japanese", "OSM_TAG_SUPPORTED",
                        "C05", "OSM_TAG_SUPPORTED", "Z99", "ACTIVE", "AUTO"));
        manager.load();
    }

    @Test
    void cuisineMatchWithTagEvidence() throws IOException {
        loadTwoOutlets();
        SearchCriteria criteria = new SearchCriteria();
        criteria.setCuisines(new String[] {"Japanese"});
        criteria.setSortBy("DISTANCE");
        SearchResult result = manager.search(criteria);
        assertEquals(1, result.getExactCount(), "only the tag-supported outlet matches");
        assertEquals("R00001", result.getResults()[0].getRestaurantId());
    }

    @Test
    void nameInferredOnlyOutletNotReturned() throws IOException {
        loadTwoOutlets();
        SearchCriteria criteria = new SearchCriteria();
        criteria.setCuisines(new String[] {"Japanese"});
        SearchResult result = manager.search(criteria);
        for (int i = 0; i < result.getResults().length; i++) {
            assertNotEquals("R00002", result.getResults()[i].getRestaurantId(),
                    "NAME_INFERRED never satisfies an exact filter");
        }
    }

    @Test
    void categoryMatch() throws IOException {
        loadTwoOutlets();
        SearchCriteria criteria = new SearchCriteria();
        criteria.setCategoryIds(new String[] {"C05"});
        criteria.setCuisines(new String[] {"Japanese"});
        SearchResult result = manager.search(criteria);
        assertEquals(1, result.getExactCount());
    }

    @Test
    void budgetStubReturnsFilterUnavailableAndOrdinarySearchStillWorks() throws IOException {
        loadTwoOutlets();
        SearchCriteria budget = new SearchCriteria();
        budget.setMaxBudgetRM(15.0);
        InvalidPreferenceException unavailable = assertThrows(InvalidPreferenceException.class,
                () -> manager.search(budget));
        assertEquals("FILTER_NOT_AVAILABLE", unavailable.getErrorCode());
        assertEquals(2, manager.search(new SearchCriteria()).getExactCount());
    }

    @Test
    void strictBudgetKeepsUnknownChargesInSeparateGroup() throws IOException {
        Fixture.restaurantsFile(dir, Fixture.ROW_TEMPLATE);
        manager.load();
        java.nio.file.Files.writeString(dir.resolve("price_items.txt"),
                "#schema=price_items.v1|source=test\n"
                + "itemId|restaurantId|dishId|dishName|dishType|mealType|variantLabel|portionClass|portionEvidence|servesPeople|priceSen|isPromo|promoUntil|scope|scopeNote|sourceType|sourceRef|menuAssetId|checkedAt|checkedBy\n"
                + "I1|R00001|D1|Dish||MAIN||STANDARD_SINGLE|LABELLED_ON_MENU||1400|N||OUTLET||MENU|||2026-12-01|T\n");
        java.nio.file.Files.writeString(dir.resolve("price_profile.txt"),
                "#schema=price_profile.v1|source=test\n"
                + "restaurantId|priceCompleteness|serviceChargeMode|serviceChargePct|taxMode|taxPct|sourceRef|checkedAt|checkedBy|note\n"
                + "R00001|COMPLETE_MENU|UNKNOWN||UNKNOWN||ref|2026-12-01|T|\n");
        com.foodnotfound.service.EnrichmentService enrichment =
                new com.foodnotfound.service.EnrichmentService(manager);
        org.springframework.test.util.ReflectionTestUtils.setField(enrichment, "dataDir", dir.toString());
        org.springframework.test.util.ReflectionTestUtils.setField(enrichment, "mediaDir", dir.toString());
        enrichment.load();
        manager.setEnrichmentService(enrichment);
        manager.setBudgetDecisions(new com.foodnotfound.search.BudgetEvaluatorFixtureTest.ReferenceDecisions());
        SearchCriteria criteria = new SearchCriteria();
        criteria.setMaxBudgetRM(15.0);
        criteria.setStrictBudget(true);
        SearchResult result = manager.search(criteria);
        assertEquals(0, result.getExactCount());
        assertEquals(1, result.getUnconfirmedAlternatives().length);
        assertEquals("R00001", result.getUnconfirmedAlternatives()[0].getRestaurantId());
        criteria.setRequireConfirmedCharges(true);
        assertEquals(0, manager.search(criteria).getUnconfirmedAlternatives().length);
    }

    @Test
    void unknownHalalCannotSatisfyHardFilterOrEnterAlternatives() throws IOException {
        loadTwoOutlets();
        SearchCriteria criteria = new SearchCriteria();
        criteria.setHalalFilter("CERTIFIED_ONLY");
        criteria.setAllowSoftRelaxation(true);
        SearchResult result = manager.search(criteria);
        assertEquals(0, result.getExactCount());
        assertEquals(0, result.getCloseCount());
        assertEquals(0, result.getAlternativeCount());
    }

    @Test
    void inferredCuisineIsLabelledAlternativeAndZoneRelaxationIsExplicit() throws IOException {
        loadTwoOutlets();
        SearchCriteria cuisine = new SearchCriteria();
        cuisine.setCuisines(new String[] {"Japanese"});
        SearchResult result = manager.search(cuisine);
        assertEquals(1, result.getExactCount());
        assertEquals("R00002", result.getAlternatives()[0].getRestaurantId());
        assertEquals("ALTERNATIVE", result.getAlternatives()[0].getLabel());
        SearchCriteria zone = new SearchCriteria();
        zone.setZoneId("Z_SS2");
        zone.setAllowSoftRelaxation(true);
        SearchResult relaxed = manager.search(zone);
        assertEquals(0, relaxed.getExactCount());
        assertEquals(2, relaxed.getCloseCount());
        assertEquals("CLOSE_MATCH", relaxed.getCloseMatches()[0].getLabel());
    }

    @Test
    void ratingSortCapsProviderLookupsAndReportsIncompleteCoverage() throws IOException {
        String[] rows = new String[35];
        for (int i = 0; i < rows.length; i++) {
            rows[i] = Fixture.row(String.format("R%05d", i + 1), 3.1005, 101.6005,
                    "Japanese", "OSM_TAG_SUPPORTED", "C05", "OSM_TAG_SUPPORTED",
                    "Z99", "ACTIVE", "AUTO");
        }
        Fixture.restaurantsFile(dir, rows);
        manager.load();
        final int[] calls = {0};
        manager.setRatingProvider(new com.foodnotfound.search.RatingProvider() {
            @Override public RatingInfo getRating(String id, String source) {
                calls[0]++;
                return new RatingInfo(true, 4.0, source, "2026-12-01");
            }
        });
        SearchCriteria criteria = new SearchCriteria();
        criteria.setSortBy("RATING");
        SearchResult result = manager.search(criteria);
        assertEquals(30, calls[0]);
        assertEquals(false, result.isRatingCoverageComplete());
        assertEquals(35, result.getExactCount());
    }

    @Test
    void priceSortPlacesEvidencedAmountsBeforeUnknowns() throws IOException {
        String known = Fixture.row("R00001", 3.1005, 101.6005, "Japanese", "OSM_TAG_SUPPORTED",
                "C05", "OSM_TAG_SUPPORTED", "Z99", "ACTIVE", "AUTO");
        String[] fields = known.split("\\|", -1);
        fields[19] = "true";
        fields[20] = "8.00";
        fields[21] = "18.00";
        fields[22] = "MEAL";
        fields[23] = "P1;P2;P3";
        StringBuilder priced = new StringBuilder();
        for (int i = 0; i < fields.length; i++) {
            if (i > 0) priced.append('|');
            priced.append(fields[i]);
        }
        Fixture.restaurantsFile(dir,
                Fixture.row("R00002", 3.1005, 101.6005, "Japanese", "OSM_TAG_SUPPORTED",
                        "C05", "OSM_TAG_SUPPORTED", "Z99", "ACTIVE", "AUTO"),
                priced.toString());
        manager.load();
        SearchCriteria criteria = new SearchCriteria();
        criteria.setSortBy("PRICE");
        SearchResult result = manager.search(criteria);
        assertEquals("R00001", result.getResults()[0].getRestaurantId());
        assertEquals("R00002", result.getResults()[1].getRestaurantId());
    }

    @Test
    void zoneFilterExcludesZ99AndZ99RequestRejected() throws IOException {
        loadTwoOutlets();
        // A zone filter for a real zone: no outlet is in it (all Z99) -> empty.
        SearchCriteria criteria = new SearchCriteria();
        criteria.setZoneId("Z_SS2");
        SearchResult result = manager.search(criteria);
        assertEquals(0, result.getExactCount());
        assertNotNull(result.getMessage());
        assertTrue(result.getMessage().contains("zone"), "message explains the zone gate");
        // Requesting Z99 itself is rejected outright.
        SearchCriteria bad = new SearchCriteria();
        bad.setZoneId("Z99");
        InvalidPreferenceException e = assertThrows(InvalidPreferenceException.class,
                () -> manager.search(bad));
        assertEquals("INVALID_PREFERENCE", e.getErrorCode());
        assertEquals("zoneId", e.getField());
    }

    @Test
    void radiusLargerThanOriginRadiusRejected() throws IOException {
        loadTwoOutlets();
        SearchCriteria criteria = new SearchCriteria();
        criteria.setOriginMode("SELECTED");
        criteria.setOriginId("T01");
        criteria.setRadiusKm(6.0);  // the fixture origin allows 5
        InvalidPreferenceException e = assertThrows(InvalidPreferenceException.class,
                () -> manager.search(criteria));
        assertEquals("INVALID_PREFERENCE", e.getErrorCode());
        assertEquals("radiusKm", e.getField());
    }

    @Test
    void allOriginsReportsDistanceBasis() throws IOException {
        loadTwoOutlets();
        SearchCriteria criteria = new SearchCriteria();
        criteria.setCuisines(new String[] {"Japanese"});
        SearchResult result = manager.search(criteria);
        assertEquals("T01", result.getResults()[0].getDistanceBasis(),
                "the nearest origin is reported as the distance basis");
        assertTrue(result.getResults()[0].getDistanceKm() > 0);
    }

    @Test
    void dishTypesNonEmptyThrowsFilterNotAvailable() throws IOException {
        loadTwoOutlets();
        SearchCriteria criteria = new SearchCriteria();
        criteria.setDishTypes(new String[] {"SUSHI"});
        InvalidPreferenceException e = assertThrows(InvalidPreferenceException.class,
                () -> manager.search(criteria));
        assertEquals("FILTER_NOT_AVAILABLE", e.getErrorCode());
        assertTrue(e.getMessage().contains("not collected yet"));
    }

    @Test
    void mealTypesNonEmptyThrowsFilterNotAvailable() throws IOException {
        loadTwoOutlets();
        SearchCriteria criteria = new SearchCriteria();
        criteria.setMealTypes(new String[] {"MAIN"});
        InvalidPreferenceException e = assertThrows(InvalidPreferenceException.class,
                () -> manager.search(criteria));
        assertEquals("FILTER_NOT_AVAILABLE", e.getErrorCode());
    }

    @Test
    void tieOrderingByNameThenId() throws IOException {
        // Two outlets at the same distance with the same name: id breaks the tie.
        Fixture.restaurantsFile(dir,
                Fixture.row("R00002", 3.1000, 101.6000, "Same Name", "OSM_TAG_SUPPORTED",
                        "C01", "OSM_TAG_SUPPORTED", "Z99", "ACTIVE", "AUTO"),
                Fixture.row("R00001", 3.1000, 101.6000, "Same Name", "OSM_TAG_SUPPORTED",
                        "C01", "OSM_TAG_SUPPORTED", "Z99", "ACTIVE", "AUTO"));
        manager.load();
        SearchCriteria criteria = new SearchCriteria();
        criteria.setSortBy("DISTANCE");
        SearchResult result = manager.search(criteria);
        assertEquals(2, result.getResults().length);
        assertEquals("R00001", result.getResults()[0].getRestaurantId(),
                "id breaks the tie");
        assertEquals("R00002", result.getResults()[1].getRestaurantId());
    }

    @Test
    void pagingReturnsOnePageAtATime() throws IOException {
        // 12 matching outlets, page size 5 -> 3 pages.
        String[] rows = new String[12];
        for (int i = 0; i < rows.length; i++) {
            rows[i] = Fixture.row(String.format("R%05d", i + 1), 3.1000, 101.6000,
                    "Malaysian", "OSM_TAG_SUPPORTED", "C01", "OSM_TAG_SUPPORTED",
                    "Z99", "ACTIVE", "AUTO");
        }
        Fixture.restaurantsFile(dir, rows);
        manager.load();
        SearchCriteria criteria = new SearchCriteria();
        criteria.setPageSize(5);
        SearchResult page1 = manager.search(criteria);
        assertEquals(12, page1.getExactCount());
        assertEquals(5, page1.getResults().length);
        assertEquals(3, page1.getPageCount());
        criteria.setPage(3);
        SearchResult page3 = manager.search(criteria);
        assertEquals(2, page3.getResults().length);
        criteria.setPage(4);
        SearchResult beyond = manager.search(criteria);
        assertEquals(0, beyond.getResults().length, "a page beyond the end is empty, not an error");
    }

    @Test
    void nonSearchableOutletsHidden() throws IOException {
        // NEEDS_REVIEW and MISSING_IN_SOURCE outlets never appear.
        Fixture.restaurantsFile(dir,
                Fixture.row("R00001", 3.1000, 101.6000, "Good One", "OSM_TAG_SUPPORTED",
                        "C01", "OSM_TAG_SUPPORTED", "Z99", "ACTIVE", "AUTO"),
                Fixture.row("R00002", 3.1000, 101.6000, "Under Review", "OSM_TAG_SUPPORTED",
                        "C01", "OSM_TAG_SUPPORTED", "Z99", "ACTIVE", "NEEDS_REVIEW"),
                Fixture.row("R00003", 3.1000, 101.6000, "Gone", "OSM_TAG_SUPPORTED",
                        "C01", "OSM_TAG_SUPPORTED", "Z99", "MISSING_IN_SOURCE", "AUTO"));
        manager.load();
        SearchCriteria criteria = new SearchCriteria();
        SearchResult result = manager.search(criteria);
        assertEquals(1, result.getExactCount());
        assertEquals("R00001", result.getResults()[0].getRestaurantId());
    }

    @Test
    void emptyResultMessageSeparatesNoMatchFromNoEvidence() throws IOException {
        loadTwoOutlets();
        SearchCriteria none = new SearchCriteria();
        SearchResult result = manager.search(none);
        assertNull(result.getMessage(), "with results there is no message");
        SearchCriteria zone = new SearchCriteria();
        zone.setZoneId("Z_SS2");
        SearchResult zoneResult = manager.search(zone);
        assertEquals(0, zoneResult.getExactCount());
        assertNotNull(zoneResult.getMessage());
    }

    // ---- Phase 4 Fix 1: labels via the approved R2 CardLabelBuilder rule ----

    @Test
    void nameInferredCuisineShowsLikelyNotVerifiedLabel() throws IOException {
        // A NAME_INFERRED cuisine label reads "Likely X - not verified".
        Fixture.restaurantsFile(dir,
                Fixture.row("R00001", 3.1000, 101.6000, "Sushi Place", "NAME_INFERRED",
                        "C05", "NAME_INFERRED", "Z99", "ACTIVE", "AUTO"));
        manager.load();
        RestaurantMatch[] all = searchAll();
        assertEquals(1, all.length);
        boolean found = false;
        for (int i = 0; i < all[0].getCardLabels().length; i++) {
            if (all[0].getCardLabels()[i].startsWith("Likely")) {
                found = true;
            }
        }
        assertTrue(found, "the label set carries the Likely wording: "
                + String.join(";", all[0].getCardLabels()));
    }

    @Test
    void outletWithNothingGetsExactlyRestaurantLabel() throws IOException {
        // No cuisines, dishes, meals, tags: exactly ["Restaurant"].
        String bare = "R00002|node|1002|Bare Outlet||RESTAURANT||3.1000|101.6000|NODE||Z99"
                // 13-19 empty, 20 priceKnown: value-then-pipe per field.
                + "||||||||false"
                // 21-26 price block (min/max/basis/bandIds/source/checkedAt)
                + "||||PX||"
                // 27 hours, 28 website, 29 status, 30 verification, 31 collected,
                // 32 sourceUpdatedAt
                + "|||ACTIVE|AUTO|2026-11-30|"
                // 33-37 evidence + hints (all empty)
                + "|||||";
        Fixture.restaurantsFile(dir, bare);
        manager.load();
        RestaurantMatch[] all = searchAll();
        assertEquals(1, all.length);
        assertEquals(1, all[0].getCardLabels().length);
        assertEquals("Restaurant", all[0].getCardLabels()[0]);
    }

    @Test
    void noOutletGetsMoreThanFiveLabels() throws IOException {
        // A rich outlet (2 cuisines, 2 dishes, meals, format, factual tags)
        // still shows at most 5 labels (the R2 hard cap).
        String rich = "R00003|node|1003|Rich Outlet||CAFE|Brand|3.1000|101.6000|NODE||Z99"
                // categories, primary, cuisines, raw, meals
                + "|C06;S_CAFE|C06|Coffee;Bubble tea|raw|DRINK;DESSERT"
                // dishes, factual tags
                + "|SUSHI;NOODLES|HALAL_TAGGED_OSM"
                // price block
                + "|false||||PX||"
                + "|24/7|https://x|ACTIVE|AUTO|2026-11-30|"
                + "|OSM_TAG_SUPPORTED;OSM_TAG_SUPPORTED|OSM_TAG_SUPPORTED;OSM_TAG_SUPPORTED"
                + "|||";
        Fixture.restaurantsFile(dir, rich);
        manager.load();
        RestaurantMatch[] all = searchAll();
        assertEquals(1, all.length);
        assertTrue(all[0].getCardLabels().length <= 5,
                "hard cap 5, got " + all[0].getCardLabels().length);
        // All labels distinct.
        for (int i = 0; i < all[0].getCardLabels().length; i++) {
            for (int j = i + 1; j < all[0].getCardLabels().length; j++) {
                assertNotEquals(all[0].getCardLabels()[i], all[0].getCardLabels()[j],
                        "labels distinct");
            }
        }
    }

    /** Helper: search everything and return all matches (page size max). */
    private RestaurantMatch[] searchAll() {
        SearchCriteria criteria = new SearchCriteria();
        criteria.setPageSize(50);
        SearchResult result = manager.search(criteria);
        // Page through when more than 50 match.
        int total = result.getExactCount();
        RestaurantMatch[] all = new RestaurantMatch[total];
        int n = 0;
        for (int p = 1; p <= result.getPageCount() && n < total; p++) {
            criteria.setPage(p);
            SearchResult page = manager.search(criteria);
            for (int i = 0; i < page.getResults().length && n < total; i++) {
                all[n++] = page.getResults()[i];
            }
        }
        RestaurantMatch[] exact = new RestaurantMatch[n];
        System.arraycopy(all, 0, exact, 0, n);
        return exact;
    }
}
