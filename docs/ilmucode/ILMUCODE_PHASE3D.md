# ILMUCODE PHASE 3D — Destination Zone Enrichment

Paste after `docs/ilmucode/MASTER_RULES.md`. Authority: plan v1.6 (A18, §13 + §13.1), `AGENTS.md`, Framework V5. Java only; plain arrays + counters; Javadoc with Precondition/Postcondition; W1–W10 topics visible; no streams, lambdas, `var`, records. Do not touch other members' files.

**Start condition:** run only after Phase 3c R2 is finished and its dry-run report is delivered (one writing agent at a time). Stage 1 needs no production approval; it never changes production data.

## 0. HARD GATE (dry run + proposal only)
- Write only under `data/dryrun/` and the new code/test/doc files named below. Do not overwrite `data/dryrun/run1/` or earlier R2 outputs.
- **Protected, byte-identical before and after (print SHA-256):** `data/candidates_identified.txt`, `data/restaurant_id_registry.txt`, `data/geo_settings.txt`, `data/dedup_settings.txt`, `data/duplicate_decisions.txt`, `data/data_quality_report.txt`. `data/destination_zones.txt` is also protected until approval.
- Never run `--dedup-and-id`. Do not commit. Do not invent boundaries. Do not snap an outlet to a "nearest" zone. `restaurantId` never changes.
- Stage 2 (writing the approved zones into `data/destination_zones.txt` and zone ids into production output) starts only after the owner writes exactly: `APPROVE 3d PRODUCTION`.

## 1. Goal
Give each of the 2,248 outlets a **destination zone** (a recognisable dining area students and carpool drivers can name, e.g. SS2) or `Z99`. Do **not** assume every boundary must be traced by hand: first find reliable existing boundaries, then fall back to clearly documented **project-defined** zones for the owner to approve.

## 2. Step A — Distribution analysis (read-only)
From `candidates_identified.txt`, write `data/dryrun/phase3d_distribution.txt`:
- Top 25 grid cells (0.005° ≈ 550 m) by outlet count: centroid lat/lon, count, 3 sample names, nearest origin and distance.
- Counts of outlets whose name or address contains: SS2, "SS 2", Section 17, Seksyen 17, Section 14, Seksyen 14, Bangsar, Bangsar South, Telawi, Mid Valley, Taman Paramount, Damansara, Uptown, Taman Tun, TTDI, Brickfields, Pantai, Kerinchi, Sri Hartamas, Mont Kiara, Bukit Bintang, KLCC, Pudu.
- Distance-from-campus bands (0–1, 1–2, 2–3, 3–4, 4–5 km, nearest origin) with counts.
- Orientation hint (unverified, from a quick look at the raw coordinates): the densest cells are around (3.143, 101.698) with about 150 outlets, (3.148, 101.697) with about 125, (3.141, 101.629) with about 75, (3.132, 101.672) with about 70, (3.133, 101.687) with about 55, and (3.112, 101.667) with about 50. Do **not** trust these labels; verify against OSM names and report what each cluster actually is.

## 3. Step B — Boundary source investigation (OSM first)
Using the existing Overpass client (`OpenStreetMapService`; small queries, respect its retry/back-off, one query at a time, never hammer), for each candidate area name from Step A, query for elements with that name (also `name:en`, alt names, and the spellings SS2 / SS 2 / Seksyen / Section):
- `boundary=administrative` relations, `place=suburb|neighbourhood|quarter|city_block` (nodes **and** polygons), named `landuse=residential|commercial|retail` polygons, and `boundary=postal_code` if present.
Write `data/dryrun/phase3d_boundary_sources.txt`, one row per candidate area: found element(s) with type/id, tags, whether it is a **polygon** or only a **node**, area in km², vertex count, and how many of the 2,248 outlets fall inside (using the existing point-in-polygon code). Mark each row `USABLE_POLYGON`, `NODE_ONLY`, `TOO_LARGE/TOO_SMALL`, or `NOT_FOUND`, with a one-line reason. State licensing: OSM is ODbL (attribution is already required). Do not use any non-OSM source unless it is openly licensed and the owner approves it; list other potential official sources (council or open-data portals) as **leads for the owner**, without fetching or copying them.

## 4. Step C — Zone design for approval
Prefer in this order: (1) a verified OSM boundary polygon whose name, type and size make sense; (2) a verified named OSM landuse/place polygon; (3) a **project-defined dining zone**: either a `CIRCLE` (centre = an OSM place node or landmark found in Step B, radius 400–800 m) or a simple polygon of 6–12 points built from the cluster's actual extent. Rules:
- Every zone has `basis` = `OSM_BOUNDARY`, `OSM_LANDUSE` or `PROJECT_DEFINED`, a one-line rationale, `verified=false` until the owner approves, and `source` (OSM id or "project-defined from outlet cluster").
- Keep a zone only if it contains at least 15 outlets (setting in `data/zone_settings.txt`, owner-editable). Target 6–12 zones. Avoid overlaps; where unavoidable use `precedence` (lower wins). Everything else stays `Z99`.
- Stable IDs: `Z_<UPPERCASE_SLUG>` (e.g. `Z_SS2`, `Z_BANGSAR`); `zoneName` is a separate display label. Once the owner approves, an ID is never renamed or reused. `Z99` is never a carpool destination. Do not edit Member 4's files; just prepare the list.
- Extend `ZoneAssigner` and the zones file to schema `zones.v2`: `ZONE|id|name|precedence=n|type=POLYGON|CIRCLE|basis=...|verified=false|source=...|checkedAt=...`, then either `P|lat,lon` rows + `END`, or `CENTRE|lat,lon` + `RADIUS_M|n` + `END`. Keep reading `zones.v1` polygon files. Circle test uses the existing Haversine. Bad zone rows are skipped and counted (custom exception).

## 5. Outputs (all under `data/dryrun/`)
- `phase3d_zone_proposal.txt` — the proposed `zones.v2` file (what Stage 2 would write).
- `phase3d_zone_assignments.txt` — `restaurantId|zoneId|distanceToZoneEdgeM|flag` (flag `NEAR_EDGE` when within 50 m of an edge or circle rim).
- `phase3d_zones.geojson` — the proposed zones plus the outlet points, so the owner can open it in geojson.io and check by eye.
- `phase3d_report.txt` — see §6.

## 6. Report
Denominator 2,248. Include: per-zone outlet counts and sample names; `Z99` count and share; outlets inside more than one zone; `NEAR_EDGE` list (up to 30); for each zone, its basis, rationale and the alternatives rejected; unresolved candidates with reasons; the draft **zone ID list for Member 4** (`zoneId|zoneName|basis|status`); a before/after confirmation that protected files are unchanged; and anything you were unsure about.

## 7. Tests
Zone file parse (v1 and v2, bad rows skipped and counted) · polygon point-in-polygon on a fixture · circle inside/outside/on-rim (Haversine) · precedence on overlap · outlet in no zone → `Z99` · never nearest-zone snapping · `NEAR_EDGE` flag · deterministic output (two runs byte-identical) · `restaurantId` set unchanged · dry run writes nothing outside `data/dryrun/`.

## 8. Run and finish
`cd backend && mvn -q test; echo "EXIT: $?"`, then the new importer mode `--zone-dry-run` (add it; existing modes untouched) twice, show identical outputs, show the SHA-256 check. Finish with: files created/changed, test result, report headlines, and "Awaiting owner review. Stage 2 not run." **Do not commit.**
