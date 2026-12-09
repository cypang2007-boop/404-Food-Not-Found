// social.js + saved.js combined (spec v4): Social circle and Saved list pages.
"use strict";

// ---------- SOCIAL ----------
let socialProfileTrigger = null;
let socialProfileLoad = 0;
let nearbySharingMode = null;
let nearbyWatchId = null;
let nearbyResultsRefresh = null;
let lastGpsSentAt = 0;
let nearbyPermissionDenied = false;
// "Hide me from Nearby": remembered on this device until the student turns it back on
const NEARBY_HIDDEN_KEY = "fnf.nearby.hidden";
let nearbyManuallyStopped = (() => { try { return localStorage.getItem(NEARBY_HIDDEN_KEY) === "1"; } catch { return false; } })();
// Nearby starts by itself when Social opens. The browser asks for location only if it hasn't been allowed yet;
// the server keeps a rough ~500 m area, and presence stops when Social is closed or the tab is hidden.
let nearbyLocationMessage = "";
let nearbyLocationReady = false;
let socialHighlightGroups = { friends: [], peers: [], suggestions: [], nearby: [] };

async function loadSocial() {
  const signedOut = $("social-signed-out"), content = $("social-content");
  if (!currentUser()) {
    signedOut.hidden = false;
    content.hidden = true;
    if (nearbySharingMode) stopNearbySharing(true);
    return;
  }
  signedOut.hidden = true;
  content.hidden = false;
  startNearbySharing();
  say($("social-status"), "Loading your circle…");
  try {
    const results = await Promise.all([api("/social"), api("/social/connections")]);
    const page = results[0] || {}, connections = results[1] || {};
    renderSocialCards($("social-friends"), connections.friends, "friend", "No friends yet. Add a ride connection below.");
    renderSocialCards($("social-incoming"), connections.incoming, "incoming", "No incoming requests.");
    renderSocialCards($("social-outgoing"), connections.outgoing, "outgoing", "No sent requests.");
    renderSocialCards($("social-suggestions"), connections.suggestions, "suggestion", "Join or start a ride to meet people here.");
    const friendCount = Array.isArray(connections.friends) ? connections.friends.length : 0;
    const requestCount = Array.isArray(connections.incoming) ? connections.incoming.length : 0;
    const peerCount = Array.isArray(page.peers) ? page.peers.length : 0;
    $("social-friends-count").textContent = String(friendCount);
    $("social-requests-count").textContent = String(requestCount);
    $("social-rides-count").textContent = String(peerCount);
    socialHighlightGroups = {
      friends: Array.isArray(connections.friends) ? connections.friends : [],
      peers: Array.isArray(page.peers) ? page.peers : [],
      suggestions: Array.isArray(connections.suggestions) ? connections.suggestions : [],
      nearby: []
    };
    renderSocialHighlights();
    renderHiddenPeople();
    say($("social-status"), "");
    updateSharingControls();
    if (nearbyManuallyStopped) {
      say($("social-location-status"), "");
      $("social-nearby").replaceChildren(el("p", "list-empty", "You're hidden from Nearby: no one sees you, and you don't see them. Tap \u201cShow me in Nearby\u201d to turn it back on."));
    } else if (!nearbySharingMode) {
      say($("social-location-status"), nearbyLocationMessage, nearbyLocationMessage ? "error" : "");
      $("social-nearby").replaceChildren(el("p", "list-empty", nearbyLocationMessage
        ? "No people nearby to show without your location."
        : "Looking for people near you…"));
    } else {
      refreshNearbyMatches();
    }
  } catch (err) { say($("social-status"), err.message, "error"); }
}

function renderSocialCards(box, items, kind, emptyText) {
  const list = Array.isArray(items) ? items : [];
  box.replaceChildren();
  if (!list.length) {
    box.append(el("p", "list-empty", emptyText));
    return;
  }
  list.forEach(profile => box.append(socialCard(profile, kind)));
}

function renderSocialHighlights() {
  const box = $("social-highlights");
  const people = new Map();
  [
    [socialHighlightGroups.friends, "Friend"],
    [socialHighlightGroups.peers, "Ride connection"],
    [socialHighlightGroups.suggestions, "Ride match"],
    [socialHighlightGroups.nearby, "Nearby"]
  ].forEach(([profiles, relationship]) => {
    profiles.forEach(profile => {
      const id = String(profile.studentId || "");
      if (!/^\d{8}$/.test(id) || people.has(id)) return;
      people.set(id, { profile, relationship });
    });
  });
  box.replaceChildren();
  if (!people.size) {
    box.append(el("p", "social-highlights-empty", "Your circle will grow as you share rides and connect with friends."));
    return;
  }
  people.forEach(({ profile, relationship }) => {
    const id = String(profile.studentId);
    const name = typeof profile.displayName === "string" && profile.displayName.trim()
      ? profile.displayName.trim() : "UM student";
    const person = el("div", "social-person");
    const avatar = profileAvatarButton(id, { displayName: name, buttonClass: "social-highlight-avatar" });
    paintSocialAvatar(avatar.querySelector(".avatar"), id, profile.avatarFile, name);
    person.append(avatar, el("span", "social-person-name", name), el("span", "social-person-kind", relationship));
    box.append(person);
  });
}

