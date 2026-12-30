"""A single resumable TEST order, payment and unshipped cancellation. Never submits a second trade."""
import argparse
import json
import os
from pathlib import Path
import re
import secrets
import sys
import time

from ecs_runtime import ENV, RUNTIME, api, atomic_private, check, inspect_stack, login, quotation, read_settings, validate

PAYMENT = 'mall4cloud_payment/a/payment/'
ORDERS = 'mall4cloud_order/'
JOURNAL = RUNTIME / 'ecs-test-intent.json'


def identifier(value):
    result = str(value)
    check(re.fullmatch(r'[a-zA-Z0-9_-]{1,128}',result) and value is not None, 'Invalid transaction ID')
    return result


def wait_for(read, complete, label):
    for _ in range(40):
        row = read()
        if complete(row):
            return row
        time.sleep(1)
    raise RuntimeError(label+' still pending; resume with the same journal')


def run(cfg, token, state, save):
    def get(path):
        return api(path,token=token)

    def post(label,path,body):
        entry = state.setdefault('writes',{}).setdefault(label,{
            'path':path, 'key':'ecs-'+secrets.token_hex(16), 'body':body})
        check(entry['path']==path, 'Original transaction target changed')
        save()
        return api(path,entry['body'],token,entry['key'])

    def complete_test(label,path,amount):
        current = get(path)
        check(current['mode']=='TEST' and current['currency']=='CNY' and int(current['amountFee'])==amount,
              'Different channel or unexpected amount')
        if current['status']=='SUCCEEDED':
            return
        check(current['status'] in ('PENDING','PROCESSING'), 'Unresolved or closed TEST intent: '+label)
        response = post(label,path,dict(outcome='SUCCEEDED',version=current['version']))
        check(response['status']=='SUCCEEDED' and response['mode']=='TEST','Unexpected TEST result')

    if 'quote' not in state:
        q = quotation(cfg,token)
        check(len(q['shops'])==1 and len(q['shops'][0]['items'])==1, 'Expected one demonstration item')
        item = q['shops'][0]['items'][0]
        check(str(item['skuId'])==cfg['MORROW_DEMO_SKU_ID'] and item['count']==1, 'Unexpected demo item')
        due,freight = int(q['payableFee']),int(q['freightFee'])
        check(0<=freight<due and due-freight==int(q['goodsFee'])-int(q['discountFee'])-int(q['pointsFee']),
              'Quote allocation error')
        state['quote'] = dict(quoteId=q['quoteId'],due=due,goods=due-freight)
        save()
    q = state['quote']
    if 'order' not in state:
        trade = post('submit',ORDERS+'a/checkout/submit',{'quoteId':q['quoteId']})
        check(len(trade['orders'])==1 and int(trade['payableFee'])==q['due'], 'Trade allocation mismatch')
        state.update(order=identifier(trade['orders'][0]['orderId']),group=identifier(trade['paymentGroupId']))
        save()
    group_path = PAYMENT+'groups/'+state['group']
    order_path = ORDERS+'p/myOrder/order_detail?orderId='+state['order']
    if 'attempt' not in state:
        group = get(group_path)
        check(int(group['payableFee'])==q['due'] and group['currency']=='CNY' and any(
            ch['enabled'] is True and ch['mode']=='TEST' and ch['code']=='ALIPAY'
            for ch in group['channels']), 'Explicit TEST channel required')
        a = post('attempt',group_path+'/attempts',{'channel':'ALIPAY'})
        check(a['mode']=='TEST' and a['paymentGroupId']==state['group'], 'Unexpected provider or group')
        state['attempt'] = identifier(a['attemptId'])
        save()
    if 'cancel' not in state.get('writes',{}):
        path = PAYMENT+'attempts/'+state['attempt']
        complete_test('payment',path+'/test-result',q['due'])
        paid = wait_for(lambda:get(path),lambda r:r['status']=='SUCCEEDED','payment')
        check(int(paid['paidFee'])==q['due'] and paid['mode']=='TEST','Incorrect paid amount')
        order = wait_for(lambda:get(order_path),lambda r:r['status']==2 and
                         'CANCEL_PAID' in r['availableActions'],'paid order')
        state['cancelVersion'] = order['version']
        save()
    if 'refund' not in state:
        def cancel():
            return post('cancel',ORDERS+'a/orders/'+state['order']+'/cancel-paid',
                        dict(version=state['cancelVersion'],reason='课程 TEST 未发货原单退款验证'))
        result = wait_for(cancel,lambda r:bool(r.get('refundId')),'cancellation')
        check(str(result['orderId'])==state['order'],'Incorrect cancellation')
        state['refund'] = identifier(result['refundId'])
        save()
    refund_path = 'mall4cloud_payment/a/refunds/'+state['refund']
    refund = get(refund_path)
    # The existing business rule refunds the allocated goods amount, excluding shipping.
    check(str(refund['orderId'])==state['order'] and int(refund['amountFee'])==q['goods'],
          'Unexpected refund allocation')
    if refund['status']!='SUCCEEDED':
        complete_test('refund',PAYMENT+'test-refunds/'+state['refund'],q['goods'])
    result = wait_for(lambda:get(refund_path),lambda r:r['status']=='SUCCEEDED' and
                      r.get('marketingCompensationStatus') in ('NOT_REQUIRED','COMPLETED'),'refund')
    wait_for(lambda:get(order_path),lambda r:r['status']==6,'order closure')
    check(int(result['amountFee'])==q['goods'],'Unexpected final refund')
    state['result'] = dict(status='PASS',mode='TEST',orderId=state['order'],refundId=state['refund'],
                           paidFee=q['due'],refundedFee=q['goods'],freightFee=q['due']-q['goods'],
                           marketing=result['marketingCompensationStatus'],closed=True)
    save()
    return state['result']


def main():
    import fcntl
    p = argparse.ArgumentParser(description=__doc__, allow_abbrev=False)
    p.add_argument('--test-only',action='store_true',required=True)
    p.parse_args()
    check(sys.platform=='linux' and os.geteuid()==0, 'Requires the dedicated Linux instance')
    os.umask(0o077)
    cfg = read_settings(ENV)
    validate(cfg,cfg['MORROW_HOST_IP'])
    check((ENV.parent/'ecs-stage').read_text().strip()=='PASS','Initial checks must succeed first')
    with (RUNTIME/'trade.lock').open('a') as lock:
        fcntl.flock(lock,fcntl.LOCK_EX|fcntl.LOCK_NB)
        state = json.loads(JOURNAL.read_text()) if JOURNAL.exists() else {}
        if 'result' in state:
            print(json.dumps(dict(state['result'],previousRun=True)))
            return
        inspect_stack()
        token = login(cfg)
        try:
            result = run(cfg, token, state, lambda:atomic_private(JOURNAL,json.dumps(state)))
            print(json.dumps(result))
        finally:
            api('mall4cloud_auth/login_out',{},token)


if __name__=='__main__':
    try:
        main()
    except RuntimeError as e:
        raise SystemExit(str(e)) from None
    except Exception as e:
        raise SystemExit('TEST trade stopped: '+type(e).__name__+'; preserve the original journal') from None
