import json
import hashlib
import io
import sys
import tempfile
import unittest
from unittest.mock import patch
from contextlib import redirect_stdout
from pathlib import Path

TOOLS = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(TOOLS))

from build_contract import build, source_fingerprint, write_stable  # noqa: E402
from source_inventory import scan  # noqa: E402
from contract_operations import OPS  # noqa: E402
from probe_http_contract import probe  # noqa: E402
from summarize_surefire import exit_code, summarize  # noqa: E402
from validate_contract import run as validate_contract  # noqa: E402
from build_contract import S, sample, ref  # noqa: E402
from jsonschema import Draft202012Validator  # noqa: E402
from copy import deepcopy

ROOT = TOOLS.parents[2]


class AtomicGenerationTest(unittest.TestCase):
    def test_identical_generation_does_not_reopen_a_watched_target_for_writing(self):
        with tempfile.TemporaryDirectory() as temporary:
            target = Path(temporary) / '契约.json'
            write_stable(target, '{"名称":"商品"}\n')
            with patch('build_contract.os.replace', side_effect=AssertionError('identical artifact must remain untouched')):
                write_stable(target, '{"名称":"商品"}\n')
            self.assertEqual(target.read_bytes(), '{"名称":"商品"}\n'.encode('utf-8'))

    def test_failed_replacement_preserves_the_previous_complete_contract(self):
        with tempfile.TemporaryDirectory() as temporary:
            target = Path(temporary) / 'contract.json'
            write_stable(target, '{"version":1}\n')
            with patch('build_contract.os.replace', side_effect=PermissionError('target busy')):
                with self.assertRaises(PermissionError):
                    write_stable(target, '{"version":2}\n')
            self.assertEqual(target.read_bytes(), b'{"version":1}\n')
            self.assertEqual(list(Path(temporary).iterdir()), [target])


GENERATED = [
    'openapi-v1.json',
    'interface-inventory-v1.json',
    'upstream-controller-inventory.json',
    'error-codes-v1.json',
    'postman-v1.json',
    '全量接口清单-v1.md',
    '数据模型字典-v1.md',
    'contract-validation-v1.json',
]


