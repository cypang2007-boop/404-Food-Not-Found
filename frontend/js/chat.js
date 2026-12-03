// chat.js — the temporary group chat of a trip: bubbles (mine right, others left), day separators,
// one-tap quick replies, incremental polling (#36), smart auto-scroll (#37), paused when hidden (#38),
// SYSTEM / flagged styling, PERSONAL_INFO / RATE_LIMITED / GROUP_CLOSED handling, hide + report (#17).
"use strict";

let chat = null; // {groupId, group, lastId, ids:Set, loaded, closed, lastDay, lastSender, lastAt}
const chatPoller = makePoller(pollChat, 3000);
const QUICK_REPLIES = ["I'm at the pickup point", "Running 5 min late", "Booked the Grab ✅", "Where are you?", "Can't make it, sorry"];

function activeChatGroupId() { return chat && !chat.closed ? chat.groupId : null; }

function openChat(g) {
 if (!currentUser() || !g) return;
 showView("rides");
 chatPoller.stop();
 chat = { groupId: g.groupId, group: g, lastId: null, ids: new Set(), loaded: false, closed: false, lastDay: null, lastSender: null, lastAt: null };
 renderChatHead(g);
 $("chat-log").replaceChildren(el("p", "chat-empty", "Loading messages…"));
 say($("chat-status"), "");
 setChatEnabled(true);
 $("chat-jump").hidden = true;
 $("trips-view").hidden = true;
 $("chat-panel").hidden = false;
 document.body.classList.add("chat-open");
 setChatState(g);
 markGroupSeen(g.groupId, g.messageCount);
 renderMyGroups(); // drop this trip's unread badge right away
 if (window.matchMedia("(min-width: 861px)").matches) $("chat-panel").scrollIntoView({ behavior: "smooth", block: "nearest" });
 if (!chat.closed) { $("chat-text").focus({ preventScroll: true }); chatPoller.start(); }
 syncQuickFade();
}
function renderChatHead(g) {
 $("chat-title").textContent = g.destinationArea || "Group chat";
 const lv = typeof leavesInText === "function" ? leavesInText(g) : "";
 const n = g.memberCount != null ? g.memberCount : (g.memberUserIds || []).length;
 $("chat-sub").textContent = [departureLabel(g), lv && g.status !== "DEPARTED" ? lv : "", `${n} ${n === 1 ? "person" : "people"}`].filter(Boolean).join(" · ");
}

function closeChat() {
 chatPoller.stop();
 const gid = chat && chat.groupId;
 if (chat && chat.ids.size) markGroupSeen(chat.groupId, chat.ids.size);
 chat = null;
 $("chat-panel").hidden = true;
 $("trips-view").hidden = false;
 document.body.classList.remove("chat-open");
 $("chat-panel").querySelectorAll(".report-form").forEach(n => n.remove());
 const card = gid && $("my-rides").querySelector(`.trip-card[data-group-id="${CSS.escape(gid)}"] .chat-btn`);
 if (card) card.focus({ preventScroll: true });
}
$("chat-close").addEventListener("click", closeChat);
$("chat-panel").addEventListener("keydown", e => {
 if (e.key === "Escape" && !e.target.closest(".report-form")) { e.preventDefault(); closeChat(); }
});

function setChatEnabled(on) {
 $("chat-text").disabled = !on;
 $("chat-send").disabled = !on;
 $("chat-quick").querySelectorAll("button").forEach(b => { b.disabled = !on; });
}
function showChatState(text, kind) {
 const s = $("chat-state");
 s.hidden = !text;
 s.textContent = text || "";
 s.className = "chat-state" + (kind ? " chat-state-" + kind : "");
}
/** DEPARTED → banner, chat still open; CLOSED / chatOpen:false → closed state. */
function setChatState(g) {
 if (!chat || chat.closed) return;
 if (g.status === "CLOSED" || g.chatOpen === false) {
  chatClosed(g.closedReason === "TRIP_FINISHED" ? "Trip finished — this chat has closed and its messages were deleted."
   : "This ride is closed — its chat has been deleted.");
  return;
 }
 if (g.status === "DEPARTED") showChatState("Trip time — the chat stays open for 3 hours so you can find each other.", "departed");
 else showChatState("");
}
function chatClosed(message) {
 if (!chat) return;
 chat.closed = true;
 chatPoller.stop();
 setChatEnabled(false);
 showChatState(message, "closed");
 say($("chat-status"), "");
}

