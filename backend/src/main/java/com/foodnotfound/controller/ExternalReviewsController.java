package com.foodnotfound.controller;
import com.foodnotfound.service.AdminRestaurantService;
import com.foodnotfound.service.GoogleGuard;
import com.foodnotfound.service.GooglePlacesService;
import com.foodnotfound.service.PlaceIdLinks;
import com.foodnotfound.util.TimeUtil;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;

/**
 * External reviews support (team decision: Google Places UI Kit route).
 * The backend resolves the restaurant's Google Place ID (Text Search, IDs only);
 * the FRONTEND renders the rating/review card itself with Google's Places UI Kit element.
 * Google renders the content client-side, so no review text ever passes through or is stored by this backend.
 * Response shape follows docs/TEAM_API_CONTRACT.md; "reasonCode" is added for the page.
 *
 * Every Google card the page shows asks here first, so GoogleGuard can count it: the on/off switch, the daily
 * limits and the per-visitor speed limit all apply. Place IDs are kept in PlaceIdLinks, so each restaurant is
 * searched once instead of on every open.
 */
@RestController @RequestMapping("/api/restaurants/{restaurantId}")
public class ExternalReviewsController {
 private final GooglePlacesService places;
 private final AdminRestaurantService restaurantData;
 private final GoogleGuard guard;
 private final PlaceIdLinks links;

 public ExternalReviewsController(GooglePlacesService p, AdminRestaurantService r, GoogleGuard g, PlaceIdLinks l){
  places=p; restaurantData=r; guard=g; links=l;
 }

 /**
  * The answer: either available=true with the place, or available=false with a reason code and reason.
  * Fields that don't apply are left out of the JSON (the same shape the page always got).
  */
 @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
 public record ExternalReviews(boolean available, String restaurantName, String placeId, String uiKitUsage,
                               String reasonCode, String reason) {}

 @GetMapping("/external-reviews")
 public ExternalReviews externalReviews(@PathVariable String restaurantId, HttpServletRequest request) {
  if (!guard.isEnabled()) return unavailable("OFF", "Google is switched off on this server");
  if (!places.isConfigured()) return unavailable("NO_KEY", "Google Places API key not configured");
  // Read-only lookup of the restaurant's name and coordinates from the shared dataset.
  AdminRestaurantService.RestaurantLocation loc = restaurantData.findLocation(restaurantId);
  if (loc == null) return unavailable("NOT_FOUND", "Restaurant not found in dataset");

  PlaceIdLinks.Link link = links.get(restaurantId);
  if (link == null || link.stale(TimeUtil.now().toLocalDate())) {
   GoogleGuard.Verdict v = guard.trySearch();
   if (v != GoogleGuard.Verdict.OK) return limited(v);
   String found = places.findPlaceIdOnly(loc.name, loc.lat, loc.lon);
   if (found == null) return unavailable("ERROR", "Google Places lookup failed"); // an error is not remembered
   link = links.put(restaurantId, found);
  }
  if (link.placeId() == null) return unavailable("NO_MATCH", "No Google Places match");

  GoogleGuard.Verdict v = guard.tryCard(request.getRemoteAddr());
  if (v != GoogleGuard.Verdict.OK) return limited(v);
  // Usage instructions for the frontend (Places UI Kit, no persistence of Google content).
  return new ExternalReviews(true, loc.name, link.placeId(),
   "Render with <gmp-place-details> / <gmp-place-details-compact> and keep Google's attribution", null, null);
 }

 private static ExternalReviews limited(GoogleGuard.Verdict v) {
  return switch (v) {
   case OFF -> unavailable("OFF", "Google is switched off on this server");
   case TOO_FAST -> unavailable("TOO_FAST", "Too many Google cards in a minute; try again shortly");
   default -> unavailable("DAILY_LIMIT", "Today's Google limit is reached; it resets tomorrow");
  };
 }

 private static ExternalReviews unavailable(String code, String reason) {
  return new ExternalReviews(false, null, null, null, code, reason);
 }
}
