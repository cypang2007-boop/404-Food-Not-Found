"""Discover menu links on reviewed official hosts. No media is written."""
import argparse
from collections import Counter
from pathlib import Path
import re
import time
from urllib.error import HTTPError
from urllib.parse import parse_qsl, unquote, urljoin, urlsplit
from urllib.request import HTTPRedirectHandler, Request, build_opener
from urllib.robotparser import RobotFileParser

from automation_common import (ACCESS_CONTROL, ROOT, WORK, SOCIAL, MULTI_VENUE,
                               MenuLinks, MenuPage, menu_file,
                               blocked, completed, domain, header, matches,
                               norm, now, restaurants, rows, save, select, selection_args)

UA = 'FOP-404NotFound-student-project'
MENU = re.compile(r'\b(?:menus?|food|dine[- _]?in)\b|\.pdf\b', re.I)
REVIEW_BLOCKED = ('mcdonalds.com.my', 'dominos.com.my', 'subway.com', 'subway.com.my',
                  'wix.com', 'wixsite.com', 'wixstatic.com', 'filesusr.com')


def approval_host(host):
    return host.strip().lower().removeprefix('www.')


def load_approvals(paths):
    result = {}
    for path in paths:
        for row in rows(path):
            key = row['restaurantId'], approval_host(row['hostname'])
            kind = row.get('sourceClass', 'OFFICIAL') or 'OFFICIAL'
            reason = (terms_reason(row['termsEvidence']) if row['officialEvidence'].strip()
                      else 'Missing source identity review')
            previous = result.get(key)
            if kind not in {'OFFICIAL', 'INDEPENDENT'} or (previous and previous['sourceClass'] != kind):
                reason = 'Invalid or conflicting sourceClass'
            result[key] = dict(row, sourceClass=kind, reason=(previous or {}).get('reason') or reason)
    return result


def path_scopes(path):
    if not path:
        return None
    scopes = {}
    for row in rows(path):
        key = row['restaurantId'], approval_host(row['hostname'])
        prefixes = tuple(p.strip() for p in row['allowedPathPrefixes'].split(';') if p.strip())
        if (key in scopes or not prefixes or any(not re.fullmatch(r'/[A-Za-z0-9_./-]*', p)
                or {'..', '.'}.intersection(p.split('/')) or '//' in p for p in prefixes)):
            raise ValueError(f'Invalid or duplicate path scope for {key[0]} {key[1]}')
        scopes[key] = prefixes
    return scopes


def access_reason(rid, url, approvals, scopes=None):
    host = domain(url)
    key = rid, approval_host(host)
    if not host or blocked(host) or matches(host, SOCIAL + REVIEW_BLOCKED):
        return 'AUTOMATION_PROHIBITED'
    review = approvals.get(key)
    if not review:
        return 'HOST_APPROVAL_REQUIRED'
    if review['reason']:
        return 'AUTOMATION_PROHIBITED' if 'AUTOMATION_PROHIBITED' in review['reason'] else 'NEEDS_HUMAN'
    parts = urlsplit(url)
    path = parts.path or '/'
    decoded = unquote(path)
    if (parts.hostname.lower()!=host or decoded != path or '\\' in path or '//' in path or {'.', '..'}.intersection(path.split('/'))
            or any(ord(c) < 32 for c in path)):
        return 'PATH_SCOPE_BLOCKED'
    if any(re.search(r'token|key|secret|password|auth|session',key,re.I) for key,_ in parse_qsl(parts.query)):
        return 'PATH_SCOPE_BLOCKED'
    if key[1] == 'pizzahut.com.my':
        query = parse_qsl(parts.query, keep_blank_values=True)
        if (re.match(r'^/(api|cart|checkout|order|account|search|product)(/|$)', path, re.I)
                or (parts.query and not (path.rstrip('/') == '/sections/localization'
                    and query == [('hutlocator','true')] and parts.query == 'hutlocator=true'))):
            return 'PATH_SCOPE_BLOCKED'
    if scopes is not None and not any(path == '/' if p == '/' else
            path.rstrip('/') == p.rstrip('/') or path.startswith(p.rstrip('/') + '/') for p in scopes.get(key, ())):
        return 'PATH_SCOPE_BLOCKED'
    return ''


class NoRedirect(HTTPRedirectHandler):
    # Let the default HTTP error handler return the original status and headers.
    # The standard redirect handler otherwise parses Location before redirect_request.
    def http_error_302(self, req, fp, code, msg, headers):
        return None

    http_error_301 = http_error_303 = http_error_307 = http_error_308 = http_error_302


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


def terms_reason(evidence, require_url=False):
    """Validate the owner's dated review, not the legal meaning of remote terms."""
    if re.search(r'AUTOMATION_PROHIBITED', evidence, re.I):
        return 'Terms evidence: AUTOMATION_PROHIBITED; stop automated access'
    if re.search(r'REPLACE|TODO|TBD', evidence, re.I):
        return 'Terms evidence contains placeholder text'
    if not re.search(r'https?://[^\s,]+', evidence, re.I):
        if require_url:
            return 'Terms evidence requires an http(s) URL'
        if 'no terms page found' not in evidence:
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
        if code in {301, 302, 303, 307, 308} and hint_type == 'MENU_PDF' and menu_file(url):
            result.update(menuUrl=url, hintType=hint_type, automationStatus='AUTO_OK',
                          notes=f'Reviewed direct file hint HTTP {code}. Redirect validation deferred to capture.')
            return result
        if code != 200:
            result.update(automationStatus='BLOCKED', notes=f'Page HTTP {code}. Redirects require review.')
            return result
        if content_type in {'application/pdf', 'image/jpeg', 'image/png'}:
            result.update(menuUrl=url, menuKind=menu_kind(url), automationStatus='AUTO_OK',
                          hintType=hint_type,
                          notes=f'Selected direct menu file URL: {url}. Menu type and branch require evidence.')
            return result
        if hint_type == 'MENU_PDF' or menu_file(url):
            result['notes'] = 'Direct menu file hint returned non-file content'
            return result
        page = MenuPage(html)
        visible = page.visible_text
        if ACCESS_CONTROL.search(visible):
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
    files = args.approved_hosts or []
    approvals = load_approvals(files if isinstance(files, list) else [files])
    scopes = path_scopes(getattr(args, 'path_scope', None))
    def reason_for(rid, url):
        review = approvals.get((rid, approval_host(domain(url))), {})
        gate = access_reason(rid, url, approvals, scopes)
        return review.get('reason') or {
            'HOST_APPROVAL_REQUIRED':'Official domain and terms need review before fetching',
            'PATH_SCOPE_BLOCKED':'Path is outside the owner scope',
        }.get(gate, gate)
    path = work / 'source_log.csv'
    output = rows(path)
    fields = header('source_log')
    for existing in output:
        for field in existing:
            if field not in fields:
                fields.append(field)
        if existing['restaurantId'] in selected:
            host = domain(existing['sourceUrl'])
            reason = reason_for(existing['restaurantId'], existing['sourceUrl'])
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
            reason = reason_for(rid, url)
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
    parser.add_argument('--approved-hosts', type=Path, action='append')
    parser.add_argument('--path-scope', type=Path)
    for status, count in sorted(discover(parser.parse_args(argv)).items()):
        print(f'{status}: {count}')


if __name__ == '__main__':
    main()
