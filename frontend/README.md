# 404 Food Not Found frontend

Open this folder from the team repository in VS Code. Serve it over HTTP so the browser can load native ES modules. No npm installation or build is needed.

From the repository root, run the JDK static server (JDK 18 or later):

```powershell
jwebserver -b 127.0.0.1 -p 5500 -d (Resolve-Path ./frontend).Path
```

Open http://127.0.0.1:5500/. VS Code Live Server is also suitable. Standard browser refresh reloads changes.

## Demo mode

Open http://127.0.0.1:5500/?mode=demo for Demo mode. Demo mode serves the same priced restaurant catalog as Live discovery. Demo activity and route examples are simulated. Reviews, uploaded photos, and new groups last until a full page reload. The sidebar student selector lets you switch between Aina, Marcus, and Priya to demonstrate joining and chat. Try Japanese with the RM20–RM30 price range, or SS2 for a sample transit itinerary. The AI demo accepts a supported neighbourhood with a phrase such as “SS2 tomorrow at 7 PM with three other students.”

The integrated `member4.html` Food view also enriches seeded D01–D15 cards with illustrative food photos, opening hours, and sample review excerpts. These are demo-only, not venue-verified; the card UI prefers photo, hours, and review-preview fields returned by the API when available, so the fallbacks can be removed when the live restaurant integration is ready.

## Live mode

Start Spring Boot and open http://127.0.0.1:5500/. Set the API base URL and AI endpoint in `api.js` as needed. Confirm the frontend origin is permitted by Spring Boot CORS. Live restaurant discovery falls back to the bundled catalog when the running backend does not provide the current restaurant API. Other live actions continue to use the backend. This branch serves the live restaurant roster, details, cuisine options and price filters from its own Spring Boot backend. The sidebar exposes Ride Board, Assistant, Outing Planner and My Tastes. Live availability of team-owned features depends on the backend modules included in the running checkout. See [API_CONTRACT.md](API_CONTRACT.md) and the [integration report](../RESTAURANT_INTEGRATION_REPORT.md).

Social shows public profile details, mutual friend requests, and suggestions from shared rides. A profile opened from a ride can return to an active shared ride chat; messages remain temporary and group-only. Opening Social automatically requests browser GPS permission. If allowed, nearby matching updates only while Social is open; users can stop sharing, and leaving Social or hiding its tab clears the active presence. Presence is held in backend memory for up to 10 minutes without updates; exact coordinates are not returned or written to disk. The browser controls its permission prompt and may not show it again after the user has made a choice.

## Google Maps transit preview

1. In your Google Cloud project, enable **Maps Embed API** and create a dedicated browser API key. Under **Application restrictions**, choose **Websites** and allow only the frontend origins you use, such as `http://127.0.0.1:5501/*`. Add `http://localhost:5501/*` only if you also open the app using that hostname. Use the actual port for your static server. Under **API restrictions**, restrict the key to **Maps Embed API**.
2. From the repository root, run `Copy-Item frontend/maps.local.example.json frontend/maps.local.json`, then open `frontend/maps.local.json` and set `mapsEmbedApiKey` to your restricted key. The local file is Git-ignored. The browser can see this key, so use a dedicated restricted key and keep server credentials out of this file.
3. From the repository root, serve the frontend with `jwebserver -b 127.0.0.1 -p 5501 -d (Resolve-Path ./frontend).Path`. Start the backend separately for live instructions, or use `http://127.0.0.1:5501/?mode=demo#transit` to test the Google Maps embed with illustrative instructions. Enter two real locations, select **Find route**, then change either field and submit again.
4. To check the fallback, clear the key or rename the local config file, then refresh and submit a trip. The journey instructions and the Google Maps link remain available. Google may display a key or route error inside the cross-origin frame. Use the directions link if the preview is unavailable.

Member 3 currently returns `summary`, `directionsUrl`, and plain-text `steps` from `GET /api/transport/directions`. The frontend also accepts structured steps with optional `instruction`, `mode`, `serviceNumber` or `routeNumber`, `boardingPoint`, `alightingPoint`, `transferPoint`, and numeric `durationMinutes`. The total can use numeric `estimatedDurationMinutes` or `durationMinutes`. Confirm those optional names against Member 3's final Phase 2 response. The Google preview is independent of the backend instructions.

If the app reports a missing or invalid local map configuration, check that the server is serving this checkout's frontend directory and that maps.local.json is valid UTF-8 JSON. Select **Find route** again after saving the configuration. If the tab was open before the preview code changed, press Ctrl+F5 once to reload the application modules.
