# Member 4 — Product Direction v3 (Rides + Assistant)
**29 Nov 2026 · decided by Member 4**

## Why change
v2 fixed 100 individual complaints, but the product still felt like a set of forms with a chatbot attached. Fixing complaints one by one does not make a product. This direction comes from looking at how UM students actually coordinate rides and how good apps handle the same jobs.

## What we learned (research, 29 Nov)
- **UM students already carpool through Telegram "Student Grab" channels** (e.g. Drive2U@UM) because ride-hailing is expensive. The real competitor is a Telegram channel: a feed of "anyone going to X at Y?" messages. Our app must be *faster than posting in Telegram*: see who's going → tap → you're in the group chat.
- **Trust comes from verified student identity.** Campus carpool projects (UVA, UW, Anemon Ride) tie accounts to university email. We do this already (siswamail code).
- **Cost is the #1 motivation** for students. Show what the ride costs *per person*.
- **Plans change last-minute** — coordination messages are short and repetitive ("I'm at the gate", "running 5 min late").
- **Assistant UX:** suggestion chips should run the exact prompt; show "what I remember about you" and *which* memory a reply used; confirm risky actions, but don't make users confirm trivial, reversible ones — offer Undo instead.
- **Taste memory (Beli):** profile is built from what you tell/do, summarised visibly; recommendations explain themselves.

## Decisions
1. **Rides = a live board, not a form.** Opening Rides shows open groups grouped by Tonight / Tomorrow / This week, filterable with one tap (area chips, time chips). Each card: where, when, seats, pickup, *≈ RM x each (estimate)*, Join. "Start a ride" is a small sheet prefilled from the current filter. Matching rules stay in Java (same area / nearby / time window).
2. **My rides = a trip card.** Countdown ("leaves in 2 h 10 min"), members, chat inline with one-tap quick replies, and a **fare split**: any member enters the real Grab fare once → everyone sees "RM 18 ÷ 3 = RM 6 each" (no payments in-app).
3. **Cost estimate.** Approximate distance from UM per area (AreaDirectory) × configurable Grab per-km range → "≈ RM 4–6 each if 3 share (estimate)". Always labelled estimate.
4. **Assistant.**
   - Explicit "remember …" (anywhere in the sentence, any language) saves immediately with an **Undo** button; implicit statements ("I'm vegetarian") still offer a one-tap Remember.
   - Replies show a small "Used your notes: 🍣 Japanese · 🌶 spicy" line when notes influenced them.
   - Context-aware suggestion chips under the input that send the exact prompt.
   - Joining a group still needs a confirm (it's a commitment to other people).
5. **App shell.** One coherent app: top bar with sign-in, clear sections (Food · Rides · Plan · My tastes), assistant as a side panel on desktop / bottom sheet on mobile. Teammates' logic (restaurants, reviews, transit) is untouched; only the layout around it is shared.

## Non-goals (unchanged)
No booking, no drivers, no payments, no live location.
