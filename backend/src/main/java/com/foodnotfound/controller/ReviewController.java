package com.foodnotfound.controller;

import com.foodnotfound.model.Review;
import com.foodnotfound.service.AuthManager;
import com.foodnotfound.service.NotFoundException;
import com.foodnotfound.service.RestaurantManager;
import com.foodnotfound.service.ReviewManager;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

/**
 * First-party internal restaurant reviews (contract: starRating 1-5 compulsory, comment/photo optional).
 */
@RestController @RequestMapping("/api/restaurants/{restaurantId}/reviews")
public class ReviewController {
 private final ReviewManager manager;
 private final RestaurantManager restaurants;
 private final AuthManager auth;

 public ReviewController(ReviewManager manager, RestaurantManager restaurants, AuthManager auth) {
  this.manager = manager;
  this.restaurants = restaurants;
  this.auth = auth;
 }

 @GetMapping
 public Review[] get(@PathVariable String restaurantId) {
  return manager.getByRestaurant(restaurantId);
 }

 @PostMapping @ResponseStatus(HttpStatus.CREATED)
 public Review add(@PathVariable String restaurantId,
                   @RequestHeader(value="Authorization", required=false) String authHeader,
                   @RequestBody(required=false) Review r) {
  String me = auth.requireUser(authHeader);
  if(r == null) throw new IllegalArgumentException("Review payload is required");
  AuthManager.requireSameUser(me, r.getUserId());
  if(restaurants.getById(restaurantId) == null)
   throw new NotFoundException("NOT_FOUND", "Restaurant not found");
  r.setRestaurantId(restaurantId);
  r.setUserId(me);
  return manager.add(r);
 }
}
