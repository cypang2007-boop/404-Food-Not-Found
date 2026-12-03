package com.foodnotfound.controller;
import com.foodnotfound.service.NotFoundException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/** Serves uploaded review photos and short videos (rev_*.jpg/png/gif/webp/mp4/webm only) with their real type and nosniff. */
@RestController @RequestMapping("/api/review-photos")
public class ReviewPhotoController {
 private final Path uploadsDir = Paths.get("uploads").toAbsolutePath().normalize();

 @GetMapping("/{filename}")
 public ResponseEntity<byte[]> photo(@PathVariable String filename) throws IOException {
  String name = filename == null ? "" : filename.toLowerCase();
  if (!name.matches("rev_[a-z0-9_]{1,80}\\.(jpg|jpeg|png|gif|webp|mp4|webm)")) throw new NotFoundException("NOT_FOUND", "Photo not found");
  Path p = uploadsDir.resolve(filename).normalize();
  if (!p.startsWith(uploadsDir) || Files.notExists(p)) throw new NotFoundException("NOT_FOUND", "Photo not found");
  MediaType type = name.endsWith(".png") ? MediaType.IMAGE_PNG
   : name.endsWith(".gif") ? MediaType.IMAGE_GIF
   : name.endsWith(".webp") ? MediaType.parseMediaType("image/webp")
   : name.endsWith(".mp4") ? MediaType.parseMediaType("video/mp4")
   : name.endsWith(".webm") ? MediaType.parseMediaType("video/webm")
   : MediaType.IMAGE_JPEG;
  return ResponseEntity.ok().contentType(type).header("X-Content-Type-Options", "nosniff").body(Files.readAllBytes(p));
 }
}
