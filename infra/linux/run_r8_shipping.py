"""R8 TEST paid cancellation versus merchant shipment, followed by real return APIs.

No seeding, reset, production traffic or raw credentials in public evidence.
Requires the committed run_r7_mixed.py common driver in the same runtime directory.
"""
from __future__ import annotations
import argparse
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
import json
import os
from pathlib import Path
import re
import sys
import threading
import time

import run_r7_mixed as M

OFFSET, COUNT, BASE = 0, 10, 9909128000000
RELEASE='0ea0029-r8-fe25505a41'
SCHEMA='morrow-r8-shipping-cancel-v1'
JOURNAL_NAME='r8-shipping-cancel.journal'
RESULT_NAME='result-r8-shipping-cancel.json'
ROOT=Path('/srv/morrow/runtime')
C=U=G=T=None
require=M.require
decimal=M.decimal
safe_error=M.safe_error


def rejection(code):
    return any(code=='business_'+name or re.fullmatch(r'HTTP_4[0-9]{2}_'+name+r'_(?:no_retry|retry)',code)
        for name in ['ORDER_STATE_CONFLICT','VERSION_CONFLICT'])


def bind_common():
    # This module runs in its own process. Do not import it into another live driver.
    for name in ['OFFSET','COUNT','BASE','RELEASE','SCHEMA','JOURNAL_NAME','RESULT_NAME','ROOT','C','U','G','T']:
        setattr(M,name,globals()[name])


def scope(state):
    M.scope(state)
    for slot in state['slots']:
        for key in ['shipKey','returnKey','inspectKey']:
            require(re.fullmatch('cloud-[a-f0-9]{32}',slot[key]),'INVALID_SHIPPING_KEY')


def public(state):
    value=M.public(state)
    value['scopeNotes']=['10 paid TEST orders; one merchant shipment races one consumer paid cancellation per order.',
        'Shipment winners follow ordinary RETURN_REFUND with merchant review, TEST return tracking and resellable inspection.',
        'No direct inventory, order, refund or points state resets.']
    if 'shipmentAudit' in state:value['shipmentAudit']=state['shipmentAudit']
    return value


def save(state):
    scope(state)
    T.ecs.atomic_private(ROOT/JOURNAL_NAME,json.dumps(state))
    T.ecs.atomic_private(ROOT/RESULT_NAME,json.dumps(public(state)))


def pending(state,slot,step,resume):
    if state.get('pending'):
        require(resume and state['pending']=={'n':slot['n'],'step':step},'INSPECT_PRIOR_PENDING_INTENT')
    state['pending']={'n':slot['n'],'step':step};save(state)


def finish(state):
    state.pop('pending',None);save(state)


def actor(buyer,slot,state):
    return T.Batch({'MORROW_DEMO_SKU_ID':slot['sku']},buyer['token'],dict(slots=[slot]),lambda:save(state))


def tracking(pattern,index,returning=False):
    # Only propose normal TEST tracking strings, then obey the configured dictionary.
    serial=8000000000+index+(1000 if returning else 0)
    candidates=[f'MORROWTEST{serial:020d}',f'MORROWR8{serial}',f'TEST{serial}',f'YT{serial}',str(serial),f'SF{serial}']
    candidates += [str(serial).zfill(n) for n in range(11,19)]
    for value in candidates:
        if 8<=len(value)<=80 and re.fullmatch(pattern,value):return value
    raise RuntimeError('TEST_TRACKING_PATTERN_NEEDS_EXPLICIT_SUPPORT')


def test_carrier(db):
    raw=T.demo.sql(db,"SELECT carrier_code,tracking_pattern FROM mall4cloud_order.logistics_carrier WHERE mode='TEST' AND enabled=1 ORDER BY carrier_code;")
    for line in raw.splitlines():
        code,pattern=line.split('\t')
        require(re.fullmatch('[A-Za-z0-9_-]{1,32}',code) and len(pattern)<=200,'INVALID_TEST_CARRIER')
        try:
            for i in range(COUNT):tracking(pattern,i);tracking(pattern,i,True)
        except (RuntimeError,re.error):continue
        return code,pattern
    raise RuntimeError('NO_SUPPORTED_TEST_CARRIER')


