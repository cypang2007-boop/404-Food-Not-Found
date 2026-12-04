"""Capture reviewed menu URLs into immutable, numbered raw capture folders."""
import argparse
from collections import Counter
from calendar import monthrange
import csv
from datetime import date
from decimal import Decimal
from http.client import HTTPException
import hashlib
from io import BytesIO
from html.parser import HTMLParser
import json
import posixpath
from pathlib import Path
import re
import shutil
import subprocess
import time
from urllib.error import HTTPError
from urllib.parse import unquote, urljoin, urlsplit
from urllib.request import Request, build_opener
from urllib.robotparser import RobotFileParser

from automation_common import (ACCESS_CONTROL, ROOT, SOCIAL, WORK, MULTI_VENUE, save,
                               MenuLinks, MenuPage, menu_file, image_source, blocked, domain, matches,
                               now, rows)
from discover_sources import (NoRedirect, UA, access_reason, approval_host, robots_allows, terms_reason,
                              load_approvals, path_scopes)
from batch_common import json_bytes, replace_outputs

VERSION = '2.0'
MAX_BYTES = 25 * 1024 * 1024
MAX_FILES = 30
REDIRECTS = {301, 302, 303, 307, 308}
HTML_TYPES = {'text/html', 'application/xhtml+xml'}
RESOURCE_TYPES = {'script': {'text/javascript', 'application/javascript', 'application/x-javascript'},
                  'stylesheet': {'text/css'}, 'xhr': {'application/json', 'text/plain'},
                  'fetch': {'application/json', 'text/plain'}}
RESTRICTED_URL = re.compile(
    r'(?:^|[/_.?=&-])(login|signin|sign-in|account|delivery|takeaway|takeout|grabfood|foodpanda|shopeefood)'
    r'(?:$|[/_.?=&-])', re.I)
DNS_LABEL = r'[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?'
DNS_HOST = re.compile(rf'{DNS_LABEL}(?:\.{DNS_LABEL})*', re.I | re.ASCII)
QUEUE_FIELDS = ('restaurantId', 'sourceUrl', 'reasonCode', 'suggestedAction', 'queuedAt')
try:
    from PIL import Image
except ImportError:
    Image = None


class Client:
    def __init__(self):
        self.opener = build_opener(NoRedirect())
        self.last = None
        self.interval = 2

    def get(self, url):
        if self.last is not None:
            time.sleep(max(0, self.interval - (time.monotonic() - self.last)))
        self.last = time.monotonic()
        try:
            with self.opener.open(Request(url, headers={'User-Agent': UA}), timeout=20) as response:
                content = response.read(MAX_BYTES + 1)
                if len(content) > MAX_BYTES:
                    raise CaptureIssue('FILE_TOO_LARGE', f'HTTP {response.status}; response exceeds size limit')
                return response.status, response.headers.get_content_type(), content
        except HTTPError as error:
            with error:
                locations = error.headers.get_all('Location', []) if error.headers else []
                if 300 <= error.code < 400 and len(locations) == 1:
                    return error.code, '', b'', locations[0]
                return error.code, '', b''


class CaptureIssue(ValueError):
    def __init__(self, code, message, status='BLOCKED', action='OWNER_ENQUIRY'):
        super().__init__(message)
        self.code, self.status, self.action = code, status, action


def cdn_matches(host, pattern):
    host, pattern = host.lower(), pattern.lower()
    if pattern.startswith('*.'):
        label, _, tail = host.partition('.')
        return tail == pattern[2:] and re.fullmatch(DNS_LABEL, label, re.ASCII) is not None
    return host == pattern


def load_cdn_approvals(path):
    approvals = []
    for row in rows(path):
        pattern = (row.get('hostPattern') or '').strip().lower()
        if not DNS_HOST.fullmatch(pattern.removeprefix('*.')):
            continue
        reason = terms_reason(row.get('termsEvidence') or '', require_url=True)
        acceptance = (row.get('acceptRobotsUnavailable') or 'NO').strip().upper() or 'NO'
        approved_date = (row.get('approvedDate') or '').strip()
        try:
            valid_date = date.fromisoformat(approved_date).isoformat() == approved_date
        except ValueError:
            valid_date = False
        if not reason and (acceptance not in {'YES', 'NO'} or not valid_date
                           or not (row.get('approvedBy') or '').strip()):
            reason = 'CDN approval requires YES/NO, approvedBy and a YYYY-MM-DD approvedDate'
        row_hash = hashlib.sha256(json.dumps(row, ensure_ascii=False).encode('utf-8')).hexdigest()[:12]
        approvals.append((pattern, acceptance == 'YES', f'{pattern}:{approved_date}:{row_hash}', reason))
    return approvals


def cdn_approval(host, approvals, diagnostic):
    matching = [entry for entry in approvals if cdn_matches(host, entry[0])]
    for _, _, _, reason in matching:
        if 'AUTOMATION_PROHIBITED' in reason:
            raise CaptureIssue('AUTOMATION_PROHIBITED', f'{diagnostic}; {reason}', action='NONE_PROHIBITED')
    specific = [entry for entry in matching if entry[0] == host] or matching
    if not specific:
        raise CaptureIssue('CDN_NOT_APPROVED', f'{diagnostic}; CDN host has no approval')
    if len(specific) != 1 or specific[0][3]:
        reason = 'Multiple matching approvals' if len(specific) != 1 else specific[0][3]
        raise CaptureIssue('CDN_APPROVAL_INVALID', f'{diagnostic}; {reason}')
    return specific[0][1:3]


class VisibleText(HTMLParser):
    def __init__(self):
        super().__init__()
        self.hidden = 0
        self.scripts = False
        self.text = []
        self.password = False
        self.assets = []
        self.script_count = 0

    def handle_starttag(self, tag, attrs):
        attrs = dict(attrs)
        if tag == 'script':
            self.script_count += 1
        if not self.hidden and tag in {'img', 'a'}:
            candidate = ''
            if tag == 'img':
                candidate = image_source(attrs)
            elif re.search(r'\.(?:jpe?g|png|pdf)(?:[?#]|$)', attrs.get('href') or '', re.I):
                candidate = attrs['href']
            label = ' '.join(str(attrs.get(k) or '') for k in ('alt', 'class', 'id'))
            if candidate and not re.search(
                    r'logo|icon|sprite|tracking|tracker|pixel|facebook|instagram|twitter|whatsapp',
                    candidate + ' ' + label, re.I):
                self.assets.append(candidate)
        if tag in {'script', 'style', 'noscript', 'template'}:
            self.hidden += 1
            self.scripts |= tag == 'script'
        if tag == 'input' and (attrs.get('type') or '').lower() == 'password':
            self.password = True

    def handle_endtag(self, tag):
        if tag in {'script', 'style', 'noscript', 'template'} and self.hidden:
            self.hidden -= 1

    def handle_data(self, data):
        if not self.hidden and data.strip():
            self.text.append(data.strip())


def media_type(body):
    """Recognise supported originals by signature, never by filename alone."""
    if body.startswith(b'%PDF-'):
        return 'application/pdf', 'pdf'
    if body.startswith(b'\xff\xd8\xff'):
        return 'image/jpeg', 'jpg'
    if body.startswith(b'\x89PNG\r\n\x1a\n'):
        return 'image/png', 'png'
    return '', ''


