# Member 2 — Revised Development & Integration Planning (30 Nov 2026)

**Status:** PLANNING ONLY. No Java, production data, protected file, other branch or ILMUCode working-tree file was changed. Proposed amendments are for owner review (plan v1.7 / A19).

**Evidence tags:** `[CONFIRMED]` seen in a repo file, the R2 report or pasted git output · `[REPORTED]` stated by ILMUCode or in earlier notes, not independently re-run · `[PROPOSED]` my recommendation · `[OPEN]` unresolved.

---

## 1. Current status and evidence gaps

### 1.1 Outdated figures in the planning brief (superseded; use R2)
| Brief says (Stage 1) | R2 report says `[CONFIRMED]` (`data/dryrun/phase3c_dryrun_report.txt`) |
|---|---|
| 134 tests | 161 tests `[REPORTED]` |
| 1,341 with ≥1 primary / 907 without | **1,524 with / 724 without** |
| 742 zero card labels | **0 zero-label cards**; 1 label: 1,089, 2: 577, 3: 433, 4: 67, 5: 82 (many 1-label cards are the honest "Restaurant" fallback) |
| Zones Z99, prices PX | Still true: Z99 = 2,248; `price_PX` = 2,248 |

### 1.2 Dataset and pipeline
| Item | Value | Tag |
|---|---|---|
| Raw OSM records / accepted / identified | 2,403 / 2,261 / 2,248 (13 auto-merged; 4 pairs awaiting owner decision) | CONFIRMED (commits `8e41b4b`, `c46e427`, `b16ab2a`) |
| Last commit on `feature/restaurant` | `dd36566` (docs v1.6, R2/3d/3e instructions) | CONFIRMED |
| R2 categories (unique outlets) | C01 488 · C02 174 · C03 223 · C04 74 · C05 154 · C06 496 · S_CAFE 448 · S_BAKERY 81 · S_FOODCOURT 77 · S_LIGHT 0 · S_OTHER 0 | CONFIRMED |
| Evidence | OSM_TAG_SUPPORTED 2,144 · NAME_INFERRED 71 · outlets with no category 724 · VERIFIED 0 | CONFIRMED |
| Stage 2 (production export) | **Approved by owner 30 Nov** → `ILMUCODE_PHASE3C_STAGE2.md` | CONFIRMED (your message) |
| Working tree | ILMUCode's 3c files are uncommitted (classifier, card labels, zone assigner, mapping files, dry-run outputs, 161 tests) | CONFIRMED (`git status`) |

### 1.3 Unresolved evidence gaps
1. **Zone identity of every dense cluster is unverified.** R2 gives only grid-cell counts and sample names. My landmark readings (Chinatown, Chow Kit/TAR, TTDI, Bangsar, Brickfields, Bangsar South, SS2…) are **hints, not facts**; Phase 3d Step A/B must verify them against OSM.
2. **Address tokens are unreliable for zoning:** Section 17 = 0, Section 14 = 0, Bangsar South = 0, Taman Paramount = 0, SS2 = 16, Bangsar = 24, Mid Valley = 4 (R2 §[10] token counts). The outlets exist (e.g. the (3.118,101.623) cell, 29 outlets, includes Bintang Tujuh), so geometry, not text, must drive zones.
3. **Top-15 cells cover 826 of 2,248 outlets (36.7%)** `[CONFIRMED arithmetic]`. A cell is a counting aid, not a boundary.
4. **Member 4:** `AiHelper` method signatures, exceptions and logging are not read (deferred to just before Phase 8, per owner). Runtime compatibility with Member 2 code is untested.
5. **Team-level:** Option B (generic Chinese/Indian in C01) and the V5 labels are not yet acknowledged by the team lead `[OPEN]`.
6. 724 outlets still without a primary category; 8 unmapped tags (mexican, turkish, salad, curry, cantonese, dim_sum, …) → R3 round (§3, step 3).
7. `data/dryrun/phase3c_dryrun_report.txt` lists 2 keyword conflicts (N08 vs N22 on `node:10837591556`; N04 vs N10 on `node:10142204194`) to review in R3.

---

## 2. Member 4 audit — what it means (read-only, `origin/weibin` @ `2fa0305`)

