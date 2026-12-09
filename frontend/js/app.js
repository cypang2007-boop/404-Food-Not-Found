// app.js — Food Discovery, Student Reviews, Public Transport Guidance, and Dynamic Hero.
"use strict";

let foodAutoLoaded = false;
const FOOD_PAGE_SIZE = 24;

// Starts as soon as the page's code is ready (all deferred scripts ran), not after every image and font ("load"):
// the restaurant list is the first thing people wait for.
document.addEventListener("DOMContentLoaded", () => {
 const embedded = document.documentElement.dataset.embedded;
 if (embedded === "account" && !currentUser() && !authPanelOpen()) openAuthPanel();
 if (embedded === "assistant" && document.getElementById("assistant-toggle").getAttribute("aria-expanded") !== "true") document.getElementById("assistant-toggle").click();
 if (typeof viewIsVisible === "function" && viewIsVisible("food")) ensureFoodLoaded();
});

document.addEventListener("fnf:view", e => {
 if (e.detail && e.detail.view === "food") ensureFoodLoaded();
});

function ensureFoodLoaded() {
 if (foodAutoLoaded) return;
 foodAutoLoaded = true;
 if (typeof restoreFoodFilters === "function") restoreFoodFilters(); // after a reload: the same search as before
 runRestaurantSearch();
}

// Live cuisine tags from the dataset replace the static suggestions when the backend answers.
api("/restaurants/cuisines").then(cuisines => {
 if (!Array.isArray(cuisines) || !cuisines.length) return;
 $("cuisine-list").replaceChildren(...cuisines.map(tag => {
  const option = document.createElement("option");
  option.value = tag;
  return option;
 }));
}).catch(() => { /* The static suggestions stay; typed cuisines still work. */ });

function collectFoodFilters() {
 return {
  keyword: $("name-search")?.value.trim() || null, // name search: matches name, address, cuisine and area
  cuisine: $("cuisine")?.value.trim() || null,
  area: $("area-filter")?.value.trim() || null,
  minBudget: $("budget-min")?.value ? Number($("budget-min").value) : null,
  maxBudget: $("budget")?.value ? Number($("budget").value) : null,
  minimumRating: $("rating")?.value ? Number($("rating").value) : null,
  radiusKm: $("radius")?.value ? Number($("radius").value) : null, // empty = every spot in the dataset
  halalOnly: $("halal-only")?.checked || null
 };
}

let foodSearchSeq = 0;
function setFoodSearchType(type) {
 const isMall = type === "mall";
 $("food-search-type").value = type;
 $("search-form").hidden = isMall;
 $("food-filters-title").textContent = isMall ? "Malls within about 5 km of UM" : "Filter off-campus spots near UM";
 $("name-search-label").textContent = isMall ? "Search malls by name" : "Search restaurants by name";
 $("name-search").placeholder = isMall ? "Search malls by name or area" : "Search restaurants by name, e.g. Nasi Kandar";
}
setFoodSearchType($("food-search-type").value);
$("food-search-type").addEventListener("change", e => {
 setFoodSearchType(e.target.value);
 $("restaurant-results").replaceChildren();
 runRestaurantSearch();
});
async function runRestaurantSearch(extraQuery) {
 const seq = ++foodSearchSeq; // typing fires several searches: only the newest one may draw
 if (typeof rememberFoodFilters === "function") rememberFoodFilters();
 if ($("food-search-type").value === "mall") {
  await showMallResults($("name-search").value, () => seq === foodSearchSeq);
  return;
 }
 const btn = $("search-form")?.querySelector('button[type="submit"]');
 await withBusy(btn?.disabled ? null : btn, "Searching…", async () => {
  say($("search-status"), "Searching off-campus spots near UM…");
  const body = collectFoodFilters();
  if (extraQuery) body.query = extraQuery;
  try {
   const res = await api("/restaurants/search", { method: "POST", body }) || {};
   if (seq !== foodSearchSeq) return;
   const exact = Array.isArray(res.exactMatches) ? res.exactMatches : [];
   const near = [].concat(Array.isArray(res.closeMatches) ? res.closeMatches : [],
    Array.isArray(res.alternatives) ? res.alternatives : []);
   const relaxed = exact.length === 0 && near.length > 0;
   const list = exact.map(r => ({ r, alt: false })).concat(near.map(r => ({ r, alt: true })));
   const box = $("restaurant-results");
   box.replaceChildren();
   if (list.length === 0) {
    const empty = el("div", "list-empty");
    empty.append(el("p", null, body.keyword ? `No restaurant called "${body.keyword}" with these filters. Check the spelling, or reset the filters.`
     : "No restaurants matched. Try a broader search or reset your filters."));
    const reset = el("button", "button small outline", "Reset filters");
    reset.type = "button";
    reset.addEventListener("click", resetFoodFilters);
    empty.append(reset);
    box.append(empty);
    say($("search-status"), "0 matches.");
    return;
   }
   if (relaxed) {
    const notice = el("div", "ai-banner ai-fallback food-relaxed-banner");
    notice.append(el("strong", null, "Closest alternatives"), el("span", null, "Nothing matched every filter. Each card says what differs."));
    box.append(notice);
   }
   const more = el("button", "button outline food-more", "Show more");
   more.type = "button";
   let shown = 0;
   const renderNext = () => {
    more.remove();
    const batch = document.createDocumentFragment();
    for (const item of list.slice(shown, shown + FOOD_PAGE_SIZE)) {
     rememberRestaurant(item.r);
     batch.append(restaurantCard(item.r, item.alt));
    }
    shown += FOOD_PAGE_SIZE;
    const added = [...batch.querySelectorAll(".restaurant-card[data-rid]")];
    box.append(batch);
    fillCardFacts(added);
    if (shown < list.length) {
     more.textContent = `Show more (${list.length - shown} left)`;
     box.append(more);
    }
   };
   more.addEventListener("click", renderNext);
   renderNext();
   say($("search-status"), relaxed
    ? `Showing ${list.length} alternative spot(s). Exact filters didn't match — check each card's price and rating.`
    : `Found ${exact.length} off-campus restaurant(s)${body.keyword ? ` matching "${body.keyword}"` : ""} ${body.radiusKm ? `within ${body.radiusKm} km of UM` : "near UM"}`
      + (list.length > exact.length ? `, plus ${list.length - exact.length} near miss(es).` : "."));
  } catch (err) {
   say($("search-status"), `Couldn't load restaurants: ${err.message}`, "error");
  }
 });
}

function resetFoodFilters() {
 $("search-form").reset();
 if ($("name-search")) $("name-search").value = "";
 if ($("craving-input")) $("craving-input").value = "";
 if ($("radius")) $("radius").value = "";
 runRestaurantSearch();
}

$("search-form").addEventListener("submit", e => {
 e.preventDefault();
 foodAutoLoaded = true;
 runRestaurantSearch();
});

// search by name as you type (a short pause first), Enter searches at once, clearing shows everything again
if ($("name-search")) {
 let nameTimer = 0;
 const nameSearchNow = () => { clearTimeout(nameTimer); foodAutoLoaded = true; runRestaurantSearch(); };
 $("name-search").addEventListener("input", () => {
  clearTimeout(nameTimer);
  const v = $("name-search").value.trim();
  if (v.length === 1) return; // one letter matches almost everything
  nameTimer = setTimeout(nameSearchNow, 300);
 });
 $("name-search").addEventListener("keydown", e => { if (e.key === "Enter") { e.preventDefault(); nameSearchNow(); } });
}

if ($("search-reset-btn")) {
 $("search-reset-btn").addEventListener("click", resetFoodFilters);
}

const DEMO_RESTAURANT_PRESENTATION = Object.freeze({
 D01: { photo: "1547592180-85f173990554", hours: "Daily · 07:00–15:00", review: "Fragrant rice with sambal that brings a gentle heat." },
 D02: { photo: "1562565652-a0d8f0c59eb4", hours: "Daily · 08:00–16:00", review: "A hearty bowl with tangy gravy and generous noodles." },
 D03: { photo: "1555939594-58d7cb561ad1", hours: "Daily · 11:00–22:00", review: "Bright herbs and a sweet-sour balance make this an easy group pick." },
 D04: { photo: "1540189549336-e6e99c3679fe", hours: "Daily · 11:00–22:00", review: "A fresh, lively salad with a chilli kick." },
 D05: { photo: "1579871494447-9811cf80d66c", hours: "Daily · 11:00–21:30", review: "Sushi sets make this a quick lunch option." },
 D06: { photo: "1569718212165-3a8278d5f624", hours: "Daily · 11:00–22:00", review: "A warm, filling bowl with rich broth and springy noodles." },
 D07: { photo: "1555939594-58d7cb561ad1", hours: "Daily · 12:00–23:00", review: "Grill-at-the-table portions are easy to share." },
 D08: { photo: "1546069901-ba9599a7e63c", hours: "Daily · 11:30–22:00", review: "A hot plate and a few sides make a filling meal." },
 D09: { photo: "1565557623262-b51c2513a641", hours: "Daily · 11:00–15:30, 17:30–22:00", review: "A generous leaf-meal plate with warming spices." },
 D10: { photo: "1546833999-b9f581a1996d", hours: "Daily · 10:00–22:00", review: "A hearty, spice-forward rice meal." },
 D11: { photo: "1547592180-85f173990554", hours: "Open 24 hours", review: "A late-night stop for familiar mamak-style comfort." },
 D12: { photo: "1565299624946-b28f40a0ae38", hours: "Daily · 11:00–22:00", review: "A hearty grill-style meal with a classic side." },
 D13: { photo: "1529042410759-befb1204b468", hours: "Daily · 16:00–23:00", review: "A stacked burger makes an easy casual dinner." },
 D14: { photo: "1555126634-323283e090fa", hours: "Daily · 11:00–22:00", review: "A light broth with herbs makes a comforting noodle bowl." },
 D15: { photo: "1559847844-5315695dadae", hours: "Daily · 10:00–21:00", review: "Roast chicken with rice is a satisfying, no-fuss meal." }
});

