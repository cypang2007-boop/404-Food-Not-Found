// carpool.js — Rides (Member 4): the live board, the "Start a ride" sheet, and Your trips (trip cards
// with fare split). Chat lives in chat.js. Contract: docs/M4_V2_CONTRACT_AND_FIX_PLAN.md §3–§4 + v3 board/fare.
// Every v3 field is optional here: if the backend doesn't send it yet, the element is simply not shown.
"use strict";

// ---------- areas & pickup points (datalists from GET /api/areas) ----------
const FALLBACK_AREAS = ["SS2", "SS3", "SS15", "SS21", "Section 14", "Section 17", "PJ Old Town", "Jaya One", "Bangsar",
 "Bangsar South", "Mid Valley", "Kerinchi", "Pantai Dalam", "Brickfields", "KL Sentral", "Damansara Uptown",
 "Damansara Utama", "TTDI", "Bukit Bintang", "Taman Paramount", "Sea Park", "Petaling Jaya", "Kuala Lumpur",
 "Sri Hartamas", "Mont Kiara"];
const FALLBACK_PICKUPS = ["KK1", "KK2", "KK3", "KK4", "KK5", "KK6", "KK7", "KK8", "KK9", "KK10", "KK11", "KK12", "KK13",
 "Main Gate", "UM Central", "FSKTM", "Engineering", "Library", "UM LRT", "PASUM", "API"];
let knownAreas = FALLBACK_AREAS.map(name => ({ name, aliases: [], neighbours: [] }));

function fillDatalist(id, values) {
 $(id).replaceChildren(...values.map(v => { const o = el("option"); o.value = v; return o; }));
}
async function loadAreas() {
 fillDatalist("area-list", FALLBACK_AREAS);
 fillDatalist("pickup-list", FALLBACK_PICKUPS);
 try {
  const r = await api("/areas");
  if (r && Array.isArray(r.areas) && r.areas.length) {
   knownAreas = r.areas.filter(a => a && typeof a.name === "string");
   fillDatalist("area-list", knownAreas.map(a => a.name));
  }
  if (r && Array.isArray(r.pickupPoints) && r.pickupPoints.length)
   fillDatalist("pickup-list", r.pickupPoints.filter(p => typeof p === "string"));
 } catch (e) { /* the built-in list keeps the datalists useful offline */ }
}
const areaKey = s => String(s || "").toLowerCase().replace(/[^a-z0-9]/g, "");
function canonicalArea(raw) {
 const k = areaKey(raw);
 const hit = knownAreas.find(a => areaKey(a.name) === k || (a.aliases || []).some(x => areaKey(x) === k));
 return hit ? hit.name : String(raw || "").trim().replace(/\s+/g, " ");
}

/** Best-effort area from free text (restaurant address). Specific areas beat "Petaling Jaya"/"Kuala Lumpur". */
function findAreaInText(text) {
 if (!text) return null;
 const ss = /\bss\s*-?\s*(\d{1,2})\b/i.exec(text);
 if (ss) return "SS" + Number(ss[1]);
 const sec = /\bsection\s*(\d{1,2})\b/i.exec(text);
 const norm = s => String(s).toLowerCase().replace(/[^a-z0-9]+/g, " ").trim();
 const hay = " " + norm(text) + " ";
 const generic = ["petaling jaya", "kuala lumpur"];
 let best = null, bestScore = 0;
 knownAreas.forEach(a => [a.name].concat(a.aliases || []).forEach(alias => {
  const k = norm(alias);
  if (k.length < 2 || !hay.includes(" " + k + " ")) return;
  const score = generic.includes(norm(a.name)) ? 1 : 100 + k.length; // longest specific alias wins
  if (score > bestScore) { best = a.name; bestScore = score; }
 }));
 if (sec && bestScore < 100) return "Section " + Number(sec[1]);
 return best;
}

