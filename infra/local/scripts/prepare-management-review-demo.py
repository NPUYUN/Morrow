#!/usr/bin/env python3
"""Plan, inspect, or explicitly prepare the DEMO-MGMT-01 review samples.

Default mode is plan-only. --read-only performs authenticated GETs. Business writes
require --write and the exact --confirm-dataset-id from the existing context file.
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
    RUNTIME,
    REVIEWS_PATH,
    ApiClient,
    ApiFailure,
    DemoContextError,
    DemoTransportError,
    UnknownResult,
    _decimal_id,
    append_step,
    find_review_by_order_item,
    initial_manifest,
    load_inputs,
    login,
    logout,
    manifest_sample,
    page_rows,
    permission_session,
    read_manifest,
    safe_error,
    save_manifest,
    stable_key,
    validate_review_permissions,
)


REVIEW_CONTENT = (
    "DEMO-MGMT-01：本次管理流程使用已收货订单明细进行演示，商品信息和服务记录均可核对。"
)
PENDING_CONTENT = (
    "DEMO-MGMT-01：此评价用于平台审核演示，关联订单和订单明细来自独立管理演示上下文。"
)


def _expected_order_items(client, token, inputs, existing_reviewed=(), selected_item_ids=None):
    order_id = inputs["reviewOrderId"]
    data = client.success(
        "GET",
        "/mall4cloud_order/p/myOrder/order_detail?orderId=" + quote(order_id, safe=""),
        token=token,
    )
    if not isinstance(data, dict):
        raise DemoTransportError("review order detail is invalid")
    if str(data.get("orderId")) != order_id:
        raise DemoTransportError("review order detail does not match the supplied order ID")
    if str(data.get("shopId")) != inputs["shops"]["primaryShopId"]:
        raise DemoContextError("review order is not associated with the primary demo shop")
    items = data.get("orderItems") if isinstance(data, dict) else None
    if not isinstance(items, list):
        raise DemoTransportError("review order detail has no orderItems")
    found = {str(row.get("orderItemId")): row for row in items if isinstance(row, dict)}
    existing_reviewed = {str(value) for value in existing_reviewed}
    selected_item_ids = selected_item_ids or inputs["reviewableOrderItemIds"][:2]
    for item_id in selected_item_ids:
        row = found.get(item_id)
        if row is None or (item_id not in existing_reviewed and row.get("reviewable") is not True):
            raise DemoContextError("context order item is no longer reviewable")
        if row.get("shopId") is not None and str(row["shopId"]) != inputs["shops"]["primaryShopId"]:
            raise DemoContextError("review order item is not associated with the primary demo shop")
    return found


def _consumer_reviews(client, token):
    data = client.success(
        "GET", "/mall4cloud_product/a/reviews/page?pageNum=1&pageSize=100", token=token
    )
    return page_rows(data)


def _assert_permissions(client, tokens):
    sessions = {}
    for actor_name in ACTOR_TYPES:
        session = permission_session(client, tokens[actor_name])
        sessions[actor_name] = session
        if session["sysType"] is not None and int(session["sysType"]) != ACTOR_TYPES[actor_name]:
            raise DemoContextError(f"permission identity type mismatch for {actor_name}")
        validate_review_permissions(actor_name, session["permissions"])
    return sessions


def _record_review(sample, row, inputs, item_id, order_item):
    if not isinstance(row, dict) or not row.get("reviewId"):
        raise DemoTransportError("review write returned no review projection")
    if str(row.get("orderItemId")) != item_id:
        raise DemoTransportError("review projection does not match the context order item")
    try:
        expected_spu_id = _decimal_id(order_item.get("spuId"), "order item spuId")
        review_id = _decimal_id(row["reviewId"], "reviewId")
    except DemoContextError:
        raise DemoContextError("review sample is missing a valid product or review association") from None
    version = row.get("version")
    if not isinstance(version, int) or isinstance(version, bool) or version < 1:
        raise DemoTransportError("review projection version is invalid")
    if row.get("status") not in {"PENDING", "APPROVED", "REJECTED"}:
        raise DemoTransportError("review projection status is invalid")
    if row.get("spuId") is not None and str(row["spuId"]) != expected_spu_id:
        raise DemoTransportError("review projection product does not match its order item")
    if row.get("shopId") is not None and str(row["shopId"]) != inputs["shops"]["primaryShopId"]:
        raise DemoTransportError("review projection is not associated with the primary demo shop")
    sample.update(
        {
            "reviewId": review_id,
            "consumerUserId": inputs["consumerUserId"],
            "orderId": inputs["reviewOrderId"],
            "orderItemId": item_id,
            "spuId": expected_spu_id,
            "shopId": inputs["shops"]["primaryShopId"],
            "status": row.get("status"),
            "version": version,
        }
    )


def _create_or_recover(client, consumer_token, item_id, inputs, content=None):
    key = stable_key(inputs["datasetId"], "ReviewCreate", item_id)
    body = {
        "orderItemId": item_id,
        "rating": 5,
        "content": content if content is not None else REVIEW_CONTENT if item_id == inputs["reviewableOrderItemIds"][0] else PENDING_CONTENT,
        "imageFileIds": [],
        "anonymous": True,
    }
    try:
        data = client.success(
            "POST", "/mall4cloud_product/a/reviews", token=consumer_token,
            body=body, key=key, write=True,
        )
    except UnknownResult:
        rows = _consumer_reviews(client, consumer_token)
        existing = find_review_by_order_item(rows, item_id)
        if existing:
            return existing
        # Recover only the original request and key. Never create a new intent.
        data = client.success(
            "POST", "/mall4cloud_product/a/reviews", token=consumer_token,
            body=body, key=key, write=True,
        )
    return data


def _approve_or_recover(client, auditor_token, sample, intent):
    review_id = sample["reviewId"]
    path = "/mall4cloud_product/p/reviews/" + quote(review_id, safe="")
    current = client.success("GET", path, token=auditor_token)
    if current.get("status") == "APPROVED":
        return current
    if current.get("status") != "PENDING":
        raise DemoContextError("merchant-reply sample is not pending or approved")
    version = intent.get("version") if isinstance(intent, dict) else None
    key = intent.get("idempotencyKey") if isinstance(intent, dict) else None
    if not isinstance(version, int) or isinstance(version, bool) or version < 1 or not isinstance(key, str) or not key:
        raise DemoContextError("original platform approval intent is incomplete")
    body = {"version": version, "decision": "APPROVE", "reason": ""}
    try:
        result = client.success(
            "POST", path + "/review", token=auditor_token, body=body,
            key=key, write=True,
        )
    except UnknownResult:
        latest = client.success("GET", path, token=auditor_token)
        if latest.get("status") == "APPROVED":
            return latest
        if latest.get("status") != "PENDING":
            raise DemoContextError("audit outcome is not recoverable from current review state")
        # Preserve the original approval version/body/key after the read.
        result = client.success(
            "POST", path + "/review", token=auditor_token, body=body,
            key=key, write=True,
        )
    if not isinstance(result, dict) or result.get("status") != "APPROVED":
        result = client.success("GET", path, token=auditor_token)
    if result.get("status") != "APPROVED":
        raise DemoTransportError("platform approval did not become visible")
    return result


def _inspect_existing(args, inputs, manifest):
    client = ApiClient(args.base_url)
    tokens = {}
    try:
        tokens["consumerOwner"] = login(client, "consumerOwner", inputs["actors"]["consumerOwner"])
        rows = _consumer_reviews(client, tokens["consumerOwner"])
        existing_ids = {
            item_id for item_id in inputs["reviewableOrderItemIds"]
            if find_review_by_order_item(rows, item_id) is not None
        }
        order_items = _expected_order_items(
            client, tokens["consumerOwner"], inputs, existing_ids, inputs["reviewableOrderItemIds"][:2]
        )
        for key, item_id in zip(("merchantReply", "platformAudit"), inputs["reviewableOrderItemIds"][:2]):
            sample = manifest_sample(manifest, key)
            existing = find_review_by_order_item(rows, item_id)
            sample["orderId"] = inputs["reviewOrderId"]
            sample["orderItemId"] = item_id
            sample["spuId"] = str(order_items[item_id].get("spuId")) if order_items[item_id].get("spuId") is not None else None
            if existing:
                _record_review(sample, existing, inputs, item_id, order_items[item_id])
                sample["replyStatus"] = "PENDING" if key == "merchantReply" and not existing.get("merchantReply") else "REPLIED" if key == "merchantReply" else "NOT_APPLICABLE"
                append_step(manifest, f"inspect-{key}", "READ", reviewId=sample["reviewId"], reviewStatus=sample["status"])
            else:
                sample["status"] = "NOT_CREATED"
                append_step(manifest, f"inspect-{key}", "READ", reviewStatus="NOT_CREATED")
        manifest["status"] = "READ_ONLY"
        manifest["consumerUserId"] = inputs["consumerUserId"]
        manifest["writeEnabled"] = False
        save_manifest(manifest)
        return 0
    finally:
        for token in tokens.values():
            logout(client, token)


def _prepare_reserved_samples(client, tokens, inputs, manifest):
    """Leave a separate pair for the human demo; the verifier never consumes it."""
    if len(inputs["reviewableOrderItemIds"]) < 4:
        manifest.setdefault("reservedDemoSamples", {
            "status": "NOT_PROVISIONED",
            "reason": "At least four reviewable order items are required to reserve an untouched demo pair.",
        })
        return
    ids = inputs["reviewableOrderItemIds"][2:4]
    rows = _consumer_reviews(client, tokens["consumerOwner"])
    existing = [find_review_by_order_item(rows, item_id) for item_id in ids]
    reviewed_ids = {item_id for item_id, row in zip(ids, existing) if row is not None}
    items = _expected_order_items(client, tokens["consumerOwner"], inputs, reviewed_ids, ids)
    reserved = manifest.get("reservedDemoSamples")
    if not isinstance(reserved, dict) or not isinstance(reserved.get("merchantReply"), dict):
        reserved = {"status": "PREPARING", **initial_manifest(inputs["datasetId"])["reviews"]}
        manifest["reservedDemoSamples"] = reserved
    for name, item_id in zip(("merchantReply", "platformAudit"), ids):
        recorded_item = reserved[name].get("orderItemId")
        if recorded_item is not None and recorded_item != item_id:
            raise DemoContextError("reserved demo order-item IDs changed; existing audit records were retained")
    if (
        existing[0] and (existing[0].get("status") not in {"PENDING", "APPROVED"} or existing[0].get("merchantReply"))
    ) or (existing[1] and existing[1].get("status") != "PENDING"):
        reserved["status"] = "ALREADY_CONSUMED"
        append_step(manifest, "reserved-demo-already-consumed", "READ",
                    reason="reserved reviews were already operated; no review was deleted or reset")
        save_manifest(manifest)
        return
    reserved["status"] = "PREPARING"
    for name, item_id, row in zip(("merchantReply", "platformAudit"), ids, existing):
        sample = reserved[name]
        if row is None:
            manifest["writeEnabled"] = True
            save_manifest(manifest)
            row = _create_or_recover(
                client, tokens["consumerOwner"], item_id, inputs,
                REVIEW_CONTENT if name == "merchantReply" else PENDING_CONTENT,
            )
            append_step(manifest, f"create-reserved-{name}", "WRITE", orderItemId=item_id)
        _record_review(sample, row, inputs, item_id, items[item_id])
        save_manifest(manifest)
    reply_sample = reserved["merchantReply"]
    reply_row = client.success(
        "GET", "/mall4cloud_product/p/reviews/" + quote(reply_sample["reviewId"], safe=""),
        token=tokens["platformAuditor"],
    )
    if reply_row.get("status") == "PENDING":
        intent = reply_sample.get("auditIntent")
        if not isinstance(intent, dict):
            intent = {
                "decision": "APPROVE", "version": reply_row.get("version"),
                "idempotencyKey": stable_key(inputs["datasetId"], "ReviewAudit", reply_sample["reviewId"]),
            }
            reply_sample["auditIntent"] = intent
        manifest["writeEnabled"] = True
        save_manifest(manifest)
        try:
            reply_row = _approve_or_recover(client, tokens["platformAuditor"], reply_sample, intent)
        except UnknownResult:
            reserved["status"] = "UNKNOWN"
            manifest["status"] = "UNKNOWN"
            save_manifest(manifest)
            raise
    if reply_row.get("status") != "APPROVED" or reply_row.get("merchantReply"):
        raise DemoContextError("reserved reply sample is no longer approved and unanswered")
    _record_review(reply_sample, reply_row, inputs, ids[0], items[ids[0]])
    reply_sample["replyStatus"] = "PENDING"
    audit_sample = reserved["platformAudit"]
    audit_row = client.success(
        "GET", "/mall4cloud_product/p/reviews/" + quote(audit_sample["reviewId"], safe=""),
        token=tokens["platformAuditor"],
    )
    if audit_row.get("status") != "PENDING":
        raise DemoContextError("reserved platform sample is no longer pending")
    _record_review(audit_sample, audit_row, inputs, ids[1], items[ids[1]])
    audit_sample["replyStatus"] = "NOT_APPLICABLE"
    reserved["status"] = "READY"
    reserved.pop("reason", None)
    append_step(manifest, "reserved-demo-pair", "READY",
                merchantReplyId=reply_sample["reviewId"], platformAuditId=audit_sample["reviewId"],
                reason="kept separate from the pair consumed by write verification")
    save_manifest(manifest)


def _prepare_writes(args, inputs, manifest):
    if args.confirm_dataset_id != inputs["datasetId"]:
        raise DemoContextError("--confirm-dataset-id must exactly match the context datasetId")
    client = ApiClient(args.base_url)
    tokens = {}
    try:
        for name in ACTOR_TYPES:
            tokens[name] = login(client, name, inputs["actors"][name])
        sessions = _assert_permissions(client, tokens)
        if inputs["shops"]["primaryShopId"] != sessions["merchantManager"]["tenantId"]:
            raise DemoContextError("merchantManager is not scoped to primaryShopId")
        if inputs["shops"]["foreignShopId"] != sessions["foreignMerchant"]["tenantId"]:
            raise DemoContextError("foreignMerchant is not scoped to foreignShopId")

        consumer_rows = _consumer_reviews(client, tokens["consumerOwner"])
        ids = inputs["reviewableOrderItemIds"][:2]
        existing_by_sample = [find_review_by_order_item(consumer_rows, item_id) for item_id in ids]
        existing_ids = {item_id for item_id, row in zip(ids, existing_by_sample) if row is not None}
        order_items = _expected_order_items(client, tokens["consumerOwner"], inputs, existing_ids, ids)
        first_existing = existing_by_sample[0]
        second_existing = existing_by_sample[1]
        if (
            first_existing
            and second_existing
            and first_existing.get("status") == "APPROVED"
            and first_existing.get("merchantReply")
            and second_existing.get("status") == "APPROVED"
        ):
            for sample_name, item_id, row in zip(
                ("merchantReply", "platformAudit"), ids, existing_by_sample
            ):
                sample = manifest_sample(manifest, sample_name)
                sample["orderId"] = inputs["reviewOrderId"]
                sample["orderItemId"] = item_id
                _record_review(sample, row, inputs, item_id, order_items[item_id])
                sample["replyStatus"] = "REPLIED" if sample_name == "merchantReply" else "NOT_APPLICABLE"
                append_step(
                    manifest, f"reuse-{sample_name}", "READ",
                    reviewId=sample["reviewId"], reviewStatus=sample["status"],
                )
            manifest["datasetId"] = inputs["datasetId"]
            manifest["consumerUserId"] = inputs["consumerUserId"]
            manifest["status"] = "ALREADY_CONSUMED"
            manifest["writeEnabled"] = False
            append_step(manifest, "samples-already-consumed", "READ", reason="both target order items already completed the demo workflow")
            _prepare_reserved_samples(client, tokens, inputs, manifest)
            save_manifest(manifest)
            return 0
        if first_existing and (
            first_existing.get("status") not in ("PENDING", "APPROVED")
            or first_existing.get("merchantReply")
        ):
            raise DemoContextError("first reviewable item is already consumed; no sample was changed")
        if second_existing and second_existing.get("status") != "PENDING":
            raise DemoContextError("second reviewable item is not pending; no sample was changed")
        sample_rows = {}
        for sample_name, item_id in zip(("merchantReply", "platformAudit"), ids):
            sample = manifest_sample(manifest, sample_name)
            item = order_items[item_id]
            sample["orderId"] = inputs["reviewOrderId"]
            sample["orderItemId"] = item_id
            sample["spuId"] = str(item.get("spuId")) if item.get("spuId") is not None else None
            row = find_review_by_order_item(consumer_rows, item_id)
            if row is None:
                row = _create_or_recover(client, tokens["consumerOwner"], item_id, inputs)
                consumer_rows.append(row)
                append_step(manifest, f"create-{sample_name}", "WRITE", orderItemId=item_id)
            else:
                append_step(manifest, f"reuse-{sample_name}", "READ", reviewId=str(row.get("reviewId")), reviewStatus=row.get("status"))
            _record_review(sample, row, inputs, item_id, item)
            sample_rows[sample_name] = row
            save_manifest(manifest)

        reply_sample = manifest_sample(manifest, "merchantReply")
        reply_row = client.success(
            "GET", "/mall4cloud_product/p/reviews/" + quote(reply_sample["reviewId"], safe=""),
            token=tokens["platformAuditor"],
        )
        if reply_row.get("status") == "PENDING":
            audit_intent = reply_sample.get("auditIntent")
            if not isinstance(audit_intent, dict):
                version = reply_row.get("version")
                if not isinstance(version, int) or isinstance(version, bool) or version < 1:
                    raise DemoTransportError("platform review version is invalid")
                audit_intent = {
                    "decision": "APPROVE",
                    "version": version,
                    "idempotencyKey": stable_key(inputs["datasetId"], "ReviewAudit", reply_sample["reviewId"]),
                }
                reply_sample["auditIntent"] = audit_intent
                manifest["status"] = "PREPARING"
                manifest["writeEnabled"] = True
                save_manifest(manifest)
            try:
                reply_row = _approve_or_recover(client, tokens["platformAuditor"], reply_sample, audit_intent)
            except UnknownResult:
                manifest["status"] = "UNKNOWN"
                save_manifest(manifest)
                raise
            append_step(manifest, "approve-merchant-reply-sample", "WRITE", reviewId=reply_sample["reviewId"])
        if reply_row.get("status") != "APPROVED" or reply_row.get("merchantReply"):
            reply_sample["status"] = reply_row.get("status")
            reply_sample["replyStatus"] = "REPLIED" if reply_row.get("merchantReply") else "BLOCKED"
            raise DemoContextError("first sample is no longer an approved unanswered review")
        if reply_row.get("shopId") is not None and str(reply_row["shopId"]) != inputs["shops"]["primaryShopId"]:
            raise DemoContextError("approved reply sample is not associated with the primary shop")
        _record_review(
            reply_sample, reply_row, inputs, reply_sample["orderItemId"],
            order_items[reply_sample["orderItemId"]],
        )
        reply_sample["replyStatus"] = "PENDING"
        reply_sample["replyIntent"] = {
            "reply": "DEMO-MGMT-01 商家回复：感谢您的评价，我们会继续完善商品和服务。",
            "version": reply_row["version"],
            "idempotencyKey": stable_key(inputs["datasetId"], "MerchantReply", reply_sample["reviewId"]),
        }

        audit_sample = manifest_sample(manifest, "platformAudit")
        audit_row = client.success(
            "GET", "/mall4cloud_product/p/reviews/" + quote(audit_sample["reviewId"], safe=""),
            token=tokens["platformAuditor"],
        )
        if audit_row.get("status") != "PENDING":
            raise DemoContextError("second sample must remain pending for platform review")
        audit_sample["status"] = "PENDING"
        audit_sample["version"] = audit_row.get("version")
        audit_sample["auditIntent"] = {
            "decision": "APPROVE",
            "version": audit_row.get("version"),
            "idempotencyKey": stable_key(inputs["datasetId"], "ReviewAudit", audit_sample["reviewId"]),
        }
        audit_sample["replyStatus"] = "NOT_APPLICABLE"
        manifest["datasetId"] = inputs["datasetId"]
        manifest["consumerUserId"] = inputs["consumerUserId"]
        manifest["status"] = "READY"
        manifest["writeEnabled"] = True
        append_step(manifest, "merchant-reply-sample", "READY", reviewId=reply_sample["reviewId"], reviewStatus="APPROVED")
        append_step(manifest, "platform-audit-sample", "READY", reviewId=audit_sample["reviewId"], reviewStatus="PENDING")
        _prepare_reserved_samples(client, tokens, inputs, manifest)
        save_manifest(manifest)
        return 0
    finally:
        for token in tokens.values():
            logout(client, token)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--read-only", action="store_true", help="Authenticate and inspect the supplied context without business writes.")
    mode.add_argument("--write", action="store_true", help="Create/reuse two reviews and approve only the reply sample.")
    parser.add_argument("--confirm-dataset-id", help="Required with --write; must exactly match the prepared context.")
    parser.add_argument("--base-url", default="http://127.0.0.1:8000")
    parser.add_argument("--root", type=pathlib.Path, default=ROOT, help=argparse.SUPPRESS)
    args = parser.parse_args(argv)
    root = args.root.resolve()
    try:
        inputs, missing = load_inputs(root)
        if missing:
            manifest = initial_manifest(status="NOT_RUN")
            append_step(manifest, "context-inputs", "NOT_RUN", missing=missing)
            save_manifest(manifest, root / "infra" / "local" / ".runtime" / "management-demo-reviews.json")
            print("NOT_RUN: management contexts are not ready; no account or order was created")
            return 0
        old = read_manifest(root / "infra" / "local" / ".runtime" / "management-demo-reviews.json")
        manifest = old if (
            old
            and old.get("datasetId") == inputs["datasetId"]
            and old.get("consumerUserId") == inputs["consumerUserId"]
        ) else initial_manifest(inputs["datasetId"])
        manifest["datasetId"] = inputs["datasetId"]
        manifest["consumerUserId"] = inputs["consumerUserId"]
        if args.write:
            if not args.confirm_dataset_id:
                parser.error("--write requires --confirm-dataset-id")
            result = _prepare_writes(args, inputs, manifest)
            print("READY: independent review samples prepared; report contains no credentials or tokens")
            return result
        if args.read_only:
            result = _inspect_existing(args, inputs, manifest)
            print("READ_ONLY: existing review sample state inspected; no business writes performed")
            return result
        manifest["status"] = "PLANNED"
        manifest["writeEnabled"] = False
        ids = inputs["reviewableOrderItemIds"][:2]
        for name, item_id in zip(("merchantReply", "platformAudit"), ids):
            sample = manifest_sample(manifest, name)
            if sample.get("reviewId") is None:
                sample.update({"orderId": inputs["reviewOrderId"], "orderItemId": item_id, "status": "PLANNED"})
            sample["consumerUserId"] = inputs["consumerUserId"]
        append_step(manifest, "context-validation", "PLANNED", candidateCount=len(ids))
        save_manifest(manifest, root / "infra" / "local" / ".runtime" / "management-demo-reviews.json")
        print("PLANNED: two context-backed order items selected; use --read-only or explicit --write")
        return 0
    except (DemoContextError, DemoTransportError, ApiFailure) as exc:
        status = "UNKNOWN" if isinstance(exc, UnknownResult) else "NOT_RUN" if isinstance(exc, DemoContextError) else "FAILED"
        print(json.dumps({"status": status, **safe_error(exc)}, ensure_ascii=False))
        return 2


if __name__ == "__main__":
    sys.exit(main())
