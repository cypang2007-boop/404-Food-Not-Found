// trip-live.js — live buses inside Plan's "Public transport" (Moovit-style), and the live trip.
// 1. Route cards: "T790 in 4 min · Live" (or the timetable time) when you leave within the hour.
// 2. Plan map: the buses coming to your stop, moving every 30 s, with their direction.
// 3. Steps: one small live line on each bus step (next buses, late or on time, problems on the line).
// 4. "Start trip": a live card that walks you through each step (leave now, bus in 4 min, 2 stops to go…)
//    with alerts, kept on this device so it survives a reload or going offline (it then shows timetable times).
// 5. "Save trip": kept on the server (saved_routes.txt), listed in Saved → Your trips.
// Live positions: Rapid KL GPS (data.gov.my GTFS Realtime). Trains have no live feed, so trains stay timetable.
// Privacy: your location (only if you already allowed it) is used on this device to move to the next step;
// it is never sent or saved.
"use strict";

const TRIP_KEY = "fnf.trip.active";
const FEED_KEY = { "Rapid KL buses": "bus", "MRT feeder buses": "feeder", "Rapid KL trains": "rail" };
const LIVE_EVERY_MS = 30000, TRIP_EVERY_MS = 20000;
const CROWD_WORDS = { EMPTY: "Seats free", MODERATE: "Some seats", CROWDED: "Standing", FULL: "Full" };

// ---------- shared: one bus step's live data (cached 25 s, so chips, steps, map and the trip share one call) ----------
const liveCache = {};
function legKeys(l) {
 const f = l && FEED_KEY[l.feed];
 return f && l.routeId && l.fromStopId && l.toStopId ? { route: `${f}:${l.routeId}`, from: `${f}:${l.fromStopId}`, to: `${f}:${l.toStopId}` } : null;
}
const liveLast = {}; // the last answer per step, with when it came (so countdowns keep going between fetches)
const stepId = l => { const k = l && l.mode !== "WALK" ? legKeys(l) : null; return k ? `${k.route}|${k.from}|${k.to}` : ""; };
async function stepLive(l) {
 const k = l && l.mode !== "WALK" ? legKeys(l) : null;
 if (!k) return null;
 const id = stepId(l);
 const hit = liveCache[id];
 if (hit && Date.now() - hit.at < 25000) return hit.promise;
 const promise = api(`/bus/step?route=${encodeURIComponent(k.route)}&from=${encodeURIComponent(k.from)}&to=${encodeURIComponent(k.to)}`, { auth: !!currentUser() })
  .then(d => { if (d) liveLast[id] = { data: d, at: Date.now() }; return d; })
  .catch(() => null); // offline or the line is unknown: the timetable text stays
 liveCache[id] = { at: Date.now(), promise };
 return promise;
}

/** Leaving within the next hour (or up to 15 min ago): only then are live times useful. */
function leavesSoon(req) {
 const t = req && req.departureDateTime ? new Date(req.departureDateTime) : null;
 if (!t || isNaN(t)) return false;
 const diff = (t - Date.now()) / 60000;
 return diff > -15 && diff < 60;
}
/** Minutes from now until you plan to leave (0 when leaving now or already late). */
function untilLeave(req) {
 const t = req && req.departureDateTime ? new Date(req.departureDateTime) : null;
 return t && !isNaN(t) ? Math.max(0, Math.round((t - Date.now()) / 60000)) : 0;
}
/** Minutes from leaving until you reach the start of step k (walks, rides and the usual waits before it). */
function minutesBefore(o, k, from) {
 let m = 0;
 for (let i = from || 0; i < k; i++) {
  const l = o.legs[i];
  m += l.mode === "WALK" ? walkMin(l) : l.rideMin + Math.round(((l.waitMinLow || 0) + (l.waitMinHigh || 0)) / 2);
 }
 return m;
}
const clockIn = min => { const d = new Date(Date.now() + min * 60000); return d.toLocaleTimeString("en-MY", { hour: "numeric", minute: "2-digit" }); };
function lateWords(a) {
 if (!a || !a.live) return "timetable";
 if (a.delayMin == null) return "live position";
 if (a.delayMin >= 2) return `${a.delayMin} min late`;
 if (a.delayMin <= -2) return `${-a.delayMin} min early`;
 return "on time";
}
function liveDot() { const s = el("span", "live-dot"); s.setAttribute("aria-hidden", "true"); return s; }

/** The bus you can actually catch at step k: the first one that comes after you can be at the stop. */
function catchable(data, offsetMin) {
 const arr = data && Array.isArray(data.arrivals) ? data.arrivals : [];
 return arr.find(a => a.minutes >= offsetMin - 1) || null;
}

// ---------- 1 + 3: route cards and steps ----------
/**
 * Called by travel.js for each "Public transport" list. Adds the Start / Save bar and, when you leave soon,
 * keeps the cards' live chips and the steps' live lines fresh until the list leaves the page.
 */
function tripLiveAttach(box, cards, options, req, target, travel, selectedIndex) {
 const bar = el("div", "trip-bar");
 const start = el("button", "button trip-start");
 start.type = "button";
 start.append(tripIcon("go"), document.createTextNode("Start trip"));
 const save = el("button", "button outline trip-save");
 save.type = "button";
 save.append(tripIcon("save"), document.createTextNode("Save trip"));
 const hint = el("p", "trip-bar-hint");
 const soon = leavesSoon(req);
 hint.textContent = soon ? "Live directions: when to leave, your bus's countdown, and when to get off."
  : "Live bus times start about an hour before you leave. You can start the trip any time.";
 start.addEventListener("click", () => tripStart(options[selectedIndex()], req, target));
 save.addEventListener("click", () => saveRoute(options[selectedIndex()], req, target, save));
 bar.append(start, save, hint);
 box.insertBefore(bar, box.children[1] || null); // between the route list and its steps
 const busHint = hint.textContent;
 box._syncTripBar = () => { // a plain walk has nothing to save and no buses to time
  const walk = !options[selectedIndex()].legs.some(l => l.mode !== "WALK");
  save.hidden = walk;
  hint.textContent = walk ? "Start the trip to follow the walk on the map." : busHint;
 };
 box._syncTripBar();

 if (!soon) return;
 let shown = false; // the list is built before it is put on the page: stop only once it has been shown and left
 const refresh = async () => {
  if (!box.isConnected) { if (shown) clearInterval(timer); return; }
  shown = true;
  if (document.hidden) return;
  options.forEach(async (o, i) => {
   const k = o.legs.findIndex(l => l.mode === "BUS");
   if (k < 0) return;
   const data = await stepLive(o.legs[k]);
   if (!box.isConnected) return;
   fillChip(cards[i], o, k, data, untilLeave(req) + minutesBefore(o, k));
  });
  fillSteps(box, options[selectedIndex()], untilLeave(req));
 };
 const timer = setInterval(refresh, LIVE_EVERY_MS);
 setTimeout(refresh, 0);
}

/**
 * The chip on a route card: "T790 in 4 min · Live", "Catch T790 ~8:12 · Live" or the timetable time.
 * The card's arrival time then follows that bus (the plan's average wait can't know a bus is 30 min away).
 */
function fillChip(card, o, k, data, offset) {
 const l = o.legs[k];
 let chip = card.querySelector(".way-opt-live");
 const a = catchable(data, offset);
 if (!a) { if (chip) chip.remove(); return; }
 if (!chip) {
  chip = el("span", "way-opt-live");
  const facts = card.querySelector(".way-opt-facts");
  const tag = facts.querySelector(".way-route-tag");
  facts.insertBefore(chip, tag ? tag.nextSibling : facts.firstChild);
  // the timetable's "every 40 min" says less than a real time: hide it while live
  const every = [...facts.querySelectorAll(".way-opt-fact")].find(f => /^(every|leaves) /.test(f.textContent));
  if (every) every.hidden = true;
 }
 chip.className = "way-opt-live" + (a.live ? " is-live" : "");
 chip.replaceChildren();
 if (a.live) chip.append(liveDot());
 const when = offset > 1 ? `Catch ${l.line} ~${clockIn(a.minutes)}` : a.minutes <= 0 ? `${l.line} due now` : `${l.line} at ${clockIn(a.minutes)} (in ${a.minutes} min)`;
 chip.append(document.createTextNode(when + (a.live ? (a.delayMin >= 2 ? ` · ${a.delayMin} min late` : " · Live") : " · timetable")));
 const fromNow = Math.max(a.minutes, offset) + l.rideMin + minutesBefore(o, o.legs.length, k + 1);
 const time = card.querySelector(".way-opt-time");
 if (time) {
  const total = Math.max(1, fromNow - (offset - minutesBefore(o, k)));
  time.querySelector("strong").textContent = `${total} min`;
  time.querySelector("span").textContent = `arrive ~${clockIn(fromNow)}`;
 }
}

/** The live line under each bus step of the chosen route, and line problems as a small warning. */
async function fillSteps(box, o, wait) {
 if (!o) return;
 const steps = box.querySelector(".way-steps-box");
 if (!steps) return;
 for (let k = 0; k < o.legs.length; k++) {
  const l = o.legs[k];
  if (l.mode !== "BUS") continue;
  const slot = steps.querySelector(`.way-it-live[data-leg="${k}"]`);
  if (!slot) continue;
  const data = await stepLive(l);
  if (!data || !slot.isConnected) continue;
  slot.replaceChildren();
  const offset = (wait || 0) + minutesBefore(o, k);
  const next = (data.arrivals || []).filter(a => a.minutes >= offset - 1).slice(0, 3);
  if (next.length) {
   const line = el("span", "way-it-live-line" + (next[0].live ? " is-live" : ""));
   if (next[0].live) line.append(liveDot());
   const first = offset > 1 ? `You'd catch the ${clockIn(next[0].minutes)} bus` : next[0].minutes <= 0 ? "Next bus due now" : `Next bus at ${clockIn(next[0].minutes)} (in ${next[0].minutes} min)`;
   line.append(document.createTextNode([first + ` (${lateWords(next[0])})`,
    next.length > 1 ? `then ${next.slice(1).map(a => a.minutes <= 0 ? "due" : clockIn(a.minutes)).join(", ")}` : null].filter(Boolean).join(" · ")));
   slot.append(line);
  } else slot.append(el("span", "way-it-live-line is-warn", "No bus on this line in the next 3 hours"));
  problemsOf(data).forEach(p => slot.append(el("span", "way-it-live-warn", p)));
 }
}
/** Line problems worth a warning: detected disruptions and recent crowding. */
function problemsOf(data) {
 const out = (data.disruptions || []).slice(0, 2).map(d => d.text);
 if (data.crowd && (data.crowd.level === "CROWDED" || data.crowd.level === "FULL"))
  out.push(`Students say it's ${data.crowd.level === "FULL" ? "full" : "crowded"} (${data.crowd.reports} report${data.crowd.reports === 1 ? "" : "s"})`);
 return out;
}

// ---------- 2: the Plan map: every stop of each ride, and the line's buses moving ----------
let planBusLayer = null, planStopLayer = null, planBusTimer = null, planArea = null, planAreaLayer = null;
/**
 * Draws the stops each ride passes and keeps the live buses of the route's bus lines moving (every 15 s, gliding
 * between updates). Buses are the ones running now (a badge on the map says so). null clears everything.
 */
function tripLiveMap(o, req) {
 clearInterval(planBusTimer);
 if (planArea) { planArea.stop(); planArea = null; }
 [planBusLayer, planStopLayer, planAreaLayer].forEach(l => l && l.remove());
 planBusLayer = planStopLayer = planAreaLayer = null;
 const old = document.querySelector(".way-map .map-live-badge"); if (old) old.remove();
 if (!o || typeof tripMap === "undefined" || !tripMap) return;
 const map = tripMap;
 planStopLayer = L.layerGroup().addTo(map);
 planAreaLayer = L.layerGroup().addTo(map);
 planBusLayer = L.layerGroup().addTo(map);
 planArea = areaBuses(map, planAreaLayer, routeKeysOf(o), planBusLayer); // every other bus in view, small
 const layer = planBusLayer, stopsLayer = planStopLayer;
 const badge = el("div", "map-live-badge");
 badge.hidden = true;
 map.getContainer().append(badge);
 const draw = async (first) => {
  if (!map.getContainer().isConnected || layer !== planBusLayer) { clearInterval(planBusTimer); return; }
  const all = [];
  for (const l of o.legs) {
   const data = await stepLive(l);
   if (!data) continue;
   if (first) drawStops(stopsLayer, l, data.stops);
   (data.buses || []).forEach(b => all.push(b));
  }
  if (layer !== planBusLayer) return;
  drawBusMarkers(layer, all, null);
  badge.hidden = false;
  const toggle = el("button", "map-bus-toggle");
  toggle.type = "button";
  toggle.addEventListener("click", () => setShowAllBuses(!showAllBuses()));
  L.DomEvent.disableClickPropagation(badge);
  badge.replaceChildren(...(all.length ? [liveDot(), document.createTextNode(`${all.length} of your bus${all.length === 1 ? "" : "es"} live`)]
   : [document.createTextNode("No live GPS on your lines")]), toggle);
  busToggleSync();
 };
 planBusTimer = setInterval(() => draw(false), 15000);
 draw(true);
}

/** Where you get on and off each ride: a ringed dot with the stop's name always shown. */
function stopTags(layer, legs) {
 const done = {};
 legs.forEach(l => {
  if (l.mode !== "BUS" && l.mode !== "RAIL") return; // only bus and train stops get a name tag
  [[l.fromLat, l.fromLon, l.fromName], [l.toLat, l.toLon, l.toName]].forEach(([la, lo, name]) => {
   const key = la.toFixed(4) + lo.toFixed(4);
   if (done[key]) return;
   done[key] = true;
   L.circleMarker([la, lo], { radius: 7, color: "#fff", weight: 3, fillColor: l.color || BUS_GREEN, fillOpacity: 1 })
    .bindTooltip(tipText(String(name || "").replace(/\s*\(.*\)$/, "")), { permanent: true, direction: "right", offset: [8, 0], className: "stop-tag" }).addTo(layer);
  });
 });
}

/** Small dots for the stops a ride passes (like a transit map); hover for the name. */
function drawStops(layer, l, stops) {
 if (!stops || stops.length < 3) return;
 const color = l.color || BUS_GREEN;
 stops.slice(1, -1).forEach(s => L.circleMarker([s.lat, s.lon], { radius: 4, color, weight: 2, fillColor: "#fff", fillOpacity: 1 })
  .bindTooltip(tipText(s.name), { direction: "top", offset: [0, -4] }).addTo(layer));
}

