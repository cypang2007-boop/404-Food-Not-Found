"""Plan or separately confirm byte-for-byte publication of the approved cluster snapshot."""
import argparse
import os
from pathlib import Path
import re
import tempfile

from apply_price_overlay import sha256
from compare_geo import check_clusters
from geo_common import ROOT, WORK, LIMITATION, PREVIEW, STATUS, atomic, canonical, digest, now, read_json
from prepare_geo_inputs import baseline
from promote_integration import BRANCH, git, mark_rollback, put, require, snapshot, token_for

TARGET = 'cluster_assignments.txt'
TAG = 'pre-cluster-promotion'
SCHEMA = '#schema=cluster_assignments.v1|source=teamlead-geography'
SOURCE = f'#sourceStatus={STATUS}|previewSha256={PREVIEW}'
COMMENT = '#cluster IDs C300R-### are renumbered whenever the map is re-run: a dated snapshot, not a stable key'
RESTAURANTS = 'a297c542965e2ae9b5b4de5c4c5c3f2298e290397a7cc3692dadbf273e607ea0'
CLUSTERS = 'd5a4270ab7ae646e1a606d040631c02ecdff3d23f459c16cb9d8f5a65f3f9a9c'
GEO_TOKEN = 'c00b92a573e3'
WARNINGS = dict(SPANNING_CLUSTER=30, SAME_NAME_ZONE_PAIR=13, ZONE_CHANGED=17, NEAR_EDGE_FLIP=20)


def validate_rows(data, restaurants, expected=(2248, 367)):
    lines = data.decode('utf-8').splitlines()
    require(lines[:4] == [SCHEMA, SOURCE, COMMENT, 'restaurantId|clusterId|status'], 'Invalid cluster headers')
    by_id = {row['restaurantId']:row for row in restaurants}
    seen, members = set(), []
    for line in lines[4:]:
        rid, cid, status = line.split('|')
        require(rid in by_id and rid not in seen and re.fullmatch(r'C300R-\d{3}',cid)
                and status == 'WALKING_UNVERIFIED', f'Invalid cluster row: {rid}')
        seen.add(rid)
        members.append(dict(restaurantId=rid, clusterId=cid, candidateZoneId=by_id[rid]['zoneId']))
    require(seen == by_id.keys() and len(members) == expected[0], 'Missing cluster assignments')
    coords = {rid:(float(r['lon']),float(r['lat'])) for rid,r in by_id.items()}
    stats = check_clusters(members,coords)
    require(stats['clusters'] == expected[1] and not stats['diameterViolations'], 'Invalid cluster count or diameter')
    return {'assigned':len(members), 'clusters':stats['clusters'],
            'maximumDiameterM':round(stats['maxDiameterM'],6), 'diameterViolations':0,
            'spanningClusters':len(stats['spanning'])}


def inputs(root, geo, published):
    require(git(root,'branch','--show-current') == BRANCH, 'Unexpected working branch')
    require(published['data/restaurants.txt']==RESTAURANTS,'Protected restaurant SHA-256 changed')
    receipt = read_json(geo/'geo_integration_approval.json')
    approved = receipt['hashes']
    require(receipt['method']=='OWNER_GEO_CONFIRMATION' and receipt['token']==GEO_TOKEN==token_for(approved)
            and approved['gates']['diameter']==approved['gates']['majorRoads']=='PASS'
            and approved['source']['status']==STATUS and approved['warnings']==WARNINGS
            and approved['limitation']==LIMITATION and receipt['waivers']==approved['waivers']
            and len(receipt['waivers'])==1 and receipt['waivers'][0]['affectedRestaurantIds']==['R01272'],
            'Unexpected geo approval, gates, warnings or waiver')
    report = geo/'geo_validation_report.txt'
    require(digest(report)==approved['reportSha256']
            and 'Diameter violations=0 major-road crossings=0' in report.read_text(encoding='utf-8'),
            'Geo report disagrees with the approval')
    stage = geo/'staging/geo'
    checksums = stage/'SHA256SUMS'
    entries = [line.split('  ',1) for line in checksums.read_text(encoding='utf-8').splitlines()]
    sums = {name: value for value,name in entries}
    require(len(entries)==len(sums) and digest(checksums)==approved['sumsSha256']
            and sums==approved['staged'] and sums[TARGET]==CLUSTERS, 'Cluster checksums disagree')
    for name, value in sums.items():
        file=stage/name
        require(file.resolve().parent==stage.resolve() and digest(file)==value, f'Changed staged file: {name}')
    raw = (stage/TARGET).read_bytes()
    stats = validate_rows(raw,baseline(root/'data/restaurants.txt'))
    paths=[root/'backend/pom.xml',*sorted((root/'backend/src').rglob('*.java'))]
    backend=sha256(canonical({p.relative_to(root).as_posix():digest(p) for p in paths}))
    return dict(geoReceiptSha256=digest(geo/'geo_integration_approval.json'), sourceSha256=sha256(raw),
                geoToken=GEO_TOKEN, version=PREVIEW, stats=stats, majorRoadCrossings=0, warnings=WARNINGS,
                waivers=receipt['waivers'], waiveReason=receipt['waiveReason'], sourceStatus=STATUS,
                rowStatus='WALKING_UNVERIFIED', limitation=LIMITATION, backendSha256=backend, before=published),raw


