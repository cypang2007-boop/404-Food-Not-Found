// travel.js — the Plan result: map + four ways there (Carpool · Public transport · Drive · Bike), Moovit-style.
// From the server (TravelPlanner): train frequencies from the Rapid KL timetable, drive times with TomTom traffic
// when a key is set, otherwise estimates. Live bus times and the live trip come from trip-live.js; other apps are offered in
// the student's order: UM bus (UM Touch) > Moovit > Lugo > Google Maps; Waze > Google Maps;
// rides here > SAPU / Drive2U > Grab alone. No location is read or stored here.
"use strict";

// ---------- providers (store IDs and link formats checked 4 Dec 2026) ----------
const TRAVEL_APPS = {
 umtouch: { name: "UM Touch", ios: "https://apps.apple.com/my/app/um-touch/id1386498918", android: "https://play.google.com/store/apps/details?id=my.edu.um.app" },
 moovit: { name: "Moovit", ios: "https://apps.apple.com/app/moovit-public-transit/id498477945", android: "https://play.google.com/store/apps/details?id=com.tranzmate" },
 lugo: { name: "Lugo", ios: "https://apps.apple.com/app/id1148798974", android: "https://play.google.com/store/apps/details?id=com.manja.hugoapp" },
 grab: { name: "Grab", scheme: "grab://open", ios: "https://apps.apple.com/my/app/grab-taxi-food-delivery/id647268330", android: "https://play.google.com/store/apps/details?id=com.grabtaxi.passenger" }
};
const SAPU_URL = "https://www.sapu-my.com/";
const DRIVE2U_URL = "https://t.me/+4X6RAYGA560zNDc1";
const MOOVIT_KL_METRO = "1082"; // Moovit's Kuala Lumpur metro (moovitapp.com/index/en/public_transit-lines-Kuala_Lumpur-1082)

const phoneOS = () => /iPhone|iPad|iPod/i.test(navigator.userAgent) ? "ios" : /Android/i.test(navigator.userAgent) ? "android" : null;
const coord = n => Number(n).toFixed(6);

/** Where the links point: the restaurant when known, else the area by name. */
/** The plan starts at UM: links use it, so a laptop's guessed location (e.g. Johor) never becomes the start. */
function travelOrigin(travel) {
 const f = travel && travel.from;
 return f ? { name: "Universiti Malaya", lat: f.lat, lon: f.lon } : null;
}

function travelTarget(travel, req) {
 const to = travel && travel.to;
 const name = req.restaurantName || (to && to.name) || req.destinationArea;
 return to ? { name, lat: to.lat, lon: to.lon, hasPoint: true } : { name: `${name}, ${req.destinationArea}`, hasPoint: false };
}

const travelLinks = {
 moovitApp(t, iso, o) {
  const q = new URLSearchParams({ dest_name: t.name, auto_run: "false", partner_id: "food404" });
  if (t.hasPoint) { q.set("dest_lat", coord(t.lat)); q.set("dest_lon", coord(t.lon)); }
  if (o) { q.set("orig_lat", coord(o.lat)); q.set("orig_lon", coord(o.lon)); q.set("orig_name", o.name); }
  if (iso) q.set("date", `${iso}:00+08:00`);
  return "moovit://directions?" + q.toString();
 },
 moovitWeb(t) {
  const q = new URLSearchParams({ to: t.name, metroId: MOOVIT_KL_METRO, lang: "en" });
  if (t.hasPoint) q.set("tll", `${coord(t.lat)}_${coord(t.lon)}`);
  return "https://moovit.com/?" + q.toString();
 },
 googleMaps(t, mode, o) {
  const dest = t.hasPoint ? `${coord(t.lat)},${coord(t.lon)}` : t.name;
  const from = o ? `&origin=${encodeURIComponent(`${coord(o.lat)},${coord(o.lon)}`)}` : "";
  return `https://www.google.com/maps/dir/?api=1${from}&destination=${encodeURIComponent(dest)}&travelmode=${mode}`;
 },
 waze(t) {
  return t.hasPoint ? `https://waze.com/ul?ll=${coord(t.lat)},${coord(t.lon)}&navigate=yes`
   : `https://waze.com/ul?q=${encodeURIComponent(t.name)}&navigate=yes`;
 }
};

/** Opens an app by its scheme on a phone; if the page is still showing after a moment, the app isn't there. */
function openAppOr(scheme, fallbackUrl) {
 let left = false;
 const gone = () => { left = true; };
 document.addEventListener("visibilitychange", gone, { once: true });
 window.addEventListener("pagehide", gone, { once: true });
 window.location.href = scheme;
 setTimeout(() => { if (!left && document.visibilityState === "visible") window.open(fallbackUrl, "_blank", "noopener"); }, 1400);
}

function extLink(label, href, className, aria) {
 const a = el("a", className || "way-link", label);
 a.href = href; a.target = "_blank"; a.rel = "noopener noreferrer";
 if (aria) a.setAttribute("aria-label", aria);
 return a;
}

/** A store app (no public link format): this phone's store, or both stores on a computer. */
function storeLinks(app, purpose) {
 const os = phoneOS();
 const wrap = el("span", "way-store");
 wrap.append(el("strong", null, app.name), el("span", "muted", purpose));
 const links = el("span", "way-store-links");
 if (os !== "android") links.append(extLink("App Store", app.ios, "way-chip", `${app.name} on the App Store`));
 if (os !== "ios") links.append(extLink("Google Play", app.android, "way-chip", `${app.name} on Google Play`));
 wrap.append(links);
 return wrap;
}

// ---------- the map (Leaflet + OpenStreetMap tiles: free, credit shown; dark mode tints them with CSS) ----------
let tripMap = null;
const isDark = () => document.documentElement.dataset.theme === "dark";
const TILE_URL = "https://tile.openstreetmap.org/{z}/{x}/{y}.png";

function pin(kind, text) {
 return L.divIcon({ className: "way-pin-wrap", html: `<span class="way-pin way-pin-${kind}"><b>${text}</b></span>`, iconSize: [34, 34], iconAnchor: [17, 34] });
}

const ROUTE_BLUE = "#1A73E8", ROUTE_GREY = "#9AA0A6", BUS_GREEN = "#256A3E", BIKE_TEAL = "#00838F";
let routeLayer = null, mapTravel = null, mapReq = null;

function drawTripMap(box, travel) {
 if (tripMap) { tripMap.remove(); tripMap = null; routeLayer = null; }
 mapTravel = travel;
 if (typeof L === "undefined" || !travel || !travel.from || !travel.to) { box.hidden = true; return; }
 box.hidden = false;
 const from = [travel.from.lat, travel.from.lon], to = [travel.to.lat, travel.to.lon];
 tripMap = L.map(box, { zoomControl: false, attributionControl: true, scrollWheelZoom: false, tap: false });
 const roadData = travel.drive && travel.drive.roadData;
 L.tileLayer(TILE_URL, {
  maxZoom: 19,
  attribution: '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors'
   + (roadData ? ' · Routes <a href="https://routing.openstreetmap.de/">FOSSGIS/OSRM</a>' : "")
   + (travel.drive && travel.drive.traffic ? ' · Traffic <a href="https://www.tomtom.com/">TomTom</a>' : "")
 }).addTo(tripMap);
 if (travel.dropoff) {
  L.circle([travel.dropoff.lat, travel.dropoff.lon], { radius: 300, color: "#A8834F", weight: 1.5, fillColor: "#A8834F", fillOpacity: .12, dashArray: "4 4" })
   .bindTooltip("Shared drop-off: places within about a 300 m walk", { sticky: true }).addTo(tripMap);
 }
 L.marker(from, { icon: pin("from", "UM"), keyboard: false, zIndexOffset: 500 }).bindTooltip(tipText(travel.from.name), { direction: "top", offset: [0, -30] }).addTo(tripMap);
 L.marker(to, { icon: pin("to", "🍽"), keyboard: false, zIndexOffset: 500 }).bindTooltip(tipText(travel.to.name), { direction: "top", offset: [0, -30] }).addTo(tripMap);
 setTimeout(() => tripMap && tripMap.invalidateSize(), 60); // the panel may have just been laid out
 // whenever the box changes size (full screen, the side panel opening or closing) the map re-measures,
 // otherwise only the old area gets sharp tiles and the rest stays stretched
 if (typeof ResizeObserver === "function" && !box._sizeWatch) {
  box._sizeWatch = new ResizeObserver(() => { if (tripMap && tripMap.getContainer() === box) tripMap.invalidateSize(); });
  box._sizeWatch.observe(box);
 }
}

