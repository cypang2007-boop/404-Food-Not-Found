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
