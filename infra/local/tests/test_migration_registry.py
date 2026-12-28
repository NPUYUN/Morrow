from __future__ import annotations

import csv
import json
import re
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[3]
REGISTRY_PATH = ROOT / "infra" / "local" / "migration-registry.json"


class MigrationRegistryTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.registry = json.loads(REGISTRY_PATH.read_text(encoding="utf-8"))

    def test_order_and_ids_are_unique_and_stable(self) -> None:
        entries = self.registry["migrations"]
        orders = [entry["order"] for entry in entries]
        ids = [entry["id"] for entry in entries] + [self.registry["historyMigration"]]
        self.assertEqual(sorted(orders), orders)
        self.assertEqual(len(orders), len(set(orders)))
        self.assertEqual(len(ids), len(set(ids)))
        for entry in entries:
            self.assertIn(entry["phase"], {"core", "guarded-order", "guarded-payment", "guarded-recovery", "features"})
            self.assertRegex(entry["id"], r"^[A-Za-z0-9_.-]+\.sql$")

    def test_every_migration_file_is_registered_once(self) -> None:
        registered = {entry["id"] for entry in self.registry["migrations"]}
        registered.add(self.registry["historyMigration"])
        actual = {path.name for path in (ROOT / "database" / "migrations").glob("*.sql")}
        self.assertEqual(actual, registered)
        for name in registered:
            self.assertTrue((ROOT / "database" / "migrations" / name).is_file(), name)

    def test_base_schema_inventory_exists(self) -> None:
        self.assertEqual(
            self.registry["baseSchemas"],
            [
                "database/mall4cloud-all.sql",
                "database/upstream-middleware/mall4cloud_nacos.sql",
                "database/upstream-middleware/mall4cloud_seata.sql",
            ],
        )
        for path in self.registry["baseSchemas"]:
            self.assertTrue((ROOT / path).is_file(), path)

    def test_transaction_recovery_migrations_remain_ordered(self) -> None:
        by_phase = {entry["phase"]: entry for entry in self.registry["migrations"]}
        self.assertLess(by_phase["core"]["order"], by_phase["guarded-order"]["order"])
        self.assertLess(by_phase["guarded-order"]["order"], by_phase["guarded-payment"]["order"])
        self.assertLess(by_phase["guarded-payment"]["order"], by_phase["guarded-recovery"]["order"])
        self.assertLess(by_phase["guarded-recovery"]["order"], by_phase["features"]["order"])

    def test_platform_menu_repair_matches_only_the_original_seed_labels(self) -> None:
        filename = "20261228_platform_menu_mojibake_repair.sql"
        entry = next(m for m in self.registry["migrations"] if m["id"] == filename)
        self.assertEqual((entry["order"], entry["phase"]), (740, "features"))
        sql = (ROOT / "database" / "migrations" / filename).read_text(encoding="utf-8")
        seed = (ROOT / "database" / "mall4cloud-all.sql").read_text(encoding="utf-8")
        records = re.findall(r"INSERT INTO `menu` VALUES \((.*)\);", seed)
        rows = csv.reader(records, quotechar="'", skipinitialspace=True)
        # English route names differ from the label and must not be rewritten.
        expected = [(row[0], str(int(row[11] == row[12])), row[12]) for row in rows if row[4] == "2"]
        targets = re.findall(
            r"SELECT (\d+)(?: AS menu_id)?, ([01])(?: AS fix_name)?, _utf8mb4'([^']+)'", sql
        )
        self.assertEqual(len(expected), 16)
        self.assertCountEqual(targets, expected)
        self.assertIn("USE mall4cloud_rbac;", sql)
        self.assertIn("WHERE m.biz_type = 2", sql)
        self.assertIn("CONVERT(CAST(seed.label AS BINARY) USING latin1)", sql)
        self.assertIn("IF(repair.fix_name = 1 AND HEX(m.name) = repair.bad_hex, repair.label, m.name)", sql)
        self.assertIn("IF(HEX(m.title) = repair.bad_hex, repair.label, m.title)", sql)

    def test_local_runners_use_the_same_registry_and_checksum_ledger(self) -> None:
        prepare = (ROOT / "infra" / "local" / "scripts" / "prepare.ps1").read_text(encoding="utf-8")
        apply = (ROOT / "infra" / "local" / "scripts" / "apply-migrations.ps1").read_text(encoding="utf-8")
        self.assertIn("migration-registry.json", prepare)
        self.assertIn("migration-registry.json", apply)
        self.assertIn("morrow_schema_history", apply)
        self.assertIn("Get-FileHash", apply)
        self.assertIn("status --porcelain --untracked-files=all", apply)
        self.assertIn("$commit = 'uncommitted'", apply)
        self.assertIn("Unregistered migration files block", prepare)


if __name__ == "__main__":
    unittest.main()