/** Tooltip content as text, never HTML: names come from OSM, GTFS and the routing server. */
function tipText(text) {
 const span = document.createElement("span");
 span.textContent = String(text == null ? "" : text);
 return span;
}

const latlngs = (lats, lons) => lats.map((la, i) => [la, lons[i]]);
/** A route line with a white casing underneath, like a navigation app. */
function routeLine(group, pts, color, opts) {
 opts = opts || {};
 const w = opts.weight || 6;
 if (!opts.dashed) L.polyline(pts, { color: "#fff", weight: w + 4, opacity: opts.faded ? .6 : .95, lineJoin: "round", interactive: false }).addTo(group);
 const line = L.polyline(pts, { color, weight: w, opacity: opts.faded ? .75 : 1, lineJoin: "round", lineCap: "round",
  dashArray: opts.dashed ? "1 10" : null, interactive: !!opts.onClick });
 if (opts.onClick) line.on("click", opts.onClick);
 if (opts.tip) line.bindTooltip(tipText(opts.tip), { sticky: true });
 return line.addTo(group);
}

/** The chosen bus/train option (index), or null when there are none. */
function optionOf(travel, i) {
 const opts = travel && travel.routes && travel.routes.options;
 return opts && opts.length ? opts[Math.min(i || 0, opts.length - 1)] : null;
}
let lastBounds = null;

/** Draws the route for one tab: drive (selected route blue, others grey), transit (bus · track · walk), carpool (car). */
function showRoute(mode, selected) {
 if (!tripMap || !mapTravel) return;
 const travel = mapTravel;
 if (routeLayer) routeLayer.remove();
 routeLayer = L.layerGroup().addTo(tripMap);
 const from = [travel.from.lat, travel.from.lon], to = [travel.to.lat, travel.to.lon];
 const bounds = L.latLngBounds([from, to]);
 const routes = travel.drive && travel.drive.routes ? travel.drive.routes : [];
 const t = travel.transit;
 if (mode === "bike" && travel.cycle && travel.cycle.lats) {
  const pts = latlngs(travel.cycle.lats, travel.cycle.lons);
  routeLine(routeLayer, pts, BIKE_TEAL, { weight: 6, tip: `Cycling · ${travel.cycle.km} km` });
  pts.forEach(p => bounds.extend(p));
 } else if (mode === "bike" && routes.length) { // motorbike only: the driving roads
  const pts = latlngs(routes[0].lats, routes[0].lons);
  routeLine(routeLayer, pts, BIKE_TEAL, { weight: 6 });
  pts.forEach(p => bounds.extend(p));
 } else if ((mode === "drive" || mode === "carpool") && routes.length) {
  const pick = mode === "drive" ? (selected || 0) : 0;
  routes.forEach((r, i) => { // alternatives first, so the chosen one sits on top
   if (i === pick || (mode === "carpool")) return;
   const pts = latlngs(r.lats, r.lons);
   routeLine(routeLayer, pts, ROUTE_GREY, { faded: true, weight: 5, tip: `via ${r.via || "another road"} · ${r.km} km`, onClick: () => document.dispatchEvent(new CustomEvent("fnf:route-pick", { detail: i })) });
   pts.forEach(p => bounds.extend(p));
  });
  const best = latlngs(routes[pick].lats, routes[pick].lons);
  routeLine(routeLayer, best, mode === "carpool" ? "#A8834F" : ROUTE_BLUE, { weight: 6 });
  best.forEach(p => bounds.extend(p));
 } else if (mode === "transit" && optionOf(travel, selected)) {
  const o = optionOf(travel, selected);
  o.legs.forEach((l, i) => {
   const pts = latlngs(l.lats, l.lons);
   if (l.mode === "WALK") routeLine(routeLayer, pts, isDark() ? "#E8E2D6" : "#3C4043", { dashed: true, weight: 5, tip: `Walk ${l.walkMeters} m` });
   else {
    routeLine(routeLayer, pts, l.color || BUS_GREEN, { weight: l.mode === "RAIL" ? 7 : 6, tip: `${l.mode === "RAIL" ? "" : "Bus "}${l.line}: ${l.fromName} to ${l.toName}` });
   }
   pts.forEach(p => bounds.extend(p));
  });
  if (typeof stopTags === "function") stopTags(routeLayer, o.legs); // get on / get off, named on the map
 }
 // no bus or train route (or no road data): no line at all, only the two pins and the nearest station.
 // A straight or guessed line would look like a route that isn't there.
 if (mode === "transit" && t && t.stationLat != null && !optionOf(travel, selected)) {
  L.circleMarker([t.stationLat, t.stationLon], { radius: 7, color: "#fff", weight: 3, fillColor: t.lineColor || "#3F5D78", fillOpacity: 1 })
   .bindTooltip(tipText(`${t.stationName} · ${t.lineName}`), { direction: "top", offset: [0, -6] }).addTo(routeLayer);
  bounds.extend([t.stationLat, t.stationLon]);
 }
 lastBounds = bounds;
 tripMap.fitBounds(bounds, { padding: [34, 34], maxZoom: 16 });
 // live buses coming to this route's stops (trip-live.js), only on Public transport and only when leaving soon
 if (typeof tripLiveMap === "function") tripLiveMap(mode === "transit" ? optionOf(travel, selected) : null, mapReq);
}

// ---------- map tools: full screen, fit the route, my location (kept in this browser only) ----------
let meLayer = null;
function mapTools(wrap) {
 const bar = el("div", "way-map-tools");
 const tool = (label, icon, onClick) => {
  const b = el("button", "way-map-tool"); b.type = "button";
  b.setAttribute("aria-label", label); b.title = label;
  b.innerHTML = icon; // constant SVG markup only
  b.addEventListener("click", onClick);
  return b;
 };
 const full = tool("Full screen map", '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M4 9V4h5M20 9V4h-5M4 15v5h5M20 15v5h-5"/></svg>', () => toggleFull(wrap, full));
 const fit = tool("Show the whole route", '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 3v3M12 18v3M3 12h3M18 12h3"/><circle cx="12" cy="12" r="5"/></svg>',
  () => { if (tripMap && lastBounds) tripMap.fitBounds(lastBounds, { padding: [34, 34], maxZoom: 16 }); });
 const me = tool("Show my location", '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 2v3M12 19v3M2 12h3M19 12h3"/><circle cx="12" cy="12" r="6"/><circle cx="12" cy="12" r="2" fill="currentColor"/></svg>',
  () => showMe(me));
 const zoomIn = tool("Zoom in", '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 5v14M5 12h14"/></svg>', () => tripMap && tripMap.zoomIn());
 const zoomOut = tool("Zoom out", '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M5 12h14"/></svg>', () => tripMap && tripMap.zoomOut());
 const zoom = el("div", "way-map-zoom");
 zoom.append(zoomIn, zoomOut);
 bar.append(full, fit, me, zoom);
 return bar;
}

