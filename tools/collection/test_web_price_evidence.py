import copy
import unittest

from web_price_evidence import evidence_digest, verify_source


class WebPriceEvidenceTest(unittest.TestCase):
    def setUp(self):
        self.source = {
            'restaurantId': 'R01871', 'sourceUrl': 'https://www.neronerokl.com/primi',
            'fetchedUtc': '2026-12-03T06:38:31+00:00', 'contentSha256': 'a' * 64,
            'evidenceDate': '2026-11-01', 'ownerDecision': 'OWNER_REVIEW_REQUIRED',
            'items': [{'itemName': 'Pasta', 'priceRM': '36.00', 'variant': '',
                       'section': 'primi', 'page': ''}],
        }
        self.source['extractedTextSha256'] = evidence_digest(self.source['items'])

    def test_valid_evidence(self):
        self.assertEqual(verify_source(self.source), 'CURRENT')

    def test_changed_price_is_rejected(self):
        changed = copy.deepcopy(self.source)
        changed['items'][0]['priceRM'] = '30.00'
        with self.assertRaisesRegex(ValueError, 'Extracted text hash'):
            verify_source(changed)

    def test_missing_hash_is_rejected(self):
        del self.source['contentSha256']
        with self.assertRaisesRegex(ValueError, 'Fetched bytes hash'):
            verify_source(self.source)

    def test_undated_cannot_claim_an_approval(self):
        self.source['evidenceDate'] = 'UNDATED'
        self.assertEqual(verify_source(self.source), 'UNDATED')
        self.source['ownerDecision'] = 'APPROVED'
        with self.assertRaisesRegex(ValueError, 'Owner decision'):
            verify_source(self.source)

    def test_stale_prices_remain_reference_only(self):
        self.source['evidenceDate'] = '2025-11-01'
        with self.assertRaisesRegex(ValueError, 'Freshness'):
            verify_source(self.source)
