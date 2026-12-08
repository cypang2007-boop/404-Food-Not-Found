package com.foodnotfound.service;

import com.foodnotfound.service.assistant.TurnResult;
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
 * AI plan A2 (4 Dec browser report): "are u ai" after a food search re-ran the search, because any message of
 * 12 characters or less counted as a follow-up. Small talk now gets its own short answer and keeps the topic.
 */
class AssistantChitChatTest {
 @TempDir Path dir;
 static final ZoneId KL = ZoneId.of("Asia/Kuala_Lumpur");
 static final String ME = "26001111";
 private AssistantOrchestrator o;

 @BeforeEach void setUp() {
  TimeUtil.useClock(Clock.fixed(LocalDateTime.of(2026, 12, 4, 19, 0).atZone(KL).toInstant(), KL));
  CarpoolManager cp = new CarpoolManager(30, dir.toString()); cp.load();
  PreferenceManager prefs = new PreferenceManager(dir.toString()); prefs.load();
  o = new AssistantOrchestrator(new AIHelper("http://x", "m", ""), cp, new RestaurantManager(new com.foodnotfound.model.Restaurant[0]),
   new ReviewManager(), prefs, new Recommender());
 }
 @AfterEach void reset() { TimeUtil.resetClock(); }

 @Test void areYouAiAfterAFoodSearchIsAnsweredNotASearchAgain() {
  TurnResult first = o.chat(ME, null, "something spicy under RM15");
  assertEquals("food", first.intent);
  TurnResult r = o.chat(ME, first.sessionId, "are u ai");
  assertEquals("chitchat", r.intent, r.reply);
  assertTrue(r.reply.contains("AI helper"), r.reply);
  assertFalse(r.reply.contains("RM15"), "no repeat of the food list: "+r.reply);
  // the topic is kept: a real follow-up still continues the food search
  assertEquals("food", o.chat(ME, first.sessionId, "cheaper options").intent);
 }

 @Test void thanksLaughByeAndOkAreSmallTalk() {
  String s = o.chat(ME, null, "something spicy under RM15").sessionId;
  for(String text : new String[]{"thanks", "thank u!", "lol", "haha nice", "bye", "ok", "tq", "terima kasih", "谢谢"}) {
   TurnResult r = o.chat(ME, s, text);
   assertEquals("chitchat", r.intent, text+" → "+r.reply);
   assertFalse(r.reply.contains("Top picks"), text+" must not repeat the list");
  }
 }

 @Test void identityInEveryLanguage() {
  assertTrue(o.chat(ME, null, "r u a bot?").reply.contains("not a person"));
  assertTrue(o.chat(ME, null, "awak ai ke").reply.contains("bukan manusia"));
  assertTrue(o.chat(ME, null, "你是AI吗").reply.contains("不是真人"));
 }

 @Test void smallTalkWithARequestIsStillTheRequest() {
  assertEquals("food", o.chat(ME, null, "thanks, anything cheaper?").intent);
  assertEquals("carpool", o.chat(ME, null, "thanks! anyone riding to SS2 tonight?").intent);
 }
}