def usable_image(body):
    if len(body) < 30 * 1024:
        return False
    if Image is not None:
        try:
            with Image.open(BytesIO(body)) as image:
                return min(image.size) >= 400
        except (OSError, ValueError, Image.DecompressionBombError):
            return False
    return True


def check_origin_robots(fetch, url, robots):
    """Check the path against cached, live origin rules before any request or navigation."""
    parts = urlsplit(url)
    origin = f'{parts.scheme}://{parts.netloc}'
    if origin not in robots:
        code, mime, body = fetch.get(origin + '/robots.txt')[:3]
        if code in {404, 410}:
            rules, robots_status = '', 'NO_ROBOTS'
        elif code == 200 and mime not in HTML_TYPES and not body.lstrip().startswith(b'<'):
            rules, robots_status = body.decode('utf-8', errors='replace'), 'ALLOWED'
        else:
            raise CaptureIssue('ORIGIN_ROBOTS_BLOCKED', f'robots.txt unavailable HTTP {code}: {origin}')
        robot = RobotFileParser()
        robot.parse(rules.splitlines())
        robots[origin] = robot, rules, robots_status
    robot, rules, _ = robots[origin]
    if not robots_allows(robot, rules, url):
        raise CaptureIssue('ORIGIN_ROBOTS_DISALLOWED', f'robots.txt disallows {url}')
    apply_robot_delay(fetch, robot)


def resource_only_url(url):
    parts = urlsplit(url)
    path = ('/'+unquote(parts.path).replace('\\','/').lstrip('/')).casefold()
    # Deny both entering and leaving this resource-only tree by path normalization.
    return approval_host(parts.hostname or '')=='vishalfood.com' and any(
        name=='/assets' or name.startswith('/assets/') for name in (path,posixpath.normpath(path)))


def refuse_resource_page(url):
    if resource_only_url(url):
        raise CaptureIssue('RESOURCE_ONLY_PATH','Vishal assets are renderer subresources only')


def checked_get(fetch, url, robots):
    refuse_resource_page(url)
    check_origin_robots(fetch,url,robots)
    return fetch.get(url)


def apply_robot_delay(fetch, robot):
    if hasattr(fetch, 'interval'):
        rate = robot.request_rate(UA)
        fetch.interval = max(fetch.interval, 2, robot.crawl_delay(UA) or 0,
                             rate.seconds / rate.requests if rate and rate.requests else 0)


class PageFacts(VisibleText):
    """Collect plain visible text and schema.org data without requesting linked resources."""
    def __init__(self, body):
        super().__init__()
        self.structured, self.alt, self.script = [], [], None
        self.feed(body.decode('utf-8-sig', errors='replace'))

    def handle_starttag(self, tag, pairs):
        attrs = dict(pairs)
        if tag == 'script' and attrs.get('type','').lower() == 'application/ld+json':
            self.script = []
        if tag == 'img' and attrs.get('alt'):
            self.alt.append(attrs['alt'].strip())
        super().handle_starttag(tag,pairs)

    def handle_data(self, data):
        if self.script is not None:
            self.script.append(data)
        super().handle_data(data)

    def handle_endtag(self, tag):
        if tag=='script' and self.script is not None:
            try:
                self.structured.append(json.loads(''.join(self.script)))
            except ValueError:
                pass
            self.script = None
        super().handle_endtag(tag)


def objects(json_value):
    if isinstance(json_value,dict):
        yield json_value
        for value in json_value.values():
            yield from objects(value)
    elif isinstance(json_value,list):
        for value in json_value:
            yield from objects(value)


def freshness(evidence_date, captured_at):
    if not evidence_date:
        return 'UNKNOWN'
    evidence, captured = date.fromisoformat(evidence_date), date.fromisoformat(captured_at[:10])
    if evidence > captured:
        return 'INVALID_DATE'
    months = captured.year*12+captured.month-1-6
    year,index = divmod(months,12)
    month = index+1
    return 'STALE' if evidence < date(year,month,min(captured.day,monthrange(year,month)[1])) else 'CURRENT'


def named_table_prices(rows):
    """Pair only the title and price cells in each visible menu row."""
    amount = r'RM\s*(\d{1,5}(?:\.\d{1,2})?)'
    seen = set()
    for row in rows:
        name, listed = row['title'], row['price']
        if single := re.fullmatch(amount,listed,re.I):
            variants = (('',single[1]),)
        elif hot_iced := re.fullmatch('Hot '+amount+' / Iced '+amount,listed,re.I):
            variants = (('Hot',hot_iced[1]),('Iced',hot_iced[2]))
        elif ice := re.fullmatch(amount+r' \(with ice\) / '+amount+r' \(without ice\)',listed,re.I):
            variants = (('With ice',ice[1]),('Without ice',ice[2]))
        else:
            continue
        for variant, price in variants:
            normalized = f'{Decimal(price):.2f}'
            key = name.casefold(), variant.casefold(), normalized, row['context']
            if name and Decimal(price)>0 and key not in seen:
                seen.add(key)
                yield dict(itemName=name,variant=variant,priceRM=normalized,menuContext=row['context'])


def menu_facts(page, meta):
    """Read unambiguous names/prices. Dates, outlet applicability and channel come from evidence."""
    structured = getattr(page,'named_price_rows',None)
    if structured is not None:
        # A recognized table must never fall back to adjacent description text.
        for row in named_table_prices(structured):
            yield dict(row,category=meta.get('category',''),menuKind=meta.get('menuKind','UNKNOWN'),
                       portionText='',charges='',chargeStatus='UNKNOWN',
                       staleness=freshness(meta.get('evidenceDate',''),meta['capturedAt']),
                       disposition='REFERENCE_ONLY')
        return
    prices = r'[0-9]{1,5}(?:\.[0-9]{1,2})?'
    line = re.compile(rf'(?P<name>.+?)\s+(?P<promo>from\s+)?(?:RM|MYR)\s*(?P<price>{prices})(?P<extra>\s*\+\+)?$',re.I)
    amount = re.compile(rf'(?P<promo>from\s+)?(?:RM|MYR)\s*(?P<price>{prices})(?P<extra>\s*\+\+)?$',re.I)
    noise = re.compile(r'\b(tax|sst|service charge|market price|per person|buffet package|set lunch|^from)\b',re.I)
    facts = []
    for index,value in enumerate(page.text+page.alt):
        found = line.fullmatch(value)
        name = found['name'].strip(' :-') if found else ''
        if not found and 0<index<len(page.text):
            found = amount.fullmatch(value)
            name = page.text[index-1]
        if found and 2<len(name)<=110 and not noise.search(name) and not re.search(r'\b(?:RM|MYR)\b',name,re.I):
            facts.append((name, found['price'], bool(found['promo']), bool(found['extra']),''))
    for node in objects(page.structured):
        if node.get('@type')=='MenuItem' and isinstance(node.get('offers'),dict):
            offer = node['offers']
            price = str(offer.get('price',''))
            if isinstance(node.get('name'),str) and offer.get('priceCurrency')=='MYR' and re.fullmatch(prices,price):
                facts.append((node['name'],price,False,False,str(node.get('servingSize',''))))
    age = freshness(meta.get('evidenceDate',''),meta['capturedAt'])
    kind = meta.get('menuKind','UNKNOWN')
    charges = ' | '.join(t for t in page.text if re.search(r'\b(?:service charge|sales tax|sst)\b',t,re.I) and len(t)<=180)
    seen = set()
    for name,price,promo,extra,portion in facts:
        if (name.casefold(),price) in seen or not float(price)>0:
            continue
        seen.add((name.casefold(),price))
        candidate = (kind=='DINE_IN' and not promo and age=='CURRENT' and meta.get('branchApplicability')=='OUTLET_CONFIRMED')
        yield dict(itemName=name,priceRM=price,category=meta.get('category',''),menuKind=kind,
                   portionText=portion,charges=charges if meta.get('branchApplicability')=='OUTLET_CONFIRMED' else '',
                   chargeStatus='UNKNOWN' if extra or not charges else 'REVIEW_WORDING',staleness=age,
                   disposition='DINE_IN_CANDIDATE' if candidate else 'REFERENCE_ONLY')


