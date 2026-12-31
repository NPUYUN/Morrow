"""Independent R8 shipment-lead campaign; original simultaneous campaign is frozen.

Uses users 10..19 and separate evidence. Both operations share the same barrier;
only cancellation waits a fixed 20 ms before its actual request interval starts.
All subsequent return/refund operations reuse the original scoped driver.
"""
from __future__ import annotations
import argparse
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
import importlib.util
import json
from pathlib import Path
import sys
import threading
import time

# A fresh helper module prevents configuring this campaign from changing another
# imported campaign in offline tests. The original source file is never edited.
_path=Path(__file__).with_name('run_r8_shipping.py')
_spec=importlib.util.spec_from_file_location('_r8_shipping_lead_core',_path)
S=importlib.util.module_from_spec(_spec);_spec.loader.exec_module(S)
OFFSET,COUNT=10,10
CAMPAIGN='shipment-lead'
CANCEL_DELAY_SECONDS=.020
SCHEMA='morrow-r8-shipping-lead-v1'
JOURNAL_NAME='r8-shipping-lead.journal'
RESULT_NAME='result-r8-shipping-lead.json'
_BASE_PUBLIC=S.public
_BASE_SCOPE=S.scope
_BASE_TRACKING=S.tracking
_BASE_SETTLE=S.settle


def scope(state):
    _BASE_SCOPE(state)
    S.require(state.get('campaign')==CAMPAIGN and state.get('controlledCancelDelayMs')==20,
        'WRONG_SHIPMENT_LEAD_CAMPAIGN')


def public(state):
    value=_BASE_PUBLIC(state)
    value.update(campaign=CAMPAIGN,controlledDelayMs={'cancel':20,'shipment':0},
        requestIntervalDefinition='actual request start is sampled after the controlled delay',
        shipmentWinnerObserved=state.get('shipmentWinnerObserved',False),
        coverageStatus=state.get('coverageStatus','NOT_RUN'))
    value['ok']=value['ok'] and state.get('coverageStatus')=='COVERED'
    return value


def tracking(pattern,index,returning=False):
    S.require(0<=index<COUNT,'OUTSIDE_LEAD_TRACKING_SCOPE')
    return _BASE_TRACKING(pattern,OFFSET+index,returning)


def fresh(db,buyers):
    S.require(len(buyers)==COUNT,'WRONG_LEAD_BUYER_COUNT')
    slots=[]
    for i,buyer in enumerate(buyers):
        slot=S.C.slot(buyer,OFFSET+i)
        slot.update(address=S.decimal(buyer['addrId']),applyKey=S.C.key(),reviewKey=S.C.key(),
            shipKey=S.C.key(),returnKey=S.C.key(),inspectKey=S.C.key(),mixedWrites={})
        slots.append(slot)
    users=','.join(S.decimal(s['uid']) for s in slots)
    skus=','.join(S.decimal(s['sku']) for s in slots)
    raw=S.T.demo.sql(db,f"""START TRANSACTION READ ONLY;
SELECT COUNT(*) FROM mall4cloud_order.order WHERE user_id IN ({users});
SELECT COUNT(*) FROM mall4cloud_order.order_item WHERE sku_id IN ({skus});
SELECT COUNT(*) FROM mall4cloud_product.sku k JOIN mall4cloud_product.spu p ON p.spu_id=k.spu_id
JOIN mall4cloud_product.sku_stock x ON x.sku_id=k.sku_id
WHERE k.sku_id IN ({skus}) AND p.shop_id={S.G.shop} AND p.review_reason='MORROW-R8-TEST'
AND k.status=1 AND p.status=1 AND x.stock=4 AND x.actual_stock=4 AND x.lock_stock=0;
COMMIT;""")
    S.require([int(x) for x in raw.splitlines()]==[0,0,COUNT],'SHIPPING_LEAD_FIXTURES_NOT_FRESH')
    carrier,pattern=S.test_carrier(db)
    state=dict(schema=SCHEMA,release=S.RELEASE,offset=OFFSET,n=COUNT,slots=slots,
        campaign=CAMPAIGN,controlledCancelDelayMs=20,coverageStatus='NOT_RUN',shipmentWinnerObserved=False,
        status='PREPARING',phase='prepare',startedUtc=time.strftime('%FT%TZ',time.gmtime()),
        metricsBefore=S.C.diag(db),waves=[],errors=[],settled=False,carrierCode=carrier,trackingPattern=pattern)
    S.save(state);return state


