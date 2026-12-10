package com.foodnotfound.controller;

import com.foodnotfound.service.AssistantOrchestrator;
import com.foodnotfound.service.AuthManager;
import com.foodnotfound.service.ConversationStore;
import com.foodnotfound.service.assistant.TurnResult;
import org.springframework.web.bind.annotation.*;

/**
 * The unified assistant chat (contract §5). Sign-in is optional: with a valid token the student is the
 * token's studentId; without one the chat is a guest chat (food/general help works, joins and saved
 * preferences say "sign in first"). A body userId that differs from the token → 403 NOT_YOU.
 * Conversations (spec v3): every turn is recorded; GET /conversations lists a student's threads
 * (newest first), GET /conversations/{id}/messages replays one. New chat destroys nothing.
 * Errors use the global {"error","code"} shape.
 */
@RestController @RequestMapping("/api/assistant")
public class AssistantController {
 private final AssistantOrchestrator orchestrator;
 private final AuthManager auth;
 private final ConversationStore conversations;
 public AssistantController(AssistantOrchestrator orchestrator, AuthManager auth, ConversationStore conversations) {
  this.orchestrator = orchestrator; this.auth = auth; this.conversations = conversations;
 }

 /**
  * restaurantId (optional): the restaurant the student was just looking at, so "how do I get there?" means it.
  * "+ About…" (optional): about = "ride" (with rideId), "plan" (with planFrom/planTo/planWhen) or "tastes".
  */
 public record ChatRequest(String sessionId, String text, String userId, String origin, String restaurantId,
                           String about, String rideId, String planFrom, String planTo, String planWhen) {}

 private com.foodnotfound.service.RestaurantManager restaurants;
 @org.springframework.beans.factory.annotation.Autowired(required=false)
 public void setRestaurants(com.foodnotfound.service.RestaurantManager r) { this.restaurants = r; }
 private com.foodnotfound.service.AboutAnswerer aboutAnswerer;
 @org.springframework.beans.factory.annotation.Autowired(required=false)
 public void setAboutAnswerer(com.foodnotfound.service.AboutAnswerer a) { this.aboutAnswerer = a; }
 private com.foodnotfound.service.TransitAnswerer transit;
 /** Clear bus/train/weather questions, answered from official data (the same tools as the MCP server). */
 @org.springframework.beans.factory.annotation.Autowired(required=false)
 public void setTransit(com.foodnotfound.service.TransitAnswerer t) { this.transit = t; }
 private com.foodnotfound.service.FocusAnswerer focus;
 @org.springframework.beans.factory.annotation.Autowired(required=false)
 public void setFocus(com.foodnotfound.service.FocusAnswerer f) { this.focus = f; }

 /** "there", "this place", "here"… become the restaurant's name, unless the message already names it. */
 static String withScreenContext(String text, String restaurantName) {
  if(text==null || restaurantName==null || restaurantName.isBlank()) return text;
  String low = text.toLowerCase(java.util.Locale.ROOT);
  if(low.contains(restaurantName.toLowerCase(java.util.Locale.ROOT))) return text;
  String name = java.util.regex.Matcher.quoteReplacement(restaurantName.trim());
  String out = text.replaceAll("(?i)\\b(this|that) (place|restaurant|shop|spot|one)\\b", name)
   .replaceAll("(?i)\\b(go|get|going|getting|went|reach|travel) there\\b", "$1 to "+name)
   .replaceAll("(?i)\\b(go|get|going|getting) here\\b", "$1 to "+name);
  return out;
 }
 public record ResetRequest(String sessionId, String userId) {}