class PageSession:
    """Reuse the capture client and live robots guards, with in-memory page deduplication."""
    def __init__(self, approvals, scopes=None, client=None, *, allow_aux_login_forms=False, renderer=None):
        self.approvals, self.scopes = approvals, scopes
        self.client = client or Client()
        self.robots, self.pages = {}, {}
        self.render_audit = {}
        self.allow_aux_login_forms, self.renderer = allow_aux_login_forms, renderer

    def verify_url(self, rid, url, *, assets=False):
        if not assets:
            refuse_resource_page(url)
        parsed = urlsplit(url)
        reason = access_reason(rid,url,self.approvals,self.scopes)
        if reason:
            raise CaptureIssue(reason,'Source URL failed the owner access gate')
        if self.renderer and (not self.scopes or parsed.query or parsed.fragment
                              or RESTRICTED_URL.search(unquote(parsed.path))):
            raise CaptureIssue('PATH_SCOPE_BLOCKED','Rendering requires a scoped public URL without a query')

    def read(self, rid, url, link_text=''):
        self.verify_url(rid,url)
        key = (rid,url,link_text)
        if key not in self.pages:
            if menu_file(url) or re.search(r'\.(?:webp|gif|svg)(?:\?|$)',url,re.I):
                raise CaptureIssue('FILE_REQUIRES_PERMISSION','The page authorisation covers HTML facts only')
            status,mime,body = checked_get(self.client,url,self.robots)[:3]
            diagnostics = check_public_html(status,mime,body,self.allow_aux_login_forms)
            details = {}
            if self.renderer:
                details, body, page = self.read_rendered(rid,url,mime,body,link_text)
            else:
                page = PageFacts(body)
            if diagnostics:
                details['guardDiagnostic'] = ' | '.join(filter(None,(diagnostics,details.get('guardDiagnostic'))))
            source_url = details.pop('sourceUrl',url)
            self.pages[key] = dict(sourceUrl=source_url,capturedAt=now(),contentSha256=hashlib.sha256(body).hexdigest(),
                                   page=page,robotsStatus=self.robots_status(source_url),**details)
        return self.pages[key]

    def robots_status(self, url):
        origin = '://'.join(urlsplit(url)[:2])
        entry = self.robots.get(origin)
        return entry[2] if entry else None

    def renderer_resource(self, rid, page_url, mime, target, kind, rendered_html=None):
        if urlsplit(target)[:2] != urlsplit(page_url)[:2]:
            return dict(reason='CROSS_ORIGIN_BLOCKED')
        assets = resource_only_url(target)
        if assets and (rid!='R01696' or kind not in {'script','stylesheet'}):
            return dict(reason='RESOURCE_ONLY_PATH')
        if assets and any(marker in target for marker in ('?', '#', '\\')):
            return dict(reason='PATH_SCOPE_BLOCKED')
        if menu_file(target):
            return dict(reason='FILE_REQUIRES_PERMISSION')
        try:
            self.verify_url(rid,target,assets=assets)
            if kind=='navigation':
                check_public_html(200,mime,rendered_html.encode(),self.allow_aux_login_forms)
                check_origin_robots(self.client,target,self.robots)
                return dict(approved=True)
            if assets:
                check_origin_robots(self.client,target,self.robots)
                response = self.client.get(target)
            else:
                response = checked_get(self.client,target,self.robots)
            status,content_type,content = response[:3]
            if status!=200:
                return dict(reason=f'HTTP_{status}')
            if kind=='document':
                check_public_html(status,content_type,content,self.allow_aux_login_forms)
            elif (content_type not in RESOURCE_TYPES[kind]
                  or assets and content.removeprefix(b'\xef\xbb\xbf').lstrip().startswith(b'<')):
                return dict(reason='CONTENT_TYPE_BLOCKED')
            if len(content)>2_000_000:
                return dict(reason='FILE_TOO_LARGE')
        except CaptureIssue as issue:
            return dict(reason=issue.code)
        except (ValueError,OSError):
            return dict(reason='RESOURCE_UNAVAILABLE')
        return content_type,content

    def read_rendered(self, rid, url, mime, body, link_text):
        def resource(target, kind, rendered_html=None):
            return self.renderer_resource(rid,url,mime,target,kind,rendered_html)

        result = self.renderer(url,mime,body,UA,resource,link_text)
        self.render_audit = dict(renderDiagnostics=result['diagnostics'],refusedRequests=result['refused'],
                                 blockedRequests=len(result['refused']))
        diagnostic = check_public_html(200,mime,result['html'].encode(),self.allow_aux_login_forms)
        if result['linkError']:
            raise CaptureIssue(result['linkError'],'Rendered menu link could not be followed within the owner access gate')
        text = result['text'].encode('utf-8')
        page = PageFacts(b'')
        page.text = [line.strip() for line in result['text'].splitlines() if line.strip()]
        if result['structuredMenu']:
            page.named_price_rows = result['rows']
        return dict(renderMethod='BROWSER_RENDERED',guardDiagnostic=diagnostic,
                    sourceUrl=result['sourceUrl'],**self.render_audit),text,page


def capture_pages(rid, entries, session, snapshot_dir=None):
    """Extract a bounded same-host menu manifest; retain text only with explicit storage permission."""
    urls = [row['sourceUrl'] for row in entries]
    if (not 1<=len(urls)<=12 or len(set(urls))!=len(urls)
            or len({approval_host(domain(url)) for url in urls})!=1):
        raise ValueError('Menu manifest needs 1–12 distinct pages on one approved host')
    for row in entries:
        url = row['sourceUrl']
        approval = session.approvals.get((rid,approval_host(domain(url))),{})
        if snapshot_dir and approval.get('storagePermission')!='TEXT_SNAPSHOT_ALLOWED':
            raise ValueError('No permission to retain full text snapshots')
        captured = session.read(rid,url)
        audit = {k:v for k,v in captured.items() if k!='page'}
        page = captured['page']
        if snapshot_dir:
            snapshot_dir = Path(snapshot_dir).resolve()
            if any(part.casefold() in {'data','raw'} for part in snapshot_dir.parts):
                raise ValueError('Snapshot directory must be outside data/ and raw/')
            snapshot_dir.mkdir(parents=True,exist_ok=True)
            content = ('\n'.join(page.text)+'\n').encode()
            key = hashlib.sha256(url.encode()).hexdigest()
            replace_outputs(snapshot_dir,{key+'.txt':content,key+'.json':json_bytes(dict(
                audit,textSha256=hashlib.sha256(content).hexdigest()))})
        yield dict(audit,evidenceDate=row.get('evidenceDate',''),items=list(menu_facts(page,dict(row,**audit))))


