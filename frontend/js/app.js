// app.js — Discover (restaurant search, Members 1–3) and public-transport sections.
// Same endpoints as before; the old User ID boxes are gone (shared sign-in lives in auth.js).
"use strict";

window.addEventListener("load", () => {
 const embedded = document.documentElement.dataset.embedded;
 if (embedded === "account" && !currentUser() && !authPanelOpen()) openAuthPanel();
 if (embedded === "assistant" && document.getElementById("assistant-toggle").getAttribute("aria-expanded") !== "true") document.getElementById("assistant-toggle").click();
});

$("search-form").addEventListener("submit", async e => {
 e.preventDefault();
 const btn = e.target.querySelector("button");
 await withBusy(btn, "Searching…", async () => {
  say($("search-status"), "Searching...");
  const q = new URLSearchParams();
  if ($("cuisine").value) q.set("cuisine", $("cuisine").value);
  if ($("budget-min").value) q.set("minBudget", $("budget-min").value);
  if ($("budget").value) q.set("maxBudget", $("budget").value);
  if ($("rating").value) q.set("minimumRating", $("rating").value);
  if ($("radius").value) q.set("radiusKm", $("radius").value);
  try {
   const items = await api(`/restaurants?${q}`);
   const list = Array.isArray(items) ? items : [];
   const box = $("restaurant-results");
   box.replaceChildren();
   if (list.length === 0) box.append(el("p", "", "No restaurants matched. Try relaxing your filters."));
   list.forEach(r => { rememberRestaurant(r); box.append(restaurantCard(r)); });
   say($("search-status"), `Loaded ${list.length} restaurant(s). Exact matches first; check each card for what matched.`);
  } catch (err) { say($("search-status"), `Restaurant search is not fully implemented yet: ${err.message}`); }
 });
});

function restaurantCard(r) {
 const card = el("article", "card");
 card.append(el("h3", null, r.name || "Unnamed"), el("p", null, [r.cuisine, r.address].filter(Boolean).join(" · ")));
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


// ---------- spec v3: Home craving hero (AI fills filters + records to home conversation) ----------
document.getElementById("craving-form").addEventListener("submit", e => {
 e.preventDefault();
 const v = document.getElementById("craving-input").value.trim();
 if(v) runCraving(v);
});
document.querySelectorAll(".craving-chips [data-craving]").forEach(b => b.addEventListener("click", () => runCraving(b.dataset.craving)));
function runCraving(text){
 // AI interprets the craving into filters (fast path: also fire the manual search so results show <10s)
 if(typeof sendToAssistant === "function"){
  assistantToggle(true, {noFocus:true});
  sendToAssistant(text);
 } else {
  document.getElementById("cuisine").value = text;
  document.getElementById("search-form").requestSubmit();
 }
}



// ---------- spec v3 #6: dynamic, personalised greeting lines (never static) ----------
(function(){
  // time-of-day line pools: breakfast (5–10), lunch (11–14), tea (15–17), dinner (18–21), supper (22–4)
  const LINES = {
    guest: {
      morning: [
        ["What are you craving?", "Discover great food beyond campus. Find someone to go with."],
        ["Breakfast plans?", "Nasi lemak starts the day right — find yours."],
        ["Morning makan?", "Tell us what you feel like — we'll find it and someone to go with."],
      ],
      midday: [
        ["Hungry?", "Explore your next lunch spot beyond campus."],
        ["Makan where ah?", "Lunch fills fast around campus — tell us what you feel like."],
        ["No idea what to eat?", "That's fine — describe a mood, we'll do the rest."],
      ],
      evening: [
        ["Dinner plans?", "Evening rides fill fast — plan ahead."],
        ["Supper plans?", "Late-night mamak runs best with company."],
        ["Tonight's makan?", "Tell us where and when — we'll find a ride too."],
      ],
    },
    user: {
      morning: [
        ["Good morning, {name}.", "Your tastes are remembered — good picks come faster now."],
        ["Breakfast, {name}?", "Based on your notes: {tastes}."],
        ["{name}, morning makan?", "Try one of your usuals or something new."],
      ],
      midday: [
        ["What are you craving, {name}?", "Your tastes are remembered — good picks come faster now."],
        ["Hungry, {name}?", "Based on your notes: {tastes}. Want more like that?"],
        ["{name}, lunch plans?", "Tell us where and when — we'll find a ride too."],
      ],
      evening: [
        ["{name}, dinner plans?", "Tell us where and when — we'll find a ride too."],
        ["Supper run, {name}?", "Late spots hit different with company."],
        ["Back for makan, {name}?", "Try one of your usuals or something new."],
      ],
    },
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
        tastes = (prefs.map ? prefs.map(p => p[1]).filter(Boolean).slice(0,2).join(" · ") : "") || "";
      } catch (e) {}
      line = pick(LINES.user[part]);
      line = [line[0].replace("{name}", me.displayName || me.studentId), line[1].replace("{tastes}", tastes || "your saved tastes")];
    } else {
      line = pick(LINES.guest[part]);
    }
    $("food-title").textContent = line[0];
    $("craving-sub").textContent = line[1];
  }
  // only when the setting allows it (default on)
  try {
    const off = localStorage.getItem("fnf_dynamic_greetings") === "off";
    if(!off) renderDynamicHero();
  } catch (e) { renderDynamicHero(); }
})();
