"""Execute sealed R6 TEST stages. Failures stop execution and preserve original journals."""
import argparse
from contextlib import redirect_stdout
import io
import json
import os
from pathlib import Path
import re
import runpy
import sys
import time

RUNTIME = Path('/srv/morrow/runtime')
STAGES = ('start', 'addresses', 'smoke', 'a', 'b', 'c', 'dupes9', 'd', 'dupes50',
          'queryc', 'queryd', 'end')
JOBS = {'start': [('users', ['seed']), ('goods', ['seed'])],
        'addresses': [('users', ['addresses'])], 'smoke': [('checkout', ['smoke'])],
        'a': [('checkout', ['a'])], 'b': [('checkout', ['b'])],
        'c': [('checkout', ['c'])], 'd': [('checkout', ['d'])],
        'dupes9': [('dupes9', [])], 'dupes50': [('dupes50', [])],
        'queryc': [('readorders', ['c'])], 'queryd': [('readorders', ['d'])],
        'end': [('export', [])]}


class Stop(Exception):
    """Only fixed, non-sensitive codes may be raised here."""


def require(value, code):
    if not value:
        raise Stop(code)


def load(path):
    require(path.is_file() and not path.is_symlink(), 'MISSING_OR_UNSAFE_EVIDENCE')
    return json.loads(path.read_text(encoding='utf-8'))


def write_private(path, value):
    require(not os.path.lexists(path), 'EVIDENCE_EXISTS')
    text = json.dumps(value, ensure_ascii=False, allow_nan=False)
    require(not re.search(r'(?i)"(?:token|accessToken|refreshToken|userId|phone|mobile|password|'
                          r'credentials|authorization|digest|writes|body|addrId|addressId|key|'
                          r'orderId|paymentGroupId|attemptId|aftersaleId|refundId|quoteId|businessKey|'
                          r'globalXid|principal|secret)"\s*:|cloud-[a-f0-9]{32}', text), 'PRIVATE_FIELD')
    fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    with os.fdopen(fd, 'w', encoding='utf-8') as stream:
        stream.write(text + '\n')
        stream.flush()
        os.fsync(stream.fileno())


def outcome(runtime, stage):
    """Gate the existing result; successful process exit alone is insufficient."""
    if stage in ('smoke', 'a', 'b', 'c', 'd'):
        result = load(runtime / f'result-trade6-{stage}.json')
        require(result.get('ok') is True and result.get('ledgerOK') is True, 'TRADE_FAILED')
        require(result.get('closed') == result.get('n'), 'TRADE_UNSETTLED')
    elif stage in ('dupes9', 'dupes50'):
        n = int(stage[5:])
        result = load(runtime / f'result-dupe6-{n}.json')
        require(result.get('ok') is True and result.get('status') == 'PASS', 'REPLAY_FAILED')
        require(result.get('ledgerOK') is True and result.get('closed') == n, 'REPLAY_UNSETTLED')
        require(result.get('audit', {}).get('exact') is True, 'REPLAY_DUPLICATE_EFFECT')
        require([w.get('step') for w in result.get('waves', [])] == ['payment', 'cancel', 'refund'],
                'REPLAY_INCOMPLETE')
        require(all(w.get('failed') == 0 and w.get('requests') == 2*n
                    and w.get('overlap') == n and w.get('peakOrders') == n
                    for w in result.get('waves', [])), 'REPLAY_NOT_CONCURRENT')
    elif stage.startswith('query'):
        result = load(runtime / f'result-readord6-{stage[-1]}.json')
        require(len(result) == 4 and all(x['codes'] == {'ok': 50} for x in result), 'QUERY_FAILED')
    elif stage == 'addresses':
        for index in range(1, 5):
            result = load(runtime / f'result-r6-address-{index}.json')
            require(result['attempted'] == result['created'] == result['verified'] == 50
                    and result['outstanding'] == 0 and not any(result['delta'].values()), 'ADDRESS_FAILED')
    elif stage == 'end':
        settled(runtime)


