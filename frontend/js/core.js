// core.js — shared helpers used by every other script. Loaded right after config.js.
"use strict";

const API = window.APP_CONFIG.API_BASE_URL;
const $ = id => document.getElementById(id);

/** Build a DOM node. Text always goes through textContent (never innerHTML). */
function el(tag, className, text) {
 const e = document.createElement(tag);
 if (className) e.className = className;
 if (text != null) e.textContent = text;
 return e;
}

/** localStorage that never throws (private windows, full storage, blocked site data). */
const store = {
 get(key, fallback) {
  try { const raw = localStorage.getItem(key); return raw == null ? fallback : JSON.parse(raw); }
  catch (e) { return fallback; }
 },
 set(key, value) { try { localStorage.setItem(key, JSON.stringify(value)); } catch (e) { /* ignore */ } },
 remove(key) { try { localStorage.removeItem(key); } catch (e) { /* ignore */ } }
};

// ---------- auth state (#79, contract §6: fnf_auth = {studentId, token}) ----------
const AUTH_KEY = "food404-session";
function getAuth() {
 let a;
 try { a = JSON.parse(sessionStorage.getItem(AUTH_KEY)); } catch { return null; }
 return a && /^\d{8}$/.test(a.studentId || "") && typeof a.token === "string" && a.token ? a : null;
}
function currentUser() { const a = getAuth(); return a ? a.studentId : null; }
// an avatar file of this student: "<id>-<16 hex>.<ext>" (unguessable, AvatarController) or the old "<id>.<ext>"
function isAvatarFileOf(id, name) {
 return typeof name === "string" && /^\d{8}$/.test(String(id)) && new RegExp("^" + id + "(?:-[0-9a-f]{16})?\\.(?:jpg|png|webp|gif)$").test(name);
}
function setAuth(studentId, token) {
 sessionStorage.setItem(AUTH_KEY, JSON.stringify({ studentId, token }));
 document.dispatchEvent(new CustomEvent("fnf:auth", { detail: { studentId, reason: null } }));
}
/** Forget the token. `reason` (e.g. "Your session expired — sign in again") is shown in the sign-in bar. */
function clearAuth(reason) {
 const had = getAuth();
 sessionStorage.removeItem(AUTH_KEY);
 if (had || reason) document.dispatchEvent(new CustomEvent("fnf:auth", { detail: { studentId: null, reason: reason || null, lastId: had ? had.studentId : null } }));
}

// ---------- API helper ----------
function friendlyStatus(status) {
 if (status === 0) return "Can't reach the server right now — check your connection and try again.";
 if (status === 401) return "Please sign in with your student ID and PIN";
 if (status === 403) return "You're not allowed to do that";
 if (status === 404) return "Not found";
 if (status === 429) return "Too many requests — slow down a little";
 if (status >= 500) return "Something went wrong on our side — please try again";
 return `Request failed (HTTP ${status})`;
}

/**
 * Call the backend. `path` starts with "/" (e.g. "/carpools/groups").
 * opts: {method, body (object → JSON, FormData → multipart), auth (default true: send the token when signed in)}.
 * Throws an Error carrying .status, .code and .body (the parsed {error, code, matches?, groupId?}).
 * Any 401 to a request that carried a token clears the stored auth (contract §6).
 */
async function api(path, opts = {}) {
 const headers = { "Accept": "application/json" };
 const init = { method: opts.method || "GET", headers };
 if (opts.body !== undefined) {
  if (typeof FormData !== "undefined" && opts.body instanceof FormData) init.body = opts.body;
  else { headers["Content-Type"] = "application/json"; init.body = JSON.stringify(opts.body); }
 }
 const auth = opts.auth === false ? null : getAuth();
 if (auth) headers["Authorization"] = "Bearer " + auth.token;
 let res;
 try { res = await fetch(API + path, init); }
 catch (e) { setOnline(false); throw apiError(0, "NETWORK", friendlyStatus(0), {}); }
 setOnline(true);
 const raw = await res.text();
 let data = null;
 if (raw) { try { data = JSON.parse(raw); } catch (e) { data = raw; } } // /assistant/reset may answer text/plain
 if (!res.ok) {
  const body = data && typeof data === "object" ? data : {};
  if (res.status === 401 && auth) clearAuth("Your session expired — sign in again.");
  if (res.status === 403 && body.code === "SUSPENDED" && auth) clearAuth(body.error); // an admin suspended this account
  throw apiError(res.status, body.code || null, body.error || friendlyStatus(res.status), body);
 }
 // You changed something (a review, a ride, a plan, a taste, a search): smart.js re-checks its prompts,
 // so one you've just done disappears. Not for the prompts' own calls, the assistant or merely opening a place.
 if (init.method !== "GET" && !/^\/(me\/nudge|assistant)/.test(path) && !(opts.body && opts.body.kind === "view"))
  document.dispatchEvent(new CustomEvent("fnf:changed", { detail: { path } }));
 return data;
}
// ---------- one connection banner instead of a red line in every section ----------
let serverReachable = true;
/** Called by api(): false after a network failure, true after any answer from the server. */
function setOnline(ok) {
 if (ok === serverReachable) return;
 serverReachable = ok;
 const banner = document.getElementById("net-banner");
 if (banner) banner.hidden = ok;
 document.dispatchEvent(new CustomEvent("fnf:online", { detail: { online: ok } }));
}
/** True while the last request couldn't reach the server (sections then keep their last data quietly). */
function isOffline() { return !serverReachable; }
$("net-retry").addEventListener("click", () => document.dispatchEvent(new CustomEvent("fnf:retry")));

