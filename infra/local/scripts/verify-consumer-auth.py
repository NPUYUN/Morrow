"""Local synthetic auth verification; no carrier SMS, production legal text or user credentials."""
import argparse
import base64
import hashlib
import json
import os
import re
import socket
import subprocess
import time
import uuid
from datetime import datetime, timezone
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import Request, urlopen

from cryptography.hazmat.primitives.ciphers.aead import AESGCM

ROOT = Path(__file__).resolve().parents[3]
RUNTIME = ROOT / 'infra/local/.runtime'
STATE = RUNTIME / 'consumer-auth-state.json'
REPORT = RUNTIME / 'consumer-auth-report.json'
BASE = 'http://127.0.0.1:5180/api'
AUTH = 'http://127.0.0.1:9101'
KEYS = ['site.publicConfig', 'site.agreementVersion', 'site.privacyVersion',
        'site.document.TERMS', 'site.document.PRIVACY']


def recover_interrupted_reset(state, evidence, save, password_is_already_changed):
    """Query an interrupted reset before deciding whether another SMS is necessary.

    Original session tokens deliberately live only in memory. Recovery cannot prove
    their revocation, even if a newly observed password proves the reset succeeded.
    """
    if state.get('phase') != 'resetting':
        return
    evidence['preInterruptionSessionRevocation'] = 'NOT_RUN'
    if password_is_already_changed():
        evidence['interruptedReset'] = 'CONFIRMED_CHANGED'
        state['phase'] = 'reset-done'
        save()
    else:
        evidence['interruptedReset'] = 'NEEDS_RESET'


