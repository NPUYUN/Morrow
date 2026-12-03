"""Opt-in public HTTP probe. Missing runtime configuration is reported as NOT_RUN, never PASS."""
import json
import os
import sys
from datetime import datetime, timezone
from pathlib import Path
from urllib.error import HTTPError, URLError
from urllib.parse import quote, urlencode, urljoin
from urllib.request import Request, urlopen

from jsonschema import Draft202012Validator, FormatChecker

ROOT = Path(__file__).resolve().parents[3]
OPENAPI = ROOT / 'docs/api/openapi-v1.json'
REPORT = ROOT / 'docs/testing/api-http-contract-probe.json'


def find_operation(spec, operation_id):
    for path, methods in spec['paths'].items():
        for method, operation in methods.items():
            if operation['operationId'] == operation_id:
                return path, method.upper(), operation
    raise KeyError(operation_id)


def validate_response(spec, operation, status, body):
    response = operation['responses'].get(str(status))
    if response is None:
        return [f'HTTP status {status} is not declared by the operation']
    schema = response['content']['application/json']['schema']
    root_schema = {**schema, 'components': spec['components']}
    validator = Draft202012Validator(root_schema, format_checker=FormatChecker())
    return [
        '/'.join(map(str, error.absolute_path)) or '$'
        for error in validator.iter_errors(body)
    ]


def exchange(base, path, method, token=None, body=None, headers=None, timeout=15):
    url = urljoin(base.rstrip('/') + '/', path.lstrip('/'))
    request_headers = {'Accept': 'application/json'}
    if token:
        request_headers['Authorization'] = token
    if headers:
        request_headers.update(headers)
    data = None
    if body is not None:
        data = json.dumps(body, ensure_ascii=False).encode('utf-8')
        request_headers['Content-Type'] = 'application/json'
    request = Request(url, data=data, headers=request_headers, method=method)
    try:
        with urlopen(request, timeout=timeout) as response:
            status = response.status
            payload = response.read(4 * 1024 * 1024 + 1)
    except HTTPError as error:
        status = error.code
        payload = error.read(4 * 1024 * 1024 + 1)
    except (URLError, TimeoutError, OSError) as error:
        return None, None, type(error).__name__
    if len(payload) > 4 * 1024 * 1024:
        return status, None, 'response exceeded 4 MiB probe limit'
    try:
        return status, json.loads(payload.decode('utf-8')), None
    except (UnicodeDecodeError, json.JSONDecodeError):
        return status, None, 'response was not UTF-8 JSON'


def run_case(spec, case_id, operation_id, base, token=None, path_values=None, query=None,
             body=None, headers=None, expected_status=200, expected_code=None):
    operation_path, method, operation = find_operation(spec, operation_id)
    path = operation_path
    for key, value in (path_values or {}).items():
        path = path.replace('{' + key + '}', quote(str(value), safe=''))
    if query:
        path += '?' + urlencode(query)
    status, payload, transport_error = exchange(base, path, method, token, body, headers)
    if transport_error:
        return {'id': case_id, 'operationId': operation_id, 'method': method, 'path': operation_path,
                'status': 'FAILED', 'reason': transport_error}
    if payload is None:
        return {'id': case_id, 'operationId': operation_id, 'method': method, 'path': operation_path,
                'httpStatus': status, 'status': 'FAILED', 'reason': 'non-JSON or oversized response'}
    issues = validate_response(spec, operation, status, payload)
    if status != expected_status:
        issues.insert(0, f'expected HTTP {expected_status}, received {status}')
    if expected_code is not None and (not isinstance(payload, dict) or payload.get('code') != expected_code):
        issues.append(f'expected public error code {expected_code}')
    return {'id': case_id, 'operationId': operation_id, 'method': method, 'path': operation_path,
            'httpStatus': status, 'status': 'FAILED' if issues else 'PASS',
            **({'schemaIssues': issues} if issues else {})}


def not_run(case_id, operation_id, reason):
    path, method, _ = find_operation(json.loads(OPENAPI.read_text(encoding='utf-8')), operation_id)
    return {'id': case_id, 'operationId': operation_id, 'method': method, 'path': path,
            'status': 'NOT_RUN', 'reason': reason}


