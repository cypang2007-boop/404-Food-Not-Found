package com.foodnotfound.model;
/** A match suggestion with the explanation the blueprint requires the frontend to display. Flat shape for easy rendering. */
public class MatchResult {
 private CarpoolGroup group;
 private String whyMatched;
 private long minutesFromQuery;
 private int seatsLeft;
 public MatchResult(CarpoolGroup group, String whyMatched, long minutesFromQuery, int seatsLeft) {
  this.group=group; this.whyMatched=whyMatched; this.minutesFromQuery=minutesFromQuery; this.seatsLeft=seatsLeft;
 }
 // flattened getters so the frontend can render one object directly
 public String getGroupId(){return group.getGroupId();}
 public String getDestinationArea(){return group.getDestinationArea();}
 public String getDepartureDateTime(){return group.getDepartureDateTime();}
 public String getStatus(){return group.getStatus();}
 public int getMemberCount(){return group.getMemberCount();}
 public int getCapacity(){return group.getCapacity();}
 public String getWhyMatched(){return whyMatched;}
 public long getMinutesFromQuery(){return minutesFromQuery;}
 public int getSeatsLeft(){return seatsLeft;}
}
