# Official menu source discovery

## Source rules

- Robots path rules apply only to matching User-agent groups, falling back to wildcard groups.
- Fetch only a verified official domain or a reviewed independent domain (`sourceClass=INDEPENDENT`), without login, with robots.txt allowing the path and a dated owner terms review: the terms page does not forbid automated access, or no terms page exists (record the exact phrase "no terms page found"). Explicit prohibition means stop and record AUTOMATION_PROHIBITED. Wait at least two seconds between requests and use `FOP-404NotFound-student-project` as the User-Agent. Never bypass login, access controls or CAPTCHAs.
- Facebook, Instagram, TikTok and WhatsApp URLs are hints only. Record `NEEDS_HUMAN` and never scrape them. Never use images or prices from Google, Xiaohongshu or TikTok. Never use Grab, Foodpanda or ShopeeFood prices as dine-in evidence.
- Google Maps, TripAdvisor, Burpple, Zomato, Foodpanda, Grab, ShopeeFood, Time Out and similar remain excluded as evidence. Other independent pages may be evidence under A21.
- Every later capture must record `sourceUrl`, `retrievedAt`, `restaurantId`, branch applicability and `menuKind` (`DINE_IN`, `TAKEAWAY`, `DELIVERY`, `UNKNOWN`). Unreliable sources need human review. Match evidence by permanent restaurantId. Keep unverified material in collection_work.

## Priority and branches

Wave 1 starts with BRAND_MENU, followed by OUTLET (tier A and nearer origins first), then BRANCH_VERIFY after the brand menu is captured. Tier C (drinks, desserts, bakery and ice cream) is collected only on request. Priority governs collection effort.

Collect a brand menu once. A store locator or branch page naming the address establishes identity only. Record separate source URLs or capture references for identity, menu applicability, uniform prices and branch charges. Levels are cumulative and all drafts remain UNVERIFIED pending owner approval.

| Level | Permitted after approval |
|---|---|
| IDENTITY_ONLY | Branch stays UNKNOWN. No menu asset or item rows. |
| MENU_APPLIES | OFFICIAL_LINK menu asset only. |
| MENU_AND_PRICES_UNIFORM | Item rows may use BRAND or BRANCH_LIST scope. |

Address, coordinates, zone, distance, contacts, hours, storefront photo, halal and ratings stay branch-specific. Prices require express uniformity evidence. Tax and service charge stay UNKNOWN unless the branch has its own chargesEvidence. The importer still requires `verifiedBy` and `verifiedDate`.

Same normalised name within 60 m is DUPLICATE_SUSPECT. Send these to the existing duplicate review without expansion or merging. Untagged repeats such as Jin Xuan are CHAIN_CANDIDATE_UNVERIFIED. Mixue and Mixue Ice Cream & Tea are ALIAS_UNVERIFIED and require owner approval before merging. New suspected aliases should be reviewed before use.

## Workflow

1. Run `plan_searches.py --ids R00377 R01148 R01945 R01245 R01118` for the sample. Use `--wave1` for the Wave 1 register in Phase B. Branch tasks marked WAITING_FOR_BRAND_CAPTURE are queued until capture is recorded.
2. Use web search for READY queries and open candidate official pages. Record the actual URL and search query in `collection_work/search_hints.csv`. Outlet evidence is name plus address, phone, coordinates or consistent area. Use LOW for a name-only lead. Brand evidence identifies the official brand domain. Never construct URLs or label an aggregator official. Run `check_hints.py`.
3. Run `discover_sources.py` with the same selection and the checked hints. Optional OSM contacts use `restaurantId,website`. For automated fetches pass `--approved-hosts PATH`, with columns `restaurantId,hostname,officialEvidence,termsEvidence`. termsEvidence must contain a YYYY-MM-DD date and an http(s) URL or the exact phrase "no terms page found"; REPLACE/TODO/TBD and AUTOMATION_PROHIBITED are rejected with NEEDS_HUMAN and a reason. Record the actual source for each review, including HTTPS host variants if separately verified. Redirects and missing robots rules require review. AUTO_OK means a menu link was found under the fetch rules. It does not constitute a capture or price verification.
4. Run `group_chains.py` with the same selection. Drafts preserve existing evidence. The duplicate queue in collection_work is a handoff to the existing review.

Repeat runs retain checked hints and existing source outcomes. A new checked URL can add a source. To retry a reviewed outcome for the same URL, archive that specific log row first. Capture readiness uses `wave1_status.csv` with status CAPTURED and restaurantId or menuRef, or `collection_work/<restaurantId>/capture.json` with restaurantId, menuRef where applicable, file and sha256. A capture file must match its recorded SHA-256. Discovery records links and does not download menu assets or write raw originals.

