#!/usr/bin/env python3
"""Read or explicitly verify the DEMO-MGMT-01 review workflow.

Default mode is plan-only. --read-only logs in, performs business GETs, then logs out.
Positive replies/audits are sent only with --write and the exact --confirm-dataset-id. The optional lost-response
simulation discards one successful reply response locally; it does not fault-inject a service.
"""
from __future__ import annotations

import argparse
import json
import pathlib
import sys
from urllib.parse import quote

from management_review_demo import (
    ACTOR_TYPES,
    ROOT,
    REVIEWS_PATH,
    ApiClient,
    ApiFailure,
    DemoContextError,
    DemoTransportError,
    UnknownResult,
    actor_has_review_read,
    append_step,
    expect_denied,
    initial_manifest,
    load_inputs,
    login,
    logout,
    manifest_sample,
    merge_steps,
    page_rows,
    permission_session,
    read_manifest,
    reply_is_applied,
    safe_error,
    save_manifest,
    stable_key,
    validate_review_permissions,
)


def _path_for_review(prefix, review_id):
    return prefix + "/" + quote(str(review_id), safe="")


def _require_sample(sample, label):
    if not sample.get("reviewId") or not sample.get("orderItemId"):
        raise DemoContextError(f"{label} sample is not prepared")


def _find_by_id(rows, review_id):
    return next((row for row in rows if isinstance(row, dict) and str(row.get("reviewId")) == str(review_id)), None)


def _find_public(client, sample):
    if not sample.get("spuId"):
        raise DemoContextError("review sample has no spuId")
    data = client.success(
        "GET",
        "/mall4cloud_product/ua/spu/" + quote(str(sample["spuId"]), safe="") + "/reviews?pageNum=1&pageSize=100",
    )
    rows = data.get("list") if isinstance(data, dict) else None
    if not isinstance(rows, list):
        raise DemoTransportError("public review page is invalid")
    return _find_by_id(rows, sample["reviewId"])


