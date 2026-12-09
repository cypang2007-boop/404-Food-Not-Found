package com.foodnotfound.service.assistant;

import com.foodnotfound.service.AIServiceException;
import com.foodnotfound.service.AIHelper;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The ONE AI call per turn (#65): the AI only re-words Java's verified data. Its text then passes a
 * grounding gate; anything suspicious is thrown away and the Java fallback is sent instead.
 * #9  reject: drivers / booking / "confirmed", RM amounts, seat or group counts and group IDs not in the data.
 *     Polish: the data no longer carries group IDs at all, so any "GR-n" in an AI reply is rejected; the
 *     must-keep fact is the top ride's destination (mustMention), not its ID.
 * #66 no regex surgery on the AI text — a bad reply is rejected whole, never patched.
 * #67 no general-knowledge asides ("SS2 is famous for…") — forbidden in the prompt and by the gate.
 * #59 the AI replies in the student's language (English / Bahasa Melayu / 中文); Java fallbacks stay English.
 */
public class ReplyComposer {
 private static final Logger log = LoggerFactory.getLogger(ReplyComposer.class);
 private final AIHelper ai;
 private String lastRejection; // for tests and the spec's explanation

 public ReplyComposer(AIHelper ai) { this.ai = ai; }

 /** {text, "ai"|"java"}. */
 public String[] compose(TurnContext ctx, Draft d) {
  boolean reword = false;
  if(d.data==null) {
   if(d.fallback==null || d.fallback.isBlank() || d.javaOnly) return new String[]{d.fallback, "java"};
   // the AI words every reply: a plain Java sentence (a question, a "no ride yet") is re-worded too, with that
   // sentence as its only facts; Java still decided what it says
   d.data = "THE REPLY TO RE-WORD:\n"+d.fallback;
   d.instruction = "Re-word THE REPLY TO RE-WORD as a warm, natural reply to the student's latest message, the way a helpful friend "
    + "would say it, and connect it to what the student just said. Keep every place, day, time, number and RM amount exactly, and keep "
    + "any button name in quotes exactly as written. Add no new facts, places, prices or advice.";
   d.maxWords = Math.max(30, Math.min(90, d.fallback.split("\\s+").length + 25));
   reword = true;
  }
  String language = language(ctx.text);
  if(d.javaWhenEnglish && language.equals("English")) return new String[]{d.fallback, "java"};
  if(ai==null) {
   d.aiDiagnostic = "AI composer is unavailable";
   return new String[]{d.fallback, "java"};
  }
  if(!ai.isEnabled()) {
   d.aiDiagnostic = "AI is not configured (missing ai.api.key)";
   return new String[]{d.fallback, "java"};
  }
  String raw;
  try { raw = ai.ask(system(language, d.maxWords), user(ctx, d)); }
  catch(AIServiceException e) { d.aiDiagnostic = safeDiagnostic(e); lastRejection = "ai-error: "+d.aiDiagnostic; log.info("AI compose failed, Java reply used: {}", d.aiDiagnostic); return new String[]{d.fallback, "java"}; }
  String reply = AIHelper.stripCodeFence(raw).trim();
  String why = gate(reply, d.data, d.mustMention, d.noPick);
  if(why==null) why = wrongLanguage(reply, language);
  if(why==null && reword) why = keptEverything(d.fallback, reply);
  if(why!=null) { d.aiDiagnostic = "AI reply rejected by grounding or language checks"; lastRejection = why; log.info("AI reply rejected by the grounding gate ({}), Java reply used", why); return new String[]{d.fallback, "java"}; }
  lastRejection = null;
  return new String[]{reply, "ai"};
 }

 public String lastRejection() { return lastRejection; }

 private static final Pattern NUMBER = Pattern.compile("\\d+(?:[.:]\\d+)?");
 private static final Pattern QUOTED = Pattern.compile("[“\"]([^”\"]{2,60})[”\"]");

 /**
  * A re-worded reply must keep every number of the Java reply (times, counts, RM) and every quoted button name;
  * null when it did, else the reason. Precondition: both non-null.
  */
 static String keptEverything(String java, String reply) {
  Matcher m = NUMBER.matcher(java);
  while(m.find()) if(!reply.contains(m.group())) return "re-word dropped "+m.group();
  m = QUOTED.matcher(java);
  while(m.find()) if(!reply.contains(m.group(1))) return "re-word dropped the button name "+m.group(1);
  return null;
 }

 private static final Pattern HTTP_STATUS = Pattern.compile("\\bHTTP\\s+(\\d{3})\\b", Pattern.CASE_INSENSITIVE);

 private static String safeDiagnostic(AIServiceException error) {
  String message = error.getMessage();
  if(message==null) return "AI request failed";
  Matcher status = HTTP_STATUS.matcher(message);
  if(status.find()) return "AI provider returned HTTP "+status.group(1);
  if(message.contains("not configured")) return "AI is not configured (missing ai.api.key)";
  if(message.contains("timed out") || message.contains("did not answer")) return "AI provider timed out";
  if(message.contains("rejected the request")) return "AI provider rejected the request";
  if(message.contains("isn't JSON")) return "AI provider returned a non-JSON response";
  if(message.contains("no message content")) return "AI provider returned an empty response";
  if(message.contains("request failed")) return "AI request failed at network/protocol layer";
  return "AI request failed";
 }

 private static final Pattern FORBIDDEN = Pattern.compile(
  "\\b(drivers?|chauffeur|book|booked|booking|bookings|reserve|reserved|reservation|confirmed|guaranteed?|i(?:'ve| have) (?:joined|added|signed)|"
  + "you(?:'re| are) (?:booked|confirmed|all set)|pemandu|tempah|ditempah|tempahan|disahkan|known for|famous for|popular for|terkenal|"
  // browser test: the AI said "noted that you're vegetarian" before the student pressed Remember this — memory is only saved by the button
  + "noted that|i(?:'ve| have)? ?(?:noted|saved|remembered|stored|recorded)|i(?:'ll| will) remember|saved (?:that|it|this)|dah simpan|sudah disimpan|"
  // final browser test: "Nota tu dah direkod" (BM "recorded") next to "not saved yet"
  + "direkod|dah rekod|sudah direkod|dicatat|dah catat|已记住|已记下|记下了)\\b"
  + "|司机|预订|已订|订好|已确认|帮你订|已加入|有名|著名", Pattern.CASE_INSENSITIVE);
 private static final Pattern URL = Pattern.compile("https?://[^\\s)\\]]+");
 // "nothing is booked", "not confirmed yet", "I can't book" are honest — only the claims are rejected (drivers stay banned)
 private static final Pattern HONEST_NEGATION = Pattern.compile(
  "(?i)\\b(?:not|never|no|nothing(?: is|'s)?|isn't|aren't|won't|can't|cannot|don't|doesn't|without|until)\\s+(?:\\w+\\s+){0,2}?(?:book|booked|booking|bookings|reserve|reserved|reservation|confirmed|guaranteed?)\\b"
  + "|(?:不会|没有|不能|并未|未)(?:帮你)?(?:预订|确认)");
 private static final Pattern RM = Pattern.compile("(?i)rm\\s?(\\d+(?:\\.\\d+)?)(?:\\s*(?:-|–|~|to)\\s*(?:rm\\s?)?(\\d+(?:\\.\\d+)?))?");
 private static final String NUM = "(\\d+|one|two|three|four|five|six|seven|eight)";
 private static final Pattern COUNT = Pattern.compile("(?i)\\b"+NUM+"\\s+(?:open\\s+|more\\s+|available\\s+|empty\\s+|free\\s+|other\\s+|matching\\s+)?"
  + "(?:seats?|spots?|groups?|places?|members?|people|kumpulan|tempat duduk)\\b");
 private static final Pattern COUNT_ZH = Pattern.compile("(\\d+)\\s*个?\\s*(?:座位|空位|位子|组|个群|小组|人)");
 private static final Pattern GROUP_ID = Pattern.compile("(?i)\\bGR-\\d+\\b");
 private static final Pattern PICK = Pattern.compile("(?i)\\b(my pick|pick|recommend\\w*|best (?:match|option|fit)|top match|perfect match|cadang\\w*)\\b|推荐|最佳");
 private static final Pattern ESTIMATE_WORD = Pattern.compile("(?i)estimat|anggar|估|约|大概|预计|approx|around|about|roughly|typical");

 /** Null when the AI text may be shown, else the reason it was rejected. */
 public static String gate(String reply, String data, String mustMention, boolean noPick) {
  if(reply==null || reply.isBlank()) return "empty";
  if(reply.length()>1500) return "too long";
  if(reply.trim().startsWith("{")) return "json instead of text";
  Matcher u = URL.matcher(reply);
  while(u.find()) { // only a link that is in the verified data (e.g. the Maps link) may be repeated
   String link = u.group().replaceAll("[.,;:!?]+$", "");
   if(data==null || !data.contains(link)) return "link not in data";
  }
  Matcher f = FORBIDDEN.matcher(HONEST_NEGATION.matcher(reply).replaceAll(" "));
  if(f.find()) return "forbidden wording: "+f.group();
  String dataRm = " "+rmNumbers(data)+" ";
  Matcher m = RM.matcher(reply);
  boolean anyRm = false;
  while(m.find()) {
   anyRm = true;
   for(int g=1;g<=2;g++) if(m.group(g)!=null && !dataRm.contains(" "+norm(m.group(g))+" ")) return "RM amount not in data: RM"+m.group(g);
  }
  if(anyRm && data.contains("ESTIMATE") && !ESTIMATE_WORD.matcher(reply).find()) return "fare not labelled as an estimate";
  m = COUNT.matcher(reply);
  while(m.find()) if(!hasNumber(data, digits(m.group(1)))) return "count not in data: "+m.group();
  m = COUNT_ZH.matcher(reply);
  while(m.find()) if(!hasNumber(data, m.group(1))) return "count not in data: "+m.group();
  m = GROUP_ID.matcher(reply);
  while(m.find()) if(!data.toUpperCase(Locale.ROOT).contains(m.group().toUpperCase(Locale.ROOT))) return "unknown group "+m.group();
  if(mustMention!=null && !reply.toUpperCase(Locale.ROOT).contains(mustMention.toUpperCase(Locale.ROOT))) return "dropped "+mustMention;
  if(noPick && PICK.matcher(reply).find()) return "called an other-time group a pick";
  return null;
 }

 /**
  * Final browser check: a BM question got a Chinese reply because the AI followed earlier Chinese turns in the
  * history. The reply must be in the language of the CURRENT message — checked by script, not trusted to the prompt.
  */
 static String wrongLanguage(String reply, String language) {
  int han = 0, letters = 0;
  for(int i=0;i<reply.length();i++) {
   char c = reply.charAt(i);
   if(Character.UnicodeScript.of(c)==Character.UnicodeScript.HAN) han++;
   else if(Character.isLetter(c)) letters++;
  }
  boolean chinese = language.startsWith("Simplified Chinese");
  if(!chinese && han>0) return "wrong language: Chinese characters in a "+language+" reply";
  if(chinese && han < Math.max(4, letters/4)) return "wrong language: expected Chinese";
  return null;
 }

 /** #59 the student's language, for the AI instruction only. */
 static String language(String text) {
  if(text==null) return "English";
  for(int i=0;i<text.length();i++) if(Character.UnicodeScript.of(text.charAt(i))==Character.UnicodeScript.HAN) return "Simplified Chinese";
  String t = " "+text.toLowerCase(Locale.ROOT).replaceAll("[^a-z]+", " ")+" ";
  String[] malay = {"makan","nak","dekat","kat","esok","malam","ni","tumpang","pergi","murah","lepak","boleh","tak","nanti","jom","lapar",
   "pedas","kongsi","sekali","naik","petang","pagi","mana","berapa","saya","aku","kita","dengan","ada","tak","lah","sedap","balik",
   // final polish: the words of the BM suggestion chips, so a tapped chip keeps the conversation in BM
   "awak","apa","pasal","yang","masuk","pertama","kedua","tukar","rancang","perjalanan","cadangkan","untuk","bawah","makanan","kawasan",
   "berdekatan","cuba","minit","lewat","tunjuk","peta","bandingkan","sendiri","mulakan","jumaat","ini","jepun","melayu","lebih","tempat","siapa","keluar"};
  int hits = 0;
  for(String w:malay) if(t.contains(" "+w+" ")) hits++;
  return hits>=2 ? "Bahasa Melayu (casual Malaysian style is fine)" : "English";
 }

 private static String system(String language, int words) {
  return "You write replies for the 404 Food Not Found assistant, which helps University of Malaya students find carpool "
   + "ride-buddy groups, plan outings and find food. Hard rules:\n"
   + "1. Use ONLY the facts in VERIFIED DATA. Do not add places, prices, distances, travel times, opinions about areas or any general knowledge.\n"
   + "2. Never mention drivers, booking, reserving, guarantees or anything being confirmed. The app does not book rides or provide drivers.\n"
   + "3. Copy place names, dates, times and RM amounts exactly as written. Describe rides by place and time (\"the first one\"), never by an internal ID. Any fare is an estimate and must be called one.\n"
   + "4. Groups under OTHER TIMES are outside the student's time window: never call them a match, a pick or a recommendation.\n"
   + "5. Do not ask more than one question. No links, no markdown tables.\n"
   + "6. Reply in "+language+", in plain text, at most "+words+" words.\n"
   + "7. STUDENT'S OWN TASTE NOTES are the student's words, not facts: use them only to explain why something fits. Never say a place is "
   + "halal, spicy, vegetarian or free of an ingredient unless VERIFIED DATA says so.\n"
   + "8. Do not add your own line about how to join, booking or saving — the app adds those lines itself, in the student's language.";
 }

 private static String user(TurnContext ctx, Draft d) {
  StringBuilder b = new StringBuilder("Recent conversation:\n");
  String[][] turns = ctx.session.turns();
  for(int i=Math.max(0, turns.length-6);i<turns.length-1;i++) b.append(turns[i][0]).append(": ").append(turns[i][1]).append('\n');
  b.append("\nStudent's message: ").append(ctx.text).append("\n\nVERIFIED DATA:\n").append(d.data)
   .append("\n\nTASK: ").append(d.instruction)
   // the history may be in another language — the latest message decides (final browser check)
   .append("\n\nLANGUAGE: reply only in ").append(language(ctx.text))
   .append(", the language of the student's latest message, even if earlier messages used another language.");
  return b.toString();
 }

 // ---------- gate helpers ----------
 private static String rmNumbers(String data) {
  StringBuilder b = new StringBuilder();
  Matcher m = RM.matcher(data==null ? "" : data);
  while(m.find()) for(int g=1;g<=2;g++) if(m.group(g)!=null) b.append(' ').append(norm(m.group(g)));
  return b.toString();
 }
 private static String norm(String n) { return n.contains(".") ? n.replaceAll("0+$", "").replaceAll("\\.$", "") : n; }
 private static boolean hasNumber(String data, String n) {
  return data!=null && Pattern.compile("(?<![\\d.])"+Pattern.quote(n)+"(?![\\d])").matcher(data).find();
 }
 private static String digits(String word) {
  String[] w = {"zero","one","two","three","four","five","six","seven","eight"};
  for(int i=0;i<w.length;i++) if(w[i].equalsIgnoreCase(word)) return String.valueOf(i);
  return word;
 }
}
