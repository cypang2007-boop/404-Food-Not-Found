import os
from pathlib import Path
import shutil
import threading
import unittest
from unittest.mock import Mock
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

from capture_menu import CaptureIssue, PageSession, check_public_html, menu_facts
from render_menu_browser import render

MENU = '<main><ul><li>Rice RM 11</li><li>Soup RM 12</li><li>Noodles RM 13</li></ul></main>'
PASSWORD = '<input type="password">'


class GuardTest(unittest.TestCase):
    def test_known_auxiliary_popups(self):
        for form in ('<form class="poco-login-form-ajax">', '<div id="qodef-membership-login-modal-part" hidden>'):
            content = (form + PASSWORD + ('</form>' if 'form' in form else '</div>') + MENU).encode()
            with self.subTest(form=form):
                with self.assertRaisesRegex(CaptureIssue, 'rule=PASSWORD_INPUT'):
                    check_public_html(200,'text/html',content)
                self.assertIn('AUX_LOGIN_FORM_IGNORED',check_public_html(200,'text/html',content,True))

    def test_login_challenge_and_public_gate_stay_blocked(self):
        for snippet in ('<main><form>'+PASSWORD+'</form></main>',MENU+'<form>'+PASSWORD+'</form>',
                        '<main>'+PASSWORD+'</main>', MENU+'<p>Members only</p>',
                        MENU+'<iframe class="h-captcha"></iframe>', '<h1>Just a moment</h1>',
                        MENU+'<p>Subscribe to continue</p>',
                        '<form hidden>'+PASSWORD+'</form><div>Rice RM 11</div>'):
            with self.subTest(snippet=snippet), self.assertRaises(CaptureIssue):
                check_public_html(200,'text/html',snippet.encode(),True)

    def test_http_and_mime_forensics(self):
        for code in (302,401,403,429):
            with self.assertRaisesRegex(CaptureIssue,f'contentType=text/html rule=HTTP_STATUS matched=HTTP {code}'):
                check_public_html(code,'text/html',MENU.encode(),True)
        with self.assertRaisesRegex(CaptureIssue,'contentType=application/pdf rule=CONTENT_TYPE'):
            check_public_html(200,'application/pdf',MENU.encode(),True)


class Site(BaseHTTPRequestHandler):
    hits = []

    def do_GET(self):
        self.hits.append(self.path)
        content = {
            '/robots.txt': 'User-agent: *\nDisallow: /menu/blocked\n',
            '/menu': ('<main><ul id="list"></ul><a href="/other">View full menu</a></main>'
                      '<script>document.getElementById("list").innerHTML='
                      '"<li>Rice RM 11</li><li>Soup RM 12</li><li>Noodles RM 13</li>"</script>'),
            '/menu/table': (Path(__file__).parent/'fixtures/rendered_menu_table.html').read_text(encoding='utf-8'),
            '/menu/spa': ('<main><a href="/menu/inside">View full menu</a></main>'
                          '<script>document.querySelector("a").onclick = (event) => {'
                          'event.preventDefault(); history.pushState(null, "", "/menu/inside");'
                          'document.querySelector("main").innerHTML = "<li>Soup RM 12</li>"; };</script>'),
            '/menu/blank': ('<div id="root"></div><script src="/assets/app.js"></script>'
                            '<link rel="stylesheet" href="https://fonts.example.net/font.css?opaque=value">'),
            '/menu/gate': '<main><script>document.write("<label>Login<input type=password></label>")</script></main>',
            '/menu/bot': '<main><script>document.write("<p>Verify you are human</p>")</script></main>',
        }.get(self.path,'')
        self.send_response(200 if content else 404)
        self.send_header('Content-Type','text/plain' if self.path=='/robots.txt' else 'text/html')
        self.end_headers()
        self.wfile.write(content.encode())

    def log_message(self, *args):
        pass