function toggleFull(wrap, btn) {
 const on = !wrap.classList.contains("is-full");
 // An animated parent keeps a transform, which would trap position:fixed; so full screen lives on <body>
 if (on) {
  openJourneySide(wrap);
  wrap._home = document.createComment("map");
  wrap.replaceWith(wrap._home);
  document.body.append(wrap);
 } else if (wrap._home && wrap._home.parentNode) {
  wrap._home.replaceWith(wrap);
  wrap._home = null;
  closeJourneySide(wrap);
 }
 wrap.classList.toggle("is-full", on);
 document.body.classList.toggle("way-map-open", on);
 btn.setAttribute("aria-label", on ? "Close full screen map" : "Full screen map");
 btn.title = btn.getAttribute("aria-label");
 btn.setAttribute("aria-pressed", on ? "true" : "false");
 setTimeout(() => { if (tripMap) { tripMap.invalidateSize(); if (lastBounds) tripMap.fitBounds(lastBounds, { padding: [34, 34], maxZoom: 16 }); } }, 320);
 if (on) {
  const esc = e => { if (e.key === "Escape") { document.removeEventListener("keydown", esc); if (wrap.classList.contains("is-full")) toggleFull(wrap, btn); } };
  document.addEventListener("keydown", esc);
 }
}

/**
 * Full screen: the journey plan in a collapsible panel on the left. The card's own tabs and steps are moved in
 * (not copied, so every button still works and picking a tab still redraws the route) and moved back on exit.
 * The plan's words ("Your plan") are copied in as text.
 */
function openJourneySide(wrap) {
 const card = wrap.closest(".way-card");
 const tabs = card && card.querySelector(":scope > .way-tabs"), body = card && card.querySelector(":scope > .way-body");
 if (!tabs || !body) return;
 const side = el("aside", "way-side");
 side.id = "way-side-" + Math.random().toString(36).slice(2, 8);
 side.setAttribute("aria-label", "Journey plan");
 const head = el("header", "way-side-head");
 const h = card.querySelector(".way-title h3"), sub = card.querySelector(".way-sub");
 const titles = el("div");
 titles.append(el("h2", null, h ? h.textContent : "Your journey"));
 if (sub) titles.append(el("p", null, sub.textContent));
 head.append(titles);
 side.append(head);
 const story = card.closest("#plan-result") && card.closest("#plan-result").querySelector(".plan-narrative");
 if (story) { const copy = story.cloneNode(true); copy.classList.add("way-side-story"); copy.querySelectorAll("[id]").forEach(n => n.removeAttribute("id")); side.append(copy); }
 wrap._moved = [tabs, body].map(n => { const mark = document.createComment("way"); n.replaceWith(mark); return { n, mark }; });
 side.append(tabs, body);
 const toggle = el("button", "way-side-toggle");
 toggle.type = "button";
 toggle.setAttribute("aria-controls", side.id);
 const setOpen = open => {
  wrap.classList.toggle("side-closed", !open);
  toggle.setAttribute("aria-expanded", String(open));
  toggle.setAttribute("aria-label", open ? "Hide the journey plan" : "Show the journey plan");
  toggle.title = toggle.getAttribute("aria-label");
  toggle.innerHTML = open ? '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="m15 6-6 6 6 6"/></svg><span class="way-side-map">Map</span>'
   : '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="m9 6 6 6-6 6"/></svg><span>Plan</span>'; // constant markup only
 };
 toggle.addEventListener("click", () => setOpen(wrap.classList.contains("side-closed")));
 setOpen(!window.matchMedia("(max-width: 700px)").matches); // phones: the map first, the plan one tap away
 wrap.classList.add("has-side");
 wrap.prepend(side, toggle);
}
function closeJourneySide(wrap) {
 (wrap._moved || []).forEach(({ n, mark }) => { if (mark.parentNode) mark.replaceWith(n); });
 wrap._moved = null;
 wrap.querySelectorAll(":scope > .way-side, :scope > .way-side-toggle").forEach(n => n.remove());
 wrap.classList.remove("has-side", "side-closed");
}

/** Asks for the location once, shows it with its accuracy; nothing is stored or sent to the server. */
function showMe(btn) {
 if (!tripMap || !navigator.geolocation) { if (typeof toast === "function") toast("This browser can't share its location."); return; }
 btn.disabled = true;
 navigator.geolocation.getCurrentPosition(pos => {
  btn.disabled = false;
  const p = [pos.coords.latitude, pos.coords.longitude];
  if (meLayer) meLayer.remove();
  meLayer = L.layerGroup().addTo(tripMap);
  L.circle(p, { radius: Math.min(pos.coords.accuracy, 2000), color: ROUTE_BLUE, weight: 1, fillColor: ROUTE_BLUE, fillOpacity: .12, interactive: false }).addTo(meLayer);
  L.circleMarker(p, { radius: 8, color: "#fff", weight: 3, fillColor: ROUTE_BLUE, fillOpacity: 1 }).bindTooltip(tipText("You are here (not saved)")).addTo(meLayer);
  tripMap.setView(p, Math.max(tripMap.getZoom(), 15));
 }, () => {
  btn.disabled = false;
  if (typeof toast === "function") toast("Location is off, so the map stays on the route.");
 }, { enableHighAccuracy: true, timeout: 10000, maximumAge: 60000 });
}

// ---------- the three tabs ----------
const range = (lo, hi) => lo === hi ? `${lo}` : `${lo}–${hi}`;
function perPerson(label) { // "≈ RM 3–4 each if 4 share (estimate)" → "RM 3–4"
 const m = /RM\s?([\d.]+(?:–[\d.]+)?)/.exec(label || "");
 return m ? `RM ${m[1]}` : null;
}

const SVG_NS = "http://www.w3.org/2000/svg";
const LEG_ICONS = { // 24×24 line icons; the bus uses the app's own sprite
 walk: '<circle cx="13" cy="4.5" r="1.8"/><path d="M10.5 21l1.7-5.5 2.6 2.3V21M9 12.5l1.9-3.6 2.9-.9 1.7 3.3 2.5 1.2M12.2 15.5l1.1-6.6"/>',
 rail: '<rect x="6" y="3" width="12" height="14" rx="3"/><path d="M6 10h12M9.5 13.5h.01M14.5 13.5h.01M9 17l-2.5 4M15 17l2.5 4"/>',
 change: '<path d="M7 7h11l-3-3M17 17H6l3 3"/>',
 bus: '<use href="#i-bus"/>'
};
function legIcon(kind) {
 const svg = document.createElementNS(SVG_NS, "svg");
 svg.setAttribute("viewBox", "0 0 24 24");
 svg.setAttribute("aria-hidden", "true");
 svg.innerHTML = LEG_ICONS[kind] || LEG_ICONS.rail; // constant markup only, never data
 return svg;
}

function legStrip(legs) {
 const strip = el("ol", "way-legs");
 strip.setAttribute("aria-label", "Route, step by step");
 (legs || []).forEach((l, i) => {
  const li = el("li", "way-leg way-leg-" + l.kind);
  if (l.color) li.style.setProperty("--leg", l.color);
  const icon = el("span", "way-leg-icon");
  icon.setAttribute("aria-hidden", "true");
  icon.append(legIcon(l.kind));
  li.append(icon, el("span", "way-leg-name", l.label));
  if (l.detail) li.append(el("span", "way-leg-detail", l.detail));
  strip.append(li);
  if (i < legs.length - 1) { const s = el("li", "way-leg-sep", "›"); s.setAttribute("aria-hidden", "true"); strip.append(s); }
 });
 return strip;
}

