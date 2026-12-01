const people = { U001: "Aina", U002: "Marcus", U003: "Priya" };
export const students = Object.freeze(people);
export function malaysiaInput(date = new Date()) {
  return new Date(date.getTime() + 8 * 3600000).toISOString().slice(0, 16);
}
const later = hours => malaysiaInput(new Date(Date.now() + hours * 3600000));
const rows = [
  ["R001","Kumo Bento","Japanese","SS2",12,24,4.6,5.1,"1547592180-85f173990554"],
  ["R002","Daun & Dapur","Malay","Kerinchi",10,19,4.4,2.8,"1562565652-a0d8f0c59eb4"],
  ["R003","Sunday Kopi","Café","Bangsar",14,29,4.5,4.3,"1501339847302-ac426a4a7cbb"],
  ["R004","Saffron Corner","Indian","Brickfields",9,18,4.2,6.0,null],
  ["R005","Little Wok Table","Chinese","Taman Paramount",11,23,4.3,5.7,null],
  ["R006","Han Table","Korean","SS2",20,33,4.1,5.3,null],
  ["R007","Ember & Olive","Western","Bangsar",null,null,null,4.6,null],
  ["R008","Kumo Noodle Bar","Japanese","Taman Paramount",19,28,4.2,5.8,null],
];
const restaurants = rows.map(([restaurantId,name,cuisine,destinationArea,minPrice,maxPrice,value,distanceKm,image]) => ({
  restaurantId,name,cuisine,destinationArea,address:destinationArea + ", Klang Valley (fictional listing)",
  minPrice,maxPrice,distanceKm, externalRating: value ? { source:"Demo rating", value } : null,
  photoUrl: image ? "https://images.unsplash.com/photo-" + image + "?auto=format&fit=crop&w=900&q=80" : null,
}));
const reviews = {R001:[{reviewId:"sample",userId:"U002",displayName:"Marcus",starRating:5,comment:"The lunch set was a good deal.",createdAt:"2026-11-25T12:00:00+08:00"}]};
const groups = [{groupId:"G001",origin:"University of Malaya",destinationArea:"SS2",departureDateTime:later(25),preferredGroupSize:4,members:["U002"],messages:[],status:"Open"},{groupId:"G002",origin:"University of Malaya",destinationArea:"Bangsar",departureDateTime:later(48),preferredGroupSize:3,members:["U003"],messages:[],status:"Open"}];
const byRestaurant = id => {
  const record = restaurants.find(row => row.restaurantId === id);
  if (!record) throw new Error("Restaurant unavailable.");
  return record;
};
const byGroup = id => {
  const group = groups.find(row => row.groupId === id);
  if (!group) throw new Error("Group unavailable. Demo groups reset when the page reloads.");
  return group;
};
const summary = group => {
  const { messages, members, ...fields } = group;
  return { ...fields, members: members.map(userId => ({userId,displayName:people[userId]})), currentMemberCount:members.length,
    status: group.status === "Closed" ? "Closed" : members.length === group.preferredGroupSize ? "Full" : "Open" };
};
const requireMember = (group, user) => {
  if (group.status === "Closed" || !group.members.includes(user)) throw new Error("Chat is available to current members of open groups.");
};
const minutes = (a,b) => Math.abs(Date.parse(a + "+08:00") - Date.parse(b + "+08:00")) / 60000;
const dateNow = () => new Date().toISOString();
const id = () => crypto.randomUUID?.() || String(Date.now()) + Math.random();
const listReviews = restaurantId => reviews[restaurantId] || [];
export const demo = {
  async list() { return restaurants; },
  async search({keyword,radiusKm,cuisines,maxBudget,minimumRating}) {
    const eligible = restaurants.filter(r => r.distanceKm <= radiusKm && (!keyword || [r.name,r.cuisine,r.destinationArea].join(" ").toLowerCase().includes(keyword.toLowerCase())));
    return eligible.flatMap(r => {
      const failures = [];
      if (cuisines.length && !cuisines.includes(r.cuisine)) failures.push("Cuisine differs from your filter");
      if (maxBudget != null && (r.maxPrice == null || r.maxPrice > maxBudget)) failures.push(r.maxPrice == null ? "Price unavailable" : "Price range extends to RM" + r.maxPrice);
      if (minimumRating != null && (r.externalRating?.value == null || r.externalRating.value < minimumRating)) failures.push(r.externalRating ? "Rating is below your minimum" : "Rating unavailable");
      if (!failures.length) return [{...r,matchStatus:"exact"}];
      const close = failures.length === 1 && ((failures[0].startsWith("Price range") && r.maxPrice <= maxBudget + 5) || (failures[0].startsWith("Rating is below") && r.externalRating.value >= minimumRating - .3));
      return [{...r,matchStatus:close ? "close" : "alternative",matchExplanation:failures.join(". ") + "."}];
    });
  },
  async restaurant(id) { return byRestaurant(id); },
  async rating(id) { return byRestaurant(id).externalRating; },
  async menu() { return null; },
  async reviews(id) { return listReviews(id); },
  async review(restaurantId,data,photo) {
    byRestaurant(restaurantId);
    if (!Number.isInteger(data.starRating) || data.starRating < 1 || data.starRating > 5) throw new Error("Choose a star rating between 1 and 5.");
    const review = {...data,reviewId:id(),displayName:people[data.userId],createdAt:dateNow(),photoUrl:photo ? URL.createObjectURL(photo) : null};
    reviews[restaurantId] = [review, ...listReviews(restaurantId)];
    return review;
  },
  async groups({destinationArea,departureDateTime,userId} = {}) {
    return groups.filter(g => g.status !== "Closed" && (!destinationArea || g.destinationArea.toLowerCase() === destinationArea.trim().toLowerCase())
      && (!departureDateTime || minutes(g.departureDateTime,departureDateTime) <= 30)
      && (!departureDateTime || g.members.includes(userId) || g.members.length < g.preferredGroupSize))
      .map(g => ({...summary(g),compatibilityExplanation:departureDateTime ? "Departure is within 30 minutes of your requested time." : null}));
  },
  async group(id) { return summary(byGroup(id)); },
  async create(data) {
    const group = {...data,groupId:id(),origin:"University of Malaya",members:[data.userId],messages:[],status:"Open"};
    groups.unshift(group);
    return summary(group);
  },
  async join(id,userId) {
    const g = byGroup(id);
    if (g.members.includes(userId)) return summary(g);
    if (g.status === "Closed" || g.members.length >= g.preferredGroupSize) throw new Error("This group is full or closed.");
    g.members.push(userId);
    return summary(g);
  },
  async leave(id,userId) {
    const g = byGroup(id);
    requireMember(g,userId);
    g.members = g.members.filter(member => member !== userId);
    if (!g.members.length) g.status = "Closed";
    return summary(g);
  },
  async messages(id,userId) { const g = byGroup(id); requireMember(g,userId); return [...g.messages]; },
  async message(id,userId,message) {
    const g = byGroup(id); requireMember(g,userId);
    g.messages.push({messageId:crypto.randomUUID?.() || String(Date.now()),userId,displayName:people[userId],message,createdAt:dateNow()});
  },
  async interpret(text) {
    const area = ["SS2","Bangsar","Brickfields","Kerinchi","Taman Paramount"].find(item => text.toLowerCase().includes(item.toLowerCase()));
    if (!area) throw new Error("The demo assistant could not identify an area. Enter your request manually.");
    const time = text.match(/\b(1[0-2]|[1-9])(?::([0-5]\d))?\s*(am|pm)\b/i);
    const date = /\btomorrow\b/i.test(text) ? later(24).slice(0,10) : /\btoday\b/i.test(text) ? later(0).slice(0,10) : "";
    const hour = time ? String(Number(time[1]) % 12 + (time[3].toLowerCase() === "pm" ? 12 : 0)).padStart(2,"0") : "";
    const companions = text.match(/\b(one|two|three|four|five|[1-5])\s+other\b/i);
    const size = companions ? ({one:1,two:2,three:3,four:4,five:5}[companions[1].toLowerCase()] || Number(companions[1])) + 1 : null;
    return {destinationArea:area,departureDateTime:date && time ? date + "T" + hour + ":" + (time[2] || "00") : "",preferredGroupSize:size};
  },
  async transit({destination}) {
    if (!/ss2|bangsar/i.test(destination)) return {summary:"Detailed transit guidance is unavailable for this destination.",steps:[]};
    return {summary:"Illustrative itinerary for the demo. Check Google Maps before travelling.",steps:[
      {mode:"walk",instruction:"Walk to a nearby boarding point."},
      {mode:"bus",instruction:"Take the suggested service shown in your map app."},
      {mode:"walk",instruction:"Walk from your final stop to your destination."},
    ]};
  },
};
