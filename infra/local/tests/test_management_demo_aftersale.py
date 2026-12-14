from __future__ import annotations

import contextlib
import importlib.util
import io
import json
import pathlib
import tempfile
import unittest
from unittest.mock import patch


ROOT = pathlib.Path(__file__).resolve().parents[3]
PREPARE_PATH = ROOT / "infra/local/scripts/prepare-management-aftersale-demo.py"
VERIFY_PATH = ROOT / "infra/local/scripts/verify-management-aftersale-demo.py"


def load_module(name: str, path: pathlib.Path):
    spec = importlib.util.spec_from_file_location(name, path)
    module = importlib.util.module_from_spec(spec)
    import sys
    sys.modules[name] = module
    spec.loader.exec_module(module)
    return module


prepare = load_module("prepare_management_aftersale_demo_test", PREPARE_PATH)
verify = load_module("verify_management_aftersale_demo_test", VERIFY_PATH)


def record(order_id: str, shop_id: str, order_status: int, items: list[dict], allowed: list[tuple[str, list[str]]]):
    detail_items = []
    eligibility_items = []
    for item_id, reviewable, count in items:
        detail_items.append({"orderItemId": item_id, "reviewable": reviewable, "count": count,
                             "refundableQuantity": count, "refundedQuantity": 0})
    for item_id, types in allowed:
        eligibility_items.append({"orderItemId": item_id, "refundableQuantity": 1,
                                  "refundableFee": 1234, "allowedTypes": types})
    return ({"orderId": order_id, "shopId": shop_id, "isPayed": 1, "status": order_status,
             "orderItems": detail_items}, {"items": eligibility_items})


class SelectionTests(unittest.TestCase):
    def test_plan_reserves_five_separate_lines_and_keeps_two_review_items_free(self):
        details = [
            record("100", "1", 3,
                   [("103", False, 1), ("104", False, 1), ("105", False, 1)],
                   [("103", ["REFUND_ONLY"]), ("104", ["RETURN_REFUND"]), ("105", ["RETURN_REFUND"])]),
            record("200", "1", 5,
                   [("201", True, 1), ("202", True, 1), ("203", False, 1), ("204", False, 1)],
                   [("203", ["REFUND_ONLY"]), ("204", ["REFUND_ONLY"])]),
            record("300", "2", 5,
                   [("301", False, 1)], [("301", ["REFUND_ONLY"])]),
        ]
        plan = prepare.select_plan(details, "1")
        ids = [row["orderItemId"] for row in plan["cases"].values()]
        self.assertEqual(len(ids), 5)
        self.assertEqual(len(set(ids)), 5)
        self.assertEqual(set(plan["reviewableOrderItemIds"]), {"201", "202"})
        self.assertFalse(set(ids) & set(plan["reviewableOrderItemIds"]))
        self.assertEqual(plan["cases"]["returning"]["orderStatus"], 3)

    def test_insufficient_source_data_stops_before_any_write_plan(self):
        details = [record("100", "1", 5, [("101", True, 1), ("102", True, 1), ("103", False, 1)],
                          [("103", ["REFUND_ONLY"])])]
        with self.assertRaisesRegex(prepare.DemoError, "INSUFFICIENT_ELIGIBLE_ORDER_LINES"):
            prepare.select_plan(details, "1")


