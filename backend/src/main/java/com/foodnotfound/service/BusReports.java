package com.foodnotfound.service;

import com.foodnotfound.util.FileStore;
import com.foodnotfound.util.TimeUtil;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Locale;

/**
 * Students' reports about buses and stops: how crowded a bus is, a skipped stop, cleanliness, safety, a wrong
 * bus or stop location, a damaged or inaccessible stop, and a 1–5 rating of the trip. Other students confirm
 * or dispute a report (community verification). Admins can hide a report (Admin → Bus reports).
 *
 * Privacy: other students never see who reported (only "a UM student"); no location is stored, only the line,
 * stop or bus the report is about. Files: data/bus_reports.txt, data/bus_report_votes.txt (git-ignored).
 * Plain arrays and counters (course rule). Limits: 10 reports per student per day, notes up to 200 characters.
 */
@Service
public class BusReports {
 public static final String[] TYPES = {"CROWD", "SKIPPED_STOP", "CLEANLINESS", "SAFETY", "WRONG_LOCATION", "STOP_CONDITION", "RATING"};
 public static final String[] CROWD_LEVELS = {"EMPTY", "MODERATE", "CROWDED", "FULL"};
 static final int MAX = 5000, PER_DAY = 10, NOTE_MAX = 200, CROWD_MINUTES = 45;

 /** What other students see. mine = the viewer wrote it; myVote = +1 / -1 / 0. */
 public record View(String id, String at, String type, String routeKey, String routeName, String stopKey, String stopName,
                    String vehicleId, String value, String note, int confirms, int disputes, boolean mine, int myVote) {}
 /** What admins see (adds who reported, and whether it is hidden). */
 public record AdminView(View report, String studentId, String status) {}
 /** Crowding on a line from the last 45 minutes of reports: level, how many reports, the newest time. */
 public record Crowd(String level, int reports, String latestAt) {}

 private final Path file, votesFile;
 private final String[] id = new String[MAX], at = new String[MAX], student = new String[MAX], type = new String[MAX], routeKey = new String[MAX],
  routeName = new String[MAX], stopKey = new String[MAX], stopName = new String[MAX], vehicle = new String[MAX], value = new String[MAX],
  note = new String[MAX], status = new String[MAX];
 private int count;
 private final String[] voteReport = new String[MAX * 4], voteStudent = new String[MAX * 4];
 private final int[] voteValue = new int[MAX * 4];
 private int voteCount;

 public BusReports(@Value("${carpool.data.dir:../data}") String dataDir) {
  file = Paths.get(dataDir).resolve("bus_reports.txt");
  votesFile = Paths.get(dataDir).resolve("bus_report_votes.txt");
  for (String line : FileStore.readLines(file)) {
   String[] f = FileStore.splitFields(line);
   if (f.length < 12 || count == MAX) continue;
   id[count] = f[0]; at[count] = f[1]; student[count] = f[2]; type[count] = f[3]; routeKey[count] = f[4]; routeName[count] = f[5];
   stopKey[count] = f[6]; stopName[count] = f[7]; vehicle[count] = f[8]; value[count] = f[9]; note[count] = f[10]; status[count] = f[11];
   count++;
  }
  for (String line : FileStore.readLines(votesFile)) {
   String[] f = FileStore.splitFields(line);
   if (f.length < 3 || voteCount == voteReport.length) continue;
   try { voteReport[voteCount] = f[0]; voteStudent[voteCount] = f[1]; voteValue[voteCount] = Integer.parseInt(f[2]); voteCount++; }
   catch (NumberFormatException ignored) { }
  }
 }

 private static boolean known(String[] list, String v) { for (String s : list) if (s.equals(v)) return true; return false; }
 private static String blankToEmpty(String s) { return s == null ? "" : s.strip(); }
 /** One line of plain text: control characters and runs of spaces become one space, cut to max characters. */
 private static String plain(String s, int max) {
  String t = blankToEmpty(s).replaceAll("[\\p{Cntrl}\\s]+", " ").strip();
  return t.length() > max ? t.substring(0, max) : t;
 }

