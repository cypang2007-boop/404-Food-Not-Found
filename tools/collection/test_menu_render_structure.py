import unittest

from capture_menu import PageFacts, menu_facts, named_table_prices


class NamedTableTest(unittest.TestCase):
    def test_cells_pairs_variants_and_excludes_non_fixed_prices(self):
        actual = list(named_table_prices([
            dict(title='Toast', price='RM 5.90', context='BREAKFAST_SET'),
            dict(title='Tea', price='Hot RM 4.00 / Iced RM 4.50', context=''),
            dict(title='Juice', price='RM 11.90 (with ice) / RM 13.90 (without ice)', context=''),
            dict(title='Ambiguous', price='From RM 3.00', context=''),
        ]))
        self.assertEqual([
            ('Toast','', '5.90'), ('Tea','Hot','4.00'), ('Tea','Iced','4.50'),
            ('Juice','With ice','11.90'), ('Juice','Without ice','13.90'),
        ],[(row['itemName'],row['variant'],row['priceRM']) for row in actual])

    def test_table_extractor_does_not_fall_back_to_description(self):
        page = PageFacts(b'')
        page.text = ['A verbose description', 'RM 5.90']
        page.named_price_rows = []
        actual = list(menu_facts(page,dict(capturedAt='2026-12-04',menuKind='UNKNOWN')))
        self.assertEqual([],actual)
