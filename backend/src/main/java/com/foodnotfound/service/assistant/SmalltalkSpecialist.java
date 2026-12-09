package com.foodnotfound.service.assistant;

import com.foodnotfound.service.RestaurantManager;

import java.util.Locale;

/**
 * Greetings, honest scope answers, refusals and de-escalation (taste notes live in TasteMemory).
 * #68 the greeting lists only what really exists (no transit comparison promises).
 * #64 "what is 2+2" → "2 + 2 = 4."  #67 no general-knowledge answers.
 * Taste notes are never written from chat: the reply carries a save_pref button instead.
 */
public class SmalltalkSpecialist {
 private final RestaurantManager restaurants;
 private final com.foodnotfound.service.CarpoolManager carpools; // the personal greeting counts today's rides (may be null)

 public SmalltalkSpecialist(RestaurantManager restaurants) { this(restaurants, null); }
 public SmalltalkSpecialist(RestaurantManager restaurants, com.foodnotfound.service.CarpoolManager carpools) {
  this.restaurants = restaurants; this.carpools = carpools;
 }

 /** The honest capability list (#68). */
 String capabilities() {
  boolean food = restaurants.getAll().length>0;
  return "• find carpool ride-buddy groups going your way (you join with one tap — I never book rides or provide drivers)\n"
   + "• plan a trip: matching carpool groups, a Google Maps public-transport link, and fares clearly marked as estimates\n"
   + "• remember your tastes in your own words (“I'm vegetarian”, “no seafood”) — only when you tap “Remember this”\n"
   + (food ? "• suggest restaurants from our list, with the reasons for each pick"
           : "• suggest restaurants once the restaurant list is loaded (it isn't yet — I'll tell you honestly what I can't check)");
 }

 public Draft greeting(TurnContext ctx) {
  // AI plan B/C: a signed-in student gets a greeting that knows them (name, time of day, habit, today's rides)
  String personal = PersonalSpecialist.greetingLine(ctx.me, carpools, ctx.now);
  if(personal!=null) {
   boolean asksScope = IntentRouter.has(" "+ctx.text.toLowerCase(Locale.ROOT)+" ", "what can you do|what do you do|who are you|what are you|help|help me");
   Draft d = Draft.text(personal+(asksScope ? "\n\nI can:\n"+capabilities() : "\n\nTell me what you feel like, or where you're heading, in your own words."));
   d.suggestions = PersonalSpecialist.greetingChips(ctx.me);
   return d;
  }
  return Draft.text("Hi! I'm the 404 Food Not Found assistant. I can:\n"+capabilities()
   +"\n\nTry: \"anyone riding to SS2 tomorrow 7pm?\" or \"plan my trip to Mid Valley Friday 7pm\".");
 }

 public Draft outOfDomain(TurnContext ctx) {
  String expr = Arithmetic.expressionIn(" "+ctx.text.toLowerCase(Locale.ROOT)+" ");
  if(expr!=null) {
   String a = Arithmetic.answer(expr);
   if(a!=null) { Draft d = Draft.text(a); d.javaOnly = true; return d; }
   return Draft.text("I can't work that one out (dividing by zero, maybe?). I'm best at food and ride-buddy questions.");
  }
  return Draft.text("That's outside what I can help with — I only answer from this app's own data, not general knowledge. I can:\n"+capabilities());
 }

 /** "what time is it?" — answered from the server clock (Malaysia time); a pending trip question is re-asked. */
 public Draft clock(TurnContext ctx, String pendingSlot) {
  String now = WhenParser.label(com.foodnotfound.util.TimeUtil.now());
  String again = pendingSlot==null ? "" : "time".equals(pendingSlot)
   ? "\n\nAnd for your trip — what time do you want to leave? (e.g. 7pm)"
   : "\n\nWhenever you're ready, carry on with your trip details.";
  Draft d = Draft.text("It's "+now+" (Malaysia time)."+again);
  d.javaOnly = true;
  return d;
 }

