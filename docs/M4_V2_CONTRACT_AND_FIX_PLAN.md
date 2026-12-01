# Member 4 — v2 Contract & 100-Problem Fix Plan
**28 Nov 2026 · Supersedes the identity rule in SPEC_MEMBER4_CARPOOL §1/§3 ("no authentication") — approved by Member 4.**

Three workstreams build against this file. **A** = backend carpool core + auth, **B** = AI/assistant backend, **C** = frontend. Do not change another workstream's files. If the contract is unclear, choose the simplest reading that satisfies the problem list and note it in your final report.

Hard rules that still apply everywhere (assignment + blueprint):
- Plain arrays + separate int counters for stored application objects. **No `ArrayList`/`List`/`Map`/`HashMap`/`Set` in A or B business code** (Spring/Jackson request records are fine; `String[]`, `String[][]`, custom small classes are fine).
- AI interprets, Java decides. The app never books rides, never supplies drivers, never auto-joins anyone.
- TXT persistence under the data dir (`carpool.data.dir`, default `../data`).
- Time zone for every "now" in A and B: `Asia/Kuala_Lumpur` via `com.foodnotfound.util.TimeUtil.now()` (config `app.timezone`, default `Asia/Kuala_Lumpur`).

---
## 1. Identity (student ID + PIN)
- **studentId**: exactly 8 digits, regex `^\d{8}$` (example `26005281`). This is the userId everywhere from now on.
- **PIN**: exactly 6 digits `^\d{6}$`.
- Stored in `data/user_pins.txt`: `studentId|saltHex|sha256Hex(salt+pin)|createdAt`. Never store the PIN itself.
- **#18 (29 Nov update) siswamail verification.** An account can only be created, and a forgotten PIN only reset, by someone who can read `<studentId>@siswa.um.edu.my` (domain = `auth.email.domain`). A 6-digit code is emailed there; nothing is auto-registered any more.
- `POST /api/auth/login` `{studentId, pin}` →
  - unknown ID → `404 {"code":"NOT_REGISTERED","error":"No account for this student ID yet — we'll email a code to your siswamail to create one"}`
  - known ID + correct PIN → `200 {studentId, token, created:false}`
  - wrong PIN → `401 {"error":"Wrong PIN for this student ID","code":"WRONG_PIN"}`; after 5 wrong tries in 10 min → `429 {"code":"LOCKED"}` for 5 min.
  - bad format → `400` with a friendly message ("Student ID must be 8 digits, e.g. 26005281" / "PIN must be 6 digits").
- `POST /api/auth/request-code` `{studentId, purpose:"register"|"reset"}` → `200 {"sentTo":"2600****@siswa.um.edu.my","expiresInMinutes":10,"delivery":"email"|"server-log"}`. The code is **never** in a response.
  - register for an existing ID → `409 ALREADY_REGISTERED`; reset for an unknown ID → `404 NOT_REGISTERED`.
  - 60 s per ID between codes → `429 CODE_COOLDOWN` ("Please wait 42 s …"); max 5 codes per ID per hour → `429 TOO_MANY_CODES`.
  - SMTP configured but sending failed → `503 {"code":"EMAIL_FAILED","error":"Couldn't send the email right now — try again in a minute"}` (no SMTP details).
  - SMTP not configured (demo mode) → the code is logged as a WARN on the server console ("EMAIL NOT CONFIGURED — verification code for 2600****: 123456") and `delivery:"server-log"`.
- `POST /api/auth/register` `{studentId, code, pin}` → `200 {studentId, token, created:true}`.
- `POST /api/auth/reset-pin` `{studentId, code, pin}` → `200 {studentId, token, created:false}`; sets the new PIN, clears the PIN lockout and **revokes every existing token** of that student.
- Code errors: wrong code → `401 WRONG_CODE` ("4 tries left" …); the 5th wrong try destroys the code; expired / used / destroyed / wrong purpose → `410 CODE_EXPIRED` ("request a new code").
- Codes: 6 digits from `SecureRandom`, stored only as salted SHA-256 in memory arrays (never on disk, lost on restart), valid 10 min, single use, bound to studentId + purpose, a new request replaces the old code, compared in constant time.
- Email: `util.SmtpMailer` (JDK sockets only, implicit TLS 465 or STARTTLS 587, AUTH LOGIN) behind the `util.Mailer` interface. Settings `mail.smtp.host/port/security/username/password`, `mail.from` live in the git-ignored `config.properties` (see `config.example.properties`).
- `POST /api/auth/logout` (token) → `200 {"ok":true}`. `GET /api/auth/me` (token) → `{studentId}`.
- Token: 32-byte `SecureRandom` hex. Sent as header `Authorization: Bearer <token>`. Valid 7 days. Persisted as sha256(token) in `data/auth_tokens.txt` (`tokenHash|studentId|expiresAt`) so a server restart doesn't log everyone out.
- Protected endpoint without a valid token → `401 {"error":"Please sign in with your student ID and PIN","code":"AUTH_REQUIRED"}`.
- The acting user is ALWAYS the token's studentId. Request bodies/params no longer need `userId`. If a body/param `userId` is present and differs from the token → `403 {"code":"NOT_YOU","error":"You can only act as yourself"}`.
- Java API (A provides, B consumes): `com.foodnotfound.service.AuthManager` with `String requireUser(String authorizationHeader)` (throws `AuthException`) and `String optionalUser(String authorizationHeader)` (returns null when absent/invalid).

