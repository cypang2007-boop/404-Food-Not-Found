# Member 4 Spec — Carpooling System & AI Assistance
**Version 2.0 · 28 November 2026 · Status: v2 backend implemented (workstream A). Binding contract: `docs/M4_V2_CONTRACT_AND_FIX_PLAN.md`; it wins where this file is less detailed.**

This is the persistent specification for Member 4's workstream in 404 Food Not Found. All tickets, code and reviews trace back to this document. Changes require updating this file and re-approving with the team.

## 1. Ownership boundary
Member 4 owns the complete carpool workflow: sign-in → request creation → destination/time matching → join/leave → group lifecycle → temporary chat, plus AI-assisted natural-language request interpretation. Members 2/3 models (restaurants, reviews) are consumed read-only.

**Identity (v2, replaces "no authentication"):** every user is a UM **student ID of exactly 8 digits** (e.g. `26005281`) protected by a **6-digit PIN**. **#18 siswamail check:** an account can only be created (and a forgotten PIN only reset) with a 6-digit code emailed to `<studentId>@siswa.um.edu.my`, so only the student who can read that inbox can claim the ID. Signing in with an unknown ID returns `NOT_REGISTERED`; nothing is auto-registered. The acting user always comes from the sign-in token, never from the request body.

**Division of authority (non-negotiable, from blueprint):** AI interprets, Java decides. All matching, capacity, validation and lifecycle rules live in Java. AI output is always validated before use, with a manual input fallback. The app never supplies drivers, books Grab, or adds a student to a group automatically. Joining is always an explicit user action.

## 2. Functional spec
### 2.1 Models
- `CarpoolRequest`: `requestId`, `userId` (student ID), `destinationArea` (canonical), `departureDateTime` (`yyyy-MM-ddTHH:mm`, Malaysia time), `preferredGroupSize` (total including you, 2–8), `pickupPoint?`, `returnBy?` (`HH:mm`), `status` (OPEN/CLOSED), `closedAt`.
- `CarpoolGroup`: `groupId`, `requestId`, `creatorId`, `destinationArea`, `departureDateTime`, `pickupPoint`, `returnBy`, `capacity`, `memberUserIds` (plain `String[]`), `memberCount`, `status` (OPEN/FULL/DEPARTED/CLOSED), `closedReason` (EVERYONE_LEFT/TRIP_FINISHED), `closedAt`. Member IDs are never serialised from this class. Members see them through `GroupView`.
- `GroupMessage`: `messageId`, `groupId`, `senderId` (or `SYSTEM`), `text`, `sentAt` (`yyyy-MM-ddTHH:mm:ss`), `type` (USER/SYSTEM), `flagged`, `flagReasons[]`.
- Views: `GroupView` (members only), `GroupSummary` and `MatchResult` (public, no member IDs), `ErrorResponse` (`error`, `code`, `groupId?`, `matches?`).

### 2.2 Validation
- Destination: trimmed, spaces collapsed, 2–80 chars, letters/digits/space and `- ' . , & / ( )` only, then canonicalised by `AreaDirectory` ("mid valley " → "Mid Valley").
- Departure: `yyyy-MM-ddTHH:mm` or `…:ss` (normalised to minutes); `Z`/offsets rejected ("Use Malaysia local time…"); at least `carpool.min.lead.minutes` (15) ahead and at most 14 days ahead.
- Group size: whole number 2–8 (4.5 → 400, `accept-float-as-int=false`).
- Pickup ≤ 40 chars, same charset, canonicalised (`kk 8` → `KK8`). `returnBy` is `HH:mm`, 24-hour.
- `TIME_CONFLICT` (409): a student can't be in two active groups leaving within ±60 min. `DUPLICATE_GROUP` (409, with `groupId`): same creator, same area, within ±30 min.
- `MATCHES_EXIST` (409, with `matches`): API create is refused while same-area groups already fit, unless the body has `force:true`.

