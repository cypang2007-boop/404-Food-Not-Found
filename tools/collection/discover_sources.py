"""Discover menu links on reviewed official hosts. No media is written."""
import argparse
from collections import Counter
from html.parser import HTMLParser
from pathlib import Path
import re
import time
from urllib.error import HTTPError
from urllib.parse import urljoin, urlsplit
from urllib.request import HTTPRedirectHandler, Request, build_opener
from urllib.robotparser import RobotFileParser

from automation_common import (ROOT, WORK, SOCIAL, MULTI_VENUE, MenuLinks, menu_file,
                               blocked, completed, domain, header, matches,
                               norm, now, restaurants, rows, save, select, selection_args)

UA = 'FOP-404NotFound-student-project'
MENU = re.compile(r'\b(?:menus?|food|dine[- _]?in)\b|\.pdf\b', re.I)


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


class Fetch:
    """Use one request clock for robots and pages, and never follow redirects."""
    def __init__(self):
        self.opener = build_opener(NoRedirect())
        self.last = None
        self.interval = 2

    def __call__(self, url):
        if self.last is not None:
            time.sleep(max(0, self.interval - (time.monotonic() - self.last)))
        self.last = time.monotonic()
        try:
            with self.opener.open(Request(url, headers={'User-Agent': UA}), timeout=15) as response:
                content_type = response.headers.get_content_type()
                if content_type == 'application/pdf':
                    return response.status, content_type, ''
                data = response.read(2_000_001)
                if len(data) > 2_000_000:
                    raise ValueError('response exceeds 2 MB inspection limit')
                return response.status, content_type, data.decode(
                    response.headers.get_content_charset() or 'utf-8', errors='replace')
        except HTTPError as error:
            return error.code, '', ''


class Page(HTMLParser):
    def __init__(self, source):
        super().__init__()
        self.links, self.text, self.anchor = [], [], None
        self.suppressed, self.scripts = False, False
        self.feed(source)

    def handle_starttag(self, tag, attrs):
        if tag in ('script', 'style'):
            self.suppressed = True
            self.scripts |= tag == 'script'
        if tag == 'a':
            self.anchor = [dict(attrs).get('href') or '', '']

    def handle_endtag(self, tag):
        if tag in ('script', 'style'):
            self.suppressed = False
        if tag == 'a' and self.anchor is not None:
            self.links.append(self.anchor)
            self.anchor = None

    def handle_data(self, data):
        if not self.suppressed:
            self.text.append(data.strip())
            if self.anchor is not None:
                self.anchor[1] += ' ' + data


def robots_allows(robot, rules, url):
    # Scope rules to our product token; other bots' blocks do not apply to us.
    groups = []
    agents, disallows, has_rules = [], [], False
    for line in rules.splitlines():
        content = line.partition('#')[0].strip()
        if not content:
            # Comment-only lines do not split consecutive User-agent headers.
            if not line.strip() and agents:
                groups.append((agents, disallows))
                agents, disallows, has_rules = [], [], False
            continue
        key, separator, value = content.partition(':')
        if not separator:
            continue
        key, value = key.strip().lower(), value.strip()
        if key == 'user-agent':
            if has_rules:
                groups.append((agents, disallows))
                agents, disallows, has_rules = [], [], False
            agents.append(value.lower())
        elif agents:
            has_rules = True
            if key == 'disallow' and value:
                disallows.append(value)
    if agents:
        groups.append((agents, disallows))

    applicable = [paths for agents, paths in groups
                  if any(agent and agent != '*' and agent in UA.lower() for agent in agents)]
    if not applicable:
        applicable = [paths for agents, paths in groups if '*' in agents]

    # The standard-library parser does not support wildcard or end-anchor rules.
    # Any applicable Disallow wins, even if an Allow also matches.
    target = urlsplit(url)
    path = target.path or '/'
    if target.query:
        path += '?' + target.query
    for disallows in applicable:
        for value in disallows:
            end = value.endswith('$')
            pattern = re.escape(value.removesuffix('$')).replace(r'\*', '.*')
            if re.match(pattern + ('$' if end else ''), path):
                return False
    # RobotFileParser is used by callers for timing, not path permission.
    return True


def menu_kind(text):
    if re.search(r'delivery|grabfood|foodpanda|shopeefood', text, re.I):
        return 'DELIVERY'
    if re.search(r'take[- _]?away|takeout|pick[- _]?up', text, re.I):
        return 'TAKEAWAY'
    return 'DINE_IN' if re.search(r'dine[- _]?in', text, re.I) else 'UNKNOWN'


