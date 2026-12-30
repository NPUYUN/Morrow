#!/usr/bin/env python3
"""Anonymous read-only smoke checks for Morrow's three host-local Linux sites."""
import argparse
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
from html.parser import HTMLParser
import http.client
import json
import math
import re
from time import perf_counter


PORTS = {"consumer": 5180, "merchant": 5181, "platform": 5182}
PROTECTED = {
    "consumer": "/api/mall4cloud_product/a/shop_cart/info",
    "merchant": "/api/mall4cloud_multishop/m/shop_detail/info",
    "platform": "/api/mall4cloud_rbac/menu/page?pageNum=1&pageSize=1",
}
SEARCH = "/api/mall4cloud_search/ua/search/simple_page?pageNum=1&pageSize=5"
CATEGORIES = "/api/mall4cloud_product/ua/category/shop_category_list?shopId=0"
DETAIL = "/api/mall4cloud_product/ua/spu/prod_info?spuId="
MANIFEST = "/site-manifest.json"
ASSET = re.compile(r"/assets/[A-Za-z0-9_-]{1,160}\.(js|css)")
MAX_BYTES = 4 * 1024 * 1024


class Failure(Exception):
    """Contains only fixed diagnostics, never response text, URLs or exception details."""


def require(condition, reason):
    if not condition:
        raise Failure(reason)


def valid_id(value):
    return (isinstance(value, str) and re.fullmatch(r"[1-9][0-9]{0,18}", value)
            and int(value) <= 9223372036854775807)


def get(site, path):
    # A direct connection does not inherit proxy settings, cookies or redirects.
    require(site in PORTS and (
        path in ("/", MANIFEST, PROTECTED[site]) or ASSET.fullmatch(path)
        or site == "consumer" and (
            path in (SEARCH, CATEGORIES) or path.startswith(DETAIL) and valid_id(path[len(DETAIL):])
        )
    ), "disallowed_target")
    conn = http.client.HTTPConnection("127.0.0.1", PORTS[site], timeout=5)
    try:
        conn.request("GET", path)
        response = conn.getresponse()
        expected = 401 if path == PROTECTED[site] else 200
        require(response.status == expected, f"expected_{expected}_got_{response.status}")
        mime = response.getheader("Content-Type", "").split(";")[0].strip().lower()
        body = response.read(MAX_BYTES + 1)
        require(len(body) <= MAX_BYTES, "response_too_large")
        require(not response.length, "truncated_response")
        require(body.strip(), "empty_response")
        return mime, body
    except TimeoutError:
        raise Failure("timeout") from None
    except (OSError, http.client.HTTPException, ValueError):
        raise Failure("transport_error") from None
    finally:
        conn.close()


def json_object(site, path):
    mime, body = get(site, path)
    require(mime == "application/json", "expected_json")
    try:
        result = json.loads(body.decode("utf-8"))
    except (ValueError, RecursionError):
        raise Failure("invalid_json") from None
    require(isinstance(result, dict), "expected_object")
    return result


class EntryPage(HTMLParser):
    def __init__(self):
        super().__init__()
        self.app = self.script = self.stylesheet = False
        self.assets = set()

    def handle_starttag(self, tag, attrs):
        attrs = dict(attrs)
        if tag == "div" and attrs.get("id") == "app":
            self.app = True
        if tag == "script" and "src" in attrs:
            self.script = True
            url, suffix = attrs.get("src"), ".js"
        elif tag == "link" and attrs.get("rel") in ("stylesheet", "modulepreload"):
            is_style = attrs["rel"] == "stylesheet"
            self.stylesheet |= is_style
            url, suffix = attrs.get("href"), ".css" if is_style else ".js"
        else:
            return
        require(url and ASSET.fullmatch(url) and url.endswith(suffix), "invalid_asset_path")
        self.assets.add(url)
        require(len(self.assets) <= 16, "too_many_assets")


def check_site(site):
    mime, body = get(site, "/")
    require(mime == "text/html", "expected_html")
    page = EntryPage()
    try:
        page.feed(body.decode("utf-8"))
        page.close()
    except (ValueError, AssertionError):
        raise Failure("invalid_html") from None
    require(page.app and page.script and page.stylesheet, "incomplete_entry")
    manifest = json_object(site, MANIFEST)
    require(manifest.get("site") == site and manifest.get("mode") == "production"
            and manifest.get("prototype") is False, "wrong_site_or_mode")
    for path in sorted(page.assets):
        mime, body = get(site, path)
        types = ("text/css",) if path.endswith(".css") else ("application/javascript", "text/javascript")
        require(mime in types and not body.lstrip().startswith(b"<"), "invalid_asset")
    return {"assets": len(page.assets)}


def check_auth(site):
    error = json_object(site, PROTECTED[site])
    require(error.get("code") in ("A00004", "A00008") and "data" in error
            and error["data"] is None, "invalid_anonymous_rejection")
    return {"http": 401}


def public_data(path):
    envelope = json_object("consumer", path)
    require(envelope.get("code") == "00000", "business_error")
    return envelope.get("data")


def nonnegative(value):
    return type(value) is int and value >= 0


def named(row, key):
    return isinstance(row.get(key), str) and row[key].strip()


def check_categories():
    rows = public_data(CATEGORIES)
    require(isinstance(rows, list), "invalid_categories")
    remaining = list(rows)
    while remaining:
        row = remaining.pop()
        require(isinstance(row, dict) and valid_id(row.get("categoryId"))
                and named(row, "name"), "invalid_category")
        children = row.get("categories")
        if children is not None:
            require(isinstance(children, list), "invalid_category_children")
            remaining.extend(children)
    return {"roots": len(rows), "status": "PASS" if rows else "EMPTY_VALID"}


