package com.foodnotfound.service;
import com.foodnotfound.util.FileStore;
import com.foodnotfound.util.Mailer;
import com.foodnotfound.util.TimeUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import jakarta.annotation.PostConstruct;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;

/**
 * #1/#2 student ID (8 digits) + 6-digit PIN sign-in.
 * #18 an account can only be CREATED (or a forgotten PIN reset) by someone who can read
 * <studentId>@siswa.um.edu.my: we email a 6-digit code there and the student types it back.
 *  - codes: SecureRandom, stored only as salted SHA-256 in memory arrays (never on disk), valid 10 min,
 *    single use, bound to studentId + purpose ("register" / "reset"), 5 wrong tries → destroyed;
 *  - throttles: one code per ID per 60 s, at most 5 per ID per hour;
 *  - no SMTP configured → the code is written to the server log (demo mode), never into an HTTP response.
 * PINs are stored only as salted SHA-256; tokens are 32 random bytes, stored only as SHA-256,
 * valid 7 days and kept on disk so a restart doesn't log everyone out.
 */
@Service
public class AuthManager {
 public record LoginResult(String studentId, String token, boolean created) {}
 /** #18 answer to request-code: masked address only — the code itself is NEVER in a response. */
 public record CodeSent(String sentTo, int expiresInMinutes, String delivery) {}

 private static final Logger log = LoggerFactory.getLogger(AuthManager.class);
 private static final int MAX_USERS = 2000, MAX_TOKENS = 5000;
 private static final int MAX_FAILS = 5, FAIL_WINDOW_MIN = 10, LOCK_MIN = 5;
 private static final SecureRandom RANDOM = new SecureRandom();

 // users: parallel arrays + counter (assignment rule)
 private final String[] userIds = new String[MAX_USERS], salts = new String[MAX_USERS],
  pinHashes = new String[MAX_USERS], createdAt = new String[MAX_USERS],
  displayNames = new String[MAX_USERS]; // 5th field, "" when absent (backwards compatible)
 // 6th field: "email" when the account's sign-up (or a later PIN reset) used a code that really went to the
 // siswamail; "" otherwise (demo mode prints codes to the server log, which proves nothing). Old rows: "".
 private final String[] emailVerified = new String[MAX_USERS];
 private final int[] fails = new int[MAX_USERS];
 private final LocalDateTime[] failWindowStart = new LocalDateTime[MAX_USERS], lockedUntil = new LocalDateTime[MAX_USERS];
 private int userCount = 0;
 // tokens
 private final String[] tokenHashes = new String[MAX_TOKENS], tokenUsers = new String[MAX_TOKENS], tokenExpiry = new String[MAX_TOKENS];
 private int tokenCount = 0;
 // #18 email codes: one row per student ID (parallel arrays + counter). The row stays after the code is
 // used so the 60 s cooldown and the 5-per-hour limit still apply. Memory only — a restart forgets them.
 private static final int MAX_CODE_ROWS = 1000, CODE_MINUTES = 10, CODE_MAX_TRIES = 5,
  COOLDOWN_SECONDS = 60, MAX_CODES_PER_HOUR = 5;
 public static final String PURPOSE_REGISTER = "register", PURPOSE_RESET = "reset";
 private final String[] codeIds = new String[MAX_CODE_ROWS], codePurpose = new String[MAX_CODE_ROWS],
  codeSalt = new String[MAX_CODE_ROWS], codeHash = new String[MAX_CODE_ROWS];   // codeHash null = no live code
 private final boolean[] codeEmailed = new boolean[MAX_CODE_ROWS];               // the live code really went by email
 private final LocalDateTime[] codeExpires = new LocalDateTime[MAX_CODE_ROWS], codeLastSent = new LocalDateTime[MAX_CODE_ROWS],
  codeHourStart = new LocalDateTime[MAX_CODE_ROWS];
 private final int[] codeTries = new int[MAX_CODE_ROWS], codeHourCount = new int[MAX_CODE_ROWS];
 private int codeRowCount = 0;

 private final Path usersFile, tokensFile;
 private final int tokenDays;
 private final Mailer mailer;        // null or not configured → the code goes to the server log (demo mode)
 private final String emailDomain;

 /** Tests / console: no email set up (codes go to the server log). */
 public AuthManager(String dataDir) { this(dataDir, 7, null, "siswa.um.edu.my"); }
 /** Tests: a capturing mailer reads the codes. */
 public AuthManager(String dataDir, Mailer mailer) { this(dataDir, 7, mailer, "siswa.um.edu.my"); }

