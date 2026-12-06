package com.foodnotfound.service.assistant;

import com.foodnotfound.model.MatchResult;
import com.foodnotfound.service.CarpoolManager;
import com.foodnotfound.util.TimeUtil;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;

/**
 * Trip planning, transport comparison and map links. Facts come from CarpoolManager; fares are the
 * config estimates (assistant.estimates.*), always labelled ESTIMATE, never live prices (#9).
 * Transit routing is not built — the plan gives a Google Maps transit link instead (#68/#71).
 */
public class PlanSpecialist {
 public static final String DEFAULT_ORIGIN = "Universiti Malaya";
 private final CarpoolManager carpools;
 private final CarpoolSpecialist carpool;
 private final String transitFare, grabPerKm, transitMinutes;

 public PlanSpecialist(CarpoolManager carpools, CarpoolSpecialist carpool, String transitFare, String grabPerKm, String transitMinutes) {
  this.carpools = carpools; this.carpool = carpool;
  this.transitFare = transitFare; this.grabPerKm = grabPerKm; this.transitMinutes = transitMinutes;
 }

 /** #71 Google Maps transit directions from the given origin (default Universiti Malaya). */
 public static String mapsLink(String origin, String destination) {
  return transitMapsLink(origin, destination + ", Malaysia");
 }

 public static String mapsLink(String origin, double latitude, double longitude) {
  return transitMapsLink(origin, latitude + "," + longitude);
 }

 private static String transitMapsLink(String origin, String destination) {
  String o = origin==null || origin.isBlank() ? DEFAULT_ORIGIN : origin.trim();
  return "https://www.google.com/maps/dir/?api=1&origin="+URLEncoder.encode(o+", Kuala Lumpur", StandardCharsets.UTF_8)
   +"&destination="+URLEncoder.encode(destination, StandardCharsets.UTF_8)+"&travelmode=transit";
 }

 /** The estimate lines exactly as the AI may quote them. */
 String estimates() {
  return "PUBLIC TRANSPORT: ESTIMATE "+transitFare+", ESTIMATE "+transitMinutes+" — real steps and times are in the Google Maps link\n"
   + "GRAB (you arrange it yourselves in the Grab app): ESTIMATE "+grabPerKm+" for the whole car, shared by everyone riding — check the app for the live price\n";
 }

 public Draft plan(TurnContext ctx) {
  Slots s = ctx.slots();
  if(ctx.tooFar!=null) return carpool.tooFar(ctx);
  String dest = s.get("destination");
  if(dest==null) { ctx.session.pendingSlot = "destination"; return Draft.text("Let's plan it. Where are you going? (an area such as SS2, Bangsar or Mid Valley)"); }
  LocalDateTime dep = ctx.departure();
  if(dep==null) { ctx.session.pendingSlot = "time"; return Draft.text("Okay — "+dest+". When do you want to leave? (e.g. Friday 7pm)"); }
  String iso = TimeUtil.minutes(dep);
  try { carpools.validateDeparture(iso); }
  catch(IllegalArgumentException e) { ctx.session.pendingSlot = "time"; return Draft.text(CarpoolSpecialist.timeProblem(ctx, dep, e.getMessage())); }
  MatchResult[] matches = carpools.findExplainedMatches(dest, iso, s.getInt("flexBefore"), s.getInt("flexAfter"), s.get("pickup"), ctx.userId());
  StringBuilder facts = new StringBuilder("TRIP: "+DEFAULT_ORIGIN+" → "+dest+", leaving "+WhenParser.label(dep)+"\n");
  StringBuilder text = new StringBuilder("Trip plan: "+DEFAULT_ORIGIN+" → "+dest+", leaving "+WhenParser.label(dep)+".\n\n");
  String[] listed = new String[Math.min(matches.length, 3)];
  if(matches.length>0) {
   facts.append("MATCHES (carpool groups inside the time window):\n");
   text.append("Carpool: ").append(matches.length).append(matches.length==1 ? " group fits your time" : " groups fit your time").append(":\n");
   for(int i=0;i<listed.length;i++) {
    MatchResult m = matches[i];
    // polish: the ride in words (place · day · seats · fare estimate) — never the internal group ID
    String line = (listed.length>1 ? (i+1)+". " : "")+m.getDestinationArea()+" · "+TimeUtil.departureLabel(CarpoolManager.parseDeparture(m.getDepartureDateTime()))
     +" · "+CarpoolSpecialist.seats(m.getSeatsLeft())+" · "+m.getTimeExplanation()+("NEARBY_AREA".equals(m.getMatchType()) ? " · "+m.getWhyMatched() : "")
     +(m.getFareEstimate()==null ? "" : " · "+m.getFareEstimate().label());
    facts.append(line).append('\n'); text.append(line).append('\n');
    listed[i] = m.getGroupId();
   }
  } else {
   facts.append("MATCHES: no carpool group inside the time window — the student can create one\n");
   text.append("Carpool: no group fits your time yet — you can create one with the button.\n");
  }
  facts.append(estimates());
  text.append("Public transport: ESTIMATE ").append(transitFare).append(", ").append(transitMinutes).append(" (estimate) — tap the map button for real steps.\n");
  text.append("Grab (you arrange it yourselves): ESTIMATE ").append(grabPerKm).append(" for the whole car, shared by everyone — check the Grab app for the live price.\n");
  String ret = s.get("returnBy");
  if(ret!=null) {
   String r = "Return: you want to be back by "+WhenParser.clock(ret)+". The ride back is a separate trip — sort it out in the group chat, or ask me for groups heading back.";
   facts.append("RETURN: ").append(r).append('\n'); text.append(r).append('\n');
  }
  facts.append("STILL OPEN (the student decides): which group to join or create, pickup point").append(ret==null ? ", how to get back" : ", the ride back").append('\n');
  text.append("\nStill up to you: which group to join (or create), the pickup point").append(ret==null ? " and how to get back." : " and the ride back.");
  Draft d = Draft.text(text.toString().trim());
  d.compose(facts.toString(), "Present this plan in a friendly way: carpool option(s) first, then public transport and Grab with their ESTIMATE labels, "
   + "then what is still open. Keep places, times and RM amounts exactly and never show an ID; do not calculate new prices. "
   + "Buttons under your reply already open Google Maps and prefill the create-group form — mention them as buttons; never offer to do it yourself.");
  d.maxWords = 120;
  d.javaWhenEnglish = true; // #65 the English Java plan is already complete; BM/中文 plans are re-worded by the AI (#59)
  d.listed = listed;
  if(matches.length>0) { d.mustMention = matches[0].getDestinationArea(); d.suffix = ctx.signedIn() ? CarpoolSpecialist.joinRule(ctx) : CarpoolSpecialist.signIn(ctx); }
  if(ctx.signedIn()) for(int i=0;i<Math.min(listed.length, 2);i++) d.action(CarpoolSpecialist.joinAction(matches[i]));
  d.action(new TurnResult.Action("open_maps", "Google Maps transit directions", mapsLink(DEFAULT_ORIGIN, dest)));
  d.action(new TurnResult.Action("fill_carpool", matches.length==0 ? "Create my own group" : "Create my own group instead", CarpoolSpecialist.fillValue(dest, iso, s)));
  return d;
 }

