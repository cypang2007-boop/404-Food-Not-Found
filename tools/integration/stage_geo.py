"""Write a finalized, gate-checked geography candidate into a fresh staging directory."""
import argparse
import csv
from collections import Counter
from io import StringIO
import math
from pathlib import Path
import re
import sys
import tempfile

from geo_common import INPUTS, LIMITATION, PREVIEW, ROOT, WORK, atomic, canonical, digest, inputs, now, read_json
from geo_waivers import checked_waivers, evidence_levels, probe_attempts, used_features_message
from prepare_geo_inputs import baseline, unescape, validate_preview, zone_ref

sys.path.insert(0, str(ROOT / 'tools/collection'))
from import_working_sheet import escape, safe_output

REGISTRY_FIELDS = ('zoneId', 'sourceRef', 'osmType', 'osmId', 'name', 'basis', 'approximate', 'checkedAt')


def allocate(names, prior=(), checked_at='2026-12-02'):
    frozen = {row['sourceRef']: dict(row) for row in prior}
    used = set()
    for row in prior:
        key = row['zoneId']
        if not re.fullmatch(r'Z[0-9]{3,}', key) or key in {'Z000', 'Z099', 'Z99'} or key in used:
            raise ValueError('Invalid or duplicate frozen zoneId: ' + key)
        if zone_ref(row['sourceRef']) != (row['osmType'], int(row['osmId'])):
            raise ValueError('Frozen registry has inconsistent OSM identity')
        used.add(key)
    if len(frozen) != len(prior):
        raise ValueError('Duplicate frozen source reference')
    number = max((int(key[1:]) for key in used), default=0) + 1
    for ref in sorted(names, key=lambda ref: (zone_ref(ref)[0] == 'node', zone_ref(ref)[1])):
        if ref in frozen:
            continue
        if number == 99:
            number += 1
        typ, ident = zone_ref(ref)
        approximate = typ == 'node'
        frozen[ref] = dict(zip(REGISTRY_FIELDS, (f'Z{number:03}', ref, typ, str(ident), names[ref],
            'APPROX_CATCHMENT' if approximate else 'OSM_POLYGON', str(approximate).lower(), checked_at)))
        number += 1
    return list(frozen.values())


def load_registry(path):
    if path is None:
        return []
    lines = path.read_text(encoding='utf-8-sig').splitlines()
    reader = csv.DictReader((line for line in lines if line and not line.startswith('#')), delimiter='|')
    if reader.fieldnames != list(REGISTRY_FIELDS):
        raise ValueError('Frozen zone registry header mismatch')
    return [{key: unescape(value) for key, value in row.items()} for row in reader]


def display_names(names, suffix):
    counts = Counter(name.casefold() for name in names.values())
    shown, warnings = {}, []
    for ref, name in sorted(names.items(), key=lambda entry: (zone_ref(entry[0])[0] == 'node', zone_ref(entry[0])[1])):
        candidate = name + suffix if zone_ref(ref)[0] == 'node' and counts[name.casefold()] > 1 else name
        if candidate.casefold() in {value.casefold() for value in shown.values()}:
            candidate += f' [{zone_ref(ref)[1]}]'
        shown[ref] = candidate
        if name != candidate:
            warnings.append(dict(check='DISPLAY_NAME_DISAMBIGUATED', sourceRef=ref, original=name, display=candidate))
    return shown, warnings


def outer_ring(geometry):
    if geometry['type'] not in {'Polygon', 'MultiPolygon'}:
        raise ValueError('Only polygon geometry can be emitted as a zones.v1 ring')
    polys = [geometry['coordinates']] if geometry['type'] == 'Polygon' else geometry['coordinates']
    def area(ring):
        return abs(sum(a[0]*b[1] - b[0]*a[1] for a,b in zip(ring, ring[1:])))
    ring = max((poly[0] for poly in polys), key=area)
    if len(ring) < 4 or ring[0] != ring[-1] or not area(ring) or any(
            len(point) != 2 or not all(math.isfinite(value) for value in point) for point in ring):
        raise ValueError('Malformed source polygon ring')
    return ring, len(polys) != 1 or len(polys[0]) != 1


