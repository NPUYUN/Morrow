"""Read actual catalog API against the verified restored copy, using a SELECT-only DB identity."""
from pathlib import Path
import argparse,json,subprocess,secrets,time,re,urllib.parse
from management_demo_context import parse_env_file
ROOT=Path(__file__).resolve().parents[3]
p=argparse.ArgumentParser();p.add_argument('--runtime',type=Path,required=True);p.add_argument('--suffix',default='');a=p.parse_args();r=a.runtime.resolve(strict=True)
if not r.is_relative_to((ROOT/'infra/local/.runtime').resolve()) or not r.name.startswith('regression-'):raise SystemExit('Dedicated regression runtime required')
restored=json.loads((r/'restore-result.json').read_text());volume=restored['restoredVolumes'][0];info=json.loads(subprocess.check_output(['docker','volume','inspect',volume]))[0]
if info.get('Labels',{}).get('morrow.regression.restore')!=r.name:raise SystemExit('Refuse unowned restored data')
source=json.loads((r/'backup-manifest.json').read_text());old=source['sourceRuntime'];original=parse_env_file(Path(old)/'local.env');fresh=parse_env_file(r/'fresh/local.env');label='morrow.regression.restore='+r.name
if a.suffix and not re.fullmatch(r'[a-z0-9-]{1,20}',a.suffix):raise SystemExit('Invalid suffix')
mysql=r.name+'-restore-read-db'+('-'+a.suffix if a.suffix else '');service=r.name+'-restore-read-product'+('-'+a.suffix if a.suffix else '')
def command(*args,**kw):
 try:return subprocess.run(list(args),check=True,capture_output=True,**kw).stdout
 except subprocess.CalledProcessError:raise RuntimeError('Isolated restoration command failed; credentials and SQL withheld') from None
users=command('docker','ps','-aq','--filter','volume='+volume).decode().split()
for item in users:
 mounted=json.loads(command('docker','inspect',item))[0]
 if mounted['State']['Running'] or mounted['Config'].get('Labels',{}).get('morrow.regression.restore')!=r.name:raise SystemExit('Restored volume already in use or shared with an unowned container')
command('docker','run','-d','--name',mysql,'--network','host','--memory','512m','--label',label,'--env-file',str(r/'restore-private.env'),'-v',volume+':/var/lib/mysql','mysql:8.0.35','--port=13307','--bind-address=127.0.0.1','--default-time-zone=+00:00','--innodb-buffer-pool-size=64M')
def sql(query):return command('docker','exec','-i',mysql,'sh','-c','MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot -h127.0.0.1 -P13307 -N -B',input=query.encode())
for n in range(60):
 try:
  if sql('SELECT 1;').strip()==b'1':break
 except subprocess.CalledProcessError:pass
 time.sleep(1)
else:raise SystemExit('Restored read DB not ready')
password=secrets.token_hex(24);sql("CREATE USER IF NOT EXISTS 'morrow_restore_read'@'%' IDENTIFIED BY '"+password+"'; ALTER USER 'morrow_restore_read'@'%' IDENTIFIED BY '"+password+"'; GRANT SELECT ON mall4cloud_product.* TO 'morrow_restore_read'@'%';")
envfile=r/'restore-read-private.env';config=dict(fresh,MYSQL_APP_USER='morrow_restore_read',MYSQL_APP_PASSWORD=password,NACOS_HOST='127.0.0.1',NACOS_PORT='8848');envfile.write_text(''.join(k+'='+v+'\n' for k,v in config.items()),encoding='utf-8')
redis=command('docker','ps','--filter','label=com.docker.compose.project='+fresh['MORROW_COMPOSE_PROJECT'],'--filter','label=com.docker.compose.service=redis','--format','{{.ID}}').decode().strip()
redisDb=None
for index in range(15,0,-1):
 if command('docker','exec',redis,'sh','-c','REDISCLI_AUTH="$REDIS_PASSWORD" redis-cli -n "$1" DBSIZE','sh',str(index)).strip()==b'0':redisDb=index;break
if redisDb is None:raise SystemExit('No unused isolated Redis database; nothing cleared')
jar=ROOT/'backend/mall4cloud-product/target/mall4cloud-product.jar'
args=['docker','run','-d','--name',service,'--network','host','--memory','512m','--cpus','2','--label',label,'--env-file',str(envfile),'--add-host','host.docker.internal:127.0.0.1','-v',str(jar)+':/app/service.jar:ro','--entrypoint','java','morrow-java17:regression-7c6064d2','-Xmx128m','-XX:ActiveProcessorCount=2','-Duser.timezone=UTC','-jar','/app/service.jar','--spring.profiles.active=local','--server.address=127.0.0.1','--server.port=19104','--spring.cloud.nacos.discovery.register-enabled=false','--spring.main.lazy-initialization=true','--spring.data.redis.database='+str(redisDb),'--spring.datasource.url=jdbc:mysql://127.0.0.1:13307/mall4cloud_product?useUnicode=true&characterEncoding=utf8&serverTimezone=UTC&forceConnectionTimeZoneToSession=true&useSSL=false&allowPublicKeyRetrieval=true','--rocketmq.consumer.listeners.stock-unlock-topic.stock-unlock-topic=false','--rocketmq.consumer.listeners.order-notify-stock-topic.order-notify-stock-topic=false']
command(*args)
response=None
for n in range(100):
 try:
  raw=command('docker','exec',service,'curl','-fsS','http://127.0.0.1:19104/ua/category/category_list?shopId=0&parentId=0');response=json.loads(raw)
  if response.get('code')=='00000':break
 except (subprocess.CalledProcessError,ValueError):pass
 time.sleep(1)
else:
 command('docker','logs',service);raise SystemExit('Actual restored catalog API not ready; private container logs retained')
expected=int(sql('SELECT COUNT(*) FROM mall4cloud_product.category WHERE shop_id=0 AND parent_id=0 AND status=1;'))
result={'status':'PASS' if len(response['data'])==expected and expected>0 else 'FAIL','api':'GET /ua/category/category_list?shopId=0&parentId=0','expectedTopLevelCategories':expected,'actualTopLevelCategories':len(response['data']),'databaseIdentity':'SELECT_ONLY','emptyCacheDatabase':redisDb,'activeReadOnlyConnections':int(sql("SELECT COUNT(*) FROM performance_schema.threads WHERE PROCESSLIST_USER='morrow_restore_read';")),'originalVolumesModified':False,'jarSha256':__import__('hashlib').sha256(jar.read_bytes()).hexdigest(),'readService':service,'restoredVolume':volume}
(r/'restore-business-api.json').write_text(json.dumps(result,indent=2),encoding='utf-8');command('docker','stop','--timeout','10',service,mysql)
print('Restored actual business API',result['status'],'categories',expected)
if result['status']!='PASS':raise SystemExit(1)
