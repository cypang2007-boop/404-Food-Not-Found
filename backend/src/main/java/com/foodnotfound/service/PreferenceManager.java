package com.foodnotfound.service;
import com.foodnotfound.util.CuisineDirectory;
import com.foodnotfound.util.FileStore;
import com.foodnotfound.util.JsonText;
import com.foodnotfound.util.TasteTagger;
import com.foodnotfound.util.TasteTagger.Tag;
import com.foodnotfound.util.TimeUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import jakarta.annotation.PostConstruct;
import java.nio.file.Path;
import java.util.Locale;

/**
 * Module 5: Personal Preference Memory — "taste notes" (framework doc §3.5).
 * A note is the student's OWN sentence (any language, 1–200 characters), stored verbatim, plus the tags
 * Java derived from it (util.TasteTagger). Notes are never rejected for their content: a sentence the
 * rules can't read is kept "as-is" and still given to the assistant as context. Only notes the student
 * saved themself exist (the assistant offers a button, it never saves). The newest note wins when two
 * notes disagree, and the save response says so. AI may suggest tags ONLY for a note the rules found
 * nothing in; every AI tag must pass TasteTagger's whitelist, and saving never waits on it for long.
 *
 * preferences.txt, one escaped line per note: userId|noteId|text|tags(JSON via util.JsonText)|createdAt.
 * Old 3-field lines (userId|cuisine|Thai …) are migrated to notes on load and the file is rewritten.
 * #96 plain arrays + counters only.
 */
@Service
public class PreferenceManager {
 private static final Logger log = LoggerFactory.getLogger(PreferenceManager.class);
 public static final int MAX_NOTES = 30, MAX_TEXT = 200;

 /** One saved note (immutable: an edit or an AI tag update stores a new Note). */
 public static final class Note {
  public final String id, userId, text, createdAt;
  private final Tag[] tags;
  Note(String id, String userId, String text, Tag[] tags, String createdAt) {
   this.id = id; this.userId = userId; this.text = text; this.tags = copy(tags); this.createdAt = createdAt;
  }
  public Tag[] tags() { return copy(tags); }
  public boolean hasTags() { return tags.length>0; }
  Note withTags(Tag[] t) { return new Note(id, userId, text, t, createdAt); }
 }

 /** One entry of the summary: the winning tag for a topic and the note it came from (for "matches your note “…”"). */
 public static final class Item {
  public final Tag tag; public final String noteId, noteText;
  Item(Tag tag, Note n) { this.tag = tag; this.noteId = n.id; this.noteText = n.text; }
  public String value() { return tag.value; }
  public String label() { return tag.label; }
 }

 /** What the notes add up to, newest note first and newest wins per topic. */
 public static final class Summary {
  public final Item[] likes, avoids, diet, vibes, favourites;
  public final Item budget, rating;
  public final Note[] otherNotes, notes;
  Summary(Item[] likes, Item[] avoids, Item[] diet, Item[] vibes, Item[] favourites, Item budget, Item rating, Note[] otherNotes, Note[] notes) {
   this.likes = likes; this.avoids = avoids; this.diet = diet; this.vibes = vibes; this.favourites = favourites;
   this.budget = budget; this.rating = rating; this.otherNotes = otherNotes; this.notes = notes;
  }
  public boolean isEmpty() { return notes.length==0; }
  public Integer maxBudget() { return budget==null ? null : Integer.valueOf(budget.value().substring(4)); }
  public Double minRating() { return rating==null ? null : Double.valueOf(rating.value().substring(4)); }
 }

 /** The result of a save/edit: the note, what it overrides, and a friendly message. */
 public static final class Saved {
  public final Note note; public final String[] conflicts; public final boolean duplicate; public final String message;
  Saved(Note note, String[] conflicts, boolean duplicate, String message) {
   this.note = note; this.conflicts = conflicts; this.duplicate = duplicate; this.message = message;
  }
 }

 /** Live preview while typing: tags + conflicts, nothing saved. */
 public static final class Preview {
  public final Tag[] tags; public final String[] conflicts; public final String message;
  Preview(Tag[] tags, String[] conflicts, String message) { this.tags = tags; this.conflicts = conflicts; this.message = message; }
 }

