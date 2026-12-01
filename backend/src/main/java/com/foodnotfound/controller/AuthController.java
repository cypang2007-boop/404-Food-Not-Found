package com.foodnotfound.controller;
import com.foodnotfound.service.AuthManager;
import org.springframework.web.bind.annotation.*;

/**
 * #1 student ID + PIN sign-in (contract §1).
 * #18 accounts are created / PINs reset only with a 6-digit code emailed to <studentId>@siswa.um.edu.my:
 *   POST /request-code {studentId, purpose:"register"|"reset"} → {sentTo (masked), expiresInMinutes, delivery}
 *   POST /register     {studentId, code, pin}                 → {studentId, token, created:true}
 *   POST /reset-pin    {studentId, code, pin}                 → {studentId, token, created:false} (old tokens revoked)
 * Errors come out of ApiExceptionHandler as {"error","code"}.
 */
@RestController @RequestMapping("/api/auth")
public class AuthController {
 private final AuthManager auth;
 public AuthController(AuthManager auth) { this.auth = auth; }

 public record LoginBody(String studentId, String pin) {}
 public record CodeRequestBody(String studentId, String purpose) {}
 public record CodeBody(String studentId, String code, String pin, String displayName) {}
 public record Ok(boolean ok) {}
 public record Me(String studentId, String displayName) {}
 public record ProfileBody(String displayName) {}
 public record ChangePinBody(String oldPin, String newPin) {}
 public record NameResult(String studentId, String displayName) {}

 @PostMapping("/login")
 public AuthManager.LoginResult login(@RequestBody LoginBody body) {
  return auth.login(body.studentId(), body.pin());
 }

 @PostMapping("/request-code")
 public AuthManager.CodeSent requestCode(@RequestBody CodeRequestBody body) {
  return auth.requestCode(body.studentId(), body.purpose());
 }

 @PostMapping("/register")
 public AuthManager.LoginResult register(@RequestBody CodeBody body) {
  return auth.register(body.studentId(), body.code(), body.pin(), body.displayName());
 }

 @PostMapping("/reset-pin")
 public AuthManager.LoginResult resetPin(@RequestBody CodeBody body) {
  return auth.resetPin(body.studentId(), body.code(), body.pin());
 }

 @PostMapping("/logout")
 public Ok logout(@RequestHeader(value="Authorization", required=false) String authHeader) {
  auth.logout(authHeader);
  return new Ok(true);
 }

 @GetMapping("/me")
 public Me me(@RequestHeader(value="Authorization", required=false) String authHeader) {
  String user = auth.requireUser(authHeader);
  return new Me(user, auth.displayNameOf(user));
 }

 // ---- profile: display name is voluntary, changeable right after signup, no email round-trip ----
 @PutMapping("/profile")
 public NameResult updateProfile(@RequestHeader(value="Authorization", required=false) String authHeader,
                                 @RequestBody ProfileBody body) {
  String user = auth.requireUser(authHeader);
  return new NameResult(user, auth.updateDisplayName(authHeader, body==null?null:body.displayName()));
 }

 // ---- voluntary PIN change with the old PIN; forgot-PIN (email code) stays at /reset-pin ----
 @PutMapping("/change-pin")
 public Ok changePin(@RequestHeader(value="Authorization", required=false) String authHeader,
                     @RequestBody ChangePinBody body) {
  if(body==null) throw new IllegalArgumentException("oldPin and newPin are required");
  auth.changePin(authHeader, body.oldPin(), body.newPin());
  return new Ok(true);
 }
}
