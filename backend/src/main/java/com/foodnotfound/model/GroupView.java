package com.foodnotfound.model;
import com.foodnotfound.util.TimeUtil;

/**
 * Members-only view of a group (#34 member list, #32 creator, #33 messageCount/lastMessageId for unread badges).
 * v3 trip card: fareEstimate (labelled estimate, null when the area's distance is unknown), the real fare a
 * member entered (fareTotal, RM, null = not set) and farePerPerson = fareTotal ÷ memberCount rounded UP to
 * RM 0.05 — computed on every read, so it follows joins and leaves. departureLabel / leavesIn for the countdown.
 * Ride back together: backRiders / ownWay (who said what), returnAt (ISO, null = no ride back) and the ride-back
 * fare split among backRiders only. restaurantName: the restaurant the ride goes to (null = an area only).
 */
public record GroupView(String groupId, String requestId, String creatorId, String destinationArea,
                        String departureDateTime, String pickupPoint, String returnBy, int capacity,
                        int memberCount, String[] memberUserIds, int seatsLeft, String status,
                        String closedReason, boolean chatOpen, int messageCount, String lastMessageId,
                        FareEstimate fareEstimate, Double fareTotal, Double farePerPerson,
                        String departureLabel, String leavesIn,
                        String[] backRiders, String[] ownWay, String returnAt,
                        Double backFareTotal, Double backFarePerPerson, String restaurantName,
                        String meetNote, String[] verifiedMemberIds) {
 /** Old callers (tests): no estimate. */
 public static GroupView of(CarpoolGroup g, int messageCount, String lastMessageId) { return of(g, messageCount, lastMessageId, null); }

 public static GroupView of(CarpoolGroup g, int messageCount, String lastMessageId, FareEstimate fare) {
  return of(g, messageCount, lastMessageId, fare, null);
 }

 public static GroupView of(CarpoolGroup g, int messageCount, String lastMessageId, FareEstimate fare, String restaurantName) {
  return of(g, messageCount, lastMessageId, fare, restaurantName, new String[0]);
 }

 /** verified = the members who signed up (or reset their PIN) with a code emailed to their siswamail. */
 public static GroupView of(CarpoolGroup g, int messageCount, String lastMessageId, FareEstimate fare, String restaurantName,
                            String[] verified) {
  String[] members = new String[Math.min(g.getMemberCount(), g.getMemberUserIds().length)];
  for(int i=0;i<members.length;i++) members[i]=g.getMemberUserIds()[i];
  Integer cents = g.getFareCents();
  Double total = cents==null ? null : cents/100.0;
  Double each = cents==null ? null : perPersonCents(cents, g.getMemberCount())/100.0;
  java.time.LocalDateTime dep = TimeUtil.parseOrNull(g.getDepartureDateTime());
  return new GroupView(g.getGroupId(), g.getRequestId(), g.getCreatorId(), g.getDestinationArea(),
   g.getDepartureDateTime(), g.getPickupPoint(), g.getReturnBy(), g.getCapacity(), g.getMemberCount(),
   members, g.getSeatsLeft(), g.getStatus(), g.getClosedReason(), g.isActive(), messageCount, lastMessageId,
   fare, total, each, TimeUtil.departureLabel(dep), TimeUtil.leavesIn(dep),
   g.getBackRiders().clone(), g.getOwnWay().clone(), returnAt(g),
   g.getBackFareCents()==null ? null : g.getBackFareCents()/100.0,
   g.getBackFareCents()==null ? null : perPersonCents(g.getBackFareCents(), g.getBackRiders().length)/100.0,
   restaurantName, g.getMeetNote(), verified==null ? new String[0] : verified);
 }

 /**
  * When the ride back leaves: the departure day at returnBy, or the next day when returnBy is not after the
  * departure time (out at 23:00, back at 01:00). null when there is no ride back.
  */
 public static String returnAt(CarpoolGroup g) {
  java.time.LocalDateTime at = returnDateTime(g);
  return at==null ? null : TimeUtil.minutes(at);
 }
 public static java.time.LocalDateTime returnDateTime(CarpoolGroup g) {
  java.time.LocalDateTime dep = TimeUtil.parseOrNull(g.getDepartureDateTime());
  if(dep==null || g.getReturnBy()==null) return null;
  java.time.LocalTime t;
  try { t = java.time.LocalTime.parse(g.getReturnBy()); } catch(RuntimeException e) { return null; }
  java.time.LocalDateTime at = dep.toLocalDate().atTime(t);
  return at.isAfter(dep) ? at : at.plusDays(1);
 }

 /** Fare share in sen, rounded UP to 5 sen (1840 ÷ 3 = 613.3 → 615) so the shares always cover the fare. */
 public static int perPersonCents(int totalCents, int members) {
  int n = Math.max(members, 1);
  int raw = (totalCents + n - 1) / n;  // ceil to the sen
  return ((raw + 4) / 5) * 5;          // then up to the next 5 sen
 }
}
