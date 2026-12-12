#!/usr/bin/env python3
"""Explicit synthetic CRUD/CAS/authorization audit on the local gateway.

Creates isolated non-admin identities with exact grants, never extends seed roles.
Request bodies and versions are journaled before writes; uncertain results stop.
Only this run's unreferenced catalog/menu fixtures may be removed via their APIs.
"""
from __future__ import annotations

import argparse
import copy
import hashlib
import json
import importlib.util
from pathlib import Path
import sys
import re
from urllib.parse import urlencode, urlsplit
import uuid

ROOT = Path(__file__).resolve().parents[3]
RUNTIME = ROOT / "infra/local/.runtime"
STATE = RUNTIME / "catalog-menu-settings-state.json"
REPORT = RUNTIME / "catalog-menu-settings-http.json"
PLATFORM_GRANTS = ("product:category:read", "product:category:save", "product:category:update", "product:category:delete",
    "product:attr:read", "product:attr:save", "product:attr:update", "product:attr:delete",
    "product:brand:read", "product:brand:save", "product:brand:update", "product:brand:delete",
    "p-menu:read", "p-menu:write", "p-menu:delete", "config:read", "config:write")
MERCHANT_GRANTS = ("product:category:read", "product:category:save", "product:category:update", "product:category:delete")


def load(name, path):
    spec = importlib.util.spec_from_file_location(name, path)
    module = importlib.util.module_from_spec(spec)
    sys.modules[name] = module
    spec.loader.exec_module(module)
    return module


