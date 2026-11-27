package com.foodnotfound.console;

import com.foodnotfound.model.CarpoolGroup;
import com.foodnotfound.model.CarpoolRequest;
import com.foodnotfound.model.GroupMessage;
import com.foodnotfound.service.ChatManager;
import com.foodnotfound.service.CarpoolManager;
import com.foodnotfound.service.ConflictException;
import com.foodnotfound.service.NotFoundException;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Scanner;

/**
 * Independent Scanner-based console for the Member 4 carpool workflow (course rule:
 * the console must work even though the web interface exists). It reuses the same
 * CarpoolManager/ChatManager logic as the REST layer, so rules stay identical —
 * validation, matching, capacity, join/leave, closure and chat all behave the same
 * whether driven by console or web.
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
    println("[1] Sign in as a user   [0] Exit");
    if(readInt(0,1)==0) { println("Bye!"); return; }
    print("User ID (e.g. U001): ");
    currentUserId = readLine();
    if(currentUserId.isBlank()) currentUserId=null;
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
   } catch(IllegalArgumentException | ConflictException | NotFoundException e) {
    println("!! "+e.getMessage());
   }
  }
 }

 private void createRequest() {
  print("Destination area (e.g. SS2): ");
  String destination = readLine();
  print("Departure date and time (YYYY-MM-DDTHH:MM, e.g. "+exampleDeparture()+"): ");
  String departure = readLine();
  print("Preferred group size (2–8): ");
  int size = readInt(2,8);
  CarpoolRequest r = new CarpoolRequest();
  r.setUserId(currentUserId); r.setDestinationArea(destination);
  r.setDepartureDateTime(departure); r.setPreferredGroupSize(size);
  CarpoolRequest created = carpool.create(r);
  println("Request created: "+created.getRequestId()+" — open group created, you are the first member.");
 }

 private void findMatches() {
  print("Destination area to search (e.g. SS2): ");
  String destination = readLine();
  print("Departure date and time (YYYY-MM-DDTHH:MM): ");
  String departure = readLine();
  CarpoolGroup[] matches = carpool.findMatches(destination, departure, currentUserId);
  if(matches.length==0) { println("No compatible open groups right now."); return; }
  for(int i=0;i<matches.length;i++) {
   CarpoolGroup g = matches[i];
   println(String.format(" %d. %s  %s  %d/%d members  [%s]",
    i+1, g.getDestinationArea(), pretty(g.getDepartureDateTime()), g.getMemberCount(), g.getCapacity(), g.getGroupId()));
  }
  println("Join which group? (number, 0 = none)");
  int pick = readInt(0, matches.length);
  if(pick==0) return;
  CarpoolGroup g = matches[pick-1];
  print("Confirm joining "+g.getGroupId()+" heading to "+g.getDestinationArea()+"? (y/n): ");
  if(confirm()) {
   carpool.join(g.getGroupId(), currentUserId);
   println("Joined "+g.getGroupId()+". You arrange your own transport with the other members.");
  }
 }

 private void myGroups() {
  CarpoolGroup[] mine = carpool.getGroupsFor(currentUserId);
  if(mine.length==0) { println("You have no active groups."); return; }
  for(CarpoolGroup g:mine)
   println(String.format(" %s  %s  %s  %d/%d members  [%s]",
    g.getDestinationArea(), pretty(g.getDepartureDateTime()), g.getStatus(), g.getMemberCount(), g.getCapacity(), g.getGroupId()));
 }

 private void openChat() {
  CarpoolGroup[] mine = carpool.getGroupsFor(currentUserId);
  if(mine.length==0) { println("You have no groups to chat in."); return; }
  for(int i=0;i<mine.length;i++)
   println(String.format(" %d. %s  [%s]", i+1, mine[i].getDestinationArea(), mine[i].getGroupId()));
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
   try { chat.send(g.getGroupId(), currentUserId, text); printMessages(g.getGroupId()); }
   catch(ConflictException e) { println("!! "+e.getMessage()); return; }
  }
 }

 private void printMessages(String groupId) {
  GroupMessage[] messages = chat.getMessages(groupId);
  if(messages.length==0) println("(no messages yet)");
  for(GroupMessage m:messages)
   println(" ["+m.getSentAt().substring(0,Math.min(16,m.getSentAt().length()))+"] "+m.getSenderId()+": "+m.getText());
 }

 private void leaveGroup() {
  myGroups();
  print("Group ID to leave: ");
  String groupId = readLine();
  CarpoolGroup updated = carpool.leave(groupId, currentUserId);
  println("CLOSED".equals(updated.getStatus())
   ? "You were the last member — group "+groupId+" is now closed."
   : "You left "+groupId+".");
 }

 private boolean confirm() { return readLine().trim().equalsIgnoreCase("y"); }
 private String readLine() { return in.hasNextLine() ? in.nextLine() : ""; }
 private int readInt(int min, int max) {
  while(true) {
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
  return LocalDateTime.now().plusDays(2).withHour(19).withMinute(0).format(DateTimeFormatter.ISO_LOCAL_DATE_TIME).substring(0,16);
 }
 private static String pretty(String iso) {
  try { return LocalDateTime.parse(iso).format(OUT); }
  catch(Exception e) { return iso; }
 }
}
