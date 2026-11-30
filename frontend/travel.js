import { mapsLink } from "./api.js";
import { mountTransitMap } from "./transit-map.js?v=transit-map-2";
import { malaysiaInput } from "./mock-api.js";
import { esc,icon,href,link,array,pick,empty,loading,errorMarkup,dateLabel,title,groupId } from "./ui.js";

const closed = g => ["closed","expired"].includes(String(g.status).toLowerCase());
const numbers = g => {
  const count = g.currentMemberCount ?? g.memberCount ?? g.members?.length;
  const size = g.preferredGroupSize ?? g.capacity;
  return {count,size,remaining:count == null || size == null ? null : Math.max(0,size-count)};
};
const member = (g,user) => (g.members || g.memberUserIds)?.some(m => (m.userId || m) === user) || g.isMember === true;
const matches = (destinationArea,departureDateTime,userId) => ({destinationArea,departureDateTime,userId});
function groupCard(g, c) {
  const {count,size,remaining} = numbers(g);
  const id = groupId(g);
  const joined = member(g,c.user) || (Boolean(c.user) && (g.userId || g.creatorId) === c.user);
  const unavailable = closed(g) || String(g.status).toLowerCase() === "full" || remaining === 0;
  return '<article class="panel"><div class="section-head"><h3>' + icon("ride") + ' ' + esc(g.origin || "University of Malaya") + ' → ' + esc(g.destinationArea || "Destination unavailable") + '</h3><span class="badge">' + esc(g.status || "Status unavailable") + '</span></div><p>' + esc(dateLabel(g.departureDateTime)) + ' · Malaysia time</p><p class="meta">' + (count == null || size == null ? "Capacity unavailable" : esc(count + " / " + size + " members · " + remaining + " places left")) + '</p>' + ((g.compatibilityExplanation || g.whyMatched) ? '<p class="meta">' + esc(g.compatibilityExplanation || g.whyMatched) + '</p>' : '') + (id ? joined ? '<a class="button" href="' + href("group",id) + '">Open group</a>' : '<button type="button" class="primary" data-join="' + esc(id) + '"' + (unavailable ? ' disabled' : '') + '>' + (unavailable ? "Unavailable" : "Join group") + '</button>' : '') + '</article>';
}
async function rides(c) {
  const area = c.params.get("area") || "";
  c.markup(title("Find your ride.","Same destination. Similar time. Shared journey.") + '<p class="muted">Students coordinate here and arrange their own transportation.</p>' + (!c.demoMode ? '<p><a class="button" href="#ride-tools">Open Ride Board</a></p>' : '') + '<div class="two"><form id="ai" class="panel stack"><h2>' + icon("sparkle") + ' AI ride assistant</h2><label>Describe your trip<textarea name="request" rows="3" required maxlength="1000" placeholder="Find a group going to SS2 tomorrow around 7 PM with three other students."></textarea></label><div><button>Interpret request</button></div><div class="status" aria-live="polite"></div></form><form id="create" class="panel stack"><h2>Create a request</h2><label>Destination area<input required name="area" maxlength="120" value="' + esc(area) + '" placeholder="e.g. SS2"></label><div class="fields"><label>Departure date<input type="date" name="date" min="' + malaysiaInput().slice(0,10) + '" required></label><label>Departure time (Malaysia)<input type="time" name="time" required></label></div><label>Total group size, including you<input type="number" name="size" min="2" value="4" required></label><div><button class="primary">Create request</button></div><div class="status" aria-live="polite"></div></form></div><section class="stack"><h2>Find compatible groups</h2><form id="match" class="fields panel"><label>Destination area<input name="area" maxlength="120" value="' + esc(area) + '" placeholder="Any area"></label><label>Departure (Malaysia time)<input type="datetime-local" name="departure"></label><div class="actions"><button class="primary">Find groups</button><button type="reset">Show all</button></div></form><div id="groups" class="stack" aria-live="polite"></div></section>');
  const root = c.root();
  if (!c.demoMode && !c.user) {
    root.insertAdjacentHTML("afterbegin", '<form id="ride-signin" class="panel fields"><label>Student ID<input name="studentId" autocomplete="username" required></label><label>Six-digit PIN<input name="pin" type="password" inputmode="numeric" autocomplete="current-password" pattern="[0-9]{6}" required></label><div><button class="primary">Sign in</button></div><p class="meta"><a href="#account">Register or reset your PIN</a></p><div class="status" aria-live="polite"></div></form>');
    const signin = root.querySelector("#ride-signin");
    signin.onsubmit = async event => {
      event.preventDefault();
      const button = signin.querySelector("button");
      if (button.disabled) return;
      button.disabled = true;
      try {
        await c.api.login({studentId:pick(signin,"studentId"),pin:pick(signin,"pin")});
        if (c.active()) location.reload();
      } catch (error) { signin.querySelector(".status").innerHTML = errorMarkup(error); }
      finally { button.disabled = false; }
    };
  }
  const create = root.querySelector("#create");
  const listing = root.querySelector("#groups");
  const filter = root.querySelector("#match");
  let sequence = 0;
  async function refresh(criteria) {
    const version = ++sequence;
    listing.innerHTML = loading;
    try {
      const items = array(await c.api.groups(criteria),"groups");
      if (!c.active() || version !== sequence) return;
      listing.innerHTML = items.length ? items.map(group => groupCard(group,c)).join("") : empty("No groups found. Try a different time or create a request.");
      for (const button of listing.querySelectorAll("[data-join]")) button.onclick = async () => {
        if (!c.user) { c.toast("Sign in to join a ride."); return; }
        button.disabled = true;
        try {
          if (!(await c.confirmation()) || !c.active()) return;
          const joined = await c.api.join(button.dataset.join,c.user);
          if (!c.active()) return;
          c.toast("You joined the group.");
          location.hash = href("group",groupId(joined || {}) || button.dataset.join);
        } catch (error) { if (c.active()) { c.toast(error.message); void refresh(criteria); } }
        finally { button.disabled = false; }
      };
    } catch (error) {
      if (c.active() && version === sequence) { listing.innerHTML = errorMarkup(error,true); listing.querySelector("button").onclick = () => refresh(criteria); }
    }
  }
  filter.onsubmit = event => { event.preventDefault(); void refresh(matches(pick(filter,"area"),pick(filter,"departure"),c.user)); };
  filter.onreset = event => { event.preventDefault(); filter.elements.area.value = ""; filter.elements.departure.value = ""; void refresh({}); };
  void refresh(area ? matches(area,"",c.user) : {});
  const ai = root.querySelector("#ai");
  ai.onsubmit = async event => {
    event.preventDefault();
    const button = ai.querySelector("button");
    const status = ai.querySelector(".status");
    if (button.disabled) return;
    button.disabled = true; status.textContent = "Interpreting…";
    try {
      const data = await c.api.interpret(pick(ai,"request"));
      if (!c.active()) return;
      if (data?.manualFallback && !data.destinationArea && !data.departureDateTime) throw new Error(data.message || "Enter your trip manually.");
      if (data?.destinationArea) create.elements.area.value = data.destinationArea;
      if (/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}/.test(data?.departureDateTime || "")) {
        create.elements.date.value = data.departureDateTime.slice(0,10);
        create.elements.time.value = data.departureDateTime.slice(11,16);
      }
      if (Number.isInteger(data?.preferredGroupSize) && data.preferredGroupSize >= 2) create.elements.size.value = data.preferredGroupSize;
      status.textContent = "Review and complete the editable request before creating it.";
      create.elements.area.focus();
    } catch (error) { if (c.active()) status.innerHTML = errorMarkup(new Error(error.message + " You can still enter the request manually.")); }
    finally { button.disabled = false; }
  };
  create.onsubmit = async event => {
    event.preventDefault();
    const button = create.querySelector("button");
    const status = create.querySelector(".status");
    const destinationArea = pick(create,"area");
    const departureDateTime = pick(create,"date") + "T" + pick(create,"time");
    const preferredGroupSize = Number(pick(create,"size"));
    if (!c.user) { status.textContent = "Sign in to create a request."; return; }
    if (!destinationArea || departureDateTime <= malaysiaInput() || !Number.isInteger(preferredGroupSize) || preferredGroupSize < 2) {
      status.innerHTML = errorMarkup(new Error("Enter an area, future Malaysia departure date and time, and a group size of at least two.")); return;
    }
    if (button.disabled) return;
    button.disabled = true; status.textContent = "Creating request…";
    try {
      const data = await c.api.create({userId:c.user,destinationArea,departureDateTime,preferredGroupSize});
      if (!c.active()) return;
      if (groupId(data || {})) location.hash = href("group",groupId(data));
      else { status.textContent = "Request created."; void refresh(matches(destinationArea,departureDateTime,c.user)); }
      c.toast("Ride request created.");
    } catch (error) { if (c.active()) status.innerHTML = errorMarkup(error); }
    finally { button.disabled = false; }
  };
}
const messageKey = row => row.messageId || row.id || JSON.stringify([row.userId,row.createdAt || row.timestamp,row.message || row.text]);
async function group(c) {
  c.markup(loading);
  const initial = await c.api.group(c.id);
  if (!c.active()) return;
  if (!initial) throw new Error("Group information is unavailable.");
  c.markup('<p class="breadcrumbs"><a href="#rides">Ride Buddies</a> / Group</p>' + title(initial.destinationArea ? "Ride to " + initial.destinationArea : "Ride group","Coordinate your trip with the other students in this group.") + '<div class="detail"><div class="panel stack"><h2>Group chat</h2><div id="thread" class="thread" role="log" aria-label="Group messages" tabindex="0"></div><form id="composer" class="fields"><label>Message<input name="message" required maxlength="1000"></label><button class="primary">Send</button></form><div id="chat-status" aria-live="polite"></div></div><aside class="panel"><div id="membership"></div><button id="leave" type="button">Leave group</button></aside></div>');
  const root = c.root();
  const thread = root.querySelector("#thread");
  const form = root.querySelector("#composer");
  const status = root.querySelector("#chat-status");
  const roster = root.querySelector("#membership");
  const leave = root.querySelector("#leave");
  let busy = false, stopped = false, timer, lastMessages, lastGroup;
  c.cleanup(() => { stopped = true; clearTimeout(timer); });
  function membership(g) {
    const next = JSON.stringify(g);
    if (next !== lastGroup) {
      lastGroup = next;
      const {count,size} = numbers(g);
      roster.innerHTML = '<details open><summary><strong>Group information</strong></summary><p>' + esc(dateLabel(g.departureDateTime)) + ' · Malaysia time</p><p>' + esc(g.status || "Status unavailable") + (count != null ? " · " + esc(count) + (size != null ? "/" + esc(size) : "") + " members" : "") + '</p><ul>' + array(g.members || g.memberUserIds).map(m => '<li>' + esc(m.displayName || m.userId || m) + '</li>').join("") + '</ul></details>';
    }
    const allowed = !closed(g) && (member(g,c.user) || (Boolean(c.user) && (g.userId || g.creatorId) === c.user));
    form.hidden = leave.hidden = !allowed;
    if (!allowed) { thread.replaceChildren(); status.textContent = closed(g) ? "This group is closed." : "Join from Ride Buddies to access this chat."; }
    return allowed;
  }
  async function update(useInitial) {
    if (busy || stopped || !c.active()) return;
    busy = true;
    clearTimeout(timer);
    let poll = true;
    try {
      const data = useInitial ? initial : await c.api.group(c.id);
      if (stopped || !c.active()) return;
      poll = membership(data);
      if (!poll) return;
      const items = [...new Map(array(await c.api.messages(c.id,c.user),"messages").map(m => ({...m,userId:m.userId || m.senderId,createdAt:m.createdAt || m.sentAt})).map(m => [messageKey(m),m])).values()]
        .sort((a,b) => Date.parse(a.createdAt || a.timestamp) - Date.parse(b.createdAt || b.timestamp));
      if (stopped || !c.active()) return;
      const signature = JSON.stringify(items);
      if (signature !== lastMessages) {
        const scroll = lastMessages === undefined || thread.scrollHeight - thread.scrollTop <= thread.clientHeight + 32;
        lastMessages = signature;
        thread.innerHTML = items.length ? items.map(m => '<div class="message' + (m.userId === c.user ? ' mine' : '') + '"><div class="meta">' + esc(m.displayName || m.userId || "Student") + ' · ' + esc(dateLabel(m.createdAt || m.timestamp)) + '</div><div>' + esc(m.message || m.text) + '</div></div>').join("") : empty("No messages yet.");
        if (scroll) thread.scrollTop = thread.scrollHeight;
      }
      if (status.dataset.pollError) { delete status.dataset.pollError; status.replaceChildren(); }
    } catch (error) {
      if (!stopped && c.active()) { status.dataset.pollError = "true"; status.innerHTML = errorMarkup(error); }
    } finally {
      busy = false;
      if (poll && !stopped && c.active()) timer = setTimeout(() => update(false),3500);
    }
  }
  await update(true);
  form.onsubmit = async event => {
    event.preventDefault();
    const button = form.querySelector("button");
    const message = pick(form,"message");
    if (!message || button.disabled) return;
    button.disabled = true;
    try {
      await c.api.message(c.id,c.user,message);
      if (!c.active()) return;
      form.reset(); status.textContent = ""; void update(false);
    } catch (error) { if (c.active()) status.innerHTML = errorMarkup(error); }
    finally { button.disabled = false; }
  };
  leave.onclick = async () => {
    leave.disabled = true;
    try {
      const result = await c.api.leave(c.id,c.user);
      if (!c.active()) return;
      stopped = true; clearTimeout(timer);
      c.toast(closed(result || {}) ? "You left and the group closed." : "You left the group.");
      location.hash = "#rides";
    } catch (error) { if (c.active()) status.innerHTML = errorMarkup(error); }
    finally { leave.disabled = false; }
  };
}
function transitSteps(steps) {
  return array(steps).flatMap(step => {
    if (typeof step === "string") return step.trim() ? [{instruction:step}] : [];
    return step && typeof step === "object" ? [step] : [];
  });
}

