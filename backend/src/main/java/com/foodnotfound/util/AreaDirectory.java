package com.foodnotfound.util;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Known destination areas around UM and UM pickup points (plain arrays, no Collections).
 * #3 "S" no longer matches everything: areas are compared by canonical key, never by substring.
 * #4 longest alias wins, so "Bangsar South" is not "Bangsar" (they are only neighbours, #29).
 * #21/#22 "Mid Valley" = "MidValley" = "mid valley " because key() drops case, spaces and punctuation.
 */
public final class AreaDirectory {
 private AreaDirectory() {}

 // {canonical name, aliases...}; aliases are compared after norm()/key(), so "ss-2"/"SS 2" need no entry
 private static final String[][] AREAS = {
  {"SS2", "ss2", "ss 2 pj"},
  {"SS3", "ss3"},
  {"SS15", "ss15", "ss15 subang"},
  {"SS21", "ss21"},
  {"Section 14", "section 14", "seksyen 14", "sec 14"},
  {"Section 17", "section 17", "seksyen 17", "sec 17"},
  {"PJ Old Town", "pj old town", "old town pj", "pj oldtown", "petaling jaya old town", "old town petaling jaya"},
  {"Jaya One", "jaya one", "jaya 1", "jayaone"},
  {"Bangsar", "bangsar", "bangsar baru", "telawi", "bangsar village", "bangsar shopping centre", "bsc"},
  {"Bangsar South", "bangsar south", "bangsarsouth", "bangsar selatan", "the sphere", "nexus bangsar south"},
  {"Mid Valley", "mid valley", "midvalley", "mid valley megamall", "mid valley city", "mvm", "gardens mall", "the gardens mall"},
  {"Kerinchi", "kerinchi", "kampung kerinchi", "kg kerinchi"},
  {"Pantai Dalam", "pantai dalam", "kampung pantai dalam", "kg pantai dalam"},
  {"Brickfields", "brickfields", "brickfield", "little india"},
  {"KL Sentral", "kl sentral", "klsentral", "kl central", "nu sentral", "stesen sentral"},
  {"Damansara Uptown", "damansara uptown", "uptown damansara", "uptown"},
  {"Damansara Utama", "damansara utama"},
  {"TTDI", "ttdi", "taman tun dr ismail", "taman tun", "tun dr ismail"},
  {"Bukit Bintang", "bukit bintang", "pavilion", "pavilion kl", "lot 10", "jalan alor"},
  {"Taman Paramount", "taman paramount", "paramount"},
  {"Sea Park", "sea park", "seapark", "taman sea"},
  {"Petaling Jaya", "petaling jaya", "pj"},
  {"Kuala Lumpur", "kuala lumpur", "kl", "kl city"},
  {"KLCC", "klcc", "suria klcc", "twin towers"},
  {"Sri Hartamas", "sri hartamas", "hartamas", "desa sri hartamas"},
  {"Mont Kiara", "mont kiara", "montkiara"},
 };

