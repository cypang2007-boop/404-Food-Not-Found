"""Exercise the web review gate without live hosts or ignored production evidence."""
import copy
import csv
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

from batch_common import json_bytes, token_for
from web_price_evidence import (MANIFEST, RECEIPT, capture_sources, manifest_body, output_rows,
                                review_web_prices, web_price_inputs)


class WebPromotionGateTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        wave = self.root/'collection_work/wave1'
        batch = wave/'v1_staging/pkg2'
        inputs = wave/'v1_inputs'
        self.stage = wave/'review'
        for folder in (batch, inputs, self.stage, self.root/'data'):
            folder.mkdir(parents=True)
        (self.root/'data/restaurants.txt').write_text('fixture baseline', encoding='utf-8')
        authority = dict(restaurantId='R01871', hostname='www.neronerokl.com')
        self.scope = inputs/'path_scope_pkg2_OWNER.csv'
        self.csv(self.scope, dict(authority, allowedPathPrefixes='/primi'))
        self.csv(inputs/'approved_hosts_pkg2_OWNER.csv',
                 dict(authority, officialEvidence='Outlet identified',
                      termsEvidence='2026-12-03 no terms page found; OWNER-APPROVED'))
        self.items = batch/'items.csv'
        self.item = dict(restaurantId='R01871', currency='MYR', menuKind='DINE_IN', scope='OUTLET',
                         disposition='OWNER_REVIEW_REQUIRED', budgetMatching='EXCLUDED_PENDING_REVIEW',
                         itemName='Linguine Al Pesto', priceRM='58.00', category='primi', section='',
                         sourceUrl='https://www.neronerokl.com/primi', capturedAt='2026-12-03T06:38:31+00:00',
                         contentSha256='a'*64, evidenceDate='', freshnessFlag='UNDATED',
                         serviceChargeMode='UNKNOWN', taxMode='UNKNOWN')
        self.csv(self.items, self.item)
        self.log = batch/'live_source_outcomes.csv'
        self.outcome = dict(restaurantId='R01871', url=self.item['sourceUrl'], status='ACCESSED',
                            reason='SCOPED_HTML_OK', httpCode='200', robots='ALLOWED',
                            contentSha256=self.item['contentSha256'], utc=self.item['capturedAt'])
        self.csv(self.log, self.outcome)
        guard = patch('web_price_evidence.CAPTURES', {'R01871': ('pkg2', 'items.csv', 1)})
        guard.start()
        self.addCleanup(guard.stop)

    @staticmethod
    def csv(path, row):
        with path.open('w', encoding='utf-8', newline='') as stream:
            writer = csv.DictWriter(stream, fieldnames=row)
            writer.writeheader()
            writer.writerow(row)

    def prepare(self):
        manifest = manifest_body(self.root)
        (self.stage/MANIFEST).write_bytes(json_bytes(manifest))
        for name, blob in output_rows(manifest['sources'], 'WEB_EVIDENCE_SIMULATION', manifest['portions']).items():
            (self.stage/name).write_bytes(blob)
        return manifest

    def test_modified_capture_log_is_rejected(self):
        self.prepare()
        self.csv(self.log, dict(self.outcome, contentSha256='b'*64))
        with self.assertRaisesRegex(ValueError, 'Capture log mismatch'):
            web_price_inputs(self.root, self.stage)

    def test_modified_extracted_price_even_with_new_row_hash_is_rejected(self):
        from web_price_evidence import evidence_digest
        manifest = self.prepare()
        source = manifest['sources'][0]
        source['items'][0]['priceRM'] = '1.00'
        source['extractedTextSha256'] = evidence_digest(source['items'])
        (self.stage/MANIFEST).write_bytes(json_bytes(manifest))
        with self.assertRaisesRegex(ValueError, 'capture inputs changed'):
            web_price_inputs(self.root, self.stage)

    def test_modified_generated_price_row_is_rejected(self):
        self.prepare()
        table = self.stage/'price_items.txt'
        table.write_bytes(table.read_bytes().replace(b'|5800|', b'|100|'))
        with self.assertRaisesRegex(ValueError, 'Staged table no longer matches'):
            web_price_inputs(self.root, self.stage)

    def test_incorrect_outlet_is_rejected(self):
        self.csv(self.items, dict(self.item, restaurantId='R01999'))
        with self.assertRaisesRegex(ValueError, 'outside this reviewed evidence route'):
            capture_sources(self.root)

    def test_unapproved_path_is_rejected(self):
        self.csv(self.scope, dict(restaurantId='R01871', hostname='www.neronerokl.com', allowedPathPrefixes='/pizza'))
        with self.assertRaisesRegex(ValueError, 'Unapproved source'):
            capture_sources(self.root)

    def test_missing_owner_approval_keeps_portions_unknown(self):
        manifest = self.prepare()
        tables, _, approval = web_price_inputs(self.root, self.stage)
        self.assertIsNone(approval)
        self.assertIn(b'|MAIN||UNKNOWN|NONE|', tables['price_items.txt'])
        with self.assertRaisesRegex(ValueError, 'explicit owner acceptance'):
            review_web_prices(self.root, self.stage, 'Owner', token_for(manifest), False)
        self.assertFalse((self.stage/RECEIPT).exists())

    def test_unsigned_simulation_cannot_authorise_apply(self):
        from promote_staging import apply_wave, canonical, token_for as promotion_token
        out = self.stage/'promotion'
        out.mkdir()
        body = {'approvalSha256': None}
        token = promotion_token(body)
        (out/'wave_promotion_plan.json').write_bytes(canonical(dict(state='SIMULATION', body=body, token=token)))
        with self.assertRaisesRegex(ValueError, 'Wrong token or missing reviewed plan'):
            apply_wave(self.root, self.stage, 6, token, 'Fixture Owner')
        self.assertFalse((out/'apply.lock').exists())

    def test_only_exact_owner_receipt_enables_bound_portions(self):
        manifest = self.prepare()
        review_web_prices(self.root, self.stage, 'Fixture Owner', token_for(manifest), True)
        tables, _, approval = web_price_inputs(self.root, self.stage)
        self.assertIsNotNone(approval)
        self.assertIn(b'|MAIN||STANDARD_SINGLE|CONVENTIONAL_SINGLE_SERVE|', tables['price_items.txt'])
        receipt = self.stage/RECEIPT
        modified = json.loads(receipt.read_bytes())
        modified['acceptedPortionProposals'] = []
        receipt.write_bytes(json_bytes(modified))
        with self.assertRaisesRegex(ValueError, 'no longer bound'):
            web_price_inputs(self.root, self.stage)

    def test_unsupported_meal_portion_cannot_be_inserted_in_manifest(self):
        self.csv(self.items, dict(self.item, itemName='Side Salad', section='starters'))
        manifest = self.prepare()
        self.assertEqual([], manifest['portions']['accepted'])
        edited = copy.deepcopy(manifest)
        edited['portions']['accepted'] = ['R01871-I001']
        (self.stage/MANIFEST).write_bytes(json_bytes(edited))
        with self.assertRaisesRegex(ValueError, 'capture inputs changed'):
            web_price_inputs(self.root, self.stage)

    def test_price_outside_java_loaded_range_is_rejected(self):
        self.csv(self.items, dict(self.item, priceRM='2000.01'))
        with self.assertRaisesRegex(ValueError, 'Invalid factual item or price'):
            manifest_body(self.root)

    def test_add_on_price_is_not_eligible_for_export(self):
        self.csv(self.items, dict(self.item, variant='Add-on'))
        with self.assertRaisesRegex(ValueError, 'Unsupported add-on'):
            manifest_body(self.root)
