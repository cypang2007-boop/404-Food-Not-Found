package com.foodnotfound.util;

/**
 * #63 known cuisines + dietary needs, with English / Bahasa Melayu / 中文 aliases (plain arrays only).
 * #72 preference values are validated against this list, so "asdfgh" is rejected.
 * Latin aliases match whole words ("thai" never matches inside "thailand's"); Chinese aliases match
 * as substrings because Chinese has no spaces. Longest alias wins ("nasi kandar" beats "nasi").
 */
public final class CuisineDirectory {
 private CuisineDirectory() {}

 // {canonical name, aliases...}
 private static final String[][] CUISINES = {
  {"Malay", "malay", "melayu", "masakan melayu", "nasi lemak", "nasi campur", "nasi", "ayam penyet", "satay", "sate", "rendang", "马来餐", "马来菜", "椰浆饭"},
  {"Mamak", "mamak", "roti canai", "nasi kandar", "teh tarik", "maggi goreng", "嘛嘛档", "嘛嘛"},
  {"Malaysian", "malaysian", "local food", "local", "makanan tempatan", "本地菜", "大马"},
  {"Indian", "indian", "india", "banana leaf", "thosai", "dosa", "briyani", "biryani", "naan", "tandoori", "印度"},
  {"Chinese", "chinese", "cina", "dim sum", "dimsum", "char kuey teow", "wantan mee", "bak kut teh", "chinese food", "中餐", "中国菜", "中菜", "点心", "肉骨茶", "炒粿条"},
  {"Japanese", "japanese", "jepun", "sushi", "ramen", "sashimi", "udon", "bento", "donburi", "日本", "日本料理", "日本菜", "寿司", "拉面"},
  {"Korean", "korean", "korea", "kbbq", "korean bbq", "bibimbap", "tteokbokki", "韩国", "韩国料理", "韩国菜", "韩式"},
  {"Thai", "thai", "siam", "tom yam", "tomyam", "tom yum", "pad thai", "泰国", "泰国菜", "泰式"},
  {"Vietnamese", "vietnamese", "vietnam", "pho", "banh mi", "越南", "越南菜", "河粉"},
  {"Western", "western", "barat", "steak", "chicken chop", "lamb chop", "fish and chips", "西餐"},
  {"Italian", "italian", "pasta", "spaghetti", "carbonara", "意大利", "意大利面"},
  {"Pizza", "pizza", "披萨", "比萨"},
  {"Burger", "burger", "burgers", "汉堡"},
  {"Fast food", "fast food", "fastfood", "mcd", "mcdonalds", "kfc", "makanan segera", "快餐"},
  {"Middle Eastern", "middle eastern", "arab", "arabic", "turkish", "lebanese", "kebab", "shawarma", "mandi rice", "nasi arab", "阿拉伯", "中东"},
  {"Vegetarian", "vegetarian", "vegan", "veggie", "sayur", "sayuran", "素食", "斋"},
  {"Seafood", "seafood", "makanan laut", "ikan bakar", "海鲜"},
  {"Indonesian", "indonesian", "indonesia", "印尼"},
  {"Cafe", "cafe", "café", "coffee", "brunch", "kopitiam", "咖啡", "咖啡店"},
  {"Dessert", "dessert", "desserts", "cendol", "ais kacang", "bingsu", "ice cream", "aiskrim", "甜品", "甜点", "冰淇淋"},
 };

 // dietary needs — the dataset has no field for these yet, so replies must say so honestly
 private static final String[][] DIETARY = {
  {"Halal", "halal", "muslim friendly", "muslim-friendly", "清真"},
  {"No pork", "no pork", "pork free", "pork-free", "tanpa babi", "tak nak babi", "不要猪肉", "无猪肉"},
  {"Vegetarian", "vegetarian", "vegan", "素食", "吃素"},
 };

 private static final String[] SPICY = {"spicy", "pedas", "hot and spicy", "berapi", "辣", "麻辣", "香辣"};

