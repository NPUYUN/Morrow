"""Two local gateway processes and bounded read failover; this does not prove host-level HA."""
from pathlib import Path
import argparse,json,subprocess,os,time,urllib.request,http.server,threading,hashlib
from management_demo_context import parse_env_file
ROOT=Path(__file__).resolve().parents[3]
p=argparse.ArgumentParser();p.add_argument('--runtime',type=Path,required=True);a=p.parse_args();r=a.runtime.resolve(strict=True)
if not r.is_relative_to((ROOT/'infra/local/.runtime').resolve()) or r.name!='fresh' or not r.parent.name.startswith('regression-'):raise SystemExit('Dedicated fresh regression runtime required')
config=parse_env_file(r/'local.env');env=dict(os.environ,**config,NACOS_HOST='127.0.0.1',NACOS_PORT='8848');manifest=json.loads((r/'backend-pids.json').read_text(encoding='utf-8-sig'));record=manifest['mall4cloud-gateway'];jar=Path(record['jarPath']).resolve()
if not jar.is_relative_to((ROOT/'backend/mall4cloud-gateway/target').resolve()) or hashlib.sha256(jar.read_bytes()).hexdigest().lower()!=record['jarSha256'].lower():raise SystemExit('Gateway artifact mismatch')
report={'scope':'TWO_PROCESSES_ONE_HOST','checks':[],'noHostHAClaim':True,'baselineGatewayPid':record['pid'],'artifactSha256':record['jarSha256']};outfile=r/'regression-ha.json';secondary=None;server=None;stopped=False

def check(name,passed):
 report['checks'].append({'name':name,'passed':bool(passed)});outfile.write_text(json.dumps(report,indent=2),encoding='utf-8')
 if not passed:raise RuntimeError(name)
def get(port,path='/mall4cloud_product/ua/category/shop_category_list'):
 with urllib.request.urlopen('http://127.0.0.1:'+str(port)+path,timeout=5) as response:return json.load(response)
def original(stop):
 command=['python',str(ROOT/'infra/local/scripts/regression-service.py'),'--runtime',str(r),'--service','mall4cloud-gateway']+(['--stop-only']if stop else [])
 result=subprocess.run(command,check=True,capture_output=True,timeout=130)
 with(r/'ha-process-control.log').open('ab')as log:log.write(result.stdout)
class Proxy(http.server.BaseHTTPRequestHandler):
 failures=0;fallbacks=0
 def do_GET(self):
  if self.path!='/mall4cloud_product/ua/category/shop_category_list':self.send_error(404);return
  for index,port in enumerate([8000,18080]):
   try:
    value=get(port,self.path)
    if value.get('code')!='00000':raise RuntimeError()
    payload=json.dumps(value).encode();self.send_response(200);self.send_header('Content-Type','application/json');self.send_header('Content-Length',str(len(payload)));self.end_headers();self.wfile.write(payload)
    if index:self.__class__.fallbacks+=1
    return
   except Exception:self.__class__.failures+=1
  self.send_error(503)
 def log_message(self,*args):pass
try:
 with(r/'ha-gateway.out.log').open('ab')as out,(r/'ha-gateway.err.log').open('ab')as err:
  secondary=subprocess.Popen([record['javaExecutable'],'-Xms16m','-Xmx128m','-XX:ActiveProcessorCount=2','-XX:ReservedCodeCacheSize=32m','-Duser.timezone=UTC','-jar',str(jar),'--spring.profiles.active=local','--server.address=127.0.0.1','--server.port=18080','--spring.cloud.nacos.discovery.ip=127.0.0.1'],env=env,cwd=ROOT,stdout=out,stderr=err,creationflags=subprocess.CREATE_NO_WINDOW)
 report['secondaryGatewayPid']=secondary.pid
 for n in range(80):
  try:
   if get(18080,'/actuator/health').get('status')=='UP':break
  except Exception:pass
  time.sleep(1)
 else:raise RuntimeError('Secondary gateway not healthy')
 check('Both gateway processes serve the same catalog contract',get(8000)['code']=='00000' and get(18080)['code']=='00000')
 server=http.server.ThreadingHTTPServer(('127.0.0.1',18081),Proxy);threading.Thread(target=server.serve_forever,daemon=True).start()
 check('Loopback read proxy serves primary gateway',get(18081)['code']=='00000')
 original(True);stopped=True
 check('Surviving process serves reads after primary process stop',all(get(18081)['code']=='00000'for n in range(3)) and secondary.poll() is None)
 check('Read fallback was exercised rather than cached',Proxy.failures>=3 and Proxy.fallbacks>=3)
 original(False);stopped=False
 check('Original managed gateway recovers',get(8000)['code']=='00000')
 report['status']='PASS'
except Exception as error:report['status']='FAIL';report['failure']=str(error)
finally:
 if stopped:
  try:original(False)
  except Exception:report['restoreOriginalGateway']='FAILED'
 if server:server.shutdown();server.server_close()
 if secondary and secondary.poll() is None:secondary.terminate();secondary.wait(timeout=20)
 report['auxiliaryStopped']=secondary is None or secondary.poll()is not None;report['readFallbackCount']=Proxy.fallbacks;outfile.write_text(json.dumps(report,indent=2),encoding='utf-8')
print('Gateway process failover',report['status'],'checks',len(report['checks']))
if report['status']!='PASS':raise SystemExit(1)
