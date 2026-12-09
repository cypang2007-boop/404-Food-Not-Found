package com.foodnotfound.service;

import com.foodnotfound.model.CarpoolRequest;
import com.foodnotfound.service.assistant.ReplyComposer;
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
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Final polish: (1) assistant replies describe rides like a person ("SS15 · Tomorrow 12:30 pm · 1 seat left"),
 * never by internal group ID — the ID only travels in the join button's value; (2) "Used your notes" only
 * when notes shaped a recommendation; (3) the remember offer and memory replies follow the student's language.
 * "Now" = Sat 28 Nov 2026, 12:00 Malaysia time. No real AI unless a stub is given.
 */
class AssistantPolishTest {
 @TempDir Path dir;
 static final ZoneId KL = ZoneId.of("Asia/Kuala_Lumpur");
 static final String ME = "26000002", OTHER = "26000003", THIRD = "26000004";
 static final Pattern ID = Pattern.compile("(?i)\\bGR-?\\s?\\d+");

 private CarpoolManager cp;
 private PreferenceManager prefs;

 static class StubAi extends AIHelper {
  String answer; int calls;
  StubAi(String answer) { super("http://localhost/x", "m", "test-key"); this.answer = answer; }
  @Override public String ask(String system, String prompt) { calls++; return answer; }
 }

 private AssistantOrchestrator orchestrator(AIHelper ai) {
  cp = new CarpoolManager(30, dir.toString()); cp.load();
  prefs = new PreferenceManager(dir.toString()); prefs.load();
  return new AssistantOrchestrator(ai==null ? new AIHelper("http://x", "m", "") : ai, cp, new RestaurantManager(new com.foodnotfound.model.Restaurant[0]), new ReviewManager(), prefs, new Recommender());
 }
 @BeforeEach void freeze() { TimeUtil.useClock(Clock.fixed(LocalDateTime.of(2026, 11, 28, 12, 0).atZone(KL).toInstant(), KL)); }
 @AfterEach void reset() { TimeUtil.resetClock(); }

 private String seed(String user, String dest, String when, int size) {
  CarpoolRequest r = new CarpoolRequest();
  r.setUserId(user); r.setDestinationArea(dest); r.setDepartureDateTime(when); r.setPreferredGroupSize(size);
  return cp.createGroup(r, true).getGroupId();
 }
 private static TurnResult.Action action(TurnResult r, String type) { for(TurnResult.Action a:r.actions) if(a.type.equals(type)) return a; return null; }
 private static void noIds(TurnResult r) {
  assertFalse(ID.matcher(r.reply).find(), "no internal group ID in the reply: "+r.reply);
  for(TurnResult.Action a:r.actions) {
   assertFalse(ID.matcher(a.label).find(), "no ID in a button label: "+a.label);
   if(a.confirm!=null) assertFalse(ID.matcher(a.confirm).find(), "no ID in the confirm question: "+a.confirm);
  }
 }

 // ================= 1. rides in words, never IDs =================
 @Test void boardRepliesDescribeRidesWithoutIds() {
  AssistantOrchestrator o = orchestrator(null);
  String ss2 = seed(OTHER, "SS2", "2026-11-28T19:00", 4);
  seed(THIRD, "Bangsar", "2026-11-28T20:30", 3);
  String ss15 = seed(OTHER, "SS15", "2026-11-29T12:30", 2);

  TurnResult tonight = o.chat(ME, null, "who's going out tonight?");
  noIds(tonight);
  assertTrue(tonight.reply.contains("1. SS2 · Tonight 7:00 pm · 3 seats left"), tonight.reply);
  assertTrue(tonight.reply.contains("2. Bangsar · Tonight 8:30 pm · 2 seats left"), tonight.reply);
  assertTrue(tonight.reply.contains("each if 4 share (estimate)"), "per-person estimate on the line: "+tonight.reply);
  assertEquals(ss2, action(tonight, "join_group").value, "the group ID only travels in the button value");
  assertEquals("Join SS2 · 7:00 pm", action(tonight, "join_group").label);

  TurnResult first = o.chat(ME, tonight.sessionId, "join the first one");
  noIds(first);
  assertEquals("join", first.intent);
  assertEquals(ss2, action(first, "join_group").value);
  assertTrue(first.reply.startsWith("SS2 · Tonight 7:00 pm · 3 seats left."), first.reply);

  TurnResult typed = o.chat(ME, tonight.sessionId, "join "+ss15);
  noIds(typed);
  assertEquals(ss15, action(typed, "join_group").value, "a typed ID still works");
  assertTrue(typed.reply.startsWith("SS15 · Tomorrow 12:30 pm · 1 seat left."), typed.reply);

  TurnResult esok = o.chat(ME, null, "esok ada siapa nak pergi?");
  noIds(esok);
  assertTrue(esok.reply.contains("SS15 · Esok 12:30 pm · tinggal 1 tempat") && !esok.reply.contains("1. "), "one ride → not numbered, in BM: "+esok.reply);
  assertFalse(esok.reply.contains("1. SS15"), esok.reply);
  assertTrue(esok.reply.contains("Join atau tidak"), "the safety line follows BM: "+esok.reply);

  TurnResult unknown = o.chat(ME, tonight.sessionId, "join GR-99");
  noIds(unknown);
  assertTrue(unknown.reply.startsWith("I can't find that ride"), unknown.reply);
 }

