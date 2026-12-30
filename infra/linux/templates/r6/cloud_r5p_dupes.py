"""Single resumable TEST run. Only R5 buyers and products 91..99, never a reset."""
import collections
from concurrent.futures import ThreadPoolExecutor
from copy import deepcopy
import json
import os
from pathlib import Path
import re
import sys
import threading
import time

sys.dont_write_bytecode = True
import cloud_load_trade_recheck as t
import cloud_r5p_users as u
import cloud_r5p_goods as goods
import cloud_r5p_checkout as c
from cloud_load_trade_recheck import require

ROOT = t.ecs.RUNTIME
JOURNAL = ROOT / 'trade-dupe5.journal'
REPORT = ROOT / 'result-dupe5.json'
OFFSET, N = 90, 9
FIRST = 9909125000591
PRICE = 19900
LABEL = 'r5-dupe-91-99-v1'
IDS = ('quote', 'order', 'trade', 'group', 'attempt', 'refund')


def numeric(value):
    require(re.fullmatch('[1-9][0-9]{0,18}', str(value)), 'unexpected_decimal_id')
    return str(value)


def check_slots(state, buyers):
    slots = state['slots']
    require(state['schema'] == LABEL and len(slots) == len(buyers) == N, 'invalid_run')
    keys = []
    for i, (s, b) in enumerate(zip(slots, buyers)):
        require(s['index'] == OFFSET+i and s['n'] == OFFSET+i+1 and s['sku'] == str(FIRST+i)
                and numeric(s['uid']) == numeric(b['userId']) and s['address'] == numeric(b['addrId'])
                and s['due'] == PRICE and s['freight'] == 0, 'slot_changed')
        require(s['completed'] == list(c.STEPS[:len(s['completed'])]), 'invalid_sequence')
        for name in ('quote', 'submit', 'attempt', 'payment', 'cancel', 'refund'):
            key = s['keys'][name]
            require(re.fullmatch('cloud-[a-f0-9]{32}', key), 'unsafe_key')
            keys.append(key)
        for name, op in s['writes'].items():
            require(op['key'] == s['keys'][name], 'changed_key')
            if name == 'submit':
                require(op['path'] == t.ORDER+'a/checkout/submit'
                        and op['body'] == dict(quoteId=t.ident(s['quote'])), 'wrong_submit')
            elif name == 'attempt':
                require(op['path'] == t.PAY+'groups/'+t.ident(s['group'])+'/attempts'
                        and op['body'] == dict(channel='ALIPAY'), 'wrong_attempt')
            elif name == 'cancel':
                require(op['path'] == t.ORDER+'a/orders/'+t.ident(s['order'])+'/cancel-paid'
                        and type(op['body']['version']) is int, 'wrong_cancel')
            elif name in ('payment', 'refund'):
                target = ('attempts/'+t.ident(s['attempt'])+'/test-result' if name == 'payment'
                          else 'test-refunds/'+t.ident(s['refund']))
                require(op['path'] == t.PAY+target and op['body']['outcome'] == 'SUCCEEDED'
                        and type(op['body']['version']) is int, 'wrong_control')
            else:
                require(False, 'unknown_write')
    require(len(set(keys)) == len(keys), 'repeated_key')
    for field in ('uid', 'address', *IDS):
        seen = [t.ident(s[field]) for s in slots if field in s]
        require(len(seen) == len(set(seen)), 'repeated_' + field)


