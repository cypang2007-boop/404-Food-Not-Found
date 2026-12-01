package com.foodnotfound.controller;

import com.foodnotfound.model.Restaurant;
import com.foodnotfound.service.AuthManager;
import com.foodnotfound.service.PreferenceManager;
import com.foodnotfound.service.RestaurantManager;
import com.foodnotfound.util.TasteTagger.Tag;
import org.springframework.web.bind.annotation.*;

/**
 * Module 5: taste notes (contract §5). Token required, own data only: a userId in the request that is not
 * the token's student → 403 NOT_YOU (#13). Responses are plain records that Spring serialises — no
 * Jackson types in our code. Errors use the global {"error","code"} shape.
 *   GET    /api/ai/preferences            → {notes, summary}
 *   POST   /api/ai/preferences/preview    {text} → {tags, conflicts, message} (nothing saved)
 *   POST   /api/ai/preferences            {text} | {text, restaurantId} | old {key, value} → saved note + conflicts + all notes
 *   PATCH  /api/ai/preferences/{id}       {text} → re-tagged note
 *   DELETE /api/ai/preferences/{id}       → removed note; DELETE ?key=cuisine (old clients) removes the notes of that kind
 */
@RestController @RequestMapping("/api/ai/preferences")
public class PreferenceController {
 private final PreferenceManager preferences;
 private final AuthManager auth;
 private final RestaurantManager restaurants;

 public PreferenceController(PreferenceManager preferences, AuthManager auth, RestaurantManager restaurants) {
  this.preferences = preferences; this.auth = auth; this.restaurants = restaurants;
 }

 public record NoteRequest(String userId, String text, String key, String value, String restaurantId) {}
 public record TagView(String kind, String value, String label, String source) {}
 public record NoteView(String id, String text, String createdAt, TagView[] tags) {}
 public record SummaryView(String[] likes, String[] avoids, String[] diet, Integer maxBudget, String budgetLabel,
                           Double minRating, String ratingLabel, String[] vibes, String[] favourites, String[] otherNotes,
                           int noteCount, int maxNotes) {}
 public record ProfileView(NoteView[] notes, SummaryView summary) {}
 public record PreviewView(TagView[] tags, String[] conflicts, String message) {}
 public record SaveView(NoteView note, String[] conflicts, boolean duplicate, String message, NoteView[] notes, SummaryView summary) {}
 public record RemoveView(NoteView[] removed, String message, NoteView[] notes, SummaryView summary) {}

 @GetMapping
 public ProfileView get(@RequestHeader(value="Authorization", required=false) String authorization,
                        @RequestParam(required=false) String userId) {
  String user = me(authorization, userId);
  return new ProfileView(views(preferences.notes(user)), summary(user));
 }

 @PostMapping("/preview")
 public PreviewView preview(@RequestHeader(value="Authorization", required=false) String authorization,
                            @RequestBody(required=false) NoteRequest body) {
  String user = me(authorization, body==null ? null : body.userId());
  PreferenceManager.Preview p = preferences.preview(user, body==null ? null : body.text());
  return new PreviewView(tags(p.tags), p.conflicts, p.message);
 }

 @PostMapping
 public SaveView save(@RequestHeader(value="Authorization", required=false) String authorization,
                      @RequestBody(required=false) NoteRequest body) {
  if(body==null) throw new IllegalArgumentException("Body is required: {\"text\":\"I love spicy food\"}");
  String user = me(authorization, body.userId());
  PreferenceManager.Saved s;
  if(body.restaurantId()!=null && !body.restaurantId().isBlank()) s = preferences.addFavourite(user, body.restaurantId(), favouriteName(body));
  else if((body.text()==null || body.text().isBlank()) && body.key()!=null) {
   s = "favouriteRestaurantId".equals(body.key()) && body.value()!=null
    ? preferences.addFavourite(user, body.value(), nameOf(body.value()))
    : preferences.save(user, body.key(), body.value()); // old {key, value} clients → a note in plain words
  }
  else s = preferences.add(user, body.text());
  return saved(user, s);
 }

