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
  items.forEach(r=>{const card=document.createElement("article");card.className="card";const h=document.createElement("h3");h.textContent=r.name||"Unnamed";const p=document.createElement("p");p.textContent=[r.cuisine,r.address].filter(Boolean).join(" · ");card.append(h,p);box.append(card);});
  status("search-status",`Loaded ${items.length} restaurant(s).`);
 }catch(err){status("search-status",`Restaurant search is not fully implemented yet: ${err.message}`);}
});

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
 try{
  await api(`${API}/carpools/${activeChatGroupId}/messages`,{method:"POST",body:JSON.stringify({userId,text})});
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