## 2. Error format (global)
`ErrorResponse` JSON, nulls omitted: `{"error": "human message", "code": "MACHINE_CODE", "groupId": "...", "matches": [...]}`.
A provides a global `@RestControllerAdvice` (`ApiExceptionHandler`) so EVERY endpoint (incl. malformed JSON, missing params, wrong types, unknown routes, unexpected exceptions) answers in this shape and never leaks a stack trace. Status mapping:
| Exception | Status |
|---|---|
| `IllegalArgumentException`, malformed JSON, missing/invalid param, float for int | 400 |
| `AuthException` | 401 |
| `ForbiddenException` | 403 |
| `NotFoundException`, unknown route | 404 |
| `ConflictException` | 409 |
| `PersonalInfoException` | 422 |
| `RateLimitedException` | 429 |
| `CodeExpiredException` (#18) | 410 |
| `EmailFailedException` (#18) | 503 |
| anything else | 500 `"Something went wrong on our side — please try again"` (log it) |
Exceptions live in `com.foodnotfound.service`: `CarpoolException` (base, `extends RuntimeException`, has `String code`), and `ConflictException`, `NotFoundException`, `AuthException`, `ForbiddenException`, `RateLimitedException`, `PersonalInfoException` extend it. B adds `AIServiceException extends RuntimeException` for AI failures.
`application.properties`: `spring.jackson.deserialization.accept-float-as-int=false` (4.5 → 400, not silently 4).
#97 (29 Nov update): our code never imports Jackson. Error bodies are written by `ErrorResponse.toJson()` with our own `util.JsonText` and sent as `ResponseEntity<String>` with `Content-Type: application/json`. Spring Boot itself still uses Jackson internally to turn controller return values into JSON and to read request bodies — that is the framework, not our code (the property above configures it).

## 3. Carpool rules (A)
### Statuses
- `OPEN` before departure with seats left · `FULL` before departure, no seats · `DEPARTED` departure passed but < departure + 3 h (no joins, **chat still open** — people are meeting) · `CLOSED` everyone left, or departure + 3 h passed (chat closed).
- `closedReason`: `EVERYONE_LEFT` | `TRIP_FINISHED` (null while active). `closedAt` timestamp.
- Joins only when `OPEN`. Messages when `OPEN`/`FULL`/`DEPARTED`.
- When a group becomes CLOSED its messages are **purged** (memory + file) — documented retention policy. Closed groups/requests older than 24 h are compacted out of the arrays (so the 500/2000 caps never fill up permanently).

### Validation
- `destinationArea`: trimmed, spaces collapsed, 2–80 chars, allowed chars letters/digits/space and `- ' . , & / ( )` (reject `<`, `>`, `|` etc.). Canonicalised with `AreaDirectory`.
- `departureDateTime`: accept `yyyy-MM-ddTHH:mm` or `yyyy-MM-ddTHH:mm:ss`; stored normalised as `yyyy-MM-ddTHH:mm`. Must be ≥ now + `carpool.min.lead.minutes` (15) and ≤ now + 14 days. Strings with `Z`/offset → 400 "Use Malaysia local time like 2026-12-02T19:00".
- `preferredGroupSize`: whole number 2–8, **total including you**.
- `pickupPoint` optional, ≤ 40 chars, same charset (e.g. "KK8"); canonicalised via `AreaDirectory.canonicalPickup`.
- `returnBy` optional `HH:mm` (24 h).
- A user may not be a member of two active (OPEN/FULL/DEPARTED) groups whose departures are within ±60 min of each other → 409 `TIME_CONFLICT` (create and join). Same user creating same area within tolerance → 409 `DUPLICATE_GROUP` with `groupId`.

### Area directory (`com.foodnotfound.util.AreaDirectory`, arrays only)
~25 canonical destination areas around UM (e.g. SS2, SS3, SS15, SS21, Section 14, Section 17, PJ Old Town, Jaya One, Bangsar, Bangsar South, Mid Valley, Kerinchi, Pantai Dalam, Brickfields, KL Sentral, Damansara Uptown, Damansara Utama, TTDI, Bukit Bintang, Taman Paramount, Sea Park, Petaling Jaya, Kuala Lumpur, Sri Hartamas, Mont Kiara) each with aliases (e.g. Mid Valley: "midvalley", "mid valley megamall", "mvm") and neighbours (e.g. SS2 ↔ SS3, SS21, Sea Park).
- `static String key(String)` → lowercase alphanumerics only ("Mid Valley" → "midvalley").
- `static String canonicalName(String raw)` → canonical display name if raw is/contains a known alias, else tidy title-case of raw.
- `static String findInText(String text)` → canonical area mentioned in free text, **longest alias wins** ("Bangsar South" beats "Bangsar"); handles `ss 2`/`SS2`/`ss-2`; patterns `SS\d{1,2}` and `Section \d{1,2}` map to "SS<n>"/"Section <n>" even if not listed. Null if none.
- `static boolean sameArea(String a, String b)` → `key(canonicalName(a)).equals(key(canonicalName(b)))`. **No substring matching.**
- `static boolean areNeighbours(String a, String b)`.
- `static String[] allAreaNames()`; `static String[] neighboursOf(String)`.
- UM pickup points: KK1–KK13 (Kolej Kediaman), "Main Gate", "UM Central", "FSKTM", "Engineering", "Library", "UM LRT"/"Universiti LRT", "PASUM", "API". `static String findPickupInText(String)`, `static String canonicalPickup(String)`, `static boolean isKnownPickup(String)`.

### Matching
- Area: `sameArea` → `matchType:"SAME_AREA"`; else `areNeighbours` → `"NEARBY_AREA"` (ranked after all SAME_AREA); else excluded. Query < 2 chars → 400.
- Time: `diff = groupDeparture − queryTime` (minutes, signed). Accept if `−flexBefore ≤ diff ≤ +flexAfter`; defaults = `carpool.time.tolerance.minutes` (30), each 0–120.
- Exclude: not OPEN, full, groups where the requester is a member.
- Sort: SAME_AREA first, then |diff|, then pickup match, then seatsLeft desc.
- Explanations (Java-written, AI may only paraphrase): `whyMatched` e.g. "Same area: SS2" / "Nearby area: SS3 (next to SS2) — not the same destination"; `timeExplanation` e.g. "leaves at your exact time" / "leaves 10 min after your time" / "leaves 15 min before your time".

### Concurrency & files
- All public mutating/reading methods of `CarpoolManager`, `ChatManager`, `AuthManager` are `synchronized`.
- `FileStore`: escape `\` → `\\`, `|` → `\p`, newline → `\n`, CR → `\r`; unescape on read (lines without escapes still parse — legacy files). Writes are atomic (temp file + `Files.move(REPLACE_EXISTING, ATOMIC_MOVE)`, fall back to non-atomic move if unsupported). Per-file locking (static synchronized).
- New group fields are appended at the END of the line so old lines still load.

## 4. Carpool HTTP API (A implements, C consumes)
Public (token optional; if present, used to exclude your own groups):
- `GET /api/areas` → `{"areas":[{"name":"SS2","aliases":[...],"neighbours":[...]}], "pickupPoints":["KK1",...]}`
- `GET /api/carpools/matches?destinationArea=&departureDateTime=&flexBeforeMinutes=&flexAfterMinutes=&pickupPoint=` → `MatchResult[]`
- `GET /api/carpools` → `GroupSummary[]` of OPEN groups (no member IDs).
- **Removed:** `GET /api/carpools/all` (privacy).

`MatchResult` / `GroupSummary` (public; NEVER contains member IDs): `groupId, destinationArea, departureDateTime, status, memberCount, capacity, seatsLeft, pickupPoint, returnBy` + MatchResult only: `matchType, whyMatched, minutesFromQuery (signed), timeExplanation, pickupMatch (Boolean|null), returnNote (String|null)`.

Protected (token required):
- `POST /api/carpools` `{destinationArea, departureDateTime, preferredGroupSize, pickupPoint?, returnBy?, force?}` → `201` `GroupView` of the auto-created group. If compatible OPEN groups exist and `force` is not true → `409 {"code":"MATCHES_EXIST","error":"2 groups already go to SS2 around then — join one, or create yours anyway.","matches":[MatchResult...]}`.
- `GET /api/carpools/groups` → my `GroupView[]`: active groups + groups closed by `TRIP_FINISHED` in the last 24 h where I am still a member.
- `GET /api/carpools/groups/{id}` → `GroupView` (members only → else 403 `NOT_MEMBER`).
- `GET /api/carpools/{id}/members` → `{groupId, creatorId, members:[studentId...]}` (members only).
- `POST /api/carpools/{id}/join` `{}` → `GroupView`. 409 codes: `GROUP_CLOSED`, `GROUP_FULL`, `ALREADY_MEMBER`, `DEPARTED`, `TIME_CONFLICT`. Group IDs are matched case-insensitively (`gr-1` = `GR-1`).
- `POST /api/carpools/{id}/leave` `{}` → `GroupView` (CLOSED + `EVERYONE_LEFT` if last). If the creator leaves, the next member becomes creator.
- `PATCH /api/carpools/{id}` (creator only, else 403 `NOT_CREATOR`) `{departureDateTime?, preferredGroupSize?, pickupPoint?, returnBy?}` → `GroupView`. Capacity < memberCount → 400. Posts a SYSTEM chat message describing the change.
- `POST /api/carpools/{id}/remove` `{memberId}` (creator only) → `GroupView`; SYSTEM message "26005281 was removed by the creator".
- `POST /api/carpools/{id}/report` `{reportedUserId?, messageId?, reason}` (members only; reason 3–300 chars) → `{ok:true, reportId}`; appended to `data/reports.txt`.
- `GET /api/carpools/{id}/messages?after=GM-12` → `Message[]` newer than `after` (all if absent), members only. CLOSED → 409 `GROUP_CLOSED`.
- `POST /api/carpools/{id}/messages` `{text, allowPersonalInfo?}` → `Message`.
  - 400 empty / > 500 chars. 403 `NOT_MEMBER`. 409 `GROUP_CLOSED`.
  - 422 `PERSONAL_INFO` when text contains a Malaysian phone number, IC number, email or bank-account-like digit run and `allowPersonalInfo` is not true: `{"error":"This message looks like it contains a phone number. Send it anyway?","code":"PERSONAL_INFO"}`.
  - 429 `RATE_LIMITED`: > 5 messages per 10 s per user per group, or the same text repeated within 30 s.
  - Local rule-based moderation (EN/BM/中文 insults, scam phrases); **no external AI call for chat**. Flagged messages still send with `flagged:true`, `flagReasons:[...]`, and are appended to `data/moderation_log.txt`.
- Membership changes (join, leave, removed, edited, creator changed) post SYSTEM messages (`senderId:"SYSTEM"`, `type:"SYSTEM"`).

`GroupView` (members only): `groupId, requestId, creatorId, destinationArea, departureDateTime, pickupPoint, returnBy, capacity, memberCount, memberUserIds[], seatsLeft, status, closedReason, chatOpen (bool), messageCount, lastMessageId`.
`Message`: `messageId, groupId, senderId, text, sentAt ("yyyy-MM-ddTHH:mm:ss", no fractions), type ("USER"|"SYSTEM"), flagged, flagReasons[]`.

### Java API for B (A must provide exactly these; keep old ones compiling where cheap)
- `CarpoolManager.findExplainedMatches(String dest, String time, Integer flexBefore, Integer flexAfter, String pickup, String requesterId)` → `MatchResult[]`; convenience `findExplainedMatches(String dest, String time, String requesterId)`.
- `CarpoolManager.findMatches(String dest, String time, String requesterId)` → `CarpoolGroup[]` (still used by outing plan).
- `CarpoolManager.findWiderMatches(String dest, String time, int windowMinutes, String requesterId)` → `MatchResult[]` (same area, outside the normal window, within `windowMinutes`; `whyMatched`/`timeExplanation` say "outside your ±30 min window").
- `CarpoolManager.validateDeparture(String)` → `LocalDateTime` (throws IllegalArgumentException with friendly text), `validateInput(dest, time, size)`, `getTimeToleranceMinutes()`, `getMinLeadMinutes()`.
- `CarpoolManager.getGroup(String id)`, `join(id, userId)`, `getGroupsFor(userId)`.
- `AreaDirectory.*`, `TimeUtil.now()`, `TimeUtil.ZONE`, `AuthManager.requireUser/optionalUser`.

## 5. AI / assistant API (B implements, C consumes)
- `POST /api/assistant/chat` `{sessionId?, text}` + optional `Authorization`. Signed out → acts as guest (food/general help works; carpool actions return a "sign in first" reply). Response `TurnResult`: `reply, intent, slots (String[][] of [key,value]), actions[], aiComposed, sessionId`.
- `Action`: `type, label, value, confirm` where `confirm` is the confirmation question the UI must show before running (non-null for `join_group`). Types: `join_group` (value = groupId), `save_pref` (value = the student's own sentence to remember, e.g. `"I'm vegetarian"`, label "Remember this"; the frontend POSTs `{text: value}` and still accepts old `"cuisine=Japanese;maxBudget=25"` values), `open_maps` (url), `fill_search` (`"cuisine|budget"`), `fill_carpool` (`"destination|yyyy-MM-ddTHH:mm|groupSize|pickup|returnBy"`, empty segments allowed).
- Session IDs: `"AS-" + 16 random hex`; a session is bound to its studentId (guest sessions to a per-session guest marker); a sessionId from a different user, or unknown after restart → brand-new session with a NEW random id (never reuse the client's string).
- `POST /api/assistant/reset` `{}` → new sessionId string.
- `POST /api/ai/interpret-carpool` `{text}` → `{ok, destinationArea, departureDateTime, preferredGroupSize, pickupPoint, returnBy, flexBeforeMinutes, flexAfterMinutes, assumptions:[String], manualFallback, message}` — AI first if configured, rule-based fallback, Java-validated; never creates anything.
- **Taste notes** (module 5, 29 Nov — replaces the 4-key schema; details in SPEC_UNIFIED_ASSISTANT §9). Token required on every call, own data only; a `userId` that isn't the token's student → 403 `NOT_YOU`.
  - `GET /api/ai/preferences` → `{notes:[{id, text, createdAt, tags:[{kind, value, label, source}]}], summary:{likes:[label], avoids:[], diet:[], maxBudget, budgetLabel, minRating, ratingLabel, vibes:[], favourites:[], otherNotes:[text], noteCount, maxNotes}}` (notes newest first; summary = newest note wins per topic).
  - `POST /api/ai/preferences/preview {text}` → `{tags, conflicts:[String], message}` — nothing saved (live preview while typing).
  - `POST /api/ai/preferences {text}` → `{note, conflicts, duplicate, message, notes, summary}`. `{text, restaurantId}` saves a favourite (tag `fav:restaurant:<id>`). Old `{key, value}` bodies still work and become a plain-words note (cuisine → "Japanese food", maxBudget 1–500 → "Usually under RM25", minRating 0–5 → "At least 4 stars", favouriteRestaurantId → favourite).
  - `PATCH /api/ai/preferences/{id} {text}` → same shape, re-tagged. `DELETE /api/ai/preferences/{id}` → `{removed, message, notes, summary}`; another student's id → 404 `NO_NOTE`. Old `DELETE /api/ai/preferences?key=cuisine|maxBudget|minRating|favouriteRestaurantId` removes the notes that produced that kind (none → 404 `NO_PREFERENCE`).
  - Errors: empty / > 200 characters / hidden control characters → 400 `BAD_REQUEST`; 31st note → 409 `TOO_MANY_NOTES`. A note is never rejected for its content.
- `POST /api/ai/outing-plan` `{restaurantId?, restaurantName?, destinationArea, departureDateTime, origin?, returnNote?}` (token optional) — destination required; time validated like carpool (not past, ≤ 14 days); maps link uses `origin` (default "Universiti Malaya"). Response adds `departureLabel` (e.g. "Sun 29 Nov, 7:00 pm").
- `GET /api/ai/restaurant/{id}/review-summary` — label uses restaurant name when RestaurantManager has it.
- `POST /api/ai/moderate` — reviews; multilingual rules first, AI optional.

## 6. Frontend (C)
Single sign-in bar in the header (student ID + PIN, "Sign out"), token in `localStorage` (`fnf_auth` = `{studentId, token}`); every protected call sends `Authorization`. On any 401 → clear auth and show the sign-in bar with a message. No other User ID inputs anywhere.
#18 (29 Nov): "Create account" / "Forgot PIN?" links (and a NOT_REGISTERED sign-in) open an inline code flow in the same header: Send code → masked `sentTo` (or the demo-mode notice for `delivery:"server-log"`) → code + new PIN + confirm → Create account / Set new PIN → the usual `setAuth()`. Resend has a 60 s countdown; CODE_COOLDOWN, TOO_MANY_CODES, WRONG_CODE, CODE_EXPIRED, ALREADY_REGISTERED ("Sign in instead") and EMAIL_FAILED are shown inline; Esc / Back returns to sign-in.

---
## 7. The 100 problems → owner
(Original numbering from the 28 Nov picky-user test. Every item must be fixed or, where truly impossible, reported honestly with what was done instead.)

**A — carpool core / auth / persistence**
1 impersonation → token auth · 2 others can remove you → token auth · 3 "S" matches everything → AreaDirectory, no substring · 4 Bangsar South ≠ Bangsar → longest alias, neighbours only · 5 group closes at departure → DEPARTED state, chat open 3 h · 6 last-seat race → synchronized · 11 case duplicate IDs → 8-digit IDs + canonical group IDs · 12 `/all` leaks → removed, public views without member IDs · 14 non-members read chat → members only, closed → 409 · 15 phone numbers → 422 confirm · 16 chat sent to external AI → local rules only · 17 report/block → report endpoint (block is client-side hide, C) · 18 UM verification → student-ID format + PIN, and (29 Nov) account creation / PIN reset only with a 6-digit code emailed to `<studentId>@siswa.um.edu.my` (§1) · 19 HTML in destination → charset validation · 20 flags not stored → moderation_log.txt + honest wording · 21 Mid Valley/MidValley → key() · 22 trailing space → trim/canonical · 23 duplicate requests → DUPLICATE_GROUP / TIME_CONFLICT · 24 one-sided flexibility → flexBefore/flexAfter · 25 pickup point → field + ranking · 26 return trip → returnBy field + returnNote · 27 identical cards → groupId/pickup/return in views · 28 FULL status · 29 nearby areas → NEARBY_AREA, labelled · 30 departure in 1 min → 15-min lead · 31 edit request → PATCH · 32 creator role → creatorId, remove, hand-over · 33 notifications → SYSTEM messages + messageCount/lastMessageId (C shows unread) · 34 member list → GroupView/members · 35 nanosecond timestamps → seconds · 39 spam → 429 · 40 moderation latency → local, inside send · 41 retention → purge on close · 42 vanished groups → recently-finished groups kept 24 h with closedReason · 43 `|`/newline corruption → escaping · 44 4.5 → 400 · 45 mixed time formats → normalise · 46 caps fill forever → compaction · 47 crash mid-write → atomic write · 48 concurrent writes → locks · 49 error shape → global advice · 50 timezone → TimeUtil · 51 test leftovers → @TempDir / cleanup · 98 exception names → CarpoolException hierarchy · 99 `/members` endpoint.

**B — AI / assistant**
7 session leak → bound + random IDs · 8 "Riding" pickup → pickup only from known UM pickup points or "from X"/"pickup at X" · 9 invented drivers/fares → grounding gate: reject replies mentioning drivers/booking, and any RM amount or number of seats/groups not present in the verified data → fall back to the deterministic reply · 10 past-date plan → validation · 52 "make it bangsar" ignored → corrections override slots · 53 8pm still shows 7pm "matches" → only Java window results are matches; wider ones labelled "other times", never "my pick" · 54 "mid valley" → "Mid" → AreaDirectory.findInText first · 55 "back by 10" = 10am → return/departure hours without am/pm resolved to the evening reading after departure; state the assumption · 56 "at 7" = 7am → same, assumption stated ("7pm — say 7am if you meant morning") · 57 RM8 from "KK8" → budget only with RM/budget/under words, never from KK\d · 58 Malay → keywords (makan, murah, pedas, malam ni, esok, petang, tumpang, kongsi, nak pergi, dekat) · 59 Chinese → keywords (吃, 辣, 便宜, 拼车, 今晚, 明天, 晚上) and reply in the user's language when AI composes · 60 "in 3 weeks" → explain 14-day limit · 61 "join it" → refers to last listed groups (it/that/first/second/#2/option 1) → join_group action with confirm · 62 "vs" substring → word boundary · 63 cuisines/halal → CuisineDirectory (mamak, nasi lemak, Malay, Indian, banana leaf, Chinese, dim sum, Japanese, sushi, Korean, Thai, Vietnamese, Western, Italian, pizza, burger, fast food, Arab/Middle Eastern, vegetarian…) + dietary slot "halal"/"vegetarian" stated honestly as "not in our data yet — check before going" when data lacks it · 64 "what is 2+2 = 4" → "2 + 2 = 4." · 65 latency → skip AI classify/extract when rules are confident, one compose call max, AI timeout 20 s · 66 compose regex corruption → fall back instead of replaceAll · 67 general-knowledge asides → removed from prompt · 68 greeting over-promises → honest capability list · 69 plan without destination → 400 · 70 name vs area → area resolved from destination/restaurant text via AreaDirectory · 71 origin hard-coded → `origin` param · 72 garbage cuisine pref → CuisineDirectory validation · 73 favouriteRestaurantId → still accepted (C adds UI) · 75 Chinese insult → multilingual lists · 76 review summary label → restaurant name lookup · 77 empty restaurant data → assistant says honestly the restaurant list isn't loaded yet (Member 2) and offers carpool/trip help, never loops asking for cuisine · 78 interpret-carpool endpoint · 96 collections → arrays in all B files (+ AiController) · 97 HttpURLConnection in AiHelper; no Jackson in our code (own `util.JsonText` reader/writer) · 100 split the 1035-line orchestrator into focused classes (router/intent, slot extraction, carpool, food, plan/compare, smalltalk/refusal, reply composer + grounding gate).

**C — frontend**
13 (UI part) preferences only for signed-in self · 17 block = hide a member's messages locally + report button · 33 unread badges / title badge / polling of My Groups · 35 friendly time formatting · 36 incremental chat (`?after=`) · 37 auto-scroll when near bottom · 38 pause polling when tab hidden · 74 preference labels · 79 one sign-in bar · 80 one where/when form · 81 find matches first, create only via "Create my own group" (send `force:true` after the user saw matches) · 82 chips never produce past times · 83 datetime min/max · 84 "Total group size (including you)" · 85 inline errors next to the action · 86 new match wording · 87 friendly time in plan facts · 88 busy/disabled buttons (no double submit) · 89 numbered lists keep numbers · 90 history restore keeps formatting + actions · 91 history per student (and guest) · 92 assistant works signed-out for food/general · 93 join from assistant needs inline confirm · 94 aria-live, labels · 95 mobile bottom sheet with close/minimise. Plus UI for: pickup/return fields, area/pickup datalists from `/api/areas`, edit (creator), remove member (creator), report, members list, SYSTEM message styling, PERSONAL_INFO confirm, RATE_LIMITED message, MATCHES_EXIST flow, DEPARTED/CLOSED states, "Describe your trip" box → `/api/ai/interpret-carpool` prefill, plan form origin + validation, favourite button on restaurant detail.

---
## 8. End-to-end browser test (29 Nov, real backend + real frontend in Chrome)
Two students in separate browser profiles: sign-in, AI "describe your trip" (Malay), find → create → join (with confirm, double-click safe), chat (pipes, phone-number confirm, duplicate-spam block), unread badge + title count, assistant join-with-confirm, refusal, Chinese/Malay, mobile bottom sheet, leave → last member closes the group. Bugs found and fixed (pinned by `E2eRegressionTest`):
- "esok petang 5" lost the hour → BM part-of-day + bare hour pattern.
- "what time is it" looped on "What time do you want to leave?" → `clock` intent answers from Malaysia time and keeps the trip question open.
- "ok whatever, the second one" ignored → unanchored "the second one"; honest "I only listed 1 group".
- "(Assumed: changed destination …)" → "(Changed: …)" and "(Assumed: …)" listed separately.
- Rejected search left old results on screen → results cleared on any validation/API error.
- Match card said "Back by 10:00 pm" and "head back by 22:00" → only a comparison with the student's own back-by time is shown.
- AI form-fill was silent for ~10 s → "Reading…" status explains the wait; duplicate "nothing has been created" line removed.
- Header "Account created" message never cleared → clears after 8 s; placeholders now read "e.g. 26005281" / "6 digits"; favicon 404 fixed; anchored sections no longer hide under the sticky header; flexibility inputs sized for 2–3 digits.
Final: 177 backend tests green; all frontend JS passes `node --check`.

---
## 9. v3 additions (29 Nov — Product Direction v3, `M4_PRODUCT_DIRECTION.md`)
Additive only: every v2 field/endpoint keeps working. Rules unchanged (arrays + counters, no Jackson imports, AI interprets / Java decides, `TimeUtil.now()`).

### 9.1 Cost estimate per area
- `AreaDirectory.kmFromUM(String area)` → `Double` approximate road km from Universiti Malaya (aliases accepted), `null` when unknown. Every canonical area has one (e.g. Bangsar 4, Mid Valley 5, KL Sentral 6, SS2 6, Bukit Bintang 10). Hand estimates — only ever used for a labelled ESTIMATE.
- Config (`application.properties`): `rides.grab.base=5`, `rides.grab.per-km-min=1.0`, `rides.grab.per-km-max=1.6` (RM).
- `fareEstimate` (model `FareEstimate`) — on `MatchResult`, `GroupSummary` and `GroupView`; `null` when the area's km is unknown:
  `{"km":6.0,"totalMin":11,"totalMax":15,"perPersonMin":3.0,"perPersonMax":4.0,"sharedBy":4,"label":"≈ RM 3–4 each if 4 share (estimate)","nowSharedBy":1,"nowPerPersonMin":11.0,"nowPerPersonMax":15.0,"nowLabel":"≈ RM 11–15 if it left now with just 1 rider (estimate)"}`
  - total = base + km × perKm (min / max), rounded to whole RM. Per person rounds **up** to RM 0.50.
  - `sharedBy` / `perPerson*` / `label` = ÷ capacity (the full group). `nowSharedBy` / `nowPerPerson*` / `nowLabel` = ÷ current members ("if it left now").
  - Labels: `"≈ RM 3–4 each if 3 share (estimate)"`, halves as `"≈ RM 5.50–7.50 each …"`, one rider `"≈ RM 9–12 if you ride alone (estimate)"`.
- `MatchResult` also gains `departureLabel` and `leavesIn` (formats in 9.3); the MATCHES_EXIST error body includes all three.

### 9.2 Real fare split
- `POST /api/carpools/{id}/fare` (token, **members only**) `{"total": 18.40}` → `GroupView`. `{"total": null}` clears it. A numeric string (`"18.40"`) is accepted too.
  - 400: missing `total`, not a number, more than 2 decimals, outside RM 0.50–500, malformed body. 401 no token. 403 `NOT_MEMBER` / `NOT_YOU` (body `userId` ≠ token). 404 unknown group. 409 `GROUP_CLOSED`. Allowed while OPEN / FULL / DEPARTED.
  - Posts a SYSTEM chat message: `"26005281 set the Grab fare: RM 18.40 ÷ 3 = RM 6.15 each"` / `"26005281 cleared the Grab fare"`. Setting the same value again posts nothing.
  - Persisted as an extra field `fare` ("18.40") at the END of the `carpool_groups.txt` line; older lines load with no fare.
- `GroupView` gains `fareTotal` (number|null), `farePerPerson` (= fareTotal ÷ memberCount rounded **up** to RM 0.05, number|null — recomputed on every read, so it follows joins/leaves), `fareEstimate`, `departureLabel`, `leavesIn`.

### 9.3 Rides board
- `GET /api/carpools/board?area=&day=today|tomorrow|week&from=HH:mm&to=HH:mm` — public; a valid token only flags `mine:true` on groups I'm in (they are not hidden); signed out → `mine:null`.
  `{"sections":[{"key":"tonight","title":"Tonight","groups":[GroupSummary…]},{"key":"tomorrow","title":"Tomorrow · Mon 30 Nov","groups":[…]},{"key":"later","title":"Later this week","groups":[…]},{"key":"next","title":"Next week","groups":[…]}],"popularAreas":["SS2","Mid Valley",…],"total":4}`
  - Only OPEN and FULL groups whose departure is strictly in the future; FULL ones are included with `seatsLeft:0`. Sorted by departure. Sections with no groups are omitted.
  - `tonight` = today (title `"Tonight"`, or `"Today"` when any group today leaves before 5 pm); `tomorrow`; `later` = day 2–6; `next` = day 7–14 (added so groups more than a week out are not lost).
  - `day` absent = everything upcoming; `today` (alias `tonight`), `tomorrow`, `week` = today … today+6. Anything else → 400.
  - `from` / `to` = time of day, inclusive; `to` before `from` wraps past midnight (22:00–02:00). Bad format → 400.
  - `area` → same area (`nearby:false`) or AreaDirectory neighbour (`nearby:true`); others excluded; no area → `nearby:null`. Unsafe text → 400.
  - `popularAreas` = areas with the most OPEN groups in the next 7 days (most first), then the defaults SS2, Mid Valley, Bangsar, KL Sentral, Bukit Bintang, SS15; no duplicates, max 8.
- `GroupSummary` (also `GET /api/carpools`) is now: `groupId, destinationArea, departureDateTime, status, memberCount, capacity, seatsLeft, pickupPoint, returnBy, mine (Boolean|null), nearby (Boolean|null), fareEstimate, departureLabel, leavesIn`. Still no member IDs.
- `departureLabel`: `"Tonight 7:30 pm"` (today from 5 pm) / `"Today 2:00 pm"` / `"Tomorrow 7:00 pm"` / `"Fri 4 Dec, 7:00 pm"`. `leavesIn`: `"in 25 min"` / `"in 2 h 10 min"` / `"in 3 h"` / `"in 1 day"` / `"in 3 days"` / `"leaving now"` / `"departed"`.

### 9.4 Assistant
- **Explicit remember** (supersedes the "never saves from chat" rule of SPEC_UNIFIED_ASSISTANT §1/§7 for this one case): a command anywhere in the message — EN `remember`, `save this/that`, `note that/this`, `keep in mind`; BM `ingat`, `simpan`; 中文 `记住` — plus taste content (TasteTagger finds a tag) in a **statement** → saved immediately (signed in only; guests get "Sign in first"). Note text = the message without the command words ("I love japanese, spicy, remember" → "I love japanese, spicy"). Reply `"Saved: “I love japanese, spicy” → 🍣 likes Japanese · 🌶 likes spicy"` (plus "This replaces your older note …" lines on a conflict) and action `{"type":"undo_pref","label":"Undo","value":"<noteId>","confirm":null}`; the UI's Undo calls the existing `DELETE /api/ai/preferences/{id}`. Duplicate → "I already have …", no Undo. 31st note → the TOO_MANY_NOTES message.
  - Questions LIST the notes: ends with `?`, starts with what / which / do you / did you / tell me / show / list / apa / adakah, or mentions "about me" / 吗 / 什么 ("what do you remember about me", "do you remember that I love spicy food?").
  - "Remember I like this" (food chip) → the last food search in words ("I like spicy Japanese food").
  - A command with no taste content ("remember my exam is on friday") still only offers `save_pref` "Remember this". Implicit statements ("I'm vegetarian") are unchanged.
- `TurnResult.usedNotes: String[]` — tag labels of the student's notes that really influenced this reply: Recommender effects on the listed picks (recorded where the score changed, `Recommender.Scored.usedNotes`). `[]` otherwise (guests, a note the data can't check, and every memory reply — save / list / forget — since those replies already show the notes).
- `TurnResult.suggestions: String[]` — 2–4 chips chosen by Java (`service.assistant.Suggestions`), each sending its exact text:

  | State | Chips |
  |---|---|
  | greeting / general / refusal / out-of-domain | Who's going out tonight? · Something spicy under RM15 · Plan Friday 7pm dinner at Mid Valley |
  | carpool list with matches | Join the first one (signed in only) · Show 8pm instead (= trip time + 1 h) · Start my own ride |
  | carpool list, other-times only | Join the first one (signed in) · Nearby areas? · Start my own ride |
  | carpool, no groups | Try 30 min later · Nearby areas? · Start my own ride |
  | plan with / without matches | Join the first one · Compare Grab vs LRT · Start my own ride / Try 30 min later · Compare Grab vs LRT · Start my own ride |
  | asked where / what time / what cuisine | SS2 · Mid Valley · Bangsar / 7pm · 8pm · Tomorrow 7pm / Japanese · Malay · Under RM15 |
  | food list | Cheaper options · Somewhere near <area or SS2> · Remember I like <cuisine> food (signed in, not saved yet) |
  | saved / memory list | What do you remember about me? · Recommend something for me / Recommend something for me · Forget <liked thing> |

  New routes behind the chips: "Who's going out tonight?" / "Any rides tomorrow?" list that day's board (join buttons with confirm); "Start my own ride" answers with a prefilled `fill_carpool` (+ fare estimate; nothing is created); "Nearby areas?" lists same-day groups to neighbouring areas; "Try 30 min later" moves the trip time (not the flexibility); "Show 8pm instead" is a time correction; "Cheaper options" lowers the budget by RM5 (first time = RM15). Joining still always needs the confirm.

### 9.5 Files
`util/AreaDirectory` (km), `util/TimeUtil` (labels), `model/FareEstimate`, `model/RidesBoard`, `model/GroupSummary|GroupView|MatchResult|CarpoolGroup`, `service/CarpoolManager` (rates, `fareEstimate`, `view`, `setFare`, `parseFareCents`, `board`, `boardDay`), `controller/CarpoolController` (`/board`, `/{id}/fare`), `service/Recommender` (usedNotes), `service/assistant/*` (TasteMemory, Suggestions, CarpoolSpecialist, FoodSpecialist, IntentRouter, SlotExtractor, TurnContext, Turns, Draft, TurnResult). Tests: `RidesV3Test`, `AssistantV3Test`, `RidesV3ApiTest`.

### 9.6 Final polish (29 Nov)
- **No internal IDs in assistant text.** Ride lines read `SS15 · Tomorrow 12:30 pm · 1 seat left · ≈ RM 9–13 each if 2 share (estimate)`; numbered (`1.`) only when more than one ride is listed, best fit = "the first one". The group ID stays only in `join_group.value` (and the session's `lastListed`), so "join the first one" / a typed "join GR-3" still work. Confirm text: `Join the ride to SS2, Tomorrow 7:00 pm? …` (no ID). The AI composer never sees IDs; the gate's `mustMention` is now the top ride's **destination**, and any `GR-n` in an AI reply is rejected (not in the data).
- **`usedNotes`** is `[]` for memory replies (see 9.4).
- **Memory wording follows the language** (same detection as the safety lines, `ReplyComposer.language`, plus BM command words `ingat/simpan/lupakan/padam/buang`): offer line, `save_pref` label (`Remember this` / `Ingat ini` / `记住`), `Saved:` / `Disimpan:` / `已保存：`, Undo (`Undo` / `Batal` / `撤销`), list, forget and sign-in lines. Tag labels (🌶 likes spicy) stay as they are. The "Understood … (not saved yet)" acknowledgement is now Java-only in all three languages (the AI kept saying "Noted" / "已记下" / "dah direkod" next to "not saved"); the gate also rejects those words. A taste statement after an offer ("我不吃辣") is a new statement, never a "no". Board/search AI instructions end after the list (the app appends the join line).
- **Keyboard:** chip groups are one tab stop each (roving tabindex): area/day/time filters are `role="radiogroup"` with `role="radio"` + `aria-checked`; assistant starters/suggestions/action rows, chat quick replies and taste examples are `role="toolbar"`. Arrow keys / Home / End move, Enter / Space activates.
- **Chips + tag labels follow the language** (`Suggestions.localise`, applied in `Turns.finish` with `TasteMemory.lang`): e.g. BM "Masuk yang pertama" / "Mulakan perjalanan sendiri" / "Esok ada siapa nak pergi?", 中文 "加入第一个" / "我自己发起" / "明天有谁去？"; dynamic chips too ("Tukar ke 8pm", "Lupakan spicy", "SS2 附近吃的"). Every localised chip routes like the English one (`ChipLocalisationTest`). Tag labels in assistant replies use `TasteTagger.label(tag, lang)` ("🚫 elak makanan laut" / "🚫 不吃海鲜"); My tastes stays English.
- **Start-a-ride time chips** are a radiogroup with roving tabindex too. **My trips** cards and carpool error messages no longer show the group ID.
- **CLS:** the `<head>` script adds `html.assistant-first` when the assistant will be restored open, so the page makes room for it at first paint; the area-chip row and the account area keep their height before the scripts fill them. Lighthouse CLS 0.198 → 0.0003 (desktop), 0.016 → 0.0003 (mobile).

