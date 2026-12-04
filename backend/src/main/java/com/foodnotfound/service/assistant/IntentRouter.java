package com.foodnotfound.service.assistant;

import com.foodnotfound.util.ChatRules;
import com.foodnotfound.util.CuisineDirectory;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Rule-based intent router (#65: no AI classification call — rules are instant and predictable).
 * #62 every English keyword is matched as a whole word, so "canvas" is not "vs".
 * #58/#59 Bahasa Melayu and 中文 keywords route the same way as English.
 * Order matters: safety (insult, booking) → maths → join → greeting → topics → follow-up → general.
 */
public final class IntentRouter {
 private IntentRouter() {}

 public static final String DEESCALATE = "deescalate", REFUSAL = "refusal", OUT_OF_DOMAIN = "out_of_domain",
  JOIN = "join", GREETING = "greeting", PREFS = "prefs", RETURN_TRIP = "return_trip", MAPS = "maps",
  COMPARE = "compare_transport", PLAN = "plan_trip", CARPOOL = "carpool", FOOD = "food", GENERAL = "general",
  CLOCK = "clock", CHITCHAT = "chitchat", WEB = "web";

 /** "what time is it" must not be swallowed as the answer to "what time do you want to leave?" (e2e loop bug). */
 static boolean isClockQuestion(String t, String raw) {
  return has(t, "what time is it|what's the time|whats the time|what is the time|time now|what day is it|what's the date|whats the date|today's date|what date is it|jam berapa|pukul berapa sekarang|hari apa")
   || raw.contains("现在几点") || raw.contains("几点了") || raw.contains("今天几号") || raw.contains("今天星期几");
 }

 private static final Pattern JOIN_REF = Pattern.compile(
  "\\b(?:join|i'?ll take|take|i want|pick|choose|masuk|nak join|join la)\\s+(?:it|that|that one|this|this one|the first|the second|the third|the last|"
  + "the top|the first one|the second one|the third one|first|second|third|last|one|#\\s?\\d|no\\.?\\s?\\d|number \\d|option \\d|group \\d|gr-?\\d+|yang pertama|yang kedua|yang tu)\\b"
  + "|\\bthe (?:first|second|third|1st|2nd|3rd|last) one\\b|^\\s*(?:first|second|third|1st|2nd|3rd|last) one\\s*$|^\\s*(?:option|#|no\\.?|number)\\s?\\d\\s*$|^\\s*gr-?\\d+\\s*$|\\bjoin gr-?\\d+\\b");

 /** @param hasTopic the session already has a topic; @param pending the assistant asked a question last turn */
 public static String route(String text, SlotExtractor.Extraction x, String sessionIntent, boolean pending) {
  String raw = text.trim();
  String t = " "+raw.toLowerCase(Locale.ROOT)+" ";
  if(isInsult(raw)) return DEESCALATE;
  if(isBooking(t, raw)) return REFUSAL;
  if(isClockQuestion(t, raw)) return CLOCK;
  if(isOutOfDomain(t)) return OUT_OF_DOMAIN;
  if(JOIN_REF.matcher(t).find() || raw.contains("加入第") || raw.matches(".*加入\\s*(?:GR|gr)-?\\d+.*")) return JOIN;
  // "are u ai", "thanks", "lol", "bye": answered as chat, never a re-run of the last search (AI plan A2)
  if(chitChatKind(t, raw, x, pending)!=null) return CHITCHAT;
  if(isGreeting(t, raw)) return GREETING;
  if(has(t, "remember|forget|preferences?|my usual|saved|what do you know about me|know about me|my tastes?|taste notes?|my notes|ingat|lupakan|tahu pasal saya|save this|save that|note that|note this|keep in mind|simpan")
     || raw.contains("记住") || raw.contains("偏好") || raw.contains("忘记") || raw.contains("你知道我") || raw.contains("你记得")) return PREFS; // module 5 taste notes
  // AI plan D: intercity trips and breakdown news are beyond our data: a web search with links
  if(WebSpecialist.plan(raw)!=null) return WEB;
  if(x.returnTo!=null || has(t, "ride back|carpool back|get back|go back|way back|return trip|balik ke|pulang ke") ) return RETURN_TRIP;
  if(has(t, "google maps?|maps?|directions?|route to|show me the way|how (?:do|can|to) (?:i |we )?(?:get|go) to|how to go|peta") || raw.contains("地图") || raw.contains("路线")) return MAPS;
  if(isCompare(t, raw)) return COMPARE;
  if(has(t, "plan|planning|outing|itinerary|whole trip|my trip|a trip|day out|rancang") || raw.contains("计划") || raw.contains("规划") || raw.contains("行程")) return PLAN;
  // v3 "Nearby areas?" chip after a ride search: neighbouring areas of the same trip
  if(isNearbyFollowUp(t, raw) && (CARPOOL.equals(sessionIntent) || PLAN.equals(sessionIntent) || RETURN_TRIP.equals(sessionIntent) || JOIN.equals(sessionIntent))) return CARPOOL;
  // QA round 1: "tak makan seafood" / "I'm vegetarian" tell the assistant something to remember — they are not a
  // search (it used to run a Seafood search). The memorable reply offers "Remember this".
  if(isTasteStatement(raw, x)) return GENERAL;
  boolean food = isFood(t, raw, x);
  if(isCarpool(t, raw) || (!food && x.destination!=null && (has(t, "going to|heading to|head to|go to|nak pergi|pergi ke|pergi|join")
     || raw.contains("去") || raw.contains("到")))) return CARPOOL; // 我想今晚去ss2
  if(food) return FOOD;
  if(x.destination!=null && (x.when.hasTime() || x.when.date!=null || x.when.tooFar)) return CARPOOL; // "SS2 tomorrow 7pm"
  boolean shortReply = raw.split("\\s+").length<=4; // a long new sentence is not an answer to the pending question
  if(sessionIntent!=null && (x.hasAnything() || x.correction || (pending && shortReply) || isFollowUpWords(t))) return followUpIntent(sessionIntent);
  return GENERAL;
 }

 /** A personal taste sentence with no request in it: no place, time, budget or question ("tak makan seafood"). */
 static boolean isTasteStatement(String raw, SlotExtractor.Extraction x) {
  if(TasteMemory.memorableNote(raw)==null || TasteMemory.isQuestion(raw)) return false;
  if(x.destination!=null || x.maxBudget!=null || x.when.date!=null || x.when.hasTime()) return false;
  String t = " "+raw.toLowerCase(java.util.Locale.ROOT)+" ";
  if(raw.contains("想") || raw.contains("要") || raw.contains("推荐") || raw.contains("找")) return false; // 我想吃辣的 = a request
  return !has(t, "recommend|suggest|find|search|show|cari|carikan|any|anything|somewhere|where|places?|restaurants?|tempat|"
   + "want|wanna|feel like|craving|in the mood|nak|mahu|mau|teringin|let's|lets");
 }

 static boolean isNearbyFollowUp(String t, String raw) {
  return has(t, "nearby|near by|nearby areas?|neighbouring areas?|neighboring areas?|areas? nearby|kawasan berdekatan|berdekatan") || raw.contains("附近");
 }

 /** Non-topic intents never stick: a follow-up after "hi" or a refusal is general chat. */
 private static String followUpIntent(String sessionIntent) {
  switch(sessionIntent) {
   case CARPOOL: case PLAN: case FOOD: case COMPARE: case MAPS: case RETURN_TRIP: return sessionIntent;
   case JOIN: return CARPOOL;
   default: return GENERAL;
  }
 }

 static boolean isInsult(String raw) {
  String[] reasons = ChatRules.flagReasons(raw);
  for(String r:reasons) if(r.equals("harassment")) return true;
  String t = " "+raw.toLowerCase(Locale.ROOT)+" ";
  return has(t, "useless|trash|garbage|rubbish|lousy|pathetic|hopeless|bodoh|tak guna|teruk") || raw.contains("没用") || raw.contains("垃圾") || raw.contains("废物");
 }

 static boolean isBooking(String t, String raw) {
  return has(t, "book|booking|reserve|order me|order for me|call (?:a |me a )?(?:grab|taxi|cab|car)|get me a (?:grab|taxi|cab|car)|pay for me|tempah|tempahkan")
   || raw.contains("预订") || raw.contains("订车") || raw.contains("帮我叫车") || raw.contains("叫车");
 }

 /** Pure arithmetic, or a "what is/who is…" question with no app words (#64/#67). */
 static boolean isOutOfDomain(String t) {
  String expr = Arithmetic.expressionIn(t);
  if(expr!=null) return true;
  String s = t.trim();
  return s.matches("(?:what|who|when|where|why|how)(?:'s| is| are| was| were| do| does| did) .*") && !hasDomainWord(t);
 }

 static boolean hasDomainWord(String t) {
  return has(t, "going out|who's going|whos going|who is going|anyone going|anybody going|rides|ride|riding|carpool|food|eat|makan|restaurants?|trip|transport|grab|budget|group|groups|remember|forget|know about me|my tastes?|preferences?|cuisine|cheap|spicy|maps?|bus|lrt|mrt|train|get to|go to|you do|can you|help")
   || t.contains(" rm") || CuisineDirectory.findCuisineInText(t)!=null;
 }

 private static boolean isGreeting(String t, String raw) {
  String s = t.trim();
  if(s.length()>40) return false;
  boolean hello = s.matches("(?:hi|hii+|hello|hey|heya|hai|helo|yo|morning|good (?:morning|afternoon|evening)|selamat \\w+|assalamualaikum|salam)\\b.*");
  boolean topic = has(t, "ride|riding|carpool|eat|makan|food|plan|trip|to|ke|hungry|lapar");
  return hello && !topic || raw.startsWith("你好") || raw.startsWith("嗨")
   || has(t, "what can you do|what do you do|who are you|what are you") || s.matches("(?:help|help me|tolong|帮忙|帮我)\\W*");
 }

 /** #62 "vs" only counts next to transport words ("grab vs lrt"); "canvas … vs nothing" is not a comparison. */
 private static boolean isCompare(String t, String raw) {
  if(has(t, "compare|comparison|cheapest way|fastest way|transport options|which is cheaper|which is faster|bandingkan") || raw.contains("比较")) return true;
  return has(t, "vs|versus") && has(t, "grab|taxi|lrt|mrt|bus|train|transit|carpool|car|walk|walking|drive|e-hailing|public transport");
 }

 private static boolean isCarpool(String t, String raw) {
  return has(t, "carpool|carpooling|car pool|ride|rides|riding|ride-buddy|ride buddy|ride buddies|lift|share a grab|share grab|split a grab|split grab|"
   + "own ride|own group|start a ride|start a group|create a group|create my own group|perjalanan sendiri|mulakan perjalanan|tumpang|kongsi grab|kongsi kereta|naik sekali|anyone going|anybody going|who is going|who's going|go together|pergi sama|"
   + "siapa pergi|siapa nak pergi|siapa nak keluar|siapa keluar|ada sesiapa|sesiapa nak pergi|ada orang nak pergi|any rides|who'?s out|whos going")
   || raw.contains("谁去") || raw.contains("有人去") || raw.contains("有谁") || raw.contains("谁要去") || raw.contains("谁出去")
   || raw.contains("拼车") || raw.contains("一起去") || raw.contains("自己发起") || raw.contains("搭车") || raw.contains("顺风车")
   || Pattern.compile("\\bfrom\\s+\\S+\\s+to\\s+\\S+").matcher(t).find() && !Pattern.compile("\\brm\\s?\\d+\\s+to\\s+rm").matcher(t).find();
 }

 private static boolean isFood(String t, String raw, SlotExtractor.Extraction x) {
  return has(t, "eat|eating|food|foods|hungry|starving|makan|lapar|dinner|lunch|supper|breakfast|brunch|restaurant|restaurants|cuisine|spicy|pedas|cafe|halal|vegetarian|vegan|"
   + "makan malam|sarapan|minum|lepak makan|something to eat|what to eat|recommend|suggest|cadang|cadangkan|cheaper|cheaper options|lebih murah|murah sikit|"
   + "somewhere new|something new|someplace new|a new place|new places?|tempat baru")
   || raw.contains("吃") || raw.contains("更便宜") || raw.contains("饿") || raw.contains("餐厅") || raw.contains("美食") || raw.contains("饭")
   || x.cuisine!=null || x.dietary!=null || x.spicy;
 }

 private static boolean isFollowUpWords(String t) {
  // a short message alone is NOT a follow-up any more ("are u ai" used to re-run the last food search)
  // but a short one WITH a number still is: "晚 30 分钟", "8pm?", "rm10"
  return has(t, "yes|yeah|yep|ok|okay|sure|what about|how about|and|also|then|no|nope|boleh|ya|ok lah")
   || (t.trim().length()<=12 && t.matches(".*\\d.*"));
 }

 /**
  * Small talk with nothing to search for: "identity" (are u ai / who r u), "thanks", "laugh" (lol, nice),
  * "bye", or "ack" (a bare ok / yes when no question is open). Null for anything else.
  * Precondition: t is " lower-cased text ". Postcondition: a kind only when the message carries no place,
  * time, budget, food or ride request, so "thanks, anything cheaper?" still goes to food.
  */
 public static String chitChatKind(String t, String raw, SlotExtractor.Extraction x, boolean pending) {
  if(raw.split("\\s+").length>6 || x.hasAnything() || x.correction) return null;
  if(isFood(t, raw, x) || isCarpool(t, raw)) return null;
  if(has(t, "are (?:you|u) (?:an? )?(?:ai|a\\.i\\.|bot|robot|human|real|a real person|a person|chatgpt|gpt)|r u (?:an? )?(?:ai|bot|robot|human|real)|"
     + "(?:you|u)(?:'re| are| r) (?:an? )?(?:ai|bot|robot)|who (?:r|are) (?:u|you)|is this (?:an? )?(?:ai|bot|real person)|"
     + "(?:awak|kamu|anda|hang|ni) (?:ai|bot|robot|manusia)|(?:ai|bot|robot|manusia) ke|siapa (?:awak|kamu|anda)")
     || raw.contains("你是ai") || raw.contains("你是AI") || raw.contains("机器人") || raw.contains("你是谁") || raw.contains("真人")) return "identity";
  if(has(t, "thanks|thank you|thank u|thx|tq|ty|tyvm|terima kasih|makasih|tenkiu") || raw.contains("谢谢") || raw.contains("多谢")) return "thanks";
  if(has(t, "bye|goodbye|good night|gn|see you|see ya|cya|jumpa lagi|selamat tinggal|selamat malam|chow")
     || raw.contains("再见") || raw.contains("拜拜") || raw.contains("晚安")) return "bye";
  if(has(t, "lol|lmao|haha+|hehe+|wkwk+|nice|cool|great|awesome|wow|noted|got it|mantap|best|power") || raw.contains("哈哈")
     || raw.contains("\uD83D\uDE02") || raw.contains("\uD83E\uDD23") || raw.contains("\uD83D\uDC4D")) return "laugh";
  if(!pending && raw.split("\\s+").length<=2 && has(t, "ok|okay|k|kk|okie|sure|alright|yes|yeah|yep|ya|ok lah|okay lah|baik")) return "ack";
  return null;
 }

 /** Whole-word / whole-phrase match (Unicode letters and digits are word characters). */
 static boolean has(String t, String alternatives) {
  return Pattern.compile("(?<![\\p{L}\\p{N}])(?:"+alternatives+")(?![\\p{L}\\p{N}])").matcher(t).find();
 }
}
