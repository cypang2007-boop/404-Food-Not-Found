"""Bind reviewed Wave 1 menu facts to their original capture logs and output rows."""
from collections import defaultdict
from datetime import datetime, timedelta
from decimal import Decimal
import hashlib
import json
import re
from urllib.parse import urlsplit

from automation_common import rows
from batch_common import METHOD, digest, json_bytes, token_for
from capture_menu import freshness
from discover_sources import access_reason, approval_host, load_approvals, path_scopes
from import_working_sheet import escape, HEADERS
from portion_proposals import project_portions
from web_menu_portions import review_portions
from vishal_web_evidence import SELECTION, vishal_capture_sources, vishal_portions
from collective_dine_in_evidence import (
    METHOD as COLLECTIVE_METHOD, VCR_REFINED_METHOD, collective_manifest, collective_tables
)

COLLECTIVE_METHODS = {COLLECTIVE_METHOD, VCR_REFINED_METHOD}

MANIFEST = 'web_price_manifest.json'
RECEIPT = 'web_price_approval.json'
PENDING = 'OWNER_REVIEW_REQUIRED'
ATTESTATION = ('Owner reviewed the web evidence, outlet applicability, explicit dine-in prices '
               'and freshness flags and collectively accepted the attached portion proposals. '
               'Conventional portions are inferred from the dish and menu section; unstated charges remain unverified.')
CAPTURES = {
    'R01871': ('pkg2', 'menu_items_R01871.csv', 48),
    'R00222': ('r2/r2_batch_002', 'menu_items_R00222.csv', 78),
}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def evidence_digest(items):
    return hashlib.sha256(json_bytes(items)).hexdigest()


def verify_source(source):
    require(re.fullmatch(r'[0-9a-f]{64}', source.get('contentSha256', '')), 'Fetched bytes hash is required')
    timestamp = datetime.fromisoformat(source['fetchedUtc'])
    require(timestamp.utcoffset() == timedelta(0), 'Capture timestamp must be UTC')
    require(source['ownerDecision'] == PENDING, 'Owner decision must be recorded in a separate receipt')
    items = source['items']
    require(items and source.get('extractedTextSha256') == evidence_digest(items), 'Extracted text hash mismatch')
    for item in items:
        require(item['itemName'].strip() and item['section'].strip()
                and re.fullmatch(r'[0-9]{1,5}\.[0-9]{2}', item['priceRM'])
                and 0 < Decimal(item['priceRM']) <= 2000, 'Invalid factual item or price')
    status = ('UNDATED' if source['evidenceDate'] == 'UNDATED'
              else freshness(source['evidenceDate'], source['fetchedUtc']))
    require(status in {'UNDATED', 'CURRENT'}, 'Freshness requires reference-only handling')
    return status


def capture_sources(root):
    wave = root/'collection_work/wave1'
    inputs = wave/'v1_inputs'
    result = []
    hashes = {}
    for rid, (folder, filename, count) in CAPTURES.items():
        batch = wave/'v1_staging'/folder
        package = folder.split('/')[0] if rid == 'R01871' else 'pkg3'
        host_file = inputs/f'approved_hosts_{package}_OWNER.csv'
        scope_file = inputs/f'path_scope_{package}_OWNER.csv'
        item_file, log_file = batch/filename, batch/'live_source_outcomes.csv'
        for path in (host_file, scope_file, item_file, log_file):
            hashes[path.relative_to(root).as_posix()] = digest(path)
        approvals, scopes = load_approvals([host_file]), path_scopes(scope_file)
        log = {(row['restaurantId'], row.get('sourceUrl', row.get('url')), row['utc']): row
               for row in rows(log_file)}
        groups = defaultdict(list)
        captured = rows(item_file)
        require(len(captured) == count, f'{rid}: capture count changed')
        for row in captured:
            require((row['restaurantId'], row['currency'], row['menuKind'], row['scope'],
                     row['disposition'], row['budgetMatching']) ==
                    (rid, 'MYR', 'DINE_IN', 'OUTLET', PENDING, 'EXCLUDED_PENDING_REVIEW'),
                    f'{rid}: item is outside this reviewed evidence route')
            groups[row['sourceUrl']].append(row)
        for url, group in groups.items():
            parts = urlsplit(url)
            require(parts.scheme == 'https' and parts.netloc == parts.hostname
                    and not parts.query and not parts.fragment
                    and not access_reason(rid, url, approvals, scopes), f'Unapproved source: {url}')
            key = rid, approval_host(parts.hostname)
            head = group[0]
            record = log.get((rid, url, head['capturedAt']), {})
            require(record.get('status') == 'ACCESSED' and record.get('httpCode') == '200'
                    and (record.get('robots') == 'ALLOWED' or record.get('reason') == 'LIVE_ROBOTS_ALLOWED')
                    and record['contentSha256'] == head['contentSha256'], f'Capture log mismatch: {url}')
            metadata = ('capturedAt', 'contentSha256', 'evidenceDate', 'evidenceDateBasis',
                        'freshnessFlag', 'serviceChargeMode', 'serviceChargePct', 'taxMode', 'taxPct', 'chargeNote')
            require(all(all(row.get(field) == head.get(field) for field in metadata) for row in group),
                    f'Inconsistent source evidence: {url}')
            facts = [dict(itemName=row['itemName'], priceRM=row['priceRM'], variant=row.get('variant', ''),
                          section=row['section'] or row.get('category', ''), page=row.get('page', ''))
                     for row in group]
            source = dict(restaurantId=rid, sourceUrl=url, fetchedUtc=head['capturedAt'],
                          contentSha256=head['contentSha256'], extractedTextSha256=evidence_digest(facts),
                          evidenceDate=head['evidenceDate'] or 'UNDATED', ownerDecision=PENDING,
                          evidenceDateBasis=head.get('evidenceDateBasis') or 'No menu date on page',
                          freshnessFlag=head['freshnessFlag'], hostApproval=approvals[key],
                          pathScope=dict(restaurantId=rid, hostname=key[1], allowedPathPrefixes=list(scopes[key])),
                          charges={field: head.get(field, '') for field in metadata[5:]}, items=facts)
            rendering = head.get('renderMethod','')
            if rendering or record.get('renderMethod'):
                require(rendering == record.get('renderMethod') == 'BROWSER_RENDERED'
                        and all(row.get('renderMethod') == rendering for row in group),
                        f'Rendered evidence must match the capture log: {url}')
                source['renderMethod'] = rendering
            verify_source(source)
            result.append(source)
    return result, hashes


