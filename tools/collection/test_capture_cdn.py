"""Offline tests for one-hop redirects from reviewed menu files."""
from contextlib import redirect_stdout
from email.message import Message
import hashlib
from io import BytesIO, StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch
from urllib.error import HTTPError
from urllib.request import HTTPSHandler, ProxyHandler, build_opener
from urllib.response import addinfourl

from automation_common import header, rows, save
import capture_menu as cm
import discover_sources as ds


ORIGIN = 'https://official.test'
MENU = ORIGIN + '/menus'
FILE = ORIGIN + '/_files/menu.pdf'
CDN = 'https://fixture.files.test'
FINAL = CDN + '/assets/menu.pdf'
RULES = (200, 'text/plain', b'User-agent: *\nAllow: /')
PDF = (200, 'application/pdf', b'%PDF-offline-fixture')
PAGE = (200, 'text/html', '<a href="/_files/menu.pdf">Jake’s\u00a0“Damansara”</a>'.encode())
ROW = dict(restaurantId='T90001', sourceUrl=MENU, menuUrl=MENU, hintType='MENU_PAGE',
           menuKind='DINE_IN', automationStatus='AUTO_OK', branchApplicability='OUTLET_CONFIRMED')
LABEL = 'ＪＡＫＥ\'Ｓ "DAMANSARA"'
APPROVAL = dict(hostPattern='*.files.test', platform='Fixture CDN', termsUrl='https://provider.test/terms',
                termsEvidence='Reviewed https://provider.test/terms on 2026-12-02; automated files permitted',
                acceptRobotsUnavailable='YES', approvedBy='Fixture Owner', approvedDate='2026-12-02', note='')


class FakeFetch:
    def __init__(self):
        self.calls = []
        self.responses = {ORIGIN + '/robots.txt': RULES, MENU: PAGE,
                          FILE: (301, '', b'', FINAL), CDN + '/robots.txt': (403, '', b''), FINAL: PDF}

    def get(self, url):
        self.calls.append(url)
        response = self.responses[url]
        if isinstance(response, Exception):
            raise response
        return response


