# ILMUCode — Phase 4: load `restaurants.v2` and basic search

**Paste this after `docs/ilmucode/MASTER_RULES.md`.** Read first: `docs/MEMBER2_IMPLEMENTATION_PLAN.md` (§8, §16, §19, §20, §21 Phase 4), `docs/ilmucode/HANDOVER.md` (§2b), `AGENTS.md`.
You are the only agent that writes code. Do **not** commit. Finish with "Awaiting owner review."
**Autonomy (owner, 30 Nov):** everything in this prompt is pre-approved. Do it without asking, including the `application.properties` line in §6. Stop and ask only for the cases listed in MASTER_RULES (AUTONOMY rule) or anything this prompt does not cover.

## 1. Goal

Make the real dataset searchable over HTTP and from a console menu. Phase 4 only **reads** `data/restaurants.txt` (`restaurants.v2`, 37 columns, 2,248 rows, accepted 30 Nov, commit `4bee1d5`). Later phases (3d zones, 3e prices, R3 evidence) change the **data**, not this code, so nothing here may depend on today's values (all zones `Z99`, all prices `PX`, dish/meal evidence empty).

## 2. Hard rules (owner decisions, 30 Nov)

1. **Load and preserve all 37 fields.** The `Restaurant` model holds every column, including the four evidence columns and `nameHints`. A round-trip test (read, then write the same rows with the same writer logic) must give identical field values for all 2,248 rows.
2. **Empty evidence = UNKNOWN.** Empty `dishTypeEvidence` / `mealTypeEvidence` (empty on every row today) must load as "no evidence", and must never be reported as VERIFIED or treated as a match.
3. **No dish-type or meal-type filtering in Phase 4.** `SearchCriteria` may carry `dishTypes` / `mealTypes`, but if either is non-empty the search throws `InvalidPreferenceException` with code `FILTER_NOT_AVAILABLE` and a message saying the evidence is not collected yet (HTTP 400). Do not silently ignore them. This guard is removed only by a later, owner-approved phase after the evidence exists.
4. **Z99 and PX are UNKNOWN, never a match.** A zone filter for a real zone must not return `Z99` outlets. A request for zone `Z99` is rejected (400 `INVALID_PREFERENCE`).
5. **`NAME_INFERRED` never satisfies an exact filter.** For cuisine and category filters, an outlet matches only if the matching value's evidence is `OSM_TAG_SUPPORTED` or `VERIFIED` (parallel arrays: value *i* has evidence *i*). Outlets that match only through `NAME_INFERRED` are not returned by V1 search.
6. **`restaurantId` is permanent.** Never generate, change, renumber or reuse IDs. IDs come only from the file.
7. **No hardcoded origin count, origin IDs or radius.** Origins come from `ReferencePointService.getCoverageOrigins()`. The default radius is read from the origin's own `radiusKm`; a request radius may be smaller but never larger than that origin's configured radius. Do not use `MAX_COVERAGE_RADIUS_KM`.
8. **Protected files are read-only.** Do not touch `data/restaurant_id_registry.txt`, `data/candidates_*.txt`, `data/reference_points.txt`, `data/geo_settings.txt`, `data/restaurants.txt`, `data/*mapping*.txt`, `data/food_categories.txt`, `data/destination_zones.txt`, `data/menus.txt`, `data/data_quality_report.txt`. Do not write any production data file in this phase (a backup `.bak` fallback is **read side only**).
9. **Do not edit Member 1, 3 or 4 files** (`ReviewController`, `ReviewManager`, `CarpoolController`, `CarpoolManager`, `TransportController`, `TransportationManager`, `OpenStreetMapService`, `CorsConfig`, frontend). Do not edit `pom.xml` or `application.properties` without asking first (see §6).
10. FOP rules from MASTER_RULES apply: plain arrays plus counters for object collections (no `ArrayList`/`HashMap`/streams over objects), hand-written sort, UTF-8, custom exceptions, Javadoc with `Precondition` and `Postcondition` on public methods, visible W1–W10 topics, `Scanner` passed in (never `new Scanner(System.in)` inside Member 2 classes). Reuse `TxtCodec.escape/unescape`, `GeographyUtils.haversineKm`, `DatasetException`, and the merge-sort style in `RestaurantSorter`. Do not copy-paste the pipeline's private helpers; if a reader is needed, write it in `io/`.

## 3. Files to create or change

