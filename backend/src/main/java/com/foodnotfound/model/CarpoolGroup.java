package com.foodnotfound.model;

/**
 * Internal group record. Status: OPEN, FULL (#28), DEPARTED (#5, chat open 3 h), CLOSED.
 * #12 / #97 this internal record is NEVER returned by a controller: public endpoints send GroupSummary or
 * MatchResult (no member IDs), members get GroupView. So no JSON annotation is needed (and none is used —
 * our code has no Jackson); CarpoolApiTest.noEndpointLeaksMemberIds checks it.
 */
public class CarpoolGroup {
 private String restaurantId;            // optional: the destination restaurant (DropoffDirectory resolves its 300 m cluster)
 public String getRestaurantId(){return restaurantId;} public void setRestaurantId(String v){restaurantId=v;}
 private String groupId, requestId, destinationArea, departureDateTime, status="OPEN";
 private String creatorId, pickupPoint, returnBy, closedReason, closedAt;
 private int capacity, memberCount;
 // v3 fare split: the real Grab fare a member typed, in sen (1840 = RM 18.40); null = not set yet.
 // Whole sen (not a double) so "RM 18.40 ÷ 3" is computed exactly.
 private Integer fareCents;
 private String[] memberUserIds = new String[0];
 public boolean isMember(String userId){
  if(userId==null) return false;
  for(int i=0;i<memberCount && i<memberUserIds.length;i++) if(userId.equals(memberUserIds[i])) return true;
  return false;
 }
 public boolean isActive(){ return "OPEN".equals(status) || "FULL".equals(status) || "DEPARTED".equals(status); }
 public int getSeatsLeft(){ return Math.max(capacity-memberCount, 0); }
 public String getGroupId(){return groupId;} public void setGroupId(String v){groupId=v;}
 public String getRequestId(){return requestId;} public void setRequestId(String v){requestId=v;}
 public String getDestinationArea(){return destinationArea;} public void setDestinationArea(String v){destinationArea=v;}
 public String getDepartureDateTime(){return departureDateTime;} public void setDepartureDateTime(String v){departureDateTime=v;}
 public int getCapacity(){return capacity;} public void setCapacity(int v){capacity=v;}
 public int getMemberCount(){return memberCount;} public void setMemberCount(int v){memberCount=v;}
 public String[] getMemberUserIds(){return memberUserIds;} public void setMemberUserIds(String[] v){memberUserIds=v;}
 public String getStatus(){return status;} public void setStatus(String v){status=v;}
 public String getCreatorId(){return creatorId;} public void setCreatorId(String v){creatorId=v;}
 public String getPickupPoint(){return pickupPoint;} public void setPickupPoint(String v){pickupPoint=v;}
 public String getReturnBy(){return returnBy;} public void setReturnBy(String v){returnBy=v;}
 public String getClosedReason(){return closedReason;} public void setClosedReason(String v){closedReason=v;}
 public String getClosedAt(){return closedAt;} public void setClosedAt(String v){closedAt=v;}
 public Integer getFareCents(){return fareCents;} public void setFareCents(Integer v){fareCents=v;}
}
