"""Validate a human-approved sheet and record its hashes; never import or promote."""
import argparse
import csv
from datetime import date
import hashlib
import json
from pathlib import Path
import re
import tempfile

from make_review_page import PROFILE_FIELDS, load_pack, local_file, read_csv, safe_path, validate_profile
from validate_working_sheet import FIELDS, ROOT, validate


def checked_date(value, today):
    if not re.fullmatch(r'[0-9]{4}-[0-9]{2}-[0-9]{2}', value):
        raise ValueError('Verification/check date must be YYYY-MM-DD')
    if date.fromisoformat(value) > today:
        raise ValueError('Verification/check date must not be in the future')


def record_approval(approved, outlet_profile=None, force=False, restaurants=None, today=None, *, batch=None):
    """Use normal validation and only then atomically write one approval receipt."""
    approved = safe_path(approved)
    folder, rid = approved.parent, approved.parent.name
    if not re.fullmatch(r'[RT]\d{5}', rid):
        raise ValueError('Approved CSV must be in collection_work/<restaurantId>/ (or the selected work directory)')
    receipt = local_file(folder, 'approval.json')
    if receipt.exists() and not force:
        raise ValueError('approval.json already exists; use --force only to replace a reviewed approval')
    if approved == receipt or approved.name in {'candidate.csv', 'flags.csv', 'review.html'}:
        raise ValueError('Use a separate approved CSV; preserve draft inputs')
    approved_bytes = approved.read_bytes()
    rows = read_csv(approved, FIELDS)
    candidates = read_csv(local_file(folder, 'candidate.csv'), FIELDS)
    if not rows:
        raise ValueError('Approved sheet has no rows')
    images, source, _ = load_pack(folder, rid)
    # The normal validator's original photo rules remain unchanged. The adapter
    # is temporary, never a write to either raw/ or data/.
    with tempfile.TemporaryDirectory(prefix='approval-photos-') as directory:
        photo_root = Path(directory)
        menu = photo_root / rid / 'menu'
        menu.mkdir(parents=True)
        for name, (_, body) in images.items():
            (menu / name).write_bytes(body)
        errors = validate(approved, restaurants or ROOT / 'data/restaurants.txt', photo_root)
    known = {row['itemId'] for row in candidates if row['restaurantId'] == rid}
    today = today or date.today()
    reviewers, dates = set(), set()
    for row in rows:
        if row['restaurantId'] != rid:
            errors.append('restaurantId does not match the collection_work folder')
        if row['itemId'] not in known:
            errors.append('Unknown itemId in candidate.csv: ' + row['itemId'])
        if not row['verifiedBy'] or not row['verifiedDate']:
            errors.append('verifiedBy and verifiedDate are required')
        try:
            checked_date(row['verifiedDate'], today)
        except ValueError as exc:
            errors.append(str(exc))
        reviewers.add(row['verifiedBy'])
        dates.add(row['verifiedDate'])
    if len(reviewers) != 1 or len(dates) != 1:
        errors.append('One approval receipt requires a single reviewer and verification date')
    profile_bytes = None
    if outlet_profile is not None:
        outlet_profile = safe_path(outlet_profile)
        if outlet_profile.parent != folder or outlet_profile == approved:
            raise ValueError('Outlet profile must be a separate CSV in the same restaurant folder')
        profile_bytes = outlet_profile.read_bytes()
        profiles = read_csv(outlet_profile, PROFILE_FIELDS)
        if len(profiles) != 1 or profiles[0]['restaurantId'] != rid:
            errors.append('Outlet profile must contain exactly one matching restaurantId')
        else:
            profile = profiles[0]
            errors.extend(validate_profile(profile, '\n'.join([source, *(row['scopeNote'] for row in candidates)])))
            if not profile['checkedBy'] or not profile['sourceRef']:
                errors.append('Outlet profile needs sourceRef and checkedBy')
            try:
                checked_date(profile['checkedAt'], today)
            except ValueError as exc:
                errors.append(str(exc))
    if approved.read_bytes() != approved_bytes or (outlet_profile is not None and outlet_profile.read_bytes() != profile_bytes):
        errors.append('Input changed during validation; retry with stable files')
    if errors:
        raise ValueError('Approval rejected:\n' + '\n'.join(errors))
    result = dict(restaurantId=rid, reviewer=rows[0]['verifiedBy'], date=rows[0]['verifiedDate'],
                  rowCount=len(rows), sha256=hashlib.sha256(approved_bytes).hexdigest())
    if profile_bytes is not None:
        result['outletProfileSha256'] = hashlib.sha256(profile_bytes).hexdigest()
    if batch is not None:
        from batch_common import ATTESTATION, METHOD, csv_rows, digest, verify_manifest
        from portion_proposals import project_portions
        manifest = verify_manifest(folder, rid, batch['token'])
        originals = {row['itemId']: row for row in project_portions(
            csv_rows(local_file(folder, 'candidate.csv'), FIELDS), manifest)}
        unmodified = all(all(row[key] == originals[row['itemId']][key] for key in FIELDS
                             if key not in {'verifiedBy', 'verifiedDate'}) for row in csv_rows(approved, FIELDS))
        if ([row['itemId'] for row in rows] != manifest['included'] or outlet_profile is None
                or not unmodified
                or batch['hashes'].get(approved.name) != result['sha256']
                or batch['hashes'].get(outlet_profile.name) != result['outletProfileSha256']
                or any(digest(local_file(folder, name)) != expected for name, expected in batch['hashes'].items())):
            raise ValueError('Batch receipt inputs changed or differ from the confirmed manifest')
        result.update(approvalMethod=METHOD, reviewer=batch['reviewer'], verifiedBy=rows[0]['verifiedBy'],
                      token=batch['token'], hashes=batch['hashes'], overrides=manifest['overrides'],
                      counts=dict(approved=len(rows), excluded=len(manifest['excluded']), held=len(manifest['held'])),
                      attestation=ATTESTATION)
        portions = manifest['portions']
        result['portions'] = dict(accepted=portions['accepted'], excepted=portions['excepted'],
                                  visualConfirmed=portions['visualConfirmed'],
                                  evidenceSha256=batch['hashes']['portion_proposals.csv'],
                                  attestation='Owner accepted AI-proposed portion judgements collectively; '
                                              'per-row decisions were not recorded in the tool; no per-row verification is claimed.')
    content = json.dumps(result, ensure_ascii=False, indent=2) + '\n'
    if force:
        # Replace only this receipt after all checks pass. Never touch either CSV.
        with tempfile.NamedTemporaryFile(mode='w', encoding='utf-8', dir=folder,
                                         prefix='approval-', suffix='.tmp', delete=False) as output:
            temp = Path(output.name)
            output.write(content)
        try:
            temp.replace(receipt)
        finally:
            temp.unlink(missing_ok=True)
    else:
        with receipt.open('x', encoding='utf-8') as output:
            output.write(content)
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('approved', type=Path)
    parser.add_argument('--outlet-profile', type=Path)
    parser.add_argument('--force', action='store_true')
    parser.add_argument('--restaurants', type=Path, default=ROOT / 'data/restaurants.txt',
                        help='Read-only restaurant registry override for offline fixtures')
    args = parser.parse_args()
    try:
        result = record_approval(args.approved, args.outlet_profile, args.force, args.restaurants)
    except (OSError, ValueError, KeyError, TypeError, csv.Error) as exc:
        print(f'Approval failed: {exc}')
        return 1
    print(f'Recorded approval for {result["restaurantId"]}: {result["rowCount"]} rows, '
          f'reviewer {result["reviewer"]}, SHA-256 {result["sha256"]}. Nothing imported or promoted.')
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
