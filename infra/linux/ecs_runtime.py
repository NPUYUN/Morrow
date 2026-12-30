#!/usr/bin/env python3
"""Private, single-host TEST installation. This code never handles an SSH key."""
import argparse
import http.client
import ipaddress
import json
import os
from pathlib import Path
import secrets
import subprocess
import sys
import tempfile

sys.dont_write_bytecode = True
from manage import ROOT, SERVICES, image_tag, private_host_address, read_settings
from release_support import verify_release

ENV = Path('/etc/morrow/runtime.env')
RUNTIME = Path('/srv/morrow/runtime')
PROJECT = 'morrow-ecs-test'
ORIGINS = [f'http://127.0.0.1:{port}' for port in (15180, 15181, 15182)]
PROFILE = dict(
    MORROW_COMPOSE_PROJECT=PROJECT, MORROW_RUNTIME_DIR=str(RUNTIME),
    MORROW_SITE_PUBLIC_ORIGIN=ORIGINS[0], MORROW_FILE_PUBLIC_ORIGIN='http://127.0.0.1:19000',
    MINIO_API_CORS_ALLOW_ORIGIN=','.join(ORIGINS),
    MORROW_AUTH_CAPTCHA_PUBLIC_BASE_URL=ORIGINS[0] + '/api',
    NACOS_HOST='127.0.0.1', NACOS_PORT='8848',
    MORROW_PAYMENT_ADAPTER='test', MORROW_PAYMENT_TEST_OUTCOME='PENDING',
    MORROW_PAYMENT_TEST_CONTROL_ENABLED='true', MORROW_BALANCE_TEST_CREDIT_ENABLED='false',
    MORROW_AUTH_SMS_TEST_SINK_ENABLED='true', MORROW_MARKETING_TRANSACTIONS_ENABLED='true'
)


def check(condition, message):
    if not condition:
        raise RuntimeError(message)


def command(*args):
    return subprocess.check_output(args, text=True).strip()


def atomic_private(path, text, mode=0o600):
    with tempfile.NamedTemporaryFile('w', dir=path.parent, encoding='utf-8', delete=False) as file:
        file.write(text)
    os.chmod(file.name, mode)
    os.replace(file.name, path)


def validate(cfg, bridge):
    check(all(cfg.get(k) == v for k, v in PROFILE.items()), 'Refusing to change an existing deployment profile')
    check(cfg.get('MORROW_HOST_IP') == str(private_host_address(bridge)), 'Unexpected bridge address')
    check(len(cfg.get('NACOS_PASSWORD', '')) >= 32 and all(
        cfg.get(k) == cfg['NACOS_PASSWORD'] for k in (
            'SPRING_CLOUD_NACOS_DISCOVERY_PASSWORD', 'SPRING_CLOUD_NACOS_CONFIG_PASSWORD')),
        'Missing private Nacos overrides')
    check(not any('replace-me' in v or '\n' in v for v in cfg.values()), 'Unresolved configuration')
    check(not cfg.get('MORROW_INSIDE_EVENTS_SECRET'), 'External payment callback enabled')


def configure(bridge):
    import bcrypt
    private_host_address(bridge)
    if not ENV.exists():
        with tempfile.TemporaryDirectory(dir=ENV.parent) as d:
            new = Path(d) / 'generated.env'
            subprocess.run(['pwsh','-NoProfile','-File',ROOT/'infra/local/scripts/new-env.ps1',
                            '-OutputPath',new], check=True, stdout=subprocess.DEVNULL)
            cfg = read_settings(new, allow_identical=True)
        secret = secrets.token_hex(24)
        cfg.update(PROFILE, MORROW_HOST_IP=bridge, NACOS_PASSWORD=secret,
                   SPRING_CLOUD_NACOS_DISCOVERY_PASSWORD=secret, SPRING_CLOUD_NACOS_CONFIG_PASSWORD=secret)
        validate(cfg, bridge)
        atomic_private(ENV, ''.join(f'{k}={v}\n' for k,v in cfg.items()))
    check(not ENV.is_symlink() and not ENV.stat().st_mode & 0o077, 'Incorrect environment file permissions')
    cfg = read_settings(ENV)
    validate(cfg, bridge)
    # Executed by the MySQL entrypoint only on a new volume, after the upstream
    # Nacos schema. No changes to the 69 original migration files.
    sql = RUNTIME/'mysql-init/90-private-nacos.sql'
    sql.parent.mkdir(mode=0o755, exist_ok=True)
    if not sql.exists():
        value = bcrypt.hashpw(cfg['NACOS_PASSWORD'].encode(), bcrypt.gensalt(10, prefix=b'2a')).decode()
        atomic_private(sql, "UPDATE mall4cloud_nacos.users SET password='" + value + "' WHERE username='nacos';\n", 0o644)
    check(bcrypt.checkpw(cfg['NACOS_PASSWORD'].encode(), sql.read_text().split("'")[1].encode()),
          'Nacos initialization does not match the private profile')
    return cfg


