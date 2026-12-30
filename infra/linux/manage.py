#!/usr/bin/env python3
"""Linux release lifecycle. Never deletes volumes or downgrades database schemas."""
import argparse
import hashlib
import ipaddress
import json
import os
from pathlib import Path
import platform
import re
import shutil
import socket
import subprocess
import sys
sys.dont_write_bytecode = True
from release_support import SERVICES as SERVICE_NAMES, verify_release

SERVICES = list(SERVICE_NAMES)
ROOT = Path(__file__).resolve().parents[2]

def private_host_address(value):
    try: host = ipaddress.IPv4Address(value)
    except ipaddress.AddressValueError:raise ValueError('Set MORROW_HOST_IP to the Linux host IPv4 reachable from middleware containers') from None
    if not any(host in ipaddress.IPv4Network(net) for net in ('10.0.0.0/8','172.16.0.0/12','192.168.0.0/16')):
        raise ValueError('MORROW_HOST_IP must be a container-reachable private host IPv4')
    return host

def render_broker(template, host):
    if template.count('brokerIP1=host.docker.internal') != 1:
        raise ValueError('Unexpected RocketMQ broker template')
    return template.replace('brokerIP1=host.docker.internal', 'brokerIP1='+str(host))

def run(*args, capture=False, env=None):
    return subprocess.run([str(x) for x in args], check=True, text=True,
                          stdout=subprocess.PIPE if capture else None, env=env).stdout

def read_settings(path, allow_identical=False):
    values = {}
    for line in path.read_text(encoding='utf-8-sig').splitlines():
        if not line.strip() or line.lstrip().startswith('#'):continue
        key, sep, value = line.partition('=')
        if not sep or not re.fullmatch(r'[A-Z][A-Z0-9_]*', key):
            raise ValueError('Invalid or duplicate configuration key')
        if key in values and not (allow_identical and values[key] == value.strip()):
            raise ValueError('Invalid or duplicate configuration key')
        values[key] = value.strip()
    return values

def compatible_release(current, target):
    if target['migrations'][:len(current['migrations'])] != current['migrations']:
        raise ValueError('Target migration order is not compatible; use an isolated restore')
    for name, checksum in current['files'].items():
        if name.startswith('database/migrations/') and target['files'].get(name) != checksum:
            raise ValueError('Target changes an existing migration: ' + name)

def image_tag(manifest):
    files = manifest['files']
    inputs = [files['infra/linux/Dockerfile']]
    inputs += [files[f'backend/mall4cloud-{s}/target/mall4cloud-{s}.jar'] for s in SERVICES]
    return 'morrow-java17:' + hashlib.sha256(''.join(inputs).encode()).hexdigest()[:24]

def check_prebuilt_java(tag, expected):
    """An explicit image pin must match the local image for this release."""
    if expected is None:
        return False
    if not re.fullmatch(r'sha256:[0-9a-f]{64}', expected):
        raise ValueError('MORROW_PREBUILT_JAVA_ID must be a full sha256 image ID')
    try:
        actual = run('docker', 'image', 'inspect', '--format', '{{.Id}}', tag, capture=True)
    except (OSError, subprocess.CalledProcessError) as error:
        raise RuntimeError('Cannot inspect the pinned Java image: ' + tag) from error
    if actual.strip() != expected:
        raise ValueError('Local Java image ID differs from MORROW_PREBUILT_JAVA_ID: ' + tag)
    return True

def verify(release):
    manifest = verify_release(release)
    print('Release files verified:', len(manifest['files']))
    return manifest

