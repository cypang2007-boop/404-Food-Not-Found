"""Offline geography fixture tests. No network requests and no production writes."""
from io import BytesIO
import hashlib
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

from approve_geo import approve, create_token, manifest
from compare_geo import check_clusters, intersects, partition_changes, validated_features
from fetch_osm_snapshot import ENDPOINTS, Overpass, document, fetch_snapshots, merge_documents, split_query
from geo_common import BBOX, STATUS, atomic, canonical, digest, guard, read_json
from geo_waivers import (CURRENT_AND_HISTORICAL_EMPTY, GATES, HISTORICAL_EMPTY_CURRENT_UNAVAILABLE,
                         checked_waivers, probe_attempts, probe_query, proven_absent)
from prepare_geo_inputs import validate_preview, zone_ref
from run_geo_pipeline import Pipeline
from stage_geo import allocate, candidate_bytes, display_names, safe_output, stage


def raw_obj(elements):
    return dict(version=.6, generator='fixture', osm3s=dict(timestamp_osm_base='2026-12-02T00:00:00Z'), elements=elements)


def point(rid, zone, cluster='C300R-001'):
    return dict(restaurantId=rid, name=rid, candidateZoneId=zone, candidateZoneName='Fixture',
                clusterId=cluster, nearEdge=False, productionZoneId='Z99',
                assignmentMethod='OSM_POLYGON' if zone.startswith('OSM-') else 'OSM_LOCALITY_PROJECT_CATCHMENT')


