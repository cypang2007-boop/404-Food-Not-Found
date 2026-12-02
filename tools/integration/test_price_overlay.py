"""Offline fixtures for applying reference prices to a geo candidate."""
import contextlib
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

import apply_price_overlay as price
from geo_common import canonical
from prepare_geo_inputs import unescape

FIELDS = ['restaurantId', 'zoneId', 'priceBandIds', *price.PRICE_FIELDS, 'name']
FIELDS += [f'field{i}' for i in range(37 - len(FIELDS))]
IDS = ('R1', 'R2', 'R3', 'R4', 'R5', 'R6')


def table(fields, rows, schema=None):
    lines = ['|'.join(fields), *('|'.join(str(row.get(key, '')) for key in fields) for row in rows)]
    if schema:
        lines.insert(0, schema)
    return ('\r\n'.join(lines) + '\r\n').encode()


def fixtures():
    schema = '#schema=restaurants.v2|source=fixture'
    base = [dict(restaurantId=ref, zoneId='Z99', priceBandIds='PX', priceKnown='false', name='Fixture')
            for ref in IDS]
    geo = [dict(row, zoneId=f'Z00{i}') for i, row in enumerate(base, 1)]
    merged = [dict(row, priceKnown='true', minPriceRM='1.00', maxPriceRM='20.50', priceSource='https://sample.test')
              if row['restaurantId'] != 'R6' else row for row in base]
    update = [dict(restaurantId='R6', restaurantIndex='6', minPriceRM='3.10', maxPriceRM='8.90',
                   priceSource='https://sample.test/update')]
    draft = [dict(restaurantId=ref, inputFile='MERGED', minRM='1.00', maxRM='20.50', sourceClass='DIRECTORY',
                  researchCheckedAt='2026-12-01', recommendedUse='DISPLAY_AS_SPEND_ESTIMATE',
                  flags='LIKELY_SITE_BRACKET', branchApplicability='UNSTATED', bandEligible='false',
                  originalSource='https://sample.test') for ref in IDS]
    draft[1]['recommendedUse'] = 'HOLD_DO_NOT_DISPLAY'
    draft[2]['flags'] = 'NO_URL'
    draft[3]['branchApplicability'] = 'OTHER_BRANCH'
    draft[4]['bandEligible'] = 'true'
    draft[5].update(inputFile='UPDATE', minRM='3.10', maxRM='8.90', flags='', originalSource=update[0]['priceSource'])
    return {
        price.BASE: table(FIELDS, base, schema), price.GEO: table(FIELDS, geo, schema),
        price.MERGED: table(FIELDS, merged, schema), price.UPDATE: table(list(update[0]), update),
        price.CLASSIFICATION: table(price.CLASS_FIELDS, draft, f'#schema={price.CLASS_SCHEMA}|status=NOT_APPROVED'),
    }