function socialCard(profile, kind) {
  const id = String(profile.studentId || "");
  const name = typeof profile.displayName === "string" && profile.displayName.trim() ? profile.displayName.trim() : "UM student";
  const meta = [profile.faculty, profile.residence].filter(Boolean).join(" · ") || "UM student";
  const initials = name.split(/\s+/).map(w => w[0]).slice(0, 2).join("").toUpperCase() || "UM";

  const card = el("article", "social-post peer-card");

  // --- header: avatar + username + more ---
  const header = el("div", "social-post-header");
  const avatarBtn = profileAvatarButton(id, { displayName: name, extraClass: "social-post-avatar" });
  paintSocialAvatar(avatarBtn.querySelector(".avatar"), id, profile.avatarFile, name);
  const usernameLink = el("a", "social-post-username", name);
  usernameLink.href = "#";
  usernameLink.addEventListener("click", (e) => { e.preventDefault(); openSocialProfile(id, usernameLink); });
  const moreBtn = el("button", "social-post-more", "⋮");
  moreBtn.type = "button";
  moreBtn.setAttribute("aria-label", "More options");
  header.append(avatarBtn, usernameLink, moreBtn);

  // --- media placeholder (square, like an Instagram post) ---
  const media = el("div", "social-post-media empty");
  const mediaAvatar = el("span", "avatar", initials);
  mediaAvatar.style.background = avatarColour(id);
  mediaAvatar.style.width = "100%";
  mediaAvatar.style.height = "100%";
  mediaAvatar.style.display = "inline-grid";
  mediaAvatar.style.placeItems = "center";
  mediaAvatar.style.fontFamily = "var(--font-board)";
  mediaAvatar.style.fontWeight = "700";
  mediaAvatar.style.fontSize = "2rem";
  mediaAvatar.style.color = "var(--ink-2)";
  media.append(mediaAvatar);

  // --- action buttons (like / comment / share) ---
  const actionButtons = el("div", "social-post-actions");
  ["❤", "💬", "↗"].forEach((emoji, idx) => {
    const b = el("button", "social-post-action", emoji);
    b.type = "button";
    b.setAttribute("aria-label", idx === 0 ? "Like" : idx === 1 ? "Comment" : "Share");
    b.addEventListener("click", () => { if (idx === 0) b.classList.toggle("liked"); });
    actionButtons.append(b);
  });

  // --- likes line ---
  const likes = el("div", "social-post-likes");
  likes.append(el("strong", null, "Liked by"), document.createTextNode(" "), el("span", null, "You"));

  // --- caption ---
  const caption = el("div", "social-post-caption");
  caption.append(el("strong", null, name), document.createTextNode(" · " + meta));

  // --- time / ride info ---
  const time = el("div", "social-post-time");
  if (profile.proximity) time.textContent = profile.proximity;
  else if (profile.sharedDestination) time.textContent = `Shared ride: ${profile.sharedDestination} · ${profile.sharedWhen || ""}`;

  card.append(header, media, actionButtons, likes, caption, time);

  // --- connection actions below the post ---
  const cardActions = el("div", "social-card-actions");
  cardActions.style.padding = "0 var(--s4) var(--s4)";
  cardActions.style.display = "flex";
  cardActions.style.gap = "var(--s2)";
  cardActions.style.flexWrap = "wrap";
  const view = el("button", "button small outline", "View profile");
  view.type = "button";
  view.addEventListener("click", () => openSocialProfile(id, view));
  cardActions.append(view);
  if (profile.activeGroupId) addOpenRideChatAction(cardActions, profile.activeGroupId, false);
  addConnectionActions(cardActions, profile, kind);
  card.append(cardActions);

  return card;
}

