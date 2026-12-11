#!/usr/bin/env python3
"""Explicit local BUY_NOW -> submit -> unpaid cancel audit, without payment or cart writes.

The existing management consumer/address and dedicated seed SKU are required. Unknown
writes stop. --resume queries the original marker/quote/key/order and never starts a
second purchase. Only API writes are used; SQL is read-only evidence for reservations.
--postfix-regression explicitly starts one separately journaled cancellation regression
only after the original audit is complete; its --resume never creates another intention.
"""
from __future__ import annotations
import argparse
import copy
import hashlib
import importlib.util
import json
from pathlib import Path
import re
import sys
import time
from urllib.parse import quote, urlsplit
import uuid

ROOT = Path(__file__).resolve().parents[3]
RUNTIME = ROOT / "infra/local/.runtime"
STATE = RUNTIME / "current-checkout-state.json"
REPORT = RUNTIME / "current-checkout-http.json"
POSTFIX_STATE = RUNTIME / "current-checkout-postfix-state.json"
POSTFIX_REPORT = RUNTIME / "current-checkout-postfix-http.json"
POSTFIX_PURPOSE = "Verify automatic inventory release after a new unpaid-order cancellation, following the completed original audit; no manual MQ replay."


def audit_paths(postfix_regression=False, resume=False):
    """Select only fixed journals; the first audit is immutable input for a later explicit regression."""
    if not postfix_regression:
        return STATE, REPORT, {}
    if not STATE.is_file(): raise RuntimeError("the original audit must be completed before a postfix regression")
    original_state = STATE.read_bytes()
    parent = json.loads(original_state)
    if not isinstance(parent, dict) or parent.get("completed") is not True:
        raise RuntimeError("the original audit is incomplete; resume its original intention instead")
    if not re.fullmatch(r"cc_[a-f0-9]{32}", str(parent.get("runId", ""))):
        raise RuntimeError("invalid original completed audit marker")
    if not REPORT.is_file(): raise RuntimeError("the completed original audit report is required")
    original_report = REPORT.read_bytes()
    if json.loads(original_report).get("result") != "PASS":
        raise RuntimeError("the original audit report must confirm PASS before a postfix regression")
    if resume and not POSTFIX_STATE.is_file():
        raise RuntimeError("postfix --resume requires its existing journal; it never starts a new regression")
    lineage = {"parentRunId": parent["runId"], "purpose": POSTFIX_PURPOSE,
               "parentAudit": {"state": STATE.relative_to(ROOT).as_posix(),
                   "stateSha256": hashlib.sha256(original_state).hexdigest(),
                   "report": REPORT.relative_to(ROOT).as_posix(),
                   "reportSha256": hashlib.sha256(original_report).hexdigest()}}
    return POSTFIX_STATE, POSTFIX_REPORT, lineage


def require_lineage(state, lineage):
    if lineage and any(state.get(key) != value for key, value in lineage.items()):
        raise RuntimeError("the original completed parent audit or saved regression purpose changed; retain both journals")


def helpers():
    spec = importlib.util.spec_from_file_location("current_checkout_demo", ROOT / "infra/local/scripts/prepare-management-aftersale-demo.py")
    module = importlib.util.module_from_spec(spec); sys.modules[spec.name] = module
    spec.loader.exec_module(module); return module


def valid_id(value):
    if not isinstance(value, str) or not re.fullmatch(r"[1-9][0-9]{0,18}", value) or int(value) > 9223372036854775807:
        raise RuntimeError("saved fixture ID must be a canonical positive Long string")
    return value


def integer(value):
    if type(value) is not int or value < 0: raise RuntimeError("expected a nonnegative JSON integer")
    return value


def stock_snapshot(sql, sku):
    rows = sql.query("SELECT actual_stock,stock,lock_stock FROM mall4cloud_product.sku_stock WHERE sku_id=" + valid_id(sku)).splitlines()
    if len(rows) != 1: raise RuntimeError("dedicated seed SKU stock must exist exactly once")
    values = rows[0].split("\t")
    if len(values) != 3: raise RuntimeError("stock response shape changed")
    actual, available, reserved = map(int, values)
    if min(actual, available, reserved) < 0 or actual != available + reserved:
        raise RuntimeError("stock baseline does not conserve actual = available + reserved")
    return {"actual": actual, "available": available, "reserved": reserved}


