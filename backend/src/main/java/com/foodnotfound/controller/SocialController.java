package com.foodnotfound.controller;

import com.foodnotfound.model.CarpoolGroup;
import com.foodnotfound.service.AuthManager;
import com.foodnotfound.service.CarpoolManager;
import com.foodnotfound.service.PreferenceManager;
import com.foodnotfound.service.ProfileStore;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.List;

/**
 * Social page (spec v4): who you've ridden with, what they're up to, and your circle's activity.
 * Privacy rules: only PUBLIC profile fields surface (name, faculty, residence, avatar) —
 * IC/contact/plate never appear; students not in any shared group with you are not listed.
 */
@RestController @RequestMapping("/api/social")
public class SocialController {
 private final AuthManager auth;
 private final CarpoolManager carpools;
 private final PreferenceManager preferences;
 private final ProfileStore profiles;

 public SocialController(AuthManager auth, CarpoolManager carpools, PreferenceManager preferences,
                         ProfileStore profiles) {
  this.auth = auth; this.carpools = carpools; this.preferences = preferences;
  this.profiles = profiles;
 }

 public record PeerView(String studentId, String displayName, String avatarFile, String faculty,
                        String residence, String sharedDestination, String sharedWhen, String groupStatus) {}
 public record ActivityView(String kind, String who, String text, String at) {}
 public record SocialPage(List<PeerView> peers, List<ActivityView> activity, int groupsCount, int ridesCount) {}

 /** People you share (or shared) a group with — your circle. Signed-in only. */
 @GetMapping
 public SocialPage social(@RequestHeader(value="Authorization", required=false) String authHeader) {
  String me = auth.requireUser(authHeader);
  List<PeerView> peers = new ArrayList<>();
  List<ActivityView> activity = new ArrayList<>();
  CarpoolGroup[] mine = carpools.getGroupsFor(me);
  for(CarpoolGroup g : mine) {
   String[] members = g.getMemberUserIds();
   for(int i=0; g.getMemberCount()>0 && members!=null && i<members.length; i++) {
    String other = members[i];
    if(other.equals(me)) continue;
    // public fields only
    String name = auth.displayNameOf(other);
    String avatar = profiles.get(other, "avatar");
    if(avatar!=null && !avatar.matches("\\d{8}\\.(jpg|png|webp|gif)")) avatar = null;
    peers.add(new PeerView(other, name.isEmpty()? other : name, avatar,
     profiles.get(other, "faculty"), profiles.get(other, "residence"),
     g.getDestinationArea(), g.getDepartureDateTime(), g.getStatus()));
    activity.add(new ActivityView("ride", name.isEmpty()? other : name,
     "heading to " + g.getDestinationArea() + " (" + g.getStatus().toLowerCase() + ")",
     g.getDepartureDateTime()));
   }
  }
  int rides = 0;
  for(CarpoolGroup g : mine) if("OPEN".equals(g.getStatus())) rides++;
  return new SocialPage(peers, activity, mine.length, rides);
 }

 /** A peer's public taste summary — only students who share a group with you. */
 @GetMapping("/peer-tastes")
 public PreferenceManager.Summary peerTastes(@RequestHeader(value="Authorization", required=false) String authHeader,
                                             @RequestParam String studentId) {
  String me = auth.requireUser(authHeader);
  boolean sharesGroup = false;
  for(CarpoolGroup g : carpools.getGroupsFor(me)) {
   if(g.isMember(studentId)) { sharesGroup = true; break; }
  }
  if(!sharesGroup) throw new IllegalArgumentException("You can only see tastes of students you share a group with");
  return preferences.summary(studentId);
 }

 /** A peer's public favourite restaurants (id+name only). */
 @GetMapping("/peer-favourites")
 public List<FavouriteView> peerFavourites(@RequestHeader(value="Authorization", required=false) String authHeader,
                                           @RequestParam String studentId) {
  String me = auth.requireUser(authHeader);
  boolean sharesGroup = false;
  for(CarpoolGroup g : carpools.getGroupsFor(me)) {
   if(g.isMember(studentId)) { sharesGroup = true; break; }
  }
  if(!sharesGroup) throw new IllegalArgumentException("You can only see favourites of students you share a group with");
  PreferenceManager.Summary s = preferences.summary(studentId);
  List<FavouriteView> out = new ArrayList<>();
  for(PreferenceManager.Item f : s.favourites) {
   String rid = f.value().startsWith("favourite:") ? f.value().substring(10) : f.value();
   out.add(new FavouriteView(rid, f.label()));
  }
  return out;
 }
 public record FavouriteView(String restaurantId, String name) {}
}