 /**
  * Adds a report.
  * Precondition: a signed-in student; type one of TYPES; a line or a stop named; CROWD needs a level, RATING 1–5.
  * Postcondition: the new report's view. Throws TransitException with a plain message otherwise.
  */
 public synchronized View add(String me, String t, String rKey, String rName, String sKey, String sName, String vid, String val, String text) {
  if (me == null) throw new com.foodnotfound.service.TransitException("Sign in to report");
  String kind = blankToEmpty(t).toUpperCase(Locale.ROOT);
  if (!known(TYPES, kind)) throw new com.foodnotfound.service.TransitException("Unknown report type");
  if (blankToEmpty(rKey).isEmpty() && blankToEmpty(sKey).isEmpty()) throw new com.foodnotfound.service.TransitException("Say which line or stop this is about");
  String v = blankToEmpty(val).toUpperCase(Locale.ROOT);
  if ("CROWD".equals(kind) && !known(CROWD_LEVELS, v)) throw new com.foodnotfound.service.TransitException("Pick how crowded it is");
  if ("RATING".equals(kind) && !(v.length() == 1 && v.charAt(0) >= '1' && v.charAt(0) <= '5')) throw new com.foodnotfound.service.TransitException("Pick 1 to 5 stars");
  if (!"CROWD".equals(kind) && !"RATING".equals(kind)) v = "";
  String n = plain(text, Integer.MAX_VALUE);
  if (n.length() > NOTE_MAX) throw new com.foodnotfound.service.TransitException("Keep the note under " + NOTE_MAX + " characters");
  rKey = blankToEmpty(rKey); sKey = blankToEmpty(sKey); vid = blankToEmpty(vid);
  if (!rKey.matches("[A-Za-z0-9:_.-]{0,40}") || !sKey.matches("[A-Za-z0-9:_.-]{0,40}")) throw new com.foodnotfound.service.TransitException("Unknown line or stop");
  if (!vid.matches("[A-Za-z0-9 _-]{0,32}")) throw new com.foodnotfound.service.TransitException("Unknown bus");
  rName = plain(rName, 120); sName = plain(sName, 120);
  String today = TimeUtil.now().toLocalDate().toString();
  int mineToday = 0;
  for (int i = 0; i < count; i++) if (me.equals(student[i]) && at[i].startsWith(today)) mineToday++;
  if (mineToday >= PER_DAY) throw new com.foodnotfound.service.TransitException("That's " + PER_DAY + " reports today. Thank you! Try again tomorrow.");
  if (count == MAX) throw new com.foodnotfound.service.TransitException("Reports are full right now");
  int i = count++;
  id[i] = "BR" + System.currentTimeMillis() + (int) (Math.random() * 900 + 100);
  at[i] = TimeUtil.stamp(); student[i] = me; type[i] = kind; routeKey[i] = blankToEmpty(rKey); routeName[i] = blankToEmpty(rName);
  stopKey[i] = blankToEmpty(sKey); stopName[i] = blankToEmpty(sName); vehicle[i] = blankToEmpty(vid); value[i] = v; note[i] = n; status[i] = "OPEN";
  FileStore.appendLine(file, line(i));
  return view(i, me);
 }

 private String line(int i) {
  return FileStore.joinFields(id[i], at[i], student[i], type[i], routeKey[i], routeName[i], stopKey[i], stopName[i], vehicle[i], value[i], note[i], status[i]);
 }

 private int indexOf(String reportId) { for (int i = 0; i < count; i++) if (id[i].equals(reportId)) return i; return -1; }

 /** Confirm (+1) or dispute (-1) someone else's report; 0 takes the vote back. One vote per student. */
 public synchronized View vote(String me, String reportId, int v) {
  if (me == null) throw new com.foodnotfound.service.TransitException("Sign in to confirm or dispute");
  int i = indexOf(reportId);
  if (i < 0 || !"OPEN".equals(status[i])) throw new com.foodnotfound.service.TransitException("That report is gone");
  if (me.equals(student[i])) throw new com.foodnotfound.service.TransitException("You can't vote on your own report");
  int value = Integer.signum(v);
  int j = 0;
  while (j < voteCount && !(voteReport[j].equals(reportId) && voteStudent[j].equals(me))) j++;
  if (j == voteCount) { if (voteCount == voteReport.length) throw new com.foodnotfound.service.TransitException("Votes are full right now"); voteReport[j] = reportId; voteStudent[j] = me; voteCount++; }
  voteValue[j] = value;
  saveVotes();
  return view(i, me);
 }

 private void saveVotes() {
  String[] lines = new String[voteCount];
  int n = 0;
  for (int j = 0; j < voteCount; j++) if (voteValue[j] != 0) lines[n++] = FileStore.joinFields(voteReport[j], voteStudent[j], String.valueOf(voteValue[j]));
  FileStore.writeLines(votesFile, Arrays.copyOf(lines, n));
 }
 private void saveAll() {
  String[] lines = new String[count];
  for (int i = 0; i < count; i++) lines[i] = line(i);
  FileStore.writeLines(file, lines);
 }

 private View view(int i, String viewer) {
  int up = 0, down = 0, mine = 0;
  for (int j = 0; j < voteCount; j++) {
   if (!voteReport[j].equals(id[i])) continue;
   if (voteValue[j] > 0) up++; else if (voteValue[j] < 0) down++;
   if (viewer != null && viewer.equals(voteStudent[j])) mine = voteValue[j];
  }
  return new View(id[i], at[i], type[i], routeKey[i], routeName[i], stopKey[i], stopName[i], vehicle[i], value[i], note[i], up, down,
   viewer != null && viewer.equals(student[i]), mine);
 }

