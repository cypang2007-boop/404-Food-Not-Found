# MEMBER 2 IMPLEMENTATION PLAN — Food Discovery Engine

**Project:** 404 Food Not Found (WIX1002 FOP Hackathon, UM)
**Owner:** Member 2 — Restaurant data collection, processing, classification, filtering, sorting, recommendation
**Plan version:** 1.9 — 6 Dec 2026 (v1.8 + **§0.9 V4 multi-source acquisition**); v1.8 — 30 Nov 2026 (v1.7 + **A20: price evidence source policy (receipts allowed, OSM price tags research-only), Framework V6.1, R3 refinement proposal, `HANDOVER.md` for volatile facts**; v1.7 = v1.6 + **A19: Phase 3c Stage 2 approved, Phase 4 before 3d/3e, zone bridge `carpoolAreaName`, 40 + 15 price sample, Member 4 audit findings, 5 km radius reaffirmed**; v1.6 = A18 phases 3d/3e; v1.5 = Framework V5, A17 taxonomy, revised D3)
**Put this file in the repo at:** `docs/MEMBER2_IMPLEMENTATION_PLAN.md`. ILMUCode, Claude and Codex should all read it before touching Member 2 code.

> **Status tags used everywhere in this file**
> - **[CONFIRMED]**: in the official FOP requirements or an approved team decision.
> - **[PROPOSED]**: an implementation detail from this plan. Change it only after the team agrees.
> - **[UNVERIFIED]**: real-world data, or external access nobody has tested yet.
>
> **Honesty note.** v1.0 was written before the repo was available. In v1.1 the repo **was** inspected (Section 2) and the origin/compound geometry was desk-checked against OSM (Section 0.5). **No restaurant extraction and no Google request has been executed yet.** Restaurant counts are unknown until Phase 2–3. All restaurant examples are fictional.

---

## 0. How to use this plan (the AI tool workflow)

| Role | Tool | What it does | What it must NOT do |
|---|---|---|---|
| Planner / debugger | Claude (chat) or Claude Code | Analyses requirements, designs algorithms, explains bugs from logs/diffs you paste | Edit the repo while ILMUCode is working on the same files |
| **Primary implementer** | **ILMUCode** | Writes Java, runs `mvn`, runs the Overpass collector, creates data files, writes tests | Change shared files (`pom.xml`, `application.properties`, `TEAM_API_CONTRACT.md`) without your OK |
| Independent reviewer | Codex / ChatGPT | Reviews each phase's diff against Section 22's checklist; finds bugs and compliance breaks | Write the feature itself (it would be grading its own work) |
| Source of truth | GitHub | `feature/restaurant` → PR → reviewed → `main` | — |

**One writer at a time.** Only ILMUCode writes into the repo. Claude and Codex get *copies* (pasted code, diffs, logs) and give advice. You copy that advice back into ILMUCode.

**Per-phase loop (repeat for every phase in Section 21):**
1. Paste the **Master rules** (Section 21.0), then that phase's prompt, into ILMUCode.
2. ILMUCode implements, then shows: the diff, `mvn test` output and the phase's demo command output.
3. You run the demo command yourself and check the **Definition of Done**.
4. Commit: `git commit -m "M2-P<n>: <summary>"`.
5. Paste the diff into Codex with the **review prompt** (Section 22.2). Fix anything it marks HIGH.
6. If something breaks and ILMUCode loops twice without fixing it, paste the error and the relevant file into Claude with the **debug prompt** (Section 22.3).

---

## 0.5 What changed in v1.1–v1.2 (Framework V2 → V3, 29 Nov) — these rules override anything older below

| # | Change | Old (v1.0 / Framework V1) | New (Framework V2/V3 + updated team docs) | Status |
|---|---|---|---|---|
| A1 | Number of origins | 5 gates | **7 origins**: G01–G05 main gates + **G06 KK13 entrance** + **G07 KK9 entrance**. All `BOUNDARY_AND_ORIGIN`, 5 km each | Accepted by Member 2; team to confirm |
| A2 | Origin file / class | `um_gates.txt`, `Gate` | **`reference_points.txt`**, **`ReferencePoint`** (`ReferencePoint[]` + `pointCount`) | V2 + File Allocation p.6 |
| A3 | Never hardcode the count | "5" in loops | Loop to `pointCount`; arrays sized `pointCount`; only `enabled` + `BOUNDARY_AND_ORIGIN` points build the 5 km union | V2 §06, Allocation p.6 |
| A4 | "All Gates" | `ALL_GATES` | **`ALL_ORIGINS`**; request field **`originId`** (G01–G07) | V2 §03, Blueprint 6.1 |
| A5 | Exclusion zones | UM only | **Four hard exclusion compounds (`EXCLUDE_ALL`): UM `relation/4046604`, KK13 `relation/14114109`, KK9 `relation/17087779`, UMMC/PPUM `relation/13327861`.** No restaurant, café, cafeteria, beverage shop or other dining outlet inside **or on** any of these boundaries enters the master dataset | **CONFIRMED (Framework V3)** |
| A6 | UMMC/PPUM role | — | **Exclusion mask only — never a coverage origin.** The entire compound is excluded; no per-outlet classification inside it | **CONFIRMED (Framework V3)** |
| A14 | Where exclusion happens | Java only | **Optional** Overpass area subtraction during collection (only after it is validated against the four polygons); **Java polygon validation is always the final authority** | **CONFIRMED (Framework V3)** |
| A20 | Price evidence sources, framework V6.1, R3 refinement, handover split | §15.2 listed `OFFICIAL_MENU`, `OFFICIAL_WEBSITE`, `IN_PERSON_RECEIPT`, `OSM_TAG`; §15.6 omitted receipts; Framework V6 said "in-person receipts or usable OSM price tags"; 3e addendum floor "at least 4 per primary category"; framework carried stage-1 numbers; no controlled process for extra mappings | **(1)** Allowed `sourceType` in `menus.txt`: `OFFICIAL_WEBSITE`, `OFFICIAL_MENU`, `OFFICIAL_SOCIAL`, `IN_PERSON_MENU`, and `IN_PERSON_RECEIPT` **only** when outlet, item, price and date are all established (`OUTLET` scope, no image, no personal data). **OSM price tags are research candidates only** (`data/research/osm_price_candidates.csv`) until an independent source confirms them; Google `priceLevel` and delivery platforms stay rejected; never fabricate (§15.8). **(2)** Framework **V6.1** (`docs/FRAMEWORK_V6_1_AMENDMENT.md`) separates stable requirements from progress; volatile facts (test counts, dataset statistics, execution status, known issues) live in `docs/ilmucode/HANDOVER.md`. **(3)** R3 refinement is a **proposal** (`docs/PHASE3C_R3_REFINEMENT_PROPOSAL.md`): permanent IDs never change; a brand or name never creates C03; dry run, owner review and `APPROVE R3 PRODUCTION` before any second export. **(4)** The 40 + 15 strata (§15.7) replace the "4 per category" floor (desserts has 3) | **DECIDED by Member 2, 30 Nov** (item 1). Items 2–4 are documentation; R3 content is **PROPOSED** |
| A21 | Independent sources | A20 and AUTOMATION_RULES.md limited price and menu evidence to official, in-person or receipt sources | Owner decision 3 Dec 2026. See §15.8. |
| A19 | Sequencing, zone bridge, price sample, Member 4 integration, radius | Phase 3d/3e planned before Phase 4; zone IDs shared with Member 4 as a list; 50 + 20 price sample; seven-origin radius only implied | **(1)** Phase 3c **Stage 2 approved** (30 Nov); **Phase 4 may start once Stage 2 gives a stable, validated `restaurants.v2`**; 3d/3e then enrich zone and price columns **without a schema change** (Z99 and PX are treated as UNKNOWN). **(2)** Zone identity = `zoneId` (Member 2, stable) + `zoneName` (display) + `carpoolAreaName` (exact Member 4 `AreaDirectory` name or empty); `zones.v2` gains `carpoolArea`, multipolygon rings and holes; `GET /api/destination-zones` (additive). **(3)** Price sample = **40 primary + 15 reserves**, stratified by student need (local, Mamak, Western, fast food, international, dessert, beverage), at least two-thirds independents; brand anchors chosen only after an official-source probe; scope `OUTLET`/`BRAND`/`BRANCH_LIST`. **(4)** Member 4 (`origin/weibin` @ 2fa0305, read-only audit): destinations are free text canonicalised by `AreaDirectory` (26 names); no coordinates/zone IDs; Member 4 must not duplicate restaurant filtering. **(5)** Coverage stays **5 km from seven origins**; 10 km needs further team approval; radius must stay configuration-driven (§10.7) | **DECIDED by Member 2, 30 Nov** (items 1, 3, 5). Items 2 and 4 are **PROPOSED** until Member 4 and the team lead agree |
| A18 | Zone and price enrichment | Zones: hand-drawn polygons for SS2 etc. (§13). Prices: `menus.txt` hand-verified rows (§15.2), no process for collecting them | Two **separate enrichment phases**, prepared in parallel with the backend and never blocking it: **3d Destination Zone Enrichment** (analyse the real distribution of the 2,248 outlets; look for existing OSM boundaries first; where none are reliable, propose clearly documented **project-defined** zones for owner approval; keep `Z99`; stable zone IDs agreed with Member 4) and **3e Menu and Price Evidence Enrichment** (a 30–50 outlet sample from official sources only; keep `restaurantId`, price basis, source, checked date; never fabricate, never convert Google `priceLevel`; `PX` otherwise; expandable). Each has a dry run and its own approval phrase (`APPROVE 3d PRODUCTION`, `APPROVE 3e PRODUCTION`); neither changes the production dataset or the ID registry without approval | **DECIDED by Member 2, 30 Nov.** Zone IDs and the destination list still need Member 4's agreement |
| A17 | Phase 3c taxonomy and evidence-aware classification | Labels C01 Local food / C02 Western food / C03 Fast food / C04 Local desserts / C05 International food / C06 Beverages & ice cream; `amenity=cafe` → `S_CAFE` only; `burger` → C02;C03; generic `chinese`/`indian` → no category (D3); never infer from names | **Same IDs, new labels** (short UI label in brackets): C01 Malaysian & Local Favourites [Malaysian] · C02 Western Cuisine [Western] · C03 Fast Food & Quick Bites [Fast Food] · C04 Desserts & Sweet Treats [Desserts] · C05 International Cuisine [International] · C06 Cafés, Drinks & Ice Cream [Cafés & Drinks]. Six non-exclusive browsing views; one permanent `restaurantId` per outlet. **(a)** every `amenity=cafe` → C06 + `S_CAFE` (no assumed meals). **(b)** burger alone → C02 only; C03 needs `amenity=fast_food` or verified quick-service evidence. **(c)** generic Chinese/Indian → C01 as a *browsing convention* (see revised D3). **(d)** C04 = local **and** international desserts (cake, bingsu, waffle…); bakery/pastry alone = `S_BAKERY`. **(e)** C05 = Japanese, Korean, Thai, Vietnamese, Taiwanese, Arab…; Indonesian, seafood, asian, sandwich are *reviewed*, not forced. **(f)** controlled name keywords (`name_keyword_mapping.txt`) allowed with evidence `NAME_INFERRED` = "likely, not verified"; they fill only missing dimensions, never override stronger evidence, never infer halal/allergen/price/rating/taste, and count as UNKNOWN for exact/strict cuisine or category filters. **(g)** evidence stored per category/cuisine/dish/meal: `VERIFIED` > `OSM_TAG_SUPPORTED` > `NAME_INFERRED` > `UNKNOWN`. **(h)** 4–5 focused card labels, fewer when evidence is sparse; factual labels stay separate from Member 3's review-derived labels. **(i)** decode TXT escapes **before** splitting cuisine tags. **(j)** Phase 3c begins with a **dry run**; no production classification, registry or config change until Member 2 reviews it | **DECIDED by Member 2, 30 Nov (Framework V5).** Team-lead acknowledgement of Option B and the new labels is **pending** |
| A16 | Boundary uncertainty | Within 15 m of an edge → excluded | **Three statuses:** inside or on (≤ 1 m) a compound → `EXCLUDED`; **outside but ≤ `reviewBufferM` (default 15 m) from any compound edge → `MANUAL_REVIEW`** (kept in a review queue, hidden from search until a human decides); further away → `ACCEPTED` (candidate for the next filters). Every record is checked against **all four** compounds before a status is chosen. `reviewBufferM` is a setting, tuned after measuring real data (Phase 3a distance bands) | **DECIDED by Member 2, 29 Nov 19:21** |
| A15 | Origin coordinates | G01/G02/G05 provisional (V2) | **All seven OSM-supported working values** (V3). G01 = way bounding-box centre; G02–G07 = OSM nodes. Store source, coordinate method, status and access separately; access is **not** verified | **CONFIRMED (Framework V3)** |
| A12 | Ratings | — | **External rating retrieval is not Member 2 scope.** M2 never calls Google for ratings and stores no ratings; the rating filter only reads Member 3's `RatingProvider` abstract class (stub → UNKNOWN until M3 delivers) | **CONFIRMED** |
| A13 | Search request field | `gateId` | **`originId`** (G01–G07) | **CONFIRMED by Member 1 side (29 Nov)** |
| A7 | File / class names | `GeoUtils`, `DatasetBuilder`, `OverpassClient` | **`GeographyUtils`**, **`DatasetImporter`**, **`OpenStreetMapService`** (+ `PlacesApiService`, `RestaurantClassifier`, `DestinationZone`, `SearchCriteria`, `RestaurantMatch`) | File Allocation p.6 |
| A8 | Food Discovery AI endpoint | `/api/restaurants/ai-search` | **`POST /api/ai/interpret`** (food intent; shared AIHelper by Member 4) | V2 §10 |
| A9 | External rating endpoint | Member 2 / Places | **Member 3** (now written in Job Scope too) | Job Scope updated |
| A10 | Access info per origin | — | Store `accessNote` (G03 foot=no; G04 Mo–Fr 06:00–23:59; G06/G07 private). Transport (M3) / carpool (M4) may pick a different departure point | V2 amendment |
| A11 | AI logging | — | Log user-visible AI replies under the course rule; never secrets or precise location | V2 §10 |

**Coordinate register (Framework V3 — final working values):**

| ID | Name | Lat | Lon | OSM source | Coordinate method | Access note (not verified) |
|---|---|---|---|---|---|---|
| G01 | KL Gate | 3.118731 | 101.662779 | `way/1215689958` "UM KL Gate" | WAY_BBOX_CENTRE | unknown; verify |
| G02 | PJ Gate | 3.115883 | 101.651250 | `node/12677971680` "Petaling Jaya Gate" | NODE | reported permissive |
| G03 | Jalan Elmu | 3.1188131 | 101.6511739 | `node/478454242` | NODE | OSM foot=no; bicycle=no |
| G04 | Section 16 | 3.1211717 | 101.6485602 | `node/9510336360` | NODE | OSM Mo–Fr 06:00–23:59; verify |
| G05 | Damansara | 3.135996 | 101.657700 | `node/5382882088` "Damansara Gate" | NODE | reported permissive |
| G06 | KK13 entrance | 3.1188943 | 101.6389443 | `node/7241062109` | NODE | private; outbound one-way candidate |
| G07 | KK9 entrance | 3.1202122 | 101.6462188 | `node/10157359277` | NODE | private; exact resident entrance still to check |

UMMC/PPUM is **not** in this register — it is an exclusion compound only.

