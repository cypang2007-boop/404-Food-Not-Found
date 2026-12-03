package com.foodnotfound.service;

import com.foodnotfound.model.Review;
import com.foodnotfound.util.FileStore;
import com.foodnotfound.util.TimeUtil;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * First-party restaurant reviews with optional TXT persistence.
 * Assignment requirement: plain array + separate counter.
 * Member 3: comments that mention a closure or a scam are flagged to the admin feedback queue.
 * One review per student per restaurant: posting again replaces your earlier review (and moves it to "newest").
 */
@Service
public class ReviewManager {
 private static final int MAX_REVIEWS = 2000;
 private static final int MAX_COMMENT_LENGTH = 500;
 private static final int MAX_PHOTOS = 4;

 private final Review[] reviews = new Review[MAX_REVIEWS];
 private int reviewCount = 0;
 private long nextId = 1;
 private final Path file;
 private final FeedbackManager feedbackManager; // null in unit tests: screening is then skipped
 private static final Path UPLOADS = Paths.get("uploads").toAbsolutePath().normalize();

 // Member 3's keyword screening (rule-based): closure and scam phrases go to the admin queue for a human to check.
 private static final String[] CLOSURE_KEYWORDS = {"close alr", "close already", "closed down", "zaplat",
  "zap liao", "no more", "already closed", "permanently closed", "倒闭", "结业", "关了"};
 private static final String[] SCAM_KEYWORDS = {"scam", "cheat", "overcharge", "fake", "诈骗"};

 public ReviewManager() {
  this.file = null;
  this.feedbackManager = null;
 }

 public ReviewManager(String dataDir) { this(dataDir, null); }

 @Autowired
 public ReviewManager(@Value("${carpool.data.dir:../data}") String dataDir, FeedbackManager feedbackManager) {
  this.file = Path.of(dataDir, "reviews.txt");
  this.feedbackManager = feedbackManager;
 }

 @PostConstruct
 public synchronized void load() {
  if(file == null) return;
  reviewCount = 0;
  nextId = 1;
  for(String line : FileStore.readLines(file)) {
   String[] f = FileStore.splitFields(line);
   if(f.length < 4 || reviewCount >= MAX_REVIEWS) continue;
   int rating;
   try { rating = Integer.parseInt(f[3].trim()); } catch(NumberFormatException e) { continue; }
   if(rating < 1 || rating > 5 || f[1].isBlank()) continue;
   Review r = new Review();
   r.setReviewId(f[0].trim());
   r.setRestaurantId(f[1].trim());
   r.setUserId(f[2].trim());
   r.setStarRating(rating);
   r.setComment(f.length >= 5 ? emptyToNull(f[4]) : null);
   r.setPhotoReference(f.length >= 6 ? emptyToNull(f[5]) : null);
   r.setTimestamp(f.length >= 7 ? emptyToNull(f[6]) : null);
   int old = indexOfMine(r.getRestaurantId(), r.getUserId());
   if(old >= 0) removeAt(old); // an older file may hold two reviews by one student: the later line wins
   reviews[reviewCount++] = r;
   long num = parseIdNum(r.getReviewId());
   if(num >= nextId) nextId = num + 1;
  }
 }

 public synchronized Review[] getByRestaurant(String id) {
  if(id == null || id.isBlank()) return new Review[0];
  Review[] temp = new Review[reviewCount];
  int n = 0;
  for(int i=reviewCount-1;i>=0;i--) {
   if(reviews[i] != null && id.equals(reviews[i].getRestaurantId())) temp[n++] = reviews[i];
  }
  Review[] out = new Review[n];
  for(int i=0;i<n;i++) out[i] = temp[i];
  return out;
 }

 public synchronized double averageRatingFor(String restaurantId) {
  Review[] list = getByRestaurant(restaurantId);
  if(list.length == 0) return 0;
  double sum = 0;
  for(Review r : list) sum += r.getStarRating();
  return Math.round((sum / list.length) * 10.0) / 10.0;
 }

 public synchronized Review add(Review r) {
  if(r == null) throw new IllegalArgumentException("Review is required");
  if(r.getRestaurantId() == null || r.getRestaurantId().isBlank())
   throw new IllegalArgumentException("restaurantId is required");
  if(r.getStarRating() < 1 || r.getStarRating() > 5)
   throw new IllegalArgumentException("Rating must be 1–5");
  String comment = r.getComment() == null ? null : r.getComment().trim();
  if(comment != null && comment.isEmpty()) comment = null;
  if(comment != null && comment.length() > MAX_COMMENT_LENGTH)
   throw new IllegalArgumentException("Comment is too long (max " + MAX_COMMENT_LENGTH + " characters)");

  String photo = r.getPhotoReference() == null ? null : r.getPhotoReference().trim();
  boolean clearMedia = photo != null && photo.isEmpty(); // "" removes the media, null leaves it as it was
  if(photo != null && !clearMedia) photo = checkMedia(photo);
  if(clearMedia) photo = null;

  String restaurantId = r.getRestaurantId().trim();
  String userId = r.getUserId() == null || r.getUserId().isBlank() ? "anonymous" : r.getUserId().trim();
  int old = indexOfMine(restaurantId, userId);
  if(old < 0 && reviewCount >= MAX_REVIEWS) throw new IllegalStateException("Review storage full");

  Review stored = new Review();
  if(old >= 0) stored.setReviewId(reviews[old].getReviewId()); // an update keeps its ID
  else stored.setReviewId(r.getReviewId() != null && !r.getReviewId().isBlank() ? r.getReviewId().trim() : "RV-" + (nextId++));
  stored.setRestaurantId(restaurantId);
  stored.setUserId(userId);
  stored.setStarRating(r.getStarRating());
  stored.setComment(comment);
  // an update without photoReference keeps the media already attached; "" clears it
  stored.setPhotoReference(photo == null && !clearMedia && old >= 0 ? reviews[old].getPhotoReference() : photo);
  stored.setTimestamp(r.getTimestamp() != null && !r.getTimestamp().isBlank() ? r.getTimestamp().trim() : TimeUtil.stamp());

  if(old >= 0) {
   removeAt(old);
   reviews[reviewCount++] = stored;
   saveAll();
  } else {
   reviews[reviewCount++] = stored;
   if(file != null) FileStore.appendLine(file, toLine(stored));
  }
  screenComment(stored);
  return stored;
 }

