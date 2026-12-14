#!/usr/bin/env python3
"""Read-only audit for legacy DATETIME values and their UTC evidence.

Plan mode reports host/JDBC/source configuration only. Live mode performs
aggregate SELECTs through the already-running, explicitly named morrow-local
MySQL container. It never returns row identifiers or raw business records.
"""
from __future__ import annotations

import argparse
import datetime as dt
import hashlib
import importlib.util
import json
import os
import re
import subprocess
from pathlib import Path
from typing import Any

SCRIPT_DIR = Path(__file__).resolve().parent
PREFLIGHT_PATH = SCRIPT_DIR / "audit-upgrade-preflight.py"
spec = importlib.util.spec_from_file_location("morrow_upgrade_preflight", PREFLIGHT_PATH)
if spec is None or spec.loader is None:
    raise RuntimeError("Cannot load the shared read-only database identity guard.")
preflight = importlib.util.module_from_spec(spec)
spec.loader.exec_module(preflight)

UTC = dt.timezone.utc
TIME_CONSISTENT = "TIME_CONSISTENT"
PLUS_8 = "SUSPECTED_PLUS_8_HOURS"
MINUS_8 = "SUSPECTED_MINUS_8_HOURS"
ASYNC = "NORMAL_ASYNC_DELAY"
CONFLICT = "MULTI_SOURCE_CONFLICT"
UNKNOWN = "UNKNOWN"
CLASSIFICATIONS = (TIME_CONSISTENT, PLUS_8, MINUS_8, CONFLICT, UNKNOWN, ASYNC)


def classify_datetime_pair(stored_epoch_seconds: float | None,
                           trusted_epoch_seconds: float | None,
                           processing_epoch_seconds: float | None = None,
                           tolerance_seconds: int = 120) -> str:
    """Classify one DATETIME against a trusted event and optional process time.

    A later processing timestamp is considered asynchronous only when it is
    independently close to the stored value and occurs after the trusted event.
    Mere elapsed time between business events never implies a timezone shift.
    """
    if stored_epoch_seconds is None or trusted_epoch_seconds is None:
        return UNKNOWN
    delta = stored_epoch_seconds - trusted_epoch_seconds
    if abs(delta) <= tolerance_seconds:
        return TIME_CONSISTENT
    if processing_epoch_seconds is not None:
        processing_lag = processing_epoch_seconds - trusted_epoch_seconds
        processing_delta = stored_epoch_seconds - processing_epoch_seconds
        if processing_lag > tolerance_seconds and abs(processing_delta) <= tolerance_seconds:
            return ASYNC
    if abs(delta - 8 * 3600) <= tolerance_seconds:
        return PLUS_8
    if abs(delta + 8 * 3600) <= tolerance_seconds:
        return MINUS_8
    return UNKNOWN


def classify_multiple_sources(classifications: list[str]) -> str:
    """Resolve independent evidence for a single business identity."""
    observed = {item for item in classifications if item != UNKNOWN}
    if not observed:
        return UNKNOWN
    if len(observed) > 1:
        return CONFLICT
    return next(iter(observed))


def host_timezone() -> dict[str, Any]:
    result: dict[str, Any] = {"tzEnvironmentSet": bool(os.environ.get("TZ"))}
    if os.name == "nt":
        try:
            done = subprocess.run(["tzutil", "/g"], text=True, capture_output=True,
                                  check=False, timeout=5)
            result["hostTimeZone"] = done.stdout.strip() if done.returncode == 0 else "UNKNOWN"
        except (OSError, subprocess.SubprocessError):
            result["hostTimeZone"] = "UNKNOWN"
    else:
        result["hostTimeZone"] = str(dt.datetime.now().astimezone().tzinfo or "UNKNOWN")
    now = dt.datetime.now().astimezone()
    result["hostUtcOffsetSecondsNow"] = int((now.utcoffset() or dt.timedelta()).total_seconds())
    return result


