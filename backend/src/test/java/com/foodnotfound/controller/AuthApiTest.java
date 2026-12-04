package com.foodnotfound.controller;
import com.foodnotfound.util.CapturingMailer;
import com.foodnotfound.util.TimeUtil;
import com.foodnotfound.model.CarpoolGroup;
import com.foodnotfound.model.CarpoolRequest;
import com.foodnotfound.service.AuthManager;
import com.foodnotfound.service.CarpoolManager;
import com.foodnotfound.service.ConversationStore;
import com.foodnotfound.service.FriendManager;
import com.foodnotfound.service.NearbyPresenceStore;
import com.foodnotfound.service.PreferenceManager;
import com.foodnotfound.service.ProfileStore;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** #18 sign-up and forgot-PIN through a code emailed to <studentId>@siswa.um.edu.my (captured, never sent). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(CapturingMailer.Config.class)
class AuthApiTest {
 @TempDir static Path dataDir;
 @DynamicPropertySource
 static void props(DynamicPropertyRegistry r) { r.add("carpool.data.dir", () -> dataDir.toString()); }
 @Autowired MockMvc mvc;
 @Autowired CapturingMailer mailer;
 @Autowired AuthManager auth;
 @Autowired CarpoolManager carpools;
 @Autowired ConversationStore conversations;
 @Autowired FriendManager friends;
 @Autowired NearbyPresenceStore nearby;
 @Autowired PreferenceManager preferences;
 @Autowired ProfileStore profiles;
 @AfterEach void clock() { TimeUtil.resetClock(); mailer.fail = false; }