def http_details(url, response):
    code = response[0]
    if not 300 <= code < 400:
        return f'HTTP {code}', ''
    location = response[3] if len(response) > 3 else ''
    try:
        target = urljoin(url, location) if location else ''
        host = urlsplit(target).hostname or ''
    except ValueError:
        target, host = '', ''
    host = host if DNS_HOST.fullmatch(host) else 'unavailable'
    return f'HTTP {code}; Location host {host}', target


def cdn_robots_status(fetch, url, accept_unavailable, diagnostic):
    parts = urlsplit(url)
    try:
        code, kind, body = fetch.get(f'https://{parts.netloc}/robots.txt')[:3]
        if code in {404, 410}:
            return 'NO_ROBOTS'
        if 400 <= code < 500:
            if accept_unavailable:
                return 'ROBOTS_UNAVAILABLE'
            raise CaptureIssue('ROBOTS_UNAVAILABLE', f'{diagnostic}; CDN robots HTTP {code} requires explicit acceptance')
        if code == 200 and kind not in HTML_TYPES:
            rules = body.decode('utf-8-sig')
            directives = [line.split('#', 1)[0].strip() for line in rules.splitlines()]
            syntax_ok = all(not line or re.fullmatch(r'[a-z][a-z-]*[\t ]*:[\t ]*.*', line, re.I)
                            for line in directives)
            known_directive = any(re.match(r'(user-agent|sitemap)[\t ]*:\s*\S', line, re.I)
                                  for line in directives)
            if syntax_ok and (known_directive or not any(directives)) and not re.search(
                    r'[\x00-\x08\x0b\x0c\x0e-\x1f\x7f]', rules):
                robot = RobotFileParser()
                robot.parse(rules.splitlines())
                if not robots_allows(robot, rules, url):
                    raise CaptureIssue('CDN_ROBOTS_DISALLOWED', f'{diagnostic}; CDN robots.txt disallows the file')
                apply_robot_delay(fetch, robot)
                return 'ALLOWED'
        failure = f'HTTP {code} or malformed rules'
    except CaptureIssue as issue:
        if issue.code != 'FILE_TOO_LARGE':
            raise
        failure = str(issue)
    except (OSError, ValueError, HTTPException) as error:
        failure = type(error).__name__
    raise CaptureIssue('CDN_ROBOTS_BLOCKED', f'{diagnostic}; CDN robots blocked ({failure})')


def follow_file_redirect(fetch, url, response, approvals):
    diagnostic, target = http_details(url, response)
    diagnostic = 'Menu ' + diagnostic
    original, target_parts = urlsplit(url), urlsplit(target)
    host = domain(target)
    location = response[3] if len(response) > 3 else ''
    if (response[0] not in REDIRECTS or not host or target_parts.scheme != 'https'
            or target_parts.username is not None or target_parts.password is not None
            or re.search(r'[\s\\\x00-\x1f\x7f]', location)
            or host == domain(url) or blocked(host) or matches(host, SOCIAL)
            or RESTRICTED_URL.search(unquote(target))
            or not menu_file(url) or original.path.rsplit('/', 1)[-1] != target_parts.path.rsplit('/', 1)[-1]
            or Counter(filter(None, target_parts.query.split('&'))) - Counter(filter(None, original.query.split('&')))):
        raise CaptureIssue('REDIRECT_NOT_ALLOWED', f'{diagnostic}; redirect requires review')
    refuse_resource_page(target)
    accept_unavailable, approval_ref = cdn_approval(host, approvals, diagnostic)
    robots_status = cdn_robots_status(fetch, target, accept_unavailable, diagnostic)
    final_url = target.split('#', 1)[0]
    try:
        final_response = fetch.get(final_url)
    except CaptureIssue as issue:
        raise CaptureIssue(issue.code, f'{diagnostic}; CDN {issue}') from issue
    except (OSError, ValueError, HTTPException) as error:
        raise CaptureIssue('CDN_FETCH_FAILED', f'{diagnostic}; CDN file fetch failed ({type(error).__name__})') from error
    if 300 <= final_response[0] < 400:
        next_status, _ = http_details(final_url, final_response)
        raise CaptureIssue('SECOND_REDIRECT', f'{diagnostic}; CDN {next_status}; second hop blocked')
    metadata = dict(originalUrl=url, finalUrl=final_url,
                    redirectChain=[dict(url=url, status=response[0], locationHost=host)],
                    originRobotsStatus='ALLOWED', cdnRobotsStatus=robots_status,
                    cdnHost=host, cdnApprovalRef=approval_ref)
    return final_response, metadata


def capture_index(target, rid):
    path = target / 'capture.json'
    if not path.exists():
        return dict(restaurantId=rid, captures=[])
    index = json.loads(path.read_text(encoding='utf-8'))
    if not isinstance(index, dict) or index.get('restaurantId') != rid:
        raise ValueError('Capture index restaurantId mismatch')
    if 'captures' not in index:
        # Retain legacy manifest fields and originals while exposing the new index.
        legacy = dict(index)
        legacy['captureId'] = '001'
        legacy['files'] = [dict(name=name, sha256=digest,
                                contentType='', sourceUrl=legacy.get('menuUrl', ''))
                           for name, digest in legacy.get('sha256', {}).items()]
        legacy['folder'] = str(Path(legacy['files'][0]['name']).parent).replace('\\', '/') if legacy['files'] else ''
        for entry in legacy['files']:
            entry['name'] = Path(entry['name']).name
        legacy.setdefault('captureMethod', 'AUTO_FETCH')
        index = dict(restaurantId=rid, captures=[legacy])
    return index


def load_latest_capture(restaurant_id, raw=None):
    """Return the latest manifest (or None); consumers must check extractionAllowed."""
    if not re.fullmatch(r'[RT]\d{5}', restaurant_id):
        raise ValueError('Invalid restaurantId')
    index = capture_index(Path(raw or ROOT / 'raw') / restaurant_id, restaurant_id)
    return index['captures'][-1] if index['captures'] else None


