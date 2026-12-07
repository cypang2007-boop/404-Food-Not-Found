"""Validate owner-scoped Overture fields against the Phase 1 evidence."""

from collections import defaultdict
from datetime import datetime
import gzip
import hashlib
import json
import math
import re

from automation_common import rows
from batch_common import OVERTURE_SOURCE, digest, token_for
from make_review_page import local_file
from run_wave1 import normalized_phone


FILES = ('phase1_review_manifest.json', 'overture_extract.json', 'overture_places.jsonl.gz',
         'fact_evidence.jsonl', 'match_review.csv', 'fill_empty_provenance.csv', 'field_conflicts.csv')
PLACE_FIELDS = {'address': 'addresses', 'phone': 'phones', 'website': 'websites'}
SOURCE_KEYS = ('dataset', 'record_id', 'license', 'property', 'update_time')


def distance_metres(outlet, place):
    a, b, c, d = map(math.radians, (float(outlet['lat']), float(outlet['lon']), place['lat'], place['lon']))
    h = math.sin((a - c) / 2)**2 + math.cos(a) * math.cos(c) * math.sin((b - d) / 2)**2
    return 6371008.8 * 2 * math.asin(math.sqrt(min(h, 1)))


def extract_records(path, ids, expected_hash):
    content = hashlib.sha256()
    result = {}
    with gzip.open(path, 'rb') as stream:
        for line in stream:
            content.update(line)
            place = json.loads(line)
            if place['id'] in ids:
                if place['id'] in result:
                    raise ValueError('Duplicate place ID in the Overture extract')
                result[place['id']] = (hashlib.sha256(line.removesuffix(b'\n')).hexdigest(), place)
    if content.hexdigest() != expected_hash or result.keys() != ids:
        raise ValueError('Overture extract hash or referenced place IDs differ')
    return result


def verify_fact(row, proof, match, original, provider_hash, metadata, live):
    field = row['field']
    value = row['proposedValue']
    assets = {asset['https'] for asset in metadata['assets']}
    release = metadata['release']
    asset_pattern = (r'https://overturemaps-us-west-2\.s3\.us-west-2\.amazonaws\.com/release/'
                     + re.escape(release) + r'/theme=places/type=place/part-[\w.-]+\.parquet')
    if (proof['provider'] != OVERTURE_SOURCE or proof['release'] != release
            or any(proof[key] != row[key] for key in ('restaurantId', 'field', 'currentValue', 'proposedValue', 'sourceUrl'))
            or proof['retrievedAt'] != row['capturedAt'] or row['capturedAt'] != metadata['acquiredAtUtc']
            or proof['extractRecordSha256'] != provider_hash or row['sourceUrl'] != original['sourceAsset']
            or row['sourceUrl'] not in assets or not re.fullmatch(asset_pattern, row['sourceUrl'])
            or proof['matchClass'] != 'CONFIRMED' or match['matchReason'] != proof['matchReason']):
        raise ValueError('Overture supplement does not match the source evidence')
    prop = PLACE_FIELDS[field]
    values = original.get(prop) or []
    if field == 'address':
        values = [item.get('freeform') or '' for item in values]
    if value not in [item.strip() for item in values]:
        raise ValueError('Overture proposed value is missing from the provider field')
    sources = original['sources'] or []
    source_rows = [{key: source.get(key) for key in SOURCE_KEYS} for source in sources]
    upstream = json.loads(proof['upstreamRecords'])
    if (not upstream or any(source not in source_rows or not source['dataset'] or not source['record_id'] for source in upstream)
            or proof['upstreamDatasets'] != '; '.join(sorted({source['dataset'] for source in upstream}))
            or not proof['licences'].strip() or 'SOURCE_LICENCE_REVIEW' in proof['licences']
            or proof['sharesFoursquareUpstream'] != any('foursquare' in source['dataset'].casefold() for source in source_rows)):
        raise ValueError('Overture upstream identity, licence or Foursquare attribution is missing or inconsistent')
    distance = distance_metres(live[row['restaurantId']], original)
    recorded_distance = float(match['distanceMetres'])
    if not math.isfinite(distance) or not math.isfinite(recorded_distance) or abs(distance - recorded_distance) > 0.001:
        raise ValueError('Overture point-to-point match distance is inconsistent')
    if field in {'phone', 'address'} and match['sameBrand'] == 'True' and match['sameBuilding'] != 'True' and distance > 30:
        raise ValueError('Overture same-brand phone or address exceeds 30 m without a common building')


