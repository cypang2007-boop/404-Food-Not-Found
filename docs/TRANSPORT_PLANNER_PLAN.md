# Transport Planner v2: execution plan

**Owner:** Wei Bin (Plan page). **Written:** 4 Dec 2026. **Status:** decisions taken 4 Dec (section 4); Phases 0, 1, 2 and 4 *implemented*; the rest PROPOSED.
**Goal (owner, 4 Dec):** every sensible way from where the student is to the restaurant, step by step: A → B by what, how many minutes, what price; B → C …; with live data where it exists, a map that is used to the full, return trips, GPS, and an AI that can combine steps (also beyond our data, e.g. KK8 → TBS by Grab, then an express bus to Kota Tinggi). **Zero tolerance for wrong transport facts.**

## 0. The rule that governs everything

A number or name is shown only if it comes from a source we can name, and it is labelled with that source:

| Label on screen | Meaning | Example |
|---|---|---|
| **Live** | measured right now | bus T788 is 1.8 km from your stop (data.gov.my, 30 s old) |
| **Timetable** | the operator's published schedule | Kelana Jaya Line every 4 min, 7 min to Bangsar |
| **Verified** | checked by a person, with source and date | T789 fare RM1.00, MyRapid app, 5 Dec 2026 |
| **From the web** | found by search, link shown, not checked by us | Express bus TBS → Kota Tinggi, from busonlineticket.com |
| **Estimate** | our calculation; always a range | Grab RM 14–19 |

Anything without a source is not shown. When nothing is known, the page says so and opens Moovit. The current fallback that invents steps ("UM bus › Walk to the restaurant") is removed first (Phase 1).

## 1. What is real today (checked 4 Dec 2026)

| Need | Free source | Status |
|---|---|---|
| Bus timetable: 140 Rapid KL routes, 4,110 stops, 88,979 stop times, how often each runs | `data/gtfs/bus.zip` (data.gov.my, CC BY 4.0), valid to 31 Mar 2027 | *implemented* (`JourneyPlanner`) |
| Feeder buses (T-routes such as T640, T788, T789) with exact trips | `data/gtfs/feeder.zip` (rapid-bus-mrtfeeder, data.gov.my, CC BY 4.0), valid to 15 Jan 2027 | *implemented* (`JourneyPlanner`) |
| Train timetable: frequencies, minutes between stations, first/last train | `data/gtfs/rail.zip`, **valid only to 31 Dec 2026** | *implemented* (`RailTimetable`, commit 2eae460) |
| **Live bus positions** (every 30 s) | `https://api.data.gov.my/gtfs-realtime/vehicle-position/prasarana/?category=rapid-bus-kl` (protobuf, free, no key) | tested 4 Dec 06:5x: 200 OK, routes 600, 640, 750, 751, 772, 780, T788 live. Not used yet |
| Live train positions | none found from data.gov.my for Rapid Rail | not available; timetable only |
| Rapid KL fares | MyRapid's own fare calculator (rail, per station pair) and journey planner (bus, per line and stop pair) on jp-web.myrapid.com.my: the feeds behind myrapid.com.my, **not a published API**, no stated terms | *implemented* (`FareWorker`, `FareBook`, `MyRapidFares`): saved in `data/transport_fares.txt` with the date checked; missing fares fetched during a plan (at most 2 s) or queued; every fare re-checked weekly, at most one request every 3 s; not shown when not confirmed for 60 days |
| Real roads, footpaths, cycling | FOSSGIS OSRM (free) | *implemented* |
| Drive time with traffic | TomTom (free key, no card) | *implemented*; key set 4 Dec, live and typical traffic confirmed |
| Google transit (times, maybe fares) | Google Routes API | **not used** (D2): needs billing, and results may not be drawn on our OSM map |
| Second opinion on bus and train routes | Transitous (`api.transitous.org`, free, no key) | tested 4 Dec: KL trips return lines and shapes, no fares. Conditions: open-source project, a User-Agent naming the app and a contact, at most about 720 plans a day without asking, a visible link to transitous.org/sources, no commercial use. Optional cross-check only, once the conditions are met |
| Grab price | **no public price API** | estimate only; the exact price is in the Grab app |
| Intercity express buses (TBS → Johor) | no free official API | web search with links (Phase 7): Tavily, free 1,000 searches a month, no card; needs a key |
| AI | ilmu.ai (OpenAI-style chat) | web search capability unknown: check in Phase 0 |