function paintSocialAvatar(avatar, id, avatarFile, name) {
  if (!avatar) return;
  const safeFile = isAvatarFileOf(id, avatarFile);
  const words = String(name || "").trim().split(/\s+/).filter(Boolean);
  const fallback = words.length > 1 ? (words[0][0] + words[1][0]).toUpperCase()
    : words[0] ? words[0].slice(0, 2).toUpperCase() : initialsFor(id);
  avatar.textContent = fallback;
  avatar.style.background = avatarColour(id);
  if (!safeFile) return;
  const img = el("img", "avatar-img");
  img.alt = "";
  img.src = API + "/avatars/" + encodeURIComponent(avatarFile) + "?v=" + Date.now();
  img.onerror = () => {
    if (!img.isConnected) return;
    avatar.textContent = fallback;
    avatar.style.background = avatarColour(id);
  };
  avatar.replaceChildren(img);
  avatar.style.background = "none";
}

function addConnectionActions(box, profile, kind) {
  const id = String(profile.studentId || "");
  const state = profile.connectionStatus || (kind === "friend" ? "FRIEND" : "NONE");
  if (kind === "incoming" || state === "INCOMING") {
    addSocialAction(box, "Accept", async () => api(`/social/friend-requests/${encodeURIComponent(id)}/accept`, { method: "POST", body: {} }));
    addSocialAction(box, "Decline", async () => api(`/social/friend-requests/${encodeURIComponent(id)}`, { method: "DELETE" }), "button small danger");
  } else if (kind === "outgoing" || state === "OUTGOING") {
    addSocialAction(box, "Cancel request", async () => api(`/social/friend-requests/${encodeURIComponent(id)}`, { method: "DELETE" }), "button small danger");
  } else if (kind === "friend" || state === "FRIEND") {
    addSocialAction(box, "Remove friend", async () => {
      if (!window.confirm(`Remove ${profile.displayName || "this person"} from your friends?`)) return false;
      return api(`/social/friends/${encodeURIComponent(id)}`, { method: "DELETE" });
    }, "button small danger");
  } else if (profile.canRequestFriend || kind === "suggestion" || kind === "nearby") {
    addSocialAction(box, "Add friend", async () => api("/social/friend-requests", {
      method: "POST", body: { studentId: id }
    }));
  }
}

function addSocialAction(box, label, action, className) {
  const button = el("button", className || "button small", label);
  button.type = "button";
  button.addEventListener("click", async () => {
    button.disabled = true;
    button.textContent = "Working…";
    try {
      const result = await action();
      if (result === false) { button.disabled = false; button.textContent = label; return; }
      await loadSocial();
    } catch (err) {
      button.disabled = false;
      button.textContent = label;
      say($("social-status"), err.message, "error");
    }
  });
  box.append(button);
}

function addOpenRideChatAction(box, groupId, closeProfile) {
  const button = el("button", "button small outline", "Open ride chat");
  button.type = "button";
  button.addEventListener("click", async () => {
    button.disabled = true;
    try {
      const group = await api(`/carpools/groups/${encodeURIComponent(groupId)}`);
      if (closeProfile) $("social-profile-dialog").close();
      showView("rides");
      openChat(group);
    } catch (err) {
      button.disabled = false;
      say(closeProfile ? $("social-profile-status") : $("social-status"), err.message, "error");
    }
  });
  box.append(button);
}

async function refreshNearbyMatches() {
  if (!currentUser() || !nearbySharingMode || !nearbyLocationReady || !viewIsVisible("social")) return;
  try {
    const people = await api("/social/nearby");
    renderSocialCards($("social-nearby"), people, "nearby", "No one nearby right now.");
    socialHighlightGroups.nearby = Array.isArray(people) ? people : [];
    renderSocialHighlights();
  } catch (err) {
    say($("social-location-status"), err.message, "error");
  }
}

function startNearbyRefresh() {
  clearInterval(nearbyResultsRefresh);
  nearbyResultsRefresh = setInterval(refreshNearbyMatches, 30000);
}

function stopGeolocation() {
  if (nearbyWatchId != null && navigator.geolocation) navigator.geolocation.clearWatch(nearbyWatchId);
  nearbyWatchId = null;
  clearInterval(nearbyResultsRefresh);
  nearbyResultsRefresh = null;
}

async function stopNearbySharing(silent) {
  const wasActive = nearbySharingMode !== null;
  stopGeolocation();
  nearbySharingMode = null;
  nearbyLocationReady = false;
  socialHighlightGroups.nearby = [];
  renderSocialHighlights();
  updateSharingControls();
  if (!wasActive || !currentUser()) return;
  try {
    await api("/social/location", { method: "DELETE" });
    if (!silent && viewIsVisible("social")) say($("social-location-status"), "Nearby sharing is off.", "ok");
  } catch (err) {
    console.error("Could not clear nearby presence; it will expire automatically.", err);
    if (!silent && viewIsVisible("social")) say($("social-location-status"), err.message, "error");
  }
}

