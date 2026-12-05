"""Retrieve supplementary relation evidence without replacing any snapshot."""
import argparse
import hashlib
import json
from urllib.error import HTTPError

from fetch_osm_snapshot import ENDPOINTS, Overpass
from geo_common import LIMITATION, WORK, atomic, canonical, inputs, now, read_json
from geo_waivers import PROBES, date_not_supported, probe_query


def run_probe(relation, work=WORK, client=None, method='POST'):
    if relation <= 0:
        raise ValueError('A positive relation ID is required')
    inputs(work)
    client = client or Overpass()
    index = work / 'snapshots' / PROBES
    evidence = read_json(index) if index.exists() else {}
    pair = evidence.setdefault(str(relation), {'current': [], 'historical': []})
    for mode, attempts in pair.items():
        if any(row['result'] in {'ABSENT', 'PRESENT', 'DATE_QUERY_UNSUPPORTED'} for row in attempts):
            continue
        query = probe_query(relation, mode == 'historical')
        for endpoint in ENDPOINTS:
            body = None
            entry = dict(endpoint=endpoint, sourceQuery=query, requestMethod=method)
            try:
                body = client.request(endpoint, query, method=method)
                result = json.loads(body)
                stamp = result.get('osm3s', {}).get('timestamp_osm_base')
                elements = result.get('elements')
                if (result.get('remark') or not stamp or not isinstance(elements, list)
                        or any(r.get('type') != 'relation' or r.get('id') != relation for r in elements)):
                    raise ValueError(result.get('remark') or 'Malformed probe response')
                entry.update(result='PRESENT' if elements else 'ABSENT', osmTimestamp=stamp,
                             elements=len(elements), geometry=any(row.get('geometry') or any(
                                 member.get('geometry') for member in row.get('members', [])) for row in elements))
            except (OSError, ValueError, TypeError, AttributeError) as error:
                if isinstance(error, HTTPError):
                    body = error.read(1024 * 1024)
                explicit_date_failure = mode == 'historical' and body and date_not_supported(body)
                entry.update(result='DATE_QUERY_UNSUPPORTED' if explicit_date_failure else 'ERROR',
                             error=str(error))
            entry['retrievedAtUtc'] = now()
            if body:
                extension = 'json' if body.lstrip().startswith(b'{') else 'txt'
                name = f'snapshots/raw/probe_relation_{relation}_{mode}_attempt{len(attempts) + 1}.{extension}'
                inputs(work)
                atomic(work / name, body)
                entry.update(path=name, sha256=hashlib.sha256(body).hexdigest())
            attempts.append(entry)
            atomic(index, canonical(evidence))
            print(f'{mode} {endpoint}: {entry["result"]} {entry.get("error", "")}', flush=True)
            if entry['result'] != 'ERROR':
                break
    print(LIMITATION)
    return pair


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('relation', type=int)
    parser.add_argument('--method', default='POST', choices=('POST', 'GET'))
    args = parser.parse_args()
    run_probe(args.relation, method=args.method)
