# Phase 3d zone candidates (OSM export, 30 Nov 2026)

**Status:** preparation input for Phase 3d. Not approved zones. Every outlet is still `Z99` until `APPROVE 3d PRODUCTION`.
**Source:** Overpass Turbo export `zone_candidates_osm.geojson` (852 features: place names, admin_level 8–10 boundaries, suburb/quarter/neighbourhood areas, named residential areas within 5 km of G01–G07). © OpenStreetMap contributors, ODbL.
**Counts:** outlets from `data/restaurants.txt` (2,248), point-in-polygon, computed by Claude 30 Nov. Map: `coverage_map.html` (layers "OSM boundaries …" and "Area names, no boundary").
**Owner of the boundary decisions:** team lead (agreed 30 Nov). ILMUCode converts the final polygons into `destination_zones.txt` in the 3d dry run.

## 1. Headline

| | Outlets | Meaning |
|---|---|---|
| Inside an existing OSM boundary (admin_level 10 section, suburb or quarter) | **908** | Mostly the **Petaling Jaya side**: the SS / Seksyen / PJS / PJU sections, TTDI and Mont Kiara already have exact OSM boundaries. No drawing needed; pick and merge |
| Not inside any such boundary | **1,340** | Mostly the **Kuala Lumpur side**: Bangsar, Pantai Dalam / Kerinchi, Bukit Damansara, Kuchai Lama / Taman Desa / Seputeh, Brickfields and the KL city edge. OSM has **names only** there, so the team lead must draw these boundaries |

Wider OSM areas (`admin_level 8`) also present: Brickfields (75 outlets), Petaling Jaya Selatan (50 outlets). These are too coarse to use as zones directly.

## 2. Ready-made OSM boundaries with ≥ 15 outlets (24)

Each can stand alone as a zone, or be merged with neighbours. Suburb polygons overlap the sections inside them (e.g. the "SS 2" suburb and the "SS 2" section), so do not count both.

| Name | OSM id | Level | Outlets inside | Area km² |
|---|---|---|---|---|
| Taman Tun Dr Ismail | `relation/19352497` | suburb | 139 | 2.73 |
| PJU 6 | `relation/17135864` | admin10 | 72 | 6.01 |
| SS 2 | `relation/17079036` | suburb | 69 | 1.86 |
| SS 2 | `relation/17101075` | admin10 | 69 | 2.03 |
| Mont Kiara | `relation/19353803` | suburb | 63 | 1.55 |
| PJ State | `relation/17066097` | suburb | 61 | 0.65 |
| Damansara Utama | `relation/17133456` | suburb | 56 | 1.06 |
| SS 21 | `relation/17133500` | admin10 | 56 | 1.03 |
| Seksyen 52 | `relation/17072867` | admin10 | 46 | 0.91 |
| Seksyen 17 | `relation/17086552` | admin10 | 41 | 1.31 |
| PJU 1 | `relation/17136990` | admin10 | 41 | 1.03 |
| Kelana Jaya | `relation/17049462` | suburb | 40 | 4.83 |
| PJ Old Town | `relation/17060986` | suburb | 34 | 1.59 |
| Seksyen 13 | `relation/17052568` | admin10 | 31 | 0.96 |
| SS 6 | `relation/17046669` | admin10 | 29 | 0.59 |
| Seksyen 14 | `relation/17073694` | admin10 | 28 | 1.33 |
| Seksyen 1 | `relation/17061010` | admin10 | 25 | 0.49 |
| Seksyen 20 | `relation/17078184` | admin10 | 24 | 0.47 |
| Seksyen 8 | `relation/17065397` | admin10 | 21 | 0.42 |
| PJS 3 | `relation/16901854` | admin10 | 19 | 1.2 |
| Damansara Jaya | `relation/12922614` | suburb | 18 | 1.18 |
| Sungai Way | `relation/17045719` | suburb | 18 | 1.83 |
| SS 22 | `relation/17131623` | admin10 | 18 | 0.96 |
| SS 9A | `relation/17045721` | admin10 | 15 | 0.51 |

## 3. OSM boundaries with < 15 outlets (45)

Merge each with a neighbour, or leave its outlets in a larger zone. Sections with 0 outlets can be ignored.