def jdbc_timezone_inventory(root: Path) -> dict[str, Any]:
    files = sorted((root / "infra/local/nacos").rglob("*.yml"))
    jdbc_files: list[str] = []
    compliant: list[str] = []
    for path in files:
        text = path.read_text(encoding="utf-8", errors="replace")
        if "jdbc:mysql:" not in text.lower():
            continue
        relative = path.relative_to(root).as_posix()
        jdbc_files.append(relative)
        urls = [line for line in text.splitlines() if "jdbc:mysql:" in line.lower()]
        if urls and all("servertimezone=utc" in line.lower() and
                        "forceconnectiontimezonetosession=true" in line.lower() for line in urls):
            compliant.append(relative)
    return {"jdbcConfigFiles": len(jdbc_files), "utcConfiguredFiles": len(compliant),
            "filesMissingUtcSessionOptions": sorted(set(jdbc_files) - set(compliant)),
            "meaning": "static Nacos configuration only; does not prove a running JDBC session"}


def source_write_evidence(root: Path) -> dict[str, Any]:
    base_sql = root / "database/mall4cloud-all.sql"
    order_mapper = root / "backend/mall4cloud-order/src/main/resources/mapper/OrderMapper.xml"
    payment_sql = root / "database/migrations/BE-06-payment.sql"
    handler = root / "backend/mall4cloud-order/src/main/java/com/mall4j/cloud/order/mapper/UtcEventDateTypeHandler.java"
    base = base_sql.read_text(encoding="utf-8", errors="replace") if base_sql.exists() else ""
    mapper = order_mapper.read_text(encoding="utf-8", errors="replace") if order_mapper.exists() else ""
    payment = payment_sql.read_text(encoding="utf-8", errors="replace") if payment_sql.exists() else ""
    handler_text = handler.read_text(encoding="utf-8", errors="replace") if handler.exists() else ""
    return {
        "legacyBaseOrderDefaultCurrentTimestamp": bool(re.search(r"`create_time`\s+datetime[^,\n]*DEFAULT\s+CURRENT_TIMESTAMP", base, re.I)),
        "orderMapperUtcTimestampWrites": len(re.findall(r"UTC_TIMESTAMP\s*\(", mapper, re.I)),
        "paymentAttemptHasEpochAnchor": "paid_at_epoch_ms BIGINT" in payment,
        "explicitUtcTypeHandlerPresent": "ZoneOffset.UTC" in handler_text and "UTC_TIMESTAMP" in handler_text,
        "meaning": "source-code/migration provenance, not classification of existing rows",
    }


def static_report(root: Path) -> dict[str, Any]:
    return {
        "execution": "STATIC_PLAN_ONLY",
        "liveDatabaseEvidence": "NOT_RUN",
        "host": host_timezone(),
        "jdbc": jdbc_timezone_inventory(root),
        "writeSourceEvidence": source_write_evidence(root),
        "historicalClassification": {name: None for name in CLASSIFICATIONS},
        "note": "No historical database rows were read in plan mode; classifications remain UNKNOWN until read-only live audit.",
    }


def _safe_identifier(value: str) -> str:
    if not re.fullmatch(r"[A-Za-z0-9_]+", value):
        raise ValueError("Unsafe metadata identifier")
    return "`" + value + "`"


