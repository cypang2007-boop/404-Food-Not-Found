# Phase 3a file formats (Member 2)

All files are UTF-8 text under `data/`. First line is `#schema=...`; the second
line is the column header. Field separator `|`; the values are escaped with
`util/TxtCodec.java` (`\|`→`\p`, `;`→`\s`, `\`→`\\`, newline→`\n`, CR→`\r`) so a
stored field never contains a raw separator. Empty field = unknown/absent.

## data/geo_settings.txt (input, hand-written)
Key=value lines, `#` comments. Thresholds in metres:
```
onBoundaryM=1        # inside this distance of an edge = ON the compound -> EXCLUDED
reviewBufferM=15     # just outside this band -> MANUAL_REVIEW (human check)
centroidReviewM=60   # way/relation centres within this of an edge -> MANUAL_REVIEW
```
Missing file or missing key stops the pipeline with `DatasetException`.

## data/boundary_review_decisions.txt (input, human-edited)
Header + one row per decision. A decision overrides a MANUAL_REVIEW result:
```
osmKey|decision|evidence|checkedAt|checkedBy
node:123|INCLUDE|map inspection 2026-11-30|2026-11-30|JC
```
`decision` is `INCLUDE` (review record becomes ACCEPTED) or `EXCLUDE`
(becomes EXCLUDED, reason `REVIEWED_EXCLUDE`).

## data/candidates_accepted.txt (output of `--from-raw`)
One row per accepted candidate:
```
osmKey|name|lat|lon|coordBasis|amenity|shop|cuisineRaw|brand|address|
openingHoursRaw|website|dietHalal|dietVegetarian|nearestOriginId|
nearestOriginKm|minCompoundEdgeM
```
- `osmKey` = `node:123` / `way:456` / `relation:789` (Phase 3a identity; stable
  restaurantIds arrive in Phase 3b).
- `coordBasis` = NODE / WAY_CENTRE / RELATION_CENTRE.
- `nearestOriginKm` = Haversine km to the nearest coverage origin (G01–G07).
- `minCompoundEdgeM` = metres to the nearest exclusion-compound edge (rounded);
  0 when no edge was measured.

## data/manual_review_queue.txt (output)
One row per record needing a human decision:
```
osmKey|name|lat|lon|reason|nearestCompound|edgeDistanceM
```
- `reason` = `NEAR_COMPOUND_EDGE:<relationId>:<metres>` or
  `APPROX_CENTRE_NEAR_EDGE:<relationId>:<metres>`.
- Review them on the map, then append a row to
  `data/boundary_review_decisions.txt` and re-run.

## data/rejected_restaurants.txt (output)
One row per rejected/excluded record:
```
osmType|osmId|name|reason
```
- `reason` = `INSIDE_OR_ON_COMPOUND:<relationId>` / `REVIEWED_EXCLUDE` /
  `INVALID_COORDINATES` / `OUT_OF_RANGE:<km>` / `MISSING_NAME`.

## data/data_quality_report.txt (output, key=value)
Counters for the honest dataset story (plan Section 20): `raw_records`,
`nodes`/`ways`/`relations`, `malformed`, `missing_name`,
`invalid_coordinates`, `manual_review`, `out_of_range`, `accepted`,
`has_cuisine_tag`, `excluded_by_compound_<relationId>` (one line per compound),
edge-distance bands for outside points (`edge_band_0_5m` … `edge_band_30_60m`,
`edge_band_over_60m`), `accepted_per_origin_<Gxx>`, `accounting_total` and
`accounting_check` (PASS when raw = accepted + review + rejected/excluded).

## data/dataset_metadata.txt (output, key=value)
`generatedAt`, `rawFile`, `osmBase` (from the Phase 2 `_meta.txt`),
`geometryStatus=OSM_SUPPORTED`,
`compounds=4046604,14114109,17087779,13327861`, `settingsFile`, `thresholds`,
`attribution` (© OpenStreetMap contributors, ODbL).

## Geometry note discovered in Phase 3a
KK9 (17087779) and KK13 (14114109) are small pieces of the UM multipolygon:
KK9's outer ring is identical (same 22 vertices) to UM's first outer ring.
That is harmless for exclusion (both are EXCLUDE_ALL), but it means no test
point can be "outside KK9 but not near UM" — the buffer tests therefore use a
UMMC edge (the only compound that is geometrically separate). This matches the
plan's Section 0.5 desk-check note.
