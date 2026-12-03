from pathlib import Path
import json
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

import batch_common
from automation_common import save
from promote_staging import append_wave_table, patch_wave_fields, wave_plan
from run_wave1 import canonical_url, gate, normalized_phone, osm_qc, run, select, source_hints, stage_facts, fact_candidates
from check_hints import check
from discover_sources import access_reason, load_approvals, path_scopes
from capture_menu import CaptureIssue, PageSession, capture_pages, freshness
from automation_common import header, rows


class Wave1Test(unittest.TestCase):
    def test_owner_host_scope_precedes_http_and_no_subdomain_reuse(self):
        with TemporaryDirectory() as temporary:
            root = Path(temporary).resolve()
            reviews = root/'reviews.csv'
            save(reviews,['restaurantId','hostname','officialEvidence','termsEvidence'],[
                dict(restaurantId='R00001',hostname='www.pizzahut.com.my', officialEvidence='Brand website',
                     termsEvidence='2026-12-03 no terms page found')])
            scopes_path = root/'scope.csv'
            save(scopes_path,['restaurantId','hostname','allowedPathPrefixes'],[
                dict(restaurantId='R00001',hostname='pizzahut.com.my',allowedPathPrefixes='/products;/')])
            approvals, scopes = load_approvals([reviews]),path_scopes(scopes_path)
            self.assertEqual('',access_reason('R00001','https://pizzahut.com.my/products',approvals,scopes))
            self.assertEqual('',access_reason('R00001','https://pizzahut.com.my/',approvals,scopes))
            self.assertEqual('HOST_APPROVAL_REQUIRED',access_reason('R00002','https://pizzahut.com.my/products',approvals,scopes))
            for host in ('dominos.com.my','www.mcdonalds.com.my','subway.com','store.pizzahut.com.my','burgerking.com.my'):
                self.assertTrue(access_reason('R00001','https://'+host+'/products',approvals,scopes))
            for path in ('/api/','/product/coupon','/products-other','/products?utm_campaign=sale','/products/%2e%2e/account'):
                self.assertEqual('PATH_SCOPE_BLOCKED',access_reason('R00001','https://pizzahut.com.my'+path,approvals,scopes))

    def test_hints_replace_only_with_evidenced_upgrade_and_use_expected_order(self):
        with TemporaryDirectory() as d:
            root = Path(d)
            rows_in = [dict(restaurantId='R00001',url='https://example.org/stores',hintType='STORE_LOCATOR',
                          query='search',evidence='Area',confidence='MEDIUM',searchedAt='2026-12-02')]
            rows_in += [dict(rows_in[0],evidence='Matched address',confidence='HIGH',searchedAt='2026-12-03'),
                        dict(rows_in[0],url='https://example.org/menu.pdf',hintType='MENU_PDF')]
            save(root/'hints.csv',header('search_hints'),rows_in)
            checked, rejected = check(root/'hints.csv',{'R00001':{}},root)
            self.assertFalse(rejected)
            self.assertEqual('MEDIUM',rows(root/'search_hints_history.csv')[0]['confidence'])
            self.assertEqual(['MENU_PDF','STORE_LOCATOR','OFFICIAL_SITE'],[r['hintType'] for r in source_hints(
                'R00001','https://example.org/',checked)])
            self.assertEqual('HIGH',checked[0]['confidence'])

    def test_guard_refuses_zero_and_over_eighty_percent_before_outputs(self):
        with TemporaryDirectory() as d:
            root = Path(d)
            review = {('R00001','example.org'):{'reason':'','sourceClass':'OFFICIAL'}}
            selection = [dict(restaurantId=f'R{i:05}',known_source_url='https://example.org/') for i in range(1,7)]
            with self.assertRaisesRegex(ValueError,'1/6'):
                gate(selection,[],review,None)
            save(root/'wave1_worklist.csv',list(selection[0]),selection)
            with self.assertRaisesRegex(ValueError,'0/6'):
                run(root,root/'restaurants.txt',[],batch=1,limit=6,resume=False,dry_run=False)
            self.assertEqual(['wave1_worklist.csv'],sorted(p.name for p in root.iterdir()))

    def test_clean_facts_renames_hours_and_holds_review_rows(self):
        hours = dict(restaurantId='R00925',field='openingHours',action='FILL_EMPTY',qc='PASS')
        originals = [dict(hours,restaurantId='R01149',action='REVIEW_MORE_COMPLETE'),
                     dict(hours,restaurantId='R00800',action='REVIEW_MORE_COMPLETE'),
                     dict(hours,restaurantId='R01130',qc='HOLD_MEDIUM_MATCH'),hours]
        passed, held = batch_common.clean_facts(originals)
        self.assertEqual(['R01149','R00800','R01130'],[r['restaurantId'] for r in held])
        self.assertEqual('openingHoursRaw',passed[0]['field'])
        self.assertEqual('openingHours',hours['field'])

    def test_reviewed_independent_fact_binds_high_branch_and_snapshot_bytes(self):
        with TemporaryDirectory() as d:
            root = Path(d).resolve()
            registry = root/'restaurants.txt'
            registry.write_text('restaurantId|name|brand|address|website\\nR00001|Fixture||12 Jalan Test 50000|\\n'.replace('\\n','\n'))
            review = root/'review.csv'
            save(review,['restaurantId','hostname','officialEvidence','termsEvidence','sourceClass'],[
                dict(restaurantId='R00001',hostname='venue.example',officialEvidence='12 Jalan Test',
                     termsEvidence='2026-12-03 no terms page found',sourceClass='INDEPENDENT')])
            approvals = load_approvals([review])
            class Fake:
                def get(self,url):
                    return (200,'text/plain',b'User-agent: *\\nDisallow:'.replace(b'\\n',b'\n')) if url.endswith('robots.txt') else (
                        200,'text/html',b'<h1>Fixture</h1><p>12 Jalan Test 50000</p><p>03-1234 5678</p>')
            url = 'https://venue.example/contact'
            capture = PageSession(approvals,client=Fake()).read('R00001',url)
            facts,snapshot = fact_candidates(dict(restaurantId='R00001',brand='',address='12 Jalan Test 50000'),
                dict(url=url,confidence='HIGH'),capture,[dict(restaurantId='R00001',sourceUrl=url,field='phone',
                proposedValue='+60312345678',qc='PASS',action='FILL_EMPTY')],False,'INDEPENDENT')
            self.assertEqual(1,len(facts))
            stage_facts(root/'stage',facts,dict([snapshot]),[review],None,registry)
            evidence = root/'stage'/snapshot[0]
            modified = json.loads(evidence.read_bytes())
            modified['matchConfidence']='MEDIUM'
            evidence.write_text(json.dumps(modified))
            with self.assertRaisesRegex(ValueError,'HIGH branch evidence'):
                batch_common.supplement_body(root/'stage',registry)

    def test_nero_shape_saved_pages_are_deduplicated_and_robots_win(self):
        with TemporaryDirectory() as d:
            folder = Path(d).resolve()
            host = 'https://neronero.fixture'
            paths = ['/starters','/primi','/secondi','/pizza','/dessert','/set-lunch']
            for number,path in enumerate(paths):
                (folder/path[1:]).write_text(f'<h2>Fixture dish {number}</h2><p>RM {number+12}.50</p>',encoding='utf-8')
            class Fake:
                def __init__(self): self.requests = []
                def get(self,url):
                    self.requests.append(url)
                    key = url.removeprefix(host+'/')
                    if key=='robots.txt': return 200,'text/plain',b'User-agent: *\nDisallow: /private\n'
                    return 200,'text/html',(folder/key).read_bytes()
            fake = Fake()
            session = PageSession({('R01871','neronero.fixture'):{'reason':'','storagePermission':'TEXT_SNAPSHOT_ALLOWED'}},
                                  {('R01871','neronero.fixture'):[*paths,'/private']},fake)
            manifest = [dict(sourceUrl=host+url,evidenceDate='2026-12-03',menuKind='DINE_IN',
                             branchApplicability='OUTLET_CONFIRMED',category=url[1:]) for url in paths]
            actual = list(capture_pages('R01871',manifest,session,folder/'snapshots'))
            self.assertEqual(6,sum(len(r['items']) for r in actual))
            list(capture_pages('R01871',manifest,session))
            self.assertEqual(7,len(fake.requests))
            self.assertEqual(6,len(list((folder/'snapshots').glob('*.txt'))))
            with self.assertRaisesRegex(CaptureIssue,'robots.txt disallows'):
                session.read('R01871',host+'/private')
            self.assertEqual('STALE',freshness('2026-06-02','2026-12-03T00:00:00Z'))
            self.assertEqual('CURRENT',freshness('2026-06-03','2026-12-03T00:00:00Z'))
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

    def test_normalizes_malaysian_011_prefix_with_eight_subscriber_digits(self):
        self.assertEqual('+601123456789', normalized_phone('011-2345 6789'))
        self.assertEqual('+601123456789', normalized_phone('+60 11 2345-6789'))
        self.assertEqual('', normalized_phone('011-2345 678'))
        self.assertEqual('', normalized_phone('+60 11 2345 67890'))
        self.assertEqual('', normalized_phone('011-2345 6789; 03-1234 5678'))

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
