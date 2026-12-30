#!/usr/bin/env python3
"""One resumable batch on the isolated Morrow ECS TEST deployment. No reset or reseed."""
import argparse
from concurrent.futures import ThreadPoolExecutor
import json
import os
from pathlib import Path
import re
import secrets
import sys
import threading
import time

sys.dont_write_bytecode = True
sys.path.insert(0, 'infra/linux')
import demo_cloud as demo
import ecs_runtime as ecs

JOURNAL = ecs.RUNTIME / 'cloud-load-trade-recheck.json'
ORDER = 'mall4cloud_order/'
PAY = 'mall4cloud_payment/a/payment/'
REFUND = 'mall4cloud_payment/a/refunds/'
PRICE = 19900
STEPS = ('payment', 'cancel', 'refund')


class Failure(Exception):
    """Only fixed diagnostics, HTTP statuses and short service codes."""


def require(ok, code):
    if not ok:
        raise Failure(code)


def error(exc):
    return str(exc) if isinstance(exc, Failure) else type(exc).__name__


def ident(value):
    require(value is not None and re.fullmatch('[a-zA-Z0-9_-]{1,128}', str(value)), 'invalid_id')
    return str(value)


def request(token, path, body=None, key=None):
    headers = {'locale': 'zh_CN', 'Content-Type': 'application/json', 'Authorization': token}
    if body is not None:
        require(key and re.fullmatch('cloud-[a-f0-9]{32}', key), 'invalid_key')
        headers['Idempotency-Key'] = key
    status, raw = demo.request(5180, '/api/' + path, 'GET' if body is None else 'POST',
                               headers, None if body is None else json.dumps(body).encode())
    if status != 200:
        try:
            detail=json.loads(raw)
            code=detail.get('code')
            code=code if re.fullmatch(r'[A-Z0-9_]{1,48}',str(code)) else 'UNSPECIFIED'
            meta=detail.get("details") or {}
            retry='retry' if meta.get('retryable') else 'no_retry'
        except Exception:
            code,retry='NON_JSON','unset'
        raise Failure('HTTP_'+str(status)+'_'+code+'_'+retry)
    envelope = json.loads(raw)
    data = envelope.get('data')
    if envelope.get('code') != '00000':
        codes = [envelope.get('code'), data.get('reason') if isinstance(data, dict) else None]
        safe = [str(c) for c in codes if c and re.fullmatch('[A-Z][A-Z_]{1,63}|[A-Z0-9]{5}', str(c))]
        raise Failure('_'.join(['business'] + safe))
    require(isinstance(data, dict), 'invalid_response')
    return data


def poll(read, done, code):
    limit = time.monotonic() + 60
    while True:
        row = read()
        if done(row):
            return row
        require(time.monotonic() < limit, code)
        time.sleep(1)


def initial(count):
    return dict(schema=1, count=count, slots=[dict(n=i+1, writes={}) for i in range(count)],
                waves=[], errors=[])


