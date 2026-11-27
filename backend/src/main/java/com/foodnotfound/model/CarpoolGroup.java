package com.foodnotfound.model;
public class CarpoolGroup {
 private String groupId, requestId, destinationArea, departureDateTime, status="OPEN";
 private int capacity, memberCount;
 private String[] memberUserIds = new String[0];
 public boolean isMember(String userId){
  if(userId==null) return false;
  for(int i=0;i<memberCount && i<memberUserIds.length;i++) if(userId.equals(memberUserIds[i])) return true;
  return false;
 }
 public String getGroupId(){return groupId;} public void setGroupId(String v){groupId=v;}
 public String getRequestId(){return requestId;} public void setRequestId(String v){requestId=v;}
 public String getDestinationArea(){return destinationArea;} public void setDestinationArea(String v){destinationArea=v;}
 public String getDepartureDateTime(){return departureDateTime;} public void setDepartureDateTime(String v){departureDateTime=v;}
 public int getCapacity(){return capacity;} public void setCapacity(int v){capacity=v;}
 public int getMemberCount(){return memberCount;} public void setMemberCount(int v){memberCount=v;}
 public String[] getMemberUserIds(){return memberUserIds;} public void setMemberUserIds(String[] v){memberUserIds=v;}
 public String getStatus(){return status;} public void setStatus(String v){status=v;}
}
