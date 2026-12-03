"""Rehearse the approved two-file promotion or record a separately confirmed apply."""
import argparse
from collections import Counter
from pathlib import Path
import os
import shutil
import stat
import subprocess
import sys
import tempfile
from xml.etree import ElementTree

import approve_geo
import apply_price_overlay as price
import validate_integration_bundle as integration
from geo_common import ROOT, WORK, RESTAURANTS, atomic, canonical, digest, guard, now, read_json
from run_geo_pipeline import tool

TARGETS = {'restaurants.txt': 'price/restaurants_candidate.txt',
           'destination_zones.txt': 'geo/destination_zones.txt'}
BRANCH = 'feature/restaurant'
TAG = 'pre-integration-promotion'
PLAN = 'promotion_plan.txt'
RUN_STATUS = 'promotion_run_status.json'
MANIFEST = 'promotion_confirmation_manifest.json'
RECEIPT = 'promotion_receipt.json'
GEO_RECEIPT = 'geo_integration_approval.json'
INTEGRATION_RECEIPT = 'integration_approval.json'
EXPECTED_DATA_FILES = 55
EXPECTED_COUNTS = {'restaurants': 2248, 'zoneCount': 112, 'priced': 997, 'z99': 0}
BASELINE_ASSERTIONS = {
    'com.foodnotfound.ClassifyExportTest#restaurantsTxtWellFormed': 'zoneId column is Z99',
    'com.foodnotfound.ZoneAssignerTest#realZonesFileLoads': 'no polygons defined yet',
    'com.foodnotfound.RestaurantControllerTest#knownRestaurantIs200': 'JSON path "$.zoneId" expected:<Z99>',
}
DATA_TESTS = (
    'ClassifyExportTest#restaurantsTxtWellFormed assumes the first row is Z99 and priceKnown=false.',
    'ClassifyExportTest#restaurantsTxtColumnCountMatchesHeader requires exactly 2,248 rows and 37 fields.',
    'ZoneAssignerTest#realZonesFileLoads assumes the baseline placeholder and no polygons at the test point.',
    'RestaurantControllerTest#knownRestaurantIs200 expects the known restaurant to retain Z99.',
    'ReferencePointServiceTest#realReferencePointsFileHasSevenPoints requires seven points and seven coverage origins.',
    'OsmCsvParserTest#realRawFileParsesTo2403Records requires 2,403 records in the unchanged raw Phase 2 data.',
    'ReferencePriceLabelTest#checksEveryStagedReferenceAndPrintsSevenExamples pins 2,248 rows and 997 '
    'references in its separate opt-in staging input (skipped in this rehearsal).',
    'Phase4SmokeTest checks the relative dataset, zero skips, empty R3 evidence and a working search.',
    'GeoStagingCompatibilityTest checks the approved counts and every reference price through the real filters.',
)
SAFE_ERRORS = (OSError, ValueError, KeyError, TypeError, AttributeError, subprocess.SubprocessError)


def require(condition, message):
    if not condition:
        raise ValueError(message)


def git(root, *args):
    return subprocess.run(['git', '--no-optional-locks', *args], cwd=root, check=True,
                          capture_output=True, text=True, encoding='utf-8', timeout=30).stdout.strip()


def layout(work, root):
    root, work = Path(root).resolve(), guard(work)
    output = work / 'promotion'
    require(work.is_relative_to(root) and output.resolve() == output, 'Promotion directory escapes the checkout')
    return work, root, output


def read_regular(path):
    return integration.safe_file(path).read_bytes()


def snapshot(root):
    data = root / 'data'
    require(data.is_dir() and data.resolve() == data, 'Invalid dataset directory')
    files = {}
    for path in sorted(data.rglob('*')):
        require(path.resolve() == path and (path.is_file() or path.is_dir()),
                f'Invalid dataset entry: {path.relative_to(root)}')
        if path.is_file():
            files[path.relative_to(root).as_posix()] = digest(path)
    return files


