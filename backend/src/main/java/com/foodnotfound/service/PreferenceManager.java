package com.foodnotfound.service;
import com.foodnotfound.util.FileStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import jakarta.annotation.PostConstruct;
import java.nio.file.Path;

/**
 * Module 5: Personal Preference Memory (P2) — framework doc §3.5.
 * Rule-based, no model training. Saves ONLY entries the user explicitly
 * approves; users can view, change and remove them; stored in
 * preferences.txt. These are starting defaults for searches, never
 * silent overrides of what the user typed.
 */
@Service
public class PreferenceManager {
 // plain array + counter per assignment rules
 private final String[][] entries = new String[500][]; // {userId, key, value}
 private int entryCount = 0;
 private final Path file;

 public PreferenceManager(@Value("${carpool.data.dir:../data}") String dataDir) {
  this.file = Path.of(dataDir, "preferences.txt");
 }

 @PostConstruct
 public void load() {
  String[] lines = FileStore.readLines(file);
  for(String line:lines) {
   String[] f = line.split("\\|", -1);
   if(f.length==3 && !f[0].isBlank() && !f[1].isBlank()) {
    if(entryCount<entries.length) entries[entryCount++]=new String[]{f[0].trim(), f[1].trim(), f[2].trim()};
   }
  }
 }

 /** Returns {key, value} pairs for the user; may be empty. */
 public String[][] getPreferences(String userId) {
  String[][] temp = new String[entryCount][]; int n=0;
  for(int i=0;i<entryCount;i++)
   if(entries[i]!=null && entries[i][0].equals(userId)) temp[n++]=new String[]{entries[i][1], entries[i][2]};
  String[][] out = new String[n][];
  for(int i=0;i<n;i++) out[i]=temp[i];
  return out;
 }

 public String get(String userId, String key) {
  for(int i=0;i<entryCount;i++)
   if(entries[i]!=null && entries[i][0].equals(userId) && entries[i][1].equals(key)) return entries[i][2];
  return null;
 }

 /** Upsert one user-approved preference. Key whitelist enforced. */
 public void save(String userId, String key, String value) {
  if(userId==null || userId.isBlank()) throw new IllegalArgumentException("userId is required");
  validateKey(key);
  if(value==null || value.isBlank()) throw new IllegalArgumentException("value is required");
  if(value.length()>100) throw new IllegalArgumentException("value too long");
  // validate value shapes per key
  if("maxBudget".equals(key) || "minRating".equals(key)) {
   try {
    double d = Double.parseDouble(value.trim());
    if("maxBudget".equals(key) && (d<0 || d>500)) throw new IllegalArgumentException("budget must be 0–500");
    if("minRating".equals(key) && (d<0 || d>5)) throw new IllegalArgumentException("rating must be 0–5");
   } catch(NumberFormatException e) { throw new IllegalArgumentException(key+" must be a number"); }
  }
  for(int i=0;i<entryCount;i++) {
   if(entries[i]!=null && entries[i][0].equals(userId) && entries[i][1].equals(key)) {
    entries[i][2]=value.trim(); persist(); return;
   }
  }
  if(entryCount>=entries.length) throw new IllegalStateException("Preference storage full");
  entries[entryCount++]=new String[]{userId, key.trim(), value.trim()};
  persist();
 }

 public void remove(String userId, String key) {
  validateKey(key);
  for(int i=0;i<entryCount;i++) {
   if(entries[i]!=null && entries[i][0].equals(userId) && entries[i][1].equals(key)) {
    for(int j=i;j<entryCount-1;j++) entries[j]=entries[j+1];
    entries[entryCount-1]=null; entryCount--;
    persist(); return;
   }
  }
  throw new IllegalArgumentException("No saved preference for "+key);
 }

 private void validateKey(String key) {
  String[] allowed = {"cuisine","maxBudget","minRating","favouriteRestaurantId"};
  for(String k:allowed) if(k.equals(key)) return;
  throw new IllegalArgumentException("Preference key must be one of: "+String.join(", ", allowed));
 }

 private void persist() {
  String[] lines = new String[entryCount];
  for(int i=0;i<entryCount;i++) lines[i]=String.join("|", entries[i][0], entries[i][1], entries[i][2]);
  FileStore.writeLines(file, lines);
 }
}
