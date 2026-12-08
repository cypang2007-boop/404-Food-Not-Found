package com.foodnotfound;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.junit.jupiter.api.io.TempDir;
import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.foodnotfound.controller.CatalogController;
import com.foodnotfound.io.EnrichmentFileManager;
import com.foodnotfound.model.MenuItem;
import com.foodnotfound.model.PriceProfile;
import com.foodnotfound.model.RestaurantMatch;
import com.foodnotfound.model.SearchCriteria;
import com.foodnotfound.service.EnrichmentService;
import com.foodnotfound.service.CatalogManager;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.junit.jupiter.api.Assertions.*;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import org.springframework.http.MediaType;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Enrichment foundation endpoint tests: the detail endpoint returns an
 * enrichment block (UNKNOWN everywhere for an outlet with no rows),
 * /api/price-bands returns 6 rows, and /api/dataset/info carries the
 * enrichment coverage counts from the configured data files.
 */
@SpringBootTest
@AutoConfigureMockMvc
class EnrichmentEndpointTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private com.foodnotfound.controller.RestaurantController legacyController;

    @Autowired
    private CatalogController catalogController;

    @Test
    void legacyHalalMatchesCatalogEvidencePlusUnknownOnlyOsmFallback() throws Exception {
        var discoverable = legacyController.search(null).exactMatches();
        assertEquals(1034, discoverable.length);
        var catalogHalal = catalogMatches("INCLUDE_INDICATED");
        var catalogNonHalal = catalogMatches("NON_HALAL_ONLY");
        var osmOnly = new com.foodnotfound.service.RestaurantManager();
        var expectedHalal = new java.util.HashSet<String>();
        var expectedNonHalal = new java.util.HashSet<String>();
        var actualHalal = new java.util.HashSet<String>();
        var actualNonHalal = new java.util.HashSet<String>();
        int catalogHalalInScope = 0, catalogNonHalalInScope = 0;
        int fallbackHalal = 0, fallbackNonHalal = 0;
        for (var match : discoverable) {
            var outlet = match.restaurant();
            String id = outlet.getId();
            if (catalogHalal.contains(id)) {
                expectedHalal.add(id);
                catalogHalalInScope++;
            } else if (catalogNonHalal.contains(id)) {
                expectedNonHalal.add(id);
                catalogNonHalalInScope++;
            } else {
                String fallback = osmOnly.getById(id).getHalal();
                if ("HALAL".equals(fallback)) {
                    expectedHalal.add(id);
                    fallbackHalal++;
                } else if ("NOT_HALAL".equals(fallback)) {
                    expectedNonHalal.add(id);
                    fallbackNonHalal++;
                }
                assertEquals(fallback == null ? "" : "OSM_TAG", outlet.getHalalBasis(), id);
            }
            if ("HALAL".equals(outlet.getHalal())) actualHalal.add(id);
            if ("NOT_HALAL".equals(outlet.getHalal())) actualNonHalal.add(id);
        }
        assertEquals(expectedHalal, actualHalal);
        assertEquals(expectedNonHalal, actualNonHalal);

        var halalOnly = new com.foodnotfound.controller.RestaurantController.SearchRequest(
                null, null, null, null, null, null, null, null, null, null, null, null, true);
        var filtered = legacyController.search(halalOnly).exactMatches();
        assertEquals(expectedHalal.size(), filtered.length);
        for (var match : filtered) assertTrue(expectedHalal.contains(match.restaurant().getId()));
        System.out.printf("Halal parity in %d outlets: legacy HALAL=%d NOT_HALAL=%d; catalog INCLUDE_INDICATED=%d "
                        + "NON_HALAL_ONLY=%d; OSM fallback HALAL=%d NOT_HALAL=%d%n",
                discoverable.length, actualHalal.size(), actualNonHalal.size(), catalogHalalInScope,
                catalogNonHalalInScope, fallbackHalal, fallbackNonHalal);

        mockMvc.perform(post("/api/restaurants/search").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"keyword\":\"Super Saigon\",\"halalOnly\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.exactMatches[0].id").value("R02222"))
                .andExpect(jsonPath("$.exactMatches[0].halal").value("HALAL"))
                .andExpect(jsonPath("$.exactMatches[0].halalBasis").value("INDICATED"));
    }

    private java.util.Set<String> catalogMatches(String filter) {
        var ids = new java.util.HashSet<String>();
        for (int page = 1; ; page++) {
            var criteria = new SearchCriteria();
            criteria.setHalalFilter(filter);
            criteria.setPageSize(50);
            criteria.setPage(page);
            var result = catalogController.search(criteria);
            for (var row : result.getResults()) ids.add(row.getRestaurantId());
            if (page >= result.getPageCount()) {
                assertEquals(result.getExactCount(), ids.size());
                return ids;
            }
        }
    }

    @Value("${app.data-dir:../data}")
    private String dataDir;

    @Test
    void detailReturnsEnrichmentBlockAllUnknown() throws Exception {
        // R00001 has no enrichment rows today: everything UNKNOWN, nothing invented.
        mockMvc.perform(get("/api/catalog/restaurants/R00001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.restaurantId").value("R00001"))
                .andExpect(jsonPath("$.enrichment.halal.status").value("UNKNOWN"))
                .andExpect(jsonPath("$.enrichment.socialPages").isArray())
                .andExpect(jsonPath("$.enrichment.socialPages").isEmpty())
                .andExpect(jsonPath("$.enrichment.deliveryListings").isArray())
                .andExpect(jsonPath("$.enrichment.deliveryListings").isEmpty())
                .andExpect(jsonPath("$.enrichment.price.bands[0]").value("PX"))
                .andExpect(jsonPath("$.enrichment.price.taxMode").value("UNKNOWN"))
                .andExpect(jsonPath("$.enrichment.price.completeness").value("UNKNOWN"))
                .andExpect(jsonPath("$.enrichment.price.taxKnown").value(false));
    }

    @Test
    void outletDetailsReturnsSocialAndDeliveryLinksSeparately() throws Exception {
        mockMvc.perform(get("/api/catalog/restaurants/R00108"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enrichment.socialPages[0].url").value("https://www.facebook.com/105461714923538"))
                .andExpect(jsonPath("$.enrichment.socialPages[0].platform").value("FACEBOOK"))
                .andExpect(jsonPath("$.enrichment.deliveryListings[0].url")
                        .value("https://www.foodpanda.my/restaurant/m0bu/restoran-jasima"))
                .andExpect(jsonPath("$.enrichment.deliveryListings[0].platform").value("FOODPANDA"));
    }

    @Test
    void priceBandsReturnsSixRows() throws Exception {
        mockMvc.perform(get("/api/price-bands"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ids.length()").value(6))
                .andExpect(jsonPath("$.ids[0]").value("P1"))
                .andExpect(jsonPath("$.ids[5]").value("PX"))
                // names = human labels, extra1 = sen intervals, extra2 empty.
                .andExpect(jsonPath("$.names[0]").value("Up to RM10"))
                .andExpect(jsonPath("$.names[5]").value("Price unknown"))
                .andExpect(jsonPath("$.extra1[0]").value("0-1000"))
                .andExpect(jsonPath("$.extra1[5]").value("unknown"));
    }

    @Test
    void datasetInfoCarriesEnrichmentCoverage() throws Exception {
        int expectedItems = countDataRows("price_items.txt");
        int expectedProfiles = countDataRows("price_profile.txt");
        int expectedContacts = countDataRows("restaurant_contacts.txt");
        mockMvc.perform(get("/api/dataset/info"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enrichmentPriceItems").value(expectedItems))
                .andExpect(jsonPath("$.enrichmentPriceProfiles").value(expectedProfiles))
                .andExpect(jsonPath("$.enrichmentHalalRows").value(66))
                .andExpect(jsonPath("$.enrichmentMenuAssets").value(countDataRows("menu_assets.txt")))
                .andExpect(jsonPath("$.enrichmentStorefrontPhotos").value(0))
                .andExpect(jsonPath("$.enrichmentContacts").value(expectedContacts))
                .andExpect(jsonPath("$.enrichmentSocialRows").value(countDataRows("social_pages.txt")))
                .andExpect(jsonPath("$.enrichmentDeliveryRows").value(countDataRows("delivery_references.txt")))
                .andExpect(jsonPath("$.enrichmentMenuRanges").value(0))
                .andExpect(jsonPath("$.enrichmentOrphans").value(0))
                .andExpect(jsonPath("$.enrichmentPriceConflicts").value(0));
    }

    /**
     * Precondition: the configured file has a schema and a column header.
     * Postcondition: returns the number of rows after the two headers.
     */
    private int countDataRows(String name) throws IOException {
        try (BufferedReader reader = Files.newBufferedReader(Path.of(dataDir, name))) {
            assertNotNull(reader.readLine(), name + " schema");
            assertNotNull(reader.readLine(), name + " column header");
            int count = 0;
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.isBlank() && !line.startsWith("#")) count++;
            }
            return count;
        }
    }

    @Test
    void independentMenuSourceSurvivesTxtLoaderAndDetailApi() throws Exception {
        Fixture.restaurantsFile(fixtureDir, Fixture.ROW_TEMPLATE);
        Fixture.referencePoints(fixtureDir);
        Files.writeString(fixtureDir.resolve("price_items.txt"), "#schema=price_items.v1|source=fixture\n"
                + "itemId|restaurantId|dishId|dishName|dishType|mealType|variantLabel|portionClass|portionEvidence|servesPeople|priceSen|isPromo|promoUntil|scope|scopeNote|sourceType|sourceRef|menuAssetId|checkedAt|checkedBy\n"
                + "R00001-I001|R00001|R00001-D001|Synthetic meal||MAIN||STANDARD_SINGLE|LABELLED_ON_MENU||1200|false||OUTLET||INDEPENDENT_MENU|fixture||2026-12-03|tester\n");
        CatalogManager manager = new CatalogManager();
        manager.setDataDir(fixtureDir.toString());
        manager.load();
        EnrichmentService enrichment = new EnrichmentService(manager);
        var bundle = new EnrichmentFileManager().loadAll(fixtureDir.toString(),fixtureDir.toString(),
                new String[]{"R00001"},1);
        assertEquals(1,bundle.itemCount);
        ReflectionTestUtils.setField(enrichment,"data",bundle);
        manager.setEnrichmentService(enrichment);
        MockMvcBuilders.standaloneSetup(new CatalogController(manager,enrichment)).build()
                .perform(get("/api/catalog/restaurants/R00001")).andExpect(status().isOk())
                .andExpect(jsonPath("$.enrichment.price.sourceType").value("INDEPENDENT_MENU"));
    }

    @Test
    void budgetRequestIsAcceptedNowThatOwnerMethodsAreImplemented() throws Exception {
        mockMvc.perform(post("/api/catalog/restaurants/search")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"maxBudgetRM\":15}"))
                .andExpect(status().isOk());
    }

    @TempDir Path fixtureDir;

    @Test
    void fullyKnownPricesAreEstimatesAndListedBandsStayUnchanged() throws Exception {
        verifyPricing("FULLY_KNOWN", profile("EXCLUDED", 10, "ABSENT_VERIFIED", 0, false),
                false, 1000, 1400, 11.0, 15.4, "FULLY_KNOWN", "Estimated payable price", false,
                "10% service charge added to listed price; No tax (verified)");
    }

    @Test
    void jakesServiceOnlyPartialChargesAgreeBetweenDetailSearchAndStrictAlternatives() throws Exception {
        verifyPricing("PARTIAL_SERVICE", profile("EXCLUDED", 10, "UNKNOWN", 0, false),
                false, 1000, 1400, 11.0, 15.4, "PARTIAL", "Price including known charges", true,
                "10% service charge added to listed price; Tax not confirmed; final bill may be higher");
    }

    @Test
    void taxOnlyPartialChargesAgreeBetweenDetailAndSearch() throws Exception {
        verifyPricing("PARTIAL_TAX", profile("UNKNOWN", 0, "EXCLUDED", 6, false),
                false, 1000, 1400, 10.6, 14.84, "PARTIAL", "Price including known charges", true,
                "Service charge not confirmed; 6% tax added to listed price; final bill may be higher");
    }

    @Test
    void unknownChargeProfileKeepsPayableNull() throws Exception {
        verifyPricing("UNKNOWN", profile("UNKNOWN", 0, "UNKNOWN", 0, false),
                false, 1000, 1400, null, null, "UNKNOWN", null, true,
                "Service charge not confirmed; Tax not confirmed");
    }

    @Test
    void noProfileKeepsPayableNullAndUsesExactNoProfileNote() throws Exception {
        verifyPricing("NO_PROFILE", null, false, 1000, 1400, null, null, "UNKNOWN", null, true,
                "Service charge and tax not confirmed");
    }

    @Test
    void includedChargesAreNotAddedTwice() throws Exception {
        verifyPricing("INCLUDED", profile("INCLUDED", 0, "INCLUDED", 0, false),
                false, 1000, 1400, 10.0, 14.0, "FULLY_KNOWN", "Estimated payable price", false,
                "Service charge already included in menu price; Tax already included in menu price");
    }

    @Test
    void rangeOnlyDisplayUsesTheSameKnownCharges() throws Exception {
        verifyPricing("RANGE_ONLY", profile("EXCLUDED", 10, "ABSENT_VERIFIED", 0, true),
                true, 1000, 1400, 11.0, 15.4, "FULLY_KNOWN", "Estimated payable price", false,
                "10% service charge added to listed price; No tax (verified)");
    }

    @Test
    void bothPercentagesApplyToListedPriceAndRoundHalfUp() throws Exception {
        verifyPricing("BOTH_EXCLUDED", profile("EXCLUDED", 10, "EXCLUDED", 6, false),
                false, 1000, 1000, 11.6, 11.6, "FULLY_KNOWN", "Estimated payable price", false,
                "10% service charge added to listed price; 6% tax added to listed price");
        verifyPricing("HALF_UP", profile("EXCLUDED", 10, "ABSENT_VERIFIED", 0, false),
                false, 1005, 1005, 11.06, 11.06, "FULLY_KNOWN", "Estimated payable price", false,
                "10% service charge added to listed price; No tax (verified)");
    }

    @Test
    void chargeNoteFormatsPercentagesWithoutTrailingZerosOrDecimalTruncation() {
        assertEquals("10% service charge added to listed price", ReflectionTestUtils.invokeMethod(
                EnrichmentService.class, "chargePart", "EXCLUDED", 10.0, true));
        assertEquals("6.5% tax added to listed price", ReflectionTestUtils.invokeMethod(
                EnrichmentService.class, "chargePart", "EXCLUDED", 6.5, false));
    }

    /** Synthetic DTO contract fixtures only; original listed prices are deliberately unsorted. */
    private void verifyPricing(String name, PriceProfile profile, boolean rangeOnly, int min, int max,
                               Double payableMin, Double payableMax, String certainty, String label,
                               boolean higher, String note) throws Exception {
        Fixture.restaurantsFile(fixtureDir, Fixture.ROW_TEMPLATE);
        Fixture.referencePoints(fixtureDir);
        CatalogManager manager = new CatalogManager();
        manager.setDataDir(fixtureDir.toString());
        manager.load();
        EnrichmentService enrichment = new EnrichmentService(manager);
        EnrichmentFileManager.EnrichmentData data = new EnrichmentFileManager.EnrichmentData();
        data.profiles = profile == null ? new PriceProfile[0] : new PriceProfile[] {profile};
        data.profileCount = data.profiles.length;
        if (rangeOnly) {
            EnrichmentFileManager.MenuRange range = new EnrichmentFileManager.MenuRange();
            range.restaurantId = "R00001";
            range.priceBasis = "MEAL";
            range.minSen = min;
            range.maxSen = max;
            data.ranges = new EnrichmentFileManager.MenuRange[] {range};
            data.rangeCount = 1;
        } else {
            data.items = new MenuItem[] {item("D2", max), item("D1", min)};
            data.itemCount = 2;
        }
        ReflectionTestUtils.setField(enrichment, "data", data);
        manager.setEnrichmentService(enrichment);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new CatalogController(manager, enrichment)).build();
        String detail = mvc.perform(get("/api/catalog/restaurants/R00001")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        String search = mvc.perform(post("/api/catalog/restaurants/search").contentType(MediaType.APPLICATION_JSON)
                .content("{\"maxBudgetRM\":20}")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        ObjectMapper mapper = new ObjectMapper();
        JsonNode price = mapper.readTree(detail).path("enrichment").path("price");
        JsonNode card = mapper.readTree(search).path("results").get(0);
        assertEquals(min / 100.0, price.path("minRM").asDouble());
        assertEquals(max / 100.0, price.path("maxRM").asDouble());
        assertEquals(price.get("minRM"), card.get("listedMinRM"));
        assertEquals(price.get("maxRM"), card.get("listedMaxRM"));
        assertEquals(price.get("minRM"), card.get("minPriceRM"));
        assertEquals(price.get("maxRM"), card.get("maxPriceRM"));
        assertEquals(price.get("bands"), card.get("priceBandIds"));
        assertEquals(min == 1005 ? "P2" : "P1", price.path("bands").get(0).asText());
        assertEquals(min == 1005 ? 1 : (max > 1000 ? 2 : 1), price.path("bands").size());
        if (min == 1005) assertEquals("P2", price.path("bands").get(0).asText());
        if (payableMin == null) {
            assertTrue(price.path("payableMinRM").isNull());
            assertTrue(price.path("payableMaxRM").isNull());
        } else {
            assertEquals(payableMin, price.path("payableMinRM").asDouble());
            assertEquals(payableMax, price.path("payableMaxRM").asDouble());
        }
        assertEquals(certainty, price.path("chargeCertainty").asText());
        assertEquals(profile == null ? "UNKNOWN" : profile.getServiceChargeMode(),
                price.path("serviceChargeMode").asText());
        assertEquals(profile == null ? "UNKNOWN" : profile.getTaxMode(), price.path("taxMode").asText());
        if (profile != null && "EXCLUDED".equals(profile.getServiceChargeMode()))
            assertEquals(profile.getServiceChargePct(), price.path("serviceChargePct").asInt());
        else assertTrue(price.path("serviceChargePct").isNull());
        if (profile != null && "EXCLUDED".equals(profile.getTaxMode()))
            assertEquals(profile.getTaxPct(), price.path("taxPct").asInt());
        else assertTrue(price.path("taxPct").isNull());
        if (label == null) assertTrue(price.path("payableLabel").isNull());
        else assertEquals(label, price.path("payableLabel").asText());
        assertEquals(higher, price.path("finalBillMayBeHigher").asBoolean());
        assertFalse(price.path("payableFormulaVerified").asBoolean());
        assertEquals(note, price.path("chargeNote").asText());
        assertEquals("FULLY_KNOWN".equals(certainty) ? "CONFIRMED" : "CHARGES_NOT_CONFIRMED",
                price.path("chargeStatus").asText());
        assertEquals(price.get("chargeStatus"), card.get("budgetCertainty"));
        String[] common = {"payableMinRM", "payableMaxRM", "chargeCertainty", "payableLabel", "finalBillMayBeHigher", "chargeNote"};
        for (String field : common) assertEquals(price.get(field), card.get(field), field);
        RestaurantMatch copy = new RestaurantMatch(manager.search(new SearchCriteria()).getResults()[0]);
        JsonNode copied = mapper.valueToTree(copy);
        for (String field : common) assertEquals(card.get(field), copied.get(field), field);
        assertEquals(card.get("listedMinRM"), copied.get("listedMinRM"));
        assertEquals(card.get("listedMaxRM"), copied.get("listedMaxRM"));
        if (higher && !rangeOnly) {
            String strict = mvc.perform(post("/api/catalog/restaurants/search").contentType(MediaType.APPLICATION_JSON)
                    .content("{\"maxBudgetRM\":20,\"strictBudget\":true}"))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
            JsonNode alternative = mapper.readTree(strict).path("unconfirmedAlternatives").get(0);
            for (String field : common) assertEquals(price.get(field), alternative.get(field), field);
            assertEquals("CHARGES_NOT_CONFIRMED", alternative.path("budgetCertainty").asText());
            String explanation = alternative.path("budgetExplanation").asText();
            assertEquals(1, explanation.split("Additional charges not confirmed", -1).length - 1);
        }
        System.out.println("DUAL_PRICE_SAMPLE|" + name + "|DETAIL|" + detail);
        System.out.println("DUAL_PRICE_SAMPLE|" + name + "|SEARCH|" + search);
    }

    private static PriceProfile profile(String service, int servicePct, String tax, int taxPct, boolean range) {
        return new PriceProfile("R00001", range ? "RANGE_ONLY" : "COMPLETE_MENU",
                service, servicePct, tax, taxPct, "synthetic", "2026-12-02", "test", "");
    }

    private static MenuItem item(String dish, int price) {
        return new MenuItem(dish, "R00001", dish, "Synthetic dish", "", "MAIN", "Regular",
                "STANDARD_SINGLE", "LABELLED_ON_MENU", "", price, false, "", "OUTLET", "",
                "IN_PERSON_MENU", "", "", "2026-12-02", "test");
    }
}