class JournalTests(unittest.TestCase):
    def test_same_intent_is_stable_and_changed_intent_conflicts(self):
        state = prepare.empty_state("demo-set")
        with tempfile.TemporaryDirectory() as temp:
            path = pathlib.Path(temp) / "state.json"
            intent = prepare._intent(state, "apply:a", "POST", "/aftersales", {"version": 3}, "stable_key_123456")
            prepare.save_json(path, state)
            loaded = prepare.read_json(path)
            again = prepare._intent(loaded, "apply:a", "POST", "/aftersales", {"version": 3}, "stable_key_123456")
            self.assertEqual(again, intent)
            with self.assertRaisesRegex(prepare.DemoError, "saved intent differs"):
                prepare._intent(loaded, "apply:a", "POST", "/aftersales", {"version": 4}, "stable_key_123456")

    def test_journal_refuses_token_and_signed_url_fields(self):
        with tempfile.TemporaryDirectory() as temp:
            with self.assertRaisesRegex(prepare.DemoError, "sensitive field"):
                prepare.save_json(pathlib.Path(temp) / "state.json", {"accessToken": "secret"})
            with self.assertRaisesRegex(prepare.DemoError, "sensitive field"):
                prepare.save_json(pathlib.Path(temp) / "state.json", {"file": {"uploadUrl": "signed"}})

    def test_after_application_recovery_reuses_original_body_version_and_key(self):
        state = prepare.empty_state("demo-set")
        selected = {"orderId": "100", "orderItemId": "101", "shopId": "1", "quantity": 1, "refundGoodsFee": 1234}
        state["plan"] = {"cases": {"pendingReview": selected}, "reviewOrderId": "100", "reviewableOrderItemIds": ["102", "103"]}
        body = {"orderId": "100", "items": [{"orderItemId": "101", "quantity": 1, "refundGoodsFee": 1234}],
                "type": "REFUND_ONLY", "reasonCode": "OTHER", "description": "saved body", "refundFreightFee": 0,
                "evidenceFileIds": [], "version": 17}
        key = prepare.stable_key("demo-set", "AfterApply", "pendingReview:101")
        state["intents"] = {"apply:pendingReview": {"method": "POST", "path": "/mall4cloud_order/a/aftersales",
                                                       "body": body, "idempotencyKey": key, "status": "UNKNOWN"}}

        class Client:
            calls = []

            def success(self, method, path, token=None, body=None, key=None, write=False):
                self.calls.append((method, path, body, key, write))
                return {"aftersaleId": "900", "status": "PENDING_REVIEW", "version": 1}

        client = Client()
        with tempfile.TemporaryDirectory() as temp:
            prepare._apply_sample(client, state, pathlib.Path(temp) / "state.json", {"consumerOwner": "t"},
                                  "pendingReview", "REFUND_ONLY")
        self.assertEqual(client.calls[0][2], body)
        self.assertEqual(client.calls[0][3], key)
        self.assertEqual(state["samples"]["pendingReview"]["aftersaleId"], "900")

    def test_repeated_preparation_reads_existing_aftersale_without_reapplying(self):
        selected = {"orderId": "100", "orderItemId": "101", "shopId": "1", "quantity": 1, "refundGoodsFee": 1234}
        state = {"datasetId": "demo-set", "plan": {"cases": {"pendingReview": selected}},
                 "samples": {"pendingReview": {"aftersaleId": "900"}}, "intents": {}}
        class Client:
            calls = []
            def success(self, method, path, token=None, body=None, key=None, write=False):
                self.calls.append((method, path, write))
                return {"aftersaleId": "900", "status": "PENDING_REVIEW", "version": 1}
        client = Client()
        with tempfile.TemporaryDirectory() as temp:
            row = prepare._apply_sample(client, state, pathlib.Path(temp) / "state.json",
                                        {"consumerOwner": "token-in-memory-only"}, "pendingReview", "REFUND_ONLY")
        self.assertEqual(row["aftersaleId"], "900")
        self.assertEqual(len(client.calls), 1)
        self.assertEqual(client.calls[0][0], "GET")
        self.assertFalse(client.calls[0][2])


