"""Offline policy checks. No listeners, credentials or storage instance are required."""
from pathlib import Path
import re
import unittest


ROOT = Path(__file__).resolve().parents[3]
CONFIG = (ROOT / "infra/linux/nginx.conf").read_text(encoding="utf-8")
VITE = (ROOT / "frontend/morrow-web/build/site-config.ts").read_text(encoding="utf-8")
READY = "/mall4cloud/morrow/ready/1/23/9007199254740993/01234567-89ab-cdef-A123-456789abcdef"
DEMO = "/mall4cloud/morrow-demo/0123456789abcdef01234567"


class ConsumerPublicMediaTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.consumer = CONFIG.split("listen 127.0.0.1:5180;", 1)[1].split("listen 127.0.0.1:5181;", 1)[0]
        cls.proxy = cls.consumer.split("location ^~ /mall4cloud/ {", 1)[1].split("\n    }", 1)[0]
        cls.uri = re.search(r'if \(\$request_uri !~ "([^"]+)"\) \{ return 404; \}', cls.proxy)[1]
        cls.method = re.search(r'if \(\$request_method !~ "([^"]+)"\) \{ return 405; \}', cls.proxy)[1]

    def test_only_consumer_proxies_the_original_path_to_loopback(self):
        self.assertIn("location = /mall4cloud { return 404; }", self.consumer)
        self.assertIn("proxy_pass http://127.0.0.1:9000;", self.proxy)
        self.assertEqual(CONFIG.count(":9000"), 1)
        self.assertNotIn("/mall4cloud", CONFIG.split("listen 127.0.0.1:5181;")[1])
        self.assertEqual(CONFIG.count("proxy_pass http://127.0.0.1:8000/;"), 3)
        self.assertNotRegex(self.proxy, r"\b(rewrite|try_files|alias)\b")

    def test_public_reads_match_the_consumer_dev_allowlist(self):
        vite_pattern = re.search(r"mediaProxy\s*\[\s*'([^']+)'", VITE)[1].replace("\\\\", "\\")
        self.assertEqual(self.uri, vite_pattern)
        for path in [READY, *[DEMO + "." + ext for ext in ("jpg", "jpeg", "png", "webp")]]:
            self.assertRegex(path, self.uri)
        for verb in ["GET", "HEAD"]:
            self.assertRegex(verb, self.method)
        for verb in ["POST", "PUT", "DELETE", "OPTIONS", "TRACE", "HEADX", "XGET"]:
            self.assertNotRegex(verb, self.method)

    def test_private_and_noncanonical_requests_cannot_reach_storage(self):
        for path in [
            "/mall4cloud/", "/mall4cloud/private/key", "/mall4cloud/morrow/ready/",
            READY.replace("/ready/", "/pending/"), READY.replace("/23/", "/../"),
            READY.replace("/ready/", "/%72eady/"), READY[:-1], READY + "/extra",
            READY + "?X-Amz-Signature=fake", READY + "?", DEMO + ".png?x=1", DEMO + ".svg",
            DEMO + ".jpeg/extra", DEMO + "Xjpg", DEMO[:-1] + ".png", DEMO + ".png%00",
        ]:
            self.assertNotRegex(path, self.uri)

    def test_no_request_credentials_or_cookies_are_forwarded(self):
        for directive in [
            "proxy_pass_request_headers off;", "proxy_pass_request_body off;",
            'proxy_set_header Content-Length "";', 'proxy_set_header Authorization "";',
            'proxy_set_header Cookie "";', "proxy_hide_header Set-Cookie;",
        ]:
            self.assertIn(directive, self.proxy)
        self.assertNotIn("$http_", self.proxy)
