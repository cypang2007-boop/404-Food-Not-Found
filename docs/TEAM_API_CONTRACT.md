# Team API Contract — proposed internal endpoints

Agree request/response JSON and shared IDs before parallel coding.

| Method | Endpoint | Owner | Purpose |
|---|---|---|---|
| DELETE | `/api/auth/account` | Member 4 | Requires the signed-in student's current PIN; removes private account data, leaves active rides, and retains shared ride history and group chats for remaining members |
| GET | `/api/restaurants` | Member 2 | Restaurant records |
| POST | `/api/restaurants/search` | Member 2 | Filters, exact/partial matches |
| GET | `/api/restaurants/{id}` | Member 2 | Restaurant details |
| GET/POST | `/api/restaurants/{id}/reviews` | Member 3 | Retrieve/submit internal reviews |
| POST | `/api/transport/public` | Member 3 | Supported public transit itinerary |
| GET | `/api/transport/directions` | Member 3 | Maps directions fallback |
| POST | `/api/carpools` | Member 4 | Create request |
| GET | `/api/carpools/matches` | Member 4 | Destination/time/capacity matching |
| POST | `/api/carpools/{id}/join` | Member 4 | Join group |
| POST | `/api/carpools/{id}/leave` | Member 4 | Leave and close when empty |
| GET/POST | `/api/carpools/{id}/messages` | Member 4 | Temporary group chat |
| GET | `/api/social/connections` | Member 4 | Friends, friend requests, and shared-ride suggestions |
| GET | `/api/social/profile?studentId=...` | Member 4 | Public profile for self, a ride connection, a friend/request, or a mutually opted-in nearby person |
| POST | `/api/social/friend-requests` | Member 4 | Send a request to a shared-ride connection or mutually visible nearby student |
| POST | `/api/social/friend-requests/{studentId}/accept` | Member 4 | Accept an incoming friend request |
| DELETE | `/api/social/friend-requests/{studentId}` | Member 4 | Cancel an outgoing or decline an incoming request |
| DELETE | `/api/social/friends/{studentId}` | Member 4 | Remove an accepted friend |
| GET | `/api/social/nearby` | Member 4 | Find users sharing the same broad area or within 1 km; never returns GPS coordinates; includes an active shared ride chat ID when available |
| PUT/DELETE | `/api/social/location/...` | Member 4 | Temporary campus-area/GPS presence; the Social UI requests GPS permission on entry and updates only while open; memory-only, 10-minute expiry |

Shared identifiers:
- `restaurantId` must be the same in restaurant records and reviews.
- `userId` must be consistent across reviews and carpool requests.
- Internal `starRating` is compulsory (1–5); comment and photo are optional.
- External ratings are labelled by provider and separate from internal reviews.
- Carpool matching uses destination area and compatible departure time.
- Group closes when all members leave; closed groups reject joins/messages.

## Member 3 — implemented details (Phase 1, live on feature/reviews-transport)

### GET /api/restaurants/{restaurantId}/reviews
Returns all internal reviews for one restaurant (empty array `[]` if none).

```json
[
  {
    "reviewId": "REV1795790134994",
    "userId": "alice",
    "restaurantId": "R001",
    "starRating": 5,
    "comment": "Great food, fast service",
    "photoReference": null,
    "timestamp": "2026-11-27T22:35:34.9944813"
  }
]
```

- `comment` and `photoReference` are `null` when not supplied (star-only review is valid).
- `timestamp` is ISO local date-time, set by the backend.
- Internal reviews only; external Google ratings are NOT included here and must be displayed separately.

### POST /api/restaurants/{restaurantId}/reviews
Request body — `restaurantId` comes from the URL path, not the body:

```json
{ "userId": "alice", "starRating": 4, "comment": "Optional comment" }
```

Responses:
- `200` → the saved review (same shape as above, includes generated `reviewId` and `timestamp`).
- `400` → `{"error": "Rating must be 1-5"}` / `{"error": "userId is required"}` — display the `error` message directly to the user.