 private Note[] notes = new Note[200];
 private int count = 0;
 private int nextId = 1;
 private final Path file;
 private final AiHelper ai;
 private final long aiWaitMillis;

 /** Tests / console: no AI enrichment. */
 public PreferenceManager(String dataDir) { this(dataDir, null, 0); }

 @Autowired
 public PreferenceManager(@Value("${carpool.data.dir:../data}") String dataDir, AiHelper ai,
                          @Value("${preferences.ai.wait.millis:8000}") long aiWaitMillis) {
  this.file = Path.of(dataDir, "preferences.txt");
  this.ai = ai;
  this.aiWaitMillis = aiWaitMillis;
 }

 // ================= load / migrate / persist =================
 @PostConstruct
 public synchronized void load() {
  count = 0; nextId = 1;
  boolean migrated = false;
  String[] lines = FileStore.readLines(file);
  for(String line:lines) { // ids first, so migrated notes never reuse an existing id
   String[] f = FileStore.splitFields(line);
   if(f.length>=5) bumpId(f[1].trim());
  }
  for(String line:lines) {
   String[] f = FileStore.splitFields(line);
   if(f.length>=5 && !f[0].isBlank() && !f[1].isBlank()) {
    Note n = new Note(f[1].trim(), f[0].trim(), f[2], readTags(f[3]), f[4].isBlank() ? TimeUtil.stamp() : f[4].trim());
    if(n.text==null || n.text.isBlank()) continue;
    append(n);
   } else if(f.length==3 && !f[0].isBlank()) {
    Note n = migrate(f[0].trim(), f[1].trim(), f[2].trim());
    if(n!=null) { append(n); migrated = true; }
    else log.info("preferences.txt: skipped an old line with unknown key '{}'", f[1]);
   }
  }
  if(migrated) { persist(); log.info("preferences.txt migrated to taste notes ({} notes)", count); }
 }

 /** #migration: userId|cuisine|Thai → "Thai food", maxBudget|15 → "Usually under RM15", minRating|4 → "At least 4 stars", favourite → fav tag. */
 private Note migrate(String userId, String key, String value) {
  if(value.isEmpty()) return null;
  String text; Tag[] tags;
  switch(key) {
   case "cuisine": text = value+" food"; tags = TasteTagger.tag(text); break;
   case "maxBudget": text = "Usually under RM"+value; tags = TasteTagger.tag(text); break;
   case "minRating": text = "At least "+value+" stars"; tags = TasteTagger.tag(text); break;
   case "favouriteRestaurantId": {
    if(!TasteTagger.isRestaurantId(value)) return null;
    text = "Favourite restaurant: "+value;
    tags = new Tag[]{favTag(value, value)};
    break;
   }
   default: return null;
  }
  return new Note(newId(), userId, text, tags, TimeUtil.stamp());
 }

 private void persist() {
  String[] lines = new String[count];
  for(int i=0;i<count;i++) {
   Note n = notes[i];
   lines[i] = FileStore.joinFields(n.userId, n.id, n.text, tagsJson(n.tags), n.createdAt);
  }
  FileStore.writeLines(file, lines);
 }

 static String tagsJson(Tag[] tags) {
  JsonText.Arr a = new JsonText.Arr();
  for(Tag t:tags) a.add(new JsonText.Obj().put("kind", t.kind).put("value", t.value).put("label", t.label).put("source", t.source));
  return a.toString();
 }

 /** Stored tags are re-checked against the whitelist; anything unreadable is dropped (the note itself stays). */
 static Tag[] readTags(String json) {
  JsonText.Value v = JsonText.parseOrNull(json);
  if(v==null || !v.isArray()) return new Tag[0];
  Tag[] tmp = new Tag[v.size()]; int n = 0;
  for(int i=0;i<v.size();i++) {
   JsonText.Value o = v.at(i);
   Tag t = TasteTagger.fromKey(o.get("kind").text("")+":"+o.get("value").text(""), o.get("label").text(null), o.get("source").text("rule"), true);
   if(t!=null) tmp[n++] = t;
  }
  return trimTags(tmp, n);
 }

