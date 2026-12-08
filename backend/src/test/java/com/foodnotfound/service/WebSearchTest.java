package com.foodnotfound.service;

import com.foodnotfound.service.assistant.TurnResult;
import com.foodnotfound.service.assistant.WebSpecialist;
import com.foodnotfound.util.TimeUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.*;

/** AI plan D: web search only for intercity trips and breakdown news; Java-written queries, limits, cache, links. */
class WebSearchTest {
 @TempDir Path dir;
 static final ZoneId KL = ZoneId.of("Asia/Kuala_Lumpur");
 static final String ME = "26001111";

 /** A fake Tavily: counts calls, remembers the last body, answers two pages (one with a bad link). */
 static class FakeWeb extends WebSearchService {
  int calls = 0; String lastBody;
  FakeWeb() { super("tvly-test"); }
  @Override protected String post(String body) {
   calls++; lastBody = body;
   return "{\"results\":[{\"title\":\"KL to Ipoh express bus\",\"url\":\"https://www.easybook.com/en-my/bus/kl-ipoh\",\"content\":\"Buses from TBS\"},"
    + "{\"title\":\"Bad\",\"url\":\"javascript:alert(1)\",\"content\":\"x\"},"
    + "{\"title\":\"Ipoh bus times\",\"url\":\"https://example.org/ipoh\",\"content\":\"Times\"}]}";
  }
 }

 @BeforeEach void clock() { TimeUtil.useClock(Clock.fixed(LocalDateTime.of(2026, 12, 4, 17, 0).atZone(KL).toInstant(), KL)); }
 @AfterEach void reset() { TimeUtil.resetClock(); }

 @Test void onlyIntercityAndBreakdownsAreSearched() {
  assertEquals("express bus TBS Kuala Lumpur to Ipoh tickets", WebSpecialist.plan("bus to Ipoh this weekend").query());
  assertEquals("KTM ETS train Kuala Lumpur to Penang tickets", WebSpecialist.plan("ETS train to penang").query());
  assertEquals("express bus TBS Kuala Lumpur to Johor Bahru tickets", WebSpecialist.plan("balik JB saturday").query());
  WebSpecialist.Plan news = WebSpecialist.plan("is the kelana jaya line down?");
  assertEquals("LRT Kelana Jaya Line service disruption today", news.query());
  assertTrue(news.news());
  assertEquals("Rapid KL LRT service disruption today", WebSpecialist.plan("lrt rosak ke").query());
  assertNull(WebSpecialist.plan("bus to SS2 tonight"), "the Klang Valley is our own data");
  assertNull(WebSpecialist.plan("carpool to mid valley 7pm"));
  assertNull(WebSpecialist.plan("something spicy under RM15"));
 }

 @Test void theQueryNeverCarriesTheStudentsOwnWords() {
  String q = WebSpecialist.plan("my friend Aina 26001111 at KK8 wants a bus to Ipoh").query();
  assertEquals("express bus TBS Kuala Lumpur to Ipoh tickets", q);
 }

 @Test void resultsAreCachedLimitedAndOnlyRealLinks() {
  FakeWeb web = new FakeWeb();
  WebSearchService.Result r = web.search(ME, "express bus TBS Kuala Lumpur to Ipoh tickets", false);
  assertTrue(r.ok());
  assertEquals(2, r.hits().length, "the javascript: link is dropped");
  assertTrue(web.lastBody.contains("\"query\":\"express bus TBS Kuala Lumpur to Ipoh tickets\""));
  assertFalse(web.lastBody.contains("tvly-test"), "the key goes in the header, never the body");
  web.search(ME, "express bus TBS Kuala Lumpur to Ipoh tickets", false);
  assertEquals(1, web.calls, "the same question within 24 h comes from the cache");
  for(int i=0;i<4;i++) assertTrue(web.search(ME, "q"+i, false).ok());
  WebSearchService.Result sixth = web.search(ME, "one more", false);
  assertFalse(sixth.ok());
  assertTrue(sixth.message().contains("today's 5 web searches"));
  assertEquals(5, web.calls);
 }

 @Test void theAssistantShowsLinksOrAPlainSearchLink() {
  CarpoolManager cp = new CarpoolManager(30, dir.toString()); cp.load();
  PreferenceManager prefs = new PreferenceManager(dir.toString()); prefs.load();
  AssistantOrchestrator o = new AssistantOrchestrator(new AIHelper("http://x", "m", ""), cp,
   new RestaurantManager(new com.foodnotfound.model.Restaurant[0]), new ReviewManager(), prefs, new Recommender());
  TurnResult off = o.chat(ME, null, "bus to Ipoh this weekend");
  assertEquals("web", off.intent);
  assertTrue(off.reply.contains("Web search isn't set up"), off.reply);
  assertEquals("open_link", off.actions[0].type);
  assertTrue(off.actions[0].value.startsWith("https://www.google.com/search?q="));
  o.setWebSearch(new FakeWeb());
  TurnResult on = o.chat(ME, null, "bus to Ipoh this weekend");
  assertTrue(on.reply.contains("1. KL to Ipoh express bus (easybook.com)"), on.reply);
  assertTrue(on.reply.contains("check before you buy"), on.reply);
  assertEquals("https://www.easybook.com/en-my/bus/kl-ipoh", on.actions[0].value);
 }
}
