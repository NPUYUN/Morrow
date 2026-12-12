"""Verify an encrypted snapshot by restoring only NEW, labelled, network-isolated volumes."""
from pathlib import Path
import argparse,json,subprocess,hashlib,gzip,tarfile,io,time,sys
from management_demo_context import parse_env_file
ROOT=Path(__file__).resolve().parents[3]
p=argparse.ArgumentParser();p.add_argument('--runtime',type=Path,required=True);p.add_argument('--resume',action='store_true');a=p.parse_args();r=a.runtime.resolve(strict=True)
if not r.is_relative_to((ROOT/'infra/local/.runtime').resolve()):raise SystemExit('Use dedicated runtime')
m=json.loads((r/'backup-manifest.json').read_text());age=next((r/'tools').rglob('age.exe'));identity=m['identityLocation'];prefix=r.name+'-restore';label='morrow.regression.restore='+r.name
for filename,data in m['archives'].items():
 if hashlib.sha256((r/filename).read_bytes()).hexdigest()!=data['sha256']:raise SystemExit('Archive checksum mismatch')
def command(*args,**kw):return subprocess.run(list(args),check=True,capture_output=True,**kw).stdout
for name in [prefix+'-mysql',prefix+'-objects']:
 existing=subprocess.run(['docker','volume','inspect',name],capture_output=True)
 if existing.returncode==0:
  if not a.resume or json.loads(existing.stdout)[0].get('Labels',{}).get('morrow.regression.restore')!=r.name:raise SystemExit('Refuse existing/unowned restore volume')
 else:command('docker','volume','create','--label',label,name)
config=parse_env_file(Path(m['sourceRuntime'])/'local.env');envfile=r/'restore-private.env';envfile.write_text('MYSQL_ROOT_PASSWORD='+config['MYSQL_ROOT_PASSWORD']+'\n',encoding='utf-8')
if a.resume:
 owned=json.loads(command('docker','inspect',prefix))[0]
 if owned['Config'].get('Labels',{}).get('morrow.regression.restore')!=r.name:raise SystemExit('Refuse unowned restore container')
if not a.resume:command('docker','run','-d','--name',prefix,'--network','none','--memory','768m','--label',label,'--env-file',str(envfile),'-v',prefix+'-mysql:/var/lib/mysql','mysql:8.0.35','--innodb-buffer-pool-size=64M')
for i in range(90):
 if subprocess.run(['docker','exec',prefix,'sh','-c','MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot -N -B -e \"SELECT 1\"'],capture_output=True).returncode==0:break
 time.sleep(2)
else:raise SystemExit('Restore MySQL not ready')
def decrypted(suffix):
 filename=next(name for name in m['archives'] if name.endswith(suffix))
 return command(str(age),'-d','-i',identity,str(r/filename))
sqltext=gzip.decompress(decrypted('databases.sql.gz.age'))
command('docker','exec','-i',prefix,'sh','-c','MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot --default-character-set=utf8mb4',input=sqltext)
def sql(q):return command('docker','exec',prefix,'sh','-c','MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot -N -B -e "$1"','sh',q).decode().strip()
expected=json.loads((r/'backup-table-manifest.json').read_text());results=[]
for t in expected:
 name='`'+t['schema']+'`.`'+t['table']+'`';count=int(sql('SELECT COUNT(*) FROM '+name));checksum=sql('CHECKSUM TABLE '+name+' EXTENDED').split('\t')[-1]
 results.append(dict(t,restoredCount=count,restoredChecksum=checksum,passed=count==t['count'] and checksum==t['checksum']))
objects=decrypted('minio.tar.gz.age');sourceFiles={}
with tarfile.open(fileobj=io.BytesIO(objects),mode='r:gz') as archive:
 for item in archive:
  if item.isfile():sourceFiles[item.name]=hashlib.sha256(archive.extractfile(item).read()).hexdigest()
command('docker','run','--rm','-i','--network','none','--label',label,'-v',prefix+'-objects:/target','--entrypoint','sh','mysql:8.0.35','-c','tar -C /target -xzf -',input=objects)
restored=command('docker','run','--rm','--network','none','--label',label,'-v',prefix+'-objects:/target:ro','--entrypoint','sh','mysql:8.0.35','-c','tar -C /target -czf - .');restoredFiles={}
with tarfile.open(fileobj=io.BytesIO(restored),mode='r:gz') as archive:
 for item in archive:
  if item.isfile():restoredFiles[item.name]=hashlib.sha256(archive.extractfile(item).read()).hexdigest()
settings=decrypted('settings.tar.gz.age')
with tarfile.open(fileobj=io.BytesIO(settings),mode='r:gz') as archive:
 settingsMatch=all(hashlib.sha256(archive.extractfile(name).read()).hexdigest()==digest for name,digest in m['protectedFileHashes'].items()) if m.get('protectedFileHashes') else archive.extractfile('local.env').read()==(Path(m['sourceRuntime'])/'local.env').read_bytes() and archive.extractfile('docker-compose.yml').read()==(ROOT/'infra/local/docker-compose.yml').read_bytes()
summary={}
for filename in ['critical-counts.sql','recovery-summaries.sql']:
 raw=command('docker','exec',prefix,'sh','-c','MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot -N -B -e "$1"','sh',(ROOT/'infra/backup'/filename).read_text(encoding='utf-8'))
 summary[filename]=raw==(r/('backup-'+filename+'.tsv')).read_bytes()
result={'tables':results,'objects':len(sourceFiles),'objectsMatch':sourceFiles==restoredFiles,'protectedSettingsMatch':settingsMatch,'businessSummaries':summary,'apiReadVerification':'NOT_RUN','status':'PASS' if all(t['passed'] for t in results) and sourceFiles==restoredFiles and settingsMatch and all(summary.values()) else 'FAIL','restoredContainer':prefix,'restoredVolumes':[prefix+'-mysql',prefix+'-objects']}
(r/'restore-result.json').write_text(json.dumps(result,indent=2),encoding='utf-8');command('docker','stop',prefix)
print('Restoration:',result['status'],'tables:',len(results),'object files:',len(sourceFiles),'protected settings:',settingsMatch)
if result['status']!='PASS':raise SystemExit(1)
