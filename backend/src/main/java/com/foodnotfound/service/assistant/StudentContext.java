package com.foodnotfound.service.assistant;

import com.foodnotfound.service.AuthManager;
import com.foodnotfound.service.PreferenceManager;
import com.foodnotfound.service.ProfileStore;
import com.foodnotfound.service.RideHistory;
import com.foodnotfound.util.AreaDirectory;

import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.time.format.TextStyle;
import java.util.Locale;

/**
 * AI plan B "it knows me": what the app already knows about ONE signed-in student, each fact with where it
 * came from. Only things the student gave the app: their name and residence (Settings), saved restaurants
 * (Save in Food) and the rides they took (RideHistory). Ride history and saved places are left out when the
 * student turned "Use my history to personalise" off in Settings. Guests have no context at all.
 * Java computes the habits ("SS2, usually Friday around 7pm"); the AI only ever sees these labelled facts.
 * #96 plain arrays and counters.
 */
public final class StudentContext {
 /** The signed-in student (used by Java to find their own rides; never given to the AI). */
 public final String studentId;
 /** First word of the display name ("Wei Bin" → "Wei"), or null. */
 public final String name;
 /** Residence from Settings ("KK8"), or null. */
 public final String residence;
 /** True unless the student switched personalising off. */
 public final boolean personalise;
 /** Saved restaurants (ids and names, same order). */
 final String[] savedIds, savedNames;
 /** Rides taken, newest first (empty when personalising is off). */
 final RideHistory.Entry[] rides;
 /** The area gone to most (at least twice), how often, the usual weekday (null) and hour (-1). */
 public final String usualArea;
 public final int usualAreaCount;
 public final DayOfWeek usualDay;
 public final int usualHour;

 private StudentContext(String studentId, String name, String residence, boolean personalise, String[] savedIds, String[] savedNames,
                        RideHistory.Entry[] rides) {
  this.studentId = studentId; this.name = name; this.residence = residence; this.personalise = personalise;
  this.savedIds = savedIds; this.savedNames = savedNames; this.rides = rides;
  // the habit: the most frequent area (twice or more), then the most frequent weekday and hour of those rides
  String[] areas = new String[rides.length]; int[] counts = new int[rides.length]; int n = 0;
  for(RideHistory.Entry e : rides) {
   if(e.area()==null || e.area().isBlank()) continue;
   int k = -1;
   for(int i=0;i<n;i++) if(AreaDirectory.sameArea(areas[i], e.area())) k = i; // "SS 2" and "SS2" are one place
   if(k<0) { areas[n] = AreaDirectory.canonicalName(e.area()); counts[n] = 1; n++; } else counts[k]++;
  }
  int best = -1;
  for(int i=0;i<n;i++) if(counts[i]>=2 && (best<0 || counts[i]>counts[best])) best = i; // ties: the most recent (listed first)
  this.usualArea = best<0 ? null : areas[best];
  this.usualAreaCount = best<0 ? 0 : counts[best];
  int[] days = new int[8], hours = new int[24];
  if(usualArea!=null) for(RideHistory.Entry e : rides) {
   LocalDateTime t = e.when();
   if(t==null || !AreaDirectory.sameArea(usualArea, e.area())) continue;
   days[t.getDayOfWeek().getValue()]++;
   hours[t.getHour()]++;
  }
  int bd = 0, bh = -1;
  for(int d=1;d<=7;d++) if(days[d]>=2 && (bd==0 || days[d]>days[bd])) bd = d;
  for(int h=0;h<24;h++) if(hours[h]>0 && (bh<0 || hours[h]>hours[bh])) bh = h;
  this.usualDay = bd==0 ? null : DayOfWeek.of(bd);
  this.usualHour = bh;
 }

