package com.foodnotfound.service;

import com.foodnotfound.model.TransportJourney;
import com.foodnotfound.util.AreaDirectory;
import org.springframework.stereotype.Service;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Public transport route guidance from Universiti Malaya to KL/PJ dining hubs,
 * paired with a Google Maps transit directions link for live departures.
 * Member 3: when the restaurant's coordinates are known and GTFS (Prasarana via data.gov.my, CC BY 4.0)
 * has a rail station or bus stop within walking distance, the steps come from that data instead.
 */
@Service
public class TransportationManager {
 private static final String DEFAULT_ORIGIN = "Universiti Malaya";
 private static final double WALK_KM = 1.2;      // a rail station this close counts as "served by rail"
 private static final double BUS_WALK_KM = 0.5;
 private static final double UM_LAT_C = 3.1205, UM_LON_C = 101.6575; // UM reference point for origin-side stop lookup

 private final GtfsService gtfs; // null in unit tests: curated guidance only

 public TransportationManager() { this(null); }
 @org.springframework.beans.factory.annotation.Autowired
 public TransportationManager(GtfsService gtfs) { this.gtfs = gtfs; }

 public TransportJourney directionsFallback(String origin, String destination) {
  return planPublicTransit(origin, destination);
 }

 /** GTFS-backed steps when the destination is near a rail station or bus stop; otherwise the curated plan. */
 public TransportJourney directions(String origin, String destination, Double destLat, Double destLon) {
  TransportJourney j = planPublicTransit(origin, destination); // validates input, builds the Maps link
  if(gtfs == null || !gtfs.isLoaded() || destLat == null || destLon == null) return j;
  String from = j.getOrigin(), to = j.getDestination();
  GtfsService.Stop rail = gtfs.nearestRailStop(destLat, destLon, WALK_KM);
  if(rail != null) {
   long m = Math.round(rail.distanceKm * 1000);
   List<String> steps = new ArrayList<>();
   steps.add("Walk to the nearest bus stop / station near " + from + ".");
   steps.add("By rail: take " + gtfs.railRouteName(rail.line) + " to " + rail.name + " station (about " + m + " m walk from the destination).");
   steps.add("Alight at " + rail.name + " and walk about " + m + " m to " + to + ".");
   steps.add("Use the Google Maps link for exact departure times and step-by-step navigation.");
   j.setSteps(steps);
   j.setSummary("Supported public transport route (rail, GTFS data: Prasarana via data.gov.my, CC BY 4.0). "
    + "Times are not shown in-app; use the Google Maps link for live departures.");
   return j;
  }
  GtfsService.Stop bus = gtfs.nearestBusStop(destLat, destLon, BUS_WALK_KM);
  if(bus != null) {
   List<String> steps = new ArrayList<>();
   steps.add("Walk to the nearest bus stop near " + from + ".");
   steps.add(busStep(bus));
   steps.add("Alight near " + to + " and walk the remaining distance.");
   steps.add("Use the Google Maps link for live bus numbers, departure times and navigation.");
   j.setSteps(steps);
   j.setSummary("Supported public transport route (bus corridor, GTFS data: Prasarana via data.gov.my, CC BY 4.0). "
    + "In-app steps are indicative; the Google Maps link has live schedules.");
  }
  return j;
 }

