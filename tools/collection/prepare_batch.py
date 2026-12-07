"""Prepare a fixed-price batch for owner review. This command approves nothing."""
import argparse
from collections import Counter, defaultdict
import csv
from datetime import datetime, timezone
from decimal import Decimal
import hashlib
from io import StringIO
from pathlib import Path
import re
import shlex
import shutil
from statistics import median
import subprocess
import tempfile
import unicodedata

from batch_common import (INPUTS, QUALITY_FIELDS, csv_rows, digest, json_bytes, media_inputs, outlet_folder,
                          pack_hashes, prepare_collective, prepare_supplements, replace_outputs, token_for, write_csv)
from build_extraction_pack import page_files, source_ref
from check_candidate import ALLOWED_FLAGS
from make_review_page import ROOT, load_pack, local_file, unknown_plus
from validate_working_sheet import FIELDS, validate
from portion_proposals import DISQUALIFY, FIELDS as PORTION_FIELDS, UNSUITABLE, parse_note
from capture_menu import freshness

WEIGHT = re.compile(r'(?:\bper\s*|/\s*)(?:\d+(?:\.\d+)?\s*)?(?:g|gms?|grams?|kg|kgs|kilograms?|oz|lbs?)\b', re.I)
PROMO = re.compile(r'\b(?:promo(?:tion)?|weekends?|special|sets?|until|only\s+(?:on|with|when)|conditional)\b', re.I)
ADDON = re.compile(r'\b(?:additional|extra|surcharge|with ice|add[- ]?ons?)\b', re.I)
SHARING = re.compile(r'\b(?:sharing|for\s+(?:[2-9]|\d{2,})\b|platters?|steamboat|family|whole)\b', re.I)
FLAG_CHECK = dict(POSSIBLE_PROMO='PROMO_OR_CONDITIONAL', SHARING_SUSPECTED='SHARING',
                  TAKEAWAY_PRICE_SUSPECTED='TAKEAWAY_PRICE_SUSPECTED',
                  INJECTION_SUSPECTED='INJECTION_SUSPECTED')
SINGLE_EVIDENCE = {'LABELLED_ON_MENU', 'SEEN_IN_PHOTO', 'STAFF_CONFIRMED', 'CONVENTIONAL_SINGLE_SERVE'}


def normalize(value):
    return ' '.join(re.findall(r'\w+', unicodedata.normalize('NFKC', value).casefold()))


def positive_price(row):
    price = row['priceSen']
    return int(price) if re.fullmatch(r'[0-9]{1,12}', price) and int(price) > 0 else None


def observation(row):
    price = positive_price(row)
    displayed = f'RM{Decimal(price) / 100:.2f}' if price else repr(row['priceSen'])
    return f'{row["sourcePhoto"]}: {row["dishName"]} {row["variantLabel"]} — {displayed}'.strip()


def flag_observations(ref, note):
    page = ref.split(':', 2)[1] if ref.startswith('PAGE:') else ''
    match = re.search(r'(?:RM\s*)?(\d+(?:\.\d+)?)\s+here\s*;\s*(?:RM\s*)?(\d+(?:\.\d+)?)\s+on\s+([\w.-]+)', note, re.I)
    if match and page:
        a, b, other = match.groups()
        observations = sorted({(page, Decimal(a)), (other.rstrip('.'), Decimal(b))})
        return 'PRICE_CONFLICT', ' | '.join(f'{name}: RM{price:.2f}' for name, price in observations)
    if re.search(r'\bmarket\s+price\b', note, re.I):
        return 'MARKET_PRICE', f'{page}: {note}' if page else note
    if re.search(r'\b(conflict|conflicting|different prices?)\b', note, re.I):
        return 'PRICE_CONFLICT', f'{page}: {note}' if page else note
    return 'UNREADABLE', f'{page}: {note}' if page else note


