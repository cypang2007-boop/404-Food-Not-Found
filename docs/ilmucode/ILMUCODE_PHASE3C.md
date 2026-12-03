# ILMUCODE PHASE 3C — Evidence-aware classification, zones, price evidence

Paste this AFTER `docs/ilmucode/MASTER_RULES.md`. Authority: plan `docs/MEMBER2_IMPLEMENTATION_PLAN.md` v1.5 (A17, revised D3, §8, §14–16, §19–20, Phase 3c), `AGENTS.md`, Framework V5.
Branch: `feature/restaurant`. Java only. Plain arrays + counters (no Collections for application objects). Do not touch other members' files.

## 0. Read first (no edits yet)
1. `AGENTS.md`, `docs/ilmucode/MASTER_RULES.md`, plan §0.5 (A17), §14, §15.3, §16.1.
2. `util/TxtCodec.java` (exact escaping scheme), `util/TextNormalizer.java`, `pipeline/Deduplicator.java`, `util/DatasetImporter.java` (existing modes must keep working).
3. `data/candidates_identified.txt` header and 20 sample rows. Note: cuisine values appear escaped (e.g. `ice_cream\sbubble_tea`). **Decode with TxtCodec before splitting on `;`.**
4. Run `cd backend && mvn -q test; echo "EXIT: $?"` and record the baseline (103 tests expected).

## 1. HARD GATE — this session is a DRY RUN
- Write **only** under `data/dryrun/` and the new mapping/data files listed in §2.
- **Do NOT modify:** `data/candidates_identified.txt`, `data/restaurant_id_registry.txt`, `data/geo_settings.txt`, `data/dedup_settings.txt`, `data/duplicate_decisions.txt`, `data/data_quality_report.txt`, any `.bak`, `Restaurant.java`, or any other member's file.
- **Do NOT run** `--dedup-and-id` or any mode that writes the registry or production files.
- Before and after the dry run, print SHA-256 of the protected files above and show they are identical.
- Stage 2 (production output) starts **only** after the owner writes exactly: `APPROVE 3c PRODUCTION`.

## 2. Build (Stage 1)
New data files (inputs, versioned with `#schema=...vN` first line, UTF-8, `|` separator, `;` list separator):
- `data/food_categories.txt` — schema v2, rows exactly as plan §14.1 (IDs C01–C06, S_CAFE, S_BAKERY, S_FOODCOURT, S_LIGHT, S_OTHER, ALL; new full + short labels).
- `data/cuisine_mapping.txt` — schema v2, initial draft exactly as plan §14.2 (columns `rawTag|cuisineLabel|categoryIds|mealTypes|dishTypes|ruleId`).
- `data/name_keyword_mapping.txt` — columns `ruleId|keyword|dimension|label|categoryIds|mealTypes|dishTypes|action`. Seed (propose nothing else without approval):
  - APPLY: N01 sushi→Japanese C05 MAIN SUSHI; N02 ramen→Japanese C05 MAIN NOODLES; N03 mamak→Mamak C01 MAIN; N04 pizza→Pizza C02 MAIN PIZZA; N05 burger→Burger C02 MAIN BURGER; N06 steak→Steakhouse C02 MAIN STEAK; N07 korean→Korean C05; N08 japanese→Japanese C05; N09 thai→Thai C05; N10 coffee→Coffee C06 DRINK; N11 bubble tea / boba→Bubble tea C06 DRINK; N12 ice cream / gelato→Ice cream C06 DESSERT; N13 cendol / bingsu / waffle→Dessert C04 DESSERT.
  - REPORT_ONLY (match and count, never applied): nasi kandar, tomyam / tom yam, cafe / kafe, bakery / bake, kopitiam, restoran, chicken, nasi, mee, wok.
- `data/destination_zones.txt` and `data/menus.txt` — header-only if they do not exist (formats: plan §13 and §15.2). Do not invent zone polygons or prices.

New code (Javadoc with Precondition/Postcondition on key methods; W1–W10 topics visible; no streams, lambdas, `var`, records):
- `model/FoodCategory.java`, `model/DestinationZone.java`.
- `pipeline/RestaurantClassifier.java` — implements plan §14.3 rules 1–12 exactly. Evidence constants: `VERIFIED`, `OSM_TAG_SUPPORTED`, `NAME_INFERRED`, `UNKNOWN`. Per-value evidence arrays aligned with `categoryIds`, `cuisines`, `dishTypes`, `mealTypes`; `nameHints` as `ruleId:keyword`.
- `pipeline/CardLabelBuilder.java` — up to 5 distinct labels, never padded, name-based labels marked "Likely — not verified".
- `pipeline/ZoneAssigner.java` — ray-casting point-in-polygon (reuse `GeographyUtils`), lower precedence wins on overlap, no polygon → `Z99`, never snap to nearest. With an empty zones file every outlet is `Z99`; report that honestly.
- `util/DatasetImporter` — add mode `--classify-dry-run` only. Existing modes untouched.
- Unknown/unmapped input must never throw away a record; bad rows are skipped and counted (custom exception per MASTER_RULES).

