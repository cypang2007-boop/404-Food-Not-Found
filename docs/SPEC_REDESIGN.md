# Spec v3 — App Redesign (9-point user requirements)
**1 Dec 2026. Approved structure (user interview 1 Dec). Supersedes page layout in SPEC_UNIFIED_ASSISTANT.**

## 1. Page map (from 6 views → 5)
| View | Contents | AI surface |
|---|---|---|
| **Home** ("What are you craving?") | Big search + filters (cuisine, min/max budget, radius, rating) + restaurant list with per-restaurant AI summaries (reviews+ratings+info, <10s). Absorbs the old Discover/Explore page (deleted). | Inline AI panel next to results (Google-style); a chip on each restaurant "AI summary" |
| **Rides** | Ride Board + Ride buddies MERGED into one page: board with filters, start-a-ride, your trips, group chat | AI ride assistant inline: detects transport needs, offers public transport, prepares the route for the transit view |
| **Plan** | Outing planner | Journey summary: AI composes itinerary suggestion inline instead of waiting for the Google Map link |
| **My tastes** | Taste notes + what the assistant knows | AI auto-remembers taste/budget/ratings/transport from all conversations, without asking |
| **Assistant** | ChatGPT-style: left sidebar (New chat + conversation list + profile at bottom), main pane = active conversation. Every AI interaction on every page is recorded as a conversation here. Old chats always accessible; new chat creates a new thread, destroys nothing. | It IS the AI hub |

Removed: standalone Explore page, "Student sign-in" buttons on pages, per-page assistant panels in Tastes/Plan/Rides (the AI still powers them, backgroundly — conversations appear in the Assistant hub).

## 2. Account & settings
- Sign-in/sign-up = **modal popup**, never a page. Triggered from the account pill.
- **Bottom-left account menu** (like the ChatGPT profile): Settings · Account · theme toggle · Sign out.
- Settings manages: name, faculty, course, student ID, has-car, car plate, car model, residence (bilik kediaman / live outside + where), contact number, IC, email, avatar image, theme (light/dark).
- **Privacy:** IC and contact number are stored but shown ONLY to the owner in Settings; never in group chats, ride cards, or API responses to other students. Display name only is public. Car plate shown only within a group the user joined (they're driving) — off by default until the user enables sharing.

## 3. Backend additions
- Account fields extended: parallel arrays in AuthManager (name, faculty, course, hasCar, carPlate, carModel, residence, contact, IC, avatar, theme). TXT 6th field = JSON-safe pipe-encoded bundle.
- `PUT /api/auth/settings` (owner only; returns the full settings, IC masked as IC****1234 even to the owner view in list contexts).
- Conversation store: `data/conversations.txt` {sessionId, userId, title, origin (home|rides|plan|tastes|assistant), createdAt, lastAt}. New endpoints: `GET /api/assistant/conversations`, `POST /api/assistant/conversations` (new chat), `GET /api/assistant/conversations/{id}/messages`. Turns already logged; persist them with the session.
- Assistant turns carry `origin` so home/rides/plan AI panels write into the same conversation system.

## 4. Frontend restructure (member4.html evolution)
- Views: home | rides | plan | tastes | assistant (sidebar app stays).
- Home: hero search, filter row, results grid; right rail = conversation snippet (the AI panel) showing the current home conversation; each restaurant card gets an "AI summary" expander calling the review-summary endpoint.
- Rides: one column layout — board (filters + cards), "start a ride" CTA, your trips strip; the old two-page split dies.
- Plan: form + result; result renders AI journey summary FIRST (from /api/ai/outing-plan), Google Maps link secondary.
- Assistant: two-pane (sidebar + chat), history persisted server-side, per-student.
- Account: pill in header → modal (sign in / sign up with full profile fields) or settings popover when signed in.
- Theme: light/dark via `data-theme` on `<html>`, stored in settings (backend) + localStorage fallback.

## 5. Design standardisation
- One font scale (the existing member1-theme base), 4px spacing grid, consistent radii; light/dark tokens; restrained motion (150ms fades on panels, no bounce); microcopy in the app's existing voice (honest, student-friendly). NO gratuitous glassmorphism/gradient — clean minimal per existing theme, dark mode added.

## 6. Non-goals
No real transit API (still labelled estimates), no email change flow, no password/PIN policy changes, no avatar upload storage beyond a chosen colour/initial or URL field (file upload is a P2 — store an emoji/colour choice now).
