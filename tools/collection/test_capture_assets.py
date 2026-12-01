"""Offline menu fixtures; no production data and no network requests."""
import csv
import hashlib
import json
from pathlib import Path
import random
import struct
import subprocess
import sys
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch
import zlib

import capture_menu as cm
from automation_common import completed


def png(width=420, height=420):
    def chunk(kind, data):
        return struct.pack('!I', len(data)) + kind + data + struct.pack('!I', zlib.crc32(kind + data))
    pixels = random.Random(7).randbytes(width * height * 3)
    scanlines = b''.join(b'\0' + pixels[n:n+width*3] for n in range(0, len(pixels), width*3))
    return (b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('!2I5B', width, height, 8, 2, 0, 0, 0))
            + chunk(b'IDAT', zlib.compress(scanlines)) + chunk(b'IEND', b''))


IMAGE = png()
ROW = dict(restaurantId='T90001', sourceUrl='https://official.test/',
           menuUrl='https://official.test/menu', automationStatus='AUTO_OK',
           menuKind='DINE_IN', branchApplicability='OUTLET_CONFIRMED')


class Fetch:
    def __init__(self, html, files=None, rules=None):
        self.html, self.files, self.rules = html, files or {}, rules or {}
        self.calls = []
        self.interval = 2

    def get(self, url):
        self.calls.append(url)
        if url.endswith('/robots.txt'):
            return 200, 'text/plain', self.rules.get(url, b'User-agent: *\nAllow: /')
        if url == ROW['menuUrl']:
            return 200, 'text/html', self.html.encode()
        return self.files.get(url, (404, '', b''))


