// auth.js — the single sign-in bar in the header (#79). Student ID (8 digits) + 6-digit PIN.
// #18 creating an account or resetting a forgotten PIN needs a 6-digit code emailed to <studentId>@siswa.um.edu.my.
"use strict";

const EMAIL_DOMAIN = "siswa.um.edu.my";
const RESEND_SECONDS = 60;
let codeMode = null;       // null = normal sign-in, "register" = create account, "reset" = forgot PIN
let resendTimer = null, resendLeft = 0;

function renderAuthBar(reason) {
 const user = currentUser();
 if (user) codeMode = null;
 $("signin-form").hidden = !!user || codeMode !== null;
 $("code-form").hidden = !!user || codeMode === null;
 $("signed-in").hidden = !user;
 $("signed-in-id").textContent = user || "";
 if (reason) say($("signin-status"), reason, "error");
 else if (!user) say($("signin-status"), "");
}

/** Show a success note in the header, cleared after 8 s (e2e fix: notes used to stay forever). */
function sayBriefly(message) {
 const statusNode = $("signin-status");
 say(statusNode, message, "ok");
 setTimeout(() => { if (statusNode.textContent === message) say(statusNode, ""); }, 8000);
}

// ---------- normal sign-in ----------
$("signin-form").addEventListener("submit", e => {
 e.preventDefault();
 const studentId = $("signin-id").value.trim();
 const pin = $("signin-pin").value.trim();
 const statusNode = $("signin-status");
 if (!/^\d{8}$/.test(studentId)) { say(statusNode, "Student ID must be 8 digits, e.g. 26005281.", "error"); $("signin-id").focus(); return; }
 if (!/^\d{6}$/.test(pin)) { say(statusNode, "PIN must be 6 digits.", "error"); $("signin-pin").focus(); return; }
 withBusy($("signin-btn"), "Signing in…", async () => {
  try {
   const r = await api("/auth/login", { method: "POST", body: { studentId, pin }, auth: false });
   $("signin-pin").value = "";
   setAuth(r.studentId || studentId, r.token);
   sayBriefly("Welcome back!");
  } catch (err) {
   if (err.code === "NOT_REGISTERED") {        // #18 no auto-register: offer the emailed-code flow
    $("signin-pin").value = "";
    openCodeFlow("register", "No account for " + studentId + " yet — create one with a code sent to your siswamail.");
   } else if (err.code === "LOCKED") {
    say(statusNode, err.message || "Too many wrong PINs — try again in 5 minutes.", "error");
   } else if (err.code === "WRONG_PIN") {
    say(statusNode, err.message, "error");
   } else say(statusNode, err.message, "error");
  }
 });
});

$("signout-btn").addEventListener("click", () => withBusy($("signout-btn"), "Signing out…", async () => {
 if (typeof stopNearbySharing === "function") await stopNearbySharing(true);
 try { await api("/auth/logout", { method: "POST", body: {} }); } catch (e) { /* signing out locally anyway */ }
 clearAuth(null);
 say($("signin-status"), "Signed out.", "ok");
 $("auth-open").focus();
}));

const accountDeleteDialog = $("account-delete-dialog");
function closeAccountDeleteDialog() {
 accountDeleteDialog.close();
 $("account-delete-form").reset();
 say($("account-delete-status"), "");
}
$("account-delete-btn").addEventListener("click", () => {
 if (typeof closeMeMenu === "function") closeMeMenu(false);
 $("account-delete-form").reset();
 say($("account-delete-status"), "");
 accountDeleteDialog.showModal();
 $("account-delete-pin").focus();
});
$("account-delete-close").addEventListener("click", closeAccountDeleteDialog);
$("account-delete-cancel").addEventListener("click", closeAccountDeleteDialog);
$("account-delete-dialog").addEventListener("close", () => {
 $("account-delete-form").reset();
 say($("account-delete-status"), "");
});
$("account-delete-form").addEventListener("submit", async event => {
 event.preventDefault();
 const pin = $("account-delete-pin").value.trim();
 if (!/^\d{6}$/.test(pin)) {
  say($("account-delete-status"), "Enter your current 6-digit PIN.", "error");
  $("account-delete-pin").focus();
  return;
 }
 if ($("account-delete-confirm").value.trim() !== "DELETE") {
  say($("account-delete-status"), "Type DELETE exactly to confirm account deletion.", "error");
  $("account-delete-confirm").focus();
  return;
 }
 const button = $("account-delete-submit");
 button.disabled = true;
 button.textContent = "Deleting…";
 try {
  await api("/auth/account", { method: "DELETE", body: { pin } });
  closeAccountDeleteDialog();
  clearAuth(null);
  sayBriefly("Account deleted. Shared ride history remains for other members.");
  $("auth-open").focus();
 } catch (err) {
  if (!currentUser()) {
   closeAccountDeleteDialog();
   $("auth-open").focus();
  } else say($("account-delete-status"), err.message, "error");
 } finally {
  button.disabled = false;
  button.textContent = "Delete my account";
 }
});