 @Autowired
 public AuthManager(@Value("${carpool.data.dir:../data}") String dataDir, @Value("${auth.token.days:7}") int tokenDays,
                    Mailer mailer, @Value("${auth.email.domain:siswa.um.edu.my}") String emailDomain) {
  this.usersFile = Path.of(dataDir, "user_pins.txt");
  this.tokensFile = Path.of(dataDir, "auth_tokens.txt");
  this.tokenDays = tokenDays;
  this.mailer = mailer;
  this.emailDomain = emailDomain==null || emailDomain.isBlank() ? "siswa.um.edu.my" : emailDomain.trim();
 }

 @PostConstruct
 public synchronized void load() {
  userCount = 0; tokenCount = 0;
  for(String line:FileStore.readLines(usersFile)) {
   String[] f = FileStore.splitFields(line);
   if(f.length<4 || !CarpoolManager.isStudentId(f[0].trim()) || userCount>=MAX_USERS) continue;
   userIds[userCount]=f[0].trim(); salts[userCount]=f[1].trim(); pinHashes[userCount]=f[2].trim(); createdAt[userCount]=f[3].trim();
   displayNames[userCount]=f.length>=5 ? f[4].trim() : ""; // optional, old rows have none
   emailVerified[userCount]=f.length>=6 && "email".equals(f[5].trim()) ? "email" : "";
   userCount++;
  }
  LocalDateTime now = TimeUtil.now();
  boolean dropped = false;
  for(String line:FileStore.readLines(tokensFile)) {
   String[] f = FileStore.splitFields(line);
   LocalDateTime exp = f.length<3 ? null : TimeUtil.parseOrNull(f[2]);
   if(exp==null || !exp.isAfter(now) || tokenCount>=MAX_TOKENS) { dropped = true; continue; } // expired tokens compacted
   tokenHashes[tokenCount]=f[0].trim(); tokenUsers[tokenCount]=f[1].trim(); tokenExpiry[tokenCount]=f[2].trim();
   tokenCount++;
  }
  if(dropped) saveTokens();
 }

 private ModerationDesk desk;
 @org.springframework.beans.factory.annotation.Autowired(required=false)
 public void setDesk(ModerationDesk d) { this.desk = d; }

 /** A suspended account can't sign in or use its token until the suspension ends (an admin can lift it). */
 private void refuseIfSuspended(String studentId) {
  java.time.LocalDateTime until = desk==null ? null : desk.activeUntil(studentId, ModerationDesk.SUSPEND);
  if(until!=null) throw new ForbiddenException("SUSPENDED", "This account is suspended until "+ModerationDesk.untilLabel(until)
   +" after a report was reviewed by the team admins. If you think this is a mistake, contact them.");
 }

 /** Sign in with an existing account. #18 an unknown ID is NOT auto-registered any more → 404 NOT_REGISTERED. */
 public synchronized LoginResult login(String studentId, String pin) {
  String id = checkId(studentId);
  String p = checkPin(pin);
  LocalDateTime now = TimeUtil.now();
  int u = findUser(id);
  if(u<0) throw new NotFoundException("NOT_REGISTERED", "No account for "+id+" yet. Check the number; if it's right, create an account with a code sent to your siswamail");
  if(!pinMatches(u, p, now)) throw wrongPin(u, now, false, "Wrong PIN for "+id);
  refuseIfSuspended(id);
  return new LoginResult(id, issueToken(id, now), false);
 }

 /**
  * The one place a PIN is checked (login, PIN change, account deletion), so every wrong guess counts
  * towards the same lockout: a stolen token can't be used to keep guessing the PIN.
  * Throws LOCKED while locked; constant-time compare; a match clears the counter.
  */
 private boolean pinMatches(int u, String pin, LocalDateTime now) {
  if(lockedUntil[u]!=null && now.isBefore(lockedUntil[u])) {
   long secs = Duration.between(now, lockedUntil[u]).getSeconds();
   throw new RateLimitedException("LOCKED", "Too many wrong PINs, so sign-in is paused for this student ID. Try again in "
    +minutesWords(secs)+", or use Forgot PIN to set a new one now").withRetryAfter(secs);
  }
  if(!sameHash(sha256(salts[u]+pin), pinHashes[u])) {
   if(failWindowStart[u]==null || failWindowStart[u].isBefore(now.minusMinutes(FAIL_WINDOW_MIN))) { failWindowStart[u]=now; fails[u]=0; }
   fails[u]++;
   if(fails[u]>=MAX_FAILS) { lockedUntil[u]=now.plusMinutes(LOCK_MIN); fails[u]=0; failWindowStart[u]=null; }
   return false;
  }
  fails[u]=0; failWindowStart[u]=null; lockedUntil[u]=null;
  return true;
 }