def freeze_intent(state, name, method, path, body):
    value = {"actorId": valid_id(state["consumerId"]), "method": method, "path": path,
             "body": copy.deepcopy(body), "key": "checkoutAudit_" + hashlib.sha256((state["runId"] + "|" + name).encode()).hexdigest()[:48]}
    old = state.setdefault("intents", {}).setdefault(name, value)
    if any(old.get(key) != value[key] for key in value):
        raise RuntimeError("original actor/body/version/key intention changed: " + name)
    return old


def write_intent(operation, send, save, resume=False, recover=None, replay_original=False):
    if operation.get("completed"): return operation["result"]
    if operation.get("attempted"):
        if not resume or recover is None: raise RuntimeError("inspect the original uncertain write; do not replace its intention")
        result = recover()
        if result is not None:
            operation.update(completed=True, result=result, recoveredByRead=True); save(); return result
        if not replay_original: raise RuntimeError("original write cannot be located; preserve the journal")
    operation["attempted"] = True
    operation["attemptCount"] = operation.get("attemptCount", 0) + 1
    save()
    result = send(operation["method"], operation["path"], copy.deepcopy(operation["body"]), operation["key"])
    operation.update(completed=True, result=result); save(); return result


def recover_quote(sql, state):
    """A unique persisted remarks marker recovers a lost quote response without POSTing again."""
    op = state["intents"]["quote"]; body = op["body"]; shop = valid_id(state["shopId"])
    path = '$.remarksByShop."' + shop + '"'
    text = sql.query("SELECT quote_id,request_json,snapshot_json FROM mall4cloud_order.checkout_quote WHERE user_id="
        + valid_id(state["consumerId"]) + " AND JSON_UNQUOTE(JSON_EXTRACT(request_json," + sql_text(path) + "))="
        + sql_text(body["remarksByShop"][shop]))
    if not text: return None
    rows = text.splitlines()
    if len(rows) != 1: raise RuntimeError("multiple quotes have the original unique marker; stop")
    identifier, raw_request, raw_snapshot = rows[0].split("\t", 2)
    request, snapshot = json.loads(raw_request), json.loads(raw_snapshot)
    if any(request.get(key) != value for key, value in body.items()) or snapshot.get("quoteType") != "BUY_NOW":
        raise RuntimeError("persisted quote does not match the original direct-buy body")
    return {"quoteId": identifier, "recoveredSnapshot": snapshot}


def sql_text(value):
    data = str(value).encode().hex()
    return "''" if not data else "(CONVERT(0x" + data + " USING utf8mb4) COLLATE utf8mb4_general_ci)"


def verify_quote(value, state):
    shops = value.get("shops", [])
    if len(shops) != 1 or shops[0].get("shopId") != state["shopId"]: raise RuntimeError("quote tenant changed")
    shop = shops[0]; items = shop.get("items", [])
    if len(items) != 1 or items[0].get("skuId") != state["skuId"] or items[0].get("count") != 1:
        raise RuntimeError("quote is not exactly the dedicated one-item BUY_NOW")
    item = items[0]
    if item.get("priceSource") == "ACTIVITY": raise RuntimeError("do not reserve activity entitlements in this ordinary checkout audit")
    goods = integer(item["unitPriceFee"])
    if goods != integer(item["itemTotalFee"]) or goods != integer(shop["goodsFee"]) or goods != integer(value["goodsFee"]):
        raise RuntimeError("integer-fen quote goods do not conserve")
    if any(integer(value.get(key, 0)) != 0 for key in ("discountFee", "pointsFee", "pointsUsed")):
        raise RuntimeError("no coupon or points may be consumed by this audit")
    if integer(value["freightFee"]) != integer(shop["freightFee"]) or integer(value["payableFee"]) != goods + integer(value["freightFee"]) or value["payableFee"] != shop["payableFee"] or value["payableFee"] <= 0:
        raise RuntimeError("ordinary positive-cash quote arithmetic is invalid")


