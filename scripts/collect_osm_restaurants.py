# Starter outline only. Configure verified UM coordinates and campus polygon before use.
# This script is intentionally not an automated campus-boundary exclusion tool.
# Install no extra packages: it uses Python standard library.
import csv, json, math, urllib.parse, urllib.request
from pathlib import Path

UM_LAT = 3.1200  # TODO replace with team-verified UM reference coordinate
UM_LON = 101.6500
RADIUS_M = 10000
URL = "https://overpass-api.de/api/interpreter"
OUT = Path(__file__).resolve().parents[1] / "data" / "restaurants_osm.csv"

def haversine(lat1, lon1, lat2, lon2):
    r=6371000
    p1,p2=math.radians(lat1),math.radians(lat2)
    dp=math.radians(lat2-lat1); dl=math.radians(lon2-lon1)
    a=math.sin(dp/2)**2+math.cos(p1)*math.cos(p2)*math.sin(dl/2)**2
    return 2*r*math.asin(math.sqrt(a))

query=f'''
[out:json][timeout:60];
(
 node["amenity"~"^(restaurant|fast_food|cafe|food_court)$"](around:{RADIUS_M},{UM_LAT},{UM_LON});
 way["amenity"~"^(restaurant|fast_food|cafe|food_court)$"](around:{RADIUS_M},{UM_LAT},{UM_LON});
 relation["amenity"~"^(restaurant|fast_food|cafe|food_court)$"](around:{RADIUS_M},{UM_LAT},{UM_LON});
);
out center tags;
'''
req=urllib.request.Request(URL,data=urllib.parse.urlencode({"data":query}).encode(),
 headers={"User-Agent":"404-Food-Not-Found-Student-Project/1.0"})
with urllib.request.urlopen(req,timeout=90) as response:
    data=json.loads(response.read().decode())

rows=[]; seen=set()
for el in data.get("elements",[]):
    tags=el.get("tags",{}); name=tags.get("name","").strip()
    centre=el if el["type"]=="node" else el.get("center",{})
    lat,lon=centre.get("lat"),centre.get("lon")
    if not name or lat is None or lon is None: continue
    if haversine(UM_LAT,UM_LON,lat,lon)>RADIUS_M: continue
    source_id=f'{el["type"]}/{el["id"]}'
    if source_id in seen: continue
    seen.add(source_id)
    rows.append({"osm_type":el["type"],"osm_id":el["id"],"local_id":f'OSM-{el["type"]}-{el["id"]}',
      "name":name,"cuisine":tags.get("cuisine",""),"latitude":lat,"longitude":lon,
      "address":tags.get("addr:street",""),"source":"OpenStreetMap"})

OUT.parent.mkdir(exist_ok=True)
fields=["osm_type","osm_id","local_id","name","cuisine","latitude","longitude","address","source"]
with OUT.open("w",newline="",encoding="utf-8") as f:
    writer=csv.DictWriter(f,fieldnames=fields); writer.writeheader(); writer.writerows(rows)
print(f"Wrote {len(rows)} records to {OUT}")
print("IMPORTANT: implement verified UM campus polygon exclusion before using as final dataset.")
print("Respect OSM attribution, ODbL and Overpass usage policies.")
