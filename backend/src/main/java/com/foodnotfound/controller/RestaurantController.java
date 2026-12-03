package com.foodnotfound.controller;

import com.foodnotfound.model.Restaurant;
import com.foodnotfound.model.Review;
import com.foodnotfound.service.NotFoundException;
import com.foodnotfound.service.RestaurantManager;
import com.foodnotfound.service.ReviewManager;
import org.springframework.web.bind.annotation.*;

/**
 * Off-campus restaurant discovery endpoints (within 10 km of UM).
 * Supports filtered GET /api/restaurants, structured POST /api/restaurants/search, and GET /api/restaurants/{id}.
 */
@RestController @RequestMapping("/api/restaurants")
public class RestaurantController {
 private final RestaurantManager manager;
 private final ReviewManager reviews;

 public RestaurantController(RestaurantManager manager, ReviewManager reviews) {
  this.manager = manager;
  this.reviews = reviews;
 }

 public record SearchRequest(String cuisine, Double minBudget, Double maxBudget,
                             Double minimumRating, Double radiusKm, String query, String area) {}

 public record RestaurantDetail(String id, String name, String address, String cuisine,
                                double latitude, double longitude, double priceLevel,
                                double externalRating, String externalRatingSource, String mapUrl,
                                double distanceKm, double internalAverageRating,
                                int internalReviewCount, Review[] reviews) {}

 @GetMapping
 public Restaurant[] getAll(@RequestParam(required=false) String cuisine,
                            @RequestParam(required=false) Double minBudget,
                            @RequestParam(required=false) Double maxBudget,
                            @RequestParam(required=false) Double minimumRating,
                            @RequestParam(required=false) Double radiusKm,
                            @RequestParam(required=false) String query,
                            @RequestParam(required=false) String q,
                            @RequestParam(required=false) String area) {
  validateRange(minBudget, maxBudget, minimumRating, radiusKm);
  String effectiveQuery = query != null && !query.isBlank() ? query : q;
  return manager.filter(cuisine, minBudget, maxBudget, minimumRating, radiusKm, effectiveQuery, area);
 }

 @PostMapping("/search")
 public RestaurantManager.SearchResult search(@RequestBody(required=false) SearchRequest body) {
  if(body == null) return manager.search(null, null, null, null, null, null, null);
  validateRange(body.minBudget(), body.maxBudget(), body.minimumRating(), body.radiusKm());
  return manager.search(body.cuisine(), body.minBudget(), body.maxBudget(),
   body.minimumRating(), body.radiusKm(), body.query(), body.area());
 }

 @GetMapping("/{id}")
 public RestaurantDetail details(@PathVariable String id) {
  Restaurant r = manager.getById(id);
  if(r == null) throw new NotFoundException("NOT_FOUND", "Restaurant not found");
  Review[] revs = reviews.getByRestaurant(r.getId());
  double dist = RestaurantManager.distanceFromUmKm(r);
  double roundedDist = dist < 0 ? 0 : Math.round(dist * 10.0) / 10.0;
  return new RestaurantDetail(r.getId(), r.getName(), r.getAddress(), r.getCuisine(),
   r.getLatitude(), r.getLongitude(), r.getPriceLevel(),
   r.getExternalRating(), r.getExternalRatingSource(), r.getMapUrl(),
   roundedDist, reviews.averageRatingFor(r.getId()), revs.length, revs);
 }

 private static void validateRange(Double minBudget, Double maxBudget, Double minimumRating, Double radiusKm) {
  if(minBudget != null && minBudget < 0) throw new IllegalArgumentException("minBudget cannot be negative");
  if(maxBudget != null && maxBudget < 0) throw new IllegalArgumentException("maxBudget cannot be negative");
  if(minBudget != null && maxBudget != null && minBudget > maxBudget)
   throw new IllegalArgumentException("minBudget cannot exceed maxBudget");
  if(minimumRating != null && (minimumRating < 0 || minimumRating > 5))
   throw new IllegalArgumentException("minimumRating must be between 0 and 5");
  if(radiusKm != null && (radiusKm <= 0 || radiusKm > RestaurantManager.MAX_RADIUS_KM))
   throw new IllegalArgumentException("radiusKm must be between 0.5 and 10 km");
 }
}
