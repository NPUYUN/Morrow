"""Shared, read-only release inventory and integrity checks."""
import hashlib
import json
from pathlib import Path
import subprocess

SERVICES = ('leaf','rbac','user','multishop','platform','biz','product','search','auth','payment','order','gateway')
SITES = ('consumer','merchant','platform')
UPSTREAM = 'docs/upstream/doc/中间件docker-compse一键安装'
REQUIRED = (
    'infra/local/docker-compose.yml', 'infra/linux/apps.compose.yml',
    'infra/linux/Dockerfile', 'infra/linux/nginx.conf', 'infra/linux/manage.py',
    'infra/linux/release_support.py', 'infra/linux/edge-nginx.conf.example',
    'infra/local/migration-registry.json', 'infra/local/scripts/start-infra.ps1',
    'infra/local/scripts/prepare.ps1', 'infra/local/scripts/apply-migrations.ps1',
    'infra/local/scripts/common.ps1', 'infra/local/scripts/recovery-schema.ps1',
    'infra/local/scripts/new-env.ps1', 'infra/local/requirements.txt',
    'database/seed/morrow-demo.sql.template', 'infra/linux/demo_cloud.py',
    'infra/linux/smoke_cloud.py', 'infra/linux/ecs_runtime.py', 'infra/linux/trade_cloud.py',
    'infra/local/scripts/configure-nacos.ps1', 'infra/local/scripts/initialize-minio.ps1',
    'infra/local/scripts/initialize-search.ps1', 'infra/local/scripts/write-local-access.py',
    'infra/local/rocketmq/broker.conf', 'infra/local/seata/application.yml',
    'infra/local/clamav/clamdscan.conf', 'infra/local/clamav/healthcheck.sh',
    'infra/local/elasticsearch/product-index.json', 'infra/local/elasticsearch/order-index.json',
    'infra/local/scripts/seed-complete-access.py', 'infra/local/scripts/seed-complete-site.py',
    'infra/local/scripts/management_demo_context.py', 'infra/local/scripts/complete_runtime.py',
    'infra/backup/backup-db.sh', 'infra/backup/restore-db-isolated.sh',
    'database/mall4cloud-all.sql', 'database/upstream-middleware/mall4cloud_nacos.sql',
    'database/upstream-middleware/mall4cloud_seata.sql', 'docs/api/openapi-v1.json',
    UPSTREAM + '/canal/conf/canal.properties',
    UPSTREAM + '/canal/conf/example/instance.properties',
    UPSTREAM + '/elasticsearch/plugins/analysis-ik/plugin-descriptor.properties',
    UPSTREAM + '/elasticsearch/plugins/analysis-ik/elasticsearch-analysis-ik-7.17.21.jar',
)
REQUIRED += tuple('infra/local/nacos/' + name + '.yml'
                  for name in ('application', *('mall4cloud-' + s for s in SERVICES)))

def digest(path):
    h = hashlib.sha256()
    with Path(path).open('rb') as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b''):
            h.update(chunk)
    return h.hexdigest()

def migrations(root):
    registry = json.loads((root / 'infra/local/migration-registry.json').read_text(encoding='utf-8-sig'))
    entries = sorted(registry['migrations'], key=lambda item: item['order'])
    orders = [item['order'] for item in entries]
    ids = [item['id'] for item in entries]
    if registry['formatVersion'] != 1 or not orders or len(set(orders)) != len(orders) or len(set(ids)) != len(ids):
        raise ValueError('Invalid migration registry')
    history = registry['historyMigration']
    if history in ids or any(not isinstance(name, str) or not name.endswith('.sql') or
                             not all(c.isascii() and (c.isalnum() or c in '_.-') for c in name)
                             for name in [*ids, history]):
        raise ValueError('Unsafe migration name')
    sql_dir = root / 'database/migrations'
    expected = set(ids) | {history}
    actual = {path.name for path in sql_dir.glob('*.sql')}
    if actual != expected:
        raise ValueError('Migration files differ from registry')
    return ids

def required_files(root):
    names = list(REQUIRED)
    names += ['database/migrations/' + name for name in migrations(root)]
    registry = json.loads((root / 'infra/local/migration-registry.json').read_text(encoding='utf-8-sig'))
    names.append('database/migrations/' + registry['historyMigration'])
    names += [f'backend/mall4cloud-{s}/target/mall4cloud-{s}.jar' for s in SERVICES]
    names += [f'frontend/morrow-{s}/dist/index.html' for s in SITES]
    return names

def source_inventory(root):
    # Include tracked working-tree contents and explicitly owned new release
    # files. Do not sweep other contributors' untracked data into a release.
    paths = subprocess.check_output(
        ['git','-C',str(root),'ls-files','-z','--cached',
         'infra','database',UPSTREAM + '/canal/conf',UPSTREAM + '/elasticsearch/plugins/analysis-ik']
    ).decode('utf-8').split('\0')
    for name in ('release_support.py','source-fingerprints.ps1','CLOUD-ACCEPTANCE.md',
                 'edge-nginx.conf.example','verify-deployment.py','tests/test_deployment.py',
                 'demo_cloud.py', 'smoke_cloud.py', 'ecs_runtime.py', 'trade_cloud.py',
                 'tests/test_demo_cloud.py', 'tests/test_smoke_cloud.py', 'tests/test_ecs_runtime.py'):
        relative = 'infra/linux/' + name
        if (root / relative).is_file():
            paths.append(relative)
    result = []
    for name in sorted(set(filter(None, paths))):
        rel = Path(name)
        if '.runtime' in rel.parts or '__pycache__' in rel.parts or rel.name.startswith('.env'):
            continue
        if rel.suffix.lower() in {'.pem','.key','.p12','.pfx','.jks','.pyc','.log'}:
            continue
        path = root / rel
        if not path.resolve().is_relative_to(root.resolve()) or any((root / part).is_symlink() for part in (rel, *rel.parents)):
            raise ValueError('Symlink in release inventory: ' + name)
        if path.is_file():
            result.append(name)
    return result

def verify_release(root):
    root = root.resolve()
    manifest = json.loads((root / 'release-manifest.json').read_text(encoding='utf-8-sig'))
    if manifest.get('formatVersion') != 1 or not isinstance(manifest.get('files'), dict):
        raise ValueError('Unsupported release manifest')
    files = manifest['files']
    for name, expected in files.items():
        if not isinstance(name, str) or '\\' in name or Path(name).is_absolute() or '..' in Path(name).parts:
            raise ValueError('Unsafe release path')
        if not isinstance(expected, str) or len(expected) != 64 or any(c not in '0123456789abcdef' for c in expected):
            raise ValueError('Invalid release digest')
        target = (root / name).resolve()
        if not target.is_relative_to(root) or not target.is_file() or digest(target) != expected:
            raise ValueError('Missing, unsafe or changed release file: ' + name)
    if not set(required_files(root)).issubset(files):
        raise ValueError('Release omits required runtime files')
    if manifest.get('migrations') != migrations(root):
        raise ValueError('Release migration list differs from registry')
    return manifest
