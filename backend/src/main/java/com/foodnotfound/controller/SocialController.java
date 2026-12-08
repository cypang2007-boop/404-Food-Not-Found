package com.foodnotfound.controller;

import com.foodnotfound.model.CarpoolGroup;
import com.foodnotfound.service.AuthManager;
import com.foodnotfound.service.CarpoolManager;
import com.foodnotfound.service.FriendManager;
import com.foodnotfound.service.ForbiddenException;
import com.foodnotfound.service.NearbyPresenceStore;
import com.foodnotfound.service.PreferenceManager;
import com.foodnotfound.service.ProfileStore;
import org.springframework.web.bind.annotation.*;

import java.util.Arrays;

/**
 * Social profiles are limited to public fields and people found through a shared ride,
 * an accepted/pending connection, a mutually opted-in nearby session, or Social search (by name or student ID,
 * only students who let others find them). Lists are plain arrays (course rule).
 */
@RestController @RequestMapping("/api/social")
public class SocialController {
 private final AuthManager auth;
 private final CarpoolManager carpools;
 private final PreferenceManager preferences;
 private final ProfileStore profiles;
 private final FriendManager friends;
 private final NearbyPresenceStore nearby;

 public SocialController(AuthManager auth, CarpoolManager carpools, PreferenceManager preferences,
                         ProfileStore profiles, FriendManager friends, NearbyPresenceStore nearby) {
  this.auth = auth;
  this.carpools = carpools;
  this.preferences = preferences;
  this.profiles = profiles;
  this.friends = friends;
  this.nearby = nearby;
 }

 public record PeerView(String studentId, String displayName, String avatarFile, String faculty,
                        String residence, String sharedDestination, String sharedWhen, String groupStatus,
                        String activeGroupId) {}
 public record ActivityView(String kind, String who, String text, String at) {}
 public record SocialPage(PeerView[] peers, ActivityView[] activity, int groupsCount, int ridesCount) {}
 public record PublicProfileView(String studentId, String displayName, String avatarFile, String faculty,
                                 String course, String residence, String connectionStatus, boolean canRequestFriend,
                                 String activeGroupId) {}
 public record NearbyView(String studentId, String displayName, String avatarFile, String faculty,
                          String residence, String proximity, String connectionStatus, String activeGroupId) {}
 public record ConnectionsPage(PublicProfileView[] friends, PublicProfileView[] incoming,
                               PublicProfileView[] outgoing, PeerView[] suggestions) {}
 /** One Social search result: only what a stranger may see (no course, residence or contact). */
 public record SearchHit(String studentId, String displayName, String avatarFile, String faculty,
                         String connectionStatus, boolean canRequestFriend, boolean sharedRide) {}
 /** Search results, and whether you yourself can be found (so the page can offer to change it). */
 public record SearchPage(SearchHit[] results, boolean youCanBeFound) {}
 public record FriendRequestBody(String studentId) {}
 public record LocationAreaBody(String areaCode) {}
 public record LocationGpsBody(Double latitude, Double longitude) {}
 public record Ok(boolean ok) {}

 /** People you share (or shared) a group with — your circle. Signed-in only. */
 @GetMapping
 public SocialPage social(@RequestHeader(value="Authorization", required=false) String authHeader) {
  String me = auth.requireUser(authHeader);
  PeerView[] peers = sharedPeers(me);
  ActivityView[] activity = new ActivityView[peers.length];
  for(int i=0;i<peers.length;i++) {
   PeerView peer = peers[i];
   activity[i] = new ActivityView("ride", peer.displayName(),
    "heading to " + peer.sharedDestination() + " (" + peer.groupStatus().toLowerCase() + ")",
    peer.sharedWhen());
  }
  CarpoolGroup[] mine = carpools.getGroupsFor(me);
  int rides = 0;
  for(CarpoolGroup group : mine) if("OPEN".equals(group.getStatus())) rides++;
  return new SocialPage(peers, activity, mine.length, rides);
 }

 @GetMapping("/connections")
 public ConnectionsPage connections(@RequestHeader(value="Authorization", required=false) String authHeader) {
  String me = auth.requireUser(authHeader);
  PublicProfileView[] friendViews = profilesFor(friends.friendIds(me), me);
  PublicProfileView[] incoming = profilesFor(friends.incomingRequestIds(me), me);
  PublicProfileView[] outgoing = profilesFor(friends.outgoingRequestIds(me), me);
  PeerView[] peers = sharedPeers(me);
  PeerView[] suggestions = new PeerView[peers.length];
  int n = 0;
  for(PeerView peer : peers)
   if(!friends.hasRelationship(me, peer.studentId())) suggestions[n++] = peer;
  return new ConnectionsPage(friendViews, incoming, outgoing, Arrays.copyOf(suggestions, n));
 }

