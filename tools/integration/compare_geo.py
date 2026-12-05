"""Compare authoritative assignments and independently validate finalized cluster geometry."""
from collections import Counter, defaultdict
from itertools import combinations
import csv
from io import StringIO
import math

from fetch_osm_snapshot import road_ways, document
from geo_common import INPUTS, LIMITATION, ROOT, WORK, atomic, canonical, digest, inputs, read_json
from geo_waivers import (CODE, CURRENT_PRESENT_MESSAGE, PROBES, evidence_levels,
                         probe_attempts, proven_absent, used_features_message)
from prepare_geo_inputs import baseline, validate_preview, zone_ref

CSV_FIELDS = ('severity', 'check', 'restaurantId', 'sourceRef', 'preview', 'snapshot')


def haversine(a, b):
    x, y = math.radians(b[1] - a[1]), math.radians(b[0] - a[0])
    h = math.sin(x / 2)**2 + math.cos(math.radians(a[1])) * math.cos(math.radians(b[1])) * math.sin(y / 2)**2
    return 12742000 * math.asin(math.sqrt(min(h, 1)))


def intersects(a, b, c, d):
    def orient(p, q, r):
        return (q[0]-p[0])*(r[1]-p[1]) - (q[1]-p[1])*(r[0]-p[0])

    def on(p, q, r):
        return abs(orient(p, q, r)) <= 1e-13 and all(
            min(p[i], q[i])-1e-10 <= r[i] <= max(p[i], q[i])+1e-10 for i in (0, 1))

    def opposite(x, y):
        return x > 1e-13 and y < -1e-13 or x < -1e-13 and y > 1e-13

    return (opposite(orient(a, b, c), orient(a, b, d)) and opposite(orient(c, d, a), orient(c, d, b))
            or on(a, b, c) or on(a, b, d) or on(c, d, a) or on(c, d, b))


def cells(a, b):
    return ((x, y) for x in range(math.floor(min(a[0], b[0]) / .003), math.floor(max(a[0], b[0]) / .003) + 1)
            for y in range(math.floor(min(a[1], b[1]) / .003), math.floor(max(a[1], b[1]) / .003) + 1))


def road_index(ways):
    grid = defaultdict(list)
    for way in ways:
        points = [(p['lon'], p['lat']) for p in way['geometry']]
        for a, b in zip(points, points[1:]):
            if a != b:
                for cell in cells(a, b):
                    grid[cell].append((a, b, way['id']))
    if not grid:
        raise ValueError('No nonzero major-road centre-line segments')
    return grid


def check_clusters(rows, coords, ways=None):
    clusters = defaultdict(list)
    for row in rows:
        clusters[row['clusterId']].append(row)
    roads = road_index(ways) if ways is not None else None
    diameter, violations, crossings, spanning = 0, [], [], []
    for cid, group in clusters.items():
        zone_ids = sorted({row['candidateZoneId'] for row in group})
        if len(zone_ids) > 1:
            spanning.append((cid, zone_ids))
        for left, right in combinations(group, 2):
            lids = (left['restaurantId'], right['restaurantId'])
            a, b = (coords[rid] for rid in lids)
            metres = haversine(a, b)
            diameter = max(diameter, metres)
            if metres > 300.000001:
                violations.append((cid, lids, metres))
            if roads is not None:
                hit = next((way for cell in cells(a, b) for c, d, way in roads.get(cell, ()) if intersects(a,b,c,d)), None)
                if hit is not None:
                    crossings.append((cid, lids, hit))
    return dict(clusters=len(clusters), maxSize=max(map(len, clusters.values())), maxDiameterM=diameter,
                diameterViolations=violations, crossings=crossings if roads is not None else None, spanning=spanning)


def partition_changes(final, reconstructed):
    before, after = defaultdict(set), defaultdict(set)
    for row in final:
        before[row['clusterId']].add(row['restaurantId'])
    for row in reconstructed:
        after[row['clusterId']].add(row['restaurantId'])
    by_rest = {rid: label for label, group in after.items() for rid in group}
    for label, group in before.items():
        others = {by_rest[rid] for rid in group}
        if len(others) == 1 and after[next(iter(others))] == group:
            yield label, 'IDENTICAL', sorted(others)
        else:
            split = len(others) > 1
            merge = any(after[item] - group for item in others)
            yield label, 'MOVED' if split and merge else 'SPLIT' if split else 'MERGED', sorted(others)


def validated_features(file, names, kind, emit):
    if not file.is_file():
        return None
    items = {f['id']: f for f in read_json(file)['features'] if f.get('id')}
    for ref, name in names.items():
        typ, ident = zone_ref(ref)
        if typ != kind:
            continue
        key = f'{typ}/{ident}'
        feature = items.get(key) or {}
        props = feature.get('properties') or {}
        shape = (feature.get('geometry') or {}).get('type')
        valid = (shape in {'Polygon', 'MultiPolygon'} and not props.get('tainted')) if typ == 'relation' else (
            shape == 'Point' and props.get('place') in {'suburb', 'quarter', 'neighbourhood'} and bool(props.get('name')))
        if not valid:
            emit('HARD FAIL', ('INVALID_USED_' if feature else 'MISSING_USED_') + kind.upper(), source=key, old=name)
        elif props.get('name') != name:
            emit('WARN', kind.upper() + '_RENAMED', source=key, old=name, new=props.get('name') or '')
    return items


