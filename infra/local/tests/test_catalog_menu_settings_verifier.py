import copy
import json
import importlib.util
from pathlib import Path
import re
import unittest
from unittest.mock import Mock, patch

SCRIPT = Path(__file__).resolve().parents[1] / "scripts/verify-catalog-menu-settings.py"
spec = importlib.util.spec_from_file_location("catalog_menu_settings_verifier", SCRIPT)
verify = importlib.util.module_from_spec(spec)
spec.loader.exec_module(verify)


class CatalogVerifierSafetyTests(unittest.TestCase):
    def settings_case(self, public=False):
        before = {"name": {"id":"21","value":"","description":"Site name","version":2}, "public":None}
        if public:
            before["public"]={"id":"22","value":json.dumps({"siteName":"","logoUrl":"https://example/logo.png","customerService":"","notices":[]}),"description":"Public document","version":5}
        body,temporary=verify.settings_test_body("cm_abcdef012",before["name"])
        after=copy.deepcopy(before);after["name"].update(value=body["value"],description=body["description"],version=3)
        restored=copy.deepcopy(before);restored["name"]["version"]=4
        if public:
            value=json.loads(before["public"]["value"]);value["siteName"]=body["value"]
            after["public"].update(value=json.dumps(value),version=6)
            restored["public"]["version"]=7
        return before,after,restored,body,temporary

    def test_empty_setting_uses_explicit_ascii_fixture_and_never_creates_a_missing_public_document(self):
        before,after,restored,body,temporary=self.settings_case()
        self.assertTrue(temporary);self.assertEqual("CM audit cm_abcdef012",body["value"])
        demo=Mock(sql_text=lambda value:"'"+str(value).replace("'","''")+"'")
        sql=verify.settings_restore_sql(demo,"cm_abcdef012",before,after,body,temporary)
        self.assertEqual(1,len(re.findall(r"UPDATE sys_config SET",sql)))
        self.assertIn("param_key='site.name' AND id=21 AND version=3",sql)
        self.assertIn("BINARY param_value <=> BINARY 'CM audit cm_abcdef012'",sql)
        self.assertIn("BINARY remark <=> BINARY 'CM audit'",sql)
        self.assertIn("version=version+1",sql)
        self.assertNotIn("INSERT INTO sys_config",sql)
        self.assertNotIn("site.agreementVersion",sql);self.assertNotIn("site.privacyVersion",sql)
        self.assertTrue(verify.settings_restored_matches(before,after,restored,temporary))
        wrong=copy.deepcopy(after);wrong["name"]["value"]="someone else's update"
        with self.assertRaises(RuntimeError): verify.settings_restore_sql(demo,"cm_abcdef012",before,wrong,body,temporary)

    def test_existing_public_document_is_guarded_and_restored_from_its_exact_snapshot(self):
        before,after,restored,body,temporary=self.settings_case(public=True)
        demo=Mock(sql_text=lambda value:"'"+str(value).replace("'","''")+"'")
        sql=verify.settings_restore_sql(demo,"cm_abcdef012",before,after,body,temporary)
        self.assertEqual(2,len(re.findall(r"UPDATE sys_config SET",sql)))
        self.assertIn("param_key='site.publicConfig' AND id=22 AND version=6",sql)
        self.assertTrue(verify.settings_restored_matches(before,after,restored,temporary))
        stale=copy.deepcopy(restored);stale["public"]["version"]=6
        self.assertFalse(verify.settings_restored_matches(before,after,stale,temporary))

    def test_unknown_cleanup_stops_for_read_only_resolution_and_never_blindly_rewrites(self):
        before,after,restored,body,temporary=self.settings_case()
        state={"runId":"cm_abcdef012"};save=Mock();sql=Mock();demo=Mock(sql_text=lambda value:"'"+str(value)+"'")
        sql.query.side_effect=RuntimeError("unknown SQL outcome")
        with self.assertRaisesRegex(RuntimeError,"unknown SQL outcome"):
            verify.restore_settings(demo,sql,state,save,before,after,body,temporary)
        original_digest=state["settingsCleanup"]["cleanupSqlSHA256"]
        sql.query.reset_mock();sql.query.side_effect=None;sql.query.return_value=json.dumps(after)
        with self.assertRaisesRegex(RuntimeError,"outcome unresolved"):
            verify.restore_settings(demo,sql,state,save,before,after,body,temporary)
        self.assertEqual(1,sql.query.call_count);self.assertTrue(sql.query.call_args.args[0].startswith("SELECT JSON_OBJECT"))
        sql.query.reset_mock();sql.query.return_value=json.dumps(restored)
        verify.restore_settings(demo,sql,state,save,before,after,body,temporary)
        self.assertTrue(state["settingsCleanup"]["completed"])
        self.assertTrue(state["settingsCleanup"]["resolvedFromObservedState"])
        self.assertEqual(original_digest,state["settingsCleanup"]["cleanupSqlSHA256"])
        self.assertEqual(1,sql.query.call_count)

    def test_nonempty_valid_setting_preserves_values_and_invalid_description_stops_before_writes(self):
        view={"value":"Existing shop","description":"Original description","version":2}
        body,temporary=verify.settings_test_body("cm_abcdef012",view)
        self.assertFalse(temporary);self.assertEqual(view["value"],body["value"]);self.assertEqual(view["description"],body["description"])
        with self.assertRaisesRegex(RuntimeError,"repair known invalid descriptions"):
            verify.settings_test_body("cm_abcdef012",{**view,"value":"","description":"broken\u0090"})

    def test_default_and_resume_only_exit_before_loading_any_service_or_credentials(self):
        for args in ([], ["--resume"]):
            with patch.object(verify, "load") as load:
                with self.assertRaises(SystemExit) as error:
                    verify.main(args)
                self.assertEqual(2, error.exception.code)
                load.assert_not_called()

    def test_identity_bootstrap_only_inserts_new_nonadmin_role_bindings_and_never_rewrites_seed_roles(self):
        demo = Mock(sql_text=lambda value: "'" + str(value).replace("'", "''") + "'")
        context = {"actors": {"merchantManager": {"uid": "101"}, "platformAuditor": {"uid": "102"}}}
        state = {"runId": "cm_abcdef012", "shopId": "9", "actors": {
            label: {"uid": str(8500000000000100+i), "userId": str(8500000000000000+i),
                    "roleId": str(8500000000000200+i), "principal": "cm_abcdef012_"+label[0]}
            for i,label in enumerate(("merchant", "platform", "restricted"),1)}}
        sql = verify.identity_sql(demo, context, state)
        # The bootstrap may validate existing identities on resume, but never modify them.
        commands_only = re.sub(r"'(?:''|[^'])*'", "''", sql)
        self.assertNotRegex(commands_only.lower(), r"\b(update|delete|replace|truncate|drop)\b")
        self.assertIn("CM-cm_abcdef012", sql)
        self.assertNotIn("CM-AUDIT", sql)
        current = verify.identity_sql(demo, context, {**state, "staffCodeVersion": 2})
        for actor in state["actors"].values():
            code = f"'CM-cm_abcdef012-{actor['userId']}'"
            self.assertIn(f"{code},1 WHERE @cm_existing=0", sql)
            self.assertIn(f"BINARY p.code IN('CM-cm_abcdef012',{code})", sql)
            self.assertIn(f"BINARY p.code IN({code})", current)
        self.assertNotIn("p.code IN('CM-cm_abcdef012',", current)
        self.assertIn("remark='CM-cm_abcdef012'", current)
        self.assertIn("p.has_account=1", current)
        for statement in sql.split(";"):
            if re.search(r"INSERT INTO mall4cloud_(?:rbac|auth|platform|multishop)\.", statement):
                self.assertIn("@cm_existing=0", statement)
        self.assertNotIn("is_admin) SELECT 1", sql)
        self.assertIn("a.is_admin=0", sql)
        self.assertIn("a.tenant_id <=>", sql)
        self.assertIn("COUNT(DISTINCT p.permission)", sql)
        self.assertIn("FROM mall4cloud_rbac.user_role WHERE role_id=", sql)
        self.assertNotIn("LIKE", sql)
        self.assertNotIn("'*'", sql)
        state["identitiesReady"] = True
        self.assertIn("INSERT INTO cm_guard SELECT 1 WHERE @cm_existing<>3", verify.identity_sql(demo,context,state))
        corrupt = copy.deepcopy(state); corrupt["actors"]["platform"]["uid"] = "1; UPDATE role"
        with self.assertRaises(RuntimeError):
            verify.identity_sql(demo, context, corrupt)
        duplicate = copy.deepcopy(state)
        duplicate["actors"]["restricted"]["userId"] = state["actors"]["platform"]["userId"]
        with self.assertRaisesRegex(RuntimeError, "duplicate synthetic identity ID"):
            verify.identity_sql(demo, context, duplicate)
        with self.assertRaisesRegex(RuntimeError, "unknown staff code version"):
            verify.identity_sql(demo, context, {**state, "staffCodeVersion": 3})

    def test_known_negative_write_preserves_original_body_actor_and_result_on_resume(self):
        state = {"intents": {}}; save = Mock(); request = Mock(return_value=None)
        body = {"id": "42", "version": 1}
        verify.persisted_write(state,save,request,"stale","PUT","/resource",body,"restricted",409,"VERSION_CONFLICT")
        request.assert_called_once_with("PUT","/resource",body,"restricted",status=409,code="VERSION_CONFLICT")
        verify.persisted_write(state,save,request,"stale","PUT","/resource",body,"restricted",409,"VERSION_CONFLICT")
        self.assertEqual(1,request.call_count)
        with self.assertRaisesRegex(RuntimeError,"intention changed"):
            verify.persisted_write(state,save,request,"stale","PUT","/resource",{**body,"version":2},"restricted",409,"VERSION_CONFLICT")

    def test_unknown_write_stops_without_a_new_version_or_second_http_request(self):
        state = {"intents": {}}; save = Mock(); request = Mock(side_effect=RuntimeError("transport outcome unknown"))
        body = {"id": "42", "version": 1}
        with self.assertRaisesRegex(RuntimeError,"transport outcome unknown"):
            verify.persisted_write(state,save,request,"update","PUT","/resource",body)
        body["version"] = 2
        self.assertEqual(1,state["intents"]["update"]["body"]["version"])
        with self.assertRaisesRegex(RuntimeError,"uncertain original intention"):
            verify.persisted_write(state,save,request,"update","PUT","/resource",{"id":"42","version":1})
        self.assertEqual(1,request.call_count)


if __name__ == "__main__":
    unittest.main()
