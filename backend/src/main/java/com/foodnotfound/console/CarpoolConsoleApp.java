package com.foodnotfound.console;

import com.foodnotfound.model.CarpoolGroup;
import com.foodnotfound.model.CarpoolRequest;
import com.foodnotfound.model.GroupMessage;
import com.foodnotfound.model.MatchResult;
import com.foodnotfound.service.CarpoolException;
import com.foodnotfound.service.CarpoolManager;
import com.foodnotfound.service.ChatManager;
import com.foodnotfound.util.TimeUtil;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Scanner;

/**
 * Independent Scanner-based console for the Member 4 carpool workflow (course rule:
 * the console must work even though the web interface exists). It reuses the same
 * CarpoolManager/ChatManager logic as the REST layer, so rules stay identical.
 * The console is a trusted local tool: it asks for the 8-digit student ID and calls the
 * managers directly (no PIN/token — those protect the web API).
 *
 * Run standalone (plain Java, no Spring):
 *   cd backend && mvn -q compile exec:java -Dexec.mainClass=com.foodnotfound.console.CarpoolConsoleApp
 * or via the scripts: scripts/run_carpool_console.(sh|bat)
 */
public class CarpoolConsoleApp {
 private static final DateTimeFormatter OUT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
 private final CarpoolManager carpool;
 private final ChatManager chat;
 private final Scanner in = new Scanner(System.in);
 private String currentUserId = null;

 public CarpoolConsoleApp(CarpoolManager carpool, ChatManager chat) {
  this.carpool = carpool;
  this.chat = chat;
 }

 public static void main(String[] args) {
  String dataDir = args.length>0 ? args[0] : "../data";
  CarpoolManager carpool = new CarpoolManager(30, dataDir);
  ChatManager chat = new ChatManager(dataDir, carpool);
  carpool.load();
  chat.load();
  new CarpoolConsoleApp(carpool, chat).run();
 }

 public void run() {
  println("=== 404 Food Not Found — Carpool Console (Member 4) ===");
  println("Users arrange their own ride. This app does not provide a driver or book Grab.\n");
  while(true) {
   if(currentUserId==null) {
    println("[1] Sign in with your student ID   [0] Exit");
    if(readInt(0,1)==0) { println("Bye!"); return; }
    print("Student ID (8 digits, e.g. 26005281): ");
    String id = readLine().trim();
    if(CarpoolManager.isStudentId(id)) currentUserId = id;
    else println("!! Student ID must be 8 digits, e.g. 26005281");
    continue;
   }
   println("\nSigned in as "+currentUserId);
   println("[1] Create carpool request   [2] Find compatible groups   [3] My groups");
   println("[4] Open group chat          [5] Leave a group            [6] Switch user   [0] Exit");
   int choice = readInt(0,6);
   try {
    switch(choice) {
     case 0 -> { println("Bye!"); return; }
     case 1 -> createRequest();
     case 2 -> findMatches();
     case 3 -> myGroups();
     case 4 -> openChat();
     case 5 -> leaveGroup();
     case 6 -> { currentUserId=null; }
    }
   } catch(IllegalArgumentException | CarpoolException e) {
    println("!! "+e.getMessage());
   }
  }
 }

 private void createRequest() {
  print("Destination area (e.g. SS2): ");
  String destination = readLine();
  print("Departure date and time (YYYY-MM-DDTHH:MM, e.g. "+exampleDeparture()+"): ");
  String departure = readLine();
  print("Total group size including you (2–8): ");
  int size = readInt(2,8);
  String pickup = "";
  while(pickup.isBlank()) { // one meeting point per ride: where the Grab picks everyone up
   print("Meeting point (e.g. KK8 or Main Gate): ");
   pickup = readLine();
  }
  print("Back by (optional HH:mm — Enter to skip): ");
  String returnBy = readLine();
  CarpoolRequest r = new CarpoolRequest();
  r.setUserId(currentUserId); r.setDestinationArea(destination);
  r.setDepartureDateTime(departure); r.setPreferredGroupSize(size);
  r.setPickupPoint(pickup); r.setReturnBy(returnBy);
  CarpoolGroup g;
  try { g = carpool.createGroup(r, false); }
  catch(CarpoolException e) {
   if(!"MATCHES_EXIST".equals(e.getCode())) throw e;
   println(e.getMessage());
   printMatches(e.getMatches());
   println("Join one of these instead? (number, 0 = create my own group anyway)");
   int pick = readInt(0, e.getMatches().length);
   if(pick>0) { joinConfirmed(e.getMatches()[pick-1]); return; }
   g = carpool.createGroup(r, true);
  }
  println("Request "+g.getRequestId()+" created — group "+g.getGroupId()+" is open, you are the creator.");
 }

 private void findMatches() {
  print("Destination area to search (e.g. SS2): ");
  String destination = readLine();
  print("Departure date and time (YYYY-MM-DDTHH:MM): ");
  String departure = readLine();
  MatchResult[] matches = carpool.findExplainedMatches(destination, departure, currentUserId);
  if(matches.length==0) { println("No compatible open groups right now."); return; }
  printMatches(matches);
  println("Join which group? (number, 0 = none)");
  int pick = readInt(0, matches.length);
  if(pick>0) joinConfirmed(matches[pick-1]);
 }

