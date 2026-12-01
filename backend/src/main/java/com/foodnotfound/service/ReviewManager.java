package com.foodnotfound.service;
import com.foodnotfound.model.Review;
import org.springframework.stereotype.Service;
import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

@Service
public class ReviewManager {
 // Assignment requirement: plain array + separate counter (no collections).
 private static final String SEPARATOR = "|";
 private static final DateTimeFormatter TIMESTAMP_FORMAT = DateTimeFormatter.ISO_LOCAL_DATE_TIME;
 // Run from backend/ (mvn spring-boot:run), so project root is one level up.
 private final Path dataFile = Paths.get("..", "data", "reviews.txt").normalize();
 private final Path uploadsDir = Paths.get("uploads").normalize();

 private final Review[] reviews = new Review[1000];
 private int reviewCount = 0;
 private final FeedbackManager feedbackManager;

 public ReviewManager(FeedbackManager feedbackManager) { this.feedbackManager = feedbackManager; }

 // Keyword screening (kok meng's AI review request, rule-based fallback): comments mentioning
 // closure / scam phrases are auto-escalated as feedback for admin review.
 private static final String[] CLOSURE_KEYWORDS = {"close alr", "close already", "closed down", "zaplat",
  "zap liao", "no more", "already closed", "permanently closed", "倒闭", "结业", "关了", "成了。"};
 private static final String[] SCAM_KEYWORDS = {"scam", "cheat", "overcharge", "fake", "诈骗"};

 private void screenComment(Review r) {
  String c = r.getComment();
  if (c == null || c.isBlank()) return;
  String lower = c.toLowerCase();
  for (String k : CLOSURE_KEYWORDS) {
   if (lower.contains(k)) {
    feedbackManager.add(r.getRestaurantId(), r.getUserId(), "AI screening (closure keyword: \"" + k + "\") comment: \"" + c.replace(SEPARATOR, "/") + "\"", "AI_REVIEW_SCREENING");
    return;
   }
  }
  for (String k : SCAM_KEYWORDS) {
   if (lower.contains(k)) {
    feedbackManager.add(r.getRestaurantId(), r.getUserId(), "AI screening (scam keyword: \"" + k + "\") comment: \"" + c.replace(SEPARATOR, "/") + "\"", "AI_REVIEW_SCREENING");
    return;
   }
  }
 }

 @PostConstruct
 public void loadFromFile() {
  try {
   if (Files.notExists(dataFile)) return;
   for (String line : Files.readAllLines(dataFile, StandardCharsets.UTF_8)) {
    if (line.isBlank()) continue;
    Review r = parseLine(line);
    if (r != null && reviewCount < reviews.length) reviews[reviewCount++] = r;
   }
  } catch (IOException e) {
   System.err.println("Failed to load reviews: " + e.getMessage());
  }
 }

 public Review[] getByRestaurant(String id) {
  Review[] temp = new Review[reviewCount]; int n = 0;
  for (int i = 0; i < reviewCount; i++) if (reviews[i] != null && id.equals(reviews[i].getRestaurantId())) temp[n++] = reviews[i];
  Review[] out = new Review[n]; for (int i = 0; i < n; i++) out[i] = temp[i]; return out;
 }

 public Review add(Review r) {
  validate(r);
  if (r.getComment() != null) r.setComment(r.getComment().replace(SEPARATOR, "/"));
  if (r.getPhotoReference() != null) r.setPhotoReference(r.getPhotoReference().replace(SEPARATOR, "/"));
  if (r.getReviewId() == null || r.getReviewId().isBlank()) r.setReviewId("REV" + System.currentTimeMillis());
  if (r.getTimestamp() == null || r.getTimestamp().isBlank()) r.setTimestamp(LocalDateTime.now().format(TIMESTAMP_FORMAT));
  if (reviewCount >= reviews.length) throw new IllegalStateException("Review storage full");
  reviews[reviewCount++] = r;
  appendToFile(r);
  screenComment(r);
  return r;
 }

 private void validate(Review r) {
  if (r.getUserId() == null || r.getUserId().isBlank()) throw new IllegalArgumentException("userId is required");
  if (r.getRestaurantId() == null || r.getRestaurantId().isBlank()) throw new IllegalArgumentException("restaurantId is required");
  if (r.getStarRating() < 1 || r.getStarRating() > 5) throw new IllegalArgumentException("Rating must be 1-5");
  if (r.getPhotoReference() != null && !r.getPhotoReference().isBlank()) {
   Path photo = uploadsDir.toAbsolutePath().normalize().resolve(r.getPhotoReference()).normalize();
   if (!photo.startsWith(uploadsDir.toAbsolutePath().normalize())) throw new IllegalArgumentException("Invalid photo reference");
  }
 }

 private void appendToFile(Review r) {
  try {
   Files.createDirectories(dataFile.getParent());
   Files.writeString(dataFile, toLine(r) + System.lineSeparator(), StandardCharsets.UTF_8,
    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
  } catch (IOException e) {
   System.err.println("Failed to save review: " + e.getMessage());
  }
 }

 private String toLine(Review r) {
  return String.join(SEPARATOR,
   nullSafe(r.getReviewId()), nullSafe(r.getUserId()), nullSafe(r.getRestaurantId()),
   String.valueOf(r.getStarRating()), nullSafe(r.getComment()), nullSafe(r.getPhotoReference()), nullSafe(r.getTimestamp()));
 }

 private Review parseLine(String line) {
  String[] p = line.split("\\" + SEPARATOR, -1);
  if (p.length < 7) return null;
  Review r = new Review();
  r.setReviewId(p[0]); r.setUserId(p[1]); r.setRestaurantId(p[2]);
  try { r.setStarRating(Integer.parseInt(p[3])); } catch (NumberFormatException e) { return null; }
  r.setComment(p[4]); r.setPhotoReference(p[5]); r.setTimestamp(p[6]);
  return r;
 }

 private String nullSafe(String v) { return v == null ? "" : v; }
}
