"""Encrypted, quiesced Windows-local snapshot. No cloud accounts or original volumes are modified."""
from pathlib import Path
import argparse,hashlib,json,subprocess,tarfile,tempfile,gzip,io,re
from management_demo_context import parse_env_file
ROOT=Path(__file__).resolve().parents[3]
parser=argparse.ArgumentParser();parser.add_argument('--runtime',type=Path,required=True);parser.add_argument('--source',type=Path,required=True);parser.add_argument('--private-root',type=Path,required=True);parser.add_argument('--prefix',default='baseline');args=parser.parse_args()
if not re.fullmatch(r'[a-z0-9-]{1,40}',args.prefix):raise SystemExit('Unsafe backup prefix')
runtime=args.runtime.resolve(strict=True);source=args.source.resolve(strict=True);private=args.private_root.resolve(strict=True)
if not runtime.is_relative_to((ROOT/'infra/local/.runtime').resolve()) or private.is_relative_to(ROOT):raise SystemExit('Use isolated runtime and an external private key directory')
config=parse_env_file(source/'local.env');project=config['MORROW_COMPOSE_PROJECT']
ids=subprocess.check_output(['docker','ps','-a','--filter','label=com.docker.compose.project='+project,'--format','{{.ID}}']).decode().split()
inventory=json.loads(subprocess.check_output(['docker','inspect',*ids]));services={c['Config']['Labels']['com.docker.compose.service']:c for c in inventory}
mysql=services['mysql']['Id'];minio=next(m['Name'] for m in services['minio']['Mounts'] if m['Destination']=='/data' and m['Type']=='volume')
def sql(query):
 return subprocess.check_output(['docker','exec',mysql,'sh','-c','MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot -N -B --default-character-set=utf8mb4 -e "$1"','sh',query])
if sql('SELECT (SELECT COUNT(*) FROM mall4cloud_seata.global_table)+(SELECT COUNT(*) FROM mall4cloud_seata.branch_table);').strip()!=b'0':raise SystemExit('Seata drain failed')
if any(c['State']['Running'] for name,c in services.items() if name in ['nacos','seata','canal','minio']):raise SystemExit('Quiesce Nacos/Seata/Canal/MinIO before snapshot')
age=next((runtime/'tools').rglob('age.exe'));keygen=next((runtime/'tools').rglob('age-keygen.exe'));identity=private/'backup-identity.txt'
if not identity.exists():subprocess.run([str(keygen),'-o',str(identity)],check=True,capture_output=True)
recipient=subprocess.check_output([str(keygen),'-y',str(identity)]).decode().strip()
schemas=['mall4cloud_'+name for name in ['auth','biz','leaf','multishop','nacos','order','payment','platform','product','rbac','seata','user']]
tables=[line.split('\t') for line in sql("SELECT TABLE_SCHEMA,TABLE_NAME FROM information_schema.TABLES WHERE TABLE_TYPE='BASE TABLE' AND TABLE_SCHEMA IN("+','.join("'"+s+"'" for s in schemas)+") ORDER BY TABLE_SCHEMA,TABLE_NAME;").decode().splitlines()]
checks=[]
for schema,table in tables:
 qualified='`'+schema+'`.`'+table+'`';count=int(sql('SELECT COUNT(*) FROM '+qualified+';'));checksum=sql('CHECKSUM TABLE '+qualified+' EXTENDED;').decode().strip().split('\t')[-1];checks.append({'schema':schema,'table':table,'count':count,'checksum':checksum})
(runtime/'backup-table-manifest.json').write_text(json.dumps(checks,indent=2),encoding='utf-8')
for filename in ['critical-counts.sql','recovery-summaries.sql']:
 (runtime/('backup-'+filename+'.tsv')).write_bytes(sql((ROOT/'infra/backup'/filename).read_text(encoding='utf-8')))
def encrypted(command,target):
 with target.open('xb') as output:
  producer=subprocess.Popen(command,stdout=subprocess.PIPE,stderr=subprocess.PIPE)
  cipher=subprocess.Popen([str(age),'-r',recipient],stdin=producer.stdout,stdout=output,stderr=subprocess.PIPE);producer.stdout.close();cipher_error=cipher.communicate()[1];producer_error=producer.stderr.read();producer.wait()
  if producer.returncode or cipher.returncode:raise RuntimeError('Backup streaming failed; sensitive command output withheld')
def verify_gzip(target):
 proc=subprocess.Popen([str(age),'-d','-i',str(identity),str(target)],stdout=subprocess.PIPE,stderr=subprocess.PIPE)
 size=0
 with gzip.GzipFile(fileobj=proc.stdout) as stream:
  while block:=stream.read(1024*1024):size+=len(block)
 proc.stdout.close();proc.wait()
 if proc.returncode or size<1:raise RuntimeError('Encrypted backup verification failed')
 return size
database=runtime/(args.prefix+'-databases.sql.gz.age');objects=runtime/(args.prefix+'-minio.tar.gz.age');settings=runtime/(args.prefix+'-settings.tar.gz.age')
dump='MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysqldump -uroot --single-transaction --routines --events --triggers --hex-blob --set-gtid-purged=OFF --skip-dump-date --databases '+' '.join(schemas)+' | gzip -n'
encrypted(['docker','exec',mysql,'bash','-o','pipefail','-c',dump],database)
encrypted(['docker','run','--rm','--network','none','--label','morrow.regression.backup='+runtime.name,'-v',minio+':/source:ro','--entrypoint','sh','mysql:8.0.35','-c','tar -C /source -czf - .'],objects)
with tempfile.TemporaryFile() as stream:
 with tarfile.open(fileobj=stream,mode='w:gz') as archive:
  archive.add(source/'local.env',arcname='local.env');archive.add(ROOT/'infra/local/docker-compose.yml',arcname='docker-compose.yml')
 stream.seek(0)
 with settings.open('xb') as output:
  result=subprocess.run([str(age),'-r',recipient],stdin=stream,stdout=output,stderr=subprocess.PIPE)
  if result.returncode:raise RuntimeError('Settings encryption failed')
archives={p.name:{'sha256':hashlib.sha256(p.read_bytes()).hexdigest(),'verifiedPlaintextBytes':verify_gzip(p)} for p in [database,objects,settings]}
manifest={'sourceProject':project,'sourceRuntime':str(source),'sourceSeataSessions':0,'schemas':schemas,'tables':len(tables),'objectVolume':minio,'archives':archives,'protectedFileHashes':{'local.env':hashlib.sha256((source/'local.env').read_bytes()).hexdigest(),'docker-compose.yml':hashlib.sha256((ROOT/'infra/local/docker-compose.yml').read_bytes()).hexdigest()},'identityLocation':str(identity),'status':'ENCRYPTED_AND_DECRYPTION_VERIFIED','restoreStatus':'NOT_RUN'}
(runtime/'backup-manifest.json').write_text(json.dumps(manifest,indent=2),encoding='utf-8');print('Encrypted database, object and configuration backups verified:',len(tables),'tables; no original volume removed.')
