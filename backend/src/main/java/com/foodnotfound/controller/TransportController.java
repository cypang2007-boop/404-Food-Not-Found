package com.foodnotfound.controller;

import com.foodnotfound.model.TransportJourney;
import com.foodnotfound.service.TransportationManager;
import org.springframework.web.bind.annotation.*;

/**
 * Public transport route guidance and Google Maps transit fallback.
 */
@RestController @RequestMapping("/api/transport")
public class TransportController {
 private final TransportationManager manager;

 public TransportController(TransportationManager manager) {
  this.manager = manager;
 }

 public record TransitRequest(String origin, String destination) {}

 @GetMapping("/directions")
 public TransportJourney directions(@RequestParam(required=false) String origin,
                                    @RequestParam String destination) {
  return manager.directionsFallback(origin, destination);
 }

 @PostMapping("/public")
 public TransportJourney publicRoute(@RequestBody(required=false) TransitRequest body) {
  if(body == null) throw new IllegalArgumentException("Destination is required");
  return manager.planPublicTransit(body.origin(), body.destination());
 }
}
