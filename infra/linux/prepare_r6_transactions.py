"""Generate independent R6 TEST scripts from the reviewed R5p scripts. Offline only."""
import argparse
import ast
import hashlib
import json
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[2]
RT = ROOT / 'infra/local/.runtime'
TEMPLATES = ROOT / 'infra/linux/templates/r6'
HELPERS = ('cloud_load_trade_recheck.py', 'cloud_r3_candidate.py', 'cloud_r4_candidate.py',
           'cloud_r5_candidate.py', 'cloud_r5p_candidate.py')
BASE = 9909126000000
N = 200
SEED_VERSION = '59f2c8b-d0b844da6f1d'


def replace_once(source, old, new):
    if source.count(old) != 1:
        raise ValueError('Unexpected template drift at ' + old[:70])
    return source.replace(old, new, 1)


def build(seal):
    release = seal['release']
    hashes = seal['artifactSHA256']
    assert seal['schema'] == 'morrow-r6-test-scope-v1' and seal['mode'] == 'TEST'
    assert 'r6' in release and re.fullmatch('[a-z0-9.-]{6,80}', release)
    assert set(hashes) == {'order', 'product', 'user', 'payment', 'gateway'}
    assert all(re.fullmatch('[a-f0-9]{64}', v) for v in hashes.values())
    output = {}
    inputs = {}

    def template(name):
        path = TEMPLATES / ('cloud_r5p_' + name + '.py')
        assert path.is_file() and not path.is_symlink()
        text = path.read_text(encoding='utf-8')
        inputs[path.name] = hashlib.sha256(path.read_bytes()).hexdigest()
        for old, new in [('cloud_r5p_', 'cloud_r6_'), ('9909125000', '9909126000'),
                         ('MORROW-R5', 'MORROW-R6'), ('R5', 'R6'), ('r5-', 'r6-'),
                         ('trade5-', 'trade6-'), ('readord5-', 'readord6-'), ('dupe5', 'dupe6'),
                         ('load5-fixtures', 'load6-fixtures'),
                         ('cloud_r5_users', 'cloud_r6_users'), ('lt5-', 'lt6-'),
                         ('19900004', '19900006'), (SEED_VERSION, release)]:
            text = text.replace(old, new)
        return text

    users = template('users')
    users = replace_once(users, 'N = 150', 'N = 200')
    users = users.replace("round's 150", "round's 200")
    output['cloud_r6_users.py'] = users

    goods = template('goods')
    goods = replace_once(goods, 'N = 150', 'N = 200')
    start = goods.index('CANDIDATE_SHA256 = {')
    end = goods.index('\nBASE = ', start)
    goods = goods[:start] + 'CANDIDATE_SHA256 = ' + repr({k: hashes[k] for k in ('product', 'user', 'payment', 'order')}) + goods[end:]
    start = goods.index('    if mounted:\n')
    end = goods.index('    db = d.owned', start)
    goods = goods[:start] + '    if mounted:\n        from cloud_r6_candidate import mounted as verify_mounted\n        verify_mounted(True)\n' + goods[end:]
    output['cloud_r6_goods.py'] = goods

    checkout = template('checkout')
    checkout = replace_once(checkout, 'goods.N==150 and u.N==150', 'goods.N==200 and u.N==200')
    checkout = checkout.replace('goods.BASE+650', 'goods.BASE+700')
    checkout = replace_once(checkout, 'full = [150,600,0,600,600,0,600,0]', 'full = [200,800,0,800,800,0,800,0]')
    checkout = replace_once(checkout, '0 <= index < 150', '0 <= index < 200')
    checkout = replace_once(checkout, '0 < n <= 150', '0 < n <= 200')
    checkout = replace_once(checkout, 'n=150,shop=goods.shop', 'n=200,shop=goods.shop')
    checkout = replace_once(checkout, '[150,600-n,n,600,600-n,n,600,n]', '[200,800-n,n,800,800-n,n,800,n]')
    checkout = replace_once(checkout, "for retry in range(int(resumed),28 if step=='refundReady' else 7):",
                            "for retry in range(int(resumed),28 if step=='refundReady' else int(resumed)+1 if step in WRITES else 7):")
    # R6 starts only from new journals. Remove R5's one-off recovery exception.
    start = checkout.index("  if label=='a' and state['candidate']=='59f2c8b-96d733067cdc':")
    end = checkout.index("  require(state['candidate']==RELEASE", start)
    checkout = checkout[:start] + checkout[end:]
    output['cloud_r6_checkout.py'] = checkout

    for suffix, offset, count in [('9', 90, 9), ('50', 150, 50)]:
        dupe = template('dupes')
        dupe = replace_once(dupe, 'OFFSET, N = 90, 9', f'OFFSET, N = {offset}, {count}')
        dupe = replace_once(dupe, 'FIRST = 9909126000591', f'FIRST = {BASE+501+offset}')
        dupe = replace_once(dupe, "LABEL = 'r6-dupe-91-99-v1'", f"LABEL = 'r6-dupe-{suffix}-v1'")
        dupe = replace_once(dupe, "JOURNAL = ROOT / 'trade-dupe6.journal'", f"JOURNAL = ROOT / 'trade-dupe6-{suffix}.journal'")
        dupe = replace_once(dupe, "REPORT = ROOT / 'result-dupe6.json'", f"REPORT = ROOT / 'result-dupe6-{suffix}.json'")
        dupe = replace_once(dupe, 'n=150, shop=goods.shop', 'n=200, shop=goods.shop')
        dupe = replace_once(dupe, "            pair_wave(state, buyers, step, indices)",
                            "            pair_wave(state, buyers, step, indices)\n            require(state['waves'][-1]['failed']==0, 'duplicate_first_response_failed')")
        dupe = replace_once(dupe, "for retry in range(24 if step == 'refundReady' else 3):",
                            "for retry in range(24 if step == 'refundReady' else 1 if step in c.WRITES else 3):")
        dupe = dupe.replace('Only R6 buyers and products 91..99', f'Only the R6 {suffix}-order group')
        output[f'cloud_r6_dupes{suffix}.py'] = dupe

    output['cloud_r6_readorders.py'] = template('readorders')
    diagnostics = template('diag')
    diagnostics = replace_once(diagnostics, "'dupes','end'", "'dupes9','dupes50','end'")
    diagnostics = diagnostics.replace('result-diag5-', 'result-diag6-')
    output['cloud_r6_diag.py'] = diagnostics

    export = template('export')
    export = replace_once(export, 'from cloud_r6_dupes import OFFSET as DUP_OFFSET, N as DUP_COUNT',
                          'from cloud_r6_dupes9 import OFFSET as DUP_OFFSET, N as DUP_COUNT\nfrom cloud_r6_dupes50 import OFFSET as DUP50_OFFSET, N as DUP50_COUNT')
    export = replace_once(export, 'for i in (1,2,3):', 'for i in (1,2,3,4):')
    export = replace_once(export, "    if (r/'result-dupe6.json').is_file():\n        report['dupes']=read('result-dupe6.json')\n        expected.extend(range(DUP_OFFSET,DUP_OFFSET+DUP_COUNT))", """    for label, offset, count in [('dupes9', DUP_OFFSET, DUP_COUNT), ('dupes50', DUP50_OFFSET, DUP50_COUNT)]:
        name='result-dupe6-'+('9' if label=='dupes9' else '50')+'.json'
        if (r/name).is_file():
            report[label]=read(name)
            expected.extend(range(offset,offset+count))""")
    export = replace_once(export, 'len(set(expected)) <= 150', 'len(set(expected)) <= 200')
    export = replace_once(export, 'goods.BASE+150', 'goods.BASE+200')
    export = replace_once(export, "q['allPoints']==[150,0]", "q['allPoints']==[200,0]")
    export = replace_once(export, "q['listings']==[150,0,150]", "q['listings']==[200,0,200]")
    export = replace_once(export, "n==150 and report['settled'] and 'dupes' in report", "n==200 and report['settled'] and 'dupes9' in report and 'dupes50' in report")
    export = replace_once(export, "report['dupes'].get('ok') is True", "report['dupes9'].get('ok') is True and report['dupes50'].get('ok') is True")
    export = export.replace("pressure-r5.json", "pressure-r6.json")
    output['cloud_r6_export.py'] = export

    output['cloud_r6_candidate.py'] = '''"""Verify a sealed R6 TEST deployment. Does not deploy or change service configuration."""
from pathlib import Path
import hashlib,json,os,sys
sys.path.insert(0,'infra/linux')
import ecs_runtime as e,demo_cloud as d
r=Path('/srv/morrow/runtime')
def digest(path):
 h=hashlib.sha256()
 with path.open('rb') as f:
  for block in iter(lambda:f.read(1048576),b''):h.update(block)
 return h.hexdigest()
def guard():
 assert __debug__ and sys.platform=='linux' and os.geteuid()==0
 assert e.ROOT==Path.cwd()==Path('/opt/morrow/releases/59f2c8b-7326eefda193') and e.RUNTIME==r
 assert Path(__file__).resolve().parent==r and not r.is_symlink()
 assert r.stat().st_uid==0 and r.stat().st_mode & 0o077==0
 cfg=e.read_settings(e.ENV);e.validate(cfg,cfg['MORROW_HOST_IP'])
 assert cfg['MORROW_COMPOSE_PROJECT']==e.PROJECT=='morrow-ecs-test'
 assert cfg['MORROW_PAYMENT_ADAPTER']=='test' and cfg['MORROW_PAYMENT_TEST_CONTROL_ENABLED']=='true'
 assert cfg['MORROW_AUTH_SMS_TEST_SINK_ENABLED']=='true' and cfg['MORROW_DEMO_SHOP_ID']=='9910000000001'
 assert (e.ENV.parent/'ecs-stage').read_text().strip()=='PASS'
 seal=r/'r6-test-seal.json'
 assert not seal.is_symlink() and seal.is_file()
 data=json.loads(seal.read_text())
 assert data['schema']=='morrow-r6-test-scope-v1' and data['mode']=='TEST' and data['release']==RELEASE
 assert data['artifactSHA256']==HASHES
 return data
def mounted(required=True):
 guard()
 for svc,sha in HASHES.items():
  c=d.owned(e.PROJECT,svc)
  mounts=json.loads(d.docker('inspect','--format','{{json .Mounts}}',c))
  m=[x for x in mounts if x['Destination']=='/app/service.jar']
  assert len(m)==1 and m[0]['Type']=='bind' and m[0]['RW'] is False
  p=Path(m[0]['Source'])
  assert p.is_file() and not p.is_symlink() and digest(p)==sha
 return True
if __name__=='__main__':
 assert sys.argv[1:]==['verify'];mounted(True);e.inspect_stack();print('R6 TEST mounts verified')
'''
    output['cloud_r6_candidate.py'] = 'RELEASE='+repr(release)+'\nHASHES='+repr(hashes)+'\n'+output['cloud_r6_candidate.py']
    for name, text in output.items():
        ast.parse(text, filename=name)
        assert not re.search(r'cloud_r5p_|cloud_r5_|result-trade5|trade5-|readord5-|result-dupe5|load5-fixtures|9909125000|MORROW-R5|19900004|n=150|(?m:^N = 150)|<= 150|< 150|\[150,600', text), name
    # Evaluate only literal assignments. Never import a TEST module while offline.
    constants = {}
    for name, source in output.items():
        values = {}
        for node in ast.parse(source).body:
            if isinstance(node, ast.Assign):
                try: value = ast.literal_eval(node.value)
                except (ValueError, TypeError): continue
                for target in node.targets:
                    if isinstance(target, ast.Name): values[target.id] = value
                    elif isinstance(target, ast.Tuple):
                        for member, item in zip(target.elts, value): values[member.id] = item
        constants[name] = values
    assert constants['cloud_r6_users.py']['N'] == constants['cloud_r6_goods.py']['N'] == 200
    assert constants['cloud_r6_goods.py']['BASE'] == BASE
    assert constants['cloud_r6_checkout.py']['full'] == [200,800,0,800,800,0,800,0]
    covered=[]
    for offset, count in constants['cloud_r6_checkout.py']['GROUPS'].values():
        covered.extend(range(offset,offset+count))
    for suffix in ('9','50'):
        v=constants['cloud_r6_dupes'+suffix+'.py']
        assert v['FIRST']==BASE+501+v['OFFSET']
        covered.extend(range(v['OFFSET'],v['OFFSET']+v['N']))
    assert sorted(covered)==list(range(200)) and len(set(covered))==200
    # Publish the runtime dependency closure alongside the generated core scripts.
    # These helpers are source templates for the existing R3--R5p host history.
    # They do not contain account manifests, deployment archives or private settings.
    for name in HELPERS:
        path = TEMPLATES / name
        assert path.is_file() and not path.is_symlink()
        content = path.read_text(encoding='utf-8')
        ast.parse(content, filename=name)
        inputs[name] = hashlib.sha256(path.read_bytes()).hexdigest()
        output[name] = content
    return output,inputs


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--seal',type=Path,default=RT/'r6-test-seal.json')
    parser.add_argument('--output-dir',type=Path,default=RT,help='directory for generated scripts and index')
    parser.add_argument('--check',action='store_true',help='validate offline transformations with dummy hashes, write nothing')
    args=parser.parse_args()
    if args.check:
        seal={'schema':'morrow-r6-test-scope-v1','mode':'TEST','release':'offline-r6-check',
              'artifactSHA256':{k:'0'*64 for k in ['order','payment','user','product','gateway']}}
    else:
        assert not args.seal.is_symlink()
        seal=json.loads(args.seal.read_text(encoding='utf-8'))
    output,inputs=build(seal)
    if not args.check:
        destination=args.output_dir.resolve()
        assert not destination.is_symlink()
        destination.mkdir(parents=True,exist_ok=True)
        for name,text in output.items():
            path=destination/name
            assert path.parent==destination and not path.is_symlink()
            with path.open('w',encoding='utf-8',newline='\n') as stream:
                stream.write(text)
        evidence={'release':seal['release'],'status':'OFFLINE_GENERATED_NOT_EXECUTED',
                  'fixtureCount':200,'templateSHA256':inputs,
                  'scriptSHA256':{k:hashlib.sha256(v.encode()).hexdigest() for k,v in output.items()},
                  'runtimeDependencies':{name:hashlib.sha256(output[name].encode('utf-8')).hexdigest() for name in HELPERS},
                  'excluded':['registration','same-SKU contention']}
        path=destination/'r6-script-index.json'
        assert not path.is_symlink()
        path.write_text(json.dumps(evidence,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
    print('PASS',len(output),'Python scripts including 5 runtime helpers,200 disjoint slots,dual9/50 groups; cloud NOT_RUN')


if __name__=='__main__':main()
