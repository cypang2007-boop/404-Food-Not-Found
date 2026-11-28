# Member 4 Tickets — Carpooling & AI
Derived from `SPEC_MEMBER4_CARPOOL.md` v1.0 (27 Nov 2026). Each ticket has acceptance criteria expressed as tests. Do not mark done without its tests passing.

**Status 28 Nov 2026:** ALL SIX AI modules of the framework doc are implemented and live-verified, on top of the complete carpool system. 73/73 tests green. Every AI path has a Java validation gate and a manual fallback; AI never writes state, never decides, never blocks.

- Carpool core + chat + console (M4-1..M4-8): complete, verified.
- AI carpool interpretation (M4-9/M4-10): complete, live with ILMU Console key.
- **M-AI1 Food Discovery (P0):** `/api/ai/interpret-search` — NL food wish → cuisine/budget/rating/timeOfDay; one clarification question when cuisine or budget is missing (doc §3.1 example reproduced live); frontend AI box prefills the manual filters.
- **M-AI3 Review Intelligence (P1):** `/api/ai/restaurant/{id}/review-summary` — aspect-based sentiment over first-party written comments only; Java counts analysed reviews; honest negatives; doc data restriction respected (no external review text). Per-card "AI review summary" button in UI.
- **M-AI4 Outing Planning (P1):** `/api/ai/outing-plan` — assembles Java-verified carpool matches + transport link, AI narrates only, unresolved items listed, never claims confirmation. "Plan trip" section in UI.
- **M-AI5 Preference Memory (P2):** `/api/ai/preferences` (+suggest) — rule-based extraction (no model training per doc), user-approved saves only, key whitelist, TXT persistence, Preferences section in UI with remove buttons.
- **M-AI6 Moderation (P2):** `/api/ai/moderate` — flag-only (categories whitelisted in Java), never blocks; chat sends are checked and flagged content is marked for review with no action taken.

Demo data files reset. Note: review-summary currently reads the in-memory ReviewManager (Member 3's persistence is still TODO); when their TXT persistence lands, the endpoint reads the same store automatically.

## Phase 1 (before 29 Nov checkpoint)

### M4-1 — Models + validation
- Expand `CarpoolRequest`; add `CarpoolGroup` (groupId, requestId, destinationArea, departureDateTime, capacity, memberUserIds String[], memberCount, status) and `GroupMessage` (messageId, groupId, senderId, text, sentAt).
- Validation in manager create: destination non-blank, group size 2–8, departure within [now, now+14d], ISO-8601 enforced.
- **Tests:** blank destination → 400-style exception; size <2 and >8 rejected; past date rejected; >14d rejected; malformed datetime rejected; valid create passes.

### M4-2 — TXT persistence
- `FileStore` utility (read/write pipe-delimited lines, tolerant of empty file).
- `CarpoolManager` loads `data/carpool_requests.txt` + `carpool_groups.txt` at startup; appends new records; rewrites on join/leave/status change.
- **Tests:** create → reload → records equal; join rewrites file correctly; empty file loads as empty state.

### M4-3 — Matching engine
- `findMatches(destinationArea, departureDateTime, userId)`: OPEN, non-expired groups only; case-insensitive destination keyword containment; departure within ±30 min (configurable); excludes user's own group; has capacity remaining; sort by |time diff|, then destination similarity, then capacity.
- **Tests:** case-insensitivity, containment, both time-window edges (30 min in/out), own-group exclusion, full-group exclusion, sort order.

### M4-4 — Temporary group chat
- `ChatManager` with GroupMessage[] array + counter; send (members of OPEN group only, ≤500 chars); retrieve (chronological); persist to `data/group_messages.txt`.
- **Tests:** member sends OK; non-member rejected; closed group rejected; blank and >500-char rejected; chronological order; reload round-trip.

### M4-5 — Join / leave / closure
- Join: explicit, reject if closed/full/expired/already-member; capacity from group not request.
- Leave: remove member; group+request → CLOSED at memberCount 0; closed rejects joins and messages.
- Expiry: lazy check on access (departure passed → CLOSED).
- **Tests:** happy join; duplicate join rejected; full rejected; leave-last closes; closed group rejects join+message; expired group treated as closed.

### M4-6 — REST API layer
- Endpoints per spec §2.6; error contract 400/404/409 with `{"error": msg}`.
- **Tests (MockMvc):** create→match→join→message→leave→closure happy path; error codes for bad create, unknown group, join-after-close.

### M4-7 — Frontend carpool UI
- Carpool section in `frontend/`: create form, matches list with join, my-groups with chat + leave; loading/empty/error states; poll messages while chat open.
- **Acceptance:** demo script create→match→join→chat→leave→closure works against live backend.

### M4-8 — Demo data + end-to-end run (29 Nov)
- Seed demo records; run full flow; verify on `python -m http.server 5500` + `mvn spring-boot:run`.

## Phase 2 (by 4 Dec)

### M4-9 — AIHelper + interpret-carpool
- `AIHelper.ask(prompt)` via Zhipu/GLM (OpenAI-compatible, key from config.properties, base URL configurable); strict JSON output contract; validation gate per spec §4; malformed/invalid → manual fallback flag.
- **Tests:** valid extraction passes gate; malformed JSON rejected; out-of-range fields rejected; missing AI key → fallback response.

### M4-10 — AI integration into UI + manual fallback
- Natural-language textarea → interpret → prefill confirm form; fallback form always available.
- **Acceptance:** blueprint example sentence ("Next Friday at 7 PM from KK8 to SS2...") becomes a validated, user-confirmed request.
