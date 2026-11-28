const API = window.APP_CONFIG.API_BASE_URL;
async function api(url, options={}) {
 const response = await fetch(url,{headers:{"Content-Type":"application/json",...(options.headers||{})},...options});
 if(!response.ok) {
  let msg = `HTTP ${response.status}`;
  try { const body = await response.json(); if(body.error) msg = body.error; } catch {}
  throw new Error(msg);
 }
 return response.json();
}
function status(id,msg){document.getElementById(id).textContent=msg;}
function el(tag, className, text){const e=document.createElement(tag);if(className)e.className=className;if(text!=null)e.textContent=text;return e;}
const $=id=>document.getElementById(id);

document.getElementById("search-form").addEventListener("submit",async e=>{
 e.preventDefault();status("search-status","Searching...");
 const q=new URLSearchParams();
 if(document.getElementById("cuisine").value)q.set("cuisine",document.getElementById("cuisine").value);
 if(document.getElementById("budget").value)q.set("maxBudget",document.getElementById("budget").value);
 if(document.getElementById("rating").value)q.set("minimumRating",document.getElementById("rating").value);
 try{
  const items=await api(`${API}/restaurants?${q}`);
  const box=document.getElementById("restaurant-results");box.replaceChildren();
  if(items.length===0)box.append(el("p","","No restaurants matched. Try relaxing your filters."));
  items.forEach(r=>box.append(restaurantCard(r)));
  status("search-status",`Loaded ${items.length} restaurant(s). Exact matches first; check each card for what matched.`);
 }catch(err){status("search-status",`Restaurant search is not fully implemented yet: ${err.message}`);}
});

// ---------- Module 1: Food Discovery AI (P0) ----------
function showSearchBanner(type,html){
 const banner=$("ai-search-banner");
 banner.className="ai-banner "+(type==="ok"?"ai-ok":"ai-fallback");
 banner.replaceChildren(...(Array.isArray(html)?html:[html]));
 banner.hidden=false;
}
document.getElementById("ai-search-form").addEventListener("submit",async e=>{
 e.preventDefault();
 const text=$("ai-search-text").value;
 if(!text.trim()){showSearchBanner("fallback","Type what you feel like eating first, or use the filters manually.");return;}
 showSearchBanner("fallback","Asking AI to understand your food wish...");
 try{
  const userId=$("user-id").value||$("pref-user").value||"";
  const r=await api(`${API}/ai/interpret-search`,{method:"POST",body:JSON.stringify({text,userId})});
  if(r.ok){
   if(r.intent.cuisine)$("cuisine").value=r.intent.cuisine;
   if(r.intent.maxBudget!=null)$("budget").value=r.intent.maxBudget;
   if(r.intent.minRating!=null)$("rating").value=String(r.intent.minRating);
   const parts=[el("strong",null,"AI understood:")];
   const facts=[r.intent.cuisine,r.intent.maxBudget!=null?("under RM"+r.intent.maxBudget):null,r.intent.timeOfDay].filter(Boolean);
   parts.push(el("span",null," "+(facts.join(" · ")||"your request")));
   parts.push(el("span","ai-note","  ✓ check the filters and search"));
   showSearchBanner("ok",parts);
   suggestPreferences(text);
  }else if(r.clarificationQuestion){
   // doc §3.1: one short clarification question when essential info is missing
   showSearchBanner("fallback",r.clarificationQuestion);
  }else{
   showSearchBanner("fallback",r.message||"AI could not interpret that. Use the manual filters.");
  }
 }catch(err){
  showSearchBanner("fallback",`AI interpretation failed (${err.message}). Use the manual filters.`);
 }
});

function restaurantCard(r){
 const card=el("article","card");
 const h=el("h3",null,r.name||"Unnamed");
 const p=el("p",null,[r.cuisine,r.address].filter(Boolean).join(" · "));
 card.append(h,p);
 // Module 3: review intelligence summary button on each restaurant
 const rev=el("button","button outline","AI review summary");
 rev.addEventListener("click",()=>loadReviewSummary(r,card));
 card.append(rev);
 card.addEventListener("click",e=>{if(e.target.tagName!=="BUTTON")openDetail(r);});
 return card;
}

