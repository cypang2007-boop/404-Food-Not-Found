# Frontend API integration

The following is the frontend adapter’s proposed contract. The team’s shared contract is in `../docs/TEAM_API_CONTRACT.md`. Restaurant discovery, detail and cuisine routes are implemented on the restaurant integration branch. All paths below are relative to `/api`. IDs must remain consistent across modules.

| Owner | Method and path | Request | Expected response and pending confirmation |
|---|---|---|---|
| Member 2 | GET /restaurants | Optional `limit`, `cuisine`, `maxBudget`, `minimumRating` | Active outlets with a valid supplied price range, as an array. |
| Member 2 | GET /restaurants/cuisines | None | Cuisine strings from the active dataset. |
| Member 2 | POST /restaurants/search | keyword, radiusKm, cuisines, maxBudget, minimumRating, minPriceRM, maxPriceRM, maxPriceExclusive | Grouped exactMatches, closeMatches, alternatives with matchExplanation where applicable. |
| Member 2 | GET /restaurants/{id} | Restaurant ID | Restaurant object with price provenance, zone and cluster IDs, and photo attribution. Legacy id and destinationArea remain available. |
| Member 2 | GET /restaurants/{id}/external-rating | Restaurant ID | Source, numeric value, optional count and sourceUrl. Confirm endpoint or inline details. |
| Member 2 | GET /restaurants/{id}/menu | Restaurant ID | Summary, source and URL. Confirm endpoint or inline menu. |
| Member 3 | GET /restaurants/{id}/reviews | Restaurant ID | Array or `reviews`, with reviewer, rating, timestamp and optional comment and photo URL. |
| Member 3 | POST /restaurants/{id}/reviews | userId, restaurantId, starRating, optional comment | Created review or 204. Confirm photo encoding and limits before enabling multipart in live mode. |
| Member 3 | POST /transport/public | origin, destination | summary, steps, optional estimatedDurationMinutes and directionsUrl. Confirm route fields and unavailable behavior. |
| Member 4 | GET /carpools and GET /carpools/matches | Matches use destinationArea, departureDateTime and userId | Array or `groups`. Confirm field names and list endpoint availability. |
| Member 4 | POST /carpools | userId, destinationArea, departureDateTime, preferredGroupSize | Created group or request ID. Confirm IDs and group metadata retrieval. |
| Member 4 | POST /carpools/{id}/join and /leave | userId | Updated group or 204. Confirm conflict status and return shape. |
| Member 4 | GET /carpools/{id}/members | Group ID | Group metadata plus members, or member array. Confirm identity and status fields. |
| Member 4 | GET and POST /carpools/{id}/messages | GET userId query, POST userId and message | GET array or `messages`; POST created item or 204. Confirm timestamp and sender fields. |
| Member 4 | POST /ai/interpret-carpool | text | Editable destinationArea, departureDateTime, preferredGroupSize. Confirm URL and payload. |

Date and time inputs for rides use Malaysia local time without an offset as proposed. API errors preferably include a JSON `message`. A conflict uses HTTP 409. Live credentials and provider calls belong on the backend.
