// prefs.js — "Remember my tastes" (module 5 taste notes), only for the signed-in student (#13).
// A note is the student's own sentence; the backend (Java rules, optional AI checked by Java) adds tags.
// Live preview while typing, a short taste profile, and notes you can edit or remove. Never innerHTML.
"use strict";

const restaurantNames = {}; // id → name, learnt from Discover results, so a favourite shows a name
function rememberRestaurant(r) { if (r && r.id && r.name) restaurantNames[r.id] = r.name; }

const TASTE_MAX = 200;
const TASTE_EXAMPLES = ["I love spicy food", "No pork", "Halal only", "Usually under RM15", "Late-night mamak with friends", "Tak makan seafood", "我喜欢日本菜"];
const LEGACY_KEYS = ["cuisine", "maxBudget", "minRating", "favouriteRestaurantId"];

// ---------- saving (also used by the assistant's "Remember this" and the restaurant "★ Save as favourite") ----------
/** Save one note in the student's own words. Returns {note, conflicts, duplicate, message, notes, summary}. */
async function saveTasteNote(text, extra) {
 const res = await api("/ai/preferences", { method: "POST", body: Object.assign({ text: String(text) }, extra || {}) });
 renderAll(res);
 return res;
}
/** Old key/value callers keep working (the backend turns them into a note in plain words). */
async function savePreference(key, value) {
 const res = await api("/ai/preferences", { method: "POST", body: { key, value: String(value) } });
 renderAll(res);
 return res;
}
/** "★ Save as favourite" on a restaurant: a note "Favourite restaurant: <name>" carrying the restaurant id. */
function saveFavourite(r) {
 return saveTasteNote(`Favourite restaurant: ${r.name || r.id}`, { restaurantId: r.id });
}
/**
 * The assistant's save_pref value: the student's sentence. Old "cuisine=Japanese;maxBudget=25" values are
 * still accepted and turned into plain-words notes.
 */
async function saveFromAssistant(value) {
 const pairs = String(value).split(";").map(p => { const i = p.indexOf("="); return i > 0 ? [p.slice(0, i).trim(), p.slice(i + 1).trim()] : null; });
 const legacy = pairs.length > 0 && pairs.every(p => p && LEGACY_KEYS.includes(p[0]) && p[1]);
 if (!legacy) return saveTasteNote(String(value).trim());
 let last = null;
 for (const [k, v] of pairs) last = await savePreference(k, v);
 return last;
}

// ---------- loading + rendering ----------
async function refreshPrefs() {
 const user = currentUser();
 const st = $("pref-status");
 $("pref-fieldset").disabled = !user;
 $("pref-signed-out").hidden = !!user;
 if (!user) {
  $("taste-profile").replaceChildren();
  $("pref-list").replaceChildren();
  $("pref-preview").replaceChildren();
  return;
 }
 try {
  const res = await api("/ai/preferences");
  if (currentUser() !== user) return;
  if (st.classList.contains("status-error")) say(st, "");
  renderAll(res);
 } catch (err) {
  if (err.status !== 401) say(st, `Couldn't load your taste notes: ${err.message}`, "error");
 }
}

function renderAll(res) {
 if (!res || typeof res !== "object") return;
 if (Array.isArray(res.notes)) renderNotes(res.notes);
 if (res.summary) renderProfile(res.summary);
}

// The chips draw their own icon per kind (studio.css), so a leading emoji in the label would double it.
const plainLabel = s => String(s || "").replace(/^\p{Extended_Pictographic}️?\s*/u, "");
// Notes already on screen don't drop in again when the list re-renders after a save.
const seenNotes = new Set();

function tagChip(t) {
 const chip = el("span", `taste-tag taste-${String(t.kind || "note").replace(/[^a-z]/g, "")}`, plainLabel(t.label || t.value));
 if (t.source === "ai") {
  const ai = el("span", "taste-ai", "AI");
  ai.title = "Suggested by AI, then checked against our list";
  ai.setAttribute("aria-label", "suggested by AI");
  chip.append(" ", ai);
 }
 return chip;
}

