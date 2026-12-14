from __future__ import annotations

import contextlib
import importlib.util
import io
import json
import sys
import unittest
from pathlib import Path
from unittest import mock


ROOT = Path(__file__).resolve().parents[3]
SCRIPT = ROOT / "infra/local/scripts/audit-legacy-datetime.py"
spec = importlib.util.spec_from_file_location("audit_legacy_datetime", SCRIPT)
audit = importlib.util.module_from_spec(spec)
assert spec and spec.loader
spec.loader.exec_module(audit)


class LegacyDateTimeAuditTests(unittest.TestCase):
    def test_matching_trusted_time_is_consistent(self):
        self.assertEqual(audit.TIME_CONSISTENT,
                         audit.classify_datetime_pair(1_800_000_000, 1_800_000_045))

    def test_positive_and_negative_eight_hour_offsets_are_only_suspected(self):
        anchor = 1_800_000_000
        self.assertEqual(audit.PLUS_8,
                         audit.classify_datetime_pair(anchor + 28_800, anchor))
        self.assertEqual(audit.MINUS_8,
                         audit.classify_datetime_pair(anchor - 28_800, anchor))

    def test_confirmed_processing_delay_is_not_called_timezone_offset(self):
        anchor = 1_800_000_000
        processed = anchor + 3_600
        self.assertEqual(audit.ASYNC,
                         audit.classify_datetime_pair(processed, anchor, processed))
        # A plausible business delay without a same-business processing anchor
        # is deliberately not classified as either timezone direction.
        self.assertEqual(audit.UNKNOWN,
                         audit.classify_datetime_pair(processed, anchor))

    def test_multiple_independent_sources_can_conflict(self):
        self.assertEqual(audit.CONFLICT, audit.classify_multiple_sources([audit.TIME_CONSISTENT, audit.PLUS_8]))
        self.assertEqual(audit.TIME_CONSISTENT,
                         audit.classify_multiple_sources([audit.UNKNOWN, audit.TIME_CONSISTENT]))
        self.assertEqual(audit.UNKNOWN, audit.classify_multiple_sources([audit.UNKNOWN]))

    def test_missing_anchor_and_non_eight_hour_difference_remain_unknown(self):
        self.assertEqual(audit.UNKNOWN, audit.classify_datetime_pair(1_800_000_000, None))
        self.assertEqual(audit.UNKNOWN,
                         audit.classify_datetime_pair(1_800_000_000 + 5_400, 1_800_000_000))

    def test_plan_mode_does_not_claim_historical_rows_were_audited(self):
        report = audit.static_report(ROOT)
        self.assertEqual("NOT_RUN", report["liveDatabaseEvidence"])
        self.assertTrue(all(value is None for value in report["historicalClassification"].values()))
        rendered = json.dumps(report)
        self.assertNotIn("jdbc:mysql://", rendered)
        self.assertIn("does not prove a running JDBC session", report["jdbc"]["meaning"])

    def test_unanchored_datetime_fields_remain_unknown_with_counts(self):
        stats = audit.unanchored_time_statistics([
            {"table": "mall4cloud_order.order", "column": "cancel_time", "nonNullRows": 3},
            {"table": "mall4cloud_order.order_aftersale", "column": "create_time", "nonNullRows": 2},
            {"table": "mall4cloud_payment.checkout_refund", "column": "settled_at", "nonNullRows": 1},
            {"table": "mall4cloud_order.checkout_quote", "column": "create_time", "nonNullRows": 8},
        ])
        self.assertEqual(audit.UNKNOWN, stats["orderCancelShipReceive"]["classification"])
        self.assertEqual(3, stats["orderCancelShipReceive"]["nonNullDateValues"])
        self.assertEqual(2, stats["aftersale"]["nonNullDateValues"])
        self.assertEqual(1, stats["refund"]["nonNullDateValues"])
        self.assertEqual(0, stats["other"]["nonNullDateValues"])

    def test_live_mode_identity_failure_is_reported_not_run_without_querying(self):
        output = io.StringIO()
        with mock.patch.object(audit.preflight, "verify_compose_mysql",
                               side_effect=RuntimeError("Expected Compose MySQL service is not available; live database checks were not run.")), \
             mock.patch.object(sys, "argv", [str(SCRIPT), "--mode", "live"]), \
             contextlib.redirect_stdout(output):
            result = audit.main()
        payload = json.loads(output.getvalue())
        self.assertEqual(3, result)
        self.assertEqual("NOT_RUN", payload["liveDatabaseEvidence"])
        self.assertTrue(all(value is None for value in payload["historicalClassification"].values()))


if __name__ == "__main__":
    unittest.main(verbosity=2)
