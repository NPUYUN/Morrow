"""Serial, evidence-preserving TEST recovery of the failed R8 shipment-lead wave.

Never changes the original journal/result, never replays committed business writes,
and never turns the failed race into a pass. Financial recovery is a separate fact.
Requires root's matching quiescence evidence before issuing recovery mutations.
"""
from __future__ import annotations
import argparse
from collections import Counter,defaultdict
import copy
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import re
import sys
import time

_path=Path(__file__).with_name('run_r8_shipping_lead.py')
_spec=importlib.util.spec_from_file_location('_r8_shipping_recovery_helpers',_path)
L=importlib.util.module_from_spec(_spec);_spec.loader.exec_module(L)
S=L.S
ROOT=Path('/srv/morrow/runtime')
SOURCE=ROOT/'r8-shipping-lead.journal'
FIRST_FAILURE=ROOT/'result-r8-shipping-lead-first-failure.json'
AUTHORIZATION=ROOT/'r8-shipping-lead-quiescence.json'
JOURNAL_NAME='r8-shipping-lead-recovery.journal'
RESULT_NAME='result-r8-shipping-lead-recovery.json'
SCHEMA='morrow-r8-shipping-lead-recovery-v1'
EXPECTED={'shipment':{10,11,12,15,18},'cancel':{16,17,19},'untouched':{13,14}}
LIVE_WAIT_SECONDS=5.0
LIVE_POLL_SECONDS=.150
_BASE_SCOPE=L._BASE_SCOPE


def digest(value):return hashlib.sha256(value).hexdigest()


def require(value,code):S.require(value,code)


def scope(state):
    _BASE_SCOPE(state)
    require(state['raceOk'] is False and state.get('racePassed') is False,'FAILED_RACE_MUST_REMAIN_FAILED')
    require(state.get('sourceSchema')=='morrow-r8-shipping-lead-v1','WRONG_RECOVERY_SOURCE')
    for key in ['sourceJournalSHA256','sourceFailureSHA256']:
        require(re.fullmatch('[a-f0-9]{64}',state.get(key,'')),'INVALID_SOURCE_HASH')


def public(state):
    fields=['schema','release','status','phase','sourceJournalSHA256','sourceFailureSHA256',
        'startedUtc','endedUtc','classificationCounts','recoveryCancellationCount','initialReadOnlyChecks',
        'ledger','audit','shipmentAudit','paidFee','refundedFee','closed','financialReconciled',
        'recoveryDiagnosticsBefore','recoveryDiagnosticsAfter','recoveryDiagnosticsDelta','recoveryErrors','quiescenceWaits']
    value={key:state[key] for key in fields if key in state}
    if 'shipmentAudit' in value:
        audit=value['shipmentAudit']
        require(type(audit.get('rows')) is int and 0<=audit['rows']<=10
            and type(audit.get('expected')) is int and 0<=audit['expected']<=10
            and type(audit.get('exact')) is bool,'INVALID_SHIPMENT_AUDIT_AGGREGATE')
        value['shipmentAudit']=dict(rowCount=audit['rows'],expected=audit['expected'],exact=audit['exact'])
    value.update(mode='TEST',sourceCampaign='shipment-lead',originalRequestOutcome='20 client timeouts',
        racePassed=False,ok=False,financialReconciled=state.get('financialReconciled',False),
        scopeNotes=['Recovery of 10 original paid TEST orders; failed concurrency evidence is unchanged.',
            'Committed shipment/cancellation writes are read, not resent. Only two proven untouched originals may be cancelled serially.',
            'New return/review/inspection/TEST-refund writes retain their first request key and body. No direct ledger or inventory reset.'])
    require(not re.search(r'(?i)"(?:slots|rows|keys|token|accessToken|refreshToken|userId|phone|password|credentials|authorizationId|writes|body|orderId|attemptId|refundId|aftersaleId|businessKey)"\s*:|cloud-[a-f0-9]{32}',json.dumps(value)),
        'PRIVATE_RECOVERY_RESULT')
    return value


def source_unchanged(state):
    for path,key in [(SOURCE,'sourceJournalSHA256'),(FIRST_FAILURE,'sourceFailureSHA256')]:
        S.U.private(path);require(digest(path.read_bytes())==state[key],'ORIGINAL_FAILURE_EVIDENCE_CHANGED')


