package com.foodnotfound.service;
import com.foodnotfound.model.CarpoolGroup;
import com.foodnotfound.model.CarpoolRequest;
import com.foodnotfound.model.FareEstimate;
import com.foodnotfound.model.GroupSummary;
import com.foodnotfound.model.GroupView;
import com.foodnotfound.model.MatchResult;
import com.foodnotfound.model.RidesBoard;
import com.foodnotfound.util.AreaDirectory;
import com.foodnotfound.util.FileStore;
import com.foodnotfound.util.TimeUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import jakarta.annotation.PostConstruct;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Carpool core: requests, groups, matching, lifecycle (spec v2 §3).
 * Assignment rule: plain arrays + separate counters, TXT persistence.
 * #6/#48 every public method is synchronized, so the last seat can only be taken once.
 */
@Service
public class CarpoolManager {
 /** ChatManager listens for SYSTEM messages (#33) and closures (#41 purge). */
 public interface Events { void systemMessage(String groupId, String text); void groupClosed(String groupId); }

 private static final int MAX_RECORDS = 500;
 private static final int CONFLICT_MINUTES = 60;      // #23 TIME_CONFLICT window
 private static final int CHAT_HOURS_AFTER = 3;       // #5 DEPARTED keeps chat open 3 h
 private static final int KEEP_CLOSED_HOURS = 24;     // #42/#46 recently finished, then compacted
 private static final int MAX_DAYS_AHEAD = 14;
 private static final Pattern STUDENT_ID = Pattern.compile("^\\d{8}$");
 private static final Pattern DATE_TIME = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}(:\\d{2}(\\.\\d{1,9})?)?$");
 private static final Pattern ZONED = Pattern.compile(".*T.*(Z|[+-]\\d{2}(:?\\d{2})?)$", Pattern.CASE_INSENSITIVE);
 private static final Pattern HH_MM = Pattern.compile("^(\\d{1,2}):(\\d{2})$");
 private static final DateTimeFormatter NICE = DateTimeFormatter.ofPattern("EEE d MMM, h:mm a", Locale.ENGLISH); // 12 h like the UI (QA round 2)

 private CarpoolRequest[] requests = new CarpoolRequest[MAX_RECORDS];
 private int requestCount = 0;
 private CarpoolGroup[] groups = new CarpoolGroup[MAX_RECORDS];
 private int groupCount = 0;
 private int nextRequestId = 1, nextGroupId = 1;

 private final Path requestsFile, groupsFile, countersFile;
 private final int timeToleranceMinutes, minLeadMinutes;
 private final FareEstimate.Rates fareRates; // v3 rides.grab.* — estimate only, never a live price
 private Events events;

 public CarpoolManager(int timeToleranceMinutes, String dataDir) { this(timeToleranceMinutes, 15, dataDir); }

 public CarpoolManager(int timeToleranceMinutes, int minLeadMinutes, String dataDir) {
  this(timeToleranceMinutes, minLeadMinutes, dataDir, FareEstimate.Rates.DEFAULT.base(),
   FareEstimate.Rates.DEFAULT.perKmMin(), FareEstimate.Rates.DEFAULT.perKmMax());
 }

 @Autowired
 public CarpoolManager(@Value("${carpool.time.tolerance.minutes:30}") int timeToleranceMinutes,
                       @Value("${carpool.min.lead.minutes:15}") int minLeadMinutes,
                       @Value("${carpool.data.dir:../data}") String dataDir,
                       @Value("${rides.grab.base:5}") double grabBase,
                       @Value("${rides.grab.per-km-min:1.0}") double grabPerKmMin,
                       @Value("${rides.grab.per-km-max:1.6}") double grabPerKmMax) {
  this.timeToleranceMinutes = timeToleranceMinutes;
  this.minLeadMinutes = minLeadMinutes;
  this.fareRates = new FareEstimate.Rates(grabBase, grabPerKmMin, grabPerKmMax);
  this.requestsFile = Path.of(dataDir, "carpool_requests.txt");
  this.groupsFile = Path.of(dataDir, "carpool_groups.txt");
  this.countersFile = Path.of(dataDir, "carpool_counters.txt"); // #11 ids never reused after compaction
 }

 public synchronized void setEvents(Events e) { events = e; }

 /** AI plan B: departed rides are copied here so the history outlives the 24 h clean-up (null in plain tests). */
 private RideHistory history;
 public synchronized void setHistory(RideHistory h) { history = h; }
 private void remember(CarpoolGroup g) { if(history!=null) history.record(g, restaurantName(g)); }

 /** Cluster / zone matching from the restaurant dataset. Optional: without it, matching uses area names only. */
 private DropoffDirectory dropoffs;
 @Autowired(required = false)
 public synchronized void setDropoffs(DropoffDirectory d) { dropoffs = d; }
 public int getTimeToleranceMinutes() { return timeToleranceMinutes; }
 public int getMinLeadMinutes() { return minLeadMinutes; }
 public FareEstimate.Rates getFareRates() { return fareRates; }

 /** v3 "≈ RM x each" for a group: full group (capacity) and as it stands now (members). Null when the area's km is unknown. */
 public FareEstimate fareEstimate(CarpoolGroup g) {
  if(g==null) return null;
  DropoffDirectory.Place place = dropoffs==null ? null : dropoffs.forRestaurant(g.getRestaurantId());
  if(place!=null) // the real drop-off cluster: KL Gate → cluster centre × road factor (still an estimate)
   return FareEstimate.ofKm(Math.round(dropoffs.roadKmFromGate(place)*10)/10.0, g.getCapacity(), g.getMemberCount(), fareRates);
  return FareEstimate.of(g.getDestinationArea(), g.getCapacity(), g.getMemberCount(), fareRates);
 }

 /** The members-only view with the fare estimate filled in (controller + assistant use the same numbers). */
 public GroupView view(CarpoolGroup g, int messageCount, String lastMessageId) {
  return GroupView.of(g, messageCount, lastMessageId, fareEstimate(g), restaurantName(g), verifiedMembers(g));
 }

 // Rides plan #9: who in a group proved their siswamail (AuthManager knows; null in plain tests → nobody shown)
 private AuthManager auth;
 @org.springframework.beans.factory.annotation.Autowired(required=false)
 public void setAuth(AuthManager auth) { this.auth = auth; }

 /** The members who signed up (or reset their PIN) with a code emailed to their siswamail. */
 private String[] verifiedMembers(CarpoolGroup g) {
  if(auth==null) return new String[0];
  String[] tmp = new String[g.getMemberCount()]; int n = 0;
  for(int i=0;i<g.getMemberCount() && i<g.getMemberUserIds().length;i++)
   if(auth.isEmailVerified(g.getMemberUserIds()[i])) tmp[n++] = g.getMemberUserIds()[i];
  String[] out = new String[n];
  for(int i=0;i<n;i++) out[i] = tmp[i];
  return out;
 }

 /** The name of the restaurant the ride goes to; null when it has none or the dataset doesn't know it. */
 public String restaurantName(CarpoolGroup g) {
  return g==null || dropoffs==null ? null : dropoffs.nameOf(g.getRestaurantId());
 }

 @PostConstruct
 public synchronized void load() {
  requestCount=0; groupCount=0;
  for(String line: FileStore.readLines(requestsFile)) {
   CarpoolRequest r = parseRequest(line);
   if(r!=null && requestCount<requests.length) { requests[requestCount++]=r; nextRequestId=Math.max(nextRequestId, idNumber(r.getRequestId())+1); }
  }
  for(String line: FileStore.readLines(groupsFile)) {
   CarpoolGroup g = parseGroup(line);
   if(g!=null && groupCount<groups.length) { groups[groupCount++]=g; nextGroupId=Math.max(nextGroupId, idNumber(g.getGroupId())+1); }
  }
  String[] c = FileStore.readLines(countersFile);
  if(c.length>0) {
   String[] f = c[0].split("\\|");
   try { nextRequestId=Math.max(nextRequestId, Integer.parseInt(f[0].trim()));
         nextGroupId=Math.max(nextGroupId, Integer.parseInt(f[1].trim())); } catch(RuntimeException ignored) {}
  }
  if(refreshAll()) saveAll();
 }

 // ================= create =================
 /** Direct Java create (console, tests): no MATCHES_EXIST check. */
 public CarpoolRequest create(CarpoolRequest r) { return create(r, true); }

 /** Create a request + its group. force=false → 409 MATCHES_EXIST when same-area groups already fit (#81). */
 public synchronized CarpoolRequest create(CarpoolRequest r, boolean force) {
  createGroup(r, force);
  return r;
 }

 /** Same as create(r, force) but returns the auto-created group (for the API's GroupView). */
 public synchronized CarpoolGroup createGroup(CarpoolRequest r, boolean force) {
  if(r==null) throw new IllegalArgumentException("Request body is required");
  String user = requireStudentId(r.getUserId());
  String area = cleanArea(r.getDestinationArea());
  LocalDateTime dep = validateDeparture(r.getDepartureDateTime());
  validateSize(r.getPreferredGroupSize());
  String pickup = cleanPickup(r.getPickupPoint());
  String returnBy = cleanReturnBy(r.getReturnBy());
  String restaurantId = cleanRestaurantId(r.getRestaurantId());
  String meetNote = cleanMeetNote(r.getMeetNote());
  if(refreshAll()) saveAll();
  for(int i=0;i<groupCount;i++) { // #23 same creator, same area, same time → edit the old one instead
   CarpoolGroup g = groups[i];
   if(g.isActive() && user.equals(g.getCreatorId()) && AreaDirectory.sameArea(area, g.getDestinationArea())
      && Math.abs(minutesBetween(dep, departureOf(g)))<=timeToleranceMinutes)
    throw new ConflictException("DUPLICATE_GROUP", "You already created a ride to "+g.getDestinationArea()
     +" at "+nice(departureOf(g))+" — edit that group instead of making a new one.").withGroupId(g.getGroupId());
  }
  checkTimeConflict(user, dep, null);
  if(!force) {
   MatchResult[] same = collectMatches(area, dep, timeToleranceMinutes, timeToleranceMinutes, pickup, user, true, restaurantId);
   if(same.length>0) throw new ConflictException("MATCHES_EXIST", (same.length==1
     ? "1 group already goes to "+area+" around then — join it, or create yours anyway."
     : same.length+" groups already go to "+area+" around then — join one, or create yours anyway.")).withMatches(same);
  }
  ensureRoom();
  r.setRequestId("CR-"+nextRequestId++);
  r.setUserId(user); r.setDestinationArea(area); r.setDepartureDateTime(TimeUtil.minutes(dep));
  r.setPickupPoint(pickup); r.setReturnBy(returnBy); r.setStatus("OPEN"); r.setClosedAt(null); r.setForce(null);
  r.setRestaurantId(restaurantId);
  requests[requestCount++]=r;
  CarpoolGroup g = new CarpoolGroup();
  g.setGroupId("GR-"+nextGroupId++);
  g.setRequestId(r.getRequestId()); g.setCreatorId(user);
  g.setDestinationArea(area); g.setDepartureDateTime(r.getDepartureDateTime());
  g.setPickupPoint(pickup); g.setReturnBy(returnBy); g.setRestaurantId(restaurantId); g.setMeetNote(meetNote);
  if(returnBy!=null) g.setBackRiders(new String[]{user}); // whoever plans the ride back is riding it
  g.setCapacity(r.getPreferredGroupSize());
  g.setMemberUserIds(new String[]{user}); g.setMemberCount(1);
  g.setStatus("OPEN");
  groups[groupCount++]=g;
  FileStore.appendLine(requestsFile, toLine(r));
  FileStore.appendLine(groupsFile, toLine(g));
  saveCounters();
  return g;
 }

 // ================= reads =================
 public synchronized CarpoolRequest[] getOpenRequests() {
  if(refreshAll()) saveAll();
  CarpoolRequest[] temp=new CarpoolRequest[requestCount]; int n=0;
  for(int i=0;i<requestCount;i++) if("OPEN".equals(requests[i].getStatus())) temp[n++]=requests[i];
  return copy(temp, n);
 }

 public synchronized CarpoolRequest[] getAllRequests() {
  CarpoolRequest[] out=new CarpoolRequest[requestCount];
  for(int i=0;i<requestCount;i++) out[i]=requests[i];
  return out;
 }

 /** Group by id (case-insensitive, #11) with an up-to-date status; null if unknown. No membership check. */
 public synchronized CarpoolGroup getGroup(String groupId) {
  if(refreshAll()) saveAll();
  return findGroup(groupId);
 }

 /** Members-only read (403 NOT_MEMBER), 404 when unknown. */
 public synchronized CarpoolGroup getGroupFor(String groupId, String userId) {
  CarpoolGroup g = requireGroup(groupId);
  if(!g.isMember(userId)) throw new ForbiddenException("NOT_MEMBER", "Only members of this ride can see it");
  return g;
 }

 /** True while members may chat: OPEN, FULL or DEPARTED (#5). */
 public synchronized boolean isChatOpen(String groupId) {
  CarpoolGroup g = getGroup(groupId);
  return g!=null && g.isActive();
 }

 /** My groups: active ones + groups finished (TRIP_FINISHED) in the last 24 h where I'm still a member (#42). */
 public synchronized CarpoolGroup[] getGroupsFor(String userId) {
  if(refreshAll()) saveAll();
  CarpoolGroup[] temp=new CarpoolGroup[groupCount]; int n=0;
  for(int i=0;i<groupCount;i++) if(groups[i].isMember(userId)) temp[n++]=groups[i];
  return copy(temp, n);
 }

 /** Public board: OPEN groups only (no FULL/DEPARTED/CLOSED). */
 public synchronized CarpoolGroup[] getOpenGroups() {
  if(refreshAll()) saveAll();
  CarpoolGroup[] temp=new CarpoolGroup[groupCount]; int n=0;
  for(int i=0;i<groupCount;i++) if("OPEN".equals(groups[i].getStatus())) temp[n++]=groups[i];
  return copy(temp, n);
 }

 // ================= matching (#3 #4 #24 #25 #29) =================
 /** Same-area groups inside the default ±tolerance window (outing plan / console). */
 public synchronized CarpoolGroup[] findMatches(String destinationArea, String departureDateTime, String requesterId) {
  MatchResult[] m = findExplainedMatches(destinationArea, departureDateTime, null, null, null, requesterId);
  CarpoolGroup[] temp = new CarpoolGroup[m.length]; int n=0;
  for(MatchResult r:m) if(rank(r)<2) temp[n++]=findGroup(r.getGroupId());
  return copy(temp, n);
 }

 public synchronized MatchResult[] findExplainedMatches(String destinationArea, String departureDateTime, String requesterId) {
  return findExplainedMatches(destinationArea, departureDateTime, null, null, null, requesterId);
 }

 /** SAME_AREA first, then NEARBY_AREA; signed window −flexBefore ≤ diff ≤ +flexAfter (#24). */
 public synchronized MatchResult[] findExplainedMatches(String destinationArea, String departureDateTime,
                                                        Integer flexBefore, Integer flexAfter, String pickup, String requesterId) {
  return findExplainedMatches(destinationArea, departureDateTime, flexBefore, flexAfter, pickup, requesterId, null);
 }

 /** Same, ranked by drop-off when the destination restaurant is known: same 300 m cluster, same zone, nearby zone. */
 public synchronized MatchResult[] findExplainedMatches(String destinationArea, String departureDateTime,
                                                        Integer flexBefore, Integer flexAfter, String pickup,
                                                        String requesterId, String restaurantId) {
  String area = cleanArea(destinationArea);
  // lenient for searching: an id the dataset doesn't place just means "match by area name"
  String rid = dropoffs!=null && dropoffs.knowsRestaurant(restaurantId) ? restaurantId.strip() : null;
  LocalDateTime q = parseDeparture(departureDateTime);
  int before = flex(flexBefore, "flexBeforeMinutes"), after = flex(flexAfter, "flexAfterMinutes");
  String pk = cleanPickup(pickup);
  if(refreshAll()) saveAll();
  return collectMatches(area, q, before, after, pk, requesterId, false, rid);
 }

 /** Same area, outside the normal window but within ±windowMinutes — labelled as such (#53). */
 public synchronized MatchResult[] findWiderMatches(String destinationArea, String departureDateTime, int windowMinutes, String requesterId) {
  String area = cleanArea(destinationArea);
  LocalDateTime q = parseDeparture(departureDateTime);
  int window = Math.min(Math.max(windowMinutes, 0), 24*60);
  if(refreshAll()) saveAll();
  MatchResult[] temp = new MatchResult[groupCount]; int n=0;
  String outside = " — outside your ±"+timeToleranceMinutes+" min window";
  for(int i=0;i<groupCount;i++) {
   CarpoolGroup g = groups[i];
   if(!joinableBy(g, requesterId) || !AreaDirectory.sameArea(area, g.getDestinationArea())) continue;
   long diff = minutesBetween(q, departureOf(g));
   if(Math.abs(diff)<=timeToleranceMinutes || Math.abs(diff)>window) continue;
   temp[n++] = new MatchResult(g, "SAME_AREA", "Same area: "+g.getDestinationArea()+outside, diff,
    timeExplanation(diff)+outside, null, returnNote(g), fareEstimate(g));
  }
  MatchResult[] out = copy(temp, n);
  sort(out);
  return out;
 }

 private MatchResult[] collectMatches(String area, LocalDateTime q, int before, int after, String pickup,
                                      String requesterId, boolean sameOnly, String restaurantId) {
  MatchResult[] temp = new MatchResult[groupCount]; int n=0;
  DropoffDirectory.Place mine = dropoffs==null ? null : dropoffs.resolve(restaurantId, area);
  for(int i=0;i<groupCount;i++) {
   CarpoolGroup g = groups[i];
   if(!joinableBy(g, requesterId)) continue;
   String[] tier = placeTier(mine, g, area, sameOnly); // {matchType, whyMatched} or null
   if(tier==null) continue;
   long diff = minutesBetween(q, departureOf(g)); // + = group leaves after your time
   if(diff < -before || diff > after) continue;
   Boolean pickupMatch = pickup==null || g.getPickupPoint()==null ? null
    : AreaDirectory.key(pickup).equals(AreaDirectory.key(g.getPickupPoint()));
   temp[n] = new MatchResult(g, tier[0], tier[1], diff, timeExplanation(diff), pickupMatch, returnNote(g), fareEstimate(g));
   temp[n++].setRestaurantName(restaurantName(g));
  }
  MatchResult[] out = copy(temp, n);
  sort(out);
  return out;
 }

 /**
  * Java decides how close two destinations are. With both drop-offs known from the dataset:
  * same 300 m cluster → SAME_DROPOFF, same draft zone → SAME_AREA, centres ≤ 1.5 km → NEARBY_AREA, else no match.
  * Otherwise (a free-text place on either side) the AreaDirectory names decide, as before.
  */
 private String[] placeTier(DropoffDirectory.Place mine, CarpoolGroup g, String area, boolean sameOnly) {
  DropoffDirectory.Place theirs = dropoffs==null ? null : dropoffs.resolve(g.getRestaurantId(), g.getDestinationArea());
  if(mine!=null && theirs!=null) {
   switch(dropoffs.compare(mine, theirs)) {
    case SAME_DROPOFF: return new String[]{"SAME_DROPOFF",
     "Same drop-off in "+theirs.zoneName()+": the places are within about a 300 m walk (approximate, check access)"};
    case SAME_ZONE: return new String[]{"SAME_AREA", "Same zone: "+theirs.zoneName()+" (approximate area)"};
    case NEARBY_ZONE: return sameOnly ? null : new String[]{"NEARBY_AREA", "Nearby: "+theirs.zoneName()+", about "
     +oneDecimal(dropoffs.kmBetween(mine, theirs))+" km from yours — not the same drop-off"};
    default: return null;
   }
  }
  boolean same = AreaDirectory.sameArea(area, g.getDestinationArea());
  if(same) return new String[]{"SAME_AREA", "Same area: "+g.getDestinationArea()};
  if(!sameOnly && AreaDirectory.areNeighbours(area, g.getDestinationArea()))
   return new String[]{"NEARBY_AREA", "Nearby area: "+g.getDestinationArea()+" (next to "+area+") — not the same destination"};
  return null;
 }

 private static String oneDecimal(double v) { return String.format(Locale.ROOT, "%.1f", v); }

 /** Optional destination restaurant: blank → null; must be a restaurant the dataset places (when it's loaded). */
 private String cleanRestaurantId(String raw) {
  if(raw==null || raw.isBlank()) return null;
  String id = raw.strip();
  if(id.length()>40 || !id.matches("[A-Za-z0-9._:-]+")) throw new IllegalArgumentException("Restaurant ID is not valid");
  if(dropoffs!=null && !dropoffs.knowsRestaurant(id))
   throw new IllegalArgumentException("That restaurant isn't in the restaurant list — pick it from Discover");
  return id;
 }

 private boolean joinableBy(CarpoolGroup g, String requesterId) {
  return "OPEN".equals(g.getStatus()) && g.getSeatsLeft()>0 && !g.isMember(requesterId);
 }

 // insertion sort: SAME_DROPOFF, then SAME_AREA (same zone), then NEARBY; |diff|, pickup match, seats left desc
 private static void sort(MatchResult[] a) {
  for(int i=1;i<a.length;i++) {
   MatchResult key=a[i]; int j=i-1;
   while(j>=0 && compare(a[j], key)>0) { a[j+1]=a[j]; j--; }
   a[j+1]=key;
  }
 }
 private static int compare(MatchResult a, MatchResult b) {
  int ta = rank(a), tb = rank(b);
  if(ta!=tb) return Integer.compare(ta, tb);
  long da = Math.abs(a.getMinutesFromQuery()), db = Math.abs(b.getMinutesFromQuery());
  if(da!=db) return Long.compare(da, db);
  int pa = Boolean.TRUE.equals(a.getPickupMatch())?0:1, pb = Boolean.TRUE.equals(b.getPickupMatch())?0:1;
  if(pa!=pb) return Integer.compare(pa, pb);
  return Integer.compare(b.getSeatsLeft(), a.getSeatsLeft());
 }

 static int rank(MatchResult m) {
  return switch(m.getMatchType()) { case "SAME_DROPOFF" -> 0; case "SAME_AREA" -> 1; default -> 2; };
 }

 static String timeExplanation(long diff) {
  if(diff==0) return "leaves at your exact time";
  return "leaves "+duration(Math.abs(diff))+(diff>0 ? " after" : " before")+" your time";
 }
 private static String duration(long min) {
  if(min<60) return min+" min";
  return (min/60)+" h"+(min%60==0 ? "" : " "+(min%60)+" min");
 }
 private static String returnNote(CarpoolGroup g) { // #26
  return g.getReturnBy()==null ? null : "This group plans to head back by "+g.getReturnBy();
 }

 // ================= membership =================
 /** Join: explicit only; codes GROUP_CLOSED, DEPARTED, ALREADY_MEMBER, GROUP_FULL, TIME_CONFLICT. */
 public synchronized CarpoolGroup join(String groupId, String userId) {
  String user = requireStudentId(userId);
  CarpoolGroup g = requireGroup(groupId);
  if("CLOSED".equals(g.getStatus())) throw new ConflictException("GROUP_CLOSED", "This group is closed");
  if("DEPARTED".equals(g.getStatus())) throw new ConflictException("DEPARTED", "This group has already left").withGroupId(g.getGroupId());
  if(g.isMember(user)) throw new ConflictException("ALREADY_MEMBER", "You're already in this group").withGroupId(g.getGroupId());
  if(g.getSeatsLeft()<=0) throw new ConflictException("GROUP_FULL", "This group is full").withGroupId(g.getGroupId());
  checkTimeConflict(user, departureOf(g), g.getGroupId());
  String[] members = new String[g.getMemberCount()+1];
  for(int i=0;i<g.getMemberCount();i++) members[i]=g.getMemberUserIds()[i];
  members[g.getMemberCount()]=user;
  g.setMemberUserIds(members); g.setMemberCount(members.length);
  refresh(g); // may become FULL (#28)
  saveGroups();
  system(g, user+" joined the group ("+g.getMemberCount()+"/"+g.getCapacity()+")");
  return g;
 }

 /** Leave; last one out closes the group (EVERYONE_LEFT); a leaving creator hands over (#32). */
 public synchronized CarpoolGroup leave(String groupId, String userId) {
  String user = requireStudentId(userId);
  CarpoolGroup g = requireGroup(groupId);
  if(!g.isMember(user)) throw new ForbiddenException("NOT_MEMBER", "You're not a member of this ride");
  boolean wasCreator = user.equals(g.getCreatorId());
  removeMember(g, user);
  if("CLOSED".equals(g.getStatus())) { saveGroups(); return g; } // finished trip: just drop it from my list
  if(g.getMemberCount()==0) {
   close(g, "EVERYONE_LEFT", TimeUtil.stamp());
   saveAll();
   return g;
  }
  refresh(g);
  if(wasCreator) {
   g.setCreatorId(g.getMemberUserIds()[0]);
   saveGroups();
   system(g, user+" left the group. "+g.getCreatorId()+" is now the creator.");
  } else {
   saveGroups();
   system(g, user+" left the group ("+g.getMemberCount()+"/"+g.getCapacity()+")");
  }
  return g;
 }

 /** Apply the normal leave and creator-handoff rules to every current active ride for a student. */
 public synchronized void leaveAllActiveGroups(String userId) {
  String user = requireStudentId(userId);
  for(int i=0;i<groupCount;i++) {
   CarpoolGroup group = groups[i];
   if(group.isActive() && group.isMember(user)) leave(group.getGroupId(), user);
  }
 }

 /** #32 creator removes a member. */
 public synchronized CarpoolGroup removeMember(String groupId, String creatorId, String memberId) {
  String actor = requireStudentId(creatorId);
  CarpoolGroup g = requireGroup(groupId);
  if(!g.isActive()) throw new ConflictException("GROUP_CLOSED", "This group is closed");
  requireCreator(g, actor);
  String target = memberId==null ? "" : memberId.trim();
  if(target.isEmpty()) throw new IllegalArgumentException("memberId is required");
  if(target.equals(actor)) throw new IllegalArgumentException("You can't remove yourself — use Leave instead");
  if(!g.isMember(target)) throw new NotFoundException("MEMBER_NOT_FOUND", target+" is not in this group");
  removeMember(g, target);
  refresh(g);
  saveGroups();
  system(g, target+" was removed by the creator");
  return g;
 }

 /** #31 creator edits departure / size / pickup / returnBy. null = unchanged, "" clears pickup/returnBy. */
 public synchronized CarpoolGroup edit(String groupId, String creatorId, String departureDateTime,
                                       Integer preferredGroupSize, String pickupPoint, String returnBy) {
  return edit(groupId, creatorId, departureDateTime, preferredGroupSize, pickupPoint, returnBy, null);
 }

 /** The same, plus the exact meeting spot (null = unchanged, "" clears it). */
 public synchronized CarpoolGroup edit(String groupId, String creatorId, String departureDateTime,
                                       Integer preferredGroupSize, String pickupPoint, String returnBy, String meetNote) {
  String actor = requireStudentId(creatorId);
  CarpoolGroup g = requireGroup(groupId);
  if("CLOSED".equals(g.getStatus())) throw new ConflictException("GROUP_CLOSED", "This group is closed");
  if("DEPARTED".equals(g.getStatus())) throw new ConflictException("DEPARTED", "This group has already left — it can't be edited");
  requireCreator(g, actor);
  if(departureDateTime==null && preferredGroupSize==null && pickupPoint==null && returnBy==null && meetNote==null)
   throw new IllegalArgumentException("Nothing to change — send departureDateTime, preferredGroupSize, pickupPoint, returnBy or meetNote");
  String newDep = g.getDepartureDateTime(), newPickup = g.getPickupPoint(), newReturn = g.getReturnBy(), newNote = g.getMeetNote();
  int newSize = g.getCapacity();
  if(departureDateTime!=null) {
   LocalDateTime d = validateDeparture(departureDateTime);
   newDep = TimeUtil.minutes(d);
   if(!newDep.equals(g.getDepartureDateTime())) checkTimeConflict(actor, d, g.getGroupId());
  }
  if(preferredGroupSize!=null) {
   validateSize(preferredGroupSize);
   if(preferredGroupSize<g.getMemberCount())
    throw new IllegalArgumentException("Group size can't be below the current "+g.getMemberCount()+" members");
   newSize = preferredGroupSize;
  }
  if(pickupPoint!=null) newPickup = cleanPickup(pickupPoint);
  if(returnBy!=null) newReturn = cleanReturnBy(returnBy);
  if(meetNote!=null) newNote = cleanMeetNote(meetNote);
  StringBuilder changes = new StringBuilder();
  if(!newDep.equals(g.getDepartureDateTime())) change(changes, "departure "+nice(departureOf(g))+" → "+nice(LocalDateTime.parse(newDep)));
  if(newSize!=g.getCapacity()) change(changes, "group size "+g.getCapacity()+" → "+newSize);
  if(!same(newPickup, g.getPickupPoint())) change(changes, newPickup==null ? "pickup point removed" : "pickup "+orDash(g.getPickupPoint())+" → "+newPickup);
  if(!same(newReturn, g.getReturnBy())) change(changes, newReturn==null ? "return time removed" : "back by "+orDash(g.getReturnBy())+" → "+newReturn);
  if(!same(newNote, g.getMeetNote())) change(changes, newNote==null ? "meeting spot removed" : "meeting spot: "+newNote);
  if(changes.length()==0) return g;
  g.setDepartureDateTime(newDep); g.setCapacity(newSize); g.setPickupPoint(newPickup); g.setReturnBy(newReturn); g.setMeetNote(newNote);
  if(newReturn==null) { g.setBackRiders(null); g.setOwnWay(null); g.setBackFareCents(null); } // no ride back any more
  CarpoolRequest r = findRequest(g.getRequestId());
  if(r!=null) { r.setDepartureDateTime(newDep); r.setPreferredGroupSize(newSize); r.setPickupPoint(newPickup); r.setReturnBy(newReturn); }
  refresh(g);
  saveAll();
  system(g, "The creator changed the plan: "+changes);
  return g;
 }

 // ================= v3 fare split =================
 private static final int MIN_FARE_CENTS = 50, MAX_FARE_CENTS = 50000;

 /**
  * Any member records the real Grab fare once (no payments in the app); null clears it. Posts a SYSTEM
  * message "26005281 set the Grab fare: RM 18.40 ÷ 3 = RM 6.15 each". The per-person share is NOT stored —
  * GroupView recomputes it from memberCount on every read, so it follows joins and leaves.
  * 403 NOT_MEMBER for outsiders, 409 GROUP_CLOSED once the chat is closed, 400 outside RM 0.50–500.
  */
 public synchronized CarpoolGroup setFare(String groupId, String userId, Integer cents) {
  String user = requireStudentId(userId);
  CarpoolGroup g = requireGroup(groupId);
  if(!g.isActive()) throw new ConflictException("GROUP_CLOSED", "This group is closed");
  if(!g.isMember(user)) throw new ForbiddenException("NOT_MEMBER", "Only members of this ride can set its fare");
  if(cents!=null && (cents<MIN_FARE_CENTS || cents>MAX_FARE_CENTS))
   throw new IllegalArgumentException("Fare must be between RM 0.50 and RM 500");
  if(same(cents, g.getFareCents())) return g; // nothing changed → no SYSTEM message spam
  g.setFareCents(cents);
  saveGroups();
  if(cents==null) system(g, user+" cleared the Grab fare");
  else system(g, user+" set the Grab fare: RM "+sen(cents)+" ÷ "+g.getMemberCount()+" = RM "
   +sen(GroupView.perPersonCents(cents, g.getMemberCount()))+" each");
  return g;
 }

 // ================= ride back together (team only) =================
 /**
  * A member says whether they ride back with the group (riding=true) or make their own way (false).
  * 409 NO_RIDE_BACK when the group planned no return time; 409 GROUP_CLOSED once the trip is over.
  */
 public synchronized CarpoolGroup setRideBack(String groupId, String userId, boolean riding) {
  String user = requireStudentId(userId);
  CarpoolGroup g = requireGroup(groupId);
  if(!g.isActive()) throw new ConflictException("GROUP_CLOSED", "This group is closed");
  if(!g.isMember(user)) throw new ForbiddenException("NOT_MEMBER", "Only members of this ride can plan its ride back");
  if(!g.hasRideBack()) throw new ConflictException("NO_RIDE_BACK", "This ride has no ride back planned. The creator can add a time to leave the restaurant.");
  if(riding ? g.isRidingBack(user) : g.isOwnWay(user)) return g; // no change, no message
  if(riding) { g.setBackRiders(with(g.getBackRiders(), user)); g.setOwnWay(without(g.getOwnWay(), user)); }
  else { g.setOwnWay(with(g.getOwnWay(), user)); g.setBackRiders(without(g.getBackRiders(), user)); }
  saveGroups();
  int n = g.getBackRiders().length;
  system(g, riding ? user+" is riding back with the group ("+n+" riding back at "+friendlyReturn(g)+")"
   : user+" will make their own way back ("+n+" riding back)");
  return g;
 }

 /** The real fare of the ride back, split only among the members riding back. null clears it. */
 public synchronized CarpoolGroup setBackFare(String groupId, String userId, Integer cents) {
  String user = requireStudentId(userId);
  CarpoolGroup g = requireGroup(groupId);
  if(!g.isActive()) throw new ConflictException("GROUP_CLOSED", "This group is closed");
  if(!g.isMember(user)) throw new ForbiddenException("NOT_MEMBER", "Only members of this ride can set its fare");
  if(!g.hasRideBack()) throw new ConflictException("NO_RIDE_BACK", "This ride has no ride back planned");
  if(cents!=null && (cents<MIN_FARE_CENTS || cents>MAX_FARE_CENTS))
   throw new IllegalArgumentException("Fare must be between RM 0.50 and RM 500");
  if(same(cents, g.getBackFareCents())) return g;
  g.setBackFareCents(cents);
  saveGroups();
  int n = Math.max(g.getBackRiders().length, 1);
  if(cents==null) system(g, user+" cleared the ride-back fare");
  else system(g, user+" set the ride-back fare: RM "+sen(cents)+" ÷ "+n+" riding back = RM "
   +sen(GroupView.perPersonCents(cents, n))+" each");
  return g;
 }

 private static String friendlyReturn(CarpoolGroup g) {
  LocalDateTime at = GroupView.returnDateTime(g);
  return at==null ? g.getReturnBy() : at.format(DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH));
 }

 /**
  * "18.40" / "18.4" / "18" → sen (1840). At most 2 decimals, RM 0.50–500; anything else is a 400 with a
  * friendly message. BigDecimal so 18.40 never becomes 1839.9999.
  */
 public static int parseFareCents(String text) {
  String t = text==null ? "" : text.trim();
  BigDecimal v;
  try { v = new BigDecimal(t); } catch(NumberFormatException e) { throw new IllegalArgumentException("Fare must be a number like 18.40"); }
  if(v.stripTrailingZeros().scale()>2) throw new IllegalArgumentException("Fare can have at most 2 decimals, e.g. 18.40");
  if(v.compareTo(new BigDecimal("0.5"))<0 || v.compareTo(new BigDecimal("500"))>0)
   throw new IllegalArgumentException("Fare must be between RM 0.50 and RM 500");
  return v.movePointRight(2).intValue();
 }

 /** 1840 → "18.40". */
 public static String sen(int cents) { return (cents/100)+"."+(cents%100<10 ? "0" : "")+(cents%100); }

 // ================= v3 rides board =================
 private static final String[] DEFAULT_POPULAR = {"SS2", "Mid Valley", "Bangsar", "KL Sentral", "Bukit Bintang", "SS15"};
 private static final int MAX_POPULAR = 8;

 /**
  * GET /api/carpools/board: upcoming OPEN and FULL groups (FULL shown with seatsLeft 0 so people see demand),
  * departure strictly in the future, sorted by departure, split into Tonight / Tomorrow / Later this week /
  * Next week (empty sections omitted). Filters: area (same area, or a neighbour flagged nearby:true — the same
  * AreaDirectory rules as matching), day (today | tomorrow | week = the next 7 days; absent = everything
  * upcoming), from/to (HH:mm time of day; to before from wraps past midnight). me = signed-in student or null:
  * my groups stay on the board, flagged mine:true (null when signed out). No member IDs (GroupSummary).
  */
 public synchronized RidesBoard board(String area, String day, String from, String to, String me) {
  return board(area, day, from, to, me, null, null);
 }

 /**
  * The board with two optional filters. restaurantId: rides to that restaurant's 300 m drop-off, or to the same
  * zone (flagged nearby:true); an id the dataset can't place falls back to the area filter. pickup: rides from
  * that pickup point, plus rides with no pickup point set yet (still open to arrange).
  */
 public synchronized RidesBoard board(String area, String day, String from, String to, String me,
                                      String restaurantId, String pickup) {
  String wantArea = area==null || area.isBlank() ? null : cleanArea(area);
  DropoffDirectory.Place wantPlace = restaurantId==null || restaurantId.isBlank() || dropoffs==null ? null
   : dropoffs.forRestaurant(restaurantId.strip());
  String wantPickup = pickup==null || pickup.isBlank() ? null : AreaDirectory.key(cleanPickup(pickup));
  String d = day==null ? "" : day.trim().toLowerCase(Locale.ROOT);
  LocalDate onDate = d.length()==10 ? dateOrNull(d) : null; // a specific day, e.g. 2026-12-05
  if(onDate==null && !d.isEmpty() && !d.matches("today|tonight|tomorrow|week|all"))
   throw new IllegalArgumentException("day must be today, tomorrow, week or a date like 2026-12-05");
  LocalTime fromT = boardTime(from, "from"), toT = boardTime(to, "to");
  if(refreshAll()) saveAll();
  LocalDateTime now = TimeUtil.now();
  LocalDate today = now.toLocalDate();
  CarpoolGroup[] hit = new CarpoolGroup[groupCount]; Boolean[] near = new Boolean[groupCount]; int n = 0;
  for(int i=0;i<groupCount;i++) {
   CarpoolGroup g = groups[i];
   if(!"OPEN".equals(g.getStatus()) && !"FULL".equals(g.getStatus())) continue;
   LocalDateTime dep = TimeUtil.parseOrNull(g.getDepartureDateTime());
   if(dep==null || !dep.isAfter(now)) continue;
   LocalDate dd = dep.toLocalDate();
   if((d.equals("today") || d.equals("tonight")) && !dd.equals(today)) continue;
   if(d.equals("tomorrow") && !dd.equals(today.plusDays(1))) continue;
   if(onDate!=null && !dd.equals(onDate)) continue;
   if(d.equals("week") && dd.isAfter(today.plusDays(6))) continue;
   if(!inTimeWindow(dep.toLocalTime(), fromT, toT)) continue;
   if(wantPickup!=null && g.getPickupPoint()!=null && !wantPickup.equals(AreaDirectory.key(g.getPickupPoint()))) continue;
   Boolean nearby = null;
   if(wantPlace!=null) {
    String[] tier = placeTier(wantPlace, g, wantArea!=null ? wantArea : wantPlace.zoneName(), true);
    if(tier==null) continue;
    nearby = !"SAME_DROPOFF".equals(tier[0]);
   } else if(wantArea!=null) {
    if(AreaDirectory.sameArea(wantArea, g.getDestinationArea())) nearby = Boolean.FALSE;
    else if(AreaDirectory.areNeighbours(wantArea, g.getDestinationArea())) nearby = Boolean.TRUE;
    else continue;
   }
   // insertion by departure (stable for equal times)
   int j = n;
   while(j>0 && departureOf(hit[j-1]).isAfter(dep)) { hit[j] = hit[j-1]; near[j] = near[j-1]; j--; }
   hit[j] = g; near[j] = nearby; n++;
  }
  String[][] keys = {{"tonight", null}, {"tomorrow", "Tomorrow · "+TimeUtil.dayLabel(today.plusDays(1).atStartOfDay())},
   {"later", "Later this week"}, {"next", "Next week"}};
  RidesBoard.Section[] tmp = new RidesBoard.Section[keys.length]; int sc = 0;
  for(int k=0;k<keys.length;k++) {
   GroupSummary[] cards = new GroupSummary[n]; int c = 0; boolean allEvening = true;
   for(int i=0;i<n;i++) {
    LocalDateTime dep = departureOf(hit[i]);
    LocalDate dd = dep.toLocalDate();
    int section = dd.equals(today) ? 0 : dd.equals(today.plusDays(1)) ? 1 : dd.isAfter(today.plusDays(6)) ? 3 : 2;
    if(section!=k) continue;
    if(dep.getHour()<17) allEvening = false;
    cards[c++] = GroupSummary.of(hit[i], fareEstimate(hit[i]), me==null ? null : hit[i].isMember(me), near[i], restaurantName(hit[i]));
   }
   if(c==0) continue; // sections with no groups are omitted
   // "Tonight" only when every group today leaves from 5 pm; a 2 pm ride is "Today"
   String title = keys[k][1]!=null ? keys[k][1] : allEvening ? "Tonight" : "Today";
   GroupSummary[] exact = new GroupSummary[c];
   for(int i=0;i<c;i++) exact[i] = cards[i];
   tmp[sc++] = new RidesBoard.Section(keys[k][0], title, exact);
  }
  RidesBoard.Section[] sections = new RidesBoard.Section[sc];
  for(int i=0;i<sc;i++) sections[i] = tmp[i];
  return new RidesBoard(sections, popularAreas(now), n);
 }

 /** Upcoming OPEN/FULL board groups for one day (the assistant's "who's going out tonight?"). */
 public synchronized GroupSummary[] boardDay(LocalDate day, String area, String me) {
  LocalDate today = TimeUtil.now().toLocalDate();
  String key = day==null || day.equals(today) ? "today" : day.equals(today.plusDays(1)) ? "tomorrow" : null;
  RidesBoard b = board(area, key, null, null, me);
  GroupSummary[] tmp = new GroupSummary[b.total()]; int n = 0;
  for(RidesBoard.Section s:b.sections()) for(GroupSummary g:s.groups()) {
   LocalDateTime dep = TimeUtil.parseOrNull(g.departureDateTime());
   if(dep!=null && (day==null ? dep.toLocalDate().equals(today) : dep.toLocalDate().equals(day))) tmp[n++] = g;
  }
  GroupSummary[] out = new GroupSummary[n];
  for(int i=0;i<n;i++) out[i] = tmp[i];
  return out;
 }

 /** Areas with the most OPEN groups in the next 7 days (most first), then the default list; no duplicates. */
 private String[] popularAreas(LocalDateTime now) {
  String[] names = new String[groupCount+DEFAULT_POPULAR.length]; int[] counts = new int[names.length]; int n = 0;
  LocalDate last = now.toLocalDate().plusDays(6);
  for(int i=0;i<groupCount;i++) {
   CarpoolGroup g = groups[i];
   LocalDateTime dep = TimeUtil.parseOrNull(g.getDepartureDateTime());
   if(!"OPEN".equals(g.getStatus()) || dep==null || !dep.isAfter(now) || dep.toLocalDate().isAfter(last)) continue;
   int at = -1;
   for(int k=0;k<n;k++) if(AreaDirectory.sameArea(names[k], g.getDestinationArea())) { at = k; break; }
   if(at<0) { names[n] = g.getDestinationArea(); counts[n++] = 1; } else counts[at]++;
  }
  for(int i=1;i<n;i++) { // most groups first, stable
   String nk = names[i]; int ck = counts[i]; int j = i-1;
   while(j>=0 && counts[j]<ck) { names[j+1] = names[j]; counts[j+1] = counts[j]; j--; }
   names[j+1] = nk; counts[j+1] = ck;
  }
  for(String def:DEFAULT_POPULAR) {
   boolean seen = false;
   for(int k=0;k<n;k++) if(AreaDirectory.sameArea(names[k], def)) seen = true;
   if(!seen) names[n++] = def;
  }
  int m = Math.min(n, MAX_POPULAR);
  String[] out = new String[m];
  for(int i=0;i<m;i++) out[i] = names[i];
  return out;
 }

 private static LocalDate dateOrNull(String s) {
  try { return LocalDate.parse(s); } catch(RuntimeException e) { return null; }
 }

 private static LocalTime boardTime(String raw, String name) {
  if(raw==null || raw.isBlank()) return null;
  Matcher m = HH_MM.matcher(raw.trim());
  if(m.matches()) {
   int h = Integer.parseInt(m.group(1)), min = Integer.parseInt(m.group(2));
   if(h<=23 && min<=59) return LocalTime.of(h, min);
  }
  throw new IllegalArgumentException(name+" must be HH:mm (24-hour), e.g. 18:00");
 }

 /** from ≤ t ≤ to; when to is before from (22:00–02:00) the window wraps past midnight. */
 private static boolean inTimeWindow(LocalTime t, LocalTime from, LocalTime to) {
  if(from==null && to==null) return true;
  if(from==null) return !t.isAfter(to);
  if(to==null) return !t.isBefore(from);
  if(!to.isBefore(from)) return !t.isBefore(from) && !t.isAfter(to);
  return !t.isBefore(from) || !t.isAfter(to);
 }

 // ================= validation (also the AI-output gate) =================
 public void validateInput(String destinationArea, String departureDateTime, int groupSize) {
  cleanArea(destinationArea);
  validateDeparture(departureDateTime);
  validateSize(groupSize);
 }

 /** #30 ≥ now + min lead (15 min), ≤ now + 14 days; returns the parsed Malaysia-local time. */
 public LocalDateTime validateDeparture(String departureDateTime) {
  LocalDateTime d = parseDeparture(departureDateTime);
  LocalDateTime now = TimeUtil.now();
  if(d.isBefore(now.plusMinutes(minLeadMinutes)))
   throw new IllegalArgumentException("Departure must be at least "+minLeadMinutes+" minutes from now (Malaysia time)");
  if(d.isAfter(now.plusDays(MAX_DAYS_AHEAD)))
   throw new IllegalArgumentException("Departure must be within "+MAX_DAYS_AHEAD+" days");
  return d;
 }

 /** #45 accepts yyyy-MM-ddTHH:mm or yyyy-MM-ddTHH:mm:ss (fractions ignored), truncated to minutes. */
 public static LocalDateTime parseDeparture(String s) {
  if(s==null || s.isBlank()) throw new IllegalArgumentException("Departure time is required");
  String t = s.trim();
  if(t.length()==16 || t.length()>=19) t = t.replaceFirst("^(\\d{4}-\\d{2}-\\d{2}) (\\d)", "$1T$2");
  if(ZONED.matcher(t).matches()) throw new IllegalArgumentException("Use Malaysia local time like 2026-12-02T19:00");
  if(!DATE_TIME.matcher(t).matches()) throw new IllegalArgumentException("Departure time must look like 2026-12-02T19:00");
  try { return LocalDateTime.parse(t).withSecond(0).withNano(0); }
  catch(RuntimeException e) { throw new IllegalArgumentException("Departure time must look like 2026-12-02T19:00"); }
 }

 /** Old name kept for callers; same rules as parseDeparture. */
 public static LocalDateTime parseDateTime(String s) { return parseDeparture(s); }

 /** #19/#22 trim, collapse spaces, 2–80 chars, safe charset, canonical name (#21). */
 public static String cleanArea(String raw) {
  String t = AreaDirectory.tidy(raw);
  if(t.isEmpty()) throw new IllegalArgumentException("Destination is required");
  if(t.length()<2) throw new IllegalArgumentException("Destination must be at least 2 characters, e.g. SS2");
  if(t.length()>80) throw new IllegalArgumentException("Destination is too long (max 80 characters)");
  if(!AreaDirectory.isSafeText(t))
   throw new IllegalArgumentException("Destination can only use letters, numbers, spaces and - ' . , & / ( )");
  return AreaDirectory.canonicalName(t);
 }

 public static void validateDestination(String destinationArea) { cleanArea(destinationArea); }

 /** #25 optional pickup, ≤40 chars, safe charset, canonical (KK8, Main Gate...). null when blank. */
 /**
  * The exact meeting spot at the pickup point ("Guardhouse", "Bus stop by the cafe"): up to 60 safe characters,
  * no phone numbers (contact details belong in the chat). Precondition: none. Postcondition: null when blank.
  */
 public static String cleanMeetNote(String raw) {
  String t = AreaDirectory.tidy(raw);
  if(t.isEmpty()) return null;
  if(t.length()>60) throw new IllegalArgumentException("Meeting spot is too long (max 60 characters)");
  if(!AreaDirectory.isSafeText(t))
   throw new IllegalArgumentException("Meeting spot can only use letters, numbers, spaces and - ' . , & / ( )");
  if(t.replaceAll("[^0-9]", "").length()>=7)
   throw new IllegalArgumentException("Meeting spot can't hold a phone number: share contact details in the chat");
  return t;
 }

 public static String cleanPickup(String raw) {
  String t = AreaDirectory.tidy(raw);
  if(t.isEmpty()) return null;
  if(t.length()>40) throw new IllegalArgumentException("Pickup point is too long (max 40 characters)");
  if(!AreaDirectory.isSafeText(t))
   throw new IllegalArgumentException("Pickup point can only use letters, numbers, spaces and - ' . , & / ( )");
  return AreaDirectory.canonicalPickup(t);
 }

 /** #26 optional HH:mm (24 h), normalised to two-digit hours. */
 public static String cleanReturnBy(String raw) {
  if(raw==null || raw.isBlank()) return null;
  Matcher m = HH_MM.matcher(raw.trim());
  if(m.matches()) {
   int h = Integer.parseInt(m.group(1)), min = Integer.parseInt(m.group(2));
   if(h<=23 && min<=59) return String.format("%02d:%02d", h, min);
  }
  throw new IllegalArgumentException("Return time must be HH:mm (24-hour), e.g. 22:30");
 }

 public static void validateSize(int size) {
  if(size<2 || size>8) throw new IllegalArgumentException("Total group size (including you) must be between 2 and 8");
 }

 /** #11 student IDs are exactly 8 digits. */
 public static String requireStudentId(String userId) {
  String u = userId==null ? "" : userId.trim();
  if(!isStudentId(u)) throw new IllegalArgumentException("Student ID must be 8 digits, e.g. 26005281");
  return u;
 }
 public static boolean isStudentId(String s) { return s!=null && STUDENT_ID.matcher(s).matches(); }

 private int flex(Integer v, String name) {
  if(v==null) return timeToleranceMinutes;
  if(v<0 || v>120) throw new IllegalArgumentException(name+" must be between 0 and 120");
  return v;
 }

 /** #23 a student can't be in two active groups leaving within ±60 min of each other. */
 private void checkTimeConflict(String user, LocalDateTime dep, String exceptGroupId) {
  for(int i=0;i<groupCount;i++) {
   CarpoolGroup g = groups[i];
   if(!g.isActive() || !g.isMember(user) || g.getGroupId().equals(exceptGroupId)) continue;
   if(Math.abs(minutesBetween(dep, departureOf(g)))<=CONFLICT_MINUTES)
    throw new ConflictException("TIME_CONFLICT", "You're already in the ride to "+g.getDestinationArea()+" ("
     +nice(departureOf(g))+"), which leaves within an hour of this time. Leave it first or pick another time.")
     .withGroupId(g.getGroupId());
  }
 }

 // ================= lifecycle (#5 #28 #41 #42 #46) =================
 /** Recomputes OPEN/FULL/DEPARTED/CLOSED from the clock; true when something changed. */
 private boolean refresh(CarpoolGroup g) {
  if(g==null || "CLOSED".equals(g.getStatus())) return false;
  LocalDateTime dep = TimeUtil.parseOrNull(g.getDepartureDateTime());
  LocalDateTime now = TimeUtil.now();
  LocalDateTime end = dep==null ? null : chatEnd(g, dep);
  if(end!=null && !now.isBefore(end)) {
   remember(g); // a ride first seen after it finished still counts (record() never adds a ride twice)
   close(g, "TRIP_FINISHED", TimeUtil.stamp(end));
   return true;
  }
  String next = dep!=null && !now.isBefore(dep) ? "DEPARTED" : g.getSeatsLeft()<=0 ? "FULL" : "OPEN";
  if(next.equals(g.getStatus())) return false;
  g.setStatus(next);
  if("DEPARTED".equals(next)) remember(g);
  return true;
 }

 /** The chat closes 3 h after departure, or 1 h after the ride back when that is later. */
 private static LocalDateTime chatEnd(CarpoolGroup g, LocalDateTime dep) {
  LocalDateTime end = dep.plusHours(CHAT_HOURS_AFTER);
  LocalDateTime back = GroupView.returnDateTime(g);
  if(back!=null && back.plusHours(1).isAfter(end)) end = back.plusHours(1);
  return end;
 }

 private void close(CarpoolGroup g, String reason, String at) {
  g.setStatus("CLOSED"); g.setClosedReason(reason); g.setClosedAt(at);
  CarpoolRequest r = findRequest(g.getRequestId());
  if(r!=null) { r.setStatus("CLOSED"); r.setClosedAt(at); }
  if(events!=null) events.groupClosed(g.getGroupId()); // #41 purge chat
 }

 /** Refresh every group and compact closed records older than 24 h. */
 private boolean refreshAll() {
  boolean changed = false;
  for(int i=0;i<groupCount;i++) if(refresh(groups[i])) changed = true;
  LocalDateTime cutoff = TimeUtil.now().minusHours(KEEP_CLOSED_HOURS);
  int n=0;
  for(int i=0;i<groupCount;i++) {
   CarpoolGroup g = groups[i];
   if("CLOSED".equals(g.getStatus()) && olderThan(g.getClosedAt(), g.getDepartureDateTime(), cutoff)) { changed = true; continue; }
   groups[n++]=g;
  }
  for(int i=n;i<groupCount;i++) groups[i]=null;
  groupCount=n;
  n=0;
  for(int i=0;i<requestCount;i++) {
   CarpoolRequest r = requests[i];
   if("CLOSED".equals(r.getStatus()) && olderThan(r.getClosedAt(), r.getDepartureDateTime(), cutoff)) { changed = true; continue; }
   requests[n++]=r;
  }
  for(int i=n;i<requestCount;i++) requests[i]=null;
  requestCount=n;
  return changed;
 }

 private static boolean olderThan(String closedAt, String fallback, LocalDateTime cutoff) {
  LocalDateTime t = TimeUtil.parseOrNull(closedAt);
  if(t==null) t = TimeUtil.parseOrNull(fallback);
  return t==null || t.isBefore(cutoff);
 }

 private void ensureRoom() {
  if(requestCount<requests.length && groupCount<groups.length) return;
  throw new ConflictException("STORAGE_FULL", "The carpool board is full right now — please try again later");
 }

 // ================= helpers =================
 private CarpoolGroup requireGroup(String groupId) {
  if(refreshAll()) saveAll();
  CarpoolGroup g = findGroup(groupId);
  if(g==null) throw new NotFoundException("Group not found: "+(groupId==null?"":groupId.trim()));
  return g;
 }

 private void requireCreator(CarpoolGroup g, String actor) {
  if(!actor.equals(g.getCreatorId())) throw new ForbiddenException("NOT_CREATOR", "Only the group creator can do that");
 }

 private void removeMember(CarpoolGroup g, String user) {
  String[] members = new String[Math.max(g.getMemberCount()-1,0)];
  int n=0;
  for(int i=0;i<g.getMemberCount() && i<g.getMemberUserIds().length;i++)
   if(!user.equals(g.getMemberUserIds()[i]) && n<members.length) members[n++]=g.getMemberUserIds()[i];
  g.setMemberUserIds(copy(members, n)); g.setMemberCount(n);
  g.setBackRiders(without(g.getBackRiders(), user)); g.setOwnWay(without(g.getOwnWay(), user));
 }

 /** The list without one id (a new exact-length array). */
 private static String[] without(String[] list, String id) {
  int keep = 0;
  for(String s:list) if(!s.equals(id)) keep++;
  String[] out = new String[keep]; int n = 0;
  for(String s:list) if(!s.equals(id)) out[n++] = s;
  return out;
 }

 /** The list plus one id at the end (no duplicates). */
 private static String[] with(String[] list, String id) {
  for(String s:list) if(s.equals(id)) return list;
  String[] out = new String[list.length+1];
  for(int i=0;i<list.length;i++) out[i] = list[i];
  out[list.length] = id;
  return out;
 }

 private void system(CarpoolGroup g, String text) { if(events!=null && g.isActive()) events.systemMessage(g.getGroupId(), text); }

 /** #11 group IDs are matched case-insensitively and trimmed (gr-1 = GR-1). */
 private CarpoolGroup findGroup(String groupId) {
  if(groupId==null) return null;
  String id = groupId.trim();
  for(int i=0;i<groupCount;i++) if(id.equalsIgnoreCase(groups[i].getGroupId())) return groups[i];
  return null;
 }

 private CarpoolRequest findRequest(String requestId) {
  if(requestId==null) return null;
  for(int i=0;i<requestCount;i++) if(requestId.equals(requests[i].getRequestId())) return requests[i];
  return null;
 }

 private static LocalDateTime departureOf(CarpoolGroup g) {
  LocalDateTime d = TimeUtil.parseOrNull(g.getDepartureDateTime());
  return d==null ? LocalDateTime.MIN : d;
 }
 private static long minutesBetween(LocalDateTime from, LocalDateTime to) {
  if(from.equals(LocalDateTime.MIN) || to.equals(LocalDateTime.MIN)) return Long.MAX_VALUE/2;
  return Duration.between(from, to).toMinutes();
 }
 private static String nice(LocalDateTime t) { return t.equals(LocalDateTime.MIN) ? "?" : t.format(NICE).replace("AM", "am").replace("PM", "pm"); }
 private static void change(StringBuilder b, String s) { if(b.length()>0) b.append("; "); b.append(s); }
 private static boolean same(Object a, Object b) { return a==null ? b==null : a.equals(b); }
 private static String orDash(String s) { return s==null ? "none" : s; }

 private static int idNumber(String id) { // CR-1, GR-3: digits after the dash
  if(id==null) return 0;
  int dash = id.indexOf('-');
  try { return Integer.parseInt(id.substring(dash+1).trim()); } catch(RuntimeException e) { return 0; }
 }

 private static CarpoolGroup[] copy(CarpoolGroup[] a, int n) { CarpoolGroup[] o=new CarpoolGroup[n]; for(int i=0;i<n;i++) o[i]=a[i]; return o; }
 private static CarpoolRequest[] copy(CarpoolRequest[] a, int n) { CarpoolRequest[] o=new CarpoolRequest[n]; for(int i=0;i<n;i++) o[i]=a[i]; return o; }
 private static MatchResult[] copy(MatchResult[] a, int n) { MatchResult[] o=new MatchResult[n]; for(int i=0;i<n;i++) o[i]=a[i]; return o; }
 private static String[] copy(String[] a, int n) { String[] o=new String[n]; for(int i=0;i<n;i++) o[i]=a[i]; return o; }

 // ================= persistence (#43 escaped fields, #47 atomic rewrites) =================
 private void saveAll() { saveRequests(); saveGroups(); }

 private void saveRequests() {
  String[] lines = new String[requestCount];
  for(int i=0;i<requestCount;i++) lines[i]=toLine(requests[i]);
  FileStore.writeLines(requestsFile, lines);
 }

 private void saveGroups() {
  String[] lines = new String[groupCount];
  for(int i=0;i<groupCount;i++) lines[i]=toLine(groups[i]);
  FileStore.writeLines(groupsFile, lines);
 }

 private void saveCounters() { FileStore.writeLines(countersFile, new String[]{nextRequestId+"|"+nextGroupId}); }

 // requestId|userId|area|departure|size|status|pickup|returnBy|closedAt  (first 6 = legacy v1)
 String toLine(CarpoolRequest r) {
  return FileStore.joinFields(r.getRequestId(), r.getUserId(), r.getDestinationArea(), r.getDepartureDateTime(),
   String.valueOf(r.getPreferredGroupSize()), r.getStatus(), r.getPickupPoint(), r.getReturnBy(), r.getClosedAt(),
   r.getRestaurantId());
 }

 // groupId|requestId|area|departure|capacity|memberCount|members|status|creatorId|pickup|returnBy|closedReason|closedAt|fare|restaurantId
 //  |backRiders|ownWay|backFare|meetNote   (ride back together: comma lists of member ids, then the ride-back fare)
 // (new fields are appended at the END, so older lines still load: no fare, no restaurant)
 String toLine(CarpoolGroup g) {
  StringBuilder members = new StringBuilder();
  for(int i=0;i<g.getMemberCount() && i<g.getMemberUserIds().length;i++) {
   if(i>0) members.append(",");
   members.append(g.getMemberUserIds()[i]);
  }
  return FileStore.joinFields(g.getGroupId(), g.getRequestId(), g.getDestinationArea(), g.getDepartureDateTime(),
   String.valueOf(g.getCapacity()), String.valueOf(g.getMemberCount()), members.toString(), g.getStatus(),
   g.getCreatorId(), g.getPickupPoint(), g.getReturnBy(), g.getClosedReason(), g.getClosedAt(),
   g.getFareCents()==null ? null : sen(g.getFareCents()), g.getRestaurantId(),
   String.join(",", g.getBackRiders()), String.join(",", g.getOwnWay()),
   g.getBackFareCents()==null ? null : sen(g.getBackFareCents()), g.getMeetNote());
 }

 CarpoolRequest parseRequest(String line) {
  String[] f = FileStore.splitFields(line);
  if(f.length<6) return null;
  CarpoolRequest r = new CarpoolRequest();
  r.setRequestId(f[0].trim()); r.setUserId(f[1].trim()); r.setDestinationArea(f[2].trim());
  r.setDepartureDateTime(f[3].trim());
  try { r.setPreferredGroupSize(Integer.parseInt(f[4].trim())); } catch(NumberFormatException e) { return null; }
  r.setStatus(f[5].trim());
  r.setPickupPoint(field(f, 6)); r.setReturnBy(field(f, 7)); r.setClosedAt(field(f, 8)); r.setRestaurantId(field(f, 9));
  return r;
 }

 CarpoolGroup parseGroup(String line) {
  String[] f = FileStore.splitFields(line);
  if(f.length<8) return null;
  CarpoolGroup g = new CarpoolGroup();
  g.setGroupId(f[0].trim()); g.setRequestId(f[1].trim()); g.setDestinationArea(f[2].trim());
  g.setDepartureDateTime(f[3].trim());
  try { g.setCapacity(Integer.parseInt(f[4].trim())); } catch(NumberFormatException e) { return null; }
  String memberField = f[6].trim();
  String[] members = memberField.isEmpty() ? new String[0] : memberField.split(",");
  for(int i=0;i<members.length;i++) members[i]=members[i].trim();
  g.setMemberUserIds(members); g.setMemberCount(members.length); // the list is the source of truth
  g.setStatus(f[7].trim());
  g.setCreatorId(field(f, 8)); g.setPickupPoint(field(f, 9)); g.setReturnBy(field(f, 10));
  g.setClosedReason(field(f, 11)); g.setClosedAt(field(f, 12));
  String fare = field(f, 13);
  if(fare!=null) { try { g.setFareCents(parseFareCents(fare)); } catch(IllegalArgumentException ignored) {} } // a damaged fare is dropped, not the group
  g.setRestaurantId(field(f, 14));
  g.setBackRiders(idList(field(f, 15), members)); g.setOwnWay(idList(field(f, 16), members));
  String backFare = field(f, 17);
  if(backFare!=null) { try { g.setBackFareCents(parseFareCents(backFare)); } catch(IllegalArgumentException ignored) {} }
  String note = field(f, 18);
  if(note!=null) { try { g.setMeetNote(cleanMeetNote(note)); } catch(IllegalArgumentException ignored) {} } // a damaged note is dropped
  if(g.getCreatorId()==null && members.length>0) g.setCreatorId(members[0]); // legacy v1 line
  if("CLOSED".equals(g.getStatus()) && g.getClosedReason()==null)
   g.setClosedReason(members.length==0 ? "EVERYONE_LEFT" : "TRIP_FINISHED");
  return g;
 }

 /** A saved comma list of ids, keeping only people who are still members (a damaged line can't add strangers). */
 private static String[] idList(String raw, String[] members) {
  if(raw==null) return new String[0];
  String[] parts = raw.split(",");
  String[] tmp = new String[parts.length]; int n = 0;
  for(String p:parts) {
   String id = p.trim();
   boolean member = false, seen = false;
   for(String m:members) if(m.equals(id)) member = true;
   for(int i=0;i<n;i++) if(tmp[i].equals(id)) seen = true;
   if(member && !seen) tmp[n++] = id;
  }
  String[] out = new String[n];
  for(int i=0;i<n;i++) out[i] = tmp[i];
  return out;
 }

 private static String field(String[] f, int i) {
  if(i>=f.length) return null;
  String v = f[i].trim();
  return v.isEmpty() ? null : v;
 }
}
