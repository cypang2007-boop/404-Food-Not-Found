"""Resume geography staging. The owner approval is a separate command."""
import argparse
from collections import Counter
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile

from compare_geo import compare
from fetch_osm_snapshot import Overpass, fetch_snapshots
from geo_common import INPUTS, LIMITATION, ROOT, WORK, atomic, canonical, digest, guard, inputs, now, read_json
from geo_waivers import PROBES, probe_attempts
from prepare_geo_inputs import prepare
from stage_geo import stage

GEO = Path(__file__).with_name('geo')
STEPS = ('preflight', 'prepare', 'fetch', 'convert', 'reconstruct', 'compare', 'stage', 'compatibility', 'tests')
RESUME_ONLY = STEPS[:5]


def data_hashes(root):
    return {path.relative_to(root).as_posix(): digest(path) for path in sorted((root / 'data').rglob('*')) if path.is_file()}


def path_hashes(paths):
    return {str(path): digest(path) if path.is_file() else None for path in sorted(set(paths))}


class Pipeline:
    def __init__(self, work, force=None, resume=False):
        self.work, self.force, self.resume = guard(work), force, resume
        self.path = work / 'pipeline_state.json'
        self.state = read_json(self.path) if self.path.exists() else {}

    def run(self, name, in_paths, out_paths, callback, extra=None):
        in_paths, out_paths = list(in_paths), list(out_paths)
        def fingerprint():
            return dict(files=path_hashes(in_paths), extra=extra)
        before, old = fingerprint(), self.state.get(name, {})
        outputs = path_hashes(out_paths)
        if name != self.force and old.get('status') == 'COMPLETE' and old['inputs'] == before and old['outputs'] == outputs:
            print(f'{name}: SKIPPED (hashes match)', flush=True)
            return True
        if self.resume and name in RESUME_ONLY:
            raise ValueError(f'{name}: verified checkpoint missing or changed. Resume cannot rebuild upstream artifacts.')
        entry = dict(status='RUNNING', inputs=before, startedAtUtc=now())
        self.state[name] = entry
        atomic(self.path, canonical(self.state))
        try:
            callback()
            outputs = path_hashes(out_paths)
            if any(value is None for value in outputs.values()):
                raise ValueError('Step returned without all promised outputs')
            entry.update(status='COMPLETE', outputs=outputs, inputs=fingerprint())
        except (OSError, ValueError, KeyError, TypeError, subprocess.SubprocessError) as error:
            entry.update(status='BLOCKED', reason=str(error)[:4000])
        finally:
            entry['finishedAtUtc'] = now()
            atomic(self.path, canonical(self.state))
        print(f'{name}: {entry["status"]}' + (f' — {entry["reason"]}' if 'reason' in entry else ''), flush=True)
        return entry['status'] == 'COMPLETE'


def copy_sources(work, root):
    source = root.parent
    prep = source / 'Claude outputs/2026-12-02_teamlead_integration/geo_prep'
    for number, name in enumerate(INPUTS):
        target = work / name
        if target.exists():
            continue
        original = (source if number < 2 else prep) / name
        try:
            atomic(target, original.read_bytes())
        except OSError as error:
            raise ValueError(f'Cannot read authoritative input {original}: {error}') from error
    return inputs(work, root)


def tool(name):
    path = shutil.which(name + '.cmd') if os.name == 'nt' and name in {'mvn', 'npm'} else None
    path = path or shutil.which(name)
    if not path:
        raise ValueError('Required tool unavailable: ' + name)
    return path


def command(args, cwd, log=None, timeout=600):
    result = subprocess.run(args, cwd=cwd, capture_output=True, timeout=timeout,
                            env={**os.environ, 'COLLECTION_PYTHON': sys.executable})
    output = (result.stdout + result.stderr).decode('utf-8', 'replace')
    if log:
        atomic(log, output.encode())
    if result.returncode:
        raise ValueError(f'{Path(args[0]).name} exited {result.returncode}: {output[-2500:]}')
    return output


