# ILMUCODE PHASE 3E — Menu and Price Evidence Enrichment

Paste after `docs/ilmucode/MASTER_RULES.md`. Authority: plan v1.6 (A18, §15.1, §15.2, §15.6), `AGENTS.md`, Framework V5. Java only; plain arrays + counters; Javadoc with Precondition/Postcondition; W1–W10 topics visible; no streams, lambdas, `var`, records. Do not touch other members' files.

**Start condition:** after Phase 3c R2 delivers its dry run. Can run before or after Phase 3d (they are independent). One writing agent at a time. Stage 1 never changes production data.

## 0. HARD GATE (dry run only)
- Write only under `data/dryrun/`, `data/research/`, and the new code/test/doc files named below.
- **Protected, byte-identical before and after (print SHA-256):** `data/candidates_identified.txt`, `data/restaurant_id_registry.txt`, `data/geo_settings.txt`, `data/dedup_settings.txt`, `data/duplicate_decisions.txt`, `data/data_quality_report.txt`. `data/menus.txt` stays header-only until Stage 2.
- Never run `--dedup-and-id`. Do not commit. `restaurantId` never changes.
- Stage 2 (loading approved rows into production output) starts only after the owner writes exactly: `APPROVE 3e PRODUCTION`.

## 1. Rules that never bend
- **Never fabricate a price.** No averages, guesses, or "typical" values. No price from a restaurant name, brand reputation, or a similar outlet.
- **Never convert Google `priceLevel` (or any "$$" symbol) into RM.** Never call Google Places in this phase.
- Allowed `sourceType` values: `OFFICIAL_WEBSITE` (the restaurant's or brand's own site, including an official online menu or PDF), `OFFICIAL_SOCIAL` (the restaurant's own verified page), `OFFICIAL_MENU` (menu posted by the restaurant), `IN_PERSON_MENU` (menu seen on site, with the checker's initials and date), `INDEPENDENT_WEBSITE` and `INDEPENDENT_MENU` (A21 conditions). **Rejected:** delivery platforms (GrabFood, foodpanda, ShopeeFood, etc.), review sites, Google, user-generated content, and anything unattributable. Other independent pages are conditional under A21.
- A price row needs: `restaurantId`, `priceBasis`, `minRM`, `maxRM`, `sourceType`, `sourceRef` (URL or "on-site"), `checkedAt` (ISO date), `checkedBy`. Anything missing → the row is rejected and the outlet stays `PX` (`priceKnown=false`).
- **Compliance for any automated page fetch:** only the official website URL from the OSM `website` / `contact:website` tag; respect `robots.txt`; honour site terms; one request per host at most every 3 seconds; identifiable `User-Agent`; HTML text only (no images, no crawling beyond the single menu page the owner chose); store **only** numbers, a short item note and the URL. Do not copy full menus, photos or text into the repo (copyright). If a site blocks automated access, record `BLOCKED` and leave the outlet for manual checking. Never bypass a block, a login or a paywall.
- Price semantics: `MEAL` = range of typical single-person main dishes (cheapest to most expensive main, excluding group sets, drinks, sides, promotions); `DRINK` = typical single drinks (cafés, tea shops); `ITEM` = a single product (bakery, dessert). Record whether the page says prices include/exclude SST in `itemsSummary`.
- Chain pricing: a brand's official menu may be used for a specific outlet **only** if the page says prices apply to Malaysia/that outlet; mark `evidenceScope=BRAND`, otherwise `OUTLET`. If unsure → reject and keep `PX`.

## 2. Stage A — Representative sample (code + file)
Add `pipeline/PriceSampleSelector.java` and mode `--price-sample`. From `candidates_identified.txt` (and the R2 dry-run classification if present), pick **50 outlets** deterministically (ties by `restaurantId`), written to `data/dryrun/phase3e_sample_candidates.txt` with columns `restaurantId|name|categories|nearestOriginId|nearestOriginKm|websiteUrl|brand|reasonSelected`:
- at least 5 per primary category C01–C06 where available, spread across the seven origins and distance bands;
- prefer outlets that already have a `website`/`contact:website` tag (official evidence is easier) and a mix of chains (published menus) and independents;
- include a list of **20 reserve outlets** in case some have no usable official source.
Report the sample composition table and its limits (it is a starting sample, not statistically representative of all 2,248).