def identity_sql(demo, context, state):
    if not re.fullmatch(r"cm_[0-9a-f]{9}", str(state.get("runId", ""))):
        raise RuntimeError("invalid synthetic run marker")
    q = demo.sql_text
    shop = state["shopId"]
    actors = state["actors"]
    if set(actors) != {"merchant", "platform", "restricted"}:
        raise RuntimeError("invalid synthetic actor set")
    ids = [shop] + [actor[key] for actor in actors.values() for key in ("uid", "userId", "roleId")]
    ids += [context["actors"][key]["uid"] for key in ("merchantManager", "platformAuditor")]
    if any(not re.fullmatch(r"[1-9][0-9]{0,18}", str(value)) or int(value) > 9223372036854775807 for value in ids):
        raise RuntimeError("invalid synthetic identity ID")
    if any(len({str(actor[key]) for actor in actors.values()}) != 3 for key in ("uid", "userId", "roleId")):
        raise RuntimeError("duplicate synthetic identity ID")
    if any(actor.get("principal") != state["runId"] + "_" + label[0] for label, actor in actors.items()):
        raise RuntimeError("synthetic identity marker changed")
    if state.get("staffCodeVersion", 1) not in (1, 2):
        raise RuntimeError("unknown staff code version")
    marker = q("CM-" + state["runId"])
    uids = ",".join(row["uid"] for row in actors.values())
    commands = ["SET NAMES utf8mb4 COLLATE utf8mb4_general_ci", "USE mall4cloud_rbac",
        "SET @cm_lock=GET_LOCK('morrow.catalog-menu-settings-fixture',0)",
        "CREATE TEMPORARY TABLE cm_guard(id INT PRIMARY KEY)", "INSERT INTO cm_guard VALUES(1)",
        "INSERT INTO cm_guard SELECT 1 WHERE COALESCE(@cm_lock,0)<>1", "START TRANSACTION",
        f"SET @cm_existing=(SELECT COUNT(*) FROM mall4cloud_auth.auth_account WHERE uid IN({uids}))",
        "INSERT INTO cm_guard SELECT 1 WHERE @cm_existing NOT IN(0,3)"]
    if state.get("identitiesReady"):
        commands.append("INSERT INTO cm_guard SELECT 1 WHERE @cm_existing<>3")
    for label, actor in actors.items():
        kind = 1 if label == "merchant" else 2
        tenant = shop if kind == 1 else "NULL"
        uid, user, role, principal = actor["uid"], actor["userId"], actor["roleId"], q(actor["principal"])
        # The RBAC remark identifies the run. Staff codes identify individual actors.
        code = q(f"CM-{state['runId']}-{user}")
        accepted = code if state.get("staffCodeVersion") == 2 else f"{marker},{code}"
        source = context["actors"]["merchantManager" if kind == 1 else "platformAuditor"]["uid"]
        table, id_column = ("mall4cloud_multishop.shop_user", "shop_user_id") if kind == 1 else ("mall4cloud_platform.sys_user", "sys_user_id")
        commands.extend([
            f"INSERT INTO cm_guard SELECT 1 WHERE (SELECT COUNT(*) FROM mall4cloud_auth.auth_account WHERE uid={source} AND sys_type={kind} AND status=1)<>1",
            f"INSERT INTO cm_guard SELECT 1 WHERE @cm_existing=3 AND (SELECT COUNT(*) FROM mall4cloud_auth.auth_account a JOIN {table} p ON p.{id_column}=a.user_id WHERE a.uid={uid} AND a.user_id={user} AND a.username={principal} AND a.sys_type={kind} AND a.status=1 AND a.is_admin=0 AND (a.tenant_id <=> {tenant}) AND p.nick_name={principal} AND p.has_account=1 AND BINARY p.code IN({accepted}))<>1",
            f"INSERT INTO cm_guard SELECT 1 WHERE @cm_existing=3 AND (SELECT COUNT(*) FROM mall4cloud_rbac.role WHERE role_id={role} AND role_name={principal} AND create_user_id={user} AND biz_type={kind} AND (tenant_id <=> {tenant}) AND remark={marker})<>1",
            f"INSERT INTO cm_guard SELECT 1 WHERE @cm_existing=3 AND ((SELECT COUNT(*) FROM mall4cloud_rbac.user_role WHERE user_id={user})<>1 OR (SELECT COUNT(*) FROM mall4cloud_rbac.user_role WHERE role_id={role})<>1 OR (SELECT COUNT(*) FROM mall4cloud_rbac.user_role WHERE user_id={user} AND role_id={role})<>1)",
            f"INSERT INTO cm_guard SELECT 1 WHERE @cm_existing=0 AND EXISTS(SELECT 1 FROM mall4cloud_rbac.role WHERE role_id={role})"])
        if kind == 1:
            commands.append(f"INSERT INTO {table}(shop_user_id,shop_id,nick_name,code,has_account) SELECT {user},{shop},{principal},{code},1 WHERE @cm_existing=0")
            commands.append(f"INSERT INTO cm_guard SELECT 1 WHERE @cm_existing=3 AND (SELECT shop_id FROM {table} WHERE shop_user_id={user})<>{shop}")
        else:
            commands.append(f"INSERT INTO {table}(sys_user_id,nick_name,avatar,code,has_account) SELECT {user},{principal},'',{code},1 WHERE @cm_existing=0")
        commands.extend([
            f"INSERT INTO mall4cloud_auth.auth_account(uid,username,password,create_ip,status,sys_type,user_id,tenant_id,is_admin) SELECT {uid},{principal},password,'127.0.0.1',1,{kind},{user},{tenant},0 FROM mall4cloud_auth.auth_account WHERE uid={source} AND @cm_existing=0",
            f"INSERT INTO mall4cloud_rbac.role(role_id,role_name,remark,create_user_id,biz_type,tenant_id) SELECT {role},{principal},{marker},{user},{kind},{tenant} WHERE @cm_existing=0",
            f"INSERT INTO mall4cloud_rbac.user_role(user_id,role_id) SELECT {user},{role} WHERE @cm_existing=0"])
        grants = MERCHANT_GRANTS if kind == 1 else PLATFORM_GRANTS if label == "platform" else ()
        if grants:
            values = ",".join(q(value) for value in grants)
            commands.extend([
                f"INSERT INTO cm_guard SELECT 1 WHERE (SELECT COUNT(*) FROM mall4cloud_rbac.menu_permission WHERE biz_type={kind} AND permission IN({values}))<>{len(grants)} OR (SELECT COUNT(DISTINCT permission) FROM mall4cloud_rbac.menu_permission WHERE biz_type={kind} AND permission IN({values}))<>{len(grants)}",
                f"INSERT INTO cm_guard SELECT 1 WHERE @cm_existing=3 AND ((SELECT COUNT(*) FROM mall4cloud_rbac.role_menu WHERE role_id={role})<>{len(grants)} OR (SELECT COUNT(DISTINCT p.permission) FROM mall4cloud_rbac.role_menu r JOIN mall4cloud_rbac.menu_permission p ON p.menu_permission_id=r.menu_permission_id AND p.menu_id=r.menu_id WHERE r.role_id={role} AND p.biz_type={kind} AND p.permission IN({values}))<>{len(grants)})",
                f"INSERT INTO mall4cloud_rbac.role_menu(role_id,menu_id,menu_permission_id) SELECT {role},menu_id,menu_permission_id FROM mall4cloud_rbac.menu_permission WHERE biz_type={kind} AND permission IN({values}) AND @cm_existing=0"])
    commands.extend([f"INSERT INTO cm_guard SELECT 1 WHERE EXISTS(SELECT 1 FROM mall4cloud_rbac.role_menu WHERE role_id={actors['restricted']['roleId']})", "COMMIT", "DO RELEASE_LOCK('morrow.catalog-menu-settings-fixture')"])
    return ";\n".join(commands) + ";\n"


