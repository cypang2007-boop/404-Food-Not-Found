# ILMUCode task — Member 2, Phase 2 (Real OSM extraction)

Read this whole file first, then docs/ilmucode/MASTER_RULES.md (rules 1–17) and
docs/MEMBER2_IMPLEMENTATION_PLAN.md Sections 0.5, 0.6, 0.7, 9 and 20.
Work only on Phase 2. Do not commit. Before writing any code, list every file you plan to
create or modify and wait for my OK. Do NOT edit docs/MEMBER2_IMPLEMENTATION_PLAN.md.

## Context (already done in Phase 1 — reuse, do not rewrite)
- data/reference_points.txt + ReferencePointService (getCoverageOrigins() = enabled
  BOUNDARY_AND_ORIGIN points; 7 today, never hardcode the count).
- data/campus_boundary.txt + CompoundBoundary, GeographyUtils, DatasetException.

## Objective
Download the real restaurant data from OpenStreetMap (Overpass API) for the union of
5 km circles around every coverage origin, save it untouched as .txt, and report counts.
No filtering, cleaning or restaurants.txt yet — that is Phase 3a.

## Files to create (backend/src/main/java/com/foodnotfound/)
1. pipeline/OverpassQueryBuilder.java
   - buildDataQuery(ReferencePoint[] origins, int count, boolean excludeCompounds) -> String
   - buildCountQuery(ReferencePoint[] origins, int count) -> String
   - Query exactly as plan Section 9.2: [out:csv(...);true;"\t"][timeout:180]; one union
     with, per origin, the 3 selectors (amenity restaurant|fast_food|cafe|food_court|ice_cream,
     shop bakery|pastry|ice_cream, cuisine bubble_tea) using (around:5000,lat,lon); radius
     comes from each origin's radiusKm (km -> metres), not a hardcoded 5000.
   - excludeCompounds=true appends the optional area subtraction from plan Section 9.2
     (areas 3604046604, 3614114109, 3617087779, 3613327861). DEFAULT = false.
   - Count query: same union, [out:json], ending "out count;".
2. api/OpenStreetMapService.java
   - postQuery(String query) -> String using java.net.HttpURLConnection only
     (POST https://overpass-api.de/api/interpreter, body "data=" + URLEncoder.encode(query,"UTF-8"),
     header User-Agent "404FoodNotFound-UM-student-project/1.0", connect timeout 15 s,
     read timeout 200 s, read reply with BufferedReader).
   - HTTP 429 or 504 -> wait 30 s, 60 s, 120 s (3 retries), then throw APIServiceException.
   - Empty body, or a body containing "runtime error" / "rate_limited" -> APIServiceException.
3. exception/APIServiceException.java (custom, Javadoc, same style as DatasetException).
4. util/DatasetImporter.java with main(String[] args):
   - "--fetch-only": load origins via ReferencePointService("../data/reference_points.txt"
     or data/ — follow Phase 1's path convention), run the count query, then the data query.
   - Save raw reply with PrintWriter to data/raw/overpass_<yyyyMMdd_HHmm>.txt (keep the tab-
     separated content exactly as received) and the query text to
     data/raw/overpass_<yyyyMMdd_HHmm>_query.txt. Write to a .tmp file first, then rename.
   - From the count JSON, read "timestamp_osm_base" and the total/nodes/ways/relations with
     indexOf/substring (no JSON library) and save them to data/raw/overpass_<ts>_meta.txt
     as key=value lines.
   - Print a short report: header columns found, data rows, rows by ::type (node/way/
     relation), rows with empty ::lat/::lon (check: ways must have centre coordinates),
     rows with empty name.
   - "--coverage-check": run ONLY count queries twice — (a) main gates only (type MAIN_GATE),
     (b) all coverage origins — and print how many extra elements G06/G07 add (V3 asks for
     actual incremental coverage). Append the result to data/raw/overpass_<ts>_meta.txt.
   - "--compare-exclusion": run the count query with and without excludeCompounds and print
     how many elements the Overpass area subtraction would drop (information only).
   - Catch APIServiceException in main: print a clear message telling the user to use the
     manual fallback (overpass-turbo export, plan Section 9.4) and exit without crashing.

## Tests (backend/src/test/java/com/foodnotfound/) — no network in tests
- OverpassQueryBuilderTest: query contains one (around:...) block per coverage origin and
  3 selectors each; radius uses radiusKm*1000; a 3-origin test file gives 3 blocks (no
  hardcoded 7); ORIGIN_ONLY / disabled points are not included; excludeCompounds=false has no
  "area:" text, =true has all four area ids; count query ends with "out count;".
- A parser test for the count JSON helper using a fixed sample string (indexOf/substring).
- Do NOT call the real Overpass API from unit tests.

## Run (manual, by the student, after tests pass)
  cd backend && mvn -q test && mvn -q compile
  java -cp target/classes com.foodnotfound.util.DatasetImporter --coverage-check
  java -cp target/classes com.foodnotfound.util.DatasetImporter --fetch-only
  (adjust paths if Phase 1 used a different working-directory convention; say so)

## Report back
Files changed, mvn -q test result, then the real-run output: osm_base timestamp, total
elements, node/way/relation counts, rows missing lat/lon, rows missing name, extra elements
from G06/G07, elements the optional area subtraction would drop. If Overpass is unreachable,
say so and stop — do not invent numbers.
