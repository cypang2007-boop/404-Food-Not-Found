"""Parse and validate draft portion proposals without assigning any portion fields."""
import re

FIELDS = ('itemId,dishName,priceRM,variantLabel,section,evidenceQuote,evidencePage,'
          'evidenceRegion,tier,status,checkNote,uncertainty').split(',')
NOTE = re.compile(r'PROPOSE CONVENTIONAL_SINGLE_SERVE \| tier=(?P<tier>[AB]) \| evidence="(?P<evidenceQuote>[^"\r\n]+)"'
                  r' \| scope=(?P<section>[^|\r\n]+) \| page=(?P<evidencePage>[^|/\\:\r\n]+)'
                  r' \| region=(?P<evidenceRegion>[^|\r\n]+) \| uncertainty=(?P<uncertainty>[^|\r\n]+)')
UNSUITABLE = re.compile(r'\b(?:children|childrens|children[’\']s|kids?|junior|sets?|combos?|buckets?|whole|'
                        r'sharing|platters?|steamboat|family|for\s+(?:[2-9]|\d{2,}))\b', re.I)
DISQUALIFY = {'PER_WEIGHT', 'PROMO_OR_CONDITIONAL', 'SHARING', 'SUSPICIOUS_PRICE', 'MARKET_PRICE', 'PRICE_CONFLICT'}


def parse_note(value):
    match = NOTE.fullmatch(value)
    if not match or any(not cell.strip() for cell in match.groupdict().values()):
        raise ValueError('PORTION_PROPOSED requires the structured tier, exact quote, scope, page, region and uncertainty')
    return {key: cell.strip() for key, cell in match.groupdict().items()}


def project_portions(rows, manifest):
    """Return copies for an approved export or a verification-free dry run."""
    accepted = set(manifest.get('portions', {}).get('accepted', ()))
    return [dict(row, portionClass='STANDARD_SINGLE', portionEvidence='CONVENTIONAL_SINGLE_SERVE')
            if row['itemId'] in accepted else dict(row) for row in rows]
