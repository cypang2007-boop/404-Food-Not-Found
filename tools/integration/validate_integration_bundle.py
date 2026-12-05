"""Validate the staged geography and price candidate and issue an owner review token."""
from collections import Counter
import csv
from datetime import date
from decimal import Decimal
from io import StringIO
from pathlib import Path
import re
import subprocess
import sys

import apply_price_overlay as price
from geo_common import ROOT, WORK, atomic, canonical, digest, guard, read_json
from run_geo_pipeline import tool

CANDIDATE = 'restaurants_candidate.txt'
OVERLAY = 'overlay_report.txt'
REPORT = 'integration_validation_report.txt'
DIFF = 'integration_diff_report.txt'
MANIFEST = 'integration_confirmation_manifest.json'
JAVA_GATE = 'Java loaders, price bands and strict budget'
REPRO_GATE = 'Reproducible validation report'
REF_CODES = {*price.BASIS.values(), 'REF_DIRECTORY_BRACKET'}


def require(ok, message):
    if not ok:
        raise ValueError(message)


def staging_path(work):
    staging = guard(work) / 'staging'
    require(staging.resolve() == staging, 'Staging path escapes the work area')
    return staging


def safe_file(path):
    require(path.resolve() == path and path.is_file(), f'Expected a regular staged file: {path.name}')
    return path


def records(table):
    _, fields, rows = table
    return [dict(zip(fields, [value.decode('utf-8').rstrip('\r\n') if i == 36 else value.decode('utf-8')
                              for i, value in enumerate(row)])) for row in rows]


def check_prices(rows):
    for row in rows:
        ref = row['restaurantId']
        if row['priceKnown'] == 'true':
            amounts = [row['minPriceRM'], row['maxPriceRM']]
            require(all(re.fullmatch(r'[0-9]+(?:\.[0-9]+)?', value) for value in amounts)
                    and Decimal(amounts[0]) <= Decimal(amounts[1])
                    and row['priceBasis'] in REF_CODES and row['priceSource'].strip(),
                    f'Invalid reference price for {ref}')
            stamp = row['priceCheckedAt']
            require(date.fromisoformat(stamp).isoformat() == stamp, f'Invalid research date for {ref}')
        else:
            require(row['priceKnown'] == 'false' and not any(row[key] for key in price.PRICE_FIELDS[1:]),
                    f'Unpriced row contains price data: {ref}')


def registry_and_destinations(geo):
    lines = safe_file(geo/'zone_registry.txt').read_text(encoding='utf-8').splitlines()
    registry = list(csv.DictReader(lines[1:], delimiter='|'))
    by_id = {row['zoneId']: row for row in registry}
    zones = [line.split('|') for line in safe_file(geo/'destination_zones.txt').read_text(encoding='utf-8').splitlines()
             if line.startswith('ZONE|')]
    names = {row[1]: row[2] for row in zones}
    require(len(registry) == len(by_id) == len(zones) == len(names) == 112
            and names.keys() == by_id.keys() and 'Z99' not in names
            and len({name.strip().casefold() for name in names.values() if name.strip()}) == len(names),
            'Zone registry or destination names disagree')
    return by_id, names


def check_waivers(geo, receipt, by_id, rows):
    exceptions = list(csv.DictReader(StringIO(safe_file(geo/'boundary_exceptions.csv').read_text(encoding='utf-8'))))
    require(any(row['zoneId'] == 'Z007' and row['sourceRef'] == 'relation/14659148' for row in exceptions),
            'Z007 boundary exception missing')
    by_zone = {}
    for row in rows:
        by_zone.setdefault(row['zoneId'], []).append(row['restaurantId'])
    actual = []
    for item in exceptions:
        zone, ref = item['zoneId'], item['sourceRef']
        registry = by_id[zone]
        require(ref == f"{registry['osmType']}/{registry['osmId']}"
                and item['status'] == 'SOURCE_RELATION_NOT_IN_SNAPSHOT'
                and sorted(by_zone.get(zone, [])) == item['affectedRestaurantIds'].split(' | '),
                f'Invalid exception for {zone}')
        actual.append(dict(waiver=f'MISSING_USED_RELATION:{ref}', sourceRef=ref,
                           affectedRestaurantIds=item['affectedRestaurantIds'].split(' | '),
                           probeEvidenceLevel=item['probeResult'],
                           informationalReplayAlternative=item['informationalReplayAlternative']))
    expected = receipt['waivers']
    require(actual == expected == receipt['hashes']['waivers']
            and len({item['sourceRef'] for item in actual}) == len(actual),
            'Exception list differs from the approved geo waiver list')


