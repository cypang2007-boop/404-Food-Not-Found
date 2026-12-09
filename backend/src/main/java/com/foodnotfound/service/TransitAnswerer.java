package com.foodnotfound.service;

import com.foodnotfound.service.assistant.TurnResult;
import org.springframework.stereotype.Service;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Answers clear transit questions in the assistant straight from TransitTools (the same tools the MCP server
 * offers), so the AI never guesses a bus time, fare or crowd level:
 *   "next bus at Universiti" · "where is T789 now?" · "how often is T789?" · "train fare from Universiti to
 *   KL Sentral" · "will it rain?"
 * Anything else returns null and goes to the normal assistant (Member 3's journey planner included).
 * Deliberately strict: a question must name a bus/train/line word, so carpool questions are never taken.
 */
@Service
public class TransitAnswerer {
 private static final Pattern NEXT_AT = Pattern.compile("\\bnext (?:bus|buses|train|trains|feeder)\\b.*?\\b(?:at|from)\\s+(.{2,60}?)[?.!]*$", Pattern.CASE_INSENSITIVE);
 private static final Pattern FARE = Pattern.compile("\\b(?:train |lrt |mrt )?fares?\\b.*?\\bfrom\\s+(.{2,40}?)\\s+to\\s+(.{2,40}?)[?.!]*$", Pattern.CASE_INSENSITIVE);
 private static final Pattern LINE = Pattern.compile("\\b(T\\d{3}|[A-Z]{1,3}\\d{2,4}|\\d{3})\\b");
 private static final Pattern TRANSIT_WORD = Pattern.compile("\\b(bus|buses|feeder|line|route|lrt|mrt|brt|monorail)\\b", Pattern.CASE_INSENSITIVE);
 private static final Pattern LIVE_WORD = Pattern.compile("\\b(where|live|now|late|delay|delayed|running|stuck|coming|track)\\b", Pattern.CASE_INSENSITIVE);
 private static final Pattern WEATHER = Pattern.compile("\\b(weather|rain|raining|rainy|hujan|umbrella|thunderstorms?|storm)\\b", Pattern.CASE_INSENSITIVE);

 private final TransitTools tools;
 private final TransitNetwork net;

 public TransitAnswerer(TransitTools tools, TransitNetwork net) { this.tools = tools; this.net = net; }

 /** Postcondition: an answer built only from official data, or null when this isn't a clear transit question. */
 public TurnResult answer(String text) {
  if (text == null || text.isBlank() || text.length() > 300) return null;
  String q = text.strip();
  if (WEATHER.matcher(q).find() && !TRANSIT_WORD.matcher(q).find()) return turn(tools.text(tools.weather()), "Next bus near me?", "Is my bus late?");
  if (!tools.ready()) return null;
  Matcher fare = FARE.matcher(q);
  if (fare.find()) {
   TransitTools.FareAnswer f = tools.fare(fare.group(1), fare.group(2));
   if (f.cash() != null || f.cashless() != null) return turn(tools.text(f));
   return null; // not two train stations: let the journey planner answer
  }
  Matcher next = NEXT_AT.matcher(q);
  if (next.find()) {
   TransitTools.StopInfo[] stops = tools.searchStops(next.group(1).trim(), 3);
   if (stops.length > 0) {
    String reply = tools.text(tools.arrivals(stops[0].key(), 6, null));
    if (stops.length > 1) reply += "\n(I used " + stops[0].name() + ". Other matches: " + stops[1].name() + (stops.length > 2 ? ", " + stops[2].name() : "") + ".)";
    return turn(reply, "Open Live bus");
   }
  }
  if (!TRANSIT_WORD.matcher(q).find()) return null;
  Matcher line = LINE.matcher(q.toUpperCase(Locale.ROOT));
  while (line.find()) {
   int r = net.routeByName(line.group(1));
   if (r < 0) continue;
   TransitTools.RouteDetail d = tools.route(net.route(r).key(), null);
   if (d == null) continue;
   if (LIVE_WORD.matcher(q).find() && !"RAIL".equals(d.route().mode())) {
    StringBuilder b = new StringBuilder(tools.text(d.buses()));
    for (LiveBusService.Disruption x : d.disruptions()) b.append("\n! ").append(x.text());
    return turn(b.toString(), "How often is " + d.route().name() + "?");
   }
   return turn(tools.text(d), "Where is " + d.route().name() + " now?");
  }
  return null;
 }

 private static TurnResult turn(String reply, String... suggestions) {
  TurnResult t = new TurnResult();
  t.reply = reply + "\n\nFrom Prasarana's official data (data.gov.my).";
  t.intent = "transit";
  t.suggestions = suggestions;
  return t;
 }
}