def persisted_write(state, save, request, name, method, path, body=None, who="platform", status=200, code="00000"):
    intended = {"method": method, "path": path, "body": copy.deepcopy(body), "actor": who,
                "expectedHttp": status, "expectedCode": code}
    op = state["intents"].setdefault(name, intended)
    if any(op.get(key) != value for key, value in intended.items()):
        raise RuntimeError("saved write intention changed: " + name)
    if op.get("completed"):
        return copy.deepcopy(op.get("result"))
    if op.get("attempted"):
        raise RuntimeError("inspect uncertain original intention: " + name)
    op["attempted"] = True
    save()
    value = request(method, path, copy.deepcopy(op["body"]), who, status=status, code=code)
    op.update(completed=True, result=copy.deepcopy(value))
    save()
    return value


def read_settings_database(sql):
    fields = "JSON_OBJECT('id',CAST(id AS CHAR),'value',param_value,'description',remark,'version',version)"
    raw = sql.query("SELECT JSON_OBJECT('name',(SELECT " + fields
                    + " FROM mall4cloud_platform.sys_config WHERE param_key='site.name'),"
                    + "'public',(SELECT " + fields
                    + " FROM mall4cloud_platform.sys_config WHERE param_key='site.publicConfig'));")
    snapshot = json.loads(raw)
    if not snapshot.get("name"):
        raise RuntimeError("the canonical site.name row is missing")
    return snapshot


def settings_test_body(run_id, view):
    if not re.fullmatch(r"cm_[0-9a-f]{9}", run_id):
        raise RuntimeError("invalid synthetic run marker")
    original = view["value"]
    temporary = original in {"", None}
    value = "CM audit " + run_id if temporary else original
    original_description = view["description"]
    description = "CM audit" if temporary else original_description
    controls = lambda text: any(ord(c) < 32 or 127 <= ord(c) <= 159 for c in text)
    if not isinstance(value, str) or not value or len(value) > 100 or value != value.strip() or controls(value):
        raise RuntimeError("the original non-empty site.name does not meet its public write schema")
    if original_description is not None and (not isinstance(original_description, str) or len(original_description) > 500
            or controls(original_description.replace("\n", "").replace("\r", ""))):
        raise RuntimeError("repair known invalid descriptions before taking the new immutable snapshot")
    return {"key": "site.name", "value": value, "description": description, "version": view["version"]}, temporary