class SafetyTests(unittest.TestCase):
    def test_inspection_write_is_not_run_without_an_explicit_test_refund_adapter(self):
        with patch.object(verify.demo, "_configured_test_refund_outcome", return_value=None):
            with self.assertRaisesRegex(verify.NotRunCheck, "TEST_ADAPTER_NOT_CONFIGURED_FOR_INSPECTION_REFUND"):
                verify._require_test_refund_adapter_for_inspection()
        with patch.object(verify.demo, "_configured_test_refund_outcome", return_value="UNKNOWN"):
            self.assertEqual(verify._require_test_refund_adapter_for_inspection(), "UNKNOWN")

    def test_default_mode_emits_not_run_without_context_and_does_no_api_call(self):
        with tempfile.TemporaryDirectory() as temp:
            output = pathlib.Path(temp) / "management-demo-aftersale.json"
            with patch.object(prepare, "load_context", return_value=(None, "MANAGEMENT_DEMO_CONTEXT_NOT_GENERATED")):
                stdout = io.StringIO()
                with contextlib.redirect_stdout(stdout):
                    code = prepare.main(["--output", str(output)])
            value = json.loads(output.read_text(encoding="utf-8"))
            printed = json.loads(stdout.getvalue())
            self.assertEqual(code, 0)
            self.assertEqual(value["status"], "NOT_RUN")
            self.assertFalse(value["writeEnabled"])
            self.assertEqual(printed["reason"], "MANAGEMENT_DEMO_CONTEXT_NOT_GENERATED")

    def test_unknown_refund_is_query_only_and_cannot_reach_retry_endpoint(self):
        state = {"datasetId": "demo-set", "samples": {"failedRefund": {"aftersaleId": "800", "refundId": "900"}},
                 "intents": {"refund-retry:900:2:1": {"refundId": "900", "status": "UNKNOWN"}}}
        class Client:
            calls = []
            def success(self, method, path, token=None, body=None, key=None, write=False):
                self.calls.append(method)
                return {"refundId": "900", "status": "UNKNOWN", "version": 2}
        client = Client()
        checks = []
        with tempfile.TemporaryDirectory() as temp:
            verify._retry_failed(client, {}, state, pathlib.Path(temp) / "state.json", {"merchantManager": "t"},
                                 {"merchantManager": {"permissions": ["refund:retry"]}}, checks)
        self.assertEqual(client.calls, ["GET"])
        self.assertEqual(state["samples"]["failedRefund"]["refundStatus"], "UNKNOWN")

    def test_failed_retry_without_permission_or_test_adapter_never_posts(self):
        state = {"datasetId": "demo-set", "samples": {"failedRefund": {"aftersaleId": "800", "refundId": "900"}}, "intents": {}}
        class Client:
            calls = []
            def success(self, method, path, token=None, body=None, key=None, write=False):
                self.calls.append(method)
                return {"refundId": "900", "status": "FAILED", "version": 2}
        client = Client()
        checks = []
        with tempfile.TemporaryDirectory() as temp, patch.object(prepare, "_test_refund_enabled", return_value=False):
            with self.assertRaisesRegex(verify.CheckFailure, "manager-has-refund-retry"):
                verify._retry_failed(client, {}, state, pathlib.Path(temp) / "state.json", {"merchantManager": "t"},
                                     {"merchantManager": {"permissions": []}}, checks)
        self.assertEqual(client.calls, ["GET"])

    def test_failed_retry_without_explicit_test_adapter_is_not_run_and_never_posts(self):
        state = {"datasetId": "demo-set", "samples": {"failedRefund": {"aftersaleId": "800", "refundId": "900"}}, "intents": {}}
        class Client:
            calls = []
            def success(self, method, path, token=None, body=None, key=None, write=False):
                self.calls.append(method)
                return {"refundId": "900", "status": "FAILED", "version": 2}
        client = Client()
        checks = []
        with tempfile.TemporaryDirectory() as temp, patch.object(prepare, "_test_refund_enabled", return_value=False):
            with self.assertRaisesRegex(verify.NotRunCheck, "TEST_ADAPTER_NOT_CONFIGURED_FOR_RETRY"):
                verify._retry_failed(client, {}, state, pathlib.Path(temp) / "state.json", {"merchantManager": "t"},
                                     {"merchantManager": {"permissions": ["refund:retry"]}}, checks)
        self.assertEqual(client.calls, ["GET"])

    def test_non_ready_file_is_refused_before_inspection_post(self):
        state = {"samples": {"returning": {"aftersaleId": "800"}},
                 "inspectionFile": {"fileId": "900", "status": "PROCESSING"}}
        class Client:
            calls = []
            def success(self, method, path, token=None, body=None, key=None, write=False):
                self.calls.append((method, path))
                return {"status": "PROCESSING"}
        client = Client()
        with tempfile.TemporaryDirectory() as temp:
            with self.assertRaisesRegex(verify.demo.DemoError, "NON_READY_FILE_CANNOT_BE_SUBMITTED"):
                verify._submit_inspection(client, state, pathlib.Path(temp) / "state.json", {"merchantManager": "t"}, [])
        self.assertEqual(client.calls, [])

    def test_inspection_replay_persists_original_body_version_and_key(self):
        state = {"datasetId": "demo-set", "samples": {"returning": {"aftersaleId": "800", "status": "RETURNING"}},
                 "inspectionFile": {"fileId": "900", "status": "READY"}, "intents": {}}
        class Client:
            calls = []
            status = "RETURNING"
            evidence = []
            def success(self, method, path, token=None, body=None, key=None, write=False):
                if method == "GET" and "/files/" in path:
                    return {"status": "READY"}
                if method == "GET":
                    return {"status": self.status, "version": 8 if self.status == "REFUNDING" else 7,
                            "items": [{"orderItemId": "701", "quantity": 2}],
                            "inspectionEvidence": [{"fileId": item} for item in self.evidence]}
                self.calls.append((method, path, body, key, write))
                self.status = "REFUNDING"
                self.evidence.append("900")
                return {"aftersaleId": "800", "status": "REFUNDING", "version": 8, "refundId": "901"}
        client = Client()
        checks = []
        with tempfile.TemporaryDirectory() as temp:
            path = pathlib.Path(temp) / "state.json"
            verify._submit_inspection(client, state, path, {"merchantManager": "t"}, checks)
            saved = prepare.read_json(path)["intents"]["inspection:800"]
            verify._submit_inspection(client, state, path, {"merchantManager": "t"}, checks)
        self.assertEqual(len(client.calls), 1)
        self.assertEqual(saved["body"]["version"], 7)
        self.assertEqual(saved["body"]["evidenceFileIds"], ["900"])
        self.assertEqual(client.calls[0][2], saved["body"])
        self.assertEqual(client.calls[0][3], saved["idempotencyKey"])


