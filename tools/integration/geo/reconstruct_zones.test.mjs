import assert from 'node:assert/strict';
import test from 'node:test';
import { readFileSync, existsSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { assertRestaurants, createHarness, scriptText } from './reconstruct_zones.mjs';

test('missing and changed inline markers fail closed', () => {
  assert.throws(() => scriptText('<script>function loadBoundaryData(){}</script>'), /markers changed/);
  assert.throws(() => createHarness(`<script>const D = {}; function loadBoundaryData(){}
    function applyRoadData(){} function roadIndex(){} function clusterWithRoads(){}
    document.getElementById('exportPreview').onclick=()=>download('carpool_zone_preview.json',{});</script>`), /hash changed/);
});

test('the restaurant check rejects coordinate or order drift', () => {
  const t = '#schema=restaurants.v2\nrestaurantId|name|lat|lon\nR1|One|3.1|101.65\n';
  assertRestaurants([['R1','One',3.1,101.65]], t);
  assert.throws(() => assertRestaurants([['R2','One',3.1,101.65]], t), /restaurant row/);
  assert.throws(() => assertRestaurants([['R1','One',3.2,101.65]], t), /restaurant row/);
});

const htmlPath = fileURLToPath(new URL('../../../collection_work/teamlead/2026-12-02/coverage_map_expanded_KL_PJ_zones.html', import.meta.url));
test('the pinned HTML boots unchanged with network disabled', {skip: !existsSync(htmlPath)}, () => {
  const {geo,scriptSha256} = createHarness(readFileSync(htmlPath,'utf8'));
  assert.equal(geo.restaurants.length,2248);
  assert.match(scriptSha256,/^[0-9a-f]{64}$/);
  const roads = geo.roadIndex({elements:[{type:'way',tags:{highway:'primary'},geometry:[{lat:0,lon:0},{lat:1,lon:0}]}]});
  assert.equal(roads.blocked([-1,0],[1,0]),true);
});
