"""R8 TEST marketing matrix: real merchant coupon/activity, points and two-stage refunds.

No seed, reset, production payment or direct business-table writes. The coordinator
must provide the independent R8 account/product fixture, ten member prices and a
real READY merchant-owned SHOP_BANNER file in r8-marketing-config.private.json.
All uncertain writes retain their original target, body and key and stop.
"""
from __future__ import annotations
import argparse
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
from contextlib import contextmanager
from datetime import datetime, timedelta, timezone
import json
import os
from pathlib import Path
import re
import secrets
import sys
import threading
import time

OFFSET, COUNT, BASE = 20, 10, 9909128000000
RELEASE = '0ea0029-r8-fe25505a41'
SCHEMA = 'morrow-r8-marketing-v1'
ROOT = Path('/srv/morrow/runtime')
JOURNAL = ROOT/'r8-marketing.journal'
RESULT = ROOT/'result-r8-marketing.json'
GRANT, SPEND, DISCOUNT = 2001, 1001, 501
MEMBER_PRICE, ACTIVITY_PRICE = 18000, 17000
C = U = G = T = None


def require(value, code):
    if not value: raise RuntimeError(code)


def decimal(value):
    require(re.fullmatch('[1-9][0-9]{0,18}', str(value)), 'INVALID_DECIMAL_ID')
    return str(value)


def key(): return 'cloud-'+secrets.token_hex(16)


def amount(index): return 2*(MEMBER_PRICE if index < OFFSET+5 else ACTIVITY_PRICE)-DISCOUNT-SPEND


def first_unit(total):
    require(type(total) is int and total >= 0, 'INVALID_INTEGER_FEE')
    return total//2+total%2


def expected_points(due, stage):
    require(stage in (0, 1, 2), 'INVALID_STAGE')
    cash=0 if stage==0 else first_unit(due) if stage==1 else due
    returned=0 if stage==0 else first_unit(SPEND) if stage==1 else SPEND
    reversed_reward=due//100-(due-cash)//100
    return GRANT-SPEND+due//100+returned-reversed_reward, returned, reversed_reward


def scope(state):
    require(state['schema']==SCHEMA and state['release']==RELEASE and len(state['slots'])==COUNT, 'WRONG_MARKETING_JOURNAL')
    for n,s in enumerate(state['slots']):
        require(s['index']==OFFSET+n and s['sku']==str(BASE+501+OFFSET+n)
                and s['spu']==str(BASE+1+OFFSET+n), 'WRONG_MARKETING_SLOT')
        decimal(s['uid']); decimal(s['address'])
    require(len({s['uid'] for s in state['slots']})==COUNT, 'DUPLICATE_USER_SCOPE')
    for s in [state,*state['slots']]:
        for op in s.get('writes',{}).values():
            require(re.fullmatch('cloud-[a-f0-9]{32}',op['key']), 'INVALID_WRITE_KEY')
    for name,label,field in [('coupon','createCoupon','couponId'),('activity','createActivity','activityId')]:
        if name in state:
            require(decimal(state[name])==decimal(state['writes'][label]['reply'][field]),'MARKETING_RESOURCE_BINDING_CHANGED')
    for s in state['slots']:
        if 'order' in s:
            reply=s['writes']['submit']['reply'];line,=reply['orders']
            require(decimal(s['order'])==decimal(line['orderId']) and s['group']==reply['paymentGroupId'],'ORDER_BINDING_CHANGED')
        if 'coupon' in s:
            require(decimal(s['coupon'])==decimal(s['writes']['claim']['reply']['couponInstanceId']),'COUPON_BINDING_CHANGED')


def public(state):
    names=('schema','release','phase','status','startedUtc','endedUtc','audits','duplicates','withdrawals',
           'metricsBefore','metricsAfter','delta','errors','coverage','cleanup','operations')
    result={k:state[k] for k in names if k in state}
    raw=json.dumps(result, allow_nan=False)
    require(not re.search(r'(?i)"(?:slots|rows|keys|key|token|accessToken|refreshToken|userId|uid|phone|password|credentials|authorizationId|digest|writes|body|addrId|addressId|orderId|attemptId|refundId|aftersaleId|businessKey|principal|bannerFileId|couponId|couponInstanceId|activityId)"\s*:|cloud-[a-f0-9]{32}',raw), 'PRIVATE_PUBLIC_RESULT')
    result['ok']=state.get('status')=='PASS' and state.get('audits',{}).get('2',{}).get('ok') is True
    return result


def save(state):
    scope(state)
    T.ecs.atomic_private(JOURNAL,json.dumps(state))
    T.ecs.atomic_private(RESULT,json.dumps(public(state)))


def read():
    U.private(JOURNAL); state=json.loads(JOURNAL.read_text());scope(state);return state


def safe_error(error):
    if T is not None and isinstance(error,T.Failure):
        value=str(error)
        return value if re.fullmatch('[A-Za-z0-9_]{1,140}',value) else 'API_FAILURE'
    if isinstance(error,RuntimeError) and re.fullmatch('[A-Z][A-Z0-9_]{1,110}',str(error)):return str(error)
    return type(error).__name__


