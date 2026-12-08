package com.foodnotfound.service;
import org.springframework.stereotype.Service;
import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

/**
 * Admin operations on the shared restaurant dataset (data/restaurants.txt).
 * Delete = status REMOVED (row kept for traceability). Archive = status ARCHIVED with a date window.
 * All edits are preceded by a timestamped backup copy; Member 2's loader should treat
 * any status other than ACTIVE as hidden from normal search results.
 */
@Service
public class AdminRestaurantService {
 private static final String SEPARATOR = "|";
 private final Path dataFile = Paths.get("..", "data", "restaurants.txt").normalize();
 private final Path backupDir = Paths.get("..", "data", "backups").normalize();

 // the file's lines in a plain array (course rule: no Collections); lines.length is the count
 private String[] lines = new String[0];
 private int idIndex = -1;
 private int statusIndex = -1;
 private int hoursIndex = -1;
 private boolean loaded = false;

 @PostConstruct
 public void load() {
  try {
   if (Files.notExists(dataFile)) { System.err.println("restaurants.txt not found at " + dataFile.toAbsolutePath()); return; }
   lines = readLines(dataFile);
   if (lines.length > 1) {
    String header = lines[1];
    if (header.startsWith("#schema=")) header = lines[1]; // line0=meta, line1=header
    String[] cols = header.split("\\" + SEPARATOR);
    for (int i = 0; i < cols.length; i++) {
     if ("restaurantId".equals(cols[i])) idIndex = i;
     if ("status".equals(cols[i])) statusIndex = i;
     if ("openingHoursRaw".equals(cols[i])) hoursIndex = i;
    }
   }
   loaded = idIndex >= 0 && statusIndex >= 0;
   if (!loaded) System.err.println("restaurants.txt header columns not recognised");
  } catch (IOException e) {
   System.err.println("Failed to load restaurants: " + e.getMessage());
  }
 }

 public boolean isReady() { return loaded; }

 /** Every line of a UTF-8 text file, in order, as a plain array (the last line break adds no empty line). */
 private static String[] readLines(Path file) throws IOException {
  String text = Files.readString(file, StandardCharsets.UTF_8);
  if (text.isEmpty()) return new String[0];
  if (text.endsWith("\n")) text = text.substring(0, text.length() - 1);
  if (text.endsWith("\r")) text = text.substring(0, text.length() - 1);
  return text.split("\r?\n", -1);
 }

 // Read-only lookup used by ExternalReviewsController (Google Places). Never mutates state.
 public RestaurantLocation findLocation(String restaurantId) {
  if (!loaded) return null;
  int nameIndex = -1, latIndex = -1, lonIndex = -1;
  String header = lines[1];
  if (header.startsWith("#schema=")) header = lines[1];
  String[] cols = header.split("\\" + SEPARATOR);
  for (int i = 0; i < cols.length; i++) {
   if ("name".equals(cols[i])) nameIndex = i;
   if ("lat".equals(cols[i])) latIndex = i;
   if ("lon".equals(cols[i])) lonIndex = i;
  }
  for (String line : lines) {
   if (line.startsWith("#") || line.isBlank()) continue;
   String[] p = line.split("\\" + SEPARATOR, -1);
   if (idIndex < p.length && restaurantId.equals(p[idIndex])) {
    try {
     return new RestaurantLocation(p[nameIndex], Double.parseDouble(p[latIndex]), Double.parseDouble(p[lonIndex]));
    } catch (Exception e) { return null; }
   }
  }
  return null;
 }

 public static class RestaurantLocation {
  public final String name;
  public final double lat;
  public final double lon;
  public RestaurantLocation(String n, double a, double o){name=n; lat=a; lon=o;}
 }

 public String setStatus(String restaurantId, String newStatus, String adminId) {
  if (!loaded) throw new IllegalStateException("Restaurant dataset not loaded");
  for (int i = 0; i < lines.length; i++) {
   String line = lines[i];
   if (line.startsWith("#") || line.isBlank()) continue;
   String[] p = line.split("\\" + SEPARATOR, -1);
   if (idIndex < p.length && restaurantId.equals(p[idIndex])) {
    backupOnce();
    p[statusIndex] = newStatus;
    lines[i] = String.join(SEPARATOR, p);
    writeFile();
    return "restaurantId=" + restaurantId + " status=" + newStatus + " by " + adminId;
   }
  }
  throw new IllegalArgumentException("Restaurant not found: " + restaurantId);
 }

 // Archive when the restaurant is on a rest day according to openingHoursRaw; unarchive when open again.
 // OSM hours are complex; conservative rule: explicit weekly off day like "We off" / "Mo-Su ... We off".
 public String archiveForRestDay(String restaurantId, String adminId, LocalDate today) {
  for (int i = 0; i < lines.length; i++) {
   String line = lines[i];
   if (line.startsWith("#") || line.isBlank()) continue;
   String[] p = line.split("\\" + SEPARATOR, -1);
   if (idIndex < p.length && restaurantId.equals(p[idIndex])) {
    String hours = hoursIndex >= 0 && hoursIndex < p.length ? p[hoursIndex] : "";
    if (isRestDay(hours, today)) {
     return setStatus(restaurantId, "ARCHIVED", adminId) + " (rest day: " + today.getDayOfWeek() + ")";
    }
    return setStatus(restaurantId, "ACTIVE", adminId) + " (not a rest day, restored)";
   }
  }
  throw new IllegalArgumentException("Restaurant not found: " + restaurantId);
 }

 public boolean isRestDay(String openingHoursRaw, LocalDate date) {
  if (openingHoursRaw == null || openingHoursRaw.isBlank()) return false;
  String day = date.format(DateTimeFormatter.ofPattern("EE", java.util.Locale.ENGLISH)); // Mon..Sun
  String dayShort = day.substring(0, 2); // Mo,Tu,We,Th,Fr,Sa,Su
  for (String part : openingHoursRaw.split("\\\\s|,|;")) {
   if (part.trim().equalsIgnoreCase(dayShort + " off")) return true;
  }
  return openingHoursRaw.toLowerCase().contains(dayShort.toLowerCase() + " off");
 }

 private void backupOnce() {
  try {
   Files.createDirectories(backupDir);
   String stamp = java.time.LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"));
   Files.copy(dataFile, backupDir.resolve("restaurants_" + stamp + ".txt"), StandardCopyOption.REPLACE_EXISTING);
  } catch (IOException e) {
   System.err.println("Backup failed, aborting edit: " + e.getMessage());
   throw new IllegalStateException("Could not back up restaurant data before edit");
  }
 }

 private void writeFile() {
  try {
   Files.writeString(dataFile, String.join(System.lineSeparator(), lines) + System.lineSeparator(), StandardCharsets.UTF_8);
  } catch (IOException e) {
   throw new IllegalStateException("Failed to write restaurants.txt: " + e.getMessage());
  }
 }
}