// ---------- startup check: is the running server as new as this page? ----------
/** Must match HealthController.API_VERSION. Raise both when the page starts using a new endpoint or field. */
const REQUIRED_API_VERSION = 4;
/** Ask /health once; an older server (or one with no apiVersion) gets a clear "restart it" banner. */
async function checkServerVersion() {
 let health;
 try { health = await api("/health", { auth: false }); } catch (e) { return; } // unreachable: the net banner covers it
 const version = Number(health && health.apiVersion);
 const stale = !Number.isFinite(version) || version < REQUIRED_API_VERSION;
 const banner = document.getElementById("stale-banner");
 if (!banner) return;
 banner.hidden = !stale;
 if (stale) {
  const detail = banner.querySelector("[data-versions]");
  if (detail) detail.textContent = `Server API v${Number.isFinite(version) ? version : "1–2"}, this page needs v${REQUIRED_API_VERSION}.`;
 }
}
checkServerVersion();

function apiError(status, code, message, body) {
 const err = new Error(message);
 err.status = status; err.code = code; err.body = body || {};
 return err;
}

// ---------- inline status lines (#85) ----------
/**
 * Show a message in a small aria-live status element next to the thing that caused it.
 * kind: info|ok|error. `extra` = optional DOM nodes (e.g. a "Show my group" button) appended after the text.
 */
function say(node, message, kind, extra) {
 if (!node) return;
 node.replaceChildren();
 node.className = "status" + (kind ? " status-" + kind : "") + (node.dataset.extraClass ? " " + node.dataset.extraClass : "");
 if (message) node.append(message);
 (extra || []).forEach(n => node.append(" ", n));
}
function smallButton(label, onClick, className) {
 const b = el("button", className || "link-btn", label);
 b.type = "button";
 b.addEventListener("click", onClick);
 return b;
}
// ---------- chip groups: ONE tab stop each (WAI-ARIA roving tabindex) ----------
/**
 * kind "radio": a single-select filter — box role="radiogroup", chips role="radio" + aria-checked (the
 * caller sets aria-checked); the checked chip (else the first) is the group's tab stop.
 * kind "toolbar": action chips — box role="toolbar"; the chip focused last (else the first) is the tab stop.
 * Left/Right (Up/Down too for radios), Home and End move focus; Enter/Space activate (they are real buttons).
 * Safe to call again after re-rendering or after aria-checked changes.
 */
function rovingChips(box, kind, label) {
 if (!box) return;
 box.setAttribute("role", kind === "radio" ? "radiogroup" : "toolbar");
 if (label) box.setAttribute("aria-label", label);
 if (!box.dataset.roving) {
  box.dataset.roving = kind;
  box.addEventListener("keydown", onRovingKey);
  box.addEventListener("focusin", e => {
   const items = rovingItems(box);
   if (items.includes(e.target)) { box._rovingLast = e.target; items.forEach(b => { b.tabIndex = b === e.target ? 0 : -1; }); }
  });
  // leaving a radio group: the tab stop goes back to the checked chip
  box.addEventListener("focusout", e => { if (!box.contains(e.relatedTarget)) syncRoving(box); });
 }
 syncRoving(box);
}
function rovingItems(box) {
 return Array.from(box.querySelectorAll("button")).filter(b => !b.hidden && !b.disabled && b.closest("[data-roving]") === box);
}
function syncRoving(box) {
 if (!box || !box.dataset.roving) return;
 const items = rovingItems(box);
 let stop = box.dataset.roving === "radio"
  ? items.find(b => b.getAttribute("aria-checked") === "true")
  : items.find(b => b === box._rovingLast);
 if (!stop) stop = items[0];
 box.querySelectorAll("button").forEach(b => { if (b.closest("[data-roving]") === box) b.tabIndex = b === stop ? 0 : -1; });
}
function onRovingKey(e) {
 const box = e.currentTarget, items = rovingItems(box), i = items.indexOf(e.target);
 if (i < 0 || e.altKey || e.ctrlKey || e.metaKey) return;
 const upDown = box.dataset.roving === "radio" || box.getAttribute("aria-orientation") === "vertical"; // Up/Down move too
 let next = -1;
 if (e.key === "ArrowRight" || (upDown && e.key === "ArrowDown")) next = (i + 1) % items.length;
 else if (e.key === "ArrowLeft" || (upDown && e.key === "ArrowUp")) next = (i - 1 + items.length) % items.length;
 else if (e.key === "Home") next = 0;
 else if (e.key === "End") next = items.length - 1;
 if (next < 0) return;
 e.preventDefault();
 items[next].focus();
 items[next].scrollIntoView({ block: "nearest", inline: "nearest" }); // scrolling chip strips follow the focus
}

