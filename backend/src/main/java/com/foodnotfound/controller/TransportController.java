package com.foodnotfound.controller;

import com.foodnotfound.model.TransportJourney;
import com.foodnotfound.service.AdminAccess;
import com.foodnotfound.service.GtfsDataService;
import com.foodnotfound.service.GtfsService;
import com.foodnotfound.service.TransportationManager;
import org.springframework.web.bind.annotation.*;

/**
 * Public transport route guidance. With the restaurant's coordinates, steps come from GTFS
 * (Member 3: Prasarana via data.gov.my, CC BY 4.0); otherwise curated UM routes. Always a Google Maps link.
 */
@RestController @RequestMapping("/api/transport")
public class TransportController {
 private final TransportationManager manager;
 private final GtfsService gtfs;
 private final GtfsDataService dataService;
 private final AdminAccess admins;

 public TransportController(TransportationManager manager, GtfsService gtfs, GtfsDataService dataService, AdminAccess admins) {
  this.manager = manager;
  this.gtfs = gtfs;
  this.dataService = dataService;
  this.admins = admins;
 }

 public record TransitRequest(String origin, String destination, Double destinationLat, Double destinationLon) {}

 @GetMapping("/directions")
 public TransportJourney directions(@RequestParam(required=false) String origin,
                                    @RequestParam String destination,
                                    @RequestParam(required=false) Double destinationLat,
                                    @RequestParam(required=false) Double destinationLon) {
  return manager.directions(origin, destination, destinationLat, destinationLon);
 }

 @PostMapping("/public")
 public TransportJourney publicRoute(@RequestBody(required=false) TransitRequest body) {
  if(body == null) throw new IllegalArgumentException("Destination is required");
  return manager.directions(body.origin(), body.destination(), body.destinationLat(), body.destinationLon());
 }

 /** GTFS coverage near UM, for the team and the demo. */
 public record Status(boolean gtfsLoaded, int railStops, int busStops, int railStopsWithin2kmOfUM,
                      int busStopsWithin2kmOfUM, String dataCredit) {}
 @GetMapping("/status")
 public Status status() {
  int[] c = gtfs.coverageSummary();
  return new Status(gtfs.isLoaded(), c[0], c[1], c[2], c[3], "GTFS static data: Prasarana Malaysia via data.gov.my (CC BY 4.0)");
 }

 /** Admins only: downloads the latest official feeds from data.gov.my and hot-reloads them (atomic replace). */
 /** reload is only there when a feed changed (left out of the JSON otherwise). */
 @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
 public record Refresh(String reload, boolean railUpdated, boolean busUpdated, String notes) {}
 @PostMapping("/refresh-data")
 public Refresh refreshData(@RequestHeader(value="Authorization", required=false) String authHeader) {
  admins.requireAdmin(authHeader);
  GtfsDataService.RefreshResult r = dataService.refresh();
  String reload = r.railUpdated || r.busUpdated ? gtfs.reload() : null;
  return new Refresh(reload, r.railUpdated, r.busUpdated, r.message);
 }
}
