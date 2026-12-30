import io
import json
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path
import sys
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import smoke_cloud as smoke


HTML = b"""<!doctype html><html><head>
<script type="module" crossorigin src="/assets/index-ab_1.js"></script>
<link rel="stylesheet" href="/assets/index-xyz.css"></head>
<body><div id="app"></div></body></html>"""
SPU = "950000000123456789"
CARD = {"spuId": SPU, "spuName": "private test label", "priceFee": 1200, "hasStock": True}
PAGE = {"list": [{"spus": [CARD]}], "total": 1, "pages": 1}
EMPTY = {"list": [{"spus": []}], "total": 0, "pages": 0}
DETAIL = {"spuId": SPU, "name": "private test label", "priceFee": 1200,
          "skus": [{"skuId": "123", "priceFee": 1200, "stock": 1}]}


def response(body, mime="application/json", status=200):
    if not isinstance(body, bytes):
        body = json.dumps(body).encode()
    headers = (f"HTTP/1.1 {status} Test\r\nContent-Type: {mime}; charset=UTF-8\r\n"
               f"Content-Length: {len(body)}\r\nLocation: https://invalid.example/private\r\n\r\n")
    return headers.encode() + body


def success(data):
    return response({"code": "00000", "data": data, "requestId": "secret-id"})