def local_pdf_text(folder, rid, capture):
    """Read only manifest-bound PDF bytes. Neither OCR nor network is used."""
    tool = shutil.which('pdftotext')
    if not tool:
        return {}, 'pdftotext is unavailable'
    pages = {}
    for entry in capture.get('files', []):
        name = entry['name']
        if Path(name).suffix.lower() != '.pdf':
            continue
        pdf = local_file(folder / 'pack', name)
        if not pdf.is_file():
            base = (ROOT / 'raw' / rid / capture['folder']).resolve()
            raw_root = (ROOT / 'raw').resolve()
            pdf = base / name
            if not base.is_relative_to(raw_root / rid) or pdf.resolve().parent != base or not pdf.is_file():
                continue
        if digest(pdf) != entry['sha256']:
            raise ValueError('Captured PDF SHA-256 mismatch: ' + name)
        try:
            result = subprocess.run([tool, '-layout', '-enc', 'UTF-8', str(pdf), '-'],
                                    capture_output=True, timeout=45, check=True)
        except (OSError, subprocess.SubprocessError):
            continue
        chunks = result.stdout.decode('utf-8', errors='replace').split('\f')
        for page in page_files(capture):
            number = re.search(r'-(\d+)\.[^.]+$', page['name'])
            if page.get('derivedFrom') == name and number and 0 < int(number[1]) <= len(chunks):
                pages[page['name']] = chunks[int(number[1]) - 1]
    return {name: content for name, content in pages.items() if content.strip()}, 'No readable PDF text layer was available'


def text_prices(row, layout):
    """Only compare visibly aligned numeric tokens near an identifiable label."""
    label = normalize(row['dishName'])
    variant = normalize(row['variantLabel'])
    context = row['scopeNote'].split(' | ', 1)[0]
    context = normalize(context) if context.isupper() else ''
    amount = r'(?:RM\s*)?(\d{1,5}(?:\.\d{1,2})?)'
    values = set()
    for cells, sections in layout:
        for index, cell in enumerate(cells):
            key = normalize(cell)
            if not (key == label or key.startswith(label + ' ')) or (
                    context and normalize(sections[index]) != context):
                continue
            if variant:
                # Prefer an explicitly aligned choice such as "glass 18".
                choice = rf'^{re.escape(row["variantLabel"])}\s+{amount}$'
                for offset in range(index + 1, min(index + 5, len(cells))):
                    value = re.fullmatch(choice, cells[offset], re.I)
                    if value:
                        values.add(int(Decimal(value[1]) * 100))
                    elif (normalize(cells[offset]) == variant and offset + 1 < len(cells)
                          and (value := re.fullmatch(amount, cells[offset + 1], re.I))):
                        values.add(int(Decimal(value[1]) * 100))
                if variant not in key and (key != label or row['variantLabel'] in {'glass', 'bottle', 'Glass', 'Jug'}):
                    continue
            for adjacent in cells[index + 1:index + 3]:
                value = re.fullmatch(amount, adjacent, re.I)
                if value:
                    values.add(int(Decimal(value[1]) * 100))
                    break
                if not variant or normalize(adjacent) != variant:
                    break
    return values


def layout_cells(text):
    headings = []
    for line in text.splitlines():
        cells = list(re.finditer(r'\S(?:.*?\S)?(?=\s{2,}|$)', line))
        sections = []
        for cell in cells:
            sections.append(next((heading for column, heading in reversed(headings)
                                  if abs(column - cell.start()) <= 30), ''))
            value = cell[0]
            if re.fullmatch(r'[A-Z][A-Z /&-]{4,}', value):
                headings.append((cell.start(), value))
        yield [cell[0] for cell in cells], sections


def printed_section(text, dish):
    key = normalize(dish)
    for cells, sections in layout_cells(text):
        for cell, section in zip(cells, sections):
            if normalize(cell) == key:
                return section
    return ''


def profile_draft(rid, capture, charge_text, partial):
    def rate(pattern):
        matches = set(re.findall(pattern, charge_text, re.I))
        if len(matches) == 1:
            value = next(iter(matches))
            if value.isdigit() and 0 < int(value) <= 2147483647:
                return 'EXCLUDED', value
        return 'UNKNOWN', ''

    service, service_pct = rate(r'(?<![\d.])(\d+(?:\.\d+)?)\s*%\s*service\s+charge\b')
    tax, tax_pct = rate(r'(?<![\d.])(\d+(?:\.\d+)?)\s*%\s*(?:sales\s+(?:(?:and|&)\s+service\s+)?tax|service\s+tax|(?:govt\.?|government)\s+tax(?:es)?|tax(?:es)?|SST|GST|VAT)\b')
    if unknown_plus(charge_text):
        service, service_pct, tax, tax_pct = 'UNKNOWN', '', 'UNKNOWN', ''
    return dict(restaurantId=rid, priceCompleteness='PARTIAL_MENU' if partial else 'COMPLETE_MENU',
                serviceChargeMode=service, serviceChargePct=service_pct, taxMode=tax, taxPct=tax_pct,
                sourceRef=source_ref(rid, capture, 'capture.json'), note=charge_text.strip())


