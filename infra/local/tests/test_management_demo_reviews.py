"""Offline regression checks for DEMO-MGMT-01 permissions and replay safety."""

from __future__ import annotations

import contextlib
import copy
import importlib.util
import io
import json
import sys
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch
from urllib.error import HTTPError
from io import BytesIO


ROOT = Path(__file__).resolve().parents[3]
SCRIPT_DIR = ROOT / "infra/local/scripts"
sys.path.insert(0, str(SCRIPT_DIR))

import management_review_demo as review_helpers  # noqa: E402


def load_script(name, path):
    spec = importlib.util.spec_from_file_location(name, SCRIPT_DIR / path)
    assert spec and spec.loader
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


prepare = load_script("prepare_management_review_demo", "prepare-management-review-demo.py")
verify = load_script("verify_management_review_demo", "verify-management-review-demo.py")


def demo_context():
    actor_names = review_helpers.ACTOR_TYPES
    password_keys = {
        "merchantManager": "MORROW_MGMT_MERCHANT_MANAGER_PASSWORD",
        "merchantReader": "MORROW_MGMT_MERCHANT_READER_PASSWORD",
        "foreignMerchant": "MORROW_MGMT_FOREIGN_MERCHANT_PASSWORD",
        "platformAuditor": "MORROW_MGMT_PLATFORM_AUDITOR_PASSWORD",
        "platformRestricted": "MORROW_MGMT_PLATFORM_RESTRICTED_PASSWORD",
        "consumerOwner": "MORROW_MGMT_CONSUMER_OWNER_PASSWORD",
    }
    actors = {}
    for index, (name, sys_type) in enumerate(actor_names.items(), start=1):
        if name == "merchantManager":
            tenant, role_ids = "71001", ["81001"]
        elif name == "merchantReader":
            tenant, role_ids = "71001", ["81002"]
        elif name == "foreignMerchant":
            tenant, role_ids = "71002", ["81003"]
        elif name == "platformAuditor":
            tenant, role_ids = None, ["81004"]
        else:
            tenant, role_ids = None, []
        actors[name] = {
            "userId": str(72000 + index * 2),
            "uid": str(72001 + index * 2),
            "sysType": sys_type,
            "tenantId": tenant,
            "principal": "19900000001" if name == "consumerOwner" else f"Morrow{name[:6]}{index}",
            "roleIds": role_ids,
            "passwordEnvKey": password_keys[name],
        }
    return {
        "schemaVersion": 1,
        "datasetId": "offline-review-set",
        "gateway": "http://127.0.0.1:8000",
        "shops": {"primaryShopId": "71001", "foreignShopId": "71002"},
        "actors": actors,
    }


def write_inputs(root):
    runtime = root / "infra/local/.runtime"
    runtime.mkdir(parents=True)
    (runtime / "management-demo-context.json").write_text(
        json.dumps(demo_context()), encoding="utf-8"
    )
    (runtime / "management-demo-aftersale.json").write_text(json.dumps({
        "datasetId": "offline-review-set",
        "reviewOrderId": "73001",
        "reviewableOrderItemIds": ["74001", "74002"],
    }), encoding="utf-8")
    return runtime


