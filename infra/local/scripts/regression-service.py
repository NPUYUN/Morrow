"""Restart one owned Windows service with explicit isolated TEST overrides; never normal runtime."""
import argparse,json,subprocess,time,os
from pathlib import Path
from management_demo_context import parse_env_file
import hashlib,re
p=argparse.ArgumentParser();p.add_argument('--runtime',type=Path,required=True);p.add_argument('--service',required=True);p.add_argument('--override',action='append',default=[]);p.add_argument('--stop-only',action='store_true');a=p.parse_args();r=a.runtime.resolve(strict=True)
ROOT=Path(__file__).resolve().parents[3]
if not r.is_relative_to((ROOT/'infra/local/.runtime').resolve()) or r.name!='fresh' or not r.parent.name.startswith('regression-'):raise SystemExit('Only dedicated regression/fresh runtime')
allowed={'mall4cloud-gateway':{},'mall4cloud-payment':{'morrow.balance.test-credit-enabled':{'true','false'},'morrow.payment.test-control-enabled':{'true','false'},'morrow.payment.test-outcome':{'PENDING','SUCCEEDED','FAILED','UNKNOWN'},'morrow.payment.test-refund-outcome':{'SUCCEEDED','FAILED','UNKNOWN'}},'mall4cloud-order':{'morrow.marketing.transactions-enabled':{'true','false'}},'mall4cloud-multishop':{'morrow.marketing.transactions-enabled':{'true','false'}}}
for item in a.override:
 key,_,value=item.partition('=')
 if value not in allowed.get(a.service,{}).get(key,set()):raise SystemExit('Unsupported isolated override')
f=r/'backend-pids.json';manifest=json.loads(f.read_text(encoding='utf-8-sig'));record=manifest[a.service]
config=parse_env_file(r/'local.env')
if config.get('MORROW_COMPOSE_PROJECT')!='morrow-'+r.parent.name: # project name may use the run suffix
 if not config.get('MORROW_COMPOSE_PROJECT','').startswith('morrow-regression-'):raise SystemExit('Invalid isolated project')
os.environ.update(config)
os.environ["NACOS_HOST"]=config.get("NACOS_HOST","127.0.0.1");os.environ["NACOS_PORT"]=config.get("NACOS_PORT","8848")
jar=Path(record['jarPath']).resolve(strict=True)
if not jar.is_relative_to((ROOT/'backend'/a.service/'target').resolve()):raise SystemExit('Jar outside service target')
if hashlib.sha256(jar.read_bytes()).hexdigest().lower()!=record['jarSha256'].lower():raise SystemExit('Jar hash mismatch')
raw=subprocess.check_output(['pwsh','-NoProfile','-Command',f'Get-CimInstance Win32_Process -Filter "ProcessId = {int(record["pid"])}" | Select-Object Name,CommandLine | ConvertTo-Json -Compress'])
if raw.strip():
 process=json.loads(raw)
 if process['Name'].lower()!='java.exe' or str(jar).lower() not in process['CommandLine'].lower():raise SystemExit('Ownership mismatch')
 subprocess.run(['pwsh','-NoProfile','-Command',f'Stop-Process -Id {int(record["pid"])} -ErrorAction Stop'],check=True,capture_output=True)
profile=record.get('runtimeProfile','');match=re.fullmatch(r'payment-test-(PENDING|SUCCEEDED|FAILED|UNKNOWN)(?:-refund-(PENDING|SUCCEEDED|FAILED|UNKNOWN))?(?:-retry-(SUCCEEDED|FAILED|UNKNOWN))?',profile)
if a.service=='mall4cloud-payment' and not match:raise SystemExit('Only explicit TEST payment instance')
if a.service!='mall4cloud-payment' and profile!='local':raise SystemExit('Only isolated local profile')
if a.stop_only:print('Stopped owned isolated service',a.service);raise SystemExit(0)
argv=[record['javaExecutable'],'-Xms32m','-Xmx256m','-XX:ReservedCodeCacheSize=64m','-Duser.timezone=UTC','-Djdk.net.hosts.file='+str(r/'java.hosts'),'-jar',str(jar),'--spring.profiles.active=local','--server.address=127.0.0.1','--spring.cloud.nacos.discovery.ip=127.0.0.1']
if match:argv+=['--morrow.payment.adapter=test','--morrow.payment.test-outcome='+match[1],'--morrow.payment.test-refund-outcome='+(match[2] or 'UNKNOWN')]
argv+=['--'+v for v in record.get('isolatedTestOverrides',[])]

keys={item.split('=')[0] for item in a.override};argv=[v for v in argv if not any(v.startswith('--'+k+'=') for k in keys)]+['--'+v for v in a.override]
time.sleep(2)
with (r/(a.service+'.out.log')).open('ab') as out,(r/(a.service+'.err.log')).open('ab') as err:
 child=subprocess.Popen(argv,cwd=Path(__file__).resolve().parents[3],stdout=out,stderr=err,creationflags=subprocess.CREATE_NO_WINDOW)
record['pid']=child.pid;record['isolatedTestOverrides']=[v[2:] for v in argv if any(v.startswith('--'+k+'=') for k in allowed[a.service])];f.write_text(json.dumps(manifest,indent=2),encoding='utf-8');print('Restarted owned isolated service',a.service,'PID',child.pid)

import urllib.request
for n in range(90):
 try:
  health=json.load(urllib.request.urlopen(urllib.request.Request('http://127.0.0.1:'+str({'mall4cloud-payment':9113,'mall4cloud-order':9106,'mall4cloud-multishop':9103,'mall4cloud-gateway':8000}[a.service])+('/actuator/health' if a.service=='mall4cloud-gateway' else '/feign/insider/health'),headers={config['MORROW_FEIGN_KEY']:config['MORROW_FEIGN_SECRET']}),timeout=2))
  if (health.get('status')=='UP' if a.service=='mall4cloud-gateway' else health.get('code')=='00000' and health.get('data',{}).get('status')=='UP'):print('Owned isolated service healthy');break
 except Exception:pass
 time.sleep(1)
else:raise SystemExit('Isolated restart health failed')
