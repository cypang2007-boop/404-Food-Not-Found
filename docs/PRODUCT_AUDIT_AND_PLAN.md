# 404 Food Not Found: product audit and execution plan

*Written 4 Dec 2026 from the code, the git history and the live API. Every number here was measured; how to re-check each one is in the appendix.*

**Goal:** the app UM students open first when they're hungry. It should take under a minute to go from "where do we eat?" to "we're going, and here's how we get there". Everything must run at zero cost.

---

## 1. Where the team actually is

| Member | Area | Pushed to GitHub? | In the app we run? |
|---|---|---|---|
| Member 1 (cypang2007-boop) | Frontend demo, Google Maps transit preview, restaurant and zone integration | Yes: `frontend`, `restaurant-integration`, `main` | **Yes**, fully merged |
| Member 2 (JianCheng929) | Restaurant data pipeline: sourced prices, hours, phones, menus, evidence and tests | Yes: `feature/restaurant`, 47 commits, latest 4 Dec | **No.** None of it is merged. The branch is 274 files and about 63k lines |
| Member 3 (LKM07) | Reviews, external reviews, review photos, feedback, GTFS bus and rail routing, admin | Yes: `feature/reviews-transport`, 14 commits, latest 3 Dec | **No.** None of it is merged |
| Member 4 (Wei Bin) | Assistant, auth, carpool, social, saved, tastes, UI | Partly. `phase-1-integration` on GitHub is **30 commits behind** the local branch, and there are uncommitted changes on top | Yes, locally |

**Bottom line.** Your teammates have done real backend work and pushed it. It just isn't in the app yet. The app we demo is Member 1's frontend plus Member 4's features, running on a basic restaurant list. Most of the "real-world data" work sits on two unmerged branches.

**Merge difficulty** (dry-run merge, nothing touched):
- `feature/restaurant` conflicts in 5 files: `RestaurantController`, `Restaurant`, `RestaurantManager`, `ErrorResponse`, `application.properties`.
- `feature/reviews-transport` conflicts in 4 files: `ReviewController`, `TransportController`, `ReviewManager`, `TransportationManager`.
- Both are manageable in an afternoon, if each owner sits with the integrator.

## 2. What the data looks like today (live API, 1034 restaurants)

| Fact a student needs | Have it | Honest note |
|---|---|---|
| Location (coordinates) | 100% | All from OpenStreetMap |
| Price range | 100% | Only 41% carry a recorded source or status. The other 608 (59%) have no evidence level. Member 2's branch fixes part of this |
| Street address (more than "Kuala Lumpur") | 35% | |
| Cuisine | 49% | Half of all cards say "Cuisine not listed" |
| Opening hours | 25% | So an "open now" filter can't work yet |
| External rating | **0%** | Every card says "Rating: Not listed" |
| Student reviews | **0** | `reviews.txt` is empty |
| Photo | 2 of 1034 | |
| Halal status | not stored | Probably the single most asked question at UM |

**What this means:** the screens look finished, but the facts students choose on are mostly empty. **Data coverage is the product's biggest risk, more than UI or features.**

## 3. Evaluation against app-store quality

Scores: **1** = broken, **3** = works for a demo, **5** = ready for the store.

| Dimension | Score | Why |
|---|---|---|
| Visual design and feel | 4 | Distinct, consistent, light and dark, phone-ready |
| Learnability | 3 | Clear navigation. But the first screen asks you to filter a list instead of showing good picks straight away |
| Search: finding a good place fast | 2 | Filters work. There is no sense of "popular" or "open now", and missing data makes most cards look alike |
| Data accuracy and trust | 2 | Prices have no visible source. Ratings and reviews are empty |
| Transport planning | 2 | Only a Google Maps hand-off in the running app. Real GTFS routing exists on Member 3's branch, unmerged |
| Carpool | 4 | Matching by drop-off cluster, seats, chat, safety, all tested |
| Reviews and feedback loop | 1 | The code exists, but nothing prompts a student to review, so nothing comes in |
| Recommendations ("what's good this week") | 1 | No usage signals are collected, so the AI has nothing to learn from |
| Reliability and ops | 3 | 347 backend tests and rate limits. But GitHub is behind local, and the running 8080 jar was stale and missing the search endpoint |
| Cost | 5 | Nothing paid is required. Keep it that way (see §6) |

## 4. The experience we're building: one loop, done really well

```
 HUNGRY ──► SEE GOOD PICKS ──► DECIDE (with friends) ──► GO (carpool / bus) ──► EAT ──► RATE in 1 tap
    ▲                                                                                     │
    └──────────── better picks next time ("trending this week", "people like you") ◄─────┘
```

Every feature should make one arrow in this loop faster or more trustworthy. If a feature doesn't, it waits.

## 5. Architecture changes (all free)

