package com.foodnotfound.service;

import com.foodnotfound.model.Review;
import com.foodnotfound.util.FileStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** One review per student per restaurant: posting again updates it, the student can delete it, and restarts keep that. */
class ReviewOncePerStudentTest {
 @TempDir Path dir;

 private static Review review(String user, int stars, String comment) {
  Review r = new Review();
  r.setRestaurantId("R00001"); r.setUserId(user); r.setStarRating(stars); r.setComment(comment);
  return r;
 }

 @Test void postingAgainUpdatesYourReviewInsteadOfAddingOne() {
  ReviewManager m = new ReviewManager(dir.toString()); m.load();
  Review first = m.add(review("26000001", 4, "haha"));
  m.add(review("26000002", 3, "Ok to try"));
  Review again = m.add(review("26000001", 2, "Rice was cold this time"));
  Review[] list = m.getByRestaurant("R00001");
  assertEquals(2, list.length, "still one review per student");
  assertEquals(first.getReviewId(), again.getReviewId(), "an update keeps its ID");
  assertEquals("26000001", list[0].getUserId(), "the updated review is now the newest");
  assertEquals(2, list[0].getStarRating());
  assertEquals(2.5, m.averageRatingFor("R00001"));
 }

 @Test void youCanDeleteOnlyYourOwnReview() {
  ReviewManager m = new ReviewManager(dir.toString()); m.load();
  m.add(review("26000001", 5, null));
  m.add(review("26000002", 1, null));
  assertFalse(m.removeMine("R00001", "26000003"), "no review by this student");
  assertTrue(m.removeMine("R00001", "26000001"));
  Review[] list = m.getByRestaurant("R00001");
  assertEquals(1, list.length);
  assertEquals("26000002", list[0].getUserId());
 }

 @Test void updatesAndDeletesSurviveARestart() {
  ReviewManager m = new ReviewManager(dir.toString()); m.load();
  m.add(review("26000001", 4, "Good"));
  m.add(review("26000002", 3, null));
  m.add(review("26000001", 5, "Even better"));
  m.removeMine("R00001", "26000002");
  ReviewManager again = new ReviewManager(dir.toString()); again.load();
  Review[] list = again.getByRestaurant("R00001");
  assertEquals(1, list.length);
  assertEquals(5, list[0].getStarRating());
  assertEquals("Even better", list[0].getComment());
 }

 @Test void aReviewCarriesUpToFourPhotosAndOneVideo() {
  ReviewManager m = new ReviewManager(dir.toString()); m.load();
  Review r = review("26000001", 5, null);
  r.setPhotoReference("rev_a1.jpg, rev_b2.png,rev_c3.mp4");
  assertEquals("rev_a1.jpg,rev_b2.png,rev_c3.mp4", m.add(r).getPhotoReference());
  Review edit = review("26000001", 4, "Changed my mind");
  assertEquals("rev_a1.jpg,rev_b2.png,rev_c3.mp4", m.add(edit).getPhotoReference(), "editing the text keeps the media");
  Review cleared = review("26000001", 4, "No photos now");
  cleared.setPhotoReference("");
  assertNull(m.add(cleared).getPhotoReference(), "an empty list removes the media");

  Review five = review("26000002", 3, null);
  five.setPhotoReference("rev_1.jpg,rev_2.jpg,rev_3.jpg,rev_4.jpg,rev_5.jpg");
  assertThrows(IllegalArgumentException.class, () -> m.add(five));
  Review twoVideos = review("26000002", 3, null);
  twoVideos.setPhotoReference("rev_1.mp4,rev_2.webm");
  assertThrows(IllegalArgumentException.class, () -> m.add(twoVideos));
  Review sneaky = review("26000002", 3, null);
  sneaky.setPhotoReference("../config.properties");
  assertThrows(IllegalArgumentException.class, () -> m.add(sneaky));
 }

 @Test void anOlderFileWithTwoReviewsByOneStudentKeepsTheLaterOne() {
  FileStore.writeLines(dir.resolve("reviews.txt"), new String[]{
   FileStore.joinFields("RV-1", "R00001", "26000001", "4", "haha", "", "2026-12-04T03:02:00"),
   FileStore.joinFields("RV-2", "R00001", "26000001", "3", "Ok to try", "", "2026-12-04T03:02:30")
  });
  ReviewManager m = new ReviewManager(dir.toString()); m.load();
  Review[] list = m.getByRestaurant("R00001");
  assertEquals(1, list.length);
  assertEquals("Ok to try", list[0].getComment());
  assertEquals("RV-3", m.add(review("26000009", 5, null)).getReviewId(), "IDs are never reused");
 }
}
