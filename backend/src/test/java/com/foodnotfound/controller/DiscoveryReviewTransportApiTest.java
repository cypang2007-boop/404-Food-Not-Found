package com.foodnotfound.controller;

import com.foodnotfound.model.Restaurant;
import com.foodnotfound.service.RestaurantManager;
import com.foodnotfound.service.ReviewManager;
import com.foodnotfound.util.CapturingMailer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Path;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Import(CapturingMailer.Config.class)
class DiscoveryReviewTransportApiTest {
 @TempDir static Path dataDir;
 @DynamicPropertySource
 static void props(DynamicPropertyRegistry r) {
  r.add("carpool.data.dir", () -> dataDir.toString());
  r.add("ai.api.key", () -> "");
  r.add("demo.restaurants", () -> "true");
 }

 @Autowired MockMvc mvc;
 @Autowired CapturingMailer mailer;
 @Autowired RestaurantManager restaurants;

 @Test void restaurantFilteringSearchDetailsAndCampusExclusion() throws Exception {
  // Campus outlet and >10 km outlet should be excluded by filters
  Restaurant campus = new Restaurant();
  campus.setId("CAMPUS-1"); campus.setName("UM Campus Cafe"); campus.setAddress("Universiti Malaya, Kuala Lumpur");
  campus.setCuisine("Malaysian"); campus.setLatitude(3.1209); campus.setLongitude(101.6538); campus.setPriceLevel(6); campus.setExternalRating(4.9);
  restaurants.add(campus);

  Restaurant far = new Restaurant();
  far.setId("FAR-1"); far.setName("Klang Bak Kut Teh"); far.setAddress("Klang");
  far.setCuisine("Chinese"); far.setLatitude(3.0436); far.setLongitude(101.4498); far.setPriceLevel(18); far.setExternalRating(4.8);
  restaurants.add(far);

  mvc.perform(get("/api/restaurants").param("cuisine", "Thai"))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$[*].id", hasItems("D03", "D04")))
   .andExpect(jsonPath("$[*].cuisine", everyItem(containsStringIgnoringCase("thai"))));

  mvc.perform(get("/api/restaurants").param("maxBudget", "10").param("minimumRating", "4.0"))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$[*].id", hasItems("D01", "D02", "D10")))
   .andExpect(jsonPath("$[*].id", not(hasItem("CAMPUS-1"))))
   .andExpect(jsonPath("$[*].id", not(hasItem("FAR-1"))));

  mvc.perform(post("/api/restaurants/search").contentType(MediaType.APPLICATION_JSON)
    .content("{\"cuisine\":\"Japanese\",\"maxBudget\":5,\"minimumRating\":4.5}"))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$.exactMatches", empty()))
   .andExpect(jsonPath("$.alternatives", not(empty())))
   .andExpect(jsonPath("$.alternatives[0].matchExplanation", not(emptyOrNullString())));

  mvc.perform(get("/api/restaurants/D01"))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$.id").value("D01"))
   .andExpect(jsonPath("$.internalReviewCount").isNumber());

  // Dataset rows keep their price range and approximate zone in the detail view
  mvc.perform(get("/api/restaurants/R00496"))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$.minPriceRM").value(7.4))
   .andExpect(jsonPath("$.zoneName").isNotEmpty())
   .andExpect(jsonPath("$.internalReviewCount").isNumber());

  // The area filter narrows by zone or address
  mvc.perform(get("/api/restaurants").param("area", "Bangsar").param("cuisine", "Korean"))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$[*].id", hasItem("D08")))
   .andExpect(jsonPath("$[*].id", not(hasItem("D07"))));

  mvc.perform(get("/api/restaurants/DOES-NOT-EXIST"))
   .andExpect(status().isNotFound())
   .andExpect(jsonPath("$.code").value("NOT_FOUND"));
 }

 @Test void reviewsPersistAndSavedResolvesRestaurantPrefix() throws Exception {
  String token = TestAuth.signIn(mvc, mailer, "26030001");

  mvc.perform(post("/api/restaurants/D01/reviews").contentType(MediaType.APPLICATION_JSON)
    .content("{\"starRating\":5,\"comment\":\"Sambal is great\"}"))
   .andExpect(status().isUnauthorized());

  mvc.perform(post("/api/restaurants/D01/reviews").header("Authorization", token)
    .contentType(MediaType.APPLICATION_JSON)
    .content("{\"starRating\":6,\"comment\":\"Too high\"}"))
   .andExpect(status().isBadRequest());

  mvc.perform(post("/api/restaurants/D01/reviews").header("Authorization", token)
    .contentType(MediaType.APPLICATION_JSON)
    .content("{\"starRating\":5,\"comment\":\"Great nasi lemak for breakfast\"}"))
   .andExpect(status().isCreated())
   .andExpect(jsonPath("$.reviewId", startsWith("RV-")))
   .andExpect(jsonPath("$.userId").value("26030001"))
   .andExpect(jsonPath("$.starRating").value(5));

  mvc.perform(get("/api/restaurants/D01"))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$.internalReviewCount").value(1))
   .andExpect(jsonPath("$.internalAverageRating").value(5.0));

  // Verify persistence across reload
  ReviewManager reloaded = new ReviewManager(dataDir.toString());
  reloaded.load();
  assertEquals(1, reloaded.getByRestaurant("D01").length);
  assertEquals("Great nasi lemak for breakfast", reloaded.getByRestaurant("D01")[0].getComment());

  // Save favourite and confirm /api/saved resolves restaurant:D01 to D01's real cuisine and address
  mvc.perform(post("/api/ai/preferences").header("Authorization", token)
    .contentType(MediaType.APPLICATION_JSON)
    .content("{\"text\":\"Favourite restaurant: Nasi Lemak Wanja (DEMO)\",\"restaurantId\":\"D01\"}"))
   .andExpect(status().isOk());

  mvc.perform(get("/api/saved").header("Authorization", token))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$.restaurants[0].restaurantId").value("D01"))
   .andExpect(jsonPath("$.restaurants[0].cuisine").value("malaysian"))
   .andExpect(jsonPath("$.restaurants[0].address", containsString("SS2")));
 }

 @Test void transportGuidanceIncludesStepsAndGoogleMapsLink() throws Exception {
  mvc.perform(get("/api/transport/directions").param("origin", "Universiti Malaya").param("destination", "SS2"))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$.summary", containsString("SS2")))
   .andExpect(jsonPath("$.steps", not(empty())))
   .andExpect(jsonPath("$.directionsUrl", containsString("travelmode=transit")));

  mvc.perform(post("/api/transport/public").contentType(MediaType.APPLICATION_JSON)
    .content("{\"origin\":\"KK8\",\"destination\":\"Mid Valley\"}"))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$.summary", containsString("Mid Valley")))
   .andExpect(jsonPath("$.steps", hasSize(greaterThanOrEqualTo(3))));
 }
}
