package com.foodnotfound.service;

import com.foodnotfound.util.FileStore;
import com.foodnotfound.util.TimeUtil;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.time.LocalDate;

/**
 * The separate link store for Google Place IDs (AGENTS.md §9: "store permitted Place IDs ... in a separate link
 * store"). Google allows keeping Place IDs indefinitely; nothing else from Google is ever saved. Each restaurant is
 * searched once; "no match" is remembered too and tried again after a week. IDs older than a year are looked up
 * again, as Google recommends refreshing them.
 *
 * data/google_place_links.txt, one escaped line per restaurant:  restaurantId|placeId ("-" = no match)|checkedOn
 * Plain arrays and a counter, no collections.
 */
@Service
public class PlaceIdLinks {
 /** One link. placeId null = Google had no match on checkedOn. */
 public record Link(String restaurantId, String placeId, LocalDate checkedOn) {
  /** True when this link should be looked up again: a week after "no match", a year after a match. */
  public boolean stale(LocalDate today) {
   return checkedOn == null || checkedOn.plusDays(placeId == null ? NO_MATCH_RETRY_DAYS : REFRESH_DAYS).isBefore(today);
  }
 }

 public static final int NO_MATCH_RETRY_DAYS = 7, REFRESH_DAYS = 365;
 private static final int MAX = 10000;
 private final Link[] links = new Link[MAX];
 private int count = 0;
 private final Path file;

 public PlaceIdLinks(@Value("${carpool.data.dir:../data}") String dataDir) {
  this.file = Path.of(dataDir, "google_place_links.txt");
  load();
 }

 /** The saved link for this restaurant, or null when it was never looked up. */
 public synchronized Link get(String restaurantId) {
  int i = indexOf(restaurantId);
  return i < 0 ? null : links[i];
 }

 /**
  * Saves the result of one lookup. Precondition: restaurantId not blank; placeId null or empty = no match.
  * Postcondition: saved to the file; a newer result replaces the old one.
  */
 public synchronized Link put(String restaurantId, String placeId) {
  if (restaurantId == null || restaurantId.isBlank()) throw new IllegalArgumentException("restaurantId is required");
  String id = placeId == null || placeId.isBlank() ? null : placeId.trim();
  Link link = new Link(restaurantId.trim(), id, TimeUtil.now().toLocalDate());
  int i = indexOf(link.restaurantId());
  if (i >= 0) { links[i] = link; save(); return link; }
  if (count >= MAX) return link; // full: still answer, just don't remember
  links[count++] = link;
  FileStore.appendLine(file, line(link));
  return link;
 }

 public synchronized int size() { return count; }

 private int indexOf(String restaurantId) {
  if (restaurantId == null) return -1;
  for (int i = 0; i < count; i++) if (links[i].restaurantId().equals(restaurantId.trim())) return i;
  return -1;
 }

 private void load() {
  count = 0;
  for (String raw : FileStore.readLines(file)) {
   String[] f = FileStore.splitFields(raw);
   if (f.length < 3 || f[0].isBlank() || count >= MAX) continue;
   LocalDate d;
   try { d = LocalDate.parse(f[2].trim()); } catch (RuntimeException e) { continue; }
   String id = "-".equals(f[1].trim()) || f[1].isBlank() ? null : f[1].trim();
   int i = indexOf(f[0]);
   Link link = new Link(f[0].trim(), id, d);
   if (i >= 0) links[i] = link; else links[count++] = link; // a later line wins
  }
 }

 private void save() {
  String[] lines = new String[count];
  for (int i = 0; i < count; i++) lines[i] = line(links[i]);
  FileStore.writeLines(file, lines);
 }

 private static String line(Link l) {
  return FileStore.joinFields(l.restaurantId(), l.placeId() == null ? "-" : l.placeId(), l.checkedOn().toString());
 }
}
