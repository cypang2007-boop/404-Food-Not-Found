"""Stage the team lead's reference prices over the owner-approved geography."""
import argparse
from collections import Counter
from datetime import date
from decimal import Decimal
import hashlib
import json
from pathlib import Path
import re
import sys
from tempfile import TemporaryDirectory

from geo_common import RESTAURANTS, ROOT, WORK, atomic, canonical, digest, guard
from stage_geo import escape, safe_output

BASE = 'restaurants.txt'
GEO = 'restaurants_zone_candidate.txt'
RECEIPT = 'geo_integration_approval.json'
GEO_SUMS = 'geo_SHA256SUMS'
CLASSIFICATION = 'price_reference_classification.txt'
MERGED = 'restaurants_merged_with_prices.txt'
UPDATE = 'restaurants_with_price_ranges_update'
PINNED = {
    BASE: RESTAURANTS,
    GEO: '4dc2c2e6cc7525a756a1ec84df88ef06ae82645b0421555a7d9cf1207a79912b',
    MERGED: 'a19663f69bec585fd285e5dc4824cb7f52df6326905920e486ddf2eb12a9cf9d',
    UPDATE: '2ffbc3f9dded170d24eb605e3a17368799ecc3cba37548cccc3959b872f3c3e7',
}
CLASS_SCHEMA = 'price_reference_classification.v0-DRAFT'
CLASS_FIELDS = (
    'restaurantId inputFile name establishmentType minRM maxRM originalPriceBasis sourceClass '
    'basisKind channel mealContext branchApplicability evidenceAge researchCheckedAt recommendedUse '
    'flags bandEligible originalSource'
).split()
PRICE_FIELDS = ('priceKnown', 'minPriceRM', 'maxPriceRM', 'priceBasis', 'priceSource', 'priceCheckedAt')
DIFF_FIELDS = ('zoneId', *PRICE_FIELDS, 'priceBandIds')
BASIS = {
    'DISPLAY_AS_SPEND_ESTIMATE': 'REF_SPEND_PER_PERSON',
    'DISPLAY_AS_DELIVERY_REFERENCE': 'REF_DELIVERY_MENU',
    'MENU_RANGE_CANDIDATE_NEEDS_ITEM_NAMES': 'REF_DINE_IN_MENU_SAMPLE',
    'DISPLAY_AS_BRAND_REFERENCE': 'REF_BRAND_MENU',
    'DISPLAY_AS_CONTEXT_REFERENCE': 'REF_DRINK_DESSERT_BAKERY',
}
RESEARCH_DATE_NOTE = 'priceCheckedAt records the research date, not the evidence date.'
ROWS = 2248
DATA_FILES = 55
SOURCE_COUNTS = {'MERGED': 925, 'UPDATE': 109}


def sha256(body):
    return hashlib.sha256(body).hexdigest()


def checksum_lines(hashes):
    return ''.join(f'{hashes[name]}  {name}\n' for name in sorted(hashes))


def data_hashes(root):
    return {p.relative_to(root).as_posix(): digest(p) for p in (root / 'data').rglob('*') if p.is_file()}


def verify_geo(geo_dir, supplied):
    receipt = json.loads(supplied[RECEIPT])
    reviewed = receipt['hashes']
    token = sha256(canonical(reviewed))[:12]
    if (receipt['method'] != 'OWNER_GEO_CONFIRMATION' or not receipt['reviewer'].strip()
            or receipt['token'] != token or reviewed['inputHashes']['data/restaurants.txt'] != sha256(supplied[BASE])
            or reviewed['sumsSha256'] != sha256(supplied[GEO_SUMS])):
        raise ValueError('Invalid owner geography receipt or reviewed SHA256SUMS')
    checksums = {}
    for line in supplied[GEO_SUMS].decode('utf-8').splitlines():
        match = re.fullmatch(r'([0-9a-f]{64})  ([A-Za-z0-9_][A-Za-z0-9_.-]*)', line)
        if match is None or match[2] in checksums or match[2] == 'SHA256SUMS':
            raise ValueError('Malformed or duplicate geography checksum entry')
        checksums[match[2]] = match[1]
    actual = {path.name for path in geo_dir.iterdir() if path.name != 'SHA256SUMS'}
    if checksums != reviewed['staged'] or checksums.keys() != actual or GEO not in checksums:
        raise ValueError('Geography receipt, SHA256SUMS and staged file list disagree')
    for name, expected in checksums.items():
        path = geo_dir / name
        if path.resolve() != path or digest(path) != expected:
            raise ValueError(f'Geography staged hash mismatch: {name}')
    if sha256(supplied[GEO]) != checksums[GEO]:
        raise ValueError('Geography candidate differs from the approved file')
    return token