/** The "Hide me from Nearby" / "Show me in Nearby" link follows the current state. */
function updateSharingControls() {
  const b = $("social-nearby-toggle");
  if (!b) return;
  b.textContent = nearbyManuallyStopped ? "Show me in Nearby" : "Hide me from Nearby";
  b.className = "button small social-nearby-toggle " + (nearbyManuallyStopped ? "outline" : "quiet"); // turning it back on is the action to see
  b.setAttribute("aria-pressed", String(nearbyManuallyStopped));
  b.hidden = nearbyPermissionDenied && !nearbyManuallyStopped; // location blocked: there is nothing to hide
}
async function toggleNearbyHidden() {
  nearbyManuallyStopped = !nearbyManuallyStopped;
  try { if (nearbyManuallyStopped) localStorage.setItem(NEARBY_HIDDEN_KEY, "1"); else localStorage.removeItem(NEARBY_HIDDEN_KEY); } catch { /* storage blocked */ }
  if (nearbyManuallyStopped) {
    await stopNearbySharing(true);
    $("social-nearby").replaceChildren(el("p", "list-empty", "You're hidden from Nearby: no one sees you, and you don't see them. Tap \u201cShow me in Nearby\u201d to turn it back on."));
    say($("social-location-status"), "");
  } else {
    say($("social-location-status"), "");
    startNearbySharing();
  }
  updateSharingControls();
}

function startNearbySharing() {
  if (!currentUser() || nearbySharingMode || nearbyPermissionDenied || nearbyManuallyStopped || !viewIsVisible("social")) return;
  if (!navigator.geolocation) {
    nearbyLocationMessage = "This browser doesn't support location sharing.";
    say($("social-location-status"), nearbyLocationMessage, "error");
    return;
  }
  nearbyLocationMessage = "";
  lastGpsSentAt = 0;
  nearbyLocationReady = false;
  nearbySharingMode = "gps";
  updateSharingControls();
  say($("social-location-status"), "");
  $("social-nearby").replaceChildren(el("p", "list-empty", "Looking for people near you…"));
  try {
    nearbyWatchId = navigator.geolocation.watchPosition(async position => {
      if (!viewIsVisible("social") || nearbySharingMode !== "gps") { stopNearbySharing(true); return; }
      if (Date.now() - lastGpsSentAt < 60000) return;
      lastGpsSentAt = Date.now();
      try {
        await api("/social/location/gps", {
          method: "PUT",
          body: { latitude: position.coords.latitude, longitude: position.coords.longitude }
        });
        if (nearbySharingMode !== "gps" || !viewIsVisible("social")) {
          try { await api("/social/location", { method: "DELETE" }); }
          catch (err) { console.error("Could not clear nearby presence; it will expire automatically.", err); }
          return;
        }
        nearbyLocationReady = true;
        nearbyLocationMessage = "";
        say($("social-location-status"), "");
        startNearbyRefresh();
        await refreshNearbyMatches();
      } catch (err) {
        nearbyLocationMessage = err.message;
        await stopNearbySharing(true);
        say($("social-location-status"), err.message, "error");
      }
    }, async error => {
      nearbyPermissionDenied = error.code === 1;
      nearbyLocationMessage = nearbyPermissionDenied
        ? "Location is blocked for this site, so people nearby can't be shown. Allow location in your browser settings, then refresh."
        : "Your location couldn't be read. Check your device and browser location settings, then reopen Social.";
      await stopNearbySharing(true);
      say($("social-location-status"), nearbyLocationMessage, "error");
      $("social-nearby").replaceChildren(el("p", "list-empty", "No people nearby to show without your location."));
    }, { enableHighAccuracy: false, maximumAge: 60000, timeout: 15000 });
  } catch (err) {
    nearbyLocationMessage = `Location access couldn't start: ${err.message}`;
    stopGeolocation();
    nearbySharingMode = null;
    updateSharingControls();
    say($("social-location-status"), nearbyLocationMessage, "error");
  }
}

function openSocialProfile(studentId, trigger) {
  if (!currentUser()) { openAuthPanel(); return; }
  socialProfileTrigger = trigger || document.activeElement;
  const dialog = $("social-profile-dialog");
  const requestId = ++socialProfileLoad;
  dialog.dataset.studentId = String(studentId);
  if (!dialog.open) dialog.showModal();
  $("social-profile-title").textContent = "Loading profile…";
  $("social-profile-subtitle").textContent = "Public profile";
  $("social-profile-avatar").textContent = "UM";
  $("social-profile-details").replaceChildren(profileDetail("Profile", "Loading public details…"));
  $("social-profile-actions").replaceChildren();
  say($("social-profile-status"), "");
  const query = new URLSearchParams({ studentId });
  api("/social/profile?" + query).then(profile => {
    if (requestId !== socialProfileLoad) return;
    const name = profile.displayName || "UM student";
    $("social-profile-title").textContent = name;
    $("social-profile-subtitle").textContent = [profile.faculty, profile.residence].filter(Boolean).join(" · ") || "Universiti Malaya student";
    paintSocialAvatar($("social-profile-avatar"), profile.studentId, profile.avatarFile, name);
    const details = [];
    [["Faculty", profile.faculty], ["Course", profile.course], ["Residence", profile.residence]].forEach(item => {
      if (!item[1]) return;
      details.push(profileDetail(item[0], item[1]));
    });
    $("social-profile-details").replaceChildren(...(details.length ? details : [profileDetail("Details", "No additional public details yet.")]));
    renderProfileActions(profile);
  }).catch(err => {
    if (requestId === socialProfileLoad) say($("social-profile-status"), err.message, "error");
  });
}

