package com.foodnotfound.service;
import org.springframework.stereotype.Service;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.Duration;

/**
 * Downloads the official Prasarana GTFS static feeds from data.gov.my (CC BY 4.0)
 * and atomically replaces the local zips used by GtfsService.
 * Safety: download to a temp file first; only replace the live zip when the download
 * is a valid readable zip. On any failure the previous data stays untouched.
 */
@Service
public class GtfsDataService {
 private static final String RAIL_URL = "https://api.data.gov.my/gtfs-static/prasarana?category=rapid-rail-kl";
 private static final String BUS_URL = "https://api.data.gov.my/gtfs-static/prasarana?category=rapid-bus-kl";

 private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15))
  .followRedirects(HttpClient.Redirect.ALWAYS).build();

 /** Result of one refresh attempt (plain fields, no collections). */
 public static class RefreshResult {
  public boolean railUpdated, busUpdated, gtfsReloaded;
  public String message;
 }

 /** Downloads both feeds, validates them, replaces the local zips and returns the outcome. */
 public RefreshResult refresh() {
  RefreshResult out = new RefreshResult();
  StringBuilder notes = new StringBuilder();
  Path rail = Paths.get("..", "data", "gtfs", "rail.zip").normalize();
  Path bus = Paths.get("..", "data", "gtfs", "bus.zip").normalize();

  out.railUpdated = downloadAndReplace(RAIL_URL, rail, "rail", notes);
  out.busUpdated = downloadAndReplace(BUS_URL, bus, "bus", notes);
  out.gtfsReloaded = out.railUpdated || out.busUpdated; // caller triggers GtfsService reload
  if (!out.railUpdated && !out.busUpdated) {
   notes.append("No feed was updated (downloads failed or invalid); existing data kept.");
  }
  out.message = notes.toString().trim();
  return out;
 }

 private boolean downloadAndReplace(String url, Path target, String label, StringBuilder notes) {
  Path temp = null;
  try {
   HttpRequest req = HttpRequest.newBuilder(URI.create(url))
    .timeout(Duration.ofSeconds(60))
    .GET().build();
   HttpResponse<InputStream> res = http.send(req, HttpResponse.BodyHandlers.ofInputStream());
   if (res.statusCode() != 200) {
    notes.append(label).append(": HTTP ").append(res.statusCode()).append("; ");
    return false;
   }
   // Stream into a temp file in the same folder (atomic rename on the same volume).
   temp = Files.createTempFile(target.getParent(), label + "-", ".zip.tmp");
   Files.copy(res.body(), temp, StandardCopyOption.REPLACE_EXISTING);
   if (!isValidZip(temp)) {
    notes.append(label).append(": downloaded file is not a valid zip; ");
    return false;
   }
   Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
   notes.append(label).append(": updated; ");
   return true;
  } catch (Exception e) {
   notes.append(label).append(": failed (").append(e.getMessage()).append("); ");
   return false;
  } finally {
   if (temp != null && Files.exists(temp)) {
    try { Files.deleteIfExists(temp); } catch (IOException ignore) { }
   }
  }
 }

 /** A zip is valid if Java can open it and find stops.txt inside. */
 private boolean isValidZip(Path p) {
  try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(p.toFile())) {
   return zip.getEntry("stops.txt") != null;
  } catch (Exception e) {
   return false;
  }
 }
}