/** Make a per-card / per-form status element. */
function statusLine() {
 const p = el("p", "status");
 p.setAttribute("role", "status");
 p.setAttribute("aria-live", "polite");
 return p;
}

// ---------- busy buttons (#88) ----------
/** Disable `btn` and show `busyLabel` while `fn` runs; a second click while busy does nothing. */
async function withBusy(btn, busyLabel, fn) {
 if (btn && btn.dataset.busy === "1") return undefined;
 const original = btn ? btn.textContent : "";
 const hadFocus = !!btn && document.activeElement === btn; // disabling a focused button drops focus to <body>
 if (btn) { btn.dataset.busy = "1"; btn.disabled = true; btn.setAttribute("aria-busy", "true"); btn.textContent = busyLabel; }
 try { return await fn(); }
 finally {
  if (btn) { btn.dataset.busy = ""; btn.disabled = false; btn.removeAttribute("aria-busy"); btn.textContent = original; }
  if (hadFocus && btn.isConnected && !btn.closest("[hidden]") && (document.activeElement === document.body || !document.activeElement)) btn.focus({ preventScroll: true });
 }
}

/** Ask "sign in first" next to the action when signed out. Returns true when signed in. */
function requireSignIn(statusNode, what) {
 if (currentUser()) return true;
 say(statusNode, `Sign in with your student ID and PIN to ${what || "do this"}.`, "error",
  [smallButton("Sign in", () => openAuthPanel())]);
 if (typeof openAuthPanel === "function") openAuthPanel();
 return false;
}

// ---------- time (#35, #82, #83) ----------
const DOW = ["Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"];
const MON = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"];
const pad2 = n => String(n).padStart(2, "0");

/**
 * "Now" as Malaysia wall-clock time (the backend validates in Asia/Kuala_Lumpur), returned as a
 * Date whose LOCAL fields hold the KL wall clock, so all date arithmetic below is wall-clock maths.
 */