const escHtml = t => String(t == null ? "" : t).replace(/[&<>"']/g, c => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
const BUS_GLYPH = '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M6 17V6.5C6 5 8.7 4 12 4s6 1 6 2.5V17"/><path d="M6 11h12M6 17h12M8 17v2M16 17v2"/><circle cx="9" cy="14" r=".6"/><circle cx="15" cy="14" r=".6"/></svg>';
function busMarkerIcon(b, mine) {
 const hex = String(b.color || "").replace(/^#/, "");
 const color = /^[0-9A-Fa-f]{6}$/.test(hex) ? "#" + hex : BUS_GREEN; // only a colour ever reaches the markup
 const rot = Number(b.bearing) >= 0 ? Number(b.bearing) : 0;
 return L.divIcon({ className: "bus-marker" + (b.status !== "LIVE" ? " is-stale" : "") + (mine ? " is-mine" : ""), iconSize: [56, 30], iconAnchor: [28, 15],
  html: `${mine ? '<span class="busm-you">Your bus</span>' : ""}<span class="busm-arrow" style="transform:rotate(${rot}deg)"></span><span class="busm" style="--c:${color}">${BUS_GLYPH}<b>${escHtml(b.routeName)}</b></span>` });
}
/** Any other bus on the map (Moovit-style): a small bus in its line's colour, pointing where it is going. */
function busDotIcon(b) {
 const hex = String(b.color || "").replace(/^#/, "");
 const color = /^[0-9A-Fa-f]{6}$/.test(hex) ? "#" + hex : BUS_GREEN; // only a colour ever reaches the markup
 const rot = Number(b.bearing) >= 0 ? Number(b.bearing) : 0;
 return L.divIcon({ className: "bus-marker is-other" + (b.status !== "LIVE" ? " is-stale" : ""), iconSize: [28, 28], iconAnchor: [14, 14],
  html: `<span class="busd-arrow" style="transform:rotate(${rot}deg)"></span><span class="busd" style="--c:${color}">${BUS_GLYPH}</span>` });
}
/**
 * Places the buses; one that was already there glides to its new place instead of jumping.
 * With myRoutes (route keys of your trip), buses of other lines are drawn small and yours with their number.
 */
function drawBusMarkers(layer, buses, mineId, myRoutes) {
 const seen = {};
 layer._buses = layer._buses || {};
 buses.forEach(b => {
  if (!b.vehicleId || seen[b.vehicleId]) return;
  seen[b.vehicleId] = true;
  const mine = !!mineId && b.vehicleId === mineId;
  const small = !!myRoutes && !myRoutes[b.routeKey];
  const icon = small ? busDotIcon(b) : busMarkerIcon(b, mine);
  const tip = `${b.routeName} to ${b.towards || "?"} · ${b.statusText || ""}${b.nextStopName ? ` · next: ${b.nextStopName}` : ""}`;
  let m = layer._buses[b.vehicleId];
  if (!m) {
   m = L.marker([b.lat, b.lon], { icon, keyboard: false, zIndexOffset: mine ? 900 : small ? 300 : 600 }).addTo(layer);
   m.bindTooltip(tipText(tip), { direction: "top", offset: [0, -16] });
   layer._buses[b.vehicleId] = m;
   return;
  }
  m.setTooltipContent(tipText(tip));
  m.setIcon(icon);
  glide(m, L.latLng(b.lat, b.lon));
 });
 Object.keys(layer._buses).forEach(id => { if (!seen[id]) { layer.removeLayer(layer._buses[id]); delete layer._buses[id]; } });
}

/**
 * Every live bus in view, like Moovit: asks for the buses in the map's area when the map moves and every 15 s.
 * The area is widened to a ~1 km grid before it is sent, so it never tells where exactly you are.
 * Buses already drawn on skipLayer (your own line's) are left to it. Returns { stop }.
 */
function areaBuses(map, layer, myRoutes, skipLayer) {
 let alive = true, wait = null;
 const load = async () => {
  if (!alive) return;
  if (!map.getContainer().isConnected) { stop(); return; }
  if (!showAllBuses()) { drawBusMarkers(layer, [], null, myRoutes); return; } // "Your buses" only: the other lines stay off the map
  if (document.hidden) return;
  const b = map.getBounds().pad(0.1);
  const s = Math.floor(b.getSouth() * 100) / 100, w = Math.floor(b.getWest() * 100) / 100;
  const n = Math.ceil(b.getNorth() * 100) / 100, e = Math.ceil(b.getEast() * 100) / 100;
  if (n - s > 0.3 || e - w > 0.3) { drawBusMarkers(layer, [], null, myRoutes); return; } // zoomed too far out: too many buses to read
  let buses;
  try { buses = await api(`/bus/live/area?south=${s}&west=${w}&north=${n}&east=${e}`, { auth: false }); }
  catch { return; } // offline: the last buses stay (they fade as their GPS ages)
  if (!alive) return;
  const skip = (skipLayer && skipLayer._buses) || {};
  drawBusMarkers(layer, (buses || []).filter(x => !skip[x.vehicleId]), null, myRoutes);
 };
 const moved = () => { clearTimeout(wait); wait = setTimeout(load, 500); };
 const timer = setInterval(load, 15000);
 const stop = () => { alive = false; clearInterval(timer); clearTimeout(wait); map.off("moveend", moved); layer.clearLayers(); layer._buses = {}; };
 map.on("moveend", moved);
 setTimeout(load, 300);
 return { stop, refresh: load };
}

// Which buses the maps show: by default only the buses of your trip's lines (what a rider is waiting for);
// "All buses" adds every other live bus around, small. The choice is kept on this device.
const ALL_BUSES_KEY = "fnf.map.allBuses";
function showAllBuses() { try { return localStorage.getItem(ALL_BUSES_KEY) === "1"; } catch { return false; } }
function setShowAllBuses(on) {
 try { if (on) localStorage.setItem(ALL_BUSES_KEY, "1"); else localStorage.removeItem(ALL_BUSES_KEY); } catch { /* storage blocked */ }
 [tripArea, planArea].forEach(a => a && a.refresh());
 busToggleSync();
}
/** Keeps the map buttons' words and pressed state in step with the choice. */
function busToggleSync() {
 const on = showAllBuses();
 const t = $("trip-buses");
 if (t) t.hidden = !trip || !trip.option.legs.some(x => x.mode === "BUS");
 if (t) {
  t.title = on ? "Show only your buses" : "Show all buses";
  t.setAttribute("aria-label", t.title);
  t.setAttribute("aria-pressed", String(on));
  t.classList.toggle("is-on", on);
 }
 const p = document.querySelector(".way-map .map-bus-toggle");
 if (p) { p.setAttribute("aria-pressed", String(on)); p.textContent = on ? "Only your buses" : "All buses"; }
}
/** The route keys of an option's rides (their buses get their number on the map). */
function routeKeysOf(o) {
 const ks = {};
 (o && o.legs || []).forEach(l => { const k = l.mode !== "WALK" && legKeys(l); if (k) ks[k.route] = true; });
 return ks;
}
function glide(m, to) {
 const from = m.getLatLng();
 if (matchMedia("(prefers-reduced-motion: reduce)").matches || from.distanceTo(to) > 1500) { m.setLatLng(to); return; }
 const start = performance.now(), ms = 2000;
 const step = now => {
  const t = Math.min(1, (now - start) / ms), e = t * (2 - t);
  m.setLatLng([from.lat + (to.lat - from.lat) * e, from.lng + (to.lng - from.lng) * e]);
  if (t < 1) requestAnimationFrame(step);
 };
 requestAnimationFrame(step);
}

// ---------- 5: save a route ----------
async function saveRoute(o, req, target, btn) {
 if (!o) return;
 if (!o.legs.some(l => l.mode === "BUS" || l.mode === "RAIL")) { toast("Saved trips keep bus and train routes."); return; }
 if (!currentUser()) { toast("Sign in to save trips."); if (typeof openAuthPanel === "function") openAuthPanel(); return; }
 const total = o.fares && o.fares.total;
 const body = {
  restaurantId: req.restaurantId || "", placeName: (target && target.name || req.destinationArea || "").replace(/, .*$/, ""),
  destinationArea: req.destinationArea || "", origin: req.origin || "Universiti Malaya",
  lines: o.legs.filter(l => l.mode !== "WALK").map(l => l.line),
  minutes: o.minutesTypical, fareSen: total && typeof total.cashlessSen === "number" ? total.cashlessSen : -1
 };
 if (btn) btn.disabled = true;
 try {
  await api("/saved/routes", { method: "POST", body });
  toast("Saved. Find it in Saved → Your trips.");
  if (btn) { btn.replaceChildren(tripIcon("save"), document.createTextNode("Saved")); btn.classList.add("is-done"); }
  return true;
 } catch (err) { toast(err.message); if (btn) btn.disabled = false; return false; }
}

// ---------- 4: the live trip ----------
let trip = null, tripTimer = null, tripMapObj = null, tripRouteLayer = null, tripBusLayer = null, tripWatch = null, tripBusy = false;
let tripGuideLayer = null, tripAreaLayer = null, tripArea = null;
const tripSave = () => { try { if (trip) localStorage.setItem(TRIP_KEY, JSON.stringify(trip)); else localStorage.removeItem(TRIP_KEY); } catch { /* storage blocked */ } };
function tripActive() { return trip; }

function tripStart(o, req, target) {
 if (!o) return;
 if (trip && !confirm(`End your trip to ${trip.target.name} and start this one?`)) return;
 trip = { v: 1, startedAt: Date.now(), option: o, step: 0, phase: "go", boardAt: 0, vehicleId: null, alerted: {}, saved: false, mini: "",
  target: { name: (target && target.name || req.destinationArea || "your stop").replace(/, .*$/, ""), lat: o.legs[o.legs.length - 1].toLat, lon: o.legs[o.legs.length - 1].toLon },
  req: { restaurantId: req.restaurantId || "", destinationArea: req.destinationArea || "", origin: req.origin || "Universiti Malaya", departureDateTime: req.departureDateTime } };
 tripSave();
 if (tripNotifyOn() && "Notification" in window && Notification.permission === "default") Notification.requestPermission().catch(() => {}); // on by default
 tripOpen();
}

/** A round map button with a constant icon. */
function navBtn(cls, label, svg, onClick) {
 const b = el("button", "nav-btn " + cls); b.type = "button"; b.setAttribute("aria-label", label); b.title = label;
 b.innerHTML = `<svg viewBox="0 0 24 24" aria-hidden="true">${svg}</svg>`; // constant markup only
 b.addEventListener("click", onClick);
 return b;
}
/**
 * The trip screen, Waze-style: the map fills the screen, the next move sits top-left on a dark card,
 * the arrival time sits on a card at the bottom (tap it for the details), map buttons on the right.
 */
function tripSheet() {
 let s = $("trip-sheet");
 if (s) return s;
 s = el("section", "trip-sheet");
 s.id = "trip-sheet"; s.hidden = true;
 s.setAttribute("role", "dialog"); s.setAttribute("aria-modal", "true"); s.setAttribute("aria-labelledby", "trip-title");
 const map = el("div", "trip-map"); map.id = "trip-map";
 // top-left: what to do next
 const top = el("div", "nav-top");
 const turn = el("div", "nav-turn"); turn.id = "nav-turn"; turn.setAttribute("aria-live", "polite");
 const then = el("p", "nav-then"); then.id = "nav-then"; then.hidden = true;
 const warn = el("p", "nav-alert"); warn.id = "nav-alert"; warn.hidden = true; warn.setAttribute("role", "status");
 top.append(turn, then, warn);
 // right: map buttons
 const side = el("div", "nav-side");
 side.append(
  navBtn("nav-min", "Make the trip small", '<path d="m6 9 6 6 6-6"/>', tripMinimise),
  navBtn("nav-all", "See the whole trip", '<path d="M9 4 3 6.5v13.5l6-2.5 6 2.5 6-2.5V4l-6 2.5Z"/><path d="M9 4v13.5M15 6.5V20"/>', () => { tripRecenter(false); tripFocus(null, true); }),
  navBtn("nav-voice", "Mute directions", '<path d="M4 9v6h4l5 4V5L8 9Z"/><path d="M16.5 8.5a5 5 0 0 1 0 7M19 6a8.5 8.5 0 0 1 0 12"/>', () => {
   const on = !voiceOn(trip && trip.option.legs[trip.step]);
   try { localStorage.setItem(VOICE_KEY, on ? "on" : "off"); } catch { /* storage blocked */ }
   if (!on && "speechSynthesis" in window) speechSynthesis.cancel();
   voiceSync();
   toast(on ? "Spoken directions on." : "Spoken directions off.");
  }),
  navBtn("nav-buses", "Show all buses", BUS_GLYPH.replace(/^<svg[^>]*>|<\/svg>$/g, ""), () => {
   const on = !showAllBuses();
   setShowAllBuses(on);
   toast(on ? "Showing every live bus around." : "Showing only the buses of your trip.");
  }),
  navBtn("nav-me", "Follow me", '<path d="M12 2.5 19.5 20 12 16.2 4.5 20Z"/>', () => { compassStart(); tripRecenter(true); }));
 side.lastChild.id = "trip-recenter";
 side.children[3].id = "trip-buses";
 side.children[2].id = "trip-voice";
 // bottom: arrival, the main action, and the details
 const bottom = el("div", "nav-bottom");
 const eta = el("div", "nav-eta");
 const end = navBtn("nav-end", "End trip", '<path d="M6 6l12 12M18 6 6 18"/>', () => { if (confirm("End this trip?")) tripEnd(); });
 const mid = el("button", "nav-eta-main"); mid.type = "button"; mid.id = "nav-eta-main";
 mid.setAttribute("aria-expanded", "false"); mid.setAttribute("aria-controls", "trip-details");
 mid.append(el("strong", null, ""), el("span", null, ""));
 const more = el("span", "nav-more"); more.setAttribute("aria-hidden", "true");
 more.innerHTML = '<svg viewBox="0 0 24 24"><path d="m6 15 6-6 6 6"/></svg>'; // constant markup only
 mid.append(more);
 mid.addEventListener("click", () => navDetails(mid.getAttribute("aria-expanded") !== "true"));
 eta.append(end, mid);
 const action = el("div", "nav-action"); action.id = "nav-action";
 const details = el("div", "trip-scroll"); details.id = "trip-details"; details.hidden = true;
 const h = el("h2", "trip-title"); h.id = "trip-title";
 const sub = el("p", "trip-sub"); sub.id = "trip-sub";
 const now = el("div", "trip-now"); now.id = "trip-now";
 const steps = el("ol", "trip-steps"); steps.id = "trip-steps"; steps.setAttribute("aria-label", "Your steps");
 const src = el("p", "trip-src"); src.id = "trip-src";
 details.append(h, sub, now, steps, src);
 bottom.append(eta, action, details);
 const credit = el("p", "nav-credit");
 credit.append("© ");
 const osm = el("a", null, "OpenStreetMap"); osm.href = "https://www.openstreetmap.org/copyright"; osm.target = "_blank"; osm.rel = "noopener";
 credit.append(osm, " contributors");
 const speed = el("div", "nav-speed"); speed.id = "nav-speed"; speed.hidden = true;
 speed.append(el("strong", null, "0"), el("span", null, "km/h"));
 s.append(map, top, side, speed, credit, bottom);
 document.body.append(s);
 s.addEventListener("keydown", e => { if (e.key === "Escape") tripMinimise(); });
 return s;
}
/** Opens or closes the details under the arrival time; the map keeps your arrow in the free space. */
function navDetails(open) {
 const mid = $("nav-eta-main"), d = $("trip-details");
 if (!mid || !d) return;
 mid.setAttribute("aria-expanded", String(open));
 d.hidden = !open;
 if (open) { navDirsDraw(); tripOverviewDraw(); }
 if (meFollow && meMarker) navFollow(meMarker.getLatLng());
}
function tripMini() {
 let m = $("trip-mini");
 if (m) return m;
 m = el("button", "trip-mini"); m.id = "trip-mini"; m.type = "button"; m.hidden = true;
 m.addEventListener("click", tripOpen);
 document.body.append(m);
 return m;
}

function tripOpen() {
 if (!trip) return;
 const s = tripSheet();
 tripCoverOthers(); // the trip comes first: the restaurant panel, the Assistant and other pop-ups step aside
 s.hidden = false;
 tripMini().hidden = true;
 document.body.classList.add("trip-open");
 $("trip-title").textContent = `To ${trip.target.name}`;
 tripDrawMap();
 tripUpdate();
 clearInterval(tripTimer);
 tripTimer = setInterval(tripUpdate, TRIP_EVERY_MS);
 tripWatchStart();
 setTimeout(() => { const b = s.querySelector("#nav-action .button"); (b || s.querySelector(".nav-min")).focus({ preventScroll: true }); }, 50);
}
/**
 * What the trip screen covered when it opened, to put back when it is made small or ended.
 * Pop-up panels (dialogs) must close: an open one makes everything else, the trip too, untouchable.
 */
let tripCovered = null;
function tripCoverOthers() {
 if (tripCovered) return;
 const rs = document.querySelector("dialog.restaurant-sheet[open]");
 tripCovered = { restaurant: rs && rs._r ? rs._r : null, scroll: rs ? rs.scrollTop : 0, assistant: document.body.classList.contains("assistant-open") };
 document.querySelectorAll("dialog[open]").forEach(d => d.close());
 if (tripCovered.assistant && typeof assistantToggle === "function") assistantToggle(false, { noFocus: true });
}
function tripUncoverOthers() {
 const c = tripCovered;
 tripCovered = null;
 if (!c) return;
 if (c.restaurant && typeof openRestaurantDetails === "function") {
  openRestaurantDetails(c.restaurant);
  const rs = document.querySelector("dialog.restaurant-sheet[open]");
  if (rs) setTimeout(() => { rs.scrollTop = c.scroll; }, 400); // back to where you were (the trip part loads a moment later)
 }
 if (c.assistant && typeof assistantToggle === "function") assistantToggle(true, { noFocus: true });
}
function tripMinimise() {
 const s = $("trip-sheet");
 if (s) s.hidden = true;
 document.body.classList.remove("trip-open");
 if (tripArea) { tripArea.stop(); tripArea = null; } // no bus updates while the map is out of sight
 if (trip) { const m = tripMini(); m.hidden = false; tripMiniText(); m.focus({ preventScroll: true }); }
 tripUncoverOthers();
}
function tripMiniText() {
 const m = $("trip-mini");
 if (!m || !trip) return;
 m.replaceChildren(tripIcon("go"), el("strong", null, `To ${trip.target.name}`), el("span", null, trip.mini || "Trip in progress"), el("span", "trip-mini-open", "Open"));
}
function tripEnd() {
 clearInterval(tripTimer);
 tripWatchStop();
 trip = null; tripSave();
 navWalk = navCard = null;
 navAlerts = null; navSpoken = {};
 if ("speechSynthesis" in window) speechSynthesis.cancel();
 if (tripArea) { tripArea.stop(); tripArea = null; }
 const s = $("trip-sheet"); if (s) s.hidden = true;
 const m = $("trip-mini"); if (m) m.hidden = true;
 document.body.classList.remove("trip-open");
 if (tripMapObj) { tripMapObj.remove(); tripMapObj = null; }
 driveOn = false;
 const tm = $("trip-map"); if (tm) { tm.style.cssText = ""; tm.classList.remove("is-drive"); tm._side = 0; }
 if (s) s.classList.remove("is-drive");
 tripUncoverOthers();
 document.dispatchEvent(new CustomEvent("fnf:trip"));
}

function tripDrawMap() {
 if (typeof L === "undefined") { $("trip-map").hidden = true; return; }
 if (tripMapObj) tripMapObj.remove();
 tripMapObj = L.map("trip-map", { zoomControl: false, attributionControl: false, tap: false });
 L.control.attribution({ position: "topright", prefix: false }).addTo(tripMapObj); // the bottom card covers the usual corner
 L.tileLayer(TILE_URL, { maxZoom: 19, attribution: '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors' }).addTo(tripMapObj);
 tripRouteLayer = L.layerGroup().addTo(tripMapObj);
 tripGuideLayer = L.layerGroup().addTo(tripMapObj);
 tripAreaLayer = L.layerGroup().addTo(tripMapObj);
 tripBusLayer = L.layerGroup().addTo(tripMapObj);
 tripAlertLayer = L.layerGroup().addTo(tripMapObj);
 navAlertMarkers();
 voiceSync();
 if (tripArea) tripArea.stop();
 tripArea = areaBuses(tripMapObj, tripAreaLayer, routeKeysOf(trip.option), tripBusLayer); // other buses, when "All buses" is on
 busToggleSync();
 tripFocused = null;
 meMarker = meHalo = meFix = null; meFollow = true; meSeen = false;
 tripMapObj.on("dragstart", () => tripRecenter(false)); // you looked around: stop following until you ask
 tripRecenter(true);
 tripDrawRoute();
}
const legPoints = l => latlngs(l.lats && l.lats.length ? l.lats : [l.fromLat, l.toLat], l.lons && l.lons.length ? l.lons : [l.fromLon, l.toLon]);
/** The route with the step you're on drawn bold and the others faded; start and end pins. */
function tripDrawRoute() {
 if (!tripMapObj || !trip) return;
 tripRouteLayer.clearLayers();
 const legs = trip.option.legs, now = trip.step;
 const draw = (l, on) => {
  const pts = legPoints(l);
  if (l.mode === "WALK") routeLine(tripRouteLayer, pts, isDark() ? "#E8E2D6" : "#3C4043", { dashed: true, weight: on ? 6 : 4, faded: !on && now < legs.length });
  else routeLine(tripRouteLayer, pts, l.color || BUS_GREEN, { weight: on ? 9 : 5, faded: !on && now < legs.length });
 };
 legs.forEach((l, i) => { if (i !== now) draw(l, false); });
 if (legs[now] && !isNav(legs[now])) draw(legs[now], true); // on top (a step you move yourself is the bold blue guide)
 navGuideDraw();
 stopTags(tripRouteLayer, legs);
 const layer = tripRouteLayer;
 legs.forEach(l => { if (l.mode !== "WALK") stepLive(l).then(d => { if (d && layer === tripRouteLayer) drawStops(layer, l, d.stops); }); });
 L.marker([legs[0].fromLat, legs[0].fromLon], { icon: pin("from", "UM"), keyboard: false }).addTo(tripRouteLayer);
 L.marker([trip.target.lat, trip.target.lon], { icon: pin("to", "🍽"), keyboard: false }).addTo(tripRouteLayer);
}
/** Shows the step you're on: its whole path (or the whole trip once you've arrived). */
function tripFocus(l, whole) {
 if (!tripMapObj) return;
 tripMapObj.invalidateSize();
 if (!whole && meFollow && meMarker) { navFollow(meMarker.getLatLng(), false); return; } // following you
 const b = L.latLngBounds([]);
 (l ? [l] : trip.option.legs).forEach(x => legPoints(x).forEach(p => b.extend(p)));
 const g = navGaps();
 if (b.isValid()) tripMapObj.fitBounds(b, { paddingTopLeft: [24, g.top + 16], paddingBottomRight: [72, g.bottom + 16], maxZoom: 17 });
}
/** How much of the map the top and bottom cards cover, in pixels. */
function navGaps() {
 const s = $("trip-sheet"), t = s && s.querySelector(".nav-top"), b = s && s.querySelector(".nav-bottom");
 const box = s ? s.getBoundingClientRect() : { top: 0, bottom: 0 };
 return { top: t ? t.getBoundingClientRect().bottom - box.top : 0, bottom: b ? box.bottom - b.getBoundingClientRect().top : 0 };
}
/** Centres the map on you in the space between the two cards (like Waze, your arrow sits low, the road ahead shows). */
function navFollow(p, animate = true) {
 if (!tripMapObj) return;
 driveViewSync();
 const l = trip && trip.option.legs[trip.step];
 const minZ = l && (l.mode === "DRIVE" || l.mode === "CAR") ? 15 : l && l.mode === "CYCLE" ? 16 : 17;
 if (driveOn) { tripMapObj.setView(p, Math.max(tripMapObj.getZoom() || 16, 16), { animate }); return; } // the map's centre sits under your arrow
 const z = Math.max(tripMapObj.getZoom() || minZ, minZ), g = navGaps();
 const shift = (g.top - g.bottom) / 2 + 40; // your arrow sits this far below the map's centre: a little low, more road ahead
 const c = tripMapObj.unproject(tripMapObj.project(p, z).subtract([0, shift]), z);
 tripMapObj.setView(c, z, { animate });
}

/*
 * Driving and cycling: the driver's view, like Waze. The map turns so the way you're going is always up, and tilts
 * back so you see more road ahead; your arrow sits low on the screen. (Walking, buses and trains keep north up:
 * a passenger or a walker reads the map, a driver follows the arrow.)
 * Leaflet can't turn a map, so the map's box itself is turned and tilted (CSS). The box is made bigger than the
 * screen, centred on your arrow, so its turned corners never show. While it is on, dragging is off; "See the whole
 * trip" goes back to the flat map, and "Follow me" comes back to this view.
 */
let driveOn = false;
const DRIVE_TILT = 34, DRIVE_MAX_SIDE = 2600; // how far the map leans back (degrees), and the biggest map box (px) worth loading
function driveWanted() {
 const l = trip && trip.option.legs[trip.step];
 return !!(l && isNav(l) && l.mode !== "WALK" && meFollow && meSeen && tripMapObj && !$("trip-sheet").hidden);
}
/** Turns the driver's view on or off as needed, sizes the map's box, and turns it to your heading. */
function driveViewSync() {
 const m = $("trip-map"), sheet = $("trip-sheet");
 if (!m || !sheet || !tripMapObj) return;
 const want = driveWanted();
 if (want !== driveOn) {
  driveOn = want;
  m.classList.toggle("is-drive", want);
  sheet.classList.toggle("is-drive", want);
  ["dragging", "touchZoom", "doubleClickZoom", "scrollWheelZoom", "boxZoom", "keyboard"].forEach(k => { const h = tripMapObj[k]; if (h) want ? h.disable() : h.enable(); });
  if (!want) { m.style.cssText = ""; m._side = 0; tripMapObj.invalidateSize({ pan: false }); return; }
 }
 if (!want) return;
 const s = sheet.getBoundingClientRect(), g = navGaps();
 const px = s.width / 2, py = Math.round(s.height - g.bottom - (s.height - g.bottom - g.top) * 0.2); // your arrow: low, mid-width
 const far = Math.max(Math.hypot(px, py), Math.hypot(px, s.height - py)); // the screen corner furthest from your arrow
 // Tilted by t with the eye d px away, a point h px up the map shows h·cos t·d / (d + h·sin t) px up the screen.
 // Solving for the corner gives the half-size the box needs; a wide screen needs a huge box, so it leans back less.
 const d = s.height * 1.6;
 let tilt = DRIVE_TILT, half = Infinity;
 for (; tilt > 0; tilt -= 2) {
  const r = tilt * Math.PI / 180, den = d * Math.cos(r) - far * Math.sin(r);
  if (den > 0) { half = far * d / den * 1.08; if (half * 2 <= DRIVE_MAX_SIDE) break; }
 }
 if (tilt <= 0) { tilt = 0; half = far * 1.08; }
 const side = Math.ceil(half * 2);
 if (m._side !== side || m._py !== py) {
  Object.assign(m.style, { inset: "auto", left: `${Math.round(px - side / 2)}px`, top: `${py - side / 2}px`, width: `${side}px`, height: `${side}px` });
  m._side = side; m._py = py;
  tripMapObj.invalidateSize({ pan: false });
  if (meFix) tripMapObj.setView(meFix, tripMapObj.getZoom(), { animate: false });
 }
 m.style.transform = `perspective(${Math.round(d)}px) rotateX(${tilt}deg) rotate(${-Math.round(meShown)}deg)`;
}
window.addEventListener("resize", () => { if (driveOn) { const m = $("trip-map"); if (m) m._side = 0; driveViewSync(); } });

// Trip settings (Settings › Trips), kept on this device. All on unless switched off.
const TRIP_NOTIFY_KEY = "fnf.trip.notify", TRIP_LOCATION_KEY = "fnf.trip.location";
const tripSetting = k => { try { return localStorage.getItem(k) !== "off"; } catch { return true; } };
const tripNotifyOn = () => tripSetting(TRIP_NOTIFY_KEY);
const tripLocationOn = () => tripSetting(TRIP_LOCATION_KEY);

function alertOnce(id, title, body) {
 if (!trip || trip.alerted[id]) return;
 trip.alerted[id] = true; tripSave();
 if (tripNotifyOn()) { // "Trip alerts" in Settings: a phone notification (when the app is in the background) and a buzz
  if ("Notification" in window && Notification.permission === "granted" && document.hidden) {
   try { new Notification(title, { body, tag: "fnf-trip" }); } catch { /* some phones only allow it from a service worker */ }
  }
  if (navigator.vibrate) navigator.vibrate([200, 100, 200]);
 }
 toast(title + (body ? ": " + body : ""));
}

/**
 * No location yet: ask for it (the trip then follows you and moves on by itself). Only when location is blocked
 * is there a small "I'm here" fallback (the step's own words, e.g. "I'm at KL Gateway").
 */
let tripLocBlocked = false, tripWatchAt = 0, tripLocPerm = "unknown"; // "granted" | "prompt" | "denied" | "unknown"
const LOCATE_WAIT_MS = 8000; // the first GPS reading can take a few seconds: don't ask for location meanwhile
function locationAsk(manualLabel) {
 const box = el("div", "nav-locate");
 // still finding you (location is allowed, or we can't tell yet): a quiet line, not a button that flashes away
 const finding = tripLocationOn() && !tripLocBlocked && tripLocPerm !== "prompt" && tripLocPerm !== "denied"
  && tripWatch != null && Date.now() - tripWatchAt < LOCATE_WAIT_MS;
 if (finding) {
  box.classList.add("is-finding");
  box.append(el("p", null, "Finding your location…"));
  setTimeout(() => { if (trip && !meSeen) tripUpdate(); }, LOCATE_WAIT_MS - (Date.now() - tripWatchAt) + 50); // still nothing: ask then
  return box;
 }
 if (!tripLocationOn()) {
  box.append(el("p", null, "Location is off for trips (Settings › Trips), so tap when you get there."));
  const here = el("button", "button outline", manualLabel); here.type = "button";
  here.addEventListener("click", tripNext);
  box.append(here);
 } else if (!tripLocBlocked) {
  box.append(el("p", null, "Turn on location and the trip follows you: no tapping, it moves on by itself."));
  const on = el("button", "button", "Turn on location"); on.type = "button";
  on.addEventListener("click", () => { compassStart(); tripWatchStart(); toast("Allow location when your browser asks."); });
  box.append(on);
 } else {
  box.append(el("p", null, "Location is blocked for this site, so the trip can't follow you. Allow it in your browser's site settings, or tap when you get there."));
  const here = el("button", "button outline", manualLabel); here.type = "button";
  here.addEventListener("click", tripNext);
  box.append(here);
 }
 return box;
}

/** Moves to the next step (or the end). */
function tripNext() {
 if (!trip) return;
 const l = trip.option.legs[trip.step];
 if (trip.phase === "go" && hasPhases(l)) {
  const a = arrivalsNow(l)[0]; // the bus you got on: the first live one, if it was at or near the stop
  trip.phase = "ride"; trip.boardAt = Date.now(); trip.vehicleId = a && a.live && a.minutes <= 6 ? a.vehicleId : null;
 } else { trip.step++; trip.phase = "go"; trip.boardAt = 0; trip.vehicleId = null; navVeh = null; }
 tripSave();
 tripUpdate();
}

/** Fetches what the current step needs, then draws the "now" card and the step list. */
let tripAgain = false;
async function tripUpdate() {
 if (!trip) return;
 driveViewSync(); // a new step: driving or cycling turns the view on, walking or a ride turns it off
 if (tripBusy) { tripAgain = true; return; } // one more pass once this one is done (a GPS fix or a step changed meanwhile)
 const s = $("trip-sheet");
 if (!s) return;
 tripBusy = true;
 try {
  const o = trip.option, k = trip.step, l = o.legs[k];
  const now = $("trip-now");
  let card;
  if (!l) card = tripDoneCard();
  else if (l.mode === "WALK") card = await tripWalkCard(l, o.legs[k + 1], k === o.legs.length - 1);
  else if (isNav(l)) card = tripNavCard(l);
  else if (l.mode === "CAR") card = trip.phase === "go" ? tripMeetCard(l) : tripCarCard(l);
  else if (trip.phase === "go") card = await tripBoardCard(l);
  else card = await tripRideCard(l);
  if (!trip) return;
  // the main button ("I'm at the stop", "I'm on the bus", Finish) always shows; the rest of the card is the details
  // with your location the trip moves on by itself: the manual button becomes a quiet "skip" in the details.
  // Without it (location off), it is the main button.
  // With your location on, the trip moves on by itself (any accuracy): no button to tap. The manual step stays
  // as a quiet "Skip this step" in the details. Without location, the card asks for it instead of "I'm at …".
  const manual = card.querySelector(".trip-next");
  let act = card.querySelector(".trip-done-row");
  if (manual) {
   const label = manual.textContent;
   manual.textContent = "Skip this step";
   manual.className = "button outline trip-next is-quiet";
   if (!meSeen) act = locationAsk(label);
  }
  $("nav-action").replaceChildren(...(act ? [act] : []));
  const crowd = card.querySelector(".trip-crowd");
  if (isTransitTrip()) {
   const ov = el("div", "trip-ov"); ov.id = "trip-ov";
   now.replaceChildren(ov, ...(crowd ? [crowd] : []), ...(manual ? [manual] : []));
  } else if (isNav(l)) {
   const dirs = el("ol", "nav-dirs"); dirs.id = "nav-dirs"; dirs.setAttribute("aria-label", "The road ahead");
   now.replaceChildren(el("h3", "nav-dirs-title", "The road ahead"), dirs, ...(manual ? [manual] : []));
  } else now.replaceChildren(card);
  tripStepList();
  const rides = o.legs.filter(x => x.mode !== "WALK").map(x => x.line).join(" › ");
  $("trip-sub").textContent = rides ? `By ${rides}` : "On foot all the way";
  if (isNav(l)) await navWalkLoad(l);
  navDirsDraw();
  tripOverviewDraw();
  if (l && (l.mode === "DRIVE" || l.mode === "CYCLE")) navWeatherLoad();
  if (l && (l.mode === "DRIVE" || l.mode === "CYCLE")) navAlertsLoad(l); // speed cameras, bumps, accidents… (refreshed every 2 min)
  if (!trip) return;
  navTopDraw(card);
  navEtaDraw();
  tripFocusOnce(k + trip.phase);
  tripMiniText();
 } finally {
  tripBusy = false;
  if (tripAgain) { tripAgain = false; setTimeout(tripUpdate, 0); }
 }
}
let tripFocused = null;
function tripFocusOnce(key) {
 if (tripFocused === key) return;
 tripFocused = key;
 tripDrawRoute();
 tripFocus(trip.option.legs[trip.step]);
}

// ---------- step kinds ----------
// WALK, CYCLE and DRIVE (car or motorbike) are steps you move yourself: turn-by-turn on the blue line.
// BUS and RAIL are rides you wait for; CAR is a carpool: meet the group, then ride as a passenger.
const isNav = l => !!l && (l.mode === "WALK" || l.mode === "CYCLE" || l.mode === "DRIVE");
const hasPhases = l => !!l && (l.mode === "BUS" || l.mode === "RAIL" || l.mode === "CAR"); // "go" (wait / meet) then "ride"
const navProfile = l => l.mode === "CYCLE" ? "bike" : l.mode === "DRIVE" ? "car" : "foot";
const navVerb = l => l.mode === "CYCLE" ? "Ride" : l.mode === "DRIVE" ? (l.vehicle === "moto" ? "Ride" : "Drive") : "Walk";
/** Metres a minute: on foot 75, a bicycle 250; a car or motorbike the plan's own speed (traffic included). */
function navSpeed(l) {
 if (l.mode === "WALK") return WALK_M_PER_MIN;
 if (l.mode === "CYCLE") return 250;
 const pts = asLL(legPoints(l));
 return Math.max(100, pathLen(pts, 0, pts.length - 1) / Math.max(1, l.rideMin || 1));
}
const CAR_SVG = '<path d="M5 16V11l2-5h10l2 5v5"/><path d="M4 16h16v2H4zM5 11h14"/><circle cx="8" cy="14" r=".8"/><circle cx="16" cy="14" r=".8"/>';
const BIKE_SVG = '<circle cx="6" cy="16" r="3.5"/><circle cx="18" cy="16" r="3.5"/><path d="M6 16l4-7h5l3 7M10 9 8.5 6H7M15 9l-2 7"/>';
/** Minutes until a local date-time like "2026-12-08T19:00" (negative when it has passed). */
const minsUntil = iso => Math.round((new Date(iso).getTime() - Date.now()) / 60000);

/**
 * A trip by car, motorbike, bicycle or carpool, in the same shape as a bus-and-train option (one step).
 * kind: "drive", "moto", "cycle" or "carpool". opts.pick: which drive route; opts.mine: your carpool ride.
 * Postcondition: null when there is no route to follow.
 */
function tripOptionFor(kind, travel, opts) {
 opts = opts || {};
 const d = travel && travel.drive, routes = d && Array.isArray(d.routes) ? d.routes : [];
 let lats, lons, mins, mode = "DRIVE", line = "car", color = ROUTE_BLUE;
 if (kind === "cycle") {
  const c = travel && travel.cycle;
  if (!c || !c.lats || c.lats.length < 2) return null;
  lats = c.lats; lons = c.lons; mins = c.minutes; mode = "CYCLE"; line = "bicycle"; color = BIKE_TEAL;
 } else {
  const r = routes[opts.pick || 0];
  if (!r || !r.lats || r.lats.length < 2) return null;
  lats = r.lats; lons = r.lons; mins = Math.round(((r.minutesLow || 0) + (r.minutesHigh || r.minutesLow || 0)) / 2) || 1;
  if (kind === "moto") { line = "motorbike"; color = BIKE_TEAL; }
  if (kind === "carpool") { mode = "CAR"; line = "carpool"; color = "#A8834F"; }
 }
 let metres = 0;
 for (let i = 1; i < lats.length; i++) metres += L.latLng(lats[i - 1], lons[i - 1]).distanceTo([lats[i], lons[i]]);
 const leg = { mode, line, color, vehicle: kind, lats, lons, rideMin: mins, walkMeters: Math.round(metres),
  fromLat: lats[0], fromLon: lons[0], toLat: lats[lats.length - 1], toLon: lons[lons.length - 1],
  fromName: travel.from && travel.from.name || "UM", toName: travel.to && travel.to.name || "your stop" };
 if (kind === "carpool") {
  const g = opts.mine || {};
  Object.assign(leg, { meetPlace: g.pickupPoint || "the pickup point", meetAt: g.departureDateTime, groupId: g.groupId || "", area: g.destinationArea || "" });
 }
 return { kind, legs: [leg], minutesTypical: mins };
}

// ---------- the navigation cards: next move (top) and arrival (bottom) ----------
// constant icon markup only (white strokes on the dark card)
const TURN_SVG = {
 straight: '<path d="M12 20V5M6 11l6-6 6 6"/>',
 right: '<path d="M6 20v-7a4 4 0 0 1 4-4h9M14 4l5 5-5 5"/>',
 left: '<path d="M18 20v-7a4 4 0 0 0-4-4H5M10 4 5 9l5 5"/>',
 "slight right": '<path d="M8 20v-6l8-8M10 6h6v6"/>',
 "slight left": '<path d="M16 20v-6L8 6M14 6H8v6"/>',
 "sharp right": '<path d="M7 20V8a3 3 0 0 1 5.4-1.8L18 14M18 8v6h-6"/>',
 "sharp left": '<path d="M17 20V8a3 3 0 0 0-5.4-1.8L6 14M6 8v6h6"/>',
 uturn: '<path d="M7 20V10a5 5 0 0 1 10 0v5M13 12l4 4 4-4"/>',
 roundabout: '<circle cx="12" cy="10" r="4"/><path d="M12 14v7M15 7l4-4M15 3h4v4"/>',
 arrive: '<path d="M12 21s-6-5.4-6-10a6 6 0 0 1 12 0c0 4.6-6 10-6 10Z"/><circle cx="12" cy="11" r="2"/>'
};
TURN_SVG.depart = TURN_SVG.straight; TURN_SVG.rotary = TURN_SVG.roundabout;
const TRAIN_SVG = '<rect x="6" y="3" width="12" height="13" rx="3"/><path d="M6 10h12M8 16l-2 5M16 16l2 5"/><circle cx="9" cy="13" r=".6"/><circle cx="15" cy="13" r=".6"/>';
const fmtDist = m => m < 950 ? `${Math.max(0, Math.round(m / 10) * 10)} m` : `${(m / 1000).toFixed(1)} km`;
const asLL = pts => pts.map(p => L.latLng(p));
function nearestIdx(pts, p) {
 let best = 0, d = Infinity;
 pts.forEach((q, i) => { const x = p.distanceTo(q); if (x < d) { d = x; best = i; } });
 return best;
}
function pathLen(pts, a, b) { let m = 0; for (let i = a; i < b; i++) m += pts[i].distanceTo(pts[i + 1]); return m; }
/**
 * The closest point to p on a path: i = the segment it is on, q = the point, d = metres from p.
 * (Flat-earth maths is fine over a few km.)
 */
function nearOnLine(pts, p) {
 if (pts.length < 2) return { i: 0, q: pts[0], d: p.distanceTo(pts[0]) };
 const kx = Math.cos(p.lat * Math.PI / 180) * 111320, ky = 110540;
 let best = { i: 0, q: pts[0], d: Infinity };
 for (let i = 0; i < pts.length - 1; i++) {
  const ax = (pts[i].lng - p.lng) * kx, ay = (pts[i].lat - p.lat) * ky;
  const dx = (pts[i + 1].lng - pts[i].lng) * kx, dy = (pts[i + 1].lat - pts[i].lat) * ky, l2 = dx * dx + dy * dy;
  const t = l2 ? Math.max(0, Math.min(1, -(ax * dx + ay * dy) / l2)) : 0;
  const d = Math.hypot(ax + t * dx, ay + t * dy);
  if (d < best.d) best = { i, d, q: L.latLng(pts[i].lat + (pts[i + 1].lat - pts[i].lat) * t, pts[i].lng + (pts[i + 1].lng - pts[i].lng) * t) };
 }
 return best;
}
/** Metres along the path from where you are (n from nearOnLine) to vertex b. */
const aheadTo = (pts, n, b) => n.q.distanceTo(pts[Math.min(n.i + 1, pts.length - 1)]) + pathLen(pts, Math.min(n.i + 1, pts.length - 1), b);
function remainOnLine(pts, p) { const n = nearOnLine(pts, p); return n.d + aheadTo(pts, n, pts.length - 1); }
const meNow = () => meSeen ? meFix : null; // your last GPS fix (the arrow glides behind it)

// Turn-by-turn for the walk you're on: first the planned walk (its start and end: a stop, a gate or the restaurant).
// Where you are is matched to the path here, on this device. Only when you are off the path is your area
// (rounded to ~100 m) sent once to find a new walking route from there; it is never saved.
let navWalk = null, navCard = null, navBus = null, navRerouteAt = 0;
const walkKey = l => navProfile(l) + ":" + [l.fromLat, l.fromLon, l.toLat, l.toLon].map(n => Number(n).toFixed(5)).join(",");
function walkOf(key, w, rerouted) {
 const pts = w.lats.map((a, i) => L.latLng(a, w.lons[i]));
 return { key, walk: w, pts, rerouted, sv: w.steps.map((s, i) => s.lat ? nearestIdx(pts, L.latLng(s.lat, s.lon)) : i === 0 ? 0 : pts.length - 1) };
}
const walkOk = w => w && w.steps && w.lats && w.lats.length >= 2;
async function navWalkLoad(l) {
 if (typeof L === "undefined") return;
 const key = walkKey(l);
 if (navWalk && navWalk.key === key) return;
 navWalk = { key, walk: null };
 let w = null;
 try { w = await api(`/bus/walk?fromLat=${l.fromLat}&fromLon=${l.fromLon}&toLat=${l.toLat}&toLon=${l.toLon}&mode=${navProfile(l)}`, { auth: false }); } catch { w = null; }
 if (!navWalk || navWalk.key !== key) return; // you moved on to another step meanwhile
 if (!walkOk(w)) { navWalk = null; return; } // no directions: "walk to …" now, try again next update
 navWalk = walkOf(key, w, false);
 const me = meNow();
 if (me) navMaybeReroute(me, 50);
}
/** The path you're following on this walk (street directions if we have them, else the plan's line). */
function navPath(l) { return navWalk && navWalk.walk && navWalk.key === walkKey(l) ? navWalk.pts : asLL(legPoints(l)); }
/** You're more than 60 m from the blue line: find a walking route from your area to the same place (at most every 45 s). */
async function navMaybeReroute(me, acc) {
 const l = trip && trip.option.legs[trip.step];
 if (!isNav(l) || acc > 100 || typeof L === "undefined") return;
 // back on the planned route after a detour: follow the plan again (its turns), not the detour's
 if (navWalk && navWalk.rerouted && navWalk.key === walkKey(l) && nearOnLine(asLL(legPoints(l)), me).d <= 40) {
  navWalk = null; navRerouteAt = 0;
  navWalkLoad(l); navGuideDraw(); navTopDraw(); navEtaDraw();
  return;
 }
 if (Date.now() - navRerouteAt < 45000) return;
 if (nearOnLine(navPath(l), me).d <= 60) return;
 navRerouteAt = Date.now();
 const key = walkKey(l), step = trip.step;
 let w = null;
 try { w = await api(`/bus/walk?fromLat=${me.lat.toFixed(3)}&fromLon=${me.lng.toFixed(3)}&toLat=${l.toLat}&toLon=${l.toLon}&mode=${navProfile(l)}`, { auth: false }); } catch { w = null; }
 if (!walkOk(w) || !trip || trip.step !== step) return;
 navWalk = walkOf(key, w, true);
 navGuideDraw(); navTopDraw(); navEtaDraw();
 tripUpdate(); // "leave now" uses the new walking time
}
/** The next move on a walk: which way to turn, how far until then, and where. */
function navTurnNow(l) {
 const dest = trip.step === trip.option.legs.length - 1 ? trip.target.name : shortStop(l.toName);
 const me = meNow();
 if (!navWalk || !navWalk.walk || navWalk.key !== walkKey(l)) {
  return { turn: "straight", metres: me ? me.distanceTo([l.toLat, l.toLon]) : l.walkMeters, text: `${navVerb(l)} to ${dest}` };
 }
 const { walk, pts, sv } = navWalk;
 const n = me ? nearOnLine(pts, me) : { i: 0, q: pts[0], d: 0 };
 if (n.d > 60) return { turn: "straight", metres: n.d, text: "Go back to the blue line" }; // off the route (a new one is on its way)
 let i = 1;
 while (i < walk.steps.length && sv[i] <= n.i) i++; // the first move still ahead of you
 if (i >= walk.steps.length) return { turn: "arrive", metres: n.d + aheadTo(pts, n, pts.length - 1), text: `Arrive at ${dest}` };
 const s = walk.steps[i];
 return { turn: s.turn, metres: n.d + aheadTo(pts, n, sv[i]), text: s.turn === "arrive" ? `Arrive at ${dest}` : s.text, i };
}
/**
 * The line to follow, like Waze: the walk ahead of you in bold blue along the streets, the part you've walked
 * in grey, and a dotted line from you to it when you're off it.
 */
function navGuideDraw() {
 if (!tripGuideLayer || !trip || typeof L === "undefined") return;
 tripGuideLayer.clearLayers();
 const l = trip.option.legs[trip.step];
 if (!isNav(l)) return;
 const pts = navPath(l), me = meNow();
 const n = me ? nearOnLine(pts, me) : { i: 0, q: pts[0], d: 0 };
 const line = (p, o) => L.polyline(p, Object.assign({ lineCap: "round", lineJoin: "round", interactive: false }, o)).addTo(tripGuideLayer);
 if (me && n.d <= 60) line(pts.slice(0, n.i + 1).concat([n.q]), { color: ROUTE_GREY, weight: 7, opacity: .9 });
 const ahead = (me && n.d <= 60 ? [n.q] : []).concat(pts.slice(me && n.d <= 60 ? n.i + 1 : 0));
 line(ahead, { color: "#fff", weight: 13, opacity: .95 });
 line(ahead, { color: ROUTE_BLUE, weight: 8 });
 if (me && n.d > 15) line([me, n.q], { color: ROUTE_BLUE, weight: 5, dashArray: "1 11", opacity: .95 });
}
// ---------- Waze-style: warnings on the road ahead, spoken directions, your speed (car, motorbike, bicycle) ----------
// Warnings come from /api/road/alerts for the route's area (OpenStreetMap cameras and bumps, TomTom live incidents).
// Each one is matched to the route here: only those on your road, ahead of you, are shown and spoken.
let navAlerts = null, tripAlertLayer = null, navSpoken = {};
const VOICE_KEY = "fnf.voice";
const ALERT_INFO = { // how far ahead to show it, when to say it, its colour, its spoken words
 CAMERA: { look: 700, say: 400, tone: "warn", words: "Speed camera ahead" },
 BUMP: { look: 300, say: 150, tone: "warn", words: "Speed bump ahead" },
 ACCIDENT: { look: 3000, say: 1500, tone: "bad", words: "Accident reported ahead" },
 JAM: { look: 3000, say: 1500, tone: "bad", words: "Traffic jam ahead" },
 CLOSED: { look: 3000, say: 2000, tone: "bad", words: "Road closed ahead" },
 FLOOD: { look: 3000, say: 2000, tone: "bad", words: "Flooding reported ahead" },
 ROADWORK: { look: 1500, say: 800, tone: "warn", words: "Road works ahead" },
 LANE_CLOSED: { look: 1500, say: 800, tone: "warn", words: "Lane closed ahead" },
 BROKEN_DOWN: { look: 1500, say: 800, tone: "warn", words: "Broken-down vehicle ahead" },
 HAZARD: { look: 1500, say: 800, tone: "warn", words: "Hazard reported ahead" }
};
const ALERT_SVG = { // constant icon markup only
 CAMERA: '<rect x="3" y="7" width="13" height="10" rx="2"/><path d="m16 11 5-3v8l-5-3"/><circle cx="9.5" cy="12" r="2.2"/>',
 BUMP: '<path d="M2 18h20M5 18c2-6 12-6 14 0"/>',
 ACCIDENT: '<path d="M12 3 2 20h20Z"/><path d="M12 10v4M12 17h.01"/>',
 JAM: '<rect x="3" y="9" width="8" height="6" rx="1.5"/><rect x="13" y="9" width="8" height="6" rx="1.5"/><path d="M5 17v1M9 17v1M15 17v1M19 17v1"/>',
 CLOSED: '<circle cx="12" cy="12" r="9"/><path d="M7 12h10"/>',
 FLOOD: '<path d="M2 15c2.5 0 2.5 2 5 2s2.5-2 5-2 2.5 2 5 2 2.5-2 5-2M7 11l5-7 5 7a5 5 0 0 1-10 0Z"/>',
 ROADWORK: '<path d="M4 20h16M7 20l3-12h4l3 12M8.5 14h7"/>',
 LANE_CLOSED: '<path d="M6 3v18M18 3v18M12 4v3M12 10v3M12 16v3"/>',
 BROKEN_DOWN: '<path d="M5 16V11l2-5h10l2 5v5M4 16h16v2H4z"/><path d="M12 8v3"/>',
 HAZARD: '<path d="M12 3 2 20h20Z"/><path d="M12 10v4M12 17h.01"/>'
};
/** Spoken directions: on for car and bicycle trips, off for walks, unless you chose with the speaker button. */
function voiceOn(l) {
 let v = null;
 try { v = localStorage.getItem(VOICE_KEY); } catch { v = null; }
 return v === "on" ? true : v === "off" ? false : !!l && l.mode !== "WALK";
}
function voiceSync() {
 const b = $("trip-voice"), on = voiceOn(trip && trip.option.legs[trip.step]);
 if (!b) return;
 b.title = on ? "Mute directions" : "Speak directions";
 b.setAttribute("aria-label", b.title);
 b.setAttribute("aria-pressed", String(on));
 b.classList.toggle("is-muted", !on);
}
/** Says something once (by id), when spoken directions are on. Uses the phone's own voice: nothing is sent. */
function navSay(id, text, l) {
 if (navSpoken[id] || !voiceOn(l) || !("speechSynthesis" in window)) return;
 navSpoken[id] = true;
 try {
  const u = new SpeechSynthesisUtterance(text);
  u.lang = "en-GB"; u.rate = 1;
  speechSynthesis.speak(u);
 } catch { /* no voice on this device */ }
}
const sayDist = m => m >= 950 ? `${(m / 1000).toFixed(1)} kilometres` : `${Math.max(50, Math.round(m / 50) * 50)} metres`;
/** "In 300 metres, turn right onto Jalan Universiti", then "Turn right" just before the turn. */
function navTurnSpeak(l, t) {
 if (!meNow() || t.i == null) return;
 const far = l.mode === "DRIVE" ? 500 : l.mode === "CYCLE" ? 200 : 100, near = l.mode === "DRIVE" ? 70 : l.mode === "CYCLE" ? 30 : 15;
 const words = t.text.charAt(0).toLowerCase() + t.text.slice(1);
 if (t.metres <= near) navSay(`turn-${trip.step}-${t.i}-now`, t.text, l);
 else if (t.metres <= far) navSay(`turn-${trip.step}-${t.i}-soon`, `In ${sayDist(t.metres)}, ${words}`, l);
}
async function navAlertsLoad(l) {
 if (typeof L === "undefined") return;
 const key = walkKey(l);
 if (navAlerts && navAlerts.key === key && Date.now() - navAlerts.at < 120000) return;
 const pts = navPath(l);
 let s = 90, w = 180, n = -90, e = -180;
 pts.forEach(q => { s = Math.min(s, q.lat); n = Math.max(n, q.lat); w = Math.min(w, q.lng); e = Math.max(e, q.lng); });
 const r = (v, up) => (up ? Math.ceil(v * 100 + 0.3) : Math.floor(v * 100 - 0.3)) / 100; // a little margin, ~1 km grid
 let list;
 try { list = await api(`/road/alerts?south=${r(s)}&west=${r(w)}&north=${r(n, 1)}&east=${r(e, 1)}`, { auth: false }); }
 catch { return; } // no warnings this time; the trip goes on
 if (!trip || walkKey(trip.option.legs[trip.step] || {}) !== key) return;
 // keep the ones on this road: cameras and bumps within 25 m of the line, incidents within 60 m; a bicycle skips cameras
 const on = (list || []).filter(a => !(l.mode === "CYCLE" && a.kind === "CAMERA") && ALERT_INFO[a.kind]
  && nearOnLine(pts, L.latLng(a.lat, a.lon)).d <= (a.kind === "CAMERA" || a.kind === "BUMP" ? 25 : 60));
 navAlerts = { key, at: Date.now(), list: on };
 navAlertMarkers();
 navAlertShow(l);
}
function navAlertMarkers() {
 if (!tripAlertLayer) return;
 tripAlertLayer.clearLayers();
 (navAlerts ? navAlerts.list : []).forEach(a => {
  const info = ALERT_INFO[a.kind];
  L.marker([a.lat, a.lon], { keyboard: false, zIndexOffset: 700, icon: L.divIcon({ className: "road-alert-wrap", iconSize: [28, 28], iconAnchor: [14, 14],
   html: `<span class="road-alert is-${info.tone}"><svg viewBox="0 0 24 24" aria-hidden="true">${ALERT_SVG[a.kind]}</svg></span>` }) })
   .bindTooltip(tipText(a.text + (a.delayMin ? ` · +${a.delayMin} min` : "")), { direction: "top", offset: [0, -14] }).addTo(tripAlertLayer);
 });
}
/** The next warning on your road ahead of you (within how far that kind is worth knowing), or null. */
function navAlertNext(l) {
 const me = meNow();
 if (!me || !navAlerts || navAlerts.key !== walkKey(l) || !navAlerts.list.length) return null;
 const pts = navPath(l), last = pts.length - 1, len = pathLen(pts, 0, last);
 const mine = len - aheadTo(pts, nearOnLine(pts, me), last);
 let best = null;
 navAlerts.list.forEach(a => {
  const along = len - aheadTo(pts, nearOnLine(pts, L.latLng(a.lat, a.lon)), last), ahead = along - mine;
  if (ahead >= -15 && ahead <= ALERT_INFO[a.kind].look && (!best || ahead < best.ahead)) best = { a, ahead: Math.max(0, ahead) };
 });
 return best;
}
/** The warning chip under the dark card, spoken once as you come close. */
function navAlertShow(l) {
 const chip = $("nav-alert");
 if (!chip) return;
 const x = l && (l.mode === "DRIVE" || l.mode === "CYCLE") ? navAlertNext(l) : null;
 chip.hidden = !x;
 if (!x) return;
 const info = ALERT_INFO[x.a.kind];
 chip.className = "nav-alert is-" + info.tone;
 const ico = el("span", "nav-alert-ico");
 ico.innerHTML = `<svg viewBox="0 0 24 24" aria-hidden="true">${ALERT_SVG[x.a.kind]}</svg>`; // constant markup only
 chip.replaceChildren(ico, el("strong", null, x.a.text), el("span", null, ` · ${fmtDist(x.ahead)}${x.a.delayMin ? ` · +${x.a.delayMin} min` : ""}`));
 if (x.ahead <= info.say) navSay(`alert-${x.a.kind}-${x.a.lat}-${x.a.lon}`, info.words + (x.a.delayMin ? `, about ${x.a.delayMin} minutes delay` : ""), l);
}
/** Your speed, bottom left, while driving or cycling (red over a camera's limit). */
function navSpeedDraw(mps) {
 const box = $("nav-speed"), l = trip && trip.option.legs[trip.step];
 if (!box) return;
 const show = !!l && (l.mode === "DRIVE" || l.mode === "CYCLE") && mps != null && !isNaN(mps);
 box.hidden = !show;
 if (!show) return;
 box.style.bottom = `${navGaps().bottom + 14}px`; // just above the arrival card, whatever its height
 const kmh = Math.round(mps * 3.6), near = navAlertNext(l);
 navKmh = kmh;
 const limit = near && near.a.kind === "CAMERA" ? Number((near.a.text.match(/(\d+) km\/h/) || [])[1]) : 0;
 box.firstChild.textContent = String(kmh);
 box.classList.toggle("is-over", !!limit && kmh > limit);
}

/** A bus & train trip (its open panel is the overview, not turn-by-turn). */
const isTransitTrip = () => !!trip && trip.option.legs.some(x => x.mode === "BUS" || x.mode === "RAIL");

// ---------- the road ahead (car, motorbike, bicycle; also a walk-only trip) ----------
// One list in the order you'll meet things: rain first (MET Malaysia), then every turn with how far you go after
// it, and the road warnings where they are (cameras with their limit, bumps, accidents, jams, works, closures,
// floods). Distances are from where you are now and update as you move; what you've passed drops off.
let navKmh = null, navWeather = null;
async function navWeatherLoad() {
 if (navWeather && Date.now() - navWeather.at < 30 * 60000) return;
 navWeather = { at: Date.now(), w: null };
 try { const o = await api("/bus/overview", { auth: false }); navWeather.w = o && o.weather; } catch { /* no forecast: no rain row */ }
 navDirsDraw();
}
function navDirsDraw() {
 const ol = $("nav-dirs"), d = $("trip-details");
 if (!ol || !d || d.hidden || !trip) return;
 const l = trip.option.legs[trip.step];
 if (!isNav(l)) return;
 if (!navWalk || !navWalk.walk || navWalk.key !== walkKey(l)) {
  ol.replaceChildren(el("li", "nav-dir-wait", navWalk ? "Loading directions…" : "Directions are not available right now: follow the blue line."));
  return;
 }
 const { walk, pts, sv } = navWalk, me = meNow(), last = pts.length - 1, len = pathLen(pts, 0, last);
 const n = me ? nearOnLine(pts, me) : { i: 0, q: pts[0], d: 0 };
 const mine = me ? len - aheadTo(pts, n, last) : 0;
 const dest = trip.step === trip.option.legs.length - 1 ? trip.target.name : shortStop(l.toName);
 const items = []; // { at: metres from you, row: <li> }
 const row = (cls, svg, text, sub, dist) => {
  const li = el("li", "nav-dir " + cls);
  const ico = el("span", "nav-dir-ico");
  ico.innerHTML = `<svg viewBox="0 0 24 24" aria-hidden="true">${svg}</svg>`; // constant markup only
  const words = el("span", "nav-dir-words");
  words.append(el("span", "nav-dir-text", text));
  if (sub) words.append(el("span", "nav-dir-sub", sub));
  li.append(ico, words, el("span", "nav-dir-dist", dist));
  return li;
 };
 // the turns, each with how far you then go
 for (let i = 1; i < walk.steps.length; i++) {
  if (me && sv[i] <= n.i) continue; // passed
  const st = walk.steps[i], at = me ? n.d + aheadTo(pts, n, sv[i]) : pathLen(pts, 0, sv[i]);
  const arrive = st.turn === "arrive";
  items.push({ at, row: row(arrive ? "is-arrive" : "is-turn", TURN_SVG[st.turn] || TURN_SVG.straight,
   arrive ? `Arrive at ${dest}` : st.text, arrive || !st.metres ? "" : `then ${fmtDist(st.metres)}${i + 1 < walk.steps.length && walk.steps[i + 1].turn !== "arrive" ? "" : " to the end"}`, fmtDist(at)) });
 }
 // the road warnings on your way (a bicycle skips cameras: already filtered when loaded)
 if (l.mode !== "WALK" && navAlerts && navAlerts.key === walkKey(l)) navAlerts.list.forEach(a => {
  const ahead = len - aheadTo(pts, nearOnLine(pts, L.latLng(a.lat, a.lon)), last) - mine;
  if (ahead < -15) return;
  const info = ALERT_INFO[a.kind];
  const limit = a.kind === "CAMERA" ? Number((a.text.match(/(\d+) km\/h/) || [])[1]) : 0;
  const over = !!limit && navKmh != null && navKmh > limit;
  const sub = a.kind === "CAMERA" ? (limit ? `Limit ${limit} km/h${navKmh != null ? ` · you ${navKmh} km/h` : ""}` : "Check your speed")
   : a.delayMin ? `About +${a.delayMin} min` : a.kind === "BUMP" ? "Slow down" : "Reported now (TomTom)";
  const li = row(`is-alert is-${info.tone}${over ? " is-over" : ""}`, ALERT_SVG[a.kind], a.text.replace(/ · \d+ km\/h$/, ""), sub, fmtDist(Math.max(0, ahead)));
  items.push({ at: Math.max(0, ahead), row: li });
 });
 items.sort((x, y) => x.at - y.at);
 const rows = items.map(x => x.row);
 if (rows.length) rows[0].classList.add("is-next");
 // rain first: it's about the whole way
 const w = navWeather && navWeather.w;
 if (l.mode !== "WALK" && w && w.wet) rows.unshift(row("is-weather", '<path d="M7 16a4 4 0 0 1-.6-8A5.5 5.5 0 0 1 17 8a3.5 3.5 0 0 1 .5 7"/><path d="M8 19l-1 2M12 19l-1 2M16 19l-1 2"/>',
  `Rain: ${w.now || w.summary || "expected now"}`, l.mode === "CYCLE" ? "Roads are slippery. Take care, or wait it out." : "Slow down and keep your distance.", "Now"));
 ol.replaceChildren(...(rows.length ? rows : [el("li", "nav-dir-wait", `Arrive at ${dest}`)]));
}

// ---------- the bus & train overview (Moovit-style) ----------
const WALK_SVG = '<circle cx="13" cy="4.5" r="1.8"/><path d="m10 21 2-6 3 3v3M9 12l2-4 4 2 2 3M11 8l-3 2-1 3"/>';
const iconSvg = inner => `<svg viewBox="0 0 24 24" aria-hidden="true">${inner}</svg>`;
/** How long, in words: "52 min" or "1 hr 2 min". */
const durWords = m => m >= 60 ? `${Math.floor(m / 60)} hr${m % 60 ? ` ${m % 60} min` : ""}` : `${m} min`;
/** A short line name for a chip: "T789", "KJ" for Kelana Jaya Line. */
const lineShort = l => l.mode === "RAIL" ? (String(l.line).match(/^([A-Z]{2,3}\d*)\b/) ? l.line : String(l.line).replace(/ Line$/, "").split(/\s+/).map(w => w[0]).join("").toUpperCase()) : l.line;
function tripOverviewDraw() {
 const box = $("trip-ov"), d = $("trip-details");
 if (!box || !d || d.hidden || !trip || !isTransitTrip()) return;
 const o = trip.option, legs = o.legs, k = trip.step;
 const plan = k < legs.length ? navPlan() : null;
 const total = o.fares && o.fares.total, fare = total && typeof fareRm === "function" ? fareRm(total.cashlessSen) : null;
 const head = el("div", "trip-ov-head");
 head.append(el("strong", null, plan ? durWords(plan.min) : "Arrived"), el("span", null, [plan ? `arrive ${plan.est ? "about " : ""}${clockIn(plan.min)}` : "", fare].filter(Boolean).join(" · ")));
 // the chain of chips: walk › bus › train › walk
 const chain = el("div", "trip-ov-chain");
 chain.setAttribute("aria-label", "The steps");
 legs.forEach((l, i) => {
  if (i) chain.append(el("span", "trip-ov-sep", "›"));
  const chip = el("span", "trip-ov-chip" + (l.mode === "WALK" ? " is-walk" : " is-ride") + (i < k ? " is-done" : i === k ? " is-now" : ""));
  if (l.color && /^#[0-9a-f]{3,8}$/i.test(l.color)) chip.style.setProperty("--ln", l.color);
  chip.innerHTML = iconSvg(l.mode === "WALK" ? WALK_SVG : l.mode === "RAIL" ? TRAIN_SVG : BUS_GLYPH.replace(/^<svg[^>]*>|<\/svg>$/g, "")); // constant markup only
  chip.append(el("b", null, l.mode === "WALK" ? String(i === k && meNow() ? walkLeftNow(l).min : walkMinsFor(l.walkMeters)) : lineShort(l)));
  chain.append(chip);
 });
 // "Leaves 4 min, 12 min from …": the next bus or train you're heading for
 const ni = legs.findIndex((l, i) => i >= k && (l.mode === "BUS" || l.mode === "RAIL") && !(i === k && trip.phase === "ride"));
 let leaves = null;
 if (ni >= 0) {
  const nl = legs[ni];
  leaves = el("p", "trip-ov-leaves");
  const arr = nl.mode === "BUS" ? arrivalsNow(nl).slice(0, 3) : [];
  if (arr.length) {
   leaves.append(document.createTextNode("Leaves "));
   if (arr[0].live) leaves.append(liveDot(), document.createTextNode(" "));
   leaves.append(el("strong", null, busClocks(arr)), document.createTextNode(` from ${shortStop(nl.fromName)}`));
  } else leaves.append(document.createTextNode(nl.everyMin ? `${nl.line}: every ${nl.everyMin} min from ${shortStop(nl.fromName)}` : `${busName(nl)} from ${shortStop(nl.fromName)}`));
 }
 // one row per step: its icon, what, where, when (clock times), and what's live now
 const times = k < legs.length ? legTimes() : legs.map(() => null);
 const clock = m => clockIn(Math.max(0, Math.round(m)));
 const ol = el("ol", "trip-ov-legs");
 legs.forEach((l, i) => {
  const li = el("li", "trip-ov-leg" + (i < k ? " is-done" : i === k ? " is-now" : ""));
  if (l.color && /^#[0-9a-f]{3,8}$/i.test(l.color)) li.style.setProperty("--ln", l.color);
  li.dataset.kind = l.mode === "WALK" ? "walk" : "ride";
  const ico = el("span", "trip-ov-ico" + (l.mode === "WALK" ? "" : " is-ride"));
  ico.innerHTML = iconSvg(l.mode === "WALK" ? WALK_SVG : l.mode === "RAIL" ? TRAIN_SVG : BUS_GLYPH.replace(/^<svg[^>]*>|<\/svg>$/g, "")); // constant markup only
  const where = i === legs.length - 1 ? trip.target.name : shortStop(l.toName);
  const tm = times[i];
  let title, sub, when = "", live = "";
  if (l.mode === "WALK") {
   // the step you're on counts from where you are now, so the title, the clock times and the total all agree
   const left = i === k && meNow() ? walkLeftNow(l) : null;
   title = left ? `Walk ${left.min} min · ${fmtDist(left.metres)}` : `Walk ${walkMinsFor(l.walkMeters)} min · ${fmtDist(l.walkMeters)}`;
   sub = `to ${where}`;
   if (tm) when = `${clock(tm.start)} – ${clock(tm.end)}`;
   if (left && left.metres > l.walkMeters * 1.3 + 100) live = `From where you are now. The plan was ${walkMinsFor(l.walkMeters)} min (${fmtDist(l.walkMeters)}) from ${shortStop(l.fromName)}`;
   else if (left) live = "From where you are now";
  } else {
   title = `${busName(l)} towards ${shortStop(l.towards) || "?"}`;
   sub = `${countOf(l.stops, "stop")} · about ${l.rideMin} min · get off at ${shortStop(l.toName)}`;
   const ab = tm && tm.est ? "about " : "";
   if (tm) when = tm.riding ? `Off at ${clock(tm.end)}` : `${l.mode === "RAIL" ? "Train" : "Bus"} ${ab}${clock(tm.start)} → off ${ab}${clock(tm.end)}`;
   if (i === k && trip.phase === "ride") { const r = rideLeftNow(l); live = r.stopsLeft != null ? `${countOf(r.stopsLeft, "stop")} left · ${r.min} min` : `${r.min} min left`; }
   else if (l.mode === "BUS") { const arr = arrivalsNow(l).slice(0, 2); live = arr.length ? `Next ${busClocks(arr)}${arr[0].live ? " · live" : " · timetable"}` : ""; }
   else live = tm && !tm.est ? "Timetable time" : l.everyMin ? `Every ${l.everyMin} min, so times are a guess` : "";
  }
  const words = el("div", "trip-ov-words");
  const top = el("div", "trip-ov-top");
  top.append(el("strong", null, title));
  if (when) top.append(el("span", "trip-ov-when", when));
  words.append(top, el("span", null, sub));
  if (live) words.append(el("span", "trip-ov-live", live));
  li.append(ico, words);
  if (i < k) li.setAttribute("aria-label", title + ": done");
  if (i === k) li.setAttribute("aria-current", "step");
  ol.append(li);
 });
 box.replaceChildren(head, chain, ...(leaves ? [leaves] : []), ol);
}

// ---------- how long is left, from where you are now ----------
const WALK_M_PER_MIN = 75; // the same pace the walking directions use
const walkMinsFor = m => Math.max(1, Math.ceil(m / WALK_M_PER_MIN));
/** A leg's live arrivals as of now (the minutes count down between fetches). Empty when not loaded. */
function arrivalsNow(l) {
 const hit = l && l.mode === "BUS" ? liveLast[stepId(l)] : null;
 if (!hit || !hit.data || !hit.data.arrivals) return [];
 const gone = (Date.now() - hit.at) / 60000;
 return hit.data.arrivals.map(a => Object.assign({}, a, { minutes: Math.round(a.minutes - gone) })).filter(a => a.minutes >= -1);
}
/** Bus times as clock times (what people check against their watch), the first also in minutes: "1:08 pm (in 4 min), 1:44 pm". */
const busClocks = arr => arr.map((a, i) => a.minutes <= 0 ? "due now" : clockIn(a.minutes) + (i === 0 ? ` (in ${a.minutes} min)` : "")).join(", ");
/** The first bus of a leg you can still catch if you reach its stop in inMin minutes. */
const catchFor = (l, inMin) => arrivalsNow(l).find(a => a.minutes >= inMin) || null;
/** The walk you're on: metres and minutes left from your GPS (else the whole walk). */
function walkLeftNow(l) {
 const me = meNow();
 const metres = me && typeof L !== "undefined" ? remainOnLine(navPath(l), me)
  : navWalk && navWalk.walk && navWalk.key === walkKey(l) ? navWalk.walk.metres : l.walkMeters;
 return { metres, min: l.mode === "WALK" ? walkMinsFor(metres) : Math.max(1, Math.ceil(metres / navSpeed(l))) };
}
/**
 * The ride you're on: stops, minutes and metres to your stop. Best first: your bus's own GPS; else your phone's
 * GPS on the bus route (the plan's average bus speed, stops included); else your distance to the stop; else a timer.
 */
let navVeh = null;
function rideLeftNow(l) {
 const pts = asLL(legPoints(l)), len = Math.max(1, pathLen(pts, 0, pts.length - 1));
 const perMin = len / Math.max(1, l.rideMin), me = meNow();
 let r;
 if (me) {
  const n = nearOnLine(pts, me);
  if (n.d <= 150) {
   const metres = aheadTo(pts, n, pts.length - 1), mine = len - metres;
   const hit = liveLast[stepId(l)], stops = hit && hit.data && hit.data.stops;
   let stopsLeft = null;
   if (stops && stops.length >= 2) stopsLeft = stops.slice(1).filter(st => {
    const ns = nearOnLine(pts, L.latLng(st.lat, st.lon));
    return len - aheadTo(pts, ns, pts.length - 1) > mine + 30;
   }).length;
   r = { metres, min: Math.ceil(metres / perMin), stopsLeft, how: "your GPS" };
  } else {
   const metres = me.distanceTo([l.toLat, l.toLon]) * 1.3; // roads are longer than a straight line
   r = { metres, min: Math.ceil(metres / perMin), stopsLeft: null, how: "your location" };
  }
 } else {
  const frac = Math.max(0, 1 - (Date.now() - trip.boardAt) / 60000 / Math.max(1, l.rideMin));
  r = { metres: len * frac, min: Math.ceil(l.rideMin * frac), stopsLeft: null, how: "timetable" };
 }
 if (navVeh && navVeh.step === trip.step && Date.now() - navVeh.at < 90000) { // your bus's GPS knows the stops best
  r.stopsLeft = navVeh.stopsLeft;
  if (navVeh.min != null) r.min = Math.max(0, Math.round(navVeh.min - (Date.now() - navVeh.at) / 60000));
  r.how = "bus GPS";
 }
 return r;
}
/** Minutes and metres from now to the restaurant: what's left of this step, the waits for the buses you can catch, the rest. */
/**
 * When each step starts and ends, in minutes from now (null for steps already done), and its metres to go:
 * what's left of the step you're on, the waits for the buses you can still catch, the rest as planned.
 */
function legTimes() {
 const legs = trip.option.legs, out = legs.map(() => null);
 let t = 0;
 for (let i = trip.step; i < legs.length; i++) {
  const l = legs[i], cur = i === trip.step;
  if (isNav(l)) {
   const w = cur ? walkLeftNow(l) : { metres: l.walkMeters, min: l.mode === "WALK" ? walkMinsFor(l.walkMeters) : l.rideMin };
   out[i] = { start: t, end: t + w.min, metres: w.metres }; t += w.min; continue;
  }
  if (cur && trip.phase === "ride") { const r = rideLeftNow(l); out[i] = { start: 0, end: t + r.min, metres: r.metres, riding: true }; t += r.min; continue; }
  const pts = asLL(legPoints(l)), metres = pathLen(pts, 0, pts.length - 1);
  let wait, est = false;
  if (l.mode === "CAR") wait = Math.max(0, l.meetAt ? minsUntil(l.meetAt) - t : 0); // the carpool leaves at its time
  else {
   const a = catchFor(l, t);
   if (a) { wait = Math.max(0, a.minutes - t); est = !a.live; }
   else { const tw = timetableWait(l, t); wait = tw.wait; est = !tw.exact; }
  }
  out[i] = { start: t + wait, end: t + wait + l.rideMin, metres, wait, est }; t += wait + l.rideMin;
 }
 return out;
}
/** Minutes from now to a clock time like "12:09 pm" (today, or just after midnight); null when unreadable. */
function minsToClock(s) {
 const m = /^(\d{1,2}):(\d{2})\s*([ap]m)$/i.exec(String(s || "").trim());
 if (!m) return null;
 const at = new Date();
 at.setHours((Number(m[1]) % 12) + (m[3].toLowerCase() === "pm" ? 12 : 0), Number(m[2]), 0, 0);
 let d = Math.ceil((at.getTime() - Date.now()) / 60000); // up, so clockIn(d) shows the same minute
 if (d < -720) d += 1440; // "12:10 am" seen late at night is tomorrow
 return d;
}
/**
 * The wait for a train (or a bus with no live times yet) if you reach its stop in t minutes.
 * exact: the planner's own timetable time is still ahead of you. Otherwise an estimate: the next one a gap later
 * (when that time was missed by under an hour), else half a gap, the average wait when trains come every N min.
 */
function timetableWait(l, t) {
 const d = l.departs ? minsToClock(l.departs) : null;
 if (d != null && d >= t) return { wait: d - t, exact: true };
 if (d != null && l.everyMin && t - d <= 60) { let m = d; while (m < t) m += l.everyMin; return { wait: m - t, exact: false }; }
 return { wait: l.everyMin ? Math.ceil(l.everyMin / 2) : 0, exact: false };
}
/** Minutes and metres from now to the restaurant (the end of the timeline). */
function navPlan() {
 const times = legTimes();
 let metres = 0, end = 0, est = false;
 times.forEach(x => { if (x) { metres += x.metres; end = Math.max(end, x.end); est = est || !!x.est; } });
 return { min: Math.max(1, Math.round(end)), metres, est };
}
const countOf = (n, w) => `${n} ${w}${n === 1 ? "" : "s"}`;
const busName = l => l.mode === "RAIL" ? l.line : "Bus " + l.line;

/** Draws the dark card top-left (and the line under it) for the step you're on, from your position now. */
function navTopDraw(card) {
 if (card) navCard = card;
 const box = $("nav-turn"), then = $("nav-then");
 if (!box || !trip) return;
 const legs = trip.option.legs, k = trip.step, l = legs[k];
 const ico = el("span", "nav-ico"), txt = el("div", "nav-txt");
 let svg, big, text, small = "", next = "", urgent = false, live = false;
 box.style.removeProperty("--ln");
 if (!l) { svg = TURN_SVG.arrive; big = "You're here"; text = trip.target.name; }
 else if (l.mode === "CAR") {
  svg = CAR_SVG; box.style.setProperty("--ln", "#A8834F");
  box.dataset.kind = "ride";
  if (trip.phase === "go") {
   const m = l.meetAt ? minsUntil(l.meetAt) : null;
   big = m == null ? "Meet" : m <= 0 ? "Now" : m < 60 ? `${m} min` : clockIn(m);
   text = `Meet at ${l.meetPlace}`;
   small = l.meetAt ? `The carpool leaves at ${clockIn(Math.max(0, m))}` : "";
   next = `Then about ${l.rideMin} min by car to ${trip.target.name}`;
   urgent = m != null && m <= 5;
   if (m != null && m <= 10) alertOnce(`meet-${k}`, "Time to meet your carpool", `At ${l.meetPlace}`);
  } else {
   const r = rideLeftNow(l), near = r.metres < 150;
   big = near ? "Almost there" : `${r.min} min`;
   text = `to ${trip.target.name}`;
   small = near ? "" : `${fmtDist(r.metres)} · there about ${clockIn(r.min)} · from ${r.how}`;
   trip.mini = near ? `Almost at ${trip.target.name}` : `${r.min} min to ${trip.target.name}`;
  }
 }
 else if (isNav(l)) {
  const t = navTurnNow(l), w = walkLeftNow(l), nl = legs[k + 1];
  svg = TURN_SVG[t.turn] || TURN_SVG.straight; big = fmtDist(t.metres); text = t.text;
  small = `${w.min} min ${l.mode === "WALK" ? "walk" : l.mode === "CYCLE" ? "by bicycle" : l.vehicle === "moto" ? "by motorbike" : "drive"} to ${k === legs.length - 1 ? trip.target.name : shortStop(l.toName)}`;
  if (l.mode !== "WALK") trip.mini = `${w.min} min to ${trip.target.name}`;
  navTurnSpeak(l, t);
  navAlertShow(l);
  if (nl && nl.mode === "BUS") {
   const all = arrivalsNow(nl), a = catchFor(nl, w.min);
   if (a) {
    const spare = a.minutes - w.min;
    urgent = spare <= 2;
    next = `${urgent ? "Leave now: " : ""}${busName(nl)} comes at ${clockIn(a.minutes)} (in ${a.minutes} min${a.live ? ", live" : ""})${urgent ? "" : ` · ${spare} min spare`}`;
    if (urgent) alertOnce(`leave-${k}`, "Time to go", `Walk to ${shortStop(l.toName)} now for ${nl.line}`);
   } else if (all.length) { next = `${busName(nl)} leaves in ${Math.max(0, all[0].minutes)} min: too soon on foot`; urgent = true; }
   else if (liveLast[stepId(nl)]) { next = `No ${nl.line} in the next 3 hours`; urgent = true; }
   else next = `Then ${busName(nl)} from ${shortStop(nl.fromName)}`;
  } else if (nl) next = nl.everyMin ? `Then ${nl.line}: a train every ${nl.everyMin} min` : `Then ${busName(nl)} from ${shortStop(nl.fromName)}`;
 } else {
  svg = l.mode === "RAIL" ? TRAIN_SVG : BUS_GLYPH.replace(/^<svg[^>]*>|<\/svg>$/g, "");
  if (l.color && /^#[0-9a-f]{3,8}$/i.test(l.color)) box.style.setProperty("--ln", l.color);
  if (trip.phase === "go" && l.mode === "BUS") {
   const all = arrivalsNow(l), a = all[0];
   if (a) {
    live = a.live;
    big = a.minutes <= 0 ? "Due now" : `${a.minutes} min`;
    text = `${busName(l)} comes at ${clockIn(Math.max(0, a.minutes))}`;
    small = a.live ? [`Live GPS`, a.stopsAway != null ? `${countOf(a.stopsAway, "stop")} away` : "", a.delayMin ? lateWords(a) : ""].filter(Boolean).join(" · ") : "Timetable time (no GPS from this bus yet)";
    next = all.length > 1 ? `After that: ${all.slice(1, 3).map(x => clockIn(Math.max(0, x.minutes))).join(", ")}` : `Then ride ${countOf(l.stops, "stop")} to ${shortStop(l.toName)}`;
    if (a.minutes <= 3) alertOnce(`near-${k}-${a.vehicleId || a.at}`, `${l.line} is almost here`, `About ${Math.max(0, a.minutes)} min to ${shortStop(l.fromName)}`);
   } else if (liveLast[stepId(l)]) { big = "No bus"; text = `No ${l.line} in the next 3 hours`; urgent = true; next = "Open Plan for another way"; }
   else { big = l.everyMin ? `every ${l.everyMin} min` : l.line; text = `${busName(l)} at ${shortStop(l.fromName)}`; small = "Loading bus times…"; }
  } else if (trip.phase === "go") { // trains: timetable only (Rapid KL has no live train data)
   const tw = timetableWait(l, 0);
   big = tw.exact ? (tw.wait <= 0 ? "Due now" : `${tw.wait} min`) : l.everyMin ? `every ${l.everyMin} min` : l.line;
   text = `${l.line} towards ${l.towards || "?"}`;
   small = tw.exact ? `Leaves ${l.departs} (timetable)` : l.everyMin ? `Next one in about ${tw.wait} min (timetable, no live train data)` : "Timetable";
   next = `Then ride ${countOf(l.stops, "stop")} to ${shortStop(l.toName)}`;
  } else {
   const r = rideLeftNow(l);
   const off = r.stopsLeft === 0 || r.metres < 120;
   big = off ? "Get off" : r.stopsLeft != null ? countOf(r.stopsLeft, "stop") : `${r.min} min`;
   text = off ? `at ${shortStop(l.toName)}` : `Get off at ${shortStop(l.toName)}`;
   small = off ? "" : `${r.stopsLeft != null ? r.min + " min · " : ""}there about ${clockIn(r.min)} · from ${r.how}`;
   live = r.how === "bus GPS";
   if (l.mode === "BUS" && r.stopsLeft === 1) small = "Press the STOP bell now, so the bus stops at yours";
   const ns = navCard && [...navCard.querySelectorAll(".trip-line")].find(p => p.textContent.startsWith("Next stop"));
   if (ns && !off) next = ns.textContent.replace(/\.$/, "");
   urgent = off;
   if (r.stopsLeft === 2) alertOnce(`two-${k}`, "Two stops to go", `Get off at ${shortStop(l.toName)}`);
   if (r.stopsLeft === 1) alertOnce(`one-${k}`, "Get off at the next stop", l.mode === "BUS" ? `Press the STOP bell now for ${shortStop(l.toName)}` : shortStop(l.toName));
   if (off) alertOnce(`off-${k}`, "Get off now", shortStop(l.toName));
   trip.mini = off ? `Get off at ${shortStop(l.toName)}` : `${big} to ${shortStop(l.toName)}`;
  }
 }
 if (live) ico.classList.add("is-live");
 ico.innerHTML = `<svg viewBox="0 0 24 24" aria-hidden="true">${svg}</svg>`; // constant markup only
 txt.append(el("strong", null, big), el("span", null, text));
 if (small) txt.append(el("small", null, small));
 box.dataset.kind = !l ? "done" : isNav(l) ? "walk" : "ride";
 box.replaceChildren(ico, txt);
 then.hidden = !next;
 then.textContent = next;
 then.classList.toggle("is-urgent", urgent);
}
/** The bottom card: when you arrive and how much is left, worked out from where you are now. */
function navEtaDraw() {
 const mid = $("nav-eta-main");
 if (!mid || !trip) return;
 const [strong, span] = mid.children;
 if (trip.step >= trip.option.legs.length) { strong.textContent = "Arrived"; span.textContent = trip.target.name; mid.setAttribute("aria-label", "Arrived. Show details"); return; }
 if (typeof L === "undefined") return;
 const p = navPlan();
 strong.textContent = clockIn(p.min);
 span.textContent = `arrival · ${p.min} min · ${fmtDist(p.metres)}`;
 mid.setAttribute("aria-label", `Arrive about ${clockIn(p.min)}: ${p.min} min and ${fmtDist(p.metres)} to go. Show details`);
}

function nowCard(kicker, big, bigLabel, lines, primary, extra) {
 const c = el("div", "trip-card");
 c.append(el("p", "trip-kicker", kicker));
 const b = el("p", "trip-big");
 b.append(el("strong", null, big));
 if (bigLabel) b.append(el("span", null, bigLabel));
 c.append(b);
 lines.filter(Boolean).forEach(x => c.append(typeof x === "string" ? el("p", "trip-line", x) : x));
 if (extra) c.append(extra);
 if (primary) { const btn = el("button", "button trip-next", primary); btn.type = "button"; btn.addEventListener("click", tripNext); c.append(btn); }
 return c;
}
const kickerOf = () => `Step ${trip.step + 1} of ${trip.option.legs.length}`;
const shortStop = name => String(name || "the stop").replace(/\s*\(.*\)$/, "");

async function tripWalkCard(l, next, last) {
 const w = walkLeftNow(l), mins = w.min;
 const lines = [`${fmtDist(w.metres)} on foot from where you are`];
 let big = `${mins} min`, label = last ? `walk to ${trip.target.name}` : `walk to ${shortStop(l.toName)}`;
 if (next && next.mode === "BUS") {
  const data = await stepLive(next);
  const all = data && data.arrivals ? data.arrivals : [];
  const can = all.find(a => a.minutes >= mins);
  if (tripBusLayer) drawBusMarkers(tripBusLayer, data && data.buses ? data.buses : [], can && can.live ? can.vehicleId : null); // your bus, coming
  if (can) {
   const slack = can.minutes - mins;
   const missed = all[0] && all[0] !== can ? ` The ${all[0].minutes <= 0 ? "bus due now" : `${clockIn(all[0].minutes)} bus`} is too soon on foot.` : "";
   lines.unshift(el("p", "trip-advice" + (slack <= 2 ? " is-urgent" : ""), slack <= 2 ? `Leave now to catch ${next.line}.` : `Leave within ${slack} min to catch ${next.line}.`));
   lines.push(`${next.line} reaches ${shortStop(next.fromName)} at ${clockIn(can.minutes)} (in ${can.minutes} min, ${lateWords(can)}).${missed}`);
   trip.mini = slack <= 2 ? `Leave now · ${next.line} at ${clockIn(can.minutes)}` : `${next.line} at ${clockIn(can.minutes)}`;
   if (slack <= 2) alertOnce(`leave-${trip.step}`, "Time to go", `Walk to ${shortStop(l.toName)} now for ${next.line}`);
  } else trip.mini = `Walk to ${shortStop(l.toName)}`;
 } else if (next && next.mode === "RAIL") {
  lines.push(next.everyMin ? `${next.line} trains come every ${next.everyMin} min, no need to rush.` : `${next.line} from ${shortStop(next.fromName)}.`);
  trip.mini = `Walk to ${shortStop(l.toName)}`;
 } else trip.mini = last ? `Walk to ${trip.target.name}` : `Walk to ${shortStop(l.toName)}`;
 return nowCard(kickerOf(), big, label, lines, last ? "I've arrived" : `I'm at ${shortStop(l.toName)}`);
}

/** Driving, riding a motorbike or cycling: how far and how long, with "I've arrived" for when GPS is off. */
function tripNavCard(l) {
 const w = walkLeftNow(l), verb = navVerb(l).toLowerCase();
 const lines = [`${fmtDist(w.metres)} to go, there about ${clockIn(w.min)}.`];
 if (l.mode === "DRIVE" && l.vehicle !== "moto") lines.push(el("p", "trip-note", "Times include the usual traffic. Park nearby and walk the last bit if you need to."));
 if (l.mode === "CYCLE") lines.push(el("p", "trip-note", "Estimate at 15 km/h without stops. Watch for busy roads."));
 if (l.vehicle === "moto") lines.push(el("p", "trip-note", "A motorbike uses the same roads as a car."));
 trip.mini = `${w.min} min to ${trip.target.name}`;
 return nowCard(kickerOf(), `${w.min} min`, `${verb} to ${trip.target.name}`, lines, "I've arrived");
}

/** A carpool before it leaves: when and where to meet the group. */
function tripMeetCard(l) {
 const m = l.meetAt ? minsUntil(l.meetAt) : null;
 const lines = [l.meetAt ? `Your carpool${l.area ? " to " + l.area : ""} leaves at ${clockIn(Math.max(0, m))}. Meet the group at ${l.meetPlace}.`
  : `Meet the group at ${l.meetPlace}.`];
 lines.push(el("p", "trip-note", "Running late? Tell them in the ride chat (Rides › Your trips)."));
 trip.mini = m == null ? `Meet at ${l.meetPlace}` : m <= 0 ? `Meet at ${l.meetPlace} now` : `Meet at ${l.meetPlace} in ${m} min`;
 return nowCard(kickerOf(), m == null ? l.meetPlace : m <= 0 ? "Now" : `${m} min`, m == null ? "to meet" : `to meet at ${l.meetPlace}`, lines, "I'm in the car");
}

/** In the carpool: how long and how far to the place, from your GPS on the car's route. */
function tripCarCard(l) {
 const r = rideLeftNow(l);
 trip.mini = `${r.min} min to ${trip.target.name}`;
 return nowCard(kickerOf(), `${r.min} min`, `to ${trip.target.name}`, [`${fmtDist(r.metres)} to go, there about ${clockIn(r.min)} (from ${r.how}).`], "I've arrived");
}

/** "First time?" steps for the ride you're waiting for (see rideHowTo in travel.js). */
function howList(l) {
 const d = el("details", "way-it-how"), ol = el("ol", "trip-how");
 d.append(el("summary", null, l.mode === "RAIL" ? "First time on this train?" : "First time on a bus?"));
 rideHowTo(l, trip.step, trip.option.legs, trip.option.fares).forEach(t => ol.append(el("li", null, t)));
 d.append(ol);
 return d;
}
async function tripBoardCard(l) {
 if (l.mode === "RAIL") {
  trip.mini = `Take ${l.line}`;
  const tw = timetableWait(l, 0); // the planned time only while it is still ahead
  return nowCard(kickerOf(), tw.exact ? l.departs : l.everyMin ? `every ${l.everyMin} min` : l.line, tw.exact ? `${l.line} leaves` : `${l.line} trains`,
   [`Towards ${l.towards || "?"} from ${shortStop(l.fromName)}.`, `Ride ${l.stops} stop${l.stops === 1 ? "" : "s"} (about ${l.rideMin} min) and get off at ${shortStop(l.toName)}.`,
    el("p", "trip-note", "Train times are the timetable: Rapid KL has no live train data."), howList(l)], "I'm on the train");
 }
 const data = await stepLive(l);
 const all = data && data.arrivals ? data.arrivals : [];
 const a = all[0];
 const lines = [`${l.line} towards ${(a && a.towards) || l.towards || "?"} at ${shortStop(l.fromName)}.`];
 let big = l.everyMin ? `every ${l.everyMin} min` : "—", label = "timetable";
 if (a) {
  big = a.minutes <= 0 ? "Due" : `${a.minutes} min`;
  label = a.live ? lateWords(a) : "timetable time";
  if (all.length > 1) lines.push(`Comes at ${clockIn(Math.max(0, a.minutes))}. After that: ${all.slice(1, 3).map(x => x.minutes <= 0 ? "another due now" : clockIn(x.minutes)).join(", ")}.`);
  else lines.push(`Comes at ${clockIn(Math.max(0, a.minutes))}.`);
  if (a.live && a.stopsAway != null) lines.push(`It's ${a.stopsAway} stop${a.stopsAway === 1 ? "" : "s"} away.`);
  if (a.minutes <= 3) alertOnce(`near-${trip.step}-${a.vehicleId || a.at}`, `${l.line} is almost here`, `About ${Math.max(0, a.minutes)} min to ${shortStop(l.fromName)}`);
  trip.mini = a.minutes <= 0 ? `${l.line} due now` : `${l.line} at ${clockIn(a.minutes)} (in ${a.minutes} min)`;
 } else {
  lines.push(data ? "No bus on this line in the next 3 hours. Check Plan for another way." : "Offline or no live data: timetable only.");
  trip.mini = `Wait for ${l.line}`;
 }
 if (data) problemsOf(data).forEach(p => lines.push(el("p", "trip-warn", p)));
 if (tripBusLayer) drawBusMarkers(tripBusLayer, data && data.buses ? data.buses : [], a && a.live ? a.vehicleId : null);
 lines.push(howList(l));
 const card = nowCard(kickerOf(), big, label, lines, "I'm on the bus");
 if (a && a.live) card.querySelector(".trip-big").prepend(liveDot());
 return card;
}

async function tripRideCard(l) {
 const keys = legKeys(l);
 if (l.mode === "BUS") await stepLive(l); // its stops, to count the ones left
 let r = rideLeftNow(l);
 let big = r.stopsLeft != null ? countOf(r.stopsLeft, "stop") : `${r.min} min`, label = `to ${shortStop(l.toName)}`, lines = [], live = false;
 if (trip.vehicleId && keys) {
  let r = null;
  try { r = await api(`/bus/vehicles/${encodeURIComponent(trip.vehicleId)}`, { auth: false }); } catch { r = null; }
  const stops = r && r.stops ? r.stops : [];
  const at = stops.findIndex(s => s.key === keys.to), next = stops.findIndex(s => s.state === "NEXT");
  if (at >= 0 && next >= 0) {
   live = true;
   const left = at - next + 1;
   navVeh = { step: trip.step, at: Date.now(), stopsLeft: Math.max(0, left), min: stops[at].minutes };
   big = left <= 0 ? "Get off" : `${left} stop${left === 1 ? "" : "s"}`;
   label = left <= 0 ? `at ${shortStop(l.toName)}` : `to ${shortStop(l.toName)}`;
   if (stops[at].minutes != null) lines.push(`About ${clockIn(stops[at].minutes)} at ${shortStop(l.toName)} (${lateWords({ live: true, delayMin: r.bus.delayMin })}).`);
   if (left > 0 && stops[next]) lines.push(`Next stop: ${shortStop(stops[next].name)}.`);
   if (tripBusLayer && r.bus) {
    drawBusMarkers(tripBusLayer, [r.bus], r.bus.vehicleId);
    if (!(meFollow && meSeen)) tripMapObj.panTo([r.bus.lat, r.bus.lon], { animate: true }); // no phone location: follow the bus instead
   }
  } else lines.push(el("p", "trip-note", "Lost your bus's GPS, so this uses the timetable."));
 }
 if (!live) {
  r = rideLeftNow(l);
  lines.push(`About ${r.min} min to ${shortStop(l.toName)} (from ${r.how}). ${countOf(l.stops, "stop")} on this ride.`);
  if (r.how === "timetable") lines.push(el("p", "trip-note", "Turn on location and this follows you, stop by stop."));
 }
 const extra = l.mode === "BUS" ? crowdAsk(l) : null;
 return nowCard(kickerOf(), big, label, lines, l.mode === "RAIL" ? "I got off the train" : "I got off", extra);
}

/** "How full is it?": one tap tells other students (needs sign-in; only the line and bus are stored). */
function crowdAsk(l) {
 const keys = legKeys(l);
 if (!keys || !currentUser()) return null;
 const box = el("div", "trip-crowd");
 box.append(el("span", "trip-crowd-q", "How full is it?"));
 const row = el("div", "trip-crowd-row");
 Object.keys(CROWD_WORDS).forEach(level => {
  const b = el("button", "chip", CROWD_WORDS[level]); b.type = "button";
  b.addEventListener("click", async () => {
   row.querySelectorAll("button").forEach(x => x.disabled = true);
   try {
    await api("/bus/reports", { method: "POST", body: { type: "CROWD", routeKey: keys.route, vehicleId: trip && trip.vehicleId || "", value: level } });
    box.replaceChildren(el("span", "trip-crowd-q", "Thanks, other students will see it."));
   } catch (err) { toast(err.message); row.querySelectorAll("button").forEach(x => x.disabled = false); }
  });
  row.append(b);
 });
 box.append(row);
 return box;
}

function tripDoneCard() {
 trip.mini = "You've arrived";
 const c = el("div", "trip-card is-done");
 c.append(el("p", "trip-kicker", "Arrived"), el("p", "trip-big", null));
 c.querySelector(".trip-big").append(el("strong", null, "You're here"), el("span", null, trip.target.name));
 c.append(el("p", "trip-line", `Took ${Math.max(1, Math.round((Date.now() - trip.startedAt) / 60000))} min. Enjoy your meal.`));
 const row = el("div", "trip-done-row");
 if (!trip.saved && trip.option.legs.some(x => x.mode === "BUS" || x.mode === "RAIL")) { // saved trips keep bus and train routes
  const save = el("button", "button outline", "Save this trip"); save.type = "button";
  save.addEventListener("click", async () => { if (await saveRoute(trip.option, trip.req, trip.target, save)) { trip.saved = true; tripSave(); } });
  row.append(save);
 }
 const done = el("button", "button", "Finish"); done.type = "button";
 done.addEventListener("click", tripEnd);
 row.append(done);
 c.append(row);
 tripWatchStop();
 return c;
}

/** The whole trip as a rail: done steps ticked, the current one bold, the rest after. */
function tripStepList() {
 const ol = $("trip-steps");
 ol.hidden = trip.option.legs.length < 2 || isTransitTrip(); // a bus & train trip has its overview instead
 ol.replaceChildren();
 trip.option.legs.forEach((l, i) => {
  const li = el("li", "trip-step" + (i < trip.step ? " is-done" : i === trip.step ? " is-now" : ""));
  if (l.color) li.style.setProperty("--ln", l.color);
  li.dataset.kind = l.mode === "WALK" ? "walk" : "ride";
  const where = i === trip.option.legs.length - 1 ? trip.target.name : shortStop(l.toName);
  const what = l.mode === "WALK" ? `Walk ${l.walkMeters} m to ${where}`
   : l.mode === "CAR" ? `Carpool: meet at ${l.meetPlace}${l.meetAt ? " " + clockIn(Math.max(0, minsUntil(l.meetAt))) : ""}, ride ${fmtDist(l.walkMeters)} to ${where}`
   : isNav(l) ? `${navVerb(l)} ${fmtDist(l.walkMeters)} to ${where} (${l.line})`
   : `${l.mode === "RAIL" ? l.line : "Bus " + l.line} · ${l.stops} stop${l.stops === 1 ? "" : "s"} to ${shortStop(l.toName)}`;
  li.append(el("span", "trip-step-text", what));
  if (i === trip.step) li.setAttribute("aria-current", "step");
  ol.append(li);
 });
 const src = $("trip-src");
 src.textContent = navigator.onLine === false ? "Offline: timetable times only. Live times come back with a connection."
  : "Bus positions: Rapid KL GPS (data.gov.my). Trains: timetable. Your location stays on this phone; only if you leave the walking route is your area (about 100 m) sent once for a new route.";
}

// ---------- you on the map (Waze-style): an arrow that points where you're heading, and the map follows you ----------
// Location is asked for when you start the trip (your tap). It is matched to the route on this device; see
// navMaybeReroute for the one case (off the route) where your rough area is sent.
// The arrow turns with you: the phone's compass while you stand or turn, else your GPS direction of travel.
let meCompass = null, meShown = 0, compassOn = false;
/** Turns the arrow to a heading, the short way round (359° → 1° turns 2°, not 358°). */
function meTurn(deg) {
 let d = ((deg - meShown) % 360 + 540) % 360 - 180;
 if (Math.abs(d) < 2) return; // ignore compass jitter
 meShown += d;
 const a = meMarker && meMarker.getElement() && meMarker.getElement().querySelector(".me-arrow");
 if (a) a.style.transform = `rotate(${Math.round(meShown)}deg)`;
 if (driveOn) driveViewSync(); // the map turns the same way, so the arrow stays pointing up
}
function onCompass(e) {
 let h = null;
 if (typeof e.webkitCompassHeading === "number" && !isNaN(e.webkitCompassHeading)) h = e.webkitCompassHeading; // iPhone
 else if (e.absolute && typeof e.alpha === "number") h = 360 - e.alpha; // Android: alpha counts the other way
 if (h == null || driveOn) return; // driving: the phone sits in a holder at any angle; the GPS direction of travel leads
 const screenTurn = (screen.orientation && screen.orientation.angle) || Number(window.orientation) || 0; // phone held sideways
 meCompass = (h + screenTurn + 360) % 360;
 meTurn(meCompass);
}
/** Starts the compass. iPhones ask first, and only from a tap: starting or opening the trip is that tap. */
function compassStart() {
 if (compassOn || typeof DeviceOrientationEvent === "undefined") return;
 const go = () => {
  compassOn = true;
  window.addEventListener("ondeviceorientationabsolute" in window ? "deviceorientationabsolute" : "deviceorientation", onCompass, true);
 };
 if (typeof DeviceOrientationEvent.requestPermission === "function") DeviceOrientationEvent.requestPermission().then(r => { if (r === "granted") go(); }).catch(() => { /* no tap: the GPS direction is used */ });
 else go();
}
function compassStop() {
 window.removeEventListener("deviceorientationabsolute", onCompass, true);
 window.removeEventListener("deviceorientation", onCompass, true);
 compassOn = false; meCompass = null;
}
let meMarker = null, meHalo = null, meLast = null, meFix = null, meAcc = Infinity, meHeading = 0, meFollow = true, meSeen = false;
function bearingDeg(a, b) {
 const r = Math.PI / 180, y = Math.sin((b.lng - a.lng) * r) * Math.cos(b.lat * r);
 const x = Math.cos(a.lat * r) * Math.sin(b.lat * r) - Math.sin(a.lat * r) * Math.cos(b.lat * r) * Math.cos((b.lng - a.lng) * r);
 return (Math.atan2(y, x) / r + 360) % 360;
}
function meIcon(deg) {
 return L.divIcon({ className: "me-marker", iconSize: [40, 40], iconAnchor: [20, 20],
  html: `<span class="me-arrow" style="transform:rotate(${Math.round(deg)}deg)"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 2.5 19.5 20 12 16.2 4.5 20Z"/></svg></span>` });
}
function tripShowMe(pos) {
 if (!tripMapObj || !trip) return;
 const p = L.latLng(pos.coords.latitude, pos.coords.longitude);
 meFix = p;
 const h = pos.coords.heading;
 if (h != null && !isNaN(h) && (pos.coords.speed || 0) > 0.5) meHeading = h;
 else if (meLast && meLast.distanceTo(p) >= 8) meHeading = bearingDeg(meLast, p);
 if (!meLast || meLast.distanceTo(p) >= 8) meLast = p;
 if (!meMarker) {
  meHalo = L.circle(p, { radius: Math.min(pos.coords.accuracy, 300), color: ROUTE_BLUE, weight: 1, fillColor: ROUTE_BLUE, fillOpacity: .12, interactive: false }).addTo(tripMapObj);
  meMarker = L.marker(p, { icon: meIcon(meShown), keyboard: false, zIndexOffset: 1000, interactive: false }).addTo(tripMapObj);
 } else {
  meHalo.setLatLng(p).setRadius(Math.min(pos.coords.accuracy, 300));
  if (meCompass == null || driveOn) meTurn(meHeading); // no compass (or driving): point where you're going
  glide(meMarker, p);
 }
 const first = !meSeen;
 meSeen = true;
 if (first) tripRecenter(meFollow);
 else if (meFollow) navFollow(p);
 meAcc = pos.coords.accuracy;
 if (first) tripUpdate(); // with your location the trip moves on by itself: the manual button steps aside
 navGuideDraw();
 navTopDraw(); // the distance to your next turn and what's left change as you move
 navDirsDraw();
 tripOverviewDraw();
 navEtaDraw();
 navMaybeReroute(p, pos.coords.accuracy);
 navSpeedDraw(pos.coords.speed);
 navAutoStep(p, pos.coords.accuracy, pos.coords.speed);
}
/**
 * Moves the trip on from your GPS, so you never have to tap: at the stop you start waiting; once you've moved
 * 150 m along the bus or train's route you're on it; near your stop it tells you to get off and the walk starts.
 */
function navAutoStep(p, acc, speed) {
 const l = trip && trip.option.legs[trip.step];
 if (!l || acc > 300 || typeof L === "undefined") return; // too rough to tell where you are
 const slack = Math.min(150, Math.max(0, acc - 30)); // a rough fix gets a wider circle
 // catching up: you're already further along (the app was closed, or a step was missed): jump to where you are
 const legs = trip.option.legs;
 for (let j = legs.length - 1; j > trip.step; j--) {
  const x = legs[j];
  if (p.distanceTo([x.toLat, x.toLon]) < 50 + slack) { navJump(j + 1); return; }                      // past that step's end
  if (hasPhases(x) && p.distanceTo([x.fromLat, x.fromLon]) < 40 + slack) { navJump(j); return; }     // waiting at its stop
 }
 const toStop = p.distanceTo([l.toLat, l.toLon]);
 if (isNav(l)) {
  if (toStop < (l.mode === "DRIVE" ? 80 : l.mode === "CYCLE" ? 50 : 40) + slack) {
   if (trip.step === trip.option.legs.length - 1) navSay(`arrived-${trip.step}`, `You have arrived at ${trip.target.name}.`, l);
   tripNext();
  }
  return;
 }
 if (l.mode === "CAR") { // a passenger: on the way once you've moved 300 m along the route; there within 100 m
  const pts = asLL(legPoints(l)), len = pathLen(pts, 0, pts.length - 1), n = nearOnLine(pts, p);
  if (trip.phase === "go" && n.d < 150 && len - aheadTo(pts, n, pts.length - 1) > 300) { alertOnce(`car-${trip.step}`, "You're on your way", `To ${trip.target.name}`); tripNext(); }
  else if (trip.phase === "ride" && toStop < 100 + slack) tripNext();
  return;
 }
 if (trip.phase === "go") {
  const pts = asLL(legPoints(l)), len = pathLen(pts, 0, pts.length - 1), n = nearOnLine(pts, p);
  const walking = speed != null && speed >= 0 && speed < 2; // under 7 km/h: on foot beside the route, not on board yet
  if (!walking && n.d < 60 + slack && len - aheadTo(pts, n, pts.length - 1) > 150 + slack) { alertOnce(`on-${trip.step}`, `You're on ${l.line}`, `Get off at ${shortStop(l.toName)}`); tripNext(); }
  return;
 }
 if (toStop < 60 + slack) { alertOnce(`off-${trip.step}`, "Get off now", shortStop(l.toName)); tripNext(); }
}
/** Moves the trip straight to step k (waiting there, or done when k is past the last step). */
function navJump(k) {
 if (!trip) return;
 trip.step = Math.min(k, trip.option.legs.length);
 trip.phase = "go"; trip.boardAt = 0; trip.vehicleId = null; navVeh = null;
 tripSave();
 const l = trip.option.legs[trip.step];
 toast(l ? `You're at ${shortStop(l.fromName) || "your next stop"}: the trip moved on.` : `You've arrived at ${trip.target.name}.`);
 tripUpdate();
}
function tripRecenter(on) {
 meFollow = on;
 const b = $("trip-recenter");
 if (b) { b.classList.toggle("is-on", on && meSeen); b.setAttribute("aria-pressed", String(on && meSeen)); }
 driveViewSync(); // off: back to the flat map before showing the whole trip
 if (!on || !tripMapObj || !trip) return;
 if (meMarker) navFollow(meMarker.getLatLng());
 else tripFocus(trip.option.legs[trip.step]); // no location yet: show the step you're on
}
function tripWatchStart() {
 tripWatchStop();
 compassStart();
 if (!navigator.geolocation || !tripLocationOn()) return; // "Use my location during trips" switched off in Settings
 tripWatchAt = Date.now();
 // what the browser already knows: allowed (just wait for the first reading), needs asking, or blocked
 if (navigator.permissions && navigator.permissions.query) navigator.permissions.query({ name: "geolocation" }).then(st => {
  tripLocPerm = st.state; tripLocBlocked = st.state === "denied";
  st.onchange = () => { tripLocPerm = st.state; tripLocBlocked = st.state === "denied"; if (trip) tripUpdate(); };
  if (trip && !meSeen) tripUpdate();
 }).catch(() => {});
 tripWatch = navigator.geolocation.watchPosition(tripShowMe, err => {
  if (err.code === 1) {
   tripLocBlocked = true;
   const src = $("trip-src"); if (src) src.textContent = "Location is blocked, so tap each step when you reach it. Bus positions: Rapid KL GPS (data.gov.my).";
   tripUpdate();
  }
 }, { enableHighAccuracy: true, maximumAge: 5000, timeout: 30000 });
}
function tripWatchStop() { if (tripWatch != null && navigator.geolocation) navigator.geolocation.clearWatch(tripWatch); tripWatch = null; compassStop(); }

function tripIcon(kind) {
 const s = document.createElementNS("http://www.w3.org/2000/svg", "svg");
 s.setAttribute("viewBox", "0 0 24 24"); s.setAttribute("aria-hidden", "true"); s.classList.add("trip-ico");
 s.innerHTML = kind === "save" ? '<path d="M6.5 4.5h11a1 1 0 0 1 1 1V20l-6.5-4-6.5 4V5.5a1 1 0 0 1 1-1Z"/>'
  : '<path d="M5 12h12M13 6l6 6-6 6"/>'; // constant markup only
 return s;
}

// A trip started earlier (reload, or the app reopened offline) comes back as the small bar.
document.addEventListener("DOMContentLoaded", () => {
 try { trip = JSON.parse(localStorage.getItem(TRIP_KEY) || "null"); } catch { trip = null; }
 if (trip && (!trip.option || Date.now() - trip.startedAt > 6 * 3600000)) { trip = null; tripSave(); } // a trip older than 6 hours is over
 if (trip) { tripMini().hidden = false; tripMiniText(); }
});
// opening the Assistant while a trip is open makes the trip small (the bar), so the two never overlap
new MutationObserver(() => {
 if (document.body.classList.contains("assistant-open") && document.body.classList.contains("trip-open")) tripMinimise();
}).observe(document.body, { attributes: true, attributeFilter: ["class"] });
document.addEventListener("visibilitychange", () => { if (!document.hidden && trip && $("trip-sheet") && !$("trip-sheet").hidden) tripUpdate(); });
window.addEventListener("online", () => { if (trip && $("trip-sheet") && !$("trip-sheet").hidden) tripUpdate(); });

// Offline app shell: the service worker serves the last copy of the page when there is no connection.
if ("serviceWorker" in navigator && /^https?:$/.test(location.protocol)) {
 window.addEventListener("load", () => navigator.serviceWorker.register("sw.js").catch(() => { /* offline mode is optional */ }));
}