def save(state):
    scope(state)
    if state.get('pending'):
        signature=digest(json.dumps(state['pending'],sort_keys=True).encode())
        if signature!=state.get('pendingSignature'):
            state.update(pendingSignature=signature,pendingRecordedUnix=time.time())
    else:
        state.pop('pendingSignature',None);state.pop('pendingRecordedUnix',None)
    S.T.ecs.atomic_private(ROOT/JOURNAL_NAME,json.dumps(state))
    S.T.ecs.atomic_private(ROOT/RESULT_NAME,json.dumps(public(state)))


def read():
    S.U.private(ROOT/JOURNAL_NAME)
    state=json.loads((ROOT/JOURNAL_NAME).read_text());scope(state);source_unchanged(state);return state


def authorization(state,resuming=False):
    S.U.private(AUTHORIZATION)
    value=json.loads(AUTHORIZATION.read_text())
    require(value.get('originalJournalSHA256')==state['sourceJournalSHA256']
        and value.get('requestsQuiescent') is True
        and all(value.get(k)==0 for k in ['activeRelevantHandlers','activeGlobalTransactions','activeDatabaseTransactions']),
        'MATCHING_ROOT_QUIESCENCE_EVIDENCE_REQUIRED')
    require(-5<=time.time()-AUTHORIZATION.stat().st_mtime<=1800,'QUIESCENCE_EVIDENCE_STALE')
    if resuming and state.get('pending'):
        require(value.get('recoveryRequestsQuiescent') is True
            and AUTHORIZATION.stat().st_mtime>=state['pendingRecordedUnix'],
            'FRESH_RECOVERY_REQUEST_QUIESCENCE_REQUIRED')


def init():
    require(not (ROOT/JOURNAL_NAME).exists() and not (ROOT/RESULT_NAME).exists(),'RECOVERY_ALREADY_EXISTS')
    S.U.private(SOURCE);S.U.private(FIRST_FAILURE)
    raw=SOURCE.read_bytes();original=json.loads(raw)
    # Validate with the frozen original campaign schema before retargeting the clone.
    old_schema=S.SCHEMA;S.SCHEMA=original.get('schema');S.bind_common()
    try:L.scope(original)
    finally:S.SCHEMA=old_schema;S.bind_common()
    require(original.get('raceOk') is False and len(original.get('waves',[]))==1,'SOURCE_IS_NOT_FAILED_SINGLE_WAVE')
    require(original['waves'][0].get('requests')==20 and original['waves'][0].get('codes')=={'TimeoutError':20},'UNEXPECTED_SOURCE_OUTCOMES')
    require(not original.get('pending'),'UNRESOLVED_PREPARE_WRITE')
    failure=FIRST_FAILURE.read_bytes();require(json.loads(failure).get('ok') is False,'FIRST_FAILURE_MISSING')
    state=copy.deepcopy(original)
    state.update(schema=SCHEMA,sourceSchema=original['schema'],sourceJournalSHA256=digest(raw),sourceFailureSHA256=digest(failure),
        status='RECOVERY_PLANNED',phase='init',racePassed=False,financialReconciled=False,
        startedUtc=time.strftime('%FT%TZ',time.gmtime()),recoveryErrors=[],recoveryCancellationCount=0)
    state.pop('endedUtc',None);authorization(state);save(state);return state


def literal(value):return 'CONVERT(0x'+str(value).encode('utf8').hex()+' USING utf8mb4)'


