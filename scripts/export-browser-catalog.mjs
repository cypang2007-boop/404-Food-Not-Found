import { readFileSync, writeFileSync, mkdirSync } from "node:fs";
import { pathToFileURL } from "node:url";

// Derive the browser catalog from the same snapshot Spring Boot loads.
export function exportBrowserCatalog(snapshot) {
  const [header, ...rows] = snapshot.split(/\r?\n/).filter(line => line && !line.startsWith("#"));
  const columns = header.split("|");
  const catalog = rows.flatMap(line => {
    const row = Object.fromEntries(line.split("|").map((value, index) => [columns[index], value]));
    const min = row.minPriceRM ? Number(row.minPriceRM) : NaN;
    const max = row.maxPriceRM ? Number(row.maxPriceRM) : NaN;
    if (row.status !== "ACTIVE" || row.priceSourceRestaurantId !== row.restaurantId
        || !Number.isFinite(min) || !Number.isFinite(max) || min < 0 || max <= 0 || min > max) return [];
    const fields = ["restaurantId","name","address","openingHours","website","zoneId","zoneName","clusterId",
      "zoneStatus","zoneAssignmentMethod","priceMatchType","photoUrl","photoType","photoAttribution",
      "photoSource","photoLicenseUrl"];
    const entry = Object.fromEntries(fields.filter(key => row[key]).map(key => [key, row[key].replaceAll("\\s", "; ").replaceAll("\\n", "\n")]));
    entry.cuisines = row.cuisines ? row.cuisines.split(/\s*;\s*/) : [];
    entry.cuisine = entry.cuisines.join(", ");
    entry.destinationArea = row.zoneName;
    entry.distanceKm = Number(row.distanceKm);
    entry.minPriceRM = min;
    entry.maxPriceRM = max;
    entry.source = "OpenStreetMap";
    entry.mapUrl = "https://www.google.com/maps/search/?api=1&query=" + row.latitude + "%2C" + row.longitude;
    return [entry];
  });
  mkdirSync("frontend/data", {recursive:true});
  writeFileSync("frontend/data/restaurants.json", "[\n" + catalog.map(row => JSON.stringify(row)).join(",\n") + "\n]\n");
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) exportBrowserCatalog(readFileSync("backend/src/main/resources/restaurant-data/restaurants.txt","utf8"));