 @PostMapping("/chat")
 public TurnResult chat(@RequestBody ChatRequest body, @RequestHeader(value="Authorization", required=false) String authorization) {
  if(body==null || body.text()==null || body.text().isBlank()) throw new IllegalArgumentException("Text is required");
  String user = actingUser(authorization, body.userId());
  String text = body.text();
  String about = body.about()==null ? "" : body.about().trim().toLowerCase(java.util.Locale.ROOT);
  if(aboutAnswerer!=null && "tastes".equals(about)) return recorded(aboutAnswerer.tastes(body.text(), user), body, user);
  if(aboutAnswerer!=null && "ride".equals(about) && body.rideId()!=null && !body.rideId().isBlank())
   return recorded(aboutAnswerer.ride(body.text(), body.rideId().trim(), user), body, user);
  if("plan".equals(about)) text = com.foodnotfound.service.AboutAnswerer.withPlan(text, body.planFrom(), body.planTo(), body.planWhen());
  else if(restaurants!=null && body.restaurantId()!=null && !body.restaurantId().isBlank()) {
   com.foodnotfound.model.Restaurant seen = restaurants.getById(body.restaurantId().strip());
   if(seen!=null) {
    // a question about the restaurant on screen (price, halal, hours, reviews, rides…) is answered from our records
    TurnResult answer = focus==null ? null : focus.answer(body.text(), seen, user);
    if(answer!=null) return recorded(answer, body, user);
    text = withScreenContext(text, seen.getName());
   }
  }
  if(transit!=null && !"plan".equals(about) && !"ride".equals(about)) {
   TurnResult t = transit.answer(body.text());
   if(t!=null) return recorded(t, body, user);
  }
  TurnResult r = orchestrator.chat(user, body.sessionId(), text);
  // record both sides of the turn (title = first user message; history forever accessible).
  // privacy: guest conversations are namespaced "guest:<id>" — an unverified userId can
  // never read or write a real student's history (signed-in users are the token's studentId).
  String uid = user!=null ? user : guestKey(body.userId());
  conversations.recordTurn(r.sessionId, uid, originOf(body.origin()), "user", body.text());
  conversations.recordTurn(r.sessionId, uid, originOf(body.origin()), "assistant", r.reply);
  return r;
 }

 // ================= a photo in the chat (vision model) =================
 private com.foodnotfound.service.AIHelper ai;
 @org.springframework.beans.factory.annotation.Autowired(required=false)
 public void setAi(com.foodnotfound.service.AIHelper a) { this.ai = a; }
 private com.foodnotfound.service.AiRateLimiter limiter;
 @org.springframework.beans.factory.annotation.Autowired(required=false)
 public void setLimiter(com.foodnotfound.service.AiRateLimiter l) { this.limiter = l; }

 /** About 3 MB of JPEG: the browser shrinks photos to 1280 px first, so a real one is far smaller. */
 static final int MAX_PHOTO_BASE64 = 4_000_000;
 static final String PHOTO_PROMPT = "You are the food assistant of 404 Food Not Found, an app for Universiti Malaya students in Kuala Lumpur. "
  + "The student sent a photo. In plain, short English (at most 120 words), say what food, drink or menu it shows. "
  + "If it is a menu, list a few items with their prices exactly as printed, and say the prices are from the photo and may have changed. "
  + "Never identify, name or describe people. Do not guess a restaurant's name unless it is printed in the photo. "
  + "Never say a place or dish is halal unless a halal logo is clearly visible, and even then tell them to check. "
  + "If the photo is not about food, say briefly what it is and that you help with food and rides.";

 public record PhotoRequest(String sessionId, String text, String userId, String origin, String restaurantId, String image) {}

 /**
  * Precondition: image is a base64 JPEG or PNG under MAX_PHOTO_BASE64 characters.
  * Postcondition: the vision model's reply, recorded as a turn ("[Photo] question"); the photo itself is never stored.
  * When AI is off or busy the student gets a plain message, never a made-up answer.
  */
 @PostMapping("/photo")
 public TurnResult photo(@RequestBody PhotoRequest body, @RequestHeader(value="Authorization", required=false) String authorization) {
  if(body==null || body.image()==null || body.image().isBlank()) throw new IllegalArgumentException("A photo is required");
  String user = actingUser(authorization, body.userId());
  String image = body.image().strip();
  int comma = image.indexOf(',');
  if(image.startsWith("data:") && comma>0) image = image.substring(comma+1);
  if(image.length()>MAX_PHOTO_BASE64) throw new IllegalArgumentException("That photo is too big. Try a smaller one (under 3 MB).");
  byte[] head;
  try { head = java.util.Base64.getDecoder().decode(image.substring(0, Math.min(16, image.length() - image.length()%4))); }
  catch(IllegalArgumentException e) { throw new IllegalArgumentException("That file isn't a photo"); }
  boolean jpeg = head.length>2 && (head[0]&0xff)==0xFF && (head[1]&0xff)==0xD8;
  boolean png = head.length>3 && (head[0]&0xff)==0x89 && head[1]=='P' && head[2]=='N' && head[3]=='G';
  if(!jpeg && !png) throw new IllegalArgumentException("Only JPEG or PNG photos, please");
  String question = body.text()==null || body.text().isBlank() ? "What's in this photo?" : body.text().strip();
  if(question.length()>500) question = question.substring(0, 500);
  String prompt = PHOTO_PROMPT;
  if(restaurants!=null && body.restaurantId()!=null) {
   com.foodnotfound.model.Restaurant r = restaurants.getById(body.restaurantId().strip());
   if(r!=null) prompt += " The student says the photo is about the restaurant \""+r.getName()+"\".";
  }
  TurnResult t = new TurnResult();
  t.intent = "photo";
  t.suggestions = new String[0];
  if(ai==null || !ai.isEnabled()) t.reply = "I can't look at photos right now (the AI isn't set up). You can still ask me in words.";
  else {
   try {
    if(limiter!=null) limiter.check(user!=null ? user : guestKey(body.userId()));
    t.reply = com.foodnotfound.service.AIHelper.stripCodeFence(ai.askAboutPhoto(prompt, question, image)).trim();
   } catch(com.foodnotfound.service.AIServiceException e) {
    t.reply = "I couldn't look at that photo just now ("+com.foodnotfound.service.AIServiceException.studentReason(e)+"). Try again in a moment, or ask me in words.";
   }
  }
  ChatRequest asChat = new ChatRequest(body.sessionId(), "[Photo] "+question, body.userId(), body.origin(), body.restaurantId(), null, null, null, null, null);
  return recorded(t, asChat, user);
 }

