package com.foodnotfound.model;
import com.foodnotfound.util.TimeUtil;

/**
 * #12 public card for GET /api/carpools and the v3 rides board — no member IDs. #27 groupId/pickup/return tell cards apart.
 * v3: seatsLeft 0 = FULL (shown so people see demand), mine (Boolean|null: null when signed out), nearby
 * (Boolean|null: null when no area filter; true = a neighbouring area, not the one asked for), fareEstimate
 * (null when the area's distance is unknown), departureLabel ("Tonight 7:30 pm") and leavesIn ("in 2 h 10 min").
 */
public record GroupSummary(String groupId, String destinationArea, String departureDateTime, String status,
                           int memberCount, int capacity, int seatsLeft, String pickupPoint, String returnBy,
                           Boolean mine, Boolean nearby, FareEstimate fareEstimate, String departureLabel, String leavesIn) {
 /** Old callers: no board flags, no estimate. */
 public static GroupSummary of(CarpoolGroup g) { return of(g, null, null, null); }

 public static GroupSummary of(CarpoolGroup g, FareEstimate fare, Boolean mine, Boolean nearby) {
  java.time.LocalDateTime dep = TimeUtil.parseOrNull(g.getDepartureDateTime());
  return new GroupSummary(g.getGroupId(), g.getDestinationArea(), g.getDepartureDateTime(), g.getStatus(),
   g.getMemberCount(), g.getCapacity(), g.getSeatsLeft(), g.getPickupPoint(), g.getReturnBy(),
   mine, nearby, fare, TimeUtil.departureLabel(dep), TimeUtil.leavesIn(dep));
 }
}
