package com.foodnotfound.service;
import com.foodnotfound.model.Restaurant;
import org.springframework.stereotype.Service;
@Service
public class RestaurantManager {
 // Assignment requirement demonstration: plain array + separate counter.
 private final Restaurant[] restaurants = new Restaurant[500];
 private int restaurantCount = 0;
 public Restaurant[] getAll() {
  Restaurant[] result = new Restaurant[restaurantCount];
  for(int i=0;i<restaurantCount;i++) result[i]=restaurants[i];
  return result;
 }
 public void add(Restaurant r) {
  if(restaurantCount>=restaurants.length) throw new IllegalStateException("Restaurant storage full");
  restaurants[restaurantCount++]=r;
 }
 // TODO Member 2: OSM loading, UM 10km boundary, campus exclusion, deduplication,
 // cuisine/budget/rating filters, exact/partial matches and progressive relaxation.
}