 /**
  * Social search, like Instagram's: students by name or student ID. Precondition: signed in; q has 2 to 40
  * characters. Postcondition: up to 20 students who let others find them (never you), best match first.
  * Friends and people from your rides are always found.
  */
 @GetMapping("/search")
 public SearchPage search(@RequestHeader(value="Authorization", required=false) String authHeader,
                          @RequestParam(defaultValue = "") String q) {
  String me = auth.requireUser(authHeader);
  String query = q.strip();
  if(query.length() < 2) throw new IllegalArgumentException("Type at least 2 letters or digits");
  if(query.length() > 40) throw new IllegalArgumentException("That search is too long");
  String[] ids = auth.findStudents(query, 60);
  SearchHit[] hits = new SearchHit[20];
  int n = 0;
  for(int i=0; i<ids.length && n<hits.length; i++) {
   String id = ids[i];
   if(id.equals(me)) continue;
   boolean shared = hasSharedGroup(me, id);
   if(!profiles.searchable(id) && !shared && !friends.hasRelationship(me, id)) continue; // they chose not to be found
   String name = auth.displayNameOf(id);
   String status = friends.requestState(me, id);
   hits[n++] = new SearchHit(id, name.isBlank() ? "UM student" : name, avatarFileFor(id), profiles.get(id, "faculty"),
    status, "NONE".equals(status), shared);
  }
  return new SearchPage(Arrays.copyOf(hits, n), profiles.searchable(me));
 }

 @GetMapping("/profile")
 public PublicProfileView profile(@RequestHeader(value="Authorization", required=false) String authHeader,
                                 @RequestParam String studentId) {
  String me = auth.requireUser(authHeader);
  String target = requireStudentId(studentId);
  requireVisibleProfile(me, target);
  return profileView(me, target);
 }

 @PostMapping("/friend-requests")
 public Ok requestFriend(@RequestHeader(value="Authorization", required=false) String authHeader,
                         @RequestBody FriendRequestBody body) {
  String me = auth.requireUser(authHeader);
  if(body == null) throw new IllegalArgumentException("Student ID is required");
  String target = requireStudentId(body.studentId());
  if(!hasSharedGroup(me, target) && !nearby.mutuallyVisible(me, target) && !profiles.searchable(target))
   throw new ForbiddenException("NOT_DISCOVERABLE", "This student can't be found or added right now");
  friends.request(me, target);
  return new Ok(true);
 }

 @PostMapping("/friend-requests/{studentId}/accept")
 public Ok acceptFriend(@RequestHeader(value="Authorization", required=false) String authHeader,
                        @PathVariable String studentId) {
  String me = auth.requireUser(authHeader);
  friends.accept(me, requireStudentId(studentId));
  return new Ok(true);
 }

 @DeleteMapping("/friend-requests/{studentId}")
 public Ok dismissFriendRequest(@RequestHeader(value="Authorization", required=false) String authHeader,
                                @PathVariable String studentId) {
  String me = auth.requireUser(authHeader);
  friends.dismissRequest(me, requireStudentId(studentId));
  return new Ok(true);
 }

 @DeleteMapping("/friends/{studentId}")
 public Ok removeFriend(@RequestHeader(value="Authorization", required=false) String authHeader,
                        @PathVariable String studentId) {
  String me = auth.requireUser(authHeader);
  friends.removeFriend(me, requireStudentId(studentId));
  return new Ok(true);
 }

 @GetMapping("/discovery-areas")
 public NearbyPresenceStore.AreaOption[] discoveryAreas() {
  return nearby.areas();
 }

 @GetMapping("/nearby")
 public NearbyView[] nearby(@RequestHeader(value="Authorization", required=false) String authHeader) {
  String me = auth.requireUser(authHeader);
  NearbyPresenceStore.Match[] matches = nearby.matchesFor(me);
  NearbyView[] result = new NearbyView[matches.length];
  for(int i=0;i<matches.length;i++) {
   NearbyPresenceStore.Match match = matches[i];
   PublicProfileView profile = profileView(me, match.studentId());
   result[i] = new NearbyView(profile.studentId(), profile.displayName(), profile.avatarFile(),
    profile.faculty(), profile.residence(), match.proximity(), profile.connectionStatus(), profile.activeGroupId());
  }
  return result;
 }

 @PutMapping("/location/area")
 public Ok shareArea(@RequestHeader(value="Authorization", required=false) String authHeader,
                     @RequestBody LocationAreaBody body) {
  String me = auth.requireUser(authHeader);
  if(body == null) throw new IllegalArgumentException("Choose a campus area");
  nearby.shareArea(me, body.areaCode());
  return new Ok(true);
 }

 @PutMapping("/location/gps")
 public Ok shareGps(@RequestHeader(value="Authorization", required=false) String authHeader,
                    @RequestBody LocationGpsBody body) {
  String me = auth.requireUser(authHeader);
  if(body == null || body.latitude() == null || body.longitude() == null)
   throw new IllegalArgumentException("Location coordinates are required");
  nearby.shareGps(me, body.latitude(), body.longitude());
  return new Ok(true);
 }

 @DeleteMapping("/location")
 public Ok stopLocationSharing(@RequestHeader(value="Authorization", required=false) String authHeader) {
  String me = auth.requireUser(authHeader);
  nearby.clear(me);
  return new Ok(true);
 }

