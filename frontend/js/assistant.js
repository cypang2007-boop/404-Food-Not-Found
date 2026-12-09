// assistant.js — the unified assistant (SPEC_UNIFIED_ASSISTANT, contract §5 + v3 TurnResult).
// Right-hand panel on wide screens (the page makes room), bottom sheet on phones (#95).
// History + session per student (#91), restored with formatting and buttons (#90), works signed out (#92),
// join needs an inline confirm (#93); v3: suggestion chips, "Used your notes", Undo for saved notes.
"use strict";

const assistant = { key: null, data: { sessionId: null, entries: [] } };
const MAX_ENTRIES = 40;
const STARTERS = ["Who's going out tonight?", "Something spicy under RM15", "Plan Friday 7pm dinner at Mid Valley"];
const isWideScreen = () => window.matchMedia("(min-width: 651px)").matches;
const assistantStoreKey = () => "fnf_assistant_" + (currentUser() || "guest");
const strList = v => Array.isArray(v) ? v.filter(x => typeof x === "string" && x.trim()).map(x => x.trim()).slice(0, 6) : [];

// ---------- per-student storage (#91) ----------
function loadAssistantStore() {
 assistant.key = assistantStoreKey();
 const d = store.get(assistant.key, null);
 assistant.data = d && Array.isArray(d.entries)
  ? { sessionId: typeof d.sessionId === "string" ? d.sessionId : null, entries: d.entries.slice(-MAX_ENTRIES) }
  : { sessionId: null, entries: [] };
 renderAssistantLog();
 renderWho();
}
function saveAssistantStore() {
 assistant.data.entries = assistant.data.entries.slice(-MAX_ENTRIES);
 store.set(assistant.key, assistant.data);
}
function renderWho() {
 const user = currentUser();
 const who = $("assistant-who");
 who.hidden = !!user;
 who.textContent = user
  ? ""
  : "Chatting as a guest. Food questions work; sign in to join rides or save your tastes.";
}

// ---------- rendering (#89, #90) ----------
function renderAssistantLog() {
 const log = $("assistant-log");
 log.replaceChildren();
 if (assistant.data.entries.length === 0) log.append(emptyState());
 assistant.data.entries.forEach((e, i) => renderEntry(e, i === assistant.data.entries.length - 1));
 log.scrollTop = log.scrollHeight;
}
function emptyState() {
 const box = el("div", "a-empty");
 box.append(el("h3", null, "What are you after?"),
  el("p", null, "I can find food that fits your tastes, show who's heading out, and plan the trip. Try one of these:"));
 const starters = el("div", "a-starters");
 ((typeof contextStarters === "function" && contextStarters()) || STARTERS).forEach(t => {
  const b = el("button", "chip", t); b.type = "button";
  b.addEventListener("click", () => sendToAssistant(t));
  starters.append(b);
 });
 rovingChips(starters, "toolbar", "Example questions"); // one tab stop; arrow keys move between them
 starters.setAttribute("aria-orientation", "vertical"); // stacked, so Up/Down move as well
 box.append(starters);
 return box;
}
function addEntry(entry) {
 entry.at = entry.at || new Date().toISOString();
 assistant.data.entries.push(entry);
 saveAssistantStore();
 renderEntry(entry, true);
}
function shortTime(iso) {
 const d = new Date(iso);
 if (isNaN(d)) return "";
 const h = d.getHours();
 return `${h % 12 || 12}:${pad2(d.getMinutes())} ${h >= 12 ? "pm" : "am"}`;
}
function renderEntry(entry, isLast) {
 const log = $("assistant-log");
 log.querySelectorAll(".a-empty").forEach(n => n.remove());
 log.querySelectorAll(".a-suggest").forEach(n => n.remove()); // suggestions belong to the newest reply only
 const role = entry.role === "user" ? "a-user" : entry.role === "system" ? "a-system" : "a-ai";
 const row = el("div", "a-row " + role);
 const bubble = el("div", "a-bubble");
 if (entry.role === "user") {
  if (typeof entry.thumb === "string" && entry.thumb.startsWith("data:image/jpeg;base64,")) {
   const img = el("img", "a-photo");
   img.src = entry.thumb; img.alt = "Your photo";
   bubble.append(img);
  }
  if (entry.text) bubble.append(el("span", null, entry.text));
 }
 else renderMiniMarkdown(bubble, entry.text || "");
 row.append(bubble);

 const actions = cleanActions(entry.actions);
 const undo = actions.find(a => a.type === "undo_pref");
 const meta = el("div", "a-meta");
 if (undo) meta.append(undoControl(entry, undo)); // before the hover-only time so it never floats
 // who wrote it: ILMU AI wording our checked facts, or our own text when the AI was off or its wording failed the checks
 if (entry.role === "ai" && typeof entry.by === "string") meta.append(el("span", "a-by" + (entry.by === "ai" ? " is-ai" : ""), entry.by === "ai" ? "ILMU AI · from our data" : "From our data"));
 if (entry.at) {
  const t = el("time", "a-time", shortTime(entry.at));
  t.dateTime = entry.at;
  meta.append(t);
 }
 if (meta.childNodes.length) row.append(meta);

 const used = strList(entry.usedNotes);
 if (used.length) row.append(el("p", "a-used", `Used your notes: ${used.join(" · ")}`));
 const chips = actions.filter(a => a.type !== "undo_pref");
 if (chips.length) row.append(actionRow(chips));
 log.append(row);

 const sugg = strList(entry.suggestions);
 if (isLast && entry.role !== "user" && sugg.length) {
  const s = el("div", "a-suggest");
  sugg.forEach(text => {
   const b = el("button", "chip", text); b.type = "button";
   b.addEventListener("click", () => sendToAssistant(text)); // sends exactly that text
   s.append(b);
  });
  rovingChips(s, "toolbar", "Suggested replies");
  log.append(s);
 }
 log.scrollTop = log.scrollHeight;
}

