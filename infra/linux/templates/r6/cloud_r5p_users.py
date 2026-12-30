#!/usr/bin/env python3
"""Single-use TEST R5 fixture. Only this round's 150 synthetic identities are eligible.
Commands: status, seed, addresses, repair, reconcile, disable. No deletion of audit records.
"""
import argparse
from collections import Counter, defaultdict
from concurrent.futures import ThreadPoolExecutor
from contextlib import contextmanager
import http.client
import json
import math
import os
from pathlib import Path
import re
import secrets
import stat
import sys
import threading
import time

sys.dont_write_bytecode = True
ROOT = Path('/srv/morrow/runtime')
FILE = ROOT / 'cloud_r5_users.accounts.json'
N = 150
ADDR = 'mall4cloud_user/user_addr'
LOCK = threading.Lock()
RESULTS = defaultdict(list)
USER_TABLES = ('consumer_profile', 'morrow_member_profile', 'morrow_points_account')
OWN = {('mall4cloud_user', t) for t in (*USER_TABLES, 'user', 'user_addr')}
OWN.add(('mall4cloud_auth', 'auth_account'))


class Failure(Exception):
    """Local static reason codes only."""


def check(ok, reason):
    if not ok:
        raise Failure(reason)


def private(path, directory=False):
    meta = path.lstat()
    check(meta.st_uid == 0 and not meta.st_mode & 0o077 and
          (stat.S_ISDIR(meta.st_mode) if directory else
           stat.S_ISREG(meta.st_mode) and meta.st_nlink == 1), 'PRIVATE_PATH_REQUIRED')


