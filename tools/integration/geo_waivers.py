"""Authenticate missing-relation evidence and enforce the narrow staging gate."""
from datetime import datetime, timedelta
import hashlib
import re

from fetch_osm_snapshot import ENDPOINTS, document, queries
from geo_common import digest, read_json

GATES = {'previewIntegrity', 'diameter', 'majorRoads', 'usedFeatures', 'reconstruction'}
PROBES = 'relation_probes.json'
CODE = 'MISSING_USED_RELATION:'
CURRENT_AND_HISTORICAL_EMPTY = 'CURRENT_AND_HISTORICAL_EMPTY'
HISTORICAL_EMPTY_CURRENT_UNAVAILABLE = 'HISTORICAL_EMPTY_CURRENT_UNAVAILABLE'
CURRENT_PRESENT_MESSAGE = ('A current-date probe returned the relation. '
                           'Re-run Q1 through the normal fetch path before staging.')


def date_not_supported(body):
    return bool(re.search(rb'(?:attic|historical|date query).{0,80}(?:not (?:supported|available)|unsupported)'
                          rb'|(?:no attic data|unsupported date)', body, re.I))


def probe_query(relation, historical=False):
    date = '[date:"2026-11-25T00:00:00Z"]' if historical else ''
    return f'[out:json][timeout:60]{date};relation({relation});out ids meta;'


def probe_attempts(work):
    path = work / 'snapshots' / PROBES
    if not path.is_file():
        return {}
    payload = read_json(path)
    for relation, pair in payload.items():
        if not re.fullmatch(r'[1-9][0-9]*', relation) or set(pair) != {'current', 'historical'}:
            raise ValueError('Invalid probe evidence index')
        for mode, attempts in pair.items():
            for row in attempts:
                if row['endpoint'] not in ENDPOINTS or row['sourceQuery'] != probe_query(relation, mode == 'historical'):
                    raise ValueError('Unexpected probe query or endpoint')
                stamp = datetime.fromisoformat(row['retrievedAtUtc'])
                result = row['result']
                if (stamp.utcoffset() != timedelta(0)
                        or result not in {'ABSENT', 'PRESENT', 'ERROR', 'DATE_QUERY_UNSUPPORTED'}
                        or (result in {'ERROR', 'DATE_QUERY_UNSUPPORTED'} and not row.get('error', '').strip())):
                    raise ValueError('Probe attempt is missing a valid UTC time, result or error')
                if result == 'DATE_QUERY_UNSUPPORTED' and mode != 'historical':
                    raise ValueError('Unsupported date result is only valid for historical probes')
                if 'path' not in row and row['result'] in {'PRESENT', 'ABSENT', 'DATE_QUERY_UNSUPPORTED'}:
                    raise ValueError('Probe result has no raw evidence')
                if 'path' not in row:
                    continue
                if (not re.fullmatch(rf'snapshots/raw/probe_relation_{relation}_{mode}(?:_attempt[0-9]+)?\.(?:json|txt)', row['path'])
                        or digest(work / row['path']) != row['sha256']):
                    raise ValueError('Probe raw evidence changed')
                if row['result'] == 'DATE_QUERY_UNSUPPORTED' and (mode != 'historical' or not date_not_supported(
                        (work / row['path']).read_bytes())):
                    raise ValueError('Date-query limitation has no raw evidence')
                if row['result'] in {'ABSENT', 'PRESENT'}:
                    body = read_json(work / row['path'])
                    elements = body['elements']
                    if (body.get('remark') or not body['osm3s']['timestamp_osm_base']
                            or body['osm3s']['timestamp_osm_base'] != row['osmTimestamp']
                            or not isinstance(elements, list) or len(elements) != row['elements']
                            or (row['result'] == 'PRESENT') != bool(elements)
                            or any(e.get('type') != 'relation' or e.get('id') != int(relation) for e in elements)):
                        raise ValueError('Probe result disagrees with raw evidence')
    return payload


