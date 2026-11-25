package com.foodnotfound.service;
import com.foodnotfound.model.Review;
import org.springframework.stereotype.Service;
@Service
public class ReviewManager {
 private final Review[] reviews = new Review[1000];
 private int reviewCount = 0;
 public Review[] getByRestaurant(String id) {
  Review[] temp=new Review[reviewCount]; int n=0;
  for(int i=0;i<reviewCount;i++) if(reviews[i]!=null && id.equals(reviews[i].getRestaurantId())) temp[n++]=reviews[i];
  Review[] out=new Review[n]; for(int i=0;i<n;i++) out[i]=temp[i]; return out;
 }
 public Review add(Review r) {
  if(r.getStarRating()<1 || r.getStarRating()>5) throw new IllegalArgumentException("Rating must be 1–5");
  if(reviewCount>=reviews.length) throw new IllegalStateException("Review storage full");
  reviews[reviewCount++]=r; return r;
 }
 // TODO Member 3: persistence, optional photo upload/reference, timestamp and validation.
}
