// app.js — Food Discovery, Student Reviews, Public Transport Guidance, and Dynamic Hero.
"use strict";

let foodAutoLoaded = false;
const FOOD_PAGE_SIZE = 24;

window.addEventListener("load", () => {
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
  radiusKm: $("radius")?.value ? Number($("radius").value) : 10,
  halalOnly: $("halal-only")?.checked || null
 };
}

let foodSearchSeq = 0;
async function runRestaurantSearch(extraQuery) {
 const seq = ++foodSearchSeq; // typing fires several searches: only the newest one may draw
 const btn = $("search-form")?.querySelector('button[type="submit"]');
 await withBusy(btn, "Searching…", async () => {
  say($("search-status"), "Searching off-campus spots within 10 km of UM…");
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
    box.append(batch);
    if (shown < list.length) {
     more.textContent = `Show more (${list.length - shown} left)`;
     box.append(more);
    }
   };
   more.addEventListener("click", renderNext);
   renderNext();
   say($("search-status"), relaxed
    ? `Showing ${list.length} alternative spot(s). Exact filters didn't match — check each card's price and rating.`
    : `Found ${exact.length} off-campus restaurant(s)${body.keyword ? ` matching "${body.keyword}"` : ""} within ${body.radiusKm || 10} km of UM`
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
 if ($("radius")) $("radius").value = "10";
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
 const rm = n => n.toLocaleString("en-MY", { maximumFractionDigits: 2 });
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
 const fallback = el("span", "restaurant-photo-fallback", isDemo ? "Demo photo unavailable" : "Photo unavailable");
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
 }
 return frame;
}

function restaurantCard(r, isAlternative) {
 const card = el("article", "card restaurant-card" + (isAlternative ? " is-alt" : ""));
 const isDemo = isDemoRestaurant(r);
 const demoInfo = isDemo ? DEMO_RESTAURANT_PRESENTATION[r.id || r.restaurantId] : null;
 const info = el("div", "restaurant-info");
 const heading = el("div", "restaurant-card-heading");
 heading.append(el("h3", null, r.name || "Unnamed"));
 const badges = el("div", "restaurant-badges");
 if (isAlternative) badges.append(el("span", "pill pill-full", "Alternative"));
 if (isDemo) badges.append(el("span", "badge", "Demo data"));
 if (r.halal === "HALAL" || r.halal === "NOT_HALAL") {
  const tag = el("span", "badge halal-badge" + (r.halal === "HALAL" ? " is-halal" : " is-not-halal"),
   r.halal === "HALAL" ? "Halal (OSM tag)" : "Not halal (OSM tag)");
  tag.title = "Tagged by OpenStreetMap contributors. Not a JAKIM certificate: check at the shop.";
  badges.append(tag);
 }
 if (badges.childNodes.length) heading.append(badges);

 const subParts = [r.cuisine || "Cuisine not listed", r.zoneName ? `${r.zoneName} (approx. area)` : null, distanceFromUmText(r)].filter(Boolean);
 info.append(heading, el("p", "muted restaurant-cuisine", subParts.join(" · ")));
 if (isAlternative && r.matchExplanation) info.append(el("p", "restaurant-why", r.matchExplanation));

 // Only facts we actually know are shown; the unknown ones are named once in a quiet line.
 const facts = el("dl", "restaurant-facts");
 const unknown = [];
 const price = priceRangeText(r) || r.priceRange || (r.priceLevel != null && Number.isFinite(Number(r.priceLevel)) && Number(r.priceLevel) > 0
  ? `RM ${Number(r.priceLevel).toLocaleString("en-MY", { maximumFractionDigits: 1 })}` : null);
 if (price) facts.append(restaurantFact(isDemo ? "Typical dish" : "Price", price, "price"));
 else unknown.push("price");

 const ratingRecord = r.externalRating && typeof r.externalRating === "object" ? r.externalRating : null;
 const ratingValue = Number(ratingRecord ? ratingRecord.value ?? ratingRecord.rating : r.externalRating);
 const hasRating = r.externalRating != null && Number.isFinite(ratingValue) && ratingValue > 0;
 const ratingSource = isDemo ? "Demo rating" : ratingRecord?.source || r.externalRatingSource || "External";
 if (hasRating) facts.append(restaurantFact("Rating", `★ ${ratingValue.toFixed(1)} / 5 · ${ratingSource}`, "rating"));
 else unknown.push("rating");

 const actualHours = Array.isArray(r.openingHours) ? r.openingHours.filter(Boolean).join(" · ")
  : typeof (r.openingHours || r.hours) === "string" ? String(r.openingHours || r.hours).trim() : "";
 if (actualHours) facts.append(restaurantFact("Hours", actualHours, "hours"));
 else if (demoInfo?.hours) facts.append(restaurantFact("Hours", `Illustrative · ${demoInfo.hours}`, "hours"));
 else unknown.push("hours");

 const address = r.address || r.location || "";
 const mapUrl = isDemo && Number.isFinite(Number(r.latitude)) && Number.isFinite(Number(r.longitude))
  ? `https://www.google.com/maps/search/?api=1&query=${encodeURIComponent(`${r.latitude},${r.longitude}`)}`
  : safeUrl(r.mapUrl);
 const location = address || mapUrl ? restaurantFact("Location", address || "", "location") : null;
 if (!location) unknown.push("address");
 if (mapUrl && location) {
  const mapLink = el("a", "restaurant-map-link", "Open map");
  mapLink.href = mapUrl;
  mapLink.setAttribute("aria-label", `Open map for ${r.name || "restaurant"}`);
  mapLink.target = "_blank";
  mapLink.rel = "noopener noreferrer";
  location.querySelector("dd").append(address ? " " : "", mapLink);
 }
 if (location) facts.append(location);
 if (facts.childNodes.length) info.append(facts);
 if (unknown.length) info.append(el("p", "restaurant-unknown", `Not known yet: ${unknown.join(", ")}`));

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
 const save = el("button", "button small outline", "Save"); save.type = "button";
 save.disabled = !restaurantId;
 save.setAttribute("aria-label", `Save ${r.name || restaurantId || "restaurant"} to My tastes`);
 save.addEventListener("click", () => {
  if (!requireSignIn(status, "save a favourite")) return;
  withBusy(save, "Saving…", async () => {
   try {
    const result = await saveFavourite({ ...r, id: restaurantId });
    say(status, result && result.duplicate ? `${r.name || restaurantId} is already a favourite.` : `Saved ${r.name || restaurantId} to My tastes.`, "ok");
   } catch (err) { say(status, err.message, "error"); }
  });
 });
 const plan = el("button", "button small outline", "Plan a trip"); plan.type = "button";
 plan.setAttribute("aria-label", `Plan a trip to ${r.name || "this restaurant"}`);
 plan.addEventListener("click", () => prefillPlanFromRestaurant(r));

 const reviewsBtn = el("button", "button small outline", "Reviews"); reviewsBtn.type = "button";
 reviewsBtn.disabled = !restaurantId;
 reviewsBtn.setAttribute("aria-label", `Read or write student reviews for ${r.name || "this restaurant"}`);
 reviewsBtn.addEventListener("click", () => toggleReviewsDrawer(r, card));

 const rev = el("button", "button small quiet", "AI summary"); rev.type = "button";
 rev.setAttribute("aria-label", `Get AI review summary for ${r.name || "this restaurant"}`);
 rev.addEventListener("click", () => withBusy(rev, "Summarising…", () => loadReviewSummary(r, card)));

 actions.append(save, plan, reviewsBtn, rev);
 card.append(actions);
 if (review) card.append(review);
 card.append(status);
 return card;
}

// ---------- Internal Reviews Drawer (GET/POST /api/restaurants/{id}/reviews) ----------
async function toggleReviewsDrawer(r, card) {
 const existing = card.querySelector(".reviews-drawer");
 if (existing) { existing.remove(); return; }
 const rid = r.id || r.restaurantId;
 const drawer = el("section", "reviews-drawer");
 drawer.setAttribute("aria-label", `Student reviews for ${r.name || rid}`);
 const head = el("div", "reviews-head");
 head.append(el("strong", null, "Student reviews"), el("span", "muted", "Internal ratings (separate from external ratings)"));
 drawer.append(head);

 const listBox = el("div", "reviews-list");
 listBox.append(el("p", "muted", "Loading reviews…"));
 drawer.append(listBox);

 const form = el("form", "review-write-form");
 form.noValidate = true;
 const row = el("div", "review-write-row");
 const ratingSel = el("select");
 ratingSel.setAttribute("aria-label", "Star rating");
 [[5, "★★★★★ (5)"], [4, "★★★★☆ (4)"], [3, "★★★☆☆ (3)"], [2, "★★☆☆☆ (2)"], [1, "★☆☆☆☆ (1)"]].forEach(([val, lbl]) => {
  const o = el("option", null, lbl); o.value = String(val);
  ratingSel.append(o);
 });
 const commentInput = el("input");
 commentInput.placeholder = "Optional short note (e.g. fast service, generous portion)…";
 commentInput.maxLength = 500;
 const submitBtn = el("button", "button small", "Post review");
 submitBtn.type = "submit";
 row.append(ratingSel, commentInput, submitBtn);
 const formStatus = statusLine();
 form.append(row, formStatus);

 form.addEventListener("submit", e => {
  e.preventDefault();
  if (!requireSignIn(formStatus, "post a review")) return;
  withBusy(submitBtn, "Posting…", async () => {
   try {
    await api(`/restaurants/${encodeURIComponent(rid)}/reviews`, {
     method: "POST",
     body: { starRating: Number(ratingSel.value), comment: commentInput.value.trim() || null }
    });
    commentInput.value = "";
    say(formStatus, "Review saved.", "ok");
    await refreshReviewsList(rid, listBox);
   } catch (err) {
    say(formStatus, err.message, "error");
   }
  });
 });
 drawer.append(form);
 card.append(drawer);
 await refreshReviewsList(rid, listBox);
}

async function refreshReviewsList(rid, listBox) {
 try {
  const items = await api(`/restaurants/${encodeURIComponent(rid)}/reviews`);
  const list = Array.isArray(items) ? items : [];
  listBox.replaceChildren();
  if (list.length === 0) {
   listBox.append(el("p", "muted", "No internal student reviews yet — be the first to rate it."));
   return;
  }
  const avg = list.reduce((s, x) => s + Number(x.starRating || 0), 0) / list.length;
  listBox.append(el("p", "reviews-avg", `Internal average: ★ ${avg.toFixed(1)} / 5 (${list.length} ${list.length === 1 ? "review" : "reviews"})`));
  list.slice(0, 6).forEach(rv => {
   const item = el("div", "review-item");
   const stars = "★".repeat(Math.max(1, Math.min(5, Number(rv.starRating || 0))));
   const top = el("div", "review-item-top");
   top.append(el("span", "review-stars", stars), el("span", "muted", rv.timestamp ? friendlyDateTime(rv.timestamp) : ""));
   item.append(top);
   if (rv.comment) item.append(el("p", "review-comment", rv.comment));
   listBox.append(item);
  });
 } catch (err) {
  listBox.replaceChildren(el("p", "status status-error", `Couldn't load reviews: ${err.message}`));
 }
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

// ---------- public transport directions ----------
$("transport-form").addEventListener("submit", async e => {
 e.preventDefault();
 const btn = e.target.querySelector("button");
 const q = new URLSearchParams({ origin: $("transport-origin").value, destination: $("transport-destination").value });
 const box = $("transport-result");
 await withBusy(btn, "Loading…", async () => {
  box.replaceChildren(el("p", "muted", "Checking UM transit routes…"));
  try {
   const r = await api(`/transport/directions?${q}`) || {};
   box.replaceChildren();
   if (r.summary) box.append(el("p", "transport-summary", r.summary));
   if (Array.isArray(r.steps) && r.steps.length) {
    const ol = el("ol", "transport-steps");
    r.steps.forEach(step => ol.append(el("li", null, String(step))));
    box.append(ol);
   }
   const url = safeUrl(r.directionsUrl);
   if (url) {
    const a = el("a", "button small outline transport-maps-btn", "Open live transit in Google Maps");
    a.href = url; a.target = "_blank"; a.rel = "noopener noreferrer";
    box.append(a);
   }
  } catch (err) {
   box.replaceChildren(el("p", "status status-error", err.message));
  }
 });
});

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
        ["No idea what to eat?", "Describe a craving and filter spots within 10 km."]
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