def inventory(db, slots):
    # A fresh journal is allowed only if neither these buyers nor these SKUs have any orders.
    users = ','.join(numeric(s['uid']) for s in slots)
    lines = t.demo.sql(db, f"""
        START TRANSACTION READ ONLY;
        SELECT COUNT(*) FROM mall4cloud_product.sku k
          JOIN mall4cloud_product.sku_stock a ON a.sku_id=k.sku_id
          JOIN mall4cloud_product.spu p ON p.spu_id=k.spu_id
          JOIN mall4cloud_product.spu_extension v ON v.spu_id=p.spu_id
        WHERE k.sku_id BETWEEN {FIRST} AND {FIRST+N-1} AND p.spu_id=k.sku_id-500
          AND k.party_code=CONCAT('MORROW-R5-',LPAD(k.sku_id-9909125000500,3,'0'))
          AND p.review_reason='MORROW-R5-TEST' AND p.shop_id=9910000000001
          AND k.status=1 AND p.status=1 AND k.price_fee={PRICE}
          AND a.stock=4 AND a.actual_stock=4 AND a.lock_stock=0
          AND v.stock=4 AND v.actual_stock=4 AND v.lock_stock=0;
        SELECT COUNT(*) FROM mall4cloud_order.order_item WHERE sku_id BETWEEN {FIRST} AND {FIRST+N-1};
        SELECT COUNT(*) FROM mall4cloud_order.`order` WHERE user_id IN ({users});
        SELECT COUNT(*) FROM mall4cloud_payment.checkout_payment_attempt WHERE user_id IN ({users});
        SELECT COUNT(*) FROM mall4cloud_order.checkout_submission WHERE user_id IN ({users});
        COMMIT;""")
    return list(map(int, lines.splitlines()))


def audit(db, slots):
    # Compare actual, per-user tuples. Extra rows and missing rows must never cancel each other out.
    users = ','.join(numeric(s['uid']) for s in slots)
    rows = t.demo.sql(db, f"""
        START TRANSACTION READ ONLY;
        SELECT 'item',o.user_id,i.sku_id,o.order_id,o.status,i.`count`
          FROM mall4cloud_order.`order` o JOIN mall4cloud_order.order_item i ON i.order_id=o.order_id
          WHERE o.user_id IN ({users});
        SELECT 'payment',user_id,payment_group_id,attempt_id,mode,status,paid_fee
          FROM mall4cloud_payment.checkout_payment_attempt WHERE user_id IN ({users});
        SELECT 'submission',user_id,quote_id,status
          FROM mall4cloud_order.checkout_submission WHERE user_id IN ({users});
        SELECT 'refund',a.user_id,r.attempt_id,r.refund_id,r.status,r.amount_fee
          FROM mall4cloud_payment.morrow_test_refund r JOIN mall4cloud_payment.checkout_payment_attempt a
          ON a.attempt_id=r.attempt_id WHERE a.user_id IN ({users});
        SELECT 'ledger',user_id,order_id,status,quantity,refund_goods_fee
          FROM mall4cloud_order.order_item_refund_ledger WHERE user_id IN ({users});
        SELECT 'event',user_id,resource_id,outcome FROM mall4cloud_payment.morrow_test_payment_event
          WHERE user_id IN ({users});
        COMMIT;""")
    expected = []
    for s in slots:
        uid = str(s['uid'])
        expected.extend([('item', uid, s['sku'], s['order'], '6', '1'),
                         ('submission', uid, s['quote'], 'COMPLETED'),
                         ('payment', uid, s['group'], s['attempt'], 'TEST', 'SUCCEEDED', str(PRICE)),
                         ('refund', uid, s['attempt'], s['refund'], 'SUCCEEDED', str(PRICE)),
                         ('ledger', uid, s['order'], 'SUCCEEDED', '1', str(PRICE)),
                         ('event', uid, s['attempt'], 'SUCCEEDED'),
                         ('event', uid, s['refund'], 'SUCCEEDED')])
    actual = [tuple(row.split('\t')) for row in rows.splitlines()]
    return dict(counts=dict(collections.Counter(r[0] for r in actual)), exact=sorted(actual) == sorted(expected))


def public(state):
    return {k: v for k, v in state.items() if k != 'slots'}


def save(state):
    t.ecs.atomic_private(JOURNAL, json.dumps(state))
    t.ecs.atomic_private(REPORT, json.dumps(public(state)))