 /**
  * Member 3 (cbf3ed2): the exact bus number when one GTFS route serves both a stop near UM and the stop near the
  * destination; else one route with one transfer; else the corridor sentence. All from the official GTFS feed.
  */
 private String busStep(GtfsService.Stop bus) {
  String generic = "By bus: Rapid KL buses serve " + bus.name + " (about " + Math.round(bus.distanceKm * 1000)
   + " m from the destination). Check the Google Maps link for the exact bus number from your origin.";
  // Origin-side routes: union of ALL bus routes serving stops within 1.2 km of UM.
  String[] originRoutes = gtfs.routesServingArea(UM_LAT_C, UM_LON_C, 1.2);
  if (originRoutes.length == 0) return generic;
  String busLine = GtfsService.firstCommonRoute(originRoutes, gtfs.routesServing(bus.id));
  if (busLine != null) {
   String number = gtfs.busRouteNumber(busLine);
   String longName = gtfs.busRouteLongName(busLine);
   return "One verified option from GTFS data: take bus " + (number != null ? number : busLine)
    + (longName != null ? " (" + longName + ")" : "")
    + " towards " + bus.name + " (the stop is about " + Math.round(bus.distanceKm * 1000) + " m from the destination).";
  }
  GtfsService.Transfer tr = gtfs.findTransfer(originRoutes, gtfs.routesServing(bus.id), 1);
  if (tr == null) return generic;
  String n1 = gtfs.busRouteNumber(tr.fromRoute), n2 = gtfs.busRouteNumber(tr.toRoute);
  return "One verified option from GTFS data (with one transfer): take bus " + n1
   + " to " + tr.transferStopName + ", transfer to bus " + n2
   + ", and alight near " + bus.name + " (about " + Math.round(bus.distanceKm * 1000) + " m from the destination).";
 }

 public TransportJourney planPublicTransit(String origin, String destination) {
  String cleanOrigin = cleanPlace(origin, DEFAULT_ORIGIN);
  String cleanDest = cleanPlace(destination, null);
  if(cleanDest == null) throw new IllegalArgumentException("Destination is required");
  if(cleanOrigin.length() > 120 || cleanDest.length() > 120)
   throw new IllegalArgumentException("Origin and destination must be at most 120 characters");

  String area = AreaDirectory.findInText(cleanDest);
  if(area == null) area = AreaDirectory.canonicalName(cleanDest);
  String key = AreaDirectory.key(area);

  TransportJourney j = new TransportJourney();
  j.setOrigin(cleanOrigin);
  j.setDestination(cleanDest);
  j.setDirectionsUrl("https://www.google.com/maps/dir/?api=1&origin="
   + URLEncoder.encode(cleanOrigin + ", Kuala Lumpur", StandardCharsets.UTF_8)
   + "&destination=" + URLEncoder.encode(cleanDest + ", Malaysia", StandardCharsets.UTF_8)
   + "&travelmode=transit");

  List<String> steps = stepsFor(key, cleanOrigin, area);
  j.setSteps(steps);
  j.setSummary(summaryFor(key, area));
  return j;
 }