def _review_reads(client, tokens, sessions, manifest, inputs, report_steps):
    reply_sample = manifest_sample(manifest, "merchantReply")
    audit_sample = manifest_sample(manifest, "platformAudit")
    _require_sample(reply_sample, "merchantReply")
    _require_sample(audit_sample, "platformAudit")

    manager_permissions = sessions["merchantManager"]["permissions"]
    validate_review_permissions("merchantManager", manager_permissions)
    if not actor_has_review_read(1, manager_permissions):
        raise DemoContextError("merchantManager is missing review:read")
    manager_page = client.success(
        "GET", "/mall4cloud_product/m/reviews/page?pageNum=1&pageSize=100",
        token=tokens["merchantManager"],
    )
    if _find_by_id(page_rows(manager_page), reply_sample["reviewId"]) is None:
        raise DemoContextError("primary merchant cannot find its review sample")
    manager_detail = client.success(
        "GET", _path_for_review("/mall4cloud_product/m/reviews", reply_sample["reviewId"]),
        token=tokens["merchantManager"],
    )
    if str(manager_detail.get("orderItemId")) != str(reply_sample["orderItemId"]):
        raise DemoTransportError("merchant detail order item does not match the sample manifest")
    report_steps.append({"name": "merchant-own-review-read", "status": "PASS"})

    reader_permissions = sessions["merchantReader"]["permissions"]
    validate_review_permissions("merchantReader", reader_permissions)
    if not actor_has_review_read(1, reader_permissions) or "review:reply" in reader_permissions:
        raise DemoContextError("merchantReader must be read-only for review management")
    client.success(
        "GET", "/mall4cloud_product/m/reviews/page?pageNum=1&pageSize=10",
        token=tokens["merchantReader"],
    )
    report_steps.append({"name": "merchant-reader-list", "status": "PASS", "replyPermission": "ABSENT"})

    foreign = expect_denied(
        client, "GET", _path_for_review("/mall4cloud_product/m/reviews", reply_sample["reviewId"]),
        tokens["foreignMerchant"], allowed_codes=("NOT_FOUND", "FORBIDDEN"),
    )
    report_steps.append({"name": "foreign-shop-isolation", "status": "PASS", **foreign})

    auditor_permissions = sessions["platformAuditor"]["permissions"]
    validate_review_permissions("platformAuditor", auditor_permissions)
    if "review:audit" not in auditor_permissions:
        raise DemoContextError("platformAuditor is missing review:audit")
    platform_page = client.success(
        "GET", "/mall4cloud_product/p/reviews/page?pageNum=1&pageSize=100&status=PENDING",
        token=tokens["platformAuditor"],
    )
    detail = client.success(
        "GET", _path_for_review("/mall4cloud_product/p/reviews", audit_sample["reviewId"]),
        token=tokens["platformAuditor"],
    )
    if detail.get("status") == "PENDING" and _find_by_id(page_rows(platform_page), audit_sample["reviewId"]) is None:
        raise DemoContextError("pending review sample is absent from the platform audit queue")
    report_steps.append({"name": "platform-audit-read", "status": "PASS", "reviewStatus": detail.get("status")})

    validate_review_permissions("platformRestricted", sessions["platformRestricted"]["permissions"])
    restricted = expect_denied(
        client, "GET", "/mall4cloud_product/p/reviews/page?pageNum=1&pageSize=1",
        tokens["platformRestricted"], allowed_codes=("FORBIDDEN",),
    )
    report_steps.append({"name": "platform-without-audit-denied", "status": "PASS", **restricted})
    validate_review_permissions("consumerOwner", sessions["consumerOwner"]["permissions"])
    platform_to_merchant = expect_denied(
        client, "GET", "/mall4cloud_product/m/reviews/page?pageNum=1&pageSize=1",
        tokens["platformAuditor"], allowed_codes=("FORBIDDEN",),
    )
    consumer_to_platform = expect_denied(
        client, "GET", "/mall4cloud_product/p/reviews/page?pageNum=1&pageSize=1",
        tokens["consumerOwner"], allowed_codes=("FORBIDDEN",),
    )
    consumer_to_merchant = expect_denied(
        client, "GET", "/mall4cloud_product/m/reviews/page?pageNum=1&pageSize=1",
        tokens["consumerOwner"], allowed_codes=("FORBIDDEN",),
    )
    report_steps.append({"name": "cross-role-denials", "status": "PASS",
                         "platformToMerchant": platform_to_merchant,
                         "consumerToPlatform": consumer_to_platform,
                         "consumerToMerchant": consumer_to_merchant})

    pending_public = _find_public(client, audit_sample)
    if detail.get("status") == "PENDING" and pending_public is not None:
        raise DemoContextError("PENDING review leaked into the public projection")
    approved_public = _find_public(client, reply_sample)
    if manager_detail.get("status") == "APPROVED" and approved_public is None:
        raise DemoContextError("approved review is absent from the public projection")
    if approved_public is not None and manager_detail.get("merchantReply"):
        if approved_public.get("merchantReply") != manager_detail.get("merchantReply"):
            raise DemoTransportError("merchant reply differs between managed and public projections")
    report_steps.append({"name": "public-projection", "status": "PASS",
                         "pendingHidden": pending_public is None,
                         "approvedVisible": approved_public is not None})
    return manager_detail, detail