def pair_wave(state, buyers, step, indices):
    # No worker mutates a slot. Only the coordinator binds the returned refund ID.
    jobs = [i for i in indices for _ in range(2)]
    wave = dict(step=step, requests=len(jobs), pending=True)
    state['waves'].append(wave)
    save(state)
    gate = threading.Barrier(len(jobs), timeout=20)

    def click(i):
        slot = state['slots'][i]
        actor = t.Batch({'MORROW_DEMO_SKU_ID': slot['sku']}, buyers[i]['token'],
                        dict(slots=[slot]), lambda: None)
        gate.wait()
        start = time.perf_counter()
        try:
            reply, code = actor.post(slot, step), 'ok'
        except Exception as exc:
            reply, code = None, t.error(exc)
        return start, time.perf_counter(), reply, code

    with ThreadPoolExecutor(max_workers=len(jobs)) as pool:
        rows = list(pool.map(click, jobs))
    wave.update(peakOrders=max(len({i for i, (a,b,_,_) in zip(jobs, rows) if a <= now < b})
                               for now,_,_,_ in rows),
                overlap=sum(max(x[0], y[0]) < min(x[1], y[1]) for x,y in zip(rows[::2], rows[1::2])),
                requestMs=[round((b-a)*1000, 2) for a,b,_,_ in rows],
                codes=[code for _,_,_,code in rows])
    for i in indices:
        s = state['slots'][i]
        actor = t.Batch({'MORROW_DEMO_SKU_ID': s['sku']}, buyers[i]['token'], state, lambda: None)
        accepted = False
        for j, (other, (_, _, row, code)) in enumerate(zip(jobs, rows)):
            if other != i or code != 'ok':
                continue
            try:
                actor.check_reply(s, step, row)
                accepted = True
            except Exception as exc:
                wave['codes'][j] = t.error(exc)
                state['halt'] = 'inconsistent_duplicate_reply'
        if accepted:
            s['completed'].append(step)
    wave.update(pending=False, failed=sum(code != 'ok' for code in wave['codes']))
    save(state)
    print(json.dumps(wave), flush=True)
    require('halt' not in state, 'inspect_duplicate_reply')


def single(state, buyer, s, step):
    # Preserve the original operation across a timeout, a restart or a delayed refund allocation.
    state['pending'] = dict(n=s['n'], step=step)
    save(state)
    try:
        c.controlled(buyer, s, step)
    except Exception as exc:
        code = t.error(exc)
        if code != 'waiting_refund':
            state['errors'].append(dict(n=s['n'], step=step, code=code))
        save(state)
        raise
    state.pop('pending')
    save(state)


def replay(state, buyer, slot, step):
    # Like R2, verify submit/attempt a second time before advancing. Never replace the first IDs.
    if step in slot['replayed']:
        return
    state['pending'] = dict(n=slot['n'], step=step+'_replay')
    save(state)
    again = deepcopy(slot)
    require(again['completed'].pop() == step, 'replay_sequence')
    try:
        c.controlled(buyer, again, step)
        require(again == slot, 'replay_changed_intent_or_ids')
    except Exception as exc:
        state['errors'].append(dict(n=slot['n'], step=step+'_replay', code=t.error(exc)))
        save(state)
        raise
    slot['replayed'].append(step)
    state.pop('pending')
    save(state)


