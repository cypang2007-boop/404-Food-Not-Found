"""Recheck an owner batch receipt and stage an isolated import for inspection."""
import argparse
import csv
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import tempfile

from batch_common import ATTESTATION, INPUTS, METHOD, csv_rows, digest, json_bytes, outlet_folder, verify_manifest
from import_working_sheet import run_import
from make_review_page import PROFILE_FIELDS, ROOT, load_pack, local_file, safe_path
from validate_working_sheet import FIELDS, validate


def approval_paths(rid):
    return (f'{rid}_approved.csv', f'{rid}_outlet_profile_approved.csv',
            f'{rid}_exceptions.csv', f'{rid}_review_log.csv')


def stage_approved(rid, work_dir=None, restaurants=None):
    folder = outlet_folder(rid, work_dir)
    registry = restaurants or ROOT / 'data/restaurants.txt'
    receipt = json.loads(local_file(folder, 'approval.json').read_bytes())
    if (receipt.get('restaurantId') != rid or receipt.get('approvalMethod') != METHOD
            or receipt.get('attestation') != ATTESTATION):
        raise ValueError('Expected an owner batch confirmation receipt for this outlet')
    manifest = verify_manifest(folder, rid, receipt['token'])
    approved, profile, *other = approval_paths(rid)
    for name in (*INPUTS, 'batch_manifest.json', approved, profile, *other):
        if receipt['hashes'].get(name) != digest(local_file(folder, name)):
            raise ValueError('Receipt hash mismatch: ' + name)
    for name, key in ((approved, 'sha256'), (profile, 'outletProfileSha256')):
        if receipt[key] != receipt['hashes'][name]:
            raise ValueError('Receipt hash mismatch: ' + name)
    images, _, _ = load_pack(folder, rid)
    adapter = folder / 'review_raw'
    menu = adapter / rid / 'menu'
    if safe_path(menu) != menu:
        raise ValueError('Unsafe review_raw adapter path')
    menu.mkdir(parents=True, exist_ok=True)
    for name, (_, content) in images.items():
        photo = local_file(menu, name)
        if not photo.exists():
            with photo.open('xb') as output:
                output.write(content)
        elif photo.read_bytes() != content:
            raise ValueError('Existing review photo differs from its captured image: ' + name)

    stamp = datetime.now(timezone.utc).strftime('%Y%m%dT%H%M%S%fZ')
    staging = safe_path(folder / ('staging_' + stamp))
    if staging.parent != folder or staging.exists():
        raise ValueError('Staging directory must be new and local to the outlet')
    with tempfile.TemporaryDirectory(dir=folder, prefix='stage-input-') as tmp:
        paths = [Path(tmp) / name for name in (approved, profile)]
        for path in paths:
            content = local_file(folder, path.name).read_bytes()
            if hashlib.sha256(content).hexdigest() != receipt['hashes'][path.name]:
                raise ValueError('Receipt hash mismatch: ' + path.name)
            path.write_bytes(content)
        sheet, profile_csv = paths
        rows = csv_rows(sheet, FIELDS)
        if [row['itemId'] for row in rows] != manifest['included'] or len(rows) != receipt['rowCount']:
            raise ValueError('Approved rows differ from the receipt or confirmed manifest')
        errors = validate(sheet, registry, adapter)
        if errors:
            raise ValueError('Normal validation failed:\n' + '\n'.join(errors))
        media = manifest.get('mediaFiles',{})
        ok, report = run_import(sheet, registry, adapter, staging, profiles=profile_csv,
                                assets=folder/'asset_info.csv' if 'asset_info.csv' in media else None,
                                manifest=folder/'media_manifest.csv' if 'media_manifest.csv' in media else None,
                                storefront=folder/'storefront.csv' if 'storefront.csv' in media else None)
        print((staging / 'import_report.txt').read_text(encoding='utf-8'))
        if not ok:
            raise ValueError(f'Staging importer rejected the batch: {report}')
        expected = dict(restaurantId=rid, profile=csv_rows(profile_csv, PROFILE_FIELDS)[0],
                        approved=[{key: row[key] for key in ('itemId', 'priceSen', 'mealType', 'portionClass',
                                                             'portionEvidence', 'isPromo', 'servesPeople')} for row in rows],
                        absent=[entry['itemId'] for entry in manifest['excluded'] + manifest['held']])
        with (staging / 'compatibility.json').open('xb') as output:
            output.write(json_bytes(expected))
    print('Staging directory:', staging)
    return staging


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('restaurantId')
    parser.add_argument('--work-dir', type=Path)
    args = parser.parse_args()
    try:
        stage_approved(args.restaurantId, args.work_dir)
    except (OSError, ValueError, KeyError, TypeError, csv.Error) as error:
        parser.exit(1, f'Staging failed: {error}\n')


if __name__ == '__main__':
    main()
