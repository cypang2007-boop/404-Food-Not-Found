# ILMUCODE PHASE 3D (v2) — Destination Zone Enrichment

Paste after `docs/ilmucode/MASTER_RULES.md`. **Supersedes `ILMUCODE_PHASE3D.md` once the owner approves this file.** Authority: plan v1.6 (A18, §13, §13.1) plus the planning amendments dated 2026-11-30, `AGENTS.md`, Framework V5. Java only; plain arrays + counters; Javadoc with Precondition/Postcondition; W1–W10 topics visible; no streams, lambdas, `var`, records. Do not touch other members' files.

**Start condition:** Phase 3c Stage 2 is finished and reviewed. One writing agent at a time. Stage 1 (this file) never changes production data.

## 0. HARD GATE
- Write only under `data/dryrun/`, the new code/test/doc files named below, and two **new** small input files: `data/carpool_area_reference.txt` and `data/zone_settings.txt` (create only if absent; never overwrite an existing one).
- **Protected, byte-identical before and after (print SHA-256):** `data/candidates_identified.txt`, `data/restaurant_id_registry.txt`, `data/geo_settings.txt`, `data/dedup_settings.txt`, `data/duplicate_decisions.txt`, `data/restaurants.txt`, `data/destination_zones.txt`, `data/menus.txt`.
- Never run `--dedup-and-id` or `--classify-and-export`. Do not commit. `restaurantId` never changes.
- Do not invent boundaries. A grid cell, a place-node centre or an outlet cluster is **not** a neighbourhood boundary. Do not snap an outlet to a "nearest" zone. Do not aim for 100% coverage.
- Stage 2 starts only after the owner writes exactly: `APPROVE 3d PRODUCTION`.

## 1. Goal
Assign each of the 2,248 outlets a destination zone (a recognisable dining area) or `Z99`. Find reliable existing boundaries first; otherwise propose clearly documented project-defined zones for the owner to approve.

## 2. Identity model (three separate fields)
| Field | Meaning | Rule |
|---|---|---|
| `zoneId` | Member 2 stable ID, `Z_<UPPERCASE_SLUG>` | Never renamed or reused once approved. `Z99` = unassigned. |
| `zoneName` | User-facing label | May be edited. |
| `carpoolAreaName` | Exact canonical name from Member 4's `AreaDirectory`, or empty | Empty means "no agreed carpool mapping". `Z99` is always empty. |

**The 26 canonical names in Member 4's `AreaDirectory`** (audit of `origin/weibin` @ 2fa0305, read-only): SS2, SS3, SS15, SS21, Section 14, Section 17, PJ Old Town, Jaya One, Bangsar, Bangsar South, Mid Valley, Kerinchi, Pantai Dalam, Brickfields, KL Sentral, Damansara Uptown, Damansara Utama, TTDI, Bukit Bintang, Taman Paramount, Sea Park, Petaling Jaya, Kuala Lumpur, KLCC, Sri Hartamas, Mont Kiara. Store them in a read-only reference file `data/carpool_area_reference.txt` (`#schema=carpool_areas.v1`, one name per line, copied exactly, with the header comment "copied from origin/weibin 2fa0305 for mapping only; Member 4 owns the original").
- `carpoolAreaName` may only be a name in that file; match is exact, case and spacing included. Never invent a new Member 4 name.
- `Petaling Jaya` and `Kuala Lumpur` are umbrella names: **never** a zone's `carpoolAreaName`.
- Do not restrict Member 2 zones to these 26 names, and do not assume every Member 4 area lies inside Member 2's coverage.