 /**
  * AI plan A2: short small talk gets a short, honest answer in the student's language and the conversation
  * keeps its topic (a "thanks" after a food list does not re-run the list).
  * Precondition: kind is one of IntentRouter.chitChatKind's answers. Postcondition: a Java-only reply.
  */
 public Draft chitChat(TurnContext ctx, String kind) {
  String l = TasteMemory.lang(ctx.text);
  // small talk is too short for the language detector: a few Malay words decide it ("awak ai ke", "terima kasih")
  if(TasteMemory.EN.equals(l) && IntentRouter.has(" "+ctx.text.toLowerCase(Locale.ROOT)+" ",
     "awak|kamu|anda|hang|ke|terima kasih|makasih|jumpa lagi|selamat|mantap|siapa|baik")) l = TasteMemory.MS;
  String nm = ctx.me!=null && ctx.me.name!=null ? ", "+ctx.me.name : ""; // C: the student's own name
  String reply;
  switch(kind) {
   case "identity": reply = say(l,
    "Yes, I'm the app's AI helper, not a person. I look things up in this app's own data (restaurants, rides, routes), and every fact is checked before you see it. The students on the ride board are real people, though.",
    "Ya, saya pembantu AI aplikasi ini, bukan manusia. Saya cari dalam data aplikasi ini sendiri (restoran, tumpangan, laluan), dan setiap fakta disemak dulu sebelum ditunjukkan. Pelajar di papan tumpangan tu orang sebenar.",
    "是的，我是这个应用的AI助手，不是真人。我只查应用自己的数据（餐厅、拼车、路线），每条信息都先检查过才给你看。拼车板上的同学都是真人哦。"); break;
   case "thanks": reply = say(l, "You're welcome"+nm+"! Anything else: food, a ride, or a plan for later?",
    "Sama-sama"+nm+"! Ada lagi? Makan, tumpangan, atau rancang keluar?", "不客气！还需要什么吗？吃的、拼车，还是规划出行？"); break;
   case "bye": reply = say(l, "Bye"+nm+"! Enjoy your meal, and come back anytime.",
    "Jumpa lagi"+nm+"! Selamat menjamu selera.", "再见！吃得开心～"); break;
   case "laugh": reply = say(l, "\uD83D\uDE04 Anything else I can find for you?",
    "\uD83D\uDE04 Ada apa-apa lagi saya boleh carikan?", "\uD83D\uDE04 还想找点什么吗？"); break;
   default: reply = say(l, "Okay! What next: more places, a ride, or something else?",
    "Okay! Seterusnya: tempat lain, tumpangan, atau benda lain?", "好的！接下来想做什么？换个地方、找拼车，还是别的？");
  }
  return Draft.text(reply);
 }

 private static String say(String lang, String en, String ms, String zh) {
  return TasteMemory.MS.equals(lang) ? ms : TasteMemory.ZH.equals(lang) ? zh : en;
 }

 public Draft refusal(TurnContext ctx) {
  return Draft.text("I can't book, order or pay for anything — no Grab bookings, no tickets, and the app has no drivers. "
   + "What I can do: find other UM students going the same way (you join a group and arrange the ride together), "
   + "and give you a Google Maps public-transport link with estimated fares. Where and when are you going?");
 }

 public Draft deescalate(TurnContext ctx) {
  return Draft.text("Sorry that wasn't helpful. To be straight about what I can do:\n"+capabilities()
   + "\n\nTell me in your own words where you want to go or what you feel like eating, and I'll take it from there.");
 }

 public Draft general(TurnContext ctx) {
  String fallback = "I'm not sure what you need there. I can:\n"+capabilities()+"\n\nWhat would you like to do?";
  Draft d = Draft.text(fallback).compose("CAPABILITIES:\n"+capabilities(),
   "The message is not clearly about this app. Reply briefly: if it is chit-chat, answer politely in one sentence without facts; "
    + "then say what you can help with (only the CAPABILITIES) and ask one question.");
  d.maxWords = 60;
  return d;
 }

 static boolean isYes(String t) { return IntentRouter.has(t, "yes|yeah|yep|ya|ok|okay|sure|boleh|please|remember it|save it") || t.contains("好") || t.contains("是的"); }
 static boolean isNo(String t) { return IntentRouter.has(t, "no|nope|nah|tak|tidak|don't|dont|no thanks") || t.contains("不"); }
}
