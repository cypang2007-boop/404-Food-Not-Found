package com.foodnotfound.service.assistant;

/**
 * #96 conversation slots without Collections: a fixed list of known keys and one value per key.
 * Keys: destination, date (yyyy-MM-dd), time (HH:mm), groupSize, pickup, returnBy, flexBefore,
 * flexAfter, cuisine, dietary, spicy, maxBudget, returnTo.
 */
public class Slots {
 public static final String[] KEYS = {"destination","date","time","groupSize","pickup","returnBy",
  "flexBefore","flexAfter","cuisine","dietary","spicy","maxBudget","returnTo"};
 private final String[] values = new String[KEYS.length];

 public String get(String key) { int i = index(key); return i<0 ? null : values[i]; }
 public boolean has(String key) { return get(key)!=null; }

 /** Sets (or with null clears) a slot. Returns the previous value. Unknown keys are a programming error. */
 public String put(String key, String value) {
  int i = index(key);
  if(i<0) throw new IllegalArgumentException("Unknown slot "+key);
  String old = values[i];
  values[i] = value==null || value.isBlank() ? null : value;
  return old;
 }

 public void clear(String key) { put(key, null); }

 public void clearAll() { for(int i=0;i<values.length;i++) values[i]=null; }

 public Integer getInt(String key) {
  String v = get(key);
  if(v==null) return null;
  try { return Integer.parseInt(v); } catch(NumberFormatException e) { return null; }
 }

 /** The filled slots as [key,value] pairs, in KEYS order (TurnResult.slots, #96). */
 public String[][] toArray() {
  int n = 0;
  for(String v:values) if(v!=null) n++;
  String[][] out = new String[n][];
  int j = 0;
  for(int i=0;i<KEYS.length;i++) if(values[i]!=null) out[j++] = new String[]{KEYS[i], values[i]};
  return out;
 }

 private static int index(String key) {
  for(int i=0;i<KEYS.length;i++) if(KEYS[i].equals(key)) return i;
  return -1;
 }
}
