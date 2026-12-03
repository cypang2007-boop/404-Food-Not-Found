# FOOD DISCOVERY ENGINE — FRAMEWORK V6.1 AMENDMENT

**Member 2 · 404 Food Not Found · 30 November 2026 · documentation only**
V6.1 amends V6.0. Where V6.1 and V6 disagree, V6.1 wins. Nothing in V6.1 reports a new run, test or production change.

## How V6.1 is organised

| Kind of content | Where it lives | Changes how often |
|---|---|---|
| **Stable requirements** (what the system must do and never do) | This framework (V6 + V6.1) | Only by an approved decision |
| **Plan and approval status** | `docs/MEMBER2_IMPLEMENTATION_PLAN.md` §0.8 (v1.8) | Per decision |
| **Execution status, test counts, dataset statistics, known issues** | `docs/ilmucode/HANDOVER.md` | Per run |

Status tags: **Approved** (owner or team decision) · **Proposed** (needs agreement) · **Reported** (stated by ILMUCode, not re-run by Claude) · **Not started**.

---

## V6.1-1 What this amendment replaces in V6

| V6 passage | V6.1 treatment |
|---|---|
| §05 reported line, §08 "742 zero-label cards", §12 29-Nov milestone, V6 "Phase 3c: dry-run checkpoint" table, R2 "Investigate 742 zero-label records" | Stage 1 figures are historical. R2 supersedes them; current numbers are in `HANDOVER.md`; a headline snapshot is in V6.1-4. |
| V6 3c "latest R2 report has not been supplied in full" | R2 dry-run report exists (`data/dryrun/phase3c_dryrun_report.txt`) and has been read. Still a dry run. |
| Stage 2 "requires approval"; roadmap "proposed" for Phase 4, 40 + 15 sample, plan v1.7 and AGENTS.md | Approved 30 Nov (V6.1-3). |
| V6 3c protected list (six files incl. `data_quality_report.txt`) | Stage 2 protects ten other files and **appends** a `[classification]` section to `data_quality_report.txt`; see `ILMUCODE_PHASE3C_STAGE2.md`. |
| V6 "Permitted evidence … in-person receipts or usable OSM price tags" | Replaced by the price evidence policy, V6.1-6. |
| §07 example ID `R0042` | Stable IDs are five digits (`R00042`); the registry starts at `R00001`. |
| V6 roadmap row 9 "report 5–7 Dec" | Report, video and submission work run 5–10 Dec; final submission 10 Dec. |
| §02 rule text `withinAnyEnabledOrigin5km` | Read as "within the configured radius of an enabled origin" (V6.1-9). 5 km is the current configured value, not a constant. |

---

## V6.1-2 Stable requirements (unchanged by progress)

1. **Coverage:** one master dataset = union of seven 5 km circles (G01–G07), minus four hard exclusion compounds (UM, KK13, KK9, UMMC), with a 15 m review buffer. Haversine distance. Uncertain geometry is held for review, never admitted silently.
2. **Identity:** one permanent `restaurantId` per outlet (`R00001` style). Classification, zone, price or radius changes **never reassign or reuse an ID**; refreshes may retire or add IDs.
3. **Taxonomy:** C01–C06 non-exclusive browsing categories plus secondary views; evidence statuses VERIFIED > OSM_TAG_SUPPORTED > NAME_INFERRED > UNKNOWN; NAME_INFERRED never satisfies an exact or strict filter; up to 5 card labels, never padded.
4. **Unknown is not a value:** PX is not free or cheap; Z99 is not a destination; an empty cuisine is not a mismatch. No fabricated category, price, zone, diet or taste.
5. **Search:** hard constraints (masks, radius, strict budget, dietary/allergy) are never relaxed; unknown never satisfies a strict filter; no fixed Top 3.
6. **Providers and privacy:** permitted sources only; Google Place IDs only, no bulk persistence, no Google `priceLevel` converted to RM; no precise user location stored or sent to AI; manual search works when AI fails.
7. **Implementation constraints:** Java business logic, plain arrays with counters, UTF-8 TXT persistence, custom exceptions, Javadoc with Precondition/Postcondition, `config.txt`, shared `AIHelper`; no change to Member 1, 3 or 4 code from Member 2's branch.

