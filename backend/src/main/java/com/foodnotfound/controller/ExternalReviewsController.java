package com.foodnotfound.controller;
import com.foodnotfound.service.AdminRestaurantService;
import com.foodnotfound.service.GooglePlacesService;
import org.springframework.web.bind.annotation.*;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * External reviews endpoint (Google Places, live only, never persisted).
 * Format matches docs/TEAM_API_CONTRACT.md "External reviews via Google Places".
 * Frontend must label each item "(external review - via Google)" and render it
 * in a separate section from internal reviews.
 */
@RestController @RequestMapping("/api/restaurants/{restaurantId}")
public class ExternalReviewsController {
 private final GooglePlacesService places;
 private final AdminRestaurantService restaurantData;

 public ExternalReviewsController(GooglePlacesService p, AdminRestaurantService r){places=p; restaurantData=r;}

 @GetMapping("/external-reviews")
 public Map<String,Object> externalReviews(@PathVariable String restaurantId) {
  Map<String,Object> out = new LinkedHashMap<>();
  if (!places.isConfigured()) {
   out.put("available", false);
   out.put("reason", "Google Places API key not configured");
   return out;
  }
  // Read-only lookup of the restaurant's name and coordinates from the shared dataset.
  AdminRestaurantService.RestaurantLocation loc = restaurantData.findLocation(restaurantId);
  if (loc == null) {
   out.put("available", false);
   out.put("reason", "Restaurant not found in dataset");
   return out;
  }
  GooglePlacesService.ExternalRating rating = places.fetchRatingAndReviews(loc.name, loc.lat, loc.lon);
  if (rating == null) {
   out.put("available", false);
   out.put("reason", "No Google Places match or API error");
   return out;
  }
  Map<String,Object> er = new LinkedHashMap<>();
  er.put("provider", "google");
  er.put("rating", rating.rating);
  er.put("count", rating.count);
  er.put("externalReviews", rating.reviews);
  out.put("available", true);
  out.put("restaurantName", loc.name);
  out.put("externalRatings", er);
  return out;
 }
}
