"""Plan or explicitly prepare isolated, least-privilege management demo identities.

Default invocation is read-only planning. Database writes require --apply and use
one guarded MySQL transaction. The ordinary seed and roles 39001--39003 are never
written by this utility.
"""

from __future__ import annotations

import argparse
import datetime as dt
import json
import os
import re
import subprocess
import sys
import tempfile
from pathlib import Path
from typing import Any, Callable, Mapping, Sequence

from management_demo_context import (
    SCHEMA_VERSION,
    load_context,
    parse_env_file,
    resolve_password,
)


ROOT = Path(__file__).resolve().parents[3]
ENV_EXAMPLE = ROOT / ".env.example"
ENV_FILE = ROOT / ".env"
COMPOSE_FILE = ROOT / "infra/local/docker-compose.yml"
RUNTIME = ROOT / "infra/local/.runtime"
CONTEXT_PATH = RUNTIME / "management-demo-context.json"
JOURNAL_PATH = RUNTIME / "management-demo-prepare-state.json"
DEFAULT_GATEWAY = "http://127.0.0.1:8000"
LONG_MAX = 9_223_372_036_854_775_807
FORBIDDEN_SEED_ROLE_IDS = (39001, 39002, 39003)
CONFIG_KEYS = {
    "MORROW_MGMT_DATASET_ID",
    "MORROW_MGMT_ID_BASE",
    "MORROW_DEMO_SHOP_ID",
    "MORROW_TEST_SHOP_ID",
    "MORROW_DEMO_SHOP_USERNAME",
    "MORROW_TEST_SHOP_USERNAME",
    "MORROW_PLATFORM_USERNAME",
    "MORROW_MGMT_MERCHANT_MANAGER_PRINCIPAL",
    "MORROW_MGMT_MERCHANT_READER_PRINCIPAL",
    "MORROW_MGMT_FOREIGN_MERCHANT_PRINCIPAL",
    "MORROW_MGMT_PLATFORM_AUDITOR_PRINCIPAL",
    "MORROW_MGMT_PLATFORM_RESTRICTED_PRINCIPAL",
    "MORROW_MGMT_CONSUMER_OWNER_PRINCIPAL",
}

READ_PERMISSIONS = ("aftersale:read", "review:read", "shop:read")
WRITE_PERMISSIONS = (
    "aftersale:review",
    "aftersale:inspect",
    "review:reply",
    "shop:write",
    "refund:retry",
)
ALL_MERCHANT_PERMISSIONS = READ_PERMISSIONS + WRITE_PERMISSIONS

PERMISSION_CATALOG: dict[str, dict[str, Any]] = {
    "aftersale:read": {"bizType": 1, "menuId": 152, "uri": "/m/aftersales/page", "method": 1},
    "aftersale:review": {"bizType": 1, "menuId": 152, "uri": "/m/aftersales/*/review", "method": 2},
    "aftersale:inspect": {"bizType": 1, "menuId": 152, "uri": "/m/aftersales/*/inspect", "method": 2},
    "refund:retry": {"bizType": 1, "menuId": 152, "uri": "/m/refunds/*/retry", "method": 2},
    "shop:read": {"bizType": 1, "menuId": 152, "uri": "/m/return-address", "method": 1},
    "shop:write": {"bizType": 1, "menuId": 152, "uri": "/m/return-address", "method": 3},
    "review:read": {"bizType": 1, "menuId": 152, "uri": "/m/reviews/page", "method": 1},
    "review:reply": {"bizType": 1, "menuId": 152, "uri": "/m/reviews/*/reply", "method": 2},
    # Production platform review list/detail/audit routes require this capability.
    "review:audit": {"bizType": 2, "menuId": 175, "uri": "/p/reviews/page", "method": 1},
}

ACTOR_CONFIG: dict[str, dict[str, Any]] = {
    "merchantManager": {
        "principalKey": "MORROW_MGMT_MERCHANT_MANAGER_PRINCIPAL",
        "principalDefault": "morrow_mg_mgr",
        "passwordEnvKey": "MORROW_MGMT_MERCHANT_MANAGER_PASSWORD",
        "sysType": 1,
        "userOffset": 1,
        "uidOffset": 101,
        "roleOffset": 201,
        "tenant": "primary",
        "rolePermissions": ALL_MERCHANT_PERMISSIONS,
    },
    "merchantReader": {
        "principalKey": "MORROW_MGMT_MERCHANT_READER_PRINCIPAL",
        "principalDefault": "morrow_mg_read",
        "passwordEnvKey": "MORROW_MGMT_MERCHANT_READER_PASSWORD",
        "sysType": 1,
        "userOffset": 2,
        "uidOffset": 102,
        "roleOffset": 202,
        "tenant": "primary",
        "rolePermissions": READ_PERMISSIONS,
    },
    "foreignMerchant": {
        "principalKey": "MORROW_MGMT_FOREIGN_MERCHANT_PRINCIPAL",
        "principalDefault": "morrow_mg_for",
        "passwordEnvKey": "MORROW_MGMT_FOREIGN_MERCHANT_PASSWORD",
        "sysType": 1,
        "userOffset": 3,
        "uidOffset": 103,
        "roleOffset": 203,
        "tenant": "foreign",
        "rolePermissions": ALL_MERCHANT_PERMISSIONS,
    },
    "platformAuditor": {
        "principalKey": "MORROW_MGMT_PLATFORM_AUDITOR_PRINCIPAL",
        "principalDefault": "morrow_mg_aud",
        "passwordEnvKey": "MORROW_MGMT_PLATFORM_AUDITOR_PASSWORD",
        "sysType": 2,
        "userOffset": 4,
        "uidOffset": 104,
        "roleOffset": 204,
        "tenant": None,
        "rolePermissions": ("review:audit",),
    },
    "platformRestricted": {
        "principalKey": "MORROW_MGMT_PLATFORM_RESTRICTED_PRINCIPAL",
        "principalDefault": "morrow_mg_ro",
        "passwordEnvKey": "MORROW_MGMT_PLATFORM_RESTRICTED_PASSWORD",
        "sysType": 2,
        "userOffset": 5,
        "uidOffset": 105,
        "roleOffset": None,
        "tenant": None,
        "rolePermissions": (),
    },
    "consumerOwner": {
        "principalKey": "MORROW_MGMT_CONSUMER_OWNER_PRINCIPAL",
        "principalDefault": "19900000991",
        "passwordEnvKey": "MORROW_MGMT_CONSUMER_OWNER_PASSWORD",
        "sysType": 0,
        "userOffset": 6,
        "uidOffset": 106,
        "roleOffset": None,
        "tenant": None,
        "rolePermissions": (),
    },
}


class PreparationError(RuntimeError):
    """Safe-to-display failure without credentials or raw SQL output."""


