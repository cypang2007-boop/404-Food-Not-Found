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
function setFoodSearchType(type) {
 const isMall = type === "mall";
 $("food-search-type").value = type;
 $("search-form").hidden = isMall;
 $("food-filters-title").textContent = isMall ? "Malls within about 5 km of UM" : "Filter off-campus spots within 10 km";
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
 if ($("food-search-type").value === "mall") {
  await showMallResults($("name-search").value, () => seq === foodSearchSeq);
  return;
 }
 const btn = $("search-form")?.querySelector('button[type="submit"]');
 await withBusy(btn?.disabled ? null : btn, "Searching…", async () => {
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
 const website = /^https?:\/\/\S+$/i.test(r.website || "") ? safeUrl(r.website) : null;
 if (website) {
  const websiteFact = restaurantFact("Website");
  const websiteLink = el("a", null, "Visit website");
  websiteLink.href = website;
  websiteLink.target = "_blank";
  websiteLink.rel = "noopener noreferrer";
  websiteFact.querySelector("dd").append(websiteLink);
  facts.append(websiteFact);
 }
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

 // Rides to this place or within its ~300 m drop-off (only for places the dataset clusters)
 const rideBtn = el("button", "button small outline", "Rides here"); rideBtn.type = "button";
 rideBtn.hidden = isDemo || !restaurantId || !r.clusterId || typeof findRidesToRestaurant !== "function";
 rideBtn.setAttribute("aria-label", `Rides going to ${r.name || "this restaurant"} or within a short walk`);
 rideBtn.addEventListener("click", () => findRidesToRestaurant({ ...r, id: restaurantId }));

 actions.append(save, plan, rideBtn, reviewsBtn, rev);
 card.append(actions);
 if (review) card.append(review);
 card.append(status);
 return card;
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

async function toggleReviewsDrawer(r, card) {
 const existing = card.querySelector(".reviews-drawer");
 if (existing) { existing.remove(); return; }
 const rid = r.id || r.restaurantId;
 const drawer = el("section", "reviews-drawer");
 drawer.setAttribute("aria-label", `Student reviews for ${r.name || rid}`);
 const head = el("div", "reviews-head");
 head.append(el("h3", null, "Student reviews"), el("p", "muted", "From UM students on this app. Separate from Google ratings."));
 const listBox = el("div", "reviews-list");
 listBox.append(el("p", "muted", "Loading reviews…"));
 drawer.append(head, el("div", "reviews-summary"), el("div", "reviews-mine"), listBox);
 card.append(drawer);
 await refreshReviews(r, drawer);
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
  mineBox.append(el("p", "muted", list.length ? "Been here? Add your rating, photos or a short video." : "No reviews yet. Been here? Be the first to rate it."),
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

// ---------- public transport directions ----------
let transportRequest = 0;
let transportMall;
$("transport-destination").addEventListener("input", () => { transportMall = undefined; });
$("transport-form").addEventListener("submit", e => {
 e.preventDefault();
 showTransportDirections(transportMall);
});

async function showTransportDirections(mall, btn = $("transport-form").querySelector("button")) {
 if (btn.disabled) return;
 transportMall = mall;
 const request = ++transportRequest;
 const q = new URLSearchParams({ origin: $("transport-origin").value, destination: $("transport-destination").value });
 const box = $("transport-result");
 if (mall) {
  q.set("destinationLat", mall.latitude);
  q.set("destinationLon", mall.longitude);
 }
 const mapsTarget = mall && new URLSearchParams({ api: "1", origin: q.get("origin") || "Universiti Malaya",
  destination: [mall.latitude, mall.longitude].join(","), travelmode: "transit" });
 const mapsHref = mall && "https://www.google.com/maps/dir/?" + mapsTarget;
 await withBusy(btn, "Loading…", async () => {
  box.replaceChildren(el("p", "muted", "Checking UM transit routes…"));
  try {
   const r = await api(`/transport/directions?${q}`) || {};
   if (request !== transportRequest) return;
   box.replaceChildren();
   if (r.summary) box.append(el("p", "transport-summary", r.summary));
   if (Array.isArray(r.steps) && r.steps.length) {
    const ol = el("ol", "transport-steps");
    r.steps.forEach(step => ol.append(el("li", null, String(step))));
    box.append(ol);
   }
   const url = safeUrl(mapsHref || r.directionsUrl);
   if (url) box.append(mallExternalLink(url, "Open live transit in Google Maps"));
  } catch (err) {
   if (request !== transportRequest) return;
   box.replaceChildren(el("p", "status status-error", err.message));
   if (mapsHref) box.append(mallExternalLink(mapsHref, "Open live transit in Google Maps"));
  }
 });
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