 // #29 neighbour pairs (symmetric). Only these count as NEARBY_AREA.
 private static final String[][] LINKS = {
  {"SS2","SS3"}, {"SS2","SS21"}, {"SS2","Sea Park"}, {"SS2","Taman Paramount"}, {"SS2","Damansara Utama"},
  {"SS3","Sea Park"}, {"SS21","Damansara Uptown"}, {"SS21","Damansara Utama"}, {"SS21","Sea Park"},
  {"Damansara Uptown","Damansara Utama"}, {"Damansara Utama","TTDI"},
  {"Section 14","Section 17"}, {"Section 14","PJ Old Town"}, {"Section 14","Jaya One"},
  {"Section 17","Sea Park"}, {"Section 17","Taman Paramount"}, {"Jaya One","Taman Paramount"},
  {"Taman Paramount","Sea Park"}, {"PJ Old Town","Jaya One"},
  {"Bangsar","Bangsar South"}, {"Bangsar","Mid Valley"}, {"Bangsar","KL Sentral"}, {"Bangsar","Brickfields"},
  {"Bangsar South","Kerinchi"}, {"Bangsar South","Mid Valley"}, {"Bangsar South","Pantai Dalam"},
  {"Kerinchi","Pantai Dalam"}, {"Mid Valley","Brickfields"}, {"Brickfields","KL Sentral"},
  {"TTDI","Sri Hartamas"}, {"Sri Hartamas","Mont Kiara"}, {"Bukit Bintang","KLCC"},
  // the broad city names neighbour their own districts
  {"Petaling Jaya","SS2"}, {"Petaling Jaya","SS3"}, {"Petaling Jaya","SS15"}, {"Petaling Jaya","SS21"},
  {"Petaling Jaya","Section 14"}, {"Petaling Jaya","Section 17"}, {"Petaling Jaya","PJ Old Town"},
  {"Petaling Jaya","Jaya One"}, {"Petaling Jaya","Damansara Uptown"}, {"Petaling Jaya","Damansara Utama"},
  {"Petaling Jaya","Taman Paramount"}, {"Petaling Jaya","Sea Park"},
  {"Kuala Lumpur","Bangsar"}, {"Kuala Lumpur","Bangsar South"}, {"Kuala Lumpur","Mid Valley"},
  {"Kuala Lumpur","Kerinchi"}, {"Kuala Lumpur","Pantai Dalam"}, {"Kuala Lumpur","Brickfields"},
  {"Kuala Lumpur","KL Sentral"}, {"Kuala Lumpur","TTDI"}, {"Kuala Lumpur","Bukit Bintang"},
  {"Kuala Lumpur","KLCC"}, {"Kuala Lumpur","Sri Hartamas"}, {"Kuala Lumpur","Mont Kiara"},
 };

 // v3 cost estimate: APPROXIMATE road distance in km from Universiti Malaya (main campus) to each area.
 // Hand-estimated from typical Google Maps driving routes — good enough for a labelled fare ESTIMATE,
 // never shown as an exact distance. {canonical name, km}; an area missing here gets no estimate (null).
 private static final String[][] KM_FROM_UM = {
  {"SS2","6"}, {"SS3","7"}, {"SS15","13"}, {"SS21","8"}, {"Section 14","5"}, {"Section 17","4"},
  {"PJ Old Town","6"}, {"Jaya One","4"}, {"Bangsar","4"}, {"Bangsar South","3"}, {"Mid Valley","5"},
  {"Kerinchi","3"}, {"Pantai Dalam","4"}, {"Brickfields","6"}, {"KL Sentral","6"}, {"Damansara Uptown","9"},
  {"Damansara Utama","8"}, {"TTDI","9"}, {"Bukit Bintang","10"}, {"Taman Paramount","4"}, {"Sea Park","5"},
  {"Petaling Jaya","6"}, {"Kuala Lumpur","9"}, {"KLCC","11"}, {"Sri Hartamas","9"}, {"Mont Kiara","11"},
 };

 // UM pickup points; KK1–KK13 rows are generated below
 private static final String[][] OTHER_PICKUPS = {
  {"Main Gate", "main gate", "um main gate", "um gate", "pintu utama"},
  {"UM Central", "um central"},
  {"FSKTM", "fsktm", "fcsit", "faculty of computer science"},
  {"Engineering", "engineering", "faculty of engineering", "fakulti kejuruteraan"},
  {"Library", "library", "main library", "um library", "perpustakaan"},
  {"Universiti LRT", "universiti lrt", "um lrt", "lrt universiti", "universiti station"},
  {"PASUM", "pasum"},
  {"API", "api", "akademi pengajian islam", "academy of islamic studies"},
 };
 private static final String[][] PICKUPS = buildPickups();

 // patterns run on norm() text (single spaces, padded), so lookarounds = whole words
 private static final Pattern SS = Pattern.compile("(?<= )ss ?(\\d{1,2})(?= )");
 private static final Pattern SECTION = Pattern.compile("(?<= )(?:section|seksyen|sek|sec) ?(\\d{1,2})(?= )");
 private static final Pattern KK = Pattern.compile("(?<= )(?:kk|kolej kediaman|kolej) ?(\\d{1,2})(?= )");
 private static final Pattern KK_KEY = Pattern.compile("^(?:kk|kolejkediaman|kolej)0*(\\d{1,2})$");
 private static final Pattern SS_KEY = Pattern.compile("^ss0*(\\d{1,2})$");
 private static final Pattern SECTION_KEY = Pattern.compile("^(?:section|seksyen|sek|sec)0*(\\d{1,2})$");
 private static final Pattern SAFE = Pattern.compile("^[\\p{L}\\p{N} \\-'.,&/()]+$");