/** The train leg from the Rapid KL timetable: how often, how long, the last train back. Not live. */
function trainCard(tr) {
 const box = el("div", "way-train" + (tr.running ? "" : " is-off"));
 box.style.setProperty("--leg", tr.line === "Kajang Line" ? "#047940" : tr.line === "Kelana Jaya Line" ? "#D50032" : "#3F5D78");
 const head = el("p", "way-train-head");
 head.append(el("strong", null, tr.line), el("span", null, tr.towards ? ` towards ${tr.towards}` : ` from ${tr.fromStation}`));
 box.append(head);
 const dl = el("dl", "way-train-facts");
 const row = (k, v) => { if (v) dl.append(el("dt", null, k), el("dd", null, v)); };
 row("Trains", tr.running ? `every ${tr.everyMin} min around then` : "none at that time");
 if (tr.rideMin != null) row("On board", `${tr.rideMin} min · ${tr.stops} ${tr.stops === 1 ? "stop" : "stops"}, ${tr.fromStation} to ${tr.toStation}`);
 row(`At ${tr.fromStation}`, `first ${tr.firstTrain} · last ${tr.lastTrain}`);
 if (tr.lastBack) row("Last train back", `${tr.lastBack} from ${tr.toStation}`);
 box.append(dl);
 box.append(el("p", "way-train-src", `Rapid KL ${tr.dayType} timetable (holidays may differ). Not live: Moovit shows live times.`));
 return box;
}

/** Chips for one option: walk 220 m › 780 › Kelana Jaya Line › walk 70 m. */
function walkMin(l) { return l.rideMin || Math.max(1, Math.round(l.walkMeters / 75)); }

/** True when the option is walking all the way (no bus or train). */
const walkOnly = o => o && o.legs.length === 1 && o.legs[0].mode === "WALK";

function optionChips(o) {
 const row = el("span", "way-opt-chips");
 if (walkOnly(o)) { // "Walk 1.5 km" reads better than a lone walker icon
  const w = el("span", "way-opt-walk is-all");
  w.append(legIcon("walk"), document.createTextNode(`Walk ${(o.walkMeters / 1000).toFixed(1)} km`));
  row.append(w);
  return row;
 }
 o.legs.forEach((l, i) => {
  if (i > 0) { const s = el("span", "way-opt-sep", "›"); s.setAttribute("aria-hidden", "true"); row.append(s); }
  if (l.mode === "WALK") {
   const w = el("span", "way-opt-walk");
   w.setAttribute("aria-label", `walk ${l.walkMeters} m`);
   w.append(legIcon("walk"), document.createTextNode(String(walkMin(l))));
   row.append(w);
   return;
  }
  const b = el("span", "way-opt-line" + (l.mode === "RAIL" ? " is-rail" : ""));
  b.style.setProperty("--ln", l.color || BUS_GREEN);
  b.append(legIcon(l.mode === "RAIL" ? "rail" : "bus"), document.createTextNode(l.line));
  row.append(b);
 });
 return row;
}

/** 180 → "RM 1.80"; unknown (-1 or missing) → null. */
function fareRm(sen) { return typeof sen === "number" && sen >= 0 ? `RM ${(sen / 100).toFixed(2)}` : null; }

/**
 * Plain steps for someone who has never taken this bus or train: where to stand, what to look for, how to pay,
 * how to know where to get off. Only general Rapid KL practice; a price is named only when the fare file knows it.
 * Precondition: l is a BUS or RAIL leg of legs (index i); fares may be null. Postcondition: 4 or 5 sentences.
 */
function rideHowTo(l, i, legs, fares) {
 const f = fares && fares.perLeg ? fares.perLeg[i] : null;
 const same = k => !!(fares && fares.sameTicketAsPrevious && fares.sameTicketAsPrevious[k]);
 const q = s => `"${String(s || "the stop").replace(/\s*\(.*\)$/, "")}"`;
 const n = `${l.stops} ${l.stops === 1 ? "stop" : "stops"} (about ${l.rideMin} min)`;
 if (l.mode === "RAIL") {
  const card = f && fareRm(f.cashlessSen), token = f && fareRm(f.cashSen);
  return [
   same(i) ? `Stay inside the station and follow the signs to the ${l.line} platform. Your ticket still works.`
    : `Go into ${q(l.fromName)} station. At the gate, tap your Touch 'n Go card${card ? ` (${card})` : ""}, or buy a token at the machine: choose ${q(l.toName)}${token ? ` (${token})` : ""}.`,
   `Go to the platform whose sign says towards ${q(l.towards || "your stop")}. Trains the other way go to the wrong place.`,
   `Ride ${n}. Each station is announced and shown on the screen inside the train.`,
   same(i + 1) ? `Get off at ${q(l.toName)} and stay inside the gates to change trains.`
    : `Get off at ${q(l.toName)}. Tap the same card (or put the token in the slot) at the exit gate.`
  ];
 }
 const pay = f && f.cashlessSen === 0 ? "This bus is free." : `Tap your Touch 'n Go card on the reader next to the driver${f && fareRm(f.cashlessSen) ? ` (${fareRm(f.cashlessSen)})` : ""}.`;
 return [
  `Wait at the bus stop ${q(l.fromName)} (the pin on the map), on the side of the road where buses go towards ${q(l.towards || "your stop")}.`,
  `Read the number on the front of each bus. When ${l.line} comes, wave your hand so the driver stops.`,
  `Get on at the front door. ${pay}`,
  `Ride ${n}. During your trip this app counts the stops and tells you when yours is next.`,
  `Press the STOP bell just before ${q(l.toName)}, then get off.`
 ];
}

/**
 * The whole way there as plain text, one numbered line per step, so it can be read aloud, sent to a friend or
 * pasted into any assistant. Precondition: o is a route option, place the restaurant's name.
 */
function stepsText(o, place) {
 const out = [`How to get to ${place}${o.arriveAround ? ` (arrive about ${o.arriveAround})` : ""}:`];
 let k = 1;
 o.legs.forEach((l, i) => {
  if (l.mode === "WALK") out.push(`${k++}. Walk ${l.walkMeters} m (about ${walkMin(l)} min) from ${l.fromName} to ${i === o.legs.length - 1 ? place : l.toName}.`);
  else {
   out.push(`${k++}. Take ${l.mode === "RAIL" ? l.line : "bus " + l.line} towards ${l.towards || "?"}, from ${l.fromName} to ${l.toName}${l.departs ? `, leaving about ${l.departs}` : l.everyMin ? `, one every ${l.everyMin} min` : ""}.`);
   rideHowTo(l, i, o.legs, o.fares).forEach(s => out.push(`   - ${s}`));
  }
 });
 const t = o.fares && o.fares.total;
 if (t && fareRm(t.cashlessSen)) out.push(`Fare: ${fareRm(t.cashlessSen)} with Touch 'n Go.`);
 return out.join("\n");
}

/** "2026-12-04" → "4 Dec". */
function shortDate(iso) {
 const d = iso ? new Date(iso + "T00:00:00") : null;
 return d && !isNaN(d) ? d.toLocaleDateString("en-MY", { day: "numeric", month: "short" }) : iso || "";
}


