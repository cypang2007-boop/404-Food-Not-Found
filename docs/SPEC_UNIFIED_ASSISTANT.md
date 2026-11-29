# Spec v3 — Unified AI Assistant
**28 November 2026 · supersedes v2. Fixes the B items of `M4_V2_CONTRACT_AND_FIX_PLAN.md` §7 (picky-user test, 28 Nov).**

## 1. Principle (unchanged)
One assistant, many specialists, one memory. **Java decides everything; the AI only re-words verified data.** The assistant never books rides, never supplies drivers and never joins anyone or saves anything from chat: every state change is a button the student taps and confirms.

## 2. Architecture (#100 — the 1035-line orchestrator is split)
```
POST /api/assistant/chat {sessionId?, text}  + optional Authorization
  AssistantController ── token → studentId (or guest); body userId ≠ token → 403 NOT_YOU
  AssistantOrchestrator (thin coordinator, ~95 lines)
   1. SessionStore.obtain(sessionId, studentId)        #7 private sessions
   2. SlotExtractor.extract(text) (+ WhenParser)        rules only, EN / BM / 中文
   3. IntentRouter.route(text, slots, topic)            rules only (#62, #65)
   4. TurnContext.applyExtraction()                     new values overwrite old (#52)
   5. specialist → Draft (Java reply + verified data + buttons)
        CarpoolSpecialist  search / join reference / return trip
        PlanSpecialist     trip plan / compare / maps link
        FoodSpecialist     Recommender ranking / honest "no data"
        SmalltalkSpecialist greeting / maths / refusal / de-escalation / general
        TasteMemory        module 5 taste notes: "Remember this" offers, "what do you know about me", "forget …"
   6. ReplyComposer.compose(Draft)                      ≤ 1 AI call + grounding gate
   7. Turns.finish → TurnResult {reply, intent, slots String[][], actions[], aiComposed, sessionId}
```
All classes live in `com.foodnotfound.service.assistant` (plus `util.CuisineDirectory`). No file is over ~280 lines and every fix is commented with its problem number (`// #57`). Plain arrays + counters only (#96): `Slots` (fixed key list), ring buffers for the turn log and preference signals, a bounded session array.

| Class | Job |
|---|---|
| `SessionStore` | `"AS-"+16 random hex` ids (SecureRandom); a session belongs to a studentId or to a per-session guest marker; an unknown/foreign id → a brand-new session with a new id (the client's string is never adopted); full → evict the least-recently-used session. |
| `WhenParser` | dates (today/tonight/esok/明天/weekdays incl. BM and 中文, "next Friday", "in 3 days", "5 Dec") and times (7pm, 19:00, 1900hrs, jam 8, 7点, "at 7"). Masks SS2/KK8/Section 14/RM/group sizes/durations first. |
| `SlotExtractor` | destination, pickup, group size, flexibility, budget, cuisine, dietary, spicy, return place. |
| `IntentRouter` | whole-word keyword routing, BM and 中文 keywords, follow-ups keep the topic. |
| `CarpoolSpecialist` | numbered matches + separate "other times" list, join buttons with `confirm`, "join it". |
| `PlanSpecialist` | plan with matches, labelled estimates, Google Maps transit link, return note; compare; maps. |
| `FoodSpecialist` | Recommender ranking (with the student's taste notes) or the honest "restaurant list not loaded" reply; dietary honesty; data-limit caveats for notes; the notes go to the composer as labelled context. |
| `SmalltalkSpecialist` | honest capability list, `Arithmetic`, refusal, de-escalation, general. |
| `TasteMemory` | module 5 in the chat (§9): `save_pref` offers for memorable sentences, the "same cuisine twice" offer, "remember …", "what do you know about me", "forget …". |
| `ReplyComposer` | the one AI call, language instruction, grounding gate. |
| `CarpoolInterpreter` | `/api/ai/interpret-carpool` (AI + rules, Java-validated). |

## 3. Rules that fix the picky-user problems
- **#8 pickup** only from `AreaDirectory.findPickupInText` (KK1–13, Main Gate, …) or an explicit "from X" / "pickup at X" / "pick up at X" where X is a place (never a verb: words ending in -ing, "anyone", …). "anyone riding to SS2" → no pickup.
- **#52 corrections** — every value stated in the new message overwrites the slot ("make it bangsar", "change to X", "actually X", "X instead", "not SS2, X"); the change is announced ("changed destination: SS2 → Bangsar"). A *fresh* trip (new destination + new day/time, not a correction) drops the previous trip's pickup, return time, flexibility and group size.
- **#53** only `findExplainedMatches` results are matches ("Best fit" = the first one). `findWiderMatches` results from the same day are listed under "Other times the same day (outside your ±30 min window — not matches for your time)" and can never be the best fit; the gate rejects an AI reply that calls them a pick.
- **#54** `AreaDirectory.findInText` first ("mid valley" → Mid Valley), then a capture of up to 3 words after to/ke/near/dekat that stops at time/day/filler words. Unknown places are used as typed and the reply says so.
- **#55/#56 am/pm** — an hour 1–11 without am/pm is pm unless morning words are used (morning, pagi, breakfast, sarapan, 早上); a return time is the first such clock time after the departure ("back by 10" after 7 pm = 22:00). Java always appends the assumption: "(Assumed: 7:00 pm — say 7am if you meant morning; no day given, so I took tomorrow (Sun 29 Nov))".
- **#57 budget** only with RM / budget / under / below / max / bawah / within / "N ringgit" / "N bucks"; digits inside words (KK8, SS2) are never money.
- **#58/#59 languages** — BM: makan, lapar, murah (→ under RM15, stated), pedas, malam ni, esok, petang, pagi, tumpang, kongsi grab, naik sekali, nak pergi, dekat/kat. 中文: 吃, 饿, 辣, 便宜, 拼车, 一起去, 搭车, 今晚, 明天, 晚上, N点. The AI is told to reply in the student's language; Java fallbacks stay English.
- **#60** "in 3 weeks", "next month" or a date > 14 days ahead → the reply explains the 14-day planning limit.
- **#61** the last listed group IDs are remembered; "join it / that / the first / second / #2 / option 1 / GR-3" → a `join_group` button with `confirm` ("Join GR-3 to SS2 on Sun 29 Nov, 7:00 pm? You'll arrange the ride together."). Signed out → "Sign in first". Chat never calls `join`.
- **#62** keywords are whole words; "vs" only means *compare* next to transport words (grab vs lrt).
- **#63** `CuisineDirectory`: Malay, Mamak, Malaysian, Indian, Chinese, Japanese, Korean, Thai, Vietnamese, Western, Italian, Pizza, Burger, Fast food, Middle Eastern, Vegetarian, Seafood, Indonesian, Cafe, Dessert, with EN/BM/中文 aliases (nasi lemak, banana leaf, dim sum, sushi, ramen, 日本, 韩国, 中餐…). Dietary: Halal, No pork, Vegetarian — the dataset has no such field, so the reply says "Halal status isn't in our data yet — please check with the restaurant before you go."
- **#64** `Arithmetic`: "what is 2+2" → "2 + 2 = 4." (digits, + − × ÷ and brackets only; nothing is evaluated as code).
- **#68** greeting lists only real features (carpool groups, trip plan with Google Maps transit link and labelled estimates, preferences, restaurants once loaded).
- **#77** empty `RestaurantManager.getAll()` → honest "the restaurant list isn't loaded yet", repeats what was understood, offers carpool/trip help and a `fill_search` button; the cuisine question is asked at most once per session.

## 4. The AI call and the grounding gate (#9, #65–#67)
- **At most one AI call per turn** (compose). No AI classification or extraction: rules are instant and predictable. `ai.timeout.seconds=20`; on timeout/error the Java reply is sent.
- The AI is skipped where the Java text is already complete: greeting, maths, refusal, de-escalation, join, too-far, and English carpool lists and plans (the AI re-words those only for BM/中文 messages). Food, general chat and non-English replies are composed.
- Prompt: use ONLY the VERIFIED DATA; no general knowledge (the v2 "general-knowledge asides" permission is removed, #67); never mention drivers, booking or confirmation; copy IDs/times/RM exactly; estimates are called estimates; reply in the student's language; word limit.
- **Gate** — the AI text is rejected whole (never patched, #66) and the Java reply is used when it: mentions drivers / booking / reserving / "confirmed" / "I've joined" (honest negations such as "nothing is booked" are allowed), "famous/known for", contains an RM amount, a seat/group count, a group ID or a link not present in the data, quotes a fare without an estimate word, drops the top match's ID, or calls an other-times group a pick. Rejections are logged with the reason. The same gate checks the `/api/ai/outing-plan` narrative.

## 5. Endpoints
| Method | Path | Notes |
|---|---|---|
| POST | `/api/assistant/chat` | `{sessionId?, text}`, token optional (guest otherwise); body `userId` ≠ token → 403 `NOT_YOU`; text 1–1000 chars. |
| POST | `/api/assistant/reset` | `{}` → new session id (plain string). |
| POST | `/api/ai/interpret-carpool` | `{text}` → `{ok, destinationArea, departureDateTime, preferredGroupSize, pickupPoint, returnBy, flexBeforeMinutes, flexAfterMinutes, assumptions[], manualFallback, message, source}`. AI asked first when configured; the rule reading wins on conflicts, the AI fills gaps, an AI place must appear in the text, every field passes `CarpoolManager` validation. Never creates anything. |
| POST | `/api/ai/outing-plan` | `{destinationArea, departureDateTime, origin?, restaurantName?, restaurantId?, returnNote?}`. Destination required (#69), area resolved from the destination text, then the restaurant name/address (#70); departure validated like a carpool (#10); `origin` default "Universiti Malaya" in the Maps link (#71); adds `departureLabel` ("Sun 29 Nov, 7:00 pm"), `destinationArea`, `origin`; `carpoolOptions` are `MatchResult`s (no member IDs). |
| GET/POST/PATCH/DELETE | `/api/ai/preferences` (+ `/preview`, `/{id}`) | module 5 taste notes, see §9. Token required, own data only, mismatching `userId` → 403 (#13). |
| POST | `/api/ai/moderate` | `ChatRules.flagReasons` + `personalInfoKind` first (EN/BM/中文, e.g. 你是个白痴 → harassment); AI only as a second opinion when the rules find nothing; `aiUsed` + `message` say which was used (#75). |
| GET | `/api/ai/restaurant/{id}/review-summary` | `restaurantLabel` = name from `RestaurantManager` (#76). |
All errors use the global `{"error","code"}` shape (the local `@ExceptionHandler`s were removed).

## 6. AI client (#97)
`AiHelper` is the single AI client: `java.net.HttpURLConnection` POST to the OpenAI-compatible endpoint (`ai.base.url`, `ai.model`, key in git-ignored `config.properties`), connect timeout ≤ 10 s, read timeout `ai.timeout.seconds`. Failures throw `AIServiceException`; the key is never logged or put in a message. JSON is built/read with Jackson (already part of Spring): hand-written string parsing of provider JSON was not adopted because it breaks on quotes, escapes and unicode — **the team should confirm with the lecturer that Jackson is acceptable**. `InterpretationService` (food search, review summary, outing narration, moderation) sends every call through `AiHelper`.

## 7. Data honesty (unchanged, now enforced by Java)
Estimates come only from `assistant.estimates.*` and are labelled ESTIMATE. No external review text. Taste notes are saved only by the `save_pref` button or the Remember my tastes form; "forget …" in chat removes notes and lists exactly what it removed. Chat history is in memory only (max `assistant.sessions.max`, default 200).

## 8. Out of scope
Real transit routing (a Google Maps link instead), live Grab prices, booking, cross-restart chat history, area filtering of restaurants (no location data from Member 2 yet).

## 9. Module 5 — Personal Preference Memory as taste notes (29 Nov)
**Why:** the old 4-key schema (cuisine / maxBudget / minRating / favouriteRestaurantId) rejected "Spicy" as an unknown cuisine. Memory now works like remembering what a person tells you.

**A taste note** = the student's own sentence (1–200 characters, any language), stored verbatim, plus **tags Java derived from it** (`util.TasteTagger`, plain arrays, whole-word Latin matching, substring 中文, longest alias wins). A note is never rejected for its content — only empty, too long, hidden control/bidi characters, or the 31st note (409 `TOO_MANY_NOTES`). A sentence the rules can't read is kept "as-is" and still reaches the assistant as context.

| Tag kind | Examples |
|---|---|
| `like:cuisine:<Canonical>` | via CuisineDirectory incl. dishes: "sushi" → Japanese, "nasi lemak" → Malay, 日本菜 → Japanese |
| `like:flavour:<x>` | spicy (pedas, 辣), sweet, sour, savoury, cheesy, crispy, soupy, grilled, fried, healthy, light, rich/creamy, comfort |
| `avoid:<thing>` / `avoid:<flavour>` / `avoid:cuisine:<C>` | beef (daging), pork, chicken, seafood, prawn, fish, crab, nuts/peanuts, egg, dairy, gluten, mushroom, onion, coriander, durian, MSG, oily, meat |
| `diet:` | halal ("halal only", "muslim-friendly", 清真), vegetarian ("I'm vegetarian", "sayur je", 吃素), vegan, no-pork ("no pork", "tak makan babi"), no-beef |
| `budget:max:<n>` | "under RM15", "below 20 ringgit", "cheap"/"murah"/便宜 → 15 **with the assumption in the label** ("💰 up to RM15 (from 'cheap')") |
| `rating:min:<x>` | "at least 4 stars", "4 bintang" |
| `vibe:` | late-night, quiet, study-friendly, group-friendly, aircond, outdoor, quick-service ("I hate waiting"), cosy |
| `fav:restaurant:<id>` | only from the "★ Save as favourite" button (an AI can never add one) |

**Negation** is read per clause (split at , . ; ! ? but / tapi / 但是): the latest cue before the word decides ("I hate seafood and love spicy" → spicy liked), negations that contain a positive word still negate ("don't like", "tak suka", 不喜欢), harmless phrases are ignored ("don't mind", "not bad", 不错), and a short negation after the word counts ("Korean tak nak", 辣的不要). Cues: no, not, don't, never, hate, allergic, can't, avoid, except, tak, tak makan, bukan, jangan, kecuali, 不, 不吃, 不要, 过敏, 除了…

**AI enrichment (optional):** only for a note the rules found nothing in. `AiHelper` is asked for tags from the allowed list; Java re-checks every tag (`TasteTagger.fromKey`) and drops anything else; labels are Java's; tags are marked `source:"ai"`. It runs in a background thread: the save waits at most `preferences.ai.wait.millis` (default 8000 ms), then the tags arrive later. AI off / error / junk → the note is simply kept as-is. The live preview never calls the AI.

**Newest wins:** conflicting notes are both kept; the derived summary uses the newest note per topic and the save/preview response says so: "This replaces your older note “I can't take spicy food” for spice."

**Storage:** `preferences.txt`, one FileStore-escaped line per note `userId|noteId|text|tagsJson|createdAt` (tags written/read with `util.JsonText`, re-validated on load). Old 3-field lines are migrated on startup ("Thai food", "Usually under RM15", "At least 4 stars", "Favourite restaurant: R12" + fav tag) and the file is rewritten.

**How the memory is used**
- `Recommender`: liked cuisine +1, liked flavour +1 only when the restaurant's name/cuisine says so, avoided cuisine −3, avoided thing −2 when the listing mentions it (seafood also covers fish/prawn/crab), vegetarian place +1 for a vegetarian note, favourite +2, the note's budget/rating only when the search has none (what the student typed always wins). Every effect names the note: "Korean — you noted “I don't like Korean food”". `tasteCaveats()` says honestly what the data can't check ("I can't check spiciness from our data…", "Halal status isn't in our data — please check…").
- Assistant: the AI composer gets "STUDENT'S OWN TASTE NOTES (the student's words — use only to explain, never invent facts…)" and system rule 7. A personal, memorable sentence ("I'm vegetarian", "I don't eat beef", "saya tak makan seafood", 我不吃辣, "I hate waiting") gets a `save_pref` action, label "Remember this", value = the sentence — never auto-saved; one-off searches, questions and moods ("I'm hungry, anything spicy?") are not offered. The same cuisine twice → one offer of "I like Japanese food". "remember …" offers that sentence; "what do you know about me" lists every note with its tags; "forget spicy" removes the notes on that topic and lists them ("forget everything" is refused — one topic at a time).
