package com.foodnotfound.controller;
import com.foodnotfound.service.AdminAccess;
import com.foodnotfound.service.AdminRestaurantService;
import com.foodnotfound.service.FeedbackManager;
import org.springframework.web.bind.annotation.*;

/** Member 3's admin actions. The admin is whoever is signed in and listed in admin.student-ids. */
@RestController @RequestMapping("/api/admin")
public class AdminController {
 private final AdminRestaurantService restaurantService;
 private final FeedbackManager feedbackManager;
 private final AdminAccess admins;
 /** {"result": "..."}: what the admin action did. */
 public record Result(String result) {}
 /** Optional body: the report being approved, or the rest day (yyyy-MM-dd). */
 public record Body(String feedbackId, String date) {}

 public AdminController(AdminRestaurantService r, FeedbackManager f, AdminAccess a){restaurantService=r; feedbackManager=f; admins=a;}

 // Approve a report: mark restaurant REMOVED (hidden from search) and resolve the feedback.
 @PostMapping("/restaurants/{restaurantId}/delete")
 public Result deleteRestaurant(@PathVariable String restaurantId,
                                            @RequestHeader(value="Authorization", required=false) String authHeader,
                                            @RequestBody(required=false) Body body){
  String adminId = admins.requireAdmin(authHeader);
  String result = restaurantService.setStatus(restaurantId, "REMOVED", adminId);
  String fbId = body == null ? null : body.feedbackId();
  if (fbId != null && !fbId.isBlank()) feedbackManager.resolve(fbId, adminId, true);
  return new Result(result);
 }

 // Archive / restore based on rest day. Body may pass "date" (yyyy-MM-dd) else today is used.
 @PostMapping("/restaurants/{restaurantId}/archive")
 public Result archive(@PathVariable String restaurantId,
                                   @RequestHeader(value="Authorization", required=false) String authHeader,
                                   @RequestBody(required=false) Body body){
  String adminId = admins.requireAdmin(authHeader);
  String d = body == null ? null : body.date();
  java.time.LocalDate date = d == null || d.isBlank() ? java.time.LocalDate.now() : java.time.LocalDate.parse(d);
  return new Result(restaurantService.archiveForRestDay(restaurantId, adminId, date));
 }

 // Restore a wrongly removed/archived restaurant.
 @PostMapping("/restaurants/{restaurantId}/restore")
 public Result restore(@PathVariable String restaurantId,
                                   @RequestHeader(value="Authorization", required=false) String authHeader){
  return new Result(restaurantService.setStatus(restaurantId, "ACTIVE", admins.requireAdmin(authHeader)));
 }
}
