"""Track Wave 1 field tasks and inspect only owner-reviewed official URLs."""
import argparse
import csv
from hashlib import sha256
import json
from pathlib import Path
import re
from urllib.parse import urlsplit, urlunsplit

from automation_common import ROOT, WORK, SOCIAL, blocked, domain, matches, norm, now, restaurants, rows, save
from discover_sources import access_reason, approval_host, load_approvals, path_scopes
from capture_menu import CaptureIssue, PageSession, menu_facts
from batch_common import SUPPLEMENT_FIELDS, supplement_body
from import_working_sheet import escape
from batch_common import json_bytes, replace_outputs


FIELDS = {'menu': 'needs_menu_prices', 'address': 'needs_address', 'phone': 'needs_phone',
          'hours': 'needs_hours', 'website': 'needs_website', 'photo': 'needs_storefront_photo'}
FINAL_REGISTRY = {'APPROVED', 'PROMOTED'}
TASK_ALIASES = {'menu_items': 'menu', 'contacts': 'phone', 'storefront_photo': 'photo'}
WIX = ('wix.com', 'wixsite.com', 'filesusr.com', 'wixstatic.com')
HOURS = re.compile(r'24/7|(?:Mo|Tu|We|Th|Fr|Sa|Su|PH|SH)[\w ,:;+./"-]*(?:\d\d:\d\d|\boff\b|\bclosed\b)[\w ,:;+./"-]*')


def canonical_url(url):
    if not domain(url):
        return ''
    parsed = urlsplit(url)
    if parsed.scheme.lower() not in {'http', 'https'} or not parsed.hostname or parsed.username or parsed.password:
        return ''
    port = parsed.port
    scheme = parsed.scheme.lower()
    host = parsed.hostname.lower()
    authority = host if port in (None, 443 if scheme == 'https' else 80) else f'{host}:{port}'
    return urlunsplit((scheme, authority, parsed.path or '/', parsed.query, ''))


def osm_qc(field, current, proposed, tags, *, exact_identity, version):
    """Hold ambiguous, stale or conflicting values instead of proposing a replacement."""
    if not proposed:
        return 'UNKNOWN', 'NO_VALUE'
    same = current.casefold().strip() == proposed.casefold().strip()
    action = 'SAME' if same else 'CONFLICT' if current.strip() else 'FILL_EMPTY'
    if (field == 'address' and current and norm(current) and norm(current) == norm(tags.get('addr:city', ''))
            and tags.get('addr:street') and not same):
        action = 'UPGRADE'
    if not version:
        return action, 'HELD_MISSING_OSM_VERSION'
    if not exact_identity:
        return action, 'HELD_OSM_NAME_CHANGED_OR_UNAVAILABLE'
    if action in {'SAME', 'CONFLICT'}:
        return action, 'NO_CHANGE' if same else 'HELD_CONFLICT'
    if field == 'website':
        host = domain(proposed)
        if not host or blocked(host) or matches(host, SOCIAL + WIX):
            return action, 'HELD_WEBSITE_POLICY'
    if field == 'openingHoursRaw' and not HOURS.fullmatch(proposed):
        return action, 'HELD_HOUR_FORMAT'
    if field == 'phone' and not normalized_phone(proposed):
        return action, 'HELD_PHONE_FORMAT_OR_VARIANTS'
    return action, 'PASS'


def normalized_phone(value):
    if not re.fullmatch(r'\+?[0-9 ().-]+', value):
        return ''
    compact = re.sub(r'[ ().-]', '', value)
    if compact.startswith('0'):
        compact = '+60' + compact[1:]
    # Malaysia's 011 mobile prefix has eight subscriber digits.
    return compact if re.fullmatch(r'\+60(?:11[0-9]{8}|(?!11)[1-9][0-9]{7,8})', compact) else ''


