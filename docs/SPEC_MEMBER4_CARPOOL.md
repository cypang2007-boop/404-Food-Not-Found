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
