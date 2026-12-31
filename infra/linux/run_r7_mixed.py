"""R7 TEST cancellation versus ordinary aftersale. Keeps original intents and failure evidence.

Runs on the existing course TEST host only. Does not seed data, alter permissions,
change application configuration, submit code or exercise live payment providers.
The 10 synthetic users are offsets 100..109 in the independent R7 manifest.
"""
from __future__ import annotations
import argparse
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
from contextlib import contextmanager
import io
import json
import math
import os
from pathlib import Path
import re
import sys
import threading
import time

OFFSET, COUNT = 100, 10
BASE = 9909127000000
RELEASE = '59f2c8b-r6-f45ed76024'
SCHEMA = 'morrow-r7-mixed-cancel-apply-v1'
JOURNAL_NAME = 'r7-mixed-cancel-apply.journal'
RESULT_NAME = 'result-r7-mixed-cancel-apply.json'
PREPARE_STEPS = ('quote','submit','group','attempt','paymentReady','payment','paidCheck')
REJECTIONS = {'VERSION_CONFLICT','AFTERSALE_INELIGIBLE','AFTERSALE_STATE_CONFLICT',
              'ORDER_STATE_CONFLICT','REFUND_EXCEEDS_PAID','REFUND_QUANTITY_EXCEEDED'}
C = U = G = T = None
ROOT = Path('/srv/morrow/runtime')


def require(value, code):
    if not value:
        raise RuntimeError(code)


def safe_error(error):
    if T is not None and isinstance(error, T.Failure):
        text = str(error)
        return text if re.fullmatch(r'[A-Za-z0-9_]{1,130}', text) else 'TEST_FAILURE'
    if isinstance(error, RuntimeError) and re.fullmatch(r'[A-Z][A-Z0-9_]{1,90}', str(error)):
        return str(error)
    return type(error).__name__


def decimal(value):
    require(re.fullmatch(r'[1-9][0-9]{0,18}',str(value)), 'DECIMAL_ID_REQUIRED')
    return str(value)


def rejection(code):
    if code.startswith('HTTP_5') or code.startswith('HTTP_429'):
        return False
    return any(code == 'business_'+name or re.fullmatch(r'HTTP_4[0-9]{2}_'+name+r'_(?:no_retry|retry)',code)
               for name in REJECTIONS)


def scope(state):
    require(state['schema']==SCHEMA and state['release']==RELEASE and state['offset']==OFFSET
            and state['n']==COUNT and len(state['slots'])==COUNT, 'WRONG_JOURNAL')
    seen = {k:set() for k in ('uid','sku','order','attempt')}
    for index,s in enumerate(state['slots']):
        require(s['index']==OFFSET+index and s['sku']==str(BASE+501+OFFSET+index), 'SLOT_SCOPE_CHANGED')
        for k in seen:
            if k in s:
                value=decimal(s[k]) if k in ('uid','sku','order') else T.ident(s[k])
                require(value not in seen[k],'DUPLICATE_SLOT');seen[k].add(value)
        for key in [*s['keys'].values(),s['applyKey'],s['reviewKey']]:
            require(re.fullmatch('cloud-[a-f0-9]{32}',key),'UNSAFE_KEY')


def public(state):
    fields=('schema','release','offset','n','status','startedUtc','endedUtc','phase','raceOk',
            'waves','errors','metricsBefore','metricsAfter','delta','audit','ledger','settled',
            'closed','paidFee','refundedFee','operations','scopeNotes')
    value={k:state[k] for k in fields if k in state}
    blob=json.dumps(value,allow_nan=False)
    require(not re.search(r'(?i)"(?:slots|rows|keys|token|accessToken|refreshToken|userId|phone|password|credentials|authorizationId|digest|writes|body|addrId|orderId|attemptId|refundId|aftersaleId|businessKey|principal)"\s*:|cloud-[a-f0-9]{32}',blob),'PRIVATE_PUBLIC_RESULT')
    value['ok'] = state.get('status')=='PASS' and state.get('settled') is True
    return value


def save(state):
    scope(state)
    T.ecs.atomic_private(ROOT/JOURNAL_NAME,json.dumps(state))
    T.ecs.atomic_private(ROOT/RESULT_NAME,json.dumps(public(state)))