def verify_geo(work, root, receipt):
    body = approve_geo.manifest(work, root)
    token = price.sha256(canonical(body))[:12]
    approve_geo.validate_waiver_acknowledgement(body['waivers'],
                                               [row['waiver'] for row in receipt['waivers']], receipt['waiveReason'])
    require(receipt['method'] == 'OWNER_GEO_CONFIRMATION' and bool(receipt['reviewer'].strip())
            and receipt['token'] == token and receipt['hashes'] == body and receipt['waivers'] == body['waivers']
            and receipt['probeEvidenceLevel'] == body['probeEvidenceLevel']
            and read_regular(work / 'geo_confirmation_manifest.json') == canonical(dict(body, token=token)),
            'Geo approval differs from the current staged bundle')


def verify_integration(work, root, receipt):
    staging = integration.staging_path(work)
    state = integration.inspect_bundle(work, root)
    report, body, token = integration.review_payload(state)
    require(receipt['method'] == 'OWNER_INTEGRATION_CONFIRMATION' and bool(receipt['reviewer'].strip())
            and receipt['token'] == token and all(receipt[key] == value for key, value in body.items())
            and body['counts'].items() >= EXPECTED_COUNTS.items()
            and read_regular(staging / integration.MANIFEST) == canonical(dict(body, token=token))
            and read_regular(staging / integration.REPORT) == report
            and price.sha256(read_regular(staging / integration.DIFF)) == body['hashes'][integration.DIFF],
            'Integration approval differs from the current staged bundle, reports or counts')


def preconditions(work, root, before):
    results, inputs, receipts = {}, {}, {}

    def gate(name, callback, warn=False):
        try:
            detail = callback()
            results[name] = ('FAIL (warning only)' if warn and detail else 'PASS', detail or '')
        except SAFE_ERRORS as error:
            results[name] = ('FAIL (warning only)' if warn else 'FAIL', str(error))

    def receipt_file(name):
        path = work / name
        body = read_regular(path)
        receipts[name] = read_json(path)
        inputs.setdefault('receipts', {})[name] = price.sha256(body)
        require(digest(path) == inputs['receipts'][name], f'{name} changed during verification')
        return inputs['receipts'][name]

    def baseline():
        value = before.get('data/restaurants.txt')
        require(len(before) == EXPECTED_DATA_FILES and value == RESTAURANTS,
                f'Expected {EXPECTED_DATA_FILES} protected files and baseline SHA-256 {RESTAURANTS}, found {len(before)} and {value}')
        return value

    def zones():
        value = before.get('data/destination_zones.txt')
        require(value is not None, 'Missing data/destination_zones.txt')
        return value

    def branch():
        name = git(root, 'branch', '--show-current')
        require(name == BRANCH, f'Expected {BRANCH}, found {name or "detached HEAD"}')
        return name

    def bundles():
        geo, approved = receipts[GEO_RECEIPT], receipts[INTEGRATION_RECEIPT]
        verify_geo(work, root, geo)
        verify_integration(work, root, approved)
        staging = integration.staging_path(work)
        inputs['sums'] = {group: price.sha256(read_regular(staging / group / 'SHA256SUMS'))
                          for group in ('geo', 'price')}
        expected = {'restaurants.txt': approved['hashes'][integration.CANDIDATE],
                    'destination_zones.txt': geo['hashes']['staged']['destination_zones.txt']}
        require(approved['hashes']['geoFiles']['destination_zones.txt'] == expected['destination_zones.txt'],
                'Owner receipts disagree on destination zones')
        inputs['files'] = {}
        for name, source in TARGETS.items():
            value = price.sha256(read_regular(staging / source))
            require(value == expected[name], f'Approved source changed: {source}')
            inputs['files'][name] = {'old': before[f'data/{name}'], 'new': value}
        return 'Both owner manifests, both bundles, their checksum lists, and approved files match'

    gate('Geo approval receipt exists', lambda: receipt_file(GEO_RECEIPT))
    gate('Integration approval receipt exists', lambda: receipt_file(INTEGRATION_RECEIPT))
    gate('Protected restaurant baseline and file count', baseline)
    gate('Current destination zones hash', zones)
    gate('Approved hashes and bundle integrity', bundles)
    def backend_source():
        backend = root / 'backend'
        paths = [backend / 'pom.xml', *(path for path in (backend / 'src').rglob('*') if path.is_file())]
        source = {path.relative_to(backend).as_posix(): price.sha256(read_regular(path)) for path in paths}
        inputs['backendSourceSha256'] = price.sha256(canonical(source))
        return inputs['backendSourceSha256']

    gate('Current branch', branch)
    gate('Backend source fingerprint', backend_source)
    gate('Backend and tools working tree clean',
         lambda: git(root, 'status', '--porcelain=v1', '--untracked-files=all', '--', 'backend/', 'tools/'), warn=True)
    return results, inputs