function isDemoRestaurant(r) {
 return /^D\d{2}$/i.test(String(r.id || r.restaurantId || "")) || /\(DEMO\)/i.test(r.name || "");
}

function distanceFromUmText(r) {
 const lat = Number(r.latitude), lon = Number(r.longitude);
 if (!Number.isFinite(lat) || !Number.isFinite(lon) || (lat === 0 && lon === 0)) return null;
 const toRad = deg => (deg * Math.PI) / 180;
 const dLat = toRad(lat - 3.1209), dLon = toRad(lon - 101.6538);
 const a = Math.sin(dLat / 2) ** 2 + Math.cos(toRad(3.1209)) * Math.cos(toRad(lat)) * Math.sin(dLon / 2) ** 2;
 const km = 6371 * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
 return `${km.toFixed(1)} km from UM`;
}

function priceRangeText(r) {
 const lo = Number(r.minPriceRM), hi = Number(r.maxPriceRM);
 if (r.minPriceRM == null || r.maxPriceRM == null || !Number.isFinite(lo) || !Number.isFinite(hi)) return null;
 const rm = n => Number.isInteger(n) ? String(n) : n.toFixed(2); // money: RM 8.40, never RM 8.4
 return (lo === 0 ? `Up to RM ${rm(hi)}` : `RM ${rm(lo)}–${rm(hi)}`) + (r.priceMatchType === "CHAIN_ESTIMATE" ? " (chain estimate)" : "");
}

function restaurantFact(label, value, kind) {
 const fact = el("div", "restaurant-fact" + (kind ? " fact-" + kind : ""));
 fact.append(el("dt", null, label), el("dd", null, value));
 return fact;
}

function restaurantPhoto(r, isDemo, demoInfo) {
 const frame = el("figure", "restaurant-photo");
 const src = safeUrl(r.photoUrl || r.imageUrl) || (demoInfo ? safeUrl(`https://images.unsplash.com/photo-${demoInfo.photo}?auto=format&fit=crop&w=720&q=80`) : null);
 // No photo: the plate pattern alone. We never announce what's missing.
 const fallback = el("span", "restaurant-photo-fallback");
 fallback.setAttribute("aria-hidden", "true");
 fallback.hidden = !!src;
 frame.append(fallback);
 if (src) {
  const image = document.createElement("img");
  image.loading = "lazy";
  image.decoding = "async";
  image.referrerPolicy = "no-referrer";
  image.alt = isDemo ? `Illustrative ${r.cuisine || "food"} photo; not a photo of this restaurant` : r.photoAlt || `Photo of ${r.name || "restaurant"}`;
  image.src = src;
  const credit = !isDemo && r.photoAttribution ? el("figcaption", "restaurant-photo-credit", r.photoAttribution) : null;
  image.addEventListener("error", () => { image.hidden = true; fallback.hidden = false; if (credit) credit.hidden = true; }, { once: true });
  frame.prepend(image);
  if (credit) frame.append(credit);
 }
 if (isDemo) {
  const badge = el("span", "restaurant-photo-badge", "Illustrative");
  badge.setAttribute("aria-hidden", "true");
  frame.append(badge);
 } else if (!src) watchGooglePhoto(frame, r);
 return frame;
}

/** Our own price text (evidence range, or the demo's typical dish), or null when we have none. */
function ourPrice(r, isDemo) {
 return priceRangeText(r) || r.priceRange || (r.priceLevel != null && Number.isFinite(Number(r.priceLevel)) && Number(r.priceLevel) > 0
  ? `RM ${Number(r.priceLevel).toLocaleString("en-MY", { maximumFractionDigits: 1 })}` : null);
}

function halalBadge(r) {
 if (r.halal !== "HALAL" && r.halal !== "NOT_HALAL") return null;
 const isHalal = r.halal === "HALAL";
 const osmBasis = !r.halalBasis || r.halalBasis === "OSM_TAG";
 let label = isHalal ? "Halal (OSM tag)" : "Not halal (OSM tag)";
 if (r.halalBasis) {
  if (!isHalal || r.halalBasis === "NON_HALAL" || r.halalBasis === "NOT_HALAL") label = "Not halal";
  else if (r.halalBasis === "CERTIFIED") label = "Halal (certified)";
  else if (r.halalBasis === "INDICATED") label = "Halal (indicated)";
 }
 const tag = el("span", "badge halal-badge" + (isHalal ? " is-halal" : " is-not-halal"), label);
 if (osmBasis) tag.title = "Tagged by OpenStreetMap contributors. Not a JAKIM certificate: check at the shop.";
 else if (r.halalBasis === "INDICATED") tag.title = "Halal evidence is available. Certification is unconfirmed.";
 return tag;
}

// OpenStreetMap opening hours use two-letter days ("Mo-Su", "PH"). Show them the way people write them: Mon-Sun.
const HOURS_DAY_NAMES = { Mo: "Mon", Tu: "Tue", We: "Wed", Th: "Thu", Fr: "Fri", Sa: "Sat", Su: "Sun", PH: "Public holidays" };
function prettyHours(text) {
 return String(text || "")
  .replace(/\\s/g, "; ").replace(/\\n/g, "; ") // stored escapes for ";" and a line break
  .replace(/\b(Mo|Tu|We|Th|Fr|Sa|Su|PH)\b/g, d => HOURS_DAY_NAMES[d])
  .replace(/\boff\b/gi, "closed")
  .replace(/\s*;\s*/g, "; ")
  .trim();
}

// "Open now · until 10 pm" from OpenStreetMap opening_hours (common forms: "Mo-Fr 08:00-22:00; Sa off", "24/7").
// Anything we can't read for certain returns null, and the card shows the hours as written instead.
const OSM_DAY_INDEX = { Su: 0, Mo: 1, Tu: 2, We: 3, Th: 4, Fr: 5, Sa: 6 };
function hoursByDay(raw) {
 const text = String(raw || "").replace(/\\s/g, ";").replace(/\\n/g, ";")
  .replace(/[–—]/g, "-").replace(/,\s*PH\b/g, "").replace(/\bPH\s*,\s*/g, "").trim(); // "12:00–15:00", "Mo-Su,PH 10:00-22:00"
 if (!text) return null;
 if (/^24\/7$/.test(text)) return Array.from({ length: 7 }, () => [[0, 1440]]);
 const week = Array.from({ length: 7 }, () => undefined);
 for (const ruleRaw of text.split(";")) {
  const rule = ruleRaw.trim();
  if (!rule || /^PH\b/.test(rule)) continue; // public holidays: not today's question
  const m = rule.match(/^((?:(?:Mo|Tu|We|Th|Fr|Sa|Su)(?:-(?:Mo|Tu|We|Th|Fr|Sa|Su))?\s*,?\s*)+)?\s*(.+)$/);
  if (!m) return null;
  const days = [];
  if (m[1]) {
   for (const part of m[1].split(",").map(x => x.trim()).filter(Boolean)) {
    const [a, b] = part.split("-").map(x => OSM_DAY_INDEX[x]);
    if (a === undefined) return null;
    if (b === undefined) days.push(a);
    else for (let d = a; ; d = (d + 1) % 7) { days.push(d); if (d === b) break; }
   }
  } else for (let d = 0; d < 7; d++) days.push(d);
  const ranges = [];
  if (!/^(off|closed)$/i.test(m[2].trim())) for (const span of m[2].split(",")) {
   const t = span.trim().match(/^(\d{1,2}):(\d{2})-(\d{1,2}):(\d{2})\+?$/);
   if (!t) return null;
   const from = Number(t[1]) * 60 + Number(t[2]);
   let to = Number(t[3]) * 60 + Number(t[4]);
   if (to <= from) to += 1440; // past midnight
   ranges.push([from, to]);
  }
  days.forEach(d => { week[d] = ranges; }); // a later rule wins for its days (OSM)
 }
 return week;
}
function hoursClock(min) {
 const m = ((min % 1440) + 1440) % 1440;
 if (m === 0) return "midnight";
 const h = Math.floor(m / 60), mm = m % 60;
 return `${h % 12 || 12}${mm ? ":" + String(mm).padStart(2, "0") : ""} ${h >= 12 ? "pm" : "am"}`;
}
/** "Open now · until 10 pm", "Closed now · opens 8 am", "Closed today", or null when unsure. */
function hoursNow(raw, now = nowKL()) {
 const week = hoursByDay(raw);
 if (!week) return null;
 if (week.every(x => x && x.length === 1 && x[0][0] === 0 && x[0][1] === 1440)) return "Open 24 hours";
 const day = now.getDay(), min = now.getHours() * 60 + now.getMinutes();
 const today = week[day], yesterday = week[(day + 6) % 7];
 for (const [, b] of yesterday || []) if (b > 1440 && min < b - 1440) return `Open now · until ${hoursClock(b)}`;
 if (today === undefined) return null; // the hours say nothing about today
 for (const [a, b] of today) if (min >= a && min < b) return `Open now · until ${hoursClock(b)}`;
 const next = today.map(r => r[0]).filter(a => a > min).sort((x, y) => x - y)[0];
 if (next !== undefined) return `Closed now · opens ${hoursClock(next)}`;
 return today.length ? "Closed now" : "Closed today";
}
/** A card's Hours fact: today's status on top, the week as written underneath. */
function hoursFact(raw) {
 const week = prettyHours(raw);
 const now = hoursNow(raw);
 const fact = restaurantFact("Hours", now || week, "hours");
 const dd = fact.querySelector("dd");
 if (now && /^Open/.test(now)) dd.classList.add("is-open");
 if (now && /^Closed/.test(now)) dd.classList.add("is-closed");
 if (now) dd.append(el("span", "fact-sub", week));
 dd.title = week;
 return fact;
}

/**
 * Phone, menu, website and hours for a page of cards, in ONE request (Member 2's dataset and enrichment files).
 * Only facts we have are added; a card with none stays as it is. Optional: a failed call changes nothing.
 */
