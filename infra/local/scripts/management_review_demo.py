"""Shared, credential-safe helpers for the DEMO-MGMT-01 review tools."""
from __future__ import annotations

import datetime as dt
import hashlib
import json
import os
import pathlib
import re
import tempfile
from urllib.error import HTTPError, URLError
from urllib.parse import urlsplit
from urllib.request import Request, urlopen

from management_demo_context import load_context, resolve_password


ROOT = pathlib.Path(__file__).resolve().parents[3]
RUNTIME = ROOT / "infra" / "local" / ".runtime"
CONTEXT_PATH = RUNTIME / "management-demo-context.json"
AFTERSALE_PATH = RUNTIME / "management-demo-aftersale.json"
REVIEWS_PATH = RUNTIME / "management-demo-reviews.json"
ACTOR_TYPES = {
    "merchantManager": 1,
    "merchantReader": 1,
    "foreignMerchant": 1,
    "platformAuditor": 2,
    "platformRestricted": 2,
    "consumerOwner": 0,
}
ID_PATTERN = re.compile(r"^[1-9][0-9]{0,18}$")
ENV_PATTERN = re.compile(r"^[A-Za-z_][A-Za-z0-9_]*$")


class DemoContextError(ValueError):
    pass


class DemoTransportError(RuntimeError):
    pass


class UnknownResult(DemoTransportError):
    """A write may have reached the server; retain the original intent."""


class ApiFailure(RuntimeError):
    def __init__(self, status: int, code: str):
        self.status = status
        safe_code = code if isinstance(code, str) and re.fullmatch(r"[A-Za-z0-9_]{1,64}", code) else "INVALID_ENVELOPE"
        self.code = safe_code
        super().__init__(f"HTTP {status} {safe_code}")


def response_is_unknown(envelope):
    if not isinstance(envelope, dict):
        return False
    details = envelope.get("details") if isinstance(envelope.get("details"), dict) else {}
    data = envelope.get("data") if isinstance(envelope.get("data"), dict) else {}
    state = envelope.get("operationState") or details.get("operationState") or data.get("operationState")
    code = envelope.get("code")
    return (isinstance(state, str) and state.upper() in {"UNKNOWN", "PROCESSING"}) or (
        isinstance(code, str) and code in {
            "A00005", "SERVICE_UNAVAILABLE", "IDEMPOTENCY_IN_PROGRESS", "OPERATION_UNKNOWN",
        }
    )


def _object(value, label):
    if not isinstance(value, dict):
        raise DemoContextError(f"{label} must be an object")
    return value


def _decimal_id(value, label):
    if not isinstance(value, str) or not ID_PATTERN.fullmatch(value):
        raise DemoContextError(f"{label} must be a positive decimal ID string")
    if int(value) > 9223372036854775807:
        raise DemoContextError(f"{label} exceeds the supported ID range")
    return value


def _first(mapping, *keys):
    for key in keys:
        value = mapping.get(key)
        if value not in (None, ""):
            return value
    return None


def _actor_login_fields(name, raw):
    actor = _object(raw, f"actors.{name}")
    principal = _first(actor, "principal", "username", "account", "loginName")
    env_key = actor.get("passwordEnvKey")
    if not isinstance(principal, str) or not principal.strip():
        raise DemoContextError(f"actors.{name} is missing principal/username")
    if not isinstance(env_key, str) or not ENV_PATTERN.fullmatch(env_key):
        raise DemoContextError(f"actors.{name} is missing a valid passwordEnvKey")
    declared_type = actor.get("sysType")
    if declared_type is not None and declared_type != ACTOR_TYPES[name]:
        raise DemoContextError(f"actors.{name} has an unexpected sysType")
    return {"principal": principal, "passwordEnvKey": env_key, "sysType": ACTOR_TYPES[name]}