Real result from the journey search (Fatty Chong, R01262, from KL Gate, weekday morning, 4 Dec):
- **45 min** (33–57 with waits): walk 600 m › Kelana Jaya Line Universiti → Taman Jaya › walk 50 m › T640 LRT Taman Jaya → Flat Taman Seri Sentosa › walk 200 m.
- **54 min**: walk 600 m › bus 750 KL Gateway–LRT Universiti → PJ Walk › T640 → Flat Taman Seri Sentosa › walk 200 m.
- An option ending with bus 600 at OUG Parklane was **dropped**: 600 m in a straight line, 4.1 km on real footpaths (round a highway). Options are dropped when a real walk is over 1.6 km or 2.5 times the straight line.

## 2. Phases

Each phase ends with: tests run (numbers reported), a browser check on desktop and phone, a handover note, and a local commit. Recommended: one fresh chat per phase (`Read AGENTS.md and docs/TRANSPORT_PLANNER_PLAN.md, then do Phase N`).

### Phase 0: Verify before building — *done 4 Dec*
Results: Google not used (D2). ilmu.ai's tool and web search support is still unconfirmed, so Phase 7 uses our own Java search tool (Tavily). The live bus feed decodes; its route ids match `bus.zip` (feeder buses in the live feed do not match `feeder.zip`, so they get no live position). The rail feed still ends 31 Dec 2026; the page says "expired" instead of showing old times after that. Download a fresh feed before then.

Original checklist:
1. Google Routes API: is it enabled for our key, which SKU a TRANSIT request bills under, does a KL trip return `transitFare` and departure times, and what is the free monthly cap. Record the answers here.
2. ilmu.ai: can it call tools or search the web? If not, choose a free search API (terms checked, you sign up) or decide intercity is links only.
3. Decode one live bus sample (save it as a test fixture); confirm vehicle → trip → route ids match `bus.zip`.
4. Download fresh rail and bus GTFS from the data.gov.my GTFS Static API (rail expires 31 Dec).
5. Your decisions D1–D4 (section 4).

### Phase 1: Fix what is wrong now — *implemented*
- Remove the invented two-step strip; with no route found, say "No bus or train route found from our data" and offer Moovit.
- Rename "UM bus" to the real Rapid KL **T789** where the data shows it.
- Tests: the Fatty Chong case shows no invented steps.

### Phase 2: Journey search engine (Java, plain arrays; the core) — *implemented* (`JourneyPlanner`, 7 tests; golden trips so far: Fatty Chong, Brickfields, Bangsar South)
- **Network:** bus + rail timetables in one graph of stops and trips.
- **Search:** round-based (the RAPTOR method): round 1 = one vehicle, round 2 = one change, round 3 = two changes. Walking: up to 800 m at each end, up to 300 m between changes (bus stop "LRT Taman Jaya" ↔ the station), lengths from real footpaths for the options shown.
- **Time-aware:** uses the day (weekday, Saturday, Sunday) and departure time; a step whose service is not running then removes that option. Loops (T789) and direction are respected: never "ride backwards".
- **Each step:** mode, line, colour, board stop, alight stop, number of stops, minutes on board, how often it runs, wait range (0 to one full gap), first and last service, fare (only per D1).
- **Each option:** total time as *best case – typical – worst case*, changes, total walking, price (only when every step has a price).
- **Ranking:** fastest typical time, then fewer changes, then less walking; near-duplicates merged (e.g. 750/751 on the same stretch shown as "750 or 751"); up to 10 options.
- **Golden tests:** 10 real trips asserted from the data (Fatty Chong, Brickfields, TTDI, SS2, Mid Valley, Bangsar South, KL Sentral, Sunway, PJ Old Town, TBS), plus loop direction, midnight, no service at night, expired feed.