def terms_reason(evidence):
    """Validate the owner's dated review, not the legal meaning of remote terms."""
    if re.search(r'AUTOMATION_PROHIBITED', evidence, re.I):
        return 'Terms evidence: AUTOMATION_PROHIBITED; stop automated access'
    if re.search(r'REPLACE|TODO|TBD', evidence, re.I):
        return 'Terms evidence contains placeholder text'
    if not (re.search(r'https?://[^\s,]+', evidence, re.I)
            or 'no terms page found' in evidence):
        return 'Terms evidence requires an http(s) URL or exact phrase "no terms page found"'
    if not re.search(r'\b\d{4}-\d{2}-\d{2}\b', evidence):
        return 'Terms evidence requires a YYYY-MM-DD date'
    return ''


def inspect(outlet, url, source_kind, approval, fetch, hint_type=''):
    rid, host = outlet['restaurantId'], domain(url)
    result = dict(zip(header('source_log'), [rid, url, source_kind, '', 'UNKNOWN', 'UNCHECKED',
                                             'NEEDS_HUMAN', 'UNCONFIRMED', now(), '']))
    if matches(host, SOCIAL):
        result.update(sourceKind='OFFICIAL_SOCIAL', notes='Social URL hint only')
        return result
    if not host or blocked(host):
        result.update(automationStatus='BLOCKED', notes='Invalid or blocked domain')
        return result
    if not approval:
        result['notes'] = 'Official domain and terms need review before fetching'
        return result

    parsed = urlsplit(url)
    origin = f'{parsed.scheme}://{parsed.netloc}'
    try:
        code, _, rules = fetch(origin + '/robots.txt')
        if code in (404, 410):
            result.update(robotsStatus='NO_ROBOTS', notes='No robots rules to confirm permission')
            return result
        if code != 200 or re.match(r'\s*<', rules):
            result.update(automationStatus='BLOCKED', notes=f'Robots rules unavailable (HTTP {code})')
            return result
        robot = RobotFileParser()
        robot.parse(rules.splitlines())
        if not robots_allows(robot, rules, url):
            result.update(robotsStatus='DISALLOWED', automationStatus='BLOCKED',
                          notes='robots.txt disallows this path')
            return result
        result['robotsStatus'] = 'ALLOWED'
        if hasattr(fetch, 'interval'):
            rate = robot.request_rate(UA)
            fetch.interval = max(2, robot.crawl_delay(UA) or 0,
                                 rate.seconds / rate.requests if rate and rate.requests else 0)
        code, content_type, html = fetch(url)
        if code != 200:
            result.update(automationStatus='BLOCKED', notes=f'Page HTTP {code}. Redirects require review.')
            return result
        if content_type in {'application/pdf', 'image/jpeg', 'image/png'}:
            result.update(menuUrl=url, menuKind=menu_kind(url), automationStatus='AUTO_OK',
                          notes=f'Selected direct menu file URL: {url}. Menu type and branch require evidence.')
            return result
        if hint_type == 'MENU_PDF' or menu_file(url):
            result['notes'] = 'Direct menu file hint returned non-file content'
            return result
        page = Page(html)
        visible = ' '.join(filter(None, page.text))
        if re.search(r'captcha|verify (?:that )?you are human|access denied|sign in to continue|log in to continue', visible, re.I):
            result.update(automationStatus='BLOCKED', notes='Login, CAPTCHA or access control')
            return result
        if (page.scripts and len(visible) < 80 and not page.links
                or re.search(r'enable javascript|requires javascript', visible, re.I)):
            result.update(automationStatus='NEEDS_BROWSER', notes='JavaScript required')
            return result
        candidates = []
        if hint_type == 'MENU_PAGE' or re.search(r'/menus?(?:[./_-]|$)', parsed.path, re.I):
            candidates.append((url, menu_kind(url + ' ' + visible[:250])))
        for href, label in page.links:
            if not href or not MENU.search(href + ' ' + label):
                continue
            target = urljoin(url, href).split('#', 1)[0]
            target_origin = urlsplit(target)
            if (domain(target) == host and target_origin.scheme == parsed.scheme
                    and target_origin.netloc == parsed.netloc and robots_allows(robot, rules, target)):
                candidates.append((target, menu_kind(href + ' ' + label)))
        if candidates:
            best = min(candidates, key=lambda item: ('DINE_IN', 'UNKNOWN', 'TAKEAWAY', 'DELIVERY').index(item[1]))
            result.update(menuUrl=best[0], menuKind=best[1], automationStatus='AUTO_OK')
        address = norm(outlet['address'])
        identity = len(address) >= 12 and address in norm(visible)
        result['notes'] = ('Outlet address found. Menu applicability, prices and charges unconfirmed.'
                           if identity else 'Outlet address unconfirmed.')
        if identity and not outlet['brand'] and result['menuUrl'] == url:
            result['branchApplicability'] = 'OUTLET_CONFIRMED'
        if not candidates:
            result['notes'] += ' No permitted menu link found.'
        links = MenuLinks(html)
        if links.multiple_menus or (result['menuUrl'] == url
                                   and result['branchApplicability'] == 'UNCONFIRMED'):
            result.update(menuUrl=url, menuKind='UNKNOWN', branchApplicability='UNCONFIRMED',
                          automationStatus='NEEDS_HUMAN', notes=MULTI_VENUE)
    except (OSError, ValueError, LookupError) as error:
        result['notes'] = f'Fetch or parse failed: {error}'
    return result


