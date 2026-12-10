#!/usr/bin/env python3
"""Explicit local audit of c82ee7d consumer and management contracts.

Uses existing synthetic consumers; writes retain their original bodies/versions.
No payment switch, seed reset, production credentials or business-data deletion.
An uncertain write stops for inspection instead of issuing another intention.
"""
from __future__ import annotations

import argparse
import base64
import copy
import hashlib
import importlib.util
from pathlib import Path
import sys
import time
from urllib.parse import urlsplit
from urllib.request import Request, build_opener, HTTPRedirectHandler
import uuid

ROOT = Path(__file__).resolve().parents[3]
RUNTIME = ROOT / "infra/local/.runtime"
STATE = RUNTIME / "consumer-management-state.json"
REPORT = RUNTIME / "consumer-management-http.json"
PNG = base64.b64decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAAC0lEQVR4nGP4DwQACfsD/fteaysAAAAASUVORK5CYII=")


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def signed_put(ticket, payload):
    """Use only ticket headers for local object storage, never the mall token."""
    target = urlsplit(ticket["uploadUrl"])
    if target.scheme not in {"http", "https"} or target.hostname not in {"127.0.0.1", "localhost", "::1"} or target.username or target.password:
        raise RuntimeError("file ticket must name a local object store")
    headers = {"Content-Type": "image/png"}
    for key, value in ticket.get("headers", {}).items():
        if key.lower() in {"authorization", "cookie", "proxy-authorization"}:
            raise RuntimeError("file ticket requested a forbidden credential header")
        if key.lower() != "content-type":
            headers[key] = value
    with build_opener(NoRedirect()).open(Request(ticket["uploadUrl"], data=payload, headers=headers, method="PUT"), timeout=30) as reply:
        if reply.status not in {200, 204}:
            raise RuntimeError("signed object-store PUT failed")


def upload_ready_image(demo, client, token, scene, state, save, name, prepare_only=False, owner_user_id=None):
    """Local FILE helper shared with management verification.

    Journals contain only non-secret file metadata. Signed URLs and ticket headers
    stay in memory. Completed phases are reused; uncertain writes stop.
    prepare_only leaves an UPLOADING file for the non-READY ownership probe.
    """
    journal = state.setdefault("fileIntents", {})
    item = journal.setdefault(name, {"scene": scene, "sha256": hashlib.sha256(PNG).hexdigest(),
                                     "completeKey": str(uuid.uuid4())})
    if owner_user_id is not None:
        if item.setdefault("ownerUserId", str(owner_user_id)) != str(owner_user_id):
            raise RuntimeError("saved file owner identity changed")
    if item["scene"] != scene or item["sha256"] != hashlib.sha256(PNG).hexdigest():
        raise RuntimeError("saved file intention changed")
    if item.get("readyInfo") and not prepare_only:
        return item["readyInfo"]
    save()
    def phase(label, action, durable_result=lambda value: value):
        operation = item.setdefault(label, {})
        if operation.get("completed"):
            return operation.get("result")
        if operation.get("attempted"):
            raise RuntimeError("inspect the original uncertain FILE intention: " + name + "/" + label)
        operation["attempted"] = True
        save()
        result = action()
        operation.update(completed=True, result=durable_result(result))
        save()
        return result
    body = item.setdefault("ticketBody", {"scene": scene, "fileName": name + ".png", "contentType": "image/png",
                                          "size": len(PNG), "sha256": item["sha256"]})
    save()
    def file_metadata(value):
        file_id = str(value["fileId"])
        if not file_id.isdecimal() or int(file_id) < 1:
            raise RuntimeError("invalid FILE ticket identity; preserve the original intention")
        return {"fileId": file_id, **({"status": value["status"]} if "status" in value else {})}
    ticket = phase("ticket", lambda: client.success("POST", "/mall4cloud_biz/a/files/upload-ticket", token, body, write=True), file_metadata)
    file_id = str(ticket["fileId"])
    if prepare_only:
        return {"fileId": file_id, "status": "UPLOADING"}
    if not item.get("put", {}).get("completed") and "uploadUrl" not in ticket:
        if item.get("put", {}).get("attempted"):
            raise RuntimeError("inspect the original uncertain FILE intention: " + name + "/put")
        raise RuntimeError("preserve fileId=" + file_id + "; its ticket exists but the signed PUT URL was not retained; inspect before continuing")
    phase("put", lambda: signed_put(ticket, PNG), lambda value: None)
    phase("complete", lambda: client.success("POST", "/mall4cloud_biz/a/files/" + file_id + "/complete", token,
          {"sha256": item["sha256"]}, item["completeKey"], write=True), file_metadata)
    until = time.monotonic() + 180
    while True:
        info = client.success("GET", "/mall4cloud_biz/a/files/" + file_id, token)
        if info["status"] == "READY":
            if not info.get("url"):
                raise RuntimeError("READY file has no public URL")
            public = urlsplit(info["url"])
            if public.query or public.fragment or public.username or public.password:
                raise RuntimeError("READY public image URL must not contain signed parameters or credentials")
            item["readyInfo"] = {**file_metadata(info), "url": info["url"]}
            save()
            return item["readyInfo"]
        if info["status"] != "PROCESSING" or time.monotonic() >= until:
            raise RuntimeError("preserve the fileId and inspect its non-READY outcome")
        time.sleep(1)