 /** Open reports about a line or a stop from the last `hours` hours, newest first, at most limit. */
 public synchronized View[] recent(String rKey, String sKey, int hours, int limit, String viewer) {
  LocalDateTime since = TimeUtil.now().minusHours(hours);
  View[] out = new View[Math.max(0, limit)];
  int n = 0;
  for (int i = count - 1; i >= 0 && n < out.length; i--) {
   if (!"OPEN".equals(status[i])) continue;
   if (rKey != null && !rKey.equals(routeKey[i])) continue;
   if (sKey != null && !sKey.equals(stopKey[i])) continue;
   LocalDateTime t = TimeUtil.parseOrNull(at[i]);
   if (t == null || t.isBefore(since)) continue;
   out[n++] = view(i, viewer);
  }
  return Arrays.copyOf(out, n);
 }

 /**
  * How crowded a line is: the most reported level in the last 45 minutes (newer reports win ties; a report
  * that more students dispute than confirm is ignored). null level when nobody reported.
  */
 public synchronized Crowd crowd(String rKey) {
  LocalDateTime since = TimeUtil.now().minusMinutes(CROWD_MINUTES);
  int[] votes = new int[CROWD_LEVELS.length];
  int n = 0; String latest = null; int latestLevel = -1;
  for (int i = 0; i < count; i++) {
   if (!"OPEN".equals(status[i]) || !"CROWD".equals(type[i]) || !rKey.equals(routeKey[i])) continue;
   LocalDateTime t = TimeUtil.parseOrNull(at[i]);
   if (t == null || t.isBefore(since)) continue;
   View v = view(i, null);
   if (v.disputes() > v.confirms()) continue;
   for (int k = 0; k < CROWD_LEVELS.length; k++) if (CROWD_LEVELS[k].equals(value[i])) { votes[k] += 1 + v.confirms(); latestLevel = k; }
   latest = at[i]; n++;
  }
  if (n == 0) return new Crowd(null, 0, null);
  int best = latestLevel;
  for (int k = 0; k < votes.length; k++) if (votes[k] > votes[best]) best = k;
  return new Crowd(CROWD_LEVELS[best], n, latest);
 }

 /** The average trip rating of a line (last 30 days), or 0 with no ratings. [average, count] */
 public synchronized double[] rating(String rKey) {
  LocalDateTime since = TimeUtil.now().minusDays(30);
  double sum = 0; int n = 0;
  for (int i = 0; i < count; i++) {
   if (!"OPEN".equals(status[i]) || !"RATING".equals(type[i]) || !rKey.equals(routeKey[i])) continue;
   LocalDateTime t = TimeUtil.parseOrNull(at[i]);
   if (t == null || t.isBefore(since)) continue;
   sum += value[i].charAt(0) - '0'; n++;
  }
  return new double[]{n == 0 ? 0 : Math.round(sum / n * 10) / 10.0, n};
 }

 // ---------- admin ----------
 /** Newest first, open and hidden, at most limit. */
 public synchronized AdminView[] forAdmin(int limit) {
  AdminView[] out = new AdminView[Math.min(limit, count)];
  int n = 0;
  for (int i = count - 1; i >= 0 && n < out.length; i--) out[n++] = new AdminView(view(i, null), student[i], status[i]);
  return Arrays.copyOf(out, n);
 }
 public synchronized int openCount() { int n = 0; for (int i = 0; i < count; i++) if ("OPEN".equals(status[i])) n++; return n; }
 /** HIDDEN or OPEN. Postcondition: false when the report does not exist. */
 public synchronized boolean setStatus(String reportId, String newStatus) {
  int i = indexOf(reportId);
  if (i < 0 || !("HIDDEN".equals(newStatus) || "OPEN".equals(newStatus))) return false;
  status[i] = newStatus; saveAll();
  return true;
 }
 /** Account deletion: the student's reports and votes go. */
 public synchronized void forget(String studentId) {
  int n = 0;
  for (int i = 0; i < count; i++) {
   if (studentId.equals(student[i])) continue;
   id[n] = id[i]; at[n] = at[i]; student[n] = student[i]; type[n] = type[i]; routeKey[n] = routeKey[i]; routeName[n] = routeName[i];
   stopKey[n] = stopKey[i]; stopName[n] = stopName[i]; vehicle[n] = vehicle[i]; value[n] = value[i]; note[n] = note[i]; status[n] = status[i]; n++;
  }
  count = n;
  int m = 0;
  for (int j = 0; j < voteCount; j++) if (!studentId.equals(voteStudent[j])) { voteReport[m] = voteReport[j]; voteStudent[m] = voteStudent[j]; voteValue[m] = voteValue[j]; m++; }
  voteCount = m;
  saveAll(); saveVotes();
 }
}