def fresh(db,buyers):
    slots=[]
    for i,buyer in enumerate(buyers):
        slot=C.slot(buyer,i)
        slot.update(address=decimal(buyer['addrId']),applyKey=C.key(),reviewKey=C.key(),
            shipKey=C.key(),returnKey=C.key(),inspectKey=C.key(),mixedWrites={})
        slots.append(slot)
    users=','.join(decimal(s['uid']) for s in slots)
    skus=','.join(decimal(s['sku']) for s in slots)
    raw=T.demo.sql(db,f"""START TRANSACTION READ ONLY;
SELECT COUNT(*) FROM mall4cloud_order.order WHERE user_id IN ({users});
SELECT COUNT(*) FROM mall4cloud_order.order_item WHERE sku_id IN ({skus});
SELECT COUNT(*) FROM mall4cloud_product.sku k JOIN mall4cloud_product.spu p ON p.spu_id=k.spu_id
JOIN mall4cloud_product.sku_stock x ON x.sku_id=k.sku_id
WHERE k.sku_id IN ({skus}) AND p.shop_id={G.shop} AND p.review_reason='MORROW-R8-TEST'
AND k.status=1 AND p.status=1 AND x.stock=4 AND x.actual_stock=4 AND x.lock_stock=0;
COMMIT;""")
    require([int(x) for x in raw.splitlines()]==[0,0,COUNT],'SHIPPING_FIXTURES_NOT_FRESH')
    carrier,pattern=test_carrier(db)
    state=dict(schema=SCHEMA,release=RELEASE,offset=OFFSET,n=COUNT,slots=slots,
        status='PREPARING',phase='prepare',startedUtc=time.strftime('%FT%TZ',time.gmtime()),
        metricsBefore=C.diag(db),waves=[],errors=[],settled=False,carrierCode=carrier,trackingPattern=pattern)
    save(state);return state


def load_state():
    U.private(ROOT/JOURNAL_NAME)
    state=json.loads((ROOT/JOURNAL_NAME).read_text());scope(state);return state


def prepare(state,buyers,resume,prefix):
    require(state['status'] in ['PREPARING','HOLD'] and state['phase']=='prepare','PREPARE_PHASE_ALREADY_DONE')
    # Check a real tenant-bound return address before creating any transaction.
    with M.merchant(prefix) as token:
        address=T.request(token,'mall4cloud_multishop/m/return-address')
        require(address.get('addrId') and address.get('version') and not address.get('unavailableReason'),
            'MERCHANT_RETURN_ADDRESS_NOT_READY')
        for step in M.PREPARE_STEPS:
            for buyer,slot in zip(buyers,state['slots']):
                if step in slot['completed']:continue
                pending(state,slot,step,resume);C.controlled(buyer,slot,step);finish(state)
        for i,slot in enumerate(state['slots']):
            if 'shipment' in slot['mixedWrites']:continue
            row=T.request(token,T.ORDER+'m/order/order_info/'+slot['order'])
            require(str(row['orderId'])==slot['order'] and str(row['shopId'])==str(G.shop)
                and row['status']==2 and row['version']==slot['writes']['cancel']['body']['version'],
                'WRONG_SHIPPING_ORDER_VERSION')
            slot['mixedWrites']['shipment']=dict(path=T.ORDER+'m/order/delivery',key=slot['shipKey'],
                body=dict(orderId=slot['order'],version=row['version'],carrierCode=state['carrierCode'],
                    trackingNumber=tracking(state['trackingPattern'],i)))
            save(state)
    state.update(status='READY');save(state)