/**
 * A Malaysian number the way people write it: "+60377811743" -> "03-7781 1743", "+60123456789" -> "012-345 6789".
 * Anything else is shown as it came. The tel: link always keeps the full number.
 */
function prettyPhone(raw) {
 let d = String(raw || "").replace(/[^\d]/g, "");
 if (d.startsWith("60")) d = "0" + d.slice(2);
 if (/^03\d{8}$/.test(d)) return `03-${d.slice(2, 6)} ${d.slice(6)}`;
 if (/^0[4-9]\d{7}$/.test(d)) return `${d.slice(0, 2)}-${d.slice(2, 5)} ${d.slice(5)}`;
 if (/^01\d{8,9}$/.test(d)) return `${d.slice(0, 3)}-${d.slice(3, d.length - 4)} ${d.slice(-4)}`;
 return String(raw);
}
async function fillCardFacts(cards) {
 const ids = cards.map(c => c.dataset.rid).filter(Boolean).slice(0, 60);
 if (!ids.length) return;
 let facts;
 try { facts = await api("/restaurants/facts", { method: "POST", body: { ids }, auth: false }); } catch { return; }
 const byId = new Map((Array.isArray(facts) ? facts : []).map(f => [f.id, f]));
 cards.forEach(card => {
  const f = byId.get(card.dataset.rid);
  const dl = card.querySelector(".restaurant-facts");
  if (!f || !dl) return;
  const link = (label, href, external) => {
   const a = el("a", "restaurant-map-link", label);
   a.href = href;
   if (external) { a.target = "_blank"; a.rel = "noopener noreferrer"; }
   return a;
  };
  if (f.hours && !dl.querySelector(".fact-hours")) dl.append(hoursFact(f.hours));
  // links from Member 2's batch-approved lists say so on hover
  const UNCHECKED = "Matched automatically from open data, not checked one by one.";
  const site = safeUrl(f.website);
  const socials = (Array.isArray(f.social) ? f.social : []).map(safeUrl).filter(Boolean);
  const parts = [];
  if (f.phone) parts.push(link(prettyPhone(f.phone), "tel:" + String(f.phone).replace(/[^\d+]/g, "")));
  if (site) parts.push(link("Website", site, true));
  socials.forEach(u => {
   const a = link(/facebook\.com|fb\.com/i.test(u) ? "Facebook" : /instagram\.com/i.test(u) ? "Instagram" : "Social page", u, true);
   a.title = UNCHECKED;
   parts.push(a);
  });
  if (site && f.websiteUnchecked) parts[f.phone ? 1 : 0].title = UNCHECKED;
  if (parts.length) {
   const contact = restaurantFact("Contact", "", "contact");
   const dd = contact.querySelector("dd");
   parts.forEach((p, i) => dd.append(i ? " · " : "", p));
   dl.append(contact);
  }
  const menu = safeUrl(f.menuUrl), delivery = safeUrl(f.delivery);
  if (menu || delivery) {
   const m = restaurantFact("Menu", "", "menu");
   const dd = m.querySelector("dd");
   if (menu) dd.append(link("View menu", menu, true));
   if (delivery) { // a link only: delivery-app prices are never shown as ours
    const host = /foodpanda/i.test(delivery) ? "foodpanda" : /grab/i.test(delivery) ? "GrabFood" : /shopee/i.test(delivery) ? "ShopeeFood" : "delivery app";
    const d = link("On " + host, delivery, true);
    d.title = UNCHECKED + " Delivery-app prices differ from dine-in.";
    dd.append(menu ? " · " : "", d);
   }
   dl.append(m);
  }
 });
}

function ourHours(r) {
 const raw = Array.isArray(r.openingHours) ? r.openingHours.filter(Boolean).join(" · ")
  : typeof (r.openingHours || r.hours) === "string" ? String(r.openingHours || r.hours).trim() : "";
 return prettyHours(raw);
}

function saveRestaurant(r, btn, status) {
 const rid = r.id || r.restaurantId;
 if (!requireSignIn(status, "save a favourite")) return;
 withBusy(btn, "Saving…", async () => {
  try {
   const result = await saveFavourite({ ...r, id: rid });
   say(status, result && result.duplicate ? `${r.name || rid} is already a favourite.` : `Saved ${r.name || rid} to My tastes.`, "ok");
   if (!(result && result.duplicate) && typeof trackActivity === "function") trackActivity("save", rid);
  } catch (err) { say(status, err.message, "error"); }
 });
}

// A list card answers "is this worth a look?": photo, name, rating, open now, price, distance.
// Everything else (menu, hours, reviews, how to get there, report) is in Details.
function restaurantCard(r, isAlternative) {
 const card = el("article", "card restaurant-card" + (isAlternative ? " is-alt" : ""));
 const isDemo = isDemoRestaurant(r);
 const demoInfo = isDemo ? DEMO_RESTAURANT_PRESENTATION[r.id || r.restaurantId] : null;
 const info = el("div", "restaurant-info");
 const heading = el("div", "restaurant-card-heading");
 const title = el("h3");
 const nameBtn = el("button", "restaurant-title-btn", r.name || "Unnamed"); nameBtn.type = "button";
 nameBtn.addEventListener("click", () => openRestaurantDetails(r));
 title.append(nameBtn);
 heading.append(title);
 const badges = el("div", "restaurant-badges");
 if (isAlternative) badges.append(el("span", "pill pill-full", "Alternative"));
 if (isDemo) badges.append(el("span", "badge", "Demo data"));
 const halal = halalBadge(r);
 if (halal) badges.append(halal);
 if (badges.childNodes.length) heading.append(badges);

 info.append(heading);
 const subParts = [r.cuisine, r.zoneName ? `${r.zoneName} (approx. area)` : null, distanceFromUmText(r)].filter(Boolean);
 if (subParts.length) info.append(el("p", "muted restaurant-cuisine", subParts.join(" · ")));
 if (isAlternative && r.matchExplanation) info.append(el("p", "restaurant-why", r.matchExplanation));

 // Only facts somebody actually has are shown; nothing is announced as missing.
 const facts = el("dl", "restaurant-facts");
 const price = ourPrice(r, isDemo);
 if (price) facts.append(restaurantFact(isDemo ? "Typical dish" : "Price", price, "price"));

 const ratingRecord = r.externalRating && typeof r.externalRating === "object" ? r.externalRating : null;
 const ratingValue = Number(ratingRecord ? ratingRecord.value ?? ratingRecord.rating : r.externalRating);
 const ratingSource = isDemo ? "Demo rating" : ratingRecord?.source || r.externalRatingSource || "External";
 if (r.externalRating != null && Number.isFinite(ratingValue) && ratingValue > 0)
  facts.append(restaurantFact("Rating", `★ ${ratingValue.toFixed(1)} / 5 · ${ratingSource}`, "rating"));

 const rawHours = Array.isArray(r.openingHours) ? r.openingHours.filter(Boolean).join("; ") : String(r.openingHours || r.hours || "").trim();
 if (rawHours) facts.append(hoursFact(rawHours));
 else if (demoInfo?.hours) facts.append(restaurantFact("Hours", `Illustrative · ${demoInfo.hours}`, "hours"));

 const address = r.address || r.location || "";
 const mapUrl = isDemo && Number.isFinite(Number(r.latitude)) && Number.isFinite(Number(r.longitude))
  ? `https://www.google.com/maps/search/?api=1&query=${encodeURIComponent(`${r.latitude},${r.longitude}`)}`
  : safeUrl(r.mapUrl);
 const location = address || mapUrl ? restaurantFact("Location", address || "", "location") : null;
 if (mapUrl && location) {
  const mapLink = el("a", "restaurant-map-link", "Open map");
  mapLink.href = mapUrl;
  mapLink.setAttribute("aria-label", `Open map for ${r.name || "restaurant"}`);
  mapLink.target = "_blank";
  mapLink.rel = "noopener noreferrer";
  location.querySelector("dd").append(address ? " " : "", mapLink);
 }
 if (location) facts.append(location);
 info.append(facts); // fillCardFacts may add contact, menu or hours later (CSS hides it while empty)

 const actualReview = r.reviewPreview || (Array.isArray(r.reviews) && r.reviews.find(review => review && typeof review.comment === "string" && review.comment.trim())?.comment) || "";
 const reviewText = String(actualReview || demoInfo?.review || "").trim();
 let review = null;
 if (reviewText) {
  review = el("blockquote", "restaurant-review");
  review.append(el("p", null, `“${reviewText}”`), el("cite", null, actualReview ? "Student review" : "Sample demo note"));
 }

 card.append(restaurantPhoto(r, isDemo, demoInfo), info);
 const actions = el("div", "card-actions");
 const status = el("p", "restaurant-card-status");
 status.setAttribute("role", "status");
 status.setAttribute("aria-live", "polite");
 const restaurantId = r.id || r.restaurantId;
 if (restaurantId && !isDemo) card.dataset.rid = restaurantId;

 const details = el("button", "button small", "Details"); details.type = "button";
 details.setAttribute("aria-label", `Details for ${r.name || "this restaurant"}: photos, menu, hours, reviews, getting there`);
 details.addEventListener("click", () => openRestaurantDetails(r));

 const save = el("button", "button small outline", "Save"); save.type = "button";
 save.disabled = !restaurantId;
 save.setAttribute("aria-label", `Save ${r.name || restaurantId || "restaurant"} to My tastes`);
 save.addEventListener("click", () => saveRestaurant(r, save, status));

 // Rides to this place or within its ~300 m drop-off (only for places the dataset clusters)
 const rideBtn = el("button", "button small outline", "Rides here"); rideBtn.type = "button";
 rideBtn.hidden = isDemo || !restaurantId || !r.clusterId || typeof findRidesToRestaurant !== "function";
 rideBtn.setAttribute("aria-label", `Rides going to ${r.name || "this restaurant"} or within a short walk`);
 rideBtn.addEventListener("click", () => findRidesToRestaurant({ ...r, id: restaurantId }));

 const plan = el("button", "button small outline", "Plan a trip"); plan.type = "button";
 plan.setAttribute("aria-label", `Plan a trip to ${r.name || "this restaurant"}`);
 plan.addEventListener("click", () => prefillPlanFromRestaurant(r));

 actions.append(details, plan, save, rideBtn);
 card.append(actions);
 if (review) card.append(review);
 card.append(status);
 return card;
}