 /**
  * The error for a wrong PIN: how many guesses are left before the 5-minute pause, or that this guess started it.
  * forbidden = the student is signed in (PIN change, account deletion): 403, so the page doesn't sign them out.
  * Precondition: pinMatches(u, …) just returned false. Postcondition: a WRONG_PIN error carrying triesLeft.
  */
 private CarpoolException wrongPin(int u, LocalDateTime now, boolean forbidden, String lead) {
  String msg;
  int left;
  long wait = 0;
  if(lockedUntil[u]!=null && now.isBefore(lockedUntil[u])) { // this guess was the last one
   left = 0;
   wait = Duration.between(now, lockedUntil[u]).getSeconds();
   msg = lead+". That was "+MAX_FAILS+" wrong tries, so sign-in is paused for "+LOCK_MIN+" minutes. Forgot it? Use Forgot PIN to set a new one now";
  } else {
   left = MAX_FAILS-fails[u];
   msg = lead+". "+left+" "+(left==1 ? "try" : "tries")+" left before sign-in is paused for "+LOCK_MIN+" minutes";
  }
  CarpoolException e = forbidden ? new ForbiddenException("WRONG_PIN", msg) : new AuthException("WRONG_PIN", msg);
  e.withTriesLeft(left);
  if(wait>0) e.withRetryAfter(wait);
  return e;
 }

 /** 75 → "2 minutes", 30 → "1 minute" (rounded up, never "0 minutes"). */
 static String minutesWords(long seconds) {
  long m = Math.max(1, (seconds+59)/60);
  return m+" minute"+(m==1 ? "" : "s");
 }

 // ================= #18 verification code sent to <studentId>@siswa.um.edu.my =================
 /**
  * Makes a new code and emails it. Not synchronized as a whole on purpose: the slow SMTP conversation
  * (up to 15 s) runs OUTSIDE the lock so other students can still sign in meanwhile; the checks and the
  * code itself are made inside the synchronized prepareCode().
  */
 public CodeSent requestCode(String studentId, String purpose) {
  String id = checkId(studentId);
  String why = checkPurpose(purpose);
  String code = prepareCode(id, why);
  if(mailer==null || !mailer.isConfigured()) {
   // demo mode: no SMTP server set up → print the code where only the person running the server can see it
   log.warn("EMAIL NOT CONFIGURED — verification code for {}: {} ({}, valid {} min)", maskId(id), code, why, CODE_MINUTES);
   return new CodeSent(maskEmail(id), CODE_MINUTES, "server-log");
  }
  try {
   mailer.send(id+"@"+emailDomain, EMAIL_SUBJECT, emailBody(id, code, why));
  } catch(Exception e) {
   log.warn("Verification email to {} failed: {}", maskEmail(id), e.getMessage()); // details stay in the server log
   dropCode(id);
   throw new EmailFailedException();
  }
  markEmailed(id);
  return new CodeSent(maskEmail(id), CODE_MINUTES, "email");
 }

 /** Create the account: the emailed code proves the student can read that siswamail. */
 public synchronized LoginResult register(String studentId, String code, String pin) {
  return register(studentId, code, pin, null);
 }

 /** Register with an optional display name ("Wei Bin") — what other students see in group chats and avatars. */
 public synchronized LoginResult register(String studentId, String code, String pin, String displayName) {
  String id = checkId(studentId);
  String c = checkCode(code);
  String p = checkNewPin(pin, id);
  if(findUser(id)>=0) throw new ConflictException("ALREADY_REGISTERED", "This student ID already has an account — sign in with your PIN instead");
  if(userCount>=MAX_USERS) throw new ConflictException("STORAGE_FULL", "Sign-up is full right now — please try again later");
  LocalDateTime now = TimeUtil.now();
  boolean emailed = verifyCode(id, PURPOSE_REGISTER, c, now);
  String salt = randomHex(16);
  int u = userCount++;
  userIds[u]=id; salts[u]=salt; pinHashes[u]=sha256(salt+p); createdAt[u]=TimeUtil.stamp();
  displayNames[u]=cleanName(displayName);
  emailVerified[u]=emailed ? "email" : "";
  fails[u]=0; failWindowStart[u]=null; lockedUntil[u]=null;
  FileStore.appendLine(usersFile, userLine(u));
  return new LoginResult(id, issueToken(id, now), true);
 }

 /** The student's display name ("" when none set) — avatars and group chats show this, not the raw ID. */
 public synchronized String displayNameOf(String studentId) {
  int u = findUser(studentId);
  return u<0 ? "" : displayNames[u];
 }