def write(state, owner, label, token, path, body, resume=False, idempotent=True):
    op=owner.setdefault('writes',{}).setdefault(label,dict(path=path,body=body,key=key(),idempotent=idempotent))
    require(op['path']==path and op['body']==body and op['idempotent']==idempotent, 'ORIGINAL_INTENT_CHANGED')
    if 'reply' in op:return op['reply']
    marker={'scope':owner.get('index','GLOBAL'),'step':label}
    if state.get('pending'):
        require(state['pending']==marker and resume and idempotent,'INSPECT_UNCERTAIN_OR_NONIDEMPOTENT_WRITE')
    state['pending']=marker;save(state)
    row=T.request(token,path,body,op['key'])
    op['reply']=row;state.pop('pending',None);save(state);return row


def management_prefix(cfg,kind):
    require(kind in ('merchant','platform'),'INVALID_MANAGEMENT_KIND')
    candidates=('MORROW_SHOP_MANAGER',) if kind=='merchant' else ('MORROW_PLATFORM_MANAGER','MORROW_PLATFORM')
    prefix=next((p for p in candidates if all(isinstance(cfg.get(p+s),str) and bool(cfg[p+s])
                for s in ('_USERNAME','_PASSWORD'))),None)
    require(prefix is not None,'MANAGEMENT_CREDENTIALS_REQUIRED')
    return prefix


@contextmanager
def management(kind):
    cfg=T.demo.settings(T.ecs.ENV,T.ecs.RUNTIME)
    prefix=management_prefix(cfg,kind)
    token=None
    try:
        row=T.ecs.api('mall4cloud_auth/ua/login',dict(principal=cfg[prefix+'_USERNAME'],credentials=cfg[prefix+'_PASSWORD'],sysType=1 if kind=='merchant' else 2))
        token=row['accessToken'];require(isinstance(token,str) and bool(token),'NO_MANAGEMENT_SESSION')
        yield token
    finally:
        if token:T.ecs.api('mall4cloud_auth/login_out',{},token)


def fresh(db,buyers):
    slots=[dict(index=OFFSET+i,uid=decimal(b['userId']),address=decimal(b['addrId']),
                sku=str(BASE+501+OFFSET+i),spu=str(BASE+1+OFFSET+i),writes={},refunds=[]) for i,b in enumerate(buyers)]
    users=','.join(s['uid'] for s in slots);skus=','.join(s['sku'] for s in slots)
    raw=T.demo.sql(db,f"""START TRANSACTION READ ONLY;
SELECT COUNT(*) FROM mall4cloud_order.order WHERE user_id IN ({users});
SELECT COUNT(*) FROM mall4cloud_product.sku s JOIN mall4cloud_product.spu p ON p.spu_id=s.spu_id
 JOIN mall4cloud_product.sku_stock x ON x.sku_id=s.sku_id
 JOIN mall4cloud_product.sku_member_price m ON m.sku_id=s.sku_id AND m.member_level_id=1 AND m.price_fee={MEMBER_PRICE}
 JOIN mall4cloud_product.sku_member_price_revision v ON v.sku_id=s.sku_id
 WHERE s.sku_id IN ({skus}) AND p.shop_id={G.shop} AND p.status=1 AND p.review_reason='MORROW-R8-TEST'
 AND s.status=1 AND s.price_fee=19900 AND x.actual_stock=4 AND x.stock=4 AND x.lock_stock=0;
SELECT COUNT(*),COALESCE(SUM(ledger_balance<>0 OR reserved_points<>0 OR available_points<>0),0)
 FROM mall4cloud_user.morrow_points_account WHERE user_id IN ({users});
COMMIT;""")
    require(raw.splitlines()==['0',str(COUNT),str(COUNT)+'\t0'],'MARKETING_FIXTURE_NOT_PRISTINE')
    state=dict(schema=SCHEMA,release=RELEASE,slots=slots,writes={},phase='configure',status='PREPARING',
               startedUtc=time.strftime('%FT%TZ',time.gmtime()),metricsBefore=C.diag(db),audits={},duplicates=[],errors=[],
               coverage={'memberPriceOrders':5,'activityPriceOrders':5,'couponAndPointsOrders':10,
                         'quantityPerOrder':2,'refundStages':2,'uncovered':['platform+shop coupon stacking','freight coupons','expired points/coupons','activity quota restoration on refund']})
    save(state);return state