def matches_listener(addr, expected):
    try:
        host = ipaddress.ip_address(addr.strip('[]'))
    except ValueError:
        return False
    if host.version == 6:
        host = host.ipv4_mapped
    return host == ipaddress.ip_address(expected)


def inspect_stack():
    rows = command('docker', 'ps', '-a', '--filter', 'label=com.docker.compose.project='+PROJECT,
                   '--format', '{{.ID}}').split()
    check(len(rows) == 23, 'Expected 10 middleware services, 12 applications and nginx')
    # Inspect status only. Container environment variables contain credentials.
    fmt = '{{index .Config.Labels "com.docker.compose.service"}} {{.State.Status}} {{if .State.Health}}{{.State.Health.Status}}{{else}}none{{end}}'
    lines = command('docker','inspect','--format',fmt,*rows).splitlines()
    healthy = set()
    for row in lines:
        service, state, health = row.split()
        check(state == 'running' and health in ('none','healthy'), 'Unhealthy service: '+service)
        if health == 'healthy':
            healthy.add(service)
    check(healthy.issuperset([*SERVICES,'nginx','clamav']), 'Missing required health checks')
    ports = {5180,5181,5182,8000,9000,9001,13306,6379,8848,9848,9849,9200,3310,9876,10909,10912,
             11111,7091,8091,9100,9101,9102,9103,9104,9105,9106,9108,9112,9113,9114}
    bridge = read_settings(ENV)['MORROW_HOST_IP']
    for line in command('ss','-lntH').splitlines():
        addr,port = line.split()[3].rsplit(':',1)
        if int(port) in ports or port == '10911':
            check(matches_listener(addr, bridge if port=='10911' else '127.0.0.1'), 'Unexpected listener on '+port)
    print(json.dumps(dict(containers=len(rows), healthChecks=len(healthy), listeners='private')))


def api(path, body=None, token=None, key=None):
    headers = {'locale':'zh_CN','Content-Type':'application/json'}
    if token:
        headers['Authorization'] = token
    if key:
        headers['Idempotency-Key'] = key
    conn = http.client.HTTPConnection('127.0.0.1',5180,timeout=15)
    try:
        conn.request('POST' if body is not None else 'GET', '/api/'+path,
                     json.dumps(body).encode() if body is not None else None, headers)
        res = conn.getresponse()
        check(res.status == 200, 'HTTP failure on '+path)
        data = json.loads(res.read())
        check(data.get('code') == '00000', 'Business failure on '+path)
        return data.get('data')
    finally:
        conn.close()


def login(cfg):
    check(cfg['MORROW_DEMO_PHONE']=='19900000000' and cfg['MORROW_DEMO_SKU_ID']=='9910000000012',
          'Expected dedicated demonstration user and SKU')
    token = api('mall4cloud_auth/ua/login',dict(principal=cfg['MORROW_DEMO_PHONE'],
                credentials=cfg['MORROW_DEMO_PASSWORD'],sysType=0))['accessToken']
    check(bool(token), 'No session')
    return token


def quotation(cfg,token):
    addresses = api('mall4cloud_user/user_addr/list',token=token)
    addr = next((a for a in addresses if a.get('addrId') and a.get('provinceId') and
                 a.get('cityId') and a.get('areaId')), None)
    check(addr, 'No valid destination for demo consumer')
    quote = api('mall4cloud_order/a/checkout/buy-now/quote',
                dict(skuId=cfg['MORROW_DEMO_SKU_ID'],count=1,addressId=addr['addrId'],points=0),token)
    check(quote.get('quoteId') and int(quote.get('payableFee',0))>0 and quote.get('shops'),
          'Invalid test quotation')
    return quote


def quote_probe(cfg):
    """One synthetic login and quote, never a submit, payment attempt or refund."""
    token = login(cfg)
    try:
        quotation(cfg,token)
        print(json.dumps(dict(login=True,validAddress=True,quote=True,submitted=False)))
    finally:
        api('mall4cloud_auth/login_out',{},token)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('action',choices=['configure','check','quote','image-tag'])
    parser.add_argument('--bridge')
    args = parser.parse_args()
    if args.action=='image-tag':
        print(image_tag(verify_release(ROOT)))
        return
    os.umask(0o077)
    check(sys.platform=='linux' and os.geteuid()==0, 'Expected Linux administrator')
    if args.action=='configure':
        configure(args.bridge)
        print('Private TEST settings verified')
        return
    cfg = read_settings(ENV)
    validate(cfg,cfg['MORROW_HOST_IP'])
    if args.action=='check':
        inspect_stack()
    else:
        quote_probe(cfg)


if __name__=='__main__':
    try:
        main()
    except RuntimeError as exc:
        raise SystemExit(str(exc)) from None
    except Exception as exc:
        raise SystemExit('ECS configuration or probe failed: '+type(exc).__name__) from None
