package com.foodnotfound.service;

import org.springframework.stereotype.Service;
import java.util.function.LongSupplier;

@Service
public class NearbyPresenceStore {
 private static final int MAX_PRESENCES = 2000;
 private static final long EXPIRY_MILLIS = 10 * 60 * 1000L;
 private static final double MAX_DISTANCE_METRES = 1000;

 private static final String[] AREA_CODES = {"MAIN_CAMPUS", "LIBRARY", "GATE_LRT", "RESIDENTIAL_COLLEGES"};
 private static final String[] AREA_LABELS = {
  "Main campus", "Library / student centre", "Main Gate / UM LRT", "Residential colleges"
 };

 private final String[] ids = new String[MAX_PRESENCES];
 private final String[] areaCodes = new String[MAX_PRESENCES];
 private final double[] latitudes = new double[MAX_PRESENCES];
 private final double[] longitudes = new double[MAX_PRESENCES];
 private final long[] updatedAt = new long[MAX_PRESENCES];
 private final LongSupplier clock;
 private int count;

 public record Match(String studentId, String proximity) {}
 public record AreaOption(String code, String label) {}

 public NearbyPresenceStore() {
  this(System::currentTimeMillis);
 }

 NearbyPresenceStore(LongSupplier clock) {
  this.clock = clock;
 }

 public synchronized AreaOption[] areas() {
  AreaOption[] result = new AreaOption[AREA_CODES.length];
  for(int i=0;i<AREA_CODES.length;i++) result[i] = new AreaOption(AREA_CODES[i], AREA_LABELS[i]);
  return result;
 }

 public synchronized void shareArea(String studentId, String areaCode) {
  requireId(studentId);
  int area = areaIndex(areaCode);
  if(area < 0) throw new IllegalArgumentException("Choose a campus area from the list");
  int index = upsert(studentId);
  areaCodes[index] = AREA_CODES[area];
  updatedAt[index] = clock.getAsLong();
 }

 public synchronized void shareGps(String studentId, double latitude, double longitude) {
  requireId(studentId);
  if(!Double.isFinite(latitude) || latitude < -90 || latitude > 90
    || !Double.isFinite(longitude) || longitude < -180 || longitude > 180)
   throw new IllegalArgumentException("Location coordinates are invalid");
  int index = upsert(studentId);
  areaCodes[index] = null;
  latitudes[index] = latitude;
  longitudes[index] = longitude;
  updatedAt[index] = clock.getAsLong();
 }

 public synchronized void clear(String studentId) {
  int index = find(studentId);
  if(index >= 0) removeAt(index);
 }

 public synchronized boolean mutuallyVisible(String first, String second) {
  for(Match match : matchesFor(first)) if(match.studentId().equals(second)) return true;
  return false;
 }

 public synchronized Match[] matchesFor(String studentId) {
  pruneExpired();
  int own = find(studentId);
  if(own < 0) return new Match[0];
  Match[] temp = new Match[count];
  int n = 0;
  for(int i=0;i<count;i++) {
   if(i == own) continue;
   if(areaCodes[own] != null && areaCodes[own].equals(areaCodes[i])) {
    temp[n++] = new Match(ids[i], "Same campus area");
   } else if(areaCodes[own] == null && areaCodes[i] == null
     && distanceMetres(latitudes[own], longitudes[own], latitudes[i], longitudes[i]) <= MAX_DISTANCE_METRES) {
    temp[n++] = new Match(ids[i], "Within 1 km");
   }
  }
  Match[] result = new Match[n];
  System.arraycopy(temp, 0, result, 0, n);
  return result;
 }

 private int upsert(String studentId) {
  pruneExpired();
  int index = find(studentId);
  if(index >= 0) return index;
  if(count >= MAX_PRESENCES) throw new ConflictException("LOCATION_CAPACITY", "Nearby sharing is busy right now — try again later");
  ids[count] = studentId;
  return count++;
 }

 private void pruneExpired() {
  long now = clock.getAsLong();
  for(int i=count-1;i>=0;i--)
   if(now - updatedAt[i] > EXPIRY_MILLIS) removeAt(i);
 }

 private int find(String studentId) {
  if(studentId == null) return -1;
  for(int i=0;i<count;i++) if(ids[i].equals(studentId)) return i;
  return -1;
 }

 private void removeAt(int index) {
  for(int i=index;i<count-1;i++) {
   ids[i] = ids[i+1];
   areaCodes[i] = areaCodes[i+1];
   latitudes[i] = latitudes[i+1];
   longitudes[i] = longitudes[i+1];
   updatedAt[i] = updatedAt[i+1];
  }
  count--;
  ids[count] = null;
  areaCodes[count] = null;
  latitudes[count] = 0;
  longitudes[count] = 0;
  updatedAt[count] = 0;
 }

 private static int areaIndex(String code) {
  for(int i=0;i<AREA_CODES.length;i++) if(AREA_CODES[i].equals(code)) return i;
  return -1;
 }

 private static void requireId(String id) {
  if(id == null || !id.matches("\\d{8}")) throw new IllegalArgumentException("Student ID must be 8 digits");
 }

 private static double distanceMetres(double lat1, double lon1, double lat2, double lon2) {
  double latDelta = Math.toRadians(lat2 - lat1);
  double lonDelta = Math.toRadians(lon2 - lon1);
  double a = Math.sin(latDelta / 2) * Math.sin(latDelta / 2)
    + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
    * Math.sin(lonDelta / 2) * Math.sin(lonDelta / 2);
  double boundedA = Math.min(1, Math.max(0, a));
  return 6_371_000 * 2 * Math.atan2(Math.sqrt(boundedA), Math.sqrt(1 - boundedA));
 }
}