 @Test void searchAndPlanRepliesHaveNoIdsAndPointAtTheFirstOne() {
  AssistantOrchestrator o = orchestrator(null);
  String seven = seed(OTHER, "SS2", "2026-11-29T19:00", 4);
  String half = seed(THIRD, "SS2", "2026-11-29T19:20", 4);
  TurnResult search = o.chat(ME, null, "anyone riding to SS2 tomorrow 7pm?");
  noIds(search);
  assertTrue(search.reply.contains("1. SS2 · Tomorrow 7:00 pm · 3 seats left · leaves at your exact time"), search.reply);
  assertTrue(search.reply.contains("Best fit: the first one — leaves at your exact time"), search.reply);
  assertEquals(half, action(o.chat(ME, search.sessionId, "the second one"), "join_group").value);
  assertEquals(seven, action(o.chat(ME, search.sessionId, "join the first one"), "join_group").value);

  TurnResult plan = o.chat(ME, null, "plan a trip to SS2 tomorrow 7pm");
  assertEquals("plan_trip", plan.intent);
  noIds(plan);
  assertTrue(plan.reply.contains("1. SS2 · Tomorrow 7:00 pm · 3 seats left"), plan.reply);
  assertEquals(seven, action(plan, "join_group").value);
 }

 @Test void gateKeepsTheDestinationNotTheId() {
  String data = "RIDES:\n1. SS2 · Tonight 7:00 pm · 3 seats left · ≈ RM 3–4 each if 4 share (estimate)";
  assertNull(ReplyComposer.gate("Malam ni ada ride ke SS2 pukul 7:00 pm, tinggal 3 seats left — anggaran RM 3–4 seorang.", data, "SS2", false),
   "an AI reply without any ID is fine");
  assertNotNull(ReplyComposer.gate("Ada satu ride malam ni pukul 7:00 pm.", data, "SS2", false), "dropping the top ride's place is rejected");
  assertNotNull(ReplyComposer.gate("GR-1 ke SS2 pukul 7:00 pm.", data, "SS2", false), "an ID the data never showed is rejected");
 }

 @Test void aBahasaAiReplyWithoutIdsIsUsed() {
  StubAi ai = new StubAi("Malam ni ada yang nak ke SS2 pukul 7:00 pm, tinggal 3 seats left — anggaran ≈ RM 3–4 seorang kalau 4 orang kongsi.");
  AssistantOrchestrator o = orchestrator(ai);
  seed(OTHER, "SS2", "2026-11-28T19:00", 4);
  TurnResult r = o.chat(ME, null, "siapa nak pergi malam ni?");
  assertTrue(r.aiComposed, "the gate no longer demands an ID: "+r.reply);
  noIds(r);
  assertTrue(r.reply.contains("Join atau tidak"), r.reply);
 }

 // ================= 2. "Used your notes" only when notes shaped a recommendation =================
 @Test void memoryRepliesNeverCarryUsedNotes() {
  AssistantOrchestrator o = orchestrator(null);
  TurnResult saved = o.chat(ME, null, "remember I love spicy japanese food");
  assertNotNull(action(saved, "undo_pref"), saved.reply);
  assertEquals(0, saved.usedNotes.length, "save reply");
  TurnResult list = o.chat(ME, null, "what do you remember about me");
  assertTrue(list.reply.startsWith("Here's what you've told me (1 note)"), list.reply);
  assertEquals(0, list.usedNotes.length, "the list IS the notes — no 'Used your notes' line");
  TurnResult forget = o.chat(ME, null, "forget spicy");
  assertTrue(forget.reply.startsWith("Done — I removed 1 note"), forget.reply);
  assertEquals(0, forget.usedNotes.length, "forget reply");
  TurnResult missing = o.chat(ME, null, "forget durian");
  assertEquals(0, missing.usedNotes.length, "not-found forget lists the notes, still no used line");
 }

