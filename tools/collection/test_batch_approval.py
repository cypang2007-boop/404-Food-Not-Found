"""Offline batch workflow fixtures and read-only checks of the owner's draft."""
from contextlib import redirect_stdout
from datetime import date
from io import StringIO
import json
import os
from pathlib import Path
import shutil
import tempfile
import unittest
from unittest.mock import patch

import approve_batch as approval
from batch_common import ATTESTATION, EXCEPTION_FIELDS, METHOD, csv_rows, digest
from make_review_page import PROFILE_FIELDS, ROOT
import prepare_batch as prep
from stage_approved import approval_paths, stage_approved
import test_review_tools as review
from validate_working_sheet import FIELDS


class BatchTest(unittest.TestCase):
    def setUp(self):
        self.fixture = fixture = review.ReviewToolsTest()
        fixture.setUp()
        self.addCleanup(fixture.doCleanups)
        self.folder, self.work, self.rid = fixture.folder, fixture.work, fixture.rid
        self.registry, self.rows = fixture.registry, fixture.rows
        self.registry = self.registry.parent / 'inputs' / self.registry.name
        self.registry.parent.mkdir()
        fixture.registry.rename(self.registry)
        self.rows[0].update(scope='OUTLET', variantLabel='per 100g', priceSen='003500')
        self.rows[1].update(isPromo='Y', promoUntil='2026-12-31', scopeNote='Weekend Special')
        self.rows[2]['priceSen'] = '001990'
        fixture.write_candidates()
        review.write_csv(self.folder / 'flags.csv', ('rowRef', 'flag', 'note'), [
            dict(rowRef=row['itemId'], flag='NONE', note='none needed') for row in self.rows] + [
            dict(rowRef='PAGE:01.png:Oysters', flag='PRICE_UNCLEAR', note='Market Price'),
            dict(rowRef='PAGE:01.png:Illegible', flag='PRICE_UNCLEAR', note='Cannot read price')])
        (self.folder / 'charge_notes.txt').write_text(
            '01.png\n10% service charge & prevailing govt. taxes\n(All drinks with ice - additional RM 2)\n',
            encoding='utf-8')

    def prepare(self, **kwargs):
        return prep.prepare_batch(self.rid, self.work, restaurants=self.registry, **kwargs)[0]

    def confirm_fixture(self, manifest, reviewer='Synthetic Reviewer', token=None):
        with patch.object(approval, 'run_java', return_value='PASS'), redirect_stdout(StringIO()):
            return approval.approve_batch(self.rid, reviewer, token or manifest['confirmationToken'],
                                          self.work, self.registry, date.today())

    def test_preparation_partitions_rows_keeps_draft_bytes_and_has_no_verification(self):
        before = {name: digest(self.folder / name) for name in ('candidate.csv', 'flags.csv')}
        manifest = self.prepare()
        self.assertEqual([self.rows[2]['itemId']], manifest['included'])
        self.assertEqual('PER_WEIGHT', manifest['excluded'][0]['reasons'][0]['check'])
        self.assertIn('RM35.00', manifest['excluded'][0]['reasons'][0]['observations'])
        self.assertEqual([self.rows[1]['itemId']], [entry['itemId'] for entry in manifest['held']])
        self.assertEqual({'MARKET_PRICE', 'UNREADABLE'}, {entry['check'] for entry in manifest['unresolved']})
        profile = manifest['outletProfile']
        self.assertEqual(('EXCLUDED', '10', 'UNKNOWN', '', 'PARTIAL_MENU'), tuple(profile[key] for key in (
            'serviceChargeMode', 'serviceChargePct', 'taxMode', 'taxPct', 'priceCompleteness')))
        for name in ('quality_flags.csv', 'batch_manifest.json'):
            output = (self.folder / name).read_text(encoding='utf-8')
            self.assertNotIn('verifiedBy', output)
            self.assertNotIn('verifiedDate', output)
        self.assertEqual(before, {name: digest(self.folder / name) for name in before})
        self.assertFalse((self.folder / 'approval.json').exists())

    def test_fictional_owner_approval_preserves_prices_and_promo_then_stages(self):
        promo = self.rows[1]['itemId']
        manifest = self.prepare(include=[self.rows[0]['itemId'], promo])
        self.assertEqual([promo, self.rows[2]['itemId']], manifest['included'])
        self.assertTrue(all(result == 'PASS' for result in self.confirm_fixture(manifest).values()))
        approved, profile, exceptions, log = (self.folder / name for name in approval_paths(self.rid))
        rows = csv_rows(approved, FIELDS)
        for actual, original in zip(rows, self.rows[1:]):
            self.assertEqual(dict(original, verifiedBy='Synthetic Reviewer (batch approval)',
                                  verifiedDate=date.today().isoformat()), actual)
        self.assertEqual('Synthetic Reviewer', csv_rows(profile, PROFILE_FIELDS)[0]['checkedBy'])
        failures = csv_rows(exceptions, EXCEPTION_FIELDS)
        self.assertIn('01.png', failures[0]['sourceRef'])
        self.assertIn('RM35.00', failures[0]['observations'])
        self.assertEqual('UNRESOLVED', failures[0]['status'])
        receipt = json.loads((self.folder / 'approval.json').read_bytes())
        self.assertEqual((METHOD, ATTESTATION), (receipt['approvalMethod'], receipt['attestation']))
        self.assertEqual(manifest['overrides'], receipt['overrides'])
        self.assertEqual(digest(exceptions), receipt['hashes'][exceptions.name])
        self.assertEqual(len(self.rows), len(log.read_text(encoding='utf-8').splitlines()) - 1)
        first = list(self.folder.glob('staging_*'))
        with redirect_stdout(StringIO()):
            second = stage_approved(self.rid, self.work, self.registry)
        self.assertEqual(1, len(first))
        self.assertNotEqual(first[0], second)
        self.assertTrue((self.folder / 'review_raw' / self.rid / 'menu' / '01.png').is_file())
        loaded = (second / 'price_items.txt').read_text(encoding='utf-8')
        self.assertNotIn(self.rows[0]['itemId'], loaded)
        self.assertIn('UNKNOWN|NONE', loaded)
        exceptions.write_text('changed', encoding='utf-8')
        with self.assertRaisesRegex(ValueError, 'Receipt hash mismatch'):
            stage_approved(self.rid, self.work, self.registry)
        self.assertEqual(2, len(list(self.folder.glob('staging_*'))))

    def test_wrong_token_blank_reviewer_changed_candidate_or_manifest_fail(self):
        manifest = self.prepare()
        for options in (dict(token='000000000000'), dict(reviewer='  ')):
            self.assertEqual('FAIL', self.confirm_fixture(manifest, **options)['Normal validator'])
        candidate = self.folder / 'candidate.csv'
        original = candidate.read_bytes()
        candidate.write_bytes(original.replace(b'001990', b'001890'))
        self.assertEqual('FAIL', self.confirm_fixture(manifest)['Normal validator'])
        candidate.write_bytes(original)
        path = self.folder / 'batch_manifest.json'
        path.write_bytes(path.read_bytes() + b'\n')
        self.assertEqual('FAIL', self.confirm_fixture(manifest)['Normal validator'])
        self.assertFalse((self.folder / 'approval.json').exists())

    def test_owner_exclude_and_changed_quality_are_respected(self):
        removed = self.rows[2]['itemId']
        manifest = self.prepare(exclude=[removed])
        self.assertEqual([], manifest['included'])
        self.assertEqual('OWNER_EXCLUDE', manifest['held'][-1]['reasons'][-1]['check'])
        manifest = self.prepare()
        quality = self.folder / 'quality_flags.csv'
        quality.write_bytes(quality.read_bytes() + b'\n')
        self.assertEqual('FAIL', self.confirm_fixture(manifest)['Normal validator'])

    def test_stage_failure_skips_java_and_keeps_owner_receipt(self):
        manifest = self.prepare()
        with patch.object(approval, 'stage_approved', side_effect=ValueError('fixture stage failed')), \
                patch.object(approval, 'run_java') as java, redirect_stdout(StringIO()):
            statuses = approval.approve_batch(self.rid, 'Fixture Owner', manifest['confirmationToken'],
                                               self.work, self.registry)
        self.assertEqual(['PASS', 'PASS', 'FAIL', 'SKIPPED'], list(statuses.values()))
        self.assertTrue((self.folder / 'approval.json').is_file())
        java.assert_not_called()

    def test_matching_rows_with_different_prices_are_never_eligible(self):
        self.rows[0].update(dishName=self.rows[2]['dishName'], variantLabel='', priceSen='1400')
        self.fixture.write_candidates()
        manifest = self.prepare(include=[self.rows[0]['itemId'], self.rows[2]['itemId']])
        entries = manifest['excluded']
        self.assertEqual(2, len(entries))
        for reason in (entry['reasons'][0] for entry in entries):
            self.assertEqual('PRICE_CONFLICT', reason['check'])
            self.assertIn('RM14.00', reason['observations'])
            self.assertIn('RM19.90', reason['observations'])

    def test_page_level_conflict_cannot_admit_a_matching_candidate_price(self):
        flags = self.folder / 'flags.csv'
        with flags.open('a', encoding='utf-8') as stream:
            stream.write('PAGE:01.png:Dish 3,PRICE_UNCLEAR,10 here; 14 on another.png.\n')
        manifest = self.prepare(include=[self.rows[2]['itemId']])
        self.assertEqual([], manifest['included'])
        self.assertEqual('PRICE_CONFLICT', manifest['excluded'][-1]['reasons'][0]['check'])

    def test_missing_page_and_zero_price_hold_out_row_locally(self):
        self.rows[0].update(sourcePhoto='missing.png', priceSen='0', variantLabel='')
        self.fixture.write_candidates()
        manifest = self.prepare()
        self.assertEqual({self.rows[2]['itemId']}, set(manifest['included']))
        self.assertEqual({'MISSING_EVIDENCE', 'UNREADABLE'}, {r['check'] for r in manifest['excluded'][0]['reasons']})

    def test_pdf_mismatch_held_and_missing_text_never_claims_a_match(self):
        with patch.object(prep, 'local_pdf_text', return_value=({'01.png': 'Dish 3    15\nDish 2    19.90'}, '')):
            manifest = self.prepare()
        self.assertEqual([], manifest['included'])
        reasons = manifest['held'][-1]['reasons']
        self.assertEqual(('SOURCE_CROSSCHECK', 'MISMATCH'), (reasons[-1]['check'], reasons[-1]['note']))
        with patch.object(prep, 'local_pdf_text', return_value=({}, 'fixture has no text')):
            self.prepare()
        text = (self.folder / 'quality_flags.csv').read_text(encoding='utf-8')
        self.assertEqual(1, text.count('NO_TEXT_LAYER'))

    def test_pdf_same_label_prices_in_distinct_printed_sections_do_not_conflict(self):
        text = 'BLACK ANGUS CAAB\nTenderloin (200gms)   206\nAUSTRALIAN PREMIUM GRAIN-FED\nTenderloin (200gms)   162'
        layout = list(prep.layout_cells(text))
        row = dict(dishName='Tenderloin', variantLabel='200gms', scopeNote='BLACK ANGUS CAAB | Charge note')
        self.assertEqual({20600}, prep.text_prices(row, layout))
        row['scopeNote'] = 'AUSTRALIAN PREMIUM GRAIN-FED | Charge note'
        self.assertEqual({16200}, prep.text_prices(row, layout))

    def test_unknown_plus_and_explicit_tax_do_not_invent_rates(self):
        capture = self.fixture.capture
        for note in ('++', 'Prevailing government taxes', '6.5% service charge'):
            profile = prep.profile_draft(self.rid, capture, note, False)
            self.assertEqual(('', ''), (profile['serviceChargePct'], profile['taxPct']))
        profile = prep.profile_draft(self.rid, capture, '10% service charge and 6% service tax', False)
        self.assertEqual(('10', '6'), (profile['serviceChargePct'], profile['taxPct']))


