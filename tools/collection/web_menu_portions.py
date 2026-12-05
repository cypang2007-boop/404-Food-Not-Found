"""Outlet-specific judgments over the retained Wave 1 factual menu rows."""
from collections import Counter

from prepare_batch import ADDON, PROMO, WEIGHT, portion_review
from portion_proposals import UNSUITABLE

SIDES = {'Patate Fritte', 'Truffle Mash', 'Mixed Salad', 'Grilled Asparagus', 'Focaccia al Rosmarino'}


def classify(rid, fact):
    """Return meal type, disposition, and the reason a retained row qualifies or is held."""
    name, section = fact['itemName'], fact['section']
    if rid == 'R01871':
        if name in SIDES:
            return 'SIDE', 'HOLD', 'Side or bread; no main-meal evidence'
        if section == 'starters':
            return 'SNACK', 'HOLD', 'Starter; portion unspecified'
        if section == 'dessert':
            return 'DESSERT', 'HOLD', 'Dessert; portion unspecified'
        if section == 'primi':
            return 'MAIN', 'B', 'Named pasta or risotto in the first-course section; conventional serving only'
        if section in {'secondi', 'STEAK SECTION'} and name in {'Pollo Alla Milanese', 'Filetto Di Black Angus (200gm)'}:
            return 'MAIN', 'B', 'Named plated main or specified cut in the main-course section'
        if section in {'pizza', 'secondi'}:
            return 'MAIN', 'HOLD', 'Individual serving not established for this pizza or main'
    if rid == 'R00222':
        if section == 'For Sharing':
            return 'SNACK', 'SHARING', 'Explicit For Sharing section, even for rice or noodle dishes'
        if section == 'Traditional Snack':
            return 'SNACK', 'HOLD', 'Snack; piece count is not a single-meal portion'
        if section == 'Bread':
            return 'LIGHT', 'HOLD', 'Bread or light dish; no main-meal portion evidence'
        if section == 'Desserts':
            return 'DESSERT', 'HOLD', 'Dessert; portion unspecified'
        if section == 'Drinks':
            return 'DRINK', 'HOLD', 'Drink; Hot/Ping variants do not indicate serving size'
        if name == 'Mixed Grilled Platter':
            return 'MAIN', 'HOLD', 'Platter; number of diners not established'
        if name in {'Nasi Lemak', 'Nasi Kenduri', 'Grilled Lamb Shoulder'}:
            return 'MAIN', 'HOLD', 'Plain rice or ambiguous serving; no supporting plated-meal detail retained'
        if section in {'Nasi Lemak', 'Noodles', 'Rice', 'Western'}:
            return 'MAIN', 'B', 'Named rice, noodle or plated main outside the For Sharing section'
    raise ValueError(f'Unreviewed web menu category: {rid} / {section}')


def review_portions(sources, items):
    """Feed bound web rows into the existing Tier A/B review and audit every item."""
    facts = [(source, fact) for source in sources for fact in source['items']]
    counts = Counter((source['restaurantId'], fact['section'], fact['itemName'], fact['variant'])
                     for source, fact in facts)
    indexed, checks, quotes, flags, classifications = {}, {}, {}, [], {}
    for row, (source, fact) in zip(items, facts, strict=True):
        rid, item_id = row['restaurantId'], row['itemId']
        meal_type, disposition, reason = classify(rid, fact)
        wording = ' '.join((fact['itemName'], fact['variant'], fact['section']))
        if counts[rid, fact['section'], fact['itemName'], fact['variant']] != 1:
            raise ValueError(f'Duplicate or conflicting web price for {item_id}')
        if ADDON.search(wording) or WEIGHT.search(wording) or PROMO.search(wording):
            raise ValueError(f'Unsupported add-on, per-weight or promotional web price: {item_id}')
        classifications[item_id] = dict(mealType=meal_type, status=disposition, reason=reason)
        if disposition != 'B':
            continue
        if UNSUITABLE.search(wording):
            raise ValueError(f'Unsupported serving evidence for {item_id}')
        page = f"pdf-{fact['page']}" if fact['page'] else f"html-{fact['section']}"
        quote = fact['itemName']
        indexed[item_id] = dict(row, mealType=meal_type)
        quotes[item_id] = quote, fact['section'], page
        checks[item_id] = []
        flags.append(dict(flag='PORTION_PROPOSED', rowRef=item_id,
                          note=f'PROPOSE CONVENTIONAL_SINGLE_SERVE | tier=B | evidence="{quote}" '
                               f'| scope={fact["section"]} | page={page} | region=retained menu row '
                               '| uncertainty=Portion not stated on menu'))
    review = portion_review(flags, indexed, checks, {}, set(indexed), {}, {'B'}, set(), set(),
                            bound_menu_rows=quotes)
    if set(review['accepted']) != set(indexed):
        raise ValueError('Shared portion review refused a proposed web menu row')
    review['classifications'] = classifications
    return review