class BootstrapTests(unittest.TestCase):
    def context(self):
        return {"datasetId": "mgmt-test", "shops": {"primaryShopId": "9910000000001"},
                "actors": {"consumerOwner": {"userId": "81000001", "uid": "81000101", "principal": "19900000801"}}}

    def product(self):
        return {"spuId": "101", "skuId": "201", "categoryId": "301", "spuName": "合成演示", "skuName": "SKU", "pic": "", "priceFee": 1000}

    def test_bootstrap_has_separate_refund_probe_and_four_retained_review_lines(self):
        layout = prepare.bootstrap_layout(self.context(), 501, 601, 701, self.product())
        self.assertEqual(len(layout["cases"]), 7)
        self.assertEqual(sum(len(row["orderItemIds"]) for row in layout["cases"].values()), 10)
        self.assertEqual(len(layout["cases"]["reviews"]["orderItemIds"]), 4)
        self.assertNotEqual(layout["cases"]["failedRefund"]["orderId"], layout["cases"]["failedRefundProbe"]["orderId"])
        self.assertEqual(layout, prepare.bootstrap_layout(self.context(), 501, 601, 701, self.product()))
        self.assertEqual(layout["cases"]["reviews"]["totalFee"], 4000)

    def test_bootstrap_sql_is_insert_only_owned_and_test_mode_without_refund_jobs(self):
        context = self.context()
        layout = prepare.bootstrap_layout(context, 501, 601, 701, self.product())
        sql = prepare.bootstrap_sql(context, layout)
        self.assertIn("GET_LOCK('morrow.management-demo.business-bootstrap'", sql)
        self.assertIn("o.user_id=81000001", sql)
        self.assertIn("a.mode='TEST'", sql)
        self.assertIn("SERVER_CHECKOUT_SNAPSHOT", sql)
        self.assertIn("@mgmt_count NOT IN(0,7)", sql)
        for forbidden in ("DELETE FROM", "UPDATE ", "order_aftersale_refund_outbox", "checkout_aftersale_refund", "sku_stock", "file_asset"):
            self.assertNotIn(forbidden, sql)

    def test_bootstrap_selects_database_before_temporary_guard_and_sets_connection_collation(self):
        sql = prepare.bootstrap_sql(self.context(), prepare.bootstrap_layout(self.context(), 501, 601, 701, self.product()))
        self.assertLess(sql.index("USE mall4cloud_order"), sql.index("CREATE TEMPORARY TABLE"))
        self.assertIn("SET NAMES utf8mb4 COLLATE utf8mb4_general_ci", sql)
        self.assertNotIn("ALTER TABLE", sql)

    def test_saved_fixture_cannot_change_ids_or_owner_on_replay(self):
        context = self.context()
        layout = prepare.bootstrap_layout(context, 501, 601, 701, self.product())
        layout["cases"]["failedRefund"]["tradeId"] = "999"
        with self.assertRaisesRegex(prepare.DemoError, "BOOTSTRAP_SAVED_LAYOUT_CHANGED"):
            prepare.bootstrap_sql(context, layout)
        layout = prepare.bootstrap_layout(context, 501, 601, 701, self.product())
        layout["shopId"] = "999"
        with self.assertRaisesRegex(prepare.DemoError, "BOOTSTRAP_OWNER_MISMATCH"):
            prepare.bootstrap_sql(context, layout)

    def test_bootstrap_replay_reuses_allocated_ids_and_does_not_reset_samples(self):
        product = self.product()
        class Database:
            calls = []
            def query(self, sql):
                self.calls.append(sql)
                if "JSON_OBJECT" in sql: return json.dumps(product)
                if "COALESCE(MAX(order_item_id)" in sql: return "501\t601\t701"
                return "BOOTSTRAP_READY"
        database = Database()
        state = prepare.empty_state("mgmt-test")
        with tempfile.TemporaryDirectory() as temp:
            path = pathlib.Path(temp) / "state.json"
            original = prepare.prepare_bootstrap(self.context(), state, path, database)
            state["samples"] = {"failedRefundProbe": {"status": "SUCCEEDED", "refundId": "991"}}
            second = prepare.prepare_bootstrap(self.context(), state, path, database)
        self.assertEqual(original["cases"], second["cases"])
        self.assertEqual(len(database.calls), 4)
        self.assertEqual(state["samples"]["failedRefundProbe"]["status"], "SUCCEEDED")

    def test_phase_planning_reserves_retry_probe_and_all_four_review_items(self):
        items = [(str(i), False, 1) for i in range(101, 107)]
        details = [record("100", "1", 3, items, [(str(i), ["REFUND_ONLY", "RETURN_REFUND"]) for i in range(101, 107)]),
                   record("200", "1", 5, [(str(i), True, 1) for i in range(201, 205)], [])]
        plan = prepare.select_plan(details, "1", reserve_retry_probe=True)
        self.assertEqual(len(plan["cases"]), 6)
        self.assertEqual(len(plan["reviewableOrderItemIds"]), 4)
        self.assertFalse(set(row["orderItemId"] for row in plan["cases"].values()) & set(plan["reviewableOrderItemIds"]))

    def test_uploaded_fixture_png_has_valid_chunks_and_image_bytes(self):
        import struct
        import zlib
        data = prepare.PNG_BYTES
        self.assertEqual(data[:8], b"\x89PNG\r\n\x1a\n")
        offset = 8
        image = b""
        while offset < len(data):
            length = struct.unpack(">I", data[offset:offset+4])[0]
            kind = data[offset+4:offset+8]
            chunk = data[offset+8:offset+8+length]
            crc = struct.unpack(">I", data[offset+8+length:offset+12+length])[0]
            self.assertEqual(crc, zlib.crc32(kind+chunk))
            if kind == b"IDAT": image += chunk
            offset += length+12
        self.assertEqual(len(zlib.decompress(image)), 5)