def run(resume=False, postfix_regression=False):
    state_path, report_path, lineage = audit_paths(postfix_regression, resume)
    demo = helpers(); context, reason = demo.load_context()
    if not context: raise RuntimeError("existing synthetic context is required: " + str(reason))
    gateway = urlsplit(context["gateway"])
    if gateway.hostname not in {"127.0.0.1", "localhost"} or gateway.username or gateway.password or gateway.scheme not in {"http", "https"}:
        raise RuntimeError("only the configured local gateway is allowed")
    if state_path.exists() and not resume: raise RuntimeError("retain the selected original state and use --resume")
    state = demo.read_json(state_path)
    if postfix_regression and resume and state is None: raise RuntimeError("the saved postfix intention is missing; do not replace it")
    config = demo.parse_local_env()
    identity = {"consumerId": valid_id(str(context["actors"]["consumerOwner"]["userId"])),
                "skuId": valid_id(config["MORROW_DEMO_SKU_ID"]), "spuId": valid_id(config["MORROW_DEMO_SPU_ID"]),
                "shopId": valid_id(config["MORROW_DEMO_SHOP_ID"]), "datasetId": context["datasetId"]}
    if identity["shopId"] != str(context["shops"]["primaryShopId"]) or identity["skuId"] != "9910000000012":
        raise RuntimeError("only the dedicated synthetic seed SKU and management shop are allowed")
    if state is None: state = {**identity, **lineage, "runId": "cc_" + uuid.uuid4().hex, "intents": {}, "checks": {}}
    require_lineage(state, lineage)
    if any(state.get(key) != value for key, value in identity.items()): raise RuntimeError("saved fixture identity changed")
    if state.get("completed"): return {"result": "PASS", "alreadyCompleted": True, "checks": len(state["checks"])}
    if not re.fullmatch(r"cc_[a-f0-9]{32}", state["runId"]): raise RuntimeError("invalid saved audit marker")
    client, sql = demo.ApiClient(context["gateway"]), demo.FixtureSql(); tokens = {}
    previous = demo.read_json(report_path)
    report = {"result": "RUNNING", "startedAtUtc": demo.utc_now(), "requests": [], "noPaymentAttempts": True,
              "noCartWrites": True, "noAddressWrites": True, "businessRecordsRetained": True}
    report.update(lineage)
    if previous: state.setdefault("previousAttempts", []).append({k: v for k, v in previous.items() if k != "previousAttempts"})

    def save(): demo.save_json(state_path, state)
    def check(name, condition):
        state["checks"][name] = bool(condition); save()
        if not condition: raise RuntimeError("check failed: " + name)
    def call(method, path, body=None, key=None):
        status, envelope = client.call(method, path, tokens.get("buyer"), body, key, write=method != "GET")
        report["requests"].append({"method": method, "path": path.split("?")[0], "httpStatus": status, "code": envelope.get("code")})
        if status != 200 or envelope.get("code") != "00000":
            if method != "GET" and (status >= 500 or status == 408 or envelope.get("code") in {"REQUEST_IN_PROGRESS", "SERVICE_UNAVAILABLE"}):
                raise demo.UnknownWrite("original write outcome unknown; retain body/version/key and use --resume")
            raise demo.ApiFailure(status, str(envelope.get("code")))
        return envelope.get("data")
    def read_order(): return call("GET", "/mall4cloud_order/p/myOrder/order_detail?orderId=" + valid_id(state["orderId"]))
    def submit_recovery():
        key = state["intents"]["submit"]["key"]
        try: result = call("GET", "/mall4cloud_order/a/checkout/submissions/" + quote(key, safe=""))
        except demo.ApiFailure as failure:
            if failure.status == 404 or failure.code in {"NOT_FOUND", "SUBMISSION_NOT_FOUND"}: return None
            raise
        if result["status"] == "COMPLETED": return result["result"]
        if result["status"] == "PROCESSING": return None
        raise RuntimeError("original submission was rejected; do not create another quote/order")
    def cancel_recovery():
        current = read_order()
        if current["status"] == 6: return {"orderId": state["orderId"], "status": 6, "recoveredFromOriginalOrder": True}
        if current["status"] != 1: raise RuntimeError("original order is no longer unpaid; do not mutate it")
        return None
    def write(name, method, path, body, recovery=None, replay=False):
        op = freeze_intent(state, name, method, path, body); save()
        return write_intent(op, call, save, resume, recovery, replay)
    try:
        save(); tokens["buyer"] = demo.login(client, context, "consumerOwner")
        if "addressBefore" not in state:
            addresses = call("GET", "/mall4cloud_user/user_addr/list")
            candidates = [row for row in addresses if all(row.get(key) is not None for key in ("addrId", "version", "provinceId", "cityId", "areaId"))]
            if not candidates: raise RuntimeError("the original consumer has no complete address; this audit never creates one")
            chosen = candidates[0]; valid_id(chosen["addrId"])
            state["addressBefore"] = {key: chosen[key] for key in ("addrId", "version", "provinceId", "cityId", "areaId")}; save()
        if "stockBefore" not in state:
            state["stockBefore"] = stock_snapshot(sql, state["skuId"])
            if state["stockBefore"]["available"] < 1: raise RuntimeError("dedicated SKU has no available inventory")
            save()
        body = {"skuId": state["skuId"], "count": 1, "addressId": state["addressBefore"]["addrId"],
                "remarksByShop": {state["shopId"]: state["runId"]}}
        value = write("quote", "POST", "/mall4cloud_order/a/checkout/buy-now/quote", body, lambda: recover_quote(sql, state))
        state.setdefault("quoteId", value["quoteId"]); save()
        if "quoteBefore" not in state:
            if "recoveredSnapshot" in value:
                recovered = call("GET", "/mall4cloud_order/a/checkout/quotes/" + quote(state["quoteId"], safe=""))
                if recovered["status"] != "VALID": raise RuntimeError("the original quote is not valid; do not replace it")
                value = recovered["quote"]
            verify_quote(value, state); state["quoteBefore"] = value; save()
        check("positive-cash-zero-marketing-quote", state["quoteBefore"]["payableFee"] > 0)
        result = write("submit", "POST", "/mall4cloud_order/a/checkout/submit", {"quoteId": state["quoteId"]}, submit_recovery, True)
        check("one-unpaid-order", result.get("status") == "PENDING" and len(result.get("orders", [])) == 1)
        order = result["orders"][0]; valid_id(order["orderId"])
        check("trade-money-and-tenant", result["payableFee"] == state["quoteBefore"]["payableFee"] and order["shopId"] == state["shopId"] and order["payableFee"] == result["payableFee"])
        state.setdefault("orderId", order["orderId"]); state.setdefault("paymentGroupId", result["paymentGroupId"]); save()
        if not state.get("reservedVerified"):
            held = stock_snapshot(sql, state["skuId"]); before = state["stockBefore"]
            check("one-unit-reserved-no-physical-consumption", held == {"actual": before["actual"], "available": before["available"] - 1, "reserved": before["reserved"] + 1})
            current = read_order()
            check("unpaid-detail-money", current["status"] == 1 and current.get("actualTotal") is None
                and bool(current.get("actualTotalUnavailableReason")) and current.get("fees", {}).get("payableFee") == result["payableFee"])
            state["orderBeforeCancel"] = {"version": current["version"], "status": current["status"]}; state["reservedVerified"] = True; save()
        cancel = write("cancel", "PUT", "/mall4cloud_order/p/myOrder/cancel/" + state["orderId"],
            {"version": state["orderBeforeCancel"]["version"], "reason": "local checkout audit " + state["runId"]}, cancel_recovery, True)
        check("original-order-cancelled", cancel.get("status") == 6 and str(cancel.get("orderId")) == state["orderId"])
        until = time.monotonic() + 120
        while stock_snapshot(sql, state["skuId"]) != state["stockBefore"]:
            if time.monotonic() >= until: raise RuntimeError("original reservation release still pending; resume the same order")
            time.sleep(2)
        check("inventory-restored-without-adjustments", stock_snapshot(sql, state["skuId"]) == state["stockBefore"])
        final = read_order(); check("original-order-remains-cancelled", final["status"] == 6)
        group = sql_text(state["paymentGroupId"])
        counts = sql.query("SELECT (SELECT COUNT(*) FROM mall4cloud_payment.checkout_payment_attempt WHERE payment_group_id=" + group
            + "),(SELECT COUNT(*) FROM mall4cloud_order.checkout_payment_group_order WHERE payment_group_id=" + group + ");").split("\t")
        check("no-payment-attempt-or-second-order", counts == ["0", "1"])
        state["completed"] = True; save(); report["result"] = "PASS"
    except Exception as error:
        report.update(result="FAILED", error=type(error).__name__ + ": " + str(error)); raise
    finally:
        demo.logout(client, tokens)
        report.update(checks=state["checks"], previousAttempts=state.get("previousAttempts", []), finishedAtUtc=demo.utc_now())
        demo.save_json(report_path, report)
    return {"result": "PASS", "checks": len(state["checks"]), "report": str(report_path.relative_to(ROOT))}


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--run-fixtures", action="store_true"); parser.add_argument("--resume", action="store_true")
    parser.add_argument("--postfix-regression", action="store_true", help="one fixed-journal regression after the original completed audit")
    args = parser.parse_args(argv)
    if not args.run_fixtures: parser.error("explicit --run-fixtures is required; --resume alone never permits writes")
    try: print(run(args.resume, args.postfix_regression)); return 0
    except Exception as error: print(type(error).__name__ + ": " + str(error), file=sys.stderr); return 1


if __name__ == "__main__": raise SystemExit(main())
