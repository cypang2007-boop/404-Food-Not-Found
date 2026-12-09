package com.foodnotfound.api;

import com.foodnotfound.util.JsonText;
import com.foodnotfound.util.TimeUtil;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Locale;

/**
 * Today's weather for Kuala Lumpur from MET Malaysia (the official forecast and warnings, via api.data.gov.my,
 * no key): https://api.data.gov.my/weather/forecast and /weather/warning. Used for weather-aware advice:
 * when rain or thunderstorms are forecast for now, pick the stop with the shortest walk, or a ride.
 *
 * The forecast is in Malay; common phrases are translated here (unknown ones are shown as they are).
 * Cached for 30 minutes for the whole app. "livebus.online=false" (tests) never calls out.
 */
@Service
public class WeatherService {
 private static final String FORECAST = "https://api.data.gov.my/weather/forecast?contains=Kuala%20Lumpur@location__location_name&filter=";
 private static final String WARNING = "https://api.data.gov.my/weather/warning?sort=-warning_issue__issued&limit=5";
 private static final long CACHE_MS = 30 * 60_000L;

 /** now = forecast for this part of the day; wet = rain or storms expected now. */
 public record Weather(String date, String now, String period, String summary, Integer minC, Integer maxC, boolean wet,
                       String advice, String[] warnings, String source) {}

 private final boolean online;
 private Weather cached;
 private long cachedAt;
 private Weather testWeather;

 public WeatherService(@Value("${livebus.online:true}") boolean online) { this.online = online; }
 public synchronized void useForTests(Weather w) { testWeather = w; }

 /** Postcondition: null when there is no forecast (offline or the service failed). */
 public synchronized Weather today() {
  if (testWeather != null) return testWeather;
  if (!online) return null;
  if (cached != null && System.currentTimeMillis() - cachedAt < CACHE_MS) return cached;
  String today = TimeUtil.now().toLocalDate().toString();
  String body = fetch(FORECAST + today + "@date"); // only today's rows (the newest rows are next week's)
  JsonText.Value arr = body == null ? null : JsonText.parseOrNull(body);
  if (arr == null || !arr.isArray() || arr.size() == 0) return cached;
  JsonText.Value row = arr.at(0);
  for (int i = 0; i < arr.size(); i++) if (today.equals(arr.at(i).get("date").text(""))) row = arr.at(i);
  LocalDateTime t = TimeUtil.now();
  String period = t.getHour() < 12 ? "morning" : t.getHour() < 19 ? "afternoon" : "night";
  String nowMalay = row.get(period + "_forecast").text("");
  String summary = english(row.get("summary_forecast").text("")) + (row.get("summary_when").isAbsent() ? "" : " (" + english(row.get("summary_when").text("")).toLowerCase(Locale.ROOT) + ")");
  boolean wet = isWet(nowMalay);
  Integer min = row.get("min_temp").isNumber() ? row.get("min_temp").asInt() : null, max = row.get("max_temp").isNumber() ? row.get("max_temp").asInt() : null;
  String advice = wet ? "Rain is forecast now: choose the stop with the shortest walk, keep an umbrella handy, or share a ride." : null;
  cached = new Weather(row.get("date").text(today), english(nowMalay), period, summary, min, max, wet, advice, warnings(),
   "MET Malaysia via data.gov.my");
  cachedAt = System.currentTimeMillis();
  return cached;
 }

 /** Warnings that are valid now and mention Kuala Lumpur or Selangor (English titles). */
 private String[] warnings() {
  String body = fetch(WARNING);
  JsonText.Value arr = body == null ? null : JsonText.parseOrNull(body);
  if (arr == null || !arr.isArray()) return new String[0];
  String[] out = new String[arr.size()];
  int n = 0;
  LocalDateTime now = TimeUtil.now();
  for (int i = 0; i < arr.size(); i++) {
   JsonText.Value w = arr.at(i);
   LocalDateTime from = TimeUtil.parseOrNull(w.get("valid_from").text("")), to = TimeUtil.parseOrNull(w.get("valid_to").text(""));
   if (from != null && now.isBefore(from) || to != null && now.isAfter(to)) continue;
   String text = (w.get("text_en").text("") + " " + w.get("heading_en").text("")).toLowerCase(Locale.ROOT);
   if (!(text.contains("kuala lumpur") || text.contains("selangor"))) continue;
   String title = w.path("warning_issue.title_en").text("");
   if (title.toLowerCase(Locale.ROOT).contains("sea")) continue; // marine warnings mean nothing for a bus ride
   if (!title.isBlank()) out[n++] = title;
  }
  return java.util.Arrays.copyOf(out, n);
 }

 /** Rain or storms in a MET Malaysia phrase. */
 static boolean isWet(String malay) {
  String s = malay == null ? "" : malay.toLowerCase(Locale.ROOT);
  if (s.contains("tiada hujan") || s.contains("no rain")) return false;
  return s.contains("hujan") || s.contains("ribut") || s.contains("rain") || s.contains("storm");
 }

 /** Common MET Malaysia phrases in English; anything else is returned unchanged. */
 static String english(String malay) {
  if (malay == null) return "";
  String s = malay.trim();
  String[][] map = {
   {"Tiada hujan", "No rain"}, {"Ribut petir di kebanyakan tempat", "Thunderstorms in most places"},
   {"Ribut petir di beberapa tempat", "Thunderstorms in some places"}, {"Ribut petir di satu dua tempat", "Isolated thunderstorms"},
   {"Ribut petir", "Thunderstorms"}, {"Hujan di kebanyakan tempat", "Rain in most places"}, {"Hujan di beberapa tempat", "Rain in some places"},
   {"Hujan di satu dua tempat", "Isolated rain"}, {"Hujan menyeluruh", "Widespread rain"}, {"Hujan", "Rain"},
   {"Berjerebu", "Hazy"}, {"Cerah", "Fair"}, {"Mendung", "Cloudy"},
   {"Pagi dan Petang", "Morning and afternoon"}, {"Petang dan Malam", "Afternoon and night"}, {"Pagi", "Morning"},
   {"Petang", "Afternoon"}, {"Malam", "Night"}, {"Tengah hari", "Midday"}};
  for (String[] m : map) if (s.equalsIgnoreCase(m[0])) return m[1];
  for (String[] m : map) if (s.toLowerCase(Locale.ROOT).startsWith(m[0].toLowerCase(Locale.ROOT))) return m[1] + s.substring(m[0].length());
  return s;
 }

 private static String fetch(String url) {
  HttpURLConnection c = null;
  try {
   c = (HttpURLConnection) URI.create(url).toURL().openConnection();
   c.setConnectTimeout(6000); c.setReadTimeout(6000); c.setInstanceFollowRedirects(true);
   c.setRequestProperty("User-Agent", "404FoodNotFound-UM-student-project/1.0");
   if (c.getResponseCode() != 200) return null;
   try (InputStream in = c.getInputStream()) {
    byte[] b = in.readNBytes(500_000);
    return new String(b, StandardCharsets.UTF_8);
   }
  } catch (IOException | RuntimeException e) {
   return null;
  } finally { if (c != null) c.disconnect(); }
 }
}
