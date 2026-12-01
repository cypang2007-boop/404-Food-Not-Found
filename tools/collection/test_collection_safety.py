"""Branch-selection and CLI regressions, with synthetic files and no network."""
import contextlib
import io
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

import capture_menu as cm
import discover_sources as ds
from automation_common import MULTI_VENUE, header, rows, save
import test_capture_assets as assets
import test_source_automation as sources

PDF = (200, 'application/pdf', b'%PDF-offline fixture')
MIXED = ''.join(f'<a href="https://cdn.test/menu{i}.pdf">{label}</a>'
                for i, label in enumerate(("Jake&#39;s Damansara", 'Medan', 'Takeaway', 'Festive')))


class BranchSafetyTest(unittest.TestCase):
    def setUp(self):
        temp = TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.raw = Path(temp.name) / 'raw'
        self.row = dict(assets.ROW, branchApplicability='UNCONFIRMED')
        self.fetch = assets.Fetch(MIXED, {f'https://cdn.test/menu{i}.pdf': PDF for i in range(4)})
        raster = patch.object(cm.shutil, 'which', return_value=None)
        raster.start()
        self.addCleanup(raster.stop)

    def latest(self):
        return cm.load_latest_capture('T90001', self.raw)

    def test_unselected_multi_venue_stops_before_any_asset_request(self):
        self.assertEqual(('NEEDS_HUMAN', MULTI_VENUE), cm.capture(self.row, self.raw, fetch=self.fetch))
        self.assertEqual(['https://official.test/robots.txt', assets.ROW['menuUrl']], self.fetch.calls)
        self.assertFalse(self.raw.exists())

    def test_confirmed_page_with_multiple_menu_links_still_needs_selector(self):
        self.row['branchApplicability'] = 'OUTLET_CONFIRMED'
        self.assertEqual('NEEDS_HUMAN', cm.capture(self.row, self.raw, fetch=self.fetch)[0])
        self.assertFalse(self.raw.exists())

    def test_venue_menu_page_links_are_not_followed_or_bulk_collected(self):
        self.row['branchApplicability'] = 'OUTLET_CONFIRMED'
        self.fetch.html = '<a href="/menus/venue-a">Venue A menu</a><a href="/menus/venue-b">Venue B menu</a><img src="/menu.png">'
        self.assertEqual('NEEDS_HUMAN', cm.capture(self.row, self.raw, fetch=self.fetch)[0])
        self.assertEqual(2, len(self.fetch.calls))
        self.assertFalse(self.raw.exists())

    def test_unconfirmed_single_html_page_also_requires_selector(self):
        self.fetch.html = '<img src="/menu.png">'
        self.assertEqual(('NEEDS_HUMAN', MULTI_VENUE), cm.capture(self.row, self.raw, fetch=self.fetch))
        self.assertEqual(2, len(self.fetch.calls))

    def test_exact_label_selects_only_one_file_and_never_confirms_mixed_evidence(self):
        self.row['branchApplicability'] = 'OUTLET_CONFIRMED'
        status, _ = cm.capture(self.row, self.raw, allow_unknown=True, fetch=self.fetch,
                               link_text="JAKE'S DAMANSARA")
        self.assertEqual('CAPTURED', status)
        latest = self.latest()
        self.assertEqual(['01.pdf'], [f['name'] for f in latest['files']])
        self.assertEqual('https://cdn.test/menu0.pdf', latest['menuUrl'])
        self.assertEqual('cdn.test', latest['files'][0]['cdnHost'])
        self.assertEqual('UNKNOWN', latest['menuKind'])
        self.assertEqual('UNCONFIRMED', latest['branchApplicability'])
        self.assertFalse(latest['extractionAllowed'])
        self.assertIn("JAKE'S DAMANSARA", latest['notes'])
        self.assertEqual(['https://cdn.test/menu0.pdf'], [u for u in self.fetch.calls if u.endswith('.pdf')])

    def test_exact_image_alt_uses_largest_srcset_candidate(self):
        self.fetch.html = '<img alt="Jake&#39;s Damansara" src="/small.png" srcset="/small.png 400w, /large.png 1200w">'
        self.fetch.files['https://official.test/large.png'] = (200, 'image/png', assets.IMAGE)
        self.assertEqual('CAPTURED', cm.capture(self.row, self.raw, True, self.fetch, "Jake's Damansara")[0])
        self.assertEqual(['01.png'], [f['name'] for f in self.latest()['files']])
        self.assertNotIn('https://official.test/small.png', self.fetch.calls)

    def test_nested_anchor_text_and_linked_image_alt_choose_pdf_not_thumbnail(self):
        self.fetch.html = '<a href="https://cdn.test/menu0.pdf"><img src="/thumb.png" alt="Damansara menu"><span>Jake&#39;s </span><b>Damansara</b></a>'
        for label in ("Jake's Damansara", 'Damansara menu'):
            with self.subTest(label=label):
                self.assertEqual('CAPTURED', cm.capture(self.row, self.raw, True, self.fetch, label)[0])
                self.assertEqual(['01.pdf'], [f['name'] for f in self.latest()['files']])
        self.assertNotIn('https://official.test/thumb.png', self.fetch.calls)

    def test_missing_partial_or_ambiguous_label_fetches_no_files(self):
        for label in ('Damansara', 'Missing'):
            self.assertEqual('NEEDS_HUMAN', cm.capture(self.row, self.raw, True, self.fetch, label)[0])
        self.fetch.html = '<a href="/a.pdf">Same</a><a href="/b.pdf">Same</a>'
        self.assertEqual('NEEDS_HUMAN', cm.capture(self.row, self.raw, True, self.fetch, 'same')[0])
        self.assertFalse(self.raw.exists())
        self.assertFalse(any(url.endswith('.pdf') for url in self.fetch.calls))

    def test_direct_pdf_and_extensionless_menu_pdf_capture_single_file(self):
        for url in ('https://official.test/menu.pdf', 'https://official.test/file?id=42'):
            with self.subTest(url=url):
                row = dict(self.row, menuUrl=url, hintType='MENU_PDF')
                self.fetch.files[url] = PDF
                self.assertEqual('CAPTURED', cm.capture(row, self.raw, fetch=self.fetch)[0])
                self.assertEqual(['01.pdf'], [f['name'] for f in self.latest()['files']])
                self.assertIn('Selected direct menu file URL', self.latest()['notes'])

    def test_direct_file_hint_returning_html_never_bulk_collects(self):
        row = dict(self.row, hintType='MENU_PDF')
        self.assertEqual('NEEDS_HUMAN', cm.capture(row, self.raw, fetch=self.fetch)[0])
        self.assertEqual(2, len(self.fetch.calls))
        self.assertFalse(self.raw.exists())

    def test_selector_cannot_bypass_terms_review_status(self):
        row = dict(self.row, automationStatus='NEEDS_HUMAN', notes='Terms evidence contains placeholder text')
        self.assertEqual('SKIPPED', cm.capture(row, self.raw, True, self.fetch, "Jake's Damansara")[0])
        self.assertEqual([], self.fetch.calls)

    def test_selected_cdn_file_robots_disallow_is_respected(self):
        self.fetch.rules['https://cdn.test/robots.txt'] = b'User-agent: *\nDisallow: /menu0.pdf'
        self.assertEqual('NEEDS_HUMAN', cm.capture(self.row, self.raw, True, self.fetch, "Jake's Damansara")[0])
        self.assertNotIn('https://cdn.test/menu0.pdf', self.fetch.calls)
        self.assertFalse(self.raw.exists())

    def test_cli_filters_work_dir_and_identical_rerun(self):
        work = self.raw.parent / 'work'
        work.mkdir()
        row = dict(self.row, automationStatus='NEEDS_HUMAN', notes=MULTI_VENUE)
        unselected = [dict(row, restaurantId='T90002'), dict(row, menuUrl='https://official.test/other')]
        save(work / 'source_log.csv', header('source_log') + ['captureStatus'], [row, *unselected])
        unselected = rows(work / 'source_log.csv')[1:]
        command = ['--work-dir', str(work), '--ids', 'T90001,T90003', '--menu-url', assets.ROW['menuUrl'],
                   '--link-text', "Jake's Damansara", '--allow-unknown', '--raw', str(self.raw)]
        with patch.object(cm, 'Client', return_value=self.fetch), contextlib.redirect_stdout(io.StringIO()) as output:
            cm.main(command)
            before = {p: p.read_bytes() for p in self.raw.rglob('*') if p.is_file()}
            cm.main(command)
        self.assertEqual(before, {p: p.read_bytes() for p in self.raw.rglob('*') if p.is_file()})
        self.assertNotIn('T90002', output.getvalue())
        self.assertIn('T90001 CAPTURED', output.getvalue())
        self.assertEqual(unselected, rows(work / 'source_log.csv')[1:])

    def test_missing_selector_is_persisted_as_needs_human_without_dine_in_claim(self):
        work = self.raw.parent
        save(work / 'source_log.csv', header('source_log'), [self.row])
        result = cm.run(raw=self.raw, work_dir=work, ids=['T90001'], fetch=self.fetch)
        self.assertEqual('NEEDS_HUMAN', result[0]['automationStatus'])
        self.assertEqual(MULTI_VENUE, result[0]['notes'])
        self.assertEqual('UNKNOWN', rows(work / 'source_log.csv')[0]['menuKind'])
        self.assertFalse(self.raw.exists())