// ---------- Module 3: Review Intelligence (P1) ----------
async function loadReviewSummary(r,card){
 let box=card.querySelector(".review-summary");
 if(box){box.remove();return;}
 box=el("div","review-summary");
 box.append(el("p","ai-note","Summarising written reviews..."));
 card.append(box);
 try{
  const res=await api(`${API}/ai/restaurant/${encodeURIComponent(r.id||r.name)}/review-summary`);
  box.replaceChildren();
  const head=el("strong",null,res.message||"Review summary");
  box.append(head);
  if(res.ok && res.aspects && res.aspects.length){
   res.aspects.forEach(a=>{
    const line=el("p","review-aspect");
    const badge=el("span","sentiment "+(a.sentiment||""),(a.sentiment||"").toUpperCase());
    line.append(badge, el("span",null,` ${a.aspect}: ${a.finding}`));
    box.append(line);
   });
  }else if(res.ok){
   box.append(el("p","ai-note","Nothing to summarise yet — write the first review!"));
  }
 }catch(err){
  box.replaceChildren(el("p","ai-note",`Summary unavailable (${err.message}).`));
 }
}

function openDetail(r){
 $("search-detail").hidden=false;
 const body=$("restaurant-detail-body");
 body.replaceChildren();
 const title=el("h4",null,r.name||"Unnamed");
 const info=el("p",null,[r.cuisine,r.address].filter(Boolean).join(" · ")||"No details available.");
 const note=el("p","ai-note","Reviews, menus and photos are shown here by Members 2 and 3's endpoints when available.");
 // Module 4 hook: plan a trip to this restaurant
 const plan=el("button","button","Plan a trip to this restaurant");
 plan.addEventListener("click",()=>{
  $("plan-destination").value=r.name||r.cuisine||"";
  $("plan").scrollIntoView({behavior:"smooth"});
 });
 body.append(title,info,note,plan);
}
$("search-detail-close").addEventListener("click",()=>$("search-detail").hidden=true);

// ---------- Module 4: Outing Planning Assistant (P1) ----------
document.getElementById("plan-form").addEventListener("submit",async e=>{
 e.preventDefault();
 const body={
  restaurantName:$("plan-destination").value,
  destinationArea:$("plan-destination").value,
  departureDateTime:$("plan-time").value,
  userId:$("plan-user").value||$("user-id").value,
  returnNote:$("plan-return").value||null
 };
 const box=$("plan-result");
 box.replaceChildren(el("p","","Planning from verified data..."));
 try{
  const r=await api(`${API}/ai/outing-plan`,{method:"POST",body:JSON.stringify(body)});
  box.replaceChildren();
  if(r.aiResult && r.aiResult.ok){
   box.append(el("p","plan-narrative",r.aiResult.narrative));
   if(r.aiResult.unresolvedItems && r.aiResult.unresolvedItems.length){
    const ul=el("ul","plan-unresolved");
    r.aiResult.unresolvedItems.forEach(u=>ul.append(el("li",null,u)));
    box.append(el("p",null,"Still needs your decision:"),ul);
   }
  }else{
   box.append(el("p","ai-note",(r.aiResult&&r.aiResult.message)||"AI narration unavailable — see the structured sections below."));
  }
  // always show the Java-verified facts alongside any AI narrative
  const facts=el("div","plan-facts");
  facts.append(el("strong",null,"Verified details:"));
  facts.append(el("p",null,`Departure: ${r.departureDateTime}`));
  if(r.carpoolOptions && r.carpoolOptions.length){
   r.carpoolOptions.forEach(g=>facts.append(el("p",null,`Carpool option: ${g.destinationArea} · ${g.memberCount}/${g.capacity} members · departs ${g.departureDateTime} (joining requires your confirmation)`)));
  }else{
   facts.append(el("p",null,"No compatible open carpool groups right now — you can create one in the Ride-buddy section."));
  }
  const a=el("a",null,"Open Google Maps directions");
  a.href=r.transportUrl; a.target="_blank"; a.rel="noopener noreferrer";
  facts.append(a);
  box.append(facts);
 }catch(err){
  box.replaceChildren(el("p","",`Planning failed: ${err.message}`));
 }
});

