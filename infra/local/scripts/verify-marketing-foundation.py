#!/usr/bin/env python3
"""Probe local marketing foundations; --apply-sign-in enables one durable daily sign-in intent.

Uses only the isolated management-demo identities. It never enables marketing checkout,
changes permissions, creates a payment, or deletes business history.
"""
from __future__ import annotations

import argparse
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
import importlib.util
import json
from pathlib import Path
import sys
from zoneinfo import ZoneInfo

ROOT = Path(__file__).resolve().parents[3]
RUNTIME = ROOT / "infra/local/.runtime"


def load_demo():
    source = ROOT / "infra/local/scripts/prepare-management-aftersale-demo.py"
    spec = importlib.util.spec_from_file_location("marketing_foundation_demo", source)
    module = importlib.util.module_from_spec(spec)
    sys.modules[spec.name] = module
    spec.loader.exec_module(module)
    return module


def run(apply_sign_in: bool) -> dict:
    demo = load_demo()
    context, reason = demo.load_context()
    if context is None:
        raise RuntimeError("management context is unavailable: " + str(reason))
    client = demo.ApiClient(context["gateway"])
    checks = []
    tokens = {}

    def check(name, valid):
        checks.append({"name": name, "passed": bool(valid)})
        if not valid:
            raise RuntimeError("check failed: " + name)

    try:
        for name in ("consumerOwner", "merchantManager", "platformAuditor"):
            tokens[name] = demo.login(client, context, name)
        consumer = tokens["consumerOwner"]
        account = client.success("GET", "/mall4cloud_user/a/points/account", consumer)
        check("points-account-policy", account["exchangeRate"] == 100 and account["maxDeductionRate"] == 0.5)
        ledger = client.success("GET", "/mall4cloud_user/a/points/ledger?pageNum=1&pageSize=20", consumer)
        check("points-ledger-page", isinstance(ledger.get("list"), list))
        coupons = client.success("GET", "/mall4cloud_multishop/ua/coupons/page?pageNum=1&pageSize=20")
        check("public-coupon-page", isinstance(coupons.get("list"), list))
        mine = client.success("GET", "/mall4cloud_user/a/coupons/page?pageNum=1&pageSize=20", consumer)
        check("own-coupon-page", isinstance(mine.get("list"), list))
        _, envelope = client.call("GET", "/mall4cloud_user/a/points/account", tokens["merchantManager"])
        check("merchant-cannot-read-consumer-points", envelope.get("code") == "FORBIDDEN")
        _, envelope = client.call("POST", "/mall4cloud_user/p/points/adjustments", tokens["platformAuditor"],
                                  body={}, key="foundation-denied-adjustment", write=True)
        check("review-auditor-has-no-points-adjustment-grant", envelope.get("code") == "FORBIDDEN")
        _, envelope = client.call("GET", "/mall4cloud_multishop/m/coupons/page", tokens["merchantManager"])
        check("existing-manager-not-silently-granted-coupon-management", envelope.get("code") == "FORBIDDEN")
        for label, selection, expected in (
                ("points", {"points": 1}, "POINTS_INSUFFICIENT"),
                ("coupon", {"platformCouponId": "1"}, "COUPON_UNAVAILABLE")):
            body = {"cartItemIds": ["1"], "addressId": "1", **selection}
            _, envelope = client.call("POST", "/mall4cloud_order/a/checkout/quote", consumer, body=body, write=True)
            check("unfinished-" + label + "-checkout-is-disabled", envelope.get("code") == expected)

        if apply_sign_in:
            date = datetime.now(ZoneInfo("Asia/Shanghai")).date().isoformat()
            state_path = RUNTIME / "marketing-foundation-sign-in-intent.json"
            if state_path.exists():
                state = json.loads(state_path.read_text(encoding="utf-8"))
                if state["datasetId"] != context["datasetId"] or state["date"] != date:
                    raise RuntimeError("existing sign-in intent belongs to another dataset/day; preserve it for review")
            else:
                state = {"datasetId": context["datasetId"], "date": date,
                         "key": "marketing-foundation-sign-in-" + date,
                         "beforeBalance": account["ledgerBalance"], "alreadySignedBefore": account["signedToday"]}
                demo.save_json(state_path, state)

            def sign_in(_):
                return client.success("POST", "/mall4cloud_user/a/points/sign-in", consumer,
                                      body={}, key=state["key"], write=True)

            with ThreadPoolExecutor(max_workers=3) as pool:
                responses = list(pool.map(sign_in, range(3)))
            check("concurrent-daily-sign-in-at-most-one-award",
                  sum(not row["alreadySigned"] for row in responses) <= 1)
            after = client.success("GET", "/mall4cloud_user/a/points/account", consumer)
            page = client.success("GET", "/mall4cloud_user/a/points/ledger?pageNum=1&pageSize=100&type=SIGN_IN", consumer)
            business_id = "sign-in-" + context["actors"]["consumerOwner"]["userId"] + "-" + date
            entries = [row for row in page["list"] if row["businessId"] == business_id]
            check("one-persisted-sign-in-ledger", len(entries) == 1)
            expected_delta = 0 if state["alreadySignedBefore"] else entries[0]["delta"]
            check("sign-in-account-and-ledger-agree", after["ledgerBalance"] == state["beforeBalance"] + expected_delta)
            replay = sign_in(None)
            check("sign-in-replay-no-second-award", replay["alreadySigned"] and replay["rewardPoints"] == 0
                  and replay["account"]["ledgerBalance"] == after["ledgerBalance"])

        result = {"result": "PASS", "recordedAtUtc": datetime.now(timezone.utc).isoformat(),
                  "datasetId": context["datasetId"], "signInWriteEnabled": apply_sign_in,
                  "checks": checks, "checksPassed": len(checks),
                  "boundaries": ["No marketing payment or refund was created.",
                                 "Coupon management/claim/concurrency remain separate from these HTTP probes."]}
        demo.save_json(RUNTIME / "marketing-foundation-http.json", result)
        return {"result": "PASS", "checksPassed": len(checks), "signInWriteEnabled": apply_sign_in}
    finally:
        demo.logout(client, tokens)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apply-sign-in", action="store_true")
    args = parser.parse_args()
    try:
        print(json.dumps(run(args.apply_sign_in)))
    except Exception as error:
        # API failure messages are sanitized by the shared client; never dump request bodies/tokens.
        print(json.dumps({"result": "FAILED", "error": str(error)}))
        raise SystemExit(1)
