// app.js — Discover (restaurant search, Members 1–3) and public-transport sections.
// Same endpoints as before; the old User ID boxes are gone (shared sign-in lives in auth.js).
"use strict";

window.addEventListener("load", () => {
 const embedded = document.documentElement.dataset.embedded;
 if (embedded === "account" && !currentUser() && !authPanelOpen()) openAuthPanel();
 if (embedded === "assistant" && document.getElementById("assistant-toggle").getAttribute("aria-expanded") !== "true") document.getElementById("assistant-toggle").click();
});

api("/restaurants/cuisines").then(cuisines => {
 if (!Array.isArray(cuisines)) return;
 $("cuisine-list").replaceChildren(...cuisines.map(tag => {
  const option = document.createElement("option");
  option.value = tag;
  return option;
 }));
}).catch(() => { /* The existing input still accepts typed cuisines. */ });

$("search-form").addEventListener("submit", async e => {
 e.preventDefault();
 const btn = e.target.querySelector("button");
 await withBusy(btn, "Searching…", async () => {
  say($("search-status"), "Searching...");
  const q = new URLSearchParams();
  if ($("cuisine").value) q.set("cuisine", $("cuisine").value);
  if ($("budget").value) q.set("maxBudget", $("budget").value);
  if ($("rating").value) q.set("minimumRating", $("rating").value);
  try {
   const items = await api(`/restaurants?${q}`);
   const list = Array.isArray(items) ? items : [];
   const box = $("restaurant-results");
   box.replaceChildren();
   if (list.length === 0) box.append(el("p", "", "No restaurants matched. Try relaxing your filters."));
   const more = el("button", "button", "Show more");
   more.type = "button";
   let offset = 0;
   const renderNext = () => {
    more.remove();
    const batch = document.createDocumentFragment();
    for (const r of list.slice(offset, offset + 24)) { rememberRestaurant(r); batch.append(restaurantCard(r)); }
    offset += 24;
    box.append(batch);
    if (offset < list.length) box.append(more);
   };
   more.onclick = renderNext;
   renderNext();
   say($("search-status"), `Loaded ${list.length} restaurant(s). Exact matches first; check each card for what matched.`);
  } catch (err) { say($("search-status"), `Restaurant search is not fully implemented yet: ${err.message}`); }
 });
});

function restaurantCard(r) {
 const card = el("article", "card");
 const fallback = el("span", "photo-fallback", "Photo unavailable");
 const photo = el("div", "photo");
 const src = safeUrl(r.photoUrl);
 if (src) {
  const image = el("img");
  image.alt = r.name || "Restaurant";
  image.loading = "lazy";
  const credit = r.photoAttribution ? el("small", "badge", r.photoAttribution) : null;
  image.onerror = () => { image.hidden = true; fallback.hidden = false; if (credit) credit.hidden = true; };
  fallback.hidden = true;
  image.src = src;
  photo.append(image);
  if (credit) photo.append(credit);
 }
 photo.append(fallback);
 const range = r.minPriceRM == null || r.maxPriceRM == null ? "Price unavailable"
  : (r.minPriceRM === 0 ? "Up to RM" + r.maxPriceRM : "RM" + r.minPriceRM + "–RM" + r.maxPriceRM) + (r.priceMatchType === "CHAIN_ESTIMATE" ? " (chain estimate)" : "");
 card.append(photo, el("h3", null, r.name || "Unnamed"), el("p", null, r.cuisine || "Cuisine unspecified"),
  el("p", null, range), el("p", null, r.zoneName || "Zone unavailable"));
 const details = el("button", "button", "Details"); details.type = "button";
 details.addEventListener("click", () => openDetail(r));
 // Module 3: review intelligence summary button on each restaurant
 const rev = el("button", "button outline", "AI review summary"); rev.type = "button";
 rev.addEventListener("click", () => withBusy(rev, "Summarising…", () => loadReviewSummary(r, card)));
 card.append(details, rev);
 card.addEventListener("click", e => { if (!e.target.closest("button, a")) openDetail(r); });
 return card;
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
   box.append(el("p", "ai-note", "Nothing to summarise yet — write the first review!"));
  }
 } catch (err) {
  box.replaceChildren(el("p", "ai-note", `Summary unavailable (${err.message}).`));
 }
}

function openDetail(r) {
 $("search-detail").hidden = false;
 const body = $("restaurant-detail-body");
 const st = statusLine();
 const plan = el("button", "button", "Plan a trip to this restaurant"); plan.type = "button";
 plan.addEventListener("click", () => prefillPlanFromRestaurant(r));
 // module 5: saves a taste note "Favourite restaurant: <name>" carrying the restaurant id (fav tag)
 const fav = el("button", "button outline", "★ Save as favourite"); fav.type = "button";
 fav.disabled = !r.id;
 fav.addEventListener("click", () => {
  if (!requireSignIn(st, "save a favourite")) return;
  withBusy(fav, "Saving…", async () => {
   try {
    const res = await saveFavourite(r);
    say(st, res && res.duplicate ? `${r.name || r.id} is already one of your favourites.` : `Saved ${r.name || r.id} as a favourite — it's in My tastes.`, "ok");
   }
   catch (err) { say(st, err.message, "error"); }
  });
 });
 const actions = el("div", "form-actions");
 actions.append(plan, fav);
 body.replaceChildren(
  el("h4", null, r.name || "Unnamed"),
  el("p", null, [r.cuisine, r.address].filter(Boolean).join(" · ") || "No details available."),
  el("p", "ai-note", "Reviews, menus and photos are shown here by Members 2 and 3's endpoints when available."),
  actions, st);
 $("search-detail").scrollIntoView({ behavior: "smooth", block: "nearest" });
}
$("search-detail-close").addEventListener("click", () => { $("search-detail").hidden = true; });

// ---------- public transport directions ----------
$("transport-form").addEventListener("submit", async e => {
 e.preventDefault();
 const btn = e.target.querySelector("button");
 const q = new URLSearchParams({ origin: $("transport-origin").value, destination: $("transport-destination").value });
 const box = $("transport-result");
 await withBusy(btn, "Loading…", async () => {
  box.textContent = "Loading directions...";
  try {
   const r = await api(`/transport/directions?${q}`) || {};
   box.replaceChildren(el("p", null, r.summary || ""));
   const url = safeUrl(r.directionsUrl);
   if (url) {
    const a = el("a", null, "Open Google Maps directions");
    a.href = url; a.target = "_blank"; a.rel = "noopener noreferrer";
    box.append(a);
   }
  } catch (err) { box.textContent = err.message; }
 });
});
