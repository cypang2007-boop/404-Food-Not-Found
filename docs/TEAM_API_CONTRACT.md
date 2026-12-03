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
