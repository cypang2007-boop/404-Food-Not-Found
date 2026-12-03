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

// a hand-typed restaurant name is no longer the restaurant picked in Discover
$("plan-restaurant").addEventListener("input", () => { $("plan-restaurant-id").value = ""; });

/** "Plan a trip to this restaurant" from the Discover detail panel. */
function prefillPlanFromRestaurant(r) {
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
 const restaurantName = $("plan-restaurant").value.trim();
 if (restaurantName) body.restaurantName = restaurantName;
 if ($("plan-restaurant-id").value) body.restaurantId = $("plan-restaurant-id").value;
 const note = $("plan-return").value.trim();
 if (note) body.returnNote = note;
 await withBusy($("plan-btn"), "Planning…", async () => {
  say(st, "");
  const box = $("plan-result");
  box.replaceChildren(el("p", "muted", "Planning from verified data…"));
  try { renderPlan(await api("/ai/outing-plan", { method: "POST", body }) || {}, body); }
  catch (err) { box.replaceChildren(); say(st, err.message, "error"); }
 });
}

function renderPlan(r, req) {
 const box = $("plan-result");
 box.replaceChildren();
 const ai = r.aiResult || {};
 // spec v3 point 3: the AI journey summary comes FIRST — itinerary suggestions inline,
 // not waiting for the Google Maps link. The facts follow as verification.
 if (ai.ok && ai.narrative) {
  const story = el("div", "plan-narrative");
  story.append(el("h3", "plan-facts-title", "Your journey"), el("p", null, ai.narrative));
  if (Array.isArray(ai.unresolvedItems) && ai.unresolvedItems.length) {
   const ul = el("ul", "plan-unresolved");
   ai.unresolvedItems.forEach(u => ul.append(el("li", null, String(u))));
   story.append(el("p", "plan-todo", "Still for you to decide:"), ul);
  }
  box.append(story);
 } else {
  box.append(el("p", "ai-note", ai.message || "The written summary isn't available right now — the verified details below are complete."));
 }
 // 2. the facts Java checked, with the rides as real cards you can join from here
 const facts = el("div", "plan-facts");
 facts.append(el("h3", "plan-facts-title", "Checked against our data"));
 const dl = el("dl", "plan-dl");
 const row = (k, v) => dl.append(el("dt", null, k), el("dd", null, v));
 row("Leaving", relativeLabel(r.departureDateTime || req.departureDateTime) // same words as the board
  + (req.flexMinutes ? ` (give or take ${flexWords(req.flexMinutes)})` : ""));
 row("Route", `${req.origin} → ${req.destinationArea}` + (req.restaurantName ? ` (${req.restaurantName})` : ""));
 if (req.returnNote) row("Getting back", req.returnNote);
 facts.append(dl);
 const options = Array.isArray(r.carpoolOptions) ? r.carpoolOptions.filter(g => g && g.groupId) : [];
 // rides you're already in never appear as options to join — say so instead of "no rides"
 const mine = myRideNear(req.destinationArea, req.departureDateTime);
 if (mine) {
  const p = el("p", "plan-sub plan-mine");
  p.append(`You're already in the ride to ${mine.destinationArea}, ${departureLabel(mine)} (${mine.memberCount}/${mine.capacity} going). `,
   smallButton("Open its chat", () => openChat(mine), "link-btn"));
  facts.append(p);
 }
 if (options.length) {
  facts.append(el("p", "plan-sub", options.length === 1 ? "1 ride goes there around then — joining needs your confirmation:" : `${options.length} rides go there around then — joining needs your confirmation:`));
  const list = el("div", "ride-list");
  options.forEach(g => list.append(rideCard(g, { why: true })));
  facts.append(list);
 } else if (!mine) {
  facts.append(el("p", "plan-sub", "No open rides there around that time yet — start one and others can join."));
 }
 const actions = el("div", "form-actions");
 const start = el("button", "button" + (options.length || mine ? " outline" : ""), "Start a ride for this trip"); start.type = "button";
 start.addEventListener("click", () => { showView("rides"); openRideSheet({ destinationArea: req.destinationArea, departureDateTime: req.departureDateTime, restaurantId: req.restaurantId, restaurantName: req.restaurantName }, true); });
 const find = el("button", "button quiet", "See all rides there"); find.type = "button";
 find.addEventListener("click", () => findRidesFor(req.destinationArea, req.departureDateTime, req.flexMinutes));
 if (!mine) actions.append(start);
 actions.append(find);
 const url = safeUrl(r.transportUrl);
 if (url) {
  const a = el("a", "plan-maps", "Train or bus instead — Google Maps");
  a.href = url; a.target = "_blank"; a.rel = "noopener noreferrer";
  actions.append(a);
 }
 facts.append(actions);
 box.append(facts);
}

/** One of my active trips to the same area within an hour of this time, or null. */
function myRideNear(area, iso) {
 const want = parseLocal(iso);
 if (!want || typeof myGroups === "undefined") return null;
 const key = areaKey(canonicalArea(area));
 return myGroups.find(g => isActive(g) && areaKey(canonicalArea(g.destinationArea)) === key
  && Math.abs((parseLocal(g.departureDateTime) - want) / 60000) <= 60) || null;
}
