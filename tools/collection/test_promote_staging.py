"""Synthetic approval, append, and rollback tests for the enrichment promotion."""
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

import promote_staging as p


class EnrichmentPromotionTests(unittest.TestCase):
    def setUp(self):
        temp = TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name).resolve()
        self.work = self.root / 'collection_work/R01148'
        self.stage = self.work / p.STAGING
        self.stage.mkdir(parents=True)
        self.data = self.root / 'data'
        self.data.mkdir()
        self.output = self.work / 'promotion'
        (self.root / 'backend').mkdir()
        (self.root / 'backend/pom.xml').write_text('<project/>')
        self.headers = {'price_items.txt': b'#schema=price_items.v1|source=Member 2 enrichment\nitemId|restaurantId\n',
                        'price_profile.txt': b'#schema=price_profile.v1|source=Member 2 enrichment\nrestaurantId|note\n'}
        self.staged = {'price_items.txt': self.headers['price_items.txt'] + b'R01148-I001|R01148\n',
                       'price_profile.txt': self.headers['price_profile.txt'] + b'R01148|fixture\n',
                       'menu_assets.txt': b'#schema=asset\nrestaurantId\n',
                       'storefront_photos.txt': b'#schema=photo\nrestaurantId\n',
                       'import_report.txt': b'IMPORT_STATUS=OK\n', 'compatibility.json': b'{}\n'}
        for name, blob in self.staged.items():
            (self.stage/name).write_bytes(blob)
        (self.work/'approval.json').write_bytes(b'fixture receipt')
        for name, blob in self.headers.items():
            (self.data/name).write_bytes(blob)
        (self.data/'restaurants.txt').write_bytes(b'#schema=restaurants.v2\nrestaurantId\nR01148\nR00001\n')
        for name in p.PROTECTED[1:]:
            (self.data/name).write_bytes(b'protected')
        for number in range(49):
            (self.data/f'fixture-{number}.txt').write_bytes(b'untouched')
        self.orig = p.snapshot(self.root)

        def fake_replay(work, root, staged):
            p.require(staged == self.staged, 'Changed stage differs from approved export')
            return p.digest(work/'approval.json')

        patches = patch.multiple(p, replay_approval=fake_replay,
                                 TARGETS={'price_items.txt':1,'price_profile.txt':1},
                                 RESTAURANTS_SHA=self.orig['data/restaurants.txt'],
                                 git=lambda root,*args: p.BRANCH if args[0]=='branch' else '',
                                 mark_rollback=lambda root,tag: 'fixture-head',
                                 differences=lambda proof: [])
        patches.start()
        self.addCleanup(patches.stop)
        proof = patch.object(p,'rehearse', return_value={'fixture':True})
        self.rehearse = proof.start()
        self.addCleanup(proof.stop)
        quiet = redirect_stdout(StringIO())
        quiet.__enter__()
        self.addCleanup(quiet.__exit__,None,None,None)

    def test_different_source_passes_and_live_schema_line_is_preserved(self):
        for name in p.TARGETS:
            staged = self.staged[name].replace(b'Member 2 enrichment', b'working_sheet_import')
            self.staged[name] = staged
            (self.stage/name).write_bytes(staged)
        token = p.dry_run(self.work, self.root)
        self.assertIsNotNone(token)
        prepared, _ = p.build_appends(self.headers, self.staged, p.RID)
        for name, blob in prepared.items():
            self.assertEqual(self.headers[name].splitlines()[0], blob.splitlines()[0])
            self.assertTrue(blob.startswith(self.headers[name]))
        self.assertEqual(self.orig, p.snapshot(self.root))

    def test_schema_name_or_version_difference_fails(self):
        for schema in (b'price_items.v2', b'different_items.v1'):
            with self.subTest(schema=schema):
                staged = dict(self.staged)
                staged['price_items.txt'] = staged['price_items.txt'].replace(b'price_items.v1', schema)
                with self.assertRaisesRegex(ValueError, 'schema name/version'):
                    p.build_appends(self.headers, staged, p.RID)

    def test_added_removed_and_reordered_columns_fail(self):
        original = self.staged['price_profile.txt']
        for columns, row in ((b'restaurantId|note|extra', b'R01148|fixture|value'),
                             (b'restaurantId', b'R01148'),
                             (b'note|restaurantId', b'fixture|R01148')):
            with self.subTest(columns=columns):
                staged = dict(self.staged)
                staged['price_profile.txt'] = original.splitlines()[0] + b'\n' + columns + b'\n' + row + b'\n'
                with self.assertRaisesRegex(ValueError, 'column header differs'):
                    p.build_appends(self.headers, staged, p.RID)

    def test_duplicate_restaurant_and_cross_outlet_item_id_are_refused(self):
        live = dict(self.headers)
        live['price_profile.txt'] += b'R01148|prior\n'
        with self.assertRaisesRegex(ValueError,'already has live rows'):
            p.build_appends(live,self.staged,p.RID)
        live = dict(self.headers)
        live['price_items.txt'] += b'R01148-I001|R00001\n'
        with self.assertRaisesRegex(ValueError,'Duplicate or empty itemId'):
            p.build_appends(live,self.staged,p.RID)

    def test_changed_staged_file_blocks_dry_run(self):
        (self.stage/'price_items.txt').write_bytes(self.staged['price_items.txt']+b'changed')
        self.assertIsNone(p.dry_run(self.work,self.root))
        self.assertIn('Changed stage', (self.output/p.PLAN).read_text())
        self.rehearse.assert_not_called()

    def test_wrong_token_refused_and_dry_run_preserves_all_55_files(self):
        token = p.dry_run(self.work,self.root)
        self.assertIsNotNone(token)
        self.assertEqual(self.orig,p.snapshot(self.root))
        self.assertTrue(p.read_json(self.output/'promotion_protected_data_check.json')['identical'])
        with self.assertRaisesRegex(ValueError,'Wrong token'):
            p.apply('Fixture owner','wrong',self.work,self.root)
        self.assertFalse((self.output/'backup').exists())

    def test_apply_appends_after_other_rows_without_rewriting_them(self):
        previous = b'R00001-I001|R00001'
        (self.data/'price_items.txt').write_bytes(self.headers['price_items.txt']+previous)
        token = p.dry_run(self.work,self.root)
        receipt = p.read_json(p.apply('Fixture owner',token,self.work,self.root))
        self.assertEqual('OWNER_PROMOTION_CONFIRMATION',receipt['method'])
        self.assertEqual(p.APPROVAL_TOKEN,receipt['batchApprovalToken'])
        self.assertEqual(self.headers['price_items.txt']+previous+b'\nR01148-I001|R01148\n',
                         (self.data/'price_items.txt').read_bytes())
        self.assertEqual(self.headers['price_items.txt']+previous,
                         (self.output/'backup/price_items.txt').read_bytes())
        self.assertEqual(self.orig['data/restaurants.txt'],p.digest(self.data/'restaurants.txt'))

    def test_failure_mid_apply_restores_both_files(self):
        token = p.dry_run(self.work,self.root)
        put = p.put
        writes = []

        def fail_second(dataset,name,blob,*,allowed):
            writes.append(name)
            if len(writes) == 2:
                raise OSError('injected second write failure')
            put(dataset,name,blob,allowed=allowed)

        with patch.object(p,'put',side_effect=fail_second):
            with self.assertRaisesRegex(OSError,'second write failure'):
                p.apply('Fixture owner',token,self.work,self.root)
        self.assertEqual(list(p.TARGETS)*2,writes)
        self.assertEqual(self.orig,p.snapshot(self.root))
        self.assertFalse((self.output/p.RECEIPT).exists())

