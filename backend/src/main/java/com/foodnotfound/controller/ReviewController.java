package com.foodnotfound.controller;
import com.foodnotfound.model.Review;
import com.foodnotfound.service.ReviewManager;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.io.IOException;
import java.nio.file.*;
import java.util.Map;
import java.util.Set;

@RestController @RequestMapping("/api/restaurants/{restaurantId}/reviews")
public class ReviewController {
 private static final Set<String> ALLOWED_TYPES = Set.of("image/jpeg", "image/png", "image/gif", "image/webp");
 private static final long MAX_SIZE = 5 * 1024 * 1024; // matches spring.servlet.multipart.max-file-size

 private final ReviewManager manager;
 private final Path uploadsDir = Paths.get("uploads").normalize();

 public ReviewController(ReviewManager m){manager=m;}
 @GetMapping public Review[] get(@PathVariable String restaurantId){return manager.getByRestaurant(restaurantId);}
 @PostMapping public Review add(@PathVariable String restaurantId,@RequestBody Review r){
  r.setRestaurantId(restaurantId); return manager.add(r);
 }

 // Optional photo upload: returns the stored filename to set as photoReference on a review.
 @PostMapping("/photo")
 public Map<String,String> uploadPhoto(@PathVariable String restaurantId,@RequestParam("file") MultipartFile file) throws IOException {
  if(file==null || file.isEmpty()) throw new IllegalArgumentException("Photo file is required");
  if(file.getSize()>MAX_SIZE) throw new IllegalArgumentException("Photo exceeds 5MB limit");
  String type=file.getContentType();
  if(type==null || !ALLOWED_TYPES.contains(type.toLowerCase())) throw new IllegalArgumentException("Only jpg/png/gif/webp images are allowed");
  String original=file.getOriginalFilename()==null?"photo":file.getOriginalFilename();
  String ext="";
  int dot=original.lastIndexOf('.');
  if(dot>=0) ext=original.substring(dot).toLowerCase();
  if(!ext.matches("\\.(jpg|jpeg|png|gif|webp)")) ext=".jpg";
  String filename="rev_" + restaurantId + "_" + System.currentTimeMillis() + ext;
  Files.createDirectories(uploadsDir);
  Path target=uploadsDir.resolve(filename).normalize();
  if(!target.startsWith(uploadsDir)) throw new IllegalArgumentException("Invalid photo path");
  file.transferTo(target.toAbsolutePath());
  return Map.of("photoReference",filename,"url","/api/review-photos/"+filename);
 }

}
