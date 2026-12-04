package com.foodnotfound.service.assistant;

import com.foodnotfound.model.CarpoolGroup;
import com.foodnotfound.service.CarpoolManager;
import com.foodnotfound.service.RideHistory;
import com.foodnotfound.util.AreaDirectory;
import com.foodnotfound.util.TimeUtil;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Locale;

/**
 * AI plan B/C: the personal touches, all computed in Java from StudentContext (never guessed by the AI).
 * - "the usual" / "same as last time" become a normal ride search to that place ("anyone riding to SS2 today 7pm").
 * - "somewhere new" asks the food search to skip places the student saved or rode to.
 * - The greeting knows the time of day, the student's name, their habit and how many rides go there today.
 */
public final class PersonalSpecialist {
 private PersonalSpecialist() {}

 /** Outcome of expand(): the text to search with (null = not a personal shortcut) and the line that explains it. */
 public record Expansion(String text, String lead) {}

 static boolean isUsual(String raw) {
  String t = " "+raw.toLowerCase(Locale.ROOT)+" ";
  return IntentRouter.has(t, "the usual|my usual|as usual|usual place|macam biasa|yang biasa|tempat biasa")
   || raw.contains("老样子") || raw.contains("照旧") || raw.contains("老地方");
 }

 static boolean isSameAsLast(String raw) {
  String t = " "+raw.toLowerCase(Locale.ROOT)+" ";
  return IntentRouter.has(t, "same as last time|like last time|same place as last time|same as before|last time's place|macam hari tu|macam last time|sama macam hari tu")
   || raw.contains("跟上次一样") || raw.contains("和上次一样") || raw.contains("上次那");
 }

 /** "somewhere new", "something new", "a new place", "tempat baru", "没去过的". */
 public static boolean wantsNew(String raw) {
  String t = " "+raw.toLowerCase(Locale.ROOT)+" ";
  return IntentRouter.has(t, "somewhere new|something new|someplace new|a new place|new places?|haven't tried|never tried|tempat baru|belum pernah cuba")
   || raw.contains("没去过") || raw.contains("新的地方") || raw.contains("没吃过");
 }

 /**
  * "the usual" → "anyone riding to SS2 today 7pm" (or tomorrow when that hour has passed).
  * Precondition: raw is the student's message. Postcondition: null when it is no shortcut; an Expansion with
  * text null when it is one but the app doesn't know enough yet (the lead then says so honestly).
  */
 public static Expansion expand(String raw, StudentContext me, LocalDateTime now, CarpoolManager carpools) {
  boolean usual = isUsual(raw), last = !usual && isSameAsLast(raw);
  if(!usual && !last) return null;
  if(me==null) return new Expansion(null, "Sign in and take a ride or two with the app, and I'll learn your usual.");
  if(!me.personalise) return new Expansion(null, "Personalising is off in Settings, so I don't look at your past rides. Tell me where and when instead, e.g. \"SS2 tonight 7pm\".");
  String area; int hour;
  if(usual) {
   if(me.usualArea==null) return new Expansion(null, me.rideCount()==0
    ? "I don't know your usual yet: you haven't taken a ride with the app. Where would you like to go?"
    : "You haven't been anywhere twice yet, so there's no usual. Where would you like to go?");
   area = me.usualArea; hour = me.usualHour;
  } else {
   RideHistory.Entry e = me.lastRide();
   if(e==null) return new Expansion(null, "I don't have a last ride for you yet. Where would you like to go?");
   area = e.area();
   hour = e.when()==null ? -1 : e.when().getHour();
  }
  boolean today = hour<0 || now.getHour()<hour;
  String when = hour<0 ? "tonight" : (today ? "today " : "tomorrow ")+StudentContext.hourWords(hour);
  String lead = usual ? "Your usual: "+me.habit()+"." : "Same as last time: "+lastWords(me.lastRide())+".";
  // already going there that day? Then say so (the ride search hides rides the student is in)
  CarpoolGroup mine = myRideTo(carpools, me, area, today ? now.toLocalDate() : now.toLocalDate().plusDays(1), now);
  if(mine!=null) return new Expansion(null, lead+" You're already in "+rideWords(mine, now)
   +". Open it under Your trips in Rides to chat with the group.");
  return new Expansion("anyone riding to "+area+" "+when, lead);
 }

 /** The reply starts with the shortcut's explanation; the AI is told the same line as a fact. */
 public static Draft withLead(Draft d, String lead) {
  if(d==null || lead==null) return d;
  d.fallback = lead+"\n"+d.fallback;
  if(d.data!=null) d.data = "PERSONAL SHORTCUT (say this first): "+lead+"\n"+d.data;
  return d;
 }

 /** A shortcut the app can't fill yet: just the honest line. */
 public static Draft leadOnly(String lead) {
  Draft d = Draft.text(lead);
  d.suggestions = new String[]{"Who's going out tonight?", "Something spicy under RM15"};
  return d;
 }

 private static String lastWords(RideHistory.Entry e) {
  String place = e.restaurantName()!=null ? e.restaurantName()+" in "+e.area() : e.area();
  return e.when()==null ? place : place+", "+StudentContext.dayName(e.when().getDayOfWeek())+" around "+StudentContext.hourWords(e.when().getHour());
 }

 /** "Morning" / "Afternoon" / "Evening" / "Late night" by Malaysia time. */
 static String partOfDay(int hour) {
  return hour>=5 && hour<12 ? "Morning" : hour<17 && hour>=12 ? "Afternoon" : hour>=17 && hour<22 ? "Evening" : "Late night";
 }