def inspect_bundle(work=WORK, root=ROOT):
    staging = staging_path(work)
    geo, overlay = staging/'geo', staging/'price'
    gates, details, hashes, counts = {}, {}, {}, {}
    tables, rows, zones, receipt, recount = {}, [], {}, {}, []

    def gate(name, check):
        try:
            check()
        except (OSError, ValueError, KeyError, TypeError, IndexError) as error:
            gates[name] = 'FAIL'
            details[name] = str(error)
        else:
            gates[name] = 'PASS'

    def structure():
        for name, path in ((price.BASE, root/'data'/price.BASE), (price.GEO, geo/price.GEO),
                           (CANDIDATE, overlay/CANDIDATE)):
            body = safe_file(path).read_bytes()
            hashes[name] = price.sha256(body)
            tables[name] = price.restaurant_table(body, name)
        require(hashes[price.BASE] == price.RESTAURANTS, 'Protected baseline SHA-256 differs')
        base, final = tables[price.BASE], tables[CANDIDATE]
        col = base[1].index('restaurantId')
        require(base[0] == final[0] and [row[col] for row in base[2]] == [row[col] for row in final[2]],
                'Candidate header or ID order differs')
        rows.extend(records(final))

    def column_changes():
        price.column_diff(tables[price.BASE], tables[CANDIDATE], {'zoneId', *price.PRICE_FIELDS}, 'Final vs baseline')
        price.column_diff(tables[price.GEO], tables[CANDIDATE], set(price.PRICE_FIELDS), 'Final vs geo')

    def bands_and_status():
        require(bool(rows), 'Candidate unavailable')
        for row, old in zip(rows, records(tables[price.BASE])):
            require(row['priceBandIds'] == 'PX' and row['status'] == old['status']
                    and row['verificationStatus'] == old['verificationStatus'],
                    f"Changed PX or status for {row['restaurantId']}")

    def prices():
        require(bool(rows), 'Candidate unavailable')
        check_prices(rows)

    def geo_zones():
        registry, names = registry_and_destinations(geo)
        require(bool(rows) and all(row['zoneId'] == 'Z99' or row['zoneId'] in registry for row in rows),
                'Candidate has an unknown zone')
        zones.update(names)
        check_waivers(geo, read_json(safe_file(work/price.RECEIPT)), registry, rows)

    def geo_integrity():
        supplied = {price.BASE: safe_file(root/'data'/price.BASE).read_bytes(),
                    price.GEO: safe_file(geo/price.GEO).read_bytes(),
                    price.GEO_SUMS: safe_file(geo/'SHA256SUMS').read_bytes(),
                    price.RECEIPT: safe_file(work/price.RECEIPT).read_bytes()}
        price.verify_geo(geo, supplied)
        receipt.update(read_json(work/price.RECEIPT))
        hashes['geoFiles'] = receipt['hashes']['staged']
        hashes[price.GEO_SUMS] = price.sha256(supplied[price.GEO_SUMS])
        hashes[price.RECEIPT] = price.sha256(supplied[price.RECEIPT])

    def overlay_recount():
        archived = guard(work)/'inputs'
        originals = {name: safe_file(archived/name).read_bytes()
                     for name in (price.BASE, price.GEO, price.CLASSIFICATION, price.MERGED, price.UPDATE)}
        for name, body in originals.items():
            if name in price.PINNED:
                require(price.sha256(body) == price.PINNED[name], f'Archived input changed: {name}')
        report = safe_file(overlay/OVERLAY).read_bytes()
        hashes[OVERLAY] = price.sha256(report)
        hashes[price.CLASSIFICATION] = price.sha256(originals[price.CLASSIFICATION])
        expected_sums = {CANDIDATE: hashes[CANDIDATE], OVERLAY: hashes[OVERLAY]}
        require(safe_file(overlay/'SHA256SUMS').read_bytes() == price.checksum_lines(expected_sums).encode(),
                'Price bundle checksum mismatch')
        require(price.sha256(price.overlay(originals, recount)) == hashes[CANDIDATE],
                'Rebuilt price candidate differs from staged bytes')
        original_report = report.decode('utf-8').splitlines()
        start = original_report.index(f'Restaurants: {price.ROWS}')
        require(original_report[start:start+len(recount)] == recount, 'Overlay report recount differs')
        require(f'{hashes[price.CLASSIFICATION]}  {price.CLASSIFICATION}' in original_report,
                'Classification hash differs from the reviewed overlay input')
        basis = Counter(row['priceBasis'] for row in rows if row['priceKnown'] == 'true')
        distribution = Counter(row['zoneId'] for row in rows)
        counts.update(restaurants=len(rows), priced=sum(basis.values()), unpriced=len(rows)-sum(basis.values()),
                      held=int(next(line for line in recount if line.startswith('Held: ')).split()[-1]),
                      zoneCount=len(zones), z99=distribution['Z99'], priceBasis=dict(basis))
        counts['unclassified'] = counts['unpriced'] - counts['held']

    gate('Candidate schema, rows and ID order', structure)
    gate('Allowed columns vs baseline and geo', column_changes)
    gate('PX bands, status and verification', bands_and_status)
    gate('Reference and empty price fields', prices)
    gate('Zone registry, destination names and Z007 exception', geo_zones)
    gate('Geo checksums and owner receipt', geo_integrity)
    gate('Overlay counts and checksums', overlay_recount)
    diff = diff_report(rows, zones, counts, recount) if all(v == 'PASS' for v in gates.values()) else b''
    return gates, details, hashes, counts, receipt, diff


