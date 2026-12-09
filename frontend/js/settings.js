// settings.js — spec v3 points 5/6/9: the Settings dialog (profile fields, theme, PIN change).
// IC and contact are shown only to their owner here, never anywhere else in the app.
"use strict";

const THEME_KEY = "fnf_theme";
let avatarFileName = "";   // the uploaded avatar's file name (input field was removed from the form)

// ---------- theme (light/dark): applied immediately, saved with the settings ----------
function applyTheme(theme) {
  const t = theme === "dark" ? "dark" : "light";
  document.documentElement.dataset.theme = t;
  localStorage.setItem(THEME_KEY, t);
}
(function initTheme() {
  applyTheme(localStorage.getItem(THEME_KEY) || "light");
})();

// ---------- open / close ----------
function openSettings() {
  if (!currentUser()) { if (typeof openAuthPanel === "function") openAuthPanel(); return; }
  const dlg = $("settings-dialog");
  $("changepin-form").hidden = true;
  $("settings-form").hidden = false;
  dlg.showModal();
  loadSettings();
  // token might still be warming up right after sign-in (the 401 'Please sign in…' flash):
  // one retry after the auth event settles
  document.addEventListener("fnf:auth", function once() {
    document.removeEventListener("fnf:auth", once);
    if (currentUser() && !$("settings-dialog").hidden) loadSettings();
  });
}
function closeSettings() { $("settings-dialog").close(); }

document.addEventListener("click", e => {
  if (e.target.closest("#settings-btn")) { closeMenus(); openSettings(); }
  if (e.target.closest("#change-pin-btn")) { closeMenus(); openChangePin(); }
});
$("settings-close").addEventListener("click", closeSettings);
$("settings-cancel").addEventListener("click", closeSettings);
$("changepin-back").addEventListener("click", () => { $("changepin-form").hidden = true; $("settings-form").hidden = false; });

function closeMenus() {
  const mm = $("me-menu"); if (mm) mm.hidden = true;
  const mb = $("me-btn"); if (mb) mb.setAttribute("aria-expanded", "false");
}

// ---------- load ----------
async function loadSettings() {
  const st = $("settings-status");
  try {
    const s = await api("/auth/settings",) || {};
    $("st-id").value = s.studentId || "";
    $("st-name").value = s.displayName || "";
    const v = s.settings || {};
    $("st-faculty").value = v.faculty || "";
    $("st-course").value = v.course || "";
    $("st-residence").value = v.residence || "";
    $("st-hasCar").value = v.hasCar || "";
    updateCarBlock();
    $("st-carModel").value = v.carModel || "";
    $("st-carPlate").value = v.carPlate || "";
    $("st-carShare").checked = v.carShare === "yes";
    $("st-contact").value = v.contact || "";
    $("st-ic").value = v.ic || "";
    $("st-email").value = v.email || (s.studentId ? s.studentId + "@siswa.um.edu.my" : "");
    avatarFileName = v.avatar || "";
    $("st-personalise").checked = v.personalise !== "no"; // on unless switched off
    $("st-searchable").checked = v.searchable !== "no";   // Social search: found unless switched off
    // Trips: device settings, on unless switched off
    const dev = k => { try { return localStorage.getItem(k); } catch { return null; } };
    $("st-trip-notify").checked = dev("fnf.trip.notify") !== "off";
    $("st-trip-voice").checked = dev("fnf.voice") !== "off";
    $("st-trip-location").checked = dev("fnf.trip.location") !== "off";
    $("st-theme").value = v.theme || localStorage.getItem(THEME_KEY) || "light";
    $("st-dynamic").checked = localStorage.getItem("fnf_dynamic_greetings") !== "off";
  } catch (err) {
    say(st, err.message, "error");
  }
  loadAvatarPreview();
}

// has-car gates the plate/model block
function updateCarBlock() {
  $("st-car-block").hidden = $("st-hasCar").value !== "yes";
}
$("st-hasCar").addEventListener("change", updateCarBlock);
$("st-theme").addEventListener("change", () => applyTheme($("st-theme").value)); // live preview

// ---------- save ----------
$("settings-form").addEventListener("submit", async e => {
  e.preventDefault();
  const st = $("settings-status");
  const settings = {
    faculty: $("st-faculty").value.trim(),
    course: $("st-course").value.trim(),
    residence: $("st-residence").value,
    hasCar: $("st-hasCar").value,
    carModel: $("st-carModel").value.trim(),
    carPlate: $("st-carPlate").value.trim(),
    carShare: $("st-carShare").checked ? "yes" : "no",
    contact: $("st-contact").value.trim(),
    ic: $("st-ic").value.trim(),
    email: $("st-email").value.trim(),
    avatar: avatarFileName,
    theme: $("st-theme").value,
    personalise: $("st-personalise").checked ? "yes" : "no",
    searchable: $("st-searchable").checked ? "yes" : "no",
  };
  await withBusy($("settings-save"), "Saving…", async () => {
    try {
      await api("/auth/settings", { method: "PUT", body: { settings } });
      const name = $("st-name").value.trim();
      let profileError = null;
      if (name) {
        try { await api("/auth/profile", { method: "PUT", body: { displayName: name } }); }
        catch (err) { profileError = err; }
      }
      applyTheme(settings.theme);
      localStorage.setItem("fnf_dynamic_greetings", $("st-dynamic").checked ? "on" : "off");
      // Trips (this device): off is remembered; on goes back to the default
      const keep = (k, on) => on ? localStorage.removeItem(k) : localStorage.setItem(k, "off");
      keep("fnf.trip.notify", $("st-trip-notify").checked);
      keep("fnf.voice", $("st-trip-voice").checked);
      keep("fnf.trip.location", $("st-trip-location").checked);
      // alerts on: ask the browser now (this tap counts as permission to ask)
      if ($("st-trip-notify").checked && "Notification" in window && Notification.permission === "default") Notification.requestPermission().catch(() => {});
      if (typeof renderShellAuth === "function") renderShellAuth();
      if (profileError) {
        say(st, `Settings saved, but the display name could not be updated: ${profileError.message}`, "error");
        return;
      }
      say(st, "Saved. IC and contact stay visible only to you.", "ok");
      document.dispatchEvent(new CustomEvent("fnf:profile-updated", { detail: { studentId: currentUser() } }));
    } catch (err) {
      say(st, err.message, "error");
    }
  });
});

