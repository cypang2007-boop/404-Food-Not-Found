import { canUploadPhoto } from "./api.js";
import { esc,icon,href,link,array,pick,empty,loading,errorMarkup,dateLabel,photo,title,imageFallback } from "./ui.js";

const exploreLink = fields => "#explore?" + new URLSearchParams(fields);
const idFor = r => r.restaurantId || r.id;
function price(r) {
  const min = r.minPriceRM ?? r.minPrice, max = r.maxPriceRM ?? r.maxPrice;
  if (r.priceRange) return r.priceRange;
  if (max == null) return "Price unavailable";
  return (min == null || min === 0 ? "Up to RM" + max : "RM" + min + "–RM" + max)
    + (r.priceMatchType === "CHAIN_ESTIMATE" ? " (chain estimate)" : "");
}
const zone = r => r.zoneName || r.destinationArea || "Zone unavailable";
const cuisineLabel = r => r.cuisine || "Cuisine unspecified";
const rating = value => value?.value != null || value?.rating != null ? (value.source || value.provider || "External rating") + " · " + (value.value ?? value.rating) + "/5" + (value.count == null ? "" : " (" + value.count + ")") : "External rating unavailable";
const matchLabels = {exact:"Exact match",close:"Close match",alternative:"Alternative"};
function card(r,c) {
  return '<a class="card" href="' + href("restaurant",idFor(r)) + '">' + photo(r) + '<div class="card-body"><h3>' + esc(r.name || "Restaurant") + '</h3><p class="meta">' + esc(cuisineLabel(r)) + '</p><p class="meta">' + esc(zone(r)) + '</p><p class="facts"><span>' + esc(price(r)) + '</span><span>' + esc(rating(r.externalRating)) + '</span></p>' + (r.distanceKm != null ? '<p class="meta">' + esc(r.distanceKm) + ' km from UM</p>' : '') + (matchLabels[r.matchStatus] ? '<span class="badge">' + matchLabels[r.matchStatus] + '</span>' : '') + (r.matchExplanation ? '<p class="meta">' + esc(r.matchExplanation) + '</p>' : '') + '<p class="meta">View restaurant ' + icon("arrow") + '</p></div></a>';
}
const grid = (items,c) => '<div class="grid">' + items.map(item => card(item,c)).join("") + '</div>';
const suggestions = [
  ["Japanese food, RM20–RM30",{cuisine:"Japanese",price:"from20"}],
  ["Affordable lunch",{price:"from10"}],
  ["Coffee",{cuisine:"Coffee"}],
];
async function home(c) {
  let cuisineOptions = [];
  const shell = items => '<div class="hero">' + icon("sparkle") + title("What are you craving?","Discover great food beyond campus. Find someone to go with.") + '<form id="home-search"><label>Search by name, cuisine, or area<input name="keyword" placeholder="Try Japanese or SS2"></label><button class="primary">Search ' + icon("arrow") + '</button></form><div class="chips">' + suggestions.map(([label,fields]) => '<a class="chip" href="' + esc(exploreLink(fields)) + '">' + esc(label) + '</a>').join("") + '</div></div><section><h2>Explore by cuisine</h2><div class="category-row">' + cuisineOptions.map(item => '<a class="chip" href="' + esc(exploreLink({cuisine:item})) + '">' + icon("food") + esc(item) + '</a>').join("") + '</div></section><section><div class="section-head"><h2>Discover restaurants</h2><a href="#explore">Explore all</a></div>' + items + '</section><section><h2>Plan the trip</h2><div class="two"><a href="#rides" class="panel button">' + icon("ride") + ' Find Ride Buddies</a><a href="#transit" class="panel button">' + icon("transit") + ' Plan Public Transport</a></div></section>';
  const show = items => {
    c.markup(shell(items));
    if (!c.active()) return;
    c.root().querySelector("form").onsubmit = event => {
      event.preventDefault();
      location.hash = exploreLink({keyword:pick(event.currentTarget,"keyword")});
    };
    const retry = c.root().querySelector("[data-retry]");
    if (retry) retry.onclick = c.retry;
  };
  show(loading);
  try {
    const [response, options] = await Promise.all([c.api.list(3), c.api.cuisines()]);
    cuisineOptions = options;
    const items = array(response,"restaurants");
    show(items.length ? grid(items.slice(0,3),c) : empty("No restaurants are available yet."));
  } catch (error) { show(errorMarkup(error,true)); }
}
const priceBands = {
  under10:["Under RM10",null,10,true],
  from10:["RM10–RM20",10,20,false],
  from20:["RM20–RM30",20,30,false],
  from30:["RM30–RM50",30,50,false],
  from50:["RM50 and above",50,null,false],
};
function filters(params, cuisineOptions) {
  const selectedCuisine = (params.get("cuisine") || "").trim().toLowerCase();
  const cuisine = cuisineOptions.find(tag => tag.toLowerCase() === selectedCuisine);
  const priceBand = params.get("price");
  const band = Object.hasOwn(priceBands,priceBand) ? priceBands[priceBand] : null;
  return {
    keyword:(params.get("keyword") || "").trim(), origin:"UM", excludeUmCampus:true,
    radiusKm:Math.max(1,Math.min(10,Math.trunc(Number(params.get("radius"))) || 10)),
    cuisines:cuisine ? [cuisine] : [],
    minPriceRM:band?.[1] ?? null,
    maxPriceRM:band?.[2] ?? null,
    maxPriceExclusive:band?.[3] ?? false,
  };
}

