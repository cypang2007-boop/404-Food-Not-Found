# HANDOVER — Member 2 Food Discovery Engine

**Purpose:** the one place for *changing* facts: execution status, test counts, dataset statistics, known issues. Stable rules live in `AGENTS.md` and the framework; approvals live in `docs/MEMBER2_IMPLEMENTATION_PLAN.md` §0.8.
**Last updated:** 30 Nov 2026, after the 17:39 MYT owner instruction (Stage 2 accepted; Phase 4 authorised). **Update after every run.** Status words: *Reported* = stated by ILMUCode, not re-run by Claude; *Read* = Claude opened the file.
**Branch:** `feature/restaurant`. Commits so far (oldest first): `039a529` docs v1.7 · `488d21e` docs v1.8 / V6.1 / R3 proposal / this file · `8363280` Phase 3c R2 · `4bee1d5` Phase 3c Stage 2 (HEAD when this was written). Nothing in this file is committed until the owner commits it. None of these commits is pushed yet.

## Mall integration with the latest restaurant-integration

- Updated the local branch to GitHub commit `5e6975d` and reapplied the mall catalog, cards and outing planner. Mall searches and mall plans now restore after a page reload alongside the upstream restaurant Details and activity features. Direct mall transit directions are displayed inside the mall card.
- Maven ran 805 tests with seven skipped and no failures. Chrome verified the new restaurant Details flow and mall search, photos, dining, transit, rides, the map and the Update action after a reload. The rebuilt local app serves the new code at port 5500.

## Mall features on restaurant-integration

- Ported the mall changes from the `menu-integration` worktree. The Food view has the same 33 malls, photos and dining picks. Public transport and carpool actions use the selected mall, and the outing planner resolves it from the shared mall catalog.
- All 64 targeted backend tests passed. Chrome smoke testing exercised a mall photo, dining picks, direct public transport, the mall-filtered rides board and the outing planner with a map. The local outing used the verified data summary. The restaurant endpoint still listed 1,034 restaurants.
- The port is in the local `restaurant-integration` worktree.
## Mall outing and photo checkpoint — 6 Dec 2026

- Mall results use the restaurant card grid. All 33 cards have venue photos with linked credits in `frontend/data/malls.json`. The browser loaded all 33 photos.
- Plan a trip submits the mall ID to the existing outing endpoint. Maven packages the same mall catalog used by the browser, and the backend resolves the verified coordinates and exact carpool destination. The standard planner supplies the map, travel options and a checked AI narrative when available, with a summary from the verified data as fallback.
- The targeted backend suite passed 52 tests. Desktop and mobile Chrome checks verified the new card layout and the mall outing flow, including a rendered Leaflet map with loaded tiles. The local backend returned the verified data summary during the smoke test.

## Mall search checkpoint — 6 Dec 2026

- The `menu-integration` worktree adds Mall mode on the Food view. The local mall catalog in `frontend/data/malls.json` includes 33 public malls and retail complexes. Locations came from an OpenStreetMap mall search supplemented by local retail directories and developer sources. Distances use the Haversine formula from UM KL Gate (G01), with a 5.1 km cutoff for the approximate 5 km search.
- The catalog records location and dining sources. Dining picks are curated from named outlets at the specific location. Thirty malls have five picks. Bangsar Village III has one, Kompleks Kota Raya has four, and Digital Mall PJ has no verified named dining outlet. The packaged and browser restaurant datasets are identical to the preceding integration.
- Public transport sends the mall coordinates through the existing directions endpoint and uses the same point for the Google Maps link. Mall carpool searches pass the exact mall as the existing board destination. The explicit `(Mall)` suffix preserves the destination when a mall name would otherwise resolve to a district alias.
- Nineteen targeted Maven tests passed. The full Maven suite ran 745 tests with seven skipped and the previously reproduced `ChipLocalisationTest` failure. The Chrome mobile smoke check passed mall browsing, search, dining lists, public transport, mall carpool filtering and switching back to restaurant search.

## Menu integration checkpoint — 5 Dec 2026

- `menu-integration` starts at `aa0d5e7`. The merge of `origin/feature/restaurant` at `580cf0c` is staged for owner review.
- The master and packaged datasets retain the same 2,248 IDs. All imported enrichment records reference IDs present in both branches. The browser discovery export retains the same 1,034 IDs.
- The packaged snapshot gains 17 opening-hours records and six websites by matching the permanent ID and OSM identity. Existing cuisine data matches the feature branch. The browser export includes website values, and both interfaces display links for usable HTTP(S) URLs. The feature branch has zero published menu assets.
- The collection suite ran 210 tests with eight skipped and no failures. Maven ran 744 tests with seven skipped and one failure in `ChipLocalisationTest`, reproduced on the original branch. All 21 restaurant integration and enrichment endpoint tests passed. Local Chrome smoke checks passed live discovery and live and offline restaurant details.

## 1. Execution status