### Phase 3: Where the trip starts (and pickup)
- Start point picker: your residence (from the profile), any campus stop (T789's campus stops, the seven gates), or **My location (GPS)**.
- GPS: asked only when tapped; used in the browser and once for the search; **never stored, logged or sent to the AI** (the AI gets "near KK8" or the stop name). Low accuracy or far from campus: falls back to the picker.
- Carpool: the same start becomes the ride's pickup when you start a ride from the Plan page.

### Phase 4: The route list and the map, used to the full — *implemented* (list, step timeline, full screen, fit route, my location; checked in the browser on desktop and phone). Still to do: bottom sheet on phones, next-step zoom, layers
**List** (like Google Maps / Moovit): each option is a card with chips "Walk 250 m › T789 › Kelana Jaya Line › T640 › Walk 150 m", then "35–75 min · RM x · leaves every 15 min · 2 changes · 400 m walk". Tap → vertical timeline: walk to stop (metres, min) → board line (towards …, every N min, wait 0–N) → ride (stops, min, get off at …) → change → … → arrive; each step with its source label and price.

**Map:**
- Full screen button (Esc / back closes); on a phone the route list becomes a bottom sheet over the map.
- Fit route, re-centre, zoom to one step ("Next step" walks through them).
- Board and alight stops as labelled dots; each step drawn in its line colour on the real bus roads (bus shapes from `bus.zip`), rail track and footpaths.
- My location dot with its accuracy circle (only after GPS is allowed).
- Layers: rail lines, nearby stops, the 300 m drop-off circle, live buses.
- Dark mode tiles (already done).

### Phase 5: Live data
- **Live buses:** markers for the buses on the chosen option's routes, refreshed every 30 s; "T788 about 1.8 km before your stop" (an estimate from position and speed, labelled Live). Feed down or stale (> 2 min): the marker disappears and the label says "no live data".
- **Traffic:** TomTom live times as soon as you paste the free key (already built).
- **Google cross-check (if Phase 0 allows):** for the top option, Google's departure times and fare shown as text with the Google logo, never drawn on our map; disagreements shown, not hidden.

### Phase 6: Return trip
The same search from the restaurant back to the start for "Getting back by", using the last service of every step; options that miss the last train or bus are marked "too late" with the latest safe departure.

### Phase 7: AI that combines steps (grounded)
- Ask box: "KK8 to Kota Tinggi", "cheapest way to Fatty Chong at 8 pm".
- Java tools the AI may use: the journey engine, Grab/carpool estimates, our ride board, and (per D3) a web search that returns pages with links.
- **Source gate (Java):** every line, stop, time and price in the AI's answer must appear in a tool result; otherwise it is retried once, then dropped and the Java summary is shown. Web facts carry their link and "check before you buy". "Best" must follow the computed comparison (time, price), not the AI's opinion.
- Example output: "KK8 → TBS: Grab, about 25–35 min, RM 18–25 (estimate) · TBS → Kota Tinggi: express bus, buy the ticket yourself (link)."
- Owner note: AGENTS.md says the AI must not invent routes; this design keeps that rule because the AI only quotes tool results.

### Phase 8: Follow me (drive and bike)
- "Start" puts the map in follow mode: it centres on you (GPS, consented), shows remaining km and minutes along the route, the next turn (from the route's steps), and offers to re-plan if you leave the route.
- Large text, one tap to stop; Waze stays the recommended navigator while driving. Location stays in the browser.

### Phase 9: Cross-check and hand-over
- You compare the 10 golden trips with Moovit or Google Maps (screenshots); every difference is explained or fixed before release.
- Update `docs/ilmucode/HANDOVER.md`, the report section, and attributions (OSM, FOSSGIS, data.gov.my CC BY 4.0, TomTom, Google if used).

## 3. Honest limits (cannot be removed for free)
- **Train times are timetable, not live:** no free live train feed was found.
- **Grab prices are estimates:** Grab has no public price API.
- **Rapid KL fares:** exact only if verified (D1) or if Google returns them (Phase 0).
- **Live bus arrival:** an estimate from the bus's position, not an operator prediction.
- **Intercity buses:** links and "buy it yourself", because there is no free official API.

## 4. Decisions (owner, 4 Dec)
- **D1 Fares:** official MyRapid fares, kept up to date by a Java background worker (owner, 4 Dec: "make a java worker to constantly update the fare data"). A bus fare counts only for the same line between the same two stops; back-to-back trains use MyRapid's integrated fare for the whole train trip; a total is shown only when every ride has a fare; otherwise "check fare". If MyRapid changes or blocks the feed, saved fares keep working until they are 60 days old.
- **D2 Google:** no; nothing that needs billing. Transitous is the free second opinion, once its conditions are met.
- **D3 Web search for the AI:** yes (Tavily, free tier, key in the git-ignored config).
- **D4 Order:** 0 → 1 → 2 → 4 → 3 → 5 → 6 → 7 → 8 → 9.