 /** A peer's public taste summary — only students who share a group with you. */
 @GetMapping("/peer-tastes")
 public PreferenceManager.Summary peerTastes(@RequestHeader(value="Authorization", required=false) String authHeader,
                                             @RequestParam String studentId) {
  String me = auth.requireUser(authHeader);
  if(!hasSharedGroup(me, requireStudentId(studentId)))
   throw new IllegalArgumentException("You can only see tastes of students you share a group with");
  return preferences.summary(studentId);
 }

 /** A peer's public favourite restaurants (id+name only). */
 @GetMapping("/peer-favourites")
 public FavouriteView[] peerFavourites(@RequestHeader(value="Authorization", required=false) String authHeader,
                                           @RequestParam String studentId) {
  String me = auth.requireUser(authHeader);
  if(!hasSharedGroup(me, requireStudentId(studentId)))
   throw new IllegalArgumentException("You can only see favourites of students you share a group with");
  PreferenceManager.Summary summary = preferences.summary(studentId);
  FavouriteView[] result = new FavouriteView[summary.favourites.length];
  for(int i=0;i<result.length;i++) {
   PreferenceManager.Item favourite = summary.favourites[i];
   String id = favourite.value();
   if(id.startsWith("restaurant:")) id = id.substring(11);
   else if(id.startsWith("favourite:")) id = id.substring(10);
   result[i] = new FavouriteView(id, favourite.label());
  }
  return result;
 }

 public record FavouriteView(String restaurantId, String name) {}

 private PeerView[] sharedPeers(String me) {
  CarpoolGroup[] groups = carpools.getGroupsFor(me);
  int room = 0;
  for(CarpoolGroup group : groups) room += group.getMemberUserIds()==null ? 0 : group.getMemberUserIds().length;
  PeerView[] result = new PeerView[room];
  int n = 0;
  for(CarpoolGroup group : groups) {
   String[] members = group.getMemberUserIds();
   for(int i=0; group.getMemberCount()>0 && members!=null && i<members.length; i++) {
    String other = members[i];
    if(other == null || other.equals(me) || containsPeer(result, n, other)) continue;
    result[n++] = peerView(other, group);
   }
  }
  return Arrays.copyOf(result, n);
 }

 private PeerView peerView(String studentId, CarpoolGroup group) {
  String name = auth.displayNameOf(studentId);
  return new PeerView(studentId, name.isBlank() ? "UM student" : name, avatarFileFor(studentId),
   profiles.get(studentId, "faculty"), profiles.get(studentId, "residence"),
   group.getDestinationArea(), group.getDepartureDateTime(), group.getStatus(),
   group.isActive() ? group.getGroupId() : null);
 }

 private PublicProfileView[] profilesFor(String[] ids, String me) {
  PublicProfileView[] result = new PublicProfileView[ids.length];
  for(int i=0;i<ids.length;i++) result[i] = profileView(me, ids[i]);
  return result;
 }

 private PublicProfileView profileView(String me, String studentId) {
  String name = auth.displayNameOf(studentId);
  String status = friends.requestState(me, studentId);
  boolean canRequest = !me.equals(studentId) && "NONE".equals(status)
   && (hasSharedGroup(me, studentId) || nearby.mutuallyVisible(me, studentId));
  return new PublicProfileView(studentId, name.isBlank() ? "UM student" : name, avatarFileFor(studentId),
   profiles.get(studentId, "faculty"), profiles.get(studentId, "course"), profiles.get(studentId, "residence"),
   status, canRequest, activeSharedGroupId(me, studentId));
 }

 private String avatarFileFor(String studentId) {
  String avatar = profiles.get(studentId, "avatar");
  return AvatarController.isAvatarFileOf(studentId, avatar) ? avatar : null; // new uploads have a random part
 }

 private void requireVisibleProfile(String me, String target) {
  if(!me.equals(target) && !friends.hasRelationship(me, target)
    && !hasSharedGroup(me, target) && !nearby.mutuallyVisible(me, target))
   throw new ForbiddenException("PROFILE_PRIVATE", "You can only view profiles of people from your rides, friends, or a mutually opted-in nearby session");
 }

 private boolean hasSharedGroup(String me, String target) {
  for(CarpoolGroup group : carpools.getGroupsFor(me)) if(group.isMember(target)) return true;
  return false;
 }

 private String activeSharedGroupId(String me, String target) {
  for(CarpoolGroup group : carpools.getGroupsFor(me))
   if(group.isActive() && group.isMember(target)) return group.getGroupId();
  return null;
 }

 private static boolean containsPeer(PeerView[] peers, int count, String studentId) {
  for(int i=0;i<count;i++) if(peers[i].studentId().equals(studentId)) return true;
  return false;
 }

 private static String requireStudentId(String value) {
  String id = value == null ? "" : value.trim();
  if(!id.matches("\\d{8}")) throw new IllegalArgumentException("Student ID must be 8 digits");
  return id;
 }
}