def compare(work=WORK, root=ROOT, max_waivers=5):
    if not 0 <= max_waivers <= 5:
        raise ValueError('Missing-relation waiver limit must be between 0 and 5')
    hashes = inputs(work, root)
    final = read_json(work / INPUTS[0])
    rows = baseline(root / 'data/restaurants.txt')
    names = validate_preview(final, rows)
    coords = {r['restaurantId']: (float(r['lon']), float(r['lat'])) for r in rows}
    issues = []

    def emit(severity, check, rid='', source='', old='', new=''):
        issues.append(dict(zip(CSV_FIELDS, (severity, check, rid, source, old, new))))

    snapshots = work / 'snapshots'
    q1 = validated_features(snapshots / 'q1_relations.geojson', names, 'relation', emit)
    q2 = validated_features(snapshots / 'q2_localities.geojson', names, 'node', emit)
    probe_index = snapshots / PROBES
    probes = probe_attempts(work)
    waivers = []
    missing = {int(row['sourceRef'].split('/')[1]) for row in issues if row['check'] == 'MISSING_USED_RELATION'}
    feature_errors = [row for row in issues if row['severity'] == 'HARD FAIL']
    for row in feature_errors:
        if row['check'] != 'MISSING_USED_RELATION':
            continue
        relation = row['sourceRef'].split('/')[1]
        if any(attempt['result'] == 'PRESENT' for attempt in probes.get(relation, {}).get('current', [])):
            row['snapshot'] = CURRENT_PRESENT_MESSAGE
            print(f'{row["sourceRef"]}: {CURRENT_PRESENT_MESSAGE}', flush=True)
    if q1 is not None and q2 is not None and len(feature_errors) == len(missing):
        absent = proven_absent(work, missing, max_waivers, probes)
        for row in feature_errors:
            relation = int(row['sourceRef'].split('/')[1])
            affected = sorted(item['restaurantId'] for item in final['restaurants']
                              if item['candidateZoneId'] == f'OSM-{relation}')
            row['restaurantId'] = ' | '.join(affected)
            if relation not in absent:
                continue
            alternatives = sorted(f'LOCAL-{key}' for key, feature in q2.items() if key.startswith('node/')
                                  and (feature.get('geometry') or {}).get('type') == 'Point'
                                  and (feature.get('properties') or {}).get('name') == row['preview'])
            waivers.append(dict(waiver=CODE + row['sourceRef'], sourceRef=row['sourceRef'],
                                affectedRestaurantIds=affected, probeEvidenceLevel=absent[relation],
                                informationalReplayAlternative=alternatives[0] if len(alternatives) == 1 else ''))
            row.update(severity='WAIVABLE_FAIL', snapshot=absent[relation])
    waivers.sort(key=lambda row: row['waiver'])
    try:
        ways = road_ways(document((snapshots / 'q3_roads.json').read_bytes()))
        road_index(ways)
    except (OSError, ValueError, KeyError, TypeError) as error:
        ways = None
        emit('NOT_RUN', 'MAJOR_ROADS', new=str(error))
    metrics = check_clusters(final['restaurants'], coords, ways)
    for cid, ids, metres in metrics['diameterViolations']:
        emit('HARD FAIL', 'DIAMETER', ' | '.join(ids), cid, f'{metres:.6f} m')
    for cid, ids, way in metrics['crossings'] or []:
        emit('HARD FAIL', 'MAJOR_ROAD_CROSSING', ' | '.join(ids), cid, '', f'way/{way}')
    for cid, zone_ids in metrics['spanning']:
        emit('WARN', 'SPANNING_CLUSTER', source=cid, old=' | '.join(zone_ids))
    for a, b in combinations(sorted(names), 2):
        if names[a].casefold() == names[b].casefold():
            emit('WARN', 'SAME_NAME_ZONE_PAIR', source=f'{a} | {b}', old=names[a])

    reconstruction = work / 'reconstructed_preview.json'
    partition = Counter()
    differing = set()
    snapshot_files = ('q1_relations.geojson', 'q2_localities.geojson', 'q3_roads.json')
    snapshot_hashes = {name: digest(snapshots / name) for name in snapshot_files if (snapshots / name).is_file()}
    replay_meta = work / 'reconstruction.json'
    replay_ok = (reconstruction.exists() and replay_meta.exists() and len(snapshot_hashes) == 3
                 and read_json(replay_meta).get('snapshotHashes') == snapshot_hashes)
    if replay_ok:
        reconstructed = read_json(reconstruction)['restaurants']
        newer = {r['restaurantId']: r for r in reconstructed}
        if len(newer) != len(reconstructed) or newer.keys() != coords.keys():
            raise ValueError('Reconstruction changed restaurant identity set')
        for row in final['restaurants']:
            rid = row['restaurantId']
            for key, check in (('candidateZoneId', 'ZONE_CHANGED'), ('nearEdge', 'NEAR_EDGE_FLIP')):
                if row[key] != newer[rid][key]:
                    emit('WARN', check, rid, old=row[key], new=newer[rid][key])
                    differing.add(rid)
        for label, outcome, other in partition_changes(final['restaurants'], reconstructed):
            partition[outcome] += 1
            if outcome != 'IDENTICAL':
                members = [row['restaurantId'] for row in final['restaurants'] if row['clusterId'] == label]
                differing.update(members)
                emit('WARN', 'CLUSTER_' + outcome, source=label, old=' | '.join(members), new=' | '.join(other))
        if len(differing) / len(rows) > .05:
            emit('WARN', 'SNAPSHOT_DIFFERS_FROM_PREVIEW', new=len(differing))
    else:
        emit('NOT_RUN', 'RECONSTRUCTION', new='Verified Q1, Q2 and Q3 replay is unavailable')
    gates = dict(previewIntegrity='PASS', diameter='HARD FAIL' if metrics['diameterViolations'] else 'PASS',
                 majorRoads='NOT_RUN' if ways is None else 'HARD FAIL' if metrics['crossings'] else 'PASS',
                 usedFeatures='HARD FAIL' if any(i['severity'] == 'HARD FAIL' for i in feature_errors) else
                 'NOT_RUN' if q1 is None or q2 is None else 'WAIVABLE_FAIL' if waivers else 'PASS', reconstruction='PASS' if replay_ok else 'NOT_RUN')
    seed_coords = [(item['geometry']['coordinates']) for item in (q2 or {}).values()
                   if (item.get('geometry') or {}).get('type') == 'Point' and (item.get('properties') or {}).get('name')
                   and (item.get('properties') or {}).get('place') in {'suburb','quarter','neighbourhood'}]
    q2_relations = {key for key in (q2 or {}) if key.startswith('relation/')}
    summary = dict(gates=gates, hashes=hashes, restaurants=len(rows), zones=len(names), partition=dict(partition),
                   differingRestaurants=len(differing), majorWays=len(ways) if ways else None,
                   metrics=metrics, warnings=dict(Counter(i['check'] for i in issues if i['severity'] == 'WARN')),
                   localitySeeds=len(seed_coords), uniqueLocalitySeeds=len({tuple(c) for c in seed_coords}),
                   localityRelations=len(q2_relations), extraLocalityRelations=len(q2_relations - (q1 or {}).keys()),
                   limitation=LIMITATION, source={key: final[key] for key in ('status','roadSource','boundarySource')})
    levels = evidence_levels(waivers)
    summary.update(snapshotHashes=snapshot_hashes, waivers=waivers, probeEvidenceLevel=levels,
                   probeEvidenceSha256=digest(probe_index) if probe_index.exists() else None)
    lines = [LIMITATION, used_features_message(gates['usedFeatures'], levels), *(f'{key}={value}' for key, value in summary['source'].items()),
             *(f'{key}={value}' + (f' ({len(waivers)} relations, '
                 f'{sum(len(row["affectedRestaurantIds"]) for row in waivers)} restaurants)'
                 if key == 'usedFeatures' and waivers else '') for key, value in gates.items()),
             f'Restaurants={len(rows)} zones={len(names)} clusters={metrics["clusters"]}',
             f'Maximum diameter={metrics["maxDiameterM"]:.6f} m, maximum size={metrics["maxSize"]}',
             f'Q2 locality seeds={len(seed_coords)} unique={summary["uniqueLocalitySeeds"]} '
             f'relations={len(q2_relations)} extra vs Q1={summary["extraLocalityRelations"]}',
             f'Diameter violations={len(metrics["diameterViolations"])} major-road crossings='
             + ('NOT_RUN' if ways is None else str(len(metrics['crossings']))),
             f'WARN counts={summary["warnings"]}', f'Partition comparison={dict(partition)}',
             f'Restaurants differing from replay={len(differing) if replay_ok else "NOT_RUN"}']
    for relation, pair in sorted(probes.items()):
        for mode, attempts in pair.items():
            results = ', '.join(f'{row["result"]} at {row["retrievedAtUtc"]} {row["endpoint"]} '
                                f'({row.get("error", row.get("sha256", ""))})'
                                for row in attempts)
            lines.append(f'SUPPLEMENTARY_PROBE relation/{relation} {mode}={results or "NOT_RUN"}')
    for row in issues:
        if row['severity'] != 'WARN' or row['check'] == 'SNAPSHOT_DIFFERS_FROM_PREVIEW':
            lines.append(' | '.join(map(str, row.values())))
    buffer = StringIO(newline='')
    writer = csv.DictWriter(buffer, CSV_FIELDS, lineterminator='\n')
    writer.writeheader()
    writer.writerows(issues)
    inputs(work, root)
    atomic(work / 'geo_discrepancies.csv', buffer.getvalue().encode())
    atomic(work / 'geo_validation_report.txt', ('\n'.join(lines) + '\n').encode())
    atomic(work / 'geo_validation.json', canonical(summary))
    return summary


if __name__ == '__main__':
    compare()
