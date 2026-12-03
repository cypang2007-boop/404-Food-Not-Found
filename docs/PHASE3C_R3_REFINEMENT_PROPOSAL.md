# PHASE 3c — R3 CONTROLLED REFINEMENT PROPOSAL

**Status:** PROPOSAL ONLY (30 Nov 2026). Nothing here is approved or implemented. No mapping file, production data, ID registry, protected file or ILMUCode working file was changed to write this note.
**Evidence base:** `data/dryrun/phase3c_dryrun_report.txt` and `phase3c_dryrun_classified.txt` (R2 dry run, reported by ILMUCode, read by Claude), `data/candidates_identified.txt`, `data/cuisine_mapping.txt`, `data/name_keyword_mapping.txt`.
**Gate:** R3 = dry run only → owner review → written approval ("APPROVE R3 PRODUCTION") → a second, separate export. It never runs inside Phase 3c Stage 2.

---

## 0. Prerequisite: fix the R2 mapping-row defect first (found 30 Nov)

| Item | Finding |
|---|---|
| Where | `data/cuisine_mapping.txt` lines 29, 31, 32, 55, 56 (`indonesian`, `asian`, `regional`, `padang`, `minang`) have **6 fields, not 7** (the `dishTypes` column is missing). `data/name_keyword_mapping.txt` rows R09–R13 (REPORT_ONLY) have 7 fields, not 8 (harmless today, same class of fault). |
| Effect | Rule IDs **M40 / M42 / M43 / M47 appear in `dishTypes` and in card labels** for 55 of 2,248 outlets in the R2 dry-run file (for example "Asian · M42 · Quick service"). IDs and category counts are not affected. |
| Why it blocks | Stage 2 acceptance check 2 says `restaurants.txt` must be identical to the dry-run file, so Stage 2 would write the defect into production. |
| Fix (ILMUCode, not Claude) | Correct the five rows; make the mapping loaders reject any row whose field count differs from the header; add a test "no `M##`/`N##`/`R##` token appears in dishTypes, cuisines or cardLabels"; re-run the R2 dry run twice and compare. The R3 mapping rows below must also pass the field-count check. |

---

## 1. Guardrails (apply to every R3 row)

| # | Rule |
|---|---|
| G1 | **Permanent IDs are never touched.** R3 changes only classification columns (`categoryIds`, evidence, `cuisines`, `dishTypes`, `mealTypes`, `cardLabels`, flags). `restaurantId`, `osmKey`, coordinates, `restaurant_id_registry.txt` and `candidates_identified.txt` stay byte-identical (SHA-256 before and after). Test: the ACTIVE ID set is unchanged. |
| G2 | **Evidence decides, not brand or name alone.** A tag row yields `OSM_TAG_SUPPORTED`; a name row yields `NAME_INFERRED` ("Likely …"), never outranks tag evidence and never sets `primaryCategoryId` ahead of stronger evidence. |
| G3 | **No claims from names about diet, taste, price or popularity.** "Veggie", "vegetarian", "pork", "halal" in a name create no diet label. |
| G4 | **Dry run first.** R3 writes only under `data/dryrun/`, reports every changed outlet against R2 (before → after, rule ID, evidence level) and is repeatable (two runs identical). |
| G5 | **Conflicts are flagged, not silently resolved.** Equal-priority conflicts use a documented deterministic rule and are listed for the owner. |
| G6 | **Small expected gain.** 1,163 outlets have no cuisine tag at all, so R3 will not clear the 724 uncategorised outlets. Upper bound for the tag batch below is 27 outlets (counted from the top-30 unmapped-tag list only). |

---

## 2. Tier 1 — explicit OSM tag mappings (low risk; `OSM_TAG_SUPPORTED`)

Counts are run-2 "top unmapped tags" (outlets carrying the tag; some may already be categorised through another tag).

