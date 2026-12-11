#!/usr/bin/env python3
"""Explicit local synthetic freight policy preparation; never place an order.

The retained policy is a local demo choice (800 fen), not a real merchant policy.
An isolated, non-admin identity receives only the existing freight read/write
permissions. Policy writes use the real API and an immutable durable intent.
An uncertain PUT is recovered only by reading its exact actor/version witness.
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
from urllib.parse import urlsplit
import uuid

ROOT = Path(__file__).resolve().parents[3]
RUNTIME = ROOT / "infra/local/.runtime"
STATE = RUNTIME / "current-checkout-freight-state.json"
REPORT = RUNTIME / "current-checkout-freight-http.json"
SHOP = "9910000000001"
SKU = "9910000000012"
PATH = "/mall4cloud_multishop/m/freight-rule"
POLICY = {"defaultFee": 800, "freeThresholdFee": None, "regions": [], "version": 0}


def helpers():
    path = ROOT / "infra/local/scripts/prepare-management-aftersale-demo.py"
    spec = importlib.util.spec_from_file_location("current_freight_helpers", path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def numeric(value):
    if not re.fullmatch(r"[1-9][0-9]{0,18}", str(value)) or int(value) > 9223372036854775807:
        raise RuntimeError("invalid retained identity")
    return str(value)


def identity_sql(demo, context, state):
    """Insert-only fixture; guard tenant, source, ownership and exact grant set."""
    marker = state["runId"]
    actor = state["actor"]
    source = context["actors"]["merchantManager"]
    if not re.fullmatch(r"cf_[0-9a-f]{9}", marker) or actor["principal"] != marker:
        raise RuntimeError("retained fixture marker changed")
    if str(state["shopId"]) != SHOP or str(context["shops"]["primaryShopId"]) != SHOP:
        raise RuntimeError("only the dedicated synthetic shop is authorized")
    uid, user, role = [numeric(actor[key]) for key in ("uid", "userId", "roleId")]
    source_uid, source_user = [numeric(source[key]) for key in ("uid", "userId")]
    q = demo.sql_text
    name, tag, source_name = q(actor["principal"]), q("CF-" + marker), q(source["principal"])
    exact = "p.biz_type=1 AND ((p.permission='freight:read' AND p.method=1) OR (p.permission='freight:write' AND p.method=3)) AND p.uri='/mall4cloud_multishop/m/freight-rule'"
    commands = ["SET NAMES utf8mb4 COLLATE utf8mb4_general_ci", "USE mall4cloud_rbac",
        "SET @cf_lock=GET_LOCK('morrow.current-checkout-freight',0)",
        "CREATE TEMPORARY TABLE cf_guard(id INT PRIMARY KEY)", "INSERT INTO cf_guard VALUES(1)",
        "INSERT INTO cf_guard SELECT 1 WHERE COALESCE(@cf_lock,0)<>1", "START TRANSACTION",
        f"SET @cf_existing=(SELECT COUNT(*) FROM mall4cloud_auth.auth_account WHERE uid={uid})",
        "INSERT INTO cf_guard SELECT 1 WHERE @cf_existing NOT IN(0,1)",
        f"INSERT INTO cf_guard SELECT 1 WHERE (SELECT COUNT(*) FROM mall4cloud_auth.auth_account a JOIN mall4cloud_multishop.shop_user s ON s.shop_user_id=a.user_id WHERE a.uid={source_uid} AND a.user_id={source_user} AND a.username={source_name} AND a.sys_type=1 AND a.status=1 AND a.tenant_id={SHOP} AND s.shop_id={SHOP})<>1",
        f"INSERT INTO cf_guard SELECT 1 WHERE (SELECT COUNT(*) FROM mall4cloud_rbac.menu_permission p WHERE {exact})<>2 OR (SELECT COUNT(DISTINCT p.permission) FROM mall4cloud_rbac.menu_permission p WHERE {exact})<>2",
        f"INSERT INTO cf_guard SELECT 1 WHERE @cf_existing=0 AND (EXISTS(SELECT 1 FROM mall4cloud_auth.auth_account WHERE username={name} OR user_id={user}) OR EXISTS(SELECT 1 FROM mall4cloud_multishop.shop_user WHERE shop_user_id={user} OR code={tag}) OR EXISTS(SELECT 1 FROM mall4cloud_rbac.role WHERE role_id={role} OR role_name={name}) OR EXISTS(SELECT 1 FROM mall4cloud_rbac.user_role WHERE user_id={user} OR role_id={role}) OR EXISTS(SELECT 1 FROM mall4cloud_rbac.role_menu WHERE role_id={role}))",
        f"INSERT INTO cf_guard SELECT 1 WHERE @cf_existing=1 AND (SELECT COUNT(*) FROM mall4cloud_auth.auth_account a JOIN mall4cloud_multishop.shop_user s ON s.shop_user_id=a.user_id WHERE a.uid={uid} AND a.user_id={user} AND a.username={name} AND a.sys_type=1 AND a.status=1 AND a.is_admin=0 AND a.tenant_id={SHOP} AND s.shop_id={SHOP} AND s.code={tag} AND s.nick_name={name} AND s.has_account=1)<>1",
        f"INSERT INTO cf_guard SELECT 1 WHERE @cf_existing=1 AND (SELECT COUNT(*) FROM mall4cloud_rbac.role WHERE role_id={role} AND role_name={name} AND remark={tag} AND create_user_id={user} AND biz_type=1 AND tenant_id={SHOP})<>1",
        f"INSERT INTO cf_guard SELECT 1 WHERE @cf_existing=1 AND ((SELECT COUNT(*) FROM mall4cloud_rbac.user_role WHERE user_id={user})<>1 OR (SELECT COUNT(*) FROM mall4cloud_rbac.user_role WHERE role_id={role})<>1 OR (SELECT COUNT(*) FROM mall4cloud_rbac.user_role WHERE user_id={user} AND role_id={role})<>1)",
        f"INSERT INTO cf_guard SELECT 1 WHERE @cf_existing=1 AND ((SELECT COUNT(*) FROM mall4cloud_rbac.role_menu WHERE role_id={role})<>2 OR (SELECT COUNT(*) FROM mall4cloud_rbac.role_menu r JOIN mall4cloud_rbac.menu_permission p ON p.menu_permission_id=r.menu_permission_id AND p.menu_id=r.menu_id WHERE r.role_id={role} AND {exact})<>2)",
        f"INSERT INTO mall4cloud_multishop.shop_user(shop_user_id,shop_id,nick_name,code,has_account) SELECT {user},{SHOP},{name},{tag},1 WHERE @cf_existing=0",
        f"INSERT INTO mall4cloud_auth.auth_account(uid,username,password,create_ip,status,sys_type,user_id,tenant_id,is_admin) SELECT {uid},{name},password,'127.0.0.1',1,1,{user},{SHOP},0 FROM mall4cloud_auth.auth_account WHERE uid={source_uid} AND @cf_existing=0",
        f"INSERT INTO mall4cloud_rbac.role(role_id,role_name,remark,create_user_id,biz_type,tenant_id) SELECT {role},{name},{tag},{user},1,{SHOP} WHERE @cf_existing=0",
        f"INSERT INTO mall4cloud_rbac.user_role(user_id,role_id) SELECT {user},{role} WHERE @cf_existing=0",
        f"INSERT INTO mall4cloud_rbac.role_menu(role_id,menu_id,menu_permission_id) SELECT {role},p.menu_id,p.menu_permission_id FROM mall4cloud_rbac.menu_permission p WHERE {exact} AND @cf_existing=0",
        "COMMIT", "DO RELEASE_LOCK('morrow.current-checkout-freight')", "SELECT 'FREIGHT_IDENTITY_READY'"]
    if state.get("identityReady"):
        commands.insert(9, "INSERT INTO cf_guard SELECT 1 WHERE @cf_existing<>1")
    return ";\n".join(commands) + ";\n"


def freight_row(sql):
    value = sql.query("SELECT JSON_OBJECT('shopId',CAST(shop_id AS CHAR),'defaultFee',default_fee,"
        "'freeThresholdFee',free_threshold_fee,'regions',CAST(regions_json AS JSON),'version',version,"
        "'updatedBy',CAST(updated_by AS CHAR)) FROM mall4cloud_multishop.morrow_shop_freight_rule WHERE shop_id=" + SHOP + ";")
    return json.loads(value) if value.strip() else None


def stock(sql):
    value = sql.query("SELECT actual_stock,stock,lock_stock FROM mall4cloud_product.sku_stock WHERE sku_id=" + SKU + ";")
    values = value.strip().split("\t")
    if len(values) != 3:
        raise RuntimeError("dedicated stock row is missing or ambiguous")
    actual, available, reserved = map(int, values)
    if min(actual, available, reserved) < 0 or actual != available + reserved:
        raise RuntimeError("stock conservation failed")
    return {"actual": actual, "available": available, "reserved": reserved}


def matches_policy(view, witness, actor_id):
    expected = {"configured": True, **POLICY, "version": 1}
    return (isinstance(view, dict) and all(view.get(key) == value for key, value in expected.items())
        and isinstance(witness, dict) and witness == {"shopId": SHOP, "defaultFee": 800,
            "freeThresholdFee": None, "regions": [], "version": 1, "updatedBy": str(actor_id)})


def apply_policy(state, client, token, sql, save):
    intended = {"actorId": state["actor"]["userId"], "method": "PUT", "path": PATH,
        "body": copy.deepcopy(POLICY), "key": "freightDemo_" + hashlib.sha256(state["runId"].encode()).hexdigest()[:48]}
    op = state.setdefault("intent", intended)
    if any(op.get(key) != value for key, value in intended.items()):
        raise RuntimeError("original actor/body/version/key changed")
    view = client.success("GET", PATH, token=token)
    witness = freight_row(sql)
    if op.get("attempted"):
        if not matches_policy(view, witness, op["actorId"]):
            raise RuntimeError("original policy write is unresolved; no automatic PUT replay")
        op.update(completed=True, result=view, recoveredByRead=True)
        save()
        return view
    if witness is not None or view != {"configured": False, "defaultFee": 0, "freeThresholdFee": None, "regions": [], "version": 0}:
        raise RuntimeError("shop policy changed since the recorded absence; do not overwrite it")
    state["beforeApi"] = view
    op["attempted"] = True
    op["attemptCount"] = 1
    save()
    result = client.success(op["method"], op["path"], token=token, body=copy.deepcopy(op["body"]), key=op["key"], write=True)
    observed = client.success("GET", PATH, token=token)
    witness = freight_row(sql)
    if not matches_policy(result, witness, op["actorId"]) or not matches_policy(observed, witness, op["actorId"]):
        raise RuntimeError("policy result does not match the immutable API/SQL actor witness")
    op.update(completed=True, result=observed)
    state["afterSql"] = witness
    save()
    return observed


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apply", action="store_true")
    parser.add_argument("--resume", action="store_true")
    args = parser.parse_args(argv)
    if not args.apply:
        parser.error("--apply is required; no context, credentials or services have been read")
    demo = helpers()
    context, reason = demo.load_context()
    if context is None:
        raise RuntimeError(reason)
    gateway = urlsplit(context["gateway"])
    if gateway.scheme != "http" or gateway.hostname != "127.0.0.1" or gateway.port != 8000 or gateway.path not in {"", "/"}:
        raise RuntimeError("only the local dedicated gateway is authorized")
    if str(context["shops"]["primaryShopId"]) != SHOP or context["datasetId"] != "management-demo-01":
        raise RuntimeError("unexpected synthetic dataset")
    sql = demo.FixtureSql()
    state = demo.read_json(STATE)
    if state is not None and not args.resume:
        raise RuntimeError("existing journal requires --apply --resume; never replace its actor or body")
    if state is None and args.resume:
        raise RuntimeError("resume requires the original journal")
    if state is None:
        before = freight_row(sql)
        if before is not None:
            raise RuntimeError("the dedicated shop already has a policy; it will not be overwritten")
        marker = "cf_" + uuid.uuid4().hex[:9]
        base = 8_500_000_000_000_000 + uuid.uuid4().int % 1_000_000_000
        state = {"schemaVersion": 1, "runId": marker, "datasetId": context["datasetId"], "shopId": SHOP,
            "localSyntheticPolicy": True, "policyNote": "本机合成演示规则：统一800分，无免邮门槛和区域覆盖；并非真实商家政策。允许保留规则和审计链。",
            "sourceActorUid": context["actors"]["merchantManager"]["uid"], "createdAt": demo.utc_now(),
            "actor": {"uid": str(base), "userId": str(base + 1), "roleId": str(base + 2), "principal": marker},
            "beforeSql": before, "originalFreightRowCount": 0, "stockBefore": stock(sql),
            "originalCheckoutState": "infra/local/.runtime/current-checkout-state.json", "status": "PREPARED"}
        demo.save_json(STATE, state)
    if (state.get("localSyntheticPolicy") is not True or state.get("originalFreightRowCount") != 0
            or state.get("beforeSql") is not None or state.get("sourceActorUid") != context["actors"]["merchantManager"]["uid"]):
        raise RuntimeError("original absence/source evidence changed")
    save = lambda: demo.save_json(STATE, state)
    client = demo.ApiClient(context["gateway"])
    tokens = {}
    try:
        result = sql.query(identity_sql(demo, context, state))
        if result.splitlines()[-1:] != ["FREIGHT_IDENTITY_READY"]:
            raise RuntimeError("isolated identity bootstrap outcome is unknown; retain original IDs")
        state["identityReady"] = True
        save()
        password = demo.resolve_actor_password(context["actors"]["merchantManager"])
        login = client.success("POST", "/mall4cloud_auth/ua/login", body={"principal": state["actor"]["principal"], "credentials": password, "sysType": 1}, write=True)
        del password
        if not isinstance(login, dict) or not isinstance(login.get("accessToken"), str) or not login["accessToken"]:
            raise RuntimeError("isolated non-admin merchant login failed")
        tokens["freight"] = login["accessToken"]
        apply_policy(state, client, tokens["freight"], sql, save)
        state["stockAfter"] = stock(sql)
        if state["stockAfter"] != state["stockBefore"]:
            raise RuntimeError("stock changed during preparation; inspect concurrent activity")
        state.update(status="COMPLETE", completedAt=demo.utc_now(), noQuoteReplayed=True, noOrdersCreated=True)
        save()
        demo.save_json(REPORT, {"status": "PASS", "localSyntheticPolicy": True, "shopId": SHOP,
            "policy": POLICY, "actorId": state["actor"]["userId"], "isAdmin": False,
            "exactGrants": ["freight:read", "freight:write"], "beforeSql": state["beforeSql"],
            "afterSql": freight_row(sql), "stockBefore": state["stockBefore"], "stockAfter": state["stockAfter"],
            "noQuoteReplayed": True, "noOrdersCreated": True, "retainedForLocalDemo": True,
            "note": state["policyNote"], "completedAt": state["completedAt"]})
        print("PASS: retained local synthetic freight policy 800 fen; exact non-admin grants; no checkout replay")
    except Exception:
        state["status"] = "STOPPED_RETAIN_ORIGINAL_INTENT"
        save()
        raise
    finally:
        demo.logout(client, tokens)
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except Exception as exc:
        # Exceptions never print request bodies, SQL, credentials or tokens.
        print(type(exc).__name__ + ": " + str(exc), file=sys.stderr)
        sys.exit(1)
