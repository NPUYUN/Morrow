#!/usr/bin/env python3
"""Verify prepared DEMO-MGMT-01 samples; mutating probes require --apply.

Read-only checks are the default. --apply must be combined with an explicit probe
flag. Inspection replay always reuses the exact persisted body/version/key. Refund
UNKNOWN is query-only; retries can only target the same persisted refundId after an
authoritative FAILED read and with the explicit local TEST adapter enabled.
"""
from __future__ import annotations

import argparse
import hashlib
import importlib.util
import json
import pathlib
import re
import sys
import time
from typing import Any
from urllib.parse import quote


ROOT = pathlib.Path(__file__).resolve().parents[3]
PREPARE_PATH = ROOT / "infra" / "local" / "scripts" / "prepare-management-aftersale-demo.py"
RUNTIME = ROOT / "infra" / "local" / ".runtime"
MANIFEST_PATH = RUNTIME / "management-demo-aftersale.json"
STATE_PATH = RUNTIME / "management-demo-aftersale-state.json"


def _load_prepare_module():
    spec = importlib.util.spec_from_file_location("prepare_management_aftersale_demo", PREPARE_PATH)
    if spec is None or spec.loader is None:
        raise RuntimeError("aftersale demo preparer unavailable")
    module = importlib.util.module_from_spec(spec)
    sys.modules[spec.name] = module
    spec.loader.exec_module(module)
    return module


demo = _load_prepare_module()


class CheckFailure(RuntimeError):
    pass


class NotRunCheck(RuntimeError):
    pass


def _require_test_refund_adapter_for_inspection() -> str:
    outcome = demo._configured_test_refund_outcome()
    if outcome is None:
        raise NotRunCheck("TEST_ADAPTER_NOT_CONFIGURED_FOR_INSPECTION_REFUND")
    return outcome


def check(name: str, passed: bool, checks: list[dict[str, Any]]) -> None:
    checks.append({"name": name, "passed": bool(passed)})
    if not passed:
        raise CheckFailure(name)


def expected_denial(client, method: str, path: str, token: str, checks: list[dict[str, Any]],
                    name: str, body: Any = None, key: str | None = None,
                    allowed: tuple[tuple[int, str], ...] = ((403, "FORBIDDEN"), (404, "NOT_FOUND"))) -> None:
    status, envelope = client.call(method, path, token=token, body=body, key=key, write=method.upper() != "GET")
    code = str(envelope.get("code", ""))
    check(name, (status, code) in allowed, checks)


def _session(client, token: str) -> dict[str, Any]:
    value = client.success("GET", "/mall4cloud_rbac/session", token=token)
    if not isinstance(value, dict) or not isinstance(value.get("permissions"), list):
        raise demo.DemoError("permission session response is invalid")
    return value


def _manifest(state: dict[str, Any], context: dict[str, Any], checks: list[dict[str, Any]], output_path: pathlib.Path) -> None:
    value = demo.update_manifest(state, context, output_path)
    value["verification"] = {"checkedAt": demo.utc_now(), "checks": checks}
    demo.save_json(output_path, value)


def _refunded_file_info(client, token: str, file_id: str) -> dict[str, Any]:
    return client.success("GET", f"/mall4cloud_biz/a/files/{quote(file_id, safe='')}", token=token)


def _inspection_body(state: dict[str, Any], aftersale: dict[str, Any], file_id: str) -> dict[str, Any]:
    lines = aftersale.get("items")
    if not isinstance(lines, list) or not lines:
        raise demo.DemoError("RETURNING_SAMPLE_HAS_NO_LINES")
    received = []
    for line in lines:
        if not isinstance(line, dict) or not demo.valid_id(line.get("orderItemId")):
            raise demo.DemoError("RETURNING_SAMPLE_LINE_INVALID")
        quantity = line.get("quantity")
        if not isinstance(quantity, int) or isinstance(quantity, bool) or quantity < 1:
            raise demo.DemoError("RETURNING_SAMPLE_QUANTITY_INVALID")
        received.append({"orderItemId": str(line["orderItemId"]), "quantity": quantity, "resellableQuantity": 0})
    return {"received": True, "resellable": False, "receivedQuantities": received,
            "evidenceFileIds": [str(file_id)], "remark": "DEMO-MGMT-01合成验货凭证验收", "version": aftersale["version"]}