def fresh(db,buyers):
    slots=[]
    for index,buyer in enumerate(buyers):
        slot=C.slot(buyer,OFFSET+index)
        slot.update(address=decimal(buyer['addrId']),applyKey=C.key(),reviewKey=C.key(),mixedWrites={})
        slots.append(slot)
    users=','.join(decimal(s['uid']) for s in slots)
    skus=','.join(decimal(s['sku']) for s in slots)
    initial=T.demo.sql(db,f"""START TRANSACTION READ ONLY;
SELECT COUNT(*) FROM mall4cloud_order.`order` WHERE user_id IN ({users});
SELECT COUNT(*) FROM mall4cloud_order.order_item WHERE sku_id IN ({skus});
SELECT COUNT(*) FROM mall4cloud_product.sku k JOIN mall4cloud_product.spu p ON p.spu_id=k.spu_id
JOIN mall4cloud_product.sku_stock x ON x.sku_id=k.sku_id
WHERE k.sku_id IN ({skus}) AND p.shop_id={G.shop} AND p.review_reason='MORROW-R7-TEST'
AND k.status=1 AND p.status=1 AND x.stock=4 AND x.actual_stock=4 AND x.lock_stock=0;
COMMIT;""")
    require([int(x) for x in initial.splitlines()]==[0,0,COUNT],'MIXED_FIXTURES_NOT_FRESH')
    state=dict(schema=SCHEMA,release=RELEASE,offset=OFFSET,n=COUNT,slots=slots,
               status='PREPARING',phase='prepare',startedUtc=time.strftime('%FT%TZ',time.gmtime()),
               metricsBefore=C.diag(db),waves=[],errors=[],settled=False,
               scopeNotes=['10 paid orders. Each races cancellation against one ordinary full-goods refund application.',
                           'Shipping competition is not covered by this driver.',
                           'No live payment, SMS, permission changes, reseeding or inventory resets.'])
    save(state)
    return state


def load_state():
    U.private(ROOT/JOURNAL_NAME)
    state=json.loads((ROOT/JOURNAL_NAME).read_text())
    scope(state)
    return state


def pending(state,slot,step,resume):
    if state.get('pending'):
        require(resume and state['pending']=={'n':slot['n'],'step':step},'INSPECT_PRIOR_PENDING_INTENT')
    state['pending']={'n':slot['n'],'step':step}
    save(state)


def finish_op(state):
    state.pop('pending',None)
    save(state)


def actor(buyer,slot,state):
    return T.Batch({'MORROW_DEMO_SKU_ID':slot['sku']},buyer['token'],dict(slots=[slot]),lambda:save(state))


def prepare(state,buyers,resume):
    require(state['status'] in ('PREPARING','HOLD') and state['phase']=='prepare','PREPARE_PHASE_ALREADY_DONE')
    for step in PREPARE_STEPS:
        for buyer,slot in zip(buyers,state['slots']):
            if step in slot['completed']:
                continue
            pending(state,slot,step,resume)
            C.controlled(buyer,slot,step)
            finish_op(state)
    for buyer,slot in zip(buyers,state['slots']):
        if 'application' in slot['mixedWrites']:
            continue
        row=T.request(buyer['token'],T.ORDER+'a/orders/'+slot['order']+'/aftersale-eligibility')
        require(str(row['orderId'])==slot['order'] and len(row['items'])==1,'WRONG_ELIGIBILITY')
        line,=row['items']
        require(line['refundableFee']==T.PRICE and line['refundableQuantity']==1
                and 'REFUND_ONLY' in line['allowedTypes'] and row['version']==slot['writes']['cancel']['body']['version'],
                'WRONG_ELIGIBLE_AMOUNT_OR_VERSION')
        body=dict(orderId=slot['order'],version=row['version'],type='REFUND_ONLY',reasonCode='OTHER',
                  description='Morrow R7 TEST cancellation versus ordinary aftersale',refundFreightFee=0,
                  evidenceFileIds=[],items=[dict(orderItemId=decimal(line['orderItemId']),quantity=1,refundGoodsFee=T.PRICE)])
        slot['mixedWrites']['application']=dict(path=T.ORDER+'a/aftersales',body=body,key=slot['applyKey'])
        save(state)
    state.update(status='READY',phase='prepare')
    save(state)


