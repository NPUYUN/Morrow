#!/usr/bin/env python3
"""Plan or explicitly prepare isolated aftersale/refund management demo samples.

The default invocation is read-free and write-free. Actual API/FILE operations
require --apply, --phase, and the exact --confirm-dataset-id. A durable intent
journal stores request bodies, versions and idempotency keys, never credentials or
presigned URLs. Unknown outcomes are retained for recovery with the same intent.
"""
from __future__ import annotations

import argparse
import datetime as dt
import hashlib
import importlib.util
import json
import os
import pathlib
import re
import subprocess
import sys
import tempfile
import time
import uuid
from typing import Any
from urllib.error import HTTPError, URLError
from urllib.parse import quote, urlencode, urlsplit
from urllib.request import Request, urlopen


ROOT = pathlib.Path(__file__).resolve().parents[3]
SCRIPTS = ROOT / "infra" / "local" / "scripts"
RUNTIME = ROOT / "infra" / "local" / ".runtime"
CONTEXT_PATH = RUNTIME / "management-demo-context.json"
MANIFEST_PATH = RUNTIME / "management-demo-aftersale.json"
STATE_PATH = RUNTIME / "management-demo-aftersale-state.json"
CONTEXT_MODULE_PATH = SCRIPTS / "management_demo_context.py"
PNG_BYTES = bytes.fromhex(
    "89504e470d0a1a0a0000000d49484452000000010000000108060000001f15c489"
    "0000000d49444154789c63f8dfc0f01f000680027f104c1be10000000049454e44ae426082"
)
ID_RE = re.compile(r"^[1-9][0-9]{0,18}$")
KEY_RE = re.compile(r"^[A-Za-z0-9_-]{16,128}$")
PENDING_STATUSES = {"PENDING", "PROCESSING", "UNKNOWN"}


class DemoError(RuntimeError):
    pass


class UnknownWrite(DemoError):
    """The request may have reached its service. Preserve and reuse its intent."""


class ApiFailure(DemoError):
    def __init__(self, status: int, code: str):
        self.status = status
        self.code = code
        super().__init__(f"HTTP {status} {code}")


def utc_now() -> str:
    return dt.datetime.now(dt.timezone.utc).isoformat(timespec="seconds").replace("+00:00", "Z")


def path_label(path: pathlib.Path) -> str:
    try:
        return str(path.resolve().relative_to(ROOT.resolve()))
    except ValueError:
        return str(path)


def valid_id(value: Any) -> bool:
    return isinstance(value, (str, int)) and not isinstance(value, bool) and bool(ID_RE.fullmatch(str(value))) and int(value) <= 9223372036854775807


def stable_key(dataset_id: str, operation: str, resource: str) -> str:
    digest = hashlib.sha256(f"{dataset_id}|{operation}|{resource}".encode("utf-8")).hexdigest()[:48]
    key = f"demoMgmt{operation}_{digest}"
    if not KEY_RE.fullmatch(key):
        raise DemoError("generated idempotency key is invalid")
    return key


def no_secrets(value: Any, where: str = "value") -> None:
    """Reject accidental auth material and signed URLs from durable JSON."""
    forbidden = {"accesstoken", "authorization", "cookie", "password", "credentials", "uploadurl", "signedurl", "presignedurl"}
    if isinstance(value, dict):
        for key, nested in value.items():
            if str(key).casefold() in forbidden:
                raise DemoError(f"refusing to persist sensitive field at {where}.{key}")
            no_secrets(nested, f"{where}.{key}")
    elif isinstance(value, list):
        for index, nested in enumerate(value):
            no_secrets(nested, f"{where}[{index}]")


def save_json(path: pathlib.Path, value: dict[str, Any]) -> None:
    no_secrets(value)
    path.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile("w", encoding="utf-8", dir=path.parent,
                                     prefix=path.name + ".", suffix=".tmp", delete=False) as stream:
        stream.write(json.dumps(value, ensure_ascii=False, indent=2) + "\n")
        temp = pathlib.Path(stream.name)
    os.replace(temp, path)


def read_json(path: pathlib.Path) -> dict[str, Any] | None:
    if not path.is_file():
        return None
    try:
        value = json.loads(path.read_text(encoding="utf-8-sig"))
    except (OSError, json.JSONDecodeError) as exc:
        raise DemoError(f"invalid local journal: {path.name}") from exc
    if not isinstance(value, dict):
        raise DemoError(f"invalid local journal: {path.name}")
    return value


def empty_manifest(dataset_id: str | None = None, status: str = "PLANNED") -> dict[str, Any]:
    sample = lambda: {"status": "NOT_RUN", "orderId": None, "orderItemId": None,
                      "aftersaleId": None, "refundId": None, "shopId": None}
    return {
        "schemaVersion": 1,
        "datasetId": dataset_id,
        "status": status,
        "updatedAt": utc_now(),
        "writeEnabled": False,
        "syntheticSamples": True,
        "realPaymentsCreated": False,
        "financialEvidenceNote": "SQL_SYNTHETIC管理演示订单/TEST支付事实不是实际下单、付款或正式退款验收；售后动作和文件扫描仍通过真实服务。",
        "returnTrackingNote": "退回运单号为独立演示合成值，不代表承运商真实揽收。",
        "refundStatusSource": "payment-service Refund read; FAILED/UNKNOWN require the explicitly configured local TEST adapter.",
        "samples": {
            "pendingReview": sample(), "returning": sample(), "returningProbeTarget": sample(),
            "failedRefund": sample(), "failedRefundProbe": sample(), "unknownRefund": sample(),
        },
        "inspectionFileIds": [],
        "reviewOrderId": None,
        "reviewableOrderItemIds": [],
        "steps": [],
    }


def _load_context_module():
    if not CONTEXT_MODULE_PATH.is_file():
        return None
    spec = importlib.util.spec_from_file_location("management_demo_context", CONTEXT_MODULE_PATH)
    if spec is None or spec.loader is None:
        return None
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def load_context() -> tuple[dict[str, Any] | None, str | None]:
    if not CONTEXT_PATH.is_file():
        return None, "MANAGEMENT_DEMO_CONTEXT_NOT_GENERATED"
    module = _load_context_module()
    if module is None:
        return None, "MANAGEMENT_DEMO_CONTEXT_READER_NOT_AVAILABLE"
    try:
        context = module.load_context(CONTEXT_PATH)
    except (ValueError, OSError) as exc:
        # Deliberately do not echo filesystem paths, actor values or credentials.
        return None, "MANAGEMENT_DEMO_CONTEXT_INVALID"
    if not isinstance(context, dict):
        return None, "MANAGEMENT_DEMO_CONTEXT_INVALID"
    required_actors = {"merchantManager", "merchantReader", "foreignMerchant", "consumerOwner"}
    actors = context.get("actors")
    shops = context.get("shops")
    if not isinstance(actors, dict) or not required_actors.issubset(actors):
        return None, "MANAGEMENT_DEMO_CONTEXT_MISSING_ACTORS"
    if not isinstance(shops, dict) or not valid_id(shops.get("primaryShopId")):
        return None, "MANAGEMENT_DEMO_CONTEXT_INVALID_SHOPS"
    if not isinstance(context.get("datasetId"), str) or not context.get("datasetId"):
        return None, "MANAGEMENT_DEMO_CONTEXT_INVALID_DATASET"
    if not isinstance(context.get("gateway"), str):
        return None, "MANAGEMENT_DEMO_CONTEXT_INVALID_GATEWAY"
    for name in required_actors:
        actor = actors[name]
        if not isinstance(actor, dict) or not isinstance(actor.get("principal"), str) or not actor.get("passwordEnvKey"):
            return None, "MANAGEMENT_DEMO_CONTEXT_INVALID_ACTOR"
    return context, None


def resolve_actor_password(actor: dict[str, Any]) -> str:
    module = _load_context_module()
    if module is None:
        raise DemoError("management demo context reader is unavailable")
    try:
        password = module.resolve_password(actor, ROOT / ".env")
    except (ValueError, OSError) as exc:
        raise DemoError("a required local actor credential is unavailable") from exc
    if not isinstance(password, str) or not password:
        raise DemoError("a required local actor credential is unavailable")
    return password


def parse_local_env() -> dict[str, str]:
    values = dict(os.environ)
    env_file = ROOT / ".env"
    if env_file.is_file():
        try:
            from management_demo_context import parse_env_file  # type: ignore
        except ImportError:
            module = _load_context_module()
            parse_env_file = getattr(module, "parse_env_file", None) if module else None
        if parse_env_file:
            try:
                file_values = parse_env_file(env_file)
                for key, value in file_values.items():
                    values.setdefault(key, value)
            except (OSError, ValueError):
                pass
    return values


class FixtureSql:
    """Execute only the explicit local fixture phase; never print credentials/SQL."""
    def query(self, statement: str) -> str:
        command = ["docker", "compose", "--env-file", str(ROOT / ".env"), "-f",
                   str(ROOT / "infra/local/docker-compose.yml"), "exec", "-T", "mysql", "sh", "-c",
                   'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql --default-character-set=utf8mb4 --raw -N -B -uroot']
        try:
            result = subprocess.run(command, input=statement, capture_output=True, text=True,
                                    encoding="utf-8", errors="replace", timeout=60)
        except (OSError, subprocess.TimeoutExpired) as exc:
            raise UnknownWrite("bootstrap SQL outcome is unknown; retain original fixture IDs") from exc
        if result.returncode:
            code = re.search(r"ERROR ([0-9]+) \(([0-9A-Z]+)\)", result.stderr)
            if code and code.group(1) in {"2006", "2013", "2055"}:
                raise UnknownWrite("bootstrap SQL connection outcome is unknown; retain original fixture IDs")
            raise DemoError("bootstrap SQL failed (" + ("/".join(code.groups()) if code else "transport") + ")")
        return result.stdout.strip()