class SmokeTests(unittest.TestCase):
    def setUp(self):
        self.routes = {}
        self.calls = []
        for site, port in smoke.PORTS.items():
            self.routes[port, "/"] = response(HTML, "text/html")
            self.routes[port, smoke.MANIFEST] = response({
                "site": site, "mode": "production", "prototype": False,
            })
            self.routes[port, "/assets/index-ab_1.js"] = response(b"init()", "text/javascript")
            self.routes[port, "/assets/index-xyz.css"] = response(b"body{}", "text/css")
            self.routes[port, smoke.PROTECTED[site]] = response({"code": "A00004", "data": None}, status=401)
        self.routes[5180, smoke.SEARCH] = success(PAGE)
        self.routes[5180, smoke.CATEGORIES] = success([{"categoryId": "3", "name": "category"}])
        self.routes[5180, smoke.DETAIL + SPU] = success(DETAIL)

        # Exercise HTTPConnection and HTTPResponse while intercepting all sockets.
        def connect(address, timeout, source_address):
            self.assertEqual(address[0], "127.0.0.1")
            self.assertIn(address[1], (5180, 5181, 5182))
            self.assertTrue(0 < timeout <= 10)
            return FakeSocket(self, address[1])

        sockets = patch("socket.create_connection", side_effect=connect)
        sockets.start()
        self.addCleanup(sockets.stop)

    def cli(self, *args):
        out = io.StringIO()
        with redirect_stdout(out):
            status = smoke.main(args)
        return status, json.loads(out.getvalue())

    def test_three_sites_and_catalog_are_read_anonymously_with_no_private_output(self):
        status, report = self.cli()
        self.assertEqual((status, report["status"], report["catalogReady"]), (0, "PASS", True))
        self.assertNotIn("searchSample", report)
        for secret in (SPU, "private", "secret-id", "/assets/", "/api/"):
            self.assertNotIn(secret, json.dumps(report))
        self.assertCountEqual(self.calls, self.routes.keys())
        for site in smoke.PORTS:
            self.assertEqual(report["checks"][site]["assets"], 2)
            self.assertEqual(report["checks"][site + "Auth"]["http"], 401)
        self.assertFalse(report["checks"]["search"]["pageFieldsPresent"])

    def test_empty_catalog_is_distinct_and_detail_is_skipped(self):
        self.routes[5180, smoke.SEARCH] = success(EMPTY)
        self.routes[5180, smoke.CATEGORIES] = success([])
        self.assertEqual(self.cli()[0], 1)
        status, report = self.cli("--allow-empty")
        self.assertEqual((status, report["status"], report["catalogReady"]), (0, "EMPTY_VALID", False))
        self.assertEqual(report["checks"]["detail"]["status"], "SKIPPED")
        self.assertNotIn((5180, smoke.DETAIL + SPU), self.calls)

    def test_empty_categories_alone_fail_by_default(self):
        self.routes[5180, smoke.CATEGORIES] = success([])
        report = smoke.run()
        self.assertFalse(report["ok"])
        self.assertEqual(report["checks"]["detail"]["status"], "PASS")
        self.assertEqual(smoke.run(True)["status"], "EMPTY_VALID")

    def test_allow_empty_never_bypasses_malformed_data_or_business_errors(self):
        for data in (None, {}, {**PAGE, "list": []}, {**PAGE, "pageNum": 2},
                     {**PAGE, "total": True}, {**EMPTY, "list": [{}]},
                     {**PAGE, "list": [{"spus": [{**CARD, "spuId": "1&secret-id"}]}]}):
            with self.subTest(data=data):
                self.routes[5180, smoke.SEARCH] = success(data)
                report = smoke.run(True)
                self.assertFalse(report["ok"])
                self.assertEqual(report["checks"]["detail"]["status"], "SKIPPED")
        for body in (b"secret-id", {"code": "00000"}, {"code": "secret-id", "data": EMPTY}):
            self.routes[5180, smoke.SEARCH] = response(body)
            report = smoke.run(True)
            self.assertFalse(report["ok"])
            self.assertNotIn("secret-id", json.dumps(report))

    def test_mismatched_detail_missing_variants_and_invalid_price_fail(self):
        for changes in ({"spuId": "2"}, {"skus": []}, {"priceFee": 12.50}):
            self.routes[5180, smoke.DETAIL + SPU] = success({**DETAIL, **changes})
            self.assertFalse(smoke.run(True)["ok"])

    def test_auth_requires_unauthorized_http_and_envelope(self):
        for result in (success({}), response({"code": "A00004", "data": None}),
                       response({"code": "A00004", "data": {"private": True}}, status=401),
                       response({"code": "A00005", "data": None}, status=401),
                       response(b"<html>", "text/html", 401), response({}, status=503)):
            self.routes[5181, smoke.PROTECTED["merchant"]] = result
            report = smoke.run(True)
            self.assertFalse(report["ok"])
            self.assertEqual(report["checks"]["merchantAuth"]["status"], "FAIL")

    def test_wrong_site_prototype_or_missing_assets_fail(self):
        for manifest in ({"site": "consumer", "prototype": False, "mode": "production"},
                         {"site": "platform", "prototype": True, "mode": "prototype"}):
            self.routes[5182, smoke.MANIFEST] = response(manifest)
            self.assertFalse(smoke.run()["ok"])
        for body, mime in ((HTML, "text/html"), (HTML, "text/javascript"), (b"", "text/javascript")):
            self.routes[5180, "/assets/index-ab_1.js"] = response(body, mime)
            self.assertEqual(smoke.run()["checks"]["consumer"]["status"], "FAIL")

    def test_asset_injection_and_arbitrary_routes_are_never_requested(self):
        for url in ("https://invalid.example/a.js", "//invalid.example/a.js", "/assets/../a.js",
                    "/api/other.js", "/assets/%2e%2e/a.js", "/assets/a.js?token=secret-id"):
            self.routes[5180, "/"] = response(HTML.replace(b"/assets/index-ab_1.js", url.encode()), "text/html")
            self.assertRaises(smoke.Failure, smoke.check_site, "consumer")
            self.assertRaises(smoke.Failure, smoke.get, "consumer", url)
        self.assertRaises(smoke.Failure, smoke.get, "consumer", smoke.DETAIL + "9223372036854775808")
        self.assertRaises(smoke.Failure, smoke.get, "platform", smoke.SEARCH)
        self.assertEqual(set(self.calls), {(5180, "/")})

    def test_redirects_truncation_timeouts_and_size_limit(self):
        for raw in (response({}, status=302), response(b"{}")[:-1], response(b"x" * (smoke.MAX_BYTES + 1))):
            self.routes[5180, smoke.SEARCH] = raw
            self.assertRaises(smoke.Failure, smoke.search)
        self.assertEqual(self.calls, [(5180, smoke.SEARCH)] * 3)
        with patch("socket.create_connection", side_effect=TimeoutError("secret-id")):
            report = smoke.run()
        self.assertFalse(report["ok"])
        self.assertEqual(report["checks"]["search"]["reason"], "timeout")
        self.assertNotIn("secret-id", json.dumps(report))

    def test_cli_limits_and_no_arbitrary_targets(self):
        for args in (["--requests", "12"], ["--concurrency", "2"], ["--url", "http://example.invalid"],
                     ["--concurrency", "0", "--requests", "1"], ["--concurrency", "2", "--requests", "1"],
                     ["--concurrency", "5", "--requests", "12"], ["--concurrency", "2", "--requests", "51"]):
            with self.subTest(args=args), redirect_stderr(io.StringIO()), self.assertRaises(SystemExit) as error:
                smoke.main(args)
            self.assertEqual(error.exception.code, 2)
        self.assertFalse(self.calls)

    def test_sample_only_repeats_search_and_skips_if_smoke_fails(self):
        status, report = self.cli("--concurrency", "2", "--requests", "12")
        self.assertEqual((status, report["searchSample"]["errors"]), (0, 0))
        self.assertCountEqual(self.calls, list(self.routes) + [(5180, smoke.SEARCH)] * 12)
        self.routes[5182, "/"] = response(b"fallback", "text/html")
        failed = smoke.run(False, 2, 12)
        self.assertEqual(failed["searchSample"]["status"], "SKIPPED")
        self.assertEqual(self.calls.count((5180, smoke.SEARCH)), 14)

    def test_sample_errors_affect_exit_code_and_percentiles_cover_all_attempts(self):
        answers = [({"status": "PASS"}, SPU)] * 20 + [smoke.Failure("transport_error")]
        clock = [0] + [n for i in range(1, 21) for n in (i, i + i / 1000)] + [21]
        with patch.object(smoke, "search", side_effect=answers), patch.object(smoke, "perf_counter", side_effect=clock):
            status, report = self.cli("--concurrency", "1", "--requests", "20")
        sample = report["searchSample"]
        self.assertEqual((status, sample["errors"], sample["status"]), (1, 1, "FAIL"))
        self.assertEqual((sample["p95Ms"], sample["p99Ms"], sample["requestsPerSecond"]), (19, 20, 0.95))


class FakeSocket:
    def __init__(self, test, port):
        self.test = test
        self.port = port

    def setsockopt(self, *args):
        pass

    def sendall(self, request):
        lines = request.decode("ascii").split("\r\n")
        method, path, _ = lines[0].split()
        self.test.assertEqual(method, "GET")
        self.test.assertNotIn("authorization:", request.decode().lower())
        self.test.assertNotIn("cookie:", request.decode().lower())
        self.test.calls.append((self.port, path))
        self.payload = self.test.routes[self.port, path]

    def makefile(self, mode):
        return io.BytesIO(self.payload)

    def close(self):
        pass


if __name__ == "__main__":
    unittest.main()