class DemonstrationReadinessTests(unittest.TestCase):
    def state(self):
        statuses = {"pendingReview": "PENDING_REVIEW", "returning": "COMPLETED",
                    "returningProbeTarget": "RETURNING", "failedRefund": "FAILED",
                    "failedRefundProbe": "SUCCEEDED", "unknownRefund": "UNKNOWN"}
        cases = {}
        samples = {}
        for index, (name, status) in enumerate(statuses.items()):
            cases[name] = {"orderId": str(100+index), "orderItemId": str(200+index), "shopId": "1"}
            samples[name] = {"aftersaleId": str(300+index), "status": status, "version": 2}
        samples["failedRefund"]["refundId"] = "403"
        samples["unknownRefund"]["refundId"] = "405"
        return {"datasetId": "demo-set", "plan": {"cases": cases}, "samples": samples, "intents": {}, "steps": [],
                "inspectionFile:returningProbeTarget": {"fileId": "500", "status": "READY",
                    "contextId": samples["returningProbeTarget"]["aftersaleId"], "scene": "AFTERSALE_INSPECTION"}}

    def render(self, state):
        with tempfile.TemporaryDirectory() as temp:
            return prepare.update_manifest(state, {"datasetId": "demo-set"}, pathlib.Path(temp)/"manifest.json")

    def test_consumed_probe_cases_do_not_hide_ready_retained_demonstration_samples(self):
        result = self.render(self.state())
        self.assertTrue(result["demoReady"])
        self.assertEqual(result["status"], "READY")
        self.assertTrue(all(result["demoReadiness"].values()))
        self.assertEqual(result["samples"]["failedRefundProbe"]["status"], "SUCCEEDED")
        self.assertEqual(result["samples"]["returningProbeTarget"]["fileIds"], ["500"])
        self.assertNotIn("verification", result)

    def test_current_authoritative_observation_overrides_stale_initial_case_status(self):
        state = self.state()
        state["samples"]["returningProbeTarget"]["aftersaleStatus"] = "REFUNDING"
        result = self.render(state)
        self.assertFalse(result["demoReady"])
        self.assertFalse(result["demoReadiness"]["retainedReturning"])
        self.assertEqual(result["status"], "PARTIAL")
        state = self.state()
        state["samples"]["failedRefund"]["refundStatus"] = "SUCCEEDED"
        self.assertFalse(self.render(state)["demoReadiness"]["failedRefund"])

    def test_pending_or_wrong_context_file_is_not_ready_and_verification_is_not_invented(self):
        for mutation in ({"status": "PROCESSING"}, {"contextId": "999"}, {"fileId": None}, {"scene": "AFTERSALE"}):
            state = self.state()
            state["inspectionFile:returningProbeTarget"].update(mutation)
            result = self.render(state)
            self.assertFalse(result["demoReady"])
            self.assertFalse(result["demoReadiness"]["retainedReadyEvidence"])
            self.assertEqual(result["status"], "PARTIAL")
            self.assertNotIn("verification", result)


