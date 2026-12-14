from __future__ import annotations

import ast
import json
import re
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[3]
BACKUP = ROOT / "infra/backup"


class BackupRestoreContractTests(unittest.TestCase):
    def test_python_heredocs_are_valid_python(self) -> None:
        for script in (BACKUP / "backup-db.sh", BACKUP / "restore-db-isolated.sh"):
            content = script.read_text(encoding="utf-8")
            blocks = re.findall(r"<<'PY'\n(.*?)\nPY(?:\n|$)", content, re.S)
            self.assertTrue(blocks, script.name)
            for index, block in enumerate(blocks, 1):
                with self.subTest(script=script.name, block=index):
                    ast.parse(block)

    def test_every_recovery_count_targets_a_registered_schema_table(self) -> None:
        sql_sources = [ROOT / "database/mall4cloud-all.sql"]
        sql_sources.extend((ROOT / "database/upstream-middleware").glob("*.sql"))
        sql_sources.extend((ROOT / "database/migrations").glob("*.sql"))
        source = "\n".join(path.read_text(encoding="utf-8", errors="replace") for path in sql_sources)
        query = (BACKUP / "critical-counts.sql").read_text(encoding="utf-8")
        tables = re.findall(r"SELECT\s+'([a-z0-9_]+)\.([a-z0-9_]+)',COUNT\(\*\)", query, re.I)
        self.assertGreater(len(tables), 40)
        for schema, table in tables:
            with self.subTest(schema=schema, table=table):
                self.assertRegex(source, rf"(?is)CREATE\s+TABLE(?:\s+IF\s+NOT\s+EXISTS)?\s+[`]?{re.escape(table)}[`]?\s*\(")

    def test_recovery_summary_tables_are_counted_as_critical(self) -> None:
        query = (BACKUP / "recovery-summaries.sql").read_text(encoding="utf-8")
        critical = (BACKUP / "critical-counts.sql").read_text(encoding="utf-8")
        required = (
            "morrow_points_batch",
            "morrow_points_reservation",
            "morrow_marketing_coupon_instance",
            "morrow_marketing_coupon_reservation",
            "morrow_marketing_coupon_ledger",
            "morrow_marketing_activity_reservation",
            "checkout_aftersale_refund",
            "order_item_refund_ledger",
            "inventory_ledger",
            "morrow_file_reference",
        )
        for table in required:
            with self.subTest(table=table):
                self.assertIn(table, query)
                self.assertIn(table, critical)

    def test_backup_has_explicit_pause_encrypt_and_seven_day_retention(self) -> None:
        script = (BACKUP / "backup-db.sh").read_text(encoding="utf-8")
        for fragment in (
            "BACKUP_MORROW_DATABASES",
            "retention_days == 7",
            "--single-transaction",
            "age -r",
            "global_table",
            "${app_services[@]}",
            "restore_application_services",
            "morrow-config-$stamp.tar.gz.age",
            'backup_safety.py" prune',
        ):
            with self.subTest(fragment=fragment):
                self.assertIn(fragment, script)

    def test_restore_isolated_and_never_deletes_recovery_volume(self) -> None:
        script = (BACKUP / "restore-db-isolated.sh").read_text(encoding="utf-8")
        self.assertIn("--network none", script)
        self.assertIn("--config-target", script)
        self.assertIn("morrow_schema_history", script)
        self.assertIn("criticalTableRows", script)
        self.assertIn("businessSummaries", script)
        self.assertNotRegex(script, r"docker\s+(?:volume|container)\s+rm\b")
        self.assertNotRegex(script, r"docker\s+rm\b")

    def test_timer_and_settings_are_daily_and_secret_free(self) -> None:
        timer = (BACKUP / "systemd/morrow-db-backup.timer").read_text(encoding="utf-8")
        settings = (BACKUP / "backup-settings.example").read_text(encoding="utf-8")
        restore_settings = (BACKUP / "restore-settings.example").read_text(encoding="utf-8")
        self.assertIn("OnCalendar=*-*-* 02:15:00", timer)
        self.assertIn("MORROW_BACKUP_RETENTION_DAYS=7", settings)
        self.assertIn("MORROW_BACKUP_AGE_RECIPIENT=age1replace_with_approved_public_recipient", settings)
        for forbidden in ("MYSQL_ROOT_PASSWORD=", "MORROW_BACKUP_AGE_IDENTITY", "BEGIN PRIVATE KEY", "Bearer "):
            self.assertNotIn(forbidden, settings)
        self.assertIn("MORROW_BACKUP_AGE_IDENTITY_FILE=/run/secrets/morrow-age-identity", restore_settings)
        self.assertNotIn("BEGIN PRIVATE KEY", restore_settings)


if __name__ == "__main__":
    unittest.main()