### 2.1 Verified (from pasted git output)
- `util/AreaDirectory.java`: hardcoded alias table of **26 canonical areas**, `LINKS` neighbour pairs, `KM_FROM_UM` hand-estimated road km (used only for a labelled fare estimate), `OTHER_PICKUPS` + KK1–KK13.
- `CarpoolManager.java`: destinations are free text, validated by charset only and canonicalised via `AreaDirectory.canonicalName` (`:628–634`); matching = `sameArea` / `areNeighbours` (`:253, :270–271, :498–499, :556`). **An unknown area is accepted** (tidy title-case), it just has no neighbours and no fare estimate.
- One optional `pickupPoint` from UM campus points; `GET /api/areas` lists areas + pickups. Member 4 has **no concept of coordinates, polygons or zone IDs**.
- `restaurantId` is treated as an opaque string (`TEAM_API_CONTRACT.md:20`); favourites are stored as `fav:restaurant:<id>`.
- Outing plan resolves area from restaurant name/address text via `AreaDirectory` (#70); `origin` is free text, default "Universiti Malaya".
- Member 4 has its own `CuisineDirectory` (#63) and says halal data is "not in our data yet".

### 2.2 Compatibility assessment
| Topic | Verdict | Mandatory before merge? |
|---|---|---|
| Restaurant IDs (`R00001`, never reused) | Compatible | No |
| Carpool destination | **Compatible without any Member 4 change**: Member 1 passes Member 2's `carpoolAreaName` (when non-empty) as `destinationArea`; otherwise the user types/chooses one | No |
| Zone IDs (`Z_*`) | Not understood by Member 4 | No (names are the bridge) |
| Seven origins G01–G07 vs pickup points | Unrelated concepts; do not merge | No |
| Cuisine vocabulary (`CuisineDirectory` vs C01–C06/cuisine/dish) | **Divergent**: two filtering truths | Agree one rule (§7); full replacement is optional |
| Halal / dietary | Both say "unknown"; consistent | No |
| `AiHelper` | Exists; contract unread | Check before Phase 8 |
| Runtime behaviour | Never executed together | Phase 9 |

### 2.3 Recommended boundary `[PROPOSED]`
Member 2 owns restaurant truth (classification, eligibility, filters, sorting, grounded results). Member 4 owns the assistant, carpool, `AreaDirectory` and the shared AI client. Preferred pre-merge arrangement: Member 4's assistant **calls Member 2's search** (same Spring backend, so an in-process service call or the `POST /api/restaurants/search` endpoint) with criteria it extracted, instead of filtering restaurants itself. Minimum acceptable fallback: Member 4 keeps its own filter but only for recommendations it labels as "not checked against the restaurant database"; it must never state halal/price facts Member 2 has not verified.

---

## 3. Revised roadmap (today 30 Nov; integrated app ≈90% by 4 Dec; report/demo 5–10 Dec)

Rule: **one writing ILMUCode agent at a time.** Parallel work is human or Claude research that writes only to the owner's worksheets/notes, not to repo code or data.

| Step | When | What | Writer | Depends on |
|---|---|---|---|---|
| 0 | now | Stage 2 production export (`ILMUCODE_PHASE3C_STAGE2.md`); I review; owner commits | ILMUCode | R2 approved ✔ |
| 1 | after 0 | **Phase 4** backend load + basic search + Scanner console (loader treats Z99/PX as *unknown*; no schema change later) | ILMUCode | step 0 |
| 1∥ | during 1 | Owner/Claude: map-verify the zone wishlist (§4); fill price worksheet for brand rows with official sources only | human / Claude (no repo writes) | step 0 data |
| 2 | after 1 | **Phase 3d** dry run (`ILMUCODE_PHASE3D_V2.md`); owner reviews GeoJSON; `APPROVE 3d PRODUCTION`; re-export zone column only | ILMUCode | step 1 |
| 3 | 1–2 Dec | **Phase 5** full search engine (budget/rating/relaxation; L1/L2 are the owner's learning tasks) | ILMUCode | step 1 |
| 3∥ | 1–2 Dec | **Phase 3e** Stage A–C (sample, loader, bands) + owner-filled evidence; `APPROVE 3e PRODUCTION` | ILMUCode, after Phase 5 task slots | steps 1, 2 optional |
| 4 | 2 Dec | R3 mapping round (mexican/turkish → C05; cantonese/hakka/dim_sum → C01; safe name keywords; conflicts N08/N22, N04/N10) | ILMUCode | step 0; dry run first |
| 5 | 2 Dec | Phase 6 location-aware search | ILMUCode | step 3 |
| 6 | 3 Dec | Phase 7 Places (only if key + billing); Phase 8 Food AI via `AiHelper` (verify signatures first) | ILMUCode | Member 4 |
| 7 | 4 Dec | Phase 9 PR to `main`, Codex review, full journey with Member 1 | ILMUCode + owner | all |

**Phase 4 with unknown fields:** `restaurants.v2` already has `zoneId` and `priceBandIds` columns, so 3d/3e Stage 2 only re-exports those columns; Phase 4 reloads on restart and needs no code change. Search treats `Z99` and `PX` as `UNKNOWN`, never as a match. Scope control: if time runs short, 3e stays at the sample, 3d at the zones that clear the minimum, and R3 is dropped before Phase 5 is.

---

## 4. Zone selection matrix `[PROPOSED]`

Cells are R2 top-15 (`0.005°`). "Likely area" is my **unverified** reading from sample names and general geography. "M4 name" is an exact `AreaDirectory` name only where one plausibly applies.

| # | Cell (lat,lon) | Outlets | Samples | Likely area (UNVERIFIED) | M4 name | Proposed zone ID | Boundary source to try first |
|---|---|---|---|---|---|---|---|
| 1 | 3.143, 101.698 | 153 | Yellow Brick Road; Barra; Chocha Foodstore | Chinatown / Petaling Street | — | `Z_CHINATOWN` | OSM place/neighbourhood polygon |
| 2 | 3.148, 101.698 | 125 | Yun Xiang Mee Tarik; S'ban Siew Pow; Yusoof Dan Zakhir | Jln Tuanku Abdul Rahman / Masjid India / Chow Kit | — | `Z_TAR_MASJID_INDIA` | project-defined from named roads |
| 3 | 3.143, 101.628 | 74 | cakesense; Big Tree; Mahesha | TTDI / Taman Tun | `TTDI` | `Z_TTDI` | OSM `place` / `landuse` |
| 4 | 3.133, 101.673 | 73 | Guang; The Coffee Bean; Roost | Bangsar / Telawi | `Bangsar` | `Z_BANGSAR` | OSM neighbourhood |
| 5 | 3.133, 101.688 | 57 | Amman Mess; DBKL Food Court; Agriya Bhavan | Brickfields / Little India | `Brickfields` | `Z_BRICKFIELDS` | OSM suburb |
| 6 | 3.113, 101.668 | 48 | Rasa Viet; Buena Brasa; Portofino | Bangsar South | `Bangsar South` | `Z_BANGSAR_SOUTH` | OSM landuse / project circle |
| 7 | 3.128, 101.678 | 45 | La Juiceria; Clover; Gigi Coffee | Bangsar Baru / Mid Valley side | `Bangsar` or `Mid Valley` (**verify**) | decide after Step B | — |
| 8 | 3.093, 101.688 | 34 | Liu Jiang Lalapot; Chagee | Taman Desa / Old Klang Rd | — | decide after Step B | — |
| 9 | 3.138, 101.623 | 34 | Sate Kajang Hj. Samuri; Koori Dessert | Damansara Utama / Uptown | `Damansara Utama` or `Damansara Uptown` (**verify**) | `Z_DAMANSARA_UTAMA`? | OSM suburb |
| 10 | 3.153, 101.698 | 34 | Nasi Kandar KL Express; Canteen Skolah@TAR | Chow Kit / TAR | — | merge with #2 if same area | — |
| 11 | 3.148, 101.618 | 33 | ZUS; Mixue; Pasar Eatai | unknown | — | verify | — |
| 12 | 3.168, 101.653 | 31 | Domino's; Sukiya; Sushi Zanmai | Mont Kiara / Sri Hartamas | `Mont Kiara` / `Sri Hartamas` (**verify**) | verify | OSM suburb |
| 13 | 3.118, 101.623 | 29 | Bintang Tujuh; Domino's; Uncle Don's | SS2 | `SS2` | `Z_SS2` | OSM / project polygon |
| 14 | 3.083, 101.673 | 28 | LFF Seafood; Medan Selera Mega OUG | OUG | — | `Z_OUG`? | OSM suburb |
| 15 | 3.098, 101.688 | 28 | Hui Feng Hao; Coffea Coffee HQ | Taman Desa / Kuchai side | — | verify | — |

**Member 4 areas with no top-15 cell** (SS3, SS15, SS21, Section 14, Section 17, PJ Old Town, Jaya One, Mid Valley, Kerinchi, Pantai Dalam, KL Sentral, Bukit Bintang, KLCC, Taman Paramount, Sea Park): Phase 3d Step A counts outlets for each; an area becomes a zone only if it reaches the minimum (15). Areas that fall below stay carpool-only on Member 4's side. `Petaling Jaya` and `Kuala Lumpur` are umbrella names and never become a `carpoolAreaName`.

**Expected outcome:** 8–14 zones; a large Z99 share is acceptable and honest. No target percentage is set.

---

## 5. Zone schema and integration bridge `[PROPOSED]`

### 5.1 Identity model
`zoneId` (stable, Member 2) · `zoneName` (display, editable) · `carpoolAreaName` (exact Member 4 name or empty). Unmapped = empty, not "closest". `Z99` is never a carpool destination.

### 5.2 File — `data/destination_zones.txt` (`zones.v2`, backward compatible with `zones.v1`)
Defined in `ILMUCODE_PHASE3D_V2.md` §5: `ZONE|zoneId|zoneName|precedence|type=POLYGON|MULTIPOLYGON|CIRCLE|basis|verified|carpoolArea|source|rationale|checkedAt`, with `RING|OUTER`/`RING|HOLE` + `P|lat,lon` rows or `CENTRE`/`RADIUS_M`. Safest introduction: the file is not yet used in production (v1 holds only the `Z99` placeholder), so adding the `carpoolArea` column is a non-breaking schema bump; old v1 files still parse.

### 5.3 Code
`DestinationZone` gets `carpoolAreaName` (empty string internally, `null` in JSON). `ZoneAssigner` supports rings with holes and circles, precedence order OSM boundary → OSM landuse → project-defined → smaller area → `zoneId`, boundary point counts as inside, `NEAR_EDGE` within 50 m. A reference list `data/carpool_area_reference.txt` (the 26 names, copied once) guards against typos; Member 4's files are never edited.

### 5.4 API (additive)
- `GET /api/destination-zones` → `[{"zoneId","zoneName","carpoolAreaName"|null,"restaurantCount"}]` (never lists `Z99` as a carpool choice).
- Restaurant DTO adds `zoneId`, `zoneName`, `carpoolAreaName`.

### 5.5 Lightweight vs native
Lightweight name mapping is **sufficient for the deadline** and needs no Member 4 change. Native zone-ID support in Member 4 is a later improvement only; do not ask for it before merge.

---

## 6. Geographical data collection and verification procedure
1. **Distribution (read-only):** top-25 cells + token counts for the 26 Member 4 names and extra tokens (Phase 3d Step A).
2. **Boundary search, OSM first:** relations/ways with geometry, including multipolygons (Step B); verdict per candidate (`USABLE_POLYGON`, `NODE_ONLY`, `TOO_LARGE`, `TOO_SMALL`, `NOT_FOUND`, `AMBIGUOUS`); ODbL attribution kept. Non-OSM sources (council/open data) are leads for the owner, not fetched.
3. **Design:** OSM polygon → OSM landuse → project-defined circle/polygon from named roads and landmarks; `verified=false` until approval. No invented coordinates; a centre point or grid cell is never treated as a boundary.
4. **Dry run:** assignments, `NEAR_EDGE`, `OVERLAP`, Z99 count, GeoJSON for visual check in geojson.io, Member 4 compatibility table.
5. **Owner review on a map**, edit `zoneName`/`carpoolArea`, then `APPROVE 3d PRODUCTION`.
6. **Acceptance tests:** point-in-polygon, edge and vertex points, hole exclusion, multipolygon, circle rim, overlap precedence, Z99 fallback, no nearest-zone snapping, seven-origin coverage and four exclusion compounds unchanged, `restaurantId` set unchanged, `carpoolArea` only from the reference list (umbrella names rejected), determinism.

---

## 7. Search-integration rules between Members 2 and 4 `[PROPOSED]`

### 7.1 Translating user terms (never broaden silently)
| User says | Search criteria | Exact results | If few/none |
|---|---|---|---|
| Sushi | dish = SUSHI | outlets with dish SUSHI (tag-supported; name-inferred shown as "likely") | offer "Japanese restaurants" as a **labelled** broader alternative |
| Japanese | cuisine = Japanese (C05) | cuisine Japanese (includes sushi, ramen outlets) | — |
| Mamak | cuisine = Mamak | Mamak-tagged; name-inferred "likely" | offer Malaysian & Local (C01) as broader, labelled |
| Chinese | cuisine = Chinese (generic) | outlets whose cuisine value is Chinese; **not** all of C01 | offer C01 only as labelled browsing alternative |
| Halal | halal = YES only when evidence exists | else "not verified" | say "not in our data yet — check before going" |

Rules: use the narrowest existing facet value; `NAME_INFERRED` never satisfies exact/strict filters; broader categories are alternatives, never silent matches; unknown fields are `UNKNOWN`, never `NO`.

### 7.2 Contract items
| Item | Proposal |
|---|---|
| Search DTO | Member 4 builds Member 2's `SearchCriteria` JSON; never queries restaurant files directly |
| Category IDs | C01–C06 are the only browse IDs; `S_*` secondary |
| Evidence | Responses carry the per-value evidence status so the assistant can say "verified", "OSM tag", or "likely, not verified" |
| Errors | Invalid criteria → 400 with a code; empty result → 200 with an explanation; the assistant must not invent a restaurant |
| Grounding | AI may only mention restaurants/prices returned by Member 2 (Member 4's existing grounding gate already rejects unsupported RM amounts, #9) |
| AI helper | Member 2 calls only `AIHelper.ask(String)` and catches `AIServiceException`; signature to be verified before Phase 8 |
| Logging | Never log keys or raw user text beyond what Member 4's policy allows (`PROVIDER_AND_PRIVACY_RULES.md`) |

---

## 8. Menu and price evidence strategy (Phase 3e) `[PROPOSED]`
- **Sources, in order:** official restaurant/brand site or menu PDF → official social page → on-site menu or receipt (checker's initials and date) → usable OSM `charge`-style tags if present (check; none expected). **[Superseded by A20, plan v1.8 §15.8: receipts are accepted only when outlet, item, price and date are established; OSM price tags are research candidates only, not accepted in `menus.txt`.]** **Rejected:** Google `priceLevel`, delivery platforms, review sites, and UGC. Blogs, news and directories are conditional under A21.
- **Bases:** `MEAL`, `ITEM`, `DRINK` kept separate; a row never mixes them; group sets and promotions excluded.
- **Scope:** `OUTLET`, `BRAND` (official Malaysia menu applies to every listed branch), `BRANCH_LIST`; brand fan-out only on exact OSM `brand`/`brand:wikidata` or an owner-approved alias, and only when the page says pricing is not branch-specific.
- **Sample:** 40 outlets + 15 reserves (owner's 30–50 range), ≥4 per primary category, mixed chains/independents, ≥8 independents without a website, up to 5 high-footprint chains.
- **Expansion:** brand-first (one source can cover many branches), then independents by district; time per row is measured and reported to plan the next batch.
- **Preserved fields:** `restaurantId, priceBasis, minRM, maxRM, sourceType, sourceRef, checkedAt, checkedBy, evidenceScope, scopeNote` (+ `itemsSummary`).
- **Effect of incomplete coverage:** PX outlets never satisfy an exact budget request; they appear only as labelled "price not verified" alternatives; the AI must say "price unknown" and may not estimate; a dry-run budget simulation (RM10/15/20/30) reports EXACT/PARTIAL/UNKNOWN counts so the demo set can be chosen deliberately.

---

## 9. Pre-merge integration risk register
| # | Risk | Likelihood | Impact | Mitigation | Owner |
|---|---|---|---|---|---|
| R1 | Two restaurant-filter algorithms disagree (Member 4 `CuisineDirectory` vs Member 2) | High | High | Assistant calls Member 2 search; or labels its own results | M2 + M4 |
| R2 | Zone names don't match `AreaDirectory` → no fare estimate/neighbours | Medium | Low | `carpoolAreaName` only for exact matches; unmapped = empty; free text still works | M2 |
| R3 | Dense-cluster labels wrong (hint ≠ fact) | Medium | Medium | Step B verification + GeoJSON review before approval | Owner |
| R4 | Zones forced to 100% coverage | Low | High | No target; Z99 kept; no nearest-snapping | M2 |
| R5 | Restaurant IDs change after a refresh → broken favourites | Low | High | Registry + protected files; ID stability tests | M2 |
| R6 | Price claims without evidence reach the AI | Medium | High | `PX` default; only allowed source types; grounding gate | M2 + M4 |
| R7 | `AiHelper` contract differs from plan | Medium | Medium | Verify signatures before Phase 8; test double | M2 |
| R8 | Option B / labels rejected by team lead | Medium | Medium | Ask before merge; labels live in data files, so reversible | Owner |
| R9 | Two agents edit the same file | Medium | High | One writing agent; others write only worksheets/notes | Owner |
| R10 | Schedule: 3d/3e/R3 crowd out Phases 4–5 | High | High | Phase 4 first; 3d after; 3e sample-only; drop R3 before Phase 5 | Owner |
| R11 | Missing `.gitignore`/`config.txt` secrets | Low | High | Check before PR (`git grep AIza`) | M2 |

---

## 10. Proposed contract amendments (for team agreement; not applied)
1. `GET /api/destination-zones` and restaurant DTO fields `zoneId`, `zoneName`, `carpoolAreaName` (§5.4).
2. Restaurant DTO adds `categoryIds`, per-value evidence arrays, `cardLabels` with "likely" marker, `priceBandIds`/`priceKnown` (plan §19).
3. Search criteria accept `dishTypes`, `cuisines`, `categoryIds`, `zoneIds`, `budget`+`budgetMode`, `strict` (plan §19).
4. Member 4's assistant uses Member 2 search results as the only restaurant source (or labels unverified output).
5. `TEAM_API_CONTRACT.md` gains one line: "`carpoolAreaName` is optional; when absent, ask the user for an area."

---

## 11. Proposed document updates (not applied)
| File | Change |
|---|---|
| `MEMBER2_IMPLEMENTATION_PLAN.md` → v1.7 (A19) | Add A19 row (Member 4 audit, zone bridge, Stage 2 approved); §13: `carpoolAreaName`, `zones.v2` rings/holes, `data/carpool_area_reference.txt`; §13.1: matrix and precedence; §15.2/15.6: bases, scope, brand fan-out, `scopeNote`; §19: new DTO fields and `/api/destination-zones`; §21 Phase 3d/3e pointers to the v2 files; §23: new sequence (§3) |
| `AGENTS.md` | Phase table: 3c Stage 2 approved; add `ILMUCODE_PHASE3C_STAGE2.md`, `…3D_V2.md`, `…3E_V2_ADDENDUM.md`; add rule "never edit Member 4 files; read `origin/weibin` only with `git show`" |
| Framework V5 (docx) | New §: destination-zone identity (three fields), Member 4 integration boundary, price-evidence scope; note C01–C06 unchanged |
| `docs/ilmucode/ILMUCODE_PHASE3D.md` / `3E.md` | Mark superseded by the v2 files once approved |

---

## 12. Questions for approval or team confirmation
**Owner**
1. Approve the sequence in §3 (Phase 4 before Phase 3d)?
2. Zone count/threshold: keep `minOutletsPerZone=15` and a target of 8–14 zones?
3. Approve the 40 + 15 price sample (instead of 50 + 20)?
4. Which 3–5 chains (high branch counts) should anchor the brand-price evidence?
5. Review the 2 keyword conflicts and the 4 duplicate pairs when convenient.

**Team**
- Team lead: acknowledge Option B and the V5 labels.
- Member 4: (a) confirm the 26-name list is current on their latest branch; (b) will the assistant call Member 2 search, or label its own filter? (c) are Chinatown / Chow Kit / OUG-type areas wanted in `AreaDirectory`?
- Member 1: pass `carpoolAreaName` as `destinationArea` when non-null; hide empty categories; treat a lone "Restaurant" label as a fallback.

**Unresolved (cannot be settled from available evidence):** the true identity of zones #7, #8, #11, #15; `AiHelper` signature; whether Member 4's branch has moved since `2fa0305`.
