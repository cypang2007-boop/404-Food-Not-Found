"""Track Wave 1 field tasks and inspect only owner-reviewed official URLs."""
import argparse
import csv
from hashlib import sha256
import json
from pathlib import Path
import re
from urllib.parse import urlsplit, urlunsplit

from automation_common import ROOT, WORK, SOCIAL, blocked, domain, matches, norm, now, restaurants, rows, save
from discover_sources import Fetch, inspect, terms_reason
from batch_common import json_bytes, replace_outputs


FIELDS = {'menu': 'needs_menu_prices', 'address': 'needs_address', 'phone': 'needs_phone',
          'hours': 'needs_hours', 'website': 'needs_website', 'photo': 'needs_storefront_photo'}
FINAL_REGISTRY = {'APPROVED', 'PROMOTED'}
TASK_ALIASES = {'menu_items': 'menu', 'contacts': 'phone', 'storefront_photo': 'photo'}
WIX = ('wix.com', 'wixsite.com', 'filesusr.com', 'wixstatic.com')
HOURS = re.compile(r'24/7|(?:Mo|Tu|We|Th|Fr|Sa|Su|PH|SH)[\w ,:;+./"-]*(?:\d\d:\d\d|\boff\b|\bclosed\b)[\w ,:;+./"-]*')


def canonical_url(url):
    if not domain(url):
        return ''
    parsed = urlsplit(url)
    if parsed.scheme.lower() not in {'http', 'https'} or not parsed.hostname or parsed.username or parsed.password:
        return ''
    port = parsed.port
    scheme = parsed.scheme.lower()
    host = parsed.hostname.lower()
    authority = host if port in (None, 443 if scheme == 'https' else 80) else f'{host}:{port}'
    return urlunsplit((scheme, authority, parsed.path or '/', parsed.query, ''))


def osm_qc(field, current, proposed, tags, *, exact_identity, version):
    """Hold ambiguous, stale or conflicting values instead of proposing a replacement."""
    if not proposed:
        return 'UNKNOWN', 'NO_VALUE'
    same = current.casefold().strip() == proposed.casefold().strip()
    action = 'SAME' if same else 'CONFLICT' if current.strip() else 'FILL_EMPTY'
    if (field == 'address' and current and norm(current) and norm(current) == norm(tags.get('addr:city', ''))
            and tags.get('addr:street') and not same):
        action = 'UPGRADE'
    if not version:
        return action, 'HELD_MISSING_OSM_VERSION'
    if not exact_identity:
        return action, 'HELD_OSM_NAME_CHANGED_OR_UNAVAILABLE'
    if action in {'SAME', 'CONFLICT'}:
        return action, 'NO_CHANGE' if same else 'HELD_CONFLICT'
    if field == 'website':
        host = domain(proposed)
        if not host or blocked(host) or matches(host, SOCIAL + WIX):
            return action, 'HELD_WEBSITE_POLICY'
    if field == 'openingHoursRaw' and not HOURS.fullmatch(proposed):
        return action, 'HELD_HOUR_FORMAT'
    if field == 'phone' and not normalized_phone(proposed):
        return action, 'HELD_PHONE_FORMAT_OR_VARIANTS'
    return action, 'PASS'


def normalized_phone(value):
    if not re.fullmatch(r'\+?[0-9 ().-]+', value):
        return ''
    compact = re.sub(r'[ ().-]', '', value)
    if compact.startswith('0'):
        compact = '+60' + compact[1:]
    return compact if re.fullmatch(r'\+60[1-9]\d{7,8}', compact) else ''


def select(worklist, limit):
    offered = sorted((r for r in worklist if r['restaurantId'] != 'R01148'),
                     key=lambda r: (float(r['distanceKm'] or 'inf'), r['restaurantId']))
    selected, seen, brands = [], set(), set()

    def group(label, count, eligible):
        for record in offered:
            rid = record['restaurantId']
            if count == 0 or len(selected) == limit:
                break
            if rid in seen or not eligible(record):
                continue
            selected.append(dict(record, path=label))
            seen.add(rid)
            count -= 1
            if label == 'CHAIN':
                brands.add(record['brand'].casefold())

    def site(record):
        host = domain(record['known_source_url'])
        return host and not (blocked(host) or matches(host, SOCIAL))

    group('CHAIN', 3, lambda r: r['brand'] and r['pipeline_order'].startswith('A_')
          and r['brand'].casefold() not in brands)
    group('INDEPENDENT_SITE_LEAD', 3, lambda r: not r['brand'] and site(r))
    group('NO_PRICE', 2, lambda r: r['pipeline_order'].startswith('B_'))
    group('LOW_CONFIDENCE', 1, lambda r: r['pipeline_order'].startswith('C_'))
    group('WEBSITE_OSM_ONLY', 1, lambda r: not r['brand'])
    return sorted(selected, key=lambda r: (float(r['distanceKm'] or 'inf'), r['restaurantId']))


class BatchFetch(Fetch):
    """Share and record successful requests once per run after the existing source checks."""
    def __init__(self, cache):
        super().__init__()
        self.cache = cache
        self.responses = {}

    def __call__(self, url):
        key = canonical_url(url)
        if key not in self.responses:
            response = super().__call__(key)
            self.responses[key] = response
            if response[0] == 200:
                self.cache.mkdir(parents=True, exist_ok=True)
                name = sha256(key.encode()).hexdigest() + '.json'
                body = json_bytes(dict(url=key, utc=now(), status=response[0], contentType=response[1],
                                       text=response[2], sha256=sha256(response[2].encode()).hexdigest()))
                replace_outputs(self.cache, {name: body})
        return self.responses[key]