// ---------- #18 create account / forgot PIN ----------
$("create-account-link").addEventListener("click", () => openCodeFlow("register"));
$("forgot-pin-link").addEventListener("click", () => openCodeFlow("reset"));

/** Switch the header to the code flow. `note` (optional) explains why, e.g. after NOT_REGISTERED. */
function openCodeFlow(purpose, note) {
 codeMode = purpose;
 const register = purpose === "register";
 $("code-title").textContent = register ? "Create your account" : "Forgot your PIN?";
 $("code-submit-btn").textContent = register ? "Create account" : "Set new PIN";
 $("code-pin-label").textContent = register ? "Choose a 6-digit PIN" : "New 6-digit PIN";
 const typed = $("signin-id").value.trim();
 if (typed && !$("code-id").value) $("code-id").value = typed;
 $("code-input").value = ""; $("code-pin").value = ""; $("code-pin2").value = "";
 $("code-step2").hidden = true;
 say($("code-send-status"), "");
 say($("code-status"), note || "", note ? "info" : null);
 say($("signin-status"), "");
 updateEmailPreview();
 renderAuthBar(null);
 $("code-id").focus();
}

function closeCodeFlow() {
 codeMode = null;
 $("code-input").value = ""; $("code-pin").value = ""; $("code-pin2").value = "";
 if (/^\d{8}$/.test($("code-id").value.trim())) $("signin-id").value = $("code-id").value.trim();
 renderAuthBar(null);
}

function updateEmailPreview() {
 const id = $("code-id").value.trim();
 $("code-email").textContent = (/^\d{8}$/.test(id) ? id : "<your student ID>") + "@" + EMAIL_DOMAIN;
}
$("code-id").addEventListener("input", updateEmailPreview);

/** Resend button disabled with a visible countdown (the server also refuses codes within 60 s). */
function startResendCountdown(seconds) {
 clearInterval(resendTimer);
 resendLeft = Math.max(1, Math.min(seconds, RESEND_SECONDS));
 const btn = $("code-send-btn");
 const tick = () => {
  if (resendLeft <= 0) {
   clearInterval(resendTimer); resendTimer = null;
   btn.disabled = false; btn.textContent = $("code-step2").hidden ? "Send code" : "Resend code";
   return;
  }
  btn.disabled = true;
  btn.textContent = `Resend in ${resendLeft} s`;
  resendLeft--;
 };
 tick();
 resendTimer = setInterval(tick, 1000);
}

function signInInsteadButton() {
 return smallButton("Sign in instead", () => { closeCodeFlow(); $("signin-pin").focus(); });
}