def csv_bytes(fields, rows):
    buffer = StringIO(newline='')
    writer = csv.DictWriter(buffer, fields, lineterminator='\n')
    writer.writeheader()
    writer.writerows(rows)
    return buffer.getvalue().encode('utf-8')


def quote_found(quote, text):
    key = ' ' + normalize(quote) + ' '
    if key in ' ' + normalize(text) + ' ':
        return True
    cells = [list(re.finditer(r'\S(?:.*?\S)?(?=\s{2,}|$)', line)) for line in text.splitlines()]
    for index, line in enumerate(cells):
        for cell in line:
            excerpt = [cell[0]]
            for next_line in cells[index + 1:index + 5]:
                nearest = min(next_line, key=lambda token: abs(token.start() - cell.start()), default=None)
                if nearest and abs(nearest.start() - cell.start()) <= 20:
                    excerpt.append(nearest[0])
            if key in ' ' + normalize(' '.join(excerpt)) + ' ':
                return True
    return False


def addon_notes(row, layout, text, checks):
    if not any(q['check'] == 'SOURCE_CROSSCHECK' and q['note'] == 'MATCH' for q in checks):
        return []
    if any(q['severity'] in {'REVIEW', 'BLOCKING'} and q['check'] != 'ADDON_OR_SURCHARGE' for q in checks):
        return []
    label = normalize(row['dishName'])
    own = []
    for cells, _ in layout:
        for index, cell in enumerate(cells):
            if normalize(cell) == label or normalize(cell).startswith(label + ' '):
                own.append(cell)
                if index + 1 < len(cells):
                    next_cell = cells[index + 1]
                    if ADDON.match(next_cell) or next_cell.casefold().startswith('with ice'):
                        own.append(next_cell)
    if not own or any(ADDON.search(value) for value in [row['dishName'], row['variantLabel'], *own]):
        return []
    notes = [part for part in row['scopeNote'].split(' | ') if ADDON.search(part)]
    return notes if all(quote_found(note, text) for note in notes) else []


def portion_review(flags, rows, checks, texts, included, images, tiers, excepted, visual,
                   text_unavailable=False, *, bound_menu_rows=None):
    accepted, proposals, decisions = [], [], {}
    seen = set()
    for flag in flags:
        if flag['flag'] != 'PORTION_PROPOSED':
            continue
        item = flag['rowRef']
        if item not in rows or item in seen:
            raise ValueError('PORTION_PROPOSED needs one flag per known itemId')
        seen.add(item)
        row = rows[item]
        fields = parse_note(flag['note'])
        page, quote = fields['evidencePage'], fields['evidenceQuote']
        text = texts.get(page, '')
        problems = sorted({q['check'] for q in checks[item]} & DISQUALIFY)
        wording = normalize(quote)
        weak_quote = (not wording or wording in {normalize(row['dishName']), normalize(row['variantLabel'])}
                      or not re.search(r'\b(?:with|served|single|individual|one|pax|portion|plate|person|and)\b|[,;&]', quote, re.I))
        if bound_menu_rows is None:
            valid_location = page == row['sourcePhoto'] and page in images
        else:
            # A previously validated web capture can bind the exact factual dish and section.
            # The physical path still requires a real page image and an independent quote.
            valid_location = bound_menu_rows.get(item) == (quote, fields['section'], page)
            weak_quote = not valid_location
        if (row['mealType'] != 'MAIN' or not valid_location
                or UNSUITABLE.search(' '.join((row['dishName'], row['variantLabel'], fields['section'], quote)))
                or problems or weak_quote):
            status, note = 'REJECTED_BY_CHECK', ', '.join(problems) or 'MEAL_SCOPE_OR_PAGE'
        elif item not in included:
            status, note = 'HELD_NOT_ELIGIBLE', 'Price row is held or excluded'
        elif bound_menu_rows is not None:
            status, note = 'PROPOSED', 'Dish and section match the retained factual menu row'
        elif quote_found(quote, text) or quote_found(quote, row['scopeNote'] + ' ' + row['variantLabel']):
            status, note = 'PROPOSED', 'Quote found'
        elif text.strip():
            status, note = 'REJECTED_BY_CHECK', 'EVIDENCE_NOT_FOUND'
        elif text_unavailable:
            status, note = 'REJECTED_BY_CHECK', 'PDF_TEXT_CHECK_UNAVAILABLE'
        else:
            status, note = 'VISUAL_ONLY', 'Inspect pack/' + page
        if item in visual and status != 'VISUAL_ONLY':
            raise ValueError('--portion-confirm-visual requires a VISUAL_ONLY item: ' + item)
        if item in excepted:
            decision = 'EXCEPT'
        elif status == 'REJECTED_BY_CHECK':
            decision = 'REJECTED'
        elif status == 'VISUAL_ONLY' and item not in visual:
            decision = 'VISUAL_PENDING'
        elif status == 'VISUAL_ONLY' or (status == 'PROPOSED' and fields['tier'] in tiers):
            decision = 'ACCEPT'
            accepted.append(item)
        else:
            decision = 'EXCEPT'
        decisions[item] = decision
        price = positive_price(row)
        proposals.append(dict(itemId=item, dishName=row['dishName'], priceRM=f'{Decimal(price) / 100:.2f}' if price else '',
                              variantLabel=row['variantLabel'], **fields, status=status, checkNote=note))
    if (excepted | visual) - seen or excepted & visual:
        raise ValueError('Portion overrides must name distinct proposed itemIds')
    return dict(proposals=proposals, decisions=decisions, tiers=sorted(tiers), accepted=accepted,
                excepted=sorted(excepted), visualConfirmed=sorted(visual))