def diff_report(rows, zones, counts, recount):
    held = recount[recount.index('Held by reason (a row can have several reasons):'):recount.index('Cross-check mismatches:')]
    lines = ['Integration differences | staging only',
             *(f'{key}: {counts[key]}' for key in ('restaurants', 'priced', 'unpriced', 'held', 'unclassified', 'zoneCount')),
             *held, '', 'Top 15 zones (zoneId | name | outlets):']
    dist = Counter(row['zoneId'] for row in rows)
    for key, number in sorted(dist.items(), key=lambda item: (-item[1], item[0]))[:15]:
        lines.append(f'{key} | {zones.get(key, "Unknown")} | {number}')
    lines += [f"Z99 outlets: {counts['z99']}", '', 'Price samples (up to 20 per basis):']
    for basis, count in sorted(counts['priceBasis'].items()):
        lines += [f'{basis} ({count} total)', 'restaurantId | name | zoneId | minRM | maxRM | priceCheckedAt']
        selected = sorted((row for row in rows if row['priceBasis'] == basis), key=lambda row: row['restaurantId'])
        for row in selected[:20]:
            lines.append(' | '.join(row[k] for k in ('restaurantId','name','zoneId','minPriceRM','maxPriceRM','priceCheckedAt')))
    return ('\n'.join(lines)+'\n').encode()


def java_marker(counts):
    return (f"Integration compatibility: loaded={counts['restaurants']} skipped=0 zones={counts['zoneCount']} "
            f"refPrices={counts['priced']} bandUnknown={counts['priced']} strictBudgetUnknown={counts['priced']}")


def run_java(work, root, counts):
    staging = staging_path(work)
    args = [tool('mvn'), '-o', '-q', '-Dtest=GeoStagingCompatibilityTest#actualPriceCandidateLoadsFromIsolatedCopy',
            f'-Dprice.candidate={staging/"price"/CANDIDATE}',
            f'-Dintegration.zones={staging/"geo"/"destination_zones.txt"}', 'test']
    result = subprocess.run(args, cwd=root/'backend', capture_output=True, timeout=600)
    combined = (result.stdout + result.stderr).decode('utf-8', errors='replace')
    require(result.returncode == 0 and java_marker(counts) in combined.splitlines(),
            f'Java compatibility failed (exit {result.returncode}): {combined[-2200:]}')


def review_payload(state):
    gates, details, hashes, counts, receipt, diff = state
    require(bool(diff) and all(value == 'PASS' for value in gates.values()), 'Static integration gates did not pass')
    passed = dict(gates, **{JAVA_GATE: 'PASS', REPRO_GATE: 'PASS'})
    body = report_bytes(passed, details, counts)
    manifest = dict(hashes={**hashes, REPORT: price.sha256(body), DIFF: price.sha256(diff)},
                    counts=counts, gates=passed, geoWaivers=receipt['waivers'], geoWaiveReason=receipt['waiveReason'],
                    geoProbeEvidenceLevel=receipt['probeEvidenceLevel'])
    return body, manifest, price.sha256(canonical(manifest))[:12]


def report_bytes(gates, details, counts):
    lines = ['Integration validation | staging only']
    for name, result in gates.items():
        lines.append(f'{name}: {result}' + (f' — {details[name]}' if name in details else ''))
    if gates[JAVA_GATE] == 'PASS':
        lines.append(java_marker(counts))
    return ('\n'.join(lines) + '\n').encode()


def main(work=WORK, root=ROOT):
    staging = staging_path(work)
    before = price.data_hashes(root)
    print('restaurants.txt SHA-256 before:', before.get('data/restaurants.txt'), flush=True)
    state = inspect_bundle(work, root)
    gates, details, _, counts, _, diff = state
    try:
        require(bool(diff) and len(before) == 55, 'Static gates or protected data count failed')
        run_java(work, root, counts)
        gates2 = inspect_bundle(work, root)
        body, manifest, token = review_payload(state)
        require(state == gates2 and body == review_payload(gates2)[0], 'Report or inputs changed on repeat')
        require(price.data_hashes(root) == before, 'Protected data changed')
    except (OSError, ValueError, subprocess.SubprocessError) as error:
        failed = {**gates, JAVA_GATE: 'FAIL', REPRO_GATE: 'FAIL'}
        body = report_bytes(failed, {**details, JAVA_GATE: str(error)}, counts)
        atomic(staging/REPORT, body)
        exit_code = 1
    else:
        atomic(staging/DIFF, diff)
        atomic(staging/REPORT, body)
        atomic(staging/MANIFEST, canonical(dict(manifest, token=token)))
        print(f'Owner token: {token}', flush=True)
        exit_code = 0
    print(body.decode('utf-8'), end='')
    after = price.data_hashes(root)
    print('restaurants.txt SHA-256 after:', after.get('data/restaurants.txt'))
    print(f'Data files before={len(before)} after={len(after)} unchanged={before == after}')
    return 1 if before != after else exit_code


if __name__ == '__main__':
    sys.exit(main())

