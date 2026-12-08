package com.foodnotfound.controller;

import com.foodnotfound.exception.RestaurantNotFoundException;
import com.foodnotfound.model.MatchResult;
import com.foodnotfound.model.Restaurant;
import com.foodnotfound.service.AuthManager;
import com.foodnotfound.service.CarpoolManager;
import com.foodnotfound.service.RestaurantManager;
import com.foodnotfound.service.TravelPlanner;
import com.foodnotfound.service.assistant.WhenParser;
import com.foodnotfound.util.AreaDirectory;
import com.foodnotfound.util.TimeUtil;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

/**
 * "Getting there" for one restaurant, leaving now: the same engine as the Plan page (TravelPlanner: timetable
 * routes, fares, drive and bike times, the map lines), but without the AI summary, so it answers in about a second
 * and uses no AI quota. The Plan page stays the place for a chosen time, flexibility and the AI's words.
 */
@RestController
@RequestMapping("/api/travel")
public class TravelController {
 /** Rides leaving within this many minutes from now are offered on the Carpool tab. */
 static final int RIDES_AHEAD_MINUTES = 120;

 /** travel: the ways there; carpoolOptions: rides going soon; area: null when the dataset can't name one. */
 public record QuickTrip(TravelPlanner.TravelOptions travel, MatchResult[] carpoolOptions, String area,
                         String departureDateTime, String label, String summary) {}

 private final RestaurantManager restaurants;
 private final TravelPlanner planner;
 private final CarpoolManager carpools;
 private final AuthManager auth;

 public TravelController(RestaurantManager restaurants, TravelPlanner planner, CarpoolManager carpools, AuthManager auth) {
  this.restaurants = restaurants; this.planner = planner; this.carpools = carpools; this.auth = auth;
 }

 /**
  * GET /api/travel/restaurant/{restaurantId}
  * Precondition: restaurantId names a restaurant in the dataset (otherwise 404).
  * at (optional, "2026-12-09T08:00"): plan for that time instead of now (from now up to 7 days ahead), so Details
  * can show the journey for later, e.g. tomorrow morning when nothing runs at night.
  * Postcondition: never calls the AI; signed-in users see their own rides excluded from the options, as on Plan.
  */
 @GetMapping("/restaurant/{restaurantId}")
 public QuickTrip toRestaurant(@PathVariable String restaurantId,
                               @RequestParam(required = false) String at,
                               @RequestHeader(value = "Authorization", required = false) String authorization) {
  Restaurant r = restaurants.getById(restaurantId == null ? null : restaurantId.strip());
  if (r == null) throw new RestaurantNotFoundException(restaurantId);
  String area = narrow(AreaDirectory.findInText(r.getName()));
  if (area == null) area = narrow(AreaDirectory.findInText(r.getAddress()));
  LocalDateTime now = TimeUtil.now().truncatedTo(ChronoUnit.MINUTES);
  if (at != null && !at.isBlank()) {
   LocalDateTime when;
   try { when = LocalDateTime.parse(at.strip()).truncatedTo(ChronoUnit.MINUTES); }
   catch (java.time.format.DateTimeParseException e) { throw new IllegalArgumentException("Pick a time like 2026-12-09T08:00"); }
   if (when.isBefore(now.minusMinutes(5)) || when.isAfter(now.plusDays(7))) throw new IllegalArgumentException("Pick a time from now up to 7 days ahead");
   now = when.isBefore(now) ? now : when;
  }
  String iso = TimeUtil.minutes(now);
  TravelPlanner.TravelOptions travel = planner.plan(r, area, r.getName(), now);
  MatchResult[] rides = new MatchResult[0];
  if (area != null) {
   String user = auth.optionalUser(authorization);
   try { rides = carpools.findExplainedMatches(area, iso, 0, RIDES_AHEAD_MINUTES, null, user, r.getId()); }
   catch (IllegalArgumentException e) { rides = new MatchResult[0]; } // an area the ride board can't use: no rides
  }
  return new QuickTrip(travel, rides, area, iso, WhenParser.label(now), TravelPlanner.summary(travel, rides));
 }

 /** "Kuala Lumpur" or "Petaling Jaya" alone is too broad to match rides by (an address that says only the city). */
 static String narrow(String area) {
  return com.foodnotfound.service.SmartService.narrowArea(area);
 }

 public record NotFoundBody(String error, String message) {}
 @ExceptionHandler(RestaurantNotFoundException.class)
 public ResponseEntity<NotFoundBody> notFound(RestaurantNotFoundException e) {
  return ResponseEntity.status(HttpStatus.NOT_FOUND).body(new NotFoundBody("RESTAURANT_NOT_FOUND", e.getMessage()));
 }
}
