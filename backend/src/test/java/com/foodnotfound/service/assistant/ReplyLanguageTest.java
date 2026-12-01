package com.foodnotfound.service.assistant;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Final browser check: a BM question ("esok ada siapa nak pergi?") got a Chinese reply after earlier Chinese turns. */
class ReplyLanguageTest {

 @Test void theCurrentMessageDecidesTheLanguage() {
  assertTrue(ReplyComposer.language("esok ada siapa nak pergi?").startsWith("Bahasa Melayu"));
  assertTrue(ReplyComposer.language("我不吃海鲜").startsWith("Simplified Chinese"));
  assertEquals("English", ReplyComposer.language("who's going out tonight?"));
 }

 @Test void aReplyInTheWrongScriptIsRejected() {
  String bm = ReplyComposer.language("esok ada siapa nak pergi?");
  assertNotNull(ReplyComposer.wrongLanguage("明天有 2 个 group：SS15 · 明天 12:30 pm", bm));
  assertNull(ReplyComposer.wrongLanguage("Esok ada 2 perjalanan: SS15 · Esok 12:30 pm, tinggal 1 tempat.", bm));
  String zh = ReplyComposer.language("明天有谁去？");
  assertNotNull(ReplyComposer.wrongLanguage("Tomorrow there are 2 rides to SS15 and Mid Valley.", zh));
  assertNull(ReplyComposer.wrongLanguage("明天有 2 个行程：SS15 · 明天 12:30 pm，剩 1 位。", zh));
  assertNull(ReplyComposer.wrongLanguage("2 rides tomorrow: SS15 at 12:30 pm.", "English"));
 }
}