class Batch:
    def __init__(self, cfg, token, state, save):
        self.cfg, self.token, self.state, self.save = cfg, token, state, save
        self.slots = state['slots']
        self.lock = threading.Lock()

    def get(self, path):
        return request(self.token, path)

    def stock(self):
        spu = ident(self.cfg['MORROW_DEMO_SPU_ID'])
        data = self.get('mall4cloud_product/ua/spu/prod_info?spuId=' + spu)
        rows = [r for r in data['skus'] if str(r['skuId']) == self.cfg['MORROW_DEMO_SKU_ID']]
        require(str(data['spuId']) == spu and len(rows) == 1 and int(rows[0]['priceFee']) == PRICE
                and type(rows[0]['stock']) is int, 'catalog_mismatch')
        return rows[0]['stock']

    def bind(self, slot, name, value):
        value = ident(value)
        with self.lock:
            require(slot.get(name, value) == value and all(
                peer is slot or peer.get(name) != value for peer in self.slots), 'duplicate_or_changed_' + name)
            slot[name] = value

    def intent(self, s, step, path, body):
        op = s['writes'].setdefault(step, dict(path=path, body=body, key='cloud-' + secrets.token_hex(16)))
        require(op['path'] == path and op['body'] == body, 'intent_mismatch')
        self.save()  # Persist the immutable idempotency key, target and version before any send.

    def post(self, s, step):
        op = s['writes'][step]
        return request(self.token, op['path'], op['body'], op['key'])

    def prepare(self, s):
        if 'quote' not in s:
            q = ecs.quotation(self.cfg, self.token)
            require(len(q['shops']) == 1 and len(q['shops'][0]['items']) == 1, 'quote_shape')
            shop = q['shops'][0]
            line = shop['items'][0]
            freight = int(q['freightFee'])
            require(str(shop['shopId']) == self.cfg['MORROW_DEMO_SHOP_ID']
                    and str(line['skuId']) == self.cfg['MORROW_DEMO_SKU_ID'] and line['count'] == 1
                    and int(line['unitPriceFee']) == int(line['itemTotalFee']) == int(q['goodsFee']) == PRICE
                    and int(q['discountFee']) == int(q['pointsFee']) == 0 and freight >= 0
                    and int(q['payableFee']) == PRICE + freight, 'unexpected_quote')
            self.bind(s, 'quote', q['quoteId'])
            s.update(due=PRICE + freight, freight=freight)
            self.save()
        self.intent(s, 'submit', ORDER + 'a/checkout/submit', dict(quoteId=s['quote']))
        for _ in range(2):
            trade = self.post(s, 'submit')
            require(len(trade['orders']) == 1 and trade['status'] == 'PENDING'
                    and int(trade['payableFee']) == int(trade['orders'][0]['payableFee']) == s['due']
                    and str(trade['orders'][0]['shopId']) == self.cfg['MORROW_DEMO_SHOP_ID'], 'trade_mismatch')
            self.bind(s, 'order', trade['orders'][0]['orderId'])
            self.bind(s, 'trade', trade['tradeId'])
            self.bind(s, 'group', trade['paymentGroupId'])
            self.save()
        path = PAY + 'groups/' + s['group']
        group = self.get(path)
        require(group['paymentGroupId'] == s['group'] and group['orderIds'] == [s['order']]
                and group['tradeId'] == s['trade'] and group['currency'] == 'CNY'
                and int(group['payableFee']) == s['due'] and group['status'] in ('PENDING', 'PROCESSING')
                and any(c['code'] == 'ALIPAY' and c['mode'] == 'TEST' and c['enabled'] is True
                        for c in group['channels']), 'test_group_required')
        self.intent(s, 'attempt', path + '/attempts', dict(channel='ALIPAY'))
        for _ in range(2):
            a = self.post(s, 'attempt')
            require(a['mode'] == 'TEST' and a['channel'] == 'ALIPAY'
                    and a['paymentGroupId'] == s['group'], 'test_attempt_required')
            self.bind(s, 'attempt', a['attemptId'])
            self.save()
        self.control(s, 'payment', PAY + 'attempts/' + s['attempt'] + '/test-result')

    def check_control(self, s, step, row):
        paid = step == 'payment'
        require(row['mode'] == 'TEST' and row['currency'] == 'CNY'
                and row['attemptId' if paid else 'refundId'] == s['attempt' if paid else 'refund']
                and int(row['amountFee']) == (s['due'] if paid else PRICE), 'test_control_mismatch')

    def control(self, s, step, path):
        row = self.get(path)
        self.check_control(s, step, row)
        require(row['status'] in ('PENDING', 'PROCESSING'), 'unexpected_provider_state')
        self.intent(s, step, path, dict(outcome='SUCCEEDED', version=int(row['version'])))

    def check_reply(self, s, step, row):
        if step == 'cancel':
            require(str(row['orderId']) == s['order'] and row['paymentGroupId'] == s['group']
                    and row['operationState'] in ('PROCESSING', 'COMPLETED'), 'cancellation_mismatch')
            if row.get('refundId'):
                self.bind(s, 'refund', row['refundId'])
        else:
            self.check_control(s, step, row)
            require(row['status'] == 'SUCCEEDED'
                    and int(row['version']) == s['writes'][step]['body']['version'] + 1,
                    'test_replay_or_version_mismatch')

    def detail(self, s):
        row = self.get(ORDER + 'p/myOrder/order_detail?orderId=' + s['order'])
        require(str(row['orderId']) == s['order'] and row['paymentGroupId'] == s['group']
                and len(row['orderItems']) == 1 and row['orderItems'][0]['count'] == 1
                and str(row['orderItems'][0]['skuId']) == self.cfg['MORROW_DEMO_SKU_ID'], 'order_mismatch')
        return row

    def refund(self, s):
        row = self.get(REFUND + s['refund'])
        require(row['refundId'] == s['refund'] and str(row['orderId']) == s['order']
                and row['currency'] == 'CNY' and row['channel'] == 'ALIPAY'
                and int(row['amountFee']) == PRICE, 'refund_mismatch')
        return row

    def reconcile(self, s, step):
        if step == 'payment':
            a = poll(lambda: self.get(PAY + 'attempts/' + s['attempt']),
                     lambda r: r['status'] == 'SUCCEEDED', 'payment_pending')
            require(a['mode'] == 'TEST' and a['attemptId'] == s['attempt'] and a['channel'] == 'ALIPAY'
                    and a['paymentGroupId'] == s['group'] and int(a['paidFee']) == s['due'], 'paid_mismatch')
            row = poll(lambda: self.detail(s), lambda r: r['status'] == 2 and
                       'CANCEL_PAID' in r['availableActions'], 'paid_order_pending')
            require(int(row['actualTotal']) == s['due'] and row['isPayed'] == 1
                    and int(row['orderItems'][0]['paidGoodsFee']) == PRICE, 'paid_allocation_mismatch')
            return dict(version=int(row['version']), reason='Morrow TEST unshipped cancellation')
        if step == 'cancel':
            # The first response can precede asynchronous refund allocation.
            def cancel():
                row = self.post(s, step)
                self.check_reply(s, step, row)
                return row
            poll(cancel, lambda r: bool(r.get('refundId')), 'refund_id_pending')
            require(cancel().get('refundId') == s['refund'], 'refund_id_changed')
            self.refund(s)
            return None
        result = poll(lambda: self.refund(s), lambda r: r['status'] == 'SUCCEEDED' and
                      r.get('marketingCompensationStatus') in ('NOT_REQUIRED', 'COMPLETED'), 'refund_pending')
        row = poll(lambda: self.detail(s), lambda r: r['status'] == 6, 'closure_pending')
        line = row['orderItems'][0]
        require(int(row['actualTotal']) == s['due'] and int(line['refundedFee']) == PRICE
                and line['refundedQuantity'] == 1, 'refund_ledger_mismatch')
        return dict(orderId=s['order'], refundId=s['refund'], paidFee=s['due'], refundedFee=PRICE,
                    freightFee=s['freight'], marketing=result['marketingCompensationStatus'], closed=True)

    def failure(self, s, step, exc, **extra):
        self.state['errors'].append(dict(slot=s['n'], step=step, error=error(exc), **extra))

    def parallel(self, slots, step, verify=False):
        # Only network requests run in workers. Journal updates belong to the coordinator.
        copies = 1 if verify else 2
        label = step + ('_reconcile' if verify else '')
        jobs = [(s, click) for s in slots for click in range(1, copies+1)]
        gate = threading.Barrier(len(jobs), timeout=10)
        wave = dict(step=label, orders=len(slots), requests=len(jobs), pending=True)
        self.state['waves'].append(wave)
        self.save()

        def invoke(s):
            return self.reconcile(s, step) if verify else self.post(s, step)

        def worker(job):
            gate.wait()
            start = time.perf_counter_ns()
            try:
                row = invoke(job[0])
                return start, time.perf_counter_ns(), row, None
            except Exception as exc:
                return start, time.perf_counter_ns(), None, exc

        with ThreadPoolExecutor(max_workers=len(jobs)) as pool:
            replies = list(pool.map(worker, jobs))
        wave.update(pending=False, failed=0, recovered=0, requestMs=[round((b-a)/1e6,2) for a,b,_,_ in replies],
                    elapsedMs=round((max(r[1] for r in replies)-min(r[0] for r in replies))/1e6, 2),
                    peakInFlight=max(sum(a <= t < b for a,b,_,_ in replies) for t,_,_,_ in replies),
                    peakOrders=max(len({job[0]['n'] for job, (a,b,_,_) in zip(jobs, replies) if a <= t < b})
                                   for t,_,_,_ in replies))
        failed = []
        success = {}

        def accept(s, row):
            if not verify:
                self.check_reply(s, step, row)
            success[s['n']] = row

        for (s, click), (_, _, row, exc) in zip(jobs, replies):
            try:
                if exc is not None:
                    raise exc
                accept(s, row)
            except Exception as problem:
                wave['failed'] += 1
                self.failure(s, label, problem, click=click, wave=len(self.state['waves']))
                failed.append(s)
        self.save()  # Preserve the first concurrent result before serial recovery.
        for s in failed:
            try:
                accept(s, invoke(s))
                wave['recovered'] += 1
            except Exception as exc:
                self.failure(s, label + '_serial', exc)
            self.save()
        return success

    def run(self):
        for wave in self.state['waves']:
            if wave.get('pending'):
                wave.update(pending=False, interrupted=True)
                self.state['errors'].append(dict(step=wave['step'], error='interrupted'))
                self.save()
        if 'stockBefore' not in self.state:
            stock = self.stock()
            require(stock >= len(self.slots), 'insufficient_demo_stock')
            self.state['stockBefore'] = stock
            self.save()
        # Checkout snapshots include availableStock. Quote+submit serially, then race distinct orders.
        for s in self.slots:
            if 'payment' not in s['writes']:
                for phase in ('prepare', 'prepare_serial'):
                    try:
                        self.prepare(s)
                        break
                    except Exception as exc:
                        self.failure(s, phase, exc)
                        self.save()
        for step, after in zip(STEPS, ('cancel', 'refund', 'result')):
            ready = [s for s in self.slots if step in s['writes']
                     and after not in s['writes'] and 'result' not in s]
            if not ready:
                continue
            # A restart replays only the original keys. A known accepted wave only needs reconciliation.
            pending = [s for s in ready if not s['writes'][step].get('accepted')]
            if pending:
                accepted = self.parallel(pending, step)
                for s in pending:
                    if s['n'] in accepted:
                        s['writes'][step]['accepted'] = True
                self.save()
            sent = [s for s in ready if s['writes'][step].get('accepted')]
            if not sent:
                continue
            checked = self.parallel(sent, step, verify=True)
            for s in sent:
                if s['n'] not in checked:
                    continue
                try:
                    if step == 'payment':
                        self.intent(s, 'cancel', ORDER + 'a/orders/' + s['order'] + '/cancel-paid', checked[s['n']])
                    elif step == 'cancel':
                        self.control(s, 'refund', PAY + 'test-refunds/' + s['refund'])
                    else:
                        s['result'] = checked[s['n']]
                except Exception as exc:
                    self.failure(s, after + '_intent', exc)
                self.save()
        if all('result' in s for s in self.slots):
            self.state['stockAfter'] = self.stock()
            self.save()


