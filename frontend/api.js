import { demo } from "./mock-api.js";
import { localCatalog } from "./restaurant-catalog.js";

export const settings = Object.freeze({
  mode: new URLSearchParams(location.search).get("mode") === "demo" ? "demo" : "live",
  base: "http://localhost:8080/api",
  aiPath: "/ai/interpret-carpool",
  reviewPhotoFormat: null,

});
export const sessionKey = "food404-session";
export function session() {
  try { return JSON.parse(sessionStorage.getItem(sessionKey) || "null"); }
  catch { return null; }
}
const query = fields => new URLSearchParams(Object.entries(fields).filter(([, value]) => value !== "" && value != null));
const segment = encodeURIComponent;
async function request(path, method = "GET", data) {
  const form = data instanceof FormData;
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), 10000);
  try {
    const response = await fetch(settings.base + path, {
      method, signal: controller.signal,
      headers: {...(data && !form ? { "Content-Type": "application/json" } : {}), ...(session()?.token ? {Authorization:"Bearer "+session().token} : {})},
      body: form ? data : data ? JSON.stringify(data) : undefined,
    });
    if (response.status === 204) return null;
    const json = await response.json().catch(() => null);
    if (!response.ok) {
      if (response.status === 401 && path !== "/auth/login") sessionStorage.removeItem(sessionKey);
      const error = new Error(json?.message || json?.error || "The server returned HTTP " + response.status + ".");
      error.status = response.status;
      throw error;
    }
    if (json === null) throw new Error("The server returned an invalid response.");
    return json;
  } catch (error) {
    if (error.name === "AbortError" || error instanceof TypeError) {
      const message = error.name === "AbortError" ? "The server took too long to respond. Try again."
        : "The backend is unreachable. Check that Spring Boot is running and allows this frontend origin.";
      throw Object.assign(new Error(message), { unreachable:true });
    }
    throw error;
  } finally { clearTimeout(timer); }
}
const restaurant = id => "/restaurants/" + segment(id);
const carpool = id => "/carpools/" + segment(id);
const optional = path => request(path).catch(error => {
  if ([404, 405, 501].includes(error.status)) return null;
  throw error;
});
const fallbackAllowed = error => error.unreachable || [404,405,501,502,503,504].includes(error.status);
let liveCuisines;
function discoverLiveCatalog() {
  if (!liveCuisines) {
    liveCuisines = request("/restaurants/cuisines").then(result => Array.isArray(result) && result.length ? result : null)
      .catch(error => {
        if (fallbackAllowed(error)) return null;
        liveCuisines = undefined;
        throw error;
      });
  }
  return liveCuisines;
}
async function catalogRequest(liveRequest, offlineRequest) {
  if (await discoverLiveCatalog()) {
    try { return await liveRequest(); }
    catch (error) { if (!fallbackAllowed(error)) throw error; }
  }
  return offlineRequest();
}
const live = {
  list: limit => catalogRequest(() => request("/restaurants" + (limit ? "?" + query({limit}) : "")), () => localCatalog.list(limit)),
  cuisines: () => catalogRequest(discoverLiveCatalog, localCatalog.cuisines),
  search: filters => catalogRequest(() => request("/restaurants/search", "POST", filters), () => localCatalog.search(filters)),
  restaurant: id => catalogRequest(() => request(restaurant(id)), () => localCatalog.restaurant(id)),
  rating: id => optional(restaurant(id) + "/external-rating"),
  menu: id => optional(restaurant(id) + "/menu"),
  reviewSummary: id => request("/ai/restaurant/" + segment(id) + "/review-summary"),
  reviews: id => request(restaurant(id) + "/reviews"),
  review: (id, data, photo) => {
    if (!photo) return request(restaurant(id) + "/reviews", "POST", data);
    if (settings.reviewPhotoFormat !== "multipart-fields") throw new Error("Live photo uploads are awaiting Member 3’s contract.");
    const form = new FormData();
    for (const [key, value] of Object.entries(data)) form.append(key, value);
    form.append("photo", photo);
    return request(restaurant(id) + "/reviews", "POST", form);
  },
  login: async body => {
    const user = await request("/auth/login","POST",body);
    sessionStorage.setItem(sessionKey, JSON.stringify({studentId:user.studentId,token:user.token}));
  },
  logout: async () => {
    try { await request("/auth/logout","POST"); }
    finally { sessionStorage.removeItem(sessionKey); }
  },
  groups: async ({destinationArea,departureDateTime} = {}) => {
    if (departureDateTime && !destinationArea) throw new Error("Enter a destination area to match by time.");
    const matching = destinationArea && departureDateTime;
    const rows = await request(matching ? "/carpools/matches?" + query({destinationArea,departureDateTime}) : "/carpools");
    const own = session() && !matching ? await request("/carpools/groups") : [];
    const unique = new Map([...rows,...own].map(group => [group.groupId,group]));
    return [...unique.values()].filter(group => matching || !destinationArea || group.destinationArea.toLowerCase() === destinationArea.toLowerCase());
  },
  group: id => request("/carpools/groups/" + segment(id)),
  create: data => request("/carpools", "POST", data),
  join: (id, userId) => request(carpool(id) + "/join", "POST", { userId }),
  leave: (id, userId) => request(carpool(id) + "/leave", "POST", { userId }),
  messages: (id, userId) => request(carpool(id) + "/messages?" + query({ userId })),
  message: (id, userId, message) => request(carpool(id) + "/messages", "POST", { userId, text:message }),
  interpret: text => request(settings.aiPath, "POST", { text }),
  transit: data => request("/transport/directions?" + query(data)),
};
export const api = settings.mode === "demo" ? demo : live;
export const canUploadPhoto = settings.mode === "demo" || settings.reviewPhotoFormat === "multipart-fields";
export const mapsLink = (origin, destination) => "https://www.google.com/maps/dir/?" + query({ api: 1, origin, destination, travelmode: "transit" });
