package com.foodnotfound.service.assistant;

import com.foodnotfound.service.ConflictException;
import com.foodnotfound.service.PreferenceManager;
import com.foodnotfound.util.TasteTagger;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Module 5 in the chat: the assistant REMEMBERS what a student tells it — but only through a button.
 * - A personal, memorable sentence ("I'm vegetarian", "saya tak makan seafood", 我不吃辣) gets a
 *   save_pref action whose value is the student's own sentence and label "Remember this". Never auto-saved.
 * - After the same cuisine twice in one conversation, the assistant asks once ("I like Japanese food").
 * - "remember …" offers that sentence; "forget spicy" removes the matching notes and lists them;
 *   "what do you know about me" lists every note with the tags Java read from it.
 * The only state the chat changes itself is "forget …", which the student asked for in words and
 * which is confirmed by listing exactly what was removed.
 * v3 (M4_PRODUCT_DIRECTION decision 4): an EXPLICIT command anywhere in the sentence ("I love japanese, spicy,
 * remember", "ingat saya suka pedas", 记住我不吃辣) with taste content is saved at once — the student asked in
 * words, and a save is trivial and reversible, so the reply offers Undo (undo_pref) instead of a confirm.
 * A question ("what do you remember about me?") still LISTS the notes. Implicit statements still only get
 * the "Remember this" button.
 */
public class TasteMemory {
 private final PreferenceManager preferences;
 public TasteMemory(PreferenceManager preferences) { this.preferences = preferences; }

 private static final Pattern REMEMBER = Pattern.compile(
  "^\\s*(?:please\\s+|pls\\s+|can you\\s+|could you\\s+|tolong\\s+)?(?:remember|ingat|note|save)\\s*(?:that|this|:|-|,)?\\s*(.*)$|^\\s*(?:请)?记住[：:，,]?\\s*(.*)$",
  Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
 private static final Pattern FORGET = Pattern.compile(
  "(?:forget|remove|delete|lupakan|padam|buang)\\s+(?:about\\s+|that\\s+|my\\s+|the\\s+|note\\s+|notes\\s+|tentang\\s+|pasal\\s+|i\\s+said\\s+)*(.*)$|(?:忘记|删除|忘掉)(?:我)?(?:说的|关于)?(.*)$",
  Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

 // v3 explicit save commands, anywhere in the sentence (EN / BM / 中文), with polite fillers around them
 private static final Pattern COMMAND = Pattern.compile(
  "(?iu)(?<![\\p{L}\\p{N}])(?:(?:please|pls|plz|can you|could you|tolong)\\s+)?(?:remember|save this|save that|note that|note this|keep in mind|ingat|simpan)"
  + "(?:\\s+(?:that|this|ya|yah|lah|ni|tu|for me|please|pls|ok|okay))*(?![\\p{L}\\p{N}])\\s*[:：,，\\-]?|(?:请)?(?:帮我)?记住[：:，,]?");
 private static final Pattern QUESTION_START = Pattern.compile(
  "(?iu)^\\s*(?:what|which|do you|did you|can you tell|tell me|show|list|apa|adakah|awak ingat apa|kau ingat apa|你记得|你知道)\\b.*");
 private static final Pattern THIS = Pattern.compile("(?iu)(?<![\\p{L}])(?:this|that|it|these|ni|tu|这个)(?![\\p{L}])");

 // polish: the memory lines follow the student's language, like the carpool safety lines (ReplyComposer.language)
 static final String EN = "en", MS = "ms", ZH = "zh";
 /** "en" / "ms" / "zh" for this message — the same detection the assistant uses for its safety lines. */
 static String lang(String text) {
  String l = ReplyComposer.language(text);
  if(l.startsWith("Bahasa")) return MS;
  if(l.startsWith("Simplified")) return ZH;
  if(text==null) return EN;
  // a tapped chip ("Esok 7pm", "Bawah RM15") is too short for the general detector — it is the language it was made in
  for(String[] row:Suggestions.FIXED) if(row[1].equalsIgnoreCase(text.trim())) return MS;
  // a short BM memory command ("lupakan seafood", "ingat ni") has too few Malay words for the general detector
  return BM_COMMAND.matcher(text).find() ? MS : EN;
 }
 private static final Pattern BM_COMMAND = Pattern.compile("(?iu)(?<![\\p{L}])(?:ingat|simpan|lupakan|padam|buang|tolong)(?![\\p{L}])");
 private static String say(String lang, String en, String ms, String zh) { return MS.equals(lang) ? ms : ZH.equals(lang) ? zh : en; }
 /** The save button's label: "Remember this" / "Ingat ini" / "记住". */
 static String rememberLabel(String lang) { return say(lang, "Remember this", "Ingat ini", "记住"); }

 /** True when the message contains an explicit "remember / save this / ingat / simpan / 记住" command. */
 static boolean hasCommand(String text) { return text!=null && COMMAND.matcher(text).find(); }

 /** "what do you remember about me", "do you remember I like…?" — asking, not telling. */
 static boolean isQuestion(String raw) {
  String t = raw.trim();
  if(t.endsWith("?") || t.endsWith("？") || t.contains("吗") || t.contains("什么")) return true;
  if(QUESTION_START.matcher(t).matches()) return true;
  return IntentRouter.has(" "+t.toLowerCase(Locale.ROOT)+" ", "about me|pasal saya|tentang saya");
 }

 /** The note text = the message without the command words: "I love japanese, spicy, remember" → "I love japanese, spicy". */
 static String stripCommand(String text) {
  if(text==null) return "";
  String t = COMMAND.matcher(text).replaceAll(" ");
  t = t.replaceAll("[ \\t]+", " ").replaceAll("\\s+([,，.。!！])", "$1").replaceAll("([,，])\\s*(?=[,，])", "");
  return t.trim().replaceAll("^[\\s:：,，.。!！\\-]+|[\\s:：,，.。!！\\-]+$", "").trim();
 }

 /**
  * "Remember I like this" (a suggestion chip after a food search) → the food the student just searched for,
  * in plain words ("I like spicy Japanese food"); null when the session has nothing to point at.
  */
 static String fromThis(TurnContext ctx, String stripped) {
  if(!THIS.matcher(stripped).find()) return null;
  Slots s = ctx.slots();
  String cuisine = s.get("cuisine");
  boolean spicy = s.has("spicy");
  if(cuisine==null && !spicy) return null;
  return "I like "+(spicy ? "spicy " : "")+(cuisine!=null ? cuisine+" food" : "food");
 }

 /** "🍣 likes Japanese · 🌶 likes spicy". */
 static String dotLabels(TasteTagger.Tag[] tags) { return dotLabels(tags, EN); }
 /** The same in the student's language ("🍣 suka makanan Jepun" / "🍣 喜欢日本菜"). */
 static String dotLabels(TasteTagger.Tag[] tags, String lang) { return join(tags, lang, " · "); }
 /** "🍣 likes Japanese, 🌶 likes spicy" in the student's language. */
 static String labels(TasteTagger.Tag[] tags, String lang) { return join(tags, lang, ZH.equals(lang) ? "、" : ", "); }
 private static String join(TasteTagger.Tag[] tags, String lang, String sep) {
  StringBuilder b = new StringBuilder();
  for(TasteTagger.Tag t:tags) b.append(b.length()==0 ? "" : sep).append(TasteTagger.label(t, lang));
  return b.toString();
 }

 /** v3 explicit save: saved now, Undo button. Duplicates and the 30-note limit are answered honestly. */
 private Draft saveNow(TurnContext ctx, String note) {
  ctx.session.pendingPrefConfirm = null;
  ctx.session.prefTrusted = true; // spec v3 7e: one explicit save → later consistent signals save silently
  String lang = lang(ctx.text);
  PreferenceManager.Saved saved;
  try { saved = preferences.add(ctx.userId(), note); }
  catch(ConflictException e) { return Draft.text(e.getMessage()); }
  catch(IllegalArgumentException e) { return Draft.text(say(lang, "I couldn't save that: ", "Saya tak dapat simpan: ", "没能保存：")+e.getMessage()); }
  Draft d;
  if(saved.duplicate) d = Draft.text(say(lang, "I already have “"+saved.note.text+"” in your taste notes — nothing new was saved.",
   "“"+saved.note.text+"” dah ada dalam nota citarasa awak — tiada yang baru disimpan.",
   "你的口味笔记里已经有“"+saved.note.text+"”了——没有新保存。"));
  else {
   StringBuilder b = new StringBuilder(say(lang, "Saved: “", "Disimpan: “", "已保存：“")+saved.note.text+"” → "+dotLabels(saved.note.tags(), lang));
   for(String c:saved.conflicts) b.append("\n").append(c);
   d = Draft.text(b.toString());
   d.action(new TurnResult.Action("undo_pref", say(lang, "Undo", "Batal", "撤销"), saved.note.id));
  }
  d.suggestions = new String[]{"What do you remember about me?", "Recommend something for me"};
  return d;
 }

 // ================= offers =================
 /** The student's sentence as a note when it is worth remembering, else null. */
 static String memorableNote(String text) {
  if(text==null) return null;
  String t = text.trim().replaceAll("[ \\t]+", " ");
  // browser test: "btw I'm vegetarian" was saved with the filler word — drop chat fillers at the start
  t = t.replaceAll("(?i)^(?:(?:btw|by the way|fyi|oh|also|and|ok|okay|actually|just so you know|sebenarnya|oh ya|lagi satu|对了|另外)[\\s,:;.!-]+)+", "");
  if(t.isEmpty() || t.length()>PreferenceManager.MAX_TEXT) return null;
  return TasteTagger.isPersonal(t) ? t : null;
 }

 /** A short reply for a memorable sentence that isn't a food/trip request ("I hate waiting"). */
 Draft memorableReply(TurnContext ctx) {
  TasteTagger.Tag[] tags = TasteTagger.tag(ctx.text);
  String lang = lang(ctx.text), what = tags.length>0 ? " — "+labels(tags, lang) : "";
  Draft d = Draft.text(say(lang, "Understood"+what+" (not saved yet).", "Faham"+what+" (belum disimpan).",
   "明白了"+(tags.length>0 ? "："+labels(tags, lang) : "")+"（还没保存）。"));
  // final polish: the Java line is now written in BM / 中文 itself, so no AI call — the AI kept claiming
  // "Noted" / "已记下" / "dah direkod" right next to "not saved yet", and told students to type a save command
  return d;
 }

 /** Adds the "Remember this" button (and one line of text) when the message is memorable. Never saves. */
 void offer(TurnContext ctx, Draft d) {
  if(d.has("save_pref")) return;
  String note = memorableNote(ctx.text);
  if(note==null) return;
  String lang = lang(ctx.text);
  if(!ctx.signedIn()) { d.suffix += "\n\n"+say(lang, "(Sign in and I can remember that for you.)", "(Log masuk dan saya boleh ingat untuk awak.)", "（登录后我就能帮你记住。）"); return; }
  if(preferences.hasNote(ctx.userId(), note)) { d.suffix += "\n\n"+say(lang, "I already have that in your taste notes.", "Itu dah ada dalam nota citarasa awak.", "你的口味笔记里已经有这条了。"); return; }
  if(preferences.noteCount(ctx.userId())>=PreferenceManager.MAX_NOTES) {
   int max = PreferenceManager.MAX_NOTES;
   d.suffix += "\n\n"+say(lang, "Your taste notes are full ("+max+") — remove an old one in My tastes if you want me to keep this.",
    "Nota citarasa awak dah penuh ("+max+") — buang satu yang lama dalam My tastes kalau nak saya simpan yang ni.",
    "你的口味笔记已满（"+max+" 条）——想保存这条的话，先在 My tastes 删掉一条旧的。");
   return;
  }
  button(ctx, d, note);
 }

 /** After the same cuisine twice in this conversation, ask once — as a note in plain words. */
 void offerCuisine(TurnContext ctx, Draft d, String cuisine, PreferenceManager.Summary taste) {
  ConversationSession s = ctx.session;
  if(!ctx.signedIn() || cuisine==null || s.prefDeclined || s.pendingPrefConfirm!=null || d.has("save_pref")) return;
  if(taste!=null) for(PreferenceManager.Item it:taste.likes) if(it.value().equalsIgnoreCase("cuisine:"+cuisine)) return;
  if(s.countSignal("cuisine", cuisine)<2) return;
  String note = "I like "+cuisine+" food";
  if(preferences.hasNote(ctx.userId(), note)) return;
  String lang = lang(ctx.text), label = rememberLabel(lang);
  // spec v3 point 7e passive memory: once the student has confirmed one taste this
  // session, a repeated consistent pattern saves silently — always disclosed, always undoable
  if(s.prefTrusted) {
   try { preferences.add(ctx.userId(), note); } catch(RuntimeException ignored) { return; }
   d.suffix += "\n\n"+say(lang, "Remembered “"+note+"” — you ask for it often. Say “forget "+cuisine+"” any time.",
    "Dah ingat “"+note+"” — awak kerap tanya. Cakap “lupakan "+cuisine+"” bila-bila masa.",
    "已记住“"+note+"”——你经常提到。随时说“忘记"+cuisine+"”。");
   d.action(new TurnResult.Action("undo_pref", undoLabel(lang), note));
   return;
  }
  s.pendingPrefConfirm = note;
  d.suffix += "\n\n"+say(lang, "You've asked for "+cuisine+" more than once — want me to remember “"+note+"”? Tap “"+label+"” (or say no).",
   "Awak dah tanya pasal "+cuisine+" lebih dari sekali — nak saya ingat “"+note+"”? Tekan “"+label+"” (atau cakap tak nak).",
   "你不止一次问到 "+cuisine+"——要我记住“"+note+"”吗？点“"+label+"”（或者说不用）。");
  d.action(new TurnResult.Action("save_pref", label, note));
 }

 private static String undoLabel(String lang) {
  return lang.startsWith("ms") ? "Batal" : lang.startsWith("zh") ? "撤销" : "Undo";
 }

 private void button(TurnContext ctx, Draft d, String note) {
  TasteTagger.Tag[] tags = TasteTagger.tag(note);
  ctx.session.pendingPrefConfirm = note;
  String lang = lang(ctx.text), label = rememberLabel(lang);
  d.suffix += "\n\n"+say(lang,
   "Want me to remember “"+note+"”"+(tags.length>0 ? " ("+PreferenceManager.labels(tags)+")" : "")+"? Tap “"+label+"” — I only save when you press it.",
   "Nak saya ingat “"+note+"”? Tekan “"+label+"” — saya simpan bila awak tekan sahaja.",
   "要我记住“"+note+"”吗？点“"+label+"”——你按了我才会保存。");
  d.action(new TurnResult.Action("save_pref", label, note));
 }

 // ================= the prefs intent =================
 public Draft prefs(TurnContext ctx) {
  ConversationSession s = ctx.session;
  String raw = ctx.text.trim();
  String t = " "+raw.toLowerCase(Locale.ROOT)+" ";
  String lang = lang(raw);
  if(!ctx.signedIn()) {
   Draft d = Draft.text(say(lang, "Sign in first (student ID + PIN at the top of the page) — taste notes are saved only for your own account.",
    "Log masuk dulu (ID pelajar + PIN di atas halaman) — nota citarasa hanya disimpan untuk akaun awak sendiri.",
    "请先登录（页面顶部的学号 + PIN）——口味笔记只会保存在你自己的账号里。"));
   d.suggestions = new String[]{"Who's going out tonight?", "Something spicy under RM15"};
   return d;
  }
  // a one-word "ok" / "tak" / "不用" can't show its language — answer in the language of the offer (the note's)
  if(s.pendingPrefConfirm!=null && Turns.isYesNo(raw) && EN.equals(lang)) lang = lang(s.pendingPrefConfirm);
  if(s.pendingPrefConfirm!=null && Turns.isYesNo(raw) && SmalltalkSpecialist.isYes(t) && !SmalltalkSpecialist.isNo(t)) {
   String note = s.pendingPrefConfirm;
   s.pendingPrefConfirm = null;
   String label = rememberLabel(lang);
   Draft d = Draft.text(say(lang, "Tap “"+label+"” to save “"+note+"” — I only save when you press the button, and you can edit or remove it any time in My tastes.",
    "Tekan “"+label+"” untuk simpan “"+note+"” — saya simpan bila awak tekan butang sahaja, dan awak boleh ubah atau buang bila-bila masa dalam My tastes.",
    "点“"+label+"”保存“"+note+"”——你按了按钮我才会保存，之后随时可以在 My tastes 修改或删除。"));
   return d.action(new TurnResult.Action("save_pref", label, note));
  }
  if(s.pendingPrefConfirm!=null && Turns.isYesNo(raw) && SmalltalkSpecialist.isNo(t)) {
   s.pendingPrefConfirm = null; s.prefDeclined = true;
   return Draft.text(say(lang, "No problem — I won't save it.", "Tak apa — saya takkan simpan.", "好的——我不会保存。"));
  }
  Matcher f = FORGET.matcher(raw);
  if(f.find()) return forget(ctx, clean(f.group(1)!=null ? f.group(1) : f.group(2)));
  // v3 explicit command anywhere + taste content → saved now (the old start-anchored REMEMBER missed
  // "I love japanese, spicy, remember" and listed the old notes instead — the bug this fixes)
  if(hasCommand(raw) && !isQuestion(raw)) {
   String note = stripCommand(raw);
   if(note.length()>PreferenceManager.MAX_TEXT) return tooLong(lang);
   if(!note.isEmpty() && TasteTagger.tag(note).length==0) { String pointed = fromThis(ctx, note); if(pointed!=null) note = pointed; }
   if(!note.isEmpty() && TasteTagger.tag(note).length>0) return saveNow(ctx, note);
  }
  if(IntentRouter.has(t, "what do you know|know about me|my notes|my tastes|my preferences|preferences|saved|my usual|tahu pasal saya|apa kau tahu")
     || raw.contains("你知道") || raw.contains("偏好")) return list(ctx);
  Matcher m = REMEMBER.matcher(raw);
  if(m.find()) {
   String note = clean(m.group(1)!=null ? m.group(1) : m.group(2));
   if(note.isEmpty()) return list(ctx);
   if(note.length()>PreferenceManager.MAX_TEXT) return tooLong(lang);
   if(preferences.hasNote(ctx.userId(), note)) return Draft.text(say(lang, "I already have “"+note+"” in your taste notes.",
    "“"+note+"” dah ada dalam nota citarasa awak.", "你的口味笔记里已经有“"+note+"”了。"));
   Draft d = Draft.text(say(lang, "Sure.", "Boleh.", "好的。"));
   button(ctx, d, note);
   return d;
  }
  return list(ctx);
 }

 private static Draft tooLong(String lang) {
  int max = PreferenceManager.MAX_TEXT;
  return Draft.text(say(lang, "That's a bit long for one note — keep it under "+max+" characters.",
   "Panjang sangat untuk satu nota — pastikan bawah "+max+" aksara.", "一条笔记有点太长了——请控制在 "+max+" 个字以内。"));
 }

 /** "what do you know about me": every note with what Java read from it, then the short summary. */
 /** AI plan B: what the app itself knows (name, residence, saved places, ride habits), each with its source. */
 static String aboutYou(TurnContext ctx) {
  if(ctx.me==null) return "";
  String[] facts = ctx.me.facts();
  if(facts.length==0) return "";
  StringBuilder b = new StringBuilder("From the app:\n");
  for(String f : facts) b.append("• ").append(f).append('\n');
  if(ctx.me.personalise) b.append("(Don't want this? Turn off “Use my history to personalise” in Settings.)\n");
  return b.append('\n').toString();
 }

 Draft list(TurnContext ctx) {
  PreferenceManager.Note[] notes = preferences.notes(ctx.userId());
  String lang = lang(ctx.text);
  String about = aboutYou(ctx);
  if(notes.length==0) { Draft none = Draft.text(about+say(lang, "You haven't told me anything to remember yet. Tell me in your own words — e.g. “I'm vegetarian”, "
   + "“no seafood” or “I love spicy food” — and I'll offer a one-tap “Remember this” button. You can also write notes in My tastes.",
   "Awak belum beritahu saya apa-apa untuk diingat. Cakap je — cth. “saya vegetarian”, “tak makan seafood” atau “suka pedas” — dan saya akan "
   + "tunjuk butang “Ingat ini”. Awak juga boleh tulis nota dalam My tastes.",
   "你还没告诉我要记住什么。直接说就行——比如“我吃素”、“不吃海鲜”或“我爱吃辣”——我会给你一个“记住”按钮。你也可以在 My tastes 里写笔记。"));
   none.suggestions = new String[]{"Something spicy under RM15", "Who's going out tonight?"};
   return none; }
  int c = notes.length;
  StringBuilder b = new StringBuilder(about).append(say(lang, "Here's what you've told me ("+c+" note"+(c==1 ? "" : "s")+"):",
   "Ini yang awak dah beritahu saya ("+c+" nota):", "你告诉过我的（"+c+" 条笔记）：")).append('\n');
  for(PreferenceManager.Note n:notes) {
   TasteTagger.Tag[] tags = n.tags();
   b.append("• “").append(n.text.replace('\n', ' ')).append("” — ")
    .append(tags.length>0 ? labels(tags, lang) : say(lang, "kept as a note", "disimpan sebagai nota", "作为笔记保存")).append('\n');
  }
  String sum = summaryLine(preferences.summary(ctx.userId()), lang);
  if(!sum.isEmpty()) b.append('\n').append(say(lang, "In short: ", "Ringkasnya: ", "简单来说：")).append(sum).append('\n');
  b.append(say(lang, "Edit or remove them in My tastes, or say e.g. “forget spicy”.",
   "Ubah atau buang dalam My tastes, atau cakap cth. “lupakan pedas”.", "可以在 My tastes 里修改或删除，或者说“忘记辣”。"));
  Draft d = Draft.text(b.toString());
  PreferenceManager.Summary sum2 = preferences.summary(ctx.userId());
  // polish: no "Used your notes" line here — the reply IS the notes; usedNotes only marks notes that shaped a recommendation
  String forgetWord = null;
  for(PreferenceManager.Item it:sum2.likes) { // likes only: "forget Japanese" / "forget spicy" re-tag to the same topic
   String v = it.value();
   String w = v.substring(v.lastIndexOf(':')+1);
   if(w.matches("[A-Za-z ]{2,20}")) { forgetWord = w; break; }
  }
  d.suggestions = forgetWord!=null ? new String[]{"Recommend something for me", "Forget "+forgetWord}
   : new String[]{"Recommend something for me", "Who's going out tonight?"};
  return d;
 }

 private Draft forget(TurnContext ctx, String what) {
  String lang = lang(ctx.text);
  if(what.isEmpty() || what.matches("(?i)(everything|all|all of it|semua|segala|全部|所有)\\b.*"))
   return Draft.text(say(lang, "From the chat I forget one topic at a time — e.g. “forget spicy” or “forget seafood”. To clear everything, press Remove on each note in My tastes.",
    "Dalam chat saya lupakan satu topik pada satu masa — cth. “lupakan pedas” atau “lupakan seafood”. Untuk buang semua, tekan Remove pada setiap nota dalam My tastes.",
    "在聊天里我一次只忘记一个话题——比如“忘记辣”或“忘记海鲜”。要全部清除，请在 My tastes 里逐条点 Remove。"));
  PreferenceManager.Note[] gone = preferences.forget(ctx.userId(), what);
  if(gone.length==0) {
   Draft d = list(ctx);
   d.fallback = say(lang, "I couldn't find a note about “"+what+"”, so nothing was removed.", "Saya tak jumpa nota pasal “"+what+"”, jadi tiada apa dibuang.",
    "我没找到关于“"+what+"”的笔记，所以什么都没删。")+"\n\n"+d.fallback;
   return d;
  }
  int g = gone.length;
  StringBuilder b = new StringBuilder(say(lang, "Done — I removed "+g+" note"+(g==1 ? "" : "s")+" about “"+what+"”:",
   "Siap — saya buang "+g+" nota pasal “"+what+"”:", "好了——我删除了 "+g+" 条关于“"+what+"”的笔记：")).append('\n');
  for(PreferenceManager.Note n:gone) b.append("• “").append(n.text.replace('\n', ' ')).append("”\n");
  // QA round 1: "forget spicy" removed "I love japanese, spicy" — offer to keep the part they didn't ask to forget
  String keep = leftover(gone, TasteTagger.tag(what));
  Draft d;
  if(keep!=null && !preferences.hasNote(ctx.userId(), keep)) {
   b.append(say(lang, "That note also said “"+keep+"” — tap Keep to remember just that part.",
    "Nota itu juga kata “"+keep+"” — tekan Simpan untuk ingat bahagian itu sahaja.", "那条笔记还写了“"+keep+"”——点“保留”只记住这部分。"));
   d = Draft.text(b.toString());
   d.action(new TurnResult.Action("save_pref", say(lang, "Keep: ", "Simpan: ", "保留：")+keep, keep));
   ctx.session.pendingPrefConfirm = keep;
  } else {
   b.append(say(lang, "You can write a new note any time in My tastes.", "Awak boleh tulis nota baru bila-bila masa dalam My tastes.", "你随时可以在 My tastes 写新笔记。"));
   d = Draft.text(b.toString());
  }
  return d;
 }

 /**
  * What the removed notes said apart from the forgotten topic, as a short note in plain words
  * ("I like Japanese food", "No seafood"), or null when nothing else was in them.
  */
 static String leftover(PreferenceManager.Note[] gone, TasteTagger.Tag[] forgotten) {
  StringBuilder likes = new StringBuilder(), rest = new StringBuilder();
  for(PreferenceManager.Note n:gone) for(TasteTagger.Tag t:n.tags()) {
   boolean dropped = false;
   for(TasteTagger.Tag f:forgotten) if(f.topic().equals(t.topic())) dropped = true;
   if(dropped) continue;
   String topic = TasteTagger.topicName(t.topic());
   if("like".equals(t.kind)) {
    String what = t.value.startsWith("cuisine:") || t.value.startsWith("flavour:") ? t.value.substring(8) : topic;
    if(likes.indexOf(what)<0) likes.append(likes.length()==0 ? "" : " and ").append(what);
   } else if("avoid".equals(t.kind)) {
    int k = t.label.indexOf("avoids ");
    String thing = k>=0 ? t.label.substring(k+7) : topic;
    if(rest.indexOf(thing)<0) rest.append(rest.length()==0 ? "" : ", ").append("no ").append(thing);
   }
  }
  if(likes.length()==0 && rest.length()==0) return null;
  String out = likes.length()>0 ? "I like "+likes+" food" : "";
  if(rest.length()>0) out += (out.isEmpty() ? capital(rest.toString()) : ", "+rest);
  return out;
 }
 private static String capital(String s) { return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0))+s.substring(1); }

 /** "likes 🌶 likes spicy; avoids …; up to RM15" — the summary in one line (empty when nothing is tagged). */
 static String summaryLine(PreferenceManager.Summary s) { return summaryLine(s, EN); }
 static String summaryLine(PreferenceManager.Summary s, String lang) {
  if(s==null) return "";
  StringBuilder b = new StringBuilder();
  group(b, s.likes, lang); group(b, s.avoids, lang); group(b, s.diet, lang);
  if(s.budget!=null) b.append(b.length()==0 ? "" : " · ").append(TasteTagger.label(s.budget.tag, lang));
  if(s.rating!=null) b.append(b.length()==0 ? "" : " · ").append(TasteTagger.label(s.rating.tag, lang));
  group(b, s.vibes, lang); group(b, s.favourites, lang);
  return b.toString();
 }

 /** At most `max` labels from the summary, then "+N more" (for a one-line reminder inside another reply). */
 static String shortSummary(PreferenceManager.Summary s, int max) { return shortSummary(s, max, EN); }
 static String shortSummary(PreferenceManager.Summary s, int max, String lang) {
  String all = summaryLine(s, lang);
  if(all.isEmpty()) return "";
  String[] parts = all.split(" · ");
  if(parts.length<=max) return all;
  StringBuilder b = new StringBuilder();
  for(int i=0;i<max;i++) b.append(i==0 ? "" : " · ").append(parts[i]);
  return b.append(" · +").append(parts.length-max).append(say(lang, " more", " lagi", " 项")).toString();
 }

 /** The notes as context for the AI composer — clearly the student's own words, never facts about a restaurant. */
 static String notesForAi(PreferenceManager.Summary s) {
  if(s==null || s.isEmpty()) return "";
  StringBuilder b = new StringBuilder("STUDENT'S OWN TASTE NOTES (the student's words — use only to explain, never invent facts about restaurants from them):\n");
  int n = 0;
  for(PreferenceManager.Note note:s.notes) {
   if(n++>=10) break;
   TasteTagger.Tag[] tags = note.tags();
   b.append("- “").append(note.text.replace('\n', ' ')).append("”").append(tags.length>0 ? " → "+PreferenceManager.labels(tags) : "").append('\n');
  }
  return b.toString();
 }

 private static void group(StringBuilder b, PreferenceManager.Item[] items, String lang) {
  for(PreferenceManager.Item it:items) b.append(b.length()==0 ? "" : " · ").append(TasteTagger.label(it.tag, lang));
 }

 private static String clean(String s) {
  if(s==null) return "";
  return s.trim().replaceAll("^[\\s:,\\-]+|[\\s.!。！]+$", "").replaceAll("[ \\t]+", " ");
 }
}
