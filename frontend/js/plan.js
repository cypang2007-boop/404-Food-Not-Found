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
  try {
   renderPlan(await api("/ai/outing-plan", { method: "POST", body }) || {}, body);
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
 story.append(head, el("p", null, words || "Here are the ways to get there."));
 if (ai.ok && Array.isArray(ai.unresolvedItems) && ai.unresolvedItems.length) {
  const ul = el("ul", "plan-unresolved");
  ai.unresolvedItems.forEach(u => ul.append(el("li", null, String(u))));
  story.append(el("p", "plan-todo", "Still for you to decide:"), ul);
 }
 if (req.returnNote) story.append(el("p", "plan-todo", `Getting back: ${req.returnNote}`));
 box.append(story);
 // 2. map + the three ways there (travel.js). Rides you're already in never appear as options to join.
 const options = Array.isArray(r.carpoolOptions) ? r.carpoolOptions.filter(g => g && g.groupId) : [];
 const mine = myRideNear(req.destinationArea, req.departureDateTime);
 renderTravel(box, r, req, options, mine);
}

/** One of my active trips to the same area within an hour of this time, or null. */
function myRideNear(area, iso) {
 const want = parseLocal(iso);
 if (!want || typeof myGroups === "undefined") return null;
 const key = areaKey(canonicalArea(area));
 return myGroups.find(g => isActive(g) && areaKey(canonicalArea(g.destinationArea)) === key
  && Math.abs((parseLocal(g.departureDateTime) - want) / 60000) <= 60) || null;
}
