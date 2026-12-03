package com.foodnotfound.controller;
import com.foodnotfound.service.AdminAccess;
import com.foodnotfound.service.AdminRestaurantService;
import com.foodnotfound.service.FeedbackManager;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

/** Member 3's admin actions. The admin is whoever is signed in and listed in admin.student-ids. */
@RestController @RequestMapping("/api/admin")
public class AdminController {
 private final AdminRestaurantService restaurantService;
 private final FeedbackManager feedbackManager;
 private final AdminAccess admins;
 public AdminController(AdminRestaurantService r, FeedbackManager f, AdminAccess a){restaurantService=r; feedbackManager=f; admins=a;}

 // Approve a report: mark restaurant REMOVED (hidden from search) and resolve the feedback.
 @PostMapping("/restaurants/{restaurantId}/delete")
 public Map<String,String> deleteRestaurant(@PathVariable String restaurantId,
                                            @RequestHeader(value="Authorization", required=false) String authHeader,
                                            @RequestBody(required=false) Map<String,String> body){
  String adminId = admins.requireAdmin(authHeader);
  String result = restaurantService.setStatus(restaurantId, "REMOVED", adminId);
  String fbId = body == null ? null : body.get("feedbackId");
  if (fbId != null && !fbId.isBlank()) feedbackManager.resolve(fbId, adminId, true);
  return Map.of("result", result);
 }

 // Archive / restore based on rest day. Body may pass "date" (yyyy-MM-dd) else today is used.
 @PostMapping("/restaurants/{restaurantId}/archive")
 public Map<String,String> archive(@PathVariable String restaurantId,
                                   @RequestHeader(value="Authorization", required=false) String authHeader,
                                   @RequestBody(required=false) Map<String,String> body){
  String adminId = admins.requireAdmin(authHeader);
  String d = body == null ? null : body.get("date");
  java.time.LocalDate date = d == null || d.isBlank() ? java.time.LocalDate.now() : java.time.LocalDate.parse(d);
  return Map.of("result", restaurantService.archiveForRestDay(restaurantId, adminId, date));
 }

 // Restore a wrongly removed/archived restaurant.
 @PostMapping("/restaurants/{restaurantId}/restore")
 public Map<String,String> restore(@PathVariable String restaurantId,
                                   @RequestHeader(value="Authorization", required=false) String authHeader){
  return Map.of("result", restaurantService.setStatus(restaurantId, "ACTIVE", admins.requireAdmin(authHeader)));
 }
}
