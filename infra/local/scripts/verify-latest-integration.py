#!/usr/bin/env python3
"""Explicit local, no-funds smoke audit of the 2026-12-11 delivery.

Creates only isolated non-admin read roles and one clearly synthetic inbox message.
Retains original IDs/bodies on interruption; never enables transaction/channel flags.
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
from urllib.parse import urlencode, urlsplit
import uuid

ROOT = Path(__file__).resolve().parents[3]
RUNTIME = ROOT / "infra/local/.runtime"
STATE = RUNTIME / "latest-integration-state.json"
REPORT = RUNTIME / "latest-integration-http.json"
SERVICES = {"mall4cloud-" + name for name in ("gateway", "auth", "rbac", "leaf", "multishop", "platform", "biz", "product", "search", "user", "order", "payment")}


def load(name, path):
    spec = importlib.util.spec_from_file_location(name, path)
    module = importlib.util.module_from_spec(spec)
    sys.modules[name] = module
    spec.loader.exec_module(module)
    return module


def local_gateway(url):
    parsed = urlsplit(url)
    if (parsed.scheme not in {"http", "https"} or parsed.hostname not in {"localhost", "127.0.0.1"}
            or parsed.username or parsed.password or parsed.query or parsed.fragment or parsed.path not in {"", "/"}
            or parsed.port != 8000):
        raise RuntimeError("only the configured local gateway on port 8000 is allowed")


def valid_id(value):
    return isinstance(value, str) and re.fullmatch(r"[1-9][0-9]{0,18}", value) and int(value) <= 9223372036854775807


def role_sql(demo, context, state):
    fixture = load("latest_integration_roles", ROOT / "infra/local/scripts/verify-catalog-menu-settings.py")
    fixture.MERCHANT_GRANTS = ("dashboard:read",)
    fixture.PLATFORM_GRANTS = ("dashboard:read", "monitor:read")
    return fixture.identity_sql(demo, context, state)


def message_spec(state):
    if not re.fullmatch(r"cm_[0-9a-f]{9}", str(state.get("runId", ""))) or not valid_id(state.get("buyerId")):
        raise RuntimeError("invalid synthetic message owner or marker")
    return {"userId": state["buyerId"], "source": "AUDIT", "eventKey": "latest-integration:" + state["runId"],
            "type": "SYSTEM", "title": "Local integration audit " + state["runId"],
            "content": "Synthetic inbox fixture only; no order, points, payment or delivery event occurred.",
            "targetType": "NONE", "targetId": None, "visible": 1}


def message_fixture_sql(demo, state):
    data = message_spec(state)
    q = demo.sql_text
    digest = hashlib.sha256(json.dumps(data, sort_keys=True, separators=(",", ":")).encode()).hexdigest()
    owner, source, event = data["userId"], q(data["source"]), q(data["eventKey"])
    return f"""SET NAMES utf8mb4 COLLATE utf8mb4_general_ci;
