package com.foodnotfound.util;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Module 5 taste notes: reads a student's OWN sentence (English / Bahasa Melayu / 中文) and derives tags
 * with plain rules. Java decides — nothing here calls the AI, and a sentence it can't read is never
 * rejected (it simply gets no tags and is kept "as-is").
 *
 * Tag keys (kind:value):
 *   like:cuisine:Japanese · like:flavour:spicy · avoid:seafood · avoid:cuisine:Korean · avoid:spicy
 *   diet:halal|vegetarian|vegan|no-pork|no-beef · budget:max:15 · rating:min:4 · vibe:late-night · fav:restaurant:R12
 *
 * Matching: Latin words match whole words only ("thai" never matches inside "thailand"), Chinese matches
 * as a substring (no spaces). The longest alias wins ("nasi lemak" beats "lemak"; 牛奶 beats 牛).
 * Negation is read per clause ("I love spicy food but no seafood" → like spicy, avoid seafood):
 * the LAST cue before the word decides ("I hate seafood and love spicy" → spicy is liked), a negation
 * that contains a positive word counts as negation ("don't like", "tak suka", 不喜欢), and harmless
 * phrases are ignored ("don't mind", "not bad", 不错). Plain arrays only (#96).
 */
public final class TasteTagger {
 private TasteTagger() {}

 public static final int MAX_TAGS = 12;
 /** "cheap" / "murah" / 便宜 without a number → this budget, always stated in the label. */
 public static final int CHEAP_BUDGET = 15;

 /** One derived tag. source = "rule" (Java's rules) or "ai" (AI suggestion that passed Java's whitelist). */
 public static final class Tag {
  public final String kind, value, label, source;
  public Tag(String kind, String value, String label, String source) {
   this.kind = kind; this.value = value; this.label = label; this.source = source==null ? "rule" : source;
  }
  public String key() { return kind+":"+value; }
  /** What the tag is about — like:flavour:spicy and avoid:spicy share the topic "flavour:spicy". */
  public String topic() { return topicOf(kind, value); }
  public Tag withSource(String s) { return new Tag(kind, value, label, s); }
 }

 // ================= vocabulary =================
 // flavours: {value, display, emoji, aliases...}
 private static final String[][] FLAVOURS = {
  {"spicy", "spicy", "🌶", "spicy", "spice", "spicier", "pedas", "berapi", "chilli", "chili", "chillies", "chilies", "sambal", "hot and spicy", "mala", "辣", "麻辣", "香辣", "辣的"},
  {"sweet", "sweet food", "🍰", "sweet", "sweets", "sugary", "manis", "甜", "甜的", "甜食"},
  {"sour", "sour food", "🍋", "sour", "tangy", "masam", "asam", "酸", "酸的"},
  {"savoury", "savoury food", "🧂", "savoury", "savory", "salty", "masin", "umami", "咸", "咸的"},
  {"cheesy", "cheesy food", "🧀", "cheesy", "cheese", "keju", "芝士", "起司"},
  {"crispy", "crispy food", "🍤", "crispy", "crunchy", "rangup", "garing", "脆", "酥脆"},
  {"soupy", "soupy food", "🍲", "soup", "soupy", "broth", "berkuah", "kuah", "sup", "汤", "汤面"},
  {"grilled", "grilled food", "🔥", "grilled", "grill", "bbq", "barbecue", "bakar", "panggang", "烧烤", "烤"},
  {"fried", "fried food", "🍗", "fried", "deep fried", "deep-fried", "goreng", "炸", "油炸"},
  {"healthy", "healthy food", "🥗", "healthy", "sihat", "clean eating", "low calorie", "low-calorie", "salad", "健康"},
  {"light", "light meals", "🍃", "light", "ringan", "清淡"},
  {"rich", "rich / creamy food", "🥛", "rich", "creamy", "cream", "santan", "lemak", "berlemak", "浓郁", "奶油"},
  {"comfort", "comfort food", "🍜", "comfort food", "homely", "home-cooked", "home cooked", "homemade", "masakan rumah", "masakan kampung", "家常菜", "家常"},
 };
 // things to avoid: {value, display, like-key when mentioned positively ("" = none), aliases...}
 // daging = beef in Malaysian menu usage ("nasi goreng daging"); negated pork is the "no pork" diet.
 private static final String[][] THINGS = {
  {"beef", "beef", "", "beef", "daging", "daging lembu", "lembu", "牛肉"},
  {"pork", "pork", "", "pork", "babi", "lard", "bacon", "char siu", "猪肉", "猪油", "叉烧"},
  {"chicken", "chicken", "", "chicken", "ayam", "鸡肉", "鸡"},
  {"seafood", "seafood", "like:cuisine:Seafood", "seafood", "makanan laut", "海鲜"},
  {"prawn", "prawns / shrimp", "", "prawn", "shrimp", "udang", "虾"},
  {"fish", "fish", "", "fish", "ikan", "鱼"},
  {"crab", "crab", "", "crab", "ketam", "螃蟹", "蟹"},
  {"nuts", "nuts / peanuts", "", "nut", "nuts", "peanut", "peanuts", "tree nuts", "kacang", "花生", "坚果"},
  {"egg", "eggs", "", "egg", "eggs", "telur", "鸡蛋", "蛋"},
  {"dairy", "dairy / milk", "", "dairy", "milk", "lactose", "susu", "牛奶", "奶制品", "乳制品"},
  {"gluten", "gluten", "", "gluten", "wheat", "麸质", "麦麸"},
  {"mushroom", "mushrooms", "", "mushroom", "cendawan", "蘑菇", "香菇"},
  {"onion", "onions", "", "onion", "bawang", "洋葱"},
  {"coriander", "coriander", "", "coriander", "cilantro", "daun ketumbar", "ketumbar", "香菜", "芫荽"},
  {"durian", "durian", "", "durian", "榴莲"},
  {"msg", "MSG", "", "msg", "ajinomoto", "味精"},
  {"oily", "oily food", "", "oily", "greasy", "berminyak", "油腻"},
  {"meat", "meat", "", "meat", "meats"},
 };
 // diets: {value, label, aliases...} — a negated diet word gives no tag ("I'm not vegetarian")
 private static final String[][] DIETS = {
  {"halal", "✅ halal only", "halal", "halal only", "only halal", "must be halal", "halal food", "muslim friendly", "muslim-friendly",
   "i'm muslim", "i am muslim", "im muslim", "saya muslim", "saya islam", "清真"},
  {"vegetarian", "🥦 vegetarian", "vegetarian", "vegetarian only", "sayur je", "sayur sahaja", "makan sayur je", "吃素", "素食", "素食者", "斋", "吃斋"},
  {"vegan", "🌱 vegan", "vegan", "plant-based", "plant based", "全素", "纯素"},
  {"no-pork", "✅ no pork", "pork free", "pork-free", "no pork no lard", "tanpa babi", "无猪肉"},
  {"no-beef", "✅ no beef", "beef free", "beef-free", "无牛肉"},
 };
 // vibes: {value, label, aliases...}
 private static final String[][] VIBES = {
  {"late-night", "🌙 late-night", "late night", "late-night", "supper", "midnight", "after midnight", "24 hours", "24-hour", "24hr", "24 jam",
   "open late", "lewat malam", "tengah malam", "宵夜", "夜宵", "深夜"},
  {"quiet", "🤫 quiet places", "quiet", "peaceful", "calm", "tenang", "senyap", "安静"},
  {"study-friendly", "📚 study-friendly", "study", "studying", "study-friendly", "study spot", "wifi", "wi-fi", "laptop", "belajar", "ulangkaji", "读书", "温习"},
  {"group-friendly", "👥 group-friendly", "with friends", "friends", "group", "big group", "gang", "geng", "kawan", "kawan-kawan", "ramai-ramai", "朋友", "一群人", "聚餐"},
  {"aircond", "❄️ air-conditioned", "aircond", "air-cond", "aircon", "air con", "air-con", "air conditioned", "air-conditioned", "冷气", "空调"},
  {"outdoor", "🌳 outdoor seating", "outdoor", "outdoors", "open air", "open-air", "alfresco", "al fresco", "户外", "露天"},
  {"quick-service", "⏱ quick service", "quick", "fast", "fast service", "quick service", "cepat", "上菜快"},
  {"cosy", "🛋 cosy", "cosy", "cozy", "comfy", "selesa", "温馨", "舒服"},
 };
 // words that only mean something when negated: {vibe value, aliases...} ("I hate waiting" → quick service)
 private static final String[][] VIBE_WHEN_NEGATED = {
  {"quick-service", "waiting", "long wait", "long waits", "queue", "queues", "queueing", "queuing", "long queue", "tunggu", "beratur", "排队", "等太久", "等很久"},
  {"quiet", "crowded", "noisy", "loud", "bising", "ramai orang", "sesak", "吵", "吵闹", "拥挤"},
 };
 // phrases whose meaning is fixed (the negation is already inside): {tag key, aliases...}
 private static final String[][] FIXED = {
  {"vibe:quick-service", "hate waiting", "no waiting", "don't like waiting", "dont like waiting", "don't want to wait", "dont want to wait",
   "tak suka tunggu", "tak nak tunggu", "tak suka beratur", "不想等", "不喜欢等", "不想排队", "讨厌排队", "不要等"},
 };
 private static final String[][] CUISINE_EMOJI = {
  {"Malay", "🍛"}, {"Mamak", "🫓"}, {"Malaysian", "🍛"}, {"Indian", "🍛"}, {"Chinese", "🥟"}, {"Japanese", "🍣"}, {"Korean", "🥘"},
  {"Thai", "🍜"}, {"Vietnamese", "🍜"}, {"Western", "🥩"}, {"Italian", "🍝"}, {"Pizza", "🍕"}, {"Burger", "🍔"}, {"Fast food", "🍟"},
  {"Middle Eastern", "🥙"}, {"Vegetarian", "🥦"}, {"Seafood", "🦐"}, {"Indonesian", "🍛"}, {"Cafe", "☕"}, {"Dessert", "🍰"},
 };

 // ================= negation cues =================
 private static final String[] NEG = {
  "no", "not", "don't", "dont", "do not", "doesn't", "doesnt", "never", "hate", "hates", "dislike", "dislikes", "allergic", "allergy",
  "can't", "cant", "cannot", "can not", "avoid", "avoiding", "without", "no more", "stay away from", "won't", "wont", "less", "except",
  "other than", "don't really like", "dont really like", "not really into", "not really a fan", "don't like", "dont like", "do not like", "don't love", "don't want", "dont want", "do not want", "not a fan of", "not into",
  "tak", "tidak", "bukan", "jangan", "elak", "elakkan", "alergi", "tak boleh", "tak suka", "tidak suka", "kurang suka", "tak gemar",
  "tak nak", "tak mahu", "tak mau", "kecuali", "kurang",
  "不", "不吃", "不要", "不喜欢", "不太喜欢", "不怎么喜欢", "不是很喜欢", "不爱", "不想吃", "不能吃", "过敏", "讨厌", "别", "没有", "除了", "忌"};
 private static final String[] POS = {
  "love", "loves", "like", "likes", "enjoy", "enjoys", "prefer", "prefers", "want", "crave", "craving", "into", "fan of", "adore",
  "suka", "gemar", "minat", "nak", "mahu", "喜欢", "爱", "爱吃", "想吃", "要"};
 private static final String[] NEUTRAL = {
  "don't mind", "dont mind", "do not mind", "no problem", "not bad", "never mind", "no matter", "can't get enough", "cant get enough",
  "can't live without", "cant live without", "can't resist", "cant resist", "tak kisah", "tak kesah", "tak apa", "takpe", "不错", "不介意", "没关系"};
 private static final String SEPARATORS = ",.;!?\n，。；！？、";
 private static final Pattern BOUNDARY = Pattern.compile(
  "(?<![\\p{L}\\p{N}])(?:but|tapi|however|though|although|whereas|yet)(?![\\p{L}\\p{N}])|但是|但|可是|不过");
 // a negation that comes AFTER the word, at the end of its clause: "seafood tak boleh", "辣的不要", "spicy no"
 private static final Pattern POST_NEG = Pattern.compile(
  "^\\s*(?:(?:food|makanan|is|are|it's|its)\\s*|的|菜)*\\s*(?:not for me|no thanks|no thank you|is a no|a no|tak nak|tak boleh|tak mahu|tak mau|no way|nope|no|"
  + "不要|不行|免了|不吃|不可以|不能)\\s*(?:please|pls|lah|la|ya|thanks|了|啦|哦|吧|[!.\\s])*$");

 // ================= budget / rating =================
 private static final Pattern B_RM = Pattern.compile("(?<![a-z0-9])rm\\s?(\\d{1,4})(?:\\.\\d{1,2})?(?:\\s*(?:-|–|to|hingga|sampai)\\s*(?:rm)?\\s?(\\d{1,4}))?(?![\\d])");
 private static final Pattern B_UNDER = Pattern.compile("(?<![a-z0-9])(?:under|below|max|maximum|bawah|within|less than|not more than|tak lebih|cheaper than|budget(?: of| is)?|bajet)\\s*(?:rm)?\\s?(\\d{1,4})"
  + "(?![\\d.:])(?!\\s*(?:min|minutes?|mins|hours?|hrs?|km|people|pax|persons?|seats?|days?|weeks?|stars?|bintang|am|pm|orang))");
 private static final Pattern B_UNIT = Pattern.compile("(?<![a-z0-9.])(\\d{1,4})\\s*(?:ringgit|bucks|块|元|令吉)");
 private static final Pattern B_ZH = Pattern.compile("(\\d{1,4})\\s*(?:以下|以内)");
 private static final Pattern CHEAP = Pattern.compile("(?<![\\p{L}])(cheap|cheaper|murah|affordable|budget-friendly|budget friendly|jimat|inexpensive|not expensive|tak mahal)(?![\\p{L}])|(便宜|平价|实惠)");
 private static final Pattern RATING = Pattern.compile("(?<![\\d.])([0-5](?:\\.\\d)?)\\s*\\+?\\s*(?:stars?|bintang|★|星)");

 // ================= personal statements (for the assistant's "Remember this?" offer) =================
 private static final String[] PERSONAL = {
  "i'm", "i am", "im", "i love", "i like", "i hate", "i don't", "i dont", "i do not", "i never", "i can't", "i cant", "i cannot", "i can not",
  "allergic", "i prefer", "i usually", "usually", "i always", "always", "i avoid", "i eat", "i only", "i really", "my favourite", "my favorite",
  "i enjoy", "remember", "never", "saya", "aku", "sy", "我",
  // QA round 1: Malay / English / 中文 eating statements without a pronoun ("tak makan seafood", "don't eat pork", 不吃辣)
  "tak makan", "tidak makan", "x makan", "tak boleh makan", "tak suka", "tidak suka", "don't eat", "dont eat", "do not eat",
  "no more", "不吃", "不能吃", "不喜欢"};
 // one-off moods and questions are not things to remember ("I'm hungry, anything spicy?")
 private static final Pattern EPHEMERAL = Pattern.compile(
  "\\?|？|(?<![\\p{L}])(?:tonight|today|now|right now|hungry|starving|this time|lapar|malam ni|sekarang|hari ni|esok|tomorrow)(?![\\p{L}])|今晚|现在|今天|饿|明天");

 // the whole vocabulary as {alias, likeKey, avoidKey, fixed "1"|"0"}, longest alias first
 private static final String[][] VOCAB = buildVocab();

 // ================= tagging =================
 /** The tags Java's rules find in the sentence (may be empty — the note is then kept "as-is"). */
 public static Tag[] tag(String text) {
  if(text==null || text.isBlank()) return new Tag[0];
  String low = normalise(text);
  boolean[] used = new boolean[low.length()];
  int[] pos = new int[64]; String[] keys = new String[64]; String[] extra = new String[64]; int n = 0;
  for(String[] e:VOCAB) {
   String alias = e[0];
   int from = 0;
   while(n<pos.length) {
    int i = low.indexOf(alias, from);
    if(i<0) break;
    from = i+1;
    int j = i+alias.length();
    if(!isCjk(alias)) {
     if(i>0 && isWordChar(low.charAt(i-1))) continue;
     if(j<low.length() && low.charAt(j)=='s' && (j+1>=low.length() || !isWordChar(low.charAt(j+1)))) j++; // plural "mushrooms"
     if(j<low.length() && isWordChar(low.charAt(j))) continue;
    }
    if(overlaps(used, i, j)) continue;
    mark(used, i, j);
    String key = "1".equals(e[3]) ? e[1] : negated(low, i, j) ? e[2] : e[1];
    if(key.isEmpty()) continue;
    pos[n] = i; keys[n] = key; extra[n] = null; n++;
   }
  }
  // budget (first number with RM / under / ringgit…, else "cheap" → 15, said in the label)
  String[] budget = budget(low);
  if(budget!=null && n<pos.length) { pos[n] = Integer.parseInt(budget[2]); keys[n] = "budget:max:"+budget[0]; extra[n] = budget[1]; n++; }
  Matcher r = RATING.matcher(low);
  if(r.find() && n<pos.length) {
   double d = Double.parseDouble(r.group(1));
   if(d>=0 && d<=5) { pos[n] = r.start(); keys[n] = "rating:min:"+num(d); extra[n] = null; n++; }
  }
  // order by position in the sentence (insertion sort)
  for(int a=1;a<n;a++) {
   int p = pos[a]; String k = keys[a], x = extra[a]; int b = a-1;
   while(b>=0 && pos[b]>p) { pos[b+1] = pos[b]; keys[b+1] = keys[b]; extra[b+1] = extra[b]; b--; }
   pos[b+1] = p; keys[b+1] = k; extra[b+1] = x;
  }
  // one tag per topic: the LATER mention in the sentence wins ("spicy is ok… actually no spicy")
  Tag[] tmp = new Tag[n]; int tc = 0;
  for(int a=0;a<n;a++) {
   Tag t = fromKey(keys[a], null, "rule", false);
   if(t==null) continue;
   if(extra[a]!=null) t = new Tag(t.kind, t.value, t.label+" (from '"+extra[a]+"')", "rule");
   int same = -1;
   for(int b=0;b<tc;b++) if(tmp[b].topic().equals(t.topic())) same = b;
   if(same>=0) { for(int b=same;b<tc-1;b++) tmp[b] = tmp[b+1]; tc--; }
   tmp[tc++] = t;
  }
  int m = Math.min(tc, MAX_TAGS);
  Tag[] out = new Tag[m];
  for(int a=0;a<m;a++) out[a] = tmp[a];
  return out;
 }

 /** True when the sentence is about the student themself ("I'm vegetarian", "saya tak makan seafood", 我不吃辣) and has tags. */
 public static boolean isPersonal(String text) {
  if(text==null || text.isBlank()) return false;
  String low = normalise(text);
  boolean personal = false;
  for(String p:PERSONAL) if(find(low, p, 0)>=0) { personal = true; break; }
  return personal && !EPHEMERAL.matcher(low).find() && tag(text).length>0;
 }

 // ================= validation / labels =================
 /**
  * The tag for a key, validated against the allowed vocabulary — null when the key isn't allowed.
  * Used for AI suggestions (allowFav=false: an AI can never add a favourite) and for stored tags.
  * label = null → Java's own label.
  */
 public static Tag fromKey(String key, String label, String source, boolean allowFav) {
  if(key==null) return null;
  String k = key.trim();
  int c = k.indexOf(':');
  if(c<=0) return null;
  String kind = k.substring(0, c).toLowerCase(Locale.ROOT), value = k.substring(c+1).trim();
  String own = null, v = null;
  switch(kind) {
   case "like":
    if(value.startsWith("cuisine:")) { v = canonicalCuisine(value.substring(8)); if(v!=null) { own = cuisineEmoji(v)+" likes "+v; v = "cuisine:"+v; } }
    else if(value.startsWith("flavour:")) { String[] f = row(FLAVOURS, value.substring(8)); if(f!=null) { v = "flavour:"+f[0]; own = f[2]+" likes "+f[1]; } }
    break;
   case "avoid":
    if(value.startsWith("cuisine:")) { v = canonicalCuisine(value.substring(8)); if(v!=null) { own = "🚫 avoids "+v+" food"; v = "cuisine:"+v; } }
    else {
     String[] f = row(FLAVOURS, value), t = row(THINGS, value);
     if(f!=null) { v = f[0]; own = "🚫 avoids "+f[1]; }
     else if(t!=null) { v = t[0]; own = "🚫 avoids "+t[1]; }
    }
    break;
   case "diet": { String[] d = row(DIETS, value); if(d!=null) { v = d[0]; own = d[1]; } break; }
   case "vibe": { String[] d = row(VIBES, value); if(d!=null) { v = d[0]; own = d[1]; } break; }
   case "budget":
    if(value.startsWith("max:")) {
     try { int b = (int)Math.round(Double.parseDouble(value.substring(4))); if(b>=1 && b<=500) { v = "max:"+b; own = "💰 up to RM"+b; } }
     catch(NumberFormatException ignored) {}
    }
    break;
   case "rating":
    if(value.startsWith("min:")) {
     try { double d = Double.parseDouble(value.substring(4)); if(d>=0 && d<=5) { v = "min:"+num(d); own = "⭐ at least "+num(d)+"★"; } }
     catch(NumberFormatException ignored) {}
    }
    break;
   case "fav":
    if(allowFav && value.startsWith("restaurant:")) {
     String id = value.substring(11);
     if(isRestaurantId(id)) { v = "restaurant:"+id; own = "★ favourite: "+id; }
    }
    break;
   default: return null;
  }
  if(v==null) return null;
  String lab = label==null || label.isBlank() || label.length()>120 ? own : label;
  return new Tag(kind, v, lab, "ai".equals(source) ? "ai" : "rule");
 }

 // ================= final polish: tag labels in Bahasa Melayu / 中文 (assistant replies only) =================
 // {value, BM, 中文} — the human words; the emoji and the stored tag stay exactly the same.
 private static final String[][] WORDS = {
  {"spicy", "pedas", "辣"}, {"sweet", "manis", "甜食"}, {"sour", "masam", "酸"}, {"savoury", "masin", "咸"}, {"cheesy", "berkeju", "芝士"},
  {"crispy", "rangup", "酥脆"}, {"soupy", "berkuah", "汤类"}, {"grilled", "bakar", "烧烤"}, {"fried", "goreng", "油炸"},
  {"healthy", "sihat", "健康"}, {"light", "ringan", "清淡"}, {"rich", "berlemak", "浓郁"}, {"comfort", "masakan rumah", "家常菜"},
  {"beef", "daging lembu", "牛肉"}, {"pork", "babi", "猪肉"}, {"chicken", "ayam", "鸡肉"}, {"seafood", "makanan laut", "海鲜"},
  {"prawn", "udang", "虾"}, {"fish", "ikan", "鱼"}, {"crab", "ketam", "螃蟹"}, {"nuts", "kacang", "坚果"}, {"egg", "telur", "鸡蛋"},
  {"dairy", "susu", "奶制品"}, {"gluten", "gluten", "麸质"}, {"mushroom", "cendawan", "蘑菇"}, {"onion", "bawang", "洋葱"},
  {"coriander", "ketumbar", "香菜"}, {"durian", "durian", "榴莲"}, {"msg", "MSG", "味精"}, {"oily", "makanan berminyak", "油腻"}, {"meat", "daging", "肉"},
  // cuisines
  {"Japanese", "Jepun", "日本菜"}, {"Malay", "Melayu", "马来菜"}, {"Chinese", "Cina", "中餐"}, {"Indian", "India", "印度菜"},
  {"Korean", "Korea", "韩国菜"}, {"Thai", "Thai", "泰国菜"}, {"Western", "Barat", "西餐"}, {"Seafood", "makanan laut", "海鲜"},
  {"Mamak", "mamak", "嘛嘛档"}, {"Middle Eastern", "Timur Tengah", "中东菜"}, {"Vietnamese", "Vietnam", "越南菜"}, {"Italian", "Itali", "意大利菜"},
  // diets and vibes (the full label after the emoji)
  {"halal", "halal sahaja", "只吃清真"}, {"vegetarian", "vegetarian", "素食"}, {"vegan", "vegan", "纯素"},
  {"no-pork", "tanpa babi", "不吃猪肉"}, {"no-beef", "tanpa daging lembu", "不吃牛肉"},
  {"late-night", "lewat malam", "宵夜"}, {"quiet", "tempat tenang", "安静的地方"}, {"study-friendly", "sesuai untuk belajar", "适合读书"},
  {"group-friendly", "sesuai ramai-ramai", "适合聚餐"}, {"aircond", "berhawa dingin", "有冷气"}, {"outdoor", "tempat duduk luar", "户外座位"},
  {"quick-service", "servis cepat", "上菜快"}, {"cosy", "selesa", "温馨"},
 };
 private static String word(String value, boolean ms) {
  for(String[] w:WORDS) if(w[0].equalsIgnoreCase(value)) return ms ? w[1] : w[2];
  return null;
 }

 /**
  * The tag's label in "en" / "ms" / "zh" — e.g. "🚫 avoids seafood" → "🚫 elak makanan laut" / "🚫 不吃海鲜". English, a favourite,
  * or a word with no translation keeps the stored label. Only the assistant uses this; My tastes stays English.
  */
 public static String label(Tag t, String lang) {
  boolean ms = "ms".equals(lang);
  if(t==null || !(ms || "zh".equals(lang))) return t==null ? "" : t.label;
  String from = "";
  int f = t.label.indexOf(" (from '");
  if(f>=0) from = (ms ? " (dari '" : "（来自“")+t.label.substring(f+8).replaceAll("'\\)$", "")+(ms ? "')" : "”）");
  String v = t.value, emoji = t.label.contains(" ") ? t.label.substring(0, t.label.indexOf(' ')) : "";
  switch(t.kind) {
   case "like": {
    String thing = v.startsWith("cuisine:") || v.startsWith("flavour:") ? v.substring(8) : v;
    String w = word(thing, ms);
    if(w==null) return t.label;
    boolean cuisine = v.startsWith("cuisine:");
    return emoji+(ms ? " suka "+(cuisine ? "makanan "+w : w) : " 喜欢"+w)+from;
   }
   case "avoid": {
    boolean cuisine = v.startsWith("cuisine:");
    String w = word(cuisine ? v.substring(8) : v, ms);
    if(w==null) return t.label;
    return "🚫 "+(ms ? "elak "+(cuisine ? "makanan "+w : w) : "不吃"+w)+from;
   }
   case "diet": case "vibe": { String w = word(v, ms); return w==null ? t.label : emoji+" "+w+from; }
   case "budget": return v.startsWith("max:") ? "💰 "+(ms ? "sehingga RM" : "最多 RM")+v.substring(4)+from : t.label;
   case "rating": return v.startsWith("min:") ? "⭐ "+(ms ? "sekurang-kurangnya " : "至少 ")+v.substring(4)+"★"+from : t.label;
   default: return t.label;
  }
 }

 /** A restaurant ID as stored by the favourite button (#73): ≤ 40 letters, digits, - _ : . */
 public static boolean isRestaurantId(String id) { return id!=null && id.length()<=40 && id.matches("[A-Za-z0-9_:.\\-]+"); }

 /** The list of tag keys the AI may suggest (it is told nothing else is accepted). */
 public static String allowedForAi() {
  StringBuilder b = new StringBuilder();
  b.append("like:cuisine:<one of ").append(String.join(", ", cuisineNames())).append(">\n");
  b.append("avoid:cuisine:<same cuisine list>\n");
  b.append("like:flavour:<one of ").append(join(FLAVOURS)).append(">\n");
  b.append("avoid:<one of ").append(join(FLAVOURS)).append(", ").append(join(THINGS)).append(">\n");
  b.append("diet:<one of ").append(join(DIETS)).append(">\n");
  b.append("vibe:<one of ").append(join(VIBES)).append(">\n");
  b.append("budget:max:<whole number 1-500, RM per person>\nrating:min:<number 0-5>");
  return b.toString();
 }

 /** "flavour:spicy" → "spice", "cuisine:Thai" → "Thai food", "budget" → "your budget"… (for conflict messages). */
 public static String topicName(String topic) {
  if(topic==null) return "this";
  if(topic.equals("budget")) return "your budget";
  if(topic.equals("rating")) return "the minimum rating";
  if(topic.equals("flavour:spicy")) return "spice";
  if(topic.startsWith("cuisine:")) return topic.substring(8)+" food";
  if(topic.startsWith("flavour:")) { String[] f = row(FLAVOURS, topic.substring(8)); return f!=null ? f[1] : topic.substring(8); }
  if(topic.startsWith("thing:")) { String[] t = row(THINGS, topic.substring(6)); return t!=null ? t[1] : topic.substring(6); }
  int c = topic.indexOf(':');
  return c<0 ? topic : topic.substring(c+1);
 }

 /** True when the newer tag contradicts the older one (same topic, opposite meaning or a different number). */
 public static boolean conflicts(Tag newer, Tag older) {
  if(newer==null || older==null || !newer.topic().equals(older.topic())) return false;
  boolean sameSide = newer.kind.equals(older.kind);
  if(!sameSide) return true;
  return (newer.kind.equals("budget") || newer.kind.equals("rating")) && !newer.value.equals(older.value);
 }

 static String topicOf(String kind, String value) {
  switch(kind) {
   case "budget": return "budget";
   case "rating": return "rating";
   case "like": case "avoid": {
    if(value.startsWith("cuisine:") || value.startsWith("flavour:")) return value;
    if(row(FLAVOURS, value)!=null) return "flavour:"+value;
    String[] t = row(THINGS, value);
    if(t!=null && t[2].startsWith("like:")) return t[2].substring(5); // avoid:seafood ↔ like:cuisine:Seafood
    return "thing:"+value;
   }
   default: return kind+":"+value;
  }
 }

 // ================= data checks for the Recommender =================
 /** Does this text (a restaurant's name + cuisine) mention the flavour, e.g. "Spicy Wok" → spicy? */
 public static boolean mentionsFlavour(String text, String flavour) { return mentions(text, row(FLAVOURS, flavour), 3); }
 /** Does this text mention the thing, e.g. "Seafood Corner" / "Ikan Bakar" → seafood? */
 public static boolean mentionsThing(String text, String thing) {
  if("seafood".equals(thing)) // seafood covers fish, prawns and crab too ("Ikan Bakar Pak Ali")
   return mentions(text, row(THINGS, "seafood"), 3) || mentions(text, row(THINGS, "fish"), 3)
    || mentions(text, row(THINGS, "prawn"), 3) || mentions(text, row(THINGS, "crab"), 3);
  return mentions(text, row(THINGS, thing), 3);
 }
 /** Human name of a flavour or thing value ("nuts / peanuts"), or the value itself. */
 public static String display(String value) {
  String[] f = row(FLAVOURS, value);
  if(f!=null) return f[1];
  String[] t = row(THINGS, value);
  return t!=null ? t[1] : value;
 }
 public static boolean isFlavour(String value) { return row(FLAVOURS, value)!=null; }

 // ================= internals =================
 private static String[][] buildVocab() {
  String[][] v = new String[600][]; int n = 0;
  for(String[] r:FIXED) for(int i=1;i<r.length;i++) n = addAlias(v, n, r[i], r[0], "", "1");
  for(String[] r:DIETS) for(int i=2;i<r.length;i++) n = addAlias(v, n, r[i], "diet:"+r[0], "", "0");
  for(String[] r:THINGS) {
   String avoid = r[0].equals("pork") ? "diet:no-pork" : "avoid:"+r[0];
   for(int i=3;i<r.length;i++) n = addAlias(v, n, r[i], r[2], avoid, "0");
  }
  for(String[] r:VIBE_WHEN_NEGATED) for(int i=1;i<r.length;i++) n = addAlias(v, n, r[i], "", "vibe:"+r[0], "0");
  for(String[] r:VIBES) for(int i=2;i<r.length;i++) n = addAlias(v, n, r[i], "vibe:"+r[0], "", "0");
  for(String[] r:FLAVOURS) for(int i=3;i<r.length;i++) n = addAlias(v, n, r[i], "like:flavour:"+r[0], "avoid:"+r[0], "0");
  for(String[] r:CuisineDirectory.cuisineRows()) for(int i=1;i<r.length;i++)
   n = addAlias(v, n, r[i], "like:cuisine:"+r[0], "avoid:cuisine:"+r[0], "0");
  // longest alias first (insertion sort; stable, so earlier tables win ties)
  for(int a=1;a<n;a++) {
   String[] k = v[a]; int b = a-1;
   while(b>=0 && v[b][0].length()<k[0].length()) { v[b+1] = v[b]; b--; }
   v[b+1] = k;
  }
  String[][] out = new String[n][];
  for(int i=0;i<n;i++) out[i] = v[i];
  return out;
 }

 private static int addAlias(String[][] v, int n, String alias, String like, String avoid, String fixed) {
  String a = alias.toLowerCase(Locale.ROOT);
  for(int i=0;i<n;i++) if(v[i][0].equals(a)) return n; // the first table that claims an alias keeps it
  if(n>=v.length) return n;
  v[n] = new String[]{a, like, avoid, fixed};
  return n+1;
 }

 private static boolean negated(String low, int i, int j) {
  int cs = clauseStart(low, i);
  if(cueNegates(low.substring(cs, i))) return true;
  int ce = clauseEnd(low, j);
  return POST_NEG.matcher(low.substring(j, ce)).matches();
 }

 /** The latest cue before the word decides; a positive word inside a negation phrase ("don't like") doesn't count. */
 private static boolean cueNegates(String pre) {
  String s = pre;
  for(String z:NEUTRAL) s = blank(s, z);
  boolean[] negMask = new boolean[s.length()];
  int lastNeg = -1;
  for(String c:NEG) for(int i=find(s, c, 0); i>=0; i=find(s, c, i+1)) { mark(negMask, i, i+c.length()); lastNeg = Math.max(lastNeg, i+c.length()); }
  if(lastNeg<0) return false;
  int lastPos = -1;
  for(String c:POS) for(int i=find(s, c, 0); i>=0; i=find(s, c, i+1)) if(!overlaps(negMask, i, i+c.length())) lastPos = Math.max(lastPos, i+c.length());
  return lastNeg>lastPos;
 }

 private static int clauseStart(String low, int i) {
  int s = 0;
  for(int k=i-1;k>=0;k--) if(SEPARATORS.indexOf(low.charAt(k))>=0) { s = k+1; break; }
  Matcher m = BOUNDARY.matcher(low.substring(s, i));
  int last = -1;
  while(m.find()) last = m.end();
  return last<0 ? s : s+last;
 }

 private static int clauseEnd(String low, int j) {
  int e = low.length();
  for(int k=j;k<low.length();k++) if(SEPARATORS.indexOf(low.charAt(k))>=0) { e = k; break; }
  Matcher m = BOUNDARY.matcher(low.substring(j, e));
  return m.find() ? j+m.start() : e;
 }

 /** {number, assumption word or null, position} or null. */
 private static String[] budget(String low) {
  Matcher m;
  Integer v = null; int at = 0;
  if((m = B_RM.matcher(low)).find()) { v = Integer.parseInt(m.group(2)!=null ? m.group(2) : m.group(1)); at = m.start(); }
  else if((m = B_UNDER.matcher(low)).find()) { v = Integer.parseInt(m.group(1)); at = m.start(); }
  else if((m = B_UNIT.matcher(low)).find()) { v = Integer.parseInt(m.group(1)); at = m.start(); }
  else if((m = B_ZH.matcher(low)).find()) { v = Integer.parseInt(m.group(1)); at = m.start(); }
  if(v!=null) return v>=1 && v<=500 ? new String[]{String.valueOf(v), null, String.valueOf(at)} : null;
  m = CHEAP.matcher(low);
  if(m.find()) return new String[]{String.valueOf(CHEAP_BUDGET), m.group(1)!=null ? m.group(1) : m.group(2), String.valueOf(m.start())};
  return null;
 }

 private static boolean mentions(String text, String[] row, int firstAlias) {
  if(text==null || row==null) return false;
  String low = normalise(text);
  for(int i=firstAlias;i<row.length;i++) if(find(low, row[i].toLowerCase(Locale.ROOT), 0)>=0) return true;
  return false;
 }

 /** Index of a whole-word (Latin, optional plural s) or substring (中文) match at/after `from`, else -1. */
 private static int find(String s, String w, int from) {
  for(int i=s.indexOf(w, from); i>=0; i=s.indexOf(w, i+1)) {
   if(isCjk(w)) return i;
   int j = i+w.length();
   if(i>0 && isWordChar(s.charAt(i-1))) continue;
   if(j<s.length() && s.charAt(j)=='s' && (j+1>=s.length() || !isWordChar(s.charAt(j+1)))) j++;
   if(j<s.length() && isWordChar(s.charAt(j))) continue;
   return i;
  }
  return -1;
 }

 private static String blank(String s, String phrase) {
  int i = find(s, phrase, 0);
  while(i>=0) {
   s = s.substring(0, i)+" ".repeat(phrase.length())+s.substring(i+phrase.length());
   i = find(s, phrase, i+1);
  }
  return s;
 }

 private static String normalise(String text) {
  return text.toLowerCase(Locale.ROOT).replace('’', '\'').replace('‘', '\'');
 }
 private static boolean isWordChar(char c) { return Character.isLetterOrDigit(c) && Character.UnicodeScript.of(c)!=Character.UnicodeScript.HAN; }
 private static boolean isCjk(String s) {
  for(int i=0;i<s.length();i++) if(Character.UnicodeScript.of(s.charAt(i))==Character.UnicodeScript.HAN) return true;
  return false;
 }
 private static boolean overlaps(boolean[] used, int i, int j) { for(int k=i;k<j && k<used.length;k++) if(used[k]) return true; return false; }
 private static void mark(boolean[] used, int i, int j) { for(int k=i;k<j && k<used.length;k++) used[k] = true; }

 private static String[] row(String[][] table, String value) {
  if(value==null) return null;
  for(String[] r:table) if(r[0].equalsIgnoreCase(value.trim())) return r;
  return null;
 }
 private static String canonicalCuisine(String v) {
  if(v==null) return null;
  for(String[] r:CuisineDirectory.cuisineRows()) if(r[0].equalsIgnoreCase(v.trim())) return r[0];
  return CuisineDirectory.canonicalCuisine(v);
 }
 private static String cuisineEmoji(String c) {
  for(String[] r:CUISINE_EMOJI) if(r[0].equals(c)) return r[1];
  return "🍽";
 }
 private static String[] cuisineNames() {
  String[][] rows = CuisineDirectory.cuisineRows();
  String[] out = new String[rows.length];
  for(int i=0;i<rows.length;i++) out[i] = rows[i][0];
  return out;
 }
 private static String join(String[][] table) {
  StringBuilder b = new StringBuilder();
  for(String[] r:table) b.append(b.length()==0 ? "" : ", ").append(r[0]);
  return b.toString();
 }
 private static String num(double d) { return d==Math.floor(d) ? String.valueOf((long)d) : String.valueOf(Math.round(d*10)/10.0); }
}
