from __future__ import annotations

import json
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[3]
MIGRATION = ROOT / "database" / "migrations" / "20261231_merchant_order_internal_notes.sql"
REGISTRY = ROOT / "infra" / "local" / "migration-registry.json"


class MerchantInternalNoteMigrationTests(unittest.TestCase):
    def test_private_note_storage_is_registered_and_separate(self) -> None:
        sql = MIGRATION.read_text(encoding="utf-8")
        registry = json.loads(REGISTRY.read_text(encoding="utf-8"))
        entry = next(item for item in registry["migrations"] if item["id"] == MIGRATION.name)
        self.assertEqual((entry["order"], entry["phase"]), (750, "features"))
        self.assertIn("USE mall4cloud_order;", sql)
        self.assertIn("CREATE TABLE IF NOT EXISTS order_merchant_internal_note", sql)
        self.assertIn("note VARCHAR(1000) NOT NULL", sql)
        self.assertIn("PRIMARY KEY (order_id)", sql)

    def test_note_write_permission_is_scoped_to_existing_read_and_ship_roles(self) -> None:
        sql = MIGRATION.read_text(encoding="utf-8")
        self.assertIn("'order:note:write','编辑订单内部备注','/m/order/*/internal-note',3", sql)
        self.assertIn("shipping.permission='order:ship'", sql)
        self.assertIn("order_read.permission='order:read'", sql)
        self.assertIn("shipping.biz_type=1", sql)
        self.assertIn("order_read.biz_type=1", sql)
        self.assertNotIn("VALUES (148,1,'order:read'", sql)


if __name__ == "__main__":
    unittest.main()