def _retry_failed(client, context: dict[str, Any], state: dict[str, Any], state_path: pathlib.Path,
                  tokens: dict[str, str], sessions: dict[str, dict[str, Any]], checks: list[dict[str, Any]]) -> None:
    samples = state.get("samples", {})
    sample = samples.get("failedRefundProbe") if demo.valid_id(samples.get("failedRefundProbe", {}).get("refundId")) else samples.get("failedRefund")
    if not sample or not demo.valid_id(sample.get("refundId")):
        raise demo.DemoError("FAILED_REFUND_SAMPLE_NOT_PREPARED")
    refund_id = str(sample["refundId"])
    path = f"/mall4cloud_payment/m/refunds/{quote(refund_id, safe='')}"
    current = client.success("GET", path, token=tokens["merchantManager"])
    existing_retries = [(key, value) for key, value in state.get("intents", {}).items()
                        if key.startswith("refund-retry:") and isinstance(value, dict)
                        and value.get("refundId") == refund_id]
    if current.get("status") == "SUCCEEDED" and existing_retries:
        sample.update({"status": "SUCCEEDED", "refundStatus": "SUCCEEDED", "refundVersion": current.get("version")})
        checks.append({"name": "completed-retry-result-restored", "passed": True})
        demo.save_json(state_path, state)
        return
    if current.get("status") in {"PENDING", "PROCESSING", "UNKNOWN"} and existing_retries:
        # Once this refundId has an unresolved retry, later invocations only query it.
        sample.update({"status": current.get("status"), "refundStatus": current.get("status"),
                       "refundVersion": current.get("version")})
        checks.append({"name": "unresolved-retry-query-only", "passed": True})
        demo.save_json(state_path, state)
        return
    check("failed-refund-retry-requires-authoritative-failed", current.get("status") == "FAILED", checks)
    if current.get("status") != "FAILED":
        raise demo.DemoError("REFUND_NOT_FAILED_RETRY_REFUSED")
    check("manager-has-refund-retry", "refund:retry" in set(sessions["merchantManager"].get("permissions", [])), checks)
    if "refund:retry" not in set(sessions["merchantManager"].get("permissions", [])):
        raise demo.DemoError("REFUND_RETRY_PERMISSION_MISSING")
    if not demo._test_refund_enabled(state, "SUCCEEDED"):
        checks.append({"name": "test-adapter-enabled", "passed": False, "status": "NOT_RUN"})
        raise NotRunCheck("TEST_ADAPTER_NOT_CONFIGURED_FOR_RETRY")
    check("test-adapter-enabled", True, checks)
    version = current.get("version")
    if not isinstance(version, int) or version < 1:
        raise demo.DemoError("REFUND_VERSION_INVALID")
    body = {"version": version}
    prepared = existing_retries[-1] if existing_retries else None
    if prepared:
        name, intent = prepared
        key = intent.get("idempotencyKey")
        body = intent.get("body")
        if (not isinstance(key, str) or not isinstance(body, dict)
                or not isinstance(body.get("version"), int)):
            raise demo.DemoError("SAVED_REFUND_RETRY_KEY_MISSING")
    else:
        attempt_number = len(existing_retries) + 1
        name = "refund-retry:" + refund_id + ":" + str(version) + ":" + str(attempt_number)
        key = demo.stable_key(state["datasetId"], "RefundRetry", refund_id + ":" + str(version) + ":" + str(attempt_number))
    state["intents"][name] = {"method": "POST", "path": path + "/retry", "body": body,
                               "idempotencyKey": key, "refundId": refund_id, "status": "PREPARED"}
    demo.save_json(state_path, state)
    try:
        result = client.success("POST", path + "/retry", token=tokens["merchantManager"], body=body, key=key, write=True)
    except demo.UnknownWrite:
        state["intents"][name]["status"] = "UNKNOWN"
        demo.save_json(state_path, state)
        raise
    if str(result.get("refundId")) != refund_id:
        raise demo.DemoError("RETRY_CHANGED_REFUND_ID")
    state["intents"][name]["status"] = "SUCCEEDED"
    state["intents"][name]["result"] = {"status": result.get("status"), "version": result.get("version")}
    sample.update({"status": result.get("status"), "refundStatus": result.get("status"),
                   "refundVersion": result.get("version")})
    demo.save_json(state_path, state)
    check("failed-retry-reuses-same-refund-id", str(result.get("refundId")) == refund_id, checks)


