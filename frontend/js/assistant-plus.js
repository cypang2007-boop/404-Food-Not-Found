// ---------- the assistant's "+" button: a photo, or what the question is about ----------
// Photo: shrunk to 1280 px and re-encoded as JPEG in the browser (this also drops the phone's location data), sent once
// with the next message, never stored. About: a restaurant, one of my rides, my plan or my tastes (smart.js keeps it).
const PHOTO_MAX_SIDE = 1280, PHOTO_THUMB_SIDE = 160;
let pendingPhoto = null; // { base64, thumb }

/** Used by sendToAssistant: the photo waiting to go with the next message (then it's cleared). */
function takePendingPhoto() {
 const p = pendingPhoto;
 pendingPhoto = null;
 renderPhotoPreview();
 return p;
}

/** Draws the image at most `side` px on its longer edge and returns a JPEG data URL. */
function shrinkToJpeg(img, side, quality) {
 const scale = Math.min(1, side / Math.max(img.naturalWidth, img.naturalHeight));
 const c = document.createElement("canvas");
 c.width = Math.max(1, Math.round(img.naturalWidth * scale));
 c.height = Math.max(1, Math.round(img.naturalHeight * scale));
 const g = c.getContext("2d");
 g.fillStyle = "#fff"; g.fillRect(0, 0, c.width, c.height); // transparent PNGs: white, not black
 g.drawImage(img, 0, 0, c.width, c.height);
 return c.toDataURL("image/jpeg", quality);
}

