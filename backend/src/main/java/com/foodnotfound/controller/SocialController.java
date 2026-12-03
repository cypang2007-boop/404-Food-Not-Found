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

import java.util.ArrayList;
import java.util.List;

/**
 * Social profiles are limited to public fields and people found through a shared ride,
 * an accepted/pending connection, or a mutually opted-in nearby session.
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
 public record SocialPage(List<PeerView> peers, List<ActivityView> activity, int groupsCount, int ridesCount) {}
 public record PublicProfileView(String studentId, String displayName, String avatarFile, String faculty,
                                 String course, String residence, String connectionStatus, boolean canRequestFriend,
                                 String activeGroupId) {}
 public record NearbyView(String studentId, String displayName, String avatarFile, String faculty,
                          String residence, String proximity, String connectionStatus, String activeGroupId) {}
 public record ConnectionsPage(List<PublicProfileView> friends, List<PublicProfileView> incoming,
                               List<PublicProfileView> outgoing, List<PeerView> suggestions) {}
 public record FriendRequestBody(String studentId) {}
 public record LocationAreaBody(String areaCode) {}
 public record LocationGpsBody(Double latitude, Double longitude) {}
 public record Ok(boolean ok) {}

 /** People you share (or shared) a group with — your circle. Signed-in only. */
 @GetMapping
 public SocialPage social(@RequestHeader(value="Authorization", required=false) String authHeader) {
  String me = auth.requireUser(authHeader);
  List<PeerView> peers = sharedPeers(me);
  List<ActivityView> activity = new ArrayList<>();
  for(PeerView peer : peers) {
   activity.add(new ActivityView("ride", peer.displayName(),
    "heading to " + peer.sharedDestination() + " (" + peer.groupStatus().toLowerCase() + ")",
    peer.sharedWhen()));
  }
  CarpoolGroup[] mine = carpools.getGroupsFor(me);
  int rides = 0;
  for(CarpoolGroup group : mine) if("OPEN".equals(group.getStatus())) rides++;
  return new SocialPage(peers, activity, mine.length, rides);
 }

 @GetMapping("/connections")
 public ConnectionsPage connections(@RequestHeader(value="Authorization", required=false) String authHeader) {
  String me = auth.requireUser(authHeader);
  List<PublicProfileView> friendViews = profilesFor(friends.friendIds(me), me);
  List<PublicProfileView> incoming = profilesFor(friends.incomingRequestIds(me), me);
  List<PublicProfileView> outgoing = profilesFor(friends.outgoingRequestIds(me), me);
  List<PeerView> suggestions = new ArrayList<>();
  for(PeerView peer : sharedPeers(me))
   if(!friends.hasRelationship(me, peer.studentId())) suggestions.add(peer);
  return new ConnectionsPage(friendViews, incoming, outgoing, suggestions);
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
  if(!hasSharedGroup(me, target) && !nearby.mutuallyVisible(me, target))
   throw new ForbiddenException("NOT_DISCOVERABLE", "You can only send a request to someone from a shared ride or a mutually opted-in nearby session");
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
 public List<NearbyView> nearby(@RequestHeader(value="Authorization", required=false) String authHeader) {
  String me = auth.requireUser(authHeader);
  List<NearbyView> result = new ArrayList<>();
  for(NearbyPresenceStore.Match match : nearby.matchesFor(me)) {
   PublicProfileView profile = profileView(me, match.studentId());
   result.add(new NearbyView(profile.studentId(), profile.displayName(), profile.avatarFile(),
    profile.faculty(), profile.residence(), match.proximity(), profile.connectionStatus(), profile.activeGroupId()));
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
 public List<FavouriteView> peerFavourites(@RequestHeader(value="Authorization", required=false) String authHeader,
                                           @RequestParam String studentId) {
  String me = auth.requireUser(authHeader);
  if(!hasSharedGroup(me, requireStudentId(studentId)))
   throw new IllegalArgumentException("You can only see favourites of students you share a group with");
  PreferenceManager.Summary summary = preferences.summary(studentId);
  List<FavouriteView> result = new ArrayList<>();
  for(PreferenceManager.Item favourite : summary.favourites) {
   String id = favourite.value();
   if(id.startsWith("restaurant:")) id = id.substring(11);
   else if(id.startsWith("favourite:")) id = id.substring(10);
   result.add(new FavouriteView(id, favourite.label()));
  }
  return result;
 }

 public record FavouriteView(String restaurantId, String name) {}

 private List<PeerView> sharedPeers(String me) {
  List<PeerView> result = new ArrayList<>();
  for(CarpoolGroup group : carpools.getGroupsFor(me)) {
   String[] members = group.getMemberUserIds();
   for(int i=0; group.getMemberCount()>0 && members!=null && i<members.length; i++) {
    String other = members[i];
    if(other.equals(me) || containsPeer(result, other)) continue;
    result.add(peerView(other, group));
   }
  }
  return result;
 }

 private PeerView peerView(String studentId, CarpoolGroup group) {
  String name = auth.displayNameOf(studentId);
  return new PeerView(studentId, name.isBlank() ? "UM student" : name, avatarFileFor(studentId),
   profiles.get(studentId, "faculty"), profiles.get(studentId, "residence"),
   group.getDestinationArea(), group.getDepartureDateTime(), group.getStatus(),
   group.isActive() ? group.getGroupId() : null);
 }

 private List<PublicProfileView> profilesFor(String[] ids, String me) {
  List<PublicProfileView> result = new ArrayList<>();
  for(String id : ids) result.add(profileView(me, id));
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
  return avatar != null && avatar.matches("\\d{8}\\.(jpg|png|webp|gif)")
   && avatar.startsWith(studentId + ".") ? avatar : null;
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

 private static boolean containsPeer(List<PeerView> peers, String studentId) {
  for(PeerView peer : peers) if(peer.studentId().equals(studentId)) return true;
  return false;
 }

 private static String requireStudentId(String value) {
  String id = value == null ? "" : value.trim();
  if(!id.matches("\\d{8}")) throw new IllegalArgumentException("Student ID must be 8 digits");
  return id;
 }
}
