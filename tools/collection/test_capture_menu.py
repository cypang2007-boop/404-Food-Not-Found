import hashlib
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from capture_menu import CaptureIssue, PageSession, capture, checked_get, register_local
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


class OriginRobotsTest(unittest.TestCase):
    url = 'https://example.com/menu'

    class Fetch(FakeFetch):
        def __init__(self, response):
            super().__init__()
            self.robots_response = response

        def get(self, url):
            if url.endswith('/robots.txt'):
                self.calls.append(url)
                if isinstance(self.robots_response, OSError):
                    raise self.robots_response
                return self.robots_response
            return super().get(url)

    def check_absent_robots(self, code, mime, body):
        fetch = self.Fetch((code, mime, body))
        session = PageSession({('T90001', 'example.com'): {'reason': ''}}, client=fetch)
        self.assertEqual('NO_ROBOTS', session.read('T90001', self.url)['robotsStatus'])
        self.assertEqual(200, checked_get(fetch, self.url+'/another', session.robots)[0])
        self.assertEqual(['https://example.com/robots.txt', self.url, self.url+'/another'], fetch.calls)

    def test_404_allows_even_an_html_body(self):
        self.check_absent_robots(404, 'text/html', b'<html>Missing</html>')

    def test_410_allows_even_a_non_text_body(self):
        self.check_absent_robots(410, 'application/octet-stream', b'\x00\xff')

    def assert_robots_denied(self, response):
        fetch = self.Fetch(response)
        with self.assertRaisesRegex(CaptureIssue, 'robots.txt unavailable'):
            checked_get(fetch, self.url, {})
        self.assertEqual(['https://example.com/robots.txt'], fetch.calls)

    def test_403_blocks_even_with_an_empty_body(self):
        self.assert_robots_denied((403, 'text/plain', b''))

    def test_500_blocks_even_with_allow_rules(self):
        self.assert_robots_denied((500, 'text/plain', b'User-agent: *\nAllow: /'))

    def test_200_html_is_blocked(self):
        self.assert_robots_denied((200, 'text/html', b'<html>Unavailable</html>'))
        self.assert_robots_denied((200, 'text/plain', b' <html>Unavailable</html>'))

    def test_200_empty_text_rules_are_allowed(self):
        self.assertEqual(200, checked_get(self.Fetch((200, 'text/plain', b'')), self.url, {})[0])

    def test_network_error_blocks_before_fetching_the_page(self):
        fetch = self.Fetch(TimeoutError('robots.txt timed out'))
        with self.assertRaises(TimeoutError):
            checked_get(fetch, self.url, {})
        self.assertEqual(['https://example.com/robots.txt'], fetch.calls)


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
