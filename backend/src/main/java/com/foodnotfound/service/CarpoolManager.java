package com.foodnotfound.service;
import com.foodnotfound.model.CarpoolGroup;
import com.foodnotfound.model.CarpoolRequest;
import com.foodnotfound.util.FileStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import jakarta.annotation.PostConstruct;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

@Service
public class CarpoolManager {
 // Assignment requirement: plain arrays with separate counters, TXT persistence.
 private static final DateTimeFormatter TS = DateTimeFormatter.ISO_LOCAL_DATE_TIME;
 private static final int MAX_REQUESTS = 500;

 private final CarpoolRequest[] requests = new CarpoolRequest[MAX_REQUESTS];
 private int requestCount = 0;
 private final CarpoolGroup[] groups = new CarpoolGroup[MAX_REQUESTS];
 private int groupCount = 0;
 private int nextRequestId = 1, nextGroupId = 1;

 private final Path requestsFile, groupsFile;
 private final int timeToleranceMinutes;

 public CarpoolManager(@Value("${carpool.time.tolerance.minutes:30}") int timeToleranceMinutes,
                       @Value("${carpool.data.dir:../data}") String dataDir) {
  this.timeToleranceMinutes = timeToleranceMinutes;
  this.requestsFile = Path.of(dataDir, "carpool_requests.txt");
  this.groupsFile = Path.of(dataDir, "carpool_groups.txt");
 }

 @PostConstruct
 public void load() {
  String[] reqLines = FileStore.readLines(requestsFile);
  for(String line: reqLines) {
   CarpoolRequest r = parseRequest(line);
   if(r!=null) { requests[requestCount++]=r; trackNextId(r.getRequestId()); }
  }
  String[] grpLines = FileStore.readLines(groupsFile);
  for(String line: grpLines) {
   CarpoolGroup g = parseGroup(line);
   if(g!=null) {
    groups[groupCount++]=g;
    int n = idNumber(g.getGroupId());
    if(n>=nextGroupId) nextGroupId=n+1;
   }
  }
 }

 private void trackNextId(String id) {
  int n = idNumber(id);
  if(n>=nextRequestId) nextRequestId=n+1;
 }

 private int idNumber(String id) { // CR-1, GR-3: strip 3-char prefix, keep the digits
  if(id==null || id.length()<=3) return 0;
  try { return Integer.parseInt(id.substring(3)); } catch(NumberFormatException e) { return 0; }
 }

 /** Spec §2.2: destination, size 2–8, departure within [now, now+14d], ISO-8601. */
 public CarpoolRequest create(CarpoolRequest r) {
  validateInput(r.getDestinationArea(), r.getDepartureDateTime(), r.getPreferredGroupSize());
  requireUserId(r.getUserId());
  if(requestCount>=requests.length) throw new IllegalStateException("Request storage full");
  if(groupCount>=groups.length) throw new IllegalStateException("Group storage full");
  r.setRequestId("CR-"+nextRequestId++);
  r.setStatus("OPEN");
  requests[requestCount++]=r;
  FileStore.appendLine(requestsFile, toLine(r));
  createGroupFor(r); // Spec §2.3: auto-create OPEN group, creator is first member
  return r;
 }

 public CarpoolRequest[] getOpenRequests() {
  CarpoolRequest[] temp=new CarpoolRequest[requestCount]; int n=0;
  for(int i=0;i<requestCount;i++) if("OPEN".equals(requests[i].getStatus())) temp[n++]=requests[i];
  CarpoolRequest[] out=new CarpoolRequest[n]; for(int i=0;i<n;i++) out[i]=temp[i]; return out;
 }

 public CarpoolRequest[] getAllRequests() {
  CarpoolRequest[] out=new CarpoolRequest[requestCount];
  for(int i=0;i<requestCount;i++) out[i]=requests[i]; return out;
 }

 public CarpoolGroup getGroup(String groupId) {
  expireIfNeeded(findGroup(groupId));
  return findGroup(groupId);
 }

