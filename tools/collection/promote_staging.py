"""Rehearse an approved R01148 enrichment append or apply a separately confirmed plan."""
import argparse
from contextlib import redirect_stdout
import csv
from datetime import date
from io import StringIO
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile

INTEGRATION = Path(__file__).resolve().parents[1] / 'integration'
if INTEGRATION.is_dir():
    sys.path.append(str(INTEGRATION))

from geo_common import ROOT, atomic, canonical, digest, now, read_json
from promote_integration import (BRANCH, MANIFEST, PLAN, RECEIPT, RUN_STATUS, SAFE_ERRORS, blockers, gate_text,
                                 git, layout, mark_rollback, put, read_regular, require, snapshot,
                                 suite_results, token_for)
from run_geo_pipeline import tool
from batch_common import ATTESTATION as BATCH_ATTESTATION
from batch_common import METHOD, SUPPLEMENT_FIELDS, csv_rows, json_bytes, supplement_body
from automation_common import restaurants, rows as read_rows
from capture_menu import MAX_BYTES, media_type, usable_image
from make_review_page import safe_path
from record_approval import record_approval
from stage_approved import approval_paths, stage_approved
from web_price_evidence import MANIFEST as WEB_PRICE_MANIFEST, web_price_inputs

RID = 'R01148'
STAGING = 'staging_20261202T073914045881Z'
APPROVAL_TOKEN = 'cd9fa7e6bb56'
RESTAURANTS_SHA = 'a297c542965e2ae9b5b4de5c4c5c3f2298e290397a7cc3692dadbf273e607ea0'
TAG = 'pre-r01148-promotion'
TARGETS = {'price_items.txt': 154, 'price_profile.txt': 1}
PROTECTED = ('restaurants.txt', 'menus.txt', 'menu_assets.txt', 'storefront_photos.txt')
STAGED_FILES = (*TARGETS, 'menu_assets.txt', 'storefront_photos.txt', 'import_report.txt', 'compatibility.json')
HEADER_GATE = 'Staged and live schema identifiers and column headers match'
ATTESTATION = ('item-level prices accepted by owner batch confirmation; per-row verification was not performed; '
               'portion classifications were collectively accepted')
ERRORS = SAFE_ERRORS + (csv.Error, IndexError, StopIteration)
PROBE_FILE = 'EnrichmentPromotionProbeTest.java'


def outside_temp(root):
    directory = Path(tempfile.gettempdir()).resolve()
    require(not directory.is_relative_to(root), 'The system temp directory must be outside the checkout')
    return directory


def split_table(body, name):
    lines = body.splitlines()
    require(len(lines) >= 2 and lines[0].startswith(b'#schema='), f'Missing schema or header: {name}')
    fields = lines[1].split(b'|')
    require(len(fields) == len(set(fields)), f'Duplicate table field: {name}')
    values = []
    for line in lines[2:]:
        if not line.strip() or line.startswith(b'#'):
            continue
        columns = line.split(b'|')
        require(len(columns) == len(fields), f'Invalid row width: {name}')
        values.append(dict(zip(fields, columns)))
    return lines[:2], values


def verify_headers(old_headers, new_headers, name):
    old_schema, old_marker, _ = old_headers[0].partition(b'|source=')
    new_schema, new_marker, _ = new_headers[0].partition(b'|source=')
    require(old_marker and new_marker and old_schema == new_schema,
            f'{name}: schema name/version differs or source marker is missing')
    require(old_headers[1] == new_headers[1], f'{name}: column header differs')


def build_appends(live, staged, rid):
    result, counts = {}, {}
    for name, expected in TARGETS.items():
        old_headers, existing = split_table(live[name], name)
        new_headers, additions = split_table(staged[name], name)
        verify_headers(old_headers, new_headers, name)
        require(all(row[b'restaurantId'] != rid.encode() for row in existing),
                f'{rid} already has live rows in {name}')
        require(len(additions) == expected and all(row[b'restaurantId'] == rid.encode() for row in additions),
                f'Wrong outlet or row count in staged {name}')
        key = b'itemId' if name == 'price_items.txt' else b'restaurantId'
        keys = [row[key] for row in (*existing, *additions)]
        require(all(keys) and len(keys) == len(set(keys)), f'Duplicate or empty {key.decode()} in merged {name}')
        eol = b'\r\n' if b'\r\n' in live[name].splitlines(keepends=True)[0] else b'\n'
        joiner = b'' if live[name].endswith((b'\r', b'\n')) else eol
        rows = [line for line in staged[name].splitlines()[2:] if line.strip() and not line.startswith(b'#')]
        result[name] = live[name] + joiner + eol.join(rows) + eol
        counts[name] = {'oldRows': len(existing), 'added': len(additions), 'newRows': len(existing) + len(additions)}
    return result, counts


