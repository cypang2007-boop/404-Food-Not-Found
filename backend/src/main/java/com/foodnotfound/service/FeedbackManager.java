package com.foodnotfound.service;
import com.foodnotfound.model.Feedback;
import org.springframework.stereotype.Service;
import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.LocalDateTime;

/**
 * Students' reports about restaurants and the admins' shared inbox: add a report, list the pending ones,
 * approve or reject. Plain Feedback[] array + counter; saved to and reloaded from data/feedback.txt.
 */
@Service
public class FeedbackManager {
 private static final String SEPARATOR = "|";
 private final Path dataFile = Paths.get("..", "data", "feedback.txt").normalize();

 // Each admin receives every notification; fixed list of student IDs (8-digit, same
 // namespace as weibin's sign-in system) so reviews/feedback/carpool share one identity.
 // Real team student IDs — ADMINS ONLY (3): 24223988, 26005359, 26005281.
 // 25122177 is a normal user and must NOT appear here (privilege separation test).
 private final String[] adminIds = {"24223988", "26005359", "26005281"};
 private final int adminCount = 3;

 private final Feedback[] feedbacks = new Feedback[500];
 private int feedbackCount = 0;

 // Plain arrays: one notification flag per admin per feedback is derived on read.
 @PostConstruct
 public void loadFromFile() {
  try {
   if (Files.notExists(dataFile)) return;
   for (String line : com.foodnotfound.util.FileStore.readLines(dataFile)) { // a plain array of lines
    if (line.isBlank()) continue;
    Feedback f = parseLine(line);
    if (f != null && feedbackCount < feedbacks.length) feedbacks[feedbackCount++] = f;
   }
  } catch (RuntimeException e) {
   System.err.println("Failed to load feedback: " + e.getMessage());
  }
 }

 /** Replaces line breaks and the field separator, trims, and caps the length. */
 private static String oneLine(String value, int max) {
  String s = value.replace(SEPARATOR, "/").replace('\r', ' ').replace('\n', ' ').trim();
  return s.length() > max ? s.substring(0, max) : s;
 }

 public Feedback add(String restaurantId, String userId, String reason, String source) {
  if (restaurantId == null || restaurantId.isBlank()) throw new IllegalArgumentException("restaurantId is required");
  if (reason == null || reason.isBlank()) throw new IllegalArgumentException("reason is required");
  Feedback f = new Feedback();
  f.setFeedbackId("FB" + System.currentTimeMillis());
  // One report = one line in the file: no field may carry a line break or the separator.
  f.setRestaurantId(oneLine(restaurantId, 40));
  f.setUserId(userId == null || userId.isBlank() ? "anonymous" : oneLine(userId, 40));
  f.setReason(oneLine(reason, 500));
  // Only known source labels are stored; anything else from the client becomes USER_REPORT.
  f.setSource(source != null && source.matches("[A-Z_]{1,30}") ? source : "USER_REPORT");
  f.setStatus("PENDING");
  f.setCreatedAt(LocalDateTime.now().toString());
  if (feedbackCount >= feedbacks.length) throw new ConflictException("STORAGE_FULL", "Feedback storage full");
  feedbacks[feedbackCount++] = f;
  appendToFile(f);
  return f;
 }

 // Feedbacks visible to one admin = all PENDING ones (shared inbox, each admin sees every report).
 public Feedback[] getInbox(String adminId) {
  if (!isAdmin(adminId)) throw new IllegalArgumentException("Unknown admin");
  Feedback[] out = new Feedback[feedbackCount];
  int n = 0;
  for (int i = 0; i < feedbackCount; i++) {
   Feedback f = feedbacks[i];
   if ("PENDING".equals(f.getStatus())) out[n++] = f;
  }
  return java.util.Arrays.copyOf(out, n);
 }

 public Feedback resolve(String feedbackId, String adminId, boolean approve) {
  if (!isAdmin(adminId)) throw new IllegalArgumentException("Unknown admin");
  for (int i = 0; i < feedbackCount; i++) {
   Feedback f = feedbacks[i];
   if (f.getFeedbackId().equals(feedbackId)) {
    if (!"PENDING".equals(f.getStatus())) throw new ConflictException("ALREADY_RESOLVED", "Feedback already resolved");
    f.setStatus(approve ? "APPROVED" : "REJECTED");
    f.setResolvedBy(adminId);
    f.setResolvedAt(LocalDateTime.now().toString());
    rewriteFile();
    return f;
   }
  }
  throw new IllegalArgumentException("Feedback not found: " + feedbackId);
 }

 public Feedback[] getByRestaurant(String restaurantId) {
  Feedback[] out = new Feedback[feedbackCount];
  int n = 0;
  for (int i = 0; i < feedbackCount; i++) if (feedbacks[i].getRestaurantId().equals(restaurantId)) out[n++] = feedbacks[i];
  return java.util.Arrays.copyOf(out, n);
 }

 private AdminAccess access;
 /** The one admin list (AdminAccess); the fixed list below is only used when there is none (plain unit tests). */
 @org.springframework.beans.factory.annotation.Autowired(required = false)
 public void setAdminAccess(AdminAccess a) { this.access = a; }

 /** One report by its ID, or null. */
 public Feedback find(String feedbackId) {
  for (int i = 0; i < feedbackCount; i++) if (feedbacks[i].getFeedbackId().equals(feedbackId)) return feedbacks[i];
  return null;
 }

 public boolean isAdmin(String id) {
  if (id == null) return false;
  if (access != null) return access.isAdmin(id);
  for (int i = 0; i < adminCount; i++) if (adminIds[i].equals(id)) return true;
  return false;
 }

 public Feedback[] getAll() {
  Feedback[] out = new Feedback[feedbackCount];
  for (int i = 0; i < feedbackCount; i++) out[i] = feedbacks[i];
  return out;
 }

 private void appendToFile(Feedback f) {
  try {
   Files.createDirectories(dataFile.getParent());
   Files.writeString(dataFile, toLine(f) + System.lineSeparator(), StandardCharsets.UTF_8,
    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
  } catch (IOException e) {
   System.err.println("Failed to save feedback: " + e.getMessage());
  }
 }

 private void rewriteFile() {
  try {
   Files.createDirectories(dataFile.getParent());
   StringBuilder sb = new StringBuilder();
   for (int i = 0; i < feedbackCount; i++) sb.append(toLine(feedbacks[i])).append(System.lineSeparator());
   Files.writeString(dataFile, sb.toString(), StandardCharsets.UTF_8);
  } catch (IOException e) {
   System.err.println("Failed to rewrite feedback file: " + e.getMessage());
  }
 }

 private String toLine(Feedback f) {
  return String.join(SEPARATOR, nullSafe(f.getFeedbackId()), nullSafe(f.getRestaurantId()), nullSafe(f.getUserId()),
   nullSafe(f.getReason()), nullSafe(f.getSource()), nullSafe(f.getStatus()), nullSafe(f.getResolvedBy()),
   nullSafe(f.getCreatedAt()), nullSafe(f.getResolvedAt()));
 }

 private Feedback parseLine(String line) {
  String[] p = line.split("\\" + SEPARATOR, -1);
  if (p.length < 9) return null;
  Feedback f = new Feedback();
  f.setFeedbackId(p[0]); f.setRestaurantId(p[1]); f.setUserId(p[2]); f.setReason(p[3]);
  f.setSource(p[4]); f.setStatus(p[5]); f.setResolvedBy(p[6]); f.setCreatedAt(p[7]); f.setResolvedAt(p[8]);
  return f;
 }

 private String nullSafe(String v) { return v == null ? "" : v; }
}
