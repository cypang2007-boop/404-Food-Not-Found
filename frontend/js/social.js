// social.js + saved.js combined (spec v4): Social circle and Saved list pages.
"use strict";

// ---------- SOCIAL ----------
async function loadSocial() {
  const status = $("social-status"), box = $("social-peers");
  const signedOut = $("social-signed-out");
  if (!currentUser()) { signedOut.hidden = false; box.replaceChildren(); return; }
  signedOut.hidden = true;
  say(status, "Loading your circle…");
  try {
    const page = await api("/social", {}) || {};
    const peers = Array.isArray(page.peers) ? page.peers : [];
    box.replaceChildren();
    if (peers.length === 0) {
      box.append(el("p", "", "No one yet — join or start a ride, and the people you share it with appear here."));
    }
    peers.forEach(p => {
      const card = el("article", "card");
      const avatar = el("span", "avatar", p.displayName ? p.displayName.trim().slice(0, 2).toUpperCase() : p.studentId.slice(-2));
      if (p.avatarFile) {
        const img = el("img", "avatar-img"); img.src = API + "/avatars/" + p.avatarFile; img.alt = "";
        avatar.replaceChildren(img); avatar.style.background = "none";
      } else { avatar.style.background = "#e8e4d4"; }
      const h = el("h3", null, p.displayName || p.studentId);
      const meta = el("p", null, [p.faculty, p.residence].filter(Boolean).join(" · ") || "UM student");
      const ride = el("p", "muted", "Shared ride: " + (p.sharedDestination || "?") + " · " + (p.sharedWhen || "") + " (" + (p.groupStatus || "").toLowerCase() + ")");
      card.append(avatar, h, meta, ride);
      box.append(card);
    });
    say(status, peers.length ? peers.length + " in your circle · " + (page.groupsCount || 0) + " groups, " + (page.ridesCount || 0) + " open" : "");
  } catch (err) { say(status, err.message, "error"); }
}

// ---------- SAVED ----------
async function loadSaved() {
  const status = $("saved-status");
  const signedOut = $("saved-signed-out");
  if (!currentUser()) { signedOut.hidden = false; return; }
  signedOut.hidden = true;
  say(status, "Loading your saved items…");
  try {
    const page = await api("/saved", {}) || {};
    const rBox = $("saved-restaurants"); rBox.replaceChildren();
    const favs = Array.isArray(page.restaurants) ? page.restaurants : [];
    if (favs.length === 0) rBox.append(el("p", "", "No favourites yet — tap ★ Save as favourite on a restaurant in Food."));
    favs.forEach(f => {
      const card = el("article", "card");
      card.append(el("h3", null, f.name || f.restaurantId), el("p", null, [f.cuisine, f.address].filter(Boolean).join(" · ")));
      const go = el("button", "button", "Find it in Food"); go.type = "button";
      go.addEventListener("click", () => {
        showView("food");
        $("cuisine").value = f.cuisine || "";
        document.getElementById("search-form").requestSubmit();
      });
      card.append(go);
      rBox.append(card);
    });
    const tBox = $("saved-trips"); tBox.replaceChildren();
    const trips = Array.isArray(page.trips) ? page.trips : [];
    if (trips.length === 0) tBox.append(el("p", "", "No trips yet — join or start one in Rides."));
    trips.forEach(t => {
      const card = el("article", "card");
      card.append(el("h3", null, t.destinationArea),
        el("p", null, "Departs " + t.departureDateTime + " · " + t.memberCount + "/" + t.capacity + " members · " + t.status));
      const open = el("button", "button", "Open in Rides"); open.type = "button";
      open.addEventListener("click", () => showView("rides"));
      card.append(open);
      tBox.append(card);
    });
    say(status, favs.length + " favourite(s), " + trips.length + " trip(s)");
  } catch (err) { say(status, err.message, "error"); }
}

// load on view switch
document.addEventListener("fnf:view", e => {
  if (e.detail.view === "social") loadSocial();
  if (e.detail.view === "saved") loadSaved();
});
