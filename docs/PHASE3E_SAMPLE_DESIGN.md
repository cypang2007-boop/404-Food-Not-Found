# Phase 3e — Price-evidence sample design (40 + 15)

**Status:** PROPOSED for owner approval (the 40 + 15 size is approved; the strata and brand shortlist below are proposals). Planning only: no data was changed. Prepared 30 Nov 2026 from a read-only analysis of `data/candidates_identified.txt` and `data/dryrun/phase3c_dryrun_classified.txt` (R2 dry run, 2,248 outlets).

## 1. What the two groups mean

| Group | Size | Meaning | Rules |
|---|---|---|---|
| **Primary sample** | 40 | The outlets whose price evidence we actively collect and validate in the first round. They feed `menus.txt`, the budget filter and the demo. | Chosen deterministically from the strata in §2; at most 13 are chain outlets, so **at least 27 (two-thirds) are independents**. |
| **Reserves** | 15 | Pre-selected substitutes, each paired to one stratum. | Used **only** when a primary outlet has no usable official or on-site evidence (`NO_OFFICIAL_SOURCE`, `BLOCKED`, closed, price not shown). A reserve replaces a primary outlet of the **same stratum and a similar distance band**; every swap is logged. Reserves are not researched unless substituted. |

A "brand anchor" is a chain whose single official Malaysian menu can legitimately cover many branches (`evidenceScope=BRAND`). One representative outlet per anchor sits inside the 40; the extra branches it covers are a bonus, not part of the 40.

## 2. Strata (student needs, not chains first)

| # | Group | Primary | Reserves | Dataset size (UNIQUE OUTLETS, R2) | Max chain outlets | Notes |
|---|---|---:|---:|---|---:|---|
| A | Affordable local meals (nasi lemak, mixed rice, kopitiam, local Chinese/Indian, food-court stalls) | 10 | 2 | C01 488; S_FOODCOURT 77 | 2 | Largest student need; mostly independents |
| B | Mamak / Indian-Muslim (nasi kandar, roti canai, curry house) | 4 | 2 | 39 Mamak-tagged (+ name hints) | 0 | Independents only |
| C | Western | 5 | 2 | C02 174 | 2 | Pizza chain + independent steak/Western |
| D | Fast food | 5 | 2 | C03 223 | 4 | KFC / McDonald's / Subway / Burger King style |
| E | International (Japanese, Korean, Thai, Vietnamese …) | 6 | 2 | C05 154 | 1 | Mostly independents |
| F | Desserts and ice cream | 3 | 2 | C04 74 | 1 | Chain or independent dessert shop |
| G | Beverages and cafés (coffee, bubble tea) | 7 | 3 | C06 496 | 3 | Largest category; mix of chains and independents |
| | **Total** | **40** | **15** | | **13** | |

Selection rules (deterministic, ties by `restaurantId`): spread across the seven origins and the 0–1, 1–2, 2–3, 3–4, 4–5 km bands; prefer independents within about 2 km of an origin (608 outlets in the dataset) because the owner or a friend can check the menu in person (`IN_PERSON_MENU`); keep at least 8 independents with no website at all so the report shows the real `NO_OFFICIAL_SOURCE` rate; once Phase 3d has run, also spread across zones.

Why independents need on-site evidence: only 209 of 2,248 outlets (9.3%) carry a `website` tag, and among independents the tag is rare (for example 41 of 462 independent C01 outlets). Expect most independent rows to come from an on-site visit.

## 3. Chain coverage in the actual dataset (name/brand match; 291 of 2,248 outlets, 12.9%)

Counts are outlets whose name or `brand` tag matches; chains were found by repeated name/brand, not by an external list.

| Brand | Outlets | R2 categories (as classified) | `website` tag on outlets |
|---|---:|---|---:|
| Starbucks | 36 | C06 | 2 |
| KFC | 26 | C03 | 1 |
| ZUS Coffee | 24 | C06 | 0 |
| Mixue | 22 | C06, C04 | 0 |
| McDonald's | 20 | C03, C02 | 14 |
| Domino's | 18 | C03, C02 | 1 |
| Subway | 14 | C03 | 0 |
| Secret Recipe | 13 | C03, C04, C01 (OSM tags it `amenity=fast_food`) | 0 |
| Pizza Hut | 11 | C02 | 1 |
| Burger King | 9 | C03, C02 | 1 |
| The Coffee Bean | 9 | C06 | 0 |
| Tealive | 9 | C06 | 0 |
| Chagee / Luckin | 8 / 8 | C06 | 0 |
| San Francisco Coffee | 7 | C06 | 0 |
| Texas Chicken / Baskin-Robbins / Uncle Don's | 5 each | C03 / C06+C04 / no category | 0 |

Local and Indian chains are small in this dataset (Nasi Lemak Burung Hantu 4, Kanna Curry House 4, Saravanaa Bhavan 4, OldTown 5), so Groups A and B must be filled mostly with independents.

**Classifier note for R3:** 11 of 13 Secret Recipe outlets carry OSM `amenity=fast_food` with `cuisine=cake;malaysian`, so rule-based classification puts them in C03 Fast Food. That is faithful to the OSM tag but likely to look wrong to a student. Do not hand-edit it; decide in R3 whether an owner-approved, evidence-backed brand correction table is worth adding.

## 4. Official-source probe (30 Nov, public web; only to judge accessibility, no prices recorded)

| Brand | What I found | Usable as brand evidence? |
|---|---|---|
| Secret Recipe | Official promotion page shows RM prices and states a scope for its outlets (Peninsular Malaysia except Langkawi), fetched 30 Nov | **Promising** for a `BRAND` row, but that page is a promotional set menu; the regular menu page is still to be located |
| Domino's | Official homepage shows RM prices on promo banners; its terms say prices and promotions may vary by store, third-party platform and ordering channel | **Weak** until a regular price page with a stated scope is found |
| ZUS Coffee | Official menu page lists drinks but shows no prices | **No** from that page; an in-store board gives `OUTLET` scope only |
| KFC, McDonald's, Subway, Tealive, Mixue, Starbucks | Search returned only third-party aggregator and delivery-platform pages (rejected source types); no official price page surfaced | **Unknown**: the owner or I must open the official site or app and check for a price page with stated scope |

Honest limit: I did not open every official site, and ordering apps may show store-specific prices after a location is chosen. A price seen only after selecting a store counts as `OUTLET` scope for that store.

## 5. Recommended anchor selection procedure

1. Run a 15-minute official-source probe on these nine candidates, in this order of coverage × student relevance × evidence quality: Secret Recipe, KFC, McDonald's, Mixue, Tealive, ZUS, Domino's, Subway, Starbucks.
2. Keep a brand as an anchor only if an **official** page shows RM prices **and** states the scope (Malaysia/Peninsular/all outlets), or the owner records an in-store check with date and initials.
3. Choose 3–5 anchors from those that pass. If fewer than 3 pass, use fewer anchors; do not relax the rule.
4. Fill the remaining 35+ slots with independents by the strata above.

## 6. Expected effect on coverage (illustrative arithmetic, not a forecast)

If three anchors pass (for example Secret Recipe 13 + two others of 14–26 outlets), brand fan-out could add roughly 40–60 outlets; 27 independents add 27; the sample would then give verified prices for about 70–90 outlets, about 3–4% of 2,248. That is enough for a demo of exact versus partial budget matches, not a full price database. Report the real figure after the dry run.
