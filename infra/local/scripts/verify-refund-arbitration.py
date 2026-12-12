#!/usr/bin/env python3
"""Explicit local TEST payment, mixed-benefit refund and platform-arbitration audit.

Never enables TEST/marketing itself. Preserve the original journal on any failure;
--resume reuses the same identities, order, request bodies, versions and keys.
Business records and isolated audit identities are retained, not deleted.
"""
from __future__ import annotations

import argparse
import datetime as dt
import hashlib
import hmac
import importlib.util
import json
from pathlib import Path
import re
import sys
import time
from urllib.error import HTTPError
from urllib.parse import quote, urlsplit
from urllib.request import Request, urlopen
import uuid

ROOT = Path(__file__).resolve().parents[3]
RUNTIME = ROOT / "infra/local/.runtime"
STATE = RUNTIME / "refund-arbitration-state.json"
REPORT = RUNTIME / "refund-arbitration-http.json"
MERCHANT_GRANTS = ("order:read", "order:ship", "aftersale:read", "aftersale:review", "inventory:read", "inventory:adjust")
PLATFORM_GRANTS = ("aftersale:arbitrate", "p-coupon:read", "p-coupon:write", "promotion:publish", "points:adjust")


def fixture_principal(run_id, label):
    # Staff login policy is 4--16 ASCII letters/digits/underscores, independently of DTO's max32.
    suffix = {"merchant": "m", "platform": "p", "restricted": "r"}[label]
    return "rf_" + hashlib.sha256(run_id.encode()).hexdigest()[:9] + "_" + suffix


def fixture_id(value):
    if not re.fullmatch(r"[1-9][0-9]{0,18}", str(value)) or int(value) > 9223372036854775807:
        raise RuntimeError("invalid synthetic identity ID")
    return str(value)


def staff_codes(demo, user, version):
    """Only pre-660 journals can match a legacy code or the exact corrected code."""
    if version not in (1, 2):
        raise RuntimeError("unknown staff code version")
    code = demo.sql_text("RF-AUDIT-" + fixture_id(user))
    return code, (code if version == 2 else f"'RF-AUDIT',{code}")


def principal_repair_sql(demo, actor, repair, label, *, code_version=1):
    """Recover a fixture-only invalid login name, preserving actor IDs and every business intention."""
    q = demo.sql_text
    uid, user = fixture_id(actor["uid"]), fixture_id(actor["userId"])
    _, accepted = staff_codes(demo, user, code_version)
    old, new = q(repair["old"]), q(repair["new"])
    kind = 1 if label == "merchant" else 2
    table, column = ("mall4cloud_multishop.shop_user", "shop_user_id") if kind == 1 else ("mall4cloud_platform.sys_user", "sys_user_id")
    return f"""USE mall4cloud_rbac;
CREATE TEMPORARY TABLE rf_alias_guard(id INT PRIMARY KEY);
INSERT INTO rf_alias_guard VALUES(1);
START TRANSACTION;
INSERT INTO rf_alias_guard SELECT 1 WHERE (SELECT COUNT(*) FROM mall4cloud_auth.auth_account a
 JOIN {table} s ON s.{column}=a.user_id WHERE a.uid={uid} AND a.user_id={user} AND a.sys_type={kind}
 AND a.is_admin=0 AND a.username IN({old},{new}) AND BINARY s.code IN({accepted}) AND s.nick_name IN({old},{new}))<>1;
UPDATE mall4cloud_auth.auth_account a JOIN {table} s ON s.{column}=a.user_id
 SET a.username={new} WHERE a.uid={uid} AND a.user_id={user} AND a.sys_type={kind}
 AND a.is_admin=0 AND a.username={old} AND BINARY s.code IN({accepted}) AND s.nick_name IN({old},{new});
UPDATE {table} s SET s.nick_name={new} WHERE s.{column}={user} AND BINARY s.code IN({accepted}) AND s.nick_name={old}
 AND EXISTS(SELECT 1 FROM mall4cloud_auth.auth_account a WHERE a.uid={uid} AND a.user_id={user} AND a.sys_type={kind} AND a.is_admin=0 AND a.username={new});
INSERT INTO rf_alias_guard SELECT 1 WHERE (SELECT COUNT(*) FROM mall4cloud_auth.auth_account WHERE uid={uid} AND user_id={user} AND sys_type={kind} AND username={new})<>1;
COMMIT;
"""


def load_demo():
    path = ROOT / "infra/local/scripts/prepare-management-aftersale-demo.py"
    spec = importlib.util.spec_from_file_location("refund_arbitration_demo", path)
    module = importlib.util.module_from_spec(spec)
    sys.modules[spec.name] = module
    spec.loader.exec_module(module)
    return module