/** "Undo" next to a note the assistant saved straight away → DELETE /ai/preferences/{id}. */
function undoControl(entry, a) {
 const words = MEMORY_WORDS[memoryLang(a.label)];
 if (entry.undone) return el("span", "a-undone", words.undone);
 const b = smallButton(a.label || words.undo, async () => {
  if (!currentUser()) { addEntry({ role: "system", text: "Sign in first to change your saved notes." }); return; }
  await withBusy(b, "Undoing…", async () => {
   try {
    const res = await api(`/ai/preferences/${encodeURIComponent(a.value)}`, { method: "DELETE" });
    if (typeof renderAll === "function") renderAll(res);
    markUndone(entry, b, words);
   } catch (err) {
    if (err.status === 404) markUndone(entry, b, words); // already gone
    else addEntry({ role: "system", text: `Couldn't undo: ${err.message}` });
   }
  });
 }, "link-btn");
 b.setAttribute("aria-label", words.undoAria);
 return b;
}
function markUndone(entry, btn, words) {
 entry.undone = true;
 saveAssistantStore();
 if (btn.isConnected) btn.replaceWith(el("span", "a-undone", (words || MEMORY_WORDS.en).undone));
}

/** Safe mini-markdown via DOM nodes: paragraphs, "- " bullets → <ul>, "1." lists → <ol> keeping numbers (#89), **bold**, *italic*. */
function renderMiniMarkdown(box, text) {
 let list = null, listType = null;
 String(text).split(/\r?\n/).forEach(line => {
  const t = line.trim();
  const bullet = /^[-•*]\s+(.*)$/.exec(t);
  const num = /^(\d{1,3})[.)]\s+(.*)$/.exec(t);
  if (bullet || num) {
   const type = bullet ? "ul" : "ol";
   if (!list || listType !== type) {
    list = el(type, "assistant-list");
    if (num) list.start = Number(num[1]);
    box.append(list);
    listType = type;
   }
   const li = el("li");
   if (num) li.value = Number(num[1]); // keep the number the assistant wrote
   appendInline(li, bullet ? bullet[1] : num[2]);
   list.append(li);
   return;
  }
  list = null; listType = null;
  if (t === "") return;
  const p = el("p");
  appendInline(p, line);
  box.append(p);
 });
}
function appendInline(node, line) {
 // [label](https://… or tel:…) becomes a link; any other scheme stays plain text
 const re = /(\[[^\]]+\]\((?:https?:\/\/|tel:)[^)\s]+\)|\*\*[^*]+\*\*|\*[^*\s][^*]*\*)/g;
 let last = 0, m;
 while ((m = re.exec(line)) !== null) {
  if (m.index > last) node.append(line.slice(last, m.index));
  if (m[0].startsWith("[")) {
   const at = m[0].indexOf("](");
   const href = m[0].slice(at + 2, -1);
   const a = el("a", "link", m[0].slice(1, at));
   a.href = href;
   if (!href.startsWith("tel:")) { a.target = "_blank"; a.rel = "noopener noreferrer"; }
   node.append(a);
  } else node.append(m[0].startsWith("**") ? el("strong", null, m[0].slice(2, -2)) : el("em", null, m[0].slice(1, -1)));
  last = m.index + m[0].length;
 }
 if (last < line.length) node.append(line.slice(last));
}

