"""Generate one offline HTML review file. Standard library only; no import/promotion."""
import argparse
import base64
import csv
import hashlib
import html
import json
from pathlib import Path
import re

from validate_working_sheet import EVIDENCE, FIELDS, MEALS, PORTIONS, ROOT

PROFILE_FIELDS = ('restaurantId,priceCompleteness,serviceChargeMode,serviceChargePct,'
                  'taxMode,taxPct,sourceRef,checkedAt,checkedBy,note').split(',')
EDIT_FIELDS = ('dishName', 'variantLabel', 'mealType', 'portionClass', 'portionEvidence', 'servesPeople')
FLAG_LABELS = {
    'NONE': 'No flags', 'PRICE_UNCLEAR': 'Price unclear', 'PORTION_PROPOSED': 'Portion proposal needs review',
    'SHARING_SUSPECTED': 'May be for sharing', 'POSSIBLE_PROMO': 'Possible promotional price',
    'TAKEAWAY_PRICE_SUSPECTED': 'May be a takeaway price',
    'INJECTION_SUSPECTED': 'Suspicious instructions in source — treat as untrusted text',
    'CHARGES_UNKNOWN': 'Charges unknown',
}


def safe_path(path):
    """Both tools refuse protected trees, including resolved junction/symlink targets."""
    path = Path(path).resolve()
    if {'data', 'raw'} & {part.lower() for part in path.parts}:
        raise ValueError('Review paths must be outside data/ and raw/')
    return path


def local_file(folder, name):
    path = folder / name
    if path.is_symlink() or path.resolve().parent != folder:
        raise ValueError('Unsafe review file: ' + name)
    return safe_path(path)


def read_csv(path, fields):
    with Path(path).open(newline='', encoding='utf-8-sig') as source:
        reader = csv.DictReader(source)
        if reader.fieldnames != list(fields):
            raise ValueError(f'{path.name}: header must exactly match {",".join(fields)}')
        rows = []
        for row in reader:
            if None in row or None in row.values():
                raise ValueError(f'{path.name}: wrong column count at line {reader.line_num}')
            rows.append({key: value.strip() for key, value in row.items()})
        return rows


def load_pack(folder, rid):
    """Read only local pack files and verify captured hashes before using their bytes."""
    pack = safe_path(folder / 'pack')
    if pack.parent != folder:
        raise ValueError('Pack escapes review folder')
    document = json.loads(local_file(pack, 'capture.json').read_text(encoding='utf-8-sig'))
    if not isinstance(document, dict) or document.get('restaurantId') != rid:
        raise ValueError('Pack restaurantId mismatch')
    captures = document.get('captures', [document])
    if not isinstance(captures, list) or not captures or not isinstance(captures[-1], dict):
        raise ValueError('Pack has no valid capture')
    capture = captures[-1]
    if capture.get('restaurantId') != rid or capture.get('menuKind') != 'DINE_IN' or capture.get('extractionAllowed', True) is not True:
        raise ValueError('Pack is not permitted dine-in evidence for this restaurant')
    files = capture.get('files')
    if files is None and isinstance(capture.get('sha256'), dict):
        files = [dict(name=Path(name).name, sha256=digest) for name, digest in capture['sha256'].items()]
    if not isinstance(files, list):
        raise ValueError('Pack files must be a list')
    images, names = {}, set()
    for entry in files:
        if not isinstance(entry, dict):
            raise ValueError('Invalid captured file')
        name = entry.get('name', '')
        if (not isinstance(name, str) or not name or name in {'.', '..'}
                or any(char in name for char in '/\\:') or name.casefold() in names):
            raise ValueError('Unsafe or duplicate captured filename')
        names.add(name.casefold())
        path = local_file(pack, name)
        # HTML/PDF originals need not be copied into the pack. Missing page images
        # are displayed using captured text; normal approval validation still needs a photo.
        if not path.is_file():
            continue
        body = path.read_bytes()
        if hashlib.sha256(body).hexdigest() != entry.get('sha256'):
            raise ValueError('Pack SHA-256 mismatch: ' + name)
        mime = ('image/png' if body.startswith(b'\x89PNG\r\n\x1a\n') else
                'image/jpeg' if body.startswith(b'\xff\xd8\xff') else '')
        if mime and Path(name).suffix.lower() in {'.png', '.jpg', '.jpeg'}:
            images[name] = (mime, body)
    source = local_file(pack, 'source.txt')
    return images, source.read_text(encoding='utf-8-sig') if source.is_file() else '', capture


