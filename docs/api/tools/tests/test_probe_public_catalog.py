import importlib.util
import json
import tempfile
import unittest
from datetime import datetime, timedelta, timezone
from pathlib import Path
from urllib.parse import parse_qs, urlsplit

SCRIPT = Path(__file__).resolve().parents[1] / "probe_public_catalog.py"
SPEC = importlib.util.spec_from_file_location("probe_public_catalog", SCRIPT)
probe = importlib.util.module_from_spec(SPEC)
assert SPEC.loader is not None
SPEC.loader.exec_module(probe)


def make_spec():
    paths = {}
    for operation_id in probe.TARGET_OPERATION_IDS:
        path = f"/public/{operation_id.lower()}"
        if operation_id == "PROMO-005":
            path = "/public/activities/{activityId}"
        elif operation_id == "COMMON-002":
            path = "/public/documents/{type}"
        paths[path] = {
            "get": {
                "operationId": operation_id,
                "responses": {
                    "200": {
                        "content": {
                            "application/json": {
                                "schema": {
                                    "type": "object",
                                    "properties": {
                                        "code": {"type": "string", "const": "00000"},
                                        "data": {},
                                        "msg": {"type": "string"},
                                    },
                                    "required": ["code", "data", "msg"],
                                    "additionalProperties": False,
                                }
                            }
                        }
                    },
                    "422": {
                        "content": {
                            "application/json": {
                                "schema": {
                                    "type": "object",
                                    "properties": {
                                        "code": {"type": "string", "const": "VALIDATION_FAILED"},
                                        "data": {"type": "null"},
                                    },
                                    "required": ["code", "data"],
                                    "additionalProperties": True,
                                },
                                "example": {"code": "VALIDATION_FAILED", "data": None},
                            }
                        }
                    },
                    "404": {
                        "content": {
                            "application/json": {
                                "schema": {
                                    "type": "object",
                                    "properties": {
                                        "code": {"type": "string", "const": "NOT_FOUND"},
                                        "data": {"type": "null"},
                                    },
                                    "required": ["code", "data"],
                                    "additionalProperties": True,
                                },
                                "example": {"code": "NOT_FOUND", "data": None},
                            }
                        }
                    },
                },
            }
        }
    return {"openapi": "3.1.1", "paths": paths, "components": {"schemas": {}}}


def success(data):
    return 200, {"code": "00000", "data": data, "msg": "ok"}, None


def page(items, query):
    return {
        "list": items,
        "total": len(items),
        "pages": 1 if items else 0,
        "pageNum": int(query.get("pageNum", ["1"])[0]),
        "pageSize": int(query.get("pageSize", ["20"])[0]),
    }


def fake_transport(url):
    parsed = urlsplit(url)
    query = parse_qs(parsed.query)
    if parsed.path.endswith("/cat-003"):
        if query.get("shopId") == ["bad-id"]:
            return 422, {"code": "VALIDATION_FAILED", "data": None}, None
        return success([{"hotSearchId": "11", "content": "课程设计"}])
    if parsed.path.endswith("/cat-004"):
        if query.get("client") == ["DESKTOP"]:
            return 422, {"code": "VALIDATION_FAILED", "data": None}, None
        return success([])
    if parsed.path.endswith("/cat-005"):
        if query.get("spuId") == ["0"]:
            return 422, {"code": "VALIDATION_FAILED", "data": None}, None
        return success({
            "spuId": "101",
            "shopId": "201",
            "priceFee": 1299,
            "marketPriceFee": 1999,
            "totalStock": 8,
            "skus": [{"skuId": "301", "priceFee": 1299, "stock": 8, "reservedStock": 1, "actualStock": 9}],
        })
    if parsed.path.endswith("/cat-006"):
        if query.get("shopId") == ["bad-id"]:
            return 422, {"code": "VALIDATION_FAILED", "data": None}, None
        return success({"shopId": query.get("shopId", ["201"])[0]})
    if parsed.path.endswith("/cat-007"):
        return success(page([{"shopId": "201"}], query))
    if parsed.path.endswith("/cat-009"):
        return success(page([], query))
    if parsed.path.endswith("/promo-001"):
        return success(page([], query))
    if parsed.path.endswith("/promo-004"):
        if query.get("pageNum") == ["0"]:
            return 422, {"code": "VALIDATION_FAILED", "data": None}, None
        return success(page([{"activityId": "401"}], query))
    if "/activities/" in parsed.path:
        activity_id = parsed.path.rsplit("/", 1)[-1]
        if activity_id == "0":
            return 422, {"code": "VALIDATION_FAILED", "data": None}, None
        if activity_id == "888":
            return 404, {"code": "NOT_FOUND", "data": None}, None
        return success({"activityId": activity_id})
    if parsed.path.endswith("/promo-006"):
        return success(page([], query))
    if parsed.path.endswith("/ops-coupon-01"):
        if query.get("spuId") == ["0"]:
            return 422, {"code": "VALIDATION_FAILED", "data": None}, None
        return success(page([], query))
    if "/documents/" in parsed.path:
        document_type = parsed.path.rsplit("/", 1)[-1]
        if document_type == "INVALID":
            return 422, {"code": "VALIDATION_FAILED", "data": None}, None
        return success({"type": document_type, "version": "2026-12", "title": "公开文档", "content": "内容", "effectiveAt": "2026-12-01T00:00:00Z"})
    if any(query.get(key) == ["0"] for key in ("pageNum", "pageSize")):
        return 422, {"code": "VALIDATION_FAILED", "data": None}, None
    return success(page([], query))