---

## V6.1-3 Approval and status register (30 Nov 2026)

| Item | Approved | Status |
|---|---|---|
| Phase 3c Stage 2 production export (`restaurants.txt`, every outlet Z99 / PX) | **Approved 30 Nov** | **Executed and accepted 30 Nov** (commit `4bee1d5`). Results: `HANDOVER.md`. |
| Phase 4 before 3d / 3e | Approved 30 Nov; Stage 2 accepted, so authorised | Prompt prepared; not started |
| Phase 3d zones | Phase approved; **no zone approved** | **Not started.** `destination_zones.txt` holds only the Z99 placeholder. |
| Phase 3e prices | Phase and 40 + 15 sample approved; price policy V6.1-6 | **Not started.** Every outlet is PX. |
| R3 classification refinement | Proposal only | `docs/PHASE3C_R3_REFINEMENT_PROPOSAL.md` |
| Seven-origin 5 km coverage | Approved; **10 km needs further team approval** | Implemented in Phases 1–3a (reported) |
| Option B (generic Chinese/Indian → C01) and V5 labels | Member 2 approved | **Team-lead acknowledgement pending** |
| Plan v1.8 (A20) and `AGENTS.md` | Done (documentation only) | Edited 30 Nov; commit status in `HANDOVER.md` |
| Member 4 bridge, assistant calling Member 2 search, rating interface, `AIHelper` signature | — | Proposed / unread; verify before Phase 8 |

---

## V6.1-4 R2 dry-run snapshot (reported; authoritative copy in `HANDOVER.md`)

Source: `data/dryrun/phase3c_dryrun_report.txt`. Unique outlets unless stated; denominator 2,248.

| Measure | R2 dry run |
|---|---|
| Outlets with at least one primary category / none | 1,524 / 724 (the 724 stay in All Food) |
| Category VALUES total (overlap allowed) | 2,215 = 1,609 primary + S_CAFE 448 + S_BAKERY 81 + S_FOODCOURT 77 |
| Primary category membership | C01 488 · C02 174 · C03 223 · C04 74 · C05 154 · C06 496 |
| Category evidence (values) | OSM_TAG_SUPPORTED 2,144 · NAME_INFERRED 71 |
| Zones / prices | all Z99 / all PX |

Test counts, label distributions, hashes and the known mapping-row defect are in `HANDOVER.md`. Do not quote category VALUES as outlet counts.

---

## V6.1-5 Phase 3d — destination zones (specification; Not started)

| Topic | Requirement |
|---|---|
| Identity | `zoneId` (stable `Z_<SLUG>`), `zoneName` (display), `carpoolAreaName` (exact Member 4 `AreaDirectory` name or empty). |
| Never mapped | The umbrella names "Petaling Jaya" and "Kuala Lumpur"; Z99 is never a carpool destination. `data/carpool_area_reference.txt` (the 26 canonical names) is a typo guard only. |
| Geometry | `zones.v2`: `carpoolArea=` column; `RING\|OUTER` and `RING\|HOLE` rings (inside = in any outer ring and in no hole); CIRCLE type; `zones.v1` still loads. A boundary point counts as inside; NEAR_EDGE = within 50 m. |
| Precedence | OSM boundary, then OSM landuse, then project-defined, then smaller area, then `zoneId`. No snapping to the nearest zone. |
| Selection | Minimum 15 outlets per zone (`zone_settings.txt`), target 8–14 zones; zone boundaries are approved by the owner before use. |
| Compatibility report | Each of the 26 Member 4 areas reported COVERED / THIN (fewer than `minOutletsPerZone` outlets) / NOT_COVERED; detail in `ILMUCODE_PHASE3D_V2.md`. |
| Gates | Dry run (`--zone-dry-run`), owner review, then the exact words `APPROVE 3d PRODUCTION`. Zone membership never extends the seven-origin eligibility. |

---

## V6.1-6 Phase 3e — price evidence (specification; Not started)

### Evidence policy (Member 2 decision, 30 Nov)