 @PatchMapping("/{id}")
 public SaveView edit(@RequestHeader(value="Authorization", required=false) String authorization,
                      @PathVariable String id, @RequestBody(required=false) NoteRequest body) {
  String user = me(authorization, body==null ? null : body.userId());
  return saved(user, preferences.edit(user, id, body==null ? null : body.text()));
 }

 @DeleteMapping("/{id}")
 public RemoveView remove(@RequestHeader(value="Authorization", required=false) String authorization,
                          @PathVariable String id, @RequestParam(required=false) String userId) {
  String user = me(authorization, userId);
  PreferenceManager.Note n = preferences.remove(user, id);
  return removed(user, new PreferenceManager.Note[]{n}, "Removed “"+n.text+"”.");
 }

 /** Old clients: DELETE /api/ai/preferences?key=cuisine. */
 @DeleteMapping
 public RemoveView removeByKey(@RequestHeader(value="Authorization", required=false) String authorization,
                               @RequestParam(required=false) String userId, @RequestParam String key) {
  String user = me(authorization, userId);
  PreferenceManager.Note[] gone = preferences.removeByKey(user, key);
  return removed(user, gone, "Removed "+gone.length+" note"+(gone.length==1 ? "" : "s")+".");
 }

 // ---------- views ----------
 private SaveView saved(String user, PreferenceManager.Saved s) {
  return new SaveView(view(s.note), s.conflicts, s.duplicate, s.message, views(preferences.notes(user)), summary(user));
 }
 private RemoveView removed(String user, PreferenceManager.Note[] gone, String message) {
  return new RemoveView(views(gone), message, views(preferences.notes(user)), summary(user));
 }

 static NoteView view(PreferenceManager.Note n) { return new NoteView(n.id, n.text, n.createdAt, tags(n.tags())); }
 static NoteView[] views(PreferenceManager.Note[] ns) {
  NoteView[] out = new NoteView[ns.length];
  for(int i=0;i<ns.length;i++) out[i] = view(ns[i]);
  return out;
 }
 static TagView[] tags(Tag[] ts) {
  TagView[] out = new TagView[ts.length];
  for(int i=0;i<ts.length;i++) out[i] = new TagView(ts[i].kind, ts[i].value, ts[i].label, ts[i].source);
  return out;
 }
 private SummaryView summary(String user) {
  PreferenceManager.Summary s = preferences.summary(user);
  String[] other = new String[s.otherNotes.length];
  for(int i=0;i<other.length;i++) other[i] = s.otherNotes[i].text;
  return new SummaryView(labels(s.likes), labels(s.avoids), labels(s.diet), s.maxBudget(), s.budget==null ? null : s.budget.label(),
   s.minRating(), s.rating==null ? null : s.rating.label(), labels(s.vibes), labels(s.favourites), other,
   s.notes.length, PreferenceManager.MAX_NOTES);
 }
 private static String[] labels(PreferenceManager.Item[] items) {
  String[] out = new String[items.length];
  for(int i=0;i<items.length;i++) out[i] = items[i].label();
  return out;
 }

 // ---------- helpers ----------
 /** #13 the token's student; a different userId in the request → 403 NOT_YOU. */
 private String me(String authorization, String claimedUserId) {
  String user = auth.requireUser(authorization);
  AuthManager.requireSameUser(user, claimedUserId);
  return user;
 }

 /** The favourite's name: Member 2's restaurant list first, then "Favourite restaurant: <name>" in the text. */
 private String favouriteName(NoteRequest body) {
  String fromList = nameOf(body.restaurantId());
  if(fromList!=null) return fromList;
  String t = body.text()==null ? "" : body.text().trim();
  int c = t.indexOf(':');
  String name = c>=0 ? t.substring(c+1).trim() : t;
  return name.isEmpty() ? null : name;
 }
 private String nameOf(String id) {
  if(id==null) return null;
  for(Restaurant r:restaurants.getAll()) if(id.trim().equals(r.getId()) && r.getName()!=null && !r.getName().isBlank()) return r.getName();
  return null;
 }
}