| File | Action | Notes |
|---|---|---|
| `model/Restaurant.java` | **Rewrite** | All 37 fields (see §4). Keep a no-arg constructor and getters/setters. The old fields (`id`, `cuisine`, `priceLevel`, `externalRating`, `mapUrl`) are removed. Claude checked on 30 Nov: no file outside this one calls the old getters, and `ReviewController` / `ReviewManager` use only the `restaurantId` string, not the `Restaurant` class, so the rewrite is safe. Re-run `grep -rn "getPriceLevel\|getExternalRating\|getMapUrl\|getCuisine()" backend/src` once; stop only if it now finds a caller outside Member 2 files |
| `io/RestaurantFileManager.java` | Create (new package `io`) | Read side: header line check (`#schema=restaurants.v2`), column-header check, 37-field check per row, `.bak` fallback if the main file is missing or unreadable, skipped-line counter with reasons |
| `service/RestaurantManager.java` | **Rewrite** | Growable plain array (start 2,500, double when full), `restaurantCount`, sorted ID index (array of indexes, binary search), distances, V1 search |
| `controller/RestaurantController.java` | Extend | Endpoints in §5 |
| `model/SearchCriteria.java`, `model/RestaurantMatch.java`, `model/SearchResult.java` | Create | JSON shapes per plan §19 (only the V1 subset) |
| `exception/RestaurantNotFoundException.java`, `exception/InvalidPreferenceException.java` | Create | `InvalidPreferenceException` carries `errorCode` and `field` |
| `console/RestaurantConsole.java` | Create (new package `console`) | `run(Scanner in)`; menu in §7 |
| `docs/mock/search_response.json` | Create | Synthetic sample for Member 1, per plan §19 (fictional outlet, not real data) |
| Tests | Create | §8 |

If a new package forces a change to a shared file, stop and ask.

## 4. The 37 columns (order is the contract)

`restaurantId, osmType, osmId, name, altNames, establishmentType, brand, lat, lon, coordBasis, address, zoneId, categoryIds, primaryCategoryId, cuisines, rawCuisine, mealTypes, dishTypes, factualTags, priceKnown, minPriceRM, maxPriceRM, priceBasis, priceBandIds, priceSource, priceCheckedAt, openingHoursRaw, website, status, verificationStatus, collectedAt, sourceUpdatedAt, categoryEvidence, cuisineEvidence, dishTypeEvidence, mealTypeEvidence, nameHints`

- Line 1 is `#schema=restaurants.v2|...`; line 2 is the column header. Verify both; reject a file whose header is not `restaurants.v2` or whose column names differ. Data rows follow.
- Multi-valued columns (`categoryIds`, `cuisines`, `mealTypes`, `dishTypes`, `factualTags`, `priceBandIds`, the four evidence columns, `altNames`, `nameHints`) are delimited as the Stage 2 writer wrote them. **Read `DatasetImporter.writeProductionFile` and one real row before choosing a delimiter**, and use `TxtCodec.unescape` the way the writer used `escape`. Do not guess.
- Keep each multi-valued column as a `String[]` plus length. Evidence arrays must stay aligned with their value arrays. If an evidence array is shorter than its value array, treat the missing entries as UNKNOWN, count the row in `evidenceMisalignedRows`, and still load it.
- Numeric parse failures (`lat`, `lon`, price columns) skip the row and count it; empty price columns are fine.
- Keep `priceKnown`, `zoneId`, `priceBandIds` exactly as stored. Do not "improve" `Z99` or `PX`.

## 5. Behaviour and endpoints

**Load (once, at startup; `@PostConstruct` or constructor):** read the file, build the ID index, call `ReferencePointService.load(...)` for the origins file, and compute `distanceByOriginKm[originCount]` per outlet with `GeographyUtils.haversineKm`. A load failure leaves the service in a "dataset unavailable" state (endpoints return 503 `DATASET_UNAVAILABLE`), never a crash loop.

**Dataset info:** record `schema`, `rowCount`, `skippedCount` with reasons, `evidenceMisalignedRows`, `collectedAt` (from the rows), `attribution` ("Restaurant data © OpenStreetMap contributors, ODbL"), `geometryStatus` (`OSM_SUPPORTED`), and `evidenceCoverage` showing how many rows have non-empty `dishTypeEvidence` and `mealTypeEvidence` (0 today, so Member 1 and Phase 5 can see the gate).

**V1 search** (`POST /api/restaurants/search`). Inputs: `originMode` (`SELECTED` / `ALL_ORIGINS`), `originId`, `radiusKm`, `zoneId`, `categoryIds[]`, `cuisines[]`, `sortBy` (`DISTANCE` / `NAME`), `page`, `pageSize` (≤ 50). Steps: validate (throw `InvalidPreferenceException`) → keep `status == ACTIVE` and `verificationStatus != NEEDS_REVIEW` → distance check (`SELECTED` uses that origin; `ALL_ORIGINS` uses the nearest origin and reports `distanceBasis`) → every supplied filter must MATCH under rules 4–5 → stable hand-written merge sort (ties: name case-insensitive, then `restaurantId`) → page. No partial matches, no budget, rating or relaxation (Phase 5). Results use the §19 shape with `label:"EXACT"`, and the card labels come from the stored data (never rebuilt). An empty result returns 200 with a `message` that separates "no outlet matched" from "no outlet has the evidence this filter needs".

