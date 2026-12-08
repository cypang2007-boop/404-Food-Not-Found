package com.foodnotfound.controller;

import com.foodnotfound.service.AuthManager;
import com.foodnotfound.service.ProfileStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Avatar image upload (spec v3 point 5/6): real pictures, not emoji placeholders.
 * POST /api/auth/avatar (multipart, signed-in only) → stores avatars/<studentId>.<ext>
 * GET  /api/avatars/{file} serves them. Types: jpeg/png/webp/gif; max 2 MB.
 * The ProfileStore "avatar" field keeps the file name so the owner and other
 * students (public view) can render it.
 */
@RestController
public class AvatarController {
 private final AuthManager auth;
 private final ProfileStore profiles;
 private final Path avatarDir;

 public AvatarController(AuthManager auth, ProfileStore profiles, @Value("${carpool.data.dir:../data}") String dataDir) {
  this.auth = auth;
  this.profiles = profiles;
  Path parent = Path.of(dataDir).toAbsolutePath().normalize().getParent();
  if(parent==null) throw new IllegalStateException("The data directory must have a parent directory");
  this.avatarDir = parent.resolve("backend").resolve("uploads").resolve("avatars");
  try { Files.createDirectories(avatarDir); } catch(Exception e) { throw new IllegalStateException("Could not create avatar directory", e); }
 }

 public record AvatarResult(String avatar) {}

 @PostMapping("/api/auth/avatar")
 public AvatarResult upload(@RequestHeader(value="Authorization", required=false) String authHeader,
                            @RequestParam("file") MultipartFile file) throws java.io.IOException {
  String user = auth.requireUser(authHeader);
  if(file==null || file.isEmpty()) throw new IllegalArgumentException("Choose an image file first");
  long max = 2*1024*1024;
  if(file.getSize()>max) throw new IllegalArgumentException("Image must be under 2 MB");
  String contentType = file.getContentType();
  String type = contentType==null ? "" : contentType.toLowerCase();
  String ext;
  if(type.contains("jpeg")||type.contains("jpg")) ext="jpg";
  else if(type.contains("png")) ext="png";
  else if(type.contains("webp")) ext="webp";
  else if(type.contains("gif")) ext="gif";
  else throw new IllegalArgumentException("Use a JPEG, PNG, WebP or GIF image");
  // magic-byte check: the content type can be spoofed
  byte[] head = new byte[Math.min(12, (int)file.getSize())];
  try(java.io.InputStream in = file.getInputStream()) { in.read(head); }
  if(!looksLikeImage(head, ext)) throw new IllegalArgumentException("That file doesn't look like a real image");
  // Unguessable name: avatars are public by name, so the student ID alone must not fetch someone's photo.
  String savedAvatar = user+"-"+randomHex(8)+"."+ext;
  file.transferTo(avatarDir.resolve(savedAvatar));
  deleteAvatarsOf(avatarDir, user, savedAvatar);
  profiles.save(user, "avatar", savedAvatar);
  return new AvatarResult(savedAvatar);
 }

 /**
  * True when name is one of this student's avatar files: the upload name "<id>-<16 hex>.<ext>" or the old
  * "<id>.<ext>". Profiles only hand out names that pass this (never another student's or a made-up file).
  */
 public static boolean isAvatarFileOf(String studentId, String name) {
  return studentId!=null && name!=null && studentId.matches("\\d{8}")
   && name.matches(studentId+"(?:-[0-9a-f]{16})?\\.(?:jpg|png|webp|gif)");
 }

 /** Deletes every avatar file of this student (both the old "<id>.ext" and the new "<id>-<random>.ext" names) except keep. */
 public static void deleteAvatarsOf(Path dir, String user, String keep) throws java.io.IOException {
  if(!Files.isDirectory(dir)) return;
  java.io.File[] files = dir.toFile().listFiles(); // a plain array of the folder's files
  if(files == null) return;
  for(java.io.File f : files) {
   String name = f.getName();
   if(name.equals(keep)) continue;
   if(name.startsWith(user+".") || name.startsWith(user+"-")) Files.deleteIfExists(f.toPath());
  }
 }

 private static final java.security.SecureRandom RANDOM = new java.security.SecureRandom();

 private static String randomHex(int bytes) {
  byte[] b = new byte[bytes];
  RANDOM.nextBytes(b);
  return java.util.HexFormat.of().formatHex(b);
 }

 private static boolean looksLikeImage(byte[] head, String ext) {
  if(head.length<4) return false;
  boolean jpeg = (head[0]&0xFF)==0xFF && (head[1]&0xFF)==0xD8;
  boolean png  = (head[0]&0xFF)==0x89 && head[1]==0x50 && head[2]==0x4E && head[3]==0x47;
  boolean gif  = head[0]==0x47 && head[1]==0x49 && head[2]==0x46;
  boolean webp = head.length>=12 && head[0]==0x52 && head[1]==0x49 && head[8]==0x57 && head[9]==0x50; // RIFF....WEBP
  return switch(ext) { case "jpg" -> jpeg; case "png" -> png; case "gif" -> gif; case "webp" -> webp; default -> false; };
 }

 @GetMapping("/api/avatars/{file}")
 public ResponseEntity<byte[]> serve(@PathVariable String file) throws java.io.IOException {
  // only plain names (no traversal); avatar files are public-by-name like avatars anywhere
  if(file==null || !file.matches("[A-Za-z0-9._-]+") || file.contains("..")) throw new IllegalArgumentException("No such avatar");
  Path p = avatarDir.resolve(file);
  if(!Files.exists(p)) return ResponseEntity.notFound().build();
  String ext = file.endsWith(".png") ? "image/png" : file.endsWith(".webp") ? "image/webp"
   : file.endsWith(".gif") ? "image/gif" : "image/jpeg";
  return ResponseEntity.status(HttpStatus.OK).header("Content-Type", ext)
   .header("Cache-Control","public, max-age=3600").header("X-Content-Type-Options","nosniff").body(Files.readAllBytes(p));
 }
}
