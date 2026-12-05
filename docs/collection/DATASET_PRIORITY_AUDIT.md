# Dataset scope, prioritisation and chain consolidation — read-only audit (1 Dec 2026)

**Status:** owner APPROVED (1 Dec, 22:15): data prioritisation (A+B+D), keep the master dataset and all IDs, proceed with `priority_wave1.csv` and the pilot, brand-level reuse only where branch applicability is confirmed, branch location, zone, contacts, storefront photos, halal and ratings kept separate, collection starts from existing restaurantIds. **Still needs team lead:** brand-grouped frontend display, default main-meal discovery rule (decision 5), any evaluator change for unverified brand prices. Nothing in `data/` or Java was changed. Figures marked **M** are measured from `data/restaurants.txt` (2,248 rows, 37 fields; SHA-256 `b8938fcb…`); figures marked **E** are estimates. Classification uses stored fields only (`establishmentType`, `mealTypes`, `brand`, name); it is not menu truth.

## 1. Measured audit (M)
| Item | Value |
|---|---|
| Outlets | 2,248, all ACTIVE |
| `primaryCategoryId` | C01 462 · C02 156 · C03 139 · C04 48 · C05 150 · C06 424 · S_BAKERY 68 · S_FOODCOURT 77 · **blank 724** (all RESTAURANT, cuisine unknown) |
| `establishmentType` | RESTAURANT 1,410 · CAFE 448 · QUICK_SERVICE 223 · FOOD_COURT 77 · BAKERY 69 · ICE_CREAM 21 |
| `mealTypes` | blank 1,131 · MAIN 819 · DRINK 184 · DESSERT;DRINK 35 · DESSERT 22 · LIGHT 20 · others small |
| Address present | 789 (35%); **1,459 blank (65%)**. Website 209, opening hours 447 |
| OSM `brand` tag | 285 outlets, 50 brand strings (49 after merging "Mixue" and "Mixue Ice Cream & Tea", **alias to verify**) |
| Brands with 2+ outlets | 30 brands, 266 outlets |
| Largest brands | Starbucks 36 · KFC 24 · ZUS Coffee 23 · Mixue 22 · McDonald's 20 · Domino's 18 · Subway 13 · Secret Recipe 12 · Pizza Hut 11 · Coffee Bean 9 · Tealive 9 · Burger King 8 · Chagee 7 · Luckin 7 |
| Repeated names with **no** brand tag | 177 outlets / 85 names (e.g. San Francisco Coffee 7, Uncle Don's 5, Kanna Curry House 4): **chain candidates, unverified** |
| Independent (no tag, name unique) | 1,786 |
| Same normalised name within 60 m (possible duplicate record) | 6 pairs: R01080/R01077 KFC, R00118/R00119 Starbucks, R02097/R01347 TGI Fridays, R01852/R01389, R00178/R00541, R00244/R00783 (needs the existing duplicate review, not auto-merge) |
| Jin Xuan Hong Kong | 2 outlets (R01120, R00623), **neither has a brand tag**: the brand field alone would miss them |

Genuine branch vs duplicate: same brand with different coordinates (> 60 m) is treated as a genuine branch; only same-name pairs within 60 m are duplicate suspects.

## 2. Priority tiers (M, proposed rules; priority = collection effort, never eligibility)
| Tier | Rule | Outlets | Menu units if tagged brands share one menu (upper bound) |
|---|---|---|---|
| A | RESTAURANT, no brand tag, meal types include MAIN or are blank | 1,362 | 1,362 |
| B | QUICK_SERVICE, FOOD_COURT, CAFE with meals or unknown, branded restaurants | 563 | 446 |
| C | ICE_CREAM, BAKERY, or meal types only DRINK / DESSERT | 323 | 204 |
Of tier A, 700 have blank `mealTypes`, 723 have blank category, 183 lie within 1.5 km and 488 within 2.5 km of the nearest origin gate. Tier C outlets stay searchable under the DRINK, DESSERT and SNACK intents.

## 3. Approaches compared
| | Effect | Limits |
|---|---|---|
| A retain all, prioritise | no data loss, flexible | collection list still huge |
| B exclude non-meal types from default main-meal discovery | cleaner results; budgetIntent already separates drink/dessert/snack | needs a default-filter rule and wording; hides drink shops from "all" |
| C permanent reduction | smallest | loses valid outlets and drink/dessert searches; needs scope approval |
| D consolidate chain info, brand-grouped UI | fewer repeated menus | only helps 285 tagged (+177 candidate) outlets; needs per-branch verification |
Your A + B + D preference is sound. Limits: D saves at most **236 of 2,248 menu units (10.5%, E upper bound)** because 1,786 independents dominate; real saving is lower because branch menus and prices differ; brand tags are sparse (Jin Xuan); 65% of outlets lack an address, so matching must use ID and coordinates.

## 4. Brand → outlets → menus (architecture, minimal)
- Keep `restaurants.v2` (37 fields) and every ID. Brand identity stays in the existing `brand` field; a missing or alias brand is fixed in a **separate mapping file** (proposed `brand_map.txt`: restaurantId, brandKey, verifiedBy, checkedAt), not in `restaurants.txt`.
- **No new menu schema needed first.** `price_items.txt` already has `scope` (OUTLET | BRAND | BRANCH_LIST), `scopeNote` and `menuAssetId`. Collect the brand menu once, then **write item rows per verified branch** (own `itemId`, same `dishId`/`menuAssetId`, scope BRAND or BRANCH_LIST). Unverified branches get no rows, so they stay UNKNOWN and are never a guaranteed match.
- Branch-specific: ID, address, coordinates, zone, distance, contacts, hours, storefront photo, Place ID, ratings, halal applicability, prices, tax and service charge (own `price_profile` row).
- Later, only if volume demands it: a `menuProfileId` mapping and a resolver in `EnrichmentService.itemsFor` (small code change, needs approval).
- Budget evaluator today reads rows by `restaurantId`, so replicated rows work with **no change**. Recommended small change (approval needed): outlets whose rows are `scope=BRAND` and branch price not verified are listed in the unconfirmed group with the label "Brand menu price; branch not verified".
- Frontend grouping (Member 1) is a presentation layer over a `brand` key plus the branch list; search filtering stays per physical outlet; a brand card shows only branches that satisfy the user's constraints; ratings, Place ID and carpool requests stay on the physical `restaurantId` (Members 3 and 4).

## 5. Workload (M vs E)
- **M:** 2,248 outlets; 1,786 independent; 285 tagged chain outlets in 49–50 brands; 177 candidate-chain outlets.
- **E upper bound:** 236 fewer menu collections (−10.5%) if every tagged brand shared one menu; **E realistic:** perhaps half of that, to be measured on the pilot.
- Branch-specific verification tasks remain for **every** shared-menu branch (address, prices, charges, halal, photo).
- Wave 1 (below) is 60 independent outlets plus 8 brand menus covering 115 branches (115 lightweight branch checks).

## 6. RestaurantId matching and branch verification
1. Work from the register, never from free-form ChatGPT lists. Each row carries `restaurantId`, OSM id, name, address, coordinates, nearest origin.
2. Match by `restaurantId` first. If only a name arrives and it is repeated (KFC 26), match on coordinates within 60 m **and** address/mall; otherwise quarantine in an "unmatched" sheet for owner review.
3. Never assign evidence by similar name. Never merge or renumber IDs.
4. A shared menu applies to a branch only after a source says so (official brand page, branch menu photo, or staff). Record `verifiedBy`, date.
5. Halal and storefront photos are never copied between branches.
I could not inspect Chihyang's actual mismatches (no data supplied); likely causes are repeated names, blank addresses and name variants. Please send one or two examples.

## 7. Effects on Phase 5 and teams
- Phase 5 and the three owner methods: **no change required**.
- Member 1: optional "Group by Brand" mode and branch picker; Member 2: brand/menu evidence reuse, search, enrichment; Member 3: ratings stay per outlet; Member 4: carpool uses the selected outlet and its zone.

## 8. Decisions for approval
1. Adopt priority tiers A/B/C as collection effort only (A + B + D approach).
2. Brand mapping in a separate `brand_map.txt`; do not edit `brand` in `restaurants.txt`.
3. Replicate verified brand rows per branch (scope BRAND/BRANCH_LIST) instead of a new menu schema.
4. Small evaluator change for unverified brand prices (after Phase 5 gate).
5. Default main-meal discovery excludes tier-C types (approach B), team lead to confirm; tier C stays searchable by intent.
6. Review the 6 duplicate-suspect pairs and the Mixue alias before any merge.
7. Team lead sign-off for Member 1's brand-grouped display.

## 9. Recommendation for the 4 Dec deadline
Do not restructure. Collect the 10 pilot outlets first, then Wave 1 (`priority_wave1.csv`). Keep brand work to documentation and the mapping file; defer UI grouping and any resolver code until after integration.