def main():
    parser=argparse.ArgumentParser()
    parser.add_argument('action',choices=['verify','init','start','stop','status','logs','upgrade','rollback'])
    parser.add_argument('--env',type=Path)
    parser.add_argument('--runtime',type=Path)
    parser.add_argument('--release',type=Path)
    parser.add_argument('--backup-settings',type=Path)
    parser.add_argument('--service',default='order',choices=SERVICES+['nginx','mysql','redis','nacos','seata','canal','elasticsearch','rocketmq-namesrv','rocketmq-broker','minio','clamav'])
    args=parser.parse_args()
    manifest=verify(ROOT)
    if args.action=='verify': return
    if platform.system()!='Linux': raise RuntimeError('Lifecycle commands require Linux; verify is portable.')
    if not args.env or not args.runtime: raise ValueError('--env and --runtime are required')
    env=args.env.resolve(strict=True);runtime=args.runtime.resolve()
    if env.stat().st_mode & 0o077: raise ValueError('Environment file must have mode 0600')
    if runtime==ROOT or runtime.is_relative_to(ROOT) or not runtime.is_relative_to(Path('/srv/morrow')) or runtime==Path('/srv/morrow'): raise ValueError('Keep runtime in a dedicated child of /srv/morrow, outside the release')
    if not (env.is_relative_to(Path('/etc/morrow')) or env.is_relative_to(runtime)):
        raise ValueError('Keep the environment under /etc/morrow or the dedicated runtime')
    if runtime.exists() and runtime.stat().st_mode & 0o077:raise ValueError('Runtime directory must be private')
    settings = read_settings(env, allow_identical=True)
    reserved = {'MORROW_ENV_FILE','MORROW_RUNTIME_ROOT','MORROW_DEPLOYMENT_RUNTIME_ROOT','MORROW_RELEASE_ROOT',
                'MORROW_ROCKETMQ_BIND_IP','MORROW_ROCKETMQ_CONFIG','MORROW_SEATA_ADVERTISED_IP','MORROW_JAVA_IMAGE'}
    if reserved.intersection(settings):raise ValueError('Environment contains managed deployment keys')
    pin = 'MORROW_PREBUILT_JAVA_ID'
    if pin in settings and pin in os.environ and os.environ[pin] != settings[pin]:
        raise ValueError('Conflicting MORROW_PREBUILT_JAVA_ID settings')
    os.environ.update(settings)
    project=settings.get('MORROW_COMPOSE_PROJECT','')
    if not re.fullmatch(r'morrow-[a-z0-9-]+', project):raise ValueError('Use a dedicated morrow-* project')
    host=private_host_address(settings.get('MORROW_HOST_IP',''))
    if args.action in ('init','start','upgrade','rollback'):
        # Java reads the env_file directly. PowerShell defaults are not inherited.
        if settings.get('NACOS_HOST') != '127.0.0.1' or settings.get('NACOS_PORT', '8848') != '8848':
            raise ValueError('Set NACOS_HOST=127.0.0.1 and NACOS_PORT=8848 in the Linux environment file')
        try:
            with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as probe:
                probe.bind((str(host), 0))
        except OSError:
            raise ValueError('MORROW_HOST_IP is not bindable on this host') from None
    if settings.get('MORROW_RUNTIME_DIR') != str(runtime):raise ValueError('Set MORROW_RUNTIME_DIR in the private environment to the exact --runtime path')
    broker_config = runtime/'rocketmq/broker.conf'
    os.environ.update(MORROW_ENV_FILE=str(env),MORROW_RUNTIME_ROOT=str(runtime),MORROW_DEPLOYMENT_RUNTIME_ROOT=str(runtime),MORROW_RUNTIME_DIR=str(runtime),MORROW_RELEASE_ROOT=str(ROOT),MORROW_COMPOSE_PROJECT=project,
                      MORROW_ROCKETMQ_BIND_IP=str(host),MORROW_ROCKETMQ_CONFIG=str(broker_config),MORROW_SEATA_ADVERTISED_IP='127.0.0.1',
                      MORROW_JAVA_IMAGE=image_tag(manifest),PYTHONDONTWRITEBYTECODE='1')
    runtime.mkdir(parents=True,exist_ok=True,mode=0o700)
    base=['docker','compose','--project-name',project,'--env-file',str(env),'-f',str(ROOT/'infra/local/docker-compose.yml'),'-f',str(ROOT/'infra/linux/apps.compose.yml')]
    if args.action in ['upgrade','rollback']:
        if not args.release:raise ValueError('Choose a verified release directory with --release')
        target=args.release.resolve(strict=True);target_manifest=verify(target)
        # Compatibility gate before stopping anything. Schema downgrades are never automatic.
        compatible_release(manifest,target_manifest)
        check_prebuilt_java(image_tag(target_manifest), os.environ.get(pin))
        if not args.backup_settings:raise ValueError('Upgrade/rollback requires --backup-settings for the existing encrypted backup workflow')
        backup_settings=args.backup_settings.resolve(strict=True)
        if backup_settings.is_relative_to(ROOT) or backup_settings.stat().st_mode & 0o077:raise ValueError('Keep backup settings outside the release with mode 0600')
        backup = read_settings(backup_settings)
        if any(not key.startswith('MORROW_') for key in backup):raise ValueError('Unexpected backup setting')
        if not all(backup.get(key) for key in ('MORROW_REPO_ROOT','MORROW_ENV_FILE','MORROW_COMPOSE_FILE')):
            raise ValueError('Backup settings must identify the active release, environment and Compose file')
        if Path(backup.get('MORROW_REPO_ROOT','')).resolve() != ROOT or Path(backup.get('MORROW_ENV_FILE','')).resolve() != env:
            raise ValueError('Backup settings do not target the active release and environment')
        compose = Path(backup.get('MORROW_COMPOSE_FILE','')).resolve(strict=True)
        if json.loads(compose.read_text(encoding='utf-8')).get('name') != project:
            raise ValueError('Backup Compose project differs from the active project')
        run('bash',ROOT/'infra/backup/backup-db.sh',env={**os.environ,**backup})
        run(*base,'--profile','app','stop',*SERVICES,'nginx')
        run(sys.executable,target/'infra/linux/manage.py','start','--env',env,'--runtime',runtime)
        return
    if args.action in ['init','start']:
        if not shutil.which('pwsh'):raise RuntimeError('PowerShell 7 is required for the shared migration/bootstrap scripts')
        if args.action == 'start':
            # Reject a missing or stale offline image before starting middleware or migrations.
            prebuilt = check_prebuilt_java(image_tag(manifest), os.environ.get(pin))
        # The Windows broker advertises host.docker.internal. Linux Engine does
        # not resolve that name by default, and Canal needs a reachable address.
        broker_text = (ROOT/'infra/local/rocketmq/broker.conf').read_text(encoding='utf-8')
        broker_config.parent.mkdir(parents=True,exist_ok=True)
        broker_config.write_text(render_broker(broker_text,host),encoding='utf-8')
        # The broker runs under its own UID. The enclosing runtime stays 0700.
        broker_config.chmod(0o644)
        run('pwsh','-NoProfile','-File',ROOT/'infra/local/scripts/start-infra.ps1','-SkipLiveSeed')
        # Identity/legal fixture writes are an explicit initialization action only.
        if args.action=='init':
            run(sys.executable,ROOT/'infra/local/scripts/seed-complete-access.py','--env-file',env,'--project',project)
            run(sys.executable,ROOT/'infra/local/scripts/seed-complete-site.py','--env-file',env,'--project',project)
            run(sys.executable,ROOT/'infra/local/scripts/write-local-access.py','--env-file',env)
        # Persist the fully resolved configuration privately for the existing encrypted backup tools.
        rendered=run(*base,'--profile','app','config','--format','json',capture=True)
        config_path=runtime/'compose.resolved.json'
        descriptor=os.open(config_path,os.O_WRONLY|os.O_CREAT|os.O_TRUNC,0o600)
        with os.fdopen(descriptor,'w') as stream:stream.write(rendered)
        os.chmod(config_path,0o600)
        if args.action=='init':return
        if prebuilt:
            # Bootstrap can take many minutes, so recheck the tag at point of use.
            check_prebuilt_java(image_tag(manifest), os.environ[pin])
        else:
            run(*base,'--profile','app','build','leaf')
        for service in SERVICES:run(*base,'--profile','app','up','-d','--no-build','--pull','never','--wait','--wait-timeout','300',service)
        run(*base,'--profile','app','up','-d','--wait','nginx')
    elif args.action=='stop':run(*base,'--profile','app','stop','nginx',*SERVICES)
    elif args.action=='status':run(*base,'--profile','app','ps')
    elif args.action=='logs':run(*base,'--profile','app','logs','--tail','100',args.service)

if __name__=='__main__':main()