def restaurant_table(body, name):
    lines = body.splitlines(keepends=True)
    if len(lines) != ROWS + 2 or not lines[0].startswith(b'#schema=restaurants.v2|'):
        raise ValueError(f'{name}: expected restaurants.v2 and {ROWS} rows')
    header = lines[1].rstrip(b'\r\n').decode('utf-8').split('|')
    if len(header) != 37 or len(set(header)) != 37 or not set(DIFF_FIELDS + ('restaurantId',)) <= set(header):
        raise ValueError(f'{name}: expected 37 distinct restaurant columns')
    rows = [line.split(b'|') for line in lines[2:]]
    if any(len(row) != 37 for row in rows):
        raise ValueError(f'{name}: invalid restaurant row width')
    id_col = header.index('restaurantId')
    ids = {row[id_col] for row in rows}
    if len(ids) != ROWS or b'' in ids:
        raise ValueError(f'{name}: empty or duplicate restaurant ID')
    return lines[:2], header, rows


def column_diff(before, after, allowed, label):
    before_headers, fields, before_rows = before
    after_headers, _, after_rows = after
    if before_headers != after_headers or len(before_rows) != len(after_rows):
        raise ValueError(f'{label}: header or row count changed')
    counts = Counter()
    for number, (old, new) in enumerate(zip(before_rows, after_rows), 1):
        for name, first, second in zip(fields, old, new):
            if first != second:
                if name not in allowed:
                    raise ValueError(f'{label}: forbidden change to {name} at row {number}')
                counts[name] += 1
    return counts


def pipe_table(body, name, *, schema=False, required=()):
    lines = body.decode('utf-8-sig').splitlines()
    if not lines or (schema and len(lines) < 2):
        raise ValueError(f'{name}: missing header')
    fields = lines[int(schema)].split('|')
    if len(fields) != len(set(fields)) or not set(required) <= set(fields):
        raise ValueError(f'{name}: unexpected columns')
    rows = {}
    for number, line in enumerate(lines[int(schema) + 1:], 1):
        values = line.split('|')
        if len(values) != len(fields):
            raise ValueError(f'{name}: wrong field count at row {number}')
        row = dict(zip(fields, values))
        ref = row['restaurantId']
        if not ref or ref in rows:
            raise ValueError(f'{name}: empty or duplicate restaurant ID at row {number}')
        rows[ref] = row
    return rows


def source_tables(supplied):
    class_lines = supplied[CLASSIFICATION].decode('utf-8-sig').splitlines()
    prefix = f'#schema={CLASS_SCHEMA}'
    if (len(class_lines) < 2 or class_lines[0].split('|')[0] != prefix
            or 'status=NOT_APPROVED' not in class_lines[0].split('|')
            or class_lines[1].split('|') != CLASS_FIELDS):
        raise ValueError('Classification must use the supplied draft schema and NOT_APPROVED status')
    classification = pipe_table(supplied[CLASSIFICATION], CLASSIFICATION, schema=True, required=CLASS_FIELDS)
    required = ('restaurantId', 'minPriceRM', 'maxPriceRM', 'priceSource')
    merged = pipe_table(supplied[MERGED], MERGED, schema=True, required=(*required, 'priceKnown'))
    update = pipe_table(supplied[UPDATE], UPDATE, required=(*required, 'restaurantIndex'))
    priced = {ref: row for ref, row in merged.items() if row['priceKnown'] == 'true'}
    if (len(merged) != ROWS or len(priced) != SOURCE_COUNTS['MERGED'] or len(update) != SOURCE_COUNTS['UPDATE']
            or Counter(row['inputFile'] for row in classification.values()) != SOURCE_COUNTS):
        raise ValueError('Classification or source row counts differ from the supplied snapshot')
    indexes = {ref: str(number) for number, ref in enumerate(merged, 1)}
    return classification, {'MERGED': priced, 'UPDATE': update}, indexes


