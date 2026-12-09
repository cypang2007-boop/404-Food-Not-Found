# 404 Food Not Found
**Discover Food. Match Your Ride.**

WIX1002 Fundamentals of Programming, FOP Hackathon 2026
Backend: **Java** (Spring Boot 3, Java 17) · Frontend: **HTML, CSS, JavaScript**

**Live app:** https://food404-um-djcve2f2dugjacd7.eastasia-01.azurewebsites.net/member4.html
(It can be installed on a phone: open it in Chrome, then menu → *Install app*.)

---

## 1. Introduction

### 1.1 Project overview
A web app for University of Malaya (UM) students: find food off campus, then get there, by sharing a ride with other
students or by bus and train. An AI assistant helps with both. All program logic (classes, business rules, data
storage, file I/O and exceptions) is written in Java; the web page only shows data and sends the student's input to
the Java backend.

Problems addressed:
- **Food discovery gap:** students do not know which off-campus places fit their taste, budget and diet.
- **Transport gap:** going alone by Grab is expensive, and buses and trains are hard to use for a first-timer.

### 1.2 Objectives
- Help students find off-campus food that fits their cuisine, budget and dietary needs, using only facts with evidence.
- Match students going to the same area at a similar time, so they can share one ride and its cost.
- Give step-by-step bus and train directions that a first-time rider can follow.
- Let students ask in plain language through an AI assistant, while Java checks every answer against the data.
- Keep every record in text files that reload when the program restarts.

### 1.3 Users and what they can do
| Area | Features |
|---|---|
| **Food** | 1,034 outlets with price evidence shown in search, out of 2,248 eligible outlets within 5 km of seven UM gates and entrances (OpenStreetMap). Search and filter by cuisine, budget, halal evidence and area. Each outlet has its facts, menu and price evidence where collected, opening hours, and a Google card (photos, rating, reviews) shown live through Google's Places UI Kit. |
| **Reviews** | Student reviews with a compulsory 1–5 star rating and an optional comment and photo, kept separate from Google ratings. |
| **Rides** | Students post a ride by destination area and time. Java matches people going to the same area at a similar time, within capacity. Join or leave a group, temporary group chat, and the group closes when everyone leaves. |
| **Plan / transit** | Step-by-step bus and train journeys (rail and bus timetables, live bus positions), walking legs, fare estimates, "First time on a bus?" steps, and a live trip view that follows the student's GPS. |
| **AI assistant** | Asks in plain language ("cheap Japanese near Bangsar", "a ride to SS2 at 7 pm"). The AI turns the question into criteria and words the reply. Java checks every field, does the search and matching, and checks the reply against the data before it is shown. |
| **Social** | Ride profiles and friend requests. Optional approximate "nearby" with no coordinates shown. |

**User roles**
- **Student** (signs in with student ID and PIN): searches food, plans journeys, posts and joins rides, group chat,
  reviews, saved places, preferences, friend requests and the AI assistant.
- **Admin** (student IDs listed in `config.txt`): uses the admin desk to handle reports about students and apply
  warnings or other sanctions.

**Main business rules**
- A restaurant is eligible only within 5 km of at least one of the seven UM gates and entrances, and never inside the
  UM campus, KK9, KK13 or UMMC.
- Unknown is never a match: a strict budget or halal filter only accepts outlets with evidence. Halal is never guessed.
- Rides match on the same destination area and a departure within the time tolerance (default 30 minutes); a group
  never takes more members than its capacity.
- A group closes when every member has left, or 3 hours after departure; its chat is then deleted.
- The AI never decides alone: Java validates its output, and an AI reply whose numbers or names do not match the data
  is replaced by the Java answer.

The app does not provide drivers, book Grab, collect fares, or guarantee complete restaurant or transit coverage.

## 2. System design

### 2.1 Main classes
227 Java classes in `backend/src/main/java/com/foodnotfound`. The key ones:

| Class | Type | Responsibility |
|---|---|---|
| `RestaurantFilter` | Abstract | Parent of every search filter (see 2.2) |
| `CatalogManager` | Service | Loads the restaurant catalog and runs search, filtering and sorting |
| `CarpoolManager` | Service | Ride requests and groups: create, match, join, leave, close |
| `ChatManager` | Service | Temporary group chat, message moderation and reports |
| `ReviewManager` | Service | Student reviews: compulsory stars, optional comment and photo |
| `JourneyPlanner` | Service | Bus, train and walking journeys from timetable data |
| `AuthManager` | Service | Student sign-in with a hashed PIN and sign-in tokens |
| `AIHelper` | Helper | The only class that talks to the AI (see 3.6) |
| `AssistantOrchestrator`, `ReplyComposer` | Service | The AI assistant: routes a question, then checks the AI's reply against the data |
| `FileStore`, `TxtCodec` | Utility | Reading and writing the `.txt` files, with escaping so text can never break a line |
| `RestaurantConsole`, `CarpoolConsoleApp` | Console | Text menus with `Scanner` for the restaurant search and the carpool system |
| `ApiExceptionHandler` | Controller advice | Turns custom exceptions into clear error messages for the web page |

