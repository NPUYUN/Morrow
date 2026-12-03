"""Exercise one synthetic order through TEST payment, fulfillment, reviews and a cancelled aftersale."""
import argparse
import json
import re
import time
import uuid
from datetime import datetime, timezone
from pathlib import Path
from urllib.error import HTTPError
from urllib.parse import urlencode
from urllib.request import Request, urlopen

ROOT = Path(__file__).resolve().parents[3]
RUNTIME = ROOT / 'infra/local/.runtime'


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--resume', action='store_true')
    parser.add_argument('--paid-aftersale-only', action='store_true', help='Record the known delivery-type blocker and verify only the paid-order aftersale path.')
    parser.add_argument('--verify-restored', action='store_true')
    parser.add_argument('--run-name', default='fulfillment', help='Separate journal name; existing runs remain resumable.')
    args = parser.parse_args()
    if not re.fullmatch(r'[a-z][a-z0-9-]{0,47}', args.run_name):
        parser.error('run-name must be a short lowercase journal name')
    config = {}
    for env_file in [ROOT / '.env.example', ROOT / '.env']:
        for line in env_file.read_text(encoding='utf-8-sig').splitlines():
            if '=' in line and not line.lstrip().startswith('#'):
                key, value = line.split('=', 1)
                config[key.strip()] = value.strip().strip('"').strip("'")
    state_path, report_path = RUNTIME / (args.run_name + '-state.json'), RUNTIME / (args.run_name + '-report.json')
    if state_path.exists() and not (args.resume or args.verify_restored):
        raise SystemExit('Existing synthetic run retained; use --resume rather than creating another order.')
    state = json.loads(state_path.read_text(encoding='utf-8')) if state_path.exists() else {'intents': {}}
    report = json.loads(report_path.read_text(encoding='utf-8')) if args.verify_restored and report_path.exists() else {
        'time': datetime.now(timezone.utc).isoformat(), 'result': 'running', 'checks': [], 'requests': [], 'cleanup': {}}
    tokens = []
    consumer = merchant = ''
    proxy = 'http://127.0.0.1:5180/api'
    merchant_proxy = 'http://127.0.0.1:5181/api'
    sku_id, spu_id = config['MORROW_DEMO_SKU_ID'], config['MORROW_DEMO_SPU_ID']

    def save_state():
        state_path.write_text(json.dumps(state, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')

    def check(name, condition):
        report['checks'].append({'name': name, 'passed': bool(condition)})
        if not condition:
            raise RuntimeError(name)

    def call(name, method, path, body=None, token='', key=None, base=proxy, expected=200):
        headers = {'Content-Type': 'application/json', 'locale': 'zh_CN'}
        if token:
            headers['Authorization'] = token
        if key:
            headers['Idempotency-Key'] = key
        request = Request(base + path, headers=headers, method=method,
                          data=None if body is None else json.dumps(body, ensure_ascii=False).encode('utf-8'))
        try:
            response = urlopen(request, timeout=30)
        except HTTPError as error:
            response = error
        with response:
            status, value = response.status, json.load(response)
        report['requests'].append({'name': name, 'method': method, 'path': path, 'status': status,
                                   'code': value.get('code'), 'requestId': value.get('requestId')})
        if status != expected or (expected == 200 and value.get('code') != '00000'):
            report['failure'] = {'name': name, 'status': status, 'code': value.get('code'),
                                 'operationState': (value.get('details') or {}).get('operationState')}
            if not path.endswith('/ua/login'):
                (RUNTIME / 'fulfillment-failed-response.json').write_text(json.dumps(value, ensure_ascii=False, indent=2), encoding='utf-8')
        check(name + ':http', status == expected)
        if expected == 200:
            check(name + ':envelope', value.get('code') == '00000' and bool(value.get('requestId')))
        return value

    def login(prefix, role, base=proxy):
        principal = config[prefix + ('_PHONE' if role == 0 else '_SHOP_USERNAME')]
        password = config[prefix + ('_PASSWORD' if role == 0 else '_SHOP_PASSWORD')]
        value = call('login-' + prefix, 'POST', '/mall4cloud_auth/ua/login',
                     {'principal': principal, 'credentials': password, 'sysType': role}, base=base)['data']
        check('login-role', value['sysType'] == role)
        tokens.append((value['accessToken'], base))
        return value['accessToken']

    def intent(name, body):
        if name not in state['intents']:
            state['intents'][name] = {'key': str(uuid.uuid4()), 'body': body}
            save_state()
        return state['intents'][name]

    def write(name, method, path, body, token, base=proxy):
        value = intent(name, body)
        return call(name, method, path, value['body'], token, value['key'], base)['data']

    def order():
        return call('order-read', 'GET', '/mall4cloud_order/p/myOrder/order_detail?' + urlencode({'orderId': state['orderId']}), token=consumer)['data']

    def inventory():
        value = call('inventory-read', 'GET', '/mall4cloud_product/m/inventory/page?' + urlencode({'pageNum': 1, 'pageSize': 100, 'spuId': spu_id}), token=merchant, base=merchant_proxy)['data']
        return next(row for row in value['list'] if row['skuId'] == sku_id)

    def poll(name, read, accept, timeout=60):
        end = time.monotonic() + timeout
        while True:
            value = read()
            if accept(value):
                check(name, True)
                return value
            if time.monotonic() >= end:
                check(name, False)
            time.sleep(1)

    try:
        check('synthetic-environment', config['MORROW_TEST_PHONE'].startswith('199') and sku_id == '9910000000012' and spu_id == '9910000000011')
        check('saved-payment-disabled', config.get('MORROW_PAYMENT_ADAPTER') == 'disabled')
        consumer = login('MORROW_TEST', 0)
        if args.verify_restored:
            if report['result'] == 'running':
                report['result'] = 'not-run'
            report['cleanup']['paymentDisabledRestored'] = False
            manifest = json.loads((RUNTIME / 'backend-pids.json').read_text(encoding='utf-8-sig'))
            check('baseline-payment-profile', manifest['mall4cloud-payment'].get('runtimeProfile', 'local') == 'local')
            if state.get('groupId'):
                group = call('restored-payment-group', 'GET', '/mall4cloud_payment/a/payment/groups/' + state['groupId'], token=consumer)['data']
                check('restored-payment-channels-disabled', bool(group['channels']) and all(not channel['enabled'] for channel in group['channels']))
            report['cleanup']['paymentDisabledRestored'] = True
            report['restorationResult'] = 'passed'
        else:
            merchant = login('MORROW_DEMO', 1, merchant_proxy)
            other_consumer = login('MORROW_DEMO', 0)
            other_merchant = login('MORROW_TEST', 1, merchant_proxy)
            if 'stockBefore' not in state:
                state['stockBefore'] = inventory()
                save_state()
            rows = call('cart-read', 'GET', '/mall4cloud_product/a/shop_cart/info', token=consumer)['data']
            cart = [row for shop in rows['shopCarts'] for row in shop['shopCartItem']]
            if not state.get('quoteId'):
                check('test-cart-empty', not cart)
                call('add-one-synthetic-item', 'POST', '/mall4cloud_product/a/shop_cart/change_item', {'spuId': spu_id, 'skuId': sku_id, 'count': 1}, consumer)
                value = call('cart-after-add', 'GET', '/mall4cloud_product/a/shop_cart/info', token=consumer)['data']
                own = [row for shop in value['shopCarts'] for row in shop['shopCartItem'] if row['skuId'] == sku_id]
                check('one-synthetic-cart-item', len(own) == 1 and own[0]['count'] == 1)
                state['cartItemId'] = own[0]['cartItemId']; save_state()
                addresses = call('owned-addresses', 'GET', '/mall4cloud_user/user_addr/list', token=consumer)['data']
                quote = call('quote-one-item', 'POST', '/mall4cloud_order/a/checkout/quote', {'cartItemIds': [state['cartItemId']], 'addressId': addresses[0]['addrId']}, consumer)['data']
                state['quoteId'] = quote['quoteId']; save_state()
            if not state.get('orderId'):
                trade = write('submit-one-order', 'POST', '/mall4cloud_order/a/checkout/submit', {'quoteId': state['quoteId']}, consumer)
                check('one-suborder', len(trade['orders']) == 1)
                state.update(orderId=trade['orders'][0]['orderId'], groupId=trade['paymentGroupId']); save_state()
            report['orderId'], report['paymentGroupId'] = state['orderId'], state['groupId']
            group_path = '/mall4cloud_payment/a/payment/groups/' + state['groupId']
            group = call('payment-group', 'GET', group_path, token=consumer)['data']
            enabled = [row for row in group['channels'] if row['enabled']]
            check('only-test-payment-channel', (args.resume and group['status'] == 'SUCCEEDED' and not enabled) or (len(enabled) == 1 and enabled[0]['code'] == 'ALIPAY' and enabled[0]['mode'] == 'TEST'))
            if group['status'] != 'SUCCEEDED':
                attempt = write('test-payment-attempt', 'POST', group_path + '/attempts', {'channel': 'ALIPAY'}, consumer)
                state['attemptId'] = attempt['attemptId']; save_state()
                poll('test-attempt-succeeded', lambda: call('query-test-attempt', 'GET', '/mall4cloud_payment/a/payment/attempts/' + state['attemptId'], token=consumer)['data'], lambda row: row['status'] == 'SUCCEEDED')
            group = poll('payment-group-authoritative-success', lambda: call('query-payment-group', 'GET', group_path, token=consumer)['data'], lambda row: row['status'] == 'SUCCEEDED')
            check('retained-paid-attempt-id', bool(state.get('attemptId')))
            if state.get('attemptId'):
                fact = call('saved-test-payment-fact', 'GET', '/mall4cloud_payment/a/payment/attempts/' + state['attemptId'], token=consumer)['data']
                check('payment-fact-is-test', fact['mode'] == 'TEST' and fact['status'] == 'SUCCEEDED' and fact['paidFee'] == group['payableFee'])
                report['paymentMode'] = fact['mode']
            current = poll('paid-order-observed', order, lambda row: row['status'] in [2, 3, 5])
            check('paid-amount-matches-group', current['actualTotal'] == group['payableFee'])
            if 'restock-one-consumed-test-unit' not in state['intents']:
                poll('paid-stock-consumed', inventory, lambda row: row['actualStock'] == state['stockBefore']['actualStock'] - 1 and row['reservedStock'] == state['stockBefore']['reservedStock'])
            denied = call('other-merchant-route-blocked', 'GET', '/mall4cloud_order/m/order/order_info/' + state['orderId'], token=other_merchant, base=merchant_proxy, expected=403)
            check('other-merchant-forbidden', denied['code'] == 'FORBIDDEN')
            if args.paid_aftersale_only:
                check('paid-aftersale-only-scope', current['status'] in [2, 3, 5])
                report['scope'] = 'Explicit paid-aftersale-only run; no inference from omitted consumer deliveryType'
                report['unverifiedStages'] = ['shipping', 'logistics', 'receipt', 'main-review', 'append-review']
            else:
                if current['status'] == 2:
                    merchant_order = call('merchant-paid-order', 'GET', '/mall4cloud_order/m/order/order_info/' + state['orderId'], token=merchant, base=merchant_proxy)['data']
                    shipment = write('ship-test-order', 'POST', '/mall4cloud_order/m/order/delivery', {'orderId': state['orderId'], 'carrierCode': 'MORROW_LOCAL_TEST', 'trackingNumber': 'MORROWTEST' + ''.join(c for c in state['orderId'] if c.isdigit()).zfill(12)[-12:], 'version': merchant_order['version']}, merchant, merchant_proxy)
                    check('test-shipment-mode', shipment['status'] == 3 and shipment['logistics']['mode'] == 'TEST')
                if 'ship-test-order' in state['intents']:
                    same = write('ship-test-order', 'POST', '/mall4cloud_order/m/order/delivery', {}, merchant, merchant_proxy)
                    check('same-shipment-replay', same['orderId'] == state['orderId'] and same['status'] == 3)
                logistics_path = '/mall4cloud_order/a/orders/' + state['orderId'] + '/logistics'
                logistics = call('owned-test-logistics', 'GET', logistics_path, token=consumer)['data']
                check('logistics-no-fake-events', logistics['mode'] == 'TEST' and logistics['status'] == 'CREATED' and logistics['events'] == [])
                call('other-consumer-logistics-hidden', 'GET', logistics_path, token=other_consumer, expected=404)
                current = order()
                if current['status'] == 3 or 'confirm-receipt' in state['intents']:
                    current = write('confirm-receipt', 'PUT', '/mall4cloud_order/p/myOrder/receipt/' + state['orderId'], {'version': current['version']}, consumer)
                    check('receipt-completed-order', current['status'] == 5)
                    replay = write('confirm-receipt', 'PUT', '/mall4cloud_order/p/myOrder/receipt/' + state['orderId'], {}, consumer)
                    check('same-receipt-replay', replay['orderId'] == current['orderId'] and replay['status'] == 5)
                current = order(); item = current['orderItems'][0]
                review = write('main-review', 'POST', '/mall4cloud_product/a/reviews', {'orderItemId': item['orderItemId'], 'rating': 5, 'content': '本机合成订单的接口联调记录，不代表真实购买体验。', 'imageFileIds': [], 'anonymous': True}, consumer)
                state['reviewId'] = review['reviewId']; save_state(); report['reviewId'] = review['reviewId']
                check('review-private-pending', review['status'] == 'PENDING' and review['orderItemId'] == item['orderItemId'])
                replay = write('main-review', 'POST', '/mall4cloud_product/a/reviews', {}, consumer)
                check('same-main-review-replay', replay['reviewId'] == review['reviewId'])
                if review['canAppend'] or 'append-review' in state['intents']:
                    appended = write('append-review', 'POST', '/mall4cloud_product/a/reviews/' + review['reviewId'] + '/append', {'content': '合成订单追评联调，验证仅追加一次。', 'imageFileIds': [], 'version': review['version']}, consumer)
                    check('append-review-saved', bool(appended['appendContent']) and not appended['canAppend'])
                    same = write('append-review', 'POST', '/mall4cloud_product/a/reviews/' + review['reviewId'] + '/append', {}, consumer)
                    check('same-append-review-replay', same['reviewId'] == appended['reviewId'] and same['version'] == appended['version'])
                public = call('pending-review-not-public', 'GET', '/mall4cloud_product/ua/spu/' + spu_id + '/reviews?pageNum=1&pageSize=100')['data']
                check('pending-review-hidden', all(row['reviewId'] != review['reviewId'] for row in public['list']))
            current = order(); item = current['orderItems'][0]
            application = write('apply-aftersale', 'POST', '/mall4cloud_order/a/aftersales', {'orderId': state['orderId'], 'items': [{'orderItemId': item['orderItemId'], 'quantity': 1, 'refundGoodsFee': item['refundableFee']}], 'type': 'REFUND_ONLY', 'reasonCode': 'OTHER', 'description': '本机合成订单售后申请与撤回联调，不发起退款。', 'refundFreightFee': 0, 'evidenceFileIds': [], 'version': current['version']}, consumer)
            state['aftersaleId'] = application['aftersaleId']; save_state(); report['aftersaleId'] = application['aftersaleId']
            same = write('apply-aftersale', 'POST', '/mall4cloud_order/a/aftersales', {}, consumer)
            check('same-aftersale-application-replay', same['aftersaleId'] == application['aftersaleId'])
            latest_application = call('current-owned-aftersale', 'GET', '/mall4cloud_order/a/aftersales/' + application['aftersaleId'], token=consumer)['data']
            check('owned-aftersale-order', latest_application['orderId'] == state['orderId'])
            if latest_application['status'] == 'PENDING_REVIEW':
                reserved = order()['orderItems'][0]
                check('aftersale-reserves-quantity', reserved['refundableQuantity'] == 0)
            call('other-consumer-aftersale-hidden', 'GET', '/mall4cloud_order/a/aftersales/' + application['aftersaleId'], token=other_consumer, expected=404)
            closed = write('cancel-aftersale', 'POST', '/mall4cloud_order/a/aftersales/' + application['aftersaleId'] + '/cancel', {'version': application['version'], 'reason': '合成联调完成，撤回申请'}, consumer)
            check('aftersale-closed-without-refund', closed['status'] == 'CLOSED' and closed['refundId'] is None)
            same = write('cancel-aftersale', 'POST', '/mall4cloud_order/a/aftersales/' + application['aftersaleId'] + '/cancel', {}, consumer)
            check('same-aftersale-cancellation-replay', same['status'] == 'CLOSED' and same['aftersaleId'] == closed['aftersaleId'])
            restored = order()['orderItems'][0]
            check('aftersale-reservation-released', restored['refundableQuantity'] == 1 and restored['refundableFee'] == item['paidGoodsFee'])
            stock = inventory()
            write('restock-one-consumed-test-unit', 'POST', '/mall4cloud_product/m/inventory/adjustments', {'skuId': sku_id, 'delta': 1, 'kind': 'REPLENISH', 'reason': '回补本次合成订单消耗的一件测试库存', 'version': stock['version']}, merchant, merchant_proxy)
            final_stock = inventory()
            check('inventory-restored-by-ledger', all(final_stock[key] == state['stockBefore'][key] for key in ['actualStock', 'reservedStock', 'availableStock']))
            state['completed'] = not args.paid_aftersale_only; state['paidAftersaleChecked'] = True; save_state()
            report['cleanup'].update(stockRestored=True, aftersaleClosed=True, auditRecordsRetained=True)
            report['result'] = 'partial' if args.paid_aftersale_only else 'passed'
    except Exception as error:
        report['result'] = 'failed'; report['errorType'] = type(error).__name__
        if isinstance(error, KeyError):
            report['missingField'] = str(error.args[0])
        if args.verify_restored:
            report['restorationResult'] = 'failed'
    finally:
        if consumer and not args.verify_restored and state.get('aftersaleId') and not report['cleanup'].get('aftersaleClosed'):
            try:
                path = '/mall4cloud_order/a/aftersales/' + state['aftersaleId']
                application = call('cleanup-aftersale-read', 'GET', path, token=consumer)['data']
                if application['status'] == 'PENDING_REVIEW' and application.get('refundId') is None:
                    application = write('cancel-aftersale', 'POST', path + '/cancel', {'version': application['version'], 'reason': '合成联调完成，撤回申请'}, consumer)
                report['cleanup']['aftersaleClosed'] = application['status'] == 'CLOSED'
            except Exception:
                report['cleanup']['aftersaleClosed'] = False
        if consumer and merchant and not args.verify_restored and state.get('orderId') and not report['cleanup'].get('stockRestored'):
            try:
                current = order()
                if current['status'] == 1 and 'test-payment-attempt' not in state['intents']:
                    write('cleanup-cancel-unpaid', 'PUT', '/mall4cloud_order/p/myOrder/cancel/' + state['orderId'], {'version': current['version'], 'reason': '合成联调未进入付款，取消测试订单'}, consumer)
                    report['cleanup']['unpaidOrderCancelled'] = True
                    poll('unpaid-reservation-released', inventory, lambda row: row['reservedStock'] == state['stockBefore']['reservedStock'])
                stock = inventory()
                before = state['stockBefore']
                if current['status'] in [2, 3, 5] and stock['actualStock'] == before['actualStock'] - 1 and stock['reservedStock'] == before['reservedStock']:
                    write('restock-one-consumed-test-unit', 'POST', '/mall4cloud_product/m/inventory/adjustments', {'skuId': sku_id, 'delta': 1, 'kind': 'REPLENISH', 'reason': '回补本次合成订单消耗的一件测试库存', 'version': stock['version']}, merchant, merchant_proxy)
                final_stock = inventory()
                report['cleanup']['stockRestored'] = all(final_stock[key] == before[key] for key in ['actualStock', 'reservedStock', 'availableStock'])
            except Exception:
                report['cleanup']['stockRestored'] = False
        if consumer and not args.verify_restored:
            try:
                cart = call('cleanup-cart-read', 'GET', '/mall4cloud_product/a/shop_cart/info', token=consumer)['data']
                own = [row['cartItemId'] for shop in cart['shopCarts'] for row in shop['shopCartItem'] if row['cartItemId'] == state.get('cartItemId')]
                if own and state.get('orderId'):
                    call('cleanup-own-cart-row', 'DELETE', '/mall4cloud_product/a/shop_cart/delete_item', own, consumer)
                report['cleanup']['cartRestored'] = not [row for shop in call('cleanup-cart-check', 'GET', '/mall4cloud_product/a/shop_cart/info', token=consumer)['data']['shopCarts'] for row in shop['shopCartItem']]
            except Exception:
                report['cleanup']['cartRestored'] = False
            if not report['cleanup'].get('cartRestored'):
                report['result'] = 'failed'
        if not args.verify_restored and any(value is False for value in report['cleanup'].values()):
            report['result'] = 'failed'
        for token, base in tokens:
            try:
                call('logout-test-session', 'POST', '/mall4cloud_auth/login_out', {}, token, base=base)
            except Exception:
                report['cleanup']['sessionLogoutFailed'] = True
                report['result'] = 'failed'
        report_path.write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    print(json.dumps({'result': report['result'], 'assertions': len(report['checks']), 'failure': report.get('failure'),
                      'orderId': state.get('orderId'), 'cleanup': report['cleanup']}, ensure_ascii=False))
    if args.verify_restored:
        return 0 if report.get('restorationResult') == 'passed' else 1
    return 0 if report['result'] in ['passed', 'partial'] else 1


if __name__ == '__main__':
    raise SystemExit(main())
