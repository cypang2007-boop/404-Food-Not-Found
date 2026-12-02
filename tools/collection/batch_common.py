"""Local paths and exact-byte bindings shared by batch preparation and approval."""
import csv
import hashlib
import json
import os
from pathlib import Path
import re
import tempfile

from make_review_page import ROOT, load_pack, local_file, safe_path

INPUTS = ('candidate.csv', 'flags.csv', 'quality_flags.csv', 'portion_proposals.csv')
QUALITY_FIELDS = ('rowRef', 'itemId', 'check', 'severity', 'note', 'observations')
EXCEPTION_FIELDS = ('itemId', 'rowRef', 'exceptionType', 'observations', 'sourceRef', 'status', 'ownerNote')
METHOD = 'OWNER_BATCH_CONFIRMATION'
ATTESTATION = ('Owner attests prior review outside this tool; per-row decisions were not '
               'recorded in the tool; no per-row verification is claimed.')


def outlet_folder(rid, work_dir=None):
    if not re.fullmatch(r'[RT]\d{5}', rid):
        raise ValueError('Invalid restaurantId')
    work = safe_path(work_dir or ROOT / 'collection_work')
    folder = safe_path(work / rid)
    if folder.parent != work or folder.name != rid or not folder.is_dir():
        raise ValueError('Missing or unsafe restaurant work folder')
    return folder


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def json_bytes(value):
    return (json.dumps(value, ensure_ascii=False, sort_keys=True, indent=2) + '\n').encode('utf-8')


def token_for(body):
    return hashlib.sha256(json_bytes(body)).hexdigest()[:12]


def csv_rows(path, fields):
    # Preserve the original cell strings, including priceSen, through approval.
    with path.open(encoding='utf-8-sig', newline='') as source:
        reader = csv.DictReader(source)
        if reader.fieldnames != list(fields):
            raise ValueError(f'{path.name}: incorrect CSV header')
        rows = list(reader)
    if any(None in row or None in row.values() for row in rows):
        raise ValueError(f'{path.name}: incorrect CSV column count')
    return rows


def write_csv(path, fields, rows):
    with path.open('x', encoding='utf-8', newline='') as output:
        writer = csv.DictWriter(output, fields, lineterminator='\n')
        writer.writeheader()
        writer.writerows(rows)


def replace_outputs(folder, outputs):
    # The manifest is published last. An interrupted preparation fails the hashes.
    with tempfile.TemporaryDirectory(dir=folder, prefix='prepare-') as work:
        work = Path(work)
        for name, value in outputs.items():
            (work / name).write_bytes(value)
        for name in outputs:
            os.replace(work / name, local_file(folder, name))


def pack_hashes(folder, rid):
    images, _, capture = load_pack(folder, rid)
    pack = safe_path(folder / 'pack')
    return {name: digest(local_file(pack, name)) for name in ('capture.json', *sorted(images))}, capture


def verify_manifest(folder, rid, token):
    path = local_file(folder, 'batch_manifest.json')
    content = path.read_bytes()
    manifest = json.loads(content)
    body = {key: value for key, value in manifest.items() if key != 'confirmationToken'}
    if (content != json_bytes(manifest) or manifest['confirmationToken'] != token
            or token_for(body) != token or manifest['restaurantId'] != rid):
        raise ValueError('Wrong confirmation token or changed batch manifest')
    for name in (*INPUTS, 'charge_notes.txt'):
        path = local_file(folder, name)
        actual = digest(path) if path.is_file() else None
        if actual != manifest['sha256'][name]:
            raise ValueError('Stale batch: changed ' + name)
    if pack_hashes(folder, rid)[0] != manifest['packSha256']:
        raise ValueError('Stale batch: changed pack evidence')
    return manifest


def collective_entries(ids, work_dir=None):
    entries = {}
    for rid in sorted(ids):
        folder = outlet_folder(rid, work_dir)
        path = local_file(folder, 'batch_manifest.json')
        token = json.loads(path.read_bytes())['confirmationToken']
        manifest = verify_manifest(folder, rid, token)
        if not manifest['included'] or local_file(folder, 'approval.json').exists():
            raise ValueError(f'{rid}: no eligible rows or approval already exists')
        entries[rid] = dict(token=token, manifestSha256=digest(path))
    return entries


def prepare_collective(ids, excluded, work_dir=None):
    selected = sorted(set(ids) - set(excluded))
    if len(ids) != len(set(ids)) or set(excluded) - set(ids) or not selected:
        raise ValueError('Choose unique outlet IDs and leave at least one outlet included')
    work = safe_path(work_dir or ROOT / 'collection_work')
    body = dict(format='collection-batch.v1', outlets=collective_entries(selected, work), excluded=sorted(set(excluded)))
    manifest = dict(body, confirmationToken=token_for(body))
    replace_outputs(work, {'collective_batch_manifest.json': json_bytes(manifest)})
    return manifest


def verify_collective(path, token, work_dir=None):
    path = safe_path(path)
    content = path.read_bytes()
    manifest = json.loads(content)
    body = {field: value for field, value in manifest.items() if field != 'confirmationToken'}
    if (content != json_bytes(manifest) or manifest['confirmationToken'] != token or token_for(body) != token
            or body['format'] != 'collection-batch.v1' or not body['outlets']
            or set(body['outlets']) & set(body['excluded'])):
        raise ValueError('Wrong collective token or changed batch manifest')
    if collective_entries(body['outlets'], work_dir) != body['outlets']:
        raise ValueError('Collective batch refers to a changed outlet manifest')
    return body['outlets']


