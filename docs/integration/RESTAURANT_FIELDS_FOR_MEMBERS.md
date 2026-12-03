# Restaurant fields for Members 1 and 4

Verified 3 Dec 2026 against the local Spring Boot app and production data on feature/restaurant.

## Endpoints

- POST /api/restaurants/search accepts a SearchCriteria JSON body. GET /api/restaurants accepts zoneId, categoryId, page and pageSize. Both return a SearchResult with a results array and separate closeMatches, alternatives and unconfirmedAlternatives arrays. Each match has restaurantId, zoneId, zoneName and priceLabel as strings, and priceIsReference as a boolean.
- GET /api/restaurants/{id} returns a flat restaurant record plus an enrichment object. address, coordBasis, website and openingHoursRaw are strings. lat and lon are JSON numbers in decimal degrees, using the same names as /api/origins and nearest-gate input. zoneId, zoneName, priceLabel and priceIsReference are also present.
- Detail exposes contacts and media metadata. enrichment.contacts is an array of objects with string type, value and scope. enrichment.storefront is null or an object with string url and credit. enrichment.menu has string completeness, displayMode, officialUrl and checkedAt, plus pages containing integer index and string url and type. GET /media/<path> serves eligible hosted bytes.
- GET /api/dataset/info exposes integer rowCount, skippedCount, enrichmentContacts, enrichmentMenuAssets, enrichmentStorefrontPhotos, enrichmentPriceItems and enrichmentPriceProfiles, plus the attribution string.

## Observed examples

Detail outlet with a stored address, website and hours:
~~~json
{"restaurantId": "R01106", "address": "Petaling Jaya", "lat": 3.0866961, "lon": 101.6468578, "coordBasis": "NODE", "website": "https://www.mcdonalds.com.my/", "openingHoursRaw": "24/7", "zoneId": "Z029", "zoneName": "Seksyen 1", "priceLabel": "Price unknown", "priceIsReference": false}
~~~

Search and browse returned the same display fields for R01148:
~~~json
{"restaurantId": "R01148", "zoneId": "Z097", "zoneName": "Bukit Bandaraya", "priceLabel": "RM 36.0–258.0", "priceIsReference": false}
~~~

R01148 detail media/contact state and dataset totals:
~~~json
{"detail": {"contacts": [], "storefront": null, "menu": {"completeness": "UNKNOWN", "displayMode": "", "officialUrl": "", "pages": [], "checkedAt": ""}}, "totals": {"rowCount": 2248, "skippedCount": 0, "enrichmentContacts": 0, "enrichmentMenuAssets": 0, "enrichmentStorefrontPhotos": 0, "enrichmentPriceItems": 154, "enrichmentPriceProfiles": 1}}
~~~

## Cluster and location fields

- Search and browse matches now expose string `clusterId`, `coordBasis` and `address`, and numeric `lat` and `lon`. The existing display fields and result groups keep their meaning.
- Detail adds string `clusterId`, `clusterStatus` and `clusterDatasetVersion`, a top-level `contacts` array using the same items as `enrichment.contacts`, and `storefrontPhoto` as a path or null. Nested `enrichment` and existing location and website fields are still available.
- Dataset info adds integers `clusterCount` and `clusterAssignedCount` and string `clusterDatasetVersion`. Without a published cluster file, counts are zero and cluster fields are empty strings. Existing dataset fields still load.

The finalized staged file maps R01262 to `C300R-001` and leaves its independent destination zone `Z104`. Its location fields are `lat: 3.0720428`, `lon: 101.6526397`, `coordBasis: "NODE"`, `address: "Kuala Lumpur"`. When loaded, the dataset exposes 367 clusters and 2,248 assignments. The staged file uses UTF-8 and the following pipe-delimited format:

```text
#schema=cluster_assignments.v1|source=teamlead-geography
#sourceStatus=DRAFT_NOT_APPROVED_WALKING_UNVERIFIED|previewSha256=8baf70384ce5a2f59730d4268d37b10b971239449fff7e23754a3c6dff16cc0f
#cluster IDs C300R-### are renumbered whenever the map is re-run: a dated snapshot, not a stable key
restaurantId|clusterId|status
R01262|C300R-001|WALKING_UNVERIFIED
```

Backend `ClusterLookup` exposes `getClusterId(restaurantId)`, `getClusterStatus(restaurantId)`, `getMemberIds(clusterId)`, `clusterCount()`, `assignedCount()` and `datasetVersion()`. A missing ID yields empty strings and a missing cluster yields an empty member array.

The approval recorded no 300 m complete-linkage diameter violations and no crossings of the mapped major-road centre-lines. The recomputed maximum was 299.201001 m. Walking and real access remain unverified. There are 30 clusters spanning zones, 13 same-name zone pairs, 17 zone changes and 20 near-edge flips. The geo waiver affected R01272 (Pantai Hillpark, `relation/14659148`) with `HISTORICAL_EMPTY_CURRENT_UNAVAILABLE` evidence. Current-date queries failed, so the waiver relied on the valid empty historical result. The original waiver and wording are included in the promotion plan.

## Consumer notes

- WAY_CENTRE and RELATION_CENTRE are centres. Even NODE is a stored map point. Walking access and actual road access are unverified.
- Address may contain only a city or area. Hours are raw source text. Contacts and menu pages can be empty and storefront can be null.
- Show priceLabel as returned and use priceIsReference for estimate styling. Reference prices are unverified and supply no band or strict-budget evidence.
- Keep zones and clusters independent. IDs `C300R-###` can change with a new cluster run. Persist `clusterDatasetVersion` with any stored `clusterId`.

## Message for Member 4

```text
The finalized cluster file has 2,248 restaurant assignments across 367 clusters.
Use clusterId for cluster membership and zoneId for each outlet’s destination zone.
Read clusterDatasetVersion from detail or dataset info and store it alongside clusterId.
A blank clusterId means no assignment is available in the loaded dataset.
The checks cover a 300 m straight-line diameter and mapped major-road centre-lines.
Walking access is unverified, and cluster IDs may change with a later dataset version.
```