def result_reference(data):
    """Only nonsecret scalar references and submit-order references enter the journal."""
    if not isinstance(data, dict):
        return data if data is None or isinstance(data, (str, int, bool)) else None
    fields = {"aftersaleId", "orderId", "shopId", "orderItemId", "version", "status", "refundId",
              "refundGoodsFee", "refundFreightFee", "refundTotalFee", "couponId", "couponInstanceId",
              "quoteId", "tradeId", "paymentGroupId", "attemptId", "payableFee", "goodsFee", "discountFee",
              "pointsFee", "rewardPoints", "alreadySigned", "entryId", "businessId", "batchExpiresAt", "addrId"}
    result = {k: v for k, v in data.items() if k in fields and (v is None or isinstance(v, (str, int, bool)))}
    if isinstance(data.get("orders"), list):
        result["orders"] = [result_reference(row) for row in data["orders"]]
    return result


def intent(journal, name, method, path, body):
    """Existing intents always win over a newly read version or rebuilt body."""
    old = journal.setdefault("intents", {}).get(name)
    if old is not None:
        if old["method"] != method or old["path"] != path:
            raise RuntimeError("saved operation location changed; preserve original intent")
        return old
    value = {"method": method, "path": path, "body": body,
             "key": "rfAudit_" + hashlib.sha256((journal["runId"] + "|" + name).encode()).hexdigest()[:48]}
    journal["intents"][name] = value
    return value


def ensure_fixture_address(client, token, state, save):
    """Non-idempotent address creation recovers by the same owner's unique fixture marker."""
    path="/mall4cloud_user/user_addr"
    rows=client.success("GET",path+"/list",token)
    if not isinstance(rows,list):raise RuntimeError("owner address list is invalid")
    operation=intent(state,"create_address","POST",path,{"consignee":"验收"+state["runId"],"mobile":"19900000000",
        "provinceId":"61","cityId":"6101","areaId":"610116","province":"陕西省","city":"西安市","area":"长安区",
        "addr":"校内合成退款验收地址-"+state["runId"],"postCode":"710000","isDefault":0})
    body=operation["body"]
    # Save the complete original intention and the pre-existing defaults before the first create attempt.
    if "addressExistingDefaults" not in state:
        state["addressExistingDefaults"]={str(row["addrId"]):{"isDefault":row["isDefault"],"version":row.get("version")}
            for row in rows if row.get("consignee")!=body["consignee"] or row.get("addr")!=body["addr"]}
    save()
    def matching(values):
        found=[row for row in values if row.get("consignee")==body["consignee"] and row.get("addr")==body["addr"]]
        if len(found)>1:raise RuntimeError("duplicate fixture address markers; preserve original journal")
        return found
    matches=matching(rows)
    if state.get("fixtureAddressId"):
        if not matches or str(matches[0]["addrId"])!=state["fixtureAddressId"]:
            raise RuntimeError("saved fixture address is missing or changed; do not create a replacement")
    elif not matches:
        if operation.get("attempted"):
            raise RuntimeError("address create outcome unresolved; query original owner/marker instead of repeating POST")
        operation["attempted"]=True;save()
        response=client.success("POST",path,token,body=body,key=operation["key"],write=True)
        operation["result"]=result_reference(response);save()
        rows=client.success("GET",path+"/list",token);matches=matching(rows)
        if not matches or str(response.get("addrId"))!=str(matches[0]["addrId"]):
            raise RuntimeError("created fixture address is not yet confirmed in the owner's list")
    chosen=matches[0]
    if any(chosen.get(key)!=value for key,value in body.items() if key!="isDefault"):
        raise RuntimeError("fixture address facts changed; preserve original intention")
    current={str(row["addrId"]):row for row in rows}
    for address_id,old in state["addressExistingDefaults"].items():
        row=current.get(address_id)
        if row is None or row.get("isDefault")!=old["isDefault"] or row.get("version")!=old["version"]:
            raise RuntimeError("pre-existing address/default changed during fixture preparation")
    state["fixtureAddressId"]=str(chosen["addrId"])
    state["fixtureFirstAddressAutoDefault"]=not state["addressExistingDefaults"] and chosen.get("isDefault")==1
    save()
    return state["fixtureAddressId"]


