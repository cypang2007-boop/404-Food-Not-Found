// smart.js — the app noticing what you do and offering the next step ("food OS").
// Java decides every suggestion from real records (/api/me/*); this file only reports what you did and draws
// the answers: For you, Why this suits you, You may also like, one nudge per screen, the inbox, group picks,
// the usual-return hint and the assistant's screen context. Signed-in only; "Use my history to personalise"
// in Settings turns it all off.
"use strict";

const smartState = { lastRestaurant: null, inboxItems: [], forYouLoaded: false };
const CONTEXT_MINUTES = 15;           // the assistant remembers the restaurant you looked at for this long
const INBOX_SEEN_KEY = () => "fnf_inbox_seen_" + (currentUser() || "guest");

// ---------- recording (fire and forget: a failed record never bothers you) ----------
function trackActivity(kind, restaurantId, detail) {
 if (!currentUser()) return Promise.resolve();
 return api("/me/activity", { method: "POST", body: { kind, restaurantId: restaurantId || null, detail: detail || null } }).catch(() => {});
}
function trackPlan(body) {
 if (!currentUser() || !body) return Promise.resolve();
 return api("/me/plan", { method: "POST", body: { area: body.destinationArea, restaurantId: body.restaurantId || null,
  departureDateTime: body.departureDateTime, returnNote: body.returnNote || null } }).catch(() => {});
}

// ---------- the one nudge ----------
/** Asks Java for the nudge for this screen and puts it at the top of box (prepend) or nowhere. */
async function showNudge(context, box, extra, onlyRemove) {
 if (!currentUser() || !box) return null;
 liveNudges.set(box, { context, extra });
 let n = null;
 try { n = (await api(`/me/nudge?context=${encodeURIComponent(context)}`) || {}).nudge; } catch { return null; }
 if (!box.isConnected) return null;
 const old = box.querySelector(":scope > .smart-nudge");
 if (n && n.key && old && old.dataset.key === n.key) return old; // same prompt: leave it alone
 box.querySelectorAll(":scope > .smart-nudge").forEach(x => x.remove()); // done or changed: take it away
 if (!n || !n.key || onlyRemove) return null; // a re-check never pops up a new prompt
 const card = nudgeCard(n, extra || {});
 box.prepend(card);
 return card;
}

/** The boxes showing a prompt, so they can be asked again after you do something. */
const liveNudges = new Map();
let smartRecheckTimer = null;
/** After a review, ride, plan, taste or search: Java checks again, and prompts you've done disappear. */
function recheckSmart() {
 clearTimeout(smartRecheckTimer);
 smartRecheckTimer = setTimeout(() => {
  for (const [box, s] of liveNudges) {
   if (!box.isConnected) { liveNudges.delete(box); continue; }
   if (box.querySelector(":scope > .smart-nudge")) showNudge(s.context, box, s.extra, true);
  }
  refreshInbox();
 }, 400);
}
document.addEventListener("fnf:changed", recheckSmart);

function nudgeCard(n, extra) {
 const card = el("div", "ride-nudge smart-nudge");
 card.dataset.key = n.key;
 card.setAttribute("role", "status");
 const text = el("div", "smart-nudge-text");
 text.append(el("p", null, n.text));
 const why = el("p", "smart-why", n.why || "");
 why.hidden = true;
 const whyBtn = el("button", "link-btn smart-why-btn", "Why am I seeing this?");
 whyBtn.type = "button";
 whyBtn.setAttribute("aria-expanded", "false");
 whyBtn.addEventListener("click", () => { why.hidden = !why.hidden; whyBtn.setAttribute("aria-expanded", String(!why.hidden)); });
 if (n.why) text.append(whyBtn, why);
 const acts = el("div", "ride-nudge-actions");
 (Array.isArray(n.actions) ? n.actions : []).forEach((a, i) => {
  const b = el("button", i === 0 ? "button small" : "button small outline", a.label);
  b.type = "button";
  b.addEventListener("click", () => withBusy(b, "…", async () => {
   try {
    const ok = await runSmartAction(a, extra);
    if (ok) { api("/me/nudge/done", { method: "POST", body: { key: n.key } }).catch(() => {}); card.remove(); }
   } catch (err) { toast(`Couldn't do that: ${err.message}`); }
  }));
  acts.append(b);
 });
 const later = el("button", "button small quiet", "Not now");
 later.type = "button";
 later.addEventListener("click", () => { dismissNudge(n.key, false); card.remove(); });
 const never = el("button", "link-btn smart-never", "Don't suggest this");
 never.type = "button";
 never.addEventListener("click", () => { dismissNudge(n.key, true); card.remove(); toast("OK, I won't suggest that again."); });
 acts.append(later, never);
 card.append(text, acts);
 return card;
}
function dismissNudge(key, forever) {
 api("/me/nudge/dismiss", { method: "POST", body: { key, forever } }).catch(() => {});
}