def snapshot(state,db):
    users=','.join(S.decimal(s['uid']) for s in state['slots'])
    ids=','.join(S.decimal(s['order']) for s in state['slots'])
    shipping_keys=','.join(literal(s['shipKey']) for s in state['slots'])
    query=f"""START TRANSACTION READ ONLY;
SELECT 'ORDER',HEX(JSON_OBJECT('id',CAST(order_id AS CHAR),'uid',CAST(user_id AS CHAR),'shop',CAST(shop_id AS CHAR),'status',status,'version',version,'paid',is_payed,'total',total)) FROM mall4cloud_order.order WHERE user_id IN ({users}) OR order_id IN ({ids});
SELECT 'ITEM',HEX(JSON_OBJECT('order',CAST(order_id AS CHAR),'uid',CAST(user_id AS CHAR),'sku',CAST(sku_id AS CHAR),'count',count)) FROM mall4cloud_order.order_item WHERE user_id IN ({users}) OR order_id IN ({ids});
SELECT 'PAY',HEX(JSON_OBJECT('id',attempt_id,'uid',CAST(user_id AS CHAR),'group',payment_group_id,'status',status,'mode',mode,'channel',channel,'currency',currency,'fee',paid_fee)) FROM mall4cloud_payment.checkout_payment_attempt WHERE user_id IN ({users});
SELECT 'SHIP',HEX(JSON_OBJECT('order',CAST(order_id AS CHAR),'shop',CAST(shop_id AS CHAR),'mode',mode,'carrier',carrier_code,'tracking',tracking_number)) FROM mall4cloud_order.order_shipment WHERE order_id IN ({ids});
SELECT 'SHIP_OP',HEX(JSON_OBJECT('key',idempotency_key,'shop',CAST(shop_id AS CHAR),'actor',CAST(actor_user_id AS CHAR),'hash',request_hash,'status',status,'result',result_json)) FROM mall4cloud_order.order_shipping_idempotency WHERE shop_id={S.G.shop} AND idempotency_key IN ({shipping_keys});
SELECT 'CANCEL_OP',HEX(JSON_OBJECT('uid',CAST(user_id AS CHAR),'path',operation_path,'key',idempotency_key,'hash',request_digest,'status',status,'result',result_json)) FROM mall4cloud_order.checkout_order_operation WHERE user_id IN ({users}) AND operation_path LIKE '%/cancel-paid';
SELECT 'AFTER',HEX(JSON_OBJECT('id',CAST(aftersale_id AS CHAR),'order',CAST(order_id AS CHAR),'uid',CAST(user_id AS CHAR),'shop',CAST(shop_id AS CHAR),'type',type,'status',status,'goods',refund_goods_fee,'freight',refund_freight_fee,'refund',refund_id,'authorization',refund_authorization_id)) FROM mall4cloud_order.order_aftersale WHERE user_id IN ({users}) OR order_id IN ({ids});
SELECT 'REFUND',HEX(JSON_OBJECT('id',refund_id,'order',CAST(order_id AS CHAR),'uid',CAST(user_id AS CHAR),'attempt',attempt_id,'authorization',authorization_id,'status',status,'mode',mode,'channel',channel,'currency',currency,'fee',amount_fee)) FROM mall4cloud_payment.checkout_aftersale_refund WHERE user_id IN ({users}) OR order_id IN ({ids});
SELECT 'LIVE',HEX(JSON_OBJECT('globalTransactions',(SELECT COUNT(*) FROM mall4cloud_seata.global_table),'branchTransactions',(SELECT COUNT(*) FROM mall4cloud_seata.branch_table),'globalLocks',(SELECT COUNT(*) FROM mall4cloud_seata.lock_table),'databaseTransactions',(SELECT COUNT(*) FROM information_schema.innodb_trx WHERE trx_mysql_thread_id<>CONNECTION_ID()),'rowWaits',(SELECT COUNT FROM information_schema.innodb_metrics WHERE NAME='lock_row_lock_current_waits'),'cancelMutex',(SELECT COUNT(*) FROM performance_schema.metadata_locks WHERE OBJECT_TYPE='USER LEVEL LOCK' AND OBJECT_NAME LIKE 'morrow.cancel.user:%')));
COMMIT;"""
    result=defaultdict(list)
    for line in S.T.demo.sql(db,query).splitlines():
        label,body=line.split('\t',1);require(label in ['ORDER','ITEM','PAY','SHIP','SHIP_OP','CANCEL_OP','AFTER','REFUND','LIVE'],'INVALID_RECOVERY_SNAPSHOT')
        require(re.fullmatch('[0-9A-Fa-f]+',body) and len(body)%2==0,'INVALID_RECOVERY_HEX_JSON')
        try:value=json.loads(bytes.fromhex(body).decode('utf8'))
        except (ValueError,UnicodeDecodeError):raise RuntimeError('INVALID_RECOVERY_HEX_JSON') from None
        require(isinstance(value,dict),'INVALID_RECOVERY_HEX_JSON')
        result[label].append(value)
    require(len(result['LIVE'])==1,'MISSING_RECOVERY_LIVE_SNAPSHOT')
    return dict(result)