def blockers(results):
    return [name for name, (status, _) in results.items() if status == 'FAIL']


def checked_sources(work, inputs):
    staging = integration.staging_path(work)
    payload = {}
    for name, source in TARGETS.items():
        body = read_regular(staging / source)
        require(price.sha256(body) == inputs['files'][name]['new'], f'Staged source changed: {source}')
        payload[name] = body
    return payload


def put(dataset, name, body, *, allowed=TARGETS):
    """Atomically replace one existing, allowlisted data file on the same volume."""
    require(name in allowed and Path(name).name == name and dataset.name == 'data' and dataset.resolve() == dataset, 'Invalid promotion target')
    path = dataset / name
    integration.safe_file(path)
    mode = stat.S_IMODE(path.stat().st_mode)
    temp = None
    try:
        with tempfile.NamedTemporaryFile(dir=dataset, prefix='.promotion-', delete=False) as handle:
            temp = Path(handle.name)
            handle.write(body)
            handle.flush()
            os.fsync(handle.fileno())
        temp.chmod(mode)
        os.replace(temp, path)
    finally:
        if temp is not None:
            temp.unlink(missing_ok=True)


def suite_results(backend):
    metrics = Counter()
    cases, failures = {}, {}
    for path in sorted((backend / 'target/surefire-reports').glob('TEST-*.xml')):
        suite = ElementTree.parse(path).getroot()
        for name in ('tests', 'failures', 'errors', 'skipped'):
            metrics[name] += int(suite.attrib[name])
        for case in suite.findall('testcase'):
            key = f"{case.attrib['classname']}#{case.attrib['name']}"
            # Surefire appends the signature to tests that receive JUnit-injected arguments.
            method = key.split('(', 1)[0]
            if method in BASELINE_ASSERTIONS:
                key = method
            failure, error = case.find('failure'), case.find('error')
            if failure is not None or error is not None:
                element = failure if failure is not None else error
                failures[key] = element.get('message', '')
            cases[key] = ('FAIL' if key in failures else 'SKIP' if case.find('skipped') is not None else 'PASS')
    require(metrics['tests'] > 0, 'Maven produced no JUnit test results')
    return dict(metrics), cases, failures


def maven(backend, data, log, tests=None):
    args = [tool('mvn'), '-o', '-q', f'-Dapp.data-dir={data}',
            f'-Dgeo.data={data}', f'-Dprice.candidate={data / "restaurants.txt"}',
            f'-Dintegration.zones={data / "destination_zones.txt"}']
    if tests:
        args.append('-Dtest=' + tests)
    env = {**os.environ, 'COLLECTION_PYTHON': sys.executable, 'PYTHONDONTWRITEBYTECODE': '1'}
    result = subprocess.run([*args, 'test'], cwd=backend, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                            timeout=600, env=env)
    atomic(log, result.stdout)
    return result.returncode, result.stdout.decode('utf-8', 'replace')