def _retry_provider_proof(client, context: dict[str, Any], state: dict[str, Any], state_path: pathlib.Path,
                          tokens: dict[str, str], sessions: dict[str, dict[str, Any]],
                          checks: list[dict[str, Any]], max_wait: int = 90) -> None:
    """New isolated TEST proof; never recycle an existing unresolved retry intent."""
    env = demo.parse_local_env()
    if (env.get("MORROW_PAYMENT_ADAPTER", "").strip().lower() != "test"
            or env.get("MORROW_PAYMENT_TEST_REFUND_OUTCOME", "").strip().upper() != "FAILED"
            or env.get("MORROW_PAYMENT_TEST_REFUND_RETRY_OUTCOME", "").strip().upper() != "SUCCEEDED"):
        raise NotRunCheck("TEST_FIRST_FAILED_RETRY_SUCCEEDED_NOT_CONFIGURED")
    permissions = set(sessions["merchantManager"].get("permissions", []))
    if not {"aftersale:read", "aftersale:review", "refund:retry"}.issubset(permissions):
        raise CheckFailure("provider-proof-manager-permissions")
    plan = state.get("plan") or {}
    review_ids = plan.get("reviewableOrderItemIds", [])
    order_id = plan.get("reviewOrderId")
    if (state.get("datasetId") != context.get("datasetId") or not demo.valid_id(order_id)
            or not isinstance(review_ids, list) or len(review_ids) < 4
            or not all(demo.valid_id(value) for value in review_ids[:4])
            or len({str(value) for value in review_ids[:4]}) != 4):
        raise demo.DemoError("PROVIDER_PROOF_REQUIRES_FOUR_ORIGINAL_REVIEW_LINES")
    source_id = str(review_ids[0])  # The first two were consumed by review verification.
    order_id = str(order_id)
    if any(str(row.get("orderItemId")) == source_id for row in plan.get("cases", {}).values() if isinstance(row, dict)):
        raise demo.DemoError("PROVIDER_PROOF_SOURCE_IS_AN_EXISTING_AFTERSALE_SAMPLE")
    proof = state.get("validationProbe")
    if proof is None:
        proof = {"kind": "TEST_FAILED_THEN_RETRY_SUCCEEDED", "status": "PREPARED",
                 "sourceOrderId": order_id, "sourceOrderItemId": source_id,
                 "retainedReviewOrderItemIds": [str(value) for value in review_ids[2:4]],
                 "createdAt": demo.utc_now()}
        state["validationProbe"] = proof
        demo.save_json(state_path, state)
    elif (not isinstance(proof, dict) or proof.get("sourceOrderId") != order_id
          or proof.get("sourceOrderItemId") != source_id):
        raise demo.DemoError("PROVIDER_PROOF_SOURCE_CHANGED_REFUSED")
    consumer, manager = tokens["consumerOwner"], tokens["merchantManager"]
    apply_name = "provider-proof:apply:" + source_id
    review_name = "provider-proof:review:" + source_id
    try:
        if not demo.valid_id(proof.get("aftersaleId")):
            saved = state.setdefault("intents", {}).get(apply_name)
            if saved:
                body, key = saved.get("body"), saved.get("idempotencyKey")
                if (not isinstance(body, dict) or body.get("orderId") != order_id
                        or len(body.get("items", [])) != 1
                        or body["items"][0].get("orderItemId") != source_id or not isinstance(key, str)):
                    raise demo.DemoError("PROVIDER_PROOF_APPLICATION_INTENT_MISMATCH")
            else:
                order = client.success("GET", "/mall4cloud_order/p/myOrder/order_detail?orderId=" + quote(order_id, safe=""), token=consumer)
                check("provider-proof-completed-owned-order", order.get("status") == 5
                      and order.get("isPayed") == 1 and str(order.get("shopId")) == str(context["shops"]["primaryShopId"]), checks)
                eligibility = client.success("GET", "/mall4cloud_order/a/orders/" + quote(order_id, safe="") + "/aftersale-eligibility", token=consumer)
                line = next((row for row in eligibility.get("items", []) if isinstance(row, dict)
                             and str(row.get("orderItemId")) == source_id), None)
                if (not line or "REFUND_ONLY" not in line.get("allowedTypes", [])
                        or line.get("refundableQuantity") != 1
                        or not isinstance(line.get("refundableFee"), int) or line["refundableFee"] < 1
                        or not isinstance(order.get("version"), int)):
                    raise NotRunCheck("FIRST_CONSUMED_REVIEW_LINE_NOT_REFUNDABLE_NO_FALLBACK")
                body = {"orderId": order_id, "items": [{"orderItemId": source_id, "quantity": 1,
                         "refundGoodsFee": line["refundableFee"]}], "type": "REFUND_ONLY", "reasonCode": "OTHER",
                        "description": "DEMO-MGMT-01 independent TEST retry provider proof", "refundFreightFee": 0,
                        "evidenceFileIds": [], "version": order["version"]}
                key = demo.stable_key(state["datasetId"], "ProviderProofApply", source_id)
            created = demo._write_intent(client, state, state_path, apply_name, consumer, "POST",
                                        "/mall4cloud_order/a/aftersales", body, key)
            if not isinstance(created, dict) or not demo.valid_id(created.get("aftersaleId")):
                raise demo.UnknownWrite("provider proof application ID unknown; retain original application intent")
            proof["aftersaleId"] = str(created["aftersaleId"])
            demo.save_json(state_path, state)
        after_id = str(proof["aftersaleId"])
        after_path = "/mall4cloud_order/m/aftersales/" + quote(after_id, safe="")
        current_after = client.success("GET", after_path, token=manager)
        check("provider-proof-aftersale-scope", str(current_after.get("orderId")) == order_id
              and str(current_after.get("shopId")) == str(context["shops"]["primaryShopId"]), checks)
        if current_after.get("status") == "PENDING_REVIEW":
            saved = state.setdefault("intents", {}).get(review_name)
            body = saved.get("body") if saved else {"decision": "APPROVE", "reason": "DEMO-MGMT-01 TEST retry proof", "version": current_after["version"]}
            key = saved.get("idempotencyKey") if saved else demo.stable_key(state["datasetId"], "ProviderProofReview", after_id)
            current_after = demo._write_intent(client, state, state_path, review_name, manager, "POST", after_path + "/review", body, key)
        deadline = time.monotonic() + max_wait
        refund = None
        while True:
            current_after = client.success("GET", after_path, token=manager)
            refund_id = current_after.get("refundId")
            if demo.valid_id(refund_id):
                if proof.get("refundId") and str(proof["refundId"]) != str(refund_id):
                    raise CheckFailure("provider-proof-refund-id-changed")
                proof["refundId"] = str(refund_id)
                refund = client.success("GET", "/mall4cloud_payment/m/refunds/" + quote(str(refund_id), safe=""), token=manager)
                if refund.get("status") in {"FAILED", "SUCCEEDED"}:
                    break
            if time.monotonic() >= deadline:
                raise demo.UnknownWrite("provider proof initial refund remains unresolved; query the same IDs")
            time.sleep(1)
        refund_id = str(proof["refundId"])
        path = "/mall4cloud_payment/m/refunds/" + quote(refund_id, safe="")
        retry_name = "provider-proof:retry:" + refund_id
        saved_retry = state.setdefault("intents", {}).get(retry_name)
        if refund.get("status") == "SUCCEEDED":
            check("provider-proof-completed-original-retry-restored", saved_retry is not None and isinstance(proof.get("initialFailedVersion"), int), checks)
        else:
            if not isinstance(proof.get("initialFailedVersion"), int):
                check("provider-proof-first-refund-authoritatively-failed", refund.get("status") == "FAILED"
                      and isinstance(refund.get("version"), int) and refund["version"] >= 1, checks)
                proof["initialFailedVersion"] = refund["version"]
                proof["firstFailedObservedAt"] = demo.utc_now()
                demo.save_json(state_path, state)
            if saved_retry and saved_retry.get("status") == "SUCCEEDED":
                raise NotRunCheck("PROVIDER_PROOF_RETRY_STILL_FAILED_ORIGINAL_COMPLETED_INTENT_RETAINED")
            body = saved_retry.get("body") if saved_retry else {"version": proof["initialFailedVersion"]}
            key = saved_retry.get("idempotencyKey") if saved_retry else demo.stable_key(state["datasetId"], "ProviderProofRetry", refund_id)
            if not isinstance(body, dict) or body.get("version") != proof["initialFailedVersion"] or not isinstance(key, str):
                raise demo.DemoError("PROVIDER_PROOF_RETRY_INTENT_MISMATCH")
            result = demo._write_intent(client, state, state_path, retry_name, manager, "POST", path + "/retry", body, key)
            check("provider-proof-retry-preserves-refund-id", str(result.get("refundId")) == refund_id, checks)
            deadline = time.monotonic() + max_wait
            while True:
                refund = client.success("GET", path, token=manager)
                if refund.get("status") == "SUCCEEDED":
                    break
                if refund.get("status") == "FAILED":
                    proof["status"] = "FAILED"
                    demo.save_json(state_path, state)
                    raise NotRunCheck("PROVIDER_PROOF_RETRY_DID_NOT_SUCCEED_ORIGINAL_INTENT_RETAINED")
                if time.monotonic() >= deadline:
                    raise demo.UnknownWrite("provider proof retry remains unresolved; query the same refundId")
                time.sleep(1)
        check("provider-proof-failed-to-succeeded", refund.get("status") == "SUCCEEDED"
              and str(refund.get("refundId")) == refund_id, checks)
        proof.update({"status": "SUCCEEDED", "refundStatus": "SUCCEEDED", "refundVersion": refund.get("version"),
                      "completedAt": demo.utc_now(), "retryIntentName": retry_name})
        demo.save_json(state_path, state)
    except demo.UnknownWrite:
        proof["status"] = "UNKNOWN"
        demo.save_json(state_path, state)
        raise