const PAGE_SIZE = 24;
async function explore(c) {
  c.markup(loading);
  const cuisineOptions = await c.api.cuisines();
  if (!c.active()) return;
  const f = filters(c.params,cuisineOptions);
  const priceBand = c.params.get("price");
  const chips = [f.keyword && "“" + f.keyword + "”",...f.cuisines,
    Object.hasOwn(priceBands,priceBand) && priceBands[priceBand][0],f.radiusKm + " km from UM"].filter(Boolean);
  c.markup(title("Explore food.","Find off-campus restaurants within 10 km of the University of Malaya.") +
    '<form id="filters" class="filters panel"><label>Search<input name="keyword" value="' + esc(f.keyword) + '" placeholder="Name, cuisine, or area"></label>' +
    '<label><span id="filter-cuisine-label">Cuisine</span><select name="cuisine" aria-labelledby="filter-cuisine-label"><option value="">Any cuisine</option>' +
    cuisineOptions.map(tag => '<option value="' + esc(tag) + '"' + (tag === f.cuisines[0] ? ' selected' : '') + '>' + esc(tag) + '</option>').join("") +
    '</select></label>' +
    '<label><span id="filter-price-label">Price range</span><select name="price" aria-labelledby="filter-price-label"><option value="">Any price</option>' + Object.entries(priceBands).map(([value,[label]]) =>
      '<option value="' + value + '"' + (priceBand === value ? ' selected' : '') + '>' + esc(label) + '</option>').join("") + '</select></label>' +
    '<label>Distance (km)<input name="radius" type="number" min="1" max="10" value="' + f.radiusKm +
    '"></label><div class="actions"><button class="primary">Apply filters</button><a class="button" href="#explore">Reset filters</a></div></form>' +
    '<section><div class="chips" aria-label="Active filters">' + chips.map(item => '<span class="badge">' + esc(item) + '</span>').join("") +
    '</div></section><div id="results">' + loading + '</div>');
  const form = c.root().querySelector("#filters");
  form.onsubmit = event => {
    event.preventDefault();
    const next = exploreLink([...new FormData(form)].filter(([,value]) => value));
    if (location.hash === next) c.retry();
    else location.hash = next;
  };
  const output = c.root().querySelector("#results");
  try {
    const result = await c.api.search(f);
    if (!c.active()) return;
    const normalized = Array.isArray(result) || Array.isArray(result?.restaurants)
      ? array(result,"restaurants")
      : [["exact","exactMatches"],["close","closeMatches"],["alternative","alternatives"]].flatMap(([status,key]) =>
          array(result?.[key]).map(r => ({...r,matchStatus:status})));
    const sections = [["exact","Matches all requirements"],["close","Close matches"],["alternative","Alternatives"],["","Other results"]]
      .map(([status,label]) => [label, normalized.filter(item => status ? item.matchStatus === status : !Object.hasOwn(matchLabels,item.matchStatus))])
      .filter(([,items]) => items.length);
    if (!sections.length) {
      output.innerHTML = empty("No suitable restaurants were found. Try changing your filters.");
      return;
    }
    output.innerHTML = sections.map(([label,items]) => '<section><h2>' + label + ' (' + items.length + ')</h2>' +
      grid(items.slice(0,PAGE_SIZE),c) + (items.length > PAGE_SIZE ? '<button type="button" data-more>Show more</button>' : '') + '</section>').join("")
      + '<p class="meta"><a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noopener noreferrer">© OpenStreetMap contributors</a></p>';
    imageFallback(output);
    output.querySelectorAll("section").forEach((section,index) => {
      const button = section.querySelector("[data-more]");
      if (!button) return;
      const items = sections[index][1];
      let offset = PAGE_SIZE;
      button.onclick = () => {
        const batch = document.createElement("template");
        batch.innerHTML = items.slice(offset,offset + PAGE_SIZE).map(item => card(item,c)).join("");
        imageFallback(batch.content);
        section.querySelector(".grid").append(batch.content);
        offset += PAGE_SIZE;
        if (offset >= items.length) button.hidden = true;
      };
    });
  } catch (error) {
    if (!c.active()) return;
    output.innerHTML = errorMarkup(error,true);
    output.querySelector("[data-retry]").onclick = c.retry;
  }
}
function reviewMarkup(r) {
  const img = urlForReview(r.photoUrl);
  return '<article class="panel"><h3>' + esc(r.displayName || r.userId || "Student") + '</h3><p class="meta">' + esc(r.starRating) + '/5 stars · ' + esc(dateLabel(r.createdAt || r.timestamp)) + '</p>' + (r.comment ? '<p>' + esc(r.comment) + '</p>' : '') + (img ? '<img class="review-photo" loading="lazy" src="' + img + '" alt="Photo attached to this review">' : '') + '</article>';
}
import { url as safeUrl } from "./ui.js";
const urlForReview = value => safeUrl(value,true);
async function restaurant(c) {
  c.markup(loading);
  const r = await c.api.restaurant(c.id);
  if (!c.active()) return;
  if (!r || typeof r !== "object") throw new Error("Restaurant details are unavailable.");
  const area = r.destinationArea || r.zoneName || "";
  const transport = r.address ? [r.name,r.address].filter(Boolean).join(", ") : r.name;
  const back = sessionStorage.getItem("food404-results") || "#explore";
  const backHref = /^#explore(?:\?|$)/.test(back) ? back : "#explore";
  c.markup('<p class="breadcrumbs"><a href="' + esc(backHref) + '">Explore food</a> / ' + esc(r.name) + '</p>' + title(r.name || "Restaurant",r.address || "Address unavailable") + '<div class="detail"><div class="stack">' + photo(r) + '<div class="panel"><h2>Restaurant details</h2><p>' + esc([cuisineLabel(r),price(r),zone(r),r.distanceKm != null ? r.distanceKm + " km from UM" : "Distance unavailable"].join(" · ")) + '</p><p>' + esc(Array.isArray(r.openingHours) ? r.openingHours.join(" · ") : r.openingHours || "Hours unavailable") + '</p>' + link(r.mapUrl,"Open restaurant map") + '<div id="menu"></div></div><div class="panel"><h2>External rating</h2><div id="external" aria-live="polite">' + esc(rating(r.externalRating)) + '</div></div><section class="stack"><h2>Student reviews</h2>' + (!c.demoMode ? '<div><button id="review-summary-button" type="button">Summarize student reviews</button><div id="review-summary-output" aria-live="polite"></div></div>' : '') + '<form id="review" class="panel stack"><fieldset class="stars"><legend>Star rating (required)</legend>' + [1,2,3,4,5].map(num => '<label><input type="radio" name="stars" value="' + num + '" required>' + num + '★</label>').join("") + '</fieldset><label>Comment (optional)<textarea name="comment" maxlength="2000" rows="3"></textarea></label>' + (canUploadPhoto ? '<label>Photo (optional, JPEG, PNG or WebP, up to 5 MB)<input name="photo" type="file" accept="image/jpeg,image/png,image/webp"></label><div id="photo-preview"></div>' : '<p class="meta">Photo uploading is awaiting the live review contract.</p>') + '<div class="actions"><button class="primary">Submit review</button></div><div id="review-status" aria-live="polite"></div></form><div class="stack" id="reviews">' + loading + '</div></section></div><aside class="panel"><h2>Plan your trip</h2><p class="muted">Find other students going your way or check your transit options.</p><div class="stack"><a class="button primary" href="#rides?' + esc(new URLSearchParams({area})) + '">Find Ride Buddies</a><a class="button" href="#transit?' + esc(new URLSearchParams({destination:transport || ""})) + '">View Public Transport</a></div></aside></div>');
  const root = c.root();
  const summaryButton = root.querySelector("#review-summary-button");
  if (summaryButton) summaryButton.onclick = async () => {
    const output = root.querySelector("#review-summary-output");
    summaryButton.disabled = true;
    output.textContent = "Summarizing reviews…";
    try {
      const summary = await c.api.reviewSummary(c.id);
      if (!c.active()) return;
      const message = document.createElement("p");
      message.textContent = summary?.message || "No review summary is available.";
      output.replaceChildren(message);
      const list = document.createElement("ul");
      for (const aspect of array(summary?.aspects)) {
        const item = document.createElement("li");
        item.textContent = [aspect.aspect, aspect.finding].filter(Boolean).join(": ");
        list.append(item);
      }
      if (list.childElementCount) output.append(list);
    } catch (error) {
      if (c.active()) output.innerHTML = errorMarkup(error);
    } finally { summaryButton.disabled = false; }
  };
  const reviews = root.querySelector("#reviews");
  async function refresh() {
    try {
      const items = array(await c.api.reviews(c.id),"reviews");
      if (c.active()) reviews.innerHTML = items.length ? items.map(reviewMarkup).join("") : empty("No student reviews yet.");
    } catch (error) {
      if (c.active()) { reviews.innerHTML = errorMarkup(error,true); reviews.querySelector("button").onclick = refresh; }
    }
  }
  const claimedPhoto = root.querySelector(".photo img");
  if (claimedPhoto && r.photoLicenseUrl) root.querySelector(".photo").insertAdjacentHTML("afterend",
    '<p class="meta">' + link(r.photoSource,"Photo source") + ' ' + link(r.photoLicenseUrl,"Photo licence") + '</p>');
  if (r.zoneStatus?.startsWith("DRAFT")) root.querySelector(".detail .panel p").insertAdjacentHTML("afterend",
    '<p class="meta">' + esc(r.zoneAssignmentMethod === "OSM_LOCALITY_PROJECT_CATCHMENT"
      ? "Draft zone from an approximate locality catchment." : "Draft zone from the supplied boundary map.") + '</p>');
  const external = root.querySelector("#external");
  const menu = root.querySelector("#menu");
  if (/^https?:\/\/\S+$/i.test(r.website || "")) {
    menu.insertAdjacentHTML("beforebegin",link(r.website,"Visit website"));
  }
  c.api.rating(c.id).then(value => {
    if (!c.active() || !value) return;
    external.textContent = rating(value);
    if (value.sourceUrl) external.insertAdjacentHTML("beforeend"," " + link(value.sourceUrl,"View rating source"));
  }).catch(error => { if (c.active() && !r.externalRating) external.innerHTML = errorMarkup(error); });
  if (/openstreetmap|\bosm\b/i.test(r.source || "")) root.querySelector(".breadcrumbs").insertAdjacentHTML("beforeend",' · <a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noopener noreferrer">© OpenStreetMap contributors</a>');
  menu.innerHTML = '<h3>Menu</h3><p class="muted">Menu photos coming soon</p>';
  c.api.menu(c.id).then(value => {
    if (c.active() && (value || r.menu)) {
      const data = value || r.menu;
      menu.innerHTML = '<h3>Menu</h3><p>' + esc(data.summary || data.source || "Menu source") + '</p>' + link(data.url || data.menuUrl,"View menu");
    }
  }).catch(error => { if (c.active()) menu.innerHTML = '<h3>Menu</h3>' + errorMarkup(error); });
  void refresh();
  const form = root.querySelector("#review");
  const file = form.elements.photo;
  const preview = root.querySelector("#photo-preview");
  const status = root.querySelector("#review-status");
  let objectUrl;
  const clear = () => { if (objectUrl) URL.revokeObjectURL(objectUrl); objectUrl = null; if (preview) preview.replaceChildren(); };
  c.cleanup(clear);
  if (file) file.onchange = () => {
    clear();
    status.replaceChildren();
    const image = file.files[0];
    if (!image) return;
    if (!["image/jpeg","image/png","image/webp"].includes(image.type) || image.size > 5 * 1024 * 1024 || !image.size) {
      status.innerHTML = errorMarkup(new Error("Choose a JPEG, PNG or WebP image smaller than 5 MB.")); file.value = ""; return;
    }
    objectUrl = URL.createObjectURL(image);
    preview.innerHTML = '<img class="review-photo" src="' + esc(objectUrl) + '" alt="Selected review photo"><div><button type="button">Remove image</button></div>';
    preview.querySelector("button").onclick = () => { file.value = ""; clear(); };
  };
  form.onsubmit = async event => {
    event.preventDefault();
    const button = form.querySelector("button.primary");
    if (button.disabled) return;
    button.disabled = true; status.textContent = "Submitting review…";
    try {
      await c.api.review(c.id,{userId:c.user,restaurantId:c.id,starRating:Number(pick(form,"stars")),comment:pick(form,"comment") || undefined},file?.files[0]);
      if (!c.active()) return;
      form.reset(); clear(); status.textContent = "Review submitted."; c.toast("Review submitted."); await refresh();
    } catch (error) { if (c.active()) status.innerHTML = errorMarkup(error); }
    finally { button.disabled = false; }
  };
}
export const foodPages = {
  home,
  explore: c => { sessionStorage.setItem("food404-results",location.hash || "#explore"); return explore(c); },
  restaurant,
};
