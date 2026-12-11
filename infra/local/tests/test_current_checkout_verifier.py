import copy
import importlib.util
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import Mock, patch

PATH = Path(__file__).resolve().parents[1] / "scripts/verify-current-checkout.py"
spec = importlib.util.spec_from_file_location("current_checkout_verifier", PATH)
verify = importlib.util.module_from_spec(spec); spec.loader.exec_module(verify)


class CurrentCheckoutVerifierTests(unittest.TestCase):
    def state(self):
        return {"consumerId": "7", "runId": "cc_" + "a" * 32, "shopId": "9", "skuId": "12", "intents": {}}

    def test_no_flag_or_resume_alone_never_reads_context_or_credentials(self):
        with patch.object(verify, "helpers", side_effect=AssertionError("must not load credentials")):
            for arguments in ([], ["--resume"], ["--postfix-regression"], ["--postfix-regression", "--resume"]):
                with self.assertRaises(SystemExit) as error: verify.main(arguments)
                self.assertEqual(error.exception.code, 2)

    def test_postfix_never_bypasses_an_unfinished_original_or_loads_credentials(self):
        with tempfile.TemporaryDirectory() as directory:
            original = Path(directory) / "current-checkout-state.json"
            with patch.object(verify, "STATE", original), patch.object(verify, "helpers", side_effect=AssertionError("must not load credentials")) as helper:
                for parent in (None, {"runId": self.state()["runId"], "completed": False},
                               {"runId": self.state()["runId"], "completed": "true"}):
                    if parent is not None: original.write_text(json.dumps(parent), encoding="utf-8")
                    before = original.read_bytes() if original.exists() else None
                    with self.assertRaises(RuntimeError): verify.run(postfix_regression=True)
                    self.assertEqual(original.read_bytes() if original.exists() else None, before)
                helper.assert_not_called()

    def test_postfix_has_fixed_files_frozen_parent_and_resume_cannot_create_or_switch_intention(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory); runtime = root / "infra/local/.runtime"; runtime.mkdir(parents=True)
            original, report = runtime / "current-checkout-state.json", runtime / "current-checkout-http.json"
            postfix, postfix_report = runtime / "current-checkout-postfix-state.json", runtime / "current-checkout-postfix-http.json"
            original.write_text(json.dumps({"runId": self.state()["runId"], "completed": True}), encoding="utf-8")
            report.write_text(json.dumps({"result": "PASS"}), encoding="utf-8")
            original_bytes, report_bytes = original.read_bytes(), report.read_bytes()
            with patch.multiple(verify, ROOT=root, STATE=original, REPORT=report, POSTFIX_STATE=postfix, POSTFIX_REPORT=postfix_report):
                selected_state, selected_report, lineage = verify.audit_paths(True, False)
                self.assertEqual((selected_state, selected_report), (postfix, postfix_report))
                self.assertEqual(lineage["parentRunId"], self.state()["runId"])
                self.assertEqual(lineage["parentAudit"]["state"], "infra/local/.runtime/current-checkout-state.json")
                self.assertEqual(lineage["parentAudit"]["report"], "infra/local/.runtime/current-checkout-http.json")
                self.assertEqual(len(lineage["parentAudit"]["stateSha256"]), 64)
                with self.assertRaises(RuntimeError): verify.audit_paths(True, True)
                saved = {**self.state(), **lineage}; postfix.write_text(json.dumps(saved), encoding="utf-8")
                resumed_lineage = verify.audit_paths(True, True)[2]
                verify.require_lineage(saved, resumed_lineage)
                changed = copy.deepcopy(saved); changed["parentRunId"] = "cc_" + "b" * 32
                with self.assertRaises(RuntimeError): verify.require_lineage(changed, resumed_lineage)
                changed = copy.deepcopy(saved); changed["purpose"] = "replace an uncertain original order"
                with self.assertRaises(RuntimeError): verify.require_lineage(changed, resumed_lineage)
                self.assertEqual(original.read_bytes(), original_bytes)
                self.assertEqual(report.read_bytes(), report_bytes)

    def test_unknown_quote_is_never_posted_again_and_keeps_original_body(self):
        state = self.state(); body = {"skuId": "12", "count": 1, "addressId": "8"}
        operation = verify.freeze_intent(state, "quote", "POST", "/quote", body)
        saved = []; send = Mock(side_effect=TimeoutError("uncertain"))
        with self.assertRaises(TimeoutError): verify.write_intent(operation, send, lambda: saved.append(copy.deepcopy(operation)))
        self.assertTrue(saved[0]["attempted"])
        with self.assertRaises(RuntimeError): verify.write_intent(operation, send, lambda: None, True, lambda: None)
        self.assertEqual(send.call_count, 1)
        recovered = verify.write_intent(operation, send, lambda: None, True, lambda: {"quoteId": "original"})
        self.assertEqual(recovered["quoteId"], "original"); self.assertEqual(send.call_count, 1)
        body["count"] = 2
        self.assertEqual(operation["body"]["count"], 1)
        with self.assertRaises(RuntimeError): verify.freeze_intent(state, "quote", "POST", "/quote", body)

    def test_idempotent_resume_queries_first_and_reuses_actor_body_key(self):
        state = self.state(); operation = verify.freeze_intent(state, "submit", "POST", "/submit", {"quoteId": "one"})
        operation["attempted"] = True; events = []
        def recover(): events.append("query-original"); return None
        def send(method, path, body, key):
            events.append((method, path, body, key)); return {"orders": [{"orderId": "99"}]}
        original = copy.deepcopy(operation)
        result = verify.write_intent(operation, send, lambda: None, True, recover, True)
        self.assertEqual(events[0], "query-original")
        self.assertEqual(events[1], (original["method"], original["path"], original["body"], original["key"]))
        self.assertEqual(operation["actorId"], "7"); self.assertTrue(operation["completed"])
        self.assertEqual(result["orders"][0]["orderId"], "99")
        state["consumerId"] = "8"
        with self.assertRaises(RuntimeError): verify.freeze_intent(state, "submit", "POST", "/submit", {"quoteId": "one"})

    def test_stock_and_quote_reject_nonconserving_or_marketing_inputs(self):
        sql = Mock(); sql.query.return_value = "10\t9\t1"
        self.assertEqual(verify.stock_snapshot(sql, "12"), {"actual": 10, "available": 9, "reserved": 1})
        sql.query.return_value = "10\t10\t1"
        with self.assertRaises(RuntimeError): verify.stock_snapshot(sql, "12")
        for invalid in ("0", "01", "12 OR 1=1", "9223372036854775808"):
            with self.assertRaises(RuntimeError): verify.valid_id(invalid)
        value = {"shops": [{"shopId": "9", "items": [{"skuId": "12", "count": 1, "priceSource": "BASE", "unitPriceFee": 100, "itemTotalFee": 100}], "goodsFee": 100, "freightFee": 5, "payableFee": 105}], "goodsFee": 100, "freightFee": 5, "payableFee": 105, "discountFee": 0, "pointsFee": 0, "pointsUsed": 0}
        verify.verify_quote(value, self.state())
        value["pointsFee"] = 1
        with self.assertRaises(RuntimeError): verify.verify_quote(value, self.state())
        value["pointsFee"] = 0; value["shops"][0]["items"][0]["priceSource"] = "ACTIVITY"
        with self.assertRaises(RuntimeError): verify.verify_quote(value, self.state())


if __name__ == "__main__": unittest.main()