class RecoveryRegressionTests(unittest.TestCase):
    def test_unknown_retry_reuses_original_body_key_even_after_current_version_changes(self):
        state = {"datasetId": "demo-set", "samples": {"failedRefund": {"refundId": "900"}}, "intents": {
            "refund-retry:900:2:1": {"refundId": "900", "status": "UNKNOWN", "body": {"version": 2}, "idempotencyKey": "original_retry_key_12345"}}}
        class Client:
            calls = []
            def success(self, method, path, token=None, body=None, key=None, write=False):
                self.calls.append((method, body, key))
                return {"refundId": "900", "status": "FAILED" if method == "GET" else "SUCCEEDED", "version": 3}
        client = Client()
        with tempfile.TemporaryDirectory() as temp, patch.object(verify.demo, "_test_refund_enabled", return_value=True):
            verify._retry_failed(client, {}, state, pathlib.Path(temp)/"state.json", {"merchantManager": "t"},
                                 {"merchantManager": {"permissions": ["refund:retry"]}}, [])
        self.assertEqual(client.calls[1], ("POST", {"version": 2}, "original_retry_key_12345"))
        self.assertEqual(len(state["intents"]), 1)

    def test_retry_consumes_separate_probe_and_preserves_failed_demonstration_sample(self):
        state = {"datasetId": "demo-set", "samples": {"failedRefund": {"refundId": "900", "status": "FAILED"},
                 "failedRefundProbe": {"refundId": "901", "status": "FAILED"}}, "intents": {}}
        class Client:
            paths = []
            def success(self, method, path, token=None, body=None, key=None, write=False):
                self.paths.append(path)
                return {"refundId": "901", "status": "FAILED" if method == "GET" else "SUCCEEDED", "version": 2}
        client = Client()
        with tempfile.TemporaryDirectory() as temp, patch.object(verify.demo, "_test_refund_enabled", return_value=True):
            verify._retry_failed(client, {}, state, pathlib.Path(temp)/"state.json", {"merchantManager": "t"},
                                 {"merchantManager": {"permissions": ["refund:retry"]}}, [])
        self.assertEqual(state["samples"]["failedRefund"]["status"], "FAILED")
        self.assertEqual(state["samples"]["failedRefundProbe"]["status"], "SUCCEEDED")
        self.assertTrue(all("901" in path for path in client.paths))

    def test_http_503_write_preserves_unknown_outcome(self):
        client = prepare.ApiClient("http://127.0.0.1:8000")
        with patch.object(client, "call", return_value=(503, {"code": "SERVICE_UNAVAILABLE"})):
            with self.assertRaises(prepare.UnknownWrite):
                client.success("POST", "/test", write=True)
            with self.assertRaises(prepare.ApiFailure):
                client.success("GET", "/test")


class ConsumedValidationSampleRecoveryTests(unittest.TestCase):
    def state(self):
        return {"datasetId": "demo-set", "samples": {"returning": {"aftersaleId": "800", "status": "COMPLETED"},
                "returningProbeTarget": {"aftersaleId": "801", "status": "RETURNING"}}, "intents": {},
                "inspectionFile": {"fileId": "900", "status": "READY", "contextId": "800", "scene": "AFTERSALE_INSPECTION"}}

    class Client:
        def __init__(self, status="COMPLETED", file_status="READY"):
            self.status=status; self.file_status=file_status; self.calls=[]
        def success(self, method, path, token=None, body=None, key=None, write=False):
            self.calls.append((method,path))
            if method != "GET": raise AssertionError("Consumed sample recovery must not write")
            if "/files/" in path: return {"fileId":"900","status":self.file_status}
            return {"aftersaleId":"800","status":self.status,"version":7,"refundId":"901",
                    "inspectionEvidence":[{"fileId":"900"}]}

    def test_base_resume_reads_completed_or_refunding_evidence_without_reopening_validation_sample(self):
        import copy
        for status in ("COMPLETED","REFUNDING"):
            state=self.state(); state["samples"]["returning"]["status"]=status
            retained=copy.deepcopy(state["samples"]["returningProbeTarget"])
            client=self.Client(status=status)
            with tempfile.TemporaryDirectory() as temp:
                path=pathlib.Path(temp)/"state.json"
                current=prepare._return_intent_for_sample(client,{},state,path,{"merchantManager":"m"},"returning","TEST","TRACK")
                file=prepare._ensure_inspection_file(client,state,path,{"merchantManager":"m"})
            self.assertEqual(current["status"],status)
            self.assertEqual(file["fileId"],"900")
            self.assertTrue(all(method=="GET" for method,_ in client.calls))
            self.assertEqual(state["samples"]["returningProbeTarget"],retained)
            self.assertEqual(state["intents"],{})

    def test_consumed_case_without_same_context_ready_evidence_never_creates_a_new_ticket(self):
        for mutation in ({"contextId":"999"},{"scene":"AFTERSALE"},{"fileId":None}):
            state=self.state();state["inspectionFile"].update(mutation)
            client=self.Client()
            with tempfile.TemporaryDirectory() as temp:
                with self.assertRaisesRegex(prepare.DemoError,"CONSUMED_INSPECTION_EVIDENCE_CONTEXT_MISMATCH"):
                    prepare._ensure_inspection_file(client,state,pathlib.Path(temp)/"state.json",{"merchantManager":"m"})
            self.assertTrue(all(method=="GET" for method,_ in client.calls))
            self.assertEqual(state["intents"],{})
        state=self.state();client=self.Client(file_status="PROCESSING")
        with tempfile.TemporaryDirectory() as temp:
            with self.assertRaisesRegex(prepare.DemoError,"CONSUMED_INSPECTION_EVIDENCE_NOT_READY"):
                prepare._ensure_inspection_file(client,state,pathlib.Path(temp)/"state.json",{"merchantManager":"m"})
        self.assertEqual(state["inspectionFile"]["status"],"READY")

    def test_retained_demonstration_case_is_not_recovered_as_a_consumed_validation_sample(self):
        state=self.state();state["samples"]["returningProbeTarget"]["status"]="COMPLETED"
        client=self.Client()
        with tempfile.TemporaryDirectory() as temp:
            with self.assertRaisesRegex(prepare.DemoError,"INSPECTION_SAMPLE_NOT_RETURNING"):
                prepare._ensure_inspection_file(client,state,pathlib.Path(temp)/"state.json",{"merchantManager":"m"},sample_name="returningProbeTarget")
        self.assertEqual(client.calls,[])


