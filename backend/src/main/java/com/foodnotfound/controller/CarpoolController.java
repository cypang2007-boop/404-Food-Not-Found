package com.foodnotfound.controller;
import com.foodnotfound.model.*;
import com.foodnotfound.service.*;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController @RequestMapping("/api/carpools")
public class CarpoolController {
 private final CarpoolManager carpoolManager;
 private final ChatManager chatManager;
 public CarpoolController(CarpoolManager cm, ChatManager chat) { carpoolManager=cm; chatManager=chat; }

 @PostMapping
 public CarpoolRequest create(@RequestBody CarpoolRequest r) { return carpoolManager.create(r); }

 @GetMapping
 public CarpoolRequest[] getOpen() { return carpoolManager.getOpenRequests(); }

 @GetMapping("/all")
 public CarpoolRequest[] getAll() { return carpoolManager.getAllRequests(); }

 @GetMapping("/matches")
 public Object matches(@RequestParam String destinationArea, @RequestParam String departureDateTime,
                       @RequestParam(required=false) String userId) {
  // explained shape: group fields flattened at top level + whyMatched/minutesFromQuery/seatsLeft
  return carpoolManager.findExplainedMatches(destinationArea, departureDateTime, userId);
 }

 @GetMapping("/groups/{id}")
 public CarpoolGroup group(@PathVariable String id) {
  CarpoolGroup g = carpoolManager.getGroup(id);
  if(g==null) throw new NotFoundException("Group not found: "+id);
  return g;
 }

 @GetMapping("/groups")
 public CarpoolGroup[] myGroups(@RequestParam String userId) { return carpoolManager.getGroupsFor(userId); }

 @PostMapping("/{id}/join")
 public CarpoolGroup join(@PathVariable String id, @RequestBody MembershipRequest body) {
  return carpoolManager.join(id, body==null?null:body.getUserId());
 }

 @PostMapping("/{id}/leave")
 public CarpoolGroup leave(@PathVariable String id, @RequestBody MembershipRequest body) {
  return carpoolManager.leave(id, body==null?null:body.getUserId());
 }

 @GetMapping("/{id}/messages")
 public GroupMessage[] messages(@PathVariable String id) { return chatManager.getMessages(id); }

 @PostMapping("/{id}/messages")
 public GroupMessage send(@PathVariable String id, @RequestBody MessageBody body) {
  return chatManager.send(id, body==null?null:body.getUserId(), body==null?null:body.getText());
 }

 // Spec §2.6 error contract: 400 validation, 404 unknown, 409 conflict, {"error": msg}
 @ExceptionHandler({IllegalArgumentException.class, IllegalStateException.class})
 public ResponseEntity<ErrorResponse> badRequest(RuntimeException e) {
  return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(new ErrorResponse(e.getMessage()));
 }

 @ExceptionHandler(NotFoundException.class)
 public ResponseEntity<ErrorResponse> notFound(NotFoundException e) {
  return ResponseEntity.status(HttpStatus.NOT_FOUND).body(new ErrorResponse(e.getMessage()));
 }

 @ExceptionHandler(ConflictException.class)
 public ResponseEntity<ErrorResponse> conflict(ConflictException e) {
  return ResponseEntity.status(HttpStatus.CONFLICT).body(new ErrorResponse(e.getMessage()));
 }
}
