"""Read-only anonymous HTTP checks for the public catalog and legal endpoints.

The probe intentionally has a narrow surface: every discovered operation must
be an anonymous GET, the origin must be the local Morrow gateway, and a fresh
runtime-evidence file must confirm the running source/JAR/database versions.
"""

from __future__ import annotations

import argparse
import json
import re
import socket
import sys
from datetime import datetime, timedelta, timezone
from pathlib import Path
from typing import Any, Callable
from urllib.error import HTTPError, URLError
from urllib.parse import quote, urlencode, urlsplit, urlunsplit
from urllib.request import HTTPRedirectHandler, ProxyHandler, Request, build_opener

TOOLS_DIR = Path(__file__).resolve().parent
ROOT = TOOLS_DIR.parents[2]
DEFAULT_OPENAPI = ROOT / "docs" / "api" / "openapi-v1.json"
DEFAULT_BASE_URL = "http://127.0.0.1:8000"
DEFAULT_RUNTIME_EVIDENCE = (
    ROOT / "infra" / "local" / ".runtime" / "public-catalog-runtime-evidence.json"
)
DEFAULT_REPORT = (
    ROOT / "infra" / "local" / ".runtime" / "public-catalog-http-incremental.json"
)
RUNTIME_REPORT_ROOT = (ROOT / "infra" / "local" / ".runtime").resolve()
MAX_RESPONSE_BYTES = 4 * 1024 * 1024
MAX_EVIDENCE_AGE = timedelta(minutes=30)
MIN_CATALOG_MIGRATION = 670  # frozen contract completion

TARGET_OPERATION_IDS = (
    "CAT-003",
    "CAT-004",
    "CAT-005",
    "CAT-006",
    "CAT-007",
    "CAT-009",
    "PROMO-001",
    "PROMO-004",
    "PROMO-005",
    "PROMO-006",
    "OPS-COUPON-01",
    "COMMON-002",
)

DECIMAL_ID = re.compile(r"^(0|[1-9][0-9]{0,18})$")
POSITIVE_ID = re.compile(r"^[1-9][0-9]{0,18}$")
SHA256 = re.compile(r"^[A-Fa-f0-9]{64}$")


class ProbeConfigurationError(ValueError):
    """The contract or runtime evidence is not safe to use for live requests."""


def _import_contract_helpers():
    if str(TOOLS_DIR) not in sys.path:
        sys.path.insert(0, str(TOOLS_DIR))
    try:
        from probe_http_contract import find_operation, validate_response
    except ImportError as error:  # pragma: no cover - environment-dependent
        raise ProbeConfigurationError(
            "contract validator dependencies are unavailable"
        ) from error
    return find_operation, validate_response


find_operation, validate_response = _import_contract_helpers()


def load_openapi(path: Path = DEFAULT_OPENAPI) -> dict[str, Any]:
    """Read the frozen contract; never try to repair a conflicted source file."""
    try:
        source = path.read_text(encoding="utf-8")
    except OSError as error:
        raise ProbeConfigurationError("OpenAPI source cannot be read") from error
    if any(marker in source for marker in ("<<<<<<<", "=======", ">>>>>>>")):
        raise ProbeConfigurationError("OpenAPI source contains unresolved conflict markers")
    try:
        spec = json.loads(source)
    except json.JSONDecodeError as error:
        raise ProbeConfigurationError("OpenAPI source is not valid JSON") from error
    if not isinstance(spec, dict) or not isinstance(spec.get("paths"), dict):
        raise ProbeConfigurationError("OpenAPI source has no paths object")
    return spec


def resolve_targets(spec: dict[str, Any]) -> dict[str, tuple[str, dict[str, Any]]]:
    """Resolve target operation IDs dynamically and reject non-public routes."""
    resolved: dict[str, tuple[str, dict[str, Any]]] = {}
    global_security = spec.get("security")
    for operation_id in TARGET_OPERATION_IDS:
        try:
            path, method, operation = find_operation(spec, operation_id)
        except (KeyError, TypeError) as error:
            raise ProbeConfigurationError(
                f"required operation is missing from OpenAPI: {operation_id}"
            ) from error
        if method != "GET":
            raise ProbeConfigurationError(
                f"target operation is not GET: {operation_id}"
            )
        effective_security = operation.get("security", global_security)
        if effective_security:
            raise ProbeConfigurationError(
                f"target operation is not anonymous: {operation_id}"
            )
        resolved[operation_id] = (path, operation)
    return resolved


def validate_base_url(base_url: str) -> str | None:
    """Return None only for the one permitted local gateway origin."""
    try:
        parsed = urlsplit(base_url)
        port = parsed.port
    except ValueError:
        return "gateway URL is malformed"
    if (
        parsed.scheme != "http"
        or parsed.hostname != "127.0.0.1"
        or port != 8000
        or parsed.username is not None
        or parsed.password is not None
        or parsed.path not in ("", "/")
        or parsed.query
        or parsed.fragment
    ):
        return "only http://127.0.0.1:8000 is permitted"
    return None