| Name | OSM id | Level | Outlets inside | Area km² |
|---|---|---|---|---|
| PJS 2 | `relation/16999240` | admin10 | 14 | 1.45 |
| Seksyen 21 | `relation/17079035` | admin10 | 14 | 0.55 |
| Seksyen 11 | `relation/17075600` | admin10 | 13 | 0.41 |
| Seksyen 19 | `relation/17100422` | admin10 | 13 | 0.87 |
| SS 20 | `relation/17132086` | admin10 | 13 | 0.55 |
| PJS 1 | `relation/17005186` | admin10 | 11 | 0.98 |
| SS 3 | `relation/17051416` | admin10 | 11 | 1.56 |
| Seksyen 5 | `relation/17056748` | admin10 | 9 | 2.32 |
| SS 24 | `relation/17128675` | admin10 | 7 | 0.44 |
| PJS 5 | `relation/12011799` | admin10 | 6 | 0.99 |
| SS 5 | `relation/17049041` | admin10 | 6 | 1.08 |
| Seksyen 10 | `relation/17077548` | admin10 | 6 | 0.44 |
| PJU 3 | `relation/17144671` | admin10 | 6 | 4.97 |
| Seksyen 4 | `relation/17060987` | admin10 | 4 | 0.51 |
| Seksyen 2 | `relation/17061003` | admin10 | 4 | 0.25 |
| Seksyen 51A | `relation/17069650` | admin10 | 4 | 1.72 |
| SS 26 | `relation/17133800` | admin10 | 4 | 0.43 |
| SS 4 | `relation/17049280` | admin10 | 3 | 1.0 |
| SS 1 | `relation/17051666` | admin10 | 3 | 1.22 |
| Seksyen 7 | `relation/17066095` | admin10 | 3 | 0.3 |
| SS 7 | `relation/17041292` | admin10 | 2 | 2.17 |
| SS 8 | `relation/17044520` | admin10 | 2 | 0.86 |
| Seksyen 6 | `relation/17065056` | admin10 | 2 | 0.52 |
| SS 25 | `relation/17126963` | admin10 | 2 | 0.5 |
| SS 23 | `relation/17129962` | admin10 | 2 | 0.63 |
| Seksyen 18 | `relation/17040402` | admin10 | 1 | 0.36 |
| Seksyen 3 | `relation/17060996` | admin10 | 1 | 0.39 |
| SS 9 | `relation/17065212` | admin10 | 1 | 0.17 |
| Seksyen 51 | `relation/17065287` | admin10 | 1 | 1.6 |
| Seksyen 12 | `relation/17075384` | admin10 | 1 | 0.78 |
| Seksyen 9 | `relation/17077663` | admin10 | 1 | 0.21 |
| Seksyen 16 | `relation/17081725` | admin10 | 1 | 0.93 |
| Zon Perindustrian Seksyen 51 | `relation/17217712` | quarter | 1 | 1.47 |
| Taman Mayang | `relation/12922381` | quarter | 0 | 0.3 |
| SS 10 | `relation/16888022` | admin10 | 0 | 0.67 |
| PJS 6 | `relation/16892888` | admin10 | 0 | 0.45 |
| PJS 4 | `relation/16896981` | admin10 | 0 | 0.32 |
| Seksyen 1A | `relation/17055673` | admin10 | 0 | 0.11 |
| Bandar Sunway | `relation/17070252` | suburb | 0 | 5.3 |
| Seksyen 22 | `relation/17071581` | admin10 | 0 | 0.44 |
| Seksyen 17A | `relation/17086551` | admin10 | 0 | 0.12 |
| SS 22A | `relation/17131624` | admin10 | 0 | 0.26 |
| PJU 1A | `relation/17137931` | admin10 | 0 | 5.17 |
| PJU 7 | `relation/17138409` | admin10 | 0 | 1.54 |
| PJU 5 | `relation/17139691` | admin10 | 0 | 15.85 |

## 4. Areas with no OSM boundary (the team lead draws these)

Outlets outside every boundary, grouped by the nearest OSM **suburb** name (approximate; a guide to where the clusters are, not a zone assignment).

| Nearest suburb name | Outlets | Finer OSM names near the cluster (neighbourhood / quarter) |
|---|---|---|
| Brickfields | 505 | Kampung Attap (432, the **KL city edge** cluster: some of its real area names may lie just beyond 5 km, so check the map), Brickfields |
| Pantai Dalam | 142 | Kampung Kerinchi (105), Santuari Park Pantai, Pantai Dalam |
| Bangsar | 137 | Bukit Bangsar (50), Taman Bangsar Pertama (39), Taman Bangsar (39), Bukit Bandaraya (29) |
| Kuchai Lama | 123 | Taman United (32), Taman Goodwood (17), Taman Lucky (17), Taman Gembira (12) |
| Bukit Damansara | 101 | Bukit Damansara, Duta |
| Taman Desa | 87 | Taman Danau Desa (45), Taman Desa |
| Bukit Tunku | 73 | Bukit Tunku, Bukit Persekutuan |
| Mont Kiara (outside its polygon) | 63 | Sri Hartamas (60), Kampung Sungai Penchala |
| Seputeh | 35 | Seputeh, Bukit Petaling, Razak Mansion |
| Taman Duta | 31 | Duta |
| PJ Old Town / Damansara Utama / TTDI / PJ State (edges) | 43 | Small gaps between PJ polygons; absorb into the neighbouring PJ zone |

## 5. Rules for the final zones (from the approved 3d specification)

1. **8–14 zones**, each with **≥ 15 outlets** (`minOutletsPerZone=15`). Outlets outside every zone stay `Z99`.
2. Prefer an existing OSM boundary (§2–§3); draw only where §4 applies. Never trace from Google Maps (licence).
3. Polygons should not overlap. If they must, precedence is OSM boundary → OSM landuse → project-drawn → smaller area → zoneId.
4. A point exactly on the boundary counts as inside; outlets within 50 m of an edge are flagged NEAR_EDGE for review.
5. For each zone, give `zoneId` (Z01…), `zoneName` and `source` (OSM id or "drawn"). **Owner decision 1 Dec:** zones do **not** need to match Member 4's 26 carpool areas (that list was a quick prototype); Member 4 will adopt Member 2's final zone names. `carpoolAreaName` is therefore left blank.
6. Hand back **one GeoJSON file** (geojson.io → Save → GeoJSON). ILMUCode converts it to `zones.v2` in the 3d dry run, which reports outlets per zone (THIN if below 15) and how many outlets stay `Z99`.

## 6. Tools

| Tool | Use |
|---|---|
| `coverage_map.html` | See outlets, origins, compounds, existing OSM boundaries (with outlet counts) and names without boundaries |
| geojson.io | Open `zone_candidates_osm.geojson`, keep or merge polygons, draw the KL-side ones, set properties, save GeoJSON |
| Overpass Turbo | Re-run the export query if OSM changes |