 private ResultActions postJson(String path, String body) throws Exception {
  return mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body));
 }
 private ResultActions requestCode(String id, String purpose) throws Exception {
  return postJson("/api/auth/request-code", "{\"studentId\":\""+id+"\",\"purpose\":\""+purpose+"\"}");
 }
 private ResultActions register(String id, String code, String pin) throws Exception {
  return postJson("/api/auth/register", "{\"studentId\":\""+id+"\",\"code\":\""+code+"\",\"pin\":\""+pin+"\"}");
 }
 private ResultActions login(String id, String pin) throws Exception {
  return postJson("/api/auth/login", "{\"studentId\":\""+id+"\",\"pin\":\""+pin+"\"}");
 }
 private static String wrong(String code) { return code.equals("000000") ? "111111" : "000000"; }

 @Test void weakPinIsA400WithTheReason() throws Exception {
  requestCode("26005291", "register").andExpect(status().isOk());
  String code = mailer.lastCodeFor("26005291@siswa.um.edu.my");
  register("26005291", code, "111111").andExpect(status().isBadRequest())
   .andExpect(jsonPath("$.code").value("WEAK_PIN")).andExpect(jsonPath("$.error", containsString("same")));
  register("26005291", code, "482916").andExpect(status().isOk());
 }

 @Test void unknownIdIsNotAutoRegistered() throws Exception {
  login("26009001", "482916").andExpect(status().isNotFound())
   .andExpect(jsonPath("$.code").value("NOT_REGISTERED"))
   .andExpect(jsonPath("$.error", containsString("siswamail")));
  login("26009001", "482916").andExpect(status().isNotFound()); // still not registered
 }

 @Test void requestCodeEmailsSiswamailAndNeverReturnsTheCode() throws Exception {
  String body = requestCode("26005281", "register").andExpect(status().isOk())
   .andExpect(jsonPath("$.sentTo").value("2600****@siswa.um.edu.my"))
   .andExpect(jsonPath("$.expiresInMinutes").value(10))
   .andExpect(jsonPath("$.delivery").value("email"))
   .andReturn().getResponse().getContentAsString();
  assertEquals("26005281@siswa.um.edu.my", mailer.lastTo());
  assertEquals("404 Food Not Found — your verification code", mailer.lastSubject());
  String code = mailer.lastCodeFor("26005281@siswa.um.edu.my");
  assertTrue(code.matches("\\d{6}"));
  assertFalse(body.contains(code), "the code is never in an HTTP response");
  assertTrue(mailer.lastBody().contains("valid for 10 minutes"));
  assertTrue(mailer.lastBody().contains("nobody can use your student ID without this code"));
  assertTrue(mailer.lastBody().contains("Kod pengesahan"));
  // register → signed in; login with the new PIN works
  String token = JsonPath.read(register("26005281", code, "246810").andExpect(status().isOk())
   .andExpect(jsonPath("$.created").value(true)).andExpect(jsonPath("$.studentId").value("26005281"))
   .andReturn().getResponse().getContentAsString(), "$.token");
  mvc.perform(get("/api/auth/me").header("Authorization", "Bearer "+token)).andExpect(jsonPath("$.studentId").value("26005281"));
  login("26005281", "246810").andExpect(status().isOk()).andExpect(jsonPath("$.created").value(false));
  // single use
  register("26005281", code, "246810").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ALREADY_REGISTERED"));
  // register code for an existing account → 409; reset for an unknown one → 404
  TimeUtil.shiftMinutes(2);
  requestCode("26005281", "register").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ALREADY_REGISTERED"));
  requestCode("26009999", "reset").andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_REGISTERED"));
  requestCode("2600528", "register").andExpect(status().isBadRequest());
  requestCode("26009998", "hack").andExpect(status().isBadRequest());
 }

 @Test void fiveWrongCodesKillTheCode() throws Exception {
  requestCode("26005282", "register").andExpect(status().isOk());
  String code = mailer.lastCodeFor("26005282@siswa.um.edu.my");
  for(int i=0;i<4;i++)
   register("26005282", wrong(code), "482916").andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("WRONG_CODE"))
    .andExpect(jsonPath("$.error", containsString((4-i)+" tr")));
  register("26005282", wrong(code), "482916").andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error", containsString("last try")));
  register("26005282", code, "482916").andExpect(status().isGone()).andExpect(jsonPath("$.code").value("CODE_EXPIRED"));
  login("26005282", "482916").andExpect(status().isNotFound());
  register("26005282", "12345", "482916").andExpect(status().isBadRequest()); // format checked before the code
 }

 @Test void expiredCodeAndCooldownAndHourlyLimit() throws Exception {
  requestCode("26005283", "register").andExpect(status().isOk());
  String first = mailer.lastCodeFor("26005283@siswa.um.edu.my");
  requestCode("26005283", "register").andExpect(status().isTooManyRequests())
   .andExpect(jsonPath("$.code").value("CODE_COOLDOWN")).andExpect(jsonPath("$.error", matchesPattern(".*wait \\d+ s.*")));
  TimeUtil.shiftMinutes(11);
  register("26005283", first, "482916").andExpect(status().isGone()).andExpect(jsonPath("$.code").value("CODE_EXPIRED"));
  // a new code replaces the old one; 5 per hour max
  for(int i=0;i<4;i++) { TimeUtil.shiftMinutes(12+i*2); requestCode("26005283", "register").andExpect(status().isOk()); }
  TimeUtil.shiftMinutes(22);
  requestCode("26005283", "register").andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("TOO_MANY_CODES"));
  TimeUtil.shiftMinutes(11+61);
  requestCode("26005283", "register").andExpect(status().isOk());
  String latest = mailer.lastCodeFor("26005283@siswa.um.edu.my");
  register("26005283", latest, "482916").andExpect(status().isOk());
 }

 /** Each wrong PIN says how many tries are left; the 5th starts the pause and says how long. */
 @Test void wrongPinSaysTriesLeftThenHowLongToWait() throws Exception {
  String token = TestAuth.signIn(mvc, mailer, "26005286");
  for(int left=4; left>=1; left--)
   login("26005286", "999999").andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("WRONG_PIN"))
    .andExpect(jsonPath("$.triesLeft").value(left)).andExpect(jsonPath("$.error", containsString(left+(left==1 ? " try" : " tries")+" left")));
  login("26005286", "999999").andExpect(status().isUnauthorized()).andExpect(jsonPath("$.triesLeft").value(0))
   .andExpect(jsonPath("$.retryAfterSeconds", allOf(greaterThan(290), lessThanOrEqualTo(300)))).andExpect(jsonPath("$.error", containsString("Forgot PIN")));
  TimeUtil.shiftMinutes(2);
  login("26005286", TestAuth.PIN).andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("LOCKED"))
   .andExpect(jsonPath("$.retryAfterSeconds", allOf(greaterThan(170), lessThanOrEqualTo(180))))
   .andExpect(header().string("Retry-After", matchesPattern("1[78][0-9]")))
   .andExpect(jsonPath("$.error", containsString("3 minutes")));
  // a wrong current PIN in Settings is 403, not 401: the student stays signed in
  TimeUtil.shiftMinutes(8); // the clock offset is absolute: 8 min after the pause began, so it's over
  mvc.perform(put("/api/auth/change-pin").header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
    .content("{\"oldPin\":\"999999\",\"newPin\":\"246810\"}"))
   .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("WRONG_PIN")).andExpect(jsonPath("$.triesLeft").value(4));
  mvc.perform(get("/api/auth/me").header("Authorization", token)).andExpect(status().isOk());
 }

 /** A code for the other purpose, or none at all, says why instead of a bare "no active code". */
 @Test void codeErrorsSayWhy() throws Exception {
  postJson("/api/auth/register", "{\"studentId\":\"26005287\",\"code\":\"123456\",\"pin\":\"135790\"}")
   .andExpect(status().isGone()).andExpect(jsonPath("$.error", containsString("no code waiting")));
  TestAuth.signIn(mvc, mailer, "26005288");
  TimeUtil.shiftMinutes(2);
  requestCode("26005288", "reset").andExpect(status().isOk());
  String code = mailer.lastCodeFor("26005288@siswa.um.edu.my");
  register("26005288", code, "135790").andExpect(status().isConflict()); // already has an account: said first
  requestCode("26005289", "register").andExpect(status().isOk());
  postJson("/api/auth/reset-pin", "{\"studentId\":\"26005289\",\"code\":\"123456\",\"pin\":\"135790\"}")
   .andExpect(status().isNotFound()); // no account to reset
  requestCode("26005290", "register").andExpect(status().isOk());
  requestCode("26005290", "register").andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.retryAfterSeconds").exists());
 }

 @Test void resetPinRevokesOldTokensAndClearsLockout() throws Exception {
  String oldToken = TestAuth.signIn(mvc, mailer, "26005284");
  String otherDevice = "Bearer "+JsonPath.read(login("26005284", TestAuth.PIN).andReturn().getResponse().getContentAsString(), "$.token");
  for(int i=0;i<5;i++) login("26005284", "999999");
  login("26005284", TestAuth.PIN).andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("LOCKED"));
  TimeUtil.shiftMinutes(2);
  requestCode("26005284", "reset").andExpect(status().isOk());
  String code = mailer.lastCodeFor("26005284@siswa.um.edu.my");
  assertTrue(mailer.lastBody().contains("set a new PIN"));
  register("26005284", code, "135790").andExpect(status().isConflict()); // a reset code can't create an account
  String body = postJson("/api/auth/reset-pin", "{\"studentId\":\"26005284\",\"code\":\""+code+"\",\"pin\":\"135790\"}")
   .andExpect(status().isOk()).andExpect(jsonPath("$.created").value(false)).andReturn().getResponse().getContentAsString();
  String fresh = "Bearer "+JsonPath.read(body, "$.token");
  mvc.perform(get("/api/auth/me").header("Authorization", oldToken)).andExpect(status().isUnauthorized());
  mvc.perform(get("/api/auth/me").header("Authorization", otherDevice)).andExpect(status().isUnauthorized());
  mvc.perform(get("/api/auth/me").header("Authorization", fresh)).andExpect(status().isOk());
  login("26005284", "135790").andExpect(status().isOk());          // lockout cleared, new PIN works
  login("26005284", TestAuth.PIN).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("WRONG_PIN"));
  postJson("/api/auth/reset-pin", "{\"studentId\":\"26005284\",\"code\":\""+code+"\",\"pin\":\"135790\"}")
   .andExpect(status().isGone()); // used up
 }

 @Test void smtpFailureIs503WithoutDetails() throws Exception {
  mailer.fail = true;
  String body = requestCode("26005285", "register").andExpect(status().isServiceUnavailable())
   .andExpect(jsonPath("$.code").value("EMAIL_FAILED"))
   .andExpect(jsonPath("$.error").value("Couldn't send the email right now — try again in a minute"))
   .andReturn().getResponse().getContentAsString();
  assertFalse(body.contains("535"));
  assertFalse(body.contains("SMTP"));
 }

 @Test void accountDeletionNeedsPinAndCleansPrivateDataButKeepsSharedRideHistory() throws Exception {
  String ownerId = "26009011", otherId = "26009012";
  String ownerToken = TestAuth.signIn(mvc, mailer, ownerId);
  String otherToken = TestAuth.signIn(mvc, mailer, otherId);

  profiles.save(ownerId, Map.of("faculty", "Engineering", "avatar", ownerId+".jpg"));
  preferences.add(ownerId, "I love spicy food");
  friends.request(ownerId, otherId);
  friends.accept(otherId, ownerId);
  nearby.shareArea(ownerId, "MAIN_CAMPUS");
  nearby.shareArea(otherId, "MAIN_CAMPUS");
  conversations.recordTurn("AS-delete-private", ownerId, "assistant", "user", "private craving");
  conversations.recordTurn("AS-keep-private", otherId, "assistant", "user", "other student's chat");
  conversations.recordTurn("AS-keep-guest", "guest:anonymous", "assistant", "user", "guest chat");

  CarpoolRequest request = new CarpoolRequest();
  request.setUserId(ownerId);
  request.setDestinationArea("SS2");
  request.setDepartureDateTime(TimeUtil.minutes(TimeUtil.now().plusDays(2)));
  request.setPreferredGroupSize(3);
  CarpoolGroup group = carpools.createGroup(request, true);
  carpools.join(group.getGroupId(), otherId);

  Path avatar = dataDir.getParent().resolve("backend").resolve("uploads").resolve("avatars").resolve(ownerId+".jpg");
  Files.createDirectories(avatar.getParent());
  Files.write(avatar, new byte[]{1, 2, 3});

  mvc.perform(delete("/api/auth/account").header("Authorization", ownerToken)
    .contentType(MediaType.APPLICATION_JSON).content("{\"pin\":\"000000\"}"))
   .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("WRONG_PIN"));
  mvc.perform(get("/api/auth/me").header("Authorization", ownerToken)).andExpect(status().isOk());
  assertEquals(1, conversations.listFor(ownerId).size());

  mvc.perform(delete("/api/auth/account").header("Authorization", ownerToken)
    .contentType(MediaType.APPLICATION_JSON).content("{\"pin\":\""+TestAuth.PIN+"\"}"))
   .andExpect(status().isOk()).andExpect(jsonPath("$.ok").value(true));

  assertNull(auth.optionalUser(ownerToken));
  assertEquals("", profiles.get(ownerId, "faculty"));
  assertEquals(0, preferences.noteCount(ownerId));
  assertFalse(friends.areFriends(ownerId, otherId));
  assertEquals(0, nearby.matchesFor(otherId).length);
  assertTrue(conversations.listFor(ownerId).isEmpty());
  assertEquals(1, conversations.listFor(otherId).size());
  assertEquals(1, conversations.listFor("guest:anonymous").size());
  assertFalse(Files.exists(avatar));
  assertEquals(0, carpools.getGroupsFor(ownerId).length);
  CarpoolGroup retained = carpools.getGroup(group.getGroupId());
  assertNotNull(retained);
  assertFalse(retained.isMember(ownerId));
  assertTrue(retained.isMember(otherId));
  assertEquals(otherId, retained.getCreatorId());
  mvc.perform(get("/api/auth/me").header("Authorization", ownerToken)).andExpect(status().isUnauthorized());
  mvc.perform(get("/api/auth/me").header("Authorization", otherToken)).andExpect(status().isOk());
 }
}