// ---------- shared validation helpers (also used by plan.js / prefs.js) ----------
const SAFE_TEXT = /^[\p{L}\p{N} \-'.,&/()]+$/u; // contract §3 charset
function showProblem(statusNode, problem) {
 const input = $(problem[0]);
 input.setAttribute("aria-invalid", "true");
 say(statusNode, problem[1], "error");
 input.focus();
}
document.addEventListener("input", e => {
 if (e.target.matches && e.target.matches("input, textarea")) { e.target.removeAttribute("aria-invalid"); e.target.classList.remove("prefilled"); }
});

// ---------- display helpers ----------
const plural = (n, word) => `${n} ${word}${n === 1 ? "" : "s"}`;
const capitalise = s => s ? s.charAt(0).toUpperCase() + s.slice(1) : s;
function minutesUntil(iso) {
 const d = parseLocal(iso);
 return d ? Math.round((d - nowKL()) / 60000) : null;
}
const COUNTDOWN_MAX_MIN = 18 * 60; // further out, the day + time say it better than "in 1 day"
/**
 * Compact countdown for the UI: "in 25 min" / "in 1h 38m" / "in 3h" / "leaving now"; "" when 18 h or more away
 * (the day word + clock time already say it). Computed from the departure in Malaysia time; the backend's longer
 * leavesIn ("in 2 h 10 min") is only used when there's no departure time to compute from.
 */
function leavesInText(g) {
 const m = minutesUntil(g && g.departureDateTime);
 if (m == null) return g && typeof g.leavesIn === "string" && !/day/.test(g.leavesIn) ? g.leavesIn : "";
 if (m < 0) return m > -180 ? "trip time" : "";
 if (m < 1) return "leaving now";
 if (m < 60) return `in ${m} min`;
 if (m >= COUNTDOWN_MAX_MIN) return "";
 const h = Math.floor(m / 60), r = m % 60;
 return r ? `in ${h}h ${r}m` : `in ${h}h`;
}
const leavingSoon = g => { const m = minutesUntil(g && g.departureDateTime); return m != null && m >= 0 && m < 60; };
/** "Tonight" / "Today" / "Tomorrow" / "Fri 4 Dec" for the board's time column. */
function dayWord(iso) {
 const d = parseLocal(iso);
 if (!d) return "";
 const today = nowKL(); today.setHours(0, 0, 0, 0);
 const day = new Date(d); day.setHours(0, 0, 0, 0);
 const diff = Math.round((day - today) / 86400000);
 if (diff === 0) return d.getHours() >= 17 ? "Tonight" : "Today";
 if (diff === 1) return "Tomorrow";
 return `${DOW[d.getDay()]} ${d.getDate()} ${MON[d.getMonth()]}`;
}
/** "Tonight 8:00 pm" / "Tomorrow 7:00 pm" / "Fri 4 Dec, 8:00 pm" — the board's words for any departure. */
function relativeLabel(iso) {
 const d = parseLocal(iso);
 if (!d) return iso || "";
 const dw = dayWord(iso);
 return `${dw}${/\d/.test(dw) ? "," : ""} ${clockLabel(d)}`;
}
function departureLabel(g) {
 const s = typeof g.departureLabel === "string" && g.departureLabel ? g.departureLabel : friendlyDateTime(g.departureDateTime);
 return s.replace(/ (am|pm)\b/g, " $1");
}
function timeNode(iso) {
 const d = parseLocal(iso);
 const node = el("span", "ride-time");
 if (!d) return node;
 const h = d.getHours();
 node.append(`${h % 12 || 12}:${pad2(d.getMinutes())}`, el("small", null, h >= 12 ? "pm" : "am"));
 return node;
}
function seatDots(capacity, taken) {
 const wrap = el("span", "seats");
 const cap = Math.max(0, Math.min(8, Number(capacity) || 0));
 const used = Math.max(0, Math.min(cap, Number(taken) || 0));
 wrap.setAttribute("role", "img");
 wrap.setAttribute("aria-label", `${used} of ${cap} seats taken`);
 for (let i = 0; i < cap; i++) wrap.append(el("span", "seat" + (i < used ? " taken" : "")));
 return wrap;
}
function fareEstimateLabel(g) {
 const f = g && g.fareEstimate;
 return f && typeof f.label === "string" && f.label ? f.label : null;
}
const rm = n => "RM " + Number(n).toFixed(2);
const isActive = g => g.status === "OPEN" || g.status === "FULL" || g.status === "DEPARTED";

// =====================================================================================
// THE BOARD — GET /carpools/board (falls back to GET /carpools when the endpoint is missing)
// =====================================================================================
// parts of the day for the board filter (a window past midnight wraps: late = 21:00 to 03:00)
const TIME_RANGES = { any: [null, null], morning: ["05:00", "11:00"], lunch: ["11:00", "15:00"], afternoon: ["15:00", "18:00"],
 evening: ["18:00", "21:00"], late: ["21:00", "03:00"], tonight: ["18:00", "03:00"] };
const TIME_WORDS = { morning: " in the morning", lunch: " around lunch", afternoon: " in the afternoon", evening: " in the evening", late: " late at night" };

// ---------- flexible day and time pickers (shared by Rides and Plan) ----------
const isoDate = d => `${d.getFullYear()}-${pad2(d.getMonth() + 1)}-${pad2(d.getDate())}`;
const isIsoDate = s => typeof s === "string" && s.length === 10 && !isNaN(new Date(s + "T12:00").getTime());
const shortDay = d => `${DOW[d.getDay()]} ${d.getDate()} ${MON[d.getMonth()]}`;
/** The next n days as [yyyy-MM-dd, label]: "Today", "Tomorrow", "Sun 6 Dec"… */
function upcomingDays(n) {
 const out = [], d = nowKL(); d.setHours(12, 0, 0, 0);
 for (let i = 0; i < n; i++) {
  out.push([isoDate(d), i === 0 ? "Today" : i === 1 ? "Tomorrow" : shortDay(d)]);
  d.setDate(d.getDate() + 1);
 }
 return out;
}
/** Every 15 minutes of the day as [HH:mm, "7:15 pm"]. */
function timeSlots() {
 const out = [];
 for (let m = 0; m < 1440; m += 15) out.push([`${pad2(Math.floor(m / 60))}:${pad2(m % 60)}`, friendlyClock(`${pad2(Math.floor(m / 60))}:${pad2(m % 60)}`)]);
 return out;
}
/** "19:07" → "19:15": the nearest 15-minute slot (so it shows in a slot list). */
function nearestSlot(hhmm) {
 const [hh, mm] = String(hhmm || "19:00").split(":").map(Number);
 const m = (Math.round(((hh || 0) * 60 + (mm || 0)) / 15) * 15) % 1440;
 return `${pad2(Math.floor(m / 60))}:${pad2(m % 60)}`;
}
function fillSelect(select, pairs) {
 const keep = select.value;
 select.replaceChildren(...pairs.map(([v, label]) => { const o = el("option", null, label); o.value = v; return o; }));
 if (pairs.some(p => p[0] === keep)) select.value = keep;
}
const flexWords = min => min >= 60 ? (min === 60 ? "1 hour" : `${min / 60} hours`) : `${min} min`; // also used by travel.js
/** The board's time window: a part of the day, or "around 7 pm ± 1 hour" (wraps past midnight). */
function boardWindow() {
 if (board.time !== "around") return TIME_RANGES[board.time] || [null, null];
 return aroundWindow(board.around, board.flex || 60);
}
/** "12:30", 30 → ["12:00", "13:00"]: f minutes either side (wraps past midnight). */
function aroundWindow(around, f) {
 const [h, m] = String(around || "19:00").split(":").map(Number);
 const mid = h * 60 + m;
 const at = x => { const v = ((x % 1440) + 1440) % 1440; return `${pad2(Math.floor(v / 60))}:${pad2(v % 60)}`; };
 return [at(mid - f), at(mid + f)];
}
/** "12:00 pm – 1:00 pm": the window as clock times, so nobody has to work it out. */
function windowWords(around, f) {
 const [a, b] = aroundWindow(around, f).map(friendlyClock);
 const half = t => /\s*(am|pm)$/i.exec(t); // the clock may use a no-break space before am/pm
 const ha = half(a), hb = half(b);
 const same = ha && hb && ha[1].toLowerCase() === hb[1].toLowerCase();
 return `${same ? a.slice(0, ha.index) : a} – ${b}`; // "12:00 – 1:00 pm", "11:30 am – 1:30 pm"
}
/** from ≤ hm ≤ to, wrapping past midnight when to is before from (same rule as the server). */
function inWindow(hm, from, to) {
 if (!from && !to) return true;
 if (!from) return hm <= to;
 if (!to) return hm >= from;
 return to >= from ? hm >= from && hm <= to : hm >= from || hm <= to;
}
const board = { area: null, restaurant: null, pickup: null, day: "any", time: "any", around: "19:00", flex: 60, popular: ["SS2", "Mid Valley", "Bangsar", "KL Sentral", "Bukit Bintang", "SS15"], supported: true, seq: 0, pending: null, loaded: false };
const boardPoller = makePoller(() => loadBoard(false), 30000);

function boardQuery() {
 const q = new URLSearchParams();
 if (board.area) q.set("area", board.area);
 if (board.restaurant) q.set("restaurantId", board.restaurant.id);
 // "You're leaving from" never hides rides: a KK5 rider still sees the KK8 ride to the same place, labelled
 if (board.day !== "any") q.set("day", board.day); // today | tomorrow | a date (yyyy-MM-dd); none = everything upcoming
 const [from, to] = boardWindow();
 if (from) q.set("from", from);
 if (to) q.set("to", to);
 return q;
}

async function loadBoard(force) {
 const seq = ++board.seq;
 const status = $("board-status");
 let data;
 board.inflight = (board.inflight || 0) + 1;
 try {
  if (board.supported) {
   try { data = await api("/carpools/board?" + boardQuery().toString()); }
   catch (err) {
    if (err.status === 404 || err.status === 405) { board.supported = false; } // v3 endpoint not deployed yet
    else throw err;
   }
  }
  if (!board.supported) data = buildBoardLocally(await api("/carpools"));
  if (seq !== board.seq) return;
  if (status.classList.contains("status-error")) say(status, "");
  board.loaded = true;
  renderBoard(normaliseBoard(data), force);
 } catch (err) {
  if (seq !== board.seq) return;
  $("board").setAttribute("aria-busy", "false");
  if (!board.loaded) { say(status, ""); $("board").replaceChildren(boardError(err)); return; }
  if (err.status === 0) { say(status, ""); return; } // the connection banner says it once; the last board stays
  say(status, `Couldn't refresh rides: ${err.message}`, "error", [smallButton("Try again", () => loadBoard(true))]);
 } finally { board.inflight--; }
}
/** First load failed: an empty state with a way out, not a blank page. */
function boardError(err) {
 const wrap = el("div", "board-empty board-error");
 wrap.append(el("h3", null, err.status === 0 ? "Can't reach the rides board" : "Couldn't load rides"),
  el("p", null, err.status === 0 ? "Rides appear here as soon as the server answers — we check again every 30 seconds." : err.message));
 if (err.status !== 0) { // offline: the banner's "Retry now" is the one retry button
  const row = el("div", "form-actions");
  row.append(smallButton("Try again", () => { $("board").setAttribute("aria-busy", "true"); loadBoard(true); }, "button"));
  wrap.append(row);
 }
 return wrap;
}

/** Accept the v3 shape; never trust it blindly. */
function normaliseBoard(data) {
 const d = data && typeof data === "object" ? data : {};
 const sections = Array.isArray(d.sections) ? d.sections.filter(s => s && Array.isArray(s.groups)).map(s => ({
  key: String(s.key || s.title || ""), title: String(s.title || s.key || "Rides"),
  groups: s.groups.filter(g => g && g.groupId)
 })) : [];
 const popular = Array.isArray(d.popularAreas) ? d.popularAreas.filter(a => typeof a === "string" && a) : null;
 const total = typeof d.total === "number" ? d.total : sections.reduce((n, s) => n + s.groups.length, 0);
 return { sections, popular, total };
}

/** Fallback when /carpools/board isn't there: group the public OPEN list ourselves. */
function buildBoardLocally(list) {
 const groups = (Array.isArray(list) ? list : []).filter(g => g && g.groupId);
 const counts = {};
 groups.forEach(g => { const n = canonicalArea(g.destinationArea); counts[n] = (counts[n] || 0) + 1; });
 const popular = Object.keys(counts).sort((a, b) => counts[b] - counts[a]).slice(0, 6);
 const today = nowKL(); today.setHours(0, 0, 0, 0);
 const dayDiff = g => { const d = parseLocal(g.departureDateTime); if (!d) return 99; d.setHours(0, 0, 0, 0); return Math.round((d - today) / 86400000); };
 const want = board.area ? areaKey(canonicalArea(board.area)) : null;
 const [from, to] = boardWindow();
 const keep = groups.filter(g => {
  if (want) {
   const k = areaKey(canonicalArea(g.destinationArea));
   const near = (knownAreas.find(a => areaKey(a.name) === want) || {}).neighbours || [];
   if (k !== want && !near.some(n => areaKey(n) === k)) return false;
   g.nearby = k !== want;
  }
   const dd = dayDiff(g);
  if (board.day === "today" && dd !== 0) return false;
  if (board.day === "tomorrow" && dd !== 1) return false;
  if (isIsoDate(board.day) && String(g.departureDateTime || "").slice(0, 10) !== board.day) return false;
  if (dd < 0 || dd > 14) return false;
  return inWindow(String(g.departureDateTime || "").slice(11, 16), from, to);
 }).sort((a, b) => String(a.departureDateTime).localeCompare(String(b.departureDateTime)));
 const sections = [
  { key: "today", title: "Today", groups: keep.filter(g => dayDiff(g) === 0) },
  { key: "tomorrow", title: "Tomorrow", groups: keep.filter(g => dayDiff(g) === 1) },
  { key: "later", title: "Later this week", groups: keep.filter(g => dayDiff(g) > 1 && dayDiff(g) < 7) },
  { key: "next", title: "Next week", groups: keep.filter(g => dayDiff(g) >= 7) }
 ];
 return { sections, popularAreas: popular, total: keep.length };
}

// ---------- filters: Area · Restaurant · You're leaving from · Leaving (the same questions as Start a ride) ----------
function filtersSet() { return !!(board.area || board.restaurant || board.pickup) || board.day !== "any" || board.time !== "any"; }
/** Which "Leaving" chip the board state is. */
function whenChip() {
 if (board.time === "tonight") return "tonight";
 if (board.time === "any" && ["any", "today", "tomorrow"].includes(board.day)) return board.day;
 return "pick"; // a time window, or a chosen date
}
const WHEN_PATCH = { any: { day: "any", time: "any" }, today: { day: "today", time: "any" }, tonight: { day: "today", time: "tonight" },
 tomorrow: { day: "tomorrow", time: "any" }, pick: { time: "around" } };
/** Put the board state into the form (after a load, a Plan hand-off or Clear). */
function syncRideFilters() {
 $("rf-area").value = board.area || "";
 $("rf-restaurant").value = board.restaurant ? board.restaurant.label || board.restaurant.name : "";
 $("rf-pickup").value = board.pickup || "";
 const chip = whenChip();
 for (const c of $("rf-when-chips").querySelectorAll(".chip")) c.setAttribute("aria-checked", c.dataset.when === chip ? "true" : "false");
 $("rf-when-chips").classList.toggle("is-picking", chip === "pick"); // rides plan #5: one way to set the time at once
 // the day list is rebuilt each time so "Today" stays today after midnight
 const days = upcomingDays(15);
 fillSelect($("rf-day"), [["any", "Any day"], ["today", "Today"], ["tomorrow", "Tomorrow"], ...days.slice(2)]);
 if (board.day === days[0][0]) board.day = "today"; // a date from the Plan view is listed by name
 else if (board.day === days[1][0]) board.day = "tomorrow";
 if (![...$("rf-day").options].some(o => o.value === board.day)) board.day = "any";
 $("rf-day").value = board.day;
 if (!$("rf-around-time").options.length) fillSelect($("rf-around-time"), timeSlots());
 $("rf-around").hidden = chip !== "pick";
 $("rf-around-time").value = nearestSlot(board.around);
 $("rf-flex").value = String(board.flex || 60);
 for (const o of $("rf-flex").options) o.textContent = windowWords($("rf-around-time").value, Number(o.value));
 $("rf-clear").hidden = !filtersSet();
}
function setBoardFilter(patch) {
 Object.assign(board, patch);
 store.set("fnf_board_filter", { area: board.area, restaurant: board.restaurant, pickup: board.pickup, day: board.day, time: board.time,
  around: board.around, flex: board.flex });
 syncRideFilters();
 $("board").setAttribute("aria-busy", "true");
 loadBoard(true);
}
const tidyText = v => String(v || "").trim().split(" ").filter(Boolean).join(" ");
$("rf-pickup").addEventListener("change", () => { const v = tidyText($("rf-pickup").value); setBoardFilter({ pickup: v.length >= 2 ? v : null }); });
$("rf-area").addEventListener("change", () => { const v = tidyText($("rf-area").value); setBoardFilter({ area: v.length >= 2 ? canonicalArea(v) : null }); });
$("rf-restaurant").addEventListener("change", () => {
 const v = tidyText($("rf-restaurant").value);
 if (!v) { setBoardFilter({ restaurant: null }); return; }
 const hit = restaurantChoices.get(v.toLowerCase());
 if (hit) { say($("board-status"), ""); setBoardFilter({ restaurant: hit }); }
 else say($("board-status"), `Pick "${v}" from the suggestions so we know which branch you mean.`, "error");
});
$("rf-when-chips").addEventListener("click", e => {
 const c = e.target.closest(".chip[data-when]");
 if (!c) return;
 setBoardFilter(WHEN_PATCH[c.dataset.when]);
 if (c.dataset.when === "pick") $("rf-around-time").focus();
});
$("rf-day").addEventListener("change", () => setBoardFilter({ day: $("rf-day").value, time: "around" }));
$("rf-around-time").addEventListener("change", () => setBoardFilter({ around: $("rf-around-time").value, time: "around" }));
$("rf-flex").addEventListener("change", () => setBoardFilter({ flex: Number($("rf-flex").value), time: "around" }));
$("rf-clear").addEventListener("click", () => setBoardFilter({ area: null, restaurant: null, pickup: null, day: "any", time: "any" }));
$("ride-filters").addEventListener("submit", e => e.preventDefault());

// Restaurant (Rides filter and Start a ride): suggestions come from the restaurant list as you type.
// A pick is remembered by id (names repeat across branches) together with its ride area.
const restaurantChoices = new Map();
function restaurantPick(r) {
 const where = r.destinationArea || r.zoneName || (r.address ? String(r.address).split(",")[0] : "");
 const pick = { id: r.id, name: r.name, label: where ? `${r.name} · ${where}` : r.name, area: r.destinationArea || r.zoneName || "" };
 restaurantChoices.set(pick.label.toLowerCase(), pick);
 return pick;
}
function attachRestaurantSearch(input, list) {
 let timer = 0;
 input.addEventListener("input", () => {
  clearTimeout(timer);
  const q = tidyText(input.value);
  if (q.length < 2 || restaurantChoices.has(q.toLowerCase())) return;
  timer = setTimeout(async () => {
   try {
    const rows = await api("/restaurants?query=" + encodeURIComponent(q) + "&limit=8");
    list.replaceChildren(...(Array.isArray(rows) ? rows : []).filter(r => r && r.id && r.name).slice(0, 8).map(r => {
     const o = el("option"); o.value = restaurantPick(r).label; return o;
    }));
   } catch (e) { /* suggestions are a convenience; the other fields still work */ }
  }, 250);
 });
}
attachRestaurantSearch($("rf-restaurant"), $("rf-restaurant-list"));

/** Used by Food cards: rides to this restaurant or to places within its ~300 m drop-off, any day. */
function findRidesToRestaurant(r) {
 const pick = restaurantPick(r);
 showView("rides");
 setBoardFilter({ area: null, restaurant: pick, pickup: null, day: "any", time: "any" });
}

/** Used by the Plan view: show the board for this area around this time. */
function findRidesFor(area, departureDateTime, flexMinutes) {
 const d = parseLocal(departureDateTime);
 const patch = { area: area ? canonicalArea(area) : null, restaurant: null, pickup: null, day: "any", time: "any" };
 if (d) { // that day, around that time (give or take the plan's flexibility, at least 30 min)
  patch.day = isoDate(d);
  patch.time = "around";
  patch.around = nearestSlot(`${pad2(d.getHours())}:${pad2(d.getMinutes())}`);
  patch.flex = flexMinutes >= 120 ? 120 : flexMinutes >= 60 ? 60 : 30;
 }
 showView("rides");
 setBoardFilter(patch);
}

// ---------- rendering ----------
function renderBoard(data, force) {
 const box = $("board");
 box.setAttribute("aria-busy", "false");
 if (data.popular) board.popular = data.popular;
 // don't yank a card out from under someone who is confirming a join or has focus in the board
 if (!force && (box.querySelector(".confirm-row") || box.contains(document.activeElement))) { board.pending = data; return; }
 board.pending = null;
 box.style.minHeight = ""; // the reserved first-load height (see initBoard) is no longer needed
 const nonEmpty = data.sections.filter(s => s.groups.length);
 if (!nonEmpty.length) { box.replaceChildren(boardEmpty()); return; }
 requestAnimationFrame(() => { if (!board.area && board.day === "any" && board.time === "any") store.set("fnf_board_h" + (window.innerWidth <= 650 ? "_n" : "_w"), box.offsetHeight); });
 box.replaceChildren(...nonEmpty.map(s => {
  const sec = el("section", "board-section");
  const id = "board-sec-" + areaKey(s.key || s.title);
  const head = el("div", "board-section-head");
  const h = el("h3", null, s.title); h.id = id;
  const open = s.groups.filter(g => g.status !== "FULL").length;
  head.append(h, el("span", "count", open === s.groups.length ? String(s.groups.length) : `${open} open · ${s.groups.length - open} full`));
  const ul = el("ul", "ride-list");
  ul.setAttribute("aria-labelledby", id);
  const showDay = !/^(today|tonight|tomorrow)$/i.test(s.key) && !/^(today|tonight|tomorrow)$/i.test(s.title);
  // rides plan #4: rides you can still join first; your own (also under Your trips) last
  s.groups.slice().sort((a, b) => (a.mine === true) - (b.mine === true))
   .forEach(g => { const li = el("li"); li.append(rideCard(g, { showDay })); ul.append(li); });
  sec.append(head, ul);
  return sec;
 }));
}

function boardEmpty() {
 // drawn as an empty boarding pass: a blank stub waiting for the next ride's time
 const wrap = el("div", "board-empty is-pass");
 const stub = el("div", "pass-stub");
 stub.setAttribute("aria-hidden", "true");
 const time = el("span", "pass-time");
 time.append("—", el("span", "pass-colon", ":"), "—");
 stub.append(el("span", "ride-day", "Next ride"), time);
 const body = el("div", "pass-body");
 const when = board.time === "tonight" ? "tonight" : board.day === "today" ? (nowKL().getHours() >= 17 ? "tonight" : "today") : board.day === "tomorrow" ? "tomorrow"
  : isIsoDate(board.day) ? "on " + shortDay(new Date(board.day + "T12:00")) : "in the next two weeks";
 const timeNote = board.time === "around" ? ` between ${windowWords(board.around, board.flex || 60).replace(" – ", " and ")}` : TIME_WORDS[board.time] || "";
 const target = board.restaurant ? board.restaurant.name : board.area;
 body.append(el("h3", null, target ? `No rides to ${target} ${when}${timeNote} yet` : `No rides ${when}${timeNote} yet`),
  el("p", null, "Start one and anyone heading the same way can join."));
 const row = el("div", "form-actions");
 const start = el("button", "button", board.area ? `Start a ride to ${board.area}` : "Start a ride"); start.type = "button";
 start.addEventListener("click", () => openRideSheet(sheetDefaults()));
 row.append(start);
 if (filtersSet()) {
  row.append(smallButton("Show all rides", () => setBoardFilter({ area: null, restaurant: null, pickup: null, day: "any", time: "any" }), "button quiet"));
 }
 const alertArea = board.area || (board.restaurant && board.restaurant.area) || "";
 if (alertArea) row.append(smallButton("Tell me when someone goes", () => addRideAlert(alertArea), "button outline"));
 body.append(row);
 wrap.append(stub, body);
 return wrap;
}

/** One ride on the board: time column · destination + details · seats + Join. */
/** What a ride is called on cards: its restaurant when it has one ("Super Kitchen Chilli Pan Mee SS2"), else its area. */
function rideName(g) { return (g && (g.restaurantName || g.destinationArea)) || "?"; }

function rideCard(g, opts) {
 opts = opts || {};
 const full = g.status === "FULL" || g.seatsLeft === 0;
 const mine = g.mine === true;
 const card = el("article", "ride-card" + (full ? " is-full" : "") + (mine ? " is-mine" : ""));
 card.dataset.groupId = g.groupId;

 const when = el("div", "ride-when");
 if (opts.showDay !== false) when.append(el("span", "ride-day", dayWord(g.departureDateTime)));
 when.append(timeNode(g.departureDateTime));
 const mins = minutesUntil(g.departureDateTime);
 const lv = mins != null && mins < COUNTDOWN_MAX_MIN ? leavesInText(g) : ""; // "in 9 days" adds nothing next to the day + time
 if (lv) when.append(el("span", "leaves" + (leavingSoon(g) ? " soon" : ""), lv));

 const main = el("div", "ride-main");
 const title = el("div", "ride-title");
 const h = el("h4", "ride-dest", rideName(g));
 title.append(h);
 // a board filtered by restaurant marks rides in that place's ~300 m cluster with nearby === false
 if (g.matchType === "SAME_DROPOFF" || (board.restaurant && g.nearby === false && !opts.why)) {
  const tag = el("span", "tag tag-dropoff", "Same drop-off");
  if (board.restaurant && !opts.why) tag.title = `Within about a 300 m walk of ${board.restaurant.name} (approximate, check access)`;
  title.append(tag);
 }
 if (g.nearby === true || g.matchType === "NEARBY_AREA") title.append(el("span", "tag tag-nearby", "Nearby"));
 if (mine) title.append(el("span", "tag tag-mine", "You're in"));
 main.append(title);
 const meta = [];
 if (g.restaurantName && g.destinationArea) meta.push(g.destinationArea); // the name is the title, so say where it is
 meta.push(g.pickupPoint ? meetWords(g, true) : "Meeting point not set yet");
 if (g.returnBy) meta.push(`back by ${friendlyClock(g.returnBy)}`);
 const metaLine = el("p", "ride-meta", meta.join(" · "));
 if (board.pickup && g.pickupPoint && !mine) {
  const same = samePickup(g.pickupPoint, board.pickup);
  metaLine.append(" ", el("span", "tag " + (same ? "tag-pickup-same" : "tag-pickup-other"), same ? "Your pickup" : `You're at ${board.pickup}`));
 }
 main.append(metaLine);
 if (opts.why && g.whyMatched) main.append(el("p", "why", [g.whyMatched, g.timeExplanation ? capitalise(g.timeExplanation) : ""].filter(Boolean).join(" · ")));
 const fare = fareEstimateLabel(g);
 if (fare) main.append(el("p", "ride-fare", fare));

 const side = el("div", "ride-side");
 const taken = g.memberCount != null ? g.memberCount : (g.capacity || 0) - (g.seatsLeft || 0);
 side.append(seatDots(g.capacity, taken));
 side.append(el("span", "ride-seats", full ? `Full — ${taken}/${g.capacity}` : `${plural(g.seatsLeft != null ? g.seatsLeft : (g.capacity - taken), "seat")} left`));
 const st = statusLine();
 if (mine) {
  side.append(smallButton("Open chat", () => openTripChat(g.groupId), "button small outline"));
 } else if (!full) {
  const join = el("button", "button small", opts.joinLabel || "Join"); join.type = "button";
  join.setAttribute("aria-label", `${opts.joinLabel || "Join"} the ride to ${rideName(g)}, ${departureLabel(g)}`);
  join.addEventListener("click", () => askJoin(card, g, st, join));
  side.append(join);
 }
 card.append(when, main, side, st);
 return card;
}

/** KK8 = kk 8 = Kolej Kediaman 8. */
function samePickup(a, b) {
 const k = v => areaKey(v).replace(/^(kolejkediaman|kolej)/, "kk");
 return k(a) === k(b);
}
/** Where I'm leaving from: the board's "You're leaving from", else my residence in Settings (may be ""). */
async function myPickup() {
 if (board.pickup) return board.pickup;
 const me = currentUser();
 if (me && (!myResidence || myResidence.user !== me)) {
  try { const s = await api("/auth/settings"); myResidence = { user: me, value: String((s && s.settings && s.settings.residence) || "").trim() }; }
  catch (e) { return ""; }
 }
 return myResidence && myResidence.user === me ? myResidence.value : "";
}
async function askJoin(card, g, st, joinBtn) {
 if (!requireSignIn(st, "join a ride")) return;
 const from = await myPickup();
 const elsewhere = from && g.pickupPoint && !samePickup(from, g.pickupPoint) ? from : "";
 const question = elsewhere
  ? `This ride meets at ${g.pickupPoint}, not ${elsewhere}. Join and be at ${g.pickupPoint} when it leaves (${departureLabel(g)})? You can ask in the chat to meet somewhere else.`
  : `Join the ride to ${rideName(g)}, ${departureLabel(g)}?`;
 confirmRow(card, question + " You'll be in the group chat and the others will see your display name and any avatar you added.",
  "Yes, join", async row => {
   try {
    const joined = await joinGroupById(g.groupId);
    row.remove();
    joinBtn.hidden = true;
    say(st, `You're in — ${joined.memberCount}/${joined.capacity} going.`, "ok", [smallButton("Open chat", () => openChat(joined))]);
    closeRideSheet();
    loadBoard(true);
    openChat(joined); // faster than Telegram: tap → you're in the chat
    if (elsewhere && !$("chat-text").value) { // a draft only: they choose whether to send it
     $("chat-text").value = `Hi! I'm coming from ${elsewhere}. I can get to ${g.pickupPoint}, or could we meet somewhere in between?`;
     $("chat-text").dispatchEvent(new Event("input"));
    }
   } catch (err) {
    row.remove();
    const showMine = smallButton("Show my trip", () => showMyGroup(err.body.groupId || g.groupId));
    if (err.code === "TIME_CONFLICT" || err.code === "ALREADY_MEMBER") say(st, err.message, "error", [showMine]);
    else {
     say(st, err.message, "error");
     if (["GROUP_FULL", "GROUP_CLOSED", "DEPARTED"].includes(err.code)) { joinBtn.disabled = true; card.classList.add("is-full"); loadBoard(true); }
    }
   }
  });
}

/** POST /carpools/{id}/join. Throws the api error. Shared with the assistant. */
async function joinGroupById(groupId) {
 const g = await api(`/carpools/${encodeURIComponent(groupId)}/join`, { method: "POST", body: {} });
 refreshMyGroups();
 if (board.loaded) loadBoard(true);
 return g;
}

// =====================================================================================
// START A RIDE — compact <dialog> sheet. POST /carpools; 409 MATCHES_EXIST → "Join instead" / "Start mine anyway".
// =====================================================================================
const sheet = $("ride-sheet");
const rideStatus = $("ride-status");
const FULL_DOW = ["Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday"];

function chipTarget(kind) {
 const now = nowKL();
 const lead = new Date(now); lead.setMinutes(lead.getMinutes() + MIN_LEAD_MINUTES);
 if (kind === "soon") { const d = new Date(now); d.setSeconds(0, 0); d.setMinutes(Math.ceil((d.getMinutes() + 30) / 5) * 5); return d; }
 const d = new Date(now); d.setHours(19, 0, 0, 0);
 if (kind === "tomorrow") d.setDate(d.getDate() + 1);
 if (kind === "friday") d.setDate(d.getDate() + (5 - d.getDay() + 7) % 7);
 while (d < lead) d.setDate(d.getDate() + (kind === "friday" ? 7 : 1)); // never a past time (#82)
 return d;
}
function chipLabel(kind, d) {
 if (kind === "soon") return "In 30 min";
 const today = nowKL(); today.setHours(0, 0, 0, 0);
 const day = new Date(d); day.setHours(0, 0, 0, 0);
 const diff = Math.round((day - today) / 86400000);
 if (diff === 0) return "Tonight 7 pm";
 if (diff === 1) return "Tomorrow 7 pm";
 if (diff < 7) return `${FULL_DOW[d.getDay()]} 7 pm`;
 return `${DOW[d.getDay()]} ${d.getDate()} ${MON[d.getMonth()]} 7 pm`;
}
function refreshChips() {
 const used = new Set();
 const current = $("ride-time").value;
 document.querySelectorAll("#ride-time-chips .chip[data-chip]").forEach(chip => {
  const value = toLocalInput(chipTarget(chip.dataset.chip));
  chip.textContent = chipLabel(chip.dataset.chip, parseLocal(value));
  chip.title = `Leave ${friendlyDateTime(value)}`;
  chip.hidden = used.has(value); // after 6:45 pm "Tonight" becomes "Tomorrow": hide the duplicate
  chip.setAttribute("aria-checked", String(current === value)); // single choice → radio (roving tabindex)
  used.add(value);
 });
 rovingChips($("ride-time-chips"), "radio");
}
document.querySelectorAll("#ride-time-chips .chip[data-chip]").forEach(chip => chip.addEventListener("click", () => {
 const input = $("ride-time");
 input.value = toLocalInput(chipTarget(chip.dataset.chip)); // recomputed at click time
 input.removeAttribute("aria-invalid");
 input.classList.remove("prefilled");
 refreshChips();
 syncRideBack();
 say(rideStatus, "");
}));
$("ride-time").addEventListener("input", refreshChips);

// size stepper
function setSize(n) {
 const v = Math.max(2, Math.min(8, Math.round(Number(n) || 4)));
 $("ride-size").value = String(v);
 $("ride-size-hint").textContent = `You + ${plural(v - 1, "other")}`;
 $("ride-size-dec").disabled = v <= 2;
 $("ride-size-inc").disabled = v >= 8;
}
$("ride-size-dec").addEventListener("click", () => setSize(Number($("ride-size").value) - 1));
$("ride-size-inc").addEventListener("click", () => setSize(Number($("ride-size").value) + 1));
$("ride-size").addEventListener("change", () => setSize($("ride-size").value));

/** Prefill from the board filter: area + a sensible time for the chosen day. */
function sheetDefaults() {
 const kind = board.day === "tomorrow" ? "tomorrow" : "tonight";
 let dep = toLocalInput(chipTarget(kind));
 // a chosen day and/or "around" time from the filter, when it's a valid departure
 const base = board.day === "today" || board.day === "any" ? isoDate(nowKL())
  : board.day === "tomorrow" ? isoDate(new Date(nowKL().getTime() + 86400000)) : isIsoDate(board.day) ? board.day : null;
 const at = board.time === "around" ? board.around : TIME_RANGES[board.time] && TIME_RANGES[board.time][0] ? TIME_RANGES[board.time][0] : null;
 if (base && (at || isIsoDate(board.day))) {
  const want = `${base}T${at || "19:00"}`;
  if (!departureProblem(want)) dep = want;
 }
 return { destinationArea: board.area || (board.restaurant && board.restaurant.area) || "", departureDateTime: dep, pickupPoint: board.pickup || "",
  restaurantId: board.restaurant ? board.restaurant.id : "", restaurantName: board.restaurant ? board.restaurant.name : "" };
}

/** Prefill the sheet (board filter, assistant fill_carpool, AI describe). Only non-empty values overwrite. Returns names filled. */
function fillRideForm(v, mark) {
 const filled = [];
 const put = (id, value, name) => {
  if (value == null || String(value).trim() === "") return;
  const input = $(id);
  input.value = String(value);
  if (mark) input.classList.add("prefilled");
  input.removeAttribute("aria-invalid");
  filled.push(name);
 };
 put("ride-destination", v.destinationArea, "destination");
 if (v.restaurantId) { setRideRestaurant({ id: v.restaurantId, name: v.restaurantName, area: v.destinationArea }); filled.push("restaurant"); }
 put("ride-time", v.departureDateTime ? String(v.departureDateTime).slice(0, 16) : null, "time");
 if (v.preferredGroupSize != null && String(v.preferredGroupSize).trim() !== "") { setSize(v.preferredGroupSize); if (mark) $("ride-size").classList.add("prefilled"); filled.push("group size"); }
 put("ride-pickup", v.pickupPoint, "meeting point");
 if (v.returnBy) { $("ride-back-on").checked = true; $("ride-return").dataset.touched = "1"; }
 put("ride-return", v.returnBy ? String(v.returnBy).slice(0, 5) : null, "ride-back time");
 syncRideBack();
 refreshChips();
 return filled;
}
// kept for older callers (plan.js / assistant.js v2 names)
function fillTripForm(v) { openRideSheet(v, true); return []; }

// A ride to a restaurant keeps its id, so the server can match by the restaurant's 300 m drop-off cluster.
const DROPOFF_HINT = "Pick one to be matched with rides going within about a 300 m walk of it.";
function setRideRestaurant(r) {
 const label = r ? (r.label || (r.name ? (r.area ? `${r.name} · ${r.area}` : r.name) : "")) : "";
 $("ride-restaurant-id").value = r ? r.id : "";
 $("ride-restaurant-id").dataset.label = label;
 $("ride-restaurant").value = label;
 if (r && r.area && !tidyText($("ride-destination").value)) $("ride-destination").value = r.area; // picking it fills the area
 $("ride-dropoff-note").textContent = r
  ? `Drop-off near ${r.name || "this restaurant"}: we'll match you with rides going within about a 300 m walk (approximate, check access).`
  : DROPOFF_HINT;
}
$("ride-restaurant").addEventListener("input", () => {
 // typing something else means it's no longer that restaurant
 if ($("ride-restaurant-id").value && tidyText($("ride-restaurant").value) !== $("ride-restaurant-id").dataset.label) {
  $("ride-restaurant-id").value = "";
  $("ride-dropoff-note").textContent = DROPOFF_HINT;
 }
});
$("ride-restaurant").addEventListener("change", () => {
 const hit = restaurantChoices.get(tidyText($("ride-restaurant").value).toLowerCase());
 if (hit) setRideRestaurant(hit);
});
attachRestaurantSearch($("ride-restaurant"), $("ride-restaurant-list"));

function resetSheet() {
 setRideRestaurant(null);
 $("ride-form").reset();
 $("ride-form").querySelectorAll(".prefilled, [aria-invalid]").forEach(n => { n.classList.remove("prefilled"); n.removeAttribute("aria-invalid"); });
 setSize(4);
 delete $("ride-return").dataset.touched;
 syncRideBack();
 $("ride-describe").hidden = true;
 $("ride-describe-toggle").setAttribute("aria-expanded", "false");
 $("ride-describe-result").replaceChildren();
 say($("ride-describe-status"), "");
 say(rideStatus, "");
 showSheetStep("form");
}
function showSheetStep(step) {
 $("ride-step-form").hidden = step !== "form";
 $("ride-step-matches").hidden = step !== "matches";
}
/** Open "Start a ride". `prefill` = {destinationArea, departureDateTime, preferredGroupSize, pickupPoint, returnBy}. */
function openRideSheet(prefill, markPrefilled) {
 resetSheet();
 refreshTimeBounds();
 fillRideForm(Object.assign({}, prefill || sheetDefaults()), !!markPrefilled);
 if (!sheet.open) { if (typeof sheet.showModal === "function") sheet.showModal(); else sheet.setAttribute("open", ""); }
 fillPickupFromResidence();
 const first = !$("ride-destination").value ? $("ride-destination") : !$("ride-time").value ? $("ride-time") : $("ride-submit");
 first.focus();
}
/** Pickup defaults to your residence from Settings (e.g. KK8) when nothing else filled it. */
let myResidence = null; // { user, value } cached per signed-in student
async function fillPickupFromResidence() {
 const me = currentUser();
 if (!me || $("ride-pickup").value) return;
 if (!myResidence || myResidence.user !== me) {
  try { const s = await api("/auth/settings"); myResidence = { user: me, value: String((s && s.settings && s.settings.residence) || "").trim() }; }
  catch (e) { return; } // no residence: the field stays empty and optional
 }
 if (myResidence.value && !$("ride-pickup").value && sheet.open) $("ride-pickup").value = myResidence.value;
}
document.addEventListener("fnf:profile-updated", () => { myResidence = null; });
function closeRideSheet() { if (sheet.open) sheet.close(); }
$("start-ride-btn").addEventListener("click", () => openRideSheet(sheetDefaults()));
$("ride-close").addEventListener("click", closeRideSheet);
$("ride-cancel").addEventListener("click", closeRideSheet);
sheet.addEventListener("click", e => { if (e.target === sheet) closeRideSheet(); }); // backdrop
$("ride-back").addEventListener("click", () => { showSheetStep("form"); $("ride-submit").focus(); });

function readRide() {
 return {
  destinationArea: tidyText($("ride-destination").value),
  restaurantText: tidyText($("ride-restaurant").value),
  departureDateTime: $("ride-time").value,
  size: $("ride-size").value.trim(),
  pickupPoint: $("ride-pickup").value.trim().replace(/\s+/g, " "),
  meetNote: tidyText($("ride-meet").value),
  returnBy: $("ride-back-on").checked ? $("ride-return").value : "",
  restaurantId: $("ride-restaurant-id").value || ""
 };
}
// ---------- ride back together (team only) ----------
/** Show the time only when riding back; suggest 2 hours after departure until the user picks their own. */
function syncRideBack() {
 const on = $("ride-back-on").checked;
 $("ride-return-field").hidden = !on;
 if (!on || $("ride-return").dataset.touched) return;
 const dep = parseLocal($("ride-time").value);
 if (!dep) return;
 const back = new Date(dep.getTime() + 2 * 3600000);
 $("ride-return").value = String(back.getHours()).padStart(2, "0") + ":" + String(back.getMinutes()).padStart(2, "0");
}
$("ride-back-on").addEventListener("change", () => { syncRideBack(); if ($("ride-back-on").checked) $("ride-return").focus(); });
$("ride-return").addEventListener("input", () => { $("ride-return").dataset.touched = "1"; });
$("ride-time").addEventListener("input", syncRideBack);

function rideProblem(t) {
 if ($("ride-back-on").checked && !t.returnBy) return ["ride-return", "When will you leave the restaurant? Pick a time, or untick Ride back together."];
 if (t.destinationArea.length < 2) return ["ride-destination", "Where are you going? Type an area, e.g. SS2."];
 if (t.destinationArea.length > 80 || !SAFE_TEXT.test(t.destinationArea))
  return ["ride-destination", "Use letters, numbers, spaces and - ' . , & / ( ) only in the destination."];
 const dp = departureProblem(t.departureDateTime);
 if (dp) return ["ride-time", dp];
 if (!/^\d+$/.test(t.size) || +t.size < 2 || +t.size > 8) return ["ride-size", "Group size is 2 to 8 people, including you."];
 if (t.restaurantText && !t.restaurantId) return ["ride-restaurant", "Pick the restaurant from the suggestions so we know which branch you mean, or clear it."];
 if (!t.pickupPoint) return ["ride-pickup", "Where will everyone meet? Pick a meeting point, e.g. KK8 or Main Gate."];
 if (t.pickupPoint.length > 40 || !SAFE_TEXT.test(t.pickupPoint))
  return ["ride-pickup", "Meeting point: up to 40 letters/numbers, e.g. KK8 or Main Gate."];
 const mp = meetNoteProblem(t.meetNote);
 if (mp) return ["ride-meet", mp];
 return null;
}

$("ride-form").addEventListener("submit", e => { e.preventDefault(); createRide(false, $("ride-submit")); });
$("ride-force").addEventListener("click", () => createRide(true, $("ride-force")));

async function createRide(force, btn) {
 const st = force ? $("ride-matches-status") : rideStatus;
 if (!requireSignIn(st, "start a ride")) return;
 const t = readRide();
 const problem = rideProblem(t);
 if (problem) { showSheetStep("form"); showProblem(rideStatus, problem); return; }
 const body = { destinationArea: t.destinationArea, departureDateTime: t.departureDateTime, preferredGroupSize: Number(t.size) };
 body.pickupPoint = t.pickupPoint;
 if (t.meetNote) body.meetNote = t.meetNote;
 if (t.returnBy) body.returnBy = t.returnBy;
 if (t.restaurantId) body.restaurantId = t.restaurantId;
 if (force) body.force = true;
 say(rideStatus, "");
 await withBusy(btn, "Starting…", async () => {
  try {
   const g = await api("/carpools", { method: "POST", body });
   closeRideSheet();
   say($("board-status"), `Your ride to ${rideName(g)} is on the board — others heading there can join now.`, "ok");
   await refreshMyGroups();
   loadBoard(true);
   showMyGroup(g.groupId);
  } catch (err) { handleCreateError(err, t); }
 });
}

function handleCreateError(err, t) {
 if (err.code === "MATCHES_EXIST") {
  const matches = Array.isArray(err.body.matches) ? err.body.matches : [];
  $("ride-matches-msg").replaceChildren(el("strong", null, err.message || `Rides to ${t.destinationArea} already leave around then.`),
   el("br"), el("span", "muted", "Joining splits the fare more ways — cheaper for everyone."));
  $("ride-matches").replaceChildren(...matches.map(m => rideCard(m, { why: true, joinLabel: "Join instead" })));
  say($("ride-matches-status"), "");
  showSheetStep("matches");
  const firstJoin = $("ride-matches").querySelector("button");
  (firstJoin || $("ride-force")).focus();
 } else if (err.code === "DUPLICATE_GROUP" || err.code === "TIME_CONFLICT") {
  showSheetStep("form");
  say(rideStatus, err.message, "error", [smallButton("Show my trip", () => { closeRideSheet(); showMyGroup(err.body.groupId); })]);
 } else {
  showSheetStep("form");
  say(rideStatus, err.message, "error");
 }
}

// ---------- "✨ Type it instead" → /api/ai/interpret-carpool (fills the sheet, never creates) ----------
$("ride-describe-toggle").addEventListener("click", () => {
 const box = $("ride-describe");
 box.hidden = !box.hidden;
 $("ride-describe-toggle").setAttribute("aria-expanded", String(!box.hidden));
 if (!box.hidden) $("ride-describe-text").focus();
});
$("ride-describe-text").addEventListener("keydown", e => {
 if (e.key === "Enter" && !e.shiftKey && !e.isComposing) { e.preventDefault(); $("ride-describe-btn").click(); }
});
$("ride-describe-btn").addEventListener("click", () => {
 const text = $("ride-describe-text").value.trim();
 const st = $("ride-describe-status");
 if (text.length < 3) { say(st, "Describe your trip first, e.g. “Friday 7pm from KK8 to Mid Valley, 3 of us”.", "error"); $("ride-describe-text").focus(); return; }
 withBusy($("ride-describe-btn"), "Reading…", async () => {
  say(st, "Reading your description — this can take up to ~10 seconds…");
  try {
   const r = await api("/ai/interpret-carpool", { method: "POST", body: { text } }) || {};
   say(st, "");
   showInterpretation(r);
  } catch (err) { say(st, `${err.message} — you can still fill it in below.`, "error"); }
 });
});
function showInterpretation(r) {
 const filled = fillRideForm(r, true);
 const fallback = !r.ok || r.manualFallback;
 const banner = el("div", "ai-banner " + (fallback ? "ai-fallback" : "ai-ok"));
 banner.append(el("strong", null, filled.length ? `Filled in ${filled.join(", ")} — check below.` : "I couldn't fill anything in — please use the fields below."));
 if (r.message) banner.append(el("span", null, r.message));
 const assumptions = Array.isArray(r.assumptions) ? r.assumptions.filter(Boolean) : [];
 if (assumptions.length) {
  const ul = el("ul", "assumptions");
  assumptions.forEach(a => ul.append(el("li", null, String(a))));
  banner.append(ul);
 }
 $("ride-describe-result").replaceChildren(banner);
}

// =====================================================================================
// YOUR TRIPS — GET /carpools/groups → trip cards (countdown, avatars, fare split, chat)
// =====================================================================================
const BASE_TITLE = document.title;
let myGroups = [];
let groupsSeq = 0;
const groupsPoller = makePoller(loadMyGroups, 20000); // #33 poll every 20 s while signed in (#38 pauses when hidden)

function refreshMyGroups() { return loadMyGroups(); }

let groupsInflight = 0;
async function loadMyGroups() {
 const user = currentUser();
 if (!user) { renderSignedOutGroups(); return; }
 const seq = ++groupsSeq;
 groupsInflight++;
 try {
  const groups = await api("/carpools/groups");
  if (seq !== groupsSeq || currentUser() !== user) return;
  myGroups = Array.isArray(groups) ? groups : [];
  groupsLoaded = true;
  if ($("my-rides-status").classList.contains("status-error")) say($("my-rides-status"), "");
  renderMyGroups();
  if (typeof chatOnGroupsRefreshed === "function") chatOnGroupsRefreshed(myGroups);
 } catch (err) {
  if (seq !== groupsSeq || err.status === 401) return;
  if (err.status === 0) { // the connection banner says it once; keep the cards, or a quiet placeholder
   if (!groupsLoaded) $("my-rides").replaceChildren(el("p", "trips-empty", "Your trips show up here as soon as we're back online."));
   return;
  }
  if (!groupsLoaded) $("my-rides").replaceChildren();
  say($("my-rides-status"), `Couldn't load your trips: ${err.message}`, "error", [smallButton("Try again", () => loadMyGroups())]);
 } finally { groupsInflight--; }
}
let groupsLoaded = false;
/** Reserve the trip card's space while the first load is in flight (no layout jump on slow phones). */
function showTripsSkeleton() {
 groupsLoaded = false;
 const sk = el("div", "skeleton trip-skeleton");
 sk.setAttribute("aria-hidden", "true");
 const h = Number(store.get(tripsHeightKey(), 0)); // last height on this device: no jump when the cards arrive
 if (h > 0 && h < 1200) sk.style.height = h + "px";
 $("my-rides").replaceChildren(sk);
}
const tripsHeightKey = () => "fnf_trips_h_" + (currentUser() || "guest") + (window.innerWidth <= 860 ? "_n" : "_w");
function rememberTripsHeight() {
 const h = $("my-rides").offsetHeight;
 if (h > 0) store.set(tripsHeightKey(), h);
}

function renderSignedOutGroups() {
 myGroups = [];
 const box = el("div", "trips-empty");
 box.append(el("p", null, "Sign in to see your trips and their group chats."), smallButton("Sign in", openAuthPanel, "button small outline"));
 $("my-rides").replaceChildren(box);
 $("my-rides-count").textContent = "";
 updateTitleBadge(0);
}

// --- per-viewer local state: seen message counts (#33) and hidden members (#17) ---
const seenKey = () => "fnf_seen_" + currentUser();
const hiddenKey = () => "fnf_hidden_" + currentUser();
function hiddenMembers() { const v = store.get(hiddenKey(), []); return Array.isArray(v) ? v : []; }
function isHiddenMember(id) { return hiddenMembers().includes(id); }
/** #17 block = hide this member's messages for me only (localStorage per viewer). */
function setHiddenMember(id, hide) {
 const list = hiddenMembers().filter(x => x !== id);
 if (hide) list.push(id);
 store.set(hiddenKey(), list);
 document.dispatchEvent(new CustomEvent("fnf:people-changed"));
 document.querySelectorAll(".hide-toggle").forEach(b => { if (b.dataset.member === id) setHideLabel(b, hide); });
 if (typeof chatApplyHidden === "function") chatApplyHidden(id, hide);
}
/** Reports you sent from this device: shown as "Reported" on the person and listed in Social. */
const reportedKey = () => "fnf_reported_" + currentUser();
function reportedPeople() { const v = store.get(reportedKey(), []); return Array.isArray(v) ? v : []; }
function isReported(id) { return reportedPeople().some(x => x && x.id === id); }
function markReported(id, groupId, reportId) {
 const list = reportedPeople().filter(x => x && x.id !== id);
 list.push({ id, groupId, reportId: reportId || "", at: toLocalInput(nowKL()) }); // Malaysia wall clock, like the server stamps
 store.set(reportedKey(), list.slice(-50));
 document.dispatchEvent(new CustomEvent("fnf:people-changed"));
}
function personName(id) {
 const p = window.fnfProfileCache && window.fnfProfileCache[id];
 return p && p.displayName ? p.displayName : "this student";
}
function setHideLabel(btn, hidden) {
 btn.textContent = hidden ? "Show messages" : "Hide messages";
 btn.setAttribute("aria-pressed", String(hidden));
}
function markGroupSeen(groupId, count) {
 const seen = store.get(seenKey(), {});
 seen[groupId] = Math.max(seen[groupId] || 0, count || 0);
 store.set(seenKey(), seen);
}
function computeUnread() {
 const seen = store.get(seenKey(), {});
 const next = {}, unread = {};
 myGroups.forEach(g => {
  const count = g.messageCount || 0;
  const open = typeof activeChatGroupId === "function" && activeChatGroupId() === g.groupId && !document.hidden;
  // never lower what was read: a stale count from an older refresh must not resurrect "1 new"
  next[g.groupId] = (seen[g.groupId] == null || open) ? Math.max(count, seen[g.groupId] || 0) : seen[g.groupId];
  unread[g.groupId] = Math.max(0, count - next[g.groupId]);
 });
 store.set(seenKey(), next); // also prunes groups we're no longer in
 return unread;
}
function updateTitleBadge(total) { document.title = total > 0 ? `(${total}) ${BASE_TITLE}` : BASE_TITLE; }

function renderMyGroups() {
 const box = $("my-rides");
 const unread = computeUnread();
 let total = 0;
 const active = myGroups.filter(isActive).length;
 $("my-rides-count").textContent = myGroups.length ? String(active || myGroups.length) : "";
 if (myGroups.length === 0) {
  const empty = el("div", "trips-empty");
  empty.append(el("p", null, "No trips yet. Join a ride on the board, or start your own — it shows up here with its group chat."));
  $("my-rides").replaceChildren(empty);
  updateTitleBadge(0);
  rememberTripsHeight();
  return;
 }
 const existing = {};
 box.querySelectorAll(":scope > .trip-card").forEach(c => { existing[c.dataset.groupId] = c; });
 const sorted = myGroups.slice().sort((a, b) => (isActive(b) - isActive(a)) || String(a.departureDateTime).localeCompare(String(b.departureDateTime)));
 const nodes = sorted.map(g => {
  const sig = groupSignature(g);
  const old = existing[g.groupId];
  let card;
  // keep a card whose data didn't change, or that the user is typing in (don't wipe a half-typed fare)
  if (old && (old.dataset.sig === sig || cardIsBusy(old))) card = old;
  else {
   card = tripCard(g);
   card.dataset.sig = sig;
   if (old) {
    const oldSt = old.querySelector(".card-status"), newSt = card.querySelector(".card-status");
    if (oldSt && newSt) newSt.replaceWith(oldSt);
    const wasOpen = old.querySelector("details.trip-members");
    if (wasOpen && wasOpen.open) card.querySelector("details.trip-members").open = true;
    const wasMore = old.querySelector("details.trip-more");
    if (wasMore && wasMore.open && card.querySelector("details.trip-more")) card.querySelector("details.trip-more").open = true;
   }
  }
  const cd = card.querySelector(".countdown"); // the countdown ticks without rebuilding the card
  if (cd) { cd.textContent = countdownText(g); cd.classList.toggle("soon", leavingSoon(g)); }
  setUnreadBadge(card, unread[g.groupId] || 0);
  total += unread[g.groupId] || 0;
  return card;
 });
 syncChildren(box, nodes);
 updateTitleBadge(total);
 rememberTripsHeight();
 checkRideReminders();
}
function cardIsBusy(card) {
 if (card.querySelector(".confirm-row, .inline-form, .share-row")) return true;
 if (card.contains(document.activeElement) && document.activeElement.matches("input, textarea")) return true;
 const fare = card.querySelector(".fare-form input");
 return !!(fare && fare.value);
}
function syncChildren(box, nodes) {
 nodes.forEach((n, i) => { if (box.children[i] !== n) box.insertBefore(n, box.children[i] || null); });
 while (box.children.length > nodes.length) box.lastElementChild.remove();
}
function groupSignature(g) {
 return JSON.stringify([currentUser(), g.status, g.closedReason, g.departureDateTime, g.capacity, g.memberCount,
  g.memberUserIds, g.creatorId, g.pickupPoint, g.returnBy, g.chatOpen, g.destinationArea, g.restaurantName,
  g.fareTotal, g.farePerPerson, fareEstimateLabel(g), "fareTotal" in g, g.returnAt, g.backRiders, g.ownWay, g.backFareTotal,
  g.meetNote, g.verifiedMemberIds]);
}
function setUnreadBadge(card, n) {
 const badge = card.querySelector(".unread-badge");
 if (!badge) return;
 badge.hidden = n === 0;
 badge.textContent = n > 9 ? "9+" : String(n);
 const chatBtn = card.querySelector(".chat-btn");
 if (chatBtn) chatBtn.setAttribute("aria-label", n ? `Open chat, ${plural(n, "unread message")}` : "Open chat");
}
function countdownText(g) {
 if (g.status === "DEPARTED") return "Trip time";
 if (g.status === "CLOSED") return g.closedReason === "TRIP_FINISHED" ? "Trip finished" : "Closed";
 const m = minutesUntil(g.departureDateTime);
 if (m != null && m >= COUNTDOWN_MAX_MIN) return dayWord(g.departureDateTime);
 const lv = leavesInText(g);
 return lv ? capitalise(lv.replace(/^in /, "Leaves in ")) : friendlyDateTime(g.departureDateTime);
}
function statusPill(g) {
 const map = { OPEN: ["Open", "open"], FULL: ["Full", "full"], DEPARTED: ["Departed", "departed"], CLOSED: ["Closed", "closed"] };
 const [text, cls] = map[g.status] || [g.status || "", "closed"];
 return el("span", "pill pill-" + cls, text);
}

function tripCard(g) {
 const me = currentUser();
 const creator = g.creatorId === me;
 const card = el("article", "trip-card");
 card.dataset.groupId = g.groupId;
 card.tabIndex = -1;
 card.setAttribute("aria-label", `Trip to ${rideName(g)}, ${departureLabel(g)}`);

 // destination + countdown on one line; a status pill only when it isn't simply "open"
 const top = el("div", "trip-top");
 top.append(el("h3", "trip-dest", rideName(g)));
 const right = el("span", "trip-top-right");
 if (g.status !== "OPEN") right.append(statusPill(g));
 right.append(el("span", "countdown" + (leavingSoon(g) ? " soon" : ""), countdownText(g)));
 top.append(right);
 const when = [departureLabel(g)];
 if (g.restaurantName && g.destinationArea) when.push(g.destinationArea);
 if (g.pickupPoint) when.push(meetWords(g, false));
 card.append(top, el("p", "trip-when", when.join(" · ")));

 // people: organiser first; earlier avatars sit on top so every corner badge stays visible
 const people = el("div", "trip-people");
 const avs = el("span", "avatars");
 const ids = (Array.isArray(g.memberUserIds) ? g.memberUserIds : []).slice()
  .sort((a, b) => (b === g.creatorId) - (a === g.creatorId));
 const shown = ids.slice(0, 6);
 if (typeof warmDisplayNameCache === "function") warmDisplayNameCache(shown);
 shown.forEach((id, i) => {
  const a = avatarNode(id, { me: id === me, creator: id === g.creatorId });
  a.style.zIndex = String(shown.length - i);
  avs.append(a);
 });
 if (ids.length > shown.length) avs.append(el("span", "avatar avatar-more", `+${ids.length - shown.length}`));
 avs.setAttribute("aria-hidden", "true");
 const going = g.memberCount != null ? g.memberCount : ids.length;
 const ptext = `${going} of ${g.capacity} going` + (g.status === "OPEN" && g.seatsLeft > 0 ? ` · ${plural(g.seatsLeft, "seat")} left` : "");
 people.append(avs, el("span", "people-text", ptext));
 card.append(people);

 if (g.status === "DEPARTED") card.append(el("p", "trip-note", g.returnAt
  ? "Trip time — the chat stays open until an hour after the ride back."
  : "Trip time — the chat stays open for 3 hours so you can find each other."));
 if (g.status === "CLOSED") card.append(el("p", "trip-note closed", g.closedReason === "TRIP_FINISHED"
  ? "Trip finished. The chat was deleted; this card disappears after 24 hours." : "This group closed and its chat was deleted."));

 // rides plan #2: what matters on the day up front (time, place, people, Chat); the rest under "Details".
 // A real fare someone entered, and a ride-back question you haven't answered, stay up front.
 const realFare = typeof g.fareTotal === "number";
 const fare = fareBlock(g, card);
 if (fare && realFare) card.append(fare);
 const back = rideBackBlock(g, card);
 const undecided = !!back && isActive(g) && !(g.backRiders || []).includes(me) && !(g.ownWay || []).includes(me);
 if (back && undecided) card.append(back);

 const actions = el("div", "trip-actions");
 if (isActive(g) && g.chatOpen !== false) {
  const chatBtn = el("button", "button small chat-btn", "Chat"); chatBtn.type = "button";
  const badge = el("span", "unread-badge"); badge.hidden = true;
  chatBtn.append(badge);
  chatBtn.addEventListener("click", () => openChat(g));
  actions.append(chatBtn);
 }
 if (g.status === "OPEN" && g.seatsLeft > 0) // rides plan #6: empty seats fill fastest through friends
  actions.append(smallButton("Invite friends", () => shareRow(card, inviteText(g), rideLink(g.groupId)), "button small outline"));
 card.append(actions);

 // Details: everything stays, but in small labelled sections (Fare / Ride back / Reminder / Members)
 // on one soft panel, so the eye can find one thing at a time. The manage buttons sit under it.
 const more = el("details", "trip-more");
 more.append(el("summary", null, "Details"));
 const panel = el("div", "trip-panel");
 const section = (label, body) => {
  const s = el("section", "trip-sec");
  s.append(el("h4", "trip-sec-k", label), body);
  panel.append(s);
 };
 if (fare && !realFare) section("Fare", fare);
 if (back && !undecided) section("Ride back", back);
 if (g.status === "OPEN" || g.status === "FULL") section("Reminder", reminderToggle(g));
 const manage = el("div", "trip-manage");
 if (isActive(g)) manage.append(smallButton("Share trip with a friend", () => shareRow(card, tripText(g), null), "button small outline"));
 if (creator && (g.status === "OPEN" || g.status === "FULL")) manage.append(smallButton("Edit", () => openEditForm(card, g), "button small outline"));
 if (isActive(g)) manage.append(smallButton("Leave", () => askLeave(card, g, creator), "button small danger push"));
 const details = el("details", "trip-members");
 const n = (g.memberUserIds || []).length;
 const sum = el("summary", null, `Members (${n})`);
 details.append(sum, membersList(g, me, creator, card));
 if (n <= 1 && isActive(g)) details.append(el("p", "field-hint", "Just you so far. When others join, you can hide their messages or report them here, or by tapping their photo."));
 const membersSec = el("section", "trip-sec trip-sec-members");
 membersSec.append(details);
 panel.append(membersSec);
 more.append(panel);
 if (manage.childElementCount) more.append(manage);
 card.append(more);
 const st = statusLine(); st.classList.add("card-status"); st.dataset.extraClass = "card-status";
 card.append(st);
 return card;
}

// ---------- ride back together: POST /carpools/{id}/ride-back {"riding": true|false}; /back-fare like /fare ----------
/** Who rides back with the group, my own choice, and the ride-back fare split among the riders only. */
function rideBackBlock(g, card) {
 if (!g.returnAt || !Array.isArray(g.backRiders)) return null;
 const me = currentUser();
 const riders = g.backRiders, own = Array.isArray(g.ownWay) ? g.ownWay : [];
 const total = g.memberCount || (g.memberUserIds || []).length || riders.length;
 const box = el("div", "ride-back");
 const head = el("p", "ride-back-head");
 head.append(el("span", "fare-k", "Ride back "), `around ${friendlyClock(String(g.returnAt).slice(11, 16))} · `,
  el("strong", null, `${riders.length} of ${total} riding back`));
 const undecided = total - riders.length - own.length;
 const extra = [own.length ? `${own.length} making their own way` : "", undecided > 0 ? `${undecided} not said yet` : ""].filter(Boolean);
 if (extra.length) head.append(el("span", "ride-back-extra", " · " + extra.join(" · ")));
 box.append(head);
 if (isActive(g)) {
  const choice = el("div", "ride-back-choice");
  choice.setAttribute("role", "group");
  choice.setAttribute("aria-label", "Are you riding back with the group?");
  const mine = riders.includes(me) ? true : own.includes(me) ? false : null;
  const pick = (label, riding) => {
   const b = el("button", "chip", label); b.type = "button";
   b.setAttribute("aria-pressed", String(mine === riding));
   b.addEventListener("click", () => {
    if (mine === riding) return;
    withBusy(b, "Saving…", async () => {
     try { await postGroupUpdate(g, "ride-back", { riding }); }
     catch (err) { say(cardStatus(card), err.message, "error"); }
    });
   });
   return b;
  };
  choice.append(pick("I'm riding back", true), pick("I'll make my own way", false));
  box.append(choice);
 }
 if (typeof g.backFareTotal === "number") {
  const n = Math.max(riders.length, 1);
  const each = typeof g.backFarePerPerson === "number" ? g.backFarePerPerson : Math.ceil((g.backFareTotal / n) * 20 - 1e-9) / 20;
  const line = el("p", "fare-split");
  line.append(el("span", "fare-k", "Ride-back fare "), `${rm(g.backFareTotal)} ÷ ${n} = `, el("strong", null, `${rm(each)} each`));
  if (isActive(g)) line.append(" ", smallButton("Change", () => box.replaceWith(fareForm(g, card, g.backFareTotal, true)), "link-btn"));
  box.append(line);
 } else if (isActive(g) && riders.length) {
  box.append(smallButton("Booked the ride back? Split its fare", () => box.replaceWith(fareForm(g, card, null, true)), "link-btn fare-open"));
 }
 return box;
}
/** POST to a group action and refresh my rides with the answer (the SYSTEM message lands in the chat). */
async function postGroupUpdate(g, action, body) {
 const updated = await api(`/carpools/${encodeURIComponent(g.groupId)}/${action}`, { method: "POST", body });
 if (updated && updated.groupId) {
  const i = myGroups.findIndex(x => x.groupId === updated.groupId);
  if (i >= 0) myGroups[i] = updated;
 }
 const card = $("my-rides").querySelector(`.trip-card[data-group-id="${CSS.escape(g.groupId)}"]`);
 if (card) { card.querySelectorAll(".fare-form input").forEach(i => { i.value = ""; }); card.dataset.sig = ""; }
 renderMyGroups();
 refreshMyGroups();
 if (typeof chatKick === "function") chatKick(g.groupId);
}

// ---------- fare split: POST /carpools/{id}/fare {"total": 18.40}; null clears ----------
/** One compact line: the real split once someone entered it, otherwise the estimate + "Enter the real fare". */
function fareBlock(g, card) {
 const supported = "fareTotal" in g; // v3 field; when absent the backend can't split yet → estimate only
 const est = fareEstimateLabel(g);
 if (!supported && !est) return null;
 const box = el("div", "fare");
 const total = typeof g.fareTotal === "number" ? g.fareTotal : null;
 const n = g.memberCount || (g.memberUserIds || []).length || 1;
 if (supported && total != null) {
  const each = typeof g.farePerPerson === "number" ? g.farePerPerson : Math.ceil((total / n) * 20 - 1e-9) / 20; // round up to 5 sen
  const line = el("p", "fare-split");
  line.append(el("span", "fare-k", "Grab fare "), `${rm(total)} ÷ ${n} = `, el("strong", null, `${rm(each)} each`));
  if (isActive(g)) {
   const change = smallButton("Change", () => box.replaceWith(fareForm(g, card, total)), "link-btn");
   change.setAttribute("aria-label", "Change the Grab fare");
   line.append(" ", change);
  }
  box.append(line, el("p", "fare-est", "Pay whoever booked — no money goes through this app."));
  return box;
 }
 if (est) box.append(el("p", "fare-est", fareWords(g)));
 if (supported && isActive(g)) box.append(smallButton("Booked the Grab? Split the real fare", () => box.replaceWith(fareForm(g, card, null)), "link-btn fare-open"));
 return box;
}
function fareForm(g, card, current, back) {
 const wrap = el("div", "fare");
 const form = el("form", "fare-form");
 form.noValidate = true;
 const id = (back ? "back-fare-" : "fare-") + String(g.groupId).replace(/[^A-Za-z0-9-]/g, "");
 const label = el("label", null, back ? (current != null ? "Correct the ride-back fare" : "Total ride-back fare")
  : current != null ? "Correct the total Grab fare" : "Total Grab fare");
 label.htmlFor = id;
 const row = el("div", "fare-input");
 const input = el("input"); input.id = id; input.type = "number"; input.min = "0.50"; input.max = "500"; input.step = "0.01";
 input.inputMode = "decimal"; input.placeholder = "0.00";
 if (current != null) input.value = String(current);
 const btn = el("button", "button small", "Split"); btn.type = "submit";
 row.append(el("span", "rm", "RM"), input, btn,
  smallButton("Cancel", () => { input.value = ""; renderMyGroupsNow(card); }, "button small quiet"));
 const st = statusLine();
 form.append(label, row);
 if (current != null) {
  form.append(smallButton("Clear the fare for everyone", () => confirmRow(form, "Clear the fare for everyone?", "Clear", async r => {
   try { await postFare(g, null, back); r.remove(); } catch (err) { r.remove(); say(st, err.message, "error"); }
  }), "link-btn danger fare-clear"));
 }
 form.append(st);
 form.addEventListener("submit", e => {
  e.preventDefault();
  const v = Number(input.value);
  if (!input.value || !isFinite(v) || v < 0.5 || v > 500 || !/^\d+(\.\d{1,2})?$/.test(input.value.trim())) { say(st, "Enter the total fare in RM (0.50–500, up to 2 decimals), e.g. 18.40.", "error"); input.focus(); return; }
  withBusy(btn, "Saving…", async () => {
   try { await postFare(g, Math.round(v * 100) / 100, back); }
   catch (err) { say(st, err.status === 404 && !err.code ? "Fare splitting isn't available on this server yet." : err.message, "error"); }
  });
 });
 wrap.append(form);
 setTimeout(() => { if (input.isConnected) input.focus(); }, 0);
 return wrap;
}
function renderMyGroupsNow(card) { card.dataset.sig = ""; renderMyGroups(); }
async function postFare(g, total, back) {
 const updated = await api(`/carpools/${encodeURIComponent(g.groupId)}/${back ? "back-fare" : "fare"}`, { method: "POST", body: { total } });
 if (updated && updated.groupId) {
  const i = myGroups.findIndex(x => x.groupId === updated.groupId);
  if (i >= 0) myGroups[i] = updated;
 }
 const card = $("my-rides").querySelector(`.trip-card[data-group-id="${CSS.escape(g.groupId)}"]`);
 if (card) { card.querySelectorAll(".fare-form input").forEach(i => { i.value = ""; }); card.dataset.sig = ""; }
 renderMyGroups();
 refreshMyGroups();
 if (typeof chatKick === "function") chatKick(g.groupId); // the SYSTEM message shows up in the chat
}

/** #34 members: creator ★, "you", per-member Hide messages / Report / Remove (creator only). */
function membersList(g, me, creator, card) {
 const ul = el("ul", "member-list");
 const ids = g.memberUserIds || [];
 if (typeof warmDisplayNameCache === "function") warmDisplayNameCache(ids);
 ids.forEach(id => {
  const li = el("li", "member");
  li.dataset.memberId = id;
  const profile = window.fnfProfileCache[id];
  const name = profile ? profile.displayName : "UM student";
  li.append(profileAvatarButton(id, {
   me: id === me, creator: id === g.creatorId, displayName: profile && profile.displayName,
   buttonClass: "member-avatar-button"
  }), el("span", "member-name", name));
  if (id === g.creatorId) li.append(el("span", "member-tag", "organiser"));
  if (Array.isArray(g.verifiedMemberIds) && g.verifiedMemberIds.includes(id)) {
   const v = el("span", "member-tag member-tag-verified", "UM student ✓");
   v.title = "Signed up with a code sent to their UM siswamail";
   li.append(v);
  }
  if (id === me) li.append(el("span", "member-tag", "you"));
 if (id !== me && isReported(id)) li.append(el("span", "member-tag member-tag-reported", "Reported"));
  if (id !== me && isActive(g)) {
   const tools = el("span", "member-tools");
   const hide = smallButton("", () => setHiddenMember(id, !isHiddenMember(id)), "link-btn hide-toggle");
   hide.dataset.member = id;
   setHideLabel(hide, isHiddenMember(id));
   hide.setAttribute("aria-label", "Hide or show this member's messages");
   tools.append(hide, smallButton(isReported(id) ? "Report again" : "Report", () => openReportForm(card, g.groupId, id, null), "link-btn"));
   if (creator) tools.append(smallButton("Remove", () => askRemove(card, g, id), "link-btn danger"));
   li.append(tools);
  }
  ul.append(li);
 });
 return ul;
}

function cardStatus(card) { return card.querySelector(".card-status"); }

function askLeave(card, g, creator) {
 const last = (g.memberCount || 0) <= 1;
 const q = last ? "You're the last one — leaving closes the ride and deletes its chat. Leave?"
  : creator ? "Leave this ride? The next member takes over as organiser." : "Leave this ride? The others see a note in the chat.";
 confirmRow(card, q, "Yes, leave", async row => {
  try {
   const updated = await api(`/carpools/${encodeURIComponent(g.groupId)}/leave`, { method: "POST", body: {} });
   row.remove();
   if (typeof chatGroupGone === "function") chatGroupGone(g.groupId);
   say($("my-rides-status"), updated && updated.status === "CLOSED"
    ? `You left ${g.destinationArea} — you were the last one, so the ride is closed.`
    : `You left the ride to ${g.destinationArea}.`, "ok");
   await refreshMyGroups();
   loadBoard(true);
  } catch (err) { row.remove(); say(cardStatus(card), err.message, "error"); }
 });
}

function askRemove(card, g, memberId) {
 confirmRow(card, `Remove ${memberId} from this ride? Everyone sees a note in the chat.`, "Yes, remove", async row => {
  try {
   await api(`/carpools/${encodeURIComponent(g.groupId)}/remove`, { method: "POST", body: { memberId } });
   row.remove();
   say(cardStatus(card), `${memberId} was removed.`, "ok");
   await refreshMyGroups();
  } catch (err) { row.remove(); say(cardStatus(card), err.message, "error"); }
 });
}

/** Report a member (and optionally one message). Used by trip cards and the chat. reason 3–300 chars. */
function openReportForm(container, groupId, reportedUserId, messageId) {
 container.querySelectorAll(":scope > .report-form").forEach(n => n.remove());
 const form = el("form", "inline-form report-form");
 const uid = "report-" + Math.random().toString(36).slice(2, 8);
 const who = personName(reportedUserId);
 const label = el("label", null, messageId ? `Report this message from ${who}` : `Report ${who}`);
 label.htmlFor = uid;
 const reason = el("textarea"); reason.id = uid; reason.maxLength = 300; reason.required = true;
 reason.placeholder = "What happened? (3–300 characters)";
 // one tap fills a common reason; the student can still add details
 const quick = el("div", "chips report-reasons");
 quick.setAttribute("role", "group"); quick.setAttribute("aria-label", "Common reasons");
 ["Didn't show up", "Rude or made me feel unsafe", "Spam or scam", "Asked for more money", "Unsafe driving"].forEach(t => {
  const c = el("button", "chip", t); c.type = "button";
  c.addEventListener("click", () => { reason.value = reason.value.trim() ? `${t}. ${reason.value.trim()}`.slice(0, 300) : t; reason.focus(); });
  quick.append(c);
 });
 label.append(quick, reason);
 const send = el("button", "button small", "Send report"); send.type = "submit";
 const cancel = smallButton("Cancel", () => form.remove(), "button small quiet");
 const st = statusLine();
 const row = el("div", "form-actions"); row.append(send, cancel);
 form.append(label, row, st);
 form.addEventListener("submit", e => {
  e.preventDefault();
  const text = reason.value.trim();
  if (text.length < 3 || text.length > 300) { say(st, "Please write 3–300 characters.", "error"); reason.focus(); return; }
  withBusy(send, "Sending…", async () => {
   const body = { reportedUserId, reason: text };
   if (messageId) body.messageId = messageId;
   try {
    const r = await api(`/carpools/${encodeURIComponent(groupId)}/report`, { method: "POST", body });
    markReported(reportedUserId, groupId, r && r.reportId);
    form.replaceChildren(el("p", "status status-ok", `Thanks. The admins will look at it${r && r.reportId ? ` (report ${r.reportId})` : ""}. You will get a note in your Inbox when they have. Only they see who reported. You can also hide ${who}'s messages; your list is in Social → Hidden & reported.`));
    setTimeout(() => form.remove(), 8000);
   } catch (err) { say(st, err.message, "error"); }
  });
 });
 const anchor = container.querySelector(":scope > .chat-foot");
 if (anchor) container.insertBefore(form, anchor); else container.append(form);
 reason.focus();
}

/** Creator-only inline edit → PATCH /carpools/{id} with only the changed fields. */
function openEditForm(card, g) {
 card.querySelectorAll(":scope > .edit-form").forEach(n => n.remove());
 const form = el("form", "inline-form edit-form");
 form.noValidate = true;
 const field = (labelText, input) => { const l = el("label", null, labelText); l.append(input); return l; };
 const time = el("input"); time.type = "datetime-local"; time.value = String(g.departureDateTime || "").slice(0, 16);
 const size = el("input"); size.type = "number"; size.min = String(Math.max(2, g.memberCount || 2)); size.max = "8"; size.value = String(g.capacity || "");
 const pickup = el("input"); pickup.maxLength = 40; pickup.value = g.pickupPoint || ""; pickup.setAttribute("list", "pickup-list"); pickup.autocomplete = "off";
 const ret = el("input"); ret.type = "time"; ret.value = g.returnBy ? String(g.returnBy).slice(0, 5) : "";
 const meet = el("input"); meet.maxLength = 60; meet.value = g.meetNote || ""; meet.autocomplete = "off"; meet.placeholder = "e.g. Guardhouse";
 const save = el("button", "button small", "Save changes"); save.type = "submit";
 const st = statusLine();
 const row = el("div", "form-actions");
 row.append(save, smallButton("Cancel", () => form.remove(), "button small quiet"));
 const g2 = el("div", "grid2"); g2.append(field("Group size (incl. you)", size), field("Ride back around (empty = none)", ret));
 form.append(field("Leaving", time), g2, field("Meeting point", pickup), field("Exact spot (optional)", meet), row, st);
 form.addEventListener("submit", e => {
  e.preventDefault();
  const body = {};
  if (time.value !== String(g.departureDateTime || "").slice(0, 16)) {
   const p = departureProblem(time.value);
   if (p) { say(st, p, "error"); time.focus(); return; }
   body.departureDateTime = time.value;
  }
  if (size.value !== String(g.capacity)) {
   const n = Number(size.value);
   if (!Number.isInteger(n) || n < 2 || n > 8) { say(st, "Group size must be a whole number from 2 to 8.", "error"); size.focus(); return; }
   if (n < (g.memberCount || 0)) { say(st, `There are already ${g.memberCount} people — size can't be smaller.`, "error"); size.focus(); return; }
   body.preferredGroupSize = n;
  }
  if (pickup.value.trim() !== (g.pickupPoint || "")) {
   if (!pickup.value.trim()) { say(st, "A ride needs a meeting point. Change it, e.g. to Main Gate, but don't leave it empty.", "error"); pickup.focus(); return; }
   body.pickupPoint = pickup.value.trim();
  }
  if (ret.value !== (g.returnBy ? String(g.returnBy).slice(0, 5) : "")) body.returnBy = ret.value;
  const note = tidyText(meet.value);
  if (note !== (g.meetNote || "")) {
   const mp = meetNoteProblem(note);
   if (mp) { say(st, mp, "error"); meet.focus(); return; }
   body.meetNote = note; // "" clears it
  }
  if (Object.keys(body).length === 0) { say(st, "Nothing changed.", "info"); return; }
  withBusy(save, "Saving…", async () => {
   try {
    await api(`/carpools/${encodeURIComponent(g.groupId)}`, { method: "PATCH", body });
    form.remove();
    say(cardStatus(card), "Saved — the chat shows a note about the change.", "ok");
    await refreshMyGroups();
    loadBoard(true);
   } catch (err) { say(st, err.message, "error"); }
  });
 });
 const actions = card.querySelector(".trip-actions");
 card.insertBefore(form, actions);
 refreshTimeBounds();
 time.focus();
}

/** Scroll to (and highlight) one of my trip cards — DUPLICATE_GROUP / TIME_CONFLICT links, after create. */
async function showMyGroup(groupId) {
 showView("rides");
 if (typeof closeChat === "function" && !$("chat-panel").hidden) closeChat();
 const find = () => Array.from($("my-rides").querySelectorAll(".trip-card"))
  .find(c => groupId && c.dataset.groupId.toLowerCase() === String(groupId).toLowerCase());
 let card = find();
 if (!card) { await refreshMyGroups(); card = find(); }
 const target = card || $("my-rides-title");
 target.scrollIntoView({ behavior: "smooth", block: "center" });
 if (card) {
  card.classList.add("highlight");
  card.focus({ preventScroll: true });
  setTimeout(() => card.classList.remove("highlight"), 2500);
 }
}
/** Open the chat of one of my trips by id (board "Open chat"). */
async function openTripChat(groupId) {
 let g = myGroups.find(x => String(x.groupId).toLowerCase() === String(groupId).toLowerCase());
 if (!g) { await refreshMyGroups(); g = myGroups.find(x => String(x.groupId).toLowerCase() === String(groupId).toLowerCase()); }
 if (g) openChat(g); else showMyGroup(groupId);
}

// ---------- wiring ----------
function syncBoardPolling() { if (currentView === "rides") boardPoller.start(); else boardPoller.stop(); }
document.addEventListener("fnf:view", syncBoardPolling);
document.addEventListener("fnf:auth", () => {
 say($("ride-status"), "");
 say($("my-rides-status"), "");
 if (currentUser()) { showTripsSkeleton(); groupsPoller.start(); } else { groupsPoller.stop(); renderSignedOutGroups(); }
 if (board.loaded) loadBoard(true); // "mine" flags change with the user
});
document.addEventListener("focusout", () => {
 // a deferred board refresh lands once the user is done with the card
 setTimeout(() => { if (board.pending && !$("board").contains(document.activeElement) && !$("board").querySelector(".confirm-row")) renderBoard(board.pending, true); }, 0);
});

(function initBoard() {
 const saved = store.get("fnf_board_filter", null);
 if (saved && typeof saved === "object") {
  board.area = typeof saved.area === "string" && saved.area ? saved.area : null;
  board.day = ["today", "tomorrow", "any"].includes(saved.day) || isIsoDate(saved.day) ? saved.day : "any";
  board.time = ["any", "tonight", "around"].includes(saved.time) ? saved.time : "any"; // older parts of the day → any time
  board.around = typeof saved.around === "string" && saved.around.length === 5 ? nearestSlot(saved.around) : "19:00";
  board.flex = [30, 60, 120].includes(saved.flex) ? saved.flex : 60;
  const r = saved.restaurant;
  board.restaurant = r && typeof r === "object" && typeof r.id === "string" && typeof r.name === "string" ? r : null;
  board.pickup = typeof saved.pickup === "string" && saved.pickup ? saved.pickup : null;
 }
 syncRideFilters();
 const sk = el("div", "board-loading");
 sk.setAttribute("aria-label", "Loading rides");
 for (let i = 0; i < 3; i++) sk.append(el("div", "skeleton"));
 $("board").replaceChildren(sk);
 // reserve last time's board height on this device so the note and page below don't jump on load
 const bh = Number(store.get("fnf_board_h" + (window.innerWidth <= 650 ? "_n" : "_w"), 0));
 if (bh > 0 && bh < 6000 && !board.area && board.day === "any" && board.time === "any") $("board").style.minHeight = bh + "px";
})();
loadAreas();
setSize(4);
refreshChips();
refreshTimeBounds();
setInterval(() => { refreshTimeBounds(); refreshChips(); if (myGroups.length) renderMyGroups(); }, 60000); // countdowns + bounds + reminders
if (currentUser()) { showTripsSkeleton(); groupsPoller.start(); } else renderSignedOutGroups();
// "Retry now" in the connection banner, and coming back online: refresh what's on screen
document.addEventListener("fnf:retry", () => { loadBoard(true); if (currentUser()) loadMyGroups(); });
document.addEventListener("fnf:online", e => {
 if (!e.detail.online) return;
  // whichever request just got through refreshes itself; only fetch what isn't already on its way
 if (!board.inflight) loadBoard(!board.loaded);
 if (currentUser() && !groupsLoaded && !groupsInflight) loadMyGroups();
});
if (currentView === "rides") boardPoller.start(); else loadBoard(true);

// AI plan B5: one gentle, personal line per visit (dismissible). The server says nothing when nothing is useful.
// Rides plan #7: a ride an alert was waiting for comes first, and shows until it's opened or dismissed.
const seenAlerts = () => { const v = store.get("fnf_alert_seen", []); return Array.isArray(v) ? v : []; };
const markAlertSeen = id => store.set("fnf_alert_seen", seenAlerts().concat([id]).slice(-50));
async function showRidesNudge() {
 const box = $("rides-nudge");
 const me = currentUser();
 if (!box || !me) return;
 let n;
 try { n = await api("/assistant/nudge", {}); } catch { return; }
 if (!n || !n.text) return;
 const alert = n.kind === "alert" && n.groupId;
 if (alert) { if (seenAlerts().includes(n.groupId)) return; }
 else { if (sessionStorage.getItem("fnf_nudge_done") === me) return; sessionStorage.setItem("fnf_nudge_done", me); }
 $("rides-nudge-text").textContent = n.text;
 $("rides-nudge-show").hidden = !n.area;
 $("rides-nudge-show").textContent = alert ? "Show the ride" : "Show those rides";
 $("rides-nudge-show").onclick = () => {
  box.hidden = true;
  if (alert) { markAlertSeen(n.groupId); setBoardFilter({ area: canonicalArea(n.area), restaurant: null, day: n.day || "any", time: "any" }); highlightBoardRide(n.groupId); }
  else setBoardFilter({ area: canonicalArea(n.area) });
 };
 $("rides-nudge-close").onclick = () => { box.hidden = true; if (alert) markAlertSeen(n.groupId); };
 box.hidden = false;
}
/** Scroll to one ride on the board once it has loaded, and flash it. */
function highlightBoardRide(groupId) {
 let tries = 0;
 const look = () => {
  const card = $("board").querySelector(`.ride-card[data-group-id="${CSS.escape(groupId)}"]`);
  if (!card) { if (++tries < 20) setTimeout(look, 150); return; }
  card.scrollIntoView({ behavior: "smooth", block: "center" });
  card.classList.add("highlight");
  setTimeout(() => card.classList.remove("highlight"), 2500);
 };
 setTimeout(look, 150);
}
document.addEventListener("fnf:view", e => { if (e.detail && e.detail.view === "rides") { showRidesNudge(); loadRideAlerts(); } });
document.addEventListener("fnf:auth", () => { if (typeof currentView !== "undefined" && currentView === "rides") showRidesNudge(); loadRideAlerts(); });
if (typeof currentView !== "undefined" && currentView === "rides") showRidesNudge();
loadRideAlerts();
showInvitedRide();

// =====================================================================================
// RIDES PLAN (4 Dec): plain fares, meeting spot, invites, ride alerts, reminders, sharing
// =====================================================================================
/** #3 "Meets at KK8 (Guardhouse)". */
function meetWords(g, capital) {
 return `${capital ? "Meets" : "meets"} at ${g.pickupPoint}${g.meetNote ? ` (${g.meetNote})` : ""}`;
}
/** #3 the exact spot: optional, up to 60 safe characters, never a phone number (that goes in the chat). */
function meetNoteProblem(v) {
 if (!v) return null;
 if (v.length > 60 || !SAFE_TEXT.test(v)) return "Exact spot: up to 60 letters/numbers, e.g. Guardhouse or Bus stop by the cafe.";
 if (v.replace(/\D/g, "").length >= 7) return "Exact spot can't hold a phone number. Share contact details in the chat.";
 return null;
}
/** #1 "Alone: RM 12–16 · With 4: RM 3–4 each (estimate)" from the server's numbers. */
function fareWords(g) {
 const f = g.fareEstimate;
 if (!f || typeof f.perPersonMin !== "number" || typeof f.sharedBy !== "number") return fareEstimateLabel(g);
 const money = v => Number.isInteger(v) ? String(v) : Number(v).toFixed(2);
 const range = (a, b) => a === b ? `RM ${money(a)}` : `RM ${money(a)}–${money(b)}`;
 const parts = [];
 const now = f.nowSharedBy;
 if (isActive(g) && typeof now === "number" && now < f.sharedBy && typeof f.nowPerPersonMin === "number")
  parts.push(now <= 1 ? `Alone: ${range(f.nowPerPersonMin, f.nowPerPersonMax)}` : `With ${now}: ${range(f.nowPerPersonMin, f.nowPerPersonMax)} each`);
 parts.push(`With ${f.sharedBy}: ${range(f.perPersonMin, f.perPersonMax)} each`);
 return parts.join(" · ") + " (estimate)";
}

// ---------- #6 invite friends, #9 share trip with a friend ----------
/** A link that opens this ride on the board (anyone with the link sees only what the public board shows). */
function rideLink(groupId) { return `${location.origin}${location.pathname}?ride=${encodeURIComponent(groupId)}#rides`; }
function placeWords(g) { return rideName(g) + (g.restaurantName && g.destinationArea ? ` (${g.destinationArea})` : ""); }
function inviteText(g) {
 const seats = g.seatsLeft > 0 ? ` ${plural(g.seatsLeft, "seat")} left.` : "";
 return `I'm going to ${placeWords(g)}, ${departureLabel(g)}, meeting at ${g.pickupPoint || "campus"}.${seats} Share the Grab with me:`;
}
/** For a friend who isn't riding: where, when, how many. No names, IDs or live location. */
function tripText(g) {
 const n = g.memberCount || (g.memberUserIds || []).length || 1;
 const parts = [`My ride: ${placeWords(g)}, ${departureLabel(g)}.`];
 if (g.pickupPoint) parts.push(`Meeting at ${g.pickupPoint}${g.meetNote ? ` (${g.meetNote})` : ""}.`);
 parts.push(n === 1 ? "Just me so far." : `${n} UM students going together.`);
 if (g.returnAt) parts.push(`Back around ${friendlyClock(String(g.returnAt).slice(11, 16))}.`);
 return parts.join(" ") + " (via 404 Food Not Found)";
}
/** The phone's share sheet when there is one; otherwise WhatsApp / Telegram / Copy buttons under the card's actions. */
async function shareRow(card, text, url) {
 if (navigator.share) {
  try { await navigator.share(url ? { text, url } : { text }); return; }
  catch (e) { if (e && e.name === "AbortError") return; } // anything else: offer the buttons
 }
 card.querySelectorAll(".share-row").forEach(n => n.remove());
 const full = url ? `${text} ${url}` : text;
 const row = el("div", "share-row");
 row.setAttribute("role", "group");
 row.setAttribute("aria-label", "Share");
 const link = (label, href) => { const a = el("a", "button small outline", label); a.href = href; a.target = "_blank"; a.rel = "noopener noreferrer"; return a; };
 const copy = smallButton("Copy", async () => {
  try { await navigator.clipboard.writeText(full); copy.textContent = "Copied"; }
  catch (e) { say(cardStatus(card), "Couldn't copy here. " + full, "info"); }
 }, "button small outline");
 row.append(link("WhatsApp", "https://wa.me/?text=" + encodeURIComponent(full)),
  link("Telegram", url ? `https://t.me/share/url?url=${encodeURIComponent(url)}&text=${encodeURIComponent(text)}`
   : "https://t.me/share/url?url=" + encodeURIComponent(full)),
  copy, smallButton("Close", () => row.remove(), "button small quiet"));
 card.querySelector(".trip-actions").after(row);
}
/** #6 someone opened an invite link (?ride=GR-12): pin that ride above the board with its Join button. */
async function showInvitedRide() {
 let id = null;
 try { id = new URLSearchParams(location.search).get("ride"); } catch (e) { return; }
 if (!id || !/^GR-\d{1,9}$/i.test(id)) return;
 try { history.replaceState(null, "", location.pathname + location.hash); } catch (e) { /* file:// */ }
 showView("rides");
 const st = $("board-status");
 let list;
 try { list = await api("/carpools"); }
 catch (err) { say(st, "Couldn't open the ride you were invited to: " + err.message, "error"); return; }
 const g = (Array.isArray(list) ? list : []).find(x => x && String(x.groupId).toLowerCase() === id.toLowerCase());
 if (!g) { say(st, "The ride you were invited to has left, filled up or closed. Here are the other rides.", "info"); return; }
 if (currentUser()) {
  if (!groupsLoaded) await refreshMyGroups();
  if (myGroups.some(x => String(x.groupId).toLowerCase() === id.toLowerCase())) { showMyGroup(g.groupId); return; }
 }
 document.querySelectorAll(".invited-ride").forEach(n => n.remove());
 const box = el("section", "invited-ride");
 box.setAttribute("aria-label", "The ride you were invited to");
 const head = el("div", "invited-head");
 head.append(el("h3", null, "You were invited to this ride"), smallButton("Close", () => box.remove(), "button small quiet"));
 box.append(head, rideCard(g, { showDay: true }));
 st.before(box);
 box.scrollIntoView({ block: "center" });
}

// ---------- #7 ride alerts ("Tell me when someone goes") ----------
function alertWhen(w) {
 const days = upcomingDays(2);
 const day = w.day === days[0][0] ? "today" : w.day === days[1][0] ? "tomorrow" : "on " + shortDay(new Date(w.day + "T12:00"));
 return w.from && w.to ? `${day}, ${friendlyClock(w.from)} – ${friendlyClock(w.to)}` : day;
}
async function addRideAlert(area) {
 const st = $("board-status");
 if (!requireSignIn(st, "set a ride alert")) return;
 const now = nowKL(), next = new Date(now.getTime() + 86400000);
 const day = board.day === "today" ? isoDate(now) : board.day === "tomorrow" ? isoDate(next)
  : isIsoDate(board.day) ? board.day : isoDate(now.getHours() >= 21 ? next : now);
 const [from, to] = board.time === "any" ? [null, null] : boardWindow();
 try {
  const w = await api("/carpools/watches", { method: "POST", body: { area, day, from, to } });
  say(st, `Alert set. When someone starts a ride to ${w.area} ${alertWhen(w)}, it shows at the top of Rides.`, "ok");
  loadRideAlerts();
 } catch (err) { say(st, err.message, "error"); }
}
async function loadRideAlerts() {
 const box = $("ride-alerts");
 if (!box) return;
 if (!currentUser()) { box.hidden = true; box.replaceChildren(); return; }
 let list;
 try { list = await api("/carpools/watches", {}); } catch (e) { return; }
 list = Array.isArray(list) ? list.filter(w => w && w.area && w.day) : [];
 box.hidden = !list.length;
 box.replaceChildren(...list.map(w => {
  const row = el("p", "ride-alert");
  const remove = smallButton("Remove", async () => {
   const q = new URLSearchParams({ area: w.area, day: w.day });
   if (w.from) q.set("from", w.from);
   if (w.to) q.set("to", w.to);
   try { await api("/carpools/watches?" + q.toString(), { method: "DELETE" }); loadRideAlerts(); }
   catch (err) { say($("board-status"), err.message, "error"); }
  }, "link-btn");
  remove.setAttribute("aria-label", `Remove the alert for ${w.area} ${alertWhen(w)}`);
  row.append(el("span", "ride-alert-k", "Ride alert"), ` ${w.area}, ${alertWhen(w)} `, remove);
  return row;
 }));
}

// ---------- #8 a reminder 30 minutes before leaving ----------
// In the app for everyone (the header toast); a browser notification too for rides the student switched it on for.
// Both only while the app is open in a tab: there is no server push.
const REMIND_KEY = "fnf_ride_remind";
function remindOn(id) { const m = store.get(REMIND_KEY, {}); return !!(m && typeof m === "object" && m[id]); }
function reminderToggle(g) {
 const wrap = el("p", "trip-remind");
 const hint = el("span", "trip-remind-hint");
 const b = smallButton("", async () => {
  const m = store.get(REMIND_KEY, {}) || {};
  if (m[g.groupId]) { delete m[g.groupId]; store.set(REMIND_KEY, m); paint(""); return; }
  if ("Notification" in window && Notification.permission === "default") { try { await Notification.requestPermission(); } catch (e) { /* older browsers */ } }
  m[g.groupId] = true; store.set(REMIND_KEY, m);
  paint("Notification" in window && Notification.permission === "granted" ? "" : "Notifications are blocked in this browser, so the reminder shows inside the app.");
 }, "chip remind-chip");
 const paint = note => {
  b.textContent = remindOn(g.groupId) ? "On · 30 min before" : "Remind me 30 min before";
  b.setAttribute("aria-pressed", String(remindOn(g.groupId)));
  hint.textContent = note || (remindOn(g.groupId) ? "Works while the app is open in a tab." : "");
 };
 paint("");
 wrap.append(b, hint);
 return wrap;
}
function checkRideReminders() {
 const me = currentUser();
 if (!me) return;
 myGroups.forEach(g => {
  if (!(g.status === "OPEN" || g.status === "FULL")) return;
  const m = minutesUntil(g.departureDateTime);
  if (m == null || m > 30 || m < 0) return;
  const key = "fnf_reminded_" + me + "_" + g.groupId;
  if (sessionStorage.getItem(key)) return;
  sessionStorage.setItem(key, "1");
  const where = g.pickupPoint ? ` Meet at ${g.pickupPoint}${g.meetNote ? ` (${g.meetNote})` : ""}.` : "";
  const text = `Your ride to ${rideName(g)} leaves in ${Math.max(m, 1)} min.${where}`;
  if (typeof toast === "function") toast(text);
  if (remindOn(g.groupId) && "Notification" in window && Notification.permission === "granted") {
   try {
    const n = new Notification("Your ride leaves soon", { body: text, tag: "ride-" + g.groupId });
    n.onclick = () => { window.focus(); showMyGroup(g.groupId); n.close(); };
   } catch (e) { /* some browsers only allow notifications from a service worker */ }
  }
 });
}