function renderProfile(s) {
 const box = $("taste-profile");
 const groups = [
  ["Likes", s.likes, "like"], ["Avoids", s.avoids, "avoid"], ["Diet", s.diet, "diet"],
  ["Budget", s.budgetLabel ? [s.budgetLabel] : [], "budget"], ["Rating", s.ratingLabel ? [s.ratingLabel] : [], "rating"],
  ["Vibe", s.vibes, "vibe"], ["Favourites", s.favourites, "fav"]
 ].filter(g => Array.isArray(g[1]) && g[1].length);
 const other = Array.isArray(s.otherNotes) ? s.otherNotes.length : 0;
 if (!groups.length && !other) { box.replaceChildren(el("h3", "taste-profile-title", "What the assistant knows"), el("p", "muted", "Nothing yet. Add a note and it shows up here, sorted into likes, avoids, diet and budget.")); return; }
 const title = el("h3", "taste-profile-title", "What the assistant knows");
 const list = el("dl", "taste-groups");
 groups.forEach(([name, labels, kind]) => {
  const dt = el("dt", null, name);
  const dd = el("dd");
  labels.forEach(l => dd.append(el("span", `taste-tag taste-${kind}`, plainLabel(l))));
  list.append(dt, dd);
 });
 box.replaceChildren(title, list);
 if (other) box.append(el("p", "muted taste-other", `+ ${other} note${other === 1 ? "" : "s"} kept as-is for the assistant`));
 if (s.noteCount != null && s.maxNotes) box.append(el("p", "muted taste-count", `${s.noteCount} of ${s.maxNotes} notes`));
}

function renderNotes(notes) {
 const box = $("pref-list");
 if (!notes.length) {
  const empty = el("div", "taste-empty");
  empty.append(el("p", null, "No taste notes yet."),
   el("p", "muted", "Write your first one above — anything you'd tell a friend who's choosing where to eat. Try “I'm vegetarian”, “no seafood” or “cheap and late-night”."));
  box.replaceChildren(empty);
  return;
 }
 box.replaceChildren(...notes.map(noteCard));
}

function noteCard(n) {
 const card = el("article", "card taste-note");
 if (n.id != null && !seenNotes.has(n.id)) { seenNotes.add(n.id); card.classList.add("is-fresh"); }
 const quote = el("blockquote", "taste-text", `“${n.text}”`);
 const tags = el("div", "taste-tags");
 if (Array.isArray(n.tags) && n.tags.length) n.tags.forEach(t => tags.append(tagChip(t)));
 else tags.append(el("span", "taste-tag taste-note-only", "kept as a note for the assistant"));
 const meta = el("p", "taste-meta muted", n.createdAt ? `Added ${friendlyDateTime(n.createdAt)}` : "");
 const st = statusLine();
 const actions = el("div", "taste-actions");
 const edit = el("button", "link-btn", "Edit"); edit.type = "button";
 edit.setAttribute("aria-label", `Edit note: ${n.text}`);
 const del = el("button", "link-btn danger", "Remove"); del.type = "button";
 del.setAttribute("aria-label", `Remove note: ${n.text}`);
 edit.addEventListener("click", () => startEdit(card, n));
 del.addEventListener("click", () => confirmRow(card, "Remove this note?", "Remove", async () => {
  try {
   const res = await api(`/ai/preferences/${encodeURIComponent(n.id)}`, { method: "DELETE" });
   renderAll(res);
   say($("pref-status"), `Removed “${n.text}”.`, "ok");
  } catch (err) { say(st, err.message, "error"); }
 }));
 actions.append(edit, del);
 card.append(quote, tags, meta, actions, st);
 return card;
}

function startEdit(card, n) {
 const form = el("form", "taste-edit");
 form.noValidate = true;
 const id = `taste-edit-${n.id}`;
 const label = el("label", null, "Edit your note");
 label.htmlFor = id;
 const area = el("textarea");
 area.id = id; area.maxLength = TASTE_MAX; area.rows = 2; area.value = n.text;
 const save = el("button", "button", "Save"); save.type = "submit";
 const cancel = el("button", "button outline", "Cancel"); cancel.type = "button";
 const st = statusLine();
 const row = el("div", "form-actions");
 row.append(save, cancel);
 form.append(label, area, row, st);
 cancel.addEventListener("click", () => card.replaceWith(noteCard(n)));
 form.addEventListener("submit", e => {
  e.preventDefault();
  const text = area.value.trim();
  const problem = noteProblem(text);
  if (problem) { say(st, problem, "error"); area.focus(); return; }
  withBusy(save, "Saving…", async () => {
   try {
    const res = await api(`/ai/preferences/${encodeURIComponent(n.id)}`, { method: "PATCH", body: { text } });
    renderAll(res);
    say($("pref-status"), res.message || "Updated.", res.conflicts && res.conflicts.length ? "info" : "ok");
   } catch (err) { say(st, err.message, "error"); }
  });
 });
 card.replaceChildren(form);
 area.focus();
}

