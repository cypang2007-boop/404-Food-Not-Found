"""Capture reviewed menu URLs into immutable, numbered raw capture folders."""
import argparse
import csv
import hashlib
from io import BytesIO
from html.parser import HTMLParser
import json
from pathlib import Path
import re
import shutil
import subprocess
import time
from urllib.error import HTTPError
from urllib.parse import urljoin, urlsplit
from urllib.request import Request, build_opener
from urllib.robotparser import RobotFileParser

from automation_common import (ROOT, SOCIAL, WORK, MULTI_VENUE, MenuLinks, menu_file, image_source,
                               blocked, domain, matches, now)
from discover_sources import NoRedirect, UA, robots_allows

VERSION = '2.0'
MAX_BYTES = 25 * 1024 * 1024
MAX_FILES = 30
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
                    raise ValueError('response exceeds size limit')
                return response.status, response.headers.get_content_type(), content
        except HTTPError as error:
            return error.code, '', b''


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
        if tag == 'input' and dict(attrs).get('type', '').lower() == 'password':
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


def checked_get(fetch, url, robots):
    """Check every resource path; cache robots per origin on the shared request clock."""
    parts = urlsplit(url)
    origin = f'{parts.scheme}://{parts.netloc}'
    if origin not in robots:
        code, _, body = fetch.get(origin + '/robots.txt')
        if code != 200 or body.lstrip().startswith(b'<'):
            raise ValueError(f'robots.txt unavailable HTTP {code}: {origin}')
        rules = body.decode('utf-8', errors='replace')
        robot = RobotFileParser()
        robot.parse(rules.splitlines())
        robots[origin] = robot, rules
    robot, rules = robots[origin]
    if not robots_allows(robot, rules, url):
        raise ValueError(f'robots.txt disallows {url}')
    if hasattr(fetch, 'interval'):
        rate = robot.request_rate(UA)
        fetch.interval = max(fetch.interval, 2, robot.crawl_delay(UA) or 0,
                             rate.seconds / rate.requests if rate and rate.requests else 0)
    return fetch.get(url)


def capture_index(target, rid):
    path = target / 'capture.json'
    if not path.exists():
        return dict(restaurantId=rid, captures=[])
    index = json.loads(path.read_text(encoding='utf-8'))
    if index.get('restaurantId') != rid:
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
    index = capture_index(target, rid)
    files = [dict(name=name, sha256=hashlib.sha256(body).hexdigest(), **metadata)
             for name, body, metadata in assets]
    # Compare source content only; timestamps and rasteriser availability are not changes.
    signature = [f['sha256'] for f in files]
    if any(signature == [f['sha256'] for f in entry['files'] if not f.get('derivedFrom')]
           for entry in index['captures']):
        return 'CAPTURED', 'Unchanged content; nothing added'
    menu.mkdir(parents=True, exist_ok=True)
    number = max([int(c['captureId']) for c in index['captures']] or [0]) + 1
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
                files.append(dict(name=page.name, sha256=hashlib.sha256(page.read_bytes()).hexdigest(),
                                  contentType='image/png', sourceUrl=file['sourceUrl'],
                                  derivedFrom=file['name']))
        except (OSError, subprocess.SubprocessError):
            notes.append('PDF rasterisation failed; PDF retained.')
    allowed = row['menuKind'] == 'DINE_IN'
    if not allowed:
        notes.append(row['menuKind'] + ': refused for extraction until dine-in evidence is supplied.')
    manifest = dict(restaurantId=rid, captureId=f'{number:03d}',
                    folder=folder.relative_to(target).as_posix(), retrievedAt=now(),
                    sourceUrl=row['sourceUrl'], menuUrl=row.get('menuUrl', row['sourceUrl']),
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
                   branch_applicability='UNCONFIRMED'):
    supplied_directory = Path(directory).absolute()
    directory = supplied_directory.resolve()
    if (directory.is_relative_to((ROOT / 'data').resolve())
            or any(p.lower() == 'data' for path in (supplied_directory, directory) for p in path.parts)):
        raise ValueError('Local directory cannot be inside data/')
    if not re.fullmatch(r'[RT]\d{5}', restaurant_id) or not domain(source_url):
        raise ValueError('Invalid restaurantId or source URL')
    if menu_kind not in {'DINE_IN', 'TAKEAWAY', 'DELIVERY', 'UNKNOWN'}:
        raise ValueError('Invalid menu kind')
    assets = []
    for path in sorted(directory.iterdir()):
        if not path.is_file() or path.is_symlink():
            raise ValueError(f'Only regular image/PDF files are accepted: {path.name}')
        if path.stat().st_size > MAX_BYTES:
            raise ValueError('Local file exceeds size limit')
        body = path.read_bytes()
        content_type, ext = media_type(body)
        if not ext or path.suffix.lower() not in {'.jpg', '.jpeg', '.png', '.pdf'}:
            raise ValueError(f'Unknown file type: {path.name}')
        assets.append((f'{len(assets)+1:02d}.{ext}', body,
                       dict(contentType=content_type, sourceUrl=source_url)))
    if not assets or len(assets) > MAX_FILES:
        raise ValueError('Register between 1 and 30 files')
    row = dict(restaurantId=restaurant_id, sourceUrl=source_url, menuKind=menu_kind,
               branchApplicability=branch_applicability)
    return save_capture(row, raw or ROOT / 'raw', assets, 'MANUAL_BROWSER_SAVE',
                        'NOT_REQUIRED_MANUAL_BROWSER_SAVE',
                        ['Owner browser save; no automated access; robots check not required.'])


