"""Create a fresh, unsigned review package for the retained R2 menu facts."""
import argparse
import csv
import json
from pathlib import Path

from batch_common import json_bytes, token_for
from make_review_page import ROOT, safe_path
from web_price_evidence import MANIFEST, manifest_body, menu_records, output_rows
from vishal_web_evidence import SELECTION


def prepare(root, stage, *, vishal_exclusions=None):
    """Write a new review directory, leaving prior manifests and receipts intact."""
    manifest = manifest_body(root,vishal_exclusions=vishal_exclusions)
    items, _ = menu_records(manifest['sources'], 'WEB_EVIDENCE_SIMULATION')
    rows = []
    proposals = {row['itemId']: row for row in manifest['portions']['proposals']}
    for row in items:
        item_id = row['itemId']
        classification = manifest['portions']['classifications'][item_id]
        proposed = proposals.get(item_id, {})
        outcome = classification['status']
        portion = {'B': 'STANDARD_SINGLE', 'SHARING': 'SHARING'}.get(outcome, 'UNKNOWN')
        evidence = {'B': 'CONVENTIONAL_SINGLE_SERVE', 'SHARING': 'LABELLED_ON_MENU'}.get(outcome, 'NONE')
        rows.append(dict(restaurantId=row['restaurantId'], itemId=item_id, dishId=row['dishId'],
                         dishName=row['dishName'], variant=row['variantLabel'], priceSen=row['priceSen'],
                         mealType=classification['mealType'], proposedPortion=portion, portionEvidence=evidence,
                         tier=proposed.get('tier', ''), status='OWNER_REVIEW_REQUIRED' if outcome != 'HOLD' else 'HELD',
                         reason=classification['reason'], factualContext=row['scopeNote'], sourceRef=row['sourceRef']))
    stage.mkdir()
    (stage/MANIFEST).write_bytes(json_bytes(manifest))
    if vishal_exclusions is not None:
        (stage/SELECTION).write_bytes(json_bytes(vishal_exclusions))
    for name, blob in output_rows(manifest['sources'], 'WEB_EVIDENCE_SIMULATION', manifest['portions']).items():
        (stage/name).write_bytes(blob)
    with (stage/'portion_proposals.csv').open('x', encoding='utf-8', newline='') as out:
        writer = csv.DictWriter(out, fieldnames=list(rows[0]))
        writer.writeheader()
        writer.writerows(rows)
    return token_for(manifest)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('output', type=Path)
    parser.add_argument('--vishal-exclusions',type=Path,help='JSON array of owner-reviewed selectors; an empty array includes all fixed prices')
    parser.add_argument('--accept-undated',action='store_true',
                        help='Prepare an undated review package; the separate owner approval is still required')
    args = parser.parse_args()
    if bool(args.vishal_exclusions) != args.accept_undated:
        parser.error('Vishal preparation requires both --vishal-exclusions and --accept-undated')
    stage = safe_path(args.output)
    base = ROOT/'collection_work/wave1/v1_staging/r2'
    if stage.parent != base:
        parser.error('Choose a new direct child of the Wave 1 R2 staging directory')
    try:
        exclusions = json.loads(args.vishal_exclusions.read_bytes()) if args.vishal_exclusions else None
        print('Owner review token', prepare(ROOT,stage,vishal_exclusions=exclusions))
    except (ValueError, OSError) as error:
        parser.exit(1, f'Web review preparation failed: {error}\n')


if __name__ == '__main__':
    main()