def one(rows,code):
    require(len(rows)==1,code);return rows[0]


def facts(state,data):
    """Prove all scoped identities/amounts and every observed original mutation."""
    byorder={s['order']:s for s in state['slots']};byuser={s['uid']:s for s in state['slots']}
    require(len(data.get('ORDER',[]))==len(data.get('ITEM',[]))==len(data.get('PAY',[]))==10,'SCOPED_ORDER_PAYMENT_CARDINALITY')
    for label in ['ORDER','ITEM','SHIP','AFTER','REFUND']:
        for row in data.get(label,[]):
            order=row.get('order',row.get('id'));require(order in byorder,'FOREIGN_RECOVERY_ORDER')
            if 'uid' in row:require(row['uid']==byorder[order]['uid'],'FOREIGN_RECOVERY_USER')
    for row in data.get('PAY',[]):require(row['uid'] in byuser,'FOREIGN_RECOVERY_PAYMENT')
    output=[]
    for slot in state['slots']:
        order=one([r for r in data['ORDER'] if r['id']==slot['order']],'ORDER_NOT_UNIQUE')
        item=one([r for r in data['ITEM'] if r['order']==slot['order']],'ORDER_ITEM_NOT_UNIQUE')
        paid=one([r for r in data['PAY'] if r['uid']==slot['uid']],'PAYMENT_NOT_UNIQUE')
        require(order['shop']==str(S.G.shop) and order['paid']==1 and order['total']==S.T.PRICE
            and item['sku']==slot['sku'] and item['count']==1,'RECOVERY_ORDER_FACT_MISMATCH')
        require(paid['id']==slot['attempt'] and paid['group']==slot['group'] and paid['status']=='SUCCEEDED'
            and paid['mode']=='TEST' and paid['channel']=='ALIPAY' and paid['currency']=='CNY' and paid['fee']==S.T.PRICE,'RECOVERY_PAYMENT_FACT_MISMATCH')
        shipments=[r for r in data.get('SHIP',[]) if r['order']==slot['order']]
        ship_ops=[r for r in data.get('SHIP_OP',[]) if r['key']==slot['shipKey']]
        cancel_ops=[r for r in data.get('CANCEL_OP',[]) if r['uid']==slot['uid']]
        afters=[r for r in data.get('AFTER',[]) if r['order']==slot['order']]
        refunds=[r for r in data.get('REFUND',[]) if r['order']==slot['order']]
        require(max(len(shipments),len(ship_ops),len(cancel_ops),len(afters),len(refunds))<=1,'DUPLICATE_RECOVERY_MUTATION')
        ship_body=slot['mixedWrites']['shipment']['body'];cancel=slot['writes']['cancel']
        if ship_ops:
            op=ship_ops[0];expected=digest((slot['order']+'\n'+ship_body['carrierCode']+'\n'+ship_body['trackingNumber']+'\n'+str(ship_body['version'])).encode())
            require(op['status']=='SUCCEEDED' and op['hash']==expected and op['shop']==str(S.G.shop)
                and re.fullmatch('[1-9][0-9]{0,18}',op['actor']),'SHIPPING_OPERATION_NOT_CONFIRMED')
            saved=json.loads(op['result']);require(str(saved['orderId'])==slot['order'] and str(saved['shopId'])==str(S.G.shop) and saved['status']==3,'SHIPPING_SAVED_RESULT_MISMATCH')
        if shipments:
            ship=shipments[0];require(ship['shop']==str(S.G.shop) and ship['mode']=='TEST'
                and ship['carrier']==ship_body['carrierCode'] and ship['tracking']==ship_body['trackingNumber'] and ship_ops,'ORIGINAL_SHIPMENT_MISMATCH')
        else:require(not ship_ops,'SHIPPING_OPERATION_WITHOUT_SHIPMENT')
        if cancel_ops:
            op=cancel_ops[0];body=cancel['body'];path='/'+cancel['path']
            expected=digest(('POST\n'+path+'\n'+str(body['version'])+'\n'+body['reason']).encode())
            require(op['key']==cancel['key'] and op['path']==path and op['hash']==expected and op['status']=='COMPLETED','CANCELLATION_OPERATION_NOT_CONFIRMED')
            require(afters and str(json.loads(op['result'])['aftersaleId'])==afters[0]['id'],'CANCEL_AFTERSALE_REFERENCE_MISMATCH')
        if afters:
            after=afters[0];require(after['shop']==str(S.G.shop) and after['goods']==S.T.PRICE and after['freight']==0,'AFTERSALE_AMOUNT_OR_SHOP_MISMATCH')
            if after['type']=='REFUND_ONLY':require(cancel_ops and not shipments,'UNPROVEN_CANCELLATION_AFTERSALE')
            else:
                saved_application=slot.get('shippingResponses',{}).get('returnApply',{})
                bound=slot.get('aftersale',str(saved_application.get('aftersaleId','')))
                require(after['type']=='RETURN_REFUND' and shipments and bound==after['id']
                    and 'returnApply' in slot['mixedWrites'],'UNPROVEN_RECOVERY_RETURN')
        if refunds:
            refund=refunds[0];require(afters and refund['authorization']==afters[0]['authorization']
                and refund['attempt']==slot['attempt'] and refund['mode']=='TEST' and refund['channel']=='ALIPAY'
                and refund['currency']=='CNY' and refund['fee']==S.T.PRICE,'UNPROVEN_RECOVERY_REFUND')
            require(afters[0]['refund'] in [None,refund['id']],'REFUND_REFERENCE_MISMATCH')
        output.append(dict(slot=slot,order=order,shipments=shipments,afters=afters,cancel_ops=cancel_ops,refunds=refunds))
    return output