def race(state,buyers,db):
    require(state['status']=='READY' and not state.get('pending') and not state['waves'],'RACE_ALREADY_RUN_OR_NOT_READY')
    jobs=[(i,name) for i in range(COUNT) for name in ['cancel','application']]
    gate=threading.Barrier(len(jobs),timeout=20)
    state.update(status='RACING',phase='race')
    state['waves'].append(dict(step='cancel_vs_application',requests=2*COUNT,pending=True))
    save(state)
    def send(job):
        index,name=job;slot=state['slots'][index]
        op=slot['writes']['cancel'] if name=='cancel' else slot['mixedWrites']['application']
        gate.wait();start=time.monotonic()
        try:
            reply=T.request(buyers[index]['token'],op['path'],op['body'],op['key'])
            return index,name,start,time.monotonic(),'ok',reply
        except Exception as error:
            return index,name,start,time.monotonic(),safe_error(error),None
    with ThreadPoolExecutor(max_workers=len(jobs)) as pool:
        replies=list(pool.map(send,jobs))
    wave=state['waves'][-1]
    wave.update(pending=False,ms=[round((b-a)*1000,2) for _,_,a,b,_,_ in replies],
                codes=dict(Counter(code for *_,code,_ in replies)),
                overlap=sum(max(replies[2*i][2],replies[2*i+1][2])<min(replies[2*i][3],replies[2*i+1][3]) for i in range(COUNT)),
                peakOrders=max(len({i for i,_,a,b,_,_ in replies if a<=now<b}) for _,_,now,_,_,_ in replies))
    valid=True
    winners=Counter()
    for index,slot in enumerate(state['slots']):
        pair=[x for x in replies if x[0]==index]
        slot['mixedReplies']={name:dict(code=code,reply=reply) for _,name,_,_,code,reply in pair}
        good=[x for x in pair if x[4]=='ok']
        valid &= len(good)==1 and all(x[4]=='ok' or rejection(x[4]) for x in pair)
        if len(good)==1:
            _,name,_,_,_,row=good[0]
            require(str(row['orderId'])==slot['order'],'WRONG_RACE_ORDER')
            slot['winner']=name;winners[name]+=1
            if name=='cancel':actor(buyers[index],slot,state).check_reply(slot,'cancel',row)
            else:
                require(str(row['shopId'])==str(G.shop) and row['status']=='PENDING_REVIEW'
                        and row['refundGoodsFee']==T.PRICE and row['refundFreightFee']==0,'WRONG_APPLICATION_REPLY')
                slot['aftersale']=decimal(row['aftersaleId'])
    state['metricsAfter']=C.diag(db)
    state['delta']=C.difference(state['metricsBefore'],state['metricsAfter'])
    wave['winners']=dict(winners)
    state['raceOk']=bool(valid and wave['overlap']==wave['peakOrders']==COUNT and not any(state['delta'].values()))
    state.update(status='RACED' if state['raceOk'] else 'HOLD',phase='race')
    save(state)


def audit(state,db):
    users=','.join(decimal(s['uid']) for s in state['slots'])
    raw=T.demo.sql(db,f"""START TRANSACTION READ ONLY;
SELECT order_id,user_id,aftersale_id,status,COALESCE(refund_id,''),version,refund_goods_fee,refund_freight_fee,shop_id
FROM mall4cloud_order.order_aftersale WHERE user_id IN ({users}) ORDER BY order_id;
SELECT 'MARK',COUNT(*),SUM(status='SUCCEEDED'),SUM(paid_fee) FROM mall4cloud_payment.checkout_payment_attempt WHERE user_id IN ({users});
SELECT 'STOCK',COUNT(*),SUM(a.stock),SUM(a.lock_stock),SUM(a.actual_stock) FROM mall4cloud_product.sku_stock a
WHERE a.sku_id IN ({','.join(decimal(s['sku']) for s in state['slots'])});
COMMIT;""")
    rows=raw.splitlines(); applications=[line.split('\t') for line in rows if not line.startswith(('MARK\t','STOCK\t'))]
    payments=next([int(n) for n in line.split('\t')[1:]] for line in rows if line.startswith('MARK\t'))
    stock=next([int(n) for n in line.split('\t')[1:]] for line in rows if line.startswith('STOCK\t'))
    byorder={s['order']:s for s in state['slots']}
    exact=len(applications)==COUNT and len({row[0] for row in applications})==COUNT
    status_counts=Counter()
    for row in applications:
        order,user,af,status,refund,version,fee,freight,shop=row
        require(order in byorder,'FOREIGN_APPLICATION')
        slot=byorder[order]
        exact &= (user==slot['uid'] and int(fee)==T.PRICE and int(freight)==0 and int(shop)==G.shop)
        require(slot.get('aftersale',af)==af,'APPLICATION_ID_CHANGED')
        slot['aftersale']=decimal(af);slot['aftersaleVersion']=int(version)
        if refund:
            require(slot.get('refund',refund)==refund,'REFUND_ID_CHANGED');slot['refund']=T.ident(refund)
        status_counts[status]+=1
    exact &= payments==[COUNT,COUNT,COUNT*T.PRICE]
    state['audit']=dict(exact=bool(exact),applications=len(applications),statuses=dict(status_counts),payments=payments,stock=stock)
    state['metricsAfter']=C.diag(db);state['delta']=C.difference(state['metricsBefore'],state['metricsAfter'])
    state['audit']['databaseClean']=not any(state['delta'].values())
    save(state)
    require(exact,'MIXED_OWNERSHIP_OR_AMOUNT_MISMATCH')
    return state['audit']