def configure(state,buyers,resume):
    require(state['phase']=='configure','CONFIGURATION_ALREADY_FINISHED')
    p=ROOT/'r8-marketing-config.private.json';U.private(p);config=json.loads(p.read_text())
    banner=decimal(config['bannerFileId'])
    with management('merchant') as token:
        # Mutable times are generated once and remain part of the original intent.
        state.setdefault('startsAt',(datetime.now(timezone.utc)-timedelta(minutes=1)).isoformat().replace('+00:00','Z'))
        state.setdefault('endsAt',(datetime.now(timezone.utc)+timedelta(hours=8)).isoformat().replace('+00:00','Z'))
        activity_body=dict(name='MORROW-R8-MARKETING-ACTIVITY',bannerFileId=banner,startsAt=state['startsAt'],endsAt=state['endsAt'],
            skus=[dict(skuId=s['sku'],activityPriceFee=ACTIVITY_PRICE,activityStock=4,perUserLimit=2) for s in state['slots'][5:]])
        a=write(state,state,'createActivity',token,'mall4cloud_multishop/m/activities',activity_body,resume,False)
        state['activity']=decimal(a['activityId']);save(state)
        a=write(state,state,'publishActivity',token,'mall4cloud_multishop/m/activities/'+state['activity']+'/publish',dict(version=a['version']),resume)
        require(a['status']=='ACTIVE' and a['transactionEnabled'] is True,'ACTIVITY_NOT_TRANSACTIONAL_ACTIVE')
        coupon_body=dict(name='MORROW-R8-MARKETING-COUPON',scope='SHOP',thresholdFee=0,discountFee=DISCOUNT,
            totalQuantity=COUNT,perUserLimit=1,startsAt=state['startsAt'],expiresAt=state['endsAt'],eligibleSpuIds=[s['spu'] for s in state['slots']])
        c=write(state,state,'createCoupon',token,'mall4cloud_multishop/m/coupons',coupon_body,resume,False)
        state['coupon']=decimal(c['couponId']);save(state)
        c=write(state,state,'publishCoupon',token,'mall4cloud_multishop/m/coupons/'+state['coupon']+'/publish',dict(version=c['version']),resume)
        require(c['status']=='ACTIVE','COUPON_NOT_ACTIVE')
    with management('platform') as token:
        for s,b in zip(state['slots'],buyers):
            if 'grant' not in s['writes']:
                account=T.request(b['token'],'mall4cloud_user/a/points/account')
                require(account['availablePoints']==account['ledgerBalance']==account['reservedPoints']==0,'NONZERO_INITIAL_POINTS')
                s['grantBody']=dict(userId=s['uid'],delta=GRANT,reason='MORROW R8 synthetic marketing test grant',expiresAt=None,version=account['version']);save(state)
            write(state,s,'grant',token,'mall4cloud_user/p/points/adjustments',s['grantBody'],resume)
            row=write(state,s,'claim',b['token'],'mall4cloud_user/a/coupons/'+state['coupon']+'/claim',{},resume)
            require(row['couponId']==state['coupon'] and row['instanceStatus']=='AVAILABLE','COUPON_CLAIM_MISMATCH')
            s['coupon']=decimal(row['couponInstanceId']);save(state)
    state.update(phase='prepare',status='CONFIGURED');save(state)


def validate_quote(slot,q):
    shop,=q['shops'];item,=shop['items'];unit=MEMBER_PRICE if slot['index']<OFFSET+5 else ACTIVITY_PRICE
    expected_source='MEMBER' if slot['index']<OFFSET+5 else 'ACTIVITY'
    require(str(shop['shopId'])==str(G.shop) and str(item['skuId'])==slot['sku'] and item['count']==2
            and item['priceSource']==expected_source and item['unitPriceFee']==unit
            and item['itemTotalFee']==q['goodsFee']==2*unit and q['discountFee']==DISCOUNT
            and q['pointsFee']==q['pointsUsed']==SPEND and q['freightFee']==0
            and q['payableFee']==amount(slot['index']), 'MARKETING_PRICE_NOT_ACTUALLY_APPLIED')


def detail(b,s):
    row=T.request(b['token'],T.ORDER+'p/myOrder/order_detail?orderId='+s['order'])
    line,=row['orderItems']
    require(str(row['orderId'])==s['order'] and row['paymentGroupId']==s['group'] and str(line['skuId'])==s['sku']
            and line['count']==2,'OWNED_ORDER_IDENTITY_MISMATCH')
    if row.get('isPayed')==1:
        require(row['actualTotal']==s['due'] and line['paidGoodsFee']==s['due'],'OWNED_ORDER_AMOUNT_MISMATCH')
    return row


def confirmed_payment(b,s):
    # TEST control changes provider state only. The normal consumer query performs
    # provider reconciliation and advances the real payment and order ledgers.
    def attempt():
        row=T.request(b['token'],T.PAY+'attempts/'+s['attempt'])
        require(row['attemptId']==s['attempt'] and row['paymentGroupId']==s['group']
                and row['mode']=='TEST' and row['channel']=='ALIPAY','PAYMENT_ATTEMPT_BINDING_MISMATCH')
        require(row['status'] in ('PENDING','PROCESSING','UNKNOWN','SUCCEEDED'),'PAYMENT_ATTEMPT_TERMINAL_FAILURE')
        if row.get('paidFee') is not None:require(row['paidFee']==s['due'],'CONFIRMED_PAYMENT_AMOUNT_MISMATCH')
        if row['status']=='SUCCEEDED':require(row.get('paidFee')==s['due'],'CONFIRMED_PAYMENT_AMOUNT_MISMATCH')
        return row
    result=T.poll(attempt,lambda row:row['status']=='SUCCEEDED','PAYMENT_ATTEMPT_PENDING')
    # The attempt projection has no currency field; the owned group supplies it.
    group=T.request(b['token'],T.PAY+'groups/'+s['group'])
    require(group['paymentGroupId']==s['group'] and group['orderIds']==[s['order']]
            and group['currency']=='CNY' and group['payableFee']==s['due']
            and group['status']=='SUCCEEDED','CONFIRMED_PAYMENT_GROUP_MISMATCH')
    return result