def sql_text(value: Any) -> str:
    encoded = str(value).encode("utf-8").hex()
    return "''" if not encoded else "(CONVERT(0x" + encoded + " USING utf8mb4) COLLATE utf8mb4_general_ci)"


def bootstrap_layout(context: dict[str, Any], next_item_id: int, next_trade_id: int,
                     next_address_id: int, product: dict[str, Any]) -> dict[str, Any]:
    """Stable normal-sized AUTO_INCREMENT IDs, dataset-scoped non-AI order IDs."""
    dataset = context["datasetId"]
    if any(isinstance(value, bool) or not isinstance(value, int) or value < 1
           for value in (next_item_id, next_trade_id, next_address_id)):
        raise DemoError("BOOTSTRAP_ID_ALLOCATION_INVALID")
    if (not isinstance(product.get("priceFee"), int) or isinstance(product.get("priceFee"), bool)
            or product["priceFee"] < 1 or product["priceFee"] > 1_000_000_000):
        raise DemoError("BOOTSTRAP_PRODUCT_PRICE_INVALID")
    for key in ("spuId", "skuId", "categoryId"):
        if not valid_id(product.get(key)):
            raise DemoError("BOOTSTRAP_PRODUCT_ID_INVALID")
    digest = hashlib.sha256(("mgmt-orders|" + dataset).encode()).hexdigest()
    base = 7_000_000_000_000_000 + int(digest[:12], 16) % 100_000_000_000_000
    cases = {}
    item_id = next_item_id
    names = ["pendingReview", "returning", "returningProbeTarget", "failedRefund", "failedRefundProbe", "unknownRefund", "reviews"]
    for offset, name in enumerate(names):
        quantity = 4 if name == "reviews" else 1
        order_id = str(base + offset)
        group_id = str(uuid.uuid5(uuid.NAMESPACE_URL, f"morrow-management-demo:{dataset}:{name}:group"))
        cases[name] = {"orderId": order_id, "orderItemIds": [str(item_id + i) for i in range(quantity)],
                       "tradeId": str(next_trade_id + offset), "paymentGroupId": group_id,
                       "attemptId": str(uuid.uuid5(uuid.NAMESPACE_URL, f"morrow-management-demo:{dataset}:{name}:attempt")),
                       "quoteId": str(uuid.uuid5(uuid.NAMESPACE_URL, f"morrow-management-demo:{dataset}:{name}:quote")),
                       "payId": str(base + 100 + offset), "status": 5 if name == "reviews" else 3,
                       "totalFee": quantity * product["priceFee"]}
        item_id += quantity
    return {"schemaVersion": 1, "fixtureKind": "SQL_SYNTHETIC", "datasetId": dataset,
            "consumerUserId": str(context["actors"]["consumerOwner"]["userId"]),
            "shopId": str(context["shops"]["primaryShopId"]), "orderAddressId": str(next_address_id),
            "product": product, "cases": cases, "carrierCode": "MGMT_" + digest[:20].upper(),
            "trackingNumber": "MGMT" + str(base)[-12:], "probeTrackingNumber": "MGMT" + str(base + 1)[-12:],
            "ownershipMarker": "DEMO-MGMT-01:" + digest[:32]}


def bootstrap_sql(context: dict[str, Any], fixture: dict[str, Any]) -> str:
    """Insert-only transaction. A collision/partial fixture aborts before any commit."""
    if fixture.get("datasetId") != context["datasetId"] or fixture.get("fixtureKind") != "SQL_SYNTHETIC":
        raise DemoError("BOOTSTRAP_DATASET_MISMATCH")
    user = str(context["actors"]["consumerOwner"]["userId"])
    shop = str(context["shops"]["primaryShopId"])
    if fixture.get("consumerUserId") != user or fixture.get("shopId") != shop:
        raise DemoError("BOOTSTRAP_OWNER_MISMATCH")
    cases = fixture["cases"]
    try:
        expected = bootstrap_layout(context, int(cases["pendingReview"]["orderItemIds"][0]),
                                    int(cases["pendingReview"]["tradeId"]), int(fixture["orderAddressId"]), fixture["product"])
    except (ValueError, TypeError, KeyError) as exc:
        raise DemoError("BOOTSTRAP_SAVED_LAYOUT_INVALID") from exc
    if any(fixture.get(key) != expected[key] for key in expected):
        raise DemoError("BOOTSTRAP_SAVED_LAYOUT_CHANGED")
    case_count = len(cases)
    item_count = sum(len(row["orderItemIds"]) for row in cases.values())
    order_ids = ",".join(row["orderId"] for row in cases.values())
    item_ids = ",".join(item for row in cases.values() for item in row["orderItemIds"])
    trade_ids = ",".join(row["tradeId"] for row in cases.values())
    groups = ",".join(sql_text(row["paymentGroupId"]) for row in cases.values())
    attempts = ",".join(sql_text(row["attemptId"]) for row in cases.values())
    quotes = ",".join(sql_text(row["quoteId"]) for row in cases.values())
    owner = context["actors"]["consumerOwner"]
    commands = ["SET NAMES utf8mb4 COLLATE utf8mb4_general_ci", "USE mall4cloud_order",
                "SET @mgmt_locked=GET_LOCK('morrow.management-demo.business-bootstrap',0)",
                "CREATE TEMPORARY TABLE mgmt_fixture_guard(id INT PRIMARY KEY)",
                "INSERT INTO mgmt_fixture_guard VALUES(1)",
                "INSERT INTO mgmt_fixture_guard SELECT 1 WHERE COALESCE(@mgmt_locked,0)<>1", "START TRANSACTION"]
    def guard(predicate: str) -> None:
        commands.append("INSERT INTO mgmt_fixture_guard SELECT 1 WHERE " + predicate)
    guard(f"(SELECT COUNT(*) FROM mall4cloud_auth.auth_account WHERE uid={owner['uid']} AND user_id={user} "
          f"AND sys_type=0 AND username={sql_text(owner['principal'])} AND status=1)<>1")
    guard(f"(SELECT COUNT(*) FROM mall4cloud_multishop.shop_detail WHERE shop_id={shop})<>1")
    commands.append(f"SET @mgmt_count=(SELECT COUNT(*) FROM mall4cloud_order.`order` WHERE order_id IN({order_ids}))")
    guard(f"@mgmt_count NOT IN(0,{case_count})")
    # If orders exist they must have this dataset's immutable identity/snapshot links.
    guard(f"@mgmt_count={case_count} AND (SELECT COUNT(*) FROM mall4cloud_order.`order` o JOIN mall4cloud_order.order_settlement_snapshot s "
          f"ON s.order_id=o.order_id WHERE o.order_id IN({order_ids}) AND o.user_id={user} AND o.shop_id={shop} "
          f"AND s.user_id={user} AND s.shop_id={shop} AND s.quote_id IN({quotes}))<>{case_count}")
    for table, column, values, count in [
        ("mall4cloud_order.order_item", "order_item_id", item_ids, item_count),
        ("mall4cloud_order.checkout_trade", "trade_id", trade_ids, case_count),
        ("mall4cloud_order.checkout_payment_group", "payment_group_id", groups, case_count),
        ("mall4cloud_payment.checkout_payment_attempt", "attempt_id", attempts, case_count),
    ]:
        guard(f"(SELECT COUNT(*) FROM {table} WHERE {column} IN({values}))<>IF(@mgmt_count=0,0,{count})")
    carrier = sql_text(fixture["carrierCode"])
    guard(f"EXISTS(SELECT 1 FROM mall4cloud_order.logistics_carrier WHERE carrier_code={carrier} "
          "AND (mode<>'TEST' OR name<>'DEMO-MGMT-01 synthetic carrier'))")
    commands.append("INSERT INTO mall4cloud_order.logistics_carrier(carrier_code,name,tracking_pattern,enabled,mode) "
                    f"SELECT {carrier},'DEMO-MGMT-01 synthetic carrier','MGMT[0-9]{{12}}',1,'TEST' "
                    f"WHERE NOT EXISTS(SELECT 1 FROM mall4cloud_order.logistics_carrier WHERE carrier_code={carrier})")
    address = fixture["orderAddressId"]
    guard(f"@mgmt_count=0 AND EXISTS(SELECT 1 FROM mall4cloud_order.order_addr WHERE order_addr_id={address})")
    commands.append("INSERT INTO mall4cloud_order.order_addr(order_addr_id,user_id,consignee,province_id,province,city_id,city,area_id,area,addr,post_code,mobile) "
                    f"SELECT {address},{user},'DEMO-MGMT-01',61,'陕西省',6101,'西安市',610116,'长安区',"
                    f"'SQL synthetic management demo address','710000',{sql_text(owner['principal'])} WHERE @mgmt_count=0")
    p = fixture["product"]
    for name, row in cases.items():
        oid, fee, trade = row["orderId"], row["totalFee"], row["tradeId"]
        group, attempt, quote_id = map(sql_text, (row["paymentGroupId"], row["attemptId"], row["quoteId"]))
        def insert(table: str, columns: str, values: str) -> None:
            commands.append(f"INSERT INTO {table}({columns}) SELECT {values} WHERE @mgmt_count=0")
        insert("mall4cloud_order.`order`", "order_id,shop_id,user_id,delivery_type,shop_name,total,status,all_count,pay_time,delivery_time,finally_time,is_payed,delete_status,version,order_addr_id",
               f"{oid},{shop},{user},1,'DEMO-MGMT-01 SQL synthetic',{fee},{row['status']},{len(row['orderItemIds'])},"
               f"UTC_TIMESTAMP(3),UTC_TIMESTAMP(3),{'UTC_TIMESTAMP(3)' if row['status']==5 else 'NULL'},1,0,1,{address}")
        insert("mall4cloud_order.checkout_trade", "trade_id,user_id,active_payment_group_id,expires_at_epoch_ms,status,version",
               f"{trade},{user},{group},CAST(UNIX_TIMESTAMP(UTC_TIMESTAMP(3))*1000 AS UNSIGNED)+1800000,'SUCCEEDED',1")
        insert("mall4cloud_order.checkout_payment_group", "payment_group_id,trade_id,user_id,payable_fee,currency,expires_at_epoch_ms,status,settlement_attempt_id,version",
               f"{group},{trade},{user},{fee},'CNY',CAST(UNIX_TIMESTAMP(UTC_TIMESTAMP(3))*1000 AS UNSIGNED)+1800000,'PAID',{attempt},1")
        insert("mall4cloud_order.checkout_payment_group_order", "payment_group_id,order_id,active,payable_fee", f"{group},{oid},1,{fee}")
        insert("mall4cloud_payment.checkout_payment_attempt", "attempt_id,payment_group_id,user_id,idempotency_key,request_digest,channel,mode,pay_id,payable_fee,currency,status,provider_trade_no,paid_fee,paid_at_epoch_ms,expires_at_epoch_ms",
               f"{attempt},{group},{user},{sql_text(stable_key(context['datasetId'],'SqlFixture',name))},"
               f"{sql_text(hashlib.sha256((fixture['ownershipMarker']+name).encode()).hexdigest())},'ALIPAY','TEST',{row['payId']},{fee},'CNY','SUCCEEDED',"
               f"{sql_text('DEMO_FIXTURE_'+row['attemptId'].replace('-','')[:20])},{fee},CAST(UNIX_TIMESTAMP(UTC_TIMESTAMP(3))*1000 AS UNSIGNED),"
               "CAST(UNIX_TIMESTAMP(UTC_TIMESTAMP(3))*1000 AS UNSIGNED)+1800000")
        insert("mall4cloud_order.order_settlement_snapshot", "order_id,user_id,shop_id,quote_id,goods_fee,discount_fee,points_fee,freight_fee,payable_fee,source",
               f"{oid},{user},{shop},{quote_id},{fee},0,0,0,{fee},'SERVER_CHECKOUT_SNAPSHOT'")
        insert("mall4cloud_order.order_shipment", "order_id,shop_id,carrier_code,carrier_name,tracking_number,mode",
               f"{oid},{shop},{carrier},'DEMO-MGMT-01 synthetic carrier',{sql_text('MGMT'+str(int(oid))[-12:])},'TEST'")
        for iid in row["orderItemIds"]:
            insert("mall4cloud_order.order_item", "order_item_id,shop_id,order_id,category_id,spu_id,sku_id,user_id,count,spu_name,sku_name,pic,delivery_type,price,spu_total_amount",
                   f"{iid},{shop},{oid},{p['categoryId']},{p['spuId']},{p['skuId']},{user},1,{sql_text(str(p.get('spuName','DEMO item'))[:120])},"
                   f"{sql_text(str(p.get('skuName','DEMO SKU'))[:120])},{sql_text(str(p.get('pic',''))[:255])},1,{p['priceFee']},{p['priceFee']}")
            insert("mall4cloud_order.order_item_settlement_snapshot", "order_item_id,order_id,user_id,shop_id,quantity,gross_goods_fee,paid_goods_fee,quote_id,source",
                   f"{iid},{oid},{user},{shop},1,{p['priceFee']},{p['priceFee']},{quote_id},'SERVER_CHECKOUT_SNAPSHOT'")
        guard(f"NOT EXISTS(SELECT 1 FROM mall4cloud_order.`order` o JOIN mall4cloud_order.order_settlement_snapshot s ON s.order_id=o.order_id "
              f"JOIN mall4cloud_order.checkout_payment_group_order po ON po.order_id=o.order_id "
              "JOIN mall4cloud_order.checkout_payment_group g ON g.payment_group_id=po.payment_group_id "
              "JOIN mall4cloud_payment.checkout_payment_attempt a ON a.attempt_id=g.settlement_attempt_id "
              f"WHERE o.order_id={oid} AND o.user_id={user} AND o.shop_id={shop} AND s.quote_id={quote_id} "
              f"AND s.payable_fee={fee} AND po.payable_fee={fee} AND g.payment_group_id={group} AND g.user_id={user} "
              f"AND g.payable_fee={fee} AND g.status='PAID' AND a.attempt_id={attempt} AND a.user_id={user} "
              f"AND a.payment_group_id={group} AND a.channel='ALIPAY' AND a.mode='TEST' AND a.status='SUCCEEDED' "
              f"AND a.payable_fee={fee} AND a.paid_fee={fee} AND a.provider_trade_no LIKE 'DEMO_FIXTURE_%')")
    commands += ["COMMIT", "DO RELEASE_LOCK('morrow.management-demo.business-bootstrap')", "SELECT 'BOOTSTRAP_READY'"]
    return ";\n".join(commands) + ";\n"


