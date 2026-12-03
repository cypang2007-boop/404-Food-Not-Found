// shell.js — the app shell: one view at a time (Food · Rides · Plan · My tastes), the sign-in
// popover in the top bar, a small toast for header messages, and shared avatar helpers.
"use strict";

const VIEWS = ["food", "rides", "plan", "tastes", "social", "saved"];
const VIEW_ALIASES = { discover: "food", transport: "food", carpool: "rides", preferences: "tastes", explore: "food", home: "food", transit: "plan", "ride-tools": "rides" };
let currentView = null;

/** Show one section. opts.focus moves keyboard focus to its heading (used for tab clicks). */
function showView(name, opts) {
 name = VIEW_ALIASES[name] || name;
 if (!VIEWS.includes(name)) name = "rides";
 const changed = currentView !== name;
 currentView = name;
 document.querySelectorAll("[data-view-panel]").forEach(p => { p.hidden = p.dataset.viewPanel !== name; });
 document.querySelectorAll("[data-view]").forEach(t => {
  if (t.dataset.view === name) t.setAttribute("aria-current", "page"); else t.removeAttribute("aria-current");
 });
 store.set("fnf_view", name);
 if (location.hash !== "#" + name) { try { history.replaceState(null, "", "#" + name); } catch (e) { /* file:// */ } }
 if (changed) window.scrollTo(0, 0);
 if (opts && opts.focus) { const h = $(name + "-head"); if (h) h.focus({ preventScroll: true }); }
 if (changed) document.dispatchEvent(new CustomEvent("fnf:view", { detail: { view: name } }));
}
function viewIsVisible(name) { return currentView === name && !document.hidden; }

document.querySelectorAll("[data-view]").forEach(t => t.addEventListener("click", e => {
 e.preventDefault();
 showView(t.dataset.view, { focus: true });
}));
document.querySelector(".brand").addEventListener("click", e => { e.preventDefault(); showView("rides", { focus: true }); });
window.addEventListener("hashchange", () => showView(location.hash.slice(1)));

// ---------- sign-in popover ----------
function authPanelOpen() { return !$("auth-pop").hidden; }
/** Open the sign-in panel (used by requireSignIn and every "Sign in" button). */
function openAuthPanel() {
 if (currentUser()) return;
 $("auth-pop").hidden = false;
 $("auth-open").setAttribute("aria-expanded", "true");
 const target = !$("code-form").hidden ? $("code-id") : /^\d{8}$/.test($("signin-id").value) ? $("signin-pin") : $("signin-id");
 setTimeout(() => target.focus(), 0);
}
function closeAuthPanel(restoreFocus) {
 if (!authPanelOpen()) return;
 $("auth-pop").hidden = true;
 $("auth-open").setAttribute("aria-expanded", "false");
 if (restoreFocus && !currentUser()) $("auth-open").focus();
}
$("auth-open").addEventListener("click", () => authPanelOpen() ? closeAuthPanel(true) : openAuthPanel());
$("auth-close").addEventListener("click", () => closeAuthPanel(true));
const welcomeBtn = $("welcome-signin"); if (welcomeBtn) welcomeBtn.addEventListener("click", openAuthPanel);
$("auth-pop").addEventListener("keydown", e => {
 // auth.js uses Esc inside the code form to go back to sign-in (it calls preventDefault)
 if (e.key === "Escape" && !e.defaultPrevented) { e.preventDefault(); closeAuthPanel(true); }
});
document.addEventListener("pointerdown", e => {
 if (authPanelOpen() && !e.target.closest("#auth-pop, #auth-open, .status")) closeAuthPanel(false);
});

function renderShellAuth() {
 const user = currentUser();
 $("auth-open").hidden = !!user;
 const welcomeStrip = $("welcome-strip"); if (welcomeStrip) welcomeStrip.hidden = !!user;
 const av = $("me-avatar");
 if (user) { av.textContent = initialsFor(user); av.style.background = avatarColour(user); fetchMyProfile(); }
 $("me-menu-id").textContent = user || "";
 document.documentElement.classList.toggle("is-signed-in", !!user);
 if (!user) { closeMeMenu(false); $("signed-in-id").textContent = ""; }
}

/** Spec v3 #4: the sidebar account chip shows display name + uploaded avatar image, not the raw ID. */
async function fetchMyProfile() {
 try {
  const me = await api("/auth/me", {}) || {};
  const name = me.displayName || "";
  $("signed-in-id").textContent = name || me.studentId || "";
  $("me-menu-id").textContent = name ? name + " (" + me.studentId + ")" : (me.studentId || "");
  // image FIRST (when uploaded it wins), initials only as the fallback
  let placed = false;
  try {
   const s = await api("/auth/settings", {}) || {};
   const file = (s.settings || {}).avatar || "";
   const m = file.match(/^(\d{8})\.(jpg|png|webp|gif)$/);
   if (m && m[1] === me.studentId) {
    const img = document.createElement("img");
    img.src = API + "/avatars/" + file + "?v=" + Date.now(); img.alt = ""; img.className = "avatar-img";
    const holder = $("me-avatar");
    holder.replaceChildren(img); holder.style.background = "none";
    placed = true;
   }
  } catch (e) { /* settings need auth; fall back to initials */ }
  if (!placed) {
   const label = name || me.studentId || "";
   $("me-avatar").textContent = label.trim().split(/\s+/).map(w => w[0]).slice(0, 2).join("").toUpperCase() || label.slice(-2);
   $("me-avatar").style.background = avatarColour(me.studentId || "x");
  }
 } catch (err) { /* signed out mid-flight; ignore */ }
}

