"""Offline checks. No Docker, network, private settings or application database required."""
import json
from pathlib import Path
import secrets
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import demo_cloud as demo


class CloudDemoTests(unittest.TestCase):
    def setUp(self):
        self.cfg = demo.read_settings(demo.ROOT / ".env.example", allow_identical=True)
        for key in self.cfg:
            if key.endswith("_PASSWORD"):
                self.cfg[key] = "Test_" + secrets.token_hex(5)
        self.cfg["MORROW_PAYMENT_ADAPTER"] = "test"
        self.cfg["MORROW_FILE_PUBLIC_ORIGIN"] = "http://127.0.0.1:19000"
        self.values = demo.fixtures(self.cfg)
        self.image = "http://127.0.0.1:19000/mall4cloud/morrow-demo/course.jpg"

    def test_non_test_and_unsafe_principals_never_start_docker(self):
        with patch.object(demo, "docker") as docker:
            for key, value in (("MORROW_PAYMENT_ADAPTER", "disabled"), ("MORROW_PAYMENT_ADAPTER", "live"),
                               ("MORROW_DEMO_USER_ID", "1"), ("MORROW_DEMO_SPU_ID", "0;COMMIT"),
                               ("MORROW_PLATFORM_USERNAME", "a'b"), ("MORROW_TEST_PHONE", "13812345678"),
                               ("MORROW_TEST_PHONE", self.cfg["MORROW_DEMO_PHONE"])):
                with self.subTest(key=key), self.assertRaises(demo.Failure):
                    demo.install({**self.cfg, key: value})
            docker.assert_not_called()

    def test_fresh_render_is_complete_and_passwords_are_hashed(self):
        sql = demo.render(self.cfg, self.values, self.image)
        self.assertNotIn("__", sql)
        self.assertNotIn("unsplash", sql)
        self.assertEqual(sql.count(self.image), 9)
        self.assertEqual(sql.count("$2b$10$"), 6)
        for key in self.cfg:
            if key.endswith("_PASSWORD"):
                self.assertNotIn(self.cfg[key], sql)
        for table in ("sku_stock", "spu_extension"):
            insert = sql.split("INSERT INTO mall4cloud_product." + table + " (", 1)[1].split(";", 1)[0]
            self.assertIn("WHERE NOT EXISTS", insert)
            self.assertNotIn("UPDATE", insert)

    def test_replay_preserves_actors_stock_and_existing_address_choices(self):
        sql = demo.transaction(self.cfg, self.values, self.image, self.image, False)
        self.assertNotIn("auth_account", sql)
        self.assertNotIn("DELETE FROM", sql)
        self.assertNotIn("INSERT INTO mall4cloud_product.sku_stock", sql)
        self.assertNotIn("INSERT INTO mall4cloud_product.spu_extension", sql)
        self.assertNotRegex(sql, r"(?i)UPDATE\s+(?:mall4cloud_product\.)?(?:sku_stock|spu_extension)\b")
        self.assertIn("COUNT(DISTINCT sku_id)", sql)
        self.assertIn("CHECK (ok=1)", sql)
        self.assertIn("province_id=61,city_id=6101,area_id=610116", sql)
        self.assertIn("province_id IS NULL AND city_id IS NULL AND area_id IS NULL", sql)
        self.assertIn("morrow_member_profile", sql)
        self.assertIn("morrow_points_account", sql)
        self.assertTrue(sql.endswith("COMMIT;"))

    def test_partial_identity_stops_before_upload(self):
        cfg = {**self.cfg, "MORROW_COMPOSE_PROJECT": "morrow-testing"}
        with patch.object(demo, "owned", side_effect=lambda _project, name: name), \
                patch.object(demo, "docker", side_effect=["127.0.0.1:9000", "127.0.0.1:9200"]), \
                patch.object(demo, "sql", return_value="2") as sql, patch.object(demo, "publish") as put:
            with self.assertRaisesRegex(demo.Failure, "Partial synthetic identities"):
                demo.install(cfg)
            self.assertEqual(sql.call_count, 1)
            put.assert_not_called()

    def test_upload_and_verification_use_server_port_and_do_not_expose_secrets(self):
        with tempfile.TemporaryDirectory() as temp:
            source = Path(temp) / "example.jpg"
            content = b"\xff\xd8\xffsynthetic"
            source.write_bytes(content)
            with patch.object(demo, "request", side_effect=[(404, b""), (200, content), (200, content)]) as get, \
                    patch.object(demo, "docker") as docker:
                url = demo.publish(self.cfg, "minio", source)
                self.assertEqual(demo.publish(self.cfg, "minio", source), url)
                self.assertTrue(url.startswith("http://127.0.0.1:19000/mall4cloud/morrow-demo/"))
                self.assertEqual([call.args[0] for call in get.call_args_list], [9000, 9000, 9000])
                docker.assert_called_once()
                self.assertEqual(docker.call_args.kwargs["data"], content)
                self.assertNotIn(self.cfg["MINIO_ROOT_PASSWORD"], str(docker.call_args.args))
                self.assertTrue(docker.call_args.kwargs["env"]["MC_HOST_demo"].endswith("@127.0.0.1:9000"))
            with patch.object(demo, "request", return_value=(200, b"wrong")), patch.object(demo, "docker") as put:
                with self.assertRaisesRegex(demo.Failure, "verification"):
                    demo.publish(self.cfg, "minio", source)
                put.assert_not_called()

    def test_refuses_private_bucket_and_untrusted_origin(self):
        for change in ({"MINIO_PUBLIC_BUCKET": self.cfg["MINIO_PRIVATE_BUCKET"]},
                       {"MORROW_FILE_PUBLIC_ORIGIN": "https://foo.example/'"}):
            with self.assertRaises(demo.Failure):
                demo.publish({**self.cfg, **change}, "minio", Path("missing.jpg"))

    def test_search_uses_service_projection_and_preserves_zero_stock(self):
        writes = []

        def exchange(port, path, method="GET", headers=None, body=None):
            if port == 9104:
                doc = {"spuId": path.split("=")[1], "shopId": self.values["DEMO_SHOP_ID"],
                       "spuName": "example", "hasStock": False, "stock": 0, "spuStatus": 0}
                return 200, json.dumps({"code": "00000", "data": doc}).encode()
            self.assertEqual((port, method), (9200, "POST"))
            self.assertIn("refresh=wait_for", path)
            self.assertNotIn(self.cfg["MORROW_FEIGN_KEY"], headers)
            doc = json.loads(body)["doc"]
            self.assertEqual((doc["stock"], doc["spuStatus"]), (0, 0))
            self.assertIs(doc["hasStock"], False)
            writes.append(str(doc["spuId"]))
            return 200, json.dumps({"_id": writes[-1]}).encode()

        with patch.object(demo, "request", side_effect=exchange):
            demo.sync_search(self.cfg, self.values)
        self.assertEqual(writes, [spu for spu, _ in demo.products(self.values)])

    def test_public_store_checks_sku_and_does_not_replenish_sold_out_stock(self):
        spu = self.values["DEMO_SPU_ID"]
        page = {"list": [{"spus": [{"spuId": spu}]}]}
        detail = {"spuId": spu, "mainImgUrl": self.image, "saleStatus": "ON_SALE",
                  "skus": [{"skuId": self.values["DEMO_SKU_ID"], "stock": 0}]}
        with patch.object(demo, "get_data", side_effect=[page, detail]) as get:
            self.assertEqual(demo.check_store(self.values, self.image), 0)
            self.assertTrue(all(call.args[0] == 5180 for call in get.call_args_list))
        with patch.object(demo, "get_data", return_value={"list": []}), self.assertRaises(demo.Failure):
            demo.check_store(self.values, self.image)

    def test_mysql_errors_are_sanitized(self):
        result = subprocess.CompletedProcess([], 1, b"", b"ERROR 3819 (HY000) at line 7: confidential data")
        with patch.object(subprocess, "run", return_value=result) as run, self.assertRaises(demo.Failure) as error:
            demo.sql("mysql", "sensitive SQL")
        self.assertIn("3819", str(error.exception))
        self.assertNotIn("confidential", str(error.exception))
        self.assertNotIn("sensitive", str(run.call_args.args))
        self.assertEqual(run.call_args.kwargs["input"], b"sensitive SQL")


if __name__ == "__main__":
    unittest.main()