 // ---------- areas ----------
 /** Lowercase letters/digits only: "Mid Valley" → "midvalley". */
 public static String key(String s) {
  if(s==null) return "";
  StringBuilder b = new StringBuilder();
  String low = s.toLowerCase();
  for(int i=0;i<low.length();i++) { char c = low.charAt(i); if(Character.isLetterOrDigit(c)) b.append(c); }
  return b.toString();
 }

 /** #22 trim + collapse inner spaces. */
 public static String tidy(String s) { return s==null ? "" : s.trim().replaceAll("\\s+", " "); }

 /** #19 letters/digits/space and - ' . , &amp; / ( ) only. */
 public static boolean isSafeText(String s) { return s!=null && SAFE.matcher(s).matches(); }

 /** Canonical display name when raw is/contains a known alias, else a tidy title-case of raw. */
 public static String canonicalName(String raw) {
  String t = tidy(raw);
  if(t.isEmpty()) return t;
  // A ride selected from Mall search keeps the named destination instead of resolving to a district alias.
  if(t.length() > 7 && t.regionMatches(true, t.length() - 7, " (Mall)", 0, 7)) {
   return t.substring(0, t.length() - 7) + " (Mall)";
  }
  String k = key(t);
  for(String[] row:AREAS) for(String a:row) if(key(a).equals(k)) return row[0];
  Matcher ss = SS_KEY.matcher(k);
  if(ss.matches()) return "SS"+Integer.parseInt(ss.group(1));
  Matcher sec = SECTION_KEY.matcher(k);
  if(sec.matches()) return "Section "+Integer.parseInt(sec.group(1));
  String found = findInText(t);
  return found!=null ? found : titleCase(t);
 }

 /** Canonical area mentioned in free text, longest alias wins; null when none. */
 public static String findInText(String text) {
  if(text==null) return null;
  String t = norm(text);
  String best = null; int bestLen = 0, bestPos = Integer.MAX_VALUE;
  for(String[] row:AREAS) for(String a:row) {
   String na = norm(a); int p = t.indexOf(na);
   if(p>=0 && (na.length()>bestLen || (na.length()==bestLen && p<bestPos))) { best=row[0]; bestLen=na.length(); bestPos=p; }
  }
  Matcher m = SS.matcher(t); // SS<n> even when not listed (e.g. SS4)
  while(m.find()) { int len = m.group().length()+2; // +2 = the padding spaces counted in alias lengths
   if(len>bestLen) { best=canonicalName("SS"+m.group(1)); bestLen=len; bestPos=m.start(); } }
  m = SECTION.matcher(t);
  while(m.find()) { int len = m.group().length()+2;
   if(len>bestLen) { best=canonicalName("Section "+m.group(1)); bestLen=len; bestPos=m.start(); } }
  return best;
 }

 /** Same destination ⇔ same canonical key. No substring matching (#3). */
 public static boolean sameArea(String a, String b) {
  String ka = key(canonicalName(a)), kb = key(canonicalName(b));
  return !ka.isEmpty() && ka.equals(kb);
 }

 public static boolean areNeighbours(String a, String b) {
  String ka = key(canonicalName(a)), kb = key(canonicalName(b));
  if(ka.isEmpty() || ka.equals(kb)) return false;
  for(String[] l:LINKS) {
   String x = key(l[0]), y = key(l[1]);
   if((x.equals(ka) && y.equals(kb)) || (x.equals(kb) && y.equals(ka))) return true;
  }
  return false;
 }

 public static String[] neighboursOf(String area) {
  String k = key(canonicalName(area));
  String[] tmp = new String[LINKS.length]; int n=0;
  for(String[] l:LINKS) {
   if(key(l[0]).equals(k)) tmp[n++]=l[1];
   else if(key(l[1]).equals(k)) tmp[n++]=l[0];
  }
  return copy(tmp, n);
 }

