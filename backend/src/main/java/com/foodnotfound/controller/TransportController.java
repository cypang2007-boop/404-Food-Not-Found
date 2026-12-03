package com.foodnotfound.controller;

import com.foodnotfound.model.TransportJourney;
import com.foodnotfound.service.AdminAccess;
import com.foodnotfound.service.GtfsDataService;
import com.foodnotfound.service.GtfsService;
import com.foodnotfound.service.TransportationManager;
import org.springframework.web.bind.annotation.*;
import java.util.LinkedHashMap;
import java.util.Map;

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
 @GetMapping("/status")
 public Map<String, Object> status() {
  Map<String, Object> out = new LinkedHashMap<>();
  out.put("gtfsLoaded", gtfs.isLoaded());
  int[] c = gtfs.coverageSummary();
  out.put("railStops", c[0]);
  out.put("busStops", c[1]);
  out.put("railStopsWithin2kmOfUM", c[2]);
  out.put("busStopsWithin2kmOfUM", c[3]);
  out.put("dataCredit", "GTFS static data: Prasarana Malaysia via data.gov.my (CC BY 4.0)");
  return out;
 }

 /** Admins only: downloads the latest official feeds from data.gov.my and hot-reloads them (atomic replace). */
 @PostMapping("/refresh-data")
 public Map<String, Object> refreshData(@RequestHeader(value="Authorization", required=false) String authHeader) {
  admins.requireAdmin(authHeader);
  GtfsDataService.RefreshResult r = dataService.refresh();
  Map<String, Object> out = new LinkedHashMap<>();
  if (r.railUpdated || r.busUpdated) out.put("reload", gtfs.reload());
  out.put("railUpdated", r.railUpdated);
  out.put("busUpdated", r.busUpdated);
  out.put("notes", r.message);
  return out;
 }
}
