"""Bind the retained package 7/8 dine-in review to one unsigned web-price manifest."""

from collections import Counter, defaultdict
import csv
from decimal import Decimal
from io import StringIO
from urllib.parse import urlsplit
import re

from automation_common import restaurants, rows
from batch_common import digest
from discover_sources import access_reason, approval_host, load_approvals, path_scopes


METHOD = 'WAVE1_COLLECTIVE_DINE_IN_REVIEW'
VCR_REFINED_METHOD = 'WAVE1_COLLECTIVE_DINE_IN_REVIEW_VCR_REFINED'
WAVE = 'collection_work/wave1'
R2 = f'{WAVE}/v1_staging/r2'
REVIEW = f'{R2}/bulk_refinement_20261205/portion_review.csv'
OBSERVATIONS = f'{R2}/pkg7/menu_observations.csv'
AUDIT = f'{R2}/pkg7/source_audit.csv'
APPROVALS = f'{WAVE}/v1_inputs/approved_hosts_pkg7_OWNER.csv'
SCOPES = f'{WAVE}/v1_inputs/path_scope_pkg7_OWNER.csv'
EXCLUDED = {'R02146', 'R01036', 'R01855', 'R01171', 'R02038', 'R00664', 'R01902', 'R00583'}
MEAL_TYPES = {'BEVERAGE': 'DRINK', 'POSSIBLE_MAIN': 'MAIN'}
CHARGES = {
    '': ('UNKNOWN', '', 'UNKNOWN', ''),
    '10% service charge and 6% SST': ('EXCLUDED', '10', 'EXCLUDED', '6'),
    '10% service charge and prevailing government taxes without stated tax rate':
        ('EXCLUDED', '10', 'UNKNOWN', ''),
}


def fact_key(row, price_field):
    return tuple(row[key] for key in (
        'restaurantId', 'sourceUrl', 'itemName', 'variant', 'locator', 'contentSha256', 'capturedAt'
    )) + (Decimal(row[price_field]),)


def collective_manifest(root, *, refine_vcr=False):
    # Local imports let the existing web-price entry points dispatch to this package.
    from web_price_evidence import PENDING, evidence_digest, require, table_hashes, verify_source

    review = rows(root / REVIEW)
    originals = {
        fact_key(row, 'price'): row for row in rows(root / OBSERVATIONS)
        if row['menuKind'] == 'DINE_IN' and row['branchApplicability'] == 'OUTLET_EVIDENCED'
    }
    captures = {
        tuple(row[k] for k in ('restaurantId', 'sourceUrl', 'capturedAt', 'contentSha256'))
        for row in rows(root / AUDIT)
        if row['phase'] in {'HTML_MENU', 'PDF_MENU'} and row['status'] == 'ACCESSED'
        and row['httpCode'] == '200'
    }
    approved = load_approvals([root / APPROVALS])
    scopes = path_scopes(root / SCOPES)
    roster = restaurants(root / 'data/restaurants.txt')
    groups = defaultdict(list)
    selection = Counter()
    seen = set()
    for row in review:
        rid = row['restaurantId']
        disposition = row['reviewDisposition']
        if (disposition != 'WEB_REVIEW_CANDIDATE' or rid in EXCLUDED
                or row['menuKind'] != 'DINE_IN' or row['branchApplicability'] != 'OUTLET_EVIDENCED'):
            selection[(rid, 'HELD' if disposition == 'WEB_REVIEW_CANDIDATE' else disposition)] += 1
            continue

        url = row['sourceUrl']
        host = approval_host(urlsplit(url).hostname or '')
        capture = rid, url, row['capturedAt'], row['contentSha256']
        original = originals.get(fact_key(row, 'priceRM'))
        require(rid in roster and capture in captures and original is not None,
                f'{rid}: missing matching retained menu capture')
        require(original['currency'] == 'MYR' and original['evidenceDate'] == row['evidenceDate'],
                f'{rid}: currency or date disagrees with the original observation')
        require(not access_reason(rid, url, approved, scopes)
                and 'OWNER-APPROVED' in approved[(rid, host)]['termsEvidence'],
                f'{rid}: missing A21 approval for the exact menu URL')
        require(row['ownerDecision'] == PENDING, f'{rid}: unexpected prior owner decision')
        unique = rid, row['itemName'], row['variant'], Decimal(row['priceRM'])
        require(unique not in seen, f'{rid}: duplicate item/variant/price')
        seen.add(unique)
        groups[capture].append(row)
        selection[(rid, 'SELECTED')] += 1

    sources = []
    for (rid, url, captured, sha256), group in sorted(groups.items()):
        notes = {row['chargesNote'] for row in group}
        dates = {(row['evidenceDate'], row['evidenceDateBasis']) for row in group}
        require(len(notes) == len(dates) == 1, f'{rid}: mixed charges or dates require separate review')
        note = next(iter(notes))
        date, basis = next(iter(dates))
        require(note in CHARGES and bool(basis), f'{rid}: unsupported charge wording or date basis')
        svc_mode, svc_pct, tax_mode, tax_pct = CHARGES[note]
        items = [dict(
            itemName=row['itemName'], variant=row['variant'], priceRM=f"{Decimal(row['priceRM']):.2f}",
            section=row['section'], locator=row['locator'], mealCategory=row['mealCategory'],
            recordedPortionClass=row['portionClass'], recordedPortionEvidence=row['portionEvidence']
        ) for row in group]
        if refine_vcr and rid == 'R01802':
            children = [item for item in items if item['section'] == '03 Kiddy Meal 0730 – 1530']
            require({item['itemName'] for item in children} ==
                    {'Baby Breakfast', 'Junior English Muffin', "Mini Pennsylvania's Soul"},
                    'VCR Kiddy Meal section differs from the retained review')
            for item in children:
                item['servingClass'] = 'CHILD_SIZE'
                item['servingEvidence'] = item['section']
        require(all(item['locator'] for item in items), f'{rid}: item locator missing')
        source = dict(
            restaurantId=rid, sourceUrl=url, fetchedUtc=captured, contentSha256=sha256,
            evidenceDate=date, evidenceDateBasis=basis, menuKind='DINE_IN',
            branchApplicability='OUTLET_EVIDENCED', ownerDecision=PENDING,
            outletEvidence=approved[(rid, approval_host(urlsplit(url).hostname))]['officialEvidence'],
            charges=dict(serviceChargeMode=svc_mode, serviceChargePct=svc_pct, taxMode=tax_mode,
                         taxPct=tax_pct, chargeNote=note or 'No service charge or tax stated'),
            items=items, extractedTextSha256=evidence_digest(items)
        )
        verify_source(source)
        sources.append(source)

    require(sources, 'No eligible dine-in price review rows')
    inputs = (REVIEW, OBSERVATIONS, AUDIT, APPROVALS, SCOPES,
              f'{R2}/pkg8/menu_observations.csv', 'data/price_items.txt', 'data/price_profile.txt')
    manifest = dict(
        method=VCR_REFINED_METHOD if refine_vcr else METHOD,
        sources=sources, restaurantsSha256=digest(root / 'data/restaurants.txt'),
        captureInputs={path: digest(root / path) for path in inputs},
        portions=dict(accepted=[], policy='Explicit evidence only. Measurements do not prove a single serving.'),
        selection=[dict(restaurantId=rid, disposition=status, rows=count)
                   for (rid, status), count in sorted(selection.items())],
    )
    manifest['simulatedTableHashes'] = table_hashes(collective_tables(manifest, 'WEB_EVIDENCE_SIMULATION'))
    return manifest


