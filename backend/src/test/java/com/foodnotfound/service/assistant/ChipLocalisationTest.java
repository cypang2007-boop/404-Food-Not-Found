package com.foodnotfound.service.assistant;

import com.foodnotfound.model.CarpoolRequest;
import com.foodnotfound.model.Restaurant;
import com.foodnotfound.service.AIHelper;
import com.foodnotfound.service.AssistantOrchestrator;
import com.foodnotfound.service.CarpoolManager;
import com.foodnotfound.service.PreferenceManager;
import com.foodnotfound.service.Recommender;
import com.foodnotfound.service.RestaurantManager;
import com.foodnotfound.service.ReviewManager;
import com.foodnotfound.util.TasteTagger;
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

/**
 * Final polish: suggestion chips and taste-tag labels follow the conversation's language, and EVERY localised chip,
 * sent back as typed text, routes exactly like its English original (same intent, same trip / food slots).
 * Each language runs in a fresh store with the same seeded rides and the same turns before the chip.
 * "Now" = Sat 28 Nov 2026, 12:00 Malaysia time. No real AI.
 */
class ChipLocalisationTest {
 @TempDir Path dir;
 static final ZoneId KL = ZoneId.of("Asia/Kuala_Lumpur");
 static final String ME = "26000002", OTHER = "26000003";
 private static final String[] TRIP_SLOTS = {"destination", "date", "time", "maxBudget", "cuisine", "spicy"};
 private int runs = 0;

 @BeforeEach void freeze() { TimeUtil.useClock(Clock.fixed(LocalDateTime.of(2026, 11, 28, 12, 0).atZone(KL).toInstant(), KL)); }
 @AfterEach void reset() { TimeUtil.resetClock(); }

 /** A fresh app (own data dir) with two rides tonight, one tomorrow 7pm, and two restaurants. */
 private AssistantOrchestrator fresh() {
  String d = dir.resolve("run"+(runs++)).toString();
  new java.io.File(d).mkdirs();
  CarpoolManager cp = new CarpoolManager(30, d); cp.load();
  PreferenceManager prefs = new PreferenceManager(d); prefs.load();
  RestaurantManager restaurants = new RestaurantManager(new com.foodnotfound.model.Restaurant[0]);
  Restaurant a = new Restaurant(); a.setId("r1"); a.setName("Sushi Place"); a.setCuisine("Japanese"); a.setPriceLevel(20);
  Restaurant b = new Restaurant(); b.setId("r2"); b.setName("Mamak Corner"); b.setCuisine("Mamak"); b.setPriceLevel(10);
  restaurants.add(a); restaurants.add(b);
  seed(cp, "SS2", "2026-11-28T19:00"); seed(cp, "Bangsar", "2026-11-28T20:30"); seed(cp, "SS2", "2026-11-29T19:00");
  return new AssistantOrchestrator(new AIHelper("http://x", "m", ""), cp, restaurants, new ReviewManager(), prefs, new Recommender());
 }
 private static void seed(CarpoolManager cp, String dest, String when) {
  CarpoolRequest r = new CarpoolRequest();
  r.setUserId(OTHER); r.setDestinationArea(dest); r.setDepartureDateTime(when); r.setPreferredGroupSize(4);
  cp.createGroup(r, true);
 }
 private static String slot(TurnResult r, String key) { for(String[] kv:r.slots) if(kv[0].equals(key)) return kv[1]; return null; }
 private static TurnResult.Action action(TurnResult r, String type) { for(TurnResult.Action a:r.actions) if(a.type.equals(type)) return a; return null; }

 /** Runs the same turns in a fresh app, then the chip in that language; returns the chip's reply. */
 private TurnResult send(String[] before, String chip, String lang) {
  AssistantOrchestrator o = fresh();
  String sid = null;
  for(String t:before) sid = o.chat(ME, sid, t).sessionId;
  return o.chat(ME, sid, Suggestions.localise(chip, lang));
 }

 /** The English chip and its BM / 中文 versions route alike: same intent, same slots, same button values. */
 private void routesAlike(String[] before, String chip) {
  TurnResult en = send(before, chip, TasteMemory.EN);
  for(String lang:new String[]{TasteMemory.MS, TasteMemory.ZH}) {
   String local = Suggestions.localise(chip, lang);
   assertNotEquals(chip, local, "chip is localised for "+lang+": "+chip);
   TurnResult r = send(before, chip, lang);
   String why = "“"+local+"” ("+lang+") vs “"+chip+"”: "+r.reply+"  ||  EN: "+en.reply;
   assertEquals(en.intent, r.intent, why);
   for(String k:TRIP_SLOTS) assertEquals(slot(en, k), slot(r, k), k+" — "+why);
   for(String type:new String[]{"join_group", "fill_carpool", "open_maps", "undo_pref"}) {
    TurnResult.Action a = action(en, type), b = action(r, type);
    assertEquals(a==null, b==null, type+" — "+why);
    if(a!=null && b!=null && !type.equals("undo_pref")) assertEquals(a.value, b.value, type+" — "+why);
   }
  }
 }

 private static final String[] NONE = {};
 private static final String[] RIDE = {"anyone riding to SS2 tomorrow 7pm?"};

