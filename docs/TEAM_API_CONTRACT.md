# Team API Contract — proposed internal endpoints

Agree request/response JSON and shared IDs before parallel coding.

| Method | Endpoint | Owner | Purpose |
|---|---|---|---|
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

Shared identifiers:
- `restaurantId` must be the same in restaurant records and reviews.
- `userId` must be consistent across reviews and carpool requests.
- Internal `starRating` is compulsory (1–5); comment and photo are optional.
- External ratings are labelled by provider and separate from internal reviews.
- Carpool matching uses destination area and compatible departure time.
- Group closes when all members leave; closed groups reject joins/messages.