// ---------- voluntary PIN change ----------
function openChangePin() {
  if (!currentUser()) { if (typeof openAuthPanel === "function") openAuthPanel(); return; }
  const dlg = $("settings-dialog");
  $("settings-form").hidden = true;
  $("changepin-form").hidden = false;
  $("cp-old").value = ""; $("cp-new").value = ""; $("cp-new2").value = "";
  say($("changepin-status"), "");
  dlg.showModal();
  $("cp-old").focus();
}
$("changepin-form").addEventListener("submit", async e => {
  e.preventDefault();
  const st = $("changepin-status");
  const oldPin = digitsOnly($("cp-old").value), newPin = digitsOnly($("cp-new").value), again = digitsOnly($("cp-new2").value);
  // say which box is wrong before asking the server (helpers from auth.js)
  const oldErr = pinProblem(oldPin, "your current PIN"), newErr = newPinProblem(newPin, currentUser());
  if (oldErr) { authProblem(st, $("cp-old"), oldErr); return; }
  if (newErr) { authProblem(st, $("cp-new"), newErr); return; }
  if (newPin === oldPin) { authProblem(st, $("cp-new"), "Your new PIN is the same as your current one. Pick a different 6 digits."); return; }
  if (!again) { authProblem(st, $("cp-new2"), "Type the new PIN again to confirm it."); return; }
  if (again !== newPin) { $("cp-new2").value = ""; authProblem(st, $("cp-new2"), "The two new PINs don't match. Type the new PIN again."); return; }
  await withBusy($("changepin-save"), "Changing…", async () => {
    try {
      await api("/auth/change-pin", { method: "PUT", body: { oldPin, newPin } });
      say(st, "PIN changed. Use the new one next time; other devices were signed out.", "ok");
      $("cp-old").value = ""; $("cp-new").value = ""; $("cp-new2").value = "";
    } catch (err) {
      if (err.code === "WRONG_PIN") { $("cp-old").value = ""; authProblem(st, $("cp-old"), err.message); }
      else if (err.code === "LOCKED") say(st, err.message.replace("use Forgot PIN", "sign out and use Forgot PIN"), "error");
      else say(st, err.message, "error");
    }
  });
});


// ---------- avatar image upload (spec v3 #1): real photos, live preview ----------
$("st-avatar-file").addEventListener("change", async e => {
  const file = e.target.files && e.target.files[0];
  const st = $("st-avatar-status");
  if (!file) return;
  if (file.size > 2 * 1024 * 1024) { say(st, "Image must be under 2 MB.", "error"); return; }
  // live preview from the local file before upload
  const url = URL.createObjectURL(file);
  const img = document.createElement("img");
  img.src = url; img.alt = ""; img.className = "avatar-img";
  $("st-avatar-img").replaceChildren(img);
  try {
    const form = new FormData();
    form.append("file", file);
    const r = await api("/auth/avatar", { method: "POST", body: form });
    const savedAvatar = r && r.avatar;
    if (!isAvatarFileOf(currentUser(), savedAvatar)) {
      throw new Error("The server did not return a valid avatar filename.");
    }
    avatarFileName = savedAvatar;
    img.src = API + "/avatars/" + encodeURIComponent(avatarFileName) + "?v=" + Date.now();
    say(st, "Avatar saved.", "ok");
    if (typeof renderShellAuth === "function") renderShellAuth();
    document.dispatchEvent(new CustomEvent("fnf:profile-updated", { detail: { studentId: currentUser() } }));
  } catch (err) {
    say(st, err.message, "error");
    $("st-avatar-img").replaceChildren();
    $("st-avatar-file").value = "";
  } finally { URL.revokeObjectURL(url); }
});

// preview of an existing uploaded avatar when settings open
async function loadAvatarPreview() {
  try {
    const s = await api("/auth/settings", {}) || {};
    const file = (s.settings || {}).avatar || "";
    const holder = $("st-avatar-img");
    if (isAvatarFileOf(currentUser(), file)) {
      const img = document.createElement("img");
      img.src = API + "/avatars/" + encodeURIComponent(file) + "?v=" + Date.now(); img.alt = ""; img.className = "avatar-img";
      holder.replaceChildren(img);
    } else { holder.textContent = (s.settings || {}).avatar || ""; }
  } catch (err) { /* ignore */ }
}
