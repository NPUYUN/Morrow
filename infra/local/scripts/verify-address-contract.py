"""Explicit, local-only address HTTP/SQL-fixture verification. Never sends SMS or makes payments."""
import argparse
import concurrent.futures
import json
import os
import pathlib
import re
import subprocess
import sys
import threading
import urllib.error
import urllib.parse
import urllib.request
import uuid

ROOT = pathlib.Path(__file__).resolve().parents[3]
sys.path.insert(0, str(ROOT / 'docs/api/tools'))
from probe_http_contract import find_operation, validate_response


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--run-fixtures', action='store_true')
    parser.add_argument('--browser-ui', action='store_true', help='Also exercise the real consumer address page with this isolated fixture account.')
    args = parser.parse_args()
    if not args.run_fixtures:
        parser.error('Explicit --run-fixtures is required; this creates and cleans one synthetic consumer.')
    env = {}
    for file in [ROOT / '.env.example', ROOT / '.env']:
        for line in file.read_text(encoding='utf-8-sig').splitlines():
            if '=' in line and not line.lstrip().startswith('#'):
                key, value = line.split('=', 1)
                env[key.strip()] = value.strip().strip('"').strip("'")
    compose = ['docker', 'compose', '--env-file', str(ROOT / '.env'), '-f', str(ROOT / 'infra/local/docker-compose.yml')]
    run = 'address_' + uuid.uuid4().hex[:16]
    user_id = 8_000_000_000_000_000 + uuid.uuid4().int % 100_000_000_000_000
    uid = user_id + 1
    state = {'runId': run, 'userId': user_id, 'uid': uid, 'phone': None, 'setupAttempted': False,
             'unknownWrite': False, 'cleanupDone': False, 'addressIds': []}
    runtime = ROOT / 'infra/local/.runtime'
    runtime.mkdir(parents=True, exist_ok=True)
    journal = runtime / ('address-contract-' + run + '.json')
    report = {'result': 'RUNNING', 'checks': [], 'requests': [], 'sqlIdentityFixtureOnly': True}
    lock = threading.Lock()
    tokens = []
    spec = json.loads((ROOT / 'docs/api/openapi-v1.json').read_text(encoding='utf-8'))

    def save():
        journal.write_text(json.dumps(state, indent=2), encoding='utf-8')

    def sql(query):
        result = subprocess.run(compose + ['exec', '-T', 'mysql', 'sh', '-c',
            'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql --default-character-set=utf8mb4 --raw -N -B -uroot -e "$1"', 'sh', query],
            capture_output=True, text=True, encoding='utf-8', errors='replace', timeout=35)
        if result.returncode:
            raise RuntimeError('controlled fixture SQL failed; inspect the recovery journal')
        return result.stdout.strip()

    def check(name, passed):
        with lock:
            report['checks'].append({'name': name, 'passed': bool(passed)})
        if not passed:
            raise RuntimeError(name)

    def call(op, method, path, body=None, token=None, expected=200, code='00000'):
        headers = {'Content-Type': 'application/json', 'locale': 'zh_CN'}
        if token:
            headers['Authorization'] = token
        request = urllib.request.Request('http://127.0.0.1:8000' + path, headers=headers, method=method,
            data=None if body is None else json.dumps(body).encode('utf-8'))
        try:
            response = urllib.request.urlopen(request, timeout=35)
        except urllib.error.HTTPError as error:
            response = error
        except (OSError, TimeoutError):
            if method in ('POST', 'PUT', 'DELETE'):
                with lock:
                    state['unknownWrite'] = True
                    save()
            raise RuntimeError('transport result unknown; do not repeat the write')
        try:
            with response:
                status = response.status
                envelope = json.load(response)
            if not isinstance(envelope, dict):
                raise ValueError('invalid envelope')
        except Exception:
            if method in ('POST', 'PUT', 'DELETE'):
                with lock:
                    state['unknownWrite'] = True
                    save()
            raise RuntimeError('response result unknown; preserve fixture and inspect the journal')
        if method in ('POST', 'PUT', 'DELETE') and (status >= 500 or (envelope.get('details') or {}).get('operationState') in ('UNKNOWN', 'PROCESSING')):
            with lock:
                state['unknownWrite'] = True
                save()
        with lock:
            report['requests'].append({'operationId': op, 'httpStatus': status, 'code': envelope.get('code'),
                'fields': [item.get('field') for item in (envelope.get('details') or {}).get('fieldErrors', [])]})
        if op.startswith('ADDR-'):
            _, _, operation = find_operation(spec, op)
            check(op + ':strict-schema', not validate_response(spec, operation, status, envelope))
        check(op + ':http-code', status == expected and envelope.get('code') == code)
        return envelope.get('data')

    def login(phone):
        data = call('AUTH-001', 'POST', '/mall4cloud_auth/ua/login',
                    {'principal': phone, 'credentials': env['MORROW_DEMO_PASSWORD'], 'sysType': 0})
        tokens.append(data['accessToken'])
        return data['accessToken']

    try:
        save()
        check('fixture IDs are fresh', sql('SELECT (SELECT COUNT(*) FROM mall4cloud_user.user WHERE user_id=' + str(user_id) +
            ')+(SELECT COUNT(*) FROM mall4cloud_auth.auth_account WHERE uid=' + str(uid) + ')') == '0')
        for number in range(80, 100):
            phone = '199000000' + str(number)
            if sql("SELECT COUNT(*) FROM mall4cloud_auth.auth_account WHERE username='" + phone + "'") == '0':
                state['phone'] = phone
                break
        check('fresh controlled phone is available', state['phone'] is not None)
        state['setupAttempted'] = True
        save()
        sql("START TRANSACTION; INSERT INTO mall4cloud_user.user(user_id,nick_name) VALUES(" + str(user_id) + ",'" + run + "'); "
            "INSERT INTO mall4cloud_auth.auth_account(uid,username,password,create_ip,status,sys_type,user_id,tenant_id,is_admin) "
            "SELECT " + str(uid) + ",'" + state['phone'] + "',password,'127.0.0.1',1,0," + str(user_id) +
            ",0,0 FROM mall4cloud_auth.auth_account WHERE sys_type=0 AND username='" + env['MORROW_DEMO_PHONE'] + "'; COMMIT;")
        token = login(state['phone'])
        other = login(env['MORROW_DEMO_PHONE'])
        provinces = call('ADDR-006', 'GET', '/mall4cloud_user/area/list_by_pid?pid=0')
        province = next(row for row in provinces if row['areaId'] == '61')
        city = next(row for row in call('ADDR-006', 'GET', '/mall4cloud_user/area/list_by_pid?pid=61') if row['areaId'] == '6101')
        area = next(row for row in call('ADDR-006', 'GET', '/mall4cloud_user/area/list_by_pid?pid=6101') if row['areaId'] == '610116')
        check('area root and levels follow the public contract', province['parentId'] == '0' and [province['level'], city['level'], area['level']] == [0, 1, 2])
        check('known reference names are readable Unicode', [province['name'], city['name'], area['name']] == ['陕西省', '西安市', '长安区'])
        body = {'consignee': '合成同学', 'mobile': state['phone'], 'provinceId': province['areaId'], 'province': province['name'],
                'cityId': city['areaId'], 'city': city['name'], 'areaId': area['areaId'], 'area': area['name'], 'addr': run, 'isDefault': 0}
        endpoint = '/mall4cloud_user/user_addr'
        first = call('ADDR-003', 'POST', endpoint, body, token)
        state['addressIds'].append(first['addrId'])
        save()
        check('first address is automatically default with a real version', first['isDefault'] == 1 and first['version'] == 1)
        second = call('ADDR-003', 'POST', endpoint, body, token)
        call('ADDR-002', 'GET', endpoint + '?addrId=' + first['addrId'], token=other, expected=404, code='NOT_FOUND')
        update = dict(body, addrId=first['addrId'], version=1, isDefault=1)
        call('ADDR-004', 'PUT', endpoint, update, other, expected=404, code='NOT_FOUND')
        call('ADDR-005', 'DELETE', endpoint + '?addrId=' + first['addrId'] + '&version=1', token=other, expected=404, code='NOT_FOUND')
        call('ADDR-005', 'DELETE', endpoint + '?addrId=' + first['addrId'] + '&version=1', token=token, expected=409, code='DEFAULT_ADDRESS_REQUIRED')
        for change in [{'provinceId': 61}, {'isDefault': True}, {'mobile': 'invalid'}, {'userId': str(user_id)}, {'addr': '短'}, {'postCode': '123'}]:
            call('ADDR-003', 'POST', endpoint, dict(body, **change), token, expected=422, code='VALIDATION_FAILED')
        call('ADDR-003', 'POST', endpoint, dict(body, area='错误地区'), token, expected=422, code='REGION_INVALID')
        call('ADDR-004', 'PUT', endpoint, dict(update, version='1'), token, expected=422, code='VALIDATION_FAILED')

        # Each worker receives its own expectation; inspect results first, then validate each real response.
        def concurrent_update(label):
            headers = {'Authorization': token, 'Content-Type': 'application/json'}
            request = urllib.request.Request('http://127.0.0.1:8000' + endpoint, method='PUT', headers=headers,
                data=json.dumps(dict(update, addr=run + label)).encode())
            try:
                response = urllib.request.urlopen(request, timeout=35)
            except urllib.error.HTTPError as error:
                response = error
            with response:
                return response.status, json.load(response)
        state['unknownWrite'] = True
        save()
        with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
            results = list(pool.map(concurrent_update, ['a', 'b']))
        check('same-version concurrent updates have exactly one winner', sorted(status for status, _ in results) == [200, 409])
        for status, payload in results:
            check('concurrent update strict contract', not validate_response(spec, find_operation(spec, 'ADDR-004')[2], status, payload))
            check('concurrent loser is a version conflict', payload['code'] == ('00000' if status == 200 else 'VERSION_CONFLICT'))
        state['unknownWrite'] = False
        save()
        call('ADDR-004', 'PUT', endpoint, dict(body, addrId=second['addrId'], version=second['version'], isDefault=1), token)
        demoted = call('ADDR-002', 'GET', endpoint + '?addrId=' + first['addrId'], token=token)
        check('switching default advances the demoted row version', demoted['version'] == 3 and demoted['isDefault'] == 0)
        call('ADDR-004', 'PUT', endpoint, dict(update, version=2), token, expected=409, code='VERSION_CONFLICT')
        call('ADDR-004', 'PUT', endpoint, dict(body, addrId=second['addrId'], version=2, isDefault=0), token, expected=409, code='DEFAULT_ADDRESS_REQUIRED')
        while len(call('ADDR-001', 'GET', endpoint + '/list', token=token)) < 9:
            call('ADDR-003', 'POST', endpoint, body, token)
        def concurrent_create(_):
            headers = {'Authorization': token, 'Content-Type': 'application/json'}
            request = urllib.request.Request('http://127.0.0.1:8000' + endpoint, method='POST', headers=headers, data=json.dumps(body).encode())
            try:
                response = urllib.request.urlopen(request, timeout=35)
            except urllib.error.HTTPError as error:
                response = error
            with response:
                return response.status, json.load(response)
        state['unknownWrite'] = True
        save()
        with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
            results = list(pool.map(concurrent_create, range(2)))
        check('concurrent creates respect the ten-address limit', sorted(status for status, _ in results) == [200, 409])
        for status, payload in results:
            check('limit race strict contract', not validate_response(spec, find_operation(spec, 'ADDR-003')[2], status, payload))
            check('limit loser is explicit', payload['code'] == ('00000' if status == 200 else 'ADDRESS_LIMIT'))
        state['unknownWrite'] = False
        save()
        rows = call('ADDR-001', 'GET', endpoint + '/list', token=token)
        check('address book has ten entries and exactly one default', len(rows) == 10 and sum(row['isDefault'] for row in rows) == 1)
        call('ADDR-005', 'DELETE', endpoint + '?addrId=' + first['addrId'] + '&version=2', token=token, expected=409, code='VERSION_CONFLICT')
        call('ADDR-005', 'DELETE', endpoint + '?addrId=' + first['addrId'] + '&version=3', token=token)
        call('ADDR-002', 'GET', endpoint + '?addrId=' + first['addrId'], token=token, expected=404, code='NOT_FOUND')
        if args.browser_ui:
            state['unknownWrite'] = True
            save()
            browser_env = dict(os.environ, MORROW_ADDRESS_UI_PHONE=state['phone'],
                MORROW_ADDRESS_UI_PASSWORD=env['MORROW_DEMO_PASSWORD'])
            browser = subprocess.run(['node', str(ROOT / 'frontend/morrow-web/scripts/verify-address-browser.mjs')],
                env=browser_env, capture_output=True, text=True, encoding='utf-8', errors='replace', timeout=180)
            browser_report = json.loads(browser.stdout.strip())
            report['browserUi'] = browser_report
            if browser.returncode:
                raise RuntimeError('Real address browser verification failed; preserve fixture journal for review')
            check('real address browser operations passed', browser_report.get('result') == 'PASS')
            state['unknownWrite'] = False
            save()
        report['result'] = 'PASS'
    except Exception as error:
        report['result'] = 'FAILED'
        report['failure'] = str(error) if isinstance(error, RuntimeError) else type(error).__name__
    finally:
        for token in tokens:
            try:
                call('AUTH-002', 'POST', '/mall4cloud_auth/login_out', {}, token)
            except Exception:
                report['result'] = 'FAILED'
                report['logoutFailed'] = True
        try:
            if state['setupAttempted'] and not state['unknownWrite']:
                owner = sql('SELECT nick_name FROM mall4cloud_user.user WHERE user_id=' + str(user_id))
                if owner == run:
                    check('fixture owns its consumer and has no business orders', sql('SELECT COUNT(*) FROM mall4cloud_order.`order` WHERE user_id=' + str(user_id)) == '0')
                    check('no user/auth undo rows are outstanding', sql('SELECT (SELECT COUNT(*) FROM mall4cloud_user.undo_log)+(SELECT COUNT(*) FROM mall4cloud_auth.undo_log)') == '0')
                    sql('USE mall4cloud_user; START TRANSACTION; SELECT user_id FROM user WHERE user_id=' + str(user_id) + ' FOR UPDATE NOWAIT; '
                        'DELETE FROM user_addr WHERE user_id=' + str(user_id) + "; DELETE FROM user WHERE user_id=" + str(user_id) + " AND nick_name='" + run + "'; "
                        'DELETE FROM mall4cloud_auth.auth_account WHERE uid=' + str(uid) + ' AND user_id=' + str(user_id) + " AND sys_type=0 AND username='" + state['phone'] + "'; COMMIT;")
                    check('only the synthetic address book and account were cleaned', sql('SELECT (SELECT COUNT(*) FROM mall4cloud_user.user_addr WHERE user_id=' + str(user_id) +
                        ')+(SELECT COUNT(*) FROM mall4cloud_user.user WHERE user_id=' + str(user_id) + ')+(SELECT COUNT(*) FROM mall4cloud_auth.auth_account WHERE uid=' + str(uid) + ')') == '0')
                    state['cleanupDone'] = True
        except Exception as error:
            report['result'] = 'FAILED'
            report['cleanupFailure'] = type(error).__name__
        save()
        (runtime / 'address-contract-verification.json').write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    print(json.dumps({'result': report['result'], 'assertions': len(report['checks']), 'cleanupDone': state['cleanupDone'],
                      'failure': report.get('failure'), 'recoveryJournal': str(journal)}, ensure_ascii=False))
    return 0 if report['result'] == 'PASS' and state['cleanupDone'] else 1


if __name__ == '__main__':
    raise SystemExit(main())
