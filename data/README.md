# Data files

The sample CSV is illustrative placeholder data, not a verified restaurant list.

Before collecting project data:
1. Agree and verify the UM reference coordinate.
2. Obtain a reliable UM campus boundary polygon.
3. Apply both the 10 km radius and campus exclusion.
4. Retain OpenStreetMap attribution and comply with ODbL/Overpass policies.
5. Do not permanently store Google Places content unless current terms permit it.

## Member 4 files: carpool, chat, sign-in (v2)

All files are UTF-8 text, one record per line, fields separated by `|`.
**Escaping (#43):** inside a field `\` is stored as `\\`, `|` as `\p`, a newline as `\n` and CR as `\r`,
so chat text containing pipes or line breaks can never break a line. Lines written before v2 had no
escapes and still load. New fields are only ever appended at the end of a line, so old lines stay readable.
Full rewrites are atomic (#47): a `*.tmp` file is written first, then moved over the original.
The folder is set by `carpool.data.dir` (default `../data`).

| File | Line format |
|---|---|
| `carpool_requests.txt` | `requestId\|studentId\|area\|departure\|groupSize\|status\|pickupPoint\|returnBy\|closedAt` |
| `carpool_groups.txt` | `groupId\|requestId\|area\|departure\|capacity\|memberCount\|member1,member2\|status\|creatorId\|pickupPoint\|returnBy\|closedReason\|closedAt` |
| `carpool_counters.txt` | `nextRequestId\|nextGroupId` (IDs are never reused after old records are compacted) |
| `group_messages.txt` | `messageId\|groupId\|senderId\|text\|sentAt\|type(USER/SYSTEM)\|flagged\|reason1,reason2` |
| `chat_counters.txt` | `nextMessageId\|nextReportId` |
| `moderation_log.txt` | `messageId\|groupId\|senderId\|reasons\|sentAt\|first 200 chars of text` |
| `reports.txt` | `reportId\|groupId\|reporterId\|reportedStudentId\|messageId\|reason\|createdAt\|reported message text` |
| `user_pins.txt` | `studentId\|saltHex\|sha256Hex(salt+pin)\|createdAt`. The PIN itself is never stored |
| `auth_tokens.txt` | `sha256Hex(token)\|studentId\|expiresAt`. The token itself is never stored. A PIN reset (#18) removes every token of that student |
| `social_connections.txt` | `requesterStudentId\|recipientStudentId\|PENDING/ACCEPTED`. Friend requests are mutual-consent; no direct messages are stored here |

**Email verification codes (#18) are memory-only.** The 6-digit sign-up / forgot-PIN codes are kept as salted
SHA-256 hashes in arrays inside `AuthManager` and are never written to any file; restarting the server forgets them
(students just request a new one). SMTP settings live in `backend/src/main/resources/config.properties` (git-ignored), not here.

Times are Malaysia local time (`Asia/Kuala_Lumpur`): departures as `yyyy-MM-ddTHH:mm`, timestamps as `yyyy-MM-ddTHH:mm:ss`.

### Retention policy (#41, #42, #46)
- **Group chat is temporary.** When a group becomes `CLOSED` (everyone left, or 3 hours after departure),
  all of its messages are deleted from memory and from `group_messages.txt`.
- **Closed groups and requests** stay visible to their members for 24 hours (closedReason `TRIP_FINISHED`), then are
  removed from the files, so the 500-record limit never fills up permanently.
- **Expired sign-in tokens** (older than 7 days) are dropped from `auth_tokens.txt` on startup.
- **Nearby presence is memory-only.** Broad campus areas and temporary GPS coordinates are never written to disk; location presence expires after 10 minutes without an update and the frontend clears it when Social is left or its tab is hidden. GPS coordinates are used only to calculate a coarse “within 1 km” match and are never returned by the API. The Social screen requests browser GPS permission automatically on entry; if allowed, updates continue only while Social is open.
- **Kept for safety review:** `moderation_log.txt` (only flagged messages, first 200 characters) and `reports.txt`
  (with a copy of the reported message, because the chat itself is deleted). These are not purged automatically.
  The team deletes them by hand at the end of the semester.
- Do not commit real student IDs, PIN hashes or tokens. Use test IDs for demos.
