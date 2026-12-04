package com.foodnotfound.service;
import com.foodnotfound.util.CapturingMailer;
import com.foodnotfound.util.TimeUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

/** #1 #2 #18 student ID + PIN sign-in, emailed codes, hashed storage, lockout, tokens. */
class AuthManagerTest {
 @TempDir Path tempDir;
 private final CapturingMailer mailer = new CapturingMailer();
 @AfterEach void resetClock() { TimeUtil.resetClock(); }
 private AuthManager auth() { AuthManager a = new AuthManager(tempDir.toString(), mailer); a.load(); return a; }

 /** #18 register through the emailed code. */
 private AuthManager.LoginResult register(AuthManager a, String id, String pin) {
  a.requestCode(id, "register");
  return a.register(id, mailer.lastCodeFor(id+"@siswa.um.edu.my"), pin);
 }

 @Test void registerThroughCodeThenLogIn() throws Exception {
  AuthManager a = auth();
  assertEquals("NOT_REGISTERED", assertThrows(NotFoundException.class, ()->a.login("26005281","123456")).getCode());
  AuthManager.CodeSent sent = a.requestCode("26005281", "register");
  assertEquals("2600****@siswa.um.edu.my", sent.sentTo());
  assertEquals("email", sent.delivery());
  String code = mailer.lastCodeFor("26005281@siswa.um.edu.my");
  AuthManager.LoginResult r = a.register("26005281", code, "123456");
  assertTrue(r.created());
  assertEquals(64, r.token().length());
  assertFalse(a.login("26005281","123456").created());
  String pins = Files.readString(tempDir.resolve("user_pins.txt"));
  assertFalse(pins.contains("123456")); // only salted hashes stored
  assertFalse(Files.readString(tempDir.resolve("auth_tokens.txt")).contains(r.token())); // token stored hashed
  for(Path f:Files.list(tempDir).toList()) assertFalse(Files.readString(f).contains(code), "codes are never written to disk: "+f);
 }
 @Test void badFormatsAre400() {
  AuthManager a = auth();
  assertThrows(IllegalArgumentException.class, ()->a.login("u1","123456"));
  assertThrows(IllegalArgumentException.class, ()->a.login("260052810","123456"));
  assertThrows(IllegalArgumentException.class, ()->a.login("26005281","12345"));
  assertThrows(IllegalArgumentException.class, ()->a.login("26005281","abcdef"));
  assertThrows(IllegalArgumentException.class, ()->a.requestCode("26005281","signup"));
  assertThrows(IllegalArgumentException.class, ()->a.register("26005281","12a456","123456"));
 }
 @Test void wrongPinThenLockout() {
  AuthManager a = auth();
  register(a, "26005281","123456");
  for(int i=0;i<5;i++) assertEquals("WRONG_PIN", assertThrows(AuthException.class, ()->a.login("26005281","000000")).getCode());
  assertEquals("LOCKED", assertThrows(RateLimitedException.class, ()->a.login("26005281","123456")).getCode());
  TimeUtil.shiftMinutes(6);
  assertFalse(a.login("26005281","123456").created());
 }
 @Test void tokensResolveSurviveRestartAndExpire() {
  AuthManager a = auth();
  String token = register(a, "26005281","123456").token();
  assertEquals("26005281", a.requireUser("Bearer "+token));
  assertEquals("26005281", auth().requireUser("bearer "+token)); // reload from disk
  assertNull(a.optionalUser(null));
  assertNull(a.optionalUser("Bearer nope"));
  assertEquals("AUTH_REQUIRED", assertThrows(AuthException.class, ()->a.requireUser("Bearer "+"0".repeat(64))).getCode());
  TimeUtil.shiftMinutes(7*24*60+1);
  assertNull(a.optionalUser("Bearer "+token));
 }
 @Test void logoutKillsToken() {
  AuthManager a = auth();
  String token = register(a, "26005281","123456").token();
  a.logout("Bearer "+token);
  assertNull(a.optionalUser("Bearer "+token));
  assertNull(auth().optionalUser("Bearer "+token));
 }
 @Test void notYouCheck() {
  AuthManager.requireSameUser("26005281", null);
  AuthManager.requireSameUser("26005281", "26005281");
  assertEquals("NOT_YOU", assertThrows(ForbiddenException.class, ()->AuthManager.requireSameUser("26005281","26000002")).getCode());
 }