// ---------- Module 5: Personal Preference Memory (P2) ----------
function prefUserId(){return $("pref-user").value||$("user-id").value;}

async function refreshPrefs(){
 const userId=prefUserId();
 if(!userId)return;
 try{
  const prefs=await api(`${API}/ai/preferences?userId=${encodeURIComponent(userId)}`);
  const box=$("pref-list");box.replaceChildren();
  if(prefs.length===0)box.append(el("p","","No saved preferences yet."));
  prefs.forEach(p=>{
   const card=el("article","card pref-card");
   card.append(el("p",null,`${p[0]}: ${p[1]}`));
   const del=el("button","button outline","Remove");
   del.addEventListener("click",async()=>{
    try{
     await api(`${API}/ai/preferences?userId=${encodeURIComponent(userId)}&key=${encodeURIComponent(p[0])}`,{method:"DELETE"});
     refreshPrefs();
    }catch(err){$("pref-status").textContent=`Could not remove: ${err.message}`;}
   });
   card.append(del);
   box.append(card);
  });
 }catch(err){/* silent: preferences optional */}
}
$("pref-user").addEventListener("change",refreshPrefs);
if(prefUserId())refreshPrefs();

document.getElementById("pref-form").addEventListener("submit",async e=>{
 e.preventDefault();
 const userId=prefUserId();
 if(!userId){$("pref-status").textContent="Enter your User ID first.";return;}
 try{
  await api(`${API}/ai/preferences`,{method:"POST",body:JSON.stringify({userId,key:$("pref-key").value,value:$("pref-value").value})});
  $("pref-status").textContent="Saved. This will pre-fill future AI searches — never override your input.";
  $("pref-value").value="";
  refreshPrefs();
 }catch(err){$("pref-status").textContent=`Could not save: ${err.message}`;}
});

// Module 5 + 1: rule-based preference suggestion from the AI search text (user approves)
async function suggestPreferences(text){
 const box=$("pref-suggest");
 try{
  const r=await api(`${API}/ai/preferences/suggest`,{method:"POST",body:JSON.stringify({text})});
  if(!r.ok)return;
  box.replaceChildren();
  box.append(el("span","ai-note","Remember this for next time? "));
  if(r.cuisine){
   const b=el("button","chip","Save cuisine: "+r.cuisine);
   b.addEventListener("click",()=>savePref("cuisine",r.cuisine,box));
   box.append(b);
  }
  if(r.maxBudget!=null){
   const b=el("button","chip","Save budget: RM"+r.maxBudget);
   b.addEventListener("click",()=>savePref("maxBudget",String(r.maxBudget),box));
   box.append(b);
  }
  box.hidden=false;
 }catch(err){/* optional feature; silent */}
}
async function savePref(key,value,box){
 const userId=prefUserId()||$("user-id").value;
 if(!userId){$("pref-status").textContent="Enter your User ID (in Preferences or Ride-buddy) to save.";return;}
 try{
  await api(`${API}/ai/preferences`,{method:"POST",body:JSON.stringify({userId,key,value})});
  box.hidden=true;
  $("pref-status").textContent="Saved. You can view or remove it in the Preferences section.";
  refreshPrefs();
 }catch(err){$("pref-status").textContent=`Could not save: ${err.message}`;}
}

// ---------- Module 6: Content Moderation (P2) — flag-only, on chat messages ----------
async function moderateText(contentType,text){
 try{
  const r=await api(`${API}/ai/moderate`,{method:"POST",body:JSON.stringify({contentType,text})});
  return r; // {ok, flagged, reasons, manualFallback, message}
 }catch(err){ return {ok:true,flagged:false,reasons:[],manualFallback:true,message:"moderation unavailable"}; }
}

