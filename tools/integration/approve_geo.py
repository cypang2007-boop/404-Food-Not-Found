"""Record a human-confirmed geography receipt, with no promotion action."""
import argparse
import hashlib
import re

from geo_common import LIMITATION, PREVIEW, ROOT, WORK, atomic, canonical, digest, inputs, now, read_json

from geo_waivers import checked_waivers, evidence_levels, probe_attempts

ATTESTATION = "Owner confirmed integration of the team lead's finalized geographical dataset. " + LIMITATION


def manifest(work=WORK, root=ROOT):
    original_hashes = inputs(work, root)
    validation = read_json(work / 'geo_validation.json')
    stages = read_json(work / 'pipeline_state.json')
    waivers = checked_waivers(validation, work)
    if any(stages.get(name, {}).get('status') != 'COMPLETE' for name in
           ('preflight','prepare','fetch','convert','reconstruct','compare','stage','compatibility','tests')):
        raise ValueError('The pipeline is not complete')
    compat = work / 'java_compatibility.json'
    if read_json(compat)['status'] != 'PASS' or any(
            value != 'PASS' for value in read_json(work / 'geo_tests.json')['suites'].values()):
        raise ValueError('Compatibility or test gates did not pass')
    if validation['hashes'] != original_hashes or any(digest(work/'snapshots'/name) != sha
                                                    for name, sha in validation['snapshotHashes'].items()):
        raise ValueError('Validated inputs or snapshots changed')
    for item in read_json(work/'snapshots/retrieval.json').values():
        if digest(work/item['path']) != item['sha256']:
            raise ValueError('Raw snapshot changed')
    staged = work / 'staging/geo'
    expected = {'zone_registry.txt','zone_assignments.txt','cluster_assignments.txt','destination_zones.txt',
                'restaurants_zone_candidate.txt','zone_boundaries.geojson','geo_provenance.txt'}
    if waivers:
        expected.add('boundary_exceptions.csv')
    checksums = {}
    for line in (staged/'SHA256SUMS').read_text(encoding='utf-8').splitlines():
        sha, name = line.split('  ', 1)
        if name not in expected or name in checksums or not re.fullmatch(r'[0-9a-f]{64}', sha):
            raise ValueError('Invalid staged manifest entry')
        if digest(staged/name) != sha:
            raise ValueError('Staged file changed: ' + name)
        checksums[name] = sha
    if checksums.keys() != expected:
        raise ValueError('Missing staged file hash')
    return dict(staged=checksums, sumsSha256=digest(staged/'SHA256SUMS'),
                reportSha256=digest(work/'geo_validation_report.txt'), discrepanciesSha256=digest(work/'geo_discrepancies.csv'),
                previewSha256=PREVIEW, inputHashes=original_hashes, validationSha256=digest(work/'geo_validation.json'),
                snapshotManifestSha256=digest(work/'snapshots/snapshot_manifest.txt'),
                javaCompatibilitySha256=digest(compat), testsSha256=digest(work/'geo_tests.json'),
                gates=validation['gates'], waivers=waivers, probeEvidenceLevel=evidence_levels(waivers),
                supplementaryProbes=probe_attempts(work),
                warnings=validation['warnings'], source=validation['source'], limitation=LIMITATION)


def create_token(work=WORK, root=ROOT):
    body = manifest(work, root)
    token = hashlib.sha256(canonical(body)).hexdigest()[:12]
    atomic(work/'geo_confirmation_manifest.json', canonical(dict(body, token=token)))
    return token


def validate_waiver_acknowledgement(waivers, supplied, reason):
    required = sorted(row['waiver'] for row in waivers)
    if sorted(supplied) != required:
        raise ValueError('Supply exactly the waiver codes in the confirmation manifest')
    if required and (not reason.strip() or any(ord(char) < 32 for char in reason)):
        raise ValueError('A typed waiver reason is required')
    if not required and reason.strip():
        raise ValueError('A waiver reason requires a pending waiver')


def approve(reviewer, token, work=WORK, root=ROOT, *, waive=(), waive_reason=''):
    if not reviewer.strip() or any(ord(char) < 32 for char in reviewer):
        raise ValueError('A typed reviewer name is required')
    saved = work/'geo_confirmation_manifest.json'
    body = manifest(work, root)
    calculated = hashlib.sha256(canonical(body)).hexdigest()[:12]
    if token != calculated or saved.read_bytes() != canonical(dict(body, token=calculated)):
        raise ValueError('Token mismatch or stale manifest')
    validate_waiver_acknowledgement(body['waivers'], waive, waive_reason)
    path = work/'geo_integration_approval.json'
    if path.exists():
        raise ValueError('Existing geography receipt must be preserved')
    atomic(path, canonical(dict(method='OWNER_GEO_CONFIRMATION', reviewer=reviewer.strip(), token=token,
                                approvedAtUtc=now(), hashes=body, warnings=body['warnings'],
                                sourceStatus=body['source']['status'], waivers=body['waivers'],
                                probeEvidenceLevel=body['probeEvidenceLevel'],
                                waiveReason=waive_reason.strip(), attestation=ATTESTATION)))
    return path


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__, epilog='An AI agent may run this only if the owner’s own message '
        'contains the exact phrase I CONFIRM GEO <token> or, with a waiver, '
        'I CONFIRM GEO <token> WAIVE relation/14659148 for the Pantai Hillpark case. '
        'Otherwise print the owner command. ' + LIMITATION)
    parser.add_argument('--reviewer', required=True)
    parser.add_argument('--confirm', required=True)
    parser.add_argument('--waive', action='append', default=[])
    parser.add_argument('--waive-reason', default='')
    args = parser.parse_args()
    try:
        print(approve(args.reviewer, args.confirm, waive=args.waive, waive_reason=args.waive_reason))
    except (OSError, ValueError, KeyError) as error:
        parser.exit(1, str(error) + '\n')