class DatabaseCommandError(PreparationError):
    pass


def _positive_int(value: Any, name: str) -> int:
    text = str(value) if value is not None else ""
    if not re.fullmatch(r"[1-9][0-9]{0,18}", text):
        raise PreparationError(f"{name} must be a positive decimal identifier")
    parsed = int(text)
    if parsed > LONG_MAX:
        raise PreparationError(f"{name} exceeds signed 64-bit range")
    return parsed


def _sql(value: str) -> str:
    """Encode a value as a UTF-8 hex literal so SQL never interpolates raw input."""
    encoded = value.encode("utf-8").hex()
    literal = f"CONVERT(0x{encoded} USING utf8mb4)" if encoded else "CONVERT(X'' USING utf8mb4)"
    return literal + " COLLATE utf8mb4_general_ci"


def _eq(column: str, value: Any) -> str:
    return f"{column} <=> " + ("NULL" if value is None else _sql(str(value)))


def _username_ok(principal: str) -> bool:
    return bool(re.fullmatch(r"[A-Za-z0-9_]{4,16}", principal) and not principal.isdigit())


def read_config_values(root: Path = ROOT) -> dict[str, str]:
    """Load non-secret demo config defaults, then local .env and process overrides."""
    values = parse_env_file(root / ".env.example", CONFIG_KEYS)
    values.update(parse_env_file(root / ".env", CONFIG_KEYS))
    values.update({key: value for key, value in os.environ.items() if key in CONFIG_KEYS})
    return values


def build_plan(values: Mapping[str, str]) -> dict[str, Any]:
    dataset = values.get("MORROW_MGMT_DATASET_ID", "management-demo-01")
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._-]{0,31}", dataset):
        raise PreparationError("MORROW_MGMT_DATASET_ID must be 1–32 safe ASCII characters")
    base = _positive_int(values.get("MORROW_MGMT_ID_BASE", "9920000000000"), "MORROW_MGMT_ID_BASE")
    if base > LONG_MAX - 204:
        raise PreparationError("MORROW_MGMT_ID_BASE leaves no room for the reserved demo IDs")
    if any(base + offset in FORBIDDEN_SEED_ROLE_IDS for offset in range(1, 205)):
        raise PreparationError("MORROW_MGMT_ID_BASE overlaps protected seed role IDs 39001–39003")
    primary_shop = _positive_int(values.get("MORROW_DEMO_SHOP_ID"), "MORROW_DEMO_SHOP_ID")
    foreign_shop = _positive_int(values.get("MORROW_TEST_SHOP_ID"), "MORROW_TEST_SHOP_ID")
    if primary_shop == foreign_shop:
        raise PreparationError("MORROW_DEMO_SHOP_ID and MORROW_TEST_SHOP_ID must identify different shops")

    principals: dict[str, str] = {}
    for name, config in ACTOR_CONFIG.items():
        principal = values.get(config["principalKey"], config["principalDefault"])
        if not isinstance(principal, str) or not principal:
            raise PreparationError(f"{config['principalKey']} must be set")
        if config["sysType"] == 0:
            if not re.fullmatch(r"199[0-9]{8}", principal):
                raise PreparationError(f"{config['principalKey']} must be a synthetic 199 phone number")
        elif not _username_ok(principal):
            raise PreparationError(f"{config['principalKey']} must be 4–16 letters, digits, or underscores")
        principals[name] = principal
    if len({principal.casefold() for principal in principals.values()}) != len(principals):
        raise PreparationError("management demo principals must be distinct")

    actors: dict[str, dict[str, Any]] = {}
    roles: list[dict[str, Any]] = []
    for name, config in ACTOR_CONFIG.items():
        user_id = base + int(config["userOffset"])
        uid = base + int(config["uidOffset"])
        tenant = primary_shop if config["tenant"] == "primary" else (
            foreign_shop if config["tenant"] == "foreign" else None
        )
        role_ids: list[str] = []
        if config["roleOffset"] is not None:
            role_id = base + int(config["roleOffset"])
            role_ids.append(str(role_id))
            role_marker = f"MDM1:{dataset}:{name}"
            roles.append({
                "actor": name,
                "roleId": str(role_id),
                "roleName": f"Morrow管理演示-{name}-{dataset}",
                "remark": role_marker,
                "createUserId": str(user_id),
                "bizType": 1 if config["sysType"] == 1 else 2,
                "tenantId": str(tenant) if tenant is not None else None,
                "permissions": list(config["rolePermissions"]),
            })
        actors[name] = {
            "principal": principals[name],
            "sysType": int(config["sysType"]),
            "userId": str(user_id),
            "uid": str(uid),
            "tenantId": str(tenant) if tenant is not None else None,
            "roleIds": role_ids,
            "passwordEnvKey": config["passwordEnvKey"],
        }

    context = {
        "schemaVersion": SCHEMA_VERSION,
        "datasetId": dataset,
        "gateway": DEFAULT_GATEWAY,
        "shops": {"primaryShopId": str(primary_shop), "foreignShopId": str(foreign_shop)},
        "actors": actors,
    }
    return {
        "context": context,
        "roles": roles,
        "datasetId": dataset,
        "baseId": base,
        "shops": {"primary": primary_shop, "foreign": foreign_shop},
        "permissions": PERMISSION_CATALOG,
    }


def _expected_actor_rows(plan: Mapping[str, Any]) -> dict[tuple[str, str], dict[str, Any]]:
    expected: dict[tuple[str, str], dict[str, Any]] = {}
    for name, actor in plan["context"]["actors"].items():
        marker = f"MDM1:{plan['datasetId']}:{name}"
        if actor["sysType"] == 1:
            expected[("shop_user", name)] = {
                "shopUserId": actor["userId"], "shopId": actor["tenantId"],
                "code": marker, "hasAccount": 1, "status": 1,
            }
        elif actor["sysType"] == 2:
            expected[("sys_user", name)] = {
                "sysUserId": actor["userId"], "code": marker, "hasAccount": 1, "status": 1,
            }
        else:
            expected[("user", name)] = {
                "userId": actor["userId"], "nickName": marker, "status": 1,
            }
        expected[("auth_account", name)] = {
            "uid": actor["uid"], "username": actor["principal"],
            "sysType": actor["sysType"], "userId": actor["userId"],
            "tenantId": actor["tenantId"], "isAdmin": 0, "status": 1,
        }
    for role in plan["roles"]:
        expected[("role", role["actor"])] = {
            "roleId": role["roleId"], "roleName": role["roleName"],
            "remark": role["remark"], "createUserId": role["createUserId"],
            "bizType": role["bizType"], "tenantId": role["tenantId"],
        }
    return expected