def _submit_inspection(client, state: dict[str, Any], state_path: pathlib.Path,
                       tokens: dict[str, str], checks: list[dict[str, Any]]) -> None:
    sample = state.get("samples", {}).get("returning")
    attachment = state.get("inspectionFile")
    if not sample or not demo.valid_id(sample.get("aftersaleId")):
        raise demo.DemoError("RETURNING_SAMPLE_NOT_PREPARED")
    if not isinstance(attachment, dict) or attachment.get("status") != "READY" or not demo.valid_id(attachment.get("fileId")):
        raise demo.DemoError("NON_READY_FILE_CANNOT_BE_SUBMITTED")
    after_id, file_id = str(sample["aftersaleId"]), str(attachment["fileId"])
    info = _refunded_file_info(client, tokens["merchantManager"], file_id)
    check("inspection-file-server-status-ready", info.get("status") == "READY", checks)
    if info.get("status") != "READY":
        raise demo.DemoError("NON_READY_FILE_CANNOT_BE_SUBMITTED")
    current = client.success("GET", f"/mall4cloud_order/m/aftersales/{quote(after_id, safe='')}", token=tokens["merchantManager"])
    if current.get("status") in {"REFUNDING", "COMPLETED"}:
        evidence = current.get("inspectionEvidence")
        evidence_ids = [str(row.get("fileId")) for row in evidence if isinstance(row, dict)] if isinstance(evidence, list) else []
        check("inspection-replay-already-transitioned", current.get("status") in {"REFUNDING", "COMPLETED"}, checks)
        check("inspection-file-claimed-once", evidence_ids.count(file_id) == 1, checks)
        sample.update({"status": current.get("status"), "aftersaleStatus": current.get("status"),
                       "version": current.get("version"), "refundId": current.get("refundId")})
        demo.save_json(state_path, state)
        return
    if current.get("status") != "RETURNING":
        raise demo.DemoError("AFTERSALE_NOT_RETURNING")
    path = f"/mall4cloud_order/m/aftersales/{after_id}/inspect"
    name = "inspection:" + after_id
    intent = state.setdefault("intents", {}).get(name)
    if intent:
        body = intent.get("body")
        key = intent.get("idempotencyKey")
        if (not isinstance(body, dict) or body.get("evidenceFileIds") != [file_id]
                or body.get("version") != current.get("version") or not isinstance(key, str)):
            # Version may advance if the server accepted the original request. In that
            # case current status should already be beyond RETURNING; do not rewrite intent.
            raise demo.DemoError("INSPECTION_INTENT_VERSION_MISMATCH")
    else:
        body = _inspection_body(state, current, file_id)
        key = demo.stable_key(state["datasetId"], "AfterInspect", after_id)
        state["intents"][name] = {"method": "POST", "path": path, "body": body,
                                  "idempotencyKey": key, "status": "PREPARED"}
        demo.save_json(state_path, state)
    try:
        result = client.success("POST", path, token=tokens["merchantManager"], body=body, key=key, write=True)
    except demo.UnknownWrite:
        state["intents"][name]["status"] = "UNKNOWN"
        demo.save_json(state_path, state)
        raise
    if str(result.get("aftersaleId")) != after_id:
        raise demo.DemoError("INSPECTION_CHANGED_AFTERSALE_ID")
    state["intents"][name]["status"] = "SUCCEEDED"
    state["intents"][name]["result"] = {"status": result.get("status"), "version": result.get("version"),
                                         "fileIds": [file_id]}
    sample.update({"status": result.get("status"), "version": result.get("version"), "refundId": result.get("refundId")})
    demo.save_json(state_path, state)
    check("inspection-response-uses-original-aftersale", str(result.get("aftersaleId")) == after_id, checks)


