"""R5 TEST fixtures. Preserve the demo, previous tests and all history."""
import fcntl
import hashlib
import json
import os
import stat
import sys
from contextlib import contextmanager
from pathlib import Path
sys.path.insert(0, 'infra/linux')
import demo_cloud as d
import ecs_runtime as e

CANDIDATE = '59f2c8b-d0b844da6f1d'
CANDIDATE_SHA256 = {
    'product': '09bc0a85e760d51647d216be863c457bbd0a61b71655d2c960df66935ad7fd41',
    'user': 'ab44da8725e1bf95c7faa3884568843c4d4baf6e94e411c7bcf315a69a5133e9',
    'payment': '2b210cc405d1749e840d68401a6a196e22cf841e0e5b4d167e7994cf6e82aa47',
    'order': '50ad4002d311baeb4317b0fe12e8c87bde85b519d790837d801986efbd51cae9',
}
BASE = 9909125000000
N = 150
shop = 9910000000001
RELEASE = Path('/opt/morrow/releases/59f2c8b-7326eefda193')
ROOT = Path('/srv/morrow/runtime')
JOURNAL = ROOT / 'load5-fixtures.json'


def digest(jar):
    h = hashlib.sha256()
    with jar.open('rb') as src:
        for block in iter(lambda: src.read(1024*1024), b''):
            h.update(block)
    return h.hexdigest()


def guard(mounted=True):
    d.require(__debug__ and sys.platform == 'linux' and os.geteuid()==0, 'TEST host only')
    d.require(Path.cwd() == e.ROOT == RELEASE and Path(__file__).resolve().parent == e.RUNTIME == ROOT,
              'wrong release or runtime')
    os.umask(0o077)
    d.require(not ROOT.is_symlink() and not e.ENV.is_symlink() and ROOT.stat().st_uid==e.ENV.stat().st_uid==0,
              'private root required')
    cfg = d.settings(e.ENV, ROOT)
    e.validate(cfg, cfg['MORROW_HOST_IP'])
    d.require(cfg['MORROW_COMPOSE_PROJECT'] == e.PROJECT == 'morrow-ecs-test'
              and cfg['MORROW_DEMO_SHOP_ID'] == str(shop)
              and cfg['MORROW_PAYMENT_ADAPTER']=='test'
              and cfg['MORROW_AUTH_SMS_TEST_SINK_ENABLED']=='true'
              and cfg['MORROW_PAYMENT_TEST_CONTROL_ENABLED']=='true'
              and (e.ENV.parent/'ecs-stage').read_text().strip()=='PASS', 'not TEST')
    if mounted:
        d.require((e.ENV.parent/'ecs-release').read_text().strip() == RELEASE.name, 'wrong ECS base')
        for svc in ('user', 'product', 'order', 'payment'):
            container = d.owned(e.PROJECT, svc)
            mounts = json.loads(d.docker('inspect', '--format', '{{json .Mounts}}', container))
            jar = ROOT / ('load5p-candidate-payment.jar' if svc=='payment' else f'load5-candidate-{svc}.jar')
            target = [m for m in mounts if m['Destination']=='/app/service.jar']
            d.require(len(target)==1 and target[0]['RW'] is False and target[0]['Type']=='bind'
                      and target[0]['Source']==str(jar) and jar.is_file() and not jar.is_symlink(),
                      'wrong candidate mount')
            d.require(jar.stat().st_uid == 0 and not jar.stat().st_mode & 0o022
                      and digest(jar) == CANDIDATE_SHA256[svc], 'wrong candidate file')
    db = d.owned(e.PROJECT, 'mysql')
    d.require(d.sql(db, d.identity_query(d.fixtures(cfg)))=='5', 'missing base demo')
    return db