class GeoTest(unittest.TestCase):
    def test_typed_preview_unchanged_and_bad_type_rejected(self):
        rows = [point('R1','OSM-2'), point('R2','LOCAL-node/3')]
        original = canonical(rows)
        preview = dict(restaurants=rows, status=STATUS, maxPairwiseMeters=300)
        baseline = [dict(restaurantId=r['restaurantId'], name=r['name'], zoneId='Z99') for r in rows]
        self.assertEqual({'OSM-2':'Fixture','LOCAL-node/3':'Fixture'}, validate_preview(preview, baseline, (2,2,1)))
        self.assertEqual(canonical(rows), original)
        self.assertEqual(('relation',2), zone_ref('OSM-2'))
        self.assertEqual(('node',3), zone_ref('LOCAL-node/3'))
        for invalid in ('OSM-node/2','LOCAL-3','Z99',None):
            with self.assertRaises(ValueError):
                zone_ref(invalid)

    def test_frozen_registry_and_same_name_pairs(self):
        first = allocate({f'OSM-{n}': str(n) for n in range(1,99)})
        result = allocate({'LOCAL-node/1':'Place','OSM-200':'Place','OSM-1':'1'}, first)
        self.assertEqual(first, result[:98])
        self.assertEqual(['Z100','Z101'], [row['zoneId'] for row in result[98:]])
        names, warnings = display_names({'OSM-200':'Place','LOCAL-node/1':'Place'}, ' (nearby)')
        self.assertEqual('Place (nearby)', names['LOCAL-node/1'])
        self.assertEqual('DISPLAY_NAME_DISAMBIGUATED', warnings[0]['check'])

    def test_candidate_preserves_every_byte_except_zone(self):
        header = ['restaurantId','zoneId','priceBandIds'] + [str(n) for n in range(34)]
        baseline = ('#schema=restaurants.v2|source=fixture\r\n'+'|'.join(header)+'\r\n'+'R1|Z99|PX'+'|'*34+'\r\n').encode()
        with TemporaryDirectory() as tmp:
            path = Path(tmp)/'restaurants.txt'
            path.write_bytes(baseline)
            self.assertEqual(baseline.replace(b'|Z99|', b'|Z101|'), candidate_bytes(path, {'R1':'Z101'}))
            self.assertEqual(baseline, path.read_bytes())

    def test_stage_keeps_final_clusters_and_original_status_in_synthetic_fixture(self):
        with TemporaryDirectory() as directory:
            root = Path(directory)
            (root/'data').mkdir()
            work = root/'work'
            rows = [point('R1','OSM-2'), point('R2','LOCAL-node/3')]
            header = ['restaurantId','zoneId','priceBandIds','name'] + [str(n) for n in range(33)]
            master = ('#schema=restaurants.v2|source=fixture\n'+'|'.join(header)+'\n'+
                      ''.join(f'{r["restaurantId"]}|Z99|PX|{r["name"]}'+'|'*33+'\n' for r in rows)).encode()
            (root/'data/restaurants.txt').write_bytes(master)
            final = dict(restaurants=rows, status=STATUS, roadSource='fixture road', boundarySource='fixture boundary', maxPairwiseMeters=300)
            feature = dict(type='Feature', id='OSM-2', geometry=dict(type='Polygon',
                           coordinates=[[[0,0],[0,1],[1,1],[0,0]]]), properties={})
            files = {'carpool_zone_preview.json':final,
                     'zone_boundaries.geojson':dict(features=[feature, dict(feature,id='LOCAL-node/3')]),
                     'snapshots/q1_relations.geojson':dict(features=[]),'snapshots/q2_localities.geojson':dict(features=[]),
                     'snapshots/q3_roads.json':raw_obj([dict(type='way',id=2)]),'snapshots/retrieval.json':{},
                     'preflight.json':dict(tools={}), 'reconstruction.json':{}}
            for name,data in files.items():
                atomic(work/name,canonical(data))
            atomic(work/'snapshots/snapshot_manifest.txt',b'fixture')
            gate_names = ('previewIntegrity','diameter','majorRoads','usedFeatures','reconstruction')
            snapshot_hashes = {name:digest(work/'snapshots'/name)
                               for name in ('q1_relations.geojson','q2_localities.geojson','q3_roads.json')}
            atomic(work/'geo_validation.json', canonical(dict(gates=dict.fromkeys(gate_names,'PASS'), hashes={},
                    snapshotHashes=snapshot_hashes, source={key:final[key] for key in ('status','roadSource','boundarySource')})))
            with patch('stage_geo.inputs',return_value={}):
                out = stage(work, root, expected=(2,2,1))
                with self.assertRaises(ValueError):
                    stage(work, root, expected=(2,2,1))
            assignments = (out/'zone_assignments.txt').read_text().splitlines()[2:]
            self.assertEqual(['R1|Z001|OSM_POLYGON|false|OSM-2',
                'R2|Z002|OSM_LOCALITY_PROJECT_CATCHMENT|false|LOCAL-node/3'], assignments)
            clusters = (out/'cluster_assignments.txt').read_text()
            self.assertIn(STATUS,clusters)
            self.assertIn('R1|C300R-001|WALKING_UNVERIFIED\nR2|C300R-001|WALKING_UNVERIFIED',clusters)
            self.assertEqual(final,read_json(work/'carpool_zone_preview.json'))

    def test_waiver_keeps_final_assignments_and_omits_only_the_missing_boundary(self):
        with TemporaryDirectory() as directory:
            root = Path(directory)
            (root/'data').mkdir()
            work = root/'work'
            rows = [point('R1','OSM-2'), point('R2','LOCAL-node/3')]
            header = ['restaurantId','zoneId','priceBandIds','name'] + [str(n) for n in range(33)]
            master = ('#schema=restaurants.v2|source=fixture\n'+'|'.join(header)+'\n'+
                      ''.join(f'{r["restaurantId"]}|Z99|PX|{r["name"]}'+'|'*33+'\n' for r in rows)).encode()
            (root/'data/restaurants.txt').write_bytes(master)
            final = dict(restaurants=rows, status=STATUS, roadSource='fixture road', boundarySource='fixture boundary', maxPairwiseMeters=300)
            feature = dict(type='Feature', id='OSM-2', geometry=dict(type='Polygon',
                           coordinates=[[[0,0],[0,1],[1,1],[0,0]]]), properties={})
            files = {'carpool_zone_preview.json':final,
                     'zone_boundaries.geojson':dict(features=[feature, dict(feature,id='LOCAL-node/3')]),
                     'snapshots/q1_relations.geojson':dict(features=[]),'snapshots/q2_localities.geojson':dict(features=[]),
                     'snapshots/q3_roads.json':raw_obj([dict(type='way',id=2)]),'snapshots/retrieval.json':{},
                     'preflight.json':dict(tools={}), 'reconstruction.json':{}}
            for name,data in files.items():
                atomic(work/name,canonical(data))
            atomic(work/'snapshots/snapshot_manifest.txt',b'fixture')
            gate_names = ('previewIntegrity','diameter','majorRoads','usedFeatures','reconstruction')
            snapshot_hashes = {name:digest(work/'snapshots'/name)
                               for name in ('q1_relations.geojson','q2_localities.geojson','q3_roads.json')}
            atomic(work/'geo_validation.json', canonical(dict(gates=dict.fromkeys(gate_names,'PASS') | {'usedFeatures': 'WAIVABLE_FAIL'}, hashes={},
                    snapshotHashes=snapshot_hashes, source={key:final[key] for key in ('status','roadSource','boundarySource')})))
            waiver = dict(sourceRef='relation/2', affectedRestaurantIds=['R1'], probeEvidenceLevel=HISTORICAL_EMPTY_CURRENT_UNAVAILABLE,
                          informationalReplayAlternative='LOCAL-node/3')
            with patch('stage_geo.inputs',return_value={}), patch('stage_geo.checked_waivers',return_value=[waiver]):
                out = stage(work, root, expected=(2,2,1))
                with self.assertRaises(ValueError):
                    stage(work, root, expected=(2,2,1))
            exceptions = (out/'boundary_exceptions.csv').read_text().splitlines()
            self.assertEqual('Z001,relation/2,R1,SOURCE_RELATION_NOT_IN_SNAPSHOT,HISTORICAL_EMPTY_CURRENT_UNAVAILABLE,LOCAL-node/3', exceptions[1])
            self.assertNotIn('Z001', {item['id'] for item in read_json(out/'zone_boundaries.geojson')['features']})
            self.assertIn('Z001|OSM-2|relation|2|Fixture|OSM_POLYGON', (out/'zone_registry.txt').read_text())
            assignments = (out/'zone_assignments.txt').read_text().splitlines()[2:]
            self.assertEqual(['R1|Z001|OSM_POLYGON|false|OSM-2',
                'R2|Z002|OSM_LOCALITY_PROJECT_CATCHMENT|false|LOCAL-node/3'], assignments)
            clusters = (out/'cluster_assignments.txt').read_text()
            self.assertIn(STATUS,clusters)
            self.assertIn('R1|C300R-001|WALKING_UNVERIFIED\nR2|C300R-001|WALKING_UNVERIFIED',clusters)
            self.assertEqual(final,read_json(work/'carpool_zone_preview.json'))

    def test_diameter_road_crossing_and_missing_roads(self):
        rows = [point('R1','OSM-2'), point('R2','LOCAL-node/3')]
        coords = {'R1':(101.65,3.1),'R2':(101.655,3.1)}
        self.assertEqual(1, len(check_clusters(rows,coords)['diameterViolations']))
        self.assertIsNone(check_clusters(rows,coords)['crossings'])
        road = dict(id=9, geometry=[dict(lon=101.6525,lat=3.1),dict(lon=101.6525,lat=3.11)])
        self.assertEqual(1, len(check_clusters(rows,coords,[road])['crossings']))
        self.assertTrue(intersects((0,0),(1,0),(1,0),(1,2)))
        self.assertFalse(intersects((0,0),(1,0),(2,0),(3,0)))

    def test_partitions_ignore_labels_and_report_split_without_writing(self):
        rows = [point('R1','OSM-2'), point('R2','LOCAL-node/3')]
        unchanged = [dict(row, clusterId='C300R-099') for row in rows]
        self.assertEqual('IDENTICAL', list(partition_changes(rows, unchanged))[0][1])
        unchanged[0]['clusterId'] = 'C300R-002'
        self.assertEqual('SPLIT', list(partition_changes(rows, unchanged))[0][1])
        self.assertEqual('C300R-001', rows[0]['clusterId'])

    def test_token_refuses_not_run_and_path_guard(self):
        with TemporaryDirectory() as directory:
            base = Path(directory)
            with self.assertRaises(ValueError):
                guard(base / 'data' / 'bad')
            with self.assertRaises(ValueError):
                safe_output(base)
            atomic(base/'geo_validation.json',canonical({'gates':dict.fromkeys(
                ('previewIntegrity','diameter','majorRoads','usedFeatures','reconstruction'),'NOT_RUN')}))
            atomic(base/'pipeline_state.json',canonical({}))
            with patch('approve_geo.inputs', return_value={}):
                with self.assertRaisesRegex(ValueError, 'NOT_RUN'):
                    manifest(base)
            self.assertFalse((base/'geo_confirmation_manifest.json').exists())

    def test_resume_skips_and_revalidates_changed_snapshot(self):
        with TemporaryDirectory() as directory:
            base = Path(directory)
            source, output = base/'snapshot', base/'report'
            atomic(source,b'one')
            calls = []
            def run():
                calls.append(source.read_bytes())
                atomic(output,source.read_bytes())
            for _ in range(2):
                self.assertTrue(Pipeline(base).run('compare',[source],[output],run))
            atomic(source,b'two')
            self.assertTrue(Pipeline(base).run('compare',[source],[output],run))
            self.assertEqual([b'one',b'two'],calls)

    def test_resume_refuses_to_rebuild_fetch(self):
        with TemporaryDirectory() as directory:
            work = Path(directory)
            fetch = unittest.mock.Mock()
            with self.assertRaisesRegex(ValueError, 'Resume cannot rebuild'):
                Pipeline(work, resume=True).run('fetch', [], [work/'missing'], fetch)
            fetch.assert_not_called()
            self.assertFalse((work/'pipeline_state.json').exists())

    def test_http_retry_fallback_and_rate(self):
        events = []
        with patch.object(Overpass, 'request', side_effect=[OSError('502'), canonical({'remark':'out of memory'}),
                canonical(raw_obj([dict(type='node',id=1)]))]) as request:
            _, _, endpoint = Overpass(sleep=events.append).fetch('approved query')
        self.assertEqual(ENDPOINTS[1],endpoint)
        self.assertEqual([4],events)
        self.assertEqual([ENDPOINTS[0],ENDPOINTS[0],ENDPOINTS[1]],[call.args[0] for call in request.call_args_list])
        class Opener:
            def open(self, req, timeout):
                self.request = req
                self.timeout = timeout
                return BytesIO(b'fixture')
        opener = Opener()
        client = Overpass(opener, sleep=events.append, clock=lambda: 11)
        client.request(ENDPOINTS[0], 'same query')
        client.request(ENDPOINTS[1], 'same query')
        self.assertEqual(2,events[-1])
        self.assertEqual(180,opener.timeout)
        self.assertEqual('FOP-404NotFound-student-project',opener.request.get_header('User-agent'))

    def test_split_merge_dedup_and_remark_rejection(self):
        left,right = split_query(f'way({BBOX});out geom;')
        self.assertIn('101.6508',left)
        self.assertIn('101.6508',right)
        one = dict(type='way',id=7)
        self.assertEqual(2,len(merge_documents([raw_obj([one]),raw_obj([one,dict(type='node',id=7)])])['elements']))
        with self.assertRaises(ValueError):
            document(json.dumps(raw_obj([one]) | {'remark':'partial'}))

    def test_fetch_failure_leaves_no_raw_snapshot(self):
        with TemporaryDirectory() as directory:
            work = Path(directory)
            client = Overpass()
            with patch('fetch_osm_snapshot.inputs', return_value={}), patch('fetch_osm_snapshot.queries',
                    return_value=[f'way({BBOX});out geom;']*3), patch.object(client,'fetch',side_effect=ValueError('fixture timeout')):
                with self.assertRaisesRegex(ValueError,'fixture timeout'):
                    fetch_snapshots(work,client)
            self.assertFalse((work/'snapshots/raw').exists())
            self.assertEqual({'q1','q2','q3'},set(read_json(work/'snapshots/fetch_status.json')['errors']))

    def test_probe_with_exact_q1_absence_waives_but_partial_and_failed_fetch_do_not(self):
        with TemporaryDirectory() as directory:
            work = Path(directory)
            snap = work/'snapshots'
            probes = {}
            for mode in ('current', 'historical'):
                name = f'snapshots/raw/probe_relation_2_{mode}.json'
                raw = raw_obj([])
                atomic(work/name, canonical(raw))
                probes[mode] = [dict(path=name, result='ABSENT', sha256=digest(work/name),
                    sourceQuery=probe_query(2, mode == 'historical'), endpoint=ENDPOINTS[0],
                    retrievedAtUtc=raw['osm3s']['timestamp_osm_base'],
                    osmTimestamp=raw['osm3s']['timestamp_osm_base'], elements=0)]
            atomic(snap/'relation_probes.json', canonical({'2': probes}))
            query = '[out:json][timeout:180];relation(id:1,2,3);out body geom;'
            q2 = f'[out:json];node({BBOX});out body;'
            atomic(work/'overpass_queries.md', ''.join(f'```\n{q}\n```\n' for q in (query,q2,q2)).encode())
            q1 = snap/'raw/q1_raw.json'
            geo = snap/'q1_relations.geojson'
            stamp = raw_obj([])['osm3s']['timestamp_osm_base']
            atomic(geo, canonical(dict(features=[])))
            atomic(snap/'q1_conversion.json', canonical(dict(raw='snapshots/raw/q1_raw.json',
                   sha256=digest(geo), osmTimestamp=stamp)))
            status = snap/'fetch_status.json'

            def response(ids, errors):
                atomic(q1, canonical(raw_obj([dict(type='relation', id=n) for n in ids])))
                query_text = query + '\n'
                atomic(snap/'retrieval.json', canonical(dict(q1=dict(path='snapshots/raw/q1_raw.json',
                       sourceQuery=query_text, querySha256=hashlib.sha256(query_text.encode()).hexdigest(),
                       endpoint=ENDPOINTS[0], elements=len(ids), sha256=digest(q1), osmTimestamp=stamp))))
                atomic(status, canonical(dict(errors=errors)))

            evidence = probe_attempts(work)
            response([1,3], {})
            self.assertEqual({2: CURRENT_AND_HISTORICAL_EMPTY}, proven_absent(work, {2}, 5, evidence))
            index = snap/'relation_probes.json'
            current = probes['current'][0]
            failed = dict(result='ERROR', sourceQuery=current['sourceQuery'], endpoint=current['endpoint'],
                          retrievedAtUtc=stamp, error='fixture timeout')
            atomic(index, canonical({'2': {**probes, 'current': [failed]}}))
            historical_only = probe_attempts(work)
            self.assertEqual({2: HISTORICAL_EMPTY_CURRENT_UNAVAILABLE},
                             proven_absent(work, {2}, 5, historical_only))
            atomic(index, canonical({'2': {**probes, 'historical': []}}))
            self.assertEqual({}, proven_absent(work, {2}, 5, probe_attempts(work)))

            present_path = 'snapshots/raw/probe_relation_2_current_attempt2.json'
            atomic(work/present_path, canonical(raw_obj([dict(type='relation', id=2)])))
            present = dict(current, path=present_path, sha256=digest(work/present_path), result='PRESENT', elements=1)
            atomic(index, canonical({'2': {**probes, 'current': [failed, current, present]}}))
            self.assertEqual({}, proven_absent(work, {2}, 5, probe_attempts(work)))
            self.assertEqual({}, proven_absent(work,{2},0,evidence))
            response([1], {})
            self.assertEqual({}, proven_absent(work, {2}, 5, historical_only))
            response([1,3], {'q1':'request timed out'})
            self.assertEqual({}, proven_absent(work, {2}, 5, historical_only))
            gates = dict.fromkeys(GATES, 'PASS')
            gates.update(usedFeatures='WAIVABLE_FAIL', majorRoads='NOT_RUN')
            with self.assertRaisesRegex(ValueError, 'NOT_RUN'):
                checked_waivers({'gates':gates},work)
            emit = unittest.mock.Mock()
            validated_features(geo, {'LOCAL-node/3':'Fixture'}, 'node', emit)
            emit.assert_called_once_with('HARD FAIL','MISSING_USED_NODE',source='node/3',old='Fixture')

    def test_token_binds_waiver_and_approve_requires_exact_code_and_reason(self):
        with TemporaryDirectory() as directory:
            work = Path(directory)
            code = 'MISSING_USED_RELATION:relation/14659148'
            body = {'waivers': [], 'warnings': {}, 'source': {'status': STATUS}}
            with patch('approve_geo.manifest', return_value=body):
                old = create_token(work)
                body['waivers'] = [{'waiver': code}]
                first_waiver = create_token(work)
                self.assertNotEqual(old, first_waiver)
                body['probeEvidenceLevel'] = {'relation/14659148': CURRENT_AND_HISTORICAL_EMPTY}
                current_token = create_token(work)
                body['probeEvidenceLevel']['relation/14659148'] = HISTORICAL_EMPTY_CURRENT_UNAVAILABLE
                token = create_token(work)
                self.assertNotEqual(current_token, token)
                with self.assertRaisesRegex(ValueError, 'Token mismatch'):
                    approve('Synthetic reviewer', current_token, work, waive=[code], waive_reason='Reviewed fixture')
                for codes, reason in (([], 'reviewed'), (['wrong'], 'reviewed'), ([code,code], 'reviewed'),
                                      ([code], '   ')):
                    with self.assertRaisesRegex(ValueError, 'waiver'):
                        approve('Synthetic reviewer', token, work, waive=codes, waive_reason=reason)
                self.assertFalse((work/'geo_integration_approval.json').exists())