def consolidate_conflicts(entries, by_item, rid, capture):
    groups = {}
    for entry in entries:
        if entry['check'] != 'PRICE_CONFLICT':
            continue
        refs = set(filter(None, [entry.get('sourceRef'), by_item.get(entry['itemId'], {}).get('sourceRef')]))
        refs.update(source_ref(rid, capture, page) for page in re.findall(r'([\w.-]+\.(?:png|jpe?g)):', entry['observations'], re.I))
        ref = entry['rowRef']
        item = ref.split(':', 2)[-1] if ref.startswith('PAGE:') else by_item.get(ref, {}).get('dishName', ref)
        if ref.startswith('PAGE:'):
            prefix, sep, rest = entry['observations'].partition(' | ')
            section = prefix if sep and ':' not in prefix else ''
            observations = rest if section else entry['observations']
            observation_text = ' | '.join(f'{item} — {section or "section unspecified"} — {part}'
                                          for part in observations.split(' | '))
        else:
            observation_text = entry['observations']
        key = (normalize(item), entry['observations'])
        group = groups.setdefault(key, dict(rowRef=ref, check='PRICE_CONFLICT', severity='BLOCKING',
                                           note='Conflicting listed prices', observations=observation_text,
                                           sourceRef='', itemIds=[]))
        group['sourceRef'] = ' | '.join(sorted(set(filter(None, group['sourceRef'].split(' | '))) | refs))
        if entry['itemId'] and entry['itemId'] not in group['itemIds']:
            group['itemIds'].append(entry['itemId'])
    return list(groups.values())