async function pollChat() {
 if (!chat || chat.closed) return;
 const c = chat;
 const q = c.lastId ? `?after=${encodeURIComponent(c.lastId)}` : ""; // #36 only what's new
 try {
  const msgs = await api(`/carpools/${encodeURIComponent(c.groupId)}/messages${q}`);
  if (chat !== c || c.closed) return;
  if (c.reconnecting) { c.reconnecting = false; setChatState(c.group); }
  appendMessages(c, Array.isArray(msgs) ? msgs : []);
 } catch (err) {
  if (chat !== c) return;
  if (err.code === "GROUP_CLOSED") chatClosed("This ride has closed — its chat has been deleted.");
  else if (err.status === 403 || err.status === 404) { chatClosed("You're no longer in this ride, so the chat is closed."); refreshMyGroups(); }
  else if (err.status !== 401) { c.reconnecting = true; showChatState("Connection problem — retrying…", "warn"); }
 }
}
/** Fetch new messages now (e.g. after the fare changed, which posts a SYSTEM message). */
function chatKick(groupId) { if (chat && !chat.closed && String(chat.groupId).toLowerCase() === String(groupId).toLowerCase()) pollChat(); }

function dayLabel(d) {
 const today = nowKL(); today.setHours(0, 0, 0, 0);
 const x = new Date(d); x.setHours(0, 0, 0, 0);
 const diff = Math.round((today - x) / 86400000);
 if (diff === 0) return "Today";
 if (diff === 1) return "Yesterday";
 return `${DOW[d.getDay()]} ${d.getDate()} ${MON[d.getMonth()]}`;
}

function appendMessages(c, msgs) {
 const log = $("chat-log");
 const firstLoad = !c.loaded;
 const nearBottom = log.scrollHeight - log.scrollTop - log.clientHeight < 48; // #37 measured BEFORE appending
 warmDisplayNameCache([...(c.group.memberUserIds || []), ...msgs.map(m => m && m.senderId)]);
 let added = 0, mine = false;
 msgs.forEach(m => {
  if (!m || !m.messageId || c.ids.has(m.messageId)) return; // dedupe overlapping polls
  c.ids.add(m.messageId);
  c.lastId = m.messageId;
  if (added === 0) log.querySelectorAll(".chat-empty").forEach(n => n.remove());
  const d = parseLocal(m.sentAt);
  const dayKey = d ? d.toDateString() : null;
  if (dayKey && dayKey !== c.lastDay) {
   const sep = el("p", "chat-day", dayLabel(d));
   log.append(sep);
   c.lastDay = dayKey; c.lastSender = null;
  }
  log.append(messageLine(m, c, d));
  added++;
  if (m.senderId === currentUser()) mine = true;
 });
 c.loaded = true;
 if (firstLoad && c.ids.size === 0) log.replaceChildren(el("p", "chat-empty", "No messages yet. Say hi — or tap a quick reply below."));
 if (!added) return;
 if (firstLoad || nearBottom || mine) { log.scrollTop = log.scrollHeight; $("chat-jump").hidden = true; }
 else $("chat-jump").hidden = false; // reading older messages: don't yank them down
 if (!document.hidden) markGroupSeen(c.groupId, c.ids.size);
}

function timeEl(m) {
 const t = el("time", "chat-time", chatTimeLabel(m.sentAt).replace(/^.*, /, "")); // #35 "7:05 pm" (the day is in the separator)
 t.dateTime = m.sentAt || "";
 t.title = friendlyDateTime(m.sentAt);
 return t;
}

function messageLine(m, c, d) {
 if (m.type === "SYSTEM" || m.senderId === "SYSTEM") {
  const p = el("p", "msg-system");
  p.dataset.systemText = String(m.text || "");
  const text = formatSystemMessage(p.dataset.systemText);
  p.append(el("span", null, text), timeEl(m));
  c.lastSender = null;
  return p;
 }
 const me = currentUser();
 const mineMsg = m.senderId === me;
 // consecutive messages from one person within 5 minutes stack without repeating the name/avatar
 const cont = c.lastSender === m.senderId && d && c.lastAt && (d - c.lastAt) < 5 * 60000;
 c.lastSender = m.senderId; c.lastAt = d;
 const row = el("div", "msg " + (mineMsg ? "msg-mine" : "msg-other") + (cont ? " cont" : ""));
 row.dataset.sender = m.senderId;
 row.dataset.id = m.messageId;
 row.dataset.mine = mineMsg ? "true" : "false";
 row.dataset.organiser = m.senderId === c.group.creatorId ? "true" : "false";
 const body = el("div", "msg-body");
 const profile = displayNameCache[m.senderId];
 const name = profile ? profile.displayName : (mineMsg ? "You" : "UM student");
 const avatar = profileAvatarButton(m.senderId, {
  creator: m.senderId === c.group.creatorId, displayName: profile && profile.displayName,
  extraClass: "msg-avatar", buttonClass: "msg-avatar-button"
 });
 row.append(avatar);
 if (!cont) {
  const who = el("span", "msg-who", name);
  if (mineMsg && profile) who.append(el("span", "msg-role", "you"));
  if (m.senderId === c.group.creatorId) who.append(el("span", "msg-role", "organiser"));
  body.append(who);
 }
 const bubble = el("p", "msg-bubble");
 if (mineMsg) bubble.append(el("span", "sr-only", "You: "));
 else if (cont) bubble.append(el("span", "sr-only", name + ": "));
 bubble.append(el("span", "msg-text", m.text), el("span", "msg-hidden-note", `Hidden — you hid ${profile ? profile.displayName : "this member"}. Show them again under Members.`));
 const meta = el("div", "msg-meta");
 meta.append(timeEl(m));
 if (mineMsg && m.flagged) meta.append(el("span", "flag-note", "flagged for the team to check"));
 if (!mineMsg) {
  const rep = smallButton("Report", () => openReportForm($("chat-panel"), c.groupId, m.senderId, m.messageId), "link-btn msg-report");
  rep.setAttribute("aria-label", `Report this message from ${profile ? profile.displayName : "this participant"}`);
  meta.append(rep);
  if (isHiddenMember(m.senderId)) row.classList.add("is-hidden");
 }
 body.append(bubble, meta);
 row.append(body);
 return row;
}

