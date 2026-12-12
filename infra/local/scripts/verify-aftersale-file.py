"""Use the retained TEST-paid order to verify a READY private aftersale image and cancellation."""
import argparse
import json
import re
import uuid
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import Request, urlopen

ROOT = Path(__file__).resolve().parents[3]
RUNTIME = ROOT / 'infra/local/.runtime'


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--resume', action='store_true')
    args = parser.parse_args()
    config = dict(line.split('=', 1) for line in (ROOT / '.env').read_text(encoding='utf-8-sig').splitlines()
                  if '=' in line and not line.startswith('#'))
    state_path = RUNTIME / 'aftersale-file-state.json'
    if state_path.exists() and not args.resume:
        raise SystemExit('Retained aftersale image state exists; inspect it and use --resume.')
    state = json.loads(state_path.read_text(encoding='utf-8')) if state_path.exists() else {'intents': {}}
    flow = json.loads((RUNTIME / 'fulfillment-state.json').read_text(encoding='utf-8'))
    upload = json.loads((RUNTIME / 'round17-aftersale-image.json').read_text(encoding='utf-8-sig'))
    file_id, order_id = upload['files'][0]['fileId'], flow['orderId']
    report = {'result': 'running', 'checks': [], 'requests': [], 'cleanup': {}, 'fileId': file_id, 'orderId': order_id}
    tokens = []
    consumer = ''

    def save():
        state_path.write_text(json.dumps(state, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')

    def check(name, condition):
        report['checks'].append({'name': name, 'passed': bool(condition)})
        if not condition: raise RuntimeError(name)

    def call(name, method, path, data=None, token='', key=None, expected=200):
        headers = {'Content-Type': 'application/json', 'locale': 'zh_CN'}
        if token: headers['Authorization'] = token
        if key: headers['Idempotency-Key'] = key
        request = Request('http://127.0.0.1:5180/api' + path, method=method, headers=headers,
                          data=None if data is None else json.dumps(data, ensure_ascii=False).encode('utf-8'))
        try: response = urlopen(request, timeout=30)
        except HTTPError as error: response = error
        with response: status, value = response.status, json.load(response)
        report['requests'].append({'name': name, 'method': method, 'path': path, 'status': status,
                                   'code': value.get('code'), 'requestId': value.get('requestId')})
        if status != expected: report['failure'] = {'name': name, 'status': status, 'code': value.get('code')}
        check(name + ':http', status == expected)
        if status == 200: check(name + ':envelope', value.get('code') == '00000' and bool(value.get('requestId')))
        return value

    def login(prefix):
        value = call('login-' + prefix, 'POST', '/mall4cloud_auth/ua/login',
                     {'principal': config[prefix + '_PHONE'], 'credentials': config[prefix + '_PASSWORD'], 'sysType': 0})['data']
        check('consumer-role', value['sysType'] == 0)
        tokens.append(value['accessToken'])
        return value['accessToken']

    def write(name, path, body):
        if name not in state['intents']:
            state['intents'][name] = {'key': str(uuid.uuid4()), 'body': body}
            save()
        intent = state['intents'][name]
        return call(name, 'POST', path, intent['body'], consumer, intent['key'])['data']

    def order():
        return call('retained-order', 'GET', '/mall4cloud_order/p/myOrder/order_detail?orderId=' + order_id, token=consumer)['data']

    def application():
        return call('owned-application', 'GET', '/mall4cloud_order/a/aftersales/' + state['aftersaleId'], token=consumer)['data']

    try:
        check('retained-synthetic-fixtures', bool(re.fullmatch(r'[1-9][0-9]{0,18}', order_id)) and bool(flow.get('intents', {}).get('submit-one-order')) and config['MORROW_TEST_PHONE'].startswith('199')
              and upload['scene'] == 'AFTERSALE' and upload['files'][0]['status'] == 'READY')
        check('payment-remains-disabled', config['MORROW_PAYMENT_ADAPTER'] == 'disabled')
        consumer = login('MORROW_TEST')
        other = login('MORROW_DEMO')
        fact = call('retained-test-payment', 'GET', '/mall4cloud_payment/a/payment/attempts/' + flow['attemptId'], token=consumer)['data']
        check('only-test-payment-used', fact['mode'] == 'TEST' and fact['status'] == 'SUCCEEDED' and fact['paymentGroupId'] == flow['groupId'])
        image = call('owned-ready-image', 'GET', '/mall4cloud_biz/a/files/' + file_id, token=consumer)['data']
        check('real-ready-private-image', image['fileId'] == file_id and image['status'] == 'READY' and bool(image['url']))
        call('foreign-file-hidden', 'GET', '/mall4cloud_biz/a/files/' + file_id, token=other, expected=404)
        current = order(); item = current['orderItems'][0]
        check('retained-paid-order', current['orderId'] == order_id and current['paymentGroupId'] == flow['groupId'] and current['status'] == 2)
        if 'refundableBefore' not in state:
            check('one-refundable-test-unit', item['refundableQuantity'] == 1 and item['refundableFee'] > 0)
            state['refundableBefore'] = item['refundableFee']; save()
        created = write('apply-image-aftersale', '/mall4cloud_order/a/aftersales', {
            'orderId': order_id, 'type': 'REFUND_ONLY', 'reasonCode': 'OTHER',
            'description': '本机合成订单的READY图片售后引用与撤回联调，不发起退款。',
            'items': [{'orderItemId': item['orderItemId'], 'quantity': 1, 'refundGoodsFee': state['refundableBefore']}],
            'refundFreightFee': 0, 'evidenceFileIds': [file_id], 'version': current['version']})
        state['aftersaleId'] = created['aftersaleId']; save(); report['aftersaleId'] = state['aftersaleId']
        replay = write('apply-image-aftersale', '/mall4cloud_order/a/aftersales', {})
        check('application-replay-same-record', replay['aftersaleId'] == created['aftersaleId'])
        current_application = application()
        check('image-is-business-evidence', [row['fileId'] for row in current_application['evidence']] == [file_id])
        call('foreign-application-hidden', 'GET', '/mall4cloud_order/a/aftersales/' + state['aftersaleId'], token=other, expected=404)
        protected = call('active-evidence-protected', 'DELETE', '/mall4cloud_biz/a/files/' + file_id, token=consumer, expected=409)
        check('file-reference-is-enforced', protected['code'] == 'RESOURCE_IN_USE')
        if current_application['status'] == 'PENDING_REVIEW':
            check('application-reserves-quantity', order()['orderItems'][0]['refundableQuantity'] == 0)
            write('cancel-image-aftersale', '/mall4cloud_order/a/aftersales/' + state['aftersaleId'] + '/cancel',
                  {'version': current_application['version'], 'reason': '合成带图联调结束，撤回申请'})
        closed = application()
        check('closed-without-refund', closed['status'] == 'CLOSED' and closed['refundId'] is None)
        check('closed-audit-keeps-image', [row['fileId'] for row in closed['evidence']] == [file_id])
        restored = order()['orderItems'][0]
        check('refund-allocation-restored', restored['refundableQuantity'] == 1 and restored['refundableFee'] == state['refundableBefore'])
        call('closed-audit-image-protected', 'DELETE', '/mall4cloud_biz/a/files/' + file_id, token=consumer, expected=409)
        report['cleanup'].update(aftersaleClosed=True, refundAllocationRestored=True, auditImageRetained=True)
        state['completed'] = True; save(); report['result'] = 'passed'
    except Exception as error:
        report['result'] = 'failed'; report['errorType'] = type(error).__name__
        if isinstance(error, KeyError): report['missingField'] = str(error.args[0])
        if isinstance(error, RuntimeError): report['failureDetail'] = str(error)
    finally:
        if consumer and state.get('aftersaleId') and not report['cleanup'].get('aftersaleClosed'):
            try:
                pending = application()
                if pending['status'] == 'PENDING_REVIEW' and pending.get('refundId') is None:
                    write('cancel-image-aftersale', '/mall4cloud_order/a/aftersales/' + state['aftersaleId'] + '/cancel',
                          {'version': pending['version'], 'reason': '合成带图联调结束，撤回申请'})
                report['cleanup']['aftersaleClosed'] = application()['status'] == 'CLOSED'
            except Exception: report['cleanup']['aftersaleClosed'] = False
        for token in tokens:
            try: call('logout-created-session', 'POST', '/mall4cloud_auth/login_out', {}, token)
            except Exception: report['cleanup']['sessionLogoutFailed'] = True; report['result'] = 'failed'
        (RUNTIME / 'aftersale-file-report.json').write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    print(json.dumps({'result': report['result'], 'checks': len(report['checks']), 'failure': report.get('failure'), 'cleanup': report['cleanup']}))
    return 0 if report['result'] == 'passed' else 1


if __name__ == '__main__':
    raise SystemExit(main())
