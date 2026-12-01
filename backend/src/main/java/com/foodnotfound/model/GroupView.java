package com.foodnotfound.model;
import com.foodnotfound.util.TimeUtil;

/**
 * Members-only view of a group (#34 member list, #32 creator, #33 messageCount/lastMessageId for unread badges).
 * v3 trip card: fareEstimate (labelled estimate, null when the area's distance is unknown), the real fare a
 * member entered (fareTotal, RM, null = not set) and farePerPerson = fareTotal ÷ memberCount rounded UP to
 * RM 0.05 — computed on every read, so it follows joins and leaves. departureLabel / leavesIn for the countdown.
 */
public record GroupView(String groupId, String requestId, String creatorId, String destinationArea,
                        String departureDateTime, String pickupPoint, String returnBy, int capacity,
                        int memberCount, String[] memberUserIds, int seatsLeft, String status,
                        String closedReason, boolean chatOpen, int messageCount, String lastMessageId,
                        FareEstimate fareEstimate, Double fareTotal, Double farePerPerson,
                        String departureLabel, String leavesIn) {
 /** Old callers (tests): no estimate. */
 public static GroupView of(CarpoolGroup g, int messageCount, String lastMessageId) { return of(g, messageCount, lastMessageId, null); }

 public static GroupView of(CarpoolGroup g, int messageCount, String lastMessageId, FareEstimate fare) {
  String[] members = new String[Math.min(g.getMemberCount(), g.getMemberUserIds().length)];
  for(int i=0;i<members.length;i++) members[i]=g.getMemberUserIds()[i];
  Integer cents = g.getFareCents();
  Double total = cents==null ? null : cents/100.0;
  Double each = cents==null ? null : perPersonCents(cents, g.getMemberCount())/100.0;
  java.time.LocalDateTime dep = TimeUtil.parseOrNull(g.getDepartureDateTime());
  return new GroupView(g.getGroupId(), g.getRequestId(), g.getCreatorId(), g.getDestinationArea(),
   g.getDepartureDateTime(), g.getPickupPoint(), g.getReturnBy(), g.getCapacity(), g.getMemberCount(),
   members, g.getSeatsLeft(), g.getStatus(), g.getClosedReason(), g.isActive(), messageCount, lastMessageId,
   fare, total, each, TimeUtil.departureLabel(dep), TimeUtil.leavesIn(dep));
 }

 /** Fare share in sen, rounded UP to 5 sen (1840 ÷ 3 = 613.3 → 615) so the shares always cover the fare. */
 public static int perPersonCents(int totalCents, int members) {
  int n = Math.max(members, 1);
  int raw = (totalCents + n - 1) / n;  // ceil to the sen
  return ((raw + 4) / 5) * 5;          // then up to the next 5 sen
 }
}
