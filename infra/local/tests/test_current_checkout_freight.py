import copy
import importlib.util
from pathlib import Path
import unittest
from unittest.mock import Mock, patch

PATH = Path(__file__).resolve().parents[1] / "scripts/prepare-current-checkout-freight.py"
spec = importlib.util.spec_from_file_location("current_checkout_freight", PATH)
prepare = importlib.util.module_from_spec(spec)
spec.loader.exec_module(prepare)


class CurrentCheckoutFreightTests(unittest.TestCase):
    def state(self):
        return {"shopId": prepare.SHOP, "runId": "cf_123456789", "actor": {
            "uid": "8500000000000001", "userId": "8500000000000002", "roleId": "8500000000000003", "principal": "cf_123456789"}}

    def test_without_apply_never_loads_credentials_or_services(self):
        with patch.object(prepare, "helpers", side_effect=AssertionError("must not load")):
            for args in ([], ["--resume"]):
                with self.assertRaises(SystemExit) as error:
                    prepare.main(args)
                self.assertEqual(error.exception.code, 2)

    def test_fixture_is_insert_only_and_tenant_guarded_with_exact_two_grants(self):
        demo = Mock(); demo.sql_text.side_effect = lambda text: "'" + text + "'"
        context = {"shops": {"primaryShopId": prepare.SHOP}, "actors": {"merchantManager": {"uid": "99", "userId": "98", "principal": "source"}}}
        statement = prepare.identity_sql(demo, context, self.state())
        self.assertNotIn("UPDATE ", statement)
        self.assertNotIn("DELETE ", statement)
        self.assertNotIn("REPLACE ", statement)
        self.assertIn("a.is_admin=0", statement)
        self.assertIn("a.tenant_id=" + prepare.SHOP, statement)
        self.assertIn("p.permission='freight:read' AND p.method=1", statement)
        self.assertIn("p.permission='freight:write' AND p.method=3", statement)
        self.assertIn("@cf_existing=1 AND ((SELECT COUNT(*) FROM mall4cloud_rbac.role_menu", statement)
        other = copy.deepcopy(context); other["shops"]["primaryShopId"] = "88"
        with self.assertRaises(RuntimeError):
            prepare.identity_sql(demo, other, self.state())

    def test_unknown_put_is_never_replayed_and_preserves_body_actor_and_version(self):
        state = self.state(); client = Mock(); sql = Mock(); saved = []
        empty = {"configured": False, "defaultFee": 0, "freeThresholdFee": None, "regions": [], "version": 0}
        client.success.side_effect = [empty, TimeoutError("unknown")]
        with patch.object(prepare, "freight_row", return_value=None):
            with self.assertRaises(TimeoutError):
                prepare.apply_policy(state, client, "token", sql, lambda: saved.append(copy.deepcopy(state)))
            self.assertTrue(saved[0]["intent"]["attempted"])
            self.assertEqual(saved[0]["intent"]["body"], prepare.POLICY)
            self.assertEqual(saved[0]["intent"]["actorId"], state["actor"]["userId"])
            client.success.side_effect = None; client.success.return_value = empty
            with self.assertRaises(RuntimeError):
                prepare.apply_policy(state, client, "token", sql, lambda: None)
        puts = [call for call in client.success.call_args_list if call.args[0] == "PUT"]
        self.assertEqual(len(puts), 1)
        view = {"configured": True, **prepare.POLICY, "version": 1}
        witness = {"shopId": prepare.SHOP, "defaultFee": 800, "freeThresholdFee": None, "regions": [], "version": 1, "updatedBy": state["actor"]["userId"]}
        client.success.return_value = view
        with patch.object(prepare, "freight_row", return_value=witness):
            prepare.apply_policy(state, client, "token", sql, lambda: None)
        self.assertTrue(state["intent"]["completed"])
        self.assertTrue(state["intent"]["recoveredByRead"])
        self.assertEqual(len([call for call in client.success.call_args_list if call.args[0] == "PUT"]), 1)

    def test_existing_or_foreign_policy_cannot_be_overwritten_or_claimed(self):
        state = self.state(); client = Mock(); client.success.return_value = {"configured": True}
        with patch.object(prepare, "freight_row", return_value={"shopId": prepare.SHOP}):
            with self.assertRaises(RuntimeError):
                prepare.apply_policy(state, client, "token", Mock(), lambda: None)
        self.assertFalse(state["intent"].get("attempted", False))
        view = {"configured": True, **prepare.POLICY, "version": 1}
        witness = {"shopId": prepare.SHOP, "defaultFee": 800, "freeThresholdFee": None, "regions": [], "version": 1, "updatedBy": "foreign"}
        self.assertFalse(prepare.matches_policy(view, witness, state["actor"]["userId"]))


if __name__ == "__main__":
    unittest.main()