def prepare_bootstrap(context: dict[str, Any], state: dict[str, Any], state_path: pathlib.Path,
                      database: FixtureSql | None = None) -> dict[str, Any]:
    database = database or FixtureSql()
    fixture = state.get("bootstrap")
    if fixture is None:
        shop = context["shops"]["primaryShopId"]
        product_json = database.query("SELECT JSON_OBJECT('spuId',CAST(s.spu_id AS CHAR),'skuId',CAST(s.sku_id AS CHAR),"
            "'categoryId',CAST(p.category_id AS CHAR),'spuName',p.name,'skuName',s.sku_name,'pic',COALESCE(s.img_url,p.main_img_url,''),"
            f"'priceFee',s.price_fee) FROM mall4cloud_product.sku s JOIN mall4cloud_product.spu p ON p.spu_id=s.spu_id "
            f"WHERE p.shop_id={shop} AND p.status=1 AND s.status=1 AND s.price_fee>0 ORDER BY s.sku_id LIMIT 1;")
        try:
            product = json.loads(product_json)
        except ValueError as exc:
            raise DemoError("BOOTSTRAP_PRIMARY_SHOP_PRODUCT_REQUIRED") from exc
        allocated = database.query("SELECT (SELECT COALESCE(MAX(order_item_id),0)+1 FROM mall4cloud_order.order_item),"
            "(SELECT COALESCE(MAX(trade_id),0)+1 FROM mall4cloud_order.checkout_trade),"
            "(SELECT COALESCE(MAX(order_addr_id),0)+1 FROM mall4cloud_order.order_addr);").split("\t")
        try:
            fixture = bootstrap_layout(context, *(int(value) for value in allocated), product)
        except (ValueError, TypeError) as exc:
            raise DemoError("BOOTSTRAP_ID_ALLOCATION_INVALID") from exc
        state["bootstrap"] = fixture
        fixture["status"] = "PREPARED"
        save_json(state_path, state)
    # A replay executes only ownership guards and conditional inserts; it never resets
    # statuses, deletes audit, or changes rows consumed by subsequent real API actions.
    try:
        result = database.query(bootstrap_sql(context, fixture))
    except UnknownWrite:
        fixture["status"] = "UNKNOWN"
        save_json(state_path, state)
        raise
    if result.splitlines()[-1:] != ["BOOTSTRAP_READY"]:
        raise UnknownWrite("bootstrap completion not observed; retain original fixture IDs")
    fixture["status"] = "READY"
    fixture["preparedAt"] = utc_now()
    save_json(state_path, state)
    return fixture