def table(name, records):
    header = HEADERS[name]
    lines = [f'#schema={name}.v1|source=Wave 1 web evidence', '|'.join(header)]
    lines.extend('|'.join(escape(row.get(field, '')) for field in header) for row in records)
    return ('\n'.join(lines) + '\n').encode('utf-8')


def menu_records(sources, reviewer):
    items, profiles, dishes = [], {}, {}
    sequence = defaultdict(int)
    for source in sources:
        rid = source['restaurantId']
        ref = source['sourceUrl'] + '#sha256=' + source['contentSha256']
        checked = source['fetchedUtc'][:10]
        charges = source['charges'].copy()
        note = charges.pop('chargeNote')
        profile = dict(restaurantId=rid, priceCompleteness='PARTIAL_MENU', sourceRef=ref,
                       checkedAt=checked, checkedBy=reviewer, note=note, **charges)
        if rid in profiles:
            require(all(profiles[rid][key] == value for key, value in charges.items()),
                    f'{rid}: mixed charge terms require separate review')
        else:
            profiles[rid] = profile
        for fact in source['items']:
            sequence[rid] += 1
            number = sequence[rid]
            details = ' / '.join(filter(None, (fact['section'], f"PDF page {fact['page']}" if fact['page'] else '',
                                             source['evidenceDate'], source['evidenceDateBasis'], note)))
            dish_key = rid, fact['section'], fact['itemName']
            dish_id = dishes.setdefault(dish_key, f'{rid}-D{number:03}')
            items.append(dict(itemId=f'{rid}-I{number:03}', restaurantId=rid, dishId=dish_id,
                              dishName=fact['itemName'], mealType='OTHER', variantLabel=fact['variant'],
                              portionClass='UNKNOWN', portionEvidence='NONE',
                              priceSen=str(int(Decimal(fact['priceRM'])*100)), isPromo='N', scope='OUTLET',
                              scopeNote=details, sourceType='OFFICIAL_MENU', sourceRef=ref,
                              checkedAt=checked, checkedBy=reviewer))
    return items, list(profiles.values())


def output_rows(sources, reviewer, review, *, apply_proposals=False):
    items, profiles = menu_records(sources, reviewer)
    for item in items:
        classification = review['classifications'][item['itemId']]
        item['mealType'] = classification['mealType']
        if apply_proposals and classification['status'] == 'SHARING':
            item.update(portionClass='SHARING', portionEvidence='LABELLED_ON_MENU')
    if apply_proposals or review.get('ownerConfirmedBeforeBatch'):
        items = project_portions(items, {'portions': review})
    return {'price_items.txt': table('price_items', items), 'price_profile.txt': table('price_profile', profiles)}


def table_hashes(tables):
    return {name: hashlib.sha256(blob).hexdigest() for name, blob in tables.items()}


