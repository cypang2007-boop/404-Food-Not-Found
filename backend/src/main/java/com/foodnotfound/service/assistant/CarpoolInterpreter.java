package com.foodnotfound.service.assistant;

import com.foodnotfound.service.AiHelper;
import com.foodnotfound.service.CarpoolManager;
import com.foodnotfound.util.AreaDirectory;
import com.foodnotfound.util.TimeUtil;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

/**
 * #78 POST /api/ai/interpret-carpool — "Describe your trip" → form prefill. Never creates anything.
 * The AI is asked first when configured; the rule-based SlotExtractor reads the same text. Java then decides:
 * a value the rules read explicitly wins (they handle the picky cases: am/pm, "back by 10", KK8 ≠ RM8),
 * the AI only fills gaps, an AI place name must actually appear in the text, and every field passes the
 * same CarpoolManager validation as the manual form. Every guess is listed in `assumptions`.
 */
@Service
public class CarpoolInterpreter {
 private final AiHelper ai;
 private final CarpoolManager carpools;

 public CarpoolInterpreter(AiHelper ai, CarpoolManager carpools) { this.ai = ai; this.carpools = carpools; }

 public record Result(boolean ok, String destinationArea, String departureDateTime, Integer preferredGroupSize,
                      String pickupPoint, String returnBy, Integer flexBeforeMinutes, Integer flexAfterMinutes,
                      String[] assumptions, boolean manualFallback, String message, String source) {}

 public Result interpret(String text) {
  if(text==null || text.isBlank()) throw new IllegalArgumentException("Describe your trip first, e.g. “Friday 7pm from KK8 to Mid Valley, 3 of us”");
  if(text.length()>500) throw new IllegalArgumentException("Description is too long (max 500 characters)");
  LocalDateTime now = TimeUtil.now();
  SlotExtractor.Extraction x = SlotExtractor.extract(text, now, new Slots(), null);
  String[] notes = new String[12]; int[] nc = {0};
  for(String n:x.notes()) add(notes, nc, n);
  WhenParser.When w = x.when;
  add(notes, nc, w.dateNote); add(notes, nc, w.timeNote); add(notes, nc, w.returnNote);

  String dest = x.destination, pickup = x.pickup, returnBy = w.returnBy;
  Integer size = x.groupSize, before = x.flexBefore, after = x.flexAfter;
  LocalDateTime dep = null;
  if(w.tooFar) add(notes, nc, "I can only plan up to "+WhenParser.MAX_DAYS_AHEAD+" days ahead, and "+w.tooFarText+" is further than that");
  else if(w.hasTime()) {
   LocalDate day = w.date;
   if(day==null) {
    boolean tomorrow = now.toLocalDate().atTime(w.hour, w.minute).isBefore(now.plusMinutes(carpools.getMinLeadMinutes()));
    day = tomorrow ? now.toLocalDate().plusDays(1) : now.toLocalDate();
    add(notes, nc, "no day given, so I took "+(tomorrow ? "tomorrow" : "today")+" ("+WhenParser.dayLabel(day)+")");
   }
   dep = day.atTime(LocalTime.of(w.hour, w.minute));
  } else if(w.date!=null) add(notes, nc, "I found the day but not the time — please pick a time");

  // AI first when configured; rules win on conflict, AI fills gaps (Java decides)
  String source = "rules";
  boolean aiTried = ai!=null && ai.isEnabled(), aiOk = false;
  if(aiTried) {
   AiHelper.Interpretation a = ai.interpretCarpool(text);
   if(a.ok()) {
    aiOk = true; source = "ai+rules";
    if(dest==null && a.destinationArea()!=null && mentioned(text, a.destinationArea())) { dest = a.destinationArea(); add(notes, nc, "AI read the destination as "+dest); }
    if(dep==null && !w.tooFar && a.departureDateTime()!=null) {
     try { dep = CarpoolManager.parseDeparture(a.departureDateTime()); add(notes, nc, "AI read the time as "+WhenParser.label(dep)); } catch(IllegalArgumentException ignored) {}
    }
    if(size==null && a.preferredGroupSize()!=null) size = a.preferredGroupSize();
    if(pickup==null && a.pickupPoint()!=null && plausiblePickup(text, a.pickupPoint())) pickup = a.pickupPoint();
    if(returnBy==null && a.returnBy()!=null) { returnBy = a.returnBy(); add(notes, nc, "AI read the return time as "+returnBy); }
    if(before==null) before = a.flexBeforeMinutes();
    if(after==null) after = a.flexAfterMinutes();
   }
  }

  // the same Java validation as the manual form
  if(dest!=null) try { dest = CarpoolManager.cleanArea(dest); } catch(IllegalArgumentException e) { add(notes, nc, e.getMessage()); dest = null; }
  String iso = null;
  if(dep!=null) try { iso = TimeUtil.minutes(carpools.validateDeparture(TimeUtil.minutes(dep))); }
   catch(IllegalArgumentException e) { add(notes, nc, WhenParser.label(dep)+": "+e.getMessage()); }
  if(size!=null) try { CarpoolManager.validateSize(size); } catch(IllegalArgumentException e) { add(notes, nc, e.getMessage()); size = null; }
  if(pickup!=null) try { pickup = CarpoolManager.cleanPickup(pickup); } catch(IllegalArgumentException e) { add(notes, nc, e.getMessage()); pickup = null; }
  if(returnBy!=null) try { returnBy = CarpoolManager.cleanReturnBy(returnBy); } catch(IllegalArgumentException e) { add(notes, nc, e.getMessage()); returnBy = null; }
  if(before!=null && (before<0 || before>120)) before = null;
  if(after!=null && (after<0 || after>120)) after = null;

  boolean ok = dest!=null || iso!=null;
  String how = aiOk ? "Read by AI and the built-in rules, checked by Java."
   : aiTried ? "Read by the built-in rules (AI was unavailable), checked by Java." : "Read by the built-in rules, checked by Java.";
  String message = ok ? "Check these details, then press “Find ride-buddies”. Nothing has been created. "+how
   : "I couldn't find a destination or a valid time — please fill in the form yourself.";
  String[] assumptions = new String[nc[0]];
  for(int i=0;i<nc[0];i++) assumptions[i] = notes[i];
  return new Result(ok, dest, iso, size, pickup, returnBy, before, after, assumptions, !ok, message, source);
 }

 /** The AI's place must really be in the student's text (no invented destinations). */
 private static boolean mentioned(String text, String place) {
  String found = AreaDirectory.findInText(text);
  if(found!=null) return AreaDirectory.sameArea(found, place);
  String k = AreaDirectory.key(place);
  return k.length()>=2 && AreaDirectory.key(text).contains(k);
 }

 /** #8 an AI pickup must appear in the text and must not be a verb like "riding". */
 private static boolean plausiblePickup(String text, String pickup) {
  String k = AreaDirectory.key(pickup);
  return k.length()>=2 && !k.endsWith("ing") && AreaDirectory.key(text).contains(k);
 }

 private static void add(String[] notes, int[] count, String n) {
  if(n==null || n.isBlank() || count[0]>=notes.length) return;
  for(int i=0;i<count[0];i++) if(notes[i].equals(n)) return;
  notes[count[0]++] = n;
 }
}
