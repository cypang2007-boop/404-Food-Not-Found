package com.foodnotfound.service;

import com.foodnotfound.model.Review;
import com.foodnotfound.util.FileStore;
import com.foodnotfound.util.TimeUtil;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.file.Path;

/**
 * First-party restaurant reviews with optional TXT persistence.
 * Assignment requirement: plain array + separate counter.
 */
@Service
public class ReviewManager {
 private static final int MAX_REVIEWS = 2000;
 private static final int MAX_COMMENT_LENGTH = 500;

 private final Review[] reviews = new Review[MAX_REVIEWS];
 private int reviewCount = 0;
 private long nextId = 1;
 private final Path file;

 public ReviewManager() {
  this.file = null;
 }

 @Autowired
 public ReviewManager(@Value("${carpool.data.dir:../data}") String dataDir) {
  this.file = Path.of(dataDir, "reviews.txt");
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
  if(reviewCount >= MAX_REVIEWS) throw new IllegalStateException("Review storage full");

  String comment = r.getComment() == null ? null : r.getComment().trim();
  if(comment != null && comment.isEmpty()) comment = null;
  if(comment != null && comment.length() > MAX_COMMENT_LENGTH)
   throw new IllegalArgumentException("Comment is too long (max " + MAX_COMMENT_LENGTH + " characters)");

  String photo = r.getPhotoReference() == null ? null : r.getPhotoReference().trim();
  if(photo != null && photo.isEmpty()) photo = null;
  if(photo != null && photo.length() > 250)
   throw new IllegalArgumentException("Photo reference is too long");

  Review stored = new Review();
  stored.setReviewId(r.getReviewId() != null && !r.getReviewId().isBlank() ? r.getReviewId().trim() : "RV-" + (nextId++));
  stored.setRestaurantId(r.getRestaurantId().trim());
  stored.setUserId(r.getUserId() == null || r.getUserId().isBlank() ? "anonymous" : r.getUserId().trim());
  stored.setStarRating(r.getStarRating());
  stored.setComment(comment);
  stored.setPhotoReference(photo);
  stored.setTimestamp(r.getTimestamp() != null && !r.getTimestamp().isBlank() ? r.getTimestamp().trim() : TimeUtil.stamp());

  reviews[reviewCount++] = stored;
  if(file != null) FileStore.appendLine(file, toLine(stored));
  return stored;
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