/** One tap from a nudge, the inbox or a pick. extra.restaurant = the restaurant on screen, extra.sheet = Details. */
async function runSmartAction(a, extra) {
 const leave = () => { if (extra && extra.sheet && extra.sheet.open) extra.sheet.close(); };
 const restaurant = async () => (extra && extra.restaurant && (extra.restaurant.id || extra.restaurant.restaurantId) === a.restaurantId)
  ? extra.restaurant : a.restaurantId ? await api(`/restaurants/${encodeURIComponent(a.restaurantId)}`) : null;
 switch (a.type) {
  case "plan": { const r = await restaurant(); leave(); if (r) prefillPlanFromRestaurant({ ...r, id: r.id || r.restaurantId }); return true; }
  case "rides": leave(); showView("rides"); findRidesFor(a.area, null, 0); return true;
  case "start_ride": leave(); showView("rides"); openRideSheet({ destinationArea: a.area || "", departureDateTime: a.text || undefined }, true); return true;
  case "join": { const g = await joinGroupById(a.groupId); leave(); openChat(g); toast(`You're in the ride to ${g.destinationArea}.`); return true; }
  case "add_taste": await saveTasteNote(a.text); if (typeof refreshPrefs === "function") refreshPrefs(); toast("Added to My tastes."); return true;
  case "search": leave(); setFoodSearchType("restaurant"); showView("food"); $("name-search").value = a.text || ""; runRestaurantSearch(); return true;
  case "review": {
   const r = await restaurant();
   if (!r) return false;
   openRestaurantDetails({ ...r, id: r.id || r.restaurantId });
   setTimeout(() => document.querySelector(".restaurant-sheet .rs-reviews")?.scrollIntoView({ behavior: "smooth", block: "start" }), 150);
   return false; // done only when they actually review (Java checks the review itself)
  }
  case "open_group": {
   if (typeof loadMyGroups === "function") await loadMyGroups();
   const g = (typeof myGroups !== "undefined" ? myGroups : []).find(x => x.groupId === a.groupId);
   leave();
   if (g) openChat(g); else showView("rides");
   return false;
  }
  default: return false;
 }
}

// ---------- Food page: the nudge and "For you" ----------
async function loadForYou() {
 const box = $("for-you");
 if (!box) return;
 if (!currentUser()) { box.hidden = true; box.replaceChildren(); return; }
 let f;
 try { f = await api("/me/for-you") || {}; } catch { box.hidden = true; return; }
 const picks = Array.isArray(f.picks) ? f.picks.filter(p => p && p.restaurant) : [];
 const usual = Array.isArray(f.usualSearches) ? f.usualSearches.filter(Boolean) : [];
 box.replaceChildren();
 if (!picks.length && !usual.length) { box.hidden = true; return; }
 const head = el("div", "fy-head");
 const titles = el("div");
 titles.append(el("h2", null, f.title || "For you"));
 const why = el("p", "fy-why", "From My tastes and the places you opened or saved. Switch it off in Settings.");
 titles.append(why);
 head.append(titles);
 box.append(head);
 if (usual.length) {
  const row = el("div", "fy-usual");
  row.append(el("span", "fy-usual-label", "Your usual"));
  usual.forEach(u => {
   const c = el("button", "chip", u); c.type = "button";
   c.addEventListener("click", () => { setFoodSearchType("restaurant"); $("name-search").value = u; runRestaurantSearch(); });
   row.append(c);
  });
  box.append(row);
 }
 if (picks.length) {
  const strip = el("div", "fy-strip");
  picks.forEach(p => strip.append(pickCard(p, () => openRestaurantDetails(p.restaurant))));
  box.append(strip);
 }
 box.hidden = false;
}

/** A small paper chit: name, cuisine and price, and why it's here. */
function pickCard(p, onOpen) {
 const r = p.restaurant;
 const card = el("button", "fy-card");
 card.type = "button";
 card.append(el("strong", "fy-name", r.name || "Restaurant"));
 const facts = [r.cuisine, typeof ourPrice === "function" ? ourPrice(r, false) : null].filter(Boolean);
 if (facts.length) card.append(el("span", "fy-facts", facts.join(" · ")));
 const chips = el("span", "fy-reasons");
 (p.reasons || []).slice(0, 2).forEach(t => chips.append(el("span", "fy-reason", t)));
 if (chips.childNodes.length) card.append(chips);
 card.setAttribute("aria-label", `${r.name}. ${(p.reasons || []).join(". ")}`);
 card.addEventListener("click", onOpen);
 return card;
}

