// travel.js — the Plan result: map + four ways there (Carpool · Public transport · Drive · Bike), Moovit-style.
// From the server (TravelPlanner): train frequencies from the Rapid KL timetable, drive times with TomTom traffic
// when a key is set, otherwise estimates. Live times and tracking are handed to the app the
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
let routeLayer = null, mapTravel = null;

function drawTripMap(box, travel) {
 if (tripMap) { tripMap.remove(); tripMap = null; routeLayer = null; }
 mapTravel = travel;
 if (typeof L === "undefined" || !travel || !travel.from || !travel.to) { box.hidden = true; return; }
 box.hidden = false;
 const from = [travel.from.lat, travel.from.lon], to = [travel.to.lat, travel.to.lon];
 tripMap = L.map(box, { zoomControl: false, attributionControl: true, scrollWheelZoom: false, tap: false });
 L.control.zoom({ position: "bottomright" }).addTo(tripMap);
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
 } else if (mode === "transit" && t && t.paths && t.paths.length) {
  t.paths.forEach(path => {
   const pts = latlngs(path.lats, path.lons);
   if (path.kind === "walk") routeLine(routeLayer, pts, isDark() ? "#E8E2D6" : "#3C4043", { dashed: true, weight: 5, tip: `Walk ${t.walkMeters} m` });
   else routeLine(routeLayer, pts, path.kind === "bus" ? BUS_GREEN : path.color, { weight: path.kind === "rail" ? 7 : 5,
    tip: path.kind === "bus" ? "UM bus (follows the roads)" : t.lineName });
   pts.forEach(p => bounds.extend(p));
  });
 } else { // no road data: a light dashed hint, never pretending to be the route
  const mid = t && t.stationLat != null ? [[t.stationLat, t.stationLon]] : [];
  routeLine(routeLayer, [from, ...mid, to], isDark() ? "#8AB4F8" : "#3F5D78", { dashed: true, weight: 5,
   tip: "Direction only; Moovit shows the real bus route" });
  mid.forEach(p => bounds.extend(p));
 }
 if (mode === "transit" && t && t.stationLat != null) {
  L.circleMarker([t.stationLat, t.stationLon], { radius: 7, color: "#fff", weight: 3, fillColor: t.lineColor || "#3F5D78", fillOpacity: 1 })
   .bindTooltip(tipText(`${t.stationName} · ${t.lineName}`), { direction: "top", offset: [0, -6] }).addTo(routeLayer);
  bounds.extend([t.stationLat, t.stationLon]);
 }
 tripMap.fitBounds(bounds, { padding: [34, 34], maxZoom: 16 });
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
 if (t && t.train) p.append(trainCard(t.train));
 if (t && t.stationName) p.append(el("p", "way-note", `Nearest station to ${target.name}: ${t.stationName} (${t.lineName}), about ${t.walkMeters} m to walk.`));
 else if (t && t.steps && t.steps.length) {
  const ol = el("ol", "way-steps");
  t.steps.filter(s => !/^Estimated total|Google Maps/i.test(s)).slice(0, 3).forEach(s => ol.append(el("li", null, s)));
  p.append(ol);
 }
 // 1. UM bus (UM Touch) · 2. Moovit (the trip, ready) · 3. Lugo · 4. Google Maps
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
 return p;
}

function drivePanel(travel, target) {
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
    showRoute("drive", i);
   });
   return b;
  });
  list.append(...buttons);
  p.append(list);
 }
 const row = el("div", "way-go-row");
 row.append(extLink("Navigate with Waze", travelLinks.waze(target), "button way-go", `Navigate to ${target.name} with Waze`),
  extLink("Google Maps", travelLinks.googleMaps(target, "driving", travelOrigin(travel)), "button outline", `Drive to ${target.name} with Google Maps`));
 p.append(row);
 if (d && !d.traffic && d.roadData) p.append(el("p", "way-note", "No live traffic here yet: times are the road time widened for traffic. Waze shows live traffic."));
 if (travel && travel.dropoff) p.append(el("p", "way-note", "Parking is up to you: the shaded circle on the map marks places within a short walk."));
 return p;
}

/** Bike tab: cycling (its own route) and motorbike (the driving roads). */
function bikePanel(travel, target) {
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
 cyc.lastChild.append(extLink("Google Maps", travelLinks.googleMaps(target, "bicycling", travelOrigin(travel)), "way-chip", `Cycle to ${target.name} with Google Maps`));
 const moto = el("span", "way-store");
 moto.append(el("strong", null, "Motorbike"), el("span", "muted", d ? `Same roads as a car: ${d.roadKm} km, about ${range(d.minutesLow, d.minutesHigh)} min${d.traffic ? " in traffic" : ""}` : "Same roads as a car"),
  el("span", "way-store-links"));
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
  { id: "drive", label: "Drive", meta: d ? `~${range(d.minutesLow, d.minutesHigh)} min${d.traffic === "live" ? " now" : ""}` : "Waze", panel: () => drivePanel(travel, target) },
  { id: "bike", label: "Bike", meta: travel && travel.cycle ? `~${travel.cycle.minutes} min` : "Cycle · motor", panel: () => bikePanel(travel, target) }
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
 drawTripMap(mapBox, travel);
 select(options.length || mine ? "carpool" : "transit", false);
}