| Source | `sourceType` | Accepted in `menus.txt` |
|---|---|---|
| Restaurant or brand website, official online menu or PDF | `OFFICIAL_WEBSITE` / `OFFICIAL_MENU` | Yes |
| Restaurant's own verified social page menu | `OFFICIAL_SOCIAL` | Yes |
| Menu independently seen on site, checker initials and date | `IN_PERSON_MENU` | Yes |
| Reviewed independent page or menu | `INDEPENDENT_WEBSITE`, `INDEPENDENT_MENU` | Yes (A21 conditions) |
| In-person receipt | `IN_PERSON_RECEIPT` | Yes, only if **outlet, item, price and date** can all be established. `OUTLET` scope only (never brand fan-out). Store numbers, a short `itemsSummary` and "on-site" as `sourceRef`; **no receipt image, no card digits, no personal data.** |
| OSM price-like tags | `OSM_TAG` | **No.** Research candidates only (`data/research/osm_price_candidates.csv`); the loader rejects them in `menus.txt` until an independent source above confirms the figure. Until then the outlet stays PX. |
| Google `priceLevel`, delivery platforms, review sites, blogs, user content, aggregators | — | **Rejected.** Never fabricate or estimate a price. |

A row needs `restaurantId`, `priceBasis`, `minRM`, `maxRM`, `sourceType`, `sourceRef`, `checkedAt`, `checkedBy`; otherwise it is rejected and the outlet stays PX. Rows older than 180 days are flagged STALE.

### Structure

| Topic | Requirement |
|---|---|
| Bases | `MEAL`, `ITEM`, `DRINK` stay separate (up to three rows per outlet); a row never mixes bases; group sets, buffets and delivery-only promotions are excluded from `MEAL`. |
| Scope | `OUTLET`, `BRAND`, `BRANCH_LIST`, plus optional `scopeNote`. Brand fan-out only on an exact OSM `brand` / `brand:wikidata` match (or an owner-approved alias) and only when the official page states the price applies to Malaysia or to that outlet. |
| `menus.v2` | `restaurantId\|priceBasis\|minRM\|maxRM\|sourceType\|sourceRef\|checkedAt\|checkedBy\|evidenceScope\|itemsSummary` + `scopeNote`; v1 still loads. |
| Bands | P1 ≤10 · P2 >10–20 · P3 >20–35 · P4 >35–50 · P5 >50 · PX unknown; `priceBandIds` = every band overlapping the evidenced range. |

### The 40 + 15 sample (approved)

| Group | Meaning |
|---|---|
| **40 primary** | Outlets whose evidence is collected in round one; they feed the budget filter and the demo. |
| **15 reserves** | Substitutes used only when a primary outlet has no usable evidence; same stratum and distance band; every swap logged. |

| Stratum | Primary / reserves |
|---|---|
| Local meals | 10 / 2 |
| Mamak | 4 / 2 |
| Western | 5 / 2 |
| Fast food | 5 / 2 |
| International | 6 / 2 |
| Desserts | 3 / 2 |
| Beverages and cafés | 7 / 3 |

At most 13 chain outlets, so at least 27 independents. The older "at least 4 per primary category" floor in the 3e addendum is superseded by these strata (desserts has 3). Anchor brands (3–5) are chosen only after an official-source probe shows RM prices with a stated scope; fewer than three is acceptable. Not a statistical sample; reports state this plainly.

### Reports and gates

Budget-match simulation at RM10, 15, 20, 30 (EXACT / PARTIAL / UNKNOWN); coverage split OUTLET vs BRAND; never-fabricate audit. PX outlets never satisfy an exact budget request and appear only as labelled "price not verified" alternatives. Dry run, owner review, then the exact words `APPROVE 3e PRODUCTION`.

---

## V6.1-7 Phase 3c R3 — controlled refinement (Proposed)

| Topic | Requirement |
|---|---|
| Scope | Additional tag synonyms and name-keyword candidates, the two keyword conflicts, and a brand format-review report. Detail: `docs/PHASE3C_R3_REFINEMENT_PROPOSAL.md`. |
| IDs | Permanent IDs are never altered; only classification columns may change; ID set and registry hashes are verified. |
| Evidence | Tag rows → OSM_TAG_SUPPORTED; name rows → NAME_INFERRED; no diet, taste, price or popularity from a name. |
| **C03 rule** | **A brand or name never creates C03.** C03 needs `amenity=fast_food` or verified quick-service evidence. Secret Recipe is not classified C03 by name or brand; any C03 membership today comes only from its OSM `amenity=fast_food` tag and is open to evidence-gated review. |
| Gates | Dry run only; owner review; `APPROVE R3 PRODUCTION`; a separate export after Stage 2. |

