package com.foodnotfound.service;

import com.foodnotfound.model.Restaurant;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Locale;

/**
 * Where a ride actually drops people off, from the restaurant dataset (Member 2).
 *
 * Every restaurant sits in a road-screened 300 m cluster (any two places in one cluster are at most ~300 m
 * apart) and in a draft zone. Riders going to the same cluster can share one drop-off and walk the rest.
 * Tiers, best first:
 *   SAME_DROPOFF  same cluster: one stop, everyone walks 300 m or less
 *   SAME_ZONE     same draft zone (e.g. Taman Tun Dr Ismail)
 *   NEARBY_ZONE   cluster/zone centres within {@link #NEARBY_KM}
 * Places the dataset doesn't know (free text like "Mid Valley") return null, and CarpoolManager falls back to
 * AreaDirectory. Zones are a DRAFT and walking is unverified, so the UI says "approximate area, check access".
 *
 * Built once at startup; plain arrays + counters (assignment rule). Read-only afterwards, so no locking.
 */
@Service
public class DropoffDirectory {
 public static final double NEARBY_KM = 1.5;
 /** Straight-line km × this ≈ road km in KL/PJ; fares built on it are always labelled "estimate". */
 public static final double ROAD_FACTOR = 1.3;
 /** G01 UM KL Gate, the dataset's distance reference and the usual car pick-up. */
 static final double GATE_LAT = 3.118731, GATE_LON = 101.662779;

 public enum Tier { SAME_DROPOFF, SAME_ZONE, NEARBY_ZONE, NONE }

 /** A resolved destination: a cluster (from a restaurant) or a whole zone (from a typed zone name). */
 public record Place(String clusterId, String zoneId, String zoneName, double latitude, double longitude) {}

 private final String[] clusterIds, clusterZoneIds;
 private final double[] clusterLat, clusterLon;
 private final int[] clusterSize;
 private int clusterCount;

 private final String[] zoneIds, zoneNames;
 private final double[] zoneLat, zoneLon;
 private final int[] zoneSize;
 private int zoneCount;

 private final String[] restaurantIds, restaurantNames;
 private final int[] restaurantCluster, restaurantZone;
 private int restaurantCount;

 @Autowired
 public DropoffDirectory(RestaurantManager restaurants) { this(restaurants.getAll()); }

 public DropoffDirectory(Restaurant[] rows) {
  int n = rows.length;
  clusterIds = new String[n]; clusterZoneIds = new String[n];
  clusterLat = new double[n]; clusterLon = new double[n]; clusterSize = new int[n];
  zoneIds = new String[n]; zoneNames = new String[n];
  zoneLat = new double[n]; zoneLon = new double[n]; zoneSize = new int[n];
  restaurantIds = new String[n]; restaurantNames = new String[n]; restaurantCluster = new int[n]; restaurantZone = new int[n];
  for(Restaurant r : rows) add(r);
  // sums → centroids
  for(int i=0;i<clusterCount;i++) { clusterLat[i] /= clusterSize[i]; clusterLon[i] /= clusterSize[i]; }
  for(int i=0;i<zoneCount;i++) { zoneLat[i] /= zoneSize[i]; zoneLon[i] /= zoneSize[i]; }
 }

 private void add(Restaurant r) {
  if(r == null) return;
  var d = r.getDatasetDetails();
  if(d == null || blank(d.clusterId()) || blank(d.zoneId()) || "Z99".equals(d.zoneId())) return;
  if(r.getLatitude() == 0 && r.getLongitude() == 0) return;
  int c = indexOf(clusterIds, clusterCount, d.clusterId());
  if(c < 0) { c = clusterCount++; clusterIds[c] = d.clusterId(); clusterZoneIds[c] = d.zoneId(); }
  clusterLat[c] += r.getLatitude(); clusterLon[c] += r.getLongitude(); clusterSize[c]++;
  int z = indexOf(zoneIds, zoneCount, d.zoneId());
  if(z < 0) { z = zoneCount++; zoneIds[z] = d.zoneId(); zoneNames[z] = blank(d.zoneName()) ? d.zoneId() : d.zoneName().strip(); }
  zoneLat[z] += r.getLatitude(); zoneLon[z] += r.getLongitude(); zoneSize[z]++;
  restaurantIds[restaurantCount] = r.getId();
  restaurantNames[restaurantCount] = blank(r.getName()) ? null : r.getName().strip();
  restaurantCluster[restaurantCount] = c;
  restaurantZone[restaurantCount] = z;
  restaurantCount++;
 }

