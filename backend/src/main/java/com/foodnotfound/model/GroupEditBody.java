package com.foodnotfound.model;
/** #31 PATCH body (creator only). null = unchanged; "" clears returnBy/meetNote. */
public class GroupEditBody {
 private String userId, departureDateTime, pickupPoint, returnBy, meetNote;
 public String getMeetNote(){return meetNote;} public void setMeetNote(String v){meetNote=v;}
 private Integer preferredGroupSize;
 public String getUserId(){return userId;} public void setUserId(String v){userId=v;}
 public String getDepartureDateTime(){return departureDateTime;} public void setDepartureDateTime(String v){departureDateTime=v;}
 public Integer getPreferredGroupSize(){return preferredGroupSize;} public void setPreferredGroupSize(Integer v){preferredGroupSize=v;}
 public String getPickupPoint(){return pickupPoint;} public void setPickupPoint(String v){pickupPoint=v;}
 public String getReturnBy(){return returnBy;} public void setReturnBy(String v){returnBy=v;}
}
