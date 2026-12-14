#!/usr/bin/env python3
"""Read-only preflight for the Morrow migration chain, especially 620 -> 670.

Default mode inspects local migration sources only. Live mode uses read-only
SELECTs through the already-running, explicitly named Compose MySQL service.
It never invokes a migration runner and never issues DML or DDL.
READY denotes a 620 source. VERIFIED denotes an already applied 670 target;
never replay the upgrade against a VERIFIED database.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import re
import subprocess
import sys
from pathlib import Path
from typing import Any


TARGET_SOURCE_ORDER = 620
TARGET_ORDER = 670
TARGET_MIGRATIONS = {
    630: "20261211_leaf_allocator_watermarks.sql",
    640: "20261211_staff_contract_versions.sql",
    650: "20261211_order_address_owner_repair.sql",
    660: "20261212_staff_code_uniqueness.sql",
    670: "20261212_frozen_contract_completion.sql",
}
LEAF_TAGS = {
    "mall4cloud-auth-account": ("mall4cloud_auth", "auth_account", "uid"),
    "mall4cloud-user": ("mall4cloud_user", "user", "user_id"),
    "mall4cloud-multishop-user": ("mall4cloud_multishop", "shop_user", "shop_user_id"),
    "mall4cloud-platform-user": ("mall4cloud_platform", "sys_user", "sys_user_id"),
    "mall4cloud-shop-detail": ("mall4cloud_multishop", "shop_detail", "shop_id"),
    "mall4cloud-shop-application": ("mall4cloud_multishop", "morrow_shop_application", "application_id"),
    "mall4cloud-order": ("mall4cloud_order", "order", "order_id"),
    "mall4cloud-order-aftersale": ("mall4cloud_order", "order_aftersale", "aftersale_id"),
    "mall4cloud-consumer-review": ("mall4cloud_product", "consumer_review", "review_id"),
    "mall4cloud-shop-return-address": ("mall4cloud_multishop", "shop_return_address", "addr_id"),
    "mall4cloud-marketing-coupon": ("mall4cloud_multishop", "morrow_marketing_coupon", "coupon_id"),
    "mall4cloud-marketing-coupon-instance": ("mall4cloud_multishop", "morrow_marketing_coupon_instance", "coupon_instance_id"),
    "mall4cloud-marketing-activity": ("mall4cloud_multishop", "morrow_marketing_activity", "activity_id"),
    "mall4cloud-exchange-product": ("mall4cloud_product", "morrow_exchange_product", "exchange_product_id"),
}


def sha256(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def load_registry(root: Path, registry_path: Path | None = None) -> dict[str, Any]:
    path = registry_path or root / "infra/local/migration-registry.json"
    value = json.loads(path.read_text(encoding="utf-8"))
    if not isinstance(value, dict) or not isinstance(value.get("migrations"), list):
        raise ValueError("Migration registry has an invalid shape.")
    return value


def validate_registry(root: Path, registry: dict[str, Any]) -> dict[str, Any]:
    entries = registry["migrations"]
    ids = [entry.get("id") for entry in entries]
    orders = [entry.get("order") for entry in entries]
    issues: list[dict[str, str]] = []
    if len(ids) != len(set(ids)):
        issues.append({"code": "DUPLICATE_MIGRATION_ID", "detail": "registry contains duplicate IDs"})
    if len(orders) != len(set(orders)):
        issues.append({"code": "DUPLICATE_MIGRATION_ORDER", "detail": "registry contains duplicate order values"})
    if orders != sorted(orders):
        issues.append({"code": "MIGRATION_ORDER_CHANGED", "detail": "registry entries are not in ascending order"})
    for entry in entries:
        if not isinstance(entry.get("order"), int) or not re.fullmatch(r"[A-Za-z0-9_.-]+\.sql", str(entry.get("id", ""))):
            issues.append({"code": "INVALID_REGISTRY_ENTRY", "detail": "invalid migration order or filename"})
    migration_dir = root / "database/migrations"
    expected_files = set(ids) | {str(registry.get("historyMigration", ""))}
    actual_files = {p.name for p in migration_dir.glob("*.sql")}
    for name in sorted(expected_files - actual_files):
        issues.append({"code": "REGISTERED_FILE_MISSING", "detail": name})
    for name in sorted(actual_files - expected_files):
        issues.append({"code": "UNREGISTERED_FILE", "detail": name})
    digests = {
        entry["id"]: sha256(migration_dir / entry["id"])
        for entry in entries if (migration_dir / str(entry.get("id"))).is_file()
    }
    history_migration = str(registry.get("historyMigration", ""))
    if history_migration and (migration_dir / history_migration).is_file():
        digests[history_migration] = sha256(migration_dir / history_migration)
    expected = [TARGET_MIGRATIONS[o] for o in TARGET_MIGRATIONS]
    by_order = {entry.get("order"): entry.get("id") for entry in entries}
    for order, name in TARGET_MIGRATIONS.items():
        if by_order.get(order) != name:
            issues.append({"code": "TARGET_REGISTRY_MAPPING_MISMATCH", "detail": str(order)})
    return {
        "valid": not issues,
        "issues": issues,
        "migrationCount": len(entries),
        "registeredFiles": len(expected_files & actual_files),
        "sha256": digests,
        "targetSequence": expected,
    }


def compare_history(registry: dict[str, Any], digests: dict[str, str], history_rows: list[dict[str, Any]]) -> dict[str, Any]:
    entries = registry["migrations"]
    order_by_id = {entry["id"]: int(entry["order"]) for entry in entries}
    seen: set[str] = set()
    issues: list[dict[str, str]] = []
    rows_by_id: dict[str, dict[str, Any]] = {}
    for row in history_rows:
        name = str(row.get("migration_id", ""))
        if name in seen:
            issues.append({"code": "DUPLICATE_HISTORY_ID", "detail": name})
        seen.add(name)
        rows_by_id[name] = row
        if name not in order_by_id:
            if name == registry.get("historyMigration"):
                expected = digests.get(name)
                actual = str(row.get("checksum_sha256", ""))
                if expected is None or actual.lower() != expected.lower():
                    issues.append({"code": "APPLIED_CHECKSUM_MISMATCH", "detail": name})
            else:
                issues.append({"code": "UNREGISTERED_HISTORY_ID", "detail": name})
            continue
        expected = digests.get(name)
        actual = str(row.get("checksum_sha256", ""))
        if expected is None or actual.lower() != expected.lower():
            issues.append({"code": "APPLIED_CHECKSUM_MISMATCH", "detail": name})
    applied = [row for row in history_rows if row.get("migration_id") in order_by_id]
    applied_in_db_order = sorted(applied, key=lambda row: str(row.get("applied_at_utc", "")))
    observed_orders = [order_by_id[row["migration_id"]] for row in applied_in_db_order]
    if observed_orders != sorted(observed_orders):
        issues.append({"code": "APPLIED_ORDER_CONFLICT", "detail": "database application order differs from registry"})
    applied_orders = [order_by_id[row["migration_id"]] for row in applied]
    latest = max(applied_orders, default=None)
    if latest is not None and (
        registry.get("historyMigration") not in rows_by_id
        or any(order < latest and name not in rows_by_id for name, order in order_by_id.items())
    ):
        issues.append({"code": "HISTORY_GAP", "detail": "an earlier migration is absent before a later applied migration"})
    states = []
    for entry in entries:
        name, order = entry["id"], int(entry["order"])
        if name in rows_by_id:
            row = rows_by_id[name]
            state = "APPLIED" if str(row.get("checksum_sha256", "")).lower() == str(digests.get(name, "")).lower() else "CONFLICT"
        else:
            state = "PENDING"
        states.append({"order": order, "id": name, "state": state})
    history_name = str(registry.get("historyMigration", ""))
    if history_name:
        row = rows_by_id.get(history_name)
        states.insert(0, {"order": 0, "id": history_name,
                          "state": "PENDING" if row is None else
                          "APPLIED" if str(row.get("checksum_sha256", "")).lower() == str(digests.get(history_name, "")).lower() else "CONFLICT"})
    return {
        "historyAvailable": True,
        "latestAppliedOrder": latest,
        "latestAppliedId": next((e["id"] for e in entries if int(e["order"]) == latest), None),
        "states": states,
        "issues": issues,
    }


def _table(snapshot: dict[str, Any], schema: str, table: str) -> bool:
    return f"{schema}.{table}" in set(snapshot.get("tables", []))


def _columns(snapshot: dict[str, Any], schema: str, table: str) -> set[str]:
    return set(snapshot.get("columns", {}).get(f"{schema}.{table}", []))


def _normalize_check(expression: str) -> str:
    # MySQL 8.0 emits character-set introducers and sometimes backslash-quoted
    # enum literals in information_schema. Preserve literal contents and case.
    token = re.compile(
        r"\b_utf8mb4\s*(?P<escape>\\?)'(?P<enum>[A-Za-z0-9_]+)(?P=escape)'"
        r"|'(?:''|[^'])*'|`[A-Za-z_0-9]+`|[A-Za-z_0-9]+|\S", re.I)
    parts = []
    for match in token.finditer(expression):
        text = match.group()
        if match.group("enum") is not None:
            text = "'" + match.group("enum") + "'"
        elif not text.startswith("'"):
            text = text.strip("`").lower()
        parts.append(text)
    value = " ".join(parts)
    while value.startswith("(") and value.endswith(")"):
        depth, quote, wraps_all = 0, None, True
        for index, char in enumerate(value):
            if quote:
                if char == quote: quote = None
            elif char in "'\"": quote = char
            elif char == "(": depth += 1
            elif char == ")":
                depth -= 1
                if depth == 0 and index != len(value) - 1:
                    wraps_all = False
                    break
        if wraps_all and depth == 0:
            value = value[1:-1].strip()
        else:
            break
    # Flatten only the two individually wrapped predicates of a nullable
    # enum on the same column. Never strip arbitrary boolean grouping.
    nullable_enum = re.fullmatch(
        r"\( (\w+) is null \) or \( \1 in \( ('[A-Za-z0-9_]+'(?: , '[A-Za-z0-9_]+')*) \) \)", value)
    if nullable_enum:
        column, choices = nullable_enum.groups()
        value = f"{column} is null or {column} in ( {choices} )"
    return value


def evaluate_630(snapshot: dict[str, Any]) -> dict[str, Any]:
    leaf = snapshot.get("leaf", {})
    rows = []
    missing = []
    low = []
    for tag, (schema, table, key) in LEAF_TAGS.items():
        item = leaf.get(tag)
        if not _table(snapshot, schema, table) or key not in _columns(snapshot, schema, table) or not isinstance(item, dict):
            missing.append(tag)
            continue
        if item.get("allocatorTagPresent") is False:
            missing.append(tag)
            continue
        actual_max = item.get("businessMaxId") or 0
        watermark = item.get("maxId")
        needed = int(actual_max) + 1
        safe = isinstance(watermark, int) and watermark >= needed
        if not safe:
            low.append(tag)
        rows.append({"tag": tag, "businessMaxId": int(actual_max), "watermark": watermark,
                     "requiredMinimum": needed, "safeWithoutLowering": safe})
    return {"state": "BLOCKED" if missing else "READY_WITH_WATERMARK_UPDATES" if low else "READY",
            "missingSources": missing, "belowRequired": low, "tags": rows,
            "nonLoweringGuaranteedBySql": "GREATEST(max_id, business_max_id + 1)"}


def evaluate_640(snapshot: dict[str, Any]) -> dict[str, Any]:
    def audit_shape(schema: str) -> bool:
        table = "morrow_staff_audit"
        key = f"{schema}.{table}"
        required_columns = {"audit_id", "employee_id", "actor_id", "action", "version", "created_at"}
        if not _table(snapshot, schema, table) or not required_columns <= _columns(snapshot, schema, table):
            return False
        definitions = snapshot.get("columnDefinitions", {}).get(key, {})
        expected_types = {"audit_id": "bigint", "employee_id": "bigint", "actor_id": "bigint",
                          "action": "varchar(24)", "version": "int", "created_at": "datetime(3)"}
        for name, expected_type in expected_types.items():
            actual = definitions.get(name)
            if actual is not None and (actual.get("type") != expected_type or actual.get("nullable") is not False):
                return False
        indexes = snapshot.get("indexes", {}).get(key, {})
        primary_ok = indexes.get("PRIMARY", {}).get("columns") == ["audit_id"] and indexes.get("PRIMARY", {}).get("unique") is True
        lookup_ok = indexes.get("idx_staff_audit", {}).get("columns") == ["employee_id", "audit_id"] and indexes.get("idx_staff_audit", {}).get("unique") is False
        return primary_ok and lookup_ok
    required = [
        audit_shape("mall4cloud_multishop"),
        audit_shape("mall4cloud_platform"),
        "version" in _columns(snapshot, "mall4cloud_multishop", "shop_user"),
        "version" in _columns(snapshot, "mall4cloud_platform", "sys_user"),
    ]
    for schema, table in (("mall4cloud_multishop", "shop_user"), ("mall4cloud_platform", "sys_user")):
        definition = snapshot.get("columnDefinitions", {}).get(f"{schema}.{table}", {}).get("version")
        if definition is not None and (definition.get("type") != "int" or definition.get("nullable") is not False or definition.get("default") != "1"):
            required[2 if table == "shop_user" else 3] = False
    permissions = snapshot.get("staffPermissionPairs")
    expected_permissions = {
        "1:m-staff:read", "1:m-staff:write", "1:m-staff:delete", "1:employee:account",
        "2:p-staff:read", "2:p-staff:write", "2:p-staff:delete", "2:employee:account",
    }
    permissions_ok = permissions is not None and expected_permissions <= set(permissions)
    expected_permission_routes = {
        "1:m-staff:read": ("/mall4cloud_multishop/m/shop_user", "1"),
        "1:m-staff:write": ("/mall4cloud_multishop/m/shop_user", "3"),
        "1:m-staff:delete": ("/mall4cloud_multishop/m/shop_user", "4"),
        "1:employee:account": ("/mall4cloud_multishop/m/shop_user", "3"),
        "2:p-staff:read": ("/mall4cloud_platform/sys_user", "1"),
        "2:p-staff:write": ("/mall4cloud_platform/sys_user", "3"),
        "2:p-staff:delete": ("/mall4cloud_platform/sys_user", "4"),
        "2:employee:account": ("/mall4cloud_platform/sys_user", "3"),
    }
    observed_routes = snapshot.get("staffPermissionRoutes", {})
    route_conflicts = sorted(key for key, values in observed_routes.items()
                             if key in expected_permission_routes and any(tuple(value) != expected_permission_routes[key] for value in values))
    source_menus = set(snapshot.get("staffSourceMenus", []))
    expected_menus = {"1:morrow:business:1", "2:morrow:business:2"}
    menus_ok = expected_menus <= source_menus
    present = sum(required) + int(permissions_ok)
    if present == 0:
        state = "PENDING"
    elif present == 5:
        state = "COMPLETE_SHAPE_UNRECORDED"
    else:
        state = "PARTIAL_SCHEMA_BLOCKER"
    if route_conflicts:
        state = "BLOCKED_PERMISSION_CONFLICT"
    elif not menus_ok and state != "PARTIAL_SCHEMA_BLOCKER":
        state = "BLOCKED_SOURCE_MENU"
    return {"state": state, "auditTables": required[:2], "versionColumns": required[2:4],
            "requiredPermissionPairs": sorted(expected_permissions),
            "observedPermissionPairs": sorted(permissions or []),
            "permissionRouteConflicts": route_conflicts,
            "requiredSourceMenus": sorted(expected_menus), "observedSourceMenus": sorted(source_menus),
            "sourceMenusPresent": menus_ok,
            "warning": "CREATE TABLE / ADD COLUMN statements are not safe to replay after partial execution"}


def evaluate_650(snapshot: dict[str, Any]) -> dict[str, Any]:
    counts = snapshot.get("addressOwner", {})
    if not _table(snapshot, "mall4cloud_order", "order_addr") or not {"order_addr_id", "user_id"} <= _columns(snapshot, "mall4cloud_order", "order_addr"):
        return {"state": "BLOCKED", "reason": "order_addr owner/source columns unavailable"}
    if not _table(snapshot, "mall4cloud_order", "order") or not {"order_addr_id", "user_id"} <= _columns(snapshot, "mall4cloud_order", "order"):
        return {"state": "BLOCKED", "reason": "order owner/source columns unavailable"}
    ambiguous = int(counts.get("multipleOwners", 0))
    unique_missing = int(counts.get("missingOwnerUniqueOrder", 0))
    no_order = int(counts.get("noLinkedOrder", 0))
    return {"state": "READY_WITH_MANUAL_CONFLICTS" if ambiguous or no_order else "READY",
            "missingOwnerUniqueOrder": unique_missing, "multipleOwners": ambiguous,
            "noLinkedOrder": no_order,
            "migrationEffect": "fills NULL owner only when all linked orders identify one owner; leaves other rows unchanged"}


def evaluate_660(snapshot: dict[str, Any]) -> dict[str, Any]:
    duplicate_shop = int(snapshot.get("duplicateShopStaffCodes", 0))
    duplicate_platform = int(snapshot.get("duplicatePlatformStaffCodes", 0))
    index_state = snapshot.get("staffCodeIndexes", {})
    duplicates = duplicate_shop + duplicate_platform
    if duplicates:
        state = "BLOCKED_DUPLICATE_CODES"
    elif index_state.get("shop") == "exact" and index_state.get("platform") == "exact":
        state = "COMPLETE_SHAPE_UNRECORDED"
    elif index_state.get("shop") == "conflict" or index_state.get("platform") == "conflict":
        state = "BLOCKED_INDEX_CONFLICT"
    elif index_state.get("shop") == "exact" or index_state.get("platform") == "exact":
        state = "PARTIAL_SCHEMA_BLOCKER"
    else:
        state = "READY"
    if snapshot.get("staffCodeSourcesReady") is False and not duplicates:
        state = "BLOCKED_SOURCE_COLUMNS"
    return {"state": state, "duplicateShopCodes": duplicate_shop,
            "duplicatePlatformCodes": duplicate_platform, "indexes": index_state,
            "uniqueDefinitions": {"shop_user": ["shop_id", "code"], "sys_user": ["code"]}}


def split_sql_top_level(body: str) -> list[str]:
    result, start, depth = [], 0, 0
    quote = None
    escaped = False
    for i, char in enumerate(body):
        if quote:
            if escaped:
                escaped = False
            elif char == "\\":
                escaped = True
            elif char == quote:
                quote = None
            continue
        if char in "'\"`":
            quote = char
        elif char == "(":
            depth += 1
        elif char == ")":
            depth -= 1
        elif char == "," and depth == 0:
            result.append(body[start:i].strip())
            start = i + 1
    tail = body[start:].strip()
    if tail:
        result.append(tail)
    return result


def parse_create_tables(sql: str) -> list[dict[str, Any]]:
    current_schema = None
    results = []
    statement_start = 0
    use_rx = re.compile(r"\bUSE\s+`?([A-Za-z0-9_]+)`?\s*;", re.I)
    create_rx = re.compile(r"\bCREATE\s+TABLE\s+(?:IF\s+NOT\s+EXISTS\s+)?(?:(`?[A-Za-z0-9_]+`?)\s*\.\s*)?`?([A-Za-z0-9_]+)`?", re.I)
    for match in create_rx.finditer(sql):
        for use in use_rx.finditer(sql, statement_start, match.start()):
            current_schema = use.group(1).strip("`")
        statement_start = match.start()
        after = match.end()
        remainder = sql[after:]
        like = re.match(r"\s+LIKE\s+(?:(`?[\w]+`?)\s*\.\s*)?`?([\w]+)`?", remainder, re.I)
        schema = (match.group(1).strip("`") if match.group(1) else current_schema)
        table = match.group(2)
        if like:
            source_schema = like.group(1).strip("`") if like.group(1) else current_schema
            results.append({"schema": schema, "table": table, "like": f"{source_schema}.{like.group(2)}", "columns": [], "indexes": {}, "options": {}})
            continue
        open_pos = after + len(remainder) - len(remainder.lstrip())
        if open_pos >= len(sql) or sql[open_pos] != "(":
            continue
        depth, quote, escaped, close_pos = 0, None, False, None
        for pos in range(open_pos, len(sql)):
            ch = sql[pos]
            if quote:
                if escaped: escaped = False
                elif ch == "\\": escaped = True
                elif ch == quote: quote = None
                continue
            if ch in "'\"`": quote = ch
            elif ch == "(": depth += 1
            elif ch == ")":
                depth -= 1
                if depth == 0:
                    close_pos = pos
                    break
        if close_pos is None:
            continue
        statement_end = sql.find(";", close_pos)
        option_text = sql[close_pos + 1: statement_end if statement_end >= 0 else len(sql)]
        options = {}
        engine_match = re.search(r"\bENGINE\s*=\s*([A-Za-z0-9_]+)", option_text, re.I)
        charset_match = re.search(r"\b(?:DEFAULT\s+)?(?:CHARSET|CHARACTER\s+SET)\s*=\s*([A-Za-z0-9_]+)", option_text, re.I)
        if engine_match: options["engine"] = engine_match.group(1).lower()
        if charset_match: options["charset"] = charset_match.group(1).lower()
        columns, column_defs, indexes, constraints, constraint_defs = [], {}, {}, [], {}
        for part in split_sql_top_level(sql[open_pos + 1:close_pos]):
            token = re.match(r"\s*`?([A-Za-z0-9_]+)`?\s+", part)
            if not token: continue
            name, rest = token.group(1), part[token.end():].strip()
            upper = part.strip().upper()
            if upper.startswith("PRIMARY KEY"):
                index_name = "PRIMARY"
                unique = True
            elif upper.startswith("UNIQUE KEY") or upper.startswith("UNIQUE INDEX"):
                nm = re.match(r"UNIQUE\s+(?:KEY|INDEX)\s+`?([A-Za-z0-9_]+)`?", part.strip(), re.I)
                if not nm: continue
                index_name, unique = nm.group(1), True
            elif upper.startswith("KEY") or upper.startswith("INDEX"):
                nm = re.match(r"(?:KEY|INDEX)\s+`?([A-Za-z0-9_]+)`?", part.strip(), re.I)
                if not nm: continue
                index_name, unique = nm.group(1), False
            elif upper.startswith("CONSTRAINT"):
                nm = re.match(r"CONSTRAINT\s+`?([A-Za-z0-9_]+)`?", part.strip(), re.I)
                if nm and re.search(r"\bCHECK\s*\(", part, re.I):
                    constraints.append(nm.group(1))
                    check_match = re.search(r"\bCHECK\s*\((.*)\)\s*$", part.strip(), re.I | re.S)
                    if check_match:
                        constraint_defs[nm.group(1)] = _normalize_check(check_match.group(1))
                continue
            else:
                columns.append(name)
                type_match = re.match(r"([A-Za-z]+(?:\s*\([^)]*\))?(?:\s+UNSIGNED)?)", rest, re.I)
                if type_match:
                    default_value = None
                    check_default = False
                    default_match = re.search(r"\bDEFAULT\s*", rest, re.I)
                    if default_match:
                        default_tail = rest[default_match.end():].lstrip()
                        if default_tail.startswith("("):
                            depth, quote, close = 0, None, None
                            for position, character in enumerate(default_tail):
                                if quote:
                                    if character == quote: quote = None
                                elif character in "'\"": quote = character
                                elif character == "(": depth += 1
                                elif character == ")":
                                    depth -= 1
                                    if depth == 0:
                                        close = position
                                        break
                            literal = default_tail[1:close].strip() if close is not None else ""
                        elif default_tail.startswith("'"):
                            end_quote = default_tail.find("'", 1)
                            literal = default_tail[1:end_quote] if end_quote > 0 else ""
                        else:
                            literal = default_tail.split(None, 1)[0].rstrip(",")
                        if re.fullmatch(r"[-+]?[0-9]+(?:\.[0-9]+)?", literal) or literal.upper() == "NULL" or default_tail.startswith("'"):
                            default_value = literal
                            check_default = True
                    column_defs[name] = {
                        "type": re.sub(r"\s+", " ", type_match.group(1).strip()).lower(),
                        "nullable": not bool(re.search(r"\bNOT\s+NULL\b", rest, re.I)),
                        "default": default_value,
                        "checkDefault": check_default,
                    }
                continue
            cols_match = re.search(r"\((.*?)\)", part, re.S)
            cols = [v.strip().strip("`") for v in split_sql_top_level(cols_match.group(1))] if cols_match else []
            indexes[index_name] = {"columns": cols, "unique": unique}
        results.append({"schema": schema, "table": table, "columns": columns,
                        "columnDefs": column_defs, "indexes": indexes, "constraints": constraints,
                        "constraintDefs": constraint_defs, "options": options})
    return results


def evaluate_670(sql_path: Path, snapshot: dict[str, Any]) -> dict[str, Any]:
    specs = parse_create_tables(sql_path.read_text(encoding="utf-8"))
    missing, partial, complete = [], [], []
    for spec in specs:
        key = f"{spec['schema']}.{spec['table']}"
        if not _table(snapshot, spec["schema"], spec["table"]):
            missing.append(key)
            continue
        expected_columns = set(spec["columns"])
        observed_columns = _columns(snapshot, spec["schema"], spec["table"])
        expected_defs = spec.get("columnDefs", {})
        expected_options = spec.get("options", {})
        expected_indexes = spec["indexes"]
        if spec.get("like"):
            src_schema, src_table = spec["like"].split(".", 1)
            expected_columns = _columns(snapshot, src_schema, src_table)
            if not _table(snapshot, src_schema, src_table):
                partial.append(key)
                continue
            expected_defs = snapshot.get("columnDefinitions", {}).get(src_schema + "." + src_table, {})
            expected_options = snapshot.get("tableOptions", {}).get(src_schema + "." + src_table, {})
            expected_indexes = snapshot.get("indexes", {}).get(spec["like"], {})
        observed_indexes = snapshot.get("indexes", {}).get(key, {})
        bad = not expected_columns <= observed_columns
        actual_defs = snapshot.get("columnDefinitions", {}).get(key, {})
        actual_options = snapshot.get("tableOptions", {}).get(key, {})
        if expected_options.get("engine") and actual_options.get("engine") != expected_options["engine"]:
            bad = True
        if expected_options.get("charset") and actual_options.get("charset") != expected_options["charset"]:
            bad = True
        for column, expected in expected_defs.items():
            actual = actual_defs.get(column)
            if actual is None or actual.get("type") != expected.get("type") or actual.get("nullable") != expected.get("nullable"):
                bad = True
            elif expected.get("checkDefault") and str(actual.get("default")).lower() != str(expected.get("default")).lower():
                bad = True
        for name, definition in expected_indexes.items():
            if name not in observed_indexes:
                bad = True
            elif "columns" in definition:
                got = observed_indexes[name]
                if got.get("columns") != definition["columns"] or got.get("unique") != definition["unique"]:
                    bad = True
        if not set(spec.get("constraints", [])) <= set(snapshot.get("constraints", {}).get(key, [])):
            bad = True
        actual_constraint_defs = snapshot.get("constraintDefinitions", {}).get(key, {})
        enforcement = snapshot.get("constraintEnforcement", {}).get(key, {})
        for name, expected_expr in spec.get("constraintDefs", {}).items():
            actual_expr = actual_constraint_defs.get(name)
            if not actual_expr or _normalize_check(actual_expr) != expected_expr:
                bad = True
            if enforcement.get(name) != "YES":
                bad = True
        if bad: partial.append(key)
        else: complete.append(key)
    existing_count = len(complete) + len(partial)
    state = "PENDING" if existing_count == 0 else "COMPLETE_SHAPE_UNRECORDED" if not missing and not partial else "PARTIAL_SCHEMA_BLOCKER"
    deps = snapshot.get("dependencies", {})
    missing_deps = sorted(k for k, ok in deps.items() if not ok)
    if missing_deps: state = "BLOCKED_DEPENDENCY"
    data_conflicts = snapshot.get("frozenContractDataConflicts", {})
    if any(int(value or 0) > 0 for value in data_conflicts.values()):
        state = "BLOCKED_DATA_CONFLICT"
    return {"state": state, "createdTables": len(specs), "completeExisting": complete,
            "missing": missing, "partialOrConflicting": partial,
            "missingDependencies": missing_deps,
            "dataConflicts": data_conflicts,
            "noticeLeafAllocator": snapshot.get("noticeLeafAllocator"),
            "nonIdempotentDataCopy": ["staff audit rows into morrow_operation_audit"],
            "warning": "Do not rerun if any target table exists without matching history; audit copy can duplicate rows"}


def analyze(root: Path, history_rows: list[dict[str, Any]] | None = None,
            snapshot: dict[str, Any] | None = None) -> dict[str, Any]:
    registry = load_registry(root)
    local = validate_registry(root, registry)
    history = compare_history(registry, local["sha256"], history_rows or []) if history_rows is not None else {
        "historyAvailable": False, "latestAppliedOrder": None, "latestAppliedId": None,
        "states": [], "issues": [{"code": "HISTORY_NOT_PROVIDED", "detail": "live history was not queried"}],
    }
    special = None
    if snapshot is not None:
        special = {
            "630": evaluate_630(snapshot),
            "640": evaluate_640(snapshot),
            "650": evaluate_650(snapshot),
            "660": evaluate_660(snapshot),
            "670": evaluate_670(root / "database/migrations" / TARGET_MIGRATIONS[670], snapshot),
        }
    blockers = list(local["issues"]) + (list(history["issues"]) if history_rows is not None else [])
    postcheck = (history.get("latestAppliedOrder") or 0) >= TARGET_ORDER
    if postcheck and snapshot is None:
        blockers.append({"code": "TARGET_SCHEMA_NOT_OBSERVED", "detail": "target verification requires a schema snapshot"})
    elif history_rows is not None and not postcheck and history.get("latestAppliedOrder") != TARGET_SOURCE_ORDER:
        blockers.append({"code": "SOURCE_NOT_AT_620", "detail": f"observed latest order={history.get('latestAppliedOrder')}"})
    if special:
        for order, result in special.items():
            if result["state"].startswith("BLOCKED") or result["state"] in {"PARTIAL_SCHEMA_BLOCKER", "BLOCKED_DUPLICATE_CODES", "BLOCKED_INDEX_CONFLICT"}:
                blockers.append({"code": f"MIGRATION_{order}_{result['state']}", "detail": "inspect domain readiness before upgrade"})
        # A pending, non-idempotent DDL migration whose target schema already
        # exists is a partial-application/replay hazard even if every object
        # happens to have the expected shape. Conversely, a history row whose
        # resulting schema is absent/incomplete is a schema/history conflict.
        states_by_order = {int(item["order"]): item["state"] for item in history["states"]}
        schema_state = {630: special["630"]["state"], 640: special["640"]["state"],
                        650: None, 660: special["660"]["state"], 670: special["670"]["state"]}
        for order in (640, 660, 670):
            recorded = states_by_order.get(order)
            shape = schema_state[order]
            if recorded == "PENDING" and shape == "COMPLETE_SHAPE_UNRECORDED":
                blockers.append({"code": f"MIGRATION_{order}_DDL_PRESENT_WITHOUT_HISTORY",
                                 "detail": "non-idempotent DDL appears applied but has no matching history row"})
            if recorded == "APPLIED" and shape != "COMPLETE_SHAPE_UNRECORDED":
                blockers.append({"code": f"MIGRATION_{order}_HISTORY_SCHEMA_CONFLICT",
                                 "detail": "history says applied but the expected schema is absent or incomplete"})
            elif recorded == "APPLIED":
                special[str(order)]["state"] = "APPLIED_SHAPE_VERIFIED"
        if states_by_order.get(630) == "APPLIED" and special["630"]["state"] == "READY_WITH_WATERMARK_UPDATES":
            blockers.append({"code": "MIGRATION_630_WATERMARK_BELOW_BUSINESS_MAX",
                             "detail": "an applied watermark migration is now below the observed business ID maximum"})
        if postcheck and (special["650"].get("missingOwnerUniqueOrder") or special["650"]["state"] == "READY_WITH_MANUAL_CONFLICTS"):
            blockers.append({"code": "MIGRATION_650_UNRESOLVED_ADDRESS_ROWS",
                             "detail": "address ownership remains unresolved after migration"})
        if postcheck and not (special["670"]["noticeLeafAllocator"] or {}).get("present"):
            blockers.append({"code": "MIGRATION_670_NOTICE_ALLOCATOR_MISSING",
                             "detail": "the notice allocator was not found after migration"})
    live = history_rows is not None and snapshot is not None
    history_states = {int(item["order"]): item["state"] for item in history["states"]}
    assessment = []
    for order in TARGET_MIGRATIONS:
        recorded = history_states.get(order, "NOT_OBSERVED")
        domain_state = special.get(str(order), {}).get("state") if special else None
        if recorded == "NOT_OBSERVED":
            result = "UNKNOWN"
        elif recorded == "CONFLICT":
            result = "CONFLICT"
        elif domain_state and (domain_state.startswith("BLOCKED") or "PARTIAL" in domain_state):
            result = "PARTIAL_OR_BLOCKED"
        elif recorded == "PENDING" and domain_state == "COMPLETE_SHAPE_UNRECORDED" and order in {640, 660, 670}:
            result = "CONFLICT_DDL_WITHOUT_HISTORY"
        elif recorded == "APPLIED" and order == 630 and domain_state == "READY_WITH_WATERMARK_UPDATES":
            result = "APPLIED_WITH_WATERMARK_GAP"
        elif recorded == "APPLIED" and order == 650 and special and (
                domain_state == "READY_WITH_MANUAL_CONFLICTS" or special["650"].get("missingOwnerUniqueOrder")):
            result = "APPLIED_WITH_UNRESOLVED_ADDRESS_ROWS"
        elif recorded == "APPLIED":
            result = "APPLIED"
        else:
            result = "PENDING"
        assessment.append({"order": order, "id": TARGET_MIGRATIONS[order],
                           "history": recorded, "domainReadiness": domain_state,
                           "assessment": result})
    status = "BLOCKED" if blockers else "VERIFIED" if postcheck else "READY" if live else "PLAN_ONLY"
    return {
        "status": status,
        "upgradeAllowed": status == "READY",
        "migrationAction": "DO_NOT_REPLAY" if postcheck else "UPGRADE_FROM_620" if status == "READY" else "DO_NOT_RUN",
        "sourceOrder": TARGET_SOURCE_ORDER, "targetOrder": TARGET_ORDER,
        "localRegistry": local, "databaseHistory": history,
        "domainReadiness": special,
        "migrationAssessment": assessment,
        "blockers": blockers,
        "liveDatabaseEvidence": "READ_ONLY_QUERY" if live else "NOT_RUN",
    }


def _parse_tsv(text: str) -> list[list[str]]:
    return [line.rstrip("\r").split("\t") for line in text.splitlines() if line.strip()]


def _docker_mysql(container_id: str, sql: str) -> str:
    # The remote container supplies MYSQL_ROOT_PASSWORD internally. No value is
    # copied to the host command line, log, or returned JSON.
    command = ["docker", "exec", "-i", container_id, "sh", "-ec",
               'export MYSQL_PWD="$MYSQL_ROOT_PASSWORD"; mysql --protocol=socket --default-character-set=utf8mb4 --batch --raw --skip-column-names -uroot']
    wrapped = "START TRANSACTION READ ONLY;\n" + sql.strip().rstrip(";") + ";\nCOMMIT;\n"
    done = subprocess.run(command, input=wrapped, text=True, capture_output=True, check=False)
    if done.returncode:
        raise RuntimeError("Read-only MySQL query failed; raw database output was suppressed.")
    return done.stdout


def verify_compose_mysql(root: Path, project: str) -> tuple[str, dict[str, str]]:
    if not re.fullmatch(r"morrow-(?:local|complete|regression-[a-z0-9-]+)", project):
        raise RuntimeError("Only an explicitly named local Morrow project is accepted by this audit.")
    compose = root / "infra/local/docker-compose.yml"
    if not compose.is_file():
        raise RuntimeError("Expected Compose definition is absent; live database checks were not run.")
    compose_text = compose.read_text(encoding="utf-8", errors="replace")
    if "mysql:8.0.35" not in compose_text or "127.0.0.1:${MORROW_MYSQL_PORT:-13306}:3306" not in compose_text:
        raise RuntimeError("Compose MySQL definition does not match the expected local-only target.")
    cmd = ["docker", "ps", "-q", "--filter", f"label=com.docker.compose.project={project}",
           "--filter", "label=com.docker.compose.service=mysql"]
    try:
        done = subprocess.run(cmd, text=True, capture_output=True, check=False)
    except FileNotFoundError:
        raise RuntimeError("Docker CLI is unavailable; live database checks were not run.") from None
    ids = [line.strip() for line in done.stdout.splitlines() if line.strip()]
    if done.returncode or len(ids) != 1:
        raise RuntimeError("Expected Compose MySQL service is not available; live database checks were not run.")
    container = ids[0]
    inspect = subprocess.run(["docker", "inspect", "--format",
                              '{{index .Config.Labels "com.docker.compose.project"}}\t{{index .Config.Labels "com.docker.compose.service"}}\t{{.Config.Image}}\t{{.State.Status}}',
                              container], text=True, capture_output=True, check=False)
    fields = inspect.stdout.strip().split("\t")
    if inspect.returncode or len(fields) != 4 or fields[0] != project or fields[1] != "mysql" or fields[3] != "running" or "mysql:8.0.35" not in fields[2]:
        raise RuntimeError("Compose target identity mismatch; live database checks were not run.")
    port_result = subprocess.run(["docker", "port", container, "3306/tcp"], text=True, capture_output=True, check=False)
    port_lines = [line.strip() for line in port_result.stdout.splitlines() if line.strip()]
    if port_result.returncode or not port_lines or any(not line.startswith("127.0.0.1:") for line in port_lines):
        raise RuntimeError("MySQL host port is not exclusively bound to loopback; live database checks were not run.")
    return container, {"composeProject": fields[0], "composeService": fields[1], "image": fields[2],
                      "containerFingerprint": hashlib.sha256(container.encode("utf-8")).hexdigest()[:16],
                      "publishedPorts": port_lines}


def live_snapshot(container: str) -> tuple[list[dict[str, Any]], dict[str, Any], dict[str, Any]]:
    identity_row = _parse_tsv(_docker_mysql(container,
        "SELECT COALESCE(DATABASE(),''),@@hostname,@@server_uuid,@@version,@@global.time_zone,@@session.time_zone,@@system_time_zone"))[0]
    identity = {"database": identity_row[0] or "Morrow multi-schema instance", "server": identity_row[1],
                "serverFingerprint": hashlib.sha256(identity_row[2].encode("utf-8")).hexdigest()[:16],
                "version": identity_row[3], "globalTimeZone": identity_row[4],
                "sessionTimeZone": identity_row[5], "systemTimeZone": identity_row[6]}
    schemas = _parse_tsv(_docker_mysql(container,
        "SELECT schema_name FROM information_schema.schemata WHERE schema_name LIKE 'mall4cloud_%' ORDER BY schema_name"))
    expected_schemas = {"mall4cloud_auth", "mall4cloud_biz", "mall4cloud_leaf", "mall4cloud_multishop", "mall4cloud_nacos", "mall4cloud_order", "mall4cloud_payment", "mall4cloud_platform", "mall4cloud_product", "mall4cloud_rbac", "mall4cloud_seata", "mall4cloud_user"}
    actual_schemas = {row[0] for row in schemas}
    if actual_schemas != expected_schemas:
        raise RuntimeError("Database schema inventory does not match the expected Morrow instance; query details suppressed.")
    identity["schemas"] = sorted(actual_schemas)
    table_rows = _parse_tsv(_docker_mysql(container,
        "SELECT table_schema,table_name,COALESCE(engine,''),COALESCE(table_collation,'') FROM information_schema.tables WHERE table_schema LIKE 'mall4cloud_%' AND table_type='BASE TABLE'"))
    column_rows = _parse_tsv(_docker_mysql(container,
        "SELECT table_schema,table_name,column_name,column_type,is_nullable,COALESCE(CAST(column_default AS CHAR),'__NULL__') FROM information_schema.columns WHERE table_schema LIKE 'mall4cloud_%'"))
    index_rows = _parse_tsv(_docker_mysql(container,
        "SELECT table_schema,table_name,index_name,non_unique,seq_in_index,column_name FROM information_schema.statistics WHERE table_schema LIKE 'mall4cloud_%' ORDER BY table_schema,table_name,index_name,seq_in_index"))
    constraint_rows = _parse_tsv(_docker_mysql(container,
        "SELECT tc.constraint_schema,tc.table_name,tc.constraint_name,COALESCE(cc.check_clause,''),tc.enforced FROM information_schema.table_constraints tc LEFT JOIN information_schema.check_constraints cc ON cc.constraint_schema=tc.constraint_schema AND cc.constraint_name=tc.constraint_name WHERE tc.constraint_schema LIKE 'mall4cloud_%' AND tc.constraint_type='CHECK'"))
    history_exists = _parse_tsv(_docker_mysql(container,
        "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='mall4cloud_platform' AND table_name='morrow_schema_history'"))[0][0] == "1"
    history_rows = []
    if history_exists:
        history_rows = [dict(migration_id=r[0], checksum_sha256=r[1], applied_at_utc=r[2])
                        for r in _parse_tsv(_docker_mysql(container,
                            "SELECT migration_id,checksum_sha256,DATE_FORMAT(applied_at_utc,'%Y-%m-%d %H:%i:%s.%f') FROM mall4cloud_platform.morrow_schema_history ORDER BY applied_at_utc,migration_id"))]
    tables = {f"{r[0]}.{r[1]}" for r in table_rows}
    table_options = {f"{r[0]}.{r[1]}": {"engine": r[2].lower(),
                     "charset": r[3].split("_", 1)[0].lower() if r[3] else ""} for r in table_rows}
    columns: dict[str, list[str]] = {}
    column_definitions: dict[str, dict[str, dict[str, Any]]] = {}
    for schema, table, column, column_type, nullable, default in column_rows:
        columns.setdefault(f"{schema}.{table}", []).append(column)
        column_definitions.setdefault(f"{schema}.{table}", {})[column] = {
            "type": re.sub(r"\s+", " ", column_type.strip().lower()),
            "nullable": nullable == "YES",
            "default": None if default == "__NULL__" else default,
        }
    indexes: dict[str, dict[str, Any]] = {}
    for schema, table, name, non_unique, seq, column in index_rows:
        row = indexes.setdefault(f"{schema}.{table}", {}).setdefault(name, {"columns": [], "unique": non_unique == "0"})
        row["columns"].append(column)
    constraints: dict[str, list[str]] = {}
    constraint_definitions: dict[str, dict[str, str]] = {}
    constraint_enforcement: dict[str, dict[str, str]] = {}
    for schema, table, name, expression, enforced in constraint_rows:
        constraints.setdefault(f"{schema}.{table}", []).append(name)
        constraint_definitions.setdefault(f"{schema}.{table}", {})[name] = expression
        constraint_enforcement.setdefault(f"{schema}.{table}", {})[name] = enforced
    snapshot: dict[str, Any] = {"tables": sorted(tables), "columns": columns,
                                "columnDefinitions": column_definitions,
                                "tableOptions": table_options,
                                "indexes": indexes, "constraints": constraints,
                                "constraintDefinitions": constraint_definitions,
                                "constraintEnforcement": constraint_enforcement}
    # Leaf records are joined against authoritative business maxima; all names
    # here come from the immutable allowlist above.
    leaf = {}
    for tag, (schema, table, key) in LEAF_TAGS.items():
        if f"{schema}.{table}" not in tables or key not in columns.get(f"{schema}.{table}", []):
            continue
        if "mall4cloud_leaf.leaf_alloc" not in tables or not {"biz_tag", "max_id"} <= set(columns.get("mall4cloud_leaf.leaf_alloc", [])):
            continue
        row = _parse_tsv(_docker_mysql(container,
            f"SELECT COALESCE((SELECT max_id FROM mall4cloud_leaf.leaf_alloc WHERE biz_tag='{tag}'),-1),COALESCE((SELECT MAX(`{key}`) FROM `{schema}`.`{table}`),0),EXISTS(SELECT 1 FROM mall4cloud_leaf.leaf_alloc WHERE biz_tag='{tag}')"))[0]
        leaf[tag] = {"maxId": int(row[0]), "businessMaxId": int(row[1]), "allocatorTagPresent": row[2] == "1"}
    snapshot["leaf"] = leaf
    permission_rows = []
    if "mall4cloud_rbac.menu_permission" in tables and {"biz_type", "permission", "uri", "method"} <= set(columns.get("mall4cloud_rbac.menu_permission", [])):
        permission_rows = _parse_tsv(_docker_mysql(container,
            "SELECT DISTINCT biz_type,permission,uri,method FROM mall4cloud_rbac.menu_permission WHERE (biz_type=1 AND permission IN ('m-staff:read','m-staff:write','m-staff:delete','employee:account')) OR (biz_type=2 AND permission IN ('p-staff:read','p-staff:write','p-staff:delete','employee:account'))"))
    snapshot["staffPermissionPairs"] = [f"{r[0]}:{r[1]}" for r in permission_rows]
    routes: dict[str, list[tuple[str, str]]] = {}
    for biz_type, permission, uri, method in permission_rows:
        routes.setdefault(f"{biz_type}:{permission}", []).append((uri, method))
    snapshot["staffPermissionRoutes"] = routes
    menu_rows = []
    if "mall4cloud_rbac.menu" in tables and {"biz_type", "permission"} <= set(columns.get("mall4cloud_rbac.menu", [])):
        menu_rows = _parse_tsv(_docker_mysql(container,
            "SELECT DISTINCT biz_type,permission FROM mall4cloud_rbac.menu WHERE (biz_type=1 AND permission='morrow:business:1') OR (biz_type=2 AND permission='morrow:business:2')"))
    snapshot["staffSourceMenus"] = [f"{r[0]}:{r[1]}" for r in menu_rows]
    snapshot["frozenContractDataConflicts"] = {
        "permissionDefinitions": int(_parse_tsv(_docker_mysql(container, """
