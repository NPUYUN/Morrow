#!/usr/bin/env python3
"""Package already verified Java/Web artifacts without copying runtime secrets."""
import argparse
import hashlib
import json
from pathlib import Path
import shutil
import subprocess

ROOT=Path(__file__).resolve().parents[2]
SERVICES=['leaf','rbac','user','multishop','platform','biz','product','search','auth','payment','order','gateway']

def main():
    parser=argparse.ArgumentParser()
    parser.add_argument('--runtime',type=Path,required=True)
    parser.add_argument('--output',type=Path,required=True)
    args=parser.parse_args()
    output=args.output.resolve()
    allowed=(ROOT/'infra/local/.runtime/releases').resolve()
    if not output.is_relative_to(allowed) or output==allowed or output.exists():raise ValueError('Choose a new child of infra/local/.runtime/releases')
    runtime=args.runtime.resolve(strict=True)
    backend=json.loads((runtime/'backend-build.json').read_text(encoding='utf-8-sig'))
    sites=json.loads((runtime/'site-build.json').read_text(encoding='utf-8-sig'))
    site_artifacts={key.replace('\\','/'):value for key,value in sites['artifacts'].items()}
    # Match the running candidates as well as the build ledger.
    pids=json.loads((runtime/'backend-pids.json').read_text(encoding='utf-8-sig'))
    for name in SERVICES:
        service='mall4cloud-'+name
        if pids[service]['sourceFingerprint']!=backend['sourceFingerprint']:raise ValueError('Running backend fingerprint differs')
        jar=ROOT/f'backend/{service}/target/{service}.jar'
        if hashlib.sha256(jar.read_bytes()).hexdigest().upper()!=backend['jarSha256'][service].upper():raise ValueError('Backend artifact differs: '+service)
    # Preserve the source layout expected by shared bootstrap/migration scripts.
    output.mkdir(parents=True)
    try:
        for directory in ['infra','database']:
            shutil.copytree(ROOT/directory,output/directory,ignore=shutil.ignore_patterns('.runtime','__pycache__','*.pyc','*.log','.env'),dirs_exist_ok=True)
        shutil.copy2(ROOT/'.env.example',output/'.env.example')
        for name in SERVICES:
            relative=f'backend/mall4cloud-{name}/target/mall4cloud-{name}.jar'
            target=output/relative;target.parent.mkdir(parents=True,exist_ok=True);shutil.copy2(ROOT/relative,target)
        for name in ['consumer','merchant','platform']:
            dist=ROOT/f'frontend/morrow-{name}/dist'
            for file in dist.rglob('*'):
                if file.is_file():
                    key=name+'/'+file.relative_to(dist).as_posix()
                    if site_artifacts.get(key,'').upper()!=hashlib.sha256(file.read_bytes()).hexdigest().upper():raise ValueError('Site artifact differs: '+key)
            shutil.copytree(dist,output/f'frontend/morrow-{name}/dist')
        public_docs=['docs/交接/本地完整软件最终交付-2026-12-12.md','docs/交接/本地完整软件课程与规则覆盖-2026-12-12.csv','docs/交接/本地完整软件接口执行清单-2026-12-11.csv','docs/testing/本地完整软件整体测试计划-2026-12-11.md','docs/使用指南-本地完整软件.md','docs/管理与运维-本地完整软件.md','docs/版本锁定.md','docs/接口映射.md','docs/演示路径.md','docs/多端交付与打包准备.md','docs/api/openapi-v1.json','docs/api/error-codes-v1.json','docs/api/课程220条源操作映射.csv']
        for relative in public_docs:
            target=output/relative;target.parent.mkdir(parents=True,exist_ok=True);shutil.copy2(ROOT/relative,target)
        files={file.relative_to(output).as_posix():hashlib.sha256(file.read_bytes()).hexdigest() for file in sorted(output.rglob('*')) if file.is_file()}
        manifest={'formatVersion':1,'commit':subprocess.check_output(['git','rev-parse','HEAD'],cwd=ROOT,text=True).strip(),'backendFingerprint':backend['sourceFingerprint'],'siteFingerprint':sites['sourceFingerprint'],'migrations':[m['id'] for m in json.loads((ROOT/'infra/local/migration-registry.json').read_text(encoding='utf-8-sig'))['migrations']],'files':files,'linuxRuntimeVerified':False}
        (output/'release-manifest.json').write_text(json.dumps(manifest,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
        print('Packaged immutable release:',output)
    except Exception:
        # Keep partial output for inspection; never overwrite or delete an existing release.
        print('Incomplete package retained for inspection:',output)
        raise

if __name__=='__main__':main()
