// plan.js — Outing Planning Assistant form (origin, destination area, restaurant, time, return note).
"use strict";

// ---------- when: Day · Leaving around · Flexible by (instead of the browser's date-time picker) ----------
/** Fill the day list (next 14 days) and the 15-minute time list; the first time defaults to the next free slot. */
function fillPlanWhen() {
 fillSelect($("plan-day"), upcomingDays(15));
 if (!$("plan-clock").options.length) {
  fillSelect($("plan-clock"), timeSlots());
  const soon = earliestDeparture();
  soon.setMinutes(Math.ceil(soon.getMinutes() / 15) * 15, 0, 0); // up to the next quarter hour
  $("plan-day").value = isoDate(soon);
  $("plan-clock").value = `${pad2(soon.getHours())}:${pad2(soon.getMinutes())}`;
 }
}
fillPlanWhen();
document.addEventListener("fnf:view", e => { if (e.detail && e.detail.view === "plan") fillPlanWhen(); });

let planMall = null;
function setPlanMall(mall) {
 planMall = mall;
 $("plan-destination-label").textContent = mall ? "Mall" : "Destination area";
 $("plan-restaurant-field").hidden = Boolean(mall);
}
$("plan-destination").addEventListener("input", () => {
 if (planMall && $("plan-destination").value !== planMall.name) setPlanMall(null);
});

function prefillPlanFromMall(mall) {
 if (planMall?.id !== mall.id) $("plan-result").replaceChildren();
 setPlanMall(mall);
 $("plan-destination").value = mall.name;
 $("plan-restaurant").value = "";
 $("plan-restaurant-id").value = "";
 say($("plan-status"), "");
 if (typeof rememberPlanDraft === "function") rememberPlanDraft();
 showView("plan");
 $("plan-day").focus({ preventScroll: true });
}

// a hand-typed restaurant name is no longer the restaurant picked in Discover
$("plan-restaurant").addEventListener("input", () => { $("plan-restaurant-id").value = ""; });
// the same suggestions as Rides: picking one keeps its id (exact drop-off, real walk) and fills the area if empty
attachRestaurantSearch($("plan-restaurant"), $("plan-restaurant-list"));
$("plan-restaurant").addEventListener("change", () => {
 const hit = restaurantChoices.get(tidyText($("plan-restaurant").value).toLowerCase());
 if (!hit) return;
 $("plan-restaurant").value = hit.name;
 $("plan-restaurant-id").value = hit.id;
 if (hit.area && !$("plan-destination").value.trim()) $("plan-destination").value = hit.area;
});
/** Plan again to this restaurant (from "Where to eat in SS3?"). */
function planToRestaurant(r) {
 $("plan-restaurant").value = r.name;
 $("plan-restaurant-id").value = r.id;
 planTrip();
}

/** "Plan a trip to this restaurant" from the Discover detail panel. */
function prefillPlanFromRestaurant(r) {
 setPlanMall(null);
 const st = $("plan-status");
 $("plan-restaurant").value = r.name || "";
 $("plan-restaurant-id").value = r.id || "";
 const area = r.destinationArea || r.zoneName || findAreaInText([r.address, r.name].filter(Boolean).join(", "));
 if (area) {
  $("plan-destination").value = area;
  say(st, `Destination set to ${area} for this restaurant. You can edit it.`, "info");
 } else {
  $("plan-destination").value = "";
  say(st, "Couldn't tell the area from the restaurant's address — type the area it's in (e.g. SS2).", "info");
 }
 showView("plan");
 (area ? $("plan-day") : $("plan-destination")).focus({ preventScroll: true });
}

$("plan-form").addEventListener("submit", e => { e.preventDefault(); planTrip(); });

async function planTrip() {
 const st = $("plan-status");
 const destinationArea = $("plan-destination").value.trim().replace(/\s+/g, " ");
 if (destinationArea.length < 2) { showProblem(st, ["plan-destination", "Type the destination area, e.g. SS2 or Bangsar."]); return; }
 const departureDateTime = `${$("plan-day").value}T${$("plan-clock").value}`;
 const dp = departureProblem(departureDateTime);
 if (dp) { showProblem(st, ["plan-clock", dp]); return; }
 const flexMinutes = Number($("plan-flex").value) || 0;
 const body = { destinationArea, departureDateTime, flexMinutes, origin: $("plan-origin").value.trim() || "Universiti Malaya" };
 if (planMall) body.mallId = planMall.id;
 const restaurantName = $("plan-restaurant").value.trim();
 if (restaurantName) body.restaurantName = restaurantName;
 if ($("plan-restaurant-id").value) body.restaurantId = $("plan-restaurant-id").value;
 const note = $("plan-return").value.trim();
 if (note) body.returnNote = note;
 await withBusy($("plan-btn"), "Planning…", async () => {
  say(st, "");
  const box = $("plan-result");
  box.replaceChildren(el("p", "muted", "Planning from verified data…"));
  try {
   const answer = await api("/ai/outing-plan", { method: "POST", body }) || {};
   if ((body.mallId || null) !== (planMall?.id || null)) return;
   if (body.mallId) body.destinationArea = answer.destinationArea;
   renderPlan(answer, body);
   if (typeof rememberPlan === "function") rememberPlan(body, answer);
   if (typeof afterPlan === "function") afterPlan(body);
   // one column (phones, small windows): the result is below the form, so bring it into view
   if (window.matchMedia("(max-width: 1100px)").matches) box.scrollIntoView({ behavior: matchMedia("(prefers-reduced-motion: reduce)").matches ? "auto" : "smooth", block: "start" });
  }
  catch (err) { box.replaceChildren(); say(st, err.message, "error"); }
 });
}