def table(schema, header, rows, caption=''):
    text = f'#schema={schema}|source=teamlead-geography\n' + caption + '|'.join(header) + '\n'
    return (text + ''.join('|'.join(escape(row[key]) for key in header) + '\n' for row in rows)).encode()


def candidate_bytes(path, assignments):
    lines = path.read_bytes().splitlines(keepends=True)
    fields = lines[1].decode().strip().split('|')
    zone = fields.index('zoneId')
    generated = []
    for line in lines[2:]:
        columns = line.split(b'|')
        if len(columns) != 37 or columns[zone] != b'Z99' or columns[fields.index('priceBandIds')] != b'PX':
            raise ValueError('Baseline zones, price bands or field count changed')
        columns[zone] = assignments[columns[0].decode()].encode()
        generated.append(b'|'.join(columns))
    return b''.join(lines[:2] + generated)


def stage(work=WORK, root=ROOT, *, previous=None, suffix=' (nearby)', expected=(2248,112,367)):
    hashes = inputs(work, root)
    validation = read_json(work / 'geo_validation.json')
    waivers = checked_waivers(validation, work)
    waived = {'OSM-' + row['sourceRef'].split('/')[1]: row for row in waivers}
    if (validation['hashes'] != hashes or set(validation['snapshotHashes']) != {
            'q1_relations.geojson','q2_localities.geojson','q3_roads.json'} or any(digest(work / 'snapshots' / name) != checksum
            for name, checksum in validation['snapshotHashes'].items())):
        raise ValueError('Validation inputs changed')
    final = read_json(work / INPUTS[0])
    source = root / 'data/restaurants.txt'
    names = validate_preview(final, baseline(source), expected)
    if previous is None and (work / 'frozen_zone_registry.txt').is_file():
        previous = work / 'frozen_zone_registry.txt'
    registry = allocate(names, load_registry(previous))
    by_ref = {row['sourceRef']: row for row in registry}
    shown, warnings = display_names(names, suffix)
    exceptions = StringIO(newline='')
    writer = csv.writer(exceptions, lineterminator='\n')
    writer.writerow(('zoneId', 'sourceRef', 'affectedRestaurantIds', 'status', 'probeResult',
                     'informationalReplayAlternative'))
    assignments = [dict(restaurantId=row['restaurantId'], zoneId=by_ref[row['candidateZoneId']]['zoneId'],
                        method=row['assignmentMethod'], nearEdge=str(row['nearEdge']).lower(),
                        sourceRef=row['candidateZoneId']) for row in final['restaurants']]
    clusters = [dict(restaurantId=row['restaurantId'], clusterId=row['clusterId'], status='WALKING_UNVERIFIED')
                for row in final['restaurants']]
    geography = read_json(work / 'zone_boundaries.geojson')
    features = {f['id']: f for f in geography['features']}
    q1 = {f['id']: f for f in read_json(work / 'snapshots/q1_relations.geojson')['features'] if 'id' in f}
    zone_lines = ['#schema=zones.v1|source=teamlead-geography']
    full_features = []
    for row in registry:
        ref, zid, typ, number = (row[key] for key in ('sourceRef','zoneId','osmType','osmId'))
        if ref not in names:
            continue
        label = shown[ref]
        if any(c in label for c in '|\r\n'):
            raise ValueError('zones.v1 display name contains a separator')
        approximate = row['approximate'] == 'true'
        zone_lines.append(f'ZONE|{zid}|{label}|precedence=50|verified=false|source='
                          f'{"APPROX_CATCHMENT" if approximate else "OSM_RELATION"}:{typ}/{number}'
                          f'|checkedAt={row["checkedAt"]}|approximate={row["approximate"]}|carpoolAreaName=')
        if ref in waived:
            waiver = waived[ref]
            affected = sorted(row['restaurantId'] for row in assignments if row['sourceRef'] == ref)
            if not affected or affected != waiver['affectedRestaurantIds']:
                raise ValueError('Waiver does not match the finalized assignments')
            writer.writerow((zid, waiver['sourceRef'], ' | '.join(affected),
                             'SOURCE_RELATION_NOT_IN_SNAPSHOT', waiver['probeEvidenceLevel'],
                             waiver['informationalReplayAlternative']))
            zone_lines.append('END')
            continue
        feature = features.get(ref)
        if not feature and typ == 'relation':
            feature = q1.get(f'{typ}/{number}')
            warnings.append(dict(check='REPLAY_GEOMETRY_MISSING_RAW_RELATION_USED', sourceRef=ref))
        if feature:
            geom = feature['geometry']
            ring, lossy = outer_ring(geom)
            if lossy:
                warnings.append(dict(check='ZONES_V1_LARGEST_EXTERIOR_ONLY', sourceRef=ref))
            zone_lines.extend(f'P|{lat:.12g},{lon:.12g}' for lon,lat in ring)
            props = dict(feature.get('properties') or {}, zoneId=zid, sourceRef=f'{typ}/{number}',
                         basis=row['basis'], approximate=approximate)
            full_features.append(dict(type='Feature', id=zid, geometry=geom, properties=props))
        else:
            # A locality seed is never emitted as a polygon. The finalized
            # identity/assignment can be retained without inventing geometry.
            warnings.append(dict(check='REPLAY_CATCHMENT_ABSENT_HEADER_ONLY', sourceRef=ref))
        zone_lines.append('END')
    target = safe_output(work / 'staging/geo')
    if target.parent != work / 'staging':
        raise ValueError('Staging directory escapes the work area')
    target.parent.mkdir(parents=True, exist_ok=True)
    caption = f'#sourceStatus={final["status"]}|previewSha256={PREVIEW}\n' \
        '#cluster IDs C300R-### are renumbered whenever the map is re-run: a dated snapshot, not a stable key\n'
    levels = evidence_levels(waivers)
    outputs = {
        'zone_registry.txt': table('zone_registry.v1', REGISTRY_FIELDS, registry),
        'zone_assignments.txt': table('zone_assignments.v1', tuple(assignments[0]), assignments),
        'cluster_assignments.txt': table('cluster_assignments.v1', tuple(clusters[0]), clusters, caption),
        'destination_zones.txt': ('\n'.join(zone_lines) + '\n').encode(),
        'restaurants_zone_candidate.txt': candidate_bytes(source, {r['restaurantId']:r['zoneId'] for r in assignments}),
        'zone_boundaries.geojson': canonical(dict(type='FeatureCollection', features=full_features)),
        'geo_provenance.txt': canonical(dict(source=validation['source'], limitation=LIMITATION, inputHashes=hashes,
            gates=validation['gates'], waivers=waivers, probeEvidenceLevel=levels,
            usedFeatures=used_features_message(validation['gates']['usedFeatures'], levels),
            supplementaryProbes=probe_attempts(work),
            snapshotManifestSha256=digest(work / 'snapshots/snapshot_manifest.txt'),
            snapshotMetadata=read_json(work / 'snapshots/retrieval.json'), toolVersions=read_json(work / 'preflight.json')['tools'],
            frozenRegistrySha256=digest(previous) if previous else None,
            reconstruction=read_json(work / 'reconstruction.json'), stagingWarnings=warnings, stagedAtUtc=now())),
    }
    if waivers:
        outputs['boundary_exceptions.csv'] = exceptions.getvalue().encode()
    inputs(work, root)
    with tempfile.TemporaryDirectory(dir=target.parent, prefix='geo-build-') as temp:
        bundle = Path(temp) / 'geo'
        bundle.mkdir()
        for name, body in outputs.items():
            atomic(bundle / name, body)
        sums = ''.join(f'{digest(bundle / name)}  {name}\n' for name in sorted(outputs))
        atomic(bundle / 'SHA256SUMS', sums.encode())
        bundle.rename(target)
    return target


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--previous-registry', type=Path)
    parser.add_argument('--nearby-suffix', default=' (nearby)')
    options = parser.parse_args()
    print(stage(previous=options.previous_registry, suffix=options.nearby_suffix))