| rawTag (count) | Proposed result | Category | Note / risk |
|---|---|---|---|
| `nasi_kandar` (3) | cuisine Mamak | C01 | Underscore variant of the existing nasi-kandar name rule; synonym only. |
| `mexican` (4) | cuisine Mexican | C05 | Tex-Mex already mapped; Mexican is international. |
| `turkish` (2) | cuisine Turkish | C05 | |
| `cantonese` (2) | cuisine Chinese (raw value preserved) | C01 | A17: generic Chinese is C01 for local browsing; label stays "Chinese". |
| `dim_sum` (3) | cuisine Chinese, dish DIM_SUM | C01 | |
| `hainanese_chicken_rice` (1), `free_range_hainanese_chicken_rice` (1) | dish CHICKEN_RICE | C01 | Malaysian hawker staple. |
| `chicken_rice` (2) | dish CHICKEN_RICE | C01 — **REVIEW** | Could also be Thai chicken rice; owner confirms. |
| `yong_tao_foo` (1) | dish YONG_TAU_FOO | C01 | Spelling variant to normalise. |
| `southern_indian_(banana_leaf)` (1) | cuisine Indian, dish BANANA_LEAF | C01 | A17 sends only explicit North Indian to C05. |
| `fish_and_chips` (2) | dish FISH_AND_CHIPS | C02 | |
| `italian_pizza` (1) | Italian + dish PIZZA | C02 | Compound tag; split rule. |
| `european` (2), `dutch` (1) | label only unless owner approves C02 | none / C02 — **REVIEW** | A17 lists Italian, French, Spanish, American as Western; generic "European" is not decided. |
| `hot_pot` (2) | dish HOTPOT | none | Normalisation variant of M45 (`hotpot`, `steamboat`). |
| `phillipino` (1) | cuisine Filipino | C05 | Typo alias of the existing Filipino row. |
| `curry` (2), `salad` (5), `sausage` (2), `fries` (1), `snack` (2), `fish` (2), `durian` (2), `fusion` (2), `indonesia_street_food` (1) | dish or label only | none | Never forces a category. |
| `drink` (1) | beverage evidence | C06 — **REVIEW** | Generic. |
| `breakfast` (9), `local` (7), `delivery` (1), `multi,_relaxed_atmosphere,_al_fresco` (1) | **stay unmapped** | none | Decided in R2 or malformed free text; reported only. |

Tier 1 upper bound: 27 outlets. The report lists only the top 30 of 64 distinct unmapped tags; the R3 dry run must print **all 64** so nothing is judged blind.

---

## 3. Tier 2 — name-keyword candidates (start as REPORT_ONLY; `NAME_INFERRED`)

Source: the top-40 still-uncategorised names in the R2 report. Promotion from REPORT_ONLY to APPLY needs the owner to review the dry-run example list (max 10 per rule).

| Keyword (whole word/phrase) | Candidate effect | Decision |
|---|---|---|
| `chinese` (e.g. "Mingmom Chinese Cuisine") | Likely Chinese, C01 | Candidate APPLY if no conflicting tag. |
| `hakka` (e.g. "Kiow Jie Hakka Yong Taufu") | Likely Chinese, C01 | Candidate APPLY. |
| `char kuey teow`, `char kway teow` | dish CKT, C01 | Candidate APPLY. |
| `satay`, `sate` | dish SATAY, C01 | Candidate APPLY. |
| `warung` | Likely Malaysian, C01 | REPORT_ONLY (also used for Indonesian places). |
| `hot pot` | dish HOTPOT | Candidate APPLY (dish only, no category). |
| `curry house`, `noodle house` | dish only (CURRY / NOODLES) | Candidate APPLY (no category). |
| `kopi` | — | REPORT_ONLY (ambiguous with kopitiam). |
| `restoran`, `nasi`, `mee`, `chicken`, `wok`, `selera` | — | Stay REPORT_ONLY (too broad). |
| `vegetarian`, `veggie` | — | **Never APPLY to diet (G3).** Report only, for owner follow-up. |
| Non-Latin names (e.g. 高记家乡小厨) | — | Out of scope: the matcher is Latin-word based. Count them in the report. |

---

## 4. The two keyword conflicts

