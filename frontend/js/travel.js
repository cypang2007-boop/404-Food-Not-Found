// travel.js — the Plan result: map + three ways there (Carpool · Public transport · Drive), Moovit-style.
// The numbers are estimates from the server (TravelPlanner). Live times and tracking are handed to the app the
// student prefers, in their order: UM bus (UM Touch) > Moovit > Lugo > Google Maps; Waze > Google Maps;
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
function travelTarget(travel, req) {
 const to = travel && travel.to;
 const name = req.restaurantName || (to && to.name) || req.destinationArea;
 return to ? { name, lat: to.lat, lon: to.lon, hasPoint: true } : { name: `${name}, ${req.destinationArea}`, hasPoint: false };
}

const travelLinks = {
 moovitApp(t, iso) {
  const q = new URLSearchParams({ dest_name: t.name, auto_run: "false", partner_id: "food404" });
  if (t.hasPoint) { q.set("dest_lat", coord(t.lat)); q.set("dest_lon", coord(t.lon)); }
  if (iso) q.set("date", `${iso}:00+08:00`);
  return "moovit://directions?" + q.toString();
 },
 moovitWeb(t) {
  const q = new URLSearchParams({ to: t.name, metroId: MOOVIT_KL_METRO, lang: "en" });
  if (t.hasPoint) q.set("tll", `${coord(t.lat)}_${coord(t.lon)}`);
  return "https://moovit.com/?" + q.toString();
 },
 googleMaps(t, mode) {
  const dest = t.hasPoint ? `${coord(t.lat)},${coord(t.lon)}` : t.name;
  return `https://www.google.com/maps/dir/?api=1&destination=${encodeURIComponent(dest)}&travelmode=${mode}`;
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

function drawTripMap(box, travel) {
 if (tripMap) { tripMap.remove(); tripMap = null; }
 if (typeof L === "undefined" || !travel || !travel.from || !travel.to) { box.hidden = true; return; }
 box.hidden = false;
 const from = [travel.from.lat, travel.from.lon], to = [travel.to.lat, travel.to.lon];
 tripMap = L.map(box, { zoomControl: false, attributionControl: true, scrollWheelZoom: false, tap: false });
 L.control.zoom({ position: "bottomright" }).addTo(tripMap);
 L.tileLayer(TILE_URL, {
  maxZoom: 19,
  attribution: '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors'
 }).addTo(tripMap);
 const pts = [from, to];
 const t = travel.transit;
 const line = t && t.lineColor ? t.lineColor : "#3F5D78";
 if (t && t.stationLat != null) {
  const st = [t.stationLat, t.stationLon];
  pts.push(st);
  L.polyline([from, st], { color: line, weight: 5, opacity: .85, dashArray: "1 9", lineCap: "round" }).addTo(tripMap);
  L.polyline([st, to], { color: isDark() ? "#E8E2D6" : "#1A1816", weight: 3, opacity: .7, dashArray: "2 7", lineCap: "round" }).addTo(tripMap);
  L.circleMarker(st, { radius: 7, color: "#fff", weight: 3, fillColor: line, fillOpacity: 1 })
   .bindTooltip(`${t.stationName} · ${t.lineName}`, { direction: "top", offset: [0, -6] }).addTo(tripMap);
 } else {
  L.polyline([from, to], { color: line, weight: 4, opacity: .6, dashArray: "1 9", lineCap: "round" }).addTo(tripMap);
 }
 if (travel.dropoff) {
  L.circle([travel.dropoff.lat, travel.dropoff.lon], { radius: 300, color: "#A8834F", weight: 1.5, fillColor: "#A8834F", fillOpacity: .12, dashArray: "4 4" })
   .bindTooltip("Shared drop-off: places within about a 300 m walk", { sticky: true }).addTo(tripMap);
 }
 L.marker(from, { icon: pin("from", "UM"), keyboard: false }).bindTooltip(travel.from.name, { direction: "top", offset: [0, -30] }).addTo(tripMap);
 L.marker(to, { icon: pin("to", "🍽"), keyboard: false }).bindTooltip(travel.to.name, { direction: "top", offset: [0, -30] }).addTo(tripMap);
 tripMap.fitBounds(L.latLngBounds(pts), { padding: [36, 36], maxZoom: 16 });
 setTimeout(() => tripMap && tripMap.invalidateSize(), 60); // the panel may have just been laid out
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

function transitPanel(travel, req, target) {
 const p = el("div", "way-panel");
 const t = travel && travel.transit;
 const head = el("div", "way-head");
 if (t && t.minutesHigh > 0) {
  head.append(el("strong", "way-big", `~${range(t.minutesLow, t.minutesHigh)} min`));
  head.append(el("span", "way-sub", [t.fare ? `${t.fare.replace(/–RM/, "–")} fare` : null, "estimate"].filter(Boolean).join(" · ")));
 } else head.append(el("strong", "way-big", "Train or bus"));
 p.append(head);
 if (t && t.legs && t.legs.length) p.append(legStrip(t.legs));
 if (t && t.stationName) p.append(el("p", "way-note", `Nearest station to ${target.name}: ${t.stationName} (${t.lineName}), about ${t.walkMeters} m to walk.`));
 else if (t && t.steps && t.steps.length) {
  const ol = el("ol", "way-steps");
  t.steps.filter(s => !/^Estimated total|Google Maps/i.test(s)).slice(0, 3).forEach(s => ol.append(el("li", null, s)));
  p.append(ol);
 }
 // 1. UM bus (UM Touch) · 2. Moovit (the trip, ready) · 3. Lugo · 4. Google Maps
 const go = el("button", "button way-go", "Go with Moovit"); go.type = "button";
 go.addEventListener("click", () => {
  if (phoneOS()) openAppOr(travelLinks.moovitApp(target, req.departureDateTime), travelLinks.moovitWeb(target));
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
 gm.lastChild.append(extLink("Open route", travelLinks.googleMaps(target, "transit"), "way-chip", "Public transport route in Google Maps"));
 others.append(gm);
 p.append(el("p", "way-step-label", "1. Check the UM bus"), others.firstChild);
 p.append(el("p", "way-step-label", "2. Follow the whole trip"), goRow);
 p.append(el("p", "way-step-label", "Or use"), others);
 return p;
}

function drivePanel(travel, target) {
 const p = el("div", "way-panel");
 const d = travel && travel.drive;
 const head = el("div", "way-head");
 if (d) {
  head.append(el("strong", "way-big", `~${range(d.minutesLow, d.minutesHigh)} min`));
  head.append(el("span", "way-sub", `${d.roadKm} km${d.rushHour ? " · rush hour" : ""} · estimate`));
 } else head.append(el("strong", "way-big", "Drive yourself"));
 p.append(head);
 const row = el("div", "way-go-row");
 row.append(extLink("Navigate with Waze", travelLinks.waze(target), "button way-go", `Navigate to ${target.name} with Waze`),
  extLink("Google Maps", travelLinks.googleMaps(target, "driving"), "button outline", `Drive to ${target.name} with Google Maps`));
 p.append(row);
 if (travel && travel.dropoff) p.append(el("p", "way-note", "Parking is up to you: the shaded circle on the map marks places within a short walk."));
 return p;
}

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
function renderTravel(box, r, req, options, mine) {
 const travel = r.travel || null;
 const target = travelTarget(travel, req);
 const card = el("section", "way-card");
 card.setAttribute("aria-label", "Ways to get there");

 const top = el("header", "way-top");
 const title = el("div", "way-title");
 title.append(el("h3", null, target.name.replace(/, .*$/, "")),
  el("p", "way-sub", `${relativeLabel(r.departureDateTime || req.departureDateTime)}${req.flexMinutes ? ` · give or take ${flexWords(req.flexMinutes)}` : ""} · from ${req.origin}`));
 top.append(title);
 card.append(top);

 const mapBox = el("div", "way-map");
 mapBox.setAttribute("role", "img");
 mapBox.setAttribute("aria-label", `Map: UM to ${target.name}${travel && travel.transit && travel.transit.stationName ? ", via " + travel.transit.stationName : ""}`);
 card.append(mapBox);

 const tabs = el("div", "way-tabs");
 tabs.setAttribute("role", "tablist");
 tabs.setAttribute("aria-label", "How to get there");
 const t = travel && travel.transit, d = travel && travel.drive;
 const bestPrice = options[0] ? perPerson(options[0].fareEstimate && options[0].fareEstimate.label) : travel && travel.grab ? perPerson(travel.grab.shared) : null;
 const defs = [
  { id: "carpool", label: "Carpool", meta: options.length ? `${options.length} going` : bestPrice ? `${bestPrice} each` : "Start one", panel: () => carpoolPanel(options, mine, req, travel) },
  { id: "transit", label: "Public transport", meta: t && t.minutesHigh ? `~${range(t.minutesLow, t.minutesHigh)} min` : "Bus · train", panel: () => transitPanel(travel, req, target) },
  { id: "drive", label: "Drive", meta: d ? `~${range(d.minutesLow, d.minutesHigh)} min` : "Waze", panel: () => drivePanel(travel, target) }
 ];
 const body = el("div", "way-body");
 const buttons = defs.map(def => {
  const b = el("button", "way-tab");
  b.type = "button"; b.id = "way-tab-" + def.id;
  b.setAttribute("role", "tab");
  b.setAttribute("aria-controls", "way-panel");
  b.append(el("span", "way-tab-label", def.label), el("span", "way-tab-meta", def.meta));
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
    panel.id = "way-panel";
    panel.setAttribute("role", "tabpanel");
    panel.setAttribute("aria-labelledby", buttons[i].id);
    body.replaceChildren(panel);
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
 card.append(el("p", "way-foot", "Times and prices are estimates from our data. The apps above show live times."));
 box.append(card);
 // a ride to the same place first; otherwise public transport (the student's order)
 select(options.length || mine ? "carpool" : "transit", false);
 drawTripMap(mapBox, travel);
}