def confirmed_refund(b,s,aftersale,refund,cash):
    # This is the real cash refund query, not the TEST provider control record.
    def read_refund():
        row=T.request(b['token'],T.REFUND+refund)
        require(row['refundId']==refund and str(row['orderId'])==s['order']
                and str(row['aftersaleId'])==aftersale and row['amountFee']==cash
                and row['currency']=='CNY' and row['channel']=='ALIPAY','CASH_REFUND_BINDING_MISMATCH')
        require(row['status'] in ('PENDING','PROCESSING','UNKNOWN','SUCCEEDED'),'CASH_REFUND_TERMINAL_FAILURE')
        return row
    return T.poll(read_refund,lambda row:row['status']=='SUCCEEDED'
                  and row.get('marketingCompensationStatus')=='COMPLETED','MARKETING_COMPENSATION_PENDING')


def prepare(state,buyers,db,resume):
    require(state['phase']=='prepare','PREPARE_PHASE_NOT_READY')
    for s,b in zip(state['slots'],buyers):
        q=write(state,s,'quote',b['token'],T.ORDER+'a/checkout/buy-now/quote',dict(skuId=s['sku'],count=2,addressId=s['address'],points=SPEND,shopCouponIds={str(G.shop):s['coupon']}),resume,False)
        validate_quote(s,q);s['due']=q['payableFee'];save(state)
        trade=write(state,s,'submit',b['token'],T.ORDER+'a/checkout/submit',dict(quoteId=q['quoteId']),resume)
        order,=trade['orders'];require(trade['payableFee']==order['payableFee']==s['due'],'WRONG_MARKETING_TRADE')
        s.update(order=decimal(order['orderId']),group=T.ident(trade['paymentGroupId']));save(state)
        group=T.request(b['token'],T.PAY+'groups/'+s['group'])
        require(group['orderIds']==[s['order']] and group['payableFee']==s['due'] and group['currency']=='CNY'
                and any(c['code']=='ALIPAY' and c['mode']=='TEST' and c['enabled'] is True for c in group['channels']),'NOT_TEST_GROUP')
        a=write(state,s,'attempt',b['token'],T.PAY+'groups/'+s['group']+'/attempts',dict(channel='ALIPAY'),resume)
        require(a['mode']=='TEST' and a['paymentGroupId']==s['group'],'NOT_TEST_ATTEMPT');s['attempt']=T.ident(a['attemptId']);save(state)
        if 'payment' not in s['writes']:
            control=T.request(b['token'],T.PAY+'attempts/'+s['attempt']+'/test-result')
            require(control['mode']=='TEST' and control['amountFee']==s['due'] and control['status'] in ('PENDING','PROCESSING'),'NOT_TEST_PAYMENT')
            s['paymentBody']=dict(outcome='SUCCEEDED',version=control['version']);save(state)
        p=write(state,s,'payment',b['token'],T.PAY+'attempts/'+s['attempt']+'/test-result',s['paymentBody'],resume)
        require(p['status']=='SUCCEEDED' and p['amountFee']==s['due'],'TEST_PAYMENT_FAILED')
        confirmed_payment(b,s)
        T.poll(lambda:detail(b,s),lambda r:r['status']==2 and r['isPayed']==1,'PAID_ORDER_PENDING')
    audit(state,db,0,wait=True)
    state.update(phase='partial',status='PAID');save(state)


