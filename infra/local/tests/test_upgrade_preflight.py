from __future__ import annotations

import hashlib
import importlib.util
import json
import tempfile
import unittest
from unittest.mock import patch
from pathlib import Path


ROOT = Path(__file__).resolve().parents[3]
SCRIPT = ROOT / "infra/local/scripts/audit-upgrade-preflight.py"
spec = importlib.util.spec_from_file_location("audit_upgrade_preflight", SCRIPT)
preflight = importlib.util.module_from_spec(spec)
assert spec and spec.loader
spec.loader.exec_module(preflight)


class UpgradePreflightTests(unittest.TestCase):
    def test_unrelated_or_unsafe_projects_are_rejected_before_docker(self):
        for project in ("production", "morrow-other", "morrow-regression-../escape", "morrow-complete;echo"):
            with self.subTest(project=project), patch.object(preflight.subprocess, "run") as command:
                with self.assertRaises(RuntimeError):
                    preflight.verify_compose_mysql(ROOT, project)
                command.assert_not_called()

    def setUp(self):
        self.root = ROOT
        self.registry = preflight.load_registry(ROOT)
        self.digests = preflight.validate_registry(ROOT, self.registry)["sha256"]

    def _history_through_620(self):
        rows = [{"migration_id": self.registry["historyMigration"],
                 "checksum_sha256": self.digests[self.registry["historyMigration"]],
                 "applied_at_utc": "2026-12-01 00:00:00"}]
        source_entries = [entry for entry in self.registry["migrations"] if entry["order"] <= 620]
        for minute, entry in enumerate(source_entries):
            if entry["order"] <= 620:
                rows.append({"migration_id": entry["id"], "checksum_sha256": self.digests[entry["id"]],
                             "applied_at_utc": f"2026-12-01 00:{minute:02d}:00"})
        return rows

    def _history_through_670(self):
        return self._history_through_620() + [
            {"migration_id": name, "checksum_sha256": self.digests[name],
             "applied_at_utc": f"2026-12-02 00:{minute:02d}:00"}
            for minute, name in enumerate(preflight.TARGET_MIGRATIONS.values())
        ]

    def _complete_670_snapshot(self):
        specs = preflight.parse_create_tables((ROOT / "database/migrations/20261212_frozen_contract_completion.sql").read_text(encoding="utf-8"))
        tables, columns, definitions, indexes, constraints, constraint_definitions, constraint_enforcement, table_options = [], {}, {}, {}, {}, {}, {}, {}
        for item in specs:
            key = item["schema"] + "." + item["table"]
            tables.append(key)
            if item.get("like"):
                source = item["like"]
                columns[key] = list(columns[source])
                definitions[key] = dict(definitions[source])
                indexes[key] = dict(indexes[source])
                constraints[key] = list(constraints.get(source, []))
                constraint_definitions[key] = dict(constraint_definitions.get(source, {}))
                constraint_enforcement[key] = dict(constraint_enforcement.get(source, {}))
                table_options[key] = dict(table_options.get(source, {}))
            else:
                columns[key] = list(item["columns"])
                definitions[key] = dict(item["columnDefs"])
                indexes[key] = dict(item["indexes"])
                constraints[key] = list(item["constraints"])
                constraint_definitions[key] = dict(item["constraintDefs"])
                constraint_enforcement[key] = {name: "YES" for name in item["constraints"]}
                table_options[key] = dict(item["options"])
        leaf_tables, leaf_columns, leaf_values = [], {}, {}
        for tag, (schema_name, table_name, key) in preflight.LEAF_TAGS.items():
            name = schema_name + "." + table_name
            leaf_tables.append(name)
            leaf_columns.setdefault(name, []).append(key)
            leaf_values[tag] = {"businessMaxId": 0, "maxId": 1}
        return {
            "tables": tables + ["mall4cloud_multishop.shop_user", "mall4cloud_platform.sys_user",
                                "mall4cloud_multishop.morrow_staff_audit", "mall4cloud_platform.morrow_staff_audit",
                                "mall4cloud_leaf.leaf_alloc", "mall4cloud_rbac.menu",
                                "mall4cloud_rbac.menu_permission", "mall4cloud_order.order_addr",
                                "mall4cloud_order.order"] + leaf_tables,
            "columns": columns | leaf_columns | {"mall4cloud_multishop.shop_user": ["shop_user_id", "shop_id", "code", "version"],
                                  "mall4cloud_platform.sys_user": ["sys_user_id", "code", "version"],
                                  "mall4cloud_multishop.morrow_staff_audit": ["audit_id", "employee_id", "actor_id", "action", "version", "created_at"],
                                  "mall4cloud_platform.morrow_staff_audit": ["audit_id", "employee_id", "actor_id", "action", "version", "created_at"],
                                  "mall4cloud_order.order_addr": ["order_addr_id", "user_id"],
                                  "mall4cloud_order.order": ["order_id", "order_addr_id", "user_id"]},
            "columnDefinitions": definitions | {
                "mall4cloud_multishop.shop_user": {"version": {"type": "int", "nullable": False, "default": "1"}},
                "mall4cloud_platform.sys_user": {"version": {"type": "int", "nullable": False, "default": "1"}},
                "mall4cloud_multishop.morrow_staff_audit": {
                    "audit_id": {"type": "bigint", "nullable": False}, "employee_id": {"type": "bigint", "nullable": False},
                    "actor_id": {"type": "bigint", "nullable": False}, "action": {"type": "varchar(24)", "nullable": False},
                    "version": {"type": "int", "nullable": False}, "created_at": {"type": "datetime(3)", "nullable": False}},
                "mall4cloud_platform.morrow_staff_audit": {
                    "audit_id": {"type": "bigint", "nullable": False}, "employee_id": {"type": "bigint", "nullable": False},
                    "actor_id": {"type": "bigint", "nullable": False}, "action": {"type": "varchar(24)", "nullable": False},
                    "version": {"type": "int", "nullable": False}, "created_at": {"type": "datetime(3)", "nullable": False}},
            },
            "tableOptions": table_options,
            "constraints": constraints,
            "constraintDefinitions": constraint_definitions,
            "constraintEnforcement": constraint_enforcement,
            "leaf": leaf_values,
            "staffPermissionPairs": ["1:m-staff:read", "1:m-staff:write", "1:m-staff:delete", "1:employee:account",
                                     "2:p-staff:read", "2:p-staff:write", "2:p-staff:delete", "2:employee:account"],
            "staffSourceMenus": ["1:morrow:business:1", "2:morrow:business:2"],
            "staffCodeIndexes": {"shop": "exact", "platform": "exact"},
            "indexes": indexes | {
                "mall4cloud_multishop.morrow_staff_audit": {"PRIMARY": {"columns": ["audit_id"], "unique": True},
                                                            "idx_staff_audit": {"columns": ["employee_id", "audit_id"], "unique": False}},
                "mall4cloud_platform.morrow_staff_audit": {"PRIMARY": {"columns": ["audit_id"], "unique": True},
                                                           "idx_staff_audit": {"columns": ["employee_id", "audit_id"], "unique": False}},
            },
            "duplicateShopStaffCodes": 0,
            "duplicatePlatformStaffCodes": 0,
            "dependencies": {name: True for name in ["mall4cloud_multishop.shop_user", "mall4cloud_platform.sys_user",
                "mall4cloud_leaf.leaf_alloc", "mall4cloud_rbac.menu", "mall4cloud_rbac.menu_permission",
                "mall4cloud_order.order_addr", "mall4cloud_order.order",
                "mall4cloud_rbac.menu_permission.uk_permission", "mall4cloud_leaf.leaf_alloc.PRIMARY"]},
            "frozenContractDataConflicts": {"permissionDefinitions": 0, "catalogDefinitions": 0, "noticeLeafAllocator": 0},
            "noticeLeafAllocator": {"present": True, "maxId": 1000000, "step": 100},
        }

    def test_repository_registry_and_raw_sql_sha256_are_consistent(self):
        result = preflight.validate_registry(ROOT, self.registry)
        self.assertTrue(result["valid"], result["issues"])
        for order, filename in preflight.TARGET_MIGRATIONS.items():
            entry = next(row for row in self.registry["migrations"] if row["order"] == order)
            path = ROOT / "database/migrations" / filename
            self.assertEqual(entry["id"], filename)
            self.assertEqual(hashlib.sha256(path.read_bytes()).hexdigest(), result["sha256"][filename])

    def test_duplicate_registry_id_and_order_are_reported(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            migration_dir = root / "database/migrations"
            migration_dir.mkdir(parents=True)
            (migration_dir / "a.sql").write_text("SELECT 1;", encoding="utf-8")
            (migration_dir / "history.sql").write_text("SELECT 1;", encoding="utf-8")
            registry = {"historyMigration": "history.sql", "migrations": [
                {"order": 1, "id": "a.sql"}, {"order": 1, "id": "a.sql"}]}
            result = preflight.validate_registry(root, registry)
            codes = {item["code"] for item in result["issues"]}
            self.assertIn("DUPLICATE_MIGRATION_ID", codes)
            self.assertIn("DUPLICATE_MIGRATION_ORDER", codes)

    def test_registry_order_change_missing_file_and_unregistered_sql_are_reported(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            migration_dir = root / "database/migrations"
            migration_dir.mkdir(parents=True)
            (migration_dir / "a.sql").write_text("SELECT 1;", encoding="utf-8")
            (migration_dir / "history.sql").write_text("SELECT 1;", encoding="utf-8")
            (migration_dir / "unregistered.sql").write_text("SELECT 2;", encoding="utf-8")
            registry = {"historyMigration": "history.sql", "migrations": [
                {"order": 20, "id": "a.sql"}, {"order": 10, "id": "missing.sql"}]}
            codes = {item["code"] for item in preflight.validate_registry(root, registry)["issues"]}
            self.assertIn("MIGRATION_ORDER_CHANGED", codes)
            self.assertIn("REGISTERED_FILE_MISSING", codes)
            self.assertIn("UNREGISTERED_FILE", codes)

    def test_applied_history_out_of_order_is_reported(self):
        history = self._history_through_620()
        applied = [row for row in history if row["migration_id"] in {entry["id"] for entry in self.registry["migrations"]}]
        applied[0]["applied_at_utc"], applied[1]["applied_at_utc"] = applied[1]["applied_at_utc"], applied[0]["applied_at_utc"]
        compared = preflight.compare_history(self.registry, self.digests, history)
        self.assertIn("APPLIED_ORDER_CONFLICT", {item["code"] for item in compared["issues"]})

    def test_applied_checksum_mismatch_and_duplicate_history_are_conflicts(self):
        history = self._history_through_620()
        self.assertFalse(any(row["migration_id"] == "20261211_leaf_allocator_watermarks.sql" for row in history))
        first = next(row for row in history if row["migration_id"] == self.registry["migrations"][0]["id"])
        first["checksum_sha256"] = "0" * 64
        history.append(dict(first))
        compared = preflight.compare_history(self.registry, self.digests, history)
        codes = {item["code"] for item in compared["issues"]}
        self.assertIn("APPLIED_CHECKSUM_MISMATCH", codes)
        self.assertIn("DUPLICATE_HISTORY_ID", codes)

    def test_history_at_620_leaves_630_to_670_pending(self):
        report = preflight.analyze(ROOT, self._history_through_620())
        self.assertEqual("PLAN_ONLY", report["status"])
        self.assertEqual(620, report["databaseHistory"]["latestAppliedOrder"])
        self.assertEqual("NOT_RUN", report["liveDatabaseEvidence"])
        target_states = {item["order"]: item["state"] for item in report["databaseHistory"]["states"]}
        self.assertEqual({630: "PENDING", 640: "PENDING", 650: "PENDING", 660: "PENDING", 670: "PENDING"},
                         {order: target_states[order] for order in range(630, 671, 10)})

    def test_address_owner_categories_use_the_actual_snapshot_key(self):
        snapshot = {"tables": ["mall4cloud_order.order_addr", "mall4cloud_order.order"],
                    "columns": {"mall4cloud_order.order_addr": ["order_addr_id", "user_id"],
                                "mall4cloud_order.order": ["order_addr_id", "user_id"]},
                    "addressOwner": {"missingOwnerUniqueOrder": 3, "multipleOwners": 2, "noLinkedOrder": 4}}
        result = preflight.evaluate_650(snapshot)
        self.assertEqual("READY_WITH_MANUAL_CONFLICTS", result["state"])
        self.assertEqual(3, result["missingOwnerUniqueOrder"])
        self.assertEqual(2, result["multipleOwners"])
        self.assertEqual(4, result["noLinkedOrder"])

    def test_leaf_watermarks_never_claim_to_lower_existing_value(self):
        tag = "mall4cloud-auth-account"
        schema, table, key = preflight.LEAF_TAGS[tag]
        tables, columns, leaf = [], {}, {}
        for leaf_tag, (leaf_schema, leaf_table, leaf_key) in preflight.LEAF_TAGS.items():
            leaf_name = f"{leaf_schema}.{leaf_table}"
            tables.append(leaf_name)
            columns.setdefault(leaf_name, []).append(leaf_key)
            leaf[leaf_tag] = {"businessMaxId": 0, "maxId": 1}
        leaf[tag] = {"businessMaxId": 1000, "maxId": 200}
        snapshot = {"tables": tables, "columns": columns, "leaf": leaf}
        result = preflight.evaluate_630(snapshot)
        row = result["tags"][0]
        self.assertEqual("READY_WITH_WATERMARK_UPDATES", result["state"])
        self.assertEqual(1001, row["requiredMinimum"])
        self.assertFalse(row["safeWithoutLowering"])
        self.assertIn("GREATEST", result["nonLoweringGuaranteedBySql"])
        leaf.pop(tag)
        missing_tag = preflight.evaluate_630(snapshot)
        self.assertEqual("BLOCKED", missing_tag["state"])
        self.assertIn(tag, missing_tag["missingSources"])

    def test_staff_version_partial_schema_and_missing_source_menu_block(self):
        snapshot = {"tables": ["mall4cloud_multishop.morrow_staff_audit"],
                    "columns": {"mall4cloud_multishop.shop_user": ["version"]},
                    "staffPermissionPairs": [], "staffSourceMenus": []}
        result = preflight.evaluate_640(snapshot)
        self.assertEqual("PARTIAL_SCHEMA_BLOCKER", result["state"])
        self.assertFalse(result["sourceMenusPresent"])

    def test_existing_staff_permission_with_wrong_route_is_a_conflict(self):
        result = preflight.evaluate_640({
            "staffPermissionPairs": ["1:m-staff:read"],
            "staffPermissionRoutes": {"1:m-staff:read": [("/other/path", "1")]},
            "staffSourceMenus": ["1:morrow:business:1", "2:morrow:business:2"],
        })
        self.assertEqual("BLOCKED_PERMISSION_CONFLICT", result["state"])
        self.assertEqual(["1:m-staff:read"], result["permissionRouteConflicts"])

    def test_duplicate_staff_codes_and_partial_indexes_block_migration_660(self):
        duplicate = preflight.evaluate_660({"duplicateShopStaffCodes": 1,
            "staffCodeIndexes": {"shop": "absent", "platform": "absent"}})
        self.assertEqual("BLOCKED_DUPLICATE_CODES", duplicate["state"])
        partial = preflight.evaluate_660({"staffCodeIndexes": {"shop": "exact", "platform": "absent"}})
        self.assertEqual("PARTIAL_SCHEMA_BLOCKER", partial["state"])
        wrong_named_index = preflight.evaluate_660({"staffCodeIndexes": {"shop": "conflict", "platform": "absent"}})
        self.assertEqual("BLOCKED_INDEX_CONFLICT", wrong_named_index["state"])

    def test_670_checks_columns_indexes_constraints_and_partial_tables(self):
        sql_path = ROOT / "database/migrations/20261212_frozen_contract_completion.sql"
        snapshot = self._complete_670_snapshot()
        complete = preflight.evaluate_670(sql_path, snapshot)
        self.assertEqual("COMPLETE_SHAPE_UNRECORDED", complete["state"])
        snapshot["columnDefinitions"]["mall4cloud_auth.consumer_security_state"]["version"] = {"type": "varchar(3)", "nullable": False}
        incompatible = preflight.evaluate_670(sql_path, snapshot)
        self.assertEqual("PARTIAL_SCHEMA_BLOCKER", incompatible["state"])
        self.assertIn("mall4cloud_auth.consumer_security_state", incompatible["partialOrConflicting"])
        snapshot = self._complete_670_snapshot()
        snapshot["indexes"]["mall4cloud_product.consumer_review_report"]["uq_review_report_user"]["columns"] = ["reporter_user_id", "review_id"]
        incompatible_index = preflight.evaluate_670(sql_path, snapshot)
        self.assertIn("mall4cloud_product.consumer_review_report", incompatible_index["partialOrConflicting"])
        snapshot = self._complete_670_snapshot()
        snapshot["constraintDefinitions"]["mall4cloud_auth.consumer_phone_change"] = {}
        snapshot["constraintDefinitions"]["mall4cloud_user.consumer_wechat_subscription"] = {"chk_wechat_decision": "decisionin('accept','reject')"}
        incompatible_check = preflight.evaluate_670(sql_path, snapshot)
        self.assertIn("mall4cloud_user.consumer_wechat_subscription", incompatible_check["partialOrConflicting"])
        snapshot = self._complete_670_snapshot()
        snapshot["tableOptions"]["mall4cloud_order.order_invoice"] = {"engine": "myisam", "charset": "latin1"}
        incompatible_engine = preflight.evaluate_670(sql_path, snapshot)
        self.assertIn("mall4cloud_order.order_invoice", incompatible_engine["partialOrConflicting"])

    def test_pending_ddl_with_full_schema_is_never_reported_ready(self):
        report = preflight.analyze(ROOT, self._history_through_620(), self._complete_670_snapshot())
        codes = {item["code"] for item in report["blockers"]}
        self.assertIn("MIGRATION_640_DDL_PRESENT_WITHOUT_HISTORY", codes)
        self.assertIn("MIGRATION_660_DDL_PRESENT_WITHOUT_HISTORY", codes)
        self.assertIn("MIGRATION_670_DDL_PRESENT_WITHOUT_HISTORY", codes)

    def test_ready_applies_to_the_unmigrated_620_source_only(self):
        snapshot = self._complete_670_snapshot()
        created = set(snapshot["tableOptions"])
        snapshot["tables"] = [name for name in snapshot["tables"]
                              if name not in created and not name.endswith(".morrow_staff_audit")]
        for name in ("mall4cloud_multishop.shop_user", "mall4cloud_platform.sys_user"):
            snapshot["columns"][name].remove("version")
            snapshot["columnDefinitions"][name].pop("version")
        snapshot["staffPermissionPairs"] = []
        snapshot["staffCodeIndexes"] = {"shop": "absent", "platform": "absent"}
        snapshot["noticeLeafAllocator"] = {"present": False}
        report = preflight.analyze(ROOT, self._history_through_620(), snapshot)
        self.assertEqual("READY", report["status"], report["blockers"])
        self.assertTrue(report["upgradeAllowed"])

    def test_mysql_8_rendered_checks_verify_the_target_without_permitting_replay(self):
        snapshot = self._complete_670_snapshot()
        checks = snapshot["constraintDefinitions"]
        checks["mall4cloud_product.consumer_review_report"] = {
            "chk_review_report_status": r"(`status` in (_utf8mb4\'PENDING\',_utf8mb4\'RESOLVED\'))",
            "chk_review_report_decision": r"((`decision` is null) or (`decision` in (_utf8mb4\'KEEP\',_utf8mb4\'HIDE\')))",
        }
        checks["mall4cloud_user.consumer_wechat_subscription"] = {
            "chk_wechat_decision": r"(`decision` in (_utf8mb4\'ACCEPT\',_utf8mb4\'REJECT\',_utf8mb4\'BAN\'))"}
        checks["mall4cloud_order.order_invoice"] = {
            "chk_invoice_state": "(`status` in (_utf8mb4'COMPLETED',_utf8mb4'REJECTED'))"}
        report = preflight.analyze(ROOT, self._history_through_670(), snapshot)
        self.assertEqual("VERIFIED", report["status"], report["blockers"])
        self.assertFalse(report["upgradeAllowed"])
        self.assertEqual("DO_NOT_REPLAY", report["migrationAction"])
        self.assertEqual(14, len(report["domainReadiness"]["670"]["completeExisting"]))
        for order in ("640", "660", "670"):
            self.assertEqual("APPLIED_SHAPE_VERIFIED", report["domainReadiness"][order]["state"])

    def test_670_rejects_different_missing_or_unenforced_checks(self):
        key = "mall4cloud_product.consumer_review_report"
        name = "chk_review_report_decision"
        for expression in (None, "decision IS NULL AND decision IN ('KEEP','HIDE')",
                           "decision IS NULL OR status IN ('KEEP','HIDE')",
                           "decision IS NULL OR decision IN ('Keep','HIDE')",
                           "decision IS NULL OR decision IN ('KEEP','H IDE')",
                           "decision IS NULL OR decision IN ('KEEP','HIDE','OTHER')"):
            with self.subTest(expression=expression):
                snapshot = self._complete_670_snapshot()
                snapshot["constraintDefinitions"][key][name] = expression
                report = preflight.analyze(ROOT, self._history_through_670(), snapshot)
                self.assertEqual("BLOCKED", report["status"])
                self.assertFalse(report["upgradeAllowed"])
                self.assertIn(key, report["domainReadiness"]["670"]["partialOrConflicting"])
        snapshot = self._complete_670_snapshot()
        snapshot["constraintEnforcement"][key][name] = "NO"
        self.assertEqual("BLOCKED", preflight.analyze(ROOT, self._history_through_670(), snapshot)["status"])

    def test_postcheck_requires_unbroken_history_and_applied_objects(self):
        history = self._history_through_670()
        snapshot = self._complete_670_snapshot()
        for omitted in (self.registry["historyMigration"], preflight.TARGET_MIGRATIONS[650]):
            truncated = [row for row in history if row["migration_id"] != omitted]
            report = preflight.analyze(ROOT, truncated, snapshot)
            self.assertIn("HISTORY_GAP", {item["code"] for item in report["blockers"]})
        self.assertEqual("BLOCKED", preflight.analyze(ROOT, history)["status"])
        for delta in ({"staffCodeIndexes": {"shop": "absent", "platform": "absent"}},
                      {"noticeLeafAllocator": {"present": False}},
                      {"addressOwner": {"missingOwnerUniqueOrder": 1}}):
            report = preflight.analyze(ROOT, history, snapshot | delta)
            self.assertEqual("BLOCKED", report["status"], delta)
            self.assertFalse(report["upgradeAllowed"])
        snapshot["indexes"]["mall4cloud_multishop.morrow_operation_audit"].pop("PRIMARY")
        self.assertEqual("BLOCKED", preflight.analyze(ROOT, history, snapshot)["status"])


if __name__ == "__main__":
    unittest.main(verbosity=2)