def settings_after_api_matches(before, after, body):
    original, current = before["name"], after["name"]
    if any(current.get(key) != value for key, value in {"id": original["id"], "value": body["value"],
            "description": body["description"], "version": original["version"] + 1}.items()):
        return False
    if before["public"] is None:
        return after["public"] is None
    prior, updated = before["public"], after["public"]
    if updated is None or any(updated.get(key) != value for key, value in
            {"id": prior["id"], "description": prior["description"], "version": prior["version"] + 1}.items()):
        return False
    try:
        expected = json.loads(prior["value"])
        if not isinstance(expected, dict): return False
        expected["siteName"] = body["value"]
        return json.loads(updated["value"]) == expected
    except (TypeError, ValueError):
        return False


def settings_restored_matches(before, after, current, temporary):
    for key in ("name", "public"):
        original, applied, observed = before[key], after[key], current[key]
        if original is None:
            if observed is not None: return False
            continue
        if observed is None: return False
        increment = 1 if key == "public" or temporary else 0
        expected = {**original, "version": applied["version"] + increment}
        if observed != expected: return False
    return True


def settings_restore_sql(demo, run_id, before, after, body, temporary):
    """Restore only the frozen canonical test value and an already-existing public document."""
    if not settings_after_api_matches(before, after, body):
        raise RuntimeError("settings cleanup before/after evidence does not match the original write")
    if temporary:
        if before["name"]["value"] not in {"", None} or body["value"] != "CM audit " + run_id or body["description"] != "CM audit":
            raise RuntimeError("temporary settings cleanup is not scoped to this run")
    elif before["name"]["value"] != body["value"] or before["name"]["description"] != body["description"]:
        raise RuntimeError("normal settings validation must preserve its original values")
    q = lambda value: "NULL" if value is None else demo.sql_text(value)
    def condition(key, row):
        if not re.fullmatch(r"[1-9][0-9]{0,18}", str(row["id"])) or not isinstance(row["version"], int) or row["version"] < 1:
            raise RuntimeError("invalid frozen configuration identity/version")
        return ("param_key=" + q(key) + " AND id=" + row["id"] + " AND version=" + str(row["version"])
                + " AND (BINARY param_value <=> BINARY " + q(row["value"]) + ")"
                + " AND (BINARY remark <=> BINARY " + q(row["description"]) + ")")
    lock = q("morrow.settings-cleanup." + run_id)
    commands = ["USE mall4cloud_platform", "SET @cm_settings_lock=GET_LOCK(" + lock + ",0)",
        "CREATE TEMPORARY TABLE cm_settings_guard(id INT PRIMARY KEY)", "INSERT INTO cm_settings_guard VALUES(1)",
        "INSERT INTO cm_settings_guard SELECT 1 WHERE COALESCE(@cm_settings_lock,0)<>1", "START TRANSACTION",
        "SELECT id FROM sys_config WHERE param_key IN ('site.name','site.publicConfig') ORDER BY id FOR UPDATE",
        "INSERT INTO cm_settings_guard SELECT 1 WHERE (SELECT COUNT(*) FROM sys_config WHERE " + condition("site.name", after["name"]) + ")<>1"]
    if before["public"] is None:
        commands.append("INSERT INTO cm_settings_guard SELECT 1 WHERE EXISTS(SELECT 1 FROM sys_config WHERE param_key='site.publicConfig')")
    else:
        commands.append("INSERT INTO cm_settings_guard SELECT 1 WHERE (SELECT COUNT(*) FROM sys_config WHERE " + condition("site.publicConfig", after["public"]) + ")<>1")
    for key, label in (("site.name", "name"), ("site.publicConfig", "public")):
        if label == "name" and not temporary or before[label] is None:
            continue
        original = before[label]
        commands.extend(["UPDATE sys_config SET param_value=" + q(original["value"]) + ",remark=" + q(original["description"])
            + ",version=version+1,settings_updated_at=UTC_TIMESTAMP(3) WHERE " + condition(key, after[label]),
            "INSERT INTO cm_settings_guard SELECT 1 WHERE ROW_COUNT()<>1"])
    commands.extend(["COMMIT", "DO RELEASE_LOCK(" + lock + ")"])
    return ";\n".join(commands) + ";\n"


