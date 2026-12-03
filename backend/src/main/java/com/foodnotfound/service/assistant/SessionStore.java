package com.foodnotfound.service.assistant;

import java.security.SecureRandom;

/**
 * #7 assistant sessions are private:
 * - ids are "AS-" + 16 random hex characters (never sequential, never restart at AS-1);
 * - a session belongs to its owner (studentId, or a guest marker for signed-out chats);
 * - an unknown id, or an id owned by someone else, gets a brand-new session with a NEW random id —
 *   the client's string is never reused;
 * - the store is a bounded plain array; when full, the least-recently-used session is evicted.
 */
public class SessionStore {
 private final ConversationSession[] sessions;
 private int count = 0;
 private long tick = 0;
 private final SecureRandom random = new SecureRandom();

 public SessionStore(int capacity) { sessions = new ConversationSession[Math.max(2, capacity)]; }

 /** The caller's own session for this id, or a fresh one. studentId null = guest. */
 public synchronized ConversationSession obtain(String clientSessionId, String studentId) {
  if(clientSessionId!=null) {
   ConversationSession s = find(clientSessionId.trim());
   if(s!=null && belongsTo(s, studentId)) { s.lastUsed = ++tick; return s; }
  }
  return create(studentId);
 }

 /** A brand-new session (reset button). */
 public synchronized ConversationSession create(String studentId) {
  String id;
  do { id = "AS-"+randomHex(8); } while(find(id)!=null);
  String owner = studentId!=null ? studentId : "guest:"+randomHex(8);
  ConversationSession s = new ConversationSession(id, owner, studentId);
  s.lastUsed = ++tick;
  if(count<sessions.length) sessions[count++] = s;
  else sessions[leastRecentlyUsed()] = s;
  return s;
 }

 public synchronized int size() { return count; }

 /** Forget the in-memory assistant state for a deleted account. */
 public synchronized void deleteForStudent(String studentId) {
  int kept=0;
  for(int i=0;i<count;i++) {
   if(studentId.equals(sessions[i].studentId)) continue;
   sessions[kept++]=sessions[i];
  }
  for(int i=kept;i<count;i++) sessions[i]=null;
  count=kept;
 }

 /** Owner check: a student only gets their own sessions; a guest only gets guest sessions. */
 private static boolean belongsTo(ConversationSession s, String studentId) {
  if(studentId==null) return s.studentId==null;
  return studentId.equals(s.studentId);
 }

 private ConversationSession find(String id) {
  for(int i=0;i<count;i++) if(sessions[i].sessionId.equals(id)) return sessions[i];
  return null;
 }

 private int leastRecentlyUsed() {
  int oldest = 0;
  for(int i=1;i<count;i++) if(sessions[i].lastUsed < sessions[oldest].lastUsed) oldest = i;
  return oldest;
 }

 private String randomHex(int bytes) {
  byte[] b = new byte[bytes];
  random.nextBytes(b);
  StringBuilder sb = new StringBuilder();
  for(byte x:b) sb.append(String.format("%02x", x));
  return sb.toString();
 }
}