SELECT COUNT(*) FROM mall4cloud_rbac.menu_permission
WHERE (biz_type=2 AND permission='p-notice:read' AND (COALESCE(uri,'')<>'/mall4cloud_platform/p/notices' OR COALESCE(method,0)<>1))
   OR (biz_type=2 AND permission='p-notice:write' AND (COALESCE(uri,'')<>'/mall4cloud_platform/p/notices' OR COALESCE(method,0)<>2))
   OR (biz_type=2 AND permission='p-notice:delete' AND (COALESCE(uri,'')<>'/mall4cloud_platform/p/notices' OR COALESCE(method,0)<>4))
   OR (biz_type=2 AND permission='audit:read' AND (COALESCE(uri,'')<>'/mall4cloud_platform/p/audit-logs/page' OR COALESCE(method,0)<>1))
   OR (biz_type=1 AND permission='audit:read' AND (COALESCE(uri,'')<>'/mall4cloud_multishop/m/audit-logs/page' OR COALESCE(method,0)<>1))
   OR (biz_type=1 AND permission='invoice:process' AND (COALESCE(uri,'') NOT LIKE '/mall4cloud_order/m/orders/%/invoice' OR COALESCE(method,0)<>2))"""))[0][0]) if "mall4cloud_rbac.menu_permission" in tables and {"biz_type", "permission", "uri", "method"} <= set(columns.get("mall4cloud_rbac.menu_permission", [])) else 0,
        "catalogDefinitions": int(_parse_tsv(_docker_mysql(container, """
