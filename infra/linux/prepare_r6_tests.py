"""Write an offline R6 scope manifest, or seal existing build artifacts. No network."""
import argparse
import hashlib
import json
import re
import subprocess
from datetime import datetime, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
RUNTIME = ROOT / 'infra/local/.runtime'
BASE = 9909126000000
GROUPS = {'a': (0, 20), 'b': (20, 20), 'c': (40, 50), 'dupes9': (90, 9),
          'smoke': (99, 1), 'd': (100, 50), 'dupes50': (150, 50)}
MODULES = ('order', 'payment', 'product', 'user', 'gateway')


def digest(path):
    h = hashlib.sha256()
    with path.open('rb') as stream:
        for block in iter(lambda: stream.read(1048576), b''):
            h.update(block)
    return h.hexdigest()


def plan():
    covered = [i for offset, count in GROUPS.values() for i in range(offset, offset + count)]
    assert sorted(covered) == list(range(200))
    assert len(set(covered)) == 200
    return {'schema': 'morrow-r6-test-scope-v1', 'mode': 'TEST',
            'createdUtc': datetime.now(timezone.utc).isoformat(timespec='seconds'),
            'executionStatus': 'NOT_RUN', 'fixtureCount': 200, 'stockPerSku': 4,
            'spuRange': [BASE + 1, BASE + 200], 'skuRange': [BASE + 501, BASE + 700],
            'spuTag': 'MORROW-R6-TEST', 'phonePattern': '19900006%03d',
            'registrationPhonePattern': '19900007%03d', 'registrationCount': 20,
            'registrationFixtureMode': 'REAL_API_NOT_SEEDED',
            'groups': {k: {'offset': v[0], 'count': v[1],
                           'skuRange': [BASE + 501 + v[0], BASE + 500 + v[0] + v[1]]}
                       for k, v in GROUPS.items()},
            'baselineExpected': {'orders': 200, 'paidFee': 3980000, 'refundedFee': 3980000,
                                 'stock': 800, 'lockStock': 0, 'pointBalance': 0},
            'stockRace': {'status': 'SCRIPT_REQUIRED', 'sku': str(BASE + 1501),
                          'spu': str(BASE + 1001), 'buyers': 50, 'available': 1,
                          'expectedSuccessfulReservations': 1},
            'registration': {'status': 'SCRIPT_REQUIRED', 'concurrency': 20,
                             'captchaRequired': True, 'smsSinkLoopbackOnly': True,
                             'ipHourlySmsLimit': 30, 'rateLimitMustRemainEnabled': True},
            'readSteps': [{'vus': n, 'seconds': 35} for n in (50, 100, 200)],
            'endurance': {'vus': 100, 'seconds': 1200, 'mode': 'READ_ONLY'},
            'gates': {'newDeadlocks': 0, 'newLockTimeouts': 0,
                      'duplicatePaymentOrRefund': 0, 'residualSessions': 0},
            'fifthRoundEvidence': '../Morrow-第五轮云端压力与交易并发测试-2026-12-30.json',
            'notes': ['This is an offline scope, not an executed result.',
                      'Do not reuse R5 users, SKUs, keys or journals.',
                      'Same-SKU contention and registration require dedicated scripts.',
                      'Deploy candidate SHA256 must match the sealed build.']}


def write(path, value):
    if path.is_symlink():
        raise ValueError('Output must be a regular file')
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(path.suffix + '.new')
    with tmp.open('x', encoding='utf-8') as stream:
        json.dump(value, stream, ensure_ascii=False, indent=2)
        stream.write('\n')
    tmp.replace(path)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--seal', metavar='RELEASE', help='seal existing build hashes, no rebuild or upload')
    args = parser.parse_args()
    value = plan()
    destination = RUNTIME / 'r6-test-plan.json'
    if args.seal:
        if not re.fullmatch(r'[a-z0-9][a-z0-9.-]{5,79}', args.seal):
            parser.error('Invalid release identifier')
        fingerprint = json.loads(subprocess.check_output(
            ['pwsh', '-NoProfile', '-File', str(ROOT / 'infra/linux/source-fingerprints.ps1'),
             '-RepoRoot', str(ROOT)], text=True, encoding='utf-8-sig'))
        jars = {name: ROOT / f'backend/mall4cloud-{name}/target/mall4cloud-{name}.jar' for name in MODULES}
        if any(p.is_symlink() or not p.is_file() for p in jars.values()):
            raise ValueError('Current five module JARs are required')
        value['release'] = args.seal
        value['gitBase'] = subprocess.check_output(['git', '-C', str(ROOT), 'rev-parse', 'HEAD'], text=True).strip()
        value['sourceFingerprint'] = fingerprint
        value['artifactSHA256'] = {k: digest(p) for k, p in jars.items()}
        value['gatewayConfigSHA256'] = digest(ROOT / 'infra/local/nacos/mall4cloud-gateway.yml')
        value['readScriptSHA256'] = digest(ROOT / 'infra/linux/load_r6_read.js')
        value['sealMeaning'] = 'File hashes only; source-to-JAR and release acceptance must be checked separately.'
        destination = RUNTIME / 'r6-test-seal.json'
    write(destination, value)
    print(destination)
    print('200 unique transaction slots; baseline payment/refund each 3980000 fen; cloud execution NOT_RUN')


if __name__ == '__main__':
    main()
