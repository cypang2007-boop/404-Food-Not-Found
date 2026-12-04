package com.foodnotfound.service.assistant;

import com.foodnotfound.util.AreaDirectory;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

/**
 * Everything one turn needs: the session, the message, what the SlotExtractor read, "now" (always
 * TimeUtil.now(), Malaysia time) and the assumptions Java made. Assumptions are appended to every
 * reply by Java itself, so they are always stated (#55/#56/#58) even when the AI writes the text.
 */
public class TurnContext {
 final ConversationSession session;
 final String text;
 final SlotExtractor.Extraction x;
 final LocalDateTime now;
 final int minLeadMinutes;
 String tooFar;                      // #60 set when the user asked beyond the 14-day limit
 private static final java.util.regex.Pattern SHIFT = java.util.regex.Pattern.compile(
  "(?i)^\\s*(?:try|maybe|what about|how about|ok|okay|cuba|kalau)?\\s*(\\d{1,3})\\s*(?:min|mins|minutes?|minit)\\s+(later|earlier|lewat|awal)\\s*[?.!]*\\s*$");
 // final polish: the 中文 chip "晚 30 分钟" (later) / "早 30 分钟" (earlier)
 private static final java.util.regex.Pattern SHIFT_ZH = java.util.regex.Pattern.compile("^\\s*(晚|推迟|早|提前)\\s*(\\d{1,3})\\s*分钟\\s*[？?。！!]*\\s*$");
 private final String[] notes = new String[10];
 private int noteCount = 0;

 TurnContext(ConversationSession session, String text, SlotExtractor.Extraction x, LocalDateTime now, int minLeadMinutes) {
  this.session = session; this.text = text; this.x = x; this.now = now; this.minLeadMinutes = minLeadMinutes;
 }

 /** AI plan B: what the app knows about the signed-in student (null for guests and plain tests). */
 StudentContext me;
 public void setMe(StudentContext me) { this.me = me; }

 Slots slots() { return session.slots; }
 String userId() { return session.studentId; }
 boolean signedIn() { return session.studentId!=null; }

 void note(String n) {
  if(n==null || n.isBlank()) return;
  for(int i=0;i<noteCount;i++) if(notes[i].equals(n)) return;
  if(noteCount<notes.length) notes[noteCount++] = n;
 }

 /** "(Assumed: 7:00 pm — say 7am if you meant morning; …)" or "" when Java assumed nothing. */
 String notesText() {
  if(noteCount==0) return "";
  // e2e fix: a correction the student made is a change, not an assumption — label them separately
  StringBuilder changed = new StringBuilder(), assumed = new StringBuilder();
  for(int i=0;i<noteCount;i++) {
   boolean isChange = notes[i].startsWith("changed ");
   StringBuilder b = isChange ? changed : assumed;
   b.append(b.length()==0?"":"; ").append(isChange ? notes[i].substring(8) : notes[i]);
  }
  String out = "";
  if(changed.length()>0) out += "\n\n(Changed: "+changed+")";
  if(assumed.length()>0) out += (out.isEmpty()?"\n\n":"\n")+"(Assumed: "+assumed+")";
  return out;
 }

 /**
  * #52 every value stated in THIS message overwrites the old slot (corrections and new times win),
  * and a change is announced ("destination SS2 → Bangsar").
  */
 void applyExtraction() {
  Slots s = session.slots;
  WhenParser.When w = x.when;
  // v3 "Try 30 min later" chip: move the trip time itself (the extractor would read it as flexibility,
  // which is already ±30 by default, so the search would not change at all)
  java.util.regex.Matcher shift = SHIFT.matcher(text), zh = SHIFT_ZH.matcher(text);
  boolean en = shift.matches(), cn = !en && zh.matches();
  if((en || cn) && s.get("time")!=null && !w.hasTime()) {
   LocalDateTime cur = departure();
   int mins = Integer.parseInt(en ? shift.group(1) : zh.group(2));
   boolean later = en ? shift.group(2).matches("(?i)later|lewat") : zh.group(1).matches("晚|推迟");
   if(mins>=5 && mins<=360) {
    LocalDateTime next = later ? cur.plusMinutes(mins) : cur.minusMinutes(mins);
    String newTime = String.format("%02d:%02d", next.getHour(), next.getMinute());
    note("changed time: "+WhenParser.clock(s.get("time"))+" → "+WhenParser.clock(newTime));
    s.put("time", newTime);
    s.put("date", next.toLocalDate().toString());
    x.flexAfter = null; x.flexBefore = null;
   }
  }
  // a fresh trip ("from KK8 to SS2 next friday 7pm") does not inherit the last trip's pickup, return time,
  // flexibility or group size; a correction ("make it bangsar", "what about 8pm") keeps them
  if(x.destination!=null && (w.date!=null || w.hasTime()) && !x.correction) {
   String[] tripOnly = {"pickup","returnBy","flexBefore","flexAfter","groupSize","returnTo"};
   for(String k:tripOnly) s.clear(k);
   if(w.date==null) s.clear("date"); // a new time without a day → today/tomorrow is worked out again
   if(!w.hasTime()) s.clear("time"); // a new day without a time → ask, don't reuse the old trip's time
  }
  if(x.destination!=null) {
   String old = s.put("destination", x.destination);
   if(old!=null && !AreaDirectory.sameArea(old, x.destination)) note("changed destination: "+old+" → "+x.destination);
  }
  if(x.pickup!=null) s.put("pickup", x.pickup);
  if(x.returnTo!=null) s.put("returnTo", x.returnTo);
  if(x.groupSize!=null) s.put("groupSize", String.valueOf(x.groupSize));
  if(x.flexBefore!=null) s.put("flexBefore", String.valueOf(x.flexBefore));
  if(x.flexAfter!=null) s.put("flexAfter", String.valueOf(x.flexAfter));
  if(x.maxBudget!=null) s.put("maxBudget", String.valueOf(x.maxBudget));
  if(x.cuisine!=null) s.put("cuisine", x.cuisine);
  if(x.dietary!=null) s.put("dietary", x.dietary);
  if(x.spicy) s.put("spicy", "yes");
  if(w.tooFar) tooFar = w.tooFarText;
  if(w.date!=null) s.put("date", w.date.toString());
  if(w.hasTime()) {
   String newTime = String.format("%02d:%02d", w.hour, w.minute);
   String old = s.put("time", newTime);
   if(old!=null && !old.equals(newTime)) note("changed time: "+WhenParser.clock(old)+" → "+WhenParser.clock(newTime));
  }
  if(w.returnBy!=null) s.put("returnBy", w.returnBy);
  note(w.dateNote); note(w.timeNote); note(w.returnNote);
  for(String n:x.notes()) note(n);
 }

 /** The departure from the slots; a time without a day becomes today, or tomorrow if today's has passed. */
 LocalDateTime departure() {
  Slots s = session.slots;
  String time = s.get("time");
  if(time==null) return null;
  LocalTime t = LocalTime.parse(time);
  if(s.get("date")==null) {
   LocalDate today = now.toLocalDate();
   boolean tomorrow = today.atTime(t).isBefore(now.plusMinutes(minLeadMinutes));
   LocalDate d = tomorrow ? today.plusDays(1) : today;
   s.put("date", d.toString());
   note("no day given, so I took "+(tomorrow ? "tomorrow" : "today")+" ("+WhenParser.dayLabel(d)+")");
  }
  return LocalDate.parse(s.get("date")).atTime(t);
 }
}
