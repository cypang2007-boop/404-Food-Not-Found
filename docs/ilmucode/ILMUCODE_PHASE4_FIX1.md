# ILMUCode — Phase 4 Fix 1 (two corrections after review)

Paste after `MASTER_RULES.md`. Scope: Phase 4 files only. Everything here is pre-approved (AUTONOMY rule). Do not commit.

Claude checked the Phase 4 report against `data/restaurants.txt` on 30 Nov. Two things need changing; everything else in the report is accepted.

## 1. Split "misaligned" into two counters

Claude's check of the real file: all 1,117 "misaligned" rows have a **non-empty value column with a completely empty evidence column** (`mealTypes` 1,117 rows, `dishTypes` 297 rows). **Zero** rows have a non-empty evidence column whose length differs from its value column. So the current counter reports expected R3 work as if it were corruption.

- `ungradedEvidenceRows`: rows where a value column is non-empty and its evidence column is **entirely empty**. Expected until R3. Also report it per column: `ungradedDishRows`, `ungradedMealRows`, `ungradedCategoryRows`, `ungradedCuisineRows`.
- `evidenceMisalignedRows`: rows where the evidence column is **non-empty** but its length differs from the value column. This is real corruption. Expected 0.
- Both cases still load, and every missing entry is still UNKNOWN (no behaviour change). Only the counting and the `/api/dataset/info` fields change.
- Tests: one fixture row for each case, and assert that each case lands in the right counter.

## 2. Card labels: reuse `CardLabelBuilder`, no new label rules

`cardLabelsFromRow` in `RestaurantManager` introduces its own rule (cuisines → dishes → meals, cap 5). That is a second label rule, and it differs from the approved R2 rule. For example, it may drop the "Likely … - not verified" wording for `NAME_INFERRED` cuisines, the format label (Cafe, Quick service…), the factual tags and the "Restaurant" fallback.

- Replace it with `CardLabelBuilder.build(new RestaurantClassifier.Classification(...))`. Build the `Classification` from the stored row fields: categoryIds, categoryEvidence, cuisines, cuisineEvidence, dishTypes, mealTypes, nameHints, factualTags, establishmentType, primaryCategoryId and its evidence, priceBandIds. Do not change `CardLabelBuilder` or `RestaurantClassifier`.
- No schema change. Labels are derived at load, once per outlet, and stored on the in-memory object.
- Tests (fixture):
  - A `NAME_INFERRED` cuisine shows "Likely X - not verified".
  - An outlet with nothing gets exactly ["Restaurant"].
  - No outlet gets more than 5 labels.
- Real-data check (print only, no hard assert, because R3 will change it): the label-count distribution 0/1/2/3/4/5 over 2,248 rows. The approved R2 dry run gave **0 / 1,089 / 577 / 433 / 67 / 82**. Report your numbers. If they differ, list 5 example IDs and why.

## 3. Console

`RestaurantConsole.run(Scanner)` stays parked. No change. Wiring it into the team main menu is a Member 1/4 integration item.

## Report back

Files changed · test total and exit code (baseline 209) · the new `/api/dataset/info` JSON · the label distribution vs R2 · `git status --short` · confirmation that no protected file changed. End with "Awaiting owner review. Not committed."