1. **One data pipeline, with a score per fact.** Merge Member 2's pipeline. Every field (price, hours, cuisine, halal) gets three things: a value, a source, and a "checked on" date. The UI shows the source ("menu, Nov 2026" or "student-reported"). It hides fields it doesn't know, instead of printing "Not listed" four times per card.
2. **Students fill the gaps.** Add a "Fix this info" button on each card: hours wrong, closed down, halal, price. Corrections go to a review queue (Member 3's admin code fits here). Accept automatically once two students agree. Free, and it scales with users.
3. **An event log for the recommender.** Use the same plain-text file style as the rest of the app. Append one line per meaningful action: search, card view, save, plan, ride created, ride joined, review. A nightly job counts them by restaurant per week. That gives "Trending near UM this week", "Most saved by your faculty" and "Popular for late-night", with no machine-learning service needed. The assistant reads these counts too, so its picks get better with use.
4. **Reviews that actually arrive.** When a carpool trip's time has passed, ask the riders: "How was Restoran X?" Answer with one tap (👍 / 👎 / skip), plus an optional line of text.
   - One review per student per restaurant, editable.
   - Student-ID login already blocks most fake accounts.
   - Show "student rating (n reviews)" only once n ≥ 3.
5. **Transport on real timetables.** Merge Member 3's GTFS routing. It uses free Prasarana data from data.gov.my. Show "about 25 min · bus T789 + LRT" on the card itself.
   - Keep Google Maps as a free deep link (no API key).
   - Moovit has no free API, so link out only.
   - Causeway Link runs in Johor, not KL, so it isn't useful for UM.
6. **Keep Google Places API optional.** It needs a billing account with a card. Use it, if at all, for a one-off enrichment run inside the free allowance. Never make it a live dependency.
7. **Make it installable (PWA).** Add a manifest and a service worker that caches the app shell. Students can then "Add to home screen", which feels like a store app at zero cost. Use free web push for "someone joined your ride".

## 6. Execution plan, in priority order

**P0: make it real (do first, about 2–3 days)**

| # | Task | Owner | Done when |
|---|---|---|---|
| 1 | Commit and push Member 4's local work: 30 real commits plus the current uncommitted UI and backend changes | M4 | GitHub `phase-1-integration` matches local |
| 2 | Merge `feature/restaurant` into `phase-1-integration`, resolving the 5 conflicts together | M2 + M4 | Tests pass; sourced prices and hours appear in the app |
| 3 | Merge `feature/reviews-transport`, resolving the 4 conflicts | M3 + M4 | GTFS route shows in Plan; review endpoints answer |
| 4 | Cards hide unknown fields and show a price source | M1 / M4 | No card shows "Not listed" more than once |
| 5 | Add a halal field: OSM `diet:halal` tag plus student reports | M2 | Halal filter on Food |
| 6 | One shared run script, plus a startup check that the frontend's API version matches the backend | M4 | No more stale-jar "No such endpoint" errors |

**P1: the core loop (about 1 week)**

| # | Task | Owner |
|---|---|---|
| 7 | Event log plus "Trending this week" row at the top of Food | M4 |
| 8 | Open-now filter, using hours data plus student reports | M2 |
| 9 | Travel time on each card: GTFS or carpool, from the student's own college as well as UM | M3 |
| 10 | Post-trip one-tap review prompt; ratings shown once n ≥ 3 | M3 |
| 11 | "Fix this info" on cards, plus an admin queue | M2 + M3 |
| 12 | Share a shortlist with friends and vote; the winner turns into a carpool in one tap | M4 |

**P2: smart and sticky (if time allows)**

| # | Task | Owner |
|---|---|---|
| 13 | Assistant uses tastes, trending and time of day ("late-night near KK12 under RM10") | M4 |
| 14 | PWA install, offline shell, web-push ride alerts | M1 |
| 15 | First-run: pick 3 tastes in 10 seconds, then see personalised picks immediately | M1 + M4 |
| 16 | Weekly "UM food report" page from the event counts (top places, busiest nights): good for the demo | M2 |

**P3: launch readiness**
- Five-student usability test: timed tasks plus a SUS questionnaire.
- Accessibility pass.
- Lighthouse score of 90+ on phone.
- Privacy page: what is stored, and for how long.
- Free hosting with a local fallback for demo day.

## 7. How we'll know it's working

| Metric | Target | How to measure |
|---|---|---|
| Time from opening the app to a decision (save, plan or ride) | < 60 s median | event log timestamps |
| Searches that end in a view or plan | > 50% | event log |
| Cards with cuisine + hours + sourced price | > 70% | the coverage script in the appendix |
| Rides that fill at least 2 seats | > 60% | carpool data |
| Trips that leave a review | > 30% | review prompt answers |
| First-time user completes "find food + plan" unaided | 4 of 5 testers | usability test |
| SUS score | ≥ 75 | questionnaire |

## 8. Risks

- **Merge pain grows every day the branches stay apart.** Do P0 #2–3 first.
- **Empty data makes good UI look fake.** Hide unknowns; don't decorate them.
- **Reviews stay at zero without the post-trip prompt.** Seed them honestly: team members can review places they've been, labelled as such.
- **AI provider limits.** Every feature must still work with the AI off. The rate limits are already in place.

## Appendix: how these numbers were measured

- **Branches and authors:** `git fetch`, then `git log HEAD..origin/<branch>` and `git merge-tree --write-tree HEAD origin/<branch>`.
- **Data coverage:** `POST /api/restaurants/search {"radiusKm":10}` on a fresh build, counting non-empty fields across the 1034 results.
- **Reviews:** `data/reviews.txt` (0 lines).