def _record_matches(actual: Mapping[str, Any], expected: Mapping[str, Any]) -> bool:
    for key, expected_value in expected.items():
        actual_value = actual.get(key)
        if expected_value is None:
            if actual_value is not None:
                return False
        elif str(actual_value) != str(expected_value):
            return False
    return True


def _supports_mysql_check_constraints(record: Mapping[str, Any]) -> bool:
    version = str(record.get("version", ""))
    product = version + " " + str(record.get("versionComment", ""))
    if "mariadb" in product.casefold():
        return False
    match = re.match(r"^([0-9]+)\.([0-9]+)\.([0-9]+)(?:\D|$)", version)
    return bool(match and tuple(int(part) for part in match.groups()) >= (8, 0, 16))


def validate_preflight_records(plan: Mapping[str, Any], records: Sequence[Mapping[str, Any]]) -> list[str]:
    """Return safe conflict labels for rows found at planned IDs/principals/markers."""
    conflicts: list[str] = []
    expected = _expected_actor_rows(plan)
    grouped: dict[tuple[str, str], list[Mapping[str, Any]]] = {}
    permissions_seen: dict[str, list[Mapping[str, Any]]] = {}
    shops_seen: dict[str, list[Mapping[str, Any]]] = {"primary": [], "foreign": []}
    databases_seen: list[Mapping[str, Any]] = []
    user_role_expected = {
        (str(role["createUserId"]), str(role["roleId"])) for role in plan["roles"]
    }

    for record in records:
        kind = str(record.get("kind", ""))
        actor = str(record.get("actor", ""))
        payload = record.get("record", {})
        if not isinstance(payload, Mapping):
            conflicts.append("database:invalid-preflight-record")
            continue
        if kind == "database":
            databases_seen.append(payload)
        elif kind == "user_role":
            pair = (str(payload.get("userId")), str(payload.get("roleId")))
            if pair not in user_role_expected:
                conflicts.append("identity:unexpected-role-assignment")
        elif kind == "permission":
            permissions_seen.setdefault(actor, []).append(payload)
        elif kind == "shop":
            shops_seen.setdefault(actor, []).append(payload)
        else:
            grouped.setdefault((kind, actor), []).append(payload)

    if len(databases_seen) != 1 or not _supports_mysql_check_constraints(databases_seen[0]):
        conflicts.append("database:requires-mysql8-check-constraints")

    for key, rows in grouped.items():
        if key not in expected:
            conflicts.append(f"identity:{key[1]}:{key[0]}")
            continue
        if len(rows) > 1 or (rows and not _record_matches(rows[0], expected[key])):
            conflicts.append(f"identity:{key[1]}:{key[0]}")

    for shop_key, shop_id in (("primary", str(plan["shops"]["primary"])),
                              ("foreign", str(plan["shops"]["foreign"]))):
        rows = shops_seen.get(shop_key, [])
        if len(rows) != 1 or not _record_matches(rows[0], {"shopId": shop_id, "shopStatus": 1}):
            conflicts.append(f"shop:{shop_key}:missing-or-inactive")

    for permission, expected_permission in PERMISSION_CATALOG.items():
        rows = permissions_seen.get(permission, [])
        if len(rows) != 1 or not _record_matches(rows[0], {
            "permission": permission,
            "bizType": expected_permission["bizType"],
            "menuId": expected_permission["menuId"],
            "uri": expected_permission["uri"],
            "method": expected_permission["method"],
        }):
            conflicts.append(f"permission:{permission}")
    return sorted(set(conflicts))


def build_preflight_query(plan: Mapping[str, Any]) -> str:
    selects: list[str] = [
        "SELECT 'database' AS kind, 'server' AS actor, JSON_OBJECT("
        "'version',VERSION(),'versionComment',@@version_comment) AS record"
    ]
    for name, actor in plan["context"]["actors"].items():
        marker = f"MDM1:{plan['datasetId']}:{name}"
        if actor["sysType"] == 1:
            selects.append(
                "SELECT 'shop_user' AS kind, " + _sql(name) + " AS actor, JSON_OBJECT("
                "'shopUserId',CAST(shop_user_id AS CHAR),'shopId',CAST(shop_id AS CHAR),"
                "'code',code,'hasAccount',has_account,'status',status) AS record FROM mall4cloud_multishop.shop_user "
                f"WHERE shop_user_id={actor['userId']} OR code <=> {_sql(marker)}"
            )
        elif actor["sysType"] == 2:
            selects.append(
                "SELECT 'sys_user' AS kind, " + _sql(name) + " AS actor, JSON_OBJECT("
                "'sysUserId',CAST(sys_user_id AS CHAR),'code',code,'hasAccount',has_account,'status',status) AS record "
                "FROM mall4cloud_platform.sys_user "
                f"WHERE sys_user_id={actor['userId']} OR code <=> {_sql(marker)}"
            )
        else:
            selects.append(
                "SELECT 'user' AS kind, " + _sql(name) + " AS actor, JSON_OBJECT("
                "'userId',CAST(user_id AS CHAR),'nickName',nick_name,'status',status) AS record "
                "FROM mall4cloud_user.user "
                f"WHERE user_id={actor['userId']} OR nick_name <=> {_sql(marker)}"
            )
        selects.append(
            "SELECT 'auth_account' AS kind, " + _sql(name) + " AS actor, JSON_OBJECT("
            "'uid',CAST(uid AS CHAR),'username',username,'sysType',sys_type,"
            "'userId',CAST(user_id AS CHAR),'tenantId',CAST(tenant_id AS CHAR),"
            "'isAdmin',is_admin,'status',status,'passwordHash',password) AS record "
            "FROM mall4cloud_auth.auth_account "
            f"WHERE uid={actor['uid']} OR username <=> {_sql(actor['principal'])} "
            f"OR user_id={actor['userId']}"
        )
    for role in plan["roles"]:
        selects.append(
            "SELECT 'role' AS kind, " + _sql(role["actor"]) + " AS actor, JSON_OBJECT("
            "'roleId',CAST(role_id AS CHAR),'roleName',role_name,'remark',remark,"
            "'createUserId',CAST(create_user_id AS CHAR),'bizType',biz_type,"
            "'tenantId',CAST(tenant_id AS CHAR)) AS record FROM mall4cloud_rbac.role "
            f"WHERE role_id={role['roleId']} OR role_name <=> {_sql(role['roleName'])} "
            f"OR remark <=> {_sql(role['remark'])}"
        )

    actor_ids = ",".join(actor["userId"] for actor in plan["context"]["actors"].values())
    role_ids = ",".join(role["roleId"] for role in plan["roles"])
    selects.append(
            "SELECT 'user_role' AS kind, '' AS actor, JSON_OBJECT("
            "'userId',CAST(user_id AS CHAR),'roleId',CAST(role_id AS CHAR)) AS record "
        "FROM mall4cloud_rbac.user_role "
        f"WHERE user_id IN ({actor_ids}) OR role_id IN ({role_ids})"
    )
    for shop_key, shop_id in (("primary", plan["shops"]["primary"]),
                              ("foreign", plan["shops"]["foreign"])):
        selects.append(
            "SELECT 'shop' AS kind, " + _sql(shop_key) + " AS actor, JSON_OBJECT("
            "'shopId',CAST(shop_id AS CHAR),'shopStatus',shop_status) AS record "
            "FROM mall4cloud_multishop.shop_detail "
            f"WHERE shop_id={shop_id}"
        )
    for permission, spec in PERMISSION_CATALOG.items():
        selects.append(
            "SELECT 'permission' AS kind, " + _sql(permission) + " AS actor, JSON_OBJECT("
            "'permission',permission,'bizType',biz_type,'menuId',menu_id,"
            "'menuPermissionId',CAST(menu_permission_id AS CHAR),'uri',uri,'method',method) AS record "
            "FROM mall4cloud_rbac.menu_permission "
            f"WHERE permission={_sql(permission)} AND biz_type={spec['bizType']}"
        )
    return "\nUNION ALL\n".join(selects) + ";\n"


