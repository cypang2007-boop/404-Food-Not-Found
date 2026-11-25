package com.foodnotfound.controller;
import com.foodnotfound.model.Review;
import com.foodnotfound.service.ReviewManager;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/restaurants/{restaurantId}/reviews")
public class ReviewController {
 private final ReviewManager manager;
 public ReviewController(ReviewManager m){manager=m;}
 @GetMapping public Review[] get(@PathVariable String restaurantId){return manager.getByRestaurant(restaurantId);}
 @PostMapping public Review add(@PathVariable String restaurantId,@RequestBody Review r){
  r.setRestaurantId(restaurantId); return manager.add(r);
 }
 // TODO Member 3: photo upload and persistence.
}