| Outlet | Rules | Proposed resolution (owner decides) |
|---|---|---|
| R00176 Komugi Japanese Bakery (`shop=bakery`, no cuisine tag) | N08 `japanese` → C05; N22 `bakery` → S_BAKERY | Different dimensions, so both apply: S_BAKERY (tag-supported) plus Likely Japanese C05 (`NAME_INFERRED`). Owner confirms which is primary. |
| R00014 Mokky's Pizza & Coffee Bukit Tunku (`cuisine=pizza`) | N04 `pizza` → C02; N10 `coffee` → C06 | C02 stays primary (tag-supported). Coffee shown only as a labelled name-inferred extra, or dropped. |

---

## 5. Secret Recipe and chain format (no automatic C03)

What the data shows (read from `candidates_identified.txt` and the R2 dry-run file):

| Fact | Detail |
|---|---|
| Outlets named "Secret Recipe" | 12; **all 12 are `amenity=fast_food` in OSM**. 11 carry `cuisine=cake;malaysian` → C03 + C04 + C01; one (R02213) carries `cuisine=asian` → C03 only. |
| Same brand, different tag | R02214 (name "Kapitan", `brand=Secret Recipe`, `amenity=restaurant`) → C04 + C01, **no C03**. |
| Where C03 comes from today | The OSM `amenity=fast_food` tag (A17: C03 needs the fast_food amenity or verified quick-service evidence). **No name or brand rule assigns C03.** |

Proposed policy (documentation only):

| # | Rule |
|---|---|
| P1 | A brand or name never creates C03. Add a regression test: brand/name containing "burger", "KFC", "Secret Recipe" and no `fast_food` tag → no C03. |
| P2 | C03 requires explicit `amenity=fast_food` or **verified quick-service evidence** (official page or in-person observation of counter/takeaway/drive-through format, with source and date). |
| P3 | R3 dry run adds a **format-review report**: every brand with at least 3 outlets whose C03 rests only on the OSM amenity tag, plus any brand whose outlets disagree (Secret Recipe: 12 fast_food vs 1 restaurant). In this dataset the brands are KFC 24, McDonald's 20, Domino's 18, Subway 13, Secret Recipe 11 (under fast_food), Burger King 8, Texas Chicken 4, Dunkin' 4. |
| P4 | Any removal of C03 needs an evidence row in a new file `data/format_review.txt` (`brandKey|scope|decision|sourceRef|checkedAt|checkedBy`), applied per outlet. It changes classification only, never IDs, and never by brand name alone. |

Owner decision needed:

| Option | Effect | Recommendation |
|---|---|---|
| A. Keep R2 behaviour | Secret Recipe outlets stay in C03 with `OSM_TAG_SUPPORTED`; shown under Fast Food because OSM says so. Honest to the data, but a casual-dining chain may look out of place. | Default for Stage 2 (no change to approved rules). |
| B. Evidence-gated review (P3–P4) | C03 removed only for outlets with an official or in-person source showing a non-quick-service format. | Proposed for R3, after the format-review report. |
| C. Remove C03 for Secret Recipe by name | Violates G2. | Rejected. |

---

## 6. R3 acceptance (all required before approval)

1. Restaurant ID set, `candidates_identified.txt`, `restaurant_id_registry.txt`, `geo_settings.txt`, `dedup_settings.txt`, `duplicate_decisions.txt`: SHA-256 identical before and after.
2. Mapping loaders reject rows with the wrong field count; R3 rows pass; no rule-ID token in dishTypes, cuisines or cardLabels.
3. Report lists every outlet whose classification changed versus R2, with rule ID and evidence level; unchanged outlets are byte-identical in the classification columns.
4. No new C03 from a name or brand; no diet, taste, price or popularity claim from a name.
5. Card labels deduplicated and capped at 5; evidence arrays aligned.
6. Both keyword conflicts resolved as the owner decides and listed.
7. Two consecutive dry runs identical; `mvn -q test` passes (exact test count recorded in `HANDOVER.md`).
8. Report prints all 64 distinct unmapped tags and the Latin-name/non-Latin-name counts.

## 7. Sequence

R2 defect fix → Stage 2 (R2 rules) → Phase 4 → R3 dry run (roadmap Step 4) → owner review and "APPROVE R3 PRODUCTION" → second export. Until then R3 never writes under `data/` outside `data/dryrun/`.
