package com.foodnotfound.service.assistant;

/**
 * One assistant conversation (in memory only — chat history need not survive a restart).
 * #7 every session is bound to its owner: a studentId, or a per-session guest marker.
 * #96 arrays + counters only: the turn log and the preference signals are ring buffers.
 */
public class ConversationSession {
 public static final int MAX_TURNS = 10;
 public static final int MAX_SIGNALS = 20;

 final String sessionId;
 final String owner;      // "26005281" or "guest:<random>"
 final String studentId;  // null for guests
 long lastUsed;           // LRU tick (SessionStore evicts the least recently used)

 String intent;           // topic of the conversation (carpool, food, plan_trip, ...)
 final Slots slots = new Slots();
 String pendingSlot;      // the slot the assistant last asked for (destination | time | cuisine)
 String pendingPrefConfirm; // "cuisine=Japanese" offered as a save_pref button
 boolean prefDeclined;    // "no" to the offer → don't ask again this session
 boolean prefTrusted;      // spec v3 7e: the student already confirmed one taste this session →
                           // later consistent signals save silently (with an undo action, never hidden)
 boolean askedFoodQuestion; // #77 never loop asking for cuisine

 // #61 the group IDs the last reply listed, in display order ("join the second one")
 String[] lastListed = new String[0];

 // ring buffer of {role, text}
 private final String[][] turns = new String[MAX_TURNS][];
 private int turnStart = 0, turnCount = 0;
 // ring buffer of {key, value} preference signals
 private final String[][] signals = new String[MAX_SIGNALS][];
 private int signalStart = 0, signalCount = 0;

 ConversationSession(String sessionId, String owner, String studentId) {
  this.sessionId = sessionId; this.owner = owner; this.studentId = studentId;
 }

 public String getSessionId() { return sessionId; }
 public String getStudentId() { return studentId; }
 public Slots getSlots() { return slots; }
 public boolean isGuest() { return studentId==null; }

 void logTurn(String role, String text) {
  String t = text==null ? "" : (text.length()>300 ? text.substring(0,300) : text);
  int slot = (turnStart+turnCount) % MAX_TURNS;
  turns[slot] = new String[]{role, t};
  if(turnCount<MAX_TURNS) turnCount++; else turnStart = (turnStart+1) % MAX_TURNS;
 }

 /** Turns oldest → newest. */
 String[][] turns() {
  String[][] out = new String[turnCount][];
  for(int i=0;i<turnCount;i++) out[i] = turns[(turnStart+i) % MAX_TURNS];
  return out;
 }

 void addSignal(String key, String value) {
  int slot = (signalStart+signalCount) % MAX_SIGNALS;
  signals[slot] = new String[]{key, value};
  if(signalCount<MAX_SIGNALS) signalCount++; else signalStart = (signalStart+1) % MAX_SIGNALS;
 }

 /** How many signals have this key and value. */
 int countSignal(String key, String value) {
  int n = 0;
  for(int i=0;i<signalCount;i++) {
   String[] s = signals[(signalStart+i) % MAX_SIGNALS];
   if(s[0].equals(key) && s[1].equalsIgnoreCase(value)) n++;
  }
  return n;
 }
}
