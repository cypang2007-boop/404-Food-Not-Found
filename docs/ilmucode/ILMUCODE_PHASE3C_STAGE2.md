# ILMUCODE PHASE 3C — STAGE 2 (PRODUCTION EXPORT)

Paste after `docs/ilmucode/MASTER_RULES.md`. Owner approval recorded: **APPROVE 3c PRODUCTION** (given 2026-11-30 after review of the R2 dry-run report). Java only; plain arrays + counters; Javadoc with Precondition/Postcondition; no streams, lambdas, `var`, records. Do not touch other members' files.

## 0. Scope (nothing else is approved)
Write the classified dataset into production using the **already-reviewed R2 rules, unchanged**. Do not add mapping rows, keywords or rules in this stage (the R3 round is separate and needs its own dry run).

## 1. Protected files (print SHA-256 before and after; must be identical)
`data/candidates_identified.txt`, `data/restaurant_id_registry.txt`, `data/geo_settings.txt`, `data/dedup_settings.txt`, `data/duplicate_decisions.txt`, `data/destination_zones.txt`, `data/menus.txt`, `data/food_categories.txt`, `data/cuisine_mapping.txt`, `data/name_keyword_mapping.txt`.
Never run `--dedup-and-id`. `restaurantId` never changes. Do not commit.

## 2. Build
- Add importer mode `--classify-and-export` (existing modes untouched). It reads `data/candidates_identified.txt` and the three mapping files, applies the same `RestaurantClassifier`/`CardLabelBuilder`/`ZoneAssigner` code as the dry run, and writes **`data/restaurants.txt`** (schema `restaurants.v2`, columns exactly as plan §20; UTF-8; `|` and `;` separators; every field escaped).
- Zone column = `Z99` for every outlet (no zones approved yet); price column = `PX` (`priceKnown=false`) for every outlet. Say so in the report.
- Write atomically (temp file, then replace). If `data/restaurants.txt` already exists, keep `data/restaurants.txt.bak` first.
- Append a `[classification]` section to `data/data_quality_report.txt` (keep `data/data_quality_report.txt.bak` first): row counts, the category/evidence/card-label headline numbers, and "zones=Z99, prices=PX". This is the only change allowed to that file, and it is append-only.
- Custom exceptions for bad rows (skip + count). A record is never dropped.

## 3. Acceptance checks (all must PASS or you stop and report)
1. Rows in `restaurants.txt` = 2,248 and the `restaurantId` set equals the registry's ACTIVE set (read-only compare).
2. `restaurants.txt` category, evidence and card-label columns are **identical in content** to `data/dryrun/phase3c_dryrun_classified.txt` for every outlet (diff the shared columns; report any difference, expect none).
3. Headlines match the R2 report: with_at_least_one_primary=1,524; with_no_primary_category=724; C01=488, C02=174, C03=223, C04=74, C05=154, C06=496; S_CAFE=448; S_BAKERY=81; S_FOODCOURT=77; zero-label cards=0.
4. No restaurant appears twice; no row has an empty `restaurantId` or name.
5. Round trip: load `restaurants.txt` back through the existing reader/writer and write again; the two files are byte-identical.
6. Two consecutive runs give byte-identical `restaurants.txt`.
7. Protected-file SHA-256 identical before and after.
8. `cd backend && mvn -q test; echo "EXIT: $?"` passes (add tests for the export mode, atomic write, round trip, append-only report).

## 4. Finish
Report: files created/changed, test count and exit code, SHA-256 table, the five acceptance results, the headline numbers, anything unsure. End with **"Awaiting owner review. Not committed."**