### 2.3 Matching
- Areas come from `AreaDirectory` (about 26 canonical areas around UM, with aliases and neighbour pairs). Equality is by canonical key. There is **no substring matching**, so "S" matches nothing and "Bangsar South" ≠ "Bangsar".
- `SAME_AREA` results are ranked before `NEARBY_AREA` results (neighbour pairs only, labelled "not the same destination").
- Time: `diff = groupDeparture − queryTime` (signed minutes); accepted when `−flexBefore ≤ diff ≤ +flexAfter` (each 0–120, default `carpool.time.tolerance.minutes` = 30).
- Excluded: groups that are not OPEN, full groups, and the requester's own groups.
- Sort order: SAME first, then |diff|, then pickup match, then seats left (most first).
- Java writes the explanation text (`whyMatched`, `timeExplanation`, `returnNote`); AI may only paraphrase it. `findWiderMatches` returns same-area groups outside the window, labelled "outside your ±30 min window".

### 2.4 Group lifecycle
- Creating a request auto-creates an OPEN group with the creator as first member.
- `OPEN` → `FULL` when no seats are left (back to OPEN if someone leaves) → `DEPARTED` at departure time (no joins, chat still open) → `CLOSED`/`TRIP_FINISHED` 3 h after departure. Status is recomputed lazily on every access.
- Join is explicit. Error codes: GROUP_CLOSED, DEPARTED, ALREADY_MEMBER, GROUP_FULL, TIME_CONFLICT (all with `groupId`).
- Leave: when the last member leaves → CLOSED/EVERYONE_LEFT. If the creator leaves, the next member becomes creator.
- Creator only: `PATCH` to change departure, size (not below the current member count), pickup or return (`""` clears the field), and remove a member.
- SYSTEM chat messages are posted for join, leave, remove, edit and creator hand-over.
- Retention: a CLOSED group's chat is purged. Closed groups stay listed for their members for 24 h, then they are compacted out of the files. IDs are never reused.

### 2.5 Temporary group chat
- Only members can read or write, and only while the group is OPEN, FULL or DEPARTED. A CLOSED group returns 409 GROUP_CLOSED. `?after=GM-n` returns only newer messages, oldest first.
- Messages are 1–500 characters. A message that looks like a phone number (012-3456789, +6012…), IC (010203-14-5678), email or a 10+ digit run gets 422 PERSONAL_INFO unless `allowPersonalInfo:true` is sent after the user confirms.
- 429 RATE_LIMITED for more than 5 messages per 10 s, or the same text again within 30 s.
- Moderation is local and rule-based (EN/BM/中文 insults → `harassment`, scam phrases → `scam`). There is no external AI call. Flagged messages are still delivered with `flagged:true` and logged to `moderation_log.txt`.
- Reports (`reason` 3–300 chars, members only) are appended to `reports.txt` with a snapshot of the reported message. "Block" is a client-side hide.

### 2.6 Persistence & concurrency
Arrays and counters only (assignment rule). TXT files under `carpool.data.dir`, pipe-delimited with escaping (`\\`, `\p`, `\n`, `\r`), atomic rewrites, and one FileStore lock. All public `CarpoolManager`/`AuthManager` methods are `synchronized`. `ChatManager` locks the same `CarpoolManager` monitor, so carpool and chat can never deadlock. File formats and the retention policy are in `data/README.md`. Every "now" is `TimeUtil.now()` in `Asia/Kuala_Lumpur` (`app.timezone`).