def _negative_probes(client, context: dict[str, Any], state: dict[str, Any], state_path: pathlib.Path,
                    tokens: dict[str, str], checks: list[dict[str, Any]]) -> None:
    returning = state.get("samples", {}).get("returning", {})
    target = state.get("samples", {}).get("returningProbeTarget", {})
    if not demo.valid_id(returning.get("aftersaleId")) or not demo.valid_id(target.get("aftersaleId")):
        raise demo.DemoError("CROSS_AFTERSALE_PROBE_TARGET_MISSING")
    file_row = state.get("inspectionFile")
    if not isinstance(file_row, dict) or file_row.get("status") != "READY":
        raise demo.DemoError("READY_INSPECTION_FILE_REQUIRED_FOR_CROSS_CONTEXT_PROBE")
    file_id = str(file_row["fileId"])
    source_detail = client.success("GET", f"/mall4cloud_order/m/aftersales/{quote(str(returning['aftersaleId']), safe='')}", token=tokens["merchantManager"])
    check("negative-probes-source-still-returning", source_detail.get("status") == "RETURNING", checks)
    if source_detail.get("status") != "RETURNING":
        raise demo.DemoError("NEGATIVE_PROBES_REQUIRE_RETURNING_SOURCE")
    target_id = str(target["aftersaleId"])
    target_detail = client.success("GET", f"/mall4cloud_order/m/aftersales/{quote(target_id, safe='')}", token=tokens["merchantManager"])
    check("second-target-remains-returning", target_detail.get("status") == "RETURNING", checks)
    if target_detail.get("status") != "RETURNING":
        raise demo.DemoError("CROSS_AFTERSALE_PROBE_TARGET_NOT_RETURNING")
    wrong_body = _inspection_body(state, target_detail, file_id)
    wrong_body["version"] = target_detail["version"]
    key = demo.stable_key(state["datasetId"], "WrongAfterInspect", target_id)
    expected_denial(client, "POST", f"/mall4cloud_order/m/aftersales/{quote(target_id, safe='')}/inspect",
                    tokens["merchantManager"], checks, "file-from-other-aftersale-rejected",
                    wrong_body, key, allowed=((403, "FILE_CONTEXT_MISMATCH"), (409, "FILE_CONTEXT_MISMATCH"),
                                              (422, "FILE_CONTEXT_MISMATCH"), (404, "NOT_FOUND"),
                                              (409, "FILE_NOT_READY"), (422, "FILE_NOT_READY")))

    # An owned ticket is deliberately left unuploaded: it must never be accepted as evidence.
    digest = hashlib.sha256(demo.PNG_BYTES).hexdigest()
    ticket_body = {"scene": "AFTERSALE_INSPECTION", "contextId": str(returning["aftersaleId"]),
                   "fileName": "management-inspection-not-ready.png", "contentType": "image/png",
                   "size": len(demo.PNG_BYTES), "sha256": digest}
    saved_probe = next((row for row in state.get("negativeProbeFiles", [])
                        if isinstance(row, dict) and row.get("contextId") == str(returning["aftersaleId"])), None)
    if saved_probe:
        nonready_id = str(saved_probe["fileId"])
        nonready_info = _refunded_file_info(client, tokens["merchantManager"], nonready_id)
        if nonready_info.get("status") != "UPLOADING":
            raise demo.UnknownWrite("saved non-READY probe file changed state; do not issue another ticket")
    else:
        intent_name = "file-ticket:nonready-probe"
        if state.setdefault("intents", {}).get(intent_name):
            raise demo.UnknownWrite("non-READY ticket outcome is unresolved; do not issue a duplicate ticket")
        state["intents"][intent_name] = {"method": "POST", "path": "/mall4cloud_biz/a/files/upload-ticket",
                                          "body": ticket_body, "status": "PREPARED"}
        demo.save_json(state_path, state)
        try:
            ticket = client.success("POST", "/mall4cloud_biz/a/files/upload-ticket", token=tokens["merchantManager"], body=ticket_body, write=True)
        except demo.UnknownWrite:
            state["intents"][intent_name]["status"] = "UNKNOWN"
            demo.save_json(state_path, state)
            raise
        if not isinstance(ticket, dict) or not demo.valid_id(ticket.get("fileId")):
            state["intents"][intent_name]["status"] = "INVALID_RESPONSE"
            demo.save_json(state_path, state)
            raise demo.DemoError("NON_READY_TICKET_INVALID")
        nonready_id = str(ticket["fileId"])
        state.setdefault("negativeProbeFiles", []).append({"fileId": nonready_id, "status": "TICKETED",
                                                            "contextId": str(returning["aftersaleId"])})
        state["intents"][intent_name]["status"] = "SUCCEEDED"
        state["intents"][intent_name]["result"] = {"fileId": nonready_id}
        demo.save_json(state_path, state)
    returning_detail = client.success("GET", f"/mall4cloud_order/m/aftersales/{quote(str(returning['aftersaleId']), safe='')}", token=tokens["merchantManager"])
    body = _inspection_body(state, returning_detail, nonready_id)
    key2 = demo.stable_key(state["datasetId"], "NonReadyInspect", str(returning["aftersaleId"]))
    expected_denial(client, "POST", f"/mall4cloud_order/m/aftersales/{quote(str(returning['aftersaleId']), safe='')}/inspect",
                    tokens["merchantManager"], checks, "ticket-only-file-rejected", body, key2,
                    allowed=((409, "FILE_NOT_READY"), (422, "FILE_NOT_READY"), (403, "FILE_NOT_READY")))

    # Cross-shop actor cannot read or acquire an upload ticket for the primary shop's case.
    expected_denial(client, "GET", f"/mall4cloud_order/m/aftersales/{quote(str(returning['aftersaleId']), safe='')}",
                    tokens["foreignMerchant"], checks, "foreign-shop-aftersale-read-denied")
    foreign_ticket_body = dict(ticket_body)
    foreign_ticket_body["contextId"] = str(returning["aftersaleId"])
    expected_denial(client, "POST", "/mall4cloud_biz/a/files/upload-ticket", tokens["foreignMerchant"], checks,
                    "foreign-shop-file-ticket-denied", foreign_ticket_body, allowed=((403, "FORBIDDEN"), (404, "NOT_FOUND")))


