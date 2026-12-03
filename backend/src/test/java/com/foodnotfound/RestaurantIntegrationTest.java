package com.foodnotfound;

import com.foodnotfound.model.Restaurant;
import com.foodnotfound.service.RestaurantManager;
import com.foodnotfound.service.RestaurantManager.SearchCriteria;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class RestaurantIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired RestaurantManager manager;

    @Test
    void listsOnlyOutletsWithTheirOwnSuppliedPriceRange() {
        Restaurant[] restaurants = manager.getAll();
        assertThat(restaurants).hasSize(1034).extracting(Restaurant::getId).doesNotHaveDuplicates()
                .contains("R01561", "R00496", "R00274", "R01308").doesNotContain("R01601", "R01654", "R01672");
        assertThat(restaurants).allSatisfy(restaurant -> {
            assertThat(restaurant.getMinPriceRM()).isNotNegative();
            assertThat(restaurant.getMaxPriceRM()).isGreaterThanOrEqualTo(restaurant.getMinPriceRM());
            assertThat(restaurant.getDatasetDetails().priceSourceRestaurantId()).isEqualTo(restaurant.getId());
            assertThat(restaurant.getDistanceKm()).isBetween(0.0, 10.0);
            assertThat(restaurant.getDatasetDetails().zoneId()).isNotBlank().isNotEqualTo("Z99");
            assertThat(restaurant.getDatasetDetails().clusterId()).startsWith("C300R-");
        });
    }

    @Test
    void exposesPriceProvenanceAndDraftZoneSeparatelyFromCluster() throws Exception {
        mvc.perform(get("/api/restaurants/R00496"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("R00496"))
                .andExpect(jsonPath("$.minPriceRM").value(7.4))
                .andExpect(jsonPath("$.maxPriceRM").value(16.2))
                .andExpect(jsonPath("$.priceMatchType").value("DIRECT"))
                .andExpect(jsonPath("$.priceSource", startsWith("https://")))
                .andExpect(jsonPath("$.priceCheckedAt").value("2026-12-02"))
                .andExpect(jsonPath("$.zoneName").isNotEmpty())
                .andExpect(jsonPath("$.destinationArea").isNotEmpty())
                .andExpect(jsonPath("$.zoneStatus").value("DRAFT_NOT_APPROVED_WALKING_UNVERIFIED"))
                .andExpect(jsonPath("$.clusterId", startsWith("C300R-")));
        mvc.perform(get("/api/restaurants/unknown")).andExpect(status().isNotFound());
    }

    @Test
    void retainsHistoricalIdsButExcludesOutletsWithoutTheirOwnSuppliedRange() throws Exception {
        mvc.perform(get("/api/restaurants/R01601"))
                .andExpect(jsonPath("$.priceMatchType").value("CHAIN_ESTIMATE"))
                .andExpect(jsonPath("$.priceSourceRestaurantId").value("R01561"));
        mvc.perform(get("/api/restaurants/R00274"))
                .andExpect(jsonPath("$.minPriceRM").value(0.0))
                .andExpect(jsonPath("$.maxPriceRM").value(20.0));
        assertThat(manager.search(criteria("Double Three Mixed Rice", null, null, null)).exactMatches()).hasSize(1);
        mvc.perform(get("/api/restaurants/R01672"))
                .andExpect(jsonPath("$.minPriceRM").value(nullValue()))
                .andExpect(jsonPath("$.maxPriceRM").value(nullValue()));
        for (var filters : new SearchCriteria[]{
                criteria("Baskin-Robbins Jalan Telawi 3", null, 0.0, 50.0),
                criteria("Baskin-Robbins Jalan Telawi 3", null, null, null)}) {
            var result = manager.search(filters);
            assertThat(result.exactMatches()).isEmpty();
            assertThat(result.closeMatches()).isEmpty();
            assertThat(result.alternatives()).isEmpty();
        }
    }

    @Test
    void supportsOverlapBoundariesAndPreservesMaximumBudget() throws Exception {
        mvc.perform(post("/api/restaurants/search").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                            {"keyword":"Nasi Kandar JMT","minPriceRM":16.2,"maxPriceRM":20}
                            """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.exactMatches[0].id").value("R00496"))
                .andExpect(jsonPath("$.exactMatches[0].matchExplanation", containsString("some options")));
        var under = new SearchCriteria("Nasi Kandar JMT", 10.0, null, null, null, null, 7.4, true);
        assertThat(manager.search(under).exactMatches()).isEmpty();
        var legacy = new SearchCriteria("Nasi Kandar JMT", 10.0, null, 15.0, null, null, null, false);
        assertThat(manager.search(legacy).exactMatches()).isEmpty();
        assertThat(manager.search(legacy).closeMatches()).isNotEmpty();
        mvc.perform(post("/api/restaurants/search").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"minPriceRM\":20,\"maxPriceRM\":10}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void appliesCuisineAcrossMultipleTagsAndOtherCriteria() throws Exception {
        mvc.perform(get("/api/restaurants/cuisines"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasItems("Chinese", "Vietnamese")));
        assertThat(manager.search(criteria("Kee Nguyen Caphe", new String[]{"VIETNAMESE"}, null, null)).exactMatches())
                .extracting(match -> match.restaurant().getId()).contains("R01982");
        assertThat(manager.search(criteria("Kee Nguyen Caphe", new String[]{"Japanese", "coffee"}, 8.0, 13.0)).exactMatches())
                .extracting(match -> match.restaurant().getId()).contains("R01982");
        assertThat(manager.search(criteria("Kee Nguyen Caphe", new String[]{"Japanese"}, 8.0, 13.0)).exactMatches()).isEmpty();
        assertThat(manager.search(criteria("no such restaurant xyz", null, null, null)).exactMatches()).isEmpty();
    }

    @Test
    void retainsClosedIdentityOutsideDiscovery() {
        var fixture = new RestaurantManager();
        var closed = new Restaurant();
        closed.setId("TEST-CLOSED");
        closed.setName("Closed fixture");
        closed.setDatasetDetails(new Restaurant.DatasetDetails(new String[0], null, 2.0, null, null,
                null, null, null, null, "PERMANENTLY_CLOSED", null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null));
        fixture.add(closed);
        assertThat(fixture.getAll()).extracting(Restaurant::getId).doesNotContain(closed.getId());
        assertThat(fixture.find(closed.getId())).isSameAs(closed);
    }

    @Test
    void exposesPhotoAttributionAndRetainsReviewEndpoint() throws Exception {
        mvc.perform(get("/api/restaurants/R01455"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.photoUrl", startsWith("https://upload.wikimedia.org/")))
                .andExpect(jsonPath("$.photoAttribution", containsString("CC BY-SA 4.0")))
                .andExpect(jsonPath("$.photoLicenseUrl", startsWith("https://creativecommons.org/")));
        mvc.perform(get("/api/restaurants/R01455/reviews"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray());
        mvc.perform(get("/api/restaurants").param("limit","3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3));
    }

    private static SearchCriteria criteria(String keyword, String[] cuisines, Double min, Double max) {
        return new SearchCriteria(keyword, 10.0, cuisines, null, null, min, max, false);
    }
}
