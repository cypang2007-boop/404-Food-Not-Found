// ---------- Admin (team admins only): people reports from ride chats, place reports, mutes, hidden places, log ----------
// The server decides who is an admin (GET /api/admin/me) and checks it again on every call.
// Destructive actions (mute, suspend, hide) are red and ask once before they happen.
const adminState = { isAdmin: false, tab: "people", summary: null };

function adminWhen(iso) { return iso ? friendlyDateTime(String(iso).slice(0, 16)) : ""; }
function adminPerson(p) {
 if (!p) return "No one named";
 return p.name && p.name !== p.studentId ? `${p.name} (${p.studentId})` : String(p.studentId || "");
}
/** Small facts about a person the admin should know before acting. */
function adminFlags(p) {
 const box = el("span", "admin-flags");
 if (!p) return box;
 if (p.admin) box.append(el("span", "admin-flag", "Admin"));
 if (p.suspendedUntil) box.append(el("span", "admin-flag is-bad", `Suspended until ${adminWhen(p.suspendedUntil)}`));
 else if (p.mutedUntil) box.append(el("span", "admin-flag is-bad", `Muted until ${adminWhen(p.mutedUntil)}`));
 if (p.pastSanctions) box.append(el("span", "admin-flag", `Muted or suspended before: ${p.pastSanctions}×`));
 return box;
}
function adminButton(label, cls, onClick) {
 const b = el("button", "button small " + cls, label);
 b.type = "button";
 b.addEventListener("click", onClick);
 return b;
}
/**
 * One confirm step for a destructive action: "Mute Aina in ride chats for [7 days]?" [Mute] [Cancel].
 * days = null for actions without a length (hide a place).
 */
function adminConfirm(actions, question, goLabel, days, onGo) {
 const row = el("div", "admin-confirm");
 const q = el("p", null, question);
 let pick = null;
 if (days) {
  pick = el("select", "admin-days");
  pick.setAttribute("aria-label", "How long");
  [1, 3, 7, 14, 30].forEach(d => { const o = el("option", null, d === 1 ? "1 day" : `${d} days`); o.value = String(d); if (d === days) o.selected = true; pick.append(o); });
  q.append(" ", pick);
 }
 const go = adminButton(goLabel, "danger", () => withBusy(go, "…", () => onGo(pick ? Number(pick.value) : null)));
 const cancel = adminButton("Cancel", "quiet", () => { row.remove(); actions.hidden = false; });
 const btns = el("div", "admin-actions");
 btns.append(go, cancel);
 row.append(q, btns);
 actions.hidden = true;
 actions.after(row);
 go.focus();
}

async function adminAct(fn, done) {
 try { await fn(); say($("admin-status"), done, "ok"); }
 catch (err) { say($("admin-status"), err.message, "error"); }
 await Promise.all([adminRefreshSummary(), adminRender()]);
}

// ---------- people reports ----------
function peopleCard(r) {
 const li = el("li", "admin-card" + (r.decision ? " is-done" : ""));
 const head = el("div", "admin-card-head");
 head.append(el("strong", null, adminPerson(r.reported)), adminFlags(r.reported));
 li.append(head);
 li.append(el("p", "admin-meta", `${r.reportId} · ${adminWhen(r.at)} · ${r.ride}`));
 li.append(el("p", "admin-reason", `“${r.reason}”`));
 li.append(el("p", "admin-meta", `Reported by ${adminPerson(r.reporter)}. Only admins see this.`));
 if (r.context && r.context.length) {
  const ol = el("ol", "admin-excerpt");
  ol.setAttribute("aria-label", "The reported message and the messages around it");
  r.context.forEach(c => {
   const line = el("li", c.reported ? "is-reported" : null);
   line.append(el("span", "admin-who", c.name), el("span", null, c.text));
   ol.append(line);
  });
  li.append(ol);
 } else if (r.message) {
  li.append(el("blockquote", "admin-excerpt-one", r.message));
 } else {
  li.append(el("p", "admin-meta", "No message was picked; the report is about the person."));
 }
 if (r.decision) {
  const verb = { dismiss: "Dismissed", warn: "Warned", mute: "Muted", suspend: "Suspended" }[r.decision] || r.decision;
  li.append(el("p", "admin-done", `${verb} by ${r.decidedBy} · ${adminWhen(r.decidedAt)}`));
  return li;
 }
 const actions = el("div", "admin-actions");
 const who = r.reported ? (r.reported.name || r.reported.studentId) : "";
 const send = (action, days) => adminAct(() => api(`/admin/people-reports/${encodeURIComponent(r.reportId)}`, { method: "POST", body: { action, days } }),
  { dismiss: "Dismissed.", warn: `${who} got a warning in their Inbox.`, mute: `${who} is muted in ride chats.`, suspend: `${who} is suspended.` }[action]);
 actions.append(adminButton("Dismiss", "quiet", () => send("dismiss")));
 if (r.reported) {
  actions.append(adminButton("Warn", "outline", () => send("warn")));
  if (!r.reported.admin) {
   actions.append(adminButton("Mute in chats…", "danger", () => adminConfirm(actions, `Mute ${who} in ride chats for`, "Mute", 7, d => send("mute", d))));
   actions.append(adminButton("Suspend…", "danger", () => adminConfirm(actions, `Suspend ${who}'s account for`, "Suspend", 7, d => send("suspend", d))));
  }
 }
 li.append(actions);
 return li;
}

