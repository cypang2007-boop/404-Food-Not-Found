package com.foodnotfound.service;

import com.foodnotfound.util.JsonText;
import com.foodnotfound.util.TimeUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * AI plan D: web search (Tavily, free plan: 1,000 searches a month) for the two things our own data can't answer:
 * intercity trips (express buses, ETS trains) and today's train/bus breakdown news.
 * - The query is written by Java from place or line names only, never the student's own words, location or ID.
 * - Limits: 5 searches per student per day, 30 for the whole app per day (≈ 900 a month); a query asked again
 *   within 24 h is answered from the cache and costs nothing.
 * - Every result keeps its link; the assistant shows them as "check before you buy". Nothing is stored on disk.
 * - #97 java.net.HttpURLConnection and util.JsonText, like AIHelper. The key is never logged or shown.
 */
@Service
public class WebSearchService {
 /** One web page: its title, link and a short extract. */
 public record Hit(String title, String url, String snippet) {}
 /** ok = hits came back (maybe from the cache); otherwise message says why, in plain words. */
 public record Result(boolean ok, Hit[] hits, String message) {}

 static final int PER_STUDENT_PER_DAY = 5, PER_APP_PER_DAY = 30, CACHE_HOURS = 24, MAX_HITS = 5;
 private static final String URL = "https://api.tavily.com/search";

 private final String key;
 private final boolean enabled;

 // 24 h cache, plain arrays (oldest slot reused when full)
 private final String[] cacheQuery = new String[200];
 private final LocalDateTime[] cacheAt = new LocalDateTime[200];
 private final Hit[][] cacheHits = new Hit[200][];
 // per-student daily counts (reset when the date changes)
 private final String[] users = new String[2000];
 private final int[] userCounts = new int[2000];
 private int userCount = 0, appCount = 0;
 private LocalDate countDate = null;

 @Autowired
 public WebSearchService(@Value("${search.tavily.key:}") String key) {
  this.key = key==null ? "" : key.trim();
  this.enabled = !this.key.isEmpty() && !this.key.equals("...") && !this.key.equals("replace_me");
 }

 public boolean isEnabled() { return enabled; }

 /**
  * Precondition: who is a student ID or a guest key; query was written by Java. Postcondition: at most
  * MAX_HITS hits with http(s) links, or ok=false with a reason; the daily counts only grow on a real call.
  */
 public synchronized Result search(String who, String query, boolean news) {
  if(!enabled) return new Result(false, new Hit[0], "Web search isn't set up on this server");
  LocalDateTime now = TimeUtil.now();
  Hit[] cached = fromCache(query, now);
  if(cached!=null) return new Result(true, cached, null);
  resetIfNewDay(now.toLocalDate());
  int u = userIndex(who);
  if(u>=0 && userCounts[u]>=PER_STUDENT_PER_DAY) return new Result(false, new Hit[0], "You've used today's "+PER_STUDENT_PER_DAY+" web searches");
  if(appCount>=PER_APP_PER_DAY) return new Result(false, new Hit[0], "The app has used today's web searches");
  String body = new JsonText.Obj().put("query", query).put("max_results", MAX_HITS).put("search_depth", "basic")
   .put("topic", news ? "news" : "general").toString();
  String text;
  try { text = post(body); }
  catch(IOException e) { return new Result(false, new Hit[0], "The web search didn't answer"); }
  appCount++;
  if(u<0 && userCount<users.length) { users[userCount] = who; userCounts[userCount] = 0; u = userCount++; }
  if(u>=0) userCounts[u]++;
  Hit[] hits = parse(text);
  if(hits.length==0) return new Result(false, hits, "The web search found nothing useful");
  remember(query, now, hits);
  return new Result(true, hits, null);
 }

 /** One POST to Tavily (tests override this). Throws IOException on any network or HTTP error. */
 protected String post(String body) throws IOException {
  HttpURLConnection con = (HttpURLConnection) URI.create(URL).toURL().openConnection();
  try {
   con.setRequestMethod("POST");
   con.setConnectTimeout(8000); con.setReadTimeout(12000);
   con.setDoOutput(true);
   con.setRequestProperty("Content-Type", "application/json; charset=utf-8");
   con.setRequestProperty("Authorization", "Bearer "+key);
   try(OutputStream out = con.getOutputStream()) { out.write(body.getBytes(StandardCharsets.UTF_8)); }
   int status = con.getResponseCode();
   if(status/100!=2) throw new IOException("HTTP "+status);
   try(InputStream in = con.getInputStream()) { return new String(in.readAllBytes(), StandardCharsets.UTF_8); }
  } catch(SocketTimeoutException e) {
   throw new IOException("timeout");
  } finally { con.disconnect(); }
 }

 /** results[].title/url/content → hits; only http(s) links, text trimmed to a short extract. */
 static Hit[] parse(String text) {
  JsonText.Value root;
  try { root = JsonText.parse(text); } catch(IllegalArgumentException e) { return new Hit[0]; }
  Hit[] tmp = new Hit[MAX_HITS]; int n = 0;
  for(int i=0; i<20 && n<MAX_HITS; i++) {
   JsonText.Value r = root.path("results["+i+"]");
   if(r.isAbsent()) break;
   String url = r.get("url").text("").trim(), title = r.get("title").text("").trim();
   if(!(url.startsWith("https://") || url.startsWith("http://")) || title.isEmpty()) continue;
   String snippet = r.get("content").text("").replaceAll("\\s+", " ").trim();
   if(snippet.length()>160) snippet = snippet.substring(0, 157)+"...";
   tmp[n++] = new Hit(title.length()>90 ? title.substring(0, 87)+"..." : title, url, snippet);
  }
  Hit[] out = new Hit[n];
  for(int i=0;i<n;i++) out[i] = tmp[i];
  return out;
 }

 private Hit[] fromCache(String query, LocalDateTime now) {
  for(int i=0;i<cacheQuery.length;i++)
   if(query.equalsIgnoreCase(cacheQuery[i]) && cacheAt[i].plusHours(CACHE_HOURS).isAfter(now)) return cacheHits[i];
  return null;
 }

 private void remember(String query, LocalDateTime now, Hit[] hits) {
  int slot = 0;
  for(int i=0;i<cacheQuery.length;i++) {
   if(cacheQuery[i]==null) { slot = i; break; }
   if(cacheAt[i].isBefore(cacheAt[slot])) slot = i;
  }
  cacheQuery[slot] = query; cacheAt[slot] = now; cacheHits[slot] = hits;
 }

 private void resetIfNewDay(LocalDate today) {
  if(today.equals(countDate)) return;
  countDate = today; appCount = 0;
  for(int i=0;i<userCount;i++) { users[i] = null; userCounts[i] = 0; }
  userCount = 0;
 }

 private int userIndex(String who) {
  for(int i=0;i<userCount;i++) if(users[i].equals(who)) return i;
  return -1;
 }
}
