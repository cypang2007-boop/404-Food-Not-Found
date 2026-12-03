"""Offline checks of collective portion choices and isolated add-on handling."""
import unittest
from unittest.mock import patch

import prepare_batch as prep
from batch_common import digest
import test_batch_approval as batch_fixtures


def proposal(item, tier='A', quote='served with rice'):
    return dict(rowRef=item, flag='PORTION_PROPOSED', note=(
        f'PROPOSE CONVENTIONAL_SINGLE_SERVE | tier={tier} | evidence="{quote}" | scope=main | '
        'page=01.png | region=under item | uncertainty=none'))


class PortionTest(unittest.TestCase):
    def setUp(self):
        self.batch = batch_fixtures.BatchTest()
        self.batch.setUp()
        self.addCleanup(self.batch.doCleanups)
        self.item = self.batch.rows[2]['itemId']

    def flags(self, **kwargs):
        path = self.batch.folder / 'flags.csv'
        lines = path.read_text(encoding='utf-8').splitlines()
        note = proposal(self.item, **kwargs)['note'].replace('"', '""')
        path.write_text('\n'.join(line for line in lines if not line.startswith(self.item + ','))
                        + f'\n{self.item},PORTION_PROPOSED,"{note}"\n', encoding='utf-8')

    def test_visual_tiers_and_exceptions(self):
        self.flags()
        first = self.batch.prepare()
        self.assertEqual('VISUAL_ONLY', first['portions']['proposals'][0]['status'])
        self.assertEqual([], first['portions']['accepted'])
        visual = self.batch.prepare(portion_confirm_visual=[self.item])
        self.assertEqual([self.item], visual['portions']['accepted'])
        self.assertNotEqual(first['confirmationToken'], visual['confirmationToken'])
        self.flags(tier='B')
        with patch.object(prep, 'local_pdf_text', return_value=({'01.png': 'served with rice'}, '')):
            baseline = self.batch.prepare()
            enabled = self.batch.prepare(portion_tiers='A,B')
            excepted = self.batch.prepare(portion_tiers='A,B', portion_except=[self.item])
        self.assertEqual([], baseline['portions']['accepted'])
        self.assertEqual([self.item], enabled['portions']['accepted'])
        self.assertEqual([], excepted['portions']['accepted'])
        self.assertEqual(3, len({m['confirmationToken'] for m in (baseline, enabled, excepted)}))

    def test_mechanical_and_quote_rejections(self):
        self.flags()
        row = self.batch.rows[2]
        original = dict(row)
        for change in (dict(dishName='Sharing platter'), dict(variantLabel='per 100g'), dict(isPromo='Y'),
                       dict(dishName='Kids meal'), dict(mealType='SIDE'), {}):
            with self.subTest(change=change):
                row.update(original | change)
                self.batch.fixture.write_candidates()
                with patch.object(prep, 'local_pdf_text', return_value=({'01.png': 'unrelated description'}, '')):
                    result = self.batch.prepare()
                self.assertEqual('REJECTED_BY_CHECK', result['portions']['proposals'][0]['status'])

    def test_addon_clear_makes_proposal_eligible_and_approval_preserves_drafts(self):
        self.flags()
        folder = self.batch.folder
        row = self.batch.rows[2]
        row['scopeNote'] = '(All drinks with ice - additional RM 2)'
        self.batch.fixture.write_candidates()
        for item_line in ('Dish 3    19.90', 'Dish 3 extra    19.90', 'Dish 3    15'):
            with patch.object(prep, 'local_pdf_text', return_value=({'01.png': item_line +
                              '\nserved with rice\n(All drinks with ice - additional RM 2)'}, '')):
                held = self.batch.prepare()
                self.assertEqual('HELD_NOT_ELIGIBLE', held['portions']['proposals'][0]['status'])
                manifest = self.batch.prepare(clear_addons=True)
            self.assertEqual([self.item] if item_line == 'Dish 3    19.90' else [], manifest['portions']['accepted'])
        with patch.object(prep, 'local_pdf_text', return_value=({'01.png': 'Dish 3    19.90\nserved with rice\n'
                              '(All drinks with ice - additional RM 2)'}, '')):
            manifest = self.batch.prepare(clear_addons=True, include=[self.batch.rows[1]['itemId']])
        before = {name: digest(folder / name) for name in ('candidate.csv', 'flags.csv')}
        self.assertTrue(all(status == 'PASS' for status in self.batch.confirm_fixture(manifest).values()))
        from batch_common import csv_rows
        from validate_working_sheet import FIELDS
        rows = csv_rows(folder / f'{self.batch.rid}_approved.csv', FIELDS)
        self.assertEqual(['UNKNOWN', 'STANDARD_SINGLE'], [row['portionClass'] for row in rows])
        self.assertEqual(['NONE', 'CONVENTIONAL_SINGLE_SERVE'], [row['portionEvidence'] for row in rows])
        self.assertEqual(before, {name: digest(folder / name) for name in before})
