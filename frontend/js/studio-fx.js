// studio-fx.js — presentation only. Nothing here changes what the app does.
//  1. A soft light that follows the mouse across cards (CSS reads --mx / --my).
//  2. Navigation clicks use the browser's View Transitions: the active highlight slides to the new tab
//     and the page cross-fades. Without support, or with reduced motion, showView runs exactly as before.
"use strict";
(function () {
  const reduce = window.matchMedia("(prefers-reduced-motion: reduce)");
  const fine = window.matchMedia("(hover: hover) and (pointer: fine)");

  // ---------- 1. pointer light ----------
  const LIT = ".restaurant-card, .ride-card, .trip-card, .saved-card";
  let target = null, frame = 0, px = 0, py = 0;
  document.addEventListener("pointermove", e => {
    if (!fine.matches || e.pointerType !== "mouse") return;
    target = e.target.closest ? e.target.closest(LIT) : null;
    if (!target) return;
    px = e.clientX; py = e.clientY;
    if (frame) return;
    frame = requestAnimationFrame(() => {
      frame = 0;
      if (!target) return;
      const r = target.getBoundingClientRect();
      target.style.setProperty("--mx", (px - r.left).toFixed(0) + "px");
      target.style.setProperty("--my", (py - r.top).toFixed(0) + "px");
    });
  }, { passive: true });

  // ---------- 2. view transitions for navigation clicks ----------
  // shell.js's own click handlers stay in charge (they also close the phone drawer); we only arm a flag
  // so the showView call that click makes runs inside a transition.
  if (!document.startViewTransition || typeof window.showView !== "function") return;
  const baseShowView = window.showView;
  let armed = false;
  document.addEventListener("click", e => {
    if (e.target.closest && e.target.closest("[data-view]") && !reduce.matches) {
      armed = true;
      setTimeout(() => { armed = false; }, 0);
    }
  }, true);
  window.showView = function (name, opts) {
    if (!armed) return baseShowView(name, opts);
    armed = false;
    const root = document.documentElement;
    root.classList.add("vt-nav");
    const vt = document.startViewTransition(() => baseShowView(name, opts));
    vt.finished.finally(() => root.classList.remove("vt-nav"));
  };
})();