 public CarpoolGroup[] getGroupsFor(String userId) {
  sweepExpiries();
  CarpoolGroup[] temp=new CarpoolGroup[groupCount]; int n=0;
  for(int i=0;i<groupCount;i++) if(groups[i]!=null && groups[i].isMember(userId)) temp[n++]=groups[i];
  CarpoolGroup[] out=new CarpoolGroup[n]; for(int i=0;i<n;i++) out[i]=temp[i]; return out;
 }

 /** Spec §2.2 matching: case-insensitive keyword containment + ±tolerance minutes. */
 public CarpoolGroup[] findMatches(String destinationArea, String departureDateTime, String userId) {
  CarpoolGroup[] groups = findMatchGroups(destinationArea, departureDateTime, userId);
  return groups;
 }

 /** Matches plus the explanation data the frontend must display (blueprint §2.2/§3.3 example workflow). */
 public com.foodnotfound.model.MatchResult[] findExplainedMatches(String destinationArea, String departureDateTime, String userId) {
  CarpoolGroup[] candidates = findMatchGroups(destinationArea, departureDateTime, userId);
  LocalDateTime departure = parseDateTime(departureDateTime);
  com.foodnotfound.model.MatchResult[] out = new com.foodnotfound.model.MatchResult[candidates.length];
  for(int i=0;i<candidates.length;i++) {
   CarpoolGroup g = candidates[i];
   LocalDateTime other = parseDateTime(g.getDepartureDateTime());
   long diff = Math.abs(Duration.between(departure, other).toMinutes());
   String destExplanation = g.getDestinationArea().equalsIgnoreCase(destinationArea)
    ? "Same destination area as yours"
    : "Destination area overlaps yours ("+g.getDestinationArea()+")";
   out[i] = new com.foodnotfound.model.MatchResult(g, destExplanation, diff, g.getCapacity()-g.getMemberCount());  }
  return out;
 }

 private CarpoolGroup[] findMatchGroups(String destinationArea, String departureDateTime, String userId) {
  validateDestination(destinationArea);
  LocalDateTime departure = parseDateTime(departureDateTime);
  sweepExpiries();
  CarpoolGroup[] temp = new CarpoolGroup[groupCount]; int n=0;
  for(int i=0;i<groupCount;i++) {
   CarpoolGroup g = groups[i];
   if(g==null || !"OPEN".equals(g.getStatus())) continue;
   if(g.isMember(userId)) continue;
   if(g.getMemberCount()>=g.getCapacity()) continue;
   if(!destinationMatches(g.getDestinationArea(), destinationArea)) continue;
   LocalDateTime other = parseDateTime(g.getDepartureDateTime());
   if(other==null) continue;
   long diff = Math.abs(Duration.between(departure, other).toMinutes());
   if(diff>timeToleranceMinutes) continue;
   temp[n++]=g;
  }
  CarpoolGroup[] candidates = new CarpoolGroup[n];
  for(int i=0;i<n;i++) candidates[i]=temp[i];
  sortByRelevance(candidates, destinationArea, departure);
  return candidates;
 }

 /** Spec §2.3 join: explicit only; reject closed/full/expired/duplicate. */
 public CarpoolGroup join(String groupId, String userId) {
  requireUserId(userId);
  CarpoolGroup g = findGroup(groupId);
  if(g==null) throw new NotFoundException("Group not found: "+groupId);
  expireIfNeeded(g);
  if(!"OPEN".equals(g.getStatus())) throw new ConflictException("Group is closed");
  if(g.isMember(userId)) throw new ConflictException("Already a member of this group");
  if(g.getMemberCount()>=g.getCapacity()) throw new ConflictException("Group is full");
  String[] members = new String[g.getMemberCount()+1];
  for(int i=0;i<g.getMemberCount();i++) members[i]=g.getMemberUserIds()[i];
  members[g.getMemberCount()]=userId;
  g.setMemberUserIds(members);
  g.setMemberCount(members.length);
  saveGroups();
  return g;
 }

