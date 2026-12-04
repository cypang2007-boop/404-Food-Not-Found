package com.foodnotfound.service;
import com.foodnotfound.model.TransportJourney;
import org.springframework.stereotype.Service;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;

/**
 * Public transport journey logic (team decision: GTFS open data from data.gov.my).
 * When the destination has a rail/bus stop within walking distance (GTFS coverage),
 * real steps are assembled: walk to stop -> line name -> Maps link. Otherwise the
 * response gracefully falls back to generic guidance + the always-available
 * Google Maps transit link (the "supported cases" boundary).
 * Attribution for GTFS data (CC BY 4.0) is included in every journey summary.
 */
@Service
public class TransportationManager {
 private static final double WALK_KM = 1.2; // supported-case boundary: destination within 1.2 km of a rail stop
 private static final double UM_LAT_C = 3.1205, UM_LON_C = 101.6575; // UM reference point for origin-side stop lookup

 private final GtfsService gtfs;
 public TransportationManager(GtfsService g) { gtfs = g; }

 public TransportJourney directions(String origin, String destination, Double destLat, Double destLon) {
  TransportJourney j = new TransportJourney();
  j.setOrigin(origin);
  j.setDestination(destination);
  j.setDirectionsUrl("https://www.google.com/maps/dir/?api=1&origin="
   + URLEncoder.encode(origin, StandardCharsets.UTF_8) + "&destination="
   + URLEncoder.encode(destination, StandardCharsets.UTF_8) + "&travelmode=transit");

  if (gtfs.isLoaded() && destLat != null && destLon != null) {
   GtfsService.Stop rail = gtfs.nearestRailStop(destLat, destLon, WALK_KM);
   if (rail != null) {
    ArrayList<String> steps = new ArrayList<>();
    steps.add("Walk to the nearest bus stop / station near " + origin + ".");
    steps.add("By rail: take " + gtfs.railRouteName(rail.line) + " to " + rail.name
     + " station (about " + Math.round(rail.distanceKm * 1000) + " m walk from the destination).");
    steps.add("Alight at " + rail.name + " and walk about " + Math.round(rail.distanceKm * 1000)
     + " m to " + destination + ".");
    steps.add("Use the Google Maps link for exact departure times and step-by-step navigation.");
    j.setSteps(steps);
    j.setSummary("Supported public transport route (rail, GTFS data: Prasarana via data.gov.my, CC BY 4.0). "
     + "Times are not shown in-app; use the Google Maps link for live departures.");
    return j;
   }
   // Bus fallback: bus stops are dense in KL, so mention the nearest bus corridor if any.
   GtfsService.Stop bus = gtfs.nearestBusStop(destLat, destLon, 0.5);
   if (bus != null) {
    ArrayList<String> steps = new ArrayList<>();
    // Try to resolve exact bus number(s): routes serving the destination stop ∩ routes
    // serving stops near the origin area. All data comes from the official GTFS feed.
    // Origin-side routes: union of ALL bus routes serving stops within 1.2 km of UM.
    String[] originRoutes = gtfs.routesServingArea(UM_LAT_C, UM_LON_C, 1.2);
    String busLine = (originRoutes.length > 0)
     ? GtfsService.firstCommonRoute(originRoutes, gtfs.routesServing(bus.id)) : null;
    steps.add("Walk to the nearest bus stop near " + origin + ".");
    if (busLine != null) {
     String number = gtfs.busRouteNumber(busLine);
     String longName = gtfs.busRouteLongName(busLine);
     steps.add("One verified option from GTFS data: take bus " + (number != null ? number : busLine)
      + (longName != null ? " (" + longName + ")" : "")
      + " towards " + bus.name + " (the stop is about " + Math.round(bus.distanceKm * 1000) + " m from the destination).");
    } else if (originRoutes.length > 0) {
     GtfsService.Transfer t = gtfs.findTransfer(
      originRoutes, gtfs.routesServing(bus.id), 1);
     if (t != null) {
      String n1 = gtfs.busRouteNumber(t.fromRoute), n2 = gtfs.busRouteNumber(t.toRoute);
      steps.add("One verified option from GTFS data (with one transfer): take bus " + n1
       + " to " + t.transferStopName + ", transfer to bus " + n2
       + ", and alight near " + bus.name + " (about " + Math.round(bus.distanceKm * 1000) + " m from the destination).");
     } else {
      steps.add("By bus: Rapid KL buses serve " + bus.name + " (about " + Math.round(bus.distanceKm * 1000)
       + " m from the destination). Check the Google Maps link for the exact bus number from your origin.");
     }
    } else {
     steps.add("By bus: Rapid KL buses serve " + bus.name + " (about " + Math.round(bus.distanceKm * 1000)
      + " m from the destination). Check the Google Maps link for the exact bus number from your origin.");
    }
    steps.add("Alight near " + destination + " and walk the remaining distance.");
    steps.add("Use the Google Maps link for live bus numbers, departure times and navigation.");
    j.setSteps(steps);
    j.setSummary("Supported public transport route (bus corridor, GTFS data: Prasarana via data.gov.my, CC BY 4.0). "
     + "In-app steps are indicative; the Google Maps link has live schedules.");
    return j;
   }
  }

  // Fallback (outside GTFS-supported area or data unavailable): generic guidance + Maps link.
  ArrayList<String> steps = new ArrayList<>();
  steps.add("Walk to the nearest bus stop or LRT/MRT station near " + origin + ".");
  steps.add("Take the suggested route shown in the Google Maps directions link (bus / LRT / MRT / monorail as applicable).");
  steps.add("Alight at the stop nearest to " + destination + " and walk to the destination.");
  j.setSteps(steps);
  j.setSummary("General public transport guidance (Klang Valley). Detailed transit steps are not available "
   + "for this destination yet; the Google Maps link has verified step-by-step directions.");
  return j;
 }

 // Kept for backward compatibility with existing callers/tests (no coordinates -> fallback).
 public TransportJourney directionsFallback(String origin, String destination) {
  return directions(origin, destination, null, null);
 }
}