function refreshFoodSmart() {
 loadForYou();
 const host = $("food-nudge");
 if (host) { host.replaceChildren(); showNudge("food", host); }
}
document.addEventListener("fnf:view", e => { if (e.detail && e.detail.view === "food") refreshFoodSmart(); });
document.addEventListener("fnf:auth", () => { refreshFoodSmart(); refreshInbox(); });
document.addEventListener("DOMContentLoaded", () => { if (typeof viewIsVisible === "function" && viewIsVisible("food")) refreshFoodSmart(); });

// ---------- Details: why this suits you, you may also like, the nudge ----------
/** Called by openRestaurantDetails after the sheet is drawn. Records the look first, so "twice" counts this one. */
async function decorateDetails(r, sheet) {
 const rid = r.id || r.restaurantId;
 if (!rid) return;
 smartState.lastRestaurant = { id: rid, name: r.name, at: Date.now() };
 renderAssistantContext();
 const inner = sheet.querySelector(".rs-inner");
 const suitsBox = sheet.querySelector(".rs-suits");
 const alsoBox = sheet.querySelector(".rs-also");
 const nudgeBox = sheet.querySelector(".rs-nudge");
 if (currentUser()) {
  if (!(typeof resuming !== "undefined" && resuming)) await trackActivity("view", rid); // a reload reopening it is not a new look
  if (!inner.isConnected) return;
  showNudge(`details:${rid}`, nudgeBox, { restaurant: r, sheet });
  api(`/me/suits/${encodeURIComponent(rid)}`).then(s => {
   if (!s || !suitsBox.isConnected) return;
   const good = Array.isArray(s.good) ? s.good : [], bad = Array.isArray(s.bad) ? s.bad : [];
   if (!good.length && !bad.length) return;
   suitsBox.append(el("span", "rs-suits-label", "For you"));
   good.forEach(t => suitsBox.append(el("span", "rs-suit is-good", t)));
   bad.forEach(t => suitsBox.append(el("span", "rs-suit is-bad", t)));
   suitsBox.hidden = false;
  }).catch(() => {});
 }
 api(`/me/also-like/${encodeURIComponent(rid)}`).then(picks => {
  if (!Array.isArray(picks) || !picks.length || !alsoBox.isConnected) return;
  alsoBox.append(el("h3", null, "You may also like"));
  const strip = el("div", "fy-strip");
  picks.filter(p => p && p.restaurant).forEach(p => strip.append(pickCard(p, () => openRestaurantDetails(p.restaurant))));
  alsoBox.append(strip);
  alsoBox.hidden = false;
 }).catch(() => {});
}

// ---------- Plan: the carpool question and the usual return ----------
async function afterPlan(body) {
 await trackPlan(body);
 const box = $("plan-result");
 if (box) showNudge(`plan:${body.destinationArea}|${body.departureDateTime}`, box, {});
}
let planHintSeq = 0;
async function showPlanHint() {
 const hint = $("plan-hint");
 if (!hint) return;
 const area = $("plan-destination").value.trim();
 const seq = ++planHintSeq;
 hint.hidden = true; hint.replaceChildren();
 if (!currentUser() || area.length < 2) return;
 let h = null;
 try { h = (await api(`/me/plan-hint?area=${encodeURIComponent(area)}`) || {}).hint; } catch { return; }
 if (seq !== planHintSeq || !h || !h.returnNote || $("plan-return").value.trim()) return;
 hint.append(el("span", null, `Last time to ${h.area}: “${h.returnNote}”`));
 const use = el("button", "link-btn", "Use it"); use.type = "button";
 use.addEventListener("click", () => { $("plan-return").value = h.returnNote; hint.hidden = true; });
 hint.append(use);
 hint.hidden = false;
}
$("plan-destination")?.addEventListener("change", showPlanHint);
$("plan-destination")?.addEventListener("blur", showPlanHint);

// searches you asked for (Enter in the name box, or Apply filters with a cuisine), not every keystroke
$("name-search")?.addEventListener("change", () => { const v = $("name-search").value.trim(); if (v.length >= 2) trackActivity("search", null, v); });
$("search-form")?.addEventListener("submit", () => { const v = $("cuisine")?.value.trim(); if (v && v.length >= 2) trackActivity("search", null, v); });