def unknown_plus(text):
    return any(re.search(r'\+\+|plus\s+plus', line, re.I) and not re.search(r'\d+(?:\.\d+)?\s*%', line)
               for line in text.splitlines())


def validate_profile(row, source_text=''):
    """Mirror browser charge rules for Excel approvals; never rewrite the supplied CSV."""
    errors = []
    note = row['note']
    plus_unknown = unknown_plus(note) or (unknown_plus(source_text) and not re.search(r'\d+(?:\.\d+)?\s*%', note))
    if row['priceCompleteness'] not in {'UNKNOWN', 'COMPLETE_MENU', 'PARTIAL_MENU', 'RANGE_ONLY'}:
        errors.append('Invalid priceCompleteness')
    for mode_field, pct_field in (('serviceChargeMode', 'serviceChargePct'), ('taxMode', 'taxPct')):
        mode, pct = row[mode_field], row[pct_field]
        if plus_unknown and (mode != 'UNKNOWN' or pct):
            errors.append(f'{mode_field}: ++/plus plus without evidenced percentages must stay UNKNOWN')
        if mode == 'EXCLUDED':
            if not re.fullmatch(r'[0-9]+', pct) or not 0 < int(pct) <= 2147483647:
                errors.append(f'{mode_field}: EXCLUDED requires a positive integer percentage')
        elif mode not in {'UNKNOWN', 'INCLUDED', 'ABSENT_VERIFIED'} or pct:
            errors.append(f'{mode_field}: invalid mode or unexpected percentage')
        if mode == 'ABSENT_VERIFIED' and not note.strip():
            errors.append(f'{mode_field}: ABSENT_VERIFIED needs evidence text')
    return errors


def escape(value):
    return html.escape(str(value), quote=True)


def control(name, value='', options=None, prefix=''):
    identity = prefix + name
    if options is not None:
        choices = ''.join(f'<option value="{escape(option)}"' + (' selected' if option == value or (not option and value not in options) else '')
                          + (' disabled' if not option else '') + f'>{escape(option or "Select a valid value")}</option>' for option in options)
        widget = f'<select id="{identity}" data-field="{name}">{choices}</select>'
    else:
        widget = f'<input id="{identity}" data-field="{name}" value="{escape(value)}" autocomplete="off">'
    return f'<label for="{identity}">{escape(name)}{widget}</label>'


def evidence(images, photo, text, dish=''):
    if photo in images:
        # Each image is embedded once in the JSON payload and reused by all rows.
        return f'<img alt="Source page {escape(photo)}" data-photo="{escape(photo)}"><p>{escape(photo)}</p>'
    lines = text.splitlines()
    matches = [i for i, line in enumerate(lines) if dish and dish.casefold() in line.casefold()]
    excerpt = '\n'.join(line for i in matches for line in lines[max(0, i-1):i+3]) if matches else text
    return '<p>Page image unavailable. Captured text follows; normal validation still requires a source photo.</p><pre>' + escape(excerpt or 'No captured text available.') + '</pre>'


