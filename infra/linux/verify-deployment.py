#!/usr/bin/env python3
"""Read-only deployment layout checks. Does not start Docker or contact services."""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile

from release_support import REQUIRED, SERVICES, migrations, source_inventory

ROOT = Path(__file__).resolve().parents[2]

def check(root):
    checks = []
    def require(condition, label):
        if not condition:
            raise ValueError(label)
        checks.append(label)

    ids = migrations(root)
    registry = json.loads((root/'infra/local/migration-registry.json').read_text(encoding='utf-8-sig'))
    require(max(e['order'] for e in registry['migrations']) >= 730, 'registry reaches 730')
    require(bool(ids), 'registered SQL files exist')
    inventory = set(source_inventory(root))
    for name in REQUIRED:
        require((root/name).is_file(), 'dependency ' + name)
        if name.startswith(('infra/','database/','docs/upstream/')):
            require(name in inventory, 'packaged dependency ' + name)

    app = json.loads((root/'infra/linux/apps.compose.yml').read_text(encoding='utf-8-sig'))['services']
    require(set(app) == set(SERVICES) | {'nginx'}, '12 applications and nginx declared')
    ports = set()
    for service in SERVICES:
        spec = app[service]
        require(spec.get('network_mode') == 'host', service + ' host network')
        bootstrap = (root/f'backend/mall4cloud-{service}/src/main/resources/bootstrap.yml').read_text(encoding='utf-8-sig')
        port = re.search(r'(?m)^  port:\s*(\d+)\s*$', bootstrap)
        require(bool(port), service + ' bootstrap port')
        override = [re.fullmatch(r'--server\.port=(\d+)', arg) for arg in spec.get('command', [])]
        value = int(next((match.group(1) for match in override if match), port.group(1)))
        require(value not in ports, service + ' unique port')
        ports.add(value)
        health = ' '.join(spec['healthcheck']['test'])
        path = '/actuator/health' if service == 'gateway' else '/feign/insider/health'
        require(f'127.0.0.1:{value}{path}' in health, service + ' health matches bootstrap')
        require(service == 'gateway' or '$${MORROW_FEIGN_SECRET}' in health, service + ' protected health')
        require(any(f'mall4cloud-{service}.jar:/app/service.jar:ro' in v for v in spec['volumes']),
                service + ' read-only JAR')
    nginx = (root/'infra/linux/nginx.conf').read_text(encoding='utf-8-sig')
    for port in (5180,5181,5182):
        require(f'127.0.0.1:{port}' in nginx, 'site listener ' + str(port))
    require(nginx.count('proxy_pass http://127.0.0.1:8000/;') == 3, 'three /api gateway proxies')
    template = (root/'infra/linux/runtime.env.example').read_text(encoding='utf-8-sig')
    require('MORROW_MARKETING_TRANSACTIONS_ENABLED=false' in template, 'marketing disabled by default')
    require('MORROW_PAYMENT_ADAPTER=disabled' in template, 'payment disabled by default')
    require('MORROW_AUTH_SMS_TEST_SINK_ENABLED=false' in template, 'SMS test sink disabled by default')
    return checks

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--compose', action='store_true', help='also validate Compose syntax without interpolation')
    args = parser.parse_args()
    checks = check(ROOT)
    if args.compose:
        # Use a synthetic environment, never the operator's .env or daemon.
        with tempfile.TemporaryDirectory() as tmp:
            env_file = Path(tmp)/'synthetic.env'
            template = (ROOT/'.env.example').read_text(encoding='utf-8-sig')
            env_file.write_text(template.replace('replace-me', 'offline-fixture'), encoding='utf-8')
            prefixes = ('MORROW_','MYSQL_','MINIO_','NACOS_','REDIS_','CANAL_','ELASTIC_','SEATA_','CLAMAV_')
            env = {key: value for key, value in os.environ.items() if not key.startswith(prefixes)}
            env.update(MORROW_ENV_FILE=str(env_file), MORROW_RELEASE_ROOT=ROOT.as_posix(),
                       MORROW_RUNTIME_DIR=Path(tmp).as_posix(), MORROW_COMPOSE_PROJECT='morrow-offline-check',
                       MORROW_HOST_IP='172.17.0.1', MORROW_ROCKETMQ_BIND_IP='172.17.0.1',
                       MORROW_ROCKETMQ_CONFIG=(ROOT/'infra/local/rocketmq/broker.conf').as_posix(),
                       MORROW_SEATA_ADVERTISED_IP='172.17.0.1')
            command = ['docker','compose','--env-file',str(env_file),'-f',str(ROOT/'infra/local/docker-compose.yml'),
                       '-f',str(ROOT/'infra/linux/apps.compose.yml'),'--profile','app','config','--format','json']
            result = subprocess.run(command, env=env, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True, encoding='utf-8')
            if result.returncode:
                raise SystemExit('Compose configuration check failed; inspect the templates locally.')
            rendered = json.loads(result.stdout)['services']
            middleware = {'mysql','redis','nacos','elasticsearch','minio','clamav','rocketmq-namesrv',
                          'rocketmq-broker','canal','seata'}
            if not (set(SERVICES) | {'nginx'} | middleware).issubset(rendered):
                raise SystemExit('Compose is missing a required application or middleware service.')
            for name, spec in rendered.items():
                if not set(spec.get('depends_on', {})).issubset(rendered):
                    raise SystemExit('Compose dependency missing for ' + name)
        checks.extend(['Compose syntax and synthetic interpolation', 'Compose services and dependencies'])
    print(f'PASS: {len(checks)} offline checks; no services or databases contacted.')

if __name__ == '__main__':
    main()
