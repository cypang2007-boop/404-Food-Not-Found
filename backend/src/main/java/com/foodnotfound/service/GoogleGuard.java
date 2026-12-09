package com.foodnotfound.service;

import com.foodnotfound.util.FileStore;
import com.foodnotfound.util.TimeUtil;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.time.LocalDate;

/**
 * Protects the Google Maps Platform free amounts (about 10,000 Google cards a month). Every Google card the app hands
 * out and every Place ID search is counted per Malaysian day; the counts live in data/google_usage.txt so a restart
 * doesn't reset them. When a limit is reached the caller gets a "no", and the page falls back to the placeholder and
 * the "Open in Google Maps" link. A daily limit of 0 means no daily limit of ours: Google's own quota (set in Google
 * Cloud) is then the only daily stop; the day's counts are still kept and printed.
 *
 * Settings (defaults in application.properties; config.txt can override them):
 *   GOOGLE_ENABLED             true / false: one line turns every Google call off
 *   GOOGLE_CARD_DAILY_LIMIT    Google cards (browser key) per day; 0 = no limit of ours
 *   GOOGLE_SEARCH_DAILY_LIMIT  Place ID searches (server key) per day; 0 = no limit of ours
 *   GOOGLE_CARDS_PER_MINUTE    Google cards one visitor may open per minute
 *
 * Visitors are told apart by their network address, kept in memory for one minute only and never written down.
 * Plain arrays and counters, no collections.
 */
@Service
public class GoogleGuard {
 /** The answer to "may we use Google now?". */
 public enum Verdict { OK, OFF, DAILY_LIMIT, TOO_FAST }

 private static final int MAX_VISITORS = 1000;
 private static final long WINDOW_MS = 60_000;

 private final boolean enabled;
 private final int cardDailyLimit, searchDailyLimit, cardsPerMinute;
 private final Path file;

 private LocalDate day;
 private int cardsToday, searchesToday;

 private final String[] visitor = new String[MAX_VISITORS];
 private final long[] windowStart = new long[MAX_VISITORS];
 private final int[] windowCount = new int[MAX_VISITORS];
 private int visitorCount = 0;

 public GoogleGuard(@Value("${GOOGLE_ENABLED:true}") boolean enabled,
                    @Value("${GOOGLE_CARD_DAILY_LIMIT:250}") int cardDailyLimit,
                    @Value("${GOOGLE_SEARCH_DAILY_LIMIT:200}") int searchDailyLimit,
                    @Value("${GOOGLE_CARDS_PER_MINUTE:120}") int cardsPerMinute,
                    @Value("${carpool.data.dir:../data}") String dataDir) {
  this.enabled = enabled;
  this.cardDailyLimit = Math.max(0, cardDailyLimit);
  this.searchDailyLimit = Math.max(0, searchDailyLimit);
  this.cardsPerMinute = Math.max(1, cardsPerMinute);
  this.file = Path.of(dataDir, "google_usage.txt");
  load();
  System.out.println("Google guard: " + (enabled ? "on" : "OFF") + ", cards " + cardsToday + " / " + this.cardDailyLimit
   + " today, Place ID searches " + searchesToday + " / " + this.searchDailyLimit + " today, "
   + this.cardsPerMinute + " cards per visitor per minute");
 }

 public boolean isEnabled() { return enabled; }

 /**
  * May one more Google card be shown to this visitor? Precondition: visitorKey identifies the caller (may be null).
  * Postcondition: on OK the day's card count and the visitor's minute count went up by one; otherwise nothing changed.
  */
 public synchronized Verdict tryCard(String visitorKey) {
  if (!enabled) return Verdict.OFF;
  rollDay();
  if (cardDailyLimit > 0 && cardsToday >= cardDailyLimit) return Verdict.DAILY_LIMIT;
  int v = visitorSlot(visitorKey == null ? "?" : visitorKey);
  if (windowCount[v] >= cardsPerMinute) return Verdict.TOO_FAST;
  windowCount[v]++;
  cardsToday++;
  save();
  report("Google cards", cardsToday, cardDailyLimit);
  return Verdict.OK;
 }

 /** May the server ask Google for one more Place ID today? Postcondition: on OK the day's search count went up by one. */
 public synchronized Verdict trySearch() {
  if (!enabled) return Verdict.OFF;
  rollDay();
  if (searchDailyLimit > 0 && searchesToday >= searchDailyLimit) return Verdict.DAILY_LIMIT;
  searchesToday++;
  save();
  report("Place ID searches", searchesToday, searchDailyLimit);
  return Verdict.OK;
 }

 /** For the status line and tests. */
 public synchronized int cardsToday() { rollDay(); return cardsToday; }
 public synchronized int searchesToday() { rollDay(); return searchesToday; }

 // ---------- internals ----------
 private void rollDay() {
  LocalDate today = TimeUtil.now().toLocalDate();
  if (!today.equals(day)) { day = today; cardsToday = 0; searchesToday = 0; save(); }
 }

 /** The visitor's slot; a new visitor takes a free or expired slot, else the oldest one. */
 private int visitorSlot(String key) {
  long now = System.currentTimeMillis();
  int oldest = -1;
  for (int i = 0; i < visitorCount; i++) {
   if (visitor[i].equals(key)) {
    if (now - windowStart[i] >= WINDOW_MS) { windowStart[i] = now; windowCount[i] = 0; }
    return i;
   }
   if (oldest < 0 || windowStart[i] < windowStart[oldest]) oldest = i;
  }
  int slot;
  if (visitorCount < MAX_VISITORS) slot = visitorCount++;
  else slot = oldest;
  visitor[slot] = key; windowStart[slot] = now; windowCount[slot] = 0;
  return slot;
 }

 /** Prints the day's count every 25 and at the limit: no keys, no visitors. */
 private static void report(String what, int n, int limit) {
  if (n % 25 == 0 || n == limit) System.out.println(what + " today: " + n + (limit > 0 ? " / " + limit : " (no daily limit of ours)"));
 }

 private void load() {
  day = TimeUtil.now().toLocalDate();
  for (String line : FileStore.readLines(file)) {
   String[] f = FileStore.splitFields(line);
   if (f.length < 3 || !f[0].equals(day.toString())) continue;
   try { cardsToday = Integer.parseInt(f[1].trim()); searchesToday = Integer.parseInt(f[2].trim()); }
   catch (NumberFormatException e) { cardsToday = 0; searchesToday = 0; }
  }
 }

 private void save() {
  FileStore.writeLines(file, new String[]{ FileStore.joinFields(day.toString(), String.valueOf(cardsToday), String.valueOf(searchesToday)) });
 }
}
