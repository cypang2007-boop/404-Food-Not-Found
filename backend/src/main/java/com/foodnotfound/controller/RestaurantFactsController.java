package com.foodnotfound.controller;

import com.foodnotfound.model.EnrichmentSummary;
import com.foodnotfound.model.Restaurant;
import com.foodnotfound.service.EnrichmentService;
import com.foodnotfound.service.OutletLinks;
import com.foodnotfound.service.RestaurantManager;
import com.foodnotfound.util.OutletFacts;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

/**
 * The facts a restaurant card shows next to its price: phone, menu link, website and opening hours, for a page of
 * cards in ONE call (so 30 cards don't make 30 requests). Read-only: everything comes from Member 2's dataset and
 * enrichment files (OpenStreetMap, Overture, Foursquare, official links). A field we don't have is left out.
 */
@RestController
public class RestaurantFactsController {
 private static final int MAX_IDS = 60;
 private final RestaurantManager restaurants;
 private EnrichmentService enrichment;
 private OutletLinks links;

 public RestaurantFactsController(RestaurantManager restaurants) { this.restaurants = restaurants; }
 @Autowired(required = false)
 public void setEnrichment(EnrichmentService e) { this.enrichment = e; }
 @Autowired(required = false)
 public void setLinks(OutletLinks l) { this.links = l; }

 /** websiteUnchecked: the website came from Member 2's batch-approved list (not checked one by one); social and delivery links always do. */
 public record Facts(String id, String phone, String menuUrl, String website, String hours,
                     String[] social, String delivery, boolean websiteUnchecked) {}
 public record Request(String[] ids) {}

 /**
  * Precondition: up to 60 restaurant IDs.
  * Postcondition: one Facts per known ID (unknown IDs are skipped); empty fields are null.
  */
 @PostMapping("/api/restaurants/facts")
 public Facts[] facts(@RequestBody Request body) {
  String[] ids = body == null || body.ids() == null ? new String[0] : body.ids();
  if (ids.length > MAX_IDS) throw new IllegalArgumentException("At most " + MAX_IDS + " restaurants per request");
  Facts[] out = new Facts[ids.length];
  int n = 0;
  for (String id : ids) {
   Restaurant r = id == null ? null : restaurants.getById(id);
   if (r == null) continue;
   EnrichmentSummary e = null;
   try { e = enrichment == null ? null : enrichment.enrichmentFor(r.getId()); } catch (RuntimeException ignored) { }
   String website = OutletFacts.website(r);
   boolean unchecked = false;
   if (website == null && links != null) { website = links.website(r.getId()); unchecked = website != null; }
   String[] social = links == null ? new String[0] : links.social(r.getId());
   String delivery = links == null ? null : links.delivery(r.getId());
   out[n++] = new Facts(r.getId(), OutletFacts.phone(e), OutletFacts.menu(e), website, OutletFacts.hours(r), social, delivery, unchecked);
  }
  return java.util.Arrays.copyOf(out, n);
 }
}
