# ILMUCODE PHASE 3C — STAGE 1 REFINEMENT (second dry run, "R2")

Paste after `docs/ilmucode/MASTER_RULES.md`. Builds on `ILMUCODE_PHASE3C.md` (same authority: plan v1.5 A17, `AGENTS.md`, Framework V5). Java only; plain arrays + counters; Javadoc with Precondition/Postcondition; W1–W10 topics visible; no streams, lambdas, `var`, records. Do not touch other members' files.

## 0. HARD GATE (unchanged, still a DRY RUN)
- Write only under `data/dryrun/` plus the mapping/data/code files named below.
- **Protected, must stay byte-identical (print SHA-256 before and after):** `data/candidates_identified.txt`, `data/restaurant_id_registry.txt`, `data/geo_settings.txt`, `data/dedup_settings.txt`, `data/duplicate_decisions.txt`, `data/data_quality_report.txt`.
- Do NOT run `--dedup-and-id`. Do NOT commit. Do NOT run Stage 2. Stop after the report and wait for the exact words `APPROVE 3c PRODUCTION`.
- First action: copy the existing dry-run outputs to `data/dryrun/run1/` (classified file + report) so a before/after comparison is possible. Never overwrite `run1/`.

## 1. Baseline to compare against (run 1)
2,248 outlets · ≥1 primary category 1,341 / none 907 · outlets with no category value 769 · category values: tag 2,110, name-inferred 43 · cuisine values: tag 1,147, name 74 · cards with 0/1/2/3/4/5 labels = 742/437/585/398/25/61 · C01 457, C02 172, C03 223, C04 69, C05 136, C06 496 · S_CAFE 448, S_BAKERY 75, S_FOODCOURT 77 · tests 134.

## 2. Changes to make

### 2.1 Cuisine mapping (`data/cuisine_mapping.txt`) — bump to schema v3, new column `specificity` (SPECIFIC or GENERIC)
Add (each with its own ruleId; keep all existing rows, mark existing generic ones GENERIC: `chinese`, `indian`, `asian`, `international`, `western`, `regional`; the rest SPECIFIC):
- `sushi` → label Japanese, C05, MAIN, dish SUSHI, SPECIFIC · `ramen` → Japanese, C05, MAIN, dish NOODLES, SPECIFIC.
- `pasta` → no cuisine label (do not invent Italian), C02, MAIN, dish PASTA.
- `tea` → C06, DRINK (already planned as M51; make sure it fires).
- `indonesian` → cuisine label Indonesian, **no category** (V5: reviewed, not forced); listed in the report.
- Keep independent, with **no invented origin and no category**: `asian` → cuisine label Asian (GENERIC); `barbecue` → dish BARBECUE only; `chicken` → dish CHICKEN only; `noodle` → dish NOODLES only; `seafood` → dish SEAFOOD, MAIN.
- Review the top unmapped list from run 1 (64 distinct tags). Add a row **only** when the plain meaning is a clear cuisine, dish or drink. Everything else stays unmapped. List every added row with its ruleId, tag and outlet count in the report. Never map a tag to a category you cannot justify from the tag alone.
- `breakfast` and `local` stay unmapped (report only).

### 2.2 Name keywords (`data/name_keyword_mapping.txt`)
Conservative, `NAME_INFERRED`, whole word/phrase, filling only dimensions with no stronger evidence, never overriding a tag:
- **Promote to APPLY:** `nasi kandar` → cuisine Mamak, C01. `kopitiam` → C01 only (no cuisine claim; format label "Kopitiam"). `tom yam` / `tomyam` → cuisine **Thai**, C05, MAIN, dish TOMYAM (Tom yam is a Thai dish, same logic as sushi → Japanese; shown as "Likely Thai — not verified"). A real OSM `cuisine` tag always wins, e.g. `tomyam` name + `cuisine=malaysian` stays Malaysian C01 and the name hint is not applied. `bakery` → `S_BAKERY` only (not C04); apply only when the outlet is not already `shop=bakery|pastry` and has no stronger conflicting establishment evidence.
- **Context rule:** skip a keyword when the outlet already has a tag-supported value in the same dimension, or when the name also matches a different APPLY keyword in the same dimension with a different result (flag these as conflicts instead of choosing).
- **Change `thai` to REPORT_ONLY** (false positive seen: "Restoran Hock Thai").
- **Stay REPORT_ONLY:** nasi, mee, chicken, cafe, kafe, kedai, restoran-type filler words, wok, and anything else generic.
- Never infer halal, vegetarian, allergen, price, rating, popularity or taste from a name.

### 2.3 Separate normalization for classification vs deduplication
- **Do not change** the behaviour of the existing dedup normalizer (`TextNormalizer` as used by `Deduplicator`) or any permanent ID. Existing `TextNormalizerTest`, `DeduplicatorTest`, `RestaurantIdRegistryTest` must pass unmodified.
- Add a **new, separate** method (e.g. `normalizeForClassification`) that lower-cases, strips diacritics and punctuation, splits into whole words, and **keeps** cafe, kafe, restoran, bakery, kopitiam and similar words. Use it only in the classifier.
- Tests: the same name normalizes differently for the two purposes; the dedup output on a fixed fixture is byte-identical to before; "Cafe Jiran" keeps the word `cafe` for classification.
- Reporting only: with `cafe`/`kafe` now visible, report how many `amenity=restaurant` outlets contain them (they stay REPORT_ONLY and are NOT assigned C06).