def validate_runtime_evidence(
    evidence: Any,
    *,
    base_url: str = DEFAULT_BASE_URL,
    now: datetime | None = None,
) -> tuple[bool, str | None, dict[str, Any]]:
    """Validate sanitized, freshly collected process/JAR/source/DB evidence.

    Evidence schema is documented in docs/testing/前端CI修复与公开接口增量验收-2026-12-12.md.
    It contains no credentials or business IDs.
    """
    empty_summary = {
        "listenerVerified": False,
        "jarHashVerified": False,
        "sourceMatchesCandidate": False,
        "databaseVersionVerified": False,
    }
    if not isinstance(evidence, dict):
        return False, "runtime evidence is missing or invalid", empty_summary

    gateway = evidence.get("gateway")
    candidate = evidence.get("candidate")
    database = evidence.get("database")
    if not all(isinstance(value, dict) for value in (gateway, candidate, database)):
        return False, "runtime evidence fields are incomplete", empty_summary

    listener_verified = gateway.get("listenerPidVerified") is True
    jar_hash = gateway.get("jarSha256")
    jar_verified = gateway.get("jarHashMatchesManifest") is True and isinstance(
        jar_hash, str
    ) and SHA256.fullmatch(jar_hash) is not None
    running_fingerprint = gateway.get("sourceFingerprint")
    candidate_fingerprint = candidate.get("sourceFingerprint")
    source_matches = (
        isinstance(running_fingerprint, str)
        and isinstance(candidate_fingerprint, str)
        and SHA256.fullmatch(running_fingerprint) is not None
        and SHA256.fullmatch(candidate_fingerprint) is not None
        and running_fingerprint.casefold() == candidate_fingerprint.casefold()
    )
    db_version = database.get("migrationVersion")
    database_verified = (
        database.get("readOnlyVerified") is True
        and isinstance(db_version, int)
        and not isinstance(db_version, bool)
        and db_version >= MIN_CATALOG_MIGRATION
    )
    summary = {
        "listenerVerified": listener_verified,
        "jarHashVerified": jar_verified,
        "sourceMatchesCandidate": source_matches,
        "databaseVersionVerified": database_verified,
        "databaseMigrationVersion": db_version if database_verified else None,
    }

    if gateway.get("baseUrl") != base_url or validate_base_url(base_url):
        return False, "runtime evidence does not identify the permitted local gateway", summary
    if not listener_verified:
        return False, "gateway listener PID has not been verified", summary
    if not jar_verified:
        return False, "running gateway JAR SHA-256 has not been verified", summary
    if not source_matches:
        return False, "running source fingerprint differs from the candidate build", summary
    if not database_verified:
        return False, f"read-only verification of migration {MIN_CATALOG_MIGRATION} or later is required", summary

    observed_at = evidence.get("verifiedAtUtc")
    if not isinstance(observed_at, str):
        return False, "runtime evidence timestamp is missing", summary
    try:
        timestamp = datetime.fromisoformat(observed_at.replace("Z", "+00:00"))
    except ValueError:
        return False, "runtime evidence timestamp is invalid", summary
    if timestamp.tzinfo is None or timestamp.utcoffset() != timedelta(0):
        return False, "runtime evidence timestamp must be UTC", summary
    now = now or datetime.now(timezone.utc)
    age = now - timestamp.astimezone(timezone.utc)
    if age < timedelta(minutes=-5) or age > MAX_EVIDENCE_AGE:
        return False, "runtime evidence is outside the 30-minute freshness window", summary
    return True, None, summary


class _NoRedirectHandler(HTTPRedirectHandler):
    """Keep urllib from following a public GET to a non-local origin."""

    def redirect_request(self, request, file_pointer, code, message, headers, new_url):
        return None


def exchange_local(url: str, timeout: int = 15) -> tuple[int | None, Any, str | None]:
    """Issue an anonymous GET without cookies, auth headers, writes or redirects."""
    if validate_base_url(DEFAULT_BASE_URL) is not None:
        return None, None, "configured gateway is not permitted"
    if not url.startswith(DEFAULT_BASE_URL + "/"):
        return None, None, "request URL escaped the permitted gateway origin"
    request = Request(
        url,
        headers={"Accept": "application/json", "User-Agent": "MorrowPublicCatalogProbe/1.0"},
        method="GET",
    )
    # Loopback evidence must come directly from the verified local gateway.
    opener = build_opener(ProxyHandler({}), _NoRedirectHandler())
    try:
        response = opener.open(request, timeout=timeout)
        status = response.status
        payload = response.read(MAX_RESPONSE_BYTES + 1)
    except HTTPError as error:
        status = error.code
        payload = error.read(MAX_RESPONSE_BYTES + 1)
    except (URLError, TimeoutError, OSError) as error:
        return None, None, type(error).__name__
    if len(payload) > MAX_RESPONSE_BYTES:
        return status, None, "response exceeded 4 MiB probe limit"
    try:
        return status, json.loads(payload.decode("utf-8")), None
    except (UnicodeDecodeError, json.JSONDecodeError):
        return status, None, "response was not UTF-8 JSON"


def local_gateway_listener_available(timeout: float = 1.0) -> bool:
    """Confirm the evidence-backed local gateway currently accepts TCP."""
    try:
        with socket.create_connection(("127.0.0.1", 8000), timeout=timeout):
            return True
    except OSError:
        return False