def _record_conflict_conditions(plan: Mapping[str, Any]) -> list[tuple[str, str]]:
    conditions: list[tuple[str, str]] = []
    for name, actor in plan["context"]["actors"].items():
        marker = f"MDM1:{plan['datasetId']}:{name}"
        if actor["sysType"] == 1:
            table = "mall4cloud_multishop.shop_user"
            expected = (
                _eq("shop_id", actor["tenantId"])
                + " AND " + _eq("code", marker)
                + " AND " + _eq("has_account", 1)
                + " AND " + _eq("status", 1)
            )
            conditions.append((f"identity:{name}:shop_user",
                f"EXISTS (SELECT 1 FROM {table} WHERE shop_user_id={actor['userId']} AND NOT ({expected})) "
                f"OR EXISTS (SELECT 1 FROM {table} WHERE code <=> {_sql(marker)} AND shop_user_id<>{actor['userId']})"))
        elif actor["sysType"] == 2:
            table = "mall4cloud_platform.sys_user"
            expected = _eq("code", marker) + " AND " + _eq("has_account", 1) + " AND " + _eq("status", 1)
            conditions.append((f"identity:{name}:sys_user",
                f"EXISTS (SELECT 1 FROM {table} WHERE sys_user_id={actor['userId']} AND NOT ({expected})) "
                f"OR EXISTS (SELECT 1 FROM {table} WHERE code <=> {_sql(marker)} AND sys_user_id<>{actor['userId']})"))
        else:
            table = "mall4cloud_user.user"
            expected = _eq("nick_name", marker) + " AND " + _eq("status", 1)
            conditions.append((f"identity:{name}:user",
                f"EXISTS (SELECT 1 FROM {table} WHERE user_id={actor['userId']} AND NOT ({expected})) "
                f"OR EXISTS (SELECT 1 FROM {table} WHERE nick_name <=> {_sql(marker)} AND user_id<>{actor['userId']})"))

        account_expected = " AND ".join((
            _eq("uid", actor["uid"]),
            _eq("username", actor["principal"]),
            _eq("sys_type", actor["sysType"]),
            _eq("user_id", actor["userId"]),
            _eq("tenant_id", actor["tenantId"]),
            _eq("is_admin", 0),
            _eq("status", 1),
        ))
        candidate = (
            f"uid={actor['uid']} OR username <=> {_sql(actor['principal'])} OR user_id={actor['userId']}"
        )
        conditions.append((f"identity:{name}:auth_account",
            f"EXISTS (SELECT 1 FROM mall4cloud_auth.auth_account WHERE ({candidate}) AND NOT ({account_expected}))"))

    for role in plan["roles"]:
        expected = " AND ".join((
            _eq("role_name", role["roleName"]),
            _eq("remark", role["remark"]),
            _eq("create_user_id", role["createUserId"]),
            _eq("biz_type", role["bizType"]),
            _eq("tenant_id", role["tenantId"]),
        ))
        candidate = (
            f"role_id={role['roleId']} OR role_name <=> {_sql(role['roleName'])} "
            f"OR remark <=> {_sql(role['remark'])}"
        )
        conditions.append((f"identity:{role['actor']}:role",
            f"EXISTS (SELECT 1 FROM mall4cloud_rbac.role WHERE ({candidate}) "
            f"AND NOT (role_id={role['roleId']} AND {expected}))"))

    for shop_key, shop_id in (("primary", plan["shops"]["primary"]),
                              ("foreign", plan["shops"]["foreign"])):
        conditions.append((f"shop:{shop_key}:missing-or-inactive",
            f"NOT EXISTS (SELECT 1 FROM mall4cloud_multishop.shop_detail WHERE shop_id={shop_id} AND shop_status=1)"))

    for permission, spec in PERMISSION_CATALOG.items():
        expected = " AND ".join((
            _eq("menu_id", spec["menuId"]),
            _eq("uri", spec["uri"]),
            _eq("method", spec["method"]),
        ))
        conditions.append((f"permission:{permission}",
            f"(SELECT COUNT(*) FROM mall4cloud_rbac.menu_permission WHERE permission={_sql(permission)} "
            f"AND biz_type={spec['bizType']})<>1 OR NOT EXISTS (SELECT 1 FROM mall4cloud_rbac.menu_permission "
            f"WHERE permission={_sql(permission)} AND biz_type={spec['bizType']} AND {expected})"))

    actor_ids = ",".join(actor["userId"] for actor in plan["context"]["actors"].values())
    role_ids = ",".join(role["roleId"] for role in plan["roles"])
    allowed_pairs = " OR ".join(
        f"(user_id={role['createUserId']} AND role_id={role['roleId']})" for role in plan["roles"]
    ) or "FALSE"
    conditions.append(("identity:unexpected-role-assignment",
        "EXISTS (SELECT 1 FROM mall4cloud_rbac.user_role WHERE "
        f"(user_id IN ({actor_ids}) OR role_id IN ({role_ids})) AND NOT ({allowed_pairs}))"))
    return conditions


def build_preflight_conflict_query(plan: Mapping[str, Any]) -> str:
    conditions = _record_conflict_conditions(plan)
    selects = [f"SELECT {_sql(label)} AS conflict WHERE ({condition})" for label, condition in conditions]
    return "\nUNION ALL\n".join(selects) + ";\n"