### 2.4 Primary category (`primaryCategoryId`)
Order: (1) strongest evidence level (`VERIFIED` > `OSM_TAG_SUPPORTED` > `NAME_INFERRED`); (2) within that level, a **SPECIFIC** mapped value beats a **GENERIC** one; (3) then the existing priority C01, C05, C02, C03, C04, C06, then secondary. All applicable categories stay in `categoryIds` (multi-category membership preserved). Tests: `chinese;sichuan` → primary C05 and categories C01 + C05 both present; `chinese` alone → C01; `malaysian;japanese` → primary by priority within SPECIFIC; name-only never beats a tag.

### 2.5 Card labels — investigate and improve
- **Investigate first.** In the report, explain why 742 cards had 0 labels: counts by cause (no cuisine/dish/meal evidence, by `establishmentType`, by amenity).
- Then let `CardLabelBuilder` use all available evidence, up to 4–5 labels, in this order: cuisine → distinctive dish → meal/product type (only if evidenced) → format (Café, Quick service, Food court, Bakery, Ice cream, Kopitiam) → factual tags (`HALAL_TAGGED_OSM` shown as "Halal-tagged (OSM)", `VEGETARIAN_OPTIONS_OSM` as "Vegetarian options (OSM)").
- Plain `amenity=restaurant` with nothing else: add the label **"Restaurant"** (evidence `OSM_TAG_SUPPORTED`) **only** when it would otherwise be zero labels. Put this in one named constant so it can be switched off. Never pad, never fabricate, never assume a meal type or taste. `NAME_INFERRED` labels read "Likely … — not verified". No duplicate labels (case-insensitive).
- Report the new 0/1/2/3/4/5 distribution next to run 1, and 10 example label sets covering different evidence mixes.

### 2.6 Zone-candidate analysis (no boundaries invented)
Keep `data/destination_zones.txt` as the Z99 placeholder. In the report add: top 15 grid cells (0.005°) by outlet count with centroid lat/lon, count and 3 sample names; plus counts of outlets whose name or address contains each of SS2, Section 17, Section 14, Bangsar, Bangsar South, Taman Paramount, Mid Valley, Damansara, Kota Damansara, Seksyen. State clearly that these are aids for the owner to trace zones, not zone definitions.

### 2.7 Prices
Keep `data/menus.txt` header-only. All outlets stay `PX`, `priceKnown=false`. Do not infer from names, brands or Google `priceLevel`.

### 2.8 Report clarity and test reconciliation
- In the report, label every count as either **"category VALUES"** (an outlet in 3 categories adds 3) or **"UNIQUE OUTLETS"** (counted once), and give the denominator (2,248). Add a one-paragraph explanation at the top of the report. Show for each primary category: unique outlets, and the share of 2,248.
- **Reconcile the tests.** Run 1 said 31 new tests but listed 17 + 6 + 6 = 29. Run `mvn test` and list per-class counts from the surefire reports (all classes), compute the total, subtract the 103 baseline, and explain the 2-test difference (which class/file, or whether 103 was miscounted). Also report the new total after this refinement.

## 3. Tests to add or update
`sushi`/`ramen` tags map to Japanese C05 · `pasta` → C02 dish PASTA, no Italian label · `indonesian` → label only, no category · `asian`, `barbecue`, `chicken`, `noodle` stay independent, no origin · `nasi kandar` name → Mamak C01 `NAME_INFERRED`; with a real `cuisine=chinese` tag it does not override · `kopitiam` → C01 only · `tom yam`/`tomyam` name with no cuisine tag → Thai C05 `NAME_INFERRED` + dish TOMYAM; with `cuisine=malaysian` → tag wins, name hint not applied · `bakery` name on a restaurant → S_BAKERY only, not on an existing `shop=bakery` · `thai` name → not applied but counted · classification normalizer keeps `cafe` · dedup normalizer unchanged · primary-category specificity cases (2.4) · label builder cases (2.5: zero-label fallback, ≤5, no duplicates, no padding, halal-tag wording) · grid aid prints ≤15 cells, deterministic ordering with ties broken by lat then lon · dry run writes nothing outside `data/dryrun/` · restaurantId set identical to the identified file.

## 4. Run and report
1. `cd backend && mvn -q test; echo "EXIT: $?"` — report exact counts per class.
2. `java -cp backend/target/classes com.foodnotfound.util.DatasetImporter --classify-dry-run` **twice**; show both outputs are byte-identical.
3. Show the SHA-256 of the six protected files before and after (identical).

**Report must contain**, as a before (run 1) / after (run 2) table: outlets with ≥1 primary category and with none; category counts (unique outlets and category values); evidence-level counts per dimension; name-inferred outlets per ruleId with up to 10 example names each; the 43 previous name-inferred rows that changed; label distribution 0–5 and the reason analysis for former zero-label cards; conflicts; remaining unknown cuisine and no-category outlets, with the top 30 unmapped tags after this round and the **top 40 names of outlets still uncategorised** (so the owner can spot more safe keywords); zone grid aid; price coverage (`PX` for all); test reconciliation; determinism proof; and the hash check.

End with: files created/changed, test result, things you were unsure about, and: "Awaiting owner review. Stage 2 not run." **Do not commit.**