/** Social → Hidden & reported: kept on this device per student (see carpool.js hiddenMembers / reportedPeople). */
async function renderHiddenPeople() {
  const box = $("social-hidden");
  if (!box || !currentUser()) return;
  const hidden = hiddenMembers(), reported = reportedPeople();
  const ids = [...new Set(hidden.concat(reported.map(x => x.id)))];
  if (!ids.length) {
    box.replaceChildren(el("p", "list-empty", "Nobody here. In a ride, tap someone's photo or open Members on your trip to hide their messages or report them."));
    return;
  }
  if (typeof warmDisplayNameCache === "function") { try { await warmDisplayNameCache(ids); } catch (e) { /* fall back to "UM student" */ } }
  box.replaceChildren(...ids.map(id => {
    const row = el("div", "people-row");
    const name = personName(id) === "this student" ? "UM student" : personName(id);
    const info = el("div", "people-info");
    info.append(el("strong", null, name));
    const tags = el("div", "people-tags");
    if (hidden.includes(id)) tags.append(el("span", "member-tag", "Messages hidden"));
    const rep = reported.find(x => x.id === id);
    if (rep) tags.append(el("span", "member-tag member-tag-reported", "Reported" + (rep.at ? " · " + friendlyDateTime(rep.at) : "")));
    info.append(tags);
    row.append(profileAvatarButton(id, { displayName: name }), info);
    if (hidden.includes(id)) {
      const show = el("button", "button small outline", "Show messages again");
      show.type = "button";
      show.addEventListener("click", () => setHiddenMember(id, false));
      row.append(show);
    }
    return row;
  }));
}
document.addEventListener("fnf:people-changed", () => renderHiddenPeople());

function profileDetail(label, value) {
  const row = el("div", "social-profile-detail");
  row.append(el("dt", null, label), el("dd", null, value));
  return row;
}

function renderProfileActions(profile) {
  const box = $("social-profile-actions");
  box.replaceChildren();
  const id = profile.studentId;
  const state = profile.connectionStatus;
  if (profile.activeGroupId) addOpenRideChatAction(box, profile.activeGroupId, true);
  // someone on a ride with you: hide their messages or report them right from their profile
  if (profile.activeGroupId && id !== currentUser()) {
    const hide = el("button", "button outline hide-toggle", "");
    hide.type = "button";
    hide.dataset.member = id;
    setHideLabel(hide, isHiddenMember(id));
    hide.addEventListener("click", () => setHiddenMember(id, !isHiddenMember(id)));
    const report = el("button", "button outline danger", isReported(id) ? "Report again" : "Report");
    report.type = "button";
    report.addEventListener("click", () => {
      let spot = $("social-profile-report");
      if (!spot) { spot = el("div"); spot.id = "social-profile-report"; box.before(spot); }
      openReportForm(spot, profile.activeGroupId, id, null);
    });
    box.append(hide, report);
  }
  if (state === "INCOMING") {
    addProfileAction(box, "Accept friend request", () => api(`/social/friend-requests/${encodeURIComponent(id)}/accept`, { method: "POST", body: {} }), id);
    addProfileAction(box, "Decline", () => api(`/social/friend-requests/${encodeURIComponent(id)}`, { method: "DELETE" }), id, "danger");
  } else if (state === "OUTGOING") {
    addProfileAction(box, "Cancel request", () => api(`/social/friend-requests/${encodeURIComponent(id)}`, { method: "DELETE" }), id, "danger");
  } else if (state === "FRIEND") {
    addProfileAction(box, "Remove friend", () => {
      if (!window.confirm(`Remove ${profile.displayName || "this person"} from your friends?`)) return Promise.resolve(false);
      return api(`/social/friends/${encodeURIComponent(id)}`, { method: "DELETE" });
    }, id, "danger");
  } else if (profile.canRequestFriend) {
    addProfileAction(box, "Add friend", () => api("/social/friend-requests", { method: "POST", body: { studentId: id } }), id);
  }
  if (box.firstElementChild) box.firstElementChild.focus({ preventScroll: true });
}