 public static String[] allAreaNames() {
  String[] out = new String[AREAS.length];
  for(int i=0;i<AREAS.length;i++) out[i]=AREAS[i][0];
  return out;
 }

 /** Aliases of a canonical area (excluding the name itself); empty when unknown. */
 public static String[] aliasesOf(String area) {
  for(String[] row:AREAS) if(key(row[0]).equals(key(area))) {
   String[] out = new String[row.length-1];
   for(int i=1;i<row.length;i++) out[i-1]=row[i];
   return out;
  }
  return new String[0];
 }

 /** v3: approximate road km from UM for a known area (aliases accepted), null when unknown — an estimate only. */
 public static Double kmFromUM(String area) {
  if(area==null || area.isBlank()) return null;
  String k = key(canonicalName(area));
  for(String[] row:KM_FROM_UM) if(key(row[0]).equals(k)) return Double.valueOf(row[1]);
  return null;
 }

 public static boolean isKnownArea(String raw) {
  String k = key(canonicalName(raw));
  for(String[] row:AREAS) if(key(row[0]).equals(k)) return true;
  return false;
 }

 // ---------- #25 UM pickup points ----------
 public static String[] allPickupPoints() {
  String[] out = new String[PICKUPS.length];
  for(int i=0;i<PICKUPS.length;i++) out[i]=PICKUPS[i][0];
  return out;
 }

 /** "kk 8", "KK-8", "Kolej Kediaman 8" → "KK8"; known aliases → canonical; else tidy title-case. */
 public static String canonicalPickup(String raw) {
  String t = tidy(raw);
  if(t.isEmpty()) return t;
  String k = key(t);
  for(String[] row:PICKUPS) for(String a:row) if(key(a).equals(k)) return row[0];
  Matcher kk = KK_KEY.matcher(k);
  if(kk.matches()) { int n = Integer.parseInt(kk.group(1)); if(n>=1 && n<=13) return "KK"+n; }
  return titleCase(t);
 }

 public static boolean isKnownPickup(String raw) {
  String k = key(canonicalPickup(raw));
  for(String[] row:PICKUPS) if(key(row[0]).equals(k)) return true;
  return false;
 }

 /** Known UM pickup point mentioned in free text (longest alias wins); null when none. */
 public static String findPickupInText(String text) {
  if(text==null) return null;
  String t = norm(text);
  String best = null; int bestLen = 0;
  for(String[] row:PICKUPS) for(String a:row) {
   String na = norm(a);
   if(t.contains(na) && na.length()>bestLen) { best=row[0]; bestLen=na.length(); }
  }
  Matcher m = KK.matcher(t);
  while(m.find()) { int n = Integer.parseInt(m.group(1));
   if(n>=1 && n<=13 && m.group().length()+2>bestLen) { best="KK"+n; bestLen=m.group().length()+2; } }
  return best;
 }

 // ---------- helpers ----------
 /** " lowercase words separated by single spaces " — padded so indexOf() matches whole words only. */
 static String norm(String s) {
  StringBuilder b = new StringBuilder(" ");
  String low = s.toLowerCase();
  for(int i=0;i<low.length();i++) { char c = low.charAt(i); b.append(Character.isLetterOrDigit(c) ? c : ' '); }
  return b.append(' ').toString().replaceAll(" +", " ");
 }

 private static String titleCase(String t) {
  String[] words = t.split(" ");
  StringBuilder b = new StringBuilder();
  for(String w:words) {
   if(b.length()>0) b.append(' ');
   if(!w.isEmpty() && w.equals(w.toLowerCase())) b.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
   else b.append(w);
  }
  return b.toString();
 }

 private static String[][] buildPickups() {
  String[][] out = new String[13+OTHER_PICKUPS.length][];
  for(int i=1;i<=13;i++) out[i-1] = new String[]{"KK"+i, "kk"+i, "kolej kediaman "+i, "kolej "+i};
  for(int i=0;i<OTHER_PICKUPS.length;i++) out[13+i]=OTHER_PICKUPS[i];
  return out;
 }

 private static String[] copy(String[] a, int n) { String[] o = new String[n]; for(int i=0;i<n;i++) o[i]=a[i]; return o; }
}