function noteProblem(text) {
 if (!text) return "Write a few words first, e.g. “I love spicy food”.";
 if ([...text].length > TASTE_MAX) return `Keep it under ${TASTE_MAX} characters.`;
 return null;
}

// ---------- the "tell us" box: counter, live preview (debounced 400 ms), examples ----------
let previewTimer = null, previewSeq = 0;
function updateCount() {
 const n = [...$("pref-text").value].length;
 const c = $("pref-count");
 c.textContent = `${n}/${TASTE_MAX}`;
 c.classList.toggle("over", n > TASTE_MAX);
}
function schedulePreview() {
 updateCount();
 clearTimeout(previewTimer);
 const text = $("pref-text").value.trim();
 if (!text || !currentUser()) { previewSeq++; $("pref-preview").replaceChildren(); return; }
 previewTimer = setTimeout(() => runPreview(text), 400);
}
async function runPreview(text) {
 const seq = ++previewSeq;
 const box = $("pref-preview");
 try {
  const res = await api("/ai/preferences/preview", { method: "POST", body: { text } });
  if (seq !== previewSeq) return; // a newer keystroke won
  renderPreview(res);
 } catch (err) {
  if (seq !== previewSeq) return;
  box.replaceChildren(el("p", "taste-preview-msg status-error", err.message));
 }
}
function renderPreview(res) {
 const box = $("pref-preview");
 const tags = Array.isArray(res.tags) ? res.tags : [];
 const head = el("p", "taste-preview-msg");
 if (tags.length) {
  head.append(el("strong", null, "We understood: "));
  tags.forEach(t => head.append(tagChip(t), " "));
 } else {
  head.append(el("span", "muted", res.message || "We'll keep this as a note for the assistant."));
 }
 const out = [head];
 (Array.isArray(res.conflicts) ? res.conflicts : []).forEach(c => out.push(el("p", "taste-conflict", `⚠ ${c}`)));
 box.replaceChildren(...out);
}

function insertExample(text) {
 const area = $("pref-text");
 const cur = area.value.trim();
 area.value = cur ? `${cur.replace(/[.,;!\s]+$/, "")}. ${text}` : text;
 area.focus();
 schedulePreview();
}

function setupExamples() {
 const box = $("pref-examples");
 box.replaceChildren(el("span", "chips-label", "Try:"));
 TASTE_EXAMPLES.forEach(t => {
  const b = el("button", "chip", t); b.type = "button";
  b.setAttribute("aria-label", `Add example: ${t}`);
  b.addEventListener("click", () => insertExample(t));
  box.append(b);
 });
 rovingChips(box, "toolbar");
}

$("pref-text").addEventListener("input", schedulePreview);
$("pref-text").addEventListener("keydown", e => {
 // Enter saves (short notes); Shift+Enter adds a new line
 if (e.key === "Enter" && !e.shiftKey && !e.isComposing) { e.preventDefault(); $("pref-form").requestSubmit(); }
});

$("pref-form").addEventListener("submit", e => {
 e.preventDefault();
 const st = $("pref-status");
 if (!requireSignIn(st, "save your tastes")) return;
 const area = $("pref-text");
 const text = area.value.trim();
 const problem = noteProblem(text);
 if (problem) { showProblem(st, ["pref-text", problem]); return; }
 withBusy($("pref-save"), "Remembering…", async () => {
  try {
   const res = await saveTasteNote(text);
   area.value = ""; updateCount(); previewSeq++; $("pref-preview").replaceChildren();
   area.removeAttribute("aria-invalid");
   say(st, res.message || "Saved.", res.conflicts && res.conflicts.length ? "info" : "ok");
   const btn = $("pref-save");
   btn.classList.remove("saved-pulse"); void btn.offsetWidth; btn.classList.add("saved-pulse");
  } catch (err) { say(st, err.message, "error"); }
 });
});

document.addEventListener("fnf:auth", () => { say($("pref-status"), ""); refreshPrefs(); });
setupExamples();
updateCount();
refreshPrefs();
