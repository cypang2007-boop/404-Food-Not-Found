const paths = {
 home:'<path d="m3 10 9-7 9 7v10H3z"/><path d="M9 20v-6h6v6"/>',
 food:'<path d="M4 3v6a3 3 0 0 0 6 0V3M7 3v18m11 0V3c-4 2-4 8 0 9"/>',
 ride:'<path d="M5 17H3v-5l3-6h12l3 6v5h-2M7 17h10M3 12h18m-15 2h2m8 0h2M5 17v3m14-3v3"/>',
 transit:'<rect x="5" y="3" width="14" height="15" rx="3"/><path d="M5 10h14M9 15h.01M15 15h.01m-7 3-2 3m10-3 2 3"/>',
 sparkle:'<path d="m12 2 2.5 7.5L22 12l-7.5 2.5L12 22l-2.5-7.5L2 12l7.5-2.5z"/>',
 arrow:'<path d="M4 12h15m-6-6 6 6-6 6"/>',
 walk:'<circle cx="13" cy="4" r="2"/><path d="m7 22 4-7m5 7-4-7 1-6m-7 5 4-4 3-1 4 5h3"/>',
};
export const icon = name => '<svg class="icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">' + (paths[name] || paths.transit) + '</svg>';
const escapes = {"&":"&amp;","<":"&lt;",">":"&gt;",'"':"&quot;","'":"&#39;"};
export const esc = value => String(value ?? "").replace(/[&<>"']/g,char => escapes[char]);
export function url(value, image = false) {
 if (!value || typeof value !== "string") return "";
 try {
   const parsed = new URL(value,location.href);
   if (["https:","http:"].includes(parsed.protocol) || (image && parsed.protocol === "blob:" && parsed.origin === location.origin)) return esc(parsed.href);
 } catch {}
 return "";
}
export const array = (value,key) => Array.isArray(value) ? value : Array.isArray(value?.[key]) ? value[key] : [];
export const href = (page,id = "") => "#" + page + (id ? "/" + encodeURIComponent(id) : "");
export const pick = (form,key) => String(new FormData(form).get(key) || "").trim();
export const link = (target,label) => url(target) ? '<a class="button" target="_blank" rel="noopener noreferrer" href="' + url(target) + '">' + esc(label) + '</a>' : "";
export const empty = text => '<p class="notice">' + esc(text) + '</p>';
export const loading = '<div role="status" aria-label="Loading" class="panel skeleton"></div>';
export function errorMarkup(error,retry=false) {
 return '<div class="notice error" role="alert"><p>' + esc(error.message || "Something went wrong.") + '</p>' + (retry ? '<button type="button" data-retry>Retry</button>' : '') + '</div>';
}
export function dateLabel(value) {
 if (!value) return "Time unavailable";
 const date = new Date(/T\d\d:\d\d(?::\d\d(?:\.\d+)?)?$/.test(value) ? value + "+08:00" : value);
 return Number.isNaN(date.getTime()) ? "Time unavailable" : new Intl.DateTimeFormat("en-MY",{dateStyle:"medium",timeStyle:"short",timeZone:"Asia/Kuala_Lumpur"}).format(date);
}
export function photo(r,isDemo) {
 const src = url(r.photoUrl, true);
 return '<div class="photo">' + (src ? '<img loading="lazy" src="' + src + '" alt="' + (isDemo ? "Illustrative food photograph" : esc(r.name)) + '">' + (isDemo ? '<small class="badge">Demo imagery</small>' :
   src && (r.photoAttribution || r.photoType === "CHAIN_REPRESENTATIVE")
     ? '<small class="badge">' + esc([r.photoType === "CHAIN_REPRESENTATIVE" ? "Representative chain photo" : "", r.photoAttribution].filter(Boolean).join(" · ")) + '</small>' : '') : '') + '<span class="photo-fallback"' + (src ? ' hidden' : '') + '>' + icon("food") + ' Photo unavailable</span></div>';
}
export function imageFallback(root) {
 for (const image of root.querySelectorAll(".photo img")) {
   const fail = () => { image.hidden = true; const badge = image.parentElement.querySelector(".badge"); if (badge) badge.hidden = true; image.parentElement.querySelector(".photo-fallback").hidden = false; };
   image.addEventListener("error",fail,{once:true});
   if (image.complete && !image.naturalWidth) fail();
 }
}
export const title = (heading, description="") => '<h1>' + esc(heading) + '</h1>' + (description ? '<p class="muted">' + esc(description) + '</p>' : "");
export const groupId = group => group.groupId || group.requestId || group.id;