def save_capture(row, raw, assets, method, robots_status, notes):
    """Append new content and atomically publish the index, preserving every old entry."""
    rid = row['restaurantId']
    raw = Path(raw).resolve()
    if raw.is_relative_to((ROOT / 'data').resolve()):
        raise ValueError('Raw directory cannot be inside data/')
    target = raw / rid
    menu = target / 'menu'
    if target.resolve() != target or menu.resolve() != menu:
        raise ValueError('Unsafe raw/menu directory')
    try:
        index = capture_index(target, rid)
        previous = [(int(entry['captureId']), [file['sha256'] for file in entry['files']
                                              if not file.get('derivedFrom')])
                    for entry in index['captures']]
    except (ValueError, LookupError, TypeError, AttributeError) as error:
        raise CaptureIssue('INVALID_CAPTURE_INDEX', f'Invalid capture index: {error}') from error
    retrieved_at = now()
    files = []
    for name, body, metadata in assets:
        original_url = metadata['sourceUrl']
        provenance = dict(originalUrl=original_url, finalUrl=original_url, redirectChain=[],
                          retrievedAt=retrieved_at, originRobotsStatus=robots_status,
                          cdnRobotsStatus='', cdnHost='', cdnApprovalRef='', captureMethod=method)
        provenance.update(metadata)
        files.append(dict(name=name, sha256=hashlib.sha256(body).hexdigest(), **provenance))
    # Compare source content only; timestamps and rasteriser availability are not changes.
    signature = [f['sha256'] for f in files]
    if any(signature == hashes for _, hashes in previous):
        return 'CAPTURED', 'Unchanged content; nothing added'
    menu.mkdir(parents=True, exist_ok=True)
    number = max((number for number, _ in previous), default=0) + 1
    while (menu / f'capture_{number:03d}').exists():
        number += 1
    folder = menu / f'capture_{number:03d}'
    folder.mkdir()
    for name, body, _ in assets:
        with (folder / name).open('xb') as output:
            output.write(body)
    executable = shutil.which('pdftoppm')
    for file in list(files):
        if file['contentType'] != 'application/pdf':
            continue
        if len(files) >= MAX_FILES:
            notes.append('PDF rasterisation skipped: 30 file capture limit; PDF retained.')
            continue
        if not executable:
            notes.append('PDF rasteriser unavailable; PDF retained.')
            continue
        prefix = 'page-' + Path(file['name']).stem
        try:
            result = subprocess.run([executable, '-png', '-r', '120', '-f', '1',
                                     '-l', str(MAX_FILES - len(files)), str(folder / file['name']),
                                     str(folder / prefix)], capture_output=True, timeout=120)
            pages = sorted(folder.glob(prefix + '-*.png'))
            if result.returncode or not pages:
                notes.append('PDF rasterisation failed; PDF retained.')
            for page in pages:
                files.append(dict(file, name=page.name, sha256=hashlib.sha256(page.read_bytes()).hexdigest(),
                                  contentType='image/png',
                                  derivedFrom=file['name']))
        except (OSError, subprocess.SubprocessError):
            notes.append('PDF rasterisation failed; PDF retained.')
    allowed = row['menuKind'] == 'DINE_IN'
    if not allowed:
        notes.append(row['menuKind'] + ': refused for extraction until dine-in evidence is supplied.')
    manifest = dict(restaurantId=rid, captureId=f'{number:03d}',
                    folder=folder.relative_to(target).as_posix(), retrievedAt=retrieved_at,
                    sourceUrl=row['sourceUrl'], menuUrl=row.get('menuUrl', row['sourceUrl']),
                    evidenceDate=row.get('evidenceDate',''), sourceClass=row.get('sourceClass','OFFICIAL'),
                    menuKind=row['menuKind'], robotsStatus=robots_status, captureMethod=method,
                    branchApplicability=row.get('branchApplicability', 'UNCONFIRMED'),
                    files=files, notes=' '.join(notes), extractionAllowed=allowed, toolVersion=VERSION)
    with (folder / 'capture.json').open('x', encoding='utf-8') as output:
        json.dump(manifest, output, ensure_ascii=False, indent=2)
        output.write('\n')
    index['captures'].append(manifest)
    temp = target / 'capture.index.tmp'
    with temp.open('x', encoding='utf-8') as output:
        json.dump(index, output, ensure_ascii=False, indent=2)
        output.write('\n')
    temp.replace(target / 'capture.json')
    return 'CAPTURED', manifest['notes']


def register_local(directory, restaurant_id, source_url, menu_kind, raw=None,
                   branch_applicability='UNCONFIRMED', *, owner_photo=False, evidence_date=''):
    supplied_directory = Path(directory).absolute()
    directory = supplied_directory.resolve()
    if (directory.is_relative_to((ROOT / 'data').resolve())
            or any(p.lower() == 'data' for path in (supplied_directory, directory) for p in path.parts)):
        raise ValueError('Local directory cannot be inside data/')
    if not re.fullmatch(r'[RT]\d{5}', restaurant_id) or not domain(source_url):
        raise ValueError('Invalid restaurantId or source URL')
    if menu_kind not in {'DINE_IN', 'TAKEAWAY', 'DELIVERY', 'UNKNOWN'}:
        raise ValueError('Invalid menu kind')
    if evidence_date:
        observed = date.fromisoformat(evidence_date)
        if observed.isoformat() != evidence_date or observed > date.today():
            raise ValueError('Evidence date must be YYYY-MM-DD and cannot be in the future')
    if owner_photo and (not evidence_date or menu_kind != 'DINE_IN' or branch_applicability != 'OUTLET_CONFIRMED'):
        raise ValueError('Owner photos require a date and confirmed dine-in outlet')
    assets = []
    for path in sorted(directory.iterdir()):
        if not path.is_file() or path.is_symlink():
            raise ValueError(f'Only regular image/PDF files are accepted: {path.name}')
        if path.stat().st_size > MAX_BYTES:
            raise ValueError('Local file exceeds size limit')
        body = path.read_bytes()
        content_type, ext = media_type(body)
        if (not ext or path.suffix.lower() not in {'.jpg', '.jpeg', '.png', '.pdf'}
                or (owner_photo and ext == 'pdf')):
            raise ValueError(f'Unknown file type: {path.name}')
        assets.append((f'{len(assets)+1:02d}.{ext}', body,
                       dict(contentType=content_type, sourceUrl=source_url)))
    if not assets or len(assets) > MAX_FILES:
        raise ValueError('Register between 1 and 30 files')
    row = dict(restaurantId=restaurant_id, sourceUrl=source_url, menuKind=menu_kind,
               branchApplicability=branch_applicability, evidenceDate=evidence_date,
               sourceClass='IN_PERSON' if owner_photo else 'OFFICIAL')
    method = 'OWNER_PHOTO' if owner_photo else 'MANUAL_BROWSER_SAVE'
    notes = ['Owner photographed the confirmed outlet menu; no network access.'] if owner_photo else [
        'Owner browser save; no automated access; robots check not required.']
    return save_capture(row, raw or ROOT / 'raw', assets, method, 'NOT_REQUIRED_'+method, notes)


def access_control(body):
    html = body.decode('utf-8', errors='replace')
    page = VisibleText()
    page.feed(html)
    return page.password or ACCESS_CONTROL.search(MenuPage(html).visible_text)