 /**
  * The context for this student, or null for a guest. Any source may be null (tests); it is simply skipped.
  * Precondition: studentId is the signed-in student. Postcondition: facts only from that student's own data.
  */
 public static StudentContext build(String studentId, AuthManager auth, ProfileStore profiles, PreferenceManager prefs, RideHistory history) {
  if(studentId==null) return null;
  String display = auth==null ? "" : auth.displayNameOf(studentId);
  String name = display==null || display.isBlank() ? null : display.trim().split("\\s+")[0];
  String residence = profiles==null ? "" : profiles.get(studentId, "residence");
  boolean personalise = profiles==null || profiles.personalises(studentId);
  String[] ids = new String[0], names = new String[0];
  if(personalise && prefs!=null) {
   PreferenceManager.Item[] favs = prefs.summary(studentId).favourites;
   ids = new String[favs.length]; names = new String[favs.length];
   for(int i=0;i<favs.length;i++) {
    String rid = favs[i].value();
    if(rid.startsWith("restaurant:")) rid = rid.substring(11);
    else if(rid.startsWith("favourite:")) rid = rid.substring(10);
    ids[i] = rid; names[i] = favs[i].label();
   }
  }
  RideHistory.Entry[] rides = personalise && history!=null ? history.forStudent(studentId) : new RideHistory.Entry[0];
  return new StudentContext(studentId, name, residence==null || residence.isBlank() ? null : residence.trim(), personalise, ids, names, rides);
 }

 /** True when the student saved this restaurant. */
 public boolean saved(String restaurantId) {
  if(restaurantId==null) return false;
  for(String id : savedIds) if(restaurantId.equals(id)) return true;
  return false;
 }

 /** The latest ride to this restaurant, or null. */
 public RideHistory.Entry lastRideTo(String restaurantId) {
  if(restaurantId==null) return null;
  for(RideHistory.Entry e : rides) if(restaurantId.equals(e.restaurantId())) return e; // newest first
  return null;
 }

 /** The latest ride, or null. */
 public RideHistory.Entry lastRide() { return rides.length==0 ? null : rides[0]; }

 public int rideCount() { return rides.length; }
 public int savedCount() { return savedIds.length; }

 /** "SS2, usually Friday around 7pm" (only the parts that are known), or null without a habit. */
 public String habit() {
  if(usualArea==null) return null;
  String s = usualArea;
  if(usualDay!=null) s += ", usually "+dayName(usualDay)+(usualHour>=0 ? " around "+hourWords(usualHour) : "");
  else if(usualHour>=0) s += ", usually around "+hourWords(usualHour);
  return s;
 }

 /**
  * Every fact with its source, for "what do you know about me?" and for the AI (as labelled data).
  * Postcondition: no line claims anything the sources above do not contain.
  */
 public String[] facts() {
  String[] out = new String[6]; int n = 0;
  if(name!=null) out[n++] = "Your name: "+name+" (from your profile)";
  if(residence!=null) out[n++] = "You live at "+residence+" (from Settings)";
  if(!personalise) { out[n++] = "Personalising is off, so I don't use your ride history or saved places (Settings)"; return trim(out, n); }
  if(savedIds.length>0) out[n++] = "You saved "+list(savedNames, 3)+(savedIds.length>3 ? " and "+(savedIds.length-3)+" more" : "")+" (from Saved)";
  if(usualArea!=null) out[n++] = "You've gone to "+usualArea+" "+usualAreaCount+" times"
   +(usualDay!=null ? ", usually on "+dayName(usualDay)+"s" : "")+(usualHour>=0 ? " around "+hourWords(usualHour) : "")+" (from your ride history)";
  RideHistory.Entry last = lastRide();
  if(last!=null) out[n++] = "Your last ride: "+(last.restaurantName()!=null ? last.restaurantName()+", " : "")+last.area()
   +(last.when()!=null ? " on "+dayName(last.when().getDayOfWeek())+" "+last.when().getDayOfMonth()+" "+last.when().getMonth().getDisplayName(TextStyle.SHORT, Locale.ENGLISH) : "")
   +" (from your ride history)";
  return trim(out, n);
 }

 /** "Friday" */
 static String dayName(DayOfWeek d) { return d.getDisplayName(TextStyle.FULL, Locale.ENGLISH); }

 /** 19 → "7pm", 0 → "12am", 12 → "12pm" */
 static String hourWords(int h) { return (h%12==0 ? 12 : h%12)+(h<12 ? "am" : "pm"); }

 private static String list(String[] names, int max) {
  StringBuilder b = new StringBuilder();
  for(int i=0;i<names.length && i<max;i++) { if(i>0) b.append(i==Math.min(names.length, max)-1 ? " and " : ", "); b.append(names[i]); }
  return b.toString();
 }

 private static String[] trim(String[] a, int n) {
  String[] out = new String[n];
  for(int i=0;i<n;i++) out[i] = a[i];
  return out;
 }
}
