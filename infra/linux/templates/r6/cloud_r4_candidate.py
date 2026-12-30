# Private TEST verification only. R4. Immutable base and runtime-only candidate.
import os,sys,subprocess,json,zipfile,hashlib,fcntl,time,re
from pathlib import Path
sys.path.insert(0,'infra/linux')
import ecs_runtime as e
import socket,shutil
import demo_cloud as d
def guard():
 os.umask(0o077)
 assert os.geteuid()==0 and socket.gethostname()=='ecs-eb7d'
 assert e.ROOT==Path.cwd()==Path('/opt/morrow/releases/59f2c8b-7326eefda193')
 cfg=d.settings(e.ENV,e.RUNTIME)
 e.validate(cfg,cfg['MORROW_HOST_IP'])
 assert cfg['MORROW_PAYMENT_ADAPTER']=='test' and cfg['MORROW_DEMO_SHOP_ID']=='9910000000001'
 assert (e.ENV.parent/'ecs-stage').read_text().strip()=='PASS'
 assert (e.ENV.parent/'ecs-release').read_text().strip()=='59f2c8b-7326eefda193'
from release_support import verify_release
r=e.RUNTIME
hashes={'product': '2df576830877f085c34882d91e7a4bad9c09e0150a06c70f24409d50fcc3fb5e', 'user': '85e9561954ebf35a9ab75d0d5ec35963a5134ddd6b0defacace2612b985bbe5c', 'payment': '01434faba10650a42f471a6607e5cc513b37b39ad0ffe5e8d249f4835c6ed711', 'order': '6639496af1d35127904d88893e030ce5da7e26e2bf6705765967778d2b475622'}
newhash={'product': '09bc0a85e760d51647d216be863c457bbd0a61b71655d2c960df66935ad7fd41', 'user': 'ab44da8725e1bf95c7faa3884568843c4d4baf6e94e411c7bcf315a69a5133e9', 'payment': '3ee78daf2ea405cd34f01b8bd086dcd6c02b09be0e5977ddfd36b8b5216b80cb', 'order': '0115d3090a32ffb6271f57ddf593fcaf06e8a0c161c98a7bf8c1b6f7eacf2106'}
def checksum(path):
 h=hashlib.sha256()
 with open(path,'rb') as f:
  while block:=f.read(1024*1024): h.update(block)
 return h.hexdigest()
