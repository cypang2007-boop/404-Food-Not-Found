package com.foodnotfound;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.foodnotfound.controller.CatalogController;
import com.foodnotfound.service.EnrichmentService;
import com.foodnotfound.service.CatalogManager;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Exercise detail serialization against the real dataset and zone fallback fixtures. */
@SpringBootTest
@AutoConfigureMockMvc
class RestaurantDetailDisplayTest {
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @TempDir Path temporary;

    @Test
    void referencePriceMatchesSearch() throws Exception {
        JsonNode detail = detail("R00649");
        assertEquals("Z063", detail.path("zoneId").asText());
        assertEquals("Taman United", detail.path("zoneName").asText());
        assertEquals("≈ RM21–40 per person (reported spend, not verified)", detail.path("priceLabel").asText());
        assertTrue(detail.path("priceIsReference").asBoolean());
        assertEquals(21.0, detail.path("minPriceRM").asDouble());
        assertDisplayMatchesSearch("R00649", detail);
        printDisplay(detail);
    }

    @Test
    void menuPriceMatchesSearchAndPreservesStoredReferenceFields() throws Exception {
        JsonNode detail = detail("R01148");
        assertEquals("Bukit Bandaraya", detail.path("zoneName").asText());
        assertEquals("RM 36.0–258.0", detail.path("priceLabel").asText());
        assertTrue(detail.path("priceIsReference").isBoolean());
        assertFalse(detail.path("priceIsReference").asBoolean());
        assertEquals("REF_SPEND_PER_PERSON", detail.path("priceBasis").asText());
        assertEquals(80.0, detail.path("minPriceRM").asDouble());
        assertEquals(160.0, detail.path("maxPriceRM").asDouble());
        assertEquals(36.0, detail.path("enrichment").path("price").path("minRM").asDouble());
        assertEquals(258.0, detail.path("enrichment").path("price").path("maxRM").asDouble());
        assertDisplayMatchesSearch("R01148", detail);
        printDisplay(detail);
    }

    @Test
    void unpricedRestaurantHasUnknownPriceLabel() throws Exception {
        mvc.perform(get("/api/catalog/restaurants/R01262")).andExpect(status().isOk())
                .andExpect(jsonPath("$.priceKnown").value(false))
                .andExpect(jsonPath("$.priceIsReference").value(false))
                .andExpect(jsonPath("$.priceLabel").value("Price unknown"));
    }

    @Test
    void unclassifiedAndUnknownZoneIdsHaveEmptyDetailNames() throws Exception {
        Fixture.referencePoints(temporary);
        Fixture.restaurantsFile(temporary, Fixture.ROW_TEMPLATE,
                Fixture.ROW_TEMPLATE.replace("R00001", "R00002").replace("|Z99|", "|Z404|"));
        CatalogManager manager = new CatalogManager();
        EnrichmentService enrichment = new EnrichmentService(manager);
        CatalogController controller = new CatalogController(manager, enrichment);
        ReflectionTestUtils.setField(controller, "dataDir", temporary.toString());
        ReflectionTestUtils.setField(enrichment, "dataDir", temporary.toString());
        ReflectionTestUtils.setField(enrichment, "mediaDir", temporary.toString());
        ReflectionTestUtils.invokeMethod(controller, "startup");
        MockMvc fixture = MockMvcBuilders.standaloneSetup(controller).build();
        fixture.perform(get("/api/catalog/restaurants/R00001")).andExpect(status().isOk())
                .andExpect(jsonPath("$.zoneId").value("Z99")).andExpect(jsonPath("$.zoneName").value(""));
        fixture.perform(get("/api/catalog/restaurants/R00002")).andExpect(status().isOk())
                .andExpect(jsonPath("$.zoneId").value("Z404")).andExpect(jsonPath("$.zoneName").value(""));
    }

    private JsonNode detail(String id) throws Exception {
        byte[] response = mvc.perform(get("/api/catalog/restaurants/{id}", id)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        return mapper.readTree(response);
    }

    private void assertDisplayMatchesSearch(String id, JsonNode detail) throws Exception {
        var criteria = mapper.createObjectNode().put("zoneId", detail.path("zoneId").asText()).put("pageSize", 50);
        byte[] response = mvc.perform(post("/api/catalog/restaurants/search").contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(criteria)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        for (JsonNode row : mapper.readTree(response).path("results")) {
            if (!id.equals(row.path("restaurantId").asText())) continue;
            for (String key : new String[]{"zoneName", "priceLabel", "priceIsReference"}) {
                assertEquals(row.path(key), detail.path(key), key);
            }
            return;
        }
        fail("Search did not return " + id);
    }

    private void printDisplay(JsonNode detail) throws Exception {
        var excerpt = mapper.createObjectNode();
        for (String key : new String[]{"restaurantId", "zoneName", "priceLabel", "priceIsReference"}) {
            excerpt.set(key, detail.path(key));
        }
        System.out.println("DETAIL_DISPLAY " + mapper.writeValueAsString(excerpt));
    }
}

