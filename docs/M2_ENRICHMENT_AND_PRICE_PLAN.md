# Member 2 — Enrichment and Price Classification Plan (PLANNING, revision 3.1)

**Status:** revision 3.1, 1 Dec 2026 (D-16…D-19 decided 15:39; the tax rule in §14.3 is corrected and §14.2, §14.6, §14.8 follow it; **§14 supersedes §13.2, §13.3 and the D-5/D-13…D-15, U-3, U-4 text; §13.4 and §13.5 stand**). Revision 2, 1 Dec 2026 (owner decided D-5, D-7, D-8 and added the Budget Compatibility mechanism; see §13, which **supersedes** §3 rows 8–10, the D-5/D-7/D-8 rows of §12 and the image paragraph of §7). D-2, D-3, D-4, D-6, D-9…D-12 and the new D-13…D-15 still await a reply. Nothing here is approved or executed. Decisions for the owner are in §12. The two ILMUCode prompts are drafts (`docs/ilmucode/ILMUCODE_ENRICHMENT_FOUNDATION.md`, `docs/ilmucode/ILMUCODE_PHASE5.md`); **do not paste them until the owner approves §12**.
**Unchanged:** permanent restaurant IDs, seven-origin 5 km coverage, the four exclusion compounds, evidence-aware classification, the 37-field `restaurants.v2` schema, FOP rules (arrays + counters, TXT, custom exceptions, Javadoc, W1–W10).
**Volatile numbers** (counts, test totals) belong in `docs/ilmucode/HANDOVER.md`; the figures below are as of 1 Dec.

---

## 1. Price evidence from Malaysian sources (what the bands must fit)

Household statistics are **not** per-meal spending; they are used only as background. Per-meal figures come from price surveys and dish prices.

| Evidence | Figure | Kind | Use for the bands |
|---|---|---|---|
| Belanjawanku 2024/2025 (UM Social Wellbeing Research Centre with EPF), Klang Valley dining-out price survey, Dec 2023–Sep 2024, food courts and restaurants, **fine dining and fast food excluded** | Nasi lemak bungkus RM3.00; fried rice / char kuey teow / mee hoon RM6.50; chicken rice RM7.00; rice + chicken/fish + vegetables + egg RM9.00; teh tarik RM2.60. Per-person meal budget: breakfast RM4.90, lunch RM9.00, dinner RM6.50 | Per-dish price survey | Everyday local meals sit **under RM10** |
| DOSM CPI average prices | Nasi lemak RM3.68 (2024); RM3.70 (2025, reported by The Star from DOSM) | Official average price | Hawker floor is RM3–4 |
| Menu Rahmah (KPDN) | Cooked set meal ceiling RM5; 3,210 registered premises (July 2026) | Government price ceiling | A **≤ RM5** tier exists in reality, so a lower bound of RM4 would wrongly exclude cheap meals |
| UM / public-university cafeteria schemes | UM economy rice sets RM3.50 or RM5 (2022); Menu Siswa Rahmah RM5 | Campus price ceiling | Student benchmark is RM3.50–5 on campus |
| Student budgets | B40 students: about RM10–12 per day for food (2019 report); most students spend RM201–400 per month in total (Tok & Cheah 2024, n = 454) | Survey / reporting | For many students **RM10 is a whole day**, not one meal |
| Outside-campus reality (news reports 2025–26) | Stall mixed rice now around RM10–15; a simple sit-down meal can reach RM20+ | Journalism | A real **RM10–15** everyday tier exists |
| Fast food and café (secondary, crowd-sourced) | Fast-food combo about RM20–22 in KL; brunch cafés about RM30–40 per person | Numbeo/Expatistan, Burpple | Fast food and cafés fall in **RM15–30**; brunch / casual dining in **RM30–50** |
| Premium | Hotel / premium buffets RM119–318 per person | Listings | **> RM50** is a small premium tier |
| DOSM HES 2024 | Restaurant & accommodation share of household spending rose to 17.0%; KL mean household spending RM8,178/month | Household (not per meal) | Context only: dining out is growing and KL is the costliest state |

**Limits:** no official source gives an average *per-meal* restaurant bill for UM students in PJ/KL; the crowd-sourced fast-food and café figures are indicative only. Our own dataset has **0 known prices** (all PX), so the real price distribution of our 2,248 outlets is unknown until Phase 3e evidence arrives. Band boundaries should therefore be easy to explain and cheap to revise.

## 2. Comparison of band structures

| | Original P1–P5 | Owner proposal (4 bands) | **Recommended (5 bands)** |
|---|---|---|---|
| Bands | ≤10 · 10–20 · 20–35 · 35–50 · >50 | RM4–15 · RM16–30 · RM31–50 · >RM51 | **≤10 · >10–15 · >15–30 · >30–50 · >50** |
| Gaps | None | **Yes**: RM0–3.99, RM15.01–15.99, RM30.01–30.99, RM50.01–50.99 have no band | None (continuous, cent-exact) |
| Student budget split | ≤10 kept | Lost: RM3 nasi lemak and RM15 set lunch look the same | ≤10 kept; RM10–15 visible |
| Fast food / café | Split at RM20, so a RM19 and a RM22 combo land in different bands | One RM16–30 band (good) | One >15–30 band (good) |
| Psychological anchors | 20 and 35 are weak anchors | 15 / 30 / 50 are strong | 10 / 15 / 30 / 50 are strong |
| Weakness | 35 has no market meaning | Gaps; floor of RM4 excludes Rahmah/cafeteria meals; mixes the two most important student tiers | One more chip than the proposal |

**Recommendation:** keep the owner's anchors 15 / 30 / 50, **add the RM10 split**, remove the RM4 floor and close the gaps. Keep the IDs **P1–P5** (the `priceBandIds` column and Phase 4 code already use them; only the boundaries change, and no outlet has a price yet, so nothing needs migrating). PX stays "unknown".

| ID | Label (frontend chip) | Interval on the MEAL price per person (RM, 2 d.p.) | Typical outlets |
|---|---|---|---|
| P1 | Budget (≤ RM10) | 0.00 ≤ p ≤ 10.00 | Mamak, hawker, economy rice, Menu Rahmah, kopitiam |
| P2 | Everyday (RM10–15) | 10.00 < p ≤ 15.00 | Food court set + drink, set lunches, noodle shops |
| P3 | Casual (RM15–30) | 15.00 < p ≤ 30.00 | Fast-food combos, café mains, casual chains |
| P4 | Mid-range (RM30–50) | 30.00 < p ≤ 50.00 | Brunch cafés, Japanese / Korean BBQ, steakhouse mains |
| P5 | Premium (> RM50) | p > 50.00 | Fine dining, buffets |
| PX | Price unknown | no accepted MEAL evidence | — |

Examples: RM15.50 → P3; RM30.90 → P4; RM50.50 → P5; RM10.00 → P1; RM10.01 → P2. Store prices as RM with 2 decimals; compare as integer **sen** (`Math.round(rm * 100)`) to avoid floating-point edge errors.

## 3. Price classification and search rules

**Who decides what:** the owner writes the band rules and `BudgetFilter`; Chihyang supplies RM evidence; the backend assigns bands automatically from evidence.

1. **Basis.** Prices are recorded per item with a basis: `MEAL` (a main dish or set for one person), `ITEM` (side, snack, dessert, bakery item), `DRINK`, `SET` (set meal for one, counts as MEAL), `SHARED` (dish for several people). **Only MEAL/SET evidence sets the restaurant's meal bands.** A drink or a side never proves an affordable meal.
2. **Per person.** `SHARED` items are divided by the stated portion (`servesPeople`) only when the menu states it; otherwise they are excluded from bands.
3. **Promotions.** Promotional or time-limited prices are stored with `isPromo=Y` and an end date; they never set the band.
4. **Range → bands.** From the outlet's accepted MEAL items: `minMealRM`, `maxMealRM`. `priceBandIds` = every band the range overlaps (e.g. RM8–22 → P1;P2;P3). Cards show "RM 8–22 (main meals)".
5. **Item level wins.** If item rows exist, the range is computed from them. A broad source range ("mains from RM12") is used only when no item rows exist for that basis.
6. **Drinks and desserts outlets.** For outlets whose primary category is C06 (cafés & drinks) or C04 (desserts), the frontend may search on `DRINK`/`ITEM` basis instead; it never mixes bases in one comparison.
7. **Unknown.** No accepted MEAL evidence → `PX`, `priceKnown=false`. Stale evidence (older than 180 days) is shown with "price checked <date>" and counts as UNKNOWN for **strict** budget.
8. **Search semantics — SUPERSEDED by §13.3 (Budget Compatibility).** The table below is kept only as the v1 baseline:

| User input | MATCH | FAIL | UNKNOWN |
|---|---|---|---|
| Band chips {P1, P2} | outlet bands overlap a chosen band | known bands, no overlap | PX |
| Max budget RM X | `minMealRM ≤ X` ("at least one main meal within budget"; label "from RM min") | `minMealRM > X` | PX |
| Both | must satisfy both | — | — |

9. **Strict vs normal.** `strictBudget=true`: UNKNOWN is hidden and budget is a hard constraint. `strictBudget=false`: UNKNOWN outlets appear only as ALTERNATIVE with the label "price unknown", never as EXACT.
10. **Relaxation.** Budget may relax **once** (+RM5, or to the next band) only when not strict, labelled CLOSE_MATCH "budget RM15 → RM20". Distance, strict budget and **halal are never relaxed**.
11. **Never:** Google `priceLevel` to RM, AI-guessed prices, OSM price tags as accepted evidence, delivery-app prices.

