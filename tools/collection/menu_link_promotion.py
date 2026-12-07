"""Hash-bound menu-integration promotion. Never stages, commits, pushes or writes frontend."""
import argparse
from datetime import datetime, timezone
from hashlib import sha256
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
from automation_common import ROOT, rows, restaurants
from batch_common import digest
from promote_staging import snapshot, smoke_wave

TARGETS = {'data/menu_assets.txt': 'menu_assets_PROPOSED_COMBINED.txt',
           'data/restaurants.txt': 'restaurants_WEBSITE_FILL_EMPTY_PROPOSED.txt'}
STAGE = 'collection_work/owner_review/promotion_package/revalidated'
REVIEW = '18856e8b8f80'


def require(ok, message):
    if not ok:
        raise ValueError(message)


def canonical(value):
    return json.dumps(value, sort_keys=True, separators=(',', ':')).encode()


def write_json(path, value):
    atomic(path, json.dumps(value, indent=2).encode() + b'\n')


def atomic(path, blob):
    require(not path.is_symlink(), 'Symlink target rejected')
    fd, name = tempfile.mkstemp(prefix=path.name + '.', dir=path.parent)
    try:
        with os.fdopen(fd, 'wb') as handle:
            handle.write(blob)
            handle.flush()
            os.fsync(handle.fileno())
        os.replace(name, path)
    finally:
        if os.path.exists(name):
            os.unlink(name)


def git(root, *args):
    return subprocess.check_output(['git', '--no-optional-locks', '-C', str(root),
        '--work-tree=' + str(root), *args], encoding='utf-8').strip()


def branch_guard(root):
    require(git(root, 'branch', '--show-current') == 'menu-integration', 'Expected menu-integration branch')


def load_review(root, stage):
    require(stage.resolve() == (root / STAGE).resolve(), 'Unexpected staging directory')
    require(not stage.is_symlink(), 'Redirected staging directory')
    m = json.loads((stage / 'REVIEW_MANIFEST.json').read_bytes())
    body = {k: v for k, v in m.items() if k != 'reviewToken'}
    require(m['reviewToken'] == REVIEW == sha256(canonical(body)).hexdigest()[:12], 'Review manifest changed')
    require(m['targets'] == TARGETS and m['branch'] == 'menu-integration', 'Review targets changed')
    require(digest(stage / 'review_package.py') == m['toolSha256'], 'Original review helper changed')
    require(digest(root / 'collection_work/owner_review/OWNER_REVIEW_INDEX.csv') == m['ownerIndexSha256'], 'Owner index changed')
    for name, expected in m['artifacts'].items():
        path = stage / name
        require(path.resolve().parent == stage.resolve() and not path.is_symlink(), 'Artifact path escaped staging')
        require(digest(path) == expected, 'Artifact changed: ' + name)
    for name in TARGETS:
        require(not (root / name).is_symlink(), 'Redirected production target')
    return m


def confirmation(stage):
    path = stage / 'OWNER_REVIEW_CONFIRMATION.json'
    if not path.exists():
        return None
    r = json.loads(path.read_bytes())
    require(r['reviewToken'] == REVIEW and r['manifestSha256'] == digest(stage / 'REVIEW_MANIFEST.json'), 'Stale owner confirmation')
    require(bool(r['reviewer'].strip()), 'Empty reviewer')
    return digest(path)


def counts(root, stage):
    old = restaurants(root / 'data/restaurants.txt')
    new = restaurants(stage / TARGETS['data/restaurants.txt'])
    require(set(old) == set(new) and len(old) == 2248, 'Roster changed')
    fills = 0
    for rid, value in old.items():
        delta = {k for k in value if value[k] != new[rid][k]}
        if delta:
            require(delta == {'website'} and not value['website'] and bool(new[rid]['website']), 'Not FILL_EMPTY website')
            fills += 1
    before = rows(root / 'data/menu_assets.txt', '|')
    after = rows(stage / TARGETS['data/menu_assets.txt'], '|')
    require(len(after) == 252 and len({r['restaurantId'] for r in after}) == 251 and fills == 13, 'Unexpected package counts')
    return {'data/menu_assets.txt': {'beforeRows': len(before), 'afterRows': len(after),
            'beforeIds': len({r['restaurantId'] for r in before}), 'afterIds': 251},
        'data/restaurants.txt': {'beforeRows': len(old), 'afterRows': len(new),
            'beforeWebsites': sum(bool(r['website']) for r in old.values()),
            'afterWebsites': sum(bool(r['website']) for r in new.values()), 'websiteFills': fills}}


def build(root, stage):
    branch_guard(root)
    m = load_review(root, stage)
    require(snapshot(root) == m['baseline'], 'Production baseline changed')
    changes = {Path(target).name: (stage / source).read_bytes() for target, source in TARGETS.items()}
    after = {**m['baseline'], **{target: digest(stage / source) for target, source in TARGETS.items()}}
    body = dict(format='menu-link-promotion.v1', branch='menu-integration', head=git(root, 'rev-parse', 'HEAD'),
        reviewToken=REVIEW, reviewManifestSha256=digest(stage / 'REVIEW_MANIFEST.json'),
        approvalSha256=confirmation(stage), toolSha256=digest(Path(__file__)),
        before=m['baseline'], after=after, counts=counts(root, stage), targets=TARGETS)
    return body, changes


def check_java(root, stage, before, after, changes, logname):
    code, log = smoke_wave(root, dict(before=before, after=after), changes)
    atomic(stage / logname, log)
    require(code == 0, 'Java compatibility failed; see ' + logname)


