"""Shared collection paths, CSV handling and restaurant selection."""
import csv
from html.parser import HTMLParser
from datetime import datetime, timezone
from math import asin, cos, radians, sin, sqrt
from pathlib import Path
import re
import unicodedata
from urllib.parse import urlsplit

ROOT = Path(__file__).resolve().parents[2]
WORK = ROOT / 'collection_work'
DOCS = ROOT / 'docs/collection'
SOCIAL = ('facebook.com', 'fb.com', 'fb.me', 'instagram.com', 'tiktok.com',
          'whatsapp.com', 'wa.me')
BLOCKED = ('google.com', 'google.com.my', 'goo.gl', 'googleusercontent.com',
           'tripadvisor.com', 'tripadvisor.com.my', 'burpple.com', 'zomato.com',
           'foodpanda.com', 'foodpanda.my', 'grab.com', 'shopeefood.com',
           'shopee.com.my', 'timeout.com', 'xiaohongshu.com', 'xhslink.com',
           'rednote.com', 'yelp.com', 'foursquare.com', 'restaurantguru.com')

MULTI_VENUE = 'MULTI_VENUE_MENU_PAGE: select a branch link'


ACCESS_CONTROL = re.compile(
    r'captcha|verify (?:that )?you are human|access denied|sign in to continue|log in to continue', re.I)


class MenuPage(HTMLParser):
    """Read menu links and text outside script and style elements."""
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

    @property
    def visible_text(self):
        return ' '.join(filter(None, self.text))


def menu_file(url):
    return bool(re.search(r'\.(?:pdf|jpe?g|png)$', urlsplit(url).path, re.I))


def exact_label(value):
    value = unicodedata.normalize('NFKC', value).translate(str.maketrans('‘’“”', "''\"\""))
    return ' '.join(value.split()).casefold()


def image_source(attrs):
    candidates = []
    for item in (attrs.get('srcset') or attrs.get('data-srcset') or '').split(','):
        parts = item.strip().split()
        if parts:
            try:
                candidates.append((float(parts[-1][:-1] if len(parts) > 1 else '1'), parts[0]))
            except ValueError:
                continue
    return (max(candidates, key=lambda x: x[0])[1] if candidates else
            attrs.get('data-src') or attrs.get('data-original') or attrs.get('src') or '')


class MenuLinks(HTMLParser):
    """Explicit file anchors/image alts only; no scripts, CSS or site crawling."""
    def __init__(self, html):
        super().__init__()
        self.files, self.anchor, self.hidden = [], None, 0
        self.menu_pages = set()
        self.feed(html)

    def handle_starttag(self, tag, attrs):
        attrs = dict(attrs)
        if tag in {'script', 'style', 'noscript', 'template'}:
            self.hidden += 1
        if self.hidden:
            return
        if tag == 'a':
            self.anchor = None
            href = attrs.get('href') or ''
            if href:
                self.anchor = dict(url=href, text='', alts=[], anchor=True)
                if menu_file(href):
                    self.files.append(self.anchor)
        if tag == 'img':
            alt = attrs.get('alt') or ''
            if self.anchor is not None and menu_file(self.anchor['url']):
                self.anchor['alts'].append(alt)
            else:
                src = image_source(attrs)
                if menu_file(src):
                    self.files.append(dict(url=src, text='', alts=[alt], anchor=False))

    def handle_endtag(self, tag):
        if tag in {'script', 'style', 'noscript', 'template'} and self.hidden:
            self.hidden -= 1
        if tag == 'a':
            if self.anchor is not None and re.search(r'menu|dine[- _]?in',
                                                     self.anchor['url'] + ' ' + self.anchor['text'], re.I):
                self.menu_pages.add(self.anchor['url'])
            self.anchor = None

    def handle_data(self, text):
        if not self.hidden and self.anchor is not None:
            self.anchor['text'] += text

    @property
    def multiple_menus(self):
        # Separate file links may represent different venues; fail conservatively.
        anchors = {f['url'] for f in self.files if f['anchor']}
        labelled_images = {exact_label(label) for f in self.files if not f['anchor']
                           for label in f['alts'] if label.strip()}
        return len(anchors | self.menu_pages) > 1 or len(labelled_images) > 1

    def select(self, label):
        label = exact_label(label)
        return [f for f in self.files if label and any(
            label == exact_label(value) for value in [f['text'], *f['alts']])]


def now():
    return datetime.now(timezone.utc).isoformat(timespec='seconds')


def rows(path, delimiter=','):
    if path is None or not path.exists():
        return []
    with path.open(encoding='utf-8-sig', newline='') as stream:
        return list(csv.DictReader((line for line in stream if not line.startswith('#')),
                                   delimiter=delimiter,
                                   quoting=csv.QUOTE_NONE if delimiter == '|' else csv.QUOTE_MINIMAL))


def header(name):
    return (DOCS / 'templates' / (name + '.csv')).read_text(encoding='utf-8-sig').strip().split(',')


def save(path, fields, records):
    path.parent.mkdir(parents=True, exist_ok=True)
    # An unchanged result leaves the existing file intact.
    from io import StringIO
    buffer = StringIO()
    writer = csv.DictWriter(buffer, fields, lineterminator='\n')
    writer.writeheader()
    writer.writerows(records)
    content = buffer.getvalue()
    if not path.exists() or path.read_text(encoding='utf-8-sig') != content:
        temp = path.with_suffix('.tmp')
        temp.write_text(content, encoding='utf-8', newline='\n')
        temp.replace(path)


