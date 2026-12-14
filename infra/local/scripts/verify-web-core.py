"""Verify local Web proxies and an optional unpaid-order lifecycle using synthetic accounts."""
import argparse
import json
import time
import uuid
from datetime import datetime, timezone
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import Request, urlopen


ROOT = Path(__file__).resolve().parents[3]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--exercise-order', action='store_true', help='Create and cancel one unpaid order for the synthetic test consumer; retain its audit record.')
    parser.add_argument('--output', default='infra/local/.runtime/web-core-verification.json')
    args = parser.parse_args()
    config = {}
    for line in (ROOT / '.env').read_text(encoding='utf-8-sig').splitlines():
        if '=' in line and not line.lstrip().startswith('#'):
            key, value = line.split('=', 1)
            config[key.strip()] = value.strip()
    report = {'time': datetime.now(timezone.utc).isoformat(), 'exerciseOrder': args.exercise_order,
              'checks': [], 'requests': [], 'cleanup': {}, 'result': 'running'}
    tokens = []
    created_order = None
    cart_item = None
    cancel_body = None
    cancel_key = str(uuid.uuid4())
    consumer = ''
    stock_before = None
    proxy = 'http://127.0.0.1:5180/api'
    merchant_proxy = 'http://127.0.0.1:5181/api'
    sku_id = config['MORROW_DEMO_SKU_ID']
    spu_id = config['MORROW_DEMO_SPU_ID']

    def check(name, condition):
        report['checks'].append({'name': name, 'passed': bool(condition)})
        if not condition:
            raise RuntimeError(name)

    def call(name, method, path, body=None, token='', key=None, expected=200, base=proxy):
        headers = {'Content-Type': 'application/json', 'locale': 'zh_CN'}
        if token:
            headers['Authorization'] = token
        if key:
            headers['Idempotency-Key'] = key
        payload = None if body is None else json.dumps(body, ensure_ascii=False).encode('utf-8')
        request = Request(base + path, data=payload, headers=headers, method=method)
        try:
            with urlopen(request, timeout=25) as response:
                status, content = response.status, response.read()
        except HTTPError as error:
            status, content = error.code, error.read()
        data = json.loads(content)
        report['requests'].append({'name': name, 'method': method, 'path': path,
                                   'httpStatus': status, 'code': data.get('code'), 'requestId': data.get('requestId')})
        check(name + ':http', status == expected)
        if expected == 200:
            check(name + ':envelope', data.get('code') == '00000' and isinstance(data.get('requestId'), str)
                  and isinstance(data.get('serverTime'), str) and 'data' in data)
        return data

    def login(name, principal, password, role, base=proxy):
        value = call(name, 'POST', '/mall4cloud_auth/ua/login',
                     {'principal': principal, 'credentials': password, 'sysType': role}, base=base)['data']
        check(name + ':identity', value.get('sysType') == role and isinstance(value.get('accessToken'), str))
        tokens.append((value['accessToken'], base))
        return value['accessToken']

    def cart_rows(value):
        return [row for shop in value['shopCarts'] for row in shop['shopCartItem']]

    def inventory(token):
        value = call('merchant-stock', 'GET', '/mall4cloud_product/m/inventory/page?pageNum=1&pageSize=100&spuId=' + spu_id,
                     token=token, base=merchant_proxy)['data']
        return next(row for row in value['list'] if row['skuId'] == sku_id)

    try:
        check('synthetic-test-principal', config['MORROW_TEST_PHONE'].startswith('199'))
        check('payment-adapter-disabled', config.get('MORROW_PAYMENT_ADAPTER', 'disabled') == 'disabled')
        call('public-categories', 'GET', '/mall4cloud_product/ua/category/shop_category_list?shopId=0')
        search = call('public-search', 'GET', '/mall4cloud_search/ua/search/simple_page?pageNum=1&pageSize=20')['data']
        check('search-has-seeded-products', search['total'] >= 1)
        product = call('product-detail', 'GET', '/mall4cloud_product/ua/spu/prod_info?spuId=' + spu_id)['data']
        check('product-string-id-and-sale-state', product['spuId'] == spu_id and product['saleStatus'] == 'ON_SALE')
        consumer = login('consumer-login', config['MORROW_TEST_PHONE'], config['MORROW_TEST_PASSWORD'], 0)
        initial_cart = call('cart-read', 'GET', '/mall4cloud_product/a/shop_cart/info', token=consumer)['data']
        addresses = call('address-read', 'GET', '/mall4cloud_user/user_addr/list', token=consumer)['data']
        check('address-owned-string-id', bool(addresses) and isinstance(addresses[0]['addrId'], str))
        merchant = login('merchant-login', config['MORROW_DEMO_SHOP_USERNAME'], config['MORROW_DEMO_SHOP_PASSWORD'], 1, merchant_proxy)
        stock_before = inventory(merchant)
        check('inventory-has-stock', stock_before['availableStock'] >= 1)
        denial = call('consumer-cannot-read-merchant-stock', 'GET', '/mall4cloud_product/m/inventory/page', token=consumer, expected=403)
        check('consumer-stock-denied', denial.get('code') == 'FORBIDDEN')

        if args.exercise_order:
            check('test-cart-starts-empty', not cart_rows(initial_cart))
            call('cart-add-once', 'POST', '/mall4cloud_product/a/shop_cart/change_item',
                 {'spuId': spu_id, 'skuId': sku_id, 'count': 1}, consumer)
            current_cart = call('cart-after-add', 'GET', '/mall4cloud_product/a/shop_cart/info', token=consumer)['data']
            matches = [row for row in cart_rows(current_cart) if row['skuId'] == sku_id]
            check('cart-add-observed', len(matches) == 1 and matches[0]['count'] == 1 and matches[0]['available'] is True)
            cart_item = matches[0]['cartItemId']
            for selected in (0, 1):
                call('cart-selection-' + str(selected), 'POST', '/mall4cloud_product/a/shop_cart/check_items',
                     [{'shopCartItemId': cart_item, 'isChecked': selected}], consumer)
            quote = call('cart-quote', 'POST', '/mall4cloud_order/a/checkout/quote',
                         {'cartItemIds': [cart_item], 'addressId': addresses[0]['addrId']}, consumer)['data']
            report['quoteId'] = quote['quoteId']
            check('quote-authoritative-fees', isinstance(quote['payableFee'], int) and quote['payableFee'] > 0)
            submission_key = str(uuid.uuid4())
            trade = call('submit-once', 'POST', '/mall4cloud_order/a/checkout/submit',
                         {'quoteId': quote['quoteId']}, consumer, submission_key)['data']
            check('one-order-with-string-id', len(trade['orders']) == 1 and isinstance(trade['orders'][0]['orderId'], str))
            created_order = trade['orders'][0]['orderId']
            report['createdOrderId'] = created_order
            recovered = call('recover-submit', 'GET', '/mall4cloud_order/a/checkout/quotes/' + quote['quoteId'], token=consumer)['data']
            check('submission-recovery-same-order', recovered['status'] == 'SUBMITTED' and recovered['trade']['orders'][0]['orderId'] == created_order)
            order = call('order-detail', 'GET', '/mall4cloud_order/p/myOrder/order_detail?orderId=' + created_order, token=consumer)['data']
            check('unpaid-order-action', order['status'] == 1 and 'CANCEL_UNPAID' in order['availableActions'])
            reserved = inventory(merchant)
            check('order-reserves-one-unit', reserved['reservedStock'] == stock_before['reservedStock'] + 1
                  and reserved['availableStock'] == stock_before['availableStock'] - 1
                  and reserved['actualStock'] == stock_before['actualStock'])
            group = call('payment-read-only', 'GET', '/mall4cloud_payment/a/payment/groups/' + trade['paymentGroupId'], token=consumer)['data']
            check('payment-not-enabled', not any(channel['enabled'] for channel in group['channels']))
            owner = login('other-consumer-login', config['MORROW_DEMO_PHONE'], config['MORROW_DEMO_PASSWORD'], 0)
            denied = call('other-consumer-order-denied', 'GET', '/mall4cloud_order/p/myOrder/order_detail?orderId=' + created_order,
                          token=owner, expected=404)
            check('other-owner-not-found', denied.get('code') == 'NOT_FOUND')
            cancel_body = {'version': order['version'], 'reason': '本机前端接入验证：取消未付款测试订单'}
            call('cancel-unpaid-order', 'PUT', '/mall4cloud_order/p/myOrder/cancel/' + created_order, cancel_body, consumer, cancel_key)
            final_order = call('order-after-cancel', 'GET', '/mall4cloud_order/p/myOrder/order_detail?orderId=' + created_order, token=consumer)['data']
            check('cancel-confirmed', final_order['status'] == 6)
            report['cleanup']['orderClosed'] = True
            for attempt in range(30):
                current_stock = inventory(merchant)
                if all(current_stock[key] == stock_before[key] for key in ('availableStock', 'actualStock', 'reservedStock')):
                    report['cleanup']['stockRestored'] = True
                    break
                time.sleep(1)
            check('mq-stock-restored', report['cleanup'].get('stockRestored') is True)
        report['result'] = 'passed'
    except Exception as error:
        report['result'] = 'failed'
        # Exception text can contain URLs or backend details. Keep only the failed check and its type.
        report['errorType'] = type(error).__name__
        if isinstance(error, RuntimeError):
            report['failedCheck'] = str(error)
    finally:
        if consumer and report.get('quoteId') and not created_order:
            try:
                recovery = call('cleanup-submission-read', 'GET', '/mall4cloud_order/a/checkout/quotes/' + report['quoteId'], token=consumer)['data']
                orders = (recovery.get('trade') or {}).get('orders', [])
                if recovery['status'] == 'SUBMITTED' and len(orders) == 1:
                    created_order = orders[0]['orderId']
                    report['createdOrderId'] = created_order
                elif recovery['status'] == 'SUBMITTING':
                    report['cleanup']['submissionUnresolved'] = True
            except Exception:
                report['cleanup']['submissionUnresolved'] = True
        if consumer and created_order and not report['cleanup'].get('orderClosed'):
            try:
                current = call('cleanup-order-read', 'GET', '/mall4cloud_order/p/myOrder/order_detail?orderId=' + created_order, token=consumer)['data']
                if current['status'] == 1:
                    if cancel_body is None:
                        cancel_body = {'version': current['version'], 'reason': '本机前端接入验证：取消未付款测试订单'}
                    call('cleanup-cancel-same-intent', 'PUT', '/mall4cloud_order/p/myOrder/cancel/' + created_order, cancel_body, consumer, cancel_key)
                    current = call('cleanup-order-check', 'GET', '/mall4cloud_order/p/myOrder/order_detail?orderId=' + created_order, token=consumer)['data']
                report['cleanup']['orderClosed'] = current['status'] == 6
            except Exception:
                report['cleanup']['orderClosed'] = False
        if consumer and cart_item:
            try:
                rows = cart_rows(call('cleanup-cart-read', 'GET', '/mall4cloud_product/a/shop_cart/info', token=consumer)['data'])
                own_rows = [row['cartItemId'] for row in rows if row['skuId'] == sku_id
                            and row['cartItemId'] == cart_item and row['count'] == 1]
                if own_rows and not report['cleanup'].get('submissionUnresolved') and (not created_order or report['cleanup'].get('orderClosed')):
                    call('cleanup-own-cart-row', 'DELETE', '/mall4cloud_product/a/shop_cart/delete_item', own_rows, consumer)
                after = cart_rows(call('cleanup-cart-check', 'GET', '/mall4cloud_product/a/shop_cart/info', token=consumer)['data'])
                report['cleanup']['cartRestored'] = not after
            except Exception:
                report['cleanup']['cartRestored'] = False
        for token, base in tokens:
            try:
                call('logout-created-session', 'POST', '/mall4cloud_auth/login_out', token=token, base=base)
            except Exception:
                report['cleanup']['logoutFailed'] = True
        if report['result'] == 'passed' and (
            report['cleanup'].get('logoutFailed')
            or (args.exercise_order and not all(report['cleanup'].get(key) for key in ('orderClosed', 'stockRestored', 'cartRestored')))
        ):
            report['result'] = 'failed'
            report['failedCheck'] = 'cleanup-incomplete'
        output = ROOT / args.output
        output.parent.mkdir(parents=True, exist_ok=True)
        output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n', encoding='utf-8', newline='\n')
    print(json.dumps({'result': report['result'], 'checks': len(report['checks']),
                      'failedCheck': report.get('failedCheck'), 'errorType': report.get('errorType'),
                      'createdOrderId': created_order, 'cleanup': report['cleanup']}, ensure_ascii=False))
    return 0 if report['result'] == 'passed' else 1


if __name__ == '__main__':
    raise SystemExit(main())
