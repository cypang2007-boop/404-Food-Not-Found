"""Synthetic examples live in temporary folders, never data/."""
import csv
import hashlib
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

from PIL import Image
from prepare_photos import prepare
from validate_working_sheet import FIELDS, ROOT, validate


class CollectionToolsTest(unittest.TestCase):
    def test_one_good_and_three_bad_rows(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            restaurants = root / 'restaurants.txt'
            restaurants.write_text('#schema=restaurants.v2\nrestaurantId|name\nT90001|Synthetic\n',
                                   encoding='utf-8')
            menu = root / 'raw/T90001/menu'
            menu.mkdir(parents=True)
            (menu / '01.jpg').write_bytes(b'synthetic photo placeholder')
            good = dict.fromkeys(FIELDS, '')
            good.update(itemId='I1', restaurantId='T90001', dishId='T90001-D001',
                        dishName='Synthetic side', mealType='SIDE', portionClass='STANDARD_SINGLE',
                        portionEvidence='LABELLED_ON_MENU', priceSen='500', isPromo='N',
                        scope='OUTLET', sourceType='IN_PERSON_MENU', sourceRef='01.jpg',
                        checkedAt='2026-12-01', checkedBy='Tester', verifiedBy='Tester',
                        verifiedDate='2026-12-01', sourcePhoto='01.jpg')
            sheet = root / 'sheet.csv'
            def write(rows):
                with sheet.open('w', newline='', encoding='utf-8') as output:
                    writer = csv.DictWriter(output, FIELDS)
                    writer.writeheader()
                    writer.writerows(rows)
            write([good])
            self.assertEqual([], validate(sheet, restaurants, root / 'raw'))
            bad1 = dict(good, itemId='I2', dishId='D2', restaurantId='MISSING', priceSen='5.00')
            bad2 = dict(good, itemId='I3', dishId='D3', mealType='INVALID', portionClass='INVALID',
                        portionEvidence='NONE', servesPeople='4', verifiedBy='', verifiedDate='',
                        sourcePhoto='missing.jpg')
            bad3 = dict(good, itemId='I4')  # Duplicate dish + variant, even with a new item ID.
            write([good, bad1, bad2, bad3])
            errors = validate(sheet, restaurants, root / 'raw')
            self.assertEqual({'row 3', 'row 4', 'row 5'}, {e.split(':')[0] for e in errors})
            for expected in ('priceSen', 'mealType', 'portionClass', 'servesPeople',
                             'verifiedBy', 'verifiedDate', 'sourcePhoto', 'duplicate'):
                self.assertTrue(any(expected in error for error in errors), expected)
            result = subprocess.run(
                [sys.executable, str(ROOT / 'tools/collection/validate_working_sheet.py'),
                 str(sheet), '--restaurants', str(restaurants), '--raw', str(root / 'raw')],
                capture_output=True, text=True)
            self.assertEqual(1, result.returncode)
            self.assertIn('row 5: duplicate', result.stdout)
            with (ROOT / 'docs/collection/templates/menu_working_sheet.csv').open() as template:
                self.assertEqual(FIELDS, next(csv.reader(template)))

    def test_photo_copies_strip_metadata_preserve_originals_and_refuse_overwrite(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            raw, output = root / 'raw', root / 'media_staging'
            hashes = {}
            for kind in ('menu', 'storefront'):
                original = raw / 'T90001' / kind / '01.jpg'
                original.parent.mkdir(parents=True)
                exif = Image.Exif()
                exif[34853] = {1: 'N', 2: (1.0, 2.0, 3.0)}
                Image.new('RGB', (2400, 1800), 'white').save(original, exif=exif)
                hashes[original] = hashlib.sha256(original.read_bytes()).hexdigest()
            count, before, after = prepare(raw, output)
            self.assertEqual(2, count)
            self.assertGreater(before, after)
            for original, digest in hashes.items():
                self.assertEqual(digest, hashlib.sha256(original.read_bytes()).hexdigest())
            with (output / 'manifest.csv').open() as source:
                rows = list(csv.DictReader(source))
            for row in rows:
                with Image.open(output / row['compressed']) as image:
                    self.assertFalse(image.getexif())
                    self.assertLessEqual(max(image.size), 1600 if row['type'] == 'menu' else 1000)
                    self.assertEqual(image.size, (int(row['width']), int(row['height'])))
            with self.assertRaises(ValueError):
                prepare(raw, output)
            with self.assertRaises(ValueError):
                prepare(raw, raw / 'copies')
            print(f'Synthetic media check: {count} photos, {before} -> {after} bytes')


if __name__ == '__main__':
    unittest.main()