def _count_datetime_columns(container: str) -> list[dict[str, Any]]:
    rows = preflight._parse_tsv(preflight._docker_mysql(container, """
SELECT table_schema,table_name,column_name,data_type
FROM information_schema.columns
WHERE table_schema IN ('mall4cloud_order','mall4cloud_payment','mall4cloud_multishop','mall4cloud_user','mall4cloud_product')
  AND data_type IN ('datetime','timestamp')
  AND (LOWER(table_name) REGEXP 'order|pay|refund|aftersale|coupon|point|activity'
       OR LOWER(column_name) REGEXP 'pay|cancel|delivery|finally|refund|after|coupon|point|created|create|update|time|deadline')
ORDER BY table_schema,table_name,ordinal_position"""))
    inventory = []
    for schema, table, column, kind in rows:
        s, t, c = map(_safe_identifier, (schema, table, column))
        count_rows = preflight._parse_tsv(preflight._docker_mysql(container,
            f"SELECT COUNT(*) FROM {s}.{t} WHERE {c} IS NOT NULL"))
        inventory.append({"table": f"{schema}.{table}", "column": column,
                          "type": kind.upper(), "nonNullRows": int(count_rows[0][0])})
    return inventory


def _order_create_classifications(container: str) -> dict[str, Any]:
    query = """
WITH evidence AS (
 SELECT o.order_id,
   CASE
    WHEN q.quote_id IS NULL THEN 'UNKNOWN'
    WHEN (TIMESTAMPDIFF(SECOND,'1970-01-01 00:00:00',o.create_time)
       - TIMESTAMPDIFF(SECOND,'1970-01-01 00:00:00',q.create_time)) BETWEEN -300 AND 300 THEN 'TIME_CONSISTENT'
    WHEN (TIMESTAMPDIFF(SECOND,'1970-01-01 00:00:00',o.create_time)
       - TIMESTAMPDIFF(SECOND,'1970-01-01 00:00:00',q.create_time)) BETWEEN 28500 AND 29100 THEN 'SUSPECTED_PLUS_8_HOURS'
    WHEN (TIMESTAMPDIFF(SECOND,'1970-01-01 00:00:00',o.create_time)
       - TIMESTAMPDIFF(SECOND,'1970-01-01 00:00:00',q.create_time)) BETWEEN -29100 AND -28500 THEN 'SUSPECTED_MINUS_8_HOURS'
    ELSE 'UNKNOWN' END AS classification
 FROM mall4cloud_order.`order` o
 LEFT JOIN mall4cloud_order.order_settlement_snapshot s
   ON s.order_id=o.order_id AND s.user_id=o.user_id
 LEFT JOIN mall4cloud_order.checkout_quote q
   ON q.quote_id=s.quote_id AND q.user_id=o.user_id
 WHERE o.create_time IS NOT NULL
), per_order AS (
 SELECT order_id,COUNT(DISTINCT classification) class_count,MIN(classification) only_class
 FROM evidence GROUP BY order_id
)
SELECT CASE WHEN class_count>1 THEN 'MULTI_SOURCE_CONFLICT' ELSE only_class END AS classification,COUNT(*)
FROM per_order GROUP BY CASE WHEN class_count>1 THEN 'MULTI_SOURCE_CONFLICT' ELSE only_class END
"""
    rows = preflight._parse_tsv(preflight._docker_mysql(container, query))
    return _classification_counts(rows)