def replay_approval(work, root, staged, *, pilot=True):
    approval_bytes = read_regular(work / 'approval.json')
    approval = json.loads(approval_bytes)
    rid = work.name
    require(approval['restaurantId'] == rid and approval['approvalMethod'] == METHOD and approval['rowCount']>0
            and (not pilot or (approval['token'] == APPROVAL_TOKEN and approval['rowCount'] == TARGETS['price_items.txt'])),
            'Wrong owner batch approval')
    approved, profile, *_ = approval_paths(rid)
    # The original receipt binds approved CSVs rather than exporter paths. Replaying
    # the existing validation and import gives an exact-byte binding to this stage.
    with tempfile.TemporaryDirectory(prefix='r01148-approval-', dir=outside_temp(root)) as directory:
        copy = Path(directory).resolve() / rid
        copy.mkdir()
        for name in {'approval.json', *approval['hashes'], 'charge_notes.txt'}:
            original = work / name
            require(original.parent == work, f'Unsafe approval evidence name: {name}')
            if name == 'charge_notes.txt' and not original.exists():
                continue
            (copy / name).write_bytes(read_regular(original))
        for name,digest_value in read_json(work/'batch_manifest.json').get('mediaFiles',{}).items():
            original = (work/name).resolve()
            destination = (copy/name).resolve()
            require(original.is_relative_to(work) and destination.is_relative_to(copy), 'Unsafe media review path')
            blob = read_regular(original)
            require(price_hash(blob)==digest_value, 'Media review bytes changed')
            destination.parent.mkdir(parents=True,exist_ok=True)
            destination.write_bytes(blob)
        pack = work / 'pack'
        require(pack.is_dir() and pack.resolve() == pack, 'Invalid review pack path')
        (copy / 'pack').mkdir()
        for path in pack.iterdir():
            (copy / 'pack' / path.name).write_bytes(read_regular(path))
        registry = root / 'data/restaurants.txt'
        reconstructed = record_approval(copy / approved, copy / profile, force=True, restaurants=registry,
                                        today=date.today(), batch={k: approval[k] for k in ('token','reviewer','hashes')})
        require(reconstructed == approval, 'Revalidated receipt differs from the saved owner receipt')
        with redirect_stdout(StringIO()):
            regenerated = stage_approved(rid, copy.parent, registry)
        differ = [name for name in staged if read_regular(regenerated / name) != staged[name]]
        require(not differ, 'Staging differs from the revalidated and re-exported batch: ' + ', '.join(differ))
    return price_hash(approval_bytes)


def price_hash(value):
    return hashlib.sha256(value).hexdigest()


def preconditions(work, root, before):
    gate_results, inputs, staged, live = {}, {}, {}, {}
    folder = work / STAGING
    rid = work.name

    def gate(name, check, warn=False):
        try:
            detail = check()
            gate_results[name] = ('FAIL (warning only)' if warn and detail else 'PASS', detail or '')
        except ERRORS as error:
            gate_results[name] = ('FAIL (warning only)' if warn else 'FAIL', str(error))

    def approval():
        for name in STAGED_FILES:
            staged[name] = read_regular(folder / name)
        require(staged['import_report.txt'].splitlines()[0] == b'IMPORT_STATUS=OK', 'Staged import did not pass')
        for name in ('menu_assets.txt', 'storefront_photos.txt'):
            require(not split_table(staged[name], name)[1], f'Unexpected staged rows in {name}')
        inputs['approvalSha256'] = replay_approval(work, root, staged)
        inputs['staged'] = {name: price_hash(blob) for name, blob in staged.items()}
        inputs['batchApprovalToken'] = APPROVAL_TOKEN
        return f'Owner batch {APPROVAL_TOKEN} revalidated, all six staging artifacts reproduced byte-for-byte'

    def headers():
        for name in TARGETS:
            live[name] = read_regular(root / 'data' / name)
        for name, blob in live.items():
            old, new = (split_table(body, name)[0] for body in (blob, staged[name]))
            verify_headers(old, new, name)
        return 'Schema name/version and columns match; live source metadata is preserved'

    def identity():
        _, restaurants = split_table(read_regular(root / 'data/restaurants.txt'), 'restaurants.txt')
        require(sum(row[b'restaurantId'] == rid.encode() for row in restaurants) == 1,
                f'{rid} must exist exactly once in restaurants.txt')
        _, counts = build_appends(live, staged, rid)
        return ', '.join(f'{name} {count["oldRows"]}+{count["added"]}' for name, count in counts.items())

    def protected():
        require(len(before) == 55 and before.get('data/restaurants.txt') == RESTAURANTS_SHA,
                'Expected 55 files and the promoted restaurant hash')
        inputs['protected'] = {name: before[f'data/{name}'] for name in PROTECTED}
        return '\n'.join(f'{name}: {sha}' for name, sha in inputs['protected'].items())

    def source_and_branch():
        branch = git(root, 'branch', '--show-current')
        require(branch == BRANCH, f'Expected {BRANCH}, got {branch}')
        backend = root / 'backend'
        paths = [backend/'pom.xml', *(p for p in (backend/'src').rglob('*') if p.is_file())]
        code = {p.relative_to(backend).as_posix(): price_hash(read_regular(p)) for p in paths}
        inputs['javaSha256'] = price_hash(canonical(code))
        inputs['probeSha256'] = digest(Path(__file__).with_name(PROBE_FILE))
        return branch

    gate('Owner receipt, existing validators and exact staged artifacts', approval)
    gate(HEADER_GATE, headers)
    gate('Restaurant exists, append counts, no existing R01148 rows or duplicate IDs', identity)
    gate('Protected hashes and all 55 data files', protected)
    gate('Current branch and Java fingerprint', source_and_branch)
    gate('Backend and tools working tree clean',
         lambda: git(root, 'status', '--porcelain=v1', '--untracked-files=all', '--', 'backend/', 'tools/'), warn=True)
    return gate_results, inputs, live, staged