/** True when a later train continues the same ticket as the train at index i (a change of trains). */
/** True when a later train continues the same ticket as the train at index i (a change of trains). */
function changesOnSameTicket(legs, fares, i) {
 for (let k = i + 1; k < legs.length; k++) {
  if (legs[k].mode === "WALK") continue;
  return legs[k].mode === "RAIL" && !!(fares.sameTicketAsPrevious && fares.sameTicketAsPrevious[k]);
 }
 return false;
}

/**
 * One way there as places on a line, like a transit app: start, where to get on, where to get off, the restaurant.
 * Between them: the walk, or the ride (line, direction, stops, minutes, how often). Fares go to one receipt below.
 */
function optionTimeline(o, place) {
 const wrap = el("div", "way-itin");
 const ol = el("ol", "way-it");
 ol.setAttribute("aria-label", "Step by step");
 const legs = o.legs, fares = o.fares;
 const kindOf = l => !l ? "none" : l.mode === "WALK" ? "walk" : "ride";
 const node = (name, label, above, below, extra, isEnd) => {
  const li = el("li", "way-it-node" + (isEnd ? " is-end" : ""));
  li.dataset.above = kindOf(above); li.dataset.below = kindOf(below);
  if (above && above.color) li.style.setProperty("--above", above.color);
  if (below && below.color) li.style.setProperty("--below", below.color);
  const g = el("span", "way-it-g"); g.setAttribute("aria-hidden", "true"); g.append(el("span", "way-it-dot"));
  const body = el("div", "way-it-body");
  const head = el("div", "way-it-place");
  head.append(el("strong", null, name));
  if (label) head.append(el("span", "way-it-label", label));
  body.append(head);
  if (extra) body.append(extra);
  li.append(g, body);
  return li;
 };
 const seg = (l, i) => {
  const li = el("li", "way-it-seg is-" + kindOf(l));
  if (l.color) li.style.setProperty("--ln", l.color);
  const g = el("span", "way-it-g"); g.setAttribute("aria-hidden", "true");
  const body = el("div", "way-it-body");
  if (l.mode === "WALK") {
   const w = el("span", "way-it-walk"); w.append(legIcon("walk"), document.createTextNode(`Walk ${l.walkMeters} m · ${walkMin(l)} min`));
   body.append(w);
  } else {
   const top = el("div", "way-it-ride");
   const badge = el("span", "way-opt-line" + (l.mode === "RAIL" ? " is-rail" : ""));
   badge.style.setProperty("--ln", l.color || BUS_GREEN);
   badge.append(legIcon(l.mode === "RAIL" ? "rail" : "bus"), document.createTextNode(l.mode === "RAIL" ? l.line : `Bus ${l.line}`));
   top.append(badge);
   if (l.towards) top.append(el("span", "way-it-towards", `towards ${l.towards}`));
   body.append(top);
   body.append(el("span", "way-it-main", `${l.stops} ${l.stops === 1 ? "stop" : "stops"} · ${l.rideMin} min`
    + (l.departs ? ` · leaves about ${l.departs}` : l.everyMin ? ` · every ${l.everyMin} min` : "")));
   const f = fares && fares.perLeg ? fares.perLeg[i] : null;
   const small = [
    f && fareRm(f.cashlessSen) ? fareRm(f.cashlessSen) : fares && fares.sameTicketAsPrevious && fares.sameTicketAsPrevious[i] ? "same train ticket" : null,
    l.alsoLines && l.alsoLines.length ? `also ${l.alsoLines.join(", ")}` : null,
    l.firstService && l.lastService ? `runs ${l.firstService}–${l.lastService}` : null].filter(Boolean);
   if (small.length) body.append(el("span", "way-it-small", small.join(" · ")));
   if (l.mode === "BUS") { const live = el("span", "way-it-live"); live.dataset.leg = i; body.append(live); } // trip-live.js fills it
   // for a first ride: where to stand, how to stop the bus, how to pay, when to get off
   const how = el("details", "way-it-how");
   how.append(el("summary", null, l.mode === "RAIL" ? "First time on this train? How to do it" : "First time on a bus? How to do it"));
   const hl = el("ol");
   rideHowTo(l, i, legs, fares).forEach(t => hl.append(el("li", null, t)));
   how.append(hl);
   body.append(how);
  }
  li.append(g, body);
  return li;
 };
 legs.forEach((l, i) => {
  if (i === 0) ol.append(node(l.fromName, l.mode === "WALK" ? "Start" : "Get on", null, l));
  ol.append(seg(l, i));
  const next = legs[i + 1];
  const isEnd = i === legs.length - 1;
  const label = isEnd ? `Arrive ~${o.arriveAround}` : l.mode !== "WALK" ? "Get off" : next && next.mode !== "WALK" ? "Get on" : null;
  ol.append(node(l.toName, label, l, next, null, isEnd));
 });
 wrap.append(ol);
 if (o.minutesHigh > o.minutesLow) wrap.append(el("p", "way-it-note", `Waits make this ${o.minutesLow}–${o.minutesHigh} min (timetable). Live bus times show here when you leave within the hour.`));
 if (!walkOnly(o)) wrap.append(fareReceipt(o));
 // every step as plain text: to send to a friend, or paste into any assistant
 const copy = el("button", "button outline small way-it-copy", "Copy all steps");
 copy.type = "button";
 copy.addEventListener("click", async () => {
  const text = stepsText(o, place || "the restaurant");
  try { await navigator.clipboard.writeText(text); copy.textContent = "Copied"; }
  catch { window.prompt("Copy these steps:", text); }
  setTimeout(() => { copy.textContent = "Copy all steps"; }, 2000);
 });
 wrap.append(copy);
 return wrap;
}

/** The fares of one way there as a small receipt: one line per ticket, then the total. */
function fareReceipt(o) {
 const r = el("section", "way-receipt");
 r.setAttribute("aria-label", "Fare");
 r.append(el("h4", "way-receipt-title", "Fare"));
 const fares = o.fares;
 const lines = el("dl", "way-receipt-lines");
 o.legs.forEach((l, i) => {
  if (l.mode === "WALK" || (fares && fares.sameTicketAsPrevious && fares.sameTicketAsPrevious[i])) return;
  const f = fares && fares.perLeg ? fares.perLeg[i] : null;
  let label = l.mode === "RAIL" ? l.line : `Bus ${l.line}`;
  if (l.mode === "RAIL" && fares && changesOnSameTicket(o.legs, fares, i)) {
   let k = i; for (let j = i + 1; j < o.legs.length; j++) { if (o.legs[j].mode === "RAIL") k = j; else if (o.legs[j].mode !== "WALK") break; }
   label = `Train, ${l.fromName} → ${o.legs[k].toName}`;
  } else if (l.mode === "RAIL") label += `, ${l.fromName} → ${l.toName}`;
  lines.append(el("dt", null, label), el("dd", f ? null : "is-unknown", f && fareRm(f.cashlessSen) ? fareRm(f.cashlessSen) : "check"));
 });
 r.append(lines);
 const t = fares && fares.total;
 if (t && fareRm(t.cashlessSen)) {
  const tot = el("div", "way-receipt-total");
  tot.append(el("span", null, "Total, Touch 'n Go"), el("strong", null, fareRm(t.cashlessSen)));
  r.append(tot);
  const other = [fareRm(t.cashSen) && `Cash ${fareRm(t.cashSen)}`, fareRm(t.concessionSen) && `Concession card ${fareRm(t.concessionSen)}`].filter(Boolean).join(" · ");
  if (other) r.append(el("p", "way-receipt-other", other));
  r.append(el("p", "way-receipt-src", `Official MyRapid fare, checked ${shortDate(t.checkedOn)}`));
 } else {
  r.append(el("p", "way-receipt-src", "Some fares are not known yet: check in the MyRapid PULSE app or at the gate."));
 }
 const slip = el("div", "way-receipt-slip"); // carries the shadow, since the torn edge is a mask
 slip.append(r);
 return slip;
}