def live_clear(data):
    row=one(data['LIVE'],'LIVE_SNAPSHOT_CARDINALITY')
    require(all(row.get(k)==0 for k in ['globalTransactions','branchTransactions','globalLocks','databaseTransactions','rowWaits','cancelMutex']),
        'GLOBAL_DATABASE_OR_MUTEX_WORK_STILL_ACTIVE')


def clear_snapshot(state,db,gate):
    """Re-read all facts until six strict counters are zero, or hold within 5 s.

    A transient information_schema observation never authorizes a write. Each
    retry queries the entire read-only snapshot and revalidates original keys,
    ownership and financial facts; no earlier transaction view is reused.
    """
    start=time.monotonic();deadline=start+LIVE_WAIT_SECONDS
    record=dict(gate=gate,attempts=0,limitMs=5000,pollMs=150,status='WAITING')
    state.setdefault('quiescenceWaits',[]).append(record)
    def timed_out():
        record.update(status='TIMED_OUT',elapsedMs=round((time.monotonic()-start)*1000,2))
        save(state);raise RuntimeError('RECOVERY_LIVE_NOT_CLEAR_WITHIN_5_SECONDS')
    while True:
        if record['attempts'] and time.monotonic()>=deadline:timed_out()
        data=snapshot(state,db)
        observed=facts(state,data)
        record['attempts']+=1;record['lastLive']=dict(one(data['LIVE'],'LIVE_SNAPSHOT_CARDINALITY'))
        try:live_clear(data)
        except RuntimeError as error:
            if str(error)!='GLOBAL_DATABASE_OR_MUTEX_WORK_STILL_ACTIVE':raise
            if 'firstBusy' not in record:
                record['firstBusy']=dict(record['lastLive']);save(state)
            remaining=deadline-time.monotonic()
            if remaining<=0:timed_out()
            time.sleep(min(LIVE_POLL_SECONDS,remaining));continue
        if time.monotonic()>deadline:timed_out()
        record.update(status='CLEAR',elapsedMs=round((time.monotonic()-start)*1000,2))
        save(state);return data,observed