// ---------- actions (#92, #93) ----------
// polish: the save / undo follow-ups speak the language Java picked for the button ("Ingat ini" → BM, "记住" → 中文)
const MEMORY_WORDS = {
 en: { remembered: (n, t) => `Remembered “${n}”${t ? ` (${t})` : ""}.`, dup: "You already had that note — nothing new was saved.", undo: "Undo",
  undone: "Undone — not remembered.", forgot: "Okay — I've forgotten that note.", undoAria: "Undo — forget the note I just saved" },
 ms: { remembered: (n, t) => `Diingat: “${n}”${t ? ` (${t})` : ""}.`, dup: "Nota itu dah ada — tiada yang baru disimpan.", undo: "Batal",
  undone: "Dibatalkan — tidak diingat.", forgot: "Okey — saya dah lupakan nota itu.", undoAria: "Batal — lupakan nota yang baru disimpan" },
 zh: { remembered: (n, t) => `已记住“${n}”${t ? `（${t}）` : ""}。`, dup: "这条笔记你已经有了——没有新保存。", undo: "撤销",
  undone: "已撤销——没有保存。", forgot: "好的——我已经忘掉那条笔记。", undoAria: "撤销——忘掉刚保存的笔记" }
};
function memoryLang(label) {
 const l = String(label || "");
 if (/^(Ingat ini|Simpan: |Batal$)/.test(l)) return "ms";
 if (/^(记住|保留：|撤销)/.test(l)) return "zh";
 return "en";
}

const ACTION_TYPES = ["join_group", "save_pref", "open_maps", "open_link", "fill_search", "fill_carpool", "undo_pref"];
const NEEDS_SIGN_IN = ["join_group", "save_pref", "undo_pref"];
/** Keep only plain strings so stored history can't smuggle anything odd back in. */
function cleanActions(actions) {
 if (!Array.isArray(actions)) return [];
 const s = v => v == null ? null : String(v);
 return actions.filter(a => a && ACTION_TYPES.includes(a.type))
  .map(a => ({ type: a.type, label: s(a.label) || a.type, value: s(a.value) || "", confirm: s(a.confirm) }));
}
function actionRow(actions) {
 const row = el("div", "a-actions");
 actions.forEach(a => {
  const b = el("button", "chip", a.label); b.type = "button";
  b.addEventListener("click", () => onAction(a, b, row));
  row.append(b);
 });
 rovingChips(row, "toolbar", "Actions for this reply");
 return row;
}
function onAction(a, btn, row) {
 if (NEEDS_SIGN_IN.includes(a.type) && !currentUser()) {
  addEntry({ role: "system", text: "Sign in with your student ID and PIN first, then tap the button again." });
  openAuthPanel();
  return;
 }
 const question = a.confirm || (a.type === "join_group" ? "Join this ride? You'll be in its group chat and arrange the car together." : null);
 if (question) showActionConfirm(a, btn, row, question);
 else runAction(a, btn);
}
function showActionConfirm(a, btn, row, question) {
 const log = $("assistant-log");
 log.querySelectorAll(".assistant-confirm").forEach(n => n.remove());
 const box = el("div", "confirm-row assistant-confirm");
 box.setAttribute("role", "group");
 box.append(el("span", null, question));
 const yes = el("button", "button", "Yes, join"); yes.type = "button";
 if (a.type !== "join_group") yes.textContent = "Yes";
 const no = el("button", "button outline", "Cancel"); no.type = "button";
 yes.addEventListener("click", () => withBusy(yes, "Working…", async () => { box.remove(); await runAction(a, btn); }));
 no.addEventListener("click", () => { box.remove(); addEntry({ role: "system", text: "Cancelled — nothing was changed." }); });
 box.append(yes, no);
 row.after(box);
 log.scrollTop = log.scrollHeight;
 yes.focus();
}

async function runAction(a, btn) {
 let ok = false;
 await withBusy(btn, "Working…", async () => {
  try { ok = await performAction(a); }
  catch (err) { addEntry({ role: "system", text: `Couldn't do that: ${err.message}` }); }
 });
 if (ok && (a.type === "join_group" || a.type === "save_pref")) {
  btn.disabled = true; // done once
  const group = btn.closest("[data-roving]");
  if (group) syncRoving(group); // keep the row reachable with Tab
 }
}

