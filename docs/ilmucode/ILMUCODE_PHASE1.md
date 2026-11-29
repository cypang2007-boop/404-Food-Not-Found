# ILMUCode task — Member 2, Phase 1 (Geography foundation)

Read this whole file first, then docs/MEMBER2_IMPLEMENTATION_PLAN.md (v1.2, Sections 0.5, 10, 20).
Work only on Phase 1. Do not commit. When finished, print the report described in step 5.

## A. Master rules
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
## B. Repo facts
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

## C. Input prepared by the student
- data/raw/um_compounds.geojson — overpass-turbo GeoJSON export of exactly 4 relations
  (4046604 UM, 14114109 KK13, 17087779 KK9, 13327861 UMMC/PPUM). If the file is missing,
  or contains a relation id other than these four, STOP and tell me. Ignore any non-relation
  feature (e.g. Point/way) but list it in the report.

## D. Phase 1 instructions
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
