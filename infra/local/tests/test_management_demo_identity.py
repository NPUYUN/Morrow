"""Offline tests for the isolated management-demo identity planner and guards."""

from __future__ import annotations

import importlib.util
import json
import re
import sys
import tempfile
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[3]
SCRIPT_DIR = ROOT / "infra/local/scripts"
sys.path.insert(0, str(SCRIPT_DIR))

import management_demo_context as context_module  # noqa: E402

_SPEC = importlib.util.spec_from_file_location(
    "prepare_management_demo", SCRIPT_DIR / "prepare-management-demo.py"
)
assert _SPEC and _SPEC.loader
management_demo = importlib.util.module_from_spec(_SPEC)
_SPEC.loader.exec_module(management_demo)


def values():
    return {
        "MORROW_MGMT_DATASET_ID": "test-management-dataset",
        "MORROW_MGMT_ID_BASE": "9920000000000",
        "MORROW_DEMO_SHOP_ID": "9910000000001",
        "MORROW_TEST_SHOP_ID": "9910000000008",
    }


def valid_preflight_records(plan):
    records = [{
        "kind": "database", "actor": "server",
        "record": {"version": "8.0.35", "versionComment": "MySQL Community Server - GPL"},
    }]
    for key, permission in management_demo.PERMISSION_CATALOG.items():
        records.append({
            "kind": "permission",
            "actor": key,
            "record": {
                "permission": key,
                "bizType": permission["bizType"],
                "menuId": permission["menuId"],
                "menuPermissionId": "1000",
                "uri": permission["uri"],
                "method": permission["method"],
            },
        })
    for shop_key, shop_id in (("primary", plan["shops"]["primary"]),
                              ("foreign", plan["shops"]["foreign"])):
        records.append({
            "kind": "shop", "actor": shop_key,
            "record": {"shopId": str(shop_id), "shopStatus": 1},
        })
    return records


def to_mysql_output(records):
    return "\n".join(
        record["kind"] + "\t" + record["actor"] + "\t" +
        json.dumps(record["record"], ensure_ascii=False, separators=(",", ":"))
        for record in records
    )