function addProfileAction(box, label, action, id, style) {
  const button = el("button", style ? "button " + style : "button", label);
  button.type = "button";
  button.addEventListener("click", async () => {
    button.disabled = true;
    button.textContent = "Working…";
    try {
      const result = await action();
      if (result === false) { button.disabled = false; button.textContent = label; return; }
      say($("social-profile-status"), "Updated.", "ok");
      openSocialProfile(id, socialProfileTrigger);
      if (viewIsVisible("social")) loadSocial();
    } catch (err) {
      button.disabled = false;
      button.textContent = label;
      say($("social-profile-status"), err.message, "error");
    }
  });
  box.append(button);
}

document.addEventListener("fnf:profile-open", event => {
  const detail = event.detail || {};
  if (/^\d{8}$/.test(String(detail.studentId || ""))) openSocialProfile(String(detail.studentId), detail.trigger);
});
document.addEventListener("fnf:view", event => {
  if (event.detail.view === "social") {
    nearbyManuallyStopped = false;
    startNearbySharing();
    loadSocial();
  } else {
    nearbyManuallyStopped = false;
    if (nearbySharingMode) stopNearbySharing(true);
  }
});
document.addEventListener("visibilitychange", () => {
  if (document.hidden && nearbySharingMode) stopNearbySharing(true);
  else if (!document.hidden && viewIsVisible("social")) startNearbySharing();
});
document.addEventListener("fnf:auth", event => {
  const detail = event.detail || {};
  if (detail.studentId && viewIsVisible("social")) {
    startNearbySharing();
    loadSocial();
  } else if (!detail.studentId && nearbySharingMode) stopNearbySharing(true);
});
document.addEventListener("fnf:profile-updated", event => {
  if (viewIsVisible("social")) loadSocial();
  const detail = event.detail || {};
  if ($("social-profile-dialog").open && detail.studentId === $("social-profile-dialog").dataset.studentId)
    openSocialProfile(detail.studentId, socialProfileTrigger);
});
$("social-profile-close").addEventListener("click", () => $("social-profile-dialog").close());
$("social-profile-dialog").addEventListener("close", () => {
  const trigger = socialProfileTrigger;
  socialProfileTrigger = null;
  if (trigger && trigger.isConnected) trigger.focus({ preventScroll: true });
});
window.addEventListener("pagehide", () => {
  if (nearbySharingMode && currentUser()) {
    const auth = getAuth();
    if (auth) fetch(API + "/social/location", {
      method: "DELETE",
      headers: { "Authorization": "Bearer " + auth.token },
      keepalive: true
    }).catch(err => console.error("Nearby presence will expire automatically if page-exit cleanup fails.", err));
  }
  stopGeolocation();
  nearbySharingMode = null;
  nearbyLocationReady = false;
});
if (viewIsVisible("social")) loadSocial();

