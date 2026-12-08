package com.foodnotfound.service;
import com.foodnotfound.util.FileStore;
import com.foodnotfound.util.TasteTagger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

/** Module 5 taste notes: the student's own sentence + Java's tags, TXT persistence, migration, newest wins. */
class PreferenceManagerTest {
 @TempDir Path tempDir;
 private PreferenceManager manager() { PreferenceManager m = new PreferenceManager(tempDir.toString()); m.load(); return m; }
 private PreferenceManager reload() { return manager(); }
 private static String keys(PreferenceManager.Note n) {
  StringBuilder b = new StringBuilder();
  for(TasteTagger.Tag t:n.tags()) b.append(b.length()==0 ? "" : " ").append(t.key());
  return b.toString();
 }

 /** AI stub: answers a fixed JSON and counts calls. */
 static class StubAi extends AIHelper {
  final String answer; int calls;
  StubAi(String answer) { super("http://localhost/x", "m", "test-key"); this.answer = answer; }
  @Override public String ask(String system, String prompt) { calls++; return answer; }
 }

 @Test void saveTagsAndKeepsTheSentenceVerbatim() {
  PreferenceManager m = manager();
  PreferenceManager.Saved s = m.add("u1", "  I love spicy food but no seafood  ");
  assertEquals("I love spicy food but no seafood", s.note.text);
  assertEquals("like:flavour:spicy avoid:seafood", keys(s.note));
  assertTrue(s.message.contains("🌶 likes spicy"), s.message);
  PreferenceManager.Saved odd = m.add("u1", "asdfgh");
  assertEquals(0, odd.note.tags().length, "never rejected for content — kept as-is");
  assertTrue(odd.message.contains("as-is"));
  assertEquals(1, m.summary("u1").otherNotes.length);
  assertEquals("asdfgh", m.summary("u1").otherNotes[0].text);
 }

 @Test void onlyEmptyTooLongOrControlCharsAreRefused() {
  PreferenceManager m = manager();
  assertThrows(IllegalArgumentException.class, () -> m.add("u1", "   "));
  assertThrows(IllegalArgumentException.class, () -> m.add("u1", null));
  assertThrows(IllegalArgumentException.class, () -> m.add("u1", "x".repeat(201)));
  assertThrows(IllegalArgumentException.class, () -> m.add("u1", "spi"+(char)7+"cy"));
  assertThrows(IllegalArgumentException.class, () -> m.add("u1", "spicy"+(char)0x202E+"yfoods"));
  assertThrows(IllegalArgumentException.class, () -> m.add("", "spicy"));
  assertEquals(200, m.add("u1", "辣".repeat(200)).note.text.length(), "200 characters in any language is fine");
 }

 @Test void thirtyNoteCapIs409AndDuplicatesAreNotSavedTwice() {
  PreferenceManager m = manager();
  for(int i=0;i<PreferenceManager.MAX_NOTES;i++) m.add("u1", "note number "+i);
  ConflictException e = assertThrows(ConflictException.class, () -> m.add("u1", "one more"));
  assertEquals("TOO_MANY_NOTES", e.getCode());
  assertTrue(e.getMessage().contains("30"));
  assertTrue(m.add("u1", "NOTE number 3").duplicate, "an identical note (any case) is not stored again — even when full");
  assertEquals(1, m.add("u2", "one more").note.text.length()>0 ? m.notes("u2").length : 0, "the cap is per student");
 }

 @Test void editRetagsAndDeleteRemoves() {
  PreferenceManager m = manager();
  PreferenceManager.Note n = m.add("u1", "I love spicy food").note;
  PreferenceManager.Saved e = m.edit("u1", n.id, "Actually no spicy food");
  assertEquals(n.id, e.note.id);
  assertEquals("avoid:spicy", keys(e.note));
  assertTrue(e.message.startsWith("Updated"));
  assertThrows(NotFoundException.class, () -> m.edit("u2", n.id, "hacked"), "own notes only");
  assertEquals("Actually no spicy food", m.remove("u1", n.id).text);
  assertEquals(0, m.notes("u1").length);
  assertThrows(NotFoundException.class, () -> m.remove("u1", n.id));
 }

 @Test void persistenceRoundTripWithPipesAndNewlines() {
  PreferenceManager m = manager();
  m.add("u1", "Spicy | very spicy\nbut no beef");
  m.add("u2", "我不吃牛肉");
  m.addFavourite("u1", "osm:node-12345", "Kedai Ali");
  PreferenceManager r = reload();
  PreferenceManager.Note[] u1 = r.notes("u1");
  assertEquals(2, u1.length);
  assertEquals("Favourite restaurant: Kedai Ali", u1[0].text, "newest first");
  assertEquals("fav:restaurant:osm:node-12345", keys(u1[0]));
  assertEquals("Spicy | very spicy\nbut no beef", u1[1].text);
  assertEquals("like:flavour:spicy avoid:beef", keys(u1[1]));
  assertEquals("avoid:beef", keys(r.notes("u2")[0]));
  assertEquals("osm:node-12345", r.get("u1", "favouriteRestaurantId"));
  assertNotEquals(u1[0].id, r.add("u1", "halal only").note.id, "ids keep counting after a restart");
 }

