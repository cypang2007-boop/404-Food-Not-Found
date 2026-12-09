"use strict";
/*
 * Phones: the answer first, the settings one tap away.
 * On a narrow screen the long filter forms (Food and Rides) fold behind one "Filters" button that says how many
 * filters are on, so the restaurants or rides show on the first screen. Wide screens are unchanged (CSS hides
 * the button there and always shows the form).
 */

/** How many visible fields of a form hold something other than their starting value. */
function phoneFiltersOn(form) {
 let n = 0;
 form.querySelectorAll("input, select").forEach(f => {
  if (f.closest("[hidden]")) return; // e.g. the clock under "Pick a time…" while it is not picked
  if (f.type === "checkbox" || f.type === "radio") { if (f.checked && f.type === "checkbox") n++; }
  else if (f.tagName === "SELECT") { const d = [...f.options].findIndex(o => o.defaultSelected); if (f.selectedIndex !== (d < 0 ? 0 : d)) n++; }
  else if (f.type !== "hidden" && String(f.value).trim() !== "") n++;
 });
 n += form.querySelectorAll('[data-when][aria-checked="true"]:not([data-when="any"])').length; // Rides: "Leaving" chips
 return n;
}

/**
 * Puts a "Filters" button before the form and folds the form on phones.
 * Precondition: form is in the page. Postcondition: the button opens/closes it; submitting it closes it.
 */
function phoneFold(form, what) {
 if (!form || form.dataset.fold) return;
 form.dataset.fold = "1";
 if (!form.id) form.id = "fold-" + Math.random().toString(36).slice(2, 8);
 form.classList.add("is-foldable");
 const btn = document.createElement("button");
 btn.type = "button";
 btn.className = "phone-fold";
 btn.setAttribute("aria-controls", form.id);
 btn.setAttribute("aria-expanded", "false");
 const label = document.createElement("span"), count = document.createElement("b");
 btn.append(label, count);
 const sync = () => {
  const open = form.classList.contains("is-open"), n = phoneFiltersOn(form);
  label.textContent = open ? `Hide ${what}` : `${what[0].toUpperCase()}${what.slice(1)}`;
  count.textContent = n ? String(n) : "";
  count.hidden = !n;
  btn.setAttribute("aria-expanded", String(open));
  btn.classList.toggle("is-on", n > 0);
 };
 btn.addEventListener("click", () => {
  form.classList.toggle("is-open");
  sync();
  if (form.classList.contains("is-open")) { const f = form.querySelector("input, select"); if (f) f.focus({ preventScroll: true }); }
 });
 form.addEventListener("input", sync);
 form.addEventListener("change", sync);
 form.addEventListener("click", () => setTimeout(sync, 0)); // chip buttons change no field
 form.addEventListener("reset", () => setTimeout(sync, 0));
 form.addEventListener("submit", () => { form.classList.remove("is-open"); setTimeout(sync, 0); });
 form.before(btn);
 sync();
 return sync;
}

/*
 * The page's own width, not the window's: with the sidebar and a wide Assistant open, a big screen can leave the
 * page narrow. body.main-narrow (under 860 px) and body.main-tight (under 600 px) let the CSS stack its columns.
 */
function watchMainWidth() {
 const main = document.getElementById("main");
 if (!main || typeof ResizeObserver === "undefined") return;
 new ResizeObserver(([e]) => {
  const w = e.contentRect.width;
  document.body.classList.toggle("main-narrow", w < 860);
  document.body.classList.toggle("main-tight", w < 600);
 }).observe(main);
}

/*
 * Phone keyboard and the Assistant sheet. When the keyboard opens, the browser scrolls the page up so the text box
 * stays visible, and the whole fixed sheet slides up with it. Here the sheet is moved back down by that scroll, so
 * it stays where it was, and only its bottom gets room for the keyboard: the message box sits right above the
 * keys and the chat above it just gets shorter.
 */
function keepAssistantStill() {
 const vv = window.visualViewport, panel = document.getElementById("assistant-panel");
 if (!vv || !panel) return;
 const sync = () => {
  const phone = window.matchMedia("(max-width:650px)").matches;
  const typing = phone && !panel.hidden && panel.contains(document.activeElement);
  const keys = typing ? Math.max(0, Math.round(window.innerHeight - vv.height)) : 0; // keyboard height
  if (keys < 80) { panel.style.transform = ""; panel.style.paddingBottom = ""; return; } // no keyboard
  panel.style.transform = `translateY(${Math.round(vv.offsetTop)}px)`;
  panel.style.paddingBottom = keys + "px";
 };
 vv.addEventListener("resize", sync);
 vv.addEventListener("scroll", sync);
 panel.addEventListener("focusin", () => setTimeout(sync, 0));
 panel.addEventListener("focusout", () => setTimeout(sync, 0));
}

document.addEventListener("DOMContentLoaded", () => {
 watchMainWidth();
 keepAssistantStill();
 const food = document.getElementById("search-form");
 const syncFood = phoneFold(food, "filters");
 phoneFold(document.getElementById("ride-filters"), "filters");
 // Reset clears the fields from code (no input event): count again
 const reset = document.getElementById("search-reset-btn");
 if (reset && syncFood) reset.addEventListener("click", () => setTimeout(syncFood, 0));
});
