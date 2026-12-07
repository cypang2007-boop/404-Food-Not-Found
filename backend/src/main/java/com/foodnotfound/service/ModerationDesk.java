package com.foodnotfound.service;

import com.foodnotfound.util.FileStore;
import com.foodnotfound.util.TimeUtil;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.time.LocalDateTime;

/**
 * The admins' desk: what admins decided and what it does to people.
 * <ul>
 *  <li>Mutes (no messages in ride chats) and suspensions (no sign-in), each with an end time; an admin can lift them.</li>
 *  <li>Notes to a student, shown in their Inbox ("a team admin reviewed your report").</li>
 *  <li>Decisions on chat reports (dismissed, warned, muted, suspended).</li>
 *  <li>Places hidden from search by an admin (the dataset file is never rewritten).</li>
 *  <li>An action log: every admin action, who did it and when.</li>
 * </ul>
 * Plain arrays and counters, one TXT file each (FileStore escaping).
 */
@Service
public class ModerationDesk {
 public static final String MUTE = "MUTE", SUSPEND = "SUSPEND";
 private static final int MAX = 2000;

 /** One mute or suspension. lifted = an admin ended it early. */
 public record Sanction(String studentId, String type, String until, String by, String reportId, String at, boolean lifted) {
  /** Precondition: now not null. Postcondition: true while it still applies. */
  public boolean activeAt(LocalDateTime now) {
   LocalDateTime u = TimeUtil.parseOrNull(until);
   return !lifted && u != null && u.isAfter(now);
  }
 }
 public record Notice(String id, String studentId, String text, String at) {}
 public record Decision(String reportId, String action, String by, String note, String at) {}
 public record LogEntry(String at, String adminId, String action, String target, String detail) {}

 private final Path sanctionsFile, noticesFile, decisionsFile, hiddenFile, logFile;
 private Sanction[] sanctions = new Sanction[MAX]; private int sanctionCount = 0;
 private Notice[] notices = new Notice[MAX]; private int noticeCount = 0;
 private Decision[] decisions = new Decision[MAX]; private int decisionCount = 0;
 private String[] hidden = new String[MAX]; private int hiddenCount = 0;
 private int nextNotice = 1;

 public ModerationDesk(@Value("${carpool.data.dir:../data}") String dataDir) {
  sanctionsFile = Path.of(dataDir, "sanctions.txt");
  noticesFile = Path.of(dataDir, "notices.txt");
  decisionsFile = Path.of(dataDir, "report_decisions.txt");
  hiddenFile = Path.of(dataDir, "hidden_places.txt");
  logFile = Path.of(dataDir, "admin_log.txt");
  load();
 }

 private synchronized void load() {
  for (String line : FileStore.readLines(sanctionsFile)) {
   String[] f = FileStore.splitFields(line);
   if (f.length >= 7 && sanctionCount < MAX) sanctions[sanctionCount++] = new Sanction(f[0], f[1], f[2], f[3], f[4], f[5], "1".equals(f[6]));
  }
  for (String line : FileStore.readLines(noticesFile)) {
   String[] f = FileStore.splitFields(line);
   if (f.length >= 4 && noticeCount < MAX) {
    notices[noticeCount++] = new Notice(f[0], f[1], f[2], f[3]);
    try { nextNotice = Math.max(nextNotice, Integer.parseInt(f[0].substring(2)) + 1); } catch (RuntimeException ignored) {}
   }
  }
  for (String line : FileStore.readLines(decisionsFile)) {
   String[] f = FileStore.splitFields(line);
   if (f.length >= 5 && decisionCount < MAX) decisions[decisionCount++] = new Decision(f[0], f[1], f[2], f[3], f[4]);
  }
  for (String line : FileStore.readLines(hiddenFile)) {
   String[] f = FileStore.splitFields(line);
   if (f.length >= 1 && !f[0].isBlank() && hiddenCount < MAX) hidden[hiddenCount++] = f[0];
  }
 }

