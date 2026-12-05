# Phase 3b file formats (Member 2)

All files are UTF-8 text under `data/`. First line is `#schema=...`; the second
line is the column header. Field separator `|`; values escaped with
`util/TxtCodec.java` (`\|`→`\p`, `;`→`\s`, `\`→`\\`, newline→`\n`). The list
separator inside a field is `;`. Empty field = unknown/absent.

## data/dedup_settings.txt (input, hand-written)
Key=value lines, `#` comments. Thresholds:
```
autoMergeM=25     # equal normalized names within this distance merge automatically
candidateM=30     # within this distance, similar names are flagged for review
similarity=0.8    # name similarity (1 - levenshtein/maxLength) threshold
```
Missing file or key stops the pipeline with `DatasetException`.

## data/duplicate_decisions.txt (input, human-edited)
Header + one row per decision. A decision resolves a flagged pair on rebuild:
```
osmKeyA|osmKeyB|decision|evidence|checkedAt|checkedBy
node:7141367085|node:6482303686|MERGE|same outlet checked on map|2026-11-30|JC
```
`decision` is `MERGE` (the pair becomes one record) or `KEEP_BOTH` (both stay).

## data/restaurant_id_registry.txt (output, kept forever)
`osmKey|restaurantId|status|firstSeen|lastSeen|aliasOf`
- `restaurantId` = `R` + 5 digits (`R00001`). NEVER regenerated from scratch;
  the number is the outlet's permanent identity (Member 3's reviews point at it).
- `status`: `ACTIVE` (seen in the latest build) / `MISSING_IN_SOURCE` (not seen
  in the latest build; kept forever, hidden from search) / `RETIRED` (human-only
  edit; the number is never reused for a different outlet).
- `aliasOf`: set on rows that were merged into another record or re-identified
  under a new osmKey; holds the winner's restaurantId.
- An ID number is never reused; `nextId = highest existing + 1`.

## data/candidates_identified.txt (output)
`restaurantId|osmKey|name|lat|lon|coordBasis|amenity|shop|cuisineRaw|brand|address|openingHoursRaw|website|dietHalal|dietVegetarian|aliases|nearestOriginId|nearestOriginKm|minCompoundEdgeM`
- Same columns as `candidates_accepted.txt` with `restaurantId` first and
  `aliases` (the `;`-separated osmKeys merged into this record) added; the
  three Phase 3a trailing columns are carried over unchanged.

## data/duplicate_review_queue.txt (output)
`osmKeyA|osmKeyB|nameA|nameB|metres` — one row per pair flagged as
DUPLICATE_CANDIDATE. Review each pair on the map, then add a row to
`data/duplicate_decisions.txt` and re-run `--dedup-and-id`.

## Appended to data/data_quality_report.txt
`exact_osm_duplicates`, `auto_merged`, `duplicate_candidates_flagged`,
`distinct_brands_with_branches`, `new_ids`, `reused_ids`, `reidentified_ids`,
`missing_in_source`, `identified_total`. Sum check:
`identified_total = accepted - auto_merged`.

## ID stability rules (plan Section 12)
1. Assignment order is the osmKey order (sorted), never the input array order:
   shuffled input gives identical IDs.
2. Every previously-ACTIVE row is demoted to MISSING_IN_SOURCE before the
   assignment loop and re-activated when seen — so removals are detected even
   on a same-day rebuild, and re-identification (running inside the loop) can
   see the rows that went missing.
3. Alias rows (aliasOf set) are re-registered by their winner every build and
   are exempt from demotion.
4. Re-identification = same normalized name within 30 m of a missing row
   (name + coordinates from the previous `candidates_identified.txt`).