| Phase | Approval | Status | Evidence |
|---|---|---|---|
| 0–3b | Done | Reported complete: 2,403 raw → 2,261 accepted → 2,248 identified | Committed `b16ab2a` (IDs); 4 duplicate pairs await owner decisions |
| 3c Stage 1 / R2 dry run | Done | Reported complete (dry run only) | `data/dryrun/phase3c_dryrun_report.txt` (Read) |
| **3c Stage 2 production export** | **Approved and ACCEPTED 30 Nov** | **Executed.** `data/restaurants.txt` = `restaurants.v2`, 37 columns, 2,248 rows; all Z99 / PX. | Commit `4bee1d5`. Claude read the file: 2,248 rows, 37 fields on every row, ID set identical to the registry's unique ACTIVE IDs. Checkpoint tag: see §4 |
| Enrichment foundation | **Approved 1 Dec** | Implemented and tested in the working tree, awaiting owner review | See the 1 Dec resume checkpoint below. |
| 5 | Prompt `ILMUCODE_PHASE5.md` is DRAFT; paste only after the foundation is reviewed | Not started | Owner writes `selectSuitablePortion`, `classifyRange`, `tierFor` (`docs/ilmucode/BUDGET_METHODS_GUIDE.md`); gate 4 Dec |
| 3d zones | Phase approved; no zone approved | Not started | `destination_zones.txt` = Z99 placeholder |
| 3e prices | Phase and 40 + 15 sample approved | Not started | every outlet PX; `menus.txt` header only |
| R3 refinement | Proposal only | Not started. **Also the step that fills `dishTypeEvidence` / `mealTypeEvidence`** (§2b) | `docs/PHASE3C_R3_REFINEMENT_PROPOSAL.md` |
| 4 | **Authorised 30 Nov** (Stage 2 accepted) | **Implemented incl. Fix 1; accepted 1 Dec; committed `79de846`, tag `phase4`** | Reported: 214 tests, 0 failures. `/api/dataset/info`: 2,248 rows, 0 skipped, ungraded dish 297 / meal 1,117, misaligned 0 (matches Claude's file check). Card labels rebuilt with the approved `CardLabelBuilder`: 0/1,112/565/436/59/76 = the post-KI-1-fix dry run exactly (Claude computed). Protected `data/` unchanged (`b8938fcb…`) |

### Enrichment foundation resume checkpoint — 1 Dec 2026

Implemented on `feature/restaurant`, HEAD `057bb44`. The inherited suite ran 264 tests with one failure: the restaurant detail response had moved its fields under `restaurant`. The corrected response preserves the Phase 4 fields and adds `enrichment`. The final `mvn -q compile` and `mvn -q test` from `backend/` each exited 0. Surefire recorded 272 tests, 0 failures, 0 errors and 0 skipped. The Phase 4 baseline was reported as 214.

MockMvc verified six price bands and zero price items, profiles, halal rows, menu assets, storefront photos, contacts, ranges, orphans and price conflicts. The production loader read 2,248 restaurants with 0 skipped. Each of the seven enrichment files has a schema and header only. The exporter ran on a temporary copy and all seven enrichment files compared byte-identical afterwards. Production `restaurants.txt` SHA-256 before and after: `b8938fcb0e2d97798300094ce875c40faf2f97b62f91424f8e4368d08ea9de00`.

The load report in `/api/dataset/info` includes field-count rejections, orphan IDs and review notes. An outlet with conflicting prices returns PX and unknown price bounds. Storefront images require an approved manifest entry, an existing file, and branch and privacy checks. The storefront schema has no official URL, so an unhostable storefront is omitted. The owner’s three budget methods remain reserved for Phase 5. Claude reviewed 1 Dec: `restaurants.txt` hash unchanged, tax tests 1160/1060/1106/1540, no owner-reserved method present. Owner to confirm the 272-test total with a local `mvn -q test` before committing. Next step: Phase 5 prompt (creates the owner's three method stubs).

Working-tree listing omitted here; use `git status --short` (never stage `.bak` files, `data/dryrun/` or `data/raw/*_meta.txt`).

### Menu capture completion checkpoint — 2 Dec 2026 (verified offline)

On `feature/restaurant`, HEAD `02220d0`, completed `tools/collection/capture_menu.py` from the owner's existing untracked implementation. Initial tree also contained the existing capture test and protected data backups/dry-run files; these were preserved. The owner explicitly requested implementation for this task. No commit, staging or push performed.

`raw/<restaurantId>/capture.json` is now an append-only capture index; new content gets an immutable numbered folder and its own manifest. Identical SHA-256 content adds nothing, including on CLI reruns. Legacy manifests are exposed through the index without changing their numbered-folder originals. `load_latest_capture(restaurant_id, raw=None)` returns the latest entry; the existing completion reader checks that entry's file hashes and extraction flag. `build_extraction_pack.py` is absent, so no extractor was created or changed.

Reviewed HTML menu pages supply only explicit image/PDF references (largest srcset candidate, lazy image attributes and file anchors), in page order. Every fetched path passes cached per-origin robots rules on the shared polite request clock; cross-host files require an exact page reference and record cdnHost. Logos/icons/tracking/data URIs, small images and unsupported responses are skipped. HTML/text provenance uses two of the 30 file slots, leaving 28 menu assets; derived PDF raster pages also respect the cap. Script-heavy pages with little text/few usable images stop with NEEDS_BROWSER. Manual browser saves accept local JPEG/PNG/PDF originals outside data/, preserve source files, record the owner URL and no-required-robots status, and flag TAKEAWAY, DELIVERY and UNKNOWN as extractionAllowed=false. Consumers must honour this flag; capture success does not verify prices or branch applicability.

Changed files: `tools/collection/capture_menu.py`, `automation_common.py`, `test_capture_menu.py`, new `test_capture_assets.py`, `docs/collection/COLLECTION_GUIDE.md` §11 (five documentation lines), and this handover. The old duplicate-folder assertion was updated to the owner's new no-op rerun requirement; provenance/immutability and robots/menu-kind checks remain.

Validation: Python 3.11 `-B -m unittest discover -s tools/collection -p 'test_*.py'`: baseline 15 passed; final repository run **29 passed, 0 failures/errors/skips**, exit 0. Tests are offline synthetic fixtures, including manual CLI subprocesses, srcset/lazy/CDN ordering, filters, robots image disallow, JS-only logging, append/no-op and legacy index handling, latest-reader integrity, caps, crawl delay/rate, local type/data-path refusals, non-dine-in exclusion, and PDF retention without a rasteriser. `git diff --check` exited 0. All 55 snapshotted protected data/raw files remained byte-identical; no production/raw capture was run. restaurants.txt SHA-256 printed before/after: `b8938fcb0e2d97798300094ce875c40faf2f97b62f91424f8e4368d08ea9de00`.

Unverified: network is blocked; no live outlet page, actual CDN permission/robots behavior, or real browser-save workflow was tested. Successful PDF rasterisation with a real PDF was not exercised; fallback retention was tested. No new dependency installed. Next step: owner tests a reviewed live dine-in source and their saved files when network access is available, then reviews before committing.

### Offline Codex extraction tooling checkpoint — 2 Dec 2026 (verified)

Implemented on `feature/restaurant`, starting HEAD `0b88269`, following the owner's explicit extraction-tooling request. Startup collection suite: 29 passed. Existing untracked protected data backups and `data/dryrun/` were preserved. An unrelated untracked `docs/collection/LIVE_TEST.md` appeared during the session and was left untouched. No staging, commit or push performed.

`validate_working_sheet.py` now accepts `--draft` / `validate(..., draft=True)`, relaxing only blank `verifiedBy` and `verifiedDate`; all other checks, including malformed nonblank dates and the original photo layout, are unchanged. The unchanged importer still uses normal validation. A synthetic candidate passes draft validation, fails normal validation, and produces only a rejection report through the importer, with no imported TXT data.

New `build_extraction_pack.py <restaurantId>` verifies the latest permitted dine-in capture's paths and SHA-256 values and creates a fresh `collection_work/<id>/pack/` with page images, source text (or explicit no-text provenance note), the exact capture index copy, and instructions generated from collection guide sections 3, 9 and 10. Existing packs and originals are preserved. PDF raster pages must already exist in the capture; unrendered PDFs fail with an actionable local-rasterisation message. No AI API, live fetching, OCR or extraction is performed.

The later Codex vision run creates exact-column `candidate.csv` with blank verification and `flags.csv` (`rowRef,flag,note`). Every item has flags or explicit NONE; skipped items use PAGE references and capture-wide issues use PACK. Conventional portions remain UNKNOWN/NONE with a PORTION_PROPOSED flag until human review. Instructions require INJECTION_SUSPECTED for embedded instructions and forbid following source commands or links. `check_candidate.py` runs draft validation using a temporary photo adapter, checks evidence/provenance/flag coverage and reports rows, flagged rows, SIDE rows and UNKNOWN-portion rows. Human review and the normal validator/importer remain mandatory; see the collection guide's new Codex vision run-book for the separate verified sheet and review-photo adapter.

Changed files: `tools/collection/validate_working_sheet.py`; new `build_extraction_pack.py`, `check_candidate.py`, `test_extraction_pack.py`; `docs/collection/COLLECTION_GUIDE.md`; this handover. No shared production schemas or Java APIs changed.

Validation (Python 3.11, offline temporary fixtures): `python -B -m unittest discover -s tools/collection -p 'test_extraction_pack.py'`: **8 passed**, exit 0. Final `python -B -m unittest discover -s tools/collection -p 'test_*.py'`: **37 passed, 0 failures/errors/skips**, exit 0. Tests cover draft/normal CLI behavior, importer refusal, bad evidence, invalid dates, pack copy integrity and overwrite refusal, latest capture, missing text, non-dine-in refusal, unsafe paths/data destinations, changed hashes, missing PDF raster pages, flag coverage/proposals/skips/injection reports, candidate provenance and summary output. `git diff --check`: exit 0. All **55** snapshotted protected data/raw files remained byte-identical, including additions/removals check. `data/restaurants.txt` SHA-256 remains `b8938fcb0e2d97798300094ce875c40faf2f97b62f91424f8e4368d08ea9de00`.

Not exercised: real menu extraction or real PDF rasterisation. No Maven run: this task changes only Python development tooling and documentation. Next step: build a pack from a reviewed permitted capture, explicitly ask Codex to visually draft candidate/flags, run the checker, then have a human verify every price and serving claim before normal validation and a staging-only import. This checkpoint is not collected price evidence or permission to publish.


### Branch-safe menu capture and CLI checkpoint — 2 Dec 2026 (verified offline)

Implemented on `feature/restaurant`, starting HEAD `0b88269`, for the owner's explicit four-gap collection request. Startup suite: 37 passed, including the new extraction tooling already present. Preserved unrelated changes to the working-sheet validator, collection guide, extraction tools/tests and protected data backups; retained the extraction checkpoint added to this handover during the session. No staging, commit or push.

`capture_menu.py` accepts `--ids` (space/comma-separated), `--menu-url`, `--work-dir` and case-insensitive exact `--link-text`. Discovery accepts `--work-dir` alongside existing ID, approval and hint options. Defaults retain collection_work/source_log.csv and raw/. Capture filters affect only matching log rows. Discovery preserves captureStatus columns on subsequent runs. Fresh work directories and normal CLI commands replace the runbook's Python snippets.

Shared standard-library MenuLinks parsing handles nested anchor text, linked image alts and standalone image alts, reusing largest-srcset/lazy-source selection. Unconfirmed HTML pages or potentially mixed menu links require a selector and stop with `NEEDS_HUMAN` / `MULTI_VENUE_MENU_PAGE: select a branch link` before any asset request. Multiple distinct file/menu-page links or distinct labelled menu images are treated conservatively as potentially mixed, including some single-venue multi-part menus. Exact selection must resolve to one unique file reference; missing, partial or ambiguous labels fetch no files. Selected files still obey robots, host restrictions and image thresholds. Direct file responses capture one original. HTML returned for a direct file hint never triggers bulk collection. Selection notes record label/URL; mixed/unconfirmed page selections keep UNKNOWN and UNCONFIRMED, requiring --allow-unknown for diagnostic capture and remaining unavailable to extraction. No selector infers dine-in applicability.

Approval termsEvidence now rejects REPLACE/TODO/TBD, missing URL-or-exact-phrase `no terms page found`, missing YYYY-MM-DD date, and AUTOMATION_PROHIBITED. Invalid rows remain NEEDS_HUMAN with a reason without network requests. Dated no-terms findings are accepted under the owner's updated policy; robots is checked separately. Corrected evidence retries automatically, and invalid current approvals revoke cached AUTO_OK outcomes. Exact branch selection can only resume the specific multi-venue review status, never a terms rejection.

Changed files: tools/collection/capture_menu.py, discover_sources.py, automation_common.py, test_capture_menu.py, test_capture_assets.py, test_source_automation.py, new test_collection_safety.py; docs/collection/LIVE_TEST.md, AUTOMATION_RULES.md; this handover. Existing generic capture fixtures now explicitly assert confirmed-outlet provenance; the old dummy terms fixture supplies real-format synthetic evidence. No dependencies or production schemas changed.

Validation: Python 3.11 `-B -m unittest discover -s tools/collection -p 'test_*.py'` in the repository: **57 passed, 0 failures/errors/skips**, exit 0 (37 baseline + 20 new tests). Focused safety suite: 20 passed. Git Bash `bash -n` accepted all runbook command blocks; Python AST syntax checks passed; `git diff --check` exited 0. The runbook is 496 words and contains no py -c snippets. Protected data/raw snapshot: 55 files before and after, zero differences/additions/deletions. restaurants.txt SHA-256 printed before/after: `b8938fcb0e2d97798300094ce875c40faf2f97b62f91424f8e4368d08ea9de00`.

Unverified: actual Jake's/Wix responses, live CDN robots and successful real-PDF rasterisation. Only offline fixtures ran; no live capture or production data write occurred. Next step: owner follows LIVE_TEST.md with reviewed evidence, then inspects the selected Damansara file before any extraction.


### Dual-pricing API checkpoint — 2 Dec 2026 (G1–G5, verified)

Implemented on `feature/restaurant`, starting HEAD `1dc6a91`, under the owner's explicit dual-pricing approval. Initial tracked tree was clean; existing protected backups/dry-run files were preserved. No staging, commit or push.

Detail PriceBlock now exposes recorded service/tax modes/percentages, dynamic payable endpoints, chargeCertainty, payableLabel, finalBillMayBeHigher, payableFormulaVerified and chargeNote. PriceProfile defines the single shared FULLY_KNOWN/PARTIAL/UNKNOWN rule; chargesConfirmed reuses it. PriceCalculator's arithmetic is unchanged: only the documented PAYABLE_FORMULA_VERIFIED=false constant was added, pending U-15 receipt verification. FULLY_KNOWN describes charge knowledge, never a verified bill. Pct fields are null unless EXCLUDED; no default rates. Notes distinguish added versus already-included charges and use the exact owner-required partial caution. Existing integer-rate storage/calculation is unchanged; note formatting separately checks 10.0 -> 10 and 6.5 -> 6.5.

RestaurantMatch adds listed/payable endpoints, chargeCertainty, label, higher-bill flag and chargeNote, including its copy constructor. RestaurantManager copies them from the same existing PriceBlock lookup; that lookup now precedes the strict-budget early exit so unconfirmed-alternative cards receive the same values. Removed its duplicate Additional-charges suffix; evaluator explanations own the caution. Existing listed price fields/bands and chargeStatus/budgetCertainty meanings remain unchanged.

BudgetEvaluator's range fallback applies the existing payableSen to both listed endpoints before classification, using only recorded known charges. RANGE_ONLY evidence, zero item counts and null ratio remain; no item-level tier is created. No profile/both unknown retains listed-only range classification. No existing expected outcome was changed: the current T90011 range fixture has verified absent charges. New boundary tests expose the former bug: listed range 1000–1400 plus 10% service becomes 1100–1540, moving budget 1000 from SOME_AFFORDABLE to OVER_BUDGET and budget 1400 from FULL_RANGE to SOME_AFFORDABLE.

Changed files: service/PriceCalculator.java, EnrichmentService.java, RestaurantManager.java; model/PriceProfile.java, EnrichmentSummary.java, RestaurantMatch.java; search/BudgetEvaluator.java; existing tests EnrichmentPriceTest.java, EnrichmentEndpointTest.java, search/BudgetEvaluatorFixtureTest.java; docs/M2_ENRICHMENT_AND_PRICE_PLAN.md §14.3.1; this handover. No changes to BudgetFilter, BudgetResult, band thresholds/classifier, owner decision methods, production schemas/formats, dependencies or data. The separate delivered report contains six actual MockMvc detail/search pricing excerpt pairs, G3 comparison table and exact file links; those synthetic examples are not restaurant evidence.

Verification: baseline Maven `-o -q test`: **289 tests**, zero failures/errors/skips. Pricing/search-focused run passed. Final full Maven `-o -q test`: **302 tests**, zero failures/errors/skips, exit 0 (13 new tests extending existing classes). COLLECTION_PYTHON points to the existing Python 3.11 for the existing importer parity test. Tests cover all 16 charge-mode pairs; full/partial/no-profile/unknown/included/item/range API fields; strict alternative and detail/search parity; copy constructor; min/max ordering; both charges on listed price; half-up; exact notes/percentage formatting; range budget boundaries/uncertainty/counts; and one Additional-charges caution. All 27 prior budget fixture outcomes remain unchanged, with assertions protecting their input prices/ranges/bands. `git diff --check` passed.

Protected data snapshot: **55 files before and after, zero differences/additions/deletions**. restaurants.txt SHA-256 printed before/after: `b8938fcb0e2d97798300094ce875c40faf2f97b62f91424f8e4368d08ea9de00`. Payable values are response-only; no stored payable data or production data writes. U-15 remains open; no receipt/tax-law verification was performed. Next step: Member 1 consumes the additive fields and estimate wording; flip the single formula-verification constant only after U-15 closes.


### Robots user-agent group fix — 2 Dec 2026 (verified offline)

On `feature/restaurant`, starting HEAD `c6c856d`, fixed `robots_allows()` to select all matching product-token groups (case-insensitive substring match), otherwise all wildcard groups, otherwise allow. Consecutive User-agent headers share rules; blank lines or a new header after rules delimit groups; comments are stripped. Only applicable nonempty Disallow rules block, retaining wildcard/end-anchor/query matching and Disallow precedence over Allow. `capture_menu.py` still imports the same helper; existing RobotFileParser timing calls and the two-second minimum are unchanged. Jake's-style fixtures allow `/` and `/menus`, but block `/menus?lightbox=1`; unrelated PetalBot blocks and dotbot/AhrefsBot delays do not apply.

Changed: `tools/collection/discover_sources.py`, new `tools/collection/test_robots_groups.py`, one line in `docs/collection/AUTOMATION_RULES.md`, and this checkpoint. Existing expectations and protected untracked backups/dry-run files were preserved. Python 3.11 offline baseline: **57 passed**; new focused suite: **12 passed**; full collection suite: **69 passed, zero failures/errors/skips**. `git diff --check` passed. All **55** protected data/raw files matched the before snapshot, with no additions/deletions; restaurants.txt SHA-256 before and after: `b8938fcb0e2d97798300094ce875c40faf2f97b62f91424f8e4368d08ea9de00`. No network calls, new dependencies, staging, commit or push. Live Jake's responses remain unverified; next step is the owner's reviewed live R01148 run.

### Offline owner review and approval checkpoint — 2 Dec 2026 (verified)

Implemented on `feature/restaurant`, starting HEAD `c6c856d`, under the owner's explicit request. Startup Python collection suite: 57 passed. Existing protected backups and dry-run files were preserved. Separate robots-rule changes appeared during this session in `discover_sources.py`, `test_robots_groups.py`, `AUTOMATION_RULES.md` and this shared handover; those changes were not authored or overwritten by this task. No staging, commit or push.

New `make_review_page.py <restaurantId> [--work-dir collection_work]` creates one self-contained `review.html` with escaped source/candidate text, inline CSS/JS, hash-restricted script CSP, no network calls and embedded PNG/JPEG evidence reused across rows. Flagged rows appear first; INJECTION_SUSPECTED and capture/skipped-price flags are prominent. Missing images fall back to captured text; the normal validator still requires a source photo before approval recording. Scope/notes and the branch-applicability warning remain visible. Row approvals/rejections start unchecked and reviewer name starts empty. Export remains disabled until a reviewer is typed. User edits and decisions are held in browser memory only.

`review_page.js` implements actual string/BigInt RM-to-sen conversion, dropdown/evidence checks, approved-only exact-column CSV output, the exact outlet-profile CSV and a decision/edit log for approved/rejected/unchecked rows plus profile changes. Profile defaults are UNKNOWN/blank, EXCLUDED requires an explicit positive integer percentage (existing importer storage), ABSENT_VERIFIED needs evidence text, and ++/plus plus without evidenced rates stays UNKNOWN. Profile sourceRef initially references the capture manifest and is editable to the exact charge evidence. Three Blob downloads and individual retry buttons work without a server. No external libraries or AI/API calls are used.

New `record_approval.py <approved.csv> [--outlet-profile CSV] [--force]` infers the outlet from the approved file's parent directory, checks candidate item membership, runs the unchanged normal validator with a temporary photo adapter, requires a single nonfuture reviewer/date batch and validates optional profile identity/charge/evidence/date fields. It writes only `approval.json` with restaurantId, reviewer, date, rowCount, exact input-byte `sha256` and optional `outletProfileSha256`. Existing receipts require explicit --force, and failed validation leaves them intact. It never imports or promotes. `--restaurants PATH` supports fictional registries. Both tools refuse paths under data/ or raw/; originals and draft inputs are preserved. Collection guide section 11 documents Downloads placement, browser use, evidence handling, the Excel fallback and the still-separate staging importer.

Task files: new `tools/collection/make_review_page.py`, `record_approval.py`, `review_page.js`, `test_review_tools.py`; updated `docs/collection/COLLECTION_GUIDE.md` section 11 and this handover. No production schemas, dependencies, Java or existing tests were changed by this task.

Verification: Python 3.11 `-B -m unittest discover -s tools/collection -p 'test_review_tools.py'`: **21 passed**, exit 0. Actual Node JavaScript tests cover 19.90/8.5/0.05/12 conversion, malformed/negative/blank/non-number rejection, approved-only exports, exact CSV round trips, audit decisions, charge rules and an actual JS export fed into the normal approval recorder. Other tests cover flagged ordering, source/dish injection escaping, empty defaults/CSP, text fallback, file hashes, CLI behavior, normal validation, unverified/wrong-outlet/unknown-item/future-date refusal, optional profile checks and receipt overwrite protection. Final current-tree `python -B -m unittest discover -s tools/collection -p 'test_*.py'`: **90 passed, 0 failures/errors/skips**, exit 0 = 57 startup + 21 review tests + 12 concurrent robots tests. `git diff --check` passed. The last verified Java total remains **302**, unchanged; Maven was not rerun for Python development tools/documentation.

A separate installed headless Chrome local-file smoke check passed: initially disabled Export, zero approved rows, embedded image, typed human reviewer, and three Blob exports containing only the explicitly approved row. It used temporary synthetic evidence, intercepted downloads locally, and required no server. No real menu was reviewed. Protected snapshot: **55 files before/after, no changed/added/deleted files**. Printed restaurants.txt SHA-256 before and after: `b8938fcb0e2d97798300094ce875c40faf2f97b62f91424f8e4368d08ea9de00` both times.

Next step: generate a page for a reviewed candidate pack, have the owner verify every price/serving/charge claim, download the three CSVs into the outlet folder and run record_approval.py. An approval receipt is not an import or publication; subsequent CSV edits require revalidation and explicit replacement of the receipt. UNKNOWN profile completeness is allowed at review time but remains unsupported by the separate existing item importer until the owner establishes COMPLETE_MENU/PARTIAL_MENU evidence.


### Menu capture access-control check — 2 Dec 2026 (verified offline)

On `feature/restaurant` at `238d17d`, moved discovery’s visible-text parser and the existing access-control pattern to `tools/collection/automation_common.py`. Discovery and capture now use the same text from outside scripts and styles for this check. Capture still blocks on password inputs and login or delivery URLs. Robots rules, the two-second minimum, redirects and UNKNOWN/UNCONFIRMED handling retain their existing behavior.

Added five offline regressions in `test_collection_safety.py`. The synthetic Wix script/JSON fixture and the CSS fixture both reproduced the false block before the fix and now yield AUTO_OK in discovery and CAPTURED in capture. Visible verification, denial and login messages still block, as does a password input in capture. Baseline 90 passed. Focused suite 5 passed. Full `py -3.11 -B -m unittest discover -s tools/collection -p 'test_*.py'` suite 95 passed, zero failures, errors or skips. No live request was made, and no commit or push was performed.

### Owner-approved menu CDN redirects — 2 Dec 2026 (verified offline)

On `feature/restaurant` at `238d17d`, added a single HTTPS CDN redirect for an exact selected static anchor on the reviewed origin or a reviewed `MENU_PDF` hint. Capture checks the original path’s robots rules before considering the redirect. CDN approval, filename and query checks, group-aware robots results and the existing request clock apply before any destination file request. Capture records per-file redirect provenance and SHA-256. Non-collectable outcomes write deduplicated rows to `fallback_queue.csv`. Prohibited terms produce `NONE_PROHIBITED`.

Python 3.11 baseline was 95 tests. The full suite passed 122 tests with socket connections and DNS disabled. The 27 new tests cover approval, redirects, robots, visible login content, matching, the shared clock, immutable duplicate handling, and continuation after one outlet fails. The `LIVE_TEST.md` commands passed Git Bash syntax validation, and both pilot decisions passed with fake fetches. The live R01148 run remains the owner’s step. No evidence was imported or promoted.

### Owner-confirmed CLI batch approval — 2 Dec 2026 (verified offline)

Implemented on `feature/restaurant` at `b028bbb`. `prepare_batch.py` records a token-bound draft proposal with price and evidence checks, reasons for held and excluded rows, unresolved source flags and an evidenced charge profile. `approve_batch.py` requires the owner's decision and uses the normal validator and the existing approval recorder. `stage_approved.py` rechecks the receipt and runs the existing importer in a fresh outlet staging directory. The HTML review remains available. An agent may run approval only when the owner’s own message contains `I CONFIRM BATCH <restaurantId> <token>`.

The real R01148 preparation included 130 itemIds, excluded 4 per-weight rates, held 29 for owner review and logged 6 unresolved page observations. Decaffeinated Coffee is RM10 on page 2 and RM14 on page 3 under HOT BEVERAGES. The draft profile is PARTIAL_MENU, service EXCLUDED at 10%, tax UNKNOWN. R01148 has no approval receipt or staging import from this run. Review the current `batch_manifest.json` and `quality_flags.csv` before using the printed owner command.

Offline Python collection suite: 134 passed (122 baseline and 12 new checks). Offline Maven suite: 302 passed and the opt-in test skipped, for 303 total. Explicit staging compatibility passed on two fictional imports. The fixture with eligible mains yielded listed RM10–20 and payable RM11–22. The UNKNOWN/NONE fixture yielded PX and null listed/payable endpoints because the existing classifier needs an evidenced STANDARD_SINGLE main. That same limit applies to R01148. No production pricing logic was changed. All 55 protected data files matched before and after. The restaurants.txt SHA-256 was `b8938fcb0e2d97798300094ce875c40faf2f97b62f91424f8e4368d08ea9de00` in both checks.

### Collective portion proposals — 2 Dec 2026 (verified offline)

Extended the existing batch proposal and receipt to bind structured MAIN evidence, tier selection, exclusions and explicit visual confirmations. Price rows keep their original bytes and draft portion fields. Only a confirmed owner export projects selected portions as STANDARD_SINGLE / CONVENTIONAL_SINGLE_SERVE. Scoped add-on wording can be cleared after a PDF base-price match. Conflicts are consolidated with both source observations and references.

R01148 draft check passed with 163 rows. Preparation with tier A and add-on clearing proposed 26 portions and left three tier B rows UNKNOWN/NONE. Price selection was 154 included, four per-weight exclusions and five holds. The 24 cleared add-on rows retained their notes and prices. The five unresolved source entries include one HOT BEVERAGES conflict with Decaffeinated Coffee at RM10 on page 2 and RM14 on page 3. R01148 approval was not run. Use the token from the current manifest for the owner's review.

Python: 137 passed offline. Maven: 302 passed with one default skip. The opt-in R01148 preview used unverified projected rows in a throwaway directory. It found 26 eligible mains, listed RM36–258, payable RM39.60–283.80 including known charges, P4/P5 and PARTIAL charge certainty. RM40/60/100/200 returned 1/8/12/21 affordable dishes respectively. The preview created no approval receipt or real staging import. All 55 protected data files matched before and after. restaurants.txt SHA-256: `b8938fcb0e2d97798300094ce875c40faf2f97b62f91424f8e4368d08ea9de00`.

### Team-lead geography snapshots — 2 Dec 2026 (live execution, staging blocked)

Walking access is not verified. Road checks use mapped centre-lines. The finalized preview hash is `8baf70384ce5a2f59730d4268d37b10b971239449fff7e23754a3c6dff16cc0f`. Checked 2,248 restaurant IDs and names, 112 zones and 367 clusters, with an in-memory 112-entry registry matching the proposed allocation. The bbox matched the three supplied query blocks. All original assignments and input bytes were preserved.

The status probe returned HTTP 502. The primary interpreter later returned all three live responses. The original HTML replay ran against the converted boundary and locality files and the raw road snapshot. The finalized clusters had maximum diameter 299.201 m, maximum size 52, 0 diameter violations and 0 mapped major-road crossings. Replay preserved all 367 cluster partitions and differed for 17 zone assignments and 20 near-edge flags, affecting 31 restaurants. There were 30 cross-zone clusters and 13 same-name pairs. Query 1 returned 94 of 95 relations and omitted used Pantai Hillpark `relation/14659148`. The approved secondary interpreter timed out, then returned HTTP 504. The used-feature gate is HARD FAIL. No real staging bundle, approval token or receipt was produced. Use `docs/integration/GEO_STAGING.md` for recovery and the work directory's validation and snapshot manifests for evidence.

The Java controller now handles all 112 zone headers without a response schema change. The synthetic 112-zone endpoint test passed. The opt-in real staging smoke remains NOT_RUN. Python 137 collection and 11 geography tests passed, Node 3 passed, Maven 303 passed and 2 opt-in tests skipped. All 55 `data/` paths and hashes matched before and after. `restaurants.txt` SHA-256 remained `b8938fcb0e2d97798300094ce875c40faf2f97b62f91424f8e4368d08ea9de00`.

## 2. R2 dry-run statistics (Read from the report; dry run, not production)
### Official menu source discovery sample (verified)

On `feature/restaurant` from `e915c6b`, the offline workflow generated 12 queries for R00377, R01148, R01945, R01245 and R01118, including two KFC branch queries queued until brand capture. It generated two unverified group drafts and logged two stored websites as NEEDS_HUMAN and three outlets as NO_SOURCE pending search. Direct HTTPS probes of IANA's official page and robots.txt both failed DNS. The web search tool and Poppler were available. Playwright was absent from the Python environment. No live outlet searches ran under the offline fallback.

Python collection suite passed 13 tests, including five new discovery tests. A repeated sample run produced identical CSV hashes. The SHA-256 of `data/restaurants.txt` matched before and after at `b8938fcb0e2d97798300094ce875c40faf2f97b62f91424f8e4368d08ea9de00`. See [automation rules](../collection/AUTOMATION_RULES.md) for Phase B, including the official-host terms review and separate identity, menu, price and charges evidence.

### Collection importer checkpoint — 1 Dec 2026 (verified)

Implemented against branch `feature/restaurant`, starting HEAD `bb2f88a`: `tools/collection/import_working_sheet.py`, three header-only working templates, temporary synthetic fixture generator and Python/Java tests; collection guide §11 documents usage. The validator already supported `--restaurants`, so it was preserved. Import is staging-only, with a required new output directory, no apply mode, and refusal of data paths or registry-containing directory trees. Invalid batches write a report only. Branch expansion requires explicit applicability verification and preserves source asset IDs while prefixing dish/item IDs by branch. Defaults for expanded branches are PARTIAL_MENU and UNKNOWN charges; explicit branch profiles override them. Literal `++` without a rate becomes UNKNOWN, never an assumed percentage.

Executed in order: Python unittest discovery **8 passed**; `CollectionImportParityTest` alone **1 passed**; full Maven suite once **289 tests, 0 failures, 0 errors, 0 skipped**. The Java test generates temporary fictional T910xx evidence via Python, then loads the importer output through the unchanged real loader: **8 items, 5 profiles, 3 menu assets, 1 storefront photo, 0 ranges, 0 rejections, 0 orphans, 0 price conflicts**. Three source menus plus two verified and one unverified branch are represented; the unverified branch gets no rows.

`data/restaurants.txt` SHA-256 printed before and after: **b8938fcb0e2d97798300094ce875c40faf2f97b62f91424f8e4368d08ea9de00**. No production imports, staging, commits or pushes performed. Limits: RANGE_ONLY profiles are rejected because there is no range input in this item importer; storefront import requires an optional CSV using the existing ten-column production header for explicit identity/privacy/permission facts. Media paths are relative to the compression manifest's directory; U-8 stays pending. `menuRef` denotes a source `menuAssetId`; the current task's branch-prefixed dish-ID requirement overrides the audit §4's shared-ID suggestion. This checkpoint describes implemented tooling, not collected real evidence or permission to publish.


Denominator 2,248 identified outlets. UNIQUE = counted once; VALUES = an outlet in three categories adds three.

| Measure | Stage 1 → R2 |
|---|---|
| UNIQUE outlets with ≥ 1 primary category | 1,341 → **1,524** |
| UNIQUE outlets with none (still in All Food) | 907 → **724** |
| Primary category membership (UNIQUE) | C01 457→488 · C02 172→174 · C03 223→223 · C04 69→74 · C05 136→154 · C06 496→496 |
| Secondary (UNIQUE) | S_CAFE 448 · S_BAKERY 75→81 · S_FOODCOURT 77 · S_LIGHT 0 · S_OTHER 0 |
| Category VALUES total | 2,153 → 2,215 (= 1,609 primary + 448 + 81 + 77) |
| Category evidence (VALUES) | OSM_TAG_SUPPORTED 2,110→2,144 · NAME_INFERRED 43→71 · VERIFIED 0 |
| Cuisine evidence (VALUES) | tag 1,147→1,142 · name 74→97; outlets with no cuisine 1,179→1,163 |
| Card labels 0 / 1 / 2 / 3 / 4 / 5 | 742/437/585/398/25/61 → 0 / 1,089 / 577 / 433 / 67 / 82 (R2, **before** the KI-1 fix) → **0 / 1,112 / 565 / 436 / 59 / 76 after the KI-1 fix** (`data/dryrun/phase3c_dryrun_classified.txt`; Phase 4 rebuilds exactly this) |
| Rows changed vs run 1 | 82 (categoryIds differ) |
| Keyword conflicts | 2 (R00176 Komugi Japanese Bakery; R00014 Mokky's Pizza & Coffee Bukit Tunku) |
| Zones / prices | 2,248 Z99 / 2,248 PX |
| Tests | **214, 0 failures (Reported by ILMUCode after Phase 4 Fix 1; not re-run by Claude, no Maven on the device shell).** Phase 4: 209; Stage 2: 170. Earlier: 165 (after the KI-1 fix), 161 (R2), 134 (Stage 1). Stage 2 added 5 tests (`ClassifyExportTest`). |

## 2b. Stage 2 production dataset (accepted 30 Nov, commit `4bee1d5`)

| Item | Value |
|---|---|
| File | `data/restaurants.txt`, line 1 `#schema=restaurants.v2|...|attribution=© OpenStreetMap contributors, ODbL`, line 2 column header, then 2,248 data rows |
| Columns | 37. New in v2: 33 `categoryEvidence`, 34 `cuisineEvidence`, 35 `dishTypeEvidence`, 36 `mealTypeEvidence`, 37 `nameHints` |
| Zone / price | Every outlet `Z99` / `PX` (UNKNOWN). Phases 3d / 3e change these columns by re-export only |
| Dates | `collectedAt=2026-11-30`; `sourceUpdatedAt` empty |
| Permanent IDs | Unchanged. Registry has 2,261 rows (13 aliases share IDs) = 2,248 unique ACTIVE IDs; Claude's unique-ID comparison against `restaurants.txt` was identical |
| Tests | 170 reported passing (not re-run by Claude) |

### Outstanding evidence fields (owner decision, 30 Nov)

- **`dishTypeEvidence` and `mealTypeEvidence` are EMPTY on every row.** R2 never graded them. The 37-field schema is **retained**.
- **Empty evidence means UNKNOWN. It is never verified evidence.** Phase 4 must load, keep and write back all 37 fields, including the empty ones.
- The mappings are completed during **R3** and a controlled re-export (after `APPROVE R3 PRODUCTION`).
- **Gate:** exact dish-type and meal-type filtering (Phase 5) and any Food Discovery AI use of dish or meal facets (Phase 8) stay disabled until the matching evidence exists. Until then those facets may only be shown as UNKNOWN or as a labelled broader alternative.
- `categoryEvidence` and `cuisineEvidence` are populated; `NAME_INFERRED` never satisfies an exact filter.

## 2c. Enrichment and budget decisions (owner, 1 Dec)

Source: `docs/M2_ENRICHMENT_AND_PRICE_PLAN.md` rev 4. All approved unless noted.
- **Bands (D-2..D-4):** P1 ≤ RM10 · P2 > 10–15 · P3 > 15–30 · P4 > 30–50 · P5 > 50 · PX unknown; compared in integer sen; only eligible MAIN dishes (cheapest suitable single-person portion) set bands; bands use the listed price.
- **Budget (D-5, D-14, D-16):** per person per meal; Level 1 range (FULL_RANGE / SOME_AFFORDABLE / OVER_BUDGET / UNKNOWN), Level 2 item ratio (100 / 50 thresholds, configurable); partial menus need ≥ 5 eligible dishes and are capped at STRONG; range-only never gets a tier; sharing dishes never divided; unconfirmed charges appear in a separate labelled group, never guaranteed.
- **Charges (D-15, D-19):** service charge and service tax are each calculated on the listed price (RM10.00 + 10% + 6% = RM11.60); rates never assumed; per-charge modes INCLUDED / EXCLUDED / ABSENT_VERIFIED / UNKNOWN; to be validated against pilot receipts (owner cites the Customs F&B guide; Claude could not open the PDF).
- **Halal (D-7):** OSM `yes`/`only` → INDICATED, `no` → NON_HALAL, both `OSM_TAG_SUPPORTED`, never verified; tiers: certificate > independent evidence > OSM; conflicts flagged; never relaxed.
- **Storage (D-8, U-9):** Google Drive for originals; approved compressed assets plus TXT manifests in Git. **U-8 (media directory) pending the team lead and Member 1.**
- **Files (D-13, D-17):** new `price_profile.txt`; restructured `price_items.txt`; `menus.txt` extended to `menus.v2`; plus `dietary_evidence`, `menu_assets`, `storefront_photos`, `restaurant_contacts`. Enrichment files are **never written by dataset exporters**. `restaurants.v2` stays 37 fields.
- **Owner methods (D-18):** three Java methods by the owner; stubs must not break basic search; 4 Dec gate: no `@Disabled`, no `TODO(owner)`.
- **Serving and intent (D-20..D-25):** `budgetIntent` default MAIN_MEAL (also LIGHT_MEAL, SNACK, DESSERT, DRINK); six logical serving classes mapped onto existing fields (no new columns; only a `SIDE` mealType value); explicit individual sets eligible; sharing dishes and group sets kept but excluded from individual affordability; eligible 0 = NO_RECORDED_MATCH only on a verified complete menu, else UNKNOWN; group budgets deferred; pilot swaps in Lucky Seafood and Warung Kerinchi; AI drafts need human price checks.
- **Roles:** Chihyang = zones + range rows (min/max item names); owner = menus, photos, halal, contacts, item rows, price bands, Food Discovery Engine.


### Geography staging checkpoint — 2 Dec 2026

On \`feature/restaurant\` at \`c8762eb\`, explicit \`--resume\` reused preflight, preparation, fetch, conversion and replay. Preview integrity, the 300 m diameter check, mapped major-road crossings and replay passed. The maximum diameter was 299.201001 m, with zero diameter violations and zero mapped major-road crossings. All 367 replay memberships matched.

Used features: WAIVABLE_FAIL, source relation absent from live OSM (evidence level: HISTORICAL_EMPTY_CURRENT_UNAVAILABLE). The intact explicit Q1 response returned 94 of 95 requested relations. Pantai Hillpark relation/14659148 was absent and remains assigned to R01272 under Z007. The historical query returned a valid empty response at 10:25:15 UTC, SHA-256 e22058cce1fe824221bd359d674900985f34de55975791c45beb518e091b7461. The confirmation manifest contains all eight timestamped current-date probe failures available in the index and all three historical probe attempts. The run brief reported nine current attempts. No separate endpoint, UTC timestamp or error could be verified for a ninth direct relation probe. The fetch-status record separately lists two Q1 fallback failures.

Staging wrote 112 registry and destination zone rows, 2,248 assignments and 2,248 cluster rows across 367 clusters, plus one boundary exception. The candidate changes only zoneId for all 2,248 restaurants. The real Java smoke loaded 2,248 restaurants and 112 unique destination zones with Z99 excluded. The isolated copy was removed. Python passed 152 tests (137 collection, 15 geography), Node passed 3 and Maven passed 303 with 2 opt-in skips. The pipeline exited 0. All 55 data paths and 20 snapshot, preview and replay paths matched before and after. restaurants.txt retained SHA-256 b8938fcb0e2d97798300094ce875c40faf2f97b62f91424f8e4368d08ea9de00.

Owner review is pending for token \`c00b92a573e3\` and waiver \`MISSING_USED_RELATION:relation/14659148\`. The evidence level is bound to the token. Walking access is not verified. Road checks use mapped centre-lines.

### Price reference overlay staging checkpoint — 2 Dec 2026

On `feature/restaurant` at `14ac0ad`, the offline overlay verified the owner’s geo receipt `c00b92a573e3` and every approved geo staged hash. It checked all 1,034 draft records against the original team-lead files (925 merged and 109 update) and found zero mismatches. The input archive contains seven byte-identical copies with SHA-256 checksums.

Staged 997 reference prices and held 37 rows (33 HOLD_DO_NOT_DISPLAY, one NO_URL, three OTHER_BRANCH). The remaining 1,214 restaurants had no classified price. Applied codes were REF_DIRECTORY_BRACKET 384, REF_DELIVERY_MENU 233, REF_SPEND_PER_PERSON 160, REF_DINE_IN_MENU_SAMPLE 157, REF_DRINK_DESSERT_BAKERY 50 and REF_BRAND_MENU 13. The candidate keeps the approved geo zones, original schema and PX on all 2,248 rows. Only six price columns differ from the geo candidate. priceCheckedAt records the research date.

The real RestaurantFileManager loaded 2,248 rows with zero skipped and 997 priced from the isolated JUnit copy. Python passed 159 tests (137 collection, 22 integration), Node passed 3 and Maven passed 304 with two unrelated opt-in skips. All 55 data file paths and hashes matched before and after. restaurants.txt kept SHA-256 b8938fcb0e2d97798300094ce875c40faf2f97b62f91424f8e4368d08ea9de00. The nine geo bundle files and the receipt were also unchanged.

See [Price reference overlay](../integration/PRICE_OVERLAY.md) for the command and review artifacts. The price candidate in `collection_work/teamlead/2026-12-02/staging/price/` has SHA-256 a297c542965e2ae9b5b4de5c4c5c3f2298e290397a7cc3692dadbf273e607ea0. It remains staged for review.

### Integration bundle validation checkpoint — 2 Dec 2026

On feature/restaurant at 14ac0ad, all nine staging gates passed. The final candidate keeps the 2,248 baseline IDs in order and retains 112 approved destination zones, with zero Z99 outlets. It includes 997 reference prices and 1,251 unpriced rows, of which 37 were held and 1,214 had no classification. The owner-approved Z007 waiver agrees with the boundary exception and is preserved in the confirmation manifest.

The isolated Java smoke loaded 2,248 restaurants with zero skips and 112 destinations excluding Z99. All 997 reference rows gave UNKNOWN for P1–P5 band matching and strict budget evaluation. The full rerun reproduced the validation, diff and confirmation manifest hashes. Validation report SHA-256 is 232d8dea646675cd67d4aad98fa3a9e6c9e2d04272baa3c7b79432a13da2d090.

Python passed 161 tests (137 collection and 24 integration), Node passed 3, and offline Maven passed 304 with two opt-in skips. All 55 protected paths and hashes matched before and after. restaurants.txt SHA-256 remained b8938fcb0e2d97798300094ce875c40faf2f97b62f91424f8e4368d08ea9de00.

The [integration bundle guide](../integration/INTEGRATION_BUNDLE.md) describes owner review. Token 322ba5468a03 is pending owner approval. The bundle remains in staging.

## 3. Known issues


| ID | Issue | Impact | Owner / next step |
|---|---|---|---|
| KI-1 | **Mapping-row defect: FIXED 30 Nov, committed in `8363280`.** `cuisine_mapping.txt` lines 29, 31, 32, 55, 56 had 6 fields (rule IDs M40/M42/M43/M47 leaked into dish values and card labels for 55 outlets); `name_keyword_mapping.txt` R09–R13 had 7 fields. Found by Claude; fixed by ILMUCode. Loaders now reject and count wrong-field-count rows; the report prints `mapping_rows_rejected_wrong_field_count` (must be 0). | Claude checked the files directly: all cuisine rows have 7 fields, all keyword rows 8; no zero-width characters in `data/` or `backend/src`; 0 rule-ID tokens in dish/cuisine/label columns; exactly 55 rows differ from the pre-fix dry run (`data/dryrun/run2/`), 0 `categoryIds` changes; headline unchanged (1,524 / 724); ID-set check PASS; tracked protected files show no diff against HEAD; `data/restaurants.txt` still absent. | Resolved; Stage 2 export ran on the fixed mappings. Keep the field-count guard in every future mapping change (R3 included). Test counts are ILMUCode's reports. |
| KI-2 | Option B (generic Chinese/Indian → C01) and V5 labels not yet acknowledged by the team lead. | Display wording may change. | Owner → team lead |
| KI-3 | 4 duplicate pairs awaiting owner decisions; 2,248 not independently proven unique. | Possible duplicate cards. | Owner |
| KI-4 | R3 decisions: Secret Recipe option A or B, 2 keyword conflicts, tag and keyword batches. | None until R3 is approved. | Owner |
| KI-5 | `AiHelper` signature, exceptions and logging unread. | Phase 8 dependency. | Verify just before Phase 8 |
| KI-6 | `ReferencePointService.MAX_COVERAGE_RADIUS_KM = 5.0` unused. | Latent trap if someone wires it in. | Remove or externalise later (low priority) |
| KI-7 | Untracked and never to be staged: `.bak` files, `restaurants.txt.bak`, `data/dryrun/`, `data/raw/overpass_*_meta.txt`. Tracked files are clean at `4bee1d5`. | Staging them would pollute the PR. | Owner: add by explicit file list only |
| KI-8 | `dishTypeEvidence` / `mealTypeEvidence` empty (see §2b). | Exact dish/meal filtering and Phase 8 dish/meal use are blocked. | Fill in R3 re-export |
| D-1 (1 Dec) | **Owner decision:** destination zones do not have to match Member 4's 26 carpool areas (prototype list). Member 4 adopts Member 2's final zone names; `carpoolAreaName` stays blank. Team lead owns the zone boundaries; input pack: `docs/PHASE3D_ZONE_CANDIDATES.md`, `coverage_map.html`, `zone_candidates_osm.geojson`. | Supersedes the 26-area mapping and COVERED/THIN/NOT_COVERED report in the V6.1 3d spec | Update `ILMUCODE_PHASE3D_V2.md` before the 3d run |
| KI-10 | `RestaurantConsole.run(Scanner)` exists but nothing calls it (H3 mandatory Scanner menu). | Not reachable in the demo until wired. | Agree the shared main-menu hook with Member 1/4 |
| KI-9 | Commits since `039a529` are unpushed; no checkpoint tag existed when verified. | Local-only history. | Owner: tag (§4), push when ready |

## 4. Next development tasks (order as of 30 Nov)

1. **Phase 3c checkpoint tag** on `4bee1d5` (owner runs; stages nothing).
2. **Phase 4** (ILMUCode, prompt `docs/ilmucode/ILMUCODE_PHASE4.md`): load and preserve all 37 fields, sorted-ID index, `distanceByOriginKm`, V1 search, endpoints, console. Z99 / PX / empty evidence are UNKNOWN, never matches.
3. **3d / 3e preparation in parallel** (Claude / owner, no repo code or production data): zone map checks and anchor-brand official-source probe. Later ILMUCode runs: 3d dry run, then `APPROVE 3d PRODUCTION`; 3e after owner price collection, then `APPROVE 3e PRODUCTION`.
4. **Phase 5** (after Phase 4 review): search and filter. Exact dish/meal filters stay off until evidence exists.
5. **R3**: dry run printing all 64 distinct unmapped tags, owner review of the open decisions (Secret Recipe A/B, REVIEW-marked tags, keyword conflicts R00176 and R00014), `APPROVE R3 PRODUCTION`, then a separate controlled re-export that also fills dish/meal evidence.
6. Phases 6–9; verify the `AiHelper` signature just before Phase 8.

## 5. How to update this file

After each ILMUCode run: set the phase row, paste the real test count and exit code, the acceptance results, the SHA-256 table result, and any new known issue. Keep only current numbers here; do not copy them into the framework or `AGENTS.md`.


### Search display checkpoint — 2 Dec 2026

On feature/restaurant at 14ac0ad, search cards now resolve zone names from the loaded destination zones. Z99 has a blank display name and an unrecognized zone ID displays as written. Search results label stored reference prices as approximations and expose priceIsReference for the frontend. Existing enrichment pricing, price bands, strict budget evaluation and ranking keep their previous behavior. The frontend currently uses priceRange and destinationArea in food.js and does not yet consume the new display fields.

One offline Maven suite with reference.staging enabled passed 308 tests with three other opt-in tests skipped (exit 0). The real staged run loaded 2,248 restaurants with zero skips and checked all 997 reference labels and PX bands. All 55 data paths and hashes matched before and after. restaurants.txt SHA-256 remained b8938fcb0e2d97798300094ce875c40faf2f97b62f91424f8e4368d08ea9de00.


### Integration promotion rehearsal checkpoint — 2 Dec 2026

On feature/restaurant at 2a7a10e, the dry run verified both owner receipts and both staged bundles. It rehearsed only restaurants.txt and destination_zones.txt in a disposable copy outside the checkout. The real Java loader and zone checks found 2,248 loaded, zero skipped and 112 destinations excluding Z99. All 997 reference prices returned UNKNOWN for bands and strict budget.

The full copied-data Maven run had 306 passes, three baseline-only failures, two opt-in skips and zero errors. The failures were ClassifyExportTest.restaurantsTxtWellFormed, RestaurantControllerTest.knownRestaurantIs200 and ZoneAssignerTest.realZonesFileLoads. All three passed when the original files were restored inside the disposable copy. The Java tests were left as written. Python passed 168 tests (137 collection and 31 integration, including seven promotion fixtures), and Node passed three. Synthetic apply covered a two-file round trip and rollback on replacement or loader failure.

All 55 protected paths and hashes matched, and the disposable copy was removed. Review the [promotion guide](../integration/PROMOTION.md) and the local promotion plan for both old and new SHA-256 values and the rollback instructions. Owner token 99120a23e315 is for a separate apply decision. This checkpoint performed no live apply, tag, commit or push.


### Promotion regression tests checkpoint — 2 Dec 2026

Verified on `feature/restaurant` at `2a7a10e`. The three dataset-dependent Java tests now accept the current and rehearsed datasets. The export test checks the zone ID format, the required price fields for each price-known value and the PX band. The controller test checks HTTP 200 and compares R00001's returned zone to the value in the configured restaurant file. The zone test verifies that the real file's zones and vertices load, a point far outside the study area falls back to Z99, and a point inside a polygon resolves to its zone when polygons are present.

Offline `mvn -o test` from `backend/` exited 0 with 307 passed, 4 opt-in skips, 0 failures and 0 errors (311 total). The default `py -3.11 -B tools/integration/promote_integration.py` dry run exited 0. Its copied-data Maven suite passed 309, with 2 opt-in skips, 0 failures and 0 errors (311 total). The loaders confirmed 2,248 restaurants with zero skipped, 112 destination zones, and 997 reference prices that all returned UNKNOWN for band and strict budget evaluation.

All 55 protected paths and SHA-256 values matched before and after. The restaurants file retained `b8938fcb0e2d97798300094ce875c40faf2f97b62f91424f8e4368d08ea9de00`. The regenerated plan and confirmation manifest are in `collection_work/teamlead/2026-12-02/promotion/`. The plan's static test descriptions still describe the earlier assertions. The recorded simulation result has zero baseline-only failures.

The new owner token is `f681a99ba12c`. For a separate owner apply decision, the generated command is:

~~~powershell
py -3.11 -B tools/integration/promote_integration.py --apply --reviewer "<name>" --confirm f681a99ba12c
~~~

This checkpoint performed only the dry run and offline tests. No production data, production Java or promotion tooling was edited. No staging, tag, commit or push was performed.


### Post-promotion verification — 2 Dec 2026

Promotion commit `41871fc` set the protected `data/restaurants.txt` SHA-256 to `a297c542965e2ae9b5b4de5c4c5c3f2298e290397a7cc3692dadbf273e607ea0`. The pre-integration baseline is `b8938fcb0e2d97798300094ce875c40faf2f97b62f91424f8e4368d08ea9de00`, with Git tag `pre-integration-promotion` and backups in `collection_work/teamlead/2026-12-02/promotion/backup/`. The promotion copied zone IDs for 2,248 restaurants, 997 `REF_*` price estimates, and 112 destination zones. Cluster assignments, the zone registry, zone assignments, and boundaries remain in staging. The geo, price, and promotion tools are one-shot against the pre-integration baseline and refuse to rerun against the promoted data. Reference prices are unverified and supply no evidence for price bands or strict budget. Walking access is unverified.


### R01148 enrichment promotion rehearsal — 2 Dec 2026

On feature/restaurant at 41871fc, the read-only rehearsal revalidated owner batch cd9fa7e6bb56 and reproduced the six staging artifacts byte for byte. Both append targets failed the exact-header requirement. Their schema versions and column headers match, but staging uses source=working_sheet_import and live data uses source=Member 2 enrichment. No owner token was issued. The diagnostic appends ran only in an external, disposable copy.

Java loaded 2,248 restaurants with zero skipped, 154 approved items and one profile. R01148 had 26 eligible MAIN rows, listed RM36–258, P4/P5 and a payable estimate of RM39.60–283.80 with PARTIAL charge certainty and payableFormulaVerified=false. RM40, RM60, RM100 and RM200 yielded 1, 8, 12 and 21 affordable MAIN rows out of 26. The first three were LIMITED_MATCH and RM200 was STRONG_MATCH. Strict search returned these as unconfirmed alternatives because taxes remain unconfirmed. The stored R01148 reference of RM80–160 supplied no evidence. All 997 reference-only evaluations returned UNKNOWN, as did the other 996 REF outlets with the menu joined.

The copied-data Maven suite ran 312 tests (307 passed, one failed, four opt-in skips). EnrichmentEndpointTest.datasetInfoCarriesEnrichmentCoverage expects zero price items and observed 154. No existing Java tests were edited. Python passed 174 tests (143 collection, 31 integration), including six synthetic promotion tests, and Node passed three. All 55 protected paths and hashes matched the before/after audit. No live apply, tag, commit or push occurred. See the [promotion guide](../collection/PROMOTION.md) and local R01148 plan for the blocked gates and proposed hashes.


### R01148 promotion rehearsal cleared — 2 Dec 2026

The R01148 dry run passed all required gates on feature/restaurant at 41871fc. Promotion compares schema name/version and columns, ignores the source value and preserves both live schema lines. The dataset coverage test now derives item and profile counts from the configured files. Maven passed 307 tests against current data (311 total, four skips) and 308 against the simulated append (312 total, four skips), with zero failures in either run. All eight promotion fixtures passed.

The pilot still loaded 154 items and one profile, with 26 eligible MAIN dishes, listed RM36–258, P4/P5 and payable RM39.60–283.80 with partial charge certainty. RM40/RM60/RM100/RM200 yielded 1/8/12/21 of 26 as unconfirmed alternatives. All 997 reference-only rows remained UNKNOWN. All 55 data paths and hashes matched before and after. The dry run issued token 54be90ae6f89. No live apply, tag, commit or push occurred.


### Restaurant detail display checkpoint — 2 Dec 2026

On feature/restaurant at 63c3b74, GET /api/restaurants/{id} gained zoneName, priceLabel and priceIsReference using the search display helpers. The unwrapped stored row and enrichment block retain their existing fields. Detail uses a blank zone name for Z99 or an unrecognized zone ID. R00649 displays its approximate reported spend, while R01148 displays the promoted RM36–258 menu range and keeps the stored reference price in the original raw fields.

Offline Maven passed 311 tests (315 total, four opt-in skips, zero failures), including all four new detail display tests and all 11 unchanged RestaurantControllerTest tests. The before/after SHA-256 of restaurants.txt was a297c542965e2ae9b5b4de5c4c5c3f2298e290397a7cc3692dadbf273e607ea0, and all 55 data paths and hashes matched.


### Wave 1 network audit, contacts and cluster handoff — 3 Dec 2026

On feature/restaurant at b142e47, all 40 protected data files matched before and after (excluding data/dryrun and .bak files). The restaurants.txt SHA-256 is a297c542965e2ae9b5b4de5c4c5c3f2298e290397a7cc3692dadbf273e607ea0. Overpass failed, and the public OSM API returned versioned records for all 2,248 outlets. Of 257 phone-tag records, 231 passed quality checks including three in the ten-outlet batch. The OSM contact review token is `8e30f66915cb`. The Java rehearsal loaded 231 contacts from a disposable data copy. No approval, production write or Wave 1 promotion token was generated. No outlet or menu capture ran because the only available host approvals cover the excluded R01148 pilot. Media and item-price collection remain pending.

The finalized cluster check found 2,248 assignments in 367 clusters, a maximum diameter of 299.201001 m, zero mapped major-road crossings and 30 clusters spanning zones. The original R01272 waiver remains in force. Walking access is unverified. The cluster dry run issued `c4f0dd237113` for separate owner confirmation. See [Restaurant fields for Members 1 and 4](../integration/RESTAURANT_FIELDS_FOR_MEMBERS.md). Offline Maven passed 313 tests (318 total, 5 skipped), Python passed 187, and Node passed three. No Git staging, tag, commit or push occurred.


### Wave 1 scale run — 3 Dec 2026

The current data matched Wave 1 promotion receipt `2fdcd92c7af8` on all 56 files. Prompt 6 kept the published 231 contacts and checked 175 unique Wave 1 rows (eight duplicate queue entries omitted), the next 100 Wave 1b rows, and 20 recovered OSM candidates outside those queues. The Malaysian 011 validator correction recovered 21 of 26 previously held phone candidates. The cumulative review token is `ee7af348d759`. Java loaded 252 contacts in a disposable simulation. No owner approval or promotion token was generated, and live data was unchanged.

Official capture remains pending. Existing approvals cover only the R01148 pilot, and menu, media, and range-only stages gained zero rows. Python passed 188 tests and Node passed three. Maven ran 318 tests with 312 passed, five skipped, and one failure. `EnrichmentEndpointTest.datasetInfoCarriesEnrichmentCoverage` expects zero contacts and live data has 231. See the local Wave 1 coverage audit, per-outlet outcomes and host proposals.


### Wave 1 Version 1 authorised collection — 3 Dec 2026

Gate A passed (Maven 314 passed, 6 skipped, Python 194 passed, Node three passed). The nine-outlet proof passed and the authorised HTML run ended after 27 outlets across 10 distinct URLs. One collective review token `8986a3427fb4` covers 19 validated branch facts. Names-only and reference observations stay separate. No confirmed dine-in prices, hosted assets or new approvals. The Java simulation was token-free and all 56 live data files were unchanged. See collection_work/wave1/v1_staging for source outcomes, the cumulative review package and the PDF audit.


### R2 web-menu pre-promotion verification - 3 Dec 2026

On feature/restaurant at 0c2221c, all 56 production data files matched preflight. The unsigned web evidence package contains 126 rows and uses token bacae918e047. The existing Tier B review yields 20 eligible dishes for Makamakan (21 variant rows) and 13 for Nero Nero in the disposable Java scenario. All portions unknown yielded zero eligible main dishes. Makamakan appears as an unconfirmed strict-budget alternative at RM25 and RM50. Neither outlet appears with confirmed charges. Nero remains UNDATED and Makamakan carries PDF modification metadata only. Producer batches 008 and 009 were verified and queued. See docs/collection/R2_WEB_MENU_REVIEW.md. No owner approval or promotion token was issued.
