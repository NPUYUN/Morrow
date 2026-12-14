"""Shared reader for the isolated management-demo identity context.

The context deliberately carries identity metadata only. Passwords are resolved
separately from a named environment variable or the ignored repository .env file.
"""

from __future__ import annotations

import json
import os
import re
from pathlib import Path
from typing import Any, Mapping
from urllib.parse import urlsplit


SCHEMA_VERSION = 1
ACTOR_NAMES = (
    "merchantManager",
    "merchantReader",
    "foreignMerchant",
    "platformAuditor",
    "platformRestricted",
    "consumerOwner",
)
_ID_RE = re.compile(r"^[1-9][0-9]{0,18}$")
_DATASET_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._-]{0,31}$")
_ENV_KEY_RE = re.compile(r"^[A-Z][A-Z0-9_]{0,127}$")
_REPO_ROOT = Path(__file__).resolve().parents[3]


def parse_env_file(path: str | os.PathLike[str], allowed_keys: set[str] | None = None) -> dict[str, str]:
    """Read simple KEY=value entries without logging or expanding their values."""
    result: dict[str, str] = {}
    source = Path(path)
    if not source.is_file():
        return result
    for line in source.read_text(encoding="utf-8-sig").splitlines():
        stripped = line.strip()
        if not stripped or stripped.startswith("#"):
            continue
        if stripped.startswith("export "):
            stripped = stripped[7:].lstrip()
        if "=" not in stripped:
            continue
        key, value = stripped.split("=", 1)
        key = key.strip()
        if not _ENV_KEY_RE.fullmatch(key):
            continue
        if allowed_keys is not None and key not in allowed_keys:
            continue
        value = value.strip()
        if len(value) >= 2 and value[0] == value[-1] and value[0] in "\"'":
            value = value[1:-1]
        elif " #" in value:
            value = value.split(" #", 1)[0].rstrip()
        result[key] = value
    return result


def _require_mapping(value: Any, label: str) -> Mapping[str, Any]:
    if not isinstance(value, Mapping):
        raise ValueError(f"{label} must be an object")
    return value


def _positive_id(value: Any, label: str) -> str:
    if not isinstance(value, str) or not _ID_RE.fullmatch(value):
        raise ValueError(f"{label} must be a positive decimal string")
    if int(value) > 9_223_372_036_854_775_807:
        raise ValueError(f"{label} exceeds signed 64-bit range")
    return value


def _check_no_secrets(value: Any, where: str = "context") -> None:
    if isinstance(value, Mapping):
        for key, nested in value.items():
            key_text = str(key)
            lowered = key_text.casefold()
            if key_text != "passwordEnvKey" and any(
                marker in lowered
                for marker in ("password", "token", "secret", "authorization", "privateurl")
            ):
                raise ValueError(f"{where} contains a forbidden credential field")
            _check_no_secrets(nested, f"{where}.{key_text}")
    elif isinstance(value, list):
        for index, nested in enumerate(value):
            _check_no_secrets(nested, f"{where}[{index}]")