def restore_settings(demo, sql, state, save, before, after, body, temporary):
    command = settings_restore_sql(demo, state["runId"], before, after, body, temporary)
    digest = hashlib.sha256(command.encode("utf-8")).hexdigest()
    operation = state.setdefault("settingsCleanup", {"cleanupSqlSHA256": digest, "originalBody": copy.deepcopy(body),
                                                     "temporaryCanonicalValue": temporary})
    if operation["cleanupSqlSHA256"] != digest:
        raise RuntimeError("the frozen cleanup SQL changed")
    if operation.get("completed"):
        return
    if not temporary and before["public"] is None:
        operation.update(completed=True, reason="no temporary canonical value and no public document")
        save()
        return
    if operation.get("attempted"):
        observed = read_settings_database(sql)
        operation["observedAfterUncertainSql"] = observed
        save()
        if settings_restored_matches(before, after, observed, temporary):
            operation.update(completed=True, resolvedFromObservedState=True)
            save()
            return
        raise RuntimeError("cleanup SQL outcome unresolved; original value/version evidence saved, inspect before retrying")
    operation["attempted"] = True
    save()
    sql.query(command)
    observed = read_settings_database(sql)
    operation["observedAfterSql"] = observed
    if not settings_restored_matches(before, after, observed, temporary):
        save()
        raise RuntimeError("settings cleanup did not restore the frozen values and expected monotonic versions")
    operation["completed"] = True
    save()