## 3. Step A — Distribution analysis (read-only) → `data/dryrun/phase3d_distribution.txt`
- Top 25 grid cells (0.005°): centroid, count, 5 sample names, nearest origin and distance. (R2 already reported the top 15; include them for continuity.)
- For **each of the 26 Member 4 names** and these extra tokens — Chinatown, Petaling Street, Pudu, Chow Kit, Masjid India, Kampung Baru, Jalan Tuanku Abdul Rahman, Bukit Bintang, Taman Desa, Kuchai Lama, OUG, Old Klang Road, Taman Tun, Telawi, Mutiara Damansara, Kota Damansara, Sunway, Subang — report: outlets whose name/address/`addr:suburb`/`addr:city` contain it (UNIQUE OUTLETS), and the OSM `place` nodes found. (R2 found address-token counts of 0 for Section 17, Section 14, Bangsar South and Taman Paramount: **absence of address text does not mean absence of outlets**, so do not drop an area on that evidence alone.)
- Unverified orientation hints from R2's top-15 cells (landmark names only; verify, then report what each cluster really is, using OSM names and place nodes, never these labels): (3.143, 101.698) 153 outlets, e.g. Yellow Brick Road / Chocha Foodstore, may be Chinatown/Petaling Street; (3.148, 101.698) 125 and (3.153, 101.698) 34, may be Jalan Tuanku Abdul Rahman / Masjid India / Chow Kit; (3.143, 101.628) 74 and (3.138, 101.623) 34, may be TTDI / Damansara Utama–Uptown; (3.133, 101.673) 73 and (3.128, 101.678) 45, may be Bangsar / Telawi; (3.133, 101.688) 57, may be Brickfields; (3.113, 101.668) 48, may be Bangsar South; (3.118, 101.623) 29, may be SS2; (3.168, 101.653) 31, may be Mont Kiara / Sri Hartamas; (3.093, 101.688) 34, (3.098, 101.688) 28 and (3.083, 101.673) 28, may be Taman Desa / Old Klang Road / OUG; (3.148, 101.618) 33, unknown.

## 4. Step B — Boundary source investigation (OSM first) → `data/dryrun/phase3d_boundary_sources.txt`
Using the existing `OpenStreetMapService` Overpass client (small queries, one at a time, existing retry/back-off, never hammer), for each candidate from Step A search names (also `name:en`, `alt_name`, spellings SS2 / SS 2 / Seksyen / Section) across: `boundary=administrative`, `boundary=postal_code`, `place=suburb|neighbourhood|quarter|city_block` (nodes and areas), and named `landuse=residential|commercial|retail`. Query **relations and ways with geometry**, and keep multipolygon members.
One row per candidate: element type/id, tags, `POLYGON`/`MULTIPOLYGON`/`NODE`, outer/inner ring counts, vertex count, area km², outlets inside (existing point-in-polygon), and a verdict `USABLE_POLYGON | NODE_ONLY | TOO_LARGE | TOO_SMALL | NOT_FOUND | AMBIGUOUS` with a one-line reason (e.g. an administrative polygon far larger than the dining area is `TOO_LARGE`). OSM is ODbL: record attribution. List any official council or open-data sources only as **leads for the owner** (name + URL, not fetched, not copied).

## 5. Step C — Zone design for approval
Preference order: (1) verified OSM boundary polygon/multipolygon with a sensible name, type and size; (2) verified named OSM landuse/place polygon; (3) **project-defined** `CIRCLE` (centre = an OSM place node or landmark from Step B, radius 400–800 m) or a 6–12-point polygon built only from OSM roads/landmarks named in the rationale.
Rules:
- `basis` ∈ `OSM_BOUNDARY | OSM_LANDUSE | PROJECT_DEFINED`; `verified=false` until the owner approves; one-line rationale; `source` (OSM id or `project-defined: <named roads/landmarks>`).
- Minimum outlets per zone: `data/zone_settings.txt` key `minOutletsPerZone=15` (owner-editable). Target 8–14 zones. Fewer, correct zones beat many doubtful ones.
- **Precedence on overlap:** lower number wins. Order: (1) OSM_BOUNDARY, (2) OSM_LANDUSE, (3) PROJECT_DEFINED; ties → smaller area; final tie → lexicographic `zoneId`. An outlet inside two zones is reported as `OVERLAP`.
- **Boundary points:** a point exactly on a ring edge counts as inside (document and test). `NEAR_EDGE` = within 50 m of any edge or circle rim.
- **Multipolygon + holes:** inside = inside ≥1 `OUTER` ring and in no `HOLE` ring of the same zone.
- Zones must not remove an outlet from the existing coverage or exclusions: zone assignment never changes acceptance. Outlets inside the four hard exclusion compounds are already absent from `candidates_identified.txt`; assert none appears in any zone output.
- `carpoolAreaName`: set only when the zone clearly *is* a Member 4 area (e.g. `Z_SS2` → `SS2`, `Z_BANGSAR_SOUTH` → `Bangsar South`). Zones with no counterpart (e.g. a Chinatown or Chow Kit zone) stay empty and are listed under "needs team agreement". Never map a zone to an umbrella name or to a neighbouring area "because it is close".