class AccessControlTest(unittest.TestCase):
    MENU_TEXT = ('<p>21 Sample Road, Petaling Jaya. Dine-in menu with grilled chicken, '
                 'vegetables, rice and seasonal desserts.</p>')
    WIX_SCRIPTS = ('<script>window.wixConfig = {"ecomVerifyRecaptchaOnPlaceOrder": true};</script>'
                   '<script type="application/json">{"modules": ["menu", "captcha"]}</script>')

    def setUp(self):
        temp = TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.raw = Path(temp.name) / 'raw'

    def statuses(self, html):
        fetch = assets.Fetch(html)

        def discover_fetch(url):
            code, content_type, body = fetch.get(url)
            return code, content_type, body.decode('utf-8')

        outlet = dict(restaurantId=assets.ROW['restaurantId'],
                      address='21 Sample Road, Petaling Jaya', brand='')
        discovery = ds.inspect(outlet, assets.ROW['menuUrl'], 'OUTLET_WEBSITE',
                               True, discover_fetch)
        capture, _ = cm.capture(assets.ROW, self.raw, fetch=fetch)
        return discovery['automationStatus'], capture

    def test_wix_config_does_not_block_discovery_or_capture(self):
        self.assertEqual(('AUTO_OK', 'CAPTURED'),
                         self.statuses(self.WIX_SCRIPTS + self.MENU_TEXT))

    def test_visible_verification_blocks_the_same_wix_page(self):
        html = self.WIX_SCRIPTS + self.MENU_TEXT + '<p>Please verify you are human</p>'
        self.assertEqual(('BLOCKED', 'BLOCKED'), self.statuses(html))

    def test_visible_denial_or_login_blocks_discovery_and_capture(self):
        for message in ('Access denied', 'Sign in to continue', 'Log in to continue'):
            with self.subTest(message=message):
                self.assertEqual(('BLOCKED', 'BLOCKED'),
                                 self.statuses(self.MENU_TEXT + f'<p>{message}</p>'))

    def test_visible_password_input_blocks_capture(self):
        fetch = assets.Fetch(self.MENU_TEXT + '<input type="password">')
        self.assertEqual(('BLOCKED', 'Login or access control detected'),
                         cm.capture(assets.ROW, self.raw, fetch=fetch))

    def test_style_content_does_not_block_discovery_or_capture(self):
        css = '<style>.message::before { content: "Access denied"; }</style>'
        self.assertEqual(('AUTO_OK', 'CAPTURED'), self.statuses(css + self.MENU_TEXT))


