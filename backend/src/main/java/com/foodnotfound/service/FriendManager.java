package com.foodnotfound.service;

import com.foodnotfound.util.FileStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import jakarta.annotation.PostConstruct;
import java.nio.file.Path;

@Service
public class FriendManager {
 private static final int MAX_RELATIONSHIPS = 20000;
 private static final int MAX_PENDING_PER_USER = 20;

 private final String[] requesters = new String[MAX_RELATIONSHIPS];
 private final String[] recipients = new String[MAX_RELATIONSHIPS];
 private final String[] states = new String[MAX_RELATIONSHIPS];
 private int count;
 private final Path file;

 public FriendManager(@Value("${carpool.data.dir:../data}") String dataDir) {
  file = Path.of(dataDir, "social_connections.txt");
 }

 @PostConstruct
 public synchronized void load() {
  count = 0;
  for(String line : FileStore.readLines(file)) {
   String[] fields = FileStore.splitFields(line);
   if(fields.length < 3 || !validId(fields[0]) || !validId(fields[1])
     || fields[0].equals(fields[1]) || !(fields[2].equals("PENDING") || fields[2].equals("ACCEPTED"))
     || count >= MAX_RELATIONSHIPS || findPair(fields[0], fields[1]) >= 0) continue;
   requesters[count] = fields[0];
   recipients[count] = fields[1];
   states[count] = fields[2];
   count++;
  }
 }

 public synchronized void request(String requester, String recipient) {
  requireId(requester);
  requireId(recipient);
  if(requester.equals(recipient)) throw new IllegalArgumentException("You can't add yourself as a friend");
  int pair = findPair(requester, recipient);
  if(pair >= 0) {
   if("ACCEPTED".equals(states[pair])) throw new ConflictException("ALREADY_FRIENDS", "You're already friends");
   if(requesters[pair].equals(requester)) throw new ConflictException("REQUEST_PENDING", "Your friend request is already pending");
   throw new ConflictException("REQUEST_RECEIVED", "They've already sent you a request — accept or decline it");
  }
  if(pendingCount(requester) >= MAX_PENDING_PER_USER)
   throw new ConflictException("REQUEST_LIMIT", "You have too many pending friend requests");
  if(count >= MAX_RELATIONSHIPS) throw new ConflictException("STORAGE_FULL", "Friend requests are full right now — please try again later");
  requesters[count] = requester;
  recipients[count] = recipient;
  states[count] = "PENDING";
  count++;
  persist();
 }

 public synchronized void accept(String recipient, String requester) {
  requireId(recipient);
  requireId(requester);
  int pair = findPair(requester, recipient);
  if(pair < 0 || !"PENDING".equals(states[pair]) || !recipients[pair].equals(recipient))
   throw new ConflictException("REQUEST_NOT_PENDING", "There is no incoming friend request to accept");
  states[pair] = "ACCEPTED";
  persist();
 }

 public synchronized void dismissRequest(String actor, String other) {
  requireId(actor);
  requireId(other);
  int pair = findPair(actor, other);
  if(pair < 0 || !"PENDING".equals(states[pair]))
   throw new ConflictException("REQUEST_NOT_PENDING", "There is no pending friend request to dismiss");
  removeAt(pair);
  persist();
 }

 public synchronized void removeFriend(String actor, String other) {
  requireId(actor);
  requireId(other);
  int pair = findPair(actor, other);
  if(pair < 0 || !"ACCEPTED".equals(states[pair]))
   throw new ConflictException("NOT_FRIENDS", "You're not friends");
  removeAt(pair);
  persist();
 }

 /** Remove accepted friendships and pending requests in either direction for a deleted account. */
 public synchronized void deleteForUser(String userId) {
  requireId(userId);
  boolean changed = false;
  for(int i=0;i<count;) {
   if(requesters[i].equals(userId) || recipients[i].equals(userId)) {
    removeAt(i);
    changed = true;
   } else i++;
  }
  if(changed) persist();
 }

 public synchronized boolean areFriends(String first, String second) {
  int pair = findPair(first, second);
  return pair >= 0 && "ACCEPTED".equals(states[pair]);
 }

 public synchronized boolean hasPendingRequest(String first, String second) {
  int pair = findPair(first, second);
  return pair >= 0 && "PENDING".equals(states[pair]);
 }

 public synchronized boolean hasRelationship(String first, String second) {
  return findPair(first, second) >= 0;
 }

 public synchronized String requestState(String actor, String other) {
  int pair = findPair(actor, other);
  if(pair < 0) return "NONE";
  if("ACCEPTED".equals(states[pair])) return "FRIEND";
  return requesters[pair].equals(actor) ? "OUTGOING" : "INCOMING";
 }

 public synchronized String[] friendIds(String user) {
  return idsFor(user, "FRIEND");
 }

 public synchronized String[] incomingRequestIds(String user) {
  return idsFor(user, "INCOMING");
 }

 public synchronized String[] outgoingRequestIds(String user) {
  return idsFor(user, "OUTGOING");
 }

 private String[] idsFor(String user, String kind) {
  String[] temp = new String[count];
  int n = 0;
  for(int i=0;i<count;i++) {
   boolean accepted = "ACCEPTED".equals(states[i]);
   boolean incoming = "PENDING".equals(states[i]) && recipients[i].equals(user);
   boolean outgoing = "PENDING".equals(states[i]) && requesters[i].equals(user);
   if("FRIEND".equals(kind) && accepted && (requesters[i].equals(user) || recipients[i].equals(user)))
    temp[n++] = requesters[i].equals(user) ? recipients[i] : requesters[i];
   else if("INCOMING".equals(kind) && incoming) temp[n++] = requesters[i];
   else if("OUTGOING".equals(kind) && outgoing) temp[n++] = recipients[i];
  }
  String[] result = new String[n];
  System.arraycopy(temp, 0, result, 0, n);
  return result;
 }

 private int pendingCount(String user) {
  int n = 0;
  for(int i=0;i<count;i++)
   if("PENDING".equals(states[i]) && (requesters[i].equals(user) || recipients[i].equals(user))) n++;
  return n;
 }

 private int findPair(String first, String second) {
  for(int i=0;i<count;i++)
   if((requesters[i].equals(first) && recipients[i].equals(second))
     || (requesters[i].equals(second) && recipients[i].equals(first))) return i;
  return -1;
 }

 private void removeAt(int index) {
  for(int i=index;i<count-1;i++) {
   requesters[i] = requesters[i+1];
   recipients[i] = recipients[i+1];
   states[i] = states[i+1];
  }
  count--;
  requesters[count] = null;
  recipients[count] = null;
  states[count] = null;
 }

 private void persist() {
  String[] lines = new String[count];
  for(int i=0;i<count;i++) lines[i] = FileStore.joinFields(requesters[i], recipients[i], states[i]);
  FileStore.writeLines(file, lines);
 }

 private static void requireId(String id) {
  if(!validId(id)) throw new IllegalArgumentException("Student ID must be 8 digits");
 }

 private static boolean validId(String id) {
  return id != null && id.matches("\\d{8}");
 }
}