def _expected_denial_probes(client, tokens, reply_sample, audit_sample, reply_version, audit_version, report_steps):
    # Use valid bodies with deliberately stale versions: a missing authorization check
    # would reach a conflict and still cannot mutate either review.
    if not isinstance(reply_version, int) or not isinstance(audit_version, int):
        raise DemoTransportError("cannot run safe permission probes without current review versions")
    reply_path = _path_for_review("/mall4cloud_product/m/reviews", reply_sample["reviewId"]) + "/reply"
    status, envelope = client.call(
        "POST", reply_path, token=tokens["merchantReader"],
        body={"reply": "DEMO-MGMT-01 权限探针", "version": reply_version + 1},
        key=stable_key("permission-probe", "MerchantReply", reply_sample["reviewId"]), write=True,
    )
    if (status, envelope.get("code")) != (403, "FORBIDDEN"):
        raise ApiFailure(status, str(envelope.get("code", "INVALID_ENVELOPE")))
    audit_path = _path_for_review("/mall4cloud_product/p/reviews", audit_sample["reviewId"]) + "/review"
    status, envelope = client.call(
        "POST", audit_path, token=tokens["platformRestricted"],
        body={"version": audit_version + 1, "decision": "APPROVE", "reason": ""},
        key=stable_key("permission-probe", "ReviewAudit", audit_sample["reviewId"]), write=True,
    )
    if (status, envelope.get("code")) != (403, "FORBIDDEN"):
        raise ApiFailure(status, str(envelope.get("code", "INVALID_ENVELOPE")))
    report_steps.append({"name": "write-endpoint-permission-denials", "status": "PASS",
                         "merchantReader": "403 FORBIDDEN", "platformRestricted": "403 FORBIDDEN"})


def _reply_flow(client, manager_token, sample, dataset_id, args, report_steps, *, persist_intent):
    review_id = str(sample["reviewId"])
    path = _path_for_review("/mall4cloud_product/m/reviews", review_id)
    intent = sample.get("replyIntent")
    if not isinstance(intent, dict):
        current = client.success("GET", path, token=manager_token)
        if current.get("status") != "APPROVED" or current.get("merchantReply"):
            raise DemoContextError("reply sample must be APPROVED and unanswered")
        intent = {
            "reply": "DEMO-MGMT-01 商家回复：感谢您的评价，我们会继续完善商品和服务。",
            "version": current.get("version"),
            "idempotencyKey": stable_key(dataset_id, "MerchantReply", review_id),
        }
        sample["replyIntent"] = intent
    original_body = {"reply": intent.get("reply"), "version": intent.get("version")}
    original_key = intent.get("idempotencyKey")
    if (
        not isinstance(original_body["reply"], str)
        or not original_body["reply"].strip()
        or not isinstance(original_body["version"], int)
        or isinstance(original_body["version"], bool)
        or original_body["version"] < 1
        or not isinstance(original_key, str)
        or not original_key
    ):
        raise DemoContextError("original reply intent is incomplete")
    latest = client.success("GET", path, token=manager_token)
    if latest.get("status") != "APPROVED":
        raise DemoContextError("reply sample is no longer approved")
    # This must succeed before the first POST, including when an interrupted
    # preparation left the sample without its original request version/key.
    persist_intent()
    applied = reply_is_applied(latest, intent)
    recovery_projection = None
    simulated_loss = False
    if not applied:
        for attempt in range(2):
            try:
                status, envelope = client.call(
                    "POST", path + "/reply", token=manager_token, body=original_body,
                    key=original_key, write=True,
                )
                if args.simulate_lost_reply_response and not simulated_loss and status == 200 and envelope.get("code") == "00000":
                    # This is a client-side response-loss simulation; no service fault is injected.
                    simulated_loss = True
                    raise UnknownResult("simulated lost reply response")
                if status != 200 or envelope.get("code") != "00000":
                    raise ApiFailure(status, str(envelope.get("code", "INVALID_ENVELOPE")))
                recovery_projection = envelope.get("data")
                break
            except UnknownResult:
                # Always query first. If the original value is not visible, only replay the
                # exact original body/version/key. A later current projection can differ if
                # this operation already completed and a subsequent reply replaced its text.
                latest = client.success("GET", path, token=manager_token)
                if reply_is_applied(latest, intent):
                    applied = True
                    break
                if attempt == 1:
                    raise
        latest = client.success("GET", path, token=manager_token)
        if not reply_is_applied(latest, intent):
            if (
                not isinstance(recovery_projection, dict)
                or str(recovery_projection.get("reviewId")) != review_id
                or not isinstance(latest.get("version"), int)
                or latest["version"] <= original_body["version"]
            ):
                raise DemoTransportError("original reply intent is not confirmed by the authorized projection")

    before_replay_version = latest.get("version")
    before_replay_text = latest.get("merchantReply")
    status, envelope = client.call(
        "POST", path + "/reply", token=manager_token, body=original_body,
        key=original_key, write=True,
    )
    if status != 200 or envelope.get("code") != "00000":
        raise ApiFailure(status, str(envelope.get("code", "INVALID_ENVELOPE")))
    replay_projection = envelope.get("data")
    latest = client.success("GET", path, token=manager_token)
    if latest.get("version") != before_replay_version:
        raise DemoTransportError("same-key reply replay changed the review version")
    if latest.get("merchantReply") != before_replay_text:
        raise DemoTransportError("same-key reply replay changed the current reply projection")
    if isinstance(replay_projection, dict) and replay_projection.get("reviewId") != review_id:
        raise DemoTransportError("reply replay returned a different review")

    conflict_body = {"reply": original_body["reply"] + "（异体冲突探针）", "version": original_body["version"]}
    status, envelope = client.call(
        "POST", path + "/reply", token=manager_token, body=conflict_body,
        key=original_key, write=True,
    )
    if (status, envelope.get("code")) != (409, "IDEMPOTENCY_CONFLICT"):
        raise ApiFailure(status, str(envelope.get("code", "INVALID_ENVELOPE")))
    sample["status"] = latest.get("status")
    sample["version"] = latest.get("version")
    sample["replyStatus"] = "REPLIED"
    report_steps.append({"name": "merchant-reply-same-intent-recovery", "status": "PASS",
                         "requestVersion": original_body["version"], "currentVersion": latest.get("version"),
                         "idempotencyKey": original_key})
    report_steps.append({"name": "merchant-reply-idempotency", "status": "PASS",
                         "sameKeyReplayNoVersionChange": True, "differentBodyConflict": True})
    return latest


