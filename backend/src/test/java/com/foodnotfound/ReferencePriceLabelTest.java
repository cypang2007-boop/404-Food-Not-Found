package com.foodnotfound;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.foodnotfound.model.RestaurantMatch;
import com.foodnotfound.model.SearchCriteria;
import com.foodnotfound.search.BudgetFilter;
import com.foodnotfound.search.MatchStatus;
import com.foodnotfound.search.PriceBandFilter;
import com.foodnotfound.search.SearchContext;
import com.foodnotfound.service.EnrichmentService;
import com.foodnotfound.service.RestaurantManager;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;

/** Verify display labels through search and the real staging loaders. */
class ReferencePriceLabelTest {
    private static final String[] BASES = {
        "REF_SPEND_PER_PERSON", "REF_DIRECTORY_BRACKET", "REF_DELIVERY_MENU",
        "REF_DINE_IN_MENU_SAMPLE", "REF_BRAND_MENU", "REF_DRINK_DESSERT_BAKERY"
    };

    @TempDir Path directory;

    @Test
    void usesCachedDisplayNameAndBothFallbacks() throws IOException {
        Fixture.referencePoints(directory);
        Path zones = directory.resolve("destination_zones.txt");
        Files.writeString(zones, "#schema=zones.v1\nZONE|Z001|Fixture\\p Garden\nEND\n"
                + "ZONE|Z99|Unknown\nEND\n");
        Fixture.restaurantsFile(directory, row(1, "Z001", null, 0, 0),
                row(2, "Z99", null, 0, 0), row(3, "Z404", null, 0, 0));
        RestaurantManager manager = load();
        Files.writeString(zones, "#schema=zones.v1\nZONE|Z001|Changed\nEND\n");
        RestaurantMatch[] matches = manager.search(new SearchCriteria()).getResults();
        assertEquals("Fixture| Garden", match(matches, "R00001").getZoneName());
        assertEquals("", match(matches, "R00002").getZoneName());
        assertEquals("Z404", match(matches, "R00003").getZoneName());
        assertFalse(match(matches, "R00002").isPriceIsReference());
    }

    @Test
    void qualifiesEveryBasisAndKeepsReferenceFlagInCopiesAndJson() throws Exception {
        Fixture.referencePoints(directory);
        String[] rows = new String[8];
        for (int i = 0; i < BASES.length; i++) {
            rows[i] = row(i + 1, "Z99", BASES[i], 1, 20);
        }
        rows[6] = row(7, "Z99", "LEGACY", 3.50, 20);
        rows[7] = row(8, "Z99", BASES[1], 5, 20);
        Fixture.restaurantsFile(directory, rows);
        RestaurantMatch[] matches = load().search(new SearchCriteria()).getResults();
        String[] expected = {
            "≈ RM1–20 per person (reported spend, not verified)",
            "≈ under RM20 per person (directory estimate)",
            "≈ RM1–20 (delivery prices, not dine-in)",
            "≈ RM1–20 (sampled menu items, not verified)",
            "≈ RM1–20 (chain reference)",
            "≈ RM1–20 (drinks/desserts/bakery items)",
            "≈ RM3.5–20 (unverified estimate)",
            "≈ RM5–20 per person (directory estimate)"
        };
        for (int i = 0; i < expected.length; i++) {
            RestaurantMatch result = match(matches, String.format("R%05d", i + 1));
            assertEquals(expected[i], result.getPriceLabel());
            assertTrue(new RestaurantMatch(result).isPriceIsReference());
            assertTrue(new ObjectMapper().valueToTree(result).get("priceIsReference").asBoolean());
        }
    }

    @Test
    void mealEvidenceRetainsCurrentLabelAndIsNotReference() throws IOException {
        Fixture.referencePoints(directory);
        Fixture.restaurantsFile(directory, row(1, "Z99", BASES[0], 1, 20));
        Fixture.write(directory.resolve("menus.txt"), "#schema=menus.v2|source=test",
                "restaurantId|priceBasis|minRM|maxRM|minItemName|maxItemName|rangeScope|sourceType|sourceRef|checkedAt|checkedBy",
                "R00001|MEAL|8.00|22.00|chicken rice|chicken chop|PARTIAL_ITEMS_RANGE|IN_PERSON|r|2026-12-01|T");
        RestaurantManager manager = load();
        EnrichmentService enrichment = new EnrichmentService(manager);
        ReflectionTestUtils.setField(enrichment, "dataDir", directory.toString());
        ReflectionTestUtils.setField(enrichment, "mediaDir", directory.toString());
        enrichment.load();
        manager.setEnrichmentService(enrichment);
        RestaurantMatch result = match(manager.search(new SearchCriteria()).getResults(), "R00001");
        assertEquals("RM 8.0–22.0", result.getPriceLabel());
        assertFalse(result.isPriceIsReference());
    }