 public Draft compare(TurnContext ctx) {
  Slots s = ctx.slots();
  String dest = s.get("destination");
  if(dest==null) { ctx.session.pendingSlot = "destination"; return Draft.text("Compare ways of getting where? (e.g. Mid Valley)"); }
  Integer size = s.getInt("groupSize");
  LocalDateTime dep = ctx.departure();
  String groups = "";
  if(dep!=null && dep.isAfter(ctx.now)) {
   int n = carpools.findExplainedMatches(dest, TimeUtil.minutes(dep), s.getInt("flexBefore"), s.getInt("flexAfter"), s.get("pickup"), ctx.userId()).length;
   groups = n+(n==1 ? " open carpool group fits " : " open carpool groups fit ")+WhenParser.label(dep);
  }
  String people = size==null ? "" : " for "+size+" people";
  StringBuilder facts = new StringBuilder("COMPARE: getting from "+DEFAULT_ORIGIN+" to "+dest+people+"\n");
  if(!groups.isEmpty()) facts.append("CARPOOL: ").append(groups).append(" — you share one Grab or car with the group\n");
  else facts.append("CARPOOL: share one Grab or car with other students going the same way (tell me a time to see real groups)\n");
  facts.append(estimates());
  String text = "Getting to "+dest+people+":\n"
   + "• Carpool with other students: "+(groups.isEmpty() ? "tell me a time and I'll list real groups" : groups)+" — one shared ride, cost split between you.\n"
   + "• Public transport: ESTIMATE "+transitFare+", "+transitMinutes+" (estimate) — cheapest alone; tap the map button for real steps.\n"
   + "• Grab you arrange yourselves: ESTIMATE "+grabPerKm+" for the whole car — sharing it with your group splits that cost. Check the Grab app for the live price.";
  Draft d = Draft.text(text);
  d.compose(facts.toString(), "Compare the options briefly using only these facts and ESTIMATE labels; do not calculate new prices. Say which suits a solo student and which suits a group.");
  d.action(new TurnResult.Action("open_maps", "Google Maps transit directions", mapsLink(DEFAULT_ORIGIN, dest)));
  return d;
 }

 public Draft maps(TurnContext ctx) {
  String dest = ctx.slots().get("destination");
  if(dest==null) { ctx.session.pendingSlot = "destination"; return Draft.text("Directions to where? (e.g. SS2)"); }
  Draft d = Draft.text("Here's the Google Maps public-transport route from "+DEFAULT_ORIGIN+" to "+dest+". Live steps and times come from Google; anything I quote is only an estimate.");
  d.action(new TurnResult.Action("open_maps", "Open map to "+dest, mapsLink(DEFAULT_ORIGIN, dest)));
  return d;
 }
}