### 2.7 API endpoints
Errors always use the shape `{"error","code",...}` (written by our own `util.JsonText`, #97): 400 validation / bad JSON / missing or invalid parameter, 401 AUTH_REQUIRED / WRONG_PIN / WRONG_CODE, 403 NOT_YOU / NOT_MEMBER / NOT_CREATOR, 404 unknown group or route / NOT_REGISTERED, 409 conflicts / ALREADY_REGISTERED, 410 CODE_EXPIRED, 422 PERSONAL_INFO, 429 RATE_LIMITED / LOCKED / CODE_COOLDOWN / TOO_MANY_CODES, 500 generic (never a stack trace), 503 EMAIL_FAILED. Protected endpoints need `Authorization: Bearer <token>`.

| Method | Path | Auth | Purpose |
|---|---|---|---|
| POST | `/api/auth/login` | – | `{studentId, pin}` → `{studentId, token, created:false}`; unknown ID → 404 NOT_REGISTERED; 5 wrong PINs in 10 min → locked 5 min |
| POST | `/api/auth/request-code` | – | #18 `{studentId, purpose:"register"\|"reset"}` → `{sentTo (masked), expiresInMinutes:10, delivery:"email"\|"server-log"}`; 60 s cooldown, 5 per hour |
| POST | `/api/auth/register` | – | #18 `{studentId, code, pin}` → `{studentId, token, created:true}` |
| POST | `/api/auth/reset-pin` | – | #18 `{studentId, code, pin}` → `{studentId, token, created:false}`; clears the lockout, revokes all old tokens |
| POST | `/api/auth/logout` | ✓ | `{ok:true}` |
| GET | `/api/auth/me` | ✓ | `{studentId}` |
| GET | `/api/areas` | – | areas (aliases, neighbours) + UM pickup points |
| GET | `/api/carpools` | – | `GroupSummary[]` of OPEN groups |
| GET | `/api/carpools/matches?destinationArea&departureDateTime&flexBeforeMinutes&flexAfterMinutes&pickupPoint` | optional | `MatchResult[]` |
| POST | `/api/carpools` | ✓ | create → 201 `GroupView` (409 MATCHES_EXIST unless `force:true`) |
| GET | `/api/carpools/groups` | ✓ | my groups (active + finished in the last 24 h) |
| GET | `/api/carpools/groups/{id}` | ✓ member | `GroupView` |
| GET | `/api/carpools/{id}/members` | ✓ member | `{groupId, creatorId, members[]}` |
| POST | `/api/carpools/{id}/join` · `/leave` | ✓ | `GroupView` |
| PATCH | `/api/carpools/{id}` | ✓ creator | edit |
| POST | `/api/carpools/{id}/remove` | ✓ creator | `{memberId}` |
| POST | `/api/carpools/{id}/report` | ✓ member | `{reportedUserId?, messageId?, reason}` → `{ok, reportId}` |
| GET/POST | `/api/carpools/{id}/messages` | ✓ member | chat (`?after=GM-n`; `{text, allowPersonalInfo?}`) |
| POST | `/api/ai/interpret-carpool` | – | AI interpretation (workstream B, §4) |

`GET /api/carpools/all` was **removed** (privacy, #12). Group IDs are case-insensitive (`gr-1` = `GR-1`).

### 2.8 Console
`CarpoolConsoleApp` (Scanner) asks for an 8-digit student ID and calls the managers directly. It is a trusted local tool, so it uses no PIN or token. The console shows explained matches, offers to join when MATCHES_EXIST, and asks for confirmation on PERSONAL_INFO.

### 2.9 Email verification codes (#18)
`AuthManager.requestCode` makes a 6-digit `SecureRandom` code (salted SHA-256 in memory arrays only, 10 min, single use, bound to student ID + purpose, 5 wrong tries → destroyed) and sends it through the `Mailer` interface. `SmtpMailer` speaks SMTP over a JDK socket (implicit TLS on 465 or STARTTLS on 587, AUTH LOGIN, dot-stuffing, RFC 2047 subject) with a 15 s timeout, so no mail library or Maven dependency is needed. Without SMTP settings (demo mode) the code is written to the server console and the response says `delivery:"server-log"`; the code is never returned over HTTP. Tests swap in a capturing `Mailer` and a fake local SMTP server.

## 3. Non-goals
No payments, no ride booking, no driver supply, no real-time websockets (the client polls), no UM single sign-on (we only prove the student can read their siswamail), no external AI for chat moderation. Persistence is TXT only, and only arrays are used: no Java Collections in business logic (assignment rule).

## 4. AI interpretation and the deterministic double-check of AI output
The AI helper uses an OpenAI-compatible API, with the key in `config.properties`. Input is free text like "Next Friday at 7 PM from KK8 to SS2, back by 9". Output is strict JSON with the carpool fields. The AI never matches, never writes state, and its output needs user confirmation before anything is created. Java validates every field with the same rules as §2.2 (`CarpoolManager.validateInput/validateDeparture`, `AreaDirectory`). Invalid output means a manual fallback. Workstream B owns the AI side (contract §5).

## 5. Testing strategy
JUnit 5, with every data folder in a `@TempDir` (no leftovers, #51). A test clock is available through `TimeUtil.useClock/shiftMinutes/resetClock`.
- `CarpoolManagerTest`: validation (charset, lead time, Z offsets, IDs, size), normalisation, DUPLICATE/TIME_CONFLICT/MATCHES_EXIST, persistence + legacy lines, ID counters after compaction, join codes, FULL→OPEN, EVERYONE_LEFT, DEPARTED→TRIP_FINISHED→compaction, creator edit/remove/hand-over, 20-thread last-seat race (exactly 1 wins).
- `MatchExplanationTest`: SAME/NEARBY, "S", Bangsar vs Bangsar South, Mid Valley spellings, one-sided flex, window edges, pickup ranking, wider matches.
- `ChatManagerTest`: members only, `after`, closed/departed chat, PERSONAL_INFO, rate limit, multilingual flags, escaping round-trip after reload, SYSTEM messages, reports.
- `AuthManagerTest`, `AuthApiTest` / `AuthDemoModeApiTest` (#18 codes: NOT_REGISTERED, masked address, 5 wrong codes, expiry, cooldown, hourly limit, reset revokes tokens, EMAIL_FAILED, server-log), `SmtpMailerTest` (fake SMTP server: command sequence, AUTH LOGIN, dot-stuffing, encoded subject), `JsonTextTest` (#97), `AreaDirectoryTest`, `FileStoreTest`; `CarpoolApiTest` (MockMvc): full flow, AUTH_REQUIRED/NOT_YOU/WRONG_PIN, NOT_MEMBER, MATCHES_EXIST + force, 4.5 → 400, malformed JSON, missing/invalid parameters, unknown route 404, PERSONAL_INFO 422, `/api/areas`.

## 6. Open items for team agreement
- Return-trip coordination is still a separate request. A group only carries `returnBy` as information.
- The moderation log and reports are kept until a manual end-of-semester clean-up (see `data/README.md`).

## Live bus data files (added 8 Dec 2026)

All files are UTF-8 `.txt` in `carpool.data.dir` (default `../data`), one record per line, fields joined with `|` by `FileStore.joinFields` (a `|` inside a value is stored as `\p`). Each file is loaded into plain arrays with a counter when the server starts, and saved again after every change, so nothing is lost on restart. All three are git-ignored because they hold students' activity.

| File | Fields, in order | Written when |
|---|---|---|
| `bus_reports.txt` | `id` (`BR` + time + 3 digits) · `at` (`yyyy-MM-ddTHH:mm:ss`) · `studentId` · `type` (`CROWD`, `SKIPPED_STOP`, `CLEANLINESS`, `SAFETY`, `WRONG_LOCATION`, `STOP_CONDITION`, `RATING`) · `routeKey` · `routeName` · `stopKey` · `stopName` · `vehicleId` · `value` (crowd level `EMPTY`/`MODERATE`/`CROWDED`/`FULL`, or rating `1`–`5`, else empty) · `note` (≤ 200 chars) · `status` (`OPEN` or `HIDDEN`) | A student sends a report (appended); an admin hides or shows one, or an account is deleted (whole file rewritten) |
| `bus_report_votes.txt` | `reportId` · `studentId` · `vote` (`1` confirm, `-1` dispute) | A student confirms, disputes or takes back a vote (rewritten; a vote of 0 is not stored) |
| `bus_travel_history.txt` | `routeKey` · `dayType` (`WEEKDAY`/`WEEKEND`) · `hour` (0–23) · `count` · `sumOfRatios` (real travel time ÷ timetable time, summed) | At most every 10 minutes while live buses are being followed; the average ratio adjusts predicted arrival times |

Business rules: at most 10 reports per student per day; a crowd level needs one of the four levels and a rating needs 1–5; a report must name a line or a stop; students can't vote on their own report; crowding shown is from the last 45 minutes and ratings from the last 30 days; reports more students dispute than confirm are ignored. Invalid input throws `TransitException` (a `CarpoolException`), answered as a 400 with a plain message.

Read-only inputs (never written by this code): Member 3's GTFS zips in `data/gtfs/` (`bus.zip`, `feeder.zip`, `rail.zip`) and Member 2's `reference_points.txt`, `websites.txt`, `social_pages.txt`, `delivery_references.txt`.

## Saved bus and train trips (added 8 Dec 2026)

`data/saved_routes.txt` (git-ignored), written by `SavedRoutes`, one route per line, fields split by `|` with FileStore escaping (`\p` for `|`, `\n` for a newline):

`id | studentId | savedAt | restaurantId | placeName | destinationArea | origin | lines | minutes | fareSen`

- `lines`: the buses and trains in order, joined by `>` (e.g. `Kelana Jaya Line>T790`).
- `fareSen`: Touch 'n Go fare in sen, `-1` when unknown. `minutes`: 1 to 600.
- Rules: at most 30 per student; saving the same place with the same lines again keeps one; a student can only remove their own; account deletion forgets them all. Bad input throws `TransitException` (HTTP 400). No location is stored.
- API: `POST /api/saved/routes`, `DELETE /api/saved/routes/{id}`, and `routes` in `GET /api/saved`.

Live trip (frontend `trip-live.js`): a started trip is kept only on the device (`localStorage`, key `fnf.trip.active`) and forgotten after 6 hours. `GET /api/bus/step?route=&from=&to=` gives the next buses of one line from one stop that go on to the other stop, the live buses among them, line problems and crowding.
The trip screen is full screen, like a car navigation app: the next move on a dark card (top left), arrival time, minutes and distance left on a card at the bottom (tap for the step list), and map buttons on the right (make small, whole trip, follow me). Turn-by-turn for a walk comes from `GET /api/bus/walk?fromLat=&fromLon=&toLat=&toLon=` (or `stop=` instead of the end point), asked for the planned walk's own start and end, never the student's position. The phone matches its GPS position to that path itself. Only when the student is more than 60 m off the walking route is their area (rounded to 0.001°, about 100 m) sent once, at most every 45 s, for a new walking route; it is never saved or logged.
With location on, the trip moves on by itself: at the stop it switches to waiting; 150 m along the bus or train's route means "on board"; within 60 m of the get-off stop it says "Get off now" and starts the walk. The manual step button is then only a quiet "Skip this step" in the details (it is the main button only without location).
Times left come from where the student is: a walk at 75 m/min along the path; a ride from the phone's GPS on the route at the plan's average speed (or the bus's own GPS when it is known); the wait from the next bus that can still be caught (`/api/bus/step` arrivals, live or timetable). The arrival time adds these up.
`GET /api/bus/live/area?south=&west=&north=&east=` gives every live GPS bus in a map area (at most 0.3° a side, widened to a 0.01° grid, up to 200 buses); the trip and Plan maps show them as small buses in their line's colour, and the buses of the trip's own lines with their number.


## Social search, "Hide me from Nearby" (8 Dec)
- `GET /api/social/search?q=` (signed in; 2 to 40 characters): students whose display name contains the words or whose student ID starts with the digits (4+), best match first, at most 20. Each result: `studentId, displayName, avatarFile, faculty, connectionStatus (NONE|OUTGOING|INCOMING|FRIEND), canRequestFriend, sharedRide`. Strangers see no course, residence or contact. Never returns yourself. Also `youCanBeFound`.
- Setting `searchable` (profiles.txt, `yes`/`no`, empty = yes): `no` hides you from search for strangers (friends and people you rode with still find you), and strangers can't send you a friend request. Changed with `PUT /api/auth/settings {"settings":{"searchable":"no"}}` or the link under the search results.
- Friend requests are allowed to: people from a shared ride, a mutually opted-in Nearby session, or anyone who lets others find them.
- Nearby: "Hide me from Nearby" stops sharing and clears your presence (`DELETE /api/social/location`); the choice is kept on the device (localStorage `fnf.nearby.hidden`) until "Show me in Nearby".

## Course rules check (8 Dec)
- No Java Collections in the backend's own code: lists and maps were replaced by plain arrays with counters and by records (the JSON the pages get is unchanged).
- `AIHelper.ask(String prompt)` uses `HttpURLConnection`; JSON is written and read with our own `util.JsonText` (string scanning, no library); the key comes from `config.txt` (fallback: `ai.api.key` setting); failures throw `AIServiceException`; every shown reply goes to `data/ai_log.txt`.
- `/mcp` and `MallDirectory` no longer use Jackson; `/mcp` tools answer in text (MCP `content`).

## Start trip for car, motorbike, bicycle and carpool (8 Dec)
- Plan › Drive, Bike and Carpool tabs have **Start trip** (Drive: the route you picked; Bike: cycling or motorbike; Carpool: only for a ride you are in). It opens the same live trip screen as bus and train.
- Car, motorbike and bicycle are one step you move yourself: turn-by-turn on the blue line from `GET /api/bus/walk?…&mode=car|bike` (FOSSGIS OSRM car/bike routers; foot stays the default). Time left = distance along the route at the plan's speed (car: TomTom/planned minutes; bicycle 15 km/h). Arrives by itself within 80 m (car), 50 m (bicycle).
- Carpool: first "Meet at <pickup point>" with a countdown to the departure time (pickup points have names, not map positions), then the ride on the car's route from your GPS; "on your way" after 300 m along the route, arrived within 100 m.
- Saved trips stay bus-and-train only.

## Waze-style trip for car, motorbike and bicycle; no "I'm at …" with location on (8 Dec)
- With location on (any accuracy) the trip never asks you to tap: it moves on by itself (arrival circles widen with a rough fix, up to +150 m) and catches up when you are already at a later stop. "Skip this step" stays as a quiet link in the details. Without location the card asks to turn it on; only when it is blocked is there a small "I'm here" fallback.
- Warnings on the road ahead (car, motorbike, bicycle): `GET /api/road/alerts?south=&west=&north=&east=` (area ≤ 0.5°, widened to a 0.01° grid). Speed cameras and traffic calming come from `data/road_features.txt` (OpenStreetMap, © OpenStreetMap contributors, ODbL; 8 cameras and 6,460 bumps/humps/raised crossings/rumble strips for 3.00–3.25 N, 101.50–101.80 E; refresh: `java -cp target/classes com.foodnotfound.api.RoadAlerts overpass.json 3.00 101.50 3.25 101.80 ../data/road_features.txt`); outside that area Overpass is asked live (30 s, failures wait 2 min). Accidents, jams, road works, closed roads/lanes, floods and broken-down vehicles come live from TomTom incidents (kept 2 min). The page keeps only those on your road, shows the next one ahead with its distance, puts them on the map and says them once. Bicycles skip cameras.
- Spoken directions with the phone's own voice ("In 300 metres, turn right onto …", then "Turn right"), on by default for car and bicycle, off for walking; the speaker button switches it. Your speed shows bottom-left while driving or cycling (red above a camera's limit).


## Settings file, Trips settings, Details journey time (8 Dec)
- All local keys and settings live in `backend/config.txt` (git-ignored; template `backend/config.example.txt`). `application.properties` imports it with `spring.config.import=optional:file:./config.txt[.properties],optional:file:./backend/config.txt[.properties]`; there is no `config.properties` any more.
- Settings › Trips (this device, localStorage; all on by default): trip alerts (`fnf.trip.notify`: phone notification in the background and a buzz; asks the browser on Save), spoken directions (`fnf.voice`), use my location during trips (`fnf.trip.location`; off = "I'm here" buttons).
- Restaurant Details › Getting there has a "Leaving" picker (now, in 30 min, in 1 hour, tomorrow 8 am / 12 pm / 7 pm): `GET /api/travel/restaurant/{id}?at=2026-12-09T08:00` (now to 7 days ahead). At night (11 pm–6 am) the empty bus-and-train answer says services have mostly stopped and to pick a later time.