 // ================= mutes and suspensions =================
 /**
  * Precondition: type is MUTE or SUSPEND, days 1–90.
  * Postcondition: a new sanction from now for that many days (an older active one of the same type is lifted).
  */
 public synchronized Sanction sanction(String adminId, String studentId, String type, int days, String reportId) {
  if (!MUTE.equals(type) && !SUSPEND.equals(type)) throw new IllegalArgumentException("Type must be MUTE or SUSPEND");
  if (days < 1 || days > 90) throw new IllegalArgumentException("Days must be 1–90");
  liftQuietly(studentId, type);
  LocalDateTime now = TimeUtil.now();
  if (sanctionCount >= MAX) throw new ConflictException("STORAGE_FULL", "Moderation storage is full");
  Sanction s = new Sanction(studentId, type, TimeUtil.stamp(now.plusDays(days)), adminId, reportId, TimeUtil.stamp(now), false);
  sanctions[sanctionCount++] = s;
  saveSanctions();
  log(adminId, MUTE.equals(type) ? "mute" : "suspend", studentId, days + " days" + (reportId == null ? "" : ", report " + reportId));
  return s;
 }

 /** Postcondition: the student's active sanction of this type (if any) has ended; false when there was none. */
 public synchronized boolean lift(String adminId, String studentId, String type) {
  boolean done = liftQuietly(studentId, type);
  if (done) { saveSanctions(); log(adminId, "lift " + type.toLowerCase(), studentId, ""); }
  return done;
 }

 private boolean liftQuietly(String studentId, String type) {
  boolean done = false;
  LocalDateTime now = TimeUtil.now();
  for (int i = 0; i < sanctionCount; i++) {
   Sanction s = sanctions[i];
   if (s.studentId().equals(studentId) && s.type().equals(type) && s.activeAt(now)) {
    sanctions[i] = new Sanction(s.studentId(), s.type(), s.until(), s.by(), s.reportId(), s.at(), true);
    done = true;
   }
  }
  return done;
 }

 /** The end time of the student's active mute (or suspension), else null. */
 public synchronized LocalDateTime activeUntil(String studentId, String type) {
  if (studentId == null) return null;
  LocalDateTime now = TimeUtil.now(), best = null;
  for (int i = 0; i < sanctionCount; i++) {
   Sanction s = sanctions[i];
   if (s.studentId().equals(studentId) && s.type().equals(type) && s.activeAt(now)) {
    LocalDateTime u = TimeUtil.parseOrNull(s.until());
    if (best == null || u.isAfter(best)) best = u;
   }
  }
  return best;
 }

 public synchronized Sanction[] active() {
  LocalDateTime now = TimeUtil.now();
  Sanction[] tmp = new Sanction[sanctionCount]; int n = 0;
  for (int i = sanctionCount - 1; i >= 0; i--) if (sanctions[i].activeAt(now)) tmp[n++] = sanctions[i];
  return java.util.Arrays.copyOf(tmp, n);
 }

 /** How many times this student was muted or suspended before (for the admin's context). */
 public synchronized int pastSanctions(String studentId) {
  int n = 0;
  for (int i = 0; i < sanctionCount; i++) if (sanctions[i].studentId().equals(studentId)) n++;
  return n;
 }

 /** "Mon 14 Dec, 7:30pm": how long a mute or suspension lasts, for messages to the student. */
 public static String untilLabel(LocalDateTime t) {
  return TimeUtil.dayLabel(t) + ", " + TimeUtil.clock12(t);
 }

 // ================= notes in the student's Inbox =================
 public synchronized void notify(String studentId, String text) {
  if (studentId == null || studentId.isBlank() || noticeCount >= MAX) return;
  Notice n = new Notice("NT" + nextNotice++, studentId, text, TimeUtil.stamp());
  notices[noticeCount++] = n;
  FileStore.appendLine(noticesFile, FileStore.joinFields(n.id(), n.studentId(), n.text(), n.at()));
 }

 /** The student's notes from the last 30 days, newest first. */
 public synchronized Notice[] noticesFor(String studentId) {
  LocalDateTime cutoff = TimeUtil.now().minusDays(30);
  Notice[] tmp = new Notice[noticeCount]; int n = 0;
  for (int i = noticeCount - 1; i >= 0; i--) {
   Notice x = notices[i];
   LocalDateTime at = TimeUtil.parseOrNull(x.at());
   if (x.studentId().equals(studentId) && at != null && at.isAfter(cutoff)) tmp[n++] = x;
  }
  return java.util.Arrays.copyOf(tmp, n);
 }

