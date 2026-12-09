package com.foodnotfound.service;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

/** Spec v3: ProfileStore (settings fields + privacy) and ConversationStore (history, guest keys). */
class ProfileAndConversationTest {
 @TempDir Path tempDir;

 // ================= ProfileStore =================
 private ProfileStore profiles() { ProfileStore p = new ProfileStore(tempDir.toString()); p.load(); return p; }

 @Test void saveAndGetRoundTripWithReload() {
  ProfileStore p = profiles();
  Map<String,String> fields = new LinkedHashMap<>();
  fields.put("faculty","Engineering");
  fields.put("course","Computer Science");
  fields.put("hasCar","yes");
  fields.put("carPlate","WXY 1234");
  fields.put("carModel","Myvi");
  fields.put("residence","KK8");
  fields.put("contact","0123456789");
  fields.put("ic","123456-78-9012");
  fields.put("email","student@siswa.um.edu.my");
  fields.put("avatar","🌶️");
  fields.put("theme","dark");
  p.save("26005281", pairs(fields));
  ProfileStore reloaded = profiles();
  assertEquals("Engineering", reloaded.get("26005281","faculty"));
  assertEquals("dark", reloaded.get("26005281","theme"));
  assertEquals("0123456789", reloaded.get("26005281","contact"));
 }
 @Test void publicViewHidesSensitiveFields() {
  ProfileStore p = profiles();
  Map<String,String> fields = new LinkedHashMap<>();
  fields.put("faculty","Engineering");
  fields.put("contact","0123456789");
  fields.put("ic","123456-78-9012");
  fields.put("carPlate","WXY 1234");
  p.save("26005281", pairs(fields));
  String[] pub = p.getPublic("26005281");
  java.util.List<String> names = java.util.List.of(ProfileStore.PUBLIC_FIELDS); // test code only
  assertEquals(names.size(), pub.length);
  assertEquals("Engineering", pub[names.indexOf("faculty")]);
  assertFalse(names.contains("contact"), "contact must never be public");
  assertFalse(names.contains("ic"), "IC must never be public");
  assertFalse(names.contains("carPlate"), "car plate must never be public");
 }
 @Test void carPlateOnlySharedWhenEnabled() {
  ProfileStore p = profiles();
  Map<String,String> fields = new LinkedHashMap<>();
  fields.put("carPlate","WXY 1234");
  p.save("26005281", pairs(fields));
  assertEquals("", p.carPlateForGroup("26005281")); // off by default
  fields.put("carShare","yes");
  p.save("26005281", pairs(fields));
  assertEquals("WXY 1234", p.carPlateForGroup("26005281"));
 }
 @Test void unknownFieldsAndBadValuesRejected() {
  ProfileStore p = profiles();
  Map<String,String> bad = new LinkedHashMap<>();
  bad.put("favouriteColour","blue");
  assertThrows(IllegalArgumentException.class, ()->p.save("26005281", pairs(bad)));
  Map<String,String> badTheme = new LinkedHashMap<>();
  badTheme.put("theme","neon");
  assertThrows(IllegalArgumentException.class, ()->p.save("26005281", pairs(badTheme)));
  Map<String,String> badCar = new LinkedHashMap<>();
  badCar.put("hasCar","maybe");
  assertThrows(IllegalArgumentException.class, ()->p.save("26005281", pairs(badCar)));
 }
 @Test void pipeAndSemicolonCannotCorruptTheStore() {
  ProfileStore p = profiles();
  Map<String,String> fields = new LinkedHashMap<>();
  fields.put("residence","KK8|hack;attempt");
  p.save("26005281", pairs(fields));
  ProfileStore reloaded = profiles();
  assertEquals("KK8/hack/attempt".replace("/","").replaceAll("[|;]",""),
   reloaded.get("26005281","residence").replaceAll("[|;]","")); // separators banned, no field injection
  assertEquals("", reloaded.get("26005281","faculty")); // no injected extra field
 }

 // ================= ConversationStore =================
 private ConversationStore convs() { ConversationStore c = new ConversationStore(tempDir.toString()); c.load(); return c; }

 @Test void turnsRecordTitlesAndReplay() {
  ConversationStore c = convs();
  c.recordTurn("AS-1","26005281","home","user","thai food under rm15");
  c.recordTurn("AS-1","26005281","home","assistant","Thai Thara is your top pick");
  assertEquals(1, c.listFor("26005281").length);
  assertEquals("thai food under rm15", c.listFor("26005281")[0].title());
  assertEquals("home", c.listFor("26005281")[0].origin());
  assertEquals(2, c.messagesOf("AS-1","26005281").length);
 }
 @Test void otherUserCannotReadSomeoneElsesConversation() {
  ConversationStore c = convs();
  c.recordTurn("AS-1","26005281","home","user","secret craving");
  assertTrue(c.messagesOf("AS-1","26005281").length==1);
  assertEquals(0, c.messagesOf("AS-1","26005282").length, "u2 must see nothing");
  assertEquals(0, c.listFor("26005282").length);
 }
 @Test void guestKeysNeverCollideWithStudentIds() {
  ConversationStore c = convs();
  // a guest key (as built by the controller) is namespaced
  c.recordTurn("AS-2","guest:u1","home","user","guest chat");
  assertEquals(1, c.messagesOf("AS-2","guest:u1").length);
  assertEquals(0, c.messagesOf("AS-2","u1").length, "the real u1 must not see the guest's chat");
  assertEquals(0, c.listFor("u1").length);
 }
 @Test void historySurvivesRestart() {
  ConversationStore c = convs();
  c.recordTurn("AS-1","26005281","rides","user","ride to ss2 tomorrow 7pm");
  c.recordTurn("AS-1","26005281","rides","assistant","No groups yet — create one?");
  ConversationStore reloaded = convs();
  assertEquals(1, reloaded.listFor("26005281").length);
  assertEquals(2, reloaded.messagesOf("AS-1","26005281").length);
  assertEquals("ride to ss2 tomorrow 7pm", reloaded.listFor("26005281")[0].title());
 }
 @Test void longTitlesTruncatedAndTitlesRenamed() {
  ConversationStore c = convs();
  String longText = "i want a very long message about thai food and rides to many places at many times with many friends";
  c.recordTurn("AS-1","26005281","home","user",longText);
  assertTrue(c.listFor("26005281")[0].title().length()<=51); // 50 + ellipsis
  c.rename("AS-1","26005281","My Friday plan");
  assertEquals("My Friday plan", c.listFor("26005281")[0].title());
  assertThrows(IllegalArgumentException.class, ()->c.rename("AS-1","26005282","hijack")); // not the owner
 }
 @Test void newestConversationFirst() throws InterruptedException {
  ConversationStore c = convs();
  c.recordTurn("AS-1","26005281","home","user","first conversation");
  Thread.sleep(1100); // distinct lastAt (second precision)
  c.recordTurn("AS-2","26005281","rides","user","second conversation");
  assertEquals("second conversation", c.listFor("26005281")[0].title());
 }
 /** A test map as the name/value pairs ProfileStore.save takes. */
 static String[] pairs(Map<String,String> m) {
  String[] out = new String[m.size()*2];
  int k = 0;
  for (Map.Entry<String,String> e : m.entrySet()) { out[k++] = e.getKey(); out[k++] = e.getValue(); }
  return out;
 }
}