def race(state,buyers,db,merchant_token):
    require(state['status']=='READY' and not state.get('pending') and not state['waves'],'RACE_ALREADY_RUN_OR_NOT_READY')
    jobs=[(i,name) for i in range(COUNT) for name in ['cancel','shipment']]
    gate=threading.Barrier(len(jobs),timeout=20)
    state.update(status='RACING',phase='race')
    state['waves'].append(dict(step='shipment_vs_paid_cancellation',requests=2*COUNT,pending=True));save(state)
    def _send(token,op):
        # Return is assembled by the caller so the end time includes the real request.
        reply=T.request(token,op['path'],op['body'],op['key'])
        return time.monotonic(),'ok',reply
    def send_full(job):
        i,name=job;slot=state['slots'][i]
        op=slot['writes']['cancel'] if name=='cancel' else slot['mixedWrites']['shipment']
        token=buyers[i]['token'] if name=='cancel' else merchant_token
        gate.wait();start=time.monotonic()
        try:
            end,code,reply=_send(token,op);return i,name,start,end,code,reply
        except Exception as error:return i,name,start,time.monotonic(),safe_error(error),None
    with ThreadPoolExecutor(max_workers=len(jobs)) as pool:replies=list(pool.map(send_full,jobs))
    wave=state['waves'][-1]
    wave.update(pending=False,ms=[round((b-a)*1000,2) for _,_,a,b,_,_ in replies],
        codes=dict(Counter(code for *_,code,_ in replies)),
        overlap=sum(max(replies[2*i][2],replies[2*i+1][2])<min(replies[2*i][3],replies[2*i+1][3]) for i in range(COUNT)),
        peakOrders=max(len({i for i,_,a,b,_,_ in replies if a<=now<b}) for _,_,now,_,_,_ in replies))
    valid=True;winners=Counter()
    for i,slot in enumerate(state['slots']):
        pair=[r for r in replies if r[0]==i]
        slot['mixedReplies']={name:dict(code=code,reply=reply) for _,name,_,_,code,reply in pair}
        good=[r for r in pair if r[4]=='ok']
        valid &= len(good)==1 and all(r[4]=='ok' or rejection(r[4]) for r in pair)
        if len(good)==1:
            _,name,_,_,_,row=good[0];require(str(row['orderId'])==slot['order'],'WRONG_RACE_ORDER')
            slot['winner']=name;winners[name]+=1
            if name=='cancel':actor(buyers[i],slot,state).check_reply(slot,'cancel',row)
            else:require(str(row['shopId'])==str(G.shop) and row['status']==3,'WRONG_SHIPMENT_RESULT')
    wave['winners']=dict(winners)
    state['metricsAfter']=C.diag(db);state['delta']=C.difference(state['metricsBefore'],state['metricsAfter'])
    state['raceOk']=bool(valid and wave['overlap']==wave['peakOrders']==COUNT and not any(state['delta'].values()))
    state.update(status='RACED' if state['raceOk'] else 'HOLD');save(state)


def audit(state,db):
    users=','.join(decimal(s['uid']) for s in state['slots'])
    raw=T.demo.sql(db,f"""START TRANSACTION READ ONLY;
SELECT a.order_id,a.user_id,a.aftersale_id,a.status,COALESCE(a.refund_id,''),a.version,a.refund_goods_fee,a.refund_freight_fee,a.shop_id
FROM mall4cloud_order.order_aftersale a WHERE a.user_id IN ({users}) ORDER BY a.order_id;
SELECT 'SHIP',s.order_id,o.user_id,s.shop_id,s.mode,s.carrier_code,s.tracking_number FROM mall4cloud_order.order_shipment s
JOIN mall4cloud_order.order o ON o.order_id=s.order_id WHERE o.user_id IN ({users});
SELECT 'PAY',COUNT(*),SUM(status='SUCCEEDED'),SUM(paid_fee) FROM mall4cloud_payment.checkout_payment_attempt WHERE user_id IN ({users});
SELECT 'STOCK',COUNT(*),SUM(stock),SUM(lock_stock),SUM(actual_stock) FROM mall4cloud_product.sku_stock
WHERE sku_id IN ({','.join(decimal(s['sku']) for s in state['slots'])});
COMMIT;""")
    byorder={s['order']:s for s in state['slots']};applications=[];shipments=[];statuses=Counter()
    for line in raw.splitlines():
        parts=line.split('\t')
        if parts[0]=='PAY':payments=[int(x) for x in parts[1:]]
        elif parts[0]=='STOCK':stock=[int(x) for x in parts[1:]]
        elif parts[0]=='SHIP':shipments.append(parts[1:])
        else:applications.append(parts)
    exact=payments==[COUNT,COUNT,COUNT*T.PRICE] and len({a[0] for a in applications})==len(applications)
    for order,user,af,status,refund,version,fee,freight,shop in applications:
        require(order in byorder,'FOREIGN_APPLICATION');slot=byorder[order]
        exact &= user==slot['uid'] and int(fee)==T.PRICE and int(freight)==0 and int(shop)==G.shop
        require(slot.get('aftersale',af)==af,'APPLICATION_ID_CHANGED');slot['aftersale']=decimal(af);slot['aftersaleVersion']=int(version)
        if refund:
            require(slot.get('refund',refund)==refund,'REFUND_ID_CHANGED');slot['refund']=T.ident(refund)
        statuses[status]+=1
    shipping_slots=[s for s in state['slots'] if s.get('winner')=='shipment']
    ship_exact=len(shipments)==len(shipping_slots) and len({r[0] for r in shipments})==len(shipments)
    for order,user,shop,mode,code,tracking_number in shipments:
        require(order in byorder,'FOREIGN_SHIPMENT');slot=byorder[order];op=slot['mixedWrites']['shipment']['body']
        ship_exact &= slot.get('winner')=='shipment' and user==slot['uid'] and int(shop)==G.shop and mode=='TEST'
        ship_exact &= code==op['carrierCode'] and tracking_number==op['trackingNumber']
    state['shipmentAudit']=dict(rows=len(shipments),expected=len(shipping_slots),exact=bool(ship_exact))
    state['audit']=dict(exact=bool(exact),applications=len(applications),statuses=dict(statuses),payments=payments,stock=stock)
    state['metricsAfter']=C.diag(db);state['delta']=C.difference(state['metricsBefore'],state['metricsAfter'])
    state['audit']['databaseClean']=not any(state['delta'].values());save(state)
    require(exact and ship_exact,'SHIPPING_OWNERSHIP_OR_AMOUNT_MISMATCH')


