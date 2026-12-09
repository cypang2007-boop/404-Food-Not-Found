# 404 Food Not Found
**Discover Food. Match Your Ride.**

A web app for University of Malaya (UM) students: find food off campus, then get there, by sharing a ride with other
students or by bus and train. An AI assistant helps with both. All business logic is written in Java.

**Live app:** https://food404-um-djcve2f2dugjacd7.eastasia-01.azurewebsites.net/member4.html
(It can be installed on a phone: open it in Chrome, then menu → *Install app*.)

WIX1002 Fundamentals of Programming, FOP Hackathon, 2026.

## Problems addressed
- **Food discovery gap:** students do not know which off-campus places fit their taste, budget and diet.
- **Transport gap:** going alone by Grab is expensive, and buses and trains are hard to use for a first-timer.

## What it does
| Area | Features |
|---|---|
| **Food** | 2,248 outlets within 5 km of seven UM gates and entrances (OpenStreetMap). Search and filter by cuisine, budget, halal evidence and area. Each outlet has its facts, menu and price evidence where collected, opening hours, and a Google card (photos, rating, reviews) shown live through Google's Places UI Kit. |
| **Reviews** | Student reviews with a compulsory 1–5 star rating and an optional comment and photo, kept separate from Google ratings. |
| **Rides** | Students post a ride by destination area and time. Java matches people going to the same area at a similar time, within capacity. Join or leave a group, temporary group chat, and the group closes when everyone leaves. |
| **Plan / transit** | Step-by-step bus and train journeys (rail and bus timetables, live bus positions), walking legs, fare estimates, "First time on a bus?" steps, and a live trip view that follows the student's GPS. |
| **AI assistant** | Asks in plain language ("cheap Japanese near Bangsar", "a ride to SS2 at 7 pm"). The AI (ILMU, through `AIHelper`) turns the question into criteria and words the reply. Java checks every field, does the search and matching, and checks the reply against the data before it is shown. |
| **Social** | Ride profiles and friend requests. Optional approximate "nearby" with no coordinates shown. |

The app does not provide drivers, book Grab, collect fares, or guarantee complete restaurant or transit coverage.
Unknown facts stay unknown: price, halal and dietary claims are shown only with evidence, and halal is never guessed.

## Languages and course rules
- **Java** (Spring Boot 3, Java 17): all business logic, data loading, search, filtering, matching, transit planning,
  AI validation, and TXT file storage. Application objects are kept in plain arrays with counters, not Java
  Collections. Custom exceptions (`AIServiceException` and others), API keys read from `config.txt`, and AI replies
  logged to `ai_log.txt`.
- **HTML, CSS, JavaScript:** the web page only (display and input). No frameworks, no build step.
- No other language is used by the app. Offline helper scripts that a team member used on their own computer to
  collect and check restaurant evidence (menus, prices, map checks) are not part of this submission; they are kept
  in the separate `data-tools` branch. Their output is the TXT files in `data/`, which the Java app reads.

## Run it on your computer
Needs Java 17+ and Maven 3.9+.

1. Copy `backend/config.example.txt` to `backend/config.txt` and add your keys (see *Keys* below). Without keys the
   app still runs; features that need a key show their fallback.
2. `cd backend`, then `mvn spring-boot:run`.
3. Open http://localhost:8080/member4.html. The Java server serves the page and the API.

Health check: http://localhost:8080/api/health. Tests: `cd backend`, then `mvn test`.

Or use `scripts\run_app.bat` (Windows) / `scripts/run_app.sh`: they start the Java server and open the page.

## Keys (`backend/config.txt`)
The course rule is that keys are read from `config.txt`. The file is git-ignored: never commit it. It holds the AI key
(`ai.api.key`) and, optionally, Google (`placesUiKitApiKey` for the browser card, `GOOGLE_PLACES_API_KEY` for the
server), TomTom traffic, email (SMTP) and the admin student IDs. Spring reads it through `application.properties`.
The repository contains no keys.

## Project layout
| Folder | What is in it |
|---|---|
| `backend/` | The Java program (Spring Boot): controllers, services, models, TXT file I/O, tests |
| `frontend/` | The web page (`member4.html`), its CSS and JavaScript, and the app icons |
| `data/` | The TXT data files the program reads (restaurants, menus, prices, transit, carpools) |
| `docs/` | Plans, specs, contracts and handovers; see [docs/README.md](docs/README.md) for which are current |
| `scripts/` | Start scripts for the app and the console menus |
| `deploy/` | Azure deployment files ([docs/DEPLOY_AZURE.md](docs/DEPLOY_AZURE.md)) |

## Team
| Member | Area |
|---|---|
| 1 | Frontend and integration |
| 2 | Restaurant data, search and filtering (Food Discovery Engine) |
| 3 | Reviews and public transport |
| 4 | Carpool matching, group chat and the AI assistant |

## Data sources
- Restaurant locations: © OpenStreetMap contributors, ODbL (https://www.openstreetmap.org/copyright).
- Photos, ratings and reviews in the Google card are shown live by Google with Google's attribution; the app does not
  store Google content.
- Transit timetables: public GTFS feeds (`data/gtfs`).
