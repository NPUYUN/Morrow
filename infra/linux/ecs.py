"""Morrow ECS client. Only 'deploy' installs software. OpenSSH reads the local key."""
import argparse
from hashlib import sha256
import ipaddress
import json
from pathlib import Path
import re
import shlex
import shutil
import subprocess
import sys
import tarfile

from pack_ecs import FILES, HERE, RELEASES
from release_support import digest

PORTS = ((15180,5180),(15181,5181),(15182,5182),(19000,9000))
PROBE = r"""set -eu
. /etc/os-release
test "$ID" = ubuntu && test "$VERSION_ID" = 22.04 && test "$(uname -m)" = x86_64 || exit 40
test -d /run/systemd/system
command -v sha256sum >/dev/null
command -v ss >/dev/null
command -v systemd-run >/dev/null
printf 'Target: %s, CPUs: %s, ' "$PRETTY_NAME" "$(nproc)"
awk '/^MemTotal:/{printf "RAM %.1f GiB\n",$2/1048576}' /proc/meminfo
df -Ph /opt "$HOME" /srv
lsblk -o NAME,TYPE,SIZE,FSTYPE,MOUNTPOINT
"""


def verify(kit):
    checks = kit/'SHA256SUMS'
    expected = {}
    for row in checks.read_text(encoding='ascii').splitlines():
        value, name = row.split('  ',1)
        if name not in FILES or name in expected or not re.fullmatch('[a-f0-9]{64}',value):
            raise ValueError('Malformed kit checksum list')
        expected[name] = value
    if set(expected)!=set(FILES):
        raise ValueError('Incomplete kit')
    for name, value in expected.items():
        if (kit/name).is_symlink() or digest(kit/name)!=value:
            raise ValueError('Corrupt file: '+name)
    if (kit/'bootstrap-ecs.sh').read_bytes() != (HERE/'bootstrap-ecs.sh').read_bytes().replace(b'\r\n',b'\n'):
        raise ValueError('Bootstrap changed since sealing')
    with tarfile.open(kit/'release.tar') as archive:
        manifest = json.load(archive.extractfile('release-manifest.json'))
        if set(archive.getnames()) != set(manifest['files']) | {'release-manifest.json'}:
            raise ValueError('Unlisted release files')
        for name, value in manifest['files'].items():
            if (HERE.parents[1]/name).is_file() and digest(HERE.parents[1]/name)!=value:
                raise ValueError('Local release input changed: '+name)
    expected['SHA256SUMS']=digest(checks)
    print('Local SHA-256 verified:',kit.name,'files:',len(manifest['files']),'migrations:',len(manifest['migrations']),flush=True)
    return expected


def prefix_hash(path, count):
    result = sha256()
    with path.open('rb') as f:
        while count:
            part = f.read(min(count,1024*1024))
            if not part:
                raise ValueError('Source too short')
            result.update(part)
            count -= len(part)
    return result.hexdigest()


class Host:
    def __init__(self,args,kit):
        key=args.key.resolve(strict=True)
        ip=ipaddress.IPv4Address(args.host)
        if not ip.is_global or ip.is_multicast or not key.is_file() or key.is_relative_to(kit):
            raise ValueError('Need the assigned ECS public IPv4 address and a local private key outside the kit')
        self.address=args.user+'@'+str(ip)
        self.sudo='' if args.user=='root' else 'sudo -n '
        self.ssh=['ssh','-F','none','-i',str(key),'-o','BatchMode=yes','-o','IdentitiesOnly=yes',
                  '-o','ForwardAgent=no','-o','ServerAliveInterval=15','-o','ServerAliveCountMax=6',
                  '-o','ConnectTimeout=15','-o','StrictHostKeyChecking=accept-new',
                  '-o','UserKnownHostsFile="'+(RELEASES.parent/'ecs_known_hosts').as_posix()+'"']

    def run(self, cmd, *, root=False, capture=False):
        if root:
            cmd = self.sudo + 'bash -ec ' + shlex.quote(cmd)
        result = subprocess.run(self.ssh+['-T',self.address,cmd],stdin=subprocess.DEVNULL,
                                check=True,stdout=subprocess.PIPE if capture else None)
        return result.stdout.decode().strip() if capture else None

    def upload(self, path, remote, expected):
        # No credentials or environment files may be uploaded. Resume only a
        # byte-for-byte prefix of the same kit. All remote names are fixed.
        if path.name not in (*FILES,'SHA256SUMS'):
            raise ValueError('Unlisted upload')
        target = remote+'/'+path.name
        status=self.run(f'test ! -L {target} || exit 42; if test -f {target}; then stat -c %s {target}; sha256sum {target}; fi',capture=True)
        offset = 0
        if status:
            n,sha,_ = status.split()
            offset=int(n)
            if offset == path.stat().st_size and sha==expected:
                print('Already verified:',path.name,flush=True)
                return
            if offset>=path.stat().st_size or prefix_hash(path,offset)!=sha:
                raise ValueError('Remote partial file mismatch: '+path.name)
        print('Sending',path.name,'from',offset,'of',path.stat().st_size,flush=True)
        cmd = f'umask 077; test ! -L {target} && cat >> {target} && echo "{expected}  {target}" | sha256sum --check --quiet'
        with path.open('rb') as f, subprocess.Popen(self.ssh+['-T',self.address,cmd],stdin=subprocess.PIPE) as proc:
            f.seek(offset)
            with proc.stdin:
                shutil.copyfileobj(f,proc.stdin,length=1024*1024)
            if proc.wait():
                raise RuntimeError('Transfer interrupted: '+path.name+'; repeat deploy to resume')

    def forward(self):
        args = [arg for local,remote in PORTS for arg in ('-L',f'127.0.0.1:{local}:127.0.0.1:{remote}')]
        subprocess.run(self.ssh+['-N','-T','-o','ExitOnForwardFailure=yes',*args,self.address],check=True)


