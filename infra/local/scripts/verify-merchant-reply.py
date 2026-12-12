"""Local HTTP/MySQL merchant-reply audit using isolated synthetic identities and reviews.

No orders, payments, SMS or real customer rows are changed. Optional failure triggers
match this run's review ID only and are removed in finally, including on audit failure.
"""
import argparse
import concurrent.futures
import datetime
import json
import os
import pathlib
import re
import shutil
import subprocess
import sys
import threading
import time
import uuid
from urllib.error import HTTPError
from urllib.request import Request, urlopen

ROOT = pathlib.Path(__file__).resolve().parents[3]
RUNTIME = ROOT / 'infra/local/.runtime'
sys.path.insert(0, str(ROOT / 'docs/api/tools'))
from probe_http_contract import find_operation, validate_response


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--run-fixtures', action='store_true')
    parser.add_argument('--inject-rollback-failures', action='store_true',
                        help='Create temporary, fixture-scoped history/completion failure triggers.')
    parser.add_argument('--restart-backend', action='store_true',
                        help='Explicitly rebuild/restart managed local backend services and prove durable replay.')
    args = parser.parse_args()
    if not args.run_fixtures:
        parser.error('Explicit --run-fixtures required; creates and removes isolated local fixtures.')
    config = {}
    for path in (ROOT / '.env.example', ROOT / '.env'):
        for line in path.read_text(encoding='utf-8-sig').splitlines():
            if '=' in line and not line.lstrip().startswith('#'):
                key, value = line.split('=', 1)
                config[key.strip()] = value.strip().strip('"').strip("'")

    suffix = uuid.uuid4().hex[:12]
    run = 'reply_' + suffix
    base = 8_700_000_000_000_000 + uuid.uuid4().int % 100_000_000_000
    review = base + 100
    race_review = base + 101
    fail_review = base + 102
    review_ids = ','.join(map(str, (review, race_review, fail_review)))
    shop = int(config['MORROW_DEMO_SHOP_ID'])
    foreign_shop = int(config['MORROW_TEST_SHOP_ID'])
    phone = '199' + str(uuid.uuid4().int % 100_000_000).zfill(8)
    # Only names, synthetic IDs and test intent metadata are persisted, never credentials/tokens.
    identities = []
    for offset, name, role, tenant, permission in (
        (0, 'writer', 1, shop, ('review:read', 'review:reply')),
        (10, 'peer', 1, shop, ('review:read', 'review:reply')),
        (20, 'readonly', 1, shop, ('review:read',)),
        (30, 'foreign', 1, foreign_shop, ('review:read', 'review:reply')),
        (40, 'platform', 2, None, ('review:audit',)),
        (50, 'consumer', 0, None, ()),
    ):
        identities.append({'actor': base + offset, 'uid': base + offset + 1,
                           'roleId': base + offset + 2, 'name': name, 'sysType': role,
                           'tenant': tenant, 'principal': phone if role == 0 else 'mr_' + suffix[:8] + '_' + name[:2],
                           'permissions': permission})
    trigger_history = 'morrow_reply_hist_' + suffix
    trigger_complete = 'morrow_reply_done_' + suffix
    state = {'runId': run, 'reviewIds': [review, race_review, fail_review],
             'identities': identities, 'setupAttempted': False, 'cleanupDone': False,
             'triggers': [trigger_history, trigger_complete]}
    report = {'time': datetime.datetime.now(datetime.timezone.utc).isoformat(),
              'result': 'RUNNING', 'checks': [], 'requests': [], 'financialOperations': False,
              'restartVerification': 'NOT_RUN', 'rollbackInjection': args.inject_rollback_failures}
    RUNTIME.mkdir(parents=True, exist_ok=True)
    journal = RUNTIME / (run + '-state.json')
    report_path = RUNTIME / 'merchant-reply-report.json'
    compose = ['docker', 'compose', '--env-file', str(ROOT / '.env'),
               '-f', str(ROOT / 'infra/local/docker-compose.yml')]
    tokens = {}
    lock = threading.Lock()
    spec = json.loads((ROOT / 'docs/api/openapi-v1.json').read_text(encoding='utf-8'))

    def save():
        journal.write_text(json.dumps(state, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')

    def check(name, passed):
        with lock:
            report['checks'].append({'name': name, 'passed': bool(passed)})
        if not passed:
            raise RuntimeError(name)

    def sql(query):
        result = subprocess.run(compose + ['exec', '-T', 'mysql', 'sh', '-c',
            'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql --default-character-set=utf8mb4 --raw -N -B -uroot',
        ], input=query, capture_output=True, text=True, encoding='utf-8', errors='replace', timeout=40)
        if result.returncode:
            code = re.search(r'ERROR ([0-9]+) \(([0-9A-Z]+)\)', result.stderr)
            raise RuntimeError('Fixture SQL failed: ' + ('/'.join(code.groups()) if code else 'transport'))
        return result.stdout.strip()

    def literal(value):
        return "(CONVERT(0x" + str(value).encode('utf-8').hex() + " USING utf8mb4) COLLATE utf8mb4_general_ci)"

    def call(name, method, path, body=None, token=None, key=None, expected=200, code='00000', schema=False):
        headers = {'Content-Type': 'application/json', 'locale': 'zh_CN'}
        if token:
            headers['Authorization'] = token
        if key is not None:
            headers['Idempotency-Key'] = key
        request = Request('http://127.0.0.1:8000' + path, method=method, headers=headers,
                          data=None if body is None else json.dumps(body, ensure_ascii=False).encode('utf-8'))
        try:
            response = urlopen(request, timeout=35)
        except HTTPError as error:
            response = error
        except (OSError, TimeoutError):
            raise RuntimeError(name + ': transport result unknown; inspect journal, never change original key')
        try:
            with response:
                status = response.status
                envelope = json.load(response)
        except (ValueError, OSError):
            raise RuntimeError(name + ': invalid response; preserve original intent')
        with lock:
            report['requests'].append({'name': name, 'httpStatus': status, 'code': envelope.get('code'),
                                       'fields': [item.get('field') for item in
                                                  (envelope.get('details') or {}).get('fieldErrors', [])]})
        check(name + ':status', status == expected)
        if code is not None:
            check(name + ':code', envelope.get('code') == code)
        if schema:
            check(name + ':schema', not validate_response(spec, find_operation(spec, 'M-REV-03')[2],
                                                         status, envelope))
        return envelope.get('data')

    def login(identity):
        password_key = ('MORROW_DEMO_SHOP_PASSWORD' if identity['sysType'] == 1 else
                        'MORROW_PLATFORM_PASSWORD' if identity['sysType'] == 2 else 'MORROW_TEST_PASSWORD')
        data = call('login-' + identity['name'], 'POST', '/mall4cloud_auth/ua/login',
                    {'principal': identity['principal'], 'credentials': config[password_key],
                     'sysType': identity['sysType']})
        tokens[identity['name']] = data['accessToken']

    def counts(rid):
        return sql('SELECT version,COALESCE(merchant_reply,\'\'),'
                   '(SELECT COUNT(*) FROM mall4cloud_product.consumer_review_moderation_history h '
                   'WHERE h.review_id=r.review_id AND h.action=\'MERCHANT_REPLY\'),'
                   '(SELECT COUNT(*) FROM mall4cloud_product.consumer_review_merchant_reply_operation o '
                   'WHERE o.review_id=r.review_id),'
                   '(SELECT COUNT(*) FROM mall4cloud_product.consumer_review_merchant_reply_operation o '
                   'WHERE o.review_id=r.review_id AND o.status=\'PROCESSING\') '
                   'FROM mall4cloud_product.consumer_review r WHERE review_id=' + str(rid)).split('\t')

    def reply(name, rid, text, version, key, actor='writer', expected=200, code='00000'):
        return call(name, 'POST', '/mall4cloud_product/m/reviews/' + str(rid) + '/reply',
                    {'reply': text, 'version': version}, tokens[actor], key, expected, code, schema=True)

    def drop_triggers():
        sql('DROP TRIGGER IF EXISTS mall4cloud_product.' + trigger_history + ';'
            'DROP TRIGGER IF EXISTS mall4cloud_product.' + trigger_complete + ';')

    def restart_and_verify():
        """Use the existing guarded launcher, then replay the original intent across processes."""
        report['restartVerification'] = 'RUNNING'
        build_path = RUNTIME / 'backend-build.json'
        pids_path = RUNTIME / 'backend-pids.json'
        previous_build = json.loads(build_path.read_text(encoding='utf-8-sig'))
        previous_pids = json.loads(pids_path.read_text(encoding='utf-8-sig'))
        java = pathlib.Path(previous_build['javaExecutable']).resolve(strict=True)
        check('restart-recorded-jdk17-path', java.is_file() and java.parent.name.lower() == 'bin'
              and java.name.lower() == 'java.exe'
              and re.fullmatch(r'17(?:\.[0-9]+){1,2}.*', str(previous_build.get('javaVersion', ''))) is not None)
        version = subprocess.run([str(java), '-version'], capture_output=True, text=True,
                                 encoding='utf-8', errors='replace', timeout=15)
        check('restart-actual-jdk17-version', version.returncode == 0 and re.search(
            r'version\s+"17(?:\.[0-9]+){1,2}[^\"]*"', version.stdout + version.stderr) is not None)
        pwsh = shutil.which('pwsh')
        check('restart-powershell-available', pwsh is not None)
        before = {str(rid): counts(rid) for rid in (review, race_review, fail_review)}
        previous_pid = int(previous_pids['mall4cloud-product']['pid'])
        restart_log = RUNTIME / (run + '-backend-restart.log')
        child_env = os.environ.copy()
        child_env['JAVA_HOME'] = str(java.parent.parent)
        child_env['PATH'] = str(java.parent) + os.pathsep + child_env.get('PATH', '')
        state['restartStarted'] = True
        save()
        with restart_log.open('wb') as output:
            process = subprocess.run([pwsh, '-NoProfile', '-NonInteractive', '-File',
                str(ROOT / 'infra/local/scripts/start-backend.ps1'), '-Restart', '-StartupConcurrency', '3'],
                cwd=str(ROOT), env=child_env, stdout=output, stderr=subprocess.STDOUT, timeout=900,
                creationflags=subprocess.CREATE_NO_WINDOW if os.name == 'nt' else 0)
        check('restart-guarded-launcher-exit', process.returncode == 0)
        new_build = json.loads(build_path.read_text(encoding='utf-8-sig'))
        new_pids = json.loads(pids_path.read_text(encoding='utf-8-sig'))
        product = new_pids['mall4cloud-product']
        check('restart-product-process-replaced', int(product['pid']) > 0 and int(product['pid']) != previous_pid)
        check('restart-product-matches-verified-build', product.get('sourceFingerprint') == new_build.get('sourceFingerprint')
              and product.get('jarSha256') == new_build.get('jarSha256', {}).get('mall4cloud-product')
              and str(product.get('javaVersion', '')).startswith('17.')
              and pathlib.Path(product['javaExecutable']).resolve(strict=True) == java)

        # A listening gateway does not prove service discovery is ready. Poll only a GET;
        # never turn startup uncertainty into an automatic write or a replacement key.
        deadline = time.monotonic() + 120
        read_path = '/mall4cloud_product/m/reviews/' + str(review)
        ready = False
        while time.monotonic() < deadline:
            request = Request('http://127.0.0.1:8000' + read_path, method='GET',
                              headers={'Authorization': tokens['writer'], 'locale': 'zh_CN'})
            try:
                with urlopen(request, timeout=15) as response:
                    value = json.load(response)
                    if response.status == 200 and value.get('code') == '00000':
                        ready = True
                        break
            except (OSError, ValueError, TimeoutError):
                pass
            time.sleep(2)
        check('restart-authorized-read-ready', ready)
        replay = reply('cross-process-original-key-replay', review, 'first synthetic reply', 1, original_key)
        check('restart-replay-current-projection', replay['version'] == 4
              and replay['merchantReply'] == 'legacy synthetic reply')
        check('restart-replay-does-not-repeat-any-writes', before ==
              {str(rid): counts(rid) for rid in (review, race_review, fail_review)})
        state['restartCompleted'] = True
        save()
        report['restartVerification'] = 'PASS'
        report['restartEvidence'] = {'previousProductPid': previous_pid, 'productPid': int(product['pid']),
                                    'sourceFingerprint': new_build['sourceFingerprint'],
                                    'launcherLog': str(restart_log)}

    save()
    try:
        check('known-local-demo-tenants', shop == 9910000000001 and foreign_shop != shop)
        check('synthetic-consumer-phone-unused', sql('SELECT COUNT(*) FROM mall4cloud_auth.auth_account '
              'WHERE username=' + literal(phone) + ' AND sys_type=0') == '0')
        check('merchant-idempotency-migration-present', sql("SELECT COUNT(*) FROM information_schema.tables "
              "WHERE table_schema='mall4cloud_product' AND table_name='consumer_review_merchant_reply_operation'") == '1')
        state['setupAttempted'] = True
        save()
        setup = ['START TRANSACTION']
        for identity in identities:
            a, uid, role_id = identity['actor'], identity['uid'], identity['roleId']
            system, tenant = identity['sysType'], identity['tenant']
            principal = literal(identity['principal'])
            if system == 1:
                setup.append('INSERT INTO mall4cloud_multishop.shop_user(shop_user_id,shop_id,nick_name,code,has_account) '
                             f"VALUES({a},{tenant},{principal},'REPLY-TEST-{a}',1)")
                source = 'uid=' + config['MORROW_DEMO_SHOP_AUTH_UID']
            elif system == 2:
                setup.append('INSERT INTO mall4cloud_platform.sys_user(sys_user_id,nick_name,avatar,code,has_account) '
                             f"VALUES({a},{principal},'','REPLY-TEST-{a}',1)")
                source = 'uid=' + config['MORROW_PLATFORM_AUTH_UID']
            else:
                setup.append(f'INSERT INTO mall4cloud_user.user(user_id,nick_name,status) VALUES({a},'
                             + literal(run) + ',1)')
                source = 'sys_type=0 AND user_id=' + config['MORROW_TEST_USER_ID']
            tenant_sql = 'NULL' if tenant is None else str(tenant)
            setup.append('INSERT INTO mall4cloud_auth.auth_account(uid,username,password,create_ip,status,sys_type,'
                         'user_id,tenant_id,is_admin) SELECT ' + f'{uid},{principal},password,\'127.0.0.1\',1,'
                         f'{system},{a},{tenant_sql},0 FROM mall4cloud_auth.auth_account WHERE ' + source + ' LIMIT 1')
            if system:
                setup.append('INSERT INTO mall4cloud_rbac.role(role_id,role_name,remark,create_user_id,biz_type,tenant_id) '
                             f'VALUES({role_id},{principal},\'isolated reply audit\',{a},{system},{tenant_sql})')
                setup.append(f'INSERT INTO mall4cloud_rbac.user_role(user_id,role_id) VALUES({a},{role_id})')
                permissions = ','.join(literal(p) for p in identity['permissions'])
                setup.append('INSERT INTO mall4cloud_rbac.role_menu(role_id,menu_id,menu_permission_id) '
                             f'SELECT {role_id},menu_id,menu_permission_id FROM mall4cloud_rbac.menu_permission '
                             f'WHERE biz_type={system} AND permission IN({permissions})')
        for rid in (review, race_review, fail_review):
            setup.append('INSERT INTO mall4cloud_product.consumer_review(review_id,order_item_id,user_id,spu_id,'
                         'shop_id,rating,content,anonymous,nickname_snapshot,status,created_at,append_deadline,version) '
                         f'VALUES({rid},{rid},{base+50},{base+999},{shop},5,' + literal(run + ' synthetic audit')
                         + ",1,'synthetic','APPROVED',UTC_TIMESTAMP(3),DATE_ADD(UTC_TIMESTAMP(3),INTERVAL 1 DAY),1)")
        sql(';'.join(setup) + ';COMMIT;')
        check('six-isolated-identities-created', sql('SELECT COUNT(*) FROM mall4cloud_auth.auth_account WHERE uid IN('
              + ','.join(str(i['uid']) for i in identities) + ')') == '6')
        for identity in identities:
            login(identity)

        original_key = run + '_concurrent'
        with concurrent.futures.ThreadPoolExecutor(max_workers=4) as pool:
            futures = [pool.submit(reply, 'same-key-' + str(i), review, 'first synthetic reply', 1, original_key)
                       for i in range(4)]
            results = [future.result() for future in futures]
        check('concurrent-replays-return-version-two', all(row['version'] == 2 for row in results))
        check('one-reply-history-and-completed-claim', counts(review) == ['2', 'first synthetic reply', '1', '1', '0'])
        reply('changed-text-conflict', review, 'changed synthetic reply', 1, original_key,
              expected=409, code='IDEMPOTENCY_CONFLICT')
        reply('changed-version-conflict', review, 'first synthetic reply', 2, original_key,
              expected=409, code='IDEMPOTENCY_CONFLICT')
        reply('stale-distinct-key', review, 'stale synthetic reply', 1, run + '_stale',
              expected=409, code='VERSION_CONFLICT')
        check('failed-cas-rolls-back-new-claim', counts(review) == ['2', 'first synthetic reply', '1', '1', '0'])

        for actor, status, code in (('foreign', 404, 'NOT_FOUND'), ('readonly', 403, 'FORBIDDEN'),
                                    ('consumer', 403, 'FORBIDDEN'), ('platform', 403, 'FORBIDDEN')):
            reply('denied-' + actor, review, 'first synthetic reply', 1, original_key,
                  actor=actor, expected=status, code=code)
        check('denied-replay-has-no-ledger-or-history-side-effects', counts(review) ==
              ['2', 'first synthetic reply', '1', '1', '0'])
        reply('peer-same-key-independent-scope', review, 'peer later reply', 2, original_key, actor='peer')
        replay = reply('old-key-returns-current-projection', review, 'first synthetic reply', 1, original_key)
        check('old-key-does-not-overwrite-later-reply', replay['version'] == 3 and replay['merchantReply'] == 'peer later reply')
        reply('legacy-no-header', review, 'legacy synthetic reply', 3, None)
        check('legacy-has-no-fabricated-claim', counts(review) == ['4', 'legacy synthetic reply', '3', '2', '0'])
        sql("UPDATE mall4cloud_product.consumer_review SET status='PENDING' WHERE review_id=" + str(review))
        reply('pending-row-cannot-replay', review, 'first synthetic reply', 1, original_key,
              expected=404, code='NOT_FOUND')
        sql("UPDATE mall4cloud_product.consumer_review SET status='APPROVED' WHERE review_id=" + str(review))

        # Distinct keys with one observed version serialize at the actual review row lock.
        with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
            def cas_request(index):
                path = '/mall4cloud_product/m/reviews/' + str(race_review) + '/reply'
                headers = {'Authorization': tokens['writer'], 'Content-Type': 'application/json',
                           'Idempotency-Key': run + '_race_' + str(index)}
                request = Request('http://127.0.0.1:8000' + path, method='POST', headers=headers,
                                  data=json.dumps({'reply': 'race reply', 'version': 1}).encode())
                try:
                    response = urlopen(request, timeout=35)
                except HTTPError as error:
                    response = error
                with response:
                    status, value = response.status, json.load(response)
                with lock:
                    report['requests'].append({'name': 'distinct-key-race-' + str(index),
                                               'httpStatus': status, 'code': value.get('code')})
                return status, value.get('code')
            race = list(pool.map(cas_request, (0, 1)))
        check('distinct-key-cas-one-winner', sorted(race) == [(200, '00000'), (409, 'VERSION_CONFLICT')])
        check('distinct-key-loser-claim-rolled-back', counts(race_review) == ['2', 'race reply', '1', '1', '0'])

        if args.inject_rollback_failures:
            # Both triggers abort only this run's dedicated review, never another actor's row.
            for name, timing, table, predicate, key in (
                (trigger_history, 'INSERT', 'consumer_review_moderation_history',
                 "NEW.action='MERCHANT_REPLY'", run + '_fail_history'),
                (trigger_complete, 'UPDATE', 'consumer_review_merchant_reply_operation',
                 "NEW.status='COMPLETED'", run + '_fail_complete'),
            ):
                sql('USE mall4cloud_product;\nDELIMITER $$\nCREATE TRIGGER ' + name + ' BEFORE ' + timing
                    + ' ON ' + table + ' FOR EACH ROW BEGIN IF NEW.review_id=' + str(fail_review)
                    + ' AND ' + predicate + " THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='synthetic reply rollback audit';"
                    ' END IF; END$$\nDELIMITER ;\n')
                try:
                    reply(name + '-failure', fail_review, 'must rollback', 1, key,
                          expected=500, code='A00005')
                    check(name + '-all-three-writes-rolled-back', counts(fail_review) == ['1', '', '0', '0', '0'])
                finally:
                    sql('DROP TRIGGER IF EXISTS mall4cloud_product.' + name)
                recovered = reply(name + '-original-key-after-rollback', fail_review, 'must rollback', 1, key)
                check(name + '-original-key-recoverable', recovered['version'] == 2)
                # Reset only this dedicated synthetic fixture before the second failure boundary.
                sql('START TRANSACTION; DELETE FROM mall4cloud_product.consumer_review_merchant_reply_operation '
                    'WHERE review_id=' + str(fail_review) + '; DELETE FROM mall4cloud_product.consumer_review_moderation_history '
                    'WHERE review_id=' + str(fail_review) + '; UPDATE mall4cloud_product.consumer_review '
                    "SET version=1,merchant_reply=NULL,merchant_replied_by=NULL,merchant_replied_at=NULL WHERE review_id="
                    + str(fail_review) + '; COMMIT;')
        else:
            report['rollbackInjection'] = 'NOT_RUN (requires --inject-rollback-failures)'
        if args.restart_backend:
            restart_and_verify()
        report['result'] = 'PASS'
    except Exception as error:
        report['result'] = 'FAILED'
        report['failure'] = str(error) if isinstance(error, RuntimeError) else type(error).__name__
        if report['restartVerification'] == 'RUNNING':
            report['restartVerification'] = 'FAILED'
    finally:
        try:
            drop_triggers()
            report['scopedTriggersRemoved'] = True
        except Exception:
            report['result'] = 'FAILED'
            report['triggerCleanupPending'] = True
        if not state['setupAttempted'] and report.get('scopedTriggersRemoved'):
            state['cleanupDone'] = True
        for name, token in tokens.items():
            try:
                call('logout-' + name, 'POST', '/mall4cloud_auth/login_out', {}, token)
            except Exception:
                report['result'] = 'FAILED'
                report['logoutCleanupPending'] = True
        if state['setupAttempted']:
            try:
                actors = ','.join(str(i['actor']) for i in identities)
                uids = ','.join(str(i['uid']) for i in identities)
                roles = ','.join(str(i['roleId']) for i in identities)
                principals = ','.join(literal(i['principal']) for i in identities)
                # No global truncates or non-fixture predicates. FK children are removed first.
                sql('SET SESSION innodb_lock_wait_timeout=10; START TRANSACTION; '
                    'DELETE FROM mall4cloud_product.consumer_review_merchant_reply_operation WHERE review_id IN('
                    + review_ids + '); DELETE FROM mall4cloud_product.consumer_review_moderation_history WHERE review_id IN('
                    + review_ids + '); DELETE FROM mall4cloud_product.consumer_review WHERE review_id IN(' + review_ids
                    + ') AND content=' + literal(run + ' synthetic audit') + '; '
                    'DELETE FROM mall4cloud_rbac.user_role WHERE user_id IN(' + actors + ') AND role_id IN(' + roles + '); '
                    'DELETE FROM mall4cloud_rbac.role_menu WHERE role_id IN(' + roles + '); '
                    'DELETE FROM mall4cloud_rbac.role WHERE role_id IN(' + roles + ') AND remark=\'isolated reply audit\'; '
                    'DELETE FROM mall4cloud_rbac.user_permission_version WHERE user_id IN(' + actors + '); '
                    'DELETE FROM mall4cloud_auth.auth_account WHERE uid IN(' + uids + ') AND username IN(' + principals + '); '
                    'DELETE FROM mall4cloud_multishop.shop_user WHERE shop_user_id IN(' + actors + ") AND code=CONCAT('REPLY-TEST-',shop_user_id); "
                    'DELETE FROM mall4cloud_platform.sys_user WHERE sys_user_id IN(' + actors + ") AND code=CONCAT('REPLY-TEST-',sys_user_id); "
                    'DELETE FROM mall4cloud_user.user WHERE user_id=' + str(base + 50) + ' AND nick_name='
                    + literal(run) + '; COMMIT;')
                check('fixture-reviews-removed', sql('SELECT COUNT(*) FROM mall4cloud_product.consumer_review '
                      'WHERE review_id IN(' + review_ids + ')') == '0')
                check('fixture-auth-identities-removed', sql('SELECT COUNT(*) FROM mall4cloud_auth.auth_account '
                      'WHERE uid IN(' + uids + ')') == '0')
                state['cleanupDone'] = True
            except Exception:
                report['result'] = 'FAILED'
                report['fixtureCleanupPending'] = True
        save()
        report['journal'] = str(journal)
        report_path.write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    print(json.dumps({'result': report['result'], 'assertions': len(report['checks']),
                      'failure': report.get('failure'), 'cleanupDone': state['cleanupDone'],
                      'restartVerification': report['restartVerification'],
                      'report': str(report_path)}, ensure_ascii=False))
    return 0 if report['result'] == 'PASS' else 1


if __name__ == '__main__':
    raise SystemExit(main())