def preflight(work, root):
    hashes = inputs(work, root)
    probe = work / 'connectivity_probe.json'
    if not probe.exists():
        endpoint = 'https://overpass-api.de/api/status'
        try:
            Overpass().request(endpoint)
            result = 'HTTP 200'
        except OSError as error:
            result = str(error)
        atomic(probe, canonical(dict(endpoint=endpoint, result=result, checkedAtUtc=now())))
    if any(not value.startswith('https://registry.npmjs.org/') for value in (
            x['resolved'] for x in read_json(GEO / 'package-lock.json')['packages'].values() if 'resolved' in x)):
        raise ValueError('Node lockfile uses an endpoint outside the approved npm registry')
    command([tool('npm'), 'ci', '--ignore-scripts', '--no-audit', '--no-fund', '--registry=https://registry.npmjs.org/'],
            GEO, work / 'npm_ci.log')
    versions = dict(python=sys.version.split()[0], node=command([tool('node'), '--version'], GEO).strip(),
                    npm=command([tool('npm'), '--version'], GEO).strip(),
                    maven=command([tool('mvn'), '--version'], root).splitlines()[0])
    atomic(work / 'preflight.json', canonical(dict(hashes=hashes, tools=versions, connectivity=read_json(probe),
                                                   dataFiles=len(data_hashes(root)), limitation=LIMITATION)))


def node_step(mode, work, root):
    inputs(work, root)
    command([tool('node'), str(GEO / 'reconstruct_zones.mjs'), mode, str(work), str(root / 'data/restaurants.txt')],
            GEO, work / f'node_{mode}.log', timeout=360)


def snapshot_manifest(work):
    snapshots = work / 'snapshots'
    metadata = read_json(snapshots / 'retrieval.json')
    lines = [LIMITATION, 'path | source query | endpoint | OSM base UTC | retrieval UTC | element/feature counts | SHA-256']
    for name, row in sorted(metadata.items()):
        path = work / row['path']
        if digest(path) != row['sha256']:
            raise ValueError('Raw snapshot provenance hash mismatch: ' + name)
        counts = dict(Counter(item['type'] for item in read_json(path)['elements']))
        lines.append(' | '.join(map(str, (row['path'], f'{name} querySha256={row["querySha256"]}', row['endpoint'],
                     row['osmTimestamp'], row['retrievedAtUtc'], counts, row['sha256']))))
    for name, label in (('q1_relations.geojson','q1'),('q2_localities.geojson','q2'),('q3_roads.json','q3')):
        path = snapshots / name
        if not path.exists():
            continue
        body = read_json(path)
        if label != 'q3':
            conversion = read_json(snapshots / f'{label}_conversion.json')
            if conversion['sha256'] != digest(path):
                raise ValueError('Converted snapshot changed: ' + name)
            origins = [row for row in metadata.values() if row['path'] == conversion['raw']]
        else:
            origins = [metadata['q3']] if metadata.get('q3', {}).get('sha256') == digest(path) else [metadata[x] for x in ('q3a','q3b') if x in metadata]
        if not origins:
            raise ValueError('Derived snapshot has no raw provenance: ' + name)
        counts = dict(Counter(item['type'] for item in body.get('elements', body.get('features', []))))
        lines.append(' | '.join(map(str, (f'snapshots/{name}', ', '.join(row['path'] for row in origins),
            ', '.join(row['endpoint'] for row in origins), ', '.join(row['osmTimestamp'] for row in origins),
            ', '.join(row['retrievedAtUtc'] for row in origins), counts, digest(path)))))
    for relation, pair in sorted(probe_attempts(work).items()):
        for mode, attempts in pair.items():
            for row in attempts:
                lines.append(' | '.join(map(str, (row.get('path', '(no raw response)'),
                    f'SUPPLEMENTARY_PROBE relation/{relation} {mode} {row["result"]} {row["sourceQuery"]}',
                    row['endpoint'], row.get('osmTimestamp', ''), row['retrievedAtUtc'], row.get('elements', ''),
                    row.get('sha256', ''), row.get('error', '')))))
    atomic(snapshots / 'snapshot_manifest.txt', ('\n'.join(lines) + '\n').encode())