// ---------- Restaurant details: a slide-up panel over the list ----------
// Our facts first, then Google's full card (photos, hours, phone, website, reviews), then student reviews and how
// to get there. A section appears only when someone has something for it: nothing is ever announced as missing.
let detailsSheet = null;
const CLOSE_ICON = '<svg aria-hidden="true" viewBox="0 0 24 24"><path d="m6 6 12 12M18 6 6 18" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round"/></svg>';

function restaurantSheet() {
 if (detailsSheet) return detailsSheet;
 detailsSheet = document.createElement("dialog");
 detailsSheet.className = "sheet restaurant-sheet";
 detailsSheet.setAttribute("aria-labelledby", "rs-title");
 detailsSheet.addEventListener("click", e => { if (e.target === detailsSheet) detailsSheet.close(); }); // tap outside
 detailsSheet.addEventListener("close", () => {
  if (typeof forgetOpenRestaurant === "function") forgetOpenRestaurant();
  detailsSheet.replaceChildren(); // drops Google's card, the trip map and any video
  document.querySelector("#plan-result .way-card")?._redrawMap?.(); // the Plan page's map comes back
 });
 document.body.append(detailsSheet);
 return detailsSheet;
}

function rsSection(title, cls) {
 const s = el("section", "rs-sec" + (cls ? " " + cls : ""));
 if (title) s.append(el("h3", null, title));
 return s;
}

function rsButton(label, cls, onClick) {
 const b = el("button", "button small " + cls, label); b.type = "button";
 b.addEventListener("click", onClick);
 return b;
}

// Member 2's dataset (/api/catalog/restaurants/{id}): the official menu link, website, phone and hours we collected.
// Links (menu, website) go in "More info"; hours and phone go in "Hours and contact". Optional: if the call fails nothing changes.
function addCatalogFacts(rid, r, info, contact) {
 const digits = t => String(t || "").replace(/\D/g, "");
 const show = box => { if (box.childNodes.length > 1) box.style.display = ""; };
 api("/catalog/restaurants/" + encodeURIComponent(rid), { auth: false }).then(d => {
  if (!d || typeof d !== "object") return;
  const enr = d.enrichment || {};
  const link = (box, label, url, first) => {
   const a = el("a", "link", label);
   a.href = url; a.target = "_blank"; a.rel = "noopener noreferrer";
   if (first && box.childNodes.length > 1) box.insertBefore(a, box.childNodes[1]); else box.append(a);
  };
  const menu = enr.menu || {};
  const menuUrl = safeUrl(menu.officialUrl || (menu.pages && menu.pages[0] && menu.pages[0].url));
  if (menuUrl) link(info, "View menu", menuUrl, true);
  // the list row's website is already shown in More info; add the catalog's only when the row has none
  const site = !safeUrl(r.website) ? safeUrl(d.website) : null;
  if (site) link(info, "Website", site);
  for (const page of enr.socialPages || []) {
   const url = safeUrl(page.url);
   if (!url) continue;
   const labels = { FACEBOOK: "Facebook page", INSTAGRAM: "Instagram", TIKTOK: "TikTok" };
   link(info, labels[page.platform] || "Social page", url);
  }
  for (const listing of enr.deliveryListings || []) {
   const url = safeUrl(listing.url);
   if (!url) continue;
   const labels = { FOODPANDA: "Order on foodpanda", GRAB: "Order on Grab" };
   link(info, labels[listing.platform] || "Order delivery", url);
   info.append(el("small", "muted", "Delivery prices may differ from dine-in"));
  }
  const seen = new Set(r.phone ? [digits(r.phone)] : []);
  (enr.contacts || d.contacts || []).filter(x => x && x.type === "PHONE" && x.value).forEach(x => {
   const phone = String(x.value).trim();
   if (seen.has(digits(phone))) return;
   seen.add(digits(phone));
   const a = el("a", "link", prettyPhone(phone));
   a.href = "tel:" + phone.replace(/[^\d+]/g, "");
   contact.append(a);
  });
  const hoursRaw = typeof d.openingHoursRaw === "string" ? d.openingHoursRaw.trim() : "";
  if (hoursRaw && !ourHours(r)) contact.insertBefore(el("p", null, prettyHours(hoursRaw)), contact.childNodes[1] || null);
  show(info); show(contact);
 }).catch(() => { /* optional enrichment */ });
}

function openRestaurantDetails(r) {
 const sheet = restaurantSheet();
 const isDemo = isDemoRestaurant(r);
 const rid = r.id || r.restaurantId;
 const leaveTo = go => () => { sheet.close(); go(); };
 sheet.classList.remove("has-google");
 const inner = el("div", "rs-inner");

 const head = el("header", "rs-head");
 const titles = el("div");
 const h = el("h2", null, r.name || "Restaurant"); h.id = "rs-title";
 titles.append(h);
 const sub = [r.cuisine, r.zoneName ? `${r.zoneName} (approx. area)` : null, distanceFromUmText(r)].filter(Boolean);
 if (sub.length) titles.append(el("p", null, sub.join(" · ")));
 const close = el("button", "icon-btn"); close.type = "button";
 close.setAttribute("aria-label", "Close details");
 close.innerHTML = CLOSE_ICON;
 close.addEventListener("click", () => sheet.close());
 head.append(titles, close);
 inner.append(el("span", "rs-grip"), head);
 inner.append(el("div", "rs-nudge")); // smart.js: at most one suggestion, e.g. "Want to go? 2 rides go there"

 // our own facts
 const glance = el("div", "rs-glance");
 const price = ourPrice(r, isDemo);
 if (price) {
  const f = el("div", "rs-fact");
  f.append(el("span", "rs-fact-label", isDemo ? "Typical dish" : "Price"), el("span", "rs-fact-value", price));
  glance.append(f);
 }
 const halal = halalBadge(r);
 if (halal) glance.append(halal);
 if (glance.childNodes.length) inner.append(glance);
 const suits = el("div", "rs-suits"); suits.hidden = true; // smart.js: your own reasons for and against
 inner.append(suits);

 // menu (Member 2's menu items, when the restaurant has them)
 const menu = Array.isArray(r.menuItems) ? r.menuItems.filter(m => m && m.dishName) : [];
 if (menu.length) {
  const s = rsSection("Menu");
  const ul = el("ul", "rs-menu");
  menu.forEach(m => {
   const li = el("li");
   const sen = Number(m.priceSen);
   li.append(el("span", null, m.dishName + (m.variantLabel ? ` (${m.variantLabel})` : "")),
    el("span", "rs-menu-price", Number.isFinite(sen) && sen > 0 ? `RM ${(sen / 100).toFixed(2)}` : ""));
   ul.append(li);
  });
  s.append(ul);
  inner.append(s);
 }

 // more info: the website (and, from Member 2's dataset, the menu link); hidden until it has something
 const ourData = rsSection("More info");
 const rowSite = safeUrl(r.website);
 if (rowSite) { const a = el("a", "link", "Website"); a.href = rowSite; a.target = "_blank"; a.rel = "noopener noreferrer"; ourData.append(a); }
 else ourData.style.display = "none";
 inner.append(ourData);

 // our hours and contact (hours, phone): shown only when Google's card isn't there, so nothing appears twice
 const ours = rsSection("Hours and contact", "rs-if-no-google");
 const hours = ourHours(r);
 if (hours) ours.append(el("p", null, hours));
 if (r.phone) { const a = el("a", "link", prettyPhone(r.phone)); a.href = "tel:" + String(r.phone).replace(/[^\d+]/g, ""); ours.append(a); }
 if (ours.childNodes.length <= 1) ours.style.display = "none";
 if (!isDemo && rid) addCatalogFacts(rid, r, ourData, ours);

 // Google's full card: photos, rating, hours, address, phone, website, reviews (only what Google has)
 const mapsLink = el("a", "button small quiet", "Open in Google Maps");
 mapsLink.href = googleMapsUrl(r); mapsLink.target = "_blank"; mapsLink.rel = "noopener noreferrer";
 if (!isDemo && rid) {
  const g = rsSection(null, "rs-google");
  inner.append(g);
  fillGoogleDetails(r, g, sheet, mapsLink);
 }

 inner.append(ours);

 // student reviews (our own), with the AI summary of them
 if (rid) {
  const s = rsSection(null, "rs-reviews");
  s.append(studentReviews(r));
  inner.append(s);
 }

 // getting there: the Plan page's map and four ways (carpool, bus and train, drive, bike), leaving now
 const go = rsSection(null, "rs-go");
 const goHead = el("div", "rs-go-head");
 goHead.append(el("h3", null, "Getting there"), el("span", "rs-go-when", "leaving now"));
 go.append(goHead);
 if (r.address) go.append(el("p", "rs-address rs-if-no-google", r.address));
 if (!isDemo && rid && typeof renderTravel === "function") {
  const trip = el("div", "rs-trip");
  trip.append(el("p", "muted", "Finding the ways there…"));
  go.append(trip);
  fillTrip(r, trip, sheet);
 }
 const acts = el("div", "rs-actions");
 acts.append(rsButton("Plan with friends or another time", "", leaveTo(() => prefillPlanFromRestaurant(r))));
 if (!isDemo && rid && r.clusterId && typeof findRidesToRestaurant === "function")
  acts.append(rsButton("Rides here", "outline", leaveTo(() => findRidesToRestaurant({ ...r, id: rid }))));
 acts.append(mapsLink);
 go.append(acts);
 inner.append(go);

 const also = el("section", "rs-sec rs-also"); also.hidden = true; // smart.js: places like this one nearby
 inner.append(also);

 // save and report
 const foot = el("footer", "rs-foot");
 const status = el("p", "restaurant-card-status");
 status.setAttribute("role", "status");
 status.setAttribute("aria-live", "polite");
 const row = el("div", "rs-actions");
 const save = rsButton("Save", "", () => saveRestaurant(r, save, status));
 save.disabled = !rid;
 row.append(save);
 if (rid && typeof askAboutRestaurant === "function") row.append(rsButton("Ask the assistant", "tint", () => {
  sheet.close();
  askAboutRestaurant({ ...r, id: rid });
 }));
 if (!isDemo && rid) row.append(rsButton("Report a problem", "quiet", () => {
  if (requireSignIn(status, "report a problem")) toggleReportForm(r, foot, status);
 }));
 foot.append(row, status);
 inner.append(foot);

 sheet.replaceChildren(inner);
 if (!sheet.open) { if (typeof sheet.showModal === "function") sheet.showModal(); else sheet.setAttribute("open", ""); }
 sheet.scrollTop = 0;
 sheet._r = r; // so a trip can put this panel back after it closes
 if (typeof rememberOpenRestaurant === "function") rememberOpenRestaurant(rid);
 if (typeof decorateDetails === "function") decorateDetails(r, sheet);
}