 /**
  * Students whose display name contains the words, or whose student ID starts with the digits (Social search).
  * Precondition: q has at least 2 characters (callers check). Postcondition: at most limit student IDs, best
  * first: an exact ID, then names that start with q, then the rest, each in the order the students joined.
  */
 public synchronized String[] findStudents(String q, int limit) {
  String needle = q == null ? "" : q.strip().toLowerCase();
  String[] out = new String[Math.max(0, limit)];
  int n = 0;
  if (needle.isEmpty()) return new String[0];
  for (int pass = 0; pass < 3 && n < out.length; pass++) {
   for (int i = 0; i < userCount && n < out.length; i++) {
    String name = displayNames[i] == null ? "" : displayNames[i].toLowerCase();
    boolean hit = switch (pass) {
     case 0 -> userIds[i].equals(needle);                                         // the exact student ID
     case 1 -> !userIds[i].equals(needle) && (name.startsWith(needle) || userIds[i].startsWith(needle) && needle.length() >= 4);
     default -> !userIds[i].equals(needle) && !name.startsWith(needle) && !(userIds[i].startsWith(needle) && needle.length() >= 4)
                && name.contains(needle);
    };
    if (hit) out[n++] = userIds[i];
   }
  }
  return java.util.Arrays.copyOf(out, n);
 }

 /** Change the display name. Returns the stored name. Profile edits are voluntary — no email round-trip. */
 public synchronized String updateDisplayName(String authorizationHeader, String displayName) {
  String user = requireUser(authorizationHeader);
  int u = findUser(user);
  if(u<0) throw new AuthException("Please sign in again");
  displayNames[u] = cleanName(displayName);
  saveUsers();
  return displayNames[u];
 }

 /** Change the PIN with the OLD pin (voluntary change — no email code needed; forgot-PIN still uses email). */
 public synchronized void changePin(String authorizationHeader, String oldPin, String newPin) {
  String user = requireUser(authorizationHeader);
  String op = checkPin(oldPin), np = checkNewPin(newPin, user);
  int u = findUser(user);
  if(u<0) throw new AuthException("Please sign in again");
  LocalDateTime now = TimeUtil.now();
  // 403 / 400, never 401: a typo here must not sign the student out
  if(!pinMatches(u, op, now)) throw wrongPin(u, now, true, "That isn't your current PIN");
  if(op.equals(np)) throw new IllegalArgumentException("Your new PIN must be different from your current PIN");
  salts[u]=randomHex(16); pinHashes[u]=sha256(salts[u]+np);
  saveUsers();
  // a PIN change keeps THIS token (the caller is signed in) but revokes other devices
  String current = currentTokenHash(authorizationHeader);
  int n=0;
  for(int i=0;i<tokenCount;i++) {
   if(tokenUsers[i].equals(user) && !tokenHashes[i].equals(current)) continue; // drop other sessions
   tokenHashes[n]=tokenHashes[i]; tokenUsers[n]=tokenUsers[i]; tokenExpiry[n]=tokenExpiry[i]; n++;
  }
  tokenCount=n; saveTokens();
 }

 /** Verifies the current user's PIN before any account-deletion side effects are started. */
 public synchronized String verifyAccountDeletion(String authorizationHeader, String pin) {
  String user = requireUser(authorizationHeader);
  String p = checkPin(pin);
  int u = findUser(user);
  if(u<0) throw new AuthException("Please sign in again");
  LocalDateTime now = TimeUtil.now();
  if(!pinMatches(u, p, now)) throw wrongPin(u, now, true, "That isn't your current PIN");
  return user;
 }

 /** Remove the account and revoke every token and outstanding verification code for its student ID. */
 public synchronized void deleteAccount(String authorizationHeader, String pin) {
  String user = verifyAccountDeletion(authorizationHeader, pin);
  int u = findUser(user);
  for(int i=u;i<userCount-1;i++) {
   userIds[i]=userIds[i+1]; salts[i]=salts[i+1]; pinHashes[i]=pinHashes[i+1];
   createdAt[i]=createdAt[i+1]; displayNames[i]=displayNames[i+1]; emailVerified[i]=emailVerified[i+1];
   fails[i]=fails[i+1]; failWindowStart[i]=failWindowStart[i+1]; lockedUntil[i]=lockedUntil[i+1];
  }
  userCount--;
  userIds[userCount]=null; salts[userCount]=null; pinHashes[userCount]=null;
  createdAt[userCount]=null; displayNames[userCount]=null; emailVerified[userCount]=null;
  fails[userCount]=0; failWindowStart[userCount]=null; lockedUntil[userCount]=null;
  saveUsers();

  int n=0;
  for(int i=0;i<tokenCount;i++) {
   if(tokenUsers[i].equals(user)) continue;
   tokenHashes[n]=tokenHashes[i]; tokenUsers[n]=tokenUsers[i]; tokenExpiry[n]=tokenExpiry[i];
   n++;
  }
  for(int i=n;i<tokenCount;i++) {
   tokenHashes[i]=null; tokenUsers[i]=null; tokenExpiry[i]=null;
  }
  tokenCount=n;
  saveTokens();

  int codeRow=findCodeRow(user);
  if(codeRow>=0) removeCodeRow(codeRow);
 }

