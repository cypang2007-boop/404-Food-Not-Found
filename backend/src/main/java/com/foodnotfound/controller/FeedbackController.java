package com.foodnotfound.controller;
import com.foodnotfound.model.Feedback;
import com.foodnotfound.service.FeedbackManager;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController @RequestMapping("/api/feedback")
public class FeedbackController {
 private final FeedbackManager manager;
 public FeedbackController(FeedbackManager m){manager=m;}

 // User submits a report (e.g. restaurant closed / data wrong). Goes to all four admins.
 @PostMapping
 public Feedback add(@RequestBody Map<String,String> body){
  return manager.add(body.get("restaurantId"), body.get("userId"), body.get("reason"), body.get("source"));
 }

 // Shared admin inbox: pending reports visible to every admin.
 @GetMapping("/inbox")
 public Feedback[] inbox(@RequestParam String adminId){
  return manager.getInbox(adminId);
 }

 // Admin decision: approve -> caller may then delete/archive the restaurant; reject -> dismiss report.
 @PostMapping("/{feedbackId}/resolve")
 public Feedback resolve(@PathVariable String feedbackId, @RequestBody Map<String,String> body){
  boolean approve = "true".equalsIgnoreCase(body.get("approve"));
  return manager.resolve(feedbackId, body.get("adminId"), approve);
 }
}
