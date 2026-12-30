"""Install a sealed R6 order update on the existing course TEST host.

This host-specific adapter requires its immutable R5 base, private runtime settings,
load5p-delta.zip, load5p-override.json and the prior candidate JARs. It is not a
fresh-host installer. prepare_r6_transactions.py distributes the old candidate
helper source from templates/r6; account manifests and archives remain private.
"""
import argparse,fcntl,hashlib,json,os,subprocess,sys,time,zipfile
from pathlib import Path
sys.path[:0]=['/srv/morrow/runtime','infra/linux',str(Path(__file__).resolve().parent/'templates/r6')]
import ecs_runtime as e
import cloud_r5p_candidate as old
R=Path('/srv/morrow/runtime')

def digest(p):
 h=hashlib.sha256()
 with p.open('rb') as f:
  for b in iter(lambda:f.read(1048576),b''):h.update(b)
 return h.hexdigest()

def wait(compose):
 subprocess.run([*compose,'--profile','app','up','--no-deps','--no-build','--pull','never','-d','--wait','--wait-timeout','380','order'],check=True)
 for _ in range(100):
  try:e.inspect_stack();return
  except RuntimeError:time.sleep(3)
 raise RuntimeError('Updated order service did not become healthy')

def main():
 parser=argparse.ArgumentParser(description=__doc__)
 parser.add_argument('action',choices=['prepare','activate','verify','restore'])
 parser.add_argument('--sha256',required=True)
 args=parser.parse_args()
 os.umask(0o077);old.guard()
 assert R==e.RUNTIME and not R.is_symlink() and Path(__file__).resolve().parent==R
 package=R/'r6-update.zip'
 assert package.is_file() and not package.is_symlink() and digest(package)==args.sha256
 with (R/'trade.lock').open('a') as lock:
  fcntl.flock(lock,fcntl.LOCK_EX|fcntl.LOCK_NB)
  assert subprocess.run(['pgrep','-x','k6'],stdout=subprocess.DEVNULL).returncode==1
  with zipfile.ZipFile(package) as z:
   assert z.testzip() is None
   index=json.loads(z.read('index.json'))
   assert index['previous']=='59f2c8b-d0b844da6f1d' and index['mode']=='TEST' and index['executionStatus']=='NOT_RUN'
   assert 'r6' in index['release'] and index['localTests']>=313 and not index['cloudVerified']
   assert set(z.namelist())=={'order.lit','index.json',*index['entrySHA256']}
   for name,sha in index['entrySHA256'].items():
    assert Path(name).name==name and Path(name).suffix in ('.json','.py','.js')
    payload=z.read(name);assert hashlib.sha256(payload).hexdigest()==sha
    dest=R/name;assert not dest.is_symlink()
    if dest.exists():assert dest.is_file() and dest.read_bytes()==payload
    else:
     assert args.action=='prepare'
     with dest.open('xb') as f:f.write(payload)
   source=R/'load5-candidate-order.jar';candidate=R/'r6-candidate-order.jar'
   assert not source.is_symlink() and digest(source)==index['previousOrderSHA256']
   if not candidate.exists():
    assert args.action=='prepare'
    literal=z.read('order.lit');stage=candidate.with_suffix('.building')
    with stage.open('xb') as out,source.open('rb') as previous:
     for offset,size in index['blocks']:
      assert isinstance(size,int) and size>0
      if offset<0:
       block=literal[-1-offset:-1-offset+size]
      else:previous.seek(offset);block=previous.read(size)
      assert len(block)==size;out.write(block)
    assert digest(stage)==index['orderSHA256']
    with zipfile.ZipFile(stage) as jar:assert jar.testzip() is None
    os.chown(stage,0,10001);os.chmod(stage,0o644);stage.replace(candidate)
   assert candidate.is_file() and not candidate.is_symlink() and digest(candidate)==index['orderSHA256']
  originalArgs=sys.argv;sys.argv=['cloud_r5p_candidate.py','verify']
  try:base,previous=old.check_data()
  finally:sys.argv=originalArgs
  assert old.gateway()==1
  prior=json.loads((R/'load5p-override.json').read_text())
  update=json.loads(json.dumps(prior));update['services']['order']['volumes']=[str(candidate)+':/app/service.jar:ro']
  override=R/'r6-override.json'
  if override.exists():assert not override.is_symlink() and json.loads(override.read_text())==update
  else:assert args.action=='prepare';e.atomic_private(override,json.dumps(update))
  trial=[*base,'-f',str(override)]
  a=json.loads(subprocess.check_output([*previous,'--profile','app','config','--format','json']))
  b=json.loads(subprocess.check_output([*trial,'--profile','app','config','--format','json']))
  assert len(b['services']['order']['volumes'])==1
  target=b['services']['order']['volumes'][0]
  assert target['source']==str(candidate) and target['target']=='/app/service.jar' and target['read_only']
  b['services']['order']['volumes']=a['services']['order']['volumes'];assert a==b
  import cloud_r6_candidate as current
  if args.action=='prepare':old.mounted(True);e.inspect_stack()
  elif args.action=='verify':current.mounted(True);e.inspect_stack()
  elif args.action=='activate':
   old.mounted(True)
   result=json.loads((R/'pressure-r5.json').read_text());assert result['complete'] and result['settled'] and result['retired']
   if (R/'cloud_r6_users.accounts.json').exists():
    users=json.loads((R/'cloud_r6_users.accounts.json').read_text());assert users['phase']=='disabled'
   try:wait(trial);current.mounted(True);assert old.gateway()==1
   except BaseException:wait(previous);old.mounted(True);raise
  else:
   current.mounted(True)
   if (R/'cloud_r6_users.accounts.json').exists():
    users=json.loads((R/'cloud_r6_users.accounts.json').read_text());assert users['phase']=='disabled'
   wait(previous);old.mounted(True)
  print('R6',args.action,'verified',index['release'],flush=True)
if __name__=='__main__':main()