def timing(replies):
    # Tuple: slot-index, operation, barrier-release, request-start, request-end, code, response.
    S.require(len(replies)==2*COUNT,'WRONG_LEAD_TIMING_COUNT')
    for _,name,released,start,end,_,_ in replies:
        S.require(released<=start<=end,'INVALID_LEAD_TIMING_ORDER')
        if name=='cancel':S.require(start-released>=CANCEL_DELAY_SECONDS*.95,'CANCEL_DELAY_NOT_OBSERVED')
    first=min(r[3] for r in replies)
    delays={name:[round((r[3]-r[2])*1000,3) for r in replies if r[1]==name] for name in ['cancel','shipment']}
    return dict(
        pending=False,ms=[round((r[4]-r[3])*1000,2) for r in replies],
        codes=dict(Counter(r[5] for r in replies)),
        controlledDelayMs={'cancel':20,'shipment':0},observedPreRequestDelayMs=delays,
        requestStartOffsetMs=[round((r[3]-first)*1000,3) for r in replies],
        startSpreadMs=round((max(r[3] for r in replies)-first)*1000,3),
        requestIntervalsExcludeControlledDelay=True,
        overlap=sum(max(replies[2*i][3],replies[2*i+1][3])<min(replies[2*i][4],replies[2*i+1][4]) for i in range(COUNT)),
        peakOrders=max(len({r[0] for r in replies if r[3]<=now<r[4]}) for _,_,_,now,_,_,_ in replies))


def race(state,buyers,db,merchant_token):
    S.require(state['status']=='READY' and not state.get('pending') and not state['waves'],
        'RACE_ALREADY_RUN_OR_NOT_READY')
    scope(state)
    jobs=[(i,name) for i in range(COUNT) for name in ['cancel','shipment']]
    gate=threading.Barrier(len(jobs),timeout=20)
    state.update(status='RACING',phase='race')
    state['waves'].append(dict(step='shipment_lead_vs_paid_cancellation',campaign=CAMPAIGN,
        controlledDelayMs={'cancel':20,'shipment':0},requests=2*COUNT,pending=True))
    S.save(state)
    def send(job):
        i,name=job;slot=state['slots'][i]
        op=slot['writes']['cancel'] if name=='cancel' else slot['mixedWrites']['shipment']
        token=buyers[i]['token'] if name=='cancel' else merchant_token
        gate.wait();released=time.monotonic()
        if name=='cancel':time.sleep(CANCEL_DELAY_SECONDS)
        start=time.monotonic() # Intentional delay is never included in the request interval.
        try:
            reply=S.T.request(token,op['path'],op['body'],op['key'])
            return i,name,released,start,time.monotonic(),'ok',reply
        except Exception as error:
            return i,name,released,start,time.monotonic(),S.safe_error(error),None
    with ThreadPoolExecutor(max_workers=len(jobs)) as pool:replies=list(pool.map(send,jobs))
    wave=state['waves'][-1];wave.update(timing(replies))
    valid=True;winners=Counter()
    for i,slot in enumerate(state['slots']):
        pair=[r for r in replies if r[0]==i]
        slot['mixedReplies']={name:dict(code=code,reply=reply) for _,name,_,_,_,code,reply in pair}
        good=[r for r in pair if r[5]=='ok']
        valid &= len(good)==1 and all(r[5]=='ok' or S.rejection(r[5]) for r in pair)
        if len(good)==1:
            _,name,_,_,_,_,row=good[0]
            S.require(str(row['orderId'])==slot['order'],'WRONG_RACE_ORDER')
            slot['winner']=name;winners[name]+=1
            if name=='cancel':S.actor(buyers[i],slot,state).check_reply(slot,'cancel',row)
            else:S.require(str(row['shopId'])==str(S.G.shop) and row['status']==3,'WRONG_SHIPMENT_RESULT')
    wave['winners']=dict(winners)
    state['metricsAfter']=S.C.diag(db);state['delta']=S.C.difference(state['metricsBefore'],state['metricsAfter'])
    state['raceOk']=bool(valid and wave['overlap']==wave['peakOrders']==COUNT and not any(state['delta'].values()))
    state['shipmentWinnerObserved']=winners['shipment']>0
    state['coverageStatus']='COVERED' if state['raceOk'] and state['shipmentWinnerObserved'] else 'NOT_COVERED'
    # A valid all-cancel race may still be safely refunded; it never passes shipment coverage.
    state.update(status='RACED' if state['raceOk'] else 'HOLD');S.save(state)


def settle(state,buyers,db,resume,prefix):
    _BASE_SETTLE(state,buyers,db,resume,prefix)
    if state.get('coverageStatus')!='COVERED':state['status']='PARTIAL'
    S.save(state)


def configure():
    S.OFFSET=OFFSET;S.COUNT=COUNT;S.SCHEMA=SCHEMA
    S.JOURNAL_NAME=JOURNAL_NAME;S.RESULT_NAME=RESULT_NAME
    S.scope=scope;S.public=public;S.fresh=fresh;S.race=race;S.settle=settle;S.tracking=tracking


def main(argv=None):
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('action',choices=['prepare','race','audit','settle','status'])
    parser.add_argument('--campaign',choices=[CAMPAIGN],default=CAMPAIGN)
    parser.add_argument('--resume',action='store_true')
    parser.add_argument('--merchant-prefix',choices=['DEMO_SHOP','SHOP_MANAGER'],default='SHOP_MANAGER')
    args=parser.parse_args(argv);configure()
    original=sys.argv
    sys.argv=[__file__,args.action,'--merchant-prefix',args.merchant_prefix]+(['--resume'] if args.resume else [])
    try:return S.main()
    finally:sys.argv=original


if __name__=='__main__':raise SystemExit(main())
