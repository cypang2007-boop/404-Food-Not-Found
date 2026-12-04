package com.foodnotfound.service.assistant;

import com.foodnotfound.service.WebSearchService;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * AI plan D: the assistant's web search, only for what the app's own data can't answer:
 * 1. intercity trips ("bus to Ipoh this weekend"): our bus and train data covers the Klang Valley only;
 * 2. today's train or bus breakdowns ("is the LRT down?"): the timetable can't know.
 * The search words come from fixed templates plus a town or line name from the lists below, never the
 * student's own sentence. Results are shown with their links and "check before you buy"; the AI is not used
 * to re-word them, so nothing can be added that the pages don't say.
 */
public final class WebSpecialist {
 private final WebSearchService web;

 public WebSpecialist(WebSearchService web) { this.web = web; }

 /** Towns outside the Klang Valley students travel to ("JB" counts too). */
 static final String[] TOWNS = {"Johor Bahru", "JB", "Penang", "Pulau Pinang", "Butterworth", "Ipoh", "Melaka", "Malacca",
  "Kuantan", "Kota Bharu", "Kuala Terengganu", "Alor Setar", "Seremban", "Kota Tinggi", "Muar", "Batu Pahat", "Taiping",
  "Cameron Highlands", "Genting Highlands", "Langkawi", "Kluang", "Segamat", "Kangar", "Temerloh", "Mersing",
  "Port Dickson", "Singapore", "Hat Yai", "Teluk Intan", "Sitiawan", "Lumut"};
 /** Rail and bus lines for the breakdown news search. */
 static final String[][] LINES = {{"kelana jaya", "LRT Kelana Jaya Line"}, {"ampang", "LRT Ampang Line"}, {"sri petaling", "LRT Sri Petaling Line"},
  {"kajang", "MRT Kajang Line"}, {"putrajaya", "MRT Putrajaya Line"}, {"monorail", "KL Monorail"}, {"brt", "BRT Sunway Line"},
  {"ktm", "KTM Komuter"}, {"ets", "KTM ETS"}, {"lrt", "Rapid KL LRT"}, {"mrt", "Rapid KL MRT"}, {"bus", "Rapid KL bus"},
  {"train", "Rapid KL train"}};

 /** A search plan: the query words, whether it is a news search, and the kind (for the reply's wording). */
 public record Plan(String query, boolean news, String kind, String subject) {}

 /**
  * The search for this message, or null when our own data should answer it.
  * Precondition: raw is the student's message. Postcondition: the query holds only template words and one name.
  */
 public static Plan plan(String raw) {
  String t = " "+raw.toLowerCase(Locale.ROOT)+" ";
  if(IntentRouter.has(t, "down|delay|delayed|delays|disruption|disrupted|breakdown|broke down|not working|stuck|stopped|suspended|"
     + "rosak|lambat|gangguan|tergendala|ditutup|closed today")) {
   for(String[] line : LINES) if(IntentRouter.has(t, line[0])) return new Plan(line[1]+" service disruption today", true, "news", line[1]);
  }
  for(String town : TOWNS) {
   if(!IntentRouter.has(t, town.toLowerCase(Locale.ROOT))) continue;
   String name = town.equals("JB") ? "Johor Bahru" : town.equals("Malacca") ? "Melaka" : town.equals("Pulau Pinang") ? "Penang" : town;
   if(name.equals("Langkawi")) return new Plan("Kuala Lumpur to Langkawi ferry or flight", false, "intercity", name);
   if(name.equals("Singapore") || name.equals("Hat Yai")) return new Plan("bus from Kuala Lumpur to "+name+" tickets", false, "intercity", name);
   boolean train = IntentRouter.has(t, "train|ets|ktm|keretapi");
   return new Plan(train ? "KTM ETS train Kuala Lumpur to "+name+" tickets" : "express bus TBS Kuala Lumpur to "+name+" tickets",
    false, "intercity", name);
  }
  return null;
 }

 /**
  * The reply for one search. Precondition: p = plan(ctx.text). Postcondition: every listed page has its link
  * button; when the search can't run, a plain search link instead (no invented operators, times or prices).
  */
 public Draft answer(TurnContext ctx, Plan p) {
  String who = ctx.userId()!=null ? ctx.userId() : "guest:"+ctx.session.getSessionId();
  WebSearchService.Result r = web==null ? new WebSearchService.Result(false, new WebSearchService.Hit[0], "Web search isn't set up on this server")
   : web.search(who, p.query(), p.news());
  String lead = "intercity".equals(p.kind())
   ? "Our bus and train data only covers the Klang Valley, so for "+p.subject()+" I looked on the web."
   : "Our timetable can't know about breakdowns, so I checked the news for the "+p.subject()+".";
  Draft d;
  if(!r.ok()) {
   d = Draft.text(lead.replace("I looked on the web", "you'll need the web").replace("I checked the news for", "check the news for")
    +" "+r.message()+". Here's a search you can open yourself.");
   d.action(new TurnResult.Action("open_link", "Search the web", "https://www.google.com/search?q="+URLEncoder.encode(p.query(), StandardCharsets.UTF_8)));
  } else {
   StringBuilder b = new StringBuilder(lead).append(" From the web (check before you buy or travel):\n");
   for(int i=0;i<r.hits().length;i++) {
    WebSearchService.Hit h = r.hits()[i];
    b.append(i+1).append(". ").append(h.title()).append(" (").append(domain(h.url())).append(")\n"); // links are the buttons below
   }
   d = Draft.text(b.toString().trim());
   for(int i=0;i<r.hits().length && i<3;i++)
    d.action(new TurnResult.Action("open_link", "Open "+domain(r.hits()[i].url()), r.hits()[i].url()));
  }
  d.suggestions = new String[]{"Compare Grab vs LRT", "Who's going out tonight?"};
  return d;
 }

 /** "https://www.easybook.com/en-my/bus" → "easybook.com" */
 static String domain(String url) {
  try {
   String h = URI.create(url).getHost();
   if(h==null) return "link";
   return h.startsWith("www.") ? h.substring(4) : h;
  } catch(IllegalArgumentException e) { return "link"; }
 }
}