SELECT COUNT(*) FROM mall4cloud_rbac.menu
WHERE (biz_type=2 AND permission='morrow:frozen:catalog:2' AND COALESCE(path,'')<>'/__morrow_frozen_platform')
   OR (biz_type=1 AND permission='morrow:frozen:catalog:1' AND COALESCE(path,'')<>'/__morrow_frozen_merchant')"""))[0][0]) if "mall4cloud_rbac.menu" in tables and {"biz_type", "permission", "path"} <= set(columns.get("mall4cloud_rbac.menu", [])) else 0,
        "noticeLeafAllocator": 0,
    }
    if "mall4cloud_leaf.leaf_alloc" in tables and {"biz_tag", "max_id", "step", "description", "random_step"} <= set(columns.get("mall4cloud_leaf.leaf_alloc", [])):
        leaf_rows = _parse_tsv(_docker_mysql(container,
            "SELECT max_id,step,description,random_step FROM mall4cloud_leaf.leaf_alloc WHERE biz_tag='mall4cloud-platform-notice'"))
        if leaf_rows:
            row = leaf_rows[0]
            snapshot["noticeLeafAllocator"] = {"present": True, "maxId": int(row[0]), "step": int(row[1]),
                                                "descriptionMatches": row[2] == "morrow_platform_notice.notice_id",
                                                "randomStep": int(row[3])}
            snapshot["frozenContractDataConflicts"]["noticeLeafAllocator"] = int(int(row[0]) < 1000000 or int(row[1]) <= 0)
        else:
            snapshot["noticeLeafAllocator"] = {"present": False, "migrationWillSeedDefault": True}
    snapshot["addressOwner"] = {"missingOwnerUniqueOrder": 0, "multipleOwners": 0, "noLinkedOrder": 0}
    if ("mall4cloud_order.order_addr" in tables and "mall4cloud_order.order" in tables
            and {"order_addr_id", "user_id"} <= set(columns.get("mall4cloud_order.order_addr", []))
            and {"order_addr_id", "user_id"} <= set(columns.get("mall4cloud_order.order", []))):
        owner_rows = _parse_tsv(_docker_mysql(container, """