def check_public_html(status,mime,body,allow_aux_login_forms=False, *, sniff_html=False):
    if status != 200:
        rule = 'HTTP_STATUS'
        match = f'HTTP {status}'
    elif mime not in HTML_TYPES and not sniff_html:
        rule, match = 'CONTENT_TYPE', 'expected HTML'
    else:
        html = body.decode('utf-8',errors='replace')
        if allow_aux_login_forms:
            from menu_page_guard import inspect_auxiliary
            rule,match,ignored = inspect_auxiliary(html)
            if not rule:
                return ' | '.join(f'AUX_LOGIN_FORM_IGNORED {selector}' for selector in ignored)
        else:
            password = VisibleText()
            password.feed(html)
            text_match = ACCESS_CONTROL.search(MenuPage(html).visible_text)
            if password.password:
                rule,match = 'PASSWORD_INPUT','input[type=password]'
            elif text_match:
                rule,match = 'ACCESS_GATE_TEXT',text_match[0]
            else:
                return ''
    code = 'ACCESS_CONTROL' if rule not in {'HTTP_STATUS','CONTENT_TYPE'} else 'PAGE_BLOCKED'
    raise CaptureIssue(code,f'contentType={mime or "UNKNOWN"} rule={rule} matched={match}')


def needs_browser(page, visible, assets):
    return len(visible) < 80 and len(assets) < 2 and (
        page.script_count >= 3 or re.search(r'enable javascript|requires javascript', visible, re.I)
        or (page.scripts and not assets))


def capture_file(row, raw, fetch, response, redirect_eligible, approvals, allow_unknown, notes,
                 selected=False, reference_host=''):
    url = row['menuUrl']
    original_response = response
    metadata = dict(sourceUrl=url)
    redirected = 300 <= response[0] < 400 and redirect_eligible
    if redirected:
        response, provenance = follow_file_redirect(fetch, url, response, approvals)
        metadata.update(provenance)
    elif reference_host:
        metadata.update(cdnHost=reference_host, cdnRobotsStatus='ALLOWED')
    code, kind, body = response[:3]
    diagnostic, _ = http_details(metadata.get('finalUrl', url), response)
    if redirected:
        origin_status, _ = http_details(url, original_response)
        diagnostic = f'{origin_status}; CDN {diagnostic}'
    actual_type, ext = media_type(body)
    if code in {401, 403} or (kind in HTML_TYPES or body.lstrip().startswith(b'<')) and access_control(body):
        legacy = f'Login or access control detected ({diagnostic})'
        try:
            check_public_html(code,kind,body,sniff_html=body.lstrip().startswith(b'<'))
        except CaptureIssue as issue:
            raise legacy_access_diagnostic(issue,legacy) from issue
    if code != 200:
        if 300 <= code < 400:
            reason_code = 'REDIRECT_NOT_ALLOWED'
        else:
            reason_code = f'HTTP_{code}'
        raise CaptureIssue(reason_code, f'Menu {diagnostic}; file not collected',
                           status='NEEDS_HUMAN' if selected and not redirected and not 300 <= code < 400 else 'BLOCKED')
    if not ext or kind != actual_type or len(body) > MAX_BYTES or (redirected and
            Path(urlsplit(url).path).suffix.lower().removeprefix('.').replace('jpeg', 'jpg') != ext):
        message = ('Selected link did not return a supported menu file' if selected
                   else 'Direct menu file URL returned HTML; no page assets collected' if kind in HTML_TYPES
                   else f'Unsupported or invalid content type {kind}')
        raise CaptureIssue('UNSUPPORTED_FILE', f'{message} ({diagnostic})',
                           status='BLOCKED' if redirected else 'NEEDS_HUMAN')
    if ext != 'pdf' and (selected or redirected) and not usable_image(body):
        raise CaptureIssue('INVALID_IMAGE', f'Menu image is too small or invalid ({diagnostic})',
                           status='BLOCKED' if redirected else 'NEEDS_HUMAN')
    if row['menuKind'] == 'UNKNOWN' and not allow_unknown:
        message = ('Selected branch file requires menu-kind review; use --allow-unknown for diagnostic capture'
                   if selected else 'Menu kind is not permitted')
        raise CaptureIssue('MENU_KIND_REVIEW', message, status='SKIPPED')
    metadata['contentType'] = kind
    return save_capture(row, raw, [(f'01.{ext}', body, metadata)], 'AUTO_FETCH',
                        metadata.get('cdnRobotsStatus', 'ALLOWED'), notes)


def legacy_access_diagnostic(issue,legacy_message):
    detailed = CaptureIssue('ACCESS_CONTROL',f'{legacy_message}; {issue}')
    detailed.legacy_message = legacy_message
    return detailed


def capture(row, raw, allow_unknown=False, fetch=None, link_text=None, cdn_approvals=()):
    try:
        return capture_row(row, raw, allow_unknown, fetch or Client(), link_text, cdn_approvals)
    except CaptureIssue as issue:
        return issue.status, getattr(issue,'legacy_message',str(issue))
    except (OSError, ValueError, HTTPException, subprocess.SubprocessError) as error:
        return 'NEEDS_HUMAN', str(error)