def run(db, buyers):
    if JOURNAL.exists():
        state = json.loads(JOURNAL.read_text())
        check_slots(state, buyers)
        require('halt' not in state, 'manual_review_required')
        if 'pending' in state:
            state['errors'].append(dict(state['pending'], code='resumed_original_intent'))
            state.pop('pending')
        for wave in state['waves']:
            if wave['pending']:
                wave.update(pending=False, interrupted=True)
                state['errors'].append(dict(step=wave['step'], code='interrupted'))
        save(state)
    else:
        require(not REPORT.exists(), 'missing_journal')
        slots = [dict(c.slot(b, OFFSET+i), address=numeric(b['addrId']), replayed=[])
                 for i,b in enumerate(buyers)]
        state = dict(schema=LABEL, mode='TEST', status='PENDING', requested=N, slots=slots,
                     started=time.strftime('%FT%T%z'), errors=[], waves=[], metricsBefore=c.diag(db))
        check_slots(state, buyers)
        state['before'] = inventory(db, slots)
        require(state['before'] == [N,0,0,0,0], 'not_fresh_or_not_owned')
        save(state)
    slots = state['slots']
    for step in c.STEPS:
        indices = [i for i,s in enumerate(slots) if step not in s['completed']]
        if not indices and step not in ('submit', 'attempt'):
            continue
        require(all(c.STEPS[len(slots[i]['completed'])] == step for i in indices), 'incomplete_previous_step')
        if step == 'cancel':
            time.sleep(10)
        if step == 'refundReady':
            time.sleep(8)
        if step in t.STEPS and not any(w['step'] == step for w in state['waves']):
            require(len(indices) == N, 'missing_wave_history')
            pair_wave(state, buyers, step, indices)
        for i in indices:
            s = slots[i]
            if step in s['completed']:
                continue
            for retry in range(24 if step == 'refundReady' else 3):
                try:
                    single(state, buyers[i], s, step)
                    break
                except Exception as exc:
                    code = t.error(exc)
                    if not (code in ('waiting_refund', 'TimeoutError', 'RemoteDisconnected')
                            or code.startswith(('HTTP_5', 'HTTP_429_'))):
                        raise
                    time.sleep(min(5, retry+2))
            require(step in s['completed'], 'pending_' + step)
        check_slots(state, buyers)
        if step in ('submit', 'attempt'):
            for i,s in enumerate(slots):
                replay(state, buyers[i], s, step)
        print('complete', step, N, flush=True)
    for _ in range(35):
        state['after'] = inventory(db, slots)
        state['ledger'] = c.ledger(db, slots)
        if (state['after'] == [N,N,N,N,N] and state['ledger']['settled']
                and state['ledger']['rewardsReversed']):
            break
        time.sleep(1)
    state['audit'] = audit(db, slots)
    state['delta'] = c.difference(state['metricsBefore'], c.diag(db))
    state.update(closed=sum(s['result']['closed'] is True for s in slots),
                 paidFee=sum(s['result']['paidFee'] for s in slots),
                 refundedFee=sum(s['result']['refundedFee'] for s in slots),
                 marketing=dict(collections.Counter(s['result']['marketing'] for s in slots)),
                 ended=time.strftime('%FT%T%z'))
    state['ledgerOK'] = (state['ledger']['settled'] and state['ledger']['rewardsReversed']
                         and state['audit']['exact'] and state['after'] == [N,N,N,N,N]
                         and state['closed'] == N and state['paidFee'] == state['refundedFee'] == PRICE*N)
    clean = ([w['step'] for w in state['waves']] == list(t.STEPS) and not state['errors']
             and all(w.get('failed') == 0 and w.get('overlap') == w.get('peakOrders') == N
                     for w in state['waves']))
    state['ok'] = state['ledgerOK'] and clean and not any(state['delta'].values())
    state['status'] = 'PASS' if state['ok'] else 'FAIL'
    return state


def main():
    os.umask(0o077)
    require(len(sys.argv) == 1 and sys.platform == 'linux' and os.geteuid() == 0 and __debug__
            and Path.cwd() == Path('/opt/morrow/releases/59f2c8b-7326eefda193')
            and Path(__file__).resolve().parent == ROOT and goods.BASE+501+OFFSET == FIRST
            and goods.shop == 9910000000001 and t.PRICE == PRICE, 'wrong_test_environment')
    with goods.locked() as db:
        u.private(goods.JOURNAL)
        require(json.loads(goods.JOURNAL.read_text()) == dict(base=goods.BASE, n=150, shop=goods.shop,
                                                               phase='active'), 'fixtures_not_active')
        for path in (JOURNAL, REPORT):
            if os.path.lexists(path):
                u.private(path)
        if JOURNAL.exists():
            prior = json.loads(JOURNAL.read_text())
            if prior.get('status') in ('PASS', 'FAIL'):
                require(prior['schema'] == LABEL and prior['closed'] == N, 'wrong_completed_run')
                t.ecs.atomic_private(REPORT, json.dumps(public(prior)))
                return dict(public(prior), previousRun=True)
        with u.sessions(N, offset=OFFSET) as buyers:
            state = run(db, buyers)
        # A failed logout must not publish a PASS. A restart will re-audit completed slots.
        save(state)
        return public(state)


if __name__ == '__main__':
    try:
        result = main()
    except Exception as exc:
        result = dict(status='HOLD', code=t.error(exc))
    print(json.dumps(result), flush=True)
    sys.exit(0 if result['status'] == 'PASS' else 1)
