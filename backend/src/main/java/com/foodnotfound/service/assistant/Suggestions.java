package com.foodnotfound.service.assistant;

import java.time.LocalTime;

/**
 * v3 suggestion chips (M4_PRODUCT_DIRECTION decision 4): 2–4 short follow-ups the UI shows under the reply;
 * tapping one sends that exact text. Java picks them from the state of THIS turn (never the AI), so they always
 * make sense: "Join the first one" only when something joinable was listed and the student is signed in,
 * "Show 8pm instead" uses the real trip time, and every chip routes to a sensible intent
 * (AssistantOrchestratorTest.everySuggestionRoutesSomewhereSensible sends each one back).
 * A specialist that knows better sets Draft.suggestions itself; this class is the default by state.
 */
final class Suggestions {
 private Suggestions() {}

 static final String[] GREETING = {"Who's going out tonight?", "Something spicy under RM15", "Plan Friday 7pm dinner at Mid Valley"};

 static String[] build(TurnContext ctx, String intent, Draft d) {
  if(d.suggestions!=null && d.suggestions.length>0) return d.suggestions;
  String pending = ctx.session.pendingSlot;
  if("destination".equals(pending)) return new String[]{"SS2", "Mid Valley", "Bangsar"};
  if("time".equals(pending)) return ctx.tooFar!=null ? new String[]{"Tomorrow 7pm", "This Friday 7pm"} : new String[]{"7pm", "8pm", "Tomorrow 7pm"};
  if("cuisine".equals(pending)) return new String[]{"Japanese", "Malay", "Under RM15"};
  boolean in = ctx.signedIn();
  switch(intent) {
   case IntentRouter.CARPOOL: case IntentRouter.RETURN_TRIP: {
    if(d.listed==null) break;
    boolean matches = d.mustMention!=null; // set only when findExplainedMatches found groups in the window
    if(d.listed.length>0) {
     String later = laterChip(ctx);
     return pick(in ? "Join the first one" : null, matches ? later : "Nearby areas?", "Start my own ride");
    }
    return pick(ctx.slots().get("time")!=null ? "Try 30 min later" : null, "Nearby areas?", "Start my own ride");
   }
   case IntentRouter.PLAN:
    if(d.listed==null) break;
    if(d.listed.length>0) return pick(in ? "Join the first one" : null, "Compare Grab vs LRT", "Start my own ride");
    return pick("Try 30 min later", "Compare Grab vs LRT", "Start my own ride");
   case IntentRouter.JOIN: return new String[]{"Who's going out tonight?", "Start my own ride"};
   case IntentRouter.COMPARE: return new String[]{"Plan my trip", "Show me the map"};
   case IntentRouter.MAPS: return new String[]{"Plan my trip", "Compare Grab vs LRT"};
   case IntentRouter.FOOD: return new String[]{"Cheaper options", "Something spicy under RM15"};
   case IntentRouter.PREFS: return new String[]{"What do you remember about me?", "Recommend something for me"};
   default: break;
  }
  return GREETING.clone();
 }

 /** "Show 8pm instead" — an hour after the trip time (an hour before when that would pass midnight). */
 static String laterChip(TurnContext ctx) {
  String time = ctx.slots().get("time");
  if(time==null) return "Nearby areas?";
  LocalTime t = LocalTime.parse(time);
  LocalTime other = t.getHour()>=23 ? t.minusHours(1) : t.plusHours(1);
  return "Show "+shortClock(other)+" instead";
 }

 /** 20:00 → "8pm", 20:30 → "8:30pm" (the form WhenParser reads back). */
 static String shortClock(LocalTime t) {
  int h = t.getHour()%12==0 ? 12 : t.getHour()%12;
  return h+(t.getMinute()==0 ? "" : ":"+(t.getMinute()<10 ? "0" : "")+t.getMinute())+(t.getHour()<12 ? "am" : "pm");
 }

