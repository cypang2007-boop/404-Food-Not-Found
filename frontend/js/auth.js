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

// ---------- checks before anything is sent: say exactly what's wrong with which box ----------
/** "2600 5281" and "123-456" are fine: spaces and dashes from copying are dropped. */
const digitsOnly = v => String(v || "").replace(/[\s-]/g, "");
function idProblem(id) {
 if (!id) return "Type your student ID: 8 digits, e.g. 26005281.";
 if (/\D/.test(id)) return "A student ID is numbers only, e.g. 26005281 (no letters).";
 if (id.length !== 8) return `That's ${id.length} digit${id.length === 1 ? "" : "s"}. A student ID has 8, e.g. 26005281.`;
 return null;
}
function pinProblem(pin, what) {
 what = what || "your PIN";
 if (!pin) return `Type ${what}: 6 digits.`;
 if (/\D/.test(pin)) return "A PIN is numbers only.";
 if (pin.length !== 6) return `That's ${pin.length} digit${pin.length === 1 ? "" : "s"}. A PIN has 6.`;
 return null;
}
// same rules as AuthManager.weakPinReason on the server: only for a PIN being SET, never at sign-in
const COMMON_PINS = ["112233", "123321", "147258", "159753", "147369", "102030", "121314"];
function newPinProblem(pin, studentId) {
 const basic = pinProblem(pin, "a new PIN");
 if (basic) return basic;
 let same = true, up = true, down = true;
 for (let i = 1; i < pin.length; i++) {
  const step = pin.charCodeAt(i) - pin.charCodeAt(i - 1);
  if (step !== 0) same = false;
  if (step !== 1) up = false;
  if (step !== -1) down = false;
 }
 const tail = " Pick 6 digits that don't follow a pattern.";
 if (same) return "All 6 digits are the same, so it's one of the first PINs people try." + tail;
 if (up || down) return `Those digits count straight ${up ? "up" : "down"}, so it's one of the first PINs people try.` + tail;
 if (pin.slice(0, 2) === pin.slice(2, 4) && pin.slice(2, 4) === pin.slice(4)) return `It repeats ${pin.slice(0, 2)} three times, which is easy to guess.` + tail;
 if (pin.slice(0, 3) === pin.slice(3)) return `It repeats ${pin.slice(0, 3)} twice, which is easy to guess.` + tail;
 if (studentId && studentId.includes(pin)) return "It's part of your student ID, and other people can know your ID." + tail;
 if (COMMON_PINS.includes(pin)) return "It's one of the most common PINs." + tail;
 return null;
}
function codeProblem(code) {
 if (!code) return "Type the 6-digit code from the email.";
 if (/\D/.test(code)) return "The code is numbers only: the 6 digits in the email.";
 if (code.length !== 6) return `That's ${code.length} digit${code.length === 1 ? "" : "s"}. The code in the email has 6.`;
 return null;
}
/** Mark the box that's wrong (red outline until the user types), say why, and put the cursor there. */
function authProblem(statusNode, input, message, actions) {
 if (input) { input.setAttribute("aria-invalid", "true"); input.focus(); if (input.value && input.select) input.select(); }
 say(statusNode, message, "error", actions);
}

// ---------- sign-in paused after 5 wrong PINs: the button counts down instead of failing again ----------
let lockTimer = null;
function startLockCountdown(seconds) {
 clearInterval(lockTimer);
 let left = Math.max(1, Math.round(seconds));
 const btn = $("signin-btn");
 const tick = () => {
  if (left <= 0 || currentUser()) {
   clearInterval(lockTimer); lockTimer = null;
   btn.disabled = false; btn.textContent = "Sign in";
   return;
  }
  btn.disabled = true;
  btn.textContent = `Try again in ${Math.floor(left / 60)}:${String(left % 60).padStart(2, "0")}`;
  left--;
 };
 tick();
 lockTimer = setInterval(tick, 1000);
}
function forgotPinButton() { return smallButton("Forgot PIN?", () => openCodeFlow("reset")); }
// the pause is for one student ID: typing another one ends the countdown here (the server still checks)
$("signin-id").addEventListener("input", () => { if (lockTimer) { clearInterval(lockTimer); lockTimer = null; $("signin-btn").disabled = false; $("signin-btn").textContent = "Sign in"; } });