def load_inputs(root: pathlib.Path = ROOT):
    runtime = root / "infra" / "local" / ".runtime"
    context_path = runtime / "management-demo-context.json"
    aftersale_path = runtime / "management-demo-aftersale.json"
    missing = [str(path.relative_to(root)) for path in (context_path, aftersale_path) if not path.is_file()]
    if missing:
        return None, missing
    try:
        context = load_context(context_path)
        aftersale = json.loads(aftersale_path.read_text(encoding="utf-8-sig"))
    except (OSError, json.JSONDecodeError, ValueError) as exc:
        raise DemoContextError("management demo context JSON could not be read") from exc
    context = _object(context, "management-demo-context")
    aftersale = _object(aftersale, "management-demo-aftersale")
    dataset_id = context.get("datasetId")
    if not isinstance(dataset_id, str) or not dataset_id.strip():
        raise DemoContextError("management-demo-context.datasetId is required")
    if aftersale.get("datasetId") not in (None, dataset_id):
        raise DemoContextError("management demo inputs have different datasetId values")
    actors_raw = _object(context.get("actors"), "actors")
    actors = {}
    missing_actors = [name for name in ACTOR_TYPES if name not in actors_raw]
    if missing_actors:
        raise DemoContextError("management context is missing required actors")
    for name in ACTOR_TYPES:
        actors[name] = _actor_login_fields(name, actors_raw[name])

    shops = _object(context.get("shops"), "shops")
    primary_actor = _object(actors_raw["merchantManager"], "actors.merchantManager")
    foreign_actor = _object(actors_raw["foreignMerchant"], "actors.foreignMerchant")
    primary_id = _first(shops, "primaryShopId", "merchantShopId", "mainShopId", "shopId")
    if primary_id is None:
        primary_id = _first(primary_actor, "shopId", "tenantId")
    foreign_id = _first(shops, "foreignShopId", "otherShopId", "secondaryShopId")
    if foreign_id is None:
        foreign_id = _first(foreign_actor, "shopId", "tenantId")
    primary_id = _decimal_id(primary_id, "shops.primaryShopId")
    foreign_id = _decimal_id(foreign_id, "shops.foreignShopId")
    if primary_id == foreign_id:
        raise DemoContextError("primary and foreign shops must be different")

    order_id = _decimal_id(aftersale.get("reviewOrderId"), "reviewOrderId")
    item_ids = aftersale.get("reviewableOrderItemIds")
    if not isinstance(item_ids, list) or len(item_ids) < 2:
        raise DemoContextError("reviewableOrderItemIds must contain at least two IDs")
    item_ids = [_decimal_id(value, "reviewableOrderItemIds[]") for value in item_ids]
    if len(set(item_ids)) != len(item_ids):
        raise DemoContextError("reviewableOrderItemIds must not contain duplicates")
    return {
        "datasetId": dataset_id,
        "consumerUserId": _decimal_id(context["actors"]["consumerOwner"]["userId"], "consumerOwner.userId"),
        "shops": {"primaryShopId": primary_id, "foreignShopId": foreign_id},
        "actors": actors,
        "reviewOrderId": order_id,
        "reviewableOrderItemIds": item_ids,
    }, []


def utc_now():
    return dt.datetime.now(dt.timezone.utc).isoformat(timespec="seconds").replace("+00:00", "Z")


def stable_key(dataset_id: str, operation: str, resource_id: str):
    digest = hashlib.sha256(f"{dataset_id}|{operation}|{resource_id}".encode("utf-8")).hexdigest()[:40]
    return f"demoMgmt{operation}_{digest}"


def initial_manifest(dataset_id=None, status="PLANNED"):
    return {
        "schemaVersion": 1,
        "datasetId": dataset_id,
        "consumerUserId": None,
        "status": status,
        "updatedAt": utc_now(),
        "writeEnabled": False,
        "reviews": {
            "merchantReply": {
                "reviewId": None,
                "orderId": None,
                "orderItemId": None,
                "spuId": None,
                "shopId": None,
                "status": "NOT_RUN",
                "version": None,
                "replyStatus": "NOT_RUN",
                "replyIntent": None,
            },
            "platformAudit": {
                "reviewId": None,
                "orderId": None,
                "orderItemId": None,
                "spuId": None,
                "shopId": None,
                "status": "NOT_RUN",
                "version": None,
                "auditIntent": None,
            },
        },
        "steps": [],
    }


def read_manifest(path: pathlib.Path = REVIEWS_PATH):
    if not path.is_file():
        return None
    try:
        value = json.loads(path.read_text(encoding="utf-8-sig"))
    except (OSError, json.JSONDecodeError) as exc:
        raise DemoContextError("management-demo-reviews.json could not be read") from exc
    return _object(value, "management-demo-reviews")