async function performAction(a) {
 if (a.type === "join_group") {
  const g = await joinGroupById(a.value);
  addEntry({ role: "ai", text: `You're in the ride to **${g.destinationArea}** — ${g.memberCount}/${g.capacity} going. I've opened its group chat in **Rides**.` });
  minimiseOnSmallScreen();
  openChat(g);
  return true;
 }
 if (a.type === "save_pref") {
  const words = MEMORY_WORDS[memoryLang(a.label)];
  const res = await saveFromAssistant(a.value) || {};
  if (res.duplicate) { addEntry({ role: "ai", text: words.dup }); return true; }
  const note = res.note && res.note.text ? res.note.text : a.value;
  const tags = res.note && Array.isArray(res.note.tags) ? res.note.tags.map(t => t.label).join(", ") : "";
  const conflicts = Array.isArray(res.conflicts) && res.conflicts.length ? "\n" + res.conflicts.join("\n") : "";
  const undo = res.note && res.note.id ? [{ type: "undo_pref", label: words.undo, value: String(res.note.id) }] : [];
  addEntry({ role: "ai", text: words.remembered(note, tags) + conflicts, actions: undo });
  return true;
 }
 if (a.type === "undo_pref") {
  const res = await api(`/ai/preferences/${encodeURIComponent(a.value)}`, { method: "DELETE" });
  if (typeof renderAll === "function") renderAll(res);
  addEntry({ role: "ai", text: MEMORY_WORDS[memoryLang(a.label)].forgot });
  return true;
 }
 if (a.type === "open_maps" || a.type === "open_link") { // open_link: a web search result (AI plan D)
  const url = safeUrl(a.value);
  if (url) window.open(url, "_blank", "noopener");
  else addEntry({ role: "system", text: "That link doesn't look safe to open." });
  return !!url;
 }
 if (a.type === "fill_search") {
  const [cuisine, budget] = a.value.split("|");
  if (cuisine) $("cuisine").value = cuisine;
  if (budget) $("budget").value = budget;
  minimiseOnSmallScreen();
  showView("food");
  $("search-form").requestSubmit();
  addEntry({ role: "ai", text: "Ran that search in **Food**." });
  return true;
 }
 if (a.type === "fill_carpool") {
  const [destinationArea, departureDateTime, preferredGroupSize, pickupPoint, returnBy] = a.value.split("|");
  minimiseOnSmallScreen();
  showView("rides");
  openRideSheet({ destinationArea, departureDateTime, preferredGroupSize, pickupPoint, returnBy }, true);
  addEntry({ role: "ai", text: "I filled in **Start a ride** — check it, then press Start ride. Nothing has been created yet." });
  return true;
 }
 return false;
}

// ---------- sending ----------
// ---------- conversation history (spec v3: ChatGPT-style sidebar; new chat destroys nothing) ----------
const ORIGIN_LABELS = { home: "Home", rides: "Rides", plan: "Plan", tastes: "Tastes", assistant: "Chat" };
function assistantOrigin() {
  const v = typeof currentView === "function" ? currentView() : null;
  return ORIGIN_LABELS[v] ? v : "assistant";
}
let historyTimer = null;
function renderHistorySidebar() {
  const list = $("assistant-history");
  if (!list) return;
  const uid = currentUser() || null;
  const qs = uid ? `?userId=${encodeURIComponent(uid)}` : "";
  api(`/assistant/conversations${qs}`).then(items => {
    list.replaceChildren();
    if (!Array.isArray(items) || items.length === 0) {
      list.append(el("p", "a-history-empty", uid ? "No conversations yet — your chats from every page appear here." : "Sign in to keep your chat history across visits."));
      return;
    }
    items.slice(0, 30).forEach(c => {
          const item = el("button", "a-history-item" + (c.sessionId === assistant.data.sessionId ? " current" : ""));
      item.type = "button";
      const title = el("span", "a-history-title", c.title || "New conversation");
      const meta = el("span", "a-history-meta", `${ORIGIN_LABELS[c.origin] || "Chat"} · ${shortTime(c.lastAt)}`);
      item.append(title, meta);
      item.addEventListener("click", () => loadConversation(c.sessionId));
      list.append(item);
    });
  }).catch(() => { /* history is optional; silent */ });
}
async function loadConversation(sessionId) {
  const uid = currentUser() || null;
  const qs = uid ? `?userId=${encodeURIComponent(uid)}` : "";
  try {
    const msgs = await api(`/assistant/conversations/${encodeURIComponent(sessionId)}/messages${qs}`);
    assistant.data = { sessionId, entries: (Array.isArray(msgs) ? msgs : []).map(m => ({ role: m.role === "user" ? "user" : "ai", text: m.text || "", at: m.at })) };
    saveAssistantStore();
    renderAssistantLog();
    renderHistorySidebar();
    assistantToggle(true);
  } catch (err) { addEntry({ role: "system", text: `Couldn't open that conversation: ${err.message}` }); }
}
// refresh the sidebar (debounced) when the panel opens
const histObserver = new MutationObserver(() => {
  if (historyTimer) clearTimeout(historyTimer);
  historyTimer = setTimeout(renderHistorySidebar, 600);
});
if ($("assistant-panel")) histObserver.observe($("assistant-panel"), { attributes: true, attributeFilter: ["hidden"] });