def capture(row, raw, allow_unknown=False, fetch=None, link_text=None):
    selectable = (row.get('automationStatus') == 'NEEDS_HUMAN'
                  and row.get('notes', '').startswith(MULTI_VENUE))
    if row.get('automationStatus') != 'AUTO_OK' and not selectable:
        return 'SKIPPED', 'Source is not AUTO_OK'
    if row.get('menuKind') not in {'DINE_IN', 'UNKNOWN'}:
        return 'SKIPPED', 'Menu kind is not permitted'
    rid, source, url = row.get('restaurantId', ''), row.get('sourceUrl', ''), row.get('menuUrl', '')
    if not re.fullmatch(r'[RT]\d{5}', rid):
        return 'BLOCKED', 'Invalid restaurantId'
    source_host, host = domain(source), domain(url)
    if (not host or host != source_host or blocked(host) or matches(host, SOCIAL)
            or urlsplit(source).scheme != urlsplit(url).scheme
            or urlsplit(source).netloc != urlsplit(url).netloc):
        return 'BLOCKED', 'Menu URL must use the reviewed official origin'
    if re.search(r'(?:^|[/_.?=&-])(login|signin|sign-in|account|delivery|takeaway|takeout|grabfood|foodpanda|shopeefood)(?:$|[/_.?=&-])', url, re.I):
        return 'BLOCKED', 'URL indicates login or delivery'
    raw = Path(raw).resolve()
    if raw.is_relative_to((ROOT / 'data').resolve()):
        return 'BLOCKED', 'Raw directory cannot be inside data/'
    target = (raw / rid).resolve()
    if not target.is_relative_to(raw):
        return 'BLOCKED', 'Unsafe raw path'
    fetch = fetch or Client()
    try:
        robots = {}
        try:
            code, content_type, body = checked_get(fetch, url, robots)
        except ValueError as error:
            return 'BLOCKED', str(error)
        if code != 200:
            return 'BLOCKED', f'Menu HTTP {code}; redirects require review'
        assets, notes = [], []
        if content_type in ('text/html', 'application/xhtml+xml'):
            if row.get('hintType') == 'MENU_PDF' or menu_file(url):
                return 'NEEDS_HUMAN', 'Direct menu file URL returned HTML; no page assets collected'
            html = body.decode('utf-8', errors='replace')
            page = VisibleText()
            page.feed(html)
            visible = '\n'.join(page.text)
            if page.password or re.search(r'captcha|verify (?:that )?you are human|access denied|sign in to continue|log in to continue', html, re.I):
                return 'BLOCKED', 'Login or access control detected'
            links = MenuLinks(html)
            risky = (row.get('branchApplicability', 'UNCONFIRMED') == 'UNCONFIRMED'
                     or links.multiple_menus or selectable)
            if not link_text and risky:
                return 'NEEDS_HUMAN', MULTI_VENUE
            if link_text:
                selected = links.select(link_text)
                if len(selected) != 1:
                    return 'NEEDS_HUMAN', MULTI_VENUE + ': exact label missing or ambiguous'
                selected_url = urljoin(url, selected[0]).split('#', 1)[0]
                selected_host = domain(selected_url)
                if not selected_host or blocked(selected_host) or matches(selected_host, SOCIAL):
                    return 'BLOCKED', 'Selected file URL is invalid or blocked'
                code, kind, data = checked_get(fetch, selected_url, robots)
                actual_type, ext = media_type(data)
                if code != 200 or not ext or kind != actual_type:
                    return 'NEEDS_HUMAN', 'Selected link did not return a supported menu file'
                if ext != 'pdf' and not usable_image(data):
                    return 'NEEDS_HUMAN', 'Selected menu image is too small or invalid'
                selected_row = dict(row, menuUrl=selected_url)
                if risky:
                    selected_row.update(menuKind='UNKNOWN', branchApplicability='UNCONFIRMED')
                if selected_row['menuKind'] == 'UNKNOWN' and not allow_unknown:
                    return 'SKIPPED', 'Selected branch file requires menu-kind review; use --allow-unknown for diagnostic capture'
                metadata = dict(contentType=kind, sourceUrl=selected_url)
                if selected_host != host:
                    metadata['cdnHost'] = selected_host
                    notes.append(f'Page-referenced file host (cdnHost): {selected_host}')
                notes.append(f'Selected link text: {link_text}; URL: {selected_url}; menu page: {url}')
                return save_capture(selected_row, raw, [(f'01.{ext}', data, metadata)],
                                    'AUTO_FETCH', 'ALLOWED', notes)
            if row['menuKind'] == 'UNKNOWN' and not allow_unknown:
                return 'SKIPPED', 'Menu kind is not permitted'
            seen = set()
            for reference in page.assets:
                asset_url = urljoin(url, reference).split('#', 1)[0]
                asset_host = domain(asset_url)
                if (not asset_host or blocked(asset_host) or matches(asset_host, SOCIAL)
                        or asset_url in seen):
                    continue
                # Only exact file references parsed from this reviewed menu page qualify.
                # A cross-origin reference grants no permission to other URLs on that host.
                seen.add(asset_url)
                try:
                    status, kind, data = checked_get(fetch, asset_url, robots)
                except (OSError, ValueError) as error:
                    notes.append(f'Skipped {asset_url}: {error}')
                    continue
                actual_type, ext = media_type(data)
                if status != 200 or not ext or kind != actual_type:
                    notes.append(f'Skipped invalid/unsupported asset: {asset_url}')
                    continue
                if ext != 'pdf' and not usable_image(data):
                    continue
                metadata = dict(contentType=actual_type, sourceUrl=asset_url)
                if asset_host != host:
                    metadata['cdnHost'] = asset_host
                    notes.append(f'Page-referenced file host (cdnHost): {asset_host}')
                assets.append((f'{len(assets)+1:02d}.{ext}', data, metadata))
                if len(assets) == MAX_FILES - 2:
                    notes.append('30 file capture limit reached (including HTML and text).')
                    break
            if len(visible) < 80 and len(assets) < 2 and (
                    page.script_count >= 3 or re.search(r'enable javascript|requires javascript', visible, re.I)
                    or (page.scripts and not assets)):
                return 'NEEDS_BROWSER', 'Little visible text, few usable assets; JavaScript rendering required'
            assets += [('source.html', body, dict(contentType=content_type, sourceUrl=url)),
                       ('source.txt', visible.encode('utf-8'), dict(contentType='text/plain', sourceUrl=url))]
        else:
            actual_type, ext = media_type(body)
            if not ext or content_type != actual_type:
                return 'NEEDS_HUMAN', f'Unsupported or invalid content type {content_type}'
            if row['menuKind'] == 'UNKNOWN' and not allow_unknown:
                return 'SKIPPED', 'Menu kind is not permitted'
            notes.append(f'Selected direct menu file URL: {url}')
            assets.append((f'01.{ext}', body, dict(contentType=content_type, sourceUrl=url)))
        return save_capture(row, raw, assets, 'AUTO_FETCH', 'ALLOWED', notes)
    except (OSError, ValueError, subprocess.SubprocessError) as error:
        return 'NEEDS_HUMAN', str(error)