/** The route list (best first); tapping one shows its steps and draws it on the map. */
function routeList(travel, req, target) {
 const routes = travel.routes, box = el("div", "way-routeset");
 let picked = 0;
 const list = el("div", "way-options");
 list.setAttribute("role", "group");
 list.setAttribute("aria-label", "Bus and train routes");
 const steps = el("div", "way-steps-box");
 const cards = routes.options.map((o, i) => {
  const b = el("button", "way-option"); b.type = "button";
  b.setAttribute("aria-pressed", i === 0 ? "true" : "false");
  const top = el("span", "way-opt-top");
  top.append(optionChips(o));
  const time = el("span", "way-opt-time");
  time.append(el("strong", null, `${o.minutesTypical} min`), el("span", null, `arrive ~${o.arriveAround}`));
  top.append(time);
  const firstRide = o.legs.find(l => l.mode !== "WALK");
  const total = o.fares && o.fares.total;
  const facts = el("span", "way-opt-facts");
  if (i === 0) facts.append(el("span", "way-route-tag", "Fastest"));
  if (walkOnly(o)) {
   facts.append(el("span", "way-opt-fare", "Free"), el("span", "way-opt-fact", "no waiting"));
   b.append(top, facts);
   b.addEventListener("click", () => {
    cards.forEach((c, j) => c.setAttribute("aria-pressed", j === i ? "true" : "false"));
    picked = i;
    steps.replaceChildren(optionTimeline(o, target && target.name));
    showRoute("transit", i);
    if (box._syncTripBar) box._syncTripBar();
   });
   return b;
  }
  facts.append(el("span", "way-opt-fare" + (total && fareRm(total.cashlessSen) ? "" : " is-unknown"), total && fareRm(total.cashlessSen) ? fareRm(total.cashlessSen) : "Fare: check"));
  [firstRide && (firstRide.departs ? `leaves ${firstRide.departs}` : firstRide.everyMin ? `every ${firstRide.everyMin} min` : null),
   o.changes === 0 ? "no change" : `${o.changes} ${o.changes === 1 ? "change" : "changes"}`, `${o.walkMeters} m walk`]
   .filter(Boolean).forEach(t => facts.append(el("span", "way-opt-fact", t)));
  b.append(top, facts);
  b.addEventListener("click", () => {
   cards.forEach((c, j) => c.setAttribute("aria-pressed", j === i ? "true" : "false"));
   picked = i;
   steps.replaceChildren(optionTimeline(o, target && target.name));
   showRoute("transit", i);
   if (box._syncTripBar) box._syncTripBar();
   if (typeof fillSteps === "function" && leavesSoon(req)) fillSteps(box, o, untilLeave(req));
  });
  return b;
 });
 list.append(...cards);
 steps.append(optionTimeline(routes.options[0], target && target.name));
 box.append(list, steps,
  el("p", "way-train-src", "Times: Rapid KL timetable (data.gov.my, CC BY 4.0). Buses marked Live use Rapid KL's GPS feed; trains stay timetable. Fares: MyRapid, checked on the date shown."));
 if (typeof tripLiveAttach === "function") tripLiveAttach(box, cards, routes.options, req, target, travel, () => picked);
 return box;
}

function transitPanel(travel, req, target) {
 const p = el("div", "way-panel");
 const t = travel && travel.transit;
 const routes = travel && travel.routes;
 if (routes && routes.options && routes.options.length) {
  const best = routes.options[0];
  const head = el("div", "way-head");
  head.append(el("strong", "way-big", `~${best.minutesTypical} min`),
   el("span", "way-sub", [best.fares && best.fares.total && fareRm(best.fares.total.cashlessSen) ? fareRm(best.fares.total.cashlessSen) : null,
    walkOnly(best) ? (routes.options.length === 1 ? (routes.note ? "on foot: no bus or train now" : "walking is quickest") : `walk, or ${routes.options.length - 1} by bus and train`)
     : `${routes.options.length} ${routes.options.length === 1 ? "way" : "ways"} by bus and train`].filter(Boolean).join(" · ")));
  p.append(head);
  if (routes.note) p.append(el("p", "way-note", routes.note)); // why there's only a walk (e.g. night)
  p.append(routeList(travel, req, target));
  appendTransitApps(p, travel, req, target);
  return p;
 }
 const head = el("div", "way-head");
 if (routes && routes.options && !routes.options.length) {
  // the planner looked and found nothing (e.g. late at night): say so plainly; the reason goes under it
  head.append(el("strong", "way-big", "No bus or train right now"));
  p.append(head);
  if (routes.note) p.append(el("p", "way-note", routes.note));
  appendTransitApps(p, travel, req, target);
  return p;
 }
 if (routes && routes.note) p.append(el("p", "way-note", routes.note));
 if (t && t.minutesHigh > 0) {
  head.append(el("strong", "way-big", `~${range(t.minutesLow, t.minutesHigh)} min`));
  head.append(el("span", "way-sub", [t.fare ? `${t.fare.replace(/–RM/, "–")} fare` : null, "estimate"].filter(Boolean).join(" · ")));
 } else head.append(el("strong", "way-big", "Train or bus"));
 p.append(head);
 if (t && t.legs && t.legs.length) p.append(legStrip(t.legs));
 if (t && t.train) p.append(trainCard(t.train));
 if (t && t.stationName) p.append(el("p", "way-note", `Nearest station to ${target.name}: ${t.stationName} (${t.lineName}), about ${t.walkMeters} m to walk.`));
 else if (t && t.steps && t.steps.length) {
  const ol = el("ol", "way-steps");
  // the fare is already in the heading; "ESTIMATE RM…" lines and map links would only repeat it louder
  t.steps.filter(s => !/^Estimated total|Google Maps|fare:|ESTIMATE/i.test(s)).slice(0, 3).forEach(s => ol.append(el("li", null, s)));
  p.append(ol);
 }
 appendTransitApps(p, travel, req, target);
 return p;
}

/** Live times and tracking in the student's order: UM bus (UM Touch), Moovit, Lugo, Google Maps. */
function appendTransitApps(p, travel, req, target) {
 const go = el("button", "button way-go", "Go with Moovit"); go.type = "button";
 go.addEventListener("click", () => {
  if (phoneOS()) openAppOr(travelLinks.moovitApp(target, req.departureDateTime, travelOrigin(travel)), travelLinks.moovitWeb(target));
  else window.open(travelLinks.moovitWeb(target), "_blank", "noopener");
 });
 const goRow = el("div", "way-go-row");
 goRow.append(go, el("span", "way-sub", "Live times and step-by-step tracking, already set to this place."));
 const others = el("div", "way-others");
 others.append(storeLinks(TRAVEL_APPS.umtouch, "UM bus, live"));
 others.append(storeLinks(TRAVEL_APPS.lugo, "Bus and train planner"));
 const gm = el("span", "way-store");
 gm.append(el("strong", null, "Google Maps"), el("span", "muted", "Bus, LRT, MRT, KTM, ETS"),
  el("span", "way-store-links"));
 gm.lastChild.append(extLink("Open route", travelLinks.googleMaps(target, "transit", travelOrigin(travel)), "way-chip", "Public transport route in Google Maps"));
 others.append(gm);
 p.append(el("p", "way-step-label", "1. Check the UM bus"), others.firstChild);
 p.append(el("p", "way-step-label", "2. Follow the whole trip"), goRow);
 p.append(el("p", "way-step-label", "Or use"), others);
}