def compatibility(work, root):
    inputs(work, root)
    with tempfile.TemporaryDirectory(prefix='geo-java-copy-') as temp:
        dataset = Path(temp) / 'data'
        shutil.copytree(root / 'data', dataset)
        staged = work / 'staging/geo'
        shutil.copyfile(staged / 'restaurants_zone_candidate.txt', dataset / 'restaurants.txt')
        shutil.copyfile(staged / 'destination_zones.txt', dataset / 'destination_zones.txt')
        command([tool('mvn'), '-o', '-q', '-Dtest=GeoStagingCompatibilityTest,ZoneAssignerTest,ClassifyExportTest',
                 f'-Dgeo.data={dataset}', 'test'], root / 'backend', work / 'java_staging.log')
    atomic(work / 'java_compatibility.json', canonical(dict(status='PASS', limitation=LIMITATION)))


def tests(work, root):
    inputs(work, root)
    results = {}
    suites = {'python_collection': ([sys.executable,'-B','-m','unittest','discover','-s','tools/collection','-p','test_*.py'],root),
              'python_geo': ([sys.executable,'-B','-m','unittest','discover','-s','tools/integration','-p','test_*.py'],root),
              'node': ([tool('node'),'--test'],GEO), 'maven': ([tool('mvn'),'-o','-q','test'],root/'backend')}
    for name, (args, cwd) in suites.items():
        try:
            command(args, cwd, work / f'test_{name}.log')
            results[name] = 'PASS'
        except (OSError, ValueError, subprocess.SubprocessError) as error:
            results[name] = str(error)
    atomic(work / 'geo_tests.json', canonical(dict(suites=results, limitation=LIMITATION)))
    if any(result != 'PASS' for result in results.values()):
        raise ValueError('At least one test suite failed; see geo_tests.json and suite logs')


