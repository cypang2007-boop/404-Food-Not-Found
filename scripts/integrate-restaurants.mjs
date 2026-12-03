import { readFileSync, writeFileSync, mkdirSync } from "node:fs";
import { resolve } from "node:path";
import { exportBrowserCatalog } from "./export-browser-catalog.mjs";

const [sourceDir, zoneFile] = process.argv.slice(2);
if (!sourceDir) throw new Error("Usage: node scripts/integrate-restaurants.mjs <source-directory> [zone-export.json]");
const read = path => readFileSync(path, "utf8").replace(/^\uFEFF/, "");
const source = name => read(resolve(sourceDir, name));
const issues = [];
const issue = (id, reason) => issues.push([id, reason]);
const cell = value => String(value ?? "").replace(/[\r\n|]/g, " ");

function table(file, content = source(file)) {
  const lines = content.split(/\r?\n/).filter(line => line.trim() && !line.startsWith("#"));
  const fields = lines.shift().split("|");
  return lines.flatMap((line, index) => {
    const values = line.split("|");
    if (fields.length !== values.length) {
      issue(values[fields.indexOf("restaurantId")] || "line " + (index + 2), file + " malformed record");
      return [];
    }
    return [Object.fromEntries(fields.map((key, i) => [key, values[i].trim()]))];
  });
}

const map = JSON.parse(source("coverage_map_expanded_KL_PJ_zones.html").match(/^const D = (\{.*\});\r?$/m)[1]);
const reference = map.origins.find(row => row.id === "G01");
const pins = new Map(map.rests.map(row => [row[0], row]));
if (pins.size !== map.rests.length) throw new Error("Duplicate restaurant IDs in the map");
const campus = new Set(map.excl.filter(row => row[4] === "IN").map(row => row[0]));
const assignments = new Map();
let zoneStatus = "";
if (zoneFile) {
  const data = JSON.parse(read(zoneFile));
  if (data.maxPairwiseMeters !== 300 || !Array.isArray(data.restaurants)) {
    throw new Error("Expected restaurant assignments from the map's 300-metre export");
  }
  zoneStatus = data.status ?? "";
  for (const row of data.restaurants) {
    if (pins.get(row.restaurantId)?.[1] !== row.name || assignments.has(row.restaurantId)) {
      issue(row.restaurantId, "Unmatched or conflicting zone export record");
    } else assignments.set(row.restaurantId, row);
  }
}

const master = table("restaurants.txt");
const identities = new Map();
const conflicts = new Set();
for (const row of master) {
  if (!row.restaurantId || !row.name) issue(row.restaurantId, "Missing ID or name");
  else if (identities.has(row.restaurantId)) {
    issue(row.restaurantId, "Conflicting entries carry the same ID");
    conflicts.add(row.restaurantId);
  } else identities.set(row.restaurantId, row);
}

const prices = new Map();
for (const file of ["restaurants_with_price_ranges_update", "unique_restaurants_known_prices.txt"]) {
  for (const row of table(file)) {
    const id = row.restaurantId;
    const price = value => /^\d+(?:\.\d+)?$/.test(value) ? Number(value) : NaN;
    const min = price(row.minPriceRM), max = price(row.maxPriceRM);
    if (identities.get(id)?.name !== row.name) issue(id, file + " unmatched or conflicting pricing identity");
    else if (!Number.isFinite(min) || !Number.isFinite(max) || min < 0 || max <= 0 || min > max || !row.priceSource) {
      issue(id, file + " invalid price range or missing source");
    } else if (prices.has(id)) issue(id, file + " overlaps the higher-priority updated source");
    else prices.set(id, row);
  }
}
const inherited = new Map();
for (const row of table("restaurant-chain-price-approvals.txt", read("data/restaurant-chain-price-approvals.txt"))) {
  const target = identities.get(row.restaurantId);
  const origin = identities.get(row.representativeId);
  const price = prices.get(row.representativeId);
  if (!target || !origin || !price || !target.brand || target.brand !== origin.brand ||
      target.establishmentType !== origin.establishmentType || !row.branchEvidence || !row.menuEvidence) {
    issue(row.restaurantId, "Configured shared chain pricing could not be validated");
  } else if (!prices.has(row.restaurantId)) {
    inherited.set(row.restaurantId, { ...price, confidence: "LOW", evidenceNotes: row.evidenceNotes });
  }
}

const photos = new Map();
for (const photo of table("restaurant-profile-photos.txt", read("data/restaurant-profile-photos.txt"))) {
  if (identities.get(photo.restaurantId)?.name !== photo.name) {
    issue(photo.restaurantId, "Unmatched profile photo");
  } else photos.set(photo.restaurantId, photo);
}

for (const row of table("duplicate_restaurant_names.txt")) {
  if (row.action === "REMOVED" && !prices.has(row.restaurantId) && !inherited.has(row.restaurantId)) {
    issue(row.restaurantId, "Chain or branch price applicability needs verification. Representative " + row.representativeId);
  }
}