// ---------- SAVED ----------
async function loadSaved() {
  const status = $("saved-status");
  const signedOut = $("saved-signed-out");
  const savedContent = $("saved-content");
  if (!currentUser()) { signedOut.hidden = false; savedContent.hidden = true; return; }
  signedOut.hidden = true;
  savedContent.hidden = false;
  say(status, "Loading your saved items…");
  try {
    const page = await api("/saved", {}) || {};
    const rBox = $("saved-restaurants"); rBox.replaceChildren();
    const favs = Array.isArray(page.restaurants) ? page.restaurants : [];
    if (favs.length === 0) rBox.append(el("p", "", "No favourites yet. Save one from Food."));
    favs.forEach(f => {
      const card = el("article", "card saved-card");
      card.append(el("h3", null, f.name || f.restaurantId), el("p", null, [f.cuisine, f.address].filter(Boolean).join(" · ")));
      const go = el("button", "button", "Find it in Food"); go.type = "button";
      go.addEventListener("click", () => {
        showView("food");
        $("cuisine").value = f.cuisine || "";
        document.getElementById("search-form").requestSubmit();
      });
      const plan = el("button", "button outline", "Plan a visit"); plan.type = "button";
      plan.addEventListener("click", () => prefillPlanFromRestaurant({
        id: f.restaurantId, name: f.name || f.restaurantId, cuisine: f.cuisine, address: f.address
      }));
      const actions = el("div", "card-actions");
      actions.append(go, plan);
      card.append(actions);
      rBox.append(card);
    });
    const tBox = $("saved-trips"); tBox.replaceChildren();
    const trips = Array.isArray(page.trips) ? page.trips : [];
    const routes = Array.isArray(page.routes) ? page.routes : [];
    const going = typeof tripActive === "function" ? tripActive() : null;
    if (trips.length === 0 && routes.length === 0 && !going) tBox.append(el("p", "", "No trips yet. Join a ride in Rides, or save a bus or train route in Plan."));
    if (going) { // the live trip on this device comes first
      const card = el("article", "card saved-card saved-trip-now");
      card.append(el("span", "saved-kind is-now", "In progress"), el("h3", null, "To " + going.target.name),
        el("p", null, going.mini || going.option.legs.filter(l => l.mode !== "WALK").map(l => l.line).join(" › ")));
      const open = el("button", "button", "Resume"); open.type = "button";
      open.addEventListener("click", () => tripOpen());
      const actions = el("div", "card-actions");
      actions.append(open);
      card.append(actions);
      tBox.append(card);
    }
    trips.forEach(t => {
      const card = el("article", "card saved-card");
      card.append(el("span", "saved-kind", "Carpool"), el("h3", null, t.destinationArea),
        el("p", null, "Departs " + t.departureDateTime + " · " + t.memberCount + "/" + t.capacity + " members · " + t.status));
      const open = el("button", "button", "Open in Rides"); open.type = "button";
      open.addEventListener("click", () => showView("rides"));
      const actions = el("div", "card-actions");
      actions.append(open);
      card.append(actions);
      tBox.append(card);
    });
    routes.forEach(r => { // bus and train routes kept from Plan (saved_routes.txt)
      const card = el("article", "card saved-card");
      const facts = [r.lines.join(" › "), "~" + r.minutes + " min", r.fareSen >= 0 ? "RM " + (r.fareSen / 100).toFixed(2) : null, r.origin ? "from " + r.origin : null];
      card.append(el("span", "saved-kind is-transit", "Bus & train"), el("h3", null, r.placeName), el("p", null, facts.filter(Boolean).join(" · ")));
      const again = el("button", "button", "Plan again"); again.type = "button";
      again.addEventListener("click", () => {
        if (r.restaurantId && typeof prefillPlanFromRestaurant === "function") prefillPlanFromRestaurant({ id: r.restaurantId, name: r.placeName, destinationArea: r.destinationArea });
        else { $("plan-destination").value = r.destinationArea || r.placeName; showView("plan"); }
      });
      const remove = el("button", "button danger-outline", "Remove"); remove.type = "button";
      remove.addEventListener("click", async () => {
        remove.disabled = true;
        try { await api("/saved/routes/" + encodeURIComponent(r.id), { method: "DELETE" }); card.remove(); toast("Removed from your trips."); }
        catch (err) { remove.disabled = false; toast(err.message); }
      });
      const actions = el("div", "card-actions");
      actions.append(again, remove);
      card.append(actions);
      tBox.append(card);
    });
    // AI plan B: rides taken, kept after the ride itself is cleaned up; "Go again" plans the same trip
    const hBox = $("saved-history"); hBox.replaceChildren();
    const past = Array.isArray(page.history) ? page.history : [];
    if (past.length === 0) hBox.append(el("p", "", "No rides taken yet. Rides you go on appear here after they leave."));
    past.forEach(h => {
      const card = el("article", "card saved-card");
      const when = h.departureDateTime ? new Date(h.departureDateTime) : null;
      const whenText = when && !isNaN(when) ? when.toLocaleString("en-MY", { weekday: "short", day: "numeric", month: "short", hour: "numeric", minute: "2-digit" }) : "";
      card.append(el("h3", null, h.restaurantName || h.destinationArea),
        el("p", null, [h.restaurantName ? h.destinationArea : "", whenText,
          h.riders + (h.riders === 1 ? " rider" : " riders"), h.pickupPoint ? "from " + h.pickupPoint : ""].filter(Boolean).join(" · ")));
      const again = el("button", "button", "Go again"); again.type = "button";
      again.addEventListener("click", () => {
        if (h.restaurantId && typeof prefillPlanFromRestaurant === "function") {
          prefillPlanFromRestaurant({ id: h.restaurantId, name: h.restaurantName || h.destinationArea, destinationArea: h.destinationArea });
        } else { $("plan-destination").value = h.destinationArea || ""; showView("plan"); }
      });
      const actions = el("div", "card-actions");
      actions.append(again);
      card.append(actions);
      hBox.append(card);
    });
    say(status, favs.length + " favourite(s), " + (trips.length + routes.length) + " trip(s), " + past.length + " past ride(s)");
  } catch (err) { say(status, err.message, "error"); }
}

// load on view switch
document.addEventListener("fnf:view", e => {
  if (e.detail.view === "saved") loadSaved();
});
document.addEventListener("fnf:trip", () => { if (currentView === "saved") loadSaved(); }); // a trip ended
if (currentView === "saved") loadSaved();