## 4. Revised task allocation

| Person | Responsibility | Output |
|---|---|---|
| **Chihyang** | Destination zones (keep/merge OSM boundaries, draw KL ones, names, count); actual RM price evidence (item level) | Zone GeoJSON; rows for `price_items.txt` |
| **Jiancheng (owner)** | Price bands and budget rules (`BudgetFilter.evaluate`, `RELAX_ORDER`); complete menus; storefront photos; halal evidence; contacts; approve all specs | Rows for `menu_assets.txt`, `storefront_photos.txt`, `dietary_evidence.txt`, `restaurant_contacts.txt`; shares menus with Chihyang as price evidence |
| **Claude** | Plans, schemas, queries, research, reviews, docs; checks every collected batch before it is loaded | Specs, review reports |
| **ILMUCode** | All Java code after approval | Loaders, validators, filters, endpoints, tests |
| **Members 1 / 3** | Frontend display (menu viewer, halal badge, call/website buttons); photo moderation and storage alignment | API agreement |

To avoid duplicate work, both collectors use one shared register (§9 shortlist rows), claim a row before collecting, and file menus once: a menu Jiancheng photographs also gives Chihyang item prices.

## 5. Collection strategies

### 5.1 Complete menus
1. **Desk first (10 min per outlet):** OSM `website` (209 outlets have one), the supplementary OSM contact query (§6), official site, official Facebook/Instagram menu posts. Chains: the official brand menu, recorded as `BRAND` scope only when the official page says it applies to all outlets.
2. **In person:** cluster visits by area (the pilot list in §9 is within about 0.3–0.7 km of G06/G07/G01, mostly Seksyen 17/Jalan Universiti). Ask permission before photographing ("Boleh saya ambil gambar menu untuk projek universiti?" / "可以拍菜单做大学项目吗？"). Photograph every page straight-on, prices visible, in order; then one storefront photo.
3. **Record:** one `menu_assets.txt` row per page; completeness COMPLETE / PARTIAL / UNAVAILABLE per menu version; transcribe MEAL items into `price_items.txt` (at least the cheapest and the most expensive main, plus 3–5 typical mains).
4. **Rights:** hosted images only with owner permission or team-taken with permission; otherwise `OFFICIAL_LINK` only. Never rehost Google, Xiaohongshu, TikTok or delivery-app images.

### 5.2 Storefront photos
Team-taken, landscape, sign and entrance visible, no identifiable faces or number plates (re-take or crop), one per outlet, branch confirmed against the address/coordinates. Placeholder when missing.

### 5.3 Halal evidence
1. **Certified:** search the official Malaysian halal directory (JAKIM / state JAIN/MAIN records) by premise name; record certificate number, issuing body, expiry; confirm the certificate covers **this outlet** (certificates are premise-specific). In person, a displayed current certificate is acceptable evidence when photographed with its number and expiry visible.
2. **Indicated:** official website/social declaration ("halal" claim), in-person signage without a certificate, OSM `diet:halal=yes|only`. Wording: "Halal indicated (not verified)". Never call a declaration "self-certified".
3. **Non-halal:** explicit evidence only (menu lists pork/alcohol dishes, "non-halal" signage or statement, OSM `diet:halal=no`, pending decision D-7).
4. **Unknown:** everything else. Never inferred from cuisine, name, ownership, vegetarian food or "pork-free". Absence from the directory is not proof of non-halal.

### 5.4 Contacts
1. Run the prepared supplementary OSM query (`docs/research/osm_contact_supplement_query.overpassql`, all 2,248 IDs) for `phone`, `contact:*`, `website`, social links, `opening_hours`, `diet:halal`, `diet:pork`.
2. Verify the top-priority outlets against official sources; chain hotlines stored with `scope=BRAND_HOTLINE`, never copied to every branch as an outlet number.
3. Normalise phone numbers to `+60…`, keep the raw display form; no personal numbers; UNKNOWN if not found.

## 6. Existing OSM data (measured 1 Dec on the 2,248 production outlets)

| Field | Outlets with a value | Note |
|---|---|---|
| `website` (stored in `restaurants.v2`) | 209 (9.3%) | Desk-research starting point |
| `contact:website` (raw) | 3 | — |
| `opening_hours` | 447 (19.9%) | Already stored |
| `address` | 789 (35.1%) | Helps branch matching |
| `brand` | 285 (12.7%) | Chain detection |
| Phone / WhatsApp / social | **not in our export** (the 29 Nov query did not request them) | Use the supplementary query |
| `diet:halal` | yes 58 · only 3 · no 20 · none 2,167 | Today `factualTags` keeps only the 58 "yes"; "only" (3) and "no" (20) are dropped. Fix in R3 / enrichment import |
| `check_date` | 83 | Freshness signal |

Automated supplementary collection is possible **only from OSM** (open licence, by our stored IDs, no change to the master dataset). Google Places stays a separate, optional Phase 7 item with its own licence rules.

## 7. Proposed TXT schemas (all keyed by permanent `restaurantId`; never written by the dataset exporter)

All files: UTF-8, line 1 `#schema=<name>.v1|source=...`, line 2 header, `|` separated, `TxtCodec` escaping, multiple rows per outlet allowed, unknown = empty or `UNKNOWN`. Loaders reject and count rows whose `restaurantId` is not in `restaurants.txt` (orphans) or whose field count is wrong.

| File | Columns | Notes |
|---|---|---|
| `data/price_items.txt` (new) | itemId, restaurantId, itemName, variant, basis(MEAL/SET/ITEM/DRINK/SHARED), priceRM, servesPeople, isPromo, promoUntil, dineInOrDelivery, sourceType, sourceRef, menuAssetId, scope(OUTLET/BRAND/BRANCH_LIST), scopeNote, checkedAt, checkedBy | Item-level source of truth |
| `data/menus.txt` (existing `menus.v2`, reused) | restaurantId, priceBasis, minRM, maxRM, sourceType, sourceRef, checkedAt, checkedBy, evidenceScope, itemsSummary, scopeNote | Only for sources that give a **range** without items; ignored for a basis that has item rows |
| `data/dietary_evidence.txt` | evidenceId, restaurantId, halalStatus(HALAL_CERTIFIED/HALAL_INDICATED/NON_HALAL), sourceType(HALAL_DIRECTORY/CERTIFICATE_ON_SITE/OFFICIAL_WEBSITE/OFFICIAL_SOCIAL/IN_PERSON_SIGNAGE/MENU_CONTENT/OSM_TAG), sourceRef, certificateNo, issuingBody, validUntil, scope, checkedAt, checkedBy, note | Resolver: valid certificate → CERTIFIED; else non-conflicting INDICATED or NON_HALAL; conflict → UNKNOWN + report |
| `data/menu_assets.txt` | assetId, restaurantId, menuVersion, pageIndex, pageTotal, assetType(IMAGE/PDF/LINK), path, sourceType, sourceUrl, permission(OWNER_PERMISSION/TEAM_TAKEN_WITH_PERMISSION/LICENSED/LINK_ONLY), displayMode(HOSTED_MEDIA/OFFICIAL_LINK), completeness, branchScope, checkedAt, checkedBy, note | Ordered pages; swipe, scroll and zoom in the frontend |
| `data/storefront_photos.txt` | photoId, restaurantId, path, photographer, permission, captureDate, branchVerified, privacyChecked, checkedBy, note | One primary photo per outlet |
| `data/restaurant_contacts.txt` | contactId, restaurantId, contactType(PHONE/WHATSAPP/WEBSITE/FACEBOOK/INSTAGRAM), valueRaw, valueNormalized, scope(OUTLET/BRAND_HOTLINE), sourceType, sourceRef, checkedAt, checkedBy | A verified WEBSITE row overrides the OSM `website` column for display |

**Image files:** `media/menus/<restaurantId>/<menuVersion>/<pageIndex>.jpg` and `media/storefront/<restaurantId>.jpg`, compressed to about 300 KB, readable prices kept. Whether `media/` is committed to Git or kept in a shared drive is decision D-8.

**Re-export safety:** `restaurants.txt` keeps only the derived price columns (`priceKnown`, `minPriceRM`, `maxPriceRM`, `priceBasis`, `priceBandIds`, `priceSource`, `priceCheckedAt`), recomputed from `price_items.txt`/`menus.txt` at every export. R3, zone and price re-exports read the enrichment files and never write them, so collected data cannot be erased.

## 8. Frontend API requirements (to agree with Member 1 before code)

- `POST /api/restaurants/search` adds: `priceBands` (array of P1–P5), `maxBudgetRM`, `priceBasis` (default MEAL), `strictBudget`, `halalFilter` (`ALL` / `CERTIFIED_ONLY` / `INCLUDE_INDICATED` / `NON_HALAL_ONLY`).
- Each result adds: `halalStatus`, `halalSource`, `priceLabel` ("RM 8–22 (main meals)" or "Price unknown"), `priceBandIds`, `hasMenu`, `hasStorefrontPhoto`.
- `GET /api/restaurants/{id}` adds an `enrichment` block: `halal {status, sourceType, certificateNo, validUntil, checkedAt}`, `menu {completeness, displayMode, officialUrl, pages:[{index, url, type}], checkedAt}`, `storefront {url, credit} | null`, `contacts [{type, value, scope}]`, `price {basis, minRM, maxRM, bands, sourceType, checkedAt, stale}`.
- `GET /api/price-bands` returns the band table (IDs, labels, intervals) so the frontend never hard-codes boundaries.
- Media served read-only under `/media/**` from the configured media folder (a Member 2 config class; no edit to `CorsConfig`).

## 9. Pilot shortlist (validate the workflow on 8 outlets first)