def manifest_body(root, *, vishal_exclusions=None):
    selection = {}
    if vishal_exclusions is None:
        sources, hashes = capture_sources(root)
        portion_review = review_portions
    else:
        sources, hashes = vishal_capture_sources(root,vishal_exclusions)
        portion_review = vishal_portions
        selection = dict(vishalExclusions=vishal_exclusions,workState=PENDING)
    item_rows, _ = menu_records(sources, 'WEB_EVIDENCE_SIMULATION')
    portions = portion_review(sources, item_rows)
    unknown = output_rows(sources, 'WEB_EVIDENCE_SIMULATION', portions)
    proposed = output_rows(sources, 'WEB_EVIDENCE_SIMULATION', portions, apply_proposals=True)
    return dict(method='WAVE1_WEB_MENU_EVIDENCE', sources=sources, captureInputs=hashes, portions=portions,
                restaurantsSha256=digest(root/'data/restaurants.txt'), **selection,
                simulatedTableHashes=table_hashes(unknown), proposedTableHashes=table_hashes(proposed),
                extractedTextDefinition='Canonical UTF-8 JSON of retained factual item rows, including section and page.')


def checked_manifest(root, stage):
    path = stage/MANIFEST
    raw = path.read_bytes()
    manifest = json.loads(raw)
    for source in manifest['sources']:
        verify_source(source)
    selection_file = stage/SELECTION
    if manifest.get('method') in COLLECTIVE_METHODS:
        require(not selection_file.exists(), 'Collective review cannot contain a Vishal selection')
        expected = collective_manifest(root, refine_vcr=manifest['method'] == VCR_REFINED_METHOD)
    elif selection_file.exists():
        require(selection_file.resolve().parent == stage.resolve(),'Unsafe Vishal selection file')
        selection = json.loads(selection_file.read_bytes())
        expected = manifest_body(root,vishal_exclusions=selection)
    else:
        expected = manifest_body(root)
    require(raw == json_bytes(expected), 'Web evidence or capture inputs changed')
    simulated = (collective_tables(manifest, 'WEB_EVIDENCE_SIMULATION')
                 if manifest.get('method') in COLLECTIVE_METHODS else
                 output_rows(manifest['sources'], 'WEB_EVIDENCE_SIMULATION', manifest['portions']))
    for name, expected in simulated.items():
        path = stage/name
        require(path.resolve().parent == stage.resolve() and path.read_bytes() == expected,
                f'Staged table no longer matches extracted evidence: {name}')
    return manifest


def receipt_body(manifest, reviewer, accept_undated):
    require(reviewer.strip() and not any(ord(c) < 32 for c in reviewer), 'Type a reviewer name')
    require(accept_undated is True or not any(source['evidenceDate'] == 'UNDATED' for source in manifest['sources']),
            'UNDATED stays OWNER_REVIEW_REQUIRED without explicit owner acceptance')
    return dict(method=METHOD, ownerDecision='APPROVED', reviewer=reviewer.strip(),
                token=token_for(manifest), manifestSha256=hashlib.sha256(json_bytes(manifest)).hexdigest(),
                acceptedUndated=accept_undated is True, acceptedPortionProposals=manifest['portions']['accepted'],
                attestation=('Owner reviewed the official outlet dine-in evidence and accepted the undated prices. '
                             'Unstated serving sizes and charges remain unconfirmed.'
                             if manifest.get('method') in COLLECTIVE_METHODS else ATTESTATION))


def review_web_prices(root, stage, reviewer, token, accept_undated):
    manifest = checked_manifest(root, stage)
    require(token == token_for(manifest), 'Wrong web evidence review token')
    receipt = receipt_body(manifest, reviewer, accept_undated)
    path = stage/RECEIPT
    with path.open('xb') as out:
        out.write(json_bytes(receipt))
    return path


def web_price_inputs(root, stage):
    manifest = checked_manifest(root, stage)
    receipt = stage/RECEIPT
    reviewer, approval = 'WEB_EVIDENCE_SIMULATION', None
    if receipt.exists():
        raw = receipt.read_bytes()
        approved = json.loads(raw)
        require(raw == json_bytes(receipt_body(manifest, approved['reviewer'], approved['acceptedUndated'])),
                'Web price approval is no longer bound to this evidence')
        reviewer, approval = approved['reviewer'], hashlib.sha256(raw).hexdigest()
    tables = (collective_tables(manifest, reviewer) if manifest.get('method') in COLLECTIVE_METHODS else
              output_rows(manifest['sources'], reviewer, manifest['portions'], apply_proposals=approval is not None))
    return tables, digest(stage/MANIFEST), approval