def prepare_batch(rid, work_dir=None, include=(), exclude=(), restaurants=None, *,
                  portion_tiers='A', portion_except=(), portion_confirm_visual=(), clear_addons=False):
    folder = outlet_folder(rid, work_dir)
    tiers = set(portion_tiers.split(','))
    if not tiers or tiers - {'A', 'B'}:
        raise ValueError('--portion-tiers requires A, B or A,B')
    if local_file(folder, 'approval.json').exists():
        raise ValueError('An approval receipt already exists; prepare in a fresh work folder')
    input_hashes = {name: digest(local_file(folder, name)) for name in INPUTS[:2]}
    rows = csv_rows(local_file(folder, 'candidate.csv'), FIELDS)
    flags = csv_rows(local_file(folder, 'flags.csv'), ('rowRef', 'flag', 'note'))
    pack_digests, capture = pack_hashes(folder, rid)
    source_date = capture.get('evidenceDate') or None
    retrieved = capture.get('retrievedAt') or capture.get('capturedAt') or ''
    age = freshness(source_date,retrieved) if source_date and retrieved else 'UNKNOWN'
    images, _, _ = load_pack(folder, rid)
    captured_pages = {entry['name'] for entry in page_files(capture)}
    texts, text_note = local_pdf_text(folder, rid, capture)
    layouts = {name: list(layout_cells(content)) for name, content in texts.items()}
    id_map = {row['itemId']: row for row in rows}
    if len(id_map) != len(rows) or any(not re.fullmatch(rid + r'-I\d{3,}', key) for key in id_map):
        raise ValueError('Candidate itemIds must be unique and belong to this restaurant')
    include, exclude = set(include), set(exclude)
    if (include | exclude) - id_map.keys() or include & exclude:
        raise ValueError('Overrides must name known, distinct candidate itemIds')
    quality, by_item, skipped = [], defaultdict(list), {}

    def add(ref, check, severity, note, observations=''):
        item = ref if ref in id_map else ''
        entry = dict(rowRef=ref, itemId=item, check=check, severity=severity, note=note,
                     observations=observations or (observation(id_map[item]) if item else ''))
        if entry not in quality:
            quality.append(entry)
            if item:
                by_item[item].append(entry)

    seen_flags = defaultdict(list)
    for flag in flags:
        ref, kind, note = (flag[key] for key in ('rowRef', 'flag', 'note'))
        parts = ref.split(':', 2)
        page_ref = len(parts) == 3 and parts[0] == 'PAGE' and parts[1] in captured_pages and bool(parts[2])
        if (kind not in ALLOWED_FLAGS or not note.strip()
                or (ref not in id_map and ref != 'PACK' and not page_ref)
                or (kind == 'NONE' and ref not in id_map)):
            raise ValueError('Invalid draft flag: ' + ref)
        seen_flags[ref].append(kind)
        if kind == 'PRICE_UNCLEAR':
            check, observations = flag_observations(ref, note)
            if page_ref and check == 'PRICE_CONFLICT':
                section = printed_section(texts.get(parts[1], ''), parts[2])
                if section:
                    observations = section + ' | ' + observations
            add(ref, check, 'BLOCKING', note, observations)
            if ref not in id_map:
                skipped[ref] = source_ref(rid, capture, parts[1]) if page_ref else ''
            if page_ref:
                page_names = {parts[1]}
                if check == 'PRICE_CONFLICT':
                    page_names.update(name for name in captured_pages if name + ':' in observations)
                for row in rows:
                    if row['sourcePhoto'] in page_names and normalize(row['dishName']) == normalize(parts[2]):
                        add(row['itemId'], check, 'BLOCKING', note, observations)
        elif kind in FLAG_CHECK:
            add(ref, FLAG_CHECK[kind], 'REVIEW', note)
    if any(not seen_flags[item] or ('NONE' in seen_flags[item] and len(seen_flags[item]) != 1) for item in id_map):
        raise ValueError('Each candidate row needs review flags or exactly one NONE flag')

    # Run the unchanged draft validator. Classify its row-local problems instead
    # of discarding the rest of the batch. Duplicate identity is handled below.
    with tempfile.TemporaryDirectory(prefix='batch-photos-') as directory:
        adapter = Path(directory)
        menu = adapter / rid / 'menu'
        menu.mkdir(parents=True)
        for name, (_, body) in images.items():
            (menu / name).write_bytes(body)
        errors = validate(local_file(folder, 'candidate.csv'), restaurants or ROOT / 'data/restaurants.txt', adapter, draft=True)
    for error in errors:
        match = re.fullmatch(r'row (\d+): (.*)', error)
        if not match or not 0 <= int(match[1]) - 2 < len(rows):
            raise ValueError(error)
        note = match[2]
        if note.startswith(('priceSen must', 'sourcePhoto must', 'duplicate dishId')):
            continue
        add(rows[int(match[1]) - 2]['itemId'], 'INVALID_ROW', 'BLOCKING', note)

    groups, identities, meal_prices = defaultdict(list), defaultdict(list), defaultdict(list)
    for row in rows:
        text = ' '.join(row[field] for field in ('dishName', 'variantLabel', 'scopeNote'))
        price = positive_price(row)
        ref = row['itemId']
        if WEIGHT.search(text):
            add(ref, 'PER_WEIGHT', 'BLOCKING', 'Printed unit rate, not a fixed item price')
        if re.search(r'\bmarket\s+price\b', text + ' ' + row['priceSen'], re.I):
            add(ref, 'MARKET_PRICE', 'BLOCKING', 'Market price has no fixed amount')
        elif not price or price > 200000:
            add(ref, 'UNREADABLE', 'BLOCKING', 'Missing or invalid positive integer sen amount')
        if row['sourcePhoto'] not in images or row['sourceRef'] != source_ref(rid, capture, row['sourcePhoto']):
            add(ref, 'MISSING_EVIDENCE', 'BLOCKING', 'Missing verified page image or incorrect capture reference')
        if capture.get('menuKind')!='DINE_IN':
            add(ref, 'REFERENCE_ONLY', 'BLOCKING', 'Only dine-in prices may enter the priced batch')
        if age=='STALE':
            add(ref, 'STALE', 'REVIEW', 'Evidence older than six months needs corroboration or owner review')
        if row['sourceType'] in {'INDEPENDENT_WEBSITE','INDEPENDENT_MENU'} and (
                age in {'UNKNOWN','INVALID_DATE'} or not capture.get('sourceUrl') or not retrieved
                or capture.get('sourceClass')!='INDEPENDENT' or capture.get('branchApplicability')!='OUTLET_CONFIRMED'):
            add(ref,'INDEPENDENT_EVIDENCE','BLOCKING','Independent evidence needs a dated reviewed capture for the matched outlet')
        if (row['restaurantId'] != rid or not re.fullmatch(rid + r'-D\d{3,}', row['dishId'])
                or row['verifiedBy'] or row['verifiedDate'] or row['scope'] != 'OUTLET'):
            add(ref, 'INVALID_ROW', 'BLOCKING', 'Expected an unverified draft row for this outlet only')
        if PROMO.search(text) or row['promoUntil'] or row['isPromo'].casefold() in {'y', 'true'}:
            add(ref, 'PROMO_OR_CONDITIONAL', 'REVIEW', 'Promotional or conditional wording')
        if ADDON.search(text):
            add(ref, 'ADDON_OR_SURCHARGE', 'REVIEW', 'Additional charge or add-on wording; base price unchanged')
        if (SHARING.search(text) or row['portionClass'] == 'SHARING'
                or (row['portionClass'] == 'STANDARD_SINGLE' and row['portionEvidence'] not in SINGLE_EVIDENCE)):
            add(ref, 'SHARING', 'REVIEW', 'Sharing wording or inadequate single-serving evidence')
        if (row['portionClass'], row['portionEvidence'], row['servesPeople']) != ('UNKNOWN', 'NONE', ''):
            add(ref, 'INVALID_ROW', 'BLOCKING', 'Batch rows require original UNKNOWN/NONE without stated serving count')
        context = row['scopeNote'].split(' | ', 1)[0]
        context = context if context.isupper() else ''
        groups[(normalize(row['dishName']), normalize(row['variantLabel']), row['mealType'], normalize(context))].append(row)
        identities[(row['dishId'], row['variantLabel'])].append(row)
        if price and not any(item['severity'] == 'BLOCKING' for item in by_item[ref]):
            meal_prices[row['mealType']].append(price)
    medians = {meal: median(prices) for meal, prices in meal_prices.items()}
    for group in (*groups.values(), *identities.values()):
        if len(group) < 2:
            continue
        prices = {price for row in group if (price := positive_price(row)) is not None}
        conflict = len(prices) > 1
        for row in group:
            add(row['itemId'], 'PRICE_CONFLICT' if conflict else 'DUPLICATE',
                'BLOCKING' if conflict else 'REVIEW',
                'Different prices in the same dish context' if conflict else 'Repeated dish and variant',
                ' | '.join(f'{observation(item)} [{item["scopeNote"].split(" | ", 1)[0]}]' for item in group))
    if not texts:
        add('PACK', 'SOURCE_CROSSCHECK', 'INFO', 'NO_TEXT_LAYER', text_note)
    for row in rows:
        ref, price = row['itemId'], positive_price(row)
        middle = medians.get(row['mealType'])
        if price and (price < 100 or price > 30000 or (middle and (price >= 10 * middle or price * 10 <= middle))):
            add(ref, 'SUSPICIOUS_PRICE', 'REVIEW', f'Outside bounds or 10× from mealType median ({middle} sen)')
        if texts and price:
            values = text_prices(row, layouts.get(row['sourcePhoto'], ()))
            outcome = 'NOT_FOUND' if not values else 'MATCH' if values == {price} else 'MISMATCH'
            found = ', '.join(f'RM{Decimal(value) / 100:.2f}' for value in sorted(values))
            add(ref, 'SOURCE_CROSSCHECK', 'REVIEW' if outcome == 'MISMATCH' else 'INFO', outcome,
                observation(row) + (f' | PDF {row["sourcePhoto"]}: {found}' if found else ''))

    included, excluded, held = [], [], []
    cleared_addons = defaultdict(list)
    for ref in id_map:
        blocked = [entry for entry in by_item[ref] if entry['severity'] == 'BLOCKING']
        review = [entry for entry in by_item[ref] if entry['severity'] == 'REVIEW']
        row = id_map[ref]
        if clear_addons and any(entry['check'] == 'ADDON_OR_SURCHARGE' for entry in review):
            notes = addon_notes(row, layouts.get(row['sourcePhoto'], ()), texts.get(row['sourcePhoto'], ''), by_item[ref])
            if notes and ref not in exclude:
                review = [entry for entry in review if entry['check'] != 'ADDON_OR_SURCHARGE']
                cleared_addons[' | '.join(notes)].append(ref)
                add(ref, 'ADDON_CLEARED', 'INFO', 'PDF base price matched; scoped add-on note preserved')
        if ref in exclude:
            add(ref, 'OWNER_EXCLUDE', 'REVIEW', 'Owner selected --exclude')
            review.append(by_item[ref][-1])
        uncleared_addon = clear_addons and any(entry['check'] == 'ADDON_OR_SURCHARGE' for entry in review)
        if blocked or ((review and ref not in include) or ref in exclude or uncleared_addon):
            target = excluded if blocked else held
            target.append(dict(itemId=ref, reasons=blocked or review))
        else:
            included.append(ref)
    for group in identities.values():
        if sum(row['itemId'] in included for row in group) > 1:
            raise ValueError('Choose at most one item from a duplicate dishId and variant')

    note_path = local_file(folder, 'charge_notes.txt')
    note_bytes = note_path.read_bytes() if note_path.is_file() else None
    unresolved = [dict(rowRef=entry['rowRef'], sourceRef=skipped.get(entry['rowRef'], ''), **{
        key: entry[key] for key in ('check', 'severity', 'note', 'observations')})
        for entry in quality if not entry['itemId'] and entry['severity'] != 'INFO']
    conflicts = consolidate_conflicts([dict(entry, sourceRef=skipped.get(entry['rowRef'], '')) for entry in quality],
                                     id_map, rid, capture)
    unresolved = [entry for entry in unresolved if entry['check'] != 'PRICE_CONFLICT'] + conflicts
    draft = profile_draft(rid, capture, (note_bytes or b'').decode('utf-8-sig'), bool(excluded or held or unresolved))
    encoded = csv_bytes(QUALITY_FIELDS, quality)
    portions = portion_review(flags, id_map, by_item, texts, set(included), images, tiers,
                              set(portion_except), set(portion_confirm_visual),
                              text_note == 'pdftotext is unavailable' and any(
                                  entry['name'].lower().endswith('.pdf') for entry in capture['files']))
    portion_csv = csv_bytes(PORTION_FIELDS, portions['proposals'])
    if input_hashes != {name: digest(local_file(folder, name)) for name in INPUTS[:2]}:
        raise ValueError('Draft changed during preparation; retry')
    body = dict(restaurantId=rid, createdAtUtc=datetime.now(timezone.utc).isoformat(),
                sha256=dict(input_hashes, **{'quality_flags.csv': hashlib.sha256(encoded).hexdigest(),
                                             'portion_proposals.csv': hashlib.sha256(portion_csv).hexdigest(),
                                             'charge_notes.txt': hashlib.sha256(note_bytes).hexdigest() if note_bytes is not None else None}),
                packSha256=pack_digests, included=included, excluded=excluded, held=held,
                overrides=dict(include=sorted(include), exclude=sorted(exclude)), outletProfile=draft,
                menuSourceDate=source_date, staleness=age if source_date else None, branchApplicability=capture.get('branchApplicability'),
                unresolved=unresolved, portions=portions, clearAddons=clear_addons, clearedAddons=dict(cleared_addons))
    media_files = media_inputs(folder)
    if media_files:
        body['mediaFiles'] = media_files
    manifest = dict(body, confirmationToken=token_for(body))
    replace_outputs(folder, {'quality_flags.csv': encoded, 'portion_proposals.csv': portion_csv,
                             'batch_manifest.json': json_bytes(manifest)})
    return manifest, id_map, quality


