package com.foodnotfound.service;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Checks AI-written trip text against the verified facts, for transport claims the general gate
 * (ReplyComposer.gate: links, RM amounts, group IDs, drivers) does not cover.
 * Every bus number, named line, rail station, minute, kilometre and clock time in the reply must appear in the
 * facts. A plain mode word ("the LRT", "a bus") is fine; a named one ("LRT Bangsar", "T815") must be in the data.
 * Rule-based and explainable: a student can trace why a reply was discarded.
 */
public final class TransportGate {
 private TransportGate() {}

 /** Rapid KL / feeder bus codes such as T789, T815, U83 (letter + 2–4 digits). */
 private static final Pattern BUS_CODE = Pattern.compile("\\b([TtUu]\\d{2,4})\\b");
 /** "bus 780", "route 751". */
 private static final Pattern BUS_NUMBER = Pattern.compile("(?i)\\b(?:bus|route)\\s+(?:no\\.?\\s*)?(\\d{2,4})\\b");
 /** "Kelana Jaya Line", "Kajang Line" — one to three capitalised words before "Line". */
 private static final Pattern NAMED_LINE = Pattern.compile("\\b((?:[A-Z][A-Za-z']+\\s){1,3})Line\\b");
 /** "LRT Universiti", "MRT Phileo Damansara", "KTM Abdullah Hukum", "ETS ..." — a mode followed by a name. */
 private static final Pattern NAMED_STATION = Pattern.compile("\\b(LRT|MRT|KTM|ETS|BRT|ERL|Monorail)\\s+((?:[A-Z][A-Za-z']+\\s?){1,3})");
 private static final Pattern MINUTES = Pattern.compile("(?i)\\b(\\d{1,3})(?:\\s*(?:-|–|to)\\s*(\\d{1,3}))?\\s*(?:min|mins|minutes|minit)\\b");
 private static final Pattern KM = Pattern.compile("(?i)\\b(\\d{1,3}(?:\\.\\d)?)\\s*km\\b");
 private static final Pattern METRES = Pattern.compile("(?i)\\b(\\d{2,4})\\s*(?:m|metres|meters)\\b");
 private static final Pattern CLOCK = Pattern.compile("(?i)\\b(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)\\b");
 /** Words that may follow a mode without naming a station ("the MRT and then", "LRT Line"). */
 private static final Pattern NOT_A_NAME = Pattern.compile("(?i)^(line|station|stations|and|or|then|to|from|or bus|train|trains|ride|is|are|the)\\b.*");

 /**
  * Precondition: reply and facts are not null. Postcondition: null when every transport claim is in the facts,
  * otherwise a short reason naming the first unsupported claim.
  */
 public static String check(String reply, String facts) {
  if(reply == null || facts == null) return "empty";
  String data = facts.toLowerCase(Locale.ROOT);
  String dataClock = facts.toLowerCase(Locale.ROOT).replaceAll("\\s+", "");

  Matcher m = BUS_CODE.matcher(reply);
  while(m.find()) if(!data.contains(m.group(1).toLowerCase(Locale.ROOT))) return "bus not in data: " + m.group(1);
  m = BUS_NUMBER.matcher(reply);
  while(m.find()) if(!hasNumber(data, m.group(1))) return "bus not in data: " + m.group(1);
  m = NAMED_LINE.matcher(reply);
  while(m.find()) {
   String name = (m.group(1) + "Line").toLowerCase(Locale.ROOT).trim();
   String bare = name.replaceFirst("^(the|a|an|take|ride|on|board)\\s+", "");
   if(!data.contains(bare)) return "line not in data: " + m.group().trim();
  }
  m = NAMED_STATION.matcher(reply);
  while(m.find()) {
   String name = m.group(2).trim();
   if(NOT_A_NAME.matcher(name).matches()) continue;
   String first = name.split("\\s+")[0].toLowerCase(Locale.ROOT);
   if(!data.contains(first)) return "station not in data: " + m.group(1) + " " + name;
  }
  m = MINUTES.matcher(reply);
  while(m.find()) for(int g = 1; g <= 2; g++) if(m.group(g) != null && !hasNumber(data, m.group(g))) return "minutes not in data: " + m.group();
  m = KM.matcher(reply);
  while(m.find()) if(!hasNumber(data, m.group(1))) return "distance not in data: " + m.group();
  m = METRES.matcher(reply);
  while(m.find()) if(!hasNumber(data, m.group(1))) return "distance not in data: " + m.group();
  m = CLOCK.matcher(reply);
  while(m.find()) {
   String t = m.group(1) + (m.group(2) == null ? "" : ":" + m.group(2)) + m.group(3).toLowerCase(Locale.ROOT);
   String t0 = m.group(1) + ":00" + m.group(3).toLowerCase(Locale.ROOT);
   if(!dataClock.contains(t) && !(m.group(2) == null && dataClock.contains(t0))) return "time not in data: " + m.group();
  }
  return null;
 }

 /** The number appears in the data as a whole number (not as part of a longer one). */
 static boolean hasNumber(String data, String number) {
  return Pattern.compile("(?<![\\d.])" + Pattern.quote(number) + "(?![\\d]|\\.\\d)").matcher(data).find();
 }
}