 /** "breakfast" / "lunch" / "a tea-time snack" / "dinner" / "supper" by Malaysia time. */
 static String meal(int hour) {
  return hour>=6 && hour<11 ? "breakfast" : hour>=11 && hour<15 ? "lunch" : hour>=15 && hour<17 ? "a tea-time snack" : hour>=17 && hour<22 ? "dinner" : "supper";
 }

 /** Open rides to this area that leave later today. */
 static int ridesTodayTo(CarpoolManager carpools, String area, LocalDateTime now) {
  if(carpools==null || area==null) return 0;
  int n = 0;
  for(CarpoolGroup g : carpools.getOpenGroups()) {
   LocalDateTime dep = TimeUtil.parseOrNull(g.getDepartureDateTime());
   if(dep!=null && AreaDirectory.sameArea(area, g.getDestinationArea()) && dep.toLocalDate().equals(now.toLocalDate()) && dep.isAfter(now)) n++;
  }
  return n;
 }

 /** The student's own open ride to this area on this day that hasn't left yet, or null. */
 static CarpoolGroup myRideTo(CarpoolManager carpools, StudentContext me, String area, LocalDate day, LocalDateTime now) {
  if(carpools==null || me==null || me.studentId==null || area==null) return null;
  for(CarpoolGroup g : carpools.getOpenGroups()) {
   LocalDateTime dep = TimeUtil.parseOrNull(g.getDepartureDateTime());
   if(dep!=null && g.isMember(me.studentId) && AreaDirectory.sameArea(area, g.getDestinationArea())
      && dep.toLocalDate().equals(day) && dep.isAfter(now)) return g;
  }
  return null;
 }

 /** "the 7:30 pm ride to SS2 tonight" / "the 7:00 pm ride to SS2 tomorrow" */
 static String rideWords(CarpoolGroup g, LocalDateTime now) {
  LocalDateTime dep = TimeUtil.parseOrNull(g.getDepartureDateTime());
  String day = dep.toLocalDate().equals(now.toLocalDate()) ? (dep.getHour()>=17 ? "tonight" : "today")
   : dep.toLocalDate().equals(now.toLocalDate().plusDays(1)) ? "tomorrow" : WhenParser.dayLabel(dep.toLocalDate());
  return "the "+WhenParser.clock(dep.getHour(), dep.getMinute())+" ride to "+g.getDestinationArea()+" "+day;
 }

 /**
  * The personal first lines of a greeting, e.g. "Evening, Wei! Friday again: you often go to SS2 around 7pm,
  * and 2 rides are going there later today." Null for a guest. Only facts from StudentContext and the ride board.
  */
 static String greetingLine(StudentContext me, CarpoolManager carpools, LocalDateTime now) {
  if(me==null) return null;
  StringBuilder b = new StringBuilder(partOfDay(now.getHour())).append(me.name!=null ? ", "+me.name+"!" : "!");
  if(me.usualArea!=null) {
   boolean today = me.usualDay!=null && me.usualDay==now.getDayOfWeek();
   b.append(today ? " "+StudentContext.dayName(now.getDayOfWeek())+" again: you often go to " : " You often go to ").append(me.usualArea);
   if(me.usualHour>=0) b.append(" around ").append(StudentContext.hourWords(me.usualHour));
   CarpoolGroup mine = myRideTo(carpools, me, me.usualArea, now.toLocalDate(), now);
   int rides = ridesTodayTo(carpools, me.usualArea, now);
   b.append(mine!=null ? ", and you're in "+rideWords(mine, now)+"."
    : rides==0 ? "." : ", and "+(rides==1 ? "1 ride is" : rides+" rides are")+" going there later today.");
  }
  b.append(" Hungry for ").append(meal(now.getHour())).append(me.residence!=null ? " near "+me.residence+"?" : "?");
  return b.toString();
 }

 /**
  * B5: the Rides page card. Only when it is useful: rides are going to the usual area later today, or today is the
  * usual day. Null otherwise (a card every visit would be noise).
  */
 public static String nudge(StudentContext me, CarpoolManager carpools, LocalDateTime now) {
  if(me==null || !me.personalise || me.usualArea==null) return null;
  if(myRideTo(carpools, me, me.usualArea, now.toLocalDate(), now)!=null) return null; // already going: Your trips shows it
  int rides = ridesTodayTo(carpools, me.usualArea, now);
  boolean today = me.usualDay!=null && me.usualDay==now.getDayOfWeek();
  String hi = me.name!=null ? me.name+", " : "";
  if(rides>0) return hi+(today ? StudentContext.dayName(now.getDayOfWeek())+" again! " : "")
   +(rides==1 ? "1 ride is" : rides+" rides are")+" going to "+me.usualArea+" later today. Want to join one?";
  if(today && (me.usualHour<0 || now.getHour()<me.usualHour))
   return hi+"it's "+StudentContext.dayName(now.getDayOfWeek())+": you usually go to "+me.usualArea
    +(me.usualHour>=0 ? " around "+StudentContext.hourWords(me.usualHour) : "")+". No ride is going yet. Start one and others can join.";
  return null;
 }

 /** C: chips that fit this student ("My usual: SS2 7pm", "Somewhere new"); null when nothing personal is known. */
 static String[] greetingChips(StudentContext me) {
  if(me==null || !me.personalise) return null;
  if(me.usualArea!=null) return new String[]{"The usual", "Somewhere new", "Who's going out tonight?"};
  if(me.rideCount()>0) return new String[]{"Same as last time", "Somewhere new", "Who's going out tonight?"};
  return null;
 }
}
