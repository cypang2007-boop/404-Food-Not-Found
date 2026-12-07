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

 /** restaurantId (optional): the restaurant the student was just looking at, so "how do I get there?" means it. */
 public record ChatRequest(String sessionId, String text, String userId, String origin, String restaurantId) {}

 private com.foodnotfound.service.RestaurantManager restaurants;
 @org.springframework.beans.factory.annotation.Autowired(required=false)
 public void setRestaurants(com.foodnotfound.service.RestaurantManager r) { this.restaurants = r; }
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
  if(restaurants!=null && body.restaurantId()!=null && !body.restaurantId().isBlank()) {
   com.foodnotfound.model.Restaurant seen = restaurants.getById(body.restaurantId().strip());
   if(seen!=null) {
    // a question about the restaurant on screen (price, halal, hours, reviews, rides…) is answered from our records
    TurnResult about = focus==null ? null : focus.answer(body.text(), seen, user);
    if(about!=null) {
     about.sessionId = body.sessionId()!=null && !body.sessionId().isBlank() ? body.sessionId() : orchestrator.reset(user);
     String uid = user!=null ? user : guestKey(body.userId());
     conversations.recordTurn(about.sessionId, uid, originOf(body.origin()), "user", body.text());
     conversations.recordTurn(about.sessionId, uid, originOf(body.origin()), "assistant", about.reply);
     return about;
    }
    text = withScreenContext(text, seen.getName());
   }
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
 public java.util.List<ConversationStore.ConversationSummary> listConversations(
   @RequestHeader(value="Authorization", required=false) String authorization,
   @RequestParam(required=false) String userId) {
  String user = auth.optionalUser(authorization);
  if(user!=null) AuthManager.requireSameUser(user, userId);
  String uid = user!=null ? user : guestKey(userId);
  if(uid==null) return java.util.List.of();
  return conversations.listFor(uid);
 }

 /** Replay one conversation's messages (owner only; others get an empty list, never an error leak). */
 @GetMapping("/conversations/{sessionId}/messages")
 public java.util.List<ConversationStore.MessageView> conversationMessages(@PathVariable String sessionId,
   @RequestHeader(value="Authorization", required=false) String authorization,
   @RequestParam(required=false) String userId) {
  String user = auth.optionalUser(authorization);
  if(user!=null) AuthManager.requireSameUser(user, userId);
  String uid = user!=null ? user : guestKey(userId);
  if(uid==null) return java.util.List.of();
  return conversations.messagesOf(sessionId, uid);
 }

 /** Guest conversations live under "guest:<id>"; a bare student ID is never accepted without a token. */
 private static String guestKey(String claimedUserId) {
  if(claimedUserId==null || claimedUserId.isBlank()) return null;
  return "guest:"+claimedUserId.trim();
 }

 private static String originOf(String origin) {
  if(origin==null) return "assistant";
  return java.util.Arrays.asList("home","rides","plan","tastes","assistant").contains(origin) ? origin : "assistant";
 }

 private String actingUser(String authorization, String claimedUserId) {
  String user = auth.optionalUser(authorization);
  if(user!=null) AuthManager.requireSameUser(user, claimedUserId); // #7 can't chat as someone else
  return user; // null = guest (an unverified userId without a token is ignored)
 }
}