/**
 * "Start trip" for a car, motorbike, bicycle or carpool: the same live trip screen as the bus and train.
 * kind: "drive" | "moto" | "cycle" | "carpool"; opts() gives the route pick or your carpool ride when tapped.
 */
function startTripButton(kind, travel, target, req, cls, opts) {
 const b = el("button", cls, "Start trip");
 b.type = "button";
 b.addEventListener("click", () => {
  if (typeof tripOptionFor !== "function") return;
  const o = tripOptionFor(kind, travel, opts ? opts() : {});
  if (!o) { toast("There's no route to follow yet. Try Waze or Google Maps."); return; }
  tripStart(o, req || {}, target);
 });
 return b;
}

function drivePanel(travel, target, req) {
 const p = el("div", "way-panel");
 const d = travel && travel.drive;
 const head = el("div", "way-head");
 if (d) {
  head.append(el("strong", "way-big", `~${range(d.minutesLow, d.minutesHigh)} min`));
  head.append(el("span", "way-sub", d.traffic
   ? `${d.roadKm} km · ${d.traffic === "live" ? "with traffic right now" : "with the usual traffic then"} (TomTom) · plus parking`
   : `${d.roadKm} km${d.rushHour ? " · rush hour" : ""} · estimate, no live traffic`));
 } else head.append(el("strong", "way-big", "Drive yourself"));
 p.append(head);
 // Google-Maps-style route choices: tap one (or its grey line on the map) to see it
 const routes = d && Array.isArray(d.routes) ? d.routes : [];
 if (routes.length) {
  const list = el("div", "way-routes");
  list.setAttribute("role", "group");
  list.setAttribute("aria-label", "Routes");
  const buttons = routes.map((r, i) => {
   const b = el("button", "way-route");
   b.type = "button"; b.dataset.i = String(i);
   b.setAttribute("aria-pressed", i === 0 ? "true" : "false");
   const name = el("span", "way-route-name", r.via ? `via ${r.via}` : "Main roads");
   const facts = el("span", "way-route-facts");
   facts.append(el("strong", null, `${range(r.minutesLow, r.minutesHigh)} min`), el("span", null, `${r.km} km`));
   b.append(name, facts);
   const tags = el("span", "way-route-tags");
   if (i === 0) tags.append(el("span", "way-route-tag", "Fastest"));
   if (r.trafficMinutes != null) {
    const jam = r.delayMinutes || 0;
    tags.append(el("span", "way-traffic " + (jam >= 10 ? "is-heavy" : jam >= 4 ? "is-slow" : "is-clear"),
     jam > 0 ? `+${jam} min traffic` : "Traffic clear"));
   }
   if (tags.childNodes.length) b.append(tags);
   b.addEventListener("click", () => {
    buttons.forEach((x, j) => x.setAttribute("aria-pressed", j === i ? "true" : "false"));
    p._pick = i; // "Start trip" follows the route you picked
    showRoute("drive", i);
   });
   return b;
  });
  list.append(...buttons);
  p.append(list);
 }
 const row = el("div", "way-go-row");
 if (routes.length) row.append(startTripButton("drive", travel, target, req, "button way-go", () => ({ pick: p._pick || 0 })));
 row.append(extLink("Navigate with Waze", travelLinks.waze(target), routes.length ? "button outline" : "button way-go", `Navigate to ${target.name} with Waze`),
  extLink("Google Maps", travelLinks.googleMaps(target, "driving", travelOrigin(travel)), "button outline", `Drive to ${target.name} with Google Maps`));
 p.append(row);
 if (d && !d.traffic && d.roadData) p.append(el("p", "way-note", "No live traffic here yet: times are the road time widened for traffic. Waze shows live traffic."));
 if (travel && travel.dropoff) p.append(el("p", "way-note", "Parking is up to you: the shaded circle on the map marks places within a short walk."));
 return p;
}

/** Bike tab: cycling (its own route) and motorbike (the driving roads). */
function bikePanel(travel, target, req) {
 const p = el("div", "way-panel");
 const c = travel && travel.cycle, d = travel && travel.drive;
 const head = el("div", "way-head");
 if (c) {
  head.append(el("strong", "way-big", `~${c.minutes} min`));
  head.append(el("span", "way-sub", `${c.km} km by bicycle · estimate, without stops`));
 } else head.append(el("strong", "way-big", "Bicycle or motorbike"));
 p.append(head);
 const others = el("div", "way-others");
 const cyc = el("span", "way-store");
 cyc.append(el("strong", null, "Cycling"), el("span", "muted", c ? `${c.km} km, about ${c.minutes} min on the route shown` : "Route in Google Maps"),
  el("span", "way-store-links"));
 if (c && c.lats) cyc.lastChild.append(startTripButton("cycle", travel, target, req, "way-chip way-chip-go"));
 cyc.lastChild.append(extLink("Google Maps", travelLinks.googleMaps(target, "bicycling", travelOrigin(travel)), "way-chip", `Cycle to ${target.name} with Google Maps`));
 const moto = el("span", "way-store");
 moto.append(el("strong", null, "Motorbike"), el("span", "muted", d ? `Same roads as a car: ${d.roadKm} km, about ${range(d.minutesLow, d.minutesHigh)} min${d.traffic ? " in traffic" : ""}` : "Same roads as a car"),
  el("span", "way-store-links"));
 if (d && Array.isArray(d.routes) && d.routes.length) moto.lastChild.append(startTripButton("moto", travel, target, req, "way-chip way-chip-go"));
 moto.lastChild.append(extLink("Waze", travelLinks.waze(target), "way-chip", `Ride to ${target.name} with Waze`));
 others.append(cyc, moto);
 p.append(others);
 p.append(el("p", "way-note", "Check the route for busy roads before you go."));
 return p;
}
// tapping a grey route on the map picks it in the list
document.addEventListener("fnf:route-pick", e => {
 const b = document.querySelector(`.way-route[data-i="${Number(e.detail)}"]`);
 if (b) b.click();
});