// ---------- Social search (Instagram-style): find students by name or student ID ----------
// Only students who let others find them are listed (friends and ride mates are always found); each student
// chooses that in Settings ("Let other students find me"). Strangers see
// a name, photo, student ID and faculty only; the full profile opens for friends and people you rode with.
let socialSearchTimer = null, socialSearchSeq = 0;

function socialSearchRun() {
  const input = $("social-search-input"), q = input.value.trim();
  const panel = $("social-search-panel"), list = $("social-search-results"), status = $("social-search-status");
  $("social-search-clear").hidden = !input.value;
  clearTimeout(socialSearchTimer);
  socialSearchSeq++;
  if (!q) { panel.hidden = true; list.replaceChildren(); return; }
  panel.hidden = false;
  if (q.length < 2) { list.replaceChildren(); status.textContent = "Type at least 2 letters or digits."; return; }
  status.textContent = "Searching…";
  const seq = socialSearchSeq;
  socialSearchTimer = setTimeout(async () => {
    let page;
    try { page = await api(`/social/search?q=${encodeURIComponent(q)}`); }
    catch (err) { if (seq === socialSearchSeq) { status.textContent = err.message; list.replaceChildren(); } return; }
    if (seq !== socialSearchSeq) return; // a newer search is on its way
    const hits = page && Array.isArray(page.results) ? page.results : [];
    list.replaceChildren(...hits.map(socialSearchHit));
    status.textContent = hits.length ? "" : `No students match “${q}”.`;
  }, 250);
}

/** One row: photo, name, student ID · faculty, and one action (Add / Requested / Accept / Friends). */
function socialSearchHit(hit) {
  const id = String(hit.studentId || ""), name = String(hit.displayName || "").trim() || "UM student";
  const li = el("li", "social-hit");
  const avatar = el("span", "avatar social-hit-avatar");
  paintSocialAvatar(avatar, id, hit.avatarFile, name);
  const text = el("div", "social-hit-text");
  const canOpen = hit.connectionStatus === "FRIEND" || hit.sharedRide;
  if (canOpen) {
    const nameBtn = el("button", "social-hit-name", name); nameBtn.type = "button";
    nameBtn.addEventListener("click", () => openSocialProfile(id, nameBtn));
    text.append(nameBtn);
  } else text.append(el("span", "social-hit-name", name));
  text.append(el("span", "social-hit-meta", [id, hit.faculty].filter(Boolean).join(" · ")));
  if (hit.sharedRide) text.append(el("span", "social-hit-tag", "Rode with you"));
  li.append(avatar, text, socialHitAction(hit));
  return li;
}

function socialHitAction(hit) {
  const id = encodeURIComponent(String(hit.studentId || ""));
  const wrap = el("div", "social-hit-action");
  const draw = state => {
    wrap.replaceChildren();
    if (state === "FRIEND") { wrap.append(el("span", "social-hit-state", "Friends")); return; }
    const b = el("button", "button small", "Add"); b.type = "button";
    if (state === "OUTGOING") { b.textContent = "Requested"; b.className = "button small outline"; b.setAttribute("aria-label", "Requested: tap to cancel"); }
    else if (state === "INCOMING") b.textContent = "Accept";
    else if (state !== "NONE" || hit.canRequestFriend === false) { wrap.append(el("span", "social-hit-state", "Can't add")); return; }
    b.addEventListener("click", async () => {
      b.disabled = true;
      try {
        if (state === "OUTGOING") { await api(`/social/friend-requests/${id}`, { method: "DELETE" }); draw("NONE"); }
        else if (state === "INCOMING") { await api(`/social/friend-requests/${id}/accept`, { method: "POST" }); draw("FRIEND"); toast("You're friends now."); }
        else { await api("/social/friend-requests", { method: "POST", body: { studentId: String(hit.studentId) } }); draw("OUTGOING"); }
        loadSocial(); // counts and lists below follow
      } catch (err) { b.disabled = false; toast(err.message); }
    });
    wrap.append(b);
  };
  draw(hit.connectionStatus || "NONE");
  return wrap;
}

document.addEventListener("DOMContentLoaded", () => {
  const input = $("social-search-input");
  if (!input) return;
  input.addEventListener("input", socialSearchRun);
  input.addEventListener("keydown", e => { if (e.key === "Escape" && input.value) { e.stopPropagation(); input.value = ""; socialSearchRun(); } });
  $("social-search-clear").addEventListener("click", () => { input.value = ""; socialSearchRun(); input.focus(); });
  const t = $("social-nearby-toggle");
  if (t) { t.addEventListener("click", toggleNearbyHidden); updateSharingControls(); }
});
