# ILMUCode task — Member 2, Phase 3a (Parse, validate, geographic filtering)

Read this whole file first, then docs/ilmucode/MASTER_RULES.md (rules 1–17) and
docs/MEMBER2_IMPLEMENTATION_PLAN.md Sections 0.5 (incl. A16), 0.6, 0.7, 10 and 20.
Work only on Phase 3a. Do not commit. Before writing any code, list every file you plan to
create or modify and wait for my OK. Do NOT edit docs/MEMBER2_IMPLEMENTATION_PLAN.md,
Restaurant.java, RestaurantManager.java or RestaurantController.java in this phase.

## Already done (reuse, do not rewrite)
- Phase 1: ReferencePoint/ReferencePointService (getCoverageOrigins), CompoundBoundary
  (contains, distanceToEdgeKm), GeographyUtils, data/campus_boundary.txt, DatasetException.
- Phase 2: data/raw/overpass_20261130_0000.txt (2403 records), DatasetImporter (run from repo
  root; data/ paths relative to root), APIServiceException.

## Objective
Turn the raw Overpass file into three honest lists — ACCEPTED candidates, MANUAL_REVIEW, and
REJECTED (with a reason) — plus a quality report. No dedup, no IDs, no categories yet
(Phases 3b/3c). Identity in this phase = osmKey ("node:123", "way:456").

## Facts about the real raw file (verified)
- Tab-separated, first line is the header with "@" names:
  @type @id @lat @lon name name:en name:ms name:zh alt_name brand amenity shop cuisine
  diet:halal diet:vegetarian addr:housenumber addr:street addr:suburb addr:city addr:postcode
  opening_hours website contact:website check_date
  → find columns BY HEADER NAME, never by fixed position.
- Values containing special characters are wrapped in double quotes, and a quoted value can
  contain tabs AND newlines (real example: PIDEZZA, node 11335014669, website spans 3 lines).
  "" inside quotes means one literal quote. Line endings may be LF or CRLF.
  → The parser must read character by character (or line by line, joining lines while a quote
  is still open). Counting physical lines is NOT the record count. Expected: 2403 records
  (node 2216, way 181, relation 6) — use this as a test against the real file.

## Files to create (backend/src/main/java/com/foodnotfound/)
1. pipeline/OsmCandidate.java — one raw record: osmType, osmId, osmKey(), lat, lon, coordBasis
   (NODE / WAY_CENTRE / RELATION_CENTRE), name (fallback name:en, then name:ms), altNames,
   brand, amenity, shop, cuisineRaw, dietHalal, dietVegetarian, address (join housenumber,
   street, suburb, city, postcode with ", " skipping blanks), openingHoursRaw, website
   (website, else contact:website), checkDate. Encapsulated, Javadoc, toString(), equals() by osmKey.
2. pipeline/OsmCsvParser.java — parse(String path) -> OsmCandidate[] + getCount();
   handles quotes, "" escapes, tabs/newlines inside quotes, CRLF; grows the array with
   System.arraycopy; malformed records counted (getMalformedCount), not crashing.
3. pipeline/GeoStatusClassifier.java — implements plan Section 10.3 / decision A16 exactly:
   - INVALID_COORDINATES if lat/lon missing, 0/0, or outside lat 2.9–3.4 / lon 101.4–101.9.
   - Check ALL compounds first (never "first polygon wins"): inside any, or min edge distance
     <= onBoundaryM -> EXCLUDED "INSIDE_OR_ON_COMPOUND:<relationId>".
   - else min edge distance <= reviewBufferM -> MANUAL_REVIEW "NEAR_COMPOUND_EDGE:<relationId>:<m>".
   - else coordBasis != NODE and min edge distance <= centroidReviewM -> MANUAL_REVIEW
     "APPROX_CENTRE_NEAR_EDGE:<relationId>:<m>".
   - then distance to coverage origins: min over getCoverageOrigins() of haversine >
     radiusKm (+1e-9) -> REJECTED "OUT_OF_RANGE:<km>" (record nearest origin + km for accepted).
   - Missing name (after fallbacks) -> REJECTED "MISSING_NAME" (keep counting it).
   - A decision in data/boundary_review_decisions.txt (osmKey|INCLUDE/EXCLUDE|evidence|
     checkedAt|checkedBy) overrides MANUAL_REVIEW: INCLUDE -> ACCEPTED, EXCLUDE -> EXCLUDED.
   - Reads thresholds from data/geo_settings.txt (onBoundaryM=1, reviewBufferM=15,
     centroidReviewM=60). Never hardcode them. Missing file -> DatasetException.
