package com.foodnotfound.model;
import com.foodnotfound.util.JsonText;

/**
 * A public match suggestion (#12 never contains member IDs). All explanation text is written
 * by Java (#29/#53); AI may only paraphrase it.
 */
public class MatchResult {
 private final String groupId, destinationArea, departureDateTime, status, pickupPoint, returnBy;
 private final int memberCount, capacity, seatsLeft;
 private final String matchType, whyMatched, timeExplanation, returnNote;
 private final long minutesFromQuery;   // signed: + = group leaves after your time
 private final Boolean pickupMatch;     // null when either side has no pickup point
 private final FareEstimate fareEstimate; // v3 "≈ RM x each" (estimate); null when the area's distance is unknown
 private final String departureLabel, leavesIn; // v3 "Tomorrow 7:00 pm", "in 1 day"
 private String restaurantName;                 // the ride's restaurant; null = an area only
 private final String meetNote;                 // the exact meeting spot, or null

 public MatchResult(CarpoolGroup g, String matchType, String whyMatched, long minutesFromQuery,
                    String timeExplanation, Boolean pickupMatch, String returnNote) {
  this(g, matchType, whyMatched, minutesFromQuery, timeExplanation, pickupMatch, returnNote, null);
 }

 public MatchResult(CarpoolGroup g, String matchType, String whyMatched, long minutesFromQuery,
                    String timeExplanation, Boolean pickupMatch, String returnNote, FareEstimate fareEstimate) {
  groupId=g.getGroupId(); destinationArea=g.getDestinationArea(); departureDateTime=g.getDepartureDateTime();
  status=g.getStatus(); pickupPoint=g.getPickupPoint(); returnBy=g.getReturnBy(); meetNote=g.getMeetNote();
  memberCount=g.getMemberCount(); capacity=g.getCapacity(); seatsLeft=g.getSeatsLeft();
  this.matchType=matchType; this.whyMatched=whyMatched; this.minutesFromQuery=minutesFromQuery;
  this.timeExplanation=timeExplanation; this.pickupMatch=pickupMatch; this.returnNote=returnNote;
  this.fareEstimate=fareEstimate;
  java.time.LocalDateTime dep = com.foodnotfound.util.TimeUtil.parseOrNull(departureDateTime);
  departureLabel = com.foodnotfound.util.TimeUtil.departureLabel(dep);
  leavesIn = com.foodnotfound.util.TimeUtil.leavesIn(dep);
 }
 public String getGroupId(){return groupId;}
 public String getDestinationArea(){return destinationArea;}
 public String getDepartureDateTime(){return departureDateTime;}
 public String getStatus(){return status;}
 public int getMemberCount(){return memberCount;}
 public int getCapacity(){return capacity;}
 public int getSeatsLeft(){return seatsLeft;}
 public String getPickupPoint(){return pickupPoint;}
 public String getReturnBy(){return returnBy;}
 public String getMatchType(){return matchType;}
 public String getWhyMatched(){return whyMatched;}
 public long getMinutesFromQuery(){return minutesFromQuery;}
 public String getTimeExplanation(){return timeExplanation;}
 public Boolean getPickupMatch(){return pickupMatch;}
 public String getReturnNote(){return returnNote;}
 public FareEstimate getFareEstimate(){return fareEstimate;}
 public String getDepartureLabel(){return departureLabel;}
 public String getLeavesIn(){return leavesIn;}
 public String getRestaurantName(){return restaurantName;}
 public String getMeetNote(){return meetNote;}
 public void setRestaurantName(String restaurantName){this.restaurantName=restaurantName;}
 /** #97 hand-written JSON for the MATCHES_EXIST error body — the same field names Spring uses for the getters. */
 public JsonText.Obj toJson() {
  return new JsonText.Obj().put("groupId", groupId).put("destinationArea", destinationArea)
   .put("departureDateTime", departureDateTime).put("status", status).put("memberCount", memberCount)
   .put("capacity", capacity).put("seatsLeft", seatsLeft).put("pickupPoint", pickupPoint).put("returnBy", returnBy)
   .put("matchType", matchType).put("whyMatched", whyMatched).put("minutesFromQuery", minutesFromQuery)
   .put("timeExplanation", timeExplanation).put("pickupMatch", pickupMatch).put("returnNote", returnNote)
   .put("fareEstimate", fareEstimate==null ? null : fareEstimate.toJson()).put("departureLabel", departureLabel).put("leavesIn", leavesIn)
   .put("restaurantName", restaurantName).put("meetNote", meetNote);
 }
}