class PriceOverlayTest(unittest.TestCase):
    def setUp(self):
        limits = patch.multiple(price, ROWS=len(IDS), SOURCE_COUNTS={'MERGED': 5, 'UPDATE': 1}, DATA_FILES=1)
        limits.start()
        self.addCleanup(limits.stop)
        self.files = fixtures()
        self.report = []

    def test_overlay_preserves_geo_and_keeps_hold_reasons_empty(self):
        candidate = price.overlay(self.files, self.report)
        output = price.pipe_table(candidate, 'candidate', schema=True)
        self.assertEqual(['Z001', 'Z002', 'Z003', 'Z004', 'Z005', 'Z006'],
                         [row['zoneId'] for row in output.values()])
        self.assertEqual({'PX'}, {row['priceBandIds'] for row in output.values()})
        self.assertEqual(('true', '1.00', '20.50', 'REF_DIRECTORY_BRACKET'),
                         tuple(output['R1'][name] for name in price.PRICE_FIELDS[:4]))
        for ref, reason in zip(IDS[1:5], ('HOLD_DO_NOT_DISPLAY', 'NO_URL', 'OTHER_BRANCH', 'BAND_ELIGIBLE')):
            self.assertEqual(('false', '', '', '', '', ''), tuple(output[ref][name] for name in price.PRICE_FIELDS))
            self.assertIn(f'  {ref} | {reason}', self.report)
        self.assertEqual('REF_SPEND_PER_PERSON', output['R6']['priceBasis'])
        self.assertIn(b'\r\n', candidate)
        self.assertIn('Cross-check: 6 matched, 0 mismatched', self.report)

    def test_rejects_unrelated_geo_and_candidate_column_changes(self):
        geo = self.files[price.GEO].replace(b'|Fixture|', b'|Different|', 1)
        with self.assertRaisesRegex(ValueError, 'forbidden change to name'):
            price.overlay(dict(self.files, **{price.GEO: geo}), self.report)
        candidate = price.overlay(self.files, self.report).replace(b'|Z001|', b'|Z002|', 1)
        before = price.restaurant_table(self.files[price.GEO], price.GEO)
        after = price.restaurant_table(candidate, 'candidate')
        with self.assertRaisesRegex(ValueError, 'forbidden change to zoneId'):
            price.column_diff(before, after, set(price.PRICE_FIELDS), 'Overlay vs geo')

    def test_requires_px_and_rejects_prepriced_baseline(self):
        files = {**self.files}
        for name in (price.BASE, price.GEO):
            files[name] = self.files[name].replace(b'|PX|', b'|P1|', 1)
        with self.assertRaisesRegex(ValueError, 'priceBandIds must remain PX'):
            price.overlay(files, self.report)
        for name in (price.BASE, price.GEO):
            files[name] = self.files[name].replace(b'|PX|false||||||', b'|PX|true|1|2|MEAL|source|2026-12-01|', 1)
        with self.assertRaisesRegex(ValueError, 'already carries price data'):
            price.overlay(files, self.report)

    def test_cross_check_holds_mismatched_amount_source_and_index(self):
        self.files[price.UPDATE] = self.files[price.UPDATE].replace(b'R6|6|', b'R6|5|')
        self.files[price.CLASSIFICATION] = self.files[price.CLASSIFICATION].replace(b'1.00|20.50', b'1.0|20.50', 1)
        self.files[price.CLASSIFICATION] = self.files[price.CLASSIFICATION].replace(
            b'https://sample.test/update', b'https://sample.test/other')
        candidate = price.overlay(self.files, self.report)
        output = price.pipe_table(candidate, 'candidate', schema=True)
        for ref in ('R1', 'R6'):
            self.assertEqual('false', output[ref]['priceKnown'])
        self.assertIn('Cross-check: 4 matched, 2 mismatched', self.report)
        self.assertTrue(any('minRM:' in line for line in self.report))
        self.assertTrue(any('restaurantIndex:' in line and 'originalSource:' in line for line in self.report))

    def test_txtcodec_escapes_a_pipe_in_a_research_url(self):
        pipe_url = r'https://sample.test/?joined=a%7Cb;raw=\path&keep=%20'
        raw_url = pipe_url.replace('%7C', '|')
        self.files[price.CLASSIFICATION] = self.files[price.CLASSIFICATION].replace(
            b'https://sample.test/update', pipe_url.encode())
        # The reference format carries its literal pipe as %7C.
        self.files[price.UPDATE] = self.files[price.UPDATE].replace(
            b'https://sample.test/update', pipe_url.encode())
        candidate = price.overlay(self.files, self.report)
        output = price.pipe_table(candidate, 'candidate', schema=True)
        encoded = output['R6']['priceSource']
        self.assertEqual(r'https://sample.test/?joined=a\pb\sraw=\\path&keep=%20', encoded)
        self.assertEqual(raw_url, unescape(encoded))
        self.assertEqual(r'\\\p\s\n\r', price.escape('\\|;\n\r'))

    def make_run(self, root):
        work = root / 'work'
        staging = work / 'staging' / 'geo'
        staging.mkdir(parents=True)
        (root / 'data').mkdir()
        (root / 'data' / price.BASE).write_bytes(self.files[price.BASE])
        (staging / price.GEO).write_bytes(self.files[price.GEO])
        (staging / 'zone_registry.txt').write_bytes(b'Fixture registry\n')
        staged = {name: price.digest(staging / name) for name in (price.GEO, 'zone_registry.txt')}
        sums = price.checksum_lines(staged).encode()
        body = dict(staged=staged, sumsSha256=price.sha256(sums),
                    inputHashes={'data/restaurants.txt': price.sha256(self.files[price.BASE])})
        receipt = canonical(dict(method='OWNER_GEO_CONFIRMATION', reviewer='Fixture owner',
                                 token=price.sha256(canonical(body))[:12], hashes=body))
        (staging / 'SHA256SUMS').write_bytes(sums)
        (work / price.RECEIPT).write_bytes(receipt)
        self.files.update({price.GEO_SUMS: sums, price.RECEIPT: receipt})
        return work

    def run_fixture(self, work, root, out_dir=None):
        pinned = {name: price.sha256(self.files[name]) for name in (price.BASE, price.GEO, price.MERGED, price.UPDATE)}
        with patch.object(price, 'PINNED', pinned), patch.object(price, 'local_inputs', return_value=self.files):
            with contextlib.redirect_stdout(StringIO()), contextlib.redirect_stderr(StringIO()):
                return price.run(work, root, out_dir)

    def test_repeat_is_deterministic_and_existing_bundle_is_refused(self):
        with TemporaryDirectory() as directory:
            root = Path(directory).resolve()
            work = self.make_run(root)
            first, second = work / 'staging/price', work / 'staging/price-repeat'
            self.assertEqual(0, self.run_fixture(work, root))
            self.assertEqual(0, self.run_fixture(work, root, second))
            self.assertEqual((first / 'SHA256SUMS').read_bytes(), (second / 'SHA256SUMS').read_bytes())
            self.assertEqual(1, self.run_fixture(work, root))
            self.assertIn('already exists', (work / 'price_overlay_failure.txt').read_text())
            self.assertEqual({p.name for p in first.iterdir()}, {'SHA256SUMS', 'restaurants_candidate.txt', 'overlay_report.txt'})
            for name, original in self.files.items():
                self.assertEqual(original, (work / 'inputs' / name).read_bytes())

    def test_rejects_data_output_and_invalid_geo_checksum_with_report_only(self):
        with TemporaryDirectory() as directory:
            root = Path(directory).resolve()
            work = self.make_run(root)
            target = root / 'data/price'
            self.assertEqual(1, self.run_fixture(work, root, target))
            self.assertIn('must not be data/', (work / 'price_overlay_failure.txt').read_text())
            self.assertFalse(target.exists())
            (work / 'staging/geo/zone_registry.txt').write_bytes(b'Changed after approval')
            self.assertEqual(1, self.run_fixture(work, root))
            self.assertIn('Geography staged hash mismatch: zone_registry.txt',
                          (work / 'price_overlay_failure.txt').read_text())
            self.assertFalse((work / 'staging/price').exists())
            self.assertFalse((work / 'inputs').exists())