def write_once(state,slot,name,token,path,body,key,resume):
    stored=slot['mixedWrites'].setdefault(name,dict(path=path,body=body,key=key))
    require(stored==dict(path=path,body=body,key=key),'CHANGED_ORIGINAL_INTENT')
    if name in slot.get('shippingCompleted',[]):return slot['shippingResponses'][name]
    pending(state,slot,name,resume)
    result=T.request(token,path,body,key)
    slot.setdefault('shippingResponses',{})[name]=result;slot.setdefault('shippingCompleted',[]).append(name)
    finish(state);return result


def prepare_returns(state,buyers,token,resume):
    for i,(buyer,slot) in enumerate(zip(buyers,state['slots'])):
        if slot['winner']!='shipment':continue
        if 'returnApply' not in slot.get('shippingCompleted',[]):
            if 'returnApply' in slot['mixedWrites']:
                body=slot['mixedWrites']['returnApply']['body']
            else:
                row=T.request(buyer['token'],T.ORDER+'a/orders/'+slot['order']+'/aftersale-eligibility')
                require(str(row['orderId'])==slot['order'] and len(row['items'])==1,'WRONG_RETURN_ELIGIBILITY')
                item,=row['items'];require('RETURN_REFUND' in item['allowedTypes'] and item['refundableQuantity']==1
                    and item['refundableFee']==T.PRICE,'SHIPMENT_RETURN_NOT_AVAILABLE')
                slot['returnItem']=decimal(item['orderItemId'])
                body=dict(orderId=slot['order'],version=row['version'],type='RETURN_REFUND',reasonCode='OTHER',
                    description='Morrow R8 TEST return after shipment/cancellation race',refundFreightFee=0,evidenceFileIds=[],
                    items=[dict(orderItemId=slot['returnItem'],quantity=1,refundGoodsFee=T.PRICE)])
            result=write_once(state,slot,'returnApply',buyer['token'],T.ORDER+'a/aftersales',body,slot['applyKey'],resume)
            require(result['status']=='PENDING_REVIEW' and str(result['orderId'])==slot['order'],'WRONG_RETURN_APPLICATION')
            slot['aftersale']=decimal(result['aftersaleId']);save(state)
        else:
            result=slot['shippingResponses']['returnApply'];slot['aftersale']=decimal(result['aftersaleId'])
        path=T.ORDER+'m/aftersales/'+slot['aftersale']
        for name in ['returnReview','returnSend','returnInspect']:
            if name in slot.get('shippingCompleted',[]):continue
            if name in slot['mixedWrites']:
                op=slot['mixedWrites'][name];body=op['body']
            elif name=='returnReview':
                row=T.request(token,path);require(row['status']=='PENDING_REVIEW','RETURN_REVIEW_NOT_READY')
                body=dict(version=row['version'],decision='APPROVE',reason='Morrow R8 TEST return')
            elif name=='returnSend':
                row=T.request(buyer['token'],T.ORDER+'a/aftersales/'+slot['aftersale'])
                require(row['status']=='WAIT_RETURN' and row.get('returnAddress'),'RETURN_ADDRESS_NOT_SNAPSHOTTED')
                body=dict(version=row['version'],carrierCode=state['carrierCode'],trackingNumber=tracking(state['trackingPattern'],i,True))
            else:
                row=T.request(token,path);require(row['status']=='RETURNING','RETURN_INSPECTION_NOT_READY')
                body=dict(version=row['version'],received=True,resellable=True,evidenceFileIds=[],remark='Morrow R8 TEST resellable return',
                    receivedQuantities=[dict(orderItemId=slot['returnItem'],quantity=1,resellableQuantity=1)])
            url=path+'/review' if name=='returnReview' else T.ORDER+'a/aftersales/'+slot['aftersale']+'/return' if name=='returnSend' else path+'/inspect'
            key=slot['reviewKey'] if name=='returnReview' else slot['returnKey'] if name=='returnSend' else slot['inspectKey']
            who=buyer['token'] if name=='returnSend' else token
            response=write_once(state,slot,name,who,url,body,key,resume)
            require(str(response['aftersaleId'])==slot['aftersale'] and str(response['orderId'])==slot['order'],'FOREIGN_RETURN_RESULT')
            require(response['status'] in (['WAIT_RETURN'] if name=='returnReview' else ['RETURNING'] if name=='returnSend' else ['REFUNDING','COMPLETED']),
                'WRONG_RETURN_TRANSITION')