def cross_check(row, sources, merged_indexes):
    ref, group = row['restaurantId'], row['inputFile']
    original = sources[group].get(ref)
    if original is None:
        return ['restaurantId missing from source']
    mismatches = []
    for field, source_field in (('minRM', 'minPriceRM'), ('maxRM', 'maxPriceRM'), ('originalSource', 'priceSource')):
        expected = original[source_field]
        if field == 'originalSource':
            expected = expected.replace('|', '%7C')
        if row[field] != expected:
            mismatches.append(f'{field}: classification={row[field]!r}, source={expected!r}')
    if group == 'UPDATE' and original['restaurantIndex'] != merged_indexes.get(ref):
        mismatches.append(f"restaurantIndex: update={original['restaurantIndex']!r}, "
                          f"merged={merged_indexes.get(ref)!r}")
    return mismatches


def price_values(row, flags):
    low, high = row['minRM'], row['maxRM']
    if (not all(re.fullmatch(r'[0-9]+(?:\.[0-9]+)?', value) for value in (low, high))
            or Decimal(low) > Decimal(high)):
        raise ValueError(f"{row['restaurantId']}: invalid price range")
    checked_at = row['researchCheckedAt']
    if date.fromisoformat(checked_at).isoformat() != checked_at:
        raise ValueError(f"{row['restaurantId']}: invalid research date")
    basis = BASIS[row['recommendedUse']]
    if basis == 'REF_SPEND_PER_PERSON' and 'LIKELY_SITE_BRACKET' in flags:
        basis = 'REF_DIRECTORY_BRACKET'
    return 'true', low, high, basis, escape(row['originalSource'].replace('%7C', '|')), checked_at


