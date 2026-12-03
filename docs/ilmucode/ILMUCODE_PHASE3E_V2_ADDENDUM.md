# ILMUCODE PHASE 3E (v2) — ADDENDUM

**How to use:** paste `MASTER_RULES.md`, then `ILMUCODE_PHASE3E.md`, then this addendum. Where they conflict, **this addendum wins**. Authority: planning amendments dated 2026-11-30. Stage 1 never changes production data. Stage 2 still needs the exact words `APPROVE 3e PRODUCTION`. Start only after Phase 3c Stage 2 is finished; independent of Phase 3d (but see §5 for the zone column).

## 1. Added protected files
`data/restaurants.txt` and `data/destination_zones.txt` are also byte-identical before and after (print SHA-256). Output stays under `data/dryrun/` and `data/research/`.

## 2. Price bases (one outlet may hold up to three rows)
`MEAL` = single-person main dish range · `ITEM` = a single product (bakery, dessert, snack) · `DRINK` = a single drink. A row never mixes bases. A bubble-tea shop gets `DRINK`; a restaurant gets `MEAL`; a café may hold `DRINK` and `MEAL`. The budget filter (Phase 5) will only compare a user's budget with the basis that matches the requested meal type, so record bases honestly. Group sets, buffets and delivery-only promotions are excluded from `MEAL`.

## 2b. Price evidence source policy (A20, 30 Nov — replaces the allowed-source list in `ILMUCODE_PHASE3E.md`)
- **Accepted `sourceType` in `menus.txt`:** `OFFICIAL_WEBSITE`, `OFFICIAL_MENU`, `OFFICIAL_SOCIAL`, `IN_PERSON_MENU`, `IN_PERSON_RECEIPT`, `INDEPENDENT_WEBSITE` and `INDEPENDENT_MENU` (A21 conditions).
- **`IN_PERSON_RECEIPT`** is valid only when the outlet, at least one item, the price and the date are all established: `itemsSummary` must be non-empty, `checkedAt` a valid date, `checkedBy` set, `sourceRef` = `on-site`, and `evidenceScope` = `OUTLET` (a receipt never fans out to a brand or branch list). Store numbers and a short item note only: **no receipt image, no card digits, no personal data.** Missing any element → row rejected, outlet stays PX.
- **`OSM_TAG` is not accepted in `menus.txt`.** Price-like OSM tags may be listed as research candidates in `data/research/osm_price_candidates.csv` (`restaurantId|osmKey|tag|value|foundAt|status`, status `UNVERIFIED`). The loader rejects `sourceType=OSM_TAG` with the counted reason `OSM_TAG_NOT_INDEPENDENT`; a candidate is promoted only by a new row from an accepted source above.
- **Always rejected:** Google `priceLevel` or "$$", delivery platforms, review sites, blogs, user-generated content, aggregators, anything unattributable. Never fabricate or estimate a price.
- **Tests added:** each accepted type loads; `IN_PERSON_RECEIPT` without `itemsSummary` or with `BRAND` scope is rejected; `OSM_TAG` is rejected with the counted reason; a candidate file never changes `priceKnown`; no network access.

## 3. Evidence scope and chain pricing (efficient expansion, still evidence-based)
`evidenceScope` ∈ `OUTLET` (this outlet's own menu), `BRAND` (the brand's official Malaysia menu applies to every listed branch), `BRANCH_LIST` (applies only to the `restaurantId`s listed in `scopeRestaurantIds`).
- Add `data/research/brand_price_evidence.csv`: `brandKey|brandName|priceBasis|minRM|maxRM|sourceType|sourceRef|checkedAt|checkedBy|pricingScopeNote|notes`. A brand row may be applied to an outlet **only if all hold**: the outlet's OSM `brand` or `brand:wikidata` tag (or an exact normalised-name match recorded in `data/research/brand_aliases.csv` and approved by the owner) equals `brandKey`; the official page says the prices apply to Malaysia or to that outlet; no evidence of branch-specific pricing. Otherwise reject and keep `PX`.
- The loader fans a brand row out to matching outlets as separate `menus.v2` rows with `evidenceScope=BRAND` and the same `sourceRef`. The dry-run report lists every fan-out so the owner can sample-check it. Never fan out on a name match alone or on a "similar" brand.
- `menus.v2` columns stay `restaurantId|priceBasis|minRM|maxRM|sourceType|sourceRef|checkedAt|checkedBy|evidenceScope|itemsSummary`, plus the new last column `scopeNote` (free text, may be empty). Keep reading v1 and v2-without-`scopeNote`.

## 4. Sample (replaces the 50-outlet rule; owner chose 30–50)
**Amended 30 Nov (A20): the strata and chain cap in `docs/PHASE3E_SAMPLE_DESIGN.md` govern selection (local meals 10/2, Mamak 4/2, Western 5/2, fast food 5/2, international 6/2, desserts 3/2, beverages and cafés 7/3 as primary/reserves; at most 13 chain outlets). The "4 per primary category" floor below is a report check only, because desserts has 3.**
Select **40 outlets + 15 reserves**, deterministic, ties by `restaurantId`: at least 4 per primary category C01–C06 where available, a spread of seven-origin distance bands, a mix of chains and independents, and (once Phase 3d has run) a spread of destination zones. Prefer outlets with an official website tag, but keep at least 8 independents without one so the report shows the real `NO_OFFICIAL_SOURCE` rate. Add up to 5 high-footprint chains (e.g. brands with many branches in `candidates_identified.txt`) because one brand source can cover many outlets. Report composition and limits; this is a starting sample, not a statistical estimate.

## 5. Zone column
If `data/dryrun/phase3d_zone_assignments.txt` exists, add `zoneId` to the sample and the worksheet for stratification only. If not, use `Z99`. Never read or write production zone data here.

## 6. Extra report sections
- **Coverage arithmetic:** `priceKnown` outlets as a share of 2,248, split `OUTLET` vs `BRAND` fan-out, by basis, by primary category, by zone (if known).
- **Budget-match simulation (dry run, no UI):** for thresholds RM10, RM15, RM20 and RM30, count (a) outlets whose known price range is entirely ≤ threshold (`EXACT`), (b) outlets whose range overlaps the threshold (`PARTIAL`), (c) outlets with `PX` (`UNKNOWN`). State plainly that `UNKNOWN` outlets can never satisfy an exact budget request, and that they appear only as a clearly labelled "price not verified" alternative.
- **Expansion estimate:** rows completed per hour if the owner reports it; the number of additional brands needed to lift `priceKnown` by 5 percentage points; the rejected/`BLOCKED` reasons.
- **Never-fabricate audit:** list any row whose `sourceType` is not in the allowed set (expect none) and prove no `priceLevel` or delivery-platform value was read.

## 7. Added tests
Brand fan-out only on exact `brand`/`brand:wikidata` or approved alias · fan-out refused when the page says outlet-specific pricing · one row per `restaurantId`+basis (three bases allowed) · budget-simulation counts on a fixture (EXACT/PARTIAL/UNKNOWN) · `scopeNote` optional and backward compatible · sample selector honours per-category minimums and reserves · `BRANCH_LIST` applies only to listed ids · `restaurantId` set and protected hashes unchanged · no network access in any test.

## 8. Finish
Same as Phase 3E §7, plus the SHA-256 table for the added protected files. End with **"Awaiting owner review. Stage 2 not run. Not committed."**