class ManagementDemoIdentityTests(unittest.TestCase):
    def test_plan_is_repeatable_and_tenant_bound(self):
        first = management_demo.build_plan(values())
        second = management_demo.build_plan(values())
        self.assertEqual(first, second)
        actors = first["context"]["actors"]
        self.assertEqual(actors["merchantManager"]["tenantId"], "9910000000001")
        self.assertEqual(actors["merchantReader"]["tenantId"], "9910000000001")
        self.assertEqual(actors["foreignMerchant"]["tenantId"], "9910000000008")
        self.assertEqual(actors["platformAuditor"]["tenantId"], None)
        self.assertEqual(actors["consumerOwner"]["tenantId"], None)
        self.assertTrue(all(isinstance(actor["userId"], str) and isinstance(actor["uid"], str)
                            for actor in actors.values()))

    def test_permissions_are_exact_and_platform_uses_audit_only(self):
        plan = management_demo.build_plan(values())
        roles = {role["actor"]: set(role["permissions"]) for role in plan["roles"]}
        self.assertEqual(roles["merchantManager"], set(management_demo.READ_PERMISSIONS + management_demo.WRITE_PERMISSIONS))
        self.assertEqual(roles["merchantReader"], set(management_demo.READ_PERMISSIONS))
        self.assertEqual(roles["foreignMerchant"], set(management_demo.READ_PERMISSIONS + management_demo.WRITE_PERMISSIONS))
        self.assertEqual(roles["platformAuditor"], {"review:audit"})
        self.assertNotIn("review:read", roles["platformAuditor"])
        self.assertNotIn("review:audit", set().union(*[value for key, value in roles.items() if key.startswith("merchant")]))
        actors = plan["context"]["actors"]
        self.assertEqual(actors["platformRestricted"]["roleIds"], [])
        self.assertEqual(actors["consumerOwner"]["roleIds"], [])
        all_created_roles = {int(role["roleId"]) for role in plan["roles"]}
        self.assertTrue(all_created_roles.isdisjoint(management_demo.FORBIDDEN_SEED_ROLE_IDS))

    def test_same_owned_rows_are_reused_but_cross_tenant_collision_is_rejected(self):
        plan = management_demo.build_plan(values())
        records = valid_preflight_records(plan)
        manager = plan["context"]["actors"]["merchantManager"]
        records.append({
            "kind": "shop_user", "actor": "merchantManager",
            "record": {
                "shopUserId": manager["userId"], "shopId": manager["tenantId"],
                "code": f"MDM1:{plan['datasetId']}:merchantManager", "hasAccount": 1, "status": 1,
            },
        })
        self.assertEqual(management_demo.validate_preflight_records(plan, records), [])
        records[-1]["record"]["shopId"] = plan["context"]["shops"]["foreignShopId"]
        conflicts = management_demo.validate_preflight_records(plan, records)
        self.assertIn("identity:merchantManager:shop_user", conflicts)

    def test_preflight_rejects_disabled_existing_domain_identities(self):
        plan = management_demo.build_plan(values())
        expected = management_demo._expected_actor_rows(plan)
        for kind, actor in (("shop_user", "merchantManager"), ("sys_user", "platformAuditor")):
            with self.subTest(kind=kind):
                record = dict(expected[(kind, actor)])
                records = valid_preflight_records(plan) + [{"kind": kind, "actor": actor, "record": record}]
                self.assertEqual(management_demo.validate_preflight_records(plan, records), [])
                record["status"] = 0
                self.assertEqual(management_demo.validate_preflight_records(plan, records),
                                 [f"identity:{actor}:{kind}"])

    def test_existing_seed_roles_are_snapshotted_not_written(self):
        plan = management_demo.build_plan(values())
        sql = management_demo.build_apply_sql(plan, values(), {name: "bcrypt-hash" for name in plan["context"]["actors"]})
        self.assertIn("39001,39002,39003", sql)
        self.assertIn("_morrow_seed_before", sql)
        self.assertIn("_morrow_seed_after", sql)
        self.assertIn("seed_role_menu", sql)
        self.assertIn("seed_permission", sql)
        persistent_writes = [
            statement for statement in sql.split(";")
            if re.search(
                r"(?is)^\s*(?:INSERT\s+(?:IGNORE\s+)?INTO|UPDATE|DELETE\s+(?:\w+\s+)?FROM)\s+mall4cloud_rbac\.(?:role|role_menu|user_role)\b",
                statement,
            )
        ]
        self.assertTrue(persistent_writes)
        self.assertTrue(all(not re.search(r"\b3900[1-3]\b", statement)
                            for statement in persistent_writes))
        self.assertIn("CHECK(ok=1)", sql)
        self.assertIn("GET_LOCK", sql)
        self.assertIn("PREPARE morrow_mgmt_commit_stmt", sql)
        self.assertIn("'ROLLBACK'", sql)
        self.assertNotIn("@@session.in_transaction", sql)

    def test_apply_sql_selects_a_schema_and_uses_mysql8_check_guards(self):
        plan = management_demo.build_plan(values())
        sql = management_demo.build_apply_sql(plan, values(), {
            name: "bcrypt-hash" for name in plan["context"]["actors"]
        })
        self.assertIn("USE mall4cloud_rbac;", sql)
        self.assertLess(sql.index("USE mall4cloud_rbac;"), sql.index("CREATE TEMPORARY TABLE"))
        self.assertNotIn("check_constraint_checks", sql)
        self.assertIn("CHECK(ok=1)", sql)
        self.assertIn("'version',VERSION()", management_demo.build_preflight_query(plan))

    def test_snapshot_comparison_uses_each_mysql_temporary_table_once(self):
        plan = management_demo.build_plan(values())
        sql = management_demo.build_apply_sql(plan, values(), {
            name: "bcrypt-hash" for name in plan["context"]["actors"]
        })
        comparison = next(statement for statement in sql.split(";")
                          if "INSERT INTO _morrow_mgmt_verify" in statement)
        self.assertEqual(comparison.count("_morrow_seed_before "), 1)
        self.assertEqual(comparison.count("_morrow_seed_after "), 1)
        self.assertIn("@morrow_seed_before_count=@morrow_seed_after_count", comparison)
        self.assertIn("SELECT COUNT(*) INTO @morrow_seed_before_count", sql)
        self.assertIn("SELECT COUNT(*) INTO @morrow_seed_after_count", sql)

    def test_commit_confirmation_does_not_use_mariadb_only_session_variables(self):
        plan = management_demo.build_plan(values())
        sql = management_demo.build_apply_sql(plan, values(), {
            name: "bcrypt-hash" for name in plan["context"]["actors"]
        })
        self.assertNotRegex(sql.casefold(), r"@@(?:session\.)?in_transaction|check_constraint_checks")
        self.assertLess(sql.index("EXECUTE morrow_mgmt_commit_stmt;"),
                        sql.index("SELECT 'MANAGEMENT_DEMO_APPLY_OK'"))
        self.assertIn("WHERE @morrow_mgmt_commit='COMMIT'", sql)
        self.assertIn("EXISTS (SELECT 1 FROM _morrow_mgmt_verify WHERE ok=1)", sql)

    def test_sql_literals_and_temporary_snapshots_have_explicit_matching_collation(self):
        self.assertIn("COLLATE utf8mb4_general_ci", management_demo._sql("controlled username"))
        snapshot = management_demo._snapshot_sql("_test_snapshot", "SELECT 'a' AS kind,'b' AS row_data")
        self.assertIn("DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_general_ci", snapshot)
        plan = management_demo.build_plan(values())
        sql = management_demo.build_apply_sql(plan, values(), {
            name: "bcrypt-hash" for name in plan["context"]["actors"]
        })
        self.assertTrue(sql.startswith("SET NAMES utf8mb4 COLLATE utf8mb4_general_ci;"))

    def test_preflight_requires_a_server_with_enforced_mysql_check_constraints(self):
        plan = management_demo.build_plan(values())
        self.assertEqual(management_demo.validate_preflight_records(plan, valid_preflight_records(plan)), [])
        for version, comment in (("5.7.44", "MySQL Community Server - GPL"),
                                 ("8.0.15", "MySQL Community Server - GPL"),
                                 ("10.11.6-MariaDB", "MariaDB Server"),
                                 ("unknown", "unknown")):
            with self.subTest(version=version):
                records = valid_preflight_records(plan)
                records[0]["record"] = {"version": version, "versionComment": comment}
                self.assertEqual(management_demo.validate_preflight_records(plan, records),
                                 ["database:requires-mysql8-check-constraints"])
        records = valid_preflight_records(plan)[1:]
        self.assertIn("database:requires-mysql8-check-constraints",
                      management_demo.validate_preflight_records(plan, records))

    def test_preflight_refuses_changed_permission_mapping(self):
        plan = management_demo.build_plan(values())
        records = valid_preflight_records(plan)
        platform_row = next(row for row in records if row["actor"] == "review:audit")
        platform_row["record"]["uri"] = "/m/reviews/page"
        conflicts = management_demo.validate_preflight_records(plan, records)
        self.assertEqual(conflicts, ["permission:review:audit"])

    def test_identity_collision_stops_before_write_and_keeps_recovery_record(self):
        plan = management_demo.build_plan(values())
        records = valid_preflight_records(plan)
        actor = plan["context"]["actors"]["merchantManager"]
        records.append({
            "kind": "auth_account", "actor": "merchantManager",
            "record": {
                "uid": "9000000000001", "username": actor["principal"], "sysType": 1,
                "userId": "9000000000002", "tenantId": actor["tenantId"], "isAdmin": 0, "status": 1,
            },
        })
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / ".env").write_text("# offline test only\n", encoding="utf-8")
            context_path = root / "infra/local/.runtime/management-demo-context.json"
            journal_path = root / "infra/local/.runtime/management-demo-prepare-state.json"
            calls = []

            def fake_sql_runner(_root, sql):
                calls.append(sql)
                return to_mysql_output(records)

            def password_for(identity):
                return "Consu!123" if identity["sysType"] == 0 else (
                    "Plat123" if identity["sysType"] == 2 else "Merchant_1"
                )

            with self.assertRaisesRegex(management_demo.PreparationError, "preflight rejected"):
                management_demo.apply_plan(
                    plan, values(), root=root, sql_runner=fake_sql_runner,
                    password_resolver=password_for, password_hasher=lambda _password: "bcrypt-hash",
                    context_path=context_path, journal_path=journal_path,
                )
            self.assertEqual(len(calls), 1)
            self.assertNotIn("START TRANSACTION", calls[0])
            self.assertFalse(context_path.exists())
            journal = json.loads(journal_path.read_text(encoding="utf-8"))
            self.assertEqual(journal["phase"], "PREFLIGHT_REJECTED")
            self.assertIn("identity:merchantManager:auth_account", journal["conflicts"])

    def test_context_contract_uses_string_ids_and_keeps_password_out(self):
        plan = management_demo.build_plan(values())
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "management-demo-context.json"
            path.write_text(json.dumps(plan["context"], ensure_ascii=False), encoding="utf-8")
            loaded = context_module.load_context(path)
            self.assertEqual(loaded["schemaVersion"], 1)
            self.assertEqual(set(loaded["actors"]), set(context_module.ACTOR_NAMES))
            serialized = path.read_text(encoding="utf-8")
            self.assertNotIn("password\":", serialized)
            self.assertIn("passwordEnvKey", serialized)
            loaded["actors"]["consumerOwner"]["userId"] = 9920000000006
            path.write_text(json.dumps(loaded), encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "decimal string"):
                context_module.load_context(path)

    def test_reused_account_requires_matching_credentials_without_publishing_hashes(self):
        plan = management_demo.build_plan(values())
        manager = plan["context"]["actors"]["merchantManager"]
        records = valid_preflight_records(plan)
        records.append({
            "kind": "auth_account", "actor": "merchantManager",
            "record": {
                "uid": manager["uid"], "username": manager["principal"], "sysType": 1,
                "userId": manager["userId"], "tenantId": manager["tenantId"],
                "isAdmin": 0, "status": 1, "passwordHash": "existing-private-bcrypt-hash",
            },
        })
        for matches in (False, True):
            with self.subTest(matches=matches), tempfile.TemporaryDirectory() as directory:
                root = Path(directory)
                (root / ".env").write_text("# offline test only\n", encoding="utf-8")
                runtime = root / "infra/local/.runtime"
                context_path = runtime / "management-demo-context.json"
                journal_path = runtime / "management-demo-prepare-state.json"
                calls = []
                checked_credentials = []

                def runner(_root, sql):
                    calls.append(sql)
                    return ("MANAGEMENT_DEMO_APPLY_OK\n" if "MANAGEMENT_DEMO_APPLY_OK" in sql
                            else to_mysql_output(records))

                def verify(password, stored_hash):
                    checked_credentials.append((password, stored_hash))
                    return matches

                def password_for(actor):
                    return "Consu!123" if actor["sysType"] == 0 else (
                        "Plat123" if actor["sysType"] == 2 else "Merchant_1"
                    )

                kwargs = dict(root=root, sql_runner=runner, password_resolver=password_for,
                              password_hasher=lambda _password: "new-private-bcrypt-hash",
                              password_verifier=verify, context_path=context_path,
                              journal_path=journal_path)
                if matches:
                    management_demo.apply_plan(plan, values(), **kwargs)
                    self.assertTrue(context_path.is_file())
                    self.assertEqual(len(calls), 2)
                else:
                    with self.assertRaisesRegex(management_demo.PreparationError, "credentials do not match"):
                        management_demo.apply_plan(plan, values(), **kwargs)
                    self.assertFalse(context_path.exists())
                    self.assertEqual(len(calls), 1)
                self.assertEqual(checked_credentials, [("Merchant_1", "existing-private-bcrypt-hash")])
                journal_text = journal_path.read_text(encoding="utf-8")
                self.assertNotIn("existing-private-bcrypt-hash", journal_text)
                self.assertNotIn("new-private-bcrypt-hash", journal_text)
                self.assertNotIn("Merchant_1", journal_text)
                if context_path.is_file():
                    self.assertNotIn("bcrypt-hash", context_path.read_text(encoding="utf-8"))

    def test_password_resolution_reads_local_file_without_serializing_it(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / ".env"
            path.write_text("MORROW_MGMT_TEST_PASSWORD=LocalOnly123!\n", encoding="utf-8")
            password = context_module.resolve_password(
                {"passwordEnvKey": "MORROW_MGMT_TEST_PASSWORD"}, path
            )
            self.assertEqual(password, "LocalOnly123!")

    def test_database_unknown_keeps_journal_and_does_not_publish_context(self):
        plan = management_demo.build_plan(values())
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / ".env").write_text("# offline test only\n", encoding="utf-8")
            runtime = root / "infra/local/.runtime"
            context_path = runtime / "management-demo-context.json"
            journal_path = runtime / "management-demo-prepare-state.json"
            calls = {"count": 0}

            def fake_sql_runner(_root, sql):
                calls["count"] += 1
                if "MANAGEMENT_DEMO_APPLY_OK" in sql:
                    raise management_demo.DatabaseCommandError("simulated transport uncertainty")
                return to_mysql_output(valid_preflight_records(plan))

            def password_for(actor):
                return "Consu!123" if actor["sysType"] == 0 else (
                    "Plat123" if actor["sysType"] == 2 else "Merchant_1"
                )

            with self.assertRaises(management_demo.DatabaseCommandError):
                management_demo.apply_plan(
                    plan, values(), root=root, sql_runner=fake_sql_runner,
                    password_resolver=password_for, password_hasher=lambda _password: "bcrypt-hash",
                    context_path=context_path, journal_path=journal_path,
                )
            self.assertEqual(calls["count"], 2)
            self.assertFalse(context_path.exists())
            journal = json.loads(journal_path.read_text(encoding="utf-8"))
            self.assertEqual(journal["phase"], "APPLY_OUTCOME_UNKNOWN")
            self.assertIn("Rerun", journal["recovery"])
            self.assertNotIn("password", json.dumps(journal).casefold())

    def test_successful_orchestration_writes_context_only_after_confirmation(self):
        plan = management_demo.build_plan(values())
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / ".env").write_text("# offline test only\n", encoding="utf-8")
            runtime = root / "infra/local/.runtime"
            calls = {"count": 0}
            apply_sql = []

            def fake_sql_runner(_root, sql):
                calls["count"] += 1
                if "MANAGEMENT_DEMO_APPLY_OK" in sql:
                    apply_sql.append(sql)
                    return "MANAGEMENT_DEMO_APPLY_OK\n"
                return to_mysql_output(valid_preflight_records(plan))

            def password_for(actor):
                return "Consu!123" if actor["sysType"] == 0 else (
                    "Plat123" if actor["sysType"] == 2 else "Merchant_1"
                )

            context_path = runtime / "management-demo-context.json"
            journal_path = runtime / "management-demo-prepare-state.json"
            management_demo.apply_plan(
                plan, values(), root=root, sql_runner=fake_sql_runner,
                password_resolver=password_for, password_hasher=lambda _password: "bcrypt-hash",
                context_path=context_path, journal_path=journal_path,
            )
            management_demo.apply_plan(
                plan, values(), root=root, sql_runner=fake_sql_runner,
                password_resolver=password_for, password_hasher=lambda _password: "bcrypt-hash",
                context_path=context_path, journal_path=journal_path,
            )
            loaded = context_module.load_context(context_path)
            self.assertEqual(loaded["datasetId"], plan["datasetId"])
            journal = json.loads(journal_path.read_text(encoding="utf-8"))
            self.assertEqual(journal["phase"], "READY")
            self.assertEqual(journal["seedAuthorizationSnapshot"], "unchanged")
            self.assertEqual(calls["count"], 4)
            self.assertEqual(len(apply_sql), 2)
            self.assertEqual(apply_sql[0], apply_sql[1])
            self.assertIn("INSERT IGNORE INTO mall4cloud_auth.auth_account", apply_sql[0])
            self.assertNotIn("bcrypt-hash", context_path.read_text(encoding="utf-8"))


if __name__ == "__main__":
    unittest.main()
