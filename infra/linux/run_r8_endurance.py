"""Bounded R8 TEST write endurance. No seeding, permission/config change or live channels.

The pilot owns offset 49; endurance owns offsets 50..69. Each client has a unique
SKU and starts at most one order per 20 seconds. A cycle must fully reconcile
before that client starts another. Unknown writes stop admission and retain the
original key/body in a private per-cycle journal. Recovery is an explicit command
that only completes existing cycles, never starts new business intents.
"""
from __future__ import annotations

import argparse
from collections import Counter, defaultdict
from concurrent.futures import ThreadPoolExecutor
import json
import math
import os
from pathlib import Path
import re
import statistics
import sys
import threading
import time

ROOT = Path('/srv/morrow/runtime')
BASE = 9909128000000
RELEASE = '0ea0029-r8-fe25505a41'
SCHEMA = 'morrow-r8-write-endurance-v1'
PERIOD = 20
STEPS = ('quote', 'submit', 'group', 'attempt', 'paymentReady', 'payment',
         'paidCheck', 'cancel', 'refundReady', 'refund', 'closed', 'cycleAudit')
FORBIDDEN = r'(?i)"(?:slots|rows|keys|key|token|accessToken|refreshToken|uid|userId|phone|password|credentials|authorizationId|digest|writes|body|addrId|orderId|paymentGroupId|attemptId|refundId|aftersaleId|businessKey|principal)"\s*:|cloud-[a-f0-9]{32}|-----BEGIN [A-Z ]*PRIVATE KEY'
C = U = G = T = None
LOCK = threading.RLock()


def require(value, code):
    if not value:
        raise RuntimeError(code)


def decimal(value):
    require(re.fullmatch('[1-9][0-9]{0,18}', str(value)), 'DECIMAL_ID_REQUIRED')
    return str(value)


def opaque(value):
    require(re.fullmatch('[a-zA-Z0-9_-]{1,128}', str(value)), 'OPAQUE_ID_REQUIRED')
    return str(value)


def safe_error(error):
    message = str(error)
    if (isinstance(error, RuntimeError) or T is not None and isinstance(error, T.Failure)) and re.fullmatch('[A-Za-z0-9_]{1,140}', message):
        return message
    return type(error).__name__


