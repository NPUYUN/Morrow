"""Check public shops/reviews and owned addresses through the local consumer Web proxy."""
import argparse
import json
from datetime import datetime, timezone
from pathlib import Path
from urllib.error import HTTPError
from urllib.parse import urlencode
from urllib.request import Request, urlopen

ROOT = Path(__file__).resolve().parents[3]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output', default='infra/local/.runtime/public-read-verification.json')
    args = parser.parse_args()
    config = {}
    for env_file in [ROOT / '.env.example', ROOT / '.env']:
        for line in env_file.read_text(encoding='utf-8-sig').splitlines():
            if '=' in line and not line.lstrip().startswith('#'):
                key, value = line.split('=', 1)
                config[key.strip()] = value.strip().strip('"').strip("'")
    report = {'time': datetime.now(timezone.utc).isoformat(), 'result': 'running', 'checks': [], 'requests': []}
    tokens = []

    def check(name, passed):
        report['checks'].append({'name': name, 'passed': bool(passed)})
        if not passed:
            raise RuntimeError(name)

    def call(name, path, token='', body=None, expected_status=200, expected_code='00000'):
        headers = {'Content-Type': 'application/json', 'locale': 'zh_CN'}
        if token:
            headers['Authorization'] = token
        request = Request('http://127.0.0.1:5180/api' + path, headers=headers,
                          data=None if body is None else json.dumps(body).encode('utf-8'),
                          method='GET' if body is None else 'POST')
        try:
            response = urlopen(request, timeout=15)
        except HTTPError as error:
            response = error
        with response:
            status = response.status
            envelope = json.load(response)
        report['requests'].append({'name': name, 'path': path, 'status': status,
                                   'code': envelope.get('code'), 'requestId': envelope.get('requestId')})
        check(name + ':http', status == expected_status)
        check(name + ':envelope', envelope.get('code') == expected_code and bool(envelope.get('requestId')))
        return envelope['data']

    try:
        sets = []
        for key in ['MORROW_DEMO_SHOP_ID', 'MORROW_TEST_SHOP_ID']:
            shop_id = config[key].strip()
            shop = call('shop-header', '/mall4cloud_multishop/ua/shop_detail/head_info?' + urlencode({'shopId': shop_id}))
            check('shop-identity-status', shop['shopId'] == shop_id and shop['businessStatus'] == 'OPEN' and bool(shop['shopName']))
            result = call('shop-products', '/mall4cloud_search/ua/search/simple_page?' + urlencode({'shopId': shop_id, 'pageNum': 1, 'pageSize': 20}))
            products = [item for group in result['list'] for item in group['spus']]
            check('shop-products-scoped', bool(products) and all(item['shopId'] == shop_id for item in products))
            sets.append({item['spuId'] for item in products})
        check('shop-products-disjoint', not sets[0].intersection(sets[1]))
        spu_id = config['MORROW_DEMO_SPU_ID'].strip()
        for sort in ['LATEST', 'RATING_DESC', 'RATING_ASC']:
            for image_filter in [False, True]:
                params = {'pageNum': 1, 'pageSize': 10, 'sort': sort}
                if image_filter:
                    params['hasImages'] = 'true'
                result = call('public-reviews', f'/mall4cloud_product/ua/spu/{spu_id}/reviews?' + urlencode(params))
                check('public-review-page', result['pageNum'] == 1 and result['pageSize'] == 10 and isinstance(result['list'], list))
                check('public-review-projection', all(item['spuId'] == spu_id and 'userId' not in item and 'orderItemId' not in item for item in result['list']))
        owned = []
        for prefix in ['MORROW_TEST', 'MORROW_DEMO']:
            login = call('consumer-login', '/mall4cloud_auth/ua/login', body={'principal': config[prefix + '_PHONE'].strip(), 'credentials': config[prefix + '_PASSWORD'].strip(), 'sysType': 0})
            token = login['accessToken']
            tokens.append(token)
            rows = call('owned-address-list', '/mall4cloud_user/user_addr/list', token=token)
            check('owned-address-shape', bool(rows) and all(isinstance(row['addrId'], str) and row['isDefault'] in [0, 1] for row in rows))
            owned.append({row['addrId'] for row in rows})
        check('address-accounts-disjoint', not owned[0].intersection(owned[1]))
        other_id = next(iter(owned[1]))
        detail = call('foreign-address-hidden', '/mall4cloud_user/user_addr?' + urlencode({'addrId': other_id}), token=tokens[0], expected_status=404, expected_code='NOT_FOUND')
        check('foreign-address-null', detail is None)
        report['result'] = 'passed'
    except Exception as error:
        report['result'] = 'failed'
        report['errorType'] = type(error).__name__
    finally:
        for token in tokens:
            try:
                call('logout-created-session', '/mall4cloud_auth/login_out', token=token, body={})
            except Exception:
                report['result'] = 'failed'
                report['cleanupFailed'] = True
        output = ROOT / args.output
        output.parent.mkdir(parents=True, exist_ok=True)
        output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    print(json.dumps({'result': report['result'], 'assertions': len(report['checks']),
                      'failedChecks': [item['name'] for item in report['checks'] if not item['passed']]}, ensure_ascii=False))
    return 0 if report['result'] == 'passed' else 1


if __name__ == '__main__':
    raise SystemExit(main())