def rehearse(root, output, expected_data, payload=None, *, full=True):
    # Include the backend beside data so tests that hard-code ../data exercise the copy.
    temp_root = Path(tempfile.gettempdir()).resolve()
    require(not temp_root.is_relative_to(root), 'The system temp directory must be outside the checkout')
    with tempfile.TemporaryDirectory(prefix='promotion-sim-', dir=temp_root) as temp:
        isolated = Path(temp).resolve()
        data, backend = isolated / 'data', isolated / 'backend'
        shutil.copytree(root / 'data', data)
        require(snapshot(isolated) == expected_data, 'Copied dataset does not match the expected input')
        original = {name: (data / name).read_bytes() for name in TARGETS}
        expected_copy = dict(expected_data)
        for name, body in (payload or {}).items():
            put(data, name, body)
            expected_copy[f'data/{name}'] = price.sha256(body)
        shutil.copytree(root / 'backend/src', backend / 'src')
        shutil.copyfile(root / 'backend/pom.xml', backend / 'pom.xml')
        if full:
            shutil.copytree(root / 'tools/collection', isolated / 'tools/collection',
                            ignore=shutil.ignore_patterns('__pycache__', '*.pyc'))
        label = 'simulation_maven.log' if full else 'apply_maven.log'
        exit_code, stdout = maven(backend, data, output / label, None if full else 'GeoStagingCompatibilityTest')
        stats, cases, failures = suite_results(backend)
        marker = integration.java_marker(EXPECTED_COUNTS)
        geo_case = 'com.foodnotfound.GeoStagingCompatibilityTest#'
        require(marker in stdout.splitlines()
                and all(cases.get(geo_case + case) == 'PASS' for case in
                        ('actualCandidateLoadsFromIsolatedCopy', 'actualPriceCandidateLoadsFromIsolatedCopy')),
                f'Java compatibility failed, see {label}')
        require(snapshot(isolated) == expected_copy, 'Java tests changed the disposable dataset')
        for key, message in failures.items():
            require(full and key in BASELINE_ASSERTIONS and BASELINE_ASSERTIONS[key] in message,
                    f'Unexpected Maven failure: {key}. See {label}')
        require(not stats['errors'] and stats['failures'] == len(failures)
                and (exit_code == 0 if not failures else exit_code == 1),
                f'Maven exited {exit_code}, see {label}')
        baseline_proof = []
        if failures:
            # Confirm those exact tests pass when given the original files in the same copy.
            for name, body in original.items():
                put(data, name, body)
            require(snapshot(isolated) == expected_data, 'Could not restore the baseline inside the simulation')
            selectors = ','.join(failures)
            baseline_exit, _ = maven(backend, data, output / 'baseline_assertions_maven.log', selectors)
            _, baseline_cases, _ = suite_results(backend)
            require(baseline_exit == 0 and all(baseline_cases.get(key) == 'PASS' for key in failures)
                    and snapshot(isolated) == expected_data, 'Baseline assertions did not reproduce cleanly')
            baseline_proof = sorted(failures)
        return {'java': marker, 'mavenExit': exit_code, 'maven': stats,
                'baselineOnlyFailures': {key: failures[key] for key in baseline_proof}}


def hash_mentions(root):
    matches = []
    files = [root / 'AGENTS.md']
    for folder in ('docs', 'tools'):
        for parent, dirs, names in os.walk(root / folder):
            dirs[:] = [name for name in dirs if name not in {'node_modules', '__pycache__'}]
            files.extend(Path(parent) / name for name in names
                         if Path(name).suffix.lower() in {'.md', '.txt', '.py', '.ps1', '.sh'})
    for path in sorted(files):
        for number, line in enumerate(path.read_text(encoding='utf-8-sig', errors='replace').splitlines(), 1):
            if RESTAURANTS[:8] in line.lower():
                matches.append(f'{path.relative_to(root).as_posix()}:{number}')
    return matches


def describe_changes(root, payload):
    old = (root / 'data/restaurants.txt').read_bytes()
    before = price.restaurant_table(old, 'baseline')
    after = price.restaurant_table(payload['restaurants.txt'], 'candidate')
    changed = price.column_diff(before, after, {'zoneId', *price.PRICE_FIELDS}, 'Promotion vs baseline')
    zones = [(root / 'data/destination_zones.txt').read_bytes(), payload['destination_zones.txt']]
    headers = [{parts[1]: parts[2:] for parts in (line.split(b'|') for line in body.splitlines()
                if line.startswith(b'ZONE|'))} for body in zones]
    former, future = headers
    return {
        'restaurants.txt': f'{len(before[2])} -> {len(after[2])} rows; changed cells by column: {dict(sorted(changed.items()))}',
        'destination_zones.txt': f'{len(former)} -> {len(future)} ZONE records; '
        f'header IDs added={len(future.keys() - former.keys())}, removed={len(former.keys() - future.keys())}, '
        f'changed shared headers={sum(former[k] != future[k] for k in former.keys() & future.keys())}; '
        f'point records {sum(line.startswith(b"P|") for line in zones[0].splitlines())} -> '
        f'{sum(line.startswith(b"P|") for line in zones[1].splitlines())}',
    }