 /** Spec §2.3 leave: close group+request when last member leaves. */
 public CarpoolGroup leave(String groupId, String userId) {
  requireUserId(userId);
  CarpoolGroup g = findGroup(groupId);
  if(g==null) throw new NotFoundException("Group not found: "+groupId);
  if(!g.isMember(userId)) throw new ConflictException("Not a member of this group");
  String[] members = new String[Math.max(g.getMemberCount()-1,0)];
  int n=0;
  for(int i=0;i<g.getMemberCount() && i<g.getMemberUserIds().length;i++)
   if(!userId.equals(g.getMemberUserIds()[i])) members[n++]=g.getMemberUserIds()[i];
  g.setMemberUserIds(members);
  g.setMemberCount(n);
  if(n==0) {
   g.setStatus("CLOSED");
   closeRequest(g.getRequestId());
  }
  saveGroups();
  return g;
 }

 boolean isExpired(CarpoolGroup g) {
  LocalDateTime departure = parseDateTime(g.getDepartureDateTime());
  return departure!=null && departure.isBefore(LocalDateTime.now());
 }

 void expireIfNeeded(CarpoolGroup g) {
  if(g!=null && "OPEN".equals(g.getStatus()) && isExpired(g)) {
   g.setStatus("CLOSED");
   closeRequest(g.getRequestId());
   saveGroups();
  }
 }

 void sweepExpiries() {
  boolean changed=false;
  for(int i=0;i<groupCount;i++) {
   CarpoolGroup g=groups[i];
   if(g!=null && "OPEN".equals(g.getStatus()) && isExpired(g)) { g.setStatus("CLOSED"); closeRequest(g.getRequestId()); changed=true; }
  }
  if(changed) saveGroups();
 }

 private void createGroupFor(CarpoolRequest r) {
  CarpoolGroup g = new CarpoolGroup();
  g.setGroupId("GR-"+nextGroupId++);
  g.setRequestId(r.getRequestId());
  g.setDestinationArea(r.getDestinationArea());
  g.setDepartureDateTime(r.getDepartureDateTime());
  g.setCapacity(r.getPreferredGroupSize());
  g.setMemberUserIds(new String[]{r.getUserId()});
  g.setMemberCount(1);
  g.setStatus("OPEN");
  groups[groupCount++]=g;
  FileStore.appendLine(groupsFile, toLine(g));
 }

 private void closeRequest(String requestId) {
  if(requestId==null) return;
  for(int i=0;i<requestCount;i++)
   if(requestId.equals(requests[i].getRequestId())) { requests[i].setStatus("CLOSED"); break; }
  saveRequests();
 }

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

 // --- validation helpers (also used by the AI-output gate, spec §4) ---
 public void validateInput(String destinationArea, String departureDateTime, int groupSize) {
  validateDestination(destinationArea);
  LocalDateTime departure = parseDateTime(departureDateTime);
  if(groupSize<2 || groupSize>8) throw new IllegalArgumentException("Group size must be between 2 and 8");
  LocalDateTime now = LocalDateTime.now();
  if(departure.isBefore(now)) throw new IllegalArgumentException("Departure cannot be in the past");
  if(departure.isAfter(now.plusDays(14))) throw new IllegalArgumentException("Departure must be within 14 days");
 }

 public static void validateDestination(String destinationArea) {
  if(destinationArea==null || destinationArea.isBlank()) throw new IllegalArgumentException("Destination is required");
  if(destinationArea.length()>80) throw new IllegalArgumentException("Destination too long");
 }

 public static LocalDateTime parseDateTime(String s) {
  if(s==null || s.isBlank()) throw new IllegalArgumentException("Departure time is required");
  try { return LocalDateTime.parse(s, TS); } catch(DateTimeParseException e) {
   throw new IllegalArgumentException("Departure time must be ISO-8601, e.g. 2026-12-02T19:00");
  }
 }

 static boolean destinationMatches(String candidate, String query) {
  if(candidate==null || query==null) return false;
  String c = candidate.toLowerCase(), q = query.toLowerCase();
  return c.contains(q) || q.contains(c);
 }

 // --- sorting: |time diff|, then destination similarity, then capacity headroom ---
 private void sortByRelevance(CarpoolGroup[] a, String query, LocalDateTime departure) {
  for(int i=1;i<a.length;i++) {
   CarpoolGroup key=a[i]; int j=i-1;
   while(j>=0 && compare(a[j], key, query, departure)>0) { a[j+1]=a[j]; j--; }
   a[j+1]=key;
  }
 }

