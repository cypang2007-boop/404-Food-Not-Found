"""Development-only validation; reads evidence and never writes production data."""
import argparse
import csv
from datetime import date
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[2]
FIELDS = ('itemId,restaurantId,dishId,dishName,dishType,mealType,variantLabel,'
          'portionClass,portionEvidence,servesPeople,priceSen,isPromo,promoUntil,'
          'scope,scopeNote,sourceType,sourceRef,menuAssetId,checkedAt,checkedBy,'
          'verifiedBy,verifiedDate,sourcePhoto').split(',')
MEALS = {'MAIN', 'LIGHT', 'SNACK', 'DESSERT', 'DRINK', 'SIDE'}
PORTIONS = {'STANDARD_SINGLE', 'SNACK_SIZE', 'CHILD_SIZE', 'SHARING', 'UNKNOWN'}
EVIDENCE = {'LABELLED_ON_MENU', 'STAFF_CONFIRMED', 'SEEN_IN_PHOTO',
            'CONVENTIONAL_SINGLE_SERVE', 'NONE'}


def validate(sheet, restaurants, raw, draft=False):
    """Return per-row errors. A human must still check evidence truthfulness."""
    with Path(restaurants).open(encoding='utf-8-sig') as source:
        records = csv.DictReader((line for line in source if not line.startswith('#')),
                                 delimiter='|')
        if not records.fieldnames or 'restaurantId' not in records.fieldnames:
            raise ValueError('restaurants file has no restaurantId header')
        known = {row['restaurantId'] for row in records}
    errors, seen, item_ids = [], set(), set()
    with Path(sheet).open(newline='', encoding='utf-8-sig') as source:
        reader = csv.DictReader(source)
        if reader.fieldnames != FIELDS:
            return ['row 1: header must exactly match menu_working_sheet.csv']
        for row in reader:
            number = reader.line_num
            def error(message):
                errors.append(f'row {number}: {message}')
            if None in row or None in row.values():
                error('wrong column count')
                continue
            row = {key: value.strip() for key, value in row.items()}
            rid = row['restaurantId']
            if rid not in known:
                error('restaurantId does not exist in restaurants.txt')
            for field in ('itemId', 'dishId', 'dishName', 'sourceType', 'sourceRef',
                          'checkedAt', 'checkedBy', 'verifiedBy', 'verifiedDate'):
                if draft and field in {'verifiedBy', 'verifiedDate'}:
                    continue
                if not row[field]:
                    error(f'{field} must not be blank')
            for field in ('checkedAt', 'verifiedDate'):
                if draft and field == 'verifiedDate' and not row[field]:
                    continue
                try:
                    date.fromisoformat(row[field])
                    if not re.fullmatch(r'\d{4}-\d{2}-\d{2}', row[field]):
                        raise ValueError()
                except ValueError:
                    error(f'{field} must be a valid YYYY-MM-DD date')
            if not re.fullmatch(r'[0-9]+', row['priceSen']) or not 0 < int(row['priceSen']) <= 200000:
                error('priceSen must be integer sen in 1..200000 (RM15.50 = 1550)')
            for field, allowed in (('mealType', MEALS), ('portionClass', PORTIONS),
                                   ('portionEvidence', EVIDENCE),
                                   ('scope', {'OUTLET', 'BRAND', 'BRANCH_LIST'})):
                if row[field] not in allowed:
                    error(f'{field} must be one of {", ".join(sorted(allowed))}')
            if row['isPromo'].lower() not in {'y', 'n', 'true', 'false'}:
                error('isPromo must be Y/N or true/false')
            if row['dishType']:
                error('dishType must stay blank until an R3 vocabulary is approved')
            if row['servesPeople']:
                if row['portionEvidence'] not in {'LABELLED_ON_MENU', 'STAFF_CONFIRMED'}:
                    error('servesPeople requires LABELLED_ON_MENU or STAFF_CONFIRMED evidence')
                if not (row['variantLabel'] or row['scopeNote']):
                    error('servesPeople requires exact source wording in variantLabel or scopeNote')
            photo = row['sourcePhoto']
            base = (Path(raw) / rid / 'menu').resolve()
            target = (base / photo).resolve()
            if (not photo or '/' in photo or '\\' in photo or ':' in photo
                    or target.parent != base or not target.is_file()
                    or not base.is_relative_to(Path(raw).resolve())):
                error('sourcePhoto must name an existing file under raw/<restaurantId>/menu/')
            key = (rid, row['dishId'], row['variantLabel'])
            if key in seen:
                error('duplicate dishId + variantLabel for this restaurant')
            seen.add(key)
            if row['itemId'] in item_ids:
                error('duplicate itemId')
            item_ids.add(row['itemId'])
    return errors


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('sheet', type=Path)
    parser.add_argument('--restaurants', type=Path, default=ROOT / 'data/restaurants.txt')
    parser.add_argument('--raw', type=Path, default=ROOT / 'raw')
    parser.add_argument('--draft', action='store_true',
                        help='Allow blank verification helpers; does not authorize import')
    args = parser.parse_args()
    try:
        errors = validate(args.sheet, args.restaurants, args.raw, draft=args.draft)
    except (OSError, ValueError, csv.Error) as exc:
        errors = [str(exc)]
    for error in errors:
        print(error)
    print(f'{len(errors)} error(s). ' + ('Validation failed.' if errors else 'Sheet is valid.'))
    return 1 if errors else 0


if __name__ == '__main__':
    raise SystemExit(main())