## One-hop menu file redirects

Owner approval permits collecting officially linked menu files through a reviewed CDN. Public HTTP 200 is insufficient evidence of permission. Discovery can hand off a reviewed `MENU_PDF` hint after checking the official origin. Only capture evaluates and follows the CDN redirect.

1. The source has reviewed official-origin identity and terms, and live origin robots rules allow the requested path.
2. The file is the single matching static anchor selected by `--link-text` on that origin or a reviewed `MENU_PDF` hint on the approved origin. Anchor labels use Unicode NFKC, straight/curly quote equivalence, collapsed spaces and case folding. Zero or multiple matches require review. JavaScript-only pages require a browser.
3. Capture follows at most one HTTP redirect to an HTTPS URL on a different host. Page redirects, bulk asset redirects and a second hop go to the fallback queue.
4. The destination matches an owner-entered row passed via `--approved-cdn-hosts`. Use `templates/approved_cdn_hosts.csv`. An exact host takes precedence over a wildcard. `*.filesusr.com` covers one DNS label. `termsEvidence` requires a dated review (`YYYY-MM-DD`) and an HTTP(S) terms URL. The owner supplies `approvedBy`, `approvedDate` and any `acceptRobotsUnavailable=YES`. Blank acceptance defaults to `NO`. Placeholder evidence and `AUTOMATION_PROHIBITED` invalidate approval.
5. The file name and supported extension stay identical. URLs with credentials, added or changed query parameters, or paths indicating login or delivery are rejected before the redirect destination is fetched.
6. CDN robots HTTP 200 applies group-aware rules and records `ALLOWED` for an allowed path. HTTP 404/410 records `NO_ROBOTS`. Other 4xx responses record `ROBOTS_UNAVAILABLE` and require the matching row’s `YES` before requesting the file. Disallow, 5xx, timeout, redirects from robots.txt and malformed rules block the file request.
7. The file must pass the existing size, signature and media-type checks. Login, CAPTCHA, access-denied content and incompatible file types are rejected. One shared request clock maintains at least two seconds between requests, including CDN robots and file requests, and respects applicable crawl delays and request rates.
8. Successful captures retain SHA-256 deduplication and the append-only index. Each file records its original and final URLs, redirect chain, UTC time, origin/CDN robots results, CDN host, approval reference, SHA-256 and capture method.

The redirect policy grants no host-wide crawling permission. Authentication, CAPTCHAs, access restrictions and provider terms apply throughout. Existing exact file references in reviewed pages still use their original robots checks. Failures are logged in `<work-dir>/fallback_queue.csv` with `restaurantId,sourceUrl,reasonCode,suggestedAction,queuedAt`. The queue keeps one row per restaurant, source URL and reason. `OWNER_BROWSER_SAVE` applies only where the owner’s review permits it. `OWNER_ENQUIRY` covers other review and access outcomes. `AUTOMATION_PROHIBITED` always uses `NONE_PROHIBITED`.

## Batch approval

`prepare_batch.py` writes a hashed proposal from the draft. Blocking items are excluded from fixed prices. Review items are held unless the owner explicitly includes them during preparation. Review the pack images, exceptions and charge evidence before confirming the printed token. The HTML review page remains an optional visual tool.

`approve_batch.py` requires a typed reviewer and the current token. Its receipt records `OWNER_BATCH_CONFIRMATION` and the owner’s attestation of prior review outside the tool. It makes no claim of recorded per-row verification. Validation, receipt recording, isolated staging and Java compatibility run in order. A failure stops the sequence. No production promotion is available.

An AI agent may run `approve_batch.py` only if the owner’s own message contains the exact phrase `I CONFIRM BATCH <restaurantId> <token>`. Otherwise the agent prints the command for the owner to run.

Portion proposals quote the exact serving wording and name the section, image and region. Tier A is for clear evidence in scope. Tier B covers ambiguity and requires explicit tier selection. `VISUAL_ONLY` proposals require `--portion-confirm-visual` after the owner views the image. `--portion-except` keeps a row UNKNOWN/NONE. Batch confirmation applies selected proposals only to the generated approved copy and records collective acceptance. Price, cuisine, dish or restaurant names, sizes and gram weights alone provide no evidence. Per-weight, conditional, promotional, children's, sharing and conflicting-price rows never qualify for portion proposals.

`--clear-addons` can release a row when its PDF base price matches and the surcharge appears separately on the page. The base price and note are preserved. A conflicting price produces one unresolved exception per group with both observations and source references. Other eligible rows continue through the batch.
