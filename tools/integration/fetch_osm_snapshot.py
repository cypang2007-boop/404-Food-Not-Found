"""Bounded, sequential retrieval of the three approved Overpass queries."""
import argparse
import hashlib
import json
import math
import re
import time
from urllib.error import URLError
from urllib.parse import urlencode
from urllib.request import HTTPRedirectHandler, ProxyHandler, Request, build_opener

from geo_common import BBOX, LIMITATION, WORK, atomic, canonical, digest, inputs, now, read_json

ENDPOINTS = ('https://overpass-api.de/api/interpreter', 'https://overpass.kumi.systems/api/interpreter')
UA = 'FOP-404NotFound-student-project'
MAX_BYTES = 80 * 1024 * 1024


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, *_args, **_kwargs):
        return None


def document(body):
    value = json.loads(body)
    if (not isinstance(value, dict) or value.get('remark') or not isinstance(value.get('elements'), list)
            or not value['elements'] or not value.get('osm3s', {}).get('timestamp_osm_base')):
        raise ValueError('Overpass response has a remark, missing timestamp, or no elements')
    return value


class Overpass:
    def __init__(self, opener=None, sleep=time.sleep, clock=time.monotonic):
        self.opener = opener or build_opener(ProxyHandler({}), NoRedirect())
        self.sleep, self.clock, self.last = sleep, clock, None

    def request(self, endpoint, query=None, *, method='POST'):
        if endpoint not in (*ENDPOINTS, 'https://overpass-api.de/api/status'):
            raise ValueError('Endpoint outside the allowed list')
        if self.last is not None:
            self.sleep(max(0, 2 - (self.clock() - self.last)))
        self.last = self.clock()
        payload = urlencode({'data': query}).encode() if query is not None else None
        if method == 'GET' and payload is not None:
            endpoint += '?' + payload.decode('ascii')
            payload = None
        elif method != 'POST':
            raise ValueError('Unsupported Overpass request method')
        req = Request(endpoint, data=payload, headers={'User-Agent': UA})
        with self.opener.open(req, timeout=180) as response:
            body = response.read(MAX_BYTES + 1)
        if len(body) > MAX_BYTES:
            raise ValueError('Overpass response exceeds 80 MiB')
        return body

    def fetch(self, query, attempts=2, endpoints=ENDPOINTS):
        errors = []
        for endpoint in endpoints:
            for attempt in range(attempts):
                try:
                    body = self.request(endpoint, query)
                    return body, document(body), endpoint
                except (OSError, URLError, ValueError) as error:
                    errors.append(f'{endpoint} attempt {attempt + 1}: {error}')
                    print(errors[-1], flush=True)
                    if attempt + 1 < attempts:
                        self.sleep(4 * 2**attempt)
        raise ValueError(' | '.join(errors))


def queries(path):
    source = path.read_bytes().replace(b'\r\n', b'\n').decode('utf-8-sig')
    result = re.findall(r'^```\n(\[out:json\][\s\S]*?)^```', source, re.M)
    if len(result) != 3 or any(BBOX not in query for query in result[1:]):
        raise ValueError('Expected exactly the three maintained Overpass queries and their bbox')
    return result


def split_query(query):
    south, west, north, east = BBOX.split(',')
    return [query.replace(BBOX, ','.join((south, left, north, right)))
            for left, right in ((west, '101.6508'), ('101.6508', east))]


def merge_documents(parts):
    elements = {}
    for part in parts:
        for element in part['elements']:
            elements.setdefault((element['type'], element['id']), element)
    first = parts[0]
    timestamps = [p['osm3s']['timestamp_osm_base'] for p in parts]
    return {**first, 'osm3s': {**first['osm3s'], 'timestamp_osm_base': min(timestamps)},
            'elements': list(elements.values())}


def major(tags):
    highway = tags.get('highway', '').removesuffix('_link')
    def at_least(key, threshold):
        try:
            return float(tags.get(key, '')) >= threshold
        except (TypeError, ValueError):
            return False
    return highway in {'motorway', 'trunk', 'primary', 'secondary'} or (
        highway in {'tertiary', 'unclassified', 'residential'} and (at_least('lanes', 4) or at_least('maxspeed', 60)))


