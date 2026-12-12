"""Real local inspection-file/Seata audit using isolated synthetic order fixtures.

Requires explicit fixture opt-in. No payment attempt is created: fixture payment IDs
are random and absent from the payment service. A fixture-scoped payment INSERT
trigger provides an additional fail-closed guard. All temporary triggers and fixture
rows are removed on completion; unresolved global work is preserved for recovery.
Credentials, tokens, signed URLs and source customer data are never written to reports.
"""
import argparse
import base64
import concurrent.futures
import datetime
import hashlib
import json
import pathlib
import re
import subprocess
import sys
import time
import uuid
from urllib.error import HTTPError
from urllib.parse import urlsplit, urlunsplit
from urllib.request import Request, urlopen

ROOT = pathlib.Path(__file__).resolve().parents[3]
RUNTIME = ROOT / 'infra/local/.runtime'
sys.path.insert(0, str(ROOT / 'docs/api/tools'))
from probe_http_contract import find_operation, validate_response


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--run-fixtures', action='store_true')
    parser.add_argument('--inject-rollback-failures', action='store_true')
    args = parser.parse_args()
    if not args.run_fixtures:
        parser.error('--run-fixtures is required; creates and removes isolated local fixtures.')
    config = {}
    for path in (ROOT / '.env.example', ROOT / '.env'):
        for line in path.read_text(encoding='utf-8-sig').splitlines():
            if '=' in line and not line.lstrip().startswith('#'):
                key, value = line.split('=', 1)
                config[key.strip()] = value.strip().strip('"').strip("'")
    suffix = uuid.uuid4().hex[:12]
    run = 'inspection_' + suffix
    base = 8_600_000_000_000_000 + uuid.uuid4().int % 100_000_000_000
    shop, foreign_shop = int(config['MORROW_DEMO_SHOP_ID']), int(config['MORROW_TEST_SHOP_ID'])
    identities = []
    for offset, name, system, tenant, grants in (
        (0, 'writer', 1, shop, ('aftersale:read', 'aftersale:inspect')),
        (10, 'readonly', 1, shop, ('aftersale:read',)),
        (20, 'foreign', 1, foreign_shop, ('aftersale:read', 'aftersale:inspect')),
        (30, 'consumer', 0, None, ()),
    ):
        identities.append({'actor': base + offset, 'uid': base + offset + 1, 'role': base + offset + 2,
                           'name': name, 'sysType': system, 'tenant': tenant, 'grants': grants,
                           'principal': ('199' + str(uuid.uuid4().int % 100_000_000).zfill(8))
                           if system == 0 else 'mi_' + suffix[:8] + '_' + name[:2]})
    actors = {row['name']: row for row in identities}
    cases = {}
    for offset, name in ((100, 'success'), (200, 'rollback')):
        cases[name] = {'order': base + offset, 'after': base + offset + 1, 'item': base + offset + 2,
                       'trade': base + offset + 3, 'group': str(uuid.uuid4()), 'attempt': str(uuid.uuid4())}
    after_ids = ','.join(str(row['after']) for row in cases.values())
    order_ids = ','.join(str(row['order']) for row in cases.values())
    item_ids = ','.join(str(row['item']) for row in cases.values())
    trigger_gate = 'morrow_inspect_gate_' + suffix
    trigger_failure = 'morrow_inspect_fail_' + suffix
    trigger_payment = 'morrow_inspect_pay_' + suffix
    state = {'runId': run, 'identities': identities, 'cases': cases, 'files': [], 'setupAttempted': False,
             'cleanupDone': False, 'triggers': [trigger_gate, trigger_failure, trigger_payment]}
    report = {'time': datetime.datetime.now(datetime.timezone.utc).isoformat(), 'result': 'RUNNING',
              'checks': [], 'requests': [], 'financialOperations': False,
              'rollbackInjection': args.inject_rollback_failures}
    RUNTIME.mkdir(parents=True, exist_ok=True)
    journal = RUNTIME / (run + '-state.json')
    report_path = RUNTIME / 'inspection-evidence-report.json'
    compose = ['docker', 'compose', '--env-file', str(ROOT / '.env'), '-f', str(ROOT / 'infra/local/docker-compose.yml')]
    tokens = {}
    spec = json.loads((ROOT / 'docs/api/openapi-v1.json').read_text(encoding='utf-8'))
    png = base64.b64decode('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAAC0lEQVR4nGP4DwQACfsD/fteaysAAAAASUVORK5CYII=')
    png_hash = hashlib.sha256(png).hexdigest()

    def save():
        journal.write_text(json.dumps(state, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')

    def check(name, value):
        report['checks'].append({'name': name, 'passed': bool(value)})
        if not value:
            raise RuntimeError(name)

    def sql(query):
        result = subprocess.run(compose + ['exec', '-T', 'mysql', 'sh', '-c',
            'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql --default-character-set=utf8mb4 --raw -N -B -uroot'],
            input=query, capture_output=True, text=True, encoding='utf-8', errors='replace', timeout=40)
        if result.returncode:
            code = re.search(r'ERROR ([0-9]+) \(([0-9A-Z]+)\)', result.stderr)
            column = re.search(r"Data too long for column '([a-zA-Z0-9_]+)'", result.stderr)
            raise RuntimeError('Fixture SQL failed: ' + ('/'.join(code.groups()) if code else 'transport')
                               + (' column=' + column.group(1) if column else ''))
        return result.stdout.strip()

    def lit(value):
        return '(CONVERT(0x' + str(value).encode('utf-8').hex() + ' USING utf8mb4) COLLATE utf8mb4_general_ci)'

    def poll(name, read, accepted, seconds=90):
        deadline = time.monotonic() + seconds
        while True:
            value = read()
            if accepted(value):
                check(name, True)
                return value
            if time.monotonic() >= deadline:
                raise RuntimeError(name + ': timed out; retain original IDs and keys')
            time.sleep(1)

    def call(name, method, path, body=None, actor='writer', key=None, expected=200, code='00000', operation=None):
        headers = {'Content-Type': 'application/json', 'locale': 'zh_CN'}
        if actor is not None:
            headers['Authorization'] = tokens[actor]
        if key is not None:
            headers['Idempotency-Key'] = key
        request = Request('http://127.0.0.1:8000' + path, method=method, headers=headers,
                          data=None if body is None else json.dumps(body, ensure_ascii=False).encode('utf-8'))
        try:
            response = urlopen(request, timeout=50)
        except HTTPError as error:
            response = error
        except (OSError, TimeoutError):
            raise RuntimeError(name + ': transport result unknown; preserve original intent')
        try:
            with response:
                status, envelope = response.status, json.load(response)
        except (ValueError, OSError):
            raise RuntimeError(name + ': invalid HTTP envelope; preserve original intent')
        report['requests'].append({'name': name, 'httpStatus': status, 'code': envelope.get('code')})
        check(name + ':status', status == expected)
        check(name + ':code', envelope.get('code') == code)
        if operation:
            schema_errors = validate_response(spec, find_operation(spec, operation)[2], status, envelope)
            if schema_errors:
                # Validator returns field paths, never response values or signed URLs.
                report.setdefault('schemaFailures', []).append({'name': name, 'paths': schema_errors})
            check(name + ':schema', not schema_errors)
        return envelope.get('data')

    def clone(table, predicate, overrides):
        columns = sql("SELECT column_name FROM information_schema.columns WHERE table_schema='mall4cloud_order' "
                      'AND table_name=' + lit(table) + " AND extra NOT LIKE '%GENERATED%' ORDER BY ordinal_position").splitlines()
        check('clone-columns-' + table, bool(columns) and set(overrides).issubset(columns))
        cols = ','.join('`' + col + '`' for col in columns)
        values = ','.join(overrides.get(col, '`' + col + '`') for col in columns)
        return 'INSERT INTO mall4cloud_order.`' + table + '`(' + cols + ') SELECT ' + values + \
               ' FROM mall4cloud_order.`' + table + '` WHERE ' + predicate + ' LIMIT 1'

    def upload(name, case, actor='writer', scene='AFTERSALE_INSPECTION', complete=True):
        request = {'scene': scene, 'fileName': run + '_' + name + '.png', 'contentType': 'image/png',
                   'size': len(png), 'sha256': png_hash}
        if scene == 'AFTERSALE_INSPECTION':
            request['contextId'] = str(case['after'])
        ticket = call(name + '-ticket', 'POST', '/mall4cloud_biz/a/files/upload-ticket', request, actor,
                      operation='FILE-001')
        file = {'fileId': str(ticket['fileId']), 'name': name, 'actor': actor,
                'completeKey': run + '_file_' + name, 'sha256': png_hash}
        state['files'].append(file)
        save()
        if not complete:
            return file
        parts = urlsplit(ticket['uploadUrl'])
        check(name + '-local-signed-upload-only', parts.hostname in ('localhost', '127.0.0.1')
              and parts.scheme in ('http', 'https') and not parts.username)
        headers = dict(ticket.get('headers') or {})
        check(name + '-no-extra-credentials', not any(k.lower() in ('authorization', 'cookie') for k in headers))
        headers['Content-Type'] = 'image/png'
        try:
            with urlopen(Request(ticket['uploadUrl'], data=png, method='PUT', headers=headers), timeout=35) as response:
                check(name + '-real-minio-put', 200 <= response.status < 300)
        except (HTTPError, OSError):
            raise RuntimeError(name + ': signed upload failed (URL redacted)')
        call(name + '-complete', 'POST', '/mall4cloud_biz/a/files/' + file['fileId'] + '/complete',
             {'sha256': png_hash}, actor, file['completeKey'], operation='FILE-002')
        info = poll(name + '-scanned-ready', lambda: call(name + '-metadata', 'GET',
                    '/mall4cloud_biz/a/files/' + file['fileId'], actor=actor, operation='FILE-003'),
                    lambda row: row['status'] in ('READY', 'REJECTED'), seconds=180)
        check(name + '-clean-ready', info['status'] == 'READY')
        scan = sql('SELECT status,scan_state,private_file FROM mall4cloud_biz.morrow_file_asset WHERE file_id=' + file['fileId']).split('\t')
        check(name + '-real-scanner-clean', scan == ['READY', 'CLEAN', '1'])
        return file

    def inspection(case, files):
        return {'received': True, 'resellable': False, 'receivedQuantities': [
            {'orderItemId': str(case['item']), 'quantity': case['quantity'], 'resellableQuantity': 0}],
            'evidenceFileIds': [row['fileId'] for row in files], 'remark': 'isolated inspection audit', 'version': 1}

    def inspect(name, case, files, key, actor='writer', expected=200, code='00000', body=None):
        return call(name, 'POST', '/mall4cloud_order/m/aftersales/' + str(case['after']) + '/inspect',
                    inspection(case, files) if body is None else body, actor, key, expected, code, 'M-AFTER-04')

    def refs(file):
        return sql('SELECT COUNT(*) FROM mall4cloud_biz.morrow_file_reference WHERE file_id=' + file['fileId'] +
                   ' AND released_at IS NULL')

    def undo():
        return sql('SELECT (SELECT COUNT(*) FROM mall4cloud_order.undo_log)+(SELECT COUNT(*) FROM mall4cloud_biz.undo_log)')

    def original_fingerprint():
        # Only hashes leave MySQL; source rows and customer fields are not copied to reports.
        return sql("SELECT (SELECT CONCAT_WS(':',COUNT(*),COALESCE(BIT_XOR(CRC32(CONCAT_WS('|',stock_id,stock,actual_stock,lock_stock,version))),0)) "
                   "FROM mall4cloud_product.sku_stock),"
                   "(SELECT CONCAT_WS(':',COUNT(*),COALESCE(BIT_XOR(CRC32(CONCAT_WS('|',attempt_id,status,paid_fee,update_time))),0)) "
                   "FROM mall4cloud_payment.checkout_payment_attempt),"
                   "(SELECT CONCAT_WS(':',COUNT(*),COALESCE(BIT_XOR(CRC32(CONCAT_WS('|',refund_id,status,version,update_time))),0)) "
                   "FROM mall4cloud_payment.checkout_aftersale_refund),"
                   "(SELECT SHA2(CONCAT_WS('|',status,version,refund_id,refund_authorization_id,update_time),256) "
                   "FROM mall4cloud_order.order_aftersale WHERE aftersale_id=501),"
                   "(SELECT SHA2(CONCAT_WS('|',status,version,total,update_time),256) FROM mall4cloud_order.`order` WHERE order_id=1568693984)")

    def drop_trigger(schema, name):
        sql('DROP TRIGGER IF EXISTS ' + schema + '.' + name)

    save()
    fingerprint = None
    try:
        check('known-local-demo-shop', shop == 9910000000001 and foreign_shop != shop)
        check('source-return-is-completed', sql("SELECT COUNT(*) FROM mall4cloud_order.order_aftersale WHERE "
              "aftersale_id=501 AND order_id=1568693984 AND type='RETURN_REFUND' AND status='COMPLETED'") == '1')
        poll('no-preexisting-order-biz-undo', undo, lambda value: value == '0')
        fingerprint = original_fingerprint()
        source = sql('SELECT i.order_item_id,i.quantity FROM mall4cloud_order.order_aftersale_item i '
                     'WHERE aftersale_id=501 ORDER BY order_item_id LIMIT 1').split('\t')
        source_item, quantity = int(source[0]), int(source[1])
        source_group, source_trade = sql('SELECT pg.payment_group_id,pg.trade_id FROM mall4cloud_order.checkout_payment_group pg '
            'JOIN mall4cloud_order.checkout_payment_group_order pgo ON pgo.payment_group_id=pg.payment_group_id '
            'WHERE pgo.order_id=1568693984 AND pgo.active=1 ORDER BY pg.create_time DESC LIMIT 1').split('\t')
        # Allocate ordinary adjacent item IDs; huge actor IDs must not push this
        # AUTO_INCREMENT table into an artificial quadrillion-sized range.
        first_item = int(sql('SELECT COALESCE(MAX(order_item_id),0)+1 FROM mall4cloud_order.order_item'))
        for index, case in enumerate(cases.values()):
            case['item'] = first_item + index
        item_ids = ','.join(str(case['item']) for case in cases.values())
        check('fixture-primary-id-space-unused', sql('SELECT '
            '(SELECT COUNT(*) FROM mall4cloud_order.`order` WHERE order_id IN(' + order_ids + '))+'
            '(SELECT COUNT(*) FROM mall4cloud_order.order_aftersale WHERE aftersale_id IN(' + after_ids + '))+'
            '(SELECT COUNT(*) FROM mall4cloud_auth.auth_account WHERE uid IN('
            + ','.join(str(actor['uid']) for actor in identities) + '))') == '0')
        state['setupAttempted'] = True
        save()
        setup = ['START TRANSACTION']
        for actor in identities:
            aid, uid, role = actor['actor'], actor['uid'], actor['role']
            principal, tenant, system = lit(actor['principal']), actor['tenant'], actor['sysType']
            if system == 1:
                setup.append('INSERT INTO mall4cloud_multishop.shop_user(shop_user_id,shop_id,nick_name,code,has_account) '
                             f"VALUES({aid},{tenant},{principal},'INSPECT-TEST-{aid}',1)")
                password_source = 'uid=' + config['MORROW_DEMO_SHOP_AUTH_UID']
            else:
                setup.append(f'INSERT INTO mall4cloud_user.user(user_id,nick_name,status) VALUES({aid},' + lit(run) + ',1)')
                password_source = 'sys_type=0 AND user_id=' + config['MORROW_TEST_USER_ID']
            tenant_sql = 'NULL' if tenant is None else str(tenant)
            setup.append('INSERT INTO mall4cloud_auth.auth_account(uid,username,password,create_ip,status,sys_type,user_id,tenant_id,is_admin) '
                         f"SELECT {uid},{principal},password,'127.0.0.1',1,{system},{aid},{tenant_sql},0 FROM "
                         'mall4cloud_auth.auth_account WHERE ' + password_source + ' LIMIT 1')
            if system == 1:
                setup.extend([f'INSERT INTO mall4cloud_rbac.role(role_id,role_name,remark,create_user_id,biz_type,tenant_id) '
                    f"VALUES({role},{principal},'isolated inspection audit',{aid},1,{tenant})",
                    f'INSERT INTO mall4cloud_rbac.user_role(user_id,role_id) VALUES({aid},{role})',
                    f'INSERT INTO mall4cloud_rbac.role_menu(role_id,menu_id,menu_permission_id) SELECT {role},menu_id,menu_permission_id '
                    'FROM mall4cloud_rbac.menu_permission WHERE biz_type=1 AND permission IN('
                    + ','.join(lit(p) for p in actor['grants']) + ')'])
        buyer = str(actors['consumer']['actor'])
        for name, case in cases.items():
            case['quantity'] = quantity
            case['inspectKey'] = run + '_' + name
            oid, after, item, trade = map(str, (case['order'], case['after'], case['item'], case['trade']))
            setup.extend([
                clone('order', 'order_id=1568693984', {'order_id': oid, 'user_id': buyer, 'version': '1', 'status': '5'}),
                clone('order_item', 'order_item_id=' + str(source_item), {'order_item_id': item, 'order_id': oid, 'user_id': buyer}),
                clone('order_settlement_snapshot', 'order_id=1568693984', {'order_id': oid, 'user_id': buyer}),
                clone('order_item_settlement_snapshot', 'order_item_id=' + str(source_item),
                      {'order_item_id': item, 'order_id': oid, 'user_id': buyer}),
                clone('order_shipment', 'order_id=1568693984', {'order_id': oid, 'tracking_number': lit(run + '_' + name)}),
                clone('checkout_trade', 'trade_id=' + str(int(source_trade)),
                      {'trade_id': trade, 'user_id': buyer, 'active_payment_group_id': lit(case['group'])}),
                clone('checkout_payment_group', 'payment_group_id=' + lit(source_group),
                      {'payment_group_id': lit(case['group']), 'trade_id': trade, 'user_id': buyer,
                       'settlement_attempt_id': lit(case['attempt']), 'status': "'PAID'"}),
                clone('checkout_payment_group_order', 'order_id=1568693984 AND payment_group_id=' + lit(source_group),
                      {'payment_group_id': lit(case['group']), 'order_id': oid, 'active': '1'}),
                clone('order_aftersale', 'aftersale_id=501', {'aftersale_id': after, 'order_id': oid, 'user_id': buyer,
                      'status': "'RETURNING'", 'version': '1', 'description': lit(run), 'refund_id': 'NULL',
                      'refund_authorization_id': 'NULL', 'file_reference_id': 'NULL'}),
                clone('order_aftersale_item', 'aftersale_id=501 AND order_item_id=' + str(source_item),
                      {'aftersale_id': after, 'order_id': oid, 'order_item_id': item, 'user_id': buyer}),
            ])
            address = {'addrId': after, 'version': 1, 'consignee': 'synthetic inspector', 'mobile': '19900000000',
                       'provinceId': '61', 'cityId': '6101', 'areaId': '610116', 'province': '陕西省', 'city': '西安市',
                       'area': '长安区', 'addr': 'isolated synthetic fixture', 'isDefault': 0, 'postCode': '710000', 'unavailableReason': None}
            setup.append(clone('order_aftersale_return', 'aftersale_id=501', {'aftersale_id': after,
                'return_address_json': 'CAST(' + lit(json.dumps(address, ensure_ascii=False)) + ' AS JSON)',
                'inspection_received': 'NULL', 'inspection_resellable': 'NULL', 'inspection_json': 'NULL', 'inspected_at': 'NULL'}))
        sql(';'.join(setup) + ';COMMIT;')
        save()
        check('two-isolated-returning-fixtures-created', sql('SELECT COUNT(*) FROM mall4cloud_order.order_aftersale WHERE aftersale_id IN('
              + after_ids + ") AND status='RETURNING' AND description=" + lit(run)) == '2')
        for actor in identities:
            password = config['MORROW_TEST_PASSWORD' if actor['sysType'] == 0 else 'MORROW_DEMO_SHOP_PASSWORD']
            data = call('login-' + actor['name'], 'POST', '/mall4cloud_auth/ua/login',
                        {'principal': actor['principal'], 'credentials': password, 'sysType': actor['sysType']}, actor=None)
            tokens[actor['name']] = data['accessToken']
        success, rollback = cases['success'], cases['rollback']
        check('synthetic-attempts-absent-from-payment-service', sql('SELECT COUNT(*) FROM mall4cloud_payment.checkout_payment_attempt WHERE attempt_id IN('
              + ','.join(lit(case['attempt']) for case in cases.values()) + ')') == '0')
        sql('USE mall4cloud_payment;\nDELIMITER $$\nCREATE TRIGGER ' + trigger_payment +
            ' BEFORE INSERT ON checkout_aftersale_refund FOR EACH ROW BEGIN IF NEW.aftersale_id IN('
            + after_ids + ") THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='isolated inspection payment guard'; END IF; END$$\nDELIMITER ;\n")
        sql('USE mall4cloud_order;\nDELIMITER $$\nCREATE TRIGGER ' + trigger_gate +
            ' BEFORE UPDATE ON order_aftersale_refund_outbox FOR EACH ROW BEGIN IF OLD.business_key='
            + lit('aftersale:' + str(success['after'])) + " AND OLD.status='PENDING_GLOBAL' AND NEW.status='PENDING' THEN "
            "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='isolated lost afterCommit'; END IF; END$$\nDELIMITER ;\n")
        good = upload('good', success)
        other_context = upload('other_context', rollback)
        consumer_file = upload('consumer_evidence', success, actor='consumer', scene='AFTERSALE')
        pending = upload('pending', success, complete=False)
        ticket_body = {'scene': 'AFTERSALE_INSPECTION', 'contextId': str(success['after']), 'fileName': run + '.png',
                       'contentType': 'image/png', 'size': len(png), 'sha256': png_hash}
        call('foreign-shop-upload-denied', 'POST', '/mall4cloud_biz/a/files/upload-ticket', ticket_body,
             'foreign', expected=404, code='NOT_FOUND')
        call('consumer-inspection-scene-denied', 'POST', '/mall4cloud_biz/a/files/upload-ticket', ticket_body,
             'consumer', expected=403, code='FORBIDDEN')
        for name, actor, status, code in (('foreign', 'foreign', 404, 'NOT_FOUND'),
                ('readonly', 'readonly', 403, 'FORBIDDEN'), ('consumer', 'consumer', 403, 'FORBIDDEN')):
            inspect('denied-' + name, success, [good], run + '_deny_' + name, actor, status, code)
        inspect('wrong-aftersale-context', success, [other_context], run + '_wrong_context', expected=404, code='NOT_FOUND')
        inspect('consumer-file-cannot-be-merchant-evidence', success, [consumer_file], run + '_wrong_owner', expected=404, code='NOT_FOUND')
        inspect('unready-file-rejected', success, [pending], run + '_unready', expected=409, code='FILE_NOT_READY')
        duplicate = inspection(success, [good, good])
        inspect('duplicate-files-rejected', success, [], run + '_duplicate', expected=422, code='VALIDATION_FAILED', body=duplicate)
        check('denials-created-no-claims', all(refs(file) == '0' for file in state['files']))

        if args.inject_rollback_failures:
            sql('USE mall4cloud_order;\nDELIMITER $$\nCREATE TRIGGER ' + trigger_failure +
                ' BEFORE UPDATE ON order_aftersale FOR EACH ROW BEGIN IF OLD.aftersale_id=' + str(rollback['after']) +
                " AND OLD.status='RETURNING' AND NEW.status='REFUNDING' THEN DO SLEEP(4); "
                "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='isolated inspection postclaim failure'; END IF; END$$\nDELIMITER ;\n")
            try:
                with concurrent.futures.ThreadPoolExecutor(max_workers=1) as pool:
                    future = pool.submit(inspect, 'postclaim-local-failure', rollback, [other_context],
                                         rollback['inspectKey'], 'writer', 500, 'A00005')
                    observed_claim = False
                    while not future.done():
                        observed_claim = observed_claim or refs(other_context) == '1'
                        time.sleep(0.15)
                    future.result()
                check('remote-reference-was-present-before-order-failure', observed_claim)
                poll('remote-reference-rolled-back', lambda: refs(other_context), lambda value: value == '0')
                poll('rollback-cleared-order-biz-undo', undo, lambda value: value == '0')
                check('rollback-left-no-financial-intent', sql('SELECT '
                    '(SELECT COUNT(*) FROM mall4cloud_order.order_aftersale_refund_authorization WHERE aftersale_id='
                    + str(rollback['after']) + '),'
                    '(SELECT COUNT(*) FROM mall4cloud_order.order_aftersale_refund_outbox WHERE business_key='
                    + lit('aftersale:' + str(rollback['after'])) + '),'
                    '(SELECT COUNT(*) FROM mall4cloud_order.order_aftersale_return WHERE aftersale_id='
                    + str(rollback['after']) + ' AND inspection_received IS NOT NULL),'
                    '(SELECT COUNT(*) FROM mall4cloud_order.checkout_order_operation WHERE user_id='
                    + str(actors['writer']['actor']) + ' AND idempotency_key=' + lit(rollback['inspectKey']) + ')') == '0\t0\t0\t0')
                check('rollback-retained-original-state', sql('SELECT status,version FROM mall4cloud_order.order_aftersale WHERE aftersale_id='
                    + str(rollback['after'])) == 'RETURNING\t1')
            finally:
                drop_trigger('mall4cloud_order', trigger_failure)
        else:
            report['rollbackInjection'] = 'NOT_RUN (requires --inject-rollback-failures)'

        result = inspect('successful-inspection', success, [good], success['inspectKey'])
        check('inspection-advanced-once', result['version'] == 2 and result['status'] == 'REFUNDING')
        poll('successful-inspection-cleared-undo', undo, lambda value: value == '0')
        pending_row = sql('SELECT status,global_xid FROM mall4cloud_order.order_aftersale_refund_outbox WHERE business_key='
                          + lit('aftersale:' + str(success['after']))).split('\t')
        check('lost-afterCommit-left-real-global-gate', len(pending_row) == 2 and pending_row[0] == 'PENDING_GLOBAL'
              and pending_row[1] not in ('NULL', ''))
        state['committedXid'] = pending_row[1]
        save()
        poll('tc-terminal-session-purged', lambda: sql('SELECT COUNT(*) FROM mall4cloud_seata.global_table WHERE xid='
             + lit(state['committedXid'])), lambda value: value == '0')
        detail = call('merchant-private-detail', 'GET', '/mall4cloud_order/m/aftersales/' + str(success['after']), operation='M-AFTER-02')
        evidence = detail['inspectionEvidence']
        check('merchant-detail-real-private-evidence', len(evidence) == 1 and evidence[0]['fileId'] == good['fileId']
              and evidence[0]['status'] == 'READY' and bool(evidence[0]['url']))
        try:
            with urlopen(evidence[0]['url'], timeout=35) as response:
                check('signed-download-byte-hash', hashlib.sha256(response.read()).hexdigest() == png_hash)
            parts = urlsplit(evidence[0]['url'])
            try:
                unsigned = urlopen(urlunsplit((parts.scheme, parts.netloc, parts.path, '', '')), timeout=35)
            except HTTPError as error:
                unsigned = error
            with unsigned:
                check('anonymous-private-object-denied', unsigned.status in (401, 403, 404))
        except (HTTPError, OSError):
            raise RuntimeError('Private inspection download failed (URL redacted)')
        consumer = call('consumer-detail-omits-inspection-evidence', 'GET', '/mall4cloud_order/a/aftersales/'
                        + str(success['after']), actor='consumer', operation='AFTER-003')
        check('consumer-projection-has-no-merchant-files', 'inspectionEvidence' not in consumer)
        call('foreign-private-detail-denied', 'GET', '/mall4cloud_order/m/aftersales/' + str(success['after']),
             actor='foreign', expected=404, code='NOT_FOUND')
        call('referenced-file-delete-protected', 'DELETE', '/mall4cloud_biz/a/files/' + good['fileId'],
             expected=409, code='RESOURCE_IN_USE')
        call('uploader-metadata-after-inspection', 'GET', '/mall4cloud_biz/a/files/' + good['fileId'], operation='FILE-003')
        call('uploader-complete-replay-after-inspection', 'POST', '/mall4cloud_biz/a/files/' + good['fileId'] + '/complete',
             {'sha256': png_hash}, key=good['completeKey'], operation='FILE-002')
        replay = inspect('same-key-successful-replay', success, [good], success['inspectKey'])
        check('replay-kept-version-two', replay['version'] == 2)
        changed = inspection(success, [good]);changed['remark'] = 'changed body'
        inspect('same-key-changed-body-conflict', success, [good], success['inspectKey'],
                expected=409, code='IDEMPOTENCY_CONFLICT', body=changed)
        check('one-reference-authorization-outbox-event', refs(good) == '1' and sql('SELECT '
            '(SELECT COUNT(*) FROM mall4cloud_order.order_aftersale_refund_authorization WHERE aftersale_id=' + str(success['after']) + '),'
            '(SELECT COUNT(*) FROM mall4cloud_order.order_aftersale_refund_outbox WHERE business_key='
            + lit('aftersale:' + str(success['after'])) + '),'
            '(SELECT COUNT(*) FROM mall4cloud_order.order_aftersale_event WHERE aftersale_id=' + str(success['after'])
            + " AND code='RETURN_INSPECTED')") == '1\t1\t1')
        # No request/hook is retried here: only the scheduled Finished + durable-witness
        # recovery can release this row after the scoped lost-hook trigger is removed.
        drop_trigger('mall4cloud_order', trigger_gate)
        sql('UPDATE mall4cloud_order.order_aftersale_refund_outbox SET next_attempt_at=UTC_TIMESTAMP(3) WHERE business_key='
            + lit('aftersale:' + str(success['after'])))
        recovered = poll('finished-witness-releases-gate-through-real-proxy', lambda: sql(
            'SELECT status,COALESCE(global_xid,\'CLEARED\') FROM mall4cloud_order.order_aftersale_refund_outbox WHERE business_key='
            + lit('aftersale:' + str(success['after']))), lambda value: value in ('UNKNOWN\tCLEARED', 'PENDING\tCLEARED'))
        check('finished-witness-cleared-original-xid', recovered in ('UNKNOWN\tCLEARED', 'PENDING\tCLEARED'))
        check('no-payment-refund-created', sql('SELECT COUNT(*) FROM mall4cloud_payment.checkout_aftersale_refund WHERE aftersale_id IN('
              + after_ids + ')') == '0')
        check('original-stock-payment-and-source-rows-unchanged', original_fingerprint() == fingerprint)
        report['result'] = 'PASS'
    except Exception as error:
        report['result'] = 'FAILED'
        report['failure'] = str(error) if isinstance(error, RuntimeError) else type(error).__name__
    finally:
        for schema, name in (('mall4cloud_order', trigger_failure), ('mall4cloud_order', trigger_gate)):
            try:
                drop_trigger(schema, name)
            except Exception:
                report['result'] = 'FAILED';report['triggerCleanupPending'] = True
        if state['setupAttempted']:
            try:
                poll('cleanup-waits-for-seata-undo', undo, lambda value: value == '0')
                # Never delete a row while its original global transaction is undecided.
                check('cleanup-no-active-fixture-global-session', sql("SELECT COUNT(*) FROM mall4cloud_seata.global_table "
                    "WHERE transaction_name='morrow-merchant-aftersale-inspection'") == '0')
                sql('START TRANSACTION; DELETE FROM mall4cloud_order.order_aftersale_refund_outbox WHERE business_key IN('
                    + ','.join(lit('aftersale:' + str(case['after'])) for case in cases.values()) + '); '
                    'DELETE FROM mall4cloud_order.order_aftersale_refund_authorization WHERE aftersale_id IN(' + after_ids + '); '
                    'DELETE FROM mall4cloud_order.order_aftersale_event WHERE aftersale_id IN(' + after_ids + '); '
                    'DELETE FROM mall4cloud_order.order_aftersale_file WHERE aftersale_id IN(' + after_ids + '); '
                    'DELETE FROM mall4cloud_order.order_aftersale_return WHERE aftersale_id IN(' + after_ids + '); '
                    'DELETE FROM mall4cloud_order.order_aftersale_item WHERE aftersale_id IN(' + after_ids + '); '
                    'DELETE FROM mall4cloud_order.order_item_refund_ledger WHERE aftersale_id IN(' + after_ids + '); '
                    'DELETE FROM mall4cloud_order.order_aftersale WHERE aftersale_id IN(' + after_ids + ') AND description=' + lit(run) + '; '
                    'DELETE FROM mall4cloud_order.order_aftersale_fulfillment_guard WHERE order_id IN(' + order_ids + '); '
                    'DELETE FROM mall4cloud_order.checkout_order_operation WHERE user_id=' + str(actors['writer']['actor']) + '; '
                    'DELETE FROM mall4cloud_order.checkout_payment_group_order WHERE order_id IN(' + order_ids + '); '
                    'DELETE FROM mall4cloud_order.checkout_payment_group WHERE payment_group_id IN('
                    + ','.join(lit(case['group']) for case in cases.values()) + '); '
                    'DELETE FROM mall4cloud_order.checkout_trade WHERE trade_id IN('
                    + ','.join(str(case['trade']) for case in cases.values()) + '); '
                    'DELETE FROM mall4cloud_order.order_item_settlement_snapshot WHERE order_item_id IN(' + item_ids
                    + ') AND order_id IN(' + order_ids + '); '
                    'DELETE FROM mall4cloud_order.order_settlement_snapshot WHERE order_id IN(' + order_ids + '); '
                    'DELETE FROM mall4cloud_order.order_shipment WHERE order_id IN(' + order_ids + '); '
                    'DELETE FROM mall4cloud_order.order_item WHERE order_item_id IN(' + item_ids
                    + ') AND order_id IN(' + order_ids + '); '
                    'DELETE FROM mall4cloud_order.`order` WHERE order_id IN(' + order_ids + '); '
                    'DELETE FROM mall4cloud_biz.morrow_file_reference WHERE reference_type=\'ORDER_AFTERSALE_INSPECTION\' '
                    'AND reference_id IN(' + ','.join(lit(case['after']) for case in cases.values()) + '); COMMIT;')
                for file in state['files']:
                    call('cleanup-file-' + file['name'], 'DELETE', '/mall4cloud_biz/a/files/' + file['fileId'], actor=file['actor'])
                if state['files']:
                    ids = ','.join(file['fileId'] for file in state['files'])
                    check('all-fixture-files-deleted', sql('SELECT COUNT(*) FROM mall4cloud_biz.morrow_file_asset WHERE file_id IN('
                        + ids + ') AND deleted_at IS NULL') == '0')
                    sql('DELETE FROM mall4cloud_biz.morrow_file_asset WHERE file_id IN(' + ids + ') AND deleted_at IS NOT NULL')
                state['recordsCleaned'] = True
            except Exception:
                report['result'] = 'FAILED';report['fixtureCleanupPending'] = True
        for actor, token in tokens.items():
            try:
                call('logout-' + actor, 'POST', '/mall4cloud_auth/login_out', {}, actor=actor)
            except Exception:
                report['result'] = 'FAILED';report['logoutCleanupPending'] = True
        if state.get('recordsCleaned'):
            try:
                aid_list = ','.join(str(actor['actor']) for actor in identities)
                uid_list = ','.join(str(actor['uid']) for actor in identities)
                role_list = ','.join(str(actor['role']) for actor in identities if actor['sysType'] == 1)
                sql('START TRANSACTION; DELETE FROM mall4cloud_rbac.user_role WHERE user_id IN(' + aid_list + ') AND role_id IN(' + role_list + '); '
                    'DELETE FROM mall4cloud_rbac.role_menu WHERE role_id IN(' + role_list + '); '
                    "DELETE FROM mall4cloud_rbac.role WHERE role_id IN(" + role_list + ") AND remark='isolated inspection audit'; "
                    'DELETE FROM mall4cloud_rbac.user_permission_version WHERE user_id IN(' + aid_list + '); '
                    'DELETE FROM mall4cloud_auth.auth_account WHERE uid IN(' + uid_list + '); '
                    'DELETE FROM mall4cloud_multishop.shop_user WHERE shop_user_id IN(' + aid_list + ") AND code=CONCAT('INSPECT-TEST-',shop_user_id); "
                    'DELETE FROM mall4cloud_user.user WHERE user_id=' + str(actors['consumer']['actor']) + ' AND nick_name=' + lit(run) + '; COMMIT;')
                check('synthetic-identity-and-aftersale-rows-cleaned', sql('SELECT '
                    '(SELECT COUNT(*) FROM mall4cloud_auth.auth_account WHERE uid IN(' + uid_list + ')),'
                    '(SELECT COUNT(*) FROM mall4cloud_order.order_aftersale WHERE aftersale_id IN(' + after_ids + '))') == '0\t0')
                state['cleanupDone'] = True
            except Exception:
                report['result'] = 'FAILED';report['identityCleanupPending'] = True
        try:
            drop_trigger('mall4cloud_payment', trigger_payment)
            check('scoped-triggers-removed', sql('SELECT COUNT(*) FROM information_schema.triggers WHERE trigger_name IN('
                  + ','.join(lit(name) for name in state['triggers']) + ')') == '0')
            if fingerprint is not None:
                check('final-original-financial-and-stock-state-unchanged', original_fingerprint() == fingerprint)
        except Exception:
            report['result'] = 'FAILED';report['triggerOrOriginalStateCheckFailed'] = True
        save()
        report['journal'] = str(journal)
        report_path.write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    print(json.dumps({'result': report['result'], 'assertions': len(report['checks']), 'failure': report.get('failure'),
                      'cleanupDone': state['cleanupDone'], 'report': str(report_path)}, ensure_ascii=False))
    return 0 if report['result'] == 'PASS' else 1


if __name__ == '__main__':
    raise SystemExit(main())
