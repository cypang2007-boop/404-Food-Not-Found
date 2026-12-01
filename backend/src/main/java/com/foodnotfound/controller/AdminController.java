package com.foodnotfound.controller;
import com.foodnotfound.service.AdminRestaurantService;
import com.foodnotfound.service.FeedbackManager;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController @RequestMapping("/api/admin")
public class AdminController {
 private final AdminRestaurantService restaurantService;
 private final FeedbackManager feedbackManager;
 public AdminController(AdminRestaurantService r, FeedbackManager f){restaurantService=r; feedbackManager=f;}

 // Approve a report: mark restaurant REMOVED (hidden from search) and resolve the feedback.
 @PostMapping("/restaurants/{restaurantId}/delete")
 public Map<String,String> deleteRestaurant(@PathVariable String restaurantId, @RequestBody Map<String,String> body){
  String adminId = body.get("adminId");
  String result = restaurantService.setStatus(restaurantId, "REMOVED", adminId);
  String fbId = body.get("feedbackId");
  if (fbId != null && !fbId.isBlank()) feedbackManager.resolve(fbId, adminId, true);
  return Map.of("result", result);
 }

 // Archive / restore based on rest day. Body may pass "date" (yyyy-MM-dd) else today is used.
 @PostMapping("/restaurants/{restaurantId}/archive")
 public Map<String,String> archive(@PathVariable String restaurantId, @RequestBody Map<String,String> body){
  String adminId = body.get("adminId");
  java.time.LocalDate date = body.get("date") == null || body.get("date").isBlank()
   ? java.time.LocalDate.now() : java.time.LocalDate.parse(body.get("date"));
  return Map.of("result", restaurantService.archiveForRestDay(restaurantId, adminId, date));
 }

 // Restore a wrongly removed/archived restaurant.
 @PostMapping("/restaurants/{restaurantId}/restore")
 public Map<String,String> restore(@PathVariable String restaurantId, @RequestBody Map<String,String> body){
  return Map.of("result", restaurantService.setStatus(restaurantId, "ACTIVE", body.get("adminId")));
 }
}