def inspect(state,db):
    source_unchanged(state);authorization(state)
    data,observed=clear_snapshot(state,db,'inspect')
    counts=Counter()
    for item in observed:
        slot=item['slot'];index=slot['index']
        origin=next(name for name,indices in EXPECTED.items() if index in indices)
        if not state.get('classificationComplete'):
            if origin=='shipment':require(item['shipments'] and not item['afters'] and not item['cancel_ops'] and item['order']['status']==3,'INITIAL_SHIPMENT_CLASSIFICATION_CHANGED')
            elif origin=='cancel':require(not item['shipments'] and item['afters'] and item['cancel_ops'] and item['afters'][0]['status'] in ['REFUNDING','COMPLETED'],'INITIAL_CANCEL_CLASSIFICATION_CHANGED')
            else:require(not any(item[k] for k in ['shipments','afters','cancel_ops','refunds']) and item['order']['status']==2
                and item['order']['version']==slot['writes']['cancel']['body']['version'],'ORIGINAL_UNTOUCHED_CLASSIFICATION_CHANGED')
            slot['recoveryOrigin']=origin;slot['winner']='shipment' if origin=='shipment' else 'cancel'
        else:require(slot['recoveryOrigin']==origin,'RECOVERY_ORIGIN_CHANGED')
        if item['afters']:
            after=item['afters'][0];require(slot.get('aftersale',after['id'])==after['id'],'RECOVERY_AFTERSALE_CHANGED')
            slot['aftersale']=after['id']
            if after.get('refund'):
                require(slot.get('refund',after['refund'])==after['refund'],'RECOVERY_REFUND_CHANGED');slot['refund']=after['refund']
        counts[origin]+=1
    require(dict(counts)=={'shipment':5,'cancel':3,'untouched':2},'RECOVERY_CLASSIFICATION_COUNTS_CHANGED')
    state.update(classificationComplete=True,classificationCounts=dict(counts),initialReadOnlyChecks=True)
    if 'recoveryDiagnosticsBefore' not in state:state['recoveryDiagnosticsBefore']=S.C.diag(db)
    save(state);return observed


def cancel_original_untouched(state,buyers,db,resume):
    for buyer,slot in zip(buyers,state['slots']):
        if slot['recoveryOrigin']!='untouched':continue
        # GET may briefly appear in INNODB_TRX; the subsequent strict gate takes
        # fresh snapshots after that request and checks all original facts again.
        detail=S.actor(buyer,slot,state).detail(slot)
        authorization(state,resuming=resume)
        data,observed=clear_snapshot(state,db,'before_original_cancel')
        row=next(x for x in observed if x['slot'] is slot)
        if row['cancel_ops'] and row['afters']:
            slot['aftersale']=row['afters'][0]['id'];slot['recoveryCancellationConfirmed']=True
            if state.get('pending')=={'n':slot['n'],'step':'recoverOriginalCancel'}:state.pop('pending',None)
            save(state);continue
        require(not row['shipments'] and not row['afters'] and not row['cancel_ops'] and not row['refunds']
            and row['order']['status']==2 and row['order']['version']==slot['writes']['cancel']['body']['version'],'ORIGINAL_CANCEL_NOT_PROVEN_UNTOUCHED')
        require(detail['status']==2 and detail['version']==row['order']['version'],'ORIGINAL_CANCEL_DETAIL_NOT_UNTOUCHED')
        require(not slot.get('recoveryCancellationSent'),'UNKNOWN_RECOVERY_CANCEL_MUST_BE_READ_OR_REATTESTED')
        op=slot['writes']['cancel'];S.pending(state,slot,'recoverOriginalCancel',resume)
        slot['recoveryCancellationSent']=True;save(state)
        reply=S.T.request(buyer['token'],op['path'],op['body'],op['key'])
        S.actor(buyer,slot,state).check_reply(slot,'cancel',reply)
        state.pop('pending',None);slot['recoveryCancellationConfirmed']=True
        state['recoveryCancellationCount']+=1;save(state)
    # Re-read committed state. Never poll/replay cancellation itself for a refund ID.
    inspect(state,db)


def refund(state,buyers,resume):
    for buyer,slot in zip(buyers,state['slots']):
        api=S.actor(buyer,slot,state)
        if not slot.get('refund'):
            row=S.T.poll(lambda:S.T.request(buyer['token'],S.T.ORDER+'a/aftersales/'+slot['aftersale']),lambda r:bool(r.get('refundId')),'RECOVERY_REFUND_REFERENCE_PENDING')
            require(str(row['orderId'])==slot['order'] and str(row['shopId'])==str(S.G.shop)
                and row['refundGoodsFee']==S.T.PRICE and row['refundFreightFee']==0,'RECOVERY_REFUND_REFERENCE_MISMATCH')
            slot['refund']=S.T.ident(row['refundId']);save(state)
        if not slot.get('refunded'):
            path=S.T.PAY+'test-refunds/'+slot['refund'];row=S.T.request(buyer['token'],path);api.check_control(slot,'refund',row)
            if row['status']=='SUCCEEDED':
                slot['refundSuccessObservedWithoutResend']=True
            else:
                require(row['status'] in ['PENDING','PROCESSING'],'RECOVERY_REFUND_STATUS_UNEXPECTED')
                op=slot['writes'].setdefault('refund',dict(path=path,key=slot['keys']['refund'],body=dict(outcome='SUCCEEDED',version=row['version'])))
                S.pending(state,slot,'refund',resume)
                reply=S.T.request(buyer['token'],op['path'],op['body'],op['key']);api.check_reply(slot,'refund',reply)
            slot['refunded']=True;state.pop('pending',None);save(state)
        if not slot.get('result'):slot['result']=api.reconcile(slot,'refund');save(state)