def road_ways(value):
    if not isinstance(value, dict) or value.get('remark') or not isinstance(value.get('elements'), list):
        raise ValueError('Invalid raw road snapshot')
    ways = [item for item in value['elements'] if item['type'] == 'way']
    if not ways or any(len(w.get('geometry') or []) < 2 or any(
            not isinstance(p.get(k), (float, int)) or not math.isfinite(p[k])
            for p in w['geometry'] for k in ('lat', 'lon')) for w in ways):
        raise ValueError('Missing or invalid road geometry')
    selected = [way for way in ways if major(way.get('tags', {}))]
    if not selected:
        raise ValueError('No major road ways')
    return selected


def fetch_snapshots(work=WORK, client=None, force=()):
    inputs(work)
    client = client or Overpass()
    raw = work / 'snapshots/raw'
    index_path = work / 'snapshots/retrieval.json'
    index = read_json(index_path) if index_path.exists() else {}
    status_path = work / 'snapshots/fetch_status.json'
    earlier = read_json(status_path).get('verification', {}) if status_path.exists() else {}
    errors, verification = {}, {}

    def obtain(name, query, endpoints=ENDPOINTS):
        path = raw / (name + '_raw.json')
        previous = index.get(name)
        query_hash = hashlib.sha256(query.encode()).hexdigest()
        if name not in force and path.exists() and previous and previous['querySha256'] == query_hash and digest(path) == previous['sha256']:
            return document(path.read_bytes())
        body, payload, endpoint = client.fetch(query, endpoints=endpoints)
        if name.startswith('q3'):
            road_ways(payload)
        inputs(work)
        index[name] = dict(path=path.relative_to(work).as_posix(), endpoint=endpoint, sourceQuery=query,
                           querySha256=query_hash, osmTimestamp=payload['osm3s']['timestamp_osm_base'],
                           retrievedAtUtc=now(), elements=len(payload['elements']), sha256=hashlib.sha256(body).hexdigest())
        atomic(path, body)
        atomic(index_path, canonical(index))
        return payload

    for number, query in enumerate(queries(work / 'overpass_queries.md'), 1):
        name = f'q{number}'
        try:
            if number != 3:
                payload = obtain(name, query)
                if number == 1:
                    used = set(read_json(work / 'geo_inputs.json')['relations'])
                    missing = used - {row['id'] for row in payload['elements'] if row['type'] == 'relation'}
                    if missing:
                        verification['q1PrimaryMissingUsedRelations'] = sorted(missing)
                        verification['q1PrimarySha256'] = index[name]['sha256']
                        if ('q1_fallback' not in force and earlier.get('q1PrimarySha256') == index[name]['sha256']
                                and 'q1SecondaryError' in earlier and 'q1_fallback' not in index):
                            verification['q1SecondaryError'] = earlier['q1SecondaryError']
                        elif index[name]['endpoint'] == ENDPOINTS[0]:
                            try:
                                alternative = obtain('q1_fallback', query, (ENDPOINTS[1],))
                                alternate_ids = {r['id'] for r in alternative['elements'] if r['type'] == 'relation'}
                                verification['q1SecondaryMissingUsedRelations'] = sorted(used - alternate_ids)
                            except (OSError, ValueError) as error:
                                verification['q1SecondaryError'] = str(error)
            else:
                try:
                    obtain(name, query)
                    body = (raw / 'q3_raw.json').read_bytes()
                except ValueError:
                    halves = [obtain(name + letter, sub) for letter, sub in zip('ab', split_query(query))]
                    body = canonical(merge_documents(halves))
                road_ways(document(body))
                atomic(work / 'snapshots/q3_roads.json', body)
        except (OSError, ValueError) as error:
            errors[name] = str(error)
    atomic(status_path, canonical(dict(walking=LIMITATION, errors=errors, verification=verification)))
    if errors:
        raise ValueError(json.dumps(errors, ensure_ascii=False))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--force', nargs='*', default=[])
    args = parser.parse_args()
    fetch_snapshots(force=args.force)