// ---------- "Report a problem" (Member 3's POST /api/feedback; an admin reads the inbox) ----------
const REPORT_REASONS = ["Closed for good", "Wrong price", "Wrong location", "Something else"];
function toggleReportForm(r, card, status) {
 const open = card.querySelector(".report-form");
 if (open) { open.remove(); return; }
 const form = el("form", "report-form");
 const pick = document.createElement("select");
 pick.required = true;
 REPORT_REASONS.forEach(x => { const o = document.createElement("option"); o.value = x; o.textContent = x; pick.append(o); });
 const note = document.createElement("input");
 note.maxLength = 300;
 note.placeholder = "What's wrong? (optional)";
 const what = el("label", null, "What's wrong"); what.append(pick);
 const more = el("label", null, "Details"); more.append(note);
 const send = el("button", "button small", "Send report"); send.type = "submit";
 const cancel = el("button", "button small quiet", "Cancel"); cancel.type = "button";
 cancel.addEventListener("click", () => form.remove());
 const row = el("div", "report-actions"); row.append(send, cancel);
 form.append(el("p", "report-title", "Tell us what's wrong with this place"), what, more, row);
 form.addEventListener("submit", e => {
  e.preventDefault();
  const reason = note.value.trim() ? `${pick.value}: ${note.value.trim()}` : pick.value;
  withBusy(send, "Sending…", async () => {
   try {
    await api("/feedback", { method: "POST", body: { restaurantId: r.id || r.restaurantId, reason, source: "USER_REPORT" } });
    form.remove();
    say(status, "Thanks. A team admin will check it, and you will get a note in your Inbox.", "ok");
   } catch (err) { say(status, err.message, "error"); }
  });
 });
 status.before(form);
 pick.focus();
}

// ---------- #13 Google photo on a card: only after it has been on screen for about 1 s ----------
// Never on page load and never in a loop: one observer, one look per card, and every look asks the server first
// (googlePermit), so the daily limit and the per-visitor limit count it. Off / no key / limit stop the page asking.
let googlePhotoWatch = null;
let googlePhotoPausedUntil = 0;
// Google photos: loaded ahead of the scroll, so the photo is there when the card arrives on screen.
// Cards start loading when they are within about two screens below (or above) the view, a few at a time, top
// first. No waiting rule and no pacing: the server's limits (250 cards a day for the whole app, which keeps us
// inside Google's free tier, and 120 a minute per visitor, which only stops scripts) are the safety.
// One try per card: if Google can't draw it, the plate stays.
const GOOGLE_AHEAD = "1200px 0px";    // how far beyond the screen a card starts loading
const GOOGLE_AT_ONCE = 4;             // cards asked for at the same time
const googleQueue = [];               // frames waiting, in page order
let googleBusy = 0;

function watchGooglePhoto(frame, r) {
 if (!("IntersectionObserver" in window) || !(r.id || r.restaurantId)) return;
 if (!googlePhotoWatch) googlePhotoWatch = new IntersectionObserver(entries => entries.forEach(e => {
  if (!e.isIntersecting) return;
  googlePhotoWatch.unobserve(e.target);
  googleQueue.push(e.target);
  pumpGoogleQueue();
 }), { rootMargin: GOOGLE_AHEAD });
 frame._googleRestaurant = r;
 frame.classList.add("g-waiting");
 googlePhotoWatch.observe(frame);
}

function pumpGoogleQueue() {
 while (googleBusy < GOOGLE_AT_ONCE && googleQueue.length) {
  const frame = googleQueue.shift();
  if (!frame.isConnected) continue;
  if (Date.now() < googlePhotoPausedUntil) { frame.classList.remove("g-waiting"); continue; } // Google is off for now
  googleBusy++;
  fillGooglePhoto(frame).finally(() => { googleBusy--; pumpGoogleQueue(); });
 }
}

/** Resolves when Google's card has drawn, failed, or there is nothing to draw. */
async function fillGooglePhoto(frame) {
 const r = frame._googleRestaurant;
 const done = () => frame.classList.remove("g-waiting");
 try {
  const permit = await googlePermit(r.id || r.restaurantId);
  if (!permit.placeId) {
   if (permit.code === "TOO_FAST") googlePhotoPausedUntil = Date.now() + 60000;
   else if (["OFF", "NO_KEY", "DAILY_LIMIT"].includes(permit.code)) googlePhotoPausedUntil = Infinity; // until a reload
   done();
   return; // the plate stays
  }
  await loadGoogleMaps();
  if (!frame.isConnected) return;
  await renderGoogleCard(frame, r, permit.placeId);
 } catch { /* Google's script didn't load */ }
 done();
}

/** Cards in a row that Google failed to draw; this many means Google itself is failing for us. */
const GOOGLE_FAILED_CARDS_PAUSE = 3;
let googleFailedCardsInRow = 0;

/**
 * Draws Google's compact card (photo, rating, open now) in the photo column; resolves when it has drawn or failed.
 * A card Google can't draw keeps its plate. 3 cards in a row failing (Google refusing the key, e.g. its daily
 * quota is used up) stop Google photos until a reload, so nothing more is asked of a key Google has refused.
 */
function renderGoogleCard(frame, r, placeId) {
 return new Promise(resolve => {
  const place = document.createElement("gmp-place-details-compact");
  place.setAttribute("orientation", "vertical");
  place.className = "restaurant-photo-google";
  const req = document.createElement("gmp-place-details-place-request");
  req.setAttribute("place", placeId);
  // Content elements go straight inside the card (gmp-place-content-config is deprecated by Google).
  // Photo, rating and open now; type and price only when our card has none, so nothing appears twice.
  // Everything else is in Details. Attribution stays last, as Google requires.
  const parts = ["media", "rating", "open-now-status"];
  if (!r.cuisine) parts.push("type");
  if (!ourPrice(r, false)) parts.push("price");
  place.append(req, ...[...parts, "attribution"].map(x => document.createElement("gmp-place-" + x)));
  // Google's card takes the photo column (left), whole and with its attribution; our facts stay in the middle.
  const strip = el("div", "restaurant-google");
  strip.append(place);
  const timeout = setTimeout(resolve, 15000); // never hold the queue for a card that never answers
  place.addEventListener("gmp-load", () => {
   googleFailedCardsInRow = 0;
   strip.classList.add("is-ready");
   const card = frame.closest(".restaurant-card");
   if (card) card.classList.add("has-google"); // Google's photo is shown: the plate steps aside
   clearTimeout(timeout); resolve();
  }, { once: true });
  place.addEventListener("gmp-error", () => {
   strip.remove(); // the plate stays
   // 3 in a row = Google refuses us (e.g. the key's daily quota is used up): stop asking until a reload
   if (++googleFailedCardsInRow >= GOOGLE_FAILED_CARDS_PAUSE) {
    googlePhotoPausedUntil = Infinity;
    document.querySelectorAll(".restaurant-photo.g-waiting").forEach(f => f.classList.remove("g-waiting"));
   }
   clearTimeout(timeout); resolve();
  }, { once: true });
  frame.after(strip);
 });
}

// ---------- Student reviews (GET/POST/DELETE /api/restaurants/{id}/reviews) ----------
// One review per student per place: posting again updates yours. Quick tags are stored at the start of the
// comment as "Good value · Big portions — note"; photos and one short video are uploaded first and their
// file names kept in photoReference ("rev_a.jpg,rev_b.mp4").
const REVIEW_WORDS = ["", "Poor", "Fair", "Good", "Very good", "Excellent"];
const REVIEW_TAGS = ["Tasty", "Good value", "Big portions", "Fast service", "Friendly staff", "Good for groups", "Long wait", "Pricey"];
const REVIEW_MAX_PHOTOS = 4, REVIEW_PHOTO_MB = 5, REVIEW_VIDEO_MB = 20, REVIEW_VIDEO_SECONDS = 30;
const MEDIA_NAME = /^rev_[a-z0-9_]{1,80}\.(jpg|jpeg|png|gif|webp|mp4|webm)$/i;
const isVideoName = name => /\.(mp4|webm)$/i.test(name);

function splitReviewComment(comment) {
 const text = String(comment || "").trim();
 const cut = text.indexOf(" — ");
 const head = cut >= 0 ? text.slice(0, cut) : text;
 const parts = head.split(" · ").map(s => s.trim());
 if (head && parts.every(p => REVIEW_TAGS.includes(p))) return { tags: parts, note: cut >= 0 ? text.slice(cut + 3).trim() : "" };
 return { tags: [], note: text };
}
function joinReviewComment(tags, note) {
 const t = tags.join(" · "), n = String(note || "").trim();
 return t && n ? `${t} — ${n}` : (t || n || null);
}
function reviewMedia(rv) {
 return String((rv && rv.photoReference) || "").split(",").map(s => s.trim()).filter(s => MEDIA_NAME.test(s));
}
const mediaUrl = name => API + "/review-photos/" + encodeURIComponent(name);
function starString(n) { const k = Math.max(0, Math.min(5, Math.round(Number(n) || 0))); return "★".repeat(k) + "☆".repeat(5 - k); }

