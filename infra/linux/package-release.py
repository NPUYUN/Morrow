#!/usr/bin/env python3
"""Verify and package existing builds without copying private runtime files."""
import argparse
import json
from pathlib import Path
import shutil
import subprocess

from release_support import SERVICES, SITES, REQUIRED, digest, migrations, source_inventory, verify_release

ROOT = Path(__file__).resolve().parents[2]
PUBLIC_DOCS = (
    'docs/交接/本地完整软件最终交付-2026-12-12.md',
    'docs/交接/本地完整软件课程与规则覆盖-2026-12-12.csv',
    'docs/交接/本地完整软件接口执行清单-2026-12-11.csv',
    'docs/testing/本地完整软件整体测试计划-2026-12-11.md',
    'docs/使用指南-本地完整软件.md', 'docs/管理与运维-本地完整软件.md',
    'docs/版本锁定.md', 'docs/接口映射.md', 'docs/演示路径.md',
    'docs/多端交付与打包准备.md', 'docs/api/openapi-v1.json',
    'docs/api/error-codes-v1.json', 'docs/api/课程220条源操作映射.csv',
)

def read_json(path):
    return json.loads(path.read_text(encoding='utf-8-sig'))

def check_inputs(runtime):
    backend = read_json(runtime / 'backend-build.json')
    sites = read_json(runtime / 'site-build.json')
    pids = read_json(runtime / 'backend-pids.json')
    fingerprints = json.loads(subprocess.check_output(
        ['pwsh','-NoProfile','-File',str(ROOT / 'infra/linux/source-fingerprints.ps1'),'-RepoRoot',str(ROOT)],
        text=True, encoding='utf-8-sig'))
    if backend['sourceFingerprint'].upper() != fingerprints['backend'].upper():
        raise ValueError('Backend sources differ from the recorded build; rebuild before packaging')
    if sites['sourceFingerprint'].upper() != fingerprints['site'].upper():
        raise ValueError('Site sources differ from the recorded build; rebuild before packaging')
    for name in SERVICES:
        service = 'mall4cloud-' + name
        jar = ROOT / f'backend/{service}/target/{service}.jar'
        record = pids[service]
        if record['sourceFingerprint'].upper() != backend['sourceFingerprint'].upper():
            raise ValueError('Recorded backend process has a different source fingerprint: ' + service)
        actual = digest(jar).upper()
        if actual != backend['jarSha256'][service].upper() or actual != record['jarSha256'].upper():
            raise ValueError('Backend artifact differs: ' + service)
    expected = {key.replace('\\', '/'): value.upper() for key, value in sites['artifacts'].items()}
    actual = {}
    for site in SITES:
        dist = ROOT / f'frontend/morrow-{site}/dist'
        if not (dist / 'index.html').is_file():
            raise ValueError('Missing site entry: ' + site)
        for file in dist.rglob('*'):
            if file.is_symlink():
                raise ValueError('Symlink in site artifact: ' + site)
            if file.is_file():
                actual[site + '/' + file.relative_to(dist).as_posix()] = digest(file).upper()
    if actual != expected:
        raise ValueError('Site artifacts differ from the recorded build')
    inventory = source_inventory(ROOT)
    missing = [name for name in REQUIRED if not (ROOT / name).is_file()]
    if missing:
        raise ValueError('Missing release dependency: ' + missing[0])
    for name in PUBLIC_DOCS:
        if not (ROOT / name).is_file():
            raise ValueError('Missing public documentation: ' + name)
    # Required files under inventoried trees must actually be included.
    for name in REQUIRED:
        if name.startswith(('infra/', 'database/', 'docs/upstream/')) and name not in inventory:
            raise ValueError('Required file excluded from inventory: ' + name)
    return backend, sites, inventory

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--runtime', type=Path, required=True)
    parser.add_argument('--output', type=Path)
    parser.add_argument('--check', action='store_true', help='verify inputs without writing a release')
    args = parser.parse_args()
    if not args.check and not args.output:
        parser.error('--output is required unless --check is used')
    runtime = args.runtime.resolve(strict=True)
    backend, sites, inventory = check_inputs(runtime)
    if args.check:
        print('Release inputs verified; no files written.')
        return
    output = args.output.resolve()
    allowed = (ROOT / 'infra/local/.runtime/releases').resolve()
    if not output.is_relative_to(allowed) or output == allowed or output.exists():
        raise ValueError('Choose a new child of infra/local/.runtime/releases')
    output.mkdir(parents=True)
    try:
        for relative in inventory + ['.env.example', *PUBLIC_DOCS]:
            target = output / relative
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(ROOT / relative, target)
        for name in SERVICES:
            service = 'mall4cloud-' + name
            relative = f'backend/{service}/target/{service}.jar'
            target = output / relative
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(ROOT / relative, target)
        for site in SITES:
            relative = f'frontend/morrow-{site}/dist'
            shutil.copytree(ROOT / relative, output / relative)
        files = {file.relative_to(output).as_posix(): digest(file)
                 for file in sorted(output.rglob('*')) if file.is_file()}
        manifest = {
            'formatVersion': 1,
            'commit': subprocess.check_output(['git','rev-parse','HEAD'],cwd=ROOT,text=True).strip(),
            'backendFingerprint': backend['sourceFingerprint'],
            'siteFingerprint': sites['sourceFingerprint'],
            'migrations': migrations(ROOT), 'files': files, 'linuxRuntimeVerified': False
        }
        (output / 'release-manifest.json').write_text(
            json.dumps(manifest, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
        verify_release(output)
        # Refuse a package if source or build artifacts changed while copying.
        check_inputs(runtime)
        print('Packaged and verified release:', output)
    except Exception:
        print('Incomplete package retained for inspection:', output)
        raise

if __name__ == '__main__':
    try:
        main()
    except (ValueError, OSError, KeyError, subprocess.CalledProcessError) as error:
        raise SystemExit('Release check failed: ' + str(error)) from None