def audit(state,db,stage,wait=False):
    require(stage in (0,1,2),'INVALID_AUDIT_STAGE')
    cleaned=state.get('phase')=='complete'
    deadline=time.monotonic()+70
    while True:
        samples=[];expected=[]
        for s in state['slots']:
            uid,order,sku=decimal(s['uid']),decimal(s['order']),decimal(s['sku'])
            withdrawn=decimal(s['withdrawnOldApplication']) if s.get('withdrawnOldApplication') else '0'
            old_count=int(withdrawn!='0')
            shipped=int('reply' in s.get('writes',{}).get('shipment',{}))
            pbal,preturn,reversed_reward=expected_points(s['due'],stage)
            if cleaned:pbal-=GRANT
            cash=0 if stage==0 else first_unit(s['due']) if stage==1 else s['due']
            q=f"""START TRANSACTION READ ONLY;
SELECT COUNT(*),COALESCE(SUM(status='SUCCEEDED'),0),COALESCE(SUM(amount_fee),0) FROM mall4cloud_payment.checkout_aftersale_refund WHERE user_id={uid} AND order_id={order};
SELECT COUNT(*),SUM(status='{('AVAILABLE' if stage==2 else 'USED')}') FROM mall4cloud_multishop.morrow_marketing_coupon_instance WHERE user_id={uid} AND coupon_instance_id={decimal(s['coupon'])};
SELECT COUNT(*) FROM mall4cloud_multishop.morrow_marketing_coupon_ledger WHERE user_id={uid} AND coupon_instance_id={s['coupon']} AND entry_type='RETURN';
SELECT ledger_balance,available_points,reserved_points FROM mall4cloud_user.morrow_points_account WHERE user_id={uid};
SELECT COUNT(*),COALESCE(SUM(status='SUCCEEDED'),0),COALESCE(SUM(returned_points),0),COALESCE(SUM(reversed_reward_points),0) FROM mall4cloud_user.morrow_points_refund_operation WHERE user_id={uid};
SELECT stock,actual_stock,lock_stock FROM mall4cloud_product.sku_stock WHERE sku_id={sku};
SELECT COUNT(*),COALESCE(SUM(status='SENT'),0) FROM mall4cloud_order.order_marketing_refund_outbox WHERE user_id={uid};
SELECT COUNT(*),COALESCE(SUM(status='COMPLETED'),0),COALESCE(SUM(status='CLOSED'),0),
 COALESCE(SUM(status='CLOSED' AND aftersale_id={withdrawn} AND type='REFUND_ONLY' AND refund_id IS NULL AND refund_authorization_id IS NULL),0)
 FROM mall4cloud_order.order_aftersale WHERE user_id={uid} AND order_id={order};
SELECT COUNT(*),COALESCE(SUM(mode='TEST' AND carrier_code='MORROW_LOCAL_TEST' AND tracking_number='{return_tracking(s['index'],0)}'),0)
 FROM mall4cloud_order.order_shipment WHERE order_id={order} AND shop_id={G.shop};
SELECT COUNT(*),COALESCE(SUM(r.inspection_received=1 AND r.inspection_resellable=1 AND r.carrier_code='MORROW_LOCAL_TEST'
 AND JSON_LENGTH(r.inspection_json->'$.receivedQuantities')=1
 AND r.inspection_json->>'$.receivedQuantities[0].quantity'='1'
 AND r.inspection_json->>'$.receivedQuantities[0].resellableQuantity'='1'),0)
 FROM mall4cloud_order.order_aftersale_return r JOIN mall4cloud_order.order_aftersale a ON a.aftersale_id=r.aftersale_id
 WHERE a.user_id={uid} AND a.order_id={order} AND a.type='RETURN_REFUND';
COMMIT;"""
            rows=[[int(v) if v!='NULL' else 0 for v in line.split()] for line in T.demo.sql(db,q).splitlines()]
            want=[[stage,stage,cash],[1,1],[1 if stage==2 else 0],[pbal,pbal,0],[stage,stage,preturn,reversed_reward],
                  [2+stage,2+stage,0],[stage,stage],[stage+old_count,stage,old_count,old_count],
                  [shipped,shipped],[stage,stage]]
            samples.append(rows);expected.append(want)
        ok=samples==expected
        if ok or not wait or time.monotonic()>=deadline:break
        time.sleep(1)
    result=dict(stage=stage,orders=COUNT,ok=ok,allMatched=sum(a==b for a,b in zip(samples,expected)),
                refunds=sum(x[0][0] for x in samples),cashRefunded=sum(x[0][2] for x in samples),
                couponsReturned=sum(x[2][0] for x in samples),pointsReturned=sum(x[4][2] for x in samples),
                rewardsReversed=sum(x[4][3] for x in samples),stock=sum(x[5][0] for x in samples),
                availablePoints=sum(x[3][1] for x in samples),completedAftersales=sum(x[7][1] for x in samples),
                withdrawnOldApplications=sum(x[7][3] for x in samples),shipments=sum(x[8][1] for x in samples),
                resellableReturnInspections=sum(x[9][1] for x in samples))
    state['audits'][str(stage)+'AfterCleanup' if cleaned else str(stage)]=result
    save(state);require(ok,'MARKETING_LEDGER_NOT_RECONCILED');return result


def replay_refund(state,s,refund,b,db):
    before=T.demo.sql(db,credit_query(s))
    gate=threading.Barrier(4,timeout=12);op=s['writes'][refund['controlStep']]
    def go(_):
        gate.wait();return T.request(b['token'],op['path'],op['body'],op['key'])
    with ThreadPoolExecutor(max_workers=4) as pool:replies=list(pool.map(go,range(4)))
    require(all(x['refundId']==refund['refund'] and x['status']=='SUCCEEDED' and x['amountFee']==refund['cash'] for x in replies),'REFUND_REPLAY_MISMATCH')
    after=T.demo.sql(db,credit_query(s));require(before==after,'DUPLICATE_REFUND_MUTATED_LEDGER')
    state['duplicates'].append(dict(stage=refund['stage'],slot=s['index']-OFFSET,requests=4,unchanged=True))
    refund['replayVerified']=True;save(state)


def credit_query(s):
    uid=decimal(s['uid'])
    return f"""START TRANSACTION READ ONLY;
SELECT COUNT(*),COALESCE(SUM(amount_fee),0) FROM mall4cloud_payment.checkout_aftersale_refund WHERE user_id={uid};
SELECT COUNT(*),COALESCE(SUM(returned_points),0),COALESCE(SUM(reversed_reward_points),0) FROM mall4cloud_user.morrow_points_refund_operation WHERE user_id={uid};
SELECT ledger_balance,available_points,reserved_points FROM mall4cloud_user.morrow_points_account WHERE user_id={uid};
SELECT COUNT(*) FROM mall4cloud_multishop.morrow_marketing_coupon_ledger WHERE user_id={uid} AND entry_type='RETURN';
SELECT stock,actual_stock,lock_stock FROM mall4cloud_product.sku_stock WHERE sku_id={decimal(s['sku'])};
COMMIT;"""


def return_tracking(index,stage):
    require(OFFSET<=index<OFFSET+COUNT and stage in (0,1,2),'RETURN_TRACKING_OUTSIDE_SCOPE')
    return f'MORROWTEST2026123188{index:02d}{stage:02d}'