def load_approvals(paths):
    approvals = {}
    for path in paths:
        for row in rows(path):
            key = (row['restaurantId'], row['hostname'].strip().lower())
            reason = terms_reason(row['termsEvidence']) if row['officialEvidence'].strip() else 'Missing official identity review'
            approvals[key] = approvals.get(key) or reason
    return approvals


def run(work, source, approved, *, batch, limit, resume, dry_run, fetch=None):
    state_path = work / 'run_state.json'
    state = json.loads(state_path.read_text(encoding='utf-8')) if state_path.is_file() else {'steps': {}}
    selection = select(rows(work / 'wave1_worklist.csv'), limit)
    registry = {(r['restaurantId'], TASK_ALIASES.get(r['task'], r['task'])) for r in rows(work / 'done_registry.csv')
                if r['status'] in FINAL_REGISTRY}
    approvals = load_approvals(approved)
    outlet_records = restaurants(source)
    fetch = fetch or BatchFetch(work / 'cache/http')
    batch_state = state.setdefault('batches', {}).setdefault(str(batch), {})
    if not resume and batch_state and not dry_run:
        raise ValueError('Batch already has outcomes; use --resume')
    sources = []
    for row in selection:
        rid = row['restaurantId']
        url = canonical_url(row['known_source_url'])
        host = domain(url)
        reason = 'NO_OFFICIAL_SOURCE: No checked official URL for this outlet'
        attempt = 'NO'
        if url and (blocked(host) or matches(host, SOCIAL + WIX)):
            reason = 'AUTOMATION_PROHIBITED: Stored URL is a hint only or blocked'
        elif url and ((rid, host) not in approvals or approvals[rid, host]):
            reason = 'NEEDS_HUMAN: Restaurant-scoped official identity and terms review needed'
        elif url and not dry_run:
            attempt = 'YES'
            result = inspect(outlet_records[rid], url, 'OUTLET_WEBSITE', True, fetch)
            reason = result['automationStatus'] + ': ' + result['notes']
            sources.append(result)
        elif url:
            reason = 'PENDING: Dry run'
        record = dict(restaurantId=rid, name=row['name'], distanceKm=row['distanceKm'], path=row['path'],
                      sourceUrl=url, attempt=attempt, sourceReason=reason)
        tasks = {}
        for name, need in FIELDS.items():
            saved = batch_state.get(rid, {}).get('tasks', {}).get(name, {})
            if name in {'menu', 'website', 'photo'} and row['path'] == 'WEBSITE_OSM_ONLY':
                status, task_reason = 'CHECKED', 'CONTACT_ADDRESS_HOURS_ONLY'
            elif saved.get('status') == 'CHECKED' and saved.get('reason', '').startswith('OSM_QC_PASS:'):
                status, task_reason = 'CHECKED', saved['reason']
            elif (rid, name) in registry or row[need] != 'True':
                status, task_reason = 'CHECKED', 'EXISTING_OR_APPROVED'
            elif dry_run:
                status, task_reason = 'PENDING', reason
            else:
                status = 'FAILED' if reason.startswith(('BLOCKED:', 'NEEDS_HUMAN: Fetch or parse failed:')) else 'NEEDS_HUMAN'
                task_reason = reason
            record[name] = ('OSM_QC_PASS' if task_reason.startswith('OSM_QC_PASS:')
                            else task_reason if status == 'CHECKED' else status)
            tasks[name] = dict(status=status, reason=task_reason)
        record['coordinates'] = row['coord_check']
        batch_state[rid] = dict(record=record, tasks=tasks)
    if dry_run:
        return [batch_state[r['restaurantId']]['record'] for r in selection]
    outcomes = [batch_state[r['restaurantId']]['record'] for r in selection]
    prefix = f'batch{batch}'
    if outcomes:
        save(work / f'{prefix}_outcomes.csv', list(outcomes[0]), outcomes)
    if sources:
        save(work / f'{prefix}_source_log.csv', list(sources[0]), sources)
    failures = {(r['batch'], r['restaurantId'], r['sourceUrl'], r['reason']):r for r in rows(work / 'failed_sources.csv')}
    for record in outcomes:
        if record['sourceReason'].startswith('AUTO_OK:'):
            continue
        key = str(batch), record['restaurantId'], record['sourceUrl'], record['sourceReason']
        failures.setdefault(key, dict(zip(('batch','restaurantId','sourceUrl','reason'), key), utc=now()))
    save(work / 'failed_sources.csv', ['batch','restaurantId','sourceUrl','reason','utc'], list(failures.values()))
    if not (work / 'media_validation.csv').exists():
        save(work / 'media_validation.csv', ['restaurantId','mediaType','path','sha256','httpStatus','result'], [])
    replace_outputs(work, {'run_state.json': json_bytes(state)})
    return outcomes


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--batch', type=int, required=True)
    parser.add_argument('--limit', type=int, default=10)
    parser.add_argument('--resume', action='store_true')
    parser.add_argument('--dry-run', action='store_true')
    parser.add_argument('--approved-hosts', type=Path, action='append', default=[])
    args = parser.parse_args()
    if args.batch < 1 or not 1 <= args.limit <= 10:
        parser.error('Choose a positive batch and a limit of 1–10')
    try:
        for row in run(WORK/'wave1', ROOT/'data/restaurants.txt', args.approved_hosts, batch=args.batch,
                       limit=args.limit, resume=args.resume, dry_run=args.dry_run):
            print(row['restaurantId'], row['path'], row['sourceReason'])
    except (ValueError, OSError, csv.Error) as exc:
        parser.exit(1, f'Wave 1 stopped: {exc}\n')


if __name__ == '__main__':
    main()