def auth_flow_result(evidence):
    """A recovered subset is evidence of progress, never a complete fresh flow."""
    return 'passed' if (evidence.get('registrationNoImplicitSession') == 'PASS'
                        and evidence.get('oldSessionsRevoked') == 'PASS'
                        and 'interruptedReset' not in evidence) else 'partial'


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--resume', action='store_true')
    parser.add_argument('--restore-config', action='store_true')
    parser.add_argument('--verify-restored', action='store_true')
    args = parser.parse_args()
    config = {}
    for env_path in [ROOT / '.env.example', ROOT / '.env']:
        for line in env_path.read_text(encoding='utf-8-sig').splitlines():
            if '=' in line and not line.lstrip().startswith('#'):
                key, value = line.split('=', 1)
                config[key.strip()] = value.strip().strip('"').strip("'")
    if STATE.exists() and not (args.resume or args.restore_config or args.verify_restored):
        raise SystemExit('Retained auth state exists; inspect it and use --resume.')
    state = json.loads(STATE.read_text(encoding='utf-8')) if STATE.exists() else {'runId': uuid.uuid4().hex, 'phase': 'new'}
    report = json.loads(REPORT.read_text(encoding='utf-8')) if (args.verify_restored or args.restore_config) and REPORT.exists() else {
        'time': datetime.now(timezone.utc).isoformat(), 'result': 'running', 'checks': [], 'requests': [], 'cleanup': {}}
    phone = config['MORROW_AUTH_FLOW_PHONE']
    password, reset_password = config['MORROW_AUTH_FLOW_PASSWORD'], config['MORROW_AUTH_FLOW_RESET_PASSWORD']
    tokens = []
    refresh_tokens = {}
    evidence = report.setdefault('flowEvidence', {
        'registrationNoImplicitSession': 'NOT_RUN', 'oldSessionsRevoked': 'NOT_RUN'})

    def save():
        STATE.write_text(json.dumps(state, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')

    def check(name, condition):
        report['checks'].append({'name': name, 'passed': bool(condition)})
        if not condition:
            raise RuntimeError(name)

    def sql(query):
        result = subprocess.run(['docker', 'exec', '-i', 'morrow-local-mysql-1', 'sh', '-c',
                                 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -N -B -uroot --default-character-set=utf8mb4'],
                                input=query.encode('utf-8'), capture_output=True, check=False)
        if result.returncode:
            raise RuntimeError('Local fixture SQL failed; no credentials or SQL response were published.')
        return [line.split('\t') for line in result.stdout.decode('utf-8').splitlines()]

    def literal(value):
        if value is None: return 'NULL'
        if value == '': return "''"
        return "(CONVERT(0x" + value.encode('utf-8').hex() + " USING utf8mb4) COLLATE utf8mb4_general_ci)"

    def config_rows():
        return sql('SELECT id,param_key,HEX(param_value),HEX(remark),create_time,update_time '
                   'FROM mall4cloud_platform.sys_config WHERE param_key IN (' + ','.join(literal(key) for key in KEYS) + ') ORDER BY param_key;')

    def restore_config():
        if not state.get('configBaseline') and 'configBaseline' not in state:
            return
        baseline = {row[1]: row for row in state['configBaseline']}
        statements = []
        for key, value in state['fixture'].items():
            predicate = 'param_key=' + literal(key) + ' AND BINARY param_value=BINARY ' + literal(value) + ' AND BINARY remark=BINARY ' + literal(state['runId'])
            old = baseline.get(key)
            if old:
                text = lambda cell: None if cell == 'NULL' else bytes.fromhex(cell).decode('utf-8')
                statements.append('UPDATE mall4cloud_platform.sys_config SET param_value=' + literal(text(old[2])) +
                                  ',remark=' + literal(text(old[3])) + ',create_time=' + literal(None if old[4] == 'NULL' else old[4]) +
                                  ',update_time=' + literal(None if old[5] == 'NULL' else old[5]) + ' WHERE id=' + old[0] + ' AND ' + predicate)
            else:
                statements.append('DELETE FROM mall4cloud_platform.sys_config WHERE ' + predicate)
        sql('START TRANSACTION;' + ';'.join(statements) + ';COMMIT;')
        check('public-config-exactly-restored', config_rows() == state['configBaseline'])
        report['cleanup']['publicConfigRestored'] = True

    def call(name, method, path, body=None, token='', base=BASE, expected=(200,)):
        request = Request(base + path, method=method, headers={'Content-Type': 'application/json', 'locale': 'zh_CN',
                          **({'Authorization': token} if token else {})},
                          data=None if body is None else json.dumps(body, ensure_ascii=False).encode('utf-8'))
        try:
            response = urlopen(request, timeout=30)
        except HTTPError as error:
            response = error
        with response:
            status, headers, raw = response.status, response.headers, response.read()
        value = json.loads(raw)
        safe_path = re.sub(r'/local-test/sms/.*', '/local-test/sms/:syntheticPhone/:requestId', path)
        business_code = 'LOCAL_TEST_ONLY' if '/local-test/sms/' in path else value.get('code')
        report['requests'].append({'name': name, 'method': method, 'path': safe_path, 'status': status,
                                   'code': business_code, 'requestId': value.get('requestId')})
        if status not in expected:
            report['failure'] = {'name': name, 'status': status, 'code': business_code}
        check(name + ':http', status in expected)
        if status == 200 and '/local-test/sms/' not in path:
            check(name + ':envelope', value.get('code') == '00000' and bool(value.get('requestId')))
        return value, headers

    def redis_get(key):
        # This reads only the two records for the challenge just created by this run.
        with socket.create_connection(('127.0.0.1', 6379), timeout=5) as connection:
            stream = connection.makefile('rb')
            def command(*parts):
                data = [str(part).encode('utf-8') for part in parts]
                connection.sendall(b'*' + str(len(data)).encode() + b'\r\n' + b''.join(
                    b'$' + str(len(part)).encode() + b'\r\n' + part + b'\r\n' for part in data))
                line = stream.readline()
                if line[:1] == b'+': return line[1:-2]
                if line[:1] != b'$': raise RuntimeError('Local challenge fixture could not be read.')
                size = int(line[1:-2])
                if size < 0: raise RuntimeError('Local challenge fixture expired.')
                result = stream.read(size); stream.read(2)
                return result
            command('AUTH', config['REDIS_PASSWORD'])
            result = command('GET', key)
        value = json.loads(result)
        for _ in range(3):
            if isinstance(value, str): value = json.loads(value)
            elif isinstance(value, list) and len(value) == 2: value = value[1]
            else: break
        return value

    def captcha_proof(scene):
        challenge = call('captcha-create-' + scene, 'POST', '/mall4cloud_auth/ua/captcha/get',
                         {'captchaType': 'blockPuzzle', 'clientNonce': 'local-' + uuid.uuid4().hex})[0]['data']
        for kind in ['background', 'piece']:
            url = challenge[kind + 'Url']
            check('captcha-image-is-local', url.startswith(BASE + '/mall4cloud_auth/ua/captcha/image/'))
            with urlopen(url, timeout=15) as response:
                check('actual-captcha-image-' + kind, response.status == 200 and response.headers.get_content_type().startswith('image/') and len(response.read()) > 8)
        record = redis_get('morrow:auth:captcha:challenge:' + challenge['captchaToken'])
        point = redis_get('RUNNING:CAPTCHA:' + record['anjiToken'])
        check('controlled-captcha-point', isinstance(point, dict) and isinstance(point.get('x'), (int, float)))
        # Privileged local fixture, not a claim that a human solved the visual puzzle.
        point_json = json.dumps({'x': round(point['x']), 'y': 5}, separators=(',', ':')).encode('utf-8')
        iv = os.urandom(12)
        encrypted = AESGCM(hashlib.sha256(challenge['captchaToken'].encode()).digest()).encrypt(iv, point_json, challenge['captchaToken'].encode())
        packed = base64.urlsafe_b64encode(iv + encrypted).decode().rstrip('=')
        proof = call('actual-captcha-check-' + scene, 'POST', '/mall4cloud_auth/ua/captcha/check',
                     {'captchaToken': challenge['captchaToken'], 'encryptedPoint': packed})[0]['data']['captchaVerification']
        return proof

    def sms(scene):
        remaining = state.get('lastSmsAt', 0) + 61 - time.time()
        if remaining > 0:
            proof = captcha_proof(scene + '-cooldown')
            blocked = call('phone-wide-cooldown', 'POST', '/mall4cloud_auth/ua/sms',
                {'phone': phone, 'scene': scene, 'captchaVerification': proof}, expected=(429,))[0]
            check('cooldown-also-covers-new-scene', blocked['code'] == 'SMS_RATE_LIMITED')
            while state['lastSmsAt'] + 61 > time.time():
                time.sleep(min(20, state['lastSmsAt'] + 61 - time.time()))
        proof = captcha_proof(scene)
        result, headers = call('send-synthetic-' + scene, 'POST', '/mall4cloud_auth/ua/sms',
                               {'phone': phone, 'scene': scene, 'captchaVerification': proof})
        check('sms-no-carrier-delivery', headers.get('X-Morrow-Sms-Mode') == 'TEST_SINK_NO_DELIVERY')
        state['lastSmsAt'] = time.time(); save()
        request_id = result['data']['requestId']
        message = call('loopback-only-code-' + scene, 'GET', '/ua/local-test/sms/' + phone + '/' + request_id, base=AUTH)[0]
        check('synthetic-code-shape', message['mode'] == 'TEST_SINK_NO_DELIVERY' and bool(re.fullmatch(r'\d{6}', message['code'])))
        call('gateway-never-exposes-code', 'GET', '/mall4cloud_auth/ua/local-test/sms/' + phone + '/' + request_id, expected=(403, 404))
        return request_id, message['code']

    def remember_session(value, name):
        check(name + ':consumer-role', value['sysType'] == 0 and bool(value['accessToken']) and bool(value['refreshToken']))
        tokens.append(value['accessToken'])
        refresh_tokens[value['accessToken']] = value['refreshToken']
        return value['accessToken']

    def login(secret, name):
        value = call(name, 'POST', '/mall4cloud_auth/ua/login', {'principal': phone, 'credentials': secret, 'sysType': 0})[0]['data']
        return remember_session(value, name)

    def reset_password_confirmed():
        value = call('confirm-interrupted-password-reset', 'POST', '/mall4cloud_auth/ua/login',
            {'principal': phone, 'credentials': reset_password, 'sysType': 0}, expected=(200, 400, 401))[0]
        if value.get('code') == 'PASSWORD_INCORRECT':
            return False
        # Locked, disabled, unavailable or malformed responses do not authorize another reset.
        check('interrupted-reset-login-result-confirmed', value.get('code') == '00000')
        remember_session(value['data'], 'confirmed-interrupted-reset-session')
        return True

    try:
        check('fixed-synthetic-phone', phone == '19900000017' and phone not in [config['MORROW_DEMO_PHONE'], config['MORROW_TEST_PHONE']])
        check('saved-sms-and-payment-disabled', config.get('MORROW_AUTH_SMS_TEST_SINK_ENABLED') == 'false' and config.get('MORROW_PAYMENT_ADAPTER') == 'disabled')
        if args.restore_config:
            restore_config(); report['configRestorationResult'] = 'passed'
        elif args.verify_restored:
            manifest = json.loads((RUNTIME / 'backend-pids.json').read_text(encoding='utf-8-sig'))
            check('baseline-auth-profile', manifest['mall4cloud-auth'].get('runtimeProfile', 'local') == 'local')
            call('test-sink-disabled', 'GET', '/ua/local-test/sms/' + phone + '/absent', base=AUTH, expected=(404,))
            if 'configBaseline' in state:
                check('legal-config-baseline', config_rows() == state['configBaseline'])
            else:
                check('no-legal-fixture-was-created', not STATE.exists())
            report['cleanup']['smsDisabledRestored'] = True
            report['restorationResult'] = 'passed'
        else:
            manifest = json.loads((RUNTIME / 'backend-pids.json').read_text(encoding='utf-8-sig'))
            check('explicit-auth-test-profile', manifest['mall4cloud-auth'].get('runtimeProfile') == 'auth-test-sink')
            if 'configBaseline' not in state:
                check('new-synthetic-account-only', not sql('SELECT user_id FROM mall4cloud_auth.auth_account WHERE sys_type=0 AND username=' + literal(phone) + ';'))
                state['configBaseline'] = config_rows()
                version = 'local-auth-' + state['runId'][:12]
                doc = lambda kind: json.dumps({'type': kind, 'version': version, 'title': '本机合成认证测试',
                    'content': '仅用于本机合成账号接口联调，不构成正式协议。' + state['runId'], 'effectiveAt': '2026-12-01T00:00:00Z'}, ensure_ascii=False)
                state['fixture'] = {'site.publicConfig': json.dumps({'siteName': 'Morrow local auth fixture',
                    'logoUrl': 'http://127.0.0.1:5180/local-fixture.svg', 'customerService': 'local verification', 'notices': []}),
                    'site.agreementVersion': version, 'site.privacyVersion': version,
                    'site.document.TERMS': doc('TERMS'), 'site.document.PRIVACY': doc('PRIVACY')}
                save()
            check('legal-baseline-not-changed', config_rows() == state['configBaseline'])
            statements = ['INSERT INTO mall4cloud_platform.sys_config(param_key,param_value,remark) VALUES(' +
                          ','.join(literal(item) for item in [key, value, state['runId']]) +
                          ') ON DUPLICATE KEY UPDATE param_value=VALUES(param_value),remark=VALUES(remark)'
                          for key, value in state['fixture'].items()]
            sql('START TRANSACTION;' + ';'.join(statements) + ';COMMIT;')
            site = call('published-synthetic-site', 'GET', '/mall4cloud_platform/ua/site-config')[0]['data']
            terms = call('published-synthetic-terms', 'GET', '/mall4cloud_platform/ua/documents/TERMS')[0]['data']
            check('published-version-consistent', terms['version'] == site['agreementVersion'] == state['fixture']['site.agreementVersion'])
            if state['phase'] in ['new', 'registering']:
                existing = sql('SELECT user_id FROM mall4cloud_auth.auth_account WHERE sys_type=0 AND username=' + literal(phone) + ';')
                if not existing:
                    request_id, code = sms('REGISTER')
                    state['phase'] = 'registering'; save()
                    result = call('register-synthetic-consumer', 'POST', '/mall4cloud_user/ua/user/register',
                        {'userName': phone, 'password': password, 'smsRequestId': request_id, 'smsCode': code, 'agreementVersion': terms['version']})[0]
                    check('registration-no-implicit-session', result['data'] is None)
                    evidence['registrationNoImplicitSession'] = 'PASS'
                state['phase'] = 'registered'; save()
            user = sql('SELECT user_id FROM mall4cloud_auth.auth_account WHERE sys_type=0 AND username=' + literal(phone) + ';')
            check('one-owned-test-user', len(user) == 1)
            state['userId'] = user[0][0]; save(); report['syntheticUserId'] = state['userId']
            check('auth-user-record-consistent', sql('SELECT COUNT(*) FROM mall4cloud_user.user WHERE user_id=' + state['userId'] + ';') == [['1']])
            consent = sql('SELECT document_version FROM mall4cloud_user.user_legal_consent WHERE user_id=' + state['userId'] + " AND document_type='TERMS';")
            check('recorded-exact-consent-version', consent == [[terms['version']]])
            recover_interrupted_reset(state, evidence, save, reset_password_confirmed)
            if state['phase'] in ['registered', 'resetting']:
                first = login(password, 'explicit-first-login')
                second = login(password, 'explicit-second-login')
                call('owned-consumer-read', 'GET', '/mall4cloud_user/user_addr/list', token=first)
                request_id, code = sms('RESET_PASSWORD')
                state['phase'] = 'resetting'; save()
                reset = call('reset-synthetic-password', 'POST', '/mall4cloud_auth/ua/password/reset',
                    {'phone': phone, 'smsRequestId': request_id, 'code': code, 'newPassword': reset_password})[0]
                check('reset-no-implicit-session', reset['data'] is None)
                for token in [first, second]:
                    call('old-access-session-revoked', 'GET', '/mall4cloud_user/user_addr/list', token=token, expected=(401,))
                    call('old-refresh-session-revoked', 'POST', '/mall4cloud_auth/ua/token/refresh',
                         {'refreshToken': refresh_tokens[token]}, expected=(401,))
                evidence['oldSessionsRevoked'] = 'PASS'
                state['phase'] = 'reset-done'; save()
            call('old-password-rejected', 'POST', '/mall4cloud_auth/ua/login',
                 {'principal': phone, 'credentials': password, 'sysType': 0}, expected=(400, 401))
            fresh = login(reset_password, 'explicit-login-after-reset')
            call('new-session-can-read', 'GET', '/mall4cloud_user/user_addr/list', token=fresh)
            state['phase'] = 'done'; save()
            report['result'] = auth_flow_result(evidence)
            if report['result'] == 'partial':
                report['completionReason'] = 'Recovered existing account; checks not observed in this execution remain NOT_RUN.'
    except Exception as error:
        report['result'] = 'failed'; report['errorType'] = type(error).__name__
        if isinstance(error, KeyError): report['missingField'] = str(error.args[0])
        if isinstance(error, RuntimeError): report['failureDetail'] = str(error)
        if args.verify_restored: report['restorationResult'] = 'failed'
    finally:
        if not args.verify_restored:
            try: restore_config()
            except Exception: report['cleanup']['publicConfigRestored'] = False; report['result'] = 'failed'
        for token in tokens:
            try: call('logout-created-session', 'POST', '/mall4cloud_auth/login_out', {}, token, expected=(200, 401))
            except Exception:
                report['cleanup']['sessionLogoutFailed'] = True
                report['result'] = 'failed'
        REPORT.write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    print(json.dumps({'result': report['result'], 'checks': len(report['checks']), 'failure': report.get('failure'), 'cleanup': report['cleanup']}))
    if args.restore_config: return 0 if report.get('configRestorationResult') == 'passed' else 1
    if args.verify_restored:
        return 0 if report.get('restorationResult') == 'passed' else 1
    return 0 if report['result'] == 'passed' else 2 if report['result'] == 'partial' else 1


if __name__ == '__main__':
    raise SystemExit(main())
