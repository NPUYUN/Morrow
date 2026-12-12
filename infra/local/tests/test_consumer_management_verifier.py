import importlib.util
import json
from pathlib import Path
import unittest
from unittest.mock import patch

SCRIPT = Path(__file__).resolve().parents[1] / "scripts/verify-consumer-management.py"
spec = importlib.util.spec_from_file_location("consumer_management_verifier", SCRIPT)
verify = importlib.util.module_from_spec(spec)
spec.loader.exec_module(verify)
DEMO = verify.helpers()


def checked_save(state):
    # Exercise the same guard as the real journal, rather than replacing it with a no-op.
    DEMO.no_secrets(state)
    durable = json.dumps(state)
    if any(value in durable for value in ("signature=", "X-Amz-", "uploadUrl", "Content-Type")):
        raise AssertionError("signed ticket data reached durable state")


class FakeClient:
    def __init__(self):
        self.calls = []

    def success(self, method, path, token, *args, **kwargs):
        self.calls.append((method, path))
        if path.endswith("upload-ticket"):
            return {"fileId": "42", "uploadUrl": "http://127.0.0.1:9000/private/object?signature=temporary", "headers": {"Content-Type": "image/png"}}
        if path.endswith("complete"):
            return {"fileId": "42", "status": "PROCESSING"}
        return {"fileId": "42", "status": "READY", "url": "http://127.0.0.1:9000/public/object"}


class ConsumerVerifierTests(unittest.TestCase):
    def test_failed_write_is_only_resolved_after_proof_and_original_intention_completion(self):
        state = {"checks": {"failed-write": False, "read": True},
                 "intents": {"save": {"completed": False}},
                 "recoveredChecks": {"failed-write": {"operation": "save", "noWriteProof": {"undoRows": 0}}}}
        self.assertFalse(all(verify.active_checks(state).values()))
        state["intents"]["save"]["completed"] = True
        self.assertEqual(verify.active_checks(state), {"read": True})
        state["recoveredChecks"]["failed-write"].pop("noWriteProof")
        self.assertFalse(all(verify.active_checks(state).values()))

    def test_valid_profile_owner_is_frozen_without_truncating_the_context_marker(self):
        marker = "MDM1:management-demo-01:consumerOwner"
        profiles = {"buyer": {"userId": "9920000000006", "nickname": marker},
                    "other": {"userId": "9910000000001", "nickname": "独立合成消费者"}}
        state = {}
        owner = verify.freeze_profile_owner(state, profiles)
        self.assertEqual("profileBuyer", owner["actor"])
        self.assertEqual("other", owner["sourceActor"])
        self.assertEqual("9910000000001", owner["userId"])
        self.assertEqual(marker, profiles["buyer"]["nickname"])
        changed = {**profiles, "other": {"userId": "999", "nickname": "其他账号"}}
        with self.assertRaisesRegex(RuntimeError, "identity differs"):
            verify.freeze_profile_owner(state, changed)

    def test_no_valid_fixture_nickname_stops_instead_of_silently_shortening_a_marker(self):
        profiles = {"buyer": {"userId": "1", "nickname": "x"*37}, "other": {"userId": "2", "nickname": "y"*21}}
        with self.assertRaisesRegex(RuntimeError, "do not truncate"):
            verify.freeze_profile_owner({}, profiles)

    def test_resume_only_exits_before_loading_context_or_credentials(self):
        with patch.object(verify, "helpers") as helpers:
            with self.assertRaises(SystemExit) as error:
                verify.main(["--resume"])
            self.assertEqual(2, error.exception.code)
            helpers.assert_not_called()

    def test_put_rejects_credentials_and_nonlocal_or_redirect_targets_before_io(self):
        for ticket in ({"uploadUrl": "https://external.example/image"},
                       {"uploadUrl": "http://user:pass@localhost:9000/image"},
                       {"uploadUrl": "http://127.0.0.1:9000/image", "headers": {"Authorization": "mall-token"}},
                       {"uploadUrl": "http://127.0.0.1:9000/image", "headers": {"Cookie": "session=secret"}}):
            with patch.object(verify, "build_opener") as network:
                with self.assertRaises(RuntimeError):
                    verify.signed_put(ticket, verify.PNG)
                network.assert_not_called()

    def test_ready_upload_keeps_signed_ticket_only_in_memory_and_resume_reuses_same_file(self):
        client, state = FakeClient(), {}
        with patch.object(verify, "signed_put") as put:
            first = verify.upload_ready_image(DEMO, client, "not-persisted", "AVATAR", state, lambda: checked_save(state), "avatar")
            put.assert_called_once()
            self.assertEqual(verify.PNG, put.call_args.args[1])
            self.assertNotIn("uploadUrl", state["fileIntents"]["avatar"]["ticket"]["result"])
            previous = list(client.calls)
            second = verify.upload_ready_image(DEMO, client, "another-token", "AVATAR", state, lambda: checked_save(state), "avatar")
            self.assertEqual(first, second)
            self.assertEqual(previous, client.calls)
            self.assertNotIn("not-persisted", str(state))

    def test_unknown_complete_retains_original_key_and_stops_without_a_new_ticket(self):
        client, state = FakeClient(), {}
        original = client.success
        with patch.object(verify, "signed_put"), patch.object(client, "success", wraps=client.success) as call:
            def uncertain(method, path, token, *args, **kwargs):
                if path.endswith("complete"):
                    raise RuntimeError("unknown write")
                return original(method, path, token, *args, **kwargs)
            call.side_effect = uncertain
            with self.assertRaisesRegex(RuntimeError, "unknown write"):
                verify.upload_ready_image(DEMO, client, "token", "AVATAR", state, lambda: checked_save(state), "avatar")
            key = state["fileIntents"]["avatar"]["completeKey"]
            count = len(client.calls)
            with self.assertRaisesRegex(RuntimeError, "uncertain FILE intention"):
                verify.upload_ready_image(DEMO, client, "token", "AVATAR", state, lambda: checked_save(state), "avatar")
            self.assertEqual(count, len(client.calls))
            self.assertEqual(key, state["fileIntents"]["avatar"]["completeKey"])

    def test_file_journal_cannot_be_reused_by_a_different_owner(self):
        client,state=FakeClient(),{}
        pending=verify.upload_ready_image(DEMO,client,"token","AVATAR",state,lambda:checked_save(state),"pending",prepare_only=True,owner_user_id="1")
        self.assertEqual("42",pending["fileId"])
        self.assertEqual({"fileId":"42"},state["fileIntents"]["pending"]["ticket"]["result"])
        before=list(client.calls)
        with self.assertRaisesRegex(RuntimeError,"file owner identity changed"):
            verify.upload_ready_image(DEMO,client,"token","AVATAR",state,lambda:checked_save(state),"pending",prepare_only=True,owner_user_id="2")
        self.assertEqual(before,client.calls)

    def test_resume_after_ticket_without_put_retains_the_original_id_and_stops(self):
        client,state=FakeClient(),{}
        verify.upload_ready_image(DEMO,client,"token","AVATAR",state,lambda:checked_save(state),"ticket-only",prepare_only=True)
        calls=list(client.calls)
        with patch.object(verify,"signed_put") as put:
            with self.assertRaisesRegex(RuntimeError,"preserve fileId=42"):
                verify.upload_ready_image(DEMO,client,"token","AVATAR",state,lambda:checked_save(state),"ticket-only")
            put.assert_not_called()
        self.assertEqual(calls,client.calls)
        self.assertEqual("42",state["fileIntents"]["ticket-only"]["ticket"]["result"]["fileId"])


if __name__ == "__main__":
    unittest.main()