def save_manifest(value, path: pathlib.Path = REVIEWS_PATH):
    path.parent.mkdir(parents=True, exist_ok=True)
    value["updatedAt"] = utc_now()
    with tempfile.NamedTemporaryFile("w", encoding="utf-8", dir=path.parent,
                                     prefix=path.name + ".", suffix=".tmp", delete=False) as tmp:
        tmp.write(json.dumps(value, ensure_ascii=False, indent=2) + "\n")
        temp_path = pathlib.Path(tmp.name)
    os.replace(temp_path, path)


def append_step(manifest, name, status, **evidence):
    step = {"name": name, "status": status}
    step.update(evidence)
    steps = manifest.setdefault("steps", [])
    for index, existing in enumerate(steps):
        if isinstance(existing, dict) and existing.get("name") == name:
            steps[index] = step
            break
    else:
        steps.append(step)
    manifest["updatedAt"] = utc_now()


def merge_steps(manifest, incoming_steps):
    for step in incoming_steps:
        if not isinstance(step, dict) or not isinstance(step.get("name"), str) or not isinstance(step.get("status"), str):
            raise DemoContextError("management demo step is invalid")
        evidence = {key: value for key, value in step.items() if key not in {"name", "status"}}
        append_step(manifest, step["name"], step["status"], **evidence)


def read_password(actor_name, actor, root: pathlib.Path = ROOT):
    try:
        return resolve_password(actor, root / ".env")
    except (OSError, ValueError) as exc:
        raise DemoContextError(f"credential is unavailable for {actor_name}") from exc


