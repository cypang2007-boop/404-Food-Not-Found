import { canUploadPhoto } from "./api.js";
import { esc,icon,href,link,array,pick,empty,loading,errorMarkup,dateLabel,photo,title } from "./ui.js";

const cuisineList = ["Japanese","Chinese","Malay","Indian","Western","Café","Korean","Italian"];
const exploreLink = fields => "#explore?" + new URLSearchParams(fields);
const idFor = r => r.restaurantId || r.id;
const price = r => r.priceRange || (r.maxPrice == null ? "Price unavailable" : r.minPrice == null ? "Up to RM" + r.maxPrice : "RM" + r.minPrice + "–" + r.maxPrice);
const rating = value => value?.value != null || value?.rating != null ? (value.source || value.provider || "External rating") + " · " + (value.value ?? value.rating) + "/5" + (value.count == null ? "" : " (" + value.count + ")") : "External rating unavailable";
const matchLabels = {exact:"Exact match",close:"Close match",alternative:"Alternative"};
function card(r,c) {
  return '<a class="card" href="' + href("restaurant",idFor(r)) + '">' + photo(r,c.demoMode) + '<div class="card-body"><h3>' + esc(r.name || "Restaurant") + '</h3><p class="meta">' + esc([r.cuisine,r.destinationArea || r.address].filter(Boolean).join(" · ")) + '</p><p class="facts"><span>' + esc(price(r)) + '</span><span>' + esc(rating(r.externalRating)) + '</span></p>' + (r.distanceKm != null ? '<p class="meta">' + esc(r.distanceKm) + ' km from UM</p>' : '') + (matchLabels[r.matchStatus] ? '<span class="badge">' + matchLabels[r.matchStatus] + '</span>' : '') + (r.matchExplanation ? '<p class="meta">' + esc(r.matchExplanation) + '</p>' : '') + '<p class="meta">View restaurant ' + icon("arrow") + '</p></div></a>';
}
const grid = (items,c) => '<div class="grid">' + items.map(item => card(item,c)).join("") + '</div>';
const suggestions = [
  ["Japanese food under RM25",{cuisine:"Japanese",budget:25}],
  ["Affordable lunch",{budget:20}],
  ["Cafés",{cuisine:"Café"}],
  ["Rated 4.0 and above",{rating:4}],
];
async function home(c) {
  const shell = items => '<div class="hero">' + icon("sparkle") + title("What are you craving?","Discover great food beyond campus. Find someone to go with.") + '<form id="home-search"><label>Search by name, cuisine, or area<input name="keyword" placeholder="Try Japanese or SS2"></label><button class="primary">Search ' + icon("arrow") + '</button></form><div class="chips">' + suggestions.map(([label,fields]) => '<a class="chip" href="' + esc(exploreLink(fields)) + '">' + esc(label) + '</a>').join("") + '</div></div><section><h2>Explore by cuisine</h2><div class="category-row">' + cuisineList.map(item => '<a class="chip" href="' + esc(exploreLink({cuisine:item})) + '">' + icon("food") + esc(item) + '</a>').join("") + '</div></section><section><div class="section-head"><h2>Discover restaurants</h2><a href="#explore">Explore all</a></div>' + items + '</section><section><h2>Plan the trip</h2><div class="two"><a href="#rides" class="panel button">' + icon("ride") + ' Find Ride Buddies</a><a href="#transit" class="panel button">' + icon("transit") + ' Plan Public Transport</a></div></section>';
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
    const items = array(await c.api.list(),"restaurants");
    show(items.length ? grid(items.slice(0,3),c) : empty("No restaurants are available yet."));
  } catch (error) { show(errorMarkup(error,true)); }
}
const filters = params => ({
  keyword:(params.get("keyword") || "").trim(),
  origin:"UM",
  radiusKm: Math.max(1,Math.min(10,Number(params.get("radius")) || 10)),
  cuisines: cuisineList.includes(params.get("cuisine")) ? [params.get("cuisine")] : [],
  maxBudget: params.get("budget") && Number.isFinite(Number(params.get("budget"))) ? Math.max(0,Number(params.get("budget"))) : null,
  minimumRating: params.get("rating") && Number.isFinite(Number(params.get("rating"))) ? Math.max(0,Math.min(5,Number(params.get("rating")))) : null,
  excludeUmCampus:true,
});
async function explore(c) {
  const f = filters(c.params);
  const chips = [f.keyword && "“" + f.keyword + "”",...f.cuisines,f.maxBudget != null && "Up to RM" + f.maxBudget,f.minimumRating != null && f.minimumRating + "+ stars",f.radiusKm + " km from UM"].filter(Boolean);
  const shell = results => title("Explore food.","Find off-campus restaurants within 10 km of the University of Malaya.") +
  '<form id="filters" class="filters panel"><label>Search<input name="keyword" value="' + esc(f.keyword) + '" placeholder="Name, cuisine, or area"></label><label>Cuisine<select name="cuisine"><option value="">Any cuisine</option>' + cuisineList.map(item => '<option' + (item === f.cuisines[0] ? ' selected' : '') + '>' + esc(item) + '</option>').join("") + '</select></label><label>Max budget (RM)<input name="budget" type="number" min="0" step="0.5" value="' + esc(f.maxBudget) + '"></label><label>Minimum rating<input name="rating" type="number" min="0" max="5" step="0.1" value="' + esc(f.minimumRating) + '"></label><label>Radius (km)<input name="radius" type="number" min="1" max="10" value="' + f.radiusKm + '"></label><div class="actions"><button class="primary">Apply filters</button><a class="button" href="#explore">Reset filters</a></div></form><section><div class="chips" aria-label="Active filters">' + chips.map(item => '<span class="badge">' + esc(item) + '</span>').join("") + '</div></section><div id="results">' + results + '</div>';
  const show = result => {
    c.markup(shell(result));
    if (!c.active()) return;
    c.root().querySelector("form").onsubmit = event => {
      event.preventDefault();
      const next = exploreLink(Object.fromEntries([...new FormData(event.currentTarget)].filter(([,value]) => value)));
      if (location.hash === next) c.retry();
      else location.hash = next;
    };
    c.root().querySelector("[data-retry]")?.addEventListener("click",c.retry);
  };
  show(loading);
  try {
    const result = await c.api.search(f);
    const normalized = Array.isArray(result) || Array.isArray(result?.restaurants)
      ? array(result,"restaurants")
      : [["exact","exactMatches"],["close","closeMatches"],["alternative","alternatives"]].flatMap(([status,key]) => array(result?.[key]).map(r => ({...r,matchStatus:status})));
    const blocks = [["exact","Matches all requirements"],["close","Close matches"],["alternative","Alternatives"],["","Other results"]].map(([status,label]) => {
      const items = normalized.filter(item => status ? item.matchStatus === status : !Object.hasOwn(matchLabels,item.matchStatus));
      return items.length ? "<section><h2>" + label + "</h2>" + grid(items,c) + "</section>" : "";
    });
    show(blocks.some(Boolean) ? blocks.join("") : empty("No suitable restaurants were found. Try changing your filters."));
  } catch (error) { show(errorMarkup(error,true)); }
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
  const area = r.destinationArea || "";
  const transport = r.address ? [r.name,r.address].filter(Boolean).join(", ") : r.name;
  const back = sessionStorage.getItem("food404-results") || "#explore";
  const backHref = /^#explore(?:\?|$)/.test(back) ? back : "#explore";
  c.markup('<p class="breadcrumbs"><a href="' + esc(backHref) + '">Explore food</a> / ' + esc(r.name) + '</p>' + title(r.name || "Restaurant",r.address || "Address unavailable") + '<div class="detail"><div class="stack">' + photo(r,c.demoMode) + '<div class="panel"><h2>Restaurant details</h2><p>' + esc([r.cuisine || "Cuisine unavailable",price(r),r.distanceKm != null ? r.distanceKm + " km from UM" : "Distance unavailable"].join(" · ")) + '</p><p>' + esc(Array.isArray(r.openingHours) ? r.openingHours.join(" · ") : r.openingHours || "Hours unavailable") + '</p>' + link(r.mapUrl,"Open restaurant map") + '<div id="menu"></div></div><div class="panel"><h2>External rating</h2><div id="external" aria-live="polite">' + esc(rating(r.externalRating)) + '</div></div><section class="stack"><h2>Student reviews</h2>' + (!c.demoMode ? '<div><button id="review-summary-button" type="button">Summarize student reviews</button><div id="review-summary-output" aria-live="polite"></div></div>' : '') + '<form id="review" class="panel stack"><fieldset class="stars"><legend>Star rating (required)</legend>' + [1,2,3,4,5].map(num => '<label><input type="radio" name="stars" value="' + num + '" required>' + num + '★</label>').join("") + '</fieldset><label>Comment (optional)<textarea name="comment" maxlength="2000" rows="3"></textarea></label>' + (canUploadPhoto ? '<label>Photo (optional, JPEG, PNG or WebP, up to 5 MB)<input name="photo" type="file" accept="image/jpeg,image/png,image/webp"></label><div id="photo-preview"></div>' : '<p class="meta">Photo uploading is awaiting the live review contract.</p>') + '<div class="actions"><button class="primary">Submit review</button></div><div id="review-status" aria-live="polite"></div></form><div class="stack" id="reviews">' + loading + '</div></section></div><aside class="panel"><h2>Plan your trip</h2><p class="muted">Find other students going your way or check your transit options.</p><div class="stack"><a class="button primary" href="#rides?' + esc(new URLSearchParams({area})) + '">Find Ride Buddies</a><a class="button" href="#transit?' + esc(new URLSearchParams({destination:transport || ""})) + '">View Public Transport</a></div></aside></div>');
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
  const external = root.querySelector("#external");
  const menu = root.querySelector("#menu");
  c.api.rating(c.id).then(value => {
    if (!c.active() || !value) return;
    external.textContent = rating(value);
    if (value.sourceUrl) external.insertAdjacentHTML("beforeend"," " + link(value.sourceUrl,"View rating source"));
  }).catch(error => { if (c.active() && !r.externalRating) external.innerHTML = errorMarkup(error); });
  if (/openstreetmap|\bosm\b/i.test(r.source || "")) root.querySelector(".breadcrumbs").insertAdjacentHTML("beforeend",' · <a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noopener noreferrer">© OpenStreetMap contributors</a>');
  menu.innerHTML = '<h3>Menu</h3><p class="muted">Menu unavailable.</p>';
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