def settled(runtime):
    result = load(runtime / 'pressure-r6.json')
    require(result.get('expected') == 200 and result.get('complete') is True
            and result.get('settled') is True and result.get('cleanFirstWaves') is True,
            'BASELINE_NOT_CLEAN')
    require(result.get('inventory') == [200, 800, 0, 800, 800, 0, 800, 0], 'INVENTORY_MISMATCH')
    users, checks, ledger = result['users'], result['checks'], result['ledger']
    require(users.get('sessions') == 0 and users.get('outstanding', 0) == 0, 'SESSION_REMAINS')
    require(checks['submissions'] == [200, 200, 0] and checks['allPoints'] == [200, 0]
            and checks['demoStock'] == [4, 0, 4], 'SETTLEMENT_CHECK_MISMATCH')
    require(ledger['payments'] == ledger['refunds'] == [200, 200, 200, 200, 3980000]
            and ledger['settled'] is True and ledger['rewardsReversed'] is True, 'LEDGER_MISMATCH')
    return result


def execute(runtime, users, stage, jobs, invoke, diagnose, attempt=1, gate=None):
    """Never retry a failed request. Subscripts own and preserve their operation keys."""
    prefix = f'result-r6-runner-{stage}-{attempt}'
    marker, result = runtime / (prefix + '.started.json'), runtime / (prefix + '.json')
    require(not os.path.lexists(marker) and not os.path.lexists(result), 'ATTEMPT_ALREADY_EXISTS')
    write_private(marker, {'stage': stage, 'attempt': attempt, 'startedUtc': time.strftime('%FT%TZ', time.gmtime())})
    users.RESULTS.clear()
    record = {'stage': stage, 'attempt': attempt, 'ok': False, 'operations': {}, 'before': None,
              'after': None, 'error': None, 'stepsCompleted': 0}
    started = time.monotonic()
    try:
        record['before'] = diagnose()
        for script, arguments in jobs:
            code = invoke(script, arguments)
            require(code == 0, 'SUBSCRIPT_FAILED')
            record['stepsCompleted'] += 1
        (gate or outcome)(runtime, stage)
        record['ok'] = True
    except Stop as error:
        record['error'] = str(error)
    except BaseException as error:
        record['error'] = type(error).__name__
    finally:
        record['operations'] = users.summary()
        try:
            record['after'] = diagnose()
            if record['before'] is not None:
                before, after = record['before'], record['after']
                require(before['dbUptime'] <= after['dbUptime'], 'MYSQL_RESTARTED')
                for name in ('deadlocks', 'rowTimeouts', 'addressInsertErrors', 'pointsQueryErrors',
                             'priceErrors', 'stockInsertErrors'):
                    if after[name] != before[name]:
                        record['ok'] = False
                        record['error'] = record['error'] or 'NEW_DATABASE_ERROR'
            require(record['after']['currentRowWaits'] == 0, 'ROW_WAIT_REMAINS')
        except BaseException as error:
            record['ok'] = False
            record['error'] = record['error'] or (str(error) if isinstance(error, Stop) else type(error).__name__)
        record['elapsedSeconds'] = round(time.monotonic() - started, 3)
        record['endedUtc'] = time.strftime('%FT%TZ', time.gmtime())
        write_private(result, record)
    print(json.dumps({'stage': stage, 'attempt': attempt, 'ok': record['ok'], 'error': record['error'],
                      'sessions': {k: {'attempts': v['attempts'], 'passed': v['passed']}
                                   for k, v in record['operations'].items()}}), flush=True)
    return record['ok']


