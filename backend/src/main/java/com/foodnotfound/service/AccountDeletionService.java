package com.foodnotfound.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import java.io.IOException;
import java.nio.file.Path;

/** Removes private account data while preserving shared ride history and group conversations. */
@Service
public class AccountDeletionService {
 private final AuthManager auth;
 private final CarpoolManager carpools;
 private final PreferenceManager preferences;
 private final FriendManager friends;
 private final NearbyPresenceStore nearby;
 private final ConversationStore conversations;
 private final ProfileStore profiles;
 private final AssistantOrchestrator assistant;
 private final RideHistory rideHistory;
 private RideWatches rideWatches;
 @org.springframework.beans.factory.annotation.Autowired(required=false)
 public void setRideWatches(RideWatches w) { this.rideWatches = w; }
 private ActivityLog activity;
 @org.springframework.beans.factory.annotation.Autowired(required=false)
 public void setActivityLog(ActivityLog a) { this.activity = a; }
 private ModerationDesk desk;
 @org.springframework.beans.factory.annotation.Autowired(required=false)
 public void setDesk(ModerationDesk d) { this.desk = d; }
 private BusReports busReports;
 @org.springframework.beans.factory.annotation.Autowired(required=false)
 public void setBusReports(BusReports b) { this.busReports = b; }
 private SavedRoutes savedRoutes;
 @org.springframework.beans.factory.annotation.Autowired(required=false)
 public void setSavedRoutes(SavedRoutes r) { this.savedRoutes = r; }
 private final Path avatarDir;

 public AccountDeletionService(AuthManager auth, CarpoolManager carpools, PreferenceManager preferences,
                               FriendManager friends, NearbyPresenceStore nearby, ConversationStore conversations,
                               ProfileStore profiles, AssistantOrchestrator assistant, RideHistory rideHistory,
                               @Value("${carpool.data.dir:../data}") String dataDir) {
  this.auth = auth;
  this.carpools = carpools;
  this.preferences = preferences;
  this.friends = friends;
  this.nearby = nearby;
  this.conversations = conversations;
  this.profiles = profiles;
  this.assistant = assistant;
  this.rideHistory = rideHistory;
  Path dataPath = Path.of(dataDir).toAbsolutePath().normalize();
  Path parent = dataPath.getParent();
  if(parent==null) throw new IllegalArgumentException("The data directory must have a parent directory");
  this.avatarDir = parent.resolve("backend").resolve("uploads").resolve("avatars");
 }

 public void delete(String authorizationHeader, String pin) throws IOException {
  String user = auth.verifyAccountDeletion(authorizationHeader, pin);
  carpools.leaveAllActiveGroups(user);
  conversations.deleteForUser(user);
  assistant.deleteForStudent(user);
  preferences.deleteForUser(user);
  rideHistory.deleteForUser(user);
  if(rideWatches!=null) rideWatches.deleteForUser(user);
  if(activity!=null) activity.deleteForUser(user);
  if(busReports!=null) busReports.forget(user); // their bus reports and votes
  if(savedRoutes!=null) savedRoutes.forget(user); // bus/train trips they kept
  if(desk!=null) desk.forget(user); // notes in their Inbox (mutes/suspensions and the admin log stay: they are the admins' record)
  friends.deleteForUser(user);
  nearby.clear(user);
  profiles.deleteForUser(user);
  deleteAvatarFiles(user);
  auth.deleteAccount(authorizationHeader, pin);
 }

 private void deleteAvatarFiles(String user) throws IOException {
  com.foodnotfound.controller.AvatarController.deleteAvatarsOf(avatarDir, user, null);
 }
}
