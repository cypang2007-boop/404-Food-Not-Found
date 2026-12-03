import { localCatalog } from "./restaurant-catalog.js";

const people = { U001: "Aina", U002: "Marcus", U003: "Priya" };
export const students = Object.freeze(people);
export function malaysiaInput(date = new Date()) {
  return new Date(date.getTime() + 8 * 3600000).toISOString().slice(0, 16);
}
const later = hours => malaysiaInput(new Date(Date.now() + hours * 3600000));
const reviews = Object.create(null);
const groups = [{groupId:"G001",origin:"University of Malaya",destinationArea:"SS2",departureDateTime:later(25),preferredGroupSize:4,members:["U002"],messages:[],status:"Open"},{groupId:"G002",origin:"University of Malaya",destinationArea:"Bangsar",departureDateTime:later(48),preferredGroupSize:3,members:["U003"],messages:[],status:"Open"}];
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
  ...localCatalog,
  async rating() { return null; },
  async menu() { return null; },
  async reviews(id) { return listReviews(id); },
  async review(restaurantId,data,photo) {
    await localCatalog.restaurant(restaurantId);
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
