// settings.js — spec v3 points 5/6/9: the Settings dialog (profile fields, theme, PIN change).
// IC and contact are shown only to their owner here, never anywhere else in the app.
"use strict";

const THEME_KEY = "fnf_theme";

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
    $("st-avatar").value = v.avatar || "";
    $("st-theme").value = v.theme || localStorage.getItem(THEME_KEY) || "light";
  } catch (err) {
    say(st, err.message, "error");
  }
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
    avatar: $("st-avatar").value.trim(),
    theme: $("st-theme").value,
  };
  await withBusy($("settings-save"), "Saving…", async () => {
    try {
      await api("/auth/settings", { method: "PUT", body: { settings } });
      const name = $("st-name").value.trim();
      if (name) { try { await api("/auth/profile", { method: "PUT", body: { displayName: name } }); } catch (ignored) {} }
      applyTheme(settings.theme);
      say(st, "Saved. IC and contact stay visible only to you.", "ok");
      if (typeof renderShellAuth === "function") renderShellAuth();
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
  $("cp-old").value = ""; $("cp-new").value = "";
  dlg.showModal();
}
$("changepin-form").addEventListener("submit", async e => {
  e.preventDefault();
  const st = $("changepin-status");
  await withBusy($("changepin-save"), "…", async () => {
    try {
      await api("/auth/change-pin", { method: "PUT", body: { oldPin: $("cp-old").value, newPin: $("cp-new").value } });
      say(st, "PIN changed — other devices stay signed out until they sign in again.", "ok");
      $("cp-old").value = ""; $("cp-new").value = "";
    } catch (err) {
      say(st, err.message, "error");
    }
  });
});
