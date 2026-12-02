package com.foodnotfound.controller;
import com.foodnotfound.service.AdminRestaurantService;
import com.foodnotfound.service.GooglePlacesService;
import org.springframework.web.bind.annotation.*;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * External reviews support (team decision: Google Places UI Kit route).
 * The backend resolves the restaurant's Google Place ID (low-tier Text Search);
 * the FRONTEND renders the rating/review card itself with <gmp-place-details-compact>
 * (Places UI Kit, Essentials tier, demo key = no credit card). Google renders the content
 * client-side, so no review text ever passes through or is stored by this backend.
 * Response shape follows docs/TEAM_API_CONTRACT.md.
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
  String placeId = places.findPlaceIdOnly(loc.name, loc.lat, loc.lon);
  if (placeId == null) {
   out.put("available", false);
   out.put("reason", "No Google Places match or API error");
   return out;
  }
  out.put("available", true);
  out.put("restaurantName", loc.name);
  out.put("placeId", placeId);
  // Usage instructions for the frontend (Places UI Kit, no persistence of Google content).
  out.put("uiKitUsage", "Render with <gmp-place-details-compact place=\"places/" + placeId + "\"> and label the card '(external review - via Google)'");
  return out;
 }
}