def _order_payment_classifications(container: str) -> dict[str, Any]:
    query = """
WITH evidence AS (
 SELECT o.order_id,
   CASE
    WHEN a.attempt_id IS NULL OR a.paid_at_epoch_ms IS NULL THEN 'UNKNOWN'
    WHEN ABS(TIMESTAMPDIFF(SECOND,'1970-01-01 00:00:00',o.pay_time)-FLOOR(a.paid_at_epoch_ms/1000))<=120 THEN 'TIME_CONSISTENT'
    WHEN a.update_time IS NOT NULL
      AND ABS(TIMESTAMPDIFF(SECOND,'1970-01-01 00:00:00',o.pay_time)-TIMESTAMPDIFF(SECOND,'1970-01-01 00:00:00',a.update_time))<=120
      AND TIMESTAMPDIFF(SECOND,'1970-01-01 00:00:00',a.update_time)-FLOOR(a.paid_at_epoch_ms/1000)>120 THEN 'NORMAL_ASYNC_DELAY'
    WHEN TIMESTAMPDIFF(SECOND,'1970-01-01 00:00:00',o.pay_time)-FLOOR(a.paid_at_epoch_ms/1000) BETWEEN 28680 AND 28920 THEN 'SUSPECTED_PLUS_8_HOURS'
    WHEN TIMESTAMPDIFF(SECOND,'1970-01-01 00:00:00',o.pay_time)-FLOOR(a.paid_at_epoch_ms/1000) BETWEEN -28920 AND -28680 THEN 'SUSPECTED_MINUS_8_HOURS'
    ELSE 'UNKNOWN' END AS classification
 FROM mall4cloud_order.`order` o
 LEFT JOIN mall4cloud_order.checkout_payment_group_order go
   ON go.order_id=o.order_id AND go.active=1
 LEFT JOIN mall4cloud_order.checkout_payment_group pg
   ON pg.payment_group_id=go.payment_group_id AND pg.user_id=o.user_id
 LEFT JOIN mall4cloud_payment.checkout_payment_attempt a
   ON a.attempt_id=pg.settlement_attempt_id AND a.user_id=pg.user_id AND a.status='SUCCEEDED'
 WHERE o.pay_time IS NOT NULL
), per_order AS (
 SELECT order_id,COUNT(DISTINCT classification) class_count,MIN(classification) only_class
 FROM evidence GROUP BY order_id
)
SELECT CASE WHEN class_count>1 THEN 'MULTI_SOURCE_CONFLICT' ELSE only_class END AS classification,COUNT(*)
FROM per_order GROUP BY CASE WHEN class_count>1 THEN 'MULTI_SOURCE_CONFLICT' ELSE only_class END
"""
    rows = preflight._parse_tsv(preflight._docker_mysql(container, query))
    return _classification_counts(rows)


def _classification_counts(rows: list[list[str]]) -> dict[str, Any]:
    counts = {name: 0 for name in CLASSIFICATIONS}
    for row in rows:
        if len(row) != 2:
            continue
        name, count = row[0], int(row[1])
        counts[name if name in counts else UNKNOWN] += count
    return {"counts": counts, "observedRows": sum(counts.values())}


def unanchored_time_statistics(inventory: list[dict[str, Any]]) -> dict[str, Any]:
    """Count relevant DATETIME values that lack an independent event anchor."""
    anchors = {
        "mall4cloud_order.order.create_time", "mall4cloud_order.checkout_quote.create_time",
        "mall4cloud_order.order.pay_time", "mall4cloud_payment.checkout_payment_attempt.update_time",
    }
    groups: dict[str, list[dict[str, Any]]] = {
        "orderCancelShipReceive": [], "paymentLifecycle": [], "refund": [],
        "aftersale": [], "coupon": [], "points": [], "other": [],
    }
    for field in inventory:
        key = field["table"] + "." + field["column"]
        if key in anchors:
            continue
        table = field["table"].lower()
        column = field["column"].lower()
        if table == "mall4cloud_order.order" and column in {"cancel_time", "delivery_time", "finally_time"}:
            bucket = "orderCancelShipReceive"
        elif "refund" in table:
            bucket = "refund"
        elif "aftersale" in table or "after_sale" in table:
            bucket = "aftersale"
        elif "coupon" in table:
            bucket = "coupon"
        elif "point" in table:
            bucket = "points"
        elif "checkout_payment" in table or "payment_group" in table or "attempt" in table:
            bucket = "paymentLifecycle"
        else:
            bucket = "other"
        groups[bucket].append(field)
    return {
        name: {"classification": UNKNOWN,
               "datetimeFieldCount": len(fields),
               "nonNullDateValues": sum(int(field["nonNullRows"]) for field in fields),
               "fields": [field["table"] + "." + field["column"] for field in fields]}
        for name, fields in groups.items()
    }