def gate_text(results):
    lines = []
    for name, (status, detail) in results.items():
        lines.append(f'{name}: {status}')
        lines.extend(f'  {line}' for line in detail.splitlines())
    return lines


def token_for(body):
    return price.sha256(canonical(body))[:12]


def render_plan(root, output, results, body, changes, token):
    simulation = body['simulation']
    lines = ['Promotion rehearsal | repository data unchanged', *gate_text(results), '', 'Two files to copy:']
    for name, hashes in body['inputs']['files'].items():
        lines.extend([f'  data/{name}', f"    old SHA-256 {hashes['old']}", f"    new SHA-256 {hashes['new']}",
                      f'    {changes[name]}'])
    lines.extend(['', 'New protected restaurants.txt SHA-256: ' + body['inputs']['files']['restaurants.txt']['new'],
                  '', simulation['java'], 'The Java destination list excludes Z99.', f"Copied-data Maven exit {simulation['mavenExit']}: {simulation['maven']}",
                  *[f'  Verified baseline-only failure: {name}: {message}'
                    for name, message in simulation['baselineOnlyFailures'].items()],
                  '', 'Tests that read or expect dataset-specific facts:', *['  ' + item for item in DATA_TESTS],
                  '', f'At apply, create local Git tag {TAG} at the pre-promotion HEAD.',
                  f'Rollback: restore both files from {(output / "backup").relative_to(root).as_posix()}/ '
                  'and verify the old hashes listed above. The tag identifies the pre-promotion code checkpoint.',
                  'Commit any eventual data changes separately from code.',
                  '', 'Locations mentioning the baseline SHA-256:', *['  ' + item for item in hash_mentions(root)],
                  '', f'Owner token: {token}',
                  f'py -3.11 -B tools/integration/promote_integration.py --apply --reviewer "<name>" --confirm {token}'])
    return ('\n'.join(lines) + '\n').encode()


def dry_run(work=WORK, root=ROOT):
    work, root, output = layout(work, root)
    before = snapshot(root)
    print('restaurants.txt SHA-256 before:', before.get('data/restaurants.txt'), flush=True)
    atomic(output / RUN_STATUS, canonical({'state': 'RUNNING'}))
    completed = False
    try:
        results, inputs = preconditions(work, root, before)
        report = '\n'.join(gate_text(results)) + '\n'
        atomic(output / 'promotion_preconditions.txt', report.encode())
        print(report, end='', flush=True)
        require(not blockers(results), 'Promotion preconditions failed: ' + ', '.join(blockers(results)))
        payload = checked_sources(work, inputs)
        changes = describe_changes(root, payload)
        simulation = rehearse(root, output, before, payload)
        fresh_results, fresh_inputs = preconditions(work, root, snapshot(root))
        require(not blockers(fresh_results) and fresh_inputs == inputs and snapshot(root) == before,
                'Inputs or protected data changed during the rehearsal')
        body = {'inputs': inputs, 'protectedBefore': before, 'simulation': simulation}
        token = token_for(body)
        plan = render_plan(root, output, results, body, changes, token)
        atomic(output / PLAN, plan)
        atomic(output / MANIFEST, canonical({'body': body, 'token': token, 'planSha256': price.sha256(plan)}))
        print(simulation['java'], flush=True)
        completed = True
        print(f'Owner token: {token}', flush=True)
        return token
    finally:
        after = snapshot(root)
        atomic(output / 'promotion_protected_data_check.json',
               canonical({'before': before, 'after': after, 'identical': before == after}))
        print('restaurants.txt SHA-256 after:', after.get('data/restaurants.txt'), flush=True)
        print(f'Data files before={len(before)} after={len(after)} unchanged={before == after}', flush=True)
        passed = completed and after == before
        atomic(output / RUN_STATUS, canonical({'state': 'COMPLETE', 'token': token} if passed else {'state': 'FAILED'}))
        require(after == before, 'Protected dataset changed during dry run')