def _base_seed_where(values: Mapping[str, str]) -> str:
    demo_shop = values.get("MORROW_DEMO_SHOP_USERNAME", "morrow_demo_shop")
    test_shop = values.get("MORROW_TEST_SHOP_USERNAME", "morrow_shop2")
    platform = values.get("MORROW_PLATFORM_USERNAME", "morrow_platform")
    return (
        f"((sys_type=1 AND username IN ({_sql(demo_shop)},{_sql(test_shop)})) "
        f"OR (sys_type=2 AND username={_sql(platform)}))"
    )


def _seed_snapshot_select(values: Mapping[str, str]) -> str:
    base_where = _base_seed_where(values)
    protected = ",".join(str(role_id) for role_id in FORBIDDEN_SEED_ROLE_IDS)
    base_users = (
        "SELECT user_id FROM mall4cloud_auth.auth_account WHERE " + base_where
    )
    base_roles = (
        "SELECT ur.role_id FROM mall4cloud_rbac.user_role ur WHERE ur.user_id IN (" + base_users + ") "
        f"UNION SELECT role_id FROM mall4cloud_rbac.role WHERE role_id IN ({protected})"
    )
    return "\nUNION ALL\n".join((
        "SELECT 'seed_account' AS kind, CAST(JSON_ARRAY(CAST(uid AS CHAR),username,sys_type,"
        "CAST(user_id AS CHAR),CAST(tenant_id AS CHAR),status,is_admin) AS CHAR) AS row_data "
        "FROM mall4cloud_auth.auth_account WHERE " + base_where,
        "SELECT 'seed_user_role' AS kind, CAST(JSON_ARRAY(CAST(user_id AS CHAR),CAST(role_id AS CHAR)) AS CHAR) AS row_data "
        f"FROM mall4cloud_rbac.user_role WHERE user_id IN ({base_users}) OR role_id IN ({protected})",
        "SELECT 'seed_role' AS kind, CAST(JSON_ARRAY(CAST(role_id AS CHAR),role_name,remark,"
        "CAST(create_user_id AS CHAR),biz_type,CAST(tenant_id AS CHAR)) AS CHAR) AS row_data "
        f"FROM mall4cloud_rbac.role WHERE role_id IN ({base_roles})",
        "SELECT 'seed_role_menu' AS kind, CAST(JSON_ARRAY(CAST(rm.role_id AS CHAR),"
        "CAST(rm.menu_id AS CHAR),CAST(rm.menu_permission_id AS CHAR)) AS CHAR) AS row_data "
        "FROM mall4cloud_rbac.role_menu rm WHERE rm.role_id IN (" + base_roles + ")",
        "SELECT 'seed_permission' AS kind, CAST(JSON_ARRAY(CAST(rm.role_id AS CHAR),"
        "CAST(mp.menu_permission_id AS CHAR),mp.permission,mp.biz_type,mp.uri,mp.method) AS CHAR) AS row_data "
        "FROM mall4cloud_rbac.role_menu rm JOIN mall4cloud_rbac.menu_permission mp "
        "ON mp.menu_permission_id=rm.menu_permission_id WHERE rm.role_id IN (" + base_roles + ")",
    ))


def _snapshot_sql(table: str, select_sql: str) -> str:
    return (
        f"CREATE TEMPORARY TABLE {table} (kind VARCHAR(32) NOT NULL, fingerprint CHAR(64) NOT NULL, "
        "PRIMARY KEY(kind,fingerprint)) ENGINE=MEMORY "
        "DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_general_ci;\n"
        f"INSERT IGNORE INTO {table}(kind,fingerprint) "
        "SELECT kind,SHA2(row_data,256) FROM (" + select_sql + ") AS seed_snapshot;\n"
    )


def _business_insert_statements(plan: Mapping[str, Any], password_hashes: Mapping[str, str]) -> list[str]:
    statements: list[str] = []
    for name, actor in plan["context"]["actors"].items():
        marker = f"MDM1:{plan['datasetId']}:{name}"
        nickname = f"Morrow管理演示-{name}"
        password_hash = password_hashes[name]
        if actor["sysType"] == 1:
            statements.append(
                "INSERT IGNORE INTO mall4cloud_multishop.shop_user "
                "(shop_user_id,shop_id,nick_name,code,phone_num,has_account,status) "
                f"SELECT {actor['userId']},{actor['tenantId']},{_sql(nickname)},{_sql(marker)},NULL,1,1 "
                "FROM _morrow_mgmt_guard;"
            )
        elif actor["sysType"] == 2:
            statements.append(
                "INSERT IGNORE INTO mall4cloud_platform.sys_user "
                "(sys_user_id,nick_name,avatar,code,phone_num,has_account,status) "
                f"SELECT {actor['userId']},{_sql(nickname)},{_sql('')},{_sql(marker)},NULL,1,1 "
                "FROM _morrow_mgmt_guard;"
            )
        else:
            statements.append(
                "INSERT IGNORE INTO mall4cloud_user.user (user_id,nick_name,pic,status) "
                f"SELECT {actor['userId']},{_sql(marker)},NULL,1 FROM _morrow_mgmt_guard;"
            )
        tenant_sql = "NULL" if actor["tenantId"] is None else actor["tenantId"]
        statements.append(
            "INSERT IGNORE INTO mall4cloud_auth.auth_account "
            "(uid,username,password,create_ip,status,sys_type,user_id,tenant_id,is_admin) "
            f"SELECT {actor['uid']},{_sql(actor['principal'])},{_sql(password_hash)},{_sql('127.0.0.1')},1,"
            f"{actor['sysType']},{actor['userId']},{tenant_sql},0 FROM _morrow_mgmt_guard;"
        )
    for role in plan["roles"]:
        tenant_sql = "NULL" if role["tenantId"] is None else role["tenantId"]
        statements.append(
            "INSERT IGNORE INTO mall4cloud_rbac.role "
            "(role_id,role_name,remark,create_user_id,biz_type,tenant_id) "
            f"SELECT {role['roleId']},{_sql(role['roleName'])},{_sql(role['remark'])},"
            f"{role['createUserId']},{role['bizType']},{tenant_sql} FROM _morrow_mgmt_guard;"
        )

    for role in plan["roles"]:
        expected_permission_list = ",".join(_sql(permission) for permission in role["permissions"])
        statements.append(
            "DELETE rm FROM mall4cloud_rbac.role_menu rm "
            f"WHERE rm.role_id={role['roleId']} AND EXISTS (SELECT 1 FROM _morrow_mgmt_guard) "
            "AND NOT EXISTS (SELECT 1 FROM mall4cloud_rbac.menu_permission mp "
            "WHERE mp.menu_permission_id=rm.menu_permission_id AND mp.menu_id <=> rm.menu_id "
            f"AND mp.biz_type={role['bizType']} AND mp.permission IN ({expected_permission_list}));"
        )
        for permission in role["permissions"]:
            spec = PERMISSION_CATALOG[permission]
            statements.append(
                "INSERT IGNORE INTO mall4cloud_rbac.role_menu (role_id,menu_id,menu_permission_id) "
                f"SELECT {role['roleId']},mp.menu_id,mp.menu_permission_id "
                "FROM mall4cloud_rbac.menu_permission mp CROSS JOIN _morrow_mgmt_guard "
                f"WHERE mp.permission={_sql(permission)} AND mp.biz_type={spec['bizType']};"
            )
    for role in plan["roles"]:
        statements.append(
            "INSERT IGNORE INTO mall4cloud_rbac.user_role (user_id,role_id) "
            f"SELECT {role['createUserId']},{role['roleId']} FROM _morrow_mgmt_guard;"
        )
    return statements


