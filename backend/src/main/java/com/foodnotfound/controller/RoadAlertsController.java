package com.foodnotfound.controller;

import com.foodnotfound.api.RoadAlerts;
import com.foodnotfound.service.TransitException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Road warnings for a car, motorbike or bicycle trip (speed cameras, bumps, accidents, jams, road works,
 * closures, floods), for the area a planned route covers. The area is widened to a 0.01° (~1 km) grid so it
 * never tells where exactly someone is; it is used for this answer only, never saved.
 */
@RestController
@RequestMapping("/api/road")
public class RoadAlertsController {
 private final RoadAlerts alerts;

 public RoadAlertsController(RoadAlerts alerts) { this.alerts = alerts; }

 /** Precondition: an area in Malaysia, at most 0.5° on a side. Postcondition: up to 400 alerts (never null). */
 @GetMapping("/alerts")
 public RoadAlerts.Alert[] alerts(@RequestParam double south, @RequestParam double west,
                                  @RequestParam double north, @RequestParam double east) {
  double s = Math.floor(south * 100) / 100, w = Math.floor(west * 100) / 100, n = Math.ceil(north * 100) / 100, e = Math.ceil(east * 100) / 100;
  if (!(s > 1 && n < 7.5 && w > 99 && e < 120)) throw new TransitException("That area is not in Malaysia");
  if (n <= s || e <= w || n - s > 0.5 || e - w > 0.5) throw new TransitException("That area is too big for road alerts");
  return alerts.in(s, w, n, e);
 }
}
