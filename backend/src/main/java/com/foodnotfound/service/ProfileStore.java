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
  "contact","ic","email","avatar","theme","personalise","searchable"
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

 /**
  * A student's settings: one field per name in FIELDS, same order (the settings form). As JSON it is the same
  * object the page always used: {"faculty":"...","course":"...",...}. A field that was not sent is null.
  */
 public record Settings(String faculty, String course, String hasCar, String carPlate, String carModel, String carShare,
                        String residence, String contact, String ic, String email, String avatar, String theme, String personalise,
                        String searchable) {
  /** The values in FIELDS order. */
  public String[] values() {
   return new String[]{faculty, course, hasCar, carPlate, carModel, carShare, residence, contact, ic, email, avatar, theme, personalise, searchable};
  }
 }

 /** Owner view: all fields. */
 public synchronized Settings getAll(String studentId) {
  String[] v = new String[FIELDS.length];
  for(int i=0;i<FIELDS.length;i++) v[i] = get(studentId, FIELDS[i]);
  return new Settings(v[0],v[1],v[2],v[3],v[4],v[5],v[6],v[7],v[8],v[9],v[10],v[11],v[12],v[13]);
 }

 /** Public view (other students): only the safe subset, values in PUBLIC_FIELDS order. */
 public synchronized String[] getPublic(String studentId) {
  String[] out = new String[PUBLIC_FIELDS.length];
  for(int i=0;i<PUBLIC_FIELDS.length;i++) out[i] = get(studentId, PUBLIC_FIELDS[i]);
  return out;
 }

 /** Saves the fields of a settings form that were sent (null = leave as it is). Returns the owner view. */
 public synchronized Settings save(String studentId, Settings changes) {
  return save(studentId, FIELDS, changes == null ? new String[FIELDS.length] : changes.values());
 }

 /** Saves name/value pairs, e.g. save(id, "residence", "KK8", "theme", "dark"). Returns the owner view. */
 public synchronized Settings save(String studentId, String... pairs) {
  if(pairs.length % 2 != 0) throw new IllegalArgumentException("Settings come in name/value pairs");
  String[] names = new String[pairs.length/2], values = new String[pairs.length/2];
  for(int i=0;i<names.length;i++) { names[i] = pairs[2*i]; values[i] = pairs[2*i+1]; }
  return save(studentId, names, values);
 }

 /** The value sent for one setting name, or null when it was not sent. */
 private static String valueOf(String[] names, String[] values, String name) {
  for(int i=0;i<names.length;i++) if(name.equals(names[i])) return values[i];
  return null;
 }

 /**
  * Upsert multiple fields; validates lengths and the key whitelist. Precondition: names and values have the
  * same length; a null value is skipped. Postcondition: saved to profiles.txt; returns the owner view.
  */
 public synchronized Settings save(String studentId, String[] names, String[] values) {
  if(studentId==null || studentId.isBlank()) throw new IllegalArgumentException("studentId is required");
  for(int k=0;k<names.length;k++) {
   boolean ok = false;
   for(String f : FIELDS) if(f.equals(names[k])) { ok = true; break; }
   if(!ok) throw new IllegalArgumentException("Unknown setting: "+names[k]);
   String v = values[k];
   if(v!=null && v.length()>120) throw new IllegalArgumentException(names[k]+" is too long");
  }
  // hasCar is boolean-ish; carShare is boolean-ish; theme is light|dark
  String hasCar = valueOf(names, values, "hasCar");
  if(hasCar!=null && !hasCar.isEmpty() && !hasCar.equals("yes") && !hasCar.equals("no"))
   throw new IllegalArgumentException("hasCar must be yes or no");
  String carShare = valueOf(names, values, "carShare");
  if(carShare!=null && !carShare.isEmpty() && !carShare.equals("yes") && !carShare.equals("no"))
   throw new IllegalArgumentException("carShare must be yes or no");
  String personalise = valueOf(names, values, "personalise"); // AI plan B: "no" turns off history-based suggestions (empty = on)
  if(personalise!=null && !personalise.isEmpty() && !personalise.equals("yes") && !personalise.equals("no"))
   throw new IllegalArgumentException("personalise must be yes or no");
  String searchable = valueOf(names, values, "searchable"); // Social search: "no" hides you from it (empty = found)
  if(searchable!=null && !searchable.isEmpty() && !searchable.equals("yes") && !searchable.equals("no"))
   throw new IllegalArgumentException("searchable must be yes or no");
  String theme = valueOf(names, values, "theme");
  if(theme!=null && !theme.isEmpty() && !theme.equals("light") && !theme.equals("dark"))
   throw new IllegalArgumentException("theme must be light or dark");

  int idx = -1;
  for(int i=0;i<count;i++) if(ids[i].equals(studentId)) { idx = i; break; }
  String bundle = idx>=0 ? bundles[idx] : "";
  for(int k=0;k<names.length;k++) if(values[k]!=null) bundle = setField(bundle, names[k], values[k]);
  if(idx<0) {
   if(count>=MAX) throw new IllegalStateException("Profile storage full");
   ids[count]=studentId; bundles[count]=bundle; count++;
  } else bundles[idx]=bundle;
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

 /** Social search: can other students find this student by name or ID? Yes unless they turned it off. */
 public synchronized boolean searchable(String studentId) { return !"no".equals(get(studentId, "searchable")); }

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
