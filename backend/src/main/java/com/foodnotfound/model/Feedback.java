package com.foodnotfound.model;

/**
 * One report a student sent about a restaurant (wrong details, closed, …) and what an admin decided:
 * status PENDING, APPROVED or REJECTED, who resolved it and when. Stored in data/feedback.txt.
 */
public class Feedback {
 private String feedbackId, restaurantId, userId, reason, source, status, resolvedBy, createdAt, resolvedAt;
 public String getFeedbackId(){return feedbackId;} public void setFeedbackId(String v){feedbackId=v;}
 public String getRestaurantId(){return restaurantId;} public void setRestaurantId(String v){restaurantId=v;}
 public String getUserId(){return userId;} public void setUserId(String v){userId=v;}
 public String getReason(){return reason;} public void setReason(String v){reason=v;}
 public String getSource(){return source;} public void setSource(String v){source=v;}
 public String getStatus(){return status;} public void setStatus(String v){status=v;}
 public String getResolvedBy(){return resolvedBy;} public void setResolvedBy(String v){resolvedBy=v;}
 public String getCreatedAt(){return createdAt;} public void setCreatedAt(String v){createdAt=v;}
 public String getResolvedAt(){return resolvedAt;} public void setResolvedAt(String v){resolvedAt=v;}
}