class RetryProviderProofTests(unittest.TestCase):
    def setup_data(self):
        state = {"datasetId": "demo-set", "plan": {"reviewOrderId": "1000", "reviewableOrderItemIds": ["201", "202", "203", "204"], "cases": {}},
                 "samples": {"failedRefund": {"refundId": "8000", "status": "FAILED"},
                             "unknownRefund": {"refundId": "8001", "status": "UNKNOWN"}},
                 "intents": {"refund-retry:old": {"status": "UNKNOWN", "idempotencyKey": "do_not_change", "body": {"version": 9}}}}
        context = {"datasetId": "demo-set", "shops": {"primaryShopId": "1"}}
        tokens = {"consumerOwner": "consumer", "merchantManager": "manager"}
        sessions = {"merchantManager": {"permissions": ["aftersale:read", "aftersale:review", "refund:retry"]}}
        env = {"MORROW_PAYMENT_ADAPTER": "test", "MORROW_PAYMENT_TEST_REFUND_OUTCOME": "FAILED", "MORROW_PAYMENT_TEST_REFUND_RETRY_OUTCOME": "SUCCEEDED"}
        return state, context, tokens, sessions, env

    class Client:
        def __init__(self):
            self.posts = []
            self.after_status = "PENDING_REVIEW"
            self.refund_status = "FAILED"
            self.drop_retry_once = False
            self.unresolved_after_drop = False
        def success(self, method, path, token=None, body=None, key=None, write=False):
            if method == "GET" and "order_detail" in path:
                return {"orderId": "1000", "shopId": "1", "status": 5, "isPayed": 1, "version": 2}
            if method == "GET" and "aftersale-eligibility" in path:
                return {"items": [{"orderItemId": "201", "allowedTypes": ["REFUND_ONLY"], "refundableQuantity": 1, "refundableFee": 1000}]}
            if method == "POST":
                self.posts.append((path, body, key))
                if path == "/mall4cloud_order/a/aftersales":
                    return {"aftersaleId": "3000", "status": self.after_status, "version": 1}
                if path.endswith("/review"):
                    self.after_status = "REFUNDING"
                    return {"aftersaleId": "3000", "status": self.after_status, "version": 2, "refundId": "4000"}
                if path.endswith("/retry"):
                    if self.drop_retry_once:
                        self.drop_retry_once = False
                        if self.unresolved_after_drop: self.refund_status = "UNKNOWN"
                        raise verify.demo.UnknownWrite("controlled dropped response")
                    self.refund_status = "SUCCEEDED"
                    return {"refundId": "4000", "status": self.refund_status, "version": 3}
            if method == "GET" and "/m/aftersales/" in path:
                return {"aftersaleId": "3000", "orderId": "1000", "shopId": "1", "status": self.after_status,
                        "version": 1 if self.after_status == "PENDING_REVIEW" else 2,
                        "refundId": None if self.after_status == "PENDING_REVIEW" else "4000"}
            if method == "GET" and "/m/refunds/" in path:
                return {"refundId": "4000", "aftersaleId": "3000", "status": self.refund_status,
                        "version": 2 if self.refund_status != "SUCCEEDED" else 3}
            raise AssertionError((method, path))

    def test_fresh_provider_proof_uses_first_consumed_line_and_retains_original_samples_and_intents(self):
        import copy
        state, context, tokens, sessions, env = self.setup_data()
        saved_samples = copy.deepcopy(state["samples"])
        saved_unknown = copy.deepcopy(state["intents"]["refund-retry:old"])
        client = self.Client()
        with tempfile.TemporaryDirectory() as temp, patch.object(verify.demo, "parse_local_env", return_value=env):
            verify._retry_provider_proof(client, context, state, pathlib.Path(temp)/"state.json", tokens, sessions, [], max_wait=0)
        self.assertEqual(state["validationProbe"]["status"], "SUCCEEDED")
        self.assertEqual(state["validationProbe"]["sourceOrderItemId"], "201")
        self.assertEqual(state["validationProbe"]["retainedReviewOrderItemIds"], ["203", "204"])
        self.assertEqual(state["validationProbe"]["initialFailedVersion"], 2)
        self.assertEqual(client.posts[0][1]["items"][0]["orderItemId"], "201")
        self.assertEqual(client.posts[-1][1], {"version": 2})
        self.assertEqual(state["samples"], saved_samples)
        self.assertEqual(state["intents"]["refund-retry:old"], saved_unknown)

    def test_completed_provider_proof_is_query_only_on_replay(self):
        state, context, tokens, sessions, env = self.setup_data()
        client = self.Client()
        with tempfile.TemporaryDirectory() as temp, patch.object(verify.demo, "parse_local_env", return_value=env):
            path = pathlib.Path(temp)/"state.json"
            verify._retry_provider_proof(client, context, state, path, tokens, sessions, [], max_wait=0)
            count = len(client.posts)
            verify._retry_provider_proof(client, context, state, path, tokens, sessions, [], max_wait=0)
        self.assertEqual(len(client.posts), count)

    def test_unknown_retry_recovery_keeps_the_same_body_and_key(self):
        state, context, tokens, sessions, env = self.setup_data()
        client = self.Client()
        client.drop_retry_once = True
        with tempfile.TemporaryDirectory() as temp, patch.object(verify.demo, "parse_local_env", return_value=env):
            path = pathlib.Path(temp)/"state.json"
            with self.assertRaises(verify.demo.UnknownWrite):
                verify._retry_provider_proof(client, context, state, path, tokens, sessions, [], max_wait=0)
            first = client.posts[-1]
            verify._retry_provider_proof(client, context, state, path, tokens, sessions, [], max_wait=0)
        self.assertEqual(client.posts[-1], first)
        self.assertEqual(sum(path == "/mall4cloud_order/a/aftersales" for path, _, _ in client.posts), 1)

    def test_unknown_provider_state_never_posts_another_retry(self):
        state, context, tokens, sessions, env = self.setup_data()
        client = self.Client()
        client.drop_retry_once = True
        client.unresolved_after_drop = True
        with tempfile.TemporaryDirectory() as temp, patch.object(verify.demo, "parse_local_env", return_value=env):
            path = pathlib.Path(temp)/"state.json"
            with self.assertRaises(verify.demo.UnknownWrite):
                verify._retry_provider_proof(client, context, state, path, tokens, sessions, [], max_wait=0)
            count = len(client.posts)
            with self.assertRaises(verify.demo.UnknownWrite):
                verify._retry_provider_proof(client, context, state, path, tokens, sessions, [], max_wait=0)
        self.assertEqual(len(client.posts), count)

    def test_missing_test_configuration_or_reserved_line_metadata_does_not_post(self):
        state, context, tokens, sessions, env = self.setup_data()
        client = self.Client()
        with tempfile.TemporaryDirectory() as temp:
            with patch.object(verify.demo, "parse_local_env", return_value={}):
                with self.assertRaises(verify.NotRunCheck):
                    verify._retry_provider_proof(client, context, state, pathlib.Path(temp)/"state.json", tokens, sessions, [])
            state["plan"]["reviewableOrderItemIds"] = ["203", "204"]
            with patch.object(verify.demo, "parse_local_env", return_value=env):
                with self.assertRaises(verify.demo.DemoError):
                    verify._retry_provider_proof(client, context, state, pathlib.Path(temp)/"state.json", tokens, sessions, [])
        self.assertEqual(client.posts, [])


if __name__ == "__main__":
    unittest.main()