def settle(state,buyers,db,resume,prefix):
    require(state.get('raceOk') and state['status'] in ['RACED','SETTLING','HOLD'],'RACE_FAILED_OR_NOT_RUN')
    audit(state,db);require(state['audit']['databaseClean'],'NEW_DATABASE_ERROR_HOLD')
    state.update(status='SETTLING',phase='settle');save(state)
    with M.merchant(prefix) as token:prepare_returns(state,buyers,token,resume)
    # Common cash refund and C.ledger checks use only the same pure-cash scoped users.
    # Mark every shipping return as already reviewed; no ordinary review is replayed.
    for slot in state['slots']:slot['reviewed']=True
    M.settle(state,buyers,db,resume,prefix)
    audit(state,db)
    require(state['shipmentAudit']['exact'] and state['audit']['applications']==COUNT,'FINAL_SHIPPING_LEDGER_MISMATCH')
    save(state)


def load_runtime():
    global C,U,G,T
    require(__debug__ and sys.platform=='linux' and os.geteuid()==0,'LINUX_ROOT_TEST_ONLY')
    require(Path(__file__).resolve().parent==ROOT and Path.cwd()==Path('/opt/morrow/releases/59f2c8b-7326eefda193'),'WRONG_TEST_ENVIRONMENT')
    sys.path[:0]=[str(ROOT),'infra/linux']
    import cloud_r8_checkout as checkout
    import cloud_r8_candidate as candidate
    C=checkout;U=C.u;G=C.goods;T=C.t
    candidate.mounted(True)
    require(G.BASE==BASE and G.N==U.N==200 and G.shop==9910000000001 and G.CANDIDATE==RELEASE,'WRONG_R8_FIXTURE')
    bind_common()
    # Common settle uses these globals dynamically. Keep shipping audit and journal throughout.
    M.audit=audit;M.save=save;M.pending=pending


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('action',choices=['prepare','race','audit','settle','status'])
    parser.add_argument('--resume',action='store_true')
    parser.add_argument('--merchant-prefix',choices=['DEMO_SHOP','SHOP_MANAGER'],default='SHOP_MANAGER')
    args=parser.parse_args();os.umask(0o077);load_runtime()
    require(not args.resume or args.action in ['prepare','settle'],'RESUME_ONLY_PREPARE_OR_SETTLE')
    state=None
    with G.locked() as db:
        if args.action in ['status','audit']:
            state=load_state()
            if args.action=='audit':audit(state,db)
            print(json.dumps(public(state)));return 0
        try:
            with U.sessions(COUNT,offset=OFFSET) as buyers:
                state=load_state() if (ROOT/JOURNAL_NAME).exists() else fresh(db,buyers) if args.action=='prepare' else None
                require(state is not None,'PREPARE_FIRST')
                for slot,buyer in zip(state['slots'],buyers):
                    require(slot['uid']==str(buyer['userId']) and slot['address']==str(buyer['addrId']),'BUYER_SCOPE_CHANGED')
                if args.action=='prepare':prepare(state,buyers,args.resume,args.merchant_prefix)
                elif args.action=='race':
                    with M.merchant(args.merchant_prefix) as token:race(state,buyers,db,token)
                    audit(state,db)
                else:settle(state,buyers,db,args.resume,args.merchant_prefix)
        except BaseException as error:
            if state is not None:
                state['status']='HOLD';state['errors'].append(dict(phase=args.action,code=safe_error(error)))
                state['metricsAfter']=C.diag(db);state['delta']=C.difference(state['metricsBefore'],state['metricsAfter']);save(state)
            print(json.dumps(dict(ok=False,action=args.action,code=safe_error(error))));return 3
        finally:
            if state is not None:state['operations']=U.summary();save(state)
        print(json.dumps(public(state)))
        return 0 if state['status'] in ['READY','RACED','PASS'] else 3


if __name__=='__main__':raise SystemExit(main())
