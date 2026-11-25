package com.foodnotfound.controller;
import com.foodnotfound.model.TransportJourney;
import com.foodnotfound.service.TransportationManager;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/transport")
public class TransportController {
 private final TransportationManager manager;
 public TransportController(TransportationManager m){manager=m;}
 @GetMapping("/directions") public TransportJourney directions(@RequestParam String origin,@RequestParam String destination){
  return manager.directionsFallback(origin,destination);
 }
 // TODO Member 3: POST /public with supported transit itinerary.
}