 /** Account deletion: the student's notes go with the account. */
 public synchronized void forget(String studentId) {
  int n = 0;
  for (int i = 0; i < noticeCount; i++) if (!notices[i].studentId().equals(studentId)) notices[n++] = notices[i];
  if (n == noticeCount) return;
  for (int i = n; i < noticeCount; i++) notices[i] = null;
  noticeCount = n;
  String[] lines = new String[n];
  for (int i = 0; i < n; i++) lines[i] = FileStore.joinFields(notices[i].id(), notices[i].studentId(), notices[i].text(), notices[i].at());
  FileStore.writeLines(noticesFile, lines);
 }

 // ================= decisions on chat reports =================
 public synchronized Decision decide(String adminId, String reportId, String action, String note) {
  if (decisionOf(reportId) != null) throw new ConflictException("ALREADY_DECIDED", "Another admin already dealt with this report");
  if (decisionCount >= MAX) throw new ConflictException("STORAGE_FULL", "Moderation storage is full");
  Decision d = new Decision(reportId, action, adminId, note == null ? "" : note.strip(), TimeUtil.stamp());
  decisions[decisionCount++] = d;
  FileStore.appendLine(decisionsFile, FileStore.joinFields(d.reportId(), d.action(), d.by(), d.note(), d.at()));
  log(adminId, "report " + action, reportId, d.note());
  return d;
 }

 public synchronized Decision decisionOf(String reportId) {
  for (int i = 0; i < decisionCount; i++) if (decisions[i].reportId().equals(reportId)) return decisions[i];
  return null;
 }

 // ================= places hidden from search =================
 public synchronized boolean isHidden(String restaurantId) {
  if (restaurantId == null) return false;
  for (int i = 0; i < hiddenCount; i++) if (hidden[i].equals(restaurantId)) return true;
  return false;
 }

 public synchronized void hide(String adminId, String restaurantId, String why) {
  if (isHidden(restaurantId)) return;
  if (hiddenCount >= MAX) throw new ConflictException("STORAGE_FULL", "Moderation storage is full");
  hidden[hiddenCount++] = restaurantId;
  saveHidden();
  log(adminId, "hide place", restaurantId, why);
 }

 public synchronized boolean show(String adminId, String restaurantId) {
  int at = -1;
  for (int i = 0; i < hiddenCount; i++) if (hidden[i].equals(restaurantId)) at = i;
  if (at < 0) return false;
  for (int i = at; i < hiddenCount - 1; i++) hidden[i] = hidden[i + 1];
  hidden[--hiddenCount] = null;
  saveHidden();
  log(adminId, "show place", restaurantId, "");
  return true;
 }

 public synchronized String[] hiddenPlaces() { return java.util.Arrays.copyOf(hidden, hiddenCount); }

 // ================= action log =================
 public synchronized void log(String adminId, String action, String target, String detail) {
  FileStore.appendLine(logFile, FileStore.joinFields(TimeUtil.stamp(), adminId, action, target, detail == null ? "" : detail));
 }

 /** The latest admin actions, newest first. */
 public synchronized LogEntry[] recentLog(int limit) {
  String[] lines = FileStore.readLines(logFile);
  int n = Math.min(limit, lines.length);
  LogEntry[] out = new LogEntry[n]; int k = 0;
  for (int i = lines.length - 1; i >= 0 && k < n; i--) {
   String[] f = FileStore.splitFields(lines[i]);
   if (f.length >= 5) out[k++] = new LogEntry(f[0], f[1], f[2], f[3], f[4]);
  }
  return java.util.Arrays.copyOf(out, k);
 }

 private void saveSanctions() {
  String[] lines = new String[sanctionCount];
  for (int i = 0; i < sanctionCount; i++) {
   Sanction s = sanctions[i];
   lines[i] = FileStore.joinFields(s.studentId(), s.type(), s.until(), s.by(), s.reportId(), s.at(), s.lifted() ? "1" : "0");
  }
  FileStore.writeLines(sanctionsFile, lines);
 }

 private void saveHidden() {
  String[] lines = new String[hiddenCount];
  for (int i = 0; i < hiddenCount; i++) lines[i] = FileStore.joinFields(hidden[i]);
  FileStore.writeLines(hiddenFile, lines);
 }
}