def recover(state,db,resume,prefix):
    authorization(state,resuming=resume);inspect(state,db)
    require(not state.get('pending') or resume,'EXPLICIT_RECOVERY_RESUME_REQUIRED')
    state.update(status='RECOVERING',phase='recover');save(state)
    with S.U.sessions(10,offset=10) as buyers:
        for buyer,slot in zip(buyers,state['slots']):
            require(str(buyer['userId'])==slot['uid'] and str(buyer['addrId'])==slot['address'],'RECOVERY_BUYER_SCOPE_CHANGED')
            S.actor(buyer,slot,state).detail(slot)
        cancel_original_untouched(state,buyers,db,resume)
        with S.M.merchant(prefix) as token:S.prepare_returns(state,buyers,token,resume)
        refund(state,buyers,resume)
    for _ in range(60):
        state['ledger']=S.C.ledger(db,state['slots'])
        if state['ledger']['settled'] and state['ledger']['rewardsReversed']:break
        time.sleep(1)
    S.audit(state,db)
    state['closed']=sum(s.get('result',{}).get('closed') is True for s in state['slots'])
    state['paidFee']=sum(s.get('result',{}).get('paidFee',0) for s in state['slots'])
    state['refundedFee']=sum(s.get('result',{}).get('refundedFee',0) for s in state['slots'])
    state['recoveryDiagnosticsAfter']=S.C.diag(db)
    state['recoveryDiagnosticsDelta']=S.C.difference(state['recoveryDiagnosticsBefore'],state['recoveryDiagnosticsAfter'])
    state['financialReconciled']=bool(state['closed']==10 and state['ledger']['settled'] and state['ledger']['rewardsReversed']
        and state['audit']['stock']==[10,40,0,40] and state['shipmentAudit']==dict(rows=5,expected=5,exact=True))
    state.update(status='RECOVERED' if state['financialReconciled'] else 'HOLD',endedUtc=time.strftime('%FT%TZ',time.gmtime()))
    source_unchanged(state);save(state);require(state['financialReconciled'],'RECOVERY_FINANCIAL_RECONCILIATION_INCOMPLETE')


def load_runtime():
    L.configure();S.load_runtime()
    S.SCHEMA=SCHEMA;S.JOURNAL_NAME=JOURNAL_NAME;S.RESULT_NAME=RESULT_NAME
    S.scope=scope;S.public=public;S.save=save;S.bind_common()
    S.M.save=save;S.M.pending=S.pending


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('action',choices=['init','inspect','recover','status'])
    parser.add_argument('--resume',action='store_true')
    parser.add_argument('--merchant-prefix',choices=['DEMO_SHOP','SHOP_MANAGER'],default='SHOP_MANAGER')
    args=parser.parse_args();os.umask(0o077);load_runtime()
    require(not args.resume or args.action=='recover','RESUME_ONLY_RECOVER')
    state=None
    with S.G.locked() as db:
        try:
            state=init() if args.action=='init' else read()
            if args.action=='inspect':inspect(state,db)
            elif args.action=='recover':recover(state,db,args.resume,args.merchant_prefix)
        except BaseException as error:
            if state is not None:
                state['status']='HOLD';state.setdefault('recoveryErrors',[]).append(dict(phase=args.action,code=S.safe_error(error)));save(state)
            print(json.dumps(dict(ok=False,phase=args.action,code=S.safe_error(error))));return 3
        print(json.dumps(public(state)))
    return 0


if __name__=='__main__':raise SystemExit(main())