def helpers():
    spec = importlib.util.spec_from_file_location("consumer_management_demo", ROOT / "infra/local/scripts/prepare-management-aftersale-demo.py")
    module = importlib.util.module_from_spec(spec)
    sys.modules[spec.name] = module
    spec.loader.exec_module(module)
    return module


def freeze_profile_owner(state, profiles):
    current = {who: str(profile["userId"]) for who, profile in profiles.items()}
    bindings = state.setdefault("identityBindings", dict(current))
    if any(bindings.get(who) != user_id for who, user_id in current.items()):
        raise RuntimeError("the logged-in consumer identity differs from the frozen journal")
    if "profileOwner" not in state:
        candidates = [who for who in ("buyer", "other") if 1 <= len(profiles[who]["nickname"]) <= 20]
        if not candidates:
            raise RuntimeError("no valid synthetic profile nickname; do not truncate a dataset marker")
        source = candidates[0]
        state["profileOwner"] = {"actor": "profileBuyer", "sourceActor": source, "userId": current[source]}
    owner = state["profileOwner"]
    if owner["actor"] != "profileBuyer" or owner["userId"] != current.get(owner["sourceActor"]):
        raise RuntimeError("the frozen profile owner changed")
    if bindings.setdefault("profileBuyer", owner["userId"]) != owner["userId"]:
        raise RuntimeError("the frozen profile write identity changed")
    return owner


def active_checks(state):
    resolved = set(state.get("resolvedRejectedChecks", {}))
    for name, proof in state.get("recoveredChecks", {}).items():
        operation = state.get("intents", {}).get(proof.get("operation"), {})
        if proof.get("noWriteProof") and operation.get("completed"):
            resolved.add(name)
    return {key: value for key, value in state["checks"].items() if key not in resolved}


