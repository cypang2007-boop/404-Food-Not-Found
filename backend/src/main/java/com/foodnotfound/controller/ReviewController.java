package com.foodnotfound.controller;

import com.foodnotfound.model.Review;
import com.foodnotfound.service.AuthManager;
import com.foodnotfound.service.NotFoundException;
import com.foodnotfound.service.RestaurantManager;
import com.foodnotfound.service.ReviewManager;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.io.IOException;
import java.nio.file.*;
import java.util.UUID;

/**
 * First-party internal restaurant reviews (contract: starRating 1-5 compulsory, comment/photo optional).
 * Member 3's optional photo upload returns a file name to put in the review's photoReference.
 */
@RestController @RequestMapping("/api/restaurants/{restaurantId}/reviews")
public class ReviewController {
 private static final String[] ALLOWED_TYPES = {"image/jpeg", "image/png", "image/gif", "image/webp"};
 private static final String[] VIDEO_TYPES = {"video/mp4", "video/webm"};
 /** Is the type one of the list? A plain loop over the array. */
 private static boolean oneOf(String[] list, String type) {
  for (String t : list) if (t.equals(type)) return true;
  return false;
 }
 public record Ok(boolean ok) {}
 public record Uploaded(String photoReference, String url) {}
 private static final long MAX_SIZE = 5 * 1024 * 1024;        // photos
 private static final long MAX_VIDEO_SIZE = 20 * 1024 * 1024; // matches spring.servlet.multipart.max-file-size

 private final ReviewManager manager;
 private final RestaurantManager restaurants;
 private final AuthManager auth;
 private final Path uploadsDir = Paths.get("uploads").normalize();

 public ReviewController(ReviewManager manager, RestaurantManager restaurants, AuthManager auth) {
  this.manager = manager;
  this.restaurants = restaurants;
  this.auth = auth;
 }

 @GetMapping
 public Review[] get(@PathVariable String restaurantId) {
  return manager.getByRestaurant(restaurantId);
 }

 @PostMapping @ResponseStatus(HttpStatus.CREATED)
 public Review add(@PathVariable String restaurantId,
                   @RequestHeader(value="Authorization", required=false) String authHeader,
                   @RequestBody(required=false) Review r) {
  String me = auth.requireUser(authHeader);
  if(r == null) throw new IllegalArgumentException("Review payload is required");
  AuthManager.requireSameUser(me, r.getUserId());
  requireRestaurant(restaurantId);
  r.setRestaurantId(restaurantId);
  r.setUserId(me);
  return manager.add(r);
 }

 /** Deletes your own review of this restaurant (one review per student per place). */
 @DeleteMapping("/mine")
 public Ok deleteMine(@PathVariable String restaurantId,
                                      @RequestHeader(value="Authorization", required=false) String authHeader) {
  String me = auth.requireUser(authHeader);
  if(!manager.removeMine(restaurantId, me)) throw new NotFoundException("NOT_FOUND", "You haven't reviewed this place");
  return new Ok(true);
 }

 /** Signed-in students only; the stored name is random so photos can't be guessed or overwritten. */
 @PostMapping("/photo")
 public Uploaded uploadPhoto(@PathVariable String restaurantId,
                                       @RequestHeader(value="Authorization", required=false) String authHeader,
                                       @RequestParam("file") MultipartFile file) throws IOException {
  auth.requireUser(authHeader);
  requireRestaurant(restaurantId);
  if(file==null || file.isEmpty()) throw new IllegalArgumentException("Photo file is required");
  String type=file.getContentType()==null ? "" : file.getContentType().toLowerCase();
  boolean video=oneOf(VIDEO_TYPES, type);
  if(!video && !oneOf(ALLOWED_TYPES, type)) throw new IllegalArgumentException("Only jpg/png/gif/webp photos or mp4/webm videos are allowed");
  if(!video && file.getSize()>MAX_SIZE) throw new IllegalArgumentException("Photo exceeds 5MB limit");
  if(video && file.getSize()>MAX_VIDEO_SIZE) throw new IllegalArgumentException("Video exceeds 20MB limit");
  // the stored extension follows the checked type, never the client's file name
  String ext=switch(type) {
   case "image/png" -> ".png"; case "image/gif" -> ".gif"; case "image/webp" -> ".webp";
   case "video/mp4" -> ".mp4"; case "video/webm" -> ".webm"; default -> ".jpg";
  };
  String filename="rev_" + UUID.randomUUID().toString().replace("-", "") + ext;
  Files.createDirectories(uploadsDir);
  Path target=uploadsDir.resolve(filename).normalize();
  if(!target.startsWith(uploadsDir)) throw new IllegalArgumentException("Invalid photo path");
  file.transferTo(target.toAbsolutePath());
  return new Uploaded(filename, "/api/review-photos/"+filename);
 }

 private void requireRestaurant(String restaurantId) {
  if(restaurants.getById(restaurantId) == null)
   throw new NotFoundException("NOT_FOUND", "Restaurant not found");
 }
}
