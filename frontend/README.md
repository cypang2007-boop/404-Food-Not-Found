# 404 Food Not Found frontend

Open this folder from the team repository in VS Code. Serve it over HTTP so the browser can load native ES modules. No npm installation or build is needed.

From the repository root, run the JDK static server (JDK 18 or later):

```powershell
jwebserver -b 127.0.0.1 -p 5500 -d (Resolve-Path ./frontend).Path
```

Open http://127.0.0.1:5500/. VS Code Live Server is also suitable. Standard browser refresh reloads changes.

## Demo mode

Open http://127.0.0.1:5500/?mode=demo for Demo mode. Its listings, rating values, images, and route examples are illustrative. Reviews, uploaded photos, and new groups last until a full page reload. The sidebar student selector lets you switch between Aina, Marcus, and Priya to demonstrate joining and chat. Try Japanese under RM25 for exact and close matches, or SS2 for a sample transit itinerary. The AI demo accepts a supported neighbourhood with a phrase such as “SS2 tomorrow at 7 PM with three other students.”

## Live mode

Start Spring Boot and open http://127.0.0.1:5500/. Set the API base URL and AI endpoint in `api.js` as needed. Confirm the frontend origin is permitted by Spring Boot CORS. Live mode surfaces backend errors and uses no demo responses. Use a backend checkout that contains Member 4's Spring Boot code, such as the local Phase 1 integration checkout. This branch carries frontend files. The sidebar exposes Ride Board, Assistant, Outing Planner, and My Tastes. Student registration and sign-in share the same browser-tab session across the main app and those tools. The main Ride Buddies screen remains available. Live restaurant search and review photos still depend on the relevant backend modules. See [API_CONTRACT.md](API_CONTRACT.md).