function transitStep(step) {
  const mode = typeof step.mode === "string" ? step.mode : "";
  const labels = [
    ["Board at",step.boardingPoint],
    ["Alight at",step.alightingPoint],
    ["Transfer at",step.transferPoint],
  ];
  const locations = labels.filter(([,value]) => typeof value === "string" && value.trim())
    .map(([label,value]) => '<div>' + label + ': ' + esc(value) + '</div>').join("");
  const duration = Number.isFinite(step.durationMinutes) && step.durationMinutes >= 0
    ? '<div>Estimated duration: ' + esc(step.durationMinutes) + ' minutes</div>' : "";
  return '<li>' + icon(/^walk(?:ing)?$/i.test(mode) ? "walk" : "transit")
    + '<strong>' + esc([mode,step.serviceNumber ?? step.routeNumber].filter(Boolean).join(" · ") || "Journey step") + '</strong>'
    + (step.instruction ? '<p>' + esc(step.instruction) + '</p>' : '') + locations + duration + '</li>';
}

async function transit(c) {
  c.markup(title("Plan public transport.","Check available transit guidance from your starting point to your destination.") + '<form id="route" class="fields panel"><label>Origin<input required name="origin" maxlength="200" value="University of Malaya"></label><label>Destination<input required name="destination" maxlength="250" value="' + esc(c.params.get("destination")) + '" placeholder="Restaurant or area"></label><div><button class="primary">Find route</button></div></form><section id="journey" aria-live="polite"></section>');
  const root = c.root();
  const form = root.querySelector("#route");
  const result = root.querySelector("#journey");
  form.onsubmit = async event => {
    event.preventDefault();
    const origin = pick(form,"origin"), destination = pick(form,"destination");
    const button = form.querySelector("button");
    if (!origin || !destination || button.disabled) return;
    const fallback = link(mapsLink(origin,destination),"Open Google Maps directions");
    result.innerHTML = '<div class="panel"><h2>Journey summary</h2><div class="transit-map" hidden></div><div id="journey-instructions">' + loading + fallback + '</div></div>';
    mountTransitMap(result.querySelector(".transit-map"),origin,destination);
    const instructions = result.querySelector("#journey-instructions");
    button.disabled = true;
    try {
      const data = await c.api.transit({origin,destination});
      if (!c.active()) return;
      const steps = transitSteps(data?.steps);
      const duration = data?.estimatedDurationMinutes ?? data?.durationMinutes;
      instructions.innerHTML = '<p>' + esc(data?.summary || (steps.length ? "Available transit steps are shown below." : "Detailed transit guidance is unavailable.")) + '</p>'
        + (Number.isFinite(duration) && duration >= 0 ? '<p>Estimated duration: ' + esc(duration) + ' minutes</p>' : '')
        + (steps.length ? '<ol class="timeline">' + steps.map(transitStep).join("") + '</ol>' : '')
        + (link(data?.directionsUrl,"Open Google Maps directions") || fallback);
    } catch (error) {
      if (c.active()) {
        instructions.innerHTML = errorMarkup(error,true) + fallback;
        instructions.querySelector("[data-retry]").onclick = () => form.requestSubmit();
      }
    } finally { button.disabled = false; }
  };
}
export const travelPages = { rides,group,transit };