def print_summary(manifest, rows, quality, work_dir=None):
    included = manifest['included']
    pages, meal = defaultdict(list), defaultdict(Counter)
    for item in included:
        pages[rows[item]['sourcePhoto']].append(item)
        meal[rows[item]['mealType']]['INCLUDED'] += 1
    for name in ('excluded', 'held'):
        for entry in manifest[name]:
            meal[rows[entry['itemId']]['mealType']][name.upper()] += 1
    print(f'{len(included)} INCLUDED, {len(manifest["excluded"])} EXCLUDED, '
          f'{len(manifest["held"])} HELD, {len(manifest["unresolved"])} unresolved source flags')
    print('Quality checks:', ', '.join(f'{kind}={count}' for kind, count in sorted(Counter(
        q['check'] + ('/' + q['note'] if q['check'] == 'SOURCE_CROSSCHECK' else '') for q in quality).items())))
    for kind, counts in sorted(meal.items()):
        print(kind, *(f'{status}={counts[status]}' for status in ('INCLUDED', 'EXCLUDED', 'HELD')))
    for page, ids in sorted(pages.items()):
        print('INCLUDED', page, ' '.join(ids))
    for name in ('excluded', 'held'):
        for entry in manifest[name]:
            print(name.upper(), entry['itemId'], ' | '.join(dict.fromkeys(
                f'{reason["check"]} ({reason["note"]})' for reason in entry['reasons'])))
    for entry in manifest['unresolved']:
        print('UNRESOLVED', entry['rowRef'], entry['check'], entry['observations'])
    for note, ids in manifest['clearedAddons'].items():
        prices = [Decimal(rows[item]['priceSen']) / 100 for item in ids]
        print(f'ADDON CLEARED {note} | RM{min(prices):.2f}–{max(prices):.2f} | {len(ids)} MATCH |', ' '.join(ids))
    print('Item | dish | RM | tier | quote | uncertainty | proposal status / decision')
    for row in manifest['portions']['proposals']:
        print(' | '.join(row[key] for key in ('itemId', 'dishName', 'priceRM', 'tier', 'evidenceQuote', 'uncertainty', 'status')),
              manifest['portions']['decisions'][row['itemId']], row['checkNote'])
    profile = manifest['outletProfile']
    print('Draft profile:', *(f'{key}={value or "(blank)"}' for key, value in profile.items() if key != 'note'))
    print('Quoted charge evidence:\n' + profile['note'])
    suffix = f' --work-dir {shlex.quote(str(work_dir))}' if work_dir else ''
    print(f'Owner command: python tools/collection/approve_batch.py {manifest["restaurantId"]} '
          f'--reviewer "<name>" --confirm {manifest["confirmationToken"]}{suffix}')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('restaurantId', nargs='?')
    parser.add_argument('--collective', nargs='+', metavar='RESTAURANT_ID')
    parser.add_argument('--exclude-outlet', action='append', default=[])
    parser.add_argument('--supplement-stage', type=Path)
    parser.add_argument('--work-dir', type=Path)
    parser.add_argument('--include', nargs='+', default=[])
    parser.add_argument('--exclude', nargs='+', default=[])
    parser.add_argument('--portion-tiers', default='A')
    parser.add_argument('--portion-except', nargs='+', default=[])
    parser.add_argument('--portion-confirm-visual', nargs='+', default=[])
    parser.add_argument('--clear-addons', action='store_true')
    args = parser.parse_args()
    try:
        if args.supplement_stage:
            if args.collective or args.restaurantId or args.exclude_outlet:
                parser.error('Choose only one batch input')
            manifest = prepare_supplements(args.supplement_stage, ROOT/'data/restaurants.txt')
            print('Facts supplement batch token', manifest['confirmationToken'])
            return
        if args.collective:
            if args.restaurantId or args.include or args.exclude or args.portion_except or args.portion_confirm_visual or args.clear_addons or args.portion_tiers != 'A':
                parser.error('Choose a collective manifest or an individual review')
            manifest = prepare_collective(args.collective, args.exclude_outlet, args.work_dir)
            print('Collective batch token', manifest['confirmationToken'])
            return
        if not args.restaurantId or args.exclude_outlet:
            parser.error('Choose restaurantId or --collective')
        print_summary(*prepare_batch(args.restaurantId, args.work_dir, args.include, args.exclude,
                                     portion_tiers=args.portion_tiers, portion_except=args.portion_except,
                                     portion_confirm_visual=args.portion_confirm_visual, clear_addons=args.clear_addons), args.work_dir)
    except (OSError, ValueError, KeyError, TypeError, csv.Error) as error:
        parser.exit(1, f'Preparation failed: {error}\n')


if __name__ == '__main__':
    main()
