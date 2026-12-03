# R01148 Jake’s Damansara CDN pilot

Run these steps as the owner from the repository root in Git Bash with Python 3.11. The pilot covers only the Damansara PDF linked from the official menus page.

## 1. Review the source and provider terms

In your browser, verify the outlet name and Damansara address, the official menus page, and the exact **Jake’s Damansara** link shown below. Read the official origin’s terms and `https://www.jakes.com.my/robots.txt`. Read the Wix Terms of Use and record the URL and date of your review. Continue with `PERMITTED` only if your review permits the automated file request and you accept the documented CDN robots unavailability. For a prohibition in either set of terms, choose `AUTOMATION_PROHIBITED` and leave the CDN approval CSV header-only. Capture will record that queue outcome without a request.

```bash
mkdir -p collection_work
export T=$(mktemp -d collection_work/live-R01148.XXXXXX)
export PDF_URL='https://www.jakes.com.my/_files/ugd/90cf4c_f765f633b28347b98e123c738af6c67f.pdf'
sha256sum data/restaurants.txt
find data -type f -print0 | sort -z | xargs -0 sha256sum > "$T/data.before"
cp docs/collection/templates/approved_cdn_hosts.csv "$T/approved_cdn_hosts.csv"
read -r -p 'Enter PERMITTED or AUTOMATION_PROHIBITED: ' DECISION
export DECISION
if [ "$DECISION" = PERMITTED ]; then
  read -r -p 'Enter dated official-origin terms evidence: ' ORIGIN_TERMS
  export ORIGIN_TERMS
  notepad.exe "$T/approved_cdn_hosts.csv"
fi
```

For `PERMITTED`, enter one CSV row with `hostPattern=*.filesusr.com`, `platform=Wix`, the actual Wix Terms of Use URL in `termsUrl`, your dated reading and permission basis in `termsEvidence`, `acceptRobotsUnavailable=YES`, your name in `approvedBy`, and your approval date in `approvedDate`. `termsEvidence` must include the actual HTTP(S) URL and a `YYYY-MM-DD` date. Quote any values containing commas. Enter the official-origin evidence with its own URL and date, or the exact phrase `no terms page found` and date if applicable.

## 2. Capture the one reviewed PDF hint

Create the single review row from the verified link and do the live fetch through the capture CLI. The row remains `UNKNOWN` and `UNCONFIRMED` for downstream extraction.

```bash
py -3.11 -B - <<'PY'
import os
import sys
from pathlib import Path

sys.path.insert(0, 'tools/collection')
from automation_common import header, now, save
from discover_sources import terms_reason

decision = os.environ.get('DECISION')
if decision == 'PERMITTED':
    evidence = os.environ.get('ORIGIN_TERMS', '')
    reason = terms_reason(evidence)
    if reason:
        raise SystemExit(reason)
    status = 'AUTO_OK'
    notes = 'Owner reviewed the official Damansara anchor. Origin terms evidence: ' + evidence
elif decision == 'AUTOMATION_PROHIBITED':
    status, notes = 'NEEDS_HUMAN', 'Terms evidence: AUTOMATION_PROHIBITED'
else:
    raise SystemExit('Enter the owner terms decision before running capture')
save(Path(os.environ['T']) / 'source_log.csv', header('source_log'), [
    dict(restaurantId='R01148', sourceUrl='https://www.jakes.com.my/menus',
         sourceKind='OUTLET_WEBSITE', menuUrl=os.environ['PDF_URL'], hintType='MENU_PDF',
         menuKind='UNKNOWN', robotsStatus='UNCHECKED', automationStatus=status,
         branchApplicability='UNCONFIRMED', discoveredAt=now(), notes=notes),
])
PY
py -3.11 -B tools/collection/capture_menu.py --work-dir "$T" --raw "$T/raw" \
  --ids R01148 --menu-url "$PDF_URL" --allow-unknown \
  --approved-cdn-hosts "$T/approved_cdn_hosts.csv"
```

## 3. Inspect capture or fallback and verify data hashes

```bash
cat "$T/source_log.csv"
if [ -f "$T/raw/R01148/capture.json" ]; then
  py -3.11 -B -m json.tool "$T/raw/R01148/capture.json"
fi
if [ -f "$T/fallback_queue.csv" ]; then
  cat "$T/fallback_queue.csv"
fi
find data -type f -print0 | sort -z | xargs -0 sha256sum > "$T/data.after"
diff -u "$T/data.before" "$T/data.after"
sha256sum data/restaurants.txt
```

For `PERMITTED`, expect `R01148 CAPTURED`, one PDF with optional raster pages, a redirect chain containing HTTP 301 and the actual one-label `filesusr.com` subdomain, `originRobotsStatus=ALLOWED`, `cdnRobotsStatus=ROBOTS_UNAVAILABLE`, and the file’s `sha256`. Inspect the original PDF for the Damansara branch and menu heading. For `AUTOMATION_PROHIBITED`, expect one fallback row with `reasonCode=AUTOMATION_PROHIBITED` and `suggestedAction=NONE_PROHIBITED`. For missing CDN approval or other blocked responses, expect a fallback reason and no PDF.

The data snapshot diff should be empty. Both restaurant hashes should be `b8938fcb0e2d97798300094ce875c40faf2f97b62f91424f8e4368d08ea9de00`.
