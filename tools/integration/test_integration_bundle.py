"""Offline integration gate and confirmation tests."""
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

from approve_integration import approve
from geo_common import canonical, read_json
from validate_integration_bundle import DIFF, MANIFEST, REPORT, check_prices, review_payload


class IntegrationBundleTest(unittest.TestCase):
    def test_reference_rows_require_known_vocabulary_and_ordered_range(self):
        row = dict(restaurantId='R1', priceKnown='true', minPriceRM='1.00', maxPriceRM='20.00',
                   priceBasis='REF_DIRECTORY_BRACKET', priceSource='source', priceCheckedAt='2026-12-02')
        check_prices([row])
        for invalid in ({'priceBasis': 'MEAL'}, {'maxPriceRM': '0'}, {'priceSource': ''},
                        {'priceCheckedAt': ''}, {'priceKnown': 'false'}):
            with self.subTest(invalid=invalid), self.assertRaises(ValueError):
                check_prices([{**row, **invalid}])

    def test_confirmation_rejects_wrong_token_stale_report_and_existing_receipt(self):
        state = ({'Fixture gate': 'PASS'}, {}, {'candidate': 'sha'},
                 dict(restaurants=1, zoneCount=1, priced=1),
                 dict(waivers=[{'waiver': 'fixture'}], waiveReason='fixture',
                      probeEvidenceLevel={'fixture': 'fixture'}), b'diff\n')
        body, manifest, token = review_payload(state)
        self.assertEqual(review_payload(state), review_payload(state))
        with TemporaryDirectory() as directory:
            work = Path(directory).resolve()
            stage = work/'staging'
            stage.mkdir()
            (stage/MANIFEST).write_bytes(canonical(dict(manifest, token=token)))
            (stage/DIFF).write_bytes(state[-1])
            (stage/REPORT).write_bytes(body)
            with patch('approve_integration.inspect_bundle', return_value=state), patch(
                    'approve_integration.price.data_hashes', return_value=dict.fromkeys(range(55), 'fixture')):
                with self.assertRaisesRegex(ValueError, 'Token mismatch'):
                    approve('Fixture owner', 'wrong', work)
                (stage/REPORT).write_bytes(b'changed')
                with self.assertRaisesRegex(ValueError, 'stale validation'):
                    approve('Fixture owner', token, work)
                (stage/REPORT).write_bytes(body)
                result = read_json(approve('Fixture owner', token, work))
                self.assertEqual('OWNER_INTEGRATION_CONFIRMATION', result['method'])
                self.assertEqual(state[4]['waivers'], result['geoWaivers'])
                with self.assertRaises(FileExistsError):
                    approve('Fixture owner', token, work)

