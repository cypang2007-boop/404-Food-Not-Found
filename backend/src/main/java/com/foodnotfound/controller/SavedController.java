package com.foodnotfound.controller;

import com.foodnotfound.model.Restaurant;
import com.foodnotfound.service.AuthManager;
import com.foodnotfound.service.CarpoolManager;
import com.foodnotfound.service.PreferenceManager;
import com.foodnotfound.service.RestaurantManager;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.List;

/**
 * Saved list (spec v4): your favourite restaurants (from "Save" in Food)
 * plus your active trips — one page, the things you kept.
 */
@RestController @RequestMapping("/api/saved")
public class SavedController {
 private final AuthManager auth;
 private final PreferenceManager preferences;
 private final RestaurantManager restaurants;
 private final CarpoolManager carpools;

 public SavedController(AuthManager auth, PreferenceManager preferences, RestaurantManager restaurants,
                        CarpoolManager carpools) {
  this.auth = auth;
  this.preferences = preferences;
  this.restaurants = restaurants;
  this.carpools = carpools;
 }

 public record SavedRestaurant(String restaurantId, String name, String cuisine, String address, String addedAt) {}
 public record SavedTrip(String groupId, String destinationArea, String departureDateTime, String status, int memberCount, int capacity) {}
 public record SavedPage(List<SavedRestaurant> restaurants, List<SavedTrip> trips) {}

 @GetMapping
 public SavedPage saved(@RequestHeader(value="Authorization", required=false) String authHeader) {
  String me = auth.requireUser(authHeader);
  List<SavedRestaurant> favs = new ArrayList<>();
  PreferenceManager.Summary s = preferences.summary(me);
  for(PreferenceManager.Item f : s.favourites) {
   String rid = f.value();
   if(rid.startsWith("restaurant:")) rid = rid.substring(11);
   else if(rid.startsWith("favourite:")) rid = rid.substring(10);
   Restaurant r = restaurants.getById(rid);
   favs.add(new SavedRestaurant(rid, r!=null ? r.getName() : f.label(), r!=null ? r.getCuisine() : "", r!=null ? r.getAddress() : "", f.label()));
  }
  List<SavedTrip> trips = new ArrayList<>();
  for(com.foodnotfound.model.CarpoolGroup g : carpools.getGroupsFor(me)) {
   trips.add(new SavedTrip(g.getGroupId(), g.getDestinationArea(), g.getDepartureDateTime(), g.getStatus(), g.getMemberCount(), g.getCapacity()));
  }
  return new SavedPage(favs, trips);
 }
}