$("code-send-btn").addEventListener("click", async () => {
 if (resendTimer) return;
 const studentId = $("code-id").value.trim();
 const sendStatus = $("code-send-status");
 if (!/^\d{8}$/.test(studentId)) { say(sendStatus, "Student ID must be 8 digits, e.g. 26005281.", "error"); $("code-id").focus(); return; }
 const purpose = codeMode;
 const wait = await withBusy($("code-send-btn"), "Sending…", async () => {
  try {
   const r = await api("/auth/request-code", { method: "POST", body: { studentId, purpose }, auth: false });
   $("code-step2").hidden = false;
   if (r.delivery === "server-log") {
    say(sendStatus, "Email isn't set up on this server yet — the code was written to the server console (demo mode).", "info");
   } else {
    say(sendStatus, `Code sent to ${r.sentTo}. It's valid for ${r.expiresInMinutes} minutes — check your inbox (and the spam folder).`, "ok");
   }
   say($("code-status"), "");
   $("code-input").focus();
   return RESEND_SECONDS;
  } catch (err) {
   if (err.code === "CODE_COOLDOWN") {
    say(sendStatus, err.message, "error");
    const m = /(\d+)\s*s\b/.exec(err.message || "");
    return m ? Number(m[1]) : RESEND_SECONDS;
   }
   if (err.code === "ALREADY_REGISTERED") say(sendStatus, err.message, "error", [signInInsteadButton(), smallButton("Forgot PIN?", () => openCodeFlow("reset"))]);
   else if (err.code === "NOT_REGISTERED") say(sendStatus, err.message, "error", [smallButton("Create account instead", () => openCodeFlow("register"))]);
   else if (err.code === "TOO_MANY_CODES") say(sendStatus, err.message, "error");
   else if (err.code === "EMAIL_FAILED") say(sendStatus, err.message || "Couldn't send the email right now — try again in a minute.", "error");
   else say(sendStatus, err.message, "error");
   return 0;
  }
 });
 // started after withBusy has restored the button, so the countdown label isn't overwritten
 if (wait) startResendCountdown(wait);
});

$("code-form").addEventListener("submit", e => {
 e.preventDefault();
 const statusNode = $("code-status");
 const studentId = $("code-id").value.trim();
 const code = $("code-input").value.trim();
 const pin = $("code-pin").value.trim(), pin2 = $("code-pin2").value.trim();
 if (!/^\d{8}$/.test(studentId)) { say(statusNode, "Student ID must be 8 digits, e.g. 26005281.", "error"); $("code-id").focus(); return; }
 if (!/^\d{6}$/.test(code)) { say(statusNode, "Type the 6-digit code from the email.", "error"); $("code-input").focus(); return; }
 if (!/^\d{6}$/.test(pin)) { say(statusNode, "PIN must be 6 digits.", "error"); $("code-pin").focus(); return; }
 if (pin !== pin2) { say(statusNode, "The two PINs don't match.", "error"); $("code-pin2").focus(); return; }
 const register = codeMode === "register";
 withBusy($("code-submit-btn"), register ? "Creating…" : "Saving…", async () => {
  try {
   const r = await api(register ? "/auth/register" : "/auth/reset-pin", {
    method: "POST", auth: false,
    body: register ? { studentId, code, pin, displayName: $("code-name").value.trim() } : { studentId, code, pin },
   });
   clearInterval(resendTimer); resendTimer = null;
   $("code-send-btn").disabled = false; $("code-send-btn").textContent = "Send code";
   $("signin-id").value = studentId;
   codeMode = null;
   $("code-input").value = ""; $("code-pin").value = ""; $("code-pin2").value = ""; $("code-name").value = "";
   setAuth(r.studentId || studentId, r.token);
   sayBriefly(register ? "Account created — you're signed in. Next time just use your student ID and PIN."
                       : "New PIN saved — you're signed in. Any other devices were signed out.");
  } catch (err) {
   if (err.code === "WRONG_CODE") { say(statusNode, err.message, "error"); $("code-input").select(); }
   else if (err.code === "CODE_EXPIRED") {
    $("code-input").value = "";
    say(statusNode, err.message, "error", [smallButton("Send a new code", () => $("code-send-btn").click())]);
   }
   else if (err.code === "ALREADY_REGISTERED") say(statusNode, err.message, "error", [signInInsteadButton()]);
   else if (err.code === "NOT_REGISTERED") say(statusNode, err.message, "error", [smallButton("Create account instead", () => openCodeFlow("register"))]);
   else say(statusNode, err.message, "error");
  }
 });
});

$("code-back-btn").addEventListener("click", closeCodeFlow);
$("code-form").addEventListener("keydown", e => { if (e.key === "Escape") { e.preventDefault(); closeCodeFlow(); $("signin-id").focus(); } });

document.addEventListener("fnf:auth", e => renderAuthBar(e.detail && e.detail.reason));

// On load: show the right state, then check the stored token is still valid (401 → api() clears it).
renderAuthBar(null);
if (getAuth()) api("/auth/me").catch(() => { /* network down: keep the token, calls will retry */ });