 // ================= reading =================
 /** The student's notes, newest first. */
 public synchronized Note[] notes(String userId) {
  int n = 0;
  for(int i=0;i<count;i++) if(notes[i].userId.equals(userId)) n++;
  Note[] out = new Note[n]; int j = 0;
  for(int i=count-1;i>=0;i--) if(notes[i].userId.equals(userId)) out[j++] = notes[i];
  return out;
 }

 public synchronized int noteCount(String userId) { return notes(userId).length; }

 /** Delete every saved taste note owned by an account. */
 public synchronized void deleteForUser(String userId) {
  boolean changed = false;
  for(int i=0;i<count;) {
   if(notes[i].userId.equals(userId)) {
    removeAt(i);
    changed = true;
   } else i++;
  }
  if(changed) persist();
 }

 /** Likes, avoids, diet, budget, rating, vibes, favourites and untagged notes — newest note wins per topic. */
 public synchronized Summary summary(String userId) {
  Note[] mine = notes(userId); // newest first: the first time a topic is seen, that note wins
  String[] topics = new String[MAX_NOTES*TasteTagger.MAX_TAGS+4]; int tc = 0;
  Item[] likes = new Item[topics.length], avoids = new Item[topics.length], diet = new Item[topics.length],
         vibes = new Item[topics.length], favs = new Item[topics.length];
  int lc = 0, ac = 0, dc = 0, vc = 0, fc = 0;
  Item budget = null, rating = null;
  Note[] other = new Note[mine.length]; int oc = 0;
  for(Note n:mine) {
   if(n.tags.length==0) { other[oc++] = n; continue; }
   for(Tag t:n.tags) {
    String topic = t.topic();
    boolean seen = false;
    for(int i=0;i<tc;i++) if(topics[i].equals(topic)) { seen = true; break; }
    if(seen || tc>=topics.length) continue;
    topics[tc++] = topic;
    Item it = new Item(t, n);
    switch(t.kind) {
     case "like": likes[lc++] = it; break;
     case "avoid": avoids[ac++] = it; break;
     case "diet": diet[dc++] = it; break;
     case "vibe": vibes[vc++] = it; break;
     case "fav": favs[fc++] = it; break;
     case "budget": budget = it; break;
     case "rating": rating = it; break;
     default: break;
    }
   }
  }
  Note[] others = new Note[oc];
  for(int i=0;i<oc;i++) others[i] = other[i];
  return new Summary(trimItems(likes, lc), trimItems(avoids, ac), trimItems(diet, dc), trimItems(vibes, vc), trimItems(favs, fc),
   budget, rating, others, mine);
 }

 // ================= preview / save / edit / remove =================
 /** Tags + conflicts for a sentence, without saving (live preview while typing). */
 public synchronized Preview preview(String userId, String text) {
  String t = cleanText(text);
  Tag[] tags = TasteTagger.tag(t);
  String[] conflicts = conflicts(userId, tags, null);
  String msg = tags.length>0 ? "We understood: "+labels(tags)+"."
   : "We'll keep this as a note for the assistant"+(aiEnabled() ? " (an AI may suggest tags after you save — you'll see them marked AI)." : ".");
  return new Preview(tags, conflicts, msg);
 }

 /** Saves the student's own sentence as a note. 409 TOO_MANY_NOTES over 30; an identical note is not saved twice. */
 public Saved add(String userId, String text) {
  Saved s = addLocked(userId, cleanText(text), null);
  return s.duplicate || s.note.hasTags() ? s : enrich(s);
 }

 /** "★ Save as favourite": a note "Favourite restaurant: <name>" with the fav:restaurant:<id> tag. */
 public Saved addFavourite(String userId, String restaurantId, String name) {
  String id = restaurantId == null ? null : restaurantId.trim();
  if(id == null || !TasteTagger.isRestaurantId(id))
   throw new IllegalArgumentException("Restaurant ID must be at most 40 letters, digits, - _ : or .");
  String shown = name==null || name.isBlank() ? id : name.trim();
  if(shown.length()>120) shown = shown.substring(0, 120);
  return addLocked(userId, cleanText("Favourite restaurant: "+shown), favTag(id, shown));
 }