SELECT
 COALESCE(SUM(CASE WHEN a.user_id IS NULL AND x.owner_count=1 THEN 1 ELSE 0 END),0),
 COALESCE(SUM(CASE WHEN a.user_id IS NULL AND x.owner_count>1 THEN 1 ELSE 0 END),0),
 COALESCE(SUM(CASE WHEN a.user_id IS NULL AND COALESCE(x.owner_count,0)=0 THEN 1 ELSE 0 END),0)
FROM mall4cloud_order.order_addr a
LEFT JOIN (SELECT order_addr_id,COUNT(DISTINCT user_id) owner_count FROM mall4cloud_order.`order` WHERE order_addr_id IS NOT NULL AND user_id IS NOT NULL GROUP BY order_addr_id) x ON x.order_addr_id=a.order_addr_id"""))[0]
        snapshot["addressOwner"] = dict(zip(("missingOwnerUniqueOrder", "multipleOwners", "noLinkedOrder"), map(int, owner_rows)))
    snapshot["duplicateShopStaffCodes"] = 0
    snapshot["duplicatePlatformStaffCodes"] = 0
    if "mall4cloud_multishop.shop_user" in tables and {"shop_id", "code"} <= set(columns.get("mall4cloud_multishop.shop_user", [])):
        snapshot["duplicateShopStaffCodes"] = int(_parse_tsv(_docker_mysql(container,
            "SELECT COUNT(*) FROM (SELECT shop_id,code FROM mall4cloud_multishop.shop_user WHERE shop_id IS NOT NULL AND code IS NOT NULL GROUP BY shop_id,code HAVING COUNT(*)>1) d"))[0][0])
    if "mall4cloud_platform.sys_user" in tables and "code" in columns.get("mall4cloud_platform.sys_user", []):
        snapshot["duplicatePlatformStaffCodes"] = int(_parse_tsv(_docker_mysql(container,
            "SELECT COUNT(*) FROM (SELECT code FROM mall4cloud_platform.sys_user WHERE code IS NOT NULL GROUP BY code HAVING COUNT(*)>1) d"))[0][0])
    def index_readiness(schema_table: str, index_name: str, expected_columns: list[str]) -> str:
        found = indexes.get(schema_table, {}).get(index_name)
        if found is None: return "absent"
        return "exact" if found.get("columns") == expected_columns and found.get("unique") is True else "conflict"
    snapshot["staffCodeIndexes"] = {
        "shop": index_readiness("mall4cloud_multishop.shop_user", "uq_shop_staff_code", ["shop_id", "code"]),
        "platform": index_readiness("mall4cloud_platform.sys_user", "uq_platform_staff_code", ["code"]),
    }
    snapshot["staffCodeSourcesReady"] = (
        {"shop_user_id", "shop_id", "code"} <= set(columns.get("mall4cloud_multishop.shop_user", []))
        and {"sys_user_id", "code"} <= set(columns.get("mall4cloud_platform.sys_user", []))
    )
    required_dep_columns = {
        "mall4cloud_multishop.shop_user": {"shop_user_id", "shop_id", "code"},
        "mall4cloud_platform.sys_user": {"sys_user_id", "code"},
        "mall4cloud_leaf.leaf_alloc": {"biz_tag", "max_id", "step", "description", "random_step"},
        "mall4cloud_rbac.menu": {"parent_id", "biz_type", "permission", "path", "component", "name", "title", "hidden", "always_show", "no_cache", "breadcrumb", "affix", "seq"},
        "mall4cloud_rbac.menu_permission": {"menu_id", "biz_type", "permission", "name", "uri", "method"},
        "mall4cloud_order.order_addr": {"order_addr_id", "user_id"},
        "mall4cloud_order.order": {"order_id", "order_addr_id", "user_id"},
    }
    snapshot["dependencies"] = {name: name in tables and required <= set(columns.get(name, []))
                                for name, required in required_dep_columns.items()}
    snapshot["dependencies"]["mall4cloud_rbac.menu_permission.uk_permission"] = (
        indexes.get("mall4cloud_rbac.menu_permission", {}).get("uk_permission", {}).get("columns") == ["permission", "biz_type"]
        and indexes.get("mall4cloud_rbac.menu_permission", {}).get("uk_permission", {}).get("unique") is True
    )
    snapshot["dependencies"]["mall4cloud_leaf.leaf_alloc.PRIMARY"] = (
        indexes.get("mall4cloud_leaf.leaf_alloc", {}).get("PRIMARY", {}).get("columns") == ["biz_tag"]
        and indexes.get("mall4cloud_leaf.leaf_alloc", {}).get("PRIMARY", {}).get("unique") is True
    )
    return history_rows, snapshot, identity


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo-root", type=Path, default=Path(__file__).resolve().parents[3])
    parser.add_argument("--registry", type=Path)
    parser.add_argument("--mode", choices=("plan", "live"), default="plan")
    parser.add_argument("--compose-project", default="morrow-local")
    parser.add_argument("--history-json", type=Path, help="offline sanitized fixture: list of {migration_id,checksum_sha256,applied_at_utc}")
    parser.add_argument("--snapshot-json", type=Path, help="offline metadata/guard fixture; never use sensitive row data")
    args = parser.parse_args()
    root = args.repo_root.resolve()
    try:
        registry = load_registry(root, args.registry)
        if args.mode == "live":
            container, compose_identity = verify_compose_mysql(root, args.compose_project)
            history, snapshot, identity = live_snapshot(container)
            report = analyze(root, history, snapshot)
            identity.update(compose_identity)
            report["databaseIdentity"] = identity
            report["execution"] = "LIVE_READ_ONLY"
        else:
            history = json.loads(args.history_json.read_text(encoding="utf-8")) if args.history_json else None
            snapshot = json.loads(args.snapshot_json.read_text(encoding="utf-8")) if args.snapshot_json else None
            report = analyze(root, history, snapshot)
            report["execution"] = "OFFLINE_PLAN_OR_FIXTURE"
            report["liveDatabaseEvidence"] = "NOT_RUN"
            report["upgradeAllowed"] = False
            report["migrationAction"] = "DO_NOT_RUN"
        print(json.dumps(report, ensure_ascii=False, indent=2))
        return 0 if report["status"] in {"READY", "VERIFIED", "PLAN_ONLY"} else 2
    except (OSError, ValueError, KeyError, TypeError, RuntimeError, subprocess.SubprocessError) as exc:
        # Do not echo SQL results, environment data, or driver errors.
        print(json.dumps({"status": "NOT_RUN", "execution": args.mode.upper(),
                          "reason": str(exc) if str(exc).startswith(("Only the explicitly", "Protected local", "Docker CLI", "Expected Compose", "Compose target", "Read-only MySQL", "Database schema")) else "Preflight inputs or target identity could not be verified."}, ensure_ascii=False, indent=2))
        return 3


if __name__ == "__main__":
    raise SystemExit(main())
