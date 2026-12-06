package com.foodnotfound.service;

import com.foodnotfound.util.FileStore;
import com.foodnotfound.util.TimeUtil;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.time.LocalDateTime;

/**
 * What a signed-in student did in the app, so the app can help with the next step ("food OS"):
 * opened a restaurant's Details, saved it, planned a trip, searched, answered or dismissed a suggestion.
 * Only the student's own events; never a precise location. At most {@link #PER_STUDENT} events per student,
 * kept {@link #KEEP_DAYS} days; "Clear my activity" in Settings removes them; deleted with the account.
 * Nothing is recorded while "Use my history to personalise" is off (the controller checks).
 * #96 plain arrays + counter.
 *
 * data/activity.txt, one escaped line per event:  studentId|kind|restaurantId|area|detail|time
 */
@Service
public class ActivityLog {
 /** The kinds of event the app records. */
 public static final String VIEW = "view", SAVE = "save", PLAN = "plan", SEARCH = "search",
  DISMISS = "dismiss", SNOOZE = "snooze", DONE = "done";
 private static final String[] KINDS = {VIEW, SAVE, PLAN, SEARCH, DISMISS, SNOOZE, DONE};
 public static final int PER_STUDENT = 200, KEEP_DAYS = 30, MAX_TEXT = 120;
 private static final int MAX = 50000;

 /** One event. restaurantId, area and detail may be null. */
 public record Event(String kind, String restaurantId, String area, String detail, String time) {
  /** The time as a LocalDateTime, or null when the stored text is not one. */
  public LocalDateTime when() { return TimeUtil.parseOrNull(time); }
 }

 private final String[] owners = new String[MAX];
 private final Event[] events = new Event[MAX];
 private int count = 0;
 private final Path file;

 public ActivityLog(@Value("${carpool.data.dir:../data}") String dataDir) {
  this.file = Path.of(dataDir, "activity.txt");
  load();
 }

 /** Reads the file; broken lines and unknown kinds are skipped, never fatal. */
 public synchronized void load() {
  count = 0;
  for(String line : FileStore.readLines(file)) {
   String[] f = FileStore.splitFields(line);
   if(f.length<6 || count>=MAX || !isKind(f[1])) continue;
   owners[count] = f[0];
   events[count] = new Event(f[1], blankToNull(f[2]), blankToNull(f[3]), blankToNull(f[4]), f[5]);
   count++;
  }
 }

 /**
  * Records one event for a student.
  * Precondition: studentId is a signed-in student's id; kind is one of the KINDS.
  * Postcondition: the event is stored and saved; the student keeps at most PER_STUDENT events of the last KEEP_DAYS days.
  */
 public synchronized Event record(String studentId, String kind, String restaurantId, String area, String detail) {
  if(studentId==null || studentId.isBlank()) throw new IllegalArgumentException("Sign in first");
  if(!isKind(kind)) throw new IllegalArgumentException("Unknown activity kind: "+kind);
  Event e = new Event(kind, clean(restaurantId, 40), clean(area, 60), clean(detail, MAX_TEXT), TimeUtil.minutes(TimeUtil.now()));
  prune(studentId);
  if(count>=MAX) dropOldest(null);
  if(count>=MAX) throw new IllegalStateException("Activity storage is full");
  owners[count] = studentId; events[count] = e; count++;
  save();
  return e;
 }

 /** The student's events, oldest first. */
 public synchronized Event[] forStudent(String studentId) {
  int n = 0;
  for(int i=0;i<count;i++) if(owners[i].equals(studentId)) n++;
  Event[] out = new Event[n]; int k = 0;
  for(int i=0;i<count;i++) if(owners[i].equals(studentId)) out[k++] = events[i];
  return out;
 }

 /** "Clear my activity" and account deletion: removes every event of the student. Returns how many. */
 public synchronized int deleteForUser(String studentId) {
  int removed = 0, k = 0;
  for(int i=0;i<count;i++) {
   if(owners[i].equals(studentId)) { removed++; continue; }
   owners[k] = owners[i]; events[k] = events[i]; k++;
  }
  for(int i=k;i<count;i++) { owners[i] = null; events[i] = null; }
  count = k;
  if(removed>0) save();
  return removed;
 }

 /** Old events (over KEEP_DAYS) go first; then the student's oldest ones, so they keep PER_STUDENT - 1 before a new one. */
 private void prune(String studentId) {
  LocalDateTime cutoff = TimeUtil.now().minusDays(KEEP_DAYS);
  int k = 0;
  for(int i=0;i<count;i++) {
   LocalDateTime t = events[i].when();
   if(t!=null && t.isBefore(cutoff)) continue;
   owners[k] = owners[i]; events[k] = events[i]; k++;
  }
  for(int i=k;i<count;i++) { owners[i] = null; events[i] = null; }
  count = k;
  while(forStudentCount(studentId)>=PER_STUDENT) dropOldest(studentId);
 }

 private int forStudentCount(String studentId) {
  int n = 0;
  for(int i=0;i<count;i++) if(owners[i].equals(studentId)) n++;
  return n;
 }

 /** Removes the first (oldest) event, of this student when studentId is given. */
 private void dropOldest(String studentId) {
  for(int i=0;i<count;i++) {
   if(studentId!=null && !owners[i].equals(studentId)) continue;
   for(int j=i;j<count-1;j++) { owners[j] = owners[j+1]; events[j] = events[j+1]; }
   count--; owners[count] = null; events[count] = null;
   return;
  }
 }

 private void save() {
  String[] lines = new String[count];
  for(int i=0;i<count;i++) {
   Event e = events[i];
   lines[i] = FileStore.joinFields(owners[i], e.kind(), nz(e.restaurantId()), nz(e.area()), nz(e.detail()), e.time());
  }
  FileStore.writeLines(file, lines);
 }

 static boolean isKind(String kind) {
  if(kind==null) return false;
  for(String k : KINDS) if(k.equals(kind)) return true;
  return false;
 }

 /** Trimmed, one line, at most max characters; blank = null. */
 static String clean(String s, int max) {
  if(s==null) return null;
  String t = s.replace('\n', ' ').replace('\r', ' ').trim().replaceAll("\\s+", " ");
  if(t.isEmpty()) return null;
  return t.length()>max ? t.substring(0, max) : t;
 }

 private static String nz(String s) { return s==null ? "" : s; }
 private static String blankToNull(String s) { return s==null || s.isBlank() ? null : s; }
}