def select(worklist, limit):
    offered = sorted((r for r in worklist if r['restaurantId'] != 'R01148'),
                     key=lambda r: (float(r['distanceKm'] or 'inf'), r['restaurantId']))
    selected, seen, brands = [], set(), set()

    def group(label, count, eligible):
        for record in offered:
            rid = record['restaurantId']
            if count == 0 or len(selected) == limit:
                break
            if rid in seen or not eligible(record):
                continue
            selected.append(dict(record, path=label))
            seen.add(rid)
            count -= 1
            if label == 'CHAIN':
                brands.add(record['brand'].casefold())

    def site(record):
        host = domain(record['known_source_url'])
        return host and not (blocked(host) or matches(host, SOCIAL))

    group('CHAIN', 3, lambda r: r['brand'] and r['pipeline_order'].startswith('A_')
          and r['brand'].casefold() not in brands)
    group('INDEPENDENT_SITE_LEAD', 3, lambda r: not r['brand'] and site(r))
    group('NO_PRICE', 2, lambda r: r['pipeline_order'].startswith('B_'))
    group('LOW_CONFIDENCE', 1, lambda r: r['pipeline_order'].startswith('C_'))
    group('WEBSITE_OSM_ONLY', 1, lambda r: not r['brand'])
    return sorted(selected, key=lambda r: (float(r['distanceKm'] or 'inf'), r['restaurantId']))


HINT_ORDER = {'MENU_PDF':0,'MENU_PAGE':1,'INDEPENDENT_MENU':1,'STORE_LOCATOR':2,
              'OFFICIAL_SITE':3,'INDEPENDENT_SITE':3}
RETRY = {'HOST_APPROVAL_REQUIRED','NEEDS_HUMAN','NO_SOURCE_FOUND','NO_OFFICIAL_SOURCE','MISSING_URL'}
FINAL = {'CAPTURED','HUMAN_REJECTED','REJECTED','AUTOMATION_PROHIBITED','CHECKED'}
ITEM_FIELDS = ('restaurantId','sourceUrl','itemName','priceRM','category','menuKind','portionText',
               'charges','chargeStatus','staleness','disposition','evidenceDate','capturedAt','contentSha256')


def source_hints(rid, fallback, hints):
    items = sorted((r for r in hints if r['restaurantId']==rid and r['hintType'] in HINT_ORDER
                    and r['confidence'] in {'HIGH','MEDIUM'} and r['evidence']),key=lambda r:HINT_ORDER[r['hintType']])
    items.append(dict(url=fallback,hintType='OFFICIAL_SITE',confidence='LOW',evidence=''))
    distinct = {}
    for item in items:
        url = canonical_url(item['url'])
        if url and not (blocked(domain(url)) or matches(domain(url),SOCIAL+WIX)):
            distinct.setdefault(url,dict(item,url=url))
    return list(distinct.values())


def gate(selection, hints, approvals, scopes):
    plans, blocked_hosts = {}, set()
    for row in selection:
        rid = row['restaurantId']
        plans[rid] = []
        for entry in source_hints(rid,row['known_source_url'],hints):
            url = entry['url']
            reason = access_reason(rid,url,approvals,scopes)
            if reason:
                blocked_hosts.add((approval_host(domain(url)),reason))
            else:
                plans[rid].append(entry)
    if blocked_hosts:
        print('Excluded hosts and paths: '+', '.join(f'{host} ({reason})' for host,reason in sorted(blocked_hosts)))
    runnable = sum(bool(values) for values in plans.values())
    if not runnable or (len(selection)-runnable)*5 > len(selection)*4:
        raise ValueError(f'Batch refused: {runnable}/{len(selection)} outlets have approved URLs')
    return plans


def near_fact_text(outlet, hint, page):
    text = norm(' '.join(page.text))
    branch = re.search(r'locator outlet "([^"]+)"',hint.get('evidence',''),re.I)
    if branch and hint.get('confidence')=='HIGH':
        label = norm(branch[1])
        segments = re.split(rf'\b{re.escape(label)}\b', text)
        return [(s[:300], 'HIGH locator match: '+branch[1]) for s in segments[1:]]
    address = norm(outlet['address'])
    if len(address)>=16 and address in text and (not outlet['brand'] or hint['confidence']=='HIGH'):
        start = text.index(address)
        return [(text[max(0,start-80):start+len(address)+240], 'Existing street address matched on the source page')]
    return []


