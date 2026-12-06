"use strict";

let mallCatalog;

function loadMallCatalog() {
 if (!mallCatalog) {
  mallCatalog = fetch("data/malls.json?v=20261206-2").then(response => {
   if (!response.ok) throw new Error("The mall directory could not be loaded.");
   return response.json();
  }).catch(error => {
   mallCatalog = undefined;
   throw error;
  });
 }
 return mallCatalog;
}

async function showMallResults(query, isCurrent) {
 const status = $("search-status");
 const results = $("restaurant-results");
 say(status, "Loading malls near UM…");
 results.replaceChildren();

 try {
  const catalog = await loadMallCatalog();
  if (!isCurrent()) return;
  const terms = query.trim().toLowerCase().split(/\s+/);
  const malls = catalog.malls.filter(mall => {
   const text = [mall.name, mall.address, ...mall.aliases].join(" ").toLowerCase();
   return terms.every(term => text.includes(term));
  });
  say(status, `${malls.length} ${malls.length === 1 ? "mall" : "malls"} · Straight-line distance from UM KL Gate`);
  results.replaceChildren(...malls.map(mallCard));
  if (!malls.length) results.append(el("p", "list-empty", "No malls match that search."));
  const attribution = el("p", "muted mall-attribution");
  const osm = el("a", null, "© OpenStreetMap contributors");
  osm.href = "https://www.openstreetmap.org/copyright";
  attribution.append("Mall locations include ", osm, " data.");
  results.append(attribution);
 } catch (error) {
  if (isCurrent()) say(status, error.message, "error");
 }
}

function mallExternalLink(url, label) {
 const link = el("a", "button small outline", label);
 link.href = url;
 link.target = "_blank";
 link.rel = "noopener noreferrer";
 return link;
}

function mallCard(mall) {
 const card = el("article", "card restaurant-card mall-card");
 const photo = mall.photo;
 const frame = restaurantPhoto({
  name: mall.name,
  photoUrl: photo ? new URL(photo.url, location.href).href : undefined,
  photoAttribution: photo?.credit
 }, false);
 const credit = frame.querySelector("figcaption");
 const photoSource = safeUrl(photo?.source);
 if (credit && photoSource) {
  const sourceLink = mallExternalLink(photoSource, photo.credit);
  sourceLink.className = "mall-photo-source";
  credit.replaceChildren(sourceLink);
 }

 const info = el("div", "restaurant-info");
 const heading = el("div", "restaurant-card-heading");
 heading.append(el("h3", null, mall.name));
 info.append(heading, el("p", "muted restaurant-cuisine", mall.distanceKm.toFixed(2) + " km from UM"));
 const facts = el("dl", "restaurant-facts");
 const locationFact = restaurantFact("Location", mall.address, "location");
 const map = new URLSearchParams({ api: "1", query: [mall.latitude, mall.longitude].join(",") });
 const mapLink = mallExternalLink("https://www.google.com/maps/search/?" + map, "Open map");
 mapLink.className = "restaurant-map-link";
 locationFact.querySelector("dd").append(" ", mapLink);
 facts.append(locationFact);
 if (mall.hours) facts.append(restaurantFact("Hours", mall.hours, "hours"));
 info.append(facts);

 const dining = el("details", "mall-dining");
 dining.append(el("summary", null, mall.dining.length ? `Dining picks (${mall.dining.length})` : "Dining directory"));
 if (mall.dining.length) {
  const list = el("ul", "mall-dining-list");
  for (const name of mall.dining) list.append(el("li", null, name));
  dining.append(list);
  if (mall.dining.length < 5) dining.append(el("p", "muted", "Fewer than five listings could be verified."));
 } else {
  dining.append(el("p", "muted", "No current dining listings verified."));
 }
 const directory = safeUrl(mall.diningSource || mall.website);
 if (directory) dining.append(mallExternalLink(directory, "Dining source"));
 info.append(dining);

 const actions = el("div", "card-actions");
 const plan = el("button", "button small outline", "Plan a trip");
 plan.type = "button";
 plan.addEventListener("click", () => prefillPlanFromMall(mall));
 const transit = el("button", "button small outline", "Public transport");
 transit.type = "button";
 const directions = el("section", "mall-directions");
 directions.hidden = true;
 directions.id = "mall-directions-" + mall.id;
 directions.setAttribute("aria-live", "polite");
 transit.setAttribute("aria-controls", directions.id);
 transit.setAttribute("aria-expanded", "false");
 transit.addEventListener("click", () => {
  directions.hidden = !directions.hidden;
  transit.setAttribute("aria-expanded", String(!directions.hidden));
  if (!directions.hidden) showMallTransport(mall, directions);
 });
 const rides = el("button", "button small outline", "Rides here");
 rides.type = "button";
 rides.addEventListener("click", () => findRidesFor(`${mall.name} (Mall)`));
 actions.append(plan, rides, transit);
 const website = safeUrl(mall.website);
 if (website) actions.append(mallExternalLink(website, "Mall website"));
 info.append(directions);
 card.append(frame, info, actions);
 return card;
}
async function showMallTransport(mall, panel) {
 panel.replaceChildren(el("p", "muted", "Checking public transport…"));
 const destination = [mall.latitude, mall.longitude].join(",");
 const params = new URLSearchParams({
  origin: "Universiti Malaya", destination: mall.name,
  destinationLat: mall.latitude, destinationLon: mall.longitude
 });
 const maps = new URLSearchParams({api: "1", origin: "Universiti Malaya", destination, travelmode: "transit"});
 try {
  const route = await api("/transport/directions?" + params);
  panel.replaceChildren(el("h4", null, "Public transport"));
  if (route.summary) panel.append(el("p", null, route.summary));
  if (Array.isArray(route.steps) && route.steps.length) {
   const steps = el("ol", "transport-steps");
   for (const step of route.steps) steps.append(el("li", null, step));
   panel.append(steps);
  }
 } catch (error) {
  panel.replaceChildren(el("p", "status status-error", error.message));
 }
 panel.append(mallExternalLink("https://www.google.com/maps/dir/?" + maps, "Open live transit in Google Maps"));
}