function studentReviews(r) {
 const rid = r.id || r.restaurantId;
 const drawer = el("section", "reviews-drawer");
 drawer.setAttribute("aria-label", `Student reviews for ${r.name || rid}`);
 const head = el("div", "reviews-head");
 const ai = el("button", "button small quiet", "AI summary"); ai.type = "button";
 ai.setAttribute("aria-label", `Get an AI summary of student reviews for ${r.name || "this restaurant"}`);
 ai.addEventListener("click", () => withBusy(ai, "Summarising…", () => loadReviewSummary(r, drawer)));
 head.append(el("h3", null, "Student reviews"), el("p", "muted", "From UM students on this app. Separate from Google ratings."), ai);
 const listBox = el("div", "reviews-list");
 listBox.append(el("p", "muted", "Loading reviews…"));
 drawer.append(head, el("div", "reviews-summary"), el("div", "reviews-mine"), listBox);
 refreshReviews(r, drawer);
 return drawer;
}

// ---------- Google's own card (Member 3's Places UI Kit route) ----------
// The backend only finds the Google Place ID (GET /restaurants/{id}/external-reviews). Google's own
// <gmp-place-details> element then shows Google's photos, rating, hours and reviews inside the page, with
// Google's attribution. Nothing from Google is saved by this app. Without keys or a match, a plain
// "Open in Google Maps" link is shown instead.
let googleMapsReady = null;  // the Maps script loads once per visit

/** Every Google card asks the server first, so its switch and daily limits count it (GoogleGuard). */
async function googlePermit(rid) {
 const j = await api(`/restaurants/${encodeURIComponent(rid)}/external-reviews`);
 if (j && j.available && /^[A-Za-z0-9_-]{10,300}$/.test(String(j.placeId || ""))) return { placeId: String(j.placeId) };
 return { code: String((j && j.reasonCode) || (/not configured/i.test(String(j && j.reason)) ? "NO_KEY" : "NO_MATCH")) };
}

function loadGoogleMaps() {
 if (googleMapsReady) return googleMapsReady;
 googleMapsReady = (async () => {
  const k = await api("/maps/browser-key");
  if (!k || !k.configured || !k.key) throw new Error("no browser key");
  await new Promise((resolve, reject) => {
   const s = document.createElement("script");
   s.src = "https://maps.googleapis.com/maps/api/js?key=" + encodeURIComponent(k.key) + "&libraries=places&v=weekly&loading=async&language=en&region=MY";
   s.async = true;
   s.onload = resolve;
   s.onerror = () => reject(new Error("Google Maps didn't load"));
   document.head.append(s);
  });
  if (window.google && google.maps && google.maps.importLibrary) await google.maps.importLibrary("places");
  await Promise.race([customElements.whenDefined("gmp-place-details"),
   new Promise((_, reject) => setTimeout(() => reject(new Error("Google card didn't load")), 10000))]);
 })();
 googleMapsReady.catch(() => { googleMapsReady = null; }); // let a later open try again
 return googleMapsReady;
}

function googleMapsUrl(r, placeId) {
 const q = [r.name, r.address || r.location].filter(Boolean).join(", ") || `${r.latitude},${r.longitude}`;
 return "https://www.google.com/maps/search/?api=1&query=" + encodeURIComponent(q) + (placeId ? "&query_place_id=" + encodeURIComponent(placeId) : "");
}

/**
 * "Getting there" in Details: GET /travel/restaurant/{id} runs the Plan page's engine (without the AI), and
 * travel.js draws it the same way as on Plan (routes, live buses, Start trip). A "Leaving" picker re-plans it for
 * later (in 30 min, tomorrow morning…), so a late-night look isn't a dead end. If it can't answer, the section
 * shows only its buttons.
 */
function tripTimeChoices() {
 const pad = n => String(n).padStart(2, "0");
 const iso = d => `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;
 const inMin = m => iso(new Date(Date.now() + m * 60000));
 const tomorrow = h => { const d = new Date(); d.setDate(d.getDate() + 1); d.setHours(h, 0, 0, 0); return iso(d); };
 return [["", "Now"], [inMin(30), "In 30 min"], [inMin(60), "In 1 hour"], [tomorrow(8), "Tomorrow 8 am"], [tomorrow(12), "Tomorrow 12 pm"], [tomorrow(19), "Tomorrow 7 pm"]];
}
async function fillTrip(r, box, sheet, at) {
 const rid = r.id || r.restaurantId;
 if (!box._wired) { // once: the leaving-time picker, and closing Details when a button leads to Rides
  box._wired = true;
  box._when = el("label", "trip-when");
  const pick = el("select", "trip-when-select");
  tripTimeChoices().forEach(([v, t]) => { const o = el("option", null, t); o.value = v; pick.append(o); });
  pick.addEventListener("change", () => fillTrip(r, box, sheet, pick.value));
  box._when.append(el("span", null, "Leaving"), pick);
  box._body = el("div", "trip-when-body");
  box.addEventListener("click", e => { if (e.target.closest(".way-go-row button")) sheet.close(); });
 }
 box.replaceChildren(box._when, box._body);
 box._body.replaceChildren(el("p", "muted", "Finding ways there…"));
 try {
  const q = await api(`/travel/restaurant/${encodeURIComponent(rid)}${at ? `?at=${encodeURIComponent(at)}` : ""}`) || {};
  if (!box.isConnected) return; // Details was closed meanwhile
  box._body.replaceChildren();
  const req = { departureDateTime: q.departureDateTime, flexMinutes: 0, origin: "Universiti Malaya",
   destinationArea: q.area || r.zoneName || r.name, restaurantName: r.name, restaurantId: rid };
  const options = (Array.isArray(q.carpoolOptions) ? q.carpoolOptions : []).filter(g => g && g.groupId);
  const mine = q.area && typeof myRideNear === "function" ? myRideNear(q.area, q.departureDateTime) : null;
  renderTravel(box._body, { travel: q.travel, departureDateTime: q.departureDateTime }, req, options, mine);
 } catch (err) {
  if (at) box._body.replaceChildren(el("p", "muted", err.message)); // a bad time: say so, keep the picker
  else box.remove();
 }
}

/**
 * Google's full card in Details: photos, rating, hours, address, phone, website, summary and reviews, only what
 * Google has. Type and price are left out when our own facts already show them. If Google can't be used
 * (switched off, limit, no match, error) the section simply isn't there.
 */
async function fillGoogleDetails(r, box, sheet, mapsLink) {
 try {
  const p = await googlePermit(r.id || r.restaurantId);
  if (!p.placeId) { box.remove(); return; }
  mapsLink.href = googleMapsUrl(r, p.placeId);
  await loadGoogleMaps();
  if (!box.isConnected) return; // Details was closed meanwhile
  const g = document.createElement("gmp-place-details");
  const req = document.createElement("gmp-place-details-place-request");
  req.setAttribute("place", p.placeId);
  const parts = ["media", "rating"];
  if (!r.cuisine) parts.push("type");
  if (!ourPrice(r, false)) parts.push("price");
  parts.push("opening-hours", "address", "phone-number", "website", "summary", "reviews", "attribution");
  g.append(req, ...parts.map(x => document.createElement("gmp-place-" + x)));
  g.addEventListener("gmp-load", () => sheet.classList.add("has-google"), { once: true });
  g.addEventListener("gmp-error", () => { box.remove(); sheet.classList.remove("has-google"); }, { once: true });
  box.append(g);
 } catch { box.remove(); }
}

async function refreshReviews(r, drawer, showAll) {
 const rid = r.id || r.restaurantId;
 const summary = drawer.querySelector(".reviews-summary"), mineBox = drawer.querySelector(".reviews-mine"), listBox = drawer.querySelector(".reviews-list");
 let list;
 try {
  const items = await api(`/restaurants/${encodeURIComponent(rid)}/reviews`);
  list = (Array.isArray(items) ? items : []).slice().sort((a, b) => String(b.timestamp || "").localeCompare(String(a.timestamp || "")));
 } catch (err) {
  listBox.replaceChildren(el("p", "status status-error", `Couldn't load reviews: ${err.message}`));
  return;
 }
 const me = currentUser();
 const myReview = me ? list.find(x => x.userId === me) : null;
 const others = list.filter(x => x !== myReview);
 if (typeof warmDisplayNameCache === "function") {
  try { await warmDisplayNameCache(list.map(x => x.userId)); } catch (e) { /* names fall back to "UM student" */ }
 }

 // summary: the average and how the stars spread
 summary.replaceChildren();
 if (list.length) {
  const avg = list.reduce((s, x) => s + Number(x.starRating || 0), 0) / list.length;
  const big = el("div", "reviews-score");
  const st = el("span", "review-stars", starString(avg));
  st.setAttribute("aria-label", `${avg.toFixed(1)} out of 5`);
  big.append(el("strong", null, avg.toFixed(1)), st, el("span", "muted", `${list.length} ${list.length === 1 ? "review" : "reviews"}`));
  const bars = el("div", "reviews-bars");
  for (let s = 5; s >= 1; s--) {
   const n = list.filter(x => Number(x.starRating) === s).length;
   const row = el("div", "reviews-bar");
   const track = el("span", "reviews-bar-track"), fill = el("span", "reviews-bar-fill");
   fill.style.width = `${Math.round(n / list.length * 100)}%`;
   track.append(fill);
   row.append(el("span", null, `${s}★`), track, el("span", "muted", String(n)));
   row.setAttribute("aria-label", `${s} stars: ${n}`);
   bars.append(row);
  }
  summary.append(big, bars);
 }

 // your part: sign in / your review with Edit and Delete / the form
 mineBox.replaceChildren();
 if (!me) {
  mineBox.append(el("p", "muted", list.length ? "Been here? Add your rating, photos or a short video." : "Been here? Be the first to rate it."),
   smallButton("Sign in to review", () => openAuthPanel(), "button small outline"));
 } else if (myReview) {
  mineBox.append(reviewItem(myReview, true, () => openReviewForm(r, drawer, myReview), () => deleteMyReview(r, drawer)));
 } else {
  openReviewForm(r, drawer, null);
 }

 // everyone else, newest first
 listBox.replaceChildren();
 if (!others.length) return;
 const shown = showAll ? others : others.slice(0, 4);
 shown.forEach(rv => listBox.append(reviewItem(rv, false)));
 if (others.length > shown.length) listBox.append(smallButton(`Show all ${others.length} reviews`, () => refreshReviews(r, drawer, true), "link-btn"));
}