// ---------- place reports ----------
function placeCard(r) {
 const li = el("li", "admin-card");
 const head = el("div", "admin-card-head");
 head.append(el("strong", null, r.restaurantName + (r.area ? ` · ${r.area}` : "")));
 if (r.hidden) head.append(el("span", "admin-flag is-bad", "Hidden"));
 li.append(head);
 li.append(el("p", "admin-meta", `${adminWhen(r.at)} · by ${adminPerson(r.reporter)}`));
 li.append(el("p", "admin-reason", `“${r.reason}”`));
 const actions = el("div", "admin-actions");
 const send = (action, msg) => adminAct(() => api(`/admin/place-reports/${encodeURIComponent(r.feedbackId)}`, { method: "POST", body: { action } }), msg);
 actions.append(adminButton("Updated it", "", () => send("handled", "Marked as updated. The reporter was thanked.")));
 actions.append(adminButton("Not a problem", "quiet", () => send("not_a_problem", "Closed. The reporter was told nothing changed.")));
 if (!r.hidden) actions.append(adminButton("Hide from search…", "danger", () =>
  adminConfirm(actions, `Hide ${r.restaurantName} from search? Saved links still open. You can show it again under Hidden places.`, "Hide", null,
   () => send("hide", `${r.restaurantName} is hidden from search.`))));
 li.append(actions);
 return li;
}

// ---------- mutes and suspensions, hidden places, log ----------
function sanctionCard(s) {
 const li = el("li", "admin-card");
 const head = el("div", "admin-card-head");
 head.append(el("strong", null, adminPerson(s.person)), el("span", "admin-flag is-bad", `${s.type === "MUTE" ? "Muted" : "Suspended"} until ${adminWhen(s.until)}`));
 li.append(head);
 li.append(el("p", "admin-meta", `By ${s.by}${s.reportId ? ` · report ${s.reportId}` : ""}`));
 const actions = el("div", "admin-actions");
 actions.append(adminButton(s.type === "MUTE" ? "Lift mute" : "Lift suspension", "outline", () =>
  adminAct(() => api(`/admin/sanctions/${encodeURIComponent(s.person.studentId)}/lift`, { method: "POST", body: { type: s.type } }),
   `${adminPerson(s.person)} can ${s.type === "MUTE" ? "chat" : "sign in"} again.`)));
 li.append(actions);
 return li;
}
function hiddenCard(h) {
 const li = el("li", "admin-card");
 const head = el("div", "admin-card-head");
 head.append(el("strong", null, h.name + (h.area ? ` · ${h.area}` : "")));
 li.append(head);
 const actions = el("div", "admin-actions");
 actions.append(adminButton("Show in search again", "outline", () =>
  adminAct(() => api(`/admin/hidden-places/${encodeURIComponent(h.restaurantId)}/show`, { method: "POST" }), `${h.name} is back in search.`)));
 li.append(actions);
 return li;
}
function logRow(x) {
 const li = el("li", "admin-log-row");
 li.append(el("span", "admin-log-time", adminWhen(x.at)), el("span", null, `${x.adminId} · ${x.action} · ${x.target}${x.detail ? ` · ${x.detail}` : ""}`));
 return li;
}

