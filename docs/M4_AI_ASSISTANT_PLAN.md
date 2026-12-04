# Member 4 — AI assistant plan ("it knows me"), 4 Dec 2026

Owner decisions (4 Dec): personalise from history **on by default** with a Settings switch; greet by display name;
one gentle in-app card per visit; Saved page also shows ride / carpool / restaurant history; Tavily web search later.
Order: A → B → C → D (D later).

## Diagnosis (reproduced on a test server, 4 Dec)
1. ilmu.ai returns HTTP 429 in bursts; `AiHelper` gave up at once, so every reply was the Java fallback.
2. `IntentRouter`: any message of 12 characters or less counted as a follow-up, so "are u ai", "thanks", "lol" re-ran the last search.
3. `data/ai_log.txt` (MASTER_RULES 16) was not written by any code.
4. The Plan summary is one paragraph; each way should be its own line.

## Phase A — fix what's broken
- A1 `AiHelper`: one retry after 429/503 (wait ≤ 2 s, honours Retry-After); after a second failure skip the AI for 30 s (instant Java reply). Reply tag "AI" / "Quick reply".
- A2 Small talk ("are u ai", "who r u", "thanks", "lol", "ok", "bye"; EN/MS/ZH) answered; a short message only continues a search when it adds a slot or answers a pending question.
- A3 `data/ai_log.txt`: one line per AI reply shown (time, feature, source, text). No student ID, location or key.
- A4 Plan summary: one line per way (ride, bus & train, drive).

## Phase B — "it knows me"
Facts only from what the student gave the app, each with its source: residence (Settings), taste notes, saved restaurants, past rides (habits: area, weekday, time), own reviews, usual budget.
- B1 Java `StudentContext` (plain arrays) builds the fact list; the AI gets it only as labelled facts.
- B2 Personal greeting by time of day and habits.
- B3 "the usual", "same as last time", "somewhere new".
- B4 Reasons that name the fact ("because you saved …").
- B5 One dismissible in-app card per visit (Rides / Food).
- B6 "What do you know about me?" lists facts with Forget; Settings switch "Use my history to personalise" (on by default); guests have no memory.
- Saved page: ride / carpool history and restaurants from past rides.

## Phase C — talk like a person
Display name, short replies, language mirroring, one clarifying question at most, personal suggestion chips.

## Phase D — web search (later)
Tavily for intercity trips and service news only; ~5 searches per user per day; 24 h cache; every web fact shows its link.

## Unchanged rules
AI never invents restaurants, prices, halal status or routes; Java decides. Nothing saved without a tap except an explicit "remember …". No precise location stored or sent. Zero cost.

## Status
Kept in `docs/ilmucode/HANDOVER.md`-style notes at the end of each phase below.

**Phase A: implemented** (commits e2ecab4, 8ed44a0; pushed to `restaurant-integration`).

**Phases B, C, D: implemented, 4 Dec** (local commit, not pushed). Evidence: `mvn -o -q test` 759 tests, 0 failures, 7 skipped;
checked on a test server (8091) and in the browser.
- `RideHistory` (`data/ride_history.txt`): one line per rider when a ride departs; deleted with the account. Shown in Saved → Ride history with "Go again".
- `StudentContext` + `PersonalSpecialist`: habit = an area gone to at least twice (area names compared with `AreaDirectory.sameArea`, so "SS 2" = "SS2"); "the usual" / "same as last time" become a ride search, or say "You're already in the 7:30 pm ride…" when the student is on one; greeting by name, time of day and habit; Rides card (hidden when the student is already going); "Somewhere new" skips saved and ridden-to places; "what do you know about me" lists facts with sources.
- Settings: "Use my history to personalise" (`personalise`, default on). Off = no history, no card, no habit in the greeting.
- Not done: own-review facts (would need Member 3's `ReviewManager`); "usual budget".
- Phase D: `WebSearchService` (Tavily, key `search.tavily.key` in the ignored config) + `WebSpecialist`. Only intercity trips and train/bus breakdown news; query built from fixed templates and a town/line name, never the student's words; 5 searches per student and 30 per app per day; 24 h cache; only http(s) links shown, as buttons; no key → a plain Google search link. The AI does not re-word web results.