def configuration(mode, clients=20, seconds=600):
    require(mode in ('pilot', 'endurance'), 'INVALID_MODE')
    if mode == 'pilot':
        require(clients == 1 and seconds == 0, 'PILOT_MUST_BE_ONE_CYCLE')
        return dict(mode=mode, offset=49, clients=1, seconds=0, maxCyclesPerClient=1, periodSeconds=PERIOD)
    require(type(clients) is int and clients in (5, 10, 20) and type(seconds) is int and seconds in (600, 1200), 'BOUNDED_ENDURANCE_ONLY')
    return dict(mode=mode, offset=50, clients=clients, seconds=seconds, maxCyclesPerClient=seconds//PERIOD, periodSeconds=PERIOD)


def filename(mode, index, cycle):
    require(mode in ('pilot', 'endurance') and type(index) is type(cycle) is int
            and (index == 49 if mode == 'pilot' else 50 <= index < 70)
            and 1 <= cycle <= (1 if mode == 'pilot' else 60), 'INVALID_CYCLE_FILE')
    return f'r8-endurance-{mode}-{index:03d}-{cycle:03d}.journal'


def paths(mode):
    require(mode in ('pilot', 'endurance'), 'INVALID_MODE')
    return ROOT/f'r8-endurance-{mode}.private.json', ROOT/f'result-r8-endurance-{mode}.json'


def summaries(observations):
    groups = defaultdict(list)
    for value in observations:
        groups[value['step']].append(value)
    result = {}
    for name, values in groups.items():
        durations = sorted(x['ms'] for x in values)
        result[name] = dict(attempted=len(values), passed=sum(x['code'] == 'OK' for x in values),
                            codes=dict(Counter(x['code'] for x in values)), p50Ms=durations[math.ceil(.5*len(values))-1],
                            p95Ms=durations[math.ceil(.95*len(values))-1], p99Ms=durations[math.ceil(.99*len(values))-1], maxMs=durations[-1])
    return result


def public(state):
    samples = state.get('resources', [])
    value = dict(schema=SCHEMA, release=RELEASE, mode='TEST', test=state['config'], status=state['status'],
                 startedUtc=state['startedUtc'], endedUtc=state.get('endedUtc'), elapsedSeconds=state.get('elapsedSeconds'),
                 startedCycles=len(state['cycles']), completedCycles=sum(x['status'] == 'CLOSED' for x in state['cycles']),
                 openCycles=sum(x['status'] != 'CLOSED' for x in state['cycles']), errors=state['errors'],
                 admissionStop=state.get('admissionStop'), durationReached=state.get('durationReached', False),
                 operations=summaries(state.get('observations', [])), metricsBefore=state['metricsBefore'],
                 metricsAfter=state.get('metricsAfter'), delta=state.get('delta'), ledger=state.get('ledger'),
                 resources=dict(samples=len(samples), cpuAvg=round(statistics.mean(x['cpu'] for x in samples), 2) if samples else None,
                                cpuMax=max((x['cpu'] for x in samples), default=None), minAvailableMiB=min((x['memoryMiB'] for x in samples), default=None)),
                 notes=['Each client completes its own order and refund before its next cycle; no same-SKU competition.',
                        'The client and services share one TEST VM; measurements include driver work and loopback traffic.',
                        'Only existing original keys may be replayed by explicit recover; first errors remain failures.'])
    value['ok'] = state['status'] == 'PASS' and not state['errors'] and bool(state.get('ledger', {}).get('ok'))
    require(not re.search(FORBIDDEN, json.dumps(value, allow_nan=False)), 'PRIVATE_PUBLIC_RESULT')
    return value


def state_scope(state):
    require(state['schema'] == SCHEMA and state['release'] == RELEASE, 'WRONG_JOURNAL')
    cfg = state['config']
    require(cfg == configuration(cfg['mode'], cfg['clients'], cfg['seconds']), 'CONFIGURATION_CHANGED')
    require(len(state['clients']) == cfg['clients'], 'CLIENT_COUNT_CHANGED')
    for i, row in enumerate(state['clients']):
        require(row['index'] == cfg['offset']+i and row['sku'] == str(BASE+501+row['index']), 'CLIENT_SCOPE_CHANGED')
        decimal(row['uid']);decimal(row['address'])
    require(len({c['uid'] for c in state['clients']}) == cfg['clients'], 'DUPLICATE_CLIENT')
    require(len({x['file'] for x in state['cycles']}) == len(state['cycles']), 'DUPLICATE_CYCLE')
    for meta in state['cycles']:
        require(meta['file'] == filename(cfg['mode'], meta['index'], meta['cycle']) and
                cfg['offset'] <= meta['index'] < cfg['offset']+cfg['clients'] and
                meta['cycle'] <= cfg['maxCyclesPerClient'] and meta['status'] in ('OPEN', 'HOLD', 'CLOSED'), 'CYCLE_SCOPE_CHANGED')


def save(state):
    with LOCK:
        state_scope(state)
        journal, result = paths(state['config']['mode'])
        T.ecs.atomic_private(journal, json.dumps(state, allow_nan=False))
        T.ecs.atomic_private(result, json.dumps(public(state), allow_nan=False))


def save_slot(state, slot):
    require(slot['file'] == filename(state['config']['mode'], slot['index'], slot['cycle']), 'SLOT_FILE_CHANGED')
    require(slot['sku'] == str(BASE+501+slot['index']), 'SLOT_SKU_CHANGED')
    require(all(re.fullmatch('cloud-[a-f0-9]{32}', key) for key in slot['keys'].values()), 'INVALID_KEY')
    for name, op in slot['writes'].items():
        require(op['key'] == slot['keys'][name] and op['state'] in ('PENDING', 'ACCEPTED'), 'INTENT_KEY_CHANGED')
    T.ecs.atomic_private(ROOT/slot['file'], json.dumps(slot, allow_nan=False))


def read_state(mode):
    path, _ = paths(mode);U.private(path)
    state = json.loads(path.read_text());state_scope(state)
    return state


def read_slot(state, meta):
    path = ROOT/meta['file'];U.private(path)
    slot = json.loads(path.read_text())
    client = next(c for c in state['clients'] if c['index'] == meta['index'])
    require(all(slot[k] == client[k] for k in ('uid', 'sku', 'index', 'address')) and
            slot['file'] == meta['file'] and slot['cycle'] == meta['cycle'], 'CYCLE_MAPPING_CHANGED')
    return slot


def observe(state, slot, step, invoke):
    started = time.monotonic();code = 'OK'
    try:
        return invoke()
    except Exception as error:
        code = safe_error(error);raise
    finally:
        sample = dict(step=step, ms=round((time.monotonic()-started)*1000, 2), code=code)
        slot.setdefault('observations', []).append(sample);save_slot(state, slot)
        with LOCK:state['observations'].append(sample)


def intent(state, slot, step, path, body):
    previous = slot['writes'].get(step)
    if previous:
        require(previous['path'] == path and previous['body'] == body and previous['key'] == slot['keys'][step], 'IMMUTABLE_INTENT_CHANGED')
        return previous
    operation = dict(path=path, body=body, key=slot['keys'][step], state='PENDING')
    slot['writes'][step] = operation;save_slot(state, slot)
    return operation


def post(state, slot, buyer, step, path, body, validate, resume=False):
    existed = step in slot['writes']
    operation = intent(state, slot, step, path, body)
    if operation['state'] == 'ACCEPTED':
        validate(operation['reply']);return operation['reply']
    require(not existed or resume, 'PENDING_WRITE_REQUIRES_EXPLICIT_RECOVERY')
    # Quote creation is not an idempotent write contract. An unknown response
    # cannot be recovered by creating another quote and pretending it is the first.
    require(not (existed and step == 'quote'), 'UNKNOWN_QUOTE_REQUIRES_READONLY_AUDIT')
    reply = T.request(buyer['token'], operation['path'], operation['body'], operation['key'])
    validate(reply)
    operation.update(state='ACCEPTED', reply=reply);save_slot(state, slot)
    return reply


def actor(buyer, slot):
    return T.Batch({'MORROW_DEMO_SKU_ID': slot['sku']}, buyer['token'], dict(slots=[slot]), lambda:None)


def quote_check(row, slot):
    require(isinstance(row.get('shops'), list) and len(row['shops']) == 1, 'WRONG_QUOTE_SHAPES')
    shop, = row['shops'];line, = shop['items']
    require(str(shop['shopId']) == str(G.shop) and str(line['skuId']) == slot['sku'] and line['count'] == 1
            and line['availableStock'] == 4 and line['unitPriceFee'] == line['itemTotalFee'] == row['goodsFee'] == row['payableFee'] == T.PRICE
            and row['pointsFee'] == row['discountFee'] == row['freightFee'] == 0, 'ENDURANCE_PRICE_OR_STOCK_CHANGED')


def refund_reference(db, slot):
    query = f"SELECT aftersale_id,COALESCE(refund_id,''),refund_goods_fee,refund_freight_fee,shop_id FROM mall4cloud_order.order_aftersale WHERE order_id={decimal(slot['order'])} AND user_id={decimal(slot['uid'])};"
    raw = T.demo.sql(db, query)
    if not raw:return None
    rows = [r.split('\t') for r in raw.splitlines()]
    require(len(rows) == 1 and len(rows[0]) == 5, 'DUPLICATE_OR_MALFORMED_AFTERSALE')
    aftersale, refund, fee, freight, shop = rows[0]
    require(int(fee) == T.PRICE and int(freight) == 0 and int(shop) == G.shop, 'REFUND_REFERENCE_SCOPE_CHANGED')
    decimal(aftersale)
    if refund:
        opaque(refund);require(slot.get('refund', refund) == refund, 'REFUND_REFERENCE_CHANGED')
        slot['aftersale'] = aftersale;return refund
    return None


def numbers(raw):
    return [[int(n) if n != 'NULL' else 0 for n in row.split()] for row in raw.splitlines()]


def cycle_audit(db, slot):
    order, uid, sku = map(decimal, (slot['order'], slot['uid'], slot['sku']))
    refund, group, attempt = map(opaque, (slot['refund'], slot['group'], slot['attempt']))
    raw = T.demo.sql(db, f"""START TRANSACTION READ ONLY;
SELECT COUNT(*),SUM(status=6 AND is_payed=1 AND total={T.PRICE}) FROM mall4cloud_order.\x60order\x60 WHERE order_id={order} AND user_id={uid};
SELECT COUNT(*),SUM(status='SUCCEEDED' AND mode='TEST' AND paid_fee={T.PRICE}) FROM mall4cloud_payment.checkout_payment_attempt WHERE attempt_id='{attempt}' AND user_id={uid} AND payment_group_id='{group}';
SELECT COUNT(*),SUM(status='SUCCEEDED' AND amount_fee={T.PRICE}) FROM mall4cloud_payment.checkout_aftersale_refund WHERE refund_id='{refund}' AND user_id={uid} AND order_id={order};
SELECT COUNT(*),SUM(status='SUCCEEDED' AND quantity=1 AND refund_goods_fee={T.PRICE}) FROM mall4cloud_order.order_item_refund_ledger WHERE order_id={order} AND user_id={uid};
SELECT COUNT(*),SUM(status='SENT') FROM mall4cloud_order.order_marketing_refund_outbox WHERE refund_id='{refund}' AND user_id={uid};
SELECT COUNT(*),SUM(status='SUCCEEDED'),SUM(reversed_reward_points),SUM(returned_points) FROM mall4cloud_user.morrow_points_refund_operation WHERE refund_id='{refund}' AND user_id={uid} AND payment_group_id='{group}';
SELECT COUNT(*),SUM(ledger_balance),SUM(reserved_points),SUM(available_points) FROM mall4cloud_user.morrow_points_account WHERE user_id={uid};
SELECT COUNT(*),SUM(stock),SUM(lock_stock),SUM(actual_stock) FROM mall4cloud_product.sku_stock WHERE sku_id={sku};
COMMIT;""")
    rows = numbers(raw)
    return rows == [[1,1]]*5+[[1,1,199,0],[1,0,0,0],[1,4,0,4]]


def cycle(state, slot, buyer, db, resume=False):
    api = actor(buyer, slot)
    def stage(name):
        if name == 'quote':
            row = post(state, slot, buyer, name, T.ORDER+'a/checkout/buy-now/quote',
                       dict(skuId=slot['sku'], count=1, addressId=slot['address'], points=0), lambda r:quote_check(r, slot), resume)
            api.bind(slot, 'quote', row['quoteId'])
        elif name == 'submit':
            def valid(r):
                require(len(r['orders']) == 1 and r['status'] == 'PENDING' and r['payableFee'] == r['orders'][0]['payableFee'] == T.PRICE
                        and str(r['orders'][0]['shopId']) == str(G.shop), 'WRONG_SUBMIT_RESULT')
            row = post(state, slot, buyer, name, T.ORDER+'a/checkout/submit', dict(quoteId=slot['quote']), valid, resume)
            for key, value in [('order',row['orders'][0]['orderId']),('trade',row['tradeId']),('group',row['paymentGroupId'])]:api.bind(slot,key,value)
        elif name == 'group':
            row = T.request(buyer['token'], T.PAY+'groups/'+slot['group'])
            require(row['paymentGroupId'] == slot['group'] and row['orderIds'] == [slot['order']] and row['tradeId'] == slot['trade']
                    and row['currency'] == 'CNY' and row['payableFee'] == T.PRICE and row['status'] in ('PENDING','PROCESSING')
                    and any(x['code']=='ALIPAY' and x['mode']=='TEST' and x['enabled'] is True for x in row['channels']), 'TEST_GROUP_REQUIRED')
        elif name == 'attempt':
            def valid(r):
                require(r['mode']=='TEST' and r['channel']=='ALIPAY' and r['paymentGroupId']==slot['group'], 'TEST_ATTEMPT_REQUIRED')
            row=post(state,slot,buyer,name,T.PAY+'groups/'+slot['group']+'/attempts',dict(channel='ALIPAY'),valid,resume)
            api.bind(slot,'attempt',row['attemptId'])
        elif name in ('paymentReady', 'refundReady'):
            action = 'payment' if name=='paymentReady' else 'refund'
            if action=='refund':
                ref=T.poll(lambda:refund_reference(db,slot),bool,'REFUND_REFERENCE_PENDING')
                api.bind(slot,'refund',ref)
                api.refund(slot)
            path=T.PAY+('attempts/'+slot['attempt']+'/test-result' if action=='payment' else 'test-refunds/'+slot['refund'])
            row=T.request(buyer['token'],path);api.check_control(slot,action,row)
            require(row['status'] in ('PENDING','PROCESSING'), 'TEST_CONTROL_NOT_PENDING')
            intent(state,slot,action,path,dict(outcome='SUCCEEDED',version=int(row['version'])))
        elif name in ('payment','refund','cancel'):
            op=slot['writes'][name]
            # The pre-created intent belongs to this cycle, but it has never been
            # sent on its first visit. Mark sent before I/O; recovery keeps it.
            existed=op.get('sent',False)
            require(not existed or resume, 'PENDING_WRITE_REQUIRES_EXPLICIT_RECOVERY')
            if op['state']=='ACCEPTED':api.check_reply(slot,name,op['reply']);return
            op['sent']=True;save_slot(state,slot)
            row=T.request(buyer['token'],op['path'],op['body'],op['key']);api.check_reply(slot,name,row)
            op.update(state='ACCEPTED',reply=row)
        elif name=='paidCheck':
            body=api.reconcile(slot,'payment')
            intent(state,slot,'cancel',T.ORDER+'a/orders/'+slot['order']+'/cancel-paid',body)
        elif name=='closed':
            slot['result']=api.reconcile(slot,'refund')
        elif name=='cycleAudit':
            T.poll(lambda:cycle_audit(db,slot),bool,'CYCLE_LEDGER_NOT_SETTLED')
        else:raise RuntimeError('UNKNOWN_STAGE')
    for name in STEPS:
        if name in slot['completed']:continue
        slot['pendingStage']=name;save_slot(state,slot)
        observe(state,slot,name,lambda:stage(name))
        slot['completed'].append(name);slot.pop('pendingStage',None);save_slot(state,slot)
    slot['closed']=True;slot['closedUtc']=time.strftime('%FT%TZ',time.gmtime());save_slot(state,slot)


def fresh(db, cfg, buyers):
    clients=[dict(index=cfg['offset']+i,uid=decimal(b['userId']),address=decimal(b['addrId']),sku=str(BASE+501+cfg['offset']+i)) for i,b in enumerate(buyers)]
    users=','.join(c['uid'] for c in clients);skus=','.join(c['sku'] for c in clients)
    query=f"""START TRANSACTION READ ONLY;
SELECT COUNT(*) FROM mall4cloud_order.\x60order\x60 WHERE user_id IN ({users});
SELECT COUNT(*) FROM mall4cloud_order.order_item WHERE sku_id IN ({skus});
SELECT COUNT(*) FROM mall4cloud_product.sku k JOIN mall4cloud_product.spu p ON p.spu_id=k.spu_id JOIN mall4cloud_product.sku_stock x ON x.sku_id=k.sku_id
WHERE k.sku_id IN ({skus}) AND p.shop_id={G.shop} AND p.review_reason='MORROW-R8-TEST' AND k.status=1 AND p.status=1 AND x.stock=4 AND x.actual_stock=4 AND x.lock_stock=0;
SELECT COUNT(*),SUM(ledger_balance<>0 OR available_points<>0 OR reserved_points<>0) FROM mall4cloud_user.morrow_points_account WHERE user_id IN ({users});
COMMIT;"""
    require(numbers(T.demo.sql(db,query))==[[0],[0],[cfg['clients']],[cfg['clients'],0]], 'ENDURANCE_FIXTURES_NOT_FRESH')
    state=dict(schema=SCHEMA,release=RELEASE,config=cfg,clients=clients,cycles=[],status='RUNNING',startedUtc=time.strftime('%FT%TZ',time.gmtime()),
               errors=[],observations=[],resources=[],metricsBefore=C.diag(db),durationReached=False)
    save(state);return state


def all_slots(state):
    return [read_slot(state,meta) for meta in state['cycles']]


def ledger(state, db):
    slots=all_slots(state);completed=[s for s in slots if s.get('closed')]
    users=','.join(c['uid'] for c in state['clients']);skus=','.join(c['sku'] for c in state['clients'])
    count=len(completed);n=state['config']['clients'];amount=count*T.PRICE
    # Scope is the manifest's exclusive users/SKUs; its first-run guard verified
    # zero pre-existing orders. Multiple cycles per user are intentionally valid.
    q=f"""START TRANSACTION READ ONLY;
SELECT COUNT(*),COUNT(DISTINCT order_id),SUM(status=6 AND is_payed=1 AND total={T.PRICE}),SUM(total) FROM mall4cloud_order.\x60order\x60 WHERE user_id IN ({users});
SELECT COUNT(*),SUM(status='COMPLETED'),SUM(status NOT IN ('COMPLETED','FAILED')) FROM mall4cloud_order.checkout_submission WHERE user_id IN ({users});
SELECT COUNT(*),COUNT(DISTINCT payment_group_id),SUM(status='SUCCEEDED' AND mode='TEST' AND paid_fee={T.PRICE}),SUM(paid_fee) FROM mall4cloud_payment.checkout_payment_attempt WHERE user_id IN ({users});
SELECT COUNT(*),COUNT(DISTINCT order_id),SUM(status='SUCCEEDED' AND amount_fee={T.PRICE}),SUM(amount_fee) FROM mall4cloud_payment.checkout_aftersale_refund WHERE user_id IN ({users});
SELECT COUNT(*),SUM(status='COMPLETED'),SUM(refund_goods_fee) FROM mall4cloud_order.order_aftersale WHERE user_id IN ({users});
SELECT COUNT(*),SUM(status='SUCCEEDED' AND quantity=1 AND refund_goods_fee={T.PRICE}) FROM mall4cloud_order.order_item_refund_ledger WHERE user_id IN ({users});
SELECT COUNT(*),SUM(status='SENT') FROM mall4cloud_order.order_marketing_refund_outbox WHERE user_id IN ({users});
SELECT COUNT(*),SUM(status='SUCCEEDED'),SUM(reversed_reward_points),SUM(returned_points) FROM mall4cloud_user.morrow_points_refund_operation WHERE user_id IN ({users});
SELECT COUNT(*),SUM(ledger_balance),SUM(reserved_points),SUM(available_points) FROM mall4cloud_user.morrow_points_account WHERE user_id IN ({users});
SELECT SUM(entry_type='PURCHASE_REWARD'),SUM(delta),SUM(IF(entry_type='PURCHASE_REWARD',delta,0)) FROM mall4cloud_user.morrow_points_ledger WHERE user_id IN ({users});
SELECT COUNT(*),SUM(stock),SUM(lock_stock),SUM(actual_stock) FROM mall4cloud_product.sku_stock WHERE sku_id IN ({skus});
SELECT COUNT(*) FROM mall4cloud_product.sku_stock_lock WHERE sku_id IN ({skus}) AND status=0 AND count>0;
SELECT COUNT(*),COUNT(DISTINCT order_id),SUM(status=1),SUM(CASE WHEN status=1 THEN count ELSE 0 END),SUM(status=1 AND count=1)
FROM mall4cloud_product.sku_stock_lock WHERE sku_id IN ({skus});
SELECT COUNT(*),SUM(p.user_id=i.user_id AND p.order_id=i.order_id AND h.price_json=p.price_json),COUNT(DISTINCT p.quote_id)
FROM mall4cloud_order.order_item i LEFT JOIN mall4cloud_order.order_item_commercial_price p ON p.order_item_id=i.order_item_id
LEFT JOIN mall4cloud_order.order_item_commercial_price_history h ON h.order_item_id=i.order_item_id AND BINARY h.quote_id=BINARY p.quote_id WHERE i.user_id IN ({users});
COMMIT;"""
    # status 0/count>0 is a pending reservation. Paid status 1 rows are durable
    # CONSUMED history, retained after refund; they are not outstanding locks.
    # Every completed cycle bought exactly one item, so audit the retained rows,
    # their distinct orders, consumed status and quantity instead of deleting them.
    names=('orders','submissions','payments','refunds','aftersales','refundLines','marketing','compensation','accounts','rewards','inventory','activeStockLocks','stockHistory','prices')
    rows=numbers(T.demo.sql(db,q));require(len(rows)==len(names),'AUDIT_SHAPE_CHANGED')
    value=dict(zip(names,rows))
    want=[[count,count,count,amount],[count,count,0],[count,count,count,amount],[count,count,count,amount],[count,count,amount],
          [count,count],[count,count],[count,count,count*199,0],[n,0,0,0],[count,0,count*199],[n,n*4,0,n*4],[0],[count]*5,[count,count,count]]
    unique=all(len({s[k] for s in completed})==count for k in ('order','quote','group','attempt','refund'))
    value['checks']={name:row==expected for name,row,expected in zip(names,rows,want)}
    value['uniqueCompletedIntents']=unique;value['ok']=bool(count and count==len(slots) and unique and all(value['checks'].values()))
    return value


def memory():
    return int(next(x.split()[1] for x in Path('/proc/meminfo').read_text().splitlines() if x.startswith('MemAvailable:')))//1024


def cpu():
    values=list(map(int,Path('/proc/stat').read_text().splitlines()[0].split()[1:9]))
    return sum(values),values[3]+values[4]


def resource_reason(samples):
    if samples and samples[-1]['memoryMiB']<2048:return 'LOW_AVAILABLE_MEMORY'
    if len(samples)>=10 and all(x['cpu']>93 for x in samples[-10:]):return 'SUSTAINED_CPU_OVER_93'
    return None


def run(state,buyers,db):
    stop=threading.Event();cfg=state['config'];started=time.monotonic()
    def worker(position):
        buyer=buyers[position];client=state['clients'][position]
        due=started
        for sequence in range(1,cfg['maxCyclesPerClient']+1):
            if stop.wait(max(0,due-time.monotonic())):break
            if sequence>1 and cfg['seconds'] and time.monotonic()>=started+cfg['seconds']:break
            # Pace from the actual admission time, never catch up missed slots
            # with a burst after a slow reconciliation.
            due=time.monotonic()+PERIOD
            slot=C.slot(buyer,client['index'])
            slot.update(address=client['address'],cycle=sequence,file=filename(cfg['mode'],client['index'],sequence),observations=[])
            meta=dict(index=client['index'],cycle=sequence,file=slot['file'],status='OPEN')
            require(not (ROOT/slot['file']).exists(),'CYCLE_ALREADY_EXISTS')
            save_slot(state,slot)
            with LOCK:state['cycles'].append(meta);save(state)
            try:
                cycle(state,slot,buyer,db)
                with LOCK:meta['status']='CLOSED';save(state)
            except Exception as error:
                stop.set()
                with LOCK:
                    meta['status']='HOLD';state['errors'].append(dict(client=client['index'],cycle=sequence,stage=slot.get('pendingStage'),code=safe_error(error)))
                    state['admissionStop']=state.get('admissionStop') or 'CYCLE_FAILURE';save(state)
                break
        # Keep the bounded duration visible even if all clients hit their cycle
        # budgets early. No additional transaction is created to fill this time.
        if cfg['seconds'] and not stop.is_set():stop.wait(max(0,started+cfg['seconds']-time.monotonic()))
    with ThreadPoolExecutor(max_workers=cfg['clients']) as pool:
        futures=[pool.submit(worker,i) for i in range(cfg['clients'])]
        previous=cpu();lastsave=started
        while not all(f.done() for f in futures):
            time.sleep(1);current=cpu()
            busy=round(100*(1-(current[1]-previous[1])/max(1,current[0]-previous[0])),2);previous=current
            sample=dict(cpu=busy,memoryMiB=memory(),elapsed=round(time.monotonic()-started,2))
            with LOCK:
                state['resources'].append(sample)
                reason=resource_reason(state['resources'])
                if reason:
                    state['admissionStop']=state.get('admissionStop') or reason;stop.set()
                if time.monotonic()-lastsave>=10:save(state);lastsave=time.monotonic()
        for future in futures:future.result()
    state['elapsedSeconds']=round(time.monotonic()-started,2)
    state['durationReached']=cfg['mode']=='pilot' or state['elapsedSeconds']>=cfg['seconds']
    finalize(state,db)


def finalize(state,db):
    state['metricsAfter']=C.diag(db);state['delta']=C.difference(state['metricsBefore'],state['metricsAfter'])
    state['ledger']=ledger(state,db)
    active={meta['index'] for meta in state['cycles'] if meta['status']=='CLOSED'}
    state['status']='PASS' if (state['durationReached'] and len(active)==state['config']['clients'] and
                            not state.get('admissionStop') and not state['errors'] and not any(state['delta'].values()) and state['ledger']['ok']) else 'HOLD'
    state['endedUtc']=time.strftime('%FT%TZ',time.gmtime());save(state)


def recover(state,buyers,db):
    # Explicitly continue only persisted cycles; first failures remain in errors,
    # and elapsed duration is not fabricated by this financial cleanup command.
    require(state['status'] in ('RUNNING','HOLD'),'NOTHING_TO_RECOVER')
    for meta in state['cycles']:
        if meta['status']=='CLOSED':continue
        slot=read_slot(state,meta);buyer=buyers[meta['index']-state['config']['offset']]
        try:
            cycle(state,slot,buyer,db,resume=True);meta['status']='CLOSED';save(state)
        except Exception as error:
            state['errors'].append(dict(client=meta['index'],cycle=meta['cycle'],stage=slot.get('pendingStage'),code=safe_error(error),recovery=True))
            meta['status']='HOLD';save(state);raise
    finalize(state,db)


def load_runtime():
    global C,U,G,T
    require(__debug__ and sys.platform=='linux' and os.geteuid()==0 and Path(__file__).resolve().parent==ROOT
            and Path.cwd()==Path('/opt/morrow/releases/59f2c8b-7326eefda193'),'LINUX_TEST_RUNTIME_ONLY')
    sys.path[:0]=[str(ROOT),'infra/linux']
    import cloud_r8_checkout as checkout,cloud_r8_candidate as candidate
    C=checkout;U=C.u;G=C.goods;T=C.t;candidate.mounted(True)
    require(G.BASE==BASE and G.N==U.N==200 and G.shop==9910000000001 and G.CANDIDATE==RELEASE and T.PRICE==19900,'WRONG_R8_FIXTURE')


def main():
    parser=argparse.ArgumentParser(description=__doc__,allow_abbrev=False)
    parser.add_argument('action',choices=('run','recover','audit','status'))
    parser.add_argument('--mode',choices=('pilot','endurance'),required=True)
    parser.add_argument('--clients',type=int)
    parser.add_argument('--seconds',type=int)
    args=parser.parse_args();os.umask(0o077);load_runtime()
    require(args.action=='run' or args.clients is args.seconds is None,'RECOVERY_CONFIGURATION_MUST_NOT_CHANGE')
    state=None
    with G.locked() as db:
        if args.action in ('audit','status'):
            state=read_state(args.mode)
            if args.action=='audit':finalize(state,db)
            print(json.dumps(public(state)),flush=True);return 0 if public(state)['ok'] else 3
        if args.action=='run':
            cfg=configuration(args.mode,args.clients if args.clients is not None else (1 if args.mode=='pilot' else 20),
                              args.seconds if args.seconds is not None else (0 if args.mode=='pilot' else 600))
            require(not any(p.exists() for p in paths(args.mode)),'RUN_EXISTS_USE_EXPLICIT_RECOVERY')
        else:state=read_state(args.mode);cfg=state['config']
        try:
            with U.sessions(cfg['clients'],offset=cfg['offset']) as buyers:
                if args.action=='run':state=fresh(db,cfg,buyers);run(state,buyers,db)
                else:
                    require(all(c['uid']==str(b['userId']) and c['address']==str(b['addrId']) for c,b in zip(state['clients'],buyers)),'BUYER_MAPPING_CHANGED')
                    recover(state,buyers,db)
        except Exception as error:
            if state is not None:
                state['status']='HOLD';state['errors'].append(dict(stage='coordinator',code=safe_error(error)))
                state['endedUtc']=time.strftime('%FT%TZ',time.gmtime());save(state)
            print(json.dumps(dict(ok=False,code=safe_error(error))),flush=True);return 3
        print(json.dumps(public(state)),flush=True)
        return 0 if public(state)['ok'] else 3


if __name__=='__main__':raise SystemExit(main())