 /** Canonical cuisine named or implied in free text (longest alias wins), else null. */
 public static String findCuisineInText(String text) { return find(CUISINES, text); }

 /** Dietary need ("Halal", "No pork", "Vegetarian") in free text, else null. */
 public static String findDietaryInText(String text) { return find(DIETARY, text); }

 /** True when the text asks for spicy food (EN/BM/中文). */
 public static boolean mentionsSpicy(String text) {
  if(text==null) return false;
  String n = norm(text);
  for(String s:SPICY) if(matches(n, text, s)) return true;
  return false;
 }

 /** Canonical cuisine for a value typed into a form ("japanese" → "Japanese", "sushi" → "Japanese"); null when unknown. */
 public static String canonicalCuisine(String raw) {
  if(raw==null || raw.isBlank()) return null;
  String k = AreaDirectory.key(raw);
  for(String[] row:CUISINES) for(String a:row) if(AreaDirectory.key(a).equals(k) && !k.isEmpty()) return row[0];
  for(String[] row:CUISINES) for(String a:row) if(a.equals(raw.trim())) return row[0]; // Chinese aliases (key() keeps CJK letters too)
  return null;
 }

 public static boolean isKnownCuisine(String raw) { return canonicalCuisine(raw)!=null; }

 /** A copy of the cuisine table (row = canonical name, then aliases) — used by TasteTagger for taste notes. */
 public static String[][] cuisineRows() {
  String[][] out = new String[CUISINES.length][];
  for(int i=0;i<CUISINES.length;i++) {
   out[i] = new String[CUISINES[i].length];
   for(int j=0;j<CUISINES[i].length;j++) out[i][j] = CUISINES[i][j];
  }
  return out;
 }

 public static String[] allCuisines() {
  String[] out = new String[CUISINES.length];
  for(int i=0;i<CUISINES.length;i++) out[i]=CUISINES[i][0];
  return out;
 }

 /** Short example list for error messages. */
 public static String examples() { return "Malay, Mamak, Chinese, Indian, Japanese, Korean, Thai, Western, Vegetarian"; }

 /** Two cuisines are the same when their canonical names agree (falls back to a case-insensitive compare). */
 public static boolean sameCuisine(String a, String b) {
  if(a==null || b==null) return false;
  String ca = canonicalCuisine(a), cb = canonicalCuisine(b);
  if(ca==null) ca = findCuisineInText(a); // "Sushi bar" → Japanese
  if(cb==null) cb = findCuisineInText(b);
  if(ca!=null && cb!=null) return ca.equals(cb);
  String la = a.toLowerCase(), lb = b.toLowerCase();
  return la.contains(lb) || lb.contains(la);
 }

 // ---------- helpers ----------
 private static String find(String[][] table, String text) {
  if(text==null || text.isBlank()) return null;
  String n = norm(text);
  String best = null; int bestLen = 0;
  for(String[] row:table) for(int i=1;i<row.length;i++) {
   String a = row[i];
   if(a.length()>bestLen && matches(n, text, a)) { best=row[0]; bestLen=a.length(); }
  }
  return best;
 }

 private static boolean matches(String normText, String rawText, String alias) {
  if(isCjk(alias)) return rawText.contains(alias);
  return normText.contains(" "+alias+" ");
 }

 private static boolean isCjk(String s) {
  for(int i=0;i<s.length();i++) if(Character.UnicodeScript.of(s.charAt(i))==Character.UnicodeScript.HAN) return true;
  return false;
 }

 /** " lower case words " with punctuation turned into spaces (so whole-word lookups work). */
 private static String norm(String s) {
  StringBuilder b = new StringBuilder(" ");
  String low = s.toLowerCase();
  for(int i=0;i<low.length();i++) { char c = low.charAt(i); b.append(Character.isLetterOrDigit(c) || c=='é' ? c : ' '); }
  return b.append(' ').toString().replaceAll(" +", " ");
 }
}