class ReadOnlyDamansaraTest(unittest.TestCase):
    def test_existing_draft_excludes_the_four_unit_rates_and_records_decaf_conflict(self):
        repo = Path(os.environ.get('BATCH_REAL_REPO', ROOT))
        source = repo / 'collection_work/R01148'
        if not (source / 'candidate.csv').is_file():
            self.skipTest('Owner draft is absent from this checkout')
        with tempfile.TemporaryDirectory() as directory:
            work = Path(directory) / 'work'
            shutil.copytree(source, work / 'R01148', ignore=shutil.ignore_patterns(
                'approval.json', '*approved.csv', 'review_raw', 'staging_*'))
            manifest, _, _ = prep.prepare_batch('R01148', work, restaurants=repo / 'data/restaurants.txt')
        excluded = {entry['itemId'] for entry in manifest['excluded'] if any(
            reason['check'] == 'PER_WEIGHT' for reason in entry['reasons'])}
        self.assertEqual({'R01148-I015', 'R01148-I026', 'R01148-I027', 'R01148-I028'}, excluded)
        conflicts = [entry['observations'] for entry in manifest['unresolved'] if entry['check'] == 'PRICE_CONFLICT']
        for observations in conflicts:
            self.assertIn('page-01-2.png: RM10.00', observations)
            self.assertIn('page-01-3.png: RM14.00', observations)
        self.assertEqual(1, len(conflicts))
        self.assertEqual(4, sum(entry['check'] == 'MARKET_PRICE' for entry in manifest['unresolved']))
