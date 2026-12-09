<div align="center">

# 404 Food Not Found
### Discover Food. Match Your Ride.

An AI-assisted food discovery, ride-sharing and transit planning app for University of Malaya students.

**[Open the live app](https://food404-um-djcve2f2dugjacd7.eastasia-01.azurewebsites.net/member4.html)**

Java 17 · Spring Boot 3.4 · HTML / CSS / JavaScript · Plain-text (`.txt`) storage · ILMU AI

WIX1002 Fundamentals of Programming · FOP Hackathon 2026 · Universiti Malaya

</div>

---

## Contents
1. [Introduction](#1-introduction)
2. [Features](#2-features)
3. [Users, screens and business rules](#3-users-screens-and-business-rules)
4. [System design](#4-system-design)
5. [Implementation](#5-implementation)
6. [AI feature](#6-ai-feature)
7. [Data files](#7-data-files)
8. [Security and privacy](#8-security-and-privacy)
9. [Getting started](#9-getting-started)
10. [Testing](#10-testing)
11. [Deployment](#11-deployment)
12. [Requirements checklist](#12-requirements-checklist)
13. [Project structure](#13-project-structure)
14. [Team](#14-team)
15. [References and data sources](#15-references-and-data-sources)

---

## 1. Introduction

### 1.1 Overview
UM students who want to eat off campus face two problems: they do not know which places fit their taste, budget and
diet, and getting there is either expensive (a Grab alone) or confusing (buses and trains they have never used).

**404 Food Not Found** solves both in one app. A student finds a place to eat, then gets there, by sharing a ride
with other students going the same way at the same time, or by bus and train with step-by-step directions. An AI
assistant helps with both in plain language.

All program logic (classes, business rules, data storage, file I/O and exceptions) is written in **Java**. The web
page only shows data and sends the student's input to the Java backend.

### 1.2 Objectives
1. **Honest food discovery:** help students find off-campus food that fits their cuisine, budget and dietary needs,
   showing only facts with evidence. Unknown stays unknown; halal is never guessed.
2. **Cheaper, safer travel together:** match students going to the same area at a similar time, so they can share
   one ride and its cost, with a temporary group chat to arrange it.
3. **Public transport for first-timers:** give bus and train directions that someone who has never taken a bus can
   follow, with clock times, fares and a live trip view.
4. **Plain-language help:** let students ask an AI assistant, while Java checks every answer against the real data.
5. **Reliable storage:** keep every record in text files that reload when the program restarts.

### 1.3 Scope
- **Area:** restaurants within 5 km of at least one of seven UM gates and entrances, outside the UM campus, KK9,
  KK13 and UMMC.
- **Data:** 2,248 eligible outlets from OpenStreetMap; **1,034** of them have price evidence and are shown in search.
- **Out of scope:** the app does not provide drivers, book Grab, collect fares, or guarantee complete restaurant or
  transit coverage.

---

## 2. Features

### 2.1 Food
- Search by name, cuisine, area or a plain sentence (*"spicy under RM15"*); quick chips for common searches.
- Filters: cuisine, food category, budget (with strict mode), price band, halal evidence, area and rating.
- Results come in three honest groups: **exact matches**, **close matches** (a filter relaxed and labelled), and
  **alternatives**. A strict budget or halal filter is never relaxed.
- Restaurant details: address, opening hours, phone, website and social pages, menu and price evidence where
  collected, delivery links, and a live **Google card** (photos, rating, reviews, popular times) shown through
  Google's Places UI Kit.
- **"Getting there"** inside the details runs the same journey planner as the Plan screen.
- Saved places and personal taste notes.

### 2.2 Reviews
- Students review a restaurant with a **compulsory 1–5 star rating** and an optional comment and up to four photos.
- Student reviews are kept separate from Google ratings, and an AI summary of written reviews is available.

### 2.3 Rides (carpool)
- Post a ride: destination area, departure time, group size, optional pickup point, restaurant and ride back.
- **Matching:** Java lists open groups going to the same area within the time tolerance (30 minutes by default) that
  still have a free seat, and explains why each one matches. Wider-time suggestions are offered when nothing fits.
- Join or leave a group; the group never goes over its capacity.
- **Temporary group chat** for each group, with automatic checks for insults, scams and personal details (English,
  Malay and Chinese), and a report button.
- A group closes when every member leaves, or 3 hours after departure; its chat is then deleted.
- Fare estimates split per person.

### 2.4 Plan and public transport
- Step-by-step journeys by walking, bus, LRT, MRT and KTM, from public timetable data (GTFS).
- **Clock times** for buses and trains (for example *"1:08 pm (in 4 min), 1:44 pm"*), live bus positions where
  available, fares and total time.
- **"First time on a bus?"** steps: which side of the road, how to read the bus number, tap or pay, when to press the
  STOP bell. One button copies all steps as plain text.
- **Live trip:** follows the student's real GPS, shows the current step, and re-plans the walking part when they go
  off route. Drivers and cyclists get a heading-up, tilted "driver's view".
- Outing plans that compare a shared ride, public transport and walking.

### 2.5 AI assistant
Available on every screen. See [section 6](#6-ai-feature) for all six AI features.

### 2.6 Social
- Public ride profiles and mutual friend requests.
- Optional "nearby" discovery: a student taps *Share my approximate location*; others only see *"About 1 km away"*,
  never a distance or coordinates.

### 2.7 Phone app
The site can be installed on a phone's home screen and opens without the browser bar. Every screen has a phone
layout: filters fold behind one button, and the assistant panel stays in place while the keyboard is open.

---

## 3. Users, screens and business rules

### 3.1 User roles
| Role | How they get it | What they can do |
|---|---|---|
| **Student** | Signs in with a UM student ID and a PIN (email verification on sign-up) | Search food, view details, plan journeys, post and join rides, group chat, write reviews, save places, set taste notes, use Social and the AI assistant |
| **Admin** | Student ID listed in `config.txt` | Everything a student can do, plus the admin desk: handle reports about students and apply warnings or other sanctions |

### 3.2 Screens
| Screen | Purpose |
|---|---|
| **Food** | Search, filters, restaurant cards and details |
| **Rides** | Ride board, post a ride, my groups, group chat |
| **Plan** | Journey planner, outing plans, live trip |
| **Social** | Profiles, friend requests, nearby |
| **Assistant** | Chat panel available from every screen |
| **Settings / My tastes / Saved** | Account, taste notes, saved places |
| **Admin desk** | Reports and sanctions (admins only) |

A text menu (`CarpoolConsoleApp`, using `Scanner`) offers the carpool system without the web page: sign in, create a
ride request, find compatible groups, my groups, open group chat, leave a group, switch user.

### 3.3 Business rules
| Area | Rule |
|---|---|
| Eligibility | An outlet must be within 5 km of at least one UM gate or entrance, and outside the four excluded areas |
| Evidence | A strict filter only matches outlets with evidence; *unknown* is never a match |
| Halal | Shown only from recorded evidence; never inferred from a name or cuisine |
| Relaxation | Soft filters may be relaxed for "close matches" (budget + RM5), always labelled; hard filters (halal, strict budget, area) never are |
| Matching | Same destination area, departure within the tolerance, open group, free seat |
| Capacity | A group never exceeds its capacity; a full group cannot be joined |
| Group life | Closes when every member leaves or 3 hours after departure; its chat is deleted |
| Reviews | A star rating (1–5) is required; comment up to 500 characters; up to 4 photos |
| AI | The AI never decides alone: Java validates its output, and a reply that changes any number or name is replaced by the Java answer |
| Fares | Always labelled as estimates; the app never collects money |

---

## 4. System design

### 4.1 Architecture
```
 Browser (HTML / CSS / JavaScript)          Java backend (Spring Boot)                      Storage
 ┌──────────────────────────────┐   JSON    ┌───────────────────────────────────────┐   ┌──────────────┐
 │ Food · Rides · Plan · Social │ ────────▶ │ controller  (REST endpoints, /api/...) │   │ data/*.txt   │
 │ Assistant · Settings · Admin │ ◀──────── │ service     (business rules, managers) │◀─▶│ (UTF-8, "|") │
 │  display and input only      │   HTTP    │ search      (filters, ranking)          │   └──────────────┘
 └──────────────────────────────┘           │ model       (data classes)              │   ┌──────────────┐
                                            │ io / util   (TXT read & write, escaping)│   │ ILMU AI      │
                                            │ AIHelper    (the only door to the AI) ──┼──▶│ (HTTP)       │
                                            └───────────────────────────────────────┘   └──────────────┘
```
The Java server also serves the web page itself, so one program runs the whole app.

### 4.2 Packages
227 Java classes in `backend/src/main/java/com/foodnotfound`:

| Package | Classes | Responsibility |
|---|---:|---|
| `controller` | 26 | REST endpoints: one controller per area (restaurants, carpools, assistant, auth, social, transport…) |
| `service` | 70 | Business logic and managers (carpool, chat, reviews, journeys, auth, preferences) |
| `service.assistant` | 22 | The AI assistant: intent routing, specialists, reply checking |
| `search` | 19 | The filter hierarchy, budget evaluation and ranking |
| `model` | 37 | Data classes (restaurant, carpool request and group, message, review…) |
| `pipeline` | 11 | Restaurant data checks: campus boundaries, eligibility, deduplication |
| `util` | 18 | Text file storage, escaping, time, tagging |
| `api` | 8 | External services: OpenStreetMap, road alerts |
| `io` | 3 | Restaurant, enrichment and cluster file managers |
| `config` | 5 | Error handling, caching, web settings |
| `exception` | 5 | Custom exceptions |
| `console` | 2 | `Scanner` text menus |

### 4.3 Key classes
| Class | Type | Responsibility |
|---|---|---|
| `RestaurantFilter` | Abstract | Parent of every search filter (see 4.4) |
| `CatalogManager` | Service | Loads the restaurant catalog; `search()` validates criteria, filters, relaxes and sorts |
| `CarpoolManager` | Service | Ride requests and groups: `create`, `findExplainedMatches`, `join`, `leave`, closing and clean-up |
| `ChatManager` | Service | Temporary group chat, message checks and reports |
| `ReviewManager` | Service | Student reviews with stars, comment and photos |
| `JourneyPlanner` | Service | Walking, bus and train journeys from timetable data |
| `AuthManager` | Service | Sign-up, sign-in with a hashed PIN, sign-in tokens |
| `PreferenceManager` | Service | Taste notes and their tags |
| `AIHelper` | Helper | The only class that talks to the AI (section 6) |
| `AssistantOrchestrator` | Service | Routes each assistant message to the right specialist |
| `ReplyComposer` | Service | Asks the AI to word an answer, then checks it against the data |
| `FileStore`, `TxtCodec` | Utility | Reading and writing `.txt` files, with escaping and safe rewrites |
| `CarpoolConsoleApp` | Console | `Scanner` text menu for the carpool system |
| `ApiExceptionHandler` | Error handler | Turns custom exceptions into clear messages for the web page |

### 4.4 Inheritance and polymorphism
`RestaurantFilter` is an abstract class with **seven subclasses**:

```
                         RestaurantFilter  (abstract)
   ┌───────────┬────────────┬───────────┬───────────┬──────────────┬────────────┬───────────┐
BudgetFilter CategoryFilter CuisineFilter HalalFilter PriceBandFilter RatingFilter ZoneFilter
```

Each subclass overrides four methods and behaves differently:

| Method | Meaning | Examples of different behaviour |
|---|---|---|
| `getName()` | The filter's name in results | `"maxBudgetRM"`, `"halalFilter"`, `"cuisines"` |
| `evaluate(restaurant, context)` | MATCH, FAIL or UNKNOWN for one outlet | Budget compares price evidence; halal reads dietary evidence; cuisine compares cuisine tags |
| `isHard(context)` | May this filter ever be relaxed? | Halal: always hard. Budget: hard only in strict mode. Cuisine: soft |
| `relaxedCopy()` | A weaker version for close matches | Budget returns a copy with RM5 more; halal and cuisine return `null` (never relaxed) |

The search keeps the active filters in a `RestaurantFilter[]` array and calls these methods in a loop without knowing
which subclass it holds. A second abstract class, `RatingProvider` (`NoRatingProvider`), lets the rating source be
swapped without changing the search.

**Exception hierarchy.** `CarpoolException` is the parent of nine more specific exceptions:

```
                                   CarpoolException
 ┌──────────────┬─────────────────┬───────────────┬──────────────┬───────────────┬──────────────┬───────────────────┬─────────────────────┬─────────────────┐
AuthException ConflictException NotFoundException ForbiddenException CodeExpiredException EmailFailedException PersonalInfoException RateLimitedException TransitException
```
`ApiExceptionHandler` catches the parent type in one method and checks which subclass it received to choose the
answer: `AuthException` → 401, `ForbiddenException` → 403, `NotFoundException` → 404, `ConflictException` → 409,
`RateLimitedException` → 429 (with a retry time), `CodeExpiredException` → 410. Each one carries its own error code and
message, so a full group, a wrong PIN or an expired code each reach the student as a clear message.

---

## 5. Implementation

### 5.1 Plain arrays with counters (no Collections)
No `ArrayList`, `LinkedList`, `HashMap` or other Java Collections class stores application objects, and no streams
are used. Each manager keeps a fixed-size array and a separate counter, and uses loops to search, add and remove.
From `CarpoolManager`:

```java
private static final int MAX_RECORDS = 500;
private CarpoolGroup[] groups = new CarpoolGroup[MAX_RECORDS];
private int groupCount = 0;

// add: put the new group in the next free slot, then save it
groups[groupCount++] = g;
FileStore.appendLine(groupsFile, toLine(g));

// search: loop over the filled part of the array only
CarpoolGroup[] temp = new CarpoolGroup[groupCount];
int n = 0;
for (int i = 0; i < groupCount; i++) {
    if (/* group matches */) temp[n++] = groups[i];
}
```
Results are copied into an exact-length array before they are returned.

### 5.2 Key methods
| Method | What it does and which rules it enforces |
|---|---|
| `CatalogManager.search(criteria)` | Validates the criteria (throws `InvalidPreferenceException`), applies hard filters, evaluates each soft filter as MATCH / FAIL / UNKNOWN, returns exact matches, then labelled close matches and alternatives, sorted with a fixed tie-break |
| `CarpoolManager.create(request)` | Checks area, time and group size, creates the request and its group, saves both to file |
| `CarpoolManager.findExplainedMatches(area, departure, student)` | Loops over groups; keeps open groups to the same area within the tolerance that have a free seat; explains each match |
| `CarpoolManager.join(groupId, student)` | Rejects closed or full groups and duplicate members; updates the member list and the file |
| `CarpoolManager.leave(groupId, student)` | Removes the member; when the last one leaves, closes the group and deletes its chat |
| `JourneyPlanner` | Builds walking, bus and train legs from timetable data and estimates the fare |
| `ReplyComposer.compose(...)` | Gets the AI's wording, then checks every price, count, link and button name against Java's answer |

### 5.3 Custom exceptions
| Exception | Thrown when | Caught and handled in |
|---|---|---|
| `AIServiceException` | No AI key, no internet, a timeout or a bad AI reply | `AssistantController`, `ReplyComposer`: a clear message and the Java answer are shown; the app keeps working |
| `CarpoolException` and its subclasses | `ConflictException`: a full, closed or departed group, or already a member · `AuthException`: wrong PIN or not signed in · `NotFoundException`: unknown group or request · `ForbiddenException`: not allowed (for example a private profile) · `CodeExpiredException`: an old or used email code · `EmailFailedException`: the email could not be sent · `PersonalInfoException`: a chat message with personal details (the student is asked to confirm) · `RateLimitedException`: too many wrong PINs or AI requests · `TransitException`: an invalid place for transport or road alerts (for example outside Malaysia) | `ApiExceptionHandler` (message on the web page), `CarpoolConsoleApp` (message in the console) |
| `InvalidPreferenceException` | Missing or invalid search criteria, or the dataset is unavailable | `CatalogController` |
| `RestaurantNotFoundException` | An unknown restaurant ID | `CatalogController`, `TravelController` |
| `InvalidBudgetInputException` | An invalid budget amount | Budget checks (`BudgetCompatibility`, `MealPortionSelector`) |
| `DatasetException` | A missing or broken data file | The file managers, which keep the last good data |
| `APIServiceException` | An OpenStreetMap request fails | `DatasetImporter` |
| `BrokenFeedException` | A live bus feed is broken | `GtfsRealtimeFeed`, which then shows timetable times |

Invalid input never crashes the program: every case above ends in a clear message.

### 5.4 File input and output
- **Loading:** on start-up each manager reads its `.txt` file line by line, splits the fields, and fills its array.
  A broken line is skipped instead of stopping the program.
- **Saving:** a new record is appended to its file at once. A change to an existing record rewrites the file
  safely: the new content goes to a `.tmp` file first, which then replaces the original, so a crash cannot leave a
  half-written file.
- **Escaping:** inside a field, `\` is stored as `\\`, `|` as `\p` and a line break as `\n`, so a chat message with
  pipes or line breaks can never break the file.
- **Restart:** after a restart the program has the same rides, chats, reviews, accounts and settings as before.
- **Generated reports:** `ai_log.txt` (every AI reply), `reports.txt` (reported messages), `moderation_log.txt`
  (flagged messages) and `data_quality_report.txt` (restaurant data checks).

### 5.5 Frontend and connection to the backend
- **Frontend:** plain HTML, CSS and JavaScript (`frontend/member4.html`), no framework and no build step. Maps use
  Leaflet with OpenStreetMap tiles.
- **Connection:** the page calls the Java backend's REST API with `fetch` (JSON over HTTP). It does no processing of
  its own: every search, match, journey, review and AI answer is computed in Java.
- **Same server:** the Java server serves the page and the API from one address, so the page finds the API at
  `/api` on the same site.

Main API areas:

| Base path | Purpose |
|---|---|
| `/api/restaurants`, `/api/catalog/restaurants` | Search and restaurant details |
| `/api/restaurants/{id}/reviews`, `/api/review-photos` | Reviews and review photos |
| `/api/carpools` | Ride requests, matching, groups and chat |
| `/api/travel`, `/api/transport`, `/api/bus`, `/api/road` | Journeys, fares, live buses, road alerts |
| `/api/assistant`, `/api/ai` | The AI assistant and the other AI features |
| `/api/auth`, `/api/me`, `/api/saved` | Sign-in, profile, saved places |
| `/api/social` | Profiles, friends, nearby |
| `/api/admin` | Admin desk |
| `/api/health`, `/api/dataset/info` | Server and dataset status |

---

## 6. AI feature
The AI (ILMU, model `ilmu-glm-5.3-flash`) is used in six places. In every one, **the AI understands or words; Java
decides**: Java validates what the AI returns and only shows facts that come from the app's own data.

| Feature | Where | What the AI does | What Java does |
|---|---|---|---|
| **Assistant chat** | Assistant panel, every screen | Understands the question and writes the reply in a friendly way, in the student's language | Routes the question (food, ride, plan, small talk), runs the real search or ride match, then checks every price, count, link and name in the AI's reply; if anything changed, the Java answer is shown instead |
| **Ride request in plain words** | Rides → post a ride | Turns *"SS2 tomorrow 7pm with 3 others"* into area, date, time and group size | Accepts a field only if it is valid and, for the area, actually mentioned in the student's text; then fills the form |
| **Outing plan** | Plan screen | Writes a short plan for going to a restaurant | Supplies the place, the ways to get there and the fare estimates; a Java-written summary is always shown too |
| **Review summary** | Restaurant details | Sums up what students wrote | Gives the AI only that restaurant's real written reviews |
| **Ask about a photo** | Assistant → photo button | Reads a photo (for example a menu) and answers a question about it | Checks the file is a real JPEG or PNG under 3 MB; the photo is never stored |
| **Taste notes** | My tastes | Tags a student's own note (*"I can't eat spicy"*) with up to 5 taste tags | Allows only tags from a fixed list; saves only what the student approves |

**Example.** Input: *"cheap japanese near bangsar"*. The AI reads it as cuisine Japanese, area Bangsar, a low budget.
Java runs the real search. The AI words the answer from Java's results. Output: an honest *"no Japanese under RM15
near Bangsar"*, with cheaper options that do exist. Each reply is labelled *"✦ ILMU AI · from our data"*, or
*"From our data"* when Java answered alone (for example exact maths or the time).

**How it is built (course rules)**
- **One helper class:** every AI request goes through `AIHelper` and its `String ask(String prompt)` method.
- **HTTP:** `java.net.HttpURLConnection` sends the request and reads the reply as text.
- **JSON:** built and read with `String` methods such as `indexOf` and `substring`, without a JSON library.
- **API key:** read from `config.txt`, never written in the source code or on GitHub.
- **Fallback:** with no key or no internet, `AIHelper` throws `AIServiceException`. The caller catches it, shows a
  clear message and the Java answer, and the rest of the app keeps working.
- **Logging:** every AI reply shown to a student is saved to `data/ai_log.txt`.

---

## 7. Data files
All data is UTF-8 text in `data/`, one record per line, fields separated by `|`. The program reloads every file when
it starts.

### 7.1 Restaurant data (read-only for the app)
| File | Contents |
|---|---|
| `restaurants.txt` | The master list of 2,248 eligible outlets: ID, OpenStreetMap ID, name, coordinates, address, categories, cuisines, price evidence, zone (37 columns, with a header line) |
| `price_items.txt`, `price_profile.txt` | Item prices and price profiles, in sen, with source and checked date |
| `menus.txt`, `menu_assets.txt` | Menu links and menu images |
| `dietary_evidence.txt` | Halal and dietary evidence with its source |
| `restaurant_contacts.txt`, `websites.txt`, `social_pages.txt`, `delivery_references.txt` | Contact details and links |
| `reference_points.txt`, `geo_settings.txt`, `campus_boundary.txt` | The seven UM origins, the 5 km radius and the excluded areas |
| `food_categories.txt`, `cuisine_mapping.txt`, `destination_zones.txt` | Category, cuisine and area definitions |
| `restaurant_id_registry.txt` | Permanent restaurant IDs, so reviews and saved places never point to the wrong outlet |
| `transport_fares.txt`, `gtfs/` | Fares and public transit timetables |

### 7.2 Data the app writes
| File | Line format |
|---|---|
| `carpool_requests.txt` | `requestId\|studentId\|area\|departure\|groupSize\|status\|pickupPoint\|returnBy\|closedAt` |
| `carpool_groups.txt` | `groupId\|requestId\|area\|departure\|capacity\|memberCount\|members\|status\|creatorId\|pickupPoint\|returnBy\|closedReason\|closedAt` |
| `carpool_counters.txt` | `nextRequestId\|nextGroupId` (IDs are never reused) |
| `group_messages.txt` | `messageId\|groupId\|senderId\|text\|sentAt\|type\|flagged\|reasons` |
| `reviews.txt` | `reviewId\|restaurantId\|studentId\|stars\|comment\|photos\|createdAt` |
| `user_pins.txt` | `studentId\|salt\|sha256(salt+pin)\|createdAt` |
| `auth_tokens.txt` | `sha256(token)\|studentId\|expiresAt` |
| `profiles.txt`, `preferences.txt`, `favourites.txt`, `social_connections.txt` | Profiles, taste notes, saved places, friend links |
| `ai_log.txt` | One line per AI reply shown to a student |
| `reports.txt`, `moderation_log.txt` | Reported and flagged chat messages, for admin review |

Full formats for the carpool, chat and sign-in files: [data/README.md](data/README.md).

---

## 8. Security and privacy
- **PINs** are stored only as salted SHA-256 hashes; sign-in tokens only as hashes. Email verification codes are kept
  in memory and never written to a file. Repeated wrong tries are slowed down (`RateLimitedException`).
- **Location:** precise GPS is never stored or logged. Nearby matching uses only coarse areas and shows *"About 1 km
  away"*. Nearby presence expires after 10 minutes.
- **Chat:** messages are checked for insults, scams and personal details before they are sent; group chats are deleted
  when the group closes.
- **API keys** live only in `config.txt`, which is git-ignored. The only key the browser ever receives is the Google
  browser key, which is restricted to the app's web address in Google Cloud.
- **Google content** (photos, ratings, reviews) is shown live by Google with Google's attribution and is never stored.

---

## 9. Getting started

### 9.1 Requirements
- Java 17 or newer
- Maven 3.9 or newer
- A modern browser (Chrome, Edge, Firefox or Safari)

### 9.2 Run
1. Copy `backend/config.example.txt` to `backend/config.txt` and fill in your keys (9.3). Without keys the app still
   runs; each feature that needs a key shows its fallback.
2. Start the backend:
   ```
   cd backend
   mvn spring-boot:run
   ```
3. Open **http://localhost:8080/member4.html**. The Java server serves both the page and the API.

Or run `scripts\run_app.bat` (Windows) or `scripts/run_app.sh` (macOS / Linux): they start the Java server and open
the page. Health check: http://localhost:8080/api/health.

**Text menu (Scanner):** `scripts\run_carpool_console.bat` or `scripts/run_carpool_console.sh`.

### 9.3 Configuration (`backend/config.txt`)
| Key | Needed for | Required? |
|---|---|---|
| `ai.api.key`, `ai.base.url`, `ai.model` | The AI features | For AI; the app runs without it |
| `placesUiKitApiKey` | The Google card in restaurant details (browser key) | Optional |
| `GOOGLE_PLACES_API_KEY` | Finding each restaurant's Google place (server key) | Optional |
| `traffic.tomtom.key` | Live road alerts | Optional |
| `search.tavily.key` | The assistant's web search (intercity trips, line disruptions) | Optional |
| `mail.smtp.*`, `mail.from` | Sign-up verification emails | Optional |

`config.txt` is git-ignored; never commit it. The repository contains no keys.

---

## 10. Testing
- Over 100 JUnit 5 test classes with more than 850 automated tests cover search and filters, carpool matching,
  chat, reviews, sign-in, file loading and saving, the journey planner and the AI fallbacks.
- Run them with:
  ```
  cd backend
  mvn test
  ```
- AI tests use a fake helper, so they run without a key or internet.

---

## 11. Deployment
The live app runs on **Microsoft Azure App Service** (East Asia) as one Java program (`app.jar`). The data files and
`config.txt` live on the server under `/home/site`, so they survive updates and restarts. Steps:
[docs/DEPLOY_AZURE.md](docs/DEPLOY_AZURE.md).

---

## 12. Requirements checklist
| # | Requirement | Done | Where |
|---|---|:---:|---|
| 1 | Backend written in Java | ✓ | `backend/`; the page only displays (5.5) |
| 2 | GUI frontend connected to the backend | ✓ | `frontend/member4.html`, REST API (5.5) |
| 3 | At least 10 Java classes | ✓ | 227 classes (4.2) |
| 4 | Text menu with `Scanner` | ✓ | `CarpoolConsoleApp` (3.2, 9.2) |
| 5 | Plain arrays with counters, no Collections | ✓ | 5.1 |
| 6 | Inheritance and polymorphism | ✓ | `RestaurantFilter` and seven subclasses; `CarpoolException` and nine subclasses (4.4) |
| 7 | Custom exceptions thrown and caught | ✓ | 18 exception classes (4.4, 5.3) |
| 8 | Data saved to and reloaded from text files | ✓ | 5.4, 7 |
| 9 | File formats documented, reports saved to file | ✓ | 7, [data/README.md](data/README.md) |
| 10 | AI through `AIHelper.ask`, `HttpURLConnection`, key in `config.txt` | ✓ | 6 |
| 11 | `AIServiceException` fallback | ✓ | 5.3, 6 |
| 12 | AI replies logged to `ai_log.txt` | ✓ | 6 |

---

## 13. Project structure
```
404_food_not_found/
├── backend/                 Java program (Spring Boot, Maven)
│   ├── src/main/java/com/foodnotfound/
│   │   ├── controller/      REST endpoints
│   │   ├── service/         business logic and managers
│   │   │   └── assistant/   AI assistant
│   │   ├── search/          filter hierarchy and ranking
│   │   ├── model/           data classes
│   │   ├── pipeline/        restaurant data checks
│   │   ├── util/, io/       text file storage
│   │   ├── api/             external services
│   │   ├── exception/       custom exceptions
│   │   └── console/         Scanner text menus
│   ├── src/test/java/       automated tests
│   └── config.example.txt   key template (copy to config.txt)
├── frontend/                web page: member4.html, css/, js/, img/
├── data/                    .txt data files and transit timetables
├── docs/                    plans, specs and handovers (see docs/README.md)
├── scripts/                 start scripts for the app and the text menu
└── deploy/                  Azure deployment
```

**Languages:** Java for all program logic; HTML, CSS and JavaScript for the web page only. No other language is used
by the app. Offline helper scripts that a team member used on their own computer to collect and check restaurant
evidence are not part of this submission; they are kept in the separate `data-tools` branch, and their output is the
`.txt` files in `data/`.

---

## 14. Team
| Member | Area |
|---|---|
| 1 | Frontend and integration |
| 2 | Restaurant data, search and filtering (Food Discovery Engine) |
| 3 | Reviews and public transport |
| 4 | Carpool matching, group chat and the AI assistant |

---

## 15. References and data sources
- OpenStreetMap contributors. (2026). *OpenStreetMap* [Data set]. Restaurant locations, ODbL.
  https://www.openstreetmap.org/copyright
- Google. (2026). *Places UI Kit*. Google Maps Platform documentation.
  https://developers.google.com/maps/documentation/javascript/places-ui-kit/overview
- Leaflet. (2026). *Leaflet: an open-source JavaScript library for interactive maps* (Version 1.9.4).
  https://leafletjs.com
- VMware Tanzu. (2026). *Spring Boot reference documentation* (Version 3.4). https://spring.io/projects/spring-boot
- Public GTFS transit feeds for rail and bus timetables (`data/gtfs`).