def summary(state, previous=False):
    results = [s['result'] for s in state['slots'] if 'result' in s]
    peak = {step: max((w.get('peakOrders', 0) for w in state['waves'] if w['step'] == step), default=0)
            for step in STEPS}
    complete = len(results) == state['count']
    passed = complete and not state['errors'] and min(peak.values()) == state['count']
    return dict(mode='TEST', status='PASS' if passed else 'FAIL', previousRun=previous,
                requested=state['count'], closed=len(results), peakOrders=peak,
                stockBefore=state.get('stockBefore'), stockAfter=state.get('stockAfter'),
                paidFee=sum(r['paidFee'] for r in results), refundedFee=sum(r['refundedFee'] for r in results),
                freightFee=sum(r['freightFee'] for r in results), results=results,
                waves=state['waves'], errors=state['errors'])


def main():
    parser = argparse.ArgumentParser(description=__doc__, allow_abbrev=False)
    parser.add_argument('--count', type=int, choices=(1, 2, 3), help='default 3, or resume saved count')
    args = parser.parse_args()
    require(sys.platform == 'linux' and os.geteuid() == 0, 'requires_linux_root')
    import fcntl
    os.umask(0o077)
    require(Path.cwd() == Path('/opt/morrow/releases/59f2c8b-7326eefda193'), 'unexpected_release')
    cfg = demo.settings(ecs.ENV, ecs.RUNTIME)
    ecs.validate(cfg, cfg['MORROW_HOST_IP'])
    demo.fixtures(cfg)
    require((ecs.ENV.parent / 'ecs-stage').read_text().strip() == 'PASS', 'deployment_not_ready')
    with (ecs.RUNTIME / 'trade.lock').open('a') as lock:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        require(not JOURNAL.is_symlink() and (not JOURNAL.exists() or not JOURNAL.stat().st_mode & 0o077),
                'unsafe_journal')
        state = json.loads(JOURNAL.read_text()) if JOURNAL.exists() else initial(args.count or 3)
        require(state['schema'] == 1 and state['count'] in (1, 2, 3)
                and len(state['slots']) == state['count'] and args.count in (None, state['count']),
                'journal_count_mismatch')
        if all('result' in s for s in state['slots']):
            return summary(state, True)

        def save():
            ecs.atomic_private(JOURNAL, json.dumps(state))

        save()
        ecs.inspect_stack()
        token = ecs.login(cfg)
        try:
            Batch(cfg, token, state, save).run()
        except Exception as exc:
            state['errors'].append(dict(step='batch', error=error(exc)))
            save()
        finally:
            try:
                ecs.api('mall4cloud_auth/login_out', {}, token)
            except Exception as exc:
                state['errors'].append(dict(step='logout', error=error(exc)))
                save()
        return summary(state)


if __name__ == '__main__':
    try:
        report = main()
    except Exception as exc:
        report = dict(status='FAIL', error=error(exc))
    print(json.dumps(report), flush=True)
    sys.exit(0 if report['status'] == 'PASS' else 1)