 /** An answer from our records (no AI call) joins the conversation like any other turn. */
 private TurnResult recorded(TurnResult t, ChatRequest body, String user) {
  t.sessionId = body.sessionId()!=null && !body.sessionId().isBlank() ? body.sessionId() : orchestrator.reset(user);
  String uid = user!=null ? user : guestKey(body.userId());
  conversations.recordTurn(t.sessionId, uid, originOf(body.origin()), "user", body.text());
  conversations.recordTurn(t.sessionId, uid, originOf(body.origin()), "assistant", t.reply);
  return t;
 }

 /**
  * AI plan B5: one gentle, personal line for the Rides page ("Friday again: 2 rides are going to SS2 later
  * today"), or {"text":null} when there is nothing worth saying. Signed-in only; nothing is stored.
  */
 @GetMapping("/nudge")
 public AssistantOrchestrator.Nudge nudge(@RequestHeader(value="Authorization", required=false) String authorization) {
  return orchestrator.nudge(auth.requireUser(authorization));
 }

 /** {} → a brand-new session id (plain string). */
 @PostMapping("/reset")
 public String reset(@RequestBody(required=false) ResetRequest body, @RequestHeader(value="Authorization", required=false) String authorization) {
  return orchestrator.reset(actingUser(authorization, body==null ? null : body.userId()));
 }

 /** The student's conversation list, newest first (spec v3: chat history sidebar). */
 @GetMapping("/conversations")
 public ConversationStore.ConversationSummary[] listConversations(
   @RequestHeader(value="Authorization", required=false) String authorization,
   @RequestParam(required=false) String userId) {
  String user = auth.optionalUser(authorization);
  if(user!=null) AuthManager.requireSameUser(user, userId);
  String uid = user!=null ? user : guestKey(userId);
  if(uid==null) return new ConversationStore.ConversationSummary[0];
  return conversations.listFor(uid);
 }

 /** Replay one conversation's messages (owner only; others get an empty list, never an error leak). */
 @GetMapping("/conversations/{sessionId}/messages")
 public ConversationStore.MessageView[] conversationMessages(@PathVariable String sessionId,
   @RequestHeader(value="Authorization", required=false) String authorization,
   @RequestParam(required=false) String userId) {
  String user = auth.optionalUser(authorization);
  if(user!=null) AuthManager.requireSameUser(user, userId);
  String uid = user!=null ? user : guestKey(userId);
  if(uid==null) return new ConversationStore.MessageView[0];
  return conversations.messagesOf(sessionId, uid);
 }

 /** Guest conversations live under "guest:<id>"; a bare student ID is never accepted without a token. */
 private static String guestKey(String claimedUserId) {
  if(claimedUserId==null || claimedUserId.isBlank()) return null;
  return "guest:"+claimedUserId.trim();
 }

 private static final String[] ORIGINS = {"home","rides","plan","tastes","assistant"};

 private static String originOf(String origin) {
  if(origin==null) return "assistant";
  for(int i=0;i<ORIGINS.length;i++) if(ORIGINS[i].equals(origin)) return origin;
  return "assistant";
 }

 private String actingUser(String authorization, String claimedUserId) {
  String user = auth.optionalUser(authorization);
  if(user!=null) AuthManager.requireSameUser(user, claimedUserId); // #7 can't chat as someone else
  return user; // null = guest (an unverified userId without a token is ignored)
 }
}