def mark_rollback(root, *, tag=TAG):
    head = git(root, 'rev-parse', 'HEAD')
    if git(root, 'tag', '--list', tag):
        require(git(root, 'rev-list', '-n', '1', tag) == head, f'Existing {tag} tag points to another commit')
    else:
        git(root, 'tag', tag, head)
    return head


def apply(reviewer, token, work=WORK, root=ROOT):
    work, root, output = layout(work, root)
    require(bool(reviewer.strip()) and all(ord(char) >= 32 for char in reviewer), 'A typed reviewer is required')
    saved = read_json(integration.safe_file(output / MANIFEST))
    plan = read_regular(output / PLAN)
    body = saved['body']
    require(token == saved['token'] == token_for(body) and saved['planSha256'] == price.sha256(plan),
            'Token mismatch or stale dry-run plan')
    require(read_json(integration.safe_file(output / RUN_STATUS)) == {'state': 'COMPLETE', 'token': token},
            'The last dry run did not complete successfully')
    receipt, backup, lock = output / RECEIPT, output / 'backup', output / 'promotion.apply.lock'
    with lock.open('xb'):
        pass
    try:
        require(not receipt.exists() and not backup.exists(), 'Existing receipt or backup must be preserved')
        before = snapshot(root)
        results, inputs = preconditions(work, root, before)
        require(not blockers(results) and inputs == body['inputs'] and before == body['protectedBefore'],
                'Promotion inputs changed or preconditions failed. Run the dry run again.')
        payload = checked_sources(work, inputs)
        original = {name: read_regular(root / 'data' / name) for name in TARGETS}
        require(all(price.sha256(blob) == inputs['files'][name]['old'] for name, blob in original.items()),
                'Baseline changed before backup')
        backup.mkdir()
        for name, blob in original.items():
            atomic(backup / name, blob)
            require(digest(backup / name) == inputs['files'][name]['old'], f'Backup verification failed: {name}')
        commit = mark_rollback(root)
        require(snapshot(root) == before, 'Protected dataset changed before replacement')
        expected = {**before, **{f'data/{name}': price.sha256(blob) for name, blob in payload.items()}}
        try:
            for name, blob in payload.items():
                put(root / 'data', name, blob)
            require(snapshot(root) == expected, 'Post-copy SHA-256 verification failed')
            applied = rehearse(root, output, expected, full=False)
            require(snapshot(root) == expected, 'Post-loader SHA-256 verification failed')
            atomic(receipt, canonical({'method': 'OWNER_PROMOTION_CONFIRMATION', 'reviewer': reviewer.strip(),
                                       'token': token, 'appliedAtUtc': now(), 'rollbackTag': TAG, 'head': commit,
                                       'inputs': inputs, 'simulation': body['simulation'], 'postApply': applied}))
        except BaseException:
            recovery_errors = []
            for name in TARGETS:
                try:
                    put(root / 'data', name, read_regular(backup / name))
                except SAFE_ERRORS as rollback_error:
                    recovery_errors.append(f'{name}: {rollback_error}')
            require(not recovery_errors and snapshot(root) == before,
                    f'Rollback verification failed. Recover from {backup}. Errors: {recovery_errors}')
            raise
        return receipt
    finally:
        lock.unlink()


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__, epilog='An AI agent must have the owner message '
                                     'I CONFIRM PROMOTION <token> before invoking --apply.')
    parser.add_argument('--apply', action='store_true')
    parser.add_argument('--reviewer')
    parser.add_argument('--confirm')
    args = parser.parse_args()
    if args.apply != bool(args.reviewer and args.confirm) or (not args.apply and (args.reviewer or args.confirm)):
        parser.error('--apply requires both --reviewer and --confirm')
    try:
        if args.apply:
            print(apply(args.reviewer, args.confirm))
        else:
            dry_run()
    except SAFE_ERRORS + (ElementTree.ParseError,) as error:
        parser.exit(1, f'Promotion stopped: {error}\n')