def live_report(root: Path, project: str) -> dict[str, Any]:
    container, compose_identity = preflight.verify_compose_mysql(root, project)
    identity_rows = preflight._parse_tsv(preflight._docker_mysql(container,
        "SELECT @@hostname,@@server_uuid,@@version,@@global.time_zone,@@session.time_zone,@@system_time_zone,TIMEDIFF(NOW(),UTC_TIMESTAMP())"))
    row = identity_rows[0]
    identity = {
        **compose_identity,
        "databaseSchemas": "mall4cloud_* validated by shared preflight identity guard",
        "serverFingerprint": hashlib.sha256(row[1].encode("utf-8")).hexdigest()[:16],
        "mysqlVersion": row[2], "globalTimeZone": row[3], "sessionTimeZone": row[4],
        "systemTimeZone": row[5], "nowMinusUtcSeconds": row[6],
    }
    datetime_columns = _count_datetime_columns(container)
    create_stats = _order_create_classifications(container)
    payment_stats = _order_payment_classifications(container)
    unknown_stats = unanchored_time_statistics(datetime_columns)
    # Event-time columns without an independent immutable event/epoch anchor
    # stay UNKNOWN. This prevents normal process/retry/refund latency from being
    # called a timezone offset.
    anchored = {item["table"] + "." + item["column"] for item in datetime_columns}
    unanchored_fields = [
        "mall4cloud_order.order.cancel_time", "mall4cloud_order.order.delivery_time",
        "mall4cloud_order.order.finally_time", "refund request/settlement DATETIME fields",
        "aftersale events", "coupon issuance/expiry", "points batches",
    ]
    known_anchors = ["mall4cloud_order.order.create_time ↔ checkout_quote.create_time via order_settlement_snapshot",
                     "mall4cloud_order.order.pay_time ↔ checkout_payment_attempt.paid_at_epoch_ms",
                     "pay_time ↔ successful attempt update_time to identify confirmed asynchronous settlement"]
    return {
        "execution": "LIVE_READ_ONLY",
        "liveDatabaseEvidence": "READ_ONLY_AGGREGATE_QUERY",
        "databaseIdentity": identity,
        "host": host_timezone(),
        "jdbc": jdbc_timezone_inventory(root),
        "writeSourceEvidence": source_write_evidence(root),
        "datetimeInventory": {"columns": datetime_columns, "columnCount": len(datetime_columns)},
        "anchoredClassification": {
            "orderCreateTime": create_stats,
            "orderPayTime": payment_stats,
            "normalAsyncDelayIsSeparate": True,
        },
        "unanchoredClassification": unknown_stats,
        "unanchoredFields": unanchored_fields,
        "anchorMethods": known_anchors,
        "note": "Aggregates only; rows without reliable same-business anchors remain UNKNOWN. No historical timestamps were changed.",
    }


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo-root", type=Path, default=Path(__file__).resolve().parents[3])
    parser.add_argument("--mode", choices=("plan", "live"), default="plan")
    parser.add_argument("--compose-project", default="morrow-local")
    args = parser.parse_args()
    root = args.repo_root.resolve()
    try:
        if args.mode == "plan":
            report = static_report(root)
        else:
            report = live_report(root, args.compose_project)
        print(json.dumps(report, ensure_ascii=False, indent=2))
        return 0
    except (OSError, ValueError, KeyError, TypeError, RuntimeError, subprocess.SubprocessError) as exc:
        safe = str(exc) if str(exc).startswith(("Only the explicitly", "Protected local", "Docker CLI", "Expected Compose", "Compose target", "Read-only MySQL", "Database schema")) else "Live read-only audit could not verify the expected database identity; no history classification was produced."
        print(json.dumps({"execution": "LIVE", "liveDatabaseEvidence": "NOT_RUN",
                          "status": "NOT_RUN", "reason": safe,
                          "historicalClassification": {name: None for name in CLASSIFICATIONS}}, ensure_ascii=False, indent=2))
        return 3


if __name__ == "__main__":
    raise SystemExit(main())
