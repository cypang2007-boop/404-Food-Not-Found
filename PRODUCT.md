# Product

<!-- impeccable:product-schema 1 -->

## Platform

web

## Users

Universiti Malaya students looking for an affordable off-campus meal within 5 km of campus, and for other students to share the ride there. They use it on their phones between classes and on laptops when planning an evening out, often deciding as a small group.

## Product Purpose

404 Food Not Found helps a UM student decide where to eat off campus and get there together. Success is a student going from "I'm hungry" to "I'm in a ride to that place" with real prices and a clear drop-off, without trusting invented ratings.

## Positioning

Real, price-checked restaurant data (Member 2's dataset: price range per outlet with its source, chain estimates labelled) combined with ride matching by the actual drop-off: rides to places within the same road-screened 300 m cluster are matched first, then the same zone, then nearby zones. An AI assistant interprets requests; Java decides every match.

## Operating Context

- Discover restaurants by cuisine, budget, area and radius (default 5 km; zones and walking are a draft, so areas are labelled approximate).
- Start or join a ride (2–8 people), chat in the ride group, split the real Grab fare; fares shown in the app are estimates.
- Plan an outing (route, public transport guidance, Google Maps directions link).
- Assistant chat for food and ride requests; Social (ride connections, friends, opt-in approximate nearby); Saved tastes and favourites; account settings.
- Sign-in with student ID + PIN; codes sent to siswamail.

## Capabilities and Constraints

- Stack: vanilla HTML/CSS/JS frontend (`frontend/member4.html`, `frontend/js/*`, `frontend/css/*`), Java 17 Spring Boot backend, text-file persistence; plain arrays and counters (assignment rule). No new frameworks.
- The app does not provide drivers, book Grab, or collect fares.
- External ratings are not available in the current dataset; never show invented ratings.
- Phase 2 integration due 4 Dec 2026; report and demo 5–10 Dec 2026.

## Brand Commitments

- Name: 404 Food Not Found. Tagline: "Discover Food. Match Your Ride."
- Do not copy other food apps' branding (mascots, colours, names); inspiration is patterns only.
- Honest labels are part of the voice: "estimate", "approximate area, check access", "chain estimate".

## Evidence on Hand

- 2,248 OSM restaurants, 1,034 discoverable with prices; 268 clusters, 88 draft zones (`backend/src/main/resources/restaurant-data/restaurants.txt`).
- Very few restaurant photos (a handful with Wikimedia attribution). No external ratings. No testimonials or usage numbers; do not fabricate them.

## Product Principles

1. Truth over polish: every price, distance and fare says where it comes from or that it is an estimate.
2. Eat together: every food decision is one step from a shared ride.
3. AI interprets, Java decides.
4. Privacy by default: nearby sharing is opt-in and coarse; student photos are not guessable.

## Accessibility & Inclusion

Keyboard and screen-reader use across all views, visible focus, reduced-motion respected, bilingual-friendly copy (English with Malay place names).