 /** The restaurant's own cluster centre and zone; null when the dataset doesn't place it. */
 public Place forRestaurant(String restaurantId) {
  if(blank(restaurantId)) return null;
  int i = indexOf(restaurantIds, restaurantCount, restaurantId.strip());
  if(i < 0) return null;
  int c = restaurantCluster[i], z = restaurantZone[i];
  return new Place(clusterIds[c], zoneIds[z], zoneNames[z], clusterLat[c], clusterLon[c]);
 }

 /** A typed destination that is exactly a zone name (any case) → that zone's centre; otherwise null. */
 public Place forZoneName(String text) {
  if(blank(text)) return null;
  String wanted = text.strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
  for(int z=0;z<zoneCount;z++)
   if(zoneNames[z].toLowerCase(Locale.ROOT).equals(wanted)) return new Place(null, zoneIds[z], zoneNames[z], zoneLat[z], zoneLon[z]);
  return null;
 }

 /**
  * Like forZoneName, but forgiving about how people type an area: "SS2" finds "SS 2" and "Section 14" finds
  * "Seksyen 14" (letters and digits only, Section = Seksyen). Used by the trip planner so a plan to an area with
  * no restaurant still gets a point on the map. Carpool matching keeps the exact forZoneName.
  * Precondition: none. Postcondition: that zone's centre, or null when no zone has that name.
  */
 public Place forAreaName(String text) {
  String wanted = areaKey(text);
  if(wanted.isEmpty()) return null;
  for(int z=0;z<zoneCount;z++)
   if(areaKey(zoneNames[z]).equals(wanted)) return new Place(null, zoneIds[z], zoneNames[z], zoneLat[z], zoneLon[z]);
  return null;
 }

 /** "SS 2" → "ss2", "Section 14" → "seksyen14". */
 static String areaKey(String text) {
  if(text == null) return "";
  StringBuilder b = new StringBuilder();
  String low = text.toLowerCase(Locale.ROOT);
  for(int i=0;i<low.length();i++) { char c = low.charAt(i); if(Character.isLetterOrDigit(c)) b.append(c); }
  String k = b.toString();
  return k.startsWith("section") ? "seksyen" + k.substring(7) : k;
 }

 /** The restaurant when given and known, else the typed zone name, else null. */
 public Place resolve(String restaurantId, String area) {
  Place p = forRestaurant(restaurantId);
  return p != null ? p : forZoneName(area);
 }

 public boolean knowsRestaurant(String restaurantId) { return forRestaurant(restaurantId) != null; }

 /**
  * The restaurant's display name, so a ride card can say "Super Kitchen Chilli Pan Mee SS2" instead of only "SS2".
  * Precondition: none. Postcondition: the name, or null when the id is blank or not in the dataset.
  */
 public String nameOf(String restaurantId) {
  if(blank(restaurantId)) return null;
  int i = indexOf(restaurantIds, restaurantCount, restaurantId.strip());
  return i < 0 ? null : restaurantNames[i];
 }

 public Tier compare(Place a, Place b) {
  if(a == null || b == null) return Tier.NONE;
  if(a.clusterId() != null && a.clusterId().equals(b.clusterId())) return Tier.SAME_DROPOFF;
  if(a.zoneId().equals(b.zoneId())) return Tier.SAME_ZONE;
  return kmBetween(a, b) <= NEARBY_KM ? Tier.NEARBY_ZONE : Tier.NONE;
 }

 public double kmBetween(Place a, Place b) {
  return haversineKm(a.latitude(), a.longitude(), b.latitude(), b.longitude());
 }

 /** Estimated road km from the KL Gate to this place (straight line × {@link #ROAD_FACTOR}). */
 public double roadKmFromGate(Place p) {
  return haversineKm(GATE_LAT, GATE_LON, p.latitude(), p.longitude()) * ROAD_FACTOR;
 }

 public int clusterCount() { return clusterCount; }
 public int zoneCount() { return zoneCount; }

 private static int indexOf(String[] values, int count, String wanted) {
  for(int i=0;i<count;i++) if(wanted.equals(values[i])) return i;
  return -1;
 }

 private static boolean blank(String s) { return s == null || s.isBlank(); }

 static double haversineKm(double lat1, double lon1, double lat2, double lon2) {
  double dLat = Math.toRadians(lat2 - lat1), dLon = Math.toRadians(lon2 - lon1);
  double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
   + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
  return 6371.0 * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
 }
}