def fact_candidates(outlet, hint, capture, seeds, has_phone, source_class):
    blocks = near_fact_text(outlet,hint,capture['page'])
    if not blocks:
        return [], None
    facts = {}
    for row in seeds:
        field,value = row['field'],row['proposedValue']
        if (row['restaurantId']!=outlet['restaurantId'] or canonical_url(row['sourceUrl'])!=hint['url']
                or row['qc']!='PASS' or row['action']!='FILL_EMPTY' or outlet.get(field,'') or (field=='phone' and has_phone)):
            continue
        if field=='phone':
            number = normalized_phone(value)
            # Check a complete tagged number on the named branch, not digits across adjacent fields.
            variants = {number, '0'+number[3:]} if number else set()
            found = any(re.sub(r'\D','',candidate) in {re.sub(r'\D','',v) for v in variants}
                        for block,_ in blocks for candidate in re.findall(r'\b0(?:[ -]?\d){8,10}\b|\b60(?:[ -]?\d){8,10}\b',block))
        elif field=='address':
            found = bool(re.search(r'\b(jalan|lorong|persiaran|lebuh|street|road)\b',value,re.I)
                         and re.search(r'\b\d{5}\b',value) and any(norm(value) in b for b,_ in blocks))
        elif field=='openingHoursRaw':
            found = bool(re.search(r'\d{1,2}[.:]\d{2}',value) and any(norm(value) in b for b,_ in blocks))
        elif field=='website':
            found = canonical_url(value)==hint['url']
        else:
            found = False
        if found:
            facts[field] = value
    if not facts:
        return [], None
    evidence = {k:v for k,v in capture.items() if k!='page'}
    evidence.update(restaurantId=outlet['restaurantId'], matchConfidence='HIGH',branchEvidence=blocks[0][1],facts=facts)
    payload = json_bytes(evidence)
    signature = sha256(payload).hexdigest()
    picked = [dict(restaurantId=outlet['restaurantId'],field=field,currentValue='',proposedValue=value,
                   sourceUrl=hint['url'],sourceType='INDEPENDENT_WEBSITE' if source_class=='INDEPENDENT' else 'OFFICIAL_SITE',
                   evidenceSnippet=blocks[0][1],capturedAt=capture['capturedAt'],action='FILL_EMPTY',qc='PASS',
                   sourceRef='sha256:'+signature) for field,value in facts.items()]
    return picked, (f'fact_snapshot_{signature}.json',payload)


def stage_facts(stage, facts, evidence, approved, scope, source):
    if (stage/'supplement_approval.json').exists():
        raise ValueError('Approved staging must be preserved')
    stage.mkdir(parents=True,exist_ok=True)
    review_rows = [row for file in approved for row in rows(file)]
    fields = list(dict.fromkeys(k for row in review_rows for k in row))
    save(stage/'approved_hosts.csv',fields,review_rows)
    if scope:
        replace_outputs(stage,{'path_scope.csv':scope.read_bytes()})
    replace_outputs(stage,evidence)
    save(stage/'field_supplements.csv',SUPPLEMENT_FIELDS,facts)
    contacts = ['#schema=restaurant_contacts.v1|source=reviewed source facts',
                'contactId|restaurantId|contactType|valueRaw|valueNormalized|scope|sourceType|sourceRef|checkedAt|checkedBy']
    for row in facts:
        if row['field']=='phone':
            rid,raw = row['restaurantId'],row['proposedValue']
            phone = normalized_phone(raw)
            contacts.append('|'.join(map(escape,(f'{rid}-WEB-{sha256(phone.encode()).hexdigest()[:12]}',rid,'PHONE',raw,
                            phone,'BRANCH',row['sourceType'],row['sourceRef'],row['capturedAt'][:10],''))))
    replace_outputs(stage,{'restaurant_contacts.txt':('\n'.join(contacts)+'\n').encode()})
    supplement_body(stage,source)