def overlay(supplied, report):
    baseline = restaurant_table(supplied[BASE], BASE)
    geo = restaurant_table(supplied[GEO], GEO)
    # Check the entire geo table before joining any price record.
    geo_diff = column_diff(baseline, geo, {'zoneId'}, 'Geo vs baseline')
    header, fields, geo_rows = geo
    idx = {name: position for position, name in enumerate(fields)}
    if any(row[idx['priceBandIds']] != b'PX' for row in geo_rows):
        raise ValueError('priceBandIds must remain PX for every restaurant')
    classification, sources, merged_indexes = source_tables(supplied)
    target_rows = {row[idx['restaurantId']].decode('utf-8'): row.copy() for row in geo_rows}
    by_basis, by_class, held_by_class, held_counts = Counter(), Counter(), Counter(), Counter()
    held, mismatches = {}, {}
    for ref, record in classification.items():
        target = target_rows.get(ref)
        if target is None:
            raise ValueError(f'{ref}: classified restaurant missing from approved geography')
        if target[idx['priceKnown']] != b'false' or any(target[idx[field]] for field in PRICE_FIELDS[1:]):
            raise ValueError(f'{ref}: baseline already carries price data or is not marked priceKnown=false')
        use, eligible = record['recommendedUse'], record['bandEligible']
        if use not in BASIS and use != 'HOLD_DO_NOT_DISPLAY':
            raise ValueError(f'{ref}: unexpected recommendedUse {use!r}')
        if eligible not in {'true', 'false'}:
            raise ValueError(f'{ref}: invalid bandEligible value')
        flags = set(record['flags'].split(';'))
        reasons = []
        if use == 'HOLD_DO_NOT_DISPLAY':
            reasons.append(use)
        if 'NO_URL' in flags:
            reasons.append('NO_URL')
        if record['branchApplicability'] == 'OTHER_BRANCH':
            reasons.append('OTHER_BRANCH')
        if eligible == 'true':
            reasons.append('BAND_ELIGIBLE')
        differences = cross_check(record, sources, merged_indexes)
        if differences:
            reasons.append('CROSS_CHECK_MISMATCH')
            mismatches[ref] = (record['inputFile'], differences)
        if reasons:
            held_counts.update(reasons)
            held_by_class[record['sourceClass']] += 1
            held[ref] = reasons
            continue
        values = price_values(record, flags)
        for field, value in zip(PRICE_FIELDS, values):
            target[idx[field]] = value.encode('utf-8')
        by_basis[values[3]] += 1
        by_class[record['sourceClass']] += 1

    candidate = b''.join(header + [b'|'.join(row) for row in target_rows.values()])
    actual = restaurant_table(candidate, 'restaurants_candidate.txt')
    vs_geo = column_diff(geo, actual, set(PRICE_FIELDS), 'Overlay vs geo')
    vs_baseline = column_diff(baseline, actual, {'zoneId', *PRICE_FIELDS}, 'Overlay vs baseline')
    if vs_geo['priceKnown'] != sum(by_basis.values()) or vs_baseline['zoneId'] != geo_diff['zoneId']:
        raise ValueError('Overlay price totals or geo zone assignments changed')
    report.extend([
        f'Restaurants: {ROWS}', f'Classified: {len(classification)}', f'Priced: {sum(by_basis.values())}',
        f'Held: {len(held)}', f'Without classification: {ROWS - len(classification)}',
        f'Cross-check: {len(classification) - len(mismatches)} matched, {len(mismatches)} mismatched',
        RESEARCH_DATE_NOTE, '', 'Priced by priceBasis:',
        *(f'  {key}: {by_basis[key]}' for key in sorted((*BASIS.values(), 'REF_DIRECTORY_BRACKET'))),
        'By sourceClass (total / priced / held):',
        *(f'  {key}: {by_class[key] + held_by_class[key]} / {by_class[key]} / {held_by_class[key]}'
          for key in sorted(set(by_class) | set(held_by_class))),
        'Held by reason (a row can have several reasons):',
        *(f'  {key}: {held_counts[key]}' for key in
          ('HOLD_DO_NOT_DISPLAY', 'NO_URL', 'OTHER_BRANCH', 'BAND_ELIGIBLE', 'CROSS_CHECK_MISMATCH')),
        'Held rows (restaurantId | reasons):',
        *(f'  {ref} | {", ".join(reasons)}' for ref, reasons in sorted(held.items())),
        'Cross-check mismatches:',
        *(f'  {ref} | {group} | {", ".join(details)}' for ref, (group, details) in sorted(mismatches.items())),
        *([] if mismatches else ['  None']),
        'Column differences (rows changed vs baseline / vs approved geo):',
        *(f'  {field}: {vs_baseline[field]} / {vs_geo[field]}' for field in DIFF_FIELDS),
        '  Every other column: 0 / 0',
    ])
    return candidate


def local_inputs(root, work, geo_dir):
    parent = root.parent
    source_paths = {
        BASE: root / 'data' / BASE,
        GEO: geo_dir / GEO,
        RECEIPT: work / RECEIPT,
        GEO_SUMS: geo_dir / 'SHA256SUMS',
        CLASSIFICATION: parent / 'Claude outputs/2026-12-02_teamlead_integration' / CLASSIFICATION,
        MERGED: parent / MERGED,
        UPDATE: parent / UPDATE,
    }
    return {name: path.read_bytes() for name, path in source_paths.items()}