def probe(env=None):
    env = os.environ if env is None else env
    spec = json.loads(OPENAPI.read_text(encoding='utf-8'))
    base = env.get('MORROW_API_BASE_URL', '').strip()
    token = env.get('MORROW_CONSUMER_TOKEN', '')
    missing_common = [name for name, value in [('MORROW_API_BASE_URL', base), ('MORROW_CONSUMER_TOKEN', token)] if not value]
    results = []

    def read_case(case_id, operation_id, id_name, query=None):
        value = env.get(id_name, '').strip()
        missing = missing_common + ([id_name] if not value else [])
        if missing:
            results.append(not_run(case_id, operation_id, 'missing configuration: ' + ', '.join(missing)))
        else:
            results.append(run_case(spec, case_id, operation_id, base, token,
                                    path_values={'orderId': value} if '{orderId}' in find_operation(spec, operation_id)[0] else {},
                                    query=query(value) if query else None))

    read_case('order-detail', 'ORD-002', 'MORROW_CONTRACT_ORDER_ID', lambda value: {'orderId': value})
    read_case('logistics', 'ORD-009', 'MORROW_CONTRACT_ORDER_ID')
    read_case('aftersale-eligibility', 'ORD-011', 'MORROW_CONTRACT_ORDER_ID')
    read_case('no-shipment-logistics', 'ORD-009', 'MORROW_CONTRACT_NO_SHIPMENT_ORDER_ID')
    unknown_order_id = env.get('MORROW_CONTRACT_UNKNOWN_ORDER_ID', '').strip()
    unknown_missing = missing_common + (['MORROW_CONTRACT_UNKNOWN_ORDER_ID'] if not unknown_order_id else [])
    if unknown_missing:
        results.append(not_run('unknown-order-error', 'ORD-002', 'missing configuration: ' + ', '.join(unknown_missing)))
    else:
        results.append(run_case(spec, 'unknown-order-error', 'ORD-002', base, token,
                                query={'orderId': unknown_order_id}, expected_status=404,
                                expected_code='NOT_FOUND'))
    file_id = env.get('MORROW_CONTRACT_FILE_ID', '').strip()
    if not file_id or missing_common:
        results.append(not_run('file-result', 'FILE-003', 'missing configuration: ' + ', '.join(missing_common + (['MORROW_CONTRACT_FILE_ID'] if not file_id else []))))
    else:
        results.append(run_case(spec, 'file-result', 'FILE-003', base, token, path_values={'fileId': file_id}))

    if env.get('MORROW_CONTRACT_REGISTER_INVALID_PROBE') == '1' and base:
        results.append(run_case(spec, 'registration-validation-error', 'AUTH-008', base,
                                body={}, expected_status=422, expected_code='VALIDATION_FAILED'))
    else:
        reason = 'opt-in safe invalid-registration probe disabled'
        if not base:
            reason = 'missing configuration: MORROW_API_BASE_URL'
        results.append(not_run('registration-validation-error', 'AUTH-008', reason))

    receipt_enabled = env.get('MORROW_CONTRACT_RECEIPT_PROBE') == '1'
    receipt_id = env.get('MORROW_CONTRACT_RECEIPT_ORDER_ID', '').strip()
    receipt_version = env.get('MORROW_CONTRACT_RECEIPT_VERSION', '').strip()
    receipt_key = env.get('MORROW_CONTRACT_RECEIPT_IDEMPOTENCY_KEY', '').strip()
    receipt_missing = missing_common + [name for name, value in [
        ('MORROW_CONTRACT_RECEIPT_ORDER_ID', receipt_id),
        ('MORROW_CONTRACT_RECEIPT_VERSION', receipt_version),
        ('MORROW_CONTRACT_RECEIPT_IDEMPOTENCY_KEY', receipt_key),
    ] if not value]
    if not receipt_enabled or receipt_missing:
        reason = 'receipt is a write probe and remains disabled without a dedicated disposable fixture'
        if receipt_missing:
            reason += '; missing configuration: ' + ', '.join(receipt_missing)
        results.append(not_run('receipt-write', 'ORD-005', reason))
    else:
        try:
            version = int(receipt_version)
        except ValueError:
            results.append({'id': 'receipt-write', 'operationId': 'ORD-005', 'method': 'PUT',
                            'path': find_operation(spec, 'ORD-005')[0], 'status': 'FAILED',
                            'reason': 'receipt version must be an integer'})
        else:
            results.append(run_case(spec, 'receipt-write', 'ORD-005', base, token,
                                    path_values={'orderId': receipt_id}, body={'version': version},
                                    headers={'Idempotency-Key': receipt_key}))

    statuses = {result['status'] for result in results}
    overall = ('FAILED' if 'FAILED' in statuses else
               'NOT_RUN' if statuses == {'NOT_RUN'} else
               'PARTIAL' if 'NOT_RUN' in statuses else 'PASS')
    report = {
        'generatedAtUtc': datetime.now(timezone.utc).isoformat(timespec='seconds').replace('+00:00', 'Z'),
        'runtimeHttpEvidence': any('httpStatus' in result for result in results),
        'result': overall,
        'configured': {'baseUrl': bool(base), 'consumerToken': bool(token)},
        'cases': results,
        'note': '未配置时标记NOT_RUN；本探针不输出网关地址、Token、响应体或测试ID。生成器自检不算真实HTTP验收。',
    }
    REPORT.parent.mkdir(parents=True, exist_ok=True)
    REPORT.write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    return report


def main():
    report = probe()
    print(json.dumps(report, ensure_ascii=False, indent=2))
    summary_path = os.environ.get('GITHUB_STEP_SUMMARY')
    if summary_path:
        with open(summary_path, 'a', encoding='utf-8') as stream:
            stream.write(f"\n### Public HTTP contract probe: **{report['result']}**\n\n")
            stream.write('| Case | Operation | Method/path | Result | Reason |\n| --- | --- | --- | --- | --- |\n')
            for result in report['cases']:
                reason = result.get('reason', '')
                stream.write(f"| {result['id']} | {result['operationId']} | `{result['method']} {result['path']}` | {result['status']} | {reason} |\n")
    return 1 if report['result'] == 'FAILED' else 0


if __name__ == '__main__':
    sys.exit(main())
