"""Build a private SSH deployment kit from a verified release and offline dependencies."""
import argparse
import io
import json
from pathlib import Path
import re
import subprocess
import sys
import tarfile
import tempfile

from release_support import UPSTREAM, digest, required_files, verify_release

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
RELEASES = ROOT/'infra/local/.runtime/releases'
ARCHIVES = ('middleware.tar','java.tar','release.tar','support.tar')
FILES = (*ARCHIVES,'RELEASE','bootstrap-ecs.sh')


def regular(archive, name, data):
    item = tarfile.TarInfo(name)
    item.size = len(data)
    item.mode = 0o644
    archive.addfile(item, io.BytesIO(data))


def add(archive, path, name):
    if path.is_symlink() or not path.is_file():
        raise ValueError('Expected regular file: '+name)
    item = tarfile.TarInfo(name)
    item.size = path.stat().st_size
    item.mode = 0o644
    with path.open('rb') as f:
        archive.addfile(item, f)


def image_list(path):
    with tarfile.open(path) as archive:
        index = json.load(archive.extractfile('index.json'))
        result = {}
        for item in index['manifests']:
            name = item['annotations']['io.containerd.image.name'].removeprefix('docker.io/library/').removeprefix('docker.io/')
            if not re.fullmatch(r'[a-z0-9][a-zA-Z0-9._/:-]+',name) or not re.fullmatch('sha256:[a-f0-9]{64}',item['digest']):
                raise ValueError('Unexpected image reference')
            result[name] = item['digest']
    return result


def support(kit):
    images = image_list(kit/'middleware.tar')
    java = image_list(kit/'java.tar')
    if len(images)!=10 or len(java)!=1:
        raise ValueError('Expected 10 middleware/web images and 1 Java runtime')
    j = next(iter(java))
    if not j.startswith('morrow-ecs-java:'):
        raise ValueError('Expected prebuilt Morrow runtime')
    images.update(java)
    with tarfile.open(kit/'support.tar.next', 'w') as a:
        for name in ('powershell','docker-ce','docker-ce-cli','containerd.io','docker-compose-plugin'):
            add(a, kit/(name+'.deb'),name+'.deb')
        for name in ('signatures/main.cvd','signatures/bytecode.cvd','signatures/daily.cld'):
            add(a,kit/name,name)
        for glob, minimum in (('apt/*.deb', 1),('wheels/*.whl', 2)):
            found = sorted(kit.glob(glob))
            if len(found) < minimum:
                raise ValueError('Missing '+glob)
            for f in found:
                add(a, f, f.relative_to(kit).as_posix())
        regular(a,'images.lock',''.join(f'{sha} {name}\n' for name,sha in images.items()).encode())
        regular(a,'java.name',(j+'\n').encode())
        regular(a,'java.id',(java[j]+'\n').encode())
    (kit/'support.tar.next').replace(kit/'support.tar')


def app(kit, runtime):
    with tempfile.TemporaryDirectory(dir=RELEASES, prefix='stage-ecs-') as staging:
        release = Path(staging)/'package'
        subprocess.run([sys.executable,HERE/'package-release.py','--runtime',runtime,'--output',release],check=True)
        manifest = verify_release(release)
        # Only the executable release and required schemas/templates go to ECS.
        allowed = set(required_files(release)) | {'.env.example','database/mall4cloud_user_area_data.sql'}
        for name in list(manifest['files']):
            if name not in allowed and not name.startswith(('frontend/', UPSTREAM+'/elasticsearch/plugins/analysis-ik/',
                    'infra/backup/')):
                del manifest['files'][name]
                continue
            if Path(name).suffix.lower() in ('.pem','.key','.env','.pfx','.log','.jks','.p12','.pyc') or '.runtime/' in name:
                raise ValueError('Private file was not excluded: '+name)
        for name in ('.env.example','infra/linux/demo_cloud.py','infra/linux/ecs_runtime.py','infra/linux/smoke_cloud.py',
                     'frontend/morrow-consumer/dist/consumer/daily-inspiration.jpg'):
            if name not in manifest['files']:
                raise ValueError('Missing cloud dependency: '+name)
        (release/'release-manifest.json').write_text(json.dumps(manifest,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
        verify_release(release)
        with tarfile.open(kit/'release.tar.next', 'w') as a:
            for name in ('release-manifest.json',*manifest['files']):
                add(a, release/name, name)
        (kit/'release.tar.next').replace(kit/'release.tar')
        print('Verified files:',len(manifest['files']),'registered migrations:',len(manifest['migrations']))


def seal(kit):
    with tarfile.open(kit/'release.tar') as a:
        manifest = json.load(a.extractfile('release-manifest.json'))
    (kit/'bootstrap-ecs.sh').write_bytes((HERE/'bootstrap-ecs.sh').read_bytes().replace(b'\r\n',b'\n'))
    hashes = {name:digest(kit/name) for name in ARCHIVES}
    import hashlib
    ident = hashlib.sha256((''.join(hashes.values()) + digest(kit/'bootstrap-ecs.sh')).encode()).hexdigest()[:12]
    version = manifest['commit'][:7]+'-'+ident
    (kit/'RELEASE').write_bytes((version+'\n').encode())
    for file in FILES[len(ARCHIVES):]:
        hashes[file] = digest(kit/file)
    (kit/'SHA256SUMS').write_bytes(''.join(f'{h}  {file}\n' for file,h in hashes.items()).encode())
    print(version,'sealed bytes:',sum((kit/f).stat().st_size for f in FILES))


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--kit',type=Path,required=True)
    p.add_argument('--runtime',type=Path)
    p.add_argument('--support',action='store_true',help='assemble pre-downloaded DEBs, signatures and wheels')
    args=p.parse_args()
    kit=args.kit.resolve(strict=True)
    if kit.parent!=RELEASES.resolve() or not kit.name.startswith('ecs-'):
        raise SystemExit('Use a dedicated ecs-* child of the release cache')
    if args.support:
        support(kit)
    if args.runtime:
        app(kit,args.runtime)
    seal(kit)


if __name__=='__main__':
    main()
