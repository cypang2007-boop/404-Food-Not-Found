"""Check the authoritative preview, frozen source IDs and baseline coordinates."""
import csv
from decimal import Decimal
import json
import re

from fetch_osm_snapshot import queries
from geo_common import BBOX, INPUTS, LIMITATION, ROOT, STATUS, WORK, atomic, canonical, inputs, read_json

DECODE = {'p': '|', 's': ';', '\\': '\\', 'n': '\n', 'r': '\r'}


def unescape(value):
    return re.sub(r'\\([ps\\nr])', lambda match: DECODE[match[1]], value)


def baseline(path):
    lines = path.read_text(encoding='utf-8-sig').splitlines()
    fields = lines[1].split('|')
    if not lines[0].startswith('#schema=restaurants.v2|') or len(fields) != 37:
        raise ValueError('Expected restaurants.v2 and 37 fields')
    values = [line.split('|') for line in lines[2:]]
    if any(len(row) != 37 for row in values):
        raise ValueError('Baseline restaurant row has an unexpected width')
    return [dict(zip(fields, row)) for row in values]


def zone_ref(value):
    match = re.fullmatch(r'(OSM-|LOCAL-node/)([1-9][0-9]*)', value or '')
    if not match:
        raise ValueError(f'Invalid typed zone reference: {value}')
    return ('relation' if match[1] == 'OSM-' else 'node', int(match[2]))


def candidate_relations(html):
    match = re.search(r'^const CANDIDATES=(\[.*?\]);\s*$', html, re.M)
    if not match:
        raise ValueError('HTML CANDIDATES marker changed')
    return {entry['osm'] for entry in json.loads(match[1])}


def validate_preview(preview, rows, expected=(2248, 112, 367)):
    by_id = {row['restaurantId']: row for row in rows}
    assigned, names, clusters = set(), {}, set()
    if preview['status'] != STATUS or preview['maxPairwiseMeters'] != 300:
        raise ValueError('Preview status or maximum separation differs')
    for row in preview['restaurants']:
        rid, zone = row['restaurantId'], row['candidateZoneId']
        typ, _ = zone_ref(zone)
        expected_method = 'OSM_POLYGON' if typ == 'relation' else 'OSM_LOCALITY_PROJECT_CATCHMENT'
        if (rid in assigned or rid not in by_id or row['name'] != unescape(by_id[rid]['name'])
                or row['productionZoneId'] != 'Z99' or by_id[rid]['zoneId'] != 'Z99'
                or not re.fullmatch(r'C300R-\d{3}', row['clusterId'] or '')
                or not isinstance(row['nearEdge'], bool) or row['assignmentMethod'] != expected_method
                or not row['candidateZoneName'] or names.setdefault(zone, row['candidateZoneName']) != row['candidateZoneName']):
            raise ValueError(f'Preview integrity disagreement: {rid}')
        assigned.add(rid)
        clusters.add(row['clusterId'])
    if assigned != by_id.keys() or len(rows) != len(by_id) or (len(assigned), len(names), len(clusters)) != expected:
        raise ValueError('Preview identity, zone, or cluster counts differ')
    return names


def bounding_box(rows):
    lat, lon = ([Decimal(row[key]) for row in rows] for key in ('lat', 'lon'))
    pad = Decimal('.006')
    return ','.join(f'{v:.6f}' for v in (min(lat)-pad, min(lon)-pad, max(lat)+pad, max(lon)+pad))


def prepare(work=WORK, root=ROOT):
    hashes = inputs(work, root)
    preview = read_json(work / INPUTS[0])
    rows = baseline(root / 'data/restaurants.txt')
    names = validate_preview(preview, rows)
    if bounding_box(rows) != BBOX:
        raise ValueError('Restaurant bbox differs from the approved queries')
    html_ids = candidate_relations((work / INPUTS[1]).read_text(encoding='utf-8-sig'))
    typed = {kind: {number for ref in names for typ, number in [zone_ref(ref)] if kind == typ}
             for kind in ('relation', 'node')}
    q1 = set(map(int, re.search(r'relation\(id:([\d,]+)\)', queries(work / INPUTS[4])[0])[1].split(',')))
    metadata = read_json(work / INPUTS[2])
    for kind, key in (('relation', 'relations'), ('node', 'localityNodes')):
        if typed[kind] != {int(v['id']) for v in metadata[key]}:
            raise ValueError('Extracted ID list differs from finalized preview: ' + kind)
    with (work / INPUTS[3]).open(encoding='utf-8-sig', newline='') as stream:
        registry = list(csv.DictReader(stream))
    if (len(registry) != len(names) or {row['sourceRef']: row['displayName'] for row in registry} != names
            or any(zone_ref(row['sourceRef']) != (row['osmType'], int(row['osmId'])) for row in registry)):
        raise ValueError('Proposed source registry differs from finalized preview')
    if (len(typed['relation']), len(typed['node']), len(html_ids), len(q1)) != (71, 41, 56, 95) or q1 != typed['relation'] | html_ids:
        raise ValueError('Relation and locality counts or Query 1 union differ')
    result = dict(hashes=hashes, bbox=BBOX, relations=sorted(typed['relation']), nodes=sorted(typed['node']),
                  htmlCandidates=len(html_ids), query1Union=len(q1), restaurants=len(rows), zones=len(names),
                  clusters=367, limitation=LIMITATION, **{key: preview[key] for key in ('status', 'roadSource', 'boundarySource')})
    atomic(work / 'geo_inputs.json', canonical(result))
    return result


if __name__ == '__main__':
    print(canonical(prepare()).decode(), end='')
