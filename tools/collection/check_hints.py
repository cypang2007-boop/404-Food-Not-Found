"""Validate search hints and preserve previously checked rows."""
import argparse
from pathlib import Path
from automation_common import ROOT, WORK, SOCIAL, blocked, domain, header, matches, restaurants, rows, save

KINDS = {'OFFICIAL_SITE', 'MENU_PAGE', 'MENU_PDF', 'STORE_LOCATOR', 'SOCIAL', 'INDEPENDENT_SITE', 'INDEPENDENT_MENU'}
CONFIDENCE = {'LOW':0, 'MEDIUM':1, 'HIGH':2}


def check(input_path, records, work=WORK):
    fields = header('search_hints')
    output = rows(work / 'search_hints_checked.csv')
    keys = {(row['restaurantId'], row['url']):index for index,row in enumerate(output)}
    history = rows(work/'search_hints_history.csv')
    replaced = skipped = 0
    rejected = []
    for line, row in enumerate(rows(input_path), 2):
        reason = ''
        if set(row) != set(fields) or None in row.values():
            reason = 'invalid columns'
        else:
            row = {key: value.strip() for key, value in row.items()}
            host = domain(row['url'])
            if row['restaurantId'] not in records:
                reason = 'unknown restaurantId'
            elif not host or blocked(host):
                reason = 'invalid or blocked URL domain'
            elif row['hintType'] not in KINDS or row['confidence'] not in {'HIGH', 'MEDIUM', 'LOW'}:
                reason = 'invalid hintType or confidence'
            elif row['confidence'] in {'HIGH','MEDIUM'} and not row['evidence']:
                reason = f'{row["confidence"]} confidence requires evidence'
            else:
                if matches(host, SOCIAL):
                    row['hintType'] = 'SOCIAL'
                elif row['hintType'] == 'SOCIAL':
                    reason = 'SOCIAL requires a recognised social domain'
                if not row['searchedAt'] or not row['query']:
                    reason = 'searchedAt and query are required'
        if reason:
            rejected.append(dict(row=line, restaurantId=row.get('restaurantId', ''),
                                 url=row.get('url', ''), reason=reason))
            continue
        key = (row['restaurantId'], row['url'])
        if key not in keys:
            keys[key] = len(output)
            output.append(row)
        else:
            index = keys[key]
            previous = output[index]
            if (row['searchedAt'] >= previous['searchedAt'] and row['evidence']
                    and CONFIDENCE[row['confidence']] > CONFIDENCE[previous['confidence']]):
                history.append(dict(previous, replacedAt=row['searchedAt'], replacementEvidence=row['evidence']))
                output[index] = row
                replaced += 1
            else:
                skipped += 1
    save(work / 'search_hints_checked.csv', fields, output)
    save(work / 'search_hints_rejected.csv', ['row', 'restaurantId', 'url', 'reason'], rejected)
    if history:
        save(work/'search_hints_history.csv', [*fields,'replacedAt','replacementEvidence'], history)
    print(f'Hint updates: {replaced} replaced; {skipped} skipped; {len(rejected)} rejected.')
    return output, rejected


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('hints', type=Path, nargs='?', default=WORK / 'search_hints.csv')
    parser.add_argument('--restaurants', type=Path, default=ROOT / 'data/restaurants.txt')
    args = parser.parse_args()
    valid, rejected = check(args.hints, restaurants(args.restaurants))
    print(f'Checked hints: {len(valid)}. Rejected: {len(rejected)}.')