function renderPlan(r, req) {
 const box = $("plan-result");
 box.replaceChildren();
 const ai = r.aiResult || {};
 // 1. the plan in words: the AI's text when it passed both checks, otherwise the summary Java wrote from the same facts
 const story = el("div", "plan-narrative");
 const head = el("div", "plan-story-head");
 head.append(el("h3", "plan-facts-title", "Your plan"));
 const words = ai.ok && ai.narrative ? ai.narrative : r.summary;
 head.append(el("span", "plan-source " + (ai.ok && ai.narrative ? "is-ai" : "is-checked"), ai.ok && ai.narrative ? "AI, checked" : "From our data"));
 story.append(head, planLines(words || "Here are the ways to get there."));
 if (ai.ok && Array.isArray(ai.unresolvedItems) && ai.unresolvedItems.length) {
  const ul = el("ul", "plan-unresolved");
  ai.unresolvedItems.forEach(u => ul.append(el("li", null, String(u))));
  story.append(el("p", "plan-todo", "Still for you to decide:"), ul);
 }
 if (req.returnNote) story.append(el("p", "plan-todo", `Getting back: ${req.returnNote}`));
 box.append(story);
 if (!req.restaurantId && !req.mallId) box.append(placesToEat(r.destinationArea || req.destinationArea, req.restaurantName));
 // 2. map + the three ways there (travel.js). Rides you're already in never appear as options to join.
 const options = Array.isArray(r.carpoolOptions) ? r.carpoolOptions.filter(g => g && g.groupId) : [];
 const mine = myRideNear(req.destinationArea, req.departureDateTime);
 renderTravel(box, r, req, options, mine);
}

/**
 * No restaurant picked: the plan goes to the middle of the area. Offer a few places there (from the restaurant
 * dataset), so one tap re-plans to a real door with its drop-off and walk. Loads after the plan, never blocks it.
 */
// One row per way of getting there. Java's summary already has a line each; an AI text without
// line breaks is split before each way. The closing "estimates" line is shown smaller.
function planLines(text) {
 const box = el("div", "plan-lines");
 const t = String(text).replace(/\s+(?=(?:Ride:|By bus or train:|By public transport:|Driving:|Times and fares\b))/g, "\n");
 t.split(/\n+/).map(s => s.trim()).filter(Boolean).forEach(line => {
  const note = /^Times and fares/.test(line);
  const way = line.match(/^(Ride|By bus or train|By public transport|Driving):\s*/);
  const ride = !way && !note && /\b(ride|rides|riding|join|carpool)\b/i.test(line);
  const row = el("p", "plan-line" + (note ? " is-note" : ""));
  const label = way ? (way[1] === "Driving" ? "Drive" : way[1] === "Ride" ? "Ride" : "Bus & train") : ride ? "Ride" : "";
  if (label) row.append(el("strong", "plan-line-label", label));
  const rest = way ? line.slice(way[0].length) : line;
  row.append(document.createTextNode(rest.charAt(0).toUpperCase() + rest.slice(1)));
  box.append(row);
 });
 return box;
}

function placesToEat(area, typedName) {
 const card = el("section", "plan-places");
 card.setAttribute("aria-label", `Places to eat in ${area}`);
 card.append(el("h3", "plan-facts-title", `Where to eat in ${area}?`),
  el("p", "muted", typedName
   ? `We couldn't match "${typedName}" to a restaurant, so this plan goes to the middle of ${area}. Pick a place for its exact drop-off and walk.`
   : `This plan goes to the middle of ${area}. Pick a place for its exact drop-off and walk.`));
 const list = el("div", "plan-place-list");
 card.append(list);
 api("/restaurants?area=" + encodeURIComponent(area) + "&limit=6").then(rows => {
  const picks = (Array.isArray(rows) ? rows : []).filter(r => r && r.id && r.name).slice(0, 6);
  if (!picks.length) { card.remove(); return; } // no places known there: say nothing rather than something empty
  list.replaceChildren(...picks.map(r => {
   const b = el("button", "plan-place", null); b.type = "button";
   const cuisine = Array.isArray(r.cuisines) && r.cuisines.length ? r.cuisines.slice(0, 2).join(", ") : "";
   const rm = v => String(Math.round(Number(v) * 100) / 100); // 20.0 → "20"
   const price = Number(r.minPriceRM) > 0 ? `RM ${rm(r.minPriceRM)}${Number(r.maxPriceRM) > Number(r.minPriceRM) ? "–" + rm(r.maxPriceRM) : ""}` : "";
   b.append(el("strong", null, r.name));
   const sub = [cuisine, price].filter(Boolean).join(" · ");
   if (sub) b.append(el("span", null, sub));
   b.addEventListener("click", () => planToRestaurant(r));
   return b;
  }));
 }).catch(() => card.remove());
 return card;
}

/** One of my active trips to the same area within an hour of this time, or null. */
function myRideNear(area, iso) {
 const want = parseLocal(iso);
 if (!want || typeof myGroups === "undefined") return null;
 const key = areaKey(canonicalArea(area));
 return myGroups.find(g => isActive(g) && areaKey(canonicalArea(g.destinationArea)) === key
  && Math.abs((parseLocal(g.departureDateTime) - want) / 60000) <= 60) || null;
}
