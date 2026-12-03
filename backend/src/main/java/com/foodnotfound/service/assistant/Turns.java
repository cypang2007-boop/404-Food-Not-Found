package com.foodnotfound.service.assistant;

import com.foodnotfound.util.TasteTagger;
import com.foodnotfound.util.TimeUtil;

/**
 * Small, explainable steps of one turn, used by AssistantOrchestrator (kept here so the session
 * internals stay package-private).
 */
public final class Turns {
 private Turns() {}

 public static void log(ConversationSession s, String role, String text) { s.logTurn(role, text); }

 /** The slot the assistant asked for last turn; cleared so a specialist re-asks only if still missing. */
 public static String takePending(ConversationSession s) { String p = s.pendingSlot; s.pendingSlot = null; return p; }

 /** Puts back a question that a side question (e.g. "what time is it") didn't answer. */
 public static void keepPending(ConversationSession s, String pending) { if(pending!=null) s.pendingSlot = pending; }

 public static String intent(ConversationSession s) { return s.intent; }

 public static boolean hasPrefOffer(ConversationSession s) { return s.pendingPrefConfirm!=null; }

 /**
  * Module 5: a memorable personal sentence ("I'm vegetarian", "I hate waiting") gets a "Remember this"
  * button. Chit-chat that is only memorable gets its own short reply; food replies just gain the button
  * (FoodSpecialist adds it itself). Trip/carpool turns never do — their sentence is a request, not a taste.
  */
 public static Draft offerMemory(TasteMemory memory, TurnContext ctx, String intent, Draft d) {
  boolean general = IntentRouter.GENERAL.equals(intent), greeting = IntentRouter.GREETING.equals(intent);
  if(!general && !greeting) return d;
  if(TasteMemory.memorableNote(ctx.text)==null) return d;
  Draft out = general ? memory.memorableReply(ctx) : d;
  memory.offer(ctx, out);
  return out;
 }

 /** A short "yes"/"no" reply (answers a pending "remember this?" offer). */
 public static boolean isYesNo(String text) {
  String t = " "+text.toLowerCase().trim()+" ";
  // browser test: "我不吃辣" / "tak makan seafood" after an offer is a new taste statement, not a "no" (不 / tak)
  if(TasteTagger.tag(text).length>0) return false;
  return text.trim().split("\\s+").length<=3 && (SmalltalkSpecialist.isYes(t) || SmalltalkSpecialist.isNo(t));
 }

 /** Topic intents read and store slots; safety/smalltalk intents leave the conversation's slots alone. */
 public static boolean isTopic(String intent) {
  switch(intent) {
   case IntentRouter.CARPOOL: case IntentRouter.RETURN_TRIP: case IntentRouter.JOIN: case IntentRouter.PLAN:
   case IntentRouter.COMPARE: case IntentRouter.MAPS: case IntentRouter.FOOD: return true;
   default: return false;
  }
 }

 public static TurnContext context(ConversationSession s, String text, SlotExtractor.Extraction x, int minLeadMinutes) {
  return new TurnContext(s, text, x, TimeUtil.now(), minLeadMinutes);
 }

 public static void apply(TurnContext ctx) { ctx.applyExtraction(); }

 /** Builds the reply: AI or Java text + Java's fixed suffix + Java's stated assumptions. */
 public static TurnResult finish(TurnContext ctx, Draft d, String intent, String[] composed) {
  ConversationSession s = ctx.session;
  TurnResult r = new TurnResult();
  r.reply = composed[0]+d.suffix+ctx.notesText();
  r.aiComposed = "ai".equals(composed[1]);
  r.aiDiagnostic = d.aiDiagnostic;
  r.intent = intent;
  if(isTopic(intent)) s.intent = IntentRouter.JOIN.equals(intent) ? IntentRouter.CARPOOL : intent;
  if(d.listed!=null) s.lastListed = d.listed;
  r.slots = s.slots.toArray();
  r.actions = d.actions();
  r.sessionId = s.sessionId;
  r.usedNotes = d.usedNotes==null ? new String[0] : d.usedNotes;
  // v3 chips; Java picks them from the state, never the AI — final polish: in the student's language
  r.suggestions = Suggestions.localise(Suggestions.build(ctx, intent, d), TasteMemory.lang(ctx.text));
  s.logTurn("assistant", r.reply);
  return r;
 }
}
