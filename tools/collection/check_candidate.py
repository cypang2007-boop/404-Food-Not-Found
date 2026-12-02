"""Check draft structure and review-flag coverage; never verify or import a row."""
import argparse
import csv
import hashlib
from pathlib import Path
import re
import shutil
import tempfile
from portion_proposals import parse_note

from automation_common import ROOT, WORK
from build_extraction_pack import FLAGS, outside_data, page_files, selected_capture, source_ref
from validate_working_sheet import FIELDS, validate

ALLOWED_FLAGS = {'NONE', 'PRICE_UNCLEAR', 'PORTION_PROPOSED', 'SHARING_SUSPECTED',
                 'POSSIBLE_PROMO', 'TAKEAWAY_PRICE_SUSPECTED', 'INJECTION_SUSPECTED',
                 'CHARGES_UNKNOWN'}


def read_csv(path, fields):
    with Path(path).open(newline='', encoding='utf-8-sig') as source:
        reader = csv.DictReader(source)
        if reader.fieldnames != fields:
            raise ValueError(f'{path.name}: header must be {",".join(fields)}')
        result = []
        for row in reader:
            if None in row or None in row.values():
                raise ValueError(f'{path.name}: wrong column count at line {reader.line_num}')
            result.append({key: value.strip() for key, value in row.items()})
        return result


def check_candidate(rid, work=None, restaurants=None):
    """Run the same draft validator against pack photos and check the AI contract."""
    folder = outside_data(Path(work or WORK) / rid)
    pack = folder / 'pack'
    capture = selected_capture(pack / 'capture.json', rid)
    pages = page_files(capture)
    sheet = folder / 'candidate.csv'
    rows = read_csv(sheet, FIELDS)
    flags = read_csv(folder / 'flags.csv', list(FLAGS))
    errors = []
    names = {entry['name'] for entry in pages}
    # The normal validator deliberately retains the original raw/<id>/menu layout.
    # Adapt pack pages in a temporary directory rather than weakening that check.
    with tempfile.TemporaryDirectory(prefix='candidate-check-') as directory:
        raw = Path(directory)
        menu = raw / rid / 'menu'
        menu.mkdir(parents=True)
        for entry in pages:
            path = (pack / entry['name']).resolve()
            if not path.is_relative_to(pack.resolve()) or not path.is_file():
                errors.append('Missing or unsafe pack page: ' + entry['name'])
                continue
            if hashlib.sha256(path.read_bytes()).hexdigest() != entry['sha256']:
                errors.append('Pack page SHA-256 mismatch: ' + entry['name'])
                continue
            shutil.copyfile(path, menu / entry['name'])
        errors.extend(validate(sheet, restaurants or ROOT / 'data/restaurants.txt', raw, draft=True))

    item_ids = {row['itemId'] for row in rows}
    by_item = {}
    for flag in flags:
        ref, kind, note = (flag[key] for key in FLAGS)
        if kind not in ALLOWED_FLAGS or not note:
            errors.append(f'flags: {ref}: unknown flag or blank note')
        if ref in item_ids:
            by_item.setdefault(ref, []).append(kind)
        elif ref != 'PACK':
            parts = ref.split(':', 2)
            if len(parts) != 3 or parts[0] != 'PAGE' or parts[1] not in names or not parts[2]:
                errors.append(f'flags: unknown rowRef {ref}')
        if ref not in item_ids and kind == 'NONE':
            errors.append('NONE is only allowed for a candidate itemId')
        if kind == 'PORTION_PROPOSED':
            try:
                proposal = parse_note(note)
                row = next((row for row in rows if row['itemId'] == ref), None)
                if row is None or row['mealType'] != 'MAIN' or proposal['evidencePage'] != row['sourcePhoto']:
                    raise ValueError('PORTION_PROPOSED must refer to the MAIN row and its capture page')
            except ValueError as error:
                errors.append(f'{ref}: {error}')

    for row in rows:
        ref = row['itemId']
        kinds = by_item.get(ref, [])
        def error(message):
            errors.append(f'{ref}: {message}')
        if not kinds:
            error('needs a flags entry or explicit NONE (none needed)')
        if 'NONE' in kinds and len(kinds) != 1:
            error('NONE cannot coexist with other flags or duplicate NONE')
        if row['restaurantId'] != rid:
            error('restaurantId must match requested pack')
        if row['verifiedBy'] or row['verifiedDate']:
            error('candidate verification helpers must both be blank')
        if not re.fullmatch(re.escape(rid) + r'-D\d{3,}', row['dishId']):
            error('dishId must use <restaurantId>-D001...')
        if row['sourcePhoto'] not in names:
            error('sourcePhoto must be a captured pack page')
        elif row['sourceRef'] != source_ref(rid, capture, row['sourcePhoto']):
            error('sourceRef must point to the original capture page, not the AI')
        if row['portionEvidence'] not in {'LABELLED_ON_MENU', 'SEEN_IN_PHOTO', 'NONE'}:
            error('AI candidate evidence must be LABELLED_ON_MENU, SEEN_IN_PHOTO or NONE')
        if row['portionClass'] == 'UNKNOWN' and row['portionEvidence'] != 'NONE':
            error('UNKNOWN portion must use NONE evidence')
        if row['portionClass'] != 'UNKNOWN' and row['portionEvidence'] == 'NONE':
            error('a serving claim needs source evidence; otherwise use UNKNOWN/NONE')
        if 'PORTION_PROPOSED' in kinds and (row['portionClass'], row['portionEvidence']) != ('UNKNOWN', 'NONE'):
            error('PORTION_PROPOSED must remain UNKNOWN/NONE pending human review')
        if kinds.count('PORTION_PROPOSED') > 1:
            error('Use one PORTION_PROPOSED per candidate item')
        if row['isPromo'].lower() in {'y', 'true'} and 'POSSIBLE_PROMO' not in kinds:
            error('promo needs POSSIBLE_PROMO flag')
        if '++' in row['variantLabel'] + row['scopeNote'] and 'CHARGES_UNKNOWN' not in kinds:
            error('++ needs CHARGES_UNKNOWN flag; never assume percentages')
    summary = dict(rows=len(rows), flagged_rows=sum(any(flag != 'NONE' for flag in by_item.get(
        row['itemId'], [])) for row in rows), side_rows=sum(row['mealType'] == 'SIDE' for row in rows),
        unknown_portion_rows=sum(row['portionClass'] == 'UNKNOWN' for row in rows))
    return errors, summary


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('restaurantId')
    parser.add_argument('--work', type=Path, default=WORK)
    parser.add_argument('--restaurants', type=Path, default=ROOT / 'data/restaurants.txt')
    args = parser.parse_args()
    try:
        errors, summary = check_candidate(args.restaurantId, args.work, args.restaurants)
    except (OSError, ValueError, KeyError, TypeError, csv.Error) as exc:
        print(f'Candidate check failed: {exc}')
        return 1
    print('Rows: {rows}; flagged rows: {flagged_rows}; SIDE rows: {side_rows}; '
          'UNKNOWN-portion rows: {unknown_portion_rows}'.format(**summary))
    for error in errors:
        print(error)
    print(f'{len(errors)} error(s). ' + ('Candidate failed.' if errors else
          'Draft valid; human verification required before import.'))
    return 1 if errors else 0


if __name__ == '__main__':
    raise SystemExit(main())
