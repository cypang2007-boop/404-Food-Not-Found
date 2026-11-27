package com.foodnotfound.controller;
import com.foodnotfound.model.ErrorResponse;
import com.foodnotfound.service.AiHelper;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * POST /api/ai/interpret-carpool — spec §4. AI proposes structured fields; Java has
 * already validated them (validation gate inside AiHelper); the response is always a
 * prefill suggestion plus a confirmation message, never a direct request creation.
 */
@RestController @RequestMapping("/api/ai")
public class AiController {
 private final AiHelper aiHelper;
 public AiController(AiHelper aiHelper) { this.aiHelper = aiHelper; }

 record InterpretRequest(String text) {}

 @PostMapping("/interpret-carpool")
 public AiHelper.Interpretation interpret(@RequestBody InterpretRequest body) {
  if(body==null || body.text()==null || body.text().isBlank())
   throw new IllegalArgumentException("Text is required");
  return aiHelper.interpretCarpool(body.text());
 }

 @ExceptionHandler({IllegalArgumentException.class, IllegalStateException.class})
 public ResponseEntity<ErrorResponse> badRequest(RuntimeException e) {
  return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(new ErrorResponse(e.getMessage()));
 }
}