/** #17 hide/show a member's messages without re-rendering the log. */
function chatApplyHidden(memberId, hide) {
 $("chat-log").querySelectorAll(".msg[data-sender]").forEach(line => {
  if (line.dataset.sender === memberId) line.classList.toggle("is-hidden", hide);
 });
}

// ---------- sending ----------
$("chat-form").addEventListener("submit", e => {
 e.preventDefault();
 sendChat($("chat-text").value.trim(), { btn: $("chat-send"), fromInput: true });
});

/** Send `text`. opts {btn, fromInput (clear the box on success), allowPersonalInfo}. */
async function sendChat(text, opts) {
 opts = opts || {};
 if (!chat || chat.closed) return;
 const input = $("chat-text"), st = $("chat-status");
 if (!text) { say(st, "Type a message first.", "error"); input.focus(); return; }
 if (text.length > 500) { say(st, "Messages can be up to 500 characters.", "error"); return; }
 const c = chat;
 await withBusy(opts.btn, "Sending…", async () => {
  const body = { text };
  if (opts.allowPersonalInfo) body.allowPersonalInfo = true;
  try {
   const m = await api(`/carpools/${encodeURIComponent(c.groupId)}/messages`, { method: "POST", body });
   if (chat !== c) return;
   if (opts.fromInput && input.value.trim() === text) input.value = "";
   if (m && m.flagged) say(st, "Sent — it was flagged for the team to check. Nothing was blocked.", "info");
   else say(st, "");
   pollChat(); // fetch it (and anything newer) right away; ids dedupe overlapping polls
  } catch (err) { if (chat === c) handleSendError(err, text, opts); }
 });
 if (opts.fromInput) input.focus();
}

function handleSendError(err, text, opts) {
 const st = $("chat-status");
 if (err.code === "PERSONAL_INFO") {
  const anyway = smallButton("Send anyway", () => sendChat(text, Object.assign({}, opts, { btn: anyway, allowPersonalInfo: true })), "button small");
  const edit = smallButton("Edit", () => { say(st, ""); if (!opts.fromInput) $("chat-text").value = text; $("chat-text").focus(); }, "button small quiet");
  say(st, err.message || "Looks like a phone number/IC/email — send anyway?", "info", [anyway, edit]);
 } else if (err.code === "RATE_LIMITED" || err.status === 429) {
  say(st, "Slow down a little — wait a few seconds before sending again.", "error");
 } else if (err.code === "GROUP_CLOSED") {
  chatClosed("This ride has closed — its chat has been deleted.");
 } else if (err.code === "NOT_MEMBER") {
  chatClosed("You're no longer in this ride, so the chat is closed.");
  refreshMyGroups();
 } else {
  say(st, err.message, "error");
 }
}

// ---------- quick replies: one tap sends ----------
(function setupQuickReplies() {
 const box = $("chat-quick");
 box.replaceChildren(...QUICK_REPLIES.map(text => {
  const b = el("button", "chip", text); b.type = "button";
  b.setAttribute("aria-label", `Send: ${text}`);
  b.addEventListener("click", () => sendChat(text, { btn: b }));
  return b;
 }));
 rovingChips(box, "toolbar"); // one tab stop for the whole strip; arrow keys move along it
})();

// the quick-reply strip fades at the right edge while there are more replies to scroll to
function syncQuickFade() {
 const q = $("chat-quick");
 q.classList.toggle("more", q.scrollWidth - q.scrollLeft - q.clientWidth > 4);
}
$("chat-quick").addEventListener("scroll", syncQuickFade, { passive: true });
window.addEventListener("resize", syncQuickFade);