def run(args: argparse.Namespace) -> dict[str, Any]:
    context, reason = demo.load_context()
    output_path = pathlib.Path(args.output)
    if context is None:
        manifest = demo.read_json(output_path) or demo.empty_manifest(status="NOT_RUN")
        has_samples = any(row.get("aftersaleId") or row.get("orderId")
                          for row in manifest.get("samples", {}).values() if isinstance(row, dict))
        if not has_samples:
            manifest["status"] = "NOT_RUN"
        manifest["verification"] = {"checkedAt": demo.utc_now(), "result": "NOT_RUN", "reason": reason}
        demo.save_json(output_path, manifest)
        return {"status": "NOT_RUN", "reason": reason}
    state_path = pathlib.Path(args.state)
    state = demo.read_json(state_path)
    if state is None:
        manifest = demo.read_json(output_path) or demo.empty_manifest(context.get("datasetId"), "NOT_RUN")
        has_samples = any(row.get("aftersaleId") or row.get("orderId")
                          for row in manifest.get("samples", {}).values() if isinstance(row, dict))
        if not has_samples:
            manifest["status"] = "NOT_RUN"
        manifest["verification"] = {"checkedAt": demo.utc_now(), "result": "NOT_RUN",
                                    "reason": "AFTERSALE_DEMO_SAMPLES_NOT_PREPARED"}
        demo.save_json(output_path, manifest)
        return {"status": "NOT_RUN", "reason": "AFTERSALE_DEMO_SAMPLES_NOT_PREPARED"}
    if state.get("datasetId") != context["datasetId"]:
        raise demo.DemoError("DATASET_CHANGED_SAVED_INTENTS_PRESERVED")
    if args.apply and args.confirm_dataset_id != context["datasetId"]:
        raise demo.DemoError("DATASET_CONFIRMATION_MISMATCH")
    if (args.retry_failed or args.retry_provider_proof or args.submit_inspection or args.negative_probes or args.upload_ready) and not args.apply:
        raise demo.DemoError("MUTATING_PROBE_REQUIRES_APPLY")
    if args.apply and not args.resume:
        raise demo.DemoError("MUTATING_PROBE_REQUIRES_RESUME")

    client = demo.ApiClient(context["gateway"])
    tokens: dict[str, str] = {}
    checks: list[dict[str, Any]] = []
    try:
        for name in ("consumerOwner", "merchantManager", "merchantReader", "foreignMerchant"):
            tokens[name] = demo.login(client, context, name)
        sessions = {name: _session(client, token) for name, token in tokens.items()}
        primary_shop = str(context["shops"]["primaryShopId"])
        foreign_shop = str(context["shops"]["foreignShopId"])
        check("manager-sysType-and-shop", sessions["merchantManager"].get("sysType") == 1 and str(sessions["merchantManager"].get("tenantId")) == primary_shop, checks)
        check("reader-sysType-and-shop", sessions["merchantReader"].get("sysType") == 1 and str(sessions["merchantReader"].get("tenantId")) == primary_shop, checks)
        check("foreign-merchant-shop", sessions["foreignMerchant"].get("sysType") == 1 and str(sessions["foreignMerchant"].get("tenantId")) == foreign_shop, checks)
        check("consumer-sysType", sessions["consumerOwner"].get("sysType") == 0, checks)
        manager_permissions = set(sessions["merchantManager"].get("permissions", []))
        reader_permissions = set(sessions["merchantReader"].get("permissions", []))
        check("manager-aftersale-read", "aftersale:read" in manager_permissions, checks)
        check("manager-aftersale-review", "aftersale:review" in manager_permissions, checks)
        check("manager-aftersale-inspect", "aftersale:inspect" in manager_permissions, checks)
        check("reader-read-only", "aftersale:read" in reader_permissions and not ({"aftersale:review", "aftersale:inspect", "refund:retry"} & reader_permissions), checks)

        for name, sample in state.get("samples", {}).items():
            if not isinstance(sample, dict) or not demo.valid_id(sample.get("aftersaleId")):
                continue
            after_id = str(sample["aftersaleId"])
            current = client.success("GET", f"/mall4cloud_order/m/aftersales/{quote(after_id, safe='')}", token=tokens["merchantManager"])
            check(f"{name}-shop-owner", str(current.get("shopId")) == primary_shop, checks)
            check(f"{name}-status-readable", isinstance(current.get("status"), str), checks)
            sample.update({"aftersaleStatus": current.get("status"), "version": current.get("version"),
                           "refundId": str(current.get("refundId")) if current.get("refundId") else None})
            consumer = client.success("GET", f"/mall4cloud_order/a/aftersales/{quote(after_id, safe='')}", token=tokens["consumerOwner"])
            check(f"{name}-consumer-owner-same-id", str(consumer.get("aftersaleId")) == after_id, checks)
            expected_denial(client, "GET", f"/mall4cloud_order/m/aftersales/{quote(after_id, safe='')}",
                            tokens["foreignMerchant"], checks, f"{name}-foreign-shop-denied")
            expected_denial(client, "GET", f"/mall4cloud_order/m/aftersales/{quote(after_id, safe='')}",
                            tokens["consumerOwner"], checks, f"{name}-consumer-management-denied")
        for name in ("failedRefund", "unknownRefund"):
            sample = state.get("samples", {}).get(name, {})
            refund_id = sample.get("refundId")
            if not demo.valid_id(refund_id):
                continue
            refund_id = str(refund_id)
            path = f"/mall4cloud_payment/m/refunds/{quote(refund_id, safe='')}"
            merchant_refund = client.success("GET", path, token=tokens["merchantManager"])
            check(f"{name}-refund-id-stable", str(merchant_refund.get("refundId")) == refund_id, checks)
            check(f"{name}-trusted-version", isinstance(merchant_refund.get("version"), int) and merchant_refund["version"] >= 1, checks)
            check(f"{name}-belongs-to-sample", str(merchant_refund.get("aftersaleId")) == str(sample.get("aftersaleId")), checks)
            current_aftersale = client.success("GET", f"/mall4cloud_order/m/aftersales/{quote(str(sample['aftersaleId']), safe='')}", token=tokens["merchantManager"])
            sample.update({"aftersaleStatus": current_aftersale.get("status"),
                           "status": merchant_refund.get("status"), "refundStatus": merchant_refund.get("status"),
                           "refundVersion": merchant_refund.get("version"),
                           "refundId": refund_id})
            own_refund = client.success("GET", f"/mall4cloud_payment/a/refunds/{quote(refund_id, safe='')}", token=tokens["consumerOwner"])
            check(f"{name}-consumer-refund-same-id", str(own_refund.get("refundId")) == refund_id, checks)
            expected_denial(client, "GET", path, tokens["foreignMerchant"], checks, f"{name}-foreign-refund-denied")
            if name == "unknownRefund" and merchant_refund.get("status") == "UNKNOWN":
                second = client.success("GET", path, token=tokens["merchantManager"])
                check("unknown-refund-remains-query-only", str(second.get("refundId")) == refund_id, checks)
                check("unknown-refund-no-new-intent", not any(k.startswith("refund-retry:") and v.get("refundId") == refund_id for k, v in state.get("intents", {}).items()), checks)
            if name == "failedRefund" and merchant_refund.get("status") == "FAILED" and args.negative_probes:
                retry_body = {"version": merchant_refund["version"]}
                retry_key = demo.stable_key(state["datasetId"], "UnauthorizedRefundRetry", refund_id + ":reader")
                expected_denial(client, "POST", path + "/retry", tokens["merchantReader"], checks,
                                "reader-cannot-retry-refund", retry_body, retry_key)

        attachment = state.get("inspectionFile")
        if isinstance(attachment, dict) and demo.valid_id(attachment.get("fileId")):
            file_id = str(attachment["fileId"])
            info = _refunded_file_info(client, tokens["merchantManager"], file_id)
            check("inspection-file-status-is-authoritative", info.get("status") == attachment.get("status"), checks)
            check("only-ready-file-is-published", (attachment.get("status") == "READY") == (info.get("status") == "READY"), checks)

        if args.upload_ready:
            demo._ensure_inspection_file(client, state, state_path, tokens, max_wait=args.scan_wait_seconds)
            check("upload-chain-reached-server-ready", state.get("inspectionFile", {}).get("status") == "READY", checks)
        if args.negative_probes:
            _negative_probes(client, context, state, state_path, tokens, checks)
        if args.submit_inspection:
            _require_test_refund_adapter_for_inspection()
            checks.append({"name": "inspection-refund-test-adapter", "passed": True})
            _submit_inspection(client, state, state_path, tokens, checks)
        if args.retry_failed:
            _retry_failed(client, context, state, state_path, tokens, sessions, checks)
        if args.retry_provider_proof:
            _retry_provider_proof(client, context, state, state_path, tokens, sessions, checks,
                                  max_wait=args.refund_wait_seconds)

        manifest = demo.update_manifest(state, context, pathlib.Path(args.output))
        manifest["verification"] = {"checkedAt": demo.utc_now(), "checks": checks,
                                    "result": "PASS" if all(row["passed"] for row in checks) else "FAILED"}
        demo.save_json(pathlib.Path(args.output), manifest)
        return {"status": "PASS" if all(row["passed"] for row in checks) else "FAILED",
                "checksPassed": sum(1 for row in checks if row["passed"]), "checksTotal": len(checks),
                "output": demo.path_label(pathlib.Path(args.output))}
    finally:
        demo.logout(client, tokens)


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apply", action="store_true", help="allow explicitly selected upload/inspection/retry probes")
    parser.add_argument("--confirm-dataset-id")
    parser.add_argument("--resume", action="store_true", help="reuse the saved aftersale IDs, file ID, bodies and keys")
    parser.add_argument("--upload-ready", action="store_true", help="perform/recover FILE-001 through FILE-003")
    parser.add_argument("--submit-inspection", action="store_true", help="submit saved READY evidence using the original intent")
    parser.add_argument("--retry-failed", action="store_true", help="retry only an authoritative FAILED refund on the same refundId")
    parser.add_argument("--retry-provider-proof", action="store_true", help="independent TEST first-FAILED/retry-SUCCEEDED proof using the first consumed review line")
    parser.add_argument("--negative-probes", action="store_true", help="run explicit cross-shop/context/non-READY rejection probes")
    parser.add_argument("--scan-wait-seconds", type=int, default=120)
    parser.add_argument("--refund-wait-seconds", type=int, default=90)
    parser.add_argument("--output", default=str(MANIFEST_PATH))
    parser.add_argument("--state", default=str(STATE_PATH))
    return parser