 private synchronized Saved addLocked(String userId, String text, Tag fav) {
  requireUser(userId);
  Note[] mine = notes(userId);
  for(Note n:mine) if(sameText(n.text, text) && (fav==null || hasKey(n.tags, fav.key())))
   return new Saved(n, new String[0], true, "You already have this note — nothing new was saved.");
  if(mine.length>=MAX_NOTES) throw new ConflictException("TOO_MANY_NOTES",
   "You already have "+MAX_NOTES+" taste notes — that's the most we keep. Edit or remove an older one first.");
  Tag[] tags = fav!=null ? new Tag[]{fav} : TasteTagger.tag(text);
  String[] conflicts = conflicts(userId, tags, null);
  Note n = new Note(newId(), userId, text, tags, TimeUtil.stamp());
  append(n);
  persist();
  return new Saved(n, conflicts, false, savedMessage(n.tags, conflicts));
 }

 /** Edits the text of one of the student's notes and re-tags it (a favourite tag is kept). */
 public Saved edit(String userId, String noteId, String text) {
  String t = cleanText(text);
  Saved s;
  synchronized(this) {
   requireUser(userId);
   int i = indexOf(userId, noteId);
   Note old = notes[i];
   Tag[] tags = TasteTagger.tag(t);
   Tag[] favs = new Tag[old.tags.length]; int fc = 0;
   for(Tag x:old.tags) if(x.kind.equals("fav")) favs[fc++] = x;
   if(fc>0) { Tag[] merged = new Tag[tags.length+fc]; for(int k=0;k<fc;k++) merged[k] = favs[k]; for(int k=0;k<tags.length;k++) merged[fc+k] = tags[k]; tags = merged; }
   String[] conflicts = conflicts(userId, tags, noteId);
   Note n = new Note(old.id, userId, t, trimTags(tags, Math.min(tags.length, TasteTagger.MAX_TAGS)), old.createdAt);
   // an edited note counts as the newest thing the student said: move it to the end
   for(int k=i;k<count-1;k++) notes[k] = notes[k+1];
   notes[count-1] = n;
   persist();
   s = new Saved(n, conflicts, false, savedMessage(n.tags, conflicts).replaceFirst("^Saved", "Updated"));
  }
  return s.note.hasTags() ? s : enrich(s);
 }

 /** Removes one note; 404 NO_NOTE when it isn't one of the student's. */
 public synchronized Note remove(String userId, String noteId) {
  int i = indexOf(userId, noteId);
  Note n = notes[i];
  removeAt(i);
  persist();
  return n;
 }

 /**
  * Old clients: DELETE ?key=cuisine|maxBudget|minRating|favouriteRestaurantId removes every note that
  * produced that kind of tag. 404 NO_PREFERENCE when none did.
  */
 public synchronized Note[] removeByKey(String userId, String key) {
  String prefix = legacyPrefix(key);
  Note[] mine = notes(userId);
  Note[] hit = new Note[mine.length]; int h = 0;
  for(Note n:mine) for(Tag t:n.tags) if(t.key().startsWith(prefix)) { hit[h++] = n; break; }
  if(h==0) throw new NotFoundException("NO_PREFERENCE", "No saved note for "+key);
  for(int k=0;k<h;k++) removeAt(indexOf(userId, hit[k].id));
  persist();
  return trimNotes(hit, h);
 }

 /** "forget spicy": removes the notes about that topic (by tag, else by the words). Returns what was removed. */
 public synchronized Note[] forget(String userId, String what) {
  if(what==null || what.isBlank()) return new Note[0];
  Tag[] q = TasteTagger.tag(what);
  String words = what.trim().toLowerCase(Locale.ROOT);
  Note[] mine = notes(userId);
  Note[] hit = new Note[mine.length]; int h = 0;
  for(Note n:mine) {
   boolean match = false;
   for(Tag a:q) for(Tag b:n.tags) if(a.topic().equals(b.topic())) match = true;
   if(!match && q.length==0 && words.length()>=2) match = n.text.toLowerCase(Locale.ROOT).contains(words);
   if(match) hit[h++] = n;
  }
  for(int k=0;k<h;k++) removeAt(indexOf(userId, hit[k].id));
  if(h>0) persist();
  return trimNotes(hit, h);
 }