$("assistant-form").addEventListener("submit", e => { e.preventDefault(); sendToAssistant(); });

function resizeAssistantInput() {
 const input = $("assistant-input");
 input.style.height = "auto";
 const height = Math.min(Math.max(input.scrollHeight, 40), 144);
 input.style.height = `${height}px`;
 input.classList.toggle("has-multiline", height > 40 || input.value.includes("\n"));
}
$("assistant-input").addEventListener("input", resizeAssistantInput);
$("assistant-input").addEventListener("keydown", event => {
 if (!event.isComposing && event.key === "Enter" && (event.ctrlKey || event.metaKey)) {
  event.preventDefault();
  $("assistant-form").requestSubmit();
 }
});
resizeAssistantInput();

/** Send the input box, or `preset` (starter / suggestion chips send exactly their text). */
async function sendToAssistant(preset) {
 const input = $("assistant-input"), btn = $("assistant-send");
 const text = (typeof preset === "string" ? preset : input.value).trim();
 const photo = typeof preset !== "string" && typeof takePendingPhoto === "function" ? takePendingPhoto() : null; // "+ Photo"
 if ((!text && !photo) || btn.dataset.busy === "1") return;
 addEntry(photo ? { role: "user", text, thumb: photo.thumb } : { role: "user", text });
 if (typeof preset !== "string") {
  input.value = "";
  resizeAssistantInput();
 }
 const key = assistant.key; // the conversation this turn belongs to
 const log = $("assistant-log");
 log.querySelectorAll(".a-suggest").forEach(n => n.remove());
 const typing = el("div", "a-row a-ai a-typing");
 const bubble = el("div", "a-bubble");
 const dots = el("span", "dots"); dots.setAttribute("aria-hidden", "true");
 dots.append(el("i"), el("i"), el("i"));
 bubble.append(dots, "Thinking…");
 typing.append(bubble);
 log.append(typing);
 log.scrollTop = log.scrollHeight;
 await withBusy(btn, "…", async () => {
  try {
   const body = { text, origin: assistantOrigin() };
   if (assistant.data.sessionId) body.sessionId = assistant.data.sessionId;
   const seenId = typeof assistantRestaurantId === "function" ? assistantRestaurantId() : null;
   if (seenId) body.restaurantId = seenId; // "how do I get there?" = the restaurant you just looked at
   if (typeof assistantAboutFields === "function") Object.assign(body, assistantAboutFields()); // "+ About my ride / plan / tastes"
   if (photo) body.image = photo.base64;
   const r = await api(photo ? "/assistant/photo" : "/assistant/chat", { method: "POST", body }) || {};
   typing.remove();
   if (assistant.key !== key) return; // signed in/out while waiting: don't mix histories
   if (typeof r.aiDiagnostic === "string" && r.aiDiagnostic) {
    console.warn("[404 Food Not Found] AI fallback used:", r.aiDiagnostic);
   }
   if (typeof r.sessionId === "string") assistant.data.sessionId = r.sessionId;
   addEntry({ role: "ai", by: r.aiComposed === true ? "ai" : "java", text: r.reply || "(no reply)", actions: cleanActions(r.actions), suggestions: strList(r.suggestions), usedNotes: strList(r.usedNotes) });
   if (cleanActions(r.actions).some(a => a.type === "undo_pref") && typeof refreshPrefs === "function") refreshPrefs();
   if ($("assistant-panel").hidden) setAssistantDot(true);
   renderHistorySidebar(); // new conversation or new title may have appeared
  } catch (err) {
   typing.remove();
   if (err.status === 401) { addEntry({ role: "system", text: "Your session expired — sign in again. You can keep chatting as a guest." }); return; }
   if (assistant.key === key) addEntry({ role: "system", text: `Assistant unavailable: ${err.message}` });
  }
 });
 if (typeof preset !== "string" || isWideScreen()) input.focus({ preventScroll: true });
}

$("assistant-reset").addEventListener("click", () => withBusy($("assistant-reset"), "Starting…", async () => {
 let sid = null, problem = null;
 try {
  const r = await api("/assistant/reset", { method: "POST", body: {} });
  sid = typeof r === "string" ? r.trim() : r && typeof r.sessionId === "string" ? r.sessionId : null;
 } catch (err) { problem = err.message; }
 assistant.data = { sessionId: sid, entries: [] };
 saveAssistantStore();
 renderAssistantLog();
 if (problem) addEntry({ role: "system", text: `Started fresh on this device (server: ${problem}).` });
 $("assistant-input").focus();
}));

