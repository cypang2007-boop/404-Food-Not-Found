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

 public SmalltalkSpecialist(RestaurantManager restaurants) { this.restaurants = restaurants; }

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
  return Draft.text("Hi! I'm the 404 Food Not Found assistant. I can:\n"+capabilities()
   +"\n\nTry: \"anyone riding to SS2 tomorrow 7pm?\" or \"plan my trip to Mid Valley Friday 7pm\".");
 }

 public Draft outOfDomain(TurnContext ctx) {
  String expr = Arithmetic.expressionIn(" "+ctx.text.toLowerCase(Locale.ROOT)+" ");
  if(expr!=null) {
   String a = Arithmetic.answer(expr);
   if(a!=null) return Draft.text(a);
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
  return Draft.text("It's "+now+" (Malaysia time)."+again);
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
