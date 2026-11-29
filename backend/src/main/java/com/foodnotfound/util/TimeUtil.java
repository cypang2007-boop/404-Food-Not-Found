package com.foodnotfound.util;
import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.nio.charset.StandardCharsets;

/** #50 one time zone for every "now": Asia/Kuala_Lumpur (config app.timezone). */
public final class TimeUtil {
 private TimeUtil() {}
 public static final ZoneId ZONE = loadZone();
 /** Stored departure format, e.g. 2026-12-02T19:00 (#45 normalised). */
 public static final DateTimeFormatter MINUTES = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm");
 /** #35 message timestamps: seconds, no fractions. */
 public static final DateTimeFormatter SECONDS = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
 private static volatile Clock clock = Clock.system(ZONE);

 public static LocalDateTime now() { return LocalDateTime.now(clock); }
 /** now as "yyyy-MM-ddTHH:mm:ss". */
 public static String stamp() { return stamp(now()); }
 public static String stamp(LocalDateTime t) { return t.truncatedTo(ChronoUnit.SECONDS).format(SECONDS); }
 public static String minutes(LocalDateTime t) { return t.format(MINUTES); }

 /** Lenient read of stored timestamps (legacy lines may carry nanos); null when unreadable. */
 public static LocalDateTime parseOrNull(String s) {
  if(s==null || s.isBlank()) return null;
  try { return LocalDateTime.parse(s.trim()); } catch(Exception e) { return null; }
 }

 // ================= v3 board labels (one place, so cards, trip view and assistant agree) =================
 private static final DateTimeFormatter DAY_LABEL = DateTimeFormatter.ofPattern("EEE d MMM", java.util.Locale.ENGLISH);

 /** "7:30 pm" / "12:00 am" — 12-hour clock as students read it. */
 public static String clock12(LocalDateTime t) {
  int h = t.getHour(), m = t.getMinute();
  return (h%12==0 ? 12 : h%12)+":"+(m<10 ? "0" : "")+m+(h<12 ? " am" : " pm");
 }

 /** "Mon 30 Nov". */
 public static String dayLabel(LocalDateTime t) { return t.format(DAY_LABEL); }

 /**
  * "Tonight 7:30 pm" (today from 5 pm), "Today 2:00 pm" (today before 5 pm — "tonight" would be wrong),
  * "Tomorrow 7:00 pm", else "Fri 4 Dec, 7:00 pm". Relative to TimeUtil.now() (Malaysia time).
  */
 public static String departureLabel(LocalDateTime dep) {
  if(dep==null) return null;
  java.time.LocalDate today = now().toLocalDate(), d = dep.toLocalDate();
  if(d.equals(today)) return (dep.getHour()>=17 ? "Tonight " : "Today ")+clock12(dep);
  if(d.equals(today.plusDays(1))) return "Tomorrow "+clock12(dep);
  return dayLabel(dep)+", "+clock12(dep);
 }

 /** "in 25 min" / "in 2 h 10 min" / "in 3 days" / "leaving now" / "departed" — the countdown on cards and the trip view. */
 public static String leavesIn(LocalDateTime dep) {
  if(dep==null) return null;
  long min = Duration.between(now(), dep).toMinutes();
  if(now().isAfter(dep)) return "departed";
  if(min<1) return "leaving now";
  if(min<60) return "in "+min+" min";
  if(min<24*60) return "in "+(min/60)+" h"+(min%60==0 ? "" : " "+(min%60)+" min");
  long days = min/(24*60);
  return "in "+days+(days==1 ? " day" : " days");
 }

 /** Tests only: freeze or replace the clock (null restores the real clock). */
 public static void useClock(Clock c) { clock = c==null ? Clock.system(ZONE) : c; }
 /** Tests only: the real clock shifted by the given minutes (e.g. pretend it is 4 h later). */
 public static void shiftMinutes(long minutes) { clock = Clock.offset(Clock.system(ZONE), Duration.ofMinutes(minutes)); }
 public static void resetClock() { useClock(null); }

 // -Dapp.timezone wins, then application.properties, then the Malaysian default
 private static ZoneId loadZone() {
  String id = System.getProperty("app.timezone");
  if(id==null) {
   try(InputStream in = TimeUtil.class.getResourceAsStream("/application.properties")) { // plain line scan, no Collections
    if(in!=null) for(String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\\R"))
     if(line.trim().startsWith("app.timezone=")) id = line.trim().substring("app.timezone=".length());
   } catch(Exception ignored) {}
  }
  try { return ZoneId.of(id==null||id.isBlank() ? "Asia/Kuala_Lumpur" : id.trim()); }
  catch(Exception e) { return ZoneId.of("Asia/Kuala_Lumpur"); }
 }
}