def capture_row(row, raw, allow_unknown, fetch, link_text, approvals, asset_failure=None):
    row_notes = row.get('notes') or ''
    if (row.get('automationStatus') == 'AUTOMATION_PROHIBITED'
            or re.search(r'AUTOMATION_PROHIBITED', row_notes, re.I)):
        raise CaptureIssue('AUTOMATION_PROHIBITED', 'Terms evidence: AUTOMATION_PROHIBITED',
                           status='SKIPPED', action='NONE_PROHIBITED')
    selectable = (row.get('automationStatus') == 'NEEDS_HUMAN'
                  and row_notes.startswith(MULTI_VENUE))
    if row.get('automationStatus') != 'AUTO_OK' and not selectable:
        raise CaptureIssue('SOURCE_NOT_APPROVED', 'Source is not AUTO_OK', status='SKIPPED')
    if row.get('menuKind') not in {'DINE_IN', 'UNKNOWN'}:
        raise CaptureIssue('MENU_KIND_REVIEW', 'Menu kind is not permitted', status='SKIPPED')
    rid, source, url = (row.get(field) or '' for field in ('restaurantId', 'sourceUrl', 'menuUrl'))
    if not re.fullmatch(r'[RT]\d{5}', rid):
        raise CaptureIssue('INVALID_RESTAURANT_ID', 'Invalid restaurantId')
    source_host, host = domain(source), domain(url)
    if (not host or host != source_host or blocked(host) or matches(host, SOCIAL)
            or urlsplit(source).scheme != urlsplit(url).scheme
            or urlsplit(source).netloc != urlsplit(url).netloc):
        raise CaptureIssue('UNAPPROVED_ORIGIN', 'Menu URL must use the reviewed official origin')
    if RESTRICTED_URL.search(unquote(url)):
        raise CaptureIssue('ACCESS_CONTROL', 'URL indicates login or delivery')
    raw = Path(raw).resolve()
    if raw.is_relative_to((ROOT / 'data').resolve()):
        raise CaptureIssue('UNSAFE_OUTPUT', 'Raw directory cannot be inside data/')
    target = (raw / rid).resolve()
    if not target.is_relative_to(raw):
        raise CaptureIssue('UNSAFE_OUTPUT', 'Unsafe raw path')
    robots = {}
    response = checked_get(fetch, url, robots)
    code, content_type, body = response[:3]
    direct_hint = row.get('hintType') == 'MENU_PDF' and not selectable
    if code != 200 or content_type not in HTML_TYPES or direct_hint or menu_file(url):
        return capture_file(row, raw, fetch, response, direct_hint, approvals, allow_unknown,
                            [f'Selected direct menu file URL: {url}'])

    notes, assets = [], []
    html = body.decode('utf-8', errors='replace')
    page = VisibleText()
    page.feed(html)
    visible = '\n'.join(page.text)
    try:
        check_public_html(code,content_type,body)
    except CaptureIssue as issue:
        raise legacy_access_diagnostic(issue,'Login or access control detected') from issue
    links = MenuLinks(html)
    risky = (row.get('branchApplicability', 'UNCONFIRMED') == 'UNCONFIRMED'
             or links.multiple_menus or selectable)
    if not link_text and risky:
        raise CaptureIssue('LINK_SELECTION_REQUIRED', MULTI_VENUE, status='NEEDS_HUMAN')
    if link_text:
        selected = links.select(link_text)
        if not selected and needs_browser(page, visible, links.files):
            raise CaptureIssue('JAVASCRIPT_REQUIRED', 'Menu label unavailable in static HTML; JavaScript rendering required',
                               status='NEEDS_BROWSER', action='OWNER_BROWSER_SAVE')
        if len(selected) != 1:
            raise CaptureIssue('LINK_LABEL_MISSING_OR_AMBIGUOUS', MULTI_VENUE + ': exact label missing or ambiguous',
                               status='NEEDS_HUMAN', action='OWNER_BROWSER_SAVE')
        selected_url = urljoin(url, selected[0]['url']).split('#', 1)[0]
        selected_host = domain(selected_url)
        if not selected_host or blocked(selected_host) or matches(selected_host, SOCIAL):
            raise CaptureIssue('INVALID_LINK_URL', 'Selected file URL is invalid or blocked')
        if RESTRICTED_URL.search(unquote(selected_url)):
            raise CaptureIssue('ACCESS_CONTROL', 'Selected URL indicates login or delivery')
        same_origin = urlsplit(selected_url)[:2] == urlsplit(url)[:2]
        try:
            response = checked_get(fetch, selected_url, robots)
        except CaptureIssue as issue:
            if not same_origin:
                issue.status = 'NEEDS_HUMAN'
            raise
        selected_row = dict(row, menuUrl=selected_url)
        if risky:
            selected_row.update(menuKind='UNKNOWN', branchApplicability='UNCONFIRMED')
        notes.append(f'Selected link text: {link_text}; URL: {selected_url}; menu page: {url}')
        reference_host = '' if selected_host == host else selected_host
        if reference_host:
            notes.append(f'Page-referenced file host (cdnHost): {reference_host}')
        return capture_file(selected_row, raw, fetch, response, same_origin and selected[0]['anchor'],
                            approvals, allow_unknown, notes, selected=True, reference_host=reference_host)
    if row['menuKind'] == 'UNKNOWN' and not allow_unknown:
        raise CaptureIssue('MENU_KIND_REVIEW', 'Menu kind is not permitted', status='SKIPPED')

    seen = set()
    for reference in page.assets:
        asset_url = urljoin(url, reference).split('#', 1)[0]
        asset_host = domain(asset_url)
        if not asset_host or blocked(asset_host) or matches(asset_host, SOCIAL) or asset_url in seen:
            continue
        # Only exact file references parsed from this reviewed menu page qualify.
        seen.add(asset_url)
        try:
            if RESTRICTED_URL.search(unquote(asset_url)):
                raise CaptureIssue('ACCESS_CONTROL', 'Asset URL indicates login or delivery')
            response = checked_get(fetch, asset_url, robots)
            status, kind, data = response[:3]
            actual_type, ext = media_type(data)
            if status != 200:
                diagnostic, _ = http_details(asset_url, response)
                reason = 'REDIRECT_NOT_ALLOWED' if 300 <= status < 400 else f'HTTP_{status}'
                raise CaptureIssue(reason, diagnostic)
            if not ext or kind != actual_type:
                if kind in HTML_TYPES and access_control(data):
                    check_public_html(status,kind,data)
                raise CaptureIssue('UNSUPPORTED_FILE', 'Invalid/unsupported asset (HTTP 200)')
            if ext != 'pdf' and not usable_image(data):
                raise CaptureIssue('INVALID_IMAGE', 'Asset image is too small or invalid (HTTP 200)')
        except (OSError, ValueError, HTTPException) as error:
            notes.append(f'Skipped {asset_url}: {error}')
            if asset_failure:
                issue = error if isinstance(error, CaptureIssue) else CaptureIssue('FETCH_FAILED', str(error))
                asset_failure(asset_url, issue)
            continue
        metadata = dict(contentType=actual_type, sourceUrl=asset_url)
        if asset_host != host:
            metadata.update(cdnHost=asset_host, cdnRobotsStatus='ALLOWED')
            notes.append(f'Page-referenced file host (cdnHost): {asset_host}')
        assets.append((f'{len(assets)+1:02d}.{ext}', data, metadata))
        if len(assets) == MAX_FILES - 2:
            notes.append('30 file capture limit reached (including HTML and text).')
            break
    if needs_browser(page, visible, assets):
        raise CaptureIssue('JAVASCRIPT_REQUIRED', 'Little visible text, few usable assets; JavaScript rendering required',
                           status='NEEDS_BROWSER', action='OWNER_BROWSER_SAVE')
    assets += [('source.html', body, dict(contentType=content_type, sourceUrl=url)),
               ('source.txt', visible.encode('utf-8'), dict(contentType='text/plain', sourceUrl=url))]
    return save_capture(row, raw, assets, 'AUTO_FETCH', 'ALLOWED', notes)


