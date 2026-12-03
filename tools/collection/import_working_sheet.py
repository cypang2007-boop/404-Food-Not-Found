"""Development importer: validate first, write only to a new staging directory."""
import argparse
import csv
from datetime import date
from pathlib import Path
import re

from validate_working_sheet import ROOT, FIELDS, validate

PROFILE = 'restaurantId,priceCompleteness,serviceChargeMode,serviceChargePct,taxMode,taxPct,sourceRef,checkedAt,checkedBy,note'.split(',')
ASSET_INFO = 'restaurantId,menuVersion,permission,displayMode,completeness,branchScope,sourceType,sourceUrl,checkedAt,checkedBy'.split(',')
BRANCH = 'menuRef,restaurantId,scope,applicabilitySource,verifiedBy,verifiedDate'.split(',')
MANIFEST = 'restaurantId,type,original,compressed,width,height,bytes'.split(',')
ASSET = 'assetId,restaurantId,menuVersion,pageIndex,pageTotal,assetType,path,sourceType,sourceUrl,permission,displayMode,completeness,branchScope,checkedAt,checkedBy,note'.split(',')
PHOTO = 'photoId,restaurantId,path,photographer,permission,captureDate,branchVerified,privacyChecked,checkedBy,note'.split(',')
HEADERS = {'price_items': FIELDS[:20], 'price_profile': PROFILE,
           'menu_assets': ASSET, 'storefront_photos': PHOTO}
HOSTING = {'OWNER_PERMISSION', 'TEAM_TAKEN_WITH_PERMISSION', 'LICENSED'}


def read_csv(path, header):
    if path is None:
        return []
    with Path(path).open(newline='', encoding='utf-8-sig') as source:
        reader = csv.DictReader(source)
        if reader.fieldnames != header:
            raise ValueError(f'{Path(path).name}: header must be {",".join(header)}')
        rows = []
        for row in reader:
            if None in row or None in row.values():
                raise ValueError(f'{Path(path).name} row {reader.line_num}: wrong column count')
            rows.append({key: value.strip() for key, value in row.items()})
        return rows


def escape(value):
    return (str(value).replace('\\', '\\\\').replace('|', '\\p').replace(';', '\\s')
            .replace('\n', '\\n').replace('\r', '\\r'))


def safe_output(path):
    path = Path(path).resolve()
    # Resolve symlinks/junctions before checking. Never create inside a dataset tree.
    if ('data' in {part.lower() for part in path.parts}
            or any((parent / 'restaurants.txt').exists() for parent in (path, *path.parents))):
        raise ValueError('out-dir must not be data/, inside data/, or in a tree containing restaurants.txt')
    if path.exists():
        raise ValueError('out-dir already exists; use --force-new-dir with a new path')
    return path


def outside_data(path):
    path = Path(path).resolve()
    if 'data' in {part.lower() for part in path.parts}:
        raise ValueError('only the restaurants argument may read from data/')
    return path


def valid_date(value):
    try:
        return bool(re.fullmatch(r'\d{4}-\d{2}-\d{2}', value)) and bool(date.fromisoformat(value))
    except ValueError:
        return False


def media_file(root, relative):
    if not relative or '..' in relative or relative.startswith(('/', '\\')) or ':' in relative:
        raise ValueError(f'unsafe media path: {relative}')
    path = (root / relative).resolve()
    if not path.is_relative_to(root) or not path.is_file():
        raise ValueError(f'missing or unsafe media file: {relative}')
    return outside_data(path)


