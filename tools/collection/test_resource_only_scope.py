import unittest
from unittest.mock import Mock

from capture_menu import CaptureIssue, PageSession, capture, checked_get
from discover_sources import access_reason


class VishalResourceOnlyTest(unittest.TestCase):
    origin = 'https://www.vishalfood.com'
    rid = 'R01696'
    key = (rid, 'vishalfood.com')

    def setUp(self):
        self.client = Mock(spec=['get'])
        self.client.get.side_effect = [
            (200,'text/plain',b'User-agent: *\nDisallow: /assets/blocked.js'),
            (200,'application/javascript',b'window.menu = [];'),
        ]
        self.approvals = {self.key: {'reason':''}, ('R02043', 'vishalfood.com'): {'reason':''}}
        self.scopes = {self.key: ('/','/menu','/assets/'),('R02043','vishalfood.com'):('/','/assets/')}
        self.session = PageSession(self.approvals,self.scopes,client=self.client,renderer=Mock())

    def resource(self, path, kind='script', rid=None):
        target = path if path.startswith('https://') else self.origin+path
        return self.session.renderer_resource(rid or self.rid,self.origin+'/','text/html',target,kind)

    def test_direct_page_read_and_capture_refuse_asset_before_network(self):
        url = self.origin+'/assets/menu.js'
        for action in (lambda: self.session.read(self.rid,url), lambda: checked_get(self.client,url,{})):
            with self.assertRaisesRegex(CaptureIssue,'renderer subresources only'):
                action()
        status, reason = capture(dict(restaurantId=self.rid,automationStatus='AUTO_OK',menuKind='DINE_IN',
                                      sourceUrl=self.origin+'/',menuUrl=url), '.', fetch=self.client)
        self.assertEqual('BLOCKED',status)
        self.assertIn('renderer subresources only',reason)
        self.client.get.assert_not_called()

    def test_asset_navigation_and_non_script_resource_types_never_fetch(self):
        for kind in ('navigation','document','xhr','fetch'):
            self.assertEqual({'reason':'RESOURCE_ONLY_PATH'},self.resource('/assets/menu.js',kind))
        self.assertEqual({'reason':'RESOURCE_ONLY_PATH'},self.resource('/assets/menu.js',rid='R02043'))
        self.client.get.assert_not_called()

    def test_only_same_origin_approved_path_without_query_or_fragment_may_fetch(self):
        for path,reason in (('/assets/menu.js?v=2','PATH_SCOPE_BLOCKED'),('/assets/menu.js#tag','PATH_SCOPE_BLOCKED'),
                            ('/assets%2fmenu.js','PATH_SCOPE_BLOCKED'),('/assets/menu.js?','PATH_SCOPE_BLOCKED'),
                            ('https://other.example/assets/menu.js','CROSS_ORIGIN_BLOCKED'),
                            ('https://vishalfood.com/assets/menu.js','CROSS_ORIGIN_BLOCKED'),
                            ('/outside/menu.js','PATH_SCOPE_BLOCKED')):
            self.assertEqual({'reason':reason},self.resource(path))
        self.client.get.assert_not_called()

    def test_script_and_stylesheet_are_allowed_with_correct_mime_and_body(self):
        self.client.get.side_effect = [
            (404,'text/html',b'<html>Missing</html>'),
            (200,'application/javascript',b'window.menu = [];'),
            (200,'text/css',b'body{display:block}'),
        ]
        self.assertEqual(('application/javascript',b'window.menu = [];'),self.resource('/assets/menu.js'))
        self.assertEqual(('text/css',b'body{display:block}'),self.resource('/assets/menu.css','stylesheet'))

    def test_html_is_refused_even_when_disguised_as_script(self):
        for mime,body in (('text/html',b'<html>Page</html>'),
                          ('application/javascript',b' \t<!DOCTYPE html><html>Page</html>'),
                          ('application/javascript',b'\xef\xbb\xbf<html>Page</html>')):
            with self.subTest(mime=mime,body=body):
                self.client.get.side_effect = [(404,'text/html',b''),(200,mime,body)]
                self.session.robots.clear()
                self.assertEqual({'reason':'CONTENT_TYPE_BLOCKED'},self.resource('/assets/menu.js'))

    def test_live_robots_disallow_prevents_subresource_fetch(self):
        self.assertEqual({'reason':'ORIGIN_ROBOTS_DISALLOWED'},self.resource('/assets/blocked.js'))
        self.client.get.assert_called_once_with(self.origin+'/robots.txt')

    def test_asset_traversal_and_variants_cannot_reach_pages_or_subresources(self):
        for path in ('/assets/../x','/assets/%2e%2e/x','/ASSETS/','/assets\\..\\x'):
            with self.subTest(path=path):
                url = self.origin+path
                for read in (lambda: checked_get(self.client,url,{}),
                             lambda: self.session.read(self.rid,url)):
                    with self.assertRaisesRegex(CaptureIssue,'renderer subresources only'):
                        read()
                self.assertEqual({'reason':'RESOURCE_ONLY_PATH'},self.resource(path,'navigation'))
                self.assertEqual({'reason':'RESOURCE_ONLY_PATH'},self.resource(path,'document'))
                self.assertEqual({'reason':'PATH_SCOPE_BLOCKED'},self.resource(path))
                self.client.get.assert_not_called()

    def test_root_prefix_matches_only_root(self):
        scope = {self.key: ('/',)}
        self.assertEqual('',access_reason(self.rid,self.origin+'/',self.approvals,scope))
        self.assertEqual('PATH_SCOPE_BLOCKED',access_reason(self.rid,self.origin+'/foo',self.approvals,scope))