function reviewItem(rv, isMine, onEdit, onDelete) {
 const item = el("article", "review-item" + (isMine ? " review-mine" : ""));
 const profile = window.fnfProfileCache && window.fnfProfileCache[rv.userId];
 const name = profile ? profile.displayName : "UM student";
 const who = el("div", "review-who");
 const avatar = typeof profileAvatarButton === "function" && /^\d{8}$/.test(String(rv.userId))
  ? profileAvatarButton(rv.userId, { me: isMine, displayName: name, buttonClass: "review-avatar" }) : el("span", "avatar review-avatar", "UM");
 const nameLine = el("div", "review-name-line");
 nameLine.append(el("strong", "review-name", name));
 if (isMine) nameLine.append(el("span", "member-tag", "you"));
 const meta = el("div", "review-meta");
 const stars = el("span", "review-stars", starString(rv.starRating));
 stars.setAttribute("aria-label", `${rv.starRating} out of 5, ${REVIEW_WORDS[rv.starRating] || ""}`);
 meta.append(stars, el("span", "muted", REVIEW_WORDS[rv.starRating] || ""), el("span", "muted", rv.timestamp ? "· " + friendlyDateTime(rv.timestamp) : ""));
 const text = el("div", "review-body");
 text.append(nameLine, meta);
 who.append(avatar, text);
 item.append(who);

 const parts = splitReviewComment(rv.comment);
 if (parts.tags.length) {
  const tags = el("div", "review-tags");
  parts.tags.forEach(t => tags.append(el("span", "review-tag", t)));
  item.append(tags);
 }
 if (parts.note) item.append(el("p", "review-comment", parts.note));
 const media = reviewMedia(rv);
 if (media.length) item.append(mediaStrip(media, name));
 if (isMine) {
  const tools = el("div", "review-tools");
  tools.append(smallButton("Edit", onEdit, "link-btn"), smallButton("Delete", onDelete, "link-btn danger"));
  item.append(tools);
 }
 return item;
}

function mediaStrip(names, who) {
 const strip = el("div", "review-media");
 names.forEach((n, i) => {
  if (isVideoName(n)) {
   const v = el("video", "review-video");
   v.src = mediaUrl(n); v.controls = true; v.preload = "metadata"; v.playsInline = true;
   v.setAttribute("aria-label", `Video from ${who}`);
   strip.append(v);
  } else {
   const a = el("a", "review-photo");
   a.href = mediaUrl(n); a.target = "_blank"; a.rel = "noopener";
   const img = el("img"); img.src = mediaUrl(n); img.alt = `Photo ${i + 1} from ${who}`; img.loading = "lazy";
   img.onerror = () => a.remove();
   a.append(img);
   strip.append(a);
  }
 });
 return strip;
}

/** Reads a video's length in the browser (the server only checks size and type). */
function videoSeconds(file) {
 return new Promise(resolve => {
  const v = document.createElement("video");
  const url = URL.createObjectURL(file);
  const done = s => { URL.revokeObjectURL(url); resolve(s); };
  v.preload = "metadata";
  v.onloadedmetadata = () => done(v.duration);
  v.onerror = () => done(NaN);
  v.src = url;
 });
}

function openReviewForm(r, drawer, current) {
 const rid = r.id || r.restaurantId;
 const box = drawer.querySelector(".reviews-mine");
 const uid = "rv-" + Math.random().toString(36).slice(2, 8);
 const parts = splitReviewComment(current && current.comment);
 let kept = current ? reviewMedia(current) : [];   // already uploaded
 let added = [];                                   // new File objects, uploaded on submit
 const form = el("form", "review-write-form");
 form.noValidate = true;
 const me = currentUser();
 const meProfile = window.fnfProfileCache && window.fnfProfileCache[me];
 const who = el("div", "review-who");
 who.append(typeof profileAvatarButton === "function" ? profileAvatarButton(me, { me: true, displayName: meProfile && meProfile.displayName, buttonClass: "review-avatar" }) : el("span"),
  el("p", "review-form-title", current ? "Update your review" : `Rate it${meProfile ? ", " + meProfile.displayName : ""}`));
 form.append(who);
 if (!meProfile && typeof warmDisplayNameCache === "function") { // not loaded yet: fetch, then show your photo and name
  warmDisplayNameCache([me]).then(() => {
   const p = window.fnfProfileCache[me];
   if (!p) return;
   const avatar = who.querySelector(".avatar");
   if (avatar) paintProfileAvatar(avatar, String(me), p);
   const title = who.querySelector(".review-form-title");
   if (title && !current && p.displayName) title.textContent = `Rate it, ${p.displayName}`;
  }).catch(() => { /* keep the ID avatar */ });
 }

 const stars = el("fieldset", "star-picker");
 stars.append(el("legend", "sr-only", "Your rating"));
 const word = el("span", "star-word muted", current ? REVIEW_WORDS[current.starRating] : "Tap a star");
 for (let s = 1; s <= 5; s++) {
  const id = `${uid}-s${s}`;
  const input = el("input"); input.type = "radio"; input.name = `${uid}-stars`; input.value = String(s); input.id = id;
  if (current && Number(current.starRating) === s) input.checked = true;
  const label = el("label", null, "★"); label.htmlFor = id; label.title = `${s} – ${REVIEW_WORDS[s]}`;
  label.append(el("span", "sr-only", ` ${s} star${s > 1 ? "s" : ""}, ${REVIEW_WORDS[s]}`));
  input.addEventListener("change", () => { word.textContent = REVIEW_WORDS[s]; say(status, ""); });
  stars.append(input, label);
 }
 stars.append(word);

 const tagBox = el("div", "review-tag-picker");
 tagBox.setAttribute("role", "group"); tagBox.setAttribute("aria-label", "Quick tags (optional)");
 REVIEW_TAGS.forEach(t => {
  const b = el("button", "chip", t); b.type = "button";
  b.setAttribute("aria-pressed", String(parts.tags.includes(t)));
  b.addEventListener("click", () => b.setAttribute("aria-pressed", String(b.getAttribute("aria-pressed") !== "true")));
  tagBox.append(b);
 });

 const note = el("textarea");
 note.rows = 2; note.maxLength = 300; note.value = parts.note;
 note.placeholder = "What should others order? Anything to know before going? (optional)";
 note.setAttribute("aria-label", "Your note (optional)");

 // photos and one short video
 const mediaRow = el("div", "review-media-pick");
 const file = el("input"); file.type = "file"; file.multiple = true; file.id = `${uid}-media`;
 file.accept = "image/jpeg,image/png,image/webp,image/gif,video/mp4,video/webm";
 file.className = "sr-only";
 const pick = el("label", "button small outline review-add-media", "Add photos or a video");
 pick.htmlFor = file.id;
 const previews = el("div", "review-media review-media-edit");
 const mediaHint = el("p", "field-hint", `Up to ${REVIEW_MAX_PHOTOS} photos (${REVIEW_PHOTO_MB} MB each) and 1 video (${REVIEW_VIDEO_SECONDS} s, ${REVIEW_VIDEO_MB} MB).`);
 mediaRow.append(file, pick, mediaHint, previews);
 const countPhotos = () => kept.filter(n => !isVideoName(n)).length + added.filter(f => !f.type.startsWith("video/")).length;
 const countVideos = () => kept.filter(isVideoName).length + added.filter(f => f.type.startsWith("video/")).length;
 function paintPreviews() {
  previews.replaceChildren();
  const tile = (node, onRemove, label) => {
   const t = el("div", "review-media-tile");
   const x = el("button", "review-media-remove", "×"); x.type = "button";
   x.setAttribute("aria-label", `Remove ${label}`);
   x.addEventListener("click", onRemove);
   t.append(node, x);
   previews.append(t);
  };
  kept.forEach(n => {
   const node = isVideoName(n) ? Object.assign(el("video"), { src: mediaUrl(n), muted: true, preload: "metadata" }) : Object.assign(el("img"), { src: mediaUrl(n), alt: "" });
   tile(node, () => { kept = kept.filter(x => x !== n); paintPreviews(); }, isVideoName(n) ? "video" : "photo");
  });
  added.forEach(f => {
   const url = URL.createObjectURL(f);
   const node = f.type.startsWith("video/") ? Object.assign(el("video"), { src: url, muted: true, preload: "metadata" }) : Object.assign(el("img"), { src: url, alt: "" });
   tile(node, () => { added = added.filter(x => x !== f); paintPreviews(); }, f.type.startsWith("video/") ? "video" : "photo");
  });
 }
 file.addEventListener("change", async () => {
  const problems = [];
  for (const f of [...file.files]) {
   const video = f.type === "video/mp4" || f.type === "video/webm";
   const photo = /^image\/(jpeg|png|webp|gif)$/.test(f.type);
   if (!video && !photo) { problems.push(`${f.name}: only photos (jpg, png, webp, gif) or mp4/webm videos`); continue; }
   if (photo && f.size > REVIEW_PHOTO_MB * 1048576) { problems.push(`${f.name}: photos must be under ${REVIEW_PHOTO_MB} MB`); continue; }
   if (photo && countPhotos() >= REVIEW_MAX_PHOTOS) { problems.push(`Up to ${REVIEW_MAX_PHOTOS} photos per review`); continue; }
   if (video && countVideos() >= 1) { problems.push("One video per review"); continue; }
   if (video && f.size > REVIEW_VIDEO_MB * 1048576) { problems.push(`${f.name}: videos must be under ${REVIEW_VIDEO_MB} MB`); continue; }
   if (video) {
    const secs = await videoSeconds(f);
    if (!(secs <= REVIEW_VIDEO_SECONDS + 0.5)) { problems.push(`${f.name}: keep videos to ${REVIEW_VIDEO_SECONDS} seconds`); continue; }
   }
   added.push(f);
  }
  file.value = "";
  paintPreviews();
  say(status, problems.length ? [...new Set(problems)].join(". ") + "." : "", problems.length ? "error" : undefined);
 });
 paintPreviews();

 const actions = el("div", "review-form-actions");
 const submit = el("button", "button small", current ? "Save changes" : "Post review"); submit.type = "submit";
 actions.append(submit);
 if (current) actions.append(smallButton("Cancel", () => refreshReviews(r, drawer), "button small quiet"));
 const status = statusLine();
 form.append(stars, tagBox, note, mediaRow, actions, status);

 form.addEventListener("submit", e => {
  e.preventDefault();
  const picked = form.querySelector(`input[name="${uid}-stars"]:checked`);
  if (!picked) { say(status, "Tap a star to rate it first.", "error"); stars.querySelector("input").focus(); return; }
  if (!requireSignIn(status, "post a review")) return;
  const tags = [...tagBox.querySelectorAll('[aria-pressed="true"]')].map(b => b.textContent);
  withBusy(submit, added.length ? "Uploading…" : "Saving…", async () => {
   try {
    const names = kept.slice();
    for (const f of added) {
     const fd = new FormData(); fd.append("file", f);
     const up = await api(`/restaurants/${encodeURIComponent(rid)}/reviews/photo`, { method: "POST", body: fd });
     if (up && up.photoReference) names.push(up.photoReference);
    }
    added = [];
    // "" (not null) when everything was removed, so an edit can clear the media
    await api(`/restaurants/${encodeURIComponent(rid)}/reviews`, {
     method: "POST", body: { starRating: Number(picked.value), comment: joinReviewComment(tags, note.value), photoReference: names.join(",") || (current ? "" : null) }
    });
    await refreshReviews(r, drawer);
    say(drawer.querySelector(".reviews-mine").appendChild(statusLine()), current ? "Review updated." : "Thanks! Your review is posted.", "ok");
   } catch (err) { say(status, err.message, "error"); }
  });
 });
 box.replaceChildren(form);
}