def _audit_flow(client, auditor_token, sample, dataset_id, report_steps, *, persist_intent):
    review_id = str(sample["reviewId"])
    path = _path_for_review("/mall4cloud_product/p/reviews", review_id)
    intent = sample.get("auditIntent")
    current = client.success("GET", path, token=auditor_token)
    if not isinstance(intent, dict):
        if current.get("status") != "PENDING":
            raise DemoContextError("platform audit sample is not pending")
        intent = {
            "decision": "APPROVE",
            "version": current.get("version"),
            "idempotencyKey": stable_key(dataset_id, "ReviewAudit", review_id),
        }
        sample["auditIntent"] = intent
    body = {"version": intent.get("version"), "decision": intent.get("decision"), "reason": ""}
    key = intent.get("idempotencyKey")
    if (
        not isinstance(body["version"], int)
        or isinstance(body["version"], bool)
        or body["version"] < 1
        or body["decision"] != "APPROVE"
        or not isinstance(key, str)
        or not key
    ):
        raise DemoContextError("original audit intent is incomplete")
    persist_intent()
    if current.get("status") == "PENDING":
        try:
            status, envelope = client.call("POST", path + "/review", token=auditor_token,
                                           body=body, key=key, write=True)
            if status != 200 or envelope.get("code") != "00000":
                raise ApiFailure(status, str(envelope.get("code", "INVALID_ENVELOPE")))
        except UnknownResult:
            current = client.success("GET", path, token=auditor_token)
            if current.get("status") != "APPROVED":
                # Preserve the first request version, body, and key.
                status, envelope = client.call("POST", path + "/review", token=auditor_token,
                                               body=body, key=key, write=True)
                if status != 200 or envelope.get("code") != "00000":
                    raise ApiFailure(status, str(envelope.get("code", "INVALID_ENVELOPE")))
    current = client.success("GET", path, token=auditor_token)
    if current.get("status") != "APPROVED":
        raise DemoTransportError("platform audit result is not visible")
    before = current.get("version")
    status, envelope = client.call("POST", path + "/review", token=auditor_token,
                                   body=body, key=key, write=True)
    if status != 200 or envelope.get("code") != "00000":
        raise ApiFailure(status, str(envelope.get("code", "INVALID_ENVELOPE")))
    current = client.success("GET", path, token=auditor_token)
    if current.get("version") != before or current.get("status") != "APPROVED":
        raise DemoTransportError("same-key audit replay changed the review")
    sample["status"] = current.get("status")
    sample["version"] = current.get("version")
    report_steps.append({"name": "platform-audit-and-replay", "status": "PASS",
                         "sameKeyReplayNoVersionChange": True, "reviewId": review_id})
    return current