Dry-run outputs (all under `data/dryrun/`, regenerated each run, never read by production code):
- `phase3c_dryrun_classified.txt` — one row per outlet: `restaurantId|name|establishmentType|categoryIds|categoryEvidence|cuisines|cuisineEvidence|dishTypes|mealTypes|nameHints|zoneId|priceBandIds|cardLabels|flags`.
- `phase3c_dryrun_report.txt` — see §3.

## 3. Dry-run report (plain `metric=value` plus small tables; every count states its denominator)
Denominator = 2,248 identified outlets. Keep **tag counts** and **final membership** in separate sections.
1. Reconciliation: rows read, classified rows written, restaurantId set identical to the identified file (PASS/FAIL).
2. Unique outlets per category C01–C06, S_CAFE, S_BAKERY, S_FOODCOURT, S_LIGHT, S_OTHER (overlap allowed); outlets with ≥1 primary category; outlets with none (still in All Food).
3. Evidence levels per dimension (category, cuisine, dish, meal): counts of `OSM_TAG_SUPPORTED`, `NAME_INFERRED`, `UNKNOWN`, `VERIFIED`.
4. Overlap matrix of C01–C06 (pair counts) and the 15 most common category combinations.
5. Specific checks: cafés in C06 (expect every `amenity=cafe`); burger → C02 only vs C02+C03; generic Chinese/Indian → C01 counts; `ice_cream` C06/C04 overlap; bakery/pastry-only → S_BAKERY; C04 total.
6. Name inference: outlets that gained a category only from a name, per ruleId; **ambiguous keywords**: every REPORT_ONLY keyword with match counts and up to 10 example names; APPLY keywords that matched outlets already having a conflicting tag (list up to 10 examples each).
7. Conflicts: outlets whose tag evidence points to different categories than generic mapping (e.g. specific non-local tag vs generic chinese), resolved how.
8. Unknown cuisine: count with no cuisine tag, how many remain with no evidence at all; **top 30 unmapped cuisine tags** with counts (decoded).
9. `establishmentType` distribution; number of cards with 0, 1, 2, 3, 4, 5 labels; 10 example label sets (one per evidence mix).
10. Destination zones: zones defined, outlets per zone incl. `Z99`. If no zones are defined, also print a **zone-candidate aid**: top 15 grid cells (0.005° ≈ 550 m) by outlet count with the centroid lat/lon and 3 sample names, plus counts of outlets whose name or address contains each of: SS2, Section 17, Bangsar, Bangsar South, Section 14, Taman Paramount, Mid Valley.
11. Price coverage: `price_known` count, `PX` count (expected all PX because `menus.txt` has no verified rows).
12. Suggestions (max 8): taxonomy or mapping improvements that the data supports. **Do not add a new primary category.**

## 4. Tests (JUnit, baseline 103 must still pass)
`cuisine=japanese;noodle` → Japanese + Noodles, C05, OSM_TAG_SUPPORTED · escaped multi-value tag decodes correctly · `amenity=cafe` → C06 + S_CAFE, no MAIN meal assumed · burger alone → C02 only · burger + `amenity=fast_food` → C02 + C03 · generic chinese / indian → C01, label unchanged, evidence OSM_TAG_SUPPORTED · `sichuan` outranks generic `chinese` · dessert/cake → C04 · bakery only → S_BAKERY · name "…Sushi…" no tags → NAME_INFERRED · explicit `japanese` tag → OSM_TAG_SUPPORTED · name keyword never overrides a tag · name never yields halal/price/taste · REPORT_ONLY keyword never applied · card labels ≤ 5, not padded · NAME_INFERRED is UNKNOWN for exact filter helper · zone overlap precedence, no polygon → Z99 · empty menus → PX/priceKnown=false · restaurantId unchanged · dry-run writes nothing outside `data/dryrun/`.

## 5. Finish
Run `cd backend && mvn -q test; echo "EXIT: $?"`, then `java -cp backend/target/classes com.foodnotfound.util.DatasetImporter --classify-dry-run`, then re-run it once more and show the two reports are identical (deterministic).
End with: (a) files created/changed, (b) test count and exit code, (c) SHA-256 before/after of the protected files, (d) the dry-run report headline numbers, (e) anything you were unsure about. **Do not commit. Do not run Stage 2.**