class AssetsTest(unittest.TestCase):
    def latest(self, raw):
        return cm.load_latest_capture(ROW['restaurantId'], raw)

    def test_embedded_srcset_lazy_links_and_cdn_in_page_order(self):
        html = '''<p>Dine in menu</p><img src="/one.png">
        <img src="/small.png" srcset="/small.png 400w, /large.png 1200w">
        <img data-src="/lazy.png"><img data-original="/original.png">
        <a href="https://cdn.test/menu.pdf">PDF</a><a href="/other-page">Ignore</a>'''
        urls = ['https://official.test/' + name + '.png' for name in ('one', 'large', 'lazy', 'original')]
        files = {url: (200, 'image/png', IMAGE) for url in urls}
        files['https://cdn.test/menu.pdf'] = (200, 'application/pdf', b'%PDF-fixture')
        fetch = Fetch(html, files)
        with TemporaryDirectory() as raw, patch.object(cm.shutil, 'which', return_value=None):
            self.assertEqual('CAPTURED', cm.capture(ROW, raw, fetch=fetch)[0])
            files = self.latest(raw)['files']
            self.assertEqual(urls + ['https://cdn.test/menu.pdf'], [f['sourceUrl'] for f in files[:5]])
            self.assertEqual(['01.png', '02.png', '03.png', '04.png', '05.pdf'], [f['name'] for f in files[:5]])
            self.assertEqual('cdn.test', files[4]['cdnHost'])
            self.assertIn('cdnHost', self.latest(raw)['notes'])
            self.assertNotIn('https://official.test/small.png', fetch.calls)
            self.assertNotIn('https://official.test/other-page', fetch.calls)
            self.assertLess(fetch.calls.index('https://cdn.test/robots.txt'), fetch.calls.index('https://cdn.test/menu.pdf'))

    def test_logo_icon_sprite_data_tracker_and_small_files_skipped(self):
        html = '''<p>Menu</p><img src="/logo.png"><img src="/icon.png"><img src="/sprite.png">
        <img src="data:image/png;base64,AAAA"><img src="https://tracker.test/pixel.png">
        <img src="/short.png"><img src="/tiny.png"><img src="/valid.png">'''
        files = {'https://official.test/' + n: (200, 'image/png', data)
                 for n, data in [('short.png', png(4, 4)), ('tiny.png', png(10, 4200)), ('valid.png', IMAGE)]}
        fetch = Fetch(html, files)
        with TemporaryDirectory() as raw:
            self.assertEqual('CAPTURED', cm.capture(ROW, raw, fetch=fetch)[0])
            names = [f['name'] for f in self.latest(raw)['files']]
            self.assertIn('01.png', names)
            self.assertNotIn('02.png', names)
            self.assertFalse(any('tracker.test' in url for url in fetch.calls))
            self.assertFalse(any('/logo' in url or '/icon' in url or '/sprite' in url for url in fetch.calls))

    def test_robots_disallow_asset_and_unreferenced_cdn_not_fetched(self):
        fetch = Fetch('<img src="https://cdn.test/menu.png"><img src="/denied.png">'
                      '<link rel="preload" href="https://cdn.test/unreferenced.png">',
                      rules={'https://official.test/robots.txt': b'User-agent: *\nDisallow: /denied.png',
                             'https://cdn.test/robots.txt': b'User-agent: *\nDisallow: /menu.png'})
        with TemporaryDirectory() as raw:
            cm.capture(ROW, raw, fetch=fetch)
            self.assertEqual(['source.html', 'source.txt'], [f['name'] for f in self.latest(raw)['files']])
            self.assertIn('robots.txt disallows', self.latest(raw)['notes'])
            self.assertNotIn('https://cdn.test/menu.png', fetch.calls)
            self.assertNotIn('https://official.test/denied.png', fetch.calls)
            self.assertFalse(any('unreferenced' in url for url in fetch.calls))

    def test_js_only_sets_needs_browser_in_log(self):
        fetch = Fetch('<div id="root"></div>' + '<script src="bundle.js"></script>' * 4)
        with TemporaryDirectory() as temp:
            log = Path(temp) / 'log.csv'
            with log.open('w', newline='') as out:
                writer = csv.DictWriter(out, list(ROW) + ['notes'])
                writer.writeheader()
                writer.writerow(ROW)
            records = cm.run(log, Path(temp) / 'raw', fetch=fetch)
            self.assertEqual('NEEDS_BROWSER', records[0]['automationStatus'])
            self.assertIn('JavaScript', records[0]['notes'])
            self.assertFalse((Path(temp) / 'raw').exists())
            self.assertEqual(2, len(fetch.calls))

    def test_changed_capture_appends_without_touching_previous_files(self):
        with TemporaryDirectory() as raw:
            fetch = Fetch('<p>Menu A</p>')
            cm.capture(ROW, raw, fetch=fetch)
            root = Path(raw) / ROW['restaurantId']
            original = {p: p.read_bytes() for p in (root / 'menu').rglob('*') if p.is_file()}
            first = self.latest(raw)
            fetch.html = '<p>Menu B</p>'
            cm.capture(ROW, raw, fetch=fetch)
            index = json.loads((root / 'capture.json').read_text())
            self.assertEqual(['001', '002'], [c['captureId'] for c in index['captures']])
            self.assertEqual(first, index['captures'][0])
            self.assertEqual('002', self.latest(raw)['captureId'])
            for path, data in original.items():
                self.assertEqual(data, path.read_bytes())
            before = {p: p.read_bytes() for p in root.rglob('*') if p.is_file()}
            cm.capture(ROW, raw, fetch=fetch)
            self.assertEqual(before, {p: p.read_bytes() for p in root.rglob('*') if p.is_file()})
            self.assertTrue(completed(Path(raw), ROW['restaurantId']))
            (root / 'menu/capture_002/source.html').write_bytes(b'fixture corruption')
            self.assertFalse(completed(Path(raw), ROW['restaurantId']))

    def test_cap_limits_requests(self):
        fetch = Fetch(''.join(f'<img src="/menu{i}.png">' for i in range(40)),
                      {f'https://official.test/menu{i}.png': (200, 'image/png', IMAGE) for i in range(40)})
        with TemporaryDirectory() as raw:
            cm.capture(ROW, raw, fetch=fetch)
            self.assertLessEqual(len(self.latest(raw)['files']), 30)
            self.assertNotIn('https://official.test/menu30.png', fetch.calls)

    def test_no_pillow_uses_byte_threshold(self):
        with patch.object(cm, 'Image', None):
            self.assertFalse(cm.usable_image(b'x' * 300))
            self.assertTrue(cm.usable_image(IMAGE))

    def test_robot_delay_and_rate_keep_shared_clock_polite(self):
        fetch = Fetch('<img src="/menu.png">',
                      {'https://official.test/menu.png': (200, 'image/png', IMAGE)},
                      {'https://official.test/robots.txt':
                       b'User-agent: *\nAllow: /\nCrawl-delay: 4\nRequest-rate: 1/6'})
        with TemporaryDirectory() as raw:
            self.assertEqual('CAPTURED', cm.capture(ROW, raw, fetch=fetch)[0])
            self.assertEqual(6, fetch.interval)

    def test_direct_pdf_retained_without_rasteriser(self):
        fetch = Fetch('')
        fetch.get = lambda url: ((200, 'text/plain', b'User-agent: *\nAllow: /')
                                 if url.endswith('/robots.txt') else
                                 (200, 'application/pdf', b'%PDF-fixture'))
        with TemporaryDirectory() as raw, patch.object(cm.shutil, 'which', return_value=None):
            self.assertEqual('CAPTURED', cm.capture(ROW, raw, fetch=fetch)[0])
            self.assertEqual('01.pdf', self.latest(raw)['files'][0]['name'])
            self.assertIn('rasteriser unavailable', self.latest(raw)['notes'])

    def test_existing_legacy_manifest_migrates_without_changing_original(self):
        with TemporaryDirectory() as raw:
            root = Path(raw) / ROW['restaurantId']
            folder = root / 'menu/capture_001'
            folder.mkdir(parents=True)
            (folder / 'source.html').write_bytes(b'old')
            legacy = dict(ROW, sha256={'menu/capture_001/source.html': hashlib.sha256(b'old').hexdigest()})
            (root / 'capture.json').write_text(json.dumps(legacy))
            (folder / 'capture.json').write_text(json.dumps(legacy))
            original = (folder / 'capture.json').read_bytes()
            cm.capture(ROW, raw, fetch=Fetch('<p>New menu</p>'))
            self.assertEqual('002', self.latest(raw)['captureId'])
            self.assertEqual(original, (folder / 'capture.json').read_bytes())
            self.assertEqual(b'old', (folder / 'source.html').read_bytes())