def _build_url(
    base_url: str,
    operation_path: str,
    path_values: dict[str, str] | None = None,
    query: dict[str, str | int] | None = None,
) -> str:
    path = operation_path
    for key, value in (path_values or {}).items():
        path = path.replace("{" + key + "}", quote(str(value), safe=""))
    if "{" in path or "}" in path:
        raise ProbeConfigurationError("required path parameter is unavailable")
    parsed = urlsplit(base_url)
    full_path = "/" + path.lstrip("/")
    return urlunsplit((parsed.scheme, parsed.netloc, full_path, urlencode(query or {}), ""))


def _schema_issues(spec: dict[str, Any], operation: dict[str, Any], status: int, payload: Any) -> list[str]:
    try:
        return validate_response(spec, operation, status, payload)
    except Exception as error:  # contract resolver errors must fail closed
        return [f"response-schema-validator-error:{type(error).__name__}"]


def _business_data(payload: Any) -> Any:
    if not isinstance(payload, dict):
        return None
    return payload.get("data")


def _is_nonnegative_integer(value: Any) -> bool:
    return type(value) is int and value >= 0


def _decimal_id(value: Any, *, allow_zero: bool = False) -> bool:
    if not isinstance(value, str) or DECIMAL_ID.fullmatch(value) is None:
        return False
    if not allow_zero and value == "0":
        return False
    return int(value) <= 9223372036854775807


def _valid_positive_input_id(value: Any) -> bool:
    return (
        isinstance(value, str)
        and POSITIVE_ID.fullmatch(value) is not None
        and int(value) <= 9223372036854775807
    )


def _date_is_utc(value: Any) -> bool:
    if value is None:
        return True
    if not isinstance(value, str):
        return False
    try:
        parsed = datetime.fromisoformat(value.replace("Z", "+00:00"))
    except ValueError:
        return False
    return parsed.tzinfo is not None and parsed.utcoffset() == timedelta(0)