def run(resume=False):
    demo = helpers()
    context, reason = demo.load_context()
    if not context:
        raise RuntimeError("synthetic management context unavailable: " + str(reason))
    if urlsplit(context["gateway"]).hostname not in {"127.0.0.1", "localhost"}:
        raise RuntimeError("only the configured local gateway is allowed")
    if STATE.exists() and not resume:
        raise RuntimeError("retain the existing journal and use --resume")
    state = demo.read_json(STATE) or {"datasetId": context["datasetId"], "intents": {}, "checks": {}}
    if state["datasetId"] != context["datasetId"]:
        raise RuntimeError("the saved journal belongs to another dataset")
    if state.get("completed"):
        return {"result": "PASS", "alreadyCompleted": True, "checks": len(state["checks"])}
    groups = state.setdefault("groups", {})
    client = demo.ApiClient(context["gateway"])
    tokens = {}
    report = {"result": "RUNNING", "frontend": "c82ee7d", "realFunds": False,
              "requests": [], "startedAtUtc": demo.utc_now()}
    previous = demo.read_json(REPORT)
    history = state.setdefault("previousReports", [])
    if previous and previous.get("result") == "FAILED" and not any(row.get("startedAtUtc") == previous.get("startedAtUtc") for row in history):
        history.append({key: value for key, value in previous.items() if key != "previousAttempts"})
    report["previousAttempts"] = copy.deepcopy(history)

    def save():
        demo.save_json(STATE, state)

    def check(name, value):
        state["checks"][name] = bool(value)
        save()
        if not value:
            raise RuntimeError("check failed: " + name)

    def request(method, path, who="buyer", body=None, expected=200, code="00000"):
        status, envelope = client.call(method, path, tokens.get(who), body=body, write=method != "GET")
        report["requests"].append({"method": method, "path": path.split("?")[0], "httpStatus": status, "code": envelope.get("code")})
        state["requestCounter"] = state.get("requestCounter", 0) + 1
        check(str(state["requestCounter"]) + " " + method + " " + path.split("?")[0], status == expected and envelope.get("code") == code)
        return envelope.get("data")

    def write(name, method, path, body=None, who="buyer", expected=200, code="00000"):
        actor_id = state.get("identityBindings", {}).get(who)
        if actor_id is None:
            raise RuntimeError("the write actor has not been frozen: " + who)
        operation = state["intents"].setdefault(name, {"method": method, "path": path, "body": body,
                                                       "actor": who, "actorId": actor_id,
                                                       "expectedHttp": expected, "expectedCode": code})
        if (operation["method"], operation["path"], operation.get("actor", who)) != (method, path, who):
            raise RuntimeError("saved operation location changed")
        if operation.get("actorId", actor_id) != actor_id:
            raise RuntimeError("saved write actor identity changed")
        if operation.get("completed"):
            return operation.get("result")
        if operation.get("attempted"):
            raise RuntimeError("inspect the original uncertain intention before resuming: " + name)
        operation["attempted"] = True
        save()
        value = request(method, path, who, operation["body"], expected, code)
        operation.update(completed=True, result=value)
        save()
        return value

    def snapshot(name, path, who="buyer"):
        if name not in state:
            state[name] = request("GET", path, who)
            save()
        return state[name]

    def done(name):
        groups[name] = True
        save()

    def check_once(name, producer):
        if state["checks"].get(name) is not True:
            check(name, producer())

    def profile_body(profile):
        return {key: profile[key] for key in ("nickname", "gender", "birthday", "email", "version")}

    try:
        tokens["buyer"] = demo.login(client, context, "consumerOwner")
        env = demo.parse_local_env()
        other_phone = env["MORROW_DEMO_PHONE"]
        other_key = "MORROW_DEMO_PASSWORD"
        if other_phone == context["actors"]["consumerOwner"]["principal"]:
            other_phone, other_key = env["MORROW_TEST_PHONE"], "MORROW_TEST_PASSWORD"
        tokens["other"] = client.success("POST", "/mall4cloud_auth/ua/login", body={"principal": other_phone,
            "credentials": env[other_key], "sysType": 0}, write=True)["accessToken"]
        live_profiles = {who: request("GET", "/mall4cloud_user/a/user/simple_info", who) for who in ("buyer", "other")}
        owner = freeze_profile_owner(state, live_profiles)
        profile_actor = owner["actor"]
        tokens[profile_actor] = tokens[owner["sourceActor"]]
        foreign_actor = "other" if owner["sourceActor"] == "buyer" else "buyer"
        save()
        product = str(env["MORROW_DEMO_SPU_ID"])
        favorite_path = "/mall4cloud_product/a/favorites"
        if not groups.get("favorites"):
            prior = snapshot("favoriteBefore", favorite_path + "/" + product)["selected"]
            other_before = snapshot("otherFavoriteBefore", favorite_path + "/" + product, "other")["selected"]
            write("favorite-on", "PUT", favorite_path, {"spuId": product, "selected": True})
            write("favorite-repeat-target", "PUT", favorite_path, {"spuId": product, "selected": True})
            page = request("GET", favorite_path + "/page?pageNum=1&pageSize=100")
            check("favorite-target-no-duplicates", sum(str(row["spuId"]) == product for row in page["list"]) == 1)
            check("favorite-isolated-owner", request("GET", favorite_path + "/" + product, "other")["selected"] == other_before)
            write("favorite-forged-owner", "PUT", favorite_path, {"spuId": product, "selected": True, "userId": "1"}, expected=422, code="VALIDATION_FAILED")
            write("favorite-restore", "PUT", favorite_path, {"spuId": product, "selected": prior})
            done("favorites")
        profile_path = "/mall4cloud_user/a/user"
        if not groups.get("profile"):
            profile = snapshot("validProfileBefore", profile_path + "/simple_info", profile_actor)
            body = profile_body(profile)
            saved = write("profile-valid-owner-same-values", "POST", profile_path, body, profile_actor)
            check("profile-cas-advances", saved["version"] == profile["version"] + 1)
            write("profile-valid-owner-stale", "POST", profile_path, body, profile_actor, expected=409, code="VERSION_CONFLICT")
            current = request("GET", profile_path + "/simple_info", profile_actor)
            check("profile-owner-avatar-preserved", current["userId"] == profile["userId"] and current["avatarUrl"] == profile["avatarUrl"])
            check("profile-values-preserved", all(current[key] == profile[key] for key in ("nickname", "gender", "birthday", "email")))
            write("profile-valid-owner-forged-id", "POST", profile_path, {**body, "version": current["version"], "userId": "1"}, profile_actor, expected=422, code="VALIDATION_FAILED")
            write("legacy-valid-owner-cannot-bypass-ready", "POST", profile_path + "/ma/update_user", {"pic": "https://invalid.example/unclaimed.png"}, profile_actor, expected=422, code="VALIDATION_FAILED")
            done("profile")
        preferences_path = "/mall4cloud_user/a/notification-preferences"
        if not groups.get("preferences"):
            preferences = snapshot("preferencesBefore", preferences_path)
            saved_preferences = write("preferences-same-values", "PUT", preferences_path, preferences)
            check("preferences-cas-advances", saved_preferences["version"] == preferences["version"] + 1)
            write("preferences-stale", "PUT", preferences_path, preferences, expected=409, code="VERSION_CONFLICT")
            done("preferences")
        if not groups.get("shops"):
            shops = request("GET", "/mall4cloud_multishop/ua/shops/page?pageNum=1&pageSize=100", "anonymous")
            check("shop-search-page", isinstance(shops.get("list"), list) and shops["pageNum"] == 1)
            request("GET", profile_path + "/simple_info", "anonymous", expected=401, code="A00004")
            done("shops")
        if not groups.get("avatar"):
            before = snapshot("avatarValidProfileBefore", profile_path + "/simple_info", profile_actor)
            user_id = str(before["userId"])
            if not user_id.isdecimal() or int(user_id) < 1:
                raise RuntimeError("invalid consumer profile owner")
            sql = demo.FixtureSql()
            if "avatarFileBefore" not in state:
                old_id = sql.query("SELECT COALESCE(CAST(avatar_file_id AS CHAR),'') FROM mall4cloud_user.consumer_profile WHERE user_id=" + user_id + ";")
                if before.get("avatarUrl") and not old_id:
                    raise RuntimeError("legacy avatar has no recoverable fileId; preserve it instead of replacing it")
                if old_id and not old_id.isdecimal():
                    raise RuntimeError("invalid original avatar fileId")
                state["avatarFileBefore"] = old_id or None
                save()
            pending = upload_ready_image(demo, client, tokens[profile_actor], "AVATAR", state, save, "consumer-valid-owner-avatar-pending", prepare_only=True, owner_user_id=user_id)
            ready = upload_ready_image(demo, client, tokens[profile_actor], "AVATAR", state, save, "consumer-valid-owner-avatar-ready", owner_user_id=user_id)
            write("avatar-valid-owner-not-ready", "POST", profile_path, {**profile_body(before), "avatarFileId": str(pending["fileId"])}, profile_actor, expected=409, code="FILE_NOT_READY")
            other = snapshot("avatarForeignProfileBefore", profile_path + "/simple_info", foreign_actor)
            rejected_foreign_body = profile_body(other)
            # The synthetic context nickname can be a long dataset marker. Supply a valid
            # attempted nickname only in this rejected write so FILE ownership is reached;
            # verify afterwards that both the original nickname and version remain intact.
            if len(rejected_foreign_body["nickname"]) > 20:
                rejected_foreign_body["nickname"] = "头像归属拒绝验证"
            write("avatar-valid-owner-foreign-rejected", "POST", profile_path, {**rejected_foreign_body, "avatarFileId": str(ready["fileId"])}, foreign_actor, expected=409, code="FILE_NOT_READY")
            saved_avatar = write("avatar-valid-owner-claim-ready", "POST", profile_path, {**profile_body(before), "avatarFileId": str(ready["fileId"])}, profile_actor)
            check("avatar-own-ready-visible", saved_avatar["avatarUrl"] == ready["url"] and saved_avatar["version"] == before["version"] + 1)
            reference = "SELECT COUNT(*) FROM mall4cloud_biz.morrow_file_reference WHERE reference_type='USER_AVATAR' AND reference_id='" + user_id + "' AND released_at IS NULL AND file_id="
            check_once("avatar-reference-claimed", lambda: sql.query(reference + str(ready["fileId"]) + ";") == "1")
            restored = write("avatar-valid-owner-restore-original", "POST", profile_path, {**profile_body(saved_avatar), "avatarFileId": state["avatarFileBefore"]}, profile_actor)
            check("avatar-restored-original", restored["avatarUrl"] == before["avatarUrl"])
            check("avatar-test-reference-released", sql.query(reference + str(ready["fileId"]) + ";") == "0")
            if state["avatarFileBefore"]:
                check("avatar-original-reference-restored", sql.query(reference + state["avatarFileBefore"] + ";") == "1")
            foreign_after = request("GET", profile_path + "/simple_info", foreign_actor)
            check("avatar-foreign-profile-preserved", all(foreign_after[key] == other[key] for key in ("userId", "version", "nickname", "avatarUrl")))
            for name, item in (("ready", ready), ("pending", pending)):
                write("avatar-valid-owner-delete-" + name, "DELETE", "/mall4cloud_biz/a/files/" + str(item["fileId"]), who=profile_actor)
            done("avatar")
        if any(op.get("attempted") and not op.get("completed") and not op.get("resolvedRejected")
               for op in state["intents"].values()):
            raise RuntimeError("an original write intention remains unresolved")
        if not all(active_checks(state).values()):
            raise RuntimeError("a verification check remains unresolved")
        state["completed"] = True
        save()
        report["result"] = "PASS"
    except Exception as error:
        report.update(result="FAILED", error=type(error).__name__ + ": " + str(error))
        raise
    finally:
        demo.logout(client, tokens)
        report["checks"] = state["checks"]
        report["resolvedRejectedChecks"] = state.get("resolvedRejectedChecks", {})
        report["recoveredChecks"] = state.get("recoveredChecks", {})
        report["activeChecks"] = active_checks(state)
        report["finishedAtUtc"] = demo.utc_now()
        demo.save_json(REPORT, report)
    return {"result": report["result"], "checks": len(state["checks"]), "report": str(REPORT.relative_to(ROOT))}


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--run-fixtures", action="store_true", help="Allow synthetic HTTP writes on the local gateway.")
    parser.add_argument("--resume", action="store_true")
    args = parser.parse_args(argv)
    if not args.run_fixtures:
        parser.error("explicit --run-fixtures is required; --resume alone never permits writes")
    try:
        print(run(args.resume))
        return 0
    except Exception as error:
        print(type(error).__name__ + ": " + str(error), file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