def run(log=None, raw=None, allow_unknown=False, fetch=None, ids=None, menu_url=None,
        link_text=None, work_dir=None, approved_cdn_hosts=None):
    work_dir = Path(work_dir or (Path(log).parent if log else WORK)).resolve()
    log = Path(log or work_dir / 'source_log.csv').resolve()
    raw = Path(raw or ROOT / 'raw')
    data_dir = (ROOT / 'data').resolve()
    queue_path = work_dir / 'fallback_queue.csv'
    if any(path.is_relative_to(data_dir) for path in (log, raw.resolve(), work_dir, queue_path.resolve())):
        raise ValueError('Source log, raw and fallback queue must be outside data/')
    if queue_path.resolve() == log:
        raise ValueError('Source log and fallback queue must use different files')
    with Path(log).open(newline='', encoding='utf-8-sig') as stream:
        reader = csv.DictReader(stream)
        fields = reader.fieldnames
        if not fields or 'menuUrl' not in fields:
            raise ValueError('Invalid source log header')
        records = list(reader)
    for field in ('captureStatus', 'automationStatus', 'notes'):
        if field not in fields:
            fields.append(field)
    fetch = fetch or Client()
    ids = {rid for token in ids or [] for rid in token.split(',')}
    if any(not re.fullmatch(r'[RT]\d{5}', rid) for rid in ids):
        raise ValueError('Invalid --ids restaurantId')
    approvals = load_cdn_approvals(approved_cdn_hosts)
    queued = {(row.get('restaurantId', ''), row.get('sourceUrl', ''), row.get('reasonCode', ''))
              for row in rows(queue_path)}

    def queue_failure(rid, url, issue):
        key = rid or '', url or '', issue.code
        if key in queued:
            return
        work_dir.mkdir(parents=True, exist_ok=True)
        new_file = not queue_path.exists() or queue_path.stat().st_size == 0
        with queue_path.open('a', newline='', encoding='utf-8') as output:
            writer = csv.writer(output)
            if new_file:
                writer.writerow(QUEUE_FIELDS)
            writer.writerow((*key, issue.action, now()))
        queued.add(key)

    selected = []
    for row in records:
        if (ids and row.get('restaurantId') not in ids) or (menu_url and row.get('menuUrl') != menu_url):
            continue
        selected.append(row)
        rid, source = row.get('restaurantId'), row.get('sourceUrl')
        asset_issues = []
        try:
            status, reason = capture_row(row, raw, allow_unknown, fetch, link_text, approvals,
                                         lambda url, issue: asset_issues.append((url, issue)))
        except (OSError, ValueError, HTTPException, subprocess.SubprocessError) as error:
            issue = error if isinstance(error, CaptureIssue) else CaptureIssue(
                'CAPTURE_FAILED', str(error), status='NEEDS_HUMAN')
            status, reason = issue.status, str(issue)
            if (issue.code == 'SOURCE_NOT_APPROVED' and (row.get('captureStatus') or '').startswith(
                    ('NEEDS_HUMAN:', 'NEEDS_BROWSER:'))):
                # Preserve the previous outcome when capture itself marked the source for review.
                continue
            queue_failure(rid, source, issue)
        for asset_url, issue in asset_issues:
            queue_failure(rid, asset_url, issue)
        if status in {'NEEDS_BROWSER', 'NEEDS_HUMAN'}:
            row['automationStatus'] = status
            row['notes'] = reason
        if reason.startswith(MULTI_VENUE):
            row.update(menuKind='UNKNOWN', branchApplicability='UNCONFIRMED')
        row['captureStatus'] = status + (': ' + reason if reason else '')
        # Persist progress after each outlet so an interruption can resume.
        temp = Path(log).with_suffix('.capture.tmp')
        with temp.open('w', newline='', encoding='utf-8') as output:
            writer = csv.DictWriter(output, fields, extrasaction='ignore')
            writer.writeheader()
            writer.writerows(records)
        temp.replace(log)
    return selected


def scoped_facts(args):
    output = args.facts_output.resolve()
    if not output.is_relative_to((WORK/'wave1/v1_staging/r2').resolve()) or not output.parent.is_dir():
        raise ValueError('Scoped facts output must be in an existing R2 staging directory')
    audit_path = output.with_suffix('.audit.json')
    if output.exists() or audit_path.exists():
        raise ValueError('Scoped facts output or audit already exists')
    renderer = None
    if args.render:
        from render_menu_browser import render
        renderer = render
    session = PageSession(load_approvals(args.approved_hosts),path_scopes(args.path_scope),
                          allow_aux_login_forms=args.allow_aux_login_forms,renderer=renderer)
    audit = dict(restaurantId=args.restaurant_id,sourceUrl=args.menu_url)
    try:
        captured = session.read(args.restaurant_id,args.menu_url,args.link_text or '')
        page = captured['page']
        audit.update({key:value for key,value in captured.items() if key!='page'})
        # The scoped route prepares review-only observations. A later reviewed bundle binds the facts.
        meta = dict(audit,menuKind=args.menu_kind or 'UNKNOWN',evidenceDate=args.evidence_date or '',
                    branchApplicability=args.branch_applicability)
        items = [dict(restaurantId=args.restaurant_id,sourceUrl=meta['sourceUrl'],
                      capturedAt=meta['capturedAt'],contentSha256=meta['contentSha256'],
                      renderMethod=meta.get('renderMethod',''),**row) for row in menu_facts(page,meta)]
        audit.update(status='EXTRACTED' if items else 'NO_EXTRACTABLE_PRICES',
                     rowCount=len(items))
        if items:
            save(output,list(items[0]),items)
    except (ValueError,OSError) as issue:
        audit.update(status='BLOCKED',rule=getattr(issue,'code','CAPTURE_FAILED'),diagnostic=str(issue))
        raise
    finally:
        audit.update(session.render_audit)
        robots_status = session.robots_status(audit['sourceUrl'])
        if robots_status:
            audit.setdefault('robotsStatus', robots_status)
        with audit_path.open('xb') as stream:
            stream.write(json_bytes(audit))
        print(json.dumps(audit))


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--work-dir', type=Path, default=WORK)
    parser.add_argument('--source-log', type=Path)
    parser.add_argument('--approved-cdn-hosts', type=Path)
    parser.add_argument('--ids', nargs='+')
    parser.add_argument('--menu-url')
    parser.add_argument('--link-text')
    parser.add_argument('--raw', type=Path, default=ROOT / 'raw')
    parser.add_argument('--allow-unknown', action='store_true')
    parser.add_argument('--register-local', type=Path)
    parser.add_argument('--restaurant-id')
    parser.add_argument('--source-url')
    parser.add_argument('--menu-kind', choices=('DINE_IN', 'TAKEAWAY', 'DELIVERY', 'UNKNOWN'))
    parser.add_argument('--branch-applicability', default='UNCONFIRMED')
    parser.add_argument('--owner-photo', action='store_true')
    parser.add_argument('--evidence-date')
    parser.add_argument('--allow-aux-login-forms', action='store_true')
    parser.add_argument('--render', action='store_true')
    parser.add_argument('--approved-hosts', type=Path, action='append')
    parser.add_argument('--path-scope', type=Path)
    parser.add_argument('--facts-output', type=Path)
    args = parser.parse_args(argv)
    try:
        if any((args.facts_output,args.render,args.allow_aux_login_forms,args.approved_hosts,args.path_scope)):
            if not all((args.facts_output,args.approved_hosts,args.path_scope,args.restaurant_id,args.menu_url)):
                parser.error('Scoped facts require --facts-output --approved-hosts --path-scope --restaurant-id --menu-url')
            if args.register_local or args.link_text and not args.render:
                parser.error('Render link selection requires --render and cannot be combined with local capture')
            scoped_facts(args)
        elif args.register_local:
            if not all((args.restaurant_id, args.source_url, args.menu_kind)):
                parser.error('--register-local requires --restaurant-id, --source-url and --menu-kind')
            print(*register_local(args.register_local, args.restaurant_id, args.source_url,
                                  args.menu_kind, args.raw, args.branch_applicability,
                                  owner_photo=args.owner_photo, evidence_date=args.evidence_date or ''))
        else:
            if args.owner_photo or args.evidence_date:
                parser.error('--owner-photo and --evidence-date require --register-local')
            for row in run(args.source_log, args.raw, args.allow_unknown, ids=args.ids,
                           menu_url=args.menu_url, link_text=args.link_text, work_dir=args.work_dir,
                           approved_cdn_hosts=args.approved_cdn_hosts):
                print(row['restaurantId'], row.get('captureStatus', ''))
    except (OSError, ValueError, csv.Error) as error:
        parser.exit(1, f'Capture failed: {error}\n')


if __name__ == '__main__':
    main()