def validate_business_shape(
    operation_id: str,
    payload: Any,
    *,
    query: dict[str, str | int] | None = None,
    expected_id: str | None = None,
    related_shop_id: str | None = None,
) -> list[str]:
    """Check business invariants that JSON Schema alone cannot establish."""
    data = _business_data(payload)
    issues: list[str] = []
    query = query or {}

    def id_field(value: Any, field: str, *, allow_zero: bool = False) -> None:
        if value is not None and not _decimal_id(value, allow_zero=allow_zero):
            issues.append(f"{field}:expected-decimal-string-id")

    def fee_field(value: Any, field: str) -> None:
        if value is not None and not _is_nonnegative_integer(value):
            issues.append(f"{field}:expected-integer-cny-fen")

    def check_pagination(page: Any) -> None:
        if not isinstance(page, dict):
            issues.append("data:expected-page-object")
            return
        items = page.get("list")
        if not isinstance(items, list):
            issues.append("data.list:expected-array")
            return
        page_num = query.get("pageNum", 1)
        page_size = query.get("pageSize", 20)
        for field in ("total", "pages", "pageNum", "pageSize"):
            if not _is_nonnegative_integer(page.get(field)):
                issues.append(f"data.{field}:expected-nonnegative-integer")
        if page.get("pageNum") != page_num or page.get("pageSize") != page_size:
            issues.append("data:pagination-does-not-match-request")
        if len(items) > page_size:
            issues.append("data.list:exceeds-requested-page-size")
        total = page.get("total")
        if isinstance(total, int) and total < len(items):
            issues.append("data.total:is-less-than-returned-row-count")
        if not items:
            return
        if operation_id == "CAT-007":
            for index, item in enumerate(items):
                if isinstance(item, dict):
                    id_field(item.get("shopId"), f"data.list[{index}].shopId")
        elif operation_id == "CAT-009":
            for index, item in enumerate(items):
                if isinstance(item, dict):
                    id_field(item.get("brandId"), f"data.list[{index}].brandId")
        elif operation_id in {"PROMO-001", "OPS-COUPON-01"}:
            for index, item in enumerate(items):
                if not isinstance(item, dict):
                    continue
                for field in ("thresholdFee", "discountFee"):
                    fee_field(item.get(field), f"data.list[{index}].{field}")
                if item.get("scope") == "SHOP" and related_shop_id:
                    id_field(item.get("shopId"), f"data.list[{index}].shopId")
                    if item.get("shopId") != related_shop_id:
                        issues.append(f"data.list[{index}].shopId:shop-scope-mismatch")
                eligible_ids = item.get("eligibleSpuIds")
                if (
                    operation_id == "OPS-COUPON-01"
                    and isinstance(eligible_ids, list)
                    and eligible_ids
                    and expected_id not in eligible_ids
                ):
                    issues.append(f"data.list[{index}].eligibleSpuIds:product-not-eligible")
        elif operation_id == "PROMO-004":
            for index, item in enumerate(items):
                if isinstance(item, dict):
                    id_field(item.get("activityId"), f"data.list[{index}].activityId")
        elif operation_id == "PROMO-006":
            for index, item in enumerate(items):
                if isinstance(item, dict):
                    for field in ("exchangeProductId", "spuId", "skuId", "shopId"):
                        id_field(item.get(field), f"data.list[{index}].{field}")
                    if not _is_nonnegative_integer(item.get("pointsRequired")):
                        issues.append(f"data.list[{index}].pointsRequired:expected-integer")
                    if not _is_nonnegative_integer(item.get("availableStock")):
                        issues.append(f"data.list[{index}].availableStock:expected-integer-stock")

    if operation_id == "CAT-003":
        if not isinstance(data, list):
            issues.append("data:expected-array")
        else:
            for index, item in enumerate(data):
                if isinstance(item, dict):
                    id_field(item.get("hotSearchId"), f"data[{index}].hotSearchId")
                    if not isinstance(item.get("content"), str) or not item["content"].strip():
                        issues.append(f"data[{index}].content:expected-nonempty-string")
    elif operation_id == "CAT-004":
        if not isinstance(data, list):
            issues.append("data:expected-banner-array")
        else:
            for index, item in enumerate(data):
                if not isinstance(item, dict):
                    continue
                id_field(item.get("imgId"), f"data[{index}].imgId")
                id_field(item.get("targetId"), f"data[{index}].targetId")
                id_field(item.get("shopId"), f"data[{index}].shopId", allow_zero=True)
                if "client" in query and item.get("client") not in (None, query["client"]):
                    issues.append(f"data[{index}].client:projection-mismatch")
                if "position" in query and item.get("position") not in (None, query["position"]):
                    issues.append(f"data[{index}].position:projection-mismatch")
    elif operation_id == "CAT-005":
        if not isinstance(data, dict):
            issues.append("data:expected-product-detail")
        else:
            id_field(data.get("spuId"), "data.spuId")
            id_field(data.get("shopId"), "data.shopId")
            if expected_id and data.get("spuId") != expected_id:
                issues.append("data.spuId:does-not-match-request")
            for field in ("priceFee", "marketPriceFee"):
                fee_field(data.get(field), f"data.{field}")
            stock = data.get("totalStock")
            if stock is not None and not _is_nonnegative_integer(stock):
                issues.append("data.totalStock:expected-integer-stock")
            skus = data.get("skus")
            if isinstance(skus, list):
                for index, sku in enumerate(skus):
                    if not isinstance(sku, dict):
                        continue
                    id_field(sku.get("skuId"), f"data.skus[{index}].skuId")
                    for field in ("priceFee", "marketPriceFee"):
                        fee_field(sku.get(field), f"data.skus[{index}].{field}")
                    for field in ("stock", "reservedStock", "actualStock"):
                        value = sku.get(field)
                        if value is not None and not _is_nonnegative_integer(value):
                            issues.append(f"data.skus[{index}].{field}:expected-integer-stock")
    elif operation_id == "CAT-006":
        if not isinstance(data, dict):
            issues.append("data:expected-shop-public")
        else:
            id_field(data.get("shopId"), "data.shopId")
            if expected_id and data.get("shopId") != expected_id:
                issues.append("data.shopId:does-not-match-request")
            if related_shop_id and data.get("shopId") != related_shop_id:
                issues.append("data.shopId:product-shop-mismatch")
    elif operation_id in {"CAT-007", "CAT-009", "PROMO-001", "PROMO-004", "PROMO-006", "OPS-COUPON-01"}:
        check_pagination(data)
    elif operation_id == "PROMO-005":
        if not isinstance(data, dict):
            issues.append("data:expected-activity-detail")
        else:
            id_field(data.get("activityId"), "data.activityId")
            if expected_id and data.get("activityId") != expected_id:
                issues.append("data.activityId:does-not-match-request")
    elif operation_id == "COMMON-002":
        if not isinstance(data, dict):
            issues.append("data:expected-legal-document")
        elif expected_id is not None and data.get("type") != expected_id:
            issues.append("data.type:does-not-match-request")

    # Every known UTC timestamp and CNY fee remains a real value, not a local
    # time or decimal yuan approximation. Nullable values are left unknown.
    def visit(value: Any, path: str = "data") -> None:
        if isinstance(value, dict):
            for key, nested in value.items():
                field_path = f"{path}.{key}"
                if key.lower().endswith("fee"):
                    fee_field(nested, field_path)
                if (key.endswith("At") or key.lower() in {"servertime", "updatedtime"}) and nested is not None:
                    if not _date_is_utc(nested):
                        issues.append(f"{field_path}:expected-utc-time")
                visit(nested, field_path)
        elif isinstance(value, list):
            for index, nested in enumerate(value):
                visit(nested, f"{path}[{index}]")

    if data is not None:
        visit(data)
    return issues


def _error_payload_code(payload: Any) -> str | None:
    if isinstance(payload, dict) and isinstance(payload.get("code"), str):
        return payload["code"]
    return None


