package com.foodnotfound.model;
/** One student's carpool request; also the POST /api/carpools body (userId comes from the token). */
public class CarpoolRequest {
 private String restaurantId;            // optional: the destination restaurant (DropoffDirectory resolves its 300 m cluster)
 public String getRestaurantId(){return restaurantId;} public void setRestaurantId(String v){restaurantId=v;}
 private String requestId, userId, destinationArea, departureDateTime, status="OPEN";
 private int preferredGroupSize;          // #84 TOTAL group size including you, 2–8
 private String pickupPoint, returnBy;    // #25 / #26 optional
 private String closedAt;                 // #46 used to compact old closed records
 private Boolean force;                   // body only: create even though matches exist (#81)
 private String meetNote;                 // body only: the exact meeting spot ("guardhouse"), kept on the group
 public String getMeetNote(){return meetNote;} public void setMeetNote(String v){meetNote=v;}
 public String getRequestId(){return requestId;} public void setRequestId(String v){requestId=v;}
 public String getUserId(){return userId;} public void setUserId(String v){userId=v;}
 public String getDestinationArea(){return destinationArea;} public void setDestinationArea(String v){destinationArea=v;}
 public String getDepartureDateTime(){return departureDateTime;} public void setDepartureDateTime(String v){departureDateTime=v;}
 public int getPreferredGroupSize(){return preferredGroupSize;} public void setPreferredGroupSize(int v){preferredGroupSize=v;}
 public String getStatus(){return status;} public void setStatus(String v){status=v;}
 public String getPickupPoint(){return pickupPoint;} public void setPickupPoint(String v){pickupPoint=v;}
 public String getReturnBy(){return returnBy;} public void setReturnBy(String v){returnBy=v;}
 public String getClosedAt(){return closedAt;} public void setClosedAt(String v){closedAt=v;}
 public Boolean getForce(){return force;} public void setForce(Boolean v){force=v;}
}