def check_data():
 guard()
 candidate=r/'load4-delta.zip'
 assert checksum(candidate)=='8837d38b3595e362c9141247e9de7ebcca6360b68f0f58117b5836cd00bd3db4'
 cfg=e.read_settings(e.ENV)
 bridge=cfg['MORROW_HOST_IP']
 manifest=verify_release(e.ROOT)
 os.environ.update(MORROW_ENV_FILE=str(e.ENV),MORROW_RUNTIME_ROOT=str(r),MORROW_DEPLOYMENT_RUNTIME_ROOT=str(r),MORROW_RUNTIME_DIR=str(r),MORROW_RELEASE_ROOT=str(e.ROOT),MORROW_COMPOSE_PROJECT=e.PROJECT,MORROW_ROCKETMQ_BIND_IP=bridge,MORROW_ROCKETMQ_CONFIG=str(r/'rocketmq/broker.conf'),MORROW_SEATA_ADVERTISED_IP='127.0.0.1',MORROW_JAVA_IMAGE=e.image_tag(manifest),PYTHONDONTWRITEBYTECODE='1')
 base=['docker','compose','--project-name',e.PROJECT,'--env-file',str(e.ENV),'-f',str(e.ROOT/'infra/local/docker-compose.yml'),'-f',str(e.ROOT/'infra/linux/apps.compose.yml')]
 patch=r/'load4-override.json'
 trial=base+['-f',str(patch)]
 c=json.loads(subprocess.check_output([*base,'--profile','app','config','--format','json']))
 existing=json.load(open(r/'compose.resolved.json'))
 p={'services':{}}
 for service in hashes:
  old=e.ROOT/('backend/mall4cloud-'+service+'/target/mall4cloud-'+service+'.jar')
  new=r/('load4-candidate-'+service+'.jar')
  assert checksum(old)==hashes[service]
  for k in ['image','network_mode','environment','volumes','healthcheck']:
   assert existing['services'][service][k]==c['services'][service][k], (service,k)
  p['services'][service]={'volumes':[str(new)+':/app/service.jar:ro']}
  if sys.argv[1]=='build' and not new.exists():
   assert shutil.disk_usage(r).free>4*1024**3 and not new.is_symlink()
   stage=new.with_suffix('.building')
   with old.open('rb') as source, zipfile.ZipFile(candidate) as z,stage.open('xb') as out:
    info=json.loads(z.read('index.json'))
    assert info['release']=='59f2c8b-ff55b31ea17d'
    data=z.read(service+'.lit')
    for off,n in info['entries'][service]['blocks']:
     if off<0: out.write(data[-1-off:-1-off+n])
     else:
      source.seek(off);out.write(source.read(n))
   assert checksum(stage)==newhash[service]
   os.chown(stage,0,10001);os.chmod(stage,0o644)
   os.replace(stage,new)
  assert new.is_file() and not new.is_symlink() and checksum(new)==newhash[service]
  print(service,checksum(new),flush=True)
 if sys.argv[1]=='build':e.atomic_private(patch,json.dumps(p))
 assert json.loads(patch.read_text())==p
 cand=json.loads(subprocess.check_output([*trial,'--profile','app','config','--format','json']))
 for svc in hashes:
  vol=cand['services'][svc]['volumes']
  assert len(vol)==1 and vol[0]['source']==str(r/('load4-candidate-'+svc+'.jar')) and vol[0]['read_only'] and vol[0]['target']=='/app/service.jar'
  cand['services'][svc]['volumes']=c['services'][svc]['volumes']
 assert c==cand
 return base,trial
def mounted(candidate):
 for svc in hashes:
  cid=e.command('docker','ps','--filter','label=com.docker.compose.project='+e.PROJECT,'--filter','label=com.docker.compose.service='+svc,'-q')
  assert len(cid.split())==1
  mounts=json.loads(e.command('docker','inspect','--format','{{json .Mounts}}',cid))
  vol=next(x for x in mounts if x['Destination']=='/app/service.jar')
  expect=r/('load4-candidate-'+svc+'.jar') if candidate else e.ROOT/('backend/mall4cloud-'+svc+'/target/mall4cloud-'+svc+'.jar')
  assert vol['Source']==str(expect) and not vol['RW'],svc
  assert checksum(expect)==(newhash if candidate else hashes)[svc]
 print('Mounted jars confirmed', '59f2c8b-ff55b31ea17d' if candidate else 'original',flush=True)
def switch(base):
 cmd=[*base,'--profile','app','up','--no-deps','--no-build','--pull','never','-d','--wait','--wait-timeout','380','user','product','payment','order']
 subprocess.run(cmd,check=True)
 time.sleep(6)
 e.inspect_stack()
if __name__=='__main__':
 action=sys.argv[1]
 assert action in ['build','try','restore','verify']
 base,trial=check_data()
 import cloud_r3_candidate as previous
 previous_trial=base+['-f',str(r/'load3-override.json')]
 if action=='verify':
  e.inspect_stack();mounted(True)
 elif action!='build':
  assert subprocess.run(['pgrep','-x','k6'],stdout=subprocess.DEVNULL).returncode==1
  with (r/'trade.lock').open('a') as lock:
   fcntl.flock(lock,fcntl.LOCK_EX|fcntl.LOCK_NB)
   if action=='try':
    e.inspect_stack()
    previous.mounted(True)
    assert previous.check_data()[1]==previous_trial
    try:switch(trial);mounted(True)
    except BaseException:
     switch(previous_trial);previous.mounted(True)
     raise
   else:switch(previous_trial);previous.mounted(True)
 print(action,'OK')