---

## V6.1-8 Search translation and Member 4 / Member 1 integration (Proposed)

| Student term | Translated to | Never broadened to |
|---|---|---|
| Sushi | dish SUSHI | all Japanese |
| Japanese | cuisine Japanese | all C05 |
| Mamak | cuisine Mamak | all C01 |
| Chinese | cuisine Chinese | all C01 |

Broader results appear only as labelled alternatives; halal is YES only with evidence. Member 4's assistant should call Member 2 search instead of filtering restaurants itself. Bridge: Member 1 passes `carpoolAreaName` as `destinationArea` when non-empty; hide empty categories; treat a lone "Restaurant" label as a fallback. Member 4 confirms the 26 names and whether Chinatown, Chow Kit and OUG-type areas are wanted. Team lead confirms whether 10 km is truly required and fixes the stale "10 km" in `TEAM_TASK_ALLOCATION.md` in a separate small PR. Member 2 does not edit Member 4 files.

---

## V6.1-9 Coverage radius is configuration

The Overpass query builder and the geographic status classifier read each origin's `radiusKm` from `reference_points.txt` (checked by search in the repository). `ReferencePointService.MAX_COVERAGE_RADIUS_KM = 5.0` is declared and unused; remove or externalise it in a later maintenance task. The Phase 6 "far from campus" threshold must also be configuration-driven. Any move to 10 km needs team approval, a new extraction, eligibility, deduplication/ID reconciliation, classification, zone and price re-runs, and new approved hashes.

---

## V6.1-10 Revised sequence (replaces V6 roadmap table)

| Step | Work | Dates / gate |
|---|---|---|
| 0 | Phase 3c Stage 2 export (after the gating issues in `HANDOVER.md` are cleared) | Review of ILMUCode's report |
| 1 | Phase 4: loader, basic search, `RestaurantConsole.run(Scanner in)`; in parallel, zone map checks and the official-source probe (no repo writes) | 30 Nov – 1 Dec |
| 2 | Phase 3d dry run → owner approval | Gate: `APPROVE 3d PRODUCTION` |
| 3 | Phase 5 (exact/partial, relaxation, sorting) with Phase 3e in parallel | 1 – 2 Dec; gate `APPROVE 3e PRODUCTION` |
| 4 | R3 mapping round | Gate: `APPROVE R3 PRODUCTION` |
| 5 | Phase 6 (browser location, nearest origin) | 2 Dec |
| 6 | Phases 7 – 8 (Places if a key exists; Food Discovery AI P0, manual fallback); verify `AIHelper` signature first | 3 Dec |
| 7 | Phase 9: integration, PR review (about 90 % target, not guaranteed) | 4 Dec; report, demo, submission 5 – 10 Dec |

---

## V6.1-11 Inventory additions (Section 11)

Data files: `restaurant_id_registry.txt`, `candidates_identified.txt`, `duplicate_decisions.txt`, `geo_settings.txt`, `dedup_settings.txt`; proposed `zone_settings.txt`, `carpool_area_reference.txt`, `data/research/*` (price worksheet, brand evidence, brand aliases, OSM price candidates), `data/format_review.txt` (R3, proposed). Classes: `FoodCategory`, `CardLabelBuilder`, `ZoneAssigner`, `OverpassQueryBuilder`, `GeoStatusClassifier`, `ReferencePointService`.

## V6.1-12 Open decisions

Team-lead acknowledgement of Option B and V5 labels · 10 km need · four duplicate pairs · the two keyword conflicts · Secret Recipe option A or B · zone list and boundaries · anchor brands · budget-match semantics and relaxation threshold · rating contract · `AIHelper` signature · feedback feature ownership · refresh scheduling (Q11).

## V6.1-13 Change log

| Version | Date | Change |
|---|---|---|
| V6.1 | 30 Nov 2026 | Status register; R2 snapshot; Stage 2 approved not executed; 3d and 3e specifications; price evidence policy; R3 proposal pointer; V6 corrections; `HANDOVER.md` split. |
