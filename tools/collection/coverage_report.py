"""Measure current coverage and unpromoted staging separately, without writing under data/."""
import argparse
from pathlib import Path

from automation_common import ROOT, WORK, restaurants, rows, save


def coverage(root, work, baseline):
    data = root/'data'
    fields = restaurants(data/'restaurants.txt')
    tables = {name:rows(data/(name+'.txt'),'|') for name in ('restaurant_contacts','price_items','menu_assets','storefront_photos')}
    published = {name:{row['restaurantId'] for row in table} for name,table in tables.items()}
    items = tables['price_items']
    minima = {}
    for row in items:
        if (row['mealType']=='MAIN' and row['portionClass']=='STANDARD_SINGLE'
                and row['portionEvidence'] in {'LABELLED_ON_MENU','STAFF_CONFIRMED','SEEN_IN_PHOTO','CONVENTIONAL_SINGLE_SERVE'}
                and row['isPromo'].lower() not in {'true','y'} and row['servesPeople'] in {'','1'}):
            rid, price = row['restaurantId'], int(row['priceSen'])
            minima[rid] = min(price,minima.get(rid,price))
    measures = {'restaurants total':len(fields),**{field:sum(bool(r[field]) for r in fields.values())
                for field in ('address','openingHoursRaw','website')},
                'any price range (minPriceRM, any source)':sum(bool(r['minPriceRM']) for r in fields.values()),
                'phone (restaurant_contacts, OSM)':len({r['restaurantId'] for r in tables['restaurant_contacts']
                                                        if r['contactType']=='PHONE' and r['sourceType']=='OSM'}),
                'phone outlets (all sources)':len({r['restaurantId'] for r in tables['restaurant_contacts'] if r['contactType']=='PHONE'}),
                'item-level prices (price_items): restaurants':len(published['price_items']),
                'item-level price rows':len(items),
                'menu_assets rows':len(tables['menu_assets']),'storefront_photos rows':len(tables['storefront_photos']),
                'budget-usable restaurants':len(minima), 'budget-usable listed minimum <RM15':sum(p<1500 for p in minima.values()),
                'budget-usable listed minimum RM15–25':sum(1500<=p<=2500 for p in minima.values())}
    stages = work/'v1_staging'
    proposals = [r for f in stages.glob('batch*/field_supplements.csv') for r in rows(f)]
    staged = {(r['restaurantId'],r['field']) for r in proposals if r['qc']=='PASS'
              and (r['restaurantId'] not in published['restaurant_contacts'] if r['field']=='phone'
                   else not fields[r['restaurantId']][r['field']])}
    for name in ('address','openingHoursRaw','website','phone'):
        measures[f'staged-not-promoted {name}'] = sum(field==name for _,field in staged)
    for name,csv_name in (('menu names only','menu_names_only.csv'),('reference prices','menu_extraction.csv')):
        measures[f'staged-not-promoted {name}'] = len({(r['sourceUrl'],r['itemName'],r.get('priceRM',''))
             for f in stages.glob(f'batch*/{csv_name}') for r in rows(f) if r.get('disposition','REFERENCE_ONLY')=='REFERENCE_ONLY'})
    for name in ('price_items','menu_assets','storefront_photos'):
        id_field = {'price_items':'itemId','menu_assets':'assetId','storefront_photos':'photoId'}[name]
        existing = {r[id_field] for r in tables[name]}
        measures[f'staged-not-promoted {name}'] = len({r[id_field] for f in stages.glob(f'batch*/{name}.txt')
                                                       for r in rows(f,'|') if r[id_field] not in existing})
    previous = {row['field']:int(row['count']) for row in rows(baseline)}
    return [dict(field=field,current=count,baseline=previous.get(field,''),delta=count-previous[field] if field in previous else '')
            for field,count in measures.items()]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--baseline', type=Path, default=WORK/'wave1/v1_inputs/V1_BASELINE_coverage_2026-12-03.csv')
    args = parser.parse_args()
    work = WORK/'wave1'
    save(work/'V1_coverage_report.csv',['field','current','baseline','delta'],coverage(ROOT,work,args.baseline))


if __name__=='__main__':
    main()
