# Member 4 Spec — Carpooling System & AI Assistance
**Version 1.1 · 27 November 2026 · Status: implemented (Phase 1 + Phase 2 M4-9/M4-10); 46/46 tests green**

This is the persistent specification for Member 4's workstream in 404 Food Not Found. All tickets, code and reviews trace back to this document. Changes require updating this file and re-approving with the team.

## 1. Ownership boundary
Member 4 owns the complete carpool workflow: request creation → destination/time matching → join/leave → group lifecycle → temporary chat, plus AI-assisted natural-language request interpretation. Members 2/3 models (restaurants, reviews) are consumed read-only; `userId` is a plain string supplied by the frontend (agreed 27 Nov).

**Division of authority (non-negotiable, from blueprint):** AI interprets, Java decides. All matching, capacity, validation and lifecycle rules live in Java. AI output is always validated before use, with a manual input fallback. The app never supplies drivers, books Grab, or adds a student to a group automatically — joining is always an explicit user action.

## 2. Functional spec
### 2.1 Models
- `CarpoolRequest`: `requestId`, `userId`, `destinationArea`, `departureDateTime` (ISO-8601, e.g. `2026-12-02T19:00`), `preferredGroupSize` (2–8), `status` (OPEN/CLOSED).
- `CarpoolGroup`: `groupId`, `requestId`, `destinationArea`, `departureDateTime`, `capacity` (creator's preferredGroupSize), `memberUserIds` (plain String[]), `memberCount`, `status` (OPEN/CLOSED).
- `GroupMessage`: `messageId`, `groupId`, `senderId`, `text`, `sentAt` (ISO-8601).

### 2.2 Rules
- **Validation (create):** destination non-blank; group size 2–8; departure must be within [now, now+14 days]; ISO-8601 format enforced.
- **Matching:** case-insensitive keyword containment on destination area (e.g. "SS2" matches "SS2" or "Petaling SS2") AND departure time within ±30 minutes (configurable via `carpool.time.tolerance.minutes`, default 30). Return list is sorted by absolute time difference, then destination similarity, then capacity available.
### 2.3 Group lifecycle
- Creating a request auto-creates an OPEN `CarpoolGroup` (creator = first member, capacity = creator's preferredGroupSize).
- Join: explicit user confirm; rejected if group not OPEN, full, expired, or user already a member.
- Leave: member removal; when `memberCount` reaches 0, group → CLOSED, request → CLOSED, chat rejected thereafter.
- Expiry: a group whose departure datetime has passed is CLOSED on next access (lazy check +  a sweep on load). CLOSED groups reject joins and messages.
- The exact restaurant need not match; only destination area + time window matter (per blueprint).
- The platform does not offer, match or book transport; messaging content is user coordination.

### 2.4 Temporary group chat
- Only members of an OPEN (non-expired) group can send/retrieve. Messages persist in `data/group_messages.txt` (one line per message, `|`-separated fields, chronological append).
- Retrieval returns messages in chronological order (oldest first).
- Empty/blank messages rejected; `sentAt` set server-side.

### 2.5 Persistence
All four record types persist in TXT files under `data/`, pipe-delimited, written via append, rewritten fully on structural changes (join/leave/status change). Arrays + counters in managers follow the assignment constraint. `CarpoolManager` owns `carpool_requests.txt` and `carpool_groups.txt`; `ChatManager` owns `group_messages.txt`.

### 2.6 API endpoints (all under `/api/carpools`)
| Method | Path | Purpose |
|---|---|---|
| POST | `` | Create request (auto-creates group) |
| GET | `/matches?destinationArea=&departureDateTime=&userId=` | Find compatible open groups |
| GET | `/all` | List all requests (debug/demo) |
| GET | `/groups/{id}` | Group details incl. members |
| POST | `/{id}/join` | Join group (body: userId) |
| POST | `/{id}/leave` | Leave; auto-close when empty |
| GET/POST | `/{id}/messages` | Retrieve/send chat messages |
| POST | `/api/ai/interpret-carpool` | AI interpretation (Phase 2, see §4) |
| GET | `/api/health` (owned elsewhere) | Health check |

Error contract: 400 for validation failures (missing/invalid fields, state conflicts), 404 for unknown groupId, 409 for join/message on closed group. Errors returned as `{"error": "message"}`.

### 2.7 Frontend (carpool section of app.js)
- Carpool page: create form (destination, datetime, group size), match list (cards showing destination, time, members/capacity, join button), my-groups list (chat, leave).
- The 29 Nov demo walks: create → match → join → chat → leave → closure.
- AI textarea is a nice-to-have; manual form entry is the guaranteed path (fallback when AI fails/unavailable).

## 3. Non-goals (v1)
No authentication, no payments, no ride booking, no real-time websockets (poll on view), no return-trip matching (separate feature), no driver supply. Persistence to TXT only, arrays only — no Java Collections in business logic (assignment rule).

## 4. AI interpretation (Phase 2) and deterministic double-check of AI output
**AI helper contract:** ILMU Console API (OpenAI-compatible, `https://api.ilmu.ai/v1/chat/completions`, model `ilmu-glm-5.3-flash`), key created at console.ilmu.ai and stored in `config.properties` (`ai.api.key`), base URL/model configurable. Input: free text like "Next Friday at 7 PM from KK8 to SS2, back by 9". Output: strict JSON with destinationArea, departureDateTime (converted to absolute ISO-8601 against the server date), preferredGroupSize. Malformed output → rejected → manual fallback. The AI never performs matching, never writes state, and its output requires user confirmation before a request is created.

**Java-side validation of AI output (always enforced):**
destination non-blank ≤80 chars; group size 2–8 or null (ask user); departure within [now, now+14d]; missing/invalid fields → frontend asks user manually (fallback). AI never writes to stores directly; interpretation result is returned to the user for confirmation before a request is created. This mirrors the post-training discipline: the model proposes (rollout), Java scores (verifiable reward), only passing attempts are accepted.

## 5. Testing strategy (agent + unit test integration)
JUnit 5 tests (spring-boot-starter-test, already in pom.xml) per component, every ticket's acceptance criteria as test cases:
- Validation: blank destination, out-of-range group size, past date, >14 days ahead, malformed datetime.
- Matching: destination keyword (case-insensitive, containment), ±30 min window (both edges), sorting order, capacity filtering.
- Lifecycle: auto-create group, join (happy, duplicate, full, closed, expired), leave → closure, closure rejects joins/messages.
- Chat: member-only send, non-member rejected, closed group rejected, chronological order, persistence round-trip after manager reload.
- AI gate: malformed JSON rejected, invalid extracted fields rejected, valid extraction passes through, missing key → manual fallback response.
- API layer via MockMvc: full create→match→join→chat→leave→closure happy path; 400/404/409 error codes.

## 6. Timeline (Phase 1 due 29 Nov)
- 27 Nov: models + validation + persistence (Ticket M4-1, M4-2)
- 27–28 Nov: matching engine + join/leave/closure (M4-3, M4-5)
-  28 Nov: chat (M4-4), API layer (M4-6), frontend carpool UI (M4-7)
- 29 Nov: end-to-end tests, demo data, Phase 1 checkpoint demo
- Phase 2: AI interpretation (M4-8) targeting 3 Dec per blueprint
- Post-training connection (context, not code): the AI gate in §4 mirrors the GRPO verifiable-reward idea — Java is the verifier; only validated interpretations count.

## 7. Open items for team agreement
- Whether return-trip coordination should be a separate carpool request or attached metadata (blueprint says separate; default: separate).
- Chat moderation hook (P2 content-moderation assistant may reuse the message gate).
- Max message length (default 500 chars) and chat retention after closure.
