"""Supply retained Vishal facts to the shared web-price review, with explicit exclusions."""
from decimal import Decimal
import json
import re

from automation_common import rows
from batch_common import digest
from discover_sources import access_reason, load_approvals, path_scopes

ROOT_URL = 'https://www.vishalfood.com/'
MENU_URL = ROOT_URL + 'menu'
RID = 'R01696'
SELECTION = 'vishal_exclusions.json'
CONFIRMED_MAINS = {'Chappathi Meal', 'Vegetarian Meal (No Sharing)', 'Egg Briyani',
                   'Chicken Briyani', 'Mutton Briyani', 'Turkey Briyani'}


def observation_key(row):
    return '|'.join(row[field] for field in ('menuCategory','menuSubcategory','itemName'))


def select_fixed(rows, exclusions):
    """Resolve the owner-named exclusions, or include every fixed price for an empty list."""
    priced = [row for row in rows if row['priceRM']]
    if (len(rows)!=243 or len(priced)!=226 or not isinstance(exclusions,list) or len(exclusions) not in {0,6}
            or any(not isinstance(item,str) or not item.strip() for item in exclusions)):
        raise ValueError('Expected 226 fixed prices, 17 held observations, and an empty or six-row exclusion list')
    if len({observation_key(row) for row in rows})!=len(rows):
        raise ValueError('Repeated menu observation key')
    omitted = set()
    for selector in exclusions:
        matches = [row for row in priced if selector in (observation_key(row),row['itemName'])]
        if len(matches)!=1:
            raise ValueError(f'Exclusion needs one exact fixed-price row: {selector}')
        omitted.add(observation_key(matches[0]))
    if len(omitted)!=len(exclusions):
        raise ValueError('Exclusions must identify six distinct rows')
    return [row for row in priced if observation_key(row) not in omitted]


