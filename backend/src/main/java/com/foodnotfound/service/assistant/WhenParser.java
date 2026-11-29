package com.foodnotfound.service.assistant;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads WHEN from free text in English, Bahasa Melayu and 中文 (rule-based, no AI).
 * #55/#56 an hour 1–11 without am/pm is pm (dining/outing context) unless morning words are used,
 *         and the reply always states that assumption ("7:00 pm — say 7am if you meant morning").
 *         A return time is the first such clock time AFTER the departure ("back by 10" after 7pm = 22:00).
 * #57     digits inside words (SS2, KK8, Section 14), prices, group sizes and durations are masked first,
 *         so they can never be read as a time.
 * #60     "in 3 weeks", "next month" or a date more than 14 days ahead sets tooFar (planning limit).
 */
public final class WhenParser {
 private WhenParser() {}
 public static final int MAX_DAYS_AHEAD = 14;

 public static final class When {
  public LocalDate date; public String dateNote;
  public int hour = -1, minute = 0; public String timeNote;
  public String returnBy, returnNote;
  public boolean tooFar; public String tooFarText;
  public String partOfDay; // morning | afternoon | evening | null
  public boolean hasTime() { return hour>=0; }
 }

 private static final String AMPM = "(am|pm|a\\.m\\.|p\\.m\\.)";
 private static final Pattern[] MASKS = {
  Pattern.compile("\\d{4}-\\d{2}-\\d{2}(?:[t ]\\d{2}:\\d{2}(?::\\d{2})?)?"),
  Pattern.compile("\\b(?:ss|kk|gr|lk)\\s?-?\\d{1,3}\\b"),
  Pattern.compile("\\b(?:section|seksyen|sek|sec|kolej kediaman|kolej|option|group|number|no\\.?|jaya)\\s?\\d{1,2}\\b"),
  Pattern.compile("#\\s?\\d{1,2}"),
  Pattern.compile("(?<![a-z0-9])rm\\s?\\d{1,4}(?:\\.\\d{1,2})?"),
  Pattern.compile("\\b(?:budget|bajet|under|below|max|maximum|bawah|within|less than|not more than)\\s*(?:of\\s*)?(?:rm)?\\s?\\d{1,4}"),
  Pattern.compile("\\d{1,4}\\s*(?:ringgit|bucks|块|元|令吉)"),
  Pattern.compile("\\d{1,2}\\s*(?:of us|people|persons|person|pax|orang|个人|位|friends?|kawan|朋友|members?|seats?)"),
  Pattern.compile("\\b(?:group of|for|with|plus|and|dengan|和)\\s+\\d{1,2}\\b(?!\\s*(?:am|pm|:))"),
  Pattern.compile("\\d{1,3}\\s*(?:minutes?|mins?|min|分钟|hours?|hrs?|小时|jam\\b|km|stars?|★)"),
  Pattern.compile("(?:±|\\+/-|\\+-)\\s?\\d{1,3}"),
  Pattern.compile("\\d+(?:\\.\\d+)?\\s*[+\\-*/x×]\\s*\\d+"),
 };
 private static final Pattern MILITARY = Pattern.compile("(?<![\\d:])(\\d{3,4})\\s?(?:hrs|hours|h)\\b");
 private static final Pattern RETURN = Pattern.compile(
  "(?:back|return|home|balik|pulang)\\b[^0-9]{0,25}?(?:by|before|around|at|sebelum|pukul|jam|latest|by around)\\s*(\\d{1,2})(?:[:.](\\d{2}))?\\s*"+AMPM+"?");
 private static final Pattern RETURN_ZH = Pattern.compile("(\\d{1,2}|[一二两三四五六七八九十]{1,3})\\s*[点點]\\s*(?:前|之前)?\\s*(?:回|返)");
 private static final Pattern T_AMPM = Pattern.compile("(?<![\\d:.])(\\d{1,2})(?:[:.](\\d{2}))?\\s*"+AMPM+"(?![a-z])");
 private static final Pattern T_COLON = Pattern.compile("(?<![\\d.:])(\\d{1,2})[:.](\\d{2})(?![\\d])");
 private static final Pattern T_ZH = Pattern.compile("(\\d{1,2}|[一二两三四五六七八九十]{1,3})\\s*[点點](半)?");
 private static final Pattern T_MALAY = Pattern.compile("\\b(?:jam|pukul|pkl)\\s*(\\d{1,2})(?:[:.](\\d{2}))?(?![\\d])");
 // e2e fix: "esok petang 5", "malam ni 8", "5 petang" — BM puts the part of day next to a bare hour
 private static final Pattern T_MALAY_PART = Pattern.compile(
  "\\b(?:petang|malam|pagi|tengah hari|tengahari)\\s*(?:ni|ini|nanti|esok)?\\s*(?:jam|pukul|pkl)?\\s*(\\d{1,2})(?:[:.](\\d{2}))?(?![\\d])"
  + "|(?<![\\d:.])(\\d{1,2})(?:[:.](\\d{2}))?\\s*(?:petang|malam|pagi)\\b");
 private static final Pattern T_AT =Pattern.compile("\\b(?:at|around|about|by|@|sekitar|lepas|after)\\s+(\\d{1,2})(?![\\d:.])");
 private static final Pattern NOON = Pattern.compile("\\b(noon|midday|tengah hari)\\b|中午");
 private static final Pattern ISO = Pattern.compile("(\\d{4})-(\\d{2})-(\\d{2})(?:[t ](\\d{2}):(\\d{2}))?");
 private static final String MONTHS = "(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec|januari|februari|mac|mei|julai|ogos|oktober|disember)[a-z]*";
 private static final Pattern DAY_MONTH = Pattern.compile("\\b(\\d{1,2})(?:st|nd|rd|th)?\\s+"+MONTHS+"\\b");
 private static final Pattern MONTH_DAY = Pattern.compile("\\b"+MONTHS+"\\s+(\\d{1,2})(?:st|nd|rd|th)?\\b");
 private static final Pattern SLASH = Pattern.compile("(?<![\\d/])(\\d{1,2})/(\\d{1,2})(?![\\d/])");
 private static final Pattern ZH_DATE = Pattern.compile("(\\d{1,2})月(\\d{1,2})[日号號]");
 private static final Pattern IN_N = Pattern.compile(
  "\\b(?:in|dalam)\\s+(\\d{1,2}|a|an|one|two|three|four|five|six|satu|dua|tiga|empat)\\s+(days?|weeks?|months?|hari|minggu|bulan)\\b"
  + "|\\b(\\d{1,2})\\s+(days?|weeks?|hari|minggu)\\s+(?:later|from now|lagi)\\b");
 private static final Pattern IN_N_ZH = Pattern.compile("(\\d{1,2}|[一二两三四五六七八九十])\\s*(天|个星期|星期|周|个月)(?:后|以后|之后)");
 private static final String[][] WEEKDAYS = {
  {"MONDAY","monday","isnin","星期一","周一","礼拜一"}, {"TUESDAY","tuesday","tues","selasa","星期二","周二","礼拜二"},
  {"WEDNESDAY","wednesday","rabu","星期三","周三","礼拜三"}, {"THURSDAY","thursday","thurs","khamis","星期四","周四","礼拜四"},
  {"FRIDAY","friday","fri","jumaat","jumat","星期五","周五","礼拜五"}, {"SATURDAY","saturday","sabtu","星期六","周六","礼拜六"},
  {"SUNDAY","sunday","ahad","星期日","星期天","周日","礼拜天","礼拜日"},
 };
 private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH);

 /**
  * @param knownTime the departure already in the session (HH:mm) — used to place a return time; may be null
  * @param bareNumberIsTime true when the assistant just asked "what time?" so "8" means 8 o'clock
  */
 public static When parse(String text, LocalDateTime now, String knownTime, boolean bareNumberIsTime) {
  When w = new When();
  if(text==null || text.isBlank()) return w;
  String t = " "+text.toLowerCase(Locale.ROOT).replace(' ',' ')+" ";
  w.partOfDay = partOfDay(t);
  readDate(w, t, now);
  Matcher iso = ISO.matcher(t);
  if(iso.find() && iso.group(4)!=null) { w.hour = Integer.parseInt(iso.group(4)); w.minute = Integer.parseInt(iso.group(5)); }
  Matcher mil = MILITARY.matcher(t);
  if(w.hour<0 && mil.find()) {
   int v = Integer.parseInt(mil.group(1));
   if(v/100<=23 && v%100<=59) { w.hour = v/100; w.minute = v%100; }
  }
  t = mask(t, MILITARY);
  for(Pattern p:MASKS) t = mask(t, p);
  // return clause first, then remove it so "back by 10" is never the departure
  int[] ret = null; boolean retExplicit = false;
  Matcher r = RETURN.matcher(t);
  if(r.find()) {
   ret = new int[]{Integer.parseInt(r.group(1)), r.group(2)==null?0:Integer.parseInt(r.group(2))};
   if(r.group(3)!=null) { ret[0] = to24(ret[0], r.group(3).startsWith("p")); retExplicit = true; }
   t = blank(t, r.start(), r.end());
  } else {
   Matcher rz = RETURN_ZH.matcher(t);
   if(rz.find()) { ret = new int[]{zhNumber(rz.group(1)), 0}; t = blank(t, rz.start(), rz.end()); }
  }
  if(w.hour<0) readTime(w, t, bareNumberIsTime);
  if(ret!=null && ret[0]<=23 && ret[1]<=59) resolveReturn(w, ret, retExplicit || ret[0]>=13 || ret[0]==0, knownTime);
  return w;
 }

 private static void readTime(When w, String t, boolean bare) {
  Matcher m = T_AMPM.matcher(t);
  if(m.find()) { set(w, to24(Integer.parseInt(m.group(1)), m.group(3).startsWith("p")), min(m.group(2)), true); return; }
  if(NOON.matcher(t).find()) { set(w, 12, 0, true); return; }
  m = T_COLON.matcher(t);
  if(m.find()) { ambiguous(w, Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2))); return; }
  m = T_ZH.matcher(t);
  if(m.find()) { ambiguous(w, zhNumber(m.group(1)), m.group(2)!=null ? 30 : 0); return; }
  m = T_MALAY.matcher(t);
  if(m.find()) { ambiguous(w, Integer.parseInt(m.group(1)), min(m.group(2))); return; }
  m = T_MALAY_PART.matcher(t);
  if(m.find()) {
   boolean first = m.group(1)!=null;
   ambiguous(w, Integer.parseInt(first ? m.group(1) : m.group(3)), min(first ? m.group(2) : m.group(4)));
   return;
  }
  m = T_AT.matcher(t);
  if(m.find()) { ambiguous(w, Integer.parseInt(m.group(1)), 0); return; }
  if(bare && t.trim().matches("\\d{1,2}")) ambiguous(w, Integer.parseInt(t.trim()), 0);
 }

 /** #56 1–11 (and 12) without am/pm: morning words → am, otherwise pm, and say so. */
 private static void ambiguous(When w, int h, int m) {
  if(h>23 || m>59) return;
  if(h==0 || h>=13) { set(w, h, m, true); return; }
  if("morning".equals(w.partOfDay)) { set(w, h==12 ? 0 : h, m, true); return; }
  set(w, h==12 ? 12 : h+12, m, true);
  if(w.partOfDay==null) w.timeNote = h==12 ? "12:00 pm means noon — say 12am if you meant midnight"
   : clock(w.hour, m)+" — say "+h+(m==0?"":":"+String.format("%02d", m))+"am if you meant morning";
 }

 /** #55 "back by 10" = the first 10 o'clock after the departure. */
 private static void resolveReturn(When w, int[] ret, boolean explicit, String knownTime) {
  int h = ret[0], m = ret[1];
  if(!explicit) {
   int dep = w.hour>=0 ? w.hour*60+w.minute : minutesOf(knownTime);
   int c1 = (h%12)*60+m, c2 = c1+720;
   if(dep<0) h = "morning".equals(w.partOfDay) ? h%12 : (h%12)+12;
   else if(c1>dep) h = h%12;
   else if(c2>dep) h = (h%12)+12;
   else h = h%12; // after midnight
   String why = dep<0 ? "" : " — the first "+ret[0]+" o'clock after your "+clock(dep/60, dep%60)+" departure";
   w.returnNote = "back by "+clock(h, m)+why;
  }
  w.returnBy = String.format("%02d:%02d", h, m);
 }

 private static void readDate(When w, String t, LocalDateTime now) {
  LocalDate today = now.toLocalDate();
  LocalDate d = null; String note = null;
  Matcher m;
  if((m = ISO.matcher(t)).find()) d = safeDate(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)));
  else if((m = DAY_MONTH.matcher(t)).find()) d = upcoming(today, monthOf(m.group(2)), Integer.parseInt(m.group(1)));
  else if((m = MONTH_DAY.matcher(t)).find()) d = upcoming(today, monthOf(m.group(1)), Integer.parseInt(m.group(2)));
  else if((m = ZH_DATE.matcher(t)).find()) d = upcoming(today, Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)));
  else if((m = SLASH.matcher(t)).find()) { d = upcoming(today, Integer.parseInt(m.group(2)), Integer.parseInt(m.group(1))); if(d!=null) note = "read "+m.group().trim()+" as day/month"; }
  else if((m = IN_N.matcher(t)).find()) {
   String num = m.group(1)!=null ? m.group(1) : m.group(3), unit = m.group(2)!=null ? m.group(2) : m.group(4);
   int n = wordNumber(num);
   int days = unit.startsWith("week")||unit.startsWith("minggu") ? n*7 : unit.startsWith("month")||unit.startsWith("bulan") ? n*30 : n;
   d = today.plusDays(days); w.tooFarText = "in "+n+" "+unit;
  } else if((m = IN_N_ZH.matcher(t)).find()) {
   int n = zhNumber(m.group(1)); String unit = m.group(2);
   d = today.plusDays(unit.contains("月") ? n*30L : unit.contains("天") ? n : n*7L); w.tooFarText = m.group();
  } else if(has(t, "next month|bulan depan") || t.contains("下个月") || t.contains("下個月")) {
   w.tooFar = true; w.tooFarText = "next month"; return;
  } else if(has(t, "day after tomorrow|lusa") || t.contains("后天")) d = today.plusDays(2);
  else if(has(t, "tomorrow|tmr|tmrw|tomoro|esok|besok") || t.contains("明天") || t.contains("明晚") || t.contains("明早")) d = today.plusDays(1);
  else if(has(t, "today|tonight|tonite|this evening|this afternoon|this morning|hari ini|malam ni|malam ini|petang ni|petang ini|pagi ni")
   || t.contains("今天") || t.contains("今晚") || t.contains("今早")) d = today;
  else {
   weekdays:
   for(String[] row:WEEKDAYS) for(int i=1;i<row.length;i++) {
    String a = row[i];
    boolean found = isCjk(a) ? t.contains(a) : has(t, a);
    if(!found) continue;
    DayOfWeek dow = DayOfWeek.valueOf(row[0]);
    int delta = (dow.getValue()-today.getDayOfWeek().getValue()+7)%7;
    boolean next = has(t, "next "+a) || has(t, a+" depan") || t.contains("下"+a) || t.contains("下个"+a);
    if(next && delta==0) delta = 7;
    d = today.plusDays(delta);
    if(next) note = "next "+cap(row[0])+" = "+d.format(DAY)+" (say the date if you meant the week after)";
    break weekdays;
   }
  }
  if(d==null) return;
  if(d.isAfter(today.plusDays(MAX_DAYS_AHEAD))) { // #60
   w.tooFar = true;
   if(w.tooFarText==null) w.tooFarText = d.format(DAY);
   w.tooFarText = w.tooFarText+" ("+d.format(DAY)+")";
   return;
  }
  w.tooFarText = null;
  w.date = d; w.dateNote = note;
 }

 // ---------- labels ----------
 /** "Sun 29 Nov, 7:00 pm" (#71 departureLabel). */
 public static String label(LocalDateTime t) { return t.format(DAY)+", "+clock(t.getHour(), t.getMinute()); }
 public static String dayLabel(LocalDate d) { return d.format(DAY); }
 /** "7:00 pm" / "12:30 am". */
 public static String clock(int h, int m) {
  int h12 = h%12==0 ? 12 : h%12;
  return h12+":"+String.format("%02d", m)+(h<12 ? " am" : " pm");
 }
 public static String clock(String hhmm) {
  int v = minutesOf(hhmm);
  return v<0 ? hhmm : clock(v/60, v%60);
 }

 // ---------- helpers ----------
 private static String partOfDay(String t) {
  if(has(t, "morning|pagi|breakfast|sarapan|subuh|this morning") || t.contains("早上") || t.contains("早餐") || t.contains("上午") || t.contains("明早") || t.contains("今早")) return "morning";
  if(has(t, "tonight|tonite|evening|night|dinner|supper|malam|makan malam") || t.contains("晚上") || t.contains("今晚") || t.contains("明晚") || t.contains("晚餐") || t.contains("夜宵")) return "evening";
  if(has(t, "afternoon|lunch|petang|tengah hari|tengahari|makan tengah hari") || t.contains("下午") || t.contains("中午") || t.contains("午餐")) return "afternoon";
  return null;
 }
 private static void set(When w, int h, int m, boolean ok) { if(ok && h>=0 && h<=23 && m>=0 && m<=59) { w.hour = h; w.minute = m; } }
 private static int to24(int h, boolean pm) { h = h%12; return pm ? h+12 : h; }
 private static int min(String s) { return s==null ? 0 : Integer.parseInt(s); }
 static int minutesOf(String hhmm) {
  if(hhmm==null || !hhmm.matches("\\d{1,2}:\\d{2}")) return -1;
  String[] p = hhmm.split(":");
  return Integer.parseInt(p[0])*60+Integer.parseInt(p[1]);
 }
 static boolean has(String t, String alternatives) {
  return Pattern.compile("(?<![\\p{L}\\p{N}])(?:"+alternatives+")(?![\\p{L}\\p{N}])").matcher(t).find();
 }
 private static String mask(String t, Pattern p) {
  Matcher m = p.matcher(t);
  StringBuilder b = new StringBuilder(t);
  while(m.find()) for(int i=m.start();i<m.end();i++) b.setCharAt(i, ' ');
  return b.toString();
 }
 private static String blank(String t, int s, int e) {
  StringBuilder b = new StringBuilder(t);
  for(int i=s;i<e;i++) b.setCharAt(i, ' ');
  return b.toString();
 }
 private static LocalDate safeDate(int y, int mo, int d) {
  try { return LocalDate.of(y, mo, d); } catch(RuntimeException e) { return null; }
 }
 private static LocalDate upcoming(LocalDate today, int month, int day) {
  if(month<1 || month>12) return null;
  LocalDate d = safeDate(today.getYear(), month, day);
  if(d!=null && d.isBefore(today)) d = safeDate(today.getYear()+1, month, day);
  return d;
 }
 private static int monthOf(String s) {
  String[][] names = {{"jan"},{"feb"},{"mar","mac"},{"apr"},{"may","mei"},{"jun"},{"jul"},{"aug","ogos"},{"sep"},{"oct","okt"},{"nov"},{"dec","dis"}};
  for(int i=0;i<names.length;i++) for(String n:names[i]) if(s.startsWith(n)) return i+1;
  return -1;
 }
 private static int wordNumber(String s) {
  String[] words = {"zero","one","two","three","four","five","six"};
  String[] malay = {"kosong","satu","dua","tiga","empat","lima","enam"};
  if(s.equals("a") || s.equals("an")) return 1;
  for(int i=0;i<words.length;i++) if(words[i].equals(s) || malay[i].equals(s)) return i;
  return Integer.parseInt(s);
 }
 static int zhNumber(String s) {
  if(s.matches("\\d+")) return Integer.parseInt(s);
  String digits = "零一二三四五六七八九";
  if(s.equals("两")) return 2;
  if(s.equals("十")) return 10;
  if(s.startsWith("十")) return 10+digits.indexOf(s.charAt(1));
  if(s.length()==1) return digits.indexOf(s.charAt(0));
  return -1;
 }
 private static boolean isCjk(String s) {
  for(int i=0;i<s.length();i++) if(Character.UnicodeScript.of(s.charAt(i))==Character.UnicodeScript.HAN) return true;
  return false;
 }
 private static String cap(String upper) { return upper.charAt(0)+upper.substring(1).toLowerCase(Locale.ROOT); }
}