class ApiClient:
    def __init__(self, base_url: str, timeout: int = 30):
        self.base_url = base_url.rstrip("/")
        self.timeout = timeout

    def call(self, method: str, path: str, token: str | None = None, body: Any = None,
             key: str | None = None, write: bool = False) -> tuple[int, dict[str, Any]]:
        headers = {"Accept": "application/json", "locale": "zh_CN"}
        if token:
            headers["Authorization"] = token
        if body is not None:
            headers["Content-Type"] = "application/json"
        if key:
            headers["Idempotency-Key"] = key
        payload = None if body is None else json.dumps(body, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
        request = Request(self.base_url + path, data=payload, headers=headers, method=method.upper())
        try:
            response = urlopen(request, timeout=self.timeout)
        except HTTPError as error:
            response = error
        except (URLError, TimeoutError, OSError) as exc:
            if write:
                raise UnknownWrite("write transport outcome is unknown; resume with the saved intent") from exc
            raise DemoError("read transport failed") from exc
        try:
            with response:
                status = response.status
                envelope = json.loads(response.read().decode("utf-8"))
        except (ValueError, OSError, UnicodeDecodeError) as exc:
            if write:
                raise UnknownWrite("write response is unknown; preserve the saved intent") from exc
            raise DemoError("response envelope is invalid") from exc
        if not isinstance(envelope, dict):
            if write:
                raise UnknownWrite("write response is unknown; preserve the saved intent")
            raise DemoError("response envelope is invalid")
        return status, envelope

    def success(self, method: str, path: str, token: str | None = None, body: Any = None,
                key: str | None = None, write: bool = False) -> Any:
        status, envelope = self.call(method, path, token, body, key, write)
        if status != 200 or envelope.get("code") != "00000":
            details = envelope.get("details")
            operation_state = details.get("operationState") if isinstance(details, dict) else None
            if write and (status >= 500 or status == 408 or operation_state in {"UNKNOWN", "PROCESSING"}):
                raise UnknownWrite("write service outcome is unknown; preserve the saved body and key")
            raise ApiFailure(status, str(envelope.get("code", "INVALID_ENVELOPE")))
        return envelope.get("data")


def login(client: ApiClient, context: dict[str, Any], name: str) -> str:
    actor = context["actors"][name]
    password = resolve_actor_password(actor)
    data = client.success("POST", "/mall4cloud_auth/ua/login",
                          body={"principal": actor["principal"], "credentials": password,
                                "sysType": actor["sysType"]}, write=True)
    if not isinstance(data, dict) or not isinstance(data.get("accessToken"), str) or not data["accessToken"]:
        raise DemoError(f"login failed for {name}")
    return data["accessToken"]


def logout(client: ApiClient, tokens: dict[str, str]) -> None:
    for token in list(tokens.values()):
        try:
            client.success("POST", "/mall4cloud_auth/login_out", token=token, body={}, write=True)
        except Exception:
            pass
    tokens.clear()


def page_rows(data: Any) -> list[dict[str, Any]]:
    if not isinstance(data, dict) or not isinstance(data.get("list"), list):
        raise DemoError("order page response is invalid")
    return [row for row in data["list"] if isinstance(row, dict)]


def select_plan(order_details: list[tuple[dict[str, Any], dict[str, Any]]], primary_shop_id: str,
                reserve_retry_probe: bool = False) -> dict[str, Any]:
    """Choose five distinct refund lines plus two separate reviewable lines."""
    cases: dict[str, dict[str, Any]] = {}
    review_choice: tuple[str, list[str]] | None = None
    candidates: list[dict[str, Any]] = []
    for order, eligibility in order_details:
        order_id = str(order.get("orderId", ""))
        if str(order.get("shopId", "")) != str(primary_shop_id) or order.get("isPayed") != 1:
            continue
        if not valid_id(order_id):
            continue
        item_map = {str(item.get("orderItemId")): item for item in order.get("orderItems", []) if isinstance(item, dict)}
        eligible_items = eligibility.get("items", []) if isinstance(eligibility, dict) else []
        for eligible in eligible_items if isinstance(eligible_items, list) else []:
            if not isinstance(eligible, dict):
                continue
            item_id = str(eligible.get("orderItemId", ""))
            item = item_map.get(item_id)
            quantity = eligible.get("refundableQuantity")
            fee = eligible.get("refundableFee")
            types = eligible.get("allowedTypes")
            if (item is None or not valid_id(item_id) or item.get("reviewable") is True
                    or not isinstance(quantity, int) or isinstance(quantity, bool) or quantity < 1
                    or not isinstance(fee, int) or isinstance(fee, bool) or fee < 1
                    or not isinstance(types, list)):
                continue
            row = {"orderId": order_id, "orderItemId": item_id, "shopId": str(primary_shop_id),
                   "quantity": quantity, "refundGoodsFee": fee, "allowedTypes": types,
                   "orderStatus": order.get("status")}
            candidates.append(row)
        # Review lines are left completely unreserved: full quantity remains refundable.
        reviewable = []
        for item in item_map.values():
            count = item.get("count")
            if (item.get("reviewable") is True and isinstance(count, int) and count > 0
                    and item.get("refundableQuantity") == count and item.get("refundedQuantity") == 0
                    and valid_id(item.get("orderItemId"))):
                reviewable.append(str(item["orderItemId"]))
        if order.get("status") == 5 and len(reviewable) >= 2 and (review_choice is None or len(reviewable) > len(review_choice[1])):
            review_choice = (order_id, reviewable)

    needed = ["pendingReview", "returning", "returningProbeTarget", "failedRefund", "unknownRefund"]
    if reserve_retry_probe:
        needed.insert(4, "failedRefundProbe")
    requirements = {
        "pendingReview": lambda x: "REFUND_ONLY" in x["allowedTypes"],
        "returning": lambda x: "RETURN_REFUND" in x["allowedTypes"] and x["orderStatus"] in (3, 5),
        "returningProbeTarget": lambda x: "RETURN_REFUND" in x["allowedTypes"] and x["orderStatus"] in (3, 5),
        "failedRefund": lambda x: "REFUND_ONLY" in x["allowedTypes"],
        "failedRefundProbe": lambda x: "REFUND_ONLY" in x["allowedTypes"],
        "unknownRefund": lambda x: "REFUND_ONLY" in x["allowedTypes"],
    }
    used: set[str] = set()
    for name in needed:
        choice = next((row for row in candidates if row["orderItemId"] not in used and requirements[name](row)), None)
        if choice is None:
            raise DemoError("INSUFFICIENT_ELIGIBLE_ORDER_LINES")
        cases[name] = choice
        used.add(choice["orderItemId"])
    if review_choice is None:
        raise DemoError("INSUFFICIENT_REVIEWABLE_ORDER_LINES")
    review_order_id, review_item_ids = review_choice
    # Ensure this order's two review items do not overlap any reserved refund line.
    unoccupied = [item_id for item_id in review_item_ids if item_id not in used]
    if len(unoccupied) < 2:
        raise DemoError("INSUFFICIENT_UNOCCUPIED_REVIEWABLE_ORDER_LINES")
    return {"cases": cases, "reviewOrderId": review_order_id, "reviewableOrderItemIds": unoccupied[:4]}


def empty_state(dataset_id: str) -> dict[str, Any]:
    return {"schemaVersion": 1, "datasetId": dataset_id, "createdAt": utc_now(), "updatedAt": utc_now(),
            "plan": None, "samples": {}, "intents": {}, "inspectionFile": None, "steps": []}


def _sample_record(name: str, selected: dict[str, Any], row: dict[str, Any] | None = None) -> dict[str, Any]:
    row = row or {}
    result = {"name": name, "status": row.get("status", "NOT_RUN"),
              "orderId": selected.get("orderId"), "orderItemId": selected.get("orderItemId"),
              "shopId": selected.get("shopId"), "aftersaleId": row.get("aftersaleId"),
              "aftersaleStatus": row.get("aftersaleStatus"), "refundId": row.get("refundId"),
              "refundStatus": row.get("refundStatus"), "version": row.get("version"),
              "refundVersion": row.get("refundVersion")}
    return result


def update_manifest(state: dict[str, Any], context: dict[str, Any], output_path: pathlib.Path = MANIFEST_PATH) -> dict[str, Any]:
    plan = state.get("plan") or {}
    manifest = empty_manifest(state.get("datasetId"), status="IN_PROGRESS")
    manifest["writeEnabled"] = bool(
        state.get("bootstrap", {}).get("status") in {"PREPARED", "UNKNOWN", "READY"}
        or
        state.get("inspectionFile")
        or any(row.get("aftersaleId") for row in state.get("samples", {}).values() if isinstance(row, dict))
        or any(row.get("status") in {"PREPARED", "SUCCEEDED", "UNKNOWN"}
               for row in state.get("intents", {}).values() if isinstance(row, dict))
    )
    manifest["reviewOrderId"] = plan.get("reviewOrderId")
    manifest["reviewableOrderItemIds"] = plan.get("reviewableOrderItemIds", [])
    bootstrap = state.get("bootstrap")
    if isinstance(bootstrap, dict):
        manifest["bootstrap"] = {"fixtureKind": bootstrap.get("fixtureKind"), "status": bootstrap.get("status"),
                                 "ownershipMarker": bootstrap.get("ownershipMarker"),
                                 "carrierCode": bootstrap.get("carrierCode"),
                                 "trackingNumber": bootstrap.get("trackingNumber"),
                                 "probeTrackingNumber": bootstrap.get("probeTrackingNumber")}
        review_fixture = bootstrap.get("cases", {}).get("reviews", {})
        if not manifest["reviewOrderId"] and bootstrap.get("status") == "READY":
            manifest["reviewOrderId"] = review_fixture.get("orderId")
            manifest["reviewableOrderItemIds"] = review_fixture.get("orderItemIds", [])
    samples = {}
    for name, selected in plan.get("cases", {}).items():
        samples[name] = _sample_record(name, selected, state.get("samples", {}).get(name))
    manifest["samples"].update(samples)
    attachment = state.get("inspectionFile")
    if isinstance(attachment, dict) and valid_id(attachment.get("fileId")):
        manifest["inspectionFileIds"] = [str(attachment["fileId"])] if attachment.get("status") == "READY" else []
        if "returning" in manifest["samples"]:
            manifest["samples"]["returning"]["fileIds"] = manifest["inspectionFileIds"]
    retained_attachment = state.get("inspectionFile:returningProbeTarget")
    if (isinstance(retained_attachment, dict) and retained_attachment.get("status") == "READY"
            and valid_id(retained_attachment.get("fileId"))):
        manifest["samples"]["returningProbeTarget"]["fileIds"] = [str(retained_attachment["fileId"])]
    manifest["nonReadyProbeFileIds"] = [str(row["fileId"]) for row in state.get("negativeProbeFiles", [])
                                         if isinstance(row, dict) and valid_id(row.get("fileId"))]
    manifest["steps"] = [{"name": step.get("name"), "status": step.get("status"),
                           "sample": step.get("sample")} for step in state.get("steps", [])]
    if isinstance(state.get("validationProbe"), dict):
        manifest["validationProbe"] = dict(state["validationProbe"])
    # Verification deliberately consumes the original returning/retry-probe cases.
    # Demonstration readiness is about the retained cases, not those probe states;
    # it is metadata from saved observations, never an HTTP verification verdict.
    retained = manifest["samples"]["returningProbeTarget"]
    pending = manifest["samples"]["pendingReview"]
    failed = manifest["samples"]["failedRefund"]
    unknown = manifest["samples"]["unknownRefund"]

    def observed_status(row: dict[str, Any], field: str) -> Any:
        return row[field] if row.get(field) is not None else row.get("status")

    manifest["demoReadiness"] = {
        "pendingReview": valid_id(pending.get("aftersaleId"))
                         and observed_status(pending, "aftersaleStatus") == "PENDING_REVIEW",
        "retainedReturning": valid_id(retained.get("aftersaleId"))
                             and observed_status(retained, "aftersaleStatus") == "RETURNING",
        "retainedReadyEvidence": isinstance(retained_attachment, dict)
                                 and retained_attachment.get("status") == "READY"
                                 and valid_id(retained_attachment.get("fileId"))
                                 and valid_id(retained.get("aftersaleId"))
                                 and str(retained_attachment.get("contextId")) == str(retained["aftersaleId"])
                                 and retained_attachment.get("scene") == "AFTERSALE_INSPECTION",
        "failedRefund": valid_id(failed.get("aftersaleId")) and valid_id(failed.get("refundId"))
                        and observed_status(failed, "refundStatus") == "FAILED",
        "unknownRefund": valid_id(unknown.get("aftersaleId")) and valid_id(unknown.get("refundId"))
                         and observed_status(unknown, "refundStatus") == "UNKNOWN",
    }
    manifest["demoReady"] = all(manifest["demoReadiness"].values())
    manifest["status"] = "READY" if manifest["demoReady"] else "PARTIAL"
    manifest["updatedAt"] = utc_now()
    save_json(output_path, manifest)
    return manifest


def _intent(state: dict[str, Any], name: str, method: str, path: str, body: Any, key: str | None) -> dict[str, Any]:
    intent = state.setdefault("intents", {}).get(name)
    if intent is None:
        intent = {"method": method, "path": path, "body": body, "idempotencyKey": key, "status": "PREPARED"}
        state["intents"][name] = intent
    elif intent.get("method") != method or intent.get("path") != path or intent.get("body") != body or intent.get("idempotencyKey") != key:
        raise DemoError("saved intent differs; refusing to create a new operation")
    return intent


def _write_intent(client: ApiClient, state: dict[str, Any], state_path: pathlib.Path, name: str,
                  token: str, method: str, path: str, body: Any, key: str | None) -> Any:
    intent = _intent(state, name, method, path, body, key)
    save_json(state_path, state)
    try:
        data = client.success(method, path, token=token, body=body, key=key, write=True)
    except UnknownWrite:
        intent["status"] = "UNKNOWN"
        save_json(state_path, state)
        raise
    intent["status"] = "SUCCEEDED"
    intent["result"] = {"aftersaleId": str(data.get("aftersaleId")) if isinstance(data, dict) and data.get("aftersaleId") else None,
                         "refundId": str(data.get("refundId")) if isinstance(data, dict) and data.get("refundId") else None,
                         "status": data.get("status") if isinstance(data, dict) else None,
                         "version": data.get("version") if isinstance(data, dict) else None}
    save_json(state_path, state)
    return data


def _api_order_data(client: ApiClient, token: str, primary_shop_id: str) -> tuple[list[tuple[dict[str, Any], dict[str, Any]]], dict[str, Any]]:
    page = 1
    details: list[tuple[dict[str, Any], dict[str, Any]]] = []
    while page <= 5:
        data = client.success("GET", "/mall4cloud_order/p/myOrder/search_order?" + urlencode({"pageNum": page, "pageSize": 100}), token=token)
        rows = page_rows(data)
        for summary in rows:
            order_id = summary.get("orderId")
            if not valid_id(order_id) or str(summary.get("shopId")) != primary_shop_id:
                continue
            detail = client.success("GET", "/mall4cloud_order/p/myOrder/order_detail?" + urlencode({"orderId": str(order_id)}), token=token)
            if detail.get("isPayed") != 1 or detail.get("afterSaleEligible") is not True:
                continue
            eligibility = client.success("GET", f"/mall4cloud_order/a/orders/{quote(str(order_id), safe='')}/aftersale-eligibility", token=token)
            details.append((detail, eligibility))
        total_pages = data.get("pages", 1) if isinstance(data, dict) else 1
        if page >= min(5, int(total_pages or 1)):
            break
        page += 1
    return details, {"ordersRead": sum(len(row[0].get("orderItems", [])) for row in details)}


def _current_detail(client: ApiClient, token: str, aftersale_id: str) -> dict[str, Any]:
    return client.success("GET", f"/mall4cloud_order/m/aftersales/{quote(aftersale_id, safe='')}", token=token)


def _restore_consumed_inspection_sample(client: ApiClient, state: dict[str, Any], state_path: pathlib.Path,
                                        tokens: dict[str, str], current: dict[str, Any]) -> dict[str, Any]:
    """Read-only recovery of the consumed validation case, never the retained demo."""
    row = state["samples"].get("returning") or {}
    after_id = str(row.get("aftersaleId", ""))
    attachment = state.get("inspectionFile")
    if (not valid_id(after_id) or current.get("status") not in {"REFUNDING", "COMPLETED"}
            or str(current.get("aftersaleId")) != after_id):
        raise DemoError("CONSUMED_VALIDATION_SAMPLE_NOT_TRANSITIONED")
    if (not isinstance(attachment, dict) or not valid_id(attachment.get("fileId"))
            or str(attachment.get("contextId")) != after_id
            or attachment.get("scene") != "AFTERSALE_INSPECTION"):
        raise DemoError("CONSUMED_INSPECTION_EVIDENCE_CONTEXT_MISMATCH")
    file_id = str(attachment["fileId"])
    evidence = current.get("inspectionEvidence")
    if (not isinstance(evidence, list)
            or sum(str(item.get("fileId")) == file_id for item in evidence if isinstance(item, dict)) != 1):
        raise DemoError("CONSUMED_INSPECTION_EVIDENCE_NOT_CLAIMED_ON_THIS_SAMPLE")
    info = client.success("GET", f"/mall4cloud_biz/a/files/{quote(file_id, safe='')}", token=tokens["merchantManager"])
    if info.get("status") != "READY":
        raise DemoError("CONSUMED_INSPECTION_EVIDENCE_NOT_READY")
    attachment.update({"status": "READY", "readyObservedAt": utc_now()})
    row.update({"status": current["status"], "aftersaleStatus": current["status"],
                "version": current.get("version"), "refundId": current.get("refundId")})
    save_json(state_path, state)
    return attachment


def _return_intent_for_sample(client: ApiClient, context: dict[str, Any], state: dict[str, Any],
                              state_path: pathlib.Path, tokens: dict[str, str], name: str,
                              carrier_code: str, tracking_number: str) -> dict[str, Any]:
    row = state["samples"][name]
    after_id = row.get("aftersaleId")
    merchant = tokens["merchantManager"]
    current = _current_detail(client, merchant, after_id)
    if name == "returning" and current.get("status") in {"REFUNDING", "COMPLETED"}:
        _restore_consumed_inspection_sample(client, state, state_path, tokens, current)
        return current
    if current.get("status") == "RETURNING":
        row.update({"status": "RETURNING", "version": current.get("version")})
        save_json(state_path, state)
        return current
    if current.get("status") == "PENDING_REVIEW":
        review_body = {"decision": "APPROVE", "reason": "DEMO-MGMT-01合成验收", "version": current["version"]}
        review_path = f"/mall4cloud_order/m/aftersales/{after_id}/review"
        approved = _write_intent(client, state, state_path, f"review:{name}", merchant, "POST", review_path,
                                 review_body, stable_key(state["datasetId"], "AfterReview", after_id))
        state["samples"][name].update({"status": approved.get("status"), "version": approved.get("version")})
        save_json(state_path, state)
        current = approved
    if current.get("status") != "WAIT_RETURN":
        raise DemoError("RETURN_SAMPLE_NOT_WAITING_FOR_RETURN")
    return_address = current.get("returnAddress")
    if not isinstance(return_address, dict) or not valid_id(return_address.get("addrId")):
        raise DemoError("RETURN_ADDRESS_SNAPSHOT_MISSING")
    carriers = client.success("GET", "/mall4cloud_order/ua/logistics/carriers", token=tokens["consumerOwner"])
    if not isinstance(carriers, list):
        raise DemoError("CARRIER_LIST_UNAVAILABLE")
    carrier = next((item for item in carriers if isinstance(item, dict) and item.get("carrierCode") == carrier_code and item.get("enabled") is True), None)
    if carrier is None:
        raise DemoError("REQUESTED_CARRIER_NOT_ENABLED")
    try:
        pattern = re.compile(carrier.get("trackingPattern") or "")
    except re.error as exc:
        raise DemoError("CARRIER_TRACKING_RULE_INVALID") from exc
    if not pattern.fullmatch(tracking_number):
        raise DemoError("TRACKING_NUMBER_DOES_NOT_MATCH_CARRIER")
    body = {"carrierCode": carrier_code, "trackingNumber": tracking_number, "version": current["version"]}
    path = f"/mall4cloud_order/a/aftersales/{after_id}/return"
    result = _write_intent(client, state, state_path, f"return:{name}", tokens["consumerOwner"], "POST", path,
                           body, stable_key(state["datasetId"], "AfterReturn", after_id))
    state["samples"][name].update({"status": result.get("status"), "version": result.get("version")})
    save_json(state_path, state)
    return result


def _validate_return_carrier(client: ApiClient, token: str, carrier_code: str,
                             tracking_numbers: tuple[str, str]) -> None:
    carriers = client.success("GET", "/mall4cloud_order/ua/logistics/carriers", token=token)
    if not isinstance(carriers, list):
        raise DemoError("CARRIER_LIST_UNAVAILABLE")
    carrier = next((item for item in carriers if isinstance(item, dict)
                    and item.get("carrierCode") == carrier_code and item.get("enabled") is True), None)
    if carrier is None:
        raise DemoError("REQUESTED_CARRIER_NOT_ENABLED")
    try:
        pattern = re.compile(carrier.get("trackingPattern") or "")
    except re.error as exc:
        raise DemoError("CARRIER_TRACKING_RULE_INVALID") from exc
    if any(not pattern.fullmatch(value) for value in tracking_numbers):
        raise DemoError("TRACKING_NUMBER_DOES_NOT_MATCH_CARRIER")


def _apply_sample(client: ApiClient, state: dict[str, Any], state_path: pathlib.Path,
                  tokens: dict[str, str], name: str, sample_type: str) -> dict[str, Any]:
    selected = state["plan"]["cases"][name]
    existing = state.setdefault("samples", {}).get(name)
    if existing and existing.get("aftersaleId"):
        current = client.success("GET", f"/mall4cloud_order/a/aftersales/{quote(existing['aftersaleId'], safe='')}", token=tokens["consumerOwner"])
        existing.update({"status": current.get("status"), "version": current.get("version"), "refundId": current.get("refundId")})
        save_json(state_path, state)
        return current
    path = "/mall4cloud_order/a/aftersales"
    saved_intent = state.setdefault("intents", {}).get(f"apply:{name}")
    if saved_intent is not None:
        body = saved_intent.get("body")
        key = saved_intent.get("idempotencyKey")
        expected_line = {"orderItemId": selected["orderItemId"], "quantity": selected["quantity"],
                         "refundGoodsFee": selected["refundGoodsFee"]}
        if (not isinstance(body, dict) or body.get("orderId") != selected["orderId"]
                or body.get("items") != [expected_line] or body.get("type") != sample_type
                or not isinstance(key, str)):
            raise DemoError("SAVED_AFTERSALE_INTENT_MISMATCH")
        result = _write_intent(client, state, state_path, f"apply:{name}", tokens["consumerOwner"],
                               "POST", path, body, key)
    else:
        detail = client.success("GET", "/mall4cloud_order/p/myOrder/order_detail?" + urlencode({"orderId": selected["orderId"]}), token=tokens["consumerOwner"])
        if not isinstance(detail.get("version"), int):
            raise DemoError("ORDER_VERSION_UNAVAILABLE")
        body = {"orderId": selected["orderId"],
                "items": [{"orderItemId": selected["orderItemId"], "quantity": selected["quantity"],
                           "refundGoodsFee": selected["refundGoodsFee"]}],
                "type": sample_type, "reasonCode": "OTHER", "description": f"DEMO-MGMT-01合成演示 {name}",
                "refundFreightFee": 0, "evidenceFileIds": [], "version": detail["version"]}
        key = stable_key(state["datasetId"], "AfterApply", name + ":" + selected["orderItemId"])
        result = _write_intent(client, state, state_path, f"apply:{name}", tokens["consumerOwner"],
                               "POST", path, body, key)
    if not isinstance(result, dict) or not valid_id(result.get("aftersaleId")):
        raise UnknownWrite("aftersale application returned no stable ID; keep the original intent")
    state["samples"][name] = {"aftersaleId": str(result["aftersaleId"]), "status": result.get("status"),
                               "version": result.get("version"), "refundId": result.get("refundId")}
    save_json(state_path, state)
    return result


def _configured_test_refund_outcome() -> str | None:
    env = parse_local_env()
    if env.get("MORROW_PAYMENT_ADAPTER", "").strip().lower() != "test":
        return None
    outcome = env.get("MORROW_PAYMENT_TEST_REFUND_OUTCOME", "").strip().upper()
    return outcome if outcome in {"PROCESSING", "SUCCEEDED", "FAILED", "UNKNOWN"} else None


def _test_refund_enabled(state: dict[str, Any], expected_outcome: str) -> bool:
    return _configured_test_refund_outcome() == expected_outcome


def _group_is_test(client: ApiClient, token: str, order_detail: dict[str, Any]) -> bool:
    group_id = order_detail.get("paymentGroupId")
    if not isinstance(group_id, str) or not group_id:
        return False
    try:
        group = client.success("GET", f"/mall4cloud_payment/a/payment/groups/{quote(group_id, safe='')}", token=token)
    except DemoError:
        return False
    return (group.get("status") == "SUCCEEDED" and isinstance(group.get("channels"), list)
            and any(isinstance(row, dict) and row.get("enabled") is True and row.get("mode") == "TEST"
                    for row in group["channels"]))


def _advance_refund_sample(client: ApiClient, state: dict[str, Any], state_path: pathlib.Path,
                           tokens: dict[str, str], name: str, expected_outcome: str,
                           max_wait: int) -> dict[str, Any]:
    sample = state["samples"].get(name)
    if not sample:
        selected = state["plan"]["cases"][name]
        result = _apply_sample(client, state, state_path, tokens, name, "REFUND_ONLY")
        sample = state["samples"][name]
    after_id = sample.get("aftersaleId")
    current = _current_detail(client, tokens["merchantManager"], after_id)
    if current.get("status") == "PENDING_REVIEW":
        body = {"decision": "APPROVE", "reason": "DEMO-MGMT-01合成退款状态样本", "version": current["version"]}
        result = _write_intent(client, state, state_path, f"review:{name}", tokens["merchantManager"], "POST",
                               f"/mall4cloud_order/m/aftersales/{after_id}/review", body,
                               stable_key(state["datasetId"], "AfterReview", after_id))
        sample.update({"status": result.get("status"), "version": result.get("version"), "refundId": result.get("refundId")})
        save_json(state_path, state)
    deadline = time.monotonic() + max_wait
    refund = None
    while time.monotonic() <= deadline:
        current = _current_detail(client, tokens["merchantManager"], after_id)
        refund_id = current.get("refundId")
        if valid_id(refund_id):
            refund = client.success("GET", f"/mall4cloud_payment/m/refunds/{quote(str(refund_id), safe='')}", token=tokens["merchantManager"])
            if refund.get("status") == expected_outcome:
                break
        time.sleep(1)
    if not isinstance(refund, dict) or refund.get("status") != expected_outcome:
        sample.update({"status": "UNKNOWN", "aftersaleStatus": current.get("status"),
                       "refundId": str(refund.get("refundId")) if refund else current.get("refundId"),
                       "refundStatus": refund.get("status") if refund else "NOT_OBSERVED"})
        save_json(state_path, state)
        raise UnknownWrite("refund outcome is not the requested terminal state; retain refundId and query it")
    sample.update({"status": expected_outcome, "aftersaleStatus": current.get("status"),
                   "refundId": str(refund["refundId"]),
                   "refundStatus": refund["status"], "refundVersion": refund.get("version"),
                   "amountFee": refund.get("amountFee"), "currency": refund.get("currency")})
    save_json(state_path, state)
    return refund


def _ensure_inspection_file(client: ApiClient, state: dict[str, Any], state_path: pathlib.Path,
                            tokens: dict[str, str], sample_name: str = "returning", max_wait: int = 120) -> dict[str, Any]:
    sample = state["samples"].get(sample_name)
    if sample_name == "returning" and sample and sample.get("status") in {"REFUNDING", "COMPLETED"}:
        current = _current_detail(client, tokens["merchantManager"], str(sample.get("aftersaleId")))
        return _restore_consumed_inspection_sample(client, state, state_path, tokens, current)
    if not sample or sample.get("status") != "RETURNING":
        raise DemoError("INSPECTION_SAMPLE_NOT_RETURNING")
    attachment_key = "inspectionFile" if sample_name == "returning" else "inspectionFile:" + sample_name
    ticket_intent_key = "file-ticket:" + sample_name
    existing = state.get(attachment_key)
    if isinstance(existing, dict) and valid_id(existing.get("fileId")):
        info = client.success("GET", f"/mall4cloud_biz/a/files/{quote(str(existing['fileId']), safe='')}", token=tokens["merchantManager"])
        if info.get("status") == "READY":
            existing.update({"status": "READY", "readyObservedAt": utc_now()})
            save_json(state_path, state)
            return existing
        if info.get("status") == "REJECTED":
            existing.update({"status": "REJECTED"})
            save_json(state_path, state)
            raise DemoError("INSPECTION_FILE_REJECTED")
        if existing.get("status") == "TICKETED":
            # Signed URLs are intentionally never persisted. Do not create a replacement
            # ticket after restart if the in-memory PUT capability is gone.
            raise UnknownWrite("ticket is durable but its signed URL was intentionally not stored; inspect this fileId manually")
        if info.get("status") == "PROCESSING":
            deadline = time.monotonic() + max_wait
            while time.monotonic() <= deadline:
                info = client.success("GET", f"/mall4cloud_biz/a/files/{quote(str(existing['fileId']), safe='')}", token=tokens["merchantManager"])
                if info.get("status") in {"READY", "REJECTED"}:
                    existing.update({"status": info["status"], "readyObservedAt": utc_now() if info["status"] == "READY" else None})
                    save_json(state_path, state)
                    if info["status"] == "READY":
                        return existing
                    raise DemoError("INSPECTION_FILE_REJECTED")
                time.sleep(1)
            existing["status"] = "PROCESSING"
            save_json(state_path, state)
            raise UnknownWrite("file scan remains PROCESSING; resume polling the same fileId")
        if info.get("status") == "UPLOADING" and existing.get("status") in {"UPLOADED", "COMPLETE_UNKNOWN"}:
            complete_key = existing.get("completeKey")
            if not isinstance(complete_key, str):
                raise DemoError("SAVED_FILE_COMPLETE_KEY_MISSING")
            complete_result = client.success("POST", f"/mall4cloud_biz/a/files/{quote(str(existing['fileId']), safe='')}/complete",
                                              token=tokens["merchantManager"], body={"sha256": existing["sha256"]},
                                              key=complete_key, write=True)
            if complete_result.get("status") == "READY":
                existing.update({"status": "READY", "readyObservedAt": utc_now()})
                save_json(state_path, state)
                return existing
            deadline = time.monotonic() + max_wait
            while time.monotonic() <= deadline:
                info = client.success("GET", f"/mall4cloud_biz/a/files/{quote(str(existing['fileId']), safe='')}", token=tokens["merchantManager"])
                if info.get("status") in {"READY", "REJECTED"}:
                    existing.update({"status": info["status"], "readyObservedAt": utc_now() if info["status"] == "READY" else None})
                    save_json(state_path, state)
                    if info["status"] == "READY":
                        return existing
                    raise DemoError("INSPECTION_FILE_REJECTED")
                time.sleep(1)
            existing["status"] = "PROCESSING"
            save_json(state_path, state)
            raise UnknownWrite("file scan remains PROCESSING; resume polling the same fileId")
        else:
            raise UnknownWrite("saved fileId has an unresolved upload state; do not create a replacement ticket")

    after_id = sample["aftersaleId"]
    digest = hashlib.sha256(PNG_BYTES).hexdigest()
    body = {"scene": "AFTERSALE_INSPECTION", "contextId": str(after_id), "fileName": "management-inspection.png",
            "contentType": "image/png", "size": len(PNG_BYTES), "sha256": digest}
    intent = state.setdefault("intents", {}).get(ticket_intent_key)
    if intent:
        raise UnknownWrite("upload ticket outcome is unresolved; do not issue a duplicate ticket")
    state["intents"][ticket_intent_key] = {"method": "POST", "path": "/mall4cloud_biz/a/files/upload-ticket",
        "body": body, "status": "PREPARED"}
    save_json(state_path, state)
    try:
        ticket = client.success("POST", "/mall4cloud_biz/a/files/upload-ticket", token=tokens["merchantManager"], body=body, write=True)
    except UnknownWrite:
        state["intents"][ticket_intent_key]["status"] = "UNKNOWN"
        save_json(state_path, state)
        raise
    if not isinstance(ticket, dict) or not valid_id(ticket.get("fileId")) or ticket.get("method") != "PUT":
        state["intents"][ticket_intent_key]["status"] = "INVALID_RESPONSE"
        save_json(state_path, state)
        raise DemoError("upload ticket response is invalid")
    file_id = str(ticket["fileId"])
    state[attachment_key] = {"fileId": file_id, "status": "TICKETED", "sha256": digest,
                                "completeKey": stable_key(state["datasetId"], "FileComplete", file_id),
                                "contextId": str(after_id), "scene": "AFTERSALE_INSPECTION"}
    state["intents"][ticket_intent_key]["status"] = "SUCCEEDED"
    save_json(state_path, state)
    parsed = urlsplit(ticket.get("uploadUrl", ""))
    if parsed.scheme not in {"http", "https"} or parsed.hostname not in {"localhost", "127.0.0.1"} or parsed.username:
        state["intents"][ticket_intent_key]["status"] = "UNSAFE_URL_REJECTED"
        save_json(state_path, state)
        raise DemoError("upload URL is not an allowed local MinIO URL")
    headers = ticket.get("headers") or {}
    if not isinstance(headers, dict) or any(str(key).casefold() in {"authorization", "cookie"} for key in headers):
        raise DemoError("storage ticket contains forbidden credential headers")
    storage_headers = dict(headers)
    storage_headers["Content-Type"] = "image/png"
    try:
        with urlopen(Request(ticket["uploadUrl"], data=PNG_BYTES, headers=storage_headers, method="PUT"), timeout=45) as response:
            if not 200 <= response.status < 300:
                raise UnknownWrite("MinIO PUT outcome is unknown; retain the same fileId and checksum")
    except (HTTPError, URLError, TimeoutError, OSError) as exc:
        raise UnknownWrite("MinIO PUT outcome is unknown; retain the same fileId and checksum") from exc
    state[attachment_key]["status"] = "UPLOADED"
    save_json(state_path, state)
    complete_path = f"/mall4cloud_biz/a/files/{file_id}/complete"
    try:
        client.success("POST", complete_path, token=tokens["merchantManager"], body={"sha256": digest},
                       key=state[attachment_key]["completeKey"], write=True)
    except UnknownWrite:
        state[attachment_key]["status"] = "COMPLETE_UNKNOWN"
        save_json(state_path, state)
        raise
    deadline = time.monotonic() + max_wait
    while time.monotonic() <= deadline:
        info = client.success("GET", f"/mall4cloud_biz/a/files/{file_id}", token=tokens["merchantManager"])
        status = info.get("status")
        if status in {"READY", "REJECTED"}:
            state[attachment_key].update({"status": status, "readyObservedAt": utc_now() if status == "READY" else None})
            save_json(state_path, state)
            # FILE-003 exposes READY only after the scanner accepted the immutable object;
            # scanState itself is not part of the public FileInfo projection.
            if status == "READY":
                return state[attachment_key]
            raise DemoError("inspection file did not reach READY/CLEAN")
        time.sleep(1)
    state[attachment_key]["status"] = "PROCESSING"
    save_json(state_path, state)
    raise UnknownWrite("file scan remains PROCESSING; resume with the same fileId")


def _run_phase(args: argparse.Namespace) -> dict[str, Any]:
    context, reason = load_context()
    if context is None:
        manifest = empty_manifest(status="NOT_RUN")
        manifest["notRunReason"] = reason
        save_json(pathlib.Path(args.output), manifest)
        return {"status": "NOT_RUN", "reason": reason, "output": path_label(pathlib.Path(args.output))}
    dataset_id = context["datasetId"]
    if args.confirm_dataset_id != dataset_id:
        raise DemoError("DATASET_CONFIRMATION_MISMATCH")
    state_path = pathlib.Path(args.state)
    output_path = pathlib.Path(args.output)
    state = read_json(state_path)
    if state is not None and not args.resume:
        raise DemoError("EXISTING_INTENT_REQUIRES_RESUME")
    if state is None and args.phase not in {"base", "bootstrap"}:
        raise DemoError("RUN_BOOTSTRAP_PHASE_FIRST")
    if state is not None and state.get("datasetId") != dataset_id:
        raise DemoError("DATASET_CHANGED_SAVED_INTENTS_PRESERVED")
    if state is None:
        state = empty_state(dataset_id)

    if args.phase == "bootstrap":
        fixture = prepare_bootstrap(context, state, state_path)
        manifest = update_manifest(state, context, output_path)
        if state.get("plan") is None:
            manifest["status"] = "BOOTSTRAPPED"
        save_json(output_path, manifest)
        return {"status": manifest["status"], "datasetId": dataset_id,
                "fixtureKind": "SQL_SYNTHETIC", "orders": len(fixture["cases"]),
                "orderItems": sum(len(row["orderItemIds"]) for row in fixture["cases"].values()),
                "output": path_label(output_path), "state": path_label(state_path)}

    client = ApiClient(context["gateway"])
    tokens: dict[str, str] = {}
    try:
        for name in ("consumerOwner", "merchantManager", "merchantReader", "foreignMerchant"):
            tokens[name] = login(client, context, name)
        sessions = {name: client.success("GET", "/mall4cloud_rbac/session", token=token)
                    for name, token in tokens.items()}
        primary_shop = str(context["shops"]["primaryShopId"])
        foreign_shop = str(context["shops"]["foreignShopId"])
        manager_session = sessions["merchantManager"]
        reader_session = sessions["merchantReader"]
        foreign_session = sessions["foreignMerchant"]
        if manager_session.get("sysType") != 1 or str(manager_session.get("tenantId")) != primary_shop:
            raise DemoError("MANAGER_IDENTITY_OR_SHOP_MISMATCH")
        if sessions["consumerOwner"].get("sysType") != 0:
            raise DemoError("CONSUMER_IDENTITY_MISMATCH")
        manager_permissions = set(manager_session.get("permissions", []))
        reader_permissions = set(reader_session.get("permissions", []))
        if not {"aftersale:read", "aftersale:review", "aftersale:inspect"}.issubset(manager_permissions):
            raise DemoError("MANAGER_AFTERSALE_PERMISSIONS_MISSING")
        if "aftersale:read" not in reader_permissions or ({"aftersale:review", "aftersale:inspect", "refund:retry"} & reader_permissions):
            raise DemoError("MERCHANT_READER_PERMISSION_BOUNDARY_INVALID")
        if foreign_session.get("sysType") != 1 or str(foreign_session.get("tenantId")) != foreign_shop:
            raise DemoError("FOREIGN_MERCHANT_IDENTITY_OR_SHOP_MISMATCH")
        if args.phase == "base" and state.get("plan") is None:
            if state.get("bootstrap", {}).get("status") != "READY":
                raise DemoError("RUN_BOOTSTRAP_PHASE_FIRST")
            details, facts = _api_order_data(client, tokens["consumerOwner"], primary_shop)
            fixture_order_ids = {row["orderId"] for row in state["bootstrap"]["cases"].values()}
            details = [row for row in details if str(row[0].get("orderId")) in fixture_order_ids]
            plan = select_plan(details, primary_shop, reserve_retry_probe=True)
            state["plan"] = plan
            state["selectionFacts"] = facts
            save_json(state_path, state)
        if not state.get("plan"):
            raise DemoError("SAVED_PLAN_MISSING")
        if args.phase == "base":
            fixture = state.get("bootstrap", {})
            args.carrier_code = args.carrier_code or fixture.get("carrierCode")
            args.tracking_number = args.tracking_number or fixture.get("trackingNumber")
            args.probe_tracking_number = args.probe_tracking_number or fixture.get("probeTrackingNumber")
            if (not args.carrier_code or not args.tracking_number or not args.probe_tracking_number
                    or args.probe_tracking_number == args.tracking_number):
                raise DemoError("BASE_PHASE_REQUIRES_TWO_DISTINCT_TRACKING_NUMBERS")
            _validate_return_carrier(client, tokens["consumerOwner"], args.carrier_code,
                                     (args.tracking_number, args.probe_tracking_number))
            return_address = client.success("GET", "/mall4cloud_multishop/m/return-address",
                                            token=tokens["merchantManager"])
            if not isinstance(return_address, dict) or not valid_id(return_address.get("addrId")):
                raise DemoError("SHOP_RETURN_ADDRESS_NOT_CONFIGURED")
            _apply_sample(client, state, state_path, tokens, "pendingReview", "REFUND_ONLY")
            _apply_sample(client, state, state_path, tokens, "returning", "RETURN_REFUND")
            _apply_sample(client, state, state_path, tokens, "returningProbeTarget", "RETURN_REFUND")
            for name in ("returning", "returningProbeTarget"):
                _return_intent_for_sample(client, context, state, state_path, tokens, name,
                                          args.carrier_code, args.tracking_number if name == "returning" else args.probe_tracking_number)
            _ensure_inspection_file(client, state, state_path, tokens, max_wait=args.scan_wait_seconds)
            _ensure_inspection_file(client, state, state_path, tokens, sample_name="returningProbeTarget", max_wait=args.scan_wait_seconds)
        elif args.phase in {"failed", "unknown"}:
            outcome = "FAILED" if args.phase == "failed" else "UNKNOWN"
            if not _test_refund_enabled(state, outcome):
                state.setdefault("steps", []).append({"name": args.phase, "status": "NOT_RUN", "reason": "TEST_ADAPTER_OUTCOME_NOT_CONFIGURED"})
                save_json(state_path, state)
                manifest = update_manifest(state, context, output_path)
                manifest["notRunReason"] = "TEST_ADAPTER_OUTCOME_NOT_CONFIGURED"
                save_json(output_path, manifest)
                return {"status": "NOT_RUN", "reason": "TEST_ADAPTER_OUTCOME_NOT_CONFIGURED", "output": path_label(output_path)}
            sample_names = ["failedRefund", "failedRefundProbe"] if args.phase == "failed" and "failedRefundProbe" in state["plan"]["cases"] else ["failedRefund" if args.phase == "failed" else "unknownRefund"]
            for sample_name in sample_names:
                selected = state["plan"]["cases"][sample_name]
                order_detail = client.success("GET", "/mall4cloud_order/p/myOrder/order_detail?" + urlencode({"orderId": selected["orderId"]}), token=tokens["consumerOwner"])
                if not _group_is_test(client, tokens["consumerOwner"], order_detail):
                    raise DemoError("SOURCE_ORDER_PAYMENT_GROUP_NOT_CONFIRMED_TEST")
                _advance_refund_sample(client, state, state_path, tokens, sample_name, outcome, args.refund_wait_seconds)
        else:
            raise DemoError("UNKNOWN_PHASE")
        state.setdefault("steps", []).append({"name": args.phase, "status": "SUCCEEDED"})
        save_json(state_path, state)
        manifest = update_manifest(state, context, output_path)
        return {"status": manifest["status"], "datasetId": dataset_id,
                "output": path_label(output_path), "state": path_label(state_path)}
    finally:
        logout(client, tokens)


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apply", action="store_true", help="allow explicit API and file operations")
    parser.add_argument("--phase", choices=("bootstrap", "base", "failed", "unknown"))
    parser.add_argument("--confirm-dataset-id")
    parser.add_argument("--resume", action="store_true", help="resume existing saved intents; never generates replacements")
    parser.add_argument("--carrier-code")
    parser.add_argument("--tracking-number")
    parser.add_argument("--probe-tracking-number")
    parser.add_argument("--refund-wait-seconds", type=int, default=90)
    parser.add_argument("--scan-wait-seconds", type=int, default=120)
    parser.add_argument("--output", default=str(MANIFEST_PATH))
    parser.add_argument("--state", default=str(STATE_PATH))
    return parser


def main(argv: list[str] | None = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    if not args.apply:
        context, reason = load_context()
        manifest = read_json(pathlib.Path(args.output))
        if manifest is None:
            manifest = empty_manifest(context.get("datasetId") if context else None,
                                     status="PLANNED" if context else "NOT_RUN")
        manifest.setdefault("syntheticSamples", True)
        manifest.setdefault("realPaymentsCreated", False)
        manifest.setdefault("financialEvidenceNote", "订单付款事实来自当前服务读取；本工具不伪造支付或退款成功。")
        manifest.setdefault("returnTrackingNote", "退回运单号为独立演示合成值，不代表承运商真实揽收。")
        manifest.setdefault("refundStatusSource", "payment-service Refund read; FAILED/UNKNOWN require the explicitly configured local TEST adapter.")
        manifest.setdefault("nonReadyProbeFileIds", [])
        has_samples = any(row.get("aftersaleId") or row.get("orderId")
                          for row in manifest.get("samples", {}).values() if isinstance(row, dict))
        if context is None and not has_samples:
            manifest["status"] = "NOT_RUN"
            manifest["notRunReason"] = reason
        save_json(pathlib.Path(args.output), manifest)
        print(json.dumps({"status": manifest.get("status", "PLANNED"), "writeEnabled": False,
                          "contextAvailable": context is not None,
                          "reason": reason, "output": path_label(pathlib.Path(args.output))}, ensure_ascii=False))
        return 0
    if not args.phase or not args.confirm_dataset_id:
        parser.error("--apply requires --phase and --confirm-dataset-id")
    try:
        result = _run_phase(args)
        print(json.dumps(result, ensure_ascii=False))
        return 0 if result.get("status") in {"READY", "BOOTSTRAPPED", "PARTIAL", "NOT_RUN"} else 1
    except UnknownWrite as exc:
        context, _ = load_context()
        saved = read_json(pathlib.Path(args.state))
        if context and saved and saved.get("datasetId") == context.get("datasetId"):
            report = update_manifest(saved, context, pathlib.Path(args.output))
            report["status"] = "UNKNOWN"
            report["recoveryNote"] = "Keep the saved IDs and replay/query only with the original intent."
            save_json(pathlib.Path(args.output), report)
        print(json.dumps({"status": "UNKNOWN", "reason": str(exc),
                          "state": path_label(pathlib.Path(args.state))}, ensure_ascii=False))
        return 2
    except (DemoError, ApiFailure) as exc:
        status = "NOT_RUN" if "NOT_RUN" in str(exc) or "INSUFFICIENT" in str(exc) else "FAILED"
        context, _ = load_context()
        saved = read_json(pathlib.Path(args.state))
        if context and saved and saved.get("datasetId") == context.get("datasetId"):
            report = update_manifest(saved, context, pathlib.Path(args.output))
            report["status"] = status
            report["lastFailure"] = str(exc)
            save_json(pathlib.Path(args.output), report)
        elif context and saved is None:
            report = read_json(pathlib.Path(args.output)) or empty_manifest(context.get("datasetId"), status)
            report["datasetId"] = context.get("datasetId")
            report["status"] = status
            report["notRunReason"] = str(exc)
            save_json(pathlib.Path(args.output), report)
        print(json.dumps({"status": status,
                          "reason": str(exc), "state": path_label(pathlib.Path(args.state))}, ensure_ascii=False))
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
