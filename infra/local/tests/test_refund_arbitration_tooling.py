"""Offline protection tests: no gateway, Docker, credentials or database access."""
import contextlib
import importlib.util
import io
import json
from pathlib import Path
import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import patch


SOURCE = Path(__file__).resolve().parents[1] / "scripts/verify-refund-arbitration.py"
spec = importlib.util.spec_from_file_location("refund_arbitration_tool", SOURCE)
tool = importlib.util.module_from_spec(spec)
spec.loader.exec_module(tool)


class AddressClient:
    def __init__(self, rows=(), lose_response=False, commit=True):
        self.rows=[dict(row) for row in rows]
        self.lose_response=lose_response
        self.commit=commit
        self.posts=[]

    def success(self,method,path,token=None,body=None,**kwargs):
        if method=="GET":return [dict(row) for row in self.rows]
        if method!="POST" or path!="/mall4cloud_user/user_addr":raise AssertionError("unexpected address write")
        self.posts.append(dict(body))
        created={**body,"addrId":"9001","version":1,"isDefault":0 if self.rows else 1}
        if self.commit:self.rows.append(created)
        if self.lose_response:raise RuntimeError("unknown response")
        return created


class RefundArbitrationProtectionTest(unittest.TestCase):
    def test_default_and_resume_alone_never_load_credentials_or_touch_services(self):
        for argv in ([], ["--resume"]):
            with patch.object(tool, "load_demo") as load, contextlib.redirect_stdout(io.StringIO()) as output:
                self.assertEqual(0, tool.main(argv))
                self.assertEqual("NOT_RUN", json.loads(output.getvalue())["result"])
                load.assert_not_called()

    def test_existing_journal_requires_explicit_resume_before_clients_are_created(self):
        with tempfile.TemporaryDirectory() as directory:
            state = Path(directory) / "state.json"
            state.write_text("{}", encoding="utf-8")
            demo = SimpleNamespace(load_context=lambda: ({"gateway": "http://127.0.0.1:8000"}, None))
            with patch.object(tool, "STATE", state), patch.object(tool, "load_demo", return_value=demo):
                with self.assertRaisesRegex(RuntimeError, "existing fixture journal retained"):
                    tool.execute(False)

    def test_nonlocal_gateway_is_rejected_before_journal_or_client_operations(self):
        demo = SimpleNamespace(load_context=lambda: ({"gateway": "https://production.example"}, None))
        with patch.object(tool, "load_demo", return_value=demo):
            with self.assertRaisesRegex(RuntimeError, "local gateway"):
                tool.execute(True)

    def test_resume_reuses_original_body_version_and_key(self):
        state = {"runId": "stable-dataset", "intents": {}}
        first = tool.intent(state, "arbitrate", "POST", "/p/aftersales/12/arbitrate",
                            {"version": 3, "reason": "original"})
        replay = tool.intent(state, "arbitrate", "POST", "/p/aftersales/12/arbitrate",
                             {"version": 4, "reason": "changed"})
        self.assertIs(first, replay)
        self.assertEqual({"version": 3, "reason": "original"}, replay["body"])
        self.assertEqual(first["key"], replay["key"])
        with self.assertRaisesRegex(RuntimeError, "location changed"):
            tool.intent(state, "arbitrate", "POST", "/p/aftersales/99/arbitrate", {})

    def test_journal_references_exclude_auth_and_private_payment_actions(self):
        private = {"accessToken": "do-not-store", "password": "do-not-store", "signedUrl": "private",
                   "action": {"url": "private-payment-link"}, "evidence": [{"url": "private-file-link"}],
                   "paymentGroupId": "group", "orders": [{"orderId": "12", "shopId": "3", "payableFee": 100,
                                                            "evidence": [{"url": "another-private-link"}]}]}
        safe = tool.result_reference(private)
        self.assertEqual({"paymentGroupId": "group", "orders": [{"orderId": "12", "shopId": "3", "payableFee": 100}]}, safe)
        self.assertNotIn("private", json.dumps(safe))

    def test_fixture_sql_is_insert_only_and_never_grants_existing_seed_roles(self):
        demo = SimpleNamespace(sql_text=lambda value: "'" + str(value) + "'")
        context = {"actors": {"merchantManager": {"uid": "21"}, "platformAuditor": {"uid": "22"}}}
        state = {"shopId": "31", "actors": {
            label: {"uid": str(100+i), "userId": str(200+i), "roleId": str(300+i), "principal": "rf_"+label}
            for i, label in enumerate(("merchant", "platform", "restricted"))}}
        sql = tool.identity_sql(demo, context, state)
        self.assertNotIn("DELETE ", sql.upper())
        self.assertNotIn("UPDATE ", sql.upper())
        self.assertNotIn("39001", sql)
        self.assertIn("AND @rf_existing=0", sql)
        self.assertIn("aftersale:arbitrate", sql)
        self.assertIn("role_id=302", sql)  # The restricted fixture role must have no grants.
        current = tool.identity_sql(demo, context, {**state, "identitiesReady": True, "staffCodeVersion": 2})
        self.assertIn("WHERE @rf_existing<>3", current)
        self.assertIn("a.is_admin=0", current)
        self.assertIn("s.shop_id=31", current)
        self.assertIn("r.role_id=302 AND ur.user_id=202 AND r.create_user_id=202", current)
        self.assertNotIn("'RF-AUDIT'", current)
        for user in (200, 201, 202):
            self.assertIn(f"'RF-AUDIT-{user}',1 WHERE @rf_existing=0", sql)
            self.assertIn(f"BINARY s.code IN('RF-AUDIT','RF-AUDIT-{user}')", sql)
            self.assertIn(f"BINARY s.code IN('RF-AUDIT-{user}')", current)
        with self.assertRaisesRegex(RuntimeError, "unknown staff code version"):
            tool.identity_sql(demo, context, {**state, "staffCodeVersion": 3})
        state["actors"]["restricted"]["userId"] = "201"
        with self.assertRaisesRegex(RuntimeError, "duplicate synthetic identity ID"):
            tool.identity_sql(demo, context, state)

    def test_staff_names_fit_the_actual_login_policy_and_are_stable_per_actor(self):
        names=[tool.fixture_principal("rf_unchanged_long_dataset",label) for label in ("merchant","platform","restricted")]
        self.assertEqual(3,len(set(names)))
        for name in names:
            self.assertRegex(name,r"^[A-Za-z0-9_]{4,16}$")
        self.assertEqual(names[0],tool.fixture_principal("rf_unchanged_long_dataset","merchant"))

    def test_alias_repair_is_bound_to_exact_synthetic_identity_and_both_names(self):
        demo=SimpleNamespace(sql_text=lambda value:"'"+str(value)+"'")
        sql=tool.principal_repair_sql(demo,{"uid":"101","userId":"201"},{"old":"rf_old_long_merchant","new":"rf_short_m"},"merchant")
        self.assertIn("a.uid=101",sql)
        self.assertIn("a.user_id=201",sql)
        self.assertEqual(3,sql.count("BINARY s.code IN('RF-AUDIT','RF-AUDIT-201')"))
        self.assertIn("a.is_admin=0",sql)
        self.assertIn("a.username='rf_old_long_merchant'",sql)
        self.assertIn("SET a.username='rf_short_m'",sql)
        self.assertNotIn("DELETE ",sql.upper())
        current=tool.principal_repair_sql(demo,{"uid":"101","userId":"201"},{"old":"rf_old_long_merchant","new":"rf_short_m"},"merchant",code_version=2)
        self.assertNotIn("'RF-AUDIT'",current)
        self.assertEqual(3,current.count("BINARY s.code IN('RF-AUDIT-201')"))
        with self.assertRaisesRegex(RuntimeError, "invalid synthetic identity ID"):
            tool.principal_repair_sql(demo,{"uid":"101","userId":"201,202"},{"old":"old","new":"new"},"merchant")

    def test_unknown_address_create_recovers_the_same_owner_marker_without_another_post(self):
        state={"runId":"rf_123456789012","intents":{}}
        client=AddressClient(lose_response=True)
        saved=[]
        with self.assertRaisesRegex(RuntimeError,"unknown response"):
            tool.ensure_fixture_address(client,"in-memory-token",state,lambda:saved.append(json.loads(json.dumps(state))))
        self.assertEqual(1,len(client.posts))
        self.assertTrue(saved[-1]["intents"]["create_address"]["attempted"])
        self.assertEqual(0,client.posts[0]["isDefault"])
        address=tool.ensure_fixture_address(client,"in-memory-token",state,lambda:None)
        self.assertEqual("9001",address)
        self.assertEqual(1,len(client.posts))
        self.assertTrue(state["fixtureFirstAddressAutoDefault"])

    def test_unresolved_address_create_never_blindly_posts_again(self):
        state={"runId":"rf_123456789012","intents":{}}
        client=AddressClient(lose_response=True,commit=False)
        with self.assertRaisesRegex(RuntimeError,"unknown response"):
            tool.ensure_fixture_address(client,"token",state,lambda:None)
        with self.assertRaisesRegex(RuntimeError,"address create outcome unresolved"):
            tool.ensure_fixture_address(client,"token",state,lambda:None)
        self.assertEqual(1,len(client.posts))

    def test_fixture_address_is_preferred_and_existing_default_and_version_stay_unchanged(self):
        original={"addrId":"42","consignee":"Existing user","addr":"Existing address","isDefault":1,"version":7}
        client=AddressClient([original])
        state={"runId":"rf_123456789012","intents":{}}
        self.assertEqual("9001",tool.ensure_fixture_address(client,"token",state,lambda:None))
        self.assertEqual(original,client.rows[0])
        self.assertEqual(0,client.rows[1]["isDefault"])
        self.assertFalse(state["fixtureFirstAddressAutoDefault"])
        self.assertEqual("9001",tool.ensure_fixture_address(client,"token",state,lambda:None))
        self.assertEqual(1,len(client.posts))
        client.rows=client.rows[:1]
        with self.assertRaisesRegex(RuntimeError,"saved fixture address is missing"):
            tool.ensure_fixture_address(client,"token",state,lambda:None)
        self.assertEqual(1,len(client.posts))


if __name__ == "__main__": unittest.main()
