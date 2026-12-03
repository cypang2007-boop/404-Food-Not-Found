"""Draft chain groups and preserve separately recorded branch evidence."""
import argparse
from collections import defaultdict
from automation_common import (WORK, distance, header, norm, restaurants, rows,
                               save, select, selection_args)

ALIASES = {'mixue', 'mixue ice cream tea', 'mixue ice cream and tea'}
EVIDENCE = ('identityEvidence', 'menuApplicabilityEvidence', 'priceUniformityEvidence',
            'chargesEvidence')


def level(row):
    if not row['identityEvidence'] or not row['menuApplicabilityEvidence']:
        return 'IDENTITY_ONLY'
    if row['priceUniformityEvidence']:
        return 'MENU_AND_PRICES_UNIFORM'
    return 'MENU_APPLIES'


def group(args, work=WORK):
    records = restaurants(args.restaurants)
    priority = rows(args.priority)
    tasks = select(args, records)
    ids = list(dict.fromkeys(row['restaurantId'] for row, *_ in tasks))
    if args.limit is not None:
        ids = ids[:args.limit]
    names = defaultdict(list)
    for row in records.values():
        names[norm(row['name'])].append(row)
    old = {(r['menuRef'], r['restaurantId']): r for r in rows(work / 'branch_draft.csv')}
    refs = {norm(row['brand']): row['sharedMenuRef'] for row in priority
            if row['taskType'] == 'BRAND_MENU' and row['sharedMenuRef']}
    buckets = defaultdict(list)
    duplicates = []
    for rid in ids:
        row = records[rid]
        brand, name = norm(row['brand']), norm(row['name'])
        nearby = sorted(other['restaurantId'] for other in names[name]
                        if other['restaurantId'] != rid and distance(row, other) <= .06)
        if nearby:
            duplicates.append(dict(restaurantId=rid, possibleDuplicateIds=';'.join(nearby),
                                   flag='DUPLICATE_SUSPECT'))
        if brand:
            kind = 'ALIAS_UNVERIFIED' if brand in ALIASES else 'BRAND_TAGGED'
            buckets[kind, row['brand']].append((row, nearby))
        elif len(names[name]) > 1:
            buckets['CHAIN_CANDIDATE_UNVERIFIED', row['name']].append((row, nearby))
    groups, drafts = [], []
    for (kind, key), members in buckets.items():
        eligible = [row for row, nearby in members if not nearby]
        representative = (eligible or [members[0][0]])[0]['restaurantId']
        ref = refs.get(norm(key)) if kind == 'BRAND_TAGGED' else None
        ref = ref or ('draft:' + kind + ':' + norm(key))
        note = ('Separate branch evidence required' if kind == 'BRAND_TAGGED'
                else 'Review only. Excluded from automatic expansion.')
        if any(nearby for _, nearby in members):
            note += ' Duplicate suspects excluded from branchCount.'
        groups.append(dict(zip(header('brand_groups'), [ref, key, kind, representative,
                                                       len(eligible) if kind == 'BRAND_TAGGED' else 0, note])))
        for outlet, nearby in members:
            draft = {field: outlet[field] for field in ('restaurantId', 'address', 'lat', 'lon')}
            draft.update(menuRef=ref, status='UNVERIFIED',
                         flag='DUPLICATE_SUSPECT' if nearby else ('NONE' if outlet['address'] else 'ADDRESS_BLANK'))
            previous = old.get((ref, outlet['restaurantId']), {})
            draft.update({field: previous.get(field, '') for field in EVIDENCE})
            draft['applicabilityLevel'] = (level(draft) if kind == 'BRAND_TAGGED' and not nearby
                                           else 'IDENTITY_ONLY')
            drafts.append(draft)
    # Preserve reviewed drafts from other batches.
    keys = {(row['menuRef'], row['restaurantId']) for row in drafts}
    drafts.extend(row for key, row in old.items() if key not in keys and key[1] not in ids)
    group_keys = {row['menuRef'] for row in groups}
    retained = {row['menuRef'] for row in drafts}
    groups.extend(row for row in rows(work / 'brand_groups.csv')
                  if row['menuRef'] in retained - group_keys)
    previous_duplicates = [row for row in rows(work / 'duplicate_suspects.csv')
                           if row['restaurantId'] not in ids]
    save(work / 'brand_groups.csv', header('brand_groups'), groups)
    save(work / 'branch_draft.csv', header('branch_draft'), drafts)
    save(work / 'duplicate_suspects.csv', ['restaurantId', 'possibleDuplicateIds', 'flag'],
         duplicates + previous_duplicates)
    return groups, drafts


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    selection_args(parser)
    groups, drafts = group(parser.parse_args())
    print(f'{len(groups)} groups and {len(drafts)} branch drafts')