// ---------- carpool (Member 4) ----------
let activeChatGroupId=null, chatPollTimer=null;

// User ID persists across reloads (localStorage)
if(localStorage.getItem("fnf_userId")) $("user-id").value=localStorage.getItem("fnf_userId");
$("user-id").addEventListener("change",()=>{
 localStorage.setItem("fnf_userId",$("user-id").value);
 refreshMyGroups();
});

// ---------- AI interpretation (Member 4, spec §4): AI proposes, user confirms ----------
function showAiBanner(type,html){ // type: ok | fallback
 const banner=$("ai-banner");
 banner.className="ai-banner "+(type==="ok"?"ai-ok":"ai-fallback");
 banner.replaceChildren(...(Array.isArray(html)?html:[html]));
 banner.hidden=false;
}
document.getElementById("ai-form").addEventListener("submit",async e=>{
 e.preventDefault();
 const text=$("ai-text").value;
 if(!text.trim()){showAiBanner("fallback","Type your trip description first, or fill the form below manually.");return;}
 showAiBanner("fallback","Asking AI to interpret your request...");
 try{
  const r=await api(`${API}/ai/interpret-carpool`,{method:"POST",body:JSON.stringify({text})});
  if(r.ok){
   if(r.destinationArea){$("destination-area").value=r.destinationArea;$("match-destination").value=r.destinationArea;}
   if(r.departureDateTime){
    $("departure-time").value=r.departureDateTime.slice(0,16);
    $("match-time").value=r.departureDateTime.slice(0,16);
   }
   if(r.preferredGroupSize)$("group-size").value=r.preferredGroupSize;
   const parts=[];
   parts.push(el("strong",null,"AI understood:"));
   const facts=[r.destinationArea,r.departureDateTime,r.preferredGroupSize?("group of "+r.preferredGroupSize):null].filter(Boolean);
   parts.push(el("span",null," "+facts.join(" · ")));
   parts.push(el("span","ai-note","  ✓ check the form below and confirm"));
   showAiBanner("ok",parts);
  }else{
   showAiBanner("fallback",r.message||"AI could not interpret that. Please fill the form manually.");
  }
 }catch(err){
  showAiBanner("fallback",`AI interpretation failed (${err.message}). Please fill the form manually.`);
 }
});