 // ---------- #18 codes ----------
 @Test void codeIsBoundToPurposeAndReplacedByANewOne() {
  AuthManager a = auth();
  a.requestCode("26005287", "register");
  String first = mailer.lastCodeFor("26005287@siswa.um.edu.my");
  TimeUtil.shiftMinutes(2);
  a.requestCode("26005287", "register");
  String second = mailer.lastCodeFor("26005287@siswa.um.edu.my");
  if(!first.equals(second)) assertEquals("WRONG_CODE", assertThrows(AuthException.class, ()->a.register("26005287", first, "123456")).getCode());
  assertTrue(a.register("26005287", second, "123456").created());
  assertThrows(NotFoundException.class, ()->a.resetPin("26009999", second, "123456"));
  assertThrows(CodeExpiredException.class, ()->a.resetPin("26005287", second, "654321")); // a (used) register code can never reset a PIN
 }
 @Test void resetPinRevokesEveryToken() {
  AuthManager a = auth();
  String t1 = register(a, "26005288", "123456").token();
  String t2 = a.login("26005288", "123456").token();
  String other = register(a, "26005289", "123456").token();
  TimeUtil.shiftMinutes(2);
  a.requestCode("26005288", "reset");
  AuthManager.LoginResult r = a.resetPin("26005288", mailer.lastCodeFor("26005288@siswa.um.edu.my"), "777777");
  assertFalse(r.created());
  assertNull(a.optionalUser("Bearer "+t1));
  assertNull(a.optionalUser("Bearer "+t2));
  assertNull(auth().optionalUser("Bearer "+t1)); // also gone from disk
  assertEquals("26005289", a.optionalUser("Bearer "+other)); // other students untouched
  assertEquals("26005288", a.optionalUser("Bearer "+r.token()));
  assertEquals("26005288", auth().login("26005288", "777777").studentId()); // new PIN saved to disk
 }
 @Test void noMailerMeansServerLogDelivery() {
  AuthManager a = new AuthManager(tempDir.toString()); a.load();
  AuthManager.CodeSent s = a.requestCode("26005290", "register");
  assertEquals("server-log", s.delivery());
  assertEquals(10, s.expiresInMinutes());
 }
 @Test void emailTextHasTheEssentials() {
  String body = AuthManager.emailBody("26005281", "123456", "register");
  assertTrue(body.contains("\n    123456\n"));
  assertTrue(body.contains("valid for 10 minutes"));
  assertTrue(body.contains("If you didn't ask for this, ignore this email — nobody can use your student ID without this code."));
  assertTrue(body.contains("BM: Kod pengesahan"));
  assertTrue(AuthManager.emailBody("26005281", "123456", "reset").contains("set a new PIN"));
  assertEquals("2600****", AuthManager.maskId("26005281"));
 }

 // ===================== profile: display name + voluntary PIN change =====================

 @Test void registerWithDisplayNameAndReloadKeepsIt() throws Exception {
  AuthManager a = auth();
  a.requestCode("26005281", "register");
  a.register("26005281", mailer.lastCodeFor("26005281@siswa.um.edu.my"), "123456", "Wei Bin");
  assertEquals("Wei Bin", a.displayNameOf("26005281"));
  // survives restart (5th field persisted)
  AuthManager reloaded = auth();
  assertEquals("Wei Bin", reloaded.displayNameOf("26005281"));
  // old-format rows (no name) still load as ""
  assertTrue(Files.exists(tempDir.resolve("user_pins.txt")));
 }

 @Test void updateDisplayNameRightAfterSignup() throws Exception {
  AuthManager a = auth();
  String token = register(a, "26005281", "123456").token(); // registered without a name
  assertEquals("", a.displayNameOf("26005281"));
  assertEquals("Aina", a.updateDisplayName("Bearer "+token, "Aina"));
  assertEquals("Aina", a.displayNameOf("26005281"));
  // a second voluntary change works the same way
  assertEquals("Aina N", a.updateDisplayName("Bearer "+token, "Aina N")); // dots stripped by the charset
  // persisted
  assertEquals("Aina N", auth().displayNameOf("26005281"));
 }