// ---------- open / close (#94, #95) ----------
function setAssistantDot(on) { $("assistant-dot").hidden = !on; $("tabbar-dot").hidden = !on; }
let assistantOpener = null;
function assistantToggle(open, opts) {
 const panel = $("assistant-panel");
 const show = open !== undefined ? open : panel.hidden;
 const hadFocus = panel.contains(document.activeElement);
 if (show && !panel.hidden === show) { if (!(opts && opts.noFocus)) $("assistant-input").focus(); return; }
 if (show) assistantOpener = document.activeElement;
 panel.hidden = !show;
 ["assistant-toggle", "tabbar-ask"].forEach(id => $(id).setAttribute("aria-expanded", String(show)));
 // Keep the explicit name for the icon-only collapsed sidebar button.
 document.body.classList.toggle("assistant-open", show);
 if (isWideScreen()) store.set("fnf_assistant_open", show); // #95 only remembered on wide screens
 if (show) {
  setAssistantDot(false);
  if (!assistant.data.entries.length) renderAssistantLog(); // starters for the screen you're on
  if (typeof renderAssistantContext === "function") renderAssistantContext();
  $("assistant-log").scrollTop = $("assistant-log").scrollHeight;
  if (!(opts && opts.noFocus)) $("assistant-input").focus();
 } else if (hadFocus) {
  (assistantOpener && assistantOpener.isConnected ? assistantOpener : $(isWideScreen() ? "assistant-toggle" : "tabbar-ask")).focus();
 }
}
function minimiseOnSmallScreen() { if (!isWideScreen()) assistantToggle(false); } // never cover what we just opened

$("assistant-toggle").addEventListener("click", () => assistantToggle());
$("tabbar-ask").addEventListener("click", () => assistantToggle());
$("assistant-close").addEventListener("click", () => assistantToggle(false));
$("assistant-panel").addEventListener("keydown", e => { if (e.key === "Escape") assistantToggle(false); });

// ---------- phone sheet resizing ----------
(function setupAssistantSheetResize() {
 const panel = $("assistant-panel"), grip = $("assistant-sheet-grab"), status = $("assistant-sheet-size-status");
 const sizes = [
  { id: "compact", label: "Compact" },
  { id: "standard", label: "Standard" },
  { id: "expanded", label: "Expanded" }
 ];
 const isPhone = () => window.matchMedia("(max-width:650px)").matches;
 let drag = null, ignoreNextClick = false, snapTimer = null;

 function announceSize(size, announce) {
  const label = sizes.find(item => item.id === size)?.label || "Standard";
  grip.setAttribute("aria-label", `Assistant height: ${label}. Activate to cycle sizes.`);
  if (announce && status) status.textContent = `Assistant height changed to ${label.toLowerCase()}.`;
 }

 function stopSnapping() {
  if (snapTimer) { clearTimeout(snapTimer); snapTimer = null; }
  if (panel.classList.contains("assistant-sheet-snapping")) panel.style.height = `${panel.getBoundingClientRect().height}px`;
  panel.classList.remove("assistant-sheet-snapping");
 }

 function getSnapPoints() {
  const previousSize = panel.dataset.sheetSize;
  stopSnapping();
  const previousHeight = panel.style.height;
  panel.style.removeProperty("height");
  const points = sizes.map(size => {
   panel.dataset.sheetSize = size.id;
   return { ...size, height: panel.getBoundingClientRect().height };
  });
  if (previousSize) panel.dataset.sheetSize = previousSize;
  else delete panel.dataset.sheetSize;
  if (previousHeight) panel.style.height = previousHeight;
  return points;
 }

 function setSheetSize(size, animate) {
  const currentHeight = panel.getBoundingClientRect().height;
  stopSnapping();
  if (animate && !panel.hidden && isPhone()) {
   panel.style.height = `${currentHeight}px`;
   panel.dataset.sheetSize = size.id;
   panel.classList.add("assistant-sheet-snapping");
   requestAnimationFrame(() => {
    panel.style.removeProperty("height");
    snapTimer = window.setTimeout(() => {
     panel.classList.remove("assistant-sheet-snapping");
     snapTimer = null;
    }, 360);
   });
  } else {
   panel.dataset.sheetSize = size.id;
   panel.style.removeProperty("height");
  }
  announceSize(size.id, true);
 }

 function nextSize() {
  const current = panel.dataset.sheetSize || "standard";
  const index = sizes.findIndex(size => size.id === current);
  return sizes[(index + 1) % sizes.length];
 }

 grip.addEventListener("click", event => {
  if (ignoreNextClick) { ignoreNextClick = false; event.preventDefault(); return; }
  if (!isPhone() || panel.hidden) return;
  setSheetSize(nextSize(), true);
 });

 grip.addEventListener("pointerdown", event => {
  if (!isPhone() || panel.hidden || !event.isPrimary || (event.pointerType === "mouse" && event.button !== 0)) return;
  const points = getSnapPoints();
  drag = { pointerId: event.pointerId, startY: event.clientY, startHeight: panel.getBoundingClientRect().height, points, moved: false };
  grip.setPointerCapture(event.pointerId);
  panel.classList.add("assistant-sheet-dragging");
 });

 grip.addEventListener("pointermove", event => {
  if (!drag || event.pointerId !== drag.pointerId) return;
  const delta = drag.startY - event.clientY;
  if (!drag.moved && Math.abs(delta) < 6) return;
  drag.moved = true;
  const min = drag.points[0].height, max = drag.points[drag.points.length - 1].height;
  panel.style.height = `${Math.max(min, Math.min(max, drag.startHeight + delta))}px`;
  event.preventDefault();
 });

 function finishDrag(event) {
  if (!drag || event.pointerId !== drag.pointerId) return;
  const completed = drag;
  drag = null;
  if (grip.hasPointerCapture(event.pointerId)) grip.releasePointerCapture(event.pointerId);
  panel.classList.remove("assistant-sheet-dragging");
  if (!completed.moved) return;
  ignoreNextClick = true;
  window.setTimeout(() => { ignoreNextClick = false; }, 0);
  const height = panel.getBoundingClientRect().height;
  const target = completed.points.reduce((best, point) => Math.abs(point.height - height) < Math.abs(best.height - height) ? point : best);
  setSheetSize(target, true);
 }
 grip.addEventListener("pointerup", finishDrag);
 grip.addEventListener("pointercancel", finishDrag);
 announceSize(panel.dataset.sheetSize || "standard", false);
})();

