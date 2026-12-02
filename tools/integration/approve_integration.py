"""Record human approval for the validated integration staging bundle."""
import argparse

import apply_price_overlay as price
from geo_common import ROOT, WORK, canonical, now
from validate_integration_bundle import DIFF, MANIFEST, REPORT, inspect_bundle, require, review_payload, safe_file, staging_path

ATTESTATION = ('reference prices are unverified estimates; walking access is not verified; '
               'this approval does not promote anything to data/')


def approve(reviewer, token, work=WORK, root=ROOT):
    require(bool(reviewer.strip()) and all(ord(char) >= 32 for char in reviewer), 'A typed reviewer is required')
    staging = staging_path(work)
    before = price.data_hashes(root)
    print('restaurants.txt SHA-256 before:', before.get('data/restaurants.txt'))
    try:
        require(len(before) == 55, 'Expected 55 protected data files')
        body, manifest, expected = review_payload(inspect_bundle(work, root))
        require(token == expected
                and safe_file(staging/MANIFEST).read_bytes() == canonical(dict(manifest, token=expected))
                and safe_file(staging/REPORT).read_bytes() == body
                and price.digest(safe_file(staging/DIFF)) == manifest['hashes'][DIFF],
                'Token mismatch or stale validation. Run the validator again.')
        require(price.data_hashes(root) == before, 'Protected data changed before approval')
        receipt = staging.parent/'integration_approval.json'
        payload = canonical(dict(method='OWNER_INTEGRATION_CONFIRMATION', reviewer=reviewer.strip(), token=token,
                                 approvedAtUtc=now(), **manifest, attestation=ATTESTATION))
        # Exclusive creation preserves a previous receipt even if approvals race.
        with receipt.open('xb') as target:
            target.write(payload)
        return receipt
    finally:
        after = price.data_hashes(root)
        print('restaurants.txt SHA-256 after:', after.get('data/restaurants.txt'))
        print(f'Data files before={len(before)} after={len(after)} unchanged={before == after}')
        require(before == after, 'Protected data changed')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__, epilog='AI agents may run approval only after the owner '
                                     'writes I CONFIRM INTEGRATION <token>.')
    parser.add_argument('--reviewer', required=True)
    parser.add_argument('--confirm', required=True)
    args = parser.parse_args()
    try:
        print(approve(args.reviewer, args.confirm))
    except (OSError, ValueError, KeyError) as error:
        parser.exit(1, str(error) + '\n')