def _postcondition(plan: Mapping[str, Any]) -> str:
    clauses: list[str] = []
    for name, actor in plan["context"]["actors"].items():
        marker = f"MDM1:{plan['datasetId']}:{name}"
        if actor["sysType"] == 1:
            clauses.append(
                f"EXISTS (SELECT 1 FROM mall4cloud_multishop.shop_user WHERE shop_user_id={actor['userId']} "
                f"AND shop_id={actor['tenantId']} AND code <=> {_sql(marker)} AND has_account=1 AND status=1)"
            )
        elif actor["sysType"] == 2:
            clauses.append(
                f"EXISTS (SELECT 1 FROM mall4cloud_platform.sys_user WHERE sys_user_id={actor['userId']} "
                f"AND code <=> {_sql(marker)} AND has_account=1 AND status=1)"
            )
        else:
            clauses.append(
                f"EXISTS (SELECT 1 FROM mall4cloud_user.user WHERE user_id={actor['userId']} "
                f"AND nick_name <=> {_sql(marker)} AND status=1)"
            )
        tenant_sql = "NULL" if actor["tenantId"] is None else actor["tenantId"]
        clauses.append(
            f"EXISTS (SELECT 1 FROM mall4cloud_auth.auth_account WHERE uid={actor['uid']} "
            f"AND username <=> {_sql(actor['principal'])} AND sys_type={actor['sysType']} "
            f"AND user_id={actor['userId']} AND tenant_id <=> {tenant_sql} AND is_admin=0 AND status=1)"
        )

    for role in plan["roles"]:
        tenant_sql = "NULL" if role["tenantId"] is None else role["tenantId"]
        clauses.append(
            f"EXISTS (SELECT 1 FROM mall4cloud_rbac.role WHERE role_id={role['roleId']} "
            f"AND role_name <=> {_sql(role['roleName'])} AND remark <=> {_sql(role['remark'])} "
            f"AND create_user_id={role['createUserId']} AND biz_type={role['bizType']} "
            f"AND tenant_id <=> {tenant_sql})"
        )
        permissions = role["permissions"]
        permission_list = ",".join(_sql(permission) for permission in permissions)
        clauses.append(
            f"(SELECT COUNT(*) FROM mall4cloud_rbac.role_menu WHERE role_id={role['roleId']})={len(permissions)}"
        )
        clauses.append(
            "(SELECT COUNT(*) FROM mall4cloud_rbac.role_menu rm "
            "JOIN mall4cloud_rbac.menu_permission mp ON mp.menu_permission_id=rm.menu_permission_id "
            f"AND rm.menu_id=mp.menu_id WHERE rm.role_id={role['roleId']} "
            f"AND mp.biz_type={role['bizType']} AND mp.permission IN ({permission_list}))={len(permissions)}"
        )

    all_user_ids = ",".join(actor["userId"] for actor in plan["context"]["actors"].values())
    all_role_ids = ",".join(role["roleId"] for role in plan["roles"])
    expected_pair_count = len(plan["roles"])
    clauses.append(
        "(SELECT COUNT(*) FROM mall4cloud_rbac.user_role WHERE "
        f"user_id IN ({all_user_ids}) OR role_id IN ({all_role_ids}))={expected_pair_count}"
    )
    for role in plan["roles"]:
        clauses.append(
            "EXISTS (SELECT 1 FROM mall4cloud_rbac.user_role "
            f"WHERE user_id={role['createUserId']} AND role_id={role['roleId']})"
        )
    return " AND ".join(f"({clause})" for clause in clauses)


def build_apply_sql(plan: Mapping[str, Any], values: Mapping[str, str],
                    password_hashes: Mapping[str, str]) -> str:
    conditions = _record_conflict_conditions(plan)
    no_conflicts = " AND ".join(f"NOT ({condition})" for _, condition in conditions)
    snapshot_query = _seed_snapshot_select(values)
    snapshot_same = (
        "@morrow_seed_before_count=@morrow_seed_after_count "
        "AND NOT EXISTS (SELECT 1 FROM _morrow_seed_before b LEFT JOIN _morrow_seed_after a "
        "ON a.kind=b.kind AND a.fingerprint=b.fingerprint WHERE a.kind IS NULL)"
    )
    lock_name = f"morrow-management-demo:{plan['datasetId']}"
    statements = [
        "SET NAMES utf8mb4 COLLATE utf8mb4_general_ci;",
        # The CLI connection has no default schema; temporary guard tables need one.
        # MySQL 8.0.16+ enforces CHECK constraints; the preflight rejects older servers.
        "USE mall4cloud_rbac;",
        f"SELECT GET_LOCK({_sql(lock_name)},20) INTO @morrow_mgmt_lock;",
        "START TRANSACTION;",
        _snapshot_sql("_morrow_seed_before", snapshot_query),
        "SELECT COUNT(*) INTO @morrow_seed_before_count FROM _morrow_seed_before;",
        "CREATE TEMPORARY TABLE _morrow_mgmt_guard (ok TINYINT NOT NULL CHECK(ok=1)) "
        "ENGINE=MEMORY DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_general_ci;",
        f"INSERT INTO _morrow_mgmt_guard(ok) VALUES (IF(COALESCE(@morrow_mgmt_lock,0)=1 AND ({no_conflicts}),1,0));",
        *_business_insert_statements(plan, password_hashes),
        _snapshot_sql("_morrow_seed_after", snapshot_query),
        "SELECT COUNT(*) INTO @morrow_seed_after_count FROM _morrow_seed_after;",
        "CREATE TEMPORARY TABLE _morrow_mgmt_verify (ok TINYINT NOT NULL CHECK(ok=1)) "
        "ENGINE=MEMORY DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_general_ci;",
        f"INSERT INTO _morrow_mgmt_verify(ok) VALUES (IF(({_postcondition(plan)}) AND ({snapshot_same}),1,0));",
        "SET @morrow_mgmt_commit = IF(EXISTS (SELECT 1 FROM _morrow_mgmt_verify WHERE ok=1),'COMMIT','ROLLBACK');",
        "PREPARE morrow_mgmt_commit_stmt FROM @morrow_mgmt_commit;",
        "EXECUTE morrow_mgmt_commit_stmt;",
        "DEALLOCATE PREPARE morrow_mgmt_commit_stmt;",
        "SELECT 'MANAGEMENT_DEMO_APPLY_OK' WHERE @morrow_mgmt_commit='COMMIT' "
        "AND EXISTS (SELECT 1 FROM _morrow_mgmt_verify WHERE ok=1);",
    ]
    return "\n".join(statement for statement in statements if statement) + "\n"