### zones.v2 file format
```
#schema=zones.v2|columns documented in docs/ilmucode/ILMUCODE_PHASE3D_V2.md
ZONE|zoneId|zoneName|precedence=n|type=POLYGON|MULTIPOLYGON|CIRCLE|basis=...|verified=false|carpoolArea=<exact name or empty>|source=...|rationale=...|checkedAt=...
RING|OUTER            (repeat; for POLYGON a single implicit outer ring is allowed without a RING row)
P|lat,lon
...
RING|HOLE
P|lat,lon
...
CENTRE|lat,lon        (CIRCLE only)
RADIUS_M|n            (CIRCLE only)
END
```
Keep reading `zones.v1`. Bad rows (unclosed ring, <3 points, bad number, unknown type, `carpoolArea` not in `carpool_area_reference.txt`) are skipped and counted with a custom exception; a bad zone is dropped whole, never half-loaded. Extend `DestinationZone` with `carpoolAreaName` (empty string internally; `null` in JSON for Z99 or unmapped).

## 6. Outputs (all under `data/dryrun/`)
`phase3d_zone_proposal.txt` (the `zones.v2` Stage 2 would write) · `phase3d_zone_assignments.txt` (`restaurantId|zoneId|carpoolAreaName|distanceToZoneEdgeM|flag`, flags `NEAR_EDGE`, `OVERLAP`) · `phase3d_zones.geojson` (zones + outlet points, openable in geojson.io) · `phase3d_member4_compat.txt` (§7) · `phase3d_report.txt` (§8).

## 7. Member 4 compatibility report
Table of the 26 names: outlets inside a matching Member 2 zone (or `NO_ZONE`), whether the area is inside coverage (count of outlets within 1 km of the area's zone, if any), and a flag `COVERED | THIN(<minOutlets) | NOT_COVERED`. Table of Member 2 zones with no Member 4 name (`carpoolAreaName` empty). List of every `carpoolAreaName` written, with the exact string. No Member 4 file is read except via `git show origin/weibin:<path>` text the owner supplied; do not fetch or alter other branches.

## 8. Report
Denominator 2,248. Per-zone counts and samples; assigned share; `Z99` count and share; `OVERLAP` count and list; `NEAR_EDGE` (up to 30); per-zone basis, rationale and rejected alternatives; unresolved candidates; **zone list for the owner to send to Member 4** (`zoneId|zoneName|carpoolAreaName|basis|status`); protected-file before/after hashes; exclusion check; uncertainty notes. Do not describe a zone as "verified" in the report.

## 9. Tests
Parse v1/v2 (polygon, multipolygon with hole, circle) and bad rows skipped+counted · point inside / outside / on edge / on vertex · point inside a hole is outside the zone · circle inside / outside / on rim (Haversine) · overlap precedence (OSM over project-defined; smaller area; id tie-break) · outlet in no zone → `Z99` · never nearest-zone snapping · `NEAR_EDGE` · `carpoolArea` accepted only from the reference file, umbrella names rejected · `Z99` never has a carpool name · no exclusion-compound outlet in any output · seven-origin coverage figures unchanged · `restaurantId` set unchanged · two runs byte-identical · nothing written outside `data/dryrun/`.

## 10. Run and finish
`cd backend && mvn -q test; echo "EXIT: $?"`; add importer mode `--zone-dry-run` (existing modes untouched) and run it twice (identical outputs); show the SHA-256 table. Finish with: files created/changed, test count/exit code, report headlines, open questions, and **"Awaiting owner review. Stage 2 not run. Not committed."**