class ManagementReviewPermissionTests(unittest.TestCase):
    def test_platform_reads_require_audit_and_not_merchant_read(self):
        audit_only = {"review:audit"}
        merchant_read_only = {"review:read"}
        self.assertTrue(review_helpers.actor_has_review_read(2, audit_only))
        self.assertTrue(review_helpers.actor_has_review_audit(2, audit_only))
        self.assertFalse(review_helpers.actor_has_review_read(2, merchant_read_only))
        self.assertFalse(review_helpers.actor_has_review_audit(2, merchant_read_only))
        self.assertFalse(review_helpers.actor_has_review_reply(2, audit_only))
        self.assertFalse(review_helpers.actor_has_review_read(0, audit_only))
        self.assertFalse(review_helpers.actor_has_review_audit(1, {"review:audit"}))
        self.assertTrue(review_helpers.actor_has_review_read(1, {"review:read"}))
        self.assertFalse(review_helpers.actor_has_review_reply(1, {"review:read"}))
        review_helpers.validate_review_permissions("platformAuditor", audit_only)
        review_helpers.validate_review_permissions("platformRestricted", merchant_read_only)
        with self.assertRaises(review_helpers.DemoContextError):
            review_helpers.validate_review_permissions("platformAuditor", {"review:audit", "review:read"})
        with self.assertRaises(review_helpers.DemoContextError):
            review_helpers.validate_review_permissions("platformRestricted", audit_only)
        review_helpers.validate_review_permissions("platformAuditor", audit_only)
        review_helpers.validate_review_permissions("platformRestricted", merchant_read_only)
        with self.assertRaises(review_helpers.DemoContextError):
            review_helpers.validate_review_permissions("platformAuditor", {"review:audit", "review:read"})
        with self.assertRaises(review_helpers.DemoContextError):
            review_helpers.validate_review_permissions("platformRestricted", audit_only)

    def test_frozen_platform_review_operations_all_require_audit(self):
        contract = json.loads((ROOT / "docs/api/openapi-v1.json").read_text(encoding="utf-8"))
        paths = contract["paths"]
        operations = (
            ("/mall4cloud_product/p/reviews/page", "get", "P-REVIEW-01"),
            ("/mall4cloud_product/p/reviews/{reviewId}", "get", "P-REVIEW-02"),
            ("/mall4cloud_product/p/reviews/{reviewId}/review", "post", "P-REVIEW-03"),
        )
        for path, method, operation_id in operations:
            with self.subTest(operation=operation_id):
                operation = paths[path][method]
                self.assertEqual(operation["operationId"], operation_id)
                self.assertEqual(operation["x-permission"], "review:audit")

    def test_backend_permission_resolver_and_service_keep_platform_audit_guard(self):
        permission = (ROOT / "backend/mall4cloud-rbac/src/main/java/com/mall4j/cloud/rbac/feign/PermissionFeignController.java").read_text(encoding="utf-8")
        service = (ROOT / "backend/mall4cloud-product/src/main/java/com/mall4j/cloud/product/service/impl/ConsumerReviewServiceImpl.java").read_text(encoding="utf-8")
        self.assertIn('path.equals("/p/reviews/page")', permission)
        self.assertIn('path.matches("/p/reviews/" + id)', permission)
        self.assertIn('path.matches("/p/reviews/" + id + "/review")', permission)
        self.assertIn('"review:audit"', permission)
        self.assertIn('requirePlatform("/p/reviews/page", HttpMethodEnum.GET, "review:audit")', service)
        self.assertIn('HttpMethodEnum.GET, "review:audit");', service)
        self.assertIn('HttpMethodEnum.POST, "review:audit");', service)
        self.assertIn('HttpMethodEnum.GET, "review:read");', service)
        self.assertIn('HttpMethodEnum.POST, "review:reply");', service)

    def test_readonly_smoke_uses_audit_for_platform_and_keeps_seed_gap(self):
        smoke = (ROOT / "infra/local/scripts/smoke-readonly.ps1").read_text(encoding="utf-8")
        start = smoke.index("'platformAuditor' {")
        end = smoke.index("'platformRestricted' {", start)
        platform_case = smoke[start:end]
        self.assertIn("'review:audit'", platform_case)
        self.assertNotIn("platformAuditor: review:read is not granted", platform_case)
        self.assertIn("platformAuditor unexpectedly has merchant review:read", platform_case)
        seed_platform = smoke.index("elseif ($role.sysType -eq 2)")
        seed_platform_case = smoke[seed_platform:smoke.index("if ($role.sysType -eq 1 -and 'aftersale:read'", seed_platform)]
        self.assertIn("'review:audit'", seed_platform_case)
        self.assertIn("platform: review:audit not granted to the seeded restricted role", seed_platform_case)
        self.assertIn("$tokens[$spec.name] $null 404 'NOT_FOUND'", smoke)
        self.assertNotIn("$tokens[$spec.name] $null $null 404 'NOT_FOUND'", smoke)
        self.assertIn("if ($null -ne $sampleManifest -and $null -ne $sampleManifest.reviews)", smoke)
        self.assertNotIn("/p/reviews/{", smoke)

    def test_documents_describe_role_specific_review_permissions(self):
        handoff = (ROOT / "docs/api/商家管理增量接入-v0.16.md").read_text(encoding="utf-8")
        demo = (ROOT / "docs/演示路径.md").read_text(encoding="utf-8")
        for source in (handoff, demo):
            self.assertIn("review:audit", source)
            self.assertIn("review:read", source)
        self.assertIn("平台评价列表", handoff)
        self.assertTrue("不要求review:read" in handoff or "不需要商家 `review:read`" in handoff)
        self.assertIn("平台：评价列表", demo)
        self.assertIn("不需要商家`review:read`", demo)