def _write_mode(args, inputs, manifest):
    if args.confirm_dataset_id != inputs["datasetId"]:
        raise DemoContextError("--confirm-dataset-id must exactly match the context datasetId")
    client = ApiClient(args.base_url)
    tokens = {}
    report_steps = []
    manifest_path = getattr(args, "root", ROOT).resolve() / "infra" / "local" / ".runtime" / "management-demo-reviews.json"

    def persist_intent():
        manifest["datasetId"] = inputs["datasetId"]
        manifest["status"] = "VERIFYING"
        manifest["writeEnabled"] = True
        save_manifest(manifest, manifest_path)

    try:
        for actor_name in ACTOR_TYPES:
            tokens[actor_name] = login(client, actor_name, inputs["actors"][actor_name])
        sessions = {name: permission_session(client, token) for name, token in tokens.items()}
        manager_detail, platform_detail = _review_reads(client, tokens, sessions, manifest, inputs, report_steps)
        _expected_denial_probes(
            client, tokens, manifest_sample(manifest, "merchantReply"),
            manifest_sample(manifest, "platformAudit"), manager_detail.get("version"),
            platform_detail.get("version"), report_steps,
        )
        manager_detail = _reply_flow(
            client, tokens["merchantManager"], manifest_sample(manifest, "merchantReply"),
            inputs["datasetId"], args, report_steps, persist_intent=persist_intent,
        )
        public_reply = _find_public(client, manifest_sample(manifest, "merchantReply"))
        if public_reply is None or public_reply.get("merchantReply") != manager_detail.get("merchantReply"):
            raise DemoTransportError("merchant reply is not synchronized to the public projection")
        report_steps.append({"name": "public-reply-projection", "status": "PASS"})

        platform_detail = _audit_flow(
            client, tokens["platformAuditor"], manifest_sample(manifest, "platformAudit"),
            inputs["datasetId"], report_steps, persist_intent=persist_intent,
        )
        public_audited = _find_public(client, manifest_sample(manifest, "platformAudit"))
        if public_audited is None:
            raise DemoTransportError("approved review is not visible in public projection")
        report_steps.append({"name": "approved-review-public-projection", "status": "PASS"})
        merge_steps(manifest, report_steps)
        manifest["datasetId"] = inputs["datasetId"]
        manifest["status"] = "PASS"
        manifest["writeEnabled"] = True
        manifest_sample(manifest, "merchantReply")["replyStatus"] = "REPLIED"
        manifest_sample(manifest, "platformAudit")["status"] = platform_detail.get("status")
        save_manifest(manifest, manifest_path)
        return 0
    finally:
        for token in tokens.values():
            logout(client, token)