 private String currentTokenHash(String authorizationHeader) {
  if(authorizationHeader==null) return "";
  String raw = authorizationHeader.toLowerCase().startsWith("bearer ") ? authorizationHeader.substring(7) : authorizationHeader;
  return sha256(raw.trim());
 }

 /** Display names: letters/spaces/'/-/· only, 1–30 chars, must contain a LETTER —
  *  emails/handles/numbers are dropped whole (privacy: no contact info in names). */
 private static String cleanName(String name) {
  if(name==null) return "";
  // remove email addresses and @handles entirely (keep only real-name words)
  String n = name.trim().replaceAll("[\\w.+-]+@[\\w.-]+", " ").replaceAll("@?\\w*[._\\-]\\w*(?:com|net|my|edu)\\b", " ");
  n = n.replaceAll("[^\\p{L} '\\-·]", " ");
  if(!n.matches(".*\\p{L}.*")) return ""; // a real name has at least one letter
  n = n.replaceAll("\\s+", " ").trim();
  return n.length()>30 ? n.substring(0,30) : n;
 }

 private String userLine(int u) {
  return FileStore.joinFields(userIds[u], salts[u], pinHashes[u], createdAt[u], displayNames[u]==null?"":displayNames[u],
   emailVerified[u]==null?"":emailVerified[u]);
 }

 /** Forgot PIN: new PIN, lockout cleared, and EVERY old token of this student is revoked (other devices signed out). */
 public synchronized LoginResult resetPin(String studentId, String code, String pin) {
  String id = checkId(studentId);
  String c = checkCode(code);
  String p = checkNewPin(pin, id);
  int u = findUser(id);
  if(u<0) throw new NotFoundException("NOT_REGISTERED", "No account for this student ID yet — create one instead");
  LocalDateTime now = TimeUtil.now();
  if(verifyCode(id, PURPOSE_RESET, c, now)) emailVerified[u]="email"; // the reset proved the siswamail too
  salts[u]=randomHex(16); pinHashes[u]=sha256(salts[u]+p);
  fails[u]=0; failWindowStart[u]=null; lockedUntil[u]=null;
  saveUsers();
  int n=0; // revoke all tokens of this student
  for(int i=0;i<tokenCount;i++) if(!tokenUsers[i].equals(id)) { tokenHashes[n]=tokenHashes[i]; tokenUsers[n]=tokenUsers[i]; tokenExpiry[n]=tokenExpiry[i]; n++; }
  tokenCount=n;
  saveTokens();
  return new LoginResult(id, issueToken(id, now), false);
 }

 /** Checks + throttles, then a fresh code (replacing any older one). Returns the plain code — it lives only in this call. */
 private synchronized String prepareCode(String id, String purpose) {
  LocalDateTime now = TimeUtil.now();
  boolean exists = findUser(id)>=0;
  if(PURPOSE_REGISTER.equals(purpose) && exists)
   throw new ConflictException("ALREADY_REGISTERED", "This student ID already has an account — sign in with your PIN, or use \"Forgot PIN?\"");
  if(PURPOSE_RESET.equals(purpose) && !exists)
   throw new NotFoundException("NOT_REGISTERED", "No account for this student ID yet — create one instead");
  int r = findCodeRow(id);
  if(r<0) r = newCodeRow(id, now);
  if(codeLastSent[r]!=null) {
   long secs = Duration.between(codeLastSent[r], now).getSeconds();
   if(secs<COOLDOWN_SECONDS)
    throw new RateLimitedException("CODE_COOLDOWN", "We just sent you a code. Please wait "+(COOLDOWN_SECONDS-secs)+" s before asking for another one")
     .withRetryAfter(COOLDOWN_SECONDS-secs);
  }
  if(codeHourStart[r]==null || !now.isBefore(codeHourStart[r].plusHours(1))) { codeHourStart[r]=now; codeHourCount[r]=0; }
  if(codeHourCount[r]>=MAX_CODES_PER_HOUR) {
   long secs = Duration.between(now, codeHourStart[r].plusHours(1)).getSeconds();
   throw new RateLimitedException("TOO_MANY_CODES", "That's "+MAX_CODES_PER_HOUR+" codes in an hour for this student ID. Try again in "
    +minutesWords(secs)+". The last code we sent still works until it expires").withRetryAfter(secs);
  }
  String code = String.format("%06d", RANDOM.nextInt(1_000_000));
  codePurpose[r]=purpose; codeSalt[r]=randomHex(16); codeHash[r]=sha256(codeSalt[r]+code); codeEmailed[r]=false;
  codeExpires[r]=now.plusMinutes(CODE_MINUTES); codeTries[r]=0;
  codeLastSent[r]=now; codeHourCount[r]++;
  return code;
 }