@contextmanager
def environment():
    check(sys.platform == 'linux' and os.geteuid() == 0, 'LINUX_ROOT_REQUIRED')
    check(Path.cwd() == Path('/opt/morrow/releases/59f2c8b-7326eefda193')
          and Path(__file__).resolve().parent == ROOT, 'WRONG_TEST_RELEASE')
    import fcntl
    os.umask(0o077)
    private(ROOT, True)
    sys.path.insert(0, str(Path.cwd() / 'infra/linux'))
    import ecs_runtime as ecs
    import demo_cloud as demo
    private(ecs.ENV)
    cfg = ecs.read_settings(ecs.ENV)
    ecs.validate(cfg, cfg['MORROW_HOST_IP'])
    check(ecs.ROOT == Path.cwd() and ecs.RUNTIME == ROOT and
          cfg.get('MORROW_COMPOSE_PROJECT') == 'morrow-ecs-test' and
          cfg.get('MORROW_PAYMENT_ADAPTER') == 'test' and
          cfg.get('MORROW_AUTH_SMS_TEST_SINK_ENABLED') == 'true', 'TEST_ONLY')
    fd = os.open(ROOT, os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW)
    try:
        fcntl.flock(fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
        mysql = demo.owned(ecs.PROJECT, 'mysql')
        def sql(query):
            return demo.sql(mysql, query)
        check(sql(demo.identity_query(demo.fixtures(cfg))) == '5', 'DEMO_NOT_INSTALLED')
        yield sql
    finally:
        os.close(fd)


def save(state):
    from ecs_runtime import atomic_private
    atomic_private(FILE, json.dumps(state, separators=(',', ':')) + '\n')


def identity(tag, i):
    # Below the demo IDs, well outside the normal Leaf allocation. Never move a watermark.
    base = 9_600_000_000_000 + (int(tag[:8], 16) % 100_000_000) * 1000
    return dict(userId=str(base+i), phone=f'19900004{i:03d}', label=f'lt5-{tag}-{i:03d}')


def generate():
    import bcrypt
    tag = secrets.token_hex(8)
    rows = []
    for i in range(N):
        password = 'L9a!' + secrets.token_hex(8)
        digest = bcrypt.hashpw(password.encode(), bcrypt.gensalt(10, prefix=b'2a')).decode()
        rows.append(dict(**identity(tag, i), password=password, digest=digest, addrId=None, addrKey="cloud-" + secrets.token_hex(16)))
    return dict(tag=tag, phase='planned', rows=rows, lastWave=0, outstanding=[])


def validate(state):
    tag = state['tag']
    rows = state['rows']
    check(re.fullmatch(r'[0-9a-f]{16}', tag) and len(rows) == N
          and state['phase'] in ('planned', 'active', 'disabled'), 'INVALID_MANIFEST')
    for i, r in enumerate(rows):
        check(all(r[k] == v for k, v in identity(tag, i).items())
              and (r['password'] is None if state['phase'] == 'disabled'
                   else re.fullmatch(r'L9a![0-9a-f]{16}', r['password']))
              and re.fullmatch(r'\$2a\$10\$[A-Za-z0-9./]{53}', r['digest'])
              and re.fullmatch('cloud-[0-9a-f]{32}', r['addrKey'])
              and (r['addrId'] is None or re.fullmatch(r'[1-9][0-9]{0,18}', r['addrId'])),
              'INVALID_IDENTITY')
    check((state['phase'] == 'disabled' or len({r['password'] for r in rows}) == N) and
          set(state['outstanding']) <= {r['userId'] for r in rows}, 'INVALID_MANIFEST')


def read():
    private(FILE)
    state = json.loads(FILE.read_text(encoding='utf-8'))
    validate(state)
    return state


def table(state):
    validate(state)
    values = ','.join("({userId},'{phone}','{digest}','{label}')".format(**r) for r in state['rows'])
    return f"""USE mall4cloud_user;
    CREATE TEMPORARY TABLE lt_fixture (
       user_id BIGINT PRIMARY KEY, phone CHAR(11) UNIQUE, pw CHAR(60), label VARCHAR(48) UNIQUE
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;
    INSERT INTO lt_fixture VALUES {values};
    """


MATCH = """FROM lt_fixture f
JOIN mall4cloud_auth.auth_account a ON a.uid=f.user_id AND a.user_id=f.user_id
JOIN mall4cloud_user.user u ON u.user_id=f.user_id
JOIN consumer_profile p ON p.user_id=f.user_id
JOIN morrow_member_profile m ON m.user_id=f.user_id
JOIN morrow_points_account q ON q.user_id=f.user_id
WHERE BINARY a.username=BINARY f.phone AND BINARY a.password=BINARY f.pw
 AND a.sys_type=0 AND a.status=1 AND a.is_admin=0 AND a.tenant_id IS NULL
 AND a.create_ip='127.0.0.1' AND u.status=1 AND BINARY u.nick_name=BINARY f.label"""
DISABLED = MATCH.replace('a.status=1', 'a.status=0').replace('u.status=1', 'u.status=0')
PRISTINE = """ AND u.pic IS NULL AND p.version=1 AND p.gender='UNDISCLOSED'
 AND p.birthday IS NULL AND p.email='' AND p.avatar_file_id IS NULL AND p.avatar_url IS NULL
 AND m.version=1 AND m.member_level_id=1 AND q.version=1 AND q.ledger_balance=0
 AND q.reserved_points=0 AND q.available_points=0"""
ADDRESS = """BINARY d.addr=BINARY CONCAT('TEST-',f.label) AND BINARY d.mobile=BINARY f.phone
 AND d.consignee='TEST' AND d.is_default=1 AND d.version=1
 AND d.province_id=61 AND d.city_id=6101 AND d.area_id=610116 AND d.post_code='710100'"""
BEGIN = """CREATE TEMPORARY TABLE lt_guard(ok TINYINT NOT NULL CHECK(ok=1));
SET TRANSACTION ISOLATION LEVEL SERIALIZABLE;
START TRANSACTION;
INSERT INTO lt_guard VALUES(GET_LOCK('morrow.synthetic.course',10));
"""
GUARD = 'INSERT INTO lt_guard SELECT '


def dependencies(sql):
    # Only schema identifiers from the installed Morrow databases are used. No row data is exported.
    names = sql("""SELECT c.table_schema,c.table_name,c.column_name
        FROM information_schema.columns c JOIN information_schema.tables t
        ON c.table_schema=t.table_schema AND c.table_name=t.table_name
        WHERE LEFT(c.table_schema,11)='mall4cloud_' AND t.table_type='BASE TABLE'
        AND (c.column_name IN ('uid','buyer_id','consumer_id','actor_id','customer_id',
             'owner_id','user_id','resource_id','auth_uid') OR RIGHT(c.column_name,8)='_user_id')
        ORDER BY 1,2,3;""")
    refs = []
    for line in names.splitlines():
        schema, name, column = line.split('\t')
        check(all(re.fullmatch(r'[a-zA-Z0-9_]+', x) for x in (schema, name, column)), 'INVALID_SCHEMA')
        if (schema, name) not in OWN:
            refs.append((schema, name, column))
    check({('mall4cloud_order', 'checkout_quote', 'user_id'),
           ('mall4cloud_order', 'checkout_submission', 'user_id'),
           ('mall4cloud_rbac', 'user_role', 'user_id')} <= set(refs), 'INCOMPLETE_SCHEMA')
    return ''.join(GUARD + f'NOT EXISTS(SELECT 1 FROM `{s}`.`{t}` x '
                   f'JOIN lt_fixture f ON x.`{c}`=f.user_id);\n' for s, t, c in refs)


def conflict_guards():
    result = ''
    for table_name, column, local in [('mall4cloud_auth.auth_account', 'uid', 'user_id'),
                                     ('mall4cloud_auth.auth_account', 'user_id', 'user_id'),
                                     ('mall4cloud_auth.auth_account', 'username', 'phone'),
                                     ('mall4cloud_user.user', 'nick_name', 'label'),
                                     ('user_addr', 'mobile', 'phone'),
                                     *[(t, 'user_id', 'user_id') for t in
                                       ('mall4cloud_user.user', 'user_addr', *USER_TABLES)]]:
        result += GUARD + f'NOT EXISTS(SELECT 1 FROM {table_name} x JOIN lt_fixture f ON x.{column}=f.{local});\n'
    return result


def insert_sql(state, refs):
    # Plain INSERT only. A failed guard/unique key aborts the mysql batch before commit.
    query = table(state) + BEGIN + conflict_guards() + refs
    query += """INSERT INTO mall4cloud_user.user(user_id,nick_name,pic,status)
                SELECT user_id,label,NULL,1 FROM lt_fixture;
        INSERT INTO mall4cloud_auth.auth_account
          (uid,username,password,create_ip,status,sys_type,user_id,tenant_id,is_admin)
        SELECT user_id,phone,pw,'127.0.0.1',1,0,user_id,NULL,0 FROM lt_fixture;\n"""
    for t in USER_TABLES:
        query += f'INSERT INTO {t}(user_id) SELECT user_id FROM lt_fixture;\n'
    return query + GUARD + f'COUNT(*)={N} ' + MATCH + PRISTINE + ';\nCOMMIT;'


def audit(sql, state):
    count = int(sql(table(state) + 'SELECT COUNT(*) ' + MATCH + ';'))
    check(count in (0, N), 'PARTIAL_OR_CHANGED_ACCOUNT')
    return count


def active(sql):
    state = read()
    check(state['phase'] == 'active' and audit(sql, state) == N, 'NO_VERIFIED_SEED')
    return state


def seed(sql):
    if os.path.lexists(FILE):
        state = read()
        check(state['phase'] in ('active', 'planned'), 'SEED_RETIRED_OR_CLEANING')
    else:
        state = generate()
        validate(state)
        save(state)
    before = audit(sql, state)
    if not before:
        check(state['phase'] == 'planned', 'EXPECTED_ACCOUNTS_MISSING')
        sql(insert_sql(state, dependencies(sql)))
    check(audit(sql, state) == N, 'SEED_AUDIT_FAILED')
    state['phase'] = 'active'
    save(state)
    return dict(seedVerified=N, inserted=N-before, registrations=0)


def disabled_count(sql, state):
    return int(sql(table(state) + 'SELECT COUNT(*) ' + DISABLED + ';'))


def disable(sql):
    state = read()
    check(state['phase'] in ('active', 'disabled'), 'SEED_NOT_ACTIVE')
    check(not state['outstanding'], 'UNRESOLVED_SESSIONS')
    if state['phase'] == 'active':
        check(sql(table(state) + """
            SELECT COUNT(*) FROM mall4cloud_order.`order` o JOIN lt_fixture f ON f.user_id=o.user_id
            WHERE o.status<>6;
            SELECT COUNT(*) FROM morrow_points_account p JOIN lt_fixture f ON f.user_id=p.user_id
            WHERE p.ledger_balance<>0 OR p.reserved_points<>0 OR p.available_points<>0;
            SELECT COUNT(*) FROM mall4cloud_order.checkout_submission s JOIN lt_fixture f ON f.user_id=s.user_id
            WHERE s.status NOT IN ('COMPLETED','FAILED');
            """).splitlines() == ['0', '0', '0'], 'UNSETTLED_BUSINESS')
    if state['phase'] == 'active' and audit(sql, state) == N:
        # Both status fields follow MemberService's disabled state. No role, ledger
        # or order changes. Guard with the entire original batch tuple and hash.
        query = table(state) + BEGIN + GUARD + f'COUNT(*)={N} ' + MATCH + ';\n'
        query += """UPDATE mall4cloud_auth.auth_account a JOIN lt_fixture f
           ON f.user_id=a.uid AND f.user_id=a.user_id AND BINARY f.phone=BINARY a.username
           AND BINARY f.pw=BINARY a.password SET a.status=0 WHERE a.sys_type=0 AND a.status=1;
        UPDATE mall4cloud_user.user u JOIN lt_fixture f ON f.user_id=u.user_id
           AND BINARY f.label=BINARY u.nick_name SET u.status=0 WHERE u.status=1;\n"""
        sql(query + GUARD + f'COUNT(*)={N} ' + DISABLED + ';\nCOMMIT;')
    check(disabled_count(sql, state) == N, 'DISABLE_AUDIT_FAILED')
    state['phase'] = 'disabled'
    for row in state['rows']:
        row['password'] = None
    save(state)
    return dict(phase='disabled', disabled=N, recordsRetained=True)


def api(name, path, body=None, token=None, valid=None, key=None):
    headers = {'Content-Type': 'application/json', 'locale': 'zh_CN'}
    if key:
        headers['Idempotency-Key'] = key
    if token:
        headers['Authorization'] = token
    conn = http.client.HTTPConnection('127.0.0.1', 5180, timeout=35)
    status, code, passed = 0, 'NO_RESPONSE', False
    start = time.monotonic()
    try:
        payload = None if body is None else json.dumps(body).encode()
        conn.request('GET' if payload is None else 'POST', '/api/' + path, payload, headers)
        res = conn.getresponse()
        status = res.status
        value = json.loads(res.read(1048576))
        raw = value.get('code')
        code = raw if isinstance(raw, str) and re.fullmatch(r'00000|[A-Z][A-Z0-9_]{1,47}', raw) else 'UNKNOWN'
        check(status == 200 and code == '00000',
              'RATE_LIMITED' if status == 429 and code == 'RATE_LIMITED' else 'API_FAILED')
        data = value.get('data')
        if valid and not valid(data):
            code = 'INVALID_RESPONSE'
            raise Failure(code)
        passed = True
        return data
    except Failure:
        raise
    except Exception as exc:
        code = type(exc).__name__
        raise Failure('TRANSPORT_OR_RESPONSE') from None
    finally:
        conn.close()
        with LOCK:
            RESULTS[name].append((status, code, passed, start, time.monotonic()))


def summary():
    out = {}
    for name, rows in RESULTS.items():
        ms = sorted(round(1000*(r[4]-r[3]), 2) for r in rows)
        starts = [r[3] for r in rows]
        out[name] = dict(attempts=len(ms), passed=sum(r[2] for r in rows),
                         http=Counter(r[0] for r in rows), codes=Counter(r[1] for r in rows),
                         p50Ms=ms[math.ceil(.5*len(ms))-1], p95Ms=ms[math.ceil(.95*len(ms))-1],
                         p99Ms=ms[math.ceil(.99*len(ms))-1], maxMs=ms[-1],
                         peak=max(sum(a <= t < b for _, _, _, a, b in rows) for t in starts),
                         startSpreadMs=round((max(starts)-min(starts))*1000, 2),
                         wallMs=round((max(r[4] for r in rows)-min(starts))*1000, 2))
    return out


def address(row, token, mode="verify"):
    target = dict(consignee='TEST', mobile=row['phone'], provinceId='61', cityId='6101',
                  areaId='610116', province='陕西省', city='西安市', area='长安区',
                  addr='TEST-' + row['label'], postCode='710100', isDefault=1)

    def owned(data):
        return (all(data.get(k) == v for k, v in target.items()) and data.get('version') == 1
                and re.fullmatch(r'[1-9][0-9]{0,18}', data['addrId'])
                and (not row['addrId'] or data['addrId'] == row['addrId']))

    def listed(items):
        return isinstance(items, list) and len(items) == 1 and owned(items[0])

    if mode == 'empty':
        api('addressList', ADDR + '/list', token=token, valid=lambda rows: rows == [])
        return
    if mode == 'create':
        created = api('addressCreate', ADDR, target, token, owned, row['addrKey'])
        row['addrId'] = created['addrId']
        return
    existing = api('addressVerify', ADDR + '/list', token=token,
                   valid=lambda items: listed(items) or (mode == 'repair' and not items
                                                       and isinstance(items, list) and not row['addrId']))
    if not existing:
        # Only an explicit operator recovery can submit again, using the recorded key.
        address(row, token, 'create')
        return address(row, token)
    row['addrId'] = existing[0]['addrId']


def sign_in(row, use_address, held):
    uid = row['userId']
    try:
        auth = api('login', 'mall4cloud_auth/ua/login',
                   dict(principal=row['phone'], credentials=row['password'], sysType=0),
                   valid=lambda d: isinstance(d.get('accessToken'), str) and bool(d['accessToken']))
        token = auth['accessToken']
        with LOCK:
            held[uid] = token
        check(type(auth.get('sysType')) is int and auth['sysType'] == 0
              and auth.get('refreshToken'), 'UNEXPECTED_ROLE')
        api('profile', 'mall4cloud_user/a/user/simple_info', token=token,
            valid=lambda d: d.get('phone') == row['phone'] and d.get('userId') == uid
            and d.get('nickname') == row['label'])
        if use_address:
            address(row, token)
        return 'OK'
    except Failure as exc:
        return str(exc)


def parallel(rows, fn, sync=False):
    barrier = threading.Barrier(len(rows), timeout=20) if sync else None
    def worker(row):
        if barrier is not None:
            barrier.wait()
        return fn(row)
    with ThreadPoolExecutor(max_workers=len(rows) if sync else min(24, len(rows))) as pool:
        return list(pool.map(worker, rows))


def logout(item):
    uid, token = item
    try:
        api('logout', 'mall4cloud_auth/login_out', {}, token)
        return uid
    except Failure:
        return None


def pause(state):
    remain = 61 - (time.time() - state['lastWave'])
    check(remain <= 65, 'CHECK_SERVER_CLOCK')
    if remain > 0:
        time.sleep(remain)


@contextmanager
def acquire(state, rows, wave=False):
    held = {}
    pending = set(state['outstanding'])
    width = len(rows) if wave else 50
    try:
        for offset in range(0, len(rows), width):
            group = rows[offset:offset+width]
            pause(state)
            previous = pending.copy()
            pending.update(row['userId'] for row in group)
            state.update(outstanding=sorted(pending), lastWave=time.time())
            save(state)
            results = parallel(group, lambda r: sign_in(r, not wave, held), sync=True)
            for r, result in zip(group, results):
                if result == 'RATE_LIMITED' and r['userId'] not in previous:
                    pending.discard(r['userId'])
            state.update(lastWave=time.time(), outstanding=sorted(pending))
            save(state)
            check(all(result == 'OK' for result in results),
                  'RATE_LIMITED' if set(results) <= {'OK', 'RATE_LIMITED'} else 'INCOMPLETE_SESSION')
        yield [dict(userId=r['userId'], addrId=r['addrId'], token=held[r['userId']]) for r in rows]
    finally:
        if held:
            released = parallel(list(held.items()), logout)
            pending.difference_update(released)
        state['outstanding'] = sorted(pending)
        save(state)
        if not sys.exc_info()[0]:
            check(not pending.intersection(held), 'LOGOUT_INCOMPLETE')



def select_rows(state, n, offset):
    check(type(n) is type(offset) is int and 1 <= n <= N and 0 <= offset <= N - n, 'INVALID_SLICE')
    return state['rows'][offset:offset+n]


@contextmanager
def sessions(n=N, offset=0):
    """Use inside goods.locked(). No account or address creation here."""
    with environment() as sql:
        state = active(sql)
        rows = select_rows(state, n, offset)
        check(not state['outstanding'] and all(r['addrId'] for r in rows), 'NOT_READY')
        with acquire(state, rows) as buyers:
            yield buyers


def address_check(sql, state):
    values = sql(table(state) + f"""
        SELECT COUNT(*), COUNT(DISTINCT d.user_id), SUM(d.is_default=1),
               SUM(CASE WHEN {ADDRESS} THEN 0 ELSE 1 END)
        FROM user_addr d JOIN lt_fixture f ON d.user_id=f.user_id;
    """)
    return [int(v) if v != 'NULL' else 0 for v in values.split()]


def first_addresses(sql, state, db, repair=False):
    from cloud_r5p_checkout import diag, difference
    from ecs_runtime import atomic_private
    waves = state.setdefault('firstWaves', {})
    for i in range(N // 50):
        name = str(i+1)
        out = ROOT / ('result-r5-address-' + ('repair-' if repair else '') + name + '.json')
        if repair:
            if name not in waves or waves[name].get('complete'):
                continue
        elif name in waves:
            check(waves[name].get('complete'), 'USE_EXPLICIT_REPAIR')
            continue
        check(not os.path.lexists(out), 'EVIDENCE_EXISTS')
        check(not state['outstanding'], 'UNRESOLVED_SESSIONS')
        rows = select_rows(state, 50, i * 50)
        RESULTS.clear()
        with acquire(state, rows, wave=True) as buyers:
            pairs = list(zip(rows, buyers))
            def run(pair, mode):
                row, buyer = pair
                try:
                    address(row, buyer['token'], mode)
                    return True
                except Failure:
                    return False
            before = diag(db)
            if not repair:
                check(all(not r['addrId'] for r in rows), 'ALREADY_ADDRESSED')
                check(all(parallel(pairs, lambda p: run(p, 'empty'))), 'NOT_EMPTY')
                waves[name] = dict(complete=False, launched=time.strftime('%FT%T%z'))
                save(state)
                created = parallel(pairs, lambda p: run(p, 'create'), sync=True)
                save(state)
                verified = parallel(pairs, lambda p: run(p, 'verify'))
            else:
                # The original first-response evidence is immutable. Inspect before reissuing.
                created = []
                verified = [run(p, 'repair') for p in pairs]
            waves[name]['complete'] = all(verified)
            save(state)
        report = dict(wave=i+1, first=not repair, attempted=len(created), created=sum(created),
                      verified=sum(verified), operations=summary(), delta=difference(before,diag(db)), outstanding=len(state['outstanding']))
        atomic_private(out, json.dumps(report))
        print(json.dumps(report), flush=True)
    if repair and len(waves) < N//50:
        return dict(repaired=True, resume='addresses', completedWaves=sum(bool(w.get('complete')) for w in waves.values()))
    counts = address_check(sql, state)
    check(counts == [N, N, N, 0], 'ADDRESS_AUDIT')
    if not repair:
        for i in range(1, N // 50 + 1):
            path = ROOT / f'result-r5-address-{i}.json'
            private(path)
            report = json.loads(path.read_text())
            check(report['created'] == report['verified'] == report['attempted'] == 50
                  and report['delta']['deadlocks'] == report['delta']['addressErrors'] == 0,
                  'FIRST_WAVE_FAILURE')
    return dict(addressAudit=counts, repaired=repair)


def session_keys(rows):
    # Count only this manifest's synthetic UID keys. No token values are fetched.
    import demo_cloud as demo, ecs_runtime as ecs
    keys = ['mall4cloud_oauth:token:uid_to_access:0:' + row['userId'] for row in rows]
    check(0 < len(keys) <= N, 'INVALID_KEY_SCOPE')
    result = demo.docker("exec", demo.owned(ecs.PROJECT, "redis"), "sh", "-c",
                         'REDISCLI_AUTH="$REDIS_PASSWORD" redis-cli -n 0 --raw EXISTS "$@"',
                         "sh", *keys)
    check(result.isdecimal(), 'REDIS_SESSION_AUDIT')
    return int(result)


def execute(action, sql, db):
    if action == 'seed':
        return seed(sql)
    if action == 'reconcile':
        state = active(sql)
        unresolved = set(state['outstanding'])
        check(0 < len(unresolved) <= 50, 'NO_PENDING_OR_OVERSIZE')
        rows = [row for row in state['rows'] if row['userId'] in unresolved]
        check(len(rows) == len(unresolved), 'WRONG_SCOPE')
        RESULTS.clear()
        with acquire(state, rows, wave=True):
            present = session_keys(rows)
            check(present == len(rows), 'UNEXPECTED_LOGIN_COUNT')
        remaining = session_keys(rows)
        check(not state['outstanding'] and remaining == 0, 'SESSION_REMAINS')
        return dict(reconciled=len(rows), operations=summary(), sessions=remaining, outstanding=0)
    if action == 'disable':
        check(session_keys(read()['rows']) == 0, 'SESSION_REMAINS')
        return disable(sql)
    if action == 'status':
        if not os.path.lexists(FILE):
            return dict(phase='absent')
        state = read()
        if state['phase'] == 'disabled':
            check(disabled_count(sql, state) == N, 'DISABLE_AUDIT_FAILED')
            return dict(phase='disabled', disabled=N, recordsRetained=True, sessions=session_keys(state['rows']))
        return dict(phase=state['phase'], verified=audit(sql, state), sessions=session_keys(state['rows']),
                    addressIdsRecorded=sum(r['addrId'] is not None for r in state['rows']),
                    addressAudit=address_check(sql, state), outstanding=len(state['outstanding']))
    return first_addresses(sql, active(sql), db, action == 'repair')


def main():
    import cloud_r5p_goods as goods
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('action', choices=['status','seed','addresses','repair','reconcile','disable'])
    action = parser.parse_args().action
    record = dict(action=action, ok=False)
    try:
        with goods.locked(mounted=action not in ('status','disable')) as db:
            with environment() as sql:
                record.update(execute(action, sql, db))
        record['ok'] = True
    except Failure as exc:
        record['reason'] = str(exc)
    except Exception as exc:
        record['reason'] = type(exc).__name__
    if not record['ok'] and RESULTS:
        record['operations'] = summary()
    print(json.dumps(record), flush=True)
    return int(not record['ok'])


if __name__ == '__main__':
    raise SystemExit(main())