class ManagementReviewToolTests(unittest.TestCase):
    def test_missing_contexts_produce_not_run_manifest_without_api(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            output = io.StringIO()
            with patch.object(prepare, "ApiClient", side_effect=AssertionError("network access is not allowed without context")):
                with contextlib.redirect_stdout(output):
                    code = prepare.main(["--root", str(root)])
            self.assertEqual(code, 0)
            self.assertIn("NOT_RUN", output.getvalue())
            manifest_path = root / "infra/local/.runtime/management-demo-reviews.json"
            report = json.loads(manifest_path.read_text(encoding="utf-8"))
            self.assertEqual(report["status"], "NOT_RUN")
            self.assertFalse(report["writeEnabled"])
            self.assertEqual(report["reviews"]["merchantReply"]["reviewId"], None)
            self.assertNotIn("password", json.dumps(report).casefold())
            self.assertNotIn("token", json.dumps(report).casefold())
            with patch.object(verify, "ApiClient", side_effect=AssertionError("network access is not allowed without context")):
                output = io.StringIO()
                with contextlib.redirect_stdout(output):
                    code = verify.main(["--root", str(root), "--read-only"])
            self.assertEqual(code, 0)
            self.assertIn("NOT_RUN", output.getvalue())

    def test_context_and_order_items_are_read_repeatably_after_review_creation(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            write_inputs(root)
            inputs, missing = review_helpers.load_inputs(root)
            self.assertEqual(missing, [])
            self.assertEqual(inputs["datasetId"], "offline-review-set")
            self.assertEqual(inputs["consumerUserId"], "72012")

            class AlreadyReviewedOrder:
                def success(self, method, path, token=None, **_kwargs):
                    if method != "GET" or "order_detail" not in path:
                        raise AssertionError("order detail must be read with GET")
                    return {"orderId": "73001", "shopId": "71001", "orderItems": [
                        {"orderItemId": "74001", "reviewable": False, "spuId": "75001"},
                        {"orderItemId": "74002", "reviewable": False, "spuId": "75002"},
                    ]}

            with self.assertRaises(review_helpers.DemoContextError):
                prepare._expected_order_items(AlreadyReviewedOrder(), "consumer", inputs)
            rows = prepare._expected_order_items(
                AlreadyReviewedOrder(), "consumer", inputs,
                existing_reviewed={"74001", "74002"}, selected_item_ids=["74001", "74002"],
            )
            self.assertEqual(set(rows), {"74001", "74002"})

            class ForeignShopOrder(AlreadyReviewedOrder):
                def success(self, method, path, token=None, **_kwargs):
                    response = super().success(method, path, token)
                    response["shopId"] = "71002"
                    return response

            with self.assertRaises(review_helpers.DemoContextError):
                prepare._expected_order_items(
                    ForeignShopOrder(), "consumer", inputs,
                    existing_reviewed={"74001", "74002"}, selected_item_ids=["74001", "74002"],
                )

    def test_prepare_write_reuses_same_samples_without_duplicate_create_or_audit(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            write_inputs(root)
            inputs, missing = review_helpers.load_inputs(root)
            self.assertEqual(missing, [])
            first = {
                "reviewId": "76001", "orderItemId": "74001", "spuId": "75001",
                "status": "APPROVED", "version": 2, "merchantReply": None,
            }
            second = {
                "reviewId": "76002", "orderItemId": "74002", "spuId": "75002",
                "status": "PENDING", "version": 1, "merchantReply": None,
            }

            class ExistingDemoSamples:
                instances = []

                def __init__(self, _base_url):
                    self.calls = []
                    self.__class__.instances.append(self)

                def success(self, method, path, token=None, **_kwargs):
                    self.calls.append((method, path, token))
                    if "order_detail" in path:
                        return {"orderId": "73001", "shopId": "71001", "orderItems": [
                            {"orderItemId": "74001", "reviewable": False, "spuId": "75001"},
                            {"orderItemId": "74002", "reviewable": False, "spuId": "75002"},
                        ]}
                    if "/a/reviews/page?" in path:
                        return {"list": [first, second]}
                    if path.endswith("/p/reviews/76001"):
                        return first
                    if path.endswith("/p/reviews/76002"):
                        return second
                    raise AssertionError(f"unexpected API request: {method} {path}")

            manager_read = {"review:read", "review:reply"}
            platform_audit = {"review:audit"}
            session_values = {
                "merchantManager": {"sysType": 1, "tenantId": "71001", "permissions": manager_read},
                "merchantReader": {"sysType": 1, "tenantId": "71001", "permissions": {"review:read"}},
                "foreignMerchant": {"sysType": 1, "tenantId": "71002", "permissions": manager_read},
                "platformAuditor": {"sysType": 2, "tenantId": None, "permissions": platform_audit},
                "platformRestricted": {"sysType": 2, "tenantId": None, "permissions": set()},
                "consumerOwner": {"sysType": 0, "tenantId": None, "permissions": set()},
            }
            manifest = review_helpers.initial_manifest(inputs["datasetId"])
            args = SimpleNamespace(base_url="http://127.0.0.1:8000", confirm_dataset_id=inputs["datasetId"])
            with patch.object(prepare, "ApiClient", ExistingDemoSamples), \
                 patch.object(prepare, "login", side_effect=lambda _client, name, _actor: f"token-{name}"), \
                 patch.object(prepare, "logout"), \
                 patch.object(prepare, "permission_session", side_effect=lambda _client, token: session_values[token.removeprefix("token-")]), \
                 patch.object(prepare, "save_manifest"):
                for _ in range(2):
                    self.assertEqual(prepare._prepare_writes(args, inputs, manifest), 0)

            self.assertEqual(manifest["status"], "READY")
            self.assertEqual(manifest["reviews"]["merchantReply"]["reviewId"], "76001")
            self.assertEqual(manifest["reviews"]["merchantReply"]["status"], "APPROVED")
            self.assertEqual(manifest["reviews"]["platformAudit"]["reviewId"], "76002")
            self.assertEqual(manifest["reviews"]["platformAudit"]["status"], "PENDING")
            self.assertEqual(len(manifest["steps"]), 4)
            calls = [call for client in ExistingDemoSamples.instances for call in client.calls]
            self.assertTrue(calls)
            self.assertTrue(all(method == "GET" for method, _path, _token in calls))

    def test_platform_approval_unknown_reuses_persisted_body_version_and_key(self):
        sample = {"reviewId": "76001"}
        intent = {"decision": "APPROVE", "version": 4, "idempotencyKey": "demoMgmtAudit_fixed"}

        class ApprovalClient:
            def __init__(self):
                self.review = {"status": "PENDING", "version": 4}
                self.posts = []
                self.calls = 0

            def success(self, method, path, token=None, body=None, key=None, write=False):
                if path == "/mall4cloud_product/p/reviews/76001" and method == "GET":
                    return copy.deepcopy(self.review)
                if path == "/mall4cloud_product/p/reviews/76001/review" and method == "POST":
                    self.posts.append((method, path, copy.deepcopy(body), key, write))
                    self.calls += 1
                    if self.calls == 1:
                        raise review_helpers.UnknownResult("offline fixture unknown response")
                    self.review = {"status": "APPROVED", "version": 5}
                    return copy.deepcopy(self.review)
                raise AssertionError("approval recovery used an unexpected route")

        client = ApprovalClient()
        result = prepare._approve_or_recover(client, "auditor-token", sample, intent)
        self.assertEqual(result["status"], "APPROVED")
        self.assertEqual(len(client.posts), 2)
        self.assertEqual(client.posts[0], client.posts[1])
        self.assertEqual(client.posts[0][2], {"version": 4, "decision": "APPROVE", "reason": ""})
        self.assertEqual(client.posts[0][3], "demoMgmtAudit_fixed")

    def test_completed_demo_prepare_is_a_read_only_noop(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            write_inputs(root)
            inputs, missing = review_helpers.load_inputs(root)
            self.assertEqual(missing, [])
            rows = [
                {"reviewId": "76001", "orderItemId": "74001", "spuId": "75001",
                 "status": "APPROVED", "version": 3, "merchantReply": "已回复"},
                {"reviewId": "76002", "orderItemId": "74002", "spuId": "75002",
                 "status": "APPROVED", "version": 2, "merchantReply": None},
            ]

            class CompletedSamples:
                instance = None

                def __init__(self, _base_url):
                    self.calls = []
                    self.__class__.instance = self

                def success(self, method, path, token=None, **_kwargs):
                    self.calls.append((method, path))
                    if "order_detail" in path:
                        return {"orderId": "73001", "shopId": "71001", "orderItems": [
                            {"orderItemId": "74001", "reviewable": False, "spuId": "75001"},
                            {"orderItemId": "74002", "reviewable": False, "spuId": "75002"},
                        ]}
                    if "/a/reviews/page?" in path:
                        return {"list": rows}
                    raise AssertionError("completed prepare should not call a write/detail action")

            session_values = {
                "merchantManager": {"sysType": 1, "tenantId": "71001", "permissions": {"review:read", "review:reply"}},
                "merchantReader": {"sysType": 1, "tenantId": "71001", "permissions": {"review:read"}},
                "foreignMerchant": {"sysType": 1, "tenantId": "71002", "permissions": {"review:read", "review:reply"}},
                "platformAuditor": {"sysType": 2, "tenantId": None, "permissions": {"review:audit"}},
                "platformRestricted": {"sysType": 2, "tenantId": None, "permissions": set()},
                "consumerOwner": {"sysType": 0, "tenantId": None, "permissions": set()},
            }
            manifest = review_helpers.initial_manifest(inputs["datasetId"])
            args = SimpleNamespace(base_url="http://127.0.0.1:8000", confirm_dataset_id=inputs["datasetId"])
            with patch.object(prepare, "ApiClient", CompletedSamples), \
                 patch.object(prepare, "login", side_effect=lambda _client, name, _actor: f"token-{name}"), \
                 patch.object(prepare, "logout"), \
                 patch.object(prepare, "permission_session", side_effect=lambda _client, token: session_values[token.removeprefix("token-")]), \
                 patch.object(prepare, "save_manifest"):
                self.assertEqual(prepare._prepare_writes(args, inputs, manifest), 0)

            self.assertEqual(manifest["status"], "ALREADY_CONSUMED")
            self.assertFalse(manifest["writeEnabled"])
            self.assertEqual(manifest["reviews"]["merchantReply"]["replyStatus"], "REPLIED")
            self.assertEqual(manifest["reviews"]["platformAudit"]["status"], "APPROVED")
            self.assertTrue(CompletedSamples.instance.calls)
            self.assertTrue(all(method == "GET" for method, _path in CompletedSamples.instance.calls))

    def test_manifest_sample_keeps_verified_order_product_and_shop_associations(self):
        inputs = {
            "reviewOrderId": "73001",
            "consumerUserId": "72012",
            "shops": {"primaryShopId": "71001"},
        }
        sample = {}
        prepare._record_review(sample, {
            "reviewId": "76001", "orderItemId": "74001", "spuId": "75001",
            "status": "PENDING", "version": 1,
        }, inputs, "74001", {"spuId": "75001"})
        self.assertEqual(sample["orderId"], "73001")
        self.assertEqual(sample["consumerUserId"], "72012")
        self.assertEqual(sample["orderItemId"], "74001")
        self.assertEqual(sample["spuId"], "75001")
        self.assertEqual(sample["shopId"], "71001")
        with self.assertRaises(review_helpers.DemoTransportError):
            prepare._record_review(sample, {
                "reviewId": "76002", "orderItemId": "74002", "spuId": "75002",
                "status": "PENDING", "version": 1,
            }, inputs, "74001", {"spuId": "75001"})

    def test_reply_unknown_reads_projection_then_recovers_original_intent(self):
        sample = {
            "reviewId": "76001",
            "version": 12,
            "replyIntent": {
                "reply": "DEMO-MGMT-01 固定的回复意图",
                "version": 12,
                "idempotencyKey": "demoMgmtReply_original_key",
            },
        }

        class FakeClient:
            def __init__(self):
                self.review = {"status": "APPROVED", "version": 12, "merchantReply": None}
                self.calls = []

            def success(self, method, path, token=None, **kwargs):
                self.calls.append((method, path, "read", copy.deepcopy(kwargs)))
                self.assert_review_path(path)
                if method != "GET":
                    raise AssertionError("recovery must read the current projection with GET")
                return copy.deepcopy(self.review)

            def assert_review_path(self, path):
                if path != "/mall4cloud_product/m/reviews/76001":
                    raise AssertionError(f"unexpected path {path}")

            def call(self, method, path, token=None, body=None, key=None, write=False):
                self.calls.append((method, path, "write", copy.deepcopy(body), key, write))
                self.assert_review_path(path.removesuffix("/reply"))
                if body["reply"].endswith("（异体冲突探针）"):
                    return 409, {"code": "IDEMPOTENCY_CONFLICT", "data": None}
                if self.review["merchantReply"] is None:
                    self.review["merchantReply"] = body["reply"]
                    self.review["version"] += 1
                return 200, {"code": "00000", "data": {"reviewId": "76001"}}

        client = FakeClient()
        report = []
        result = verify._reply_flow(
            client, "fake-token", sample, "offline-review-set",
            SimpleNamespace(simulate_lost_reply_response=True), report,
            persist_intent=lambda: None,
        )
        self.assertEqual(result["merchantReply"], sample["replyIntent"]["reply"])
        posts = [call for call in client.calls if call[2] == "write"]
        self.assertEqual(len(posts), 3)  # first intent, same-key replay, different-body conflict
        self.assertEqual(posts[0][4], posts[1][4])
        self.assertEqual(posts[0][3], posts[1][3])
        self.assertEqual(posts[0][3]["version"], 12)
        self.assertEqual(posts[2][4], posts[0][4])
        self.assertNotEqual(posts[2][3], posts[0][3])
        first_post_index = client.calls.index(posts[0])
        self.assertEqual(client.calls[first_post_index + 1][2], "read")
        self.assertEqual(result["version"], 13)
        self.assertTrue(any(step["name"] == "merchant-reply-idempotency" and step["status"] == "PASS" for step in report))

    def test_reply_current_projection_recognizes_applied_intent(self):
        self.assertTrue(review_helpers.reply_is_applied(
            {"merchantReply": "same text"}, {"reply": "same text", "version": 4}
        ))
        self.assertFalse(review_helpers.reply_is_applied(
            {"merchantReply": "other text"}, {"reply": "same text", "version": 4}
        ))

    def test_completed_reply_replay_accepts_a_later_current_projection(self):
        sample = {
            "reviewId": "76001",
            "replyStatus": "REPLIED",
            "replyIntent": {
                "reply": "DEMO-MGMT-01 原始回复",
                "version": 12,
                "idempotencyKey": "demoMgmtReply_original_key",
            },
        }

        class LaterReplyClient:
            def __init__(self):
                self.review = {"status": "APPROVED", "version": 15, "merchantReply": "后续回复"}
                self.calls = []

            def success(self, method, path, token=None, **_kwargs):
                self.calls.append((method, path, "read"))
                return copy.deepcopy(self.review)

            def call(self, method, path, token=None, body=None, key=None, write=False):
                self.calls.append((method, path, "write", copy.deepcopy(body), key, write))
                if body["reply"].endswith("（异体冲突探针）"):
                    return 409, {"code": "IDEMPOTENCY_CONFLICT", "data": None}
                if body["reply"] != sample["replyIntent"]["reply"] or key != sample["replyIntent"]["idempotencyKey"]:
                    raise AssertionError("recovery changed the original reply intent")
                return 200, {"code": "00000", "data": {"reviewId": "76001", "merchantReply": "后续回复"}}

        client = LaterReplyClient()
        steps = []
        result = verify._reply_flow(
            client, "fake-token", sample, "offline-review-set",
            SimpleNamespace(simulate_lost_reply_response=False), steps,
            persist_intent=lambda: None,
        )
        self.assertEqual(result["merchantReply"], "后续回复")
        self.assertEqual(result["version"], 15)
        self.assertEqual(sum(1 for call in client.calls if call[2] == "write"), 3)
        self.assertEqual(sample["replyStatus"], "REPLIED")

    def test_foreign_scope_denial_accepts_only_not_found_or_forbidden(self):
        class ForeignShopClient:
            def call(self, method, path, token=None, **_kwargs):
                self.assert_request(method, path, token)
                return 404, {"code": "NOT_FOUND"}

            @staticmethod
            def assert_request(method, path, token):
                if method != "GET" or path != "/mall4cloud_product/m/reviews/76001" or token != "foreign-token":
                    raise AssertionError("foreign merchant probe did not target the primary-shop review")

        result = review_helpers.expect_denied(
            ForeignShopClient(), "GET", "/mall4cloud_product/m/reviews/76001", "foreign-token",
            allowed_codes=("NOT_FOUND", "FORBIDDEN"),
        )
        self.assertEqual(result, {"httpStatus": 404, "code": "NOT_FOUND"})

    def test_write_permission_probes_use_stale_versions_and_do_not_mutate(self):
        class PermissionProbeClient:
            def __init__(self):
                self.requests = []

            def call(self, method, path, token=None, body=None, key=None, write=False):
                self.requests.append((method, path, token, body, key, write))
                return 403, {"code": "FORBIDDEN"}

        client = PermissionProbeClient()
        steps = []
        verify._expected_denial_probes(
            client,
            {"merchantReader": "reader", "platformRestricted": "restricted"},
            {"reviewId": "76001"}, {"reviewId": "76002"}, 4, 7, steps,
        )
        self.assertEqual([request[0] for request in client.requests], ["POST", "POST"])
        self.assertEqual(client.requests[0][3]["version"], 5)
        self.assertEqual(client.requests[1][3]["version"], 8)
        self.assertTrue(all(request[5] for request in client.requests))
        self.assertTrue(all(request[4] for request in client.requests))
        self.assertEqual(steps[0]["status"], "PASS")

    def test_repeatable_report_steps_replace_prior_result(self):
        manifest = review_helpers.initial_manifest("offline-review-set")
        review_helpers.append_step(manifest, "create-merchantReply", "WRITE", reviewId="76001")
        review_helpers.append_step(manifest, "merchant-own-review-read", "PASS", reviewId="76001")
        review_helpers.merge_steps(manifest, [
            {"name": "merchant-own-review-read", "status": "PASS", "replay": True},
            {"name": "platform-audit-read", "status": "PASS"},
        ])
        self.assertEqual(len(manifest["steps"]), 3)
        self.assertEqual(manifest["steps"][0]["name"], "create-merchantReply")
        self.assertTrue(manifest["steps"][1]["replay"])

    def test_safe_output_manifest_contains_only_sample_and_steps(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "management-demo-reviews.json"
            manifest = review_helpers.initial_manifest("offline-review-set", "READY")
            review_helpers.manifest_sample(manifest, "merchantReply").update({
                "reviewId": "76001", "orderId": "73001", "orderItemId": "74001",
                "status": "APPROVED", "version": 1,
            })
            review_helpers.save_manifest(manifest, path)
            serialized = path.read_text(encoding="utf-8")
            parsed = json.loads(serialized)
            self.assertEqual(parsed["reviews"]["merchantReply"]["reviewId"], "76001")
            for forbidden in ("password", "accessToken", "Authorization", "privateUrl", "signedUrl"):
                self.assertNotIn(forbidden.casefold(), serialized.casefold())

    def test_live_client_rejects_non_loopback_hosts_and_embedded_credentials(self):
        for url in (
            "https://127.0.0.1:8000",
            "http://example.invalid:8000",
            "http://user:password@127.0.0.1:8000",
            "http://127.0.0.1:8001",
        ):
            with self.subTest(url=url):
                with self.assertRaises(review_helpers.DemoContextError):
                    review_helpers.ApiClient(url)

    def test_processing_unknown_and_server_failure_preserve_write_intent(self):
        class Response:
            status = 202

            def __enter__(self):
                return self

            def __exit__(self, *_args):
                return False

            @staticmethod
            def read():
                return b'{"code":"00000","data":{"operationState":"PROCESSING"}}'

        with patch.object(review_helpers, "urlopen", return_value=Response()):
            with self.assertRaises(review_helpers.UnknownResult):
                review_helpers.ApiClient().call("POST", "/mall4cloud_product/m/reviews/76001/reply", body={}, key="stable", write=True)

        http_error = HTTPError(
            "http://127.0.0.1:8000/path", 503, "unavailable", None,
            BytesIO(b'{"code":"A00005","details":{"operationState":"UNKNOWN"}}'),
        )
        with patch.object(review_helpers, "urlopen", side_effect=http_error):
            with self.assertRaises(review_helpers.UnknownResult):
                review_helpers.ApiClient().call("POST", "/mall4cloud_product/m/reviews/76001/reply", body={}, key="stable", write=True)


class ManagementReviewDurabilityTests(unittest.TestCase):
    def _flow(self, kind, client, sample, persist):
        if kind == "reply":
            return verify._reply_flow(
                client, "offline-token", sample, "offline-review-set",
                SimpleNamespace(simulate_lost_reply_response=False), [], persist_intent=persist,
            )
        return verify._audit_flow(
            client, "offline-token", sample, "offline-review-set", [], persist_intent=persist,
        )

    def _client(self, kind, path, fault):
        test = self
        sample_name = "merchantReply" if kind == "reply" else "platformAudit"
        intent_name = "replyIntent" if kind == "reply" else "auditIntent"

        class JournalAwareClient:
            def __init__(self):
                self.current = {"reviewId": "76001", "status": "APPROVED" if kind == "reply" else "PENDING",
                                "version": 7, "merchantReply": None}
                self.posts = []
                self.fault = fault

            def success(self, method, _path, **_kwargs):
                test.assertEqual(method, "GET")
                return copy.deepcopy(self.current)

            def call(self, method, _path, token=None, body=None, key=None, write=False):
                test.assertEqual(method, "POST")
                test.assertTrue(write)
                journal = json.loads(path.read_text(encoding="utf-8"))
                test.assertEqual(journal["status"], "VERIFYING")
                original = journal["reviews"][sample_name][intent_name]
                test.assertEqual(key, original["idempotencyKey"])
                if kind == "reply" and body["reply"].endswith("（异体冲突探针）"):
                    return 409, {"code": "IDEMPOTENCY_CONFLICT", "data": None}
                expected = ({"reply": original["reply"], "version": original["version"]} if kind == "reply"
                            else {"decision": "APPROVE", "version": original["version"], "reason": ""})
                test.assertEqual(body, expected)
                self.posts.append((copy.deepcopy(body), key))
                if self.current["version"] == 7:
                    self.current["version"] = 8
                    self.current["status"] = "APPROVED"
                    if kind == "reply":
                        self.current["merchantReply"] = body["reply"]
                first_fault, self.fault = self.fault, None
                if first_fault == "process":
                    raise KeyboardInterrupt("offline process interruption after server commit")
                if first_fault == "network":
                    raise review_helpers.UnknownResult("offline response loss after server commit")
                return 200, {"code": "00000", "data": copy.deepcopy(self.current)}

        return JournalAwareClient()

    def test_new_reply_and_audit_intents_survive_process_interruption_before_response(self):
        for kind in ("reply", "audit"):
            with self.subTest(kind=kind), tempfile.TemporaryDirectory() as directory:
                path = Path(directory) / "reviews.json"
                manifest = review_helpers.initial_manifest("offline-review-set", "VERIFYING")
                name = "merchantReply" if kind == "reply" else "platformAudit"
                sample = manifest["reviews"][name]
                sample["reviewId"] = "76001"
                client = self._client(kind, path, "process")
                with self.assertRaises(KeyboardInterrupt):
                    self._flow(kind, client, sample, lambda: review_helpers.save_manifest(manifest, path))
                saved = json.loads(path.read_text(encoding="utf-8"))
                intent_name = "replyIntent" if kind == "reply" else "auditIntent"
                original = copy.deepcopy(saved["reviews"][name][intent_name])
                self.assertEqual(original["version"], 7)
                result = self._flow(
                    kind, client, saved["reviews"][name], lambda: review_helpers.save_manifest(saved, path)
                )
                self.assertEqual(result["version"], 8)
                self.assertEqual(saved["reviews"][name][intent_name], original)
                self.assertTrue(all(body["version"] == 7 and key == original["idempotencyKey"]
                                    for body, key in client.posts))

    def test_unknown_reply_and_audit_recovery_reads_and_reuses_durable_original_intent(self):
        for kind in ("reply", "audit"):
            with self.subTest(kind=kind), tempfile.TemporaryDirectory() as directory:
                path = Path(directory) / "reviews.json"
                manifest = review_helpers.initial_manifest("offline-review-set", "VERIFYING")
                name = "merchantReply" if kind == "reply" else "platformAudit"
                sample = manifest["reviews"][name]
                sample["reviewId"] = "76001"
                client = self._client(kind, path, "network")
                result = self._flow(kind, client, sample, lambda: review_helpers.save_manifest(manifest, path))
                self.assertEqual(result["version"], 8)
                self.assertGreaterEqual(len(client.posts), 2)
                self.assertTrue(all(post == client.posts[0] for post in client.posts))

    def test_journal_save_failure_prevents_any_reply_or_audit_post(self):
        for kind in ("reply", "audit"):
            with self.subTest(kind=kind), tempfile.TemporaryDirectory() as directory:
                client = self._client(kind, Path(directory) / "unwritten.json", None)

                def cannot_persist():
                    raise OSError("offline journal storage failure")

                with self.assertRaises(OSError):
                    self._flow(kind, client, {"reviewId": "76001"}, cannot_persist)
                self.assertEqual(client.posts, [])


class ManagementReviewReservationTests(unittest.TestCase):
    def _inputs(self, root):
        runtime = write_inputs(root)
        aftersale_path = runtime / "management-demo-aftersale.json"
        data = json.loads(aftersale_path.read_text(encoding="utf-8"))
        data["reviewableOrderItemIds"] = ["74001", "74002", "74003", "74004"]
        aftersale_path.write_text(json.dumps(data), encoding="utf-8")
        return review_helpers.load_inputs(root)[0]

    def _client(self, consumed=True):
        test = self

        class ReviewClient:
            def __init__(self):
                self.rows = {
                    "76001": {"reviewId": "76001", "orderItemId": "74001", "spuId": "75001",
                              "shopId": "71001", "status": "APPROVED", "version": 3 if consumed else 2,
                              "merchantReply": "验收已回复" if consumed else None},
                    "76002": {"reviewId": "76002", "orderItemId": "74002", "spuId": "75002",
                              "shopId": "71001", "status": "APPROVED" if consumed else "PENDING",
                              "version": 2 if consumed else 1, "merchantReply": None},
                }
                self.posts = []
                self.operations = {}

            def success(self, method, path, token=None, body=None, key=None, write=False):
                if method == "GET" and path.startswith("/mall4cloud_product/a/reviews/page"):
                    return {"list": [copy.deepcopy(row) for row in self.rows.values()]}
                if method == "GET" and path.startswith("/mall4cloud_order/p/myOrder/order_detail"):
                    occupied = {row["orderItemId"] for row in self.rows.values()}
                    return {"orderId": "73001", "shopId": "71001", "orderItems": [
                        {"orderItemId": str(74000 + index), "spuId": str(75000 + index),
                         "reviewable": str(74000 + index) not in occupied} for index in range(1, 5)
                    ]}
                if method == "GET" and path.startswith(("/mall4cloud_product/p/reviews/", "/mall4cloud_product/m/reviews/")):
                    return copy.deepcopy(self.rows[path.rsplit("/", 1)[-1]])
                status, response = self.call(method, path, token, body, key, write)
                test.assertEqual((status, response["code"]), (200, "00000"))
                return response["data"]

            def call(self, method, path, token=None, body=None, key=None, write=False):
                test.assertEqual(method, "POST")
                self.posts.append((path, copy.deepcopy(body), key))
                if key in self.operations:
                    old_body, review_id = self.operations[key]
                    if old_body != body:
                        return 409, {"code": "IDEMPOTENCY_CONFLICT", "data": None}
                    return 200, {"code": "00000", "data": copy.deepcopy(self.rows[review_id])}
                if path == "/mall4cloud_product/a/reviews":
                    index = int(body["orderItemId"]) - 74000
                    review_id = str(76000 + index)
                    test.assertNotIn(review_id, self.rows)
                    self.rows[review_id] = {
                        "reviewId": review_id, "orderItemId": body["orderItemId"], "spuId": str(75000 + index),
                        "shopId": "71001", "status": "PENDING", "version": 1, "merchantReply": None,
                    }
                else:
                    review_id = path.split("/")[-2]
                    row = self.rows[review_id]
                    test.assertEqual(body["version"], row["version"])
                    if path.endswith("/reply"):
                        row["merchantReply"] = body["reply"]
                    else:
                        test.assertTrue(path.endswith("/review"))
                        row["status"] = "APPROVED"
                    row["version"] += 1
                self.operations[key] = (copy.deepcopy(body), review_id)
                return 200, {"code": "00000", "data": copy.deepcopy(self.rows[review_id])}

        return ReviewClient()

    def test_consumed_verification_pair_still_prepares_and_reuses_an_untouched_demo_pair(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            inputs = self._inputs(root)
            path = root / "infra/local/.runtime/management-demo-reviews.json"
            manifest = review_helpers.initial_manifest(inputs["datasetId"])
            client = self._client()
            original_rows = copy.deepcopy(client.rows)
            permissions = {
                "merchantManager": {"review:read", "review:reply"}, "merchantReader": {"review:read"},
                "foreignMerchant": {"review:read", "review:reply"}, "platformAuditor": {"review:audit"},
                "platformRestricted": set(), "consumerOwner": set(),
            }

            def session(_client, token):
                return {"sysType": review_helpers.ACTOR_TYPES[token], "permissions": permissions[token],
                        "tenantId": "71002" if token == "foreignMerchant" else "71001" if token.startswith("merchant") else None}

            args = SimpleNamespace(base_url="http://127.0.0.1:8000", confirm_dataset_id=inputs["datasetId"])
            with patch.object(prepare, "ApiClient", return_value=client), \
                    patch.object(prepare, "login", side_effect=lambda _client, name, _actor: name), \
                    patch.object(prepare, "logout"), patch.object(prepare, "permission_session", side_effect=session), \
                    patch.object(prepare, "save_manifest", side_effect=lambda value: review_helpers.save_manifest(value, path)):
                self.assertEqual(prepare._prepare_writes(args, inputs, manifest), 0)
                self.assertTrue(manifest["writeEnabled"])
                post_count = len(client.posts)
                self.assertEqual(prepare._prepare_writes(args, inputs, manifest), 0)
                self.assertFalse(manifest["writeEnabled"])
            self.assertEqual(len(client.posts), post_count)
            self.assertEqual(post_count, 3)  # Two new reviews, one approval; no reply.
            self.assertEqual(client.rows["76001"], original_rows["76001"])
            self.assertEqual(client.rows["76002"], original_rows["76002"])
            reserved = manifest["reservedDemoSamples"]
            self.assertEqual(reserved["status"], "READY")
            self.assertEqual(reserved["merchantReply"]["reviewId"], "76003")
            self.assertEqual(reserved["merchantReply"]["status"], "APPROVED")
            self.assertIsNone(client.rows["76003"]["merchantReply"])
            self.assertEqual(reserved["platformAudit"]["reviewId"], "76004")
            self.assertEqual(reserved["platformAudit"]["status"], "PENDING")

    def test_two_item_context_remains_compatible_and_reports_no_reserved_pair(self):
        manifest = review_helpers.initial_manifest("offline-review-set")
        prepare._prepare_reserved_samples(None, {}, {"reviewableOrderItemIds": ["74001", "74002"]}, manifest)
        self.assertEqual(manifest["reservedDemoSamples"]["status"], "NOT_PROVISIONED")

    def test_write_verification_only_consumes_primary_pair_and_preserves_reserved_pair(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            inputs = self._inputs(root)
            manifest = review_helpers.initial_manifest(inputs["datasetId"], "READY")
            client = self._client(consumed=False)
            for name, review_id in (("merchantReply", "76001"), ("platformAudit", "76002")):
                manifest["reviews"][name].update(copy.deepcopy(client.rows[review_id]))
            reserved = {"status": "READY", "merchantReply": {"reviewId": "76003", "status": "APPROVED"},
                        "platformAudit": {"reviewId": "76004", "status": "PENDING"}}
            manifest["reservedDemoSamples"] = copy.deepcopy(reserved)
            args = SimpleNamespace(base_url="http://127.0.0.1:8000", confirm_dataset_id=inputs["datasetId"],
                                   simulate_lost_reply_response=True, root=root)
            with patch.object(verify, "ApiClient", return_value=client), \
                    patch.object(verify, "login", side_effect=lambda _client, name, _actor: name), \
                    patch.object(verify, "logout"), patch.object(verify, "permission_session", return_value={}), \
                    patch.object(verify, "_review_reads", return_value=(copy.deepcopy(client.rows["76001"]), copy.deepcopy(client.rows["76002"]))), \
                    patch.object(verify, "_expected_denial_probes"), \
                    patch.object(verify, "_find_public", side_effect=lambda _client, sample: copy.deepcopy(client.rows[sample["reviewId"]])):
                self.assertEqual(verify._write_mode(args, inputs, manifest), 0)
            self.assertEqual(manifest["reservedDemoSamples"], reserved)
            self.assertTrue(client.posts)
            self.assertTrue(all("76003" not in path and "76004" not in path for path, _body, _key in client.posts))
            self.assertEqual(manifest["status"], "PASS")


if __name__ == "__main__":
    unittest.main()
