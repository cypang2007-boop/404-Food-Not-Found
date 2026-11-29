# ILMUCode task — Member 2, Phase 3b (Deduplication + permanent restaurant IDs)

Read this whole file first, then docs/ilmucode/MASTER_RULES.md (rules 1–17) and
docs/MEMBER2_IMPLEMENTATION_PLAN.md Sections 11 and 12. Work only on Phase 3b. Do not commit.
Before writing any code, list every file you plan to create or modify and wait for my OK.
Do NOT edit docs/MEMBER2_IMPLEMENTATION_PLAN.md, Restaurant.java, RestaurantManager.java,
RestaurantController.java or other members' files.

## Input (from Phase 3a)
data/candidates_accepted.txt (2261 rows, identity = osmKey). Read it with BufferedReader +
TxtCodec; reuse OsmCandidate or a small reader — do not re-parse the raw Overpass file.

## Objective
1. Find the same physical outlet mapped twice (different OSM elements) and handle it safely.
2. Give every outlet a permanent ID (R00001, R00002 …) that NEVER changes when the dataset is
   rebuilt or refreshed. Member 3's reviews will point at these IDs, so a wrong ID = reviews on
   the wrong restaurant. Array position must never be the ID.

## Files to create (backend/src/main/java/com/foodnotfound/)
1. util/TextNormalizer.java — normalize(name): lower-case, trim, remove punctuation, collapse
   spaces, strip the words "restoran", "restaurant", "kedai makan", "cafe", "café", "kafe",
   "sdn bhd", "enterprise". similarity(a, b): 1 - levenshtein/maxLength (write Levenshtein
   yourself with a 2-D int array).
2. util/RestaurantSorter.java — hand-written, stable MERGE SORT for candidate arrays, with
   sort modes as String constants ("LATITUDE", "OSM_KEY", "NAME"); compare via a method, no
   Comparator/lambda. (Phase 5 will reuse it for search sorting.)
3. pipeline/Deduplicator.java — plan Section 11:
   - Stage A: sort by osmKey; adjacent equal keys -> keep one (expected 0 here; still tested).
   - Stage B (sweep line, no HashMap): sort by latitude; for each i scan j while
     lat[j]-lat[i] <= 0.00030; for pairs within 30 m (haversine):
     * AUTO_MERGE if normalized names are equal AND distance <= 25 m AND neither is a
       food_court. Keep the record with more filled fields; prefer a NODE's coordinates;
       the loser's osmKey becomes an alias of the winner.
     * DUPLICATE_CANDIDATE if similarity >= 0.8 or one normalized name contains the other,
       AND distance <= 30 m: keep BOTH (both stay searchable), list the pair in
       data/duplicate_review_queue.txt. A human decision in data/duplicate_decisions.txt
       (osmKeyA|osmKeyB|MERGE or KEEP_BOTH|evidence|checkedAt|checkedBy) is applied on rebuild.
     * Same brand (non-empty brand tag) and > 25 m apart -> separate branches, never merged.
     * A food_court and outlets inside/near it are never merged.
   - Thresholds from data/dedup_settings.txt (autoMergeM=25, candidateM=30, similarity=0.8).
4. pipeline/RestaurantIdRegistry.java — plan Section 12:
   - File data/restaurant_id_registry.txt: osmKey|restaurantId|status|firstSeen|lastSeen|aliasOf
     (#schema + header line). Load into arrays sorted by osmKey; lookup by BINARY SEARCH.
   - For each surviving outlet: found -> reuse ID, update lastSeen. Not found -> try
     re-identification (same normalized name within 30 m of a registry record that is now
     missing) -> reuse that ID and record the new osmKey as an alias. Otherwise nextId++
     (format "R%05d", nextId = highest existing number + 1, never reused).
   - Registry rows not seen this build -> status MISSING_IN_SOURCE (kept forever, hidden).
     RETIRED only by a human edit.
   - Merged losers -> registry row with aliasOf = winner's restaurantId.
5. util/DatasetImporter.java — ADD mode "--dedup-and-id" (keep existing modes unchanged):
   read candidates_accepted.txt -> Deduplicator -> RestaurantIdRegistry -> write atomically
   (.tmp then rename; keep previous as .bak):
   - data/candidates_identified.txt = candidates_accepted columns + restaurantId (first
     column) + aliases (;-separated osmKeys)
   - data/restaurant_id_registry.txt, data/duplicate_review_queue.txt
   - append to data/data_quality_report.txt: exact_osm_duplicates, auto_merged,
     duplicate_candidates_flagged, distinct_brands_with_branches, new_ids, reused_ids,
     reidentified_ids, missing_in_source, identified_total
   Sum check: identified_total = accepted − auto_merged (print PASS/FAIL).
6. Create data/dedup_settings.txt and data/duplicate_decisions.txt (header only).
7. Document new file formats in docs/ilmucode/PHASE3B_FILE_FORMATS.md (rule 17).

## Tests (backend/src/test/java/com/foodnotfound/) — small fictional fixtures, no network
- TextNormalizerTest: "Restoran Ali" vs "Ali Restaurant" normalize equal; Levenshtein values.
- RestaurantSorterTest: merge sort is correct and STABLE; empty / one element.
- DeduplicatorTest: same osmKey twice -> 1; "Restoran Ali" node + "Ali Restaurant" way 10 m
  apart -> AUTO_MERGE (node coordinates kept); similar names 28 m -> DUPLICATE_CANDIDATE, both
  kept; same brand 400 m -> 2 records; food_court + stall 5 m -> not merged; a MERGE decision
  in duplicate_decisions.txt is applied.
- RestaurantIdRegistryTest (the most important):
  (1) build twice on the same input -> identical IDs for every outlet;
  (2) remove one outlet, rebuild -> it becomes MISSING_IN_SOURCE, every other ID unchanged;
  (3) add a new outlet -> next ID, old IDs unchanged;
  (4) same outlet re-mapped with a new osmKey (same name, 10 m) -> keeps its old ID + alias;
  (5) shuffled input order -> identical IDs (proves IDs don't depend on array position);
  (6) a missing ID number is never reused.

## Run (from repo root, after mvn -q test passes)
  java -cp backend/target/classes com.foodnotfound.util.DatasetImporter --dedup-and-id
  (run it TWICE and confirm restaurant_id_registry.txt is identical after the 2nd run)

## Report back
Files changed; mvn -q test; real-run numbers: auto_merged, duplicate_candidates_flagged (list
the first 15 pairs: names + metres), branches kept separate, new_ids, identified_total, sum
check, and the result of the run-twice ID stability check.
