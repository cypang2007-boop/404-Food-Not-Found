"""Importer safety and synthetic outcomes; no production dataset access."""
import csv
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

from import_working_sheet import ROOT, FIELDS, PROFILE, BRANCH, run_import
from fixtures.create_fixture import IDS, create_fixture, write_csv


def output_rows(folder, name):
    with (folder / f'{name}.txt').open(encoding='utf-8') as source:
        source.readline()
        return list(csv.DictReader(source, delimiter='|'))


class ImportToolTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.args = create_fixture(self.root)
        self.output = self.root / 'out'

    def edit(self, key, header, change):
        path = self.args[key]
        with path.open(newline='', encoding='utf-8') as source:
            rows = list(csv.DictReader(source))
        change(rows)
        write_csv(path, header, rows)

    def test_valid_expansion_and_deterministic_output(self):
        ok, report = run_import(**self.args, out_dir=self.output)
        self.assertTrue(ok, report)
        items = output_rows(self.output, 'price_items')
        self.assertEqual(8, len(items))
        self.assertEqual(set(IDS[:5]), {item['restaurantId'] for item in items})
        self.assertEqual(1, sum(item['mealType'] == 'SIDE' for item in items))
        self.assertIn('SIDE kept; not main-meal', report)
        self.assertTrue(all(not (set(item) & {'verifiedBy', 'verifiedDate', 'sourcePhoto'}) for item in items))
        for rid in IDS[3:5]:
            branch = next(item for item in items if item['restaurantId'] == rid)
            self.assertTrue(branch['itemId'].startswith(rid + '-'))
            self.assertTrue(branch['dishId'].startswith(rid + '-'))
            self.assertEqual(f'{IDS[2]}-MENU-01', branch['menuAssetId'])
        profiles = {p['restaurantId']: p for p in output_rows(self.output, 'price_profile')}
        self.assertEqual('PARTIAL_MENU', profiles[IDS[3]]['priceCompleteness'])
        self.assertEqual('COMPLETE_MENU', profiles[IDS[4]]['priceCompleteness'])
        self.assertEqual('UNKNOWN', profiles[IDS[0]]['taxMode'])
        self.assertEqual('', profiles[IDS[0]]['taxPct'])
        self.assertEqual(3, len(output_rows(self.output, 'menu_assets')))
        self.assertEqual(1, len(output_rows(self.output, 'storefront_photos')))
        second = self.root / 'out2'
        self.assertTrue(run_import(**self.args, out_dir=second)[0])
        for path in self.output.iterdir():
            self.assertEqual(path.read_bytes(), (second / path.name).read_bytes())
        with self.assertRaises(ValueError):
            run_import(**self.args, out_dir=self.output)

    def test_bad_sheet_rows_refuse_all_txt_outputs(self):
        for field, value, expected in [('verifiedBy', '', 'verifiedBy'),
                                       ('verifiedDate', '', 'verifiedDate'),
                                       ('portionEvidence', 'GUESSED', 'portionEvidence')]:
            with self.subTest(field=field):
                self.edit('sheet', FIELDS, lambda rows: rows[0].update({field: value}))
                out = self.root / field
                ok, report = run_import(**self.args, out_dir=out)
                self.assertFalse(ok)
                self.assertIn(expected, report)
                self.assertEqual([], list(out.glob('*.txt')) if not (out / 'import_report.txt').exists()
                                 else [p for p in out.glob('*.txt') if p.name != 'import_report.txt'])
                self.edit('sheet', FIELDS, lambda rows: rows[0].update({field: 'Synthetic verifier'
                          if field == 'verifiedBy' else '2026-12-01' if field == 'verifiedDate'
                          else 'LABELLED_ON_MENU'}))

    def test_duplicate_variant_rejected(self):
        self.edit('sheet', FIELDS, lambda rows: rows.append(dict(rows[0], itemId='T91001-I999')))
        ok, report = run_import(**self.args, out_dir=self.output)
        self.assertFalse(ok)
        self.assertIn('duplicate dishId + variantLabel', report)

    def test_excluded_without_percentage_rejected(self):
        self.edit('profiles', PROFILE, lambda rows: rows[0].update(serviceChargeMode='EXCLUDED'))
        ok, report = run_import(**self.args, out_dir=self.output)
        self.assertFalse(ok)
        self.assertIn('EXCLUDED requires positive integer percentage', report)

    def test_branch_requires_verification(self):
        self.edit('branches', BRANCH, lambda rows: rows[0].update(verifiedBy=''))
        ok, report = run_import(**self.args, out_dir=self.output)
        self.assertFalse(ok)
        self.assertIn('applicability verification', report)

    def test_forbidden_destinations_and_cli_redirect(self):
        for path in (ROOT / 'data', ROOT / 'data/no-write', self.args['restaurants'].parent,
                     self.args['restaurants'].parent / 'nested'):
            with self.subTest(path=path), self.assertRaises(ValueError):
                run_import(**self.args, out_dir=path)
        command = [sys.executable, str(ROOT / 'tools/collection/import_working_sheet.py'),
                   str(self.args['sheet']), '--restaurants', str(self.args['restaurants']),
                   '--raw', str(self.args['raw']), '--out-dir', str(ROOT / 'data/no-write')]
        result = subprocess.run(command, capture_output=True, text=True)
        self.assertEqual(1, result.returncode)
        self.assertIn('REJECTED', result.stdout)
        self.assertTrue(run_import(**self.args, out_dir=self.output)[0])
        result = subprocess.run([*command[:-1], str(self.output), '--force-new-dir', str(self.root / 'fresh')],
                                capture_output=True, text=True)
        self.assertEqual(0, result.returncode, result.stdout)


if __name__ == '__main__':
    unittest.main()