def execute_case(
    *,
    spec: dict[str, Any],
    operation_id: str,
    case_id: str,
    base_url: str,
    path_values: dict[str, str] | None = None,
    query: dict[str, str | int] | None = None,
    expected_status: int = 200,
    expected_code: str | None = "00000",
    expected_id: str | None = None,
    related_shop_id: str | None = None,
    transport: Callable[[str], tuple[int | None, Any, str | None]] = exchange_local,
) -> dict[str, Any]:
    path, method, operation = find_operation(spec, operation_id)
    if method != "GET":
        raise ProbeConfigurationError(f"refusing non-GET operation: {operation_id}")
    result: dict[str, Any] = {
        "caseId": case_id,
        "operationId": operation_id,
        "method": method,
        "path": path,
        "status": "FAILED",
    }
    try:
        url = _build_url(base_url, path, path_values, query)
    except ProbeConfigurationError as error:
        return {**result, "status": "BLOCKED", "reason": str(error)}
    http_status, payload, transport_error = transport(url)
    if transport_error:
        return {**result, "status": "FAILED", "reason": transport_error}
    result["httpStatus"] = http_status
    if payload is None:
        return {**result, "status": "FAILED", "reason": "response was not valid JSON"}

    issues = _schema_issues(spec, operation, int(http_status or 0), payload)
    if http_status != expected_status:
        issues.insert(0, f"expected HTTP {expected_status}, received {http_status}")
    code = _error_payload_code(payload)
    if expected_code is not None and code != expected_code:
        issues.append(f"expected business code {expected_code}")
    if expected_status == 200 and not issues:
        issues.extend(
            validate_business_shape(
                operation_id,
                payload,
                query=query,
                expected_id=expected_id,
                related_shop_id=related_shop_id,
            )
        )
    if issues:
        return {
            **result,
            "status": "FAILED",
            "businessCode": code,
            "schemaOrBusinessIssues": issues[:20],
        }
    result["status"] = "PASS" if expected_status == 200 else "REJECTED"
    result["businessCode"] = code
    if expected_status == 200:
        data = _business_data(payload)
        is_empty = isinstance(data, list) and not data
        is_empty = is_empty or (isinstance(data, dict) and data.get("list") == [])
        result["sampleState"] = "EMPTY_VALID" if is_empty else "NONEMPTY_SAMPLE"
    return result


def blocked_case(
    operation_id: str,
    path: str,
    case_id: str,
    reason: str,
) -> dict[str, Any]:
    return {
        "caseId": case_id,
        "operationId": operation_id,
        "method": "GET",
        "path": path,
        "status": "BLOCKED",
        "reason": reason,
    }


def summarize_cases(cases: list[dict[str, Any]]) -> dict[str, Any]:
    """Count unique method/template pairs; success and reject can both occur."""
    endpoints: dict[tuple[str, str], dict[str, Any]] = {}
    for case in cases:
        path = case.get("path")
        if not path:
            path = f"<unresolved:{case.get('operationId', 'unknown')}>"
        key = (case.get("method", "GET"), path)
        endpoint = endpoints.setdefault(
            key,
            {
                "method": key[0],
                "path": key[1],
                "caseCount": 0,
                "successObserved": False,
                "rejectionObserved": False,
                "failed": False,
                "blocked": False,
                "notTested": False,
            },
        )
        endpoint["caseCount"] += 1
        status = case.get("status")
        if status == "PASS":
            endpoint["successObserved"] = True
        elif status == "REJECTED":
            endpoint["rejectionObserved"] = True
        elif status == "FAILED":
            endpoint["failed"] = True
        elif status == "BLOCKED":
            endpoint["blocked"] = True
        elif status == "NOT_RUN":
            endpoint["notTested"] = True
    status_counts = {
        status: sum(case.get("status") == status for case in cases)
        for status in ("PASS", "REJECTED", "FAILED", "NOT_RUN", "BLOCKED")
    }
    endpoint_counts = {
        "distinctMethodPathCount": (
            None if any("<unresolved:" in path for _, path in endpoints) else len(endpoints)
        ),
        "unresolvedOperationCount": sum(
            "<unresolved:" in path for _, path in endpoints
        ),
        "success": sum(item["successObserved"] for item in endpoints.values()),
        "rejected": sum(item["rejectionObserved"] for item in endpoints.values()),
        "failed": sum(item["failed"] for item in endpoints.values()),
        "untested": sum(
            item["notTested"]
            and not item["successObserved"]
            and not item["rejectionObserved"]
            and not item["failed"]
            and not item["blocked"]
            for item in endpoints.values()
        ),
        "blocked": sum(item["blocked"] for item in endpoints.values()),
    }
    return {
        "caseCounts": status_counts,
        "endpointCounts": endpoint_counts,
        "endpoints": list(endpoints.values()),
    }


def _safe_error_status(operation: dict[str, Any], status: int) -> str:
    response = operation.get("responses", {}).get(str(status), {})
    content = response.get("content", {}).get("application/json", {})
    examples = content.get("examples", {})
    example = content.get("example")
    if isinstance(example, dict) and isinstance(example.get("code"), str):
        return example["code"]
    if isinstance(examples, dict):
        for entry in examples.values():
            value = entry.get("value") if isinstance(entry, dict) else None
            if isinstance(value, dict) and isinstance(value.get("code"), str):
                return value["code"]
    return "VALIDATION_FAILED" if status == 422 else "NOT_FOUND"


