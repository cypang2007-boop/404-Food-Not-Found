package com.foodnotfound.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.Locale;

/**
 * Rapid KL fares saved in data/transport_fares.txt (UTF-8, one fare per line, "|" between fields).
 * Rail fares are per pair of stations (MyRapid's fare calculator); bus fares are per line and pair of stops
 * (MyRapid's journey planner). Money is in sen; -1 means that payment type is unknown. Only FareWorker writes
 * this file, and always as a whole new file moved into place, so a crash never leaves half a file.
 *
 * Plain arrays and a counter (course rule). Missing file: an empty book.
 */
@Service
public class FareBook {
 public static final String RAIL = "RAIL", BUS = "BUS";
 static final String SCHEMA = "#schema=transport_fares.v2|source=MyRapid fare calculator (rail) and journey planner (bus), fetched by FareWorker";
 static final String HEADER = "kind|line|routeId|fromStopId|toStopId|fromName|toName|fromLat|fromLon|toLat|toLon|cashSen|cashlessSen|concessionSen|checkedAt|source";
 private static final int FIELDS = 16;

 /** One fare: cash (token), cashless (Touch 'n Go) and concession card, in sen (-1 = unknown); checkedOn yyyy-mm-dd. */
 public record Fare(int cashSen, int cashlessSen, int concessionSen, String checkedOn, String source) {}

 /**
  * The fares of one way there. perLeg[i]: the fare paid when boarding leg i (null for walks, unknown fares and train
  * legs that continue the same train ticket, which have sameTicketAsPrevious[i] = true). total: the sum, only when
  * every ride has a fare; unknownRides: how many rides have none.
  */
 public record Fares(Fare[] perLeg, boolean[] sameTicketAsPrevious, Fare total, int unknownRides) {}

 /** One saved line of the file. */
 public record Entry(String kind, String line, String routeId, String fromStopId, String toStopId, String fromName, String toName,
                     double fromLat, double fromLon, double toLat, double toLon, int cashSen, int cashlessSen, int concessionSen,
                     LocalDateTime checkedAt, String source) {
  public Fare fare() { return new Fare(cashSen, cashlessSen, concessionSen, checkedAt.toLocalDate().toString(), source); }
  /** Same as FareWorker's job key: kind|routeId (empty for rail)|from|to. */
  public String key() { return kind + "|" + (RAIL.equals(kind) ? "" : routeId) + "|" + fromStopId + "|" + toStopId; }
 }

 /** A fare not confirmed by MyRapid for this long is not shown any more (it stays in the file to be re-checked). */
 static final int MAX_AGE_DAYS = 60;

 private final Path file;
 private Entry[] entries = new Entry[64];
 private int count;
 private int skippedLines;

 @org.springframework.beans.factory.annotation.Autowired
 public FareBook(@Value("${app.data-dir:../data}") String dataDir) {
  this(Paths.get(dataDir, "transport_fares.txt").normalize());
  load();
  System.out.println("Fares: " + count + " saved Rapid KL fares" + (skippedLines > 0 ? " (" + skippedLines + " unreadable lines skipped)" : ""));
 }

 /** A book on any file (tests use a temporary one). Precondition: file is not null. Call load() to read it. */
 public FareBook(Path file) { this.file = file; }

 /** Reads the file. Postcondition: unreadable lines are skipped and counted, never fatal; missing file = empty. */
 public synchronized void load() {
  count = 0; skippedLines = 0;
  if(!Files.exists(file)) return;
  try(BufferedReader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
   String line;
   while((line = r.readLine()) != null) {
    if(line.isBlank() || line.startsWith("#") || line.startsWith("kind|")) continue;
    Entry e = parse(line);
    if(e == null) { skippedLines++; continue; }
    put(e, false);
   }
  } catch(IOException e) { System.err.println("Fares not read: " + e.getMessage()); }
 }

 static Entry parse(String line) {
  String[] f = line.split("\\|", -1);
  if(f.length != FIELDS) return null;
  try {
   String kind = f[0].trim();
   if(!RAIL.equals(kind) && !BUS.equals(kind)) return null;
   if(f[3].isBlank() || f[4].isBlank()) return null;
   return new Entry(kind, f[1], f[2], f[3].trim(), f[4].trim(), f[5], f[6], num(f[7]), num(f[8]), num(f[9]), num(f[10]),
    Integer.parseInt(f[11].trim()), Integer.parseInt(f[12].trim()), Integer.parseInt(f[13].trim()),
    LocalDateTime.parse(f[14].trim()), f[15]);
  } catch(NumberFormatException | DateTimeParseException e) { return null; }
 }