USE mall4cloud_user;
CREATE TEMPORARY TABLE latest_message_guard(id INT PRIMARY KEY);
INSERT INTO latest_message_guard VALUES(1);
START TRANSACTION;
INSERT INTO latest_message_guard SELECT 1 WHERE (SELECT COUNT(*) FROM user WHERE user_id={owner} AND status=1)<>1;
SELECT user_id FROM user WHERE user_id={owner} FOR UPDATE;
INSERT INTO latest_message_guard SELECT 1 WHERE EXISTS(SELECT 1 FROM consumer_message WHERE source={source} AND event_key={event});
INSERT INTO consumer_message(user_id,source,event_key,payload_hash,type,title,content,target_type,target_id,visible,created_at)
VALUES({owner},{source},{event},'{digest}','SYSTEM',{q(data['title'])},{q(data['content'])},'NONE',NULL,1,UTC_TIMESTAMP(3));
COMMIT;
""", digest


def message_row(sql, demo, state):
    data = message_spec(state)
    raw = sql.query("SELECT JSON_OBJECT('messageId',CAST(message_id AS CHAR),'userId',CAST(user_id AS CHAR),"
        "'source',source,'eventKey',event_key,'digest',payload_hash,'type',type,'title',title,'content',content,"
        "'targetType',target_type,'targetId',target_id,'visible',visible,'readAt',"
        "IF(read_at IS NULL,NULL,DATE_FORMAT(read_at,'%Y-%m-%dT%H:%i:%s.%fZ'))) FROM mall4cloud_user.consumer_message "
        "WHERE source=" + demo.sql_text(data["source"]) + " AND event_key=" + demo.sql_text(data["eventKey"]) + ";")
    lines = raw.splitlines()
    if not lines:
        return None
    if len(lines) != 1:
        raise RuntimeError("synthetic message identity is not unique")
    row = json.loads(lines[0])
    _, digest = message_fixture_sql(demo, state)
    if (any(row.get(key) != value for key, value in data.items()) or row.get("digest") != digest
            or not valid_id(row.get("messageId"))):
        raise RuntimeError("the saved synthetic message was modified; preserve the journal")
    return row


def persisted_write(state, save, call, name, method, path, body, actor, actor_id, expected=200, code="00000"):
    wanted = {"method": method, "path": path, "body": copy.deepcopy(body), "actor": actor,
              "actorId": actor_id, "version": body.get("version"), "key": None,
              "expectedStatus": expected, "expectedCode": code}
    operation = state["intents"].setdefault(name, wanted)
    if any(operation.get(key) != value for key, value in wanted.items()):
        raise RuntimeError("the original write intention changed: " + name)
    if operation.get("completed"):
        return operation.get("result")
    if operation.get("attempted"):
        raise RuntimeError("inspect the original uncertain write before retry: " + name)
    operation["attempted"] = True
    save()
    result = call(method, path, actor, copy.deepcopy(body), expected, code)
    operation.update(completed=True, result=result)
    save()
    return result


def run(resume=False):
    demo = load("latest_integration_demo", ROOT / "infra/local/scripts/prepare-management-aftersale-demo.py")
    context, reason = demo.load_context()
    if not context:
        raise RuntimeError("synthetic management context unavailable: " + str(reason))
    local_gateway(context["gateway"])
    if STATE.exists() and not resume:
        raise RuntimeError("existing journal retained; use --run-fixtures --resume")
    state = demo.read_json(STATE)
    if state is None:
        marker = "cm_" + uuid.uuid4().hex[:9]
        number = 8_600_000_000_000_000 + uuid.uuid4().int % 1_000_000_000
        state = {"runId": marker, "staffCodeVersion": 2, "datasetId": context["datasetId"], "shopId": str(context["shops"]["primaryShopId"]),
                 "buyerId": str(context["actors"]["consumerOwner"]["userId"]), "checks": {}, "intents": {},
                 "actors": {label: {"principal": marker + "_" + label[0], "userId": str(number+i),
                    "uid": str(number+100+i), "roleId": str(number+200+i)}
                    for i, label in enumerate(("merchant", "platform", "restricted"), 1)}}
    if (state["datasetId"] != context["datasetId"] or state["shopId"] != str(context["shops"]["primaryShopId"])
            or state["buyerId"] != str(context["actors"]["consumerOwner"]["userId"])):
        raise RuntimeError("the original fixture dataset or identity changed")
    if state.get("completed"):
        return {"result": "PASS", "alreadyCompleted": True, "checks": len(state["checks"])}
    client, sql, tokens = demo.ApiClient(context["gateway"]), demo.FixtureSql(), {}
    report = {"result": "RUNNING", "realFunds": False, "changedConfiguration": False, "requests": [],
              "startedAtUtc": demo.utc_now(), "priorAttempts": []}
    prior = demo.read_json(REPORT)
    if prior:
        report["priorAttempts"] = prior.get("priorAttempts", []) + [{k: v for k, v in prior.items() if k != "priorAttempts"}]
        if prior.get("error") == "RuntimeError: check failed: security-facts" and state["checks"].get("security-facts") is False:
            state.setdefault("resolvedChecks", {}).setdefault("security-facts", {
                "originalValue": False, "reason": "Probe expected a list; frozen SecurityInfo.sessions is a nonnegative session count.",
                "originalReportSha256": hashlib.sha256(json.dumps(prior, sort_keys=True).encode()).hexdigest(),
                "requiresNewSuccessfulCheck": True})

    def save(): demo.save_json(STATE, state)
    def check(name, condition):
        state["checks"][name] = bool(condition); save()
        if not condition: raise RuntimeError("check failed: " + name)
    def call(method, path, actor="buyer", body=None, expected=200, code="00000"):
        actual, envelope = client.call(method, path, tokens.get(actor), body=body, write=method != "GET")
        report["requests"].append({"method": method, "path": path.split("?")[0], "actor": actor,
                                   "httpStatus": actual, "code": envelope.get("code")})
        check(method + " " + path.split("?")[0] + " " + actor + " " + str(expected), actual == expected and envelope.get("code") == code)
        return envelope.get("data")
    def count(value): return isinstance(value, int) and not isinstance(value, bool) and value >= 0
    def page(name, data):
        check(name, isinstance(data, dict) and isinstance(data.get("list"), list) and count(data.get("total"))
              and data.get("pageNum") == 1 and data.get("pageSize") == 20)
    def write(name, body, actor="buyer", expected=200, code="00000"):
        owner = state["buyerId"] if actor == "buyer" else state["otherId"]
        return persisted_write(state, save, call, name, "PUT", "/mall4cloud_user/a/messages/read", body, actor, owner, expected, code)

    try:
        save()
        identity = state.setdefault("identityFixture", {"attempted": False})
        if identity["attempted"] and not identity.get("completed"):
            ids = ",".join(row["uid"] for row in state["actors"].values())
            if sql.query("SELECT COUNT(*) FROM mall4cloud_auth.auth_account WHERE uid IN(" + ids + ");") != "3":
                raise RuntimeError("uncertain fixture bootstrap; inspect the original IDs before retrying")
            state["identitiesReady"] = True
        statement = role_sql(demo, context, state)
        identity.update(attempted=True, sqlSha256=hashlib.sha256(statement.encode()).hexdigest()); save()
        sql.query(statement)
        identity["completed"] = True; state["identitiesReady"] = True; save()
        for label, actor in state["actors"].items():
            source = context["actors"]["merchantManager" if label == "merchant" else "platformAuditor"]
            tokens[label] = client.success("POST", "/mall4cloud_auth/ua/login", body={"principal": actor["principal"],
                "credentials": demo.resolve_actor_password(source), "sysType": 1 if label == "merchant" else 2}, write=True)["accessToken"]
        tokens["buyer"] = demo.login(client, context, "consumerOwner")
        env = demo.parse_local_env()
        phone, password_key = env["MORROW_DEMO_PHONE"], "MORROW_DEMO_PASSWORD"
        if phone == context["actors"]["consumerOwner"]["principal"]:
            phone, password_key = env["MORROW_TEST_PHONE"], "MORROW_TEST_PASSWORD"
        tokens["other"] = client.success("POST", "/mall4cloud_auth/ua/login", body={"principal": phone, "credentials": env[password_key], "sysType": 0}, write=True)["accessToken"]
        other = call("GET", "/mall4cloud_user/a/user/simple_info", "other")
        state.setdefault("otherId", other["userId"])
        check("foreign-consumer-frozen", other["userId"] == state["otherId"] and other["userId"] != state["buyerId"])
        security = call("GET", "/mall4cloud_auth/a/security")
        check("security-facts", isinstance(security.get("paymentPasswordSet"), bool)
              and count(security.get("paymentPasswordVersion")) and count(security.get("sessions")))
        summary = call("GET", "/mall4cloud_user/a/member/summary")
        check("member-summary-own-facts", summary["profile"]["userId"] == state["buyerId"]
              and all(count(summary.get(key)) for key in ("balanceFee", "favoriteCount", "availableCouponCount", "unreadMessages"))
              and isinstance(summary.get("points"), dict) and isinstance(summary.get("orderCounts"), dict))
        balance = call("GET", "/mall4cloud_payment/a/balance")
        check("balance-summary-agrees", all(count(balance.get(key)) for key in ("balanceFee", "availableFee", "reservedFee"))
              and balance["availableFee"] + balance["reservedFee"] == balance["balanceFee"] == summary["balanceFee"])
        page("balance-ledger", call("GET", "/mall4cloud_payment/a/balance/ledger?pageNum=1&pageSize=20"))
        for name, path in (("public-activities", "/mall4cloud_multishop/ua/activities/page?pageNum=1&pageSize=20"),
                           ("public-exchanges", "/mall4cloud_product/ua/exchanges/page?pageNum=1&pageSize=20")):
            page(name, call("GET", path, "anonymous"))
        shop = call("GET", "/mall4cloud_multishop/ua/shop_detail/head_info?" + urlencode({"shopId": state["shopId"]}), "anonymous")
        check("public-shop-freight-policy", str(shop.get("shopId")) == state["shopId"] and isinstance(shop.get("servicePromises"), list))
        freight = json.loads(sql.query("SELECT JSON_OBJECT('configured',COUNT(*)=1,'threshold',MAX(free_threshold_fee)) "
            "FROM mall4cloud_multishop.morrow_shop_freight_rule WHERE shop_id=" + state["shopId"] + ";"))
        check("public-freight-promise-matches-stored-rule",
              any(item.get("code") == "FREE_SHIPPING_THRESHOLD" for item in shop["servicePromises"])
              == (bool(freight["configured"]) and freight["threshold"] is not None))
        home = call("GET", "/mall4cloud_multishop/ua/storefront/home?shopId=0&client=WEB", "anonymous")
        check("storefront-response", isinstance(home, dict))
        for role, path in (("merchant", "/mall4cloud_multishop/m/dashboard"), ("platform", "/mall4cloud_platform/p/dashboard")):
            dashboard = call("GET", path, role)
            check(role + "-dashboard-facts", all(count(dashboard.get(key)) for key in ("pendingOrders", "pendingAftersales", "pendingProducts", "unrepliedReviews", "pendingApplications"))
                  and all(isinstance(dashboard.get(key), list) for key in ("recentOrders", "recentApplications")))
        monitor_path = "/mall4cloud_platform/p/monitoring"
        monitoring = call("GET", monitor_path, "platform")
        check("twelve-real-monitoring-results", isinstance(monitoring, list) and len(monitoring) == 12
              and {row.get("service") for row in monitoring} == SERVICES
              and all(row.get("status") == "UP" and count(row.get("responseTimeMs")) for row in monitoring))
        for path, actor in ((monitor_path, "restricted"), (monitor_path, "merchant"), (monitor_path, "buyer"),
                            ("/mall4cloud_platform/p/dashboard", "restricted"), ("/mall4cloud_payment/a/balance", "merchant"),
                            ("/mall4cloud_auth/a/security", "platform")):
            call("GET", path, actor, expected=403, code="FORBIDDEN")
        for path in ("/mall4cloud_user/a/member/summary", "/mall4cloud_user/a/messages/page", "/mall4cloud_payment/a/balance"):
            call("GET", path, "anonymous", expected=401, code="A00004")

        message_operation = state.setdefault("messageFixture", {"body": message_spec(state), "attempted": False})
        if message_operation["body"] != message_spec(state): raise RuntimeError("original message intention changed")
        row = message_row(sql, demo, state)
        if not row:
            if message_operation["attempted"]: raise RuntimeError("original message insert outcome is unknown; retain the journal")
            statement, _ = message_fixture_sql(demo, state)
            message_operation.update(attempted=True, sqlSha256=hashlib.sha256(statement.encode()).hexdigest()); save()
            sql.query(statement); row = message_row(sql, demo, state)
            if not row: raise RuntimeError("message insert was not confirmed")
        message_operation.update(completed=True, messageId=row["messageId"]); save()
        message_id = row["messageId"]
        body = {"ids": [message_id], "all": False}
        if not state.get("messageReadCompleted"):
            inbox = call("GET", "/mall4cloud_user/a/messages/page?pageNum=1&pageSize=20")
            item = next((item for item in inbox["list"] if item["messageId"] == message_id), None)
            check("synthetic-message-owner-visible", item is not None and item["title"] == message_spec(state)["title"])
            write("foreign-message-read", body, "other", 404, "NOT_FOUND")
            if not state["intents"].get("owner-message-read", {}).get("attempted"):
                check("foreign-message-read-no-change", message_row(sql, demo, state)["readAt"] is None)
                unread = call("GET", "/mall4cloud_user/a/messages/unread-count")
                check("unread-count-includes-fixture", count(unread.get("unreadCount")) and unread["unreadCount"] >= 1)
            write("owner-message-read", body)
            first = message_row(sql, demo, state)["readAt"]
            state.setdefault("messageReadAt", first); save()
            check("message-read-has-time", first is not None and first == state["messageReadAt"])
            write("owner-message-read-repeat", body)
            check("message-read-repeat-preserves-time", message_row(sql, demo, state)["readAt"] == state["messageReadAt"])
            unread_page = call("GET", "/mall4cloud_user/a/messages/page?pageNum=1&pageSize=20&unreadOnly=true")
            check("read-message-not-in-unread-page", all(item["messageId"] != message_id for item in unread_page["list"]))
            state["messageReadCompleted"] = True; save()
        if any(op.get("attempted") and not op.get("completed") for op in state["intents"].values()):
            raise RuntimeError("an original write remains unresolved")
        if not all(state["checks"].values()): raise RuntimeError("a live check remains unresolved")
        state["completed"] = True; save(); report["result"] = "PASS"
    except Exception as error:
        report.update(result="FAILED", error=type(error).__name__ + ": " + str(error)); raise
    finally:
        demo.logout(client, tokens)
        report.update(checks=state["checks"], resolvedChecks=state.get("resolvedChecks", {}), finishedAtUtc=demo.utc_now())
        demo.save_json(REPORT, report)
    return {"result": "PASS", "checks": len(state["checks"]), "report": str(REPORT.relative_to(ROOT))}


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--run-fixtures", action="store_true")
    parser.add_argument("--resume", action="store_true")
    args = parser.parse_args(argv)
    if not args.run_fixtures: parser.error("explicit --run-fixtures is required; --resume alone never allows writes")
    try:
        print(run(args.resume)); return 0
    except Exception as error:
        print(type(error).__name__ + ": " + str(error), file=sys.stderr); return 1


if __name__ == "__main__":
    raise SystemExit(main())