def run(work, source, approved, *, batch, limit, resume, dry_run, fetch=None, only=(), scope=None,
        facts_path=None, review_items=None, reprocess_blocked=True, hints_path=None, session=None):
    work, source = Path(work).resolve(), Path(source).resolve()
    if any(part.casefold() in {'data','raw'} for part in work.parts):
        raise ValueError('Wave output must be outside data/ and raw/')
    approvals, scopes = load_approvals(approved), path_scopes(scope)
    worklist = {r['restaurantId']:r for r in rows(work/'wave1_worklist.csv')}
    registered = {r['restaurantId'] for r in rows(work/'done_registry.csv')
                  if r['task'] in {'contacts','phone'} and (r['status'] in FINAL_REGISTRY or r['approvedAt'] or r['promotedAt'])}
    known_phones = registered|{r['restaurantId'] for r in rows(source.parent/'restaurant_contacts.txt','|')}
    state_path = work/'run_state.json'
    state = json.loads(state_path.read_bytes()) if state_path.is_file() else {'steps':{}}
    batches = state.setdefault('v1Batches',{})
    progress = batches.get(str(batch),{})
    if progress and not resume:
        raise ValueError('Batch already has outcomes; use --resume')
    if only and (len(only)!=len(set(only)) or set(only)-worklist.keys()):
        raise ValueError('--only requires distinct restaurant IDs from the worklist')
    hints = rows(hints_path or work/'search_hints_checked.csv')
    selection = [worklist[rid] for rid in only] if only else list(worklist.values())[:limit]
    final_outlets = {r['restaurantId'] for r in rows(work/'done_registry.csv') if r['status'] in FINAL and r['task']=='outlet'}
    selection = [r for r in selection if r['restaurantId'] not in final_outlets]
    previous = {rid:value for run_state in batches.values() for rid,value in run_state.items()}
    selection = [r for r in selection if (previous.get(r['restaurantId'],{}).get('state','') not in FINAL
                 and (reprocess_blocked or previous.get(r['restaurantId'],{}).get('state','') not in RETRY))]
    plans = gate(selection,hints,approvals,scopes)
    if dry_run:
        return [dict(restaurantId=rid,urls=len(values),state='APPROVED_URL' if values else 'NO_SOURCE_FOUND') for rid,values in plans.items()]
    outlet_records, seeds = restaurants(source), rows(facts_path)
    researched = rows(review_items)
    session = session or PageSession(approvals,scopes,fetch)
    if session.approvals!=approvals or session.scopes!=scopes:
        raise ValueError('Cached session approval and scope differ from this batch')
    stage = work/'v1_staging'/f'batch{batch}'
    log_path = stage/'source_outcomes.csv'
    output = rows(log_path)
    facts = rows(stage/'field_supplements.csv')
    carried = {(r['restaurantId'],r['field']) for r in facts}
    evidence, items, names = {}, rows(stage/'menu_extraction.csv'), rows(stage/'menu_names_only.csv')
    history = rows(stage/'source_history.csv')
    error = None
    for rid, entries in plans.items():
        last = previous.get(rid,{})
        saved_sources = dict(last.get('sources',{}))
        fields = set(last.get('fields',[]))
        state_code = 'NO_SOURCE_FOUND' if not entries else 'NEEDS_HUMAN'
        for entry in entries:
            url = entry['url']
            prior_url = saved_sources.get(url,{})
            if prior_url.get('state') in FINAL or (prior_url and not reprocess_blocked):
                continue
            approval = approvals[rid,approval_host(domain(url))]
            kind = approval['sourceClass']
            before_fields = set(fields)
            try:
                cap = session.read(rid,url)
                got, blob = fact_candidates(outlet_records[rid],entry,cap,seeds,rid in known_phones,kind)
                if blob:
                    evidence[blob[0]] = blob[1]
                for row in got:
                    key = (rid,row['field'])
                    if key not in carried:
                        facts.append(row)
                        carried.add(key)
                        fields.add(row['field'])
                meta = dict(cap,menuKind='DELIVERY' if approval_host(domain(url))=='pizzahut.com.my' else 'UNKNOWN')
                for item in menu_facts(cap['page'],meta):
                    if not any((r['sourceUrl'],r['itemName'],r['priceRM'])==(url,item['itemName'],item['priceRM']) for r in items):
                        items.append(dict(item,restaurantId=rid,sourceUrl=url,evidenceDate='',
                                          capturedAt=cap['capturedAt'],contentSha256=cap['contentSha256']))
                        fields.add('menuReference')
                page_text = norm(' '.join(cap['page'].text+cap['page'].alt))
                for row in researched:
                    name = row['itemName']
                    if (row['restaurantId']==rid and canonical_url(row['sourceUrl'])==url and len(norm(name))>=4
                            and re.search(rf'\b{re.escape(norm(name))}\b',page_text)
                            and not any((n['restaurantId'],n['itemName'])==(rid,name) for n in names)):
                        names.append(dict(restaurantId=rid,itemName=name,section=row['section'],menuKind='UNKNOWN',
                                          sourceUrl=url,capturedAt=cap['capturedAt'],contentSha256=cap['contentSha256']))
                        fields.add('menuNamesOnly')
                extracted = fields-before_fields
                reason = 'EXTRACTED' if extracted else 'NO_VALIDATED_NEW_FIELDS'
                output.append(dict(restaurantId=rid,sourceUrl=url,sourceClass=kind,robots='ALLOWED',terms='OWNER_REVIEWED',
                                   fields=';'.join(sorted(extracted)),reason=reason))
                saved_sources[url] = dict(state='CAPTURED',fields=sorted(extracted))
            except CaptureIssue as exc:
                log = dict(restaurantId=rid,sourceUrl=url,sourceClass=kind,robots=exc.code,terms='OWNER_REVIEWED',fields='',reason=exc.code)
                output.append(log)
                saved_sources[url] = dict(state=exc.code,fields=[])
                if exc.code!='FILE_REQUIRES_PERMISSION':
                    error, state_code = exc, exc.code
                    break
        previous_record = progress.get(rid)
        if previous_record:
            history.append(dict(restaurantId=rid,state=previous_record['state'],utc=now()))
        if saved_sources and all(row['state'] in FINAL for row in saved_sources.values()):
            state_code = 'CAPTURED'
        progress[rid] = dict(state=state_code,fields=sorted(fields),sources=saved_sources)
        batches[str(batch)] = progress
        if output:
            save(log_path,list(output[0]),output)
        if facts:
            stage_facts(stage,facts,evidence,approved,scope,source)
        save(stage/'menu_extraction.csv',ITEM_FIELDS,items)
        save(stage/'menu_names_only.csv',['restaurantId','itemName','section','menuKind','sourceUrl','capturedAt','contentSha256'],names)
        if history:
            save(stage/'source_history.csv',['restaurantId','state','utc'],history)
        replace_outputs(work,{'run_state.json':json_bytes(state)})
        if error:
            raise error
    return output


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--batch', type=int, required=True)
    parser.add_argument('--limit', type=int, default=50)
    parser.add_argument('--resume', action='store_true')
    parser.add_argument('--dry-run', action='store_true')
    parser.add_argument('--only', nargs='+', default=[])
    parser.add_argument('--reprocess-blocked',action=argparse.BooleanOptionalAction,default=True)
    parser.add_argument('--approved-hosts', type=Path, action='append', default=[])
    parser.add_argument('--path-scope', type=Path)
    parser.add_argument('--facts', type=Path)
    parser.add_argument('--menu-names', type=Path)
    parser.add_argument('--hints', type=Path)
    args = parser.parse_args()
    if args.batch < 1 or not 1<=args.limit<=50 or len(args.only)>50:
        parser.error('Choose a positive batch and 1–50 outlets')
    try:
        for row in run(WORK/'wave1',ROOT/'data/restaurants.txt',args.approved_hosts,batch=args.batch,
                       limit=args.limit,resume=args.resume,dry_run=args.dry_run,only=args.only,
                       scope=args.path_scope,facts_path=args.facts,review_items=args.menu_names,
                       reprocess_blocked=args.reprocess_blocked,hints_path=args.hints):
            print(row)
    except (ValueError,OSError,csv.Error) as exc:
        parser.exit(1,f'Wave 1 stopped: {exc}\n')


if __name__ == '__main__':
    main()