// ---------- quick time chips ----------
function nextDow(dayIndex, hour){ // next occurrence of weekday (today counts)
 const d=new Date(); const delta=(dayIndex-d.getDay()+7)%7; d.setDate(d.getDate()+delta); d.setHours(hour,0,0,0);
 const pad=n=>String(n).padStart(2,"0");
 return `${d.getFullYear()}-${pad(d.getMonth()+1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;
}
document.querySelectorAll(".chip").forEach(chip=>chip.addEventListener("click",()=>{
 const hour=19;
 let value;
 if(chip.dataset.chip==="today") value=nextDow(new Date().getDay(),hour);
 else if(chip.dataset.chip==="tomorrow"){const d=new Date();d.setDate(d.getDate()+1);d.setHours(hour,0,0,0);const pad=n=>String(n).padStart(2,"0");value=`${d.getFullYear()}-${pad(d.getMonth()+1)}-${pad(d.getDate())}T19:00`;}
 else value=nextDow(5,hour); // Friday
 $("departure-time").value=value;
 $("match-time").value=value;
}));

document.getElementById("carpool-form").addEventListener("submit",async e=>{
 e.preventDefault();status("carpool-status","Creating request...");
 const body={userId:$("user-id").value,destinationArea:$("destination-area").value,departureDateTime:$("departure-time").value,preferredGroupSize:Number($("group-size").value)};
 try{
  const r=await api(`${API}/carpools`,{method:"POST",body:JSON.stringify(body)});
  status("carpool-status",`Request created: ${r.requestId}. Your group is open for others to join.`);
  refreshMyGroups();
  // keep the match list in sync: others' groups for this destination/time
  if($("match-destination").value && $("match-time").value) runMatch();
 }catch(err){status("carpool-status",`Could not create request: ${err.message}`);}
});

// ---------- matching ----------
async function runMatch(){
 const userId=$("user-id").value;
 if(!userId){status("carpool-status","Enter your User ID above first.");return;}
 if(!$("match-destination").value||!$("match-time").value){status("carpool-status","Enter a destination and time to find matches.");return;}
 status("carpool-status","Finding compatible groups...");
 const q=new URLSearchParams({destinationArea:$("match-destination").value,departureDateTime:$("match-time").value,userId});
 try{
  const groups=await api(`${API}/carpools/matches?${q}`);
  const box=$("match-results");box.replaceChildren();
  if(groups.length===0){box.append(el("p","","No compatible open groups right now. Create a request and others can join you."));}
  groups.forEach(g=>box.append(matchCard(g,false)));
  status("carpool-status",`Found ${groups.length} compatible group(s).`);
 }catch(err){status("carpool-status",`Matching failed: ${err.message}`);}
}
document.getElementById("match-form").addEventListener("submit",e=>{e.preventDefault();runMatch();});

function timeLabel(iso){
 const d=new Date(iso);
 if(isNaN(d)) return iso;
 return d.toLocaleString(undefined,{weekday:"short",day:"numeric",month:"short",hour:"2-digit",minute:"2-digit"});
}
function minutesLabel(min){
 if(min===0) return "exactly your time";
 if(min===1) return "1 minute from your time";
 return min+" minutes from your time";
}

function matchCard(g){
 const card=el("article","card");
 const h=el("h3",null,g.destinationArea);
 const time=el("p",null,`Departs ${timeLabel(g.departureDateTime)} · ${g.memberCount}/${g.capacity} members · ${g.seatsLeft} seat${g.seatsLeft===1?"":"s"} left`);
 // explanation the blueprint requires: why this group matched
 const why=el("p","why",`${g.whyMatched} · departs ${minutesLabel(g.minutesFromQuery)}`);
 card.append(h,time,why);
 const join=el("button","button","Join group");
 join.addEventListener("click",()=>confirmInline(card,g,"join"));
 card.append(join);
 return card;
}

// inline confirm instead of native confirm()
function confirmInline(card,g,action){
 card.querySelectorAll(".confirm-row").forEach(n=>n.remove());
 const row=el("div","confirm-row");
 const question=el("span",null,action==="join"
  ?`Join ${g.destinationArea}? You arrange your own transport with the others.`
  :`Leave this group? If you are the last member, it closes permanently.`);
 const yes=el("button","button",action==="join"?"Yes, join":"Yes, leave");
 const no=el("button","button outline","Cancel");
 yes.addEventListener("click",()=>{row.remove();action==="join"?joinGroup(g):leaveGroup(g);});
 no.addEventListener("click",()=>row.remove());
 row.append(question,yes,no);
 card.append(row);
}

async function joinGroup(g){
 const userId=$("user-id").value;
 if(!userId){status("carpool-status","Enter your User ID above first.");return;}
 try{
  const updated=await api(`${API}/carpools/${g.groupId}/join`,{method:"POST",body:JSON.stringify({userId})});
  status("carpool-status",`Joined ${updated.groupId} (${updated.memberCount}/${updated.capacity} members).`);
  runMatch();
  refreshMyGroups();
 }catch(err){status("carpool-status",`Could not join: ${err.message}`);}
}

async function leaveGroup(g){
 const userId=$("user-id").value;
 if(!userId){status("carpool-status","Enter your User ID above first.");return;}
 try{
  const updated=await api(`${API}/carpools/${g.groupId}/leave`,{method:"POST",body:JSON.stringify({userId})});
  status("carpool-status", updated.status==="CLOSED" ? "You were the last member — the group is now closed." : `Left ${updated.groupId}.`);
  if(activeChatGroupId===g.groupId) closeChat();
  refreshMyGroups();
  if($("match-destination").value && $("match-time").value) runMatch();
 }catch(err){status("carpool-status",`Could not leave: ${err.message}`);}
}

function myGroupCard(g){
 const card=el("article","card");
 const h=el("h3",null,g.destinationArea);
 const time=el("p",null,`Departs ${timeLabel(g.departureDateTime)} · ${g.memberCount}/${g.capacity} members · ${g.status}`);
 card.append(h,time);
 const chat=el("button","button","Open chat");
 chat.addEventListener("click",()=>openChat(g));
 const leave=el("button","button outline","Leave group");
 leave.addEventListener("click",()=>confirmInline(card,g,"leave"));
 card.append(chat,leave);
 return card;
}

async function refreshMyGroups(){
 const userId=$("user-id").value;
 if(!userId)return;
 try{
  const groups=await api(`${API}/carpools/groups?userId=${encodeURIComponent(userId)}`);
  const box=$("my-groups");box.replaceChildren();
  if(groups.length===0)box.append(el("p","","You have no active groups yet."));
  groups.forEach(g=>box.append(myGroupCard(g)));
 }catch(err){/* my-groups is secondary; keep silent */}
}

// ---------- temporary group chat ----------
function openChat(g){
 activeChatGroupId=g.groupId;
 $("chat-title").textContent=`Group chat — ${g.destinationArea} (${g.groupId})`;
 $("chat-panel").hidden=false;
 $("chat-log").replaceChildren();
 pollChat();
 if(chatPollTimer)clearInterval(chatPollTimer);
 chatPollTimer=setInterval(pollChat,3000);
}
function closeChat(){
 activeChatGroupId=null;
 $("chat-panel").hidden=true;
 if(chatPollTimer){clearInterval(chatPollTimer);chatPollTimer=null;}
}
$("chat-close").addEventListener("click",closeChat);

async function pollChat(){
 if(!activeChatGroupId)return;
 try{
  const messages=await api(`${API}/carpools/${activeChatGroupId}/messages`);
  const log=$("chat-log");log.replaceChildren();
  if(messages.length===0)log.append(el("p","","No messages yet. Say hello!"));
  messages.forEach(m=>{
   const line=el("p","chat-line",`[${m.sentAt}] ${m.senderId}: ${m.text}`);
   log.append(line);
  });
 }catch(err){
  const log=$("chat-log");log.replaceChildren();
  log.append(el("p","",`Chat unavailable (${err.message}). If the group closed, it can no longer accept messages.`));
 }
}

$("chat-form").addEventListener("submit",async e=>{
 e.preventDefault();
 const userId=$("user-id").value;
 const text=$("chat-text").value;
 if(!activeChatGroupId||!userId||!text)return;
 // Module 6: flag-only moderation — the message still sends; flagged content is
 // marked for human review, never blocked (framework doc §3.6)
 const mod=await moderateText("message",text);
 try{
  await api(`${API}/carpools/${activeChatGroupId}/messages`,{method:"POST",body:JSON.stringify({userId,text})});
  if(mod.flagged){
   status("carpool-status",`Message sent — flagged for review (${(mod.reasons||[]).join(", ")}). No action has been taken.`);
  }
  $("chat-text").value="";
  pollChat();
 }catch(err){status("carpool-status",`Message failed: ${err.message}`);}
});

refreshMyGroups();

document.getElementById("transport-form").addEventListener("submit",async e=>{
 e.preventDefault();const origin=document.getElementById("transport-origin").value;const destination=document.getElementById("transport-destination").value;
 const q=new URLSearchParams({origin,destination});const box=document.getElementById("transport-result");box.textContent="Loading directions...";
 try{const r=await api(`${API}/transport/directions?${q}`);box.replaceChildren();const p=document.createElement("p");p.textContent=r.summary;const a=document.createElement("a");a.href=r.directionsUrl;a.target="_blank";a.rel="noopener noreferrer";a.textContent="Open Google Maps directions";box.append(p,a);}
 catch(err){box.textContent=err.message;}
});