def restaurants(path):
    decode = {'p': '|', 's': ';', 'n': '\n', 'r': '\r', '\\': '\\'}
    return {row['restaurantId']: {k: re.sub(r'\\([psnr\\])', lambda m: decode[m[1]], v)
                                  for k, v in row.items()} for row in rows(path, '|')}


def norm(value):
    return ' '.join(re.findall(r'\w+', value.casefold()))


def domain(url):
    try:
        u = urlsplit(url)
        if (u.scheme not in ('http', 'https') or not u.hostname or u.username
                or u.password or u.port not in (None, 80, 443)
                or re.search(r'[\s\\]', url)):
            return ''
        return u.hostname.lower().rstrip('.')
    except ValueError:
        return ''


def matches(host, domains):
    return any(host == item or host.endswith('.' + item) for item in domains)


def blocked(host):
    return matches(host, BLOCKED) or bool(re.search(r'(^|\.)google\.[a-z.]+$', host))


def distance(left, right):
    a, b = (radians(float(row['lat'])) for row in (left, right))
    dlon = radians(float(right['lon']) - float(left['lon']))
    return 12742 * asin(sqrt(min(1, sin((a-b)/2)**2 + cos(a)*cos(b)*sin(dlon/2)**2)))


def tier(row):
    meals = set(filter(None, row['mealTypes'].split(';')))
    if row['establishmentType'] in {'BAKERY', 'ICE_CREAM'} or (
            meals and meals <= {'DRINK', 'DESSERT'}):
        return 'C'
    if row['establishmentType'] == 'RESTAURANT' and not row['brand'] and (
            not meals or 'MAIN' in meals):
        return 'A'
    return 'B'


def selection_args(parser):
    parser.add_argument('--restaurants', type=Path, default=ROOT / 'data/restaurants.txt')
    parser.add_argument('--priority', type=Path, default=DOCS / 'priority_wave1.csv')
    parser.add_argument('--origins', type=Path, default=ROOT / 'data/reference_points.txt')
    parser.add_argument('--wave1', action='store_true')
    parser.add_argument('--ids', nargs='+')
    parser.add_argument('--tier', choices='ABC')
    parser.add_argument('--limit', type=int)


def select(args, records):
    priority = rows(args.priority)
    by_id = {}
    for row in priority:
        by_id.setdefault(row['restaurantId'], []).append(row)
    ids = {rid for token in args.ids or [] for rid in token.split(',')}
    if ids - records.keys():
        raise ValueError('Unknown restaurant IDs: ' + ', '.join(sorted(ids - records.keys())))
    origins = [row for row in rows(args.origins, '|') if row['enabled'] == 'true']
    tasks = []
    for rid, outlet in records.items():
        if (ids and rid not in ids) or (args.wave1 and rid not in by_id):
            continue
        wave = by_id.get(rid) or [{}]
        for entry in wave:
            level = entry.get('priority') or tier(outlet)
            if args.tier and level != args.tier or level == 'C' and args.tier != 'C' and not ids:
                continue
            origin = min(origins, key=lambda o: distance(outlet, o)) if origins else None
            km = float(entry['distanceKm']) if entry.get('distanceKm') else (
                distance(outlet, origin) if origin else float('inf'))
            tasks.append((outlet, entry.get('taskType', 'OUTLET'),
                          entry.get('sharedMenuRef', ''), level, km, origin['name'] if origin else ''))
    order = {'BRAND_MENU': 0, 'OUTLET': 1, 'BRANCH_VERIFY': 2}
    return sorted(tasks, key=lambda t: (order[t[1]], t[3], t[4], t[0]['restaurantId']))


def completed(work, rid, ref=''):
    for path in (work / 'wave1_status.csv', work / 'wave1_status' / 'wave1_status.csv'):
        for row in rows(path):
            key = row.get('menuRef') or row.get('sharedMenuRef') or row.get('restaurantId')
            if key in ({ref} if ref else {rid}) and row.get('status') == 'CAPTURED':
                return True
    # A previous capture counts only when its file still matches its recorded digest.
    import hashlib
    import json
    path = work / rid / 'capture.json'
    if not path.is_file():
        return False
    try:
        capture = json.loads(path.read_text(encoding='utf-8-sig'))
        if 'captures' in capture:
            from capture_menu import load_latest_capture
            capture = load_latest_capture(rid, work)
            if not capture or not capture.get('extractionAllowed', capture.get('menuKind') == 'DINE_IN'):
                return False
            folder = (path.parent / capture['folder']).resolve()
            return (folder.is_relative_to(path.parent.resolve()) and bool(capture['files'])
                    and (not ref or capture.get('menuRef') == ref)
                    and all((folder / f['name']).resolve().is_relative_to(folder)
                            and hashlib.sha256((folder / f['name']).read_bytes()).hexdigest() == f['sha256']
                            for f in capture['files']))
        asset = (path.parent / capture['file']).resolve()
        return (capture['restaurantId'] == rid and (not ref or capture.get('menuRef') == ref)
                and asset.is_relative_to(path.parent.resolve())
                and hashlib.sha256(asset.read_bytes()).hexdigest() == capture['sha256'])
    except (OSError, ValueError, KeyError, TypeError):
        return False
