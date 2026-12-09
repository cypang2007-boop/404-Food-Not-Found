// sw.js: fast repeat visits and offline mode for the app shell.
// - Files whose address has a version (?v=…, so a new version is a new address), the map library and images:
//   served at once from this device after the first visit (cache first).
// - Pages (HTML): network first, so you always get the newest page; the saved copy only when offline.
// - The API (/api/…) and other sites (Google, map tiles): never touched or saved here (they hold personal and live data).
"use strict";
const CACHE = "fnf-shell-v2";

self.addEventListener("install", () => self.skipWaiting());
self.addEventListener("activate", e => e.waitUntil(
 caches.keys().then(keys => Promise.all(keys.filter(k => k.startsWith("fnf-shell-") && k !== CACHE).map(k => caches.delete(k))))
  .then(() => self.clients.claim())));

self.addEventListener("fetch", e => {
 const req = e.request;
 if (req.method !== "GET") return;
 const url = new URL(req.url);
 if (url.origin !== self.location.origin || url.pathname.startsWith("/api/")) return; // API, tiles, Google: untouched
 const lasting = url.searchParams.has("v") || url.pathname.startsWith("/vendor/") || url.pathname.startsWith("/img/");
 e.respondWith(lasting ? cacheFirst(req) : networkFirst(req));
});

/** A versioned file never changes: the saved copy is used at once; fetched and saved only the first time. */
async function cacheFirst(req) {
 const hit = await caches.match(req);
 if (hit) return hit;
 const res = await fetch(req);
 if (res.ok && res.type === "basic") { const copy = res.clone(); caches.open(CACHE).then(c => c.put(req, copy)); }
 return res;
}

/** Pages: the newest from the network; the saved copy when offline. */
async function networkFirst(req) {
 try {
  const res = await fetch(req);
  if (res.ok && res.type === "basic") { const copy = res.clone(); caches.open(CACHE).then(c => c.put(req, copy)); }
  return res;
 } catch {
  const hit = await caches.match(req);
  if (hit) return hit;
  if (req.mode === "navigate") { const page = await caches.match("member4.html", { ignoreSearch: true }); if (page) return page; }
  return new Response("Offline", { status: 503, headers: { "Content-Type": "text/plain" } });
 }
}