def _mysql_compose_args(root: Path) -> list[str]:
    return ["docker", "compose", "--env-file", str(root / ".env"), "-f",
            str(root / "infra/local/docker-compose.yml"), "exec", "-T", "mysql", "sh", "-c",
            'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql --default-character-set=utf8mb4 --raw --batch --skip-column-names -uroot']


def run_mysql(root: Path, sql: str, timeout: int = 120) -> str:
    try:
        result = subprocess.run(
            _mysql_compose_args(root),
            input="SET NAMES utf8mb4 COLLATE utf8mb4_general_ci;\n" + sql,
            capture_output=True, text=True,
            encoding="utf-8", errors="replace", timeout=timeout, cwd=root,
        )
    except (OSError, subprocess.TimeoutExpired) as exc:
        raise DatabaseCommandError("local MySQL command did not return a confirmed result") from exc
    if result.returncode != 0:
        error_match = re.search(r"ERROR\s+([0-9]+)\s+\(([0-9A-Z]+)\)", result.stderr)
        suffix = f"; MySQL {error_match.group(1)} ({error_match.group(2)})" if error_match else ""
        raise DatabaseCommandError(f"local MySQL command failed with exit code {result.returncode}{suffix}")
    return result.stdout


def parse_preflight_records(output: str) -> list[dict[str, Any]]:
    records: list[dict[str, Any]] = []
    for line in output.splitlines():
        if not line.strip():
            continue
        parts = line.split("\t", 2)
        if len(parts) != 3:
            raise PreparationError("local MySQL preflight returned an invalid row")
        try:
            payload = json.loads(parts[2])
        except json.JSONDecodeError as exc:
            raise PreparationError("local MySQL preflight returned invalid JSON") from exc
        records.append({"kind": parts[0], "actor": parts[1], "record": payload})
    return records