class ContractToolTests(unittest.TestCase):
    def test_merchant_staff_requires_shop_and_after_sales_preserve_zero_settlement_reference(self):
        staff = S['MSTAFFView']
        self.assertIn('shopId', staff['required'])
        shop = Draft202012Validator(staff['properties']['shopId'])
        self.assertTrue(shop.is_valid('9910000000001'))
        self.assertFalse(shop.is_valid(None))
        self.assertFalse(shop.is_valid('0'))
        self.assertNotIn('shopId', S['PSTAFFView']['required'])
        self.assertTrue(Draft202012Validator(S['PSTAFFView']['properties']['shopId']).is_valid(None))
        field = Draft202012Validator(S['Aftersale']['properties']['refundId'])
        for reference in (None, '9223372036854775807', 'zero-3b5e673a-c671-4105-81d7-f31a0c41382b'):
            self.assertTrue(field.is_valid(reference))
        self.assertTrue(field.is_valid('zero-auth-900'))
        for reference in ('zero-../other', 'zero-', 'zero-'+'a'*81, '9'*41, '0', 'refund-1001'):
            self.assertFalse(field.is_valid(reference))

    def test_pagination_defaults_follow_the_specific_endpoint(self):
        operations = {row['id']: row for row in OPS}
        catalog = {p['name']: p for p in operations['CAT-001']['parameters']}
        for name in ['pageNum', 'pageSize']:
            self.assertTrue(catalog[name]['required'])
            self.assertNotIn('default', catalog[name]['schema'])
        self.assertEqual(catalog['pageSize']['schema']['examples'], [10])
        exchange = {p['name']: p for p in operations['PROMO-008']['parameters']}
        self.assertEqual(exchange['pageSize']['schema']['default'], 20)

    def test_activity_management_filters_are_optional_and_scoped_to_management(self):
        operations = {row['id']: row for row in OPS}
        for operation_id, role in [('M-ACT-01', 'm'), ('P-ACT-01', 'p')]:
            operation = operations[operation_id]
            self.assertEqual(operation['path'], f'/mall4cloud_multishop/{role}/activities/page')
            params = {param['name']: param for param in operation['parameters']}
            self.assertEqual(set(params), {'pageNum', 'pageSize', 'keyword'})
            self.assertFalse(params['keyword']['required'])
            self.assertEqual(params['keyword']['in'], 'query')
            self.assertEqual(params['keyword']['schema']['maxLength'], 100)
        self.assertNotIn('keyword', [item['name'] for item in operations['PROMO-004']['parameters']])

    def test_hot_search_contract_has_distinct_write_fields_and_and_filters(self):
        write = S['HotSearchWrite']
        self.assertEqual(write['properties']['title']['maxLength'], 100)
        self.assertEqual(write['properties']['content']['maxLength'], 30)
        self.assertEqual(write['required'], ['title', 'content', 'seq', 'status'])

        operation = next(row for row in OPS if row['id'] == 'ADM-HOT-01')
        parameters = {row['name']: row for row in operation['parameters']}
        self.assertEqual(parameters['pageSize']['schema']['default'], 10)
        self.assertEqual(set(parameters), {'pageNum', 'pageSize', 'title', 'content', 'status', 'keyword'})
        self.assertTrue(parameters['keyword']['deprecated'])
        self.assertIn('AND', operation['note'])

        schema = {**ref('HotSearchWrite'), 'components': {'schemas': S}}
        validator = Draft202012Validator(schema)
        value = {'title': '课程页面标题', 'content': 'Java热搜', 'seq': 2, 'status': 1}
        self.assertTrue(validator.is_valid(value))
        self.assertFalse(validator.is_valid({**value, 'title': ''}))
        self.assertFalse(validator.is_valid({**value, 'content': '热搜' * 16}))

    def test_inspection_upload_context_is_required_only_for_merchant_inspection(self):
        schema = {**ref('FileCreate'), 'components': {'schemas': S}}
        validator = Draft202012Validator(schema)
        request = sample(ref('FileCreate'))
        self.assertTrue(validator.is_valid(request))
        request.update(scene='AFTERSALE_INSPECTION')
        self.assertFalse(validator.is_valid(request))
        request['contextId'] = '9001'
        self.assertTrue(validator.is_valid(request))
        request['scene'] = 'AFTERSALE'
        self.assertFalse(validator.is_valid(request))
        del request['contextId']
        self.assertTrue(validator.is_valid(request))

    def test_unknown_snapshots_require_reasons_and_disable_refund_applications(self):
        def valid(model, value):
            schema = {**ref(model), 'components': {'schemas': S}}
            return Draft202012Validator(schema).is_valid(value)

        for model, field in [('Address', 'provinceId'), ('OrderAddressSnapshot', 'cityId'),
                             ('OrderAllocationSnapshot', 'rewardPoints')]:
            value = sample(ref(model))
            value[field] = None
            value['unavailableReason'] = '历史记录没有保存该依据'
            self.assertTrue(valid(model, value))
            value['unavailableReason'] = None
            self.assertFalse(valid(model, value))
        eligibility = sample(ref('EligibilityItem'))
        self.assertNotIn('refundablePoints', eligibility)
        eligibility.update(refundableFee=None, refundableQuantity=None, allowedTypes=[],
                           unavailableReason='没有可核验的退款台账')
        self.assertTrue(valid('EligibilityItem', eligibility))
        enabled = deepcopy(eligibility)
        enabled['allowedTypes'] = ['REFUND_ONLY']
        self.assertFalse(valid('EligibilityItem', enabled))
        eligibility['unavailableReason'] = ''
        self.assertFalse(valid('EligibilityItem', eligibility))
        detail = sample(ref('OrderDetail'))
        detail.update(fees=None, unavailableReasons={'fees': '没有结算费用快照'})
        self.assertTrue(valid('OrderDetail', detail))
        detail['unavailableReasons'] = {}
        self.assertFalse(valid('OrderDetail', detail))

    def test_order_recipient_filters_and_snapshots_are_merchant_only(self):
        operations = {op['id']: op for op in OPS}
        merchant_page = operations['M-ORD-01']
        self.assertEqual(merchant_page['response'], ('page', 'MerchantOrderSummary'))
        self.assertEqual(operations['M-ORD-02']['response'], 'MerchantOrderDetail')
        self.assertEqual(operations['M-ORD-03']['response'], 'MerchantOrderDetail')
        params = {p['name']: p for p in merchant_page['parameters']}
        self.assertFalse(params['recipientName']['required'])
        self.assertEqual(params['recipientName']['schema']['maxLength'], 80)
        self.assertNotIn('recipientName', {p['name'] for p in operations['ORD-001']['parameters']})
        for model in ('OrderSummary', 'OrderDetail'):
            merchant = S['Merchant' + model]
            for field in ('recipientName', 'recipientPhone'):
                self.assertIn(field, merchant['required'])
                self.assertNotIn(field, S[model]['properties'])
                self.assertTrue(Draft202012Validator(merchant['properties'][field]).is_valid(None))

    def test_backend_fingerprint_is_path_and_line_ending_stable(self):
        with tempfile.TemporaryDirectory() as first, tempfile.TemporaryDirectory() as second:
            for root, newline in [(Path(first), b'\r\n'), (Path(second), b'\n')]:
                source = root / 'backend' / 'mall4cloud-order' / 'src' / 'Example.java'
                source.parent.mkdir(parents=True)
                source.write_bytes(newline.join([b'package sample;', b'class Example {}', b'']))
            self.assertEqual(source_fingerprint(Path(first)), source_fingerprint(Path(second)))
            changed = Path(second) / 'backend' / 'mall4cloud-order' / 'src' / 'Example.java'
            changed.write_bytes(b'package sample;\nclass Example { int value; }\n')
            self.assertNotEqual(source_fingerprint(Path(first))[0], source_fingerprint(Path(second))[0])

    def test_test_compiler_copies_are_excluded_from_both_source_inventories(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            module = root / 'backend' / 'mall4cloud-order'
            source = module / 'src/main/java/target/controller/ExampleController.java'
            source.parent.mkdir(parents=True)
            source.write_text('public class ExampleController { @GetMapping("/x") public String x() {} }', encoding='utf8')
            expected = source_fingerprint(root), scan(root)
            self.assertEqual(expected[0][1], 1)
            self.assertEqual(len(expected[1]), 1)
            compiled = module / 'target/r6-baseline-123/controller/ExampleController.java'
            compiled.parent.mkdir(parents=True)
            compiled.write_bytes(source.read_bytes())
            self.assertEqual((source_fingerprint(root), scan(root)), expected)

    def test_generation_and_validation_are_repeatable_for_identical_sources(self):
        def checksums():
            return {
                name: hashlib.sha256((ROOT / 'docs' / 'api' / name).read_bytes()).hexdigest()
                for name in GENERATED
            }

        with redirect_stdout(io.StringIO()):
            build()
            self.assertEqual(validate_contract(), 0)
        first = checksums()
        with redirect_stdout(io.StringIO()):
            build()
            self.assertEqual(validate_contract(), 0)
        second = checksums()
        self.assertEqual(first, second)
        for name in GENERATED:
            self.assertNotIn(b'\r\n', (ROOT / 'docs' / 'api' / name).read_bytes())

    def test_surefire_summary_counts_nested_reports_without_fixed_baseline(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            report_dir = root / 'backend' / 'mall4cloud-order' / 'target' / 'surefire-reports'
            report_dir.mkdir(parents=True)
            (report_dir / 'TEST-one.xml').write_text(
                '<testsuite tests="4" failures="1" errors="0" skipped="1"/>', encoding='utf-8')
            report = summarize(root)
            self.assertEqual(report['totals'], {
                'suites': 1, 'tests': 4, 'failures': 1, 'errors': 0, 'skipped': 1,
            })
            self.assertEqual(report['modules']['mall4cloud-order']['tests'], 4)
            self.assertEqual(exit_code(report), 0)
            self.assertEqual(exit_code(summarize(Path(temporary) / 'missing')), 1)

    def test_missing_http_runtime_is_reported_as_not_run(self):
        report = probe({})
        self.assertEqual(report['result'], 'NOT_RUN')
        self.assertFalse(report['runtimeHttpEvidence'])
        self.assertTrue(all(case['status'] == 'NOT_RUN' for case in report['cases']))
        rendered = json.dumps(report, ensure_ascii=False)
        self.assertNotIn('Authorization', rendered)
        self.assertNotIn('accessToken', rendered)

    def test_receipt_write_requires_an_explicit_stable_idempotency_key(self):
        env = {'MORROW_API_BASE_URL': 'http://localhost', 'MORROW_CONSUMER_TOKEN': 'fixture-only',
               'MORROW_CONTRACT_RECEIPT_PROBE': '1', 'MORROW_CONTRACT_RECEIPT_ORDER_ID': '9',
               'MORROW_CONTRACT_RECEIPT_VERSION': '1'}
        with patch('probe_http_contract.run_case') as call:
            result = probe(env)
            self.assertEqual(next(row for row in result['cases'] if row['id'] == 'receipt-write')['status'], 'NOT_RUN')
            call.assert_not_called()
        env['MORROW_CONTRACT_RECEIPT_IDEMPOTENCY_KEY'] = 'explicit-stable-receipt-key'
        with patch('probe_http_contract.run_case', return_value={'id': 'receipt-write', 'status': 'PASS'}) as call:
            probe(env)
            self.assertEqual(call.call_args.kwargs['headers'], {'Idempotency-Key': 'explicit-stable-receipt-key'})


if __name__ == '__main__':
    unittest.main()
