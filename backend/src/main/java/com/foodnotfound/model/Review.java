package com.foodnotfound.model;
import jakarta.validation.constraints.*;
public class Review {
 private String reviewId;
 @NotBlank private String userId;
 @NotBlank private String restaurantId;
 @Min(1) @Max(5) private int starRating;
 private String comment, photoReference, timestamp;
 public String getReviewId(){return reviewId;} public void setReviewId(String v){reviewId=v;}
 public String getUserId(){return userId;} public void setUserId(String v){userId=v;}
 public String getRestaurantId(){return restaurantId;} public void setRestaurantId(String v){restaurantId=v;}
 public int getStarRating(){return starRating;} public void setStarRating(int v){starRating=v;}
 public String getComment(){return comment;} public void setComment(String v){comment=v;}
 public String getPhotoReference(){return photoReference;} public void setPhotoReference(String v){photoReference=v;}
 public String getTimestamp(){return timestamp;} public void setTimestamp(String v){timestamp=v;}
}