def main(argv: list[str] | None = None) -> int:
    args = build_parser().parse_args(argv)
    try:
        result = run(args)
        print(json.dumps(result, ensure_ascii=False))
        return 0 if result.get("status") in {"PASS", "NOT_RUN"} else 1
    except demo.UnknownWrite as exc:
        context, _ = demo.load_context()
        state = demo.read_json(pathlib.Path(args.state))
        if context and state and state.get("datasetId") == context.get("datasetId"):
            manifest = demo.update_manifest(state, context, pathlib.Path(args.output))
            manifest["status"] = "UNKNOWN"
            manifest["verification"] = {"checkedAt": demo.utc_now(), "result": "UNKNOWN", "reason": str(exc)}
            demo.save_json(pathlib.Path(args.output), manifest)
        print(json.dumps({"status": "UNKNOWN", "reason": str(exc),
                          "state": demo.path_label(pathlib.Path(args.state))}, ensure_ascii=False))
        return 2
    except NotRunCheck as exc:
        context, _ = demo.load_context()
        state = demo.read_json(pathlib.Path(args.state))
        if context and state and state.get("datasetId") == context.get("datasetId"):
            manifest = demo.update_manifest(state, context, pathlib.Path(args.output))
            manifest["status"] = "PARTIAL"
            manifest["verification"] = {"checkedAt": demo.utc_now(), "result": "NOT_RUN", "reason": str(exc)}
            demo.save_json(pathlib.Path(args.output), manifest)
        print(json.dumps({"status": "NOT_RUN", "reason": str(exc)}, ensure_ascii=False))
        return 0
    except (demo.DemoError, demo.ApiFailure, CheckFailure) as exc:
        context, _ = demo.load_context()
        state = demo.read_json(pathlib.Path(args.state))
        if context and state and state.get("datasetId") == context.get("datasetId"):
            manifest = demo.update_manifest(state, context, pathlib.Path(args.output))
            manifest["status"] = "PARTIAL"
            manifest["verification"] = {"checkedAt": demo.utc_now(), "result": "FAILED", "reason": str(exc)}
            demo.save_json(pathlib.Path(args.output), manifest)
        print(json.dumps({"status": "FAILED", "reason": str(exc)}, ensure_ascii=False))
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