@contextmanager
def locked(mounted=True):
    d.require(__debug__ and sys.platform=='linux' and os.geteuid()==0 and not ROOT.is_symlink()
              and ROOT.stat().st_uid==0 and not ROOT.stat().st_mode & 0o077, 'private root required')
    os.umask(0o077)
    fd = os.open(ROOT/'trade.lock', os.O_WRONLY|os.O_CREAT|os.O_APPEND|os.O_NOFOLLOW, 0o600)
    try:
        d.require(stat.S_ISREG(os.fstat(fd).st_mode) and os.fstat(fd).st_uid==0, 'bad mutex')
        fcntl.flock(fd, fcntl.LOCK_EX|fcntl.LOCK_NB)
        db = guard(mounted)
        e.inspect_stack()
        yield db
    finally:
        os.close(fd)


def run(cmd, db):
    identity = {'base': BASE, 'n': N, 'shop': shop}
    phase = 'absent'
    if os.path.lexists(JOURNAL):
        meta = JOURNAL.lstat()
        d.require(stat.S_ISREG(meta.st_mode) and meta.st_uid==0 and not meta.st_mode & 0o077,
                  'bad manifest')
        previous = json.loads(JOURNAL.read_text())
        phase = previous.pop('phase')
        d.require(identity == previous and phase in ('planned','active','retired'), 'unknown fixture')
    def mark(new):
        e.atomic_private(JOURNAL, json.dumps(dict(identity, phase=new)))
    def snapshot():
        return [int(x) if x!='NULL' else 0 for x in d.sql(db, prefix+query).split()]
    prefix = f"""
  USE mall4cloud_product;
  CREATE TEMPORARY TABLE tguard(ok TINYINT NOT NULL CHECK (ok=1));
  CREATE TEMPORARY TABLE tmp2(id BIGINT PRIMARY KEY,sku BIGINT UNIQUE,name VARCHAR(96) UNIQUE,tag VARCHAR(48) UNIQUE) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;
  INSERT INTO tmp2 VALUES """+','.join(f"({BASE+i},{BASE+500+i},'Morrow TEST R5-{i:03d}','MORROW-R5-{i:03d}')" for i in range(1,N+1))+""";"""
    query = f"""
  SELECT COUNT(*),SUM(s.status=1),SUM(a.stock),SUM(a.lock_stock),SUM(a.actual_stock),SUM(v.stock),SUM(v.lock_stock),SUM(v.actual_stock),SUM(a.stock<>4) FROM tmp2 t JOIN spu s ON t.id=s.spu_id AND s.name=t.name AND s.shop_id={shop}
   JOIN sku k ON t.sku=k.sku_id AND k.spu_id=t.id AND k.party_code=t.tag JOIN sku_stock a ON a.sku_id=t.sku JOIN spu_extension v ON v.spu_id=t.id;
  """
    tx = """SET TRANSACTION ISOLATION LEVEL SERIALIZABLE;
  START TRANSACTION;
  INSERT INTO tguard VALUES (GET_LOCK('morrow.synthetic.course',10));"""
    initial = snapshot()
    live = [N, N, N*4, 0, N*4, N*4, 0, N*4, 0]
    retired = [N, 0, N*4, 0, N*4, N*4, 0, N*4, 0]
    if cmd == 'seed':
        d.require(phase in ('absent','planned'), 'seed already used')
        if phase == 'absent':
            d.require(initial == [0]*9, 'existing goods')
            mark('planned')
        if initial != live:
            d.require(initial == [0]*9, 'partial goods')
            q = """
            INSERT INTO tguard SELECT NOT EXISTS (SELECT 1 FROM spu_detail s JOIN tmp2 t ON t.id=s.spu_id);
            INSERT INTO tguard SELECT NOT EXISTS (SELECT 1 FROM product_spu_review_history h JOIN tmp2 t ON t.id=h.spu_id);
            INSERT INTO tguard SELECT NOT EXISTS (SELECT 1 FROM mall4cloud_order.order_item i JOIN tmp2 t ON t.sku=i.sku_id);
            INSERT INTO tguard SELECT NOT EXISTS (SELECT 1 FROM sku_stock_lock x JOIN tmp2 t ON t.sku=x.sku_id);
            """ + f"""
   INSERT INTO tguard SELECT COUNT(*)=1 FROM spu WHERE spu_id=9910000000011 AND shop_id={shop} AND price_fee=19900 AND status=1 AND review_status='APPROVED';
   INSERT INTO tguard SELECT NOT EXISTS (SELECT 1 FROM spu s JOIN tmp2 t ON t.id=s.spu_id OR BINARY t.name=BINARY s.name);
   INSERT INTO tguard SELECT NOT EXISTS (SELECT 1 FROM sku s JOIN tmp2 t ON t.sku=s.sku_id OR t.id=s.spu_id OR t.tag=s.party_code OR BINARY t.tag=BINARY s.model_id OR BINARY t.tag=BINARY s.sku_name);
   INSERT INTO tguard SELECT NOT EXISTS (SELECT 1 FROM sku_stock s JOIN tmp2 t ON t.sku=s.sku_id);
   INSERT INTO tguard SELECT NOT EXISTS (SELECT 1 FROM spu_extension s JOIN tmp2 t ON t.id=s.spu_id);
   INSERT INTO spu(spu_id,category_id,shop_category_id,shop_id,name,selling_point,main_img_url,supports_seven_day,img_urls,price_fee,market_price_fee,status,review_status,review_reason,seq)
    SELECT t.id,s.category_id,s.shop_category_id,s.shop_id,t.name,'TEST only',s.main_img_url,0,s.img_urls,19900,29900,1,'APPROVED','MORROW-R5-TEST',0 FROM tmp2 t CROSS JOIN spu s WHERE s.spu_id=9910000000011;
   INSERT INTO sku(sku_id,spu_id,sku_name,price_fee,market_price_fee,party_code,model_id,status) SELECT sku,id,tag,19900,29900,tag,tag,1 FROM tmp2;
   INSERT INTO sku_stock(sku_id,actual_stock,lock_stock,stock,version) SELECT sku,4,0,4,1 FROM tmp2;
   INSERT INTO spu_extension(spu_id,sale_num,actual_stock,lock_stock,stock) SELECT id,0,4,0,4 FROM tmp2;
   INSERT INTO spu_detail(spu_id,detail) SELECT id,'MORROW-R5-TEST' FROM tmp2;
   INSERT INTO product_spu_review_history(spu_id,shop_id,actor_id,actor_sys_type,action,from_status,to_status,reason,version)
    SELECT id,{shop},0,2,'LOCAL_SYNTHETIC_SEED_APPROVAL',NULL,'APPROVED','MORROW-R5-TEST',1 FROM tmp2;
   """
            d.sql(db,prefix+tx+q+'COMMIT;')
        d.require(snapshot()==live,'seed mismatch')
        mark('active')
    elif cmd == 'retire':
        d.require(phase in ('active','retired'), 'no verified seed')
        if initial != retired:
            d.require(phase=='active' and initial==live, 'unsettled inventory')
            q = f"""
   INSERT INTO tguard SELECT COUNT(*)={N} FROM tmp2 t JOIN spu s ON t.id=s.spu_id AND s.name=t.name AND s.review_reason='MORROW-R5-TEST' AND s.shop_id={shop} AND s.version=1 AND s.status=1
    JOIN sku k ON t.sku=k.sku_id AND k.spu_id=t.id AND k.party_code=t.tag JOIN sku_stock a ON a.sku_id=t.sku AND a.lock_stock=0 AND a.actual_stock=4 AND a.stock=4
    JOIN spu_extension v ON v.spu_id=t.id AND v.lock_stock=0 AND v.actual_stock=4 AND v.stock=4;
   UPDATE spu s JOIN tmp2 t ON t.id=s.spu_id SET s.status=0,s.version=s.version+1 WHERE s.shop_id={shop} AND s.name=t.name AND s.version=1 AND s.status=1;
   INSERT INTO tguard VALUES(ROW_COUNT()={N});
   """
            d.sql(db,prefix+tx+q+'COMMIT;')
        d.require(snapshot()==retired, 'retire mismatch')
        mark('retired')
    else:
        d.require(cmd=='check','bad command')
    print(json.dumps(dict(action=cmd, stock=snapshot(),
                          phase=json.loads(JOURNAL.read_text())['phase'] if JOURNAL.exists() else None)))


if __name__ == '__main__':
    action, = sys.argv[1:]
    with locked(mounted=action=='seed') as db:
        run(action, db)