def _write_json_atomic(path: Path, value: Mapping[str, Any]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    fd, temp_name = tempfile.mkstemp(prefix=path.name + ".", suffix=".tmp", dir=path.parent)
    try:
        with os.fdopen(fd, "w", encoding="utf-8", newline="\n") as stream:
            json.dump(value, stream, ensure_ascii=False, indent=2)
            stream.write("\n")
            stream.flush()
            os.fsync(stream.fileno())
        os.replace(temp_name, path)
    except Exception:
        try:
            os.unlink(temp_name)
        except OSError:
            pass
        raise


def _utc_now() -> str:
    return dt.datetime.now(dt.timezone.utc).isoformat(timespec="seconds").replace("+00:00", "Z")


def _plan_summary(plan: Mapping[str, Any]) -> dict[str, Any]:
    context = plan["context"]
    return {
        "mode": "PLAN_ONLY",
        "datasetId": context["datasetId"],
        "gateway": context["gateway"],
        "shops": context["shops"],
        "actors": {
            name: {
                "sysType": actor["sysType"],
                "tenantId": actor["tenantId"],
                "roleIds": actor["roleIds"],
                "permissions": list(ACTOR_CONFIG[name]["rolePermissions"]),
            }
            for name, actor in context["actors"].items()
        },
        "applyRequiresExplicitFlag": "--apply",
        "contextWritten": False,
    }


def _check_existing_context(path: Path, context: Mapping[str, Any]) -> None:
    if not path.exists():
        return
    existing = load_context(path)
    stable_fields = ("schemaVersion", "datasetId", "gateway", "shops", "actors")
    if any(existing.get(field) != context.get(field) for field in stable_fields):
        raise PreparationError("existing management context belongs to a different dataset or identity plan")


def _validate_password(actor_name: str, actor: Mapping[str, Any], password: str) -> None:
    sys_type = int(actor["sysType"])
    if sys_type == 1:
        if not re.fullmatch(r"[A-Za-z0-9_]{4,16}", password) or password.isdigit():
            raise PreparationError(f"{actor_name} password does not meet the merchant password rule")
    elif sys_type == 2:
        if not 6 <= len(password) <= 16:
            raise PreparationError(f"{actor_name} password does not meet the platform password rule")
    else:
        if not 6 <= len(password) <= 20 or password == actor["principal"]:
            raise PreparationError("consumerOwner password does not meet the consumer password rule")
        classes = sum((
            bool(re.search(r"[A-Z]", password)),
            bool(re.search(r"[a-z]", password)),
            bool(re.search(r"[0-9]", password)),
            bool(re.search(r"[^A-Za-z0-9]", password)),
        ))
        if classes < 2:
            raise PreparationError("consumerOwner password does not meet the consumer password rule")


def _hash_password(password: str) -> str:
    try:
        import bcrypt
    except ImportError as exc:
        raise PreparationError("install infra/local/requirements.txt to prepare BCrypt hashes") from exc
    try:
        return bcrypt.hashpw(password.encode("utf-8"), bcrypt.gensalt(rounds=10)).decode("ascii")
    except Exception as exc:
        raise PreparationError("could not create a BCrypt hash") from exc


def _matches_password(password: str, stored_hash: str) -> bool:
    try:
        import bcrypt
    except ImportError as exc:
        raise PreparationError("install infra/local/requirements.txt to verify existing BCrypt credentials") from exc
    try:
        return bcrypt.checkpw(password.encode("utf-8"), stored_hash.encode("ascii"))
    except (TypeError, ValueError, UnicodeError):
        return False


def apply_plan(plan: Mapping[str, Any], values: Mapping[str, str], *, root: Path = ROOT,
               sql_runner: Callable[[Path, str], str] = run_mysql,
               password_resolver: Callable[[Mapping[str, Any]], str] = resolve_password,
               password_hasher: Callable[[str], str] = _hash_password,
               password_verifier: Callable[[str, str], bool] = _matches_password,
               context_path: Path | None = None,
               journal_path: Path | None = None) -> None:
    """Apply once-per-dataset identities; injectable dependencies support offline tests."""
    context_file = context_path or (root / "infra/local/.runtime/management-demo-context.json")
    journal_file = journal_path or (root / "infra/local/.runtime/management-demo-prepare-state.json")
    journal: dict[str, Any] = {
        "schemaVersion": 1,
        "datasetId": plan["datasetId"],
        "phase": "PLAN_VALIDATED",
        "startedAt": _utc_now(),
        "shops": plan["context"]["shops"],
        "actorIds": {
            name: {"userId": actor["userId"], "uid": actor["uid"], "roleIds": actor["roleIds"]}
            for name, actor in plan["context"]["actors"].items()
        },
        "recovery": "Rerun with the same dataset and identity configuration; inserts are guarded and idempotent.",
    }

    def save_journal(phase: str, **extra: Any) -> None:
        journal["phase"] = phase
        journal["updatedAt"] = _utc_now()
        journal.update(extra)
        _write_json_atomic(journal_file, journal)

    save_journal("PLAN_VALIDATED")
    if not (root / ".env").is_file():
        save_journal("BLOCKED_MISSING_LOCAL_ENV", recovery="Copy .env.example to ignored .env and set the six management-demo password variables.")
        raise PreparationError("--apply requires the ignored repository .env file")
    try:
        _check_existing_context(context_file, plan["context"])
    except Exception as exc:
        save_journal("CONTEXT_CONFLICT", errorType=type(exc).__name__,
                     recovery="Keep the existing context. Reconcile the local dataset configuration before retrying.")
        raise PreparationError("existing context cannot be safely reused; inspect the retained journal") from exc

    hashes: dict[str, str] = {}
    passwords: dict[str, str] = {}
    try:
        for name, actor in plan["context"]["actors"].items():
            password = password_resolver(actor)
            _validate_password(name, actor, password)
            passwords[name] = password
            hashes[name] = password_hasher(password)
    except Exception as exc:
        save_journal("BLOCKED_CREDENTIALS", errorType=type(exc).__name__,
                     recovery="Set only the named synthetic-account password variables in the ignored local .env, then rerun --apply.")
        if isinstance(exc, PreparationError):
            raise
        raise PreparationError("local management-demo credentials are incomplete or invalid; inspect variable names in the retained journal") from exc

    try:
        try:
            preflight_output = sql_runner(root, build_preflight_query(plan))
        except Exception as exc:
            save_journal("PREFLIGHT_FAILED", errorType=type(exc).__name__,
                         recovery="No write transaction was started. Restore local MySQL availability and rerun the same --apply plan.")
            if isinstance(exc, PreparationError):
                raise
            raise PreparationError("read-only MySQL preflight failed; no identity writes were started") from exc
        preflight = parse_preflight_records(preflight_output)
        conflicts = validate_preflight_records(plan, preflight)
        if conflicts:
            save_journal("PREFLIGHT_REJECTED", conflicts=conflicts,
                         recovery="No write transaction was started. Resolve only the reported identity or permission collision, then rerun.")
            raise PreparationError("preflight rejected the identity plan: " + ", ".join(conflicts))
        # Existing owned accounts retain their original BCrypt hash. Confirm the
        # current local credential can actually log in before publishing READY.
        credential_conflicts: list[str] = []
        for record in preflight:
            if record.get("kind") != "auth_account":
                continue
            name = str(record["actor"])
            stored_hash = record["record"].get("passwordHash")
            if not isinstance(stored_hash, str) or not password_verifier(passwords[name], stored_hash):
                credential_conflicts.append(f"identity:{name}:credential-mismatch")
        passwords.clear()
        if credential_conflicts:
            save_journal("PREFLIGHT_REJECTED", conflicts=credential_conflicts,
                         recovery="No write transaction was started. Restore the original synthetic-account credentials or explicitly reconcile only the owned account, then rerun the same plan.")
            raise PreparationError("existing management-demo credentials do not match the local environment; owned credentials were not reset")
        save_journal("APPLYING", protectedSeedRoles=list(FORBIDDEN_SEED_ROLE_IDS))
        result = sql_runner(root, build_apply_sql(plan, values, hashes))
        if "MANAGEMENT_DEMO_APPLY_OK" not in result.split():
            save_journal("APPLY_OUTCOME_UNKNOWN", recovery="Do not create another dataset. Rerun the same --apply plan to recover deterministic identities, then inspect the retained journal.")
            raise PreparationError("MySQL did not confirm the guarded transaction; preserve the dataset and rerun the same plan to recover")
    except PreparationError:
        if journal.get("phase") == "APPLYING":
            save_journal("APPLY_OUTCOME_UNKNOWN", recovery="Do not create another dataset. Rerun the same --apply plan; inspect MySQL state before any manual repair.")
        raise
    except Exception as exc:
        save_journal("APPLY_OUTCOME_UNKNOWN", errorType=type(exc).__name__,
                     recovery="Do not create another dataset. Rerun the same --apply plan; inspect MySQL state before any manual repair.")
        raise PreparationError("management demo preparation did not complete; consult the retained .runtime journal") from exc

    save_journal("DATABASE_COMMITTED_CONTEXT_PENDING",
                 seedAuthorizationSnapshot="verified-in-transaction",
                 recovery="Database identities committed. Rerun the same --apply plan to atomically restore the generated context.")
    try:
        _write_json_atomic(context_file, plan["context"])
        load_context(context_file)
    except Exception as exc:
        save_journal("DATABASE_COMMITTED_CONTEXT_PENDING", contextWriteError=type(exc).__name__,
                     recovery="Database identities committed. Rerun the same --apply plan; it reuses owned rows and restores the context without resetting seed accounts.")
        raise PreparationError("database committed but the shared context was not confirmed; rerun the same --apply plan") from exc
    save_journal("READY", contextPath=str(context_file.relative_to(root)),
                 seedAuthorizationSnapshot="unchanged", completedAt=_utc_now())


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--plan", action="store_true", help="print a read-only plan (the default)")
    mode.add_argument("--apply", action="store_true", help="create/reuse identities and exact roles in local MySQL")
    args = parser.parse_args(argv)
    try:
        values = read_config_values()
        plan = build_plan(values)
        if not args.apply:
            print(json.dumps(_plan_summary(plan), ensure_ascii=False, indent=2))
            print("PLAN ONLY: no database, .env, or shared context was changed.")
            return 0
        apply_plan(plan, values)
        print(f"READY: management demo context written to {CONTEXT_PATH.relative_to(ROOT)}")
        print("The context contains identity metadata only; passwords remain in the ignored local .env.")
        return 0
    except PreparationError as exc:
        print(f"NOT READY: {exc}", file=sys.stderr)
        return 2
    except Exception as exc:
        print(f"NOT READY: preparation stopped safely ({type(exc).__name__}); inspect the .runtime recovery journal if present.", file=sys.stderr)
        return 2


if __name__ == "__main__":
    raise SystemExit(main())
