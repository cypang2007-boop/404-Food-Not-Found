package com.foodnotfound.util;
import java.util.regex.Pattern;

/**
 * Local, rule-based chat checks — #16/#40 no external AI call, runs inside send().
 * #15 personal-info detection (phone / IC / email / bank-like numbers) and
 * #20/#75 multilingual flagging (EN / BM / 中文 insults and scam phrases). Flag-only: never blocks.
 */
public final class ChatRules {
 private ChatRules() {}

 private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
 // 12-digit MyKad, e.g. 010203-14-5678 or 010203145678
 private static final Pattern IC = Pattern.compile("(?<!\\d)\\d{6}[ -]?\\d{2}[ -]?\\d{4}(?!\\d)");
 // mobile 012-3456789 / 011-12345678 / +60123456789 and landline 03-1234 5678
 private static final Pattern PHONE = Pattern.compile(
  "(?<![\\d+])(?:\\+?6?0)(?:1\\d|[3-9]\\d?)[ -]*\\d{3,4}[ -]*\\d{4}(?!\\d)");
 // any 10+ digit run (spaces/dashes allowed between digits) — bank accounts, card numbers
 private static final Pattern LONG_DIGITS = Pattern.compile("(?<!\\d)\\d(?:[ -]?\\d){9,}(?!\\d)");

 /** Kind of personal info found ("phone number", "IC number", "email address", "bank account number") or null. */
 public static String personalInfoKind(String text) {
  if(text==null) return null;
  if(EMAIL.matcher(text).find()) return "an email address";
  if(IC.matcher(text).find()) return "an IC number";
  if(PHONE.matcher(text).find()) return "a phone number";
  if(LONG_DIGITS.matcher(text).find()) return "a bank account or card number";
  return null;
 }

 // whole-word lists (EN + BM); matched on letters-only normalised text
 private static final String[] INSULT_WORDS = {
  "idiot","stupid","moron","dumb","dumbass","fuck","fucking","fck","fk","shit","bitch","bastard","asshole",
  "retard","retarded","loser","stfu","wtf","kill you","go die",
  "bodoh","bangang","babi","sial","celaka","pukimak","puki","lancau","bengap","bongok","haram jadah",
  "anjing","sundal","pantat","kepala bapak","mampus","bodo"
 };
 // substring lists for Chinese (no spaces between words)
 private static final String[] INSULT_ZH = {"傻逼","傻b","傻瓜","笨蛋","白痴","去死","他妈","你妈","操你","王八蛋","滚开","贱人","废物"};
 private static final String[] SCAM_PHRASES = {
  "send me your bank","your bank account","bank account number","bank details","bank in first","transfer first",
  "pay first","deposit first","pay me first","send money","tac number","tac code","your tac","otp code","your otp",
  "your password","your pin","click this link","free money","double your money","crypto investment",
  "hantar akaun bank","nombor akaun","bank in dulu","bayar dulu","transfer dulu","kod tac",
  "银行账号","银行卡","先转账","先付款","验证码","转账给我"
 };

 /** Flag reasons for a message (empty array when clean): "harassment" and/or "scam". */
 public static String[] flagReasons(String text) {
  if(text==null) return new String[0];
  String words = " "+text.toLowerCase().replaceAll("[^\\p{L}\\p{N}]+", " ").trim()+" ";
  boolean insult=false, scam=false;
  for(String w:INSULT_WORDS) if(words.contains(" "+w+" ")) { insult=true; break; }
  if(!insult) for(String z:INSULT_ZH) if(text.contains(z)) { insult=true; break; }
  for(String p:SCAM_PHRASES) {
   if(words.contains(" "+p+" ") || text.contains(p)) { scam=true; break; }
  }
  String[] out = new String[(insult?1:0)+(scam?1:0)]; int n=0;
  if(insult) out[n++]="harassment";
  if(scam) out[n++]="scam";
  return out;
 }
}