def main():
    p = argparse.ArgumentParser(description=__doc__,allow_abbrev=False)
    p.add_argument('action',choices=['verify','rehearse','probe','deploy','status','tunnel','smoke','trade-test'])
    p.add_argument('--kit',type=Path,required=True)
    p.add_argument('--host')
    p.add_argument('--key',type=Path)
    p.add_argument('--user',choices=['root','ubuntu'],default='root')
    args=p.parse_args()
    kit=args.kit.resolve(strict=True)
    if kit.parent!=RELEASES.resolve() or not kit.name.startswith('ecs-'):
        p.error('Use a prepared ecs-* kit under the local release cache')
    release=(kit/'RELEASE').read_text('ascii').strip()
    if not re.fullmatch('[a-f0-9]{7,40}-[a-f0-9]{12}',release):
        p.error('Invalid release')
    if args.action in ('deploy','verify','rehearse'):
        expected=verify(kit)
    if args.action=='verify':
        return
    if args.action=='rehearse':
        subprocess.run(['docker','run','--rm','--network','none','-v',str(kit)+':/kit:ro','ubuntu:22.04',
                        'bash','/kit/bootstrap-ecs.sh','rehearse'],check=True)
        return
    if not args.host or not args.key:
        p.error('Supply --host with the EIP and --key with a local file path')
    host=Host(args,kit)
    if args.action=='tunnel':
        return host.forward()
    if args.action=='status':
        return host.run("systemctl show morrow-ecs-bootstrap.service -p ActiveState -p Result -p ExecMainStatus || true; "
                        "if test -f /root/morrow-ecs.exit; then cat /root/morrow-ecs.exit; fi; "
                        "if test -f /etc/morrow/ecs-stage; then cat /etc/morrow/ecs-stage; fi; "
                        "for report in /srv/morrow/runtime/{catalog,smoke,quote}.json; do if test -f \"$report\"; then cat \"$report\"; fi; done",root=True)
    if args.action=='smoke':
        return host.run(f'cd /opt/morrow/releases/{release}; /opt/morrow/venv/bin/python -B infra/linux/ecs_runtime.py check; '
                        '/opt/morrow/venv/bin/python -B infra/linux/smoke_cloud.py --concurrency 2 --requests 12',root=True)
    if args.action=='trade-test':
        return host.run(f'test "$(cat /etc/morrow/ecs-release)" = {release}; cd /opt/morrow/releases/{release}; '
                        '/opt/morrow/venv/bin/python -B infra/linux/trade_cloud.py --test-only',root=True)
    host.run(PROBE,root=True)
    if args.action=='probe':
        return
    host.run(f"""if command -v cloud-init >/dev/null; then cloud-init status --wait || exit 49; fi
    if test -f /etc/morrow/ecs-release; then
        test "$(cat /etc/morrow/ecs-release)" = {release}
        ! systemctl is-active --quiet morrow-ecs-bootstrap.service || exit 45
        if test "$(cat /etc/morrow/ecs-stage)" = PASS; then echo 'Already deployed; use smoke'; exit 46; fi
    else
        for path in /etc/morrow /opt/morrow /srv/morrow/runtime /var/lib/docker /var/lib/containerd; do
          if test -e "$path"; then echo "Existing path: $path"; exit 47; fi
        done
        test "$(df -Pm /opt | awk 'END{{print $4}}')" -ge 36000
    fi""", root=True)
    directory = '.morrow-upload-'+release
    host.run(f'umask 077; test ! -L {directory} && mkdir -p {directory} && chmod 700 {directory}')
    for name,value in expected.items():
        host.upload(kit/name,directory,value)
    remote = host.run(f'cd {directory} && pwd -P',capture=True)
    if not re.fullmatch(r'/(root|home/ubuntu)/\.morrow-upload-'+release, remote):
        raise ValueError('Unexpected server staging path')
    checksum=expected['SHA256SUMS']
    host.run(f"""cd {remote}
        echo '{checksum}  SHA256SUMS' | sha256sum --check --quiet
        sha256sum --check --quiet --strict SHA256SUMS
        systemd-run --collect --unit=morrow-ecs-bootstrap --property=UMask=0077 --property=Type=exec \
          --property=StandardOutput=append:/root/morrow-ecs.log --property=StandardError=inherit \
          /bin/bash {remote}/bootstrap-ecs.sh deploy""",root=True)
    print('Installation started. Use status to check the private deployment and smoke reports.')


if __name__=='__main__':
    try:
        main()
    except subprocess.CalledProcessError as e:
        raise SystemExit('Command failed with exit code '+str(e.returncode)) from None
    except (RuntimeError,OSError,ValueError) as e:
        raise SystemExit(str(e)) from None
