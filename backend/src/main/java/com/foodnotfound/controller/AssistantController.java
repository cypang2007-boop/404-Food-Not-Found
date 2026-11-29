package com.foodnotfound.controller;

import com.foodnotfound.service.AssistantOrchestrator;
import com.foodnotfound.service.AuthManager;
import com.foodnotfound.service.assistant.TurnResult;
import org.springframework.web.bind.annotation.*;

/**
 * The unified assistant chat (contract §5). Sign-in is optional: with a valid token the student is the
 * token's studentId; without one the chat is a guest chat (food/general help works, joins and saved
 * preferences say "sign in first"). A body userId that differs from the token → 403 NOT_YOU.
 * Errors use the global {"error","code"} shape.
 */
@RestController @RequestMapping("/api/assistant")
public class AssistantController {
 private final AssistantOrchestrator orchestrator;
 private final AuthManager auth;
 public AssistantController(AssistantOrchestrator orchestrator, AuthManager auth) { this.orchestrator = orchestrator; this.auth = auth; }

 public record ChatRequest(String sessionId, String text, String userId) {}
 public record ResetRequest(String sessionId, String userId) {}

 @PostMapping("/chat")
 public TurnResult chat(@RequestBody ChatRequest body, @RequestHeader(value="Authorization", required=false) String authorization) {
  if(body==null || body.text()==null || body.text().isBlank()) throw new IllegalArgumentException("Text is required");
  String user = actingUser(authorization, body.userId());
  return orchestrator.chat(user, body.sessionId(), body.text());
 }

 /** {} → a brand-new session id (plain string). */
 @PostMapping("/reset")
 public String reset(@RequestBody(required=false) ResetRequest body, @RequestHeader(value="Authorization", required=false) String authorization) {
  return orchestrator.reset(actingUser(authorization, body==null ? null : body.userId()));
 }

 private String actingUser(String authorization, String claimedUserId) {
  String user = auth.optionalUser(authorization);
  if(user!=null) AuthManager.requireSameUser(user, claimedUserId); // #7 can't chat as someone else
  return user; // null = guest (an unverified userId without a token is ignored)
 }
}
