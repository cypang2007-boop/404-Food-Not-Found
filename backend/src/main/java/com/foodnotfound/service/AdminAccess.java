package com.foodnotfound.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Who may use the admin endpoints (Member 3's restaurant removal, feedback inbox, GTFS refresh).
 * An admin is a signed-in student whose ID is listed in admin.student-ids (config.properties,
 * comma-separated). The list is empty by default, so admin actions are refused until it is set.
 */
@Service
public class AdminAccess {
 private final AuthManager auth;
 private final String[] adminIds;

 public AdminAccess(AuthManager auth, @Value("${admin.student-ids:}") String ids) {
  this.auth = auth;
  String[] parts = ids == null ? new String[0] : ids.split(",");
  String[] keep = new String[parts.length];
  int n = 0;
  for(String p : parts) if(!p.isBlank()) keep[n++] = p.trim();
  this.adminIds = new String[n];
  for(int i = 0; i < n; i++) adminIds[i] = keep[i];
 }

 /** Returns the signed-in admin's student ID, or throws (401 not signed in, 403 not an admin). */
 public String requireAdmin(String authorizationHeader) {
  String me = auth.requireUser(authorizationHeader);
  for(String id : adminIds) if(id.equals(me)) return me;
  throw new ForbiddenException("NOT_ADMIN", "Only team admins can do this");
 }
}