 // ================= 3. the remember offer and memory replies follow the language =================
 @Test void rememberOfferFollowsTheStudentsLanguage() {
  AssistantOrchestrator o = orchestrator(null);
  TurnResult ms = o.chat(ME, null, "saya tak makan seafood");
  assertTrue(ms.reply.contains("Nak saya ingat “saya tak makan seafood”? Tekan “Ingat ini” — saya simpan bila awak tekan sahaja."), ms.reply);
  assertTrue(ms.reply.startsWith("Faham"), "the Java acknowledgement is BM too: "+ms.reply);
  assertEquals("Ingat ini", action(ms, "save_pref").label);
  assertEquals("saya tak makan seafood", action(ms, "save_pref").value);
  assertFalse(ms.reply.contains("Remember this"), ms.reply);

  TurnResult zh = o.chat(ME, null, "我不吃辣");
  assertTrue(zh.reply.contains("要我记住“我不吃辣”吗？点“记住”——你按了我才会保存。"), zh.reply);
  assertTrue(zh.reply.startsWith("明白了"), zh.reply);
  assertEquals("记住", action(zh, "save_pref").label);

  TurnResult en = o.chat(ME, null, "I'm vegetarian");
  assertTrue(en.reply.contains("Tap “Remember this” — I only save when you press it."), en.reply);
  assertEquals("Remember this", action(en, "save_pref").label);

  TurnResult guest = o.chat(null, null, "saya tak makan seafood");
  assertTrue(guest.reply.contains("(Log masuk dan saya boleh ingat untuk awak.)"), guest.reply);
 }

 @Test void aNewTasteStatementAfterAnOfferIsNotANo() {
  AssistantOrchestrator o = orchestrator(null);
  TurnResult ms = o.chat(ME, null, "saya tak makan seafood");
  assertNotNull(action(ms, "save_pref"));
  TurnResult zh = o.chat(ME, ms.sessionId, "我不吃辣"); // 不 used to read as "no" to the pending offer
  assertTrue(zh.reply.contains("要我记住“我不吃辣”吗？"), zh.reply);
  assertEquals("记住", action(zh, "save_pref").label);
  TurnResult no = o.chat(ME, zh.sessionId, "不用");
  assertEquals("好的——我不会保存。", no.reply.trim(), "a plain 不用 still declines");
  TurnResult ms2 = o.chat(ME, null, "saya tak makan daging");
  TurnResult tak = o.chat(ME, ms2.sessionId, "tak");
  assertEquals("Tak apa — saya takkan simpan.", tak.reply.trim(), "a one-word 'tak' answers in the offer's language");
 }

 @Test void gateRejectsClaimsThatAnUnsavedNoteWasRecorded() {
  String data = "WHAT JAVA READ FROM THE MESSAGE: 🦐 avoids seafood";
  assertNotNull(ReplyComposer.gate("Nota tu dah direkod — tak makan seafood.", data, null, false));
  assertNotNull(ReplyComposer.gate("I've recorded that you avoid seafood.", data, null, false));
  assertNull(ReplyComposer.gate("Faham, awak tak makan seafood — belum disimpan lagi.", data, null, false));
 }

 @Test void savedUndoListAndForgetFollowTheLanguage() {
  AssistantOrchestrator o = orchestrator(null);
  TurnResult ms = o.chat(ME, null, "tolong ingat saya suka pedas");
  assertTrue(ms.reply.startsWith("Disimpan: “"), ms.reply);
  assertEquals("Batal", action(ms, "undo_pref").label);
  TurnResult zh = o.chat(ME, null, "记住我不吃海鲜");
  assertTrue(zh.reply.startsWith("已保存：“我不吃海鲜”"), zh.reply);
  assertEquals("撤销", action(zh, "undo_pref").label);

  TurnResult listMs = o.chat(ME, null, "apa awak ingat pasal saya?");
  assertTrue(listMs.reply.startsWith("Ini yang awak dah beritahu saya (2 nota):"), listMs.reply);
  assertTrue(listMs.reply.contains("“lupakan pedas”"), listMs.reply);
  TurnResult listZh = o.chat(ME, null, "你记得我什么？");
  assertTrue(listZh.reply.startsWith("你告诉过我的（2 条笔记）："), listZh.reply);
  TurnResult listEn = o.chat(ME, null, "what do you remember about me");
  assertTrue(listEn.reply.startsWith("Here's what you've told me (2 notes):"), listEn.reply);

  TurnResult forgetZh = o.chat(ME, null, "忘记辣");
  assertTrue(forgetZh.reply.startsWith("好了——我删除了 1 条关于“辣”的笔记："), forgetZh.reply);
  TurnResult forgetMs = o.chat(ME, null, "lupakan seafood");
  assertTrue(forgetMs.reply.startsWith("Siap — saya buang 1 nota pasal “seafood”:"), forgetMs.reply);
 }
}