async function readPhoto(file) {
 if (!file || !/^image\//.test(file.type)) throw new Error("Please pick a photo (JPEG or PNG).");
 if (file.size > 15 * 1024 * 1024) throw new Error("That photo is over 15 MB. Try a smaller one.");
 const url = URL.createObjectURL(file);
 try {
  const img = await new Promise((resolve, reject) => {
   const i = new Image();
   i.onload = () => resolve(i);
   i.onerror = () => reject(new Error("This browser can't open that photo. Try a JPEG or PNG."));
   i.src = url;
  });
  const full = shrinkToJpeg(img, PHOTO_MAX_SIDE, 0.82);
  return { base64: full.slice(full.indexOf(",") + 1), thumb: shrinkToJpeg(img, PHOTO_THUMB_SIDE, 0.7) };
 } finally { URL.revokeObjectURL(url); }
}

function renderPhotoPreview() {
 const box = $("a-photo-preview");
 if (!box) return;
 box.replaceChildren();
 box.hidden = !pendingPhoto;
 if (!pendingPhoto) return;
 const img = el("img"); img.src = pendingPhoto.thumb; img.alt = "Photo to send";
 const x = el("button", "icon-btn a-photo-remove"); x.type = "button";
 x.setAttribute("aria-label", "Remove the photo"); x.innerHTML = CLOSE_ICON;
 x.addEventListener("click", () => { pendingPhoto = null; renderPhotoPreview(); $("assistant-input").focus(); });
 box.append(img, el("span", "fine", "Sent with your next message. Ask something like “what dish is this?”"), x);
}

// ---------- the menu ----------
function plusMenuOpen(open) {
 const menu = $("a-plus-menu"), btn = $("assistant-plus");
 if (!menu || !btn) return;
 menu.hidden = !open;
 btn.setAttribute("aria-expanded", String(open));
 if (open) { showPlusMain(); menu.querySelector("button")?.focus(); }
}
function plusItem(label, hint, onPick) {
 const b = el("button", "a-plus-item"); b.type = "button"; b.setAttribute("role", "menuitem");
 b.append(el("strong", null, label), el("span", null, hint));
 b.addEventListener("click", onPick);
 return b;
}
function showPlusMain() {
 const menu = $("a-plus-menu");
 menu.replaceChildren(
  plusItem("Photo", "Food, a drink or a menu: I'll tell you what's in it", () => { plusMenuOpen(false); $("assistant-photo").click(); }),
  plusItem("About a restaurant…", "Search any place", showRestaurantPicker),
  plusItem("About one of my rides…", "When, who, fare, where to meet", showRidePicker),
  plusItem("About my plan", "The trip you planned in Plan", pickPlan),
  plusItem("About my tastes", "What you like, and what to eat now", pickTastes));
}
function plusPanel(title) {
 const menu = $("a-plus-menu");
 const head = el("div", "a-plus-head");
 const back = el("button", "icon-btn"); back.type = "button"; back.setAttribute("aria-label", "Back");
 back.innerHTML = '<svg class="ico" aria-hidden="true"><use href="#i-back"/></svg>';
 back.addEventListener("click", () => { showPlusMain(); menu.querySelector("button")?.focus(); });
 head.append(back, el("strong", null, title));
 const body = el("div", "a-plus-body");
 menu.replaceChildren(head, body);
 return body;
}
function plusNote(body, text) { body.replaceChildren(el("p", "muted a-plus-note", text)); }
function chose(about, opener) {
 plusMenuOpen(false);
 setAssistantAbout(about);
 if (opener) addEntry({ role: "ai", text: opener, suggestions: contextStarters() || [] });
 $("assistant-input").focus();
}

function showRestaurantPicker() {
 const body = plusPanel("About a restaurant");
 const input = el("input", "a-plus-search"); input.type = "search"; input.placeholder = "Name, e.g. Tealive";
 input.setAttribute("aria-label", "Search restaurants");
 const list = el("div", "a-plus-list");
 body.append(input, list);
 let timer = null;
 input.addEventListener("input", () => {
  clearTimeout(timer);
  const q = input.value.trim();
  if (q.length < 2) { list.replaceChildren(); return; }
  timer = setTimeout(async () => {
   let rows = [];
   try { rows = await api("/restaurants?query=" + encodeURIComponent(q) + "&limit=6", { auth: false }); } catch { /* keep typing */ }
   rows = (Array.isArray(rows) ? rows : []).filter(r => r && r.id && r.name).slice(0, 6);
   list.replaceChildren(...(rows.length ? rows.map(r => plusItem(r.name, [r.cuisine, r.zoneName].filter(Boolean).join(" · ") || " ", () => {
    plusMenuOpen(false);
    askAboutRestaurant({ ...r, id: r.id });
   })) : [el("p", "muted a-plus-note", "No places by that name.")]));
  }, 250);
 });
 input.focus();
}

async function showRidePicker() {
 const body = plusPanel("About one of my rides");
 if (!currentUser()) { plusNote(body, "Sign in to see your rides."); return; }
 plusNote(body, "Loading your rides…");
 let groups = [];
 try { groups = await api("/carpools/groups"); } catch (err) { plusNote(body, err.message); return; }
 const mine = (Array.isArray(groups) ? groups : []).filter(g => g && ["OPEN", "FULL", "DEPARTED"].includes(g.status));
 if (!mine.length) { plusNote(body, "You're not in any ride right now. Start or join one in Rides."); return; }
 body.replaceChildren(...mine.map(g => {
  const label = `Ride to ${g.destinationArea}`;
  return plusItem(label, [g.departureLabel, `${g.memberCount}/${g.capacity} going`].filter(Boolean).join(" · "),
   () => chose({ kind: "ride", id: g.groupId, label: `${label}${g.departureLabel ? `, ${g.departureLabel}` : ""}` },
    `Ask me about your **${label}**: when it leaves, who's going, the fare, or where to meet.`));
 }));
}

function pickPlan() {
 const s = typeof resumeGet === "function" ? resumeGet(RESUME_KEYS.plan) : null;
 const b = s && s.body;
 if (!b || !b.destinationArea) {
  const body = plusPanel("About my plan");
  plusNote(body, "You haven't planned a trip yet. Plan one in Plan, then ask me about it here.");
  return;
 }
 const when = b.departureDateTime ? friendlyDateTime(String(b.departureDateTime).slice(0, 16)) : "";
 chose({ kind: "plan", from: b.origin || null, to: b.destinationArea, when: b.departureDateTime || null,
  label: `Plan to ${b.destinationArea}${when ? `, ${when}` : ""}` },
  `Ask me about your plan to **${b.destinationArea}**${when ? ` (${when})` : ""}: later buses, how long it takes, or getting back.`);
}

function pickTastes() {
 if (!currentUser()) { const body = plusPanel("About my tastes"); plusNote(body, "Sign in first: your tastes are saved to your account."); return; }
 chose({ kind: "tastes", label: "My tastes" }, "Ask me about **your tastes**: what you like, or what to eat now.");
}

// ---------- wiring ----------
$("assistant-plus")?.addEventListener("click", e => { e.stopPropagation(); plusMenuOpen($("a-plus-menu").hidden); });
$("a-plus-menu")?.addEventListener("click", e => e.stopPropagation());
document.addEventListener("click", () => { if ($("a-plus-menu") && !$("a-plus-menu").hidden) plusMenuOpen(false); });
document.addEventListener("keydown", e => {
 if (e.key === "Escape" && $("a-plus-menu") && !$("a-plus-menu").hidden) { plusMenuOpen(false); $("assistant-plus").focus(); }
});
$("assistant-photo")?.addEventListener("change", async e => {
 const file = e.target.files && e.target.files[0];
 e.target.value = ""; // the same photo can be picked again
 if (!file) return;
 try { pendingPhoto = await readPhoto(file); renderPhotoPreview(); $("assistant-input").focus(); }
 catch (err) { toast(err.message); }
});
