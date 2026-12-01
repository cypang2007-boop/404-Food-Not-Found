# Official menu source discovery

## Source rules

- Robots path rules apply only to matching User-agent groups, falling back to wildcard groups.
- Fetch only the verified official domain of the outlet or brand, without login, with robots.txt allowing the path and a dated owner terms review: the terms page does not forbid automated access, or no terms page exists (record the exact phrase "no terms page found"). Explicit prohibition means stop and record AUTOMATION_PROHIBITED. Wait at least two seconds between requests and use `FOP-404NotFound-student-project` as the User-Agent. Never bypass login, access controls or CAPTCHAs.
- Facebook, Instagram, TikTok and WhatsApp URLs are hints only. Record `NEEDS_HUMAN` and never scrape them. Never use images or prices from Google, Xiaohongshu or TikTok. Never use Grab, Foodpanda or ShopeeFood prices as dine-in evidence.
- Aggregators, directories, blogs, news and review sites may point to official pages. Google Maps, TripAdvisor, Burpple, Zomato, Foodpanda, Grab, Time Out and similar sites are excluded as evidence.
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
