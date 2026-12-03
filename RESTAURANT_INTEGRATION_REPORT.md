# Restaurant integration report

## Branch and baseline

- Branch `restaurant-integration`, based on fetched `origin/main` at `829dd12`. The branch is in a separate worktree. The original worktree had a pre-existing deletion of `backend/src/main/resources/config.example.properties`.
- Baseline Maven verification passed with one health test. This main commit contains scaffold implementations for several team-owned live features. The report identifies which paths could be exercised.
- Git history on the integration branch records the implementation.

## Dataset reconciliation

| Measure | Count |
|---|---:|
| Master restaurant rows | 2,248 |
| Eligible outlets imported for identity and historical lookup | 2,248 |
| Outlets shown in discovery | 1,034 |
| Confirmed duplicate physical rows removed | 0 |
| Confirmed permanently closed master rows excluded | 0 |
| Campus exclusions supplied separately in the map | 52 |
| ID-matched pricing rows accepted from the two pricing inputs | 1,034 |
| Accepted ID-matched rows with outlet pricing evidence | 1,020 |
| Accepted ID-matched rows already supplied as chain references | 14 |
| Additional branches assigned inherited pricing | 1 |
| Restaurants with no accepted price range | 1,213 |
| Restaurants with a saved named zone and road-screened cluster | 2,248 |
| Restaurants missing a saved zone | 0 |
| Distinct candidate zones and road-screened clusters | 112 zones and 367 clusters |
| Branch photographs verified and usable at import | 4 |
| Representative chain photographs | 0 |
| Restaurants using neutral placeholders | 2,244 |

`restaurants.txt` in Downloads is the accepted OSM roster. The importer verifies each outlet's ID, name and coordinates against the supplied map and uses the map's exclusion list. The radius is measured from the map's named UM KL Gate reference G01 (3.118731, 101.662779). The farthest imported outlet is 7.58 km from that reference. All source IDs remain available. A closed restaurant fixture verifies that an identifiable closed outlet remains addressable by ID and is excluded from discovery.

Prices use restaurant IDs with corroborating names. The 109-row update takes priority over the known-price file if a valid record overlaps. Price bounds, evidence notes, check dates, statuses, sources and confidence values come from the inputs. The Baskin-Robbins branch on Jalan Telawi inherits the representative Malaysia scoop range after checking the branch listing and menu applicability. Discovery now uses the two supplied pricing files and requires a valid sourced range for that outlet's ID. The inherited branch and outlets without a supplied range are excluded from discovery. The original IDs remain available to backend historical lookups.

The supplied zone export is marked `DRAFT_NOT_APPROVED_WALKING_UNVERIFIED`. It provides 1,036 polygon assignments and 1,212 approximate locality catchments. The application displays those names and retains the draft flag and assignment method. The existing ride interface receives the destination name, while the cluster ID is available separately through the API. Cluster geometry and road screening come from the export. The integration did not calculate either.

## Implementation files