 /** True when the student already has a note with this exact text. */
 public synchronized boolean hasNote(String userId, String text) {
  for(Note n:notes(userId)) if(sameText(n.text, text)) return true;
  return false;
 }

 // ================= old key/value API (older clients, interpret-search fallback) =================
 /** cuisine | maxBudget | minRating | favouriteRestaurantId answered from the summary (newest note wins); null when unknown. */
 public synchronized String get(String userId, String key) {
  Summary s = summary(userId);
  switch(key==null ? "" : key) {
   case "cuisine":
    for(Item it:s.likes) if(it.value().startsWith("cuisine:")) return it.value().substring(8);
    return null;
   case "maxBudget": return s.budget==null ? null : s.budget.value().substring(4);
   case "minRating": return s.rating==null ? null : s.rating.value().substring(4);
   case "favouriteRestaurantId": return s.favourites.length==0 ? null : s.favourites[0].value().substring(11);
   default: return null;
  }
 }

 /** The old [[key,value],…] view, derived from the notes. */
 public synchronized String[][] getPreferences(String userId) {
  String[] keys = {"cuisine", "maxBudget", "minRating", "favouriteRestaurantId"};
  String[][] tmp = new String[keys.length][]; int n = 0;
  for(String k:keys) { String v = get(userId, k); if(v!=null) tmp[n++] = new String[]{k, v}; }
  String[][] out = new String[n][];
  for(int i=0;i<n;i++) out[i] = tmp[i];
  return out;
 }

 /** Old {key, value} body → a note in plain words ("Usually under RM15"). Numbers are still range-checked. */
 public Saved save(String userId, String key, String value) {
  if(value==null || value.isBlank()) throw new IllegalArgumentException("value is required");
  String v = value.trim();
  switch(key==null ? "" : key.trim()) {
   case "cuisine": {
    String c = CuisineDirectory.canonicalCuisine(v);
    return add(userId, (c!=null ? c : v)+(v.toLowerCase(Locale.ROOT).endsWith("food") ? "" : " food"));
   }
   case "maxBudget": {
    double d = number("maxBudget", v);
    if(d<1 || d>500) throw new IllegalArgumentException("Budget must be between RM1 and RM500");
    return add(userId, "Usually under RM"+trim(d));
   }
   case "minRating": {
    double d = number("minRating", v);
    if(d<0 || d>5) throw new IllegalArgumentException("Rating must be between 0 and 5");
    return add(userId, "At least "+trim(d)+" stars");
   }
   case "favouriteRestaurantId": return addFavourite(userId, v, null);
   default: throw new IllegalArgumentException("Send {\"text\":\"…\"} — your tastes in your own words (old keys: cuisine, maxBudget, minRating, favouriteRestaurantId)");
  }
 }

 // ================= AI enrichment (only notes the rules found nothing in) =================
 private boolean aiEnabled() { return ai!=null && ai.isEnabled() && aiWaitMillis>0; }

 /** Asks the AI for tags in a background thread; waits at most aiWaitMillis, then the tags arrive later. Never throws. */
 private Saved enrich(Saved s) {
  if(!aiEnabled()) return s;
  final String userId = s.note.userId, noteId = s.note.id, text = s.note.text;
  Thread t = new Thread(() -> {
   try {
    Tag[] tags = aiTags(text);
    if(tags.length>0) applyAiTags(userId, noteId, text, tags);
   } catch(RuntimeException e) { log.info("AI tags for a taste note skipped: {}", e.getClass().getSimpleName()); }
  }, "taste-note-ai");
  t.setDaemon(true);
  t.start();
  try { t.join(aiWaitMillis); } catch(InterruptedException e) { Thread.currentThread().interrupt(); }
  synchronized(this) {
   for(int i=0;i<count;i++) if(notes[i].id.equals(noteId) && notes[i].hasTags())
    return new Saved(notes[i], s.conflicts, false, s.message+" An AI suggested: "+labels(notes[i].tags)+" (marked AI — edit the note if that's wrong).");
  }
  return s;
 }

