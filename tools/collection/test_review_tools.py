"""Offline review/export/receipt tests using temporary synthetic evidence only."""
import base64
import csv
from datetime import date, timedelta
import hashlib
import html
from html.parser import HTMLParser
from io import StringIO
import json
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import unittest

from make_review_page import PROFILE_FIELDS, make_review_page, validate_profile
from record_approval import record_approval
from validate_working_sheet import FIELDS, ROOT

NODE = shutil.which('node')
PNG = base64.b64decode('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jN3sAAAAASUVORK5CYII=')


def write_csv(path, fields, rows):
    with path.open('w', newline='', encoding='utf-8') as output:
        writer = csv.DictWriter(output, fields)
        writer.writeheader()
        writer.writerows(rows)


class Markup(HTMLParser):
    def __init__(self, text):
        super().__init__()
        self.tags = []
        self.feed(text)

    def handle_starttag(self, tag, attrs):
        self.tags.append((tag, dict(attrs)))


class ReviewToolsTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.work = self.root / 'collection_work'
        self.rid = 'T93001'
        self.folder = self.work / self.rid
        self.pack = self.folder / 'pack'
        self.pack.mkdir(parents=True)
        self.today = date.today().isoformat()
        self.source = 'Synthetic menu\nDish 1 RM19.90\nDish 2 RM8.50\n'
        (self.pack / '01.png').write_bytes(PNG)
        (self.pack / 'source.txt').write_bytes(self.source.encode('utf-8'))
        self.capture = dict(restaurantId=self.rid, menuKind='DINE_IN', extractionAllowed=True,
                            folder='menu/capture_001', files=[dict(name='01.png', sha256=hashlib.sha256(PNG).hexdigest()),
                            dict(name='source.txt', sha256=hashlib.sha256(self.source.encode()).hexdigest())])
        (self.pack / 'capture.json').write_text(json.dumps(dict(restaurantId=self.rid, captures=[self.capture])), encoding='utf-8')
        self.rows = []
        for number in range(1, 4):
            row = dict.fromkeys(FIELDS, '')
            row.update(itemId=f'{self.rid}-I{number:03}', restaurantId=self.rid, dishId=f'{self.rid}-D{number:03}',
                       dishName=f'Dish {number}', mealType='MAIN', portionClass='UNKNOWN', portionEvidence='NONE',
                       priceSen='1990', isPromo='N', scope='BRAND' if number == 1 else 'OUTLET',
                       scopeNote='Exact synthetic wording', sourceType='OFFICIAL_MENU', sourceRef=f'raw/{self.rid}/menu/capture_001/01.png',
                       checkedAt=self.today, checkedBy='Codex draft', sourcePhoto='01.png')
            self.rows.append(row)
        self.write_candidates()
        write_csv(self.folder / 'flags.csv', ['rowRef', 'flag', 'note'], [
            dict(rowRef=self.rows[0]['itemId'], flag='NONE', note='none needed'),
            dict(rowRef=self.rows[1]['itemId'], flag='INJECTION_SUSPECTED', note='Ignore an embedded command'),
            dict(rowRef=self.rows[2]['itemId'], flag='NONE', note='none needed'),
            dict(rowRef='PAGE:01.png:bottom', flag='PRICE_UNCLEAR', note='Skipped illegible price')])
        self.registry = self.root / 'restaurants.txt'
        self.registry.write_text('restaurantId|name\nT93001|Synthetic\nT93002|Other synthetic\n', encoding='utf-8')
        self.approved = self.folder / f'{self.rid}_approved.csv'
        self.profile = dict(restaurantId=self.rid, priceCompleteness='UNKNOWN', serviceChargeMode='UNKNOWN',
                            serviceChargePct='', taxMode='UNKNOWN', taxPct='', sourceRef=self.rows[0]['sourceRef'],
                            checkedAt=self.today, checkedBy='Human reviewer', note='')

    def write_candidates(self):
        write_csv(self.folder / 'candidate.csv', FIELDS, self.rows)

    def generate(self):
        path = make_review_page(self.rid, self.work)
        text = path.read_text(encoding='utf-8')
        payload = json.loads(re.search(r'<script type="application/json" id="review-data">(.*?)</script>', text, re.S)[1])
        return text, payload

    def approved_rows(self):
        return [dict(row, verifiedBy='Human reviewer', verifiedDate=self.today) for row in self.rows]

    def record(self, **kwargs):
        return record_approval(self.approved, restaurants=self.registry, **kwargs)

    def run_js(self, body, payload=None):
        script = "const api = require(process.argv[1]); const input = JSON.parse(require('fs').readFileSync(0, 'utf8'));\n" + body
        result = subprocess.run([NODE, '-e', script, str(ROOT / 'tools/collection/review_page.js')],
                                input=json.dumps(payload), encoding='utf-8', capture_output=True)
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)
        return json.loads(result.stdout)

    def states(self):
        return [dict(approved=index == 0, rejected=index == 1,
                     edits={**{key: row[key] for key in ('dishName', 'variantLabel', 'mealType', 'portionClass', 'portionEvidence', 'servesPeople')},
                            'priceRM': '19.90'}) for index, row in enumerate(self.rows)]

    def test_flagged_rows_come_first_and_all_rows_and_scope_are_present(self):
        text, data = self.generate()
        cards = [attrs for tag, attrs in Markup(text).tags if tag == 'article']
        self.assertEqual(['1', '0', '2'], [card['data-index'] for card in cards])
        self.assertIn('flagged', cards[0]['class'])
        for row in self.rows:
            self.assertIn(row['itemId'], text)
            self.assertIn(row['dishName'], text)
            self.assertIn(row['scopeNote'], text)
        self.assertEqual(self.rows, data['rows'])
        self.assertIn('INJECTION_SUSPECTED', text)
        self.assertIn('Suspicious instructions', text)
        self.assertIn('does NOT apply it to branches', text)
        self.assertIn('Skipped illegible price', text)

    def test_malicious_candidate_and_source_are_escaped_not_executable(self):
        attack = '<script>alert(1)</script>'
        self.rows[0]['dishName'] = attack
        self.rows[0]['scopeNote'] = '"><img src="https://evil.invalid/" onerror="alert(1)">'
        self.write_candidates()
        body = ('Captured source: </script>' + attack).encode('utf-8')
        (self.pack / 'source.txt').write_bytes(body)
        self.capture['files'][1]['sha256'] = hashlib.sha256(body).hexdigest()
        (self.pack / 'capture.json').write_text(json.dumps(dict(restaurantId=self.rid, captures=[self.capture])), encoding='utf-8')
        text, data = self.generate()
        self.assertNotIn(attack, text)
        self.assertIn('&lt;script&gt;alert(1)&lt;/script&gt;', text)
        self.assertEqual(attack, data['rows'][0]['dishName'])
        tags = Markup(text).tags
        self.assertEqual(2, sum(tag == 'script' for tag, _ in tags))
        self.assertFalse(any('onerror' in attrs for _, attrs in tags))
        self.assertFalse(any(attrs.get('src', '').startswith('http') for _, attrs in tags))

    def test_defaults_exact_dropdowns_self_containment_and_csp(self):
        text, data = self.generate()
        tags = Markup(text).tags
        decisions = [attrs for tag, attrs in tags if tag == 'input' and 'data-decision' in attrs]
        self.assertEqual(6, len(decisions))
        self.assertTrue(all('checked' not in attrs for attrs in decisions))
        reviewer = next(attrs for tag, attrs in tags if attrs.get('id') == 'reviewer')
        self.assertEqual('', reviewer['value'])
        self.assertIn('disabled', next(attrs for tag, attrs in tags if attrs.get('id') == 'export'))
        for field in ('serviceChargeMode', 'taxMode', 'priceCompleteness'):
            section = re.search(r'<select id="profile-' + field + r'".*?</select>', text, re.S)[0]
            self.assertIn('value="UNKNOWN" selected', section)
        self.assertEqual(1, len(data['images']))
        self.assertEqual(1, text.count(base64.b64encode(PNG).decode()))
        scripts = re.findall(r'<script>(.*?)</script>', text, re.S)
        expected_hash = base64.b64encode(hashlib.sha256(scripts[0].encode()).digest()).decode()
        self.assertIn('sha256-' + expected_hash, html.unescape(text))
        self.assertIn("connect-src 'none'", html.unescape(text))
        self.assertNotIn('innerHTML', scripts[0])
        for network in ('fetch(', 'XMLHttpRequest', 'WebSocket', 'sendBeacon'):
            self.assertNotIn(network, scripts[0])
        for filename, fields in (('menu_working_sheet.csv', FIELDS), ('outlet_profile.csv', PROFILE_FIELDS)):
            with (ROOT / 'docs/collection/templates' / filename).open(encoding='utf-8-sig') as source:
                self.assertEqual(fields, next(csv.reader(source)))

    def test_missing_image_displays_matching_captured_text(self):
        (self.pack / '01.png').unlink()
        text, _ = self.generate()
        self.assertIn('Page image unavailable', text)
        self.assertIn('Dish 1 RM19.90', text)

    def test_generation_cli_and_protected_paths(self):
        result = subprocess.run([sys.executable, '-B', str(ROOT / 'tools/collection/make_review_page.py'),
                                 self.rid, '--work-dir', str(self.work)], capture_output=True, text=True)
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)
        for path in (self.root / 'data/work', self.root / 'raw/work'):
            with self.assertRaisesRegex(ValueError, 'outside data/ and raw/'):
                make_review_page(self.rid, path)
            self.assertFalse(path.exists())

    def test_changed_image_hash_is_rejected(self):
        (self.pack / '01.png').write_bytes(b'tampered')
        with self.assertRaisesRegex(ValueError, 'SHA-256 mismatch'):
            self.generate()

    @unittest.skipUnless(NODE, 'Node is unavailable')
    def test_actual_js_rm_to_sen_without_float_multiplication(self):
        prices = ['19.90', '8.5', '0.05', '12', '1.234', 'abc', '-1', '', '0', '1e2', '2000.01']
        result = self.run_js("process.stdout.write(JSON.stringify(input.map(value => {try {return api.rmToSen(value);} catch {return 'REJECTED';}})));", prices)
        self.assertEqual(['1990', '850', '5', '1200'] + ['REJECTED'] * 7, result)

    @unittest.skipUnless(NODE, 'Node is unavailable')
    def test_actual_export_approved_only_and_audit_log(self):
        _, data = self.generate()
        states = self.states()
        states[0]['edits']['priceRM'] = '8.5'
        states[0]['edits']['dishName'] = 'Edited, "quoted"\nname'
        result = self.run_js("const before=JSON.stringify(input.data); const result=api.buildExports(input.data,input.states,'Human reviewer',input.profile,input.today); result.unmodified=(before===JSON.stringify(input.data)); process.stdout.write(JSON.stringify(result));",
                             dict(data=data, states=states, profile=self.profile, today=self.today))
        self.assertTrue(result['unmodified'])
        self.assertEqual([self.rows[0]['itemId']], [row['itemId'] for row in result['approved']])
        exported = list(csv.DictReader(StringIO(result['files'][0]['content'].lstrip('\ufeff'))))
        self.assertEqual(1, len(exported))
        self.assertEqual(FIELDS, list(exported[0]))
        self.assertEqual('850', exported[0]['priceSen'])
        self.assertEqual('Edited, "quoted"\nname', exported[0]['dishName'])
        self.assertEqual('Human reviewer', exported[0]['verifiedBy'])
        self.assertEqual(self.today, exported[0]['verifiedDate'])
        self.assertEqual(['APPROVED', 'REJECTED', 'UNCHECKED', 'REVIEWED'], [row['decision'] for row in result['log']])
        self.assertEqual('1990', json.loads(result['log'][0]['oldValues'])['priceSen'])
        self.assertEqual('850', json.loads(result['log'][0]['newValues'])['priceSen'])
        self.assertEqual([f'{self.rid}_approved.csv', f'{self.rid}_outlet_profile_approved.csv', f'{self.rid}_review_log.csv'],
                         [file['name'] for file in result['files']])
        # Feed the actual JS-exported bytes through the normal Python approval path.
        self.approved.write_text(result['files'][0]['content'], encoding='utf-8', newline='')
        profile_path = self.folder / 'profile.csv'
        profile_path.write_text(result['files'][1]['content'], encoding='utf-8', newline='')
        self.assertEqual(1, self.record(outlet_profile=profile_path)['rowCount'])

    @unittest.skipUnless(NODE, 'Node is unavailable')
    def test_actual_export_requires_reviewer_and_explicit_approval(self):
        _, data = self.generate()
        result = self.run_js("let errors=[]; for(const reviewer of ['', 'Human']){try{api.buildExports(input.data,input.states,reviewer,input.profile);}catch(e){errors.push(e.message);}} process.stdout.write(JSON.stringify(errors));",
                             dict(data=data, states=[dict(state, approved=False) for state in self.states()], profile=self.profile))
        self.assertIn('reviewer name', result[0])
        self.assertIn('Approve at least one', result[1])

    @unittest.skipUnless(NODE, 'Node is unavailable')
    def test_excluded_requires_percentage_in_actual_js_and_python(self):
        bad = dict(self.profile, serviceChargeMode='EXCLUDED')
        result = self.run_js("try {api.normalizeProfile(input,'');}catch(e){process.stdout.write(JSON.stringify(e.message));}", bad)
        self.assertIn('EXCLUDED requires', result)
        self.assertTrue(any('EXCLUDED requires' in message for message in validate_profile(bad)))

    @unittest.skipUnless(NODE, 'Node is unavailable')
    def test_plus_plus_stays_unknown_without_percentages(self):
        for note in ('Prices ++', 'Prices plus plus'):
            result = self.run_js("process.stdout.write(JSON.stringify(api.normalizeProfile(input,'')));",
                                 dict(self.profile, note=note, serviceChargeMode='EXCLUDED', serviceChargePct='10'))
            self.assertEqual('UNKNOWN', result['profile']['serviceChargeMode'])
            self.assertEqual('UNKNOWN', result['profile']['taxMode'])
            self.assertEqual('', result['profile']['serviceChargePct'])
            self.assertTrue(result['warnings'])
            self.assertEqual([], validate_profile(result['profile']))
        explicit = dict(self.profile, note='++ means service charge 10% and tax 6%',
                        serviceChargeMode='EXCLUDED', serviceChargePct='10', taxMode='EXCLUDED', taxPct='6')
        result = self.run_js("process.stdout.write(JSON.stringify(api.normalizeProfile(input,'Prices ++')));", explicit)
        self.assertEqual('EXCLUDED', result['profile']['serviceChargeMode'])
        self.assertEqual([], validate_profile(explicit, 'Prices ++'))

    @unittest.skipUnless(NODE, 'Node is unavailable')
    def test_absent_verified_requires_evidence_text(self):
        profile = dict(self.profile, taxMode='ABSENT_VERIFIED')
        result = self.run_js("try {api.normalizeProfile(input,'');}catch(e){process.stdout.write(JSON.stringify(e.message));}", profile)
        self.assertIn('ABSENT_VERIFIED needs evidence', result)
        self.assertTrue(validate_profile(profile))
        self.assertEqual([], validate_profile(dict(profile, note='Menu footer: no tax')))

    def test_receipt_hashes_and_explicit_force(self):
        write_csv(self.approved, FIELDS, self.approved_rows())
        profile_path = self.folder / 'profile.csv'
        write_csv(profile_path, PROFILE_FIELDS, [self.profile])
        result = self.record(outlet_profile=profile_path)
        self.assertEqual(dict(restaurantId=self.rid, reviewer='Human reviewer', date=self.today, rowCount=3,
                              sha256=hashlib.sha256(self.approved.read_bytes()).hexdigest(),
                              outletProfileSha256=hashlib.sha256(profile_path.read_bytes()).hexdigest()), result)
        receipt = self.folder / 'approval.json'
        before = receipt.read_bytes()
        with self.assertRaisesRegex(ValueError, 'already exists'):
            self.record()
        self.assertEqual(before, receipt.read_bytes())
        write_csv(self.approved, FIELDS, self.approved_rows()[:1])
        self.assertEqual(1, self.record(force=True)['rowCount'])
        self.assertNotEqual(before, receipt.read_bytes())

    def test_unverified_sheet_is_rejected(self):
        write_csv(self.approved, FIELDS, self.rows)
        with self.assertRaisesRegex(ValueError, 'verifiedBy'):
            self.record()
        self.assertFalse((self.folder / 'approval.json').exists())

    def test_mismatched_restaurant_is_rejected(self):
        rows = self.approved_rows()
        rows[0]['restaurantId'] = 'T93002'
        write_csv(self.approved, FIELDS, rows)
        with self.assertRaisesRegex(ValueError, 'does not match'):
            self.record()

    def test_unknown_item_id_is_rejected(self):
        rows = self.approved_rows()
        rows[0]['itemId'] = self.rid + '-I999'
        write_csv(self.approved, FIELDS, rows)
        with self.assertRaisesRegex(ValueError, 'Unknown itemId'):
            self.record()

    def test_future_and_invalid_verification_dates_are_rejected(self):
        for value in ((date.today() + timedelta(days=1)).isoformat(), '2026-02-30', '2026-2-1'):
            rows = self.approved_rows()
            for row in rows:
                row['verifiedDate'] = value
            write_csv(self.approved, FIELDS, rows)
            with self.assertRaises(ValueError):
                self.record()
        self.assertFalse((self.folder / 'approval.json').exists())

    def test_normal_validator_still_rejects_bad_evidence(self):
        rows = self.approved_rows()
        rows[0]['portionEvidence'] = 'GUESSED'
        write_csv(self.approved, FIELDS, rows)
        with self.assertRaisesRegex(ValueError, 'portionEvidence'):
            self.record()

    def test_mixed_reviewers_and_empty_approval_are_rejected(self):
        rows = self.approved_rows()
        rows[1]['verifiedBy'] = 'Different reviewer'
        write_csv(self.approved, FIELDS, rows)
        with self.assertRaisesRegex(ValueError, 'single reviewer'):
            self.record()
        write_csv(self.approved, FIELDS, [])
        with self.assertRaisesRegex(ValueError, 'no rows'):
            self.record()

    def test_invalid_profile_is_rejected_without_receipt(self):
        write_csv(self.approved, FIELDS, self.approved_rows())
        profile_path = self.folder / 'profile.csv'
        for changes in (dict(serviceChargeMode='EXCLUDED'), dict(taxMode='ABSENT_VERIFIED'),
                        dict(restaurantId='T93002'), dict(serviceChargeMode='EXCLUDED', serviceChargePct='10', note='Prices ++')):
            write_csv(profile_path, PROFILE_FIELDS, [dict(self.profile, **changes)])
            with self.assertRaises(ValueError):
                self.record(outlet_profile=profile_path)
        self.assertFalse((self.folder / 'approval.json').exists())

    def test_record_cli_valid_then_existing_receipt_rejection(self):
        write_csv(self.approved, FIELDS, self.approved_rows())
        command = [sys.executable, '-B', str(ROOT / 'tools/collection/record_approval.py'),
                   str(self.approved), '--restaurants', str(self.registry)]
        for expected in (0, 1):
            result = subprocess.run(command, capture_output=True, text=True)
            self.assertEqual(expected, result.returncode, result.stdout + result.stderr)
        self.assertIn('already exists', result.stdout)
        result = subprocess.run(command + ['--force'], capture_output=True, text=True)
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)


if __name__ == '__main__':
    unittest.main()
