package com.foodnotfound.controller;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

// Serves uploaded review photos by filename (independent of restaurant path).
@RestController @RequestMapping("/api/review-photos")
public class ReviewPhotoController {
 private final Path uploadsDir = Paths.get("uploads").toAbsolutePath().normalize();

 @GetMapping("/{filename}")
 public byte[] photo(@PathVariable String filename) throws IOException {
  Path p = uploadsDir.resolve(filename).normalize();
  if (!p.startsWith(uploadsDir) || Files.notExists(p)) throw new IllegalArgumentException("Photo not found");
  String name = filename.toLowerCase();
  MediaType type = MediaType.APPLICATION_OCTET_STREAM;
  if (name.endsWith(".png")) type = MediaType.IMAGE_PNG;
  else if (name.endsWith(".gif")) type = MediaType.IMAGE_GIF;
  else if (name.endsWith(".webp")) type = MediaType.parseMediaType("image/webp");
  else if (name.endsWith(".jpg") || name.endsWith(".jpeg")) type = MediaType.IMAGE_JPEG;
  return Files.readAllBytes(p); // content type negotiated by extension above
 }
}