def search():
    data = public_data(SEARCH)
    require(isinstance(data, dict) and isinstance(data.get("list"), list)
            and nonnegative(data.get("total")) and nonnegative(data.get("pages"))
            and data["pages"] == (data["total"] + 4) // 5, "invalid_search_page")
    # EsPageVO currently omits the page echo fields specified by CAT-001.
    for key, value in (("pageNum", 1), ("pageSize", 5)):
        if key in data:
            require(nonnegative(data[key]) and data[key] == value, "wrong_search_page")
    items = []
    for group in data["list"]:
        require(isinstance(group, dict) and isinstance(group.get("spus"), list), "invalid_group")
        items.extend(group["spus"])
    require(len(items) <= min(5, data["total"]) and bool(items) == bool(data["total"]),
            "inconsistent_search_count")
    for row in items:
        require(isinstance(row, dict) and valid_id(row.get("spuId")) and named(row, "spuName")
                and nonnegative(row.get("priceFee")) and isinstance(row.get("hasStock"), bool),
                "invalid_product")
    summary = {"status": "PASS" if items else "EMPTY_VALID", "total": data["total"],
               "items": len(items), "pageFieldsPresent": "pageNum" in data and "pageSize" in data}
    return summary, items[0]["spuId"] if items else None


def check_detail(spu_id):
    detail = public_data(DETAIL + spu_id)
    require(isinstance(detail, dict) and detail.get("spuId") == spu_id
            and named(detail, "name") and nonnegative(detail.get("priceFee"))
            and isinstance(detail.get("skus"), list) and detail["skus"], "invalid_product_detail")
    for sku in detail["skus"]:
        require(isinstance(sku, dict) and valid_id(sku.get("skuId"))
                and nonnegative(sku.get("priceFee")) and nonnegative(sku.get("stock")),
                "invalid_sku")
    return {"skus": len(detail["skus"])}


def checked(func, *args):
    try:
        return {"status": "PASS", **func(*args)}
    except Failure as error:
        return {"status": "FAIL", "reason": str(error)}


def valid_limits(concurrency, requests):
    return (type(concurrency) is int and type(requests) is int
            and 1 <= concurrency <= 4 and concurrency <= requests <= 50)


def search_sample(concurrency, requests, allow_empty):
    """Nearest-rank latency across all attempts, including failed requests."""
    require(valid_limits(concurrency, requests), "invalid_sample_limits")

    def attempt(_):
        start = perf_counter()
        try:
            _, sample = search()
            state = "PASS" if sample else "EMPTY_VALID"
        except Failure:
            state = "FAIL"
        return (perf_counter() - start) * 1000, state

    start = perf_counter()
    with ThreadPoolExecutor(max_workers=concurrency) as pool:
        results = list(pool.map(attempt, range(requests)))
    elapsed = max(perf_counter() - start, 1e-9)
    latencies = sorted(ms for ms, _ in results)
    empty = sum(state == "EMPTY_VALID" for _, state in results)
    errors = sum(state == "FAIL" for _, state in results) + (0 if allow_empty else empty)
    return {"status": "FAIL" if errors else ("EMPTY_VALID" if empty else "PASS"),
            "concurrency": concurrency, "requests": requests, "errors": errors, "empty": empty,
            "requestsPerSecond": round(requests / elapsed, 2),
            "p95Ms": round(latencies[math.ceil(0.95 * requests) - 1], 2),
            "p99Ms": round(latencies[math.ceil(0.99 * requests) - 1], 2)}


def run(allow_empty=False, concurrency=0, requests=0):
    report = {"atUtc": datetime.now(timezone.utc).isoformat(timespec="seconds"),
              "allowEmpty": allow_empty, "checks": {}}
    checks = report["checks"]
    for site in PORTS:
        checks[site] = checked(check_site, site)
        checks[site + "Auth"] = checked(check_auth, site)
    checks["categories"] = checked(check_categories)
    try:
        checks["search"], sample = search()
    except Failure as error:
        checks["search"] = {"status": "FAIL", "reason": str(error)}
        sample = None
    checks["detail"] = (checked(check_detail, sample) if sample else
                        {"status": "SKIPPED", "reason": "no_search_sample"})
    report["catalogReady"] = all(checks[key]["status"] == "PASS"
                                 for key in ("categories", "search", "detail"))
    states = {check["status"] for check in checks.values()}
    ok = "FAIL" not in states and (allow_empty or report["catalogReady"])
    if requests:
        if ok:
            report["searchSample"] = search_sample(concurrency, requests, allow_empty)
            ok = not report["searchSample"]["errors"]
            if report["searchSample"]["empty"]:
                states.add("EMPTY_VALID")
                report["catalogReady"] = False
        else:
            report["searchSample"] = {"status": "SKIPPED", "reason": "smoke_failed"}
    report["ok"] = ok
    report["status"] = "FAIL" if not ok else ("EMPTY_VALID" if "EMPTY_VALID" in states else "PASS")
    return report


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, allow_abbrev=False)
    parser.add_argument("--allow-empty", action="store_true",
                        help="accept a valid empty search or category list")
    parser.add_argument("--concurrency", type=int, help="optional search workers (1-4)")
    parser.add_argument("--requests", type=int, help="optional total search attempts (1-50)")
    args = parser.parse_args(argv)
    if args.concurrency is not None or args.requests is not None:
        if not valid_limits(args.concurrency, args.requests):
            parser.error("provide both --concurrency 1..4 and --requests up to 50, at least concurrency")
    report = run(args.allow_empty, args.concurrency or 0, args.requests or 0)
    print(json.dumps(report, separators=(",", ":")))
    return 0 if report["ok"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
