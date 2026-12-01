package com.foodnotfound;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import org.springframework.http.MediaType;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Enrichment foundation endpoint tests: the detail endpoint returns an
 * enrichment block (UNKNOWN everywhere for an outlet with no rows),
 * /api/price-bands returns 6 rows, and /api/dataset/info carries the
 * enrichment coverage counts (all 0 with empty files).
 */
@SpringBootTest
@AutoConfigureMockMvc
class EnrichmentEndpointTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void detailReturnsEnrichmentBlockAllUnknown() throws Exception {
        // R00001 has no enrichment rows today: everything UNKNOWN, nothing invented.
        mockMvc.perform(get("/api/restaurants/R00001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.restaurantId").value("R00001"))
                .andExpect(jsonPath("$.enrichment.halal.status").value("UNKNOWN"))
                .andExpect(jsonPath("$.enrichment.price.bands[0]").value("PX"))
                .andExpect(jsonPath("$.enrichment.price.taxMode").value("UNKNOWN"))
                .andExpect(jsonPath("$.enrichment.price.completeness").value("UNKNOWN"))
                .andExpect(jsonPath("$.enrichment.price.taxKnown").value(false));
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
        mockMvc.perform(get("/api/dataset/info"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enrichmentPriceItems").value(0))
                .andExpect(jsonPath("$.enrichmentPriceProfiles").value(0))
                .andExpect(jsonPath("$.enrichmentHalalRows").value(0))
                .andExpect(jsonPath("$.enrichmentMenuAssets").value(0))
                .andExpect(jsonPath("$.enrichmentStorefrontPhotos").value(0))
                .andExpect(jsonPath("$.enrichmentContacts").value(0))
                .andExpect(jsonPath("$.enrichmentMenuRanges").value(0))
                .andExpect(jsonPath("$.enrichmentOrphans").value(0))
                .andExpect(jsonPath("$.enrichmentPriceConflicts").value(0));
    }

    @Test
    void budgetRequestReturnsUnavailableWhileOwnerMethodsAreStubs() throws Exception {
        mockMvc.perform(post("/api/restaurants/search")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"maxBudgetRM\":15}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("FILTER_NOT_AVAILABLE"))
                .andExpect(jsonPath("$.field").value("maxBudgetRM"));
    }
}