def identity_sql(demo, context, state):
    """Guarded, insert-only fixture identities; no existing seed/management grants change."""
    q = demo.sql_text
    shop = fixture_id(state["shopId"])
    sources = context["actors"]
    merchant_source = fixture_id(sources["merchantManager"]["uid"])
    platform_source = fixture_id(sources["platformAuditor"]["uid"])
    actors = state["actors"]
    if set(actors) != {"merchant", "platform", "restricted"}:
        raise RuntimeError("invalid synthetic actor set")
    for key in ("uid", "userId", "roleId"):
        if len({fixture_id(row[key]) for row in actors.values()}) != 3:
            raise RuntimeError("duplicate synthetic identity ID")
    all_uids = ",".join(str(row["uid"]) for row in actors.values())
    all_users = ",".join(str(row["userId"]) for row in actors.values())
    commands = ["SET NAMES utf8mb4 COLLATE utf8mb4_general_ci", "USE mall4cloud_rbac",
                "SET @rf_lock=GET_LOCK('morrow.refund-arbitration-fixture',0)",
                "CREATE TEMPORARY TABLE rf_fixture_guard(id INT PRIMARY KEY)", "INSERT INTO rf_fixture_guard VALUES(1)",
                "INSERT INTO rf_fixture_guard SELECT 1 WHERE COALESCE(@rf_lock,0)<>1", "START TRANSACTION",
                f"SET @rf_existing=(SELECT COUNT(*) FROM mall4cloud_auth.auth_account WHERE uid IN({all_uids}))",
                "INSERT INTO rf_fixture_guard SELECT 1 WHERE @rf_existing NOT IN(0,3)",
                f"INSERT INTO rf_fixture_guard SELECT 1 WHERE (SELECT COUNT(*) FROM mall4cloud_auth.auth_account WHERE uid={merchant_source} AND sys_type=1 AND tenant_id={shop} AND status=1)<>1",
                f"INSERT INTO rf_fixture_guard SELECT 1 WHERE (SELECT COUNT(*) FROM mall4cloud_auth.auth_account WHERE uid={platform_source} AND sys_type=2 AND status=1)<>1"]
    if state.get("identitiesReady"):
        commands.append("INSERT INTO rf_fixture_guard SELECT 1 WHERE @rf_existing<>3")
    for label, actor in actors.items():
        uid, user, role, principal = actor["uid"], actor["userId"], actor["roleId"], q(actor["principal"])
        code, accepted = staff_codes(demo, user, state.get("staffCodeVersion", 1))
        kind = 1 if label == "merchant" else 2
        tenant = shop if kind == 1 else "NULL"
        table, column = ("mall4cloud_multishop.shop_user", "shop_user_id") if kind == 1 else ("mall4cloud_platform.sys_user", "sys_user_id")
        shop_guard = f" AND s.shop_id={shop}" if kind == 1 else ""
        commands += [f"INSERT INTO rf_fixture_guard SELECT 1 WHERE @rf_existing=3 AND (SELECT COUNT(*) FROM mall4cloud_auth.auth_account a JOIN {table} s ON s.{column}=a.user_id WHERE a.uid={uid} AND a.user_id={user} AND a.username={principal} AND a.sys_type={kind} AND a.status=1 AND a.is_admin=0 AND (a.tenant_id <=> {tenant}) AND s.nick_name={principal} AND s.has_account=1 AND BINARY s.code IN({accepted}){shop_guard})<>1",
                     f"INSERT INTO rf_fixture_guard SELECT 1 WHERE @rf_existing=3 AND (SELECT COUNT(*) FROM mall4cloud_rbac.role r JOIN mall4cloud_rbac.user_role ur ON ur.role_id=r.role_id WHERE r.role_id={role} AND ur.user_id={user} AND r.create_user_id={user} AND r.biz_type={kind} AND (r.tenant_id <=> {tenant}) AND r.remark='isolated refund/arbitration audit')<>1",
                     f"INSERT INTO rf_fixture_guard SELECT 1 WHERE @rf_existing=0 AND EXISTS(SELECT 1 FROM mall4cloud_rbac.role WHERE role_id={role})",
                     f"INSERT INTO rf_fixture_guard SELECT 1 WHERE @rf_existing=0 AND EXISTS(SELECT 1 FROM mall4cloud_auth.auth_account WHERE user_id={user} AND sys_type={kind})"]
        if kind == 1:
            commands.append(f"INSERT INTO mall4cloud_multishop.shop_user(shop_user_id,shop_id,nick_name,code,has_account) SELECT {user},{shop},{principal},{code},1 WHERE @rf_existing=0")
        else:
            commands.append(f"INSERT INTO mall4cloud_platform.sys_user(sys_user_id,nick_name,avatar,code,has_account) SELECT {user},{principal},'',{code},1 WHERE @rf_existing=0")
        source = merchant_source if kind == 1 else platform_source
        commands += [f"INSERT INTO mall4cloud_auth.auth_account(uid,username,password,create_ip,status,sys_type,user_id,tenant_id,is_admin) SELECT {uid},{principal},password,'127.0.0.1',1,{kind},{user},{tenant},0 FROM mall4cloud_auth.auth_account WHERE uid={source} AND @rf_existing=0",
                     f"INSERT INTO mall4cloud_rbac.role(role_id,role_name,remark,create_user_id,biz_type,tenant_id) SELECT {role},{principal},'isolated refund/arbitration audit',{user},{kind},{tenant} WHERE @rf_existing=0",
                     f"INSERT INTO mall4cloud_rbac.user_role(user_id,role_id) SELECT {user},{role} WHERE @rf_existing=0"]
        grants = MERCHANT_GRANTS if kind == 1 else PLATFORM_GRANTS if label == "platform" else ()
        if grants:
            values = ",".join(q(value) for value in grants)
            commands += [f"INSERT INTO rf_fixture_guard SELECT 1 WHERE (SELECT COUNT(DISTINCT permission) FROM mall4cloud_rbac.menu_permission WHERE biz_type={kind} AND permission IN({values}))<>{len(grants)}",
                         f"INSERT INTO mall4cloud_rbac.role_menu(role_id,menu_id,menu_permission_id) SELECT {role},menu_id,menu_permission_id FROM mall4cloud_rbac.menu_permission WHERE biz_type={kind} AND permission IN({values}) AND @rf_existing=0"]
    commands += [f"INSERT INTO rf_fixture_guard SELECT 1 WHERE (SELECT COUNT(*) FROM mall4cloud_auth.auth_account WHERE uid IN({all_uids}) AND user_id IN({all_users}))<>3",
                 f"INSERT INTO rf_fixture_guard SELECT 1 WHERE EXISTS(SELECT 1 FROM mall4cloud_rbac.role_menu WHERE role_id={actors['restricted']['roleId']})",
                 "COMMIT", "DO RELEASE_LOCK('morrow.refund-arbitration-fixture')"]
    return ";\n".join(commands) + ";\n"


