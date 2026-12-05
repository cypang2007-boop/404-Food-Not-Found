import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFileSync, writeFileSync, renameSync } from 'node:fs';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';
import vm from 'node:vm';
import osmtogeojson from 'osmtogeojson';

const PREVIEW = '8baf70384ce5a2f59730d4268d37b10b971239449fff7e23754a3c6dff16cc0f';
const MAP = '860259db94631efd16bb868b367c84cdf5093e67a25c5aba86c25665c4c387bd';
const sha256 = text => createHash('sha256').update(text).digest('hex');
const readJson = path => JSON.parse(readFileSync(path, 'utf8'));

function writeJson(file, value) {
  const temp = `${file}.${process.pid}.tmp`;
  writeFileSync(temp, JSON.stringify(value, null, 2) + '\n', { flag: 'wx' });
  renameSync(temp, file);
}

export function scriptText(html) {
  const matches = [...html.matchAll(/<script\s*>([\s\S]*?)<\/script>/gi)]
    .map(match => match[1]).filter(text => text.includes('function loadBoundaryData('));
  const markers = ['function applyRoadData(', 'function roadIndex(', 'function clusterWithRoads(',
    "document.getElementById('exportPreview').onclick=", "download('carpool_zone_preview.json'", 'const D ='];
  if (matches.length !== 1 || !markers.every(marker => matches[0].includes(marker))) {
    throw new Error('HTML reconstruction markers changed');
  }
  return matches[0];
}

export function createHarness(html) {
  const script = scriptText(html);
  if (sha256(html) !== MAP) throw new Error('HTML hash changed; review the map before running it');
  let layer;
  layer = new Proxy(() => layer, {
    get: (_, key) => key === 'then' ? undefined : layer,
  });
  const nodes = new Map();
  const document = {
    getElementById(id) {
      if (!nodes.has(id)) nodes.set(id, {
        value: 'all', replaceChildren(first) { this.value = first?.value ?? 'all'; },
        add() {}, addEventListener() {},
      });
      return nodes.get(id);
    },
  };
  // Only map/DOM rendering is stubbed. The sandbox has no fetch, process, require,
  // filesystem or timers. The exact HTML is trusted input, pinned in the manifest.
  const sandbox = vm.createContext({ document, L: layer, location: { protocol: 'file:' },
    Option: function Option(_text, value) { this.value = value; } }, { codeGeneration: { wasm: false } });
  vm.runInContext('globalThis.window = globalThis;', sandbox);
  for (const name of ['@turf/turf/turf.min.js', 'osmtogeojson/osmtogeojson.js']) {
    const bundle = readFileSync(new URL('./node_modules/' + name, import.meta.url), 'utf8');
    vm.runInContext(bundle, sandbox, { timeout: 10000, filename: name });
  }
  const epilogue = `
let capturedExport;
download = (name, value) => { if (name !== 'carpool_zone_preview.json') throw Error('Export name changed'); capturedExport = value; };
globalThis.geo = {
  restaurants: D.rests, roadIndex, clusterWithRoads,
  load(baseJSON, extraJSON) {
    const base = JSON.parse(baseJSON), extra = JSON.parse(extraJSON);
    localityPoints = extra.features.filter(f => f.geometry?.type === 'Point' && f.properties?.name &&
      ['suburb','quarter','neighbourhood'].includes(f.properties.place));
    if (localityPoints.length < 3) throw Error('Insufficient mapped locality points');
    const merged = [...new Map([...base.features, ...extra.features].map(f => [f.id || JSON.stringify(f.geometry), f])).values()];
    loadBoundaryData({ type: 'FeatureCollection', features: merged }, 'Reconstructed OSM snapshots');
  },
  async reconstruct(roadsJSON) {
    await applyRoadData(JSON.parse(roadsJSON), 'Reconstructed mapped centre-lines');
    document.getElementById('exportPreview').onclick();
    if (!capturedExport) throw Error('HTML export did not produce a preview');
    return { preview: capturedExport, zones, assign, edge, cfg };
  }
};`;
  vm.runInContext(script + '\n' + epilogue, sandbox, { timeout: 180000, filename: 'verified-map-inline.js' });
  return { geo: sandbox.geo, scriptSha256: sha256(script) };
}