**Other endpoints:** `GET /api/restaurants/{id}` (404 `RESTAURANT_NOT_FOUND` JSON for a miss) · `GET /api/restaurants?zoneId=&categoryId=&page=` (browse) · `GET /api/dataset/info` · `GET /api/food-categories` (read `food_categories.txt`) · `GET /api/destination-zones` (read `destination_zones.txt`; never offers `Z99` as a carpool choice; include `carpoolAreaName` only if the file has it, else null) · `GET /api/origins` (enabled origins: `originId`, `name`, `type`, `accessNote`) · `POST /api/origin/nearest-gate` (`{lat, lon, accuracyM}` → `ReferencePointService.nearestOrigin`; invalid latitude/longitude → 400). Errors: `{ "errorCode", "field", "message" }`; codes 200 / 400 `INVALID_PREFERENCE` / 404 `RESTAURANT_NOT_FOUND` / 503 `DATASET_UNAVAILABLE`. Do not log coordinates.

Search results hide nothing about uncertainty: include `zoneId` (may be `Z99`), `priceKnown:false`, `priceBandIds:["PX"]` as stored.

## 6. Configuration (ask first)

**Pre-approved by the owner (30 Nov):** add exactly one line, `app.data-dir=../data`, at the end of `application.properties` (with a one-line `#` comment saying Member 2 reads restaurant data from there). Change nothing else in that file. Read it with `@Value("${app.data-dir:../data}")` so a missing property still works, and let tests pass a fixture folder through a constructor. If the line already exists with another value, keep it and report it.

## 7. Console menu (`RestaurantConsole.run(Scanner in)`)

1) Search by cuisine and origin · 2) View restaurant by ID · 3) Nearest origin from typed latitude/longitude · 0) Back. Invalid input re-prompts and never crashes (`InvalidPreferenceException`, `NumberFormatException`, empty input). A wrong ID prints a friendly "not found". Show `UNKNOWN` for zone `Z99` and price `PX`, never an invented value.

## 8. Tests (fictional fixtures only; never assert real names or counts except in the explicit data check)

- `RestaurantFileManagerTest`: valid v2 fixture loads; wrong schema line rejected; wrong column count counted; bad lat skipped; missing file falls back to `.bak`; both missing gives a clear `DatasetException`.
- **Preservation test:** a fixture row with all 37 fields (including multi-valued fields, an escaped `|` or newline, and empty dish/meal evidence) loads with every field equal to the source, and the evidence arrays stay empty (UNKNOWN), not defaulted.
- `RestaurantManagerTest`: load count; `getById` hit and miss (`RestaurantNotFoundException`); duplicate ID in a fixture is rejected and counted; growth beyond the initial capacity keeps all rows; sorted index finds the first and last IDs.
- Search: cuisine match; category match; `NAME_INFERRED`-only outlet not returned; zone filter excludes `Z99`; zone `Z99` request rejected; radius larger than the origin's radius rejected; `ALL_ORIGINS` reports `distanceBasis`; tie ordering (name, then ID); paging; `dishTypes`/`mealTypes` non-empty → `FILTER_NOT_AVAILABLE`; an evidence-short row loads and counts as misaligned.
- A real-data smoke check, **read-only**: load `data/restaurants.txt`; expect 2,248 rows, 0 skipped, 37 fields (assert the structure, and keep the row count as a printed value, not a hard-coded assert, so 3d/3e/R3 re-exports do not break the test).
- Controller tests (MockMvc or plain calls) for 200, 400, 404, 503.
- Full test suite must stay green (HANDOVER reports 170). Report the new total.

## 9. Demo commands (run once the app starts; paste the outputs)

```
curl -s localhost:8080/api/dataset/info
curl -s localhost:8080/api/origins
curl -s -X POST localhost:8080/api/restaurants/search -H "Content-Type: application/json" -d '{"originMode":"ALL_ORIGINS","radiusKm":5,"cuisines":["Japanese"],"sortBy":"DISTANCE"}'
curl -s -X POST localhost:8080/api/restaurants/search -H "Content-Type: application/json" -d '{"originMode":"ALL_ORIGINS","radiusKm":5,"dishTypes":["sushi"]}'   # expect 400 FILTER_NOT_AVAILABLE
curl -s -i localhost:8080/api/restaurants/R99999   # expect 404 JSON
```
Restart the app and repeat one search: the results must be identical.

## 10. Report back (use this exact outline)

1. Files created/changed (table) and any file you chose **not** to change, with the reason.
2. Test result: total, failures, exit code. Baseline 170.
3. Real-data load: rows, skipped, misaligned, evidence coverage numbers (dish and meal expected 0).
4. Preservation test result and the delimiter you found by reading the writer.
5. `git status --short` (list only; do not stage or commit) and confirmation that no protected file changed (`git diff --stat` on the protected list; SHA-256 of `data/restaurants.txt` before and after).
6. Curl outputs from §9.
7. Questions for the owner: only genuinely uncertain items (per the AUTONOMY rule). Write "None" if there are none. Confirm the `app.data-dir` line you added.
8. **Known limitations to record:** zone and price are UNKNOWN for all outlets; dish/meal filtering blocked until R3 evidence; no budget/rating/relaxation yet.

End with: "Awaiting owner review. Not committed."
