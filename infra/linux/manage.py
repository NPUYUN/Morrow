#!/usr/bin/env python3
"""Linux release lifecycle. Never deletes volumes or downgrades database schemas."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import platform
import shutil
import subprocess

SERVICES = ['leaf','rbac','user','multishop','platform','biz','product','search','auth','payment','order','gateway']
ROOT = Path(__file__).resolve().parents[2]

def run(*args, capture=False):
    return subprocess.run([str(x) for x in args], check=True, text=True,
                          stdout=subprocess.PIPE if capture else None).stdout

def verify(release):
    manifest = json.loads((release/'release-manifest.json').read_text(encoding='utf-8-sig'))
    for relative, digest in manifest['files'].items():
        target = (release/relative).resolve()
        if not target.is_relative_to(release.resolve()) or not target.is_file():
            raise ValueError('Missing or unsafe release file: '+relative)
        if hashlib.sha256(target.read_bytes()).hexdigest() != digest:
            raise ValueError('Release digest differs: '+relative)
    for service in SERVICES:
        assert f'backend/mall4cloud-{service}/target/mall4cloud-{service}.jar' in manifest['files']
    for site in ['consumer','merchant','platform']:
        assert f'frontend/morrow-{site}/dist/index.html' in manifest['files']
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
    for line in env.read_text(encoding='utf-8-sig').splitlines():
        if not line.strip() or line.lstrip().startswith('#'):continue
        key,sep,value=line.partition('=')
        if not sep or not key.replace('_','').isalnum():raise ValueError('Invalid environment key')
        os.environ[key]=value.strip()
    project=os.environ.get('MORROW_COMPOSE_PROJECT','morrow-linux')
    if not project.startswith('morrow-') or any(c not in 'abcdefghijklmnopqrstuvwxyz0123456789-_' for c in project):raise ValueError('Use a dedicated morrow-* project')
    if os.environ.get('MORROW_HOST_IP') in [None,'auto','']:raise ValueError('Set MORROW_HOST_IP to the Linux host IPv4 reachable from middleware containers')
    os.environ.update(MORROW_ENV_FILE=str(env),MORROW_RUNTIME_ROOT=str(runtime),MORROW_DEPLOYMENT_RUNTIME_ROOT=str(runtime),MORROW_RUNTIME_DIR=str(runtime),MORROW_RELEASE_ROOT=str(ROOT),MORROW_COMPOSE_PROJECT=project)
    runtime.mkdir(parents=True,exist_ok=True,mode=0o700)
    base=['docker','compose','--project-name',project,'--env-file',str(env),'-f',str(ROOT/'infra/local/docker-compose.yml'),'-f',str(ROOT/'infra/linux/apps.compose.yml')]
    if args.action in ['upgrade','rollback']:
        if not args.release:raise ValueError('Choose a verified release directory with --release')
        target=args.release.resolve(strict=True);target_manifest=verify(target)
        # Compatibility gate before stopping anything. Schema downgrades are never automatic.
        required=set(manifest['migrations'])
        if not required.issubset(target_manifest['migrations']):raise ValueError('Target does not declare all current migrations; restore an isolated backup or supply a compatible release')
        if not args.backup_settings:raise ValueError('Upgrade/rollback requires --backup-settings for the existing encrypted backup workflow')
        backup_settings=args.backup_settings.resolve(strict=True)
        if backup_settings.is_relative_to(ROOT) or backup_settings.stat().st_mode & 0o077:raise ValueError('Keep backup settings outside the release with mode 0600')
        run('bash','-c','set -a; source "$1"; set +a; exec bash "$2"','morrow-backup',backup_settings,ROOT/'infra/backup/backup-db.sh')
        run(*base,'stop',*SERVICES,'nginx')
        run('python3',target/'infra/linux/manage.py','start','--env',env,'--runtime',runtime)
        return
    if args.action in ['init','start']:
        if not shutil.which('pwsh'):raise RuntimeError('PowerShell 7 is required for the shared migration/bootstrap scripts')
        run('pwsh','-NoProfile','-File',ROOT/'infra/local/scripts/start-infra.ps1')
        run('python3',ROOT/'infra/local/scripts/seed-complete-access.py','--env-file',env,'--project',project)
        run('python3',ROOT/'infra/local/scripts/seed-complete-site.py','--env-file',env,'--project',project)
        run('python3',ROOT/'infra/local/scripts/write-local-access.py','--env-file',env)
        # Persist the fully resolved configuration privately for the existing encrypted backup tools.
        rendered=run(*base,'config','--format','json',capture=True)
        config_path=runtime/'compose.resolved.json'
        descriptor=os.open(config_path,os.O_WRONLY|os.O_CREAT|os.O_TRUNC,0o600)
        with os.fdopen(descriptor,'w') as stream:stream.write(rendered)
        os.chmod(config_path,0o600)
        if args.action=='init':return
        run(*base,'build','leaf')
        for service in SERVICES:run(*base,'--profile','app','up','-d','--no-build','--wait','--wait-timeout','300',service)
        run(*base,'--profile','app','up','-d','--wait','nginx')
    elif args.action=='stop':run(*base,'--profile','app','stop')
    elif args.action=='status':run(*base,'--profile','app','ps')
    elif args.action=='logs':run(*base,'--profile','app','logs','--tail','100',args.service)

if __name__=='__main__':main()