def rehearse(root, work, output, before, payload=None, *, full=True):
    with tempfile.TemporaryDirectory(prefix='r01148-rehearsal-', dir=outside_temp(root)) as directory:
        copy = Path(directory).resolve()
        data, backend = copy/'data', copy/'backend'
        shutil.copytree(root/'data', data)
        require(snapshot(copy) == before, 'Temporary copy differs from input data')
        expected = dict(before)
        for name, body in (payload or {}).items():
            put(data, name, body, allowed=TARGETS)
            expected[f'data/{name}'] = price_hash(body)
        shutil.copytree(root/'backend/src', backend/'src')
        shutil.copyfile(root/'backend/pom.xml', backend/'pom.xml')
        probe = backend/'src/test/java/com/foodnotfound'/PROBE_FILE
        require(not probe.exists(), 'Probe would override an existing test')
        shutil.copyfile(Path(__file__).with_name(PROBE_FILE), probe)
        args = [tool('mvn'), '-o', '-q', f'-Dapp.data-dir={data}', f'-Dpromotion.restaurant={work.name}']
        if full:
            shutil.copytree(root/'tools/collection', copy/'tools/collection',
                            ignore=shutil.ignore_patterns('__pycache__', '*.pyc'))
        else:
            args.append('-Dtest=EnrichmentPromotionProbeTest')
        env = {**os.environ, 'COLLECTION_PYTHON': sys.executable, 'PYTHONDONTWRITEBYTECODE': '1'}
        process = subprocess.run([*args, 'test'], cwd=backend, env=env, timeout=600,
                                 stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        log = output/('simulation_maven.log' if full else 'apply_maven.log')
        atomic(log, process.stdout)
        require(snapshot(copy) == expected, 'Tests changed the disposable dataset')
        stats, cases, failures = suite_results(backend)
        prefix = 'ENRICHMENT_PROMOTION_PROOF '
        proof_lines = [line[len(prefix):] for line in process.stdout.decode('utf-8','replace').splitlines()
                       if line.startswith(prefix)]
        return {'observed': json.loads(proof_lines[0]) if len(proof_lines) == 1 else None,
                'maven': stats, 'mavenExit': process.returncode, 'failures': failures,
                'skipped': sorted(key for key, status in cases.items() if status == 'SKIP')}


def differences(result):
    observed = result['observed']
    if observed is None:
        return ['Java probe did not emit a result']
    expected = {'restaurants':2248, 'skipped':0, 'items':154, 'profiles':1, 'eligibleMains':26,
                'referenceRows':997, 'referenceOnlyUnknown':997, 'otherReferencesUnknownAfterJoin':996,
                'pilotJoinedBand':'MATCH', 'pilotJoinedStrictBudget':'MATCH'}
    expected_price = {'minRM':36, 'maxRM':258, 'bands':['P4','P5'], 'payableMinRM':39.6, 'payableMaxRM':283.8,
                      'payableLabel':'Price including known charges','chargeCertainty':'PARTIAL',
                      'payableFormulaVerified':False}
    failures = []
    for actual, planned in ((observed,expected),(observed['price'],expected_price)):
        for key, value in planned.items():
            if actual.get(key) != value:
                failures.append(f'{key}: expected {value!r}, observed {actual.get(key)!r}')
    display = observed.get('display') or {}
    if (display.get('priceIsReference') is not False or display.get('priceBandIds') != ['P4','P5']
            or display.get('minPriceRM') != 36 or display.get('maxPriceRM') != 258):
        failures.append('Joined display did not use the approved item evidence')
    expected_budgets = [
        (40,1,'LIMITED_MATCH'), (60,8,'LIMITED_MATCH'), (100,12,'LIMITED_MATCH'), (200,21,'STRONG_MATCH')]
    actual_budgets = [(b.get('rm'),b.get('affordable'),b.get('tier')) for b in observed['budgets']]
    if actual_budgets != expected_budgets or any(b.get('eligible') != 26 or b.get('isReference') is not False
                                                or b.get('bucket') != 'unconfirmedAlternatives'
                                                or b.get('certainty') != 'CHARGES_NOT_CONFIRMED'
                                                for b in observed['budgets']):
        failures.append(f'Budget results: expected {expected_budgets!r}, observed {observed["budgets"]!r}')
    if result['mavenExit'] or result['maven']['failures'] or result['maven']['errors']:
        failures.append(f'Offline Maven exited {result["mavenExit"]}: {result["failures"]}')
    return failures


def file_changes(before, payload, counts):
    return {name: {'old': before[f'data/{name}'], 'new': price_hash(blob), **counts[name]}
            for name, blob in payload.items()}


def render_plan(work, results, files, proof, deltas, token):
    lines = ['R01148 enrichment promotion rehearsal', *gate_text(results), '', 'Proposed row appends:']
    for name, row in files.items():
        lines += [f'{name}: {row["old"]} -> {row["new"]} SHA-256',
                  f'  {row["oldRows"]} -> {row["newRows"]} rows (+{row["added"]})']
    lines += ['', 'Java and Maven observations:', canonical(proof).decode().strip()]
    lines += ['Verification differences:', *('  '+item for item in deltas or ['None'])]
    lines += ['',
              'All 997 REF rows were checked without independent evidence. After the join, the pilot may use its '
              'own approved menu evidence; the other 996 must remain UNKNOWN.',
              f'At apply, create local tag {TAG}. Back up both files before replacing them.',
              f'Rollback: restore the two originals from collection_work/{work.name}/promotion/backup/ '
              'and verify the old SHA-256 hashes above. Keep the data commit separate from code.']
    if token:
        lines += [f'Owner token: {token}',
                  f'py -3.11 -B tools/collection/promote_staging.py {work.name} --apply '
                  f'--reviewer "<name>" --confirm {token}']
    else:
        lines += ['BLOCKED. No owner token or apply command was issued.']
    return ('\n'.join(lines)+'\n').encode()


def dry_run(work, root=ROOT):
    work, root, output = layout(work, root)
    before = snapshot(root)
    print('restaurants.txt SHA-256 before:', before.get('data/restaurants.txt'), flush=True)
    atomic(output/RUN_STATUS, canonical({'state':'RUNNING'}))
    token = None
    published = False
    try:
        results, inputs, live, staged = preconditions(work, root, before)
        print('\n'.join(gate_text(results)), flush=True)
        blocked = blockers(results)
        files, proof, deltas = {}, None, []
        if not blocked:
            try:
                payload, counts = build_appends(live, staged, work.name)
                files = file_changes(before, payload, counts)
                proof = rehearse(root, work, output, before, payload)
                deltas = differences(proof)
            except ERRORS as error:
                deltas.append(str(error))
        body = {'restaurantId': work.name, 'inputs':inputs, 'before':before, 'files':files, 'proof':proof}
        after = snapshot(root)
        require(before == after, 'Protected data changed during the dry run')
        sources_stable = all(price_hash(read_regular(work/STAGING/name)) == sha
                             for name, sha in inputs.get('staged', {}).items())
        if inputs.get('approvalSha256'):
            sources_stable &= digest(work/'approval.json') == inputs['approvalSha256']
        require(sources_stable, 'Staging or approval changed during the dry run')
        token = token_for(body) if not blocked and not deltas else None
        plan = render_plan(work, results, files, proof, deltas, token)
        atomic(output/PLAN, plan)
        envelope = {'state':'READY' if token else 'BLOCKED', 'body':body, 'planSha256':price_hash(plan),
                    'blockedGates':blocked,'differences':deltas}
        if token:
            envelope['token'] = token
        atomic(output/MANIFEST, canonical(envelope))
        published = True
        print(f'Owner token: {token}' if token else 'BLOCKED: no owner token', flush=True)
        return token
    finally:
        after = snapshot(root)
        atomic(output/'promotion_protected_data_check.json', canonical(
            {'before':before,'after':after,'identical':before == after}))
        print('restaurants.txt SHA-256 after:', after.get('data/restaurants.txt'), flush=True)
        print(f'Data files before={len(before)} after={len(after)} unchanged={before == after}', flush=True)
        ready = bool(token and published and before == after)
        atomic(output/RUN_STATUS, canonical({'state':'COMPLETE','token':token} if ready else {'state':'BLOCKED'}))
        require(before == after, 'Protected data changed')


def apply(reviewer, token, work, root=ROOT):
    work, root, output = layout(work, root)
    require(reviewer.strip() and all(ord(char) >= 32 for char in reviewer), 'A typed reviewer is required')
    saved = json.loads(read_regular(output/MANIFEST))
    plan = read_regular(output/PLAN)
    require(saved['state'] == 'READY' and saved.get('token') == token
            and token == token_for(saved['body']) and price_hash(plan) == saved['planSha256'],
            'Wrong token or no passing promotion plan')
    require(json.loads(read_regular(output/RUN_STATUS)) == {'state':'COMPLETE','token':token},
            'The latest rehearsal has not cleared all gates')
    backup, receipt, lock = output/'backup', output/RECEIPT, output/'promotion.apply.lock'
    with lock.open('xb'):
        pass
    try:
        require(not backup.exists() and not receipt.exists(), 'Existing backup or receipt must be preserved')
        before = snapshot(root)
        results, inputs, live, staged = preconditions(work, root, before)
        body = saved['body']
        require(not blockers(results) and inputs == body['inputs'] and before == body['before'],
                'A precondition or reviewed input changed')
        payload, counts = build_appends(live, staged, work.name)
        require(file_changes(before,payload,counts) == body['files'], 'Reviewed append changed')
        backup.mkdir()
        for name, blob in live.items():
            atomic(backup/name, blob)
            require(digest(backup/name) == before[f'data/{name}'], f'Backup verification failed: {name}')
        head = mark_rollback(root, tag=TAG)
        require(snapshot(root) == before, 'Protected dataset changed before writing')
        expected = {**before, **{f'data/{name}':price_hash(blob) for name,blob in payload.items()}}
        try:
            for name, blob in payload.items():
                put(root/'data', name, blob, allowed=TARGETS)
            require(snapshot(root) == expected, 'Post-append hashes disagree')
            verified = rehearse(root, work, output, expected, full=False)
            issues = differences(verified)
            require(not issues and snapshot(root) == expected, 'Post-append verification failed: ' + '; '.join(issues))
            atomic(receipt, canonical({'method':'OWNER_PROMOTION_CONFIRMATION','restaurantId':work.name,
                                       'reviewer':reviewer.strip(),'token':token,'batchApprovalToken':APPROVAL_TOKEN,
                                       'attestation':ATTESTATION,'appliedAtUtc':now(),'head':head,'rollbackTag':TAG,
                                       'files':body['files'],'postApply':verified}))
        except BaseException:
            recovery = []
            for name in TARGETS:
                try:
                    put(root/'data',name,read_regular(backup/name),allowed=TARGETS)
                except ERRORS as error:
                    recovery.append(f'{name}: {error}')
            require(not recovery and snapshot(root) == before, f'Rollback incomplete. Recover from {backup}: {recovery}')
            raise
        return receipt
    finally:
        lock.unlink()



WAVE_FIELDS = {b'address', b'website', b'openingHoursRaw'}


def append_wave_table(name, live, staged, known_ids, key):
    old_header, old_rows = split_table(live, name)
    new_header, additions = split_table(staged, name)
    verify_headers(old_header, new_header, name)
    ids = [row[key] for row in (*old_rows, *additions)]
    require(all(ids) and len(ids) == len(set(ids)), f'Duplicate or empty {key.decode()} in {name}')
    require(all(row[b'restaurantId'] in known_ids for row in additions), f'Unknown restaurant in {name}')
    if not additions:
        return live
    terminator = b'\r\n' if live.splitlines(keepends=True)[0].endswith(b'\r\n') else b'\n'
    joined = live if live.endswith(b'\n') else live + terminator
    return joined + b''.join(line + terminator for line in staged.splitlines()[2:]
                             if line.strip() and not line.startswith(b'#'))


def patch_wave_fields(live, rows, known):
    """Alter only the named cells, preserving all other original bytes and line endings."""
    edits = {}
    codec = str.maketrans({'\\':'\\\\','|':'\\p',';':'\\s','\n':'\\n','\r':'\\r'})
    for row in rows:
        column = row['field'].encode()
        if column == b'phone':
            continue
        rid = row['restaurantId']
        value = row['proposedValue']
        current = row['currentValue']
        require(column in WAVE_FIELDS and rid in known and known[rid][row['field']] == current
                and row['qc'] == 'PASS' and value and value != current
                and ((row['action'] == 'FILL_EMPTY' and not current)
                     or (row['action'] == 'UPGRADE' and column == b'address' and bool(current))),
                f'Ineligible field update for {rid} {row["field"]}')
        fields = edits.setdefault(rid.encode(), {})
        require(column not in fields, 'Duplicate staged field update')
        fields[column] = value.translate(codec).encode()
    if not edits:
        return live
    lines = live.splitlines(keepends=True)
    header, index = None, None
    for i, line in enumerate(lines):
        if not line.strip() or line.startswith(b'#'):
            continue
        value = line.rstrip(b'\r\n')
        cells = value.split(b'|')
        if header is None:
            header = cells
            require(len(cells) == len(set(cells)) and WAVE_FIELDS.issubset(cells), 'Unexpected restaurant columns')
            index = cells.index(b'restaurantId')
            continue
        require(len(cells) == len(header), 'Invalid restaurant row width')
        if cells[index] in edits:
            for name, replacement in edits.pop(cells[index]).items():
                cells[header.index(name)] = replacement
            lines[i] = b'|'.join(cells) + line[len(value):]
    require(not edits, 'A reviewed outlet was absent from the restaurant table')
    return b''.join(lines)


def supplement_inputs(root, stage):
    require(git(root,'branch','--show-current') == BRANCH, 'Unexpected working branch')
    before = snapshot(root)
    baseline = root/'data/restaurants.txt'
    receipt = stage/'supplement_approval.json'
    evidence = supplement_body(stage,baseline)
    manifest = read_regular(stage/'supplement_batch_manifest.json')
    review_token = token_for(evidence)
    require(manifest == json_bytes(dict(evidence, confirmationToken=review_token)), 'Stale supplement review manifest')
    receipt_sha = None
    if receipt.exists():
        raw = read_regular(receipt)
        approval = json.loads(raw)
        require(approval['approvalMethod'] == METHOD and approval['evidence'] == evidence
                and approval['token'] == review_token and approval['reviewer'].strip()
                and approval['attestation'] == BATCH_ATTESTATION
                and approval['manifestSha256'] == price_hash(manifest), 'Invalid owner supplement approval')
        receipt_sha = price_hash(raw)
    known = restaurants(baseline)
    old_contacts = read_regular(root/'data/restaurant_contacts.txt')
    _, existing = split_table(old_contacts, 'restaurant_contacts.txt')
    rows = csv_rows(stage/'field_supplements.csv', SUPPLEMENT_FIELDS)
    phone_ids = {row['restaurantId'].encode() for row in rows if row['field'] == 'phone'}
    require(not any(row[b'restaurantId'] in phone_ids and row[b'contactType'] == b'PHONE' for row in existing),
            'A staged outlet already has a published phone')
    old_restaurants = read_regular(baseline)
    contacts = append_wave_table('restaurant_contacts.txt', old_contacts,
                                 read_regular(stage/'restaurant_contacts.txt'),
                                 {rid.encode() for rid in known}, b'contactId')
    restaurant_text = patch_wave_fields(old_restaurants, rows, known)
    changes = {name: payload for name, payload, old in [('restaurant_contacts.txt', contacts, old_contacts),
               ('restaurants.txt', restaurant_text, old_restaurants)] if payload != old}
    require(changes and snapshot(root) == before, 'No eligible files or dataset changed during validation')
    return dict(before=before, evidence=evidence, approvalSha256=receipt_sha,
                after={**before, **{f'data/{name}':price_hash(blob) for name,blob in changes.items()}}), changes


ENRICHMENT_KEYS = {'price_items.txt':b'itemId','price_profile.txt':b'restaurantId',
                   'menu_assets.txt':b'assetId','storefront_photos.txt':b'photoId'}


def approved_exports(root, stage):
    index = stage/'approved_exports.csv'
    source = root/'collection_work'
    exports, binding = [], {'index':digest(index)}
    for entry in csv_rows(index, ('restaurantId','stagingDirectory')):
        rid, name = entry['restaurantId'],entry['stagingDirectory']
        require(rid not in binding and rid.startswith('R') and rid[1:].isdigit() and len(rid)==6,
                'Invalid or duplicate export restaurant')
        require(name.startswith('staging_') and Path(name).name==name, 'Expected an intact staging directory name')
        work = safe_path(source/rid)
        folder = safe_path(work/name)
        require(work.parent==source and folder.parent==work, 'Unsafe approved export path')
        staged = {name:read_regular(folder/name) for name in STAGED_FILES}
        require(staged['import_report.txt'].splitlines()[0]==b'IMPORT_STATUS=OK','Staged importer failed')
        receipt = replay_approval(work,root,staged,pilot=False)
        exports.append((rid,staged))
        binding[rid] = dict(receipt=receipt,staging={key:price_hash(value) for key,value in staged.items()})
    require(exports,'No approved enrichment exports were listed')
    return exports,binding


def referenced_media(root, name, records):
    hashes = {}
    if name not in {'menu_assets.txt','storefront_photos.txt'}:
        return hashes
    media = root/'media'
    for record in records:
        if name=='menu_assets.txt' and record[b'displayMode']==b'OFFICIAL_LINK':
            require(record[b'sourceUrl'].startswith(b'https://'), 'A link-only asset requires an HTTPS source')
            continue
        relative = record[b'path'].decode()
        path = (media/relative).resolve()
        require(relative and path.is_relative_to(media) and path.is_file()
                and record[b'permission'] in {b'OWNER_PERMISSION',b'TEAM_TAKEN_WITH_PERMISSION',b'LICENSED'},
                'Hosted media requires existing, permission-checked media bytes')
        blob = read_regular(path)
        require(len(blob)<=MAX_BYTES and media_type(blob)[0] in {'image/png','image/jpeg'} and usable_image(blob),
                'Hosted media size, type or image validation failed')
        hashes[relative] = price_hash(blob)
    return hashes


def wave_inputs(root, stage):
    has_facts = (stage/'supplement_batch_manifest.json').exists()
    if has_facts:
        body, changes = supplement_inputs(root,stage)
    else:
        require(git(root,'branch','--show-current') == BRANCH, 'Unexpected working branch')
        body, changes = dict(before=snapshot(root),evidence={},approvalSha256=None), {}
    index = stage/'approved_exports.csv'
    if index.exists():
        exports, binding = approved_exports(root,stage)
        ids = {rid.encode() for rid in restaurants(root/'data/restaurants.txt')}
        for rid,staged in exports:
            for name,key in ENRICHMENT_KEYS.items():
                _, added = split_table(staged[name],name)
                if not added:
                    continue
                require(all(row[b'restaurantId']==rid.encode() for row in added), 'Export contains an unreviewed outlet')
                live = changes.get(name) or read_regular(root/'data'/name)
                _, existing = split_table(live,name)
                require(not any(row[b'restaurantId']==rid.encode() for row in existing), 'This outlet already has published rows')
                binding[rid].setdefault('media',{}).update(referenced_media(root,name,added))
                changes[name] = append_wave_table(name,live,staged[name],ids,key)
        body['evidence'] = dict(supplements=body['evidence'],approvedExports=binding)
        if not has_facts or body['approvalSha256']:
            body['approvalSha256'] = price_hash(canonical(dict(supplement=body['approvalSha256'],exports=binding)))
    if (stage/WEB_PRICE_MANIFEST).exists():
        require(not has_facts and not index.exists(), 'Review web price evidence as a separate bundle')
        tables, manifest_hash, approval = web_price_inputs(root,stage)
        ids = {rid.encode() for rid in restaurants(root/'data/restaurants.txt')}
        for name, staged in tables.items():
            live = read_regular(root/'data'/name)
            _, existing = split_table(live,name)
            _, additions = split_table(staged,name)
            require(not ({row[b'restaurantId'] for row in existing} &
                         {row[b'restaurantId'] for row in additions}), 'An outlet already has published price rows')
            changes[name] = append_wave_table(name,live,staged,ids,ENRICHMENT_KEYS[name])
        body['evidence'] = dict(webPriceManifestSha256=manifest_hash)
        body['approvalSha256'] = approval
    require(changes and snapshot(root)==body['before'], 'No eligible append or data changed')
    backend = root/'backend'
    paths = [backend/'pom.xml', *(path for path in (backend/'src').rglob('*') if path.is_file())]
    body['backendSha256'] = price_hash(canonical({p.relative_to(backend).as_posix():digest(p) for p in paths}))
    body['after'] = {**body['before'], **{f'data/{name}':price_hash(blob) for name,blob in changes.items()}}
    return body,changes


def smoke_wave(root, state, changes=None):
    with tempfile.TemporaryDirectory(prefix='wave-supplement-check-', dir=outside_temp(root)) as directory:
        copy = Path(directory).resolve()
        shutil.copytree(root/'data',copy/'data')
        for name, blob in (changes or {}).items():
            put(copy/'data',name,blob,allowed=changes)
        require(snapshot(copy)==state['after'], 'Wave temporary data input did not match the reviewed hashes')
        run = subprocess.run([tool('mvn'),'-o','-q','-Dtest=WaveSupplementCompatibilityTest','-Dwave.supplements=true',
                              f'-Dapp.data-dir={copy/"data"}', f'-Dapp.media-dir={root/"media"}', 'test'],
                             cwd=root/'backend', stdout=subprocess.PIPE, stderr=subprocess.STDOUT,timeout=300)
        require(snapshot(copy)==state['after'], 'Wave temporary data changed during verification')
        return run.returncode, run.stdout


def wave_plan(root, stage, batch):
    body, changes = wave_inputs(root,stage)
    code, log = smoke_wave(root,body,changes)
    output = stage/'promotion'
    atomic(output/'java.log',log)
    require(code == 0 and snapshot(root) == body['before'], 'Wave smoke failed or production data changed')
    body['batch'] = batch
    body['java'] = dict(test='WaveSupplementCompatibilityTest',code=code)
    approved = bool(body['approvalSha256'])
    plan = dict(state='READY' if approved else 'SIMULATION',body=body)
    if approved:
        plan['token'] = token_for(body)
    atomic(output/('wave_promotion_plan.json' if approved else 'wave_simulation.json'), canonical(plan))
    print(plan['state'], 'tables', ', '.join(changes))
    if approved:
        print('Owner promotion token',plan['token'])


def apply_wave(root, stage, batch, token, reviewer):
    require(reviewer.strip() and not any(ord(c)<32 for c in reviewer), 'Type a reviewer name')
    output = stage/'promotion'
    saved = read_json(output/'wave_promotion_plan.json')
    require(saved['state']=='READY' and token==saved['token']==token_for(saved['body']), 'Wrong token or missing reviewed plan')
    lock = output/'apply.lock'
    with lock.open('xb'):
        pass
    try:
        body, changes = wave_inputs(root,stage)
        body.update(batch=batch, java=saved['body']['java'])
        require(body==saved['body'] and body['approvalSha256'], 'Owner approval or staged hashes changed')
        backup = output/'backup'
        receipt = output/'wave_promotion_receipt.json'
        require(not backup.exists() and not receipt.exists(), 'Wave backup or receipt already exists')
        tag = f'pre-wave1-promotion-{batch}'
        backup.mkdir()
        for name in changes:
            atomic(backup/name,read_regular(root/'data'/name))
            require(digest(backup/name)==body['before'][f'data/{name}'], 'Wave backup hash mismatch')
        head = mark_rollback(root,tag=tag)
        require(snapshot(root)==body['before'], 'Production changed since the dry run')
        try:
            for name, blob in changes.items():
                put(root/'data',name,blob,allowed=changes)
            require(snapshot(root)==body['after'], 'Wave publish hash mismatch')
            code, log = smoke_wave(root,body)
            atomic(output/'apply_java.log',log)
            require(code==0 and snapshot(root)==body['after'], 'Wave post-publication verification failed')
            atomic(receipt,canonical(dict(method='OWNER_PROMOTION_CONFIRMATION', reviewer=reviewer.strip(),
                token=token, appliedAtUtc=now(), head=head, rollbackTag=tag, reviewed=body)))
        except BaseException:
            failures = []
            for name in changes:
                try:
                    put(root/'data',name,read_regular(backup/name),allowed=changes)
                except ERRORS as error:
                    failures.append(f'{name}: {error}')
            require(not failures and snapshot(root)==body['before'], f'Wave rollback incomplete. See {backup}: {failures}')
            raise
        return receipt
    finally:
        lock.unlink()

def main():
    parser = argparse.ArgumentParser(description=__doc__, epilog='An AI agent requires owner confirmation '
                                     'I CONFIRM PROMOTION R01148 <token> or I CONFIRM WAVE PROMOTION <token> before applying.')
    parser.add_argument('restaurantId', nargs='?', choices=(RID,))
    parser.add_argument('--wave-stage', type=Path)
    parser.add_argument('--batch', type=int, default=1)
    parser.add_argument('--apply', action='store_true')
    parser.add_argument('--reviewer')
    parser.add_argument('--confirm')
    args = parser.parse_args()
    if args.apply != bool(args.reviewer and args.confirm) or (not args.apply and (args.reviewer or args.confirm)):
        parser.error('--apply requires both --reviewer and --confirm')
    if bool(args.restaurantId) == bool(args.wave_stage) or args.batch < 1:
        parser.error('Choose the pilot restaurant or --wave-stage with a positive batch')
    try:
        if args.wave_stage:
            stage = safe_path(args.wave_stage)
            require(stage.is_relative_to(ROOT/'collection_work/wave1') and stage.is_dir(), 'Invalid Wave 1 stage')
            if args.apply:
                print(apply_wave(ROOT,stage,args.batch,args.confirm,args.reviewer))
            else:
                wave_plan(ROOT,stage,args.batch)
            return 0
        work = ROOT/'collection_work'/args.restaurantId
        if args.apply:
            print(apply(args.reviewer,args.confirm,work))
        elif dry_run(work) is None:
            return 1
    except ERRORS as error:
        parser.exit(1, f'Promotion stopped: {error}\n')
    return 0


if __name__ == '__main__':
    sys.exit(main())

