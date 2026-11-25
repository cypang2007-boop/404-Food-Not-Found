const API = window.APP_CONFIG.API_BASE_URL;
async function api(url, options={}) {
 const response = await fetch(url,{headers:{"Content-Type":"application/json",...(options.headers||{})},...options});
 if(!response.ok) throw new Error(await response.text() || `HTTP ${response.status}`);
 return response.json();
}
function status(id,msg){document.getElementById(id).textContent=msg;}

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

document.getElementById("carpool-form").addEventListener("submit",async e=>{
 e.preventDefault();status("carpool-status","Creating request...");
 const body={userId:document.getElementById("user-id").value,destinationArea:document.getElementById("destination-area").value,departureDateTime:document.getElementById("departure-time").value,preferredGroupSize:Number(document.getElementById("group-size").value)};
 try{const r=await api(`${API}/carpools`,{method:"POST",body:JSON.stringify(body)});status("carpool-status",`Request created: ${r.requestId||"success"}`);}
 catch(err){status("carpool-status",`Could not create request: ${err.message}`);}
});

document.getElementById("transport-form").addEventListener("submit",async e=>{
 e.preventDefault();const origin=document.getElementById("transport-origin").value;const destination=document.getElementById("transport-destination").value;
 const q=new URLSearchParams({origin,destination});const box=document.getElementById("transport-result");box.textContent="Loading directions...";
 try{const r=await api(`${API}/transport/directions?${q}`);box.replaceChildren();const p=document.createElement("p");p.textContent=r.summary;const a=document.createElement("a");a.href=r.directionsUrl;a.target="_blank";a.rel="noopener noreferrer";a.textContent="Open Google Maps directions";box.append(p,a);}
 catch(err){box.textContent=err.message;}
});