def check_test_carrier(state,db):
    rows=T.demo.sql(db,"SELECT carrier_code,tracking_pattern FROM mall4cloud_order.logistics_carrier WHERE carrier_code='MORROW_LOCAL_TEST' AND mode='TEST' AND enabled=1;").splitlines()
    require(len(rows)==1,'MARKETING_TEST_CARRIER_REQUIRED')
    carrier,pattern=rows[0].split('\t');require(carrier=='MORROW_LOCAL_TEST' and len(pattern)<=200,'INVALID_RETURN_TEST_CARRIER')
    require(all(re.fullmatch(pattern,return_tracking(i,j)) for i in range(OFFSET,OFFSET+COUNT) for j in (0,1,2)),
            'RETURN_TRACKING_PATTERN_MISMATCH')
    require(state.get('returnCarrier',carrier)==carrier and state.get('returnTrackingPattern',pattern)==pattern,'RETURN_CARRIER_CHANGED')
    state.update(returnCarrier=carrier,returnTrackingPattern=pattern);save(state)


def owned_aftersale(row,s,aid,kind):
    require(str(row['aftersaleId'])==aid and str(row['orderId'])==s['order'] and str(row['shopId'])==str(G.shop)
            and row['type']==kind,'OWNED_RETURN_APPLICATION_MISMATCH')


def withdraw_old_application(state,s,b,resume):
    old=s['writes'].get('apply1')
    if old is None:return
    require('reply' in old,'UNKNOWN_ORIGINAL_CASH_APPLICATION')
    aid=decimal(old['reply']['aftersaleId'])
    rejected=s['writes'].get('review1')
    if rejected is not None:
        require(state.get('legacyReviewRejectionConfirmed') is True
                and rejected.get('definitiveRejection')=={'http':409,'code':'AFTERSALE_STATE_CONFLICT'}
                and 'reply' not in rejected,'LEGACY_REVIEW_REJECTION_MUST_BE_CONFIRMED')
    label='withdrawOldApplication'
    if label not in s['writes']:
        row=T.request(b['token'],T.ORDER+'a/aftersales/'+aid);owned_aftersale(row,s,aid,'REFUND_ONLY')
        require(row['status']=='PENDING_REVIEW' and row.get('refundId') is None,'OLD_APPLICATION_NOT_WITHDRAWABLE')
        s[label+'Body']=dict(version=row['version'],reason='MORROW R8 withdraw unshipped partial request; test normal shipped return policy');save(state)
    row=write(state,s,label,b['token'],T.ORDER+'a/aftersales/'+aid+'/cancel',s[label+'Body'],resume)
    owned_aftersale(row,s,aid,'REFUND_ONLY')
    require(row['status']=='CLOSED' and row.get('refundId') is None,'OLD_APPLICATION_NOT_WITHDRAWN')
    current=T.request(b['token'],T.ORDER+'a/aftersales/'+aid);owned_aftersale(current,s,aid,'REFUND_ONLY')
    require(current['status']=='CLOSED' and current.get('refundId') is None,'WITHDRAWN_APPLICATION_CHANGED')
    s['withdrawnOldApplication']=aid;save(state)


def ship_for_returns(state,buyers,merchant,db,resume):
    require(state.get('audits',{}).get('0',{}).get('ok') is True,'PAID_MARKETING_AUDIT_REQUIRED')
    for s,b in zip(state['slots'],buyers):withdraw_old_application(state,s,b,resume)
    state['withdrawals']=dict(count=sum(bool(s.get('withdrawnOldApplication')) for s in state['slots']),
        persistedStatus='CLOSED',cashRefunds=0,originalRecordsRetained=True)
    address=T.request(merchant,'mall4cloud_multishop/m/return-address')
    require(address.get('addrId') and address.get('version') and not address.get('unavailableReason'),'MARKETING_RETURN_ADDRESS_NOT_READY')
    check_test_carrier(state,db)
    state.setdefault('coverage',{}).update(refundPath='SHIPPED_RETURN_REFUND',
        policy='Unshipped partial refunds remain rejected; the original pending request is normally withdrawn.')
    save(state)
    for s,b in zip(state['slots'],buyers):
        if 'shipment' not in s['writes']:
            row=T.request(merchant,T.ORDER+'m/order/order_info/'+s['order'])
            require(str(row['orderId'])==s['order'] and str(row['shopId'])==str(G.shop) and row['status']==2,'MARKETING_SHIPMENT_NOT_READY')
            s['shipmentBody']=dict(orderId=s['order'],version=row['version'],carrierCode=state['returnCarrier'],trackingNumber=return_tracking(s['index'],0));save(state)
        row=write(state,s,'shipment',merchant,T.ORDER+'m/order/delivery',s['shipmentBody'],resume)
        require(str(row['orderId'])==s['order'] and str(row['shopId'])==str(G.shop) and row['status']==3,'MARKETING_SHIPMENT_REPLY_MISMATCH')
        logistics=row.get('logistics') or {}
        require(logistics.get('carrierCode')==state['returnCarrier'] and logistics.get('mode')=='TEST'
                and logistics.get('trackingNumber')==s['shipmentBody']['trackingNumber'],'MARKETING_SHIPMENT_TRACKING_MISMATCH')
        require(detail(b,s)['status'] in (3,5),'MARKETING_ORDER_NOT_SHIPPED')