4. pipeline/QualityReport.java — counters + write(path) with PrintWriter.
5. util/TxtCodec.java — escape/unescape for | ; \ and newlines (plan Section 20).
6. util/DatasetImporter.java — ADD mode "--from-raw <file>" (keep existing modes unchanged):
   parse -> classify -> write atomically (.tmp then rename):
   - data/candidates_accepted.txt  osmKey|name|lat|lon|coordBasis|amenity|shop|cuisineRaw|brand|
     address|openingHoursRaw|website|dietHalal|dietVegetarian|nearestOriginId|nearestOriginKm|
     minCompoundEdgeM   (header line + #schema line; TxtCodec escaping)
   - data/manual_review_queue.txt  osmKey|name|lat|lon|reason|nearestCompound|edgeDistanceM
   - data/rejected_restaurants.txt osmType|osmId|name|reason
   - data/data_quality_report.txt  key=value: raw_records, nodes/ways/relations, malformed,
     missing_name, invalid_coordinates, excluded_by_compound (per relation id), manual_review,
     out_of_range, accepted, edge-distance bands for outside points (0-5, 5-10, 10-15, 15-30,
     30-60 m), accepted per nearest origin (G01..G07), has_cuisine_tag count
   - data/dataset_metadata.txt key=value: generatedAt, rawFile, osmBase (from the _meta file),
     geometryStatus=OSM_SUPPORTED, compounds=4046604,14114109,17087779,13327861, settings used,
     attribution="© OpenStreetMap contributors, ODbL"
   Check: raw_records = accepted + manual_review + all rejected/excluded (print PASS/FAIL).
7. Create data/geo_settings.txt (3 key=value lines + # comment) and
   data/boundary_review_decisions.txt (header line only).
8. Document every new file format in docs/ilmucode/PHASE3A_FILE_FORMATS.md (rule 17).

## Tests (backend/src/test/java/com/foodnotfound/)
- OsmCsvParserTest: quoted field with tab and newline; "" escape; CRLF; header by name
  (columns reordered still works); malformed row counted; REAL raw file parses to 2403
  records with 2216/181/6 by type and 0 missing lat/lon.
- TxtCodecTest: round trip of  a|b;c\d<newline>e
- GeoStatusTest (real campus_boundary.txt + reference_points.txt):
  inside UM -> EXCLUDED; exactly on a KK9 vertex -> EXCLUDED; ~5 m outside KK9 -> MANUAL_REVIEW;
  14.9 m outside -> MANUAL_REVIEW; 15.1 m outside -> ACCEPTED (if within 5 km);
  inside the UMMC hole (UM land) -> EXCLUDED via UM; inside UMMC -> EXCLUDED;
  way centre 40 m outside -> MANUAL_REVIEW; > 5 km from every origin -> OUT_OF_RANGE;
  INCLUDE decision turns a MANUAL_REVIEW record ACCEPTED; reviewBufferM=10 in a temp
  settings file makes the 14.9 m point ACCEPTED (proves no hardcoded 15).
  Build "x m outside" points by moving perpendicular from a real edge using metres->degrees
  (lat: m/110574; lon: m/(111320*cos(lat))) and document how each point was chosen.

## Run (from repo root, after mvn -q test passes)
  java -cp backend/target/classes com.foodnotfound.util.DatasetImporter --from-raw data/raw/overpass_20261130_0000.txt

## Report back (plain numbers, no guessing)
Files changed; mvn -q test result; then from the real run: raw records, accepted,
manual_review, excluded per compound, out_of_range, missing_name, invalid_coordinates,
malformed, the edge-distance bands, accepted per nearest origin, and the PASS/FAIL sum check.
List the 10 nearest manual_review records (name, reason, metres) so the student can review them.