### GET /api/transport/directions?origin=XXX&destination=XXX
Both query parameters required, URL-encoded. Public transport guidance with a verified Google Maps transit link.

```json
{
  "origin": "University of Malaya",
  "destination": "SS2 Petaling Jaya",
  "summary": "Public transport guidance (Klang Valley). ...",
  "directionsUrl": "https://www.google.com/maps/dir/?api=1&origin=...&destination=...&travelmode=transit",
  "steps": ["Walk to the nearest bus stop or LRT/MRT station near ...", "..."]
}
```

- `directionsUrl` can be opened directly (`<a href>` or `window.open`) — always available, even when steps are generic.
- `steps` are generic guidance until a verified transit data source is integrated; do not display them as real service numbers or times.
- Estimated journey times are intentionally NOT returned (no verified source yet) — per project rules, do not invent them in the frontend.

### Review photos (Phase 2)

Upload flow (photo is OPTIONAL; a star-only review without photo remains valid):

1. `POST /api/restaurants/{restaurantId}/reviews/photo` — multipart form field `file`. Only jpg/jpeg/png/gif/webp, max 5MB.
   Returns: `{"photoReference": "rev_R001_..._....jpg", "url": "/api/review-photos/rev_R001_..._....jpg"}`
2. Submit the review with `photoReference` set to the returned filename (via the normal POST review endpoint).
3. Display the photo with the review using the returned `url` (`<img src="...">`).

- `GET /api/review-photos/{filename}` — serves the uploaded photo bytes (correct image content type).
- Invalid type/size returns `400 {"error": "..."}`; a review with an invalid photoReference is rejected, so upload first, then submit.

## External reviews via Google Places (team decision, 2 Dec)

Google Places is the ONLY external review source (TikTok/Facebook/Xiaohongshu APIs are not open to
student projects; scraping is out of scope per team discussion). Owner: Member 2 (API integration).
Format agreed below so frontend and Member 3's internal review module stay consistent.

### Expected shape (inside Member 2's restaurant detail response)

```json
"externalRatings": {
  "provider": "google",
  "rating": 4.3,
  "count": 250,
  "externalReviews": [
    { "author": "John D.", "text": "Great nasi kandar, generous portion.", "relativeTime": "2 months ago" }
  ]
}
```

### Display rules (binding for the frontend)

1. Every external review item MUST be labelled "(external review - via Google)" next to its text.
2. External reviews are rendered in a SEPARATE section from internal reviews (Member 3's module) — never mixed into one list, even with labels.
3. External review text is served live from the Places API and must NOT be written into any TXT data file (no persistence of Google content).
4. If the Places API returns no reviews or errors, the external section is simply omitted — internal reviews always work independently.
5. Internal star ratings and external ratings are never averaged or merged; each section shows its own numbers with its own labels.

### Implemented status (team decision 2 Dec: option A) — UPDATED: UI Kit route (team decision, Dec)

**Architecture change (UI Kit)**: the backend no longer fetches rating/review data. It resolves
only the Google **Place ID** (low-tier Text Search), and the FRONTEND renders the external
rating/review card itself with the official **Places UI Kit** component:

```html
<gmp-place-details-compact place="places/PLACE_ID"></gmp-place-details-compact>
```

- Endpoint: `GET /api/restaurants/{restaurantId}/external-reviews`
- Response: `{"available":bool, "reason"?, "restaurantName"?, "placeId"?, "uiKitUsage"?}`
- Live-tested: R01262 → placeId `ChIJ____TydKzDERzk6XdVf9CYM` ✅
- Why UI Kit: no credit card needed (Maps Demo Key), Essentials tier (~10,000 free loads/month),
  review text rendered client-side by Google — no review content ever passes through or is stored
  by our backend (Google ToS compliant by design).
- Frontend rules (binding): the UI Kit card carries Google's attribution automatically (do not hide it);
  place the card in a SEPARATE section from internal reviews; UI Kit usage stays within free tier limits.
- All failure paths return `available:false` with a reason; the internal review module is fully independent.