def return_application(state,s,b,merchant,stage,resume):
    label='returnApply'+str(stage)
    cash=first_unit(s['due']) if stage==1 else s['due']-first_unit(s['due'])
    if label not in s['writes']:
        e=T.request(b['token'],T.ORDER+'a/orders/'+s['order']+'/aftersale-eligibility');line,=e['items']
        require(str(e['orderId'])==s['order'] and line['refundableQuantity']==3-stage
                and line['refundableFee']==(s['due'] if stage==1 else cash)
                and 'RETURN_REFUND' in line['allowedTypes'],'SHIPPED_RETURN_ELIGIBILITY_MISMATCH')
        s[label+'Body']=dict(orderId=s['order'],version=e['version'],type='RETURN_REFUND',reasonCode='OTHER',
            description='MORROW R8 normal partial/full shipped marketing return',refundFreightFee=0,evidenceFileIds=[],
            items=[dict(orderItemId=decimal(line['orderItemId']),quantity=1,refundGoodsFee=cash)]);save(state)
    a=write(state,s,label,b['token'],T.ORDER+'a/aftersales',s[label+'Body'],resume)
    aid=decimal(a['aftersaleId']);owned_aftersale(a,s,aid,'RETURN_REFUND')
    require(a['refundGoodsFee']==cash and a['status']=='PENDING_REVIEW','WRONG_RETURN_APPLICATION')
    item=s[label+'Body']['items'][0]['orderItemId']
    path=T.ORDER+'m/aftersales/'+aid
    for kind in ('Review','Send','Inspect'):
        step='return'+kind+str(stage)
        if step not in s['writes']:
            who=b['token'] if kind=='Send' else merchant
            row=T.request(who,T.ORDER+'a/aftersales/'+aid if kind=='Send' else path)
            owned_aftersale(row,s,aid,'RETURN_REFUND')
            if kind=='Review':
                require(row['status']=='PENDING_REVIEW','RETURN_REVIEW_NOT_READY')
                body=dict(version=row['version'],decision='APPROVE',reason='MORROW R8 shipped marketing return')
            elif kind=='Send':
                require(row['status']=='WAIT_RETURN' and row.get('returnAddress'),'RETURN_ADDRESS_NOT_SNAPSHOTTED')
                body=dict(version=row['version'],carrierCode=state['returnCarrier'],trackingNumber=return_tracking(s['index'],stage))
            else:
                require(row['status']=='RETURNING','MARKETING_RETURN_INSPECTION_NOT_READY')
                body=dict(version=row['version'],received=True,resellable=True,evidenceFileIds=[],remark='MORROW R8 TEST one resellable returned unit',
                    receivedQuantities=[dict(orderItemId=item,quantity=1,resellableQuantity=1)])
            s[step+'Body']=body;save(state)
        target=path+'/review' if kind=='Review' else T.ORDER+'a/aftersales/'+aid+'/return' if kind=='Send' else path+'/inspect'
        row=write(state,s,step,b['token'] if kind=='Send' else merchant,target,s[step+'Body'],resume)
        owned_aftersale(row,s,aid,'RETURN_REFUND')
        require(row['status'] in (('WAIT_RETURN',) if kind=='Review' else ('RETURNING',) if kind=='Send' else ('REFUNDING','COMPLETED')),'WRONG_RETURN_TRANSITION')
    return aid,cash


def refund_stage(state,buyers,db,stage,resume):
    require(state['phase']==('partial' if stage==1 else 'full'),'REFUND_PHASE_NOT_READY')
    with management('merchant') as merchant:
        if stage==1:ship_for_returns(state,buyers,merchant,db,resume)
        else:check_test_carrier(state,db)
        for s,b in zip(state['slots'],buyers):
            aid,cash=return_application(state,s,b,merchant,stage,resume)
            a=T.poll(lambda:T.request(b['token'],T.ORDER+'a/aftersales/'+aid),lambda x:bool(x.get('refundId')),'REFUND_REFERENCE_PENDING')
            rid=T.ident(a['refundId']);control='refund'+str(stage)
            if control not in s['writes']:
                test=T.request(b['token'],T.PAY+'test-refunds/'+rid)
                require(test['mode']=='TEST' and test['currency']=='CNY' and test['refundId']==rid and test['amountFee']==cash
                        and test['status'] in ('PENDING','PROCESSING'),'TEST_REFUND_NOT_ACTIONABLE')
                s[control+'Body']=dict(outcome='SUCCEEDED',version=test['version']);save(state)
            result=write(state,s,control,b['token'],T.PAY+'test-refunds/'+rid,s[control+'Body'],resume)
            require(result['refundId']==rid and result['status']=='SUCCEEDED' and result['amountFee']==cash,'REFUND_CONTROL_MISMATCH')
            confirmed_refund(b,s,aid,rid,cash)
            row=detail(b,s);line,=row['orderItems']
            require(line['refundedQuantity']==stage and line['refundedFee']==(first_unit(s['due']) if stage==1 else s['due'])
                    and (row['status']==6 if stage==2 else row['status']!=6),'ORDER_REFUND_QUANTITY_MISMATCH')
            refund=next((x for x in s['refunds'] if x['stage']==stage),None)
            if refund is None:
                refund=dict(stage=stage,refund=rid,cash=cash,controlStep=control);s['refunds'].append(refund);save(state)
    audit(state,db,stage,wait=True)
    for s,b in zip(state['slots'],buyers):
        refund=next(x for x in s['refunds'] if x['stage']==stage)
        if not refund.get('replayVerified'):replay_refund(state,s,refund,b,db)
    audit(state,db,stage,wait=True)
    state.update(phase='full' if stage==1 else 'cleanup',status='PARTIALLY_REFUNDED' if stage==1 else 'PASS')
    if stage==2:state['endedUtc']=time.strftime('%FT%TZ',time.gmtime())
    save(state)


