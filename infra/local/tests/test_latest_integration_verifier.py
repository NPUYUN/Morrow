import importlib.util
from pathlib import Path
import unittest
from unittest.mock import patch

SCRIPT = Path(__file__).resolve().parents[1] / "scripts/verify-latest-integration.py"
spec = importlib.util.spec_from_file_location("latest_verifier", SCRIPT)
verify = importlib.util.module_from_spec(spec)
spec.loader.exec_module(verify)


class LatestVerifierTests(unittest.TestCase):
    def test_no_authorization_and_resume_alone_never_load_context_or_credentials(self):
        with patch.object(verify, "run") as run:
            for args in ([], ["--resume"]):
                with self.assertRaises(SystemExit) as failure:
                    verify.main(args)
                self.assertEqual(failure.exception.code, 2)
            run.assert_not_called()

    def test_gateway_cannot_leak_authentication_to_external_or_credential_authorities(self):
        verify.local_gateway("http://127.0.0.1:8000")
        for address in ("https://example.com:8000", "http://localhost.evil:8000", "http://token@localhost:8000", "http://localhost:8000/?token=bad", "file:///tmp"):
            with self.assertRaises(RuntimeError): verify.local_gateway(address)

    def test_unknown_write_keeps_original_actor_body_and_version_without_another_call(self):
        state, calls = {"intents": {}}, []
        def uncertain(*args):
            calls.append(args)
            raise TimeoutError("uncertain")
        body = {"ids": ["31"], "all": False}
        with self.assertRaises(TimeoutError):
            verify.persisted_write(state, lambda: None, uncertain, "read", "PUT", "/a/messages/read", body, "buyer", "20")
        body["ids"][0] = "32"
        self.assertEqual(state["intents"]["read"]["body"]["ids"], ["31"])
        with self.assertRaises(RuntimeError):
            verify.persisted_write(state, lambda: None, uncertain, "read", "PUT", "/a/messages/read", {"ids": ["31"], "all": False}, "buyer", "20")
        with self.assertRaises(RuntimeError):
            verify.persisted_write(state, lambda: None, uncertain, "read", "PUT", "/a/messages/read", {"ids": ["31"], "all": False}, "other", "21")
        self.assertEqual(len(calls), 1)

    def test_message_sql_cannot_change_real_events_or_existing_data(self):
        demo = verify.load("latest_verifier_test_demo", SCRIPT.parent / "prepare-management-aftersale-demo.py")
        state = {"runId": "cm_123456abc", "buyerId": "20"}
        sql, _ = verify.message_fixture_sql(demo, state)
        self.assertEqual(verify.message_spec(state)["source"], "AUDIT")
        self.assertIn(demo.sql_text("AUDIT"), sql)
        self.assertIn("'SYSTEM'", sql)
        self.assertIn("status=1", sql)
        self.assertIn("latest_message_guard", sql)
        self.assertNotIn("UPDATE ", sql)
        self.assertNotIn("DELETE ", sql)
        self.assertNotIn("payment", sql.split("VALUES(")[0])
        state["buyerId"] = "20; DELETE FROM consumer_message"
        with self.assertRaises(RuntimeError): verify.message_fixture_sql(demo, state)


if __name__ == "__main__": unittest.main()