function distance(lat, lon) {
  const rad = Math.PI / 180;
  const a = Math.sin((lat - reference.lat) * rad / 2) ** 2
    + Math.cos(lat * rad) * Math.cos(reference.lat * rad) * Math.sin((lon - reference.lon) * rad / 2) ** 2;
  return 6371 * 2 * Math.asin(Math.sqrt(a));
}

const osmIds = new Map();
const imported = new Set();
const stats = { original: master.length, imported: 0, active: 0, duplicates: 0, closed: 0, priced: 0, inherited: 0, zones: 0, photos: 0, campusExclusionsInMap: campus.size };
const out = [];
for (const row of identities.values()) {
  const id = row.restaurantId;
  const pin = pins.get(id);
  const lat = Number(row.lat), lon = Number(row.lon);
  const osm = row.osmType + "/" + row.osmId;
  if (conflicts.has(id)) continue;
  if (!row.lat || !row.lon || !Number.isFinite(lat) || !Number.isFinite(lon) || Math.abs(lat) > 90 || Math.abs(lon) > 180) {
    issue(id, "Invalid coordinates");
    continue;
  }
  const km = distance(lat, lon);
  if (campus.has(osm) || km > 10 || row.status === "EXCLUDED") {
    issue(id, "Campus exclusion or outside the 10 km radius");
    continue;
  }
  if (!pin || pin[1] !== row.name || Math.abs(pin[2] - lat) > 0.000001 || Math.abs(pin[3] - lon) > 0.000001) {
    issue(id, "Missing or conflicting map pin; campus eligibility unverified");
    continue;
  }
  const direct = prices.get(id);
  const price = direct ?? inherited.get(id);
  const photo = photos.get(id);
  let status = row.status;
  if (/^(CLOSED|PERMANENTLY_CLOSED)$/.test(status) || price?.closureStatus === "PERMANENTLY_CLOSED") {
    status = "PERMANENTLY_CLOSED";
    stats.closed++;
  } else if (row.osmType && row.osmId && osmIds.has(osm)) {
    issue(id, "Repeated OSM identity. Canonical ID " + osmIds.get(osm));
    status = "DUPLICATE";
    stats.duplicates++;
  } else if (status !== "ACTIVE") {
    issue(id, "Master status requires review: " + status);
    continue;
  } else if (row.osmType && row.osmId) osmIds.set(osm, id);

  const zone = assignments.get(id);
  const zoneId = zone?.candidateZoneId !== "Z99" && zone?.candidateZoneName ? zone.candidateZoneId : "";
  if (!zoneId) issue(id, "No saved named zone assignment");
  if (status === "ACTIVE") {
    stats.active++;
    stats.priced += Number(!!direct);
    stats.inherited += Number(!direct && !!price);
    stats.zones += Number(!!zoneId);
    if (photo) stats.photos++;
    else issue(id, "No verified permitted profile photograph");
  }
  imported.add(id);
  out.push([id,row.name,row.address,row.cuisines,row.rawCuisine,lat,lon,km.toFixed(6),row.osmType,row.osmId,
    row.brand,row.establishmentType,row.openingHoursRaw,row.website,status,
    price?.minPriceRM,price?.maxPriceRM,price?.priceBasis,price?.priceSource,price?.priceCheckedAt,
    price?.confidence,price?.priceStatus,price ? (!direct || price.priceBasis === "CHAIN_MENU_REFERENCE" || price.priceStatus === "CHAIN_MENU_REFERENCE" ? "CHAIN_ESTIMATE" : "DIRECT") : "",price?.restaurantId,
    zoneId,zoneId ? zone.candidateZoneName : "",zone?.clusterId,photo?.photoUrl,photo?.photoAttribution,photo?.photoType,
    zone?.assignmentMethod,zone ? zoneStatus : "",photo?.photoSource,photo?.photoCheckedAt,photo?.photoLicenseUrl,price?.evidenceNotes].map(cell).join("|"));
}
for (const [id] of pins) if (!identities.has(id)) issue(id, "Map pin missing from master roster");
for (const [id] of prices) if (!imported.has(id)) issue(id, "Price has no imported outlet");
const target = "backend/src/main/resources/restaurant-data";
mkdirSync(target, { recursive: true });
const snapshot = [
  "# OSM-backed master roster. © OpenStreetMap contributors, ODbL. Distance reference: " + reference.name,
  "restaurantId|name|address|cuisines|rawCuisine|latitude|longitude|distanceKm|osmType|osmId|brand|establishmentType|openingHours|website|status|minPriceRM|maxPriceRM|priceBasis|priceSource|priceCheckedAt|priceConfidence|priceStatus|priceMatchType|priceSourceRestaurantId|zoneId|zoneName|clusterId|photoUrl|photoAttribution|photoType|zoneAssignmentMethod|zoneStatus|photoSource|photoCheckedAt|photoLicenseUrl|priceEvidenceNotes",
  ...out,
].join("\n") + "\n";
writeFileSync(target + "/restaurants.txt", snapshot);
exportBrowserCatalog(snapshot);
writeFileSync("data/restaurant-integration-issues.txt", "restaurantId|reason\n" + issues.map(row => row.map(cell).join("|")).join("\n") + "\n");
console.log(JSON.stringify({ ...stats, imported: imported.size, issues: issues.length, reference }, null, 2));