def latest(runtime, stage):
    matches = list(runtime.glob(f'result-r6-runner-{stage}-*.started.json'))
    attempts = []
    for path in matches:
        match = re.fullmatch(r'result-r6-runner-' + re.escape(stage) + r'-(\d+)\.started\.json', path.name)
        require(bool(match), 'UNEXPECTED_ATTEMPT_NAME')
        attempts.append(int(match.group(1)))
    if not attempts:
        return 0, None
    last = max(attempts)
    path = runtime / f'result-r6-runner-{stage}-{last}.json'
    return last, load(path) if path.exists() else {'ok': False, 'error': 'INTERRUPTED'}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('action', choices=['all', 'step', 'resume', 'finish', 'status'])
    parser.add_argument('stage', nargs='?', choices=STAGES)
    args = parser.parse_args()
    require((args.action in ('step', 'resume')) == (args.stage is not None), 'STAGE_ARGUMENT')
    require(sys.platform == 'linux' and os.geteuid() == 0 and __debug__, 'LINUX_TEST_ONLY')
    os.umask(0o077)
    sys.path[:0] = [str(RUNTIME), 'infra/linux']
    import fcntl
    import cloud_r6_candidate as candidate
    import cloud_r6_users as users
    candidate.guard()
    candidate.mounted(True)
    with (RUNTIME / 'r6-runner.lock').open('a') as lock:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)

        def invoke(name, arguments):
            path = RUNTIME / ('cloud_r6_' + name + '.py')
            previous = sys.argv
            try:
                sys.argv = [str(path), *arguments]
                with redirect_stdout(io.StringIO()):
                    if name == 'users':
                        return users.main()
                    try:
                        runpy.run_path(str(path), run_name='__main__')
                        return 0
                    except SystemExit as error:
                        return error.code or 0
            finally:
                sys.argv = previous

        def diagnose():
            stream, previous = io.StringIO(), sys.argv
            try:
                sys.argv = [str(RUNTIME / 'cloud_r6_diag.py'), 'check']
                with redirect_stdout(stream):
                    runpy.run_path(sys.argv[0], run_name='__main__')
                return json.loads(stream.getvalue().splitlines()[-1])
            finally:
                sys.argv = previous

        if args.action == 'status':
            print(json.dumps({stage: latest(RUNTIME, stage)[1] for stage in STAGES}))
            return 0
        if args.action == 'finish':
            require(all((latest(RUNTIME, stage)[1] or {}).get('ok') for stage in STAGES), 'STAGES_INCOMPLETE')
            require(invoke('export', []) == 0, 'EXPORT_FAILED')
            settled(RUNTIME)
            def finish_check(runtime, stage):
                result = settled(runtime)
                require(result['retired'] is True and result['users']['phase'] == 'disabled'
                        and result['users']['disabled'] == 200 and result['checks']['listings'] == [200, 0, 200],
                        'RETIREMENT_INCOMPLETE')
            # Finish uses the same recorder and a final explicit retirement gate.
            attempt, previous = latest(RUNTIME, 'finish')
            if previous and previous.get('ok'):
                finish_check(RUNTIME, 'finish')
                print('R6 fixtures already retired; evidence retained')
                return 0
            return 0 if execute(RUNTIME, users, 'finish', [('users', ['disable']), ('goods', ['retire']),
                                                        ('export', [])], invoke, diagnose, attempt+1,
                                gate=finish_check) else 3
        selected = STAGES if args.action == 'all' else (args.stage,)
        for stage in selected:
            position = STAGES.index(stage)
            require(all((latest(RUNTIME, earlier)[1] or {}).get('ok') for earlier in STAGES[:position]),
                    'EARLIER_STAGE_FAILED_OR_INCOMPLETE')
            attempt, previous = latest(RUNTIME, stage)
            if previous and previous.get('ok'):
                if args.action == 'all':
                    continue
                raise Stop('STAGE_ALREADY_PASSED')
            require(not previous or args.action == 'resume', 'EXPLICIT_RESUME_REQUIRED')
            require(execute(RUNTIME, users, stage, JOBS[stage], invoke, diagnose, attempt+1), 'STAGE_FAILED')
    return 0


if __name__ == '__main__':
    try:
        raise SystemExit(main())
    except Stop as error:
        print(json.dumps({'ok': False, 'error': str(error)}), flush=True)
        raise SystemExit(3)
