package com.foodnotfound.service;

import com.foodnotfound.model.CarpoolGroup;
import com.foodnotfound.util.AreaDirectory;
import com.foodnotfound.util.FileStore;
import com.foodnotfound.util.TimeUtil;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Rides plan #7 "Tell me when someone goes": a student asks to hear about a ride to an area on a day (optionally
 * between two times) that doesn't exist yet. When someone starts a matching ride, the Rides page card says so.
 * Nothing is sent outside the app. A student keeps at most 3; a watch ends when its day has passed, when the
 * student removes it, or once they are in a ride there that day. #96 plain arrays + counter.
 *
 * data/ride_watches.txt, one escaped line per watch:  studentId|area|day (yyyy-MM-dd)|from (HH:mm or empty)|to
 */
@Service
public class RideWatches {
 /** One watch. from/to null = any time that day. */
 public record Watch(String studentId, String area, String day, String from, String to) {
  /** "SS2 on Sat 5 Dec, 11:30 am – 1:30 pm" style key parts, for removing exactly this one. */
  public boolean same(String a, String d, String f, String t) {
   return AreaDirectory.sameArea(area, a) && day.equals(d) && eq(from, f) && eq(to, t);
  }
 }
 /** A ride that answers a watch. */
 public record Hit(Watch watch, CarpoolGroup group) {}

 public static final int MAX_PER_STUDENT = 3, MAX_DAYS_AHEAD = 14;
 private static final int MAX = 5000;
 private final Watch[] watches = new Watch[MAX];
 private int count = 0;
 private final Path file;

 public RideWatches(@Value("${carpool.data.dir:../data}") String dataDir) {
  this.file = Path.of(dataDir, "ride_watches.txt");
  load();
 }

 /** Reads the file; broken or past lines are skipped. */
 public synchronized void load() {
  count = 0;
  LocalDate today = TimeUtil.now().toLocalDate();
  for(String line : FileStore.readLines(file)) {
   String[] f = FileStore.splitFields(line);
   if(f.length<5 || count>=MAX) continue;
   LocalDate d = date(f[2]);
   if(d==null || d.isBefore(today)) continue;
   watches[count++] = new Watch(f[0], f[1], f[2], blankToNull(f[3]), blankToNull(f[4]));
  }
 }

 /**
  * Adds a watch. Precondition: studentId is signed in. Postcondition: saved, or an IllegalArgumentException with a
  * plain reason (bad area/day/time, more than 3). The same watch twice is kept once.
  */
 public synchronized Watch add(String studentId, String area, String day, String from, String to) {
  String a = CarpoolManager.cleanArea(area);
  LocalDate d = date(day);
  LocalDate today = TimeUtil.now().toLocalDate();
  if(d==null) throw new IllegalArgumentException("Pick a day for the alert");
  if(d.isBefore(today) || d.isAfter(today.plusDays(MAX_DAYS_AHEAD)))
   throw new IllegalArgumentException("Alerts work for the next "+MAX_DAYS_AHEAD+" days");
  String f = clock(from), t = clock(to);
  dropPast();
  int mine = 0;
  for(int i=0;i<count;i++) {
   if(!watches[i].studentId().equals(studentId)) continue;
   if(watches[i].same(a, d.toString(), f, t)) return watches[i];
   mine++;
  }
  if(mine>=MAX_PER_STUDENT) throw new IllegalArgumentException("You can keep "+MAX_PER_STUDENT+" ride alerts. Remove one first");
  if(count>=MAX) throw new IllegalArgumentException("Ride alerts are full right now. Please try again later");
  Watch w = new Watch(studentId, a, d.toString(), f, t);
  watches[count++] = w;
  FileStore.appendLine(file, line(w));
  return w;
 }

 /** This student's watches, soonest day first. */
 public synchronized Watch[] forStudent(String studentId) {
  dropPast();
  int n = 0;
  for(int i=0;i<count;i++) if(watches[i].studentId().equals(studentId)) n++;
  Watch[] out = new Watch[n];
  int k = 0;
  for(int i=0;i<count;i++) if(watches[i].studentId().equals(studentId)) out[k++] = watches[i];
  for(int i=1;i<out.length;i++) { // insertion sort by day (ISO dates sort as text)
   Watch key = out[i]; int j = i-1;
   while(j>=0 && out[j].day().compareTo(key.day())>0) { out[j+1] = out[j]; j--; }
   out[j+1] = key;
  }
  return out;
 }