Chosen to cover every stratum, chains and independents, and one walkable cluster near G06/G07 (KK13 / KK9). These also count toward the 40 + 15 sample.

| # | ID | Outlet | Stratum | Chain? | Nearest gate (km) | Why |
|---|---|---|---|---|---|---|
| 1 | R01027 | Nasi Kandar Al Bismi | Mamak | No | G06 0.57 | P1 anchor; halal check |
| 2 | R00377 | Heritage Kopitiam | Local | No | G06 0.61 | Kopitiam; has address |
| 3 | R01118 | KFC | Fast food | Yes | G07 0.28 | Tests BRAND vs OUTLET scope and certificate per premise |
| 4 | R01245 | Sushi King | International | Yes | G06 0.35 | Multi-band menu (P2/P3) |
| 5 | R01148 | Jake's Charbroil Steaks | Western | No | G05 0.44 | Has website; tests P4/P5 |
| 6 | R00363 | Kwong Wah Ais Kacang | Desserts | No | G06 0.51 | ITEM basis; halal probably unknown |
| 7 | R00514 | ZUS Coffee | Drinks | Yes | G01 0.64 | DRINK basis only |
| 8 | R01192 | Lucky Seafood | Chinese family-style | No | G06 2.06 | Sharing dishes beside individual items (replaces R00795 Toothless Coffee, D-24) |
| 9 | R00461 | Warung Kerinchi Nasi Campur | Build-your-own plate | No | G01 1.24 | Rice and side components (preferred build-your-own pilot; fallback R00274 Double Three Mixed Rice, 2.05 km G06) |
| reserve | R01945 | Sri Ayutthaya | International | No | G05 0.39 | Has website |

Success test after the pilot: every file loads with 0 orphans and 0 rejected rows; each outlet has menu status, price range (or PX with reason), halal status with source, storefront photo or placeholder reason, contact or UNKNOWN; average collection time per outlet recorded to plan the remaining 32 + 15.

## 10. Prompts (drafts)

