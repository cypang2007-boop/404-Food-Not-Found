"""Write ordered search queries without making network requests."""
import argparse
from automation_common import WORK, completed, restaurants, rows, save, select, selection_args

FIELDS = ('restaurantId,taskType,menuRef,tier,name,locality,query,status').split(',')


def plan(args, work=WORK):
    records = restaurants(args.restaurants)
    tasks = select(args, records)
    # An explicit branch sample can stand in for its out-of-sample brand representative.
    refs = {ref for _, kind, ref, *_ in tasks if kind == 'BRAND_MENU'}
    output = []
    recorded = {(row['restaurantId'], row['query']) for row in rows(work / 'search_hints_checked.csv')}
    logged = {row['restaurantId'] for row in rows(work / 'source_log.csv')
              if row['automationStatus'] == 'AUTO_OK'}
    for row, kind, ref, level, _, area in tasks:
        rid, name, brand = row['restaurantId'], row['name'], row['brand']
        if args.skip_with_website and row['website']:
            continue
        address = row['address'].split(',')
        locality = next((part.strip() for part in reversed(address)
                         if part.strip() and not part.strip().isdigit()), area)
        entries = [(kind, name, [f'{name} {locality} official website menu'.replace('  ', ' '),
                                 f'{name} official menu pdf'])]
        brand_queries = [f'{brand} Malaysia official menu', f'{brand} Malaysia store locator']
        if kind == 'BRAND_MENU':
            entries = [(kind, brand, brand_queries)]
        if kind == 'BRANCH_VERIFY' and ref and brand and ref not in refs and args.ids:
            entries.insert(0, ('BRAND_MENU', brand, brand_queries))
            refs.add(ref)
        for role, label, queries in entries:
            if role != 'BRAND_MENU' and (rid in logged or completed(work, rid)):
                continue
            if role == 'BRAND_MENU' and completed(work, rid, ref):
                continue
            for query in queries:
                if (rid, query) in recorded:
                    continue
                status = ('WAITING_FOR_BRAND_CAPTURE' if role == 'BRANCH_VERIFY'
                          and not completed(work, rid, ref) else 'READY')
                output.append(dict(zip(FIELDS, [rid, role, ref, level, label, locality, query, status])))
    output.sort(key=lambda row: {'BRAND_MENU': 0, 'OUTLET': 1, 'BRANCH_VERIFY': 2}[row['taskType']])
    if args.limit is not None:
        allowed = set(list(dict.fromkeys(row['restaurantId'] for row in output))[:args.limit])
        output = [row for row in output if row['restaurantId'] in allowed]
    save(work / 'search_tasks.csv', FIELDS, output)
    return output


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    selection_args(parser)
    parser.add_argument('--skip-with-website', action='store_true')
    print(f'{len(plan(parser.parse_args()))} search queries')
