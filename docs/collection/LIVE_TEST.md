# R01148 live test — Git Bash, repository root

Python 3.11+ (`py`); no installs, data edits, commits/pushes. Live unverified.

**1. Review evidence in your browser.** Open https://www.jakes.com.my/menus, copy the link address of **“Jake's Damansara”** and use it as a `MENU_PDF` hint, **or use the MENU_PAGE/--link-text route below**. Check identity/address, robots and footer terms. Accepted: robots allows and dated terms do not forbid automation, or dated exact phrase `no terms page found`. Explicit prohibition means stop and record `AUTOMATION_PROHIBITED`.

```bash
mkdir -p collection_work
export T=$(mktemp -d collection_work/live-R01148.XXXXXX)
D=$(date -I)
sha256sum data/restaurants.txt
find data -type f -print0 | sort -z | xargs -0 sha256sum > "$T/data.before"
cat > "$T/approved_hosts.csv" <<EOF
restaurantId,hostname,officialEvidence,termsEvidence,robotsCheckedAt,robotsResult,robotsEvidence
R01148,www.jakes.com.my,"$D https://www.jakes.com.my/ official name and Damansara address matched","REPLACE with dated terms URL and no-prohibition finding OR dated no terms page found",$D,ALLOWED_GENERIC_CRAWLERS,https://www.jakes.com.my/robots.txt
EOF
cat > "$T/search_hints.csv" <<EOF
restaurantId,url,hintType,query,evidence,confidence,searchedAt
R01148,https://www.jakes.com.my/menus,MENU_PAGE,Jakes official menu,Official page links Jakes Damansara PDF,HIGH,$D
EOF
notepad.exe "$T/approved_hosts.csv"
```

Edit evidence to observations; quote commas. `termsEvidence` requires a YYYY-MM-DD date plus http(s) URL or exact `no terms page found`; REPLACE/TODO/TBD and AUTOMATION_PROHIBITED are rejected. First four columns drive approval; extra columns retain robots evidence. Verify HIGH hint. Expected: two reviewed CSVs; no placeholders. Robots/approval are rechecked.

**2. Discovery (R01148 only).** Fresh `$T` preserves shared logs.

```bash
py tools/collection/discover_sources.py --work-dir "$T" --ids R01148 --approved-hosts "$T/approved_hosts.csv" --search-hints "$T/search_hints.csv"
cat "$T/source_log.csv"
```

Expected: R01148-only counts/rows; `/menus` may be NEEDS_HUMAN with `MULTI_VENUE_MENU_PAGE: select a branch link`. Selection permits this status only.

**3. Capture exactly the branch file.** Filters preserve other rows.

```bash
py tools/collection/capture_menu.py --work-dir "$T" --ids R01148 --menu-url https://www.jakes.com.my/menus --link-text "Jake's Damansara" --allow-unknown
```

Expected: `R01148 CAPTURED`, one menu file plus optional raster pages; notes record label/URL. UNKNOWN/UNCONFIRMED remain ineligible for extraction. Identical reruns add nothing. Direct route: hint URL/type = copied URL/`MENU_PDF`; approve its host if different, rerun discovery, then:

```bash
read -r -p 'Paste the same direct PDF URL: ' PDF_URL
py tools/collection/capture_menu.py --work-dir "$T" --ids R01148 --menu-url "$PDF_URL" --allow-unknown
```

**4. Inspect.** Open saved file; compare branch, regular dine-in heading, pages/prices. Reject takeaway/festive/other-branch evidence; preserve originals. CAPTURED alone is insufficient.

```bash
find raw/R01148 -type f | sort
py -m json.tool raw/R01148/capture.json
cat "$T/source_log.csv"
explorer.exe raw\\R01148
find data -type f -print0 | sort -z | xargs -0 sha256sum > "$T/data.after"
diff -u "$T/data.before" "$T/data.after"
sha256sum data/restaurants.txt
```

Expected: index/latest numbered manifest, actual menu file, hashes/URLs/any cdnHost. **No diff output**; both restaurant hashes: `b8938fcb0e2d97798300094ce875c40faf2f97b62f91424f8e4368d08ea9de00`.

| Failure | Send Claude / action |
|---|---|
| Terms rejected | Approval row, footer URL/text, reason; correct evidence, rerun discovery. Prohibition: stop. |
| Robots/HTTP/redirect/CDN rejected | Dated robots text, failing URL/status, logs/index notes; never bypass. |
| Exact label missing/ambiguous; NEEDS_BROWSER | Browser label and copied PDF URL; use reviewed direct-file hint. |
| PDF not rasterised | Index notes and `command -v pdftoppm`; PDF retained, no install required. |
| Wrong menuKind/branch or festive file | Heading/screenshot/exact URL; no extraction or automatic relabelling. |
| Data/hash mismatch | Stop; send diff/hashes; never overwrite data. |

Send `$T/`, index and menu evidence.