def dry_run(root, stage):
    body, changes = build(root, stage)
    # Preserve the original review validator and review token unchanged.
    subprocess.run([sys.executable, '-B', str(stage / 'review_package.py'), 'dry-run', '--review-token', REVIEW], check=True)
    require(snapshot(root) == body['before'], 'Production changed during simulation')
    plan = dict(state='READY' if body['approvalSha256'] else 'SIMULATION', body=body)
    if body['approvalSha256']:
        plan['promotionToken'] = sha256(canonical(body)).hexdigest()[:12]
    write_json(stage / 'MENU_LINK_PROMOTION_PLAN.json', plan)
    print(json.dumps({**{k: v for k, v in plan.items() if k != 'body'}, 'counts': body['counts']}, indent=2))
    return plan


def rollback_files(root, stage, body):
    backup = stage / 'menu_link_backup'
    for target in TARGETS:
        path = backup / Path(target).name
        require(digest(path) == body['before'][target], 'Backup hash mismatch')
    for target in TARGETS:
        atomic(root / target, (backup / Path(target).name).read_bytes())
    require(snapshot(root) == body['before'], 'Rollback baseline mismatch')


def apply(root, stage, token, reviewer):
    require(bool(reviewer.strip()), 'Reviewer required')
    plan = json.loads((stage / 'MENU_LINK_PROMOTION_PLAN.json').read_bytes())
    body, changes = build(root, stage)
    require(plan['state'] == 'READY' and body['approvalSha256'] and body == plan['body'], 'Stale or unapproved plan')
    require(token == plan['promotionToken'] == sha256(canonical(body)).hexdigest()[:12], 'Wrong promotion token')
    require(not (stage / 'MENU_LINK_APPLY_RECEIPT.json').exists(), 'Receipt already exists')
    backup = stage / 'menu_link_backup'
    require(not backup.exists(), 'Backup already exists')
    lock = stage / 'menu_link_apply.lock'
    with lock.open('x'):
        pass
    try:
        # Pre-apply compatibility check; it writes only temporary copies.
        check_java(root, stage, body['before'], body['after'], changes, 'MENU_LINK_PRE_APPLY_JAVA.log')
        require(snapshot(root) == body['before'], 'Baseline changed before backup')
        backup.mkdir()
        for target in TARGETS:
            atomic(backup / Path(target).name, (root / target).read_bytes())
            require(digest(backup / Path(target).name) == body['before'][target], 'Backup verification failed')
        receipt = dict(state='PREPARED', promotionToken=token, reviewToken=REVIEW, reviewer=reviewer,
            createdAtUtc=datetime.now(timezone.utc).isoformat(), body=body, backupDirectory=str(backup))
        write_json(stage / 'MENU_LINK_APPLY_RECEIPT.json', receipt)
        try:
            require(snapshot(root) == body['before'], 'Baseline changed before write')
            for target in TARGETS:
                atomic(root / target, changes[Path(target).name])
            require(snapshot(root) == body['after'], 'Post-apply hashes differ')
            check_java(root, stage, body['before'], body['after'], None, 'MENU_LINK_POST_APPLY_JAVA.log')
            require(snapshot(root) == body['after'], 'Data changed during post-apply check')
            receipt.update(state='APPLIED', after=snapshot(root))
            write_json(stage / 'MENU_LINK_APPLY_RECEIPT.json', receipt)
        except Exception:
            rollback_files(root, stage, body)
            receipt.update(state='ROLLED_BACK_AFTER_FAILURE', after=snapshot(root))
            write_json(stage / 'MENU_LINK_APPLY_RECEIPT.json', receipt)
            raise
        print('APPLIED', token, json.dumps(body['counts']))
    finally:
        lock.unlink(missing_ok=True)


def rollback(root, stage, token):
    branch_guard(root)
    r = json.loads((stage / 'MENU_LINK_APPLY_RECEIPT.json').read_bytes())
    body = r['body']
    require(r['state'] == 'APPLIED' and token == r['promotionToken'] == sha256(canonical(body)).hexdigest()[:12], 'Invalid rollback receipt/token')
    require(body['toolSha256'] == digest(Path(__file__)) and body['targets'] == TARGETS, 'Rollback tool or targets changed')
    require(git(root, 'rev-parse', 'HEAD') == body['head'], 'HEAD changed')
    require(snapshot(root) == body['after'], 'Production changed since apply; refusing rollback')
    with (stage / 'menu_link_apply.lock').open('x'):
        pass
    try:
        # Test the backed-up data in isolation before restoring it.
        changes = {Path(t).name: (stage / 'menu_link_backup' / Path(t).name).read_bytes() for t in TARGETS}
        check_java(root, stage, body['after'], body['before'], changes, 'MENU_LINK_ROLLBACK_JAVA.log')
        require(snapshot(root) == body['after'], 'Data changed during rollback check')
        rollback_files(root, stage, body)
        r.update(state='ROLLED_BACK', rollbackAtUtc=datetime.now(timezone.utc).isoformat(), after=snapshot(root))
        write_json(stage / 'MENU_LINK_APPLY_RECEIPT.json', r)
        print('ROLLED_BACK', token, 'all protected hashes restored')
    finally:
        (stage / 'menu_link_apply.lock').unlink(missing_ok=True)


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('action', choices=('dry-run', 'apply', 'rollback'))
    p.add_argument('--review-token', required=True, choices=(REVIEW,))
    p.add_argument('--promotion-token')
    p.add_argument('--reviewer', default='')
    args = p.parse_args()
    root = ROOT.resolve(); stage = root / STAGE
    if args.action == 'dry-run':
        dry_run(root, stage)
    elif args.action == 'apply':
        apply(root, stage, args.promotion_token, args.reviewer)
    else:
        rollback(root, stage, args.promotion_token)


if __name__ == '__main__':
    main()