 /** The code really left by email (not the demo server log). */
 private synchronized void markEmailed(String id) {
  int r = findCodeRow(id);
  if(r>=0 && codeHash[r]!=null) codeEmailed[r] = true;
 }

 /**
  * Rides plan #9: true when this student proved they read their siswamail (an emailed code at sign-up or a PIN
  * reset). Precondition: none. Postcondition: false for unknown IDs and accounts made in demo mode.
  */
 public synchronized boolean isEmailVerified(String studentId) {
  int u = studentId==null ? -1 : findUser(studentId);
  return u>=0 && "email".equals(emailVerified[u]);
 }

 /** The email never left: forget the code (the cooldown stays, hence "try again in a minute"). */
 private synchronized void dropCode(String id) {
  int r = findCodeRow(id);
  if(r>=0) destroyCode(r);
 }

 /**
  * Correct, unexpired, right purpose → used up (single use). Wrong → 401 WRONG_CODE; the 5th wrong try destroys it.
  * Returns true when the code had really been emailed (false in demo mode).
  */
 private boolean verifyCode(String id, String purpose, String code, LocalDateTime now) {
  int r = findCodeRow(id);
  if(r<0 || codeHash[r]==null)
   throw new CodeExpiredException("There's no code waiting for "+id+". It may have been used already, or it was sent for another student ID. Tap Send code to get one");
  if(!purpose.equals(codePurpose[r]))
   throw new CodeExpiredException("This code was sent to "+(PURPOSE_REGISTER.equals(codePurpose[r]) ? "create an account" : "reset a PIN")
    +", not to "+(PURPOSE_REGISTER.equals(purpose) ? "create an account" : "reset a PIN")+". Tap Send code to get the right one");
  if(!now.isBefore(codeExpires[r])) {
   destroyCode(r);
   throw new CodeExpiredException("This code has expired (codes last "+CODE_MINUTES+" minutes). Tap Send code to get a new one");
  }
  if(!sameHash(sha256(codeSalt[r]+code), codeHash[r])) {   // constant-time compare
   codeTries[r]++;
   int left = CODE_MAX_TRIES-codeTries[r];
   if(left<=0) {
    destroyCode(r);
    throw new AuthException("WRONG_CODE", "Wrong code, and that was the last try, so this code no longer works. Tap Send code to get a new one").withTriesLeft(0);
   }
   throw new AuthException("WRONG_CODE", "Wrong code. "+left+" "+(left==1 ? "try" : "tries")+" left. Only the newest email's code works").withTriesLeft(left);
  }
  boolean emailed = codeEmailed[r];
  destroyCode(r);
  return emailed;
 }

 private void destroyCode(int r) { codeHash[r]=null; codeSalt[r]=null; codePurpose[r]=null; codeExpires[r]=null; codeTries[r]=0; codeEmailed[r]=false; }

 private void removeCodeRow(int r) {
  for(int i=r;i<codeRowCount-1;i++) {
   codeIds[i]=codeIds[i+1]; codePurpose[i]=codePurpose[i+1]; codeSalt[i]=codeSalt[i+1];
   codeHash[i]=codeHash[i+1]; codeExpires[i]=codeExpires[i+1]; codeLastSent[i]=codeLastSent[i+1];
   codeHourStart[i]=codeHourStart[i+1]; codeTries[i]=codeTries[i+1]; codeHourCount[i]=codeHourCount[i+1];
   codeEmailed[i]=codeEmailed[i+1];
  }
  codeRowCount--;
  int last=codeRowCount;
  codeIds[last]=null; codePurpose[last]=null; codeSalt[last]=null; codeHash[last]=null;
  codeExpires[last]=null; codeLastSent[last]=null; codeHourStart[last]=null;
  codeTries[last]=0; codeHourCount[last]=0; codeEmailed[last]=false;
 }

 private int findCodeRow(String id) {
  for(int i=0;i<codeRowCount;i++) if(codeIds[i].equals(id)) return i;
  return -1;
 }

 /** New row; when the table is full, rows with no live code and no request in the last hour are compacted out. */
 private int newCodeRow(String id, LocalDateTime now) {
  if(codeRowCount>=MAX_CODE_ROWS) {
   int n=0;
   for(int i=0;i<codeRowCount;i++) {
    boolean keep = codeHash[i]!=null || (codeLastSent[i]!=null && codeLastSent[i].isAfter(now.minusHours(1)));
    if(keep) {
     codeIds[n]=codeIds[i]; codePurpose[n]=codePurpose[i]; codeSalt[n]=codeSalt[i]; codeHash[n]=codeHash[i];
     codeExpires[n]=codeExpires[i]; codeLastSent[n]=codeLastSent[i]; codeHourStart[n]=codeHourStart[i];
     codeTries[n]=codeTries[i]; codeHourCount[n]=codeHourCount[i]; codeEmailed[n]=codeEmailed[i]; n++;
    }
   }
   codeRowCount=n;
   if(codeRowCount>=MAX_CODE_ROWS) throw new RateLimitedException("TOO_MANY_CODES", "Too many sign-ups right now — please try again in a few minutes");
  }
  int r = codeRowCount++;
  codeIds[r]=id; destroyCode(r); codeLastSent[r]=null; codeHourStart[r]=null; codeHourCount[r]=0;
  return r;
 }