def dry_run(root, geo, work, *, simulation=False):
    before=snapshot(root)
    body,_=inputs(root,geo,before)
    require(snapshot(root)==before,'Protected data changed during validation')
    token=None if simulation else token_for(body)
    plan=dict(state='SIMULATION' if simulation else 'READY',body=body)
    if token:
        plan['token']=token
        plan['ownerCommand']=f'py -3.11 -B tools/integration/promote_clusters.py --apply --confirm {token}'
    atomic(work/('cluster_simulation.json' if simulation else 'cluster_promotion_plan.json'),canonical(plan))
    print(canonical(plan if simulation else {k:v for k,v in plan.items() if k!='body'}).decode(),end='')
    return token


def write_assignment(data, blob):
    file=data/TARGET
    require(file.resolve()==file and data.name=='data','Unsafe cluster file destination')
    if file.exists():
        put(data,TARGET,blob,allowed={TARGET})
    else:
        with tempfile.NamedTemporaryFile(dir=data, prefix='.cluster-',delete=False) as handle:
            temp=Path(handle.name)
            try:
                handle.write(blob)
                handle.flush()
                os.fsync(handle.fileno())
                handle.close()
                os.link(temp,file)
            finally:
                handle.close()
                temp.unlink(missing_ok=True)


def apply(root, geo, work, token):
    plan=read_json(work/'cluster_promotion_plan.json')
    require(plan['state']=='READY' and plan['token']==token==token_for(plan['body']), 'Wrong token or non-ready plan')
    receipt=work/'cluster_promotion_receipt.json'
    lock=work/'cluster.apply.lock'
    with lock.open('xb'):
        pass
    try:
        require(not receipt.exists() and not (work/'backup').exists(),'Existing cluster backup or receipt')
        before=snapshot(root)
        body,raw=inputs(root,geo,before)
        require(body==plan['body'],'Reviewed cluster inputs changed')
        data=root/'data'
        target=data/TARGET
        original=target.read_bytes() if target.exists() else None
        if original is not None:
            atomic(work/'backup'/TARGET,original)
        else:
            atomic(work/'backup/cluster_file_absent.txt',b'No cluster table before apply.\n')
        head=mark_rollback(root,tag=TAG)
        require(snapshot(root)==before,'Protected data changed before apply')
        try:
            write_assignment(data,raw)
            after=snapshot(root)
            require(after=={**before,'data/'+TARGET:CLUSTERS},'Cluster write or protected hashes disagree')
            atomic(receipt,canonical(dict(method='OWNER_CLUSTER_PROMOTION_CONFIRMATION', token=token, head=head,
                   approvedAtUtc=now(), rollbackTag=TAG, before=before, after=after, evidence=body)))
        except BaseException:
            if original is None:
                target.unlink(missing_ok=True)
            else:
                write_assignment(data,(work/'backup'/TARGET).read_bytes())
            require(snapshot(root)==before,'Cluster restoration failed; see backup')
            raise
        return receipt
    finally:
        lock.unlink()


def main():
    parser=argparse.ArgumentParser(description=__doc__,epilog='AI agents require I CONFIRM CLUSTER PROMOTION <token>.')
    parser.add_argument('--apply',action='store_true')
    parser.add_argument('--confirm')
    parser.add_argument('--simulation',action='store_true')
    args=parser.parse_args()
    if args.apply != bool(args.confirm) or (args.apply and args.simulation):
        parser.error('--apply requires --confirm and cannot run a simulation')
    folder=ROOT/'collection_work/wave1/cluster_promotion'
    try:
        if args.apply: print(apply(ROOT,WORK,folder,args.confirm))
        else: dry_run(ROOT,WORK,folder,simulation=args.simulation)
    except (OSError,ValueError,KeyError) as error:
        parser.exit(1,f'Cluster promotion stopped: {error}\n')


if __name__=='__main__':
    main()