class PublicCatalogProbeTests(unittest.TestCase):
    def test_target_operations_are_dynamic_anonymous_gets(self):
        spec = make_spec()
        resolved = probe.resolve_targets(spec)
        self.assertEqual(set(resolved), set(probe.TARGET_OPERATION_IDS))
        self.assertTrue(all(method == "GET" for _, method, _ in (probe.find_operation(spec, key) for key in resolved)))

    def test_non_get_or_authenticated_target_is_rejected(self):
        spec = make_spec()
        path = next(path for path, methods in spec["paths"].items() if methods["get"]["operationId"] == "CAT-003")
        spec["paths"][path]["post"] = spec["paths"][path].pop("get")
        with self.assertRaises(probe.ProbeConfigurationError):
            probe.resolve_targets(spec)

        spec = make_spec()
        path = next(path for path, methods in spec["paths"].items() if methods["get"]["operationId"] == "CAT-003")
        spec["paths"][path]["get"]["security"] = [{"BearerAuth": []}]
        with self.assertRaises(probe.ProbeConfigurationError):
            probe.resolve_targets(spec)

    def test_valid_success_and_expected_rejection_are_distinguished(self):
        spec = make_spec()
        passed = probe.execute_case(
            spec=spec,
            operation_id="CAT-003",
            case_id="success",
            base_url=probe.DEFAULT_BASE_URL,
            query={"shopId": "0"},
            transport=fake_transport,
        )
        rejected = probe.execute_case(
            spec=spec,
            operation_id="CAT-005",
            case_id="invalid-spu",
            base_url=probe.DEFAULT_BASE_URL,
            query={"spuId": "0"},
            expected_status=422,
            expected_code="VALIDATION_FAILED",
            transport=fake_transport,
        )
        self.assertEqual(passed["status"], "PASS")
        self.assertEqual(rejected["status"], "REJECTED")

    def test_schema_mismatch_is_failure(self):
        spec = make_spec()
        result = probe.execute_case(
            spec=spec,
            operation_id="CAT-003",
            case_id="bad-envelope",
            base_url=probe.DEFAULT_BASE_URL,
            transport=lambda _: (200, {"code": "00000", "data": []}, None),
        )
        self.assertEqual(result["status"], "FAILED")
        self.assertTrue(result["schemaOrBusinessIssues"])

    def test_wrong_business_code_and_transport_failure_are_failures(self):
        spec = make_spec()
        wrong_code = probe.execute_case(
            spec=spec,
            operation_id="CAT-005",
            case_id="wrong-error-code",
            base_url=probe.DEFAULT_BASE_URL,
            expected_status=422,
            expected_code="VALIDATION_FAILED",
            transport=lambda _: (422, {"code": "NOT_FOUND", "data": None}, None),
        )
        failed_transport = probe.execute_case(
            spec=spec,
            operation_id="CAT-003",
            case_id="gateway-timeout",
            base_url=probe.DEFAULT_BASE_URL,
            transport=lambda _: (None, None, "TimeoutError"),
        )
        self.assertEqual(wrong_code["status"], "FAILED")
        self.assertEqual(failed_transport["status"], "FAILED")

    def test_product_fee_id_and_stock_business_rules(self):
        invalid = {
            "code": "00000",
            "msg": "ok",
            "data": {
                "spuId": 101,
                "shopId": "201",
                "priceFee": 12.99,
                "marketPriceFee": 0,
                "totalStock": "8",
                "skus": [{"skuId": "0301", "stock": -1, "priceFee": 1}],
            },
        }
        issues = probe.validate_business_shape("CAT-005", invalid, expected_id="101")
        self.assertIn("data.spuId:expected-decimal-string-id", issues)
        self.assertIn("data.priceFee:expected-integer-cny-fen", issues)
        self.assertIn("data.totalStock:expected-integer-stock", issues)
        self.assertIn("data.skus[0].skuId:expected-decimal-string-id", issues)
        self.assertIn("data.skus[0].stock:expected-integer-stock", issues)

    def test_missing_sample_is_blocked_not_passed(self):
        cases = probe.build_probe_cases(make_spec(), transport=fake_transport)
        by_id = {(case["operationId"], case["caseId"]): case for case in cases}
        self.assertEqual(by_id[("CAT-005", "product-detail")]["status"], "BLOCKED")
        self.assertEqual(by_id[("OPS-COUPON-01", "product-available-coupons")]["status"], "BLOCKED")
        self.assertEqual(by_id[("PROMO-005", "activity-detail-from-live-list")]["status"], "PASS")

    def test_activity_detail_uses_list_sample_and_absent_id_negative_case(self):
        cases = probe.build_probe_cases(
            make_spec(),
            spu_id="101",
            missing_activity_id="888",
            transport=fake_transport,
        )
        by_id = {(case["operationId"], case["caseId"]): case for case in cases}
        self.assertEqual(by_id[("PROMO-005", "activity-detail-from-live-list")]["status"], "PASS")
        self.assertEqual(by_id[("PROMO-005", "activity-missing-resource")]["status"], "REJECTED")
        self.assertEqual(by_id[("CAT-005", "product-detail")]["status"], "PASS")

    def test_repeated_scenarios_are_deduplicated_by_method_and_template_path(self):
        cases = probe.build_probe_cases(
            make_spec(),
            spu_id="101",
            missing_activity_id="888",
            transport=fake_transport,
        )
        summary = probe.summarize_cases(cases)
        self.assertEqual(summary["endpointCounts"]["distinctMethodPathCount"], 12)
        banner = next(item for item in summary["endpoints"] if item["path"] == "/public/cat-004")
        self.assertGreaterEqual(banner["caseCount"], 9)
        self.assertTrue(banner["successObserved"])
        self.assertTrue(banner["rejectionObserved"])

    def test_wrong_gateway_is_blocked_without_http(self):
        called = []
        evidence = valid_runtime_evidence()
        with tempfile.TemporaryDirectory() as directory:
            evidence_path = Path(directory) / "runtime.json"
            evidence_path.write_text(json.dumps(evidence), encoding="utf-8")
            report = probe.probe(
                openapi_path=write_spec(Path(directory)),
                evidence_path=evidence_path,
                base_url="http://example.com:8000",
                transport=lambda url: called.append(url),
            )
        self.assertEqual(report["result"], "BLOCKED")
        self.assertEqual(called, [])
        self.assertEqual(report["httpObservedDistinctMethodPathCount"], 0)

    def test_stopped_gateway_is_blocked_without_http(self):
        called = []
        with tempfile.TemporaryDirectory() as directory:
            evidence_path = Path(directory) / "runtime.json"
            evidence_path.write_text(json.dumps(valid_runtime_evidence()), encoding="utf-8")
            report = probe.probe(
                openapi_path=write_spec(Path(directory)),
                evidence_path=evidence_path,
                transport=lambda url: called.append(url),
                listener_checker=lambda: False,
            )
        self.assertEqual(report["result"], "BLOCKED")
        self.assertIn("not listening", report["preflight"]["reason"])
        self.assertEqual(called, [])
        self.assertEqual(report["httpObservedDistinctMethodPathCount"], 0)

    def test_runtime_source_mismatch_and_stale_evidence_block(self):
        evidence = valid_runtime_evidence()
        evidence["gateway"]["sourceFingerprint"] = "c" * 64
        ok, reason, summary = probe.validate_runtime_evidence(evidence)
        self.assertFalse(ok)
        self.assertIn("differs", reason)
        self.assertFalse(summary["sourceMatchesCandidate"])

        stale = valid_runtime_evidence()
        stale["verifiedAtUtc"] = (datetime.now(timezone.utc) - timedelta(hours=1)).isoformat()
        ok, reason, _ = probe.validate_runtime_evidence(stale)
        self.assertFalse(ok)
        self.assertIn("freshness", reason)

    def test_pre_upgrade_database_cannot_supply_current_catalog_evidence(self):
        for version in (620, 660, True, "670", None):
            with self.subTest(version=version):
                evidence = valid_runtime_evidence()
                evidence["database"]["migrationVersion"] = version
                ok, reason, summary = probe.validate_runtime_evidence(evidence)
                self.assertFalse(ok)
                self.assertIn("670", reason)
                self.assertFalse(summary["databaseVersionVerified"])
        self.assertTrue(probe.validate_runtime_evidence(valid_runtime_evidence())[0])

    def test_contract_conflict_markers_block_before_network(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "openapi.json"
            path.write_text('{\n<<<<<<< HEAD\n}', encoding="utf-8")
            with self.assertRaises(probe.ProbeConfigurationError):
                probe.load_openapi(path)

    def test_non_gateway_port_is_refused_before_http(self):
        status, payload, error = probe.exchange_local(
            "http://127.0.0.1:8001/catalog"
        )
        self.assertIsNone(status)
        self.assertIsNone(payload)
        self.assertEqual(error, "request URL escaped the permitted gateway origin")


def valid_runtime_evidence():
    now = datetime.now(timezone.utc).isoformat(timespec="seconds").replace("+00:00", "Z")
    return {
        "verifiedAtUtc": now,
        "gateway": {
            "baseUrl": probe.DEFAULT_BASE_URL,
            "listenerPidVerified": True,
            "jarSha256": "a" * 64,
            "jarHashMatchesManifest": True,
            "sourceFingerprint": "b" * 64,
        },
        "candidate": {"sourceFingerprint": "b" * 64},
        "database": {"migrationVersion": 670, "readOnlyVerified": True},
    }


def write_spec(directory):
    path = directory / "openapi.json"
    path.write_text(json.dumps(make_spec()), encoding="utf-8")
    return path


if __name__ == "__main__":
    unittest.main()