export function assertRestaurants(restaurants, table) {
  const lines = table.replace(/^\uFEFF/, '').trimEnd().split(/\r?\n/);
  const fields = lines[1].split('|');
  const ids = ['restaurantId', 'lat', 'lon'].map(name => fields.indexOf(name));
  assert.equal(restaurants.length, lines.length - 2);
  lines.slice(2).forEach((line, index) => {
    const row = line.split('|');
    const [id, , lat, lon] = restaurants[index];
    assert.deepEqual([id, lat, lon], [row[ids[0]], Number(row[ids[1]]), Number(row[ids[2]])], `HTML restaurant row ${index + 1}`);
  });
}

export function convert(work) {
  const base = join(work, 'snapshots');
  const used = readJson(join(work, 'geo_inputs.json')).relations;
  const metadata = readJson(join(base, 'retrieval.json'));
  for (const [raw, result] of [['q1', 'q1_relations.geojson'], ['q2', 'q2_localities.geojson']]) {
    const entry = metadata[raw];
    const path = join(work, entry.path);
    const body = readFileSync(path);
    if (sha256(body) !== entry.sha256) throw new Error('Raw snapshot hash mismatch: ' + raw);
    const input = JSON.parse(body);
    if (input.remark || !input.elements?.length) throw new Error('Incomplete snapshot: ' + raw);
    let geo = osmtogeojson(input);
    const polygons = data => new Set(data.features.filter(f => ['Polygon','MultiPolygon'].includes(f.geometry?.type)
      && !f.properties?.tainted).map(f => f.id));
    let source = entry;
    if (raw === 'q1' && !used.every(id => polygons(geo).has(`relation/${id}`)) && metadata.q1_fallback) {
      const fallback = metadata.q1_fallback;
      const alternative = readFileSync(join(work, fallback.path));
      if (sha256(alternative) !== fallback.sha256) throw new Error('Fallback snapshot hash mismatch');
      const converted = osmtogeojson(JSON.parse(alternative));
      const ids = polygons(converted);
      if (used.every(id => ids.has(`relation/${id}`))) { geo = converted; source = fallback; }
    }
    if (!geo.features.length) throw new Error('No converted features: ' + raw);
    writeJson(join(base, result), geo);
    writeJson(join(base, `${raw}_conversion.json`), { raw: source.path, osmTimestamp: source.osmTimestamp,
      sha256: sha256(readFileSync(join(base, result))), features: geo.features.length });
  }
}

async function main() {
  const [mode, work, baseline] = process.argv.slice(2);
  if (sha256(readFileSync(join(work, 'carpool_zone_preview.json'))) !== PREVIEW) throw new Error('Finalized preview hash changed');
  if (mode === 'convert') return convert(work);
  const { geo, scriptSha256 } = createHarness(readFileSync(join(work, 'coverage_map_expanded_KL_PJ_zones.html'), 'utf8'));
  assertRestaurants(geo.restaurants, readFileSync(baseline, 'utf8'));
  if (mode === 'inspect') { console.log(scriptSha256); return; }
  if (mode !== 'reconstruct') throw new Error('Unknown operation');
  const snapshots = join(work, 'snapshots');
  const metadata = Object.fromEntries(['q1', 'q2'].map(key => [key, readJson(join(snapshots, `${key}_conversion.json`))]));
  geo.load(readFileSync(join(snapshots, 'q1_relations.geojson'), 'utf8'), readFileSync(join(snapshots, 'q2_localities.geojson'), 'utf8'));
  const result = await geo.reconstruct(readFileSync(join(snapshots, 'q3_roads.json'), 'utf8'));
  const features = result.zones.map(zone => ({ type: 'Feature', id: zone.id, geometry: zone.f.geometry,
    properties: { zoneId: zone.id, name: zone.name, sourceRef: zone.approx ? zone.sourceId : `relation/${zone.osm}`,
      approximate: Boolean(zone.approx), basis: zone.approx ? 'APPROX_CATCHMENT' : 'OSM_POLYGON',
      snapshotTimestamp: metadata[zone.approx ? 'q2' : 'q1'].osmTimestamp } }));
  writeJson(join(work, 'zone_boundaries.geojson'), { type: 'FeatureCollection', features });
  writeJson(join(work, 'reconstructed_preview.json'), result.preview);
  writeJson(join(work, 'reconstruction.json'), { scriptSha256, zones: features.length, clusters: result.cfg.groups.length,
    snapshotHashes: Object.fromEntries(['q1_relations.geojson', 'q2_localities.geojson', 'q3_roads.json'].map(name =>
      [name, sha256(readFileSync(join(snapshots, name)))])),
    limitation: 'Walking access is not verified. Road checks use mapped centre-lines.' });
}

if (import.meta.url === pathToFileURL(process.argv[1] ?? '').href) await main();
