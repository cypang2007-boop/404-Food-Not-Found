# 404 Food Not Found
**Discover Food. Match Your Ride.**

An AI-assisted off-campus food discovery and student ride-buddy matching platform for University of Malaya students.

## Problems addressed
- **Food Discovery Gap:** finding suitable off-campus restaurants.
- **Transportation Coordination Gap:** finding compatible students travelling towards the same destination area at a similar time.

## Scope
- Restaurants within 10 km of the agreed UM reference point; exclude UM campus outlets.
- Initial restaurant discovery from OpenStreetMap/Overpass.
- Google Places details and external ratings only where permitted by current provider terms.
- Cuisine, budget and rating filters; exact matches and clearly labelled alternatives.
- Restaurant details, available menus/photos, internal reviews and separately labelled external ratings.
- Internal review: compulsory 1–5 star rating; optional comment/photo.
- Carpool requests matched by destination area and compatible departure time; preferred group size/capacity.
- Join/leave groups and temporary chat; group closes when all members leave.
- Public ride-participant profiles and mutual friend requests; ride connections can open an active shared ride chat, but there are no persistent direct messages.
- Social suggestions from shared rides and opt-in nearby discovery: opening Social asks for nothing. A student taps "Share my approximate location" to share it for that browser tab only; others see "About 1 km away" (same or neighbouring ~500 m grid cell), never a distance or coordinates, and a position can update at most about once a minute.
- Public transport guidance and Google Maps directions link.
- AI assists natural-language carpool request interpretation; Java validates and performs deterministic matching.

The application does not provide drivers, book Grab, collect fares or guarantee complete restaurant/transit coverage.
Nearby presence is never saved to disk and expires after 10 minutes without an update. GPS coordinates are used only for coarse proximity matching and are never returned by the API.

## Stack
- Frontend: HTML, CSS, JavaScript
- Backend: Java 17+ / Spring Boot 3 / Maven
- Prototype persistence: text files; use plain Java arrays and separate counters where required by the assignment.

## Run
One command (recommended): `scripts\run_app.bat` on Windows, `scripts/run_app.sh` elsewhere. It refuses to start if an old backend still holds port 8080, and the page itself warns when the backend is older than the page.

Or by hand:

1. Install Java 17+ and Maven 3.9+.
2. Backend: `cd backend` then `mvn spring-boot:run`.
3. Frontend: `cd frontend` then `python -m http.server 5500`.
4. Open `http://localhost:5500/member4.html`. Backend default: `http://localhost:8080`.

Health check: `http://localhost:8080/api/health`.

**Keys and settings: `backend/config.txt` (course rule: the key is read from `config.txt`).** Copy `backend/config.example.txt` to `backend/config.txt` and fill in your own keys: the AI key (`ai.api.key`), and optionally Google, TomTom traffic, email (SMTP) and the admin student IDs. `config.txt` is git-ignored: never commit it. Spring reads it through `application.properties` (`spring.config.import=optional:file:./config.txt[.properties]`), and `AIHelper` reads `ai.api.key` from it. Without a key the app still works: each feature that needs it shows its fallback (for the AI, `AIServiceException` and the Java answer). The starter kit contains no API keys.

## Important
This is a **starter scaffold**, not a completed application. It includes a runnable backend foundation, basic frontend shell, initial models/controllers/services, data templates and team documentation. The full filtering, API integrations, photo handling, AI, group lifecycle and transit data logic still need to be implemented and tested.

## Team milestones
- 29 Nov 2026: Phase 1 — Version 1 modules and first integration.
- 4 Dec 2026: Phase 2 — functional integrated web app, target ~90% complete.
- 5–10 Dec 2026: report, demo video, final testing and submission.
