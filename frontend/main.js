import { api,settings } from "./api.js";
import { foodPages } from "./food.js";
import { travelPages } from "./travel.js";
import { esc,icon,errorMarkup,imageFallback } from "./ui.js";

const main = document.getElementById("content");
const navigation = document.getElementById("navigation");
const student = document.getElementById("student");
const opener = document.getElementById("open-nav");
const toggle = document.getElementById("toggle-nav");
const sidebar = document.getElementById("sidebar");
const backdrop = document.getElementById("backdrop");
const dialog = document.getElementById("confirm");
const demoMode = settings.mode === "demo";
const mobile = matchMedia("(max-width:800px)");
const destinations = [["home","Home","home"],["explore","Explore Food","food"],["rides","Ride Buddies","ride"],["transit","Public Transport","transit"]];
let current, dispose, toastTimer, previousScroll = 0;
const savedUser = localStorage.getItem("food404-student");
if (["U001","U002","U003"].includes(savedUser)) student.value = savedUser;
if (!demoMode) document.querySelector(".identity").hidden = true;
student.addEventListener("change", () => { localStorage.setItem("food404-student",student.value); render(); });
function setDrawer(open,restore = true) {
  document.body.classList.toggle("drawer",open);
  opener.setAttribute("aria-expanded",String(open));
  backdrop.hidden = !open;
  main.inert = open;
  opener.inert = open;
  if (open) document.getElementById("close-nav").focus();
  else if (restore && mobile.matches) opener.focus();
}
opener.onclick = () => setDrawer(true);
backdrop.onclick = document.getElementById("close-nav").onclick = () => setDrawer(false);
mobile.addEventListener("change", () => setDrawer(false,false));
document.addEventListener("keydown",event => {
  if (!document.body.classList.contains("drawer")) return;
  if (event.key === "Escape") setDrawer(false);
  if (event.key !== "Tab") return;
  const focusables = [...sidebar.querySelectorAll("a,button,select")].filter(el => el.getClientRects().length);
  const edge = event.shiftKey ? focusables[0] : focusables.at(-1);
  if (document.activeElement === edge) { event.preventDefault(); (event.shiftKey ? focusables.at(-1) : focusables[0]).focus(); }
});
function collapse(value) {
  document.body.classList.toggle("collapsed",value);
  toggle.setAttribute("aria-expanded",String(!value));
  toggle.setAttribute("aria-label",value ? "Expand navigation" : "Collapse navigation");
  toggle.textContent = value ? "›" : "‹";
}
collapse(localStorage.getItem("food404-collapsed") === "yes");
toggle.onclick = () => { const value = !document.body.classList.contains("collapsed"); collapse(value); localStorage.setItem("food404-collapsed",value ? "yes" : "no"); };
function toast(text) {
  const element = document.getElementById("toast");
  element.textContent = text;
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => { element.textContent = ""; },3500);
}
function confirmation() {
  dialog.setAttribute("aria-labelledby","confirm-title");
  dialog.returnValue = "";
  dialog.showModal();
  return new Promise(resolve => dialog.addEventListener("close",() => resolve(dialog.returnValue === "join"),{once:true}));
}
function readRoute() {
  const [path,search=""] = location.hash.slice(1).split("?");
  const [name,id=""] = path.split("/");
  let identifier;
  try { identifier = decodeURIComponent(id); } catch { identifier = ""; }
  return { name:name || "home", id:identifier, params:new URLSearchParams(search) };
}
function render() {
  setDrawer(false,false);
  if (current?.name === "explore") previousScroll = scrollY;
  const prior = current;
  current = readRoute();
  dispose?.();
  const route = current;
  const active = () => current === route;
  const routePage = { restaurant:"explore", group:"rides" }[route.name] || route.name;
  navigation.innerHTML = destinations.map(([key,label,graphic]) => '<a title="' + label + '" aria-label="' + label + '" href="#' + key + '"' + (key === routePage ? ' aria-current="page"' : "") + '>' + icon(graphic) + '<span>' + label + '</span></a>').join("");
  const top = '<div class="topline"><span class="meta">University of Malaya · Off-campus discovery</span>' + (demoMode ? '<span class="badge" title="Fictional restaurants and temporary demo activity">Demo mode</span>' : "") + '</div>';
  const markup = html => { if (active()) { main.innerHTML = top + '<div id="page">' + html + '</div>'; imageFallback(main); } };
  const context = {
    ...route, api, demoMode, user:demoMode ? student.value : settings.prototypeUser, active, toast, confirmation, markup,
    root:() => document.getElementById("page"),
    retry:render,
    restore: route.name === "explore" && prior?.name === "restaurant" ? previousScroll : 0,
    cleanup: handler => { dispose = handler; },
  };
  dispose = null;
  window.scrollTo(0,0);
  document.title = (destinations.find(item => item[0] === routePage)?.[1] || "Page unavailable") + " · 404 Food Not Found";
  const page = {...foodPages,...travelPages}[route.name];
  if (!page || !Object.hasOwn({...foodPages,...travelPages},route.name)) { markup('<h1>Page unavailable</h1><a href="#home">Return home</a>'); return; }
  Promise.resolve().then(() => page(context)).then(() => {
    if (active() && context.restore) window.scrollTo(0,context.restore);
  }).catch(error => {
    if (!active()) return;
    markup(errorMarkup(error,true));
    main.querySelector("[data-retry]").onclick = render;
  });
}
document.querySelector(".skip").onclick = event => { event.preventDefault(); main.focus(); };
navigation.addEventListener("click",event => { if (event.target.closest("a")) { setDrawer(false,false); main.focus({preventScroll:true}); } });
window.addEventListener("hashchange",render);
window.addEventListener("pagehide",() => dispose?.());
window.addEventListener("pageshow",event => { if (event.persisted) render(); });
render();