@contextmanager
def merchant(prefix):
    cfg=T.demo.settings(T.ecs.ENV,T.ecs.RUNTIME)
    principal='MORROW_'+prefix+'_USERNAME';password='MORROW_'+prefix+'_PASSWORD'
    require(principal in cfg and password in cfg,'MERCHANT_CREDENTIAL_CONFIGURATION_REQUIRED')
    token=None
    try:
        row=T.ecs.api('mall4cloud_auth/ua/login',dict(principal=cfg[principal],credentials=cfg[password],sysType=1))
        token=row['accessToken'];require(isinstance(token,str) and token,'NO_MERCHANT_SESSION')
        yield token
    finally:
        if token:T.ecs.api('mall4cloud_auth/login_out',{},token)


def settle(state,buyers,db,resume,prefix):
    require(state.get('raceOk') and state['status'] in ('RACED','SETTLING','HOLD'),'RACE_FAILED_OR_NOT_RUN')
    audit(state,db);require(state['audit']['databaseClean'],'NEW_DATABASE_ERROR_HOLD')
    state.update(status='SETTLING',phase='settle');save(state)
    if any(s.get('winner')=='application' for s in state['slots']):
        with merchant(prefix) as token:
            for slot in state['slots']:
                if slot['winner']!='application' or slot.get('reviewed'):
                    continue
                path=T.ORDER+'m/aftersales/'+slot['aftersale']
                row=T.request(token,path)
                require(str(row['orderId'])==slot['order'] and str(row['shopId'])==str(G.shop),'MERCHANT_FOREIGN_ORDER')
                if row['status']=='PENDING_REVIEW':
                    op=slot['mixedWrites'].setdefault('review',dict(path=path+'/review',key=slot['reviewKey'],
                       body=dict(version=row['version'],decision='APPROVE',reason='Morrow R7 TEST full refund')))
                    pending(state,slot,'review',resume)
                    result=T.request(token,op['path'],op['body'],op['key'])
                    require(str(result['aftersaleId'])==slot['aftersale'] and result['status'] in ('REFUNDING','COMPLETED'),'WRONG_REVIEW_RESULT')
                    slot['reviewed']=True;finish_op(state)
                elif row['status'] in ('REFUNDING','COMPLETED'):
                    require(resume and 'review' in slot['mixedWrites'],'UNKNOWN_PREEXISTING_REVIEW')
                    slot['reviewed']=True;state.pop('pending',None);save(state)
                else:require(False,'AFTERSALE_REVIEW_NOT_READY')
    for buyer,slot in zip(buyers,state['slots']):
        api=actor(buyer,slot,state)
        if not slot.get('refund'):
            row=T.poll(lambda:T.request(buyer['token'],T.ORDER+'a/aftersales/'+slot['aftersale']),
                       lambda r:bool(r.get('refundId')),'REFUND_REFERENCE_PENDING')
            require(str(row['orderId'])==slot['order'] and row['refundGoodsFee']==T.PRICE,'WRONG_REFUND_REFERENCE')
            slot['refund']=T.ident(row['refundId']);save(state)
        if not slot.get('refunded'):
            path=T.PAY+'test-refunds/'+slot['refund']
            row=T.request(buyer['token'],path)
            api.check_control(slot,'refund',row)
            if row['status']=='SUCCEEDED':
                require(resume and 'refund' in slot['writes'],'UNKNOWN_SUCCESSFUL_REFUND')
            else:
                require(row['status'] in ('PENDING','PROCESSING'),'TEST_REFUND_NOT_ACTIONABLE')
                op=slot['writes'].setdefault('refund',dict(path=path,key=slot['keys']['refund'],
                      body=dict(outcome='SUCCEEDED',version=row['version'])))
                pending(state,slot,'refund',resume)
                result=T.request(buyer['token'],op['path'],op['body'],op['key'])
                api.check_reply(slot,'refund',result)
            slot['refunded']=True;state.pop('pending',None);save(state)
        if not slot.get('result'):
            slot['result']=api.reconcile(slot,'refund');save(state)
    for _ in range(35):
        state['ledger']=C.ledger(db,state['slots'])
        if state['ledger']['settled'] and state['ledger']['rewardsReversed']:break
        time.sleep(1)
    audit(state,db)
    state['closed']=sum(s.get('result',{}).get('closed') is True for s in state['slots'])
    state['paidFee']=sum(s.get('result',{}).get('paidFee',0) for s in state['slots'])
    state['refundedFee']=sum(s.get('result',{}).get('refundedFee',0) for s in state['slots'])
    state['settled']=bool(state['closed']==COUNT and state['ledger']['settled'] and state['ledger']['rewardsReversed']
          and state['audit']['stock']==[COUNT,COUNT*4,0,COUNT*4] and state['audit']['databaseClean'])
    state.update(status='PASS' if state['settled'] else 'HOLD',endedUtc=time.strftime('%FT%TZ',time.gmtime()))
    save(state);require(state['settled'],'SETTLEMENT_INCOMPLETE')