 private static double num(String s) { return s.isBlank() ? 0 : Double.parseDouble(s.trim()); }

 public synchronized int size() { return count; }
 public synchronized int skippedLines() { return skippedLines; }

 /** The train fare between two stations (e.g. KJ19 → KJ15), or null when not saved. */
 public synchronized Fare rail(String fromStation, String toStation) {
  return shown(find(RAIL, "", fromStation, toStation));
 }

 /** The bus fare on one line between two stops (timetable ids), or null when not saved. */
 public synchronized Fare bus(String routeId, String fromStop, String toStop) {
  return shown(find(BUS, routeId, fromStop, toStop));
 }

 private Fare shown(int i) {
  if(i < 0 || entries[i].checkedAt().isBefore(LocalDateTime.now(java.time.ZoneId.of("Asia/Kuala_Lumpur")).minusDays(MAX_AGE_DAYS))) return null;
  return entries[i].fare();
 }

 /** The saved fare checked longest ago before `before` and not skipped, or null (the worker refreshes it). */
 public synchronized Entry oldestBefore(LocalDateTime before, java.util.function.Predicate<Entry> skip) {
  Entry best = null;
  for(int i = 0; i < count; i++)
   if(entries[i].checkedAt().isBefore(before) && !skip.test(entries[i]) && (best == null || entries[i].checkedAt().isBefore(best.checkedAt()))) best = entries[i];
  return best;
 }

 /** Adds or replaces a fare and saves the file. Postcondition: false if the file could not be written (kept in memory). */
 public synchronized boolean put(Entry e) { put(e, true); return save(); }

 private void put(Entry e, boolean replace) {
  String routeKey = RAIL.equals(e.kind()) ? "" : e.routeId();
  int i = find(e.kind(), routeKey, e.fromStopId(), e.toStopId());
  if(i >= 0) { if(replace || entries[i].checkedAt().isBefore(e.checkedAt())) entries[i] = e; return; }
  if(count == entries.length) entries = Arrays.copyOf(entries, count * 2);
  entries[count++] = e;
 }

 private int find(String kind, String routeId, String from, String to) {
  for(int i = 0; i < count; i++) {
   Entry e = entries[i];
   if(e.kind().equals(kind) && e.fromStopId().equals(from) && e.toStopId().equals(to)
      && (RAIL.equals(kind) || e.routeId().equals(routeId))) return i;
  }
  return -1;
 }

 /** Writes every fare to a new file next to the old one, then moves it into place. */
 private boolean save() {
  Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
  try {
   if(file.getParent() != null) Files.createDirectories(file.getParent());
   try(Writer w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
    w.write(SCHEMA + "\n" + HEADER + "\n");
    for(int i = 0; i < count; i++) w.write(format(entries[i]) + "\n");
   }
   try { Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
   catch(AtomicMoveNotSupportedException e) { Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING); }
   return true;
  } catch(IOException e) {
   System.err.println("Fares not saved: " + e.getMessage());
   return false;
  }
 }

 static String format(Entry e) {
  return String.join("|", e.kind(), clean(e.line()), clean(e.routeId()), clean(e.fromStopId()), clean(e.toStopId()),
   clean(e.fromName()), clean(e.toName()), coord(e.fromLat()), coord(e.fromLon()), coord(e.toLat()), coord(e.toLon()),
   String.valueOf(e.cashSen()), String.valueOf(e.cashlessSen()), String.valueOf(e.concessionSen()),
   e.checkedAt().withNano(0).toString(), clean(e.source()));
 }

 /** No "|" or line breaks inside a field. */
 private static String clean(String s) { return s == null ? "" : s.replace('|', '/').replace('\n', ' ').replace('\r', ' ').trim(); }
 private static String coord(double d) { return d == 0 ? "" : String.format(Locale.ROOT, "%.6f", d); }

 /** "1.80" → 180, "2" → 200, "" or junk → -1. Never uses floating point, so no rounding errors. */
 public static int sen(String ringgit) {
  if(ringgit == null) return -1;
  String s = ringgit.trim();
  if(!s.matches("\\d{1,4}(\\.\\d{1,2})?")) return -1;
  int dot = s.indexOf('.');
  if(dot < 0) return Integer.parseInt(s) * 100;
  String cents = s.substring(dot + 1);
  return Integer.parseInt(s.substring(0, dot)) * 100 + Integer.parseInt(cents.length() == 1 ? cents + "0" : cents);
 }

 /** 180 → "RM 1.80"; -1 → null. */
 public static String rm(int sen) { return sen < 0 ? null : String.format(Locale.ROOT, "RM %d.%02d", sen / 100, sen % 100); }
}