 static final String EMAIL_SUBJECT = "404 Food Not Found — your verification code";

 static String emailBody(String id, String code, String purpose) {
  String what = PURPOSE_RESET.equals(purpose) ? "set a new PIN for" : "create your account for";
  return "Hi "+id+",\n\n"
   + "Your 404 Food Not Found verification code is:\n\n"
   + "    "+code+"\n\n"
   + "Type it on the website to "+what+" student ID "+id+". It is valid for "+CODE_MINUTES+" minutes and works once.\n\n"
   + "If you didn't ask for this, ignore this email — nobody can use your student ID without this code.\n\n"
   + "BM: Kod pengesahan anda ialah "+code+" (sah selama "+CODE_MINUTES+" minit). Abaikan e-mel ini jika anda tidak memintanya.\n\n"
   + "— 404 Food Not Found (WIX1002 student project, Universiti Malaya)\n";
 }

 /** 26005281 → 2600**** (logs and responses never show the whole ID next to a code). */
 static String maskId(String id) { return id.substring(0, 4)+"****"; }
 private String maskEmail(String id) { return maskId(id)+"@"+emailDomain; }

 /** The signed-in student for an "Authorization: Bearer ..." header, else 401 AUTH_REQUIRED. */
 public synchronized String requireUser(String authorizationHeader) {
  int t = findToken(authorizationHeader);
  if(t<0) throw new AuthException("Please sign in with your student ID and PIN");
  refuseIfSuspended(tokenUsers[t]);
  return tokenUsers[t];
 }

 /** Same as requireUser but null when the header is absent/invalid/expired. */
 public synchronized String optionalUser(String authorizationHeader) {
  int t = findToken(authorizationHeader);
  if(t<0) return null;
  java.time.LocalDateTime until = desk==null ? null : desk.activeUntil(tokenUsers[t], ModerationDesk.SUSPEND);
  return until!=null ? null : tokenUsers[t];
 }

 public synchronized void logout(String authorizationHeader) {
  int t = findToken(authorizationHeader);
  if(t<0) throw new AuthException("Please sign in with your student ID and PIN");
  removeToken(t);
  saveTokens();
 }

 /** #1 the acting user is the token's user; a different userId in the body/param → 403 NOT_YOU. */
 public static void requireSameUser(String actingUser, String claimedUserId) {
  if(claimedUserId!=null && !claimedUserId.isBlank() && !claimedUserId.trim().equals(actingUser))
   throw new ForbiddenException("NOT_YOU", "You can only act as yourself");
 }

 // ---------- helpers ----------
 private static String checkId(String studentId) {
  String id = studentId==null ? "" : studentId.trim();
  if(!CarpoolManager.isStudentId(id)) throw new IllegalArgumentException("Student ID must be 8 digits, e.g. 26005281");
  return id;
 }
 private static String checkPin(String pin) {
  String p = pin==null ? "" : pin.trim();
  if(!p.matches("^\\d{6}$")) throw new IllegalArgumentException("PIN must be 6 digits");
  return p;
 }
 /** Common PINs that are not caught by the pattern rules below. */
 private static final String[] COMMON_PINS = {"112233", "123321", "147258", "159753", "147369", "102030", "121314"};

 /**
  * A PIN being SET (sign-up, Forgot PIN, Change PIN): 6 digits and not easy to guess.
  * Sign-in still accepts an older weak PIN, so nobody is locked out by this rule.
  * Precondition: studentId is the 8-digit ID the PIN is for. Postcondition: returns the trimmed PIN or throws WEAK_PIN (400).
  */
 static String checkNewPin(String pin, String studentId) {
  String p = checkPin(pin);
  String why = weakPinReason(p, studentId);
  if(why!=null) throw new CarpoolException("WEAK_PIN", why+". Pick 6 digits that don't follow a pattern");
  return p;
 }

