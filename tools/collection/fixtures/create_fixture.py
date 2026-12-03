"""Generate fictional collection evidence in a caller-supplied temporary folder."""
import csv
from pathlib import Path
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from PIL import Image
from import_working_sheet import (FIELDS, PROFILE, ASSET_INFO, BRANCH, PHOTO, run_import)
from prepare_photos import prepare

IDS = ['T91001', 'T91002', 'T91003', 'T91004', 'T91005', 'T91006']


def write_csv(path, header, rows):
    with Path(path).open('w', newline='', encoding='utf-8') as destination:
        writer = csv.DictWriter(destination, header)
        writer.writeheader()
        writer.writerows(rows)


def create_fixture(root):
    root = Path(root)
    inputs = root / 'inputs'
    inputs.mkdir(parents=True)
    restaurants = inputs / 'restaurants.txt'
    restaurants.write_text('#schema=restaurants.v2|source=synthetic\nrestaurantId|name\n'
                           + ''.join(f'{rid}|Fictional {rid}\n' for rid in IDS), encoding='utf-8')
    raw = root / 'raw'
    for rid in IDS[:3]:
        path = raw / rid / 'menu/01.jpg'
        path.parent.mkdir(parents=True)
        Image.new('RGB', (200, 100), 'white').save(path)
    front = raw / IDS[0] / 'storefront/01.jpg'
    front.parent.mkdir()
    Image.new('RGB', (200, 100), 'gray').save(front)
    prepare(raw, root / 'media')
    items = []
    def item(rid, suffix, dish, variant, portion, price, meal='MAIN', serves='', scope='OUTLET'):
        row = dict.fromkeys(FIELDS, '')
        row.update(itemId=f'{rid}-I{suffix}', restaurantId=rid, dishId=f'{rid}-D{dish}',
                   dishName='Synthetic dish | ; \\ example', mealType=meal, variantLabel=variant,
                   portionClass=portion, portionEvidence='LABELLED_ON_MENU', servesPeople=serves,
                   priceSen=str(price), isPromo='N', scope=scope, sourceType='IN_PERSON_MENU',
                   sourceRef='Synthetic menu photo', menuAssetId=f'{rid}-MENU-01',
                   checkedAt='2026-12-01', checkedBy='Synthetic checker', verifiedBy='Synthetic verifier',
                   verifiedDate='2026-12-01', sourcePhoto='01.jpg')
        items.append(row)
    item(IDS[0], '001', '001', 'Small', 'SNACK_SIZE', 500)
    item(IDS[0], '002', '001', 'Single', 'STANDARD_SINGLE', 900)
    item(IDS[0], '003', '001', 'Sharing', 'SHARING', 2000)
    item(IDS[0], '004', '002', 'Rice side', 'STANDARD_SINGLE', 200, meal='SIDE')
    item(IDS[1], '001', '001', '4 pax', 'SHARING', 8000, serves='4')
    item(IDS[2], '001', '001', 'Single', 'STANDARD_SINGLE', 1000, scope='BRAND')
    sheet = inputs / 'menu.csv'
    write_csv(sheet, FIELDS, items)
    profiles = []
    for rid in IDS[:3]:
        profiles.append(dict(zip(PROFILE, [rid, 'COMPLETE_MENU', 'UNKNOWN', '', '++', '',
                        'Synthetic footer ++ (no rates)', '2026-12-01', 'Synthetic checker', ''])))
    # One expanded outlet has an explicit branch profile; the other gets PARTIAL/UNKNOWN.
    profiles.append(dict(zip(PROFILE, [IDS[4], 'COMPLETE_MENU', 'EXCLUDED', '10', 'INCLUDED', '',
                    'Synthetic verified branch footer', '2026-12-01', 'Synthetic checker', ''])))
    write_csv(inputs / 'profiles.csv', PROFILE, profiles)
    asset_rows = [dict(zip(ASSET_INFO, [rid, 'v1', 'TEAM_TAKEN_WITH_PERMISSION', 'HOSTED_MEDIA',
                  'COMPLETE', 'OUTLET', 'IN_PERSON_MENU', '', '2026-12-01', 'Synthetic checker']))
                  for rid in IDS[:3]]
    write_csv(inputs / 'assets.csv', ASSET_INFO, asset_rows)
    branch_rows = [dict(zip(BRANCH, [f'{IDS[2]}-MENU-01', rid, 'BRAND',
                   'Synthetic staff confirmation', 'Synthetic verifier', '2026-12-01']))
                   for rid in IDS[3:5]]
    # T91006 is known but unverified/unlisted: no applicability row and no imported rows.
    write_csv(inputs / 'branches.csv', BRANCH, branch_rows)
    photo_rows = [dict(zip(PHOTO, ['T91001-F01', IDS[0], f'{IDS[0]}/storefront/{IDS[0]}_front_01.jpg',
                  'Synthetic photographer', 'TEAM_TAKEN_WITH_PERMISSION', '2026-12-01',
                  'true', 'true', 'Synthetic checker', 'Synthetic privacy review']))]
    write_csv(inputs / 'storefront.csv', PHOTO, photo_rows)
    return dict(sheet=sheet, restaurants=restaurants, raw=raw, profiles=inputs / 'profiles.csv',
                assets=inputs / 'assets.csv', branches=inputs / 'branches.csv',
                manifest=root / 'media/manifest.csv', storefront=inputs / 'storefront.csv')


if __name__ == '__main__':
    fixture_root = Path(sys.argv[1])
    ok, report = run_import(**create_fixture(fixture_root), out_dir=fixture_root / 'imported')
    print(report, end='')
    raise SystemExit(0 if ok else 1)
