# Enrichment Foundation — RESUME prompt (for Codex or any agent; the first agent hit a rate limit mid-run)

Paste after `docs/ilmucode/MASTER_RULES.md`. The repository's `AGENTS.md` applies. AUTONOMY rule applies. **Do not commit, do not push.** End with "Awaiting owner review. Not committed."

## Situation
The task in `docs/ilmucode/ILMUCODE_ENRICHMENT_FOUNDATION.md` (read it fully, with plan `docs/M2_ENRICHMENT_AND_PRICE_PLAN.md` §13.4–13.5 and §14) was started by another agent and stopped mid-run by a rate limit (HTTP 429). Its work is in the **working tree, uncommitted**. Do **not** start over and do **not** delete or rewrite files wholesale. Treat its self-reports as unverified: check everything yourself.

## Step 1 — inspect, do not change
1. `git status --short --branch`, `git diff --stat`. Expected state: modified `RestaurantController.java`, `DatasetInfo.java`, `application.properties` (adds `app.media-dir=../media`), `data/menus.txt` (header only, now `menus.v2`); new files: `config/MediaConfig`, `io/EnrichmentFileManager`, `model/{HalalEvidence,MenuItem,PriceProfile,MenuAsset,StorefrontPhoto,RestaurantContact,EnrichmentSummary}`, `service/{EnrichmentService,HalalResolver,PriceBandClassifier,PriceCalculator}`, four tests (`EnrichmentPriceTest`, `HalalResolverTest`, `EnrichmentLoaderTest`, `EnrichmentEndpointTest`), six header-only data files, `media/.gitkeep`, `docs/MEDIA_GUIDE.md`.
2. Confirm `data/restaurants.txt` is unchanged: SHA-256 `b8938fcb0e2d97798300094ce875c40faf2f97b62f91424f8e4368d08ea9de00`. If it differs, **stop and report**.
3. Line-ending warnings (LF → CRLF) are harmless; do not "fix" them.

## Step 2 — build and test
From `backend/`: `mvn -q compile`, then `mvn -q test`. The last known state: compile clean; the last test run had four failures that the previous agent believed it had fixed (generic `rowsFor` cast replaced by typed per-model methods; halal tier label mapping T1/T2/T3; band-table column order in the test; `/api/price-bands` test expectation) but it never re-ran the suite. Run it, report the exact totals (baseline before this task was **214 tests, 0 failures**) and fix only what fails.

## Step 3 — verify against the prompt (fix gaps; do not touch protected files)
Check each item in the foundation prompt, specifically:
1. Data files exist, header only, with `#schema=<name>.v1|source=Member 2 enrichment` and the plan §14.3 columns; `menus.txt` is `menus.v2` with `minItemName, maxItemName, rangeScope`. `price_profile` uses `serviceChargeMode, serviceChargePct, taxMode, taxPct` (modes INCLUDED / EXCLUDED / ABSENT_VERIFIED / UNKNOWN).
2. Loader: orphan IDs rejected, counted, up to 20 listed; wrong field counts rejected; duplicate `(dishId, variantLabel)` rejected and counted; missing, zero, negative or over-RM2000 price rejected; `price_profile` validator rules (EXCLUDED needs its percentage; a percentage on a non-EXCLUDED mode is rejected; COMPLETE/PARTIAL need item rows; RANGE_ONLY needs a `menus.txt` row); `PRICE_CONFLICT` flagged (item outside its outlet's range, named range item missing, duplicate rows disagreeing) with the outlet treated as UNKNOWN for budget.
3. **Payable price (D-19):** service charge and tax are each calculated on the **listed** price, never on each other: `payable = listed + svc + tax`, `svc = (listed × svcPct + 50) / 100` only when `serviceChargeMode=EXCLUDED`, `tax = (listed × taxPct + 50) / 100` only when `taxMode=EXCLUDED`, `long` arithmetic, half-up per component. Tests must expect **1160** for 1000 + 10% + 6% (never 1166), 1060 for service INCLUDED + tax 6%, 1100 + `CHARGES_NOT_CONFIRMED` for service 10% + tax UNKNOWN, 1106 for 1005 + 10%, 1540 for 1400 + 10%.
4. Bands (listed price, sen): 1000→P1, 1001→P2, 1500→P2, 1501→P3 (also 1550→P3), 3000→P3, 3001→P4, 3090→P4, 5000→P4, 5001→P5, 5050→P5; range 800–2200 → P1;P2;P3; unknown → PX. Only eligible MAIN dishes set bands (cheapest `STANDARD_SINGLE` variant per `dishId`; drinks, snacks, desserts, promos and sharing never; sharing dishes are not divided). Band-only helper is temporary and must **not** implement the owner's `selectSuitablePortion`.
5. Halal resolver tiers: T1 valid unexpired certificate (directory/on-site, number present, `checkedAt` ≤ 180 days); T2 independent evidence; T3 `OSM_TAG` (`yes|only` → INDICATED, `no` → NON_HALAL, `evidenceStatus=OSM_TAG_SUPPORTED`, original tag preserved); higher tier overrides and writes `CONFLICT_REVIEW`; same-tier contradiction → UNKNOWN + review; expired certificate → `CERT_EXPIRED`; never inferred from cuisine or name. Confirm the tier labels (T1 certificate, T2 independent, T3 OSM) in code and tests.
6. Media: `MediaConfig` serves `/media/**` read-only from `app.media-dir`; asset paths must be relative, stay inside the media dir (no `..`), and have a permission that allows hosting or fall back to OFFICIAL_LINK; pages ordered by `pageIndex`. No images added.
7. Endpoints: `GET /api/restaurants/{id}` returns the `enrichment` block (all UNKNOWN with empty files); `GET /api/price-bands` returns **6** rows (P1–P5, PX) with labels and intervals; `/api/dataset/info` has enrichment coverage counts (all 0).
8. Re-export safety test: run the dataset exporter against a **temporary copy** and assert every enrichment file is byte-identical. If missing, add it.
9. No search behaviour change; no edit to Member 1/3/4 files, `CorsConfig`, `pom.xml`; none of the owner-reserved methods (`selectSuitablePortion`, `classifyRange`, `tierFor`) exist anywhere (Phase 5 creates their stubs).
10. `docs/MEDIA_GUIDE.md` exists (compression targets, layout, manifest rules from plan §13.5).

## Report back
Files table (new / modified), test total and exit code, the four earlier failures and how each was resolved, `/api/dataset/info` enrichment counts, `git status --short`, SHA-256 of `restaurants.txt`, any gap from Step 3 that you could not close, and questions only for genuinely uncertain items. Do not commit.