// ---------- scroll helper (#37) ----------
$("chat-jump").addEventListener("click", () => {
 const log = $("chat-log");
 log.scrollTop = log.scrollHeight;
 $("chat-jump").hidden = true;
});
$("chat-log").addEventListener("scroll", () => {
 const log = $("chat-log");
 if (log.scrollHeight - log.scrollTop - log.clientHeight < 48) $("chat-jump").hidden = true;
});

// ---------- hooks used by carpool.js ----------
function chatOnGroupsRefreshed(groups) {
 if (!chat || chat.closed) return;
 const g = groups.find(x => String(x.groupId).toLowerCase() === String(chat.groupId).toLowerCase());
 if (!g) { chatClosed("You're no longer in this ride — the chat is closed."); return; }
 chat.group = g;
 renderChatHead(g);
 if (!chat.reconnecting) setChatState(g);
}
function chatGroupGone(groupId) {
 if (chat && String(chat.groupId).toLowerCase() === String(groupId).toLowerCase()) closeChat();
}

document.addEventListener("fnf:auth", () => { if (chat || !$("chat-panel").hidden) closeChat(); }); // never show one student's chat to the next


// ---------- spec v3 #1: names + avatars in group chat ----------
const displayNameCache = window.fnfProfileCache;
const profileRequests = Object.create(null);
const PROFILE_CACHE_MS = 60 * 1000;
function renderChatProfile(id) {
 const profile = displayNameCache[id];
 if (!profile) return;
 $("chat-log").querySelectorAll(".msg-system[data-system-text]").forEach(line => {
  const time = line.querySelector("time");
  line.replaceChildren(el("span", null, formatSystemMessage(line.dataset.systemText)));
  if (time) line.append(time);
 });
 $("chat-log").querySelectorAll(".msg[data-sender]").forEach(row => {
  if (row.dataset.sender !== id) return;
  const who = row.querySelector(".msg-who");
  if (who) {
   who.replaceChildren(document.createTextNode(profile.displayName));
   if (row.dataset.mine === "true") who.append(el("span", "msg-role", "you"));
   if (row.dataset.organiser === "true") who.append(el("span", "msg-role", "organiser"));
  }
  const button = row.querySelector(".avatar-profile-button");
  if (button) button.setAttribute("aria-label", `View ${profile.displayName}'s profile`);
 });
 document.querySelectorAll(".member[data-member-id]").forEach(member => {
  if (member.dataset.memberId !== id) return;
  const name = member.querySelector(".member-name");
  if (name) name.textContent = profile.displayName;
  const button = member.querySelector(".avatar-profile-button");
  if (button) button.setAttribute("aria-label", `View ${profile.displayName}'s profile`);
 });
 document.querySelectorAll(".avatar[data-profile-id]").forEach(avatar => {
  if (avatar.dataset.profileId === id) paintProfileAvatar(avatar, id, profile);
 });
}
function formatSystemMessage(text) {
 const me = currentUser();
 return String(text || "").replace(/\b\d{8}\b/g, id => {
  if (id === me) return "You";
  const profile = displayNameCache[id];
  return profile ? profile.displayName : "A member";
 });
}
async function warmDisplayNameCache(ids, force) {
 const uniqueIds = [...new Set(ids)].filter(id => /^\d{8}$/.test(String(id)));
 await Promise.all(uniqueIds.map(id => {
  const cached = displayNameCache[id];
  if (!force && cached && Date.now() - cached.loadedAt < PROFILE_CACHE_MS) return Promise.resolve();
  if (profileRequests[id]) return profileRequests[id];
  profileRequests[id] = api("/auth/profile-public?studentId=" + encodeURIComponent(id)).then(p => {
   const data = p && typeof p === "object" ? p : {};
   const candidate = typeof data.avatarFile === "string" ? data.avatarFile : "";
   const avatarFile = new RegExp("^" + id + "\\.(jpg|png|webp|gif)$").test(candidate) ? candidate : "";
   displayNameCache[id] = {
    displayName: typeof data.displayName === "string" && data.displayName.trim() ? data.displayName.trim() : "UM student",
    avatarFile,
    loadedAt: Date.now()
   };
   renderChatProfile(id);
  }).catch(err => {
   console.error("Could not load a ride-chat participant profile.", err);
   displayNameCache[id] = { displayName: "UM student", avatarFile: "", loadedAt: Date.now() };
   renderChatProfile(id);
   if (chat && !chat.closed) say($("chat-status"), "Some participant names or photos couldn't load.", "info");
  }).finally(() => { delete profileRequests[id]; });
  return profileRequests[id];
 }));
}
document.addEventListener("fnf:profile-updated", e => {
 const id = e.detail && e.detail.studentId;
 if (!/^\d{8}$/.test(String(id || ""))) return;
 delete displayNameCache[id];
 warmDisplayNameCache([id], true);
});