 private static final String AI_PROMPT = "You tag a university student's food taste note for a restaurant app.\n"
  + "Answer with ONLY a JSON object {\"tags\":[string]} using ONLY tags from this list (anything else is thrown away):\n";

 /** The AI's tags, each checked against TasteTagger's whitelist (labels are Java's own). Empty on any problem. */
 Tag[] aiTags(String text) {
  String raw;
  try {
   raw = ai.ask(AI_PROMPT+TasteTagger.allowedForAi()+"\nRules: at most 5 tags; only what the note clearly says; if nothing fits answer {\"tags\":[]}.",
    "Taste note: "+text);
  } catch(AIServiceException e) { return new Tag[0]; }
  JsonText.Value v = JsonText.parseObjectLenient(AiHelper.stripCodeFence(raw));
  if(v==null || !v.get("tags").isArray()) return new Tag[0];
  JsonText.Value arr = v.get("tags");
  Tag[] tmp = new Tag[Math.min(arr.size(), 5)]; int n = 0;
  for(int i=0;i<arr.size() && n<tmp.length;i++) {
   Tag t = TasteTagger.fromKey(arr.at(i).text(null), null, "ai", false);
   if(t==null) continue;
   boolean dup = false;
   for(int k=0;k<n;k++) if(tmp[k].topic().equals(t.topic())) dup = true;
   if(!dup) tmp[n++] = t;
  }
  return trimTags(tmp, n);
 }

 private synchronized void applyAiTags(String userId, String noteId, String text, Tag[] tags) {
  for(int i=0;i<count;i++) {
   Note n = notes[i];
   if(n.id.equals(noteId) && n.userId.equals(userId) && n.text.equals(text) && !n.hasTags()) {
    notes[i] = n.withTags(tags);
    persist();
    return;
   }
  }
 }

 // ================= helpers =================
 /** 1–200 characters, any language; only empty, too long or hidden control/bidi characters are refused. */
 static String cleanText(String raw) {
  if(raw==null) throw new IllegalArgumentException("Write a few words about your tastes first, e.g. “I love spicy food”.");
  String t = raw.replace("\r\n", "\n").replace('\r', '\n').trim();
  if(t.isEmpty()) throw new IllegalArgumentException("Write a few words about your tastes first, e.g. “I love spicy food”.");
  int len = t.codePointCount(0, t.length());
  if(len>MAX_TEXT) throw new IllegalArgumentException("That note is a bit long ("+len+" characters) — keep it under "+MAX_TEXT+".");
  for(int i=0;i<t.length();i++) {
   char c = t.charAt(i);
   boolean control = Character.isISOControl(c) && c!='\n' && c!='\t';
   boolean bidi = (c>=0x202A && c<=0x202E) || (c>=0x2066 && c<=0x2069) || c==0x200E || c==0x200F; // invisible text-direction tricks
   if(control || bidi) throw new IllegalArgumentException("That note contains hidden control characters — please retype it.");
  }
  return t;
 }

 /**
  * "This replaces your older note “…” for spice." — compared with the note that currently wins each topic
  * (the newest one about it), so an already-overridden old note isn't reported again.
  */
 private String[] conflicts(String userId, Tag[] tags, String exceptNoteId) {
  Note[] mine = notes(userId); // newest first
  String[] out = new String[tags.length+1]; int n = 0;
  for(Tag t:tags) {
   Note winner = null; Tag winning = null;
   for(Note old:mine) {
    if(old.id.equals(exceptNoteId)) continue;
    for(Tag o:old.tags) if(o.topic().equals(t.topic())) { winner = old; winning = o; break; }
    if(winner!=null) break;
   }
   if(winner==null || !TasteTagger.conflicts(t, winning)) continue;
   String line = "This replaces your older note “"+winner.text+"” for "+TasteTagger.topicName(t.topic())+".";
   boolean dup = false;
   for(int k=0;k<n;k++) if(out[k].equals(line)) dup = true;
   if(!dup && n<out.length) out[n++] = line;
  }
  String[] r = new String[n];
  for(int i=0;i<n;i++) r[i] = out[i];
  return r;
 }