def discover(args, work=None, fetch=None):
    work = Path(work or getattr(args, 'work_dir', None) or WORK).resolve()
    if work.is_relative_to((ROOT / 'data').resolve()):
        raise ValueError('Work directory must be outside data/')
    records = restaurants(args.restaurants)
    tasks = select(args, records)
    selected = list(dict.fromkeys(row['restaurantId'] for row, *_ in tasks))
    if args.limit is not None:
        selected = selected[:args.limit]
    hints = rows(args.search_hints or work / 'search_hints_checked.csv')
    contacts = rows(args.osm_contacts)
    approvals = {}
    for row in rows(args.approved_hosts):
        key = (row.get('restaurantId', ''), (row.get('hostname') or '').strip().lower())
        reason = (terms_reason(row.get('termsEvidence') or '') if (row.get('officialEvidence') or '').strip()
                  else 'Official domain evidence is missing')
        # A failing duplicate approval must not be hidden by a later valid row.
        approvals[key] = approvals.get(key) or reason
    path = work / 'source_log.csv'
    output = rows(path)
    fields = header('source_log')
    for existing in output:
        for field in existing:
            if field not in fields:
                fields.append(field)
        if existing['restaurantId'] in selected:
            host = domain(existing['sourceUrl'])
            reason = approvals.get((existing['restaurantId'], host),
                                   'Official domain and terms need review before fetching')
            if reason and host and not (blocked(host) or matches(host, SOCIAL)):
                existing.update(automationStatus='NEEDS_HUMAN', notes=reason)
    prior = {(row['restaurantId'], row['sourceUrl']) for row in output}
    fetch = fetch or Fetch()
    for rid in selected:
        if completed(work, rid):
            continue
        outlet = records[rid]
        candidates = {}
        if outlet['website']:
            candidates[outlet['website']] = ('OSM_WEBSITE', '')
        for row in contacts:
            if row.get('restaurantId') == rid and row.get('website'):
                candidates[row['website']] = ('OSM_WEBSITE', '')
        for hint in hints:
            if hint['restaurantId'] != rid:
                continue
            url = hint['url']
            if hint['hintType'] == 'SOCIAL':
                candidates[url] = ('OFFICIAL_SOCIAL', 'SOCIAL')
            elif hint['confidence'] in {'HIGH', 'MEDIUM'} and hint['evidence']:
                candidates[url] = ('BRAND_OFFICIAL' if outlet['brand'] else 'OUTLET_WEBSITE',
                                   hint['hintType'])
            else:
                candidates.setdefault(url, ('OTHER', 'UNVERIFIED'))
        if candidates:
            output = [row for row in output if row['restaurantId'] != rid or row['sourceUrl']]
        elif (rid, '') not in prior:
            output.append(dict(zip(header('source_log'), [rid, '', 'OTHER', '', 'UNKNOWN', 'UNCHECKED',
                'NO_SOURCE', 'UNCONFIRMED', now(), 'No stored website or checked hint'])))
        for url, (kind, hint_type) in candidates.items():
            reason = approvals.get((rid, domain(url)), 'Official domain and terms need review before fetching')
            existing = next((r for r in output if r['restaurantId'] == rid and r['sourceUrl'] == url), None)
            if existing is not None:
                if reason and not (blocked(domain(url)) or matches(domain(url), SOCIAL)):
                    existing.update(automationStatus='NEEDS_HUMAN', notes=reason)
                    continue
                retry_terms = (existing['automationStatus'] == 'NEEDS_HUMAN'
                               and existing.get('notes', '').startswith(('Terms evidence', 'Official domain')))
                if not retry_terms:
                    continue
            approved = not reason and hint_type != 'UNVERIFIED'
            result = inspect(outlet, url, kind, approved, fetch, hint_type)
            if reason and result['automationStatus'] == 'NEEDS_HUMAN':
                result['notes'] = reason
            if existing is None:
                output.append(result)
            else:
                existing.update(result)
        save(path, fields, output)
    save(path, fields, output)
    return Counter(row['automationStatus'] for row in output if row['restaurantId'] in selected)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    selection_args(parser)
    parser.add_argument('--work-dir', type=Path, default=WORK)
    parser.add_argument('--search-hints', type=Path)
    parser.add_argument('--osm-contacts', type=Path)
    parser.add_argument('--approved-hosts', type=Path)
    for status, count in sorted(discover(parser.parse_args(argv)).items()):
        print(f'{status}: {count}')


if __name__ == '__main__':
    main()
