package com.foodnotfound.model;
public class CarpoolRequest {
 private String requestId, userId, destinationArea, departureDateTime, status="OPEN";
 private int preferredGroupSize;
 public String getRequestId(){return requestId;} public void setRequestId(String v){requestId=v;}
 public String getUserId(){return userId;} public void setUserId(String v){userId=v;}
 public String getDestinationArea(){return destinationArea;} public void setDestinationArea(String v){destinationArea=v;}
 public String getDepartureDateTime(){return departureDateTime;} public void setDepartureDateTime(String v){departureDateTime=v;}
 public int getPreferredGroupSize(){return preferredGroupSize;} public void setPreferredGroupSize(int v){preferredGroupSize=v;}
 public String getStatus(){return status;} public void setStatus(String v){status=v;}
}