 /**
  * Deletes the signed-in student's own review of a restaurant.
  * Precondition: userId is the signed-in student. Postcondition: no review by them remains for that restaurant.
  * @return true when a review was deleted, false when they had none
  */
 public synchronized boolean removeMine(String restaurantId, String userId) {
  int i = indexOfMine(restaurantId, userId);
  if(i < 0) return false;
  removeAt(i);
  saveAll();
  return true;
 }

 /**
  * Checks a review's media list: comma-separated uploaded file names, at most 4 photos and 1 video.
  * Precondition: refs is not null. Postcondition: returns the list without spaces, or throws IllegalArgumentException.
  */
 static String checkMedia(String refs) {
  String[] parts = refs.split(",");
  int photos = 0, videos = 0;
  StringBuilder out = new StringBuilder();
  for(String raw : parts) {
   String name = raw.trim();
   if(name.isEmpty()) continue;
   if(!name.matches("rev_[A-Za-z0-9_]{1,80}\\.(jpg|jpeg|png|gif|webp|mp4|webm)") || !UPLOADS.resolve(name).normalize().startsWith(UPLOADS))
    throw new IllegalArgumentException("Invalid photo reference");
   if(name.endsWith(".mp4") || name.endsWith(".webm")) videos++; else photos++;
   if(out.length() > 0) out.append(',');
   out.append(name);
  }
  if(photos > MAX_PHOTOS) throw new IllegalArgumentException("Up to " + MAX_PHOTOS + " photos per review");
  if(videos > 1) throw new IllegalArgumentException("Only one video per review");
  return out.length() == 0 ? null : out.toString();
 }

 /** Index of this student's review of this restaurant, or -1. "anonymous" reviews are never matched. */
 private int indexOfMine(String restaurantId, String userId) {
  if(restaurantId == null || userId == null || userId.isBlank() || "anonymous".equals(userId)) return -1;
  for(int i=0;i<reviewCount;i++)
   if(restaurantId.equals(reviews[i].getRestaurantId()) && userId.equals(reviews[i].getUserId())) return i;
  return -1;
 }

 /** Removes one slot and shifts the later reviews down, so the array stays in posting order. */
 private void removeAt(int index) {
  for(int i=index;i<reviewCount-1;i++) reviews[i] = reviews[i+1];
  reviews[--reviewCount] = null;
 }

 private void saveAll() {
  if(file == null) return;
  String[] lines = new String[reviewCount];
  for(int i=0;i<reviewCount;i++) lines[i] = toLine(reviews[i]);
  FileStore.writeLines(file, lines);
 }

 private void screenComment(Review r) {
  if(feedbackManager == null || r.getComment() == null) return;
  String lower = r.getComment().toLowerCase();
  String hit = firstHit(lower, CLOSURE_KEYWORDS), kind = "closure";
  if(hit == null) { hit = firstHit(lower, SCAM_KEYWORDS); kind = "scam"; }
  if(hit == null) return;
  feedbackManager.add(r.getRestaurantId(), r.getUserId(),
   "AI screening (" + kind + " keyword: \"" + hit + "\") comment: \"" + r.getComment().replace("|", "/") + "\"", "AI_REVIEW_SCREENING");
 }

 private static String firstHit(String text, String[] words) {
  for(String w : words) if(text.contains(w)) return w;
  return null;
 }

 private static String toLine(Review r) {
  return FileStore.joinFields(
   r.getReviewId(),
   r.getRestaurantId(),
   r.getUserId(),
   String.valueOf(r.getStarRating()),
   r.getComment() == null ? "" : r.getComment(),
   r.getPhotoReference() == null ? "" : r.getPhotoReference(),
   r.getTimestamp() == null ? "" : r.getTimestamp()
  );
 }

 private static String emptyToNull(String s) {
  return s == null || s.isBlank() ? null : s.trim();
 }

 private static long parseIdNum(String id) {
  if(id == null || !id.startsWith("RV-")) return 0;
  try { return Long.parseLong(id.substring(3)); } catch(NumberFormatException e) { return 0; }
 }
}