function carpoolPanel(options, mine, req, travel) {
 const p = el("div", "way-panel");
 const head = el("div", "way-head");
 const best = options[0];
 const price = best ? perPerson(best.fareEstimate && best.fareEstimate.label) : travel && travel.grab ? perPerson(travel.grab.shared) : null;
 head.append(el("strong", "way-big", options.length ? (options.length === 1 ? "1 ride going" : `${options.length} rides going`) : "Share a ride"));
 if (price) head.append(el("span", "way-sub", `about ${price} each · estimate`));
 p.append(head);
 if (mine) {
  const m = el("p", "way-note");
  m.append(`You're already in the ride to ${mine.destinationArea}, ${departureLabel(mine)}. `, smallButton("Open its chat", () => openChat(mine), "link-btn"));
  p.append(m);
  const go = el("div", "way-go-row");
  go.append(startTripButton("carpool", travel, travelTarget(travel, req), req, "button way-go", () => ({ mine })));
  p.append(go);
 }
 if (options.length) {
  const list = el("div", "ride-list");
  options.forEach(g => list.append(rideCard(g, { why: true })));
  p.append(list);
 } else if (!mine) {
  p.append(el("p", "way-note", travel && travel.dropoff
   ? "No ride there around then yet. Start one: anyone going within a short walk of this place gets matched to it."
   : "No ride there around then yet. Start one and others heading the same way can join."));
 }
 const row = el("div", "way-go-row");
 const start = el("button", "button" + (options.length || mine ? " outline" : " way-go"), "Start a ride"); start.type = "button";
 start.addEventListener("click", () => { showView("rides"); openRideSheet({ destinationArea: req.destinationArea, departureDateTime: req.departureDateTime, restaurantId: req.restaurantId, restaurantName: req.restaurantName }, true); });
 const all = el("button", "button quiet", "See all rides there"); all.type = "button";
 all.addEventListener("click", () => findRidesFor(req.destinationArea, req.departureDateTime, req.flexMinutes));
 if (!mine) row.append(start);
 row.append(all);
 p.append(row);
 // backups, cheapest first, then Grab on your own
 const others = el("div", "way-others");
 const sapu = el("span", "way-store");
 sapu.append(el("strong", null, "SAPU"), el("span", "muted", "Community rides, usually cheaper"), el("span", "way-store-links"));
 sapu.lastChild.append(extLink("Open SAPU", SAPU_URL, "way-chip"));
 const d2u = el("span", "way-store");
 d2u.append(el("strong", null, "Drive2U@UM"), el("span", "muted", "Telegram ride group"), el("span", "way-store-links"));
 d2u.lastChild.append(extLink("Open Telegram", DRIVE2U_URL, "way-chip"));
 const grab = el("span", "way-store");
 grab.append(el("strong", null, "Grab"), el("span", "muted", travel && travel.grab ? `Alone: ${perPerson(travel.grab.alone) || "price in app"} (estimate)` : "On your own"), el("span", "way-store-links"));
 const os = phoneOS();
 if (os) {
  const b = el("button", "way-chip", "Open Grab"); b.type = "button";
  b.addEventListener("click", () => openAppOr(TRAVEL_APPS.grab.scheme, TRAVEL_APPS.grab[os]));
  grab.lastChild.append(b);
 } else grab.lastChild.append(extLink("App Store", TRAVEL_APPS.grab.ios, "way-chip"), extLink("Google Play", TRAVEL_APPS.grab.android, "way-chip"));
 others.append(sapu, d2u, grab);
 p.append(el("p", "way-step-label", "No luck? Other ways to share"), others);
 return p;
}

/** The whole result: summary · map · tabs. options = rides the server matched; mine = my ride there, if any. */
let wayCards = 0; // each trip card gets its own ids (Plan and restaurant Details can both show one)
function renderTravel(box, r, req, options, mine) {
 const uid = "way" + (++wayCards);
 const travel = r.travel || null;
 const target = travelTarget(travel, req);
 const card = el("section", "way-card");
 card.setAttribute("aria-label", "Ways to get there");

 const top = el("header", "way-top");
 const title = el("div", "way-title");
 title.append(el("h3", null, target.name.replace(/, .*$/, "")),
  el("p", "way-sub", `${relativeLabel(r.departureDateTime || req.departureDateTime)}${req.flexMinutes ? ` · ± ${flexWords(req.flexMinutes)}` : ""} · from ${req.origin}`));
 top.append(title);
 card.append(top);

 const mapWrap = el("div", "way-map-wrap");
 const mapBox = el("div", "way-map");
 mapBox.setAttribute("role", "img");
 mapBox.setAttribute("aria-label", `Map: UM to ${target.name}${travel && travel.transit && travel.transit.stationName ? ", via " + travel.transit.stationName : ""}`);
 mapWrap.append(mapBox, mapTools(mapWrap));
 card.append(mapWrap);

 const tabs = el("div", "way-tabs");
 tabs.setAttribute("role", "tablist");
 tabs.setAttribute("aria-label", "How to get there");
 const t = travel && travel.transit, d = travel && travel.drive;
 const bestPrice = options[0] ? perPerson(options[0].fareEstimate && options[0].fareEstimate.label) : travel && travel.grab ? perPerson(travel.grab.shared) : null;
 const defs = [
  { id: "carpool", label: "Carpool", meta: options.length ? `${options.length} going` : bestPrice ? `${bestPrice} each` : "Start one", panel: () => carpoolPanel(options, mine, req, travel) },
  { id: "transit", label: "Public transport", meta: optionOf(travel, 0) ? `${walkOnly(optionOf(travel, 0)) ? "walk " : ""}~${optionOf(travel, 0).minutesTypical} min`
   : travel && travel.routes && travel.routes.options && !travel.routes.options.length ? "None now" // looked, found nothing
   : t && t.minutesHigh ? `~${range(t.minutesLow, t.minutesHigh)} min` : "Bus · train", panel: () => transitPanel(travel, req, target) },
  { id: "drive", label: "Drive", meta: d ? `~${range(d.minutesLow, d.minutesHigh)} min${d.traffic === "live" ? " now" : ""}` : "Waze", panel: () => drivePanel(travel, target, req) },
  { id: "bike", label: "Bike", meta: travel && travel.cycle ? `~${travel.cycle.minutes} min` : "Cycle · motor", panel: () => bikePanel(travel, target, req) }
 ];
 const body = el("div", "way-body");
 let shown = null; // the tab on show, so the map can be redrawn the same way
 const buttons = defs.map(def => {
  const b = el("button", "way-tab");
  b.type = "button"; b.id = `${uid}-tab-${def.id}`;
  b.setAttribute("role", "tab");
  b.setAttribute("aria-controls", `${uid}-panel`);
  b.append(el("span", "way-tab-label", def.label), el("span", "way-tab-meta", def.meta));
  if (def.id === "carpool" && options.length) b.classList.add("has-rides"); // rides are going: a dot on the tab
  b.addEventListener("click", () => select(def.id, true));
  return b;
 });
 function select(id, focus) {
  defs.forEach((def, i) => {
   const on = def.id === id;
   buttons[i].setAttribute("aria-selected", on ? "true" : "false");
   buttons[i].tabIndex = on ? 0 : -1;
   if (on) {
    const panel = def.panel();
    panel.id = `${uid}-panel`;
    panel.setAttribute("role", "tabpanel");
    panel.setAttribute("aria-labelledby", buttons[i].id);
    body.replaceChildren(panel);
    shown = def.id;
    showRoute(def.id, 0);
    if (focus) buttons[i].focus();
   }
  });
 }
 tabs.addEventListener("keydown", e => { // arrow keys move between tabs
  const i = buttons.indexOf(document.activeElement);
  if (i < 0 || !["ArrowLeft", "ArrowRight", "Home", "End"].includes(e.key)) return;
  e.preventDefault();
  const n = e.key === "Home" ? 0 : e.key === "End" ? buttons.length - 1 : (i + (e.key === "ArrowRight" ? 1 : -1) + buttons.length) % buttons.length;
  select(defs[n].id, true);
 });
 tabs.append(...buttons);
 card.append(tabs, body);
 const dr = travel && travel.drive;
 card.append(el("p", "way-foot", dr && dr.traffic
  ? "Routes follow real roads. Drive times include TomTom traffic; train times come from the Rapid KL timetable; prices are estimates."
  : dr && dr.roadData
   ? "Routes follow real roads. Drive times are estimates without live traffic; train times come from the Rapid KL timetable. The apps show live times."
   : "Times and prices are estimates from our data. The apps above show live times."));
 box.append(card);
 // a ride to the same place first; otherwise public transport (the student's order)
 mapReq = req;
 drawTripMap(mapBox, travel);
 if (mapBox.hidden) mapWrap.hidden = true;
 select(options.length || mine ? "carpool" : "transit", false);
 // One live map at a time (restaurant Details is a modal over Plan): this puts this card's map back afterwards.
 card._redrawMap = () => { if (!card.isConnected) return; mapReq = req; drawTripMap(mapBox, travel); if (!mapBox.hidden) showRoute(shown, 0); };
 return card;
}
