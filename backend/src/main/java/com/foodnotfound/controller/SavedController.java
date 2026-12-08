package com.foodnotfound.controller;

import com.foodnotfound.model.Restaurant;
import com.foodnotfound.service.AuthManager;
import com.foodnotfound.service.CarpoolManager;
import com.foodnotfound.service.PreferenceManager;
import com.foodnotfound.service.RestaurantManager;
import org.springframework.web.bind.annotation.*;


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
 private com.foodnotfound.service.SavedRoutes savedRoutes;
 @org.springframework.beans.factory.annotation.Autowired(required=false)
 public void setSavedRoutes(com.foodnotfound.service.SavedRoutes r) { this.savedRoutes = r; }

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
 /** routes: bus and train trips kept from Plan (saved_routes.txt). */
 public record SavedPage(SavedRestaurant[] restaurants, SavedTrip[] trips, SavedRide[] history,
                         com.foodnotfound.service.SavedRoutes.Route[] routes) {}
 /** What "Save trip" in Plan sends. */
 public record RouteBody(String restaurantId, String placeName, String destinationArea, String origin, String[] lines,
                         Integer minutes, Integer fareSen) {}

 @GetMapping
 public SavedPage saved(@RequestHeader(value="Authorization", required=false) String authHeader) {
  String me = auth.requireUser(authHeader);
  PreferenceManager.Summary s = preferences.summary(me);
  SavedRestaurant[] favs = new SavedRestaurant[s.favourites.length];
  for(int i=0;i<favs.length;i++) {
   PreferenceManager.Item f = s.favourites[i];
   String rid = f.value();
   if(rid.startsWith("restaurant:")) rid = rid.substring(11);
   else if(rid.startsWith("favourite:")) rid = rid.substring(10);
   Restaurant r = restaurants.getById(rid);
   favs[i] = new SavedRestaurant(rid, r!=null ? r.getName() : f.label(), r!=null ? r.getCuisine() : "", r!=null ? r.getAddress() : "", f.label());
  }
  com.foodnotfound.model.CarpoolGroup[] groups = carpools.getGroupsFor(me);
  SavedTrip[] trips = new SavedTrip[groups.length];
  for(int i=0;i<groups.length;i++) {
   com.foodnotfound.model.CarpoolGroup g = groups[i];
   trips[i] = new SavedTrip(g.getGroupId(), g.getDestinationArea(), g.getDepartureDateTime(), g.getStatus(), g.getMemberCount(), g.getCapacity());
  }
  com.foodnotfound.service.RideHistory.Entry[] past = rideHistory.forStudent(me);
  SavedRide[] history = new SavedRide[past.length];
  for(int i=0;i<past.length;i++) {
   com.foodnotfound.service.RideHistory.Entry e = past[i];
   history[i] = new SavedRide(e.groupId(), e.area(), e.restaurantId(), e.restaurantName(), e.departure(), e.pickup(), e.riders());
  }
  com.foodnotfound.service.SavedRoutes.Route[] routes = savedRoutes == null ? new com.foodnotfound.service.SavedRoutes.Route[0] : savedRoutes.forStudent(me);
  return new SavedPage(favs, trips, history, routes);
 }

 /** Keeps a bus/train route from Plan. Postcondition: 201 with the saved route (the same one if already kept). */
 @PostMapping("/routes")
 @ResponseStatus(org.springframework.http.HttpStatus.CREATED)
 public com.foodnotfound.service.SavedRoutes.Route saveRoute(@RequestBody RouteBody b,
                                                           @RequestHeader(value="Authorization", required=false) String authHeader) {
  String me = auth.requireUser(authHeader);
  if(b == null || savedRoutes == null) throw new com.foodnotfound.service.TransitException("Nothing to save");
  return savedRoutes.add(me, b.restaurantId(), b.placeName(), b.destinationArea(), b.origin(), b.lines(),
   b.minutes() == null ? 0 : b.minutes(), b.fareSen() == null ? -1 : b.fareSen());
 }

 /** Removes one of your saved routes. */
 @DeleteMapping("/routes/{id}")
 public void removeRoute(@PathVariable String id, @RequestHeader(value="Authorization", required=false) String authHeader) {
  String me = auth.requireUser(authHeader);
  if(savedRoutes == null || !savedRoutes.remove(me, id))
   throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND, "That saved trip isn't yours or is gone");
 }
}
