# HANDOVER — Member 2 Food Discovery Engine

**Purpose:** the one place for *changing* facts: execution status, test counts, dataset statistics, known issues. Stable rules live in `AGENTS.md` and the framework; approvals live in `docs/MEMBER2_IMPLEMENTATION_PLAN.md` §0.8.
**Last updated:** 30 Nov 2026 16:55 MYT (after the KI-1 fix, before Stage 2). **Update after every run.** Status words: *Reported* = stated by ILMUCode, not re-run by Claude; *Read* = Claude opened the file.
**Branch:** `feature/restaurant`. Last docs commit before this file: `039a529`. Nothing in this file is committed until the owner commits it.

## 1. Execution status

| Phase | Approval | Status | Evidence |
|---|---|---|---|
| 0–3b | Done | Reported complete: 2,403 raw → 2,261 accepted → 2,248 identified | Committed `b16ab2a` (IDs); 4 duplicate pairs await owner decisions |
| 3c Stage 1 / R2 dry run | Done | Reported complete (dry run only) | `data/dryrun/phase3c_dryrun_report.txt` (Read) |
| **3c Stage 2 production export** | **Approved 30 Nov** | **NOT EXECUTED.** `data/restaurants.txt` does not exist. | Prompt: `docs/ilmucode/ILMUCODE_PHASE3C_STAGE2.md` |
| 3d zones | Phase approved; no zone approved | Not started | `destination_zones.txt` = Z99 placeholder |
| 3e prices | Phase and 40 + 15 sample approved | Not started | every outlet PX; `menus.txt` header only |
| R3 refinement | Proposal only | Not started | `docs/PHASE3C_R3_REFINEMENT_PROPOSAL.md` |
| 4 | Approved once Stage 2 is stable | Not started | — |

## 2. R2 dry-run statistics (Read from the report; dry run, not production)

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
| Card labels 0 / 1 / 2 / 3 / 4 / 5 | 742/437/585/398/25/61 → **0 / 1,089 / 577 / 433 / 67 / 82** |
| Rows changed vs run 1 | 82 (categoryIds differ) |
| Keyword conflicts | 2 (R00176 Komugi Japanese Bakery; R00014 Mokky's Pizza & Coffee Bukit Tunku) |
| Zones / prices | 2,248 Z99 / 2,248 PX |
| Tests | **165, 0 failures (Reported by ILMUCode after the KI-1 fix; not re-run by Claude).** Earlier: 161 (R2), 134 (Stage 1). |

## 3. Known issues

| ID | Issue | Impact | Owner / next step |
|---|---|---|---|
| KI-1 | **Mapping-row defect: FIXED 30 Nov (uncommitted).** `cuisine_mapping.txt` lines 29, 31, 32, 55, 56 had 6 fields (rule IDs M40/M42/M43/M47 leaked into dish values and card labels for 55 outlets); `name_keyword_mapping.txt` R09–R13 had 7 fields. Found by Claude; fixed by ILMUCode. Loaders now reject and count wrong-field-count rows; the report prints `mapping_rows_rejected_wrong_field_count` (must be 0). | Claude checked the files directly: all cuisine rows have 7 fields, all keyword rows 8; no zero-width characters in `data/` or `backend/src`; 0 rule-ID tokens in dish/cuisine/label columns; exactly 55 rows differ from the pre-fix dry run (`data/dryrun/run2/`), 0 `categoryIds` changes; headline unchanged (1,524 / 724); ID-set check PASS; tracked protected files show no diff against HEAD; `data/restaurants.txt` still absent. | Resolved. Keep the field-count guard in every future mapping change (R3 included). The 165-test result is still ILMUCode's report. |
| KI-2 | Option B (generic Chinese/Indian → C01) and V5 labels not yet acknowledged by the team lead. | Display wording may change. | Owner → team lead |
| KI-3 | 4 duplicate pairs awaiting owner decisions; 2,248 not independently proven unique. | Possible duplicate cards. | Owner |
| KI-4 | R3 decisions: Secret Recipe option A or B, 2 keyword conflicts, tag and keyword batches. | None until R3 is approved. | Owner |
| KI-5 | `AiHelper` signature, exceptions and logging unread. | Phase 8 dependency. | Verify just before Phase 8 |
| KI-6 | `ReferencePointService.MAX_COVERAGE_RADIUS_KM = 5.0` unused. | Latent trap if someone wires it in. | Remove or externalise later (low priority) |
| KI-7 | Working tree has ILMUCode's uncommitted Phase 3c files and `.bak` files. | Do not commit `.bak` files or `data/dryrun/`. | Owner at Stage 2 commit |

## 4. How to update this file

After each ILMUCode run: set the phase row, paste the real test count and exit code, the acceptance results, the SHA-256 table result, and any new known issue. Keep only current numbers here; do not copy them into the framework or `AGENTS.md`.
