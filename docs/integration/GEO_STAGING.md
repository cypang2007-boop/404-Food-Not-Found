# Geography staging

Walking access is not verified. Road checks use mapped centre-lines.

Run from the repository root with Python 3.11+, Node/npm and the project's offline Maven cache.

```powershell
py tools/integration/run_geo_pipeline.py --resume
py tools/integration/run_geo_pipeline.py --status
```

The pipeline copies the five original inputs to `collection_work/teamlead/2026-12-02/` and checks the finalized preview and `restaurants.txt` hashes throughout. It preserves the preview status, road source, boundary source, restaurant IDs and map assignments. It checks the typed OSM IDs, baseline names and bbox before fetching. The only network calls are to the two approved Overpass interpreter endpoints, the initial primary status endpoint, and the npm registry for the pinned lockfile. npm install hooks and audit calls are disabled.

Successful raw Overpass responses are saved byte-for-byte under `snapshots/raw/`. The retrieval index records exact queries, endpoint, UTC times and hashes. Q1 and Q2 use the default osmtogeojson conversion. Q2 includes the full bbox. Q3 stays raw JSON. When a full Q3 request fails, the pipeline tries the two halves split at longitude 101.6508. Both halves must be valid before a deduplicated merged road file is published. A missing used relation in a valid Q1 response is checked against the approved secondary. Each successful response retains its own provenance.

State records the input/output hashes of each step. Re-running skips completed steps with matching hashes. Explicit --resume requires matching preflight, preparation, fetch, conversion and replay checkpoints and preserves the existing snapshots and preview. Use `--force-step fetch` for a fresh request after an upstream outage or an incomplete used-feature snapshot. A failed or rejected request creates no replacement snapshot. If needed, supply a genuine replacement from the exact Query 1, 2 or 3 in `overpass_queries.md`, as `snapshots/raw/q1_raw.json`, `q2_raw.json`, or `q3_raw.json`, with matching `retrieval.json` query, endpoint, timestamps and digest, then resume. For split roads use `q3a_raw.json` and `q3b_raw.json` with both entries. Keep existing validated bundles intact. Staging requires a fresh destination if the inputs changed after an earlier bundle was produced.

The replay runs the pinned HTML inline script with its original Turf and osmtogeojson browser builds, inert DOM/Leaflet stubs and no network. It compares the HTML restaurant ID order and coordinates with the baseline before reconstruction. `reconstructed_preview.json` is the output of the HTML's own export handler. Snapshot drift is recorded in `geo_discrepancies.csv`; it never overwrites the finalized preview or assignments. The report labels drift above 5%. Cluster membership is compared as sets, so label renumbering does not count as a split or move.

The finalized assignments are checked independently for 300 m complete-linkage diameter and inclusive mapped major-road intersections. Missing used nodes, invalid geometry, incomplete or failed retrievals, identity errors, oversize clusters and road crossings are HARD FAIL. Unavailable roads are NOT_RUN. Either blocks real staging and the confirmation token. Renames, reconstruction drift, near-edge changes, cross-zone clusters and duplicate display names are warnings.

When all geography gates pass, or only the missing-relation gate is waivable, staging writes to a new `staging/geo/` directory. IDs follow the frozen relation-first, node-second allocation and skip `Z099`. A prior `frozen_zone_registry.txt` may be supplied alongside the inputs. Later allocations append to it. Display collisions add ` (nearby)` to catchments by default, preserving original names in the registry. `stage_geo.py --nearby-suffix` sets a different display suffix. `restaurants_zone_candidate.txt` changes only the `zoneId` cell. The `zones.v1` loader uses a single ring, so multipart or holed boundaries keep their full geometry in GeoJSON and use the largest exterior ring for the TXT preview with a provenance warning. A missing reconstructed catchment is logged and emitted as a header with no invented ring. Runtime membership in the candidate always comes from the finalized assignments.

The Java smoke check runs the loader and endpoint on an isolated external copy, then deletes it. The pipeline runs the collection and geography Python tests, Node tests and full offline Maven suite. The SHA-256 check covers all files under `data/` before and after execution. Stage and test outputs are ignored local artifacts.

## Member 4 cluster handover

`cluster_assignments.txt` uses `restaurantId|clusterId|status`. `status` is always `WALKING_UNVERIFIED`. Cluster IDs `C300R-###` are renumbered whenever the map is re-run. Use the dated snapshot and preview hash when joining to stable `restaurantId`. Keep runtime carpool requests, groups and messages separate. `carpoolAreaName` remains blank pending the shared mapping decision.

## Owner confirmation

A token is available after all required gates, Java compatibility and tests pass. The missing-relation gate may instead require an exact owner waiver. It binds the staged file hashes, validation and snapshot manifests to the original preview. Use the token printed by the pipeline:

```powershell
py tools/integration/approve_geo.py --reviewer "<name>" --confirm <token>
```

The separate receipt records `OWNER_GEO_CONFIRMATION`, the source status verbatim and the walking limitation. An AI agent may run the command only when the owner's own message contains `I CONFIRM GEO <token>`. No production promotion is implemented.

## Supplementary missing-relation evidence

Run a supplementary relation probe with the original snapshots in place.

```powershell
py tools/integration/probe_relation.py 14659148
py tools/integration/run_geo_pipeline.py --resume
```

The probe queries the same approved Overpass endpoints for current and 25 November 2026 ID metadata. A valid empty historical response is required. A valid empty current response gives CURRENT_AND_HISTORICAL_EMPTY. If all recorded current attempts failed, the level is HISTORICAL_EMPTY_CURRENT_UNAVAILABLE. Any returned relation blocks the waiver. If a current probe returns it, re-run Q1 through the normal fetch path. Raw replies are separate from Q1. The confirmation manifest records every saved attempt, including its endpoint, UTC timestamp and any error.

The waiver gate requires an intact Q1 response containing every other requested relation and absence of the waived relation in the raw inputs. It accepts up to five missing used relations. The pipeline option --max-waivable-relations can set a smaller limit. Staging preserves the registry and finalized assignments, emits a header without a boundary ring for the waived zone, and writes boundary_exceptions.csv. A same-name replay locality is informational only.

Use the waiver code and token printed after a successful resume. For Pantai Hillpark the owner command also takes --waive MISSING_USED_RELATION:relation/14659148 and --waive-reason "<owner reason>". Supply each listed code exactly once and a typed reason. The token binds the sorted waiver list and the probe evidence level for each relation. The owner receipt records those codes, the evidence levels and the reason. For this case an AI agent requires the owner's exact phrase I CONFIRM GEO <token> WAIVE relation/14659148 before running approval. Walking access is not verified. Road checks use mapped centre-lines.