def execute(resume=False):
    demo = load_demo()
    context, reason = demo.load_context()
    if context is None:
        raise RuntimeError("management context unavailable: " + str(reason))
    if urlsplit(context["gateway"]).hostname not in {"localhost", "127.0.0.1"}:
        raise RuntimeError("only the explicitly configured local gateway is allowed")
    if STATE.exists() and not resume:
        raise RuntimeError("existing fixture journal retained; use --resume, never create another dataset")
    state = demo.read_json(STATE)
    if state and state.get("completed"):
        return {"result": "PASS", "alreadyCompleted": True, "report": str(REPORT.relative_to(ROOT))}
    config = demo.parse_local_env()
    if state is None:
        number = 8_400_000_000_000_000 + uuid.uuid4().int % 1_000_000_000
        run_id = "rf_" + uuid.uuid4().hex[:12]
        state = {"schemaVersion": 1, "staffCodeVersion": 2, "runId": run_id, "datasetId": context["datasetId"],
                 "shopId": str(context["shops"]["primaryShopId"]), "intents": {}, "checks": {},
                 "actors": {label: {"principal": fixture_principal(run_id,label), "userId": str(number+i),
                                     "uid": str(number+100+i), "roleId": str(number+200+i)}
                            for i, label in enumerate(("merchant", "platform", "restricted"), 1)}}
        demo.save_json(STATE, state)
    if state["datasetId"] != context["datasetId"] or state["shopId"] != str(context["shops"]["primaryShopId"]):
        raise RuntimeError("saved fixture belongs to another management dataset; preserve journal")
    client, sql = demo.ApiClient(context["gateway"]), demo.FixtureSql()
    tokens = {}
    report = {"result": "RUNNING", "paymentMode": "TEST", "realFunds": False, "auditRecordsRetained": True,
              "runId": state["runId"], "requests": [], "checks": [], "startedAtUtc": demo.utc_now()}
    def save(): demo.save_json(STATE, state)
    def check(name, condition):
        state["checks"][name] = bool(condition)
        save()
        if not condition: raise RuntimeError("check failed: " + name)
    def read(path, who="buyer"): return client.success("GET", path, tokens.get(who))
    def write(name, path, body, who="buyer", method="POST", replay=False):
        operation = intent(state, name, method, path, body); save()
        if "result" in operation and not replay:
            return operation["result"]
        value = client.success(method, path, tokens[who], body=operation["body"], key=operation["key"], write=True)
        operation["result"] = result_reference(value); save()
        report["requests"].append({"operation": name, "method": method, "path": path.split("?")[0], "result": "SUCCESS"})
        return operation["result"]
    def denied(name, path, who, status=403, method="GET", body=None):
        actual, envelope = client.call(method, path, tokens[who], body=body,
                                       key="denied_"+state["runId"], write=method!="GET")
        check(name, actual == status and envelope.get("code") in {"FORBIDDEN", "NOT_FOUND"})
    def poll(name, getter, predicate, timeout=120):
        deadline = time.monotonic() + timeout
        while True:
            value = getter()
            if predicate(value): check(name, True); return value
            if time.monotonic() >= deadline: raise RuntimeError(name + " timeout; preserve original journal")
            time.sleep(1)
    def account(): return read("/mall4cloud_user/a/points/account")
    def inventory(): return sql.query("SELECT actual_stock,stock,lock_stock FROM mall4cloud_product.sku_stock WHERE sku_id="+state["skuId"])
    def owner_order(): return read("/mall4cloud_order/p/myOrder/order_detail?orderId="+state["orderId"])
    def coupon_state():
        row = next((v for v in read("/mall4cloud_user/a/coupons/page?pageNum=1&pageSize=100")["list"]
                    if str(v["couponInstanceId"]) == state["couponInstanceId"]), None)
        return row
    def sign_refund(refund, label):
        op = state["intents"].setdefault("refund_event_"+label, {"key": "rfEvent_"+state["runId"]+"_"+label,
            "body": {"eventId": "rfEvent_"+state["runId"]+"_"+label, "refundId": refund["refundId"],
                     "providerRefundId": refund["refundId"], "status": "SUCCEEDED", "amountFee": refund["amountFee"],
                     "currency": "CNY", "occurredAt": demo.utc_now()}})
        save()
        raw = json.dumps(op["body"], separators=(",", ":")).encode()
        timestamp, nonce = str(int(time.time())), uuid.uuid4().hex
        canonical = "POST\n/mall4cloud_payment/inside/events/refund\n"+timestamp+"\n"+nonce+"\n"+hashlib.sha256(raw).hexdigest()
        secret = config.get("MORROW_INSIDE_EVENTS_SECRET", "")
        if len(secret) < 32: raise RuntimeError("local TEST callback signing is unavailable; retain refund intent")
        headers = {"Content-Type": "application/json", "Idempotency-Key": op["key"], "X-Inside-Timestamp": timestamp,
                   "X-Inside-Nonce": nonce, "X-Inside-Signature": hmac.new(secret.encode(),canonical.encode(),hashlib.sha256).hexdigest()}
        request = Request("http://127.0.0.1:9113/inside/events/refund", data=raw, headers=headers, method="POST")
        try: response = urlopen(request,timeout=40)
        except HTTPError as error: response = error
        with response: status, envelope = response.status, json.load(response)
        check("trusted-test-refund-event-"+label, status==200 and envelope.get("code")=="00000")
    def audit_snapshot():
        user, group = state["consumerId"], demo.sql_text(state["groupId"])
        return sql.query("SELECT "
            f"(SELECT COUNT(*) FROM mall4cloud_user.morrow_points_refund_operation WHERE user_id={user} AND payment_group_id={group}),"
            f"(SELECT COUNT(*) FROM mall4cloud_multishop.morrow_marketing_coupon_refund_operation WHERE user_id={user} AND payment_group_id={group}),"
            f"(SELECT COUNT(*) FROM mall4cloud_order.order_marketing_refund_outbox WHERE user_id={user} AND payment_group_id={group}),"
            f"(SELECT COUNT(*) FROM mall4cloud_order.order_aftersale_platform_arbitration WHERE aftersale_id={state['arbitrationAftersaleId']}),"
            f"(SELECT ledger_balance FROM mall4cloud_user.morrow_points_account WHERE user_id={user})")
    try:
        validate_existing = state.get("identitiesReady")
        if not validate_existing:
            sql.query(identity_sql(demo,context,state));state["identitiesReady"]=True;save()
        for label, actor in state["actors"].items():
            if len(actor["principal"]) > 16:
                repair=state.setdefault("principalRepairs",{}).setdefault(label,
                    {"old":actor["principal"],"new":fixture_principal(state["runId"],label)})
                save()  # Save the old/new identity intention before the first guarded alias write.
                sql.query(principal_repair_sql(demo,actor,repair,label,code_version=state.get("staffCodeVersion", 1)))
                actor["principal"]=repair["new"];repair["completed"]=True;save()
        if validate_existing:
            # Complete any interrupted alias repair before comparing the persisted principal.
            sql.query(identity_sql(demo, context, state))
        for name, source in (("merchant","merchantManager"),("platform","platformAuditor"),("restricted","platformAuditor")):
            credential = demo.resolve_actor_password(context["actors"][source])
            data = client.success("POST","/mall4cloud_auth/ua/login",body={"principal":state["actors"][name]["principal"],
                "credentials":credential,"sysType":1 if name=="merchant" else 2},write=True)
            tokens[name] = data["accessToken"]
        tokens["buyer"] = demo.login(client,context,"consumerOwner")
        other_principal = config.get("MORROW_DEMO_PHONE")
        if other_principal == context["actors"]["consumerOwner"]["principal"]:
            other_principal = config.get("MORROW_TEST_PHONE")
            other_key = "MORROW_TEST_PASSWORD"
        else: other_key = "MORROW_DEMO_PASSWORD"
        check("foreign-consumer-is-distinct",bool(other_principal) and other_principal!=context["actors"]["consumerOwner"]["principal"])
        tokens["other"] = client.success("POST","/mall4cloud_auth/ua/login",body={"principal":other_principal,
            "credentials":config[other_key],"sysType":0},write=True)["accessToken"]
        state.setdefault("consumerId",str(context["actors"]["consumerOwner"]["userId"]))
        state.setdefault("skuId",str(config["MORROW_DEMO_SKU_ID"]));state.setdefault("spuId",str(config["MORROW_DEMO_SPU_ID"]));save()
        check("dedicated-seed-product",state["shopId"]==str(config["MORROW_DEMO_SHOP_ID"]) and state["skuId"]=="9910000000012")
        if "beforeBalance" not in state:
            before=account();state.update(beforeBalance=before["ledgerBalance"],signedBefore=before["signedToday"],stockBefore=inventory(),
                signDate=dt.datetime.now(dt.timezone(dt.timedelta(hours=8))).date().isoformat());save()
        write("sign_in","/mall4cloud_user/a/points/sign-in",{})
        if "signDelta" not in state:
            state["signDelta"]=0 if state["signedBefore"] else int(sql.query(f"SELECT reward_points FROM mall4cloud_user.morrow_points_sign_in WHERE user_id={state['consumerId']} AND beijing_date={demo.sql_text(state['signDate'])}"));save()
        if "adjust" not in state["intents"]:
            version=int(sql.query("SELECT version FROM mall4cloud_user.morrow_points_account WHERE user_id="+state["consumerId"]))
            state["adjustExpiry"]=(dt.datetime.now(dt.timezone.utc)+dt.timedelta(days=2)).isoformat();save()
            intent(state,"adjust","POST","/mall4cloud_user/p/points/adjustments",{"userId":state["consumerId"],"delta":800,
                "reason":"本轮独立退款补偿验收积分，保留审计 "+state["runId"],"expiresAt":state["adjustExpiry"],"version":version});save()
        write("adjust","/mall4cloud_user/p/points/adjustments",{},"platform")
        coupon_path="/mall4cloud_platform/p/coupons"
        if not state.get("couponId"):
            if "create_coupon" not in state["intents"]:
                now=dt.datetime.now(dt.timezone.utc)
                body={"name":state["runId"],"scope":"PLATFORM","thresholdFee":0,"discountFee":200,"totalQuantity":1,"perUserLimit":1,
                      "startsAt":(now-dt.timedelta(minutes=5)).isoformat(),"expiresAt":(now+dt.timedelta(days=2)).isoformat(),"eligibleSpuIds":[state["spuId"]]}
                intent(state,"create_coupon","POST",coupon_path,body);save()
            operation=state["intents"]["create_coupon"]
            existing=sql.query("SELECT coupon_id FROM mall4cloud_multishop.morrow_marketing_coupon WHERE name="+demo.sql_text(state["runId"])+" AND created_by="+state["actors"]["platform"]["userId"])
            if existing:
                if "\n" in existing: raise RuntimeError("coupon creation has duplicate fixture names; preserve journal")
                state["couponId"]=existing
            elif operation.get("attempted"):
                raise RuntimeError("coupon create outcome unresolved; query original name/actor instead of blindly creating again")
            else:
                operation["attempted"]=True;save()
                coupon=write("create_coupon",coupon_path,{},"platform");state["couponId"]=str(coupon["couponId"])
            save()
        coupon=read(coupon_path+"?couponId="+state["couponId"],"platform")
        write("publish_coupon",coupon_path+"/"+state["couponId"]+"/publish",{"version":coupon["version"]},"platform")
        claim=write("claim_coupon","/mall4cloud_user/a/coupons/"+state["couponId"]+"/claim",{})
        state["couponInstanceId"]=str(claim["couponInstanceId"]);save()
        if not state.get("orderId"):
            if not state.get("quoteId"):
                address_id=ensure_fixture_address(client,tokens["buyer"],state,save)
                check("fixture-address-confirmed-existing-defaults-preserved",bool(address_id))
                quote_data=write("quote","/mall4cloud_order/a/checkout/buy-now/quote",{"skuId":state["skuId"],"count":2,
                    "addressId":address_id,"platformCouponId":state["couponInstanceId"],"points":200})
                check("mixed-quote-has-real-discounts",quote_data["pointsFee"]==200 and quote_data["discountFee"]==200 and quote_data["payableFee"]>0)
                state["quoteId"]=quote_data["quoteId"];save()
            trade=write("submit","/mall4cloud_order/a/checkout/submit",{"quoteId":state["quoteId"]})
            check("one-own-shop-order",len(trade["orders"])==1 and str(trade["orders"][0]["shopId"])==state["shopId"])
            state.update(orderId=str(trade["orders"][0]["orderId"]),groupId=str(trade["paymentGroupId"]));save()
        group_path="/mall4cloud_payment/a/payment/groups/"+state["groupId"]
        group=read(group_path)
        if group["status"]!="SUCCEEDED":
            check("explicit-test-channel-only",any(row["enabled"] and row["code"]=="ALIPAY" and row["mode"]=="TEST" for row in group["channels"]))
            write("pay",group_path+"/attempts",{"channel":"ALIPAY"})
            group=poll("authoritative-test-payment",lambda:read(group_path),lambda v:v["status"]=="SUCCEEDED")
        check("paid-attempt-is-test",sql.query("SELECT mode FROM mall4cloud_payment.checkout_payment_attempt WHERE payment_group_id="+demo.sql_text(state["groupId"])+" AND user_id="+state["consumerId"]+" AND status='SUCCEEDED'")=="TEST")
        poll("paid-marketing-ready",lambda:sql.query("SELECT status FROM mall4cloud_order.order_marketing_paid_state WHERE payment_group_id="+demo.sql_text(state["groupId"])+" AND user_id="+state["consumerId"]),lambda v:v=="READY")
        current=poll("paid-order-ready",owner_order,lambda v:v["status"] in (2,3,5))
        if current["status"]==2:
            if "carrierBefore" not in state:
                state["carrierBefore"]=sql.query("SELECT COALESCE(MAX(enabled),-1) FROM mall4cloud_order.logistics_carrier WHERE carrier_code='MORROW_LOCAL_TEST'");save()
            sql.query("INSERT INTO mall4cloud_order.logistics_carrier(carrier_code,name,tracking_pattern,enabled,mode) VALUES('MORROW_LOCAL_TEST','Morrow local test carrier','^MORROWTEST[0-9]{12}$',1,'TEST') ON DUPLICATE KEY UPDATE enabled=IF(mode='TEST',1,enabled)")
            check("test-carrier-is-explicit",sql.query("SELECT mode FROM mall4cloud_order.logistics_carrier WHERE carrier_code='MORROW_LOCAL_TEST'")=="TEST")
            merchant_order=read("/mall4cloud_order/m/order/order_info/"+state["orderId"],"merchant")
            write("ship","/mall4cloud_order/m/order/delivery",{"orderId":state["orderId"],"carrierCode":"MORROW_LOCAL_TEST",
                "trackingNumber":"MORROWTEST"+state["orderId"].zfill(12)[-12:],"version":merchant_order["version"]},"merchant")
        current=owner_order();item=current["orderItems"][0]
        check("two-exact-cash-units",item["count"]==2 and item["paidGoodsFee"]>0 and item["paidGoodsFee"]%2==0)
        state.setdefault("itemId",str(item["orderItemId"]));state.setdefault("unitCash",item["paidGoodsFee"]//2)
        state.setdefault("paidGoods",item["paidGoodsFee"]);save()
        if "originalPointLots" not in state:
            state["originalPointLots"]=sql.query("SELECT rb.batch_id,rb.points,b.expires_at FROM mall4cloud_user.morrow_points_reservation_batch rb JOIN mall4cloud_user.morrow_points_reservation r ON r.reservation_id=rb.reservation_id JOIN mall4cloud_user.morrow_points_batch b ON b.batch_id=rb.batch_id WHERE r.payment_group_id="+demo.sql_text(state["groupId"])+" AND r.user_id="+state["consumerId"]+" ORDER BY rb.batch_id,rb.order_item_id");save()
        for index,label in enumerate(("merchant","arbitration"),1):
            application=write("apply_"+label,"/mall4cloud_order/a/aftersales",{"orderId":state["orderId"],"items":[{"orderItemId":state["itemId"],"quantity":1,"refundGoodsFee":state["unitCash"]}],
                "type":"REFUND_ONLY","reasonCode":"OTHER","description":"独立营销退款/仲裁验收 "+state["runId"],"refundFreightFee":0,"evidenceFileIds":[],"version":owner_order()["version"]})
            aid=str(application["aftersaleId"]);state[label+"AftersaleId"]=aid;save()
            own_path="/mall4cloud_order/a/aftersales/"+aid
            denied("foreign-consumer-aftersale-"+label,own_path,"other",404)
            if label=="merchant":
                write("approve_merchant","/mall4cloud_order/m/aftersales/"+aid+"/review",{"decision":"APPROVE","reason":"合成TEST部分退款验收","version":application["version"]},"merchant")
            else:
                if "arbitrate" not in state["intents"]:
                    # Only this saved synthetic application is aged; scheduler must produce the real transition/audit event.
                    sql.query("UPDATE mall4cloud_order.order_aftersale SET review_deadline=DATE_SUB(UTC_TIMESTAMP(3),INTERVAL 1 MINUTE) WHERE aftersale_id="+aid+" AND order_id="+state["orderId"]+" AND user_id="+state["consumerId"]+" AND status='PENDING_REVIEW'")
                    pending=poll("real-deadline-scheduler-transfer",lambda:read(own_path),lambda v:v["status"]=="PLATFORM_PENDING",timeout=90)
                    platform_path="/mall4cloud_order/p/aftersales/"+aid
                    denied("restricted-platform-cannot-read-arbitration",platform_path,"restricted")
                    denied("consumer-cannot-read-arbitration",platform_path,"buyer")
                    denied("merchant-cannot-read-arbitration",platform_path,"merchant")
                    page=read("/mall4cloud_order/p/aftersales/page?pageNum=1&pageSize=100&status=PLATFORM_PENDING&keyword="+quote(aid),"platform")
                    check("platform-queue-contains-own-case",any(str(row["aftersaleId"])==aid for row in page["list"]))
                    details=read(platform_path,"platform");check("platform-detail-shares-original-case",str(details["aftersaleId"])==aid)
                    intent(state,"arbitrate","POST",platform_path+"/arbitrate",{"decision":"APPROVE_REFUND","reason":"合成平台裁定，沿用原退款授权",
                        "refundGoodsFee":state["unitCash"],"refundFreightFee":0,"version":pending["version"]});save()
                op=state["intents"]["arbitrate"]
                denied("restricted-platform-cannot-arbitrate",op["path"],"restricted",method="POST",body=op["body"])
                write("arbitrate",op["path"],{},"platform")
            with_refund=poll("original-refund-created-"+label,lambda:read(own_path),lambda v:bool(v.get("refundId")))
            refund_path="/mall4cloud_payment/a/refunds/"+str(with_refund["refundId"])
            refund=read(refund_path)
            check("refund-cash-amount-"+label,refund["amountFee"]==state["unitCash"])
            denied("foreign-consumer-refund-"+label,refund_path,"other",404)
            if refund["status"]!="SUCCEEDED": sign_refund(refund,label)
            poll("cash-refund-completed-"+label,lambda:read(own_path),lambda v:v["status"]=="COMPLETED")
            poll("rights-outbox-sent-"+label,lambda:sql.query("SELECT status FROM mall4cloud_order.order_marketing_refund_outbox WHERE refund_id="+demo.sql_text(str(refund["refundId"]))+" AND user_id="+state["consumerId"]),lambda v:v=="SENT")
            refunded=read(refund_path)
            check("public-refund-rights-confirmed-"+label,refunded.get("marketingCompensationStatus")=="COMPLETED" and refunded["refundedPoints"]==100)
            if index==2 or not state.get("arbitrationAftersaleId"):
                poll("coupon-lifecycle-"+label,coupon_state,lambda v:v and v["instanceStatus"]==("USED" if index==1 else "AVAILABLE"))
            if index==1 and not state.get("arbitrationAftersaleId"):
                expected=state["beforeBalance"]+state["signDelta"]+800-200+state["paidGoods"]//100+100-(state["paidGoods"]//100-state["unitCash"]//100)
                check("partial-refund-account-exact",account()["ledgerBalance"]==expected)
        check("full-refund-account-restored",account()["ledgerBalance"]==state["beforeBalance"]+state["signDelta"]+800)
        original=sql.query("SELECT rb.batch_id,rb.points,b.expires_at FROM mall4cloud_user.morrow_points_reservation_batch rb JOIN mall4cloud_user.morrow_points_reservation r ON r.reservation_id=rb.reservation_id JOIN mall4cloud_user.morrow_points_batch b ON b.batch_id=rb.batch_id WHERE r.payment_group_id="+demo.sql_text(state["groupId"])+" AND r.user_id="+state["consumerId"]+" ORDER BY rb.batch_id,rb.order_item_id")
        check("original-points-batches-and-expiry-preserved",original==state["originalPointLots"])
        before=audit_snapshot()
        write("approve_merchant","/mall4cloud_order/m/aftersales/"+state["merchantAftersaleId"]+"/review",{},"merchant",replay=True)
        write("arbitrate",state["intents"]["arbitrate"]["path"],{},"platform",replay=True)
        check("original-key-replay-no-new-accounting",audit_snapshot()==before)
        check("one-platform-arbitration-audit",sql.query("SELECT COUNT(*) FROM mall4cloud_order.order_aftersale_platform_arbitration WHERE aftersale_id="+state["arbitrationAftersaleId"])=="1")
        if not state.get("stockRestored"):
            if "restore_stock" not in state["intents"]:
                check("only-two-synthetic-units-consumed",int(inventory().split("\t")[0])==int(state["stockBefore"].split("\t")[0])-2)
                rows=read("/mall4cloud_product/m/inventory/page?pageNum=1&pageSize=100&spuId="+state["spuId"],"merchant")["list"]
                row=next(v for v in rows if str(v["skuId"])==state["skuId"])
                intent(state,"restore_stock","POST","/mall4cloud_product/m/inventory/adjustments",{"skuId":state["skuId"],"delta":2,"kind":"REPLENISH","reason":"补回本轮已发货退款但未实际寄回的两件合成验收库存 "+state["runId"],"version":row["version"]});save()
            write("restore_stock","/mall4cloud_product/m/inventory/adjustments",{},"merchant")
            check("original-inventory-restored",inventory()==state["stockBefore"]);state["stockRestored"]=True;save()
        report["result"]="PASS"
    except Exception as error:
        report["result"]="FAILED"
        report["failure"]=str(error) if isinstance(error,(RuntimeError,demo.DemoError)) else type(error).__name__
    finally:
        if "carrierBefore" in state:
            try:
                enabled="0" if state["carrierBefore"]=="-1" else state["carrierBefore"]
                if enabled not in {"0","1"}: raise RuntimeError("invalid saved carrier state")
                sql.query("UPDATE mall4cloud_order.logistics_carrier SET enabled="+enabled+" WHERE carrier_code='MORROW_LOCAL_TEST' AND mode='TEST'")
                report["testCarrierConfigurationRestored"]=True
            except Exception: report["result"]="FAILED";report["testCarrierConfigurationRestored"]=False
        demo.logout(client,tokens)
        state["completed"]=report["result"]=="PASS";save()
        report["checks"]=[{"name":name,"passed":value} for name,value in state["checks"].items()]
        report["checksPassed"]=sum(v["passed"] for v in report["checks"])
        report["finishedAtUtc"]=demo.utc_now()
        report["state"]=str(STATE.relative_to(ROOT));demo.save_json(REPORT,report)
    return {"result":report["result"],"checksPassed":report["checksPassed"],"failure":report.get("failure"),"state":str(STATE.relative_to(ROOT))}


def main(argv=None):
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--run-fixtures",action="store_true")
    parser.add_argument("--resume",action="store_true")
    args=parser.parse_args(argv)
    if not args.run_fixtures:
        print(json.dumps({"result":"NOT_RUN","reason":"explicit --run-fixtures required; no service/SQL writes performed"}))
        return 0
    try: result=execute(args.resume)
    except Exception as error:
        result={"result":"FAILED","failure":str(error) if isinstance(error,RuntimeError) else type(error).__name__}
    print(json.dumps(result,ensure_ascii=False))
    return 0 if result["result"]=="PASS" else 1


if __name__=="__main__": raise SystemExit(main())