def _add_call(
    cases: list[dict[str, Any]],
    spec: dict[str, Any],
    operation_id: str,
    case_id: str,
    base_url: str,
    *,
    path_values: dict[str, str] | None = None,
    query: dict[str, str | int] | None = None,
    expected_status: int = 200,
    expected_code: str | None = "00000",
    expected_id: str | None = None,
    related_shop_id: str | None = None,
    transport: Callable[[str], tuple[int | None, Any, str | None]],
) -> dict[str, Any]:
    case = execute_case(
        spec=spec,
        operation_id=operation_id,
        case_id=case_id,
        base_url=base_url,
        path_values=path_values,
        query=query,
        expected_status=expected_status,
        expected_code=expected_code,
        expected_id=expected_id,
        related_shop_id=related_shop_id,
        transport=transport,
    )
    cases.append(case)
    return case


class _CachingTransport:
    def __init__(self, transport: Callable[[str], tuple[int | None, Any, str | None]]):
        self.transport = transport
        self.cache: dict[str, tuple[int | None, Any, str | None]] = {}

    def __call__(self, url: str):
        if url not in self.cache:
            self.cache[url] = self.transport(url)
        return self.cache[url]

    def payload_for(self, url: str):
        result = self.cache.get(url)
        return result[1] if result and result[2] is None else None


def _sample_payload(
    transport: _CachingTransport,
    base_url: str,
    path: str,
    *,
    query: dict[str, str | int] | None = None,
) -> Any:
    return transport.payload_for(_build_url(base_url, path, query=query))


def build_probe_cases(
    spec: dict[str, Any],
    *,
    base_url: str = DEFAULT_BASE_URL,
    spu_id: str | None = None,
    missing_activity_id: str | None = None,
    transport: Callable[[str], tuple[int | None, Any, str | None]] = exchange_local,
) -> list[dict[str, Any]]:
    """Execute success and contract-declared negative cases, with no writes."""
    targets = resolve_targets(spec)
    cached_transport = _CachingTransport(transport)
    cases: list[dict[str, Any]] = []

    def call(op_id: str, case_id: str, **kwargs):
        return _add_call(
            cases,
            spec,
            op_id,
            case_id,
            base_url,
            transport=cached_transport,
            **kwargs,
        )

    def block(op_id: str, case_id: str, reason: str):
        cases.append(blocked_case(op_id, targets[op_id][0], case_id, reason))

    # Open shop discovery first so subsequent detail checks use a real listed
    # shop. A supplied product ID is never assumed to belong to that shop.
    shop_page = call(
        "CAT-007", "shops-page", query={"pageNum": 1, "pageSize": 20}
    )
    shop_page_payload = _sample_payload(
        cached_transport, base_url, targets["CAT-007"][0], query={"pageNum": 1, "pageSize": 20}
    )
    shop_rows = (
        _business_data(shop_page_payload).get("list", [])
        if shop_page.get("status") == "PASS"
        and isinstance(_business_data(shop_page_payload), dict)
        else []
    )
    listed_shop_ids = [
        item.get("shopId")
        for item in shop_rows
        if isinstance(item, dict) and _decimal_id(item.get("shopId"))
    ]

    call("CAT-003", "hot-searches", query={"shopId": "0"})
    for client in ("WEB", "MINI"):
        for position in ("HERO", "SIDE_A", "SIDE_B", "FLOOR"):
            call(
                "CAT-004",
                f"banners-{client.lower()}-{position.lower()}",
                query={"shopId": "0", "client": client, "position": position},
            )

    product_data = None
    if _valid_positive_input_id(spu_id):
        product_case = call(
            "CAT-005", "product-detail", query={"spuId": spu_id}, expected_id=spu_id
        )
        product_payload = _sample_payload(
            cached_transport, base_url, targets["CAT-005"][0], query={"spuId": spu_id}
        )
        if product_case.get("status") == "PASS":
            candidate = _business_data(product_payload)
            if isinstance(candidate, dict):
                product_data = candidate
    else:
        block("CAT-005", "product-detail", "missing valid public sample SPU ID")

    product_shop_id = (
        product_data.get("shopId")
        if isinstance(product_data, dict) and _decimal_id(product_data.get("shopId"))
        else None
    )
    selected_shop_id = product_shop_id or (listed_shop_ids[0] if listed_shop_ids else None)
    if selected_shop_id:
        call(
            "CAT-006",
            "shop-head-info",
            query={"shopId": selected_shop_id},
            expected_id=selected_shop_id,
            related_shop_id=product_shop_id,
        )
    else:
        block("CAT-006", "shop-head-info", "shop page has no usable shop ID")

    call("CAT-009", "brand-page", query={"pageNum": 1, "pageSize": 20})
    call("PROMO-001", "coupon-page", query={"pageNum": 1, "pageSize": 20})
    activity_page = call(
        "PROMO-004", "activity-page", query={"pageNum": 1, "pageSize": 20}
    )
    activity_payload = _sample_payload(
        cached_transport, base_url, targets["PROMO-004"][0], query={"pageNum": 1, "pageSize": 20}
    )
    activity_rows = (
        _business_data(activity_payload).get("list", [])
        if activity_page.get("status") == "PASS"
        and isinstance(_business_data(activity_payload), dict)
        else []
    )
    activity_ids = [
        item.get("activityId")
        for item in activity_rows
        if isinstance(item, dict) and _decimal_id(item.get("activityId"))
    ]
    if activity_ids:
        call(
            "PROMO-005",
            "activity-detail-from-live-list",
            path_values={"activityId": activity_ids[0]},
            expected_id=activity_ids[0],
        )
    else:
        block("PROMO-005", "activity-detail-from-live-list", "activity list has no valid detail sample")

    call("PROMO-006", "points-exchange-page", query={"pageNum": 1, "pageSize": 20})
    if _valid_positive_input_id(spu_id):
        call(
            "OPS-COUPON-01",
            "product-available-coupons",
            query={"pageNum": 1, "pageSize": 20, "spuId": spu_id},
            expected_id=spu_id,
            related_shop_id=product_shop_id,
        )
    else:
        block("OPS-COUPON-01", "product-available-coupons", "missing valid public sample SPU ID")

    for agreement_type in ("TERMS", "PRIVACY", "SHOP_RULES"):
        call(
            "COMMON-002",
            f"agreement-{agreement_type.lower()}",
            path_values={"type": agreement_type},
            expected_id=agreement_type,
        )

    # Invalid inputs are GET-only and must match a declared 422 contract.
    invalid_cases = (
        ("CAT-003", "hot-search-invalid-shop-id", {}, {"shopId": "bad-id"}, None),
        ("CAT-004", "banner-invalid-client", {}, {"shopId": "0", "client": "DESKTOP"}, None),
        ("CAT-005", "product-invalid-spu-id", {}, {"spuId": "0"}, None),
        ("CAT-006", "shop-invalid-id", {}, {"shopId": "bad-id"}, None),
        ("CAT-007", "shops-invalid-page", {}, {"pageNum": 0, "pageSize": 20}, None),
        ("CAT-009", "brands-invalid-page", {}, {"pageNum": 1, "pageSize": 0}, None),
        ("PROMO-001", "coupons-invalid-page", {}, {"pageNum": 0, "pageSize": 20}, None),
        ("PROMO-004", "activities-invalid-page", {}, {"pageNum": 0, "pageSize": 20}, None),
        ("PROMO-005", "activity-invalid-id", {"activityId": "0"}, {}, None),
        ("PROMO-006", "exchange-invalid-page", {}, {"pageNum": 1, "pageSize": 0}, None),
        ("OPS-COUPON-01", "available-coupons-invalid-spu", {}, {"pageNum": 1, "pageSize": 20, "spuId": "0"}, None),
        ("COMMON-002", "agreement-invalid-type", {"type": "INVALID"}, {}, None),
    )
    for op_id, case_id, path_values, query, _ in invalid_cases:
        operation = targets[op_id][1]
        declared = operation.get("responses", {})
        if "422" not in declared:
            cases.append(
                blocked_case(op_id, targets[op_id][0], case_id, "OpenAPI does not declare HTTP 422")
            )
            continue
        code = _safe_error_status(operation, 422)
        call(
            op_id,
            case_id,
            path_values=path_values,
            query=query,
            expected_status=422,
            expected_code=code,
        )

    if missing_activity_id:
        if not _valid_positive_input_id(missing_activity_id):
            block("PROMO-005", "activity-missing-resource", "missing activity sample ID must be a positive decimal string")
        elif missing_activity_id in activity_ids:
            block("PROMO-005", "activity-missing-resource", "configured missing activity ID appears in the live activity list")
        else:
            operation = targets["PROMO-005"][1]
            if "404" not in operation.get("responses", {}):
                block("PROMO-005", "activity-missing-resource", "OpenAPI does not declare HTTP 404")
            else:
                call(
                    "PROMO-005",
                    "activity-missing-resource",
                    path_values={"activityId": missing_activity_id},
                    expected_status=404,
                    expected_code=_safe_error_status(operation, 404),
                )
    else:
        block("PROMO-005", "activity-missing-resource", "no operator-supplied absent activity ID")

    return cases