### 2.2 Inheritance and polymorphism
`RestaurantFilter` is an abstract class with seven subclasses: `BudgetFilter`, `CategoryFilter`, `CuisineFilter`,
`HalalFilter`, `PriceBandFilter`, `RatingFilter` and `ZoneFilter`. Each one overrides:
- `evaluate(restaurant, context)`: returns MATCH, FAIL or UNKNOWN for one outlet;
- `isHard(context)`: whether the filter may ever be relaxed (halal is always hard; budget is hard only when strict);
- `relaxedCopy()`: a weaker version for "close matches" (budget + RM5), or `null` when it must not be relaxed.

The search loops over a `RestaurantFilter[]` array and calls these methods without knowing which filter it holds, so
each filter behaves differently through the same call. `RatingProvider` is a second abstract class
(`NoRatingProvider`).

### 2.3 Data files
All data is UTF-8 `.txt`, one record per line, fields separated by `|` (a `|` or line break inside a field is
escaped). The program reloads every file when it starts. The main ones in `data/`:

| File | Line format |
|---|---|
| `restaurants.txt` | `restaurantId\|osmType\|osmId\|name\|…\|lat\|lon\|…\|categoryIds\|cuisines\|…` (37 columns, with a header line) |
| `price_items.txt`, `menus.txt`, `dietary_evidence.txt` | Price, menu and halal evidence per `restaurantId` |
| `reviews.txt` | `reviewId\|restaurantId\|studentId\|stars\|comment\|photo\|createdAt` |
| `carpool_requests.txt` | `requestId\|studentId\|area\|departure\|groupSize\|status\|pickupPoint\|returnBy\|closedAt` |
| `carpool_groups.txt` | `groupId\|requestId\|area\|departure\|capacity\|memberCount\|members\|status\|creatorId\|…` |
| `group_messages.txt` | `messageId\|groupId\|senderId\|text\|sentAt\|type\|flagged\|reasons` |
| `user_pins.txt` | `studentId\|salt\|sha256(salt+pin)\|createdAt` (the PIN itself is never stored) |
| `ai_log.txt` | One line for every AI reply shown to a student |
| `reports.txt`, `moderation_log.txt` | Generated reports: reported and flagged chat messages |

The carpool, chat and sign-in formats are documented in full in [data/README.md](data/README.md).

## 3. Implementation

### 3.1 Plain arrays with counters (no Collections)
No `ArrayList`, `HashMap` or other Java Collections class stores application objects, and no streams are used.
Each manager keeps a fixed array and a separate counter, and uses loops to search, add and remove. From
`CarpoolManager`:

```java
private CarpoolGroup[] groups = new CarpoolGroup[MAX_RECORDS];
private int groupCount = 0;
...
groups[groupCount++] = g;                    // add: put it in the next free slot
FileStore.appendLine(groupsFile, toLine(g)); // and save it to the text file
```

### 3.2 Key methods and business rules
| Method | What it does |
|---|---|
| `CarpoolManager.findExplainedMatches(area, departure, student)` | Loops over the groups; keeps open groups to the same area within the time tolerance that still have a free seat, and says why each one matches |
| `CarpoolManager.join(groupId, student)` / `leave(...)` | Checks capacity and status before joining; closes the group and deletes its chat when the last member leaves |
| `CatalogManager` search | Validates the criteria, applies the hard filters, then the soft ones; returns exact matches, then labelled close matches and alternatives |
| `JourneyPlanner` | Builds walking, bus and train legs from timetable data and estimates the fare |
| `ReplyComposer.compose(...)` | Asks the AI to word an answer from Java's data, then checks that every price, count, link and name is still correct before showing it |

### 3.3 Custom exceptions
| Exception | Thrown when | Caught in |
|---|---|---|
| `AIServiceException` | No AI key, no internet, timeout or a bad AI reply | `AssistantController`, `ReplyComposer`: the Java answer is shown instead |
| `CarpoolException` | Invalid ride input, a full or closed group, a wrong PIN | `ApiExceptionHandler` (web page), `CarpoolConsoleApp` (console) |
| `InvalidPreferenceException` | Missing or invalid search criteria, or the dataset is unavailable | `CatalogController`, `RestaurantConsole` |
| `RestaurantNotFoundException` | An unknown restaurant ID | `CatalogController`, `TravelController`, `RestaurantConsole` |
| `InvalidBudgetInputException` | An invalid budget amount | Budget checks (`BudgetCompatibility`, `MealPortionSelector`) |
| `DatasetException` | A missing or broken data file | The file managers, which keep the last good data |
| `APIServiceException`, `BrokenFeedException` | OpenStreetMap or live bus feed errors | `DatasetImporter`, `GtfsRealtimeFeed` |