function nowKL() {
 try {
  const parts = new Intl.DateTimeFormat("en-GB", { timeZone: "Asia/Kuala_Lumpur", year: "numeric", month: "2-digit",
   day: "2-digit", hour: "2-digit", minute: "2-digit", second: "2-digit", hourCycle: "h23" }).formatToParts(new Date());
  const g = t => Number(parts.find(p => p.type === t).value);
  return new Date(g("year"), g("month") - 1, g("day"), g("hour") % 24, g("minute"), g("second"));
 } catch (e) { return new Date(); }
}
/** Date (wall clock) → "yyyy-MM-ddTHH:mm" for datetime-local inputs and the API. */
function toLocalInput(d) {
 return `${d.getFullYear()}-${pad2(d.getMonth() + 1)}-${pad2(d.getDate())}T${pad2(d.getHours())}:${pad2(d.getMinutes())}`;
}
/** "yyyy-MM-ddTHH:mm[:ss]" (server local time, no zone) → Date with those wall-clock fields, or null. */
function parseLocal(iso) {
 const m = /^(\d{4})-(\d{2})-(\d{2})[T ](\d{2}):(\d{2})(?::(\d{2}))?/.exec(iso || "");
 return m ? new Date(+m[1], +m[2] - 1, +m[3], +m[4], +m[5], +(m[6] || 0)) : null;
}
function clockLabel(d) {
 const h = d.getHours();
 return `${h % 12 || 12}:${pad2(d.getMinutes())} ${h >= 12 ? "pm" : "am"}`; // "10:30 pm" never splits across lines
}
/** #35 "Sun 29 Nov, 7:05 pm" */
function friendlyDateTime(iso) {
 const d = parseLocal(iso);
 return d ? `${DOW[d.getDay()]} ${d.getDate()} ${MON[d.getMonth()]}, ${clockLabel(d)}` : (iso || "");
}
/** #35 chat lines: "7:05 pm" today, otherwise "Sat 28 Nov, 7:05 pm". */
function chatTimeLabel(iso) {
 const d = parseLocal(iso);
 if (!d) return iso || "";
 const now = nowKL();
 return d.toDateString() === now.toDateString() ? clockLabel(d) : friendlyDateTime(iso);
}
/** "22:00" → "10:00 pm" */
function friendlyClock(hhmm) {
 const m = /^(\d{1,2}):(\d{2})/.exec(hhmm || "");
 if (!m) return hhmm || "";
 const d = new Date(2000, 0, 1, +m[1], +m[2]);
 return clockLabel(d);
}
const MIN_LEAD_MINUTES = 15, MAX_AHEAD_DAYS = 14;
function earliestDeparture() { const d = nowKL(); d.setSeconds(0, 0); d.setMinutes(d.getMinutes() + MIN_LEAD_MINUTES + 1); return d; }
function latestDeparture() { const d = nowKL(); d.setSeconds(0, 0); d.setDate(d.getDate() + MAX_AHEAD_DAYS); return d; }
/** Friendly reason why a departure value is not allowed, or null when it's fine. */
function departureProblem(value) {
 const d = parseLocal(value);
 if (!d) return "Pick a departure date and time.";
 const lead = nowKL(); lead.setMinutes(lead.getMinutes() + MIN_LEAD_MINUTES);
 if (d < lead) return `Pick a time at least ${MIN_LEAD_MINUTES} minutes from now.`;
 if (d > latestDeparture()) return `You can only plan up to ${MAX_AHEAD_DAYS} days ahead.`;
 return null;
}
/** #83 every datetime-local gets min/max (now+15 min … now+14 days); refreshed every minute. */
function refreshTimeBounds() {
 const min = toLocalInput(earliestDeparture()), max = toLocalInput(latestDeparture());
 document.querySelectorAll('input[type="datetime-local"]').forEach(i => { i.min = min; i.max = max; });
}

// ---------- polling that pauses when the tab is hidden (#38) ----------
const pollers = [];
/** A poller runs fn every `ms`, never overlaps itself, and pauses while document.hidden. */
function makePoller(fn, ms) {
 const p = { on: false, busy: false, timer: null };
 const schedule = () => {
  clearTimeout(p.timer); p.timer = null;
  if (p.on && !document.hidden) p.timer = setTimeout(run, ms);
 };
 async function run() {
  p.timer = null;
  if (!p.on || document.hidden || p.busy) return;
  p.busy = true;
  try { await fn(); } catch (e) { /* each fn reports its own errors */ }
  p.busy = false;
  schedule();
 }
 p.start = () => { p.on = true; clearTimeout(p.timer); run(); };
 p.stop = () => { p.on = false; clearTimeout(p.timer); p.timer = null; };
 p.kick = () => { if (p.on) { clearTimeout(p.timer); run(); } };   // run now (e.g. right after sending)
 p.pause = () => { clearTimeout(p.timer); p.timer = null; };
 pollers.push(p);
 return p;
}
document.addEventListener("visibilitychange", () => {
 // #38 hidden → stop all timers; visible again → refresh immediately and resume
 pollers.forEach(p => document.hidden ? p.pause() : p.kick());
});

/** Only allow http(s) links from server data in href / window.open. */
function safeUrl(url) {
 try { const u = new URL(url); return u.protocol === "https:" || u.protocol === "http:" ? u.href : null; }
 catch (e) { return null; }
}

/** Inline Yes/Cancel confirmation appended to `container`; resolves via the callbacks. */
function confirmRow(container, question, yesLabel, onYes, extraClass) {
 container.querySelectorAll(":scope > .confirm-row").forEach(n => n.remove());
 const row = el("div", "confirm-row" + (extraClass ? " " + extraClass : ""));
 row.setAttribute("role", "group");
 const q = el("span", null, question);
 const yes = el("button", "button", yesLabel); yes.type = "button";
 const no = el("button", "button outline", "Cancel"); no.type = "button";
 yes.addEventListener("click", () => withBusy(yes, "Working…", async () => { await onYes(row); }));
 no.addEventListener("click", () => row.remove());
 row.append(q, yes, no);
 container.append(row);
 yes.focus();
 return row;
}