 private static List<String> stepsFor(String key, String origin, String area) {
  return switch(key) {
   case "ss2", "seapark", "tamanparamount" -> List.of(
    "Board UM Shuttle or RapidKL T789 from " + origin + " to LRT Universiti.",
    "Take the LRT Kelana Jaya Line (towards Putra Heights) to LRT Taman Bahagia (3 stops).",
    "Transfer to RapidKL feeder bus T789 / T790 or walk ~12 min into " + area + ".",
    "Estimated total: 25–35 min · ESTIMATE RM2.50–RM4.00 per trip."
   );
   case "section14", "section17", "jayaone" -> List.of(
    "Take RapidKL T789 / T815 from " + origin + " towards Section 14 / Jaya One.",
    "Alternatively, take LRT Kelana Jaya Line from LRT Universiti to LRT Asia Jaya (2 stops), then RapidKL T787.",
    "Estimated total: 18–30 min · ESTIMATE RM1.50–RM3.00 per trip."
   );
   case "midvalley", "bangsarsouth", "kerinchi" -> List.of(
    "Board RapidKL T789 from " + origin + " to LRT Kerinchi or KL Gateway–Universiti.",
    "For Mid Valley, take LRT Kelana Jaya Line (towards Gombak) 1–2 stops to LRT Abdullah Hukum and cross the pedestrian bridge.",
    "Estimated total: 15–25 min · ESTIMATE RM1.60–RM3.00 per trip."
   );
   case "bangsar" -> List.of(
    "Take RapidKL T789 from " + origin + " to LRT Universiti.",
    "Ride LRT Kelana Jaya Line (towards Gombak) 3 stops to LRT Bangsar, or take RapidKL 751 along Jalan Bangsar.",
    "Estimated total: 18–25 min · ESTIMATE RM1.80–RM2.50 per trip."
   );
   case "klsentral", "brickfields" -> List.of(
    "Take RapidKL T789 from " + origin + " to LRT Universiti.",
    "Ride LRT Kelana Jaya Line (towards Gombak) 4 stops directly to KL Sentral (walk via NU Sentral into Brickfields).",
    "Estimated total: 20–28 min · ESTIMATE RM2.00–RM2.80 per trip."
   );
   case "ttdi", "damansarauptown", "damansarautama" -> List.of(
    "Take RapidKL T815 from UM to MRT Phileo Damansara (via Section 16 / Eastin).",
    "Ride MRT Kajang Line (towards Kwasa Damansara) 1 stop to MRT TTDI, then walk or take T813 to Uptown/Utama.",
    "Estimated total: 25–38 min · ESTIMATE RM2.50–RM4.20 per trip."
   );
   case "bukitbintang" -> List.of(
    "Take RapidKL T789 from " + origin + " to LRT Universiti and ride LRT Kelana Jaya Line to Pasar Seni (5 stops).",
    "Interchange inside Pasar Seni to MRT Kajang Line (towards Kajang) 2 stops to MRT Bukit Bintang.",
    "Estimated total: 30–40 min · ESTIMATE RM3.00–RM4.50 per trip."
   );
   case "ss15" -> List.of(
    "Take RapidKL T789 from " + origin + " to LRT Universiti.",
    "Ride LRT Kelana Jaya Line (towards Putra Heights) 7 stops directly to LRT SS15.",
    "Estimated total: 28–38 min · ESTIMATE RM2.80–RM3.80 per trip."
   );
   default -> List.of(
    "Walk or take UM Shuttle / RapidKL T789 from " + origin + " to LRT Universiti (Kelana Jaya Line) or RapidKL T815 to MRT Phileo Damansara.",
    "Check live bus and train arrival times in Google Maps transit directions before heading out to " + area + ".",
    "Typical Klang Valley transit fare: ESTIMATE RM2.00–RM4.50 per trip."
   );
  };
 }

 private static String summaryFor(String key, String area) {
  return switch(key) {
   case "midvalley", "bangsarsouth", "kerinchi", "bangsar" ->
    "Suggested UM → " + area + " transit route via LRT Kelana Jaya Line / RapidKL T789 (15–25 min typical · ESTIMATE RM1.60–RM3.00). Check Google Maps for live timings.";
   case "klsentral", "brickfields" ->
    "Suggested UM → " + area + " transit route via LRT Universiti to KL Sentral (20–28 min typical · ESTIMATE RM2.00–RM2.80). Check Google Maps for live timings.";
   case "ss2", "seapark", "tamanparamount", "section14", "section17", "jayaone" ->
    "Suggested UM → " + area + " transit route via RapidKL T789/T815 or LRT Kelana Jaya Line (18–35 min typical · ESTIMATE RM1.50–RM4.00). Check Google Maps for live timings.";
   case "ttdi", "damansarauptown", "damansarautama", "bukitbintang", "ss15" ->
    "Suggested UM → " + area + " transit route via LRT Kelana Jaya / MRT Kajang Line (25–40 min typical · ESTIMATE RM2.50–RM4.50). Check Google Maps for live timings.";
   default ->
    "Suggested UM → " + area + " transit guidance via LRT Universiti / MRT Phileo Damansara (ESTIMATE RM2.00–RM4.50). Open Google Maps for live step-by-step transit.";
  };
 }

 private static String cleanPlace(String value, String fallback) {
  if(value == null || value.isBlank()) return fallback;
  return value.trim().replaceAll("\\s+", " ");
 }
}