class CdnCaptureTest(unittest.TestCase):
    def setUp(self):
        temp = TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        raster = patch.object(cm.shutil, 'which', return_value=None)
        raster.start()
        self.addCleanup(raster.stop)
        self.work = Path(temp.name)
        self.raw = self.work / 'raw'
        self.log = self.work / 'source_log.csv'
        self.approvals = self.work / 'approved_cdn_hosts.csv'
        self.queue = self.work / 'fallback_queue.csv'
        self.fetch = FakeFetch()
        self.set_approval()

    def set_approval(self, **overrides):
        save(self.approvals, header('approved_cdn_hosts'), [dict(APPROVAL, **overrides)])

    def run_capture(self, records=(ROW,), label=LABEL, **kwargs):
        save(self.log, header('source_log'), records)
        options = dict(fetch=self.fetch, link_text=label, raw=self.raw, work_dir=self.work,
                       approved_cdn_hosts=self.approvals)
        return cm.run(**(options | kwargs))

    def assert_queued(self, code, action='OWNER_ENQUIRY'):
        queue = rows(self.queue)
        self.assertEqual(1, len(queue))
        self.assertEqual(list(cm.QUEUE_FIELDS), list(queue[0]))
        self.assertEqual((ROW['restaurantId'], ROW['sourceUrl'], code, action), tuple(queue[0].values())[:4])
        self.assertRegex(queue[0]['queuedAt'], r'T\d\d:\d\d:\d\d\+00:00$')
        self.assertFalse(self.raw.exists())

    def test_cli_accepts_403_with_approval_and_records_full_provenance(self):
        save(self.log, header('source_log'), [ROW])
        with patch.object(cm, 'Client', return_value=self.fetch), redirect_stdout(StringIO()) as out:
            cm.main(['--work-dir', str(self.work), '--raw', str(self.raw), '--ids', ROW['restaurantId'],
                     '--link-text', LABEL, '--approved-cdn-hosts', str(self.approvals)])
        self.assertIn('T90001 CAPTURED', out.getvalue())
        self.assertEqual([ORIGIN + '/robots.txt', MENU, FILE, CDN + '/robots.txt', FINAL], self.fetch.calls)
        latest = cm.load_latest_capture(ROW['restaurantId'], self.raw)
        file = latest['files'][0]
        self.assertEqual('ROBOTS_UNAVAILABLE', latest['robotsStatus'])
        self.assertEqual('ROBOTS_UNAVAILABLE', file['cdnRobotsStatus'])
        self.assertEqual('ALLOWED', file['originRobotsStatus'])
        self.assertEqual(FILE, file['originalUrl'])
        self.assertEqual(FINAL, file['finalUrl'])
        self.assertEqual([dict(url=FILE, status=301, locationHost='fixture.files.test')], file['redirectChain'])
        self.assertEqual('fixture.files.test', file['cdnHost'])
        self.assertRegex(file['cdnApprovalRef'], r'^\*\.files\.test:2026-12-02:[0-9a-f]{12}$')
        self.assertEqual(latest['retrievedAt'], file['retrievedAt'])
        self.assertTrue(file['retrievedAt'].endswith('+00:00'))
        self.assertEqual('AUTO_FETCH', file['captureMethod'])
        self.assertEqual(hashlib.sha256(PDF[2]).hexdigest(), file['sha256'])
        self.assertFalse(self.queue.exists())

    def test_robots_unavailable_requires_explicit_yes_and_deduplicates_queue(self):
        for acceptance in ('NO', ''):
            with self.subTest(acceptance=acceptance):
                self.set_approval(acceptRobotsUnavailable=acceptance)
                self.run_capture()
                self.assert_queued('ROBOTS_UNAVAILABLE')
                self.assertNotIn(FINAL, self.fetch.calls)

    def test_robots_404_and_410_need_no_opt_in(self):
        self.set_approval(acceptRobotsUnavailable='NO')
        for status in (404, 410):
            with self.subTest(status=status):
                self.fetch.responses[CDN + '/robots.txt'] = (status, '', b'')
                self.assertTrue(self.run_capture()[0]['captureStatus'].startswith('CAPTURED'))
                self.assertEqual('NO_ROBOTS', cm.load_latest_capture(ROW['restaurantId'], self.raw)['robotsStatus'])

    def test_robots_200_group_disallow_blocks_before_fetch(self):
        self.fetch.responses[CDN + '/robots.txt'] = (
            200, 'text/plain', b'User-agent: *\nAllow: /\nUser-agent: fop-404notfound\nDisallow: /assets/')
        self.run_capture()
        self.assert_queued('CDN_ROBOTS_DISALLOWED')
        self.assertNotIn(FINAL, self.fetch.calls)

    def test_robots_200_uses_applicable_group_and_keeps_its_crawl_delay(self):
        self.fetch.interval = 2
        self.fetch.responses[CDN + '/robots.txt'] = (
            200, 'text/plain', b'User-agent: *\nDisallow: /\nUser-agent : ' + ds.UA.encode() +
            b'\nAllow: /assets\nCrawl-delay: 4')
        self.assertTrue(self.run_capture()[0]['captureStatus'].startswith('CAPTURED'))
        self.assertEqual('ALLOWED', cm.load_latest_capture(ROW['restaurantId'], self.raw)['robotsStatus'])
        self.assertEqual(4, self.fetch.interval)

    def test_robots_5xx_timeout_and_malformed_are_blocked_even_with_opt_in(self):
        for response in ((503, '', b''), TimeoutError(), (200, 'text/html', b'<html>oops</html>'),
                         (200, 'text/plain', b'bad robots body'), (200, 'text/plain', b'\xff')):
            with self.subTest(response=response):
                self.fetch.responses[CDN + '/robots.txt'] = response
                self.run_capture()
                self.assert_queued('CDN_ROBOTS_BLOCKED')
                self.assertNotIn(FINAL, self.fetch.calls)

    def test_other_4xx_remain_robots_unavailable(self):
        self.set_approval(acceptRobotsUnavailable='NO')
        for code in (400, 401, 429):
            with self.subTest(code=code):
                self.fetch.responses[CDN + '/robots.txt'] = (code, '', b'')
                self.run_capture()
                self.assert_queued('ROBOTS_UNAVAILABLE')
                self.assertNotIn(FINAL, self.fetch.calls)

    def test_unapproved_host_and_unapproved_200_are_never_fetched(self):
        for pattern in ('wrong.test', '*.files.test'):
            with self.subTest(pattern=pattern):
                self.set_approval(hostPattern=pattern)
                if pattern == '*.files.test':
                    self.approvals.unlink()
                self.fetch.calls.clear()
                self.run_capture()
                self.assert_queued('CDN_NOT_APPROVED')
                self.assertEqual([ORIGIN + '/robots.txt', MENU, FILE], self.fetch.calls)

    def test_second_redirect_reports_status_and_host_and_never_fetches_second_target(self):
        self.fetch.responses[FINAL] = (302, '', b'', 'https://next.files.test/menu.pdf?token=secret')
        status = self.run_capture()[0]['captureStatus']
        self.assertIn('HTTP 301; Location host fixture.files.test', status)
        self.assertIn('HTTP 302; Location host next.files.test', status)
        self.assertNotIn('token', status)
        self.assertEqual(FINAL, self.fetch.calls[-1])
        self.assert_queued('SECOND_REDIRECT')

    def test_disallowed_location_does_not_fetch_cdn_robots_or_target(self):
        for target in ('http://fixture.files.test/assets/menu.pdf', CDN + '/assets/other.pdf',
                       CDN + '/assets/menu.png', CDN + '/assets/menu.pdf?secret=token',
                       'https://user:pass@fixture.files.test/assets/menu.pdf', CDN + '/login/menu.pdf'):
            with self.subTest(target=target):
                self.fetch.responses[FILE] = (301, '', b'', target)
                self.fetch.calls.clear()
                status = self.run_capture()[0]['captureStatus']
                self.assertIn('HTTP 301; Location host fixture.files.test', status)
                self.assertNotIn('secret', status)
                self.assertEqual([ORIGIN + '/robots.txt', MENU, FILE], self.fetch.calls)
                self.assert_queued('REDIRECT_NOT_ALLOWED')

    def test_existing_query_kept_and_never_printed_in_http_failure_diagnostic(self):
        original, final = FILE + '?variant=2', FINAL + '?variant=2'
        self.fetch.responses[MENU] = (200, 'text/html', b'<a href="/_files/menu.pdf?variant=2">Menu</a>')
        self.fetch.responses[original] = (301, '', b'', final)
        self.fetch.responses[final] = (500, '', b'')
        status = self.run_capture(label='Menu')[0]['captureStatus']
        self.assertIn('HTTP 500', status)
        self.assertNotIn('variant', status)
        self.assertIn(final, self.fetch.calls)
        self.assert_queued('HTTP_500')

    def test_cdn_html_login_is_blocked_and_queued(self):
        self.fetch.responses[FINAL] = (200, 'text/html', b'<p>Sign in to continue</p><input type=password>')
        self.assertIn('CDN HTTP 200', self.run_capture()[0]['captureStatus'])
        self.assert_queued('ACCESS_CONTROL')

    def test_wrong_file_type_reports_http_status_and_queues_once_on_retry(self):
        self.fetch.responses[FILE] = (200, 'text/html', b'<p>Our menu</p>')
        status = self.run_capture()[0]['captureStatus']
        self.assertIn('Selected link did not return a supported menu file (HTTP 200)', status)
        cm.run(raw=self.raw, work_dir=self.work, fetch=self.fetch, link_text=LABEL)
        self.assert_queued('UNSUPPORTED_FILE')

    def test_origin_robots_disallow_remains_authoritative_for_selected_file(self):
        self.fetch.responses[ORIGIN + '/robots.txt'] = (200, 'text/plain', b'User-agent: *\nDisallow: /_files')
        self.run_capture()
        self.assert_queued('ORIGIN_ROBOTS_DISALLOWED')
        self.assertEqual([ORIGIN + '/robots.txt', MENU], self.fetch.calls)

    def test_only_explicit_menu_pdf_hint_on_reviewed_origin_may_redirect(self):
        direct = dict(ROW, menuUrl=FILE)
        status, _ = cm.capture(direct, self.raw, fetch=self.fetch,
                               cdn_approvals=cm.load_cdn_approvals(self.approvals))
        self.assertEqual('BLOCKED', status)
        self.assertNotIn(CDN + '/robots.txt', self.fetch.calls)
        records = self.run_capture([dict(direct, hintType='MENU_PDF')], label=None)
        self.assertTrue(records[0]['captureStatus'].startswith('CAPTURED'))

    def test_approved_cdn_cannot_be_used_as_an_unreviewed_direct_menu_url(self):
        self.assertTrue(self.run_capture([dict(ROW, menuUrl=FINAL, hintType='MENU_PDF')])[0]
                        ['captureStatus'].startswith('BLOCKED'))
        self.assertEqual([], self.fetch.calls)
        self.assert_queued('UNAPPROVED_ORIGIN')

    def test_discovery_preserves_reviewed_hint_for_capture_without_following(self):
        outlet = dict(restaurantId=ROW['restaurantId'])

        def fetch(url):
            code, kind, body = self.fetch.get(url)[:3]
            return code, kind, body.decode()

        record = ds.inspect(outlet, FILE, 'OUTLET_WEBSITE', True, fetch, 'MENU_PDF')
        self.assertEqual(('AUTO_OK', FILE, 'MENU_PDF'),
                         (record['automationStatus'], record['menuUrl'], record['hintType']))
        self.assertEqual([ORIGIN + '/robots.txt', FILE], self.fetch.calls)
        self.assertTrue(self.run_capture([record], label=None, allow_unknown=True)[0]
                        ['captureStatus'].startswith('CAPTURED'))

    def test_wildcard_matches_exactly_one_dns_label(self):
        self.assertTrue(cm.cdn_matches('AbC-9.files.test', '*.files.test'))
        self.assertTrue(cm.cdn_matches('fixture.files.test', 'fixture.files.test'))
        for host in ('files.test', 'a.b.files.test', 'a.files.test.other', '-a.files.test', 'a_.files.test'):
            self.assertFalse(cm.cdn_matches(host, '*.files.test'))

    def test_terms_evidence_requires_url_date_and_owner_fields(self):
        for invalid in (dict(termsEvidence='https://provider.test/terms'),
                        dict(termsEvidence='2026-12-02 no terms page found'),
                        *(dict(termsEvidence=f'{marker} {APPROVAL["termsEvidence"]}')
                          for marker in ('REPLACE', 'TODO', 'TBD')),
                        dict(approvedBy=''), dict(approvedDate='2026-02-30')):
            with self.subTest(invalid=invalid):
                self.set_approval(**invalid)
                self.run_capture()
                self.assert_queued('CDN_APPROVAL_INVALID')
                self.assertNotIn(CDN + '/robots.txt', self.fetch.calls)

    def test_prohibited_terms_never_offer_browser_save(self):
        self.set_approval(termsEvidence=APPROVAL['termsEvidence'] + ' AUTOMATION_PROHIBITED')
        self.run_capture()
        self.assert_queued('AUTOMATION_PROHIBITED', 'NONE_PROHIBITED')
        self.assertNotIn(CDN + '/robots.txt', self.fetch.calls)
        self.fetch.calls.clear()
        self.approvals.unlink()
        self.run_capture([dict(ROW, automationStatus='NEEDS_HUMAN', notes='AUTOMATION_PROHIBITED')])
        self.assert_queued('AUTOMATION_PROHIBITED', 'NONE_PROHIBITED')
        self.assertEqual([], self.fetch.calls)

    def test_batch_continues_and_identical_captures_are_immutable(self):
        middle = ORIGIN + '/missing.pdf'
        self.fetch.responses[middle] = (503, '', b'')
        records = [dict(ROW, hintType='MENU_PDF', menuUrl=FILE),
                   dict(ROW, restaurantId='T90002', hintType='MENU_PDF', menuUrl=middle),
                   dict(ROW, restaurantId='T90003', hintType='MENU_PDF', menuUrl=FILE)]
        for _ in range(2):
            results = self.run_capture(records, label=None)
            self.assertEqual(['CAPTURED', 'BLOCKED', 'CAPTURED'],
                             [r['captureStatus'].split(':')[0] for r in results])
        self.assertIn('Unchanged content; nothing added', results[0]['captureStatus'])
        for rid in ('T90001', 'T90003'):
            self.assertEqual('001', cm.load_latest_capture(rid, self.raw)['captureId'])
        self.assertEqual([('T90002', 'HTTP_503')], [(r['restaurantId'], r['reasonCode']) for r in rows(self.queue)])

    def test_bad_existing_index_cannot_stop_the_next_restaurant(self):
        existing = self.raw / ROW['restaurantId'] / 'capture.json'
        existing.parent.mkdir(parents=True)
        original = b'{"restaurantId":"T90001","captures":[{}]}'
        existing.write_bytes(original)
        records = self.run_capture([ROW, dict(ROW, restaurantId='T90002')])
        self.assertEqual(['BLOCKED', 'CAPTURED'], [r['captureStatus'].split(':')[0] for r in records])
        self.assertEqual('INVALID_CAPTURE_INDEX', rows(self.queue)[0]['reasonCode'])
        self.assertEqual(original, existing.read_bytes())

    def test_duplicate_anchors_even_to_same_url_are_ambiguous(self):
        self.fetch.responses[MENU] = (200, 'text/html', PAGE[2] * 2)
        self.assertTrue(self.run_capture()[0]['captureStatus'].startswith('NEEDS_HUMAN'))
        self.assertEqual([ORIGIN + '/robots.txt', MENU], self.fetch.calls)
        self.assert_queued('LINK_LABEL_MISSING_OR_AMBIGUOUS', 'OWNER_BROWSER_SAVE')

    def test_missing_static_label_and_script_only_page(self):
        self.assertTrue(self.run_capture(label='Missing')[0]['captureStatus'].startswith('NEEDS_HUMAN'))
        self.fetch.responses[MENU] = (200, 'text/html', b'<img src="/logo.png">' + b'<script src="bundle.js"></script>' * 3)
        self.assertTrue(self.run_capture(label='Missing')[0]['captureStatus'].startswith('NEEDS_BROWSER'))
        self.assertNotIn(FILE, self.fetch.calls)

    def test_standalone_image_alt_and_bulk_anchor_do_not_qualify_for_redirect(self):
        self.fetch.responses[MENU] = (200, 'text/html', b'<img src="/_files/menu.pdf" alt="Menu">')
        self.assertTrue(self.run_capture(label='Menu')[0]['captureStatus'].startswith('BLOCKED'))
        self.fetch.responses[MENU] = PAGE
        self.assertTrue(self.run_capture(label=None)[0]['captureStatus'].startswith('CAPTURED'))
        self.assertNotIn(CDN + '/robots.txt', self.fetch.calls)
        self.assertIn(FILE, [r['sourceUrl'] for r in rows(self.queue)])

    def test_client_retains_location_and_uses_shared_two_second_clock_for_cdn(self):
        class Response(BytesIO):
            status = 200

        clock = [0]
        calls = []

        def open_url(request, timeout):
            url = request.full_url
            calls.append((url, clock[0]))
            code, kind, body, *location = self.fetch.responses[url]
            headers = Message()
            if kind:
                headers['Content-Type'] = kind
            if location:
                headers['Location'] = location[0]
            if code != 200:
                raise HTTPError(url, code, 'fixture', headers, BytesIO())
            response = Response(body)
            response.headers = headers
            return response

        client = cm.Client()
        with (patch.object(cm.time, 'monotonic', side_effect=lambda: clock[0]),
              patch.object(cm.time, 'sleep', side_effect=lambda delay: clock.__setitem__(0, clock[0] + delay)),
              patch.object(client.opener, 'open', side_effect=open_url)):
            self.assertTrue(self.run_capture(fetch=client)[0]['captureStatus'].startswith('CAPTURED'))
        self.assertEqual([(ORIGIN + '/robots.txt', 0), (MENU, 2), (FILE, 4),
                          (CDN + '/robots.txt', 6), (FINAL, 8)], calls)

    def test_no_redirect_handler_preserves_even_a_malformed_location(self):
        calls = []

        class FixtureHttps(HTTPSHandler):
            def https_open(self, request):
                calls.append(request.full_url)
                headers = Message()
                headers['Location'] = 'https://[bad/menu.pdf?secret=token'
                response = addinfourl(BytesIO(), headers, request.full_url, 301)
                response.msg = 'Redirect fixture'
                return response

        client = cm.Client()
        client.opener = build_opener(ProxyHandler({}), FixtureHttps(), ds.NoRedirect())
        response = client.get(FILE)
        diagnostic, _ = cm.http_details(FILE, response)
        self.assertEqual('HTTP 301; Location host unavailable', diagnostic)
        self.assertEqual([FILE], calls)


if __name__ == '__main__':
    unittest.main()