def pipeline(work=WORK, root=ROOT, force=None, status=False, max_waivers=5, resume=False):
    work = guard(work)
    runner = Pipeline(work, force, resume)
    if status:
        for key in STEPS:
            row = runner.state.get(key, {})
            print(f'{key}: {row.get("status", "NOT_RUN")} {row.get("reason", "")}')
        print(LIMITATION)
        return 0
    before = data_hashes(root)
    source = [work / name for name in INPUTS] + [root / 'data/restaurants.txt']
    snap = work / 'snapshots'
    raw = [snap / 'raw' / f'{name}_raw.json' for name in ('q1','q2','q3','q3a','q3b','q1_fallback')]
    raw_index = [snap / 'retrieval.json', *raw]
    converted = [snap / 'q1_relations.geojson', snap / 'q2_localities.geojson',
                 snap / 'q1_conversion.json', snap / 'q2_conversion.json']
    road = snap / 'q3_roads.json'
    replay = [work / name for name in ('reconstruction.json','reconstructed_preview.json','zone_boundaries.geojson')]
    validation = [work / name for name in ('geo_validation.json','geo_validation_report.txt','geo_discrepancies.csv')]
    manifest = snap / 'snapshot_manifest.txt'
    prepared = work / 'geo_inputs.json'
    out_stage = work / 'staging/geo/SHA256SUMS'
    test_files = list((root/'tools/integration').glob('*.py')) + list(GEO.glob('*.mjs'))
    check = lambda: inputs(work, root)
    try:
        if resume:
            check()
        else:
            copy_sources(work, root)
        pre = runner.run('preflight', source + [GEO/'package-lock.json'], [work/'preflight.json', GEO/'node_modules/.package-lock.json'], lambda: preflight(work, root))
        prep = runner.run('prepare', source, [prepared], lambda: prepare(work, root))
        if prep:
            runner.run('fetch', [*source, prepared, *raw_index], [snap/'fetch_status.json'],
                       lambda: fetch_snapshots(work, force=('q1','q2','q3','q3a','q3b','q1_fallback') if force == 'fetch' else ()))
            have_boundaries = all(path.exists() for path in raw[:2])
            if pre and have_boundaries:
                converted_ok = runner.run('convert', [*source,*raw_index,GEO/'reconstruct_zones.mjs'],
                                          [*converted, manifest], lambda: (node_step('convert', work, root), snapshot_manifest(work)))
                if converted_ok and road.exists():
                    runner.run('reconstruct', [*source,*converted,road,GEO/'reconstruct_zones.mjs'], replay,
                               lambda: node_step('reconstruct', work, root))
                if converted_ok and not resume and (snap / PROBES).exists():
                    snapshot_manifest(work)
                    runner.state['convert']['outputs'][str(manifest)] = digest(manifest)
                    atomic(runner.path, canonical(runner.state))
            verified_inputs = [snap / name for name in ('retrieval.json', 'fetch_status.json', PROBES)]
            probe_raw = sorted((snap / 'raw').glob('probe_relation_*.*'))
            compared = runner.run('compare', [*source,*converted,road,*replay,*raw_index,*verified_inputs,*probe_raw,
                                   Path(__file__).with_name('compare_geo.py'), Path(__file__).with_name('geo_waivers.py')],
                       validation, lambda: compare(work, root, max_waivers), extra=max_waivers)
            staged = compared and runner.run('stage', [*source,*validation,*replay,manifest,work/'frozen_zone_registry.txt'], [out_stage],
                                lambda: stage(work, root))
            if staged:
                runner.run('compatibility', [out_stage,*validation], [work/'java_compatibility.json'],
                           lambda: compatibility(work, root))
        if pre:
            runner.run('tests', [*source,*test_files,root/'backend/pom.xml'], [work/'geo_tests.json'], lambda: tests(work, root))
        check()
        if all(runner.state.get(name, {}).get('status') == 'COMPLETE' for name in STEPS):
            from approve_geo import create_token
            token = create_token(work, root)
            waivers = read_json(work / 'geo_confirmation_manifest.json')['waivers']
            approval = f'py tools/integration/approve_geo.py --reviewer "<name>" --confirm {token}'
            if waivers:
                print('WAIVER_REQUIRED')
                approval += ''.join(f' --waive {row["waiver"]}' for row in waivers)
                approval += ' --waive-reason "<owner reason>"'
            print(f'Owner command: {approval}')
            print(LIMITATION)
            return 0
        print('No approval token. Review the pipeline state and validation report. ' + LIMITATION)
        return 1
    finally:
        after = data_hashes(root)
        atomic(work / 'protected_data_check.json', canonical(dict(before=before, after=after, identical=before == after,
                                                                  limitation=LIMITATION)))
        print('restaurants.txt SHA-256 before:', before.get('data/restaurants.txt'))
        print('restaurants.txt SHA-256 after:', after.get('data/restaurants.txt'))
        print(f'Data files before={len(before)} after={len(after)} unchanged={before == after}')
        if before != after:
            raise ValueError('Protected data snapshot changed during this run')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    upstream = parser.add_mutually_exclusive_group()
    upstream.add_argument('--resume', action='store_true', help='Reuse verified upstream artifacts without rebuilding them')
    parser.add_argument('--status', action='store_true')
    upstream.add_argument('--force-step', choices=STEPS)
    parser.add_argument('--max-waivable-relations', type=int, choices=range(6), default=5)
    args = parser.parse_args()
    try:
        sys.exit(pipeline(force=args.force_step, status=args.status, max_waivers=args.max_waivable_relations,
                          resume=args.resume))
    except (OSError, ValueError, KeyError) as error:
        parser.exit(1, str(error) + '\n')
