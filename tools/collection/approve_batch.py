"""Confirm an owner-reviewed batch, record it, and stage it without production writes."""
import argparse
import csv
from datetime import date
from pathlib import Path
import shutil
import subprocess
import tempfile

from batch_common import EXCEPTION_FIELDS, INPUTS, METHOD, approve_supplements, csv_rows, digest, outlet_folder, verify_collective, verify_manifest, write_csv
from make_review_page import PROFILE_FIELDS, ROOT, load_pack, local_file, safe_path
from record_approval import record_approval
from stage_approved import approval_paths, stage_approved
from validate_working_sheet import FIELDS, validate
from portion_proposals import project_portions
from web_price_evidence import MANIFEST as WEB_PRICE_MANIFEST, review_web_prices

SAFETY = ('An AI agent may run this command only if the owner’s own message contains the exact phrase '
          '"I CONFIRM BATCH <restaurantId> <token>" "I CONFIRM COLLECTIVE BATCH <token>", "I CONFIRM SUPPLEMENT BATCH <token>", or "I CONFIRM WEB PRICE BATCH <token>". '
          'Otherwise print the command for the owner to run.')
STEPS = ('Normal validator', 'Approval receipt', 'Staging import', 'Java compatibility')


def approved_outputs(folder, rid, manifest, reviewer, approval_date):
    rows = csv_rows(local_file(folder, 'candidate.csv'), FIELDS)
    by_id = {row['itemId']: row for row in rows}
    selected = manifest['included']
    if not selected:
        raise ValueError('Batch has no included rows')
    date_text = approval_date.isoformat()
    included = [dict(row, verifiedBy=reviewer + ' (batch approval)', verifiedDate=date_text)
                for row in project_portions((by_id[item] for item in selected), manifest)]
    profile = dict(manifest['outletProfile'], checkedBy=reviewer, checkedAt=date_text)
    decisions = {item: ('APPROVED_BATCH', 'Owner --include' if item in manifest['overrides']['include']
                        else 'Eligible fixed-price row') for item in selected}
    exceptions = []
    for group, status in (('excluded', 'UNRESOLVED'), ('held', 'HELD')):
        for entry in manifest[group]:
            item = entry['itemId']
            reasons = entry['reasons']
            decisions[item] = group.upper(), ' | '.join(dict.fromkeys(reason['check'] for reason in reasons))
            for reason in reasons:
                if reason['check'] == 'PRICE_CONFLICT' and any(
                        item in issue.get('itemIds', ()) for issue in manifest['unresolved']):
                    continue
                exceptions.append(dict(itemId=item, rowRef=item, exceptionType=reason['check'],
                                       observations=reason['observations'], sourceRef=by_id[item]['sourceRef'],
                                       status=status, ownerNote=''))
    for reason in manifest['unresolved']:
        exceptions.append(dict(itemId='', rowRef=reason['rowRef'], exceptionType=reason['check'],
                               observations=reason['observations'] or reason['note'], sourceRef=reason['sourceRef'],
                               status='UNRESOLVED' if reason['severity'] == 'BLOCKING' else 'HELD', ownerNote=''))
    log = [dict(itemId=item, decision=decisions[item][0], reason=decisions[item][1], approvalMethod=METHOD)
           for item in by_id]
    return included, profile, exceptions, log


def run_java(staging):
    arguments = ['-o', '-q', '-Dtest=StagingCompatibilityTest', f'-Dstaging.dir={staging}', 'test']
    maven = shutil.which('mvn')
    if not maven:
        print(f'From backend/: mvn -o -q -Dtest=StagingCompatibilityTest "-Dstaging.dir={staging}" test')
        return 'SKIPPED_NO_MAVEN'
    subprocess.run([maven, *arguments], cwd=ROOT / 'backend', check=True)
    return 'PASS'