**Compound geometry check (OSM, 29 Nov):**
- `relation/14114109` = "Kolej Kediaman Ke-13 Universiti Malaya" (KK13, operator UM). G06 lies on/inside both KK13 and UM outlines → **KK13 is already one of the small pieces of the UM relation**; listing it separately is harmless.
- **KK9 compound = `relation/17087779` "Kolej Kediaman Tun Syed Zahiruddin (KK9)"**. *Correction (checked against the exported GeoJSON, 19:10):* the KK9 ring is **also piece 1 of the UM relation** — my earlier ray-cast said G07 was outside UM only because G07 sits exactly on a KK9 boundary vertex, where point-in-polygon is unreliable. Listing KK9 separately is still correct (V3) and harmless. Lesson for the code: always combine point-in-polygon with the 15 m edge-distance check.
- Exported `data/raw/um_compounds.geojson` (29 Nov, 10:58 UTC): UM = MultiPolygon with 5 pieces (KK9 ring, a small plot west of KK13, the plot that forms UMMC's hole, the main campus, KK13); UMMC = outer ring + 1 inner hole (the hole is UM land, so it stays excluded via UM); KK13 and KK9 = 1 ring each.
- UMMC/PPUM `relation/13327861` is a separate hospital shape (most of it outside the UM outline) → needs its own exclusion polygon; **the entire compound is excluded** (A5/A6).

---

## 0.6 Official hackathon requirements (supplied 29 Nov 19:31) — highest priority, override everything else

| # | Official requirement | How Member 2 meets it | Gap fixed in v1.3 |
|---|---|---|---|
| H1 | **Demonstrate** all topics Week 1 (fundamentals) → Week 10 (classes); code beyond the syllabus is allowed | Each lecture topic is mapped to concrete Member 2 code (Section 0.7) | **Rule 13:** every W1–W10 topic must be *visibly* used; extra Java features are allowed but must not replace a required one (arrays, Scanner, PrintWriter/BufferedReader, classes) and must not hide a Collection |
| H2 | ≥ 10 Java classes | Member 2 alone has 20+ | — |
| H3 | **Text menu that reads input with `Scanner`; menus + business rules for every user role** | `RestaurantConsole` | **Moved to Phase 4 (mandatory, not optional).** It exposes `run(Scanner in)` so the team's single main menu can call it with **one shared Scanner** |
| H4 | Plain arrays + separate `int` counter per array; loops for searching, adding, deleting | All stores `X[] + xCount`; hand-written search/add/remove loops | **Rule 14:** also in tests; delete = shift-left loop + `count--` |
| H5 | Save **all** application data to `.txt`, reload on restart; document formats; save generated reports to file | Section 20 TXT formats; quality report, review queue, rejected list all `.txt` | **Raw Overpass response now saved as `.txt`** (was `.tsv`). The GeoJSON is a developer-supplied *source download*, converted by Java into `campus_boundary.txt` |
| H6 | Clear names, consistent indentation, **comment each class and key method**; compiles and runs in NetBeans/other IDE | Maven project (NetBeans opens it directly) | **Rule 12:** Javadoc on every class and every public/key method |
| H7 | **AI: one `AIHelper` with `String ask(String prompt)`; `java.net.HttpURLConnection`; build/parse JSON with `indexOf`/`substring`, no external library** | AIHelper is coordinated by Member 4; Member 2 only calls `ask()` | **Rule 15** for any Member 2 HTTP/JSON (Overpass, Places): same restrictions |
| H8 | **API key read from `config.txt`**, never in source/GitHub; setup instructions for evaluator | — | **Conflict:** repo has `config.example.properties` and `.gitignore` ignores `config.properties` but **not `config.txt`** → team must add `config.txt` to `.gitignore` + `config.example.txt` (Section 25 msg 8). Places key (Phase 7) also from `config.txt` |
| H9 | **`AIHelper` throws `AIServiceException` when key/internet unavailable; caller catches, shows clear fallback, program keeps working** | Phase 8 | **Rule 16:** Member 2 code that calls `ask()` must catch `AIServiceException` → manual search still works |
| H10 | **Save every AI reply shown to a user in `ai_log.txt`** | Phase 8 | **Rule 16:** if AIHelper doesn't log, `FoodIntentService` appends `timestamp|feature|reply` (no secrets, no precise location) |
| H11 | Inheritance, polymorphism, custom exceptions — optional but assessed: abstract parent + ≥ 2 subclasses, overridden methods; invalid input never crashes | `RestaurantFilter` (abstract) + 5 subclasses; `RatingProvider` also an abstract class (+ `NoRatingProvider`, Member 3's subclass later); `DatasetException`, `InvalidPreferenceException`, `RestaurantNotFoundException` | Abstract classes chosen because they match the rubric wording, not because interfaces are banned |
| H12 | ILMUCode recommended | Primary implementer | — |

---

## 0.7 Lecture topic map (WIX1002 W1–W10 notes, supplied 29 Nov 19:55) — make each topic visible

The official rule is *demonstrate* W1–W10; extra Java is allowed. So every topic below must appear somewhere in Member 2 code (and can be pointed to in the report/video). Notes: the W7 and W8 files supplied are the Chapter 6 *Methods* slides again; the **Arrays chapter (Ch 5, likely W5) was not supplied** — arrays are covered anyway by the official plain-array rule.

| Lecture | Topic in the slides | Where it appears in Member 2 code |
|---|---|---|
| W1 Ch1 | Problem solving, algorithm, pseudocode, flowchart; one class per file, file name = class name; indentation | Plan Sections 10–16 pseudocode → reuse as report flowcharts; one public class per `.java` file |
| W2 Ch2 | Variables, **constants** (`final`), primitive types, operators, **type casting**, `Scanner` input, `System.out`, **documentation comments**, `Random` | `static final double DEFAULT_RADIUS_KM = 5.0`; `(int)` rounding of metres; Javadoc on every class; `RestaurantConsole` reads with `Scanner` (`Random` not needed by M2 — fine if another member shows it) |
| W3 Ch3 | `if`/`else`, multiway if-else, **`switch`**, relational/logical operators, **String comparison (`equals`, `compareTo`)** | Menu choice via `switch (choice) { case 1: … }`; tri-state filter logic with `&&`/`||`; name tie-break uses `compareToIgnoreCase` |
| W4 Ch4 | `while`, `do-while`, `for`, **sentinel-controlled loop**, `break`/`continue`, off-by-one awareness | Console `do { … } while (choice != 0)` (sentinel 0); `continue` to skip ineligible restaurants; `break` when a hard filter fails |
| (Ch5) | Arrays (not supplied) | `Restaurant[] + restaurantCount`, `ReferencePoint[] + pointCount`, ring `double[]` arrays; search/add/delete loops |
| W6–W8 Ch6 | Methods, parameters, return values, **static methods**, local variables, **reference types** (arrays/objects passed by reference), **Precondition / Postcondition comments** | `GeographyUtils.haversineKm(...)` static; arrays passed into sort/filter methods; **key methods' Javadoc includes `Precondition:` and `Postcondition:` lines, exactly like the lecture style** |
| W9 Ch7 | File I/O: **`PrintWriter`** to write, **`Scanner`/`BufferedReader`** to read, `File` class (`exists`, `canRead`, `canWrite`), `FileNotFoundException`, `IOException`, end-of-file check | All `.txt` writers use `PrintWriter`; readers use `BufferedReader` (`readLine() != null` = EOF); check `file.exists()`/`canRead()` before loading → `DatasetException` with a clear message |
| W10 Ch8 | Classes/objects, instance variables, **encapsulation** (`private` + accessor/mutator), **constructors** (no-arg, parameterised, **copy constructor**), **`this`**, **`static` variables**, **`toString`**, **`equals`**, **method overloading**, **wrapper classes** (`Integer.parseInt`, `Double.parseDouble`), packages | `Restaurant`/`ReferencePoint` private fields + getters/setters; `ReferencePoint(ReferencePoint other)` copy constructor; `toString()` for console display; `equals()` comparing IDs; overloaded `nearestOrigin(lat, lon)` / `nearestOrigin(lat, lon, accuracyM)`; `Double.parseDouble` when reading TXT; package `com.foodnotfound.*` |
| Beyond W10 (allowed, assessed as optional) | Inheritance, abstract classes, polymorphism, custom exceptions | `RestaurantFilter` hierarchy, `RatingProvider` hierarchy, 3–4 custom exceptions |

---

## 0.8 Status register (30 Nov 2026) — approved vs proposed vs implemented

Read this before trusting any other section. **Implemented** means seen in the repo or a report; "reported" means stated by ILMUCode and not re-run by Claude.

| Item | Approved (owner / team decision) | Proposed contract (needs agreement) | Implementation status |
|---|---|---|---|
| Six primary categories C01–C06, evidence model, up to 5 card labels | Owner 29–30 Nov. **Option B and the new labels still await team-lead acknowledgement** | — | R2 dry run done; **R2 classification now in production via Stage 2**. Headline numbers, test count and known issues: `docs/ilmucode/HANDOVER.md` |
| Phase 3c Stage 2 (production export `restaurants.txt`) | **Approved 30 Nov** ("APPROVE 3c PRODUCTION") | — | **Executed and accepted 30 Nov** (commit `4bee1d5`): `data/restaurants.txt` = `restaurants.v2`, 37 columns, 2,248 rows, all Z99 / PX. `dishTypeEvidence` and `mealTypeEvidence` are empty = UNKNOWN; filled at R3 re-export; exact dish/meal filtering (Phase 5) and Food Discovery AI dish/meal use (Phase 8) are gated on them. Details: `HANDOVER.md` §2b |
| Coverage: 5 km from 7 origins; 4 hard exclusions; 15 m review buffer | Approved (V3); reaffirmed 30 Nov; 10 km needs further team approval | — | Implemented in Phases 1–3a (2,261 accepted of 2,403 raw) |
| Stable IDs and dedup | Approved | — | Committed `b16ab2a`: 2,248 identified; 4 duplicate pairs await owner decisions |
| Order: Phase 4 before 3d/3e | **Approved 30 Nov** | — | Phase 4 not started |
| Phase 3d zones | Phase approved; **no zone is approved yet** | `carpoolAreaName`, `zones.v2` rings/holes, `/api/destination-zones` | Not implemented; `data/destination_zones.txt` holds only the Z99 placeholder |
| Phase 3e prices | Phase approved; sample size 40 + 15 approved | brand scope, price bases, `scopeNote`; strata in `docs/PHASE3E_SAMPLE_DESIGN.md` | Not implemented; every outlet is PX |
| Member 4 integration | — | Assistant calls Member 2 search; Member 1 passes `carpoolAreaName` as `destinationArea` when non-empty | Audit only (read-only, `origin/weibin` @ 2fa0305); the two branches have never run together |
| Shared `AIHelper` | — | Member 2 calls only `ask(String)` and catches `AIServiceException` | Signature unread; verify before Phase 8 |
| Price evidence source policy (A20) | **Approved 30 Nov** | — | Documentation only; not yet loaded by any code (Phase 3e not started) |
| Framework V6.1 | Approved 30 Nov (documentation) | — | `docs/FRAMEWORK_V6_1_AMENDMENT.md`; paste into the framework docx |
| R3 classification refinement | — | Tag/keyword batches, conflict handling, format-review report | Proposal only: `docs/PHASE3C_R3_REFINEMENT_PROPOSAL.md` |
| `HANDOVER.md` | Approved; holds test counts, dataset statistics, execution status, known issues | — | Created 30 Nov; updated after Stage 2 (30 Nov); update after every run |

---

## 0.9 V4 multi-source acquisition (5 Dec 2026) — adds sources and execution order; every earlier rule stays

Structured sources first, automated extraction second, targeted AI research third, then batch refinement and controlled promotion. **Nothing here relaxes a rule.** Coverage stays **5 km from the seven origins** (§10, A19). The 2,248 IDs stay the master dataset. If a provider conflicts with a rule, the conflict is reported and the rule is not changed.

**0.9.1 Layers and owners** (one writer per shared file; promotions serialised)

| Layer | Sources | Owner | Lands in |
|---|---|---|---|
| A Open data | Overture Places, Foursquare OS Places, OSM (existing), Wikidata (brands only) | Codex | Staging FILL_EMPTY → owner approval → production |
| B Live APIs | Google Places (New), per §17 | Codex (client), Member 1 (display), Member 3 (ratings, shared `PlacesApiService`) | Live only; only Place IDs stored (`restaurant_links.txt`) |
| C Automated extraction | Official sites, PDFs, digital menus, rendered pages (existing pipeline) | Codex | Staging → collective approval → production |
| D Targeted research | Item prices, printed portion wording, charges, licensed photos, halal lookups, Festiv leads | Claude Code (sandbox folders only) | r2 batches, `collection_work/wave2_providers/claude_code/` → Codex |

**0.9.2 Data categories.** Every field is `PRODUCTION`, `LIVE` (never in `data/*.txt`), `CANDIDATE` or `DISCOVERY_ONLY`, and records its provider, upstream source, licence, retrieval date, retention permission and budget-matching eligibility. Extend the existing formats; do not replace them.

**0.9.3 Provider status** (desk-checked 5 Dec; pilot results go in `HANDOVER.md`)

| Provider | Useful fields | Storage / terms | Cost | Status |
|---|---|---|---|---|
| Overture Places | websites, phones, addresses, category, confidence, operating status | CDLA-Permissive-2.0 / Apache per source; storable with attribution | Free (S3 + DuckDB, monthly release) | READY_TO_CONNECT, priority 1 |
| Foursquare OS Places | address, tel, website, date_closed | Apache-2.0 + attribution; gated (HF token); partly inside Overture already | Free | READY_WITH_CONFIGURATION, priority 2 |
| Google Places (New) | Place-ID match; live phone, website, hours, status, rating, price level/range, photos | Place IDs cacheable; all else live + attribution (§17) | IDs-only SKUs unlimited free; other Essentials SKUs 10k/month free, Pro 5k, Enterprise 1k; billing account needed | READY_WITH_API_KEY, LIVE_ONLY |
| Festiv MCP | venue search/details, price range, "menu and services" | No auth; bulk copying and dataset redistribution prohibited; prices "guidance only" | Free | DISCOVERY_ONLY (pilot checks for item prices) |
| Brave Search API | URL discovery | Leads only | No free tier (USD 5/month credit ≈ 1,000 queries) | REQUIRES_PAID_ACCESS, deferred |
| JAKIM halal directory | certified premises | Public lookup portal, no public API found | Free | UNVERIFIED (terms check first) |
| Geoapify / HERE / TomTom / Mapbox | POI search | Mostly OSM-derived or storage-restricted | Free tiers | Low priority (redundant) |
| Wikimedia Commons / Mapillary | licensed / street-level photos | CC licences, attribution | Free | Pilot 30 IDs |
| TikTok, Xiaohongshu, restricted IG/FB, Grab/Foodpanda private APIs | — | Restricted | — | RESTRICTED, not reopened |

No open source fills **opening hours** beyond OSM, so the hours gap is filled live from Google only. **Item prices and portion evidence** come only from Layers C and D.

**0.9.4 Matching (all providers).** `tools/collection/match_rules.py::classify_match()` returns CONFIRMED / AMBIGUOUS / REJECTED. Never match on name alone. The same brand in another building is a different outlet. Providers that share an upstream (e.g. Overture's Foursquare-sourced records) count as one source. Unmatched provider places go to `new_outlet_review_queue.csv`, and no IDs are created automatically. Provider coordinates never replace OSM coordinates, zones or clusters.

**0.9.5 Execution (parallel).** Codex: P0 read-only Git/PR audit and per-branch coverage table → P1 Overture (+FSQ) extract, match, FILL_EMPTY dry run, facts token → P2 Google pilot (20 IDs, hard cap, IDs-only storage) → P3 menu pipeline continues. Claude Code: Festiv pilot → provider desk checks → gap-targeted menus with printed portion wording → photo pilot → halal. After the pilots: a field-level gap report per restaurant (local / live / candidate / awaiting refinement / awaiting approval / unavailable) feeds the next research queue.

**0.9.6 Owner-only actions.** Google Cloud project with **Places API (New)** only, billing attached, key restricted to that API, per-SKU daily quotas (Photos 0 until approved), budget alert (an alert is not a hard cap), key in env `GOOGLE_PLACES_API_KEY`. Optional `HF_TOKEN` for Foursquare OS. Every approval and promotion stays separate.

**0.9.7 Success measure.** Track useful incremental fields per 100 restaurants and cost per useful field for each provider. Deprioritise any provider below 5 useful fields per 100 after its pilot. The number of connected services is not a goal.

**0.9.8 Tiered provider strategy and shared benchmark (5 Dec, V4.1)** — refines 0.9.1–0.9.7; no rule changes.

Order: primary high-value sources → supplementary gap-filling sources → specialised providers → automated extraction → targeted AI research → batch refinement → controlled promotion. A provider is judged on **field-level incremental contribution**, never on total coverage alone; low coverage is not low quality, and an unavailable provider (no key, no approval) is `HOLD`, not a negative pilot.

- **Benchmark sample:** `collection_work/wave2_providers/pilot_sample_20.csv`, frozen for the first benchmark. All 20 IDs must be unique roster IDs with name and coordinates matching `data/restaurants.txt`. It is a benchmark, not a collection limit. The Overture pilot is reused, not repeated.
- **Test / configure / integrate / scale / promote are separate steps.** A lightweight pilot comes first. Write a full client only if the pilot shows value. Free accounts and tokens are not a reason to exclude a provider. Paid or approval-only providers are documented as blockers and the other workstreams continue.
- **Parallel workspaces:** Codex = Google pilot, API clients, open-data ingestion, matching, menu extraction. Claude Code = Festiv, JAKIM, extra provider desk checks, photo and menu source discovery. Claude = assessment, permission checks, benchmark consolidation, credential list, prioritisation. No two agents edit the same shared code or data file.
- **Field-level source selection:** each field has its own best source (OSM = coordinates, an open dataset = missing phone/website/address, Google = live hours, JAKIM = halal certificate, eligible menu sources = prices, licensed photos = images). Each field keeps its own source metadata. Live-only fields never enter permanent files.
- **Classification (record whether based on a test or a desk check):** PRIMARY · SUPPLEMENTARY · SPECIALISED · LIVE_ONLY · DISCOVERY_ONLY · HOLD · LOW_VALUE · RESTRICTED_OR_UNSUPPORTED. A provider may have several.
- **One consolidated matrix** (provider, access, pilot status, tested, correct/ambiguous/incorrect matches, per-field coverage, incremental and duplicate contribution, quality, cost, storage and usage limits, role). No per-provider reports unless a real issue needs one.
- **Gap-driven expansion:** after primary results, a per-ID missing-data report (address, phone, website, hours, cuisine, status, halal, dietary, photo, storefront photo, menu prices, portion, service charge, tax) with separate flags for permanent / live / candidate / unverified / truly unavailable. Supplementary providers are then queried only for the gaps. Expand a clearly successful, authorised source without waiting for every pilot.
- **Credentials:** one consolidated list (account, key/token, free registration, billing, free allowance, limits, pilot and expansion cost, owner action). Prepare setups together. Keys stay out of Git, logs, frontend and chat.
- **Open issue carried forward:** the Jake's R01148 "zero confirmed" discrepancy is answered (tax UNKNOWN keeps it unconfirmed, per the existing reconciliation) and is not reopened.
- **Coverage note:** the ChatGPT brief of 5 Dec says "10 km". That is wrong. Coverage is **5 km from the seven origins** (§10, A19).

**0.9.9 Benchmark status (5 Dec, updated as pilots report)**

| Provider | Pilot status | Result so far | Class (basis) |
|---|---|---|---|
| OSM / Overpass | Existing base | Coordinates stay authoritative | PRIMARY (in production) |
| Overture Places | Done (full roster) | 863 confirmed 1:1 matches; validator revised; 1,431 fill-empty fields across 760 outlets (486 address, 616 phone, 329 website) staged, facts token `719e81f0f6dc`, dry run SIMULATION only; 293 address and 38 phone conflicts held; shared phones removed; same-brand fields kept only if ≤30 m or same building | PRIMARY (tested) |
| Foursquare OS Places | Done (20 IDs; token set 5 Dec; 8 Parquet row groups, 52.2 MiB, no full shard) | 14 confirmed, 5 ambiguous, 1 none. 3 new fields beyond permanent data and Overture (phone R01114; address + phone R01605); 12 fields already in Overture excluded. Overlap with Overture counted once | SUPPLEMENTARY candidate (tested); full-roster regional staging run proposed, owner approval needed |
| Wikidata | Done (4 brand lookups) | 0 new outlet fields | LOW_VALUE, brand-only (tested) |
| Geoapify Places | Done (20 IDs, 20 calls, key set 5 Dec) | All 20 matched our records by OSM ID; 1 new value of 100 checked (R01148 OSM kitchen hours, a tag our import skips); address 0, phone 0, website 0 new; no status field; storage allowed with OSM + Geoapify attribution | LOW_VALUE (tested): repeats our OSM base. Follow-up: audit OSM tags our import skips (e.g. kitchen hours), needs owner approval |
| Mapillary | Done (20 IDs, 20 calls, token set 5 Dec) | 19/20 imagery within ~50 m; 4 storefront-confirmed (1 within 3 years); 3 wrong shop; 12 street-level; licence per image unresolved | SPECIALISED (supplementary photo source, reviewer evidence); not automatic display |
| Google Places (New) | Done (20 IDs, 48 requests: 40 Text Search, 8 Place Details; no quota or billing errors) | 8 branches confirmed (CANDIDATE, place_id only), 5 ambiguous, 7 rejected. Live fields for the 8: phone 8, website 7, hours 8, status 8; hours and status all beyond Overture. Nothing but place_id may be stored | LIVE_ONLY (tested). 8/20 confirmed is a matcher result, not a coverage rate: not-found, ambiguous-branch, wrong-result and matcher-limit cases are still to be separated |
| KartaView / Panoramax | Done (30 IDs) | KartaView photos within 50 m for 30/30 but 27 newest from 2019–2020; Panoramax 1/30; none viewed or storefront-confirmed; CC BY-SA | LOW_VALUE (tested) |
| Web Data Commons schema.org | Done (20 domains) | None of our domains in the 2024 Restaurant set; only 15 `.my` domains overall | LOW_VALUE (tested) |
| AllThePlaces | Desk check + 1 sample (Nando's MY, 82 branches) | Has phone and hours, but built from an internal endpoint and 80/82 coordinates come from Google Maps links; conflicts with A21 and the coordinate rule | HOLD, DISCOVERY_ONLY |
| Festiv MCP | Done (20 IDs, 35 of 40 calls) | 11/20 at our branch, 0 new menu URLs, 3 new websites; all price ranges are `source: google` so unusable | DISCOVERY_ONLY, LOW_LOCAL_COVERAGE (tested) |
| JAKIM halal | Done (20 IDs, 39 requests) | 2 CERTIFIED (chain branches with full address), 5 for human review, 13 NOT_FOUND; unknown stays UNKNOWN | SPECIALISED, chains only (tested) |
| schema.org JSON-LD on official sites | Done (10 A21-approved URLs) | 9 loaded with no restaurant JSON-LD, 1 stopped by the access guard; 0 hours/phone/cuisine | LOW_VALUE (tested); not a main source |
| Wikimedia Commons | Done (30 IDs) | 0 confirmed storefronts | LOW_VALUE for storefronts (tested) |
| Mapillary | HOLD (token) | Street-level only | SPECIALISED, pilot if token is free |
| Geoapify, HERE, TomTom, Mapbox | Desk check; light test where free key exists | Likely OSM-overlapping | SUPPLEMENTARY candidates (unverified) |

**0.9.10 Additional sources not in the ChatGPT list (desk-verified 5 Dec; none tested yet)**

| Source | Why it might add value | Terms / limits | Status |
|---|---|---|---|
| **Structured data in restaurant pages (schema.org JSON-LD / microdata)**, read directly from known official websites | Hoped to give hours and cuisine cheaply | Official site per A21 and host/path scope | **Piloted 5 Dec: negative.** 9 of 10 sites had no restaurant JSON-LD. Do not scale |
| **Web Data Commons schema.org corpus** (Common Crawl-derived, Oct 2024 release) | Bulk shortcut to the same fields | Not an open licence for the facts | **Tested 5 Dec: LOW_VALUE.** 0 of 20 domains present |
| **AllThePlaces (ATP)** | Brand store-locator data (e.g. a Nando's Malaysia file) with address, phone and `opening_hours`, which are the gaps open datasets leave. Data CC0, code MIT | The data is produced by scraping brand sites, and hours quality and legality are debated in the OSM community. Overlaps A21's scraping rule, so **report the conflict first**; use as a lead and re-check each chain's own store locator | HOLD, owner policy decision |
| **KartaView / Panoramax** | Open street-level imagery; KartaView is CC BY-SA, no Mapillary-style token needed | Street-level only, never "storefront" without checking; Malaysia coverage unknown | Optional pilot next to Mapillary |
| **Tripadvisor Content API** | Location search, details, up to 5 photos per place | 5,000 free calls/month, card required; only `location_id` may be cached; attribution; display-only. **A21 excludes it** | NOT_RUN, excluded unless the owner changes A21 |
| Yelp MCP (in the connector registry) | — | Yelp has little Malaysia coverage | Skip |
| TomTom / Mapbox MCPs (in the registry) | POI search | Need keys; overlap OSM | Supplementary candidates, no install until a key and a use case exist |
| Open-source extraction tools (e.g. self-hosted page-to-markdown, OCR for menu images) | Faster Layer C | Run locally; no data leaves the machine | Optional, only if Playwright plus Codex vision falls short |
| Third-party MCP gateways for these datasets | — | Untrusted wrappers; an MCP does not change underlying licences | Do not install |

**0.9.11 Menu pool status (5 Dec).** The Overture-website pool is closed: all 329 website IDs are registered. Batches 032–033 gave 3 usable priced menus from 139 outlets (144 rows, 29 with printed portion wording, e.g. Concubine KL R00345). Readable text menus near campus are largely used up. Thursdays R01377 is stale (2024 food / 2025 drinks) and is to be re-read when a newer card is posted. Further prices need owner-approved sources or hand-read image menus, not more batches of the same kind.

**0.9.12 Overture package breakdown for the owner decision (token `719e81f0f6dc`, computed 5 Dec from `phase2/overture_review/`).**

| Item | Value |
|---|---|
| Outlets receiving new data / fields | 760 outlets / 1,431 FILL_EMPTY fields (486 address, 616 phone, 329 website); no other field types |
| Production coverage, before → after (`restaurants.txt`, 2,248 outlets) | Address 846 (37.6%) → 1,332 (59.3%); website 215 (9.6%) → 544 (24.2%); phone baseline is not a column in `restaurants.txt` (616 outlets gain a phone) |
| Match confidence | All 1,431 CONFIRMED: 1,417 close location + strong name, 14 nearby name + phone/website match |
| Upstream provenance | meta 1,260 · Foursquare 166 (all flagged shares-Foursquare-upstream) · Microsoft 4 · AllThePlaces 1 (website, R01526) |
| Licences | CDLA-Permissive-2.0 1,264 · Apache-2.0 166 · CC0-1.0 1; attribution rows required |
| Held back | 384 conflict rows (address 293, website 40, phone 38, category review 13) and 36 owner exclusions (21 phone, 15 address) |
| AllThePlaces concern | 1 candidate field only. Recommend excluding R01526's website until it is re-checked against the brand's own site (A21) |
| Existing-value agreements | Not in these files; Codex to add the count of Overture values that already equal ours |

Nothing is promoted. Restaurant IDs, coordinates, zones and carpool clusters are untouched (FILL_EMPTY never overwrites).

> **Status update (6 Dec):** The Overture package was approved and promoted (commit ed4b558: 485 addresses, 616 phones, 328 websites). Sections 0.9.12 to 0.9.14 describe the 5 Dec state before that promotion. Foursquare fills remain staged and unapproved; 67 rows are recommended for hold before approval (leaving 361 fields: 167 address, 117 phone, 77 website). The 372-row menu bundle and the link-first menu_assets rows (12 rows, 11 IDs) are staged only, pending approval.

**0.9.13 Status after the 5 Dec evening runs.**
- **Overture:** revised package (R01526 website removed) = 1,430 fields, 759 outlets, review token `80b32a6fff37`; 200 existing values agree. Original token `719e81f0f6dc` is superseded. Owner decision pending. Nothing promoted.
- **Foursquare full roster (staging only):** 430 incremental fields across 307 outlets (222 address, 129 phone, 79 website); 0 overlap with the Overture package; 737 fields already in Overture excluded; Apache-2.0, release 2026-11-17; distance median 15.7 m, max 87 m, 71 rows over 30 m. Owner approval waits for a name-and-address spot check.
- **Google:** 8 confirmed place_ids kept; 7 unresolved cannot be classified from the saved trace; a ~14-request re-run needs owner approval.
- **Menus:** image-menu reading works (batch 034: 153 rows; Super Saigon R02222 128 menu + 8 promo rows, R/S size key; Luck Bros R00184 +17 rows). Batch 032's "no charges printed" was wrong: Luck Bros prints 10% service charge and 6% SST. 12 corrections to batch 032 go to Codex. Super Saigon's prices already include 6% tax and add 10% service charge.
- **Halal:** JAKIM-listed certificates staged for R00854, R02082 and R02222 (R02222: entry COMP-20221227-192105, expiry 15/04/2027). Restaurant self-claims never count.
- **Still UNTESTED (blocker, not zero coverage):** HERE, TomTom, Mapbox. Owner deferred them on 5 Dec because account registration failed; revisit only if a specific data gap justifies it. Mapillary and Geoapify were tested later on 5 Dec (see §0.9.9). **Held / excluded:** AllThePlaces (HOLD), Tripadvisor (A21), Yelp MCP (skipped, no Malaysia coverage), Dinlr and open-data portals (NOT_SUPPORTED).

**0.9.14 Photos, shared matcher and production sequence (5 Dec, owner direction).**
- **Mapillary** stays a supplementary storefront-photo source. Pilot: 19/20 IDs had imagery within ~50 m; 4 storefront-confirmed (1 within 3 years: KFC, Aug 2026); 3 showed a different shop; 12 street-level only. Classes: `VERIFIED_RECENT_STOREFRONT`, `HISTORICAL_REFERENCE`, `STREET_LEVEL`, `IDENTITY_UNCERTAIN`, `WRONG_RESTAURANT`, `LICENCE_UNRESOLVED`. **Three years** is the initial freshness threshold for automatic display; older images are historical evidence only. Keep capture date, photographer, source id and licence per image; never publish or permanently store an image whose reuse is unresolved. Placeholders where nothing reliable and permitted exists.
- **Automated storefront recognition pilot:** test whether vision AI can detect storefronts, read sign text, compare names and brands, flag wrong outlets, and rate clarity and freshness, using the 20-ID Mapillary pilot, **only if Mapillary's terms allow automated analysis**. The current reference labels came from Claude Code's own viewing, not a human, so the vision run must be blind and disagreements go to the owner for a spot check. AI confidence alone never establishes identity. No new image framework unless accuracy and efficiency justify it.
- **Foursquare package:** R01800 Sushi Zanmai address and phone held (87 m, name differs only by a Chinese suffix). Remaining 428 fields are prepared for owner approval under a **new** token; the 46 earlier held fields stay separate; no overlap with the revised Overture package.
- **Shared matcher:** one `classify_match()` for every provider. First recover the approved thresholds (60 m / 30 m same-brand rule, name similarity cutoffs, shared-phone exclusions) from existing decisions and the Overture fallback, then implement. Normalise names (CJK suffixes, punctuation), consider brand, distance, address, mall/building, same-brand neighbours and shared phones. Distance alone never proves identity; ambiguous stays held. Regression tests cover exact names, multilingual suffixes, similar names, same-brand branches, malls, coordinate gaps, shared brand phones, R01800, and past confirmed/rejected matches. Show classification changes before use; if any affect an approval package, regenerate its validation and token first.
- **Sequence:** Overture approval and promotion dry run first (not delayed by the matcher work); then revalidate Foursquare against the updated production baseline and prepare its own approval and dry run. Every promotion needs the owner's explicit confirmation.

---

## 1. Source analysis and requirements reconciliation

### 1.1 Sources read for this plan

| # | Source | Used for |
|---|---|---|
| S1 | FOP Project Report Template (official) | Mandatory coding rules, report and video contents |
| S2 | **Member 2 Food Discovery Engine Framework (29 Nov, finalised)** | Latest functional design baseline |
| S3 | Team Job Scope & Timeline (25 Nov) | Operational ownership, checkpoints |
| S4 | Team File Allocation | File ownership, branches, shared files |
| S5 | AI Integration Framework | AIHelper rule, Scanner console, Food Discovery AI (P0) |
| S6 | Revised Project Blueprint (25 Nov) | Business context, REST list, class/file suggestions |
| S7 | Your two notes (priority order + master prompt) | Precedence rules, technical safeguards |
| S2″ | **Member 2 Framework V3** (29 Nov) | **Current Member 2 baseline** (replaces V1 and V2): seven OSM-supported origins, four full exclusion compounds |
| S3′/S4′/S6′ | Job Scope, File Allocation, Blueprint — "Member2_Updated" versions | Member 2 rows updated to V2; other members unchanged |

**Official hackathon requirements** (core requirements, AI integration, class design) were supplied on 29 Nov 19:31 → Section 0.6. Still not supplied: the Member 3 Review Intelligence/Community Feedback notes.

### 1.2 Precedence order [CONFIRMED by you]

1. Official FOP / hackathon requirements (S1). Always wins.
2. Finalised Member 2 framework (S2).
3. Actual repository contracts (classes and interfaces that already exist).
4. Job Scope + File Allocation (S3, S4), except where S2 revised them.
5. AI Integration Framework (S5).
6. Blueprint (S6). Context only.

**Rule for every AI tool:** if two sources conflict and the order above doesn't settle it, **stop and report the conflict**. Don't silently pick one.

### 1.3 Conflict register

| # | Topic | Older source says | Latest (wins) | Action |
|---|---|---|---|---|
| C1 | Coverage radius | 10 km from one UM centre; then 5 km from 5 gates | **5 km from any of 7 origins** (V2/V3) | Use the 7-origin union. AI Framework still says 10 km — Framework V3 wins |
| C2 | Reference point | Single UM centre / 5 gates | **Seven origins G01–G07** in `reference_points.txt` | Section 0.5 |
| C3 | Origin selection | Fixed | **Automatic nearest origin + manual override + All Origins** | `POST /api/origin/nearest-gate` (path kept from V2) |
| C4 | Member numbering | S6 & S5: M1=backend, **M2=filtering + carpool + transport**, M3=AI/APIs, M4=frontend | S3/S4: **M1=frontend, M2=restaurant data, M3=reviews+transport, M4=carpool+AI** | Use S3/S4. **Ignore S6's CarpoolManager/TransportationManager for Member 2** |
| C5 | Who owns Restaurant model, FileManager, DatasetImporter | S6: Member 1 | S4: Restaurant.java = **Member 2**. FileManager unassigned | M2 owns all restaurant files. Ask the team who owns shared `FileManager` (see D10) |
| C6 | External rating endpoint | S3: "Member 2 / Places integration" | S2: **Member 3** | M2 only *consumes* a `RatingProvider` abstract class |
| C7 | Review-derived labels | S5: general AI | **Member 3** | M2 stores factual labels only |
| C8 | Photos | S6: shown on details | **Outside M2 scope (max 5, M3)** | No photo fields in Restaurant |
| C9 | Food classification | "cuisine filter" | **Multi-dimensional, 6 primary + secondary** | Section 14 |
| C10 | Collection script | S4: `scripts/collect_osm_restaurants.py` | S1: **Java only for logic + file I/O** | Write the collector **in Java**. Python is optional dev help only with lecturer approval |
| C11 | Sample data file | S4: `data/restaurants_osm_sample.csv` | S2: `restaurants.txt` | Production = `data/restaurants.txt`. The CSV may stay as a raw dev artefact |
| C12 | AI endpoint | S3: `/api/ai/interpret-carpool` (M4); S6: `/api/ai/interpret` | V2: food intent through shared AIHelper | **`POST /api/ai/interpret`** (V2 §10); M2 validates, M4 owns `AIHelper.ask()` — agree final path with M4 |
| C13 | Config file name | S4/repo: `config.example.properties` | **Official requirement H8: `config.txt`** | Use `config.txt` (gitignored) + `config.example.txt` (placeholders). Team fix needed in `.gitignore` |
| C14 | Entry class | S6: `Main.java` | S4: `FoodNotFoundApplication.java` | Follow the repo |
| C15 | Planning horizon | S5: rides up to 14 days ahead | — | M4's concern. Not M2 |
| C16 | Feedback form / chatbot (Q9) | — | Desired; **owner not decided** | Out of M2 V1 unless the team assigns it |
| C17 | UMMC/PPUM | Treated differently in earlier drafts | **Entire compound is a hard exclusion** (V3) | `EXCLUDE_ALL` (A5/A6); circulate V3 to the team |
| C18 | Search request field | `gateId` (V2 example) | **`originId`** — confirmed | Use `originId` only |
| C19 | Overpass output format | V2 template shows `[out:json]` | This plan uses `[out:csv]` | Implementation detail only — same union, same tags, avoids JSON parsing (R6). Keep CSV |
| C20 | Repo starter `Restaurant` | `id`, single `cuisine`, `priceLevel`, `externalRating` | V2 data model | Keep `id`/`getId()` (value = stable restaurantId); keep `cuisine` as display text + add `cuisines[]`; remove `priceLevel`/`externalRating*` in Phase 3a after telling the team |

### 1.4 Unsupported assumptions to watch for (AI tools often make these)

- "OSM has prices": it almost never does → **most restaurants will be price-unknown** (see risk R3).
- "Overpass returns every restaurant": it doesn't. Report *observed* coverage only.
- "`out center` = restaurant entrance": for ways/relations it is the **centre of the bounding box**, which may even lie outside the building.
- "Google priceLevel = RM band": it isn't. Never convert.
- "`chinese` cuisine = Malaysian Chinese": **still do not claim it.** V5 (A17, revised D3) puts generic Chinese/Indian under C01 only as a browsing convention; the cuisine label stays Chinese/Indian.
- "`Files.readAllLines()` is fine": it returns a `java.util.List`. Avoid it (Section 6.4).

---

## 2. Current repository assessment

**Done on 29 Nov (replaces Phase 0).** Repo `cypang2007-boop/404-Food-Not-Found`, branch **`feature/restaurant`** (created from `main` @ `1885b97`).

| Item | Finding | Consequence |
|---|---|---|
| Build | `backend/pom.xml`, Spring Boot **3.4.2**, `java.version` **17**; deps: web, validation, test | Code must be Java-17-compatible (machine runs JDK 27, Maven 3.10.2 installed; no `mvnw`) |
| Packages | `com.foodnotfound.{config,controller,model,service}`; **no `exception` package** | Create `com.foodnotfound.exception` (tell team) |
| Tests | only `HealthControllerTest` | JUnit 5 works |
| `Restaurant.java` | fields `id, name, address, cuisine, externalRatingSource, mapUrl, latitude, longitude, priceLevel, externalRating` | See C20 |
| `RestaurantManager` | `new Restaurant[500]` + counter; `add()` throws `IllegalStateException` when full | Make it grow; custom exception |
| `RestaurantController` | only `GET /api/restaurants` (returns all) | Add paging + Section 19 endpoints |
| docs | `TEAM_API_CONTRACT.md` (no external-rating / origin / category / zone endpoints), `TEAM_TASK_ALLOCATION.md` (still says **10 km**), `PROVIDER_AND_PRIVACY_RULES.md` | Update in a separate small PR (shared files) |
| data/scripts | `restaurants_osm_sample.csv`, `collect_osm_restaurants.py` | Leave untouched (Python not used for submitted logic) |
| ⚠ Line endings | Git (without Windows autocrlf) shows **all 31 files modified** — diff is 100 % CRLF↔LF, zero content | **Never commit these.** Use Git Bash with `core.autocrlf=true`; stage only your own files |

---

## 3. Feasibility assessment and technical risks

| ID | Risk | Likelihood | Impact | Mitigation |
|---|---|---|---|---|
| R1 | Today (29 Nov) is checkpoint 1 and the code is starting from scratch | Certain | High | Build the **minimum slice** first (Section 23.1). Tell the team honestly what is done |
| R2 | Origins and compounds are OSM-supported, not surveyed; access unverified | Certain | Medium | Desk-checked 29 Nov (V3). Dataset metadata says `geometryStatus=OSM_SUPPORTED`; never claim survey-level accuracy or verified access |
| R3 | **OSM price data ≈ empty** → strict budget filter returns nothing | Very high | High | `strictBudget=false` by default. Unknown price → "Budget not verified" partial. Hand-verify prices for 20–40 demo restaurants in `menus.txt` |
| R4 | Ratings depend on Member 3; Google ratings can't be stored | High | Medium | `RatingProvider` abstract class + `NoRatingProvider` stub. Apply the rating filter last, on a capped candidate set. `ratingCoverageComplete=false` |
| R5 | Few `cuisine` tags → many unclassified | High | Medium | They still appear under All Food. Use `amenity`/`shop`/`brand` rules. Report the unclassified % honestly |
| R6 | Lecturer bans Spring's JSON (Jackson) or requires string-based JSON parsing | Unknown | High | Overpass is fetched as **CSV**, so no JSON parsing is needed. AI/Google parsing uses a small hand-written extractor. **Ask the lecturer (D9)** |
| R7 | Public Overpass server timeout / 429 | Medium | Medium | Retry with backoff, then the manual overpass-turbo export fallback (Section 9.4) |
| R8 | Google billing/key not set up by 3 Dec | Medium | Low | Places is Phase 7. The app fully works without it |
| R9 | Teammates code against different JSON | Medium | High | Freeze the contract today (Section 19). Mock JSON for Member 1 |
| R10 | Two AI tools edit the same files | Medium | High | One-writer rule (Section 0) |

**Feasibility verdict:** the full V1 is feasible by 4 Dec **only if** Places and AI explanation stay small, and the price/rating limits are shown honestly instead of hidden.

---

## 4. Missing information and required verification

| # | Item | Who | Needed by | Blocks |
|---|---|---|---|---|
| V1 | Repo structure, Java/Spring version | You (Phase 0) | Today | Everything |
| V2 | 7 origin coordinates — **done at desk level** (Section 0.5); G07 exact entrance + accessibility of all points still to check | You | 30 Nov | Eligibility, nearest origin |
| V3 | Exclusion compounds — UM 4046604, KK13 14114109, KK9 17087779, UMMC 13327861 — ✅ decided (all EXCLUDE_ALL); only check the export shows all 4 | You | Today | Compound exclusion |
| V4 | Real OSM counts (raw, valid, duplicates, campus-excluded, out-of-range, missing name/coords, classified, zone) | ILMUCode (Phase 2–3) | Today | Checkpoint evidence |
| V5 | Destination zone list + boundaries, shared IDs with Member 4 | You + M4 | 30 Nov | Zones, carpool |
| V6 | Final JSON contract | All | 30 Nov | Frontend integration |
| V7 | Google key, billing, quotas, shared `PlacesApiService` with M3 | You + M3 | 2 Dec | Phase 7 |
| V8 | `AIHelper.ask()` signature and availability (M4) | M4 | 2 Dec | Phase 8 |
| V9 | Lecturer: Spring/Jackson OK? HttpURLConnection required? Scanner console required? Python helper OK? | Team leader | ASAP | R6, C10 |
| V10 | Q11 refresh schedule | Team | Later | Not blocking (manual run only) |

### Decisions you need to make (defaults so work isn't blocked)

| # | Decision | Proposed default [PROPOSED] |
|---|---|---|
| D1 | Max distance tie-break / boundary | `distance <= 5.0 km` (inclusive, with `1e-9` tolerance) is eligible |
| D2 | Campus edge buffer | **Decided (A16):** inside or on (≤ `onBoundaryM` = 1 m) → `EXCLUDED`; outside ≤ `reviewBufferM` (15 m, tunable) → `MANUAL_REVIEW`; way/relation centres ≤ `centroidReviewM` (60 m) from an edge → `MANUAL_REVIEW` (a bbox centre is approximate); else `ACCEPTED`. Settings live in `data/geo_settings.txt` |
| D3 | Generic `chinese` / `indian` cuisine | **REVISED 30 Nov (A17, Option B):** keep the actual cuisine label (Chinese / Indian) and add **C01** as a *local-market browsing convention* with evidence `OSM_TAG_SUPPORTED`. Never relabel as "Malaysian Chinese/Indian" or claim local origin without evidence. Stronger or more specific evidence wins (e.g. `sichuan`, `north_indian` → C05 if the mapping supports it; a verified Malaysian-style outlet stays C01). Supersedes the earlier "no primary category" default. Team-lead acknowledgement pending |
| D4 | "Too few exact results" threshold | `< 3` exact → run relaxation |
| D5 | Relaxation order | See Section 15.5 (**your call**, Learning task L2) |
| D6 | Budget match semantics | See Section 15.4 (**your call**, Learning task L1) |
| D7 | Nearest-origin "uncertain" | accuracy > 150 m **or** (2nd nearest − nearest) < 150 m. (G03/G04/G07/G02 are only ~0.2–0.6 km apart, so near-ties will be common — that's expected) |
| D8 | "Far from campus" | nearest origin > 3 km → suggest All Origins / manual |
| D9 | Restaurant ID format | `R` + 5 digits (`R00001`). Thousands of records may exceed 4 digits |
| D10 | File I/O class | M2 uses its own `RestaurantFileManager` unless a shared `FileManager` already exists |

---

## 5. System architecture and data flow

### 5.1 Two separate flows

**Offline (developer runs it): dataset build pipeline**

```mermaid
flowchart LR
  A[reference_points.txt<br/>campus_boundary.txt] --> B[OpenStreetMapService<br/>HTTP POST, CSV out]
  B --> C[data/raw/overpass_*.txt<br/>+ query + metadata]
  C --> D[OsmCsvParser]
  D --> E[Validator<br/>name, coords]
  E --> F[GeoEligibility<br/>5 km union, campus]
  F --> G[Deduplicator<br/>OSM key, name+proximity]
  G --> H[IdRegistry<br/>stable R00001]
  H --> I[Classifier + ZoneAssigner<br/>+ PriceEvidence]
  I --> J[restaurants.txt<br/>rejected_restaurants.txt<br/>data_quality_report.txt]
  E -. reject .-> J
  F -. reject .-> J
```

**Runtime (Spring Boot): search**

```mermaid
flowchart LR
  U[Browser M1] -->|JSON| RC[RestaurantController]
  RC --> RM[RestaurantManager<br/>Restaurant[] + count]
  RC --> REC[RecommendationManager<br/>filters, exact/partial, relax, sort]
  REC --> RP[RatingProvider<br/>abstract, M3 extends]
  RC --> GS[ReferencePointService<br/>nearest gate]
  RC --> AI[FoodIntentService] --> AH[AIHelper.ask M4]
  RC --> PS[PlacesApiService<br/>shared w/ M3, live only]
  RM --> FM[RestaurantFileManager] --> TXT[(data/*.txt)]
```

### 5.2 Key principle
Work done once at **build time**: geometry, dedupe, classification. Cheap work at **request time**: a loop over the array, tri-state checks, sorting. A request never compares every restaurant against every other restaurant.

---

## 6. Proposed Java class structure

Package root `com.foodnotfound` (confirm in Phase 0). **M2 = owned by Member 2.**

| Package | Class | Type | Responsibility |
|---|---|---|---|
| model | `Restaurant` | concrete class (M2, shared fields) | Encapsulated record + getters. Plain arrays for lists |
| model | `ReferencePoint` | class | originId, name, lat, lon, type, role, radiusKm, enabled, source, status, accessNote |
| model | `DestinationZone` | class | id, name, polygon lat[]/lon[], precedence, verified |
| model | `FoodCategory` | class | id (C01…), label, isPrimary |
| model | `SearchCriteria` | class (request DTO) | validated user criteria |
| model | `RestaurantMatch` | class (response item) | restaurant summary + matchStatus + relaxed/unknown/failed fields |
| model | `SearchResult` | class (response) | exact[], partial[], counts, coverage flags, messages[] |
| model | `MatchStatus` | enum | MATCH, FAIL, UNKNOWN (criterion level) |
| model | `ResultLabel` | enum | EXACT, CLOSE_MATCH, ALTERNATIVE |
| model | `RatingInfo` | class | value, count, source, available, retrievedAt |
| **search** | `RestaurantFilter` | **abstract class** | `evaluate(Restaurant, SearchContext)`, `isHard()`, `getName()`, `relaxedCopy()` |
| search | `CuisineFilter`, `CategoryFilter`, `ZoneFilter`, `BudgetFilter`, `RatingFilter`, `TagFilter` | **subclasses (polymorphism)** | each overrides `evaluate()` |
| search | `RatingProvider` | **abstract class** (H11) | `abstract RatingInfo getRating(String restaurantId, String source)` — Member 3 extends it |
| search | `NoRatingProvider` | extends RatingProvider | stub until M3 is ready → always unavailable |
| search | `SearchContext` | class | origin mode, gate index, rating provider, request time |
| service | `RestaurantManager` (M2) | class | holds `Restaurant[] restaurants` + `int restaurantCount`; load, getById (binary search), list |
| service | `RecommendationManager` | class | search algorithm, relaxation, explanations |
| service | `ReferencePointService` | class | load reference_points.txt, coverage origins, nearest origin, uncertainty |
| service | `FoodIntentService` | class | builds the AI prompt, parses + validates AI output |
| util | `GeographyUtils` | static | Haversine, point-in-polygon, distance-to-segment |
| util | `RestaurantSorter` | static | **hand-written merge sort** (stable); `compare(Restaurant a, Restaurant b, String sortBy)` — no generics, no Comparator/lambdas (H1) |
| util | `TextNormalizer` | static | lower-case, strip punctuation/diacritics, remove "restoran/restaurant/kedai" |
| util | `TxtCodec` | static | escape/unescape `\|`, `;`, `\\`, newlines |
| io | `RestaurantFileManager` | class | read/write all M2 TXT files, atomic save + `.bak` |
| api | `OpenStreetMapService` | class | HttpURLConnection POST, retry/backoff, raw save |
| pipeline | `OverpassQueryBuilder` | class | builds the union query from coverage origins |
| pipeline | `OsmCsvParser` | class | TSV → `OsmCandidate[]` |
| pipeline | `OsmCandidate` | class | raw row before validation |
| util | `DatasetImporter` | class with `main()` | runs the whole pipeline (no Spring needed) |
| pipeline | `Deduplicator` | class | OSM-key + sweep-line proximity duplicates |
| pipeline | `RestaurantIdRegistry` | class | stable IDs across refreshes |
| pipeline | `RestaurantClassifier` | class | cuisine mapping → categories/meal/dish/tags |
| pipeline | `ZoneAssigner` | class | polygon zones with precedence, Z99 fallback |
| pipeline | `QualityReport` | class | counters → `data_quality_report.txt` |
| api | `PlacesApiService` | class (shared with M3) | Text Search link, Place Details live |
| controller | `RestaurantController` (M2) | @RestController | `/api/restaurants/**`, `/api/food-categories`, `/api/destination-zones` |
| controller | `OriginController` | @RestController | `/api/origin/nearest-gate`, `/api/origins` |
| console | `RestaurantConsole` | class with `main()` | Scanner workflow: search, view, nearest gate |
| exception | `InvalidPreferenceException`, `RestaurantNotFoundException`, `DatasetException`, `APIServiceException` (shared) | checked/unchecked custom | Section 6.3 |

### 6.1 Inheritance and polymorphism [CONFIRMED requirement → PROPOSED design]
The **filter hierarchy** is the meaningful inheritance here: each filter really behaves differently, and the search loop calls `filter.evaluate()` without knowing which subclass it holds. That is textbook polymorphism, and it's easy to explain in the video. `RatingProvider` (abstract class) adds a second hierarchy: `NoRatingProvider` now, Member 3's real provider later.
*Don't* create `LocalRestaurant`/`ChainRestaurant` just for the class count (S6 §7.3 warns against this).

### 6.2 Arrays-only rules [CONFIRMED]
- Every object store is `X[] items` + `int itemCount`.
- Growth: allocate `new X[old.length * 2]` and copy with `System.arraycopy` (java.lang), **not** `Arrays.copyOf`.
- Lists inside a Restaurant (`categoryIds`, `cuisines`…) are exact-length `String[]`.
- Lookup by ID: keep a parallel array sorted by ID → binary search. No `HashMap`.

### 6.3 Custom exceptions

| Exception | Thrown when | Caught where → behaviour |
|---|---|---|
| `InvalidPreferenceException` | budget ≤ 0 or > 500, rating outside 0–5, radius outside (0, 5], unknown category/zone/gate ID, AI output fails validation | Controller `@ExceptionHandler` → HTTP 400 `{errorCode:"INVALID_PREFERENCE", field, message}`; console re-prompts |
| `RestaurantNotFoundException` | `getById` misses | → 404 |
| `DatasetException` | TXT missing/corrupt line/schema mismatch | Loader skips the bad line and counts it. If the whole file is unusable → load `.bak`. If no data at all → 503 `DATASET_UNAVAILABLE` |
| `APIServiceException` (shared) | Overpass/Places/AI HTTP error, timeout, malformed body | Pipeline retries then keeps the last good file. Runtime → search still works, `liveDetailsAvailable=false`, AI → manual search message |

### 6.4 Banned shortcuts for AI coding tools
`ArrayList`, `LinkedList`, `HashMap`, `HashSet`, `TreeMap`, `List.of`, `Map.of`, streams that collect, `Collections.sort`, `Arrays.asList`, `Files.readAllLines` (returns List), `Arrays.copyOf` / `Arrays.sort` (avoid to be safe). Use `BufferedReader`, `String.split` (returns an array — fine), and hand-written loops.

---

## 7. UML class diagram (Member 2 part)

```mermaid
classDiagram
  class Restaurant {
    -String restaurantId
    -String osmType
    -long osmId
    -String name
    -String establishmentType
    -String brand
    -double latitude
    -double longitude
    -String address
    -String zoneId
    -String[] categoryIds
    -String[] cuisines
    -String[] mealTypes
    -String[] dishTypes
    -String[] factualTags
    -boolean priceKnown
    -double minPriceRM
    -double maxPriceRM
    -String priceBasis
    -String[] priceBandIds
    -String openingHoursRaw
    -String website
    -String status
    -String verificationStatus
    -double[] distanceByOriginKm
    -int nearestOriginIndex
    +getters()
    +getMinDistanceKm() double
    +hasCategory(String) boolean
    +hasCuisine(String) boolean
  }
  class RestaurantFilter {
    <<abstract>>
    #boolean hard
    +evaluate(Restaurant, SearchContext) MatchStatus*
    +getName() String*
    +describeValue() String*
    +relaxedCopy() RestaurantFilter
    +isHard() boolean
  }
  class CuisineFilter
  class CategoryFilter
  class ZoneFilter
  class BudgetFilter
  class RatingFilter
  RestaurantFilter <|-- CuisineFilter
  RestaurantFilter <|-- CategoryFilter
  RestaurantFilter <|-- ZoneFilter
  RestaurantFilter <|-- BudgetFilter
  RestaurantFilter <|-- RatingFilter
  class RatingProvider {
    <<abstract>>
    +getRating(String id, String source) RatingInfo
  }
  class NoRatingProvider
  RatingProvider <|-- NoRatingProvider
  RatingFilter --> RatingProvider
  class RestaurantManager {
    -Restaurant[] restaurants
    -int restaurantCount
    +loadFromFile(String) void
    +getById(String) Restaurant
    +getAll() Restaurant[]
  }
  class RecommendationManager {
    +search(SearchCriteria) SearchResult
  }
  class ReferencePointService {
    -ReferencePoint[] points
    -int pointCount
    +nearestOrigin(double,double,double) NearestOriginResult
  }
  RestaurantManager "1" o-- "*" Restaurant
  RecommendationManager --> RestaurantManager
  RecommendationManager --> RestaurantFilter
  RecommendationManager --> RestaurantSorter
  RestaurantController --> RecommendationManager
  RestaurantController --> RestaurantManager
  OriginController --> ReferencePointService
  DatasetImporter --> OpenStreetMapService
  DatasetImporter --> OsmCsvParser
  DatasetImporter --> Deduplicator
  DatasetImporter --> RestaurantIdRegistry
  DatasetImporter --> RestaurantClassifier
  DatasetImporter --> ZoneAssigner
  DatasetImporter --> RestaurantFileManager
```

(Generate the final image for the report from the actual code in Phase 9. Don't paste this proposed diagram as-is.)

---

## 8. Data dictionary (Restaurant)

| Field | Java type | Required | Source | Unknown represented as |
|---|---|---|---|---|
| restaurantId | String | ✔ | IdRegistry | never unknown |
| osmType | String (`node`/`way`/`relation`) | ✔ | OSM | — |
| osmId | long | ✔ | OSM | — |
| name | String | ✔ | OSM `name` (fallback `name:en`) | record rejected |
| alternateNames | String[] | – | `name:en`, `name:ms`, `name:zh`, `alt_name` | empty array |
| establishmentType | String: RESTAURANT, QUICK_SERVICE, CAFE, FOOD_COURT, ICE_CREAM, BAKERY, BEVERAGE, OTHER | ✔ | amenity/shop | OTHER |
| brand | String | – | `brand` | "" |
| latitude/longitude | double | ✔ | node coords or `out center` | record rejected |
| coordBasis | String: NODE, WAY_CENTER, REL_CENTER | ✔ | ::type | — |
| address | String | – | addr:* joined | "" |
| zoneId | String | ✔ | ZoneAssigner | `Z99` |
| categoryIds | String[] | – | Classifier | empty → still in All Food |
| primaryCategoryId | String | – | first of categoryIds by priority | "" |
| cuisines | String[] | – | OSM `cuisine` split + mapping | empty |
| rawCuisine | String | – | OSM raw (kept for audit) | "" |
| mealTypes | String[] (MAIN, LIGHT, DESSERT, DRINK, SNACK) | – | Classifier | empty |
| dishTypes | String[] | – | cuisine tags like `burger`, `noodle`, `chicken` | empty |
| factualTags | String[] | – | evidence-backed only (e.g. `HALAL_TAGGED_OSM`, `VEGETARIAN_OPTIONS_OSM`, `HAS_WEBSITE`) | empty |
| categoryEvidence / cuisineEvidence / dishTypeEvidence / mealTypeEvidence | String[] aligned index-by-index with `categoryIds` / `cuisines` / `dishTypes` / `mealTypes` | ✔ when the matching array is non-empty | Classifier | each value `VERIFIED`, `OSM_TAG_SUPPORTED` or `NAME_INFERRED`; an empty array means `UNKNOWN` |
| nameHints | String[] (`ruleId:keyword`) | – | name_keyword_mapping.txt | empty; keeps the matched keyword as evidence |
| cardLabels / cardLabelEvidence | String[≤5] aligned | derived at load | `CardLabelBuilder` | up to 4–5 distinct labels from cuisine, dish, meal/product type and format; fewer when evidence is sparse; `NAME_INFERRED` labels are shown as "Likely — not verified"; never padded |
| priceKnown | boolean | ✔ | menus.txt | false |
| minPriceRM / maxPriceRM | double | if priceKnown | menus.txt | ignored when !priceKnown |
| priceBasis | String (MEAL, ITEM, DRINK) | if priceKnown | menus.txt | "" |
| priceBandIds | String[] (P1..P5) | ✔ | computed | `[PX]` |
| priceSource / priceCheckedAt | String | if priceKnown | menus.txt | "" |
| openingHoursRaw | String | – | OSM `opening_hours` (raw, **never** turned into "open now" in V1) | "" |
| website | String | – | OSM `website`/`contact:website` | "" |
| status | ACTIVE, MISSING_IN_SOURCE, RETIRED | ✔ | registry | — |
| verificationStatus | AUTO, NEEDS_REVIEW, VERIFIED | ✔ | pipeline | — |
| collectedAt / sourceUpdatedAt | String ISO date | ✔ / – | pipeline / osm_base | — |
| distanceByOriginKm | double[originCount] | derived at **load** | GeographyUtils | — |
| nearestOriginIndex | int | derived | — | — |

**Not in Restaurant (by design):** ratings, reviews, photos, Google fields. Google Place IDs live in `restaurant_links.txt`.

**Field-level provenance (how we know where each value came from):** identity/coords/tags → `osmType:osmId` + `collectedAt` + `osm_base` in `dataset_metadata.txt`; coordinates → `coordBasis`; prices → `priceSource` + `priceCheckedAt` (+ full row in `menus.txt`); categories → `rawCuisine` + the mapping file version; any human override → a row in `corrections.txt` with evidence. No field is ever filled without one of these sources.

---

## 9. Overpass data collection query design

### 9.1 Why CSV output [PROPOSED, an important simplification]
Overpass can return `[out:csv(...)]` (tab-separated). Java then reads lines with `split("\t", -1)`. **You need no JSON library**, which avoids risk R6. With `out center;`, ways and relations get their centre coordinates in the `::lat`/`::lon` columns. **[UNVERIFIED] Check on the first run** that way rows have non-empty lat/lon.

### 9.2 Query (generated by `OverpassQueryBuilder` from `reference_points.txt`)

```
[out:csv(::type,::id,::lat,::lon,name,"name:en","name:ms","name:zh",alt_name,brand,
         amenity,shop,cuisine,"diet:halal","diet:vegetarian",
         "addr:housenumber","addr:street","addr:suburb","addr:city","addr:postcode",
         opening_hours,website,"contact:website",check_date;true;"\t")][timeout:180];
(
  nwr["amenity"~"^(restaurant|fast_food|cafe|food_court|ice_cream)$"](around:5000,{LAT_G01},{LON_G01});
  nwr["shop"~"^(bakery|pastry|ice_cream)$"](around:5000,{LAT_G01},{LON_G01});
  nwr["cuisine"~"(^|;)bubble_tea(;|$)"](around:5000,{LAT_G01},{LON_G01});
  // ...the same 3 selectors for G02..G05
);
out center;
```

- The union `( … );` automatically removes the *same element* returned by overlapping origins.
- **Optional collection-time exclusion (V3, A14).** Overpass can drop elements inside the four compounds using area IDs (area id = 3600000000 + relation id). Replace the final `out center;` with:
  ```
  )->.cand;
  (
    nwr.cand(area:3604046604);   // UM
    nwr.cand(area:3614114109);   // KK13
    nwr.cand(area:3617087779);   // KK9
    nwr.cand(area:3613327861);   // UMMC/PPUM
  )->.inside;
  (.cand; - .inside;);
  out center;
  ```
  **Default = OFF.** Overpass treats a way/relation that merely *touches* an area as inside, so it can drop a restaurant whose building is just outside. Enable it only after the Phase 2 validation check passes (every element Overpass drops must also be rejected by Java's polygon test; mismatches are listed in the quality report). Java's polygon check runs on every record either way.
- `around` matches a way if **any part** of it is within 5 km, so Java must re-check the distance on the centre (Section 10).
- **First run `out count;`** (same body, `[out:json]`) to log the raw count and the `osm_base` timestamp. That JSON is small: get `"timestamp_osm_base"` with `indexOf`.

### 9.3 HTTP call
- `POST https://overpass-api.de/api/interpreter`, body `data=<URL-encoded query>`, header `User-Agent: 404FoodNotFound-UM-student-project/1.0`.
- Timeouts: connect 15 s, read 200 s.
- On 429/504: wait 30 s → 60 s → 120 s (3 tries), then throw `APIServiceException`.
- Save to `data/raw/overpass_<yyyyMMdd_HHmm>.txt` (tab-separated content, `.txt` extension per H5) + `data/raw/overpass_<…>_query.txt`.
- Run it **manually**. No automatic schedule (Q11 is not approved).

### 9.4 Fallback if the API is blocked
Open https://overpass-turbo.eu, paste the query, run it, then *Export → raw data*. Save the file into `data/raw/` with the same name pattern. `DatasetImporter --from-raw <file>` skips the HTTP step.

### 9.5 Compound polygons (one-time, human-assisted export)
In overpass-turbo run:
```
[out:json][timeout:60];
(
  relation(4046604);   // UM main campus (+ small outer pieces incl. KK13)
  relation(14114109);  // KK13
  relation(17087779);  // KK9  (Kolej Kediaman Tun Syed Zahiruddin)
  relation(13327861);  // UMMC/PPUM (entire compound excluded, A6)
);
out geom;
```
Check the map shows all four shapes, then *Export → GeoJSON → download* to **`data/raw/um_compounds.geojson`**. `CampusBoundaryImporter` reads each feature's `id` (e.g. `relation/17087779`) and its coordinate rings (simple bracket scanning, no JSON library), and writes `campus_boundary.txt` with a **policy per polygon**: `EXCLUDE_ALL` for all four (4046604, 14114109, 17087779, 13327861). The policy column stays so a future `REVIEW_INSIDE` compound needs no code change. Store each ring separately (outer/inner).

---

## 10. Geographic eligibility and nearest-gate algorithms

### 10.1 Haversine [CONFIRMED method]
```java
static double haversineKm(double lat1, double lon1, double lat2, double lon2) {
    final double R = 6371.0088;                 // mean Earth radius, km
    double dLat = Math.toRadians(lat2 - lat1);
    double dLon = Math.toRadians(lon2 - lon1);
    double a = Math.sin(dLat/2)*Math.sin(dLat/2)
             + Math.cos(Math.toRadians(lat1))*Math.cos(Math.toRadians(lat2))
             * Math.sin(dLon/2)*Math.sin(dLon/2);
    return 2 * R * Math.asin(Math.sqrt(a));
}
```

### 10.2 Point in polygon (ray casting) + edge buffer
- `insideRing(lat, lon, ringLat[], ringLon[])`: classic even-odd ray cast.
- `insideCampus` = inside any OUTER ring **and** not inside any INNER ring of that polygon.
- `distanceToRingKm`: for each edge, project the point onto the segment in a local equirectangular frame (x = Δlon·cos(lat)·111.32 km, y = Δlat·110.57 km), take the minimum.
- `distanceToNearestCompoundEdgeM` = minimum over **all four** compounds' rings, in metres (local projection, never raw degree differences). Used for the A16 statuses.

### 10.3 Eligibility rule (computed in the pipeline **and** re-checked at load)
```
if !validCoords(lat,lon)                    → reject "INVALID_COORDINATES"
  (valid = not 0/0, lat in [2.9,3.4], lon in [101.4,101.9] — sanity box for KL/PJ)
// geographic status — checks ALL four compounds before deciding (never "first polygon wins")
inside = false; minEdgeM = +infinity; nearestCompound = null
for each compound c (UM, KK13, KK9, UMMC):            // all EXCLUDE_ALL
    if c.contains(lat,lon): inside = true; insideCompound = c
    d = c.distanceToEdgeM(lat,lon); if d < minEdgeM: minEdgeM = d; nearestCompound = c
if inside || minEdgeM <= onBoundaryM (1 m)        → EXCLUDED       reason "INSIDE_OR_ON_COMPOUND:<relationId>"
else if minEdgeM <= reviewBufferM (15 m)          → MANUAL_REVIEW  reason "NEAR_COMPOUND_EDGE:<relationId>:<metres>"
else if coordBasis != NODE && minEdgeM <= centroidReviewM (60 m) → MANUAL_REVIEW reason "APPROX_CENTRE_NEAR_EDGE:<relationId>"
else                                              → ACCEPTED (then distance-to-origin check below)
// A human decision in boundary_review_decisions.txt (INCLUDE/EXCLUDE) overrides MANUAL_REVIEW on the next build
// MANUAL_REVIEW records are NOT written to restaurants.txt (so search never shows them);
// they go to manual_review_queue.txt until a decision exists. EXCLUDED → rejected_restaurants.txt.
d[i] = haversine(coverageOrigin[i], point) for i in 0..coverageCount-1   (enabled BOUNDARY_AND_ORIGIN points)
if min(d) > 5.0 + 1e-9                      → reject "OUT_OF_RANGE"
else eligible
```
If `campus_boundary.txt` is missing, unreadable, or does not contain all four `EXCLUDE_ALL` compounds (4046604, 14114109, 17087779, 13327861) → the pipeline **stops** with `DatasetException`. Never build a dataset with fewer exclusion polygons. `dataset_metadata.txt` records `geometryStatus=OSM_SUPPORTED` and the four relation IDs.

### 10.4 Nearest gate (runtime, no storage of user location)
```
input: lat, lon, accuracyM (from browser, transient)
validate coords → else InvalidPreferenceException
compute d[0..originCount-1]; find best and second-best
uncertain = accuracyM > 150 || (second - best)*1000 < 150   (D7)
farFromCampus = best > 3.0 km                                (D8)
return { suggestedGateId, distanceKm (rounded 0.1), uncertain, farFromCampus,
         message, alternatives: all gates sorted by distance }
```
**Never** log lat/lon. Don't put them in TXT files or AI prompts.

### 10.5 Origin modes in search
- `SELECTED` + `originId` (G01–G07) + `radiusKm` (0 < r ≤ 5): keep if `d[origin] ≤ r`. The reported distance is to that origin. (Accept `originMode:"GATE"` + `gateId` as aliases if Member 1 already uses V2's example — C18.)
- `ALL_ORIGINS` + `radiusKm`: keep if `min(d) ≤ r`. The reported distance = `min(d)`, with `distanceBasis` = that gate ID ("nearest gate distance").
- There is never a result outside the master union. Hard constraint.


### 10.7 Coverage radius policy and configuration check (A19, 30 Nov)
- **Decision:** keep **5 km from each of the seven origins** for the current delivery. Do not expand to 10 km without further team approval. `docs/TEAM_TASK_ALLOCATION.md` still says "10 km" and needs the separate small documentation PR (item 6 of the shared-doc fixes).
- **Read-only code check (grep of `backend/src`, 30 Nov) [verified]:** the Overpass query takes each origin's `radiusKm` from `reference_points.txt` and converts it to metres (`OverpassQueryBuilder`, never a literal 5000); the coverage classifier compares distance with `origins[i].getRadiusKm()` (`GeoStatusClassifier`). A radius change is therefore a data change plus a re-extraction.
- **One latent trap [verified, unused]:** `ReferencePointService.MAX_COVERAGE_RADIUS_KM = 5.0` is declared but no other code or test references it. Remove it, or load it from `geo_settings.txt`, in the next ILMUCode maintenance task (low priority). Do not use it for validation.
- **Rule for later phases:** the "far from campus" threshold in Phase 6, any radius text in responses, and the Phase 4 loader must read the radius from configuration, never a literal. Tests that fix `around:5000` use their own fixtures and are fine.
- **If 10 km is approved later:** change `radiusKm` for the origins, re-run extraction, geography, dedup (the registry keeps existing IDs; new outlets get new IDs), classification, then re-run zones and price sampling; every protected-file hash change is an explicit, approved refresh.

---

## 11. Entity resolution, deduplication and conflict resolution

### 11.1 Stage A — same OSM element
Key = `osmType + ":" + osmId` (`node:123`). Sort the candidates by key (merge sort), then drop adjacent equal keys. The union normally already did this. Stage A protects against split/merged raw files.

### 11.2 Stage B — different elements, same outlet (sweep line, no HashMap)
1. Sort the candidates by latitude.
2. For each `i`, scan `j = i+1…` while `lat[j] - lat[i] ≤ 0.00030` (≈33 m).
3. For each pair within 30 m (Haversine):
   - `n1 = normalize(name_i)`, `n2 = normalize(name_j)` (lower-case, no punctuation, strip "restoran", "restaurant", "kedai makan", "cafe", "sdn bhd").
   - **Auto-merge** only if `n1 == n2` **and** distance ≤ 25 m **and** neither is a `food_court`. Keep the record with more tags. Prefer a node over a way centre for coordinates, and move the loser's OSM key into `aliases`.
   - **Flag** `DUPLICATE_CANDIDATE` (both kept, `NEEDS_REVIEW`) if names are similar (`levenshtein/maxLen ≤ 0.2`, or one contains the other) and distance ≤ 30 m.
   - Same brand, distance > 25 m → **separate branches** (never merge).
4. A food court and the stalls inside it are **separate records**. V1 doesn't auto-link parent/stall (optional later via polygon containment).

Cost: about O(n log n) + O(n·k) with small k. That's fine for thousands of rows.

### 11.3 Field-level conflict rules
- OSM is authoritative for name/coords/tags. `menus.txt` (independent evidence) is authoritative for prices.
- `corrections.txt` (optional, verified by a human) can override a single field: `restaurantId|field|newValue|evidence|checkedAt|checkedBy`. Applied last, and logged in the quality report.
- Google data **never** overwrites local fields.

---

## 12. Stable restaurant ID and dataset refresh

`data/restaurant_id_registry.txt` (kept forever, never regenerated from scratch):
```
#schema=registry.v1
osmKey|restaurantId|status|firstSeen|lastSeen|aliasOf
node:1234567|R00001|ACTIVE|2026-11-29|2026-11-29|
way:7654321|R00002|ACTIVE|2026-11-29|2026-11-29|
node:999|R00003|RETIRED|2026-11-29|2026-12-02|R00001
```
Algorithm on every build:
1. Load the registry into an array sorted by `osmKey`.
2. For each validated candidate: binary search `osmKey`. Found → reuse the ID. Not found → try **re-identification** (same normalised name within 30 m of a registry record that has gone missing). Success → reuse that ID and add an alias. Otherwise `nextId++`.
3. Registry IDs not seen in this build → `MISSING_IN_SOURCE` (kept, hidden from search). They become `RETIRED` only after a human confirms.
4. Merged duplicates → the loser's key gets `aliasOf = winnerId`.
5. **An ID is never reused for a different outlet. Array position is never the ID.**

Refresh safety: write `restaurants.txt.tmp` → validate by re-reading it → rename the current file to `restaurants.txt.bak` → rename `.tmp` → `restaurants.txt` (`Files.move(..., ATOMIC_MOVE)` where supported). If any step fails, the old file stays. **Rollback** = copy `.bak` back.

---

## 13. Flexible destination zones

`data/destination_zones.txt`:
```
#schema=zones.v1
ZONE|Z_SS2|SS2|precedence=10|verified=false|source=manual trace from OSM map|checkedAt=
P|3.1201,101.6175
P|3.1250,101.6240
...
END
ZONE|Z_SEC17|Section 17|precedence=10|...
```
- Polygons are **hand-drawn simply** (6–12 points) from the OSM map/geojson.io, from verified area boundaries. Use `addr:suburb` as supporting evidence only.
- Assign: inside polygon(s) → choose the **lowest precedence number**. Equal precedence + overlap → `NEEDS_REVIEW`, assign the first one, and log it.
- No polygon contains the point → `Z99` ("Other / Unclassified Area"). **Never snap a point to the nearest zone.**
- Zone IDs are shared with **Member 4** (carpool destination). `Z99` is not a carpool destination.
- Candidate list (S2): SS2, Section 17, Bangsar, Bangsar South, Section 14, Taman Paramount, Mid Valley. Verify them after the first extraction. Keep only zones that actually contain eligible restaurants.

### 13.1 Phase 3d — how zones are produced (v1.6, A18)
- **Do not assume every boundary must be traced by hand.** Order of preference: (1) a verified OSM boundary polygon (administrative, place or named landuse) with a sensible name and size; (2) a verified named OSM landuse/place polygon; (3) a **project-defined dining zone**: a `CIRCLE` (centre = an OSM place node or landmark, radius about 400–800 m) or a simple 6–12 point polygon built from the real outlet cluster, labelled `basis=PROJECT_DEFINED` with its rationale. Project-defined zones are proposals until the owner approves them (`verified=false`).
- Keep only zones holding at least 15 outlets (`data/zone_settings.txt`); aim for 6–12 zones; `Z99` for everything else; never snap to the nearest zone.
- `zones.v2` row: `ZONE|id|name|precedence=n|type=POLYGON|CIRCLE|basis=OSM_BOUNDARY|OSM_LANDUSE|PROJECT_DEFINED|verified=false|source=...|checkedAt=...` then `P|lat,lon` rows or `CENTRE|lat,lon` + `RADIUS_M|n`, then `END`. `zones.v1` files still load.
- IDs are `Z_<SLUG>` and permanent once approved; display names may change. The destination list is shared with Member 4; `Z99` is not a carpool destination.
- Sources of zone data must be openly licensed (OSM is ODbL, attribution already shown); anything else needs owner approval.


### 13.2 Zone identity and the Member 4 bridge (A19) — PROPOSED, needs Member 4 agreement
- **Three fields:** `zoneId` (stable `Z_<SLUG>`, never renamed once approved; `Z99` = unassigned), `zoneName` (editable display label) and `carpoolAreaName` (the exact canonical name from Member 4's `AreaDirectory`, or empty). Empty means "no agreed carpool mapping"; it is not "closest area". `Z99` is always empty. The umbrella names `Petaling Jaya` and `Kuala Lumpur` are never used.
- **Member 4's 26 names** (audit of `origin/weibin` @ 2fa0305): SS2, SS3, SS15, SS21, Section 14, Section 17, PJ Old Town, Jaya One, Bangsar, Bangsar South, Mid Valley, Kerinchi, Pantai Dalam, Brickfields, KL Sentral, Damansara Uptown, Damansara Utama, TTDI, Bukit Bintang, Taman Paramount, Sea Park, Petaling Jaya, Kuala Lumpur, KLCC, Sri Hartamas, Mont Kiara. Copy once to `data/carpool_area_reference.txt` as a typo guard; Member 4's files are never edited.
- **File:** `zones.v2` adds `carpoolArea=` to the `ZONE` row and supports `RING|OUTER` / `RING|HOLE` blocks (inside = inside any outer ring and outside every hole); circles stay allowed; `zones.v1` still loads. Because production still holds only the v1 Z99 placeholder, the change is non-breaking.
- **Precedence:** OSM boundary, then OSM landuse, then project-defined; then smaller area; then `zoneId`. A point exactly on an edge counts as inside; `NEAR_EDGE` = within 50 m.
- **Why names are enough for the deadline:** Member 4 accepts any free-text destination (validated by character set only), so Member 1 can pass `carpoolAreaName` as `destinationArea` when it is non-empty. Unknown areas just get no neighbours and no fare estimate. Native `zoneId` support in Member 4 is a later improvement, not a pre-merge task.
- **Coverage honesty:** zones outside the 5 km union (for example KLCC, Bukit Bintang, SS15 by my rough straight-line estimate) cannot be created from our data; Phase 3d reports each Member 4 area as COVERED, THIN or NOT_COVERED.
- Detailed instructions: `docs/ilmucode/ILMUCODE_PHASE3D_V2.md`.

---

## 14. Multi-dimensional food classification

### 14.1 Category file `data/food_categories.txt` (schema v2 — IDs are permanent, labels may change)
```
#schema=food_categories.v2|columns=categoryId|fullLabel|shortLabel|type
C01|Malaysian & Local Favourites|Malaysian|PRIMARY
C02|Western Cuisine|Western|PRIMARY
C03|Fast Food & Quick Bites|Fast Food|PRIMARY
C04|Desserts & Sweet Treats|Desserts|PRIMARY
C05|International Cuisine|International|PRIMARY
C06|Cafés, Drinks & Ice Cream|Cafés & Drinks|PRIMARY
S_CAFE|Cafés|Cafés|SECONDARY
S_BAKERY|Bakeries|Bakeries|SECONDARY
S_FOODCOURT|Food courts|Food Courts|SECONDARY
S_LIGHT|Light meals|Light Meals|SECONDARY
S_OTHER|Other food|Other Food|SECONDARY
ALL|All Food|All Food|SECONDARY
```
The six primary categories are **non-exclusive browsing views**, not backend classes. One outlet may sit in several, and every other dimension (cuisine, dish type, meal purpose, establishment/service type, zone, price evidence, evidence status) is stored separately. The frontend must key on the **ID**, never the label. `ALL` always works, so an unclassified outlet is still found.

### 14.2 Controlled mapping `data/cuisine_mapping.txt` (schema v2; extend over time — "improvement without training")
```
#rawTag|cuisineLabel|categoryIds|mealTypes|dishTypes|ruleId        <- initial draft; final after the dry-run review
malaysian|Malaysian|C01|MAIN||M01
malay|Malay|C01|MAIN||M02
mamak|Mamak|C01|MAIN||M03
nyonya|Nyonya|C01|MAIN||M04
chinese|Chinese|C01|MAIN||M05          <- D3 Option B: browsing convention, label stays Chinese
indian|Indian|C01|MAIN||M06            <- D3 Option B
japanese|Japanese|C05|MAIN||M10
korean|Korean|C05|MAIN||M11
thai|Thai|C05|MAIN||M12
vietnamese|Vietnamese|C05|MAIN||M13
taiwanese|Taiwanese|C05|MAIN||M14
arab|Arab|C05|MAIN||M15
international|International|C05|MAIN||M16
western|Western|C02|MAIN||M20
italian|Italian|C02|MAIN||M21
french|French|C02|MAIN||M22
spanish|Spanish|C02|MAIN||M23
american|American|C02|MAIN||M24
steak_house|Steakhouse|C02|MAIN|STEAK|M25
burger|Burger|C02|MAIN|BURGER|M26    <- C02 ONLY; never C03 from the tag alone
pizza|Pizza|C02|MAIN|PIZZA|M27
sandwich|Sandwich||LIGHT|SANDWICH|M30  <- ambiguous: no category by default, listed in the dry-run report
chicken|Chicken||MAIN|CHICKEN|M31
noodle|Noodles||MAIN|NOODLES|M32
indonesian|Indonesian|||M40               <- review, not forced
seafood|Seafood||MAIN||M41                <- review
asian|Asian|||M42  and  regional|Regional|||M43   <- label only
coffee_shop|Coffee|C06|DRINK||M50
tea|Tea|C06|DRINK||M51
bubble_tea|Bubble tea|C06|DRINK||M52
juice|Juice|C06|DRINK||M53
ice_cream|Ice cream|C06;C04|DESSERT||M54   <- C04 overlap listed in the dry-run report
dessert|Dessert|C04|DESSERT||M60
cake|Cake|C04|DESSERT|CAKE|M61
bingsu|Bingsu|C04|DESSERT||M62
waffle|Waffle|C04|DESSERT||M63
sichuan|Sichuan|C05|MAIN||M70            <- example of a specific non-local tag that outranks generic `chinese`; use only if it appears in the data
north_indian|North Indian|C05|MAIN||M71   <- same idea for `indian`
```

### 14.3 Rules (applied in this order)
1. **Decode first.** Undo the `TxtCodec` escaping *before* splitting `cuisine` (the identified file shows values like `ice_cream\sbubble_tea`: read `TxtCodec` for the exact scheme, do not guess). Then split on `;`, trim, lower-case, map each value through `cuisine_mapping.txt`. Result evidence = `OSM_TAG_SUPPORTED`. Keep `rawCuisine`; count unmapped tags for the report.
2. `amenity=fast_food` → +C03, `establishmentType=QUICK_SERVICE`. A burger tag alone never gives C03. A verified quick-service brand/outlet may.
3. `amenity=cafe` → +C06 **and** +S_CAFE, `establishmentType=CAFE`. Do not assume meals, a specific drink, study facilities or prices; `mealTypes` gets DRINK only when coffee/tea evidence exists.
4. `amenity=ice_cream` or `shop=ice_cream` → +C06 (C04 overlap per the mapping row).
5. `shop=bakery|pastry` → +S_BAKERY (C04 only with dessert/cake evidence). `amenity=food_court` → +S_FOODCOURT.
6. **Generic Chinese/Indian** → C01 (M05/M06) with the original cuisine label. If a more specific or non-local value is present (M70/M71, or explicit international evidence), the stronger evidence decides the category; record the conflict in the report.
7. **Name keywords** (`data/name_keyword_mapping.txt`, rows `APPLY` or `REPORT_ONLY`): whole-word/phrase match on the normalized name. Result evidence = `NAME_INFERRED`. Allowed only to fill a dimension that has **no** stronger evidence; never overrides or contradicts a tag; never produces halal, vegetarian, allergen, price, rating, popularity or taste claims; keeps `ruleId:keyword` in `nameHints`. It does **not** set a global `NEEDS_REVIEW`; the outlet stays in All Food.
8. Nothing matched → `UNKNOWN`: no category, no label, still in All Food.
9. Factual tags only from tags (`diet:halal=yes` → `HALAL_TAGGED_OSM`, shown as "Tagged halal on OpenStreetMap — not a certification"; `diet:vegetarian=yes|only` → `VEGETARIAN_OPTIONS_OSM`).
10. `primaryCategoryId`: take the strongest evidence level present (`VERIFIED` > `OSM_TAG_SUPPORTED` > `NAME_INFERRED`); inside that level the first by priority C01, C05, C02, C03, C04, C06, then secondary. A `NAME_INFERRED`-only primary is allowed only when nothing stronger exists, and carries that evidence.
11. **Filters:** `NAME_INFERRED` counts as `UNKNOWN` for exact/strict cuisine and category filters (Section 16). It may appear only as a labelled *potential match* when alternatives are permitted and every hard rule passes.
12. **Card labels** (`CardLabelBuilder`, Section 15.3): up to 4–5 distinct labels in the order cuisine → distinctive dish → meal/product type → format; fewer when evidence is sparse; never padded. Name-based labels read "Likely … — not verified". "Sweet" is allowed only when a supported dessert/sweet item exists. Never infer spicy/sweet taste from Chinese or Indian alone. Subjective taste/popularity labels stay with Member 3.

---

## 15. Pricing, descriptions and factual labels

### 15.1 Bands [CONFIRMED]
P1 ≤10 · P2 >10–20 · P3 >20–35 · P4 >35–50 · P5 >50 · PX unknown.
`priceBandIds` = **every** band that overlaps `[min, max]` (e.g. RM8–RM15 → P1, P2).

### 15.2 Price evidence `data/menus.txt` (hand-verified, independent sources only)
```
#restaurantId|priceBasis|minRM|maxRM|sourceType|sourceRef|checkedAt|checkedBy
R00042|MEAL|12.90|18.90|OFFICIAL_MENU|https://example.com/menu|2026-11-30|JC
```
`sourceType` ∈ OFFICIAL_WEBSITE, OFFICIAL_MENU, OFFICIAL_SOCIAL, IN_PERSON_MENU, IN_PERSON_RECEIPT (conditions in §15.8), INDEPENDENT_WEBSITE, INDEPENDENT_MENU (A21 conditions). **`OSM_TAG` is not accepted in `menus.txt`** (research candidate only, §15.8). **Never** GOOGLE_PRICE_LEVEL. *(Superseded by A20; earlier text listed OSM_TAG as a source.)*

### 15.6 Phase 3e — collecting price evidence (v1.6, A18)
- **Never fabricate a price. Never convert Google `priceLevel` or "$$" into RM.** A row without `priceBasis`, min, max, source, checked date and checker is rejected and the outlet stays `PX`.
- Allowed sources: `OFFICIAL_WEBSITE`, `OFFICIAL_SOCIAL`, `OFFICIAL_MENU`, `IN_PERSON_MENU`, and (A20) `IN_PERSON_RECEIPT` under the §15.8 conditions, plus `INDEPENDENT_WEBSITE` and `INDEPENDENT_MENU` (A21 conditions). Delivery platforms, review sites, Google and user content remain excluded. Other independent sources are conditional under A21.
- Start with a deterministic sample of about 50 outlets (plus 20 reserves) spread across categories, origins and distances; expand later. Evidence collection is human-assisted: ILMUCode builds the sampler, the worksheet, the loader/validator and the band calculator; it does not guess or bypass blocks. Any automated fetch is limited to the official site URL from OSM, respects `robots.txt` and site terms, rate-limits itself, and stores only numbers, a short note and the URL (no copied menus or images).
- `menus.v2`: `restaurantId|priceBasis|minRM|maxRM|sourceType|sourceRef|checkedAt|checkedBy|evidenceScope(OUTLET/BRAND)|itemsSummary`. Rows older than 180 days are flagged `STALE`.
- Expect small coverage at first (dozens, not thousands); the UI must keep showing "price unknown" for `PX` outlets.

### 15.7 Phase 3e amendments (A19)
- **Sample:** 40 primary + 15 reserves (reserves substitute only when a primary outlet has no usable evidence; same stratum and distance band; swaps logged). Strata: local meals 10, Mamak 4, Western 5, fast food 5, international 6, desserts 3, beverages/cafés 7; at most 13 chain outlets, so at least two-thirds independents. Full design: `docs/PHASE3E_SAMPLE_DESIGN.md`.
- **Bases:** `MEAL`, `ITEM`, `DRINK` stay separate; an outlet may hold up to three rows; group sets and promotions are excluded from `MEAL`.
- **Scope:** `evidenceScope` = `OUTLET`, `BRAND` or `BRANCH_LIST`, plus an optional `scopeNote`. A brand row fans out to branches only on an exact OSM `brand`/`brand:wikidata` match (or an owner-approved alias) and only when the official page states the price applies to Malaysia or to the outlet.
- **Anchors:** 3–5 brands, chosen after an official-source probe (an official page showing RM prices with a stated scope). On 30 Nov only Secret Recipe's official promotion page showed a stated scope; Domino's said prices vary by store; ZUS's menu page showed no prices; others were not found. Fewer than 3 anchors is acceptable.
- **Effect of incomplete coverage:** PX outlets never satisfy an exact budget request; they appear only as labelled "price not verified" alternatives; the AI may not estimate prices. The dry run reports EXACT / PARTIAL / UNKNOWN counts for RM10, 15, 20 and 30.
- **Sample floor (A20):** the strata above govern. The 3e addendum's "at least 4 per primary category" floor is withdrawn because desserts has only 3 primaries; it may be kept as a report check, not a selection rule.

### 15.8 Price evidence source policy (A20, decided 30 Nov; amended by A21, 3 Dec)
| Source | `sourceType` | In `menus.txt`? |
|---|---|---|
| Official website, official menu or PDF | `OFFICIAL_WEBSITE`, `OFFICIAL_MENU` | Yes |
| Restaurant's own verified social page menu | `OFFICIAL_SOCIAL` | Yes |
| Menu independently collected on site (checker initials, date) | `IN_PERSON_MENU` | Yes |
| Reviewed independent page or menu | `INDEPENDENT_WEBSITE`, `INDEPENDENT_MENU` | Yes (A21 conditions) |
| In-person receipt | `IN_PERSON_RECEIPT` | Yes, only if **outlet, item, price and date** are all established; `OUTLET` scope only (never brand fan-out); store numbers, a short `itemsSummary` and `sourceRef` "on-site"; no receipt image, card digits or personal data |
| OSM price-like tags | `OSM_TAG` | **No.** Research candidates in `data/research/osm_price_candidates.csv`; the loader rejects the type until an independent source confirms the figure; outlet stays PX |
| Google `priceLevel`, delivery platforms, review sites, blogs, user content, aggregators | — | **Rejected.** Never fabricate or estimate a price. |
- Instructions: `docs/ilmucode/ILMUCODE_PHASE3E.md` plus `docs/ilmucode/ILMUCODE_PHASE3E_V2_ADDENDUM.md` (the addendum wins).

### 15.3 Description template (deterministic, no AI needed)
`"{EstablishmentLabel} serving {cuisines joined ' · '}" + (zone != Z99 ? " in {zoneName}" : "") + "."`
→ "Quick-service outlet serving Korean · Chicken in SS2."
No cuisine → "Food outlet listed on OpenStreetMap." Cards show **up to 4–5 focused labels** (Section 14.3 rule 12), fewer when evidence is sparse and never padded to reach five (a UI rule, not a storage limit). Name-inferred labels are marked "Likely — not verified".

### 15.4 Budget semantics — 🧑‍💻 **LEARNING TASK L1 (you write this, ~8 lines)**
`BudgetFilter.evaluate()` must return MATCH / FAIL / UNKNOWN. The framework gives two valid interpretations:
- **(a) "Something affordable exists":** MATCH if `minPriceRM ≤ budget`. It's lenient and shows more results, but a RM8–RM45 place "matches" RM10.
- **(b) "Guaranteed affordable":** MATCH if `maxPriceRM ≤ budget`. It's strict and honest, but almost nothing will match.
- Either way: `!priceKnown` → UNKNOWN (never MATCH). `minPriceRM > budget` → FAIL.
A common middle ground: (a) for MATCH, plus a warning label when `maxPriceRM > budget` ("some items above budget"). Write it, then record your choice in `TEAM_API_CONTRACT.md`.

### 15.5 Relaxation order — 🧑‍💻 **LEARNING TASK L2 (you decide, ~6 lines of constants)**
Only *soft*, user-permitted criteria, one step at a time, each step re-labelled. Suggested shape:
```java
// Order matters: earlier = relaxed first. Each entry = filter name + how far.
static final String[] RELAX_ORDER = { "RATING", "BUDGET", "ZONE" };
static final double RATING_STEP = 0.5;   // 4.0 → 3.5
static final double BUDGET_STEP_RM = 5;  // RM20 → RM25 (only if strictBudget=false)
// ZONE: specific zone → All Areas (still inside the 5 km union)
// Never relaxed: geography, campus, radius, strictBudget, cuisine (core intent)
```
Trade-off to think about: relaxing the rating first keeps the student's budget safe (students care about money), but rating data will be sparse at demo time, so that step may do nothing. Relaxing the zone first gives more results, but they may be further away.

---

#### A21 owner decision, 3 Dec 2026

1. A source is not rejected merely because it is unofficial. New `sourceType` values `INDEPENDENT_WEBSITE` and `INDEPENDENT_MENU` (a reliable third-party page or menu document, for example a mall, venue, publication or supplier page) are allowed for `menus.txt` / `price_items.txt` when ALL of these are recorded: (a) restaurant and physical branch identified (name plus address, phone or coordinates; permanent restaurantId); (b) menu readable and sufficiently current; (c) item names and prices unambiguous; (d) menuKind recorded as DINE_IN, TAKEAWAY, DELIVERY or UNKNOWN; (e) sourceUrl, evidenceDate and retrievedAt recorded in the capture record; (f) collection, storage and display permitted (robots, dated terms review, same approved-hosts file with `sourceClass=INDEPENDENT`); (g) the existing validation and owner batch approval are passed.
2. Freshness: six months from evidenceDate to capture is the preferred threshold. Older evidence is flagged STALE and needs stronger corroboration (a second independent or official source, or an in-person check) or explicit owner review. It is not rejected unconditionally.
3. Only DINE_IN prices that pass item 1 are eligible for item-level pricing and budget matching, on the same terms as primary sources. TAKEAWAY, DELIVERY, app-only, promotional "From" prices, and uncertain, outdated or unverified prices stay REFERENCE only: staged in collection_work, never in `price_items.txt`, never in strict budget matching or confirmed price bands.
4. A dish list without prices is kept as names only in a compatible representation (menu asset link or collection_work staging). Prices are never inferred.
5. Unchanged and still in force: Google (Maps, priceLevel, photos), Xiaohongshu, TikTok; Facebook/Instagram/TikTok/WhatsApp URLs are hints only and never scraped; Grab, Foodpanda, ShopeeFood, TripAdvisor, Burpple, Zomato, Time Out stay excluded as evidence because of provider terms; review text/user-generated content; brand-wide price uniformity still needs express evidence; Google/OSM attribution rules.
6. `verifiedBy` / `verifiedDate`, owner batch approval, protected-data rules and promotion safeguards are unchanged.
Additive compatibility: no data-file schema change. `sourceType` is a free string in the Java loader, so the new values pass through to the API; consumers must not assume the old five values.

## 16. Exact-match, partial-match, filtering and sorting

### 16.1 Criterion evaluation (tri-state)

| Filter | MATCH | FAIL | UNKNOWN |
|---|---|---|---|
| Cuisine | any `cuisines[]` whose evidence is **not** `NAME_INFERRED` equals a requested cuisine (case-insensitive) | has evidence-backed cuisines, none match | `cuisines` empty **or only `NAME_INFERRED`** (potential match only, never exact) |
| Category | `categoryIds` contains the requested ID with evidence not `NAME_INFERRED` (or the ID is `ALL`) | evidence-backed categories exist, no match | no categories **or only `NAME_INFERRED`** |
| Zone | `zoneId == requested` | different known zone | — (Z99 is a known value) |
| Budget | see L1 | see L1 | `!priceKnown` |
| Rating | `rating.available && value ≥ min` | available && value < min | not available |

### 16.2 Algorithm
```
search(criteria):
  validate(criteria)                         // throws InvalidPreferenceException
  filters = buildFilters(criteria)           // polymorphic RestaurantFilter[]
  exact[] , partial[] (with per-item failed[]/unknown[] names)
  for i in 0..restaurantCount-1:
     r = restaurants[i]
     if r.status != ACTIVE or r.verificationStatus == NEEDS_REVIEW: continue
     d = originDistance(r, criteria)          // GATE or ALL_ORIGINS
     if d > criteria.radiusKm + 1e-9: continue           // hard
     allMatch = true; hardFail = false
     for f in filters (rating filter LAST — see 16.4):
        s = f.evaluate(r, ctx)
        if s != MATCH:
            allMatch = false
            if f.isHard(): hardFail = true; break        // strictBudget etc.
            record s under f.getName()
     if hardFail: continue
     if allMatch: add exact  else: add partial
  sort exact by criteria.sortBy (RestaurantSorter.mergeSort)
  if exactCount < MIN_EXACT (3) and criteria.allowSoftRelaxation:
     for step in RELAX_ORDER:
        re-evaluate partial[] with relaxedCopy() of that filter
        items now all-MATCH → label CLOSE_MATCH, relaxedCriteria += "rating 4.0 → 3.5"
        stop when exact+close ≥ MIN_EXACT
  remaining partial → ALTERNATIVE (cap 20), sorted by (#failed asc, #unknown asc, distance)
  message = exact>0 ? null : (anyPartial ? "No exact match; showing closest options" : explainEmpty())
  return SearchResult (exact paged: page, pageSize ≤ 50)
```
`explainEmpty()` tells "no restaurant matched" apart from "data insufficient" (e.g. "Price is unknown for 93% of Japanese outlets near G02 — try turning off strict budget").

### 16.3 Sorting
Modes: `DISTANCE` (asc), `PRICE` (min price asc, known first), `RATING` (desc, available first), `NAME`. Tie-break: name (case-insensitive) → restaurantId. A stable **merge sort** written by hand (O(n log n)). Show the code snippet in the report §3.2.

### 16.4 Rating filter cost control
Run the cheap local filters first. Call `RatingProvider` only for restaurants that passed all other hard checks, and stop after `MAX_RATING_LOOKUPS` (default 30). The rest get UNKNOWN, and `ratingCoverageComplete=false`. Never fetch ratings for the whole dataset.

### 16.5 Worked example (fictional) — "Japanese, ≤ RM20, ≥ 4★"

| Outlet | Data | Result |
|---|---|---|
| A | Japanese, RM18 meal, 4.3 | **EXACT** |
| B | Japanese, RM18, 3.8 | CLOSE_MATCH after rating relaxed 4.0 → 3.5 (if allowed) |
| C | Japanese, price unknown, 4.5 | ALTERNATIVE, unknown: [budget]. Hidden if `strictBudget=true` |
| D | Japanese, RM15, 5.3 km from all origins | not in dataset at all |

---

## 17. Google Places integration and failure handling (Phase 7, 3 Dec)

> **V4 (5 Dec):** Google is Layer B in §0.9. The pilot client follows these rules: `restaurant_links.txt` stays `CANDIDATE` until a human confirms, and only Place IDs are stored.

**[UNVERIFIED] Nothing here has been tested. Re-read the official docs, pricing and SKU tiers before enabling.**

| Use | Endpoint | Field mask (minimal) | Trigger |
|---|---|---|---|
| Link a local restaurant to a Place ID | `POST https://places.googleapis.com/v1/places:searchText` | `places.id,places.displayName` | developer/user action, one restaurant at a time |
| Live details on the detail page | `GET https://places.googleapis.com/v1/places/{placeId}` | `id,businessStatus,currentOpeningHours,websiteUri,googleMapsUri` | user opens the detail page |
| Supplementary discovery | `POST .../places:searchNearby` | `places.id,places.displayName` | user-triggered only; results shown as "Google suggestion — not in verified list" |

Rules:
- Headers `X-Goog-Api-Key` (from server config, never committed) + `X-Goog-FieldMask` (field masks are required, and they decide billing).
- Text Search: `textQuery = name + " " + street`, `locationBias.circle` = OSM coords, radius 150 m. Accept a candidate only if the normalised names match closely → `restaurant_links.txt` with `linkStatus=CANDIDATE`. A human confirms → `CONFIRMED`.
- **Store only the Place ID**, which is exempt from Google's caching restrictions. Live fields are returned in the response DTO only: never written to TXT, never sent to the LLM, never logged.
- Don't use Google lat/lng for the campus/zone polygon tests. Google's policies specifically forbid using Places lat/lng as input to point-in-polygon analysis.
- If Member 1 shows Google data next to a map, it must be a Google map. Places content can't be used with a non-Google map. Tell Member 1.
- Ratings: Member 3 owns them. Share **one** `PlacesApiService` with M3 so the same Place isn't fetched twice.
- Failure: no key / 4xx / 5xx / timeout (5 s) → `APIServiceException` caught → `liveDetails: null, liveDetailsAvailable: false, liveDetailsMessage: "Live details unavailable"`. Local data is still returned with HTTP 200.

---

## 18. Food Discovery AI integration (Phase 8, P0 in S5)

Flow: student text → `FoodIntentService.buildPrompt()` → `AIHelper.ask(prompt)` (Member 4) → parse → **Java validation** → `SearchCriteria` → normal `search()` → deterministic explanation.

### 18.1 Prompt (fixed output format, easy to parse without JSON libraries)
```
You convert a UM student's food request into search fields.
Allowed cuisines: <list from cuisine_mapping.txt labels>
Allowed categoryIds: C01..C06, S_CAFE, S_BAKERY, S_FOODCOURT, S_LIGHT
Allowed zoneIds: <list>
Reply with EXACTLY these lines, use NONE if not stated, no other text:
CUISINES=<comma list or NONE>
CATEGORIES=<comma list or NONE>
MAX_BUDGET_RM=<number or NONE>
ZONE=<zoneId or NONE>
MIN_RATING=<number or NONE>
CLARIFY=<one short question if budget AND cuisine/category are both missing, else NONE>
Request: "<student text, max 300 chars, stripped of newlines>"
```
### 18.2 Validation
Parse `KEY=VALUE` lines. Drop unknown cuisines/categories/zones. Budget must be in 1–500, rating in 0–5. If nothing usable remains → `InvalidPreferenceException("AI could not understand; use manual filters")`.
If `CLARIFY` is present → return `{needsClarification:true, question}` and no search (max 2 rounds; Member 1 sends the follow-up).
**Never** ask the AI for restaurant facts, eligibility, ratings or rankings. Explanations come from Java templates ("Matches Japanese · within RM20 · 2.1 km from PJ Gate").
Failure (`AIServiceException` / timeout) → HTTP 200 `{aiAvailable:false, message:"AI unavailable — use the filters below"}`. Manual search is untouched.
Privacy: don't put precise location, user IDs or Google content in prompts.

---

## 19. REST API and shared team contracts [PROPOSED, freeze with the team]

All JSON lists are **arrays**. Errors: `{ "errorCode": "...", "field": "...", "message": "..." }`.

| Method | Path | Owner | Notes |
|---|---|---|---|
| POST | `/api/restaurants/search` | M2 | body = SearchCriteria |
| GET | `/api/restaurants/{id}` | M2 | local record + optional `liveDetails` |
| GET | `/api/restaurants?zoneId=&categoryId=&page=` | M2 | browse |
| GET | `/api/food-categories` | M2 | from food_categories.txt: `categoryId`, `fullLabel`, `shortLabel`, `type`. Member 1 keys on the ID and displays the labels from here |
| GET | `/api/destination-zones` | M2 | shared IDs with M4 |
| GET | `/api/origins` | M2 | originId, name, type, accessNote (enabled points only) |
| POST | `/api/origin/nearest-gate` | M2 | `{lat, lon, accuracyM}` → suggestion |
| POST | `/api/ai/interpret` (food intent) | M2 validates; M4 owns AIHelper | `{text}` (V2 §10; agree path with M4, whose carpool endpoint is `/api/ai/interpret-carpool`) |
| GET | `/api/restaurants/{id}/external-rating` | **M3** | M2 consumes via RatingProvider |
| GET/POST | `/api/restaurants/{id}/reviews` | **M3** | uses M2's restaurantId |
| GET | `/api/dataset/info` | M2 | dataset date, counts, geometryStatus, attribution |

**Search request**
```json
{ "originMode":"SELECTED", "originId":"G06", "radiusKm":5,
  "zoneId":null, "categoryIds":["C05"], "cuisines":["Japanese"],
  "maxBudgetRM":20, "strictBudget":false,
  "minRating":4.0, "ratingSource":"INTERNAL",
  "allowSoftRelaxation":true, "sortBy":"DISTANCE", "page":1, "pageSize":20 }
```
**Search response (synthetic)**
```json
{ "exactCount":1, "closeCount":1, "alternativeCount":1,
  "ratingCoverageComplete":false, "geometryStatus":"OSM_SUPPORTED",
  "message":null,
  "results":[
   {"restaurantId":"R00042","name":"Example Kitchen","zoneId":"Z_SS2","zoneName":"SS2",
    "distanceKm":4.2,"distanceBasis":"G06","categoryIds":["C05"],"categoryEvidence":["OSM_TAG_SUPPORTED"],"cuisines":["Japanese"],"cuisineEvidence":["OSM_TAG_SUPPORTED"],
    "cardLabels":[{"text":"Japanese","evidence":"OSM_TAG_SUPPORTED"}],
    "priceKnown":true,"minPriceRM":12.9,"maxPriceRM":18.9,"priceBandIds":["P2"],
    "description":"Restaurant serving Japanese in SS2.","factualTags":[],
    "label":"EXACT","relaxedCriteria":[],"failedCriteria":[],"unknownFields":[],
    "attribution":"© OpenStreetMap contributors"}],
  "attribution":"Restaurant data © OpenStreetMap contributors, ODbL" }
```
Status codes: 200 OK (including empty results) · 400 INVALID_PREFERENCE · 404 RESTAURANT_NOT_FOUND · 503 DATASET_UNAVAILABLE.
**Give Member 1 this JSON today** as mock data (`docs/mock/search_response.json`).


### 19.x Additive contract proposals (A19) — PROPOSED, not deployed
| Proposal | Detail | Needs agreement from |
|---|---|---|
| `GET /api/destination-zones` | `[{zoneId, zoneName, carpoolAreaName or null, restaurantCount}]`; never lists `Z99` as a carpool choice | Member 1, Member 4 |
| Restaurant DTO fields | `zoneId`, `zoneName`, `carpoolAreaName` (null when unmapped), plus the V5 evidence fields in §19 | Member 1 |
| Assistant uses Member 2 search | Member 4's assistant builds `SearchCriteria` and reads Member 2's results; it never filters restaurant files itself | Member 4 |
| Term translation | Use the narrowest existing facet (Sushi → dish `SUSHI`; Japanese → cuisine `Japanese`; Mamak → cuisine `Mamak`; Chinese → cuisine `Chinese`, not all of C01). `NAME_INFERRED` never satisfies exact or strict filters. Broader results are labelled alternatives. Halal is only YES with evidence | Member 4 |
| Empty coverage | A request outside the 5 km union returns 200 with an explanation ("outside current coverage"), never an invented restaurant | Member 1, Member 4 |
| AI helper | Member 2 calls only `AIHelper.ask(String)` and catches `AIServiceException`; signature to verify before Phase 8 | Member 4 |
| `TEAM_API_CONTRACT.md` | one line: "`carpoolAreaName` is optional; when absent ask the user for an area" | Team |

---

## 20. TXT formats and persistence strategy

General: UTF-8. The first line is `#schema=<name>.v<n>|generated=<ISO>|...`. Field separator `|`, list separator `;`. Escape `\|`, `\;`, `\\`, `\n` via `TxtCodec`. Empty field = unknown. Read with `BufferedReader`. Bad lines are skipped and counted (`DatasetException` per line, caught by the loader).

| File | Line format | Example |
|---|---|---|
| `restaurants.txt` | `restaurantId\|osmType\|osmId\|name\|altNames\|establishmentType\|brand\|lat\|lon\|coordBasis\|address\|zoneId\|categoryIds\|primaryCategoryId\|cuisines\|rawCuisine\|mealTypes\|dishTypes\|factualTags\|priceKnown\|minPriceRM\|maxPriceRM\|priceBasis\|priceBandIds\|priceSource\|priceCheckedAt\|openingHoursRaw\|website\|status\|verificationStatus\|collectedAt\|sourceUpdatedAt` | `R00001\|node\|1234567\|Restoran Contoh\|\|RESTAURANT\|\|3.1102000\|101.6403000\|NODE\|Jalan SS 2/24\|Z_SS2\|C01\|C01\|Malaysian;Mamak\|malaysian;mamak\|MAIN\|\|\|false\|\|\|\|PX\|\|\|Mo-Su 07:00-23:00\|\|ACTIVE\|AUTO\|2026-11-29\|` |
| `restaurant_id_registry.txt` | Section 12 | |
| `reference_points.txt` | `originId\|name\|lat\|lon\|type(MAIN_GATE/COLLEGE_ENTRANCE)\|role(BOUNDARY_AND_ORIGIN/ORIGIN_ONLY)\|radiusKm\|enabled\|source\|coordMethod(NODE/WAY_BBOX_CENTRE)\|status\|checkedAt\|accessNote` | `G06\|KK13 entrance\|3.1188943\|101.6389443\|COLLEGE_ENTRANCE\|BOUNDARY_AND_ORIGIN\|5\|true\|osm node/7241062109\|NODE\|OSM_SUPPORTED\|2026-11-29\|private; outbound one-way candidate` |
| `geo_settings.txt` | `key=value`: `onBoundaryM=1`, `reviewBufferM=15`, `centroidReviewM=60` | `reviewBufferM=15` |
| `manual_review_queue.txt` | generated each build: `osmKey\|name\|lat\|lon\|reason\|nearestCompound\|edgeDistanceM` | `node:123\|Kafe Contoh\|3.1201\|101.6466\|NEAR_COMPOUND_EDGE:17087779:7.4\|KK9\|7.4` |
| `boundary_review_decisions.txt` | human decisions, kept forever: `osmKey\|decision(INCLUDE/EXCLUDE)\|evidence\|checkedAt\|checkedBy` | `node:123\|INCLUDE\|shop faces Jalan 16/1, outside KK9 fence (street view)\|2026-11-30\|JC` |
| `campus_boundary.txt` | `POLYGON\|relation:<id>\|<name>\|<policy EXCLUDE_ALL/REVIEW_INSIDE>` / `RING\|OUTER or INNER\|<n>` / `P\|lat,lon` lines / `END` | `POLYGON\|relation:17087779\|KK9\|EXCLUDE_ALL` |
| `destination_zones.txt` | Section 13 | |
| `food_categories.txt`, `cuisine_mapping.txt`, `name_keyword_mapping.txt` | Section 14 (versioned schemas) | `name_keyword_mapping.txt`: `ruleId\|keyword\|dimension\|label\|categoryIds\|mealTypes\|dishTypes\|action(APPLY/REPORT_ONLY)` |
| `restaurants.txt` v2 (Phase 3c) | adds `categoryEvidence\|cuisineEvidence\|dishTypeEvidence\|mealTypeEvidence\|nameHints` (arrays aligned with their fields, `;`-separated) and bumps the schema version. Coordinate the DTO change with Member 1; `restaurantId` never changes | |
| `menus.txt` (v2) | Named minimum and maximum, range scope and evidence. See enrichment plan §14.3 and the file header for column order. | |
| `price_items.txt`, `price_profile.txt` (v1) | Dish variants in integer sen and outlet charge/completeness records. Enrichment plan §14.3. | |
| `dietary_evidence.txt` (v1) | Source, certificate fields, original tag and evidence status. Enrichment plan §7 and §13.4. | |
| `menu_assets.txt`, `storefront_photos.txt`, `restaurant_contacts.txt` (v1) | Outlet-keyed media permissions, menu page order, storefront checks and contact provenance. Enrichment plan §7 and §13.5. | |
| `restaurant_links.txt` | `restaurantId\|googlePlaceId\|linkStatus\|linkedAt` | `R00042\|ChIJ…\|CONFIRMED\|2026-12-03` |
| `corrections.txt` | Section 11.3 | |
| `dataset_metadata.txt` | `key=value` lines: generatedAt, osmBase, queryFile, rawFile, gateFileStatus, campusStatus, geometryStatus, schemaVersion, attribution | |
| `data_quality_report.txt` | `metric=value` lines (list below) | `raw_elements=…` |
| `rejected_restaurants.txt` | `osmType\|osmId\|name\|reason` | `way\|888\|Kafe Kolej\|INSIDE_OR_ON_CAMPUS` |
| `data/raw/overpass_*.txt` | raw Overpass output (tab-separated), untouched | |

**Quality report metrics:** compound status counts (`excluded`, `manual_review`, `accepted`) and **edge-distance bands for outside points: 0–5 m, 5–10 m, 10–15 m, 15–30 m, 30–60 m** (used to tune `reviewBufferM`), raw_elements, raw_nodes/ways/relations, missing_name, invalid_coordinates, inside_or_on_campus, out_of_range, needs_review_boundary, exact_osm_duplicates, auto_merged_duplicates, duplicate_candidates_flagged, final_active, classified (≥1 category), unclassified, per-category counts (overlap allowed, with denominator 2,248), evidence levels per dimension, name-inference counts, classification conflicts, price_known, per-zone counts (incl. Z99), top 20 unmapped cuisine tags, new_ids, reused_ids, missing_in_source. **Never** a precise user location.

**Attribution [CONFIRMED]:** "© OpenStreetMap contributors", with a link to https://www.openstreetmap.org/copyright, in the API response, the UI footer, `data/README.md` and the report. The derived database is ODbL. Note share-alike in `data/README.md`.

---

## 21. Copy-ready ILMUCode instructions (phases)

### 21.0 MASTER RULES — paste this at the start of EVERY ILMUCode session
```
You are implementing Member 2 (restaurant data + filtering) of "404 Food Not Found",
a WIX1002 FOP Hackathon project. Read docs/MEMBER2_IMPLEMENTATION_PLAN.md first.

HARD RULES (academic, non-negotiable):
1. Backend logic, validation, file I/O and exceptions in Java only. Existing Spring Boot structure.
2. NO Java Collections to store objects: no ArrayList, LinkedList, HashMap, HashSet, TreeMap,
   List/Map/Set.of, Arrays.asList, Collections.*, stream collectors, Files.readAllLines.
   Use plain arrays + a separate int counter. Grow arrays with System.arraycopy.
   Write sorting yourself (merge sort). DTOs returned by controllers use arrays.
3. Persist data only in UTF-8 .txt files under data/. Read with BufferedReader.
4. Use the custom exceptions in the plan; throw AND catch them meaningfully.
5. HTTP calls with HttpURLConnection. No new Maven dependencies without asking me.
6. Never commit secrets. API keys come from the existing server config file, gitignored.
7. Never invent restaurant data, prices, ratings, halal status or coordinates.
   Unknown stays unknown. Do not store Google content except Place IDs.
8. Do not implement reviews, photos, ratings retrieval, transport, carpool, chat, frontend.
9. The project targets Java 17 (pom java.version=17). Use only Java 17 features even though
   the machine runs JDK 27. No new pom dependencies.
10. Never hardcode the number of origins (7). Use ReferencePoint[] + pointCount from
   data/reference_points.txt; only enabled BOUNDARY_AND_ORIGIN points define the 5 km union.
11. Line endings: never stage or commit files you did not intentionally change
   (the repo shows CRLF-only "changes"). Stage files explicitly, never `git add .`.

OFFICIAL HACKATHON REQUIREMENTS (plan Section 0.6 — these override everything):
12. Javadoc comment on EVERY class and every public/key method (what it does, why).
    Key methods also get "Precondition:" and "Postcondition:" lines (lecture W6 style).
    Clear names, consistent 4-space indentation. Must compile and run in NetBeans/any IDE.
13. Demonstrate the WIX1002 W1–W10 topics visibly (plan Section 0.7): constants, casting,
    Scanner, if/switch, String equals/compareTo, while/do-while/for + sentinel, break/continue,
    static methods, PrintWriter + BufferedReader + File checks, encapsulation, constructors
    incl. a copy constructor, this, static variable, toString, equals, overloading, wrapper
    parsing. Extra Java features are allowed, but never use one to avoid a required topic
    (e.g. no streams instead of loops, no Files.readAllLines instead of BufferedReader) and
    never in a way that stores objects in a Collection. Prefer plain readable code.
14. Arrays + int counter also in tests. Searching/adding/deleting = explicit loops
    (delete = shift elements left, then count--).
15. Any HTTP call: java.net.HttpURLConnection only. Any JSON: build/parse with String
    methods (indexOf, substring) — no JSON library. Read API keys from config.txt only.
16. AI: never create another AI client. Call AIHelper.ask(String) (Member 4). Catch
    AIServiceException, show a clear fallback message, keep manual search working, and
    make sure every AI reply shown to a user is appended to data/ai_log.txt.
17. Every saved file is a .txt under data/ (generated reports included). Document each
    new file format in the plan Section 20 table.

WORKING RULES:
- Only edit files listed for the current phase. Ask before touching pom.xml,
  application.properties, FoodNotFoundApplication.java, CorsConfig, or other members' files.
- Small steps. After each phase show: files changed, the full diff, `mvn -q test` output,
  and the demo command output. List anything you could not do or verify.
- If sources conflict or something is missing, STOP and report it. Do not guess.
- Add short comments explaining WHY (a first-year student must understand the code).
```

---

### PHASE 0 — Repository inspection · ✅ DONE (29 Nov, see Section 2)
No ILMUCode run needed. Paste the **Repo facts** block below together with the master rules at the start of every session:
```
REPO FACTS (checked 29 Nov):
- backend/ Spring Boot 3.4.2, java.version 17, package com.foodnotfound, JUnit via spring-boot-starter-test.
  Build/test: cd backend && mvn -q test   (Maven 3.10.2 on PATH; no mvnw)
- Existing Restaurant.java uses `id` (keep id/getId(); value = stable restaurantId like R00001) and a
  single `cuisine` String (keep as display text). Do NOT edit Restaurant.java before Phase 3a.
- No exception package exists: create com.foodnotfound.exception.
- Do not touch scripts/collect_osm_restaurants.py, data/restaurants_osm_sample.csv or other members' files.
- File/class names follow Framework V3 + File Allocation p.6: ReferencePoint, GeographyUtils,
  DatasetImporter (util), OpenStreetMapService (api), reference_points.txt.
- git shows CRLF-only changes on all files: stage only files you created/changed on purpose.
```

### PHASE 1 — Geography foundation (7 origins + compounds) · **today, ~1.5 h**
- **Objective:** origin register, compound polygons and geo maths, with tests.
- **Human first (you, 5 min):** run the Section 9.5 query in overpass-turbo (4 relations) → *Export → GeoJSON* → save as `data/raw/um_compounds.geojson`. Check all four shapes appear.
- **Files to create:** `data/reference_points.txt`, `data/campus_boundary.txt` (generated), `model/ReferencePoint.java`, `model/CompoundBoundary.java`, `util/GeographyUtils.java`, `pipeline/CampusBoundaryImporter.java`, `service/ReferencePointService.java`, `exception/DatasetException.java`, tests `GeographyUtilsTest`, `ReferencePointServiceTest`, `CompoundBoundaryTest`.
- **Prompt (paste after master rules + repo facts):**
  ```
  PHASE 1 — Geography foundation (plan Sections 0.5, 10 and 20).

  1. Create data/reference_points.txt with EXACTLY this content (Framework V3 register):
  #schema=reference_points.v1|checkedAt=2026-11-29|source=Member 2 Framework V3
  originId|name|lat|lon|type|role|radiusKm|enabled|source|coordMethod|status|checkedAt|accessNote
  G01|KL Gate|3.118731|101.662779|MAIN_GATE|BOUNDARY_AND_ORIGIN|5|true|osm way/1215689958 (UM KL Gate)|WAY_BBOX_CENTRE|OSM_SUPPORTED|2026-11-29|unknown; verify
  G02|PJ Gate|3.115883|101.651250|MAIN_GATE|BOUNDARY_AND_ORIGIN|5|true|osm node/12677971680 (Petaling Jaya Gate)|NODE|OSM_SUPPORTED|2026-11-29|reported permissive
  G03|Jalan Elmu|3.1188131|101.6511739|MAIN_GATE|BOUNDARY_AND_ORIGIN|5|true|osm node/478454242|NODE|OSM_SUPPORTED|2026-11-29|OSM foot=no; bicycle=no
  G04|Section 16|3.1211717|101.6485602|MAIN_GATE|BOUNDARY_AND_ORIGIN|5|true|osm node/9510336360|NODE|OSM_SUPPORTED|2026-11-29|OSM Mo-Fr 06:00-23:59; verify
  G05|Damansara|3.135996|101.657700|MAIN_GATE|BOUNDARY_AND_ORIGIN|5|true|osm node/5382882088 (Damansara Gate)|NODE|OSM_SUPPORTED|2026-11-29|reported permissive
  G06|KK13 entrance|3.1188943|101.6389443|COLLEGE_ENTRANCE|BOUNDARY_AND_ORIGIN|5|true|osm node/7241062109|NODE|OSM_SUPPORTED|2026-11-29|private; outbound one-way candidate
  G07|KK9 entrance|3.1202122|101.6462188|COLLEGE_ENTRANCE|BOUNDARY_AND_ORIGIN|5|true|osm node/10157359277|NODE|OSM_SUPPORTED|2026-11-29|private; verify exact resident entrance

  2. Create (backend/src/main/java/com/foodnotfound/):
     model/ReferencePoint.java (all columns above; role and status as String constants or enums),
     util/GeographyUtils.java (haversineKm, insideRing, distanceToRingKm — plan 10.1/10.2),
     model/CompoundBoundary.java (one OSM relation: id, name, policy EXCLUDE_ALL|REVIEW_INSIDE,
       outer and inner rings stored as double[] lat/lon arrays + ring counters; contains(lat,lon),
       distanceToEdgeKm(lat,lon)),
     pipeline/CampusBoundaryImporter.java (main(): read data/raw/um_compounds.geojson, for each
       feature take its "id" (relation/NNN) and every Polygon/MultiPolygon ring by scanning brackets —
       no JSON library; write data/campus_boundary.txt in plan Section 20 format. Policy:
       relation/4046604 (UM), relation/14114109 (KK13), relation/17087779 (KK9) and
       relation/13327861 (UMMC/PPUM — entire compound, exclusion mask only) = EXCLUDE_ALL.
       Keep the policy column so other policies are possible later.
       Unknown relation id -> stop with DatasetException),
     service/ReferencePointService.java (load reference_points.txt into ReferencePoint[] + pointCount;
       getCoverageOrigins() = enabled && BOUNDARY_AND_ORIGIN; nearestOrigin(lat, lon, accuracyM)
       over ALL enabled points per plan 10.4 with uncertain/farFromCampus flags; NEVER log lat/lon),
     exception/DatasetException.java.
  3. Never hardcode 5 or 7 — always loop to pointCount.
  4. Tests (backend/src/test/java/com/foodnotfound/): GeographyUtilsTest, CompoundBoundaryTest,
     ReferencePointServiceTest:
     - haversine(3.0,101.0,4.0,101.0) ≈ 111.19 km (±0.05)
     - point 4.999 km north of G06 is within 5 km of a coverage origin; a point 5.001 km beyond the
       outermost origin in that direction is not (build points with lat + km/111.19)
     - square test polygon: centre inside, far point outside, point 10 m from edge -> near edge
     - polygon with an INNER ring: point in the hole is NOT inside
     - for EACH of the 4 real compounds (after the importer has run): a point inside -> excluded,
       a point exactly on an edge vertex -> excluded, a point ~30 m outside -> NOT excluded
       (pick the test points from campus_boundary.txt; document how each was chosen)
     - nearestOrigin on each point's own coordinates returns that point
     - loading a test file with 3 points works (proves no hardcoded count); disabled point ignored;
       ORIGIN_ONLY point used by nearestOrigin but not by getCoverageOrigins()
  5. Run: cd backend && mvn -q test. Then compile and run CampusBoundaryImporter and report:
     polygons found (expect 4), rings per polygon, points per ring, and for each origin G01–G07
     its distance (m) to the nearest EXCLUDE_ALL edge (entrances sit on compound edges, so most
     should be small; report any > 300 m as suspicious).
  Show the full diff, test output and importer output. Stop after Phase 1. Do not commit.
  ```
- **Definition of done:** tests green; `campus_boundary.txt` has 4 polygons, all `EXCLUDE_ALL`; each origin's edge distance looks plausible; you checked the diff contains only Phase 1 files.

### PHASE 2 — Real OSM extraction · **today, 1 h**
- **Objective:** real raw data on disk + raw counts. The Overpass union is generated from `getCoverageOrigins()` (7 today), never a fixed list.
- **Files:** `pipeline/OverpassQueryBuilder.java`, `api/OpenStreetMapService.java`, `exception/APIServiceException.java` (or reuse the shared one), `util/DatasetImporter.java` (with `--fetch-only`).
- **Input/Output:** coverage origins → query text → `data/raw/overpass_<ts>.txt`, `_query.txt`, and an `out count` JSON with the osm_base timestamp.
- **Algorithm:** Section 9.2–9.3 (POST, retries, atomic raw save).
- **Edge cases:** HTTP 429/504 → backoff. Empty body → APIServiceException. Partial download (no trailing newline / remark line containing "runtime error") → reject the file.
- **Demo command:** `mvn -q compile && java -cp target/classes com.foodnotfound.util.DatasetImporter --fetch-only` (adjust to the repo).
- **Expected:** a TSV with a header row; the console prints raw counts by type. **If blocked → manual overpass-turbo export (9.4).**
- **DoD:** raw file + query committed (the raw file is ODbL data, which is fine). Raw count written in your notes. **V2 asks for incremental coverage:** also report how many unique elements would be lost if G06/G07 were disabled (run the count query twice: 5 main gates vs all 7). **Optional (A14):** also run the query once with the Overpass area subtraction and report how many elements it drops; Phase 3a must confirm each dropped element is also rejected by the Java polygon test before the option may be switched on.

### PHASE 3a — Parse, validate, eligibility, export · **today, 1.5 h**
- **Files:** `pipeline/OsmCandidate.java`, `pipeline/OsmCsvParser.java`, `pipeline/QualityReport.java`, `util/TxtCodec.java`, `io/RestaurantFileManager.java` (write side), `model/Restaurant.java` (fields per Section 8 — **coordinate the names with the team**), DatasetImporter `--from-raw <file>`.
- **Algorithm:** parse TSV (`split("\t",-1)`, column positions taken from the header) → validate name + coords → eligibility (10.3) → *temporary* sequential IDs (replaced in 3b) → write `restaurants.txt`, `rejected_restaurants.txt`, `data_quality_report.txt`, `dataset_metadata.txt` atomically.
- **Edge cases:** names with `|` or newlines (escape); way rows without lat → reject `INVALID_COORDINATES`; `name` empty but `name:en` present → use it; non-UTF-8 chars.
- **Tests:** `TxtCodecTest` (round trip of `a|b;c\d`), `OsmCsvParserTest` (fixture with fictional rows: node, way, missing name, 6 km from every origin → correct reasons), and **`GeoStatusTest` (A16, all with real compound geometry):**

  | Test point | Expected |
  |---|---|
  | inside UM main campus | EXCLUDED (UM) |
  | exactly on a KK9 boundary vertex | EXCLUDED (on boundary) |
  | 5 m outside KK9 | MANUAL_REVIEW |
  | 14.9 m outside a compound | MANUAL_REVIEW |
  | 15.1 m outside a compound | ACCEPTED |
  | inside the UMMC hole (UM land) | EXCLUDED (via UM, proves all compounds are checked) |
  | inside UMMC | EXCLUDED (UMMC) |
  | way centre 40 m outside an edge | MANUAL_REVIEW (approx. centre) |
  | > 15 m from every compound, < 5 km from an origin | ACCEPTED |
  | a `boundary_review_decisions.txt` INCLUDE for a MANUAL_REVIEW record | ACCEPTED on rebuild |
  | change `reviewBufferM` to 10 in geo_settings.txt | the 14.9 m point becomes ACCEPTED (proves no hardcoded 15) |
- **Before choosing the final buffer:** read the edge-distance bands in `data_quality_report.txt` and look at the 0–15 m records in `manual_review_queue.txt` on the map. If the queue is small (e.g. < 30), review them by hand; if most are obviously outside, lower `reviewBufferM`.
- **DoD:** the real run produces the files; the report counts add up (raw = valid + rejected + duplicates).

### PHASE 3b — Dedup + stable IDs · **30 Nov**
- **Files:** `pipeline/Deduplicator.java`, `pipeline/RestaurantIdRegistry.java`, `util/TextNormalizer.java`, `util/RestaurantSorter.java` (hand-written merge sort with `compare(a, b, sortBy)`; no generics, no Comparator — rule 13).
- **Algorithm:** Sections 11 + 12.
- **Tests:** (1) the same osmKey twice → 1 record; (2) "Restoran Ali" node + "Ali Restaurant" way 10 m apart → auto-merge; (3) same brand 400 m apart → 2 records; (4) **run the build twice → identical IDs**; (5) remove one record from the fixture, rebuild → it becomes MISSING_IN_SOURCE and the other IDs are unchanged; (6) add a new record → next ID, old IDs unchanged.
- **DoD:** test 4–6 pass; `restaurant_id_registry.txt` committed.

### PHASE 3c — Evidence-aware classification, zones, price evidence · **30 Nov** (V5 / A17)
- **Instruction file:** `docs/ilmucode/ILMUCODE_PHASE3C.md` (paste it after MASTER_RULES).
- **Stage 2 approved 30 Nov (A19).** Paste `docs/ilmucode/ILMUCODE_PHASE3C_STAGE2.md` after MASTER_RULES. Status: **executed and accepted 30 Nov (commit `4bee1d5`)**; production results, test evidence and dataset statistics are recorded in `docs/ilmucode/HANDOVER.md` (volatile numbers belong there, not in this plan). The 37-field `restaurants.v2` schema is retained; empty `dishTypeEvidence` / `mealTypeEvidence` mean UNKNOWN until R3.
- **R3 (A20, proposal):** `docs/PHASE3C_R3_REFINEMENT_PROPOSAL.md`. Permanent IDs never change; a brand or name never creates C03 (Secret Recipe's C03 today comes only from its OSM `amenity=fast_food` tag); dry run, owner review and `APPROVE R3 PRODUCTION` come first. **Known issue KI-1** (5 malformed `cuisine_mapping.txt` rows leaked rule IDs into `dishTypes` and card labels for 55 dry-run outlets) was fixed before Stage 2 (commit `8363280`). R3 also fills the dish/meal evidence columns.
- **Stage 1 = DRY RUN (mandatory gate).** Classify the existing `candidates_identified.txt` and write **only** to `data/dryrun/`. No change to `candidates_identified.txt`, `restaurant_id_registry.txt`, `geo_settings.txt`, `dedup_settings.txt` or any production output. Report: category distribution (overlap allowed, denominator 2,248), evidence levels, overlaps, ambiguous keywords, conflicts, unknown cuisines, top unmapped tags, zones (incl. Z99) and price coverage. **Member 2 reviews before Stage 2.**
- **Stage 2 (only after the written approval "APPROVE 3c PRODUCTION"):** write production classification output with the schema bump and the quality-report additions.
- **Files:** `data/food_categories.txt`, `data/cuisine_mapping.txt`, `data/name_keyword_mapping.txt`, `data/destination_zones.txt` (header-only until traced), `data/menus.txt` (header-only until verified rows exist), `pipeline/RestaurantClassifier.java`, `pipeline/ZoneAssigner.java`, `pipeline/CardLabelBuilder.java`, `model/FoodCategory.java`, `model/DestinationZone.java`.
- **Algorithm:** Sections 13–15 (rules in 14.3).
- **Tests:** `cuisine=japanese;noodle` → Japanese + Noodles, C05 (`OSM_TAG_SUPPORTED`); `amenity=cafe` → C06 + S_CAFE; `burger` alone → C02 only; `burger` + `amenity=fast_food` → C02 + C03; generic `chinese`/`indian` → C01 with label unchanged; `sichuan` beats generic `chinese`; dessert/cake → C04; bakery only → S_BAKERY; name "…Sushi…" with no tag → `NAME_INFERRED`; explicit `japanese` tag → `OSM_TAG_SUPPORTED`; name hint never overrides a tag; no halal/price/taste from a name; an escaped multi-value tag decodes correctly; cards show ≤5 labels and never padded; `NAME_INFERRED` = UNKNOWN in the exact filter; a point in two overlapping zones → lower precedence wins; a point in no zone → Z99; a menus row RM8–15 → P1;P2; no menu → PX, priceKnown=false; IDs unchanged after classification.
- **DoD:** dry-run report reviewed and approved; then the quality report shows per-category, per-zone, evidence-level, price_known and top unmapped tags.

### PHASE 3d — Destination Zone Enrichment · **after 3c R2** (A18)
- **Instruction file:** `docs/ilmucode/ILMUCODE_PHASE3D_V2.md` (A19; supersedes `ILMUCODE_PHASE3D.md` once the owner approves it). Stage 1 = distribution analysis, OSM boundary investigation, zone proposal, assignments and a GeoJSON for review, all under `data/dryrun/`. Stage 2 only after `APPROVE 3d PRODUCTION`.
- **DoD:** owner-approved zones, zone assignment for every outlet (or `Z99`), zone ID list agreed with Member 4, tests green, protected files unchanged.

### PHASE 3e — Menu and Price Evidence Enrichment · **parallel, after 3c R2** (A18)
- **Instruction file:** `docs/ilmucode/ILMUCODE_PHASE3E.md` plus `docs/ilmucode/ILMUCODE_PHASE3E_V2_ADDENDUM.md` (A19; the addendum wins on conflict). Stage 1 = sampler, worksheet, loader/validator, price-band dry run. Stage 2 only after `APPROVE 3e PRODUCTION`.
- **DoD:** validated rows for the approved sample with source and date, everything else `PX`, tests green, protected files unchanged. Phases 4–6 do not wait for 3d/3e: until they finish, zones are `Z99` and prices `PX`, and the search engine handles both as unknown.

### PHASE 4 — Backend load + basic search endpoint · **today if possible, else 30 Nov AM** ← checkpoint slice
- **Files:** `console/RestaurantConsole.java` (**mandatory Scanner menu, H3** — `run(Scanner in)`: 1) list/search by cuisine + origin, 2) view by ID, 3) nearest origin from typed lat/lon, 0) back; invalid input re-prompts, never crashes), `service/RestaurantManager.java`, `io/RestaurantFileManager.java` (read side + `.bak` fallback), `controller/RestaurantController.java`, `model/SearchCriteria.java`, `model/RestaurantMatch.java`, `model/SearchResult.java`, `exception/RestaurantNotFoundException.java`, `exception/InvalidPreferenceException.java`, `docs/mock/search_response.json`.
- **Behaviour:** load at startup (`@PostConstruct` or constructor), compute `distanceByOriginKm` at load, sorted ID index for `getById`. V1 search = cuisine/category/zone exact + radius + sort by distance (filters arrive in Phase 5). `GET /api/restaurants/{id}`, `GET /api/dataset/info`, `GET /api/food-categories`, `GET /api/destination-zones`.
- **Data path:** read `app.data-dir` from `application.properties` (ask first — shared file), default `../data`.
- **Tests:** `RestaurantManagerTest` (load the fixture → count; getById hit/miss → exception; corrupt line skipped and counted). `curl` demos:
  ```
  curl -s localhost:8080/api/dataset/info
  curl -s -X POST localhost:8080/api/restaurants/search -H "Content-Type: application/json" \
       -d '{"originMode":"ALL_ORIGINS","radiusKm":5,"cuisines":["Japanese"],"sortBy":"DISTANCE"}'
  curl -s localhost:8080/api/restaurants/R99999   # expect 404 JSON
  ```
- **DoD:** real data searched through HTTP; restarting the app gives the same results (TXT reload).
- **A19 sequencing:** Phase 4 starts as soon as Stage 2 is reviewed. It reads zone and price columns as they are (Z99 / PX count as UNKNOWN, never as a match). Phases 3d/3e later change **data only** (re-export of those columns), so Phase 4 needs no code change. One writing agent at a time; zone and price research (map checks, official-source probe, worksheets) is human or Claude work outside repo code and data.

### PHASE 5 — Full search engine · **1–2 Dec**
- **Files:** `search/RestaurantFilter.java` (abstract) + 5 subclasses, `search/SearchContext.java`, `search/RatingProvider.java` (**abstract class**), `search/NoRatingProvider.java`, `model/MatchStatus.java`, `model/ResultLabel.java`, `service/RecommendationManager.java`; extend `console/RestaurantConsole.java` with the full search options.
- **Algorithm:** Section 16 + L1/L2 (**you write `BudgetFilter.evaluate` and `RELAX_ORDER`; ILMUCode leaves TODOs there**).
- **Console (extends the Phase 4 menu):** search asks origin/all, cuisine, category, budget, strict?, sort. Invalid input → catches `InvalidPreferenceException` and re-prompts. Uses the **shared Scanner passed in** — never `new Scanner(System.in)` inside Member 2 classes (two Scanners on System.in break input).
- **Tests (each a JUnit test with a fictional fixture of ~12 restaurants):** the 16.5 table rows A–D; strictBudget hides C; unknown never counts as exact; relaxation labels CLOSE_MATCH with its text; hard radius never relaxed; sort ties broken by name then ID; pagination; empty result message distinguishes "no match" from "data insufficient".
- **DoD:** all tests green; console demo works; the report snippet for merge sort + polymorphism ready.

### PHASE 6 — Location-aware search · **2 Dec**
- **Files:** `controller/OriginController.java`, `GET /api/origins`.
- **Tests:** denied location → the frontend sends nothing, and search with ALL_ORIGINS works; accuracy 500 m → uncertain; a point between G03 and G04 → near-tie → uncertain; KK13 resident location → G06 suggested; a point 10 km away → farFromCampus; invalid lat (95) → 400. Confirm that no log line contains coordinates (grep the logs).
- **With Member 1, on a real phone:** browser geolocation only works in a secure context (HTTPS, or `localhost` during development). Test allow, deny, and a weak indoor signal. A phone opening `http://<laptop-ip>:8080` is **not** a secure context, so use an HTTPS tunnel or deployed HTTPS for that test.
- **DoD:** Member 1 can call it; behaviour table S2 §03 satisfied.

### PHASE 7 — Google Places (selective) · **3 Dec, only if key + billing ready**
- **Files:** `api/PlacesApiService.java` (agree with M3 first; `HttpURLConnection`, JSON via `indexOf`/`substring`, key from `config.txt` — H7/H8), `pipeline/PlaceLinker.java` (developer tool), `restaurant_links.txt`, `model/LivePlaceDetails.java`.
- **Algorithm/rules:** Section 17.
- **Tests:** a mocked HTTP layer (pass a fake response string) for: success, 403, timeout, malformed body → detail endpoint still returns 200 with local data.
- **DoD:** no Google field in any TXT except Place IDs (grep); key not in git (`git grep -i "AIza"` returns nothing).

### PHASE 8 — Food Discovery AI · **3 Dec, needs M4's AIHelper**
- **Files:** `service/FoodIntentService.java`, endpoint `POST /api/ai/interpret` (food intent; agree with M4), plus a console menu option "Describe what you want to eat". Calls **only** `AIHelper.ask(String)` (H7). Catches `AIServiceException` → *"AI is unavailable right now — use the manual filters"* and the manual search keeps working (H9). Every AI reply shown is appended to `data/ai_log.txt` (H10) unless AIHelper already does it — confirm with M4; no secrets, no precise location.
- **Tests:** feed fixed fake AI replies (no network) via a small `AIHelper` test double / subclass: valid → criteria; unknown cuisine dropped; budget "abc" → ignored; empty → InvalidPreferenceException; CLARIFY → needsClarification; AIHelper throws → aiAvailable=false and manual search still works.
- **DoD:** P0 AI acceptance in S5 §5: real input → validated structured data → correct Java results → fallback works.

### PHASE 9 — Integration, tests, documentation · **4 Dec + 5–7 Dec**
- Merge `feature/restaurant` → `main` via PR (after Codex review). Run the full journey with Member 1.
- Produce: the final UML from the code, the class description table, the data-file table (report §2.4), array/merge-sort snippets (§3.1–3.2), the exception table (§3.3), screenshots (search, partial match labels, error JSON, `data_quality_report.txt`, restart reload), and a demo clip script.
- **DoD:** report checklist rows 1, 3–6 have Member 2 evidence.

---

## 22. Review, testing and acceptance

### 22.1 Measurable acceptance criteria (Member 2)

| # | Criterion | How to check |
|---|---|---|
| A1 | No restaurant > 5.000 km from all coverage origins | test + a scan over restaurants.txt |
| A2 | No restaurant inside/on the campus polygon | test + scan |
| A3 | IDs stable across two builds | Phase 3b test 4 |
| A4 | Unknown price/rating is never EXACT | Phase 5 tests |
| A5 | Hard constraints never relaxed | Phase 5 tests |
| A6 | Search on ~thousands of records < 300 ms | log timing in the console demo |
| A7 | App restart reloads the same data | restart + same curl output |
| A12 | Course rules (H1, H6) | `grep -rnE -- "->|::|\\bvar\\b|\\brecord\\b|stream\\(" backend/src` → no M2 hits; every M2 class has a Javadoc header |
| A13 | AI fallback + log (H9, H10) | unplug internet / blank key → clear message, manual search works; `ai_log.txt` gains one line per shown reply |
| A8 | Zero Collections for storage | `grep -rnE "ArrayList|HashMap|LinkedList|HashSet|List<|Map<|Set<|readAllLines|Arrays\.asList" backend/src/main/java` → no M2 hits |
| A9 | No secrets / user coords in git or logs | `git grep`, log grep |
| A10 | API/AI failure never breaks manual search | Phase 7/8 tests |
| A11 | Attribution visible | response JSON + UI |

### 22.2 Codex / ChatGPT review prompt (paste with the diff)
```
Review this diff for Member 2 of a WIX1002 Java project. Report findings as HIGH/MEDIUM/LOW
with file:line and a concrete fix. Check specifically:
1. Any Java Collections used to store objects (ArrayList, HashMap, List<>, streams collect,
   Files.readAllLines, Arrays.asList) — HIGH.
2. Array counter bugs: off-by-one, not incrementing, not growing, reading past count.
3. Unknown values treated as matches/zero; hard constraints (5 km, campus, strict budget) relaxed.
4. restaurantId depending on array position or changing between builds.
5. Haversine/point-in-polygon math errors, degrees vs radians, lat/lon swapped.
6. Exceptions swallowed silently; custom exceptions not thrown/caught meaningfully.
7. TXT escaping (| ; \ newline), partial writes, missing .bak fallback.
8. Secrets, Google content (other than Place IDs) or user coordinates written to files/logs/AI prompts.
9. Code a first-year student could not explain; missing comments on algorithms.
Do NOT rewrite the feature. Do not suggest new libraries.
```

### 22.3 Claude debugging prompt
```
I'm Member 2 (Food Discovery Engine) of 404 Food Not Found. Plan: docs/MEMBER2_IMPLEMENTATION_PLAN.md
Phase: <n>. Expected behaviour: <...>. Actual: <...>.
Command run: <...>  Full error/stack trace: <...>
Relevant files (full content): <...>
ILMUCode already tried: <...>
Explain the root cause first, then the smallest fix. Keep arrays-only/TXT/Java rules.
```

---

## 23. Roadmap, MVP and deadline risks

### 23.1 Smallest feasible end-to-end slice (aim: tonight 29 Nov)
Phase 0 ✅ → 1 (7 origins + 4 compound polygons) → 2 → 3a → 4.
**What to show at the checkpoint:** the raw count, `data_quality_report.txt`, the rejected-for-campus/out-of-range counts, one curl search sorted by distance, and a restart reload. **Say honestly:** dedupe-by-name, IDs registry, zones, price, AI and Places are scheduled for 30 Nov–3 Dec.

### 23.2 File-by-file roadmap

| Date | Phase | Files | Evidence for report |
|---|---|---|---|
| 29 Nov | 0, 1, 2, 3a, 4 | M2_REPO_ASSESSMENT, Gate, GeographyUtils, ReferencePointService, CampusBoundaryImporter, OverpassQueryBuilder, OpenStreetMapService, OsmCsvParser, QualityReport, TxtCodec, RestaurantFileManager, Restaurant, RestaurantManager, RestaurantController, DTOs, 3 exceptions | raw count screenshot, quality report |
| 30 Nov | 3b, 3c | Deduplicator, RestaurantIdRegistry, TextNormalizer, RestaurantSorter, Classifier, ZoneAssigner, data/*.txt | ID stability test output |
| 1–2 Dec | 5, 6 | filter hierarchy, RecommendationManager, RestaurantConsole, OriginController | partial/close match screenshots, console |
| 2 Dec | — | 20–40 verified menu prices in menus.txt (human work) | price evidence table |
| 3 Dec | 7, 8 | PlacesApiService (shared), PlaceLinker, FoodIntentService | AI in/out example, fallback screenshot |
| 4 Dec | 9 | PR to main, integration fixes | full journey run |
| 5–7 Dec | 9 | report sections, UML, tests | — |
| 8 Dec | — | demo clip (search → partial → exception → reload) | video |
| 10 Dec | — | final data check, attribution, no secrets | — |

### 23.3 Priorities
- **MVP (must):** OSM dataset, 5 km + campus rules, stable IDs, classification, TXT load, exact/partial/relaxed search with explanations, sorting, nearest gate, custom exceptions, console, attribution.
- **Should:** zones, verified prices for the demo set, Food Discovery AI with fallback.
- **Could:** Places link + live details, food-court/stall linking, `corrections.txt`, fuzzy name matching.
- **Won't (V1):** auto refresh schedule, 10 km mode, reviews/photos/ratings retrieval, review-derived labels, feedback chatbot (unless assigned).


### 23.4 Revised sequence (A19, 30 Nov) — DECIDED
| Step | When | Work | Writer | Gate |
|---|---|---|---|---|
| 0 | 30 Nov | Phase 3c Stage 2 export; Claude reviews; owner commits | ILMUCode | R2 approved ✔ |
| 1 | 30 Nov–1 Dec | Phase 4 loader, basic search, Scanner console | ILMUCode | step 0 reviewed |
| 1∥ | during 1 | Zone map checks; official-source probe for price anchors; price worksheet | owner / Claude (no repo code or data writes) | — |
| 2 | after 1 | Phase 3d dry run → owner map review → `APPROVE 3d PRODUCTION` → re-export zone column | ILMUCode | step 1 |
| 3 | 1–2 Dec | Phase 5 search engine (owner writes L1/L2) | ILMUCode | step 1 |
| 3∥ | 1–3 Dec | Phase 3e sample, loader, bands → `APPROVE 3e PRODUCTION` | ILMUCode | steps 1–2 |
| 4 | 2 Dec | R3 mapping round (mexican, turkish, cantonese/hakka/dim sum, safe name keywords, 2 keyword conflicts, Secret Recipe/C03 question) | ILMUCode | dry run first |
| 5 | 2 Dec | Phase 6 location-aware search | ILMUCode | step 3 |
| 6 | 3 Dec | Phase 7 Places (key permitting); Phase 8 Food AI (verify `AIHelper` first) | ILMUCode | Member 4 |
| 7 | 4 Dec | Phase 9 merge, Codex review, journey with Member 1 | ILMUCode + owner | all |
Scope rule: if time runs short, drop R3 before Phase 5, and keep 3e at the sample.

---

## 24. Git branch and integration workflow

```
git checkout main && git pull origin main
git checkout -b feature/restaurant        # first time; later: git checkout feature/restaurant
git merge main                            # bring teammates' changes in daily
# ... ILMUCode works one phase ...
git add backend/src/main/java/com/foodnotfound/... data/... docs/...
git commit -m "M2-P3a: parse, validate, eligibility, export restaurants.txt"
git push origin feature/restaurant
# Open a PR into main → Codex review → teammate approval → merge
```
- Commit **per phase**. Never `git add .` blindly (it catches `config.txt` and IDE files). Check `git status` first.
- Shared files (`pom.xml`, `application.properties`, `TEAM_API_CONTRACT.md`) change in a **separate small PR**, announced in the group chat.
- Before 4 Dec: at least 2 merges into main (30 Nov: dataset + basic search; 3 Dec: full search).

---

## 25. Messages to send the team today

1. **Contract:** "Here's the M2 search request/response JSON (Section 19) + mock file. Please confirm the field names by tonight."
2. **Member 3:** "Ratings: can you implement `RatingProvider.getRating(restaurantId, source)` returning value/count/available/retrievedAt? Can we share one PlacesApiService?"
3. **Member 4:** "Zone IDs (Z_SS2, Z_SEC17 …, Z99) shared with carpool? `AIHelper.ask(String)` signature and ETA?"
4. **Member 1:** "Nearest-gate endpoint takes lat/lon/accuracy once, so don't store it. Google data must not be shown on a non-Google map. Attribution footer needed."
5. **Leader → lecturer:** "Is Spring Boot's built-in JSON (Jackson) OK? Is HttpURLConnection required? Is a Scanner console required alongside the web GUI? Can a Python helper script exist if Java does the real processing?"
6. **Docs:** update 10 km → seven-origin 5 km union, and the rating ownership (M3) in TEAM_API_CONTRACT.md / TEAM_TASK_ALLOCATION.md / PROVIDER_AND_PRIVACY_RULES.md (separate small PR).
7. **Whole team (FYI, Framework V3):** "Member 2 V1 uses 7 origins (5 main gates + KK13 + KK9 entrances), 5 km each, all traced to OSM objects. UM, KK13, KK9 and the entire UMMC/PPUM compound are hard exclusions — no dining outlet inside or on them enters the dataset. UMMC is not an origin. Search uses `originMode` SELECTED/ALL_ORIGINS + `originId`. External ratings = Member 3; I only read the rating provider class."
8. **Leader + Member 4 (official requirement H8–H10, urgent):** "The brief says the AI key must be read from **`config.txt`**. Our `.gitignore` only ignores `config.properties`, so please add `config.txt` and create `config.example.txt` with placeholders. AIHelper must use `HttpURLConnection`, parse JSON with `indexOf`/`substring`, throw `AIServiceException`, and every shown reply must go to `ai_log.txt` — will AIHelper write the log, or should each caller?"
9. **Whole team (requirement H3):** "We need ONE Scanner text menu for the whole app. I'll provide `RestaurantConsole.run(Scanner in)`; whoever owns the main menu calls it with the shared Scanner."
