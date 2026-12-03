package com.foodnotfound.controller;
import com.foodnotfound.model.TransportJourney;
import com.foodnotfound.service.GtfsDataService;
import com.foodnotfound.service.GtfsService;
import com.foodnotfound.service.TransportationManager;
import org.springframework.web.bind.annotation.*;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController @RequestMapping("/api/transport")
public class TransportController {
 private final TransportationManager manager;
 private final GtfsService gtfs;
 private final GtfsDataService dataService;

 public TransportController(TransportationManager m, GtfsService g, GtfsDataService d) { manager = m; gtfs = g; dataService = d; }

 /**
  * Journey plan. destinationLat/Lon are optional — when supplied (from the restaurant
  * record), GTFS-backed real steps are returned when the destination is covered;
  * otherwise the response falls back to generic guidance + Google Maps link.
  */
 @GetMapping("/directions")
 public TransportJourney directions(@RequestParam String origin, @RequestParam String destination,
   @RequestParam(required = false) Double destinationLat, @RequestParam(required = false) Double destinationLon) {
  return manager.directions(origin, destination, destinationLat, destinationLon);
 }

 // Diagnostic: GTFS coverage summary (near UM) for the team/demo.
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

 // Downloads the latest official feeds from data.gov.my and hot-reloads them.
 // Atomic replace: failed downloads never corrupt the existing data.
 @PostMapping("/refresh-data")
 public Map<String, Object> refreshData() {
  GtfsDataService.RefreshResult r = dataService.refresh();
  Map<String, Object> out = new LinkedHashMap<>();
  if (r.railUpdated || r.busUpdated) out.put("reload", gtfs.reload());
  out.put("railUpdated", r.railUpdated);
  out.put("busUpdated", r.busUpdated);
  out.put("notes", r.message);
  return out;
 }
}