def collective_tables(manifest, reviewer):
    from web_price_evidence import require, table

    profiles, items = {}, []
    for source in manifest['sources']:
        rid = source['restaurantId']
        require(rid not in profiles, f'{rid}: one outlet price profile expected')
        ref = source['sourceUrl'] + '#sha256=' + source['contentSha256']
        checked = source['fetchedUtc'][:10]
        modes = source['charges'].copy()
        note = modes.pop('chargeNote')
        profiles[rid] = dict(restaurantId=rid, priceCompleteness='PARTIAL_MENU', sourceRef=ref,
                             checkedAt=checked, checkedBy=reviewer, note=note, **modes)
        dishes = {}
        for number, item in enumerate(source['items'], 1):
            dish_id = dishes.setdefault((item['section'], item['itemName']), f'{rid}-D{number:03}')
            evidence = item['recordedPortionEvidence']
            recorded = item['recordedPortionClass']
            sharing = recorded in {'EXPLICIT_GROUP', 'EXPLICIT_SHARING', 'SHARING'} and bool(evidence)
            party = re.search(r'\b(?:serves|for)\s+(\d+)\b', evidence, re.IGNORECASE) if sharing else None
            details = [
                'DINE_IN', item['section'], item['locator'], source['evidenceDate'],
                source['evidenceDateBasis'], note,
            ]
            if evidence:
                details.append(f'{recorded}: {evidence}')
            serving = item.get('servingClass')
            if serving:
                details.append('Printed serving category: ' + item['servingEvidence'])
            items.append(dict(
                itemId=f'{rid}-I{number:03}', restaurantId=rid, dishId=dish_id, dishName=item['itemName'],
                mealType=MEAL_TYPES.get(item['mealCategory'], 'OTHER'), variantLabel=item['variant'],
                portionClass=serving or ('SHARING' if sharing else 'UNKNOWN'),
                portionEvidence='LABELLED_ON_MENU' if sharing or serving else 'NONE',
                servesPeople=party[1] if party else '', priceSen=str(int(Decimal(item['priceRM']) * 100)),
                isPromo='N', scope='OUTLET', scopeNote=' / '.join(filter(None, details)),
                sourceType='OFFICIAL_MENU', sourceRef=ref, checkedAt=checked, checkedBy=reviewer,
            ))
    return {'price_items.txt': table('price_items', items), 'price_profile.txt': table('price_profile', profiles.values())}


def outlet_csv(manifest, roster):
    output = StringIO(newline='')
    writer = csv.writer(output, lineterminator='\n')
    writer.writerow(('restaurantId', 'name', 'rows', 'eligibleMains', 'portionEvidenceKnown',
                     'portionEvidenceUnknown', 'servingClassKnown', 'servingClassUnknown',
                     'chargesKnown', 'chargesUnknown', 'serviceChargeMode', 'taxMode'))
    for source in manifest['sources']:
        rid, items, charge = source['restaurantId'], source['items'], source['charges']
        known = sum(item['recordedPortionClass'] != 'UNKNOWN' or bool(item.get('servingClass')) for item in items)
        serving = sum(bool(item.get('servingClass')) or (
            item['recordedPortionClass'] in {'EXPLICIT_GROUP', 'EXPLICIT_SHARING', 'SHARING'}
            and bool(item['recordedPortionEvidence'])) for item in items)
        charge_known = len(items) if 'UNKNOWN' not in (charge['serviceChargeMode'], charge['taxMode']) else 0
        writer.writerow((rid, roster[rid]['name'], len(items), 0, known, len(items) - known,
                         serving, len(items) - serving, charge_known, len(items) - charge_known,
                         charge['serviceChargeMode'], charge['taxMode']))
    return output.getvalue()