// ---------- desktop panel width resizing ----------
(function setupAssistantPanelWidthResize() {
 const panel = $("assistant-panel"), grip = $("assistant-panel-resize"), status = $("assistant-panel-resize-status");
 const isDesktop = () => window.matchMedia("(min-width:961px)").matches;
 let drag = null, ignoreNextClick = false;

 function defaultWidth() {
  const viewportWidth = document.documentElement.clientWidth;
  return viewportWidth <= 1280 ? Math.min(400, viewportWidth * 0.34) : Math.min(460, viewportWidth * 0.38);
 }

 function limits() {
  const width = document.documentElement.clientWidth, standard = defaultWidth();
  // the page beside it keeps at least 640 px, so its forms and cards never squeeze into one word per line
  const side = document.getElementById("sidebar"), sideW = side ? side.getBoundingClientRect().width : 0;
  return { min: Math.min(320, standard), standard, max: Math.max(standard, Math.min(width * 0.7, 900, width - sideW - 640)) };
 }

 function currentWidth() {
  return panel.getBoundingClientRect().width || defaultWidth();
 }

 function announceWidth(width, announce) {
  const value = Math.round(width);
  grip.setAttribute("aria-label", `Resize assistant panel width. Current width: ${value} pixels.`);
  if (announce && status) status.textContent = `Assistant panel width changed to ${value} pixels.`;
 }

 function setWidth(width, announce) {
  const bounds = limits();
  const value = Math.round(Math.max(bounds.min, Math.min(bounds.max, width)));
  document.documentElement.style.setProperty("--assistant-w", `${value}px`);
  announceWidth(value, announce);
 }

 function presets() {
  const bounds = limits();
  return Array.from(new Set([bounds.min, bounds.standard, bounds.max].map(Math.round))).sort((a, b) => a - b);
 }

 grip.addEventListener("click", event => {
  if (ignoreNextClick) { ignoreNextClick = false; event.preventDefault(); return; }
  if (!isDesktop() || panel.hidden) return;
  const choices = presets(), width = currentWidth();
  const index = choices.reduce((best, value, i) => Math.abs(value - width) < Math.abs(choices[best] - width) ? i : best, 0);
  setWidth(choices[(index + 1) % choices.length], true);
 });

 grip.addEventListener("keydown", event => {
  if (!isDesktop() || panel.hidden) return;
  const bounds = limits(), width = currentWidth();
  if (event.key === "ArrowLeft") setWidth(width + 32, true);
  else if (event.key === "ArrowRight") setWidth(width - 32, true);
  else if (event.key === "Home") setWidth(bounds.min, true);
  else if (event.key === "End") setWidth(bounds.max, true);
  else return;
  event.preventDefault();
 });

 grip.addEventListener("pointerdown", event => {
  if (!isDesktop() || panel.hidden || !event.isPrimary || (event.pointerType === "mouse" && event.button !== 0)) return;
  const bounds = limits();
  drag = { pointerId: event.pointerId, startX: event.clientX, startWidth: currentWidth(), bounds, moved: false };
  grip.setPointerCapture(event.pointerId);
  panel.classList.add("assistant-panel-resizing");
 });

 grip.addEventListener("pointermove", event => {
  if (!drag || event.pointerId !== drag.pointerId) return;
  const delta = drag.startX - event.clientX;
  if (!drag.moved && Math.abs(delta) < 6) return;
  drag.moved = true;
  const width = Math.max(drag.bounds.min, Math.min(drag.bounds.max, drag.startWidth + delta));
  document.documentElement.style.setProperty("--assistant-w", `${Math.round(width)}px`);
  event.preventDefault();
 });

 function finishDrag(event) {
  if (!drag || event.pointerId !== drag.pointerId) return;
  const completed = drag;
  drag = null;
  if (grip.hasPointerCapture(event.pointerId)) grip.releasePointerCapture(event.pointerId);
  panel.classList.remove("assistant-panel-resizing");
  if (!completed.moved) return;
  ignoreNextClick = true;
  window.setTimeout(() => { ignoreNextClick = false; }, 0);
  announceWidth(currentWidth(), true);
 }
 grip.addEventListener("pointerup", finishDrag);
 grip.addEventListener("pointercancel", finishDrag);
 announceWidth(defaultWidth(), false);
})();