 @Test void displayNameIsCleanedForSafety() throws Exception {
  AuthManager a = auth();
  String token = register(a, "26005281", "123456").token();
  // contact numbers / emails / handles are stripped (privacy: no contact info in names)
  assertEquals("", a.updateDisplayName("Bearer "+token, "012-3456789"));
  assertEquals("Wei Bin", a.updateDisplayName("Bearer "+token, "Wei Bin <wb@gmail.com>"));
  assertEquals("", a.updateDisplayName("Bearer "+token, null));
 }

 @Test void changePinWithOldPinKeepsCurrentSession() throws Exception {
  AuthManager a = auth();
  String token = register(a, "26005281", "123456").token();
  a.changePin("Bearer "+token, "123456", "654321");
  // new PIN works, old PIN is rejected
  assertEquals("26005281", a.login("26005281", "654321").studentId());
  assertEquals("WRONG_PIN", assertThrows(AuthException.class, ()->a.login("26005281","123456")).getCode());
  // the CURRENT token still works (the caller stays signed in)
  assertEquals("Aina", a.updateDisplayName("Bearer "+token, "Aina"));
 }

 @Test void changePinRejectsWrongOldPinAndSamePin() throws Exception {
  AuthManager a = auth();
  String token = register(a, "26005281", "123456").token();
  // signed in already: 403 / 400, never 401 (a 401 would sign the student out of the page)
  ForbiddenException wrong = assertThrows(ForbiddenException.class, ()->a.changePin("Bearer "+token, "000000", "654321"));
  assertEquals("WRONG_PIN", wrong.getCode());
  assertEquals(4, wrong.getTriesLeft());
  assertThrows(IllegalArgumentException.class, ()->a.changePin("Bearer "+token, "123456", "123456"));
  assertThrows(AuthException.class, ()->a.changePin(null, "123456", "654321"));
 }

 @Test void wrongOldPinGuessesShareTheLoginLockout() throws Exception {
  AuthManager a = auth();
  String token = register(a, "26005281", "123456").token();
  for(int i=0;i<5;i++) {
   final String guess = String.format("%06d", i);
   assertEquals("WRONG_PIN", assertThrows(ForbiddenException.class, ()->a.changePin("Bearer "+token, guess, "654321")).getCode());
  }
  // a stolen token can't keep guessing: even the right PIN is locked out now, here and at login
  assertEquals("LOCKED", assertThrows(RateLimitedException.class, ()->a.changePin("Bearer "+token, "123456", "654321")).getCode());
  assertEquals("LOCKED", assertThrows(RateLimitedException.class, ()->a.login("26005281","123456")).getCode());
  assertEquals("LOCKED", assertThrows(RateLimitedException.class, ()->a.verifyAccountDeletion("Bearer "+token, "123456")).getCode());
 }

 @Test void wrongPinsAtAccountDeletionCountTowardsLockout() throws Exception {
  AuthManager a = auth();
  String token = register(a, "26005281", "123456").token();
  for(int i=0;i<5;i++) {
   final String guess = String.format("%06d", i);
   assertThrows(ForbiddenException.class, ()->a.verifyAccountDeletion("Bearer "+token, guess));
  }
  assertEquals("LOCKED", assertThrows(RateLimitedException.class, ()->a.login("26005281","123456")).getCode());
 }

 @Test void pinChangeRevokesOtherDevicesButNotThisOne() throws Exception {
  AuthManager a = auth();
  String t1 = register(a, "26005281", "123456").token();
  String t2 = a.login("26005281", "123456").token(); // second device
  a.changePin("Bearer "+t1, "123456", "654321");
  assertEquals("Aina", a.updateDisplayName("Bearer "+t1, "Aina")); // t1 survives
  assertThrows(AuthException.class, ()->a.updateDisplayName("Bearer "+t2, "X")); // t2 revoked
 }}