def vishal_capture_sources(root, exclusions):
    from web_price_evidence import PENDING, evidence_digest, require, verify_source
    wave = root/'collection_work/wave1'
    capture = wave/'v1_staging/r2/pkg6_resource_review'
    inputs = wave/'v1_inputs'
    audit_file = capture/'vishal_capture.audit.json'
    item_file = capture/'vishal_dine_in_observations.csv'
    host_file = inputs/'approved_hosts_pkg6_OWNER.csv'
    scope_file = inputs/'path_scope_pkg6_OWNER.csv'
    approvals, scopes = load_approvals([host_file]), path_scopes(scope_file)
    require(not access_reason(RID,ROOT_URL,approvals,scopes)
            and not access_reason(RID,MENU_URL,approvals,scopes), 'Vishal menu scope changed')
    audit = json.loads(audit_file.read_bytes())
    require(audit['status']=='RENDERED_AWAITING_DINE_IN_VALIDATION'
            and audit['restaurantId']==RID and audit['sourceUrl']==MENU_URL
            and audit['followAnchor']=='VIEW FULL MENU' and audit['renderMethod']=='BROWSER_RENDERED'
            and audit['robotsStatus'] in {'ALLOWED','NO_ROBOTS'}
            and [page['sourceUrl'] for page in audit['renderDiagnostics']]==[ROOT_URL,MENU_URL],
            'Vishal capture log does not prove the approved root-to-menu route')
    observations = rows(item_file)
    for row in observations:
        fixed = bool(row['priceRM'])
        require((row['restaurantId'],row['sourceUrl'],row['capturedAt'],row['contentSha256'],
                 row['renderMethod'],row['menuKind'],row['branchApplicability'],row['evidenceDate'],
                 row['currency'],row['budgetMatching'],row['disposition'])
                == (RID,MENU_URL,audit['capturedAt'],audit['contentSha256'],'BROWSER_RENDERED',
                    'DINE_IN','OUTLET_EVIDENCED','UNDATED','MYR','EXCLUDED_PENDING_REVIEW',
                    PENDING if fixed else 'HELD_NO_FIXED_PRICE')
                and 'Active Dine In control' in row['channelEvidence']
                and '22 Jalan Scott, Brickfields' in row['branchEvidence'], 'Vishal row does not match its capture and outlet evidence')
        require(re.fullmatch(r'RM\s*\d+(?:\.\d{1,2})?',row['listedValue']) if fixed
                else row['listedValue'] in {'—','Market Price'}, 'Vishal row price state is inconsistent')
        if fixed:
            require(Decimal(row['listedValue'].removeprefix('RM').strip())==Decimal(row['priceRM']),
                    'Vishal price does not match its listed value')
    included = select_fixed(observations,exclusions)
    facts = [dict(itemName=row['itemName'],priceRM=row['priceRM'],variant='',
                  section=' / '.join(filter(None,(row['menuCategory'],row['menuSubcategory']))),page='',
                  menuType=row['menuType'],portionClassObserved=row['portionClass'],portionText=row['portionText'],
                  portionReviewReason=row['portionReviewReason'],locator=row['locator']) for row in included]
    key=RID,'vishalfood.com'
    source = dict(restaurantId=RID,sourceUrl=MENU_URL,fetchedUtc=audit['capturedAt'],
                  contentSha256=audit['contentSha256'],extractedTextSha256=evidence_digest(facts),
                  evidenceDate='UNDATED',ownerDecision=PENDING,evidenceDateBasis='No menu publication date stated',
                  freshnessFlag='UNDATED',hostApproval=approvals[key],renderMethod='BROWSER_RENDERED',
                  pathScope=dict(restaurantId=RID,hostname=key[1],allowedPathPrefixes=list(scopes[key])),
                  charges=dict(taxMode='UNKNOWN',taxPct='',serviceChargeMode='UNKNOWN',serviceChargePct='',
                               chargeNote='Menu states tax is excluded. The applicable rate and service charges are unknown.'),
                  branchApplicability='OUTLET_EVIDENCED',branchEvidence='Official menu footer: 22 Jalan Scott, Brickfields',
                  hoursStatus='CONFLICT_UNRESOLVED',items=facts)
    verify_source(source)
    return [source], {path.relative_to(root).as_posix():digest(path) for path in (audit_file,item_file,host_file,scope_file)}


def vishal_portions(sources, item_rows):
    meal_types = {'BEVERAGE':'DRINK','TIFFIN_LIGHT_OR_SNACK':'SNACK','SIDE_OR_BASE':'SIDE'}
    facts = sources[0]['items']
    classifications, proposals, confirmed = {}, [], set()
    for item,fact in zip(item_rows,facts,strict=True):
        item_id, name = item['itemId'], fact['itemName']
        reason = fact['portionReviewReason']
        if name in CONFIRMED_MAINS:
            if name in confirmed or fact['portionClassObserved']!='PROPOSED_STANDARD_SINGLE' or fact['section']!='meals':
                raise ValueError(f'Owner-confirmed Vishal main does not match the capture: {name}')
            confirmed.add(name)
            classifications[item_id] = dict(mealType='MAIN',status='B',reason=reason)
            proposals.append(dict(itemId=item_id,tier='B',ownerConfirmed=True))
        else:
            # In particular, the observed Junior label is retained as evidence only.
            classifications[item_id] = dict(mealType=meal_types.get(fact['menuType'],'OTHER'),status='HOLD',reason=reason)
    if confirmed!=CONFIRMED_MAINS:
        raise ValueError('The bundle must include all six owner-confirmed Vishal mains')
    accepted = [row['itemId'] for row in proposals]
    return dict(classifications=classifications,proposals=proposals,accepted=accepted,excepted=[],tiers=['B'],
                decisions={item:'ACCEPT' if item in accepted else 'HOLD' for item in classifications},
                visualConfirmed=[],ownerConfirmedBeforeBatch=True)