// ---------- start ----------
store.remove("fnf_assistant_history"); // v1 keys were shared by everyone on this browser
store.remove("fnf_assistant_session");
document.addEventListener("fnf:auth", loadAssistantStore); // switching users swaps history (#91)
loadAssistantStore();
if (isWideScreen() && store.get("fnf_assistant_open", false) === true) assistantToggle(true, { noFocus: true });
document.documentElement.classList.remove("assistant-first"); // the real open/closed state has taken over (see <head>)


// ---------- chat history controls: the back arrow closes the rail; History toggles its list ----------
(function(){
  const btn = $("a-history-collapse"), list = $("assistant-history");
  const strip = document.querySelector(".a-history");
  const backBtn = $("a-history-back");
  const expandBtn = document.querySelector(".a-history-expand");
  const phoneBtn = $("a-history-toggle-phone");
  const KEY = "fnf_history_hidden";
  const LIST_KEY = "fnf_history_list_hidden";
  const isPhone = () => window.matchMedia("(max-width:960px)").matches;
  function setRailCollapsed(c, keep){
    if(isPhone()) {
      if(strip) { strip.classList.remove("hidden-panel"); strip.classList.toggle("phone-open", !c); }  // drawer logic only
    } else {
      if(strip) { strip.classList.remove("phone-open"); strip.classList.toggle("hidden-panel", c); }  // strip collapses to 28px
    }
    if(backBtn) backBtn.setAttribute("aria-expanded", String(!c));
    if(expandBtn) {
      expandBtn.setAttribute("aria-expanded", String(c));
      expandBtn.setAttribute("aria-label", c ? "Show chat history" : "Hide chat history");
    }
    if(keep !== false) localStorage.setItem(KEY, String(c));
  }
  function railIsCollapsed(){
    return isPhone() ? !strip.classList.contains("phone-open") : strip.classList.contains("hidden-panel");
  }
  function setListCollapsed(c){
    if(list) list.hidden = c;
    if(btn) {
      btn.setAttribute("aria-expanded", String(!c));
    }
    localStorage.setItem(LIST_KEY, String(c));
  }
  const toggleRail = () => setRailCollapsed(!railIsCollapsed());
  if(backBtn) backBtn.addEventListener("click", () => setRailCollapsed(true));
  if(btn) btn.addEventListener("click", () => setListCollapsed(!list.hidden));
  if(expandBtn) expandBtn.addEventListener("click", () => setRailCollapsed(false));
  if(phoneBtn) phoneBtn.addEventListener("click", () => {
    if(isPhone()) toggleRail();
  });
  if(!isPhone() && localStorage.getItem(KEY) === "true") setRailCollapsed(true);
  // a guest has no history to show: start the rail collapsed so the chat gets the room (not remembered)
  else if(!isPhone() && localStorage.getItem(KEY) === null && typeof currentUser === "function" && !currentUser()) setRailCollapsed(true, false);
  setListCollapsed(localStorage.getItem(LIST_KEY) === "true");
})();