def load_runtime():
    global C,U,G,T
    require(__debug__ and sys.platform=='linux' and os.geteuid()==0,'LINUX_ROOT_TEST_ONLY')
    require(Path(__file__).resolve().parent==ROOT and Path.cwd()==Path('/opt/morrow/releases/59f2c8b-7326eefda193'),'WRONG_TEST_ENVIRONMENT')
    sys.path[:0]=[str(ROOT),'infra/linux']
    import cloud_r7_checkout as checkout
    import cloud_r7_candidate as candidate
    C=checkout;U=C.u;G=C.goods;T=C.t
    candidate.mounted(True)
    require(G.BASE==BASE and G.N==U.N==200 and G.shop==9910000000001 and G.CANDIDATE==RELEASE,'WRONG_R7_FIXTURE')


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('action',choices=['prepare','race','audit','settle','status'])
    parser.add_argument('--resume',action='store_true',help='explicitly recover an original pending prepare/settle intent')
    parser.add_argument('--merchant-prefix',choices=['DEMO_SHOP','SHOP_MANAGER'],default='SHOP_MANAGER')
    args=parser.parse_args();os.umask(0o077);load_runtime()
    require(not args.resume or args.action in ('prepare','settle'),'RESUME_ONLY_FOR_ORIGINAL_PREPARE_OR_SETTLE')
    state=None
    with G.locked() as db:
        if args.action in ('status','audit'):
            state=load_state()
            if args.action=='audit':audit(state,db)
            print(json.dumps(public(state)),flush=True);return 0
        try:
            with U.sessions(COUNT,offset=OFFSET) as buyers:
                state=load_state() if (ROOT/JOURNAL_NAME).exists() else fresh(db,buyers) if args.action=='prepare' else None
                require(state is not None,'PREPARE_FIRST')
                for s,b in zip(state['slots'],buyers):require(s['uid']==str(b['userId']) and s['address']==str(b['addrId']),'BUYER_SCOPE_CHANGED')
                if args.action=='prepare':prepare(state,buyers,args.resume)
                elif args.action=='race':race(state,buyers,db);audit(state,db)
                else:settle(state,buyers,db,args.resume,args.merchant_prefix)
        except BaseException as error:
            if state is not None:
                state['status']='HOLD';state['errors'].append(dict(phase=args.action,code=safe_error(error)))
                state['metricsAfter']=C.diag(db);state['delta']=C.difference(state['metricsBefore'],state['metricsAfter'])
                save(state)
            print(json.dumps(dict(ok=False,action=args.action,code=safe_error(error))),flush=True)
            return 3
        finally:
            if state is not None:state['operations']=U.summary();save(state)
        print(json.dumps(public(state)),flush=True)
        return 0 if state['status'] in ('READY','RACED','PASS') else 3

if __name__=='__main__':
    raise SystemExit(main())
