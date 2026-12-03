"""Offline source discovery and chain review tests."""
import argparse
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from automation_common import header, rows, save
from check_hints import check
from discover_sources import discover, inspect
from group_chains import group
from plan_searches import plan


class SourceAutomationTest(unittest.TestCase):
    def setUp(self):
        temp = TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.work = Path(temp.name)
        self.args = argparse.Namespace(
            restaurants=self.work / 'restaurants.txt', origins=self.work / 'origins.txt',
            priority=self.work / 'priority.csv', ids=None, wave1=False, tier=None,
            limit=None, skip_with_website=False, osm_contacts=None, approved_hosts=None,
            search_hints=self.work / 'search_hints_checked.csv')
        seed = [
            ('T90001', 'Kitchen', '', '3.1000', 'https://kitchen.example/'),
            ('T90002', 'Chain', 'Chain', '3.1020', ''),
            ('T90003', 'Chain', 'Chain', '3.1021', ''),
            ('T90004', 'Chain', 'Chain', '3.1300', ''),
            ('T90005', 'Mixue', 'Mixue', '3.1200', ''),
            ('T90006', 'Mixue Ice Cream & Tea', 'Mixue Ice Cream & Tea', '3.1250', ''),
            ('T90007', 'Repeat', '', '3.1400', ''),
            ('T90008', 'Repeat', '', '3.1450', ''),
        ]
        self.args.restaurants.write_text(
            'restaurantId|name|brand|lat|lon|website|address|mealTypes|establishmentType\n'
            + ''.join('|'.join((*r[:4], '101.6000', r[4])) + '|21 Sample Road, Petaling Jaya|MAIN|RESTAURANT\n'
                      for r in seed), encoding='utf-8')
        save(self.args.priority, ['restaurantId', 'brand', 'priority', 'distanceKm', 'taskType', 'sharedMenuRef'], [
            dict(restaurantId='T90004', brand='Chain', priority='B', distanceKm='', taskType='BRAND_MENU',
                 sharedMenuRef='chain-menu'),
            dict(restaurantId='T90002', brand='Chain', priority='B', distanceKm='', taskType='BRANCH_VERIFY',
                 sharedMenuRef='chain-menu'),
        ])
        self.outlet = dict(restaurantId='T90001', address='21 Sample Road, Petaling Jaya', brand='')

    def test_plan_brand_then_outlet_then_deferred_branch(self):
        tasks = plan(self.args, self.work)
        self.assertEqual('Chain Malaysia official menu', tasks[0]['query'])
        self.assertTrue(any('Kitchen Petaling Jaya official website menu' == t['query'] for t in tasks))
        self.assertEqual('WAITING_FOR_BRAND_CAPTURE', tasks[-1]['status'])
        self.assertEqual(tasks, plan(self.args, self.work))

    def test_hint_domains_and_evidence(self):
        fields = header('search_hints')
        path = self.work / 'search_hints.csv'
        save(path, fields, [
            dict(zip(fields, ['T90001', url, 'OFFICIAL_SITE', 'query', evidence,
                              'HIGH', '2026-12-02']))
            for url, evidence in [('https://www.tripadvisor.com/listing', 'Name and address'),
                                  ('https://instagram.com/example', 'Name and address'),
                                  ('https://kitchen.example/', '')]
        ])
        valid, rejected = check(path, {'T90001': {}}, self.work)
        self.assertEqual(['SOCIAL'], [row['hintType'] for row in valid])
        self.assertEqual(2, len(rejected))
        self.assertEqual((valid, rejected), check(path, {'T90001': {}}, self.work))

    def test_menu_link_takeaway_and_js(self):
        def inspect_html(html):
            def fetch(url):
                return (200, 'text/plain', 'User-agent: *\nAllow: /') if url.endswith('/robots.txt') else (200, 'text/html', html)
            return inspect(self.outlet, 'https://kitchen.example/', 'OUTLET_WEBSITE', True, fetch)
        menu = inspect_html('<a href="/food/menu">Dine-in menu</a>')
        self.assertEqual('https://kitchen.example/food/menu', menu['menuUrl'])
        self.assertEqual('DINE_IN', menu['menuKind'])
        self.assertEqual('TAKEAWAY', inspect_html('<a href="/food/menu">Takeaway menu</a>')['menuKind'])
        self.assertEqual('NEEDS_BROWSER', inspect_html('<div id="app"></div><script src="app.js"></script>')['automationStatus'])

    def test_robots_and_source_resume(self):
        self.args.ids = ['T90001', 'T90007']
        self.args.approved_hosts = self.work / 'hosts.csv'
        save(self.args.approved_hosts, ['restaurantId', 'hostname', 'officialEvidence', 'termsEvidence'],
             [dict(restaurantId='T90001', hostname='kitchen.example', officialEvidence='fixture',
                   termsEvidence='https://kitchen.example/terms 2026-12-02 robots allows; terms do not forbid automation')])
        calls = []
        def fetch(url):
            calls.append(url)
            return 200, 'text/plain', 'User-agent: *\nDisallow: /'
        summary = discover(self.args, self.work, fetch)
        self.assertEqual({'BLOCKED': 1, 'NO_SOURCE': 1}, summary)
        self.assertEqual(['https://kitchen.example/robots.txt'], calls)
        path = self.work / 'source_log.csv'
        before = path.read_bytes()
        self.assertEqual(summary, discover(self.args, self.work, fetch))
        self.assertEqual(before, path.read_bytes())
        self.assertEqual(1, len(calls))

    def test_chain_review_and_evidence_levels(self):
        groups, drafts = group(self.args, self.work)
        by_id = {row['restaurantId']: row for row in drafts}
        self.assertEqual('DUPLICATE_SUSPECT', by_id['T90002']['flag'])
        self.assertEqual('DUPLICATE_SUSPECT', by_id['T90003']['flag'])
        self.assertEqual(1, next(g['branchCount'] for g in groups if g['groupType'] == 'BRAND_TAGGED'))
        self.assertEqual({'ALIAS_UNVERIFIED', 'CHAIN_CANDIDATE_UNVERIFIED'},
                         {g['groupType'] for g in groups if not g['branchCount']})
        self.assertTrue(all(not row['identityEvidence'] for row in drafts))
        for rid in ('T90002', 'T90004'):
            by_id[rid].update(identityEvidence='locator', menuApplicabilityEvidence='branch menu',
                              priceUniformityEvidence='uniform price note')
        save(self.work / 'branch_draft.csv', header('branch_draft'), drafts)
        _, drafts = group(self.args, self.work)
        levels = {row['restaurantId']: row['applicabilityLevel'] for row in drafts}
        self.assertEqual('IDENTITY_ONLY', levels['T90002'])
        self.assertEqual('MENU_AND_PRICES_UNIFORM', levels['T90004'])
        self.assertTrue(all(row['status'] == 'UNVERIFIED' for row in drafts))
        self.assertEqual(len(drafts), len(rows(self.work / 'branch_draft.csv')))