def run(resume=False):
    demo = load("catalog_menu_demo", ROOT / "infra/local/scripts/prepare-management-aftersale-demo.py")
    context, reason = demo.load_context()
    if not context or urlsplit(context["gateway"]).hostname not in {"127.0.0.1", "localhost"}:
        raise RuntimeError("valid local synthetic management context required: " + str(reason))
    if STATE.exists() and not resume:
        raise RuntimeError("retain the original journal and use --resume")
    state = demo.read_json(STATE)
    if state is None:
        run_id = "cm_" + uuid.uuid4().hex[:9]
        base = 8_500_000_000_000_000 + uuid.uuid4().int % 1_000_000_000
        state = {"runId": run_id, "staffCodeVersion": 2, "datasetId": context["datasetId"], "shopId": str(context["shops"]["primaryShopId"]),
            "actors": {label: {"principal": run_id + "_" + label[0], "uid": str(base + 100 + i),
                "userId": str(base + i), "roleId": str(base + 200 + i)} for i, label in enumerate(("merchant", "platform", "restricted"), 1)},
            "intents": {}, "checks": {}}
    if state["datasetId"] != context["datasetId"] or state["shopId"] != str(context["shops"]["primaryShopId"]):
        raise RuntimeError("saved identities belong to another dataset")
    if state.get("completed"):
        return {"result": "PASS", "alreadyCompleted": True, "checks": len(state["checks"])}
    tokens = {}
    sql, client = demo.FixtureSql(), demo.ApiClient(context["gateway"])
    report = {"result": "RUNNING", "frontend": "c82ee7d", "realFunds": False, "requests": [], "startedAtUtc": demo.utc_now()}
    previous = demo.read_json(REPORT)
    history = state.setdefault("previousReports", [])
    if previous and previous.get("result") == "FAILED" and not any(row.get("startedAtUtc") == previous.get("startedAtUtc") for row in history):
        history.append({key: value for key, value in previous.items() if key != "previousAttempts"})
    report["previousAttempts"] = copy.deepcopy(history)

    def save(): demo.save_json(STATE, state)
    def check(name, condition):
        state["checks"][name] = bool(condition)
        save()
        if not condition: raise RuntimeError("check failed: " + name)
    def request(method, path, body=None, who="platform", status=200, code="00000"):
        actual, envelope = client.call(method, path, tokens[who], body=body, write=method != "GET")
        report["requests"].append({"method": method, "path": path.split("?")[0], "httpStatus": actual, "code": envelope.get("code")})
        state["requestCounter"] = state.get("requestCounter", 0) + 1
        check(str(state["requestCounter"]) + " " + method + " " + path.split("?")[0], actual == status and envelope.get("code") == code)
        return envelope.get("data")
    def write(name, method, path, body=None, who="platform", status=200, code="00000"):
        return persisted_write(state, save, request, name, method, path, body, who, status, code)
    def snapshot(name, producer):
        snapshots = state.setdefault("snapshots", {})
        if name not in snapshots:
            snapshots[name] = producer()
            save()
        return copy.deepcopy(snapshots[name])

    try:
        # Resume validates the same identities/roles/grants; it never recreates a missing
        # identity once the journal records a successful bootstrap.
        save(); sql.query(identity_sql(demo, context, state)); state["identitiesReady"] = True; save()
        for label, actor in state["actors"].items():
            source = context["actors"]["merchantManager" if label == "merchant" else "platformAuditor"]
            tokens[label] = client.success("POST", "/mall4cloud_auth/ua/login", body={"principal": actor["principal"],
                "credentials": demo.resolve_actor_password(source), "sysType": 1 if label == "merchant" else 2}, write=True)["accessToken"]
        base = "/mall4cloud_rbac/menu"
        if not state.get("menuCompleted"):
            body = {"parentId": "0", "sysType": 1, "name": state["runId"], "title": "合成菜单验收" + state["runId"], "path": "/" + state["runId"],
                "component": "orders/index", "permission": "order:read", "hidden": 1, "seq": 0, "status": 0}
            write("menu-create", "POST", base, body)
            page = snapshot("menuInitialPage", lambda: request("GET", base + "/page?" + urlencode({"sysType": 1, "pageNum": 1, "pageSize": 100, "keyword": state["runId"]})))
            check("menu-page-metadata", page["pageNum"] == 1 and page["pageSize"] == 100 and page["total"] == 1)
            row = page["list"][0]; state.setdefault("menuId", row["menuId"]); save()
            update = {**body, "menuId": row["menuId"], "version": row["version"], "title": "合成菜单已修改" + state["runId"]}
            write("menu-update", "PUT", base, update)
            write("menu-stale", "PUT", base, update, status=409, code="VERSION_CONFLICT")
            current = snapshot("menuUpdated", lambda: request("GET", base + "?menuId=" + row["menuId"] + "&sysType=1"))
            check("menu-target-scope-and-version", current["sysType"] == 1 and current["version"] == row["version"] + 1)
            request("GET", base + "/page?sysType=1&pageNum=1&pageSize=20", who="restricted", status=403, code="FORBIDDEN")
            write("merchant-cannot-write-platform-menu", "POST", base, body, who="merchant", status=403, code="FORBIDDEN")
            write("menu-delete", "DELETE", base + "?" + urlencode({"menuId": current["menuId"], "sysType": 1, "version": current["version"]}))
            request("GET", base + "?menuId=" + current["menuId"] + "&sysType=1", status=404, code="NOT_FOUND")
            state["menuCompleted"] = True; save()
        if not state.get("settingsCompleted"):
            config = snapshot("settingsValidInitialPage", lambda: request("GET", "/mall4cloud_platform/p/config/page?pageNum=1&pageSize=20"))
            check("settings-five-whitelisted-items", config["total"] == 5 and config["pageNum"] == 1)
            current = next(row for row in config["list"] if row["key"] == "site.name")
            before = snapshot("settingsValidDatabaseBefore", lambda: read_settings_database(sql))
            check("settings-api-database-snapshot-consistent", all(before["name"][key] == current[key] for key in ("value", "description", "version")))
            body, temporary = settings_test_body(state["runId"], current)
            write("settings-valid-fixture-save", "POST", "/mall4cloud_platform/sys_config/save", body)
            saved = snapshot("settingsValidSavedView", lambda: request("GET", "/mall4cloud_platform/p/config?key=site.name"))
            check("settings-cas-advances", saved["version"] == current["version"] + 1)
            check("settings-valid-save-readback", all(saved[key] == body[key] for key in ("key", "value", "description")))
            after = snapshot("settingsValidDatabaseAfterApi", lambda: read_settings_database(sql))
            check("settings-canonical-public-write-evidence", settings_after_api_matches(before, after, body))
            write("settings-valid-fixture-stale", "POST", "/mall4cloud_platform/sys_config/save", body, status=409, code="VERSION_CONFLICT")
            write("settings-valid-fixture-forbidden-key", "POST", "/mall4cloud_platform/sys_config/save", {**body, "key": "private.password"}, status=403, code="CONFIG_KEY_FORBIDDEN")
            write("settings-valid-fixture-restricted-user", "POST", "/mall4cloud_platform/sys_config/save", body, who="restricted", status=403, code="FORBIDDEN")
            restore_settings(demo, sql, state, save, before, after, body, temporary)
            check("settings-original-values-restored", settings_restored_matches(before, after, read_settings_database(sql), temporary))
            state["settingsCompleted"] = True; save()
        if not state.get("catalogCompleted"):
            category_path = "/mall4cloud_product/admin/category"
            category_body = {"scope": "PLATFORM", "name": state["runId"], "parentId": "0", "imgFileId": None, "seq": 0, "status": 1}
            write("category-create", "POST", category_path, category_body)
            categories = snapshot("categoryInitialTree", lambda: request("GET", category_path + "/platform_categories"))
            matches = [row for row in categories if row["name"] == state["runId"]]
            check("category-unique-fixture", len(matches) == 1)
            category = matches[0]
            state.setdefault("categoryId", category["categoryId"]); save()
            update = {**category_body, "categoryId": category["categoryId"], "version": category["version"], "seq": 1}
            write("category-update", "PUT", category_path, update)
            write("category-stale", "PUT", category_path, update, status=409, code="VERSION_CONFLICT")
            write("category-foreign-shop", "PUT", category_path, {**update, "scope": "SHOP"}, who="merchant", status=404, code="NOT_FOUND")
            current_category = snapshot("categoryUpdated", lambda: request("GET", category_path + "?categoryId=" + category["categoryId"]))
            check("category-derived-level-and-scope", current_category["level"] == 0 and current_category["scope"] == "PLATFORM" and current_category["version"] == category["version"] + 1)
            attr_path = "/mall4cloud_product/admin/attr"
            attribute_body = {"name": state["runId"], "type": "BASIC", "values": ["A", "B"], "searchable": True, "categoryIds": [category["categoryId"]], "status": 1}
            write("attribute-create", "POST", attr_path, attribute_body)
            attributes = snapshot("attributeInitialPage", lambda: request("GET", attr_path + "/page?" + urlencode({"pageNum": 1, "pageSize": 100, "name": state["runId"]})))
            check("attribute-page-metadata", attributes["pageNum"] == 1 and attributes["pageSize"] == 100 and attributes["total"] == 1)
            attribute = attributes["list"][0]
            check("attribute-frozen-types", attribute["values"] == ["A", "B"] and attribute["type"] == "BASIC" and attribute["searchable"] is True)
            changed_attribute = {**attribute_body, "attrId": attribute["attrId"], "version": attribute["version"], "values": ["A", "C"]}
            write("attribute-update", "PUT", attr_path, changed_attribute)
            write("attribute-stale", "PUT", attr_path, changed_attribute, status=409, code="VERSION_CONFLICT")
            current_attribute = snapshot("attributeUpdated", lambda: request("GET", attr_path + "?attrId=" + attribute["attrId"]))
            check("attribute-update-readback", current_attribute["values"] == ["A", "C"] and current_attribute["version"] == attribute["version"] + 1)
            files = load("catalog_file_audit", ROOT / "infra/local/scripts/verify-consumer-management.py")
            image = files.upload_ready_image(demo, client, tokens["platform"], "SHOP_BANNER", state, save, "catalog-brand-ready")
            brand_path = "/mall4cloud_product/platform/brand"
            brand_body = {"name": state["runId"], "firstLetter": "C", "logoFileId": image["fileId"],
                "categoryIds": [category["categoryId"]], "seq": 0, "status": 1}
            write("brand-create", "POST", brand_path, brand_body)
            brands = snapshot("brandInitialPage", lambda: request("GET", brand_path + "/page?" + urlencode({"pageNum": 1, "pageSize": 100, "name": state["runId"]})))
            check("brand-page-metadata", brands["pageNum"] == 1 and brands["pageSize"] == 100 and brands["total"] == 1)
            brand = brands["list"][0]
            check("brand-ready-file-readback", brand["logoFileId"] == str(image["fileId"]) and bool(brand["imgUrl"]))
            updated_brand = {**brand_body, "brandId": brand["brandId"], "version": brand["version"], "seq": 1}
            write("brand-update", "PUT", brand_path, updated_brand)
            write("brand-stale", "PUT", brand_path, updated_brand, status=409, code="VERSION_CONFLICT")
            current_brand = snapshot("brandUpdated", lambda: request("GET", brand_path + "?brandId=" + brand["brandId"]))
            check("brand-update-readback", current_brand["seq"] == 1 and current_brand["version"] == brand["version"] + 1)
            write("brand-delete", "DELETE", brand_path + "?" + urlencode({"brandId": brand["brandId"], "version": current_brand["version"]}))
            request("GET", brand_path + "?brandId=" + brand["brandId"], status=404, code="NOT_FOUND")
            write("brand-file-delete", "DELETE", "/mall4cloud_biz/a/files/" + str(image["fileId"]))
            write("attribute-delete", "DELETE", attr_path + "?" + urlencode({"attrId": attribute["attrId"], "version": current_attribute["version"]}))
            request("GET", attr_path + "?attrId=" + attribute["attrId"], status=404, code="NOT_FOUND")
            write("category-delete", "DELETE", category_path + "?" + urlencode({"categoryId": category["categoryId"], "version": current_category["version"]}))
            request("GET", category_path + "?categoryId=" + category["categoryId"], status=404, code="NOT_FOUND")
            state["catalogCompleted"] = True; save()
        if any(op.get("attempted") and not op.get("completed") and not op.get("resolvedRejected") for op in state["intents"].values()):
            raise RuntimeError("an original management write intention remains unresolved")
        if not all(value for key, value in state["checks"].items() if key not in state.get("resolvedRejectedChecks", {})):
            raise RuntimeError("a management verification check remains unresolved")
        state["completed"] = True; save(); report["result"] = "PASS"
    except Exception as error:
        report.update(result="FAILED", error=type(error).__name__ + ": " + str(error)); raise
    finally:
        demo.logout(client, tokens)
        report.update(checks=state["checks"], resolvedRejectedChecks=state.get("resolvedRejectedChecks", {}),
                      activeChecks={key: value for key, value in state["checks"].items() if key not in state.get("resolvedRejectedChecks", {})},
                      finishedAtUtc=demo.utc_now())
        demo.save_json(REPORT, report)
    return {"result": "PASS", "checks": len(state["checks"]), "report": str(REPORT.relative_to(ROOT))}


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--run-fixtures", action="store_true")
    parser.add_argument("--resume", action="store_true")
    args = parser.parse_args(argv)
    if not args.run_fixtures: parser.error("explicit --run-fixtures is required")
    try:
        print(run(args.resume)); return 0
    except Exception as error:
        print(type(error).__name__ + ": " + str(error), file=sys.stderr); return 1


if __name__ == "__main__":
    raise SystemExit(main())
