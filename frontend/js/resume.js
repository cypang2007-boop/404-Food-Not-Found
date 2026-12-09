// resume.js — a reload puts you back where you were: the Plan form and its result, the Food filters, an open
// restaurant Details panel and an open group chat. Kept per browser tab (sessionStorage, like the sign-in), tied
// to the signed-in student, so a new tab or another account starts clean. A plan whose time has passed is not
// shown as if it were still true: the form comes back and asks for a new time.
"use strict";

const RESUME_KEYS = { plan: "fnf_resume_plan", food: "fnf_resume_food", details: "fnf_resume_details", chat: "fnf_resume_chat" };
let resuming = false; // while restoring, nothing is re-recorded or re-saved

function resumeGet(key) {
 try {
  const v = JSON.parse(sessionStorage.getItem(key));
  return v && v.who === (currentUser() || "guest") ? v : null;
 } catch { return null; }
}
function resumeSet(key, value) {
 if (resuming) return;
 try { sessionStorage.setItem(key, JSON.stringify({ ...value, who: currentUser() || "guest" })); } catch { /* private mode: no resume */ }
}
function resumeClear(key) { try { sessionStorage.removeItem(key); } catch { /* ignore */ } }

// ---------- Plan ----------
const PLAN_FIELDS = ["plan-destination", "plan-restaurant", "plan-restaurant-id", "plan-day", "plan-clock", "plan-flex", "plan-origin", "plan-return"];
function planFormValues() {
 const v = {};
 PLAN_FIELDS.forEach(id => { if ($(id)) v[id] = $(id).value; });
 return v;
}
/** After a plan is drawn (plan.js): keep the form, the request and the answer. */
function rememberPlan(body, response) {
 resumeSet(RESUME_KEYS.plan, { form: planFormValues(), mallId: body.mallId || null, body, response, at: Date.now() });
}
// a half-typed plan is kept too (until it's planned, which replaces it)
function rememberPlanDraft() {
 const old = resumeGet(RESUME_KEYS.plan);
 const mallId = planMall?.id || null;
 const keepAnswer = old && (old.body?.mallId || null) === mallId;
 resumeSet(RESUME_KEYS.plan, { form: planFormValues(), mallId,
  body: keepAnswer ? old.body : null, response: keepAnswer ? old.response : null,
  at: keepAnswer ? old.at : Date.now(), draft: true });
}
$("plan-form")?.addEventListener("input", rememberPlanDraft);

async function restorePlan() {
 const s = resumeGet(RESUME_KEYS.plan);
 if (!s || !s.form) return;
 Object.entries(s.form).forEach(([id, value]) => {
  const f = $(id);
  if (!f || value == null) return;
  if (f.tagName === "SELECT" && ![...f.options].some(o => o.value === value)) return; // a day that has gone
  f.value = value;
 });
 const mallId = s.mallId || s.body?.mallId;
 if (mallId) {
  try {
   const { malls } = await loadMallCatalog();
   const mall = malls.find(place => place.id === mallId && place.name === $("plan-destination").value);
   if (!mall) return;
   setPlanMall(mall);
  } catch { return; }
 }
 if (!s.body || !s.response) return;
 const st = $("plan-status");
 const dep = parseLocal(s.body.departureDateTime);
 if (!dep || dep <= nowKL()) {
  say(st, "Your last plan's time has passed. Pick a new time and plan again.", "info");
  return;
 }
 renderPlan(s.response, s.body);
 const note = el("div", "resume-note");
 const when = new Date(s.at);
 note.append(el("span", null, `Planned at ${clockLabel(when)}. Rides and times may have changed since.`));
 const again = el("button", "button small outline", "Update");
 again.type = "button";
 again.addEventListener("click", () => planTrip());
 note.append(again);
 $("plan-result").prepend(note);
}

// ---------- Food ----------
const FOOD_FIELDS = ["food-search-type", "name-search", "cuisine", "area-filter", "budget-min", "budget", "rating", "radius"];
/** Called by runRestaurantSearch: the filters of the search on screen. */
function rememberFoodFilters() {
 const v = {};
 FOOD_FIELDS.forEach(id => { if ($(id)) v[id] = $(id).value; });
 v.halal = !!$("halal-only")?.checked;
 resumeSet(RESUME_KEYS.food, { fields: v });
}
/** Called by ensureFoodLoaded before the first search. */
function restoreFoodFilters() {
 const s = resumeGet(RESUME_KEYS.food);
 if (!s || !s.fields) return;
 FOOD_FIELDS.forEach(id => { if ($(id) && s.fields[id] != null) $(id).value = s.fields[id]; });
 setFoodSearchType($("food-search-type").value === "mall" ? "mall" : "restaurant");
 if ($("halal-only")) $("halal-only").checked = !!s.fields.halal;
}
// ---------- restaurant Details and group chat ----------
function rememberOpenRestaurant(rid) { if (rid) resumeSet(RESUME_KEYS.details, { id: rid }); }
function forgetOpenRestaurant() { if (!resuming) resumeClear(RESUME_KEYS.details); }
function rememberOpenChat(groupId) { if (groupId) resumeSet(RESUME_KEYS.chat, { id: groupId }); }
function forgetOpenChat() { if (!resuming) resumeClear(RESUME_KEYS.chat); }

async function restoreOpenThings() {
 const chatState = currentUser() ? resumeGet(RESUME_KEYS.chat) : null;
 if (chatState && currentView === "rides" && typeof loadMyGroups === "function") { // only where the chat lives
  await loadMyGroups();
  const g = (typeof myGroups !== "undefined" ? myGroups : []).find(x => x.groupId === chatState.id);
  if (g) openChat(g); else resumeClear(RESUME_KEYS.chat); // you left the ride, or it closed
 }
 const d = resumeGet(RESUME_KEYS.details);
 if (d && d.id) {
  try {
   const r = await api(`/restaurants/${encodeURIComponent(d.id)}`);
   if (r) openRestaurantDetails({ ...r, id: r.id || d.id });
  } catch { resumeClear(RESUME_KEYS.details); } // no longer in the dataset
 }
}

// signing out (or in as someone else) starts clean
document.addEventListener("fnf:auth", () => {
 if (!currentUser()) Object.values(RESUME_KEYS).forEach(resumeClear);
});

document.addEventListener("DOMContentLoaded", async () => {
 resuming = true;
 try {
  await restorePlan();
  await restoreOpenThings();
 } finally { resuming = false; }
});