def _read_only_mode(args, inputs, manifest):
    if not manifest or manifest.get("datasetId") != inputs["datasetId"]:
        raise DemoContextError("prepare the current dataset first; review IDs are not available")
    if manifest.get("consumerUserId") != inputs["consumerUserId"]:
        raise DemoContextError("prepared review samples belong to a different consumer identity")
    client = ApiClient(args.base_url)
    tokens = {}
    report_steps = []
    try:
        for actor_name in ACTOR_TYPES:
            tokens[actor_name] = login(client, actor_name, inputs["actors"][actor_name])
        sessions = {name: permission_session(client, token) for name, token in tokens.items()}
        _review_reads(client, tokens, sessions, manifest, inputs, report_steps)
        merge_steps(manifest, report_steps)
        manifest["status"] = "READ_ONLY_PASS"
        manifest["writeEnabled"] = False
        save_manifest(manifest)
        return 0
    finally:
        for token in tokens.values():
            logout(client, token)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--read-only", action="store_true", help="Login, perform business reads, and logout; no review writes.")
    mode.add_argument("--write", action="store_true", help="Run reply/audit idempotency and projection checks.")
    parser.add_argument("--confirm-dataset-id", help="Required with --write; must exactly match the context datasetId.")
    parser.add_argument("--simulate-lost-reply-response", action="store_true",
                        help="Locally discard the first successful reply response and exercise read-before-replay recovery.")
    parser.add_argument("--base-url", default="http://127.0.0.1:8000")
    parser.add_argument("--root", type=pathlib.Path, default=ROOT, help=argparse.SUPPRESS)
    args = parser.parse_args(argv)
    if args.simulate_lost_reply_response and not args.write:
        parser.error("--simulate-lost-reply-response requires --write")
    root = args.root.resolve()
    try:
        inputs, missing = load_inputs(root)
        if missing:
            manifest = initial_manifest(status="NOT_RUN")
            append_step(manifest, "context-inputs", "NOT_RUN", missing=missing)
            save_manifest(manifest, root / "infra" / "local" / ".runtime" / "management-demo-reviews.json")
            print("NOT_RUN: management contexts are not ready; verifier made no API requests")
            return 0
        manifest = read_manifest(root / "infra" / "local" / ".runtime" / "management-demo-reviews.json")
        if args.write:
            if not args.confirm_dataset_id:
                parser.error("--write requires --confirm-dataset-id")
            if not manifest:
                raise DemoContextError("prepare management review samples before verification")
            if manifest.get("datasetId") != inputs["datasetId"]:
                raise DemoContextError("prepared review samples belong to a different dataset")
            if manifest.get("consumerUserId") != inputs["consumerUserId"]:
                raise DemoContextError("prepared review samples belong to a different consumer identity")
            _require_sample(manifest_sample(manifest, "merchantReply"), "merchantReply")
            _require_sample(manifest_sample(manifest, "platformAudit"), "platformAudit")
            result = _write_mode(args, inputs, manifest)
            print("PASS: management review read/reply/audit checks completed")
            return result
        if args.read_only:
            result = _read_only_mode(args, inputs, manifest)
            print("READ_ONLY_PASS: no review reply, audit, upload, or business mutation was sent")
            return result
        status = manifest.get("status") if manifest else "NOT_PREPARED"
        print(f"PLANNED: dataset-backed verifier is ready; current sample status={status}")
        return 0
    except (DemoContextError, DemoTransportError, ApiFailure) as exc:
        status = "UNKNOWN" if isinstance(exc, UnknownResult) else "NOT_RUN" if isinstance(exc, DemoContextError) else "FAILED"
        if (
            "manifest" in locals()
            and manifest is not None
            and "inputs" in locals()
            and inputs is not None
            and manifest.get("datasetId") == inputs["datasetId"]
        ):
            manifest["status"] = status
            manifest["failure"] = safe_error(exc)
            save_manifest(manifest, root / "infra" / "local" / ".runtime" / "management-demo-reviews.json")
        print(json.dumps({"status": status, **safe_error(exc)}, ensure_ascii=False))
        return 2


if __name__ == "__main__":
    sys.exit(main())