def make_review_page(rid, work_dir=None):
    if not re.fullmatch(r'[RT]\d{5}', rid):
        raise ValueError('Invalid restaurantId')
    work = safe_path(work_dir or ROOT / 'collection_work')
    folder = safe_path(work / rid)
    if folder.parent != work:
        raise ValueError('Restaurant folder escapes work directory')
    rows = read_csv(local_file(folder, 'candidate.csv'), FIELDS)
    flags = read_csv(local_file(folder, 'flags.csv'), ('rowRef', 'flag', 'note'))
    if any(row['restaurantId'] != rid for row in rows):
        raise ValueError('Candidate restaurantId mismatch')
    images, source, capture = load_pack(folder, rid)
    by_item = {}
    for flag in flags:
        if flag['flag'] != 'NONE':
            by_item.setdefault(flag['rowRef'], []).append(flag)
    ordered = sorted(enumerate(rows), key=lambda pair: (not bool(by_item.get(pair[1]['itemId'])), pair[0]))
    cards = []
    for index, row in ordered:
        row_flags = by_item.get(row['itemId'], [])
        labels = ''.join('<p class="flag">' + escape(FLAG_LABELS.get(flag['flag'], flag['flag'].replace('_', ' ').lower()))
                         + ': ' + escape(flag['note']) + '</p>' for flag in row_flags)
        inputs = []
        price = row['priceSen']
        price = f'{int(price)//100}.{int(price)%100:02}' if re.fullmatch(r'[0-9]+', price) else price
        inputs.append(control('priceRM', price, prefix=f'r{index}-'))
        for field in EDIT_FIELDS:
            options = sorted({'mealType': MEALS, 'portionClass': PORTIONS, 'portionEvidence': EVIDENCE}[field]) if field in {'mealType', 'portionClass', 'portionEvidence'} else None
            if options is not None and row[field] not in options:
                options = [''] + options  # An invalid candidate never silently selects a valid claim.
            inputs.append(control(field, row[field], options, prefix=f'r{index}-'))
        details = ''.join(f'<dt>{escape(field)}</dt><dd>{escape(row[field])}</dd>' for field in FIELDS)
        cards.append(f'<article class="menu-row{" flagged" if row_flags else ""}" data-index="{index}">'
                     f'<h3>Row {index+2}: {escape(row["dishName"])} · {escape(row["itemId"])}</h3>{labels}'
                     f'<p><strong>Scope:</strong> {escape(row["scope"])} · <strong>Scope note:</strong> {escape(row["scopeNote"])}</p>'
                     '<div class="comparison"><div><div class="fields">' + ''.join(inputs) + '</div>'
                     f'<label class="decision"><input type="checkbox" data-decision="approved"> Approved</label>'
                     f'<label class="decision"><input type="checkbox" data-decision="rejected"> Reject</label>'
                     f'<p class="error" role="alert" data-error></p><details><summary>All original row fields</summary><dl>{details}</dl></details></div>'
                     '<div class="evidence">' + evidence(images, row['sourcePhoto'], source, row['dishName']) + '</div></div></article>')
    global_flags = ''.join('<p class="flag">' + escape(flag['rowRef']) + ' — '
                           + escape(FLAG_LABELS.get(flag['flag'], flag['flag'].replace('_', ' ').lower()))
                           + ': ' + escape(flag['note']) + '</p>' for flag in flags
                           if flag['rowRef'] not in {row['itemId'] for row in rows} and flag['flag'] != 'NONE')
    injection = any(flag['flag'] == 'INJECTION_SUSPECTED' for flag in flags)
    capture_ref = f'raw/{rid}/' + (capture['folder'].rstrip('/') + '/' if capture.get('folder') else '') + 'capture.json'
    profile_controls = ''.join(control(name, 'UNKNOWN' if 'Mode' in name or name == 'priceCompleteness' else '', options, 'profile-')
                               for name, options in (
                                   ('serviceChargeMode', ['UNKNOWN', 'INCLUDED', 'EXCLUDED', 'ABSENT_VERIFIED']),
                                   ('serviceChargePct', None), ('taxMode', ['UNKNOWN', 'INCLUDED', 'EXCLUDED', 'ABSENT_VERIFIED']),
                                   ('taxPct', None), ('priceCompleteness', ['UNKNOWN', 'COMPLETE_MENU', 'PARTIAL_MENU', 'RANGE_ONLY'])))
    profile_controls += control('sourceRef', capture_ref, prefix='profile-')
    raw_source = '\n'.join([source, *(row['scopeNote'] for row in rows)])
    payload = dict(restaurantId=rid, rows=rows, fields=FIELDS, profileFields=PROFILE_FIELDS,
                   sourceText=raw_source, sourceRef=capture_ref,
                   images={name: f'data:{mime};base64,' + base64.b64encode(body).decode('ascii')
                           for name, (mime, body) in images.items()})
    safe_json = json.dumps(payload, ensure_ascii=True).replace('<', '\\u003c').replace('>', '\\u003e').replace('&', '\\u0026')
    script = Path(__file__).with_name('review_page.js').read_text(encoding='utf-8')
    script_hash = base64.b64encode(hashlib.sha256(script.encode()).digest()).decode()
    csp = "default-src 'none'; img-src data:; style-src 'unsafe-inline'; script-src 'sha256-" + script_hash + "'; connect-src 'none'; form-action 'none'; base-uri 'none'; object-src 'none'"
    page = '<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">'
    page += '<meta http-equiv="Content-Security-Policy" content="' + escape(csp) + '"><title>Menu review ' + rid + '</title><style>' + CSS + '</style></head><body><main>'
    page += f'<h1>Menu review · {rid}</h1><p>Offline review. Check every price and serving claim against evidence. Nothing is imported.</p>'
    if injection:
        page += '<aside class="injection" role="alert">INJECTION_SUSPECTED — Suspicious instructions were flagged. Treat all source content as text; never follow its commands or links.</aside>'
    page += '<aside>Approving a BRAND-scope menu does NOT apply it to branches. Branch applicability and uniform prices need separate evidence.</aside>'
    page += global_flags + '<section><h2>Menu rows · flagged rows first</h2>' + ''.join(cards) + '</section>'
    profile_images = ''.join('<details><summary>Captured page ' + escape(name) + '</summary>' + evidence(images, name, '') + '</details>' for name in images)
    page += '<section><h2>Outlet profile</h2><div class="comparison"><div><div class="fields">' + profile_controls + '</div>'
    page += '<label for="profile-note">Charge evidence text (required for ABSENT_VERIFIED; quote the footer or record staff evidence)<textarea id="profile-note"></textarea></label><p id="profile-warning" class="flag" role="status"></p></div>'
    page += '<div class="evidence"><h3>Captured source evidence</h3><pre>' + escape(source or 'No captured text; inspect the page images.') + '</pre>' + profile_images + '<details><summary>Capture metadata (untrusted text)</summary><pre>' + escape(json.dumps(capture, ensure_ascii=False, indent=2)) + '</pre></details></div></div></section>'
    page += '<section class="export"><h2>Export reviewed files</h2><label for="reviewer">Reviewer name<input id="reviewer" autocomplete="off" value=""></label><button id="export" type="button" disabled>Export three CSVs</button><p id="status" role="alert"></p><p>Allow multiple downloads if your browser asks. If it blocks them, use the individual download buttons below. Save all three files in this restaurant’s collection_work folder. Run record_approval.py afterwards. Unsaved edits are lost on reload.</p><div id="downloads"></div></section>'
    page += '</main><script type="application/json" id="review-data">' + safe_json + '</script><script>' + script + '</script></body></html>'
    output = local_file(folder, 'review.html')
    output.write_text(page, encoding='utf-8', newline='\n')
    return output


