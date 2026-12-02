"""Offline synthetic promotion tests. Real staging and production are never used."""
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

import promote_integration as promotion
from geo_common import canonical, digest, read_json


class PromotionTest(unittest.TestCase):
    def setUp(self):
        temp = TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name).resolve()
        self.work = self.root / 'work'
        self.output = self.work / 'promotion'
        self.data = self.root / 'data'
        self.data.mkdir()
        (self.root / 'backend').mkdir()
        (self.root / 'backend/pom.xml').write_text('<project/>')
        (self.root / 'AGENTS.md').write_text('Fixture')
        self.orig = {'restaurants.txt': b'old restaurants\n', 'destination_zones.txt': b'old zones\n'}
        self.new = {'restaurants.txt': b'staged restaurants\n', 'destination_zones.txt': b'staged zones\n'}
        for name, content in self.orig.items():
            (self.data / name).write_bytes(content)
            staged = self.work / 'staging' / promotion.TARGETS[name]
            staged.parent.mkdir(parents=True, exist_ok=True)
            staged.write_bytes(self.new[name])
            (staged.parent / 'SHA256SUMS').write_text('Fixture checksums')
        (self.data / 'untouched.txt').write_bytes(b'preserved\n')
        zones = digest(self.work / 'staging/geo/destination_zones.txt')
        candidate = digest(self.work / 'staging/price/restaurants_candidate.txt')
        (self.work / promotion.GEO_RECEIPT).write_bytes(canonical({'hashes': {'staged': {'destination_zones.txt': zones}}}))
        (self.work / promotion.INTEGRATION_RECEIPT).write_bytes(canonical(
            {'hashes': {'geoFiles': {'destination_zones.txt': zones}, 'restaurants_candidate.txt': candidate}}))
        self.orig_hashes = promotion.snapshot(self.root)

        def fake_git(root, *args):
            return promotion.BRANCH if args[0] == 'branch' else ''

        patches = {
            'RESTAURANTS': self.orig_hashes['data/restaurants.txt'], 'EXPECTED_DATA_FILES': 3,
            'verify_geo': lambda *args: None, 'verify_integration': lambda *args: None, 'git': fake_git,
            'mark_rollback': lambda root: 'fixture-head',
            'describe_changes': lambda root, payload: {name: 'fixture diff' for name in payload},
        }
        fixture = patch.multiple(promotion, **patches)
        fixture.start()
        self.addCleanup(fixture.stop)
        self.proof = {'java': 'fixture Java check', 'mavenExit': 0, 'maven': {'tests': 3},
                      'baselineOnlyFailures': {}}
        rehearsal = patch.object(promotion, 'rehearse', return_value=self.proof)
        self.rehearse = rehearsal.start()
        self.addCleanup(rehearsal.stop)
        quiet = redirect_stdout(StringIO())
        quiet.__enter__()
        self.addCleanup(quiet.__exit__, None, None, None)

    def test_named_failures_for_changed_staging_baseline_and_missing_receipt(self):
        staging = self.work / 'staging'
        for changed in (staging / 'price/restaurants_candidate.txt', staging / 'geo/destination_zones.txt'):
            current = changed.read_bytes()
            changed.write_bytes(b'tampered\n')
            with self.assertRaisesRegex(ValueError, 'Approved hashes and bundle integrity'):
                promotion.dry_run(self.work, self.root)
            self.assertFalse((self.output / promotion.PLAN).exists())
            changed.write_bytes(current)
        baseline = self.data / 'restaurants.txt'
        baseline.write_bytes(b'changed\n')
        with self.assertRaisesRegex(ValueError, 'Protected restaurant baseline'):
            promotion.dry_run(self.work, self.root)
        baseline.write_bytes(self.orig['restaurants.txt'])
        for name, gate in ((promotion.INTEGRATION_RECEIPT, 'Integration'), (promotion.GEO_RECEIPT, 'Geo')):
            path = self.work / name
            saved = path.read_bytes()
            path.unlink()
            with self.assertRaisesRegex(ValueError, gate + ' approval receipt exists'):
                promotion.dry_run(self.work, self.root)
            path.write_bytes(saved)
        self.rehearse.assert_not_called()

    def test_dry_run_checks_every_data_file_and_hash_changes_token(self):
        first = promotion.dry_run(self.work, self.root)
        self.assertEqual(self.orig_hashes, promotion.snapshot(self.root))
        audit = read_json(self.output / 'promotion_protected_data_check.json')
        self.assertTrue(audit['identical'])
        self.assertEqual(self.orig_hashes, audit['before'])
        self.assertFalse((self.output / 'backup').exists())
        body = read_json(self.output / promotion.MANIFEST)['body']
        body['inputs']['files']['restaurants.txt']['new'] = '0' * 64
        self.assertNotEqual(first, promotion.token_for(body))
        self.assertEqual(first, promotion.dry_run(self.work, self.root))
        (self.work / 'staging/price/SHA256SUMS').write_text('Different fixture checksums')
        self.assertNotEqual(first, promotion.dry_run(self.work, self.root))

    def test_surefire_signature_resolves_to_the_baseline_method_selector(self):
        backend = self.root / 'backend'
        reports = backend / 'target/surefire-reports'
        reports.mkdir(parents=True)
        (reports / 'TEST-fixture.xml').write_text(
            '<testsuite tests="1" failures="1" errors="0" skipped="0">'
            '<testcase classname="com.foodnotfound.ZoneAssignerTest" name="realZonesFileLoads(Path)">'
            '<failure message="no polygons defined yet"/></testcase></testsuite>')
        stats, _, failures = promotion.suite_results(backend)
        self.assertEqual(1, stats['failures'])
        self.assertEqual({'com.foodnotfound.ZoneAssignerTest#realZonesFileLoads': 'no polygons defined yet'},
                         failures)

    def test_apply_requires_plan_correct_token_and_current_inputs(self):
        with self.assertRaisesRegex(ValueError, 'Expected a regular staged file'):
            promotion.apply('Fixture owner', 'wrong', self.work, self.root)
        token = promotion.dry_run(self.work, self.root)
        plan = self.output / promotion.PLAN
        original = plan.read_bytes()
        plan.unlink()
        with self.assertRaisesRegex(ValueError, 'Expected a regular staged file'):
            promotion.apply('Fixture owner', token, self.work, self.root)
        plan.write_bytes(original)
        with self.assertRaisesRegex(ValueError, 'Token mismatch'):
            promotion.apply('Fixture owner', 'wrong', self.work, self.root)
        (self.data / 'untouched.txt').write_bytes(b'changed after plan\n')
        with self.assertRaisesRegex(ValueError, 'Promotion inputs changed'):
            promotion.apply('Fixture owner', token, self.work, self.root)
        self.assertFalse((self.output / 'backup').exists())

    def test_apply_rolls_back_when_second_replace_fails(self):
        token = promotion.dry_run(self.work, self.root)
        put = promotion.put
        writes = []

        def fail_once(dataset, name, content):
            writes.append(name)
            if len(writes) == 2:
                raise OSError('fixture second write failed')
            put(dataset, name, content)

        with patch.object(promotion, 'put', side_effect=fail_once):
            with self.assertRaisesRegex(OSError, 'second write failed'):
                promotion.apply('Fixture owner', token, self.work, self.root)
        self.assertEqual(['restaurants.txt', 'destination_zones.txt'] * 2, writes)
        self.assertEqual(self.orig_hashes, promotion.snapshot(self.root))
        self.assertFalse((self.output / promotion.RECEIPT).exists())
        for name, content in self.orig.items():
            self.assertEqual(content, (self.output / 'backup' / name).read_bytes())

    def test_apply_rolls_back_when_loader_fails(self):
        token = promotion.dry_run(self.work, self.root)
        self.rehearse.side_effect = ValueError('fixture loader failed')
        with self.assertRaisesRegex(ValueError, 'fixture loader failed'):
            promotion.apply('Fixture owner', token, self.work, self.root)
        self.assertEqual(self.orig_hashes, promotion.snapshot(self.root))
        self.assertFalse((self.output / promotion.RECEIPT).exists())

    def test_apply_round_trip_copies_only_two_files_and_records_receipt(self):
        token = promotion.dry_run(self.work, self.root)
        path = promotion.apply('Fixture owner', token, self.work, self.root)
        receipt = read_json(path)
        self.assertEqual('OWNER_PROMOTION_CONFIRMATION', receipt['method'])
        self.assertEqual(token, receipt['token'])
        self.assertEqual(promotion.TAG, receipt['rollbackTag'])
        for name, content in self.new.items():
            self.assertEqual(content, (self.data / name).read_bytes())
            self.assertEqual(self.orig[name], (self.output / 'backup' / name).read_bytes())
        self.assertEqual(self.orig_hashes['data/untouched.txt'], digest(self.data / 'untouched.txt'))
        self.assertFalse((self.output / 'promotion.apply.lock').exists())

