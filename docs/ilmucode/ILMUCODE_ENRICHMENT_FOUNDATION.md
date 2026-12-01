# ILMUCode — Enrichment Foundation (DRAFT rev 3.1 — paste only when the owner approves the implementation stage)

Paste after `docs/ilmucode/MASTER_RULES.md`. Read `docs/M2_ENRICHMENT_AND_PRICE_PLAN.md` §2, §3, §7, §8 and **§13.4–13.5 and §14 (revision 3 supersedes §13.2/§13.3 and older text)** first. AUTONOMY rule applies. Do not commit. End with "Awaiting owner review. Not committed."

## Goal
Add the code that **loads, validates and serves** the new enrichment data (halal, item prices, menu pages, storefront photos, contacts), plus the price-band classifier. No real data is collected or written in this task: create the files with their schema line and header only, and test with fixtures.

## Hard rules
1. `restaurants.txt` (37 fields), `restaurant_id_registry.txt`, the candidates files, mapping files, `reference_points.txt`, `geo_settings.txt`, `destination_zones.txt` are **read-only**. No exporter writes any enrichment file.
2. Every enrichment row is keyed by an existing `restaurantId`. Unknown IDs are **orphans**: reject the row, count it, list up to 20 in the load report. Wrong field count: reject and count.
3. Empty / missing = UNKNOWN. Never invent or default a halal status, price, phone or menu.
4. Halal (plan §13.4). Evidence tiers: T1 = `HALAL_DIRECTORY`/`CERTIFICATE_ON_SITE` with non-empty `certificateNo`, `validUntil` empty-or-≥ today, `checkedAt` within 180 days → `HALAL_CERTIFIED`; T2 = `OFFICIAL_WEBSITE`, `OFFICIAL_SOCIAL`, `IN_PERSON_SIGNAGE`, `MENU_CONTENT` → `HALAL_INDICATED` or `NON_HALAL`; T3 = `OSM_TAG`: `diet:halal=yes|only` → INDICATED, `diet:halal=no` → NON_HALAL, always `evidenceStatus=OSM_TAG_SUPPORTED`, never reported as verified; keep `originalTag`, source and date. Missing → UNKNOWN. A higher tier overrides a lower one; the contradicted lower row is written to the review report as `CONFLICT_REVIEW`. Contradiction inside one tier → UNKNOWN + `CONFLICT_REVIEW`. Expired certificate is not T1 → `CERT_EXPIRED` flag. Never derive halal from cuisine, name, category or `VEGETARIAN_OPTIONS_OSM`. Resolver output: status, tier, sourceType, evidenceStatus, reviewFlags.
5. Prices (plan §14.3): all comparisons in integer sen. Bands (D-2) on the **listed** price of eligible MAIN dishes (cheapest suitable portion per dish): P1 0–1000; P2 1001–1500; P3 1501–3000; P4 3001–5000; P5 >5000; PX unknown. Drinks, snacks, desserts, promos and sharing dishes never set bands; sharing dishes are not divided. Dish rows win over `menus.txt` range rows. Payable price (D-15/D-19, plan §14.3): service charge and service tax are **each calculated on the listed price**, never on each other. `payableSen = listedSen + svc + tax` with `svc = (listedSen × serviceChargePct + 50) / 100` only when `serviceChargeMode=EXCLUDED`, `tax = (listedSen × taxPct + 50) / 100` only when `taxMode=EXCLUDED` (long arithmetic, half-up per component, no 5-sen rounding). INCLUDED and ABSENT_VERIFIED add 0; UNKNOWN adds 0 and sets `CHARGES_NOT_CONFIRMED`. Never assume a rate. Keep this in one function, `PriceCalculator.payableSen(int listedSen, ChargeMode svcMode, int svcPct, ChargeMode taxMode, int taxPct)`.
6. FOP: arrays + counters (no Collections for objects), custom exceptions, Javadoc with Precondition/Postcondition, hand-written sort where sorting is needed, UTF-8 TXT, `TxtCodec`.
7. No edits to Member 1/3/4 files, `CorsConfig`, `pom.xml`. A new Member 2 config class may serve `/media/**` read-only from `app.media-dir` (default `../media`); adding that one line to `application.properties` is pre-approved. Create `media/.gitkeep` and `docs/MEDIA_GUIDE.md` (compression targets, folder layout, manifest rules from plan §13.5). Do not add any image.