def publish(work, target, supplied, bundle):
    archive = work / 'inputs'
    archived = dict(supplied, SHA256SUMS=checksum_lines({n: sha256(b) for n, b in supplied.items()}).encode())
    if archive.resolve() != archive:
        raise ValueError('Input archive escapes the work area')
    if archive.exists():
        for name, body in archived.items():
            copy = archive / name
            if copy.resolve() != copy or not copy.is_file() or copy.read_bytes() != body:
                raise ValueError(f'Existing input archive differs or is incomplete: {name}')
    # Prepare both directories before publishing either. A bundle is advertised only after validation.
    with TemporaryDirectory(prefix='.price-build-', dir=work) as folder:
        temp = Path(folder)
        if not archive.exists():
            for name, body in archived.items():
                atomic(temp / 'inputs' / name, body)
        for name, body in bundle.items():
            atomic(temp / 'price' / name, body)
        target.parent.mkdir(parents=True, exist_ok=True)
        safe_output(target)
        if (temp / 'inputs').exists():
            if archive.exists():
                raise ValueError('Input archive appeared while preparing the overlay')
            (temp / 'inputs').rename(archive)
        (temp / 'price').rename(target)


def run(work=WORK, root=ROOT, out_dir=None):
    work = guard(work)
    before = data_hashes(root)
    master = 'data/restaurants.txt'
    print('restaurants.txt SHA-256 before:', before.get(master), flush=True)
    report = ['Price reference overlay | staging only']
    result = 1
    try:
        if len(before) != DATA_FILES or before.get(master) != PINNED[BASE]:
            raise ValueError(f'Expected {DATA_FILES} protected data files and the approved restaurants.txt SHA-256')
        staging = work / 'staging'
        if staging.resolve() != staging:
            raise ValueError('Staging directory escapes the work area')
        requested = Path(out_dir) if out_dir is not None else staging / 'price'
        if requested.is_symlink():
            raise ValueError('Output must be a fresh directory, without a symlink')
        target = safe_output(requested)
        if target.parent != staging or target.name == 'geo':
            raise ValueError('Output must be a fresh directory under this run’s staging directory')
        geo_dir = staging / 'geo'
        if geo_dir.resolve() != geo_dir:
            raise ValueError('Geography directory escapes the work area')
        supplied = local_inputs(root, work, geo_dir)
        hashes = {name: sha256(body) for name, body in supplied.items()}
        report.extend(['Input SHA-256:', checksum_lines(hashes).rstrip('\n')])
        for name, expected in PINNED.items():
            if hashes[name] != expected:
                raise ValueError(f'Input SHA-256 mismatch: {name}')
        token = verify_geo(geo_dir, supplied)
        report.append(f'Owner geo confirmation token: {token}')
        candidate = overlay(supplied, report)
        if data_hashes(root) != before:
            raise ValueError('Protected data changed during validation')
        report.extend([f'Protected data verified: {len(before)} paths and hashes',
                       'Input byte copies and SHA256SUMS: inputs/', 'Result: STAGED'])
        bundle = {'restaurants_candidate.txt': candidate, 'overlay_report.txt': ('\n'.join(report) + '\n').encode()}
        bundle['SHA256SUMS'] = checksum_lines({name: sha256(body) for name, body in bundle.items()}).encode()
        publish(work, target, supplied, bundle)
        print(f'Staged: {target}', flush=True)
        result = 0
    except (OSError, ValueError, KeyError, TypeError, AttributeError) as error:
        report.append(f'BLOCKED: {error}')
        print(report[-1], file=sys.stderr, flush=True)
    finally:
        after = data_hashes(root)
        print('restaurants.txt SHA-256 after:', after.get(master), flush=True)
        print(f'Data files before={len(before)} after={len(after)} unchanged={before == after}', flush=True)
        if before != after:
            report.append('BLOCKED: Protected data SHA-256 map changed')
            result = 1
        if result:
            report.append(f'Protected data before={len(before)} after={len(after)} unchanged={before == after}')
            failure = work / 'price_overlay_failure.txt'
            if failure.resolve() != failure:
                raise ValueError('Failure report escapes the work area')
            atomic(failure, ('\n'.join(report) + '\n').encode())
            print(f'Failure report: {failure}', file=sys.stderr)
    return result


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--out-dir', type=Path, help='Fresh bundle directory under this checkpoint’s staging directory')
    sys.exit(run(out_dir=parser.parse_args().out_dir))