- `docs/ilmucode/ILMUCODE_ENRICHMENT_FOUNDATION.md`: loaders, validators, halal resolver, band classifier, enrichment API block, coverage counters; empty headers and fixtures only.
- `docs/ilmucode/ILMUCODE_PHASE5.md`: full search engine with halal (hard), price bands and budget (owner's TODOs), relaxation, labels, sorting, paging, console.

## 11. Revised sequence

1. Owner approves §12 (today).
2. Contact supplement query run by the owner in Overpass Turbo; Claude analyses the CSV.
3. ILMUCode: enrichment foundation (1 Dec), then Claude review.
4. Pilot collection of 8 outlets (1–2 Dec, owner + Chihyang), loaded through the new validators; Claude checks.
5. Phase 5 (2 Dec), with zones / prices / halal still mostly UNKNOWN; remaining 32 + 15 collection continues in parallel.
6. 3d dry run when Chihyang's zone GeoJSON arrives; 3e price export after the sample; R3 (dish/meal evidence, halal "only"/"no" tags); integration 4 Dec.

## 12. Decisions requiring owner approval

| ID | Decision | Recommendation |
|---|---|---|
| D-2 | Price bands | P1 ≤10 · P2 >10–15 · P3 >15–30 · P4 >30–50 · P5 >50 · PX; IDs kept; cent-exact intervals |
| D-3 | Price basis | MEAL/SET sets bands; DRINK/ITEM only for drinks/dessert browsing; SHARED only with stated portions; promos never set bands |
| D-4 | Band assignment | All bands overlapped by the MEAL min–max range |
| D-5 | Max-budget meaning | **DECIDED (rev 2):** per person per meal; two-level Budget Compatibility, range-based essential, item ratio as enhancement; §13.3 |
| D-6 | Relaxation | Budget relaxes once (+RM5 / next band) only when not strict; halal, distance, strict budget never relax |
| D-7 | OSM halal tags | **DECIDED (rev 2):** `yes`/`only` → HALAL_INDICATED, `no` → NON_HALAL, both `OSM_TAG_SUPPORTED`, never shown as verified; evidence tiers; conflicts flagged; §13.4 |
| D-8 | Media storage | **DECIDED (rev 2):** hybrid; originals on a shared drive, approved compressed assets plus TXT manifests in Git; §13.5 |
| D-9 | Price source of truth | `price_items.txt` (items) over `menus.txt` (ranges) per basis |
| D-10 | API additions | As §8, after Member 1 agrees |
| D-11 | Pilot | The 8 outlets + 1 reserve in §9 |
| D-12 | Sequence | Enrichment foundation and pilot before Phase 5, as §11 |

| D-13 | `price_profile.txt` | **APPROVED (rev 3)** with refinements: menu-photo completeness (`menu_assets`) and structured-price completeness (`price_profile`) are separate; taxMode adds NONE_VERIFIED; never assume rates (§14.3) |
| D-14 | Thresholds and partial menus | **APPROVED (rev 3):** configurable 100 / 50; partial needs ≥ 5 eligible dishes and is capped at STRONG_MATCH; always show affordable count and sample size (§14.2) |
| D-15 | Listed vs payable price | **APPROVED (rev 3):** bands on listed price, exact budget on payable price when charges are known; unknown charges are disclosed and never "guaranteed" (§14.2) |
| D-16 | Unknown additional charges | **APPROVED (rev 3.1) with refinement:** such outlets appear in normal budget search labelled "Additional charges not confirmed"; never a guaranteed strict match; shown as a separate group of unconfirmed alternatives; limit never relaxed; `requireConfirmedCharges` hides them (§14.2) |
| D-17 | Menu data structure | **APPROVED (rev 3.1):** restructured `price_items.txt`, `price_profile.txt`, extended `menus.txt`; item-level prices win over ranges; conflicts flagged for review; collection roles split to avoid duplicate work (§14.3) |
| D-18 | Owner's Java methods | **APPROVED (rev 3.1):** you implement `selectSuitablePortion`, `classifyRange`, `tierFor`; counting is optional; guide and contracts in `docs/ilmucode/BUDGET_METHODS_GUIDE.md`; gate 4 Dec (§14.5) |
| D-19 | Service tax and service charge | **CORRECTED (rev 3.1), per the Customs F&B guide as you cited it:** both are calculated on the listed price, never on each other; RM10.00 + 10% + 6% = RM11.60; rates are never assumed; per-charge modes; verify on pilot receipts (§14.3) |
| U-3 | Chihyang range rule | **APPROVED:** minimum and maximum must name real main-meal items (§14.4) |
| U-4 | Variants | **APPROVED with refinement, superseded by Method B** (§14.4) |
| U-8 | Media directory | **PENDING** team lead and Member 1; ILMUCode does not choose the path |
| U-9 | Shared drive | **PROPOSED** Google Drive folder |
| D-20 | Budget intent | **APPROVED (1 Dec)**: `budgetIntent` default MAIN_MEAL; also LIGHT_MEAL, SNACK, DESSERT, DRINK (§15.2) |
| D-21 | Schema amendment | **APPROVED, resolved to no new fields**: existing fields represent every serving distinction; only a documented `SIDE` mealType value is added; separate stage with a test gate (§15.5) |
| D-22 | Combos and sides | **APPROVED with clarification**: dynamic or component-built meals deferred; explicitly priced individual sets stay eligible; `SIDE` never establishes main-meal affordability |
| D-23 | Serving classification | **REVISED/APPROVED**: majority guard removed; six logical classes; meal type, serving model and serving evidence kept separate; UNKNOWN versus verified no-eligible-item distinguished (§15.3–15.4) |
| D-24 | Pilot | **APPROVED**: Lucky Seafood replaces Toothless Coffee; Warung Kerinchi Nasi Campur preferred build-your-own pilot |
| D-25 | AI-assisted transcription | **APPROVED**: drafts allowed; every production price checked against the source by a human |

**Documentation amendments after approval:** plan v1.9 with A21 (price bands, enrichment files, halal states, task split); `AGENTS.md` (new files are enrichment data, never written by exporters); `HANDOVER.md` (decisions D-2…D-12, pilot status); V6.1 price-band rows; `ILMUCODE_PHASE3E_V2_ADDENDUM.md` bands; `ILMUCODE_PHASE3D_V2.md` (D-1, no 26-area mapping).

## Sources

- DOSM, Household Expenditure Survey 2024 (release, Oct 2025): https://www.dosm.gov.my/portal-main/release-content/household-expenditure-survey-report--malaysia--states
- SWRC (Universiti Malaya) & EPF, Belanjawanku 2024/2025, Tables 16–17: https://cdnc.heyzine.com/files/uploaded/20e08fb30fa335bd5ff1a42a323140c9795fa0cf.pdf
- DOSM average prices via The Star / ANN (nasi lemak 2019–2025): https://asianews.network/?p=305509
- DOSM Annual CPI 2024 via Bernama/NST: https://www.nst.com.my/amp/news/nation/2025/04/1209309/prices-everyday-favourite-foods-almost-double-over-13-years-dosm-data
- Menu RAHMAH registrations (RinggitPlus, Jul 2026): https://ringgitplus.com/en/blog/personal-finance-news/more-than-3200-food-premises-are-taking-part-in-menu-rahmah.html
- UM economy rice sets (NST 2022): https://nst.com.my/amp/news/nation/2022/07/812587/um-offers-economy-rice-set-meals-students
- Student food budgets (The Malaysian Insight 2019): https://www.themalaysianinsight.com/s/145212
- Tok & Cheah (2024), Factors influencing students' cost of living, IJBF 19(1): https://doi.org/10.32890/ijbf2024.19.1.5
- Straits Times via ANN on Menu Rahmah and stall prices (2025): https://asianews.network/?p=273305
- Numbeo, Kuala Lumpur restaurant prices: https://www.numbeo.com/cost-of-living/in/Kuala-Lumpur ; Expatistan combo meal: https://expatistan.com/price/big-mac/kuala-lumpur
- Burpple brunch lists (KL): https://burpple.com/list/503633/10-places-for-brunch-in-kl
- RinggitPlus Ramadan buffets 2026: https://ringgitplus.com/en/blog/the-experts-corner/the-ultimate-ringgitplus-guide-to-klang-valleys-best-ramadan-buffets-in-2026.html

---

## 13. Revision 2 — decisions D-5, D-7, D-8 and Budget Compatibility (1 Dec, 14:21)

### 13.1 What changed
| Area | Before | Now |
|---|---|---|
| Max budget | MATCH when the cheapest main meal ≤ budget | Budget Compatibility: range level, then item ratio where data allows; new sort `BEST_BUDGET_MATCH` |
| OSM halal | tags proposed as indicated | `yes`/`only` → INDICATED, `no` → NON_HALAL, all with evidence status `OSM_TAG_SUPPORTED`; evidence tiers decide conflicts |
| Media | folder, storage open | Hybrid: raw on a shared drive, approved compressed assets in Git with TXT manifests |
| Contacts | collection plan | Stay Member 2's responsibility (§5.4, `restaurant_contacts.txt`), unchanged |
| `restaurants.v2` | 37 fields | **Still 37 fields.** Compatibility is computed at query time and never stored |

### 13.2 Data model additions (needs D-13)
Evidence completeness is a collector's declaration, not something the code can guess. One new file, one row per outlet per basis:

`data/price_profile.txt`: `restaurantId, basis, completeness(COMPLETE_MENU|PARTIAL_MENU|RANGE_ONLY), taxMode(INCLUSIVE|EXCLUSIVE|UNKNOWN), taxPct, serviceChargePct, sourceRef, checkedAt, checkedBy`

- Tax and service-charge rates are **recorded from the menu or receipt footer, never assumed**. Empty = unknown; the listed price is then used and the card says "tax and service charge not confirmed".
- `price_items.txt` gains two columns: `dishTags` (empty until R3, so a later dish filter can restrict "relevant meals") and `itemGroup` (variants of one dish share it, so S/M/L of one dish count once).
- `menus.txt` keeps range-only evidence. Validator: `COMPLETE_MENU`/`PARTIAL_MENU` need item rows; `RANGE_ONLY` needs a `menus.txt` row; mismatches are rejected and counted.
- Effective price in sen = listed × (100 + taxPct + serviceChargePct) / 100 when `taxMode=EXCLUSIVE`, rounded half up, integer arithmetic only. `INCLUSIVE` and `UNKNOWN` use the listed price.
- Price bands (D-2) use the **listed** price (D-15), so frontend categories stay independent of the exact budget and of tax.

### 13.3 Budget Compatibility
**Meaning:** `maxBudgetRM` = the most the user will spend per person per meal. Relevant meals = basis MEAL/SET, not promo, not stale, SHARED only when `servesPeople` is stated. Under the default MAIN_MEAL intent, drinks, snacks, desserts, sides and unrelated dishes do **not** count; other intents count their own item type (§15.2); `SIDE` never counts. Once R3 gives dish evidence, a dish filter restricts relevant meals to items whose `dishTags` match.

**Level 1 — range status** (from min/max relevant effective price B = budget):

| Status | Rule |
|---|---|
| FULL_RANGE_WITHIN_BUDGET | max ≤ B |
| SOME_AFFORDABLE_OPTIONS | min ≤ B < max |
| OVER_BUDGET | min > B |
| UNKNOWN | no relevant evidenced price (PX) or stale |

**Level 2 — affordability ratio** (only with item rows):
`ratio = itemGroups with price ≤ B ÷ itemGroups with a recorded relevant price`, computed with integers (`affordable × 100 ≥ total × threshold`), never from min/max alone.

| Evidence | Level 2 |
|---|---|
| COMPLETE_MENU | ratio and tier |
| PARTIAL_MENU | ratio shown as "based on N items"; needs at least `partialMinItems` (default 5), otherwise treated as RANGE_ONLY; capped at STRONG_MATCH |
| RANGE_ONLY | no ratio; Level 1 only |

**Tiers** (configurable, defaults from the owner): 100% FULL_MATCH · 50% to <100% STRONG_MATCH · >0% to <50% LIMITED_MATCH · 0% NO_RECORDED_MATCH · insufficient evidence UNKNOWN. Consistency: OVER_BUDGET ⇒ 0%; FULL_RANGE ⇒ 100% on a complete menu.

**Combined result:** `budgetMatch` (tier or, for range-only, FULL_RANGE → FULL_MATCH, SOME_AFFORDABLE → SOME_AFFORDABLE, OVER_BUDGET → NO_RECORDED_MATCH), `budgetEvidence` (COMPLETE/PARTIAL/RANGE_ONLY), `affordabilityPercent` (null when no ratio), `budgetExplanation`.

**Behaviour**
- **Strict:** requires `budgetMatch` in {FULL_MATCH, STRONG_MATCH, LIMITED_MATCH, SOME_AFFORDABLE}. UNKNOWN and NO_RECORDED_MATCH are hidden. Strict **never** raises the limit.
- **Non-strict:** unconfirmed-charge outlets appear in the normal list with the same label; UNKNOWN only as ALTERNATIVE "price unknown". The one-time soft relaxation (D-6, +RM5 or next band) stays, is labelled "budget RM15 → RM20", and never applies to strict, distance or halal.
- **Bands and exact budget are separate filters** combined with AND (the approved "Both").
- **Sort `BEST_BUDGET_MATCH`** (only when `maxBudgetRM` is set, else the engine falls back to DISTANCE and says so): tier (FULL > STRONG > LIMITED > SOME_AFFORDABLE > UNKNOWN > NO_RECORDED), then ratio descending, then evidence (COMPLETE > PARTIAL > RANGE_ONLY), then distance, name, ID.
- **Explanations** (examples): "6 of 8 main meals (75%) within RM15 · complete menu · checked 2 Dec"; "Mains RM8–RM22, some within RM15 · range only"; "Tax and service charge not confirmed".

### 13.4 Halal evidence (D-7)
- `diet:halal=yes|only` → HALAL_INDICATED; `diet:halal=no` → NON_HALAL; both `evidenceStatus=OSM_TAG_SUPPORTED`; missing tag → UNKNOWN. The original tag text, source and date are stored (`originalTag`, `sourceType=OSM_TAG`, `checkedAt`). Wording on the card: "Reported non-halal (OSM tag, not verified)".
- **Tiers:** T1 valid unexpired certificate (directory or on-site, with number) · T2 independent evidence (official website or social, signage, menu content) · T3 OSM tag. A higher tier overrides a lower one and the contradiction is written to the review report (`CONFLICT_REVIEW`). Contradiction inside one tier → UNKNOWN + review. An expired certificate does not count as T1 and is flagged `CERT_EXPIRED`.
- `dietary_evidence.txt` gains `originalTag`, `evidenceStatus(VERIFIED|OSM_TAG_SUPPORTED|REVIEW)`, `reviewFlag`.
- Halal is still a hard filter that is **never relaxed** and never inferred from cuisine or name.

### 13.5 Media storage (D-8)
- **Shared drive (not in Git):** originals, raw menu photographs, PDFs and permission/verification evidence. Layout `raw/<restaurantId>/…`. Needs a drive link both of you and the team lead can read.
- **Git (approved, application-ready only):** `media/menus/<restaurantId>/<menuVersion>/<page>.jpg`, `media/storefront/<restaurantId>.jpg`, plus manifests `menu_assets.txt` and `storefront_photos.txt` with **relative** paths.
- **Compression:** long edge ≤ 1600 px for menus (price text must stay legible; check at 100% zoom before approval), ≤ 1200 px for storefronts, JPEG about 70–80%, target ≤ 200 KB per menu page and ≤ 120 KB per storefront. Estimate for 55 outlets at about 3 pages each: roughly 40 MB. Proposed repository media cap: 50 MB until the team lead agrees otherwise.
- **Manifest fields:** source, outlet identity (restaurantId, branch check), `checkedAt`, `permission` (OWNER_PERMISSION / TEAM_TAKEN_WITH_PERMISSION / LICENSED / LINK_ONLY), page order for multiple pages.
- **Rule:** no image enters `media/` without a `permission` value that allows hosting; otherwise `displayMode=OFFICIAL_LINK`.
- **Re-export safety:** dataset exporters read enrichment files and never write them; a test fails if any exporter touches them.

### 13.6 Feasibility within FOP rules and the deadline (integration 4 Dec)
| Piece | Effort | Verdict |
|---|---|---|
| Range level (Level 1), tiers for range-only, strict rule, explanation text | one small pure class plus filter, integer arithmetic only | **Essential. Do in Phase 5 (2 Dec).** |
| Item ratio, partial rule, `BEST_BUDGET_MATCH` ordering | loop over an array of items per outlet, integer percent | **Enhancement. Build behind `app.budget.item-level-enabled`**; if time runs short it switches off with no change to Level 1 |
| Tax-adjusted price | one integer formula; needs `price_profile.txt` | Enhancement, same flag |
| FOP fit | arrays + counters, abstract `RestaurantFilter` with `BudgetFilter` subclass (W6 polymorphism), custom exceptions, hand-written merge sort, TXT files | Fits |

**Honest coverage:** after the pilot and the planned 32 + 15 outlets, about 55 of 2,248 outlets (2.4%) will have any price evidence; most will be range-only or partial. Almost all other outlets are UNKNOWN, so strict budget will return few results and non-strict search will show many "price unknown" alternatives. This is a data-coverage limit, not a code limit. The empty-result message must say so.

### 13.7 Remaining technical uncertainties (answer or accept the default before code)
| # | Uncertainty | Default if you do not decide |
|---|---|---|
| U-1 | What counts as a "relevant main meal" for cafés and bakeries whose cheapest MEAL is a pastry set | Collectors tag basis strictly; Claude spot-checks every batch |
| U-2 | Partial menus: minimum items and cap | 5 items, capped at STRONG_MATCH |
| U-3 | Range-only SOME_AFFORDABLE: the range minimum must come from a real MEAL item, not a drink or promo | Chihyang's range rows must cite the item behind the minimum |
| U-4 | Variants (small/large) and set vs à la carte duplicates | One `itemGroup` counts once, using its cheapest standard variant |
| U-5 | Chain menus (BRAND scope) applied to a local outlet whose prices differ | BRAND-scope prices count as RANGE_ONLY, not COMPLETE |
| U-6 | Minimum spend per person or mandatory drink/cover charge | Not modelled; note in `scopeNote`, shown as a card caveat |
| U-7 | Staleness 180 days applies to strict budget | Keep |
| U-8 | Where `media/` lives for the frontend: repo root vs the frontend's static folder; a root folder is not packaged inside a Spring jar | Ask the team lead; backend serves `app.media-dir` (default `../media`) |
| U-9 | Which shared drive, and read access for the team lead | You choose; record the link in `HANDOVER.md` |
| U-10 | Redistribution rights for photographed menus | Hosted only with a recorded permission; otherwise official link. I am not a lawyer; ask the outlet |
| U-11 | `BEST_BUDGET_MATCH` needs a new `sortBy` value in the contract with Member 1 | Add after Member 1 agrees (§8) |
| U-12 | Thresholds (100 / 50) and the effect of 1-item evidence (1 of 1 = 100%) | Require `partialMinItems`; complete menus of one item are allowed only if declared COMPLETE |
| U-13 | Per-outlet tax/service data is rarely visible online | Mostly UNKNOWN; do not block on it |
| U-14 | Contact data privacy | Business numbers only; no personal numbers |

### 13.8 Status of the prompts
Both drafts were updated for revision 2 and remain **unpasted**. Order: approve D-13…D-15 (and answer U-1…U-14 or accept defaults) → foundation prompt → Claude review → pilot → Phase 5 prompt. The owner still writes two small pieces of `BudgetFilter` (see the Phase 5 draft).

---

## 14. Revision 3 — Data-driven meal affordability (Method A + Method B), 1 Dec 15:17

*Corrections first:* `data/menus.txt` is `menus.v1` (not v2) and holds only its header line, and the importer only counts its rows, so its header can be extended safely. And I should not have called the tax formula settled in §13.2; see D-19.

### 14.1 Principle
The engine answers: "can this user get a **suitable single-person main meal** within their per-person budget, and how many such choices exist?" It never infers weight, portion, satiety or nutrition, never divides a sharing dish by an invented diner count, and keeps UNKNOWN as UNKNOWN. Collecting **menu photos** (`menu_assets`) and **structured prices** (`price_items`) are separate jobs: a complete photo set does not make the prices complete.

### 14.2 Architecture: ten steps, each a small function
| # | Step | Where | Who writes it |
|---|---|---|---|
| 1 | Load structured items for the outlet | `EnrichmentService` | ILMUCode |
| 2 | Keep items relevant to the request: rows whose `mealType` belongs to the selected `budgetIntent` (default MAIN_MEAL → MAIN; table in §15.2); `SIDE` never; `dishType` only when R3 data exists | `BudgetEvaluator` | ILMUCode |
| 3–5 | Validate suitability, group variants by `dishId`, **select the cheapest suitable standard single-person portion per dish** | `MealPortionSelector.selectSuitablePortion` | **You** |
| 6 | Payable price in sen from listed price + `price_profile` | `PriceCalculator.payableSen` | ILMUCode |
| 7 | Eligible min and max payable prices | `BudgetEvaluator` | ILMUCode |
| 8 | Compare with the budget → range status | `BudgetCompatibility.classifyRange` | **You** |
| 9 | Count affordable dishes and compute the ratio tier when data allows | `BudgetEvaluator.countAffordable` + `BudgetCompatibility.tierFor` | ILMUCode + **You** |
| 10 | Final `BudgetResult` and explanation text | `BudgetEvaluator` | ILMUCode |

**Level 1 (range)** `FULL_RANGE | SOME_AFFORDABLE | OVER_BUDGET | UNKNOWN`: max ≤ B; min ≤ B < max; min > B; no eligible evidence. A price equal to B is affordable.
**Level 2 (ratio)** counts distinct **dishes**, never the interval: `affordableDishes ÷ eligibleDishes`, integers only, tiers 100 FULL / 50 STRONG / >0 LIMITED / 0 NO_RECORDED / no eligible dishes UNKNOWN.

**Final `budgetMatch`:** `FULL_MATCH, STRONG_MATCH, LIMITED_MATCH, AFFORDABLE_OPTION_FOUND, NO_RECORDED_MATCH, UNKNOWN`.
| Evidence | Result |
|---|---|
| `COMPLETE_MENU` | tier from the ratio |
| `PARTIAL_MENU`, ≥ 5 eligible dishes | tier from the ratio, **capped at STRONG_MATCH** |
| `PARTIAL_MENU`, < 5 eligible dishes | no tier; `AFFORDABLE_OPTION_FOUND` if min ≤ B, else `NO_RECORDED_MATCH` |
| `RANGE_ONLY` (menus.txt) | never a tier or ratio; `AFFORDABLE_OPTION_FOUND` if min ≤ B, else `NO_RECORDED_MATCH` |
| Eligible dishes = 0 | `NO_RECORDED_MATCH` when the menu is verified `COMPLETE_MENU` and no in-intent row has unknown serving (e.g. only sharing dishes, group sets or sides: "no individual option on the verified menu"); otherwise `UNKNOWN` (menu incomplete, or serving evidence insufficient). Rule in §15.4 |

Wording rules: a smaller sample can show that an affordable meal exists but never rates the whole restaurant; for partial or range-only evidence, `NO_RECORDED_MATCH` reads "no affordable recorded option (menu incomplete)", never "unaffordable". Always return `affordableCount`, `eligibleCount`, `excludedCount` (with reasons), `percent` (null when no ratio), `evidence`, `certainty`.

**Certainty (D-19):** `CONFIRMED` when both the service-charge mode and the tax mode are known (INCLUDED, EXCLUDED with a percentage, or ABSENT_VERIFIED); otherwise `CHARGES_NOT_CONFIRMED`. Payable price uses only confirmed charges; an unknown charge adds nothing and sets the flag.
**Strict budget (D-16):** `CONFIRMED` outlets with FULL / STRONG / LIMITED / AFFORDABLE_OPTION_FOUND are the EXACT matches. `CHARGES_NOT_CONFIRMED` outlets whose **listed** price passes appear in a **separate group of unconfirmed alternatives** (`unconfirmedAlternatives`) labelled "Additional charges not confirmed", never as guaranteed matches and with no tolerance added to the user's limit. UNKNOWN and NO_RECORDED_MATCH are hidden. Request flag `requireConfirmedCharges=true` removes the unconfirmed group entirely.
**Non-strict:** unconfirmed-charge outlets appear in the normal list with the same label; UNKNOWN only as ALTERNATIVE "price unknown"; one labelled soft relaxation as in D-6; halal, distance and strict never relax.
**Sort `BEST_BUDGET_MATCH`:** tier FULL > STRONG > LIMITED > AFFORDABLE_OPTION_FOUND > UNKNOWN > NO_RECORDED; then ratio descending; then `affordableCount` descending (more choices wins); then evidence COMPLETE > PARTIAL > RANGE_ONLY; then certainty CONFIRMED first; then distance, name, ID.
**Price-category browsing** (P1–P5) keeps using listed prices of eligible MAIN dishes, independent of the exact budget.

### 14.3 Data structure (answers deliverable 2, and the menus.txt question)
**Decision for D-17:** keep three roles, no overlap.
| File | Role | Change |
|---|---|---|
| `price_items.txt` | One row per **dish variant**: the structured menu | Restructured (below) |
| `price_profile.txt` | One row per outlet: structured-price completeness and charges | New (below) |
| `menus.txt` | Range evidence for outlets that have **no** item rows (Chihyang's collection) | Header-only today; extend to `menus.v2` with item names and range completeness |
| `menu_assets.txt` | Photos/PDFs/links and their own page completeness | Unchanged |

**`price_items.txt` columns (one row per variant; price in integer sen):**
`itemId, restaurantId, dishId, dishName, dishType, mealType(MAIN|LIGHT|SNACK|DESSERT|DRINK), variantLabel, portionClass(STANDARD_SINGLE|SNACK_SIZE|CHILD_SIZE|SHARING|UNKNOWN), portionEvidence(LABELLED_ON_MENU|STAFF_CONFIRMED|SEEN_IN_PHOTO|CONVENTIONAL_SINGLE_SERVE|NONE), servesPeople, priceSen, isPromo, promoUntil, scope(OUTLET|BRAND|BRANCH_LIST), scopeNote, sourceType, sourceRef, menuAssetId, checkedAt, checkedBy`
- `dishId` is unique per dish (`<restaurantId>-D###`); all sizes of one dish share it; `itemId` is unique per variant.
- `dishType` stays empty until R3 provides the vocabulary; only then can a dish request narrow eligible items.
- Collection sheet: collectors type RM with two decimals; a helper converts to sen; the loader rejects non-integer sen, zero, negative and absurd values (> RM 2000).
- Duplicate `(dishId, variantLabel)` → second row rejected and counted. Missing price → row rejected and counted as unpriced. Both appear in the load report.

**`price_profile.txt` (one row per outlet), rev 3.1:** `restaurantId, priceCompleteness(COMPLETE_MENU|PARTIAL_MENU|RANGE_ONLY), serviceChargeMode, serviceChargePct, taxMode, taxPct, sourceRef, checkedAt, checkedBy, note`, where each of `serviceChargeMode` and `taxMode` is `INCLUDED | EXCLUDED | ABSENT_VERIFIED | UNKNOWN`. `EXCLUDED` requires its percentage (> 0); `INCLUDED`, `ABSENT_VERIFIED` and `UNKNOWN` leave it empty. Rates are never assumed (no default 6% or 10%). Validator: COMPLETE/PARTIAL need item rows; RANGE_ONLY needs a `menus.txt` row.

**Payable price (D-19, per the Royal Malaysian Customs Department F&B guide, paragraph 12 and FAQ 8, as cited by the owner; my fetch of the PDF failed, so it is validated in the pilot):** service charge and service tax are **both calculated on the listed price**, not on each other.
`payableSen = listedSen + svc + tax`, where `svc = (listedSen × serviceChargePct + 50) / 100` if `serviceChargeMode=EXCLUDED` else 0, and `tax = (listedSen × taxPct + 50) / 100` if `taxMode=EXCLUDED` else 0 (long arithmetic, each component rounded half-up to the sen). Example: 1000 sen, 10% and 6% → 1000 + 100 + 60 = **1160**. INCLUDED and ABSENT_VERIFIED add nothing (no double charging); UNKNOWN adds nothing and makes the result CHARGES_NOT_CONFIRMED. No Bank Negara 5-sen cash rounding is applied: that applies to a final bill, not to a dish. Percentages are per outlet record; changing the law's rate means editing data, not code.

**`menus.v2` extra columns (range evidence, U-3):** `minItemName, maxItemName, rangeScope(COMPLETE_MENU_RANGE|PARTIAL_ITEMS_RANGE)`. A range row without both item names is rejected. The importer only counts rows, so the extension does not disturb the production exports.

**Conflicts and collaboration (D-17).** Item rows win over `menus.txt` ranges for the same outlet. The loader writes `PRICE_CONFLICT` to the review report when (a) an item price lies outside the same outlet's range, (b) a range's named item is missing or priced differently, or (c) duplicate `(dishId, variantLabel)` rows disagree on price. Flagged outlets are excluded from budget evaluation (UNKNOWN) until resolved. **To avoid duplicate research:** one register lists every pilot and follow-up outlet with a `claimedBy` and a `status` column. Chihyang collects range rows (min and max item names, scope) for outlets with no menu in hand; the owner collects menus (photos, then item rows). When the owner has an outlet's items, Chihyang's range row for it is marked superseded and not collected again; when Chihyang already has a range row, the owner's item rows replace it, with the range kept for audit.

### 14.3.1 Additive dual-pricing API (owner-approved G1–G5, 2 Dec 2026)

P1–P5 are the **menu price category**, calculated on **listed menu prices**. Existing `enrichment.price.minRM`, `maxRM`, `bands`, and search `minPriceRM`, `maxPriceRM`, `priceBandIds` keep their listed-price meanings. Original item prices and range evidence are never modified. Estimated payable endpoints are calculated dynamically in Java with the existing D-19 `PriceCalculator.payableSen`, once for each listed endpoint; no payable data is persisted and no TXT schema changes.

The detail response adds these fields under `enrichment.price`:

| Field | Meaning |
|---|---|
| `serviceChargeMode` | Recorded INCLUDED / EXCLUDED / ABSENT_VERIFIED / UNKNOWN; existing `taxMode` is unchanged. |
| `serviceChargePct`, `taxPct` | Recorded percentages only for EXCLUDED; otherwise null. No rate is assumed. Existing profile/calculator percentages remain integers; decimal note formatting does not extend the stored-rate schema. |
| `payableMinRM`, `payableMaxRM` | Nullable Double estimates, including only known additional charges. Null without listed endpoints or when both charges are unknown/no profile. Applies to item evidence and RANGE_ONLY. INCLUDED and ABSENT_VERIFIED add zero. |
| `chargeCertainty` | FULLY_KNOWN: both modes known; PARTIAL: exactly one known; UNKNOWN: both unknown or no profile. EXCLUDED is known only with a recorded positive percentage. Defined once by PriceProfile and reused by charge confirmation and display. |
| `payableLabel` | FULLY_KNOWN: "Estimated payable price"; PARTIAL: "Price including known charges"; UNKNOWN: null. |
| `finalBillMayBeHigher` | true for PARTIAL/UNKNOWN, false for FULLY_KNOWN. False does not turn an estimate into a verified bill. |
| `payableFormulaVerified` | Constant false, sourced only from `PriceCalculator.PAYABLE_FORMULA_VERIFIED`. D-19's basis (each charge on listed price, not each other) remains pending receipt verification under U-15; flip only when U-15 is closed. |
| `chargeNote` | Service and tax wording below, joined with "; ". No profile: "Service charge and tax not confirmed". |

Search cards add `listedMinRM`, `listedMaxRM` (aliases of the same PriceBlock's listed endpoints), `payableMinRM`, `payableMaxRM`, `chargeCertainty`, `payableLabel`, `finalBillMayBeHigher`, `chargeNote`. RestaurantManager copies the same PriceBlock inside its existing enrichment lookup, including strict-budget unconfirmed alternatives; it performs no second pricing calculation. The copy constructor retains every new card field. No existing JSON field is renamed.

Wording: EXCLUDED is "<pct>% service charge added to listed price" / "<pct>% tax added to listed price"; INCLUDED is "Service charge already included in menu price" / "Tax already included in menu price"; ABSENT_VERIFIED is "No service charge (verified)" / "No tax (verified)"; UNKNOWN is "Service charge not confirmed" / "Tax not confirmed". PARTIAL appends the owner-specified caution "; final bill may be higher". Percentages have no trailing zeros (10, 6.5). Added charges must not be described as already included; never label an estimate a confirmed total, final price or guaranteed amount. The fixed caution is the only use of final-bill wording in chargeNote.

FULLY_KNOWN means **charges known**, not **final bill verified**. Known percentages alone never confirm a bill. Existing chargeStatus/budgetCertainty remain CONFIRMED only when both charge modes are known, otherwise CHARGES_NOT_CONFIRMED; without a budget evaluation the existing search budget fields retain their defaults. Range budget classification now uses known-charge-adjusted endpoints (G3), retaining RANGE_ONLY, zero item counts and no item ratio/tier. A known-charge range remains range evidence, not an item-level meal match. Unknown charges add zero and retain their existing uncertainty. Budget explanations add "Additional charges not confirmed" exactly once where applicable.

### 14.4 Portion-selection rules (answers deliverable 3)
**Eligible variant** (portion suitability only; the meal-type filter is applied upstream by the budget intent, §15.2) = `portionClass=STANDARD_SINGLE` and `portionEvidence ≠ NONE` and `priceSen > 0` and not promo and (`servesPeople` empty or 1). **Selected variant** = the cheapest eligible one of that dish (ties: first row). No price threshold ever decides suitability; the selector never looks at price except to compare eligible variants.

**Evidence ladder for `STANDARD_SINGLE`:** (1) LABELLED_ON_MENU ("1 pax", "single", "regular", "set for one"); (2) STAFF_CONFIRMED or SEEN_IN_PHOTO (record who, date); (3) **CONVENTIONAL_SINGLE_SERVE**, for menus that say nothing but list an unmistakable individually plated dish with one price: plated rice or noodle dish, burger or sandwich, bowl, set meal, with no sharing wording. This avoids excluding clear standard meals. It is a collector's classification by dish convention, **not** an estimate of food quantity, and cards say "portion not stated on menu" when it is used.

**Not eligible (counted and shown as excluded with the reason):** `SNACK_SIZE`, `CHILD_SIZE`, `SHARING` (platters, steamboat, whole fish or chicken, buckets, family or "for 2+" sets, whole pizzas), `UNKNOWN`. Rows outside the selected intent (e.g. drinks under MAIN_MEAL, or `SIDE` under any intent) are filtered out before the selector and counted as excluded with that reason. A dish with several sizes and none labelled standard is `UNKNOWN`, not guessed. Sharing dishes and group sets are **not divided** in Phase 5 and never enter the individual calculation, but they stay in the stored and displayed menu with any stated `servesPeople`; group budgets are a future enhancement (§15.7).

**Worked example** (your RM5 / RM9 / RM20): Small RM5 `SNACK_SIZE`, Regular RM9 `STANDARD_SINGLE`, Large RM20 `SHARING` → selected RM9. All three stay in the menu display.

### 14.5 Your Java methods (answers deliverables 4 and 10)
Recommendation: **three methods, about 40 lines in total**, covering arrays, loops, conditionals, validation, enums and integer arithmetic. ILMUCode writes the rest (grouping, tax, orchestration, sorting, explanations) and calls yours.

| Method (exact signature, enforced in the prompt) | FOP skills | Lines |
|---|---|---|
| `public static int selectSuitablePortion(MenuItem[] variants, int count)`: returns the index of the cheapest eligible variant, or −1 | arrays, loop, nested conditions, null/range validation | 15–20 |
| `public static RangeStatus classifyRange(int minSen, int maxSen, int budgetSen)` | if/else, boundary, exception | 8–10 |
| `public static BudgetTier tierFor(int affordable, int total, int fullPct, int strongPct)` | long arithmetic, validation, enum | 10–12 |

Optional stretch if you have time: `countAffordable(int[] payableSen, int count, int budgetSen)`. ILMUCode writes it otherwise.

**Safety until you finish:** the three methods ship as `// TODO(owner)` stubs throwing `UnsupportedOperationException`. `BudgetFilter` calls them only when a request contains `maxBudgetRM`; it catches that exception and returns the same `FILTER_NOT_AVAILABLE` 400 that the dish filter uses, so **all other search keeps working**. This is development-only. **Integration gate (4 Dec):** `grep -rn "@Disabled" backend/src/test/java/**/search/` must return nothing, the three TODO markers must be gone, and the full suite must be green.

### 14.6 Synthetic tests (answers deliverable 5)
Fictional outlets `T90001…` live only in `backend/src/test/resources/budget/`; never in `data/`. All amounts in sen; "B" is the user budget.

| Fixture | Menu | B | Expected |
|---|---|---|---|
| T90001 complete, NONE_VERIFIED; mains 800, 1000, 1200, 1500, 1800 | | 1500 | 4/5 = 80% STRONG; SOME_AFFORDABLE |
| | | 1800 | 5/5 FULL_MATCH; FULL_RANGE |
| | | 1499 | 3/5 = 60% STRONG |
| | | 800 | 1/5 = 20% LIMITED; SOME_AFFORDABLE (equal to min is affordable) |
| | | 799 | 0/5 NO_RECORDED_MATCH; OVER_BUDGET |
| T90002 complete; 900, 1100, 1600, 2000 | | 1100 | 2/4 = 50% **STRONG** (boundary) |
| | | 1099 | 1/4 = 25% LIMITED |
| T90003 variants: fried rice S500 `SNACK_SIZE`, R900 standard, L2000 `SHARING`; chicken rice 800 standard, CONVENTIONAL | | 800 | selected 900 and 800 → 1/2 = 50% STRONG (a naive "cheapest size" would wrongly give 2/2 FULL) |
| | | 900 | 2/2 FULL_MATCH; note "portion not stated on menu for 1 dish" |
| T90004 café: drinks 400, 500, 600; pastry 700 (SNACK); mains 2200, 2800 | | 1000 | MAIN_MEAL: eligible 2, affordable 0 → NO_RECORDED_MATCH; OVER_BUDGET (drinks and pastry are outside this intent). Other intents: T90021 |
| T90005 partial, 5 mains: 700, 800, 900, 1000, 1100 | | 1200 | 5/5 → would be FULL, **capped to STRONG**; shows "5 of 5 recorded" |
| | | 600 | 0/5 NO_RECORDED_MATCH, reads "menu incomplete" |
| T90006 partial, 3 mains: 800, 1000, 2500 | | 1000 | < 5 → no tier; AFFORDABLE_OPTION_FOUND; "2 of 3 recorded within budget" |
| | | 700 | NO_RECORDED_MATCH |
| T90007 `COMPLETE_MENU`; only sharing dishes (steamboat 8800, platter 6500), serving evidence present | | 3000 | eligible 0 → **NO_RECORDED_MATCH**, "no individual main meal on the verified menu; 2 sharing dishes excluded" (partial version: T90017 → UNKNOWN) |
| T90008 service 10% EXCLUDED, tax ABSENT_VERIFIED; dishes 1000, 1400 | | 1500 | payable 1100 and 1540 → 1/2 = 50% STRONG; listed bands P1;P2 (bands unaffected by charges); CONFIRMED |
| T90009 service 10% EXCLUDED and tax 6% EXCLUDED, both on the listed price; dish 1000 | | 1160 / 1159 | payable **1160** → affordable at 1160, not at 1159 (never 1166) |
| T90009b service INCLUDED, tax 6% EXCLUDED; dish 1000 | | 1060 / 1059 | payable 1060; no double charge |
| T90009c service 10% EXCLUDED, tax UNKNOWN; dish 1000 | | 1100 | payable 1100 (known charge only), **CHARGES_NOT_CONFIRMED** |
| T90009d rounding: dish 1005 with service 10% EXCLUDED | | 1106 / 1105 | service 100.5 → 101 (half-up), payable 1106 |
| T90010 both modes UNKNOWN; dish 1400 | | 1500 | affordable on listed price, CHARGES_NOT_CONFIRMED; strict: appears only in `unconfirmedAlternatives`, never EXACT; normal search: listed with the label; `requireConfirmedCharges=true`: hidden; limit stays 1500 |
| T90011 range-only 800 (chicken rice) to 1800 (chicken chop), PARTIAL_ITEMS_RANGE | | 1500 / 1800 / 700 | AFFORDABLE_OPTION_FOUND / AFFORDABLE_OPTION_FOUND (no tier even though FULL_RANGE) / NO_RECORDED_MATCH |
| T90012 duplicate `(dishId, variant)` rows | | | second row rejected, `duplicateVariants=1` |
| T90013 missing price on one dish; one dish with `UNKNOWN` portion | | | unpriced row rejected; unknown-portion dish excluded and counted; if all dishes are unknown-portion → UNKNOWN (see T90023) |
| T90014 dish request (enhancement, only with R3 `dishType`): noodles 900, 1400; rice 800 | NOODLE, 1000 | 1/2 STRONG |
| T90015 invalid | negative or zero price row rejected; budget ≤ 0 → 400 `INVALID_BUDGET` | |

| T90016 `COMPLETE_MENU`, sharing-focused: 6 sharing dishes (2800–8800, SHARING, labelled) + 3 individual lunch sets 1200, 1500, 1800 (standard, LABELLED_ON_MENU "per person") | | 1500 | eligible 3, affordable 2 → 67% STRONG; excluded 6 (sharing). Restaurant style never overrides the item evidence |
| T90017 `PARTIAL_MENU`, only sharing dishes recorded | | 3000 | eligible 0 → **UNKNOWN** (menu incomplete) |
| T90018 mixed menu: mains 900 and 1100 (standard), steamboat 8800 (SHARING) | | 1000 | 1/2 = 50% STRONG; sharing excluded and counted |
| T90019 `COMPLETE_MENU`: burger combo 1400 (explicit set for one, LABELLED), burger 1000 (standard), fries 500 (`SIDE`), cola 400 (DRINK) | | 1500 | MAIN_MEAL: combo and burger eligible → 2/2 FULL_MATCH; fries and cola not counted. Same menu without burger and combo: eligible 0 → NO_RECORDED_MATCH (sides cannot prove a meal) |
| T90020 `COMPLETE_MENU`: "Family set (4 pax)" 5800 (SHARING, `servesPeople`=4, LABELLED) as the only main | | 3000 | excluded from the individual calculation → NO_RECORDED_MATCH; `servesPeople` 4 still stored and returned in the menu; never divided into 1450 per person |
| T90021 café `COMPLETE_MENU`: drinks 400, 500, 600; dessert 700; snack 500; mains 2200, 2800 (all standard, evidenced) | | by intent | DRINK B=500 → 2/3 = 67% STRONG · DESSERT B=800 → 1/1 FULL_MATCH · SNACK B=400 → 0/1 NO_RECORDED_MATCH · MAIN_MEAL B=1000 → 0/2 NO_RECORDED_MATCH |
| T90022 `COMPLETE_MENU`: rice 200, soup 400, fries 500 (all `SIDE`) | | 1000 | MAIN_MEAL: eligible 0 → NO_RECORDED_MATCH; never AFFORDABLE. Partial version → UNKNOWN |
| T90023 `COMPLETE_MENU`; every main has `portionClass=UNKNOWN` / evidence NONE | | 1500 | eligible 0 and in-intent serving unknown → **UNKNOWN** (never NO_RECORDED_MATCH) |
| T90024 `COMPLETE_MENU`: no dessert rows at all | DESSERT, 800 | | eligible 0, serving not in question → NO_RECORDED_MATCH "no dessert recorded on the verified menu" |

`tierFor` direct cases (full 100, strong 50): (20,20) FULL · (12,20) STRONG · (10,20) STRONG · (9,20) LIMITED · (2,20) LIMITED · (0,20) NO_RECORDED · (0,0) UNKNOWN · (1,0), (−1,5), (6,5) → `InvalidBudgetInputException` · (1,000,000,000 / 2,000,000,000) STRONG without overflow · custom thresholds 90 / 40.
`classifyRange` direct cases: (800,1500,1500) FULL_RANGE · (1500,2500,1500) SOME_AFFORDABLE · (1500,1500,1500) FULL_RANGE · (1501,2500,1500) OVER_BUDGET · no price evidence → UNKNOWN · min > max → exception.
`selectSuitablePortion` direct cases: the RM5/9/20 example → index of 900 · two standard variants 900 and 1100 → 900 · equal prices → first · all UNKNOWN → −1 · promo only → −1 · evidenced standard single drink → its index (meal-type filtering is upstream, not in the selector) · standard with `servesPeople` 2 → −1 · `SHARING` with `servesPeople` 4 → −1 · explicitly priced individual set (standard, labelled) → its index · empty array or count 0 → −1 · null → exception.

### 14.7 Real-menu pilot (answers deliverable 6)
Use the pilot outlets that really have detailed menus; **no fabricated rows**. Each also stress-tests one hard case.
| Outlet | What it tests |
|---|---|
| R00377 Heritage Kopitiam | many mains, sets, size variants |
| R01027 Nasi Kandar Al Bismi | plate priced by composition, so portion and price are hard to pin down |
| R01148 Jake's Charbroil Steaks | variants plus sharing platters |
| R00514 ZUS Coffee | drink-heavy menu, so mains are few or none (should give UNKNOWN or tiny sample) |
| R00363 Kwong Wah Ais Kacang | desserts only, so eligible dishes = 0 → UNKNOWN |
| R01118 KFC | official brand menu, BRAND scope, set meals |
| R01245 Sushi King | per-plate pricing, ambiguous "single meal" |
| R01192 Lucky Seafood (replaces R00795) | Chinese family-style: sharing dishes beside any individual items; tests that restaurant style does not override item evidence |
| R00461 Warung Kerinchi Nasi Campur (preferred build-your-own pilot; fall back to R00274 Double Three Mixed Rice if no menu evidence is obtainable) | plate priced by composition, rice and side components (`SIDE`) |
Validation: (1) you and Chihyang transcribe the **same** menu independently for 2 outlets and compare (target ≥ 98% identical prices); (2) hand-calculate expected ratios at budgets RM8, 10, 15, 20 **before** running the engine; (3) one real receipt per outlet where available to check the charge formula (service charge and tax each on the listed price) and, if the receipt disagrees, report it to Claude before any code change; (4) Claude audits every batch for basis, portion class and missing evidence; (5) success = all hand results equal engine results and every UNKNOWN stays UNKNOWN. Outlets where portion cannot be established are reported as a finding, not forced.

### 14.8 Remaining uncertainties
| # | Uncertainty | Default |
|---|---|---|
| U-15 | Tax rule validity: the cited guide covers F&B service tax; some outlets may be exempt or below the registration threshold, and rates can change | Modes are recorded per outlet and per charge; never assumed; pilot receipts must match the formula |
| U-16 | Dish names and cuisine for dish requests need R3 | Dish filters stay blocked until `dishType` exists |
| U-17 | Menus that differ by branch | BRAND scope counts as PARTIAL |
| U-18 | Chihyang's range rows need item names and range scope (U-3) | Rejected otherwise |
| U-19 | Meals with a compulsory drink or minimum spend | Not modelled; shown as a note |

### 14.9 Essential for 4 Dec vs later (deliverable 9)
| Essential (Phase 5) | Later |
|---|---|
| Foundation: the four file loaders, `PriceCalculator`, halal resolver | Per-person division of stated sharing portions |
| Your three methods, ILMUCode's ratio counting, partial/range rules, strict and non-strict, explanations, `BEST_BUDGET_MATCH` | Dish-specific budgets (needs R3 `dishType`) |
| Budget intents MAIN_MEAL (default), LIGHT_MEAL, SNACK, DESSERT, DRINK; explicit individual sets eligible; synthetic tests incl. T90016–T90024; pilot validation on real outlets | Group budgets and shared-meal combinations; carpool-linked group dining; arbitrary component combinations; minimum spend; per-person division of sharing dishes |
| Flag `app.budget.item-level-enabled` to fall back to Level 1 if time runs out | Portion estimation from photos (not planned; needs evidence rules) |
**Schedule:** 2 Dec foundation + review, pilot starts, you work through `docs/ilmucode/BUDGET_METHODS_GUIDE.md`; 3 Dec Phase 5 prompt and your three methods; 4 Dec integration gate. If your methods slip, search still runs without budget (FILTER_NOT_AVAILABLE), which is the agreed fallback.

### 14.10 Prompts
Both drafts were updated for revision 3.1 (D-16…D-19 decided). They remain unpasted until you say the implementation stage is approved. A third document, `docs/ilmucode/BUDGET_METHODS_GUIDE.md`, holds your contracts, expected results and guided exercises.

---

## 15. Rev 4 — Serving model, budget intent and scalable enrichment (approved 1 Dec; supersedes any earlier wording that conflicts)

### 15.1 Principle
Three concepts stay separate and are stored in existing fields: **meal type** (what the item is: `mealType`), **serving model** (how it is meant to be consumed: `portionClass` plus `servesPeople`) and **serving evidence** (the factual basis: `portionEvidence`, `sourceType`, `sourceRef`, `checkedBy`). Serving suitability is **never** inferred from cuisine, restaurant category, restaurant name or price. Restaurant-level dining style never overrides reliable item-level evidence; each item is judged on its own evidence even when most of the menu is sharing dishes.

### 15.2 Budget intent (upstream filter; owner methods unchanged)
| `budgetIntent` | `mealType` rows counted | Notes |
|---|---|---|
| MAIN_MEAL (default) | MAIN | explicitly priced individual sets are MAIN rows |
| LIGHT_MEAL | MAIN, LIGHT | |
| SNACK | SNACK | |
| DESSERT | DESSERT | |
| DRINK | DRINK | |
`SIDE` is never counted under any intent. `SPECIFIC_DISH` stays blocked (`FILTER_NOT_AVAILABLE`) until R3 `dishType` data exists. Level 1 ranges (`menus.txt`) apply to MAIN_MEAL only (U-3); for other intents range-only evidence gives UNKNOWN. The ratio is affordable dishes ÷ eligible dishes **within the selected intent**.

### 15.3 Logical serving classes → existing fields (no new fields)
| Logical class | `mealType` | `portionClass` | `servesPeople` | Evidence |
|---|---|---|---|---|
| INDIVIDUAL_MEAL (complete individual main meal, including an explicitly priced set for one) | MAIN (or LIGHT) | STANDARD_SINGLE | empty or 1 | not NONE |
| INDIVIDUAL_ITEM (drink, dessert, snack, other independent item) | DRINK, DESSERT, SNACK | STANDARD_SINGLE | empty or 1 | not NONE |
| MEAL_COMPONENT (rice, side dish; not a complete meal) | **SIDE** | any | any | any |
| SHARING_DISH | MAIN or LIGHT | SHARING | empty (never invented) | LABELLED / STAFF / PHOTO |
| GROUP_MEAL_SET (stated group capacity) | MAIN | SHARING | stated value, e.g. `4` or `2-3` | LABELLED / STAFF |
| UNKNOWN | any | UNKNOWN | any | NONE |
These are logical classes only. Wording from the menu (for example "for 2–3 pax") goes into the existing `variantLabel` or `scopeNote`; no `servingText`, `menuCategory` or `verificationStatus` column is added (verification is already covered by `sourceRef`, `checkedAt`, `checkedBy`, and unverified AI drafts never enter `data/`).

### 15.4 Selector contract and result rules
- `selectSuitablePortion` decides **portion suitability only**: `STANDARD_SINGLE`, evidence not NONE, price > 0, not promo, `servesPeople` empty or 1; cheapest eligible wins, tie → first; else −1. It does not look at `mealType`; the intent filter ran before it. Signature unchanged.
- Sharing dishes and group sets are excluded from individual affordability (counted as excluded with reason), kept in the stored and displayed menu, and any stated `servesPeople` is preserved and returned. Capacities are never invented.
- Eligible dishes = 0: **NO_RECORDED_MATCH** when `priceCompleteness=COMPLETE_MENU` and no in-intent row has `portionClass=UNKNOWN` or evidence NONE (the verified menu holds no individual option for the intent); otherwise **UNKNOWN**.
- `SIDE` items cannot establish main-meal affordability: under MAIN_MEAL they are filtered out; an outlet whose only low prices are sides gives eligible 0.

### 15.5 Schema amendment sequence and test gate (D-21)
Review result: `mealType`, `portionClass`, `portionEvidence` and `servesPeople` already represent all six classes except MEAL_COMPONENT, which needs the value `SIDE`. The loader does not restrict `mealType` values, so **no header change, no new column and no loader change** is required; `price_items.txt` stays at 20 fields.
| Step | Work | Gate |
|---|---|---|
| S0 (start of Phase 5) | add `MenuItem.MEAL_SIDE = "SIDE"` and the `EVIDENCE_*` constants; one test loading a SIDE row without rejection and without counting it; update field comments | full suite still green (272 + new); header and field count unchanged |
| S1 (rest of Phase 5) | intent filter, outcome rules §15.4, fixtures T90016–T90024 | full suite green, owner-method tests `@Disabled` only until the owner finishes |
| S2 (only if a real gap is found in pilot) | further vocabulary or column additions | owner approval and a separate test gate |

### 15.6 Collection and AI-assisted transcription (D-25)
AI may draft transcriptions from menu photos into a working sheet outside `data/`. Every production price is verified against the original photo or menu by a human before entry; serving evidence is recorded only when the source shows it. Restaurants are contacted once, through public business contacts, using `docs/collection/ENQUIRY_TEMPLATE.md`. Collection levels and serving rules: `docs/collection/COLLECTION_GUIDE.md`.

### 15.7 Scope: individual now, group later
Phase 5 implements individual budget compatibility and preserves both individual and sharing evidence from the start. Deferred: group-budget calculation, automatic shared-meal combinations, carpool-linked group dining, dynamic component-based meal construction, per-person division. Only three personal Java methods exist (`selectSuitablePortion`, `classifyRange`, `tierFor`); there is no fourth.

### 15.8 Documentation commit list
`docs/M2_ENRICHMENT_AND_PRICE_PLAN.md`, `docs/ilmucode/ILMUCODE_PHASE5.md`, `docs/ilmucode/BUDGET_METHODS_GUIDE.md`, `docs/collection/COLLECTION_GUIDE.md`, `docs/collection/pilot_register.csv`, `docs/collection/ENQUIRY_TEMPLATE.md`, `AGENTS.md`.