def _blocked_target_cases(reason: str, spec: dict[str, Any] | None) -> list[dict[str, Any]]:
    cases = []
    if spec is not None:
        try:
            targets = resolve_targets(spec)
        except ProbeConfigurationError:
            targets = {}
        for operation_id in TARGET_OPERATION_IDS:
            path = targets.get(operation_id, (None, None))[0]
            cases.append(blocked_case(operation_id, path, "preflight", reason))
    else:
        for operation_id in TARGET_OPERATION_IDS:
            cases.append(
                {
                    "caseId": "preflight",
                    "operationId": operation_id,
                    "method": "GET",
                    "path": None,
                    "status": "BLOCKED",
                    "reason": reason,
                }
            )
    return cases


def make_report(
    cases: list[dict[str, Any]],
    *,
    overall: str,
    preflight: dict[str, Any],
) -> dict[str, Any]:
    summary = summarize_cases(cases)
    observed_paths = sum(
        1
        for endpoint in summary["endpoints"]
        if any(case.get("path") == endpoint["path"] and case.get("httpStatus") is not None for case in cases)
    )
    return {
        "generatedAtUtc": datetime.now(timezone.utc).isoformat(timespec="seconds").replace("+00:00", "Z"),
        "result": overall,
        "preflight": preflight,
        "httpObservedDistinctMethodPathCount": observed_paths,
        "summary": summary,
        "cases": cases,
        "note": "匿名只读GET；不记录样本ID、Token、签名URL或响应原文。空集合可通过但标为EMPTY_VALID。结果按方法与OpenAPI路径模板去重；同一路径有多种场景，成功/拒绝/失败/未测/阻塞计数允许重叠。",
    }