def run_import(sheet, restaurants, raw, out_dir, profiles=None, assets=None, branches=None,
               manifest=None, storefront=None):
    out = safe_output(out_dir)
    restaurant_path = Path(restaurants).resolve()
    if ('data' in {part.lower() for part in restaurant_path.parts}
            and restaurant_path != (ROOT / 'data/restaurants.txt').resolve()):
        raise ValueError('only data/restaurants.txt may be read under data/')
    for path in (sheet, raw, profiles, assets, branches, manifest, storefront):
        if path is not None:
            outside_data(path)
    errors = validate(sheet, restaurants, raw)
    notes = []
    tables = {name: [] for name in HEADERS}
    try:
        if errors:
            raise ValueError('working sheet failed validation; no production-format rows written')
        items = read_csv(sheet, FIELDS)
        with Path(restaurants).open(encoding='utf-8-sig') as source:
            known = {row['restaurantId'] for row in csv.DictReader(
                (line for line in source if not line.startswith('#')), delimiter='|')}
        profile_rows = read_csv(profiles, PROFILE)
        asset_rows = read_csv(assets, ASSET_INFO)
        branch_rows = read_csv(branches, BRANCH)
        manifest_rows = read_csv(manifest, MANIFEST)
        photo_rows = read_csv(storefront, PHOTO)
        for label, rows in (('profile', profile_rows), ('asset_info', asset_rows),
                            ('branch', branch_rows), ('manifest', manifest_rows), ('storefront', photo_rows)):
            for index, row in enumerate(rows, 2):
                if row['restaurantId'] not in known:
                    errors.append(f'{label} row {index}: unknown restaurantId')
        media_root = Path(manifest).resolve().parent if manifest else None
        seen_media = set()
        for index, row in enumerate(manifest_rows, 2):
            try:
                if row['type'] not in {'menu', 'storefront'}:
                    raise ValueError('type must be menu or storefront')
                original = Path(row['original'])
                if (original.is_absolute() or '..' in row['original'] or ':' in row['original']
                        or original.parts[:2] != (row['restaurantId'], row['type'])):
                    raise ValueError('original must be <restaurantId>/<type>/<filename>')
                for field in ('width', 'height', 'bytes'):
                    if not row[field].isdigit() or int(row[field]) <= 0:
                        raise ValueError(f'{field} must be positive integer')
                file = media_file(media_root, row['compressed'])
                if file.stat().st_size != int(row['bytes']):
                    raise ValueError('manifest bytes do not match file')
                key = (row['restaurantId'], row['type'], row['original'])
                if key in seen_media:
                    raise ValueError('duplicate manifest original')
                seen_media.add(key)
            except ValueError as exc:
                errors.append(f'manifest row {index}: {exc}')
        seen_assets = set()
        for index, info in enumerate(asset_rows, 2):
            rid = info['restaurantId']
            if rid in seen_assets:
                errors.append(f'asset_info row {index}: duplicate restaurantId (one menu version per batch)')
                continue
            seen_assets.add(rid)
            if (not info['menuVersion'] or info['permission'] not in HOSTING | {'LINK_ONLY'}
                    or info['displayMode'] not in {'HOSTED_MEDIA', 'OFFICIAL_LINK'}
                    or info['completeness'] not in {'COMPLETE', 'PARTIAL', 'UNAVAILABLE'}
                    or not valid_date(info['checkedAt']) or not info['checkedBy']):
                errors.append(f'asset_info row {index}: invalid version, permission, display, completeness or checker')
            pages = sorted((row for row in manifest_rows if row['restaurantId'] == rid
                            and row['type'] == 'menu'), key=lambda row: row['original'])
            if not pages:
                errors.append(f'asset_info row {index}: no menu pages in manifest')
            for page_index, page in enumerate(pages, 1):
                linked = [item for item in items if item['restaurantId'] == rid
                          and item['sourcePhoto'] == Path(page['original']).name]
                ids = {item['menuAssetId'] for item in linked if item['menuAssetId']}
                if len(ids) > 1:
                    errors.append(f'asset_info row {index}: conflicting menuAssetId for one page')
                asset_id = sorted(ids)[0] if ids else f'{rid}-{info["menuVersion"]}-{page_index:02d}'
                for item in linked:
                    item['menuAssetId'] = asset_id
                display = info['displayMode']
                if info['permission'] not in HOSTING:
                    display = 'OFFICIAL_LINK'
                    notes.append(f'{rid}: LINK_ONLY permission; displayMode OFFICIAL_LINK')
                if display == 'OFFICIAL_LINK' and not info['sourceUrl']:
                    errors.append(f'asset_info row {index}: OFFICIAL_LINK requires sourceUrl')
                tables['menu_assets'].append(dict(zip(ASSET, [asset_id, rid, info['menuVersion'],
                    page_index, len(pages), 'IMAGE', page['compressed'], info['sourceType'],
                    info['sourceUrl'], info['permission'], display, info['completeness'],
                    info['branchScope'], info['checkedAt'], info['checkedBy'], ''])))
        expanded = set()
        seen_branches = set()
        for index, branch in enumerate(branch_rows, 2):
            rid, ref = branch['restaurantId'], branch['menuRef']
            key = (rid, ref)
            if (key in seen_branches or branch['scope'] not in {'BRAND', 'BRANCH_LIST'}
                    or not branch['applicabilitySource'] or not branch['verifiedBy']
                    or not valid_date(branch['verifiedDate'])):
                errors.append(f'branch row {index}: duplicate or missing applicability verification')
                continue
            seen_branches.add(key)
            sources = [item for item in items if item['menuAssetId'] == ref]
            if not sources or any(item['scope'] not in {'BRAND', 'BRANCH_LIST'} for item in sources):
                errors.append(f'branch row {index}: menuRef must identify source BRAND/BRANCH_LIST items')
                continue
            for source in sources:
                if source['restaurantId'] == rid:
                    continue
                clone = dict(source)
                source_id = source['restaurantId']
                clone.update(restaurantId=rid, scope=branch['scope'],
                             itemId=rid + '-' + source['itemId'].removeprefix(source_id + '-'),
                             dishId=rid + '-' + source['dishId'].removeprefix(source_id + '-'),
                             scopeNote=source['scopeNote'] + '; applicability: ' + branch['applicabilitySource']
                             + ' verified by ' + branch['verifiedBy'] + ' ' + branch['verifiedDate'])
                tables['price_items'].append(clone)
                expanded.add(rid)
        tables['price_items'] = items + tables['price_items']
        variants, identifiers = set(), set()
        for item in tables['price_items']:
            key = (item['dishId'], item['variantLabel'])  # Java loader checks globally.
            if key in variants or item['itemId'] in identifiers:
                errors.append(f'price_items: duplicate expanded dish/variant or itemId: {item["itemId"]}')
            variants.add(key)
            identifiers.add(item['itemId'])
            if item['mealType'] == 'SIDE':
                notes.append(f'{item["itemId"]}: SIDE kept; not main-meal; excluded from every budget intent')
        explicit = {row['restaurantId'] for row in profile_rows}
        for rid in sorted(expanded - explicit):
            source = next(row for row in tables['price_items'] if row['restaurantId'] == rid)
            profile_rows.append(dict(zip(PROFILE, [rid, 'PARTIAL_MENU', 'UNKNOWN', '', 'UNKNOWN', '',
                source['sourceRef'], source['checkedAt'], source['checkedBy'], 'Verified brand applicability; charges unknown'])))
        seen_profiles = set()
        for index, row in enumerate(profile_rows, 2):
            rid = row['restaurantId']
            if rid in seen_profiles:
                errors.append(f'profile row {index}: duplicate restaurantId')
            seen_profiles.add(rid)
            if (row['priceCompleteness'] not in {'COMPLETE_MENU', 'PARTIAL_MENU'}
                    or not any(item['restaurantId'] == rid for item in tables['price_items'])):
                errors.append(f'profile row {index}: COMPLETE/PARTIAL needs items; RANGE_ONLY needs menus input (unsupported)')
            for mode_field, pct_field in (('serviceChargeMode', 'serviceChargePct'), ('taxMode', 'taxPct')):
                mode, pct = row[mode_field], row[pct_field]
                if mode == '++' and not pct:
                    row[mode_field] = 'UNKNOWN'
                    notes.append(f'{rid}: {mode_field} ++ without percentage -> UNKNOWN')
                    mode = 'UNKNOWN'
                if mode == 'EXCLUDED':
                    if not re.fullmatch(r'\d+', pct) or not 0 < int(pct) <= 2147483647:
                        errors.append(f'profile row {index}: {mode_field} EXCLUDED requires positive integer percentage')
                elif mode not in {'INCLUDED', 'ABSENT_VERIFIED', 'UNKNOWN'} or pct:
                    errors.append(f'profile row {index}: invalid charge mode or percentage must be empty')
            if not row['sourceRef'] or not row['checkedBy'] or not valid_date(row['checkedAt']):
                errors.append(f'profile row {index}: missing source/checker/date')
        tables['price_profile'] = profile_rows
        for index, row in enumerate(photo_rows, 2):
            if (row['permission'] not in HOSTING or row['branchVerified'].lower() != 'true'
                    or row['privacyChecked'].lower() != 'true' or not row['photographer']
                    or not row['checkedBy'] or not valid_date(row['captureDate'])):
                errors.append(f'storefront row {index}: explicit hosting permission, photographer, date, branch/privacy checks required')
            if not any(m['restaurantId'] == row['restaurantId'] and m['type'] == 'storefront'
                       and m['compressed'] == row['path'] for m in manifest_rows):
                errors.append(f'storefront row {index}: path must match storefront manifest entry')
            tables['storefront_photos'].append(row)
        if not storefront and any(row['type'] == 'storefront' for row in manifest_rows):
            notes.append('Storefront manifest photos omitted: no explicit storefront_photos CSV supplied')
    except ValueError as exc:
        errors.append(str(exc))
    # All-or-nothing: a failed batch writes a report only, never partial TXT evidence.
    out.mkdir(parents=True, exist_ok=False)
    lines = ['IMPORT_STATUS=' + ('REJECTED' if errors else 'OK')]
    for name, header in HEADERS.items():
        rows = tables[name] if not errors else []
        lines.append(f'{name}.txt rows_added={len(rows)}')
        if not errors:
            text = f'#schema={name}.v1|source=working_sheet_import\n' + '|'.join(header) + '\n'
            text += ''.join('|'.join(escape(row[field]) for field in header) + '\n' for row in rows)
            (out / f'{name}.txt').write_text(text, encoding='utf-8', newline='\n')
    touched = sorted({row['restaurantId'] for rows in tables.values() for row in rows}) if not errors else []
    lines += ['restaurants_touched=' + ','.join(touched), f'rejections={len(errors)}']
    lines += ['REJECT ' + error for error in errors] + ['NOTE ' + note for note in sorted(set(notes))]
    report = '\n'.join(lines) + '\n'
    (out / 'import_report.txt').write_text(report, encoding='utf-8', newline='\n')
    return not errors, report


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('sheet', type=Path)
    parser.add_argument('--restaurants', type=Path, default=ROOT / 'data/restaurants.txt')
    parser.add_argument('--raw', type=Path, default=ROOT / 'raw')
    parser.add_argument('--out-dir', type=Path, required=True)
    parser.add_argument('--force-new-dir', type=Path, help='redirect to a new path; never overwrites')
    for flag in ('profiles', 'assets', 'branches', 'manifest', 'storefront'):
        parser.add_argument('--' + ('storefront-photos' if flag == 'storefront' else flag), dest=flag, type=Path)
    args = parser.parse_args()
    try:
        safe_output(args.out_dir) if not args.out_dir.exists() else None
        # Even with redirection, a forbidden original destination is never accepted.
        if args.force_new_dir:
            candidate = args.out_dir.resolve()
            if ('data' in {p.lower() for p in candidate.parts}
                    or any((p / 'restaurants.txt').exists() for p in (candidate, *candidate.parents))):
                raise ValueError('forbidden original out-dir')
        ok, report = run_import(args.sheet, args.restaurants, args.raw,
            args.force_new_dir or args.out_dir, args.profiles, args.assets, args.branches,
            args.manifest, args.storefront)
        print(report, end='')
        return 0 if ok else 1
    except (OSError, ValueError, csv.Error) as exc:
        print(f'IMPORT_STATUS=REJECTED\nREJECT {exc}')
        return 1


if __name__ == '__main__':
    raise SystemExit(main())
