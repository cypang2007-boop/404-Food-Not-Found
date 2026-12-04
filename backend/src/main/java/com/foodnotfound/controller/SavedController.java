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
 private final com.foodnotfound.service.RideHistory rideHistory;

 public SavedController(AuthManager auth, PreferenceManager preferences, RestaurantManager restaurants,
                        CarpoolManager carpools, com.foodnotfound.service.RideHistory rideHistory) {
  this.rideHistory = rideHistory;
  this.auth = auth;
  this.preferences = preferences;
  this.restaurants = restaurants;
  this.carpools = carpools;
 }

 public record SavedRestaurant(String restaurantId, String name, String cuisine, String address, String addedAt) {}
 public record SavedTrip(String groupId, String destinationArea, String departureDateTime, String status, int memberCount, int capacity) {}
 /** AI plan B: a ride the student took (kept after the ride itself is cleaned up). */
 public record SavedRide(String groupId, String destinationArea, String restaurantId, String restaurantName,
                         String departureDateTime, String pickupPoint, int riders) {}
 public record SavedPage(List<SavedRestaurant> restaurants, List<SavedTrip> trips, SavedRide[] history) {}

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
  com.foodnotfound.service.RideHistory.Entry[] past = rideHistory.forStudent(me);
  SavedRide[] history = new SavedRide[past.length];
  for(int i=0;i<past.length;i++) {
   com.foodnotfound.service.RideHistory.Entry e = past[i];
   history[i] = new SavedRide(e.groupId(), e.area(), e.restaurantId(), e.restaurantName(), e.departure(), e.pickup(), e.riders());
  }
  return new SavedPage(favs, trips, history);
 }
}