// ---------- students' bus reports ----------
function busReportCard(x) {
 const r = x.report, li = el("li", "admin-card");
 const head = el("div", "admin-card-head");
 head.append(el("strong", null, `${r.type.replace("_", " ").toLowerCase()}${r.value ? " · " + r.value.toLowerCase() : ""}`));
 if (x.status === "HIDDEN") head.append(el("span", "admin-flag is-bad", "Hidden"));
 li.append(head);
 li.append(el("p", "admin-meta", `${adminWhen(r.at)} · ${[r.routeName, r.stopName].filter(Boolean).join(" · ")} · by ${x.studentId} · ${r.confirms} confirm, ${r.disputes} dispute`));
 if (r.note) li.append(el("p", "admin-reason", `“${r.note}”`));
 const actions = el("div", "admin-actions");
 const send = (action, msg) => adminAct(() => api(`/admin/bus-reports/${encodeURIComponent(r.id)}`, { method: "POST", body: { action } }), msg);
 if (x.status === "HIDDEN") actions.append(adminButton("Show again", "outline", () => send("show", "The report is visible again.")));
 else actions.append(adminButton("Hide report", "danger", () => send("hide", "Hidden. Students no longer see it.")));
 li.append(actions);
 return li;
}

const ADMIN_TABS = {
 people: { path: "/admin/people-reports", card: peopleCard, empty: "No reports from ride chats. When a student reports someone, it shows up here." },
 places: { path: "/admin/place-reports", card: placeCard, empty: "No open place reports." },
 sanctions: { path: "/admin/sanctions", card: sanctionCard, empty: "No one is muted or suspended." },
 bus: { path: "/admin/bus-reports", card: busReportCard, empty: "No bus reports from students yet." },
 hidden: { path: "/admin/hidden-places", card: hiddenCard, empty: "No places are hidden." },
 log: { path: "/admin/log", card: logRow, empty: "No admin actions yet." }
};

async function adminRender() {
 const body = $("admin-body");
 if (!body || !$("admin-sheet").open) return;
 const tab = ADMIN_TABS[adminState.tab];
 let items;
 try { items = await api(tab.path); }
 catch (err) { body.replaceChildren(el("p", "status status-error", err.message)); return; }
 const list = el("ul", adminState.tab === "log" ? "admin-log" : "admin-list");
 if (!items || !items.length) list.append(el("li", "muted inbox-empty", tab.empty));
 else items.forEach(it => list.append(tab.card(it)));
 body.replaceChildren(list);
}

async function adminRefreshSummary() {
 if (!adminState.isAdmin) return;
 try { adminState.summary = await api("/admin/summary"); } catch { return; }
 const s = adminState.summary, open = s.placeReports + s.peopleReports;
 $("admin-count").textContent = open ? String(open) : "";
 $("admin-count").hidden = !open;
 $("admin-btn").setAttribute("aria-label", open ? `Admin, ${open} open reports` : "Admin");
 const n = { people: s.peopleReports, places: s.placeReports, sanctions: s.active, bus: s.busReports };
 document.querySelectorAll(".admin-tab-n").forEach(x => { const v = n[x.dataset.n]; x.textContent = v ? String(v) : ""; });
}

async function adminCheck() {
 const btn = $("admin-btn");
 if (!btn) return;
 adminState.isAdmin = false;
 if (currentUser()) {
  try { adminState.isAdmin = !!(await api("/admin/me")).admin; } catch { adminState.isAdmin = false; }
 }
 btn.hidden = !adminState.isAdmin;
 if (adminState.isAdmin) { adminPoller.start(); adminRefreshSummary(); }
 else { adminPoller.stop(); if ($("admin-sheet").open) $("admin-sheet").close(); }
}

const adminPoller = makePoller(adminRefreshSummary, 60000);
$("admin-btn")?.addEventListener("click", () => {
 say($("admin-status"), "");
 $("admin-sheet").showModal();
 adminRender();
 adminRefreshSummary();
});
$("admin-close")?.addEventListener("click", () => $("admin-sheet").close());
$("admin-tabs")?.addEventListener("click", e => {
 const b = e.target.closest("[data-tab]");
 if (!b) return;
 adminState.tab = b.dataset.tab;
 document.querySelectorAll("#admin-tabs [data-tab]").forEach(t => t.setAttribute("aria-selected", String(t === b)));
 say($("admin-status"), "");
 adminRender();
});
document.addEventListener("fnf:auth", adminCheck);
adminCheck();