def run(log=None, raw=None, allow_unknown=False, fetch=None, ids=None, menu_url=None,
        link_text=None, work_dir=None):
    work_dir = Path(work_dir or WORK).resolve()
    log = Path(log or work_dir / 'source_log.csv').resolve()
    raw = Path(raw or ROOT / 'raw')
    data_dir = (ROOT / 'data').resolve()
    if log.is_relative_to(data_dir) or Path(raw).resolve().is_relative_to(data_dir):
        raise ValueError('source log and raw directory must be outside data/')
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
    selected = []
    for row in records:
        if (ids and row.get('restaurantId') not in ids) or (menu_url and row.get('menuUrl') != menu_url):
            continue
        selected.append(row)
        status, reason = capture(row, raw, allow_unknown, fetch, link_text)
        if status in {'NEEDS_BROWSER', 'NEEDS_HUMAN'}:
            row['automationStatus'] = status
            row['notes'] = reason
        if reason.startswith(MULTI_VENUE):
            row.update(menuKind='UNKNOWN', branchApplicability='UNCONFIRMED')
        row['captureStatus'] = status + (': ' + reason if reason else '')
        # Persist progress after each outlet so an interruption can resume.
        temp = Path(log).with_suffix('.capture.tmp')
        with temp.open('w', newline='', encoding='utf-8') as output:
            writer = csv.DictWriter(output, fields)
            writer.writeheader()
            writer.writerows(records)
        temp.replace(log)
    return selected


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--work-dir', type=Path, default=WORK)
    parser.add_argument('--source-log', type=Path)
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
    args = parser.parse_args(argv)
    try:
        if args.register_local:
            if not all((args.restaurant_id, args.source_url, args.menu_kind)):
                parser.error('--register-local requires --restaurant-id, --source-url and --menu-kind')
            print(*register_local(args.register_local, args.restaurant_id, args.source_url,
                                  args.menu_kind, args.raw, args.branch_applicability))
        else:
            for row in run(args.source_log, args.raw, args.allow_unknown, ids=args.ids,
                           menu_url=args.menu_url, link_text=args.link_text, work_dir=args.work_dir):
                print(row['restaurantId'], row.get('captureStatus', ''))
    except (OSError, ValueError, csv.Error) as error:
        parser.exit(1, f'Capture failed: {error}\n')


if __name__ == '__main__':
    main()