SUPPLEMENT_FILES = ('field_supplements.csv', 'restaurant_contacts.txt')
SUPPLEMENT_FIELDS = ('restaurantId', 'field', 'currentValue', 'proposedValue', 'sourceUrl', 'sourceType',
                     'evidenceSnippet', 'capturedAt', 'action', 'sourceRef', 'qc')


def supplement_body(stage, baseline):
    from collections import Counter
    from automation_common import restaurants
    from run_wave1 import normalized_phone

    stage = safe_path(stage)
    files = {name: digest(local_file(stage, name)) for name in SUPPLEMENT_FILES}
    rows = csv_rows(local_file(stage, SUPPLEMENT_FILES[0]), SUPPLEMENT_FIELDS)
    if not rows or any(row['qc'] != 'PASS' or row['sourceType'] != 'OSM'
                       or row['action'] not in {'FILL_EMPTY', 'UPGRADE'}
                       or row['field'] not in {'address', 'website', 'openingHoursRaw', 'phone'}
                       or not row['proposedValue'] or not row['capturedAt']
                       or not re.fullmatch(r'(node|way|relation)/[1-9]\d*/[1-9]\d*', row['sourceRef'])
                       for row in rows):
        raise ValueError('Expected nonempty, versioned OSM candidates that passed field QC')
    keys = [(row['restaurantId'], row['field']) for row in rows]
    if len(keys) != len(set(keys)) or any(not re.fullmatch(r'R\d{5}', rid) for rid, _ in keys):
        raise ValueError('Duplicate or invalid supplement restaurant/field pair')
    live = restaurants(baseline)
    for row in rows:
        outlet = live.get(row['restaurantId'])
        if (outlet is None or '/'.join(row['sourceRef'].split('/')[:2]) != outlet['osmType'] + '/' + outlet['osmId']
                or row['currentValue'] != outlet.get(row['field'], '')
                or (row['action'] == 'FILL_EMPTY' and row['currentValue'].strip())
                or (row['action'] == 'UPGRADE' and row['field'] != 'address')):
            raise ValueError('Supplement disagrees with the live outlet identity or field')
    phone_candidates = {row['restaurantId']: row for row in rows if row['field'] == 'phone'}
    contact_lines = local_file(stage, SUPPLEMENT_FILES[1]).read_text(encoding='utf-8').splitlines()
    header = 'contactId|restaurantId|contactType|valueRaw|valueNormalized|scope|sourceType|sourceRef|checkedAt|checkedBy'
    if contact_lines[:2] != ['#schema=restaurant_contacts.v1|source=OpenStreetMap contributors (ODbL)', header]:
        raise ValueError('Bad OSM contact table headers')
    seen_ids, seen_outlets = set(), set()
    for line in contact_lines[2:]:
        cid, rid, kind, raw, normalized, scope, source, ref, date, reviewer = line.split('|')
        row = phone_candidates.get(rid)
        if (row is None or not cid or cid in seen_ids or rid in seen_outlets or kind != 'PHONE'
                or scope != 'BRANCH' or source != 'OSM' or ref != row['sourceRef'] or raw != row['proposedValue']
                or date != row['capturedAt'][:10] or reviewer or not normalized or normalized != normalized_phone(raw)):
            raise ValueError('OSM contacts and passing phone candidates disagree')
        seen_ids.add(cid)
        seen_outlets.add(rid)
    if seen_outlets != phone_candidates.keys():
        raise ValueError('Passing phone candidates are missing from the contact table')
    if any(digest(local_file(stage, name)) != value for name, value in files.items()):
        raise ValueError('Supplement files changed during validation')
    return dict(format='osm-field-candidates.v1', baselineSha256=digest(baseline), staged=files,
                counts=dict(Counter(row['field'] for row in rows)), attribution='OpenStreetMap contributors (ODbL)')


def prepare_supplements(stage, baseline):
    stage = safe_path(stage)
    body = supplement_body(stage, baseline)
    manifest = dict(body, confirmationToken=token_for(body))
    replace_outputs(stage, {'supplement_batch_manifest.json': json_bytes(manifest)})
    return manifest


def approve_supplements(path, token, reviewer, baseline):
    from datetime import datetime, timezone

    path = safe_path(path)
    source = local_file(path.parent, path.name).read_bytes()
    manifest = json.loads(source)
    body = supplement_body(path.parent, baseline)
    if (not reviewer.strip() or any(ord(char) < 32 for char in reviewer)
            or source != json_bytes(dict(body, confirmationToken=token)) or token != token_for(body)):
        raise ValueError('Wrong supplement token, reviewer, or changed supplement evidence')
    output = local_file(path.parent, 'supplement_approval.json')
    receipt = dict(approvalMethod=METHOD, reviewer=reviewer.strip(), token=token,
                   manifestSha256=hashlib.sha256(source).hexdigest(),
                   approvedAtUtc=datetime.now(timezone.utc).isoformat(), evidence=body,
                   attestation=ATTESTATION)
    with output.open('xb') as handle:
        handle.write(json_bytes(receipt))
    return output
