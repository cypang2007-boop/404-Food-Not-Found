package com.foodnotfound.service.assistant;

import com.foodnotfound.service.CarpoolManager;
import com.foodnotfound.util.AreaDirectory;
import com.foodnotfound.util.CuisineDirectory;

import java.time.LocalDateTime;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Rule-based slot extraction for one message (EN / BM / 中文). No AI call (#65): rules are fast and
 * predictable, and every value is checked with the same Java rules as the carpool form.
 * Each number in a comment is the picky-user problem it fixes.
 */
public final class SlotExtractor {
 private SlotExtractor() {}
 /** #58 "murah"/"cheap" without a number → this budget, always stated as an assumption. */
 public static final int CHEAP_BUDGET = 15;

 public static final class Extraction {
  public String destination; public boolean destinationFree; // free = not in the area list (said so)
  public String pickup, returnTo;
  public Integer groupSize, flexBefore, flexAfter, maxBudget;
  public String cuisine, dietary; public boolean spicy;
  public WhenParser.When when;
  public boolean correction;
  final String[] notes = new String[8]; int noteCount = 0;
  void note(String n) { if(n!=null && noteCount<notes.length) notes[noteCount++] = n; }
  public String[] notes() { String[] o = new String[noteCount]; for(int i=0;i<noteCount;i++) o[i]=notes[i]; return o; }
  /** True when the message carried any trip/food detail at all (used for follow-ups). */
  public boolean hasAnything() {
   return destination!=null || pickup!=null || returnTo!=null || groupSize!=null || flexBefore!=null || flexAfter!=null
    || maxBudget!=null || cuisine!=null || dietary!=null || spicy || when.date!=null || when.hasTime() || when.returnBy!=null || when.tooFar;
  }
 }

 // #52 corrections: "make it X", "change to X", "actually X", "X instead", "not SS2, X"
 private static final Pattern NOT_X_Y = Pattern.compile("\\b(?:not|bukan)\\s+([^,;]+?)\\s*[,;]\\s*(?:but\\s+|tapi\\s+)?(.+)");
 private static final Pattern INSTEAD_OF = Pattern.compile("(.+?)\\s+instead of\\s+.+");
 private static final Pattern MAKE_IT = Pattern.compile(
  "\\b(?:make it|change (?:it |that |destination |the destination )?to|switch to|actually|instead|tukar (?:ke|kepada)|sebenarnya)\\s+(.+)");
 private static final Pattern ZH_CHANGE = Pattern.compile("(?:改成|换成|改到|改去)(.+)");
 private static final Pattern FROM_TO = Pattern.compile("\\b(?:from|dari)\\s+(.+?)\\s+(?:to|ke)\\s+(.+)");
 private static final Pattern FROM_SEG = Pattern.compile("\\b(?:from|dari)\\s+\\S+(?:\\s+\\S+)?(?=\\s+(?:to|ke)\\b)");
 private static final Pattern BACK_TO = Pattern.compile("\\b(?:back|balik|pulang|return)\\s+(?:to|ke)\\s+(.+)");
 private static final Pattern TO_PLACE = Pattern.compile("\\b(?:to|ke|towards|near|nearby|dekat|kat|around|pergi|go to)\\s+(.+)");
 // #8 pickup only from a known UM pickup point or an explicit "from X" / "pickup at X"
 private static final Pattern PICKUP_PHRASE = Pattern.compile(
  "\\b(?:from|pickup at|pick up at|pick me up at|pickup from|pick-up at|pickup point|ambil (?:di|kat|dekat)|jemput (?:di|kat)|dari)\\s+(.+)");
 // group size
 private static final String NUM = "(\\d{1,2}|a|one|two|three|four|five|six|seven|eight)";
 private static final Pattern SIZE = Pattern.compile("\\b"+NUM+"\\s*(?:of us|people|persons|person|pax|orang)\\b");
 private static final Pattern FRIENDS = Pattern.compile("\\b(?:with|plus|and|dengan|bawa|me and|me \\+)\\s+"+NUM
  +"\\s+(?:friends?|others?|kawan(?:-kawan)?|housemates?|roommates?|classmates?|members?|people)\\b");
 private static final Pattern GROUP_OF = Pattern.compile("\\b(?:group of|party of)\\s+"+NUM+"\\b");
 private static final Pattern SIZE_ZH = Pattern.compile("(\\d|[一二两三四五六七八])\\s*个?人");
 private static final Pattern SIZE_MALAY = Pattern.compile("\\bber(dua|tiga|empat|lima|enam)\\b");
 // flexibility
 private static final Pattern FLEX_DIR = Pattern.compile("(\\d{1,3})\\s*(?:minutes?|minit|mins?|min|分钟)\\s*(later|after|lewat|lambat|earlier|early|before|awal|either way|晚|早)");
 private static final Pattern FLEX_BOTH = Pattern.compile("(?:flexible|flex|give or take|plus minus|±|\\+/-|\\+-)\\s*(?:by\\s*|of\\s*|up to\\s*)?(\\d{1,3})\\s*(?:minutes?|mins?|min)?");
 // #57 budget only with RM / budget / under-words / "N ringgit" — never from a digit inside a word like KK8
 private static final Pattern B_RM = Pattern.compile("(?<![a-z0-9])rm\\s?(\\d{1,4})(?:\\.\\d{1,2})?(?:\\s*(?:-|–|to|hingga|sampai)\\s*(?:rm)?\\s?(\\d{1,4}))?(?![\\d])");
 private static final Pattern B_WORD = Pattern.compile("(?<![a-z0-9])(?:budget|bajet)\\s*(?:of|is|around|about|:)?\\s*(?:rm)?\\s?(\\d{1,4})(?![\\d])");
 private static final Pattern B_UNDER = Pattern.compile("(?<![a-z0-9])(?:under|below|max|maximum|bawah|within|less than|not more than|tak lebih|cheaper than)\\s*(?:rm)?\\s?(\\d{1,4})"
  +"(?![\\d.:])(?!\\s*(?:min|minutes?|mins|hours?|hrs?|km|people|pax|persons?|seats?|days?|weeks?|stars?|am|pm|of us|orang))");
 private static final Pattern B_UNIT = Pattern.compile("(?<![a-z0-9.])(\\d{1,4})\\s*(?:ringgit|bucks|块|元|令吉)");
 private static final Pattern B_ZH = Pattern.compile("(\\d{1,4})\\s*(?:以下|以内)");

 private static final String STOP = " at by on in for with and or around before after from to ke tomorrow today tonight tonite esok besok malam ni ini "
  + "petang pagi next this monday tuesday wednesday thursday friday saturday sunday fri tues thurs isnin selasa rabu khamis jumaat sabtu ahad "
  + "pm am please pls plz now la lah leh lor ah can could need want then so but back later earlier if dekat kat near time jam pukul because "
  + "we i me us together sekali how what when where is are area je ya yeah ok okay instead actually also too maybe weekend week day "
  + "need la, leave depart reach arrive ";
 private static final String BAD_FIRST = STOP + "be go going get eat makan have find see meet join ride riding share carpool carpooling come coming "
  + "leave plan pergi the a an my your our there here it that this somewhere anywhere someplace dinner lunch supper breakfast them you him her "
  + "home sleep class work buy try grab take drive travel minum lepak jalan cari tengok heading headed anyone someone everyone people "
  + "something food eat cheap murah spicy pedas nice good best place places restaurant restaurants makan-makan area areas kawasan option options ";

 public static Extraction extract(String text, LocalDateTime now, Slots known, String pendingSlot) {
  Extraction x = new Extraction();
  // #59 "去SS2" → "去 SS2": Chinese has no spaces, so split Han characters from Latin letters/digits
  String raw = text==null ? "" : text.trim().replaceAll("(?<=\\p{IsHan})(?=[A-Za-z0-9])|(?<=[A-Za-z0-9])(?=\\p{IsHan})", " ");
  String lower = " "+raw.toLowerCase(Locale.ROOT).replaceAll("[!?。！？…]", " ").replaceAll("\\s+", " ")+" ";
  x.when = WhenParser.parse(raw, now, known!=null ? known.get("time") : null, "time".equals(pendingSlot));
  x.correction = WhenParser.has(lower, "actually|make it|change it to|change to|switch to|instead|tukar|sebenarnya|no wait")
   || raw.contains("改成") || raw.contains("换成");
  // return place first ("back to KK8"), then strip it so it never becomes the outbound destination
  Matcher back = BACK_TO.matcher(lower);
  String outbound = lower;
  if(back.find()) {
   String seg = back.group(1);
   String place = AreaDirectory.findInText(seg);
   if(place==null) place = AreaDirectory.findPickupInText(seg);
   if(place==null) place = freePlace(seg);
   x.returnTo = place;
   outbound = lower.substring(0, back.start())+" ";
  }
  destination(x, outbound, raw);
  if(x.destination==null && "destination".equals(pendingSlot) && raw.split("\\s+").length<=4) { // bare answer to "where to?"
   String f = freePlace(lower);
   if(f!=null && !looksLikeNumberAnswer(lower)) { x.destination = f; x.destinationFree = true; }
  }
  x.pickup = pickup(outbound, x.destination);
  groupSize(x, lower, raw);
  flex(x, lower);
  budget(x, lower, raw, pendingSlot, known==null ? null : known.getInt("maxBudget"));
  x.cuisine = CuisineDirectory.findCuisineInText(raw);
  if(x.cuisine!=null && avoids(raw, x.cuisine)) x.cuisine = null; // QA round 1: "tak makan seafood" ≠ search Seafood
  x.dietary = CuisineDirectory.findDietaryInText(raw);
  x.spicy = CuisineDirectory.mentionsSpicy(raw);
  if(x.destination!=null && x.cuisine!=null && x.destinationFree
     && CuisineDirectory.findCuisineInText(x.destination)!=null) { x.destination = null; x.destinationFree = false; } // "change to korean"
  if(x.destinationFree) x.note("\""+x.destination+"\" isn't in my area list, so I'll search for it exactly as typed");
  return x;
 }

 // ---------- #54 destination: AreaDirectory first, then a short multi-word capture ----------
 private static void destination(Extraction x, String lower, String raw) {
  Matcher m;
  if((m = NOT_X_Y.matcher(lower)).find() && setDest(x, m.group(2))) return;
  if((m = INSTEAD_OF.matcher(lower)).find() && setDest(x, lastWords(m.group(1), 3))) return;
  if((m = MAKE_IT.matcher(lower)).find() && setDest(x, m.group(1))) return;
  if((m = ZH_CHANGE.matcher(raw)).find()) { String a = AreaDirectory.findInText(m.group(1)); if(a!=null) { x.destination = a; return; } }
  if((m = FROM_TO.matcher(lower)).find()) { String a = AreaDirectory.findInText(m.group(2)); if(a!=null) { x.destination = a; return; } }
  String withoutFrom = FROM_SEG.matcher(lower).replaceAll(" ");
  String a = AreaDirectory.findInText(withoutFrom);
  if(a!=null) { x.destination = a; return; }
  m = TO_PLACE.matcher(lower);
  int from = 0;
  while(m.find(from)) {
   String f = freePlace(m.group(1));
   if(f!=null) { x.destination = f; x.destinationFree = true; return; }
   from = m.start()+1;
   if(from>=lower.length()) break;
  }
 }

 /** Known area in the segment, else a free place name; false when the segment names no place. */
 private static boolean setDest(Extraction x, String seg) {
  String a = AreaDirectory.findInText(seg);
  if(a!=null) { x.destination = a; return true; }
  String f = freePlace(seg);
  if(f!=null) { x.destination = f; x.destinationFree = true; return true; }
  return false;
 }

 /** Up to 3 words that look like a place name, stopping at time/day/filler words; null when none. */
 static String freePlace(String seg) {
  if(seg==null) return null;
  String[] words = seg.trim().replaceAll("[^\\p{L}\\p{N}'&.\\- ]", " ").trim().split("\\s+");
  StringBuilder b = new StringBuilder();
  int n = 0;
  for(String w0:words) {
   String w = w0.replaceAll("^[.'\\-]+|[.'\\-]+$", "");
   if(w.isEmpty()) break;
   boolean stop = STOP.contains(" "+w+" ") || w.matches("\\d+(am|pm)?") || w.matches("\\d{1,2}[:.]\\d{2}");
   if(n==0 && (stop || BAD_FIRST.contains(" "+w+" ") || w.matches(".*\\d.*") && !w.matches("[a-z]+\\d{1,3}")
     || w.endsWith("ing") || CuisineDirectory.findCuisineInText(w)!=null)) return null;
   if(stop) break;
   if(n>0) b.append(' ');
   b.append(w); n++;
   if(n==3) break;
  }
  String s = b.toString().trim();
  if(s.length()<2 || s.length()>40 || !AreaDirectory.isSafeText(s) || !s.matches(".*\\p{L}.*")) return null;
  return AreaDirectory.canonicalName(s);
 }

 // ---------- #8 pickup ----------
 private static String pickup(String lower, String destination) {
  String p = AreaDirectory.findPickupInText(lower);
  if(p!=null && !precededByTo(lower, p)) return clean(p);
  Matcher m = PICKUP_PHRASE.matcher(lower);
  while(m.find()) {
   String seg = m.group(1);
   String cand = AreaDirectory.findPickupInText(firstWords(seg, 3));
   if(cand==null) {
    String area = AreaDirectory.findInText(firstWords(seg, 3));
    cand = area!=null && seg.trim().startsWith(firstToken(area)) ? area : freePlace(seg);
   }
   if(cand!=null && seg.trim().matches("(?:rm\\s?)?\\d.*")) cand = null; // "from 7pm", "from rm10 to rm20"
   if(cand!=null && destination!=null && AreaDirectory.sameArea(cand, destination)) cand = null;
   if(cand!=null) return clean(cand);
  }
  return null;
 }

 private static boolean precededByTo(String lower, String pickup) {
  String low = pickup.toLowerCase(Locale.ROOT);
  String pat = low.matches("kk\\d+") ? "kk\\s?-?"+low.substring(2) : Pattern.quote(low);
  return Pattern.compile("\\b(?:to|ke|towards)\\s+"+pat+"\\b").matcher(lower).find();
 }

 private static String clean(String pickup) {
  try { return CarpoolManager.cleanPickup(pickup); } catch(IllegalArgumentException e) { return null; }
 }

 // ---------- group size / flex / budget ----------
 private static void groupSize(Extraction x, String lower, String raw) {
  Integer n = null; String note = null;
  Matcher m;
  if((m = FRIENDS.matcher(lower)).find()) {
   int f = number(m.group(1)); n = f+1;
   note = f+(f==1?" friend":" friends")+" + you = "+n+" in total";
  } else if((m = SIZE.matcher(lower)).find()) n = number(m.group(1));
  else if((m = GROUP_OF.matcher(lower)).find()) n = number(m.group(1));
  else if((m = SIZE_MALAY.matcher(lower)).find()) n = number(m.group(1));
  else if((m = SIZE_ZH.matcher(raw)).find()) n = WhenParser.zhNumber(m.group(1));
  if(n==null) return;
  if(n<2 || n>8) { x.note("a group is 2–8 people including you, so I didn't use "+n); return; }
  x.groupSize = n; x.note(note);
 }

 private static void flex(Extraction x, String lower) {
  Matcher m = FLEX_DIR.matcher(lower);
  while(m.find()) {
   int v = Integer.parseInt(m.group(1));
   if(v>120) { x.note("flexibility is limited to 120 minutes"); continue; }
   String dir = m.group(2);
   if(dir.matches("later|after|lewat|lambat|晚")) x.flexAfter = v;
   else if(dir.equals("either way")) { x.flexAfter = v; x.flexBefore = v; }
   else x.flexBefore = v;
  }
  m = FLEX_BOTH.matcher(lower);
  if(x.flexAfter==null && x.flexBefore==null && m.find()) {
   int v = Integer.parseInt(m.group(1));
   if(v<=120) { x.flexAfter = v; x.flexBefore = v; }
  }
 }

 private static void budget(Extraction x, String lower, String raw, String pendingSlot, Integer current) {
  Integer v = null;
  Matcher m;
  if((m = B_RM.matcher(lower)).find()) v = Integer.parseInt(m.group(2)!=null ? m.group(2) : m.group(1));
  else if((m = B_WORD.matcher(lower)).find()) v = Integer.parseInt(m.group(1));
  else if((m = B_UNDER.matcher(lower)).find()) v = Integer.parseInt(m.group(1));
  else if((m = B_UNIT.matcher(lower)).find()) v = Integer.parseInt(m.group(1));
  else if((m = B_ZH.matcher(raw)).find()) v = Integer.parseInt(m.group(1));
  else if(("maxBudget".equals(pendingSlot) || "cuisine".equals(pendingSlot)) && lower.trim().matches("\\d{1,3}")) v = Integer.parseInt(lower.trim());
  if(v!=null) {
   if(v<1 || v>500) { x.note("budget must be RM1–500, so I didn't use RM"+v); return; }
   x.maxBudget = v; return;
  }
  String cheapWord = null; // #58
  m = Pattern.compile("(?<![\\p{L}])(cheap|cheaper|murah|affordable|budget-friendly|jimat|inexpensive|not expensive|tak mahal)(?![\\p{L}])").matcher(lower);
  if(m.find()) cheapWord = m.group(1);
  else if(raw.contains("便宜")) cheapWord = "便宜";
  else if(raw.contains("平价")) cheapWord = "平价";
  // v3 "Cheaper options" chip: with a budget already in this chat, "cheaper" means RM5 less (at least RM5)
  if(cheapWord!=null && current!=null && (cheapWord.equals("cheaper") || raw.contains("更便宜") || lower.contains("lebih murah") || lower.contains("murah sikit"))) {
   x.maxBudget = Math.max(5, current-5);
   x.note("changed budget: under RM"+current+" → under RM"+x.maxBudget);
   return;
  }
  if(cheapWord!=null) {
   x.maxBudget = CHEAP_BUDGET;
   x.note("“"+cheapWord+"” → I'm aiming for under RM"+CHEAP_BUDGET+" per person (tell me a number to change it)");
  }
 }

 // ---------- helpers ----------
 private static int number(String s) {
  String[] words = {"zero","one","two","three","four","five","six","seven","eight"};
  String[] malay = {"","satu","dua","tiga","empat","lima","enam","tujuh","lapan"};
  if(s.equals("a")) return 1;
  for(int i=0;i<words.length;i++) if(words[i].equals(s) || malay[i].equals(s)) return i;
  return Integer.parseInt(s);
 }
 private static boolean looksLikeNumberAnswer(String lower) { return lower.trim().matches("[\\d\\s:.apm]+"); }
 private static String firstWords(String s, int n) {
  String[] w = s.trim().split("\\s+");
  StringBuilder b = new StringBuilder();
  for(int i=0;i<Math.min(n, w.length);i++) b.append(i==0?"":" ").append(w[i]);
  return b.toString();
 }
 private static String lastWords(String s, int n) {
  String[] w = s.trim().split("\\s+");
  StringBuilder b = new StringBuilder();
  for(int i=Math.max(0, w.length-n);i<w.length;i++) b.append(b.length()==0?"":" ").append(w[i]);
  return b.toString();
 }
 private static String firstToken(String area) { return area.toLowerCase(Locale.ROOT).split(" ")[0]; }
 /** True when the sentence says to AVOID this cuisine (TasteTagger reads negation per clause). */
 static boolean avoids(String raw, String cuisine) {
  String topic = "cuisine:"+cuisine;
  for(com.foodnotfound.util.TasteTagger.Tag tag:com.foodnotfound.util.TasteTagger.tag(raw))
   if("avoid".equals(tag.kind) && topic.equalsIgnoreCase(tag.topic())) return true;
  return false;
 }
}