// ---------- normal sign-in ----------
$("signin-form").addEventListener("submit", async e => {
 e.preventDefault();
 if (lockTimer) return;
 const studentId = digitsOnly($("signin-id").value);
 const pin = digitsOnly($("signin-pin").value);
 const statusNode = $("signin-status");
 const idErr = idProblem(studentId);
 if (idErr) { authProblem(statusNode, $("signin-id"), idErr); return; }
 $("signin-id").value = studentId;
 const pinErr = pinProblem(pin);
 if (pinErr) { authProblem(statusNode, $("signin-pin"), pinErr, [forgotPinButton()]); return; }
 const wait = await withBusy($("signin-btn"), "Signing in…", async () => {
  try {
   const r = await api("/auth/login", { method: "POST", body: { studentId, pin }, auth: false });
   $("signin-pin").value = "";
   setAuth(r.studentId || studentId, r.token);
   sayBriefly("Welcome back!");
   return 0;
  } catch (err) {
   const body = err.body || {};
   if (err.code === "NOT_REGISTERED") {        // #18 no auto-register: offer the emailed-code flow
    $("signin-pin").value = "";
    openCodeFlow("register", `No account for ${studentId} yet. If that's your student ID, create your account below. A typo? Tap Back and fix it.`);
    return 0;
   }
   if (err.code === "WRONG_PIN") {
    $("signin-pin").value = "";
    authProblem(statusNode, $("signin-pin"), err.message, [forgotPinButton()]);
    return body.retryAfterSeconds || 0; // the 5th wrong PIN starts the pause
   }
   if (err.code === "LOCKED") {
    $("signin-pin").value = "";
    say(statusNode, err.message, "error", [forgotPinButton()]);
    return body.retryAfterSeconds || 300;
   }
   say(statusNode, err.message, "error");
   return 0;
  }
 });
 if (wait) startLockCountdown(wait); // after withBusy has put the button back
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
 const studentId = digitsOnly($("code-id").value);
 const sendStatus = $("code-send-status");
 const idErr = idProblem(studentId);
 if (idErr) { authProblem(sendStatus, $("code-id"), idErr); return; }
 $("code-id").value = studentId;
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
    $("code-step2").hidden = false; // the code already sent still works: let them type it
    return (err.body && err.body.retryAfterSeconds) || RESEND_SECONDS;
   }
   if (err.code === "ALREADY_REGISTERED") say(sendStatus, err.message, "error", [signInInsteadButton(), smallButton("Forgot PIN?", () => openCodeFlow("reset"))]);
   else if (err.code === "NOT_REGISTERED") say(sendStatus, err.message, "error", [smallButton("Create account instead", () => openCodeFlow("register"))]);
   else if (err.code === "TOO_MANY_CODES") { say(sendStatus, err.message, "error"); $("code-step2").hidden = false; }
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
 const studentId = digitsOnly($("code-id").value);
 const code = digitsOnly($("code-input").value);
 const pin = digitsOnly($("code-pin").value), pin2 = digitsOnly($("code-pin2").value);
 const idErr = idProblem(studentId), codeErr = codeProblem(code), pinErr = newPinProblem(pin, studentId);
 if (idErr) { authProblem(statusNode, $("code-id"), idErr); return; }
 if (codeErr) { authProblem(statusNode, $("code-input"), codeErr); return; }
 $("code-input").value = code;
 if (pinErr) { authProblem(statusNode, $("code-pin"), pinErr); return; }
 if (!pin2) { authProblem(statusNode, $("code-pin2"), "Type the same PIN again to confirm it."); return; }
 if (pin !== pin2) { $("code-pin2").value = ""; authProblem(statusNode, $("code-pin2"), "The two PINs don't match. Type the new PIN again."); return; }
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
   if (err.code === "WRONG_CODE") {
    if (err.body && err.body.triesLeft === 0) { // that code is gone: the only way on is a new one
     $("code-input").value = "";
     say(statusNode, err.message, "error", [smallButton("Send a new code", () => $("code-send-btn").click())]);
    } else authProblem(statusNode, $("code-input"), err.message);
   }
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
