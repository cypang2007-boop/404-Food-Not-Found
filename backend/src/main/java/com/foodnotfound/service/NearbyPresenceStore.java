package com.foodnotfound.service;

import org.springframework.stereotype.Service;
import java.util.function.LongSupplier;

/**
 * Opt-in "who's near me" presence. Privacy by design: a GPS fix is reduced at once to a coarse grid cell
 * (about 550 m square) and the exact coordinates are never kept. Two students match when they are in the
 * same or a neighbouring cell, so the answer is only ever "about 1 km". A new position is accepted at most
 * once a minute, so nobody can sweep fake positions to pin down another student.
 */
@Service
public class NearbyPresenceStore {
 private static final int MAX_PRESENCES = 2000;
 private static final long EXPIRY_MILLIS = 10 * 60 * 1000L;
 private static final double CELL_DEGREES = 0.005;          // ≈ 555 m at Kuala Lumpur's latitude
 private static final long MIN_MOVE_INTERVAL_MILLIS = 55_000; // the page sends one fix a minute

 private static final String[] AREA_CODES = {"MAIN_CAMPUS", "LIBRARY", "GATE_LRT", "RESIDENTIAL_COLLEGES"};
 private static final String[] AREA_LABELS = {
  "Main campus", "Library / student centre", "Main Gate / UM LRT", "Residential colleges"
 };

 private final String[] ids = new String[MAX_PRESENCES];
 private final String[] areaCodes = new String[MAX_PRESENCES];
 private final int[] cellRows = new int[MAX_PRESENCES];
 private final int[] cellCols = new int[MAX_PRESENCES];
 private final long[] updatedAt = new long[MAX_PRESENCES];
 private final long[] movedAt = new long[MAX_PRESENCES];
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

 /** The campus areas a student can choose instead of sharing GPS. */
 public synchronized AreaOption[] areas() {
  AreaOption[] result = new AreaOption[AREA_CODES.length];
  for(int i=0;i<AREA_CODES.length;i++) result[i] = new AreaOption(AREA_CODES[i], AREA_LABELS[i]);
  return result;
 }

 /** Marks a student as present in a campus area (expires after 10 minutes). Precondition: a known area code. */
 public synchronized void shareArea(String studentId, String areaCode) {
  requireId(studentId);
  int area = areaIndex(areaCode);
  if(area < 0) throw new IllegalArgumentException("Choose a campus area from the list");
  int index = upsert(studentId);
  areaCodes[index] = AREA_CODES[area];
  updatedAt[index] = clock.getAsLong();
 }

 /**
  * Marks a student as present near a GPS point, kept only as a ~550 m grid cell (never the exact point).
  * Postcondition: at most one move a minute is accepted; invalid coordinates throw IllegalArgumentException.
  */
 public synchronized void shareGps(String studentId, double latitude, double longitude) {
  requireId(studentId);
  if(!Double.isFinite(latitude) || latitude < -90 || latitude > 90
    || !Double.isFinite(longitude) || longitude < -180 || longitude > 180)
   throw new IllegalArgumentException("Location coordinates are invalid");
  long now = clock.getAsLong();
  boolean known = find(studentId) >= 0;
  int index = upsert(studentId);
  updatedAt[index] = now;
  // Too soon after the last GPS move: keep the old cell (presence stays alive, position doesn't change).
  if(known && areaCodes[index] == null && now - movedAt[index] < MIN_MOVE_INTERVAL_MILLIS) return;
  areaCodes[index] = null;
  cellRows[index] = (int) Math.floor(latitude / CELL_DEGREES);
  cellCols[index] = (int) Math.floor(longitude / CELL_DEGREES);
  movedAt[index] = now;
 }

 /** Stops sharing: the student disappears from Nearby at once. */
 public synchronized void clear(String studentId) {
  int index = find(studentId);
  if(index >= 0) removeAt(index);
 }

 /** True when both students share and are near each other (same area or neighbouring cells). */
 public synchronized boolean mutuallyVisible(String first, String second) {
  for(Match match : matchesFor(first)) if(match.studentId().equals(second)) return true;
  return false;
 }

 /** Everyone near this student right now, with "Same campus area" or "About 1 km away" (expired ones are dropped first). */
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
     && Math.abs(cellRows[own] - cellRows[i]) <= 1 && Math.abs(cellCols[own] - cellCols[i]) <= 1) {
    temp[n++] = new Match(ids[i], "About 1 km away");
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
   cellRows[i] = cellRows[i+1];
   cellCols[i] = cellCols[i+1];
   updatedAt[i] = updatedAt[i+1];
   movedAt[i] = movedAt[i+1];
  }
  count--;
  ids[count] = null;
  areaCodes[count] = null;
  cellRows[count] = 0;
  cellCols[count] = 0;
  updatedAt[count] = 0;
  movedAt[count] = 0;
 }

 private static int areaIndex(String code) {
  for(int i=0;i<AREA_CODES.length;i++) if(AREA_CODES[i].equals(code)) return i;
  return -1;
 }

 private static void requireId(String id) {
  if(id == null || !id.matches("\\d{8}")) throw new IllegalArgumentException("Student ID must be 8 digits");
 }
}