## Files
| File | Action |
|---|---|
| `data/price_items.txt` | **Restructured** per plan §14.3: one row per dish variant (`itemId, restaurantId, dishId, dishName, dishType, mealType, variantLabel, portionClass, portionEvidence, servesPeople, priceSen, isPromo, promoUntil, scope, scopeNote, sourceType, sourceRef, menuAssetId, checkedAt, checkedBy`). Header only |
| `data/price_profile.txt` (new) | `restaurantId, priceCompleteness, serviceChargeMode, serviceChargePct, taxMode, taxPct, sourceRef, checkedAt, checkedBy, note`; modes INCLUDED/EXCLUDED/ABSENT_VERIFIED/UNKNOWN. Header only; validator rules in plan §14.3 |
| `data/dietary_evidence.txt` (+`originalTag`,`evidenceStatus`,`reviewFlag`), `data/menu_assets.txt`, `data/storefront_photos.txt`, `data/restaurant_contacts.txt` | Create with `#schema=<name>.v1|source=Member 2 enrichment` + header, **no data rows**. `menu_assets` completeness is about photos only and independent of `price_profile` |
| `data/menus.txt` | Currently `menus.v1`, header only. Extend the header to `menus.v2` by adding `minItemName, maxItemName, rangeScope(COMPLETE_MENU_RANGE|PARTIAL_ITEMS_RANGE)` (no data rows exist; the importer only counts rows). A range row without both item names is rejected |
| `model/HalalEvidence`, `MenuItem` (one price_items row), `PriceProfile`, `MenuAsset`, `StorefrontPhoto`, `RestaurantContact`, `EnrichmentSummary` | Create |
| `io/EnrichmentFileManager.java` | Load + validate all seven files (`menus.txt` included); validate `price_profile` completeness against item/range rows (§13.2); validate that `menu_assets`/`storefront_photos` paths are **relative**, stay inside `app.media-dir`, and (when the file exists) have a `permission` that allows `HOSTED_MEDIA`, else force `OFFICIAL_LINK`; per-file load stats (loaded, rejectedFieldCount, orphans, conflicts) |
| `service/PriceCalculator.java` | Pure integer functions: `payableSen(...)` (rule 5), min/max helpers. **No budget logic and no portion selection here**; both belong to Phase 5. For bands only, use a **temporary band-only** helper that takes the cheapest `STANDARD_SINGLE` MAIN variant per `dishId` and is replaced by Phase 5's `MealPortionSelector` |
| `service/PriceBandClassifier.java` | Pure functions: `bandFor(int sen)`, `bandsForRange(int minSen, int maxSen)`, `rangeFromItems(...)` |
| `service/HalalResolver.java` | Rule 4 → one status per outlet + source + reason |
| `service/EnrichmentService.java` | Joins enrichment to restaurants by ID (sorted-ID index from `RestaurantManager`), builds the `enrichment` block |
| `controller/RestaurantController.java` | `GET /api/restaurants/{id}` adds `enrichment` (plan §8); `GET /api/price-bands`; `/api/dataset/info` adds coverage counts per enrichment field |
| `config/MediaConfig.java` | Read-only `/media/**` from `app.media-dir` |
| Tests + fixtures | See below |

Do **not** change search behaviour in this task (Phase 5 does that).

## Tests (fixtures only)
- Each file: valid row loads; wrong field count rejected; orphan ID rejected and listed.
- Halal: certified valid → CERTIFIED; certified expired → INDICATED only if another indicated row exists, else UNKNOWN; OSM tag → INDICATED; NON_HALAL + INDICATED → UNKNOWN + conflict counted; no rows → UNKNOWN.
- Bands (sen): 1000→P1, 1001→P2, 1500→P2, 1550→P3, 3090→P4, 5050→P5; range 800–2200 → P1;P2;P3; DRINK only → meal PX; promo-only → PX; SHARED 4000 / servesPeople 4 → 1000 → P1.
- Item rows override a `menus.txt` range for the same basis.
- Payable price (all on the listed price): 1000 + service 10% EXCLUDED + tax 6% EXCLUDED → **1160** (not 1166); service INCLUDED + tax 6% EXCLUDED → 1060; service 10% EXCLUDED + tax UNKNOWN → 1100 and `CHARGES_NOT_CONFIRMED`; 1005 + service 10% → 1106 (half-up); both ABSENT_VERIFIED or INCLUDED → listed; 1400 + 10% → 1540.
- `price_profile` validator: EXCLUDED without its percentage rejected (and a percentage on a non-EXCLUDED mode rejected); COMPLETE/PARTIAL without item rows rejected; RANGE_ONLY without a `menus.txt` row rejected. `price_items` loader: duplicate `(dishId, variantLabel)` rejected and counted; missing price rejected; zero/negative/over-RM2000 rejected; variants of one dish share `dishId`. Conflict check: an item priced outside its outlet's `menus.txt` range, a missing named range item, or duplicate rows with different prices → `PRICE_CONFLICT` in the review report, outlet treated as UNKNOWN for budget until resolved.
- Bands: S 500 SNACK_SIZE + R 900 STANDARD + L 2000 SHARING → only 900 counts → P1.
- Halal tiers: OSM `no` → NON_HALAL with OSM_TAG_SUPPORTED; valid certificate + OSM `no` → CERTIFIED + `CONFLICT_REVIEW`; expired certificate + OSM `yes` → INDICATED + `CERT_EXPIRED`; two T2 rows disagree → UNKNOWN + review; original tag preserved.
- Media validation: absolute path, `..` escape, missing permission → rejected or forced to OFFICIAL_LINK; multiple pages ordered by `pageIndex`.
- Re-export safety: a test that runs the dataset exporter against a temp copy and asserts all enrichment files are byte-identical.
- `/api/restaurants/{id}` returns `enrichment` with UNKNOWN everywhere for an outlet with no rows; `/api/price-bands` returns 6 rows; `enrichment.price` also carries `completeness`, `taxMode`, `taxKnown`.
- Full suite stays green (baseline 214).

## Report back
Files table; test total and exit code; `/api/dataset/info` enrichment coverage (all 0 with empty files); `git status --short`; protected files unchanged (SHA-256 of `restaurants.txt`); questions only for genuinely uncertain items.