class ApiClient:
    def __init__(self, base_url="http://127.0.0.1:8000", timeout=25):
        parsed = urlsplit(base_url)
        try:
            port = parsed.port
        except ValueError as exc:
            raise DemoContextError("base URL must be the local loopback gateway on port 8000") from exc
        if (
            parsed.scheme != "http"
            or parsed.hostname not in {"127.0.0.1", "localhost"}
            or port != 8000
            or parsed.username is not None
            or parsed.password is not None
            or parsed.path not in {"", "/"}
            or parsed.query
            or parsed.fragment
        ):
            raise DemoContextError("base URL must be the local loopback gateway on port 8000")
        self.base_url = base_url.rstrip("/")
        self.timeout = timeout

    def call(self, method, path, token=None, body=None, key=None, write=False):
        headers = {"Accept": "application/json", "locale": "zh_CN"}
        if body is not None:
            headers["Content-Type"] = "application/json"
        if token:
            headers["Authorization"] = token
        if key:
            headers["Idempotency-Key"] = key
        data = None if body is None else json.dumps(body, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
        request = Request(self.base_url + path, data=data, headers=headers, method=method.upper())
        try:
            response = urlopen(request, timeout=self.timeout)
        except HTTPError as exc:
            response = exc
        except (URLError, TimeoutError, OSError) as exc:
            if write:
                raise UnknownResult("write transport outcome is unknown") from exc
            raise DemoTransportError("read transport failed") from exc
        try:
            with response:
                status = response.status
                envelope = json.loads(response.read().decode("utf-8"))
        except (ValueError, OSError, UnicodeDecodeError) as exc:
            if write:
                raise UnknownResult("write response is invalid; retain the original intent") from exc
            raise DemoTransportError("read response is invalid") from exc
        if not isinstance(envelope, dict):
            if write:
                raise UnknownResult("write response is invalid; retain the original intent")
            raise DemoTransportError("response envelope is invalid")
        if write and (status >= 500 or response_is_unknown(envelope)):
            raise UnknownResult("write outcome is unknown; retain the original intent")
        return status, envelope

    def success(self, method, path, token=None, body=None, key=None, write=False):
        status, envelope = self.call(method, path, token, body, key, write)
        if status != 200 or envelope.get("code") != "00000":
            raise ApiFailure(status, str(envelope.get("code", "INVALID_ENVELOPE")))
        return envelope.get("data")


def login(client: ApiClient, actor_name, actor, root: pathlib.Path = ROOT):
    password = read_password(actor_name, actor, root)
    data = client.success(
        "POST", "/mall4cloud_auth/ua/login",
        body={"principal": actor["principal"], "credentials": password, "sysType": actor["sysType"]},
        write=True,
    )
    if not isinstance(data, dict) or not isinstance(data.get("accessToken"), str) or not data["accessToken"]:
        raise DemoTransportError(f"login returned no token for {actor_name}")
    if data.get("sysType") != actor["sysType"]:
        raise DemoContextError(f"login identity type mismatch for {actor_name}")
    return data["accessToken"]


def logout(client: ApiClient, token):
    if not token:
        return
    try:
        client.success("POST", "/mall4cloud_auth/login_out", token=token, body={}, write=True)
    except Exception:
        # Do not replace a business result with a cleanup failure or print any response.
        pass


def permission_session(client: ApiClient, token):
    data = client.success("GET", "/mall4cloud_rbac/session", token=token)
    if not isinstance(data, dict) or not isinstance(data.get("permissions"), list):
        raise DemoTransportError("permission session response is invalid")
    return {
        "sysType": data.get("sysType"),
        "tenantId": str(data.get("tenantId")) if data.get("tenantId") is not None else None,
        "permissions": set(value for value in data["permissions"] if isinstance(value, str)),
    }


def actor_has_review_read(sys_type, permissions):
    """Merchant list/detail require review:read; platform review operations require audit."""
    if sys_type == 1:
        return "review:read" in permissions
    if sys_type == 2:
        return "review:audit" in permissions
    return False


def actor_has_review_reply(sys_type, permissions):
    return sys_type == 1 and "review:reply" in permissions


def actor_has_review_audit(sys_type, permissions):
    return sys_type == 2 and "review:audit" in permissions


def validate_review_permissions(actor_name, permissions):
    required = {
        "merchantManager": {"review:read", "review:reply"},
        "merchantReader": {"review:read"},
        "foreignMerchant": {"review:read", "review:reply"},
        "platformAuditor": {"review:audit"},
        "platformRestricted": set(),
        "consumerOwner": set(),
    }
    forbidden = {
        "merchantManager": set(),
        "merchantReader": {"review:reply"},
        "foreignMerchant": set(),
        "platformAuditor": {"review:read"},
        "platformRestricted": {"review:audit"},
        "consumerOwner": {"review:read", "review:reply", "review:audit"},
    }
    if actor_name not in required:
        raise DemoContextError("unknown management review actor")
    missing = required[actor_name] - permissions
    extra = forbidden[actor_name] & permissions
    if missing:
        raise DemoContextError(f"required review permission is missing for {actor_name}")
    if extra:
        raise DemoContextError(f"unexpected review permission is granted to {actor_name}")


def reply_is_applied(review, intent):
    expected = intent.get("body", {}).get("reply") if isinstance(intent.get("body"), dict) else intent.get("reply")
    return isinstance(review, dict) and isinstance(expected, str) and review.get("merchantReply") == expected


def find_review_by_order_item(rows, order_item_id):
    for row in rows:
        if isinstance(row, dict) and str(row.get("orderItemId", "")) == str(order_item_id):
            return row
    return None


def page_rows(data):
    if not isinstance(data, dict) or not isinstance(data.get("list"), list):
        raise DemoTransportError("page response is invalid")
    return data["list"]


def expect_denied(client, method, path, token, allowed_codes=("FORBIDDEN", "NOT_FOUND")):
    status, envelope = client.call(method, path, token=token)
    code = envelope.get("code")
    if (status, code) not in ((403, "FORBIDDEN"), (404, "NOT_FOUND")) or code not in allowed_codes:
        raise ApiFailure(status, str(code or "INVALID_ENVELOPE"))
    return {"httpStatus": status, "code": code}


def manifest_sample(manifest, name):
    reviews = manifest.get("reviews")
    if not isinstance(reviews, dict) or not isinstance(reviews.get(name), dict):
        raise DemoContextError(f"review sample {name} is missing from manifest")
    return reviews[name]


def safe_error(exc):
    if isinstance(exc, ApiFailure):
        return {"status": exc.status, "code": exc.code}
    if isinstance(exc, UnknownResult):
        return {"operationState": "UNKNOWN"}
    if isinstance(exc, DemoContextError):
        return {"code": "CONTEXT_NOT_READY"}
    if isinstance(exc, DemoTransportError):
        return {"code": "TRANSPORT_OR_RESPONSE_ERROR"}
    return {"code": "UNEXPECTED_ERROR"}
