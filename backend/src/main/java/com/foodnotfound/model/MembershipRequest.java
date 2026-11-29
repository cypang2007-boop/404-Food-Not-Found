package com.foodnotfound.model;
/** Body of join/leave/remove. userId is optional (token decides, mismatch → 403 NOT_YOU); memberId for remove. */
public class MembershipRequest {
 private String userId, memberId;
 public String getUserId(){return userId;} public void setUserId(String v){userId=v;}
 public String getMemberId(){return memberId;} public void setMemberId(String v){memberId=v;}
}