 @Test void everyFixedChipIsLocalisedAndRoutesLikeTheEnglishOne() {
  for(String[] row:Suggestions.FIXED) assertTrue(row[1]!=null && row[2]!=null && !row[1].equals(row[0]) && !row[2].equals(row[0]), row[0]);
  routesAlike(NONE, "Who's going out tonight?");
  routesAlike(NONE, "Any rides tomorrow?");
  routesAlike(new String[]{"who's going out tonight?"}, "Join the first one");
  routesAlike(RIDE, "Start my own ride");
  routesAlike(RIDE, "Nearby areas?");
  routesAlike(RIDE, "Try 30 min later");
  routesAlike(new String[]{"plan a trip to SS2 tomorrow 7pm"}, "Compare Grab vs LRT");
  routesAlike(RIDE, "Plan my trip");
  routesAlike(new String[]{"plan a trip to SS2 tomorrow 7pm"}, "Show me the map");
  routesAlike(new String[]{"something to eat under RM30"}, "Cheaper options");
  routesAlike(NONE, "Something spicy under RM15");
  routesAlike(NONE, "Plan Friday 7pm dinner at Mid Valley");
  routesAlike(new String[]{"remember I love spicy food"}, "What do you remember about me?");
  routesAlike(NONE, "Recommend something for me");
  routesAlike(new String[]{"anyone riding to SS2?"}, "Tomorrow 7pm");
  routesAlike(new String[]{"anyone riding to SS2?"}, "This Friday 7pm");
  routesAlike(new String[]{"I'm hungry"}, "Japanese");
  routesAlike(new String[]{"I'm hungry"}, "Malay");
  routesAlike(new String[]{"I'm hungry"}, "Under RM15");
 }

 @Test void dynamicChipsAreLocalisedAndRouteAlike() {
  routesAlike(RIDE, "Show 8pm instead");
  routesAlike(new String[]{"remember I love spicy food"}, "Forget spicy");
  routesAlike(NONE, "Carpool to SS2 tonight 8pm");
  routesAlike(new String[]{"something to eat under RM30"}, "Somewhere near SS2");
  routesAlike(new String[]{"japanese food please"}, "Remember I like Japanese food");
  routesAlike(new String[]{"something spicy"}, "Remember I like spicy food");
  routesAlike(NONE, "Plan my trip to Mid Valley Friday 7pm");
  assertEquals("Tukar ke 8pm", Suggestions.localise("Show 8pm instead", TasteMemory.MS));
  assertEquals("改成 8pm", Suggestions.localise("Show 8pm instead", TasteMemory.ZH));
 }

 @Test void theChipsShownFollowTheConversationsLanguage() {
  AssistantOrchestrator o = fresh();
  TurnResult ms = o.chat(ME, null, "malam ni siapa nak keluar?");
  assertArrayEquals(new String[]{"Masuk yang pertama", "Mulakan perjalanan sendiri", "Esok ada siapa nak pergi?"}, ms.suggestions, ms.reply);
  TurnResult zh = o.chat(ME, null, "今晚有谁去？");
  assertArrayEquals(new String[]{"加入第一个", "我自己发起", "明天有谁去？"}, zh.suggestions, zh.reply);
  TurnResult en = o.chat(ME, null, "who's going out tonight?");
  assertArrayEquals(new String[]{"Join the first one", "Start my own ride", "Any rides tomorrow?"}, en.suggestions);
  // a localised chip keeps the conversation in that language
  TurnResult next = o.chat(ME, ms.sessionId, ms.suggestions[0]);
  assertEquals("join", next.intent, next.reply);
  assertArrayEquals(new String[]{"Siapa nak keluar malam ni?", "Mulakan perjalanan sendiri"}, next.suggestions, next.reply);
  // every BM chip is itself read as BM, so tapping one keeps the conversation in BM
  for(String[] row:Suggestions.FIXED) {
   assertEquals(TasteMemory.MS, TasteMemory.lang(row[1]), row[1]);
   assertEquals(TasteMemory.ZH, TasteMemory.lang(row[2]), row[2]);
  }
 }

 @Test void tagLabelsInRepliesFollowTheLanguage() {
  assertEquals("🚫 elak makanan laut", TasteTagger.label(TasteTagger.tag("saya tak makan seafood")[0], "ms"));
  assertEquals("🚫 不吃海鲜", TasteTagger.label(TasteTagger.tag("我不吃海鲜")[0], "zh"));
  assertEquals("🚫 不吃辣", TasteTagger.label(TasteTagger.tag("我不吃辣")[0], "zh"));
  assertEquals("🌶 suka pedas", TasteTagger.label(TasteTagger.tag("saya suka pedas")[0], "ms"));
  assertEquals("🍣 喜欢日本菜", TasteTagger.label(TasteTagger.tag("我喜欢日本菜")[0], "zh"));
  assertEquals("🥦 素食", TasteTagger.label(TasteTagger.tag("我吃素")[0], "zh"));
  TasteTagger.Tag seafood = TasteTagger.tag("I don't eat seafood")[0];
  assertEquals(seafood.label, TasteTagger.label(seafood, "en"), "English keeps the stored label");

  AssistantOrchestrator o = fresh();
  TurnResult ms = o.chat(ME, null, "saya tak makan seafood");
  assertTrue(ms.reply.startsWith("Faham — 🚫 elak makanan laut (belum disimpan)."), ms.reply);
  TurnResult zh = o.chat(ME, null, "我不吃辣");
  assertTrue(zh.reply.startsWith("明白了：🚫 不吃辣（还没保存）。"), zh.reply);
  TurnResult saved = o.chat(ME, null, "记住我喜欢日本菜");
  assertTrue(saved.reply.startsWith("已保存：“我喜欢日本菜” → 🍣 喜欢日本菜"), saved.reply);
  TurnResult list = o.chat(ME, null, "apa awak ingat pasal saya?");
  assertTrue(list.reply.contains("🍣 suka makanan Jepun"), list.reply);
  TurnResult en = o.chat(ME, null, "what do you remember about me");
  assertTrue(en.reply.contains("🍣 likes Japanese"), "English replies keep the English labels: "+en.reply);
 }
}