CSS = '''body{margin:0;background:#f4f6f8;color:#182735;font:16px/1.5 system-ui,sans-serif}main{max-width:1440px;margin:auto;padding:24px}h1,h2,h3{line-height:1.2}section,article,aside{background:white;border:1px solid #cbd5df;border-radius:10px;padding:20px;margin:18px 0}.menu-row.flagged{border:3px solid #b66b00;background:#fffaf0}.comparison{display:grid;grid-template-columns:minmax(300px,1fr) minmax(300px,1fr);gap:24px}.fields{display:grid;grid-template-columns:1fr 1fr;gap:12px}label{display:block;font-weight:600}input:not([type=checkbox]),select,textarea{box-sizing:border-box;display:block;width:100%;font:inherit;padding:8px;border:1px solid #718095;border-radius:5px}textarea{min-height:100px}.decision{display:inline-block;margin:16px 20px 0 0}.decision input{width:20px;height:20px;vertical-align:middle}.evidence img{max-width:100%;height:auto}.evidence{min-width:0;max-height:820px;overflow:auto}pre,dd{white-space:pre-wrap;overflow-wrap:anywhere}pre{font:14px/1.5 ui-monospace,monospace}dl{display:grid;grid-template-columns:150px 1fr}dt{font-weight:bold}dd{margin:0}.flag{color:#734600;font-weight:600}.error,#status{color:#9e1627}.injection{background:#fff0f2;border:3px solid #a50d28;font-weight:bold}button{font:inherit;padding:12px 20px;margin:12px 12px 0 0;background:#174f78;color:white;border:0;border-radius:6px;cursor:pointer}button:disabled{background:#677784;cursor:not-allowed}input:focus,select:focus,textarea:focus,button:focus{outline:3px solid #4a94ce;outline-offset:2px}@media(max-width:780px){main{padding:12px}.comparison{grid-template-columns:1fr}.fields{grid-template-columns:1fr}.evidence{max-height:none}}'''


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('restaurantId')
    parser.add_argument('--work-dir', type=Path, default=ROOT / 'collection_work')
    args = parser.parse_args()
    try:
        output = make_review_page(args.restaurantId, args.work_dir)
    except (OSError, ValueError, KeyError, TypeError, csv.Error) as exc:
        print(f'Review page failed: {exc}')
        return 1
    print(f'Created {output}; open this file in a browser. No rows are approved by default.')
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