 private void printMatches(MatchResult[] matches) {
  for(int i=0;i<matches.length;i++) {
   MatchResult m = matches[i];
   println(String.format(" %d. [%s] %s  %s  %d/%d members%s — %s, %s",
    i+1, m.getGroupId(), m.getDestinationArea(), pretty(m.getDepartureDateTime()), m.getMemberCount(), m.getCapacity(),
    m.getPickupPoint()==null ? "" : "  pickup "+m.getPickupPoint(), m.getWhyMatched(), m.getTimeExplanation()));
  }
 }

 private void joinConfirmed(MatchResult m) {
  print("Confirm joining "+m.getGroupId()+" heading to "+m.getDestinationArea()+"? (y/n): ");
  if(!confirm()) return;
  carpool.join(m.getGroupId(), currentUserId);
  println("Joined "+m.getGroupId()+". You arrange your own transport with the other members.");
 }

 private void myGroups() {
  CarpoolGroup[] mine = carpool.getGroupsFor(currentUserId);
  if(mine.length==0) { println("You have no active groups."); return; }
  for(CarpoolGroup g:mine)
   println(String.format(" [%s] %s  %s  %s  %d/%d members%s",
    g.getGroupId(), g.getDestinationArea(), pretty(g.getDepartureDateTime()), g.getStatus(), g.getMemberCount(), g.getCapacity(),
    currentUserId.equals(g.getCreatorId()) ? "  (you created it)" : ""));
 }

 private void openChat() {
  CarpoolGroup[] mine = carpool.getGroupsFor(currentUserId);
  if(mine.length==0) { println("You have no groups to chat in."); return; }
  for(int i=0;i<mine.length;i++)
   println(String.format(" %d. %s  [%s] %s", i+1, mine[i].getDestinationArea(), mine[i].getGroupId(), mine[i].getStatus()));
  println("Open which chat? (number, 0 = none)");
  int pick = readInt(0, mine.length);
  if(pick==0) return;
  CarpoolGroup g = mine[pick-1];
  printMessages(g.getGroupId());
  println("Type messages and press Enter. 'q' to quit chat, 'leave' to leave the group.");
  while(true) {
   print("> ");
   String text = readLine().trim();
   if(text.equalsIgnoreCase("q")) return;
   if(text.equalsIgnoreCase("leave")) {
    carpool.leave(g.getGroupId(), currentUserId);
    println("You left "+g.getGroupId()+".");
    return;
   }
   if(text.isEmpty()) continue;
   try { sendWithConfirm(g.getGroupId(), text); printMessages(g.getGroupId()); }
   catch(CarpoolException e) { println("!! "+e.getMessage()); if("GROUP_CLOSED".equals(e.getCode())) return; }
  }
 }

 private void sendWithConfirm(String groupId, String text) {
  try { chat.send(groupId, currentUserId, text, false); }
  catch(CarpoolException e) {
   if(!"PERSONAL_INFO".equals(e.getCode())) throw e;
   print(e.getMessage()+" (y/n): ");
   if(confirm()) chat.send(groupId, currentUserId, text, true);
  }
 }

 private void printMessages(String groupId) {
  GroupMessage[] messages = chat.getMessages(groupId, currentUserId, null);
  if(messages.length==0) println("(no messages yet)");
  for(GroupMessage m:messages)
   println(" ["+m.getSentAt().substring(0,Math.min(16,m.getSentAt().length())).replace('T',' ')+"] "
    +("SYSTEM".equals(m.getType()) ? "* " : m.getSenderId()+": ")+m.getText()+(m.isFlagged() ? "  (flagged for review)" : ""));
 }

 private void leaveGroup() {
  myGroups();
  print("Group ID to leave: ");
  String groupId = readLine();
  CarpoolGroup updated = carpool.leave(groupId, currentUserId);
  println("CLOSED".equals(updated.getStatus()) && "EVERYONE_LEFT".equals(updated.getClosedReason())
   ? "You were the last member — group "+updated.getGroupId()+" is now closed."
   : "You left "+updated.getGroupId()+".");
 }

 private boolean confirm() { return readLine().trim().equalsIgnoreCase("y"); }
 private String readLine() { return in.hasNextLine() ? in.nextLine() : ""; }
 private int readInt(int min, int max) {
  while(true) {
   if(!in.hasNextLine()) return min; // EOF → safest choice (0 = exit/none)
   String s = readLine().trim();
   try {
    int v = Integer.parseInt(s);
    if(v>=min && v<=max) return v;
   } catch(NumberFormatException ignored) {}
   println("Please enter a number between "+min+" and "+max+".");
  }
 }
 private void println(String s) { System.out.println(s); }
 private void print(String s) { System.out.print(s); System.out.flush(); }
 private static String exampleDeparture() {
  return TimeUtil.minutes(TimeUtil.now().plusDays(2).withHour(19).withMinute(0));
 }
 private static String pretty(String iso) {
  try { return LocalDateTime.parse(iso).format(OUT); }
  catch(Exception e) { return iso; }
 }
}
