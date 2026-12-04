import unittest
from vishal_web_evidence import CONFIRMED_MAINS, observation_key, select_fixed, vishal_portions


class VishalSelectionTest(unittest.TestCase):
    def setUp(self):
        self.facts = [dict(itemName=f'Dish {index}',menuCategory='Meals',menuSubcategory='',priceRM='10.00')
                      for index in range(226)]
        self.facts.extend(dict(itemName=f'Held {index}',menuCategory='Meals',menuSubcategory='',priceRM='')
                          for index in range(17))
        self.exclusions=[f'Dish {index}' for index in range(6)]

    def test_empty_exclusion_list_includes_all_fixed_prices(self):
        fixed = select_fixed(self.facts,[])
        self.assertEqual(226,len(fixed))
        self.assertTrue(all(row['priceRM'] for row in fixed))

    def test_only_the_six_confirmed_meals_are_classified_as_main(self):
        facts = [dict(itemName=name,portionClassObserved='PROPOSED_STANDARD_SINGLE',
                      section='meals',portionReviewReason='Evidence-backed main') for name in sorted(CONFIRMED_MAINS)]
        facts.append(dict(itemName='Vegetarian Junior Meal',portionClassObserved='JUNIOR',
                          section='meals',portionReviewReason='Junior label',menuType='MEAL_OR_RICE'))
        items = [dict(itemId=str(i)) for i in range(7)]
        review = vishal_portions([{'items':facts}],items)
        self.assertEqual([str(i) for i in range(6)],review['accepted'])
        self.assertEqual('HOLD',review['classifications']['6']['status'])
        self.assertTrue(review['ownerConfirmedBeforeBatch'])

    def test_six_owner_exclusions_leave_220_fixed_prices(self):
        accepted=select_fixed(self.facts,self.exclusions)
        self.assertEqual(220,len(accepted))
        self.assertTrue(all(row['priceRM'] for row in accepted))
        self.assertTrue({row['itemName'] for row in accepted}.isdisjoint(self.exclusions))

    def test_held_row_cannot_count_as_one_of_the_six(self):
        with self.assertRaisesRegex(ValueError,'one exact fixed-price row'):
            select_fixed(self.facts,self.exclusions[:-1]+['Held 0'])

    def test_duplicate_name_requires_the_subcategory_key(self):
        self.facts[6].update(itemName='Dish 0',menuSubcategory='Specials')
        with self.assertRaisesRegex(ValueError,'one exact fixed-price row'):
            select_fixed(self.facts,self.exclusions)
        self.assertEqual(220,len(select_fixed(self.facts,[observation_key(self.facts[0]),*self.exclusions[1:]])))

    def test_two_selectors_for_one_row_do_not_count_twice(self):
        with self.assertRaisesRegex(ValueError,'six distinct rows'):
            select_fixed(self.facts,self.exclusions[:-1]+[observation_key(self.facts[0])])
