package com.foodnotfound.controller;
import com.foodnotfound.model.Feedback;
import com.foodnotfound.service.AdminAccess;
import com.foodnotfound.service.AuthManager;
import com.foodnotfound.service.FeedbackManager;
import org.springframework.web.bind.annotation.*;

/** Member 3's reports ("this place closed", "wrong price"). Reporters and admins are taken from the sign-in token. */
@RestController @RequestMapping("/api/feedback")
public class FeedbackController {
 private final FeedbackManager manager;
 private final AuthManager auth;
 private final AdminAccess admins;
 /** A student's report: which restaurant, why, and where in the app it came from. */
 public record ReportBody(String restaurantId, String reason, String source) {}
 /** An admin's decision: approve true/false. */
 public record ResolveBody(String approve) {}

 public FeedbackController(FeedbackManager m, AuthManager a, AdminAccess ad){manager=m; auth=a; admins=ad;}

 // A signed-in student submits a report; it goes to the shared admin inbox.
 @PostMapping
 public Feedback add(@RequestHeader(value="Authorization", required=false) String authHeader,
                     @RequestBody(required=false) ReportBody body){
  String me = auth.requireUser(authHeader);
  if(body == null) throw new IllegalArgumentException("Report details are required");
  return manager.add(body.restaurantId(), me, body.reason(), body.source());
 }

 // Shared admin inbox: pending reports visible to every admin.
 @GetMapping("/inbox")
 public Feedback[] inbox(@RequestHeader(value="Authorization", required=false) String authHeader){
  return manager.getInbox(admins.requireAdmin(authHeader));
 }

 // Admin decision: approve -> caller may then delete/archive the restaurant; reject -> dismiss report.
 @PostMapping("/{feedbackId}/resolve")
 public Feedback resolve(@PathVariable String feedbackId,
                         @RequestHeader(value="Authorization", required=false) String authHeader,
                         @RequestBody(required=false) ResolveBody body){
  String adminId = admins.requireAdmin(authHeader);
  boolean approve = body != null && "true".equalsIgnoreCase(body.approve());
  return manager.resolve(feedbackId, adminId, approve);
 }
}
