from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

import batch_common
from automation_common import save
from promote_staging import append_wave_table, patch_wave_fields, wave_plan
from run_wave1 import canonical_url, osm_qc, select


class Wave1Test(unittest.TestCase):
    def test_url_normalization_does_not_drop_query_or_accept_credentials(self):
        self.assertEqual('https://menu.example/menu?a=1', canonical_url('https://MENU.example:443/menu?a=1#food'))
        self.assertEqual('', canonical_url('https://name@menu.example/menu'))

    def test_osm_qc_holds_conflicts_and_invalid_phones(self):
        def quality(field, old, proposed, tags=None, version=7, identity=True):
            return osm_qc(field, old, proposed, tags or {}, exact_identity=identity, version=version)

        self.assertEqual(('FILL_EMPTY','PASS'), quality('phone','','03-1234 5678'))
        self.assertEqual(('FILL_EMPTY','HELD_PHONE_FORMAT_OR_VARIANTS'), quality('phone','','03-1234 5678; 9999'))
        self.assertEqual(('FILL_EMPTY','HELD_MISSING_OSM_VERSION'), quality('phone','','03-1234 5678',version=''))
        self.assertEqual(('CONFLICT','HELD_CONFLICT'), quality('address','1 Jalan A','1 Jalan B'))
        self.assertEqual(('UPGRADE','PASS'), quality('address','Kuala Lumpur','1 Jalan B, Kuala Lumpur',
                         {'addr:city':'Kuala Lumpur','addr:street':'Jalan B'}))
        self.assertEqual(('FILL_EMPTY','HELD_WEBSITE_POLICY'), quality('website','','https://shop.wixsite.com'))
        self.assertEqual(('FILL_EMPTY','HELD_OSM_NAME_CHANGED_OR_UNAVAILABLE'),
                         quality('phone','','03-1234 5678',identity=False))

    def test_selection_excludes_pilot_and_counts_distinct_chain_brands(self):
        values = [('R01148','Jake','A_', ''),('R00001','One','A_', ''),('R00002','One','A_', ''),
                  ('R00003','Two','A_', ''),('R00004','Three','A_', ''),('R00005','','C_', 'https://example.org')]
        selected = select([dict(restaurantId=rid, brand=brand, pipeline_order=group, known_source_url=url,
                                distanceKm=index) for index,(rid,brand,group,url) in enumerate(values)], 10)
        self.assertEqual(['R00001','R00003','R00004','R00005'], [row['restaurantId'] for row in selected])

    def test_collective_token_binds_outlet_manifests_and_exclusions(self):
        with TemporaryDirectory() as directory, patch.object(batch_common,'collective_entries') as entries:
            root = Path(directory).resolve()
            entries.return_value = {'R00001': dict(token='abc',manifestSha256='0'*64)}
            manifest = batch_common.prepare_collective(['R00001','R00002'], ['R00002'], root)
            path = root/'collective_batch_manifest.json'
            token = manifest['confirmationToken']
            self.assertEqual(['R00002'], manifest['excluded'])
            self.assertEqual(entries.return_value, batch_common.verify_collective(path,token,root))
            with self.assertRaises(ValueError):
                batch_common.verify_collective(path,'wrong',root)
            entries.return_value = {'R00001': dict(token='def',manifestSha256='1'*64)}
            with self.assertRaises(ValueError):
                batch_common.verify_collective(path,token,root)

    def test_supplement_review_binds_contacts_and_registry(self):
        with TemporaryDirectory() as directory:
            root = Path(directory).resolve()
            baseline = root/'restaurants.txt'
            registry = b'restaurantId|osmType|osmId\nR00001|node|15\n'
            baseline.write_bytes(registry)
            candidate = dict(restaurantId='R00001',field='phone',currentValue='',proposedValue='03-12345678',
                             sourceUrl='https://www.openstreetmap.org/node/15/history/7',sourceType='OSM',
                             evidenceSnippet='03-12345678',capturedAt='2026-12-02T00:00:00Z',
                             action='FILL_EMPTY',sourceRef='node/15/7',qc='PASS')
            save(root/'field_supplements.csv',batch_common.SUPPLEMENT_FIELDS,[candidate])
            contacts = root/'restaurant_contacts.txt'
            contacts.write_text('#schema=restaurant_contacts.v1|source=OpenStreetMap contributors (ODbL)\n'
                'contactId|restaurantId|contactType|valueRaw|valueNormalized|scope|sourceType|sourceRef|checkedAt|checkedBy\n'
                'C1|R00001|PHONE|03-12345678|+60312345678|BRANCH|OSM|node/15/7|2026-12-02|\n', encoding='utf-8')
            plan = batch_common.prepare_supplements(root,baseline)
            manifest = root/'supplement_batch_manifest.json'
            with self.assertRaises(ValueError):
                batch_common.approve_supplements(manifest,'wrong','Fixture reviewer',baseline)
            baseline.write_bytes(b'changed')
            with self.assertRaises(ValueError):
                batch_common.approve_supplements(manifest,plan['confirmationToken'],'Fixture reviewer',baseline)
            baseline.write_bytes(registry)
            self.assertTrue(batch_common.approve_supplements(manifest,plan['confirmationToken'],
                                                            'Fixture reviewer',baseline).exists())

    def test_wave_append_preserves_live_schema_and_rejects_collision(self):
        live = b'#schema=restaurant_contacts.v1|source=live\r\ncontactId|restaurantId\r\nC1|R00001\r\n'
        staged = b'#schema=restaurant_contacts.v1|source=OSM\ncontactId|restaurantId\nC2|R00002\n'
        self.assertEqual(live+b'C2|R00002\r\n',append_wave_table('restaurant_contacts.txt',live,staged,
                                                                {b'R00001',b'R00002'},b'contactId'))
        with self.assertRaises(ValueError):
            append_wave_table('restaurant_contacts.txt',live,staged.replace(b'C2',b'C1'),
                              {b'R00001',b'R00002'},b'contactId')

    def test_patch_limits_changes_to_three_fields_and_preserves_bytes(self):
        live = (b'#schema=restaurants.v3|source=live\r\nrestaurantId|address|website|openingHoursRaw|zoneId\n'
                b'R00001||||Z99\r\nR00002|||24/7|Z008')
        edit = dict(restaurantId='R00001',field='website',currentValue='',proposedValue='https://example.org/x|y',
                    action='FILL_EMPTY',qc='PASS')
        self.assertEqual(live.replace(b'R00001||||',b'R00001||https://example.org/x\\py||'),
                         patch_wave_fields(live,[edit],{'R00001':{'website':''}}))
        with self.assertRaises(ValueError):
            patch_wave_fields(live,[dict(edit,field='zoneId')],{'R00001':{'zoneId':'Z99'}})

    def test_unapproved_wave_plan_can_only_be_simulation(self):
        with TemporaryDirectory() as directory, patch('promote_staging.wave_inputs') as inputs, \
                patch('promote_staging.smoke_wave',return_value=(0,b'')), patch('promote_staging.snapshot',return_value={}):
            root = Path(directory).resolve()
            inputs.return_value = dict(before={},after={},approvalSha256=None),{'restaurant_contacts.txt':b'fixture'}
            wave_plan(root,root,1)
            simulated = (root/'promotion/wave_simulation.json').read_text(encoding='utf-8')
            self.assertIn('"SIMULATION"',simulated)
            self.assertNotIn('"token"',simulated)
            self.assertFalse((root/'promotion/wave_promotion_plan.json').exists())