 /** Removes one watch of this student; false when there was none like it. */
 public synchronized boolean remove(String studentId, String area, String day, String from, String to) {
  for(int i=0;i<count;i++) {
   if(watches[i].studentId().equals(studentId) && watches[i].same(area, day, blankToNull(from), blankToNull(to))) {
    removeAt(i);
    save();
    return true;
   }
  }
  return false;
 }

 /**
  * The first open ride with a free seat for each of this student's watches. A watch whose student is already in
  * a ride there that day is finished and removed. Precondition: carpools not null. Postcondition: no ride the
  * student is in, and none that has left.
  */
 public synchronized Hit[] hits(String studentId, CarpoolManager carpools) {
  Watch[] mine = forStudent(studentId);
  CarpoolGroup[] open = carpools.getOpenGroups();
  LocalDateTime now = TimeUtil.now();
  Hit[] tmp = new Hit[mine.length]; int n = 0;
  boolean changed = false;
  for(Watch w : mine) {
   CarpoolGroup found = null;
   boolean going = false;
   for(CarpoolGroup g : open) {
    LocalDateTime dep = TimeUtil.parseOrNull(g.getDepartureDateTime());
    if(dep==null || !AreaDirectory.sameArea(w.area(), g.getDestinationArea()) || !dep.toLocalDate().toString().equals(w.day())) continue;
    if(g.isMember(studentId)) { going = true; break; }
    String hm = TimeUtil.minutes(dep).substring(11, 16);
    if(found==null && "OPEN".equals(g.getStatus()) && g.getSeatsLeft()>0 && dep.isAfter(now) && inWindow(hm, w.from(), w.to()))
     found = g;
   }
   if(going) { removeWatch(w); changed = true; continue; }
   if(found!=null) tmp[n++] = new Hit(w, found);
  }
  if(changed) save();
  Hit[] out = new Hit[n];
  for(int i=0;i<n;i++) out[i] = tmp[i];
  return out;
 }

 /** Account deletion: every watch of this student goes. */
 public synchronized void deleteForUser(String studentId) {
  int n = 0;
  for(int i=0;i<count;i++) if(!watches[i].studentId().equals(studentId)) watches[n++] = watches[i];
  for(int i=n;i<count;i++) watches[i] = null;
  count = n;
  save();
 }

 /** from ≤ hm ≤ to, wrapping past midnight when to is before from (the board's rule). */
 static boolean inWindow(String hm, String from, String to) {
  if(from==null && to==null) return true;
  if(from==null) return hm.compareTo(to)<=0;
  if(to==null) return hm.compareTo(from)>=0;
  return to.compareTo(from)>=0 ? hm.compareTo(from)>=0 && hm.compareTo(to)<=0 : hm.compareTo(from)>=0 || hm.compareTo(to)<=0;
 }

 private void dropPast() {
  LocalDate today = TimeUtil.now().toLocalDate();
  int n = 0;
  for(int i=0;i<count;i++) { LocalDate d = date(watches[i].day()); if(d!=null && !d.isBefore(today)) watches[n++] = watches[i]; }
  if(n!=count) { for(int i=n;i<count;i++) watches[i] = null; count = n; save(); }
 }

 private void removeWatch(Watch w) { for(int i=0;i<count;i++) if(watches[i]==w) { removeAt(i); return; } }

 private void removeAt(int i) {
  for(int j=i;j<count-1;j++) watches[j] = watches[j+1];
  watches[--count] = null;
 }

 private void save() {
  String[] lines = new String[count];
  for(int i=0;i<count;i++) lines[i] = line(watches[i]);
  FileStore.writeLines(file, lines);
 }

 private static String line(Watch w) {
  return FileStore.joinFields(w.studentId(), w.area(), w.day(), w.from()==null ? "" : w.from(), w.to()==null ? "" : w.to());
 }

 private static LocalDate date(String s) {
  try { return s==null ? null : LocalDate.parse(s.trim()); } catch(RuntimeException e) { return null; }
 }

 /** "19:00" → "19:00"; blank → null; anything else → 400. */
 private static String clock(String s) {
  if(s==null || s.isBlank()) return null;
  String t = s.trim();
  if(!t.matches("([01]\\d|2[0-3]):[0-5]\\d")) throw new IllegalArgumentException("Times look like 19:00");
  return t;
 }

 private static boolean eq(String a, String b) { return a==null ? b==null : a.equals(b); }
 private static String blankToNull(String s) { return s==null || s.isBlank() ? null : s.trim(); }
}