def load_context(path: str | os.PathLike[str]) -> dict[str, Any]:
    """Load and strictly validate a schema-v1 management demo context."""
    source = Path(path)
    try:
        context = json.loads(source.read_text(encoding="utf-8"))
    except FileNotFoundError as exc:
        raise ValueError(f"management demo context does not exist: {source}") from exc
    except (OSError, json.JSONDecodeError) as exc:
        raise ValueError("management demo context is unreadable or invalid JSON") from exc

    root = _require_mapping(context, "context")
    _check_no_secrets(root)
    if set(root) != {"schemaVersion", "datasetId", "gateway", "shops", "actors"}:
        raise ValueError("context contains an unsupported field set")
    if root.get("schemaVersion") != SCHEMA_VERSION or isinstance(root.get("schemaVersion"), bool):
        raise ValueError("unsupported management demo context schemaVersion")
    dataset_id = root.get("datasetId")
    if not isinstance(dataset_id, str) or not _DATASET_RE.fullmatch(dataset_id):
        raise ValueError("datasetId has an invalid format")

    gateway = root.get("gateway")
    if not isinstance(gateway, str):
        raise ValueError("gateway must be a loopback URL")
    parsed = urlsplit(gateway)
    if (
        parsed.scheme != "http"
        or parsed.hostname not in {"127.0.0.1", "localhost"}
        or parsed.port != 8000
        or parsed.username is not None
        or parsed.password is not None
        or parsed.path not in {"", "/"}
        or parsed.query
        or parsed.fragment
    ):
        raise ValueError("gateway must be the local loopback gateway on port 8000")

    shops = _require_mapping(root.get("shops"), "shops")
    if set(shops) != {"primaryShopId", "foreignShopId"}:
        raise ValueError("shops contains an unsupported field set")
    primary_shop_id = _positive_id(shops.get("primaryShopId"), "shops.primaryShopId")
    foreign_shop_id = _positive_id(shops.get("foreignShopId"), "shops.foreignShopId")
    if primary_shop_id == foreign_shop_id:
        raise ValueError("primaryShopId and foreignShopId must differ")

    actors = _require_mapping(root.get("actors"), "actors")
    if set(actors) != set(ACTOR_NAMES):
        raise ValueError("actors must contain exactly the six management demo actors")
    expected_sys_types = {
        "merchantManager": 1,
        "merchantReader": 1,
        "foreignMerchant": 1,
        "platformAuditor": 2,
        "platformRestricted": 2,
        "consumerOwner": 0,
    }
    expected_tenants: dict[str, str | None] = {
        "merchantManager": primary_shop_id,
        "merchantReader": primary_shop_id,
        "foreignMerchant": foreign_shop_id,
        "platformAuditor": None,
        "platformRestricted": None,
        "consumerOwner": None,
    }
    expected_role_counts = {
        "merchantManager": 1,
        "merchantReader": 1,
        "foreignMerchant": 1,
        "platformAuditor": 1,
        "platformRestricted": 0,
        "consumerOwner": 0,
    }
    expected_password_keys = {
        "merchantManager": "MORROW_MGMT_MERCHANT_MANAGER_PASSWORD",
        "merchantReader": "MORROW_MGMT_MERCHANT_READER_PASSWORD",
        "foreignMerchant": "MORROW_MGMT_FOREIGN_MERCHANT_PASSWORD",
        "platformAuditor": "MORROW_MGMT_PLATFORM_AUDITOR_PASSWORD",
        "platformRestricted": "MORROW_MGMT_PLATFORM_RESTRICTED_PASSWORD",
        "consumerOwner": "MORROW_MGMT_CONSUMER_OWNER_PASSWORD",
    }
    seen_ids: set[str] = set()
    seen_role_ids: set[str] = set()
    seen_principals: set[str] = set()
    for name in ACTOR_NAMES:
        actor = _require_mapping(actors[name], f"actors.{name}")
        if set(actor) != {"principal", "sysType", "userId", "uid", "tenantId", "roleIds", "passwordEnvKey"}:
            raise ValueError(f"actors.{name} contains an unsupported field set")
        for field in ("userId", "uid"):
            identifier = _positive_id(actor.get(field), f"actors.{name}.{field}")
            if identifier in seen_ids:
                raise ValueError("actor userId and uid values must be unique")
            seen_ids.add(identifier)
        if actor.get("sysType") != expected_sys_types[name] or isinstance(actor.get("sysType"), bool):
            raise ValueError(f"actors.{name}.sysType does not match the actor role")
        tenant = actor.get("tenantId")
        if expected_tenants[name] is None:
            if tenant is not None:
                raise ValueError(f"actors.{name}.tenantId must be null")
        elif _positive_id(tenant, f"actors.{name}.tenantId") != expected_tenants[name]:
            raise ValueError(f"actors.{name}.tenantId does not match its shop")
        principal = actor.get("principal")
        if not isinstance(principal, str) or not principal or len(principal) > 64:
            raise ValueError(f"actors.{name}.principal must be a non-empty string")
        if principal.casefold() in seen_principals:
            raise ValueError("actor principals must be unique")
        seen_principals.add(principal.casefold())
        if expected_sys_types[name] == 0:
            if not re.fullmatch(r"199[0-9]{8}", principal):
                raise ValueError("consumer principal must be a synthetic 199 phone number")
        elif not re.fullmatch(r"[A-Za-z0-9_]{4,16}", principal) or principal.isdigit():
            raise ValueError(f"actors.{name}.principal does not meet the username rule")
        role_ids = actor.get("roleIds")
        if not isinstance(role_ids, list) or len(role_ids) != expected_role_counts[name]:
            raise ValueError(f"actors.{name}.roleIds has an invalid role count")
        for role_index, role_id in enumerate(role_ids):
            _positive_id(role_id, f"actors.{name}.roleIds[{role_index}]")
            if role_id in seen_role_ids:
                raise ValueError("roleIds must be unique across actors")
            seen_role_ids.add(role_id)
        password_key = actor.get("passwordEnvKey")
        if password_key != expected_password_keys[name]:
            raise ValueError(f"actors.{name}.passwordEnvKey does not match the shared contract")
    return dict(root)


def resolve_password(actor: Mapping[str, Any], env_path: str | os.PathLike[str] | None = None) -> str:
    """Resolve one actor password from the process environment or ignored .env.

    Values are returned to the caller and are never printed or included in context.
    """
    actor_obj = _require_mapping(actor, "actor")
    key = actor_obj.get("passwordEnvKey")
    if not isinstance(key, str) or not _ENV_KEY_RE.fullmatch(key):
        raise ValueError("actor passwordEnvKey is invalid")
    value = os.environ.get(key)
    if value is None or not value.strip():
        env_file = Path(env_path) if env_path is not None else _REPO_ROOT / ".env"
        value = parse_env_file(env_file, {key}).get(key)
    if value is None or not value.strip() or "replace-me" in value.casefold():
        raise ValueError(f"set {key} in the local environment or ignored .env")
    return value