 /** Why a 6-digit PIN is easy to guess, or null when it's fine. */
 static String weakPinReason(String p, String studentId) {
  boolean same = true, up = true, down = true;
  for(int i=1;i<p.length();i++) {
   int step = p.charAt(i)-p.charAt(i-1);
   if(step!=0) same = false;
   if(step!=1) up = false;
   if(step!=-1) down = false;
  }
  if(same) return "All 6 digits are the same, so it's one of the first PINs people try";
  if(up || down) return "Those digits count straight "+(up ? "up" : "down")+", so it's one of the first PINs people try";
  if(p.substring(0,2).equals(p.substring(2,4)) && p.substring(2,4).equals(p.substring(4)))
   return "It repeats "+p.substring(0,2)+" three times, which is easy to guess";
  if(p.substring(0,3).equals(p.substring(3)))
   return "It repeats "+p.substring(0,3)+" twice, which is easy to guess";
  if(studentId!=null && studentId.contains(p))
   return "It's part of your student ID, and other people can know your ID";
  for(int i=0;i<COMMON_PINS.length;i++)
   if(COMMON_PINS[i].equals(p)) return "It's one of the most common PINs";
  return null;
 }

 private static String checkCode(String code) {
  String c = code==null ? "" : code.trim();
  if(!c.matches("^\\d{6}$")) throw new IllegalArgumentException("The code is the 6 digits from the email");
  return c;
 }
 private static String checkPurpose(String purpose) {
  String p = purpose==null ? "" : purpose.trim().toLowerCase();
  if(!p.equals(PURPOSE_REGISTER) && !p.equals(PURPOSE_RESET)) throw new IllegalArgumentException("purpose must be \"register\" or \"reset\"");
  return p;
 }
 /** Constant-time comparison of two hex hashes (no early exit that could leak how many characters matched). */
 private static boolean sameHash(String a, String b) {
  return a!=null && b!=null && MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
 }

 private String issueToken(String id, LocalDateTime now) {
  refuseIfSuspended(id); // also covers register and PIN reset
  if(tokenCount>=MAX_TOKENS) { compactTokens(now); if(tokenCount>=MAX_TOKENS) { removeToken(0); } } // oldest goes
  String token = randomHex(32);
  tokenHashes[tokenCount]=sha256(token); tokenUsers[tokenCount]=id; tokenExpiry[tokenCount]=TimeUtil.stamp(now.plusDays(tokenDays));
  FileStore.appendLine(tokensFile, FileStore.joinFields(tokenHashes[tokenCount], id, tokenExpiry[tokenCount]));
  tokenCount++;
  return token;
 }

 private int findToken(String header) {
  if(header==null) return -1;
  String h = header.trim();
  if(h.length()<8 || !h.substring(0,7).equalsIgnoreCase("Bearer ")) return -1;
  String token = h.substring(7).trim();
  if(!token.matches("^[0-9a-fA-F]{64}$")) return -1;
  String hash = sha256(token.toLowerCase());
  LocalDateTime now = TimeUtil.now();
  for(int i=0;i<tokenCount;i++) if(tokenHashes[i].equals(hash)) {
   LocalDateTime exp = TimeUtil.parseOrNull(tokenExpiry[i]);
   return exp!=null && exp.isAfter(now) ? i : -1;
  }
  return -1;
 }

 private void compactTokens(LocalDateTime now) {
  int n=0;
  for(int i=0;i<tokenCount;i++) {
   LocalDateTime exp = TimeUtil.parseOrNull(tokenExpiry[i]);
   if(exp!=null && exp.isAfter(now)) { tokenHashes[n]=tokenHashes[i]; tokenUsers[n]=tokenUsers[i]; tokenExpiry[n]=tokenExpiry[i]; n++; }
  }
  tokenCount=n;
  saveTokens();
 }

 private void removeToken(int t) {
  for(int i=t;i<tokenCount-1;i++) { tokenHashes[i]=tokenHashes[i+1]; tokenUsers[i]=tokenUsers[i+1]; tokenExpiry[i]=tokenExpiry[i+1]; }
  tokenCount--;
 }

 /** Full rewrite of user_pins.txt (after a PIN reset). */
 private void saveUsers() {
  String[] lines = new String[userCount];
  for(int i=0;i<userCount;i++) lines[i]=userLine(i);
  FileStore.writeLines(usersFile, lines);
 }

 private void saveTokens() {
  String[] lines = new String[tokenCount];
  for(int i=0;i<tokenCount;i++) lines[i]=FileStore.joinFields(tokenHashes[i], tokenUsers[i], tokenExpiry[i]);
  FileStore.writeLines(tokensFile, lines);
 }

 private int findUser(String id) {
  for(int i=0;i<userCount;i++) if(userIds[i].equals(id)) return i;
  return -1;
 }

 private static String randomHex(int bytes) {
  byte[] b = new byte[bytes];
  RANDOM.nextBytes(b);
  return hex(b);
 }

 static String sha256(String s) {
  try { return hex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))); }
  catch(NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
 }

 private static String hex(byte[] b) {
  StringBuilder sb = new StringBuilder(b.length*2);
  for(byte x:b) sb.append(String.format("%02x", x));
  return sb.toString();
 }
}