 // ================= final polish: chips in the conversation's language =================
 // {English chip, Bahasa Melayu, 中文}. Every BM / 中文 chip is sent back as typed text, so each one is worded so that
 // IntentRouter / SlotExtractor read it exactly like the English chip (AssistantPolishTest sends every one back).
 static final String[][] FIXED = {
  {"Who's going out tonight?", "Siapa nak keluar malam ni?", "今晚有谁去？"},
  {"Any rides tomorrow?", "Esok ada siapa nak pergi?", "明天有谁去？"},
  {"Join the first one", "Masuk yang pertama", "加入第一个"},
  {"Start my own ride", "Mulakan perjalanan sendiri", "我自己发起"},
  {"Nearby areas?", "Kawasan berdekatan?", "附近地区？"},
  {"Try 30 min later", "Cuba 30 minit lewat", "晚 30 分钟"},
  {"Compare Grab vs LRT", "Bandingkan Grab dan LRT", "比较 Grab 和 LRT"},
  {"Plan my trip", "Rancang perjalanan saya", "规划我的行程"},
  {"Show me the map", "Tunjuk peta", "看地图"},
  {"Cheaper options", "Yang lebih murah", "更便宜的"},
  {"Something spicy under RM15", "Makanan pedas bawah RM15", "RM15 以下的辣菜"},
  {"Plan Friday 7pm dinner at Mid Valley", "Rancang makan malam Jumaat 7pm di Mid Valley", "规划周五 7pm 在 Mid Valley 吃晚饭"},
  {"What do you remember about me?", "Apa awak ingat pasal saya?", "你记得我什么？"},
  {"Recommend something for me", "Cadangkan makanan untuk saya", "给我推荐吃的"},
  {"Tomorrow 7pm", "Esok 7pm", "明天 7pm"},
  {"This Friday 7pm", "Jumaat ini 7pm", "这周五 7pm"},
  {"Japanese", "Makanan Jepun", "日本菜"},
  {"Malay", "Makanan Melayu", "马来菜"},
  {"Under RM15", "Bawah RM15", "RM15 以下"},
 };
 private static final java.util.regex.Pattern SHOW_INSTEAD = java.util.regex.Pattern.compile("^Show (\\S+) instead$");
 private static final java.util.regex.Pattern FORGET = java.util.regex.Pattern.compile("^Forget (.+)$");
 private static final java.util.regex.Pattern CARPOOL_TO = java.util.regex.Pattern.compile("^Carpool to (.+) tonight (\\S+)$");
 private static final java.util.regex.Pattern NEAR = java.util.regex.Pattern.compile("^Somewhere near (.+)$");
 private static final java.util.regex.Pattern REMEMBER_LIKE = java.util.regex.Pattern.compile("^Remember I like (spicy )?(?:(.+?) )?food$");
 private static final java.util.regex.Pattern PLAN_TO = java.util.regex.Pattern.compile("^Plan my trip to (.+) Friday 7pm$");

 /** The chips in "en" / "ms" / "zh" (TasteMemory.lang of this turn); place names, times and unknown chips stay as they are. */
 static String[] localise(String[] chips, String lang) {
  if(chips==null || TasteMemory.EN.equals(lang)) return chips;
  String[] out = new String[chips.length];
  for(int i=0;i<chips.length;i++) out[i] = localise(chips[i], lang);
  return out;
 }

 static String localise(String chip, String lang) {
  boolean ms = TasteMemory.MS.equals(lang);
  if(chip==null || !(ms || TasteMemory.ZH.equals(lang))) return chip;
  for(String[] row:FIXED) if(row[0].equals(chip)) return ms ? row[1] : row[2];
  java.util.regex.Matcher m;
  if((m = SHOW_INSTEAD.matcher(chip)).matches()) return ms ? "Tukar ke "+m.group(1) : "改成 "+m.group(1);
  if((m = FORGET.matcher(chip)).matches()) return ms ? "Lupakan "+m.group(1) : "忘记 "+m.group(1);
  if((m = CARPOOL_TO.matcher(chip)).matches()) return ms ? "Tumpang ke "+m.group(1)+" malam ni "+m.group(2) : "今晚 "+m.group(2)+" 拼车去 "+m.group(1);
  if((m = NEAR.matcher(chip)).matches()) return ms ? "Tempat makan dekat "+m.group(1) : m.group(1)+" 附近吃的";
  if((m = PLAN_TO.matcher(chip)).matches()) return ms ? "Rancang perjalanan ke "+m.group(1)+" Jumaat 7pm" : "规划周五 7pm 去 "+m.group(1);
  if((m = REMEMBER_LIKE.matcher(chip)).matches()) {
   boolean spicy = m.group(1)!=null;
   String cuisine = m.group(2);
   if(ms) return "Ingat saya suka makanan "+(cuisine!=null ? cuisine+(spicy ? " pedas" : "") : spicy ? "pedas" : "ini");
   return "记住我喜欢"+(spicy ? "辣的" : "")+(cuisine!=null ? " "+cuisine+" 菜" : "菜");
  }
  return chip;
 }

 /** The non-null chips, in order (always at least two from the callers). */
 private static String[] pick(String... chips) {
  int n = 0;
  for(String c:chips) if(c!=null) n++;
  String[] out = new String[n]; int i = 0;
  for(String c:chips) if(c!=null) out[i++] = c;
  return out;
 }

}