def cleanup(state,buyers,db,resume):
    require(state['phase']=='cleanup' and state['audits'].get('2',{}).get('ok'),'FULL_REFUND_REQUIRED_BEFORE_CLEANUP')
    with management('platform') as token:
        for s,b in zip(state['slots'],buyers):
            if 'removeGrant' not in s['writes']:
                row=T.request(b['token'],'mall4cloud_user/a/points/account')
                require(row['availablePoints']==row['ledgerBalance']==GRANT and row['reservedPoints']==0,'CANNOT_REMOVE_TEST_GRANT')
                s['removeGrantBody']=dict(userId=s['uid'],delta=-GRANT,reason='MORROW R8 synthetic grant cleanup after refund audit',expiresAt=None,version=row['version']);save(state)
            write(state,s,'removeGrant',token,'mall4cloud_user/p/points/adjustments',s['removeGrantBody'],resume)
            row=T.request(b['token'],'mall4cloud_user/a/points/account');require(row['availablePoints']==row['ledgerBalance']==row['reservedPoints']==0,'TEST_GRANT_CLEANUP_FAILED')
    with management('merchant') as token:
        for name,path in [('Coupon','mall4cloud_multishop/m/coupons?couponId='+state['coupon']),('Activity','mall4cloud_multishop/m/activities?activityId='+state['activity'])]:
            label='disable'+name
            if label not in state['writes']:
                row=T.request(token,path)
                require(row['name']=='MORROW-R8-MARKETING-'+name.upper(),'MARKETING_RESOURCE_SCOPE_CHANGED')
                state[label+'Body']=dict(version=row['version'],reason='MORROW R8 TEST completed');save(state)
            target=('mall4cloud_multishop/m/coupons/'+state['coupon'] if name=='Coupon' else 'mall4cloud_multishop/m/activities/'+state['activity'])+'/disable'
            result=write(state,state,label,token,target,state[label+'Body'],resume)
            require(result['status']=='DISABLED','MARKETING_RESOURCE_NOT_DISABLED')
    state.update(cleanup={'pointsGrantRemoved':COUNT*GRANT,'resourcesDisabled':2,'recordsRetained':True,'ok':True},phase='complete')
    save(state)
    audit(state,db,2,wait=True)


def load_runtime():
    global C,U,G,T
    require(__debug__ and sys.platform=='linux' and os.geteuid()==0,'LINUX_ROOT_TEST_ONLY')
    require(Path(__file__).resolve().parent==ROOT and Path.cwd()==Path('/opt/morrow/releases/59f2c8b-7326eefda193'),'WRONG_TEST_ENVIRONMENT')
    sys.path[:0]=[str(ROOT),'infra/linux']
    import cloud_r8_checkout as checkout,cloud_r8_candidate as candidate
    C=checkout;U=C.u;G=C.goods;T=C.t;candidate.mounted(True)
    require(G.BASE==BASE and G.N==U.N==200 and G.shop==9910000000001 and G.CANDIDATE==RELEASE,'WRONG_R8_FIXTURE')


def main():
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('action',choices=['configure','prepare','partial','full','cleanup','audit','status']);p.add_argument('--resume',action='store_true')
    a=p.parse_args();os.umask(0o077);load_runtime();state=None
    with G.locked() as db:
        if a.action in ('audit','status'):
            state=read()
            if a.action=='audit':audit(state,db,2 if state['phase'] in ('cleanup','complete') else 1 if state['phase']=='full' else 0)
            print(json.dumps(public(state)));return 0
        try:
            with U.sessions(COUNT,offset=OFFSET) as buyers:
                state=read() if JOURNAL.exists() else fresh(db,buyers) if a.action=='configure' else None
                require(state is not None,'CONFIGURE_FIRST')
                require(all(s['uid']==str(b['userId']) and s['address']==str(b['addrId']) for s,b in zip(state['slots'],buyers)),'BUYER_SCOPE_CHANGED')
                if a.action=='configure':configure(state,buyers,a.resume)
                elif a.action=='prepare':prepare(state,buyers,db,a.resume)
                elif a.action=='partial':refund_stage(state,buyers,db,1,a.resume)
                elif a.action=='full':refund_stage(state,buyers,db,2,a.resume)
                else:cleanup(state,buyers,db,a.resume)
        except BaseException as error:
            if state is not None:
                state['status']='HOLD';state['errors'].append(dict(action=a.action,code=safe_error(error)));save(state)
            print(json.dumps(dict(ok=False,action=a.action,reason=safe_error(error))));return 3
        finally:
            if state is not None:
                state['metricsAfter']=C.diag(db);state['delta']=C.difference(state['metricsBefore'],state['metricsAfter']);state['operations']=U.summary();save(state)
        require(not any(state['delta'].values()),'DATABASE_ERROR_HOLD')
        print(json.dumps(public(state)));return 0


if __name__=='__main__':raise SystemExit(main())
