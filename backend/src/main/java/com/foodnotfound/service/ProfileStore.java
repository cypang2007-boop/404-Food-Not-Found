package com.foodnotfound.service;

import com.foodnotfound.util.FileStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import jakarta.annotation.PostConstruct;
import java.nio.file.Path;

/**
 * Extended student profile (spec v3 §2): faculty, course, car (plate/model), residence,
 * contact, IC, email, avatar, theme. Stored per student in profiles.txt as pipe-escaped
 * fields. Privacy: IC and contact are owner-only — never returned in group/chat APIs;
 * car plate is shared inside a joined group only when the owner enables it.
 * The 5th-field display name stays in user_pins.txt (AuthManager); this store holds the rest.
 */
@Service
public class ProfileStore {
 // plain array + counter (assignment rule)
 private static final int MAX = 2000;
 private final String[] ids = new String[MAX];
 private final String[] bundles = new String[MAX]; // pipe-escaped key=value;key=value bundle
 private int count = 0;
 private final Path file;

 /** What the owner sees and can edit (order = settings form order). IC and contact stay owner-only. */
 public static final String[] FIELDS = {
  "faculty","course","hasCar","carPlate","carModel","carShare","residence",
  "contact","ic","email","avatar","theme","personalise"
 };
 /** Fields any signed-in student may see about another (group contexts): none of the sensitive ones. */
 public static final String[] PUBLIC_FIELDS = {"faculty","course","residence","avatar"};

 public ProfileStore(@Value("${carpool.data.dir:../data}") String dataDir) {
  this.file = Path.of(dataDir, "profiles.txt");
 }

 @PostConstruct
 public synchronized void load() {
  count = 0;
  for(String line : FileStore.readLines(file)) {
   String[] f = FileStore.splitFields(line);
   if(f.length>=2 && !f[0].isBlank() && count<MAX) { ids[count]=f[0].trim(); bundles[count]=f[1]; count++; }
  }
 }

 public synchronized String get(String studentId, String field) {
  for(int i=0;i<count;i++) if(ids[i].equals(studentId)) return fieldOf(bundles[i], field);
  return "";
 }

 /** Owner view: all fields. */
 public synchronized java.util.LinkedHashMap<String,String> getAll(String studentId) {
  java.util.LinkedHashMap<String,String> out = new java.util.LinkedHashMap<>();
  for(String f : FIELDS) out.put(f, get(studentId, f));
  return out;
 }

 /** Public view (other students): only the safe subset. */
 public synchronized java.util.LinkedHashMap<String,String> getPublic(String studentId) {
  java.util.LinkedHashMap<String,String> out = new java.util.LinkedHashMap<>();
  for(String f : PUBLIC_FIELDS) out.put(f, get(studentId, f));
  return out;
 }

 /** Upsert multiple fields; validates lengths and the key whitelist. Returns the owner view. */
 public synchronized java.util.LinkedHashMap<String,String> save(String studentId, java.util.Map<String,String> fields) {
  if(studentId==null || studentId.isBlank()) throw new IllegalArgumentException("studentId is required");
  for(String key : fields.keySet()) {
   boolean ok = false;
   for(String f : FIELDS) if(f.equals(key)) { ok = true; break; }
   if(!ok) throw new IllegalArgumentException("Unknown setting: "+key);
   String v = fields.get(key);
   if(v!=null && v.length()>120) throw new IllegalArgumentException(key+" is too long");
  }
  // hasCar is boolean-ish; carShare is boolean-ish; theme is light|dark
  String hasCar = fields.get("hasCar");
  if(hasCar!=null && !hasCar.isEmpty() && !hasCar.equals("yes") && !hasCar.equals("no"))
   throw new IllegalArgumentException("hasCar must be yes or no");
  String carShare = fields.get("carShare");
  if(carShare!=null && !carShare.isEmpty() && !carShare.equals("yes") && !carShare.equals("no"))
   throw new IllegalArgumentException("carShare must be yes or no");
  String personalise = fields.get("personalise"); // AI plan B: "no" turns off history-based suggestions (empty = on)
  if(personalise!=null && !personalise.isEmpty() && !personalise.equals("yes") && !personalise.equals("no"))
   throw new IllegalArgumentException("personalise must be yes or no");
  String theme = fields.get("theme");
  if(theme!=null && !theme.isEmpty() && !theme.equals("light") && !theme.equals("dark"))
   throw new IllegalArgumentException("theme must be light or dark");

  int idx = -1;
  for(int i=0;i<count;i++) if(ids[i].equals(studentId)) { idx = i; break; }
  StringBuilder bundle = new StringBuilder(idx>=0 ? bundles[idx] : "");
  for(java.util.Map.Entry<String,String> e : fields.entrySet()) {
   if(e.getValue()==null) continue;
   bundle = new StringBuilder(setField(bundle.toString(), e.getKey(), e.getValue()));
  }
  if(idx<0) {
   if(count>=MAX) throw new IllegalStateException("Profile storage full");
   ids[count]=studentId; bundles[count]=bundle.toString(); count++;
  } else bundles[idx]=bundle.toString();
  persist();
  return getAll(studentId);
 }

 /** Car plate visible to a group the owner joined AND enabled sharing. Otherwise "". */
 public synchronized String carPlateForGroup(String studentId) {
  if(!"yes".equals(get(studentId,"carShare"))) return "";
  return get(studentId,"carPlate");
 }

 /** Remove all private profile fields for a deleted account. */
 /** AI plan B: may the assistant use this student's ride history and saved places? On unless they said "no". */
 public synchronized boolean personalises(String studentId) { return !"no".equals(get(studentId, "personalise")); }

 public synchronized void deleteForUser(String studentId) {
  for(int i=0;i<count;i++) {
   if(!ids[i].equals(studentId)) continue;
   for(int j=i;j<count-1;j++) { ids[j]=ids[j+1]; bundles[j]=bundles[j+1]; }
   ids[--count]=null;
   bundles[count]=null;
   persist();
   return;
  }
 }

 private void persist() {
  String[] lines = new String[count];
  for(int i=0;i<count;i++) lines[i]=FileStore.joinFields(ids[i], bundles[i]);
  FileStore.writeLines(file, lines);
 }

 // --- bundle format: key=value;key=value with '|' banned from values ---
 private static String fieldOf(String bundle, String field) {
  for(String pair : bundle.split(";")) {
   int eq = pair.indexOf('=');
   if(eq>0 && pair.substring(0,eq).equals(field)) return pair.substring(eq+1);
  }
  return "";
 }
 private static String setField(String bundle, String field, String value) {
  String v = value.replace("|","").replace(";","").trim();
  StringBuilder out = new StringBuilder();
  boolean found = false;
  for(String pair : bundle.split(";")) {
   int eq = pair.indexOf('=');
   if(eq<=0) continue;
   String k = pair.substring(0,eq);
   if(k.equals(field)) { out.append(field).append('=').append(v).append(';'); found=true; }
   else out.append(pair).append(';');
  }
  if(!found) out.append(field).append('=').append(v).append(';');
  return out.toString();
 }
}
