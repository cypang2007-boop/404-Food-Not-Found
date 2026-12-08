package com.foodnotfound.service;

import com.foodnotfound.util.FileStore;
import com.foodnotfound.util.TimeUtil;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;

/**
 * Bus and train routes a student kept from Plan ("Save trip"), so Saved can show them next to their carpool
 * rides and plan the same trip again with one tap.
 *
 * File: data/saved_routes.txt (git-ignored), one route per line, fields split by "|" (FileStore escaping):
 * id | studentId | savedAt | restaurantId | placeName | destinationArea | origin | lines | minutes | fareSen
 * lines = the rides in order, e.g. "Kelana Jaya Line>T790"; fareSen = -1 when the fare is unknown.
 * No location is stored: only the place's name and the lines. Plain arrays and a counter (course rule).
 */
@Service
public class SavedRoutes {
 static final int MAX = 5000, PER_STUDENT = 30;

 /** One saved route as the page sees it. */
 public record Route(String id, String savedAt, String restaurantId, String placeName, String destinationArea,
                     String origin, String[] lines, int minutes, int fareSen) {}

 private final Path file;
 private final String[] id = new String[MAX], student = new String[MAX], savedAt = new String[MAX], restaurantId = new String[MAX],
  place = new String[MAX], area = new String[MAX], origin = new String[MAX], lines = new String[MAX];
 private final int[] minutes = new int[MAX], fare = new int[MAX];
 private int count;

 /**
  * Loads the file once. Precondition: dataDir is a folder path. Postcondition: broken lines are skipped,
  * the rest are kept (a missing file means no saved routes yet).
  */
 public SavedRoutes(@Value("${carpool.data.dir:../data}") String dataDir) {
  file = Paths.get(dataDir).resolve("saved_routes.txt");
  for (String line : FileStore.readLines(file)) {
   String[] f = FileStore.splitFields(line);
   if (f.length < 10 || count == MAX) continue;
   try {
    minutes[count] = Integer.parseInt(f[8]);
    fare[count] = Integer.parseInt(f[9]);
   } catch (NumberFormatException e) { continue; }
   id[count] = f[0]; student[count] = f[1]; savedAt[count] = f[2]; restaurantId[count] = f[3]; place[count] = f[4];
   area[count] = f[5]; origin[count] = f[6]; lines[count] = f[7];
   count++;
  }
 }

 /** One line of plain text: control characters and runs of spaces become one space, cut to max characters. */
 private static String plain(String s, int max) {
  String t = s == null ? "" : s.replaceAll("[\\p{Cntrl}\\s]+", " ").strip();
  return t.length() > max ? t.substring(0, max) : t;
 }

 /**
  * Keeps a route for a student. Saving the same place with the same lines again returns the one already kept.
  * Precondition: a signed-in student; a place name; 1 to 6 lines; minutes 1–600; fareSen -1 (unknown) to 100000.
  * Postcondition: the saved route. Throws TransitException with a plain message for bad input or a full list.
  */
 public synchronized Route add(String me, String restId, String placeName, String destArea, String from, String[] rideLines,
                               int mins, int fareSen) {
  String rid = restId == null ? "" : restId.strip();
  if (!rid.matches("[A-Za-z0-9_.:-]{0,40}")) throw new TransitException("Unknown restaurant");
  String name = plain(placeName, 80), ar = plain(destArea, 60), org = plain(from, 60);
  if (name.isEmpty()) throw new TransitException("Say where the trip goes");
  if (rideLines == null || rideLines.length == 0 || rideLines.length > 6) throw new TransitException("A saved trip needs 1 to 6 buses or trains");
  String joined = "";
  for (int i = 0; i < rideLines.length; i++) {
   String l = plain(rideLines[i], 40).replace(">", " ");
   if (l.isEmpty()) throw new TransitException("A line name is missing");
   joined += (i == 0 ? "" : ">") + l;
  }
  if (mins < 1 || mins > 600) throw new TransitException("Trip minutes must be 1 to 600");
  if (fareSen < -1 || fareSen > 100000) throw new TransitException("Fare out of range");
  int mine = 0;
  for (int i = 0; i < count; i++) {
   if (!me.equals(student[i])) continue;
   mine++;
   if (place[i].equalsIgnoreCase(name) && lines[i].equals(joined)) return view(i);
  }
  if (mine >= PER_STUDENT) throw new TransitException("You can keep up to " + PER_STUDENT + " trips. Remove one first.");
  if (count == MAX) throw new TransitException("Saved trips are full right now");
  int i = count++;
  id[i] = "SR" + Long.toString(System.currentTimeMillis(), 36).toUpperCase() + i;
  student[i] = me; savedAt[i] = TimeUtil.now().withNano(0).toString(); restaurantId[i] = rid; place[i] = name; area[i] = ar;
  origin[i] = org; lines[i] = joined; minutes[i] = mins; fare[i] = fareSen;
  FileStore.appendLine(file, line(i));
  return view(i);
 }

 /** A student's saved routes, newest first. Postcondition: never null. */
 public synchronized Route[] forStudent(String me) {
  Route[] out = new Route[PER_STUDENT];
  int n = 0;
  for (int i = count - 1; i >= 0 && n < out.length; i--) if (me.equals(student[i])) out[n++] = view(i);
  return Arrays.copyOf(out, n);
 }

 /** Removes one of the student's own routes. Postcondition: false if it isn't theirs or doesn't exist. */
 public synchronized boolean remove(String me, String routeId) {
  for (int i = 0; i < count; i++) {
   if (!id[i].equals(routeId) || !me.equals(student[i])) continue;
   drop(i);
   saveAll();
   return true;
  }
  return false;
 }

 /** Account deletion: forgets every route of the student. */
 public synchronized void forget(String me) {
  for (int i = count - 1; i >= 0; i--) if (me.equals(student[i])) drop(i);
  saveAll();
 }

 private void drop(int i) {
  for (int j = i; j < count - 1; j++) {
   id[j] = id[j + 1]; student[j] = student[j + 1]; savedAt[j] = savedAt[j + 1]; restaurantId[j] = restaurantId[j + 1];
   place[j] = place[j + 1]; area[j] = area[j + 1]; origin[j] = origin[j + 1]; lines[j] = lines[j + 1];
   minutes[j] = minutes[j + 1]; fare[j] = fare[j + 1];
  }
  count--;
 }

 private String line(int i) {
  return FileStore.joinFields(id[i], student[i], savedAt[i], restaurantId[i], place[i], area[i], origin[i], lines[i],
   String.valueOf(minutes[i]), String.valueOf(fare[i]));
 }

 private void saveAll() {
  String[] out = new String[count];
  for (int i = 0; i < count; i++) out[i] = line(i);
  FileStore.writeLines(file, out);
 }

 private Route view(int i) {
  return new Route(id[i], savedAt[i], restaurantId[i], place[i], area[i], origin[i], lines[i].split(">"), minutes[i], fare[i]);
 }
}
