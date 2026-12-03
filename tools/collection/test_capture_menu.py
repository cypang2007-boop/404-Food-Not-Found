import hashlib
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from capture_menu import capture, register_local
from PIL import Image


class FakeFetch:
    def __init__(self, disallow=False):
        self.calls = []
        self.disallow = disallow

    def get(self, url):
        self.calls.append(url)
        if url.endswith('/robots.txt'):
            return 200, 'text/plain', (b'User-agent: *\nDisallow: /menu' if self.disallow
                                       else b'User-agent: *\nAllow: /')
        return 200, 'text/html', b'<html><body>Sample dine in menu</body></html>'


class CaptureTest(unittest.TestCase):
    def test_capture_provenance_and_immutable_rerun(self):
        with TemporaryDirectory() as temp:
            raw = Path(temp)
            row = dict(restaurantId='T90001', sourceUrl='https://example.com/',
                       menuUrl='https://example.com/menu', automationStatus='AUTO_OK',
                       menuKind='DINE_IN', branchApplicability='OUTLET_CONFIRMED')
            fetch = FakeFetch()
            self.assertEqual('CAPTURED', capture(row, raw, fetch=fetch)[0])
            root = raw / 'T90001'
            manifest = json.loads((root / 'capture.json').read_text())['captures'][-1]
            self.assertEqual('DINE_IN', manifest['menuKind'])
            for file in manifest['files']:
                self.assertEqual(file['sha256'], hashlib.sha256((root / manifest['folder'] / file['name']).read_bytes()).hexdigest())
            original = (root / 'capture.json').read_bytes()
            self.assertEqual('CAPTURED', capture(row, raw, fetch=fetch)[0])
            self.assertEqual(original, (root / 'capture.json').read_bytes())
            self.assertFalse((root / 'menu/capture_002').exists())

    def test_owner_photo_requires_confirmed_dine_in_and_carries_evidence_date(self):
        with TemporaryDirectory() as temp:
            root = Path(temp)
            photos = root / 'photos'
            photos.mkdir()
            Image.new('RGB', (600, 400), 'white').save(photos / 'menu.png')
            args = (photos, 'T90001', 'https://in-person.invalid/T90001', 'DINE_IN', root / 'captured')
            with self.assertRaises(ValueError):
                register_local(*args, owner_photo=True, evidence_date='2026-01-15')
            with self.assertRaises(ValueError):
                register_local(*args, 'OUTLET_CONFIRMED', owner_photo=True, evidence_date='20260115')
            status, _ = register_local(*args, 'OUTLET_CONFIRMED', owner_photo=True, evidence_date='2026-01-15')
            self.assertEqual('CAPTURED', status)
            manifest = json.loads((root / 'captured/T90001/capture.json').read_bytes())['captures'][-1]
            self.assertEqual('2026-01-15', manifest['evidenceDate'])
            self.assertEqual('OWNER_PHOTO', manifest['captureMethod'])
            self.assertEqual('IN_PERSON', manifest['sourceClass'])
            self.assertEqual('OUTLET_CONFIRMED', manifest['branchApplicability'])

    def test_robots_and_takeaway_skip(self):
        with TemporaryDirectory() as temp:
            row = dict(restaurantId='T90001', sourceUrl='https://example.com/',
                       menuUrl='https://example.com/menu', automationStatus='AUTO_OK',
                       menuKind='DINE_IN', branchApplicability='OUTLET_CONFIRMED')
            fetch = FakeFetch(True)
            self.assertEqual('BLOCKED', capture(row, temp, fetch=fetch)[0])
            self.assertEqual(1, len(fetch.calls))
            row['menuKind'] = 'TAKEAWAY'
            self.assertEqual('SKIPPED', capture(row, temp, fetch=fetch)[0])
            self.assertEqual(1, len(fetch.calls))