def proven_absent(work, missing, limit, probes):
    if not missing or len(missing) > limit:
        return {}
    snap = work / 'snapshots'
    try:
        status = read_json(snap / 'fetch_status.json')
        if status['errors']:
            return {}
        entries = read_json(snap / 'retrieval.json')
        converted = read_json(snap / 'q1_conversion.json')
        index = next(entries[k] for k in ('q1', 'q1_fallback')
                     if k in entries and entries[k]['path'] == converted['raw'])
        query = queries(work / 'overpass_queries.md')[0]
        explicit = re.fullmatch(
            r'\s*\[out:json\]\[timeout:[0-9]+\];\s*relation\(id:([0-9]+(?:,[0-9]+)*)\);\s*out body geom;\s*',
            query)
        if explicit is None:
            return {}
        requested = set(map(int, explicit[1].split(',')))
        raw = work / index['path']
        value = document(raw.read_bytes())
        returned = {row['id'] for row in value['elements'] if row['type'] == 'relation'}
        if (index['endpoint'] not in ENDPOINTS or index['sourceQuery'] != query
                or index['querySha256'] != hashlib.sha256(query.encode()).hexdigest()
                or index['sha256'] != digest(raw) or converted['sha256'] != digest(snap / 'q1_relations.geojson')
                or index['osmTimestamp'] != value['osm3s']['timestamp_osm_base']
                or converted['osmTimestamp'] != index['osmTimestamp']
                or len(returned) != index['elements'] or len(returned) != len(value['elements'])
                or returned != requested - missing or not missing <= requested):
            return {}
        for key in ('q1', 'q1_fallback', 'q2'):
            if key not in entries:
                continue
            other = entries[key]
            path = work / other['path']
            if digest(path) != other['sha256'] or any(
                    row['type'] == 'relation' and row['id'] in missing
                    for row in document(path.read_bytes())['elements']):
                return {}
    except (OSError, ValueError, KeyError, TypeError, StopIteration):
        return {}
    outcomes = {}
    for relation in sorted(missing):
        pair = probes.get(str(relation), {})
        current = {row['result'] for row in pair.get('current', [])}
        historical = {row['result'] for row in pair.get('historical', [])}
        if 'PRESENT' in current | historical or 'ABSENT' not in historical:
            return {}
        if 'ABSENT' in current:
            outcomes[relation] = CURRENT_AND_HISTORICAL_EMPTY
        elif current == {'ERROR'}:
            outcomes[relation] = HISTORICAL_EMPTY_CURRENT_UNAVAILABLE
        else:
            return {}
    return outcomes


def checked_waivers(validation, work):
    gates = validation['gates']
    waivers = validation.get('waivers', [])
    if set(gates) != GATES or any(value != 'PASS' for key, value in gates.items() if key != 'usedFeatures'):
        raise ValueError('Geography gates contain HARD FAIL or NOT_RUN')
    if gates['usedFeatures'] == 'PASS' and not waivers:
        return []
    codes = [row['waiver'] for row in waivers]
    if (gates['usedFeatures'] != 'WAIVABLE_FAIL' or not 0 < len(codes) <= 5 or codes != sorted(set(codes))
            or any(not re.fullmatch(r'MISSING_USED_RELATION:relation/[1-9][0-9]*', code) for code in codes)
            or any(row['waiver'] != CODE + row['sourceRef'] for row in waivers)):
        raise ValueError('Geography gates contain an invalid or missing waiver')
    if digest(work / 'snapshots' / PROBES) != validation['probeEvidenceSha256']:
        raise ValueError('Probe evidence index changed')
    absent = proven_absent(work, {int(code.split('/')[1]) for code in codes}, 5, probe_attempts(work))
    if len(absent) != len(codes) or any(absent[int(row['waiver'].split('/')[1])] != row['probeEvidenceLevel'] for row in waivers):
        raise ValueError('Waiver evidence no longer verifies')
    return waivers


def evidence_levels(waivers):
    return {row['sourceRef']: row['probeEvidenceLevel'] for row in waivers}


def used_features_message(status, levels):
    if status == 'WAIVABLE_FAIL':
        return ('Used features: WAIVABLE_FAIL, source relation absent from live OSM '
                f'(evidence level: {", ".join(sorted(set(levels.values())))})')
    return f'Used features: {status}'
