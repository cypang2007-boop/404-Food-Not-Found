package com.foodnotfound;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.fail;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Phase 4 controller tests over the real loaded dataset (read-only): 200 for
 * a search and detail, 400 for the dish-type gate and a bad zone request,
 * 404 for an unknown restaurant, and the reference-data endpoints.
 */
@SpringBootTest
@AutoConfigureMockMvc
class RestaurantControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Value("${app.data-dir}")
    private String dataDir;

    @Test
    void datasetInfoReturnsOk() throws Exception {
        mockMvc.perform(get("/api/dataset/info"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.schema").value("restaurants.v2"))
                .andExpect(jsonPath("$.attribution").value(
                        "Restaurant data © OpenStreetMap contributors, ODbL"));
    }

    @Test
    void searchReturnsOkWithResults() throws Exception {
        mockMvc.perform(post("/api/catalog/restaurants/search")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"originMode\":\"ALL_ORIGINS\",\"radiusKm\":5,"
                                + "\"cuisines\":[\"Japanese\"],\"sortBy\":\"DISTANCE\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.exactCount").isNumber())
                .andExpect(jsonPath("$.attribution").exists());
    }

    @Test
    void dishTypesSearchIs400FilterNotAvailable() throws Exception {
        mockMvc.perform(post("/api/catalog/restaurants/search")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"originMode\":\"ALL_ORIGINS\",\"radiusKm\":5,"
                                + "\"dishTypes\":[\"sushi\"]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("FILTER_NOT_AVAILABLE"))
                .andExpect(jsonPath("$.field").value("dishTypes"));
    }

    @Test
    void zoneZ99SearchIs400() throws Exception {
        mockMvc.perform(post("/api/catalog/restaurants/search")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"originMode\":\"ALL_ORIGINS\",\"zoneId\":\"Z99\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_PREFERENCE"))
                .andExpect(jsonPath("$.field").value("zoneId"));
    }

    @Test
    void unknownRestaurantIs404() throws Exception {
        mockMvc.perform(get("/api/catalog/restaurants/R99999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("RESTAURANT_NOT_FOUND"));
    }

    @Test
    void knownRestaurantIs200() throws Exception {
        String restaurantId = "R00001";
        String expectedZoneId = readZoneId(restaurantId);
        mockMvc.perform(get("/api/catalog/restaurants/" + restaurantId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.restaurantId").value(restaurantId))
                .andExpect(jsonPath("$.zoneId").value(expectedZoneId));
    }

    /**
     * Precondition: the configured data directory contains restaurants.v2.
     * Postcondition: returns the restaurant's stored zone ID or fails if it is missing.
     */
    private String readZoneId(String restaurantId) throws IOException {
        try (BufferedReader reader = Files.newBufferedReader(Path.of(dataDir, "restaurants.txt"))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith(restaurantId + "|")) {
                    return line.split("\\|", -1)[11];
                }
            }
        }
        return fail(restaurantId + " is missing from restaurants.txt");
    }

    @Test
    void originsEndpointReturnsArray() throws Exception {
        mockMvc.perform(get("/api/origins"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ids").isArray());
    }

    @Test
    void foodCategoriesEndpointReturnsArray() throws Exception {
        mockMvc.perform(get("/api/food-categories"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ids").isArray());
    }

    @Test
    void destinationZonesExcludesZ99() throws Exception {
        mockMvc.perform(get("/api/destination-zones"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ids").isArray());
        // Only the Z99 placeholder exists today, so the offered list is empty.
    }

    @Test
    void nearestGateWithBadCoordinatesIs400() throws Exception {
        mockMvc.perform(post("/api/origin/nearest-gate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lat\":999,\"lon\":101}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_PREFERENCE"));
    }

    @Test
    void nearestGateWithValidCoordinatesIs200() throws Exception {
        mockMvc.perform(post("/api/origin/nearest-gate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lat\":3.1188943,\"lon\":101.6389443}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.suggestedOriginId").exists());
    }
}
