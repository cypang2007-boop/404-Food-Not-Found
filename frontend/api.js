import { demo } from "./mock-api.js";

export const settings = Object.freeze({
  mode: new URLSearchParams(location.search).get("mode") === "live" ? "live" : "demo",
  base: "http://localhost:8080/api",
  aiPath: "/ai/interpret-carpool",
  reviewPhotoFormat: null,
  prototypeUser: "U001",
});
const query = fields => new URLSearchParams(Object.entries(fields).filter(([, value]) => value !== "" && value != null));
const segment = encodeURIComponent;
async function request(path, method = "GET", data) {
  const form = data instanceof FormData;
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), 10000);
  try {
    const response = await fetch(settings.base + path, {
      method, signal: controller.signal,
      headers: data && !form ? { "Content-Type": "application/json" } : {},
      body: form ? data : data ? JSON.stringify(data) : undefined,
    });
    if (response.status === 204) return null;
    const json = await response.json().catch(() => null);
    if (!response.ok) {
      if (response.status === 409) throw new Error("This group has changed, is full, or is closed. Refresh and try again.");
      const error = new Error(json?.message || "The server returned HTTP " + response.status + ".");
      error.status = response.status;
      throw error;
    }
    if (json === null) throw new Error("The server returned an invalid response.");
    return json;
  } catch (error) {
    if (error.name === "AbortError") throw new Error("The server took too long to respond. Try again.");
    if (error instanceof TypeError) throw new Error("The backend is unreachable. Check that Spring Boot is running and allows this frontend origin.");
    throw error;
  } finally { clearTimeout(timer); }
}
const restaurant = id => "/restaurants/" + segment(id);
const carpool = id => "/carpools/" + segment(id);
const optional = path => request(path).catch(error => {
  if ([404, 405, 501].includes(error.status)) return null;
  throw error;
});
const live = {
  list: () => request("/restaurants"),
  search: filters => request("/restaurants/search", "POST", filters),
  restaurant: id => request(restaurant(id)),
  rating: id => optional(restaurant(id) + "/external-rating"),
  menu: id => optional(restaurant(id) + "/menu"),
  reviews: id => request(restaurant(id) + "/reviews"),
  review: (id, data, photo) => {
    if (!photo) return request(restaurant(id) + "/reviews", "POST", data);
    if (settings.reviewPhotoFormat !== "multipart-fields") throw new Error("Live photo uploads are awaiting Member 3’s contract.");
    const form = new FormData();
    for (const [key, value] of Object.entries(data)) form.append(key, value);
    form.append("photo", photo);
    return request(restaurant(id) + "/reviews", "POST", form);
  },
  groups: filters => request(Object.values(filters).some(Boolean) ? "/carpools/matches?" + query(filters) : "/carpools"),
  group: async id => {
    const result = await request(carpool(id) + "/members");
    if (Array.isArray(result)) return { members: result };
    return result;
  },
  create: data => request("/carpools", "POST", data),
  join: (id, userId) => request(carpool(id) + "/join", "POST", { userId }),
  leave: (id, userId) => request(carpool(id) + "/leave", "POST", { userId }),
  messages: (id, userId) => request(carpool(id) + "/messages?" + query({ userId })),
  message: (id, userId, message) => request(carpool(id) + "/messages", "POST", { userId, message }),
  interpret: text => request(settings.aiPath, "POST", { text }),
  transit: data => request("/transport/public", "POST", data),
};
export const api = settings.mode === "demo" ? demo : live;
export const canUploadPhoto = settings.mode === "demo" || settings.reviewPhotoFormat === "multipart-fields";
export const mapsLink = (origin, destination) => "https://www.google.com/maps/dir/?" + query({ api: 1, origin, destination, travelmode: "transit" });
