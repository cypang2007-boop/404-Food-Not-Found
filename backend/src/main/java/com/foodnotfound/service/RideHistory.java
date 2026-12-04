package com.foodnotfound.service;

import com.foodnotfound.model.CarpoolGroup;
import com.foodnotfound.util.FileStore;
import com.foodnotfound.util.TimeUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.time.LocalDateTime;

/**
 * AI plan B: the rides a student has really taken, kept after the ride itself is cleaned up (CarpoolManager
 * deletes closed rides after 24 h). Used by the Saved page ("Ride history") and by the assistant's habits
 * ("you went to SS2 the last two Fridays").
 * A ride is recorded once per rider when it departs (or when it finishes, if it was never seen departing).
 * Only the student's own rides; deleted with the account. #96 plain arrays + counter.
 *
 * data/ride_history.txt, one escaped line per rider per ride:
 *   studentId|groupId|destinationArea|restaurantId|restaurantName|departureDateTime|pickupPoint|riders
 */
@Service
public class RideHistory {
 /** One ride one student took. */
 public record Entry(String groupId, String area, String restaurantId, String restaurantName,
                     String departure, String pickup, int riders) {
  /** The departure as a time, or null when the stored text is not one. */
  public LocalDateTime when() { return TimeUtil.parseOrNull(departure); }
 }

 private static final int MAX = 20000;
 private final String[] owners = new String[MAX];
 private final Entry[] entries = new Entry[MAX];
 private int count = 0;
 private final Path file;

 /** Tests: a history in this folder, not attached to any CarpoolManager. */
 public RideHistory(String dataDir) {
  this.file = Path.of(dataDir, "ride_history.txt");
  load();
 }

 /** Spring: attach to the ride manager so departing rides are recorded. */
 @Autowired
 public RideHistory(@Value("${carpool.data.dir:../data}") String dataDir, CarpoolManager carpools) {
  this(dataDir);
  carpools.setHistory(this);
 }

 /** Reads the file; a broken line is skipped, never fatal. */
 public synchronized void load() {
  count = 0;
  for(String line : FileStore.readLines(file)) {
   String[] f = FileStore.splitFields(line);
   if(f.length<8 || count>=MAX) continue;
   int riders;
   try { riders = Integer.parseInt(f[7]); } catch(NumberFormatException e) { continue; }
   owners[count] = f[0];
   entries[count] = new Entry(f[1], f[2], blankToNull(f[3]), blankToNull(f[4]), f[5], blankToNull(f[6]), riders);
   count++;
  }
 }

 /**
  * Records the ride for every member who is in it now.
  * Precondition: g has departed or finished. Postcondition: one entry per (member, group), never twice.
  */
 public synchronized void record(CarpoolGroup g, String restaurantName) {
  if(g==null || g.getMemberUserIds()==null) return;
  for(String member : g.getMemberUserIds()) {
   if(member==null || member.isBlank() || has(member, g.getGroupId()) || count>=MAX) continue;
   Entry e = new Entry(g.getGroupId(), g.getDestinationArea(), g.getRestaurantId(), restaurantName,
    g.getDepartureDateTime(), g.getPickupPoint(), g.getMemberCount());
   owners[count] = member; entries[count] = e; count++;
   FileStore.appendLine(file, FileStore.joinFields(member, e.groupId(), nz(e.area()), nz(e.restaurantId()),
    nz(e.restaurantName()), nz(e.departure()), nz(e.pickup()), String.valueOf(e.riders())));
  }
 }

 /** This student's rides, newest first. */
 public synchronized Entry[] forStudent(String studentId) {
  int n = 0;
  for(int i=0;i<count;i++) if(owners[i].equals(studentId)) n++;
  Entry[] out = new Entry[n];
  int k = 0;
  for(int i=count-1;i>=0;i--) if(owners[i].equals(studentId)) out[k++] = entries[i];
  sortNewestFirst(out);
  return out;
 }

 /** Account deletion: every line of this student goes. */
 public synchronized void deleteForUser(String studentId) {
  int n = 0;
  for(int i=0;i<count;i++) {
   if(owners[i].equals(studentId)) continue;
   owners[n] = owners[i]; entries[n] = entries[i]; n++;
  }
  for(int i=n;i<count;i++) { owners[i] = null; entries[i] = null; }
  count = n;
  String[] lines = new String[count];
  for(int i=0;i<count;i++) {
   Entry e = entries[i];
   lines[i] = FileStore.joinFields(owners[i], e.groupId(), nz(e.area()), nz(e.restaurantId()), nz(e.restaurantName()),
    nz(e.departure()), nz(e.pickup()), String.valueOf(e.riders()));
  }
  FileStore.writeLines(file, lines);
 }

 private boolean has(String member, String groupId) {
  for(int i=0;i<count;i++) if(owners[i].equals(member) && entries[i].groupId().equals(groupId)) return true;
  return false;
 }

 /** Insertion sort by departure text (ISO dates sort as text), newest first. */
 private static void sortNewestFirst(Entry[] a) {
  for(int i=1;i<a.length;i++) {
   Entry key = a[i];
   int j = i-1;
   while(j>=0 && nz(a[j].departure()).compareTo(nz(key.departure()))<0) { a[j+1] = a[j]; j--; }
   a[j+1] = key;
  }
 }

 private static String nz(String s) { return s==null ? "" : s; }
 private static String blankToNull(String s) { return s==null || s.isBlank() ? null : s; }
}
