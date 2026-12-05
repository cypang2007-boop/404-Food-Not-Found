"""Offline robots group regressions shared by discovery and capture."""
import unittest
from urllib.robotparser import RobotFileParser

import capture_menu as cm
import discover_sources as ds


JAKES = """User-agent: *
Disallow: *?lightbox=

User-agent: AdsBot-Google
User-agent: AdsBot-Google-Mobile
Disallow: /ads

User-agent: PetalBot
Disallow: /

User-agent: dotbot
User-agent: AhrefsBot
Crawl-delay: 10
"""


class FixtureFetch:
    def __init__(self, rules):
        self.rules, self.calls, self.interval = rules, [], 2

    def __call__(self, url):
        self.calls.append(url)
        if url.endswith('/robots.txt'):
            return 200, 'text/plain', self.rules
        return 200, 'application/pdf', '%PDF-offline'

    def get(self, url):
        code, kind, body = self(url)
        return code, kind, body.encode('utf-8')


class RobotsGroupsTest(unittest.TestCase):
    def allows(self, rules, path):
        robot = RobotFileParser()
        robot.parse(rules.splitlines())
        return ds.robots_allows(robot, rules, 'https://fixture.test' + path)

    def test_jakes_wix_groups(self):
        for path, allowed in (('/', True), ('/menus', True),
                              ('/menus?lightbox=1', False), ('/ads', True)):
            with self.subTest(path=path):
                self.assertEqual(allowed, self.allows(JAKES, path))

    def test_own_group_blocks_despite_wildcard_allow(self):
        rules = 'User-agent: *\nAllow: /\nUser-agent: ' + ds.UA + '\nDisallow: /'
        self.assertFalse(self.allows(rules, '/'))

    def test_specific_group_replaces_wildcard_blocks(self):
        rules = 'User-agent: *\nDisallow: /\nUser-agent: fOp-404nOtFoUnD\nDisallow:'
        self.assertTrue(self.allows(rules, '/menus'))

    def test_no_matching_or_wildcard_group_allows(self):
        self.assertTrue(self.allows('User-agent: PetalBot\nDisallow: /', '/'))
        self.assertTrue(self.allows('', '/'))

    def test_shared_headers_mixed_case_comments_and_blank_lines(self):
        rules = """uSeR-aGeNt: OtherBot
# A comment between shared headers does not split the group.
USER-AGENT: FOP-404NOTFOUND-STUDENT-PROJECT # our product
DISALLOW: /private # inline comment

User-agent: PetalBot
Disallow: /
"""
        self.assertFalse(self.allows(rules, '/private/menu'))
        self.assertTrue(self.allows(rules, '/menus'))
        # A blank line really does end the headers' group.
        self.assertTrue(self.allows('User-agent: *\n\nDisallow: /', '/'))

    def test_all_applicable_specific_groups_are_merged(self):
        rules = ('User-agent: FOP\nDisallow: /one\n'
                 'User-agent: ' + ds.UA + '\nDisallow: /two\n'
                 'User-agent: *\nDisallow: /three')
        for path in ('/one', '/two'):
            self.assertFalse(self.allows(rules, path))
        self.assertTrue(self.allows(rules, '/three'))

    def test_all_wildcard_groups_are_merged(self):
        rules = 'User-agent: *\nDisallow: /one\n\nUser-agent: *\nDisallow: /two'
        self.assertFalse(self.allows(rules, '/one'))
        self.assertFalse(self.allows(rules, '/two'))

    def test_wildcard_anchor_query_and_allow_remain_conservative(self):
        rules = ('User-agent: *\nAllow: /\nDisallow: /private/*/menu$\n'
                 'Disallow: *?lightbox=\nDisallow: /menu.pdf$')
        for path, allowed in (('/private/x/menu', False), ('/private/x/menu/extra', True),
                              ('/menus?lightbox=1', False), ('/menu.pdf', False),
                              ('/menu.pdf?version=2', True), ('/menus', True)):
            with self.subTest(path=path):
                self.assertEqual(allowed, self.allows(rules, path))

    def test_empty_disallow_and_non_applicable_root_block(self):
        rules = 'User-agent: *\nDisallow: # empty\n\nUser-agent: PetalBot\nDisallow: /'
        self.assertTrue(self.allows(rules, '/'))
        self.assertTrue(self.allows(rules, '/menus'))

    def test_discovery_jakes_allows_page_but_blocks_lightbox_before_fetch(self):
        outlet = dict(restaurantId='T90001', address='', brand='')
        for path, status, count in (('/', 'AUTO_OK', 2), ('/menus', 'AUTO_OK', 2),
                                    ('/menus?lightbox=1', 'BLOCKED', 1)):
            with self.subTest(path=path):
                fetch = FixtureFetch(JAKES)
                result = ds.inspect(outlet, 'https://fixture.test' + path,
                                    'OUTLET_WEBSITE', True, fetch)
                self.assertEqual(status, result['automationStatus'])
                self.assertEqual(count, len(fetch.calls))
                self.assertEqual(2, fetch.interval)  # Other bots' delays do not apply.

    def test_capture_reuses_helper_and_checks_cached_rules_for_every_path(self):
        self.assertIs(ds.robots_allows, cm.robots_allows)
        fetch, cache = FixtureFetch(JAKES), {}
        for path in ('/', '/menus'):
            self.assertEqual(200, cm.checked_get(fetch, 'https://fixture.test' + path, cache)[0])
        with self.assertRaisesRegex(ValueError, 'robots.txt disallows'):
            cm.checked_get(fetch, 'https://fixture.test/menus?lightbox=1', cache)
        self.assertEqual(['https://fixture.test/robots.txt', 'https://fixture.test/',
                          'https://fixture.test/menus'], fetch.calls)
        self.assertEqual(2, fetch.interval)

    def test_applicable_timing_still_raises_interval_with_two_second_floor(self):
        outlet = dict(restaurantId='T90001', address='', brand='')
        for agent in ('*', ds.UA):
            for directive, expected in (('Crawl-delay: 10', 10),
                                         ('Request-rate: 1/7', 7), ('Crawl-delay: 1', 2)):
                with self.subTest(agent=agent, directive=directive):
                    rules = 'User-agent: ' + agent + '\nDisallow:\n' + directive
                    fetch = FixtureFetch(rules)
                    self.assertEqual('AUTO_OK', ds.inspect(outlet, 'https://fixture.test/menu.pdf',
                                     'OUTLET_WEBSITE', True, fetch)['automationStatus'])
                    self.assertEqual(expected, fetch.interval)
                    fetch = FixtureFetch(rules)
                    cm.checked_get(fetch, 'https://fixture.test/menu.pdf', {})
                    self.assertEqual(expected, fetch.interval)


if __name__ == '__main__':
    unittest.main()
