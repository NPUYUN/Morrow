import json
import hashlib
import io
import sys
import tempfile
import unittest
from contextlib import redirect_stdout
from pathlib import Path

TOOLS = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(TOOLS))

from build_contract import build, source_fingerprint  # noqa: E402
from probe_http_contract import probe  # noqa: E402
from summarize_surefire import exit_code, summarize  # noqa: E402
from validate_contract import run as validate_contract  # noqa: E402

ROOT = TOOLS.parents[2]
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


if __name__ == '__main__':
    unittest.main()