@unittest.skipUnless(os.getenv('COLLECTION_TEST_RENDER') == '1','Installed browser fixture is opt-in')
class BrowserFixtureTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.server=ThreadingHTTPServer(('127.0.0.1',0),Site)
        cls.thread=threading.Thread(target=cls.server.serve_forever,daemon=True)
        cls.thread.start()
        # Requests use a local port, with only the network owner classifier patched.
        cls.origin=f'http://127.0.0.1:{cls.server.server_port}'

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()
        cls.thread.join()
        cls.server.server_close()

    def setUp(self):
        from unittest.mock import patch
        import discover_sources
        self.addCleanup(patch.stopall)
        patch.object(discover_sources,'domain',return_value='127.0.0.1').start()
        self.approvals={('R01871','127.0.0.1'):{'reason':''}}
        self.scopes={('R01871','127.0.0.1'):('/menu',)}
        Site.hits.clear()

    def session(self,renderer=None):
        return PageSession(self.approvals,self.scopes,renderer=renderer,allow_aux_login_forms=True)

    def test_render_extracts_visible_javascript_prices(self):
        url=self.origin+'/menu'
        plain=self.session().read('R01871',url)
        actual=self.session(render).read('R01871',url)
        self.assertEqual([],list(menu_facts(plain['page'],plain)))
        self.assertEqual(3,len(list(menu_facts(actual['page'],actual))))
        self.assertEqual('BROWSER_RENDERED',actual['renderMethod'])
        self.assertEqual(2, Site.hits.count('/menu'))

    def test_table_pairs_named_cells_and_ignores_description_and_hidden_rows(self):
        parsed = self.session(render).read('R01871',self.origin+'/menu/table')
        rows = list(menu_facts(parsed['page'],parsed))
        self.assertEqual(5,len(rows))
        self.assertEqual(('Kaya Toast (B01)','5.90','BREAKFAST_SET'),
                         (rows[0]['itemName'],rows[0]['priceRM'],rows[0]['menuContext']))
        self.assertEqual({'Hot','Iced','With ice','Without ice'},{row['variant'] for row in rows[1:]})

    def test_click_keeps_the_spa_context_and_does_not_refetch_menu_document(self):
        capture = self.session(render).read('R01871',self.origin+'/menu/spa','View full menu')
        self.assertEqual(self.origin+'/menu/inside',capture['sourceUrl'])
        self.assertEqual('Soup',next(menu_facts(capture['page'],capture))['itemName'])
        self.assertNotIn('/menu/inside',Site.hits)
        self.assertEqual(2,len(capture['renderDiagnostics']))

    def test_blank_document_keeps_diagnostics_and_never_fetches_refused_resources(self):
        session = self.session(render)
        with self.assertRaisesRegex(CaptureIssue,'menu link'):
            session.read('R01871',self.origin+'/menu/blank','View full menu')
        root = session.render_audit['renderDiagnostics'][0]
        self.assertGreater(root['renderedHtmlLength'],0)
        self.assertEqual(0,root['visibleTextLength'])
        self.assertEqual(0,root['bodyDomTextLength'])
        refused = session.render_audit['refusedRequests']
        self.assertEqual({'PATH_SCOPE_BLOCKED','CROSS_ORIGIN_BLOCKED'},{row['reason'] for row in refused})
        self.assertFalse(any('?' in row['url'] for row in refused))
        self.assertNotIn('/assets/app.js',Site.hits)

    def test_out_of_scope_link_is_refused(self):
        with self.assertRaisesRegex(CaptureIssue,'owner access gate'):
            self.session(render).read('R01871',self.origin+'/menu','View full menu')
        self.assertNotIn('/other',Site.hits)

    def test_login_and_bot_challenge_in_rendered_dom(self):
        for suffix,rule in [('gate','PASSWORD_INPUT'),('bot','BOT_CHALLENGE')]:
            with self.subTest(suffix=suffix), self.assertRaisesRegex(CaptureIssue,rule):
                self.session(render).read('R01871',self.origin+'/menu/'+suffix)

    def test_robots_disallow_never_starts_browser(self):
        renderer=Mock()
        with self.assertRaisesRegex(CaptureIssue,'robots.txt disallows'):
            self.session(renderer).read('R01871',self.origin+'/menu/blocked')
        renderer.assert_not_called()
        self.assertNotIn('/menu/blocked',Site.hits)