| File | Purpose and compatibility |
|---|---|
| `scripts/integrate-restaurants.mjs` | Reproduces the validated TXT snapshot and per-ID issues from the source files. It reads the supplied data in place. |
| `backend/src/main/resources/restaurant-data/restaurants.txt` | Packages a single restaurant snapshot with the Spring Boot application, with OSM attribution. |
| `data/restaurant-integration-issues.txt` | Lists each rejected price, unresolved branch price candidate, and missing photo by restaurant ID. |
| `data/restaurant-chain-price-approvals.txt` | Records the checked evidence for the one additional inherited chain range. |
| `data/restaurant-profile-photos.txt` | Records each verified photo's outlet, file, source, licence, attribution and check date. |
| `backend/src/main/java/com/foodnotfound/model/Restaurant.java` | Adds dataset fields while retaining the original properties and setters. |
| `backend/src/main/java/com/foodnotfound/service/RestaurantDataset.java` | Loads the UTF-8 TXT resource into a Java array once at service startup. |
| `backend/src/main/java/com/foodnotfound/service/RestaurantManager.java` | Adds ID lookup, cuisine options, and search using arrays and counters. The maximum-budget check still evaluates the upper bound. The dedicated range filter evaluates overlap. |
| `backend/src/main/java/com/foodnotfound/controller/RestaurantController.java` | Keeps the array response at the existing list endpoint and adds the search, detail and cuisine routes used by the frontend. |
| `scripts/export-browser-catalog.mjs`, `frontend/data/restaurants.json` | Generate and serve the same priced roster for Demo mode and live discovery fallback. |
| `frontend/api.js` | Connects the live cuisine route and allows the home page to request only its three displayed listings. |
| `frontend/food.js` | Adds dataset-backed cuisine and interval controls, displays price and zone, and renders results in batches. It keeps the detail, review, menu and trip controls. |
| `frontend/ui.js` | Displays photo credits within the existing lazy image and fallback layout. |
| `frontend/mock-api.js` | Supports the new interval form in Demo mode using its existing fictional data. |
| `frontend/js/app.js` | Displays restaurant data on the existing alternate Discover screen and paginates cards while preserving its action buttons. |
| `frontend/js/plan.js` | Passes the supplied destination name into the existing outing planner, with its original address lookup as a fallback. |
| `backend/src/test/java/com/foodnotfound/RestaurantIntegrationTest.java` | Verifies roster integrity, closure behavior, API compatibility, provenance, and combined filtering. |
| `frontend/README.md`, `frontend/API_CONTRACT.md` | Document the live startup and additive restaurant fields. |
| `RESTAURANT_INTEGRATION_REPORT.md` | Records counts, evidence, checks and remaining work. |

## Verification

- Maven `verify` passed with eight tests and zero failures. The seven integration tests cover full roster capacity, distinct branches, numeric price boundaries, unknown prices, chain provenance, a closed fixture, case-insensitive cuisine matching, combined filtering, zone metadata, photo metadata and the review read endpoint.
- Browser checks on the final interface verified the cuisine and price dropdowns, distance, combined filters, reset, and the 1,034-outlet catalog on Live desktop and Demo mobile. Earlier regression checks covered restaurant details, photo attribution and fallback, ride prefill, Demo ride joining and chat, and the transit page.
- Local HTTP checks passed for review write/read, carpool request create/list, and the transit directions fallback. The branch retains the existing live review and carpool controllers. Live authentication, favourites, history, group matching and chat, and live AI endpoints are incomplete in this `origin/main` backend. Live Places and Maps Embed were not tested with credentials. These team modules require their existing feature-branch integrations before end-to-end live verification. Review photo uploads and persistent reviews are also absent from the baseline.

## Remaining data work

- The two source ranges with a zero lower bound, R00274 and R01308, are affordability bands. The app displays them as “Up to RM20”. All 1,034 rows from the two pricing inputs matched the master by ID and name.
- There are 242 duplicate-name price candidates requiring branch applicability checks. The per-ID issues file identifies their representative records.
- There are 2,244 outlets with no verified reusable photograph in the manifest. Four branch photos were matched and checked. Photo provider rate limits prevented validating two additional candidates. No paid Places calls or billing changes were made. The app uses placeholders until verified metadata is added.
- Menu photographs remain a later phase. Menu endpoints and photo storage for other features retain their existing interfaces.

To regenerate from the repository root, run `node scripts/integrate-restaurants.mjs <source-directory> <zone-export.json>`. The source directory supplies the master TXT, pricing inputs, duplicate-name file and HTML. The output is deterministic for the same source files and manifests.

OpenStreetMap data is attributed to its contributors under ODbL. The photograph manifest references [Ho Kow Hainam Kopitiam](https://commons.wikimedia.org/wiki/File:Jalan_Balai_Polis_KL_2.jpg), [Kedai Kopi Lai Foong](https://commons.wikimedia.org/wiki/File:Lai_Foong_Restoran,_Jalan_Tun_H.S._Lee_(2022-05).jpg), [Ah Niu](https://commons.wikimedia.org/wiki/File:Ah_Niu_Damansara_Jaya_1.jpg) and [Lin Li Xiang](https://commons.wikimedia.org/wiki/File:Lin_Li_Xiang_Damansara_Jaya_1.jpg).