// ---------- account menu (avatar → "Signed in as …" + Sign out); keeps the phone header to logo + avatar ----------
function meMenuOpen() { return !$("me-menu").hidden; }
// keep the account popover beside the sidebar, whether collapsed or not
function syncMeMenuPosition(){
  const menu = $("me-menu"); if(!menu) return;
  menu.classList.toggle("near-collapsed", $("sidebar") && $("sidebar").classList.contains("collapsed"));
}
function openMeMenu() { syncMeMenuPosition(); $("me-menu").hidden = false; $("me-btn").setAttribute("aria-expanded", "true"); $("signout-btn").focus(); }
function closeMeMenu(restoreFocus) {
 if (!meMenuOpen()) return;
 $("me-menu").hidden = true;
 $("me-btn").setAttribute("aria-expanded", "false");
 if (restoreFocus) $("me-btn").focus();
}
$("me-btn").addEventListener("click", () => meMenuOpen() ? closeMeMenu(true) : openMeMenu());
$("signed-in").addEventListener("keydown", e => { if (e.key === "Escape" && meMenuOpen()) { e.preventDefault(); closeMeMenu(true); } });
document.addEventListener("pointerdown", e => { if (meMenuOpen() && !e.target.closest("#signed-in")) closeMeMenu(false); });
document.addEventListener("fnf:auth", e => {
 const lost = document.activeElement === document.body || $("auth-pop").contains(document.activeElement);
 renderShellAuth();
 if (currentUser()) {
  closeAuthPanel(false);
  if (lost) setTimeout(() => $("me-btn").focus(), 0); // after auth.js shows the account button; signed in from the popover: keep keyboard users in the header, not on <body>
 }
 else if (e.detail && e.detail.reason) {
  if (e.detail.lastId && !$("signin-id").value) $("signin-id").value = e.detail.lastId; // expired: only the PIN to type
  openAuthPanel();
 }
});

// ---------- header toast: sign-in status messages shown while the popover is closed ----------
let toastTimer = null;
function toast(message) {
 const t = $("auth-toast");
 clearTimeout(toastTimer);
 t.textContent = message;
 t.hidden = !message;
 if (message) toastTimer = setTimeout(() => { t.hidden = true; }, 5000);
}
new MutationObserver(() => {
 const msg = $("signin-status").textContent.trim();
 if (msg && !authPanelOpen()) toast(msg);
}).observe($("signin-status"), { childList: true, subtree: true, characterData: true });

// ---------- avatars: student IDs are digits, so the "initials" are the last two digits ----------
const AVATAR_COLOURS = ["#d7ebe9", "#f3e1cf", "#dfe6f3", "#ece0f0", "#e3eed8", "#f2dede", "#e8e4d4", "#d9e8f0"];
function initialsFor(id) { const s = String(id || "?"); return s.length > 2 ? s.slice(-2) : s; }
function avatarColour(id) {
 let h = 0;
 for (const ch of String(id || "")) h = (h * 31 + ch.charCodeAt(0)) >>> 0;
 return AVATAR_COLOURS[h % AVATAR_COLOURS.length];
}
/** A round avatar for a student ID; opts {creator, me}. Title holds the full ID; the organiser gets a corner badge. */
function avatarNode(id, opts) {
 opts = opts || {};
 const a = el("span", "avatar" + (opts.me ? " is-me" : "") + (opts.creator ? " is-organiser" : "") + (opts.extraClass ? " " + opts.extraClass : ""), initialsFor(id));
 a.style.background = avatarColour(id);
 a.title = String(id) + (opts.me ? " (you)" : "") + (opts.creator ? " · organiser" : "");
 if (opts.creator) { const c = el("span", "avatar-badge", "★"); c.setAttribute("aria-hidden", "true"); a.append(c); }
 return a;
}

// ---------- start ----------
renderShellAuth();
showView(location.hash.slice(1) || store.get("fnf_view", "rides"));
document.documentElement.classList.add("js-ready"); // from here the [hidden] attributes decide which view shows


// ---------- spec v3 #4: collapsible sidebar ----------
(function(){
  const sidebar = $("sidebar"), collapseBtn = $("sidebar-collapse"), openBtn = $("sidebar-open");
  const KEY = "fnf_sidebar_collapsed";
  function setCollapsed(collapsed, persist){
    sidebar.classList.toggle("collapsed", collapsed);
    sidebar.classList.remove("mobile-open");
    if(openBtn) openBtn.hidden = !collapsed;
    if(collapseBtn) collapseBtn.setAttribute("aria-expanded", String(!collapsed));
    if(persist) localStorage.setItem(KEY, String(collapsed));
  }
  if(localStorage.getItem(KEY) === "true") setCollapsed(true, false);
  if(collapseBtn) collapseBtn.addEventListener("click", () => { setCollapsed(!sidebar.classList.contains("collapsed"), true); if(typeof syncMeMenuPosition === "function") syncMeMenuPosition(); });
  if(openBtn) openBtn.addEventListener("click", () => { sidebar.classList.remove("collapsed"); sidebar.classList.add("mobile-open"); if(openBtn) openBtn.hidden = false; });
  // clicking a nav item on phone closes the drawer
  sidebar.querySelectorAll(".side-nav .tab").forEach(t => t.addEventListener("click", () => {
    if(window.matchMedia("(max-width:860px)").matches) sidebar.classList.remove("mobile-open");
  }));
  // clicking outside closes the mobile drawer
  document.addEventListener("pointerdown", e => {
    if(window.matchMedia("(max-width:860px)").matches && sidebar.classList.contains("mobile-open")
       && !e.target.closest("#sidebar, #sidebar-open")) sidebar.classList.remove("mobile-open");
  });
})();