 @Test void migratesTheOldThreeFieldFormatAndRewritesTheFile() throws Exception {
  Files.writeString(tempDir.resolve("preferences.txt"),
   "26000001|cuisine|Thai\n26000001|maxBudget|15\n26000001|minRating|4\n26000001|favouriteRestaurantId|R12\n26000002|secret|x\n");
  PreferenceManager m = manager();
  PreferenceManager.Note[] notes = m.notes("26000001");
  assertEquals(4, notes.length);
  assertEquals("Favourite restaurant: R12", notes[0].text);
  assertEquals("fav:restaurant:R12", keys(notes[0]));
  assertEquals("At least 4 stars", notes[1].text);
  assertEquals("rating:min:4", keys(notes[1]));
  assertEquals("Usually under RM15", notes[2].text);
  assertEquals("budget:max:15", keys(notes[2]));
  assertEquals("Thai food", notes[3].text);
  assertEquals("like:cuisine:Thai", keys(notes[3]));
  assertEquals("Thai", m.get("26000001", "cuisine"), "old callers still get answers");
  assertEquals("15", m.get("26000001", "maxBudget"));
  String[] lines = FileStore.readLines(tempDir.resolve("preferences.txt"));
  assertEquals(4, lines.length, "unknown old keys are dropped");
  assertEquals(5, FileStore.splitFields(lines[0]).length, "rewritten in the new 5-field format");
  assertEquals(4, reload().notes("26000001").length, "a second load does not migrate twice");
 }

 @Test void newestWinsAndTheConflictIsSaid() {
  PreferenceManager m = manager();
  m.add("u1", "I can't take spicy food");
  m.add("u1", "Usually under RM10");
  PreferenceManager.Saved s = m.add("u1", "I love spicy food, under RM20 is fine");
  assertEquals(2, s.conflicts.length, String.join(" / ", s.conflicts));
  assertTrue(s.conflicts[0].contains("This replaces your older note “I can't take spicy food” for spice"), s.conflicts[0]);
  assertTrue(s.conflicts[1].contains("“Usually under RM10” for your budget"), s.conflicts[1]);
  PreferenceManager.Summary sum = m.summary("u1");
  assertEquals(1, sum.likes.length);
  assertEquals("flavour:spicy", sum.likes[0].value());
  assertEquals(0, sum.avoids.length, "the older 'no spicy' no longer counts");
  assertEquals(20, sum.maxBudget());
  assertEquals(3, m.notes("u1").length, "both notes are kept");
  assertEquals(0, m.preview("u1", "Spicy").conflicts.length, "same meaning → no conflict");
  assertEquals(1, m.preview("u1", "no spicy").conflicts.length);
 }

 @Test void oldKeyValueApiStillWorks() {
  PreferenceManager m = manager();
  assertEquals("Japanese food", m.save("u1", "cuisine", "sushi").note.text);
  assertEquals("Usually under RM25", m.save("u1", "maxBudget", "25").note.text);
  assertThrows(IllegalArgumentException.class, () -> m.save("u1", "maxBudget", "0"));
  assertThrows(IllegalArgumentException.class, () -> m.save("u1", "minRating", "9"));
  assertThrows(IllegalArgumentException.class, () -> m.save("u1", "favouriteRestaurantId", "<script>"));
  assertThrows(IllegalArgumentException.class, () -> m.save("u1", "secret", "x"));
  assertEquals("asdfgh food", m.save("u1", "cuisine", "asdfgh").note.text, "an unknown cuisine is kept as a note too");
  assertEquals("Japanese", m.get("u1", "cuisine"));
  assertEquals("25", m.get("u1", "maxBudget"));
  assertEquals(2, m.getPreferences("u1").length);
  assertEquals(1, m.removeByKey("u1", "cuisine").length);
  assertNull(m.get("u1", "cuisine"));
  assertThrows(NotFoundException.class, () -> m.removeByKey("u1", "cuisine"));
 }

 @Test void forgetRemovesNotesAboutATopic() {
  PreferenceManager m = manager();
  m.add("u1", "I love spicy food");
  m.add("u1", "我不吃辣");
  m.add("u1", "no seafood");
  assertEquals(2, m.forget("u1", "spicy").length, "both the like and the avoid are about spice");
  assertEquals(1, m.notes("u1").length);
  assertEquals(0, m.forget("u1", "durian").length);
 }

 @Test void usersAreIsolated() {
  PreferenceManager m = manager();
  m.add("u1", "halal only");
  assertEquals(0, m.notes("u2").length);
  assertTrue(m.summary("u2").isEmpty());
  assertNull(m.get("u2", "cuisine"));
 }

 @Test void aiTagsOnlyForUntaggedNotesAndOnlyWhitelisted() {
  StubAi ai = new StubAi("{\"tags\":[\"like:cuisine:Korean\",\"like:flavour:umami-bomb\",\"fav:restaurant:R1\",\"diet:keto\",\"vibe:cosy\"]}");
  PreferenceManager m = new PreferenceManager(tempDir.toString(), ai, 2000); m.load();
  PreferenceManager.Saved tagged = m.add("u1", "I love spicy food");
  assertEquals(0, ai.calls, "the rules found something → no AI call");
  assertEquals("rule", tagged.note.tags()[0].source);
  PreferenceManager.Saved s = m.add("u1", "kimchi jjigae every week");
  assertEquals(1, ai.calls);
  assertEquals("like:cuisine:Korean vibe:cosy", keys(s.note), "anything outside the whitelist is dropped");
  assertEquals("ai", s.note.tags()[0].source);
  assertTrue(s.message.contains("AI"), s.message);
  StubAi broken = new StubAi("sorry, I can't");
  PreferenceManager m2 = new PreferenceManager(tempDir.resolve("b").toString(), broken, 2000); m2.load();
  assertEquals(0, m2.add("u1", "qwerty").note.tags().length, "a bad AI answer never blocks saving");
 }
}