def approve_batch(rid, reviewer, token, work_dir=None, restaurants=None, today=None):
    status = dict.fromkeys(STEPS, 'SKIPPED')
    step = STEPS[0]
    written = []
    try:
        if not reviewer.strip() or any(ord(char) < 32 for char in reviewer):
            raise ValueError('Type a nonempty reviewer name')
        reviewer = reviewer.strip()
        folder = outlet_folder(rid, work_dir)
        manifest = verify_manifest(folder, rid, token)
        manifest_hash = digest(local_file(folder, 'batch_manifest.json'))
        approval_date = today or date.today()
        included, profile, exceptions, log = approved_outputs(folder, rid, manifest, reviewer, approval_date)
        names = approval_paths(rid)
        if any(local_file(folder, name).exists() for name in (*names, 'approval.json')):
            raise ValueError('Existing approval outputs must be preserved; use a fresh reviewed work folder')
        registry = restaurants or ROOT / 'data/restaurants.txt'
        images, _, _ = load_pack(folder, rid)
        with tempfile.TemporaryDirectory(dir=folder, prefix='batch-validation-') as tmp:
            tmp = Path(tmp)
            adapter = tmp / 'photos'
            menu = adapter / rid / 'menu'
            menu.mkdir(parents=True)
            for name, (_, data) in images.items():
                (menu / name).write_bytes(data)
            draft = tmp / names[0]
            write_csv(draft, FIELDS, included)
            errors = validate(draft, registry, adapter)
            if errors:
                draft.unlink()
                included = [dict(row, verifiedBy=reviewer) for row in included]
                write_csv(draft, FIELDS, included)
                errors = validate(draft, registry, adapter)
            if errors:
                raise ValueError('\n'.join(errors))
        status[step] = 'PASS'
        step = STEPS[1]
        hashes = {name: manifest['sha256'][name] for name in INPUTS}
        hashes['batch_manifest.json'] = manifest_hash
        for name, fields, records in zip(names, (FIELDS, PROFILE_FIELDS, EXCEPTION_FIELDS,
                                                ('itemId', 'decision', 'reason', 'approvalMethod')),
                                         (included, [profile], exceptions, log)):
            path = local_file(folder, name)
            write_csv(path, fields, records)
            written.append(path)
            hashes[name] = digest(path)
        record_approval(written[0], written[1], restaurants=registry, today=approval_date,
                        batch=dict(token=token, reviewer=reviewer, hashes=hashes))
        status[step] = 'PASS'
        step = STEPS[2]
        staging = stage_approved(rid, work_dir, registry)
        status[step] = 'PASS'
        step = STEPS[3]
        status[step] = run_java(staging)
    except (OSError, ValueError, KeyError, TypeError, csv.Error, subprocess.SubprocessError) as error:
        if step == STEPS[1] and not local_file(folder, 'approval.json').exists():
            for path in written:
                path.unlink()
        print(f'{step}: {error}')
        status[step] = 'FAIL'
    print('Batch result')
    for name, result in status.items():
        print(f'{name}: {result}')
    return status


def main():
    parser = argparse.ArgumentParser(description=__doc__, epilog=SAFETY)
    parser.add_argument('restaurantId', nargs='?')
    parser.add_argument('--collective-manifest', type=Path)
    parser.add_argument('--supplement-manifest', type=Path)
    parser.add_argument('--web-price-manifest', type=Path)
    parser.add_argument('--accept-undated', action='store_true',
                        help='Explicit owner acceptance of undated web prices reviewed outside this tool')
    parser.add_argument('--reviewer', required=True)
    parser.add_argument('--confirm', required=True)
    parser.add_argument('--work-dir', type=Path)
    args = parser.parse_args()
    if sum(map(bool, (args.restaurantId, args.collective_manifest, args.supplement_manifest,
                      args.web_price_manifest))) != 1:
        parser.error('Choose restaurantId, --collective-manifest, --supplement-manifest or --web-price-manifest')
    if args.accept_undated and not args.web_price_manifest:
        parser.error('--accept-undated is for web price batches only')
    if args.web_price_manifest:
        try:
            path = safe_path(args.web_price_manifest)
            staging = ROOT/'collection_work/wave1/v1_staging/r2'
            if path.name != WEB_PRICE_MANIFEST or not path.parent.is_relative_to(staging):
                raise ValueError('Web price manifest must be under the Wave 1 R2 staging directory')
            print(review_web_prices(ROOT, path.parent, args.reviewer, args.confirm, args.accept_undated))
            return 0
        except (ValueError, OSError, KeyError, TypeError) as error:
            parser.exit(1, f'Web price batch stopped: {error}\n')
    if args.supplement_manifest:
        try:
            print(approve_supplements(args.supplement_manifest, args.confirm, args.reviewer,
                                      ROOT / 'data/restaurants.txt'))
            return 0
        except (ValueError, OSError, KeyError, TypeError) as error:
            parser.exit(1, f'Supplement batch stopped: {error}\n')
    if args.collective_manifest:
        try:
            entries = verify_collective(args.collective_manifest, args.confirm, args.work_dir)
        except (ValueError, OSError, KeyError, TypeError) as error:
            parser.exit(1, f'Collective batch stopped: {error}\n')
        for rid, entry in entries.items():
            print(rid)
            result = approve_batch(rid, args.reviewer, entry['token'], args.work_dir)
            if 'FAIL' in result.values():
                return 1
        return 0
    return int('FAIL' in approve_batch(args.restaurantId, args.reviewer, args.confirm, args.work_dir).values())


if __name__ == '__main__':
    raise SystemExit(main())