### 3.4 File input and output
On start-up each manager reads its `.txt` file line by line into its array. Every change is written straight back:
new records are appended, and full rewrites go to a `.tmp` file first, then replace the original, so a crash cannot
leave a half-written file. After a restart the program has the same rides, chats, reviews and accounts as before.

### 3.5 Frontend and connection to the backend
The web page (`frontend/member4.html` with plain HTML, CSS and JavaScript, no framework) has five main screens:
Food, Rides, Plan, Social and the AI assistant. It does no processing of its own: every search, match, journey and AI
answer comes from the Java backend through its REST API (`/api/...`, JSON over HTTP). The Java server also serves the
page itself, so one program runs everything.

### 3.6 AI feature
- **What it does:** the student asks in plain language. Example input: *"cheap japanese near bangsar"*. The AI turns
  it into criteria (cuisine Japanese, area Bangsar, a budget), Java runs the real search, and the AI words the answer
  from Java's results. Example output: an honest "no Japanese under RM15 near Bangsar" with cheaper options that do
  exist. It also helps with rides ("a ride to SS2 at 7 pm") and journey plans.
- **`AIHelper.ask(String prompt)`** is the only way to the AI (ILMU). It uses `java.net.HttpURLConnection`, builds and
  reads the JSON with `indexOf` and `substring`, and reads the key from `config.txt`.
- **Fallback:** with no key or no internet, `AIHelper` throws `AIServiceException`; the caller catches it, shows a
  clear message and the Java answer, and the rest of the app keeps working.
- **Logging:** every AI reply shown to a student is saved to `data/ai_log.txt`.

## 4. Requirements checklist
| Requirement | Where |
|---|---|
| Backend written in Java | `backend/` (all logic); the page only displays (3.5) |
| GUI frontend connected to the backend | `frontend/member4.html` via the REST API (3.5) |
| Text menu with `Scanner` | `RestaurantConsole`, `CarpoolConsoleApp` (`scripts/run_carpool_console.*`) |
| Plain arrays with counters, no Collections | 3.1 |
| Inheritance and polymorphism | `RestaurantFilter` and its seven subclasses (2.2) |
| Custom exceptions thrown and caught | 3.3 |
| Data saved to and reloaded from text files | 2.3, 3.4 |
| AI feature through `AIHelper`, with fallback and log | 3.6 |

## 5. Run it on your computer
Needs Java 17+ and Maven 3.9+.

1. Copy `backend/config.example.txt` to `backend/config.txt` and add your keys (see below). Without keys the app still
   runs; features that need a key show their fallback.
2. `cd backend`, then `mvn spring-boot:run`.
3. Open http://localhost:8080/member4.html. The Java server serves the page and the API.

Or use `scripts\run_app.bat` (Windows) / `scripts/run_app.sh`: they start the Java server and open the page.
Health check: http://localhost:8080/api/health. Tests: `cd backend`, then `mvn test`.

**Keys (`backend/config.txt`).** Keys are read from `config.txt`, which is git-ignored: never commit it. It holds the
AI key (`ai.api.key`) and, optionally, Google (`placesUiKitApiKey` for the browser card, `GOOGLE_PLACES_API_KEY` for
the server), TomTom traffic, email (SMTP) and the admin student IDs. The repository contains no keys.

## 6. Languages
- **Java:** all business logic, data loading, search, filtering, matching, transit planning, AI validation and TXT
  file storage.
- **HTML, CSS, JavaScript:** the web page only (display and input). No frameworks, no build step.
- No other language is used by the app. Offline helper scripts that a team member used on their own computer to
  collect and check restaurant evidence (menus, prices, map checks) are not part of this submission; they are kept
  in the separate `data-tools` branch. Their output is the TXT files in `data/`, which the Java app reads.

## 7. Project layout
| Folder | What is in it |
|---|---|
| `backend/` | The Java program (Spring Boot): controllers, services, models, TXT file I/O, tests |
| `frontend/` | The web page (`member4.html`), its CSS and JavaScript, and the app icons |
| `data/` | The TXT data files the program reads and writes |
| `docs/` | Plans, specs, contracts and handovers; see [docs/README.md](docs/README.md) for which are current |
| `scripts/` | Start scripts for the app and the console menus |
| `deploy/` | Azure deployment files ([docs/DEPLOY_AZURE.md](docs/DEPLOY_AZURE.md)) |

## 8. Team
| Member | Area |
|---|---|
| 1 | Frontend and integration |
| 2 | Restaurant data, search and filtering (Food Discovery Engine) |
| 3 | Reviews and public transport |
| 4 | Carpool matching, group chat and the AI assistant |

## 9. References and data sources
- OpenStreetMap contributors. *OpenStreetMap* (restaurant locations, ODbL). https://www.openstreetmap.org/copyright
- Google. *Places UI Kit* (photos, ratings and reviews shown live with Google's attribution; the app does not store
  Google content). https://developers.google.com/maps/documentation/javascript/places-ui-kit/overview
- Public GTFS transit feeds for rail and bus timetables (`data/gtfs`).
- Spring Boot documentation. https://spring.io/projects/spring-boot