 private static String savedMessage(Tag[] tags, String[] conflicts) {
  String m = tags.length>0 ? "Saved. We understood: "+labels(tags)+"." : "Saved as-is — the assistant will read it as context.";
  for(String c:conflicts) m += " "+c;
  return m;
 }

 public static String labels(Tag[] tags) {
  StringBuilder b = new StringBuilder();
  for(Tag t:tags) b.append(b.length()==0 ? "" : ", ").append(t.label);
  return b.toString();
 }

 private static Tag favTag(String id, String name) {
  Tag t = TasteTagger.fromKey("fav:restaurant:"+id, "★ favourite: "+name, "rule", true);
  if(t==null) throw new IllegalArgumentException("Restaurant ID must be at most 40 letters, digits, - _ : or .");
  return t;
 }

 private static String legacyPrefix(String key) {
  switch(key==null ? "" : key) {
   case "cuisine": return "like:cuisine:";
   case "maxBudget": return "budget:";
   case "minRating": return "rating:";
   case "favouriteRestaurantId": return "fav:";
   default: throw new IllegalArgumentException("Preference key must be one of: cuisine, maxBudget, minRating, favouriteRestaurantId — or remove a note by its id");
  }
 }

 private int indexOf(String userId, String noteId) {
  for(int i=0;i<count;i++) if(notes[i].id.equals(noteId) && notes[i].userId.equals(userId)) return i;
  throw new NotFoundException("NO_NOTE", "That note doesn't exist (maybe it was already removed)");
 }

 private void append(Note n) {
  if(count==notes.length) { Note[] bigger = new Note[notes.length*2]; for(int i=0;i<count;i++) bigger[i] = notes[i]; notes = bigger; }
  notes[count++] = n;
 }
 private void removeAt(int i) {
  for(int k=i;k<count-1;k++) notes[k] = notes[k+1];
  notes[--count] = null;
 }
 private String newId() { return "N"+(nextId++); }
 private void bumpId(String id) {
  if(id.matches("N\\d{1,9}")) nextId = Math.max(nextId, Integer.parseInt(id.substring(1))+1);
 }
 private static void requireUser(String userId) { if(userId==null || userId.isBlank()) throw new IllegalArgumentException("userId is required"); }
 private static boolean sameText(String a, String b) {
  return a.trim().replaceAll("\\s+", " ").equalsIgnoreCase(b.trim().replaceAll("\\s+", " "));
 }
 private static boolean hasKey(Tag[] tags, String key) { for(Tag t:tags) if(t.key().equals(key)) return true; return false; }
 private static double number(String key, String v) {
  try {
   double d = Double.parseDouble(v);
   if(Double.isNaN(d) || Double.isInfinite(d)) throw new NumberFormatException();
   return d;
  } catch(NumberFormatException e) { throw new IllegalArgumentException(key+" must be a number"); }
 }
 private static String trim(double d) { return d==Math.floor(d) ? String.valueOf((long)d) : String.valueOf(d); }
 private static Tag[] copy(Tag[] t) { if(t==null) return new Tag[0]; Tag[] o = new Tag[t.length]; for(int i=0;i<o.length;i++) o[i] = t[i]; return o; }
 private static Tag[] trimTags(Tag[] t, int n) { Tag[] o = new Tag[n]; for(int i=0;i<n;i++) o[i] = t[i]; return o; }
 private static Item[] trimItems(Item[] t, int n) { Item[] o = new Item[n]; for(int i=0;i<n;i++) o[i] = t[i]; return o; }
 private static Note[] trimNotes(Note[] t, int n) { Note[] o = new Note[n]; for(int i=0;i<n;i++) o[i] = t[i]; return o; }
}
