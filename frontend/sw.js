// sw.js: offline mode for the app shell. Network first, always: online you get the newest page and scripts;
// with no connection you get the copy saved on your last visit (Live bus then shows saved timetables).
// Only this site's own files are kept. API answers are saved by livebus.js itself, map tiles are not saved.
"use strict";
const CACHE = "fnf-shell-v1";

self.addEventListener("install", () => self.skipWaiting());
self.addEventListener("activate", e => e.waitUntil(
 caches.keys().then(keys => Promise.all(keys.filter(k => k.startsWith("fnf-shell-") && k !== CACHE).map(k => caches.delete(k))))
  .then(() => self.clients.claim())));

self.addEventListener("fetch", e => {
 const req = e.request;
 if (req.method !== "GET" || new URL(req.url).origin !== self.location.origin) return; // API, tiles, Google: untouched
 e.respondWith(fetch(req).then(res => {
  if (res.ok && res.type === "basic") { const copy = res.clone(); caches.open(CACHE).then(c => c.put(req, copy)); }
  return res;
 }).catch(() => offline(req)));
});

async function offline(req) {
 const hit = await caches.match(req);
 if (hit) return hit;
 if (req.mode === "navigate") { const page = await caches.match("member4.html", { ignoreSearch: true }); if (page) return page; }
 return new Response("Offline", { status: 503, headers: { "Content-Type": "text/plain" } });
}