 private long compare(CarpoolGroup a, CarpoolGroup b, String query, LocalDateTime departure) {
  long da = timeDiff(a, departure), db = timeDiff(b, departure);
  if(da!=db) return Long.compare(da, db);
  int sa = similarity(a.getDestinationArea(), query), sb = similarity(b.getDestinationArea(), query);
  if(sa!=sb) return Integer.compare(sb, sa);
  return Integer.compare(b.getCapacity()-b.getMemberCount(), a.getCapacity()-a.getMemberCount());
 }

 private long timeDiff(CarpoolGroup g, LocalDateTime departure) {
  LocalDateTime other = parseDateTime(g.getDepartureDateTime());
  return other==null ? Long.MAX_VALUE : Math.abs(Duration.between(departure, other).toMinutes());
 }

 private int similarity(String s1, String s2) {
  if(s1==null || s2==null) return 0;
  String a=s1.toLowerCase(), b=s2.toLowerCase();
  if(a.equals(b)) return 2;
  if(a.contains(b) || b.contains(a)) return 1;
  return 0;
 }

 private CarpoolGroup findGroup(String groupId) {
  if(groupId==null) return null;
  for(int i=0;i<groupCount;i++) if(groupId.equals(groups[i].getGroupId())) return groups[i];
  return null;
 }

 private void requireUserId(String userId) {
  if(userId==null || userId.isBlank()) throw new IllegalArgumentException("userId is required");
 }

 // --- line formats: pipe-delimited, fields escaped ---
 String toLine(CarpoolRequest r) {
  return String.join("|", esc(r.getRequestId()), esc(r.getUserId()), esc(r.getDestinationArea()),
   esc(r.getDepartureDateTime()), String.valueOf(r.getPreferredGroupSize()), esc(r.getStatus()));
 }

 String toLine(CarpoolGroup g) {
  StringBuilder members = new StringBuilder();
  for(int i=0;i<g.getMemberCount() && i<g.getMemberUserIds().length;i++) {
   if(i>0) members.append(",");
   members.append(esc(g.getMemberUserIds()[i]));
  }
  return String.join("|", esc(g.getGroupId()), esc(g.getRequestId()), esc(g.getDestinationArea()),
   esc(g.getDepartureDateTime()), String.valueOf(g.getCapacity()), String.valueOf(g.getMemberCount()),
   members.toString(), esc(g.getStatus()));
 }

 CarpoolRequest parseRequest(String line) {
  String[] f = line.split("\\|", -1);
  if(f.length<6) return null;
  CarpoolRequest r = new CarpoolRequest();
  r.setRequestId(unescape(f[0])); r.setUserId(unescape(f[1])); r.setDestinationArea(unescape(f[2]));
  r.setDepartureDateTime(unescape(f[3]));
  try { r.setPreferredGroupSize(Integer.parseInt(f[4].trim())); } catch(NumberFormatException e) { return null; }
  r.setStatus(unescape(f[5]));
  return r;
 }

 CarpoolGroup parseGroup(String line) {
  String[] f = line.split("\\|", -1);
  if(f.length<8) return null;
  CarpoolGroup g = new CarpoolGroup();
  g.setGroupId(unescape(f[0])); g.setRequestId(unescape(f[1])); g.setDestinationArea(unescape(f[2]));
  g.setDepartureDateTime(unescape(f[3]));
  try { g.setCapacity(Integer.parseInt(f[4].trim())); g.setMemberCount(Integer.parseInt(f[5].trim())); }
  catch(NumberFormatException e) { return null; }
  String memberField = f[6].trim();
  if(!memberField.isEmpty()) {
   String[] names = memberField.split(",");
   String[] members = new String[names.length];
   for(int i=0;i<names.length;i++) members[i]=unescape(names[i].trim());
   g.setMemberUserIds(members);
  }
  g.setStatus(unescape(f[7]));
  return g;
 }

 private static String esc(String s) { return s==null ? "" : s.replace("|", "/").replace("\n", " ").replace("\r", " "); }
 private static String unescape(String s) { return s==null ? null : s.trim(); }
}