def validate_overture(stage, candidates, phone_candidates, baseline_hash, live):
    paths = {name: local_file(stage, name) for name in FILES}
    hashes = {name: digest(path) for name, path in paths.items()}
    phase1 = json.loads(paths['phase1_review_manifest.json'].read_bytes())
    metadata = json.loads(paths['overture_extract.json'].read_bytes())
    original_files = ('fact_evidence.jsonl', 'match_review.csv', 'field_conflicts.csv')
    if (token_for({key: value for key, value in phase1.items() if key != 'reviewFingerprint'}) != phase1['reviewFingerprint']
            or any(hashes[name] != phase1['files'][name] for name in original_files)
            or phase1['masterSha256'] != baseline_hash or metadata['masterSha256'] != baseline_hash
            or phase1['extractSha256'] != metadata['extractSha256'] or phase1['release'] != metadata['release']
            or not re.fullmatch(r'\d{4}-\d{2}-\d{2}\.\d+', metadata['release'])
            or not datetime.fromisoformat(metadata['acquiredAtUtc']).tzinfo):
        raise ValueError('Overture review inputs are stale or differ from Phase 1')
    references = {row['sourceRef'] for row in candidates}
    proofs = {}
    for line in paths['fact_evidence.jsonl'].read_bytes().splitlines():
        reference = 'sha256:' + hashlib.sha256(line).hexdigest()
        if reference in references:
            proofs[reference] = json.loads(line)
    provenance = rows(paths['fill_empty_provenance.csv'])
    views = {row['sourceRef']: row for row in provenance}
    if (len(references) != len(candidates) or proofs.keys() != references
            or len(provenance) != len(candidates) or views.keys() != references):
        raise ValueError('Overture fact hashes or field provenance do not match the candidates')
    accepted = [row for row in rows(paths['match_review.csv']) if row['matchClass'] == 'CONFIRMED']
    matches = {(row['restaurantId'], row['providerPlaceId']): row for row in accepted}
    if (len({row['restaurantId'] for row in accepted}) != len(accepted)
            or len({row['providerPlaceId'] for row in accepted}) != len(accepted)):
        raise ValueError('Overture outlet matches are not one-to-one')
    originals = extract_records(paths['overture_places.jsonl.gz'],
                                {proof['providerPlaceId'] for proof in proofs.values()}, metadata['extractSha256'])
    claims = defaultdict(set)
    for row in [*phone_candidates.values(), *rows(paths['field_conflicts.csv'])]:
        if row['field'] == 'phone':
            for value in row['proposedValue'].split(' | '):
                if (normalized := normalized_phone(value)):
                    claims[normalized].add(row['restaurantId'])
    for row in candidates:
        proof = proofs[row['sourceRef']]
        if any(views[row['sourceRef']].get(key) != str(value) for key, value in proof.items()):
            raise ValueError('Overture field provenance differs from the hashed evidence')
        place_id = proof['providerPlaceId']
        match = matches.get((row['restaurantId'], place_id))
        if match is None or match['sameBrand'] not in {'True', 'False'} or match['sameBuilding'] not in {'True', 'False'}:
            raise ValueError('Overture fact has no confirmed outlet match')
        provider_hash, place = originals[place_id]
        verify_fact(row, proof, match, place, provider_hash, metadata, live)
        if row['field'] == 'phone':
            normalized = normalized_phone(row['proposedValue'])
            if not normalized or claims[normalized] != {row['restaurantId']}:
                raise ValueError('An Overture phone is proposed for more than one outlet or is invalid')
    if any(digest(paths[name]) != value for name, value in hashes.items()):
        raise ValueError('Overture evidence changed during validation')
    return hashes
