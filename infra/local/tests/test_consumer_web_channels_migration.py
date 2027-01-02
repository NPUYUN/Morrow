import json
from pathlib import Path
import unittest


ROOT = Path(__file__).resolve().parents[3]
MIGRATION = "20270101_consumer_web_channels.sql"


class ConsumerWebChannelsMigrationTest(unittest.TestCase):
    def test_additive_tables_and_no_invented_history(self):
        registry = json.loads((ROOT / "infra/local/migration-registry.json").read_text(encoding="utf-8"))
        entries = [m for m in registry["migrations"] if m["id"] == MIGRATION]
        self.assertEqual(entries, [{"id": MIGRATION, "phase": "features", "order": 760}])
        sql = (ROOT / "database/migrations" / MIGRATION).read_text(encoding="utf-8")
        self.assertIn("USE mall4cloud_user;\nCREATE TABLE IF NOT EXISTS consumer_registration_channel", sql)
        self.assertIn("USE mall4cloud_auth;\nCREATE TABLE IF NOT EXISTS consumer_login_log", sql)
        self.assertIn("PRIMARY KEY (user_id)", sql)
        self.assertIn("KEY idx_consumer_login_time (user_id,login_time)", sql)
        self.assertNotRegex(sql.lower(), r"\b(drop|insert|update|delete|alter|phone|password|user_agent|token)\b")