def _read_runtime_evidence(path: Path) -> tuple[dict[str, Any] | None, str | None]:
    try:
        return json.loads(path.read_text(encoding="utf-8")), None
    except FileNotFoundError:
        return None, "runtime evidence file is missing"
    except (OSError, json.JSONDecodeError):
        return None, "runtime evidence file is invalid"


def probe(
    *,
    openapi_path: Path = DEFAULT_OPENAPI,
    evidence_path: Path = DEFAULT_RUNTIME_EVIDENCE,
    base_url: str = DEFAULT_BASE_URL,
    spu_id: str | None = None,
    missing_activity_id: str | None = None,
    transport: Callable[[str], tuple[int | None, Any, str | None]] = exchange_local,
    listener_checker: Callable[[], bool] = local_gateway_listener_available,
) -> dict[str, Any]:
    spec: dict[str, Any] | None = None
    try:
        spec = load_openapi(openapi_path)
    except ProbeConfigurationError as error:
        reason = str(error)
        cases = _blocked_target_cases(reason, None)
        return make_report(
            cases,
            overall="BLOCKED",
            preflight={"status": "BLOCKED", "reason": reason, "gatewayAllowed": False},
        )

    base_error = validate_base_url(base_url)
    if base_error:
        cases = _blocked_target_cases(base_error, spec)
        return make_report(
            cases,
            overall="BLOCKED",
            preflight={"status": "BLOCKED", "reason": base_error, "gatewayAllowed": False},
        )

    evidence, evidence_error = _read_runtime_evidence(evidence_path)
    if evidence_error:
        cases = _blocked_target_cases(evidence_error, spec)
        return make_report(
            cases,
            overall="BLOCKED",
            preflight={"status": "BLOCKED", "reason": evidence_error, "gatewayAllowed": True},
        )
    allowed, evidence_reason, evidence_summary = validate_runtime_evidence(
        evidence, base_url=base_url
    )
    if not allowed:
        cases = _blocked_target_cases(evidence_reason or "runtime evidence is not valid", spec)
        return make_report(
            cases,
            overall="BLOCKED",
            preflight={
                "status": "BLOCKED",
                "reason": evidence_reason,
                "gatewayAllowed": True,
                **evidence_summary,
            },
        )

    if not listener_checker():
        reason = "verified gateway process is not listening on 127.0.0.1:8000"
        cases = _blocked_target_cases(reason, spec)
        return make_report(
            cases,
            overall="BLOCKED",
            preflight={
                "status": "BLOCKED",
                "reason": reason,
                "gatewayAllowed": True,
                "listenerReachable": False,
                **evidence_summary,
            },
        )

    try:
        cases = build_probe_cases(
            spec,
            base_url=base_url,
            spu_id=spu_id,
            missing_activity_id=missing_activity_id,
            transport=transport,
        )
    except ProbeConfigurationError as error:
        cases = _blocked_target_cases(str(error), spec)
        return make_report(
            cases,
            overall="BLOCKED",
            preflight={
                "status": "BLOCKED",
                "reason": str(error),
                "gatewayAllowed": True,
                **evidence_summary,
            },
        )
    statuses = {case["status"] for case in cases}
    overall = "FAILED" if "FAILED" in statuses else "PARTIAL" if statuses & {"BLOCKED", "NOT_RUN"} else "PASS"
    return make_report(
        cases,
        overall=overall,
        preflight={
            "status": "PASS",
            "gatewayAllowed": True,
            "listenerReachable": True,
            **evidence_summary,
        },
    )


def write_report(report: dict[str, Any], output_path: Path = DEFAULT_REPORT) -> None:
    resolved = output_path.resolve()
    if resolved != RUNTIME_REPORT_ROOT and RUNTIME_REPORT_ROOT not in resolved.parents:
        raise ProbeConfigurationError("report output must stay under ignored infra/local/.runtime")
    resolved.parent.mkdir(parents=True, exist_ok=True)
    resolved.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", default=DEFAULT_BASE_URL)
    parser.add_argument("--openapi", type=Path, default=DEFAULT_OPENAPI)
    parser.add_argument("--runtime-evidence", type=Path, default=DEFAULT_RUNTIME_EVIDENCE)
    parser.add_argument("--report", type=Path, default=DEFAULT_REPORT)
    parser.add_argument("--spu-id", default=None)
    parser.add_argument("--missing-activity-id", default=None)
    args = parser.parse_args(argv)

    report = probe(
        openapi_path=args.openapi,
        evidence_path=args.runtime_evidence,
        base_url=args.base_url,
        spu_id=args.spu_id,
        missing_activity_id=args.missing_activity_id,
    )
    try:
        write_report(report, args.report)
    except ProbeConfigurationError as error:
        print(json.dumps({"result": "BLOCKED", "reason": str(error)}, ensure_ascii=False))
        return 2
    print(json.dumps(report, ensure_ascii=False, indent=2))
    return 1 if report["result"] == "FAILED" else 2 if report["result"] == "BLOCKED" else 0


if __name__ == "__main__":
    raise SystemExit(main())