class TermsAndDiscoveryTest(unittest.TestCase):
    def setUp(self):
        fixture = sources.SourceAutomationTest()
        fixture.setUp()
        self.addCleanup(fixture.doCleanups)
        self.args, self.work, self.outlet = fixture.args, fixture.work, fixture.outlet
        self.args.ids = ['T90001']
        self.args.approved_hosts = self.work / 'hosts.csv'
        self.fields = ['restaurantId', 'hostname', 'officialEvidence', 'termsEvidence']

    def approval(self, evidence):
        save(self.args.approved_hosts, self.fields,
             [dict(restaurantId='T90001', hostname='kitchen.example', officialEvidence='Official fixture identity',
                   termsEvidence=evidence)])

    def test_invalid_terms_have_reasons_and_make_no_requests(self):
        for evidence, reason in [('REPLACE https://kitchen.example/terms 2026-12-02', 'placeholder'),
                                 ('TODO 2026-12-02', 'placeholder'), ('TBD 2026-12-02', 'placeholder'),
                                 ('Reviewed 2026-12-02', 'URL'), ('https://kitchen.example/terms', 'date'),
                                 ('https://kitchen.example/terms 2026-12-02 AUTOMATION_PROHIBITED', 'AUTOMATION_PROHIBITED')]:
            with self.subTest(evidence=evidence):
                self.approval(evidence)
                def no_fetch(url):
                    self.fail('Invalid terms must not fetch: ' + url)
                self.assertEqual({'NEEDS_HUMAN': 1}, ds.discover(self.args, self.work, no_fetch))
                self.assertIn(reason, rows(self.work / 'source_log.csv')[0]['notes'])

    def test_valid_terms_and_no_terms_page_with_date(self):
        for evidence in ('https://kitchen.example/terms 2026-12-02 robots allows; terms do not forbid automated access',
                         '2026-12-02 robots allows; no terms page found'):
            self.assertEqual('', ds.terms_reason(evidence))

    def test_corrected_terms_retry_and_prohibition_revokes_cached_auto_ok(self):
        calls = []
        def fetch(url):
            calls.append(url)
            return ((200, 'text/plain', 'User-agent: *\nAllow: /') if url.endswith('/robots.txt')
                    else (200, 'text/html', '<a href="/dine-in.pdf">Dine in menu</a>'))
        self.approval('TODO')
        ds.discover(self.args, self.work, fetch)
        self.assertEqual([], calls)
        self.approval('2026-12-02 no terms page found')
        self.assertEqual({'AUTO_OK': 1}, ds.discover(self.args, self.work, fetch))
        self.approval('https://kitchen.example/terms 2026-12-02 AUTOMATION_PROHIBITED')
        self.assertEqual({'NEEDS_HUMAN': 1}, ds.discover(self.args, self.work, fetch))
        self.assertEqual(2, len(calls))

    def test_discovered_mixed_page_never_confirms_branch_or_kind(self):
        def fetch(url):
            return ((200, 'text/plain', 'User-agent: *\nAllow: /') if url.endswith('/robots.txt')
                    else (200, 'text/html', '21 Sample Road, Petaling Jaya Dine-in ' + MIXED))
        row = ds.inspect(self.outlet, 'https://kitchen.example/menus', 'OUTLET_WEBSITE', True, fetch, 'MENU_PAGE')
        self.assertEqual('NEEDS_HUMAN', row['automationStatus'])
        self.assertEqual(MULTI_VENUE, row['notes'])
        self.assertEqual('UNKNOWN', row['menuKind'])
        self.assertEqual('UNCONFIRMED', row['branchApplicability'])

    def test_discovery_cli_ids_work_dir_approvals_and_hints(self):
        self.approval('https://kitchen.example/terms 2026-12-02 robots allows; no prohibition')
        hints = self.work / 'checked.csv'
        save(hints, header('search_hints'), [dict(restaurantId='T90001', url='https://kitchen.example/dine-in.pdf',
             hintType='MENU_PDF', query='fixture', evidence='Official branch file link', confidence='HIGH', searchedAt='2026-12-02')])
        output_dir = self.work / 'isolated'
        def fetch(url):
            return ((200, 'text/plain', 'User-agent: *\nAllow: /') if url.endswith('/robots.txt')
                    else (200, 'application/pdf', ''))
        with patch.object(ds, 'Fetch', return_value=fetch), contextlib.redirect_stdout(io.StringIO()):
            ds.main(['--work-dir', str(output_dir), '--ids', 'T90001,T90007', '--restaurants', str(self.args.restaurants),
                     '--origins', str(self.args.origins), '--priority', str(self.args.priority),
                     '--approved-hosts', str(self.args.approved_hosts), '--search-hints', str(hints)])
        result = rows(output_dir / 'source_log.csv')
        self.assertEqual({'T90001', 'T90007'}, {r['restaurantId'] for r in result})
        file_row = next(r for r in result if r['sourceUrl'].endswith('.pdf'))
        self.assertEqual('AUTO_OK', file_row['automationStatus'])
        self.assertIn('Selected direct menu file URL', file_row['notes'])
        self.assertFalse((self.work / 'source_log.csv').exists())

    def test_discovery_rerun_preserves_capture_status_column(self):
        self.approval('2026-12-02 no terms page found')
        row = dict(restaurantId='T90001', sourceUrl='https://kitchen.example/',
                   automationStatus='AUTO_OK', captureStatus='CAPTURED')
        save(self.work / 'source_log.csv', header('source_log') + ['captureStatus'], [row])
        ds.discover(self.args, self.work, lambda url: self.fail('Cached source should not refetch'))
        self.assertEqual('CAPTURED', rows(self.work / 'source_log.csv')[0]['captureStatus'])


if __name__ == '__main__':
    unittest.main()
