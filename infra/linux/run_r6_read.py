"""Bounded R6 TEST read/endurance runner, executed on the existing course host."""
import argparse
import fcntl
import hashlib
import json
import os
from pathlib import Path
import signal
import statistics
import subprocess
import sys
import time

sys.path.insert(0, 'infra/linux')
import demo_cloud as demo
import ecs_runtime as ecs

RUNTIME = Path('/srv/morrow/runtime')
BASE = Path('/opt/morrow/releases/59f2c8b-7326eefda193')


def digest(path):
    h = hashlib.sha256()
    with path.open('rb') as stream:
        for part in iter(lambda: stream.read(1048576), b''):
            h.update(part)
    return h.hexdigest()


def memory():
    return int(next(x.split()[1] for x in Path('/proc/meminfo').read_text().splitlines()
                    if x.startswith('MemAvailable:'))) // 1024


def cpu():
    fields = list(map(int, Path('/proc/stat').read_text().splitlines()[0].split()[1:9]))
    return sum(fields), fields[3] + fields[4]


def guard():
    assert __debug__ and sys.platform == 'linux' and os.geteuid() == 0
    assert Path.cwd() == ecs.ROOT == BASE and ecs.RUNTIME == RUNTIME
    assert Path(__file__).resolve().parent == RUNTIME and not RUNTIME.is_symlink()
    assert RUNTIME.stat().st_uid == 0 and RUNTIME.stat().st_mode & 0o077 == 0
    config = ecs.read_settings(ecs.ENV)
    ecs.validate(config, config['MORROW_HOST_IP'])
    assert config['MORROW_COMPOSE_PROJECT'] == ecs.PROJECT == 'morrow-ecs-test'
    assert config['MORROW_PAYMENT_ADAPTER'] == 'test'
    assert config['MORROW_AUTH_SMS_TEST_SINK_ENABLED'] == 'true'
    assert config['MORROW_PAYMENT_TEST_CONTROL_ENABLED'] == 'true'
    assert (ecs.ENV.parent / 'ecs-stage').read_text().strip() == 'PASS'
    seal_path = RUNTIME / 'r6-test-seal.json'
    assert seal_path.is_file() and not seal_path.is_symlink()
    seal = json.loads(seal_path.read_text())
    assert seal['schema'] == 'morrow-r6-test-scope-v1' and seal['mode'] == 'TEST'
    assert 'r6' in seal['release'] and seal['executionStatus'] == 'NOT_RUN'
    assert digest(RUNTIME / 'load_r6_read.js') == seal['readScriptSHA256']
    for service, expected in seal['artifactSHA256'].items():
        container = demo.owned(ecs.PROJECT, service)
        mounts = json.loads(demo.docker('inspect', '--format', '{{json .Mounts}}', container))
        targets = [x for x in mounts if x['Destination'] == '/app/service.jar']
        assert len(targets) == 1 and targets[0]['Type'] == 'bind' and targets[0]['RW'] is False
        jar = Path(targets[0]['Source'])
        assert jar.is_file() and not jar.is_symlink() and digest(jar) == expected
    ecs.inspect_stack()
    return seal


def run(seal, vus, seconds):
    name = f'r6-read-{vus}-{seconds}'
    summary = RUNTIME / (name + '-k6.json')
    result = RUNTIME / ('result-' + name + '.json')
    log = RUNTIME / (name + '.log')
    assert not any(os.path.lexists(p) for p in (summary, result, log))
    assert memory() >= 2048
    assert subprocess.run(['pgrep', '-x', 'k6'], stdout=subprocess.DEVNULL).returncode == 1
    samples = []
    started = time.monotonic()
    stop = ''
    with log.open('x') as stream:
        child = subprocess.Popen([str(RUNTIME / 'k6'), 'run', '-q', '--no-usage-report',
                                  '--summary-export', str(summary),
                                  '-e', 'MORROW_R6_TEST_GUARD=verified',
                                  '-e', 'USERS=' + str(vus), '-e', 'SECONDS_TEST=' + str(seconds),
                                  str(RUNTIME / 'load_r6_read.js')], stdout=stream, stderr=stream)
        last = cpu()
        try:
            while child.poll() is None:
                time.sleep(1)
                current = cpu()
                busy = 100 * (1 - (current[1] - last[1]) / max(1, current[0] - last[0]))
                last = current
                available = memory()
                samples.append([round(busy, 2), available])
                if available < 2048 or (len(samples) >= 10 and min(x[0] for x in samples[-10:]) > 93):
                    stop = 'RESOURCE_GUARD'
                    child.send_signal(signal.SIGINT)
                    break
        finally:
            if child.poll() is None:
                child.send_signal(signal.SIGINT)
                try:
                    child.wait(12)
                except subprocess.TimeoutExpired:
                    child.kill()
                    child.wait()
    report = {'release': seal['release'], 'name': name, 'vus': vus, 'seconds': seconds,
              'exit': child.returncode, 'stop': stop,
              'elapsed': round(time.monotonic() - started, 2),
              'cpuAvg': round(statistics.mean(x[0] for x in samples), 2) if samples else None,
              'cpuMax': max((x[0] for x in samples), default=None),
              'minAvailableMiB': min((x[1] for x in samples), default=None), 'metrics': {}}
    if summary.is_file():
        values = json.loads(summary.read_text())['metrics']
        for key in ['http_reqs', 'http_req_duration', 'business_errors', 'bad_replies', 'limited',
                    'server_errors', 'endpoint_search', 'endpoint_detail', 'endpoint_categories']:
            report['metrics'][key] = values.get(key)
    metrics = report['metrics']
    report['ok'] = (child.returncode == 0 and not stop and bool(metrics)
                    and metrics['bad_replies']['count'] == 0 and metrics['limited']['count'] == 0
                    and metrics['server_errors']['count'] == 0)
    ecs.atomic_private(result, json.dumps(report))
    print(json.dumps(report), flush=True)
    assert report['ok'], 'Read run failed; retain evidence before any further run'
    ecs.inspect_stack()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('mode', choices=['read', 'endurance'])
    args = parser.parse_args()
    os.umask(0o077)
    seal = guard()
    with (RUNTIME / 'trade.lock').open('a') as lock:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        for vus in ([50, 100, 200] if args.mode == 'read' else [100]):
            run(seal, vus, 35 if args.mode == 'read' else 1200)


if __name__ == '__main__':
    main()