function deleteMyReview(r, drawer) {
 const rid = r.id || r.restaurantId;
 const box = drawer.querySelector(".reviews-mine");
 confirmRow(box, "Delete your review of this place?", "Yes, delete", async row => {
  try {
   await api(`/restaurants/${encodeURIComponent(rid)}/reviews/mine`, { method: "DELETE" });
   row.remove();
   await refreshReviews(r, drawer);
  } catch (err) { row.remove(); say(box.appendChild(statusLine()), err.message, "error"); }
 });
}

// ---------- Module 3: Review Intelligence (P1) ----------
async function loadReviewSummary(r, card) {
 let box = card.querySelector(".review-summary");
 if (box) { box.remove(); return; }
 box = el("div", "review-summary");
 box.setAttribute("aria-live", "polite");
 box.append(el("p", "ai-note", "Summarising written reviews..."));
 card.append(box);
 try {
  const res = await api(`/ai/restaurant/${encodeURIComponent(r.id || r.name)}/review-summary`) || {};
  box.replaceChildren(el("strong", null, res.message || "Review summary"));
  if (res.ok && Array.isArray(res.aspects) && res.aspects.length) {
   res.aspects.forEach(a => {
    const line = el("p", "review-aspect");
    line.append(el("span", "sentiment " + (a.sentiment || ""), String(a.sentiment || "").toUpperCase()), el("span", null, ` ${a.aspect}: ${a.finding}`));
    box.append(line);
   });
  } else if (res.ok) {
   box.append(el("p", "ai-note", "Nothing to summarise yet. Write the first review!"));
  }
 } catch (err) {
  box.replaceChildren(el("p", "ai-note", `Summary unavailable (${err.message}).`));
 }
}

// ---------- spec v3: Home craving hero (filters Food directly + optional Ask AI) ----------
$("craving-form").addEventListener("submit", e => {
 e.preventDefault();
 const v = $("craving-input").value.trim();
 applyCravingLocally(v);
});
if ($("craving-ask-btn")) {
 $("craving-ask-btn").addEventListener("click", () => {
  const v = $("craving-input").value.trim();
  if (typeof sendToAssistant === "function") {
   assistantToggle(true, { noFocus: true });
   if (v) sendToAssistant(v);
  }
 });
}
document.querySelectorAll(".craving-chips [data-craving]").forEach(b => b.addEventListener("click", () => {
 $("craving-input").value = b.dataset.craving;
 applyCravingLocally(b.dataset.craving);
}));

function applyCravingLocally(text) {
 setFoodSearchType("restaurant");
 foodAutoLoaded = true;
 if (!text) { resetFoodFilters(); return; }
 $("cuisine").value = "";
 if ($("area-filter")) $("area-filter").value = "";
 $("budget").value = "";
 $("budget-min").value = "";
 $("rating").value = "";

 let remaining = text;
 const budgetM = /\b(?:under|below|max|<=?)\s*(?:rm\s*)?(\d+(?:\.\d+)?)\b/i.exec(remaining)
  || /\brm\s*(\d+(?:\.\d+)?)\b/i.exec(remaining);
 if (budgetM) {
  $("budget").value = budgetM[1];
  remaining = remaining.replace(budgetM[0], " ");
 }
 const rateM = /\b(?:rated|rating|above|>=?)\s*(\d(?:\.\d+)?)\b/i.exec(remaining);
 if (rateM) {
  const val = Number(rateM[1]);
  $("rating").value = val >= 4.5 ? "4.5" : val >= 4 ? "4" : val >= 3 ? "3" : "";
  remaining = remaining.replace(rateM[0], " ");
 }
 const area = typeof findAreaInText === "function" ? findAreaInText(text) : null;
 if (area && $("area-filter")) {
  $("area-filter").value = area;
  remaining = remaining.replace(new RegExp(area.replace(/[.*+?^${}()|[\]\\]/g, "\\$&"), "i"), " ");
 }
 const cuisines = ["Malaysian", "Malay", "Mamak", "Indian", "Chinese", "Japanese", "Korean", "Thai", "Vietnamese", "Western", "Italian", "Pizza", "Burger", "Fast food", "Middle Eastern", "Vegetarian", "Seafood", "Cafe"];
 const hitCuisine = cuisines.find(c => new RegExp("\\b" + c.replace(/\s+/g, "\\s+") + "\\b", "i").test(remaining));
 if (hitCuisine) {
  $("cuisine").value = hitCuisine;
  remaining = "";
 }
 const cleanQuery = remaining.replace(/\b(food|lunch|dinner|breakfast|supper|affordable|and|above|spots?|places?|near|around)\b/gi, " ").replace(/\s+/g, " ").trim();
 runRestaurantSearch(cleanQuery || null);
}

// ---------- spec v3 #6: dynamic, personalised greeting lines ----------
(function(){
  const LINES = {
    guest: {
      morning: [
        ["What are you craving?", "Discover great food beyond campus. Find someone to go with."],
        ["Breakfast plans?", "Nasi lemak starts the day right. Find yours."],
        ["Morning makan?", "Tell us what you feel like. We'll find it and someone to go with."]
      ],
      midday: [
        ["Hungry?", "Explore your next lunch spot beyond campus."],
        ["Makan where ah?", "Lunch fills fast around campus. Tell us what you feel like."],
        ["No idea what to eat?", "Describe a craving and filter spots near UM."]
      ],
      evening: [
        ["Dinner plans?", "Evening rides fill fast. Plan ahead."],
        ["Supper plans?", "Late-night mamak runs best with company."],
        ["Tonight's makan?", "Tell us where and when. We'll find a ride too."]
      ]
    },
    user: {
      morning: [
        ["Good morning, {name}.", "Your tastes are remembered, so good picks come faster."],
        ["Breakfast, {name}?", "Based on your notes: {tastes}."],
        ["{name}, morning makan?", "Try one of your usuals or something new."]
      ],
      midday: [
        ["What are you craving, {name}?", "Your tastes are remembered, so good picks come faster."],
        ["Hungry, {name}?", "Based on your notes: {tastes}. Want more like that?"],
        ["{name}, lunch plans?", "Tell us where and when. We'll find a ride too."]
      ],
      evening: [
        ["{name}, dinner plans?", "Tell us where and when. We'll find a ride too."],
        ["Supper run, {name}?", "Late spots hit different with company."],
        ["Back for makan, {name}?", "Try one of your usuals or something new."]
      ]
    }
  };
  const hour = new Date().getHours();
  function dayPart(){ return hour >= 5 && hour < 11 ? "morning" : hour < 18 ? "midday" : "evening"; }
  function pick(arr){ return arr[Math.floor(Math.random()*arr.length)]; }
  async function renderDynamicHero(){
    let me = null;
    try { me = await api("/auth/me", {}) || {}; } catch (e) {}
    const part = dayPart();
    let line;
    if(me && me.studentId) {
      let tastes = "";
      try {
        const prefs = await api("/ai/preferences?userId=" + encodeURIComponent(me.studentId)) || {};
        const s = prefs.summary || {};
        const tags = [].concat(s.likes || [], s.diet || [], s.budgetLabel ? [s.budgetLabel] : [], s.vibes || []).filter(Boolean);
        tastes = tags.slice(0, 2).join(" · ");
      } catch (e) {}
      line = pick(LINES.user[part]);
      line = [line[0].replace("{name}", me.displayName || me.studentId), line[1].replace("{tastes}", tastes || "your saved tastes")];
    } else {
      line = pick(LINES.guest[part]);
    }
    $("craving-sub").textContent = `${line[0]} ${line[1]}`;
  }
  try {
    const off = localStorage.getItem("fnf_dynamic_greetings") === "off";
    if(!off) renderDynamicHero();
  } catch (e) { renderDynamicHero(); }
})();