// ---------- group chat: places near the drop-off that fit everyone ----------
async function loadGroupPicks(g) {
 const old = $("chat-picks");
 if (old) old.remove();
 if (!currentUser() || !g || !g.groupId) return;
 let picks = [];
 try { picks = await api(`/me/group-picks/${encodeURIComponent(g.groupId)}`) || []; } catch { return; }
 if (!Array.isArray(picks) || !picks.length || typeof chat === "undefined" || !chat || chat.groupId !== g.groupId) return;
 const box = el("div", "chat-picks"); box.id = "chat-picks";
 box.append(el("span", "chat-picks-label", "Near the drop-off, for everyone"));
 const strip = el("div", "fy-strip");
 picks.filter(p => p && p.restaurant).forEach(p => strip.append(pickCard(p, () => openRestaurantDetails(p.restaurant))));
 box.append(strip);
 $("chat-state").after(box);
}

// ---------- inbox ----------
function inboxSeen() { try { return new Set(JSON.parse(localStorage.getItem(INBOX_SEEN_KEY()) || "[]")); } catch { return new Set(); } }
function markInboxSeen() {
 const keys = smartState.inboxItems.map(i => i.key).slice(0, 100);
 try { localStorage.setItem(INBOX_SEEN_KEY(), JSON.stringify(keys)); } catch { /* private mode: the dot just stays */ }
 paintInboxDot();
}
function paintInboxDot() {
 const seen = inboxSeen();
 const unread = smartState.inboxItems.filter(i => !seen.has(i.key)).length;
 const btn = $("inbox-btn");
 if (!btn) return;
 btn.hidden = !currentUser();
 $("inbox-count").textContent = unread ? String(unread) : "";
 $("inbox-count").hidden = !unread;
 btn.setAttribute("aria-label", unread ? `Inbox, ${unread} new` : "Inbox");
 const menuDot = $("tabbar-inbox-dot");
 if (menuDot) menuDot.hidden = !unread;
}
async function refreshInbox() {
 if (!currentUser()) { smartState.inboxItems = []; paintInboxDot(); return; }
 try { const items = await api("/me/inbox"); smartState.inboxItems = Array.isArray(items) ? items : []; }
 catch { return; }
 paintInboxDot();
 if ($("inbox-sheet")?.open) renderInbox();
}
function renderInbox() {
 const list = $("inbox-list");
 list.replaceChildren();
 if (!smartState.inboxItems.length) {
  list.append(el("li", "muted inbox-empty", "Nothing new. Rides leaving soon, people joining your rides and “How was it?” show up here."));
  return;
 }
 const seen = inboxSeen();
 smartState.inboxItems.forEach(it => {
  const li = el("li", "inbox-item" + (seen.has(it.key) ? "" : " is-new"));
  li.dataset.kind = it.kind || "";
  const body = el("div", "inbox-body");
  body.append(el("p", null, it.text));
  const t = it.time ? parseLocal(String(it.time).slice(0, 16)) : null;
  if (t) body.append(el("span", "inbox-time", friendlyDateTime(String(it.time).slice(0, 16))));
  li.append(body);
  if (it.action) {
   const b = el("button", "button small outline", it.action.label);
   b.type = "button";
   b.addEventListener("click", () => withBusy(b, "…", async () => {
    $("inbox-sheet").close();
    try { await runSmartAction(it.action, {}); } catch (err) { toast(err.message); }
   }));
   li.append(b);
  }
  list.append(li);
 });
}
$("inbox-btn")?.addEventListener("click", async () => {
 const dlg = $("inbox-sheet");
 renderInbox();
 dlg.showModal();
 await refreshInbox();
 renderInbox();
 markInboxSeen();
});
$("inbox-close")?.addEventListener("click", () => $("inbox-sheet").close());
const inboxPoller = makePoller(refreshInbox, 60000);
if (currentUser()) inboxPoller.start();
document.addEventListener("fnf:auth", () => { if (currentUser()) inboxPoller.start(); else inboxPoller.stop(); });

// ---------- the assistant knows the screen ----------
function recentRestaurant() {
 const r = smartState.lastRestaurant;
 return r && Date.now() - r.at < CONTEXT_MINUTES * 60000 ? r : null;
}
/**
 * What the assistant's questions are about, newest choice wins: a restaurant (opened in Details or picked with +),
 * or, picked with "+": one of my rides, my plan, my tastes. Null = nothing in particular.
 */
