"""Exercise both web review scenarios through the offline Spring Boot API."""
import argparse
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import time
from urllib.request import ProxyHandler, Request, build_opener
from urllib.error import HTTPError

from batch_common import json_bytes
from make_review_page import ROOT, safe_path
from promote_staging import append_wave_table, atomic, ENRICHMENT_KEYS, outside_temp, restaurants, snapshot, tool
from web_price_evidence import checked_manifest, output_rows

BUDGETS = (10, 15, 20, 25, 50)
OUTLETS = ('R00222', 'R01871')
BUCKETS = ('results', 'unconfirmedAlternatives', 'alternatives')
BUDGET_FIELDS = ('budgetMatch', 'eligibleCount', 'affordableCount', 'excludedCount',
                 'budgetCertainty', 'rangeStatus', 'budgetExplanation')


def java_executable(command):
    """Resolve Windows launcher shims so process cleanup stops the actual JVM."""
    if os.name != 'nt':
        return command
    check = subprocess.run([command, '-XshowSettings:properties', '-version'], capture_output=True,
                           text=True, encoding='utf-8', errors='replace', timeout=30, check=True)
    home = re.search(r'^\s*java\.home = (.+)$', check.stderr, re.M)
    if not home or not (path := Path(home[1].strip())/'bin/java.exe').is_file():
        raise ValueError('Cannot resolve the Java executable from java.home')
    return str(path)


def api(port, path, body=None):
    raw = json.dumps(body).encode() if body is not None else None
    request = Request(f'http://127.0.0.1:{port}/api/{path}', raw,
                      headers={'Content-Type': 'application/json'})
    try:
        with build_opener(ProxyHandler({})).open(request, timeout=20) as response:
            return json.load(response)
    except HTTPError as error:
        with error:
            raise ValueError(f'{path} returned HTTP {error.code}: {error.read().decode()}') from error


def local_port(app, log):
    deadline = time.monotonic() + 45
    while time.monotonic() < deadline and app.poll() is None:
        text = log.read_text(encoding='utf-8', errors='replace')
        match = re.search(r'Tomcat started on port[s]?:? (\d+)', text)
        if match and 'Started FoodNotFoundApplication' in text:
            return int(match[1])
        time.sleep(0.3)
    raise ValueError('Spring Boot startup failed:\n' + log.read_text(encoding='utf-8', errors='replace')[-3500:])


def result_for(rid, results):
    for bucket in BUCKETS:
        for row in results[bucket]:
            if row['restaurantId'] == rid:
                return dict(bucket=bucket, **{key: row.get(key) for key in BUDGET_FIELDS})
    return dict(bucket='absent')


def observe(port):
    dataset = api(port,'dataset/info')
    if (dataset['rowCount'], dataset['skippedCount'], dataset['enrichmentOrphans']) != (2248, 0, 0):
        raise ValueError('Java rejected part of the temporary dataset')
    result = {'dataset': {key: dataset[key] for key in
              ('rowCount','skippedCount','enrichmentPriceItems','enrichmentPriceProfiles','enrichmentOrphans')},
              'outlets': {}}
    for rid in OUTLETS:
        detail = api(port,f'restaurants/{rid}')
        price = detail['enrichment']['price']
        search = dict(zoneId=detail['zoneId'], pageSize=50, budgetIntent='MAIN_MEAL')
        bands = {}
        for band in ('P1','P2','P3','P4','P5'):
            bands[band] = result_for(rid, api(port,'restaurants/search', dict(search, priceBands=[band])))['bucket']
        budgets = {}
        for budget in BUDGETS:
            query = dict(search, maxBudgetRM=budget)
            budgets[str(budget)] = {
                'diagnostic': result_for(rid, api(port,'restaurants/search', query)),
                'strict': result_for(rid, api(port,'restaurants/search', dict(query, strictBudget=True))),
                'confirmedChargesOnly': result_for(rid, api(port,'restaurants/search',
                                                          dict(query, strictBudget=True, requireConfirmedCharges=True))),
            }
        result['outlets'][rid] = dict(name=detail['name'], zoneId=detail['zoneId'], priceLabel=detail['priceLabel'],
                                      price=price, bandSearch=bands, budgets=budgets)
    return result


def verify_evaluator(root, data, proposed):
    command = [tool('mvn'), '-o', '-q', '-Dtest=WebMenuBudgetCompatibilityTest',
               '-Dweb.menu.budget.fixture=true', f'-Dweb.menu.budget.proposed={str(proposed).lower()}',
               f'-Dapp.data-dir={data}', f'-Dapp.media-dir={root/"media"}', 'test']
    run = subprocess.run(command, cwd=root/'backend', capture_output=True, text=True,
                         encoding='utf-8', errors='replace', timeout=180)
    records = [line.split() for line in run.stdout.splitlines() if line.startswith('WEB_MENU_BUDGET ')]
    if run.returncode or len(records) != len(OUTLETS) * len(BUDGETS):
        raise ValueError('Direct evaluator verification did not pass:\n' + (run.stdout + run.stderr)[-5000:])
    return [dict(restaurantId=rid, budget=amount, affordableOfEligible=counts, status=status, certainty=certainty)
            for _, rid, amount, counts, status, certainty in records]


def simulate(root, stage, jar, java, maven=False):
    java = java_executable(java)
    before = snapshot(root)
    manifest = checked_manifest(root, stage)
    known_ids = {rid.encode() for rid in restaurants(root/'data/restaurants.txt')}
    result = {}
    for scenario, apply in [('A_UNKNOWN', False), ('B_EVIDENCE_SUPPORTED', True)]:
        tables = output_rows(manifest['sources'], 'WEB_EVIDENCE_SIMULATION', manifest['portions'],
                             apply_proposals=apply)
        with tempfile.TemporaryDirectory(prefix='web-price-java-', dir=outside_temp(root)) as folder:
            run_dir = Path(folder)
            data = run_dir/'data'
            shutil.copytree(root/'data',data)
            for name, blob in tables.items():
                path = data/name
                path.write_bytes(append_wave_table(name,path.read_bytes(),blob,known_ids,ENRICHMENT_KEYS[name]))
            log = run_dir/'spring.log'
            with log.open('wb') as stdout:
                app = subprocess.Popen([java,'-jar',str(jar),'--server.address=127.0.0.1',
                                        '--server.port=0',f'--app.data-dir={data}',
                                        f'--app.media-dir={root/"media"}'],
                                       cwd=run_dir,stdout=stdout,stderr=subprocess.STDOUT)
            try:
                result[scenario] = observe(local_port(app,log))
            finally:
                app.terminate()
                try:
                    app.wait(timeout=10)
                except subprocess.TimeoutExpired:
                    app.kill()
                    app.wait(timeout=5)
            if maven:
                result[scenario]['directEvaluator'] = verify_evaluator(root, data, apply)
    if snapshot(root) != before:
        raise ValueError('Production hashes changed during the simulation')
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('stage',type=Path)
    parser.add_argument('--jar',type=Path,required=True)
    parser.add_argument('--java', default='java')
    parser.add_argument('--maven', action='store_true', help='Also run the offline direct-evaluator assertions')
    args = parser.parse_args()
    stage = safe_path(args.stage)
    if not stage.is_relative_to(ROOT/'collection_work/wave1/v1_staging/r2'):
        parser.error('Choose an existing Wave 1 R2 review staging directory')
    output = stage/'budget_simulation.json'
    data = simulate(ROOT,stage,args.jar.resolve(),args.java,args.maven)
    atomic(output, json_bytes(data))
    print(output)


if __name__ == '__main__':
    main()