    @Test
    void referenceRangeDoesNotQualifyForBandsOrStrictBudget() throws IOException {
        Fixture.referencePoints(directory);
        Fixture.restaurantsFile(directory, row(1, "Z99", BASES[1], 1, 20));
        RestaurantManager manager = load();
        var outlet = manager.getById("R00001");
        var context = new SearchContext(new EnrichmentService(null), null);
        var strict = new BudgetFilter(2000, true);
        assertTrue(strict.isHard(context));
        assertEquals(MatchStatus.UNKNOWN, strict.evaluate(outlet, context));
        assertEquals("UNKNOWN", context.getLastBudget().budgetMatch);
        assertEquals(MatchStatus.UNKNOWN, mealBands().evaluate(outlet, context));
        assertArrayEquals(new String[] {"PX"}, outlet.getPriceBandIds());
    }

    @Test
    @EnabledIfSystemProperty(named = "reference.staging", matches = ".+")
    void checksEveryStagedReferenceAndPrintsSevenExamples() throws IOException {
        Path staged = Path.of(System.getProperty("reference.staging"));
        Files.copy(staged.resolve("price/restaurants_candidate.txt"), directory.resolve("restaurants.txt"));
        Files.copy(staged.resolve("geo/destination_zones.txt"), directory.resolve("destination_zones.txt"));
        Files.copy(Path.of("../data/reference_points.txt"), directory.resolve("reference_points.txt"));
        RestaurantManager manager = load();
        assertEquals(2248, manager.getRestaurantCount());
        assertEquals(0, manager.getLoadStats().skippedRows);
        var bands = mealBands();
        var context = new SearchContext(new EnrichmentService(null), null);
        RestaurantMatch[] samples = new RestaurantMatch[BASES.length];
        RestaurantMatch smallNonBracket = null;
        int references = 0;
        for (int i = 0; i < manager.getRestaurantCount(); i++) {
            var row = manager.getByIdAt(i);
            if (!row.isPriceKnown()) continue;
            RestaurantMatch result = ReflectionTestUtils.invokeMethod(manager, "toMatch", row, 0.0, "");
            assertNotNull(result);
            assertTrue(result.isPriceIsReference());
            assertTrue(result.getPriceLabel().startsWith("≈"), row.getRestaurantId());
            assertArrayEquals(new String[] {"PX"}, result.getPriceBandIds());
            assertEquals(MatchStatus.UNKNOWN, bands.evaluate(row, context), row.getRestaurantId());
            assertFalse(result.getZoneName().isBlank());
            assertNotEquals(result.getZoneId(), result.getZoneName());
            references++;
            String basis = row.getPriceBasis();
            if (smallNonBracket == null && row.getMinPriceRM() <= 2 && !BASES[1].equals(basis)) {
                smallNonBracket = result;
            } else {
                for (int j = 0; j < BASES.length; j++) {
                    if (samples[j] == null && BASES[j].equals(basis)) samples[j] = result;
                }
            }
        }
        assertEquals(997, references);
        for (int i = 0; i < samples.length; i++) printSample(BASES[i], samples[i]);
        printSample("MIN_LE_2_NON_BRACKET", smallNonBracket);
    }

    private RestaurantManager load() {
        RestaurantManager manager = new RestaurantManager();
        manager.setDataDir(directory.toString());
        manager.load();
        assertTrue(manager.isDatasetAvailable(), () -> manager.getLoadStats().skipReasons[0]);
        return manager;
    }

    private static RestaurantMatch match(RestaurantMatch[] matches, String id) {
        for (RestaurantMatch result : matches) {
            if (id.equals(result.getRestaurantId())) return result;
        }
        throw new AssertionError("Missing " + id);
    }

    private static String row(int id, String zone, String basis, double min, double max) {
        String[] fields = Fixture.ROW_TEMPLATE.split("\\|", -1);
        fields[0] = String.format("R%05d", id);
        fields[11] = zone;
        if (basis != null) {
            fields[19] = "true";
            fields[20] = Double.toString(min);
            fields[21] = Double.toString(max);
            fields[22] = basis;
        }
        return String.join("|", fields);
    }

    private static PriceBandFilter mealBands() {
        return new PriceBandFilter(new String[] {"P1", "P2", "P3", "P4", "P5"});
    }

    private static void printSample(String basis, RestaurantMatch result) {
        assertNotNull(result, basis);
        System.out.printf("REFERENCE_SAMPLE | %s | %s | %s | %s%n",
                basis, result.getRestaurantId(), result.getZoneName(), result.getPriceLabel());
    }
}