function currentAbout() {
 const r = recentRestaurant(), a = smartState.about;
 if (a && (!r || a.at >= r.at)) return a;
 return r ? { kind: "restaurant", id: r.id, label: r.name, at: r.at } : null;
}
/** "+ About…": set (or clear with null) what the next questions are about. */
function setAssistantAbout(about) {
 smartState.about = about ? { ...about, at: Date.now() } : null;
 if (about && about.kind !== "restaurant") smartState.lastRestaurant = null;
 renderAssistantContext();
}
/** Extra fields for /assistant/chat: about=ride|plan|tastes and their details (restaurants go as restaurantId). */
function assistantAboutFields() {
 const a = currentAbout();
 if (!a || a.kind === "restaurant") return {};
 if (a.kind === "ride") return { about: "ride", rideId: a.id };
 if (a.kind === "plan") return { about: "plan", planFrom: a.from || null, planTo: a.to, planWhen: a.when || null };
 if (a.kind === "tastes") return { about: "tastes" };
 return {};
}
/** Quick prompts that change with the screen (used by the assistant's empty state). */
function contextStarters() {
 const about = currentAbout();
 if (about && about.kind === "ride") return ["When do we leave?", "Who's going?", "How much is the fare?", "Where do we meet?"];
 if (about && about.kind === "plan") return ["Is there a later bus or train?", "How long does it take?", "How do I get back?"];
 if (about && about.kind === "tastes") return ["What should I eat now?", "What do I usually like?", "Something new I might like"];
 const r = recentRestaurant();
 if (r) return [`How do I get to ${r.name}?`, `Is anyone going to ${r.name} tonight?`, `Places like ${r.name} nearby`];
 const v = typeof currentView === "string" ? currentView : null;
 if (v === "rides") return ["Who's going out tonight?", "Start a ride to SS2 at 7pm", "Any rides to Mid Valley tomorrow?"];
 if (v === "plan") return ["Plan Friday 7pm dinner at Mid Valley", "Cheapest way to SS2 tonight", "How do I get back to KK12 late?"];
 if (v === "tastes") return ["What do I usually like?", "Something new I might like", "I don't eat beef"];
 return null; // the assistant's own defaults
}
/** "About Fatty Chong ×" over the input, so "how do I get there?" is about it. */
function renderAssistantContext() {
 const bar = $("a-context");
 if (!bar) return;
 const a = currentAbout();
 bar.replaceChildren();
 bar.hidden = !a;
 if (!a) return;
 bar.append(el("span", "a-context-label", "About"), el("strong", null, a.label));
 const x = el("button", "icon-btn a-context-clear");
 x.type = "button"; x.setAttribute("aria-label", `Stop asking about ${a.label}`);
 x.innerHTML = CLOSE_ICON;
 x.addEventListener("click", () => {
  if (a.kind === "restaurant") smartState.lastRestaurant = null; else smartState.about = null;
  renderAssistantContext();
 });
 bar.append(x);
}
/** "Ask the assistant" in Details: the chat opens on this restaurant, with questions it can answer from our data. */
function askAboutRestaurant(r) {
 smartState.lastRestaurant = { id: r.id || r.restaurantId, name: r.name, at: Date.now() };
 smartState.about = null;
 assistantToggle(true);
 renderAssistantContext();
 addEntry({ role: "ai", text: `Ask me anything about **${r.name}**: price, halal, hours, what students say, rides going there, or how to get there.`,
  suggestions: ["Tell me about it", "How much is it?", "Is it halal?", "What do students say?", "Any rides going there?", "How do I get there?"] });
}

/** The restaurant id the assistant should read "there" as, or null. */
function assistantRestaurantId() { const a = currentAbout(); return a && a.kind === "restaurant" ? a.id : null; }
document.addEventListener("fnf:view", renderAssistantContext);

// ---------- Settings: clear my activity ----------
$("st-clear-activity")?.addEventListener("click", () => {
 const st = $("st-activity-status");
 confirmRow($("st-activity-row"), "Clear everything the app remembers about what you opened, saved, planned and searched? Your tastes and saved places stay.",
  "Clear", async () => {
   try {
    const r = await api("/me/activity", { method: "DELETE" }) || {};
    say(st, `Cleared ${r.removed || 0} remembered action${r.removed === 1 ? "" : "s"}.`, "ok");
    refreshFoodSmart();
   } catch (err) { say(st, err.message, "error"); }
  });
});