## 3. Stage B — Evidence collection (human-assisted, outside ILMUCode's writes)
ILMUCode does **not** scrape or guess. Provide `data/research/price_evidence_worksheet.csv` (header + one row per sample outlet, empty price columns) with the columns of `menus.txt` plus `status` (`FOUND` / `NO_OFFICIAL_SOURCE` / `BLOCKED` / `NEEDS_ONSITE`) and `notes`. The owner (or Claude, using public web research and official pages only) fills it, row by row, with the exact figures seen and the source. Document this procedure in `docs/ilmucode/PHASE3E_PRICE_EVIDENCE_GUIDE.md` (how to read a menu, the three bases, rejected sources, how to record SST, example rows that are clearly labelled synthetic).

## 4. Stage C — Loader, validator, band calculator (code)
Add `pipeline/MenuEvidenceLoader.java` (reads the worksheet or `menus.txt`) and `pipeline/PriceBandCalculator.java`; mode `--price-dry-run`.
- `menus.txt` schema `menus.v2`: `restaurantId|priceBasis|minRM|maxRM|sourceType|sourceRef|checkedAt|checkedBy|evidenceScope|itemsSummary`. Keep reading `menus.v1`.
- Validation (each failure is a skipped, counted row with a reason): `restaurantId` exists as ACTIVE in the registry (read-only); basis ∈ MEAL, ITEM, DRINK; `0.5 ≤ minRM ≤ maxRM ≤ 500`; `sourceType` in the allowed list (reject the banned types explicitly); `checkedAt` is a valid date, not in the future; flag `STALE` if older than 180 days; one row per `restaurantId` + basis (duplicates → report, keep none until resolved); `sourceRef` non-empty and, for web sources, an `https://` URL.
- Bands per §15.1: `priceBandIds` = every band overlapping `[min, max]` (RM8–15 → P1, P2); no evidence → `PX`, `priceKnown=false`.
- Dry-run outputs under `data/dryrun/`: `phase3e_price_loaded.txt` (valid rows with bands), `phase3e_price_rejected.txt` (rows and reasons), `phase3e_price_report.txt`.

## 5. Report (denominator 50 for the sample, 2,248 for the whole dataset)
Sample composition; status counts (`FOUND`, `NO_OFFICIAL_SOURCE`, `BLOCKED`, `NEEDS_ONSITE`); valid vs rejected rows with reasons; band distribution among valid rows; `priceKnown` outlets as a share of 2,248 (will be small, say so); rows flagged `STALE` or `BRAND` scope; the list of outlets still `PX`; how long the manual work took per row (if the owner reports it), to plan expansion; protected-file hash check; and uncertainty notes.

## 6. Tests
Parse v1 and v2 rows · each rejection reason (banned source type, missing field, min>max, out-of-range RM, future date, unknown restaurantId, duplicate row) · band overlap cases (RM8–15 → P1+P2; exactly 10 → P1; 10.01 → P2; 50 → P4; 50.01 → P5) · missing evidence → PX/priceKnown=false · `STALE` flag · `GOOGLE_PRICE_LEVEL` and delivery-platform sources rejected · sampler is deterministic and picks reserves · loader never writes outside `data/dryrun/` · protected files unchanged · `restaurantId` set unchanged.

## 7. Run and finish
`cd backend && mvn -q test; echo "EXIT: $?"`; run `--price-sample`, then (once the owner returns the filled worksheet) `--price-dry-run` twice and show identical outputs; show the SHA-256 check. Finish with: files created/changed, test result, report headlines and "Awaiting owner review. Stage 2 not run." **Do not commit.**