class ManualTest(unittest.TestCase):
    def test_cli_registers_and_identical_repeat_adds_nothing(self):
        with TemporaryDirectory() as temp:
            drop, raw = Path(temp) / 'drop', Path(temp) / 'raw'
            drop.mkdir()
            (drop / 'menu.png').write_bytes(IMAGE)
            cmd = [sys.executable, '-B', str(Path(cm.__file__)), '--register-local', str(drop),
                   '--restaurant-id', 'T90001', '--source-url', 'https://official.test/menu',
                   '--menu-kind', 'DINE_IN', '--branch-applicability', 'OUTLET_CONFIRMED', '--raw', str(raw)]
            for _ in range(2):
                result = subprocess.run(cmd, capture_output=True, text=True)
                self.assertEqual(0, result.returncode, result.stderr)
            latest = cm.load_latest_capture('T90001', raw)
            self.assertEqual('001', latest['captureId'])
            self.assertEqual('MANUAL_BROWSER_SAVE', latest['captureMethod'])
            self.assertEqual('NOT_REQUIRED_MANUAL_BROWSER_SAVE', latest['robotsStatus'])
            self.assertTrue(latest['extractionAllowed'])
            self.assertEqual(IMAGE, (raw / 'T90001' / latest['folder'] / '01.png').read_bytes())
            self.assertEqual(IMAGE, (drop / 'menu.png').read_bytes())

    def test_takeaway_delivery_and_unknown_recorded_but_refused_for_extraction(self):
        for kind in ('TAKEAWAY', 'DELIVERY', 'UNKNOWN'):
            with self.subTest(kind=kind), TemporaryDirectory() as temp:
                drop = Path(temp) / 'drop'
                drop.mkdir()
                (drop / 'menu.png').write_bytes(IMAGE)
                raw = Path(temp) / 'raw'
                cm.register_local(drop, 'T90001', 'https://official.test/menu', kind, raw)
                latest = cm.load_latest_capture('T90001', raw)
                self.assertFalse(latest['extractionAllowed'])
                self.assertIn('refused for extraction', latest['notes'])
                self.assertFalse(completed(raw, 'T90001'))

    def test_unknown_type_invalid_signature_and_data_directory_refused(self):
        with TemporaryDirectory() as temp:
            root = Path(temp)
            drop = root / 'drop'
            drop.mkdir()
            raw = root / 'raw'
            for name, body in [('menu.exe', IMAGE), ('menu.png', b'not an image')]:
                file = drop / name
                file.write_bytes(body)
                with self.assertRaisesRegex(ValueError, 'Unknown file type'):
                    cm.register_local(drop, 'T90001', ROW['sourceUrl'], 'DINE_IN', raw)
                self.assertFalse(raw.exists())
                file.unlink()
            with self.assertRaisesRegex(ValueError, 'inside data'):
                cm.register_local(root / 'data/drop', 'T90001', ROW['sourceUrl'], 'DINE_IN', raw)
            (drop / 'menu.png').write_bytes(IMAGE)
            with patch.object(cm, 'ROOT', root):
                with self.assertRaisesRegex(ValueError, 'inside data'):
                    cm.register_local(drop, 'T90001', ROW['sourceUrl'], 'DINE_IN', root / 'data/raw')

    def test_changed_manual_save_never_overwrites_numbered_files(self):
        with TemporaryDirectory() as temp:
            drop, raw = Path(temp) / 'drop', Path(temp) / 'raw'
            drop.mkdir()
            (drop / 'menu.png').write_bytes(IMAGE)
            cm.register_local(drop, 'T90001', ROW['sourceUrl'], 'DINE_IN', raw)
            (drop / 'menu.png').write_bytes(png(421, 420))
            cm.register_local(drop, 'T90001', ROW['sourceUrl'], 'DINE_IN', raw)
            self.assertEqual(IMAGE, (raw / 'T90001/menu/capture_001/01.png').read_bytes())
            self.assertEqual('002', cm.load_latest_capture('T90001', raw)['captureId'])


if __name__ == '__main__':
    unittest.main()